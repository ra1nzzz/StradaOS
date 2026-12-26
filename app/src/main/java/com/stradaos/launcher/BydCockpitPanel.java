package com.stradaos.launcher;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.DialogInterface;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.SystemClock;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewPropertyAnimator;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import java.util.List;
import java.util.Locale;

/**
 * 2022 比亚迪汉 DM-i 专属座舱控制面板。
 * 遵循 VehiclePanel 视觉风格（Main.BG/CARD/INNER/BTN/RED/TEXT/MUTED/SOFT/LIGHT），
 * 自适应 1920×1080 横屏与 1080×1920 竖屏，支持背景模糊、边缘滑回与返回键关闭。
 */
public class BydCockpitPanel extends FrameLayout implements BydHal.Listener {

    public interface Host {
        View backdrop();
        void onClosed();
    }

    private static final String[] TABS = {
        "三电与胎压",
        "空调座椅绿净",
        "门窗与车控",
        "DiLink 授权与向导"
    };

    private static long shotMs = -1;

    private final float k;
    private final Host host;
    private final boolean left;
    private float boardW;
    private float boardH;
    private float sheetW;
    private boolean narrow;

    private final ImageView blur;
    private final View dim;
    private final LinearLayout sheet;
    private final TextView statusTv;
    private final TextView modeBadge;
    private final TextView[] tabViews = new TextView[TABS.length];
    private final ScrollView scroll;
    private final LinearLayout content;

    private int activeTab = 0;
    private boolean open = false;
    private boolean adviceHighway = false;
    private boolean trackingSeek = false;
    private Bitmap shot;
    private BydHal.Snapshot cur;

    public BydCockpitPanel(Context c, float scale, float boardW, float boardH, boolean left, Host host) {
        super(c);
        this.k = scale > 0f ? scale : 1f;
        this.boardW = boardW > 0f ? boardW : 1280f;
        this.boardH = boardH > 0f ? boardH : 720f;
        this.left = left;
        this.host = host;

        setVisibility(GONE);
        setClickable(true);
        setFocusable(true);
        setFocusableInTouchMode(true);

        blur = new ImageView(c);
        blur.setScaleType(ImageView.ScaleType.FIT_XY);
        addView(blur, new LayoutParams(-1, -1));

        dim = new View(c);
        dim.setBackgroundColor(Main.LIGHT ? 0x66FFFFFF : 0x77000000);
        addView(dim, new LayoutParams(-1, -1));
        dim.setOnClickListener(new OnClickListener() {
            public void onClick(View v) { close(); }
        });

        sheet = new LinearLayout(c);
        sheet.setOrientation(LinearLayout.VERTICAL);
        sheet.setPadding(px(18), px(14), px(18), px(14));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor((Main.CARD & 0x00FFFFFF) | (Main.LIGHT ? 0xF2000000 : 0xEC000000));
        bg.setCornerRadius(px(24));
        bg.setStroke(Math.max(1, px(1)), Main.LIGHT ? 0x16000000 : 0x22FFFFFF);
        sheet.setBackground(bg);
        sheet.setClickable(true);
        addView(sheet, buildSheetLayoutParams());

        // 仅在明确横向滑动时拖动关闭，避免干扰竖向滚动或滑块操作
        sheet.setOnTouchListener(new OnTouchListener() {
            float x0, y0;
            boolean drag;

            public boolean onTouch(View v, MotionEvent e) {
                int act = e.getActionMasked();
                if (act == MotionEvent.ACTION_DOWN) {
                    x0 = e.getRawX();
                    y0 = e.getRawY();
                    drag = false;
                } else if (act == MotionEvent.ACTION_MOVE) {
                    float dx = e.getRawX() - x0;
                    float dy = e.getRawY() - y0;
                    if (!drag && Math.abs(dx) > px(36) && Math.abs(dx) > Math.abs(dy) * 1.6f) {
                        drag = true;
                    }
                    if (drag) {
                        sheet.setTranslationX(BydCockpitPanel.this.left ? Math.min(0, dx) : Math.max(0, dx));
                    }
                } else if (act == MotionEvent.ACTION_UP || act == MotionEvent.ACTION_CANCEL) {
                    if (drag && Math.abs(sheet.getTranslationX()) > px(96)) {
                        close();
                    } else if (drag) {
                        sheet.animate().translationX(0).setDuration(160).start();
                    }
                    drag = false;
                }
                return drag;
            }
        });

        // ── 顶部标题栏 ──
        LinearLayout head = new LinearLayout(c);
        head.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout titles = new LinearLayout(c);
        titles.setOrientation(LinearLayout.VERTICAL);
        titles.addView(tv("汉 DM-i 座舱控制", 21, Main.TEXT, true));
        statusTv = tv("", 12, Main.MUTED, false);
        statusTv.setSingleLine(true);
        statusTv.setEllipsize(TextUtils.TruncateAt.END);
        titles.addView(statusTv);
        head.addView(titles, new LinearLayout.LayoutParams(0, -2, 1));

        modeBadge = pill("待检测", Main.INNER, Main.SOFT);
        head.addView(modeBadge, lp(-2, px(34), px(8), 0));

        TextView closeBtn = pill("✕", Main.BTN, Main.TEXT);
        closeBtn.setOnClickListener(new OnClickListener() {
            public void onClick(View v) { close(); }
        });
        head.addView(closeBtn, lp(px(44), px(38), px(8), 0));
        sheet.addView(head);

        // ── 四标签栏 ──
        LinearLayout tabRow = new LinearLayout(c);
        tabRow.setOrientation(LinearLayout.HORIZONTAL);
        tabRow.setPadding(px(4), px(4), px(4), px(4));
        tabRow.setBackground(round(Main.INNER, 14));
        for (int i = 0; i < TABS.length; i++) {
            final int idx = i;
            TextView tvTab = tv(TABS[i], 13, Main.SOFT, true);
            tvTab.setGravity(Gravity.CENTER);
            tvTab.setSingleLine(true);
            tvTab.setEllipsize(TextUtils.TruncateAt.END);
            tvTab.setPadding(px(8), px(9), px(8), px(9));
            tvTab.setOnClickListener(new OnClickListener() {
                public void onClick(View v) { selectTab(idx); }
            });
            tabViews[i] = tvTab;
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, -2, 1);
            if (i > 0) tlp.leftMargin = px(4);
            tabRow.addView(tvTab, tlp);
        }
        LinearLayout.LayoutParams tabLp = new LinearLayout.LayoutParams(-1, -2);
        tabLp.topMargin = px(12);
        sheet.addView(tabRow, tabLp);

        // ── 可滚动内容区 ──
        scroll = new ScrollView(c);
        scroll.setVerticalScrollBarEnabled(false);
        content = new LinearLayout(c);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(0, px(12), 0, px(16));
        scroll.addView(content, new ViewGroup.LayoutParams(-1, -2));
        LinearLayout.LayoutParams scLp = new LinearLayout.LayoutParams(-1, 0, 1);
        scLp.topMargin = px(4);
        sheet.addView(scroll, scLp);

