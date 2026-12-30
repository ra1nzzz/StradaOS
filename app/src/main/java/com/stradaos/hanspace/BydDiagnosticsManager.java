package com.stradaos.hanspace;

import android.content.Context;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Clean-room P-gear manual-only read-only vehicle diagnostics manager for 2022 BYD Han DM-i.
 * Never runs automatically on boot or on a timer. Refuses scanning unless parked (P gear, speed <= 0.5 km/h).
 * Strict Java 8 / minSdk 16 compatible.
 */
public final class BydDiagnosticsManager {

    public static final class ModuleStatus {
        public final String name;
        public final int devId;
        public final boolean ok;
        public final String detail;
        public ModuleStatus(String name, int devId, boolean ok, String detail) {
            this.name = name;
            this.devId = devId;
            this.ok = ok;
            this.detail = detail != null ? detail : "";
        }
    }

    public static final class ScanReport {
        public final boolean ok;
        public final String blockedReason;
        public final String timestampText;
        public final String diagGuardState;
        public final int respondingCount;
        public final int totalCount;
        public final List<ModuleStatus> modules;
        public final List<String> alerts;
        public final String maintenanceSummary;

        public ScanReport(boolean ok, String blockedReason, String timestampText, String diagGuardState,
                          int respondingCount, int totalCount, List<ModuleStatus> modules,
                          List<String> alerts, String maintenanceSummary) {
            this.ok = ok;
            this.blockedReason = blockedReason != null ? blockedReason : "";
            this.timestampText = timestampText != null ? timestampText : "";
            this.diagGuardState = diagGuardState != null ? diagGuardState : "unknown";
            this.respondingCount = respondingCount;
            this.totalCount = totalCount;
            this.modules = modules != null ? modules : new ArrayList<ModuleStatus>();
            this.alerts = alerts != null ? alerts : new ArrayList<String>();
            this.maintenanceSummary = maintenanceSummary != null ? maintenanceSummary : "";
        }
    }

    private static final Object[][] MODULES = {
        {"空调与热管理 (AC)", Integer.valueOf(BydAutoServiceClient.DEV_AC), Integer.valueOf(5), Integer.valueOf(BydAutoServiceClient.FID_R_AC_STATUS)},
        {"车身与门窗 (Bodywork)", Integer.valueOf(BydAutoServiceClient.DEV_BODYWORK), Integer.valueOf(5), Integer.valueOf(BydAutoServiceClient.FID_R_DOOR_FL)},
        {"灯光与转向 (Light)", Integer.valueOf(BydAutoServiceClient.DEV_LIGHT), Integer.valueOf(5), Integer.valueOf(BydAutoServiceClient.FID_R_TURN_SIGNAL)},
        {"动力电池 (Power)", Integer.valueOf(BydAutoServiceClient.DEV_POWER), Integer.valueOf(7), Integer.valueOf(BydAutoServiceClient.FID_R_REMAIN_KWH)},
        {"仪表与 HUD (Instrument)", Integer.valueOf(BydAutoServiceClient.DEV_INSTRUMENT), Integer.valueOf(5), Integer.valueOf(692060184)},
        {"充电管理 (Charging)", Integer.valueOf(BydAutoServiceClient.DEV_CHARGING), Integer.valueOf(5), Integer.valueOf(BydAutoServiceClient.FID_R_BMS_STATE)},
        {"EHS 变速箱 (Gearbox)", Integer.valueOf(BydAutoServiceClient.DEV_GEARBOX), Integer.valueOf(5), Integer.valueOf(BydAutoServiceClient.FID_R_GEAR)},
        {"1.5Ti 发动机 (Engine)", Integer.valueOf(BydAutoServiceClient.DEV_ENGINE), Integer.valueOf(5), Integer.valueOf(BydAutoServiceClient.FID_R_ENGINE_RPM)},
        {"车速传感器 (Speed)", Integer.valueOf(BydAutoServiceClient.DEV_SPEED), Integer.valueOf(7), Integer.valueOf(BydAutoServiceClient.FID_R_SPEED)},
        {"整车统计/BMS (Statistic)", Integer.valueOf(BydAutoServiceClient.DEV_STATISTIC), Integer.valueOf(7), Integer.valueOf(BydAutoServiceClient.FID_R_SOC)},
        {"四轮胎压 (TPMS)", Integer.valueOf(BydAutoServiceClient.DEV_TYRE), Integer.valueOf(5), Integer.valueOf(BydAutoServiceClient.FID_R_TYRE_FL)}
    };

    private static volatile ScanReport lastReport;

    private BydDiagnosticsManager() { }

    public static ScanReport getLastReport() {
        return lastReport;
    }

    /** Pure safety gate check for JVM tests. */
    public static String checkScanSafety(BydHal.Snapshot s) {
        if (s == null) return "未读取到车辆状态，无法确认挡位与车速。";
        String gear = s.gear != null ? s.gear.trim().toUpperCase(Locale.US) : "";
        if (!"P".equals(gear)) {
            return "仅限 P 挡静止状态执行诊断扫描（当前挡位：" + (gear.length() > 0 ? gear : "未知") + "）。";
        }
        if (s.speedKmh != null && s.speedKmh.floatValue() > 0.5f) {
            return String.format(Locale.US, "车速不为零（%.1f km/h），已阻止诊断扫描。", s.speedKmh.floatValue());
        }
        return null;
    }

