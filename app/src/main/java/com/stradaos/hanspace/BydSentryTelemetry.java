package com.stradaos.hanspace;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * 2022 比亚迪汉 DM-i 12V 电瓶守卫、本地驻车哨兵事件记录与多平台遥测推送器。
 * 遵循安全规范：严禁向回环/链路本地/元数据地址推送；公网强制 HTTPS，仅 RFC1918 局域网允许 HTTP；
 * 不接受任意外部 URL 参数，仅读取用户已配置的 SharedPreferences 键。
 */
public final class BydSentryTelemetry {

    public static final String PREF_FILE = HanPrefs.PREF_FILE;
    public static final String PREF_ARMED = "byd_sentry_armed";
    public static final String PREF_STATE = "byd_sentry_state_v1";
    public static final String PREF_WEBHOOK_URL = "byd_webhook_url";
    public static final String PREF_WEBHOOK_TYPE = "byd_webhook_type";

    public static final int MAX_EVENTS = 50;
    public static final float VOLT_CRITICAL_CUTOFF = 11.8f;
    public static final float VOLT_LOW_WARN = 12.2f;
    public static final float VOLT_VALID_MIN = 1.0f;
    public static final int SOC_CRITICAL_PCT = 15;
    public static final int SOC_LOW_WARN_PCT = 20;

    private static final long UNLOCKED_WARN_MS = 180000L; // 3 分钟
    private static final long ALERT_DEBOUNCE_MS = 600000L; // 10 分钟
    private static final int TYRE_LOW_KPA = 210;
    private static final int TYRE_SPREAD_WARN_KPA = 25;
    private static final int CABIN_PM25_ALERT = 115;

    public enum BatteryHealth {
        NORMAL,
        LOW_WARN,
        CRITICAL_CUTOFF
    }

    public static final class GuardEvent {
        public final long timestampMs;
        public final String type;
        public final String severity;
        public final String detail;

        public GuardEvent(long timestampMs, String type, String severity, String detail) {
            this.timestampMs = timestampMs;
            this.type = type != null ? type : "";
            this.severity = severity != null ? severity : "INFO";
            this.detail = detail != null ? detail : "";
        }

        public JSONObject toJson() {
            JSONObject o = new JSONObject();
            try {
                o.put("timestamp_ms", timestampMs);
                o.put("type", type);
                o.put("severity", severity);
                o.put("detail", detail);
            } catch (Throwable ignored) { }
            return o;
        }

        static GuardEvent fromJson(JSONObject o) {
            if (o == null) return null;
            return new GuardEvent(
                o.optLong("timestamp_ms", 0L),
                o.optString("type", ""),
                o.optString("severity", "INFO"),
                o.optString("detail", "")
            );
        }
    }

    private static final Object INST_LOCK = new Object();
    private static BydSentryTelemetry instance;

    private final Context appCtx;
    private boolean armed = false;
    private boolean autoCutoffTriggered = false;
    private BatteryHealth lastHealth = BatteryHealth.NORMAL;
    private final List<GuardEvent> events = new ArrayList<GuardEvent>();

    // 去重与驻车状态
    private long parkedSinceMs = 0L;
    private boolean doorOpenLogged = false;
    private boolean unlockedWarnLogged = false;
    private long lastTyreAlertMs = 0L;
    private long lastAirAlertMs = 0L;

    private BydSentryTelemetry(Context appCtx) {
        this.appCtx = appCtx;
        if (this.appCtx != null) loadFromPrefs();
    }

    public static BydSentryTelemetry getInstance(Context ctx) {
        synchronized (INST_LOCK) {
            if (instance == null) {
                Context app = ctx != null ? ctx.getApplicationContext() : null;
                if (app == null) app = ctx;
                instance = new BydSentryTelemetry(app);
            }
            return instance;
        }
    }

    public static BydSentryTelemetry createInMemory() {
        return new BydSentryTelemetry(null);
    }

    // ───────────────────────── 12V / HV 低电保护评估 ─────────────────────────

