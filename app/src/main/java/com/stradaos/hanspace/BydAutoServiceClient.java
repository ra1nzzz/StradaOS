package com.stradaos.hanspace;

import android.content.Context;
import android.os.ParcelFileDescriptor;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.util.Locale;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import moe.shizuku.server.IRemoteProcess;

/**
 * Clean-room BYD DiLink 4.0 autoservice Binder client running over a user-authorized
 * Shizuku UID 2000 interactive {@link BydShellDaemon} pipe.
 *
 * All device/FID constants are derived from public BYD OpenAPI / DiLink protocol specs.
 * Strict Java 8 / minSdk 16 compatible.
 */
public final class BydAutoServiceClient {

    // ── Device IDs ──
    public static final int DEV_AC = 1000;
    public static final int DEV_BODYWORK = 1001;
    public static final int DEV_LIGHT = 1004;
    public static final int DEV_POWER = 1005;
    public static final int DEV_ENERGY = 1006;
    public static final int DEV_INSTRUMENT = 1007;
    public static final int DEV_CHARGING = 1009;
    public static final int DEV_GEARBOX = 1011;
    public static final int DEV_ENGINE = 1012;
    public static final int DEV_SPEED = 1013;
    public static final int DEV_STATISTIC = 1014;
    public static final int DEV_TYRE = 1016;
    public static final int DEV_SETTING = 1023;
    public static final int DEV_MOTOR_DM40 = 1039;
    public static final int DEV_DOOR_LOCK = 1041;

    // ── Verified Write FIDs (tx=6 setInt) ──
    public static final int FID_W_AC_WIND_MODE = 501219336;
    public static final int FID_W_AC_WIND_LEVEL = 501219340;
    public static final int FID_W_AC_CTRL_MODE = 501219352;     // 0=auto, 1=manual
    public static final int FID_W_AC_CYCLE_MODE = 501219355;    // 1=recirc, 0=fresh
    public static final int FID_W_AC_DEFROST_REAR = 501219357;  // 1=on, 0=off
    public static final int FID_W_AC_DEFROST_FRONT = 501219362; // 1=on, 0=off
    public static final int FID_W_AC_POWER = 501219364;         // 1=on, 0=off
    public static final int FID_W_AC_TEMP_MAIN = 501219368;     // Celsius direct (16..33)
    public static final int FID_W_AC_TEMP_DEPUTY = 501219376;
    public static final int FID_W_AC_FLOW_ONLY = 501219394;

    public static final int FID_W_SUNROOF = 1125122056;         // 1=open, 2=close, 3=half, 4=stop, 5=vent
    public static final int FID_W_SUNSHADE = 1125122060;        // 1=open, 2=close, 3=half
    public static final int FID_W_SUNSHADE_POS = 1330642984;    // 0..100
    public static final int FID_W_TRUNK = 1125122080;           // 1=open, 3=close
    public static final int FID_W_DOOR_LOCK = 1276141590;       // 2=lock, 1=unlock
    public static final int FID_W_WIN_FL = 1125122104;          // 1=open, 2=close, 5=vent
    public static final int FID_W_WIN_FR = 1125122107;
    public static final int FID_W_WIN_RL = 1125122112;
    public static final int FID_W_WIN_RR = 1125122115;

    public static final int FID_W_SEAT_HEAT_D = 1125122068;     // 1=off, 2=low, 3=mid/high, 4..6=lv3..5
    public static final int FID_W_SEAT_VENT_D = 1125122064;
    public static final int FID_W_SEAT_HEAT_P = 1125122076;
    public static final int FID_W_SEAT_VENT_P = 1125122072;
    public static final int FID_W_STEERING_HEAT = 944767029;    // 1=off, 2=on

    public static final int FID_W_DRL = 1125122118;             // 1=on, 2=off
    public static final int FID_W_HAZARD = 871366669;           // 1=on, 0=off
    public static final int FID_W_CABIN_LIGHT = 1330643002;     // 2=on, 1=off
    public static final int FID_W_AMBIENT_LIGHT = 1069547536;   // 1=off, 2..5=brightness+1
    public static final int FID_W_HUD_SWITCH = 1276174371;      // 1=on, 2=off