        updateTabStyles();
    }

    private LayoutParams buildSheetLayoutParams() {
        narrow = boardW < boardH;
        sheetW = (narrow ? 0.94f : 0.78f) * boardW;
        LayoutParams slp = new LayoutParams(Math.round(sheetW), -1);
        slp.gravity = left ? Gravity.LEFT : Gravity.RIGHT;
        slp.topMargin = px(12);
        slp.bottomMargin = px(12);
        if (left) slp.leftMargin = px(12);
        else slp.rightMargin = px(12);
        return slp;
    }

    public void resize(float newBoardW, float newBoardH) {
        if (newBoardW <= 0f || newBoardH <= 0f) return;
        this.boardW = newBoardW;
        this.boardH = newBoardH;
        sheet.setLayoutParams(buildSheetLayoutParams());
        if (open) renderContent();
    }

    public boolean isOpen() { return open; }

    public void selectTab(int index) {
        if (index < 0 || index >= TABS.length) return;
        activeTab = index;
        updateTabStyles();
        renderContent();
        scroll.scrollTo(0, 0);
    }

    public void refresh() {
        cur = BydHal.readSnapshot(getContext());
        renderHeader();
        if (!trackingSeek) renderContent();
    }

    public void open() {
        if (open) return;
        open = true;
        boolean deferred = slowShot();
        blur.setImageDrawable(null);
        blur.setAlpha(0f);
        dim.setAlpha(0f);
        if (!deferred) timedShot();
        setVisibility(VISIBLE);
        requestFocus();
        BydHal.addListener(this);
        cur = BydHal.readSnapshot(getContext());
        renderHeader();
        renderContent();

        float from = (left ? -1 : 1) * (sheetW + px(30));
        sheet.setTranslationX(from);
        ViewPropertyAnimator an = sheet.animate().translationX(0).setDuration(240)
            .setInterpolator(new DecelerateInterpolator(1.6f)).withLayer();
        if (deferred) {
            an.withEndAction(new Runnable() {
                public void run() {
                    post(new Runnable() {
                        public void run() {
                            if (!open) return;
                            timedShot();
                            blur.animate().alpha(1f).setDuration(200).start();
                        }
                    });
                }
            });
        } else {
            blur.animate().alpha(1f).setDuration(240).start();
        }
        an.start();
        dim.animate().alpha(1f).setDuration(240).start();
    }

    public void close() {
        if (!open) return;
        open = false;
        BydHal.removeListener(this);
        float to = (left ? -1 : 1) * (sheetW + px(30));
        sheet.animate().translationX(to).setDuration(200)
            .setInterpolator(new DecelerateInterpolator()).withLayer().start();
        dim.animate().alpha(0f).setDuration(200).start();
        blur.animate().alpha(0f).setDuration(200).withEndAction(new Runnable() {
            public void run() { finishClose(); }
        }).start();
    }

    public void closeNow() {
        if (!open) return;
        open = false;
        BydHal.removeListener(this);
        finishClose();
    }

    private void finishClose() {
        setVisibility(GONE);
        blur.setImageDrawable(null);
        if (shot != null) {
            shot.recycle();
            shot = null;
        }
        if (host != null) host.onClosed();
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (open && keyCode == KeyEvent.KEYCODE_BACK) {
            close();
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }

    @Override
    protected void onDetachedFromWindow() {
        BydHal.removeListener(this);
        super.onDetachedFromWindow();
    }

    @Override
    public void onSnapshot(final BydHal.Snapshot snapshot) {
        post(new Runnable() {
            public void run() {
                if (!open) return;
                cur = snapshot;
                renderHeader();
                if (!trackingSeek) renderContent();
            }
        });
    }

    public static ViewGroup.LayoutParams match() {
        return new LayoutParams(-1, -1);
    }

    // ───────────────────────── 背景模糊 ─────────────────────────

    private static boolean slowShot() {
        if (Build.VERSION.SDK_INT < 21) return true;
        return shotMs > 28;
    }

    private void timedShot() {
        long t0 = SystemClock.uptimeMillis();
        takeShot();
        long ms = SystemClock.uptimeMillis() - t0;
        shotMs = shotMs < 0 ? ms : (shotMs + ms) / 2;
    }

    private void takeShot() {
        View b = host != null ? host.backdrop() : null;
        if (b == null || b.getWidth() <= 0 || b.getHeight() <= 0) return;
        try {
            int f = 6;
            int w = Math.max(1, b.getWidth() / f);
            int h = Math.max(1, b.getHeight() / f);
            Bitmap bm = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            Canvas cv = new Canvas(bm);
            cv.drawColor(Main.BG);
            cv.scale(1f / f, 1f / f);
            int vis = getVisibility();
            if (b != this) setVisibility(INVISIBLE);
            try { b.draw(cv); } finally { setVisibility(vis); }
            VehiclePanel.boxBlur(bm, 3);
            VehiclePanel.boxBlur(bm, 3);
            VehiclePanel.boxBlur(bm, 3);
            if (shot != null) shot.recycle();
            shot = bm;
            blur.setImageBitmap(bm);
        } catch (Throwable t) {
            blur.setImageDrawable(null);
            blur.setBackgroundColor(Main.BG);
        }
    }

    // ───────────────────────── 头部与标签更新 ─────────────────────────

    private void renderHeader() {
        BydHal.Snapshot s = cur;
        if (s == null) return;
        BydHanDmiProfile.TrimSpec spec = BydHanDmiProfile.getSpec(s.trim);
        String sum = BydHal.formatSummary(s);
        statusTv.setText(spec.displayName + (sum.length() > 0 ? " · " + sum : " · 等待车机数据"));
        if (s.demoMode) {
            modeBadge.setText("演示沙盒");
            modeBadge.setBackground(round(ObdDialogs.AMBER, 12));
            modeBadge.setTextColor(0xFF1A1400);
        } else if (s.hardwareDetected && s.deniedDeviceCount == 0) {
            modeBadge.setText("真机已连接");
            modeBadge.setBackground(round(ObdDialogs.GOOD, 12));
            modeBadge.setTextColor(0xFFFFFFFF);
        } else if (s.hardwareDetected) {
            modeBadge.setText("需授权(" + s.deniedDeviceCount + ")");
            modeBadge.setBackground(round(ObdDialogs.DANGER, 12));
            modeBadge.setTextColor(0xFFFFFFFF);
        } else {
            modeBadge.setText("未检测到BYD");
            modeBadge.setBackground(round(Main.INNER, 12));
            modeBadge.setTextColor(Main.MUTED);
        }
    }

    private void updateTabStyles() {
        for (int i = 0; i < tabViews.length; i++) {
            boolean sel = i == activeTab;
            tabViews[i].setBackground(round(sel ? Main.RED : 0x00000000, 10));
            tabViews[i].setTextColor(sel ? 0xFFFFFFFF : Main.SOFT);
        }
    }

    private void renderContent() {
        content.removeAllViews();
        if (cur == null) cur = BydHal.readSnapshot(getContext());
        if (activeTab == 0) buildPowertrainTab(cur);
        else if (activeTab == 1) buildClimateTab(cur);
        else if (activeTab == 2) buildBodyTab(cur);
        else buildSetupTab(cur);
    }

    // ───────────────────────── Tab 0: 三电与胎压 ─────────────────────────

    private void buildPowertrainTab(final BydHal.Snapshot s) {
        final BydHanDmiProfile.TrimSpec spec = BydHanDmiProfile.getSpec(s.trim);

        // 核心三电数值卡
        LinearLayout topMetrics = new LinearLayout(getContext());
        topMetrics.setOrientation(narrow ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        LinearLayout row1 = metricRow(
            metricCard("SOC 电量", s.socPct != null ? s.socPct + "%" : "—",
                s.charging != null && s.charging.booleanValue() ? "充电中" : "SOH " + fmtInt(s.sohPct, "%"),
                s.socPct != null && s.socPct.intValue() <= 20 ? ObdDialogs.AMBER : ObdDialogs.GOOD),
            metricCard("纯电续航", fmtInt(s.evRangeKm, " km"), "WLTC " + spec.wltcEvKm + " km", Main.TEXT)
        );
        LinearLayout row2 = metricRow(
            metricCard("燃油续航", fmtInt(s.fuelRangeKm, " km"), spec.fuelTankL + "L 油箱", Main.TEXT),
            metricCard("12V 小电瓶", s.voltage12V != null ? String.format(Locale.US, "%.1f V", s.voltage12V) : "—",
                s.batteryPowerKw != null ? String.format(Locale.US, "功率 %.1f kW", s.batteryPowerKw) : spec.ehsCode,
                s.voltage12V != null && s.voltage12V.floatValue() < 12.0f ? ObdDialogs.DANGER : Main.TEXT)
        );
        if (narrow) {
            topMetrics.addView(row1);
            topMetrics.addView(row2, topLp(10));
        } else {
            topMetrics.addView(row1, new LinearLayout.LayoutParams(0, -2, 1));
            LinearLayout.LayoutParams r2lp = new LinearLayout.LayoutParams(0, -2, 1);
            r2lp.leftMargin = px(10);
            topMetrics.addView(row2, r2lp);
        }
        content.addView(topMetrics);

        // 行驶状态与双里程
        LinearLayout driveCard = card("行驶状态与 DM-i 双里程");
        LinearLayout dr = new LinearLayout(getContext());
        dr.addView(chipInfo("挡位", s.gear != null ? s.gear : "—", Main.RED), new LinearLayout.LayoutParams(0, -2, 1));
        dr.addView(chipInfo("车速", s.speedKmh != null ? String.format(Locale.US, "%.0f km/h", s.speedKmh) : "—", Main.TEXT), weightLp(1, 8));
        dr.addView(chipInfo("总里程", fmtInt(s.totalOdoKm, " km"), Main.TEXT), weightLp(1, 8));
        dr.addView(chipInfo("HEV/EV", (s.hevOdoKm != null ? s.hevOdoKm : "—") + "/" + (s.evOdoKm != null ? s.evOdoKm : "—"), Main.SOFT), weightLp(1, 8));
        driveCard.addView(dr, topLp(8));

        // 模式切换与动能回收
        LinearLayout ctrlRow = new LinearLayout(getContext());
        ctrlRow.setGravity(Gravity.CENTER_VERTICAL);
        boolean isEv = "EV".equalsIgnoreCase(s.driveMode);
        boolean isHev = "HEV".equalsIgnoreCase(s.driveMode);
        ctrlRow.addView(toggleBtn("EV 纯电", isEv, new OnClickListener() {
            public void onClick(View v) { apply(BydHal.setDriveMode(getContext(), "EV")); }
        }), new LinearLayout.LayoutParams(0, px(40), 1));
        ctrlRow.addView(toggleBtn("HEV 混动", isHev, new OnClickListener() {
            public void onClick(View v) { apply(BydHal.setDriveMode(getContext(), "HEV")); }
        }), weightLp(1, 8, px(40)));
        boolean fbStd = s.energyFeedback != null && s.energyFeedback.intValue() == BydHal.FEEDBACK_STANDARD;
        boolean fbMax = s.energyFeedback != null && s.energyFeedback.intValue() == BydHal.FEEDBACK_LARGE;
        ctrlRow.addView(toggleBtn("回收:标准", fbStd, new OnClickListener() {
            public void onClick(View v) { apply(BydHal.setEnergyFeedback(getContext(), BydHal.FEEDBACK_STANDARD)); }
        }), weightLp(1, 10, px(40)));
        ctrlRow.addView(toggleBtn("回收:较大", fbMax, new OnClickListener() {
            public void onClick(View v) { apply(BydHal.setEnergyFeedback(getContext(), BydHal.FEEDBACK_LARGE)); }
        }), weightLp(1, 8, px(40)));
        driveCard.addView(ctrlRow, topLp(10));

        // SOC 保电目标
        LinearLayout socRow = new LinearLayout(getContext());
        socRow.setGravity(Gravity.CENTER_VERTICAL);
        socRow.addView(tv("SOC 保电目标", 13, Main.SOFT, true), new LinearLayout.LayoutParams(0, -2, 1));
        int[] targets = {25, 50, 70};
        for (int i = 0; i < targets.length; i++) {
            final int t = targets[i];
            boolean sel = s.socTargetPct != null && Math.abs(s.socTargetPct.intValue() - t) <= 3;
            TextView b = toggleBtn(t + "%", sel, new OnClickListener() {
                public void onClick(View v) { apply(BydHal.setSocTarget(getContext(), t)); }
            });
            socRow.addView(b, lp(px(68), px(36), px(8), 0));
        }
        driveCard.addView(socRow, topLp(10));
        content.addView(driveCard, topLp(10));

        // 智能能耗建议
        int advSoc = s.socPct != null ? s.socPct.intValue() : 78;
        int advTarget = s.socTargetPct != null ? s.socTargetPct.intValue() : 25;
        BydHanDmiProfile.EnergyAdvice adv = BydHanDmiProfile.adviseEnergy(
            s.trim, advSoc, advTarget, s.driveMode, 18.0, adviceHighway ? 120.0 : 35.0, adviceHighway
        );
        LinearLayout advCard = card("能耗策略建议");
        LinearLayout advHead = new LinearLayout(getContext());
        advHead.setGravity(Gravity.CENTER_VERTICAL);
        advHead.addView(tv("推荐 " + adv.recommendedMode + " · 保电 " + adv.recommendedSocTarget + "%", 14, ObdDialogs.GOOD, true),
            new LinearLayout.LayoutParams(0, -2, 1));
        advHead.addView(toggleBtn(adviceHighway ? "高速工况" : "市区工况", adviceHighway, new OnClickListener() {
            public void onClick(View v) {
                adviceHighway = !adviceHighway;
                renderContent();
            }
        }), lp(px(96), px(32), px(8), 0));
        advCard.addView(advHead, topLp(6));
        TextView advMsg = tv(adv.reason + "\n" + adv.chargingAdvice, 12, Main.SOFT, false);
        advMsg.setSingleLine(false);
        advMsg.setLineSpacing(px(3), 1f);
        advCard.addView(advMsg, topLp(6));
        content.addView(advCard, topLp(10));

        // 四轮胎压图卡
        LinearLayout tyreCard = card("四轮胎压监测 · " + BydHanDmiProfile.TYRE_SPEC + "（冷态目标 2.5 bar / 250 kPa）");
        LinearLayout trow1 = new LinearLayout(getContext());
        trow1.addView(tyreCell("左前 FL", s.tyreFlKpa), new LinearLayout.LayoutParams(0, -2, 1));
        trow1.addView(tyreCell("右前 FR", s.tyreFrKpa), weightLp(1, 10));
        LinearLayout trow2 = new LinearLayout(getContext());
        trow2.addView(tyreCell("左后 RL", s.tyreRlKpa), new LinearLayout.LayoutParams(0, -2, 1));
        trow2.addView(tyreCell("右后 RR", s.tyreRrKpa), weightLp(1, 10));
        tyreCard.addView(trow1, topLp(8));
        tyreCard.addView(trow2, topLp(8));
        content.addView(tyreCard, topLp(10));

        // 仿真车速调试滑块
        LinearLayout simCard = card("仿真车速调试（演示沙盒 / 测试联调）");
        int curSpd = s.speedKmh != null ? Math.round(s.speedKmh.floatValue()) : 0;
        final TextView spdLbl = tv("当前仿真车速：" + curSpd + " km/h · 挡位 " + (s.gear != null ? s.gear : "—"), 13, Main.SOFT, false);
        simCard.addView(spdLbl, topLp(6));
        SeekBar sb = new SeekBar(getContext());
        sb.setMax(160);
        sb.setProgress(Math.max(0, Math.min(160, curSpd)));
        sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (fromUser) {
                    spdLbl.setText("当前仿真车速：" + progress + " km/h · 挡位 " + (progress > 0 ? "D" : "P"));
                }
            }
            public void onStartTrackingTouch(SeekBar seekBar) { trackingSeek = true; }
            public void onStopTrackingTouch(SeekBar seekBar) {
                trackingSeek = false;
                apply(BydHal.setDemoSpeedForTest(getContext(), seekBar.getProgress()));
            }
        });
        simCard.addView(sb, topLp(6));
        content.addView(simCard, topLp(10));
    }

    // ───────────────────────── Tab 1: 空调座椅绿净 ─────────────────────────

    private void buildClimateTab(final BydHal.Snapshot s) {
        final boolean acOn = s.acOn != null && s.acOn.booleanValue();
        final boolean rearOn = s.rearAcOn != null && s.rearAcOn.booleanValue();
        final boolean autoMode = s.acControlMode != null && s.acControlMode.intValue() == 0;
        final boolean recirc = s.acCycleMode != null && s.acCycleMode.intValue() == 1;
        final boolean defF = s.acDefrostFront != null && s.acDefrostFront.booleanValue();
        final boolean defR = s.acDefrostRear != null && s.acDefrostRear.booleanValue();
        final int tL = s.acTempLeftC != null ? s.acTempLeftC.intValue() : 22;
        final int tR = s.acTempRightC != null ? s.acTempRightC.intValue() : 23;
        final int wind = s.acWindLevel != null ? s.acWindLevel.intValue() : 3;

        LinearLayout acCard = card("双区自动空调（17–32°C · 1–7 档风量）");
        LinearLayout quick = new LinearLayout(getContext());
        quick.addView(toggleBtn(acOn ? "A/C 开" : "A/C 关", acOn, new OnClickListener() {
            public void onClick(View v) { apply(BydHal.setAcPower(getContext(), !acOn)); }
        }), new LinearLayout.LayoutParams(0, px(40), 1));
        quick.addView(toggleBtn("后排空调", rearOn, new OnClickListener() {
            public void onClick(View v) { apply(BydHal.setRearAcPower(getContext(), !rearOn)); }
        }), weightLp(1, 8, px(40)));
        quick.addView(toggleBtn(autoMode ? "AUTO" : "手动", autoMode, new OnClickListener() {
            public void onClick(View v) { apply(BydHal.setAcControlMode(getContext(), autoMode ? 1 : 0)); }
        }), weightLp(1, 8, px(40)));
        quick.addView(toggleBtn(recirc ? "内循环" : "外循环", recirc, new OnClickListener() {
            public void onClick(View v) { apply(BydHal.setAcCycle(getContext(), !recirc)); }
        }), weightLp(1, 8, px(40)));
        acCard.addView(quick, topLp(8));

        LinearLayout defRow = new LinearLayout(getContext());
        defRow.addView(toggleBtn("前除霜", defF, new OnClickListener() {
            public void onClick(View v) { apply(BydHal.setAcDefrost(getContext(), true, !defF)); }
        }), new LinearLayout.LayoutParams(0, px(38), 1));
        defRow.addView(toggleBtn("后除霜", defR, new OnClickListener() {
            public void onClick(View v) { apply(BydHal.setAcDefrost(getContext(), false, !defR)); }
        }), weightLp(1, 8, px(38)));
        final boolean vent = s.acVentilation != null && s.acVentilation.booleanValue();
        defRow.addView(toggleBtn("自然通风", vent, new OnClickListener() {
            public void onClick(View v) { apply(BydHal.setAcVentilation(getContext(), !vent)); }
        }), weightLp(1, 8, px(38)));
        acCard.addView(defRow, topLp(8));

        // 左右温区步进
        LinearLayout zones = new LinearLayout(getContext());
        zones.addView(tempStepper("主驾温度", tL, 1), new LinearLayout.LayoutParams(0, -2, 1));
        zones.addView(tempStepper("副驾温度", tR, 2), weightLp(1, 10));
        acCard.addView(zones, topLp(10));

        // 风量 1-7
        LinearLayout wRow = new LinearLayout(getContext());
        wRow.setGravity(Gravity.CENTER_VERTICAL);
        wRow.addView(tv("风量 " + wind + " 档", 13, Main.SOFT, true), new LinearLayout.LayoutParams(px(74), -2));
        for (int lv = BydHanDmiProfile.AC_MIN_WIND; lv <= BydHanDmiProfile.AC_MAX_WIND; lv++) {
            final int target = lv;
            TextView b = toggleBtn(String.valueOf(lv), wind == lv, new OnClickListener() {
                public void onClick(View v) { apply(BydHal.setAcWindLevel(getContext(), target)); }
            });
            wRow.addView(b, weightLp(1, lv == 1 ? 0 : 4, px(36)));
        }
        acCard.addView(wRow, topLp(10));
        content.addView(acCard);

        // 座椅通风/加热与方向盘加热
        LinearLayout seatCard = card("前排座椅通风 / 加热与方向盘加热（关 / 低 / 高）");
        final int dHeat = s.driverHeat != null ? s.driverHeat.intValue() : 0;
        final int dVent = s.driverVent != null ? s.driverVent.intValue() : 0;
        final int pHeat = s.passHeat != null ? s.passHeat.intValue() : 0;
        final int pVent = s.passVent != null ? s.passVent.intValue() : 0;
        final boolean stHeat = s.steeringHeat != null && s.steeringHeat.booleanValue();

        LinearLayout sRow1 = new LinearLayout(getContext());
        sRow1.addView(seatBtn("主驾通风", dVent, false, 1), new LinearLayout.LayoutParams(0, px(44), 1));
        sRow1.addView(seatBtn("主驾加热", dHeat, true, 1), weightLp(1, 8, px(44)));
        seatCard.addView(sRow1, topLp(8));

        LinearLayout sRow2 = new LinearLayout(getContext());
        sRow2.addView(seatBtn("副驾通风", pVent, false, 2), new LinearLayout.LayoutParams(0, px(44), 1));
        sRow2.addView(seatBtn("副驾加热", pHeat, true, 2), weightLp(1, 8, px(44)));
        seatCard.addView(sRow2, topLp(8));

        TextView stBtn = toggleBtn(stHeat ? "方向盘加热：已开启" : "方向盘加热：关闭", stHeat, new OnClickListener() {
            public void onClick(View v) { apply(BydHal.setSteeringHeat(getContext(), !stHeat)); }
        });
        seatCard.addView(stBtn, topLp(8, px(42)));
        content.addView(seatCard, topLp(10));

        // 绿净 PM2.5 与负离子
        LinearLayout pmCard = card("绿净 PM2.5 与负离子空气净化");
        LinearLayout pmRow = new LinearLayout(getContext());
        pmRow.addView(metricCard("车内 PM2.5", fmtInt(s.pm25In, ""), pmQualityLabel(s.pm25In),
            s.pm25In != null && s.pm25In.intValue() > 75 ? ObdDialogs.AMBER : ObdDialogs.GOOD),
            new LinearLayout.LayoutParams(0, -2, 1));
        pmRow.addView(metricCard("车外 PM2.5", fmtInt(s.pm25Out, ""), pmQualityLabel(s.pm25Out), Main.TEXT),
            weightLp(1, 10));
        pmCard.addView(pmRow, topLp(8));

        final boolean anion = (s.anionOn != null && s.anionOn.booleanValue())
            || (s.pm25PowerOn != null && s.pm25PowerOn.booleanValue());
        TextView purBtn = toggleBtn(anion ? "负离子绿净：净化中" : "负离子绿净：已关闭", anion, new OnClickListener() {
            public void onClick(View v) { apply(BydHal.setAirPurifier(getContext(), !anion)); }
        });
        pmCard.addView(purBtn, topLp(8, px(42)));
        content.addView(pmCard, topLp(10));
    }

    // ───────────────────────── Tab 2: 门窗与车控 ─────────────────────────

    private void buildBodyTab(final BydHal.Snapshot s) {
        // 门状态 6 格
        LinearLayout doorCard = card("车身状态（四门 / 后备箱 / 引擎盖）");
        String[] doorNames = {"左前门", "右前门", "左后门", "右后门", "后备箱", "引擎盖"};
        LinearLayout dr1 = new LinearLayout(getContext());
        LinearLayout dr2 = new LinearLayout(getContext());
        for (int i = 0; i < 6; i++) {
            Boolean openFlag = (s.doorsOpen != null && i < s.doorsOpen.length) ? s.doorsOpen[i] : null;
            View cell = statusChip(doorNames[i], openFlag == null ? "—" : openFlag.booleanValue() ? "未关" : "已关",
                openFlag != null && openFlag.booleanValue() ? ObdDialogs.AMBER : ObdDialogs.GOOD);
            LinearLayout row = i < 3 ? dr1 : dr2;
            row.addView(cell, i % 3 == 0 ? new LinearLayout.LayoutParams(0, -2, 1) : weightLp(1, 8));
        }
        doorCard.addView(dr1, topLp(8));
        doorCard.addView(dr2, topLp(8));
        content.addView(doorCard);

        // 四窗一键控制
        LinearLayout winCard = card("四窗一键控制");
        LinearLayout wr = new LinearLayout(getContext());
        int ws = s.windowState != null ? s.windowState.intValue() : -1;
        wr.addView(toggleBtn("一键升窗", ws == BydHal.WIN_CLOSE, new OnClickListener() {
            public void onClick(View v) { apply(BydHal.setWindows(getContext(), BydHal.WIN_CLOSE)); }
        }), new LinearLayout.LayoutParams(0, px(42), 1));
        wr.addView(toggleBtn("透气微开", ws == BydHal.WIN_VENT, new OnClickListener() {
            public void onClick(View v) { apply(BydHal.setWindows(getContext(), BydHal.WIN_VENT)); }
        }), weightLp(1, 8, px(42)));
        wr.addView(toggleBtn("一键降窗", ws == BydHal.WIN_OPEN, new OnClickListener() {
            public void onClick(View v) { apply(BydHal.setWindows(getContext(), BydHal.WIN_OPEN)); }
        }), weightLp(1, 8, px(42)));
        winCard.addView(wr, topLp(8));
        content.addView(winCard, topLp(10));

        // 天窗与遮阳帘
        LinearLayout roofCard = card("全景天窗与遮阳帘（0–100%）");
        int roofPct = s.sunroofPct != null ? s.sunroofPct.intValue() : 0;
        int shadePct = s.sunshadePct != null ? s.sunshadePct.intValue() : 0;
        roofCard.addView(percentControl("天窗开度", roofPct, true), topLp(8));
        roofCard.addView(percentControl("遮阳帘开度", shadePct, false), topLp(10));
        content.addView(roofCard, topLp(10));

        // 门锁（二次确认）
        final boolean locked = s.allLocked != null && s.allLocked.booleanValue();
        LinearLayout lockCard = card("全车门锁（安全操作需二次确认）");
        LinearLayout lr = new LinearLayout(getContext());
        lr.addView(toggleBtn(locked ? "当前：已落锁（点击重新落锁）" : "落锁全车", locked, new OnClickListener() {
            public void onClick(View v) { confirmDoorLock(true, s); }
        }), new LinearLayout.LayoutParams(0, px(42), 1));
        lr.addView(toggleBtn("解锁全车", s.allLocked != null && !locked, new OnClickListener() {
            public void onClick(View v) { confirmDoorLock(false, s); }
        }), weightLp(1, 8, px(42)));
        lockCard.addView(lr, topLp(8));
        content.addView(lockCard, topLp(10));

        // 快捷车控：360、旋转屏、日行灯、声浪
        LinearLayout actCard = card("快捷车控与外部灯光");
        LinearLayout ar1 = new LinearLayout(getContext());
        ar1.addView(actionBtn("360° 全景影像", new OnClickListener() {
            public void onClick(View v) {
                boolean ok = BydCarActions.open360Panorama(getContext());
                toast(ok ? "已请求打开 360° 全景影像" : "未找到 com.byd.avc 全景应用");
            }
        }), new LinearLayout.LayoutParams(0, px(44), 1));
        ar1.addView(actionBtn("旋转屏幕 (横/竖)", new OnClickListener() {
            public void onClick(View v) {
                Activity act = findActivity(getContext());
                boolean ok = BydCarActions.toggleScreenRotation(act);
                toast(ok ? "已发送旋转屏指令" : "当前环境不支持旋转屏幕");
            }
        }), weightLp(1, 8, px(44)));
        actCard.addView(ar1, topLp(8));

        final boolean drl = s.drlOn != null && s.drlOn.booleanValue();
        final boolean vsim = s.engineVoiceSimOn != null && s.engineVoiceSimOn.booleanValue();
        LinearLayout ar2 = new LinearLayout(getContext());
        ar2.addView(toggleBtn(drl ? "日行灯：开" : "日行灯：关", drl, new OnClickListener() {
            public void onClick(View v) { apply(BydHal.setDrl(getContext(), !drl)); }
        }), new LinearLayout.LayoutParams(0, px(42), 1));
        ar2.addView(toggleBtn(vsim ? "模拟声浪：开" : "模拟声浪：关", vsim, new OnClickListener() {
            public void onClick(View v) { apply(BydHal.setEngineVoiceSimulator(getContext(), !vsim)); }
        }), weightLp(1, 8, px(42)));
        actCard.addView(ar2, topLp(8));
        content.addView(actCard, topLp(10));
    }

    // ───────────────────────── Tab 3: DiLink 授权与向导 ─────────────────────────

    private void buildSetupTab(final BydHal.Snapshot s) {
        final BydHanDmiProfile.TrimSpec spec = BydHanDmiProfile.getSpec(s.trim);

        LinearLayout envCard = card("硬件检测与运行模式");
        envCard.addView(tv(BydHanDmiProfile.MODEL_NAME + "\n" + BydHanDmiProfile.PLATFORM_INFO
            + "\n" + BydHanDmiProfile.SCREEN_SPEC
            + "\n硬件检测：" + (s.hardwareDetected ? "已发现 BYD 车机环境" : "非 BYD 设备（可使用演示沙盒体验）")
            + (s.vin != null && s.vin.length() > 0 ? "\nVIN：" + s.vin : ""),
            12, Main.SOFT, false), topLp(6));

        TextView demoBtn = toggleBtn(s.demoMode ? "演示沙盒：已开启（点击切回真机）" : "演示沙盒：已关闭（点击开启体验）",
            s.demoMode, new OnClickListener() {
                public void onClick(View v) {
                    BydHal.setDemoMode(getContext(), !s.demoMode);
                    refresh();
                    toast(!s.demoMode ? "已开启演示沙盒模式" : "已切换为真机检测模式");
                }
            });
        envCard.addView(demoBtn, topLp(10, px(42)));
        content.addView(envCard);

        // 车型切换
        LinearLayout trimCard = card("车型配置档案切换");
        LinearLayout tr = new LinearLayout(getContext());
        boolean is121 = BydHanDmiProfile.TRIM_121.equals(s.trim);
        tr.addView(toggleBtn("121KM 尊贵/尊享/领航", is121, new OnClickListener() {
            public void onClick(View v) {
                BydHanDmiProfile.setSavedTrim(getContext(), BydHanDmiProfile.TRIM_121);
                refresh();
                toast("已切换至 121KM 车型档案");
            }
        }), new LinearLayout.LayoutParams(0, px(42), 1));
        tr.addView(toggleBtn("242KM 旗舰型", !is121, new OnClickListener() {
            public void onClick(View v) {
                BydHanDmiProfile.setSavedTrim(getContext(), BydHanDmiProfile.TRIM_242);
                refresh();
                toast("已切换至 242KM 旗舰型档案");
            }
        }), weightLp(1, 8, px(42)));
        trimCard.addView(tr, topLp(8));

        String specLine = spec.displayName + "（" + spec.variantNote + "）\n"
            + "电池：" + spec.batteryKwh + " kWh 刀片电池 · NEDC " + spec.nedcEvKm + "km / WLTC " + spec.wltcEvKm + "km\n"
            + "动力：" + spec.ehsCode + " (" + spec.motorKw + "kW/" + spec.motorNm + "N·m) + " + spec.engineCode + "\n"
            + "亏电油耗：" + spec.fuelConsL100 + " L/100km · 油箱 " + spec.fuelTankL + "L · " + spec.chargeSummary;
        TextView specTv = tv(specLine, 12, Main.SOFT, false);
        specTv.setSingleLine(false);
        specTv.setLineSpacing(px(3), 1f);
        trimCard.addView(specTv, topLp(8));

        TextView maintBtn = actionBtn("一键导入 DM-i 双里程保养模板", new OnClickListener() {
            public void onClick(View v) {
                int added = BydHanDmiProfile.installMaintenanceTemplates(getContext());
                toast(added > 0 ? "已导入 " + added + " 项 DM-i 保养提醒" : "DM-i 保养模板已存在，无需重复导入");
            }
        });
        trimCard.addView(maintBtn, topLp(10, px(42)));
        content.addView(trimCard, topLp(10));

        // 合法系统设置深链
        LinearLayout linkCard = card("DiLink 系统授权与设置入口");
        LinearLayout lr1 = new LinearLayout(getContext());
        lr1.addView(actionBtn("BYD 调试 / ADB", new OnClickListener() {
            public void onClick(View v) { BydCarActions.openAdbSettings(getContext()); }
        }), new LinearLayout.LayoutParams(0, px(40), 1));
        lr1.addView(actionBtn("自启动管理", new OnClickListener() {
            public void onClick(View v) { BydCarActions.openAutoStartSettings(getContext()); }
        }), weightLp(1, 8, px(40)));
        linkCard.addView(lr1, topLp(8));

        LinearLayout lr2 = new LinearLayout(getContext());
        lr2.addView(actionBtn("无障碍服务", new OnClickListener() {
            public void onClick(View v) { BydCarActions.openAccessibilitySettings(getContext()); }
        }), new LinearLayout.LayoutParams(0, px(40), 1));
        lr2.addView(actionBtn("车辆设置", new OnClickListener() {
            public void onClick(View v) { BydCarActions.openCarSettings(getContext()); }
        }), weightLp(1, 8, px(40)));
        linkCard.addView(lr2, topLp(8));

        LinearLayout lr3 = new LinearLayout(getContext());
        lr3.addView(actionBtn("悬浮窗权限", new OnClickListener() {
            public void onClick(View v) { BydCarActions.openOverlaySettings(getContext()); }
        }), new LinearLayout.LayoutParams(0, px(40), 1));
        lr3.addView(actionBtn("查看 / 复制 ADB 授权命令", new OnClickListener() {
            public void onClick(View v) { showAdbCommandsDialog(); }
        }), weightLp(1, 8, px(40)));
        linkCard.addView(lr3, topLp(8));
        content.addView(linkCard, topLp(10));

        // 权限状态表
        LinearLayout permCard = card("当前权限状态（严禁伪造权限上下文）");
        TextView permTv = tv(BydCarActions.checkPermissionStatus(getContext()), 12, Main.SOFT, false);
        permTv.setSingleLine(false);
        permTv.setLineSpacing(px(2), 1f);
        permCard.addView(permTv, topLp(8));
        TextView refBtn = actionBtn("刷新状态与权限检查", new OnClickListener() {
            public void onClick(View v) { refresh(); }
        });
        permCard.addView(refBtn, topLp(8, px(38)));
        content.addView(permCard, topLp(10));
    }

    // ───────────────────────── 对话框与动作辅助 ─────────────────────────

    private void confirmDoorLock(final boolean lock, BydHal.Snapshot s) {
        if (!lock && s != null && s.isMoving()) {
            showConfirmDialog("行车解锁警告",
                "检测到车辆当前车速 " + String.format(Locale.US, "%.0f km/h", s.speedKmh) + "，确认仍要解锁全车门锁吗？",
                "确认解锁", new Runnable() {
                    public void run() { apply(BydHal.setDoorLock(getContext(), false)); }
                });
            return;
        }
        showConfirmDialog(lock ? "确认落锁全车？" : "确认解锁全车？",
            lock ? "将向车机门锁模块发送全车落锁指令。" : "将向车机门锁模块发送全车解锁指令，请确认车外环境安全。",
            lock ? "落锁" : "解锁", new Runnable() {
                public void run() { apply(BydHal.setDoorLock(getContext(), lock)); }
            });
    }

    private void showConfirmDialog(String title, String message, String posLabel, final Runnable onConfirm) {
        Activity act = findActivity(getContext());
        if (act == null) {
            toast("无法弹出确认框：当前非 Activity 上下文");
            return;
        }
        new TB(act, Main.dlg()).raw()
            .setTitle(title)
            .setMessage(message)
            .setPositiveButton(posLabel, new DialogInterface.OnClickListener() {
                public void onClick(DialogInterface d, int w) { onConfirm.run(); }
            })
            .setNegativeButton("取消", null)
            .show();
    }

    private void showAdbCommandsDialog() {
        final String pkg = getContext().getPackageName();
        List<String> cmds = BydCarActions.buildAdbGrantCommands(pkg);
        final StringBuilder all = new StringBuilder();
        for (int i = 0; i < cmds.size(); i++) {
            if (i > 0) all.append('\n');
            all.append(cmds.get(i));
        }
        final String cmdText = all.toString();
        Activity act = findActivity(getContext());
        if (act == null) {
            copyToClipboard(cmdText);
            return;
        }
        TextView msgTv = tv(cmdText, 11, Main.TEXT, false);
        msgTv.setSingleLine(false);
        msgTv.setTypeface(Typeface.MONOSPACE);
        msgTv.setTextIsSelectable(true);
        msgTv.setPadding(px(14), px(10), px(14), px(10));
        ScrollView sv = new ScrollView(act);
        sv.addView(msgTv);

        new TB(act, Main.dlg()).raw().wide()
            .setTitle("ADB 合法授权命令（需在电脑终端执行）")
            .setView(sv)
            .setPositiveButton("一键复制", new DialogInterface.OnClickListener() {
                public void onClick(DialogInterface d, int w) { copyToClipboard(cmdText); }
            })
            .setNegativeButton("关闭", null)
            .show();
    }

    private void copyToClipboard(String text) {
        try {
            ClipboardManager cm = (ClipboardManager) getContext().getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(ClipData.newPlainText("BYD ADB 命令", text));
                toast("已复制 ADB 授权命令到剪贴板");
                return;
            }
        } catch (Throwable ignored) { }
        toast("复制失败，请长按文本手动复制");
    }

    private void apply(BydHal.OpResult r) {
        if (r != null && r.message.length() > 0) toast(r.message);
        refresh();
    }

    private void toast(String msg) {
        try {
            Toast.makeText(getContext(), msg, Toast.LENGTH_SHORT).show();
        } catch (Throwable ignored) { }
    }

    private static Activity findActivity(Context c) {
        Context curCtx = c;
        while (curCtx instanceof ContextWrapper) {
            if (curCtx instanceof Activity) return (Activity) curCtx;
            curCtx = ((ContextWrapper) curCtx).getBaseContext();
        }
        return null;
    }

    // ───────────────────────── UI 组件工厂 ─────────────────────────

    private View tempStepper(String label, final int tempC, final int zone) {
        LinearLayout box = new LinearLayout(getContext());
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(px(12), px(10), px(12), px(10));
        box.setBackground(round(Main.INNER, 14));
        box.addView(tv(label, 12, Main.MUTED, false));
        LinearLayout row = new LinearLayout(getContext());
        row.setGravity(Gravity.CENTER_VERTICAL);
        TextView minus = pill("−", Main.BTN, Main.TEXT);
        minus.setOnClickListener(new OnClickListener() {
            public void onClick(View v) { apply(BydHal.setAcTemp(getContext(), zone, tempC - 1)); }
        });
        TextView val = tv(tempC + "°C", 22, Main.TEXT, true);
        val.setGravity(Gravity.CENTER);
        TextView plus = pill("+", Main.BTN, Main.TEXT);
        plus.setOnClickListener(new OnClickListener() {
            public void onClick(View v) { apply(BydHal.setAcTemp(getContext(), zone, tempC + 1)); }
        });
        row.addView(minus, lp(px(46), px(38), 0, 0));
        row.addView(val, new LinearLayout.LayoutParams(0, -2, 1));
        row.addView(plus, lp(px(46), px(38), 0, 0));
        box.addView(row, topLp(6));
        return box;
    }

    private View seatBtn(String label, final int level, final boolean heating, final int seat) {
        String lvTxt = level == 0 ? "关" : level == 1 ? "低" : "高";
        int bg = level == 0 ? Main.BTN : (heating ? Main.RED : 0xFF1F7AE0);
        int fg = level == 0 ? Main.TEXT : 0xFFFFFFFF;
        TextView b = pill(label + "：" + lvTxt, bg, fg);
        b.setOnClickListener(new OnClickListener() {
            public void onClick(View v) {
                int next = (level + 1) % 3;
                apply(BydHal.setSeatComfort(getContext(), seat, heating, next));
            }
        });
        return b;
    }

    private View percentControl(final String label, final int pct, final boolean sunroof) {
        LinearLayout wrap = new LinearLayout(getContext());
        wrap.setOrientation(LinearLayout.VERTICAL);
        final TextView titleTv = tv(label + "：" + pct + "%", 13, Main.SOFT, true);
        wrap.addView(titleTv);
        final SeekBar sb = new SeekBar(getContext());
        sb.setMax(100);
        sb.setProgress(Math.max(0, Math.min(100, pct)));
        sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (fromUser) titleTv.setText(label + "：" + progress + "%");
            }
            public void onStartTrackingTouch(SeekBar seekBar) { trackingSeek = true; }
            public void onStopTrackingTouch(SeekBar seekBar) {
                trackingSeek = false;
                apply(sunroof
                    ? BydHal.setSunroof(getContext(), seekBar.getProgress())
                    : BydHal.setSunshade(getContext(), seekBar.getProgress()));
            }
        });
        wrap.addView(sb, topLp(4));
        LinearLayout presets = new LinearLayout(getContext());
        int[] vals = {0, 20, 50, 100};
        String[] names = {"关 0%", "透气 20%", "半开 50%", "全开 100%"};
        for (int i = 0; i < vals.length; i++) {
            final int pv = vals[i];
            TextView pb = toggleBtn(names[i], Math.abs(pct - pv) <= 5, new OnClickListener() {
                public void onClick(View v) {
                    apply(sunroof
                        ? BydHal.setSunroof(getContext(), pv)
                        : BydHal.setSunshade(getContext(), pv));
                }
            });
            presets.addView(pb, i == 0 ? new LinearLayout.LayoutParams(0, px(34), 1) : weightLp(1, 6, px(34)));
        }
        wrap.addView(presets, topLp(6));
        return wrap;
    }

    private View tyreCell(String pos, Integer kpa) {
        LinearLayout cell = new LinearLayout(getContext());
        cell.setOrientation(LinearLayout.VERTICAL);
        cell.setPadding(px(12), px(10), px(12), px(10));
        int lv = kpa != null ? BydHanDmiProfile.tyreAlertLevel(kpa.intValue()) : -1;
        int accent = lv == 2 ? ObdDialogs.DANGER : lv == 1 ? ObdDialogs.AMBER : lv == 0 ? ObdDialogs.GOOD : Main.MUTED;
        GradientDrawable g = new GradientDrawable();
        g.setColor(Main.INNER);
        g.setCornerRadius(px(14));
        g.setStroke(Math.max(1, px(1)), (accent & 0x00FFFFFF) | 0x66000000);
        cell.setBackground(g);
        cell.addView(tv(pos, 12, Main.MUTED, false));
        cell.addView(tv(kpa != null ? BydHanDmiProfile.formatBar(kpa.intValue()) + " bar" : "—", 20, Main.TEXT, true), topLp(2));
        cell.addView(tv(kpa != null ? kpa + " kPa · " + BydHanDmiProfile.tyreAlertLabel(kpa.intValue()) : "暂无数据", 11, accent, true), topLp(2));
        return cell;
    }

    private LinearLayout card(String title) {
        LinearLayout c = new LinearLayout(getContext());
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(px(14), px(12), px(14), px(12));
        c.setBackground(round(Main.LIGHT ? 0x0B000000 : 0x10FFFFFF, 16));
        TextView t = tv(title, 12, Main.MUTED, true);
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        c.addView(t);
        return c;
    }

    private LinearLayout metricRow(View leftCard, View rightCard) {
        LinearLayout r = new LinearLayout(getContext());
        r.addView(leftCard, new LinearLayout.LayoutParams(0, -2, 1));
        r.addView(rightCard, weightLp(1, 10));
        return r;
    }

    private View metricCard(String label, String value, String sub, int valColor) {
        LinearLayout c = new LinearLayout(getContext());
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(px(14), px(12), px(14), px(12));
        c.setBackground(round(Main.INNER, 16));
        c.addView(tv(label, 12, Main.MUTED, false));
        c.addView(tv(value, 24, valColor, true), topLp(4));
        TextView s = tv(sub, 11, Main.SOFT, false);
        s.setSingleLine(true);
        s.setEllipsize(TextUtils.TruncateAt.END);
        c.addView(s, topLp(2));
        return c;
    }

    private View chipInfo(String label, String value, int color) {
        LinearLayout c = new LinearLayout(getContext());
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(px(10), px(8), px(10), px(8));
        c.setBackground(round(Main.INNER, 12));
        c.addView(tv(label, 11, Main.MUTED, false));
        TextView v = tv(value, 16, color, true);
        v.setSingleLine(true);
        v.setEllipsize(TextUtils.TruncateAt.END);
        c.addView(v, topLp(2));
        return c;
    }

    private View statusChip(String label, String state, int color) {
        LinearLayout c = new LinearLayout(getContext());
        c.setOrientation(LinearLayout.VERTICAL);
        c.setGravity(Gravity.CENTER);
        c.setPadding(px(10), px(8), px(10), px(8));
        GradientDrawable g = new GradientDrawable();
        g.setColor(Main.INNER);
        g.setCornerRadius(px(12));
        g.setStroke(Math.max(1, px(1)), (color & 0x00FFFFFF) | 0x55000000);
        c.setBackground(g);
        c.addView(tv(label, 12, Main.SOFT, false));
        c.addView(tv(state, 14, color, true), topLp(2));
        return c;
    }

    private TextView toggleBtn(String text, boolean active, OnClickListener listener) {
        TextView b = pill(text, active ? Main.RED : Main.BTN, active ? 0xFFFFFFFF : Main.TEXT);
        b.setOnClickListener(listener);
        return b;
    }

    private TextView actionBtn(String text, OnClickListener listener) {
        TextView b = pill(text, Main.BTN, Main.TEXT);
        b.setOnClickListener(listener);
        return b;
    }

    private TextView tv(String s, float size, int color, boolean bold) {
        TextView t = new TextView(getContext());
        t.setText(s != null ? s : "");
        t.setTextSize(TypedValue.COMPLEX_UNIT_PX, size * k * Main.FONT);
        t.setTextColor(color);
        t.setIncludeFontPadding(false);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    private TextView pill(String s, int bg, int fg) {
        TextView t = tv(s, 13, fg, true);
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        t.setGravity(Gravity.CENTER);
        t.setPadding(px(10), 0, px(10), 0);
        t.setBackground(round(bg, 12));
        return t;
    }

    private GradientDrawable round(int color, float r) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(px(r));
        return d;
    }

    private int px(float v) { return Math.round(v * k); }

    private LinearLayout.LayoutParams lp(int w, int h, int l, int t) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(w, h);
        p.leftMargin = l;
        p.topMargin = t;
        return p;
    }

    private LinearLayout.LayoutParams topLp(float dpTop) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
        p.topMargin = px(dpTop);
        return p;
    }

    private LinearLayout.LayoutParams topLp(float dpTop, int h) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, h);
        p.topMargin = px(dpTop);
        return p;
    }

    private LinearLayout.LayoutParams weightLp(float w, float dpLeft) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, -2, w);
        p.leftMargin = px(dpLeft);
        return p;
    }

    private LinearLayout.LayoutParams weightLp(float w, float dpLeft, int h) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, h, w);
        p.leftMargin = px(dpLeft);
        return p;
    }

    private static String fmtInt(Integer v, String unit) {
        return v == null ? "—" : v.intValue() + unit;
    }

    private static String pmQualityLabel(Integer pm) {
        if (pm == null) return "无传感器数据";
        int v = pm.intValue();
        if (v <= 35) return "优";
        if (v <= 75) return "良";
        if (v <= 115) return "轻度污染";
        return "重度污染";
    }
}