    public static BatteryHealth evaluate12VGuardian(Float voltage12V, Integer socPct) {
        boolean voltCrit = voltage12V != null
            && !Float.isNaN(voltage12V.floatValue())
            && voltage12V.floatValue() > VOLT_VALID_MIN
            && voltage12V.floatValue() < VOLT_CRITICAL_CUTOFF;
        boolean socCrit = socPct != null && socPct.intValue() > 0 && socPct.intValue() < SOC_CRITICAL_PCT;
        if (voltCrit || socCrit) return BatteryHealth.CRITICAL_CUTOFF;

        boolean voltLow = voltage12V != null
            && !Float.isNaN(voltage12V.floatValue())
            && voltage12V.floatValue() > VOLT_VALID_MIN
            && voltage12V.floatValue() < VOLT_LOW_WARN;
        boolean socLow = socPct != null && socPct.intValue() > 0 && socPct.intValue() < SOC_LOW_WARN_PCT;
        if (voltLow || socLow) return BatteryHealth.LOW_WARN;

        return BatteryHealth.NORMAL;
    }

    // ───────────────────────── 驻车守卫控制与监控 ─────────────────────────

    public synchronized boolean setArmed(Context ctx, boolean targetArmed) {
        if (targetArmed && lastHealth == BatteryHealth.CRITICAL_CUTOFF) {
            armed = false;
            autoCutoffTriggered = true;
            addEvent(System.currentTimeMillis(), "LOW_12V_CUTOFF", "CRITICAL",
                "当前 12V/动力电池低于保护阈值，拒绝开启驻车哨兵");
            saveToPrefs(ctx);
            return false;
        }
        armed = targetArmed;
        if (targetArmed && lastHealth == BatteryHealth.NORMAL) {
            autoCutoffTriggered = false;
        }
        if (!targetArmed) {
            resetParkedFlags();
        }
        saveToPrefs(ctx);
        return armed;
    }

    public synchronized boolean isArmed() {
        return armed;
    }

    public synchronized boolean isAutoCutoffTriggered() {
        return autoCutoffTriggered;
    }

    public synchronized BatteryHealth getLastHealth() {
        return lastHealth;
    }

    public synchronized List<GuardEvent> getEvents() {
        return Collections.unmodifiableList(new ArrayList<GuardEvent>(events));
    }

    public void recordSyntheticCheck(BydHal.Snapshot snap, long nowMs) {
        onSnapshot(null, snap, nowMs);
    }

    public synchronized void onSnapshot(Context ctx, BydHal.Snapshot snap, long nowMs) {
        if (snap == null) return;
        long ts = nowMs > 0L ? nowMs : System.currentTimeMillis();
        BatteryHealth health = evaluate12VGuardian(snap.voltage12V, snap.socPct);
        lastHealth = health;
        boolean dirty = false;

        boolean parked = isParked(snap);
        if (health == BatteryHealth.CRITICAL_CUTOFF) {
            if (armed || !autoCutoffTriggered) {
                armed = false;
                autoCutoffTriggered = true;
                resetParkedFlags();
                String vText = snap.voltage12V != null ? String.format(Locale.US, "%.2fV", snap.voltage12V) : "—";
                String sText = snap.socPct != null ? snap.socPct + "%" : "—";
                addEvent(ts, "LOW_12V_CUTOFF", "CRITICAL",
                    "触发低电自动撤防（12V=" + vText + "，SOC=" + sText + "）");
                dirty = true;
            }
            if (dirty && ctx != null) saveToPrefs(ctx);
            return;
        }

        // 车辆恢复行驶或充电且电压健康时解除自动切断锁存
        if (autoCutoffTriggered && (!parked || Boolean.TRUE.equals(snap.charging)) && health == BatteryHealth.NORMAL) {
            autoCutoffTriggered = false;
            dirty = true;
        }

        if (!armed || !parked) {
            if (!parked) resetParkedFlags();
            if (dirty && ctx != null) saveToPrefs(ctx);
            return;
        }

        if (parkedSinceMs <= 0L) parkedSinceMs = ts;

        // 1) 落锁状态下车门/后备箱/引擎盖异常打开
        boolean locked = isAnyLocked(snap);
        boolean anyDoorOpen = isAnyDoorOpen(snap.doorsOpen);
        if (locked && anyDoorOpen) {
            if (!doorOpenLogged) {
                doorOpenLogged = true;
                addEvent(ts, "DOOR_OPEN_WHILE_LOCKED", "CRITICAL", "落锁驻车期间检测到车门或舱盖开启");
                dirty = true;
            }
        } else {
            doorOpenLogged = false;
        }

        // 2) 驻车超过 3 分钟未落锁提醒
        if (Boolean.FALSE.equals(snap.allLocked) && (ts - parkedSinceMs) > UNLOCKED_WARN_MS) {
            if (!unlockedWarnLogged) {
                unlockedWarnLogged = true;
                addEvent(ts, "PARKED_UNLOCKED_WARN", "WARN", "驻车超过 3 分钟仍未落锁，请注意车辆安全");
                dirty = true;
            }
        }

        // 3) 胎压偏低或四轮压差 >= 25 kPa
        String tyreIssue = checkTyreIssue(snap);
        if (tyreIssue != null && (lastTyreAlertMs <= 0L || ts - lastTyreAlertMs >= ALERT_DEBOUNCE_MS)) {
            lastTyreAlertMs = ts;
            addEvent(ts, "TYRE_PRESSURE_LOW", "WARN", tyreIssue);
            dirty = true;
        }

        // 4) 车内 PM2.5 >= 115 告警
        if (snap.pm25In != null && snap.pm25In.intValue() >= CABIN_PM25_ALERT) {
            if (lastAirAlertMs <= 0L || ts - lastAirAlertMs >= ALERT_DEBOUNCE_MS) {
                lastAirAlertMs = ts;
                addEvent(ts, "CABIN_AIR_ALERT", "WARN", "车内 PM2.5 升至 " + snap.pm25In + "，建议开启绿净与内循环");
                dirty = true;
            }
        }

        if (dirty && ctx != null) saveToPrefs(ctx);
    }

