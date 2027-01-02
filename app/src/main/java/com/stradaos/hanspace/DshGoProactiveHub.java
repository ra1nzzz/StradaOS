package com.stradaos.hanspace;

import android.content.Context;
import android.content.SharedPreferences;
import android.media.AudioManager;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * L2 Proactive Assistant (PA) Hub for 2022 BYD Han DM-i (Wave 9 Module B).
 *
 * Bridges vehicle state transitions ({@link BydHal.Snapshot}) and API low-balance events
 * to DSH-Go's native Proactive Assistant ({@code /api/dsh/v1/proactive/evaluate} &
 * {@code /api/dsh/v1/proactive/feedback}), receives incoming remote pushes from
 * {@link DshGoBridgeServer} ({@code POST /v1/proactive/push}), enforces 30-minute anti-spam
 * cooldown, non-blocking driving UX rules, and provides graceful offline low-energy suggestions.
 *
 * Safety invariant: PA NEVER executes any vehicle tool autonomously — it only surfaces
 * {@link ProactiveSuggestion} cards whose "Execute" action passes through {@link DshGoSafetyGate}.
 *
 * Layer contract: L2 — depends ONLY on HanPrefs, DshGoProviders, DshGoMemoryClient,
 * DshGoBalanceClient, BydHal, BydSentryTelemetry, and Net.
 * Strict Java 8 / minSdk 16 compatible.
 */
public final class DshGoProactiveHub {

    public static final long COOLDOWN_MS = 30L * 60_000L;
    public static final long CRITICAL_BALANCE_COOLDOWN_MS = 15L * 60_000L;
    public static final int DEFAULT_TTL_SEC = 180;
    private static final int EVAL_TIMEOUT_MS = 5000;
    private static final int FEEDBACK_TIMEOUT_MS = 4000;
    private static final int LOW_SOC_THRESHOLD_PCT = 18;
    private static final int LOW_TOTAL_RANGE_KM = 80;
    private static final int MAX_COOLDOWN_ENTRIES = 128;

    public static final class ProactiveSuggestion {
        public final String id;
        public final String category;
        public final String title;
        public final String body;
        public final String priority;     // "normal" | "high"
        public final boolean speak;
        public final int ttlSec;
        public final long createdAtMs;
        public final String actionLabel;
        public final String actionTool;
        public final JSONObject actionArgs;

        public ProactiveSuggestion(String id, String category, String title, String body,
                                   String priority, boolean speak, int ttlSec, long createdAtMs,
                                   String actionLabel, String actionTool, JSONObject actionArgs) {
            this.id = trimMaxChars(safe(id).length() > 0 ? safe(id) : ("pa_" + createdAtMs), 64);
            this.category = trimMaxChars(safe(category).length() > 0 ? safe(category) : "general", 48);
            this.title = trimMaxChars(DshGoProviders.scrubSecrets(safe(title)), 80);
            this.body = trimMaxChars(DshGoProviders.scrubSecrets(safe(body)), 280);
            this.priority = "high".equalsIgnoreCase(safe(priority)) ? "high" : "normal";
            this.speak = speak;
            this.ttlSec = clampInt(ttlSec <= 0 ? DEFAULT_TTL_SEC : ttlSec, 15, 3600);
            this.createdAtMs = createdAtMs > 0L ? createdAtMs : System.currentTimeMillis();
            this.actionLabel = trimMaxChars(DshGoProviders.scrubSecrets(safe(actionLabel)), 24);
            this.actionTool = trimMaxChars(safe(actionTool), 64);
            this.actionArgs = actionArgs != null ? actionArgs : new JSONObject();
        }

        public boolean hasAction() {
            return actionTool.length() > 0;
        }

        public boolean isExpired(long nowMs) {
            return nowMs > createdAtMs + (ttlSec * 1000L);
        }

        public String cooldownKey() {
            return category.toLowerCase(Locale.US) + ":" + title;
        }

