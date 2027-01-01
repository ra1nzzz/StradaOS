package com.stradaos.hanspace;

import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.PixelFormat;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;

/**
 * Global SYSTEM_ALERT_WINDOW floating host for portrait / phone-edition apps on 2022 BYD Han DM-i.
 * Uses an in-process main-Looper WindowManager controller so BYD DiLink's Smart Service Control
 * (ssc_skip background startService block) can NEVER block external portrait app auto-floating.
 *
 * Also sets FLAG_NOT_FOCUSABLE on the overlay window (all touch & back events are injected directly
 * into the VirtualDisplay via HanWindowBridge), preserving HanSpace's full-screen immersive Dock.
 *
 * Strict Java 8 / minSdk 16 compatible, zero UI emojis.
 */
public class HanAppFloatService extends Service {

    private static final String ACTION_OPEN_PORTRAIT = "com.stradaos.hanspace.action.OPEN_PORTRAIT_FLOAT";
    private static final String ACTION_CLOSE_FLOAT = "com.stradaos.hanspace.action.CLOSE_PORTRAIT_FLOAT";
    private static final String EXTRA_PKG = "pkg";
    private static final String EXTRA_MOVE_EXISTING = "move_existing";

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final Controller CTRL = new Controller();

    private static volatile String activeFloatingPkg = "";
    private static volatile long fullscreenBypassUntilMs;
    private static volatile String fullscreenBypassPkg = "";

    public static boolean canDrawOverlay(Context ctx) {
        if (ctx == null) return false;
        return Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(ctx);
    }

    public static String getActiveFloatingPackage() {
        return activeFloatingPkg;
    }

    public static boolean hasExpandedFloat() {
        return CTRL.hasExpandedWindow();
    }

    public static void minimizeActive() {
        MAIN.post(new Runnable() {
            public void run() {
                CTRL.minimizeToBubble();
            }
        });
    }

    public static boolean isFullscreenBypassActive(String pkg) {
        if (pkg == null || pkg.length() == 0) return false;
        return pkg.equals(fullscreenBypassPkg) && System.currentTimeMillis() < fullscreenBypassUntilMs;
    }

    public static void allowFullscreenTemporarily(String pkg) {
        fullscreenBypassPkg = pkg != null ? pkg.trim() : "";
        fullscreenBypassUntilMs = System.currentTimeMillis() + 120_000L;
    }

    /**
     * Opens a portrait / phone-edition app directly inside a global 9:16 floating VirtualDisplay window.
     * Runs directly on the main Looper via ApplicationContext WindowManager (immune to BYD ssc_skip).
     */
    public static boolean openPortraitFloat(Context ctx, String pkg, boolean moveExisting) {
        if (ctx == null || pkg == null || pkg.trim().length() == 0) return false;
        if (!canDrawOverlay(ctx)) return false;
        final Context appCtx = ctx.getApplicationContext() != null ? ctx.getApplicationContext() : ctx;
        final String cleanPkg = pkg.trim();
        final boolean move = moveExisting;
        MAIN.post(new Runnable() {
            public void run() {
                CTRL.showPortraitWindow(appCtx, cleanPkg, move);
            }
        });
        return true;
    }