    // ───────────────────────── 多平台遥测报文构建（纯 Java） ─────────────────────────

    public static JSONObject buildWeComPayload(BydHal.Snapshot s, JSONObject ledger, String note) {
        JSONObject out = new JSONObject();
        JSONObject md = new JSONObject();
        try {
            md.put("content", formatMarkdownReport(s, ledger, note, false));
            out.put("msgtype", "markdown");
            out.put("markdown", md);
        } catch (Throwable ignored) { }
        return out;
    }

    public static JSONObject buildDingTalkPayload(BydHal.Snapshot s, JSONObject ledger, String note) {
        JSONObject out = new JSONObject();
        JSONObject md = new JSONObject();
        try {
            md.put("title", "汉 DM-i 车况简报");
            md.put("text", formatMarkdownReport(s, ledger, note, true));
            out.put("msgtype", "markdown");
            out.put("markdown", md);
        } catch (Throwable ignored) { }
        return out;
    }

    public static JSONObject buildFeishuPayload(BydHal.Snapshot s, JSONObject ledger, String note) {
        JSONObject out = new JSONObject();
        JSONObject content = new JSONObject();
        try {
            content.put("text", formatPlainReport(s, ledger, note));
            out.put("msg_type", "text");
            out.put("content", content);
        } catch (Throwable ignored) { }
        return out;
    }

    public static JSONObject buildHomeAssistantPayload(BydHal.Snapshot s, JSONObject ledger) {
        JSONObject out = new JSONObject();
        try {
            out.put("vehicle", "byd_han_dmi_2022");
            out.put("trim", s != null && s.trim != null ? s.trim : "121");
            if (s != null) {
                if (s.socPct != null) out.put("soc_pct", s.socPct.intValue());
                if (s.sohPct != null) out.put("soh_pct", s.sohPct.intValue());
                if (s.evRangeKm != null) out.put("ev_range_km", s.evRangeKm.intValue());
                if (s.fuelRangeKm != null) out.put("fuel_range_km", s.fuelRangeKm.intValue());
                if (s.totalOdoKm != null) out.put("total_odo_km", s.totalOdoKm.intValue());
                if (s.speedKmh != null) out.put("speed_kmh", round1(s.speedKmh.doubleValue()));
                if (s.gear != null) out.put("gear", s.gear);
                if (s.voltage12V != null) out.put("voltage_12v", round2(s.voltage12V.doubleValue()));
                if (s.charging != null) out.put("charging", s.charging.booleanValue());
                if (s.allLocked != null) out.put("all_locked", s.allLocked.booleanValue());
                if (s.pm25In != null) out.put("pm25_in", s.pm25In.intValue());
                if (s.pm25Out != null) out.put("pm25_out", s.pm25Out.intValue());
                out.put("battery_health", evaluate12VGuardian(s.voltage12V, s.socPct).name());
                JSONObject tyres = new JSONObject();
                if (s.tyreFlKpa != null) tyres.put("fl", s.tyreFlKpa.intValue());
                if (s.tyreFrKpa != null) tyres.put("fr", s.tyreFrKpa.intValue());
                if (s.tyreRlKpa != null) tyres.put("rl", s.tyreRlKpa.intValue());
                if (s.tyreRrKpa != null) tyres.put("rr", s.tyreRrKpa.intValue());
                out.put("tyres_kpa", tyres);
                out.put("timestamp_ms", s.timestampMs);
            }
            if (ledger != null) {
                out.put("projected_ev_range_km", ledger.optDouble("projected_ev_range_km", 0.0));
                out.put("rolling_kwh_per_100km", ledger.optDouble("rolling_kwh_per_100km", 0.0));
                out.put("lfp_calibration_due", ledger.optBoolean("lfp_calibration_due", false));
            }
        } catch (Throwable ignored) { }
        return out;
    }