        public JSONObject toJson() {
            JSONObject o = new JSONObject();
            put(o, "id", id);
            put(o, "category", category);
            put(o, "title", title);
            put(o, "body", body);
            put(o, "priority", priority);
            put(o, "speak", speak);
            put(o, "ttl_sec", ttlSec);
            put(o, "created_at_ms", createdAtMs);
            if (hasAction()) {
                JSONObject act = new JSONObject();
                put(act, "label", actionLabel.length() > 0 ? actionLabel : "执行建议");
                put(act, "tool", actionTool);
                put(act, "args", actionArgs);
                put(o, "action", act);
            }
            return o;
        }

        public static ProactiveSuggestion fromJson(JSONObject o, long nowMs) {
            if (o == null) return null;
            String title = safe(o.optString("title", ""));
            String body = safe(o.optString("body", o.optString("message", "")));
            if (title.length() == 0 && body.length() == 0) return null;
            if (title.length() == 0) title = "大肥鱼主动建议";
            String id = safe(o.optString("id", o.optString("suggestion_id", "")));
            String category = safe(o.optString("category", o.optString("event_type", "remote_push")));
            String priority = safe(o.optString("priority", "normal"));
            boolean speak = o.optBoolean("speak", false);
            int ttlSec = o.optInt("ttl_sec", DEFAULT_TTL_SEC);
            long createdAt = o.optLong("created_at_ms", nowMs > 0L ? nowMs : System.currentTimeMillis());

            String actionLabel = "";
            String actionTool = "";
            JSONObject actionArgs = new JSONObject();
            JSONObject act = o.optJSONObject("action");
            if (act != null) {
                actionLabel = safe(act.optString("label", ""));
                actionTool = safe(act.optString("tool", ""));
                JSONObject a = act.optJSONObject("args");
                if (a != null) actionArgs = scrubJsonObject(a);
            } else if (o.has("action_tool")) {
                actionLabel = safe(o.optString("action_label", ""));
                actionTool = safe(o.optString("action_tool", ""));
                JSONObject a = o.optJSONObject("action_args");
                if (a != null) actionArgs = scrubJsonObject(a);
            }
            return new ProactiveSuggestion(
                    id, category, title, body, priority, speak, ttlSec, createdAt,
                    actionLabel, actionTool, actionArgs);
        }
    }

    public static final class PushResult {
        public final boolean accepted;
        public final String reason;
        public final ProactiveSuggestion suggestion;
        public final boolean allowSpeak;

        public PushResult(boolean accepted, String reason, ProactiveSuggestion suggestion, boolean allowSpeak) {
            this.accepted = accepted;
            this.reason = safe(reason);
            this.suggestion = suggestion;
            this.allowSpeak = allowSpeak;
        }
    }

    public interface UiListener {
        void onProactiveSuggestion(ProactiveSuggestion suggestion, boolean allowSpeak);
        void onProactiveDismissed(String suggestionId);
    }

    public interface VoiceBusySupplier {
        boolean isVoiceBusy();
    }

    private static volatile DshGoProactiveHub INSTANCE;

    private final Context appCtx;
    private final CopyOnWriteArrayList<UiListener> listeners = new CopyOnWriteArrayList<UiListener>();
    private final Map<String, Long> cooldownMap = new HashMap<String, Long>();
    private final ExecutorService executor;
    private final AtomicBoolean bootEvaluated = new AtomicBoolean(false);

    private volatile VoiceBusySupplier voiceBusySupplier;
    private volatile BydHal.Snapshot lastSnapshot;
    private volatile ProactiveSuggestion activeSuggestion;
    private String prevGear = "";
    private String lastStableDriveParkGear = "";
    private boolean lowEnergyAlertedThisTrip = false;

    private DshGoProactiveHub(Context ctx) {
        this.appCtx = ctx != null ? ctx.getApplicationContext() : null;
        this.executor = Executors.newSingleThreadExecutor(new ThreadFactory() {
            @Override
            public Thread newThread(Runnable r) {
                Thread t = new Thread(r, "dshgo-pa-hub");
                t.setDaemon(true);
                return t;
            }
        });
    }

