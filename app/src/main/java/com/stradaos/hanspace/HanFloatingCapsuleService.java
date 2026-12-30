package com.stradaos.hanspace;

import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.Locale;

/**
 * Global 7-field floating mini vehicle telemetry capsule (SYSTEM_ALERT_WINDOW).
 * Shown ONLY when HanSpace is in background (auto-hidden when HanSpace is foregrounded).
 * Displays: 挡位/车速 · SOC% · EV续航 · 燃油续航/油量 · 温度 · 12V电压 · 通道状态.
 * Draggable with edge snap; tap returns to HanSpace. Strict Java 8 / minSdk 16 compatible.
 */
public class HanFloatingCapsuleService extends Service implements BydHal.Listener {

    public static final String PREF_ENABLED = "hanspace_floating_capsule";
    private static final String ACTION_SHOW = "com.stradaos.hanspace.CAPSULE_SHOW";
    private static final String ACTION_HIDE = "com.stradaos.hanspace.CAPSULE_HIDE";
    private static final String PREF_X = "capsule_pos_x";
    private static final String PREF_Y = "capsule_pos_y";

    private final Handler ui = new Handler(Looper.getMainLooper());
    private WindowManager wm;
    private LinearLayout root;
    private TextView line1Tv;
    private TextView line2Tv;
    private WindowManager.LayoutParams lp;
    private boolean attached = false;

    private final Runnable ticker = new Runnable() {
        public void run() {
            if (!attached) return;
            updateText(BydHal.readSnapshot(HanFloatingCapsuleService.this));
            ui.postDelayed(this, 3000L);
        }
    };

    public static boolean isEnabled(Context c) {
        if (c == null) return false;
        return c.getSharedPreferences("launcher", Context.MODE_PRIVATE).getBoolean(PREF_ENABLED, false);
    }

    public static void setEnabled(Context c, boolean enabled) {
        if (c == null) return;
        c.getSharedPreferences("launcher", Context.MODE_PRIVATE).edit().putBoolean(PREF_ENABLED, enabled).apply();
        if (!enabled) hide(c);
    }

    public static boolean canDrawOverlay(Context c) {
        if (c == null) return false;
        if (Build.VERSION.SDK_INT < 23) return true;
        try { return Settings.canDrawOverlays(c); } catch (Throwable ignored) { return false; }
    }

    public static void showIfAllowed(Context c) {
        if (c == null || !isEnabled(c) || !canDrawOverlay(c)) return;
        try {
            Intent i = new Intent(c, HanFloatingCapsuleService.class);
            i.setAction(ACTION_SHOW);
            c.startService(i);
        } catch (Throwable ignored) { }
    }

    public static void hide(Context c) {
        if (c == null) return;
        try {
            Intent i = new Intent(c, HanFloatingCapsuleService.class);
            i.setAction(ACTION_HIDE);
            c.startService(i);
        } catch (Throwable ignored) { }
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent != null ? intent.getAction() : ACTION_SHOW;
        if (ACTION_HIDE.equals(action) || !isEnabled(this) || !canDrawOverlay(this)) {
            detach();
            stopSelf();
            return START_NOT_STICKY;
        }
        attach();
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        detach();
        super.onDestroy();
    }

    public void onSnapshot(final BydHal.Snapshot snapshot) {
        ui.post(new Runnable() {
            public void run() {
                if (attached) updateText(snapshot);
            }
        });
    }

    private void attach() {
        if (attached) {
            updateText(BydHal.lastSnapshot());
            return;
        }
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        if (wm == null) return;
        final float d = getResources().getDisplayMetrics().density;
        final SharedPreferences sp = getSharedPreferences("launcher", MODE_PRIVATE);

        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(Math.round(12 * d), Math.round(7 * d), Math.round(12 * d), Math.round(7 * d));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xD80A162B);
        bg.setCornerRadius(Math.round(18 * d));
        bg.setStroke(Math.max(1, Math.round(1 * d)), 0x557CCBFF);
        root.setBackground(bg);

        line1Tv = new TextView(this);
        line1Tv.setTextColor(0xFFFFFFFF);
        line1Tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        line1Tv.setTypeface(Typeface.DEFAULT_BOLD);
        line1Tv.setSingleLine(true);
        root.addView(line1Tv);