    public static JSONObject buildAbrpPayload(BydHal.Snapshot s, JSONObject ledger, double lat, double lon) {
        JSONObject root = new JSONObject();
        JSONObject tlm = new JSONObject();
        try {
            long utcSec = (s != null && s.timestampMs > 0L ? s.timestampMs : System.currentTimeMillis()) / 1000L;
            tlm.put("utc", utcSec);
            if (s != null) {
                if (s.socPct != null) tlm.put("soc", s.socPct.intValue());
                if (s.sohPct != null) tlm.put("soh", s.sohPct.intValue());
                if (s.speedKmh != null) tlm.put("speed", round1(s.speedKmh.doubleValue()));
                if (s.batteryPowerKw != null) tlm.put("power", round1(s.batteryPowerKw.doubleValue()));
                if (s.charging != null) tlm.put("is_charging", s.charging.booleanValue() ? 1 : 0);
                tlm.put("is_parked", isParked(s) ? 1 : 0);
                if (s.totalOdoKm != null) tlm.put("odometer", s.totalOdoKm.intValue());
                if (s.voltage12V != null) tlm.put("voltage", round2(s.voltage12V.doubleValue()));
                if (ledger != null && ledger.has("projected_ev_range_km")) {
                    tlm.put("est_battery_range", ledger.optDouble("projected_ev_range_km", 0.0));
                } else if (s.evRangeKm != null) {
                    tlm.put("est_battery_range", s.evRangeKm.intValue());
                }
            }
            if (!Double.isNaN(lat) && !Double.isNaN(lon) && Math.abs(lat) <= 90.0 && Math.abs(lon) <= 180.0) {
                tlm.put("lat", lat);
                tlm.put("lon", lon);
            }
            root.put("tlm", tlm);
        } catch (Throwable ignored) { }
        return root;
    }

    // ───────────────────────── Webhook 安全校验与发送 ─────────────────────────

    public static boolean isAllowedWebhookUrl(String url) {
        if (url == null) return false;
        String trimmed = url.trim();
        if (trimmed.length() == 0) return false;
        URI uri;
        try {
            uri = new URI(trimmed);
        } catch (Throwable ignored) {
            return false;
        }
        String scheme = uri.getScheme();
        if (scheme == null) return false;
        scheme = scheme.toLowerCase(Locale.US);
        if (!"https".equals(scheme) && !"http".equals(scheme)) return false;

        // 严禁 URL 内嵌用户名/密码凭据
        if (uri.getUserInfo() != null) return false;
        String rawAuth = uri.getRawAuthority();
        if (rawAuth != null && rawAuth.indexOf('@') >= 0) return false;

        String host = uri.getHost();
        if (host == null || host.length() == 0) return false;
        String h = host.toLowerCase(Locale.US);
        if (h.startsWith("[") && h.endsWith("]")) {
            h = h.substring(1, h.length() - 1);
        }
        if (h.indexOf('%') >= 0) return false;
        while (h.endsWith(".")) {
            h = h.substring(0, h.length() - 1);
        }
        if (h.length() == 0) return false;

        // 禁止 localhost 及 *.localhost
        if ("localhost".equals(h) || h.endsWith(".localhost")) {
            return false;
        }

        boolean isHttps = "https".equals(scheme);

        // IPv6 字面量处理
        if (h.indexOf(':') >= 0) {
            if (!isHttps) return false;
            byte[] v6 = parseIpv6Bytes(h);
            if (v6 == null) return false;
            return !isBlockedIpv6(v6);
        }

        // 无冒号：严格区分数值型 IP 与域名
        String[] labels = h.split("\\.", -1);
        boolean allNumericOrHex = true;
        for (int i = 0; i < labels.length; i++) {
            String seg = labels[i];
            if (seg.length() == 0) return false;
            char c0 = seg.charAt(0);
            boolean numericStart = (c0 >= '0' && c0 <= '9');
            boolean hexStart = seg.length() >= 2 && c0 == '0' && (seg.charAt(1) == 'x' || seg.charAt(1) == 'X');
            if (!numericStart && !hexStart) {
                allNumericOrHex = false;
            }
        }

        if (allNumericOrHex) {
            int[] v4 = parseStrictIpv4(h);
            if (v4 == null) return false;
            if (isBlockedIpv4(v4[0], v4[1], v4[2], v4[3])) return false;
            if (isHttps) return true;
            return isRfc1918(v4[0], v4[1]);
        }

        // 普通域名：公网仅允许 HTTPS
        return isHttps;
    }

