package com.stradaos.hanspace;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * 2022 比亚迪汉 DM-i 中国版车型档案、胎压阈值、DM-i 双里程保养模板及能耗建议引擎。
 * 兼容 Java 8 与 minSdk 16 / targetSdk 36。
 */
public final class BydHanDmiProfile {

    public static final String PREF_FILE = HanPrefs.PREF_FILE;
    public static final String PREF_TRIM = "byd_trim";
    public static final String PREF_MAINT = "maint";
    public static final String PREF_ODO_BASE = "odo_base_km";
    public static final String PREF_ODO_GPS_M = "odo_gps_m";

    public static final String TRIM_121 = "121";
    public static final String TRIM_242 = "242";

    public static final String MODEL_NAME = "2022 比亚迪汉 DM-i";
    public static final String PLATFORM_INFO = "DiLink 4.0 · Snapdragon 690 (SM6350) · Android 10 (API 29)";
    public static final String SCREEN_SPEC = "15.6\" 1920×1080 旋转Pad";
    public static final int LENGTH_MM = 4975;
    public static final int WIDTH_MM = 1910;
    public static final int HEIGHT_MM = 1495;
    public static final int WHEELBASE_MM = 2920;
    public static final String TYRE_SPEC = "245/45 R19";
    public static final int SPEAKERS_DYNAUDIO = 12;

    /** 空调与舒适范围 */
    public static final int AC_MIN_TEMP_C = 17;
    public static final int AC_MAX_TEMP_C = 32;
    public static final int AC_MIN_WIND = 1;
    public static final int AC_MAX_WIND = 7;

    /** 座椅通风/加热 UI 档位常量（L0 SSOT，供 BydAutoServiceClient 与 BydHal 共享） */
    public static final int SEAT_OFF = 0;
    public static final int SEAT_LOW = 1;
    public static final int SEAT_HIGH = 2;

    /** Shizuku 特权服务包名与 DiLink 4.0 常见 BYD 权限清单（L0 SSOT） */
    public static final String SHIZUKU_PKG = "moe.shizuku.privileged.api";
    public static final String[] BYD_PERMISSIONS = {
        "android.permission.BYDAUTO_AC_COMMON",
        "android.permission.BYDAUTO_BODYWORK_COMMON",
        "android.permission.BYDAUTO_DOOR_LOCK_COMMON",
        "android.permission.BYDAUTO_SETTING_COMMON",
        "android.permission.BYDAUTO_TYRE_COMMON",
        "android.permission.BYDAUTO_PM2P5_COMMON",
        "android.permission.BYDAUTO_LIGHT_COMMON",
        "android.permission.BYDAUTO_ENGINE_COMMON",
        "android.permission.BYDAUTO_STATISTIC_COMMON",
        "android.permission.BYDAUTO_SPEED_COMMON",
        "android.permission.BYDAUTO_GEARBOX_COMMON",
        "android.permission.BYDAUTO_CHARGING_COMMON"
    };

    /** 冷态目标胎压及告警阈值 (kPa) */
    public static final int TYRE_TARGET_KPA = 250;
    public static final int TYRE_LOW_WARN_KPA = 210;
    public static final int TYRE_HIGH_WARN_KPA = 290;
    public static final int TYRE_LOW_CRIT_KPA = 190;
    public static final int TYRE_HIGH_CRIT_KPA = 310;

    /** DM-i 保养模板标识（用于安全合并去重） */
    public static final String TASK_FIRST_SERVICE = "byd_dmi_first";
    public static final String TASK_ENGINE_OIL = "byd_dmi_oil";
    public static final String TASK_FILTERS = "byd_dmi_filters";
    public static final String TASK_FLUIDS = "byd_dmi_fluids";
    public static final String TASK_LFP_CAL = "byd_lfp_cal";

    private static final double MIN_EV_SOC_RESERVE_CITY = 20.0;
    private static final double MIN_EV_SOC_RESERVE_HIGHWAY = 30.0;

    /** 车型配置参数 */
    public static final class TrimSpec {
        public final String id;
        public final String displayName;
        public final String variantNote;
        public final double batteryKwh;
        public final int nedcEvKm;
        public final int wltcEvKm;
        public final String ehsCode;
        public final int motorKw;
        public final int motorNm;
        public final String engineCode;
        public final int engineKw;
        public final int engineNm;
        public final double fuelConsL100;
        public final int fuelTankL;
        public final int dcFastKw;
        public final double vtolKw;
        public final String chargeSummary;

