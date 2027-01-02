package com.stradaos.hanspace;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * L2 Bidirectional DSH-Go native Memory client + Zero-Config Capability Discovery (Wave 9 Module B).
 *
 * Online-first: when a DSH-Go host is configured and advertises {@code capabilities.memory == true},
 * performs pre-turn/pre-speech recall with a strict 1200ms timeout and async post-turn capture.
 * Offline/404/timeout: silently degrades to {@link DshGoLocalMemoryStore} without errors or latency penalty.
 *
 * Layer contract: L2 — depends ONLY on HanPrefs, DshGoProviders, DshGoLocalMemoryStore, and Net.
 * Pure Java 8 / minSdk 16 compatible. Never transmits or stores plaintext API keys.
 */
public final class DshGoMemoryClient {

    public static final String DEFAULT_MEMORY_RECALL_PATH = "/api/dsh/v1/memory/recall";
    public static final String DEFAULT_MEMORY_CAPTURE_PATH = "/api/dsh/v1/memory/capture";
    public static final String DEFAULT_PROACTIVE_EVALUATE_PATH = "/api/dsh/v1/proactive/evaluate";
    public static final String DEFAULT_PROACTIVE_FEEDBACK_PATH = "/api/dsh/v1/proactive/feedback";

    public static final int RECALL_TIMEOUT_MS = 1200;
    public static final int CAPTURE_TIMEOUT_MS = 4500;
    public static final int CAPABILITIES_TIMEOUT_MS = 2500;
    public static final long CAPABILITIES_TTL_MS = 10L * 60_000L;
    public static final long HOT_RECALL_TTL_MS = 5L * 60_000L;
    public static final int DEFAULT_MAX_RECALL_BYTES = 1500;

    public static final class RemoteCapabilities {
        public final String baseUrl;
        public final String tokenHash;
        public final boolean reachable;
        public final boolean prompt;
        public final boolean memory;
        public final boolean proactive;
        public final boolean mcpCallback;
        public final String memoryRecallPath;
        public final String memoryCapturePath;
        public final String proactiveEvaluatePath;
        public final String proactiveFeedbackPath;
        public final long fetchedAtMs;

        public RemoteCapabilities(String baseUrl, boolean reachable, boolean prompt,
                                  boolean memory, boolean proactive, boolean mcpCallback,
                                  String memoryRecallPath, String memoryCapturePath,
                                  String proactiveEvaluatePath, String proactiveFeedbackPath,
                                  long fetchedAtMs) {
            this(baseUrl, "", reachable, prompt, memory, proactive, mcpCallback,
                    memoryRecallPath, memoryCapturePath, proactiveEvaluatePath, proactiveFeedbackPath, fetchedAtMs);
        }

        public RemoteCapabilities(String baseUrl, String tokenHash, boolean reachable, boolean prompt,
                                  boolean memory, boolean proactive, boolean mcpCallback,
                                  String memoryRecallPath, String memoryCapturePath,
                                  String proactiveEvaluatePath, String proactiveFeedbackPath,
                                  long fetchedAtMs) {
            this.baseUrl = safe(baseUrl);
            this.tokenHash = safe(tokenHash);
            this.reachable = reachable;
            this.prompt = prompt;
            this.memory = memory;
            this.proactive = proactive;
            this.mcpCallback = mcpCallback;
            this.memoryRecallPath = sanitizeRelativePath(memoryRecallPath, DEFAULT_MEMORY_RECALL_PATH);
            this.memoryCapturePath = sanitizeRelativePath(memoryCapturePath, DEFAULT_MEMORY_CAPTURE_PATH);
            this.proactiveEvaluatePath = sanitizeRelativePath(proactiveEvaluatePath, DEFAULT_PROACTIVE_EVALUATE_PATH);
            this.proactiveFeedbackPath = sanitizeRelativePath(proactiveFeedbackPath, DEFAULT_PROACTIVE_FEEDBACK_PATH);
            this.fetchedAtMs = fetchedAtMs;
        }

