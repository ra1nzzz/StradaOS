package com.stradaos.hanspace;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

/**
 * Clean-room Turn-Signal Blind-Spot Assist controller.
 * - Uses {@link TurnSignalDebouncer} with a 1200ms dark-phase hold so lamp blink cycles
 *   produce a single clean START/END pair rather than strobing the UI.
 * - Respects speed/gear/hazard gates and offers an unobtrusive floating frosted-glass
 *   corner card with a 1-tap shortcut into BYD 360 AVM (com.byd.avc).
 * - Strict Java 8 / minSdk 16 compatible.
 */
public final class BydBlindSpotController {

    public static final String PREF_ENABLED = "byd_blindspot_enabled";
    public static final String PREF_AUTO_AVM = "byd_blindspot_auto_avm";
    public static final long BLINK_HOLD_MS = 1200L;

    public static final String SIDE_OFF = "off";
    public static final String SIDE_LEFT = "left";
    public static final String SIDE_RIGHT = "right";
    public static final String SIDE_HAZARD = "hazard";

    /** Pure JVM-testable debouncer for BYD turn-signal lamp blinking. */
    public static final class TurnSignalDebouncer {
        private final long holdMs;
        private String activeSide = SIDE_OFF;
        private long darkSinceMs = -1L;

        public TurnSignalDebouncer(long holdMs) {
            this.holdMs = holdMs > 0L ? holdMs : BLINK_HOLD_MS;
        }

        public String getActiveSide() {
            return activeSide;
        }

        /** Updates debouncer state and returns active side ("left"/"right"/"off"). */
        public String onRawSignal(int rawCode, long nowMs) {
            String mapped = mapTurnCode(rawCode);
            if (SIDE_HAZARD.equals(mapped)) {
                // Hazard lights should not trigger single-side blind-spot card
                activeSide = SIDE_OFF;
                darkSinceMs = -1L;
                return activeSide;
            }
            if (SIDE_OFF.equals(mapped)) {
                if (!SIDE_OFF.equals(activeSide)) {
                    if (darkSinceMs < 0L) darkSinceMs = nowMs;
                    else if (nowMs - darkSinceMs >= holdMs) {
                        activeSide = SIDE_OFF;
                        darkSinceMs = -1L;
                    }
                }
                return activeSide;
            }
            // Active left or right signal
            activeSide = mapped;
            darkSinceMs = -1L;
            return activeSide;
        }

        public void reset() {
            activeSide = SIDE_OFF;
            darkSinceMs = -1L;
        }
    }

    private static final Handler UI = new Handler(Looper.getMainLooper());
    private static final TurnSignalDebouncer DEBOUNCER = new TurnSignalDebouncer(BLINK_HOLD_MS);
    private static View overlayView;
    private static String shownSide = SIDE_OFF;
    private static boolean avmLaunchedForTurn = false;

    private BydBlindSpotController() { }

    /** BYD Light.LIGHT_TURN_SIGNAL_LIGHT: 1=off, 2=left, 4=right, 6=hazard. */
    public static String mapTurnCode(int code) {
        if (code == 2) return SIDE_LEFT;
        if (code == 4) return SIDE_RIGHT;
        if (code == 6) return SIDE_HAZARD;
        return SIDE_OFF;
    }

    public static boolean isEnabled(Context c) {
        if (c == null) return false;
        return c.getSharedPreferences("launcher", Context.MODE_PRIVATE).getBoolean(PREF_ENABLED, false);
    }

    public static boolean isAutoAvmEnabled(Context c) {
        if (c == null) return false;
        return c.getSharedPreferences("launcher", Context.MODE_PRIVATE).getBoolean(PREF_AUTO_AVM, false);
    }

    public static void setEnabled(Context c, boolean enabled) {
        if (c == null) return;
        c.getSharedPreferences("launcher", Context.MODE_PRIVATE).edit().putBoolean(PREF_ENABLED, enabled).apply();
        if (!enabled) dismiss(c);
    }

    public static void setAutoAvmEnabled(Context c, boolean enabled) {
        if (c == null) return;
        c.getSharedPreferences("launcher", Context.MODE_PRIVATE).edit().putBoolean(PREF_AUTO_AVM, enabled).apply();
    }