        TrimSpec(String id, String displayName, String variantNote,
                 double batteryKwh, int nedcEvKm, int wltcEvKm,
                 String ehsCode, int motorKw, int motorNm,
                 String engineCode, int engineKw, int engineNm,
                 double fuelConsL100, int fuelTankL,
                 int dcFastKw, double vtolKw, String chargeSummary) {
            this.id = id;
            this.displayName = displayName;
            this.variantNote = variantNote;
            this.batteryKwh = batteryKwh;
            this.nedcEvKm = nedcEvKm;
            this.wltcEvKm = wltcEvKm;
            this.ehsCode = ehsCode;
            this.motorKw = motorKw;
            this.motorNm = motorNm;
            this.engineCode = engineCode;
            this.engineKw = engineKw;
            this.engineNm = engineNm;
            this.fuelConsL100 = fuelConsL100;
            this.fuelTankL = fuelTankL;
            this.dcFastKw = dcFastKw;
            this.vtolKw = vtolKw;
            this.chargeSummary = chargeSummary;
        }
    }

    /** 智能能耗与保电策略建议 */
    public static final class EnergyAdvice {
        public final double estimatedEvKm;
        public final double usableEvKm;
        public final double tempFactor;
        public final double speedFactor;
        public final String recommendedMode;
        public final int recommendedSocTarget;
        public final String chargingAdvice;
        public final String reason;
        public final boolean needsFullCalibrationTip;

        public EnergyAdvice(double estimatedEvKm, double usableEvKm,
                            double tempFactor, double speedFactor,
                            String recommendedMode, int recommendedSocTarget,
                            String chargingAdvice, String reason,
                            boolean needsFullCalibrationTip) {
            this.estimatedEvKm = estimatedEvKm;
            this.usableEvKm = usableEvKm;
            this.tempFactor = tempFactor;
            this.speedFactor = speedFactor;
            this.recommendedMode = recommendedMode;
            this.recommendedSocTarget = recommendedSocTarget;
            this.chargingAdvice = chargingAdvice;
            this.reason = reason;
            this.needsFullCalibrationTip = needsFullCalibrationTip;
        }
    }

    public static final TrimSpec SPEC_121 = new TrimSpec(
        TRIM_121,
        "121KM",
        "尊贵型 / 尊荣型 / 尊享型 / 领航型",
        18.3, 121, 101,
        "EHS145", 145, 316,
        "BYD476ZQC 1.5Ti", 102, 231,
        4.2, 50,
        0, 0.0,
        "交流慢充为主（无 80kW 直流快充）"
    );

    public static final TrimSpec SPEC_242 = new TrimSpec(
        TRIM_242,
        "242KM",
        "旗舰型",
        37.5, 242, 202,
        "EHS160", 160, 325,
        "BYD476ZQC 1.5Ti", 102, 231,
        4.5, 50,
        80, 6.0,
        "80kW 直流快充 · 6kW VTOL 移动电站"
    );

    private BydHanDmiProfile() { }

    public static String normalizeTrim(String trim) {
        return TRIM_242.equals(trim) ? TRIM_242 : TRIM_121;
    }

    public static TrimSpec getSpec(String trim) {
        return TRIM_242.equals(trim) ? SPEC_242 : SPEC_121;
    }