    private static boolean isBlockedIpv4(int o0, int o1, int o2, int o3) {
        return o0 == 0 || o0 == 127 || (o0 == 169 && o1 == 254) || o0 >= 224;
    }

    private static boolean isRfc1918(int o0, int o1) {
        if (o0 == 10) return true;
        if (o0 == 192 && o1 == 168) return true;
        return o0 == 172 && o1 >= 16 && o1 <= 31;
    }

    private static int[] parseStrictIpv4(String host) {
        String[] parts = host.split("\\.", -1);
        if (parts.length != 4) return null;
        int[] o = new int[4];
        for (int i = 0; i < 4; i++) {
            String p = parts[i];
            if (p.length() == 0 || p.length() > 3) return null;
            if (p.length() > 1 && p.charAt(0) == '0') return null;
            for (int j = 0; j < p.length(); j++) {
                char ch = p.charAt(j);
                if (ch < '0' || ch > '9') return null;
            }
            int v;
            try {
                v = Integer.parseInt(p);
            } catch (Throwable ignored) {
                return null;
            }
            if (v < 0 || v > 255) return null;
            o[i] = v;
        }
        return o;
    }

    private static byte[] parseIpv6Bytes(String ip) {
        if (ip == null || ip.length() < 2) return null;
        int dbl = ip.indexOf("::");
        if (dbl >= 0 && ip.indexOf("::", dbl + 2) >= 0) return null;

        String leftPart;
        String rightPart;
        if (dbl >= 0) {
            leftPart = ip.substring(0, dbl);
            rightPart = ip.substring(dbl + 2);
        } else {
            leftPart = ip;
            rightPart = "";
        }

        String[] leftTokens = leftPart.length() == 0 ? new String[0] : leftPart.split(":", -1);
        String[] rightTokens = rightPart.length() == 0 ? new String[0] : rightPart.split(":", -1);

        int[] words = new int[8];
        int leftCount = 0;
        int rightCount = 0;
        int[] rightWords = new int[8];

        // 嵌入 IPv4 尾部只能出现在最末尾
        for (int i = 0; i < leftTokens.length; i++) {
            String tok = leftTokens[i];
            if (tok.length() == 0) return null;
            if (tok.indexOf('.') >= 0) {
                if (dbl >= 0 || i != leftTokens.length - 1) return null;
                int[] v4 = parseStrictIpv4(tok);
                if (v4 == null || leftCount > 6) return null;
                words[leftCount++] = (v4[0] << 8) | v4[1];
                words[leftCount++] = (v4[2] << 8) | v4[3];
            } else {
                int w = parseHextet(tok);
                if (w < 0 || leftCount >= 8) return null;
                words[leftCount++] = w;
            }
        }

        if (dbl >= 0) {
            for (int i = 0; i < rightTokens.length; i++) {
                String tok = rightTokens[i];
                if (tok.length() == 0) return null;
                if (tok.indexOf('.') >= 0) {
                    if (i != rightTokens.length - 1) return null;
                    int[] v4 = parseStrictIpv4(tok);
                    if (v4 == null || rightCount > 6) return null;
                    rightWords[rightCount++] = (v4[0] << 8) | v4[1];
                    rightWords[rightCount++] = (v4[2] << 8) | v4[3];
                } else {
                    int w = parseHextet(tok);
                    if (w < 0 || rightCount >= 8) return null;
                    rightWords[rightCount++] = w;
                }
            }
            if (leftCount + rightCount >= 8) return null;
            int tailStart = 8 - rightCount;
            for (int i = 0; i < rightCount; i++) {
                words[tailStart + i] = rightWords[i];
            }
        } else if (leftCount != 8) {
            return null;
        }

        byte[] out = new byte[16];
        for (int i = 0; i < 8; i++) {
            out[i * 2] = (byte) ((words[i] >> 8) & 0xFF);
            out[i * 2 + 1] = (byte) (words[i] & 0xFF);
        }
        return out;
    }