    // ── Verified Read FIDs (tx=5 int, tx=7 IEEE-754 float) ──
    public static final int FID_R_SOC = 1246777400;             // dev 1014, tx=7 float %
    public static final int FID_R_SPEED = -1807745016;          // dev 1013, tx=7 float km/h
    public static final int FID_R_MILEAGE = 1246765072;         // dev 1014, tx=5 int (0.1 km)
    public static final int FID_R_POWER_KW = 339738656;         // dev 1012, tx=5 int kW
    public static final int FID_R_TOTAL_ELEC_KWH = 1032871984;  // dev 1014, tx=7 float kWh
    public static final int FID_R_REMAIN_KWH = 882901008;       // dev 1005, tx=7 float kWh
    public static final int FID_R_VOLT_12V = 1128267816;        // dev 1001, tx=7 float V
    public static final int FID_R_MAX_CELL_MV = 1147142192;     // dev 1014, tx=5 int mV
    public static final int FID_R_MIN_CELL_MV = 1147142160;     // dev 1014, tx=5 int mV
    public static final int FID_R_MAX_BAT_TEMP = 1148190752;    // dev 1014, tx=5 raw - 40 °C
    public static final int FID_R_MIN_BAT_TEMP = 1148190736;    // dev 1014, tx=5 raw - 40 °C
    public static final int FID_R_GEAR = 555745336;             // dev 1011, tx=5 enum
    public static final int FID_R_CHARGE_GUN = 876609586;       // dev 1009, tx=5 enum
    public static final int FID_R_BMS_STATE = 876609560;        // dev 1009, tx=5 enum (1=chg)
    public static final int FID_R_AC_STATUS = 1077936144;       // dev 1000, tx=5 enum
    public static final int FID_R_AC_TEMP = 1077936168;         // dev 1000, tx=5 °C
    public static final int FID_R_FAN_LEVEL = 1077936156;       // dev 1000, tx=5 0..7
    public static final int FID_R_AC_CIRC = 1077936148;         // dev 1000, tx=5 1=recirc,0=fresh
    public static final int FID_R_AC_CTRL_MODE = 1077936146;    // dev 1000, tx=5 0=auto,1=manual
    public static final int FID_R_INSIDE_TEMP = 1031798832;     // dev 1000, tx=5 °C
    public static final int FID_R_OUTSIDE_TEMP = 1077936184;    // dev 1000, tx=5 °C
    public static final int FID_R_AC_DEFROST_F = 1077936150;    // dev 1000, tx=5
    public static final int FID_R_AC_WIND_MODE = 1077936152;    // dev 1000, tx=5
    public static final int FID_R_TYRE_FL = -1728052956;        // dev 1016, tx=5 kPa
    public static final int FID_R_TYRE_FR = -1728052952;
    public static final int FID_R_TYRE_RL = -1728052948;
    public static final int FID_R_TYRE_RR = -1728052944;
    public static final int FID_R_TURN_SIGNAL = 950009900;      // dev 1004, tx=5 (1=off,2=L,4=R,6=haz)
    public static final int FID_R_DRL = 1231040528;             // dev 1004, tx=5
    public static final int FID_R_DOOR_FL = 692060168;          // dev 1001, tx=5
    public static final int FID_R_DOOR_FR = 692060170;
    public static final int FID_R_DOOR_RL = 692060172;
    public static final int FID_R_DOOR_RR = 692060174;
    public static final int FID_R_HOOD = 692060188;
    public static final int FID_R_TRUNK = 1074790416;
    public static final int FID_R_SUNROOF_PCT = 1101004808;     // dev 1001, tx=5 %
    public static final int FID_R_LOCK_FL = 1081081864;         // dev 1041 (BYDAUTO_DEVICE_DOOR_LOCK), tx=5
    public static final int FID_R_SEAT_HEAT_D = 702545948;      // dev 1000, tx=5
    public static final int FID_R_SEAT_VENT_D = 702545944;
    public static final int FID_R_SEAT_HEAT_P = 711983132;
    public static final int FID_R_SEAT_VENT_P = 711983128;

