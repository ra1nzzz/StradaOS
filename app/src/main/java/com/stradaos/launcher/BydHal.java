package com.stradaos.launcher;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 2022 比亚迪汉 DM-i 硬件抽象层（HAL）。
 * - 真机模式：通过 BydReflect 以真实 ApplicationContext 反射调用官方 BYDAuto*Device。
 * - 演示沙盒模式（byd_demo）：维护完整内存/SharedPreferences 模拟状态，方便模拟器、非比亚迪屏幕与 JVM 单测。
 * - 严禁使用任何 FakeContext 或绕过系统权限检查。
 */
public final class BydHal {

    public static final String PREF_FILE = "launcher";
    public static final String PREF_DEMO = "byd_demo";
    public static final String PREF_DEMO_STATE = "byd_demo_state";
    public static final String PREF_LAST_SUMMARY = "byd_last_summary";

    /** BYD 空调控制源标识 */
    public static final int SOURCE_APP = 1;

    /** BYD 设备类名（相对前缀，由 BydReflect 自动尝试 bydservice.* 与 android.hardware.*） */
    public static final String DEV_AC = "ac.BYDAutoAcDevice";
    public static final String DEV_BODYWORK = "bodywork.BYDAutoBodyworkDevice";
    public static final String DEV_SETTING = "setting.BYDAutoSettingDevice";
    public static final String DEV_TYRE = "tyre.BYDAutoTyreDevice";
    public static final String DEV_PM2P5 = "pm2p5.BYDAutoPM2p5Device";
    public static final String DEV_LIGHT = "light.BYDAutoLightDevice";
    public static final String DEV_ENGINE = "engine.BYDAutoEngineDevice";
    public static final String DEV_DOOR_LOCK = "doorlock.BYDAutoDoorLockDevice";
    public static final String DEV_STATISTIC = "statistic.BYDAutoStatisticDevice";
    public static final String DEV_SPEED = "speed.BYDAutoSpeedDevice";
    public static final String DEV_GEARBOX = "gearbox.BYDAutoGearboxDevice";
    public static final String DEV_CHARGING = "charging.BYDAutoChargingDevice";

    /** 座椅通风/加热 UI 档位 -> SDK 档位转换（UI: 0=关,1=低,2=高；SDK: 1=OFF,2=LOW,3=HIGH） */
    public static final int SEAT_OFF = 0;
    public static final int SEAT_LOW = 1;
    public static final int SEAT_HIGH = 2;

    /** 车窗动作常量 */
    public static final int WIN_CLOSE = 0;
    public static final int WIN_VENT = 1;
    public static final int WIN_OPEN = 2;

    /** 能量回馈档位常量 */
    public static final int FEEDBACK_STANDARD = 1;
    public static final int FEEDBACK_LARGE = 2;

    /** 结构化操作结果 */
    public static final class OpResult {
        public final boolean ok;
        public final String message;
        public final boolean permissionDenied;

        public OpResult(boolean ok, String message, boolean permissionDenied) {
            this.ok = ok;
            this.message = message != null ? message : "";
            this.permissionDenied = permissionDenied;
        }

        static OpResult ok(String msg) { return new OpResult(true, msg, false); }
        static OpResult fail(String msg, boolean denied) { return new OpResult(false, msg, denied); }
    }

    /** 车辆状态快照 */
    public static final class Snapshot {
        public final boolean hardwareDetected;
        public final boolean demoMode;
        public final String trim;
        public final String vin;

        public final Integer socPct;
        public final Integer sohPct;
        public final Integer evRangeKm;
        public final Integer fuelRangeKm;
        public final Integer totalOdoKm;
        public final Integer evOdoKm;
        public final Integer hevOdoKm;
        public final Float speedKmh;
        public final String gear;
        public final String driveMode;
        public final Float voltage12V;
        public final Float batteryPowerKw;
        public final Integer batteryCapacity;
        public final Integer energyType;
        public final Integer energyFeedback;
        public final Integer socTargetPct;
        public final Boolean charging;

        public final Integer tyreFlKpa;
        public final Integer tyreFrKpa;
        public final Integer tyreRlKpa;
        public final Integer tyreRrKpa;

        public final Boolean acOn;
        public final Boolean rearAcOn;
        public final Integer acControlMode;
        public final Integer acCycleMode;
        public final Integer acWindMode;
        public final Integer acWindLevel;
        public final Integer acTempLeftC;
        public final Integer acTempRightC;
        public final Boolean acDefrostFront;
        public final Boolean acDefrostRear;
        public final Boolean acVentilation;

        public final Integer pm25In;
        public final Integer pm25Out;
        public final Integer pm25Level;
        public final Boolean anionOn;
        public final Boolean pm25PowerOn;

        public final Integer driverHeat;
        public final Integer driverVent;
        public final Integer passHeat;
        public final Integer passVent;
        public final Boolean steeringHeat;

        public final Boolean[] doorsOpen;     // LF, RF, LR, RR, Trunk, Hood
        public final Boolean[] doorsLocked;   // LF, RF, LR, RR
        public final Boolean allLocked;
        public final Integer windowState;     // 0=关, 1=透气, 2=全开
        public final Integer sunroofPct;      // 0..100
        public final Integer sunshadePct;     // 0..100
        public final Boolean drlOn;
        public final Boolean engineVoiceSimOn;
        public final Float enginePowerKw;

        public final int deniedDeviceCount;
        public final long timestampMs;

        // HanSpace 2.1 扩展字段（可空，向后兼容）
        public final Boolean ambientLightOn;
        public final Integer ambientLightBrightness;
        public final String ambientLightColor;
        public final Boolean cabinLightOn;
        public final Boolean trunkOpen;
        public final Boolean mirrorsFolded;

        public Snapshot(boolean hardwareDetected, boolean demoMode, String trim, String vin,
                        Integer socPct, Integer sohPct, Integer evRangeKm, Integer fuelRangeKm,
                        Integer totalOdoKm, Integer evOdoKm, Integer hevOdoKm, Float speedKmh,
                        String gear, String driveMode, Float voltage12V, Float batteryPowerKw,
                        Integer batteryCapacity, Integer energyType, Integer energyFeedback,
                        Integer socTargetPct, Boolean charging,
                        Integer tyreFlKpa, Integer tyreFrKpa, Integer tyreRlKpa, Integer tyreRrKpa,
                        Boolean acOn, Boolean rearAcOn, Integer acControlMode, Integer acCycleMode,
                        Integer acWindMode, Integer acWindLevel, Integer acTempLeftC, Integer acTempRightC,
                        Boolean acDefrostFront, Boolean acDefrostRear, Boolean acVentilation,
                        Integer pm25In, Integer pm25Out, Integer pm25Level, Boolean anionOn, Boolean pm25PowerOn,
                        Integer driverHeat, Integer driverVent, Integer passHeat, Integer passVent,
                        Boolean steeringHeat, Boolean[] doorsOpen, Boolean[] doorsLocked, Boolean allLocked,
                        Integer windowState, Integer sunroofPct, Integer sunshadePct,
                        Boolean drlOn, Boolean engineVoiceSimOn, Float enginePowerKw,
                        int deniedDeviceCount, long timestampMs) {
            this(hardwareDetected, demoMode, trim, vin,
                socPct, sohPct, evRangeKm, fuelRangeKm, totalOdoKm, evOdoKm, hevOdoKm, speedKmh,
                gear, driveMode, voltage12V, batteryPowerKw, batteryCapacity, energyType, energyFeedback,
                socTargetPct, charging,
                tyreFlKpa, tyreFrKpa, tyreRlKpa, tyreRrKpa,
                acOn, rearAcOn, acControlMode, acCycleMode, acWindMode, acWindLevel, acTempLeftC, acTempRightC,
                acDefrostFront, acDefrostRear, acVentilation,
                pm25In, pm25Out, pm25Level, anionOn, pm25PowerOn,
                driverHeat, driverVent, passHeat, passVent,
                steeringHeat, doorsOpen, doorsLocked, allLocked,
                windowState, sunroofPct, sunshadePct,
                drlOn, engineVoiceSimOn, enginePowerKw,
                deniedDeviceCount, timestampMs,
                null, null, null, null, null, null);
        }