    public static DshGoProactiveHub getInstance(Context ctx) {
        if (INSTANCE == null) {
            synchronized (DshGoProactiveHub.class) {
                if (INSTANCE == null) {
                    INSTANCE = new DshGoProactiveHub(ctx);
                }
            }
        }
        return INSTANCE;
    }

    /** Test-only factory creating an isolated hub instance without touching the singleton. */
    static DshGoProactiveHub createForTest(Context ctx) {
        return new DshGoProactiveHub(ctx);
    }

    // ───────────────────────── Preferences Helpers ─────────────────────────

    public static boolean isPaEnabled(Context ctx) {
        SharedPreferences sp = HanPrefs.open(ctx);
        return sp == null || sp.getBoolean(HanPrefs.KEY_PA_ENABLED, true);
    }

    public static void setPaEnabled(Context ctx, boolean enabled) {
        SharedPreferences sp = HanPrefs.open(ctx);
        if (sp != null) sp.edit().putBoolean(HanPrefs.KEY_PA_ENABLED, enabled).apply();
    }

    public static boolean isPaVoiceEnabled(Context ctx) {
        SharedPreferences sp = HanPrefs.open(ctx);
        return sp == null || sp.getBoolean(HanPrefs.KEY_PA_VOICE_ENABLED, true);
    }

    public static void setPaVoiceEnabled(Context ctx, boolean enabled) {
        SharedPreferences sp = HanPrefs.open(ctx);
        if (sp != null) sp.edit().putBoolean(HanPrefs.KEY_PA_VOICE_ENABLED, enabled).apply();
    }

    // ───────────────────────── Pure JVM-Testable Policy Rules ─────────────────────────

    public static boolean shouldCooldownSuggestion(long lastShownAtMs, long nowMs, long cooldownWindowMs) {
        if (lastShownAtMs <= 0L || cooldownWindowMs <= 0L) return false;
        long delta = nowMs - lastShownAtMs;
        return delta >= 0L && delta < cooldownWindowMs;
    }

    public static boolean canSpeakProactively(boolean paEnabled, boolean paVoiceEnabled,
                                              boolean voiceBusy, boolean dndOn, boolean suggestionSpeak) {
        return paEnabled && paVoiceEnabled && !voiceBusy && !dndOn && suggestionSpeak;
    }

    /**
     * Detects meaningful gear transitions:
     * - {@code P -> D}: returns {@code "departure"}
     * - {@code D -> P}: returns {@code "arrival"}
     * - All other transitions / initial state: returns {@code ""}
     */
    public static String shouldTriggerGearTransition(String prevGear, String curGear) {
        String p = safe(prevGear).toUpperCase(Locale.US);
        String c = safe(curGear).toUpperCase(Locale.US);
        if (p.length() == 0 || c.length() == 0 || p.equals(c)) return "";
        if ("P".equals(p) && "D".equals(c)) return "departure";
        if ("D".equals(p) && "P".equals(c)) return "arrival";
        return "";
    }

    /**
     * Tracks stable P/D gear across transient R/N mechanical gate steps (e.g. P->R->N->D or D->R->P).
     * Returns {@code "departure"}, {@code "arrival"}, or {@code ""}.
     */
    public synchronized String recordGearAndDetectTransition(String rawCurGear) {
        String curGear = safe(rawCurGear).toUpperCase(Locale.US);
        if (curGear.length() == 0) return "";
        prevGear = curGear;
        if ("P".equals(curGear) || "D".equals(curGear)) {
            String ev = shouldTriggerGearTransition(lastStableDriveParkGear, curGear);
            lastStableDriveParkGear = curGear;
            return ev;
        }
        return "";
    }

    /**
     * Returns true once per trip when HV SOC drops below 18% OR total (EV + Fuel) range drops below 80 km.
     */
    public static boolean shouldTriggerLowEnergy(Integer socPct, Integer evRangeKm,
                                                 Integer fuelRangeKm, boolean alreadyTriggered) {
        if (alreadyTriggered) return false;
        if (socPct != null && socPct.intValue() > 0 && socPct.intValue() < LOW_SOC_THRESHOLD_PCT) {
            return true;
        }
        if (evRangeKm != null && fuelRangeKm != null) {
            int total = Math.max(0, evRangeKm.intValue()) + Math.max(0, fuelRangeKm.intValue());
            if (total > 0 && total < LOW_TOTAL_RANGE_KM) {
                return true;
            }
        }
        return false;
    }

