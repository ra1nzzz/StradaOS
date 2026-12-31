package com.stradaos.hanspace;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URLEncoder;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;

/**
 * Thread-safe async Chinese synced-lyrics (.lrc) fetcher with LRU memory cache (max 20)
 * and capped disk cache (max 80 files under {@code cacheDir/lyrics/}).
 * Priority: memory -> disk -> NetEase Cloud Music -> LRCLIB.
 * Reuses {@link Net#open(String, int)} and {@link ChinaCarMedia#parseLrc(String)}.
 */
public final class ChinaLyricsFetcher {
    private static final int MAX_MEM_ENTRIES = 20;
    private static final int MAX_DISK_FILES = 80;
    private static final int TIMEOUT_MS = 6000;
    private static final int MAX_BODY_BYTES = 512 * 1024;
    private static final long NEGATIVE_CACHE_MS = 5L * 60L * 1000L;

    private static final String BROWSER_UA =
            "Mozilla/5.0 (Linux; Android 10; BYD Han DM-i) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36";

    public interface Listener {
        void onLyrics(String trackKey, List<ChinaCarMedia.LrcLine> lines, String source);
    }

    private static final class CacheEntry {
        final List<ChinaCarMedia.LrcLine> lines;
        final String source;
        final long storedAtMs;

        CacheEntry(List<ChinaCarMedia.LrcLine> lines, String source, long storedAtMs) {
            this.lines = lines;
            this.source = source;
            this.storedAtMs = storedAtMs;
        }
    }

