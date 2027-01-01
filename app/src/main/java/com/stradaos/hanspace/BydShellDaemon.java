package com.stradaos.hanspace;

import android.os.Binder;
import android.os.Bundle;
import android.os.IBinder;
import android.os.Parcel;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.Surface;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.PrintStream;
import java.lang.reflect.Method;
import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Pure-Java interactive shell-UID helper executed via Shizuku {@code newProcess}
 * using {@code CLASSPATH=<apk> app_process /system/bin com.stradaos.hanspace.BydShellDaemon}.
 *
 * Talks directly to the system {@code autoservice} Binder over stdin/stdout pipes:
 * - Zero FakeContext / permission spoofing
 * - Zero ServiceManager.addService SELinux blocks
 * - Strict Java 8 / minSdk 16 compatible
 */
public final class BydShellDaemon {

    private static IBinder autoSvc;
    private static String autoIface = "";
    private static volatile WindowBridgeBinder windowBridge;
    private static final String WB_DESCRIPTOR = "com.stradaos.hanspace.IWindowBridge";
    private static final int WB_TX_PING = IBinder.FIRST_CALL_TRANSACTION + 0;
    private static final int WB_TX_CREATE_VD = IBinder.FIRST_CALL_TRANSACTION + 1;
    private static final int WB_TX_RESIZE_VD = IBinder.FIRST_CALL_TRANSACTION + 2;
    private static final int WB_TX_SET_SURFACE = IBinder.FIRST_CALL_TRANSACTION + 3;
    private static final int WB_TX_RELEASE_VD = IBinder.FIRST_CALL_TRANSACTION + 4;
    private static final int WB_TX_INJECT_MOTION = IBinder.FIRST_CALL_TRANSACTION + 5;
    private static final int WB_TX_INJECT_KEY = IBinder.FIRST_CALL_TRANSACTION + 6;
    private static final int WB_TX_LAUNCH_ON_DISPLAY = IBinder.FIRST_CALL_TRANSACTION + 7;
    private static final int WB_TX_MOVE_PKG_TO_DISPLAY = IBinder.FIRST_CALL_TRANSACTION + 8;
    private static final int WB_TX_GET_TOP_PKG_ON_DISPLAY = IBinder.FIRST_CALL_TRANSACTION + 9;
    private static final int WB_TX_GET_PREV_STACK_PKG = IBinder.FIRST_CALL_TRANSACTION + 10;
    private static final int WB_TX_IS_MAGIC_APP = IBinder.FIRST_CALL_TRANSACTION + 11;
    private static final int WB_TX_SET_HOME_GUARD = IBinder.FIRST_CALL_TRANSACTION + 12;
    private static boolean navCacheActive = false;
    private static String navCacheIcon = "";
    private static String navCacheSeg = "";
    private static String navCacheRoute = "";
    private static String navCacheRdis = "";
    private static String navCacheRtime = "";
    private static String navCacheEta = "";
    private static String navCacheRoad = "";
    private static String navCacheRoadBuf = "";
    private static String navCacheRoundabout = "";

    private BydShellDaemon() { }

    public static void main(String[] args) {
        PrintStream out = System.out;
        try {
            resolveAutoService();
            out.println("READY uid=" + getMyUid() + " auto=" + (autoSvc != null ? "1" : "0") + " iface=" + autoIface);
            out.flush();

            BufferedReader in = new BufferedReader(new InputStreamReader(System.in, "UTF-8"));
            String line;
            while ((line = in.readLine()) != null) {
                String trimmed = line.trim();
                if (trimmed.length() == 0) continue;
                if ("QUIT".equals(trimmed) || "EXIT".equals(trimmed)) {
                    if (windowBridge != null) windowBridge.releaseAll();
                    out.println("BYE");
                    out.flush();
                    break;
                }
                String reply;
                try {
                    reply = handleCommand(trimmed);
                } catch (Throwable t) {
                    reply = "ERR " + cleanOneLine(t.getClass().getSimpleName() + ": " + t.getMessage());
                }
                out.println(reply);
                out.flush();
            }
        } catch (Throwable t) {
            out.println("ERR fatal:" + cleanOneLine(t.getMessage()));
            out.flush();
        }
        System.exit(0);
    }

    private static int getMyUid() {
        try {
            return android.os.Process.myUid();
        } catch (Throwable ignored) {
            return -1;
        }
    }

    private static void resolveAutoService() {
        try {
            Class<?> sm = Class.forName("android.os.ServiceManager");
            Method getSvc = sm.getMethod("getService", String.class);
            Object obj = getSvc.invoke(null, "autoservice");
            if (obj instanceof IBinder) {
                autoSvc = (IBinder) obj;
                String d = autoSvc.getInterfaceDescriptor();
                autoIface = d != null ? d : "";
            }
        } catch (Throwable ignored) {
            autoSvc = null;
            autoIface = "";
        }
    }

    private static boolean ensureAutoService() {
        if (autoSvc != null && autoSvc.isBinderAlive()) return true;
        resolveAutoService();
        return autoSvc != null;
    }