        line2Tv = new TextView(this);
        line2Tv.setTextColor(0xCCBFD8FF);
        line2Tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
        line2Tv.setSingleLine(true);
        LinearLayout.LayoutParams l2 = new LinearLayout.LayoutParams(-2, -2);
        l2.topMargin = Math.round(2 * d);
        root.addView(line2Tv, l2);

        int type = Build.VERSION.SDK_INT >= 26
            ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            : WindowManager.LayoutParams.TYPE_PHONE;
        lp = new WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.LEFT;
        lp.x = sp.getInt(PREF_X, Math.round(24 * d));
        lp.y = sp.getInt(PREF_Y, Math.round(120 * d));

        root.setOnTouchListener(new View.OnTouchListener() {
            int initX, initY;
            float downX, downY;
            boolean moved;
            public boolean onTouch(View v, MotionEvent e) {
                int a = e.getActionMasked();
                if (a == MotionEvent.ACTION_DOWN) {
                    initX = lp.x;
                    initY = lp.y;
                    downX = e.getRawX();
                    downY = e.getRawY();
                    moved = false;
                    return true;
                }
                if (a == MotionEvent.ACTION_MOVE) {
                    float dx = e.getRawX() - downX;
                    float dy = e.getRawY() - downY;
                    if (Math.abs(dx) > 6 * d || Math.abs(dy) > 6 * d) moved = true;
                    if (moved) {
                        lp.x = initX + Math.round(dx);
                        lp.y = initY + Math.round(dy);
                        try { wm.updateViewLayout(root, lp); } catch (Throwable ignored) { }
                    }
                    return true;
                }
                if (a == MotionEvent.ACTION_UP) {
                    if (!moved) {
                        try {
                            Intent i = new Intent(HanFloatingCapsuleService.this, Main.class);
                            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
                            startActivity(i);
                        } catch (Throwable ignored) { }
                    } else {
                        int screenW = getResources().getDisplayMetrics().widthPixels;
                        lp.x = lp.x + root.getWidth() / 2 < screenW / 2 ? Math.round(12 * d) : Math.max(0, screenW - root.getWidth() - Math.round(12 * d));
                        try { wm.updateViewLayout(root, lp); } catch (Throwable ignored) { }
                        sp.edit().putInt(PREF_X, lp.x).putInt(PREF_Y, lp.y).apply();
                    }
                    return true;
                }
                return false;
            }
        });

        try {
            wm.addView(root, lp);
            attached = true;
            BydHal.addListener(this);
            updateText(BydHal.lastSnapshot());
            ui.removeCallbacks(ticker);
            ui.postDelayed(ticker, 3000L);
        } catch (Throwable ignored) {
            attached = false;
        }
    }

    private void detach() {
        ui.removeCallbacksAndMessages(null);
        BydHal.removeListener(this);
        if (attached && wm != null && root != null) {
            try { wm.removeView(root); } catch (Throwable ignored) { }
        }
        attached = false;
        root = null;
    }

    private void updateText(BydHal.Snapshot s) {
        if (line1Tv == null || line2Tv == null) return;
        if (s == null) {
            line1Tv.setText("汉Space · 待连接车况");
            line2Tv.setText("轻点返回座舱");
            return;
        }
        String gear = s.gear != null ? s.gear : "P";
        String spd = s.speedKmh != null ? Math.round(s.speedKmh.floatValue()) + "km/h" : "0km/h";
        String soc = s.socPct != null ? s.socPct + "%" : "—";
        String ev = s.evRangeKm != null ? "EV " + s.evRangeKm + "km" : "EV —";
        String fuel = s.fuelRangeKm != null ? "油 " + s.fuelRangeKm + "km" : "油 —";
        String fPct = s.fuelPct != null ? s.fuelPct + "%" : "";
        String temp = (s.cabinTempC != null ? s.cabinTempC + "°" : (s.acTempLeftC != null ? s.acTempLeftC + "°" : "—"))
            + (s.outsideTempC != null ? "/" + s.outsideTempC + "°" : "");
        String v12 = s.voltage12V != null ? String.format(Locale.US, "%.1fV", s.voltage12V.floatValue()) : "—";
        String mode = s.demoMode ? "演示" : s.shizukuAutoserviceActive ? "直连" : "只读";

        line1Tv.setText(gear + " " + spd + " · " + soc + " · " + ev + " · " + fuel + (fPct.length() > 0 ? "(" + fPct + ")" : ""));
        line2Tv.setText("内/外 " + temp + " · 12V " + v12 + " · " + mode + " · 点按返回");
    }
}