        public Snapshot(boolean hardwareDetected, boolean demoMode, String trim, String vin,
                        Integer socPct, Integer sohPct, Integer evRangeKm, Integer fuelRangeKm,
                        Integer totalOdoKm, Integer evOdoKm, Integer hevOdoKm, Float speedKmh,
                        String gear, String driveMode, Float voltage12V, Float batteryPowerKw,
                        Integer batteryCapacity, Integer energyType, Integer energyFeedback,
                        Integer socTargetPct, Boolean charging,
                        Integer tyreFlKpa, Integer tyreFrKpa, Integer tyreRlKpa, Integer tyreRrKpa,
                        Boolean acOn, Boolean rearAcOn, Integer acControlMode, Integer acCycleMode,
                        Integer acWindMode, Integer acWindLevel, Integer acTempLeftC, Integer acTempRightC,
                        Boolean acDefrostFront, Boolean acDefrostRear, Boolean acVentilation,
                        Integer pm25In, Integer pm25Out, Integer pm25Level, Boolean anionOn, Boolean pm25PowerOn,
                        Integer driverHeat, Integer driverVent, Integer passHeat, Integer passVent,
                        Boolean steeringHeat, Boolean[] doorsOpen, Boolean[] doorsLocked, Boolean allLocked,
                        Integer windowState, Integer sunroofPct, Integer sunshadePct,
                        Boolean drlOn, Boolean engineVoiceSimOn, Float enginePowerKw,
                        int deniedDeviceCount, long timestampMs,
                        Boolean ambientLightOn, Integer ambientLightBrightness, String ambientLightColor,
                        Boolean cabinLightOn, Boolean trunkOpen, Boolean mirrorsFolded) {
            this.hardwareDetected = hardwareDetected;
            this.demoMode = demoMode;
            this.trim = trim;
            this.vin = vin;
            this.socPct = socPct;
            this.sohPct = sohPct;
            this.evRangeKm = evRangeKm;
            this.fuelRangeKm = fuelRangeKm;
            this.totalOdoKm = totalOdoKm;
            this.evOdoKm = evOdoKm;
            this.hevOdoKm = hevOdoKm;
            this.speedKmh = speedKmh;
            this.gear = gear;
            this.driveMode = driveMode;
            this.voltage12V = voltage12V;
            this.batteryPowerKw = batteryPowerKw;
            this.batteryCapacity = batteryCapacity;
            this.energyType = energyType;
            this.energyFeedback = energyFeedback;
            this.socTargetPct = socTargetPct;
            this.charging = charging;
            this.tyreFlKpa = tyreFlKpa;
            this.tyreFrKpa = tyreFrKpa;
            this.tyreRlKpa = tyreRlKpa;
            this.tyreRrKpa = tyreRrKpa;
            this.acOn = acOn;
            this.rearAcOn = rearAcOn;
            this.acControlMode = acControlMode;
            this.acCycleMode = acCycleMode;
            this.acWindMode = acWindMode;
            this.acWindLevel = acWindLevel;
            this.acTempLeftC = acTempLeftC;
            this.acTempRightC = acTempRightC;
            this.acDefrostFront = acDefrostFront;
            this.acDefrostRear = acDefrostRear;
            this.acVentilation = acVentilation;
            this.pm25In = pm25In;
            this.pm25Out = pm25Out;
            this.pm25Level = pm25Level;
            this.anionOn = anionOn;
            this.pm25PowerOn = pm25PowerOn;
            this.driverHeat = driverHeat;
            this.driverVent = driverVent;
            this.passHeat = passHeat;
            this.passVent = passVent;
            this.steeringHeat = steeringHeat;
            this.doorsOpen = doorsOpen != null ? doorsOpen.clone() : new Boolean[6];
            this.doorsLocked = doorsLocked != null ? doorsLocked.clone() : new Boolean[4];
            this.allLocked = allLocked;
            this.windowState = windowState;
            this.sunroofPct = sunroofPct;
            this.sunshadePct = sunshadePct;
            this.drlOn = drlOn;
            this.engineVoiceSimOn = engineVoiceSimOn;
            this.enginePowerKw = enginePowerKw;
            this.deniedDeviceCount = deniedDeviceCount;
            this.timestampMs = timestampMs;
            this.ambientLightOn = ambientLightOn;
            this.ambientLightBrightness = ambientLightBrightness;
            this.ambientLightColor = ambientLightColor;
            this.cabinLightOn = cabinLightOn;
            this.trunkOpen = trunkOpen;
            this.mirrorsFolded = mirrorsFolded;
        }

        public boolean isMoving() {
            return speedKmh != null && speedKmh.floatValue() > 0.5f;
        }
    }

    public interface Listener {
        void onSnapshot(Snapshot snapshot);
    }

    /** 演示沙盒状态（线程安全锁定访问） */
    private static final class DemoState {
        String trim = BydHanDmiProfile.TRIM_121;
        String vin = "LGXCE4CB0N0DEMO22";
        int socPct = 78;
        int sohPct = 98;
        int fuelRangeKm = 685;
        int totalOdoKm = 18420;
        int evOdoKm = 13260;
        int hevOdoKm = 5160;
        float speedKmh = 0f;
        String gear = "P";
        String driveMode = "EV";
        float voltage12V = 13.8f;
        float batteryPowerKw = 0.0f;
        int energyFeedback = FEEDBACK_LARGE;
        int socTargetPct = 25;
        boolean charging = false;
        int tyreFlKpa = 250;
        int tyreFrKpa = 250;
        int tyreRlKpa = 248;
        int tyreRrKpa = 252;
        boolean acOn = true;
        boolean rearAcOn = false;
        int acControlMode = 0; // 0=auto, 1=manual
        int acCycleMode = 1;   // 0=outer, 1=recirc
        int acWindMode = 1;
        int acWindLevel = 3;
        int acTempLeftC = 22;
        int acTempRightC = 23;
        boolean acDefrostFront = false;
        boolean acDefrostRear = false;
        boolean acVentilation = false;
        int pm25In = 12;
        int pm25Out = 48;
        int pm25Level = 1;
        boolean anionOn = true;
        boolean pm25PowerOn = true;
        int driverHeat = SEAT_OFF;
        int driverVent = SEAT_LOW;
        int passHeat = SEAT_OFF;
        int passVent = SEAT_OFF;
        boolean steeringHeat = false;
        boolean[] doorsOpen = {false, false, false, false, false, false};
        boolean[] doorsLocked = {true, true, true, true};
        int windowState = WIN_CLOSE;
        int sunroofPct = 0;
        int sunshadePct = 40;
        boolean drlOn = true;
        boolean engineVoiceSimOn = true;
        float enginePowerKw = 0.0f;
        boolean ambientLightOn = true;
        int ambientLightBrightness = 65;
        String ambientLightColor = "冰海蓝";
        boolean cabinLightOn = false;
        boolean trunkOpen = false;
        boolean mirrorsFolded = false;
    }

    private static final Object LOCK = new Object();
    private static final DemoState DEMO = new DemoState();
    private static final CopyOnWriteArrayList<Listener> LISTENERS = new CopyOnWriteArrayList<Listener>();
    private static volatile Boolean demoOverride = null;
    private static volatile Snapshot lastSnapshot = null;
    private static volatile boolean demoLoaded = false;

    private BydHal() { }

    // ───────────────────────── 座椅档位换算 ─────────────────────────

    public static int uiToSdkSeatLevel(int uiLevel) {
        int clamped = Math.max(SEAT_OFF, Math.min(SEAT_HIGH, uiLevel));
        return clamped + 1;
    }

    public static int sdkToUiSeatLevel(int sdkLevel) {
        if (sdkLevel <= 1) return SEAT_OFF;
        if (sdkLevel == 2) return SEAT_LOW;
        return SEAT_HIGH;
    }

    // ───────────────────────── 检测与模式 ─────────────────────────

    public static boolean detect(Context c) {
        if (BydReflect.hasClass(DEV_AC) || BydReflect.hasClass(DEV_BODYWORK)) {
            return true;
        }
        String mfr = Build.MANUFACTURER != null ? Build.MANUFACTURER.toLowerCase(Locale.US) : "";
        String brand = Build.BRAND != null ? Build.BRAND.toLowerCase(Locale.US) : "";
        if (mfr.contains("byd") || brand.contains("byd")) {
            return true;
        }
        if (c != null) {
            if (isPackageInstalled(c, "com.byd.carsettings")
                || isPackageInstalled(c, "com.byd.systemsettings")) {
                return true;
            }
        }
        return false;
    }