    public static void onSnapshot(final Context ctx, BydHal.Snapshot s) {
        if (ctx == null || s == null || !isEnabled(ctx)) return;
        if (s.turnSignal == null) return;
        // Skip while in Park or Reverse (360 AVM handles reverse automatically)
        String g = s.gear != null ? s.gear : "P";
        if ("R".equals(g) || "P".equals(g)) {
            DEBOUNCER.reset();
            avmLaunchedForTurn = false;
            dismiss(ctx);
            return;
        }
        final String side = DEBOUNCER.onRawSignal(s.turnSignal.intValue(), s.timestampMs);
        if (SIDE_OFF.equals(side)) {
            avmLaunchedForTurn = false;
            dismiss(ctx);
        } else if (!side.equals(shownSide)) {
            shownSide = side;
            final boolean autoAvm = isAutoAvmEnabled(ctx);
            final float spd = s.speedKmh != null ? s.speedKmh.floatValue() : 0f;
            UI.post(new Runnable() {
                public void run() {
                    showOverlay(ctx.getApplicationContext(), side, spd);
                    if (autoAvm && !avmLaunchedForTurn && spd < 35f) {
                        avmLaunchedForTurn = true;
                        BydCarActions.open360Panorama(ctx.getApplicationContext());
                    }
                }
            });
        }
    }

    /** Manual preview trigger from settings UI. */
    public static void preview(Context ctx, String side) {
        if (ctx == null) return;
        final String s = SIDE_RIGHT.equals(side) ? SIDE_RIGHT : SIDE_LEFT;
        shownSide = s;
        UI.post(new Runnable() {
            public void run() {
                showOverlay(ctx.getApplicationContext(), s, 28f);
                UI.postDelayed(new Runnable() {
                    public void run() { dismiss(ctx.getApplicationContext()); }
                }, 4000L);
            }
        });
    }

    public static void dismiss(final Context ctx) {
        shownSide = SIDE_OFF;
        UI.post(new Runnable() {
            public void run() {
                if (overlayView != null && ctx != null) {
                    try {
                        WindowManager wm = (WindowManager) ctx.getSystemService(Context.WINDOW_SERVICE);
                        if (wm != null) wm.removeView(overlayView);
                    } catch (Throwable ignored) { }
                    overlayView = null;
                }
            }
        });
    }

    private static boolean canDrawOverlay(Context c) {
        if (Build.VERSION.SDK_INT < 23) return true;
        try { return Settings.canDrawOverlays(c); } catch (Throwable ignored) { return false; }
    }

    private static void showOverlay(final Context c, String side, float speedKmh) {
        dismiss(c);
        if (!canDrawOverlay(c)) {
            Toast.makeText(c, (SIDE_LEFT.equals(side) ? "◀ 左侧盲区注意来车" : "▶ 右侧盲区注意来车") + "（授予悬浮窗可弹出卡片）", Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            WindowManager wm = (WindowManager) c.getSystemService(Context.WINDOW_SERVICE);
            if (wm == null) return;
            float d = c.getResources().getDisplayMetrics().density;
            LinearLayout card = new LinearLayout(c);
            card.setOrientation(LinearLayout.VERTICAL);
            int pad = Math.round(14 * d);
            card.setPadding(pad, Math.round(12 * d), pad, Math.round(12 * d));
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(0xE80A192F);
            bg.setCornerRadius(Math.round(18 * d));
            bg.setStroke(Math.max(2, Math.round(1.5f * d)), 0xFF38BDF8);
            card.setBackground(bg);

            TextView title = new TextView(c);
            title.setText(SIDE_LEFT.equals(side) ? "◀ 左侧转向盲区提示" : "▶ 右侧转向盲区提示");
            title.setTextColor(0xFFFFFFFF);
            title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
            title.setTypeface(Typeface.DEFAULT_BOLD);
            card.addView(title);

            TextView sub = new TextView(c);
            sub.setText(String.format(java.util.Locale.US, "车速 %.0f km/h · 点此调出原车 360 侧视", speedKmh));
            sub.setTextColor(0xCCBFD8FF);
            sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-2, -2);
            slp.topMargin = Math.round(4 * d);
            card.addView(sub, slp);

            card.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    BydCarActions.open360Panorama(c);
                    dismiss(c);
                }
            });

            int type = Build.VERSION.SDK_INT >= 26
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;
            WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                type,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
            lp.gravity = Gravity.BOTTOM | (SIDE_LEFT.equals(side) ? Gravity.LEFT : Gravity.RIGHT);
            lp.x = Math.round(24 * d);
            lp.y = Math.round(92 * d);
            wm.addView(card, lp);
            overlayView = card;
        } catch (Throwable ignored) { }
    }
}