    // ── Verified 2022 Han DM-i DiLink 4.0 extended read FIDs ──
    public static final int FID_R_AC_TEMP_DEPUTY = 1077936176;  // dev 1000, tx=5 °C
    public static final int FID_R_AC_REAR_POWER = 1218445324;   // dev 1000, tx=5 0/1
    public static final int FID_R_SEAT_HEAT_D_SET = 1335885835; // dev 1023, tx=5 1=off,2=low,3=high
    public static final int FID_R_SEAT_VENT_D_SET = 1335885832; // dev 1023, tx=5 1=off,2=low,3=high
    public static final int FID_R_SEAT_HEAT_P_SET = 1335885843; // dev 1023, tx=5 1=off,2=low,3=high
    public static final int FID_R_SEAT_VENT_P_SET = 1335885840; // dev 1023, tx=5 1=off,2=low,3=high
    public static final int FID_R_STEERING_HEAT = 1116733454;   // dev 1023, tx=5 0/1=off,2=on
    public static final int FID_R_SUNSHADE_PCT = 1101004816;    // dev 1001, tx=5 %
    public static final int FID_R_SUNROOF_POS = 1101004848;     // dev 1001, tx=5
    public static final int FID_R_WIN_FL = 947912760;           // dev 1001, tx=5

    // ── DM-i Hybrid Read FIDs ──
    public static final int FID_R_FUEL_PCT = 1246785600;        // dev 1014, tx=5 (255 on EV)
    public static final int FID_R_FUEL_RANGE = 1246773304;      // dev 1014, tx=5 (2046 on EV)
    public static final int FID_R_FUEL_TOTAL_L = 1246760976;    // dev 1014, tx=7 float L (0.1 step)
    public static final int FID_R_MILEAGE_HEV = 1246773264;     // dev 1014, tx=5 km
    public static final int FID_R_MILEAGE_EV = 1246773284;      // dev 1014, tx=5 km
    public static final int FID_R_EV_RANGE = 1246765118;        // dev 1014, tx=5 km
    public static final int FID_R_ENGINE_RPM = 339738642;       // dev 1012, tx=5 rpm (8191 invalid)