    /** Returns true while vehicle is moving (> 0.5 km/h); PA UI must strictly stay non-blocking. */
    public static boolean isDrivingNonBlocking(BydHal.Snapshot snap) {
        return snap != null && snap.speedKmh != null && snap.speedKmh.floatValue() > 0.5f;
    }

    /** Returns true when cabin audio is muted or a phone/VoIP call is active (suppress proactive TTS). */
    public static boolean isAudioMutedOrInCall(Context ctx) {
        if (ctx == null) return false;
        try {
            AudioManager am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
            if (am == null) return false;
            int mode = am.getMode();
            if (mode == AudioManager.MODE_IN_CALL
                    || mode == AudioManager.MODE_IN_COMMUNICATION
                    || mode == AudioManager.MODE_RINGTONE) {
                return true;
            }
            return am.getStreamVolume(AudioManager.STREAM_MUSIC) == 0;
        } catch (Throwable ignored) {
            return false;
        }
    }

    // ───────────────────────── Listeners & State ─────────────────────────

    public void addUiListener(UiListener l) {
        if (l != null) listeners.addIfAbsent(l);
    }

    public void removeUiListener(UiListener l) {
        if (l != null) listeners.remove(l);
    }

    public void setVoiceBusySupplier(VoiceBusySupplier s) {
        this.voiceBusySupplier = s;
    }

    public void clearVoiceBusySupplierIfSame(VoiceBusySupplier expected) {
        if (expected != null && this.voiceBusySupplier == expected) {
            this.voiceBusySupplier = null;
        }
    }

    public ProactiveSuggestion getActiveSuggestion() {
        ProactiveSuggestion cur = activeSuggestion;
        if (cur != null && cur.isExpired(System.currentTimeMillis())) {
            activeSuggestion = null;
            return null;
        }
        return cur;
    }

    public boolean isVoiceBusy() {
        VoiceBusySupplier s = this.voiceBusySupplier;
        if (s == null) return false;
        try {
            return s.isVoiceBusy();
        } catch (Throwable ignored) {
            return false;
        }
    }

    // ───────────────────────── Vehicle & Event Triggers ─────────────────────────

    public void onSnapshot(Context ctx, BydHal.Snapshot snap) {
        if (snap == null) return;
        final Context useCtx = ctx != null ? ctx.getApplicationContext() : appCtx;
        this.lastSnapshot = snap;

        if (!isPaEnabled(useCtx)) return;

        String gearEvent;
        boolean lowEnergyFire = false;
        synchronized (this) {
            gearEvent = recordGearAndDetectTransition(snap.gear);
            if ((snap.socPct != null && snap.socPct.intValue() >= 25) || Boolean.TRUE.equals(snap.charging)) {
                lowEnergyAlertedThisTrip = false;
            } else if (shouldTriggerLowEnergy(snap.socPct, snap.evRangeKm, snap.fuelRangeKm, lowEnergyAlertedThisTrip)) {
                lowEnergyAlertedThisTrip = true;
                lowEnergyFire = true;
            }
        }

        if (gearEvent.length() > 0) {
            JSONObject extra = new JSONObject();
            put(extra, "transition", gearEvent);
            evaluateEventAsync(useCtx, "gear_transition", extra, snap);
        }
        if (lowEnergyFire) {
            JSONObject extra = new JSONObject();
            if (snap.socPct != null) put(extra, "soc_pct", snap.socPct.intValue());
            if (snap.evRangeKm != null) put(extra, "ev_range_km", snap.evRangeKm.intValue());
            if (snap.fuelRangeKm != null) put(extra, "fuel_range_km", snap.fuelRangeKm.intValue());
            evaluateEventAsync(useCtx, "low_energy", extra, snap);
        }
    }

