package com.stradaos.hanspace;

import android.content.Context;
import android.os.IBinder;
import android.os.Parcel;
import android.view.MotionEvent;
import android.view.Surface;

/**
 * L2 Shizuku UID 2000 direct Binder client for 60fps VirtualDisplay floating windows,
 * seamless stack migration (nav app fullscreen <-> center float), and low-latency multitouch/key injection.
 *
 * Receives the live UID-2000 IBinder via {@link BydShizukuProvider} ("sendWindowBridge").
 * Zero FakeContext, zero OEM modification, strict Java 8 / minSdk 16 compatible.
 */
public final class HanWindowBridge {

    public static final String DESCRIPTOR = "com.stradaos.hanspace.IWindowBridge";

    public static final int TX_PING = IBinder.FIRST_CALL_TRANSACTION + 0;
    public static final int TX_CREATE_VD = IBinder.FIRST_CALL_TRANSACTION + 1;
    public static final int TX_RESIZE_VD = IBinder.FIRST_CALL_TRANSACTION + 2;
    public static final int TX_SET_SURFACE = IBinder.FIRST_CALL_TRANSACTION + 3;
    public static final int TX_RELEASE_VD = IBinder.FIRST_CALL_TRANSACTION + 4;
    public static final int TX_INJECT_MOTION = IBinder.FIRST_CALL_TRANSACTION + 5;
    public static final int TX_INJECT_KEY = IBinder.FIRST_CALL_TRANSACTION + 6;
    public static final int TX_LAUNCH_ON_DISPLAY = IBinder.FIRST_CALL_TRANSACTION + 7;
    public static final int TX_MOVE_PKG_TO_DISPLAY = IBinder.FIRST_CALL_TRANSACTION + 8;
    public static final int TX_GET_TOP_PKG_ON_DISPLAY = IBinder.FIRST_CALL_TRANSACTION + 9;
    public static final int TX_GET_PREV_STACK_PKG = IBinder.FIRST_CALL_TRANSACTION + 10;
    public static final int TX_IS_MAGIC_APP = IBinder.FIRST_CALL_TRANSACTION + 11;
    public static final int TX_SET_HOME_GUARD = IBinder.FIRST_CALL_TRANSACTION + 12;

    private static final Object LOCK = new Object();
    private static volatile IBinder remote;
    private static volatile long lastConnectAttemptMs;
    private static volatile String hostedCenterNavPkg = "";
    private static volatile String hostedPortraitPkg = "";

    public static void setHostedCenterNavPkg(String pkg) {
        hostedCenterNavPkg = pkg != null ? pkg.trim() : "";
    }

    public static String getHostedCenterNavPkg() {
        return hostedCenterNavPkg;
    }

    public static void setHostedPortraitPkg(String pkg) {
        hostedPortraitPkg = pkg != null ? pkg.trim() : "";
    }

    public static String getHostedPortraitPkg() {
        return hostedPortraitPkg;
    }

    private static final IBinder.DeathRecipient DEATH = new IBinder.DeathRecipient() {
        @Override
        public void binderDied() {
            synchronized (LOCK) {
                remote = null;
            }
        }
    };

    private HanWindowBridge() { }

    public static void onBinderReceived(IBinder binder) {
        synchronized (LOCK) {
            if (remote != null && remote != binder) {
                try { remote.unlinkToDeath(DEATH, 0); } catch (Throwable ignored) { }
            }
            remote = binder;
            if (binder != null) {
                try { binder.linkToDeath(DEATH, 0); } catch (Throwable ignored) { }
            }
            LOCK.notifyAll();
        }
    }