    public static void closeAll(Context ctx) {
        MAIN.post(new Runnable() {
            public void run() {
                CTRL.teardownWindow(true);
            }
        });
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null) return START_NOT_STICKY;
        String act = intent.getAction();
        if (ACTION_CLOSE_FLOAT.equals(act)) {
            closeAll(this);
            stopSelf();
            return START_NOT_STICKY;
        }
        if (ACTION_OPEN_PORTRAIT.equals(act)) {
            String pkg = intent.getStringExtra(EXTRA_PKG);
            boolean moveExisting = intent.getBooleanExtra(EXTRA_MOVE_EXISTING, false);
            if (pkg != null && pkg.trim().length() > 0 && canDrawOverlay(this)) {
                openPortraitFloat(this, pkg.trim(), moveExisting);
            }
        }
        return START_NOT_STICKY;
    }

    @Override
    public void onDestroy() {
        CTRL.teardownWindow(true);
        super.onDestroy();
    }

    private static final class Controller {
        private Context appCtx;
        private WindowManager wm;
        private HanFloatingAppView floatView;
        private WindowManager.LayoutParams floatLp;
        private FrameLayout bubbleView;
        private WindowManager.LayoutParams bubbleLp;
        private boolean minimized = false;
        private float bubbleDownRawX, bubbleDownRawY;
        private int bubbleStartX, bubbleStartY;
        private boolean bubbleMoved;

        boolean hasExpandedWindow() {
            return floatView != null && !minimized && floatView.getVisibility() == View.VISIBLE;
        }

        void showPortraitWindow(Context ctx, String pkg, boolean moveExisting) {
            if (ctx == null || !canDrawOverlay(ctx)) return;
            this.appCtx = ctx;
            if (wm == null) {
                wm = (WindowManager) ctx.getSystemService(WINDOW_SERVICE);
            }
            if (wm == null) return;
            activeFloatingPkg = pkg;
            if (minimized) {
                restoreFromBubble();
            }
            if (floatView == null) {
                DisplayMetrics dm = ctx.getResources().getDisplayMetrics();
                float k = dm.density > 0f ? dm.density : 1.5f;
                int[] screen = readLandscapePhysicalSize(wm, ctx);
                int[] xywh = computeSafePortraitOverlayBounds(screen[0], screen[1], k);
                boolean light = HanDesignTokens.isLight();

                floatView = new HanFloatingAppView(ctx, k, light, true, true, true);
                floatView.setHost(new HanFloatingAppView.Host() {
                    public void onDragDelta(int dx, int dy) {
                        if (floatView == null || floatLp == null || wm == null || appCtx == null) return;
                        int[] sc = readLandscapePhysicalSize(wm, appCtx);
                        floatLp.x = Math.max(0, Math.min(sc[0] - floatLp.width, floatLp.x + dx));
                        floatLp.y = Math.max(0, Math.min(sc[1] - 120, floatLp.y + dy));
                        try { wm.updateViewLayout(floatView, floatLp); } catch (Throwable ignored) { }
                    }

                    public void onResizeDelta(int dw, int dh) {
                        if (floatView == null || floatLp == null || wm == null || appCtx == null) return;
                        int[] sc = readLandscapePhysicalSize(wm, appCtx);
                        int nextH = Math.max(480, Math.min(sc[1] - 130, floatLp.height + dh));
                        int nextW = Math.max(300, Math.min(Math.round(sc[0] * 0.42f), Math.round(nextH * 9f / 16f)));
                        floatLp.width = nextW;
                        floatLp.height = nextH;
                        try { wm.updateViewLayout(floatView, floatLp); } catch (Throwable ignored) { }
                    }

                    public void onMinimizeRequested() {
                        minimizeToBubble();
                    }

                    public void onExpandToFullscreen(String expandedPkg, int displayId) {
                        allowFullscreenTemporarily(expandedPkg);
                        teardownWindow(false);
                    }

                    public void onClosed(String closedPkg, boolean userDismissed) {
                        teardownWindow(false);
                    }
                });

                int winType = Build.VERSION.SDK_INT >= 26
                        ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                        : WindowManager.LayoutParams.TYPE_PHONE;
                floatLp = new WindowManager.LayoutParams(
                    xywh[2], xywh[3], winType,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                    PixelFormat.TRANSLUCENT);
                floatLp.gravity = Gravity.TOP | Gravity.LEFT;
                floatLp.x = xywh[0];
                floatLp.y = xywh[1];
                try {
                    wm.addView(floatView, floatLp);
                } catch (Throwable ignored) {
                    floatView = null;
                    activeFloatingPkg = "";
                    return;
                }
            }
            floatView.attachPackage(pkg, moveExisting);
        }

        void minimizeToBubble() {
            if (minimized || floatView == null || wm == null || appCtx == null) return;
            minimized = true;
            floatView.pauseSurface();
            floatView.setVisibility(View.GONE);
            showBubble(activeFloatingPkg);
        }

        void restoreFromBubble() {
            minimized = false;
            removeBubble();
            if (floatView != null) {
                floatView.setVisibility(View.VISIBLE);
                floatView.resumeSurface();
            }
        }

        void showBubble(String pkg) {
            removeBubble();
            if (wm == null || appCtx == null) return;
            DisplayMetrics dm = appCtx.getResources().getDisplayMetrics();
            float k = dm.density > 0f ? dm.density : 1.5f;
            int sz = Math.round(56 * k);

            bubbleView = new FrameLayout(appCtx);
            GradientDrawable bg = new GradientDrawable();
            bg.setShape(GradientDrawable.OVAL);
            bg.setColor(0xEB0E1C33);
            bg.setStroke(Math.max(2, Math.round(2 * k)), 0xFF38BDF8);
            bubbleView.setBackground(bg);

            ImageView iv = new ImageView(appCtx);
            iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
            try {
                PackageManager pm = appCtx.getPackageManager();
                ApplicationInfo ai = pm.getApplicationInfo(pkg, 0);
                Drawable d = pm.getApplicationIcon(ai);
                if (d != null) iv.setImageDrawable(d);
            } catch (Throwable ignored) { }
            int pad = Math.round(12 * k);
            FrameLayout.LayoutParams ilp = new FrameLayout.LayoutParams(sz - pad * 2, sz - pad * 2, Gravity.CENTER);
            bubbleView.addView(iv, ilp);

            int winType = Build.VERSION.SDK_INT >= 26
                    ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                    : WindowManager.LayoutParams.TYPE_PHONE;
            bubbleLp = new WindowManager.LayoutParams(
                sz, sz, winType,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT);
            bubbleLp.gravity = Gravity.TOP | Gravity.LEFT;
            int[] sc = readLandscapePhysicalSize(wm, appCtx);
            bubbleLp.x = sc[0] - sz - Math.round(18 * k);
            bubbleLp.y = Math.round(sc[1] * 0.42f);

            bubbleView.setOnTouchListener(new View.OnTouchListener() {
                public boolean onTouch(View v, MotionEvent ev) {
                    int act = ev.getActionMasked();
                    if (act == MotionEvent.ACTION_DOWN) {
                        bubbleDownRawX = ev.getRawX();
                        bubbleDownRawY = ev.getRawY();
                        bubbleStartX = bubbleLp.x;
                        bubbleStartY = bubbleLp.y;
                        bubbleMoved = false;
                        return true;
                    } else if (act == MotionEvent.ACTION_MOVE) {
                        int dx = Math.round(ev.getRawX() - bubbleDownRawX);
                        int dy = Math.round(ev.getRawY() - bubbleDownRawY);
                        if (Math.abs(dx) > 8 || Math.abs(dy) > 8) bubbleMoved = true;
                        if (bubbleMoved && wm != null && bubbleView != null) {
                            bubbleLp.x = bubbleStartX + dx;
                            bubbleLp.y = bubbleStartY + dy;
                            try { wm.updateViewLayout(bubbleView, bubbleLp); } catch (Throwable ignored) { }
                        }
                        return true;
                    } else if (act == MotionEvent.ACTION_UP) {
                        if (!bubbleMoved) {
                            restoreFromBubble();
                        }
                        return true;
                    }
                    return false;
                }
            });

            try { wm.addView(bubbleView, bubbleLp); } catch (Throwable ignored) { }
        }

        void removeBubble() {
            if (bubbleView != null && wm != null) {
                try { wm.removeView(bubbleView); } catch (Throwable ignored) { }
            }
            bubbleView = null;
            bubbleLp = null;
        }

        void teardownWindow(boolean releaseFloatView) {
            activeFloatingPkg = "";
            minimized = false;
            removeBubble();
            if (floatView != null) {
                HanFloatingAppView fv = floatView;
                floatView = null;
                if (releaseFloatView) {
                    fv.setHost(null);
                    fv.closeAndRelease(false);
                }
                if (wm != null) {
                    try { wm.removeView(fv); } catch (Throwable ignored) { }
                }
            }
            floatLp = null;
        }

        /** Reads real physical landscape display size via Display.getRealSize (immune to portrait AppContext config). */
        private static int[] readLandscapePhysicalSize(WindowManager wm, Context ctx) {
            int sw = 1920, sh = 1080;
            try {
                if (wm != null && wm.getDefaultDisplay() != null) {
                    android.graphics.Point pt = new android.graphics.Point();
                    if (Build.VERSION.SDK_INT >= 17) wm.getDefaultDisplay().getRealSize(pt);
                    else wm.getDefaultDisplay().getSize(pt);
                    if (pt.x > 0 && pt.y > 0) {
                        sw = pt.x;
                        sh = pt.y;
                    }
                }
            } catch (Throwable ignored) {
                if (ctx != null) {
                    DisplayMetrics dm = ctx.getResources().getDisplayMetrics();
                    if (dm.widthPixels > 0 && dm.heightPixels > 0) {
                        sw = dm.widthPixels;
                        sh = dm.heightPixels;
                    }
                }
            }
            return new int[]{Math.max(sw, sh), Math.min(sw, sh)};
        }

        /** True 9:16 inner viewport centered cleanly above the floating bottom Dock. */
        private static int[] computeSafePortraitOverlayBounds(int landW, int landH, float k) {
            int headerPx = Math.round(40f * k);
            int insetPx = Math.round(7f * k);
            int h = Math.max(520, Math.min(landH - Math.round(140f * k), Math.round(landH * 0.80f)));
            int innerH = Math.max(400, h - headerPx - insetPx);
            int innerW = Math.round(innerH * 9f / 16f);
            int w = Math.max(340, Math.min(Math.round(landW * 0.34f), innerW + insetPx * 2));
            int x = (landW - w) / 2;
            int y = Math.max(Math.round(48f * k), (landH - Math.round(78f * k) - h) / 2 + Math.round(24f * k));
            return new int[]{x, y, w, h};
        }
    }
}