    static String handleCommand(String line) {
        String[] parts = line.split("\\s+");
        if (parts.length == 0) return "ERR empty";
        String cmd = parts[0].toUpperCase(Locale.US);

        if ("PING".equals(cmd)) {
            return "OK pong uid=" + getMyUid() + " auto=" + (ensureAutoService() ? "1" : "0");
        }
        if ("GET".equals(cmd)) {
            if (parts.length < 4) return "ERR args";
            if (!ensureAutoService()) return "ERR no_autoservice";
            int tx = Integer.parseInt(parts[1]);
            int dev = Integer.parseInt(parts[2]);
            int fid = Integer.parseInt(parts[3]);
            int[] res = transactInt(tx, dev, fid, 0, false);
            return "OK " + res[0] + " " + res[1];
        }
        if ("BATCH".equals(cmd)) {
            if (parts.length < 2) return "ERR args";
            if (!ensureAutoService()) return "ERR no_autoservice";
            int n = Integer.parseInt(parts[1]);
            if (n <= 0 || n > 128 || parts.length < 2 + n * 3) return "ERR batch_args";
            StringBuilder sb = new StringBuilder("OK ").append(n);
            for (int i = 0; i < n; i++) {
                int base = 2 + i * 3;
                try {
                    int tx = Integer.parseInt(parts[base]);
                    int dev = Integer.parseInt(parts[base + 1]);
                    int fid = Integer.parseInt(parts[base + 2]);
                    int[] res = transactInt(tx, dev, fid, 0, false);
                    sb.append(' ').append(res[0]).append(',').append(res[1]);
                } catch (Throwable ignored) {
                    sb.append(" -998,0");
                }
            }
            return sb.toString();
        }
        if ("SET".equals(cmd)) {
            if (parts.length < 4) return "ERR args";
            if (!ensureAutoService()) return "ERR no_autoservice";
            int dev = Integer.parseInt(parts[1]);
            int fid = Integer.parseInt(parts[2]);
            int val = Integer.parseInt(parts[3]);
            int[] res = transactInt(6, dev, fid, val, true);
            return "OK " + res[0] + " " + res[1];
        }
        if ("SETBUF".equals(cmd)) {
            if (parts.length < 4) return "ERR args";
            if (!ensureAutoService()) return "ERR no_autoservice";
            int dev = Integer.parseInt(parts[1]);
            int fid = Integer.parseInt(parts[2]);
            byte[] bytes = hexToBytes(parts[3]);
            int[] res = transactBuffer(dev, fid, bytes);
            return "OK " + res[0] + " " + res[1];
        }
        if ("COPY_ENERGY".equals(cmd)) {
            if (parts.length < 2) return "ERR args";
            return copyEnergyDb(line.substring(cmd.length()).trim());
        }
        if ("DISPLAYS".equals(cmd)) {
            return runSimpleShell("dumpsys display | grep -E 'DisplayDeviceInfo|mDisplayId=|mLayerStack=' | head -n 48");
        }
        if ("PROJECT".equals(cmd)) {
            if (parts.length < 3) return "ERR args";
            String pkg = parts[1].replaceAll("[^a-zA-Z0-9._/]", "");
            int displayId = Integer.parseInt(parts[2]);
            if (pkg.length() == 0 || displayId <= 0) return "ERR bad_project_args";
            return runSimpleShell("monkey -p " + pkg + " -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1; "
                + "am start --display " + displayId + " -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -p " + pkg + " 2>&1");
        }
        if ("DIAG_PROP".equals(cmd)) {
            String taskBk = readProp("sys.diagmgrsrv.task_bk");
            String svc = readProp("init.svc.diagnosticsrv");
            String ota = readProp("persist.sys.ota.diagnostic");
            return "OK " + cleanToken(taskBk) + " " + cleanToken(svc) + " " + cleanToken(ota);
        }
        if ("FIDS".equals(cmd)) {
            return dumpBydFeatureIds();
        }
        if ("NAV_LOG".equals(cmd)) {
            return readNavLogFast();
        }
        if ("BRIDGE".equals(cmd)) {
            String pkg = parts.length >= 2 ? parts[1].replaceAll("[^a-zA-Z0-9._]", "") : "com.stradaos.hanspace";
            return pushWindowBridgeToApp(pkg);
        }
        return "ERR unknown_cmd";
    }

    private static String dumpBydFeatureIds() {
        String[] classNames = {
            "android.hardware.bydauto.BYDAutoFeatureIds",
            "bydservice.android.hardware.bydauto.BYDAutoFeatureIds",
            "android.hardware.bydauto.BYDAutoConstants",
            "bydservice.android.hardware.bydauto.BYDAutoConstants"
        };
        java.util.LinkedHashMap<String, Integer> map = new java.util.LinkedHashMap<String, Integer>();
        for (int i = 0; i < classNames.length; i++) {
            try {
                Class<?> root = Class.forName(classNames[i]);
                // Collect nested classes first (more authoritative on DiLink 4.0/5.0)
                Class<?>[] nested = root.getDeclaredClasses();
                if (nested != null) {
                    for (int j = 0; j < nested.length; j++) {
                        collectIntFields(nested[j], map);
                    }
                }
                collectIntFields(root, map);
            } catch (Throwable ignored) { }
        }
        if (map.isEmpty()) return "OK";
        StringBuilder sb = new StringBuilder("OK");
        for (java.util.Map.Entry<String, Integer> e : map.entrySet()) {
            sb.append(' ').append(e.getKey()).append('=').append(e.getValue().intValue());
        }
        return sb.toString();
    }

    private static void collectIntFields(Class<?> cls, java.util.Map<String, Integer> out) {
        if (cls == null) return;
        try {
            java.lang.reflect.Field[] fields = cls.getDeclaredFields();
            for (int i = 0; i < fields.length; i++) {
                java.lang.reflect.Field f = fields[i];
                if ((f.getModifiers() & java.lang.reflect.Modifier.STATIC) == 0) continue;
                Class<?> t = f.getType();
                if (t != int.class && t != Integer.class) continue;
                String name = f.getName();
                if (!isRelevantFidName(name)) continue;
                if (out.containsKey(name)) continue;
                try {
                    f.setAccessible(true);
                    int v = f.getInt(null);
                    out.put(name, Integer.valueOf(v));
                } catch (Throwable ignored) { }
            }
        } catch (Throwable ignored) { }
    }

    private static boolean isRelevantFidName(String name) {
        if (name == null || name.length() == 0) return false;
        return name.startsWith("AC_")
            || name.startsWith("BODYWORK_")
            || name.startsWith("SET_DRIVER_SEAT")
            || name.startsWith("SET_PASSENGER_SEAT")
            || name.startsWith("SET_STEERING_")
            || name.startsWith("SET_INSIDE_LIGHT")
            || name.startsWith("SET_INTERIOR_ATMOSPHERE")
            || name.startsWith("SET_VOICE_CTRL")
            || name.startsWith("LIGHT_")
            || name.startsWith("BYDAUTO_DEVICE_");
    }