        public static RemoteCapabilities unavailable(String baseUrl, String tokenHash, long nowMs) {
            return new RemoteCapabilities(baseUrl, tokenHash, false, false, false, false, false,
                    DEFAULT_MEMORY_RECALL_PATH, DEFAULT_MEMORY_CAPTURE_PATH,
                    DEFAULT_PROACTIVE_EVALUATE_PATH, DEFAULT_PROACTIVE_FEEDBACK_PATH, nowMs);
        }

        public static RemoteCapabilities unavailable(String baseUrl, long nowMs) {
            return unavailable(baseUrl, "", nowMs);
        }
    }

    private static final int MAX_RESP_BYTES = 131072;
    private static final Object CAP_LOCK = new Object();
    private static final java.util.concurrent.atomic.AtomicBoolean FLUSH_IN_PROGRESS =
            new java.util.concurrent.atomic.AtomicBoolean(false);
    private static volatile RemoteCapabilities cachedCaps;
    private static volatile String hotRecallSummary = "";
    private static volatile long hotRecallAtMs = 0L;
    private static volatile DshGoLocalMemoryStore sharedLocalStore;

    private DshGoMemoryClient() { }

    public static synchronized DshGoLocalMemoryStore getLocalStore(Context ctx) {
        if (sharedLocalStore == null && ctx != null) {
            sharedLocalStore = new DshGoLocalMemoryStore(ctx.getApplicationContext());
        }
        return sharedLocalStore;
    }

    /** Reloads cached local memories from disk/SharedPreferences after HanConfigVault restore. */
    public static void reloadLocalStore(Context ctx) {
        DshGoLocalMemoryStore store = getLocalStore(ctx);
        if (store != null) store.reloadFromStorage();
    }

    /** Clears cached remote capabilities & hot recall summary (e.g. after remote URL/token update). */
    public static void invalidateCapabilitiesCache() {
        synchronized (CAP_LOCK) {
            cachedCaps = null;
            hotRecallSummary = "";
            hotRecallAtMs = 0L;
        }
    }

    /** Test hook to reset static capability/hot caches cleanly between JVM test cases. */
    public static void resetCachesForTest() {
        synchronized (CAP_LOCK) {
            cachedCaps = null;
            hotRecallSummary = "";
            hotRecallAtMs = 0L;
            sharedLocalStore = null;
        }
    }

    public static boolean isRemoteLinkEnabled(Context ctx, DshGoProviders.Config cfg) {
        if (cfg == null || !cfg.hasConfiguredRemoteHost()) return false;
        if (cfg.isCarDshGo() || cfg.isRemote()) return true;
        SharedPreferences sp = HanPrefs.open(ctx);
        return sp == null || sp.getBoolean(HanPrefs.KEY_DSHGO_MEMORY_PA_LINK, true);
    }

    /** Pure JVM-testable parser for GET {remoteBase}/dsh-go/v1/capabilities. */
    public static RemoteCapabilities parseCapabilitiesJson(String baseUrl, String json, long nowMs) {
        return parseCapabilitiesJson(baseUrl, "", json, nowMs);
    }

