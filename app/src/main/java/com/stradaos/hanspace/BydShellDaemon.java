package com.stradaos.hanspace;

import android.os.IBinder;
import android.os.Parcel;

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