    private static int[] transactInt(int tx, int dev, int fid, int val, boolean writeVal) {
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(autoIface);
            data.writeInt(dev);
            data.writeInt(fid);
            if (writeVal) data.writeInt(val);
            autoSvc.transact(tx, data, reply, 0);
            int avail = reply.dataAvail();
            int status = avail >= 4 ? reply.readInt() : -999;
            int retInt = avail >= 8 ? reply.readInt() : 0;
            return new int[]{status, retInt};
        } catch (Throwable t) {
            return new int[]{-999, 0};
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    private static int[] transactBuffer(int dev, int fid, byte[] bytes) {
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(autoIface);
            data.writeInt(dev);
            data.writeInt(fid);
            data.writeByteArray(bytes != null ? bytes : new byte[0]);
            autoSvc.transact(14, data, reply, 0);
            int avail = reply.dataAvail();
            int status = avail >= 4 ? reply.readInt() : -999;
            int retInt = avail >= 8 ? reply.readInt() : 0;
            return new int[]{status, retInt};
        } catch (Throwable t) {
            return new int[]{-999, 0};
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    private static String copyEnergyDb(String destPath) {
        if (destPath == null || destPath.length() == 0) return "ERR dest_empty";
        String[] dirs = {"/storage/emulated/0/energydata", "/sdcard/energydata"};
        String[] names = {"EC_database.db", "energydata.db", "energy.db", "EnergyConsumption.db"};
        File src = null;
        for (int i = 0; i < dirs.length && src == null; i++) {
            File d = new File(dirs[i]);
            for (int j = 0; j < names.length; j++) {
                File f = new File(d, names[j]);
                if (f.exists() && f.isFile() && f.length() > 0) {
                    src = f;
                    break;
                }
            }
            if (src == null && d.isDirectory()) {
                File[] list = d.listFiles();
                if (list != null) {
                    for (int k = 0; k < list.length; k++) {
                        if (list[k].isFile() && list[k].getName().toLowerCase(Locale.US).endsWith(".db")) {
                            src = list[k];
                            break;
                        }
                    }
                }
            }
        }
        if (src == null) return "ERR not_found";
        File dst = new File(destPath);
        File parent = dst.getParentFile();
        if (parent != null && !parent.exists()) parent.mkdirs();
        copyFile(src, dst);
        File wal = new File(src.getAbsolutePath() + "-wal");
        if (wal.exists()) copyFile(wal, new File(destPath + "-wal"));
        File shm = new File(src.getAbsolutePath() + "-shm");
        if (shm.exists()) copyFile(shm, new File(destPath + "-shm"));
        return "OK " + dst.length() + " " + src.lastModified() + " " + src.getAbsolutePath();
    }

    private static void copyFile(File src, File dst) {
        InputStream in = null;
        OutputStream out = null;
        try {
            in = new FileInputStream(src);
            out = new FileOutputStream(dst);
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
            }
            out.flush();
        } catch (Throwable ignored) {
        } finally {
            if (in != null) try { in.close(); } catch (Throwable ignored) { }
            if (out != null) try { out.close(); } catch (Throwable ignored) { }
        }
    }

    private static String readNavLogFast() {
        Process p = null;
        BufferedReader br = null;
        try {
            p = Runtime.getRuntime().exec(new String[]{"logcat", "-d", "-t", "250", "-s", "AmapService:D", "AbsBYDAutoDevice:D"});
            br = new BufferedReader(new InputStreamReader(p.getInputStream(), "UTF-8"));
            Boolean latestActive = null;
            String line;
            while ((line = br.readLine()) != null) {
                if (line.indexOf("6dc00826") >= 0) continue;
                if (line.indexOf("mIsBYDMapNaving=") >= 0 || line.indexOf("mIsGAODENaving=") >= 0) {
                    boolean active = line.indexOf("mIsBYDMapNaving=true") >= 0 || line.indexOf("mIsGAODENaving=true") >= 0;
                    latestActive = Boolean.valueOf(active);
                    if (!active) {
                        clearNavCache();
                    }
                    continue;
                }
                if (line.indexOf("NEW_ICON:") >= 0) navCacheIcon = line.trim();
                else if (line.indexOf("SEG_REMAIN_DIS:") >= 0 && line.indexOf("NEXT_SEG_REMAIN_DIS:") < 0) navCacheSeg = line.trim();
                else if (line.indexOf("ROUTE_REMAIN_DIS:") >= 0) navCacheRoute = line.trim();
                else if (line.indexOf("ROUTE_REMAIN_DIS_AUTO:") >= 0) navCacheRdis = line.trim();
                else if (line.indexOf("ROUTE_REMAIN_TIME_AUTO:") >= 0) navCacheRtime = line.trim();
                else if (line.indexOf("ETA_TEXT string:") >= 0) navCacheEta = line.trim();
                else if (line.indexOf("NEXT_ROAD_NAME:") >= 0 && line.indexOf("NEXT_NEXT_ROAD_NAME:") < 0) navCacheRoad = line.trim();
                else if (line.indexOf("ROUNG_ABOUT_NUM:") >= 0 && line.indexOf("NEXT_ROUNG_ABOUT_NUM:") < 0) navCacheRoundabout = line.trim();
                else if (line.indexOf("43fa1008") >= 0 && line.indexOf("bufferDataValue is [") >= 0) navCacheRoadBuf = line.trim();
                else if (line.indexOf("43f01018") >= 0 || line.indexOf("4ca00008") >= 0) {
                    if (navCacheSeg.length() == 0 || line.indexOf("intValue is ") >= 0) navCacheSeg = line.trim();
                } else if (line.indexOf("43e0003a") >= 0 && navCacheIcon.length() == 0) {
                    navCacheIcon = line.trim();
                }
            }
            p.waitFor();
            if (latestActive != null) {
                navCacheActive = latestActive.booleanValue();
            }
            if (!navCacheActive) {
                return latestActive != null
                    ? "OK mIsBYDMapNaving=false,mIsGAODENaving=false"
                    : "OK";
            }
            StringBuilder sb = new StringBuilder("OK ");
            appendPipe(sb, navCacheIcon);
            appendPipe(sb, navCacheSeg);
            appendPipe(sb, navCacheRoute);
            appendPipe(sb, navCacheRdis);
            appendPipe(sb, navCacheRtime);
            appendPipe(sb, navCacheEta);
            appendPipe(sb, navCacheRoad);
            appendPipe(sb, navCacheRoadBuf);
            appendPipe(sb, navCacheRoundabout);
            appendPipe(sb, "mIsBYDMapNaving=true,mIsGAODENaving=false");
            return cleanOneLine(sb.toString());
        } catch (Throwable t) {
            return "ERR " + cleanOneLine(t.getMessage());
        } finally {
            if (br != null) try { br.close(); } catch (Throwable ignored) { }
            if (p != null) try { p.destroy(); } catch (Throwable ignored) { }
        }
    }

    private static void clearNavCache() {
        navCacheActive = false;
        navCacheIcon = "";
        navCacheSeg = "";
        navCacheRoute = "";
        navCacheRdis = "";
        navCacheRtime = "";
        navCacheEta = "";
        navCacheRoad = "";
        navCacheRoadBuf = "";
        navCacheRoundabout = "";
    }

    private static void appendPipe(StringBuilder sb, String s) {
        if (s == null || s.length() == 0) return;
        if (sb.length() > 3) sb.append(" | ");
        sb.append(s);
    }

    private static String pushWindowBridgeToApp(String pkg) {
        if (pkg == null || pkg.length() == 0) return "ERR empty_pkg";
        try {
            if (windowBridge == null) {
                windowBridge = new WindowBridgeBinder();
            }
            Class<?> sm = Class.forName("android.os.ServiceManager");
            Method getSvc = sm.getMethod("getService", String.class);
            IBinder amB = (IBinder) getSvc.invoke(null, "activity");
            Object am = Class.forName("android.app.IActivityManager$Stub")
                    .getMethod("asInterface", IBinder.class).invoke(null, amB);
            String authority = pkg + ".shizuku";
            IBinder token = new Binder();
            Object holder = null;
            try {
                Method m4 = am.getClass().getMethod("getContentProviderExternal",
                        String.class, int.class, IBinder.class, String.class);
                holder = m4.invoke(am, authority, Integer.valueOf(0), token, "han_wb");
            } catch (NoSuchMethodException e) {
                Method m3 = am.getClass().getMethod("getContentProviderExternal",
                        String.class, int.class, IBinder.class);
                holder = m3.invoke(am, authority, Integer.valueOf(0), token);
            }
            if (holder == null) return "ERR no_provider_holder";
            try {
                Object provider = holder.getClass().getField("provider").get(holder);
                if (provider == null) return "ERR null_provider";
                Bundle extras = new Bundle();
                if (android.os.Build.VERSION.SDK_INT >= 18) {
                    extras.putBinder("hanspace.extra.WINDOW_BINDER", windowBridge);
                }
                boolean called = false;
                Method[] methods = provider.getClass().getMethods();
                for (int i = 0; i < methods.length; i++) {
                    Method m = methods[i];
                    if (!"call".equals(m.getName())) continue;
                    Class<?>[] pt = m.getParameterTypes();
                    if (pt.length == 5 && pt[0] == String.class && pt[1] == String.class
                            && pt[2] == String.class && pt[3] == String.class && pt[4] == Bundle.class) {
                        m.invoke(provider, "com.android.shell", authority, "sendWindowBridge", null, extras);
                        called = true;
                        break;
                    }
                }
                if (!called) {
                    for (int i = 0; i < methods.length; i++) {
                        Method m = methods[i];
                        if (!"call".equals(m.getName())) continue;
                        Class<?>[] pt = m.getParameterTypes();
                        if (pt.length == 4 && pt[0] == String.class && pt[1] == String.class
                                && pt[2] == String.class && pt[3] == Bundle.class) {
                            m.invoke(provider, "com.android.shell", "sendWindowBridge", null, extras);
                            called = true;
                            break;
                        }
                    }
                }
                return called ? "OK bridge_sent" : "ERR no_call_overload";
            } finally {
                try {
                    Method rm = am.getClass().getMethod("removeContentProviderExternalAsUser",
                            String.class, IBinder.class, int.class);
                    rm.invoke(am, authority, token, Integer.valueOf(0));
                } catch (Throwable ignored) {
                    try {
                        Method rm2 = am.getClass().getMethod("removeContentProviderExternal",
                                String.class, IBinder.class);
                        rm2.invoke(am, authority, token);
                    } catch (Throwable ignored2) { }
                }
            }
        } catch (Throwable t) {
            Throwable c = t.getCause() != null ? t.getCause() : t;
            return "ERR " + cleanOneLine(c.getClass().getSimpleName() + ":" + c.getMessage());
        }
    }

    private static final class VdEntry {
        final int displayId;
        final Object cbObj;
        VdEntry(int displayId, Object cbObj) {
            this.displayId = displayId;
            this.cbObj = cbObj;
        }
    }

    private static final class WindowBridgeBinder extends Binder {
        private final ConcurrentHashMap<Integer, VdEntry> vds = new ConcurrentHashMap<Integer, VdEntry>();
        private Object dmSvc;
        private Object imSvc;
        private Object mwSvc;
        private Method mMwIsMagic;
        private Method mMwGetState;
        private Class<?> cbIface;
        private volatile boolean homeGuardEnabled = false;
        private volatile String homeGuardPkg = "";
        private volatile long homeGuardPauseUntilMs = 0L;
        private volatile Thread homeGuardThread;
        private volatile Process homeGuardProc;
        private Method mCreateVd;
        private Method mResizeVd;
        private Method mSetSurface;
        private Method mReleaseVd;
        private Method mInject;
        private Method mMotionSetDisp;
        private Method mKeySetDisp;

        private synchronized boolean ensureServices() {
            if (dmSvc != null && imSvc != null) return true;
            try {
                Class<?> sm = Class.forName("android.os.ServiceManager");
                Method getSvc = sm.getMethod("getService", String.class);
                IBinder dmB = (IBinder) getSvc.invoke(null, "display");
                dmSvc = Class.forName("android.hardware.display.IDisplayManager$Stub")
                        .getMethod("asInterface", IBinder.class).invoke(null, dmB);
                cbIface = Class.forName("android.hardware.display.IVirtualDisplayCallback");
                Method[] dms = dmSvc.getClass().getMethods();
                for (int i = 0; i < dms.length; i++) {
                    String n = dms[i].getName();
                    if ("createVirtualDisplay".equals(n)) mCreateVd = dms[i];
                    else if ("resizeVirtualDisplay".equals(n)) mResizeVd = dms[i];
                    else if ("setVirtualDisplaySurface".equals(n)) mSetSurface = dms[i];
                    else if ("releaseVirtualDisplay".equals(n)) mReleaseVd = dms[i];
                }
                IBinder imB = (IBinder) getSvc.invoke(null, "input");
                imSvc = Class.forName("android.hardware.input.IInputManager$Stub")
                        .getMethod("asInterface", IBinder.class).invoke(null, imB);
                mInject = imSvc.getClass().getMethod("injectInputEvent", android.view.InputEvent.class, int.class);
                mMotionSetDisp = MotionEvent.class.getMethod("setDisplayId", int.class);
                mKeySetDisp = KeyEvent.class.getMethod("setDisplayId", int.class);
                try {
                    IBinder mwB = (IBinder) getSvc.invoke(null, "magicwindow");
                    if (mwB != null) {
                        mwSvc = Class.forName("android.view.IMagicWindowManager$Stub")
                                .getMethod("asInterface", IBinder.class).invoke(null, mwB);
                        mMwIsMagic = mwSvc.getClass().getMethod("isMagicApp", String.class);
                        mMwGetState = mwSvc.getClass().getMethod("getFeatureState");
                    }
                } catch (Throwable ignored) { }
                return dmSvc != null && imSvc != null && mCreateVd != null;
            } catch (Throwable ignored) {
                return false;
            }
        }

        private Object createCallbackStub() throws Exception {
            Binder rawCb = new Binder() {
                @Override
                protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) {
                    return true;
                }
            };
            rawCb.attachInterface(null, "android.hardware.display.IVirtualDisplayCallback");
            return Class.forName("android.hardware.display.IVirtualDisplayCallback$Stub")
                    .getMethod("asInterface", IBinder.class).invoke(null, rawCb);
        }

        void releaseAll() {
            stopHomeGuard();
            for (Integer id : vds.keySet()) {
                releaseVd(id.intValue());
            }
        }

        private synchronized void configureHomeGuard(boolean enabled, String pkg, long pauseMs) {
            if (pkg != null && pkg.trim().length() > 0) {
                homeGuardPkg = pkg.replaceAll("[^a-zA-Z0-9._]", "");
            }
            if (pauseMs > 0L) {
                homeGuardPauseUntilMs = SystemClock.elapsedRealtime() + pauseMs;
            } else if (enabled) {
                homeGuardPauseUntilMs = 0L;
            }
            homeGuardEnabled = enabled;
            if (enabled && homeGuardPkg.length() > 0) {
                startHomeGuardLocked();
            } else if (!enabled) {
                stopHomeGuard();
            }
        }

        private void startHomeGuardLocked() {
            if (homeGuardThread != null && homeGuardThread.isAlive()) return;
            Thread t = new Thread(new Runnable() {
                @Override
                public void run() {
                    while (homeGuardEnabled) {
                        Process p = null;
                        BufferedReader br = null;
                        try {
                            // Zero-CPU kernel-blocking stream of BYD WindowManager HOME key events
                            p = Runtime.getRuntime().exec(new String[]{"logcat", "-T", "1", "-s", "WindowManager:I"});
                            homeGuardProc = p;
                            br = new BufferedReader(new InputStreamReader(p.getInputStream(), "UTF-8"));
                            String line;
                            long lastFireMs = 0L;
                            while (homeGuardEnabled && (line = br.readLine()) != null) {
                                if (line.indexOf("startDockOrHome fromHomeKey = true") >= 0
                                        || line.indexOf("sendCloseSystemWindows reason = homekey") >= 0) {
                                    long now = SystemClock.elapsedRealtime();
                                    if (now < homeGuardPauseUntilMs) continue;
                                    if (now - lastFireMs < 350L) continue;
                                    lastFireMs = now;
                                    final String target = homeGuardPkg;
                                    if (target != null && target.length() > 0) {
                                        // Launch HanSpace immediately + 180ms race-win check against com.android.launcher3
                                        final String homeCmd = "am start --display 0 -f 0x30020000 --ez hanspace_from_home true -n "
                                                + target + "/.HanSpaceActivity >/dev/null 2>&1";
                                        runShellRaw(homeCmd);
                                        new Thread(new Runnable() {
                                            public void run() {
                                                try { Thread.sleep(180L); } catch (InterruptedException ignored) { }
                                                if (!homeGuardEnabled || SystemClock.elapsedRealtime() < homeGuardPauseUntilMs) return;
                                                String top = findTopPkgOnDisplay(0);
                                                if (!target.equals(top)) {
                                                    runShellRaw(homeCmd);
                                                }
                                            }
                                        }, "HanHomeVerify").start();
                                    }
                                }
                            }
                        } catch (Throwable ignored) {
                        } finally {
                            if (br != null) try { br.close(); } catch (Throwable ignored) { }
                            if (p != null) try { p.destroy(); } catch (Throwable ignored) { }
                            homeGuardProc = null;
                        }
                        if (homeGuardEnabled) {
                            try { Thread.sleep(1000L); } catch (InterruptedException ignored) { break; }
                        }
                    }
                }
            }, "HanHomeGuardLogcat");
            t.setDaemon(true);
            homeGuardThread = t;
            t.start();
        }

        private synchronized void stopHomeGuard() {
            homeGuardEnabled = false;
            Process p = homeGuardProc;
            homeGuardProc = null;
            if (p != null) {
                try { p.destroy(); } catch (Throwable ignored) { }
            }
            homeGuardThread = null;
        }

        private int createVd(String name, int w, int h, int dpi, Surface surface) {
            if (!ensureServices() || surface == null) return -1;
            try {
                Object cb = createCallbackStub();
                String unique = (name != null ? name : "han_vd") + "_" + System.nanoTime();
                // PUBLIC(1) | OWN_CONTENT_ONLY(8) | SUPPORTS_TOUCH(64) = 73.
                // Intentionally OMIT bit 512 (SHOULD_SHOW_SYSTEM_DECORATIONS) so no black BYD NavBar appears.
                // For portrait phone floats (han_phone_float), ADD bit 256 (DESTROY_CONTENT_ON_REMOVAL = 329)
                // so tapping Close (X) cleanly closes the floating app instead of dumping it fullscreen onto display 0!
                boolean destroyOnRemove = name != null && name.contains("phone");
                int[] flagOrder = destroyOnRemove ? new int[]{329, 73, 72, 8} : new int[]{73, 72, 8};
                for (int i = 0; i < flagOrder.length; i++) {
                    try {
                        Object[] args = buildCreateVdArgs(cb, name, w, h, dpi, surface, flagOrder[i], unique + "_" + i);
                        int id = ((Integer) mCreateVd.invoke(dmSvc, args)).intValue();
                        if (id > 0) {
                            vds.put(Integer.valueOf(id), new VdEntry(id, cb));
                            return id;
                        }
                    } catch (Throwable ignored) { }
                }
            } catch (Throwable ignored) { }
            return -1;
        }

        private Object[] buildCreateVdArgs(Object cb, String name, int w, int h, int dpi,
                                           Surface surface, int flags, String unique) {
            Class<?>[] pt = mCreateVd.getParameterTypes();
            if (pt.length == 10) {
                return new Object[]{cb, null, "com.android.shell", name,
                    Integer.valueOf(w), Integer.valueOf(h), Integer.valueOf(dpi),
                    surface, Integer.valueOf(flags), unique};
            }
            // Fallback for 9-arg signature (Android 8/9)
            return new Object[]{cb, null, "com.android.shell", name,
                Integer.valueOf(w), Integer.valueOf(h), Integer.valueOf(dpi),
                surface, Integer.valueOf(flags)};
        }

        private boolean resizeVd(int displayId, int w, int h, int dpi) {
            VdEntry e = vds.get(Integer.valueOf(displayId));
            if (e == null || mResizeVd == null) return false;
            try {
                mResizeVd.invoke(dmSvc, e.cbObj, Integer.valueOf(w), Integer.valueOf(h), Integer.valueOf(dpi));
                return true;
            } catch (Throwable ignored) {
                return false;
            }
        }

        private boolean setSurface(int displayId, Surface surface) {
            VdEntry e = vds.get(Integer.valueOf(displayId));
            if (e == null || mSetSurface == null) return false;
            try {
                mSetSurface.invoke(dmSvc, e.cbObj, surface);
                return true;
            } catch (Throwable ignored) {
                return false;
            }
        }

        private void releaseVd(int displayId) {
            VdEntry e = vds.remove(Integer.valueOf(displayId));
            if (e == null || mReleaseVd == null) return;
            try {
                mReleaseVd.invoke(dmSvc, e.cbObj);
            } catch (Throwable ignored) { }
        }

        private void injectMotion(int displayId, MotionEvent ev) {
            if (ev == null || !ensureServices()) return;
            try {
                ev.setSource(InputDevice.SOURCE_TOUCHSCREEN);
                if (mMotionSetDisp != null) mMotionSetDisp.invoke(ev, Integer.valueOf(displayId));
                mInject.invoke(imSvc, ev, Integer.valueOf(0));
            } catch (Throwable ignored) {
            } finally {
                try { ev.recycle(); } catch (Throwable ignored) { }
            }
        }

        private void injectKey(int displayId, int keyCode) {
            if (!ensureServices()) return;
            try {
                long now = SystemClock.uptimeMillis();
                KeyEvent down = new KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0, 0,
                        -1, 0, 0, InputDevice.SOURCE_KEYBOARD);
                KeyEvent up = new KeyEvent(now, now + 20L, KeyEvent.ACTION_UP, keyCode, 0, 0,
                        -1, 0, 0, InputDevice.SOURCE_KEYBOARD);
                if (mKeySetDisp != null) {
                    mKeySetDisp.invoke(down, Integer.valueOf(displayId));
                    mKeySetDisp.invoke(up, Integer.valueOf(displayId));
                }
                mInject.invoke(imSvc, down, Integer.valueOf(0));
                mInject.invoke(imSvc, up, Integer.valueOf(0));
            } catch (Throwable ignored) { }
        }

