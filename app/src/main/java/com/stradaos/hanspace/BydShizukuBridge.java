package com.stradaos.hanspace;

import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Parcel;
import android.os.ParcelFileDescriptor;
import android.os.RemoteException;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

import moe.shizuku.server.IRemoteProcess;
import moe.shizuku.server.IShizukuApplication;
import moe.shizuku.server.IShizukuService;

/**
 * Pure-Java Shizuku v11-v13 Binder bridge for 2022 BYD Han DM-i (DiLink 4.0).
 * Compatible with minSdk 16 / Java 8 (no lambdas, no method refs, no androidx).
 */
public final class BydShizukuBridge {

    public static final String SHIZUKU_PKG = BydHanDmiProfile.SHIZUKU_PKG;
    public static final int REQ_CODE_PERMISSION = 9023;

    private static final int SERVER_API_VERSION = 13;
    private static final String BINDER_DESCRIPTOR = "moe.shizuku.server.IShizukuService";
    private static final String KEY_ATTACH_API_VERSION = "shizuku:attach-api-version";
    private static final String KEY_ATTACH_PKG_NAME = "shizuku:attach-package-name";
    private static final String KEY_REPLY_VERSION = "shizuku:attach-reply-version";
    private static final String KEY_REPLY_UID = "shizuku:attach-reply-uid";
    private static final String KEY_REPLY_GRANTED = "shizuku:attach-reply-permission-granted";
    private static final String KEY_PERM_ALLOWED = "shizuku:request-permission-reply-allowed";

    private static final int TX_ATTACH_V13 = 18;
    private static final int TX_ATTACH_V11 = 14;

    public interface PermissionCallback {
        void onResult(boolean granted);
    }

    public interface GrantCallback {
        void onFinished(int okCount, int totalCount, String summary);
    }

    public static final class ShellResult {
        public final int exitCode;
        public final String output;

        public ShellResult(int exitCode, String output) {
            this.exitCode = exitCode;
            this.output = output != null ? output : "";
        }
    }

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final Object LOCK = new Object();

    private static volatile IBinder binder;
    private static volatile IShizukuService service;
    private static volatile int serverUid = -1;
    private static volatile int serverVersion = -1;
    private static volatile boolean permissionGranted = false;
    private static volatile PermissionCallback pendingPermCb;

    private static final IBinder.DeathRecipient DEATH_RECIPIENT = new IBinder.DeathRecipient() {
        @Override
        public void binderDied() {
            onBinderReceived(null, null);
        }
    };

    private static final IShizukuApplication APPLICATION = new IShizukuApplication.Stub() {
        @Override
        public void bindApplication(Bundle data) {
            if (data != null) {
                serverUid = data.getInt(KEY_REPLY_UID, -1);
                serverVersion = data.getInt(KEY_REPLY_VERSION, -1);
                permissionGranted = data.getBoolean(KEY_REPLY_GRANTED, false);
            }
        }

        @Override
        public void dispatchRequestPermissionResult(int requestCode, Bundle data) {
            final boolean allowed = data != null && data.getBoolean(KEY_PERM_ALLOWED, false);
            permissionGranted = allowed;
            if (requestCode == REQ_CODE_PERMISSION) {
                final PermissionCallback cb;
                synchronized (LOCK) {
                    cb = pendingPermCb;
                    pendingPermCb = null;
                }
                if (cb != null) {
                    MAIN.post(new Runnable() {
                        @Override
                        public void run() {
                            cb.onResult(allowed);
                        }
                    });
                }
            }
        }

        @Override
        public void showPermissionConfirmation(int requestUid, int requestPid, String requestPackageName, int requestCode) {
            // Sui-only callback; unused by client apps.
        }
    };

    private BydShizukuBridge() { }

    public static IBinder getBinder() {
        return binder;
    }

