package com.stradaos.hanspace;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Three-tier automotive safety policy gate for DSHGO tool executions.
 * Fail-closed for HIGH_RISK actions when moving, unapproved, timed out, or missing an approval handler.
 */
public final class DshGoSafetyGate {

    public enum Risk {
        SAFE_READ,
        CABIN_ACTUATION,
        HIGH_RISK
    }

    public static final long DEFAULT_APPROVAL_TIMEOUT_MS = 60_000L;
    public static final float HIGH_RISK_SPEED_LIMIT_KMH = 1.0f;
    public static final float TRUNK_SPEED_LIMIT_KMH = 3.0f;
    public static final float MIRROR_FOLD_SPEED_LIMIT_KMH = 10.0f;
    public static final float SPLIT_SCREEN_SPEED_LIMIT_KMH = 30.0f;
    public static final float LAYOUT_COMPOSE_SPEED_LIMIT_KMH = 40.0f;
    public static final float WINDOW_DOWNGRADE_SPEED_KMH = 60.0f;

    private static final Set<String> SAFE_READ_TOOLS = new HashSet<String>(Arrays.asList(
        "byd_query_vehicle_status",
        "dmi_energy_advisor",
        "china_weather_air",
        "byd_trip_energy_ledger"
    ));

    private static final Set<String> CABIN_TOOLS = new HashSet<String>(Arrays.asList(
        "byd_control_ac",
        "byd_control_seat_comfort",
        "byd_control_windows_sunroof",
        "byd_control_air_purifier",
        "byd_control_driving_features",
        "dshgo_scene_macro",
        "china_navigate",
        "china_play_music",
        "car_media_control",
        "car_launch_app",
        "dmi_maintenance_manager",
        "dshgo_remote_agent"
    ));

    private static final Set<String> HIGH_RISK_TOOLS = new HashSet<String>(Arrays.asList(
        "byd_control_door_lock",
        "obd_clear_dtc"
    ));

    public static final class Decision {
        public final Risk risk;
        public final boolean allowed;
        public final boolean modified;
        public final String reason;
        public final JSONObject effectiveArgs;

        public Decision(Risk risk, boolean allowed, boolean modified, String reason, JSONObject effectiveArgs) {
            this.risk = risk;
            this.allowed = allowed;
            this.modified = modified;
            this.reason = reason != null ? reason : "";
            this.effectiveArgs = effectiveArgs != null ? effectiveArgs : new JSONObject();
        }
    }

    public interface ApprovalHandler {
        boolean approve(String toolName, JSONObject args, String reason, long timeoutMs);
    }

    private final long approvalTimeoutMs;

    public DshGoSafetyGate() {
        this(DEFAULT_APPROVAL_TIMEOUT_MS);
    }

    public DshGoSafetyGate(long approvalTimeoutMs) {
        this.approvalTimeoutMs = approvalTimeoutMs > 0 ? approvalTimeoutMs : DEFAULT_APPROVAL_TIMEOUT_MS;
    }

    public long getApprovalTimeoutMs() {
        return approvalTimeoutMs;
    }