        private int[] findStackAndDisplayForPackage(String pkg) {
            if (pkg == null || pkg.length() == 0) return new int[]{-1, -1};
            String out = runShellRaw("am stack list");
            if (out == null || out.length() == 0) return new int[]{-1, -1};
            String needleA = ": " + pkg + "/";
            String needleB = "ComponentInfo{" + pkg + "/";
            int curStack = -1;
            int curDisp = -1;
            String[] lines = out.split("\n");
            for (int i = 0; i < lines.length; i++) {
                String ln = lines[i].trim();
                if (ln.startsWith("Stack id=")) {
                    curStack = -1;
                    curDisp = -1;
                    String[] toks = ln.split("\\s+");
                    for (int t = 0; t < toks.length; t++) {
                        if (toks[t].startsWith("id=")) {
                            try { curStack = Integer.parseInt(toks[t].substring(3)); } catch (Throwable ignored) { }
                        } else if (toks[t].startsWith("displayId=")) {
                            try { curDisp = Integer.parseInt(toks[t].substring(10)); } catch (Throwable ignored) { }
                        }
                    }
                } else if (curStack > 0 && (ln.contains(needleA) || ln.contains(needleB))) {
                    return new int[]{curStack, curDisp};
                }
            }
            return new int[]{-1, -1};
        }