    public static String getSavedTrim(Context ctx) {
        if (ctx == null) return TRIM_121;
        try {
            SharedPreferences p = ctx.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE);
            return normalizeTrim(p.getString(PREF_TRIM, TRIM_121));
        } catch (Throwable ignored) {
            return TRIM_121;
        }
    }

    public static void setSavedTrim(Context ctx, String trim) {
        if (ctx == null) return;
        try {
            SharedPreferences p = ctx.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE);
            p.edit().putString(PREF_TRIM, normalizeTrim(trim)).apply();
        } catch (Throwable ignored) { }
    }

    /**
     * 胎压告警等级检查（单位：kPa）。
     *
     * @return 0=正常, 1=偏低/偏高预警 (<210 或 >290), 2=严重异常 (<190 或 >310)
     */
    public static int tyreAlertLevel(int kpa) {
        if (kpa < TYRE_LOW_CRIT_KPA || kpa > TYRE_HIGH_CRIT_KPA) return 2;
        if (kpa < TYRE_LOW_WARN_KPA || kpa > TYRE_HIGH_WARN_KPA) return 1;
        return 0;
    }

    public static String tyreAlertLabel(int kpa) {
        int lv = tyreAlertLevel(kpa);
        if (lv == 2) return kpa < TYRE_LOW_CRIT_KPA ? "严重欠压" : "严重过压";
        if (lv == 1) return kpa < TYRE_LOW_WARN_KPA ? "胎压偏低" : "胎压偏高";
        return "正常";
    }

    public static String formatBar(int kpa) {
        return String.format(Locale.US, "%.1f", kpa / 100.0);
    }

    /**
     * 生成与 Main.java 完全兼容的 DM-i 双里程保养模板 JSON 数组。
     * 字段约定：t(模板ID), n(名称), km(间隔km, 0=按时间), mo(间隔月, 0=按里程), lkm(上次km), ld(上次时间戳ms), ic(Main.MAINT_ICONS)。
     */
    public static JSONArray buildMaintenanceTemplates(Context ctx, double curOdoKm, long nowMs) {
        double odo = curOdoKm > 0.0 ? curOdoKm : 0.0;
        long ts = nowMs > 0L ? nowMs : System.currentTimeMillis();
        JSONArray arr = new JSONArray();
        // 首保按 HEV 里程 3,500 km / 6 个月；若当前总里程尚未满 3,500 km，基线设为 0
        double firstBase = odo < 3500.0 ? 0.0 : odo;
        arr.put(makeTask(TASK_FIRST_SERVICE, "DM-i 首保（HEV 3,500km）", 3500, 6, firstBase, ts, "car_repair"));
        arr.put(makeTask(TASK_ENGINE_OIL, "DM-i 机油机滤（HEV里程）", 5000, 12, odo, ts, "oil_barrel"));
        arr.put(makeTask(TASK_FILTERS, "空调/空气滤芯（总里程）", 20000, 12, odo, ts, "air"));
        arr.put(makeTask(TASK_FLUIDS, "刹车油/EHS 变速箱油（总里程）", 40000, 24, odo, ts, "opacity"));
        arr.put(makeTask(TASK_LFP_CAL, "磷酸铁锂满电校准（慢充至100%）", 0, 1, 0, ts, "battery_charging_full"));
        return arr;
    }

    private static JSONObject makeTask(String key, String name, double km, double mo,
                                       double lastKm, long lastMs, String icon) {
        JSONObject o = new JSONObject();
        try {
            o.put("t", key);
            o.put("n", name);
            o.put("km", km);
            o.put("mo", mo);
            if (km > 0) o.put("lkm", lastKm);
            o.put("ld", lastMs);
            o.put("ic", icon);
        } catch (Throwable ignored) { }
        return o;
    }

    /**
     * 安全合并 DM-i 双里程保养模板到 StradaOS 主配置（launcher/maint），自动跳过已存在的模板。
     *
     * @return 本次新增的保养任务数量
     */
    public static int installMaintenanceTemplates(Context ctx) {
        if (ctx == null) return 0;
        SharedPreferences p = ctx.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE);
        double curOdo = p.contains(PREF_ODO_BASE)
            ? p.getFloat(PREF_ODO_BASE, 0f) + p.getFloat(PREF_ODO_GPS_M, 0f) / 1000.0
            : 0.0;
        JSONArray existing;
        try {
            existing = new JSONArray(p.getString(PREF_MAINT, "[]"));
        } catch (Throwable ignored) {
            existing = new JSONArray();
        }
        Set<String> seenKeys = new HashSet<String>();
        Set<String> seenNames = new HashSet<String>();
        for (int i = 0; i < existing.length(); i++) {
            JSONObject obj = existing.optJSONObject(i);
            if (obj == null) continue;
            String t = obj.optString("t", "");
            String n = obj.optString("n", "");
            if (t.length() > 0) seenKeys.add(t);
            if (n.length() > 0) seenNames.add(n);
        }
        JSONArray templates = buildMaintenanceTemplates(ctx, curOdo, System.currentTimeMillis());
        int added = 0;
        for (int i = 0; i < templates.length(); i++) {
            JSONObject tp = templates.optJSONObject(i);
            if (tp == null) continue;
            String t = tp.optString("t", "");
            String n = tp.optString("n", "");
            if ((t.length() > 0 && seenKeys.contains(t)) || (n.length() > 0 && seenNames.contains(n))) {
                continue;
            }
            existing.put(tp);
            if (t.length() > 0) seenKeys.add(t);
            if (n.length() > 0) seenNames.add(n);
            added++;
        }
        if (added > 0) {
            p.edit().putString(PREF_MAINT, existing.toString()).apply();
        }
        return added;
    }

    /**
     * 基于车型 WLTC 续航、当前电量、环境温度（含低温 LFP 衰减系数）、计划里程与高速工况计算能耗建议。
     */
    public static EnergyAdvice adviseEnergy(String trim, int socPct, int targetSocPct,
                                            String mode, double outdoorTempC,
                                            double plannedKm, boolean highway) {
        TrimSpec spec = getSpec(trim);
        int soc = Math.max(0, Math.min(100, socPct));
        int curTarget = Math.max(20, Math.min(80, targetSocPct));
        double safePlanned = Math.max(0.0, plannedKm);

        double tempFactor;
        String tempNote;
        if (outdoorTempC < -5.0) {
            tempFactor = 0.70;
            tempNote = "严寒(<−5°C)刀片电池活性下降且PTC制热耗电";
        } else if (outdoorTempC < 5.0) {
            tempFactor = 0.82;
            tempNote = "低温(<5°C)LFP 电池续航约折减 18%";
        } else if (outdoorTempC > 35.0) {
            tempFactor = 0.90;
            tempNote = "高温(>35°C)空调高负荷运行约折减 10%";
        } else {
            tempFactor = 1.00;
            tempNote = "常温区间电池效率良好";
        }

        double speedFactor = highway ? 0.85 : 1.00;
        double estEvKm = spec.wltcEvKm * (soc / 100.0) * tempFactor * speedFactor;
        double reservePct = highway ? MIN_EV_SOC_RESERVE_HIGHWAY : MIN_EV_SOC_RESERVE_CITY;
        double usableEvKm = spec.wltcEvKm * Math.max(0.0, soc - reservePct) / 100.0 * tempFactor * speedFactor;

        String recMode;
        int recSocTarget;
        StringBuilder reason = new StringBuilder();
        reason.append(spec.displayName).append(" 当前 ").append(soc).append("% SOC，");
        reason.append(String.format(Locale.US, "预估纯电续航 %.0f km（%s%s）。",
            estEvKm, tempNote, highway ? "，高速能耗系数 0.85" : ""));

        if (highway) {
            recMode = "HEV";
            if (outdoorTempC < 0.0) {
                recSocTarget = 70;
            } else if (safePlanned > usableEvKm * 0.85 || safePlanned <= 0.0 || safePlanned > 30.0) {
                recSocTarget = 50;
            } else {
                recSocTarget = 50;
            }
            reason.append("高速场景建议切换 HEV 混动保电，将目标 SOC 设为 ").append(recSocTarget)
                .append("% 以兼顾超车动力与亏电油耗（约 ").append(spec.fuelConsL100).append(" L/100km）。");
        } else if (soc <= 25) {
            recMode = "HEV";
            recSocTarget = outdoorTempC < 5.0 ? 50 : 25;
            reason.append("电量已接近保电下限，建议切至 HEV 防止深放电并尽快补能。");
        } else if (safePlanned > 0.0 && safePlanned > usableEvKm) {
            recMode = "HEV";
            recSocTarget = outdoorTempC < 5.0 ? 70 : 50;
            reason.append(String.format(Locale.US,
                "计划里程 %.0f km 超出安全纯电可用 %.0f km，建议 HEV 保电至 %d%%。",
                safePlanned, usableEvKm, recSocTarget));
        } else {
            recMode = "EV";
            recSocTarget = outdoorTempC < 5.0 ? 35 : 25;
            reason.append("市区电量充裕，建议 EV 纯电行驶以获得最低能耗成本。");
        }

        String curMode = mode == null ? "" : mode.trim().toUpperCase(Locale.US);
        if (curMode.length() > 0 && !curMode.equals(recMode)) {
            reason.append(" 当前模式为 ").append(curMode).append("，建议切换为 ").append(recMode).append("。");
        }
        if (Math.abs(curTarget - recSocTarget) >= 10) {
            reason.append(" 保电目标建议从 ").append(curTarget).append("% 调整为 ").append(recSocTarget).append("%。");
        }

        String chargingAdvice;
        if (soc <= 20) {
            chargingAdvice = spec.dcFastKw >= 80
                ? "建议立即补能：旗舰型支持 80kW 直流快充（30%→80% 更快），到家后每月至少一次慢充至 100% 校准 SOC。"
                : "建议立即交流慢充补能，日常避免长期停放在 20% 以下。";
        } else if (soc >= 95) {
            chargingAdvice = "电量已接近满电，适合进行磷酸铁锂 SOC 校准；停放前无需反复补充。";
        } else {
            chargingAdvice = spec.dcFastKw >= 80
                ? "建议日常优先家充慢充；长途可使用 80kW 快充，每月至少一次慢充至 100% 校准。"
                : "建议利用夜间交流慢充补能，每月至少一次慢充至 100% 校准磷酸铁锂 SOC。";
        }

        boolean needsCal = soc >= 90 || outdoorTempC < 5.0;
        return new EnergyAdvice(estEvKm, usableEvKm, tempFactor, speedFactor,
            recMode, recSocTarget, chargingAdvice, reason.toString(), needsCal);
    }
}