    public static Risk classify(String toolName, JSONObject args) {
        if (toolName == null || toolName.trim().isEmpty()) return Risk.HIGH_RISK;
        String name = toolName.trim();
        String action = args != null ? args.optString("action", "").trim().toLowerCase(Locale.US) : "";
        if (HIGH_RISK_TOOLS.contains(name)) return Risk.HIGH_RISK;
        if ("obd_diagnose_health".equals(name)) {
            if ("clear_dtc".equals(action) || "clear".equals(action) || "reset".equals(action)) {
                return Risk.HIGH_RISK;
            }
            return Risk.SAFE_READ;
        }
        if ("byd_sentry_guardian".equals(name)) {
            if (action.isEmpty() || "status".equals(action) || "events".equals(action)) {
                return Risk.SAFE_READ;
            }
            if ("arm".equals(action) || "disarm".equals(action)) {
                return Risk.CABIN_ACTUATION;
            }
            return Risk.HIGH_RISK;
        }
        if ("byd_telemetry_push".equals(name)) {
            if (action.isEmpty() || "preview".equals(action)) {
                return Risk.SAFE_READ;
            }
            if ("push".equals(action)) {
                return Risk.CABIN_ACTUATION;
            }
            return Risk.HIGH_RISK;
        }
        if ("byd_split_interconnect".equals(name)) {
            if (action.isEmpty() || "detect".equals(action)) {
                return Risk.SAFE_READ;
            }
            if ("interconnect".equals(action) || "split_screen".equals(action)) {
                return Risk.CABIN_ACTUATION;
            }
            return Risk.HIGH_RISK;
        }
        if ("cockpit_layout_compose".equals(name)) {
            if (action.isEmpty() || "get".equals(action) || "list_presets".equals(action)) {
                return Risk.SAFE_READ;
            }
            if ("preset".equals(action) || "compose".equals(action) || "undo".equals(action)
                    || "reset".equals(action) || "auto_adapt".equals(action) || "set_wallpaper".equals(action)) {
                return Risk.CABIN_ACTUATION;
            }
            return Risk.HIGH_RISK;
        }
        if ("whale_persona_voice".equals(name)) {
            if (action.isEmpty() || "status".equals(action) || "get_wake_config".equals(action)
                    || "check_balance".equals(action) || "memory_list".equals(action)) {
                return Risk.SAFE_READ;
            }
            if ("set_persona".equals(action) || "set_emotion".equals(action)
                    || "voice_mode".equals(action) || "stop_speech".equals(action)
                    || "end_session".equals(action) || "set_wake_word".equals(action)
                    || "memory_save".equals(action) || "memory_forget".equals(action)) {
                return Risk.CABIN_ACTUATION;
            }
            return Risk.HIGH_RISK;
        }
        if ("byd_xiaodi_cabin_system".equals(name)) {
            if ("trunk_open".equals(action) || "trunk_close".equals(action)) {
                return Risk.HIGH_RISK;
            }
            if (action.isEmpty() || "status".equals(action)) {
                return Risk.SAFE_READ;
            }
            if ("ambient_light".equals(action) || "cabin_light".equals(action)
                    || "mirror_fold".equals(action) || "mirror_unfold".equals(action)
                    || "screen_brightness".equals(action) || "screen_rotate".equals(action)
                    || "screen_off".equals(action) || "screen_on".equals(action)
                    || "dashcam_photo".equals(action) || "dashcam_lock".equals(action)
                    || "open_radio".equals(action) || "dial_phone".equals(action)
                    || "set_volume".equals(action) || "go_home".equals(action)
                    || "handoff_xiaodi".equals(action)) {
                return Risk.CABIN_ACTUATION;
            }
            return Risk.HIGH_RISK;
        }
        if (SAFE_READ_TOOLS.contains(name)) return Risk.SAFE_READ;
        if (CABIN_TOOLS.contains(name)) return Risk.CABIN_ACTUATION;
        // Unknown tool names fail safe as HIGH_RISK.
        return Risk.HIGH_RISK;
    }

    public Decision evaluate(String toolName, JSONObject args, float speedKmh) {
        return evaluate(toolName, args, speedKmh, null);
    }