    public static final int[][] BATCH_QUERIES = {
        {7, DEV_STATISTIC, FID_R_SOC},            // 0
        {7, DEV_SPEED, FID_R_SPEED},              // 1
        {5, DEV_STATISTIC, FID_R_MILEAGE},        // 2
        {5, DEV_ENGINE, FID_R_POWER_KW},          // 3
        {7, DEV_POWER, FID_R_REMAIN_KWH},         // 4
        {7, DEV_BODYWORK, FID_R_VOLT_12V},        // 5
        {5, DEV_STATISTIC, FID_R_MAX_CELL_MV},    // 6
        {5, DEV_STATISTIC, FID_R_MIN_CELL_MV},    // 7
        {5, DEV_STATISTIC, FID_R_MAX_BAT_TEMP},   // 8
        {5, DEV_STATISTIC, FID_R_MIN_BAT_TEMP},   // 9
        {5, DEV_GEARBOX, FID_R_GEAR},             // 10
        {5, DEV_CHARGING, FID_R_BMS_STATE},       // 11
        {5, DEV_AC, FID_R_AC_STATUS},             // 12
        {5, DEV_AC, FID_R_AC_TEMP},               // 13
        {5, DEV_AC, FID_R_FAN_LEVEL},             // 14
        {5, DEV_AC, FID_R_AC_CIRC},               // 15
        {5, DEV_AC, FID_R_AC_CTRL_MODE},          // 16
        {5, DEV_AC, FID_R_INSIDE_TEMP},           // 17
        {5, DEV_AC, FID_R_OUTSIDE_TEMP},          // 18
        {5, DEV_AC, FID_R_AC_DEFROST_F},          // 19
        {5, DEV_AC, FID_R_AC_WIND_MODE},          // 20
        {5, DEV_TYRE, FID_R_TYRE_FL},             // 21
        {5, DEV_TYRE, FID_R_TYRE_FR},             // 22
        {5, DEV_TYRE, FID_R_TYRE_RL},             // 23
        {5, DEV_TYRE, FID_R_TYRE_RR},             // 24
        {5, DEV_LIGHT, FID_R_TURN_SIGNAL},        // 25
        {5, DEV_LIGHT, FID_R_DRL},                // 26
        {5, DEV_BODYWORK, FID_R_DOOR_FL},         // 27
        {5, DEV_BODYWORK, FID_R_DOOR_FR},         // 28
        {5, DEV_BODYWORK, FID_R_DOOR_RL},         // 29
        {5, DEV_BODYWORK, FID_R_DOOR_RR},         // 30
        {5, DEV_BODYWORK, FID_R_TRUNK},           // 31
        {5, DEV_BODYWORK, FID_R_HOOD},            // 32
        {5, DEV_BODYWORK, FID_R_SUNROOF_PCT},     // 33
        {5, DEV_AC, FID_R_SEAT_HEAT_D},           // 34
        {5, DEV_AC, FID_R_SEAT_VENT_D},           // 35
        {5, DEV_AC, FID_R_SEAT_HEAT_P},           // 36
        {5, DEV_AC, FID_R_SEAT_VENT_P},           // 37
        {5, DEV_STATISTIC, FID_R_FUEL_PCT},       // 38
        {5, DEV_STATISTIC, FID_R_FUEL_RANGE},     // 39
        {7, DEV_STATISTIC, FID_R_FUEL_TOTAL_L},   // 40
        {5, DEV_STATISTIC, FID_R_MILEAGE_HEV},    // 41
        {5, DEV_STATISTIC, FID_R_MILEAGE_EV},     // 42
        {5, DEV_STATISTIC, FID_R_EV_RANGE},       // 43
        {5, DEV_ENGINE, FID_R_ENGINE_RPM},        // 44
        {5, DEV_AC, FID_R_AC_TEMP_DEPUTY},        // 45
        {5, DEV_AC, FID_R_AC_REAR_POWER},         // 46
        {5, DEV_SETTING, FID_R_SEAT_HEAT_D_SET},  // 47
        {5, DEV_SETTING, FID_R_SEAT_VENT_D_SET},  // 48
        {5, DEV_SETTING, FID_R_SEAT_HEAT_P_SET},  // 49
        {5, DEV_SETTING, FID_R_SEAT_VENT_P_SET},  // 50
        {5, DEV_SETTING, FID_R_STEERING_HEAT},    // 51
        {5, DEV_BODYWORK, FID_R_SUNSHADE_PCT},    // 52
        {5, DEV_BODYWORK, FID_R_SUNROOF_POS},     // 53
        {5, DEV_BODYWORK, FID_R_WIN_FL},          // 54
        {5, DEV_DOOR_LOCK, FID_R_LOCK_FL}         // 55
    };

    public static final class BatchData {
        public final int[] statuses;
        public final int[] values;
        public BatchData(int[] statuses, int[] values) {
            this.statuses = statuses;
            this.values = values;
        }
        public Integer validInt(int idx) {
            if (idx < 0 || idx >= statuses.length || statuses[idx] != 0) return null;
            return BydReflect.decodeInt(values[idx]);
        }
        public Float validFloatBits(int idx) {
            if (idx < 0 || idx >= statuses.length || statuses[idx] != 0) return null;
            return BydReflect.decodeFloatBits(values[idx]);
        }
        public Integer validBatTempC(int idx) {
            Integer raw = validInt(idx);
            if (raw == null || raw.intValue() < 0 || raw.intValue() > 140) return null;
            return Integer.valueOf(raw.intValue() - 40);
        }
        public Integer validRangeKm(int idx) {
            Integer raw = validInt(idx);
            if (raw == null || raw.intValue() < 0 || raw.intValue() >= 2046) return null;
            return raw;
        }
        public Integer validPercent(int idx) {
            Integer raw = validInt(idx);
            if (raw == null || raw.intValue() < 0 || raw.intValue() > 100) return null;
            return raw;
        }
    }

    public static final class WriteResult {
        public final boolean ok;
        public final int status;
        public final int retVal;
        public final int usedFid;
        public final String message;
        public WriteResult(boolean ok, int status, String message) {
            this(ok, status, 0, 0, message);
        }
        public WriteResult(boolean ok, int status, int retVal, int usedFid, String message) {
            this.ok = ok;
            this.status = status;
            this.retVal = retVal;
            this.usedFid = usedFid;
            this.message = message != null ? message : "";
        }
    }

