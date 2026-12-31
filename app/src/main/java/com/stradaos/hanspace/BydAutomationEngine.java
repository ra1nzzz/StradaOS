package com.stradaos.hanspace;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Clean-room visual WHEN -> THEN automation rule engine for 2022 BYD Han DM-i.
 * - Up to 50 rules, edge-triggered (false -> true), per-rule cooldown, optional 15s confirm popup.
 * - Strict speed safety gates:
 *   - Windows open/vent blocked > 120 km/h (or unknown speed)
 *   - Sunroof open blocked > 80 km/h (or unknown speed)
 *   - Door unlock blocked > 30 km/h (or unknown speed)
 * - Includes 6 pre-built Han DM-i templates (disabled by default for user opt-in).
 * - Strict Java 8 / minSdk 16 compatible.
 */
public final class BydAutomationEngine {

    public static final String PREF_FILE = HanPrefs.PREF_FILE;
    public static final String PREF_RULES_JSON = "byd_auto_rules_v1";
    public static final String PREF_LOGS_JSON = "byd_auto_logs_v1";
    public static final String PREF_VOL_KNOB_PAUSE = "byd_vol_knob_pause";
    public static final int MAX_RULES = 50;
    public static final int MAX_LOGS = 40;

    // Trigger types
    public static final String TRG_SOC_LT = "soc_lt";
    public static final String TRG_SPEED_GT = "speed_gt";
    public static final String TRG_OUT_TEMP_LT = "out_temp_lt";
    public static final String TRG_OUT_TEMP_GT = "out_temp_gt";
    public static final String TRG_PM25_GT = "pm25_gt";
    public static final String TRG_GEAR_EQ = "gear_eq";
    public static final String TRG_VOLT12_LT = "volt12_lt";

    // Action types
    public static final String ACT_AC_RECIRC_ON = "ac_recirc_on";
    public static final String ACT_AC_ON_22 = "ac_on_22";
    public static final String ACT_SUNSHADE_CLOSE = "sunshade_close";
    public static final String ACT_SUNROOF_OPEN_VENT = "sunroof_open_vent";
    public static final String ACT_WINDOWS_VENT = "windows_vent";
    public static final String ACT_DOOR_UNLOCK = "door_unlock";
    public static final String ACT_SEAT_VENT_HIGH = "seat_vent_high";
    public static final String ACT_SEAT_HEAT_STEERING = "seat_heat_steering";
    public static final String ACT_PURIFIER_ON = "purifier_on";
    public static final String ACT_SENTRY_DISARM = "sentry_disarm";
    public static final String ACT_TOAST_NOTE = "toast_note";

    public static final class Rule {
        public String id;
        public String name;
        public boolean enabled;
        public String triggerType;
        public String triggerValue;
        public String actionType;
        public String actionNote;
        public int cooldownSec;
        public boolean askBeforeRun;
        public int fireCount;
        public long lastFiredMs;

        public Rule(String id, String name, boolean enabled, String triggerType, String triggerValue,
                    String actionType, String actionNote, int cooldownSec, boolean askBeforeRun) {
            this.id = id != null && id.length() > 0 ? id : UUID.randomUUID().toString().substring(0, 8);
            this.name = name != null ? name : "未命名规则";
            this.enabled = enabled;
            this.triggerType = triggerType != null ? triggerType : TRG_SOC_LT;
            this.triggerValue = triggerValue != null ? triggerValue : "20";
            this.actionType = actionType != null ? actionType : ACT_AC_RECIRC_ON;
            this.actionNote = actionNote != null ? actionNote : "";
            this.cooldownSec = Math.max(10, cooldownSec);
            this.askBeforeRun = askBeforeRun;
        }

        public JSONObject toJson() {
            JSONObject o = new JSONObject();
            try {
                o.put("id", id);
                o.put("name", name);
                o.put("enabled", enabled);
                o.put("trg", triggerType);
                o.put("val", triggerValue);
                o.put("act", actionType);
                o.put("note", actionNote);
                o.put("cd", cooldownSec);
                o.put("ask", askBeforeRun);
                o.put("cnt", fireCount);
                o.put("last", lastFiredMs);
            } catch (Throwable ignored) { }
            return o;
        }