    private static boolean isPackageInstalled(Context c, String pkg) {
        try {
            PackageManager pm = c.getPackageManager();
            if (pm == null) return false;
            pm.getPackageInfo(pkg, 0);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static boolean isDemoMode() {
        Boolean ov = demoOverride;
        return ov != null && ov.booleanValue();
    }

    public static boolean isDemoMode(Context c) {
        Boolean ov = demoOverride;
        if (ov != null) return ov.booleanValue();
        if (c == null) return false;
        try {
            SharedPreferences p = c.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE);
            return p.getBoolean(PREF_DEMO, false);
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** 仅切换内存演示标志（适合 JVM 单元测试）。 */
    public static void setDemoMode(boolean enabled) {
        demoOverride = Boolean.valueOf(enabled);
        if (enabled) {
            notifyListeners(buildDemoSnapshot(false));
        }
    }

    /** 切换演示模式并持久化到 SharedPreferences。 */
    public static void setDemoMode(Context c, boolean enabled) {
        demoOverride = Boolean.valueOf(enabled);
        if (c != null) {
            try {
                SharedPreferences p = c.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE);
                p.edit().putBoolean(PREF_DEMO, enabled).apply();
            } catch (Throwable ignored) { }
            ensureDemoLoaded(c);
        }
        notifyListeners(readSnapshot(c));
    }

    public static void addListener(Listener l) {
        if (l != null) LISTENERS.addIfAbsent(l);
    }

    public static void removeListener(Listener l) {
        if (l != null) LISTENERS.remove(l);
    }

    public static Snapshot lastSnapshot() {
        return lastSnapshot;
    }

    // ───────────────────────── 读取快照与状态栏摘要 ─────────────────────────

    public static Snapshot readSnapshot(Context c) {
        boolean hw = detect(c);
        boolean demo = isDemoMode(c);
        Snapshot s;
        if (demo) {
            ensureDemoLoaded(c);
            if (c != null) {
                String trim = BydHanDmiProfile.getSavedTrim(c);
                synchronized (LOCK) { DEMO.trim = trim; }
            }
            s = buildDemoSnapshot(hw);
        } else {
            s = readHardwareSnapshot(c, hw);
        }
        if (c != null) {
            saveSummary(c, s);
            try {
                BydTripLedger ledger = BydTripLedger.getInstance(c);
                if (s.demoMode) {
                    ledger.seedDemoHistoryIfEmpty(s.trim, s.timestampMs);
                }
                ledger.onSnapshot(s);
            } catch (Throwable ignored) { }
            try {
                BydSentryTelemetry.getInstance(c).onSnapshot(c, s, s.timestampMs);
            } catch (Throwable ignored) { }
        }
        lastSnapshot = s;
        return s;
    }

    /** 顶栏单行摘要，例如：⚡ 78% EV · 22°C · PM2.5 12 · 2.5bar */
    public static String topBarSummary(SharedPreferences prefs) {
        Snapshot s = lastSnapshot;
        if (s != null && (s.demoMode || s.socPct != null || s.acTempLeftC != null)) {
            return formatSummary(s);
        }
        if (prefs != null) {
            String cached = prefs.getString(PREF_LAST_SUMMARY, "");
            if (cached != null && cached.length() > 0) return cached;
            if (prefs.getBoolean(PREF_DEMO, false)) {
                return formatSummary(buildDemoSnapshot(false));
            }
        }
        return "";
    }

    public static String formatSummary(Snapshot s) {
        if (s == null) return "";
        StringBuilder sb = new StringBuilder();
        if (s.socPct != null) {
            sb.append("⚡ ").append(s.socPct).append("%");
            if (s.driveMode != null && s.driveMode.length() > 0) {
                sb.append(" ").append(s.driveMode);
            }
        } else if (s.driveMode != null && s.driveMode.length() > 0) {
            sb.append(s.driveMode);
        }
        if (s.acTempLeftC != null) {
            appendSep(sb);
            sb.append(s.acTempLeftC).append("°C");
        }
        if (s.pm25In != null) {
            appendSep(sb);
            sb.append("PM2.5 ").append(s.pm25In);
        }
        if (s.tyreFlKpa != null) {
            int avg = avgValidTyre(s.tyreFlKpa, s.tyreFrKpa, s.tyreRlKpa, s.tyreRrKpa);
            appendSep(sb);
            sb.append(BydHanDmiProfile.formatBar(avg)).append("bar");
        }
        return sb.toString();
    }

    private static int avgValidTyre(Integer a, Integer b, Integer c, Integer d) {
        int sum = 0, n = 0;
        if (a != null) { sum += a.intValue(); n++; }
        if (b != null) { sum += b.intValue(); n++; }
        if (c != null) { sum += c.intValue(); n++; }
        if (d != null) { sum += d.intValue(); n++; }
        return n > 0 ? Math.round(sum / (float) n) : 0;
    }

    private static void appendSep(StringBuilder sb) {
        if (sb.length() > 0) sb.append(" · ");
    }

    private static void saveSummary(Context c, Snapshot s) {
        try {
            String sum = formatSummary(s);
            if (sum.length() > 0) {
                SharedPreferences p = c.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE);
                p.edit().putString(PREF_LAST_SUMMARY, sum).apply();
            }
        } catch (Throwable ignored) { }
    }

    // ───────────────────────── 空调控制 ─────────────────────────

    public static OpResult setAcPower(Context c, boolean on) {
        if (isDemoMode(c)) {
            synchronized (LOCK) { DEMO.acOn = on; }
            return finishDemo(c, on ? "空调已开启（演示）" : "空调已关闭（演示）");
        }
        Object dev = BydReflect.getDeviceInstance(c, DEV_AC);
        if (dev == null) return devUnavailable(DEV_AC, "空调设备");
        boolean ok = BydReflect.callVoid(dev, DEV_AC, on ? "start" : "stop",
            new Class<?>[]{int.class}, Integer.valueOf(SOURCE_APP));
        return fromReflect(DEV_AC, ok, on ? "空调已开启" : "空调已关闭");
    }

    public static OpResult setRearAcPower(Context c, boolean on) {
        if (isDemoMode(c)) {
            synchronized (LOCK) { DEMO.rearAcOn = on; }
            return finishDemo(c, on ? "后排空调已开启（演示）" : "后排空调已关闭（演示）");
        }
        Object dev = BydReflect.getDeviceInstance(c, DEV_AC);
        if (dev == null) return devUnavailable(DEV_AC, "空调设备");
        boolean ok = BydReflect.callVoid(dev, DEV_AC, on ? "startRearAc" : "stopRearAc",
            new Class<?>[]{int.class}, Integer.valueOf(SOURCE_APP));
        return fromReflect(DEV_AC, ok, on ? "后排空调已开启" : "后排空调已关闭");
    }

    public static OpResult setAcControlMode(Context c, int mode) {
        int m = mode == 0 ? 0 : 1;
        if (isDemoMode(c)) {
            synchronized (LOCK) { DEMO.acControlMode = m; }
            return finishDemo(c, m == 0 ? "空调切至自动模式（演示）" : "空调切至手动模式（演示）");
        }
        Object dev = BydReflect.getDeviceInstance(c, DEV_AC);
        if (dev == null) return devUnavailable(DEV_AC, "空调设备");
        boolean ok = BydReflect.callVoid(dev, DEV_AC, "setAcControlMode",
            new Class<?>[]{int.class, int.class}, Integer.valueOf(SOURCE_APP), Integer.valueOf(m));
        return fromReflect(DEV_AC, ok, m == 0 ? "空调自动模式" : "空调手动模式");
    }

    public static OpResult setAcTemp(Context c, int zone, int tempC) {
        int t = clamp(tempC, BydHanDmiProfile.AC_MIN_TEMP_C, BydHanDmiProfile.AC_MAX_TEMP_C);
        int z = zone == 2 ? 2 : 1;
        if (isDemoMode(c)) {
            synchronized (LOCK) {
                if (z == 2) DEMO.acTempRightC = t;
                else DEMO.acTempLeftC = t;
                DEMO.acOn = true;
            }
            return finishDemo(c, (z == 2 ? "副驾温度 " : "主驾温度 ") + t + "°C（演示）");
        }
        Object dev = BydReflect.getDeviceInstance(c, DEV_AC);
        if (dev == null) return devUnavailable(DEV_AC, "空调设备");
        boolean ok = BydReflect.callVoid(dev, DEV_AC, "setAcTemperature",
            new Class<?>[]{int.class, int.class, int.class, int.class},
            Integer.valueOf(z), Integer.valueOf(t), Integer.valueOf(SOURCE_APP), Integer.valueOf(1));
        if (!ok) {
            ok = BydReflect.callVoid(dev, DEV_AC, "setAcTemperature",
                new Class<?>[]{int.class, int.class, int.class},
                Integer.valueOf(z), Integer.valueOf(t), Integer.valueOf(SOURCE_APP));
        }
        return fromReflect(DEV_AC, ok, (z == 2 ? "副驾温度 " : "主驾温度 ") + t + "°C");
    }

    public static OpResult setAcWindLevel(Context c, int level) {
        int lv = clamp(level, BydHanDmiProfile.AC_MIN_WIND, BydHanDmiProfile.AC_MAX_WIND);
        if (isDemoMode(c)) {
            synchronized (LOCK) {
                DEMO.acWindLevel = lv;
                DEMO.acControlMode = 1;
                DEMO.acOn = true;
            }
            return finishDemo(c, "风量 " + lv + " 档（演示）");
        }
        Object dev = BydReflect.getDeviceInstance(c, DEV_AC);
        if (dev == null) return devUnavailable(DEV_AC, "空调设备");
        boolean ok = BydReflect.callVoid(dev, DEV_AC, "setAcWindLevel",
            new Class<?>[]{int.class, int.class}, Integer.valueOf(SOURCE_APP), Integer.valueOf(lv));
        return fromReflect(DEV_AC, ok, "风量 " + lv + " 档");
    }

    public static OpResult setAcWindMode(Context c, int mode) {
        int m = clamp(mode, 1, 5);
        if (isDemoMode(c)) {
            synchronized (LOCK) { DEMO.acWindMode = m; }
            return finishDemo(c, "吹风模式已切换（演示）");
        }
        Object dev = BydReflect.getDeviceInstance(c, DEV_AC);
        if (dev == null) return devUnavailable(DEV_AC, "空调设备");
        boolean ok = BydReflect.callVoid(dev, DEV_AC, "setAcWindMode",
            new Class<?>[]{int.class, int.class}, Integer.valueOf(SOURCE_APP), Integer.valueOf(m));
        return fromReflect(DEV_AC, ok, "吹风模式已切换");
    }

    public static OpResult setAcCycle(Context c, boolean recirculate) {
        int mode = recirculate ? 1 : 0;
        if (isDemoMode(c)) {
            synchronized (LOCK) { DEMO.acCycleMode = mode; }
            return finishDemo(c, recirculate ? "已切换内循环（演示）" : "已切换外循环（演示）");
        }
        Object dev = BydReflect.getDeviceInstance(c, DEV_AC);
        if (dev == null) return devUnavailable(DEV_AC, "空调设备");
        boolean ok = BydReflect.callVoid(dev, DEV_AC, "setAcCycleMode",
            new Class<?>[]{int.class, int.class}, Integer.valueOf(SOURCE_APP), Integer.valueOf(mode));
        return fromReflect(DEV_AC, ok, recirculate ? "已切换内循环" : "已切换外循环");
    }

    public static OpResult setAcDefrost(Context c, boolean front, boolean on) {
        int area = front ? 1 : 2;
        int state = on ? 1 : 0;
        if (isDemoMode(c)) {
            synchronized (LOCK) {
                if (front) DEMO.acDefrostFront = on;
                else DEMO.acDefrostRear = on;
            }
            return finishDemo(c, (front ? "前除霜" : "后除霜") + (on ? "已开启（演示）" : "已关闭（演示）"));
        }
        Object dev = BydReflect.getDeviceInstance(c, DEV_AC);
        if (dev == null) return devUnavailable(DEV_AC, "空调设备");
        boolean ok = BydReflect.callVoid(dev, DEV_AC, "setAcDefrostState",
            new Class<?>[]{int.class, int.class, int.class},
            Integer.valueOf(SOURCE_APP), Integer.valueOf(area), Integer.valueOf(state));
        return fromReflect(DEV_AC, ok, (front ? "前除霜" : "后除霜") + (on ? "已开启" : "已关闭"));
    }

    public static OpResult setAcVentilation(Context c, boolean on) {
        if (isDemoMode(c)) {
            synchronized (LOCK) { DEMO.acVentilation = on; }
            return finishDemo(c, on ? "空调通风已开启（演示）" : "空调通风已关闭（演示）");
        }
        Object dev = BydReflect.getDeviceInstance(c, DEV_AC);
        if (dev == null) return devUnavailable(DEV_AC, "空调设备");
        boolean ok = BydReflect.callVoid(dev, DEV_AC, "setAcVentilationState",
            new Class<?>[]{int.class, int.class}, Integer.valueOf(SOURCE_APP), Integer.valueOf(on ? 1 : 0));
        return fromReflect(DEV_AC, ok, on ? "空调通风已开启" : "空调通风已关闭");
    }

    // ───────────────────────── 座椅、方向盘与绿净 ─────────────────────────

    /**
     * 设置前排座椅通风或加热。
     *
     * @param seat    1=主驾, 2=副驾
     * @param heating true=加热, false=通风
     * @param uiLevel 0=关, 1=低, 2=高（内部自动转为 SDK 1=OFF, 2=LOW, 3=HIGH）
     */
    public static OpResult setSeatComfort(Context c, int seat, boolean heating, int uiLevel) {
        int s = seat == 2 ? 2 : 1;
        int lv = clamp(uiLevel, SEAT_OFF, SEAT_HIGH);
        String label = (s == 1 ? "主驾" : "副驾") + (heating ? "加热" : "通风")
            + (lv == 0 ? "关闭" : lv == 1 ? "低档" : "高档");
        if (isDemoMode(c)) {
            synchronized (LOCK) {
                if (s == 1) {
                    if (heating) {
                        DEMO.driverHeat = lv;
                        if (lv > 0) DEMO.driverVent = SEAT_OFF;
                    } else {
                        DEMO.driverVent = lv;
                        if (lv > 0) DEMO.driverHeat = SEAT_OFF;
                    }
                } else {
                    if (heating) {
                        DEMO.passHeat = lv;
                        if (lv > 0) DEMO.passVent = SEAT_OFF;
                    } else {
                        DEMO.passVent = lv;
                        if (lv > 0) DEMO.passHeat = SEAT_OFF;
                    }
                }
            }
            return finishDemo(c, label + "（演示）");
        }
        Object dev = BydReflect.getDeviceInstance(c, DEV_SETTING);
        if (dev == null) return devUnavailable(DEV_SETTING, "车辆设置");
        int sdkLv = uiToSdkSeatLevel(lv);
        String method = heating ? "setSeatHeatingState" : "setSeatVentilatingState";
        boolean ok = BydReflect.callVoid(dev, DEV_SETTING, method,
            new Class<?>[]{int.class, int.class}, Integer.valueOf(s), Integer.valueOf(sdkLv));
        if (ok && lv > 0) {
            String oppMethod = heating ? "setSeatVentilatingState" : "setSeatHeatingState";
            BydReflect.callVoid(dev, DEV_SETTING, oppMethod,
                new Class<?>[]{int.class, int.class}, Integer.valueOf(s), Integer.valueOf(uiToSdkSeatLevel(SEAT_OFF)));
        }
        return fromReflect(DEV_SETTING, ok, label);
    }

    public static OpResult setSteeringHeat(Context c, boolean on) {
        if (isDemoMode(c)) {
            synchronized (LOCK) { DEMO.steeringHeat = on; }
            return finishDemo(c, on ? "方向盘加热已开启（演示）" : "方向盘加热已关闭（演示）");
        }
        Object dev = BydReflect.getDeviceInstance(c, DEV_SETTING);
        if (dev == null) return devUnavailable(DEV_SETTING, "车辆设置");
        boolean ok = BydReflect.callVoid(dev, DEV_SETTING, "setSteeringWheelHeatingState",
            new Class<?>[]{int.class}, Integer.valueOf(on ? 1 : 0));
        return fromReflect(DEV_SETTING, ok, on ? "方向盘加热已开启" : "方向盘加热已关闭");
    }

    public static OpResult setAirPurifier(Context c, boolean on) {
        if (isDemoMode(c)) {
            synchronized (LOCK) {
                DEMO.pm25PowerOn = on;
                DEMO.anionOn = on;
                if (on && DEMO.pm25In > 12) DEMO.pm25In = 12;
            }
            return finishDemo(c, on ? "绿净与负离子净化已开启（演示）" : "绿净与负离子净化已关闭（演示）");
        }
        boolean anyOk = false;
        Object setting = BydReflect.getDeviceInstance(c, DEV_SETTING);
        if (setting != null) {
            anyOk |= BydReflect.callVoid(setting, DEV_SETTING, "setPM25Power",
                new Class<?>[]{int.class}, Integer.valueOf(on ? 1 : 0));
        }
        Object pm = BydReflect.getDeviceInstance(c, DEV_PM2P5);
        if (pm != null) {
            anyOk |= BydReflect.callVoid(pm, DEV_PM2P5, "setPM2p5AnionDetectState",
                new Class<?>[]{int.class}, Integer.valueOf(on ? 1 : 0));
            BydReflect.callVoid(pm, DEV_PM2P5, "syncPM2p5AllStatus", new Class<?>[0]);
        }
        if (setting == null && pm == null) return devUnavailable(DEV_PM2P5, "PM2.5 绿净设备");
        return fromReflect(DEV_PM2P5, anyOk, on ? "负离子净化已开启" : "负离子净化已关闭");
    }

    // ───────────────────────── 车身、门窗、天窗与灯光 ─────────────────────────

    public static OpResult setWindows(Context c, int action) {
        int a = clamp(action, WIN_CLOSE, WIN_OPEN);
        String msg = a == WIN_CLOSE ? "四窗已升起关闭" : a == WIN_VENT ? "四窗已降至透气" : "四窗已一键下降";
        if (isDemoMode(c)) {
            synchronized (LOCK) { DEMO.windowState = a; }
            return finishDemo(c, msg + "（演示）");
        }
        Object dev = BydReflect.getDeviceInstance(c, DEV_BODYWORK);
        if (dev == null) return devUnavailable(DEV_BODYWORK, "车身控制");
        // SDK 常见约定：setAllWindowState(int state) 或 setBodyWindowCtrlState(int area, int cmd)
        boolean ok = BydReflect.callVoid(dev, DEV_BODYWORK, "setAllWindowState",
            new Class<?>[]{int.class}, Integer.valueOf(a));
        if (!ok) {
            ok = BydReflect.callVoid(dev, DEV_BODYWORK, "setBodyWindowCtrlState",
                new Class<?>[]{int.class, int.class}, Integer.valueOf(0), Integer.valueOf(a));
        }
        return fromReflect(DEV_BODYWORK, ok, msg);
    }

    public static OpResult setSunroof(Context c, int pct) {
        int p = clamp(pct, 0, 100);
        if (isDemoMode(c)) {
            synchronized (LOCK) {
                DEMO.sunroofPct = p;
                if (p > 0 && DEMO.sunshadePct < p) DEMO.sunshadePct = p;
            }
            return finishDemo(c, "天窗开度 " + p + "%（演示）");
        }
        Object dev = BydReflect.getDeviceInstance(c, DEV_BODYWORK);
        if (dev == null) return devUnavailable(DEV_BODYWORK, "车身控制");
        boolean ok = BydReflect.callVoid(dev, DEV_BODYWORK, "voiceCtlMoonRoof",
            new Class<?>[]{int.class}, Integer.valueOf(p));
        return fromReflect(DEV_BODYWORK, ok, "天窗开度 " + p + "%");
    }

    public static OpResult setSunshade(Context c, int pct) {
        int p = clamp(pct, 0, 100);
        if (isDemoMode(c)) {
            synchronized (LOCK) { DEMO.sunshadePct = p; }
            return finishDemo(c, "遮阳帘开度 " + p + "%（演示）");
        }
        Object dev = BydReflect.getDeviceInstance(c, DEV_BODYWORK);
        if (dev == null) return devUnavailable(DEV_BODYWORK, "车身控制");
        boolean ok = BydReflect.callVoid(dev, DEV_BODYWORK, "setSunshadeState",
            new Class<?>[]{int.class}, Integer.valueOf(p));
        return fromReflect(DEV_BODYWORK, ok, "遮阳帘开度 " + p + "%");
    }

    public static OpResult setDoorLock(Context c, boolean lock) {
        String msg = lock ? "全车门锁已落锁" : "全车门锁已解锁";
        if (isDemoMode(c)) {
            synchronized (LOCK) {
                for (int i = 0; i < DEMO.doorsLocked.length; i++) DEMO.doorsLocked[i] = lock;
            }
            return finishDemo(c, msg + "（演示）");
        }
        Object dev = BydReflect.getDeviceInstance(c, DEV_DOOR_LOCK);
        if (dev == null) return devUnavailable(DEV_DOOR_LOCK, "门锁控制");
        boolean ok = BydReflect.callVoid(dev, DEV_DOOR_LOCK, "postEvent",
            new Class<?>[]{int.class, int.class, int.class, Object.class},
            Integer.valueOf(1), Integer.valueOf(0), Integer.valueOf(lock ? 1 : 0), null);
        return fromReflect(DEV_DOOR_LOCK, ok, msg);
    }

    public static OpResult setDrl(Context c, boolean on) {
        if (isDemoMode(c)) {
            synchronized (LOCK) { DEMO.drlOn = on; }
            return finishDemo(c, on ? "日行灯已开启（演示）" : "日行灯已关闭（演示）");
        }
        Object dev = BydReflect.getDeviceInstance(c, DEV_LIGHT);
        if (dev == null) return devUnavailable(DEV_LIGHT, "灯光控制");
        boolean ok = BydReflect.callVoid(dev, DEV_LIGHT, "setDayTimeLightState",
            new Class<?>[]{int.class}, Integer.valueOf(on ? 1 : 0));
        return fromReflect(DEV_LIGHT, ok, on ? "日行灯已开启" : "日行灯已关闭");
    }

    public static OpResult setEngineVoiceSimulator(Context c, boolean on) {
        if (isDemoMode(c)) {
            synchronized (LOCK) { DEMO.engineVoiceSimOn = on; }
            return finishDemo(c, on ? "低速模拟声浪已开启（演示）" : "低速模拟声浪已关闭（演示）");
        }
        Object dev = BydReflect.getDeviceInstance(c, DEV_ENGINE);
        if (dev == null) return devUnavailable(DEV_ENGINE, "动力声浪");
        boolean ok = BydReflect.callVoid(dev, DEV_ENGINE, "setEngineVoiceSimulatorState",
            new Class<?>[]{int.class}, Integer.valueOf(on ? 1 : 0));
        return fromReflect(DEV_ENGINE, ok, on ? "低速模拟声浪已开启" : "低速模拟声浪已关闭");
    }

    // ───────────────────────── 三电策略与调试仿真 ─────────────────────────

    public static OpResult setEnergyFeedback(Context c, int level) {
        int lv = level == FEEDBACK_LARGE ? FEEDBACK_LARGE : FEEDBACK_STANDARD;
        String label = lv == FEEDBACK_LARGE ? "动能回收：较大" : "动能回收：标准";
        if (isDemoMode(c)) {
            synchronized (LOCK) { DEMO.energyFeedback = lv; }
            return finishDemo(c, label + "（演示）");
        }
        Object dev = BydReflect.getDeviceInstance(c, DEV_SETTING);
        if (dev == null) return devUnavailable(DEV_SETTING, "车辆设置");
        boolean ok = BydReflect.callVoid(dev, DEV_SETTING, "setEnergyFeedback",
            new Class<?>[]{int.class}, Integer.valueOf(lv));
        return fromReflect(DEV_SETTING, ok, label);
    }

    public static OpResult setSocTarget(Context c, int pct) {
        int p = clamp(pct, 25, 70);
        if (isDemoMode(c)) {
            synchronized (LOCK) { DEMO.socTargetPct = p; }
            return finishDemo(c, "SOC 保电目标设为 " + p + "%（演示）");
        }
        Object dev = BydReflect.getDeviceInstance(c, DEV_SETTING);
        if (dev == null) return devUnavailable(DEV_SETTING, "车辆设置");
        boolean ok = BydReflect.callVoid(dev, DEV_SETTING, "setSOCTarget",
            new Class<?>[]{int.class}, Integer.valueOf(p));
        return fromReflect(DEV_SETTING, ok, ok ? "SOC 保电目标设为 " + p + "%" : "当前固件未开放 setSOCTarget");
    }

    public static OpResult setDriveMode(Context c, String mode) {
        String m = "HEV".equalsIgnoreCase(mode) ? "HEV" : "EV";
        if (isDemoMode(c)) {
            synchronized (LOCK) { DEMO.driveMode = m; }
            return finishDemo(c, "驾驶模式切至 " + m + "（演示）");
        }
        // BYD 公开 SDK 通常不开放第三方直接切换 EV/HEV 物理拨杆
        return OpResult.fail("实车 EV/HEV 切换请使用换挡区物理拨杆（演示模式可自由切换）", false);
    }

    public static OpResult setDemoSpeedForTest(float kmh) {
        float spd = Math.max(0f, Math.min(200f, kmh));
        synchronized (LOCK) {
            DEMO.speedKmh = spd;
            DEMO.gear = spd > 0.5f ? "D" : "P";
            DEMO.batteryPowerKw = spd > 0.5f ? Math.round(spd * 0.35f * 10f) / 10f : 0.0f;
            DEMO.enginePowerKw = ("HEV".equals(DEMO.driveMode) && spd > 40f)
                ? Math.round(spd * 0.25f * 10f) / 10f : 0.0f;
        }
        Snapshot s = buildDemoSnapshot(false);
        lastSnapshot = s;
        notifyListeners(s);
        return OpResult.ok(String.format(Locale.US, "仿真车速 %.0f km/h (%s)", spd, s.gear));
    }

    public static OpResult setDemoSpeedForTest(Context c, float kmh) {
        OpResult r = setDemoSpeedForTest(kmh);
        if (c != null && isDemoMode(c)) {
            persistDemoState(c);
            saveSummary(c, lastSnapshot);
        }
        return r;
    }

    public static OpResult setDemoGearForTest(Context c, String gear) {
        String g = gear != null ? gear.trim().toUpperCase(Locale.US) : "P";
        if (!"P".equals(g) && !"R".equals(g) && !"N".equals(g) && !"D".equals(g)) {
            return OpResult.fail("不支持的挡位：" + g, false);
        }
        synchronized (LOCK) {
            DEMO.gear = g;
            if ("P".equals(g)) {
                DEMO.speedKmh = 0f;
                DEMO.batteryPowerKw = 0.0f;
                DEMO.enginePowerKw = 0.0f;
            }
        }
        if (c != null && isDemoMode(c)) {
            return finishDemo(c, "仿真挡位切至 " + g + "（演示）");
        }
        Snapshot s = buildDemoSnapshot(false);
        lastSnapshot = s;
        notifyListeners(s);
        return OpResult.ok("仿真挡位切至 " + g);
    }

    // ───────────────────────── 氛围灯 / 阅读灯 / 后备箱 / 后视镜 ─────────────────────────

    public static OpResult setAmbientLight(Context c, Boolean on, Integer brightnessPct, String colorName) {
        Integer bright = brightnessPct != null ? Integer.valueOf(clamp(brightnessPct.intValue(), 5, 100)) : null;
        String color = (colorName != null && colorName.trim().length() > 0) ? colorName.trim() : null;
        if (isDemoMode(c)) {
            synchronized (LOCK) {
                if (on != null) DEMO.ambientLightOn = on.booleanValue();
                if (bright != null) DEMO.ambientLightBrightness = bright.intValue();
                if (color != null) DEMO.ambientLightColor = color;
            }
            return finishDemo(c, "氛围灯已更新"
                + (color != null ? "（" + color + "）" : "")
                + (bright != null ? " " + bright + "%" : "") + "（演示）");
        }
        Object dev = BydReflect.getDeviceInstance(c, DEV_LIGHT);
        if (dev == null) return devUnavailable(DEV_LIGHT, "氛围灯控制");
        boolean ok = false;
        if (on != null) {
            ok |= BydReflect.callVoid(dev, DEV_LIGHT, "setAmbientLightState",
                new Class<?>[]{int.class}, Integer.valueOf(on.booleanValue() ? 1 : 0));
        }
        if (bright != null) {
            ok |= BydReflect.callVoid(dev, DEV_LIGHT, "setAmbientLightBrightness",
                new Class<?>[]{int.class}, bright);
        }
        if (color != null) {
            ok |= BydReflect.callVoid(dev, DEV_LIGHT, "setAmbientLightColor",
                new Class<?>[]{int.class}, Integer.valueOf(ambientColorIndex(color)));
        }
        return fromReflect(DEV_LIGHT, ok, "氛围灯设置已下发");
    }

    public static OpResult setCabinLight(Context c, boolean on) {
        if (isDemoMode(c)) {
            synchronized (LOCK) { DEMO.cabinLightOn = on; }
            return finishDemo(c, on ? "车内阅读灯已开启（演示）" : "车内阅读灯已关闭（演示）");
        }
        Object dev = BydReflect.getDeviceInstance(c, DEV_LIGHT);
        if (dev == null) return devUnavailable(DEV_LIGHT, "阅读灯控制");
        boolean ok = BydReflect.callVoid(dev, DEV_LIGHT, "setReadingLightState",
            new Class<?>[]{int.class}, Integer.valueOf(on ? 1 : 0));
        return fromReflect(DEV_LIGHT, ok, on ? "车内阅读灯已开启" : "车内阅读灯已关闭");
    }

    public static OpResult setTrunk(Context c, boolean open) {
        if (isDemoMode(c)) {
            synchronized (LOCK) {
                DEMO.trunkOpen = open;
                DEMO.doorsOpen[4] = open;
            }
            return finishDemo(c, open ? "后备箱已开启（演示）" : "后备箱已关闭（演示）");
        }
        Object dev = BydReflect.getDeviceInstance(c, DEV_BODYWORK);
        if (dev == null) return devUnavailable(DEV_BODYWORK, "后备箱控制");
        boolean ok = BydReflect.callVoid(dev, DEV_BODYWORK, "setTrunkState",
            new Class<?>[]{int.class}, Integer.valueOf(open ? 1 : 0));
        if (!ok) {
            ok = BydReflect.callVoid(dev, DEV_BODYWORK, "setDoorState",
                new Class<?>[]{int.class, int.class}, Integer.valueOf(5), Integer.valueOf(open ? 1 : 0));
        }
        return fromReflect(DEV_BODYWORK, ok, open ? "后备箱开启指令已发送" : "后备箱关闭指令已发送");
    }

    public static OpResult setSideMirrorFold(Context c, boolean fold) {
        if (isDemoMode(c)) {
            synchronized (LOCK) { DEMO.mirrorsFolded = fold; }
            return finishDemo(c, fold ? "外后视镜已折叠（演示）" : "外后视镜已展开（演示）");
        }
        Object dev = BydReflect.getDeviceInstance(c, DEV_BODYWORK);
        if (dev == null) return devUnavailable(DEV_BODYWORK, "后视镜控制");
        boolean ok = BydReflect.callVoid(dev, DEV_BODYWORK, "setRearViewMirrorFoldState",
            new Class<?>[]{int.class}, Integer.valueOf(fold ? 1 : 0));
        return fromReflect(DEV_BODYWORK, ok, fold ? "外后视镜已折叠" : "外后视镜已展开");
    }

    private static int ambientColorIndex(String name) {
        if (name.contains("红")) return 1;
        if (name.contains("橙") || name.contains("暖")) return 2;
        if (name.contains("黄") || name.contains("金")) return 3;
        if (name.contains("绿")) return 4;
        if (name.contains("青")) return 5;
        if (name.contains("紫")) return 7;
        if (name.contains("粉")) return 8;
        if (name.contains("白")) return 9;
        return 6; // 默认冰海蓝
    }

    // ───────────────────────── 真机硬件读取 ─────────────────────────

    private static Snapshot readHardwareSnapshot(Context c, boolean hw) {
        String trim = BydHanDmiProfile.getSavedTrim(c);
        String vin = null;
        Integer soc = null, soh = null, evRange = null, fuelRange = null;
        Integer totalOdo = null, evOdo = null, hevOdo = null;
        Float speed = null, v12 = null, batPow = null, engPow = null;
        Integer batCap = null, energyType = null, feedback = null, socTarget = null;
        Boolean charging = null;
        String gear = null, driveMode = null;
        Integer fl = null, fr = null, rl = null, rr = null;
        Boolean acOn = null, rearAcOn = null, defF = null, defR = null, acVent = null;
        Integer acCtrl = null, acCycle = null, acWindMode = null, acWindLv = null, tL = null, tR = null;
        Integer pmIn = null, pmOut = null, pmLv = null;
        Boolean anion = null, pmPow = null;
        Integer dHeat = null, dVent = null, pHeat = null, pVent = null;
        Boolean stHeat = null;
        Boolean[] doors = new Boolean[6];
        Boolean[] locks = new Boolean[4];
        Boolean allLocked = null;
        Boolean drl = null, voiceSim = null;
        Boolean ambOn = null, cabLight = null, trunkOpen = null, mirrorsFolded = null;
        Integer ambBri = null;
        String ambColor = null;

        if (c != null) {
            // AC
            Object ac = BydReflect.getDeviceInstance(c, DEV_AC);
            if (ac != null) {
                Integer st = decInt(BydReflect.callInt(ac, DEV_AC, "getAcStartState", null));
                if (st != null) acOn = Boolean.valueOf(st.intValue() == 1);
                Integer rst = decInt(BydReflect.callInt(ac, DEV_AC, "getAcRearStartState", null));
                if (rst != null) rearAcOn = Boolean.valueOf(rst.intValue() == 1);
                acCtrl = decInt(BydReflect.callInt(ac, DEV_AC, "getAcControlMode", null));
                acCycle = decInt(BydReflect.callInt(ac, DEV_AC, "getAcCycleMode", null));
                acWindMode = decInt(BydReflect.callInt(ac, DEV_AC, "getAcWindMode", null));
                acWindLv = decInt(BydReflect.callInt(ac, DEV_AC, "getAcWindLevel", null));
                tL = readAcTemp(ac, 1);
                tR = readAcTemp(ac, 2);
                Integer df = decInt(BydReflect.callInt(ac, DEV_AC, "getAcDefrostState", new Class<?>[]{int.class}, Integer.valueOf(1)));
                if (df != null) defF = Boolean.valueOf(df.intValue() == 1);
                Integer dr = decInt(BydReflect.callInt(ac, DEV_AC, "getAcDefrostState", new Class<?>[]{int.class}, Integer.valueOf(2)));
                if (dr != null) defR = Boolean.valueOf(dr.intValue() == 1);
                Integer vt = decInt(BydReflect.callInt(ac, DEV_AC, "getAcVentilationState", null));
                if (vt != null) acVent = Boolean.valueOf(vt.intValue() == 1);
            }

            // Bodywork
            Object body = BydReflect.getDeviceInstance(c, DEV_BODYWORK);
            if (body != null) {
                for (int i = 0; i < 6; i++) {
                    Integer ds = decInt(BydReflect.callInt(body, DEV_BODYWORK, "getDoorState", new Class<?>[]{int.class}, Integer.valueOf(i + 1)));
                    if (ds != null) doors[i] = Boolean.valueOf(ds.intValue() == 1);
                }
                vin = BydReflect.callString(body, DEV_BODYWORK, "getAutoVIN", null);
                batCap = decInt(BydReflect.callInt(body, DEV_BODYWORK, "getBatteryCapacity", null));
                Double bp = BydReflect.callDouble(body, DEV_BODYWORK, "getBatteryPowerValue", null);
                if (bp != null) batPow = BydReflect.decodeFloat(bp.floatValue());
                Double bv = BydReflect.callDouble(body, DEV_BODYWORK, "getBatteryVoltageLevel", null);
                if (bv != null) v12 = BydReflect.decodeFloat(bv.floatValue());
                energyType = decInt(BydReflect.callInt(body, DEV_BODYWORK, "getEnergyType", null));
            }

            // Setting
            Object set = BydReflect.getDeviceInstance(c, DEV_SETTING);
            if (set != null) {
                Integer dh = decInt(BydReflect.callInt(set, DEV_SETTING, "getSeatHeatingState", new Class<?>[]{int.class}, Integer.valueOf(1)));
                if (dh != null) dHeat = Integer.valueOf(sdkToUiSeatLevel(dh.intValue()));
                Integer dv = decInt(BydReflect.callInt(set, DEV_SETTING, "getSeatVentilatingState", new Class<?>[]{int.class}, Integer.valueOf(1)));
                if (dv != null) dVent = Integer.valueOf(sdkToUiSeatLevel(dv.intValue()));
                Integer ph = decInt(BydReflect.callInt(set, DEV_SETTING, "getSeatHeatingState", new Class<?>[]{int.class}, Integer.valueOf(2)));
                if (ph != null) pHeat = Integer.valueOf(sdkToUiSeatLevel(ph.intValue()));
                Integer pv = decInt(BydReflect.callInt(set, DEV_SETTING, "getSeatVentilatingState", new Class<?>[]{int.class}, Integer.valueOf(2)));
                if (pv != null) pVent = Integer.valueOf(sdkToUiSeatLevel(pv.intValue()));
                Integer sh = decInt(BydReflect.callInt(set, DEV_SETTING, "getSteeringWheelHeatingState", null));
                if (sh != null) stHeat = Boolean.valueOf(sh.intValue() == 1);
                feedback = decInt(BydReflect.callInt(set, DEV_SETTING, "getEnergyFeedback", null));
                socTarget = decInt(BydReflect.callInt(set, DEV_SETTING, "getSOCTarget", null));
                Integer pp = decInt(BydReflect.callInt(set, DEV_SETTING, "getPM25Power", null));
                if (pp != null) pmPow = Boolean.valueOf(pp.intValue() == 1);
            }

            // Tyre
            Object tyre = BydReflect.getDeviceInstance(c, DEV_TYRE);
            if (tyre != null) {
                fl = decInt(BydReflect.callInt(tyre, DEV_TYRE, "getTyrePressureValue", new Class<?>[]{int.class}, Integer.valueOf(1)));
                fr = decInt(BydReflect.callInt(tyre, DEV_TYRE, "getTyrePressureValue", new Class<?>[]{int.class}, Integer.valueOf(2)));
                rl = decInt(BydReflect.callInt(tyre, DEV_TYRE, "getTyrePressureValue", new Class<?>[]{int.class}, Integer.valueOf(3)));
                rr = decInt(BydReflect.callInt(tyre, DEV_TYRE, "getTyrePressureValue", new Class<?>[]{int.class}, Integer.valueOf(4)));
            }

            // PM2.5
            Object pm = BydReflect.getDeviceInstance(c, DEV_PM2P5);
            if (pm != null) {
                pmIn = decInt(BydReflect.callInt(pm, DEV_PM2P5, "getPM2p5Value", new Class<?>[]{int.class}, Integer.valueOf(0)));
                if (pmIn == null) pmIn = decInt(BydReflect.callInt(pm, DEV_PM2P5, "getPM2p5Value", null));
                pmOut = decInt(BydReflect.callInt(pm, DEV_PM2P5, "getPM2p5Value", new Class<?>[]{int.class}, Integer.valueOf(1)));
                pmLv = decInt(BydReflect.callInt(pm, DEV_PM2P5, "getPM2p5Level", null));
                Integer an = decInt(BydReflect.callInt(pm, DEV_PM2P5, "getPM2p5AnionState", null));
                if (an != null) anion = Boolean.valueOf(an.intValue() == 1);
            }

            // Light
            Object light = BydReflect.getDeviceInstance(c, DEV_LIGHT);
            if (light != null) {
                Integer dl = decInt(BydReflect.callInt(light, DEV_LIGHT, "getDayTimeLightState", null));
                if (dl != null) drl = Boolean.valueOf(dl.intValue() == 1);
                Integer ao = decInt(BydReflect.callInt(light, DEV_LIGHT, "getAmbientLightState", null));
                if (ao != null) ambOn = Boolean.valueOf(ao.intValue() == 1);
                ambBri = decInt(BydReflect.callInt(light, DEV_LIGHT, "getAmbientLightBrightness", null));
                Integer cl = decInt(BydReflect.callInt(light, DEV_LIGHT, "getReadingLightState", null));
                if (cl != null) cabLight = Boolean.valueOf(cl.intValue() == 1);
            }

            // Bodywork extended (trunk / side mirror fold)
            Object bodyExt = BydReflect.getDeviceInstance(c, DEV_BODYWORK);
            if (bodyExt != null) {
                Integer mf = decInt(BydReflect.callInt(bodyExt, DEV_BODYWORK, "getRearViewMirrorFoldState", null));
                if (mf != null) mirrorsFolded = Boolean.valueOf(mf.intValue() == 1);
            }
            if (doors[4] != null) trunkOpen = doors[4];

            // Engine
            Object eng = BydReflect.getDeviceInstance(c, DEV_ENGINE);
            if (eng != null) {
                Integer vs = decInt(BydReflect.callInt(eng, DEV_ENGINE, "getEngineVoiceSimulatorState", null));
                if (vs != null) voiceSim = Boolean.valueOf(vs.intValue() == 1);
                Double ep = BydReflect.callDouble(eng, DEV_ENGINE, "getEnginePower", null);
                if (ep != null) engPow = BydReflect.decodeFloat(ep.floatValue());
            }

            // DoorLock
            Object lock = BydReflect.getDeviceInstance(c, DEV_DOOR_LOCK);
            if (lock != null) {
                boolean any = false, all = true;
                for (int i = 0; i < 4; i++) {
                    Integer ls = decInt(BydReflect.callInt(lock, DEV_DOOR_LOCK, "getDoorLockStatus", new Class<?>[]{int.class}, Integer.valueOf(i)));
                    if (ls != null) {
                        boolean isL = ls.intValue() == 1;
                        locks[i] = Boolean.valueOf(isL);
                        any = true;
                        if (!isL) all = false;
                    }
                }
                if (any) allLocked = Boolean.valueOf(all);
            }

            // Best-effort read-only telemetry
            Object stat = BydReflect.getDeviceInstance(c, DEV_STATISTIC);
            if (stat != null) {
                totalOdo = decInt(BydReflect.callInt(stat, DEV_STATISTIC, "getTotalMileageValue", null));
                evOdo = decInt(BydReflect.callInt(stat, DEV_STATISTIC, "getEVMileageValue", null));
                hevOdo = decInt(BydReflect.callInt(stat, DEV_STATISTIC, "getHEVMileageValue", null));
                Double epct = BydReflect.callDouble(stat, DEV_STATISTIC, "getElecPercentageValue", null);
                if (epct != null) {
                    Float f = BydReflect.decodeFloat(epct.floatValue());
                    if (f != null && f.floatValue() >= 0f && f.floatValue() <= 100f) {
                        soc = Integer.valueOf(Math.round(f.floatValue()));
                    }
                }
                evRange = decInt(BydReflect.callInt(stat, DEV_STATISTIC, "getElecDrivingRangeValue", null));
                fuelRange = decInt(BydReflect.callInt(stat, DEV_STATISTIC, "getFuelDrivingRangeValue", null));
                soh = decInt(BydReflect.callInt(stat, DEV_STATISTIC, "getBatterySOH", null));
            }

            Object spd = BydReflect.getDeviceInstance(c, DEV_SPEED);
            if (spd != null) {
                Double sv = BydReflect.callDouble(spd, DEV_SPEED, "getCurrentSpeed", null);
                if (sv != null) speed = BydReflect.decodeFloat(sv.floatValue());
            }

            Object gb = BydReflect.getDeviceInstance(c, DEV_GEARBOX);
            if (gb != null) {
                Integer gt = decInt(BydReflect.callInt(gb, DEV_GEARBOX, "getGearboxAutoModeType", null));
                if (gt == null) gt = decInt(BydReflect.callInt(gb, DEV_GEARBOX, "getGearState", null));
                if (gt != null) gear = decodeGear(gt.intValue());
            }

            Object chg = BydReflect.getDeviceInstance(c, DEV_CHARGING);
            if (chg != null) {
                Integer cs = decInt(BydReflect.callInt(chg, DEV_CHARGING, "getChargingState", null));
                if (cs != null) charging = Boolean.valueOf(cs.intValue() == 1 || cs.intValue() == 2);
            }
        }

        int denied = 0;
        for (Map.Entry<String, BydReflect.DeviceStatus> e : BydReflect.snapshotStatuses().entrySet()) {
            if (e.getValue() != null && e.getValue().permissionDenied) denied++;
        }

        return new Snapshot(
            hw, false, trim, vin,
            soc, soh, evRange, fuelRange, totalOdo, evOdo, hevOdo, speed,
            gear, driveMode, v12, batPow, batCap, energyType, feedback, socTarget, charging,
            fl, fr, rl, rr,
            acOn, rearAcOn, acCtrl, acCycle, acWindMode, acWindLv, tL, tR, defF, defR, acVent,
            pmIn, pmOut, pmLv, anion, pmPow,
            dHeat, dVent, pHeat, pVent, stHeat,
            doors, locks, allLocked,
            null, null, null,
            drl, voiceSim, engPow,
            denied, System.currentTimeMillis(),
            ambOn, ambBri, ambColor, cabLight, trunkOpen, mirrorsFolded
        );
    }

    private static Integer readAcTemp(Object ac, int zone) {
        // BYD SDK 常见拼写为 getTemprature（少一个 e），同时兼容标准拼写
        Integer v = decInt(BydReflect.callInt(ac, DEV_AC, "getTemprature", new Class<?>[]{int.class}, Integer.valueOf(zone)));
        if (v == null) {
            v = decInt(BydReflect.callInt(ac, DEV_AC, "getAcTemperature", new Class<?>[]{int.class}, Integer.valueOf(zone)));
        }
        if (v == null) {
            v = decInt(BydReflect.callInt(ac, DEV_AC, "getTemperature", new Class<?>[]{int.class}, Integer.valueOf(zone)));
        }
        return v;
    }

    private static String decodeGear(int code) {
        switch (code) {
            case 1: return "P";
            case 2: return "R";
            case 3: return "N";
            case 4: return "D";
            default: return String.valueOf(code);
        }
    }

    private static Integer decInt(Integer raw) {
        return raw == null ? null : BydReflect.decodeInt(raw.intValue());
    }

    // ───────────────────────── 演示模式内部辅助 ─────────────────────────

    private static Snapshot buildDemoSnapshot(boolean hwDetected) {
        synchronized (LOCK) {
            BydHanDmiProfile.TrimSpec spec = BydHanDmiProfile.getSpec(DEMO.trim);
            int evRange = Math.max(0, Math.round(spec.wltcEvKm * (DEMO.socPct / 100.0f)));
            Boolean[] dOpen = new Boolean[6];
            for (int i = 0; i < 6; i++) dOpen[i] = Boolean.valueOf(DEMO.doorsOpen[i]);
            Boolean[] dLock = new Boolean[4];
            boolean allL = true;
            for (int i = 0; i < 4; i++) {
                dLock[i] = Boolean.valueOf(DEMO.doorsLocked[i]);
                if (!DEMO.doorsLocked[i]) allL = false;
            }
            return new Snapshot(
                hwDetected, true, DEMO.trim, DEMO.vin,
                Integer.valueOf(DEMO.socPct), Integer.valueOf(DEMO.sohPct),
                Integer.valueOf(evRange), Integer.valueOf(DEMO.fuelRangeKm),
                Integer.valueOf(DEMO.totalOdoKm), Integer.valueOf(DEMO.evOdoKm), Integer.valueOf(DEMO.hevOdoKm),
                Float.valueOf(DEMO.speedKmh), DEMO.gear, DEMO.driveMode,
                Float.valueOf(DEMO.voltage12V), Float.valueOf(DEMO.batteryPowerKw),
                Integer.valueOf((int) Math.round(spec.batteryKwh)), Integer.valueOf(2),
                Integer.valueOf(DEMO.energyFeedback), Integer.valueOf(DEMO.socTargetPct),
                Boolean.valueOf(DEMO.charging),
                Integer.valueOf(DEMO.tyreFlKpa), Integer.valueOf(DEMO.tyreFrKpa),
                Integer.valueOf(DEMO.tyreRlKpa), Integer.valueOf(DEMO.tyreRrKpa),
                Boolean.valueOf(DEMO.acOn), Boolean.valueOf(DEMO.rearAcOn),
                Integer.valueOf(DEMO.acControlMode), Integer.valueOf(DEMO.acCycleMode),
                Integer.valueOf(DEMO.acWindMode), Integer.valueOf(DEMO.acWindLevel),
                Integer.valueOf(DEMO.acTempLeftC), Integer.valueOf(DEMO.acTempRightC),
                Boolean.valueOf(DEMO.acDefrostFront), Boolean.valueOf(DEMO.acDefrostRear),
                Boolean.valueOf(DEMO.acVentilation),
                Integer.valueOf(DEMO.pm25In), Integer.valueOf(DEMO.pm25Out),
                Integer.valueOf(DEMO.pm25Level), Boolean.valueOf(DEMO.anionOn),
                Boolean.valueOf(DEMO.pm25PowerOn),
                Integer.valueOf(DEMO.driverHeat), Integer.valueOf(DEMO.driverVent),
                Integer.valueOf(DEMO.passHeat), Integer.valueOf(DEMO.passVent),
                Boolean.valueOf(DEMO.steeringHeat),
                dOpen, dLock, Boolean.valueOf(allL),
                Integer.valueOf(DEMO.windowState), Integer.valueOf(DEMO.sunroofPct),
                Integer.valueOf(DEMO.sunshadePct),
                Boolean.valueOf(DEMO.drlOn), Boolean.valueOf(DEMO.engineVoiceSimOn),
                Float.valueOf(DEMO.enginePowerKw),
                0, System.currentTimeMillis(),
                Boolean.valueOf(DEMO.ambientLightOn),
                Integer.valueOf(DEMO.ambientLightBrightness),
                DEMO.ambientLightColor,
                Boolean.valueOf(DEMO.cabinLightOn),
                Boolean.valueOf(DEMO.trunkOpen),
                Boolean.valueOf(DEMO.mirrorsFolded)
            );
        }
    }

    private static OpResult finishDemo(Context c, String msg) {
        if (c != null) persistDemoState(c);
        Snapshot s = buildDemoSnapshot(detect(c));
        lastSnapshot = s;
        if (c != null) saveSummary(c, s);
        notifyListeners(s);
        return OpResult.ok(msg);
    }

    private static void ensureDemoLoaded(Context c) {
        if (demoLoaded || c == null) return;
        demoLoaded = true;
        try {
            SharedPreferences p = c.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE);
            String raw = p.getString(PREF_DEMO_STATE, "");
            if (raw == null || raw.length() == 0) return;
            JSONObject o = new JSONObject(raw);
            synchronized (LOCK) {
                DEMO.trim = BydHanDmiProfile.normalizeTrim(o.optString("trim", DEMO.trim));
                DEMO.socPct = o.optInt("soc", DEMO.socPct);
                DEMO.driveMode = o.optString("mode", DEMO.driveMode);
                DEMO.energyFeedback = o.optInt("fb", DEMO.energyFeedback);
                DEMO.socTargetPct = o.optInt("socT", DEMO.socTargetPct);
                DEMO.acOn = o.optBoolean("acOn", DEMO.acOn);
                DEMO.rearAcOn = o.optBoolean("rearAc", DEMO.rearAcOn);
                DEMO.acCycleMode = o.optInt("cycle", DEMO.acCycleMode);
                DEMO.acWindLevel = o.optInt("wind", DEMO.acWindLevel);
                DEMO.acTempLeftC = o.optInt("tL", DEMO.acTempLeftC);
                DEMO.acTempRightC = o.optInt("tR", DEMO.acTempRightC);
                DEMO.acDefrostFront = o.optBoolean("defF", DEMO.acDefrostFront);
                DEMO.acDefrostRear = o.optBoolean("defR", DEMO.acDefrostRear);
                DEMO.anionOn = o.optBoolean("anion", DEMO.anionOn);
                DEMO.pm25PowerOn = o.optBoolean("pmPow", DEMO.pm25PowerOn);
                DEMO.driverHeat = o.optInt("dHeat", DEMO.driverHeat);
                DEMO.driverVent = o.optInt("dVent", DEMO.driverVent);
                DEMO.passHeat = o.optInt("pHeat", DEMO.passHeat);
                DEMO.passVent = o.optInt("pVent", DEMO.passVent);
                DEMO.steeringHeat = o.optBoolean("stHeat", DEMO.steeringHeat);
                DEMO.windowState = o.optInt("win", DEMO.windowState);
                DEMO.sunroofPct = o.optInt("roof", DEMO.sunroofPct);
                DEMO.sunshadePct = o.optInt("shade", DEMO.sunshadePct);
                DEMO.drlOn = o.optBoolean("drl", DEMO.drlOn);
                DEMO.engineVoiceSimOn = o.optBoolean("vsim", DEMO.engineVoiceSimOn);
                DEMO.ambientLightOn = o.optBoolean("ambOn", DEMO.ambientLightOn);
                DEMO.ambientLightBrightness = o.optInt("ambBri", DEMO.ambientLightBrightness);
                DEMO.ambientLightColor = o.optString("ambCol", DEMO.ambientLightColor);
                DEMO.cabinLightOn = o.optBoolean("cabLight", DEMO.cabinLightOn);
                DEMO.trunkOpen = o.optBoolean("trunk", DEMO.trunkOpen);
                DEMO.doorsOpen[4] = DEMO.trunkOpen;
                DEMO.mirrorsFolded = o.optBoolean("mirrorFold", DEMO.mirrorsFolded);
                JSONArray la = o.optJSONArray("locks");
                if (la != null && la.length() == 4) {
                    for (int i = 0; i < 4; i++) DEMO.doorsLocked[i] = la.optBoolean(i, true);
                }
            }
        } catch (Throwable ignored) { }
    }

