package com.stradaos.hanspace;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * L1 Lightweight local long-term memory mirror store (Wave 9 Module B).
 *
 * Persists up to 50 items / 16KB UTF-8 into {@code files/dshgo/memory/memory_v1.json}
 * and mirrors a scrubbed JSON snapshot into {@link HanPrefs#KEY_LOCAL_MEMORY_SNAPSHOT}
 * so {@link HanConfigVault} automatically preserves owner memories across APK reinstalls.
 *
 * Layer contract: L1 — depends ONLY on HanPrefs and DshGoProviders.
 * Pure Java 8 / minSdk 16 compatible.
 */
public final class DshGoLocalMemoryStore {

    public static final int MAX_ITEMS = 50;
    public static final int MAX_STORAGE_BYTES = 16 * 1024;
    public static final String TYPE_USER = "user";
    public static final String TYPE_PREFERENCE = "preference";
    public static final String TYPE_PLACE = "place";
    public static final String TYPE_FACT = "fact";

    public static final class MemoryItem {
        public final String id;
        public final String type;
        public final String text;
        public final long updatedAtMs;
        public final boolean pendingSync;
        public final boolean pinned;

        public MemoryItem(String id, String type, String text, long updatedAtMs, boolean pendingSync) {
            this(id, type, text, updatedAtMs, pendingSync, false);
        }

        public MemoryItem(String id, String type, String text, long updatedAtMs, boolean pendingSync, boolean pinned) {
            this.id = (id != null && id.trim().length() > 0) ? id.trim() : newId();
            this.type = normalizeType(type);
            this.text = DshGoProviders.scrubSecrets(text != null ? text.trim() : "");
            this.updatedAtMs = updatedAtMs > 0L ? updatedAtMs : System.currentTimeMillis();
            this.pendingSync = pendingSync;
            this.pinned = pinned;
        }

        public JSONObject toJson() {
            JSONObject o = new JSONObject();
            put(o, "id", id);
            put(o, "type", type);
            put(o, "text", text);
            put(o, "updated_at_ms", updatedAtMs);
            if (pendingSync) put(o, "pending_sync", true);
            if (pinned) put(o, "pinned", true);
            return o;
        }

        public static MemoryItem fromJson(JSONObject o) {
            if (o == null) return null;
            String txt = DshGoProviders.scrubSecrets(o.optString("text", "").trim());
            if (txt.length() == 0) return null;
            String rawType = o.optString("type", "");
            if (rawType.trim().length() == 0) rawType = o.optString("tag", TYPE_FACT);
            return new MemoryItem(
                    o.optString("id", ""),
                    rawType,
                    txt,
                    o.optLong("updated_at_ms", o.optLong("updated_ms", System.currentTimeMillis())),
                    o.optBoolean("pending_sync", false),
                    o.optBoolean("pinned", false));
        }
    }

    private final Context appCtx;
    private final File storeFile;
    private final Object lock = new Object();
    private final List<MemoryItem> items = new ArrayList<MemoryItem>();
    private boolean loaded;

    public DshGoLocalMemoryStore(Context ctx) {
        this.appCtx = ctx != null ? ctx.getApplicationContext() : null;
        File base = this.appCtx != null ? this.appCtx.getFilesDir() : null;
        this.storeFile = base != null ? new File(new File(base, "dshgo/memory"), "memory_v1.json") : null;
    }

    /** File-only constructor for pure JVM unit testing without Android Context. */
    public DshGoLocalMemoryStore(File storeFile) {
        this.appCtx = null;
        this.storeFile = storeFile;
    }

    /** Forces reload from disk / KEY_LOCAL_MEMORY_SNAPSHOT (e.g. after delayed HanConfigVault restore). */
    public void reloadFromStorage() {
        synchronized (lock) {
            loaded = false;
            ensureLoadedLocked();
        }
    }

    public static String normalizeType(String raw) {
        if (raw == null) return TYPE_FACT;
        String t = raw.trim().toLowerCase(Locale.US);
        if (TYPE_USER.equals(t)) return TYPE_USER;
        if (TYPE_PREFERENCE.equals(t)) return TYPE_PREFERENCE;
        if (TYPE_PLACE.equals(t)) return TYPE_PLACE;
        return TYPE_FACT;
    }

    public static String typeLabelZh(String type) {
        String t = normalizeType(type);
        if (TYPE_USER.equals(t)) return "车主";
        if (TYPE_PREFERENCE.equals(t)) return "偏好";
        if (TYPE_PLACE.equals(t)) return "地点";
        return "事实";
    }

    public MemoryItem addOrUpdate(String type, String rawText, boolean pendingSync) {
        String clean = DshGoProviders.scrubSecrets(rawText != null ? rawText.trim() : "");
        if (clean.length() == 0) return null;
        if (clean.length() > 200) {
            int cut = 200;
            if (Character.isHighSurrogate(clean.charAt(cut - 1))) cut--;
            clean = clean.substring(0, cut);
        }
        String normType = normalizeType(type);
        long now = System.currentTimeMillis();

        synchronized (lock) {
            ensureLoadedLocked();
            String existingId = null;
            for (int i = items.size() - 1; i >= 0; i--) {
                MemoryItem cur = items.get(i);
                if (cur.text.equalsIgnoreCase(clean)) {
                    existingId = cur.id;
                    items.remove(i);
                }
            }
            MemoryItem added = new MemoryItem(existingId != null ? existingId : newId(), normType, clean, now, pendingSync, true);
            items.add(0, added);
            enforceBoundsLocked();
            persistLocked();
            return added;
        }
    }

    /** Merges recalled remote memories into local cache without evicting explicit pinned owner memories. */
    public void mergeRemoteMemories(List<MemoryItem> remoteItems) {
        if (remoteItems == null || remoteItems.isEmpty()) return;
        synchronized (lock) {
            ensureLoadedLocked();
            boolean changed = false;
            for (int i = 0; i < remoteItems.size(); i++) {
                MemoryItem ri = remoteItems.get(i);
                if (ri == null || ri.text.length() == 0) continue;
                boolean found = false;
                for (int j = 0; j < items.size(); j++) {
                    MemoryItem cur = items.get(j);
                    if (cur.id.equals(ri.id) || cur.text.equalsIgnoreCase(ri.text)) {
                        items.set(j, new MemoryItem(ri.id, ri.type, ri.text,
                                Math.max(cur.updatedAtMs, ri.updatedAtMs), false, cur.pinned));
                        found = true;
                        changed = true;
                        break;
                    }
                }
                if (!found) {
                    items.add(new MemoryItem(ri.id, ri.type, ri.text, ri.updatedAtMs, false, false));
                    changed = true;
                }
            }
            if (changed) {
                enforceBoundsLocked();
                persistLocked();
            }
        }
    }

    /** Deletes all items matching the keyword (case-insensitive substring). Returns count removed. */
    public int forgetByQuery(String rawQuery) {
        String q = rawQuery != null ? rawQuery.trim().toLowerCase(Locale.US) : "";
        if (q.length() == 0) return 0;
        int removed = 0;
        synchronized (lock) {
            ensureLoadedLocked();
            for (int i = items.size() - 1; i >= 0; i--) {
                MemoryItem m = items.get(i);
                if (m.text.toLowerCase(Locale.US).contains(q)
                        || m.type.toLowerCase(Locale.US).contains(q)
                        || typeLabelZh(m.type).contains(q)) {
                    items.remove(i);
                    removed++;
                }
            }
            if (removed > 0) {
                persistLocked();
            }
        }
        return removed;
    }

    public List<MemoryItem> listAll() {
        synchronized (lock) {
            ensureLoadedLocked();
            return new ArrayList<MemoryItem>(items);
        }
    }

    public List<MemoryItem> listPendingSync() {
        List<MemoryItem> out = new ArrayList<MemoryItem>();
        synchronized (lock) {
            ensureLoadedLocked();
            for (int i = 0; i < items.size(); i++) {
                if (items.get(i).pendingSync) out.add(items.get(i));
            }
        }
        return out;
    }

    public void markSynced(List<String> ids) {
        if (ids == null || ids.isEmpty()) return;
        synchronized (lock) {
            ensureLoadedLocked();
            boolean changed = false;
            for (int i = 0; i < items.size(); i++) {
                MemoryItem cur = items.get(i);
                if (cur.pendingSync && ids.contains(cur.id)) {
                    items.set(i, new MemoryItem(cur.id, cur.type, cur.text, cur.updatedAtMs, false, cur.pinned));
                    changed = true;
                }
            }
            if (changed) persistLocked();
        }
    }

    public void clearAll() {
        synchronized (lock) {
            loaded = true;
            items.clear();
            persistLocked();
        }
    }

    /** Formats relevant memories within {@code maxBytes} UTF-8 budget for system prompt injection. */
    public String recallFormatted(String query, int maxBytes) {
        int budget = maxBytes > 128 ? maxBytes : 1500;
        List<MemoryItem> snap = listAll();
        if (snap.isEmpty()) return "";
        final String qLow = query != null ? query.trim().toLowerCase(Locale.US) : "";
        if (qLow.length() > 0) {
            Collections.sort(snap, new Comparator<MemoryItem>() {
                @Override public int compare(MemoryItem a, MemoryItem b) {
                    int sa = relevanceScore(a, qLow);
                    int sb = relevanceScore(b, qLow);
                    if (sb != sa) return sb - sa;
                    long dt = b.updatedAtMs - a.updatedAtMs;
                    return dt > 0L ? 1 : (dt < 0L ? -1 : 0);
                }
            });
        }
        StringBuilder sb = new StringBuilder();
        int used = 0;
        for (int i = 0; i < snap.size(); i++) {
            MemoryItem m = snap.get(i);
            String line = "- [" + typeLabelZh(m.type) + "] " + m.text + "\n";
            int b = utf8Len(line);
            if (used + b > budget) break;
            sb.append(line);
            used += b;
        }
        return sb.toString().trim();
    }

    public String exportJsonString() {
        synchronized (lock) {
            ensureLoadedLocked();
            return serializeLocked();
        }
    }

    private static int relevanceScore(MemoryItem item, String qLow) {
        if (item == null || qLow.length() == 0) return 0;
        String tLow = item.text.toLowerCase(Locale.US);
        int score = 0;
        if (tLow.contains(qLow)) score += 10;
        // Count 2-char CJK bi-gram overlaps for Chinese keyword recall without external NLP libs.
        for (int i = 0; i + 1 < qLow.length(); i++) {
            String bi = qLow.substring(i, i + 2).trim();
            if (bi.length() == 2 && tLow.contains(bi)) score += 2;
        }
        if (TYPE_USER.equals(item.type) || TYPE_PREFERENCE.equals(item.type)) score += 1;
        return score;
    }

    private void ensureLoadedLocked() {
        if (loaded) return;
        loaded = true;
        items.clear();
        String raw = readFileString(storeFile);
        boolean hydratedFromPrefs = false;
        if (raw.length() == 0 && appCtx != null) {
            SharedPreferences sp = HanPrefs.open(appCtx);
            if (sp != null) {
                raw = sp.getString(HanPrefs.KEY_LOCAL_MEMORY_SNAPSHOT, "");
                hydratedFromPrefs = raw.length() > 0;
            }
        }
        parseIntoLocked(raw);
        if (hydratedFromPrefs && !items.isEmpty()) {
            persistFileLocked(serializeLocked());
        }
    }

    private void parseIntoLocked(String raw) {
        if (raw == null || raw.trim().length() == 0) return;
        try {
            JSONObject root = new JSONObject(raw);
            JSONArray arr = root.optJSONArray("items");
            if (arr == null) return;
            for (int i = 0; i < arr.length() && items.size() < MAX_ITEMS; i++) {
                MemoryItem m = MemoryItem.fromJson(arr.optJSONObject(i));
                if (m != null) items.add(m);
            }
        } catch (Throwable ignored) { }
    }

    private void enforceBoundsLocked() {
        Collections.sort(items, new Comparator<MemoryItem>() {
            @Override public int compare(MemoryItem a, MemoryItem b) {
                long dt = b.updatedAtMs - a.updatedAtMs;
                return dt > 0L ? 1 : (dt < 0L ? -1 : 0);
            }
        });
        while (items.size() > MAX_ITEMS) {
            items.remove(findEvictionIndexLocked());
        }
        while (items.size() > 1 && utf8Len(serializeLocked()) > MAX_STORAGE_BYTES) {
            items.remove(findEvictionIndexLocked());
        }
    }

    /** Evicts oldest unpinned (e.g. merged remote) item before ever evicting pinned owner memories. */
    private int findEvictionIndexLocked() {
        for (int i = items.size() - 1; i >= 0; i--) {
            if (!items.get(i).pinned) return i;
        }
        return items.size() - 1;
    }

    private String serializeLocked() {
        JSONObject root = new JSONObject();
        put(root, "schema", 1);
        JSONArray arr = new JSONArray();
        for (int i = 0; i < items.size(); i++) {
            arr.put(items.get(i).toJson());
        }
        put(root, "items", arr);
        return DshGoProviders.scrubSecrets(root.toString());
    }

    private void persistLocked() {
        String json = serializeLocked();
        persistFileLocked(json);
        if (appCtx != null) {
            SharedPreferences.Editor ed = HanPrefs.edit(appCtx);
            if (ed != null) {
                ed.putString(HanPrefs.KEY_LOCAL_MEMORY_SNAPSHOT, json).apply();
            }
        }
    }

    private void persistFileLocked(String json) {
        if (storeFile == null) return;
        try {
            File parent = storeFile.getParentFile();
            if (parent != null && !parent.exists()) parent.mkdirs();
            File tmp = new File(storeFile.getPath() + ".tmp");
            FileOutputStream fos = new FileOutputStream(tmp);
            try {
                fos.write(json.getBytes("UTF-8"));
                fos.flush();
                try { fos.getFD().sync(); } catch (Throwable ignored) { }
            } finally {
                fos.close();
            }
            if (!tmp.renameTo(storeFile)) {
                if (storeFile.exists() && storeFile.delete()) {
                    tmp.renameTo(storeFile);
                }
            }
        } catch (Throwable ignored) { }
    }

    private static String readFileString(File f) {
        if (f == null || !f.isFile()) return "";
        try {
            FileInputStream fis = new FileInputStream(f);
            try {
                ByteArrayOutputStream bos = new ByteArrayOutputStream();
                byte[] buf = new byte[2048];
                int n;
                while ((n = fis.read(buf)) > 0) bos.write(buf, 0, n);
                return new String(bos.toByteArray(), "UTF-8");
            } finally {
                fis.close();
            }
        } catch (Throwable ignored) {
            return "";
        }
    }

    private static int utf8Len(String s) {
        try { return s.getBytes("UTF-8").length; } catch (Throwable ignored) { return s.length() * 2; }
    }

    private static String newId() {
        return "mem-" + UUID.randomUUID().toString().replace("-", "").substring(0, 10);
    }

    private static void put(JSONObject o, String k, Object v) {
        try { if (v != null) o.put(k, v); } catch (JSONException ignored) { }
    }
}