    private static final long CMD_TIMEOUT_MS = 4500L;
    private static final Object LOCK = new Object();
    private static final ExecutorService IO_EXEC = Executors.newSingleThreadExecutor();
    private static final java.util.concurrent.ConcurrentHashMap<String, Integer> DYNAMIC_FIDS =
        new java.util.concurrent.ConcurrentHashMap<String, Integer>();

    private static IRemoteProcess process;
    private static BufferedReader reader;
    private static BufferedWriter writer;
    private static boolean autoServiceAlive = false;
    private static boolean fidsLoaded = false;
    private static int consecutiveTimeouts = 0;
    private static String lastStatusText = "未连接 Shizuku Shell";
    private static long lastStartAttemptMs = 0L;

    private BydAutoServiceClient() { }

    public static boolean isConnected() {
        return process != null && autoServiceAlive;
    }

    public static String getStatusText() {
        return lastStatusText;
    }

    /** Returns firmware-native FID from BYDAutoFeatureIds if discovered on this car, else fallbackFid. */
    public static int resolveFid(String symbolName, int fallbackFid) {
        if (symbolName != null) {
            Integer v = DYNAMIC_FIDS.get(symbolName);
            if (v != null && v.intValue() != 0) return v.intValue();
        }
        return fallbackFid;
    }

    /** Returns ordered unique candidate FIDs (firmware-native aliases first, then compiled fallback). */
    public static int[] resolveCandidateFids(String[] symbolNames, int fallbackFid) {
        java.util.ArrayList<Integer> list = new java.util.ArrayList<Integer>();
        if (symbolNames != null) {
            for (int i = 0; i < symbolNames.length; i++) {
                Integer v = DYNAMIC_FIDS.get(symbolNames[i]);
                if (v != null && v.intValue() != 0 && !list.contains(v)) {
                    list.add(v);
                }
            }
        }
        Integer fb = Integer.valueOf(fallbackFid);
        if (fallbackFid != 0 && !list.contains(fb)) list.add(fb);
        int[] out = new int[list.size()];
        for (int i = 0; i < list.size(); i++) out[i] = list.get(i).intValue();
        return out;
    }

    public static int dynamicFidCount() {
        return DYNAMIC_FIDS.size();
    }

    /** Pure JVM-testable parser for BydShellDaemon {@code FIDS} response ("OK KEY=VAL KEY2=VAL2"). */
    public static java.util.Map<String, Integer> parseFidCatalogResponse(String resp) {
        java.util.LinkedHashMap<String, Integer> map = new java.util.LinkedHashMap<String, Integer>();
        if (resp == null || !resp.startsWith("OK")) return map;
        String[] parts = resp.split("\\s+");
        for (int i = 1; i < parts.length; i++) {
            String tok = parts[i];
            int eq = tok.indexOf('=');
            if (eq <= 0 || eq >= tok.length() - 1) continue;
            String key = tok.substring(0, eq).trim();
            String valStr = tok.substring(eq + 1).trim();
            try {
                int val = Integer.parseInt(valStr);
                if (val != 0) map.put(key, Integer.valueOf(val));
            } catch (Throwable ignored) { }
        }
        return map;
    }

    /** Test/init helper to inject parsed firmware FID catalog. */
    public static void putDynamicFids(java.util.Map<String, Integer> map) {
        if (map == null || map.isEmpty()) return;
        DYNAMIC_FIDS.putAll(map);
    }

    public static void clearDynamicFidsForTest() {
        DYNAMIC_FIDS.clear();
        fidsLoaded = false;
    }

