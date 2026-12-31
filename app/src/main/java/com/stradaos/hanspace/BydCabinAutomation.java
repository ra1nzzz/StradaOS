package com.stradaos.hanspace;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.List;

/**
 * 比亚迪汉 DM-i 座舱自动化策略（安全车速门槛、启动温控座椅与 PM2.5 自动净化、冷却去重）。
 * 兼容 Java 8 与 minSdk 16。
 */
public final class BydCabinAutomation {

    public static final String PREF_FILE = HanPrefs.PREF_FILE;
    public static final String PREF_AUTO_SEAT_THERMAL = "byd_auto_seat_thermal";
    public static final String PREF_AUTO_PURIFIER_PM25 = "byd_auto_purifier_pm25";
    public static final String PREF_SW_VOICE_ASSIST = "byd_sw_voice";
    public static final String PREF_LAST_STARTUP_RULE_MS = "byd_cabin_auto_last_ms";

    public static final long STARTUP_COOLDOWN_MS = 30L * 60000L; // 30 分钟
    public static final double HOT_TEMP_THRESHOLD_C = 30.0;
    public static final double COLD_TEMP_THRESHOLD_C = 10.0;
    public static final int PM25_PURIFY_THRESHOLD = 75;

    private BydCabinAutomation() { }

    /**
     * 复杂配置安全判断：仅在 P 挡或车速 <= 5 km/h 时允许操作。
     */
    public static boolean isSafeForComplexConfig(BydHal.Snapshot s) {
        if (s == null) return false;
        if (s.gear != null && "P".equalsIgnoreCase(s.gear.trim())) return true;
        return s.speedKmh != null && !Float.isNaN(s.speedKmh.floatValue()) && s.speedKmh.floatValue() <= 5.0f;
    }

    /**
     * 评估启动时的座舱自动化规则（纯函数，方便 JUnit 单测）。
     * 当 12V / 动力电池健康度非 NORMAL 时直接返回空列表以保护蓄电池。
     */
    public static List<String> evaluateStartupRules(BydHal.Snapshot s, double outdoorTempC,
                                                    boolean autoSeat, boolean autoPurifier) {
        List<String> actions = new ArrayList<String>();
        if (s == null) return actions;
        if (BydSentryTelemetry.evaluate12VGuardian(s.voltage12V, s.socPct)
            != BydSentryTelemetry.BatteryHealth.NORMAL) {
            return actions;
        }
        double effectiveTemp = outdoorTempC;
        if (Double.isNaN(effectiveTemp) || Double.isInfinite(effectiveTemp)) {
            effectiveTemp = s.acTempLeftC != null ? s.acTempLeftC.doubleValue() : 20.0;
        }
        if (autoSeat) {
            if (effectiveTemp >= HOT_TEMP_THRESHOLD_C) {
                actions.add("DRIVER_VENT_HIGH");
            } else if (effectiveTemp <= COLD_TEMP_THRESHOLD_C) {
                actions.add("DRIVER_HEAT_HIGH");
                actions.add("STEERING_HEAT_ON");
            }
        }
        if (autoPurifier && s.pm25In != null && s.pm25In.intValue() >= PM25_PURIFY_THRESHOLD) {
            actions.add("PURIFIER_ON");
        }
        return actions;
    }

    /**
     * 若超过 30 分钟冷却周期且用户已启用相应开关，则执行启动自动化规则。
     */
    public static List<String> applyStartupRulesIfDue(Context ctx, BydHal.Snapshot s, double outdoorTempC) {
        List<String> applied = new ArrayList<String>();
        if (ctx == null || s == null) return applied;
        SharedPreferences p = ctx.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE);
        boolean autoSeat = p.getBoolean(PREF_AUTO_SEAT_THERMAL, false);
        boolean autoPurifier = p.getBoolean(PREF_AUTO_PURIFIER_PM25, false);
        if (!autoSeat && !autoPurifier) return applied;

        long now = s.timestampMs > 0L ? s.timestampMs : System.currentTimeMillis();
        long last = p.getLong(PREF_LAST_STARTUP_RULE_MS, 0L);
        if (last > 0L && now >= last && (now - last) < STARTUP_COOLDOWN_MS) {
            return applied;
        }

        List<String> rules = evaluateStartupRules(s, outdoorTempC, autoSeat, autoPurifier);
        if (rules.isEmpty()) return applied;

        for (int i = 0; i < rules.size(); i++) {
            String r = rules.get(i);
            if ("DRIVER_VENT_HIGH".equals(r)) {
                BydHal.setSeatComfort(ctx, 1, false, BydHal.SEAT_HIGH);
                applied.add(r);
            } else if ("DRIVER_HEAT_HIGH".equals(r)) {
                BydHal.setSeatComfort(ctx, 1, true, BydHal.SEAT_HIGH);
                applied.add(r);
            } else if ("STEERING_HEAT_ON".equals(r)) {
                BydHal.setSteeringHeat(ctx, true);
                applied.add(r);
            } else if ("PURIFIER_ON".equals(r)) {
                BydHal.setAirPurifier(ctx, true);
                applied.add(r);
            }
        }
        if (!applied.isEmpty()) {
            p.edit().putLong(PREF_LAST_STARTUP_RULE_MS, now).apply();
        }
        return applied;
    }
}