    static RemoteCapabilities parseCapabilitiesJson(String baseUrl, String tokenHash, String json, long nowMs) {
        if (json == null || json.trim().length() == 0) {
            return RemoteCapabilities.unavailable(baseUrl, tokenHash, nowMs);
        }
        try {
            JSONObject root = new JSONObject(json);
            JSONObject caps = root.optJSONObject("capabilities");
            JSONObject eps = root.optJSONObject("endpoints");
            boolean prompt = caps != null ? caps.optBoolean("prompt", true) : root.has("runtime");
            boolean memory = caps != null && caps.optBoolean("memory", false);
            boolean proactive = caps != null && caps.optBoolean("proactive", false);
            boolean mcp = caps != null && caps.optBoolean("mcp_callback", false);
            String recallPath = eps != null ? eps.optString("memory_recall", DEFAULT_MEMORY_RECALL_PATH) : DEFAULT_MEMORY_RECALL_PATH;
            String capturePath = eps != null ? eps.optString("memory_capture", DEFAULT_MEMORY_CAPTURE_PATH) : DEFAULT_MEMORY_CAPTURE_PATH;
            String evalPath = eps != null ? eps.optString("proactive_evaluate", DEFAULT_PROACTIVE_EVALUATE_PATH) : DEFAULT_PROACTIVE_EVALUATE_PATH;
            String fbPath = eps != null ? eps.optString("proactive_feedback", DEFAULT_PROACTIVE_FEEDBACK_PATH) : DEFAULT_PROACTIVE_FEEDBACK_PATH;
            return new RemoteCapabilities(baseUrl, tokenHash, true, prompt, memory, proactive, mcp,
                    recallPath, capturePath, evalPath, fbPath, nowMs);
        } catch (Throwable ignored) {
            return RemoteCapabilities.unavailable(baseUrl, tokenHash, nowMs);
        }
    }

    /** Discovers DSH-Go host capabilities with a 10-minute cache; silently returns unavailable on 404/error. */
    public static RemoteCapabilities discoverCapabilities(DshGoProviders.Config cfg, boolean forceRefresh) {
        return discoverCapabilities(cfg, forceRefresh, CAPABILITIES_TIMEOUT_MS);
    }

    public static RemoteCapabilities discoverCapabilities(DshGoProviders.Config cfg, boolean forceRefresh, int timeoutMs) {
        long now = System.currentTimeMillis();
        if (cfg == null || !cfg.hasConfiguredRemoteHost()) {
            return RemoteCapabilities.unavailable("", "", now);
        }
        String base = cfg.resolvedRemoteUrl();
        String tokHash = tokenFingerprint(cfg.remoteToken);
        synchronized (CAP_LOCK) {
            if (!forceRefresh && cachedCaps != null
                    && base.equals(cachedCaps.baseUrl)
                    && tokHash.equals(cachedCaps.tokenHash)) {
                long age = now - cachedCaps.fetchedAtMs;
                if (age >= 0L && age < CAPABILITIES_TTL_MS) {
                    return cachedCaps;
                }
            }
        }
        int effTimeout = timeoutMs > 50 ? timeoutMs : CAPABILITIES_TIMEOUT_MS;
        RemoteCapabilities probed = probeCapabilitiesHttp(base, cfg.remoteToken, tokHash, now, effTimeout);
        synchronized (CAP_LOCK) {
            cachedCaps = probed;
        }
        return probed;
    }