    public Decision evaluate(final String toolName, JSONObject args, float speedKmh, final ApprovalHandler handler) {
        final JSONObject eff = copyJson(args);
        Risk risk = classify(toolName, eff);

        if (risk == Risk.SAFE_READ) {
            return new Decision(risk, true, false, "", eff);
        }

        if (risk == Risk.HIGH_RISK) {
            float limit = "byd_xiaodi_cabin_system".equals(toolName) ? TRUNK_SPEED_LIMIT_KMH : HIGH_RISK_SPEED_LIMIT_KMH;
            if (!Float.isNaN(speedKmh) && speedKmh > limit) {
                String msg = "车辆行驶中（" + formatSpeed(speedKmh) + " km/h），出于安全禁止执行高风险操作：" + toolName;
                return new Decision(risk, false, false, msg, eff);
            }
            String promptReason = buildHighRiskReason(toolName, eff, speedKmh);
            if (handler == null) {
                return new Decision(risk, false, false, "高风险操作需要驾驶员确认（当前无确认通道，已拒绝）：" + promptReason, eff);
            }
            boolean approved = awaitApproval(handler, toolName, copyJson(eff), promptReason, approvalTimeoutMs);
            if (!approved) {
                return new Decision(risk, false, false, "高风险操作未获确认或已超时，已取消执行。", eff);
            }
            return new Decision(risk, true, false, promptReason, eff);
        }

        // CABIN_ACTUATION
        if ("byd_xiaodi_cabin_system".equals(toolName)) {
            String action = eff.optString("action", "").trim().toLowerCase(Locale.US);
            if ("mirror_fold".equals(action) || "mirror_unfold".equals(action)) {
                if (Float.isNaN(speedKmh) || Float.isInfinite(speedKmh) || speedKmh < 0f) {
                    return new Decision(risk, false, false,
                            "车速未知，禁止折叠/展开外后视镜，请确认车机连接正常并在停车或低速时操作", eff);
                }
                if (speedKmh > MIRROR_FOLD_SPEED_LIMIT_KMH) {
                    return new Decision(risk, false, false,
                            "车速超过 10 km/h 时禁止折叠/展开外后视镜，请低速或停车后再操作", eff);
                }
            }
        }
        if ("cockpit_layout_compose".equals(toolName)) {
            String action = eff.optString("action", "").trim().toLowerCase(Locale.US);
            if ("compose".equals(action)) {
                if (Float.isNaN(speedKmh) || Float.isInfinite(speedKmh) || speedKmh < 0f) {
                    return new Decision(risk, false, false,
                            "车速未知，禁止动态编排座舱布局，请确认车机连接正常并在停车或低速时操作", eff);
                }
                if (speedKmh > LAYOUT_COMPOSE_SPEED_LIMIT_KMH) {
                    return new Decision(risk, false, false,
                            "车速超过 40 km/h 时禁止动态编排自定义布局，可随时切换预设或恢复三栏布局", eff);
                }
            }
        }
        if ("byd_split_interconnect".equals(toolName)) {
            String action = eff.optString("action", "").trim().toLowerCase(Locale.US);
            if ("split_screen".equals(action)) {
                if (Float.isNaN(speedKmh) || Float.isInfinite(speedKmh) || speedKmh < 0f) {
                    return new Decision(risk, false, false,
                            "车速未知，禁止重新编排分屏应用，请确认车机连接正常并在停车或低速时操作", eff);
                }
                if (speedKmh > SPLIT_SCREEN_SPEED_LIMIT_KMH) {
                    return new Decision(risk, false, false,
                            "车速超过 30 km/h 时禁止重新编排分屏应用，请停车或低速时操作", eff);
                }
            }
        }
        if ("byd_control_windows_sunroof".equals(toolName)
                && !Float.isNaN(speedKmh) && speedKmh > WINDOW_DOWNGRADE_SPEED_KMH) {
            String target = eff.optString("target", "windows").trim().toLowerCase(Locale.US);
            String action = eff.optString("action", "").trim().toLowerCase(Locale.US);
            if (!"sunshade".equals(target)
                    && ("open".equals(action) || "open_full".equals(action) || "full_open".equals(action))) {
                try {
                    eff.put("action", "ventilate");
                    if (eff.has("percent") && eff.optInt("percent", 0) > 20) {
                        eff.put("percent", 20);
                    }
                } catch (JSONException ignored) { }
                String note = "安全提示：车速 " + formatSpeed(speedKmh) + " km/h（高于 60 km/h），已将完全开启车窗/天窗降级为透气微开。";
                return new Decision(risk, true, true, note, eff);
            }
        }
        return new Decision(risk, true, false, "", eff);
    }

    private static String buildHighRiskReason(String toolName, JSONObject args, float speedKmh) {
        String base;
        if ("byd_control_door_lock".equals(toolName)) {
            String action = args.optString("action", "lock").toLowerCase(Locale.US);
            base = "unlock".equals(action) ? "解锁全车门锁" : "锁定全车门锁";
        } else if ("obd_clear_dtc".equals(toolName) || "obd_diagnose_health".equals(toolName)) {
            base = "清除车辆 OBD 故障码";
        } else if ("byd_xiaodi_cabin_system".equals(toolName)) {
            String action = args.optString("action", "").toLowerCase(Locale.US);
            base = "trunk_close".equals(action) ? "关闭电动后备箱" : "打开电动后备箱";
        } else {
            base = "执行高风险操作 " + toolName;
        }
        if (Float.isNaN(speedKmh)) {
            return base + "（车速未知，请确认已挂 P 挡停稳）";
        }
        return base + "（当前车速 " + formatSpeed(speedKmh) + " km/h）";
    }

    private static boolean awaitApproval(final ApprovalHandler handler, final String toolName,
                                           final JSONObject args, final String reason, final long timeoutMs) {
        final CountDownLatch latch = new CountDownLatch(1);
        final AtomicBoolean result = new AtomicBoolean(false);
        final AtomicReference<Throwable> error = new AtomicReference<Throwable>();
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    result.set(handler.approve(toolName, args, reason, timeoutMs));
                } catch (Throwable ex) {
                    error.set(ex);
                    result.set(false);
                } finally {
                    latch.countDown();
                }
            }
        }, "dshgo-approval");
        t.setDaemon(true);
        t.start();
        try {
            boolean done = latch.await(timeoutMs, TimeUnit.MILLISECONDS);
            if (!done || error.get() != null) {
                t.interrupt();
                return false;
            }
            return result.get();
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
            t.interrupt();
            return false;
        }
    }

    private static String formatSpeed(float speedKmh) {
        return String.format(Locale.US, "%.1f", speedKmh);
    }

    private static JSONObject copyJson(JSONObject src) {
        if (src == null) return new JSONObject();
        try {
            return new JSONObject(src.toString());
        } catch (JSONException e) {
            return new JSONObject();
        }
    }
}