    public static boolean ensureConnected(Context ctx) {
        if (ctx == null || !BydShizukuBridge.isReady(ctx)) {
            autoServiceAlive = false;
            lastStatusText = "Shizuku 未运行或未授权";
            return false;
        }
        synchronized (LOCK) {
            if (process != null && autoServiceAlive) return true;
            long now = System.currentTimeMillis();
            if (now - lastStartAttemptMs < 3000L) return false;
            lastStartAttemptMs = now;
            closeLocked();
            String apkPath = ctx.getApplicationInfo() != null ? ctx.getApplicationInfo().sourceDir : "";
            if (apkPath == null || apkPath.length() == 0) {
                lastStatusText = "无法定位 APK 路径";
                return false;
            }
            String launchCmd = "CLASSPATH='" + apkPath.replace("'", "'\\''")
                + "' app_process /system/bin --nice-name=hanspace_shell "
                + BydShellDaemon.class.getName() + " 2>&1";
            IRemoteProcess proc = BydShizukuBridge.openInteractiveProcess(launchCmd);
            if (proc == null) {
                lastStatusText = "Shizuku newProcess 失败";
                return false;
            }
            try {
                ParcelFileDescriptor inFd = proc.getInputStream();
                ParcelFileDescriptor outFd = proc.getOutputStream();
                if (inFd == null || outFd == null) {
                    try { proc.destroy(); } catch (Throwable ignored) { }
                    lastStatusText = "Shizuku 管道建立失败";
                    return false;
                }
                reader = new BufferedReader(new InputStreamReader(new ParcelFileDescriptor.AutoCloseInputStream(inFd), "UTF-8"));
                writer = new BufferedWriter(new OutputStreamWriter(new ParcelFileDescriptor.AutoCloseOutputStream(outFd), "UTF-8"));
                process = proc;
                String ready = readLineWithTimeout(CMD_TIMEOUT_MS);
                if (ready != null && ready.startsWith("READY")) {
                    autoServiceAlive = ready.contains("auto=1");
                    if (autoServiceAlive && !fidsLoaded) {
                        loadFirmwareFidsLocked();
                    }
                    lastStatusText = autoServiceAlive
                        ? ("Shizuku autoservice 直连就绪" + (DYNAMIC_FIDS.size() > 0 ? "（已加载 " + DYNAMIC_FIDS.size() + " 项固件 FID）" : ""))
                        : "Shizuku Shell 已连（未发现 autoservice）";
                    return autoServiceAlive;
                }
                lastStatusText = "守护进程未就绪：" + (ready != null ? ready : "超时");
                closeLocked();
                return false;
            } catch (Throwable t) {
                lastStatusText = "连接异常：" + t.getMessage();
                closeLocked();
                return false;
            }
        }
    }

    private static void loadFirmwareFidsLocked() {
        try {
            if (writer == null || reader == null) return;
            writer.write("FIDS\n");
            writer.flush();
            String resp = readLineWithTimeout(CMD_TIMEOUT_MS);
            if (resp != null && resp.startsWith("OK")) {
                java.util.Map<String, Integer> parsed = parseFidCatalogResponse(resp);
                if (!parsed.isEmpty()) {
                    DYNAMIC_FIDS.putAll(parsed);
                }
                fidsLoaded = true;
            }
        } catch (Throwable ignored) { }
    }

    public static void disconnect() {
        synchronized (LOCK) {
            closeLocked();
            lastStatusText = "已断开";
        }
    }

    private static void closeLocked() {
        autoServiceAlive = false;
        consecutiveTimeouts = 0;
        if (writer != null) {
            try { writer.write("QUIT\n"); writer.flush(); } catch (Throwable ignored) { }
            try { writer.close(); } catch (Throwable ignored) { }
            writer = null;
        }
        if (reader != null) {
            try { reader.close(); } catch (Throwable ignored) { }
            reader = null;
        }
        if (process != null) {
            try { process.destroy(); } catch (Throwable ignored) { }
            process = null;
        }
    }

    public static String sendCommand(Context ctx, String cmd) {
        if (!ensureConnected(ctx)) return null;
        synchronized (LOCK) {
            if (writer == null || reader == null) return null;
            try {
                writer.write(cmd);
                writer.write('\n');
                writer.flush();
                String line = readLineWithTimeout(CMD_TIMEOUT_MS);
                if (line == null) {
                    consecutiveTimeouts++;
                    if (consecutiveTimeouts >= 2) {
                        lastStatusText = "autoservice 响应超时，待重连";
                        closeLocked();
                    }
                } else {
                    consecutiveTimeouts = 0;
                }
                return line;
            } catch (Throwable t) {
                lastStatusText = "通信中断：" + t.getMessage();
                closeLocked();
                return null;
            }
        }
    }