    public static boolean isInstalled(Context ctx) {
        if (ctx == null) return false;
        try {
            PackageManager pm = ctx.getPackageManager();
            if (pm == null) return false;
            pm.getPackageInfo(SHIZUKU_PKG, 0);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static boolean isBinderAlive() {
        IBinder b = binder;
        try {
            return b != null && b.pingBinder() && service != null;
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static boolean isPermissionGranted() {
        if (!isBinderAlive()) return false;
        if (permissionGranted) return true;
        IShizukuService svc = service;
        if (svc == null) return false;
        try {
            boolean g = svc.checkSelfPermission();
            permissionGranted = g;
            return g;
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static String describeStatus(Context ctx) {
        if (!isInstalled(ctx)) return "未安装 Shizuku";
        if (!isBinderAlive()) return "已安装 · 服务未运行（重启后需开启 ADB 并启动 Shizuku）";
        if (!isPermissionGranted()) return "运行中 · 待授权给汉Space";
        String id = serverUid == 0 ? "root" : (serverUid == 2000 ? "shell" : ("uid=" + serverUid));
        return "✓ 已就绪（" + id + (serverVersion > 0 ? (" · v" + serverVersion) : "") + "）";
    }

    public static void onBinderReceived(IBinder newBinder, String packageName) {
        synchronized (LOCK) {
            if (binder == newBinder) return;
            if (binder != null) {
                try {
                    binder.unlinkToDeath(DEATH_RECIPIENT, 0);
                } catch (Throwable ignored) { }
            }
            if (newBinder == null) {
                binder = null;
                service = null;
                serverUid = -1;
                serverVersion = -1;
                permissionGranted = false;
                return;
            }
            binder = newBinder;
            service = IShizukuService.Stub.asInterface(newBinder);
            permissionGranted = false;
            try {
                newBinder.linkToDeath(DEATH_RECIPIENT, 0);
            } catch (Throwable ignored) { }
        }
        String pkg = packageName != null ? packageName : "";
        boolean attached = false;
        try {
            attached = attachApplicationV13(newBinder, pkg);
        } catch (Throwable ignored) { }
        if (!attached) {
            try {
                attachApplicationV11(newBinder, pkg);
            } catch (Throwable ignored) { }
        }
    }

    private static boolean attachApplicationV13(IBinder target, String packageName) throws RemoteException {
        Bundle args = new Bundle();
        args.putInt(KEY_ATTACH_API_VERSION, SERVER_API_VERSION);
        args.putString(KEY_ATTACH_PKG_NAME, packageName);
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(BINDER_DESCRIPTOR);
            data.writeStrongBinder(APPLICATION.asBinder());
            data.writeInt(1);
            args.writeToParcel(data, 0);
            boolean ok = target.transact(TX_ATTACH_V13, data, reply, 0);
            reply.readException();
            return ok;
        } finally {
            reply.recycle();
            data.recycle();
        }
    }

    private static boolean attachApplicationV11(IBinder target, String packageName) throws RemoteException {
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(BINDER_DESCRIPTOR);
            data.writeStrongBinder(APPLICATION.asBinder());
            data.writeString(packageName);
            boolean ok = target.transact(TX_ATTACH_V11, data, reply, 0);
            reply.readException();
            return ok;
        } finally {
            reply.recycle();
            data.recycle();
        }
    }

    public static void requestPermission(final PermissionCallback cb) {
        if (!isBinderAlive()) {
            if (cb != null) {
                MAIN.post(new Runnable() {
                    @Override
                    public void run() {
                        cb.onResult(false);
                    }
                });
            }
            return;
        }
        if (isPermissionGranted()) {
            if (cb != null) {
                MAIN.post(new Runnable() {
                    @Override
                    public void run() {
                        cb.onResult(true);
                    }
                });
            }
            return;
        }
        synchronized (LOCK) {
            pendingPermCb = cb;
        }
        try {
            service.requestPermission(REQ_CODE_PERMISSION);
        } catch (Throwable ignored) {
            synchronized (LOCK) {
                pendingPermCb = null;
            }
            if (cb != null) {
                MAIN.post(new Runnable() {
                    @Override
                    public void run() {
                        cb.onResult(false);
                    }
                });
            }
        }
    }

    public static boolean isReady(Context ctx) {
        return isBinderAlive() && isPermissionGranted();
    }

    public static IRemoteProcess openInteractiveProcess(String cmd) {
        if (!isPermissionGranted()) return null;
        IShizukuService svc = service;
        if (svc == null) return null;
        try {
            return svc.newProcess(new String[]{"sh", "-c", cmd}, null, null);
        } catch (Throwable ignored) {
            return null;
        }
    }

    public static ShellResult execShell(String cmd) {
        if (!isPermissionGranted()) {
            return new ShellResult(-1, "Shizuku 未就绪或未授权");
        }
        IShizukuService svc = service;
        if (svc == null) {
            return new ShellResult(-1, "Shizuku 服务为空");
        }
        IRemoteProcess proc = null;
        try {
            proc = svc.newProcess(new String[]{"sh", "-c", cmd + " 2>&1"}, null, null);
            if (proc == null) {
                return new ShellResult(-1, "newProcess 返回空");
            }
            String out = "";
            ParcelFileDescriptor pfd = proc.getInputStream();
            if (pfd != null) {
                InputStream in = new ParcelFileDescriptor.AutoCloseInputStream(pfd);
                try {
                    ByteArrayOutputStream bos = new ByteArrayOutputStream();
                    byte[] buf = new byte[1024];
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        bos.write(buf, 0, n);
                    }
                    out = new String(bos.toByteArray(), "UTF-8");
                } finally {
                    try { in.close(); } catch (Throwable ignored) { }
                }
            }
            int code = proc.waitFor();
            return new ShellResult(code, out.trim());
        } catch (Throwable t) {
            return new ShellResult(-1, String.valueOf(t.getMessage()));
        } finally {
            if (proc != null) {
                try { proc.destroy(); } catch (Throwable ignored) { }
            }
        }
    }

    public static void grantAllAndPersistViaShizuku(final Context ctx, final GrantCallback cb) {
        if (ctx == null) return;
        final Context appCtx = ctx.getApplicationContext();
        final String pkg = appCtx.getPackageName();
        new Thread(new Runnable() {
            @Override
            public void run() {
                List<String> cmds = new ArrayList<String>();
                cmds.add("pm grant " + pkg + " android.permission.WRITE_SECURE_SETTINGS");
                cmds.add("pm grant " + pkg + " android.permission.RECORD_AUDIO");
                cmds.add("pm grant " + pkg + " android.permission.ACCESS_FINE_LOCATION");
                cmds.add("pm grant " + pkg + " android.permission.ACCESS_COARSE_LOCATION");
                cmds.add("pm grant " + pkg + " android.permission.READ_EXTERNAL_STORAGE");
                cmds.add("pm grant " + pkg + " android.permission.WRITE_EXTERNAL_STORAGE");
                for (int i = 0; i < BydHanDmiProfile.BYD_PERMISSIONS.length; i++) {
                    cmds.add("pm grant " + pkg + " " + BydHanDmiProfile.BYD_PERMISSIONS[i]);
                }
                cmds.add("appops set " + pkg + " SYSTEM_ALERT_WINDOW allow");
                cmds.add("appops set " + pkg + " WRITE_SETTINGS allow");
                cmds.add("cmd notification allow_listener " + pkg + "/com.stradaos.hanspace.MediaListener");
                cmds.add("settings put global adb_allowed_connection_time 0");
                cmds.add("settings put global adb_enabled 1");
                cmds.add("setprop persist.sys.adb.wiress.enable true");
                cmds.add("setprop sys.connect.adb.wiress 1");

                int ok = 0;
                int total = cmds.size();
                List<String> failed = new ArrayList<String>();
                for (int i = 0; i < total; i++) {
                    String cmd = cmds.get(i);
                    ShellResult r = execShell(cmd);
                    if (r.exitCode == 0) {
                        ok++;
                    } else {
                        String shortTag = cmd.length() > 42 ? cmd.substring(0, 42) + "…" : cmd;
                        failed.add(shortTag + " (" + r.exitCode + ")");
                    }
                }
                BydAdbKeeper.applyOnBootOrLaunch(appCtx);

                final int finalOk = ok;
                final int finalTotal = total;
                final StringBuilder sb = new StringBuilder();
                sb.append("Shizuku 授权完成：").append(finalOk).append("/").append(finalTotal).append(" 项成功");
                if (BydAdbKeeper.hasWriteSecureSettings(appCtx)) {
                    sb.append("\n✓ 已永久固化 WRITE_SECURE_SETTINGS（断电重启不掉）");
                }
                if (!failed.isEmpty()) {
                    sb.append("\n未通过项（实车签名受限属正常）：").append(failed.size()).append(" 项");
                }
                final String summary = sb.toString();
                if (cb != null) {
                    MAIN.post(new Runnable() {
                        @Override
                        public void run() {
                            cb.onFinished(finalOk, finalTotal, summary);
                        }
                    });
                }
            }
        }, "hanspace-shizuku-grant").start();
    }
}