    private static final Map<String, CacheEntry> MEM_CACHE =
            new LinkedHashMap<String, CacheEntry>(24, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, CacheEntry> eldest) {
                    return size() > MAX_MEM_ENTRIES;
                }
            };

    private static final ExecutorService EXECUTOR = Executors.newFixedThreadPool(2, new ThreadFactory() {
        private int seq;

        @Override
        public Thread newThread(Runnable r) {
            Thread t = new Thread(r, "ChinaLyrics-" + (++seq));
            t.setDaemon(true);
            return t;
        }
    });

    private ChinaLyricsFetcher() { }

    /**
     * Generates a stable lowercase SHA-256 hex cache key for {@code title} and {@code artist}.
     */
    public static String cacheKey(String title, String artist) {
        String norm = cleanKeyPart(artist) + "|" + cleanKeyPart(title);
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(norm.getBytes("UTF-8"));
            StringBuilder sb = new StringBuilder(digest.length * 2);
            for (int i = 0; i < digest.length; i++) {
                int v = digest[i] & 0xFF;
                if (v < 16) sb.append('0');
                sb.append(Integer.toHexString(v));
            }
            return sb.toString();
        } catch (Throwable ignored) {
            return Integer.toHexString(norm.hashCode());
        }
    }

    /**
     * Fetches synced lyrics asynchronously and invokes {@code listener} on the main thread
     * (or current worker thread when no main looper is present).
     */
    public static void fetchAsync(final Context ctx, final String title, final String artist, final Listener listener) {
        if (listener == null) return;
        final String t = safeTrim(title);
        final String a = safeTrim(artist);
        final String key = cacheKey(t, a);
        if (t.length() == 0) {
            deliver(listener, key, Collections.<ChinaCarMedia.LrcLine>emptyList(), "none");
            return;
        }

        CacheEntry mem = getMem(key);
        if (mem != null) {
            deliver(listener, key, new ArrayList<ChinaCarMedia.LrcLine>(mem.lines), mem.source);
            return;
        }

        final Context app = ctx != null && ctx.getApplicationContext() != null ? ctx.getApplicationContext() : ctx;
        final File cacheDir = app != null ? safeCacheDir(app) : null;

        EXECUTOR.execute(new Runnable() {
            @Override
            public void run() {
                if (app != null) {
                    try { Net.init(app); } catch (Throwable ignored) { }
                }

                // 1. Disk cache
                if (cacheDir != null) {
                    String diskLrc = readDiskCache(cacheDir, key);
                    if (diskLrc != null && diskLrc.length() > 0) {
                        List<ChinaCarMedia.LrcLine> parsed = ChinaCarMedia.parseLrc(diskLrc);
                        if (!parsed.isEmpty()) {
                            putMem(key, parsed, "cache");
                            deliver(listener, key, new ArrayList<ChinaCarMedia.LrcLine>(parsed), "cache");
                            return;
                        }
                    }
                }

                // 2. NetEase Cloud Music search + lyric API
                String rawLrc = fetchFromNetease(t, a);
                String source = "netease";
                List<ChinaCarMedia.LrcLine> parsed = ChinaCarMedia.parseLrc(rawLrc);

                // 3. LRCLIB fallback
                if (parsed.isEmpty()) {
                    rawLrc = fetchFromLrclib(t, a);
                    source = "lrclib";
                    parsed = ChinaCarMedia.parseLrc(rawLrc);
                }

                if (!parsed.isEmpty()) {
                    if (cacheDir != null) writeDiskCache(cacheDir, key, rawLrc);
                    putMem(key, parsed, source);
                    deliver(listener, key, new ArrayList<ChinaCarMedia.LrcLine>(parsed), source);
                } else {
                    putMem(key, Collections.<ChinaCarMedia.LrcLine>emptyList(), "none");
                    deliver(listener, key, Collections.<ChinaCarMedia.LrcLine>emptyList(), "none");
                }
            }
        });
    }

    // ── Pure JSON & demo helpers (JVM unit-testable) ──

    /**
     * Extracts the first song ID from a NetEase Cloud Music search JSON response, or {@code -1}.
     */
    public static long parseNeteaseSearchSongId(String json) {
        return parseNeteaseSearchSongId(json, "", "");
    }

    /**
     * Scores candidate songs from a NetEase Cloud Music search JSON response by title & artist match.
     */
    public static long parseNeteaseSearchSongId(String json, String wantTitle, String wantArtist) {
        if (json == null || json.length() == 0) return -1L;
        try {
            JSONObject root = new JSONObject(json);
            JSONObject result = root.optJSONObject("result");
            if (result == null) return -1L;
            JSONArray songs = result.optJSONArray("songs");
            if (songs == null || songs.length() == 0) return -1L;

            String wt = cleanKeyPart(cleanSearchTitle(wantTitle));
            String wa = cleanKeyPart(wantArtist);
            long bestId = -1L;
            int bestScore = Integer.MIN_VALUE;

            for (int i = 0; i < songs.length(); i++) {
                JSONObject s = songs.optJSONObject(i);
                if (s == null || s.isNull("id")) continue;
                long id = s.optLong("id", -1L);
                if (id <= 0L) continue;
                int score = (songs.length() - i); // slight preference for earlier rank
                String name = cleanKeyPart(s.optString("name", ""));
                if (wt.length() > 0) {
                    if (name.equals(wt)) score += 60;
                    else if (name.contains(wt) || wt.contains(name)) score += 30;
                }
                if (wa.length() > 0) {
                    JSONArray artists = s.optJSONArray("artists");
                    if (artists == null) artists = s.optJSONArray("ar");
                    if (artists != null) {
                        for (int j = 0; j < artists.length(); j++) {
                            JSONObject ao = artists.optJSONObject(j);
                            String an = ao != null ? cleanKeyPart(ao.optString("name", "")) : "";
                            if (an.length() > 0 && (wa.contains(an) || an.contains(wa))) {
                                score += 40;
                                break;
                            }
                        }
                    }
                }
                if (score > bestScore) {
                    bestScore = score;
                    bestId = id;
                }
            }
            return bestId;
        } catch (Throwable ignored) {
            return -1L;
        }
    }

    /** Strips common NetEase/QQ suffixes like "(Live)", "（电影《...》主题曲）", "[Hi-Res]" for retry searches. */
    public static String cleanSearchTitle(String raw) {
        if (raw == null) return "";
        String s = raw.trim();
        s = s.replaceAll("\\s*[\\(（\\[【][^\\)）\\]】]{1,40}[\\)）\\]】]\\s*$", "");
        s = s.replaceAll("\\s*-\\s*(网易云音乐|QQ音乐|酷我音乐|汽水音乐).*$", "");
        return s.trim();
    }

    /**
     * Extracts {@code lrc.lyric} (falling back to {@code tlyric.lyric}) from a NetEase lyric JSON response.
     */
    public static String parseNeteaseLyricJson(String json) {
        if (json == null || json.length() == 0) return "";
        try {
            JSONObject root = new JSONObject(json);
            JSONObject lrc = root.optJSONObject("lrc");
            if (lrc != null && !lrc.isNull("lyric")) {
                String v = safeTrim(lrc.optString("lyric", ""));
                if (v.length() > 0) return v;
            }
            JSONObject tlyric = root.optJSONObject("tlyric");
            if (tlyric != null && !tlyric.isNull("lyric")) {
                return safeTrim(tlyric.optString("lyric", ""));
            }
            return "";
        } catch (Throwable ignored) {
            return "";
        }
    }

    /**
     * Extracts {@code syncedLyrics} from an LRCLIB JSON object or search array response, or {@code ""}.
     */
    public static String parseLrclibJson(String json) {
        if (json == null || json.length() == 0) return "";
        String trimmed = json.trim();
        try {
            if (trimmed.startsWith("[")) {
                JSONArray arr = new JSONArray(trimmed);
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject item = arr.optJSONObject(i);
                    if (item == null || item.isNull("syncedLyrics")) continue;
                    String v = safeTrim(item.optString("syncedLyrics", ""));
                    if (v.length() > 0) return v;
                }
                return "";
            }
            JSONObject root = new JSONObject(trimmed);
            if (root.isNull("syncedLyrics")) return "";
            return safeTrim(root.optString("syncedLyrics", ""));
        } catch (Throwable ignored) {
            return "";
        }
    }

    /**
     * Original Chinese night-drive / blue-whale ocean breeze demo LRC (00:00–01:04)
     * so emulator previews display silky multi-line synced lyrics with zero external apps.
     */
    public static String buildDemoTrackLrc() {
        return "[ti:海风与鲸歌]\n"
                + "[ar:深蓝领航员]\n"
                + "[al:HanSpace 2.0 夜间巡航]\n"
                + "[00:00.00]深蓝色的夜风 轻轻掠过前挡玻璃\n"
                + "[00:04.00]仪表盘像星海 映亮前方的路标\n"
                + "[00:08.00]远处的海岸线 亮起一串暖橘灯火\n"
                + "[00:12.00]大肥鱼摆着尾巴 陪你穿过城市高架\n"
                + "[00:16.00]动能回收悄悄把晚风 折进电池里\n"
                + "[00:20.00]每一公里都安静得 像鲸鱼游过深海\n"
                + "[00:24.00]听潮汐拍打着声浪 在座舱里慢慢散开\n"
                + "[00:28.00]霓虹倒映在水面 节奏恰好踩在心跳上\n"
                + "[00:32.00]如果今晚雾气有点重 绿净就为你吹散它\n"
                + "[00:36.00]方向盘握在掌心 安心把远方交给导航\n"
                + "[00:40.00]从深圳湾到梧桐山 夜色被拉成温柔弧线\n"
                + "[00:44.00]副驾屏幕闪烁微光 像浪尖跃起的星屑\n"
                + "[00:48.00]哪怕前面还有十个红灯 也不必着急赶路\n"
                + "[00:52.00]把空调调成刚刚好的二十三度\n"
                + "[00:56.00]听一曲海风与鲸歌 等灯火一盏盏点亮\n"
                + "[01:00.00]晚安，夜行者，我们下一站再见\n"
                + "[01:04.00]深蓝巡航 · 鲸歌轻响\n";
    }

    // ── Network sources ──

    private static String fetchFromNetease(String title, String artist) {
        String cleanedTitle = cleanSearchTitle(title);
        String primaryQuery = (title + " " + artist).trim();
        long songId = searchNeteaseSongId(primaryQuery, title, artist);
        if (songId <= 0L && cleanedTitle.length() > 0 && !cleanedTitle.equals(title)) {
            songId = searchNeteaseSongId((cleanedTitle + " " + artist).trim(), cleanedTitle, artist);
        }
        if (songId <= 0L && artist.length() > 0) {
            songId = searchNeteaseSongId(cleanedTitle.length() > 0 ? cleanedTitle : title, cleanedTitle, "");
        }
        if (songId <= 0L) return "";
        try {
            String lyricUrl = "https://music.163.com/api/song/lyric?id=" + songId + "&lv=1&tv=-1";
            String lyricJson = httpGetText(lyricUrl, "https://music.163.com/", BROWSER_UA, "appver=2.7.1.198277; os=pc");
            return parseNeteaseLyricJson(lyricJson);
        } catch (Throwable ignored) {
            return "";
        }
    }

    private static long searchNeteaseSongId(String query, String title, String artist) {
        if (query == null || query.trim().length() == 0) return -1L;
        String[] endpoints = {
            "https://music.163.com/api/search/get?type=1&limit=5&s=" + enc(query),
            "https://music.163.com/api/search/get/web?s=" + enc(query) + "&type=1&limit=5"
        };
        for (int i = 0; i < endpoints.length; i++) {
            try {
                String json = httpGetText(endpoints[i], "https://music.163.com/", BROWSER_UA, "appver=2.7.1.198277; os=pc");
                long id = parseNeteaseSearchSongId(json, title, artist);
                if (id > 0L) return id;
            } catch (Throwable ignored) { }
        }
        return -1L;
    }

    private static String fetchFromLrclib(String title, String artist) {
        String ua = "HanSpace/4.3 (Android head unit cockpit)";
        try {
            if (artist.length() > 0) {
                String url = "https://lrclib.net/api/get?track_name=" + enc(title)
                        + "&artist_name=" + enc(artist);
                String lrc = parseLrclibJson(httpGetText(url, null, ua, null));
                if (lrc.length() > 0) return lrc;
            }
            String q = (cleanSearchTitle(title) + " " + artist).trim();
            String searchUrl = "https://lrclib.net/api/search?q=" + enc(q.length() > 0 ? q : title);
            return parseLrclibJson(httpGetText(searchUrl, null, ua, null));
        } catch (Throwable ignored) {
            return "";
        }
    }

    private static String httpGetText(String url, String referer, String ua, String cookie) throws Exception {
        HttpURLConnection conn = Net.open(url, TIMEOUT_MS);
        if (ua != null && ua.length() > 0) conn.setRequestProperty("User-Agent", ua);
        if (referer != null && referer.length() > 0) conn.setRequestProperty("Referer", referer);
        if (cookie != null && cookie.length() > 0) conn.setRequestProperty("Cookie", cookie);
        conn.setRequestProperty("Accept", "application/json, text/plain, */*");
        try {
            int code = conn.getResponseCode();
            if (code != 200) return "";
            InputStream in = conn.getInputStream();
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int total = 0;
            int n;
            while ((n = in.read(buf)) > 0) {
                total += n;
                if (total > MAX_BODY_BYTES) break;
                out.write(buf, 0, n);
            }
            in.close();
            return new String(out.toByteArray(), "UTF-8");
        } finally {
            conn.disconnect();
        }
    }

    // ── Memory & disk cache ──

    private static CacheEntry getMem(String key) {
        synchronized (MEM_CACHE) {
            CacheEntry entry = MEM_CACHE.get(key);
            if (entry == null) return null;
            if (entry.lines.isEmpty() && System.currentTimeMillis() - entry.storedAtMs > NEGATIVE_CACHE_MS) {
                MEM_CACHE.remove(key);
                return null;
            }
            return entry;
        }
    }

    private static void putMem(String key, List<ChinaCarMedia.LrcLine> lines, String source) {
        List<ChinaCarMedia.LrcLine> safe = Collections.unmodifiableList(new ArrayList<ChinaCarMedia.LrcLine>(lines));
        synchronized (MEM_CACHE) {
            MEM_CACHE.put(key, new CacheEntry(safe, source, System.currentTimeMillis()));
        }
    }

    private static File safeCacheDir(Context ctx) {
        try {
            File base = ctx.getCacheDir();
            if (base == null) return null;
            return new File(base, "lyrics");
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static String readDiskCache(File dir, String key) {
        File f = new File(dir, key + ".lrc");
        if (!f.exists() || f.length() <= 0L || f.length() > MAX_BODY_BYTES) return null;
        FileInputStream fis = null;
        try {
            fis = new FileInputStream(f);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = fis.read(buf)) > 0) out.write(buf, 0, n);
            f.setLastModified(System.currentTimeMillis());
            return new String(out.toByteArray(), "UTF-8");
        } catch (Throwable ignored) {
            return null;
        } finally {
            if (fis != null) {
                try { fis.close(); } catch (Throwable ignored) { }
            }
        }
    }

    private static synchronized void writeDiskCache(File dir, String key, String rawLrc) {
        if (rawLrc == null || rawLrc.length() == 0) return;
        File target = new File(dir, key + ".lrc");
        File tmp = new File(dir, key + ".tmp");
        FileOutputStream fos = null;
        try {
            if (!dir.exists() && !dir.mkdirs()) return;
            fos = new FileOutputStream(tmp);
            fos.write(rawLrc.getBytes("UTF-8"));
            fos.flush();
            fos.close();
            fos = null;
            if (target.exists()) target.delete();
            tmp.renameTo(target);
            pruneDiskCache(dir);
        } catch (Throwable ignored) {
            try { if (tmp.exists()) tmp.delete(); } catch (Throwable ignored2) { }
        } finally {
            if (fos != null) {
                try { fos.close(); } catch (Throwable ignored) { }
            }
        }
    }

    private static void pruneDiskCache(File dir) {
        File[] files = dir.listFiles();
        if (files == null || files.length <= MAX_DISK_FILES) return;
        List<File> lrcFiles = new ArrayList<File>();
        for (int i = 0; i < files.length; i++) {
            File f = files[i];
            if (f != null && f.isFile() && f.getName().endsWith(".lrc")) lrcFiles.add(f);
        }
        if (lrcFiles.size() <= MAX_DISK_FILES) return;
        File[] arr = lrcFiles.toArray(new File[lrcFiles.size()]);
        Arrays.sort(arr, new Comparator<File>() {
            @Override
            public int compare(File a, File b) {
                long ta = a.lastModified();
                long tb = b.lastModified();
                return ta < tb ? -1 : (ta > tb ? 1 : 0);
            }
        });
        int toDelete = arr.length - MAX_DISK_FILES;
        for (int i = 0; i < toDelete; i++) {
            try { arr[i].delete(); } catch (Throwable ignored) { }
        }
    }

    private static void deliver(final Listener listener, final String key,
                                final List<ChinaCarMedia.LrcLine> lines, final String source) {
        try {
            Looper main = Looper.getMainLooper();
            if (main != null) {
                new Handler(main).post(new Runnable() {
                    @Override
                    public void run() {
                        listener.onLyrics(key, lines, source);
                    }
                });
                return;
            }
        } catch (Throwable ignored) { }
        listener.onLyrics(key, lines, source);
    }

    private static String cleanKeyPart(String s) {
        if (s == null) return "";
        return s.trim().replaceAll("\\s+", " ").toLowerCase(Locale.US);
    }

    private static String enc(String s) {
        try {
            return URLEncoder.encode(s == null ? "" : s, "UTF-8").replace("+", "%20");
        } catch (Throwable ignored) {
            return s == null ? "" : s;
        }
    }

    private static String safeTrim(String s) {
        return s == null ? "" : s.trim();
    }
}
