package com.stradaos.hanspace;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Pattern;

/**
 * DSHGO OpenAI-compatible provider registry, SharedPreferences config, and SSE streaming client.
 * Compatible with Java 8 and Android API 16+ (no java.time, List.of, String.isBlank, StandardCharsets).
 */
public final class DshGoProviders {

    public static final String PREF_FILE = HanPrefs.PREF_FILE;
    public static final String PREF_PROVIDER = "dshgo_provider";
    public static final String PREF_BASE_URL = "dshgo_base_url";
    public static final String PREF_MODEL = "dshgo_model";
    public static final String PREF_API_KEY = "dshgo_api_key";
    public static final String PREF_MODE = "dshgo_mode";
    public static final String PREF_REMOTE_URL = "dshgo_remote_url";
    public static final String PREF_REMOTE_TOKEN = "dshgo_remote_token";
    public static final String PREF_LAN_ENABLED = "dshgo_lan_enabled";
    public static final String PREF_BRIDGE_PORT = "dshgo_bridge_port";
    public static final String PREF_BRIDGE_TOKEN = "dshgo_bridge_token";
    public static final String PREF_WHALE_PERSONA = "byd_whale_persona";
    public static final String PREF_VOICE_MODE = "dshgo_voice_mode";
    public static final String PREF_REALTIME_URL = "dshgo_realtime_url";
    public static final String PREF_REALTIME_KEY = "dshgo_realtime_key";
    public static final String PREF_REALTIME_VOICE = "dshgo_realtime_voice";
    public static final String PREF_REALTIME_WEB_SEARCH = "dshgo_realtime_web_search";
    public static final String PREF_REALTIME_VAD_SILENCE_MS = "dshgo_realtime_vad_silence_ms";
    public static final String PREF_REALTIME_VAD_ENERGY = "dshgo_realtime_vad_energy";
    public static final String PREF_REALTIME_IDLE_TIMEOUT_SEC = "dshgo_realtime_idle_sec";
    public static final String PREF_REALTIME_ECHO_GUARD = "dshgo_realtime_echo_guard";
    public static final String PREF_VOICE_AUTO_FALLBACK = "dshgo_voice_auto_fallback";
    public static final String PREF_WAKE_WORD = "dshgo_wake_word";
    public static final String PREF_WAKE_ENABLED = "dshgo_wake_enabled";
    public static final String PREF_CONTINUOUS_DIALOG_SEC = "dshgo_continuous_dialog_sec";
    public static final String PREF_NOWAKE_QUICK = "dshgo_nowake_quick";
    public static final String PREF_AUTO_DRIVE_LAYOUT = HanPrefs.KEY_AUTO_DRIVE_LAYOUT;

    /** Canonical voice mode identifiers (L1 SSOT; aliased by DshGoVoiceEngine). */
    public static final String VOICE_MODE_AUTO = "auto";
    public static final String VOICE_MODE_HYBRID = "hybrid";
    public static final String VOICE_MODE_REALTIME_WS = "realtime_ws";

    public static String normalizeVoiceMode(String mode) {
        if (mode == null) return VOICE_MODE_AUTO;
        String m = mode.trim().toLowerCase(Locale.US);
        if (VOICE_MODE_REALTIME_WS.equals(m)) return VOICE_MODE_REALTIME_WS;
        if (VOICE_MODE_HYBRID.equals(m)) return VOICE_MODE_HYBRID;
        return VOICE_MODE_AUTO;
    }

    public static final String DEFAULT_REALTIME_URL = "wss://api.stepfun.com/v1/realtime?model=stepaudio-3-realtime";
    public static final String DEFAULT_REALTIME_VOICE = "qingchunshaonv";

    public static final String[][] STEPFUN_VOICES = {
        {"qingchunshaonv", "青春少女（推荐·大肥鱼）"},
        {"jingdiannvsheng", "经典女声"},
        {"linjiajiejie", "邻家姐姐"},
        {"livelybreezy-female", "活力女声"},
        {"elegantgentle-female", "高雅女声"},
        {"wenrounansheng", "温柔男声"}
    };

    public static final String MODE_EMBEDDED = "embedded";
    public static final String MODE_OFFLINE = "offline";
    public static final String MODE_REMOTE = "remote";
    /** Unified mode: native BYD car tools fast-path + remote DSH-Go agent orchestration. */
    public static final String MODE_CAR_DSHGO = "car_dshgo";

    public static final int DEFAULT_BRIDGE_PORT = 18765;
    public static final int DEFAULT_TIMEOUT_MS = 60000;
    private static final int MAX_ERROR_BODY_BYTES = 4096;

    private static final Pattern SK_SECRET = Pattern.compile("sk-[A-Za-z0-9_\\-]{8,}");
    private static final Pattern BEARER_SECRET = Pattern.compile("(?i)Bearer\\s+[A-Za-z0-9._\\-]{8,}");
    private static final Pattern KEY_PARAM_SECRET = Pattern.compile("(?i)(api_?key|token|authorization)=([^&\\s\"']+)");

    /** Presets: {id, displayName, baseUrl, defaultModel}. */
    public static final String[][] PRESETS = {
        {"deepseek", "DeepSeek (深度求索)", "https://api.deepseek.com", "deepseek-chat"},
        {"stepfun", "阶跃星辰 (StepFun)", "https://api.stepfun.com/v1", "step-2-mini"},
        {"volcengine", "豆包 (火山方舟)", "https://ark.cn-beijing.volces.com/api/v3", ""},
        {"qwen", "通义千问 (百炼)", "https://dashscope.aliyuncs.com/compatible-mode/v1", "qwen-plus"},
        {"zhipu", "智谱 GLM", "https://open.bigmodel.cn/api/paas/v4", "glm-4-flash"},
        {"moonshot", "Kimi (月之暗面)", "https://api.moonshot.cn/v1", "moonshot-v1-8k"},
        {"siliconflow", "硅基流动 (SiliconFlow)", "https://api.siliconflow.cn/v1", "deepseek-ai/DeepSeek-V3"},
        {"dshgo_remote", "远程 DSH-Go 主机", "http://127.0.0.1:18766", "dsh-remote"},
        {"openai", "OpenAI", "https://api.openai.com/v1", "gpt-4o-mini"},
        {"anthropic", "Claude (Anthropic)", "https://api.anthropic.com/v1", ""},
        {"gemini", "Google Gemini", "https://generativelanguage.googleapis.com/v1beta/openai", ""},
        {"custom", "自定义 OpenAI 兼容接口", "", ""}
    };

    private DshGoProviders() { }