        public static Rule fromJson(JSONObject o) {
            if (o == null) return null;
            Rule r = new Rule(
                o.optString("id"), o.optString("name"), o.optBoolean("enabled", false),
                o.optString("trg", TRG_SOC_LT), o.optString("val", "20"),
                o.optString("act", ACT_AC_RECIRC_ON), o.optString("note", ""),
                o.optInt("cd", 180), o.optBoolean("ask", false));
            r.fireCount = o.optInt("cnt", 0);
            r.lastFiredMs = o.optLong("last", 0L);
            return r;
        }

        public String describeSummary() {
            return "当 " + triggerLabel(triggerType) + " " + triggerValue
                + " → " + actionLabel(actionType)
                + (askBeforeRun ? "（执行前询问）" : "");
        }
    }

    private static BydAutomationEngine instance;
    private final List<Rule> rules = new ArrayList<Rule>();
    private final List<String> logs = new ArrayList<String>();
    private final Map<String, Boolean> prevStates = new HashMap<String, Boolean>();
    private final Handler ui = new Handler(Looper.getMainLooper());
    private boolean loaded = false;

    private BydAutomationEngine() { }

    public static synchronized BydAutomationEngine getInstance(Context ctx) {
        if (instance == null) instance = new BydAutomationEngine();
        if (ctx != null && !instance.loaded) instance.load(ctx);
        return instance;
    }