    /** Single tx=5 integer read for post-write readback verification. Returns null on error or sentinel. */
    public static Integer readInt(Context ctx, int dev, int fid) {
        String resp = sendCommand(ctx, "GET 5 " + dev + " " + fid);
        if (resp == null || !resp.startsWith("OK ")) return null;
        String[] p = resp.split("\\s+");
        if (p.length < 3) return null;
        int st = parseIntSafe(p[1], -999);
        if (st != 0) return null;
        int val = parseIntSafe(p[2], Integer.MIN_VALUE);
        if (val == Integer.MIN_VALUE) return null;
        return BydReflect.decodeInt(val);
    }

    public static WriteResult writeInt(Context ctx, int dev, int fid, int value, String label) {
        String resp = sendCommand(ctx, "SET " + dev + " " + fid + " " + value);
        if (resp == null) return new WriteResult(false, -100, 0, fid, "Shizuku autoservice 未连接");
        if (!resp.startsWith("OK ")) return new WriteResult(false, -101, 0, fid, resp);
        String[] p = resp.split("\\s+");
        int st = p.length >= 2 ? parseIntSafe(p[1], -999) : -999;
        int ret = p.length >= 3 ? parseIntSafe(p[2], 0) : 0;
        // autoservice returns 1 (real action) or 0 (accepted / no-op on some trims); negative means rejected
        if (st >= 0) {
            return new WriteResult(true, st, ret, fid, label != null ? label : "已执行");
        }
        return new WriteResult(false, st, ret, fid, "autoservice 拒绝 (status=" + st + ")");
    }

    public static WriteResult writeBuffer(Context ctx, int dev, int fid, byte[] data, String label) {
        String hex = bytesToHex(data);
        String resp = sendCommand(ctx, "SETBUF " + dev + " " + fid + " " + (hex.length() > 0 ? hex : "EMPTY"));
        if (resp == null) return new WriteResult(false, -100, 0, fid, "Shizuku autoservice 未连接");
        if (!resp.startsWith("OK ")) return new WriteResult(false, -101, 0, fid, resp);
        String[] p = resp.split("\\s+");
        int st = p.length >= 2 ? parseIntSafe(p[1], -999) : -999;
        int ret = p.length >= 3 ? parseIntSafe(p[2], 0) : 0;
        return new WriteResult(st >= 0, st, ret, fid, st >= 0 ? (label != null ? label : "已写入") : "写入失败 (status=" + st + ")");
    }

    public static BatchData readBatch(Context ctx) {
        return readBatchQueries(ctx, BATCH_QUERIES);
    }

    public static BatchData readBatchQueries(Context ctx, int[][] queries) {
        if (queries == null || queries.length == 0) return null;
        StringBuilder sb = new StringBuilder("BATCH ").append(queries.length);
        for (int i = 0; i < queries.length; i++) {
            sb.append(' ').append(queries[i][0]).append(' ').append(queries[i][1]).append(' ').append(queries[i][2]);
        }
        String resp = sendCommand(ctx, sb.toString());
        return parseBatchResponse(resp, queries.length);
    }

    /** Pure parser exposed for JVM unit tests. */
    public static BatchData parseBatchResponse(String resp, int expectedCount) {
        if (resp == null || !resp.startsWith("OK ")) return null;
        String[] p = resp.split("\\s+");
        if (p.length < 2) return null;
        int n = parseIntSafe(p[1], 0);
        if (n <= 0 || n > expectedCount || p.length < 2 + n) return null;
        int[] st = new int[n];
        int[] vals = new int[n];
        for (int i = 0; i < n; i++) {
            String pair = p[2 + i];
            int comma = pair.indexOf(',');
            if (comma <= 0) {
                st[i] = -998;
                vals[i] = 0;
            } else {
                st[i] = parseIntSafe(pair.substring(0, comma), -998);
                vals[i] = parseIntSafe(pair.substring(comma + 1), 0);
            }
        }
        return new BatchData(st, vals);
    }