    public static final class Config {
        public String providerId;
        public String baseUrl;
        public String model;
        public String apiKey;
        public String mode;
        public String remoteBaseUrl;
        public String remoteToken;
        public boolean lanEnabled;
        public int bridgePort;
        public String bridgeToken;
        public boolean whalePersona;
        public String voiceMode;
        public String realtimeWsUrl;
        public String realtimeApiKey;
        public String realtimeVoice;
        public boolean realtimeWebSearch;
        public int realtimeVadSilenceMs;
        public int realtimeVadEnergy;
        public int realtimeIdleTimeoutSec;
        public boolean realtimeEchoGuard;
        public boolean voiceAutoFallback;
        public String wakeWord;
        public boolean wakeEnabled;
        public int continuousDialogSec;
        public boolean noWakeQuick;
        public boolean autoDriveLayout;

        public Config() {
            this.providerId = "deepseek";
            this.baseUrl = "https://api.deepseek.com";
            this.model = "deepseek-chat";
            this.apiKey = "";
            this.mode = MODE_EMBEDDED;
            this.remoteBaseUrl = "http://127.0.0.1:18766";
            this.remoteToken = "";
            this.lanEnabled = false;
            this.bridgePort = DEFAULT_BRIDGE_PORT;
            this.bridgeToken = "";
            this.whalePersona = true;
            this.voiceMode = VOICE_MODE_AUTO;
            this.realtimeWsUrl = DEFAULT_REALTIME_URL;
            this.realtimeApiKey = "";
            this.realtimeVoice = DEFAULT_REALTIME_VOICE;
            this.realtimeWebSearch = true;
            this.realtimeVadSilenceMs = 600;
            this.realtimeVadEnergy = 3000;
            this.realtimeIdleTimeoutSec = 60;
            this.realtimeEchoGuard = true;
            this.voiceAutoFallback = true;
            this.wakeWord = DshGoWakeWordMatcher.DEFAULT_WAKE_WORD;
            this.wakeEnabled = true;
            this.continuousDialogSec = DshGoWakeWordMatcher.DEFAULT_CONTINUOUS_SEC;
            this.noWakeQuick = true;
            this.autoDriveLayout = true;
        }

        public Config(String providerId, String baseUrl, String model, String apiKey, String mode) {
            this();
            this.providerId = nonEmpty(providerId) ? providerId.trim() : "custom";
            this.baseUrl = baseUrl != null ? baseUrl.trim() : "";
            this.model = model != null ? model.trim() : "";
            this.apiKey = apiKey != null ? apiKey.trim() : "";
            this.mode = normalizeMode(mode);
        }

        public Config copy() {
            Config c = new Config();
            c.providerId = this.providerId;
            c.baseUrl = this.baseUrl;
            c.model = this.model;
            c.apiKey = this.apiKey;
            c.mode = this.mode;
            c.remoteBaseUrl = this.remoteBaseUrl;
            c.remoteToken = this.remoteToken;
            c.lanEnabled = this.lanEnabled;
            c.bridgePort = this.bridgePort;
            c.bridgeToken = this.bridgeToken;
            c.whalePersona = this.whalePersona;
            c.voiceMode = this.voiceMode;
            c.realtimeWsUrl = this.realtimeWsUrl;
            c.realtimeApiKey = this.realtimeApiKey;
            c.realtimeVoice = this.realtimeVoice;
            c.realtimeWebSearch = this.realtimeWebSearch;
            c.realtimeVadSilenceMs = this.realtimeVadSilenceMs;
            c.realtimeVadEnergy = this.realtimeVadEnergy;
            c.realtimeIdleTimeoutSec = this.realtimeIdleTimeoutSec;
            c.realtimeEchoGuard = this.realtimeEchoGuard;
            c.voiceAutoFallback = this.voiceAutoFallback;
            c.wakeWord = this.wakeWord;
            c.wakeEnabled = this.wakeEnabled;
            c.continuousDialogSec = this.continuousDialogSec;
            c.noWakeQuick = this.noWakeQuick;
            c.autoDriveLayout = this.autoDriveLayout;
            return c;
        }

        public boolean hasApiKey() {
            return nonEmpty(apiKey);
        }

        public boolean isOffline() {
            return MODE_OFFLINE.equals(normalizeMode(mode));
        }

        public boolean isCarDshGo() {
            return MODE_CAR_DSHGO.equals(normalizeMode(mode));
        }

        public boolean isRemote() {
            String nm = normalizeMode(mode);
            return MODE_REMOTE.equals(nm) || MODE_CAR_DSHGO.equals(nm) || "dshgo_remote".equals(providerId);
        }

        public boolean hasConfiguredRemoteHost() {
            String u = trimSlash(remoteBaseUrl);
            if (!nonEmpty(u)) return false;
            // True when explicitly pointed at a LAN/remote host, or when remote/car_dshgo mode is selected.
            if (isRemote()) return true;
            return !"http://127.0.0.1:18766".equals(u);
        }

        public String resolvedBaseUrl() {
            String u = trimSlash(baseUrl);
            if (!nonEmpty(u)) {
                String[] p = findPreset(providerId);
                if (p != null) u = trimSlash(p[2]);
            }
            return u;
        }

        public String resolvedRemoteUrl() {
            String u = trimSlash(remoteBaseUrl);
            if (!nonEmpty(u)) u = resolvedBaseUrl();
            if (!nonEmpty(u)) u = "http://127.0.0.1:18766";
            return u;
        }

        public String resolvedModel() {
            String m = model != null ? model.trim() : "";
            if (!nonEmpty(m)) {
                String[] p = findPreset(providerId);
                if (p != null) m = p[3];
            }
            return m;
        }

        public String displayName() {
            if (isCarDshGo()) return "车机功能 + DSHGO";
            String[] p = findPreset(providerId);
            return p != null ? p[1] : (nonEmpty(providerId) ? providerId : "自定义");
        }

        public String maskedApiKey() {
            return maskKey(apiKey);
        }
    }

    public static final class ToolCall {
        public final String id;
        public final String name;
        public final String arguments;

        public ToolCall(String id, String name, String arguments) {
            this.id = id != null ? id : "";
            this.name = name != null ? name : "";
            this.arguments = arguments != null ? arguments : "{}";
        }

        public JSONObject toOpenAiJson() {
            JSONObject obj = new JSONObject();
            JSONObject fn = new JSONObject();
            try {
                fn.put("name", name);
                fn.put("arguments", arguments);
                obj.put("id", id);
                obj.put("type", "function");
                obj.put("function", fn);
            } catch (JSONException ignored) { }
            return obj;
        }
    }

    public static final class ChatResult {
        public String content = "";
        public String reasoningContent = "";
        public final List<ToolCall> toolCalls = new ArrayList<ToolCall>();
        public String finishReason = "";
        public int promptTokens;
        public int completionTokens;
        public int totalTokens;
        public boolean cancelled;
    }