    public static boolean isConnected() {
        IBinder b = remote;
        try {
            return b != null && b.pingBinder();
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static boolean isReady(Context ctx) {
        return isConnected() || (ctx != null && BydShizukuBridge.isReady(ctx));
    }

    public static void ensureConnectedAsync(final Context ctx) {
        if (ctx == null || isConnected() || !BydShizukuBridge.isReady(ctx)) return;
        long now = System.currentTimeMillis();
        if (now - lastConnectAttemptMs < 2000L) return;
        lastConnectAttemptMs = now;
        final Context app = ctx.getApplicationContext() != null ? ctx.getApplicationContext() : ctx;
        new Thread(new Runnable() {
            public void run() {
                ensureConnected(app);
            }
        }, "HanWindowBridgeInit").start();
    }

    /** Ensures UID-2000 WindowBridge Binder is connected (call off UI thread when possible). */
    public static boolean ensureConnected(Context ctx) {
        if (isConnected()) return true;
        if (ctx == null || !BydShizukuBridge.isReady(ctx)) return false;
        boolean reqOk = BydAutoServiceClient.requestWindowBridge(ctx);
        if (!reqOk) return isConnected();
        synchronized (LOCK) {
            long deadline = System.currentTimeMillis() + 1200L;
            while (!isConnected() && System.currentTimeMillis() < deadline) {
                try { LOCK.wait(150L); } catch (InterruptedException ignored) { break; }
            }
            return isConnected();
        }
    }

    public static int createVirtualDisplay(Context ctx, String name, int width, int height, int dpi, Surface surface) {
        if (surface == null || width <= 0 || height <= 0) return -1;
        if (!ensureConnected(ctx)) return -1;
        IBinder b = remote;
        if (b == null) return -1;
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(DESCRIPTOR);
            data.writeString(name != null ? name : "han_float");
            data.writeInt(width);
            data.writeInt(height);
            data.writeInt(dpi > 0 ? dpi : 240);
            surface.writeToParcel(data, 0);
            b.transact(TX_CREATE_VD, data, reply, 0);
            reply.readException();
            return reply.readInt();
        } catch (Throwable ignored) {
            return -1;
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    public static boolean resizeVirtualDisplay(int displayId, int width, int height, int dpi) {
        if (displayId <= 0 || width <= 0 || height <= 0) return false;
        IBinder b = remote;
        if (b == null) return false;
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(DESCRIPTOR);
            data.writeInt(displayId);
            data.writeInt(width);
            data.writeInt(height);
            data.writeInt(dpi > 0 ? dpi : 240);
            b.transact(TX_RESIZE_VD, data, reply, 0);
            reply.readException();
            return reply.readInt() != 0;
        } catch (Throwable ignored) {
            return false;
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    public static boolean setVirtualDisplaySurface(int displayId, Surface surface) {
        if (displayId <= 0) return false;
        IBinder b = remote;
        if (b == null) return false;
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(DESCRIPTOR);
            data.writeInt(displayId);
            if (surface != null) {
                data.writeInt(1);
                surface.writeToParcel(data, 0);
            } else {
                data.writeInt(0);
            }
            b.transact(TX_SET_SURFACE, data, reply, 0);
            reply.readException();
            return reply.readInt() != 0;
        } catch (Throwable ignored) {
            return false;
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    public static void releaseVirtualDisplay(int displayId) {
        if (displayId <= 0) return;
        IBinder b = remote;
        if (b == null) return;
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(DESCRIPTOR);
            data.writeInt(displayId);
            b.transact(TX_RELEASE_VD, data, reply, 0);
            reply.readException();
        } catch (Throwable ignored) {
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    /** Low-latency oneway multitouch MotionEvent injection onto a VirtualDisplay. */
    public static boolean injectMotionEvent(int displayId, MotionEvent scaledEvent) {
        if (displayId <= 0 || scaledEvent == null) return false;
        IBinder b = remote;
        if (b == null) return false;
        Parcel data = Parcel.obtain();
        try {
            data.writeInterfaceToken(DESCRIPTOR);
            data.writeInt(displayId);
            scaledEvent.writeToParcel(data, 0);
            return b.transact(TX_INJECT_MOTION, data, null, IBinder.FLAG_ONEWAY);
        } catch (Throwable ignored) {
            return false;
        } finally {
            data.recycle();
        }
    }

    public static boolean injectKeyEvent(int displayId, int keyCode) {
        if (displayId <= 0) return false;
        IBinder b = remote;
        if (b == null) return false;
        Parcel data = Parcel.obtain();
        try {
            data.writeInterfaceToken(DESCRIPTOR);
            data.writeInt(displayId);
            data.writeInt(keyCode);
            return b.transact(TX_INJECT_KEY, data, null, IBinder.FLAG_ONEWAY);
        } catch (Throwable ignored) {
            return false;
        } finally {
            data.recycle();
        }
    }

    public static boolean launchOnDisplay(Context ctx, int displayId, String pkg, String component) {
        if (displayId <= 0 || pkg == null || pkg.trim().length() == 0) return false;
        if (!ensureConnected(ctx)) return false;
        IBinder b = remote;
        if (b == null) return false;
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(DESCRIPTOR);
            data.writeInt(displayId);
            data.writeString(pkg.trim());
            data.writeString(component != null ? component.trim() : "");
            b.transact(TX_LAUNCH_ON_DISPLAY, data, reply, 0);
            reply.readException();
            return reply.readInt() != 0;
        } catch (Throwable ignored) {
            return false;
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    public static boolean movePackageToDisplay(Context ctx, String pkg, int targetDisplayId) {
        if (pkg == null || pkg.trim().length() == 0 || targetDisplayId < 0) return false;
        if (!ensureConnected(ctx)) return false;
        IBinder b = remote;
        if (b == null) return false;
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(DESCRIPTOR);
            data.writeString(pkg.trim());
            data.writeInt(targetDisplayId);
            b.transact(TX_MOVE_PKG_TO_DISPLAY, data, reply, 0);
            reply.readException();
            return reply.readInt() != 0;
        } catch (Throwable ignored) {
            return false;
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    public static String getTopPackageOnDisplay(int displayId) {
        if (displayId < 0) return "";
        IBinder b = remote;
        if (b == null) return "";
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(DESCRIPTOR);
            data.writeInt(displayId);
            b.transact(TX_GET_TOP_PKG_ON_DISPLAY, data, reply, 0);
            reply.readException();
            String s = reply.readString();
            return s != null ? s : "";
        } catch (Throwable ignored) {
            return "";
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    public static String getPreviousDisplay0Package(Context ctx, String excludePkg) {
        if (!ensureConnected(ctx)) return "";
        IBinder b = remote;
        if (b == null) return "";
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(DESCRIPTOR);
            data.writeString(excludePkg != null ? excludePkg.trim() : "");
            b.transact(TX_GET_PREV_STACK_PKG, data, reply, 0);
            reply.readException();
            String s = reply.readString();
            return s != null ? s : "";
        } catch (Throwable ignored) {
            return "";
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    public static boolean isMagicWindowApp(Context ctx, String pkg) {
        if (pkg == null || pkg.trim().length() == 0) return false;
        if (!ensureConnected(ctx)) return false;
        IBinder b = remote;
        if (b == null) return false;
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(DESCRIPTOR);
            data.writeString(pkg.trim());
            b.transact(TX_IS_MAGIC_APP, data, reply, 0);
            reply.readException();
            return reply.readInt() != 0;
        } catch (Throwable ignored) {
            return false;
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    /**
     * Enables, disables, or temporarily pauses the zero-CPU Shizuku UID-2000 HOME-key watchdog.
     * Guarantees HOME always returns to HanSpace even when BYD rapidmode/ssc_skip unbinds AccessibilityService.
     */
    public static boolean configureHomeGuard(Context ctx, boolean enabled, long pauseMs) {
        if (ctx == null) return false;
        if (!ensureConnected(ctx)) return false;
        IBinder b = remote;
        if (b == null) return false;
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(DESCRIPTOR);
            data.writeInt(enabled ? 1 : 0);
            data.writeString(ctx.getPackageName());
            data.writeLong(Math.max(0L, pauseMs));
            b.transact(TX_SET_HOME_GUARD, data, reply, 0);
            reply.readException();
            return reply.readInt() != 0;
        } catch (Throwable ignored) {
            return false;
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    /**
     * Scales all pointers of a view-local MotionEvent into VirtualDisplay pixel coordinates.
     * Supports optional horizontal crop fraction [xFracStart, xFracEnd] for BYD MagicWindow center-50% apps.
     * Caller MUST recycle the returned MotionEvent.
     */
    public static MotionEvent buildScaledMotionEvent(MotionEvent src, int viewW, int viewH, int vdW, int vdH) {
        return buildScaledMotionEvent(src, viewW, viewH, vdW, vdH, 0f, 1f);
    }

    public static MotionEvent buildScaledMotionEvent(MotionEvent src, int viewW, int viewH,
                                                     int vdW, int vdH, float xFracStart, float xFracEnd) {
        if (src == null || viewW <= 0 || viewH <= 0 || vdW <= 0 || vdH <= 0) return null;
        int count = src.getPointerCount();
        if (count <= 0) return null;
        float xStart = Math.max(0f, Math.min(0.45f, xFracStart));
        float xSpan = Math.max(0.1f, Math.min(1f - xStart, xFracEnd - xStart));
        float ox = (float) vdW * xStart;
        float sx = ((float) vdW * xSpan) / (float) viewW;
        float sy = (float) vdH / (float) viewH;
        MotionEvent.PointerProperties[] props = new MotionEvent.PointerProperties[count];
        MotionEvent.PointerCoords[] coords = new MotionEvent.PointerCoords[count];
        for (int i = 0; i < count; i++) {
            MotionEvent.PointerProperties pp = new MotionEvent.PointerProperties();
            src.getPointerProperties(i, pp);
            pp.toolType = MotionEvent.TOOL_TYPE_FINGER;
            props[i] = pp;

            MotionEvent.PointerCoords pc = new MotionEvent.PointerCoords();
            src.getPointerCoords(i, pc);
            pc.x = Math.max(0f, Math.min(vdW - 1f, ox + src.getX(i) * sx));
            pc.y = Math.max(0f, Math.min(vdH - 1f, src.getY(i) * sy));
            pc.pressure = pc.pressure > 0f ? pc.pressure : 1.0f;
            pc.size = pc.size > 0f ? pc.size : 0.1f;
            coords[i] = pc;
        }
        return MotionEvent.obtain(
            src.getDownTime(),
            src.getEventTime(),
            src.getAction(),
            count,
            props,
            coords,
            src.getMetaState(),
            src.getButtonState(),
            1.0f,
            1.0f,
            src.getDeviceId(),
            src.getEdgeFlags(),
            android.view.InputDevice.SOURCE_TOUCHSCREEN,
            src.getFlags()
        );
    }
}