    public static String copyEnergyDatabase(Context ctx, String destPath) {
        if (destPath == null || destPath.length() == 0) return null;
        String resp = sendCommand(ctx, "COPY_ENERGY " + destPath);
        if (resp != null && resp.startsWith("OK ")) return resp;
        return null;
    }

    public static String readDiagProperties(Context ctx) {
        return sendCommand(ctx, "DIAG_PROP");
    }

    public static String listDisplaysDump(Context ctx) {
        return sendCommand(ctx, "DISPLAYS");
    }

    /** Reads recent BYD AmapService / cluster TBT diagnostic lines via Shizuku shell. */
    public static String readBydNavLog(Context ctx) {
        String resp = sendCommand(ctx, "NAV_LOG");
        if (resp != null && resp.startsWith("OK ")) return resp.substring(3);
        return null;
    }

    /** Asks BydShellDaemon (UID 2000) to push its live WindowBridge IBinder to BydShizukuProvider. */
    public static boolean requestWindowBridge(Context ctx) {
        if (ctx == null) return false;
        String pkg = ctx.getPackageName();
        if (pkg == null || pkg.length() == 0) return false;
        String resp = sendCommand(ctx, "BRIDGE " + pkg);
        return resp != null && resp.startsWith("OK");
    }

    public static boolean projectAppToDisplay(Context ctx, String pkg, int displayId) {
        if (pkg == null || pkg.length() == 0 || displayId <= 0) return false;
        String resp = sendCommand(ctx, "PROJECT " + pkg + " " + displayId);
        return resp != null && resp.startsWith("OK");
    }

    private static String readLineWithTimeout(long timeoutMs) {
        final BufferedReader r = reader;
        if (r == null) return null;
        Future<String> fut = IO_EXEC.submit(new Callable<String>() {
            public String call() throws Exception {
                return r.readLine();
            }
        });
        try {
            return fut.get(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (Throwable ignored) {
            fut.cancel(true);
            return null;
        }
    }

    public static String bytesToHex(byte[] bytes) {
        if (bytes == null || bytes.length == 0) return "";
        char[] hexChars = "0123456789ABCDEF".toCharArray();
        char[] out = new char[bytes.length * 2];
        for (int i = 0; i < bytes.length; i++) {
            int v = bytes[i] & 0xFF;
            out[i * 2] = hexChars[v >>> 4];
            out[i * 2 + 1] = hexChars[v & 0x0F];
        }
        return new String(out);
    }

    private static int parseIntSafe(String s, int def) {
        try {
            return Integer.parseInt(s.trim());
        } catch (Throwable ignored) {
            return def;
        }
    }

    /** Convenience mapping for Han DM-i seat UI level (0=off,1=low,2=high) to autoservice FID val. */
    public static int seatUiToAutoserviceVal(int uiLevel) {
        if (uiLevel <= 0) return 1;
        if (uiLevel == 1) return 2;
        return 4;
    }

    /** Maps autoservice raw seat level (0..5) to UI level (0=off,1=low,2=high). */
    public static int seatRawToUiLevel(int raw) {
        if (raw <= 0) return BydHanDmiProfile.SEAT_OFF;
        if (raw == 1 || raw == 2) return BydHanDmiProfile.SEAT_LOW;
        return BydHanDmiProfile.SEAT_HIGH;
    }

    /** Converts BYD gearbox enum to display gear letter. */
    public static String decodeGear(int code) {
        switch (code) {
            case 1: return "P";
            case 2: return "R";
            case 3: return "N";
            case 4: return "D";
            default: return "P";
        }
    }

    /** Readable description of BYD AC return codes (delegates to L0 BydReflect). */
    public static String describeAcReturnCode(int code) {
        return BydReflect.describeAcReturnCode(code);
    }

    public static String formatUtf16LeHex(String text) {
        if (text == null || text.length() == 0) text = " ";
        try {
            return bytesToHex(text.getBytes("UTF-16LE"));
        } catch (Throwable ignored) {
            return "2000";
        }
    }

    public static String formatSummaryLine() {
        return String.format(Locale.US, "%s", lastStatusText);
    }
}