    public interface StreamCallback {
        void onTextDelta(String delta);
        void onReasoningDelta(String delta);
    }

    public static String[] findPreset(String id) {
        if (!nonEmpty(id)) return null;
        String needle = id.trim();
        for (String[] p : PRESETS) {
            if (p[0].equals(needle)) return p;
        }
        return null;
    }

    public static String normalizeMode(String mode) {
        if (!nonEmpty(mode)) return MODE_EMBEDDED;
        String m = mode.trim().toLowerCase(java.util.Locale.US);
        if (MODE_OFFLINE.equals(m)) return MODE_OFFLINE;
        if (MODE_CAR_DSHGO.equals(m)) return MODE_CAR_DSHGO;
        if (MODE_REMOTE.equals(m)) return MODE_REMOTE;
        return MODE_EMBEDDED;
    }

    public static Config loadConfig(Context ctx) {
        Config c = new Config();
        if (ctx == null) return c;
        SharedPreferences p = ctx.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE);
        String provider = p.getString(PREF_PROVIDER, "deepseek");
        if (!nonEmpty(provider)) provider = "deepseek";
        String[] preset = findPreset(provider);
        c.providerId = provider;
        String storedUrl = p.getString(PREF_BASE_URL, "");
        c.baseUrl = nonEmpty(storedUrl) ? trimSlash(storedUrl) : (preset != null ? preset[2] : "");
        String storedModel = p.getString(PREF_MODEL, "");
        c.model = nonEmpty(storedModel) ? storedModel.trim() : (preset != null ? preset[3] : "");
        String key = p.getString(PREF_API_KEY, "");
        if (!nonEmpty(key)) {
            // Only fall back to existing StradaOS ai_key when the selected preset matches ai_preset.
            String aiPreset = p.getString("ai_preset", "");
            if (provider.equals(aiPreset)) {
                key = p.getString("ai_key", "");
            }
        }
        c.apiKey = key != null ? key.trim() : "";
        c.mode = normalizeMode(p.getString(PREF_MODE, MODE_EMBEDDED));
        String remoteUrl = p.getString(PREF_REMOTE_URL, "");
        c.remoteBaseUrl = nonEmpty(remoteUrl) ? trimSlash(remoteUrl) : "http://127.0.0.1:18766";
        c.remoteToken = p.getString(PREF_REMOTE_TOKEN, "").trim();
        c.lanEnabled = p.getBoolean(PREF_LAN_ENABLED, false);
        int port = p.getInt(PREF_BRIDGE_PORT, DEFAULT_BRIDGE_PORT);
        c.bridgePort = (port >= 1024 && port <= 65535) ? port : DEFAULT_BRIDGE_PORT;
        c.bridgeToken = p.getString(PREF_BRIDGE_TOKEN, "").trim();
        c.whalePersona = p.getBoolean(PREF_WHALE_PERSONA, true);
        String vm = p.getString(PREF_VOICE_MODE, VOICE_MODE_AUTO);
        c.voiceMode = normalizeVoiceMode(vm);
        String rtUrl = p.getString(PREF_REALTIME_URL, "");
        c.realtimeWsUrl = nonEmpty(rtUrl) ? migrateRealtimeUrl(rtUrl.trim()) : DEFAULT_REALTIME_URL;
        c.realtimeApiKey = p.getString(PREF_REALTIME_KEY, "").trim();
        String rtVoice = p.getString(PREF_REALTIME_VOICE, DEFAULT_REALTIME_VOICE);
        c.realtimeVoice = nonEmpty(rtVoice) ? rtVoice.trim() : DEFAULT_REALTIME_VOICE;
        c.realtimeWebSearch = p.getBoolean(PREF_REALTIME_WEB_SEARCH, true);
        c.realtimeVadSilenceMs = clampInt(p.getInt(PREF_REALTIME_VAD_SILENCE_MS, 600), 100, 1500);
        c.realtimeVadEnergy = clampInt(p.getInt(PREF_REALTIME_VAD_ENERGY, 3000), 100, 5000);
        c.realtimeIdleTimeoutSec = clampInt(p.getInt(PREF_REALTIME_IDLE_TIMEOUT_SEC, 60), 0, 600);
        c.realtimeEchoGuard = p.getBoolean(PREF_REALTIME_ECHO_GUARD, true);
        c.voiceAutoFallback = p.getBoolean(PREF_VOICE_AUTO_FALLBACK, true);
        c.wakeWord = DshGoWakeWordMatcher.normalizeWakeWordCsvString(
                p.getString(PREF_WAKE_WORD, DshGoWakeWordMatcher.DEFAULT_WAKE_WORD));
        c.wakeEnabled = p.getBoolean(PREF_WAKE_ENABLED, true);
        int cd = p.getInt(PREF_CONTINUOUS_DIALOG_SEC, DshGoWakeWordMatcher.DEFAULT_CONTINUOUS_SEC);
        c.continuousDialogSec = Math.max(0, Math.min(120, cd));
        c.noWakeQuick = p.getBoolean(PREF_NOWAKE_QUICK, true);
        c.autoDriveLayout = p.getBoolean(PREF_AUTO_DRIVE_LAYOUT, true);
        return c;
    }

    public static String migrateRealtimeUrl(String rawUrl) {
        if (!nonEmpty(rawUrl)) return DEFAULT_REALTIME_URL;
        String u = rawUrl.trim();
        u = u.replace("model=stepaudio-3-realtime-preview", "model=stepaudio-3-realtime");
        u = u.replace("model=step-1o-audio", "model=stepaudio-3-realtime");
        return u;
    }

    private static int clampInt(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    public static void saveConfig(Context ctx, Config cfg) {
        if (ctx == null || cfg == null) return;
        SharedPreferences.Editor e = ctx.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE).edit();
        e.putString(PREF_PROVIDER, nonEmpty(cfg.providerId) ? cfg.providerId.trim() : "deepseek");
        e.putString(PREF_BASE_URL, trimSlash(cfg.baseUrl));
        e.putString(PREF_MODEL, cfg.model != null ? cfg.model.trim() : "");
        e.putString(PREF_API_KEY, cfg.apiKey != null ? cfg.apiKey.trim() : "");
        e.putString(PREF_MODE, normalizeMode(cfg.mode));
        e.putString(PREF_REMOTE_URL, trimSlash(cfg.remoteBaseUrl));
        e.putString(PREF_REMOTE_TOKEN, cfg.remoteToken != null ? cfg.remoteToken.trim() : "");
        e.putBoolean(PREF_LAN_ENABLED, cfg.lanEnabled);
        e.putInt(PREF_BRIDGE_PORT, (cfg.bridgePort >= 1024 && cfg.bridgePort <= 65535) ? cfg.bridgePort : DEFAULT_BRIDGE_PORT);
        if (cfg.bridgeToken != null) e.putString(PREF_BRIDGE_TOKEN, cfg.bridgeToken.trim());
        e.putBoolean(PREF_WHALE_PERSONA, cfg.whalePersona);
        e.putString(PREF_VOICE_MODE, normalizeVoiceMode(cfg.voiceMode));
        e.putString(PREF_REALTIME_URL, nonEmpty(cfg.realtimeWsUrl) ? migrateRealtimeUrl(cfg.realtimeWsUrl.trim()) : DEFAULT_REALTIME_URL);
        e.putString(PREF_REALTIME_KEY, cfg.realtimeApiKey != null ? cfg.realtimeApiKey.trim() : "");
        e.putString(PREF_REALTIME_VOICE, nonEmpty(cfg.realtimeVoice) ? cfg.realtimeVoice.trim() : DEFAULT_REALTIME_VOICE);
        e.putBoolean(PREF_REALTIME_WEB_SEARCH, cfg.realtimeWebSearch);
        e.putInt(PREF_REALTIME_VAD_SILENCE_MS, clampInt(cfg.realtimeVadSilenceMs, 100, 1500));
        e.putInt(PREF_REALTIME_VAD_ENERGY, clampInt(cfg.realtimeVadEnergy, 100, 5000));
        e.putInt(PREF_REALTIME_IDLE_TIMEOUT_SEC, clampInt(cfg.realtimeIdleTimeoutSec, 0, 600));
        e.putBoolean(PREF_REALTIME_ECHO_GUARD, cfg.realtimeEchoGuard);
        e.putBoolean(PREF_VOICE_AUTO_FALLBACK, cfg.voiceAutoFallback);
        e.putString(PREF_WAKE_WORD, DshGoWakeWordMatcher.normalizeWakeWordCsvString(cfg.wakeWord));
        e.putBoolean(PREF_WAKE_ENABLED, cfg.wakeEnabled);
        e.putInt(PREF_CONTINUOUS_DIALOG_SEC, Math.max(0, Math.min(120, cfg.continuousDialogSec)));
        e.putBoolean(PREF_NOWAKE_QUICK, cfg.noWakeQuick);
        e.putBoolean(PREF_AUTO_DRIVE_LAYOUT, cfg.autoDriveLayout);
        e.apply();
    }

    public static void saveProviderKey(Context ctx, String providerId, String baseUrl, String model, String apiKey, String mode) {
        if (ctx == null) return;
        Config c = loadConfig(ctx);
        String[] preset = findPreset(providerId);
        c.providerId = nonEmpty(providerId) ? providerId.trim() : "custom";
        c.baseUrl = nonEmpty(baseUrl) ? trimSlash(baseUrl) : (preset != null ? preset[2] : "");
        c.model = nonEmpty(model) ? model.trim() : (preset != null ? preset[3] : "");
        if (apiKey != null) c.apiKey = apiKey.trim();
        c.mode = normalizeMode(mode);
        saveConfig(ctx, c);
    }

    public static String maskKey(String key) {
        if (!nonEmpty(key)) return "未配置";
        String k = key.trim();
        if (k.length() <= 8) return "****";
        return k.substring(0, 4) + "…" + k.substring(k.length() - 4);
    }

    public static String scrubSecrets(String text) {
        if (text == null || text.isEmpty()) return "";
        String out = SK_SECRET.matcher(text).replaceAll("[REDACTED_KEY]");
        out = BEARER_SECRET.matcher(out).replaceAll("Bearer [REDACTED]");
        out = KEY_PARAM_SECRET.matcher(out).replaceAll("$1=[REDACTED]");
        return out;
    }

    public static ChatResult streamChat(Config cfg, JSONArray messages, JSONArray tools,
                                        int maxTokens, AtomicBoolean cancelled, StreamCallback cb) throws Exception {
        if (cfg == null) throw new IllegalArgumentException("provider config is null");
        return streamChat(cfg.resolvedBaseUrl(), cfg.apiKey, cfg.resolvedModel(),
                messages, tools, maxTokens, DEFAULT_TIMEOUT_MS, cancelled, null, cb);
    }

    public static ChatResult streamChat(String baseUrl, String apiKey, String model,
                                        JSONArray messages, JSONArray tools, int maxTokens,
                                        AtomicBoolean cancelled, StreamCallback cb) throws Exception {
        return streamChat(baseUrl, apiKey, model, messages, tools, maxTokens,
                DEFAULT_TIMEOUT_MS, cancelled, null, cb);
    }

    public static ChatResult streamChat(String baseUrl, String apiKey, String model,
                                        JSONArray messages, JSONArray tools, int maxTokens,
                                        int timeoutMs, AtomicBoolean cancelled, StreamCallback cb) throws Exception {
        return streamChat(baseUrl, apiKey, model, messages, tools, maxTokens,
                timeoutMs, cancelled, null, cb);
    }

    public static ChatResult streamChat(String baseUrl, String apiKey, String model,
                                        JSONArray messages, JSONArray tools, int maxTokens,
                                        int timeoutMs, AtomicBoolean cancelled,
                                        HttpURLConnection[] connHolder, StreamCallback cb) throws Exception {
        String endpoint = buildCompletionsUrl(baseUrl);
        if (!nonEmpty(endpoint)) throw new IllegalArgumentException("API base URL is empty");
        if (cancelled != null && cancelled.get()) {
            ChatResult aborted = new ChatResult();
            aborted.cancelled = true;
            return aborted;
        }

        JSONObject body = new JSONObject();
        body.put("model", nonEmpty(model) ? model.trim() : "deepseek-chat");
        body.put("messages", messages != null ? messages : new JSONArray());
        body.put("stream", true);
        if (maxTokens > 0) body.put("max_tokens", maxTokens);
        if (tools != null && tools.length() > 0) {
            body.put("tools", tools);
            body.put("tool_choice", "auto");
        }
        byte[] payload = body.toString().getBytes("UTF-8");

        int effTimeout = timeoutMs > 0 ? timeoutMs : DEFAULT_TIMEOUT_MS;
        HttpURLConnection conn = Net.open(endpoint, effTimeout);
        if (connHolder != null && connHolder.length > 0) connHolder[0] = conn;
        conn.setRequestMethod("POST");
        conn.setDoOutput(true);
        conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
        conn.setRequestProperty("Accept", "text/event-stream, application/json");
        if (nonEmpty(apiKey)) {
            conn.setRequestProperty("Authorization", "Bearer " + apiKey.trim());
        }
        conn.setFixedLengthStreamingMode(payload.length);

        try {
            OutputStream os = conn.getOutputStream();
            os.write(payload);
            os.flush();
            os.close();

            if (cancelled != null && cancelled.get()) {
                ChatResult aborted = new ChatResult();
                aborted.cancelled = true;
                return aborted;
            }

            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) {
                String err = readStreamCapped(conn.getErrorStream(), MAX_ERROR_BODY_BYTES);
                throw new IOException("HTTP " + code + (nonEmpty(err) ? ": " + scrubSecrets(err) : ""));
            }

            String ct = conn.getContentType();
            String ctLower = ct != null ? ct.toLowerCase(java.util.Locale.US) : "";
            InputStream in = conn.getInputStream();
            if (ctLower.contains("application/json") && !ctLower.contains("event-stream")) {
                String jsonStr = readStreamAll(in);
                return parseNonStreamingJson(jsonStr, cb);
            }
            return parseSseStream(in, cancelled, cb);
        } catch (IOException e) {
            if (cancelled != null && cancelled.get()) {
                ChatResult aborted = new ChatResult();
                aborted.cancelled = true;
                return aborted;
            }
            throw new IOException(scrubSecrets(e.getMessage()), e);
        } finally {
            if (connHolder != null && connHolder.length > 0 && connHolder[0] == conn) {
                connHolder[0] = null;
            }
            try { conn.disconnect(); } catch (Throwable ignored) { }
        }
    }

    static String buildCompletionsUrl(String baseUrl) {
        String u = trimSlash(baseUrl);
        if (!nonEmpty(u)) return "";
        if (u.endsWith("/chat/completions")) return u;
        return u + "/chat/completions";
    }

    private static final class ToolCallBuilder {
        String id = "";
        String name = "";
        final StringBuilder args = new StringBuilder();
    }

    private static ChatResult parseSseStream(InputStream in, AtomicBoolean cancelled, StreamCallback cb) throws IOException {
        ChatResult result = new ChatResult();
        StringBuilder textBuf = new StringBuilder();
        StringBuilder reasonBuf = new StringBuilder();
        Map<Integer, ToolCallBuilder> tcMap = new TreeMap<Integer, ToolCallBuilder>();
        StringBuilder rawFallback = new StringBuilder();
        boolean sawSseData = false;

        BufferedReader br = new BufferedReader(new InputStreamReader(in, "UTF-8"));
        try {
            String line;
            while ((line = br.readLine()) != null) {
                if (cancelled != null && cancelled.get()) {
                    result.cancelled = true;
                    break;
                }
                if (line.isEmpty() || line.startsWith(":")) continue;
                if (!line.startsWith("data:")) {
                    if (!sawSseData && rawFallback.length() < 131072) {
                        rawFallback.append(line).append('\n');
                    }
                    continue;
                }
                sawSseData = true;
                String data = line.substring(5).trim();
                if (data.isEmpty()) continue;
                if ("[DONE]".equals(data)) break;

                JSONObject chunk;
                try {
                    chunk = new JSONObject(data);
                } catch (JSONException ignored) {
                    continue;
                }

                JSONObject errObj = chunk.optJSONObject("error");
                if (errObj != null) {
                    throw new IOException("Provider error: " + scrubSecrets(errObj.optString("message", errObj.toString())));
                }

                JSONObject usage = chunk.optJSONObject("usage");
                if (usage != null) {
                    result.promptTokens = usage.optInt("prompt_tokens", result.promptTokens);
                    result.completionTokens = usage.optInt("completion_tokens", result.completionTokens);
                    result.totalTokens = usage.optInt("total_tokens", result.totalTokens);
                }

                JSONArray choices = chunk.optJSONArray("choices");
                if (choices == null || choices.length() == 0) continue;
                JSONObject choice = choices.optJSONObject(0);
                if (choice == null) continue;
                String fr = optStr(choice, "finish_reason");
                if (nonEmpty(fr)) result.finishReason = fr;

                JSONObject delta = choice.optJSONObject("delta");
                if (delta == null) delta = choice.optJSONObject("message");
                if (delta == null) continue;

                String rDelta = optStr(delta, "reasoning_content");
                if (!nonEmpty(rDelta)) rDelta = optStr(delta, "reasoning");
                if (rDelta != null && rDelta.length() > 0) {
                    reasonBuf.append(rDelta);
                    if (cb != null) cb.onReasoningDelta(rDelta);
                }

                String cDelta = optStr(delta, "content");
                if (cDelta != null && cDelta.length() > 0) {
                    textBuf.append(cDelta);
                    if (cb != null) cb.onTextDelta(cDelta);
                }

                JSONArray tcs = delta.optJSONArray("tool_calls");
                if (tcs != null) {
                    for (int i = 0; i < tcs.length(); i++) {
                        JSONObject tc = tcs.optJSONObject(i);
                        if (tc == null) continue;
                        int idx = tc.optInt("index", i);
                        ToolCallBuilder b = tcMap.get(idx);
                        if (b == null) {
                            b = new ToolCallBuilder();
                            tcMap.put(idx, b);
                        }
                        String id = optStr(tc, "id");
                        if (nonEmpty(id)) b.id = id;
                        JSONObject fn = tc.optJSONObject("function");
                        if (fn != null) {
                            String name = optStr(fn, "name");
                            if (name != null && name.length() > 0) b.name += name;
                            String argsPart = optStr(fn, "arguments");
                            if (argsPart != null && argsPart.length() > 0) b.args.append(argsPart);
                        }
                    }
                }
            }
        } finally {
            try { br.close(); } catch (Throwable ignored) { }
        }

        if (!sawSseData && rawFallback.length() > 0) {
            return parseNonStreamingJson(rawFallback.toString(), cb);
        }

        result.content = textBuf.toString();
        result.reasoningContent = reasonBuf.toString();
        for (Map.Entry<Integer, ToolCallBuilder> e : tcMap.entrySet()) {
            ToolCallBuilder b = e.getValue();
            if (!nonEmpty(b.name)) continue;
            String id = nonEmpty(b.id) ? b.id : ("call_" + e.getKey());
            String args = b.args.length() > 0 ? b.args.toString() : "{}";
            result.toolCalls.add(new ToolCall(id, b.name, args));
        }
        return result;
    }

    private static ChatResult parseNonStreamingJson(String jsonStr, StreamCallback cb) throws IOException {
        ChatResult result = new ChatResult();
        try {
            JSONObject root = new JSONObject(jsonStr);
            JSONObject errObj = root.optJSONObject("error");
            if (errObj != null) {
                throw new IOException("Provider error: " + scrubSecrets(errObj.optString("message", errObj.toString())));
            }
            JSONObject usage = root.optJSONObject("usage");
            if (usage != null) {
                result.promptTokens = usage.optInt("prompt_tokens", 0);
                result.completionTokens = usage.optInt("completion_tokens", 0);
                result.totalTokens = usage.optInt("total_tokens", 0);
            }
            JSONArray choices = root.optJSONArray("choices");
            if (choices != null && choices.length() > 0) {
                JSONObject choice = choices.optJSONObject(0);
                if (choice != null) {
                    result.finishReason = optStr(choice, "finish_reason");
                    JSONObject msg = choice.optJSONObject("message");
                    if (msg != null) {
                        String r = optStr(msg, "reasoning_content");
                        if (!nonEmpty(r)) r = optStr(msg, "reasoning");
                        if (r != null && r.length() > 0) {
                            result.reasoningContent = r;
                            if (cb != null) cb.onReasoningDelta(r);
                        }
                        String c = optStr(msg, "content");
                        if (c != null && c.length() > 0) {
                            result.content = c;
                            if (cb != null) cb.onTextDelta(c);
                        }
                        JSONArray tcs = msg.optJSONArray("tool_calls");
                        if (tcs != null) {
                            for (int i = 0; i < tcs.length(); i++) {
                                JSONObject tc = tcs.optJSONObject(i);
                                if (tc == null) continue;
                                JSONObject fn = tc.optJSONObject("function");
                                if (fn == null) continue;
                                String name = optStr(fn, "name");
                                if (!nonEmpty(name)) continue;
                                String id = optStr(tc, "id");
                                if (!nonEmpty(id)) id = "call_" + i;
                                String args = optStr(fn, "arguments");
                                if (!nonEmpty(args)) args = "{}";
                                result.toolCalls.add(new ToolCall(id, name, args));
                            }
                        }
                    }
                }
            }
        } catch (JSONException e) {
            throw new IOException("Invalid JSON response from provider: " + e.getMessage(), e);
        }
        return result;
    }

    private static String optStr(JSONObject o, String key) {
        if (o == null || !o.has(key) || o.isNull(key)) return "";
        return o.optString(key, "");
    }

    private static String readStreamAll(InputStream in) throws IOException {
        if (in == null) return "";
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n;
        try {
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
        } finally {
            try { in.close(); } catch (Throwable ignored) { }
        }
        return new String(bos.toByteArray(), "UTF-8");
    }

    private static String readStreamCapped(InputStream in, int maxBytes) {
        if (in == null) return "";
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[1024];
        int total = 0;
        try {
            int n;
            while (total < maxBytes && (n = in.read(buf, 0, Math.min(buf.length, maxBytes - total))) > 0) {
                bos.write(buf, 0, n);
                total += n;
            }
            return new String(bos.toByteArray(), "UTF-8");
        } catch (Throwable ignored) {
            return "";
        } finally {
            try { in.close(); } catch (Throwable ignored) { }
        }
    }

    // ── Remote DSH-Go Agent HTTP client & probe (L1 pure HTTP; no cycle with DshGoRuntime) ──

    public static final class RemoteDshGoResult {
        public final boolean ok;
        public final String text;
        public final String reasoning;
        public final String error;
        public final int steps;
        public final JSONArray toolCalls;
        public final String endpointUsed;

        public RemoteDshGoResult(boolean ok, String text, String reasoning, String error,
                                 int steps, JSONArray toolCalls, String endpointUsed) {
            this.ok = ok;
            this.text = text != null ? text : "";
            this.reasoning = reasoning != null ? reasoning : "";
            this.error = error != null ? error : "";
            this.steps = steps;
            this.toolCalls = toolCalls != null ? toolCalls : new JSONArray();
            this.endpointUsed = endpointUsed != null ? endpointUsed : "";
        }
    }

    /**
     * Calls a remote DSH-Go agent host.
     * - Standard DSH-Go host: POST {base}/api/dsh/v1/prompt (with optional vehicle_context & car_bridge_url)
     * - OpenAI-compatible DSH-Go gateway: if baseUrl ends with /v1 or /chat/completions, or if /api/dsh/v1/prompt returns 404,
     *   transparently falls back to POST /v1/chat/completions.
     */
    public static RemoteDshGoResult callRemoteDshGo(Config cfg, String prompt, String sessionId,
                                                    JSONObject vehicleContext, String carBridgeUrl,
                                                    AtomicBoolean cancelled, HttpURLConnection[] connHolder,
                                                    int timeoutMs) {
        if (cfg == null) {
            return new RemoteDshGoResult(false, "", "", "DSH-Go 配置为空", 1, null, "");
        }
        String base = cfg.resolvedRemoteUrl();
        if (!nonEmpty(base)) {
            return new RemoteDshGoResult(false, "", "", "尚未配置 DSH-Go 主机地址", 1, null, "");
        }
        String lower = base.toLowerCase(Locale.US);
        boolean preferOpenAi = lower.endsWith("/v1") || lower.endsWith("/chat/completions");
        int effTimeout = timeoutMs > 0 ? timeoutMs : DEFAULT_TIMEOUT_MS;
        String token = cfg.remoteToken != null ? cfg.remoteToken.trim() : "";

        if (!preferOpenAi) {
            String url = base.endsWith("/api/dsh/v1/prompt") ? base : (base + "/api/dsh/v1/prompt");
            HttpURLConnection conn = null;
            try {
                JSONObject body = new JSONObject();
                body.put("prompt", prompt != null ? prompt : "");
                if (nonEmpty(sessionId)) body.put("session_id", sessionId);
                if (vehicleContext != null && vehicleContext.length() > 0) {
                    body.put("vehicle_context", vehicleContext);
                }
                if (nonEmpty(carBridgeUrl)) {
                    body.put("car_bridge_url", carBridgeUrl);
                    body.put("car_mcp_url", trimSlash(carBridgeUrl) + "/mcp");
                }
                byte[] payload = body.toString().getBytes("UTF-8");

                conn = Net.open(url, effTimeout);
                if (connHolder != null && connHolder.length > 0) connHolder[0] = conn;
                conn.setRequestMethod("POST");
                conn.setDoOutput(true);
                conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
                conn.setRequestProperty("Accept", "application/json");
                if (nonEmpty(token)) {
                    conn.setRequestProperty("Authorization", "Bearer " + token);
                }
                conn.setFixedLengthStreamingMode(payload.length);
                OutputStream os = conn.getOutputStream();
                os.write(payload);
                os.flush();
                os.close();

                if (cancelled != null && cancelled.get()) {
                    return new RemoteDshGoResult(false, "", "", "已取消远程请求。", 1, null, url);
                }
                int code = conn.getResponseCode();
                InputStream in = (code >= 200 && code < 300) ? conn.getInputStream() : conn.getErrorStream();
                String respText = readStreamAll(in);
                if (code == 404) {
                    // Fall through to OpenAI-compatible DSH-Go gateway fallback below.
                    preferOpenAi = true;
                } else if (code < 200 || code >= 300) {
                    return new RemoteDshGoResult(false, "", "",
                            "DSH-Go 主机错误 HTTP " + code + ": " + scrubSecrets(respText), 1, null, url);
                } else {
                    JSONObject root = new JSONObject(respText);
                    boolean ok = root.optBoolean("ok", true);
                    String text = scrubSecrets(optStr(root, "text"));
                    if (!nonEmpty(text)) text = scrubSecrets(optStr(root, "reply"));
                    if (!nonEmpty(text)) text = scrubSecrets(optStr(root, "output"));
                    String reasoning = scrubSecrets(optStr(root, "reasoning"));
                    String error = scrubSecrets(optStr(root, "error"));
                    int steps = root.optInt("steps", 1);
                    JSONArray tcs = root.optJSONArray("toolCalls");
                    return new RemoteDshGoResult(ok, text, reasoning, error, steps, tcs, url);
                }
            } catch (Throwable t) {
                return new RemoteDshGoResult(false, "", "",
                        "DSH-Go 连接失败：" + scrubSecrets(String.valueOf(t.getMessage())), 1, null, url);
            } finally {
                if (connHolder != null && connHolder.length > 0 && connHolder[0] == conn) connHolder[0] = null;
                if (conn != null) {
                    try { conn.disconnect(); } catch (Throwable ignored) { }
                }
            }
        }

        // OpenAI-compatible DSH-Go gateway (/v1/chat/completions)
        String oaBase = lower.endsWith("/v1") || lower.endsWith("/chat/completions") ? base : (base + "/v1");
        try {
            JSONArray msgs = new JSONArray();
            if (vehicleContext != null && vehicleContext.length() > 0) {
                JSONObject sys = new JSONObject();
                sys.put("role", "system");
                sys.put("content", "来自比亚迪汉 DM-i 车机的委托任务，当前车况：" + scrubSecrets(vehicleContext.toString()));
                msgs.put(sys);
            }
            JSONObject um = new JSONObject();
            um.put("role", "user");
            um.put("content", prompt != null ? prompt : "");
            msgs.put(um);
            String modelName = nonEmpty(cfg.model) && !"dsh-remote".equals(cfg.model) ? cfg.model : "dsh-go";
            ChatResult cr = streamChat(oaBase, token, modelName, msgs, null, 2048, effTimeout, cancelled, connHolder, null);
            if (cr.cancelled) {
                return new RemoteDshGoResult(false, "", "", "已取消远程请求。", 1, null, buildCompletionsUrl(oaBase));
            }
            return new RemoteDshGoResult(true, scrubSecrets(cr.content), scrubSecrets(cr.reasoningContent),
                    "", 1, null, buildCompletionsUrl(oaBase));
        } catch (Throwable t) {
            return new RemoteDshGoResult(false, "", "",
                    "DSH-Go 连接失败：" + scrubSecrets(String.valueOf(t.getMessage())), 1, null, buildCompletionsUrl(oaBase));
        }
    }

    /** Probing helper for UI "测试 DSH-Go 连接" button (checks capabilities/health/models). */
    public static String testRemoteDshGo(String rawBaseUrl, String rawToken) {
        String base = trimSlash(rawBaseUrl);
        if (!nonEmpty(base)) return "请先填写 DSH-Go 主机地址";
        String token = rawToken != null ? rawToken.trim() : "";
        String[] paths = {"/dsh-go/v1/capabilities", "/health", "/v1/models"};
        String lastErr = "";
        for (int i = 0; i < paths.length; i++) {
            String url = base.endsWith(paths[i]) ? base : (base + paths[i]);
            HttpURLConnection conn = null;
            try {
                conn = Net.open(url, 4500);
                conn.setInstanceFollowRedirects(false);
                conn.setRequestMethod("GET");
                if (nonEmpty(token)) conn.setRequestProperty("Authorization", "Bearer " + token);
                int code = conn.getResponseCode();
                if (code >= 200 && code < 300) {
                    if ("/dsh-go/v1/capabilities".equals(paths[i])) {
                        String body = readStreamCapped(conn.getInputStream(), 16384);
                        try {
                            JSONObject root = new JSONObject(body);
                            JSONObject caps = root.optJSONObject("capabilities");
                            if (caps != null) {
                                boolean mem = caps.optBoolean("memory", false);
                                boolean pa = caps.optBoolean("proactive", false);
                                return "OK: DSH-Go 主机连通正常（记忆 " + (mem ? "✓" : "—")
                                        + " · PA " + (pa ? "✓" : "—") + "）";
                            }
                        } catch (Throwable ignored) { }
                    }
                    return "OK: DSH-Go 主机连通正常 (" + paths[i] + " HTTP " + code + ")";
                }
                if (code == 401 || code == 403) {
                    return "认证失败 (HTTP " + code + ")：请检查访问令牌 Token";
                }
                lastErr = "HTTP " + code;
            } catch (Throwable t) {
                lastErr = scrubSecrets(String.valueOf(t.getMessage()));
            } finally {
                if (conn != null) {
                    try { conn.disconnect(); } catch (Throwable ignored) { }
                }
            }
        }
        return "连接失败：" + (nonEmpty(lastErr) ? lastErr : "主机无响应");
    }

    // ── Pure-Java 16kHz WAV encoder + StepAudio 2.5 ASR short-clip transcription (for DiLink wake word) ──

    /** Builds a standard 44-byte RIFF/WAVE header + 16kHz 16-bit mono PCM payload. */
    public static byte[] buildWav16kMono(byte[] pcm16, int pcmLen) {
        int len = (pcm16 == null || pcmLen <= 0) ? 0 : Math.min(pcmLen, pcm16.length);
        byte[] out = new byte[44 + len];
        int sampleRate = 16000;
        int channels = 1;
        int bitsPerSample = 16;
        int byteRate = sampleRate * channels * bitsPerSample / 8;
        int blockAlign = channels * bitsPerSample / 8;
        int chunkSize = 36 + len;
        out[0] = 'R'; out[1] = 'I'; out[2] = 'F'; out[3] = 'F';
        writeLeInt(out, 4, chunkSize);
        out[8] = 'W'; out[9] = 'A'; out[10] = 'V'; out[11] = 'E';
        out[12] = 'f'; out[13] = 'm'; out[14] = 't'; out[15] = ' ';
        writeLeInt(out, 16, 16);
        writeLeShort(out, 20, 1); // PCM
        writeLeShort(out, 22, channels);
        writeLeInt(out, 24, sampleRate);
        writeLeInt(out, 28, byteRate);
        writeLeShort(out, 32, blockAlign);
        writeLeShort(out, 34, bitsPerSample);
        out[36] = 'd'; out[37] = 'a'; out[38] = 't'; out[39] = 'a';
        writeLeInt(out, 40, len);
        if (len > 0) System.arraycopy(pcm16, 0, out, 44, len);
        return out;
    }

    private static void writeLeInt(byte[] b, int off, int v) {
        b[off] = (byte) (v & 0xFF);
        b[off + 1] = (byte) ((v >> 8) & 0xFF);
        b[off + 2] = (byte) ((v >> 16) & 0xFF);
        b[off + 3] = (byte) ((v >> 24) & 0xFF);
    }

    private static void writeLeShort(byte[] b, int off, int v) {
        b[off] = (byte) (v & 0xFF);
        b[off + 1] = (byte) ((v >> 8) & 0xFF);
    }

    /** Returns true when a StepFun / OpenAI / SiliconFlow API key is available for short-clip cloud ASR wake. */
    public static boolean hasCloudAsrConfig(Config cfg) {
        return resolveCloudAsrSpec(cfg) != null;
    }

    /** Returns {endpointUrl, apiKey, model, isStepFun("1"/"0")} or null if no cloud ASR key is configured. */
    public static String[] resolveCloudAsrSpec(Config cfg) {
        if (cfg == null) return null;
        if (nonEmpty(cfg.realtimeApiKey)) {
            String rt = cfg.realtimeWsUrl != null ? cfg.realtimeWsUrl.toLowerCase(Locale.US) : "";
            if (rt.contains("openai.com")) {
                return new String[]{"https://api.openai.com/v1/audio/transcriptions", cfg.realtimeApiKey.trim(), "whisper-1", "0"};
            }
            return new String[]{"https://api.stepfun.com/v1/audio/transcriptions", cfg.realtimeApiKey.trim(), "stepaudio-2.5-asr", "1"};
        }
        if (nonEmpty(cfg.apiKey)) {
            String pid = cfg.providerId != null ? cfg.providerId.trim().toLowerCase(Locale.US) : "";
            if ("stepfun".equals(pid)) {
                return new String[]{"https://api.stepfun.com/v1/audio/transcriptions", cfg.apiKey.trim(), "stepaudio-2.5-asr", "1"};
            }
            if ("openai".equals(pid)) {
                return new String[]{"https://api.openai.com/v1/audio/transcriptions", cfg.apiKey.trim(), "whisper-1", "0"};
            }
            if ("siliconflow".equals(pid)) {
                return new String[]{"https://api.siliconflow.cn/v1/audio/transcriptions", cfg.apiKey.trim(), "FunAudioLLM/SenseVoiceSmall", "0"};
            }
        }
        return null;
    }

    /**
     * Uploads a short 16kHz mono WAV clip to StepFun StepAudio 2.5 ASR (or OpenAI-compatible ASR)
     * with wake-word hotwords boost. Returns recognized text or empty string on error.
     */
    public static String transcribeAudioWav(Config cfg, byte[] wavBytes, String wakeWordsCsv, int timeoutMs) {
        String[] spec = resolveCloudAsrSpec(cfg);
        if (spec == null || wavBytes == null || wavBytes.length <= 44) return "";
        String url = spec[0];
        String apiKey = spec[1];
        String model = spec[2];
        boolean isStepFun = "1".equals(spec[3]);

        String boundary = "----HanSpaceAsr" + System.currentTimeMillis();
        HttpURLConnection conn = null;
        try {
            ByteArrayOutputStream bos = new ByteArrayOutputStream(wavBytes.length + 1024);
            writeFormField(bos, boundary, "model", model);
            writeFormField(bos, boundary, "response_format", "json");
            if (isStepFun && nonEmpty(wakeWordsCsv)) {
                JSONArray hw = new JSONArray();
                List<String> words = DshGoWakeWordMatcher.normalizeWakeWordCsv(wakeWordsCsv);
                for (int i = 0; i < words.size() && i < 8; i++) hw.put(words.get(i));
                hw.put("大肥鱼");
                writeFormField(bos, boundary, "hotwords", hw.toString());
            } else if (!isStepFun) {
                writeFormField(bos, boundary, "language", "zh");
            }
            bos.write(("--" + boundary + "\r\n").getBytes("UTF-8"));
            bos.write("Content-Disposition: form-data; name=\"file\"; filename=\"wake.wav\"\r\n".getBytes("UTF-8"));
            bos.write("Content-Type: audio/wav\r\n\r\n".getBytes("UTF-8"));
            bos.write(wavBytes);
            bos.write(("\r\n--" + boundary + "--\r\n").getBytes("UTF-8"));
            byte[] body = bos.toByteArray();

            conn = Net.open(url, timeoutMs > 0 ? timeoutMs : 5000);
            conn.setRequestMethod("POST");
            conn.setDoOutput(true);
            conn.setRequestProperty("Authorization", "Bearer " + apiKey);
            conn.setRequestProperty("Content-Type", "multipart/form-data; boundary=" + boundary);
            conn.setFixedLengthStreamingMode(body.length);
            OutputStream os = conn.getOutputStream();
            os.write(body);
            os.flush();
            os.close();

            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) return "";
            String resp = readStreamAll(conn.getInputStream());
            if (!nonEmpty(resp)) return "";
            String tr = resp.trim();
            if (tr.startsWith("{")) {
                JSONObject o = new JSONObject(tr);
                return optStr(o, "text").trim();
            }
            return tr;
        } catch (Throwable ignored) {
            return "";
        } finally {
            if (conn != null) {
                try { conn.disconnect(); } catch (Throwable ignored) { }
            }
        }
    }

    private static void writeFormField(ByteArrayOutputStream bos, String boundary, String name, String val) throws IOException {
        bos.write(("--" + boundary + "\r\n").getBytes("UTF-8"));
        bos.write(("Content-Disposition: form-data; name=\"" + name + "\"\r\n\r\n").getBytes("UTF-8"));
        bos.write((val != null ? val : "").getBytes("UTF-8"));
        bos.write("\r\n".getBytes("UTF-8"));
    }

    static String trimSlash(String s) {
        if (s == null) return "";
        String t = s.trim();
        while (t.endsWith("/")) t = t.substring(0, t.length() - 1);
        return t;
    }

    static boolean nonEmpty(String s) {
        return s != null && s.trim().length() > 0;
    }
}