    private static int parseHextet(String tok) {
        if (tok.length() == 0 || tok.length() > 4) return -1;
        int val = 0;
        for (int i = 0; i < tok.length(); i++) {
            char c = tok.charAt(i);
            int d;
            if (c >= '0' && c <= '9') d = c - '0';
            else if (c >= 'a' && c <= 'f') d = 10 + (c - 'a');
            else return -1;
            val = (val << 4) | d;
        }
        return val;
    }

    private static boolean isBlockedIpv6(byte[] b) {
        int b0 = b[0] & 0xFF;
        int b1 = b[1] & 0xFF;
        // 链路本地 fe80::/10 与组播 ff00::/8
        if (b0 == 0xFE && (b1 & 0xC0) == 0x80) return true;
        if (b0 == 0xFF) return true;

        boolean lead10Zero = true;
        for (int i = 0; i < 10; i++) {
            if (b[i] != 0) {
                lead10Zero = false;
                break;
            }
        }
        if (lead10Zero) {
            int b10 = b[10] & 0xFF;
            int b11 = b[11] & 0xFF;
            // 未指定 :: 与回环 ::1，以及 IPv4-compatible ::/96
            if (b10 == 0 && b11 == 0) {
                int v0 = b[12] & 0xFF;
                int v1 = b[13] & 0xFF;
                int v2 = b[14] & 0xFF;
                int v3 = b[15] & 0xFF;
                if (v0 == 0 && v1 == 0 && v2 == 0 && (v3 == 0 || v3 == 1)) return true;
                return isBlockedIpv4(v0, v1, v2, v3);
            }
            // IPv4-mapped ::ffff:0:0/96
            if (b10 == 0xFF && b11 == 0xFF) {
                return isBlockedIpv4(b[12] & 0xFF, b[13] & 0xFF, b[14] & 0xFF, b[15] & 0xFF);
            }
        }

        // NAT64 熟知前缀 64:ff9b::/96
        if (b0 == 0x00 && b1 == 0x64 && (b[2] & 0xFF) == 0xFF && (b[3] & 0xFF) == 0x9B) {
            boolean midZero = true;
            for (int i = 4; i < 12; i++) {
                if (b[i] != 0) {
                    midZero = false;
                    break;
                }
            }
            if (midZero) {
                return isBlockedIpv4(b[12] & 0xFF, b[13] & 0xFF, b[14] & 0xFF, b[15] & 0xFF);
            }
        }
        return false;
    }

    public static BydHal.OpResult pushToConfiguredWebhook(Context ctx, BydHal.Snapshot s,
                                                           JSONObject ledger, String targetOverride,
                                                           String note) {
        if (ctx == null) {
            return BydHal.OpResult.fail("缺少 Android 上下文，无法读取 Webhook 配置", false);
        }
        if (s != null && evaluate12VGuardian(s.voltage12V, s.socPct) == BatteryHealth.CRITICAL_CUTOFF) {
            return BydHal.OpResult.fail("12V/动力电池低于临界阈值，已拦截遥测推送以保护电瓶", false);
        }
        SharedPreferences p = ctx.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE);
        String url = p.getString(PREF_WEBHOOK_URL, "");
        String cfgType = p.getString(PREF_WEBHOOK_TYPE, "wecom");
        if (url == null || url.trim().length() == 0) {
            return BydHal.OpResult.fail("未配置 Webhook URL（launcher/" + PREF_WEBHOOK_URL + "）", false);
        }
        url = url.trim();
        if (!isAllowedWebhookUrl(url)) {
            return BydHal.OpResult.fail("Webhook URL 被安全策略拒绝（公网仅允许 HTTPS，HTTP 仅限 RFC1918 局域网）", false);
        }

        String target = (targetOverride != null && targetOverride.trim().length() > 0 && !"configured".equalsIgnoreCase(targetOverride.trim()))
            ? targetOverride.trim().toLowerCase(Locale.US)
            : (cfgType != null ? cfgType.trim().toLowerCase(Locale.US) : "wecom");

        JSONObject payload;
        if ("dingtalk".equals(target)) {
            payload = buildDingTalkPayload(s, ledger, note);
        } else if ("feishu".equals(target)) {
            payload = buildFeishuPayload(s, ledger, note);
        } else if ("home_assistant".equals(target) || "ha".equals(target)) {
            payload = buildHomeAssistantPayload(s, ledger);
        } else if ("abrp".equals(target)) {
            payload = buildAbrpPayload(s, ledger, Double.NaN, Double.NaN);
        } else {
            payload = buildWeComPayload(s, ledger, note);
        }