    public static boolean isVolumeKnobPauseEnabled(Context c) {
        if (c == null) return false;
        return c.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE).getBoolean(PREF_VOL_KNOB_PAUSE, false);
    }

    public static void setVolumeKnobPauseEnabled(Context c, boolean enabled) {
        if (c == null) return;
        c.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE).edit().putBoolean(PREF_VOL_KNOB_PAUSE, enabled).apply();
    }

    public static String triggerLabel(String t) {
        if (TRG_SOC_LT.equals(t)) return "电量 SOC < (%)";
        if (TRG_SPEED_GT.equals(t)) return "车速 > (km/h)";
        if (TRG_OUT_TEMP_LT.equals(t)) return "车外温度 < (°C)";
        if (TRG_OUT_TEMP_GT.equals(t)) return "车外温度 > (°C)";
        if (TRG_PM25_GT.equals(t)) return "车内 PM2.5 >";
        if (TRG_GEAR_EQ.equals(t)) return "挡位等于";
        if (TRG_VOLT12_LT.equals(t)) return "12V 电瓶 < (V)";
        return t != null ? t : "";
    }

    public static String actionLabel(String a) {
        if (ACT_AC_RECIRC_ON.equals(a)) return "空调切内循环";
        if (ACT_AC_ON_22.equals(a)) return "开空调 22°C";
        if (ACT_SUNSHADE_CLOSE.equals(a)) return "关闭遮阳帘";
        if (ACT_SUNROOF_OPEN_VENT.equals(a)) return "天窗微开透气";
        if (ACT_WINDOWS_VENT.equals(a)) return "四窗微降透气";
        if (ACT_DOOR_UNLOCK.equals(a)) return "解锁全车门锁";
        if (ACT_SEAT_VENT_HIGH.equals(a)) return "主驾座椅通风高档";
        if (ACT_SEAT_HEAT_STEERING.equals(a)) return "主驾加热+方向盘加热";
        if (ACT_PURIFIER_ON.equals(a)) return "开启绿净空气净化";
        if (ACT_SENTRY_DISARM.equals(a)) return "自动撤防驻车哨兵";
        if (ACT_TOAST_NOTE.equals(a)) return "弹窗提示";
        return a != null ? a : "";
    }

    /** Speed safety gate: returns rejection reason, or null if allowed. */
    public static String checkSafetyGate(String actionType, Float speedKmh) {
        boolean needsSpeedCheck = ACT_WINDOWS_VENT.equals(actionType)
            || ACT_SUNROOF_OPEN_VENT.equals(actionType)
            || ACT_DOOR_UNLOCK.equals(actionType);
        if (!needsSpeedCheck) return null;
        if (speedKmh == null || Float.isNaN(speedKmh.floatValue())) {
            return "安全拦截：当前车速未知，拒绝执行 " + actionLabel(actionType);
        }
        float spd = speedKmh.floatValue();
        if (ACT_DOOR_UNLOCK.equals(actionType) && spd > 30f) {
            return String.format(Locale.US, "安全拦截：车速 %.0f km/h > 30 km/h，禁止自动解锁车门", spd);
        }
        if (ACT_SUNROOF_OPEN_VENT.equals(actionType) && spd > 80f) {
            return String.format(Locale.US, "安全拦截：车速 %.0f km/h > 80 km/h，禁止打开天窗", spd);
        }
        if (ACT_WINDOWS_VENT.equals(actionType) && spd > 120f) {
            return String.format(Locale.US, "安全拦截：车速 %.0f km/h > 120 km/h，禁止降下车窗", spd);
        }
        return null;
    }

    /** Pure condition evaluator exposed for JVM unit tests. */
    public static boolean evaluateCondition(Rule r, BydHal.Snapshot s) {
        if (r == null || s == null) return false;
        double thresh = 0.0;
        try { thresh = Double.parseDouble(r.triggerValue.trim()); } catch (Throwable ignored) { }
        if (TRG_SOC_LT.equals(r.triggerType)) {
            return s.socPct != null && s.socPct.intValue() < thresh;
        }
        if (TRG_SPEED_GT.equals(r.triggerType)) {
            return s.speedKmh != null && s.speedKmh.floatValue() > thresh;
        }
        if (TRG_OUT_TEMP_LT.equals(r.triggerType)) {
            return s.outsideTempC != null && s.outsideTempC.intValue() < thresh;
        }
        if (TRG_OUT_TEMP_GT.equals(r.triggerType)) {
            return s.outsideTempC != null && s.outsideTempC.intValue() > thresh;
        }
        if (TRG_PM25_GT.equals(r.triggerType)) {
            return s.pm25In != null && s.pm25In.intValue() > thresh;
        }
        if (TRG_GEAR_EQ.equals(r.triggerType)) {
            return s.gear != null && s.gear.equalsIgnoreCase(r.triggerValue.trim());
        }
        if (TRG_VOLT12_LT.equals(r.triggerType)) {
            return s.voltage12V != null && s.voltage12V.floatValue() < thresh;
        }
        return false;
    }

    public static List<Rule> defaultTemplates() {
        List<Rule> list = new ArrayList<Rule>();
        list.add(new Rule("tpl_soc20", "低电保气 · SOC < 20% 切内循环", false, TRG_SOC_LT, "20", ACT_AC_RECIRC_ON, "", 600, false));
        list.add(new Rule("tpl_pm75", "雾霾净化 · PM2.5 > 75 开绿净", false, TRG_PM25_GT, "75", ACT_PURIFIER_ON, "", 600, false));
        list.add(new Rule("tpl_hot30", "夏日降温 · 车外 > 30°C 主驾通风", false, TRG_OUT_TEMP_GT, "30", ACT_SEAT_VENT_HIGH, "", 1800, false));
        list.add(new Rule("tpl_cold5", "冬日暖驾 · 车外 < 5°C 方向盘加热", false, TRG_OUT_TEMP_LT, "5", ACT_SEAT_HEAT_STEERING, "", 1800, false));
        list.add(new Rule("tpl_spd20", "起步遮阳 · 车速 > 20km/h 关遮阳帘", false, TRG_SPEED_GT, "20", ACT_SUNSHADE_CLOSE, "", 900, false));
        list.add(new Rule("tpl_12v", "电瓶护电 · 12V < 12.1V 自动撤防哨兵", false, TRG_VOLT12_LT, "12.1", ACT_SENTRY_DISARM, "", 600, false));
        return list;
    }

    public synchronized void load(Context ctx) {
        loaded = true;
        rules.clear();
        logs.clear();
        SharedPreferences sp = ctx.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE);
        try {
            String raw = sp.getString(PREF_RULES_JSON, "");
            if (raw != null && raw.length() > 0) {
                JSONArray arr = new JSONArray(raw);
                for (int i = 0; i < arr.length() && rules.size() < MAX_RULES; i++) {
                    Rule r = Rule.fromJson(arr.optJSONObject(i));
                    if (r != null) rules.add(r);
                }
            }
        } catch (Throwable ignored) { }
        if (rules.isEmpty()) {
            rules.addAll(defaultTemplates());
            save(ctx);
        }
        try {
            String lraw = sp.getString(PREF_LOGS_JSON, "");
            if (lraw != null && lraw.length() > 0) {
                JSONArray arr = new JSONArray(lraw);
                for (int i = 0; i < arr.length() && logs.size() < MAX_LOGS; i++) {
                    logs.add(arr.optString(i));
                }
            }
        } catch (Throwable ignored) { }
    }

    public synchronized void save(Context ctx) {
        if (ctx == null) return;
        JSONArray rArr = new JSONArray();
        for (int i = 0; i < rules.size(); i++) rArr.put(rules.get(i).toJson());
        JSONArray lArr = new JSONArray();
        for (int i = 0; i < logs.size(); i++) lArr.put(logs.get(i));
        ctx.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE).edit()
            .putString(PREF_RULES_JSON, rArr.toString())
            .putString(PREF_LOGS_JSON, lArr.toString())
            .apply();
    }

    public synchronized List<Rule> getRules() {
        return new ArrayList<Rule>(rules);
    }

    public synchronized List<String> getLogs() {
        return new ArrayList<String>(logs);
    }

    public synchronized boolean addRule(Context ctx, Rule r) {
        if (r == null || rules.size() >= MAX_RULES) return false;
        rules.add(0, r);
        save(ctx);
        return true;
    }

    public synchronized void toggleRule(Context ctx, String id, boolean enabled) {
        for (int i = 0; i < rules.size(); i++) {
            if (rules.get(i).id.equals(id)) {
                rules.get(i).enabled = enabled;
                save(ctx);
                return;
            }
        }
    }

    public synchronized void deleteRule(Context ctx, String id) {
        for (int i = rules.size() - 1; i >= 0; i--) {
            if (rules.get(i).id.equals(id)) {
                rules.remove(i);
                prevStates.remove(id);
                save(ctx);
                return;
            }
        }
    }

    public void onSnapshot(final Context ctx, final BydHal.Snapshot s) {
        if (ctx == null || s == null) return;
        long now = s.timestampMs > 0L ? s.timestampMs : System.currentTimeMillis();
        List<Rule> toFire = new ArrayList<Rule>();
        synchronized (this) {
            if (!loaded) load(ctx);
            for (int i = 0; i < rules.size(); i++) {
                Rule r = rules.get(i);
                if (!r.enabled) {
                    prevStates.put(r.id, Boolean.FALSE);
                    continue;
                }
                boolean nowTrue = evaluateCondition(r, s);
                boolean prevTrue = Boolean.TRUE.equals(prevStates.get(r.id));
                prevStates.put(r.id, Boolean.valueOf(nowTrue));
                if (!prevTrue && nowTrue && (now - r.lastFiredMs) >= (r.cooldownSec * 1000L)) {
                    r.lastFiredMs = now;
                    r.fireCount++;
                    toFire.add(r);
                }
            }
            if (!toFire.isEmpty()) save(ctx);
        }
        for (int i = 0; i < toFire.size(); i++) {
            final Rule r = toFire.get(i);
            if (r.askBeforeRun) promptConfirmAndExecute(ctx, r, s.speedKmh, false);
            else executeAction(ctx, r, s.speedKmh, false);
        }
    }

    /** Manual dry-run test for a single rule from the UI. */
    public String dryRun(Context ctx, Rule r) {
        BydHal.Snapshot s = BydHal.readSnapshot(ctx);
        return executeAction(ctx, r, s != null ? s.speedKmh : null, true);
    }

    private void promptConfirmAndExecute(final Context ctx, final Rule r, final Float spd, final boolean dry) {
        ui.post(new Runnable() {
            public void run() {
                try {
                    final boolean[] handled = {false};
                    final HanModalSheet sheet = HanModalSheet.showConfirm(
                        ctx, HanDesignTokens.isLight(),
                        "自动化确认：" + r.name,
                        "即将执行：" + actionLabel(r.actionType) + "\n（15 秒未确认将自动取消）",
                        "执行", "取消",
                        new Runnable() {
                            public void run() {
                                if (handled[0]) return;
                                handled[0] = true;
                                executeAction(ctx, r, spd, dry);
                            }
                        },
                        new Runnable() {
                            public void run() {
                                if (handled[0]) return;
                                handled[0] = true;
                                appendLog(ctx, r.name + " → 用户已取消");
                            }
                        });
                    if (!sheet.isShowing()) {
                        handled[0] = true;
                        appendLog(ctx, r.name + " → 需前台弹窗确认，已跳过");
                        return;
                    }
                    ui.postDelayed(new Runnable() {
                        public void run() {
                            if (!handled[0] && sheet.isShowing()) {
                                handled[0] = true;
                                sheet.dismiss();
                                appendLog(ctx, r.name + " → 15s 超时已取消");
                            }
                        }
                    }, 15000L);
                } catch (Throwable ignored) {
                    appendLog(ctx, r.name + " → 需前台弹窗确认，已跳过");
                }
            }
        });
    }

    private String executeAction(Context ctx, Rule r, Float speedKmh, boolean dryRun) {
        String gateErr = checkSafetyGate(r.actionType, speedKmh);
        if (gateErr != null) {
            appendLog(ctx, (dryRun ? "[试运行] " : "") + r.name + " → " + gateErr);
            return gateErr;
        }
        BydHal.OpResult res;
        if (ACT_AC_RECIRC_ON.equals(r.actionType)) res = BydHal.setAcCycle(ctx, true);
        else if (ACT_AC_ON_22.equals(r.actionType)) {
            BydHal.setAcPower(ctx, true);
            res = BydHal.setAcTemp(ctx, 1, 22);
        } else if (ACT_SUNSHADE_CLOSE.equals(r.actionType)) res = BydHal.setSunshade(ctx, 0);
        else if (ACT_SUNROOF_OPEN_VENT.equals(r.actionType)) res = BydHal.setSunroof(ctx, 15);
        else if (ACT_WINDOWS_VENT.equals(r.actionType)) res = BydHal.setWindows(ctx, BydHal.WIN_VENT);
        else if (ACT_DOOR_UNLOCK.equals(r.actionType)) res = BydHal.setDoorLock(ctx, false);
        else if (ACT_SEAT_VENT_HIGH.equals(r.actionType)) res = BydHal.setSeatComfort(ctx, 1, false, BydHal.SEAT_HIGH);
        else if (ACT_SEAT_HEAT_STEERING.equals(r.actionType)) {
            BydHal.setSteeringHeat(ctx, true);
            res = BydHal.setSeatComfort(ctx, 1, true, BydHal.SEAT_LOW);
        } else if (ACT_PURIFIER_ON.equals(r.actionType)) res = BydHal.setAirPurifier(ctx, true);
        else if (ACT_SENTRY_DISARM.equals(r.actionType)) {
            BydSentryTelemetry.getInstance(ctx).setArmed(ctx, false);
            res = BydHal.OpResult.ok("已撤防驻车哨兵");
        } else {
            res = BydHal.OpResult.ok(r.actionNote.length() > 0 ? r.actionNote : r.name);
        }
        String msg = (dryRun ? "[试运行] " : "") + r.name + " → " + (res != null ? res.message : "完成");
        appendLog(ctx, msg);
        return msg;
    }

    private synchronized void appendLog(Context ctx, String line) {
        String ts = new SimpleDateFormat("MM-dd HH:mm:ss", Locale.US).format(new Date());
        logs.add(0, ts + "  " + line);
        while (logs.size() > MAX_LOGS) logs.remove(logs.size() - 1);
        save(ctx);
    }
}