        private int findStackForPackage(String pkg) {
            return findStackAndDisplayForPackage(pkg)[0];
        }

        private String findTopPkgOnDisplay(int displayId) {
            String out = runShellRaw("am stack list");
            if (out == null || out.length() == 0) return "";
            String dispTag = "displayId=" + displayId;
            boolean inDisp = false;
            String[] lines = out.split("\n");
            for (int i = 0; i < lines.length; i++) {
                String ln = lines[i].trim();
                if (ln.startsWith("Stack id=")) {
                    inDisp = ln.contains(dispTag);
                } else if (inDisp && ln.startsWith("taskId=") && ln.contains("visible=true")) {
                    int ci = ln.indexOf("ComponentInfo{");
                    if (ci >= 0) {
                        int slash = ln.indexOf('/', ci + 14);
                        if (slash > ci + 14) return ln.substring(ci + 14, slash);
                    }
                }
            }
            return "";
        }

        /**
         * Returns the topmost real app package sitting immediately behind {@code excludePkg} on displayId=0.
         * Enables reliable navigation-return detection even if AccessibilityService is disabled/unbound.
         */
        private String findPrevDisplay0Pkg(String excludePkg) {
            String out = runShellRaw("am stack list");
            if (out == null || out.length() == 0) return "";
            String ex = excludePkg != null ? excludePkg.trim() : "";
            boolean inDisp0 = false;
            String[] lines = out.split("\n");
            for (int i = 0; i < lines.length; i++) {
                String ln = lines[i].trim();
                if (ln.startsWith("Stack id=")) {
                    inDisp0 = ln.contains("displayId=0");
                } else if (inDisp0 && ln.startsWith("taskId=")) {
                    int ci = ln.indexOf("ComponentInfo{");
                    if (ci < 0) continue;
                    int slash = ln.indexOf('/', ci + 14);
                    if (slash <= ci + 14) continue;
                    String pkg = ln.substring(ci + 14, slash);
                    if (pkg.length() == 0 || pkg.equals(ex)) continue;
                    if ("android".equals(pkg)
                            || "com.android.systemui".equals(pkg)
                            || "com.byd.systemui".equals(pkg)
                            || "com.sfcar.launcher".equals(pkg)
                            || "com.byd.launcher".equals(pkg)
                            || "com.byd.launchermap".equals(pkg)
                            || "com.android.launcher3".equals(pkg)) {
                        continue;
                    }
                    return pkg;
                }
            }
            return "";
        }

