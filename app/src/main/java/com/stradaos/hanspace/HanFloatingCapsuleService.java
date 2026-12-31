package com.stradaos.hanspace;

import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.Locale;

/**
 * HanSpace 3.2 Global Floating Overlay Engine (SYSTEM_ALERT_WINDOW).
 * Surpasses commercial car-launcher overlays with 3 seamless user-selectable modes and
 * strict R-gear reverse-camera safety auto-hide:
 * 1) {@link #MODE_CAPSULE}: 7-field vehicle telemetry + live synced .lrc lyric strip + mini media controls
 * 2) {@link #MODE_LYRICS_BAR}: Frosted-glass global desktop 2-line synced .lrc lyrics bar
 * 3) {@link #MODE_ASSISTIVE_BALL}: Compact glowing Assistive Ball (tap returns home, long-press opens quick dock)
 *
 * Automatically hides whenever HanSpace is foregrounded OR whenever BYD gear is "R" (Reverse),
 * never obstructing the factory 360° backup camera. Strict Java 8 / minSdk 16 compatible.
 */
public class HanFloatingCapsuleService extends Service
        implements BydHal.Listener, HanLyricsOverlayBus.Listener {

    public static final String PREF_ENABLED = "hanspace_floating_capsule";
    public static final String PREF_MODE = "hanspace_floating_mode";
    public static final String MODE_CAPSULE = "capsule";
    public static final String MODE_LYRICS_BAR = "lyrics_bar";
    public static final String MODE_ASSISTIVE_BALL = "assistive_ball";

    private static final String ACTION_SHOW = "com.stradaos.hanspace.CAPSULE_SHOW";
    private static final String ACTION_HIDE = "com.stradaos.hanspace.CAPSULE_HIDE";
    private static final String ACTION_REFRESH = "com.stradaos.hanspace.CAPSULE_REFRESH";
    private static final String PREF_X = "capsule_pos_x";
    private static final String PREF_Y = "capsule_pos_y";
    private static volatile boolean serviceRunning = false;
    private static volatile boolean hanSpaceForeground = false;
    private static volatile HanFloatingCapsuleService activeInstance = null;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private WindowManager wm;
    private LinearLayout root;
    private TextView line1Tv;
    private TextView line2Tv;
    private TextView lyricLineTv;
    private LinearLayout mediaMiniRow;
    private LinearLayout ballDockRow;
    private TextView ballTextTv;
    private WindowManager.LayoutParams lp;
    private boolean attached = false;
    private boolean ballExpanded = false;
    private boolean hiddenByReverse = false;
    private String activeMode = MODE_CAPSULE;

    private final Runnable ticker = new Runnable() {
        public void run() {
            if (!attached) return;
            BydHal.Snapshot snap = BydHal.readSnapshot(HanFloatingCapsuleService.this);
            applyReverseVisibility(snap);
            if (!hiddenByReverse) {
                updateOverlayContent(snap, HanLyricsOverlayBus.getCurrent());
            }
            HanLyricsOverlayBus.TrackState ts = HanLyricsOverlayBus.getCurrent();
            long nextDelay = (ts != null && ts.playing && !ts.lyrics.isEmpty()) ? 450L : 2500L;
            ui.postDelayed(this, nextDelay);
        }
    };

    /** Pure JVM-testable helper: Reverse gear MUST hide floating overlay to protect backup camera. */
    public static boolean shouldHideForGear(String gear) {
        return gear != null && "R".equalsIgnoreCase(gear.trim());
    }

    public static String normalizeDisplayMode(String mode) {
        if (mode == null) return MODE_CAPSULE;
        String m = mode.trim().toLowerCase(Locale.US);
        if (MODE_LYRICS_BAR.equals(m) || "lyrics".equals(m)) return MODE_LYRICS_BAR;
        if (MODE_ASSISTIVE_BALL.equals(m) || "ball".equals(m)) return MODE_ASSISTIVE_BALL;
        return MODE_CAPSULE;
    }

    public static String cycleDisplayMode(String current) {
        String m = normalizeDisplayMode(current);
        if (MODE_CAPSULE.equals(m)) return MODE_LYRICS_BAR;
        if (MODE_LYRICS_BAR.equals(m)) return MODE_ASSISTIVE_BALL;
        return MODE_CAPSULE;
    }

    public static String modeLabel(String mode) {
        String m = normalizeDisplayMode(mode);
        if (MODE_LYRICS_BAR.equals(m)) return "桌面悬浮歌词";
        if (MODE_ASSISTIVE_BALL.equals(m)) return "全局小白点";
        return "车况+灵动歌词胶囊";
    }

    public static String getDisplayMode(Context c) {
        if (c == null) return MODE_CAPSULE;
        try {
            return normalizeDisplayMode(c.getSharedPreferences("launcher", Context.MODE_PRIVATE)
                .getString(PREF_MODE, MODE_CAPSULE));
        } catch (Throwable ignored) {
            return MODE_CAPSULE;
        }
    }

    public static void setDisplayMode(Context c, String mode) {
        if (c == null) return;
        String safe = normalizeDisplayMode(mode);
        c.getSharedPreferences("launcher", Context.MODE_PRIVATE).edit().putString(PREF_MODE, safe).apply();
        if (shouldAllowOverlayAttach(isEnabled(c), canDrawOverlay(c), hanSpaceForeground) && serviceRunning) {
            try {
                Intent i = new Intent(c, HanFloatingCapsuleService.class);
                i.setAction(ACTION_REFRESH);
                c.startService(i);
            } catch (Throwable ignored) { }
        }
    }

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

    /** Authoritative foreground ownership invoked exclusively from HanSpaceActivity lifecycle. */
    public static void setHanSpaceForeground(Context c, boolean foreground) {
        hanSpaceForeground = foreground;
        if (foreground) {
            HanFloatingCapsuleService inst = activeInstance;
            if (inst != null) {
                inst.detachImmediatelyOnMain();
            }
            if (c != null) {
                try { c.stopService(new Intent(c, HanFloatingCapsuleService.class)); } catch (Throwable ignored) { }
            }
        } else {
            showIfAllowed(c);
        }
    }

    public static void showIfAllowed(Context c) {
        if (c == null || !shouldAllowOverlayAttach(isEnabled(c), canDrawOverlay(c), hanSpaceForeground)) return;
        try {
            Intent i = new Intent(c, HanFloatingCapsuleService.class);
            i.setAction(ACTION_SHOW);
            c.startService(i);
        } catch (Throwable ignored) { }
    }

    public static void hide(Context c) {
        HanFloatingCapsuleService inst = activeInstance;
        if (inst != null) {
            inst.detachImmediatelyOnMain();
        }
        if (c == null) return;
        try {
            c.stopService(new Intent(c, HanFloatingCapsuleService.class));
        } catch (Throwable ignored) { }
    }

    /** Pure JVM-testable helper: floating overlay must never attach while HanSpace itself is foregrounded. */
    public static boolean shouldAllowOverlayAttach(boolean enabled, boolean canDraw, boolean hanSpaceInForeground) {
        return enabled && canDraw && !hanSpaceInForeground;
    }

    private void detachImmediatelyOnMain() {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            detach();
            stopSelf();
        } else {
            ui.post(new Runnable() {
                public void run() {
                    detach();
                    stopSelf();
                }
            });
        }
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        try { BydVehicleCoordinator.attach(getApplicationContext()); } catch (Throwable ignored) { }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent != null ? intent.getAction() : ACTION_SHOW;
        if (ACTION_HIDE.equals(action) || !shouldAllowOverlayAttach(isEnabled(this), canDrawOverlay(this), hanSpaceForeground)) {
            detach();
            serviceRunning = false;
            stopSelf();
            return START_NOT_STICKY;
        }
        String desiredMode = getDisplayMode(this);
        if (ACTION_REFRESH.equals(action) && attached && !desiredMode.equals(activeMode)) {
            detach();
        }
        activeMode = desiredMode;
        activeInstance = this;
        serviceRunning = true;
        attach();
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        if (activeInstance == this) activeInstance = null;
        serviceRunning = false;
        detach();
        super.onDestroy();
    }

    public void onSnapshot(final BydHal.Snapshot snapshot) {
        ui.post(new Runnable() {
            public void run() {
                if (!attached) return;
                applyReverseVisibility(snapshot);
                if (!hiddenByReverse) {
                    updateOverlayContent(snapshot, HanLyricsOverlayBus.getCurrent());
                }
            }
        });
    }

    public void onTrackStateChanged(final HanLyricsOverlayBus.TrackState state) {
        ui.post(new Runnable() {
            public void run() {
                if (!attached || hiddenByReverse) return;
                updateOverlayContent(BydHal.lastSnapshot(), state);
            }
        });
    }

    private void applyReverseVisibility(BydHal.Snapshot s) {
        boolean rev = s != null && shouldHideForGear(s.gear);
        hiddenByReverse = rev;
        if (root != null) {
            root.setVisibility(rev ? View.GONE : View.VISIBLE);
        }
    }

    private void attach() {
        if (!shouldAllowOverlayAttach(isEnabled(this), canDrawOverlay(this), hanSpaceForeground)) {
            detach();
            stopSelf();
            return;
        }
        if (attached) {
            BydHal.Snapshot s = BydHal.lastSnapshot();
            applyReverseVisibility(s);
            if (!hiddenByReverse) updateOverlayContent(s, HanLyricsOverlayBus.getCurrent());
            return;
        }
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        if (wm == null) return;
        final float d = getResources().getDisplayMetrics().density;
        final SharedPreferences sp = getSharedPreferences("launcher", MODE_PRIVATE);
        ballExpanded = false;

        root = new LinearLayout(this);
        line1Tv = null;
        line2Tv = null;
        lyricLineTv = null;
        mediaMiniRow = null;
        ballDockRow = null;
        ballTextTv = null;

        if (MODE_ASSISTIVE_BALL.equals(activeMode)) {
            buildAssistiveBall(d);
        } else if (MODE_LYRICS_BAR.equals(activeMode)) {
            buildLyricsBar(d);
        } else {
            buildCapsuleLayout(d);
        }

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
        lp.y = sp.getInt(PREF_Y, Math.round(110 * d));

        attachDragAndTapHandler(d, sp);

        try {
            wm.addView(root, lp);
            attached = true;
            BydHal.addListener(this);
            HanLyricsOverlayBus.addListener(this);
            BydHal.Snapshot initSnap = BydHal.lastSnapshot();
            applyReverseVisibility(initSnap);
            if (!hiddenByReverse) updateOverlayContent(initSnap, HanLyricsOverlayBus.getCurrent());
            ui.removeCallbacks(ticker);
            ui.postDelayed(ticker, 500L);
        } catch (Throwable ignored) {
            attached = false;
        }
    }

    private void buildCapsuleLayout(float d) {
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(Math.round(14 * d), Math.round(10 * d), Math.round(14 * d), Math.round(10 * d));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xE8132134);
        bg.setCornerRadius(Math.round(20 * d));
        bg.setStroke(Math.max(1, Math.round(1 * d)), 0x3D9CC8F5);
        root.setBackground(bg);

        line1Tv = makeTv(12.5f, 0xFFF5F7FA, true);
        root.addView(line1Tv);

        line2Tv = makeTv(10.5f, 0xFFA4AEBE, false);
        LinearLayout.LayoutParams l2 = new LinearLayout.LayoutParams(-2, -2);
        l2.topMargin = Math.round(3 * d);
        root.addView(line2Tv, l2);

        // Live synced lyric line (vector music icon + text) + crisp vector playback controls
        mediaMiniRow = new LinearLayout(this);
        mediaMiniRow.setOrientation(LinearLayout.HORIZONTAL);
        mediaMiniRow.setGravity(Gravity.CENTER_VERTICAL);
        HanDockIcons.IconView capMusicIc = new HanDockIcons.IconView(this, HanDockIcons.IconKind.MUSIC, HanDesignTokens.ACCENT_EV);
        capMusicIc.setStrokeDp(1.7f);
        LinearLayout.LayoutParams cmLp = new LinearLayout.LayoutParams(Math.round(13 * d), Math.round(13 * d));
        cmLp.rightMargin = Math.round(5 * d);
        mediaMiniRow.addView(capMusicIc, cmLp);
        lyricLineTv = makeTv(11.5f, HanDesignTokens.ACCENT_EV, true);
        lyricLineTv.setMaxWidth(Math.round(248 * d));
        mediaMiniRow.addView(lyricLineTv, new LinearLayout.LayoutParams(-2, -2));

        addMiniCtrlBtn(mediaMiniRow, HanDockIcons.IconKind.PREV, KeyEvent.KEYCODE_MEDIA_PREVIOUS, d);
        addMiniCtrlBtn(mediaMiniRow, HanDockIcons.IconKind.PLAY, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, d);
        addMiniCtrlBtn(mediaMiniRow, HanDockIcons.IconKind.NEXT, KeyEvent.KEYCODE_MEDIA_NEXT, d);

        LinearLayout.LayoutParams ml = new LinearLayout.LayoutParams(-2, -2);
        ml.topMargin = Math.round(6 * d);
        root.addView(mediaMiniRow, ml);
    }

    private void buildLyricsBar(float d) {
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER_HORIZONTAL);
        root.setPadding(Math.round(18 * d), Math.round(10 * d), Math.round(18 * d), Math.round(10 * d));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xE4132134);
        bg.setCornerRadius(Math.round(24 * d));
        bg.setStroke(Math.max(1, Math.round(1 * d)), 0x3D9CC8F5);
        root.setBackground(bg);

        LinearLayout lyricMainRow = new LinearLayout(this);
        lyricMainRow.setOrientation(LinearLayout.HORIZONTAL);
        lyricMainRow.setGravity(Gravity.CENTER_VERTICAL);
        HanDockIcons.IconView barMusicIc = new HanDockIcons.IconView(this, HanDockIcons.IconKind.MUSIC, HanDesignTokens.ACCENT_EV);
        barMusicIc.setStrokeDp(1.8f);
        LinearLayout.LayoutParams bmLp = new LinearLayout.LayoutParams(Math.round(15 * d), Math.round(15 * d));
        bmLp.rightMargin = Math.round(7 * d);
        lyricMainRow.addView(barMusicIc, bmLp);
        lyricLineTv = makeTv(15.5f, 0xFFF5F7FA, true);
        lyricLineTv.setMaxWidth(Math.round(444 * d));
        lyricLineTv.setShadowLayer(4f * d, 0f, 1f * d, 0x88000000);
        lyricMainRow.addView(lyricLineTv, new LinearLayout.LayoutParams(-2, -2));
        root.addView(lyricMainRow);

        line2Tv = makeTv(11.5f, 0xFFA4AEBE, false);
        line2Tv.setMaxWidth(Math.round(440 * d));
        LinearLayout.LayoutParams l2 = new LinearLayout.LayoutParams(-2, -2);
        l2.topMargin = Math.round(3 * d);
        root.addView(line2Tv, l2);
    }

    private void buildAssistiveBall(float d) {
        root.setOrientation(LinearLayout.HORIZONTAL);
        root.setGravity(Gravity.CENTER_VERTICAL);
        root.setPadding(Math.round(5 * d), Math.round(5 * d), Math.round(5 * d), Math.round(5 * d));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xE8132134);
        bg.setCornerRadius(Math.round(28 * d));
        bg.setStroke(Math.max(1, Math.round(1 * d)), 0x429CC8F5);
        root.setBackground(bg);

        ballTextTv = makeTv(12f, 0xFFFFFFFF, true);
        ballTextTv.setGravity(Gravity.CENTER);
        GradientDrawable orb = new GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            new int[]{HanSpace.SAPPHIRE, HanDesignTokens.ACCENT_PRIMARY});
        orb.setShape(GradientDrawable.OVAL);
        orb.setStroke(Math.max(1, Math.round(1 * d)), 0x44FFFFFF);
        ballTextTv.setBackground(orb);
        ballTextTv.setText("汉");
        root.addView(ballTextTv, new LinearLayout.LayoutParams(Math.round(46 * d), Math.round(46 * d)));

        ballDockRow = new LinearLayout(this);
        ballDockRow.setOrientation(LinearLayout.HORIZONTAL);
        ballDockRow.setGravity(Gravity.CENTER_VERTICAL);
        ballDockRow.setVisibility(View.GONE);
        addBallShortcut(ballDockRow, "主页", d, new View.OnClickListener() {
            public void onClick(View v) { returnToMain(); }
        });
        addBallShortcut(ballDockRow, "360°", d, new View.OnClickListener() {
            public void onClick(View v) { BydCarActions.open360Panorama(HanFloatingCapsuleService.this); }
        });
        addBallShortcut(ballDockRow, "切歌", d, new View.OnClickListener() {
            public void onClick(View v) { dispatchMediaKey(KeyEvent.KEYCODE_MEDIA_NEXT); }
        });
        addBallShortcut(ballDockRow, "切形态", d, new View.OnClickListener() {
            public void onClick(View v) {
                setDisplayMode(HanFloatingCapsuleService.this, cycleDisplayMode(activeMode));
            }
        });
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(-2, -2);
        dlp.leftMargin = Math.round(8 * d);
        root.addView(ballDockRow, dlp);
    }

    private void addMiniCtrlBtn(LinearLayout parent, HanDockIcons.IconKind kind, final int keyCode, float d) {
        FrameLayout b = new FrameLayout(this);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xFF21334C);
        bg.setCornerRadius(Math.round(10 * d));
        b.setBackground(bg);
        HanDockIcons.IconView iv = new HanDockIcons.IconView(this, kind, 0xFFF5F7FA);
        iv.setStrokeDp(1.7f);
        b.addView(iv, new FrameLayout.LayoutParams(Math.round(14 * d), Math.round(14 * d), Gravity.CENTER));
        b.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { dispatchMediaKey(keyCode); }
        });
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(Math.round(32 * d), Math.round(28 * d));
        blp.leftMargin = Math.round(6 * d);
        parent.addView(b, blp);
    }

    private void addBallShortcut(LinearLayout parent, String text, float d, View.OnClickListener click) {
        TextView b = makeTv(11.5f, 0xFFF5F7FA, true);
        b.setText(text);
        b.setGravity(Gravity.CENTER);
        b.setPadding(Math.round(11 * d), Math.round(8 * d), Math.round(11 * d), Math.round(8 * d));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xFF21334C);
        bg.setCornerRadius(Math.round(14 * d));
        b.setBackground(bg);
        b.setOnClickListener(click);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(-2, -2);
        blp.rightMargin = Math.round(6 * d);
        parent.addView(b, blp);
    }

    private void attachDragAndTapHandler(final float d, final SharedPreferences sp) {
        root.setOnTouchListener(new View.OnTouchListener() {
            int initX, initY;
            float downX, downY;
            long downAt;
            boolean moved;

            public boolean onTouch(View v, MotionEvent e) {
                int a = e.getActionMasked();
                if (a == MotionEvent.ACTION_DOWN) {
                    initX = lp.x;
                    initY = lp.y;
                    downX = e.getRawX();
                    downY = e.getRawY();
                    downAt = SystemClock.uptimeMillis();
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
                    long heldMs = SystemClock.uptimeMillis() - downAt;
                    if (!moved) {
                        if (heldMs >= 480L) {
                            if (MODE_ASSISTIVE_BALL.equals(activeMode) && ballDockRow != null) {
                                ballExpanded = !ballExpanded;
                                ballDockRow.setVisibility(ballExpanded ? View.VISIBLE : View.GONE);
                                try { wm.updateViewLayout(root, lp); } catch (Throwable ignored) { }
                            } else {
                                setDisplayMode(HanFloatingCapsuleService.this, cycleDisplayMode(activeMode));
                            }
                        } else {
                            returnToMain();
                        }
                    } else {
                        int screenW = getResources().getDisplayMetrics().widthPixels;
                        lp.x = lp.x + root.getWidth() / 2 < screenW / 2
                            ? Math.round(12 * d)
                            : Math.max(0, screenW - root.getWidth() - Math.round(12 * d));
                        try { wm.updateViewLayout(root, lp); } catch (Throwable ignored) { }
                        sp.edit().putInt(PREF_X, lp.x).putInt(PREF_Y, lp.y).apply();
                    }
                    return true;
                }
                return false;
            }
        });
    }

    private void returnToMain() {
        try {
            Intent i = getPackageManager().getLaunchIntentForPackage(getPackageName());
            if (i == null) {
                i = new Intent(Intent.ACTION_MAIN)
                    .addCategory(Intent.CATEGORY_LAUNCHER)
                    .setPackage(getPackageName());
            }
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
            startActivity(i);
        } catch (Throwable ignored) { }
    }

    private void dispatchMediaKey(int keyCode) {
        try {
            AudioManager am = (AudioManager) getSystemService(AUDIO_SERVICE);
            if (am != null && Build.VERSION.SDK_INT >= 19) {
                am.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, keyCode));
                am.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, keyCode));
            }
        } catch (Throwable ignored) { }
    }

    private void detach() {
        ui.removeCallbacksAndMessages(null);
        BydHal.removeListener(this);
        HanLyricsOverlayBus.removeListener(this);
        if (attached && wm != null && root != null) {
            try { wm.removeView(root); } catch (Throwable ignored) { }
        }
        attached = false;
        root = null;
    }

    private TextView makeTv(float sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setTextColor(color);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        return t;
    }

    private void updateOverlayContent(BydHal.Snapshot s, HanLyricsOverlayBus.TrackState ts) {
        long nowElapsed = SystemClock.elapsedRealtime();
        HanLyricsOverlayBus.LyricPair lpPair = null;
        if (ts != null && !ts.lyrics.isEmpty()) {
            lpPair = HanLyricsOverlayBus.resolveCurrentAndNextLine(ts.lyrics, ts.estimatedPositionMs(nowElapsed));
        }

        if (MODE_ASSISTIVE_BALL.equals(activeMode)) {
            if (ballTextTv != null) {
                if (s != null && s.speedKmh != null && s.speedKmh.floatValue() >= 2f) {
                    ballTextTv.setText(String.valueOf(Math.round(s.speedKmh.floatValue())));
                } else if (s != null && s.socPct != null) {
                    ballTextTv.setText(s.socPct + "%");
                } else {
                    ballTextTv.setText("汉");
                }
            }
            return;
        }

        if (MODE_LYRICS_BAR.equals(activeMode)) {
            if (lyricLineTv != null && line2Tv != null) {
                if (lpPair != null && lpPair.currentLine.length() > 0) {
                    lyricLineTv.setText(lpPair.currentLine);
                    line2Tv.setText(lpPair.nextLine.length() > 0
                        ? lpPair.nextLine
                        : ((ts.title.length() > 0 ? ts.title : "汉Space") + " · 长按切形态 · 点按回主页"));
                } else if (ts != null && ts.title.length() > 0) {
                    lyricLineTv.setText(ts.title + (ts.artist.length() > 0 ? " - " + ts.artist : ""));
                    line2Tv.setText("等待同步歌词 · 长按切换小白点或胶囊 · 点按返回");
                } else {
                    lyricLineTv.setText("汉Space 悬浮歌词已就绪");
                    line2Tv.setText("播放汽水 / QQ / 网易云 / 酷我自动同步 · 长按切形态");
                }
            }
            return;
        }

        // Default MODE_CAPSULE (7-field telemetry + live synced lyrics)
        if (line1Tv == null || line2Tv == null) return;
        if (s == null) {
            line1Tv.setText("汉Space · 待连接车况");
            line2Tv.setText("点按返回座舱 · 长按切换悬浮歌词/小白点");
        } else {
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
            line2Tv.setText("内/外 " + temp + " · 12V " + v12 + " · " + mode + " · 长按切形态");
        }
        if (lyricLineTv != null) {
            if (lpPair != null && lpPair.currentLine.length() > 0) {
                lyricLineTv.setText(lpPair.currentLine);
            } else if (ts != null && ts.title.length() > 0) {
                lyricLineTv.setText(ts.title);
            } else {
                lyricLineTv.setText("点按返回汉Space");
            }
        }
    }
}