    private static RemoteCapabilities probeCapabilitiesHttp(String base, String token, String tokHash, long now, int timeoutMs) {
        HttpURLConnection conn = null;
        try {
            String url = joinSameOriginPath(base, "/dsh-go/v1/capabilities");
            if (url.length() == 0) return RemoteCapabilities.unavailable(base, tokHash, now);
            int half = Math.max(150, timeoutMs / 2);
            conn = Net.open(url, half);
            conn.setInstanceFollowRedirects(false);
            conn.setConnectTimeout(half);
            conn.setReadTimeout(Math.max(150, timeoutMs - half));
            conn.setRequestMethod("GET");
            conn.setRequestProperty("Accept", "application/json");
            if (DshGoProviders.nonEmpty(token)) {
                conn.setRequestProperty("Authorization", "Bearer " + token.trim());
            }
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) {
                return RemoteCapabilities.unavailable(base, tokHash, now);
            }
            String body = readAll(conn.getInputStream());
            return parseCapabilitiesJson(base, tokHash, body, now);
        } catch (Throwable ignored) {
            return RemoteCapabilities.unavailable(base, tokHash, now);
        } finally {
            if (conn != null) {
                try { conn.disconnect(); } catch (Throwable ignored) { }
            }
        }
    }

    /**
     * Pre-turn / pre-speech unconditional recall with strict shared 1200ms remote deadline
     * across both capability discovery and recall POST.
     * Falls back seamlessly to hot cache (5 min TTL) or {@link DshGoLocalMemoryStore}.
     */
    public static String recallSummary(Context ctx, DshGoProviders.Config cfg,
                                       String query, JSONObject vehicleContext, int maxBytes) {
        return recallSummary(ctx, cfg, getLocalStore(ctx), query, vehicleContext, maxBytes, RECALL_TIMEOUT_MS);
    }

    /** Injectable overload for pure JVM tests with custom store & timeout. */
    public static String recallSummary(Context ctx, DshGoProviders.Config cfg,
                                       DshGoLocalMemoryStore localStore,
                                       String query, JSONObject vehicleContext,
                                       int maxBytes, int timeoutMs) {
        int budget = maxBytes > 128 ? maxBytes : DEFAULT_MAX_RECALL_BYTES;
        int effTimeout = timeoutMs > 100 ? timeoutMs : RECALL_TIMEOUT_MS;
        long startMs = System.currentTimeMillis();
        long deadlineMs = startMs + effTimeout;

        if (isRemoteLinkEnabled(ctx, cfg)) {
            int capBudget = Math.max(200, Math.min(600, effTimeout / 2));
            RemoteCapabilities caps = discoverCapabilities(cfg, false, capBudget);
            long remMs = deadlineMs - System.currentTimeMillis();
            if (caps.reachable && caps.memory && remMs >= 150L) {
                String remoteText = fetchRemoteRecall(cfg, caps, localStore, query, vehicleContext, budget, (int) remMs);
                if (remoteText.length() > 0) {
                    hotRecallSummary = remoteText;
                    hotRecallAtMs = System.currentTimeMillis();
                    return remoteText;
                }
            }
        }

        long now = System.currentTimeMillis();
        long hotAge = now - hotRecallAtMs;
        if (hotRecallSummary.length() > 0 && hotAge >= 0L && hotAge < HOT_RECALL_TTL_MS) {
            return trimToUtf8Bytes(hotRecallSummary, budget);
        }
        return localStore != null ? localStore.recallFormatted(query, budget) : "";
    }

    private static String fetchRemoteRecall(DshGoProviders.Config cfg, RemoteCapabilities caps,
                                            DshGoLocalMemoryStore localStore,
                                            String query, JSONObject vehicleContext,
                                            int maxBytes, int timeoutMs) {
        HttpURLConnection conn = null;
        try {
            String url = joinSameOriginPath(cfg.resolvedRemoteUrl(), caps.memoryRecallPath);
            if (url.length() == 0) return "";
            JSONObject body = new JSONObject();
            put(body, "query", DshGoProviders.scrubSecrets(safe(query)));
            put(body, "source", "byd-han-dmi");
            put(body, "max_bytes", maxBytes);
            if (vehicleContext != null && vehicleContext.length() > 0) {
                put(body, "vehicle_context", new JSONObject(DshGoProviders.scrubSecrets(vehicleContext.toString())));
            }
            byte[] payload = body.toString().getBytes("UTF-8");

            int connTo = Math.max(120, Math.min(timeoutMs / 2, 500));
            int readTo = Math.max(120, timeoutMs - connTo);
            conn = Net.open(url, timeoutMs);
            conn.setInstanceFollowRedirects(false);
            conn.setConnectTimeout(connTo);
            conn.setReadTimeout(readTo);
            conn.setRequestMethod("POST");
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
            conn.setRequestProperty("Accept", "application/json");
            if (DshGoProviders.nonEmpty(cfg.remoteToken)) {
                conn.setRequestProperty("Authorization", "Bearer " + cfg.remoteToken.trim());
            }
            conn.setFixedLengthStreamingMode(payload.length);
            OutputStream os = conn.getOutputStream();
            os.write(payload);
            os.flush();
            os.close();

            int code = conn.getResponseCode();
            if (code == 404) {
                markMemoryUnsupported(cfg.resolvedRemoteUrl());
                return "";
            }
            if (code < 200 || code >= 300) return "";
            String resp = readAll(conn.getInputStream());
            return parseRecallResponse(resp, localStore, maxBytes);
        } catch (Throwable ignored) {
            return "";
        } finally {
            if (conn != null) {
                try { conn.disconnect(); } catch (Throwable ignored) { }
            }
        }
    }

    /** Pure JVM-testable parser for remote /api/dsh/v1/memory/recall JSON. */
    public static String parseRecallResponse(String json, DshGoLocalMemoryStore localStore, int maxBytes) {
        if (json == null || json.trim().length() == 0) return "";
        try {
            JSONObject root = new JSONObject(json);
            if (!root.optBoolean("ok", true)) return "";
            String profile = DshGoProviders.scrubSecrets(root.optString("profile_summary", "").trim());
            JSONArray arr = root.optJSONArray("memories");
            List<DshGoLocalMemoryStore.MemoryItem> durableItems = new ArrayList<DshGoLocalMemoryStore.MemoryItem>();
            StringBuilder sb = new StringBuilder();
            if (profile.length() > 0) {
                sb.append(profile).append("\n");
            }
            if (arr != null) {
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject m = arr.optJSONObject(i);
                    if (m == null) continue;
                    String rawType = safe(m.optString("type", ""));
                    if (rawType.length() == 0) rawType = safe(m.optString("tag", ""));
                    DshGoLocalMemoryStore.MemoryItem item = DshGoLocalMemoryStore.MemoryItem.fromJson(m);
                    if (item == null) continue;
                    // Only mirror durable memory categories locally; never let raw turn logs evict owner memories.
                    if (isDurableMemoryType(rawType)) {
                        durableItems.add(item);
                    }
                    sb.append("- [").append(DshGoLocalMemoryStore.typeLabelZh(item.type))
                      .append("] ").append(item.text).append("\n");
                }
            }
            if (sb.length() == 0) {
                String fallbackSummary = DshGoProviders.scrubSecrets(root.optString("summary", "").trim());
                if (fallbackSummary.length() > 0) sb.append(fallbackSummary);
            }
            if (localStore != null && !durableItems.isEmpty()) {
                localStore.mergeRemoteMemories(durableItems);
            }
            return trimToUtf8Bytes(sb.toString().trim(), maxBytes);
        } catch (Throwable ignored) {
            return "";
        }
    }

    private static boolean isDurableMemoryType(String rawType) {
        if (rawType == null || rawType.length() == 0) return true;
        String t = rawType.trim().toLowerCase(Locale.US);
        return DshGoLocalMemoryStore.TYPE_USER.equals(t)
                || DshGoLocalMemoryStore.TYPE_PREFERENCE.equals(t)
                || DshGoLocalMemoryStore.TYPE_PLACE.equals(t)
                || DshGoLocalMemoryStore.TYPE_FACT.equals(t);
    }

    /**
     * Async post-turn memory capture (never blocks voice/UI).
     * Scrubs secrets before transmitting and also flushes pending offline memories when reconnected.
     */
    public static void captureTurnAsync(final Context ctx, final DshGoProviders.Config cfg,
                                        final String channel, final String userText,
                                        final String assistantText, final JSONObject vehicleContext) {
        final String u = DshGoProviders.scrubSecrets(safe(userText));
        final String a = DshGoProviders.scrubSecrets(safe(assistantText));
        if (u.length() == 0 && a.length() == 0) return;
        if (!isRemoteLinkEnabled(ctx, cfg)) return;

        final Context app = ctx != null ? ctx.getApplicationContext() : null;
        final DshGoProviders.Config snapCfg = cfg.copy();
        Thread t = new Thread(new Runnable() {
            @Override public void run() {
                try {
                    RemoteCapabilities caps = discoverCapabilities(snapCfg, false);
                    if (!caps.reachable || !caps.memory) return;
                    JSONObject payload = new JSONObject();
                    put(payload, "source", "byd-han-dmi");
                    put(payload, "channel", safe(channel).length() > 0 ? channel : "text");
                    put(payload, "user_text", u);
                    put(payload, "assistant_text", a);
                    put(payload, "timestamp_ms", System.currentTimeMillis());
                    if (vehicleContext != null && vehicleContext.length() > 0) {
                        put(payload, "vehicle_context", new JSONObject(DshGoProviders.scrubSecrets(vehicleContext.toString())));
                    }
                    postJson(snapCfg, caps.memoryCapturePath, payload, CAPTURE_TIMEOUT_MS);
                    flushPendingLocalMemories(app, snapCfg, caps);
                } catch (Throwable ignored) { }
            }
        }, "dshgo-mem-capture");
        t.setDaemon(true);
        t.start();
    }

    /** Saves an explicit owner memory locally (vault-backed, pinned) and asynchronously mirrors to DSH-Go host. */
    public static String saveExplicitMemory(Context ctx, String type, String text) {
        String clean = DshGoProviders.scrubSecrets(safe(text));
        if (clean.length() < 2) return "请告诉我需要记住的具体内容。";
        DshGoLocalMemoryStore store = getLocalStore(ctx);
        DshGoProviders.Config cfg = ctx != null ? DshGoProviders.loadConfig(ctx) : new DshGoProviders.Config();
        boolean remoteLinked = isRemoteLinkEnabled(ctx, cfg);
        final DshGoLocalMemoryStore.MemoryItem saved = store != null
                ? store.addOrUpdate(type, clean, remoteLinked) : null;
        hotRecallAtMs = 0L; // Invalidate stale hot summary so next turn immediately sees the new memory.

        if (remoteLinked && saved != null) {
            final Context app = ctx != null ? ctx.getApplicationContext() : null;
            final DshGoProviders.Config snapCfg = cfg.copy();
            Thread t = new Thread(new Runnable() {
                @Override public void run() {
                    try {
                        RemoteCapabilities caps = discoverCapabilities(snapCfg, false);
                        if (!caps.reachable || !caps.memory) return;
                        JSONObject body = new JSONObject();
                        put(body, "source", "byd-han-dmi");
                        put(body, "channel", "explicit");
                        put(body, "memory", saved.toJson());
                        if (postJson(snapCfg, caps.memoryCapturePath, body, CAPTURE_TIMEOUT_MS)) {
                            DshGoLocalMemoryStore ls = getLocalStore(app);
                            if (ls != null) {
                                List<String> ids = new ArrayList<String>();
                                ids.add(saved.id);
                                ls.markSynced(ids);
                            }
                        }
                    } catch (Throwable ignored) { }
                }
            }, "dshgo-mem-save");
            t.setDaemon(true);
            t.start();
        }
        return "好的，已记住「" + clean + "」" + (remoteLinked ? "（已同步本地与 DSH-Go）" : "（已存入本机记忆库）") + "。";
    }

    public static String listMemoriesSummary(Context ctx) {
        DshGoLocalMemoryStore store = getLocalStore(ctx);
        if (store == null) return "当前还没有保存的长期记忆。";
        List<DshGoLocalMemoryStore.MemoryItem> list = store.listAll();
        if (list.isEmpty()) return "当前还没有保存的长期记忆。你可以对我说「记住我空调喜欢 23 度」。";
        StringBuilder sb = new StringBuilder();
        sb.append("我记住了 ").append(list.size()).append(" 条信息：");
        int show = Math.min(8, list.size());
        for (int i = 0; i < show; i++) {
            DshGoLocalMemoryStore.MemoryItem m = list.get(i);
            if (i > 0) sb.append("；");
            sb.append(m.text);
        }
        if (list.size() > show) sb.append(" 等共 ").append(list.size()).append(" 条");
        sb.append("。");
        return sb.toString();
    }

    public static String forgetMemory(Context ctx, String query) {
        final String q = safe(query);
        if (q.length() == 0) return "请告诉我需要遗忘的关键词。";
        DshGoLocalMemoryStore store = getLocalStore(ctx);
        int removed = store != null ? store.forgetByQuery(q) : 0;
        hotRecallAtMs = 0L;
        if (ctx != null) {
            DshGoProviders.Config cfg = DshGoProviders.loadConfig(ctx);
            if (isRemoteLinkEnabled(ctx, cfg)) {
                final DshGoProviders.Config snapCfg = cfg.copy();
                Thread t = new Thread(new Runnable() {
                    @Override public void run() {
                        try {
                            RemoteCapabilities caps = discoverCapabilities(snapCfg, false);
                            if (!caps.reachable || !caps.memory) return;
                            JSONObject body = new JSONObject();
                            put(body, "action", "forget");
                            put(body, "keyword", q);
                            put(body, "source", "byd-han-dmi");
                            postJson(snapCfg, caps.memoryCapturePath, body, CAPTURE_TIMEOUT_MS);
                        } catch (Throwable ignored) { }
                    }
                }, "dshgo-mem-forget");
                t.setDaemon(true);
                t.start();
            }
        }
        if (removed == 0) {
            return "本地记忆中没有找到与「" + q + "」相关的记录。";
        }
        return "已忘掉关于「" + q + "」的 " + removed + " 条记忆。";
    }

    private static void flushPendingLocalMemories(Context ctx, DshGoProviders.Config cfg, RemoteCapabilities caps) {
        if (!FLUSH_IN_PROGRESS.compareAndSet(false, true)) return;
        try {
            DshGoLocalMemoryStore store = getLocalStore(ctx);
            if (store == null) return;
            List<DshGoLocalMemoryStore.MemoryItem> pending = store.listPendingSync();
            if (pending.isEmpty()) return;
            List<String> syncedIds = new ArrayList<String>();
            for (int i = 0; i < pending.size(); i++) {
                DshGoLocalMemoryStore.MemoryItem m = pending.get(i);
                JSONObject body = new JSONObject();
                put(body, "source", "byd-han-dmi");
                put(body, "channel", "offline_sync");
                put(body, "memory", m.toJson());
                if (postJson(cfg, caps.memoryCapturePath, body, CAPTURE_TIMEOUT_MS)) {
                    syncedIds.add(m.id);
                }
            }
            if (!syncedIds.isEmpty()) store.markSynced(syncedIds);
        } finally {
            FLUSH_IN_PROGRESS.set(false);
        }
    }

    private static boolean postJson(DshGoProviders.Config cfg, String path, JSONObject body, int timeoutMs) {
        HttpURLConnection conn = null;
        try {
            String url = joinSameOriginPath(cfg.resolvedRemoteUrl(), path);
            if (url.length() == 0) return false;
            byte[] payload = DshGoProviders.scrubSecrets(body.toString()).getBytes("UTF-8");
            conn = Net.open(url, timeoutMs);
            conn.setInstanceFollowRedirects(false);
            conn.setRequestMethod("POST");
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
            conn.setRequestProperty("Accept", "application/json");
            if (DshGoProviders.nonEmpty(cfg.remoteToken)) {
                conn.setRequestProperty("Authorization", "Bearer " + cfg.remoteToken.trim());
            }
            conn.setFixedLengthStreamingMode(payload.length);
            OutputStream os = conn.getOutputStream();
            os.write(payload);
            os.flush();
            os.close();
            int code = conn.getResponseCode();
            if (code == 404) {
                markMemoryUnsupported(cfg.resolvedRemoteUrl());
                return false;
            }
            return code >= 200 && code < 300;
        } catch (Throwable ignored) {
            return false;
        } finally {
            if (conn != null) {
                try { conn.disconnect(); } catch (Throwable ignored) { }
            }
        }
    }

    private static void markMemoryUnsupported(String base) {
        synchronized (CAP_LOCK) {
            if (cachedCaps != null && base.equals(cachedCaps.baseUrl)) {
                cachedCaps = new RemoteCapabilities(
                        cachedCaps.baseUrl, cachedCaps.tokenHash, cachedCaps.reachable, cachedCaps.prompt,
                        false, cachedCaps.proactive, cachedCaps.mcpCallback,
                        cachedCaps.memoryRecallPath, cachedCaps.memoryCapturePath,
                        cachedCaps.proactiveEvaluatePath, cachedCaps.proactiveFeedbackPath,
                        System.currentTimeMillis());
            }
        }
    }

    /**
     * Strict same-origin relative path validator (P0-1 SSRF/exfiltration guard).
     * Rejects absolute URLs, protocol-relative //, path traversal .., CRLF, or whitespace.
     */
    public static String sanitizeRelativePath(String rawPath, String fallbackPath) {
        String p = safe(rawPath);
        if (p.length() == 0) return fallbackPath;
        if (!p.startsWith("/") || p.startsWith("//")) return fallbackPath;
        if (p.contains("://") || p.contains("..") || p.contains("\\")) return fallbackPath;
        for (int i = 0; i < p.length(); i++) {
            char ch = p.charAt(i);
            if (ch <= 0x20 || ch == 0x7F || ch == '@' || ch == '#') {
                return fallbackPath;
            }
        }
        return p;
    }

    /** Joins a configured remote base URL with a strictly validated relative path (never allows off-origin URLs). */
    public static String joinSameOriginPath(String base, String relativePath) {
        String b = safe(base);
        while (b.endsWith("/")) b = b.substring(0, b.length() - 1);
        if (b.length() == 0) return "";
        String lower = b.toLowerCase(Locale.US);
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) return "";
        String safePath = sanitizeRelativePath(relativePath, "");
        if (safePath.length() == 0) return "";
        return b + safePath;
    }

    private static String tokenFingerprint(String token) {
        String t = safe(token);
        if (t.length() == 0) return "";
        try {
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
            byte[] d = md.digest(t.getBytes("UTF-8"));
            StringBuilder sb = new StringBuilder(16);
            for (int i = 0; i < 8 && i < d.length; i++) {
                int v = d[i] & 0xFF;
                if (v < 16) sb.append('0');
                sb.append(Integer.toHexString(v));
            }
            return sb.toString();
        } catch (Throwable ignored) {
            return String.valueOf(t.hashCode());
        }
    }

    static String trimToUtf8Bytes(String s, int maxBytes) {
        if (s == null || s.length() == 0 || maxBytes <= 0) return "";
        try {
            byte[] full = s.getBytes("UTF-8");
            if (full.length <= maxBytes) return s;
            StringBuilder sb = new StringBuilder();
            int used = 0;
            int i = 0;
            int n = s.length();
            while (i < n) {
                int cp = s.codePointAt(i);
                int charCount = Character.charCount(cp);
                int cpBytes = cp <= 0x7F ? 1 : (cp <= 0x7FF ? 2 : (cp <= 0xFFFF ? 3 : 4));
                if (used + cpBytes > maxBytes) break;
                sb.append(s, i, i + charCount);
                used += cpBytes;
                i += charCount;
            }
            return sb.toString().trim();
        } catch (Throwable ignored) {
            return s.length() > maxBytes ? s.substring(0, maxBytes) : s;
        }
    }

    private static String readAll(InputStream in) {
        if (in == null) return "";
        try {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) > 0) {
                int allow = Math.min(n, MAX_RESP_BYTES - bos.size());
                if (allow > 0) bos.write(buf, 0, allow);
                if (bos.size() >= MAX_RESP_BYTES) break;
            }
            return new String(bos.toByteArray(), "UTF-8");
        } catch (Throwable ignored) {
            return "";
        } finally {
            try { in.close(); } catch (Throwable ignored) { }
        }
    }

    private static String safe(String s) {
        return s == null ? "" : s.trim();
    }

    private static void put(JSONObject o, String k, Object v) {
        try { if (v != null) o.put(k, v); } catch (JSONException ignored) { }
    }
}