        HttpURLConnection conn = null;
        try {
            Net.init(ctx);
            conn = Net.open(url, 8000);
            conn.setInstanceFollowRedirects(false);
            conn.setRequestMethod("POST");
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
            byte[] body = payload.toString().getBytes("UTF-8");
            conn.setFixedLengthStreamingMode(body.length);
            OutputStream os = conn.getOutputStream();
            try {
                os.write(body);
                os.flush();
            } finally {
                os.close();
            }
            int code = conn.getResponseCode();
            if (code >= 300 && code < 400) {
                return BydHal.OpResult.fail("Webhook 推送被拦截：禁止重定向（HTTP " + code + "）", false);
            }
            if (code >= 200 && code < 300) {
                return BydHal.OpResult.ok("已推送车况遥测至 " + target + "（HTTP " + code + "）");
            }
            return BydHal.OpResult.fail("Webhook 推送失败：HTTP " + code, false);
        } catch (Throwable t) {
            return BydHal.OpResult.fail("Webhook 推送异常：" + t.getClass().getSimpleName(), false);
        } finally {
            if (conn != null) {
                try { conn.disconnect(); } catch (Throwable ignored) { }
            }
        }
    }

    public synchronized JSONObject toSentryJson(BydHal.Snapshot s, JSONObject ledger) {
        JSONObject out = new JSONObject();
        JSONArray evArr = new JSONArray();
        for (int i = 0; i < events.size(); i++) evArr.put(events.get(i).toJson());
        BatteryHealth health = s != null ? evaluate12VGuardian(s.voltage12V, s.socPct) : lastHealth;
        boolean whConfigured = false;
        String whType = "wecom";
        if (appCtx != null) {
            try {
                SharedPreferences p = appCtx.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE);
                String u = p.getString(PREF_WEBHOOK_URL, "");
                whConfigured = u != null && u.trim().length() > 0 && isAllowedWebhookUrl(u);
                whType = p.getString(PREF_WEBHOOK_TYPE, "wecom");
            } catch (Throwable ignored) { }
        }
        try {
            out.put("armed", armed);
            out.put("auto_cutoff_triggered", autoCutoffTriggered);
            out.put("battery_health", health.name());
            if (s != null) {
                if (s.voltage12V != null) out.put("voltage_12v", round2(s.voltage12V.doubleValue()));
                if (s.socPct != null) out.put("soc_pct", s.socPct.intValue());
                if (s.gear != null) out.put("gear", s.gear);
            }
            out.put("event_count", events.size());
            out.put("events", evArr);
            out.put("webhook_configured", whConfigured);
            out.put("webhook_type", whType);
            out.put("preview_summary", formatPlainReport(s, ledger, null));
        } catch (Throwable ignored) { }
        return out;
    }

    // ───────────────────────── 内部辅助 ─────────────────────────

    private void addEvent(long ts, String type, String severity, String detail) {
        events.add(new GuardEvent(ts, type, severity, detail));
        while (events.size() > MAX_EVENTS) events.remove(0);
    }

    private void resetParkedFlags() {
        parkedSinceMs = 0L;
        doorOpenLogged = false;
        unlockedWarnLogged = false;
    }

    private static boolean isParked(BydHal.Snapshot s) {
        if (s == null) return false;
        if (s.isMoving()) return false;
        return s.gear != null && "P".equalsIgnoreCase(s.gear.trim());
    }

    private static boolean isAnyLocked(BydHal.Snapshot s) {
        if (Boolean.TRUE.equals(s.allLocked)) return true;
        if (s.doorsLocked != null) {
            for (int i = 0; i < s.doorsLocked.length; i++) {
                if (Boolean.TRUE.equals(s.doorsLocked[i])) return true;
            }
        }
        return false;
    }

    private static boolean isAnyDoorOpen(Boolean[] doors) {
        if (doors == null) return false;
        for (int i = 0; i < doors.length; i++) {
            if (Boolean.TRUE.equals(doors[i])) return true;
        }
        return false;
    }

    private static String checkTyreIssue(BydHal.Snapshot s) {
        Integer[] vals = {s.tyreFlKpa, s.tyreFrKpa, s.tyreRlKpa, s.tyreRrKpa};
        int min = Integer.MAX_VALUE;
        int max = Integer.MIN_VALUE;
        int count = 0;
        for (int i = 0; i < vals.length; i++) {
            if (vals[i] == null) continue;
            int v = vals[i].intValue();
            if (v < TYRE_LOW_KPA) {
                return "检测到胎压偏低：" + v + " kPa（阈值 " + TYRE_LOW_KPA + " kPa）";
            }
            if (v < min) min = v;
            if (v > max) max = v;
            count++;
        }
        if (count >= 2 && (max - min) >= TYRE_SPREAD_WARN_KPA) {
            return "四轮胎压差过大：" + (max - min) + " kPa（最高 " + max + " / 最低 " + min + "）";
        }
        return null;
    }

    private static String formatMarkdownReport(BydHal.Snapshot s, JSONObject ledger, String note, boolean dingTitle) {
        StringBuilder sb = new StringBuilder();
        sb.append(dingTitle ? "### 汉 DM-i 车况简报\n" : "**汉 DM-i 车况简报**\n");
        sb.append(formatPlainBody(s, ledger, note));
        return sb.toString();
    }

    private static String formatPlainReport(BydHal.Snapshot s, JSONObject ledger, String note) {
        return "汉 DM-i 车况简报\n" + formatPlainBody(s, ledger, note);
    }

    private static String formatPlainBody(BydHal.Snapshot s, JSONObject ledger, String note) {
        StringBuilder sb = new StringBuilder();
        if (s != null) {
            sb.append("电量：").append(s.socPct != null ? s.socPct + "%" : "—")
              .append("（").append(s.driveMode != null ? s.driveMode : "—").append("）\n");
            sb.append("续航：纯电 ").append(s.evRangeKm != null ? s.evRangeKm + "km" : "—")
              .append(" / 燃油 ").append(s.fuelRangeKm != null ? s.fuelRangeKm + "km" : "—").append('\n');
            sb.append("12V：").append(s.voltage12V != null ? String.format(Locale.US, "%.2fV", s.voltage12V) : "—")
              .append("（").append(evaluate12VGuardian(s.voltage12V, s.socPct).name()).append("）\n");
            sb.append("状态：").append(s.gear != null ? s.gear : "—")
              .append(" · ").append(Boolean.TRUE.equals(s.allLocked) ? "已落锁" : "未全锁")
              .append(" · PM2.5 ").append(s.pm25In != null ? s.pm25In : "—").append('\n');
        }
        if (ledger != null) {
            sb.append("预测实际纯电续航：").append(ledger.optDouble("projected_ev_range_km", 0.0)).append(" km")
              .append("（均值 ").append(ledger.optDouble("rolling_kwh_per_100km", 0.0)).append(" kWh/100km）\n");
        }
        if (note != null && note.trim().length() > 0) {
            sb.append("备注：").append(note.trim());
        }
        return sb.toString().trim();
    }

    private void loadFromPrefs() {
        try {
            SharedPreferences p = appCtx.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE);
            armed = p.getBoolean(PREF_ARMED, false);
            String raw = p.getString(PREF_STATE, "");
            if (raw == null || raw.length() == 0) return;
            JSONObject o = new JSONObject(raw);
            autoCutoffTriggered = o.optBoolean("auto_cutoff_triggered", false);
            JSONArray ea = o.optJSONArray("events");
            if (ea != null) {
                for (int i = 0; i < ea.length(); i++) {
                    GuardEvent ev = GuardEvent.fromJson(ea.optJSONObject(i));
                    if (ev != null) addEvent(ev.timestampMs, ev.type, ev.severity, ev.detail);
                }
            }
        } catch (Throwable ignored) { }
    }

    private void saveToPrefs(Context ctx) {
        Context target = ctx != null ? ctx : appCtx;
        if (target == null) return;
        try {
            JSONObject o = new JSONObject();
            o.put("auto_cutoff_triggered", autoCutoffTriggered);
            JSONArray ea = new JSONArray();
            for (int i = 0; i < events.size(); i++) ea.put(events.get(i).toJson());
            o.put("events", ea);
            SharedPreferences p = target.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE);
            p.edit().putBoolean(PREF_ARMED, armed).putString(PREF_STATE, o.toString()).apply();
        } catch (Throwable ignored) { }
    }

    private static double round1(double v) {
        return Math.round(v * 10.0) / 10.0;
    }

    private static double round2(double v) {
        return Math.round(v * 100.0) / 100.0;
    }
}