        /** Read-only query to BYD IMagicWindowManager: true if PXSJ/HPSX active and pkg is in its 50%-center list. */
        private boolean isMagicWindowApp(String pkg) {
            if (pkg == null || pkg.length() == 0 || !ensureServices()) return false;
            if (mwSvc == null || mMwIsMagic == null || mMwGetState == null) return false;
            try {
                int st = ((Integer) mMwGetState.invoke(mwSvc)).intValue();
                if (st <= 0) return false;
                return Boolean.TRUE.equals(mMwIsMagic.invoke(mwSvc, pkg));
            } catch (Throwable ignored) {
                return false;
            }
        }

        private boolean movePkgToDisplay(String pkg, int targetDisplayId) {
            String safePkg = pkg != null ? pkg.replaceAll("[^a-zA-Z0-9._]", "") : "";
            if (safePkg.length() == 0) return false;
            int[] info = findStackAndDisplayForPackage(safePkg);
            if (info[0] > 0) {
                if (info[1] != targetDisplayId) {
                    runShellRaw("am display move-stack " + info[0] + " " + targetDisplayId);
                }
                return true;
            }
            if (targetDisplayId > 0) {
                return launchOnDisplay(targetDisplayId, safePkg, "");
            }
            return false;
        }

        private boolean launchOnDisplay(int displayId, String pkg, String component) {
            String safePkg = pkg != null ? pkg.replaceAll("[^a-zA-Z0-9._]", "") : "";
            String safeCmp = component != null ? component.replaceAll("[^a-zA-Z0-9._/$]", "") : "";
            if (safePkg.length() == 0 && safeCmp.length() == 0) return false;
            boolean magic = isMagicWindowApp(safePkg);
            int[] existing = findStackAndDisplayForPackage(safePkg);
            // If a BYD MagicWindow app (e.g. Quark, WeChat, Xiaohongshu) already had a task on display 0,
            // moving that task inherits display-0's 956x990 SizeCompat frame. Force-stop its stale display-0
            // activity first so it boots fresh onto our 1440x1280 portrait VirtualDisplay at full 720x1280!
            if (magic && existing[0] > 0 && existing[1] != displayId) {
                runShellRaw("am force-stop " + safePkg);
                try { Thread.sleep(160L); } catch (InterruptedException ignored) { }
            } else if (existing[0] > 0 && existing[1] != displayId) {
                runShellRaw("am display move-stack " + existing[0] + " " + displayId);
            }
            // FLAG_ACTIVITY_NEW_TASK | FLAG_ACTIVITY_CLEAR_TASK (0x10008000) for MagicWindow fresh geometry,
            // FLAG_ACTIVITY_NEW_TASK (0x10000000) otherwise.
            String flagsHex = magic ? "0x10008000" : "0x10000000";
            String cmd;
            if (safeCmp.length() > 0 && safeCmp.contains("/")) {
                cmd = "am start --display " + displayId
                    + " -f " + flagsHex + " -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -n "
                    + safeCmp + " 2>&1";
            } else {
                cmd = "am start --display " + displayId
                    + " -f " + flagsHex + " -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -p "
                    + safePkg + " 2>&1";
            }
            String res = runShellRaw(cmd);
            if (res != null && (res.contains("Error") || res.contains("Exception"))) {
                runShellRaw("monkey -p " + safePkg + " -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1");
            }
            // Recapture trampoline / splash-redirected stacks (e.g. Quark MainActivity -> BrowserActivity on display 0)
            long[] delays = {260L, 420L, 580L};
            for (int attempt = 0; attempt < delays.length; attempt++) {
                try { Thread.sleep(delays[attempt]); } catch (InterruptedException ignored) { break; }
                int[] info = findStackAndDisplayForPackage(safePkg);
                if (info[0] > 0) {
                    if (info[1] == displayId) return true;
                    runShellRaw("am display move-stack " + info[0] + " " + displayId);
                }
            }
            int[] finalInfo = findStackAndDisplayForPackage(safePkg);
            return finalInfo[0] > 0;
        }