    /** Fires once after cabin boot to ask DSH-Go PA for commute / weather / schedule greetings. */
    public void triggerCabinBootAsync(Context ctx) {
        final Context useCtx = ctx != null ? ctx.getApplicationContext() : appCtx;
        if (!isPaEnabled(useCtx)) return;
        if (!bootEvaluated.compareAndSet(false, true)) return;
        BydHal.Snapshot snap = lastSnapshot != null ? lastSnapshot : (useCtx != null ? BydHal.readSnapshot(useCtx) : null);
        JSONObject extra = new JSONObject();
        put(extra, "trigger", "cabin_boot");
        evaluateEventAsync(useCtx, "cabin_boot", extra, snap);
    }

    /**
     * Bridges low-balance / HTTP 402 events to DSH-Go PA and optional configured Webhook
     * (WeCom / DingTalk / Feishu via {@link BydSentryTelemetry#pushToConfiguredWebhook}).
     */
    public void reportBalanceLowEvent(Context ctx, final DshGoBalanceClient.AccountBalance urgent,
                                      final boolean critical) {
        if (urgent == null) return;
        final Context useCtx = ctx != null ? ctx.getApplicationContext() : appCtx;
        JSONObject extra = new JSONObject();
        put(extra, "channel", urgent.channel);
        put(extra, "provider", urgent.providerLabel);
        put(extra, "status", urgent.status);
        put(extra, "critical", critical);
        if (urgent.hasNumericBalance()) {
            put(extra, "balance", urgent.totalBalance);
            put(extra, "currency", urgent.currency);
        }
        evaluateEventAsync(useCtx, "api_balance_low", extra, lastSnapshot);

        if (useCtx != null && DshGoBalanceClient.isWebhookAlertEnabled(useCtx)) {
            executor.execute(new Runnable() {
                @Override
                public void run() {
                    try {
                        String note = urgent.formatCompact()
                                + (critical ? "（余额严重告急/402，请及时充值）" : "（已低于预警阈值，请留意充值）");
                        BydHal.Snapshot snap = lastSnapshot != null ? lastSnapshot : BydHal.readSnapshot(useCtx);
                        BydSentryTelemetry.pushToConfiguredWebhook(useCtx, snap, null, "configured", note);
                    } catch (Throwable ignored) { }
                }
            });
        }
    }

    // ───────────────────────── Incoming Push & Anti-Spam Gate ─────────────────────────

    /**
     * Accepts a push suggestion from {@link DshGoBridgeServer} ({@code POST /v1/proactive/push})
     * or from remote {@code /api/dsh/v1/proactive/evaluate}, applying PA master toggle, secret
     * scrubbing, 30-min anti-spam cooldown, and voice-speaking guard.
     */
    public PushResult acceptIncomingPush(Context ctx, JSONObject payload) {
        return acceptIncomingPush(ctx, payload, System.currentTimeMillis());
    }

    public PushResult acceptIncomingPush(Context ctx, JSONObject payload, long nowMs) {
        Context useCtx = ctx != null ? ctx.getApplicationContext() : appCtx;
        if (!isPaEnabled(useCtx)) {
            return new PushResult(false, "PA 主动副驾已关闭", null, false);
        }
        ProactiveSuggestion s = ProactiveSuggestion.fromJson(payload, nowMs);
        if (s == null) {
            return new PushResult(false, "建议内容为空或格式无效", null, false);
        }
        String key = s.cooldownKey();
        long windowMs = ("api_balance_low".equalsIgnoreCase(s.category) && "high".equals(s.priority))
                ? CRITICAL_BALANCE_COOLDOWN_MS : COOLDOWN_MS;
        synchronized (cooldownMap) {
            if (cooldownMap.size() >= MAX_COOLDOWN_ENTRIES) {
                pruneCooldownMapLocked(nowMs);
            }
            Long last = cooldownMap.get(key);
            if (last != null && shouldCooldownSuggestion(last.longValue(), nowMs, windowMs)) {
                return new PushResult(false, "同类建议 30 分钟冷却中，已防打扰抑制", s, false);
            }
            cooldownMap.put(key, Long.valueOf(nowMs));
        }

        boolean allowSpeak = canSpeakProactively(
                true,
                isPaVoiceEnabled(useCtx),
                isVoiceBusy(),
                isAudioMutedOrInCall(useCtx),
                s.speak);

        activeSuggestion = s;
        for (UiListener l : listeners) {
            try {
                l.onProactiveSuggestion(s, allowSpeak);
            } catch (Throwable ignored) { }
        }
        return new PushResult(true, "accepted", s, allowSpeak);
    }