    private static void persistDemoState(Context c) {
        try {
            JSONObject o = new JSONObject();
            synchronized (LOCK) {
                o.put("trim", DEMO.trim);
                o.put("soc", DEMO.socPct);
                o.put("mode", DEMO.driveMode);
                o.put("fb", DEMO.energyFeedback);
                o.put("socT", DEMO.socTargetPct);
                o.put("acOn", DEMO.acOn);
                o.put("rearAc", DEMO.rearAcOn);
                o.put("cycle", DEMO.acCycleMode);
                o.put("wind", DEMO.acWindLevel);
                o.put("tL", DEMO.acTempLeftC);
                o.put("tR", DEMO.acTempRightC);
                o.put("defF", DEMO.acDefrostFront);
                o.put("defR", DEMO.acDefrostRear);
                o.put("anion", DEMO.anionOn);
                o.put("pmPow", DEMO.pm25PowerOn);
                o.put("dHeat", DEMO.driverHeat);
                o.put("dVent", DEMO.driverVent);
                o.put("pHeat", DEMO.passHeat);
                o.put("pVent", DEMO.passVent);
                o.put("stHeat", DEMO.steeringHeat);
                o.put("win", DEMO.windowState);
                o.put("roof", DEMO.sunroofPct);
                o.put("shade", DEMO.sunshadePct);
                o.put("drl", DEMO.drlOn);
                o.put("vsim", DEMO.engineVoiceSimOn);
                o.put("ambOn", DEMO.ambientLightOn);
                o.put("ambBri", DEMO.ambientLightBrightness);
                o.put("ambCol", DEMO.ambientLightColor);
                o.put("cabLight", DEMO.cabinLightOn);
                o.put("trunk", DEMO.trunkOpen);
                o.put("mirrorFold", DEMO.mirrorsFolded);
                JSONArray la = new JSONArray();
                for (int i = 0; i < 4; i++) la.put(DEMO.doorsLocked[i]);
                o.put("locks", la);
            }
            SharedPreferences p = c.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE);
            p.edit().putString(PREF_DEMO_STATE, o.toString()).apply();
        } catch (Throwable ignored) { }
    }

    private static OpResult devUnavailable(String key, String label) {
        boolean denied = BydReflect.isPermissionDenied(key);
        String err = BydReflect.lastError(key);
        if (denied) {
            return OpResult.fail(label + "权限被拒绝，请在「DiLink 授权与向导」查看授权步骤", true);
        }
        return OpResult.fail(label + "不可用" + (err.length() > 0 ? "：" + err : "（非 BYD 环境可开启演示沙盒）"), false);
    }

    private static OpResult fromReflect(String key, boolean ok, String okMsg) {
        if (ok) return OpResult.ok(okMsg);
        boolean denied = BydReflect.isPermissionDenied(key);
        String err = BydReflect.lastError(key);
        if (denied) {
            return OpResult.fail("缺少权限：" + err, true);
        }
        return OpResult.fail("操作未生效" + (err.length() > 0 ? "：" + err : ""), false);
    }

    private static void notifyListeners(Snapshot s) {
        for (Listener l : LISTENERS) {
            try { l.onSnapshot(s); } catch (Throwable ignored) { }
        }
    }

    private static int clamp(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }
}