        private static String runShellRaw(String cmd) {
            Process p = null;
            BufferedReader br = null;
            try {
                p = Runtime.getRuntime().exec(new String[]{"sh", "-c", cmd});
                br = new BufferedReader(new InputStreamReader(p.getInputStream(), "UTF-8"));
                StringBuilder sb = new StringBuilder();
                String line;
                while ((line = br.readLine()) != null) {
                    sb.append(line).append('\n');
                }
                p.waitFor();
                return sb.toString();
            } catch (Throwable ignored) {
                return "";
            } finally {
                if (br != null) try { br.close(); } catch (Throwable ignored) { }
                if (p != null) try { p.destroy(); } catch (Throwable ignored) { }
            }
        }

        @Override
        protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) {
            try {
                if (code == INTERFACE_TRANSACTION) {
                    if (reply != null) reply.writeString(WB_DESCRIPTOR);
                    return true;
                }
                data.enforceInterface(WB_DESCRIPTOR);
                switch (code) {
                    case WB_TX_PING:
                        reply.writeNoException();
                        reply.writeInt(1);
                        return true;
                    case WB_TX_CREATE_VD: {
                        String name = data.readString();
                        int w = data.readInt();
                        int h = data.readInt();
                        int dpi = data.readInt();
                        Surface surf = Surface.CREATOR.createFromParcel(data);
                        int id = createVd(name, w, h, dpi, surf);
                        reply.writeNoException();
                        reply.writeInt(id);
                        return true;
                    }
                    case WB_TX_RESIZE_VD: {
                        int id = data.readInt();
                        int w = data.readInt();
                        int h = data.readInt();
                        int dpi = data.readInt();
                        boolean ok = resizeVd(id, w, h, dpi);
                        reply.writeNoException();
                        reply.writeInt(ok ? 1 : 0);
                        return true;
                    }
                    case WB_TX_SET_SURFACE: {
                        int id = data.readInt();
                        int hasSurf = data.readInt();
                        Surface surf = hasSurf != 0 ? Surface.CREATOR.createFromParcel(data) : null;
                        boolean ok = setSurface(id, surf);
                        reply.writeNoException();
                        reply.writeInt(ok ? 1 : 0);
                        return true;
                    }
                    case WB_TX_RELEASE_VD: {
                        int id = data.readInt();
                        releaseVd(id);
                        reply.writeNoException();
                        return true;
                    }
                    case WB_TX_INJECT_MOTION: {
                        int id = data.readInt();
                        MotionEvent ev = MotionEvent.CREATOR.createFromParcel(data);
                        injectMotion(id, ev);
                        return true;
                    }
                    case WB_TX_INJECT_KEY: {
                        int id = data.readInt();
                        int keyCode = data.readInt();
                        injectKey(id, keyCode);
                        return true;
                    }
                    case WB_TX_LAUNCH_ON_DISPLAY: {
                        int id = data.readInt();
                        String pkg = data.readString();
                        String cmp = data.readString();
                        boolean ok = launchOnDisplay(id, pkg, cmp);
                        reply.writeNoException();
                        reply.writeInt(ok ? 1 : 0);
                        return true;
                    }
                    case WB_TX_MOVE_PKG_TO_DISPLAY: {
                        String pkg = data.readString();
                        int targetId = data.readInt();
                        boolean ok = movePkgToDisplay(pkg, targetId);
                        reply.writeNoException();
                        reply.writeInt(ok ? 1 : 0);
                        return true;
                    }
                    case WB_TX_GET_TOP_PKG_ON_DISPLAY: {
                        int id = data.readInt();
                        String top = findTopPkgOnDisplay(id);
                        reply.writeNoException();
                        reply.writeString(top);
                        return true;
                    }
                    case WB_TX_GET_PREV_STACK_PKG: {
                        String exPkg = data.readString();
                        String prev = findPrevDisplay0Pkg(exPkg);
                        reply.writeNoException();
                        reply.writeString(prev);
                        return true;
                    }
                    case WB_TX_IS_MAGIC_APP: {
                        String pkg = data.readString();
                        boolean magic = isMagicWindowApp(pkg);
                        reply.writeNoException();
                        reply.writeInt(magic ? 1 : 0);
                        return true;
                    }
                    case WB_TX_SET_HOME_GUARD: {
                        boolean en = data.readInt() != 0;
                        String pkg = data.readString();
                        long pauseMs = data.readLong();
                        configureHomeGuard(en, pkg, pauseMs);
                        reply.writeNoException();
                        reply.writeInt(1);
                        return true;
                    }
                    default:
                        return super.onTransact(code, data, reply, flags);
                }
            } catch (Throwable t) {
                if (reply != null && (flags & IBinder.FLAG_ONEWAY) == 0) {
                    reply.writeNoException();
                }
                return true;
            }
        }
    }

    private static String runSimpleShell(String cmd) {
        Process p = null;
        BufferedReader br = null;
        try {
            p = Runtime.getRuntime().exec(new String[]{"sh", "-c", cmd});
            br = new BufferedReader(new InputStreamReader(p.getInputStream(), "UTF-8"));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = br.readLine()) != null) {
                if (sb.length() > 0) sb.append(" | ");
                sb.append(line.trim());
                if (sb.length() > 4000) break;
            }
            p.waitFor();
            return "OK " + cleanOneLine(sb.toString());
        } catch (Throwable t) {
            return "ERR " + cleanOneLine(t.getMessage());
        } finally {
            if (br != null) try { br.close(); } catch (Throwable ignored) { }
            if (p != null) try { p.destroy(); } catch (Throwable ignored) { }
        }
    }

    private static String readProp(String key) {
        try {
            Class<?> sp = Class.forName("android.os.SystemProperties");
            Method get = sp.getMethod("get", String.class, String.class);
            Object v = get.invoke(null, key, "");
            return v != null ? String.valueOf(v) : "";
        } catch (Throwable ignored) {
            return "";
        }
    }

    private static byte[] hexToBytes(String hex) {
        if (hex == null || "EMPTY".equals(hex) || hex.length() < 2) return new byte[0];
        int len = hex.length() / 2;
        byte[] out = new byte[len];
        for (int i = 0; i < len; i++) {
            int hi = Character.digit(hex.charAt(i * 2), 16);
            int lo = Character.digit(hex.charAt(i * 2 + 1), 16);
            if (hi < 0) hi = 0;
            if (lo < 0) lo = 0;
            out[i] = (byte) ((hi << 4) + lo);
        }
        return out;
    }

    private static String cleanOneLine(String s) {
        if (s == null) return "";
        return s.replace('\n', ' ').replace('\r', ' ').trim();
    }

    private static String cleanToken(String s) {
        if (s == null || s.trim().length() == 0) return "-";
        return s.trim().replace(' ', '_');
    }
}