    private void pruneCooldownMapLocked(long nowMs) {
        Iterator<Map.Entry<String, Long>> it = cooldownMap.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<String, Long> e = it.next();
            Long ts = e.getValue();
            if (ts == null || (nowMs - ts.longValue()) >= COOLDOWN_MS) {
                it.remove();
            }
        }
        if (cooldownMap.size() >= MAX_COOLDOWN_ENTRIES) {
            cooldownMap.clear();
        }
    }

    /** Dismisses an active suggestion and asynchronously reports outcome to DSH-Go PA feedback API. */
    public void submitFeedbackAsync(Context ctx, final String suggestionId, final String outcome) {
        final Context useCtx = ctx != null ? ctx.getApplicationContext() : appCtx;
        final String id = safe(suggestionId);
        final String act = safe(outcome).length() > 0 ? safe(outcome) : "dismissed";

        ProactiveSuggestion cur = activeSuggestion;
        if (cur != null && (id.length() == 0 || id.equals(cur.id))) {
            activeSuggestion = null;
        }
        for (UiListener l : listeners) {
            try {
                l.onProactiveDismissed(id);
            } catch (Throwable ignored) { }
        }

        if (useCtx == null || id.length() == 0) return;
        executor.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    DshGoProviders.Config cfg = DshGoProviders.loadConfig(useCtx);
                    if (!DshGoMemoryClient.isRemoteLinkEnabled(useCtx, cfg)) return;
                    DshGoMemoryClient.RemoteCapabilities caps = DshGoMemoryClient.discoverCapabilities(cfg, false);
                    if (!caps.reachable || !caps.proactive) return;

                    String fbUrl = DshGoMemoryClient.joinSameOriginPath(cfg.resolvedRemoteUrl(), caps.proactiveFeedbackPath);
                    if (fbUrl.length() == 0) return;

                    JSONObject body = new JSONObject();
                    put(body, "suggestion_id", id);
                    put(body, "outcome", act);
                    put(body, "source", "byd-han-dmi");
                    put(body, "timestamp_ms", System.currentTimeMillis());
                    postJson(fbUrl, cfg.remoteToken, body, FEEDBACK_TIMEOUT_MS);
                } catch (Throwable ignored) { }
            }
        });
    }

    // ───────────────────────── Remote PA Evaluation + Offline Fallback ─────────────────────────

    private void evaluateEventAsync(final Context ctx, final String eventType,
                                    final JSONObject extra, final BydHal.Snapshot snap) {
        if (ctx == null && lastSnapshot == null) return;
        executor.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    DshGoProviders.Config cfg = ctx != null ? DshGoProviders.loadConfig(ctx) : null;
                    boolean remoteHandled = false;
                    if (ctx != null && cfg != null && DshGoMemoryClient.isRemoteLinkEnabled(ctx, cfg)) {
                        DshGoMemoryClient.RemoteCapabilities caps = DshGoMemoryClient.discoverCapabilities(cfg, false);
                        if (caps.reachable && caps.proactive) {
                            String evalUrl = DshGoMemoryClient.joinSameOriginPath(cfg.resolvedRemoteUrl(), caps.proactiveEvaluatePath);
                            if (evalUrl.length() > 0) {
                                JSONObject vjson = snapshotToVehicleJson(snap);
                                JSONObject req = new JSONObject();
                                put(req, "event_type", eventType);
                                put(req, "source", "byd-han-dmi");
                                put(req, "timestamp_ms", System.currentTimeMillis());
                                put(req, "vehicle_context", vjson);
                                put(req, "vehicle_state", vjson);
                                String bridgeUrl = resolveLocalBridgeUrl(cfg);
                                if (bridgeUrl.length() > 0) {
                                    put(req, "car_bridge_url", bridgeUrl);
                                }
                                if (extra != null && extra.length() > 0) {
                                    put(req, "extra", extra);
                                }
                                String respText = postJson(evalUrl, cfg.remoteToken, req, EVAL_TIMEOUT_MS);
                                if (respText.length() > 0 && dispatchEvaluationResponse(ctx, respText)) {
                                    remoteHandled = true;
                                }
                            }
                        }
                    }
                    // Graceful offline/error local fallback for safety-relevant low_energy event.
                    if (!remoteHandled && "low_energy".equals(eventType) && snap != null) {
                        JSONObject local = buildOfflineLowEnergySuggestion(snap);
                        if (local != null) {
                            acceptIncomingPush(ctx, local);
                        }
                    }
                } catch (Throwable ignored) { }
            }
        });
    }

    private boolean dispatchEvaluationResponse(Context ctx, String respText) {
        try {
            JSONObject root = new JSONObject(respText);
            if (root.has("suggestions")) {
                JSONArray arr = root.optJSONArray("suggestions");
                if (arr != null && arr.length() > 0) {
                    for (int i = 0; i < arr.length(); i++) {
                        JSONObject item = arr.optJSONObject(i);
                        if (item != null) {
                            PushResult pr = acceptIncomingPush(ctx, item);
                            if (pr.accepted) return true;
                        }
                    }
                }
                return true;
            }
            JSONObject single = root.optJSONObject("suggestion");
            if (single != null) {
                acceptIncomingPush(ctx, single);
                return true;
            }
            return false;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static JSONObject buildOfflineLowEnergySuggestion(BydHal.Snapshot snap) {
        int soc = snap.socPct != null ? snap.socPct.intValue() : -1;
        int ev = snap.evRangeKm != null ? snap.evRangeKm.intValue() : -1;
        int fuel = snap.fuelRangeKm != null ? snap.fuelRangeKm.intValue() : -1;
        StringBuilder body = new StringBuilder();
        if (soc > 0 && soc < LOW_SOC_THRESHOLD_PCT) {
            body.append("当前电量仅剩 ").append(soc).append("%");
        } else {
            body.append("当前综合续航偏低");
        }
        if (ev >= 0 && fuel >= 0) {
            body.append("（纯电 ").append(ev).append(" km / 燃油 ").append(fuel).append(" km）");
        }
        body.append("，建议切换 HEV 混动保电或查找附近补能站。");

        JSONObject o = new JSONObject();
        put(o, "id", "local_low_energy_" + (System.currentTimeMillis() / 60000L));
        put(o, "category", "low_energy");
        put(o, "title", "低电保电建议");
        put(o, "body", body.toString());
        put(o, "priority", "high");
        put(o, "speak", true);
        put(o, "ttl_sec", 240);
        JSONObject act = new JSONObject();
        put(act, "label", "切 HEV 保电");
        put(act, "tool", "byd_control_driving_features");
        JSONObject args = new JSONObject();
        put(args, "drive_mode", "HEV");
        put(args, "soc_target", 50);
        put(act, "args", args);
        put(o, "action", act);
        return o;
    }

    static JSONObject snapshotToVehicleJson(BydHal.Snapshot s) {
        JSONObject o = new JSONObject();
        if (s == null) return o;
        if (s.trim != null) put(o, "trim", s.trim);
        if (s.socPct != null) put(o, "soc_pct", s.socPct.intValue());
        if (s.evRangeKm != null) put(o, "ev_range_km", s.evRangeKm.intValue());
        if (s.fuelRangeKm != null) put(o, "fuel_range_km", s.fuelRangeKm.intValue());
        if (s.speedKmh != null) put(o, "speed_kmh", Math.round(s.speedKmh.floatValue()));
        if (s.gear != null) put(o, "gear", s.gear);
        if (s.driveMode != null) put(o, "drive_mode", s.driveMode);
        if (s.charging != null) put(o, "charging", s.charging.booleanValue());
        if (s.pm25In != null) put(o, "pm25_in", s.pm25In.intValue());
        if (s.pm25Out != null) put(o, "pm25_out", s.pm25Out.intValue());
        return o;
    }

    private static String resolveLocalBridgeUrl(DshGoProviders.Config cfg) {
        if (cfg == null) return "";
        int port = (cfg.bridgePort >= 1024 && cfg.bridgePort <= 65535)
                ? cfg.bridgePort : DshGoProviders.DEFAULT_BRIDGE_PORT;
        String ip = detectLanIpv4();
        if (ip == null || ip.length() == 0) ip = "127.0.0.1";
        return "http://" + ip + ":" + port;
    }

    private static String detectLanIpv4() {
        try {
            java.util.Enumeration<java.net.NetworkInterface> ifaces = java.net.NetworkInterface.getNetworkInterfaces();
            while (ifaces != null && ifaces.hasMoreElements()) {
                java.net.NetworkInterface ni = ifaces.nextElement();
                if (ni == null || !ni.isUp() || ni.isLoopback() || ni.isVirtual()) continue;
                java.util.Enumeration<java.net.InetAddress> addrs = ni.getInetAddresses();
                while (addrs != null && addrs.hasMoreElements()) {
                    java.net.InetAddress a = addrs.nextElement();
                    if (a instanceof java.net.Inet4Address && !a.isLoopbackAddress() && a.isSiteLocalAddress()) {
                        return a.getHostAddress();
                    }
                }
            }
        } catch (Throwable ignored) { }
        return "";
    }

    private static String postJson(String url, String token, JSONObject body, int timeoutMs) {
        if (url == null || url.length() == 0) return "";
        HttpURLConnection conn = null;
        try {
            byte[] payload = DshGoProviders.scrubSecrets(body.toString()).getBytes("UTF-8");
            conn = Net.open(url, timeoutMs);
            conn.setInstanceFollowRedirects(false);
            conn.setRequestMethod("POST");
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
            conn.setRequestProperty("Accept", "application/json");
            if (DshGoProviders.nonEmpty(token)) {
                conn.setRequestProperty("Authorization", "Bearer " + token.trim());
            }
            conn.setFixedLengthStreamingMode(payload.length);
            OutputStream os = conn.getOutputStream();
            os.write(payload);
            os.flush();
            os.close();
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) return "";
            return readAll(conn.getInputStream());
        } catch (Throwable ignored) {
            return "";
        } finally {
            if (conn != null) {
                try { conn.disconnect(); } catch (Throwable ignored) { }
            }
        }
    }

    private static String readAll(InputStream in) {
        if (in == null) return "";
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) > 0) {
                int remain = 131072 - out.size();
                if (remain <= 0) break;
                out.write(buf, 0, Math.min(n, remain));
            }
            return new String(out.toByteArray(), "UTF-8");
        } catch (Throwable ignored) {
            return "";
        } finally {
            try { in.close(); } catch (Throwable ignored) { }
        }
    }

    private static JSONObject scrubJsonObject(JSONObject src) {
        if (src == null) return new JSONObject();
        try {
            return new JSONObject(DshGoProviders.scrubSecrets(src.toString()));
        } catch (Throwable ignored) {
            return new JSONObject();
        }
    }

    private static String trimMaxChars(String s, int maxChars) {
        if (s == null || s.length() <= maxChars) return s != null ? s : "";
        int cut = maxChars;
        if (cut > 0 && Character.isHighSurrogate(s.charAt(cut - 1))) cut--;
        return s.substring(0, cut);
    }

    private static int clampInt(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    private static String safe(String s) {
        return s != null ? s.trim() : "";
    }

    private static void put(JSONObject o, String k, Object v) {
        try { o.put(k, v); } catch (JSONException ignored) { }
    }
}
