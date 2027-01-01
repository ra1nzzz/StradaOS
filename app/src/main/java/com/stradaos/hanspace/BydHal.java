package com.stradaos.hanspace;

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

    public static final String PREF_FILE = HanPrefs.PREF_FILE;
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

    /** 座椅通风/加热 UI 档位 -> SDK 档位转换（引用 L0 BydHanDmiProfile 权威常量） */
    public static final int SEAT_OFF = BydHanDmiProfile.SEAT_OFF;
    public static final int SEAT_LOW = BydHanDmiProfile.SEAT_LOW;
    public static final int SEAT_HIGH = BydHanDmiProfile.SEAT_HIGH;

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

        // HanSpace 3.1 (BYDMate clean-room parity) 扩展字段（可空，向后兼容）
        public Integer fuelPct;
        public Float fuelTotalL;
        public Integer engineRpm;
        public Integer cellMaxMv;
        public Integer cellMinMv;
        public Integer batTempMaxC;
        public Integer batTempMinC;
        public Float remainKwh;
        public Integer sohEstPct;
        public Integer cabinTempC;
        public Integer outsideTempC;
        public Integer turnSignal; // 1=off, 2=left, 4=right, 6=hazard
        public boolean shizukuAutoserviceActive;

        public Snapshot withExtended(Integer fuelPct, Float fuelTotalL, Integer engineRpm,
                                     Integer cellMaxMv, Integer cellMinMv,
                                     Integer batTempMaxC, Integer batTempMinC,
                                     Float remainKwh, Integer sohEstPct,
                                     Integer cabinTempC, Integer outsideTempC,
                                     Integer turnSignal, boolean shizukuAutoserviceActive) {
            this.fuelPct = fuelPct;
            this.fuelTotalL = fuelTotalL;
            this.engineRpm = engineRpm;
            this.cellMaxMv = cellMaxMv;
            this.cellMinMv = cellMinMv;
            this.batTempMaxC = batTempMaxC;
            this.batTempMinC = batTempMinC;
            this.remainKwh = remainKwh;
            this.sohEstPct = sohEstPct;
            this.cabinTempC = cabinTempC;
            this.outsideTempC = outsideTempC;
            this.turnSignal = turnSignal;
            this.shizukuAutoserviceActive = shizukuAutoserviceActive;
            return this;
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
        int fuelPct = 68;
        float fuelTotalL = 214.6f;
        int engineRpm = 0;
        int cellMaxMv = 3318;
        int cellMinMv = 3307;
        int batTempMaxC = 28;
        int batTempMinC = 25;
        float remainKwh = 14.3f;
        int cabinTempC = 23;
        int outsideTempC = 24;
        int turnSignal = 1; // 1=off, 2=left, 4=right, 6=hazard
    }

    /** Downstream domain snapshot observer (inverts BydHal -> domain service dependency). */
    public interface SnapshotObserver {
        void onSnapshot(Context ctx, Snapshot snapshot);
    }

    private static final Object LOCK = new Object();
    private static final DemoState DEMO = new DemoState();
    private static final CopyOnWriteArrayList<Listener> LISTENERS = new CopyOnWriteArrayList<Listener>();
    private static final CopyOnWriteArrayList<SnapshotObserver> SNAPSHOT_OBSERVERS = new CopyOnWriteArrayList<SnapshotObserver>();
    private static volatile Boolean demoOverride = null;
    private static volatile Snapshot lastSnapshot = null;
    private static volatile boolean demoLoaded = false;

    public static void addSnapshotObserver(SnapshotObserver observer) {
        if (observer != null) {
            SNAPSHOT_OBSERVERS.addIfAbsent(observer);
        }
    }

    public static void removeSnapshotObserver(SnapshotObserver observer) {
        if (observer != null) SNAPSHOT_OBSERVERS.remove(observer);
    }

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
        }
        for (SnapshotObserver obs : SNAPSHOT_OBSERVERS) {
            try {
                obs.onSnapshot(c, s);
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

    private static final String[] FID_SYMS_AC_POWER = {"AC_POWER_STATE_SET", "AC_START_STATE_SET", "AC_POWER_SET"};
    private static final String[] FID_SYMS_AC_CTRL_MODE = {"AC_CTRL_MODE_SET"};
    private static final String[] FID_SYMS_AC_TEMP_MAIN = {"AC_TEMP_MAIN_SET", "AC_TEMPRATURE_MAIN_SET", "AC_DRIVER_TEMP_SET", "AC_TEMP_LEFT_SET"};
    private static final String[] FID_SYMS_AC_TEMP_DEPUTY = {"AC_TEMP_DEPUTY_SET", "AC_TEMPRATURE_DEPUTY_SET", "AC_PASSENGER_TEMP_SET", "AC_TEMP_RIGHT_SET"};
    private static final String[] FID_SYMS_AC_WIND_LEVEL = {"AC_WIND_LEVEL_SET"};
    private static final String[] FID_SYMS_AC_WIND_MODE = {"AC_WIND_MODE_SET"};
    private static final String[] FID_SYMS_AC_CYCLE_MODE = {"AC_CYCLE_MODE_SET"};
    private static final String[] FID_SYMS_AC_DEFROST_F = {"AC_DEFROST_FRONT_STATE_SET", "AC_DEFROST_STATE_FRONT_SET"};
    private static final String[] FID_SYMS_AC_DEFROST_R = {"AC_DEFROST_REAR_STATE_SET", "AC_DEFROST_STATE_REAR_SET"};
    private static final String[] FID_SYMS_AC_FLOW_ONLY = {"AC_VENTILATION_STATE_SET"};

    private static BydAutoServiceClient.WriteResult writeAcCandidateFids(Context c, String[] syms, int fallbackFid, int val, String label) {
        int[] cands = BydAutoServiceClient.resolveCandidateFids(syms, fallbackFid);
        BydAutoServiceClient.WriteResult last = null;
        for (int i = 0; i < cands.length; i++) {
            BydAutoServiceClient.WriteResult wr = BydAutoServiceClient.writeInt(
                c, BydAutoServiceClient.DEV_AC, cands[i], val, label);
            last = wr;
            if (wr.ok && wr.status > 0) return wr;
        }
        return last;
    }

    private static Integer readAcTempLive(Context c, int zone) {
        if (BydAutoServiceClient.isConnected()) {
            int readFid = zone == 2
                ? BydAutoServiceClient.resolveFid("AC_TEMP_DEPUTY", 0)
                : BydAutoServiceClient.resolveFid("AC_TEMP_MAIN", BydAutoServiceClient.FID_R_AC_TEMP);
            if (readFid != 0) {
                Integer v = BydAutoServiceClient.readInt(c, BydAutoServiceClient.DEV_AC, readFid);
                if (v != null && v.intValue() >= 15 && v.intValue() <= 35) return v;
            }
        }
        Object dev = BydReflect.getDeviceInstance(c, DEV_AC);
        if (dev != null) {
            Integer v = readAcTemp(dev, zone);
            if (v != null && v.intValue() >= 15 && v.intValue() <= 35) return v;
        }
        return null;
    }

    private static Boolean readAcPowerLive(Context c) {
        if (BydAutoServiceClient.isConnected()) {
            int readFid = BydAutoServiceClient.resolveFid("AC_POWER_STATE", BydAutoServiceClient.FID_R_AC_STATUS);
            Integer st = BydAutoServiceClient.readInt(c, BydAutoServiceClient.DEV_AC, readFid);
            if (st != null && (st.intValue() == 0 || st.intValue() == 1)) {
                return Boolean.valueOf(st.intValue() == 1);
            }
        }
        Object dev = BydReflect.getDeviceInstance(c, DEV_AC);
        if (dev != null) {
            Integer st = decInt(BydReflect.callInt(dev, DEV_AC, "getAcStartState", null));
            if (st != null && (st.intValue() == 0 || st.intValue() == 1)) {
                return Boolean.valueOf(st.intValue() == 1);
            }
        }
        return null;
    }

    private static void sleepQuiet(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException ignored) { }
    }

    public static OpResult setAcPower(Context c, boolean on) {
        String okMsg = on ? "空调已开启" : "空调已关闭";
        if (isDemoMode(c)) {
            synchronized (LOCK) { DEMO.acOn = on; }
            return finishDemo(c, okMsg + "（演示）");
        }
        if (BydAutoServiceClient.ensureConnected(c)) {
            BydAutoServiceClient.WriteResult wr = writeAcCandidateFids(
                c, FID_SYMS_AC_POWER, BydAutoServiceClient.FID_W_AC_POWER, on ? 1 : 0, okMsg + " (Shizuku)");
            if (wr != null && wr.ok && wr.status > 0) return OpResult.ok(wr.message);
            if (wr != null && wr.ok && wr.status == 0) {
                sleepQuiet(180L);
                Boolean cur = readAcPowerLive(c);
                if (cur != null && cur.booleanValue() == on) return OpResult.ok(wr.message);
            }
        }
        Object dev = BydReflect.getDeviceInstance(c, DEV_AC);
        if (dev == null) return devUnavailable(DEV_AC, "空调设备");
        boolean ok = BydReflect.callCommand(dev, DEV_AC, on ? "start" : "stop",
            new Class<?>[]{int.class}, Integer.valueOf(SOURCE_APP));
        if (!ok && !BydReflect.isPermissionDenied(DEV_AC)) {
            ok = BydReflect.callCommand(dev, DEV_AC, on ? "start" : "stop",
                new Class<?>[]{int.class}, Integer.valueOf(0));
        }
        return fromReflect(DEV_AC, ok, okMsg);
    }

    public static OpResult setRearAcPower(Context c, boolean on) {
        String okMsg = on ? "后排空调已开启" : "后排空调已关闭";
        if (isDemoMode(c)) {
            synchronized (LOCK) { DEMO.rearAcOn = on; }
            return finishDemo(c, okMsg + "（演示）");
        }
        Object dev = BydReflect.getDeviceInstance(c, DEV_AC);
        if (dev == null) return devUnavailable(DEV_AC, "空调设备");
        boolean ok = BydReflect.callCommand(dev, DEV_AC, on ? "startRearAc" : "stopRearAc",
            new Class<?>[]{int.class}, Integer.valueOf(SOURCE_APP));
        return fromReflect(DEV_AC, ok, okMsg);
    }

    public static OpResult setAcControlMode(Context c, int mode) {
        int m = mode == 0 ? 0 : 1;
        String okMsg = m == 0 ? "空调自动模式" : "空调手动模式";
        if (isDemoMode(c)) {
            synchronized (LOCK) { DEMO.acControlMode = m; }
            return finishDemo(c, (m == 0 ? "空调切至自动模式" : "空调切至手动模式") + "（演示）");
        }
        if (BydAutoServiceClient.ensureConnected(c)) {
            BydAutoServiceClient.WriteResult wr = writeAcCandidateFids(
                c, FID_SYMS_AC_CTRL_MODE, BydAutoServiceClient.FID_W_AC_CTRL_MODE, m, okMsg + " (Shizuku)");
            if (wr != null && wr.ok && wr.status > 0) return OpResult.ok(wr.message);
        }
        Object dev = BydReflect.getDeviceInstance(c, DEV_AC);
        if (dev == null) return devUnavailable(DEV_AC, "空调设备");
        boolean ok = BydReflect.callCommand(dev, DEV_AC, "setAcControlMode",
            new Class<?>[]{int.class, int.class}, Integer.valueOf(SOURCE_APP), Integer.valueOf(m));
        return fromReflect(DEV_AC, ok, okMsg);
    }

    public static OpResult setAcTemp(Context c, int zone, int tempC) {
        int t = clamp(tempC, BydHanDmiProfile.AC_MIN_TEMP_C, BydHanDmiProfile.AC_MAX_TEMP_C);
        int z = zone == 2 ? 2 : 1;
        String okMsg = (z == 2 ? "副驾温度 " : "主驾温度 ") + t + "°C";
        if (isDemoMode(c)) {
            synchronized (LOCK) {
                if (z == 2) DEMO.acTempRightC = t;
                else DEMO.acTempLeftC = t;
                DEMO.acOn = true;
            }
            return finishDemo(c, okMsg + "（演示）");
        }

        // On 2022 BYD Han DM-i DiLink 4.0:
        // 1) If AC is OFF, HVAC ECU often ignores temp writes until AC is powered ON.
        // 2) autoservice FIDs vary across DiLink 4.0 vs 5.0; status=0 means accepted no-op!
        //    Always try firmware-resolved BYDAutoFeatureIds FIDs first, verify live readback,
        //    fall back to BYDAutoAcDevice.setAcTemperature(...), and NEVER falsely claim OK.
        BydAutoServiceClient.WriteResult lastWr = null;
        if (BydAutoServiceClient.ensureConnected(c)) {
            Boolean powerNow = readAcPowerLive(c);
            if (Boolean.FALSE.equals(powerNow)) {
                writeAcCandidateFids(c, FID_SYMS_AC_POWER, BydAutoServiceClient.FID_W_AC_POWER, 1, "开启空调");
                sleepQuiet(180L);
            }
            String[] syms = (z == 2) ? FID_SYMS_AC_TEMP_DEPUTY : FID_SYMS_AC_TEMP_MAIN;
            int fallbackFid = (z == 2) ? BydAutoServiceClient.FID_W_AC_TEMP_DEPUTY : BydAutoServiceClient.FID_W_AC_TEMP_MAIN;
            int[] cands = BydAutoServiceClient.resolveCandidateFids(syms, fallbackFid);
            for (int i = 0; i < cands.length; i++) {
                BydAutoServiceClient.WriteResult wr = BydAutoServiceClient.writeInt(
                    c, BydAutoServiceClient.DEV_AC, cands[i], t, okMsg + " (Shizuku)");
                lastWr = wr;
                if (wr.ok) {
                    sleepQuiet(220L);
                    Integer after = readAcTempLive(c, z);
                    if (after != null && Math.abs(after.intValue() - t) <= 1) {
                        return OpResult.ok(okMsg + "（实测已生效）");
                    }
                    // If readback unavailable AND autoservice returned status > 0 (real action, not 0 no-op), accept.
                    if (after == null && wr.status > 0) {
                        return OpResult.ok(wr.message);
                    }
                }
            }
        }

        // Path B: BYDAutoAcDevice reflection (works directly on DiLink 4.0 firmwares with AC permission).
        Object dev = BydReflect.getDeviceInstance(c, DEV_AC);
        if (dev != null) {
            boolean ok = BydReflect.callCommand(dev, DEV_AC, "setAcTemperature",
                new Class<?>[]{int.class, int.class, int.class, int.class},
                Integer.valueOf(z), Integer.valueOf(t), Integer.valueOf(SOURCE_APP), Integer.valueOf(1));
            if (!ok && z == 1 && !BydReflect.isPermissionDenied(DEV_AC)) {
                // Some Han DM-i builds accept AREA_MAIN_DEPUTY = 0 when dual-zone sync is active.
                ok = BydReflect.callCommand(dev, DEV_AC, "setAcTemperature",
                    new Class<?>[]{int.class, int.class, int.class, int.class},
                    Integer.valueOf(0), Integer.valueOf(t), Integer.valueOf(SOURCE_APP), Integer.valueOf(1));
            }
            if (ok) {
                sleepQuiet(200L);
                Integer after = readAcTempLive(c, z);
                if (after == null || Math.abs(after.intValue() - t) <= 1) {
                    return OpResult.ok(okMsg);
                }
            }
        }

        // Honest failure reporting: explain clearly if autoservice accepted no-op (status=0) or readback stayed unchanged.
        Integer curTemp = readAcTempLive(c, z);
        if (curTemp != null && Math.abs(curTemp.intValue() - t) <= 1) {
            return OpResult.ok(okMsg);
        }
        if (lastWr != null) {
            String detail = "空调调温未生效（目标 " + t + "°C"
                + (curTemp != null ? ("，车机当前仍为 " + curTemp + "°C") : "")
                + "，fid=" + lastWr.usedFid + " status=" + lastWr.status + "）";
            return OpResult.fail(detail, false);
        }
        if (dev == null) return devUnavailable(DEV_AC, "空调设备");
        return fromReflect(DEV_AC, false, okMsg);
    }

    public static OpResult setAcWindLevel(Context c, int level) {
        int lv = clamp(level, BydHanDmiProfile.AC_MIN_WIND, BydHanDmiProfile.AC_MAX_WIND);
        String okMsg = "风量 " + lv + " 档";
        if (isDemoMode(c)) {
            synchronized (LOCK) {
                DEMO.acWindLevel = lv;
                DEMO.acControlMode = 1;
                DEMO.acOn = true;
            }
            return finishDemo(c, okMsg + "（演示）");
        }
        if (BydAutoServiceClient.ensureConnected(c)) {
            BydAutoServiceClient.WriteResult wr = writeAcCandidateFids(
                c, FID_SYMS_AC_WIND_LEVEL, BydAutoServiceClient.FID_W_AC_WIND_LEVEL, lv, okMsg + " (Shizuku)");
            if (wr != null && wr.ok && wr.status > 0) return OpResult.ok(wr.message);
        }
        Object dev = BydReflect.getDeviceInstance(c, DEV_AC);
        if (dev == null) return devUnavailable(DEV_AC, "空调设备");
        boolean ok = BydReflect.callCommand(dev, DEV_AC, "setAcWindLevel",
            new Class<?>[]{int.class, int.class}, Integer.valueOf(SOURCE_APP), Integer.valueOf(lv));
        return fromReflect(DEV_AC, ok, okMsg);
    }

    public static OpResult setAcWindMode(Context c, int mode) {
        int m = clamp(mode, 1, 5);
        if (isDemoMode(c)) {
            synchronized (LOCK) { DEMO.acWindMode = m; }
            return finishDemo(c, "吹风模式已切换（演示）");
        }
        if (BydAutoServiceClient.ensureConnected(c)) {
            BydAutoServiceClient.WriteResult wr = writeAcCandidateFids(
                c, FID_SYMS_AC_WIND_MODE, BydAutoServiceClient.FID_W_AC_WIND_MODE, m, "吹风模式已切换 (Shizuku)");
            if (wr != null && wr.ok && wr.status > 0) return OpResult.ok(wr.message);
        }
        Object dev = BydReflect.getDeviceInstance(c, DEV_AC);
        if (dev == null) return devUnavailable(DEV_AC, "空调设备");
        boolean ok = BydReflect.callCommand(dev, DEV_AC, "setAcWindMode",
            new Class<?>[]{int.class, int.class}, Integer.valueOf(SOURCE_APP), Integer.valueOf(m));
        return fromReflect(DEV_AC, ok, "吹风模式已切换");
    }

    public static OpResult setAcCycle(Context c, boolean recirculate) {
        int mode = recirculate ? 1 : 0;
        String okMsg = recirculate ? "已切换内循环" : "已切换外循环";
        if (isDemoMode(c)) {
            synchronized (LOCK) { DEMO.acCycleMode = mode; }
            return finishDemo(c, okMsg + "（演示）");
        }
        if (BydAutoServiceClient.ensureConnected(c)) {
            BydAutoServiceClient.WriteResult wr = writeAcCandidateFids(
                c, FID_SYMS_AC_CYCLE_MODE, BydAutoServiceClient.FID_W_AC_CYCLE_MODE, mode, okMsg + " (Shizuku)");
            if (wr != null && wr.ok && wr.status > 0) return OpResult.ok(wr.message);
        }
        Object dev = BydReflect.getDeviceInstance(c, DEV_AC);
        if (dev == null) return devUnavailable(DEV_AC, "空调设备");
        boolean ok = BydReflect.callCommand(dev, DEV_AC, "setAcCycleMode",
            new Class<?>[]{int.class, int.class}, Integer.valueOf(SOURCE_APP), Integer.valueOf(mode));
        return fromReflect(DEV_AC, ok, okMsg);
    }

    public static OpResult setAcDefrost(Context c, boolean front, boolean on) {
        int area = front ? 1 : 2;
        int state = on ? 1 : 0;
        String okMsg = (front ? "前除霜" : "后除霜") + (on ? "已开启" : "已关闭");
        if (isDemoMode(c)) {
            synchronized (LOCK) {
                if (front) DEMO.acDefrostFront = on;
                else DEMO.acDefrostRear = on;
            }
            return finishDemo(c, okMsg + "（演示）");
        }
        if (BydAutoServiceClient.ensureConnected(c)) {
            String[] syms = front ? FID_SYMS_AC_DEFROST_F : FID_SYMS_AC_DEFROST_R;
            int fid = front ? BydAutoServiceClient.FID_W_AC_DEFROST_FRONT : BydAutoServiceClient.FID_W_AC_DEFROST_REAR;
            BydAutoServiceClient.WriteResult wr = writeAcCandidateFids(c, syms, fid, state, okMsg + " (Shizuku)");
            if (wr != null && wr.ok && wr.status > 0) return OpResult.ok(wr.message);
        }
        Object dev = BydReflect.getDeviceInstance(c, DEV_AC);
        if (dev == null) return devUnavailable(DEV_AC, "空调设备");
        boolean ok = BydReflect.callCommand(dev, DEV_AC, "setAcDefrostState",
            new Class<?>[]{int.class, int.class, int.class},
            Integer.valueOf(SOURCE_APP), Integer.valueOf(area), Integer.valueOf(state));
        return fromReflect(DEV_AC, ok, okMsg);
    }

    public static OpResult setAcVentilation(Context c, boolean on) {
        String okMsg = on ? "空调通风已开启" : "空调通风已关闭";
        if (isDemoMode(c)) {
            synchronized (LOCK) { DEMO.acVentilation = on; }
            return finishDemo(c, okMsg + "（演示）");
        }
        if (BydAutoServiceClient.ensureConnected(c)) {
            BydAutoServiceClient.WriteResult wr = writeAcCandidateFids(
                c, FID_SYMS_AC_FLOW_ONLY, BydAutoServiceClient.FID_W_AC_FLOW_ONLY, on ? 1 : 0, okMsg + " (Shizuku)");
            if (wr != null && wr.ok && wr.status > 0) return OpResult.ok(wr.message);
        }
        Object dev = BydReflect.getDeviceInstance(c, DEV_AC);
        if (dev == null) return devUnavailable(DEV_AC, "空调设备");
        boolean ok = BydReflect.callCommand(dev, DEV_AC, "setAcVentilationState",
            new Class<?>[]{int.class, int.class}, Integer.valueOf(SOURCE_APP), Integer.valueOf(on ? 1 : 0));
        return fromReflect(DEV_AC, ok, okMsg);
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
        if (BydAutoServiceClient.ensureConnected(c)) {
            int fid;
            if (s == 1) fid = heating ? BydAutoServiceClient.FID_W_SEAT_HEAT_D : BydAutoServiceClient.FID_W_SEAT_VENT_D;
            else fid = heating ? BydAutoServiceClient.FID_W_SEAT_HEAT_P : BydAutoServiceClient.FID_W_SEAT_VENT_P;
            int val = BydAutoServiceClient.seatUiToAutoserviceVal(lv);
            BydAutoServiceClient.WriteResult wr = BydAutoServiceClient.writeInt(
                c, BydAutoServiceClient.DEV_BODYWORK, fid, val, label + " (Shizuku)");
            if (wr.ok) return OpResult.ok(wr.message);
        }
        Object dev = BydReflect.getDeviceInstance(c, DEV_SETTING);
        if (dev == null) return devUnavailable(DEV_SETTING, "车辆设置");
        int sdkLv = uiToSdkSeatLevel(lv);
        String method = heating ? "setSeatHeatingState" : "setSeatVentilatingState";
        boolean ok = BydReflect.callCommand(dev, DEV_SETTING, method,
            new Class<?>[]{int.class, int.class}, Integer.valueOf(s), Integer.valueOf(sdkLv));
        if (ok && lv > 0) {
            String oppMethod = heating ? "setSeatVentilatingState" : "setSeatHeatingState";
            BydReflect.callCommand(dev, DEV_SETTING, oppMethod,
                new Class<?>[]{int.class, int.class}, Integer.valueOf(s), Integer.valueOf(uiToSdkSeatLevel(SEAT_OFF)));
        }
        return fromReflect(DEV_SETTING, ok, label);
    }

    public static OpResult setSteeringHeat(Context c, boolean on) {
        String okMsg = on ? "方向盘加热已开启" : "方向盘加热已关闭";
        if (isDemoMode(c)) {
            synchronized (LOCK) { DEMO.steeringHeat = on; }
            return finishDemo(c, okMsg + "（演示）");
        }
        if (BydAutoServiceClient.ensureConnected(c)) {
            BydAutoServiceClient.WriteResult wr = BydAutoServiceClient.writeInt(
                c, BydAutoServiceClient.DEV_AC, BydAutoServiceClient.FID_W_STEERING_HEAT, on ? 2 : 1, okMsg + " (Shizuku)");
            if (wr.ok) return OpResult.ok(wr.message);
        }
        Object dev = BydReflect.getDeviceInstance(c, DEV_SETTING);
        if (dev == null) return devUnavailable(DEV_SETTING, "车辆设置");
        boolean ok = BydReflect.callCommand(dev, DEV_SETTING, "setSteeringWheelHeatingState",
            new Class<?>[]{int.class}, Integer.valueOf(on ? 1 : 0));
        return fromReflect(DEV_SETTING, ok, okMsg);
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
            anyOk |= BydReflect.callCommand(setting, DEV_SETTING, "setPM25Power",
                new Class<?>[]{int.class}, Integer.valueOf(on ? 1 : 0));
        }
        Object pm = BydReflect.getDeviceInstance(c, DEV_PM2P5);
        if (pm != null) {
            anyOk |= BydReflect.callCommand(pm, DEV_PM2P5, "setPM2p5AnionDetectState",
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
        if (BydAutoServiceClient.ensureConnected(c)) {
            int val = a == WIN_CLOSE ? 2 : a == WIN_VENT ? 5 : 1;
            int[] fids = {
                BydAutoServiceClient.FID_W_WIN_FL, BydAutoServiceClient.FID_W_WIN_FR,
                BydAutoServiceClient.FID_W_WIN_RL, BydAutoServiceClient.FID_W_WIN_RR
            };
            boolean any = false;
            for (int i = 0; i < fids.length; i++) {
                BydAutoServiceClient.WriteResult wr = BydAutoServiceClient.writeInt(
                    c, BydAutoServiceClient.DEV_BODYWORK, fids[i], val, msg);
                if (wr.ok) any = true;
            }
            if (any) return OpResult.ok(msg + " (Shizuku)");
        }
        Object dev = BydReflect.getDeviceInstance(c, DEV_BODYWORK);
        if (dev == null) return devUnavailable(DEV_BODYWORK, "车身控制");
        boolean ok = BydReflect.callCommand(dev, DEV_BODYWORK, "setAllWindowState",
            new Class<?>[]{int.class}, Integer.valueOf(a));
        if (!ok && !BydReflect.isPermissionDenied(DEV_BODYWORK)) {
            ok = BydReflect.callCommand(dev, DEV_BODYWORK, "setBodyWindowCtrlState",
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
        if (BydAutoServiceClient.ensureConnected(c)) {
            int cmd = p <= 0 ? 2 : p <= 20 ? 5 : p <= 60 ? 3 : 1;
            BydAutoServiceClient.WriteResult wr = BydAutoServiceClient.writeInt(
                c, BydAutoServiceClient.DEV_BODYWORK, BydAutoServiceClient.FID_W_SUNROOF, cmd, "天窗开度 " + p + "% (Shizuku)");
            if (wr.ok) return OpResult.ok(wr.message);
        }
        Object dev = BydReflect.getDeviceInstance(c, DEV_BODYWORK);
        if (dev == null) return devUnavailable(DEV_BODYWORK, "车身控制");
        boolean ok = BydReflect.callCommand(dev, DEV_BODYWORK, "voiceCtlMoonRoof",
            new Class<?>[]{int.class}, Integer.valueOf(p));
        return fromReflect(DEV_BODYWORK, ok, "天窗开度 " + p + "%");
    }

    public static OpResult setSunshade(Context c, int pct) {
        int p = clamp(pct, 0, 100);
        if (isDemoMode(c)) {
            synchronized (LOCK) { DEMO.sunshadePct = p; }
            return finishDemo(c, "遮阳帘开度 " + p + "%（演示）");
        }
        if (BydAutoServiceClient.ensureConnected(c)) {
            int cmd = p <= 0 ? 2 : p <= 60 ? 3 : 1;
            BydAutoServiceClient.WriteResult wr = BydAutoServiceClient.writeInt(
                c, BydAutoServiceClient.DEV_BODYWORK, BydAutoServiceClient.FID_W_SUNSHADE, cmd, "遮阳帘开度 " + p + "% (Shizuku)");
            if (wr.ok) return OpResult.ok(wr.message);
        }
        Object dev = BydReflect.getDeviceInstance(c, DEV_BODYWORK);
        if (dev == null) return devUnavailable(DEV_BODYWORK, "车身控制");
        boolean ok = BydReflect.callCommand(dev, DEV_BODYWORK, "setSunshadeState",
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
        if (BydAutoServiceClient.ensureConnected(c)) {
            BydAutoServiceClient.WriteResult wr = BydAutoServiceClient.writeInt(
                c, BydAutoServiceClient.DEV_BODYWORK, BydAutoServiceClient.FID_W_DOOR_LOCK, lock ? 2 : 1, msg + " (Shizuku)");
            if (wr.ok) return OpResult.ok(wr.message);
        }
        Object dev = BydReflect.getDeviceInstance(c, DEV_DOOR_LOCK);
        if (dev == null) return devUnavailable(DEV_DOOR_LOCK, "门锁控制");
        boolean ok = BydReflect.callVoid(dev, DEV_DOOR_LOCK, "postEvent",
            new Class<?>[]{int.class, int.class, int.class, Object.class},
            Integer.valueOf(1), Integer.valueOf(0), Integer.valueOf(lock ? 1 : 0), null);
        return fromReflect(DEV_DOOR_LOCK, ok, msg);
    }

    public static OpResult setDrl(Context c, boolean on) {
        String okMsg = on ? "日行灯已开启" : "日行灯已关闭";
        if (isDemoMode(c)) {
            synchronized (LOCK) { DEMO.drlOn = on; }
            return finishDemo(c, okMsg + "（演示）");
        }
        if (BydAutoServiceClient.ensureConnected(c)) {
            BydAutoServiceClient.WriteResult wr = BydAutoServiceClient.writeInt(
                c, BydAutoServiceClient.DEV_LIGHT, BydAutoServiceClient.FID_W_DRL, on ? 1 : 2, okMsg + " (Shizuku)");
            if (wr.ok) return OpResult.ok(wr.message);
        }
        Object dev = BydReflect.getDeviceInstance(c, DEV_LIGHT);
        if (dev == null) return devUnavailable(DEV_LIGHT, "灯光控制");
        boolean ok = BydReflect.callCommand(dev, DEV_LIGHT, "setDayTimeLightState",
            new Class<?>[]{int.class}, Integer.valueOf(on ? 1 : 0));
        return fromReflect(DEV_LIGHT, ok, okMsg);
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
        if (BydAutoServiceClient.ensureConnected(c)) {
            boolean anySh = false;
            if (on != null) {
                anySh |= BydAutoServiceClient.writeInt(c, BydAutoServiceClient.DEV_SETTING,
                    BydAutoServiceClient.FID_W_AMBIENT_LIGHT, on.booleanValue() ? 5 : 1, "氛围灯已更新 (Shizuku)").ok;
            }
            if (bright != null && (on == null || on.booleanValue())) {
                int lv = Math.max(1, Math.min(4, Math.round(bright.intValue() / 25.0f))) + 1;
                anySh |= BydAutoServiceClient.writeInt(c, BydAutoServiceClient.DEV_SETTING,
                    BydAutoServiceClient.FID_W_AMBIENT_LIGHT, lv, "氛围灯亮度已调整 (Shizuku)").ok;
            }
            if (anySh) return OpResult.ok("氛围灯设置已下发 (Shizuku)");
        }
        Object dev = BydReflect.getDeviceInstance(c, DEV_LIGHT);
        if (dev == null) return devUnavailable(DEV_LIGHT, "氛围灯控制");
        boolean ok = false;
        if (on != null) {
            ok |= BydReflect.callCommand(dev, DEV_LIGHT, "setAmbientLightState",
                new Class<?>[]{int.class}, Integer.valueOf(on.booleanValue() ? 1 : 0));
        }
        if (bright != null) {
            ok |= BydReflect.callCommand(dev, DEV_LIGHT, "setAmbientLightBrightness",
                new Class<?>[]{int.class}, bright);
        }
        if (color != null) {
            ok |= BydReflect.callCommand(dev, DEV_LIGHT, "setAmbientLightColor",
                new Class<?>[]{int.class}, Integer.valueOf(ambientColorIndex(color)));
        }
        return fromReflect(DEV_LIGHT, ok, "氛围灯设置已下发");
    }

    public static OpResult setCabinLight(Context c, boolean on) {
        String okMsg = on ? "车内阅读灯已开启" : "车内阅读灯已关闭";
        if (isDemoMode(c)) {
            synchronized (LOCK) { DEMO.cabinLightOn = on; }
            return finishDemo(c, okMsg + "（演示）");
        }
        if (BydAutoServiceClient.ensureConnected(c)) {
            BydAutoServiceClient.WriteResult wr = BydAutoServiceClient.writeInt(
                c, BydAutoServiceClient.DEV_SETTING, BydAutoServiceClient.FID_W_CABIN_LIGHT, on ? 2 : 1, okMsg + " (Shizuku)");
            if (wr.ok) return OpResult.ok(wr.message);
        }
        Object dev = BydReflect.getDeviceInstance(c, DEV_LIGHT);
        if (dev == null) return devUnavailable(DEV_LIGHT, "阅读灯控制");
        boolean ok = BydReflect.callCommand(dev, DEV_LIGHT, "setReadingLightState",
            new Class<?>[]{int.class}, Integer.valueOf(on ? 1 : 0));
        return fromReflect(DEV_LIGHT, ok, okMsg);
    }

    public static OpResult setTrunk(Context c, boolean open) {
        String okMsg = open ? "后备箱开启指令已发送" : "后备箱关闭指令已发送";
        if (isDemoMode(c)) {
            synchronized (LOCK) {
                DEMO.trunkOpen = open;
                DEMO.doorsOpen[4] = open;
            }
            return finishDemo(c, (open ? "后备箱已开启" : "后备箱已关闭") + "（演示）");
        }
        if (BydAutoServiceClient.ensureConnected(c)) {
            BydAutoServiceClient.WriteResult wr = BydAutoServiceClient.writeInt(
                c, BydAutoServiceClient.DEV_BODYWORK, BydAutoServiceClient.FID_W_TRUNK, open ? 1 : 3, okMsg + " (Shizuku)");
            if (wr.ok) return OpResult.ok(wr.message);
        }
        Object dev = BydReflect.getDeviceInstance(c, DEV_BODYWORK);
        if (dev == null) return devUnavailable(DEV_BODYWORK, "后备箱控制");
        boolean ok = BydReflect.callCommand(dev, DEV_BODYWORK, "setTrunkState",
            new Class<?>[]{int.class}, Integer.valueOf(open ? 1 : 0));
        if (!ok && !BydReflect.isPermissionDenied(DEV_BODYWORK)) {
            ok = BydReflect.callCommand(dev, DEV_BODYWORK, "setDoorState",
                new Class<?>[]{int.class, int.class}, Integer.valueOf(5), Integer.valueOf(open ? 1 : 0));
        }
        return fromReflect(DEV_BODYWORK, ok, okMsg);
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
        Integer fuelPct = null, engineRpm = null, cellMaxMv = null, cellMinMv = null;
        Integer batTempMaxC = null, batTempMinC = null, sohEstPct = null;
        Integer cabinTempC = null, outsideTempC = null, turnSignal = null;
        Integer windowState = null, sunroofPct = null, sunshadePct = null;
        Float fuelTotalL = null, remainKwh = null;
        boolean shizukuAuto = false;

        if (c != null) {
            // ── Path A: Shizuku UID 2000 autoservice batch read (primary on DiLink 4.0) ──
            if (BydShizukuBridge.isReady(c)) {
                BydAutoServiceClient.BatchData bd = BydAutoServiceClient.readBatch(c);
                if (bd != null) {
                    shizukuAuto = true;
                    Float sPct = bd.validFloatBits(0);
                    if (sPct != null && sPct.floatValue() >= 0f && sPct.floatValue() <= 100f) {
                        soc = Integer.valueOf(Math.round(sPct.floatValue()));
                    }
                    Float spF = bd.validFloatBits(1);
                    if (spF != null && spF.floatValue() >= 0f && spF.floatValue() <= 260f) speed = spF;
                    Integer odoRaw = bd.validInt(2);
                    if (odoRaw != null && odoRaw.intValue() > 0 && odoRaw.intValue() < 20000000) {
                        totalOdo = Integer.valueOf(Math.round(odoRaw.intValue() * 0.1f));
                    }
                    Integer pKw = bd.validInt(3);
                    if (pKw != null && pKw.intValue() >= -300 && pKw.intValue() <= 500) batPow = Float.valueOf(pKw.intValue());
                    Float remK = bd.validFloatBits(4);
                    if (remK != null && remK.floatValue() >= 0f && remK.floatValue() <= 200f) remainKwh = remK;
                    Float v12f = bd.validFloatBits(5);
                    if (v12f != null && v12f.floatValue() > 5f && v12f.floatValue() < 20f) v12 = v12f;
                    Integer cMax = bd.validInt(6);
                    if (cMax != null && cMax.intValue() > 1500 && cMax.intValue() < 5000) cellMaxMv = cMax;
                    Integer cMin = bd.validInt(7);
                    if (cMin != null && cMin.intValue() > 1500 && cMin.intValue() < 5000) cellMinMv = cMin;
                    batTempMaxC = bd.validBatTempC(8);
                    batTempMinC = bd.validBatTempC(9);
                    Integer gCode = bd.validInt(10);
                    if (gCode != null && gCode.intValue() >= 1 && gCode.intValue() <= 4) gear = decodeGear(gCode.intValue());
                    Integer bmsSt = bd.validInt(11);
                    if (bmsSt != null) charging = Boolean.valueOf(bmsSt.intValue() == 1);
                    Integer acSt = bd.validInt(12);
                    if (acSt != null) acOn = Boolean.valueOf(acSt.intValue() == 1);
                    Integer acT = bd.validInt(13);
                    if (acT != null && acT.intValue() >= 16 && acT.intValue() <= 33) tL = acT;
                    Integer fanL = bd.validInt(14);
                    if (fanL != null && fanL.intValue() >= 0 && fanL.intValue() <= 7) acWindLv = fanL;
                    Integer circ = bd.validInt(15);
                    if (circ != null && (circ.intValue() == 0 || circ.intValue() == 1)) acCycle = circ;
                    Integer cMode = bd.validInt(16);
                    if (cMode != null && (cMode.intValue() == 0 || cMode.intValue() == 1)) acCtrl = cMode;
                    Integer inT = bd.validInt(17);
                    if (inT != null && inT.intValue() >= -40 && inT.intValue() <= 80) cabinTempC = inT;
                    Integer outT = bd.validInt(18);
                    if (outT != null && outT.intValue() >= -40 && outT.intValue() <= 60) outsideTempC = outT;
                    Integer defFv = bd.validInt(19);
                    if (defFv != null) defF = Boolean.valueOf(defFv.intValue() == 1);
                    acWindMode = bd.validInt(20);
                    Integer tFl = bd.validInt(21), tFr = bd.validInt(22), tRl = bd.validInt(23), tRr = bd.validInt(24);
                    if (tFl != null && tFl.intValue() >= 100 && tFl.intValue() <= 600) fl = tFl;
                    if (tFr != null && tFr.intValue() >= 100 && tFr.intValue() <= 600) fr = tFr;
                    if (tRl != null && tRl.intValue() >= 100 && tRl.intValue() <= 600) rl = tRl;
                    if (tRr != null && tRr.intValue() >= 100 && tRr.intValue() <= 600) rr = tRr;
                    Integer ts = bd.validInt(25);
                    if (ts != null) turnSignal = ts;
                    Integer drlRaw = bd.validInt(26);
                    if (drlRaw != null) drl = Boolean.valueOf(drlRaw.intValue() == 1);
                    for (int i = 0; i < 4; i++) {
                        Integer dv = bd.validInt(27 + i);
                        if (dv != null) doors[i] = Boolean.valueOf(dv.intValue() == 1);
                    }
                    Integer trk = bd.validInt(31);
                    if (trk != null) { doors[4] = Boolean.valueOf(trk.intValue() == 1); trunkOpen = doors[4]; }
                    Integer hd = bd.validInt(32);
                    if (hd != null) doors[5] = Boolean.valueOf(hd.intValue() == 1);
                    Integer shD = bd.validInt(34), svD = bd.validInt(35), shP = bd.validInt(36), svP = bd.validInt(37);
                    if (shD != null) dHeat = Integer.valueOf(BydAutoServiceClient.seatRawToUiLevel(shD.intValue()));
                    else { Integer v = bd.validInt(47); if (v != null) dHeat = Integer.valueOf(sdkToUiSeatLevel(v.intValue())); }
                    if (svD != null) dVent = Integer.valueOf(BydAutoServiceClient.seatRawToUiLevel(svD.intValue()));
                    else { Integer v = bd.validInt(48); if (v != null) dVent = Integer.valueOf(sdkToUiSeatLevel(v.intValue())); }
                    if (shP != null) pHeat = Integer.valueOf(BydAutoServiceClient.seatRawToUiLevel(shP.intValue()));
                    else { Integer v = bd.validInt(49); if (v != null) pHeat = Integer.valueOf(sdkToUiSeatLevel(v.intValue())); }
                    if (svP != null) pVent = Integer.valueOf(BydAutoServiceClient.seatRawToUiLevel(svP.intValue()));
                    else { Integer v = bd.validInt(50); if (v != null) pVent = Integer.valueOf(sdkToUiSeatLevel(v.intValue())); }
                    Integer acTR = bd.validInt(45);
                    if (acTR != null && acTR.intValue() >= 16 && acTR.intValue() <= 33) tR = acTR;
                    Integer rearAc = bd.validInt(46);
                    if (rearAc != null && (rearAc.intValue() == 0 || rearAc.intValue() == 1)) {
                        rearAcOn = Boolean.valueOf(rearAc.intValue() == 1);
                    }
                    Integer stH = bd.validInt(51);
                    if (stH != null) stHeat = Boolean.valueOf(stH.intValue() == 2);
                    Integer roofRaw = bd.validInt(33);
                    if (roofRaw == null) roofRaw = bd.validInt(53);
                    if (roofRaw != null && roofRaw.intValue() >= 0 && roofRaw.intValue() <= 100) {
                        sunroofPct = roofRaw;
                    }
                    Integer shadeRaw = bd.validInt(52);
                    if (shadeRaw != null && shadeRaw.intValue() >= 0 && shadeRaw.intValue() <= 100) {
                        sunshadePct = shadeRaw;
                    }
                    Integer winFl = bd.validInt(54);
                    if (winFl != null && winFl.intValue() >= 0 && winFl.intValue() <= 100) {
                        windowState = Integer.valueOf(winFl.intValue() == 0 ? WIN_CLOSE : (winFl.intValue() <= 20 ? WIN_VENT : WIN_OPEN));
                    }
                    Integer lockFl = bd.validInt(55);
                    if (lockFl != null && (lockFl.intValue() == 1 || lockFl.intValue() == 2)) {
                        boolean isLocked = (lockFl.intValue() == 2);
                        for (int i = 0; i < 4; i++) locks[i] = Boolean.valueOf(isLocked);
                        allLocked = Boolean.valueOf(isLocked);
                    }
                    if (speed == null && "P".equals(gear)) {
                        speed = Float.valueOf(0f);
                    }
                    fuelPct = bd.validPercent(38);
                    fuelRange = bd.validRangeKm(39);
                    Float ft = bd.validFloatBits(40);
                    if (ft != null && ft.floatValue() >= 0f && ft.floatValue() < 100000f) fuelTotalL = ft;
                    Integer mHev = bd.validInt(41), mEv = bd.validInt(42);
                    if (mHev != null && mHev.intValue() >= 0 && mHev.intValue() < 1000000) hevOdo = mHev;
                    if (mEv != null && mEv.intValue() >= 0 && mEv.intValue() < 1000000) evOdo = mEv;
                    evRange = bd.validRangeKm(43);
                    Integer rpm = bd.validInt(44);
                    if (rpm != null && rpm.intValue() >= 0 && rpm.intValue() < 8000) engineRpm = rpm;
                    if (remainKwh != null && soc != null && soc.intValue() >= 15) {
                        BydHanDmiProfile.TrimSpec sp = BydHanDmiProfile.getSpec(trim);
                        if (sp != null && sp.batteryKwh > 1.0) {
                            double est = (remainKwh.floatValue() / (soc.intValue() / 100.0)) / sp.batteryKwh * 100.0;
                            if (est >= 50.0 && est <= 105.0) sohEstPct = Integer.valueOf(Math.min(100, (int) Math.round(est)));
                        }
                    }
                    if (fuelPct != null && driveMode == null) {
                        driveMode = (engineRpm != null && engineRpm.intValue() > 400) ? "HEV" : "EV";
                    }
                }
            }

            // ── Path B: BYDAuto*Device reflection fallback (fills missing fields) ──
            Object ac = BydReflect.getDeviceInstance(c, DEV_AC);
            if (ac != null) {
                if (acOn == null) {
                    Integer st = decInt(BydReflect.callInt(ac, DEV_AC, "getAcStartState", null));
                    if (st != null) acOn = Boolean.valueOf(st.intValue() == 1);
                }
                if (rearAcOn == null) {
                    Integer rst = decInt(BydReflect.callInt(ac, DEV_AC, "getRearAcStartState", null));
                    if (rst != null) rearAcOn = Boolean.valueOf(rst.intValue() == 1);
                }
                if (acCtrl == null) acCtrl = decInt(BydReflect.callInt(ac, DEV_AC, "getAcControlMode", null));
                if (acCycle == null) acCycle = decInt(BydReflect.callInt(ac, DEV_AC, "getAcCycleMode", null));
                if (acWindMode == null) acWindMode = decInt(BydReflect.callInt(ac, DEV_AC, "getAcWindMode", null));
                if (acWindLv == null) acWindLv = decInt(BydReflect.callInt(ac, DEV_AC, "getAcWindLevel", null));
                if (tL == null) tL = readAcTemp(ac, 1);
                if (tR == null) tR = readAcTemp(ac, 2);
                if (defF == null) {
                    Integer df = decInt(BydReflect.callInt(ac, DEV_AC, "getAcDefrostState", new Class<?>[]{int.class}, Integer.valueOf(1)));
                    if (df != null) defF = Boolean.valueOf(df.intValue() == 1);
                }
                if (defR == null) {
                    Integer dr = decInt(BydReflect.callInt(ac, DEV_AC, "getAcDefrostState", new Class<?>[]{int.class}, Integer.valueOf(2)));
                    if (dr != null) defR = Boolean.valueOf(dr.intValue() == 1);
                }
                if (acVent == null) {
                    Integer vt = decInt(BydReflect.callInt(ac, DEV_AC, "getAcVentilationState", null));
                    if (vt != null) acVent = Boolean.valueOf(vt.intValue() == 1);
                }
            }

            // Bodywork (only fill fields still missing from Path A — NEVER overwrite live Shizuku values with null)
            Object body = BydReflect.getDeviceInstance(c, DEV_BODYWORK);
            if (body != null) {
                for (int i = 0; i < 6; i++) {
                    if (doors[i] == null) {
                        Integer ds = decInt(BydReflect.callInt(body, DEV_BODYWORK, "getDoorState", new Class<?>[]{int.class}, Integer.valueOf(i + 1)));
                        if (ds != null) doors[i] = Boolean.valueOf(ds.intValue() == 1);
                    }
                }
                if (vin == null) {
                    String v = BydReflect.callString(body, DEV_BODYWORK, "getAutoVIN", null);
                    if (v != null && v.trim().length() > 0) vin = v.trim();
                }
                if (batCap == null) batCap = decInt(BydReflect.callInt(body, DEV_BODYWORK, "getBatteryCapacity", null));
                if (batPow == null) {
                    Double bp = BydReflect.callDouble(body, DEV_BODYWORK, "getBatteryPowerValue", null);
                    if (bp != null) batPow = BydReflect.decodeFloat(bp.floatValue());
                }
                if (v12 == null) {
                    Double bv = BydReflect.callDouble(body, DEV_BODYWORK, "getBatteryVoltageLevel", null);
                    if (bv != null) {
                        Float v12Dec = BydReflect.decodeFloat(bv.floatValue());
                        if (v12Dec != null && v12Dec.floatValue() > 5f && v12Dec.floatValue() < 20f) v12 = v12Dec;
                    }
                }
                if (energyType == null) energyType = decInt(BydReflect.callInt(body, DEV_BODYWORK, "getEnergyType", null));
            }

            // Setting (only fill fields still missing from Path A)
            Object set = BydReflect.getDeviceInstance(c, DEV_SETTING);
            if (set != null) {
                if (dHeat == null) {
                    Integer dh = decInt(BydReflect.callInt(set, DEV_SETTING, "getSeatHeatingState", new Class<?>[]{int.class}, Integer.valueOf(1)));
                    if (dh != null) dHeat = Integer.valueOf(sdkToUiSeatLevel(dh.intValue()));
                }
                if (dVent == null) {
                    Integer dv = decInt(BydReflect.callInt(set, DEV_SETTING, "getSeatVentilatingState", new Class<?>[]{int.class}, Integer.valueOf(1)));
                    if (dv != null) dVent = Integer.valueOf(sdkToUiSeatLevel(dv.intValue()));
                }
                if (pHeat == null) {
                    Integer ph = decInt(BydReflect.callInt(set, DEV_SETTING, "getSeatHeatingState", new Class<?>[]{int.class}, Integer.valueOf(2)));
                    if (ph != null) pHeat = Integer.valueOf(sdkToUiSeatLevel(ph.intValue()));
                }
                if (pVent == null) {
                    Integer pv = decInt(BydReflect.callInt(set, DEV_SETTING, "getSeatVentilatingState", new Class<?>[]{int.class}, Integer.valueOf(2)));
                    if (pv != null) pVent = Integer.valueOf(sdkToUiSeatLevel(pv.intValue()));
                }
                if (stHeat == null) {
                    Integer sh = decInt(BydReflect.callInt(set, DEV_SETTING, "getSteeringWheelHeatingState", null));
                    if (sh != null) stHeat = Boolean.valueOf(sh.intValue() == 1);
                }
                if (feedback == null) feedback = decInt(BydReflect.callInt(set, DEV_SETTING, "getEnergyFeedback", null));
                if (socTarget == null) socTarget = decInt(BydReflect.callInt(set, DEV_SETTING, "getSOCTarget", null));
                if (pmPow == null) {
                    Integer pp = decInt(BydReflect.callInt(set, DEV_SETTING, "getPM25Power", null));
                    if (pp != null) pmPow = Boolean.valueOf(pp.intValue() == 1);
                }
            }

            // Tyre (only fill if missing from Path A; never overwrite valid Shizuku kPa with null/sentinel)
            if (fl == null || fr == null || rl == null || rr == null) {
                Object tyre = BydReflect.getDeviceInstance(c, DEV_TYRE);
                if (tyre != null) {
                    if (fl == null) {
                        Integer v = decInt(BydReflect.callInt(tyre, DEV_TYRE, "getTyrePressureValue", new Class<?>[]{int.class}, Integer.valueOf(1)));
                        if (v != null && v.intValue() >= 100 && v.intValue() <= 600) fl = v;
                    }
                    if (fr == null) {
                        Integer v = decInt(BydReflect.callInt(tyre, DEV_TYRE, "getTyrePressureValue", new Class<?>[]{int.class}, Integer.valueOf(2)));
                        if (v != null && v.intValue() >= 100 && v.intValue() <= 600) fr = v;
                    }
                    if (rl == null) {
                        Integer v = decInt(BydReflect.callInt(tyre, DEV_TYRE, "getTyrePressureValue", new Class<?>[]{int.class}, Integer.valueOf(3)));
                        if (v != null && v.intValue() >= 100 && v.intValue() <= 600) rl = v;
                    }
                    if (rr == null) {
                        Integer v = decInt(BydReflect.callInt(tyre, DEV_TYRE, "getTyrePressureValue", new Class<?>[]{int.class}, Integer.valueOf(4)));
                        if (v != null && v.intValue() >= 100 && v.intValue() <= 600) rr = v;
                    }
                }
            }

            // PM2.5 (BYD SDK uses area 1=IN, 2=OUT on DiLink 4.0; fallback to 0/1)
            Object pm = BydReflect.getDeviceInstance(c, DEV_PM2P5);
            if (pm != null) {
                if (pmIn == null) {
                    Integer v = decInt(BydReflect.callInt(pm, DEV_PM2P5, "getPM2p5Value", new Class<?>[]{int.class}, Integer.valueOf(1)));
                    if (v != null && v.intValue() >= 0 && v.intValue() < 1000) pmIn = v;
                }
                if (pmIn == null) {
                    Integer v = decInt(BydReflect.callInt(pm, DEV_PM2P5, "getPM2p5Value", new Class<?>[]{int.class}, Integer.valueOf(0)));
                    if (v != null && v.intValue() >= 0 && v.intValue() < 1000) pmIn = v;
                }
                if (pmIn == null) {
                    Integer v = decInt(BydReflect.callInt(pm, DEV_PM2P5, "getPM2p5Value", null));
                    if (v != null && v.intValue() >= 0 && v.intValue() < 1000) pmIn = v;
                }
                if (pmOut == null) {
                    Integer v = decInt(BydReflect.callInt(pm, DEV_PM2P5, "getPM2p5Value", new Class<?>[]{int.class}, Integer.valueOf(2)));
                    if (v != null && v.intValue() >= 0 && v.intValue() < 1000) pmOut = v;
                }
                if (pmLv == null) pmLv = decInt(BydReflect.callInt(pm, DEV_PM2P5, "getPM2p5Level", null));
                if (anion == null) {
                    Integer an = decInt(BydReflect.callInt(pm, DEV_PM2P5, "getPM2p5AnionState", null));
                    if (an != null) anion = Boolean.valueOf(an.intValue() == 1);
                }
            }

            // Light (only fill if missing from Path A)
            Object light = BydReflect.getDeviceInstance(c, DEV_LIGHT);
            if (light != null) {
                if (drl == null) {
                    Integer dl = decInt(BydReflect.callInt(light, DEV_LIGHT, "getDayTimeLightState", null));
                    if (dl != null) drl = Boolean.valueOf(dl.intValue() == 1);
                }
                if (ambOn == null) {
                    Integer ao = decInt(BydReflect.callInt(light, DEV_LIGHT, "getAmbientLightState", null));
                    if (ao != null) ambOn = Boolean.valueOf(ao.intValue() == 1);
                }
                if (ambBri == null) ambBri = decInt(BydReflect.callInt(light, DEV_LIGHT, "getAmbientLightBrightness", null));
                if (cabLight == null) {
                    Integer cl = decInt(BydReflect.callInt(light, DEV_LIGHT, "getReadingLightState", null));
                    if (cl != null) cabLight = Boolean.valueOf(cl.intValue() == 1);
                }
            }

            // Bodywork extended (trunk / side mirror fold)
            if (mirrorsFolded == null) {
                Object bodyExt = BydReflect.getDeviceInstance(c, DEV_BODYWORK);
                if (bodyExt != null) {
                    Integer mf = decInt(BydReflect.callInt(bodyExt, DEV_BODYWORK, "getRearViewMirrorFoldState", null));
                    if (mf != null) mirrorsFolded = Boolean.valueOf(mf.intValue() == 1);
                }
            }
            if (trunkOpen == null && doors[4] != null) trunkOpen = doors[4];

            // Engine
            if (voiceSim == null || engPow == null) {
                Object eng = BydReflect.getDeviceInstance(c, DEV_ENGINE);
                if (eng != null) {
                    if (voiceSim == null) {
                        Integer vs = decInt(BydReflect.callInt(eng, DEV_ENGINE, "getEngineVoiceSimulatorState", null));
                        if (vs != null) voiceSim = Boolean.valueOf(vs.intValue() == 1);
                    }
                    if (engPow == null) {
                        Double ep = BydReflect.callDouble(eng, DEV_ENGINE, "getEnginePower", null);
                        if (ep != null) engPow = BydReflect.decodeFloat(ep.floatValue());
                    }
                }
            }

            // DoorLock (only fill if missing from Path A)
            if (allLocked == null) {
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
            }

            // Best-effort read-only telemetry (STRICT null-guards so Path B NEVER wipes live Path A Shizuku values)
            if (totalOdo == null || evOdo == null || hevOdo == null || soc == null
                    || evRange == null || fuelRange == null || soh == null) {
                Object stat = BydReflect.getDeviceInstance(c, DEV_STATISTIC);
                if (stat != null) {
                    if (totalOdo == null) {
                        Integer v = decInt(BydReflect.callInt(stat, DEV_STATISTIC, "getTotalMileageValue", null));
                        if (v != null && v.intValue() >= 0) totalOdo = v;
                    }
                    if (evOdo == null) {
                        Integer v = decInt(BydReflect.callInt(stat, DEV_STATISTIC, "getEVMileageValue", null));
                        if (v != null && v.intValue() >= 0) evOdo = v;
                    }
                    if (hevOdo == null) {
                        Integer v = decInt(BydReflect.callInt(stat, DEV_STATISTIC, "getHEVMileageValue", null));
                        if (v != null && v.intValue() >= 0) hevOdo = v;
                    }
                    if (soc == null) {
                        Double epct = BydReflect.callDouble(stat, DEV_STATISTIC, "getElecPercentageValue", null);
                        if (epct != null) {
                            Float f = BydReflect.decodeFloat(epct.floatValue());
                            if (f != null && f.floatValue() >= 0f && f.floatValue() <= 100f) {
                                soc = Integer.valueOf(Math.round(f.floatValue()));
                            }
                        }
                    }
                    if (evRange == null) {
                        Integer v = decInt(BydReflect.callInt(stat, DEV_STATISTIC, "getElecDrivingRangeValue", null));
                        if (v != null && v.intValue() >= 0 && v.intValue() < 2046) evRange = v;
                    }
                    if (fuelRange == null) {
                        Integer v = decInt(BydReflect.callInt(stat, DEV_STATISTIC, "getFuelDrivingRangeValue", null));
                        if (v != null && v.intValue() >= 0 && v.intValue() < 2046) fuelRange = v;
                    }
                    if (soh == null) {
                        Integer v = decInt(BydReflect.callInt(stat, DEV_STATISTIC, "getBatterySOH", null));
                        if (v != null && v.intValue() > 0 && v.intValue() <= 100) soh = v;
                    }
                }
            }

            if (speed == null) {
                Object spd = BydReflect.getDeviceInstance(c, DEV_SPEED);
                if (spd != null) {
                    Double sv = BydReflect.callDouble(spd, DEV_SPEED, "getCurrentSpeed", null);
                    if (sv != null) speed = BydReflect.decodeFloat(sv.floatValue());
                }
            }

            if (gear == null) {
                Object gb = BydReflect.getDeviceInstance(c, DEV_GEARBOX);
                if (gb != null) {
                    Integer gt = decInt(BydReflect.callInt(gb, DEV_GEARBOX, "getGearboxAutoModeType", null));
                    if (gt == null) gt = decInt(BydReflect.callInt(gb, DEV_GEARBOX, "getGearState", null));
                    if (gt != null) gear = decodeGear(gt.intValue());
                }
            }

            if (charging == null) {
                Object chg = BydReflect.getDeviceInstance(c, DEV_CHARGING);
                if (chg != null) {
                    Integer cs = decInt(BydReflect.callInt(chg, DEV_CHARGING, "getChargingState", null));
                    if (cs != null) charging = Boolean.valueOf(cs.intValue() == 1 || cs.intValue() == 2);
                }
            }
        }

        int denied = 0;
        if (!shizukuAuto) {
            for (Map.Entry<String, BydReflect.DeviceStatus> e : BydReflect.snapshotStatuses().entrySet()) {
                if (e.getValue() != null && e.getValue().permissionDenied) denied++;
            }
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
            windowState, sunroofPct, sunshadePct,
            drl, voiceSim, engPow,
            denied, System.currentTimeMillis(),
            ambOn, ambBri, ambColor, cabLight, trunkOpen, mirrorsFolded
        ).withExtended(
            fuelPct, fuelTotalL, engineRpm, cellMaxMv, cellMinMv,
            batTempMaxC, batTempMinC, remainKwh, sohEstPct,
            cabinTempC, outsideTempC, turnSignal, shizukuAuto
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
            ).withExtended(
                Integer.valueOf(DEMO.fuelPct),
                Float.valueOf(DEMO.fuelTotalL),
                Integer.valueOf(DEMO.speedKmh > 45f && "HEV".equals(DEMO.driveMode) ? 1680 : DEMO.engineRpm),
                Integer.valueOf(DEMO.cellMaxMv),
                Integer.valueOf(DEMO.cellMinMv),
                Integer.valueOf(DEMO.batTempMaxC),
                Integer.valueOf(DEMO.batTempMinC),
                Float.valueOf((float) (spec.batteryKwh * DEMO.socPct / 100.0)),
                Integer.valueOf(DEMO.sohPct),
                Integer.valueOf(DEMO.cabinTempC),
                Integer.valueOf(DEMO.outsideTempC),
                Integer.valueOf(DEMO.turnSignal),
                false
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
            return OpResult.fail(label + "需系统签名权限，请在顶栏「设置 → 车控与Shizuku」一键授权 Shizuku 后直连控车", true);
        }
        return OpResult.fail(label + "不可用" + (err.length() > 0 ? "：" + err : "（非实车或未连 Shizuku，可开启演示模式）"), false);
    }

    private static OpResult fromReflect(String key, boolean ok, String okMsg) {
        if (ok) return OpResult.ok(okMsg);
        boolean denied = BydReflect.isPermissionDenied(key);
        String err = BydReflect.lastError(key);
        if (denied) {
            return OpResult.fail("实车控车权限受限（BYDAUTO_*_SET），请先启动并授权 Shizuku（autoservice 直连通道）", true);
        }
        return OpResult.fail("操作未生效" + (err.length() > 0 ? "：" + err : "（请确认已授权 Shizuku 并连接 autoservice）"), false);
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