    /** Runs a manual read-only health scan across the 11 BYD vehicle modules. */
    public static ScanReport runManualScan(Context ctx) {
        BydHal.Snapshot s = BydHal.readSnapshot(ctx);
        String blocked = checkScanSafety(s);
        String ts = new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date());
        if (blocked != null) {
            return new ScanReport(false, blocked, ts, "blocked", 0, MODULES.length, null, null, "");
        }

        List<ModuleStatus> list = new ArrayList<ModuleStatus>();
        List<String> alerts = new ArrayList<String>();
        int okCount = 0;
        String guardState = s.demoMode ? "demo_idle" : "unknown";

        if (s.demoMode) {
            for (int i = 0; i < MODULES.length; i++) {
                String name = (String) MODULES[i][0];
                int dev = ((Integer) MODULES[i][1]).intValue();
                okCount++;
                list.add(new ModuleStatus(name, dev, true, "响应正常（演示）"));
            }
        } else if (BydShizukuBridge.isReady(ctx)) {
            String propLine = BydAutoServiceClient.readDiagProperties(ctx);
            if (propLine != null && propLine.startsWith("OK ")) {
                String[] tk = propLine.split("\\s+");
                String ota = tk.length >= 4 ? tk[3] : "-";
                if ("true".equalsIgnoreCase(ota)) {
                    guardState = "ota_diag_busy";
                    return new ScanReport(false, "检测到车机正在执行 OTA 诊断任务，已安全中止扫描。", ts, guardState, 0, MODULES.length, null, null, "");
                }
                guardState = "legacy_idle";
            }
            int[][] q = new int[MODULES.length][3];
            for (int i = 0; i < MODULES.length; i++) {
                q[i][0] = ((Integer) MODULES[i][2]).intValue();
                q[i][1] = ((Integer) MODULES[i][1]).intValue();
                q[i][2] = ((Integer) MODULES[i][3]).intValue();
            }
            BydAutoServiceClient.BatchData bd = BydAutoServiceClient.readBatchQueries(ctx, q);
            for (int i = 0; i < MODULES.length; i++) {
                String name = (String) MODULES[i][0];
                int dev = ((Integer) MODULES[i][1]).intValue();
                boolean respOk = bd != null && i < bd.statuses.length && bd.statuses[i] == 0;
                if (respOk) {
                    okCount++;
                    list.add(new ModuleStatus(name, dev, true, "autoservice 响应正常"));
                } else {
                    int code = bd != null && i < bd.statuses.length ? bd.statuses[i] : -999;
                    list.add(new ModuleStatus(name, dev, false, "未响应/受限 (" + code + ")"));
                }
            }
        } else {
            return new ScanReport(false, "请先连接并授权 Shizuku，再执行只读模块诊断扫描。", ts, "no_shizuku", 0, MODULES.length, null, null, "");
        }

        // Health alerts derived from Snapshot
        if (s.cellMaxMv != null && s.cellMinMv != null) {
            int diff = s.cellMaxMv.intValue() - s.cellMinMv.intValue();
            if (diff >= 50) alerts.add("电芯压差偏高：" + diff + " mV（建议交流慢充至 100% 校准）");
            else alerts.add("刀片电池电芯均衡正常（压差 " + diff + " mV）");
        }
        if (s.batTempMaxC != null && s.batTempMinC != null) {
            int tDiff = s.batTempMaxC.intValue() - s.batTempMinC.intValue();
            if (tDiff >= 10) alerts.add("电池包温差偏大：" + tDiff + "°C");
        }
        if (s.voltage12V != null) {
            if (s.voltage12V.floatValue() < 11.8f) alerts.add("12V 小电瓶严重偏低：" + String.format(Locale.US, "%.2fV", s.voltage12V.floatValue()));
            else if (s.voltage12V.floatValue() < 12.2f) alerts.add("12V 小电瓶偏低预警：" + String.format(Locale.US, "%.2fV", s.voltage12V.floatValue()));
        }
        Integer[] tyres = {s.tyreFlKpa, s.tyreFrKpa, s.tyreRlKpa, s.tyreRrKpa};
        String[] tNames = {"左前", "右前", "左后", "右后"};
        for (int i = 0; i < 4; i++) {
            if (tyres[i] != null && BydHanDmiProfile.tyreAlertLevel(tyres[i].intValue()) > 0) {
                alerts.add(tNames[i] + "胎压提醒：" + tyres[i] + " kPa（" + BydHanDmiProfile.tyreAlertLabel(tyres[i].intValue()) + "）");
            }
        }
        String maint = buildMaintenanceSummary(s);
        ScanReport report = new ScanReport(true, "", ts, guardState, okCount, MODULES.length, list, alerts, maint);
        lastReport = report;
        return report;
    }

    private static String buildMaintenanceSummary(BydHal.Snapshot s) {
        int totalKm = s.totalOdoKm != null ? s.totalOdoKm.intValue() : 0;
        int hevKm = s.hevOdoKm != null ? s.hevOdoKm.intValue() : 0;
        int nextHevOil = 5000 - (hevKm % 5000);
        int nextFilter = 20000 - (totalKm % 20000);
        return "距下次 HEV 机油保养约 " + nextHevOil + " km · 距空调/空滤约 " + nextFilter + " km";
    }
}
