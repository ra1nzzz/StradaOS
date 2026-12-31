package com.stradaos.hanspace;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.SharedPreferences;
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
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.List;
import java.util.Locale;

/**
 * 2022 比亚迪汉 DM-i 专属座舱控制面板。
 * 遵循 VehiclePanel 视觉风格（HanDesignTokens.bgCanvas(HanDesignTokens.isLight())/CARD/INNER/BTN/RED/TEXT/MUTED/SOFT/LIGHT），
 * 自适应 1920×1080 横屏与 1080×1920 竖屏，支持背景模糊、边缘滑回与返回键关闭。
 */
public class BydCockpitPanel extends FrameLayout implements BydHal.Listener {

    public interface Host {
        View backdrop();
        void onClosed();
    }

    private static final int ACCENT = HanDesignTokens.ACCENT_PRIMARY;

    private static final String[] TABS = {
        "三电胎压",
        "空调绿净",
        "门窗车控",
        "车机授权",
        "行程哨兵"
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
    private final TextView titleTv;
    private final TextView statusTv;
    private final TextView modeBadge;
    private final FrameLayout closeBtn;
    private final HanDockIcons.IconView closeIc;
    private final LinearLayout tabRow;
    private final TextView feedbackTv;
    private final TextView[] tabViews = new TextView[TABS.length];
    private final ScrollView scroll;
    private final LinearLayout content;
    private final HanMotion.DrawerDragHelper dragHelper;

    private int activeTab = 0;
    private int scrollRestoreGen = 0;
    private boolean open = false;
    private boolean adviceHighway = false;
    private boolean trackingSeek = false;
    private Bitmap shot;
    private BydHal.Snapshot cur;
    private Runnable pendingFeedbackHide;
    private Runnable pendingBlurTask;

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
        dim.setBackgroundColor(HanDesignTokens.isLight() ? 0x66FFFFFF : 0x77000000);
        addView(dim, new LayoutParams(-1, -1));
        dim.setOnClickListener(new OnClickListener() {
            public void onClick(View v) { close(); }
        });

        sheet = new LinearLayout(c);
        sheet.setOrientation(LinearLayout.VERTICAL);
        sheet.setPadding(px(18), px(14), px(18), px(14));
        sheet.setClickable(true);
        addView(sheet, buildSheetLayoutParams());

        dragHelper = new HanMotion.DrawerDragHelper(sheet, dim, blur, left, new Runnable() {
            public void run() { close(); }
        });

        // ── 顶部标题栏 ──
        LinearLayout head = new LinearLayout(c);
        head.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout titles = new LinearLayout(c);
        titles.setOrientation(LinearLayout.VERTICAL);
        titleTv = tv("汉 DM-i 座舱控制", 21, HanDesignTokens.textPrimary(HanDesignTokens.isLight()), true);
        titles.addView(titleTv);
        statusTv = tv("", 12, HanDesignTokens.textSecondary(HanDesignTokens.isLight()), false);
        statusTv.setSingleLine(true);
        statusTv.setEllipsize(TextUtils.TruncateAt.END);
        titles.addView(statusTv);
        head.addView(titles, new LinearLayout.LayoutParams(0, -2, 1));

        modeBadge = pill("待检测", HanDesignTokens.surfaceControl(HanDesignTokens.isLight()), HanDesignTokens.textSecondary(HanDesignTokens.isLight()));
        head.addView(modeBadge, lp(-2, px(34), px(8), 0));

        closeBtn = new FrameLayout(c);
        closeBtn.setContentDescription("关闭");
        closeIc = new HanDockIcons.IconView(c, HanDockIcons.IconKind.CLOSE, HanDesignTokens.textPrimary(HanDesignTokens.isLight()));
        closeIc.setStrokeDp(1.9f);
        closeBtn.addView(closeIc, new LayoutParams(px(18), px(18), Gravity.CENTER));
        closeBtn.setOnClickListener(new OnClickListener() {
            public void onClick(View v) { close(); }
        });
        HanMotion.attachPressFeedback(closeBtn);
        head.addView(closeBtn, lp(px(44), px(44), px(8), 0));
        sheet.addView(head);

        // ── 五标签栏（午夜蓝灰同源分段条，零省略号） ──
        tabRow = new LinearLayout(c);
        tabRow.setOrientation(LinearLayout.HORIZONTAL);
        tabRow.setPadding(px(4), px(4), px(4), px(4));
        for (int i = 0; i < TABS.length; i++) {
            final int idx = i;
            TextView tvTab = tv(TABS[i], 13, HanDesignTokens.textSecondary(HanDesignTokens.isLight()), true);
            tvTab.setGravity(Gravity.CENTER);
            tvTab.setSingleLine(true);
            tvTab.setEllipsize(TextUtils.TruncateAt.END);
            tvTab.setPadding(px(8), px(10), px(8), px(10));
            tvTab.setOnClickListener(new OnClickListener() {
                public void onClick(View v) { selectTab(idx); }
            });
            HanMotion.attachPressFeedback(tvTab);
            tabViews[i] = tvTab;
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, -2, 1);
            if (i > 0) tlp.leftMargin = px(4);
            tabRow.addView(tvTab, tlp);
        }
        LinearLayout.LayoutParams tabLp = new LinearLayout.LayoutParams(-1, -2);
        tabLp.topMargin = px(12);
        sheet.addView(tabRow, tabLp);

        // Zero-reflow floating inline feedback pill anchored over bottom-center of sheet
        feedbackTv = tv("", 12.5f, HanDesignTokens.textPrimary(HanDesignTokens.isLight()), true);
        feedbackTv.setSingleLine(false);
        feedbackTv.setGravity(Gravity.CENTER);
        feedbackTv.setPadding(px(16), px(9), px(16), px(9));
        feedbackTv.setClickable(false);
        feedbackTv.setFocusable(false);
        feedbackTv.setVisibility(GONE);
        if (Build.VERSION.SDK_INT >= 21) feedbackTv.setElevation(px(8));

        // ── 可滚动内容区 ──
        FrameLayout bodyOverlay = new FrameLayout(c);
        scroll = new ScrollView(c);
        scroll.setVerticalScrollBarEnabled(false);
        content = new LinearLayout(c);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(0, px(12), 0, px(16));
        scroll.addView(content, new ViewGroup.LayoutParams(-1, -2));
        bodyOverlay.addView(scroll, new LayoutParams(-1, -1));
        LayoutParams fbLp = new LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        fbLp.leftMargin = px(18);
        fbLp.rightMargin = px(18);
        fbLp.bottomMargin = px(12);
        bodyOverlay.addView(feedbackTv, fbLp);
        LinearLayout.LayoutParams scLp = new LinearLayout.LayoutParams(-1, 0, 1);
        scLp.topMargin = px(4);
        sheet.addView(bodyOverlay, scLp);

        applyThemeColors();
        updateTabStyles();
    }

    private void applyThemeColors() {
        boolean light = HanDesignTokens.isLight();
        dim.setBackgroundColor(light ? 0x5AFFFFFF : 0x77000000);
        sheet.setBackground(HanDesignTokens.roundRectPx(
            HanDesignTokens.surfaceSheet(light), px(24),
            HanDesignTokens.hairlineStrong(light), Math.max(1, px(1))));
        titleTv.setTextColor(HanDesignTokens.textPrimary(light));
        statusTv.setTextColor(HanDesignTokens.textSecondary(light));
        closeBtn.setBackground(round(HanDesignTokens.surfaceControl(light), 22));
        closeIc.setColor(HanDesignTokens.textPrimary(light));
        tabRow.setBackground(HanDesignTokens.roundRectPx(
            HanDesignTokens.surfaceCard(light), px(14),
            HanDesignTokens.hairline(light), Math.max(1, px(1))));
        updateTabStyles();
    }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent ev) {
        if (open && dragHelper != null && dragHelper.onInterceptTouchEvent(ev)) {
            return true;
        }
        return super.onInterceptTouchEvent(ev);
    }

    @Override
    public boolean onTouchEvent(MotionEvent ev) {
        if (open && dragHelper != null && dragHelper.onTouchEvent(ev)) {
            return true;
        }
        return super.onTouchEvent(ev);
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
        if (index < 0 || index >= TABS.length || index == activeTab) return;
        activeTab = index;
        scrollRestoreGen++;
        updateTabStyles();
        renderContent();
        scroll.scrollTo(0, 0);
        HanMotion.animateContentSwitch(content);
    }

    public void refresh() {
        cur = BydHal.readSnapshot(getContext());
        renderHeader();
        if (!trackingSeek) {
            final int gen = ++scrollRestoreGen;
            final int tabAtRefresh = activeTab;
            final int savedY = scroll.getScrollY();
            renderContent();
            scroll.post(new Runnable() {
                public void run() {
                    if (open && gen == scrollRestoreGen && tabAtRefresh == activeTab) {
                        scroll.scrollTo(0, savedY);
                    }
                }
            });
        }
    }

    public void open() {
        if (open) return;
        open = true;
        applyThemeColors();
        final boolean deferred = slowShot();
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

        float travel = sheetW + px(30);
        HanMotion.animateDrawerEnter(sheet, dim, blur, left, travel, !deferred, null);
        if (deferred) {
            if (pendingBlurTask != null) removeCallbacks(pendingBlurTask);
            pendingBlurTask = new Runnable() {
                public void run() {
                    if (!open) return;
                    timedShot();
                    if (HanMotion.isSystemAnimationsDisabled(getContext())) {
                        blur.setAlpha(1f);
                    } else {
                        blur.animate().alpha(1f).setDuration(HanMotion.effectiveDuration(190L, HanMotion.isReducedMotion(getContext()))).start();
                    }
                }
            };
            postDelayed(pendingBlurTask, HanMotion.effectiveDuration(HanMotion.DUR_DRAWER_ENTER, HanMotion.isReducedMotion(getContext())));
        }
    }

    public void close() {
        if (!open) return;
        open = false;
        cleanupPendingTasks();
        BydHal.removeListener(this);
        float travel = sheetW + px(30);
        HanMotion.animateDrawerExit(sheet, dim, blur, left, travel, new Runnable() {
            public void run() { finishClose(); }
        });
    }

    public void closeNow() {
        if (!open) return;
        open = false;
        cleanupPendingTasks();
        BydHal.removeListener(this);
        finishClose();
    }

    private void cleanupPendingTasks() {
        scrollRestoreGen++;
        if (dragHelper != null) dragHelper.reset();
        if (pendingBlurTask != null) {
            removeCallbacks(pendingBlurTask);
            pendingBlurTask = null;
        }
        if (pendingFeedbackHide != null) {
            feedbackTv.removeCallbacks(pendingFeedbackHide);
            pendingFeedbackHide = null;
        }
        feedbackTv.animate().cancel();
        feedbackTv.setVisibility(GONE);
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
        cleanupPendingTasks();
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
            cv.drawColor(HanDesignTokens.bgCanvas(HanDesignTokens.isLight()));
            cv.scale(1f / f, 1f / f);
            int vis = getVisibility();
            if (b != this) setVisibility(INVISIBLE);
            try { b.draw(cv); } finally { setVisibility(vis); }
            Mirage.boxBlur(bm, 3, 3);
            if (shot != null) shot.recycle();
            shot = bm;
            blur.setImageBitmap(bm);
        } catch (Throwable t) {
            blur.setImageDrawable(null);
            blur.setBackgroundColor(HanDesignTokens.bgCanvas(HanDesignTokens.isLight()));
        }
    }

    // ───────────────────────── 头部与标签更新 ─────────────────────────

    private void renderHeader() {
        BydHal.Snapshot s = cur;
        if (s == null) return;
        BydHanDmiProfile.TrimSpec spec = BydHanDmiProfile.getSpec(s.trim);
        String sum = BydHal.formatSummary(s);
        if (sum != null) sum = sum.replace("⚡ ", "").replace("⚡", "").trim();
        String lunar = "";
        try { lunar = ChinaLunar.formatTodayBadge(); } catch (Throwable ignored) { }
        StringBuilder hdr = new StringBuilder(spec.displayName);
        if (lunar != null && lunar.length() > 0) hdr.append(" · ").append(lunar);
        hdr.append(sum.length() > 0 ? " · " + sum : " · 等待车机数据");
        statusTv.setText(hdr.toString());
        if (s.demoMode) {
            modeBadge.setText("演示沙盒");
            modeBadge.setBackground(round(HanDesignTokens.STATUS_WARN, 12));
            modeBadge.setTextColor(0xFF1A1400);
        } else if (s.shizukuAutoserviceActive) {
            modeBadge.setText("Shizuku 直连");
            modeBadge.setBackground(round(HanDesignTokens.STATUS_OK, 12));
            modeBadge.setTextColor(0xFFFFFFFF);
        } else if (s.hardwareDetected && s.deniedDeviceCount == 0) {
            modeBadge.setText("真机已连接");
            modeBadge.setBackground(round(HanDesignTokens.STATUS_OK, 12));
            modeBadge.setTextColor(0xFFFFFFFF);
        } else if (s.hardwareDetected) {
            modeBadge.setText("需授权(" + s.deniedDeviceCount + ")");
            modeBadge.setBackground(round(HanDesignTokens.STATUS_DANGER, 12));
            modeBadge.setTextColor(0xFFFFFFFF);
        } else {
            modeBadge.setText("未连接车辆");
            modeBadge.setBackground(round(HanDesignTokens.surfaceControl(HanDesignTokens.isLight()), 12));
            modeBadge.setTextColor(HanDesignTokens.textSecondary(HanDesignTokens.isLight()));
        }
    }

    private void updateTabStyles() {
        for (int i = 0; i < tabViews.length; i++) {
            boolean sel = i == activeTab;
            tabViews[i].setBackground(round(sel ? ACCENT : 0x00000000, 10));
            tabViews[i].setTextColor(sel ? 0xFFFFFFFF : HanDesignTokens.textSecondary(HanDesignTokens.isLight()));
        }
    }

    private void renderContent() {
        content.removeAllViews();
        if (cur == null) cur = BydHal.readSnapshot(getContext());
        if (activeTab == 0) buildPowertrainTab(cur);
        else if (activeTab == 1) buildClimateTab(cur);
        else if (activeTab == 2) buildBodyTab(cur);
        else if (activeTab == 3) buildSetupTab(cur);
        else buildTripSentryHubTab(cur);
    }

    // ───────────────────────── Tab 0: 三电与胎压 ─────────────────────────

    private void buildPowertrainTab(final BydHal.Snapshot s) {
        final BydHanDmiProfile.TrimSpec spec = BydHanDmiProfile.getSpec(s.trim);

        // 影棚级比亚迪汉 DM-i 交互车模（去除重复外标题，突出车模主体）
        LinearLayout modelCard = new LinearLayout(getContext());
        modelCard.setOrientation(LinearLayout.VERTICAL);
        modelCard.setPadding(px(8), px(8), px(8), px(6));
        modelCard.setBackground(HanDesignTokens.roundRectPx(
            HanDesignTokens.surfaceCard(HanDesignTokens.isLight()), px(18),
            HanDesignTokens.hairline(HanDesignTokens.isLight()), Math.max(1, px(1))));
        HanCarModelView cm = new HanCarModelView(getContext());
        cm.setCompactMode(true);
        cm.setLightMode(HanDesignTokens.isLight());
        cm.setSnapshot(s);
        cm.setHost(new HanCarModelView.Host() {
            public void onOpenCockpit() { }
            public void onActuation() { refresh(); }
        });
        modelCard.addView(cm, new LinearLayout.LayoutParams(-1, px(246)));
        content.addView(modelCard);

        // 核心三电数值卡
        LinearLayout topMetrics = new LinearLayout(getContext());
        topMetrics.setOrientation(narrow ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        LinearLayout row1 = metricRow(
            metricCard("SOC 电量", s.socPct != null ? s.socPct + "%" : "—",
                s.charging != null && s.charging.booleanValue() ? "充电中" : "SOH " + fmtInt(s.sohPct, "%"),
                s.socPct != null && s.socPct.intValue() <= 20 ? HanDesignTokens.STATUS_WARN : HanDesignTokens.STATUS_OK),
            metricCard("纯电续航", fmtInt(s.evRangeKm, " km"), "WLTC " + spec.wltcEvKm + " km", HanDesignTokens.textPrimary(HanDesignTokens.isLight()))
        );
        LinearLayout row2 = metricRow(
            metricCard("燃油续航", fmtInt(s.fuelRangeKm, " km"), spec.fuelTankL + "L 油箱", HanDesignTokens.textPrimary(HanDesignTokens.isLight())),
            metricCard("12V 小电瓶", s.voltage12V != null ? String.format(Locale.US, "%.1f V", s.voltage12V) : "—",
                s.batteryPowerKw != null ? String.format(Locale.US, "功率 %.1f kW", s.batteryPowerKw) : spec.ehsCode,
                s.voltage12V != null && s.voltage12V.floatValue() < 12.0f ? HanDesignTokens.STATUS_DANGER : HanDesignTokens.textPrimary(HanDesignTokens.isLight()))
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
        content.addView(topMetrics, topLp(10));

        // 行驶状态与双里程
        LinearLayout driveCard = card("行驶状态与 DM-i 双里程");
        LinearLayout dr = new LinearLayout(getContext());
        dr.addView(chipInfo("挡位", s.gear != null ? s.gear : "—", ACCENT), new LinearLayout.LayoutParams(0, -2, 1));
        dr.addView(chipInfo("车速", s.speedKmh != null ? String.format(Locale.US, "%.0f km/h", s.speedKmh) : "—", HanDesignTokens.textPrimary(HanDesignTokens.isLight())), weightLp(1, 8));
        dr.addView(chipInfo("总里程", fmtInt(s.totalOdoKm, " km"), HanDesignTokens.textPrimary(HanDesignTokens.isLight())), weightLp(1, 8));
        dr.addView(chipInfo("HEV/EV", (s.hevOdoKm != null ? s.hevOdoKm : "—") + "/" + (s.evOdoKm != null ? s.evOdoKm : "—"), HanDesignTokens.textSecondary(HanDesignTokens.isLight())), weightLp(1, 8));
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
        socRow.addView(tv("SOC 保电目标", 13, HanDesignTokens.textSecondary(HanDesignTokens.isLight()), true), new LinearLayout.LayoutParams(0, -2, 1));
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
        advHead.addView(tv("推荐 " + adv.recommendedMode + " · 保电 " + adv.recommendedSocTarget + "%", 14, HanDesignTokens.STATUS_OK, true),
            new LinearLayout.LayoutParams(0, -2, 1));
        advHead.addView(toggleBtn(adviceHighway ? "高速工况" : "市区工况", adviceHighway, new OnClickListener() {
            public void onClick(View v) {
                adviceHighway = !adviceHighway;
                renderContent();
            }
        }), lp(px(96), px(32), px(8), 0));
        advCard.addView(advHead, topLp(6));
        TextView advMsg = tv(adv.reason + "\n" + adv.chargingAdvice, 12, HanDesignTokens.textSecondary(HanDesignTokens.isLight()), false);
        advMsg.setSingleLine(false);
        advMsg.setLineSpacing(px(3), 1f);
        advCard.addView(advMsg, topLp(6));
        content.addView(advCard, topLp(10));

        // 刀片电池 BMS 与 DM-i 动力深度遥测
        LinearLayout bmsCard = card("刀片电池 BMS 与 DM-i 动力深度遥测");
        String cellStr = (s.cellMaxMv != null && s.cellMinMv != null)
            ? (s.cellMaxMv + "/" + s.cellMinMv + "mV (Δ" + (s.cellMaxMv.intValue() - s.cellMinMv.intValue()) + ")")
            : "—";
        String bTempStr = (s.batTempMaxC != null || s.batTempMinC != null)
            ? ((s.batTempMinC != null ? s.batTempMinC : "—") + "~" + (s.batTempMaxC != null ? s.batTempMaxC : "—") + "°C")
            : "—";
        String fuelStr = (s.fuelPct != null ? s.fuelPct + "%" : "—")
            + (s.fuelTotalL != null ? String.format(Locale.US, " / 累计 %.1fL", s.fuelTotalL.floatValue()) : "");
        String ambStr = (s.cabinTempC != null ? "内" + s.cabinTempC + "°" : "内—")
            + " / " + (s.outsideTempC != null ? "外" + s.outsideTempC + "°" : "外—");
        LinearLayout br1 = new LinearLayout(getContext());
        br1.addView(chipInfo("剩余电量", s.remainKwh != null ? String.format(Locale.US, "%.1f kWh", s.remainKwh.floatValue()) : "—", ACCENT), new LinearLayout.LayoutParams(0, -2, 1));
        br1.addView(chipInfo("SOH 估算", s.sohEstPct != null ? s.sohEstPct + "%" : "—", HanDesignTokens.STATUS_OK), weightLp(1, 8));
        br1.addView(chipInfo("电芯极值", cellStr, HanDesignTokens.textPrimary(HanDesignTokens.isLight())), weightLp(1, 8));
        LinearLayout br2 = new LinearLayout(getContext());
        br2.addView(chipInfo("电池温度", bTempStr, HanDesignTokens.textPrimary(HanDesignTokens.isLight())), new LinearLayout.LayoutParams(0, -2, 1));
        br2.addView(chipInfo("油量/累计", fuelStr, HanDesignTokens.textPrimary(HanDesignTokens.isLight())), weightLp(1, 8));
        br2.addView(chipInfo("发动机/温区", (s.engineRpm != null ? s.engineRpm + " rpm" : "0 rpm") + " · " + ambStr, HanDesignTokens.textSecondary(HanDesignTokens.isLight())), weightLp(1, 8));
        bmsCard.addView(br1, topLp(8));
        bmsCard.addView(br2, topLp(8));
        content.addView(bmsCard, topLp(10));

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

        // 仿真车速调试滑块（仅演示模式激活时展示，避免干扰实车驾驶界面）
        if (s.demoMode) {
            LinearLayout simCard = card("演示模式 · 模拟行车车速");
            int curSpd = s.speedKmh != null ? Math.round(s.speedKmh.floatValue()) : 0;
            final TextView spdLbl = tv("当前模拟车速：" + curSpd + " km/h · 挡位 " + (s.gear != null ? s.gear : "—"), 13, HanDesignTokens.textSecondary(HanDesignTokens.isLight()), false);
            simCard.addView(spdLbl, topLp(6));
            SeekBar sb = new SeekBar(getContext());
            sb.setMax(160);
            sb.setProgress(Math.max(0, Math.min(160, curSpd)));
            sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                    if (fromUser) {
                        spdLbl.setText("当前模拟车速：" + progress + " km/h · 挡位 " + (progress > 0 ? "D" : "P"));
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
        wRow.addView(tv("风量 " + wind + " 档", 13, HanDesignTokens.textSecondary(HanDesignTokens.isLight()), true), new LinearLayout.LayoutParams(px(74), -2));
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
            s.pm25In != null && s.pm25In.intValue() > 75 ? HanDesignTokens.STATUS_WARN : HanDesignTokens.STATUS_OK),
            new LinearLayout.LayoutParams(0, -2, 1));
        pmRow.addView(metricCard("车外 PM2.5", fmtInt(s.pm25Out, ""), pmQualityLabel(s.pm25Out), HanDesignTokens.textPrimary(HanDesignTokens.isLight())),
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
                openFlag != null && openFlag.booleanValue() ? HanDesignTokens.STATUS_WARN : HanDesignTokens.STATUS_OK);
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

        LinearLayout envCard = card("车辆连接与运行模式");
        envCard.addView(tv(BydHanDmiProfile.MODEL_NAME + "\n" + BydHanDmiProfile.PLATFORM_INFO
            + "\n" + BydHanDmiProfile.SCREEN_SPEC
            + "\n实车状态：" + (s.hardwareDetected ? "已识别比亚迪车机环境" : "当前未连接实车接口（可开启演示模式预览）")
            + (s.vin != null && s.vin.length() > 0 ? "\n车架号：" + s.vin : ""),
            12, HanDesignTokens.textSecondary(HanDesignTokens.isLight()), false), topLp(6));

        TextView demoBtn = toggleBtn(s.demoMode ? "演示模式已开启 · 返回实车模式" : "开启演示模式（无车预览）",
            s.demoMode, new OnClickListener() {
                public void onClick(View v) {
                    BydHal.setDemoMode(getContext(), !s.demoMode);
                    refresh();
                    toast(!s.demoMode ? "已开启演示模式" : "已返回实车连接模式");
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
        TextView specTv = tv(specLine, 12, HanDesignTokens.textSecondary(HanDesignTokens.isLight()), false);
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
        LinearLayout linkCard = card("车机权限与系统设置入口");
        LinearLayout lr1 = new LinearLayout(getContext());
        lr1.addView(actionBtn("车机调试开关", new OnClickListener() {
            public void onClick(View v) { BydCarActions.openAdbSettings(getContext()); }
        }), new LinearLayout.LayoutParams(0, px(42), 1));
        lr1.addView(actionBtn("自启动管理", new OnClickListener() {
            public void onClick(View v) { BydCarActions.openAutoStartSettings(getContext()); }
        }), weightLp(1, 8, px(42)));
        linkCard.addView(lr1, topLp(8));

        LinearLayout lr2 = new LinearLayout(getContext());
        lr2.addView(actionBtn("无障碍服务", new OnClickListener() {
            public void onClick(View v) { BydCarActions.openAccessibilitySettings(getContext()); }
        }), new LinearLayout.LayoutParams(0, px(42), 1));
        lr2.addView(actionBtn("车辆设置", new OnClickListener() {
            public void onClick(View v) { BydCarActions.openCarSettings(getContext()); }
        }), weightLp(1, 8, px(42)));
        linkCard.addView(lr2, topLp(8));

        LinearLayout lr3 = new LinearLayout(getContext());
        lr3.addView(actionBtn("悬浮窗权限", new OnClickListener() {
            public void onClick(View v) { BydCarActions.openOverlaySettings(getContext()); }
        }), new LinearLayout.LayoutParams(0, px(42), 1));
        lr3.addView(actionBtn("查看 / 复制授权命令", new OnClickListener() {
            public void onClick(View v) { showAdbCommandsDialog(); }
        }), weightLp(1, 8, px(42)));
        linkCard.addView(lr3, topLp(8));
        content.addView(linkCard, topLp(10));

        // 权限状态表
        LinearLayout permCard = card("系统权限体检");
        TextView permTv = tv(BydCarActions.checkPermissionStatus(getContext()), 12, HanDesignTokens.textSecondary(HanDesignTokens.isLight()), false);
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
        HanModalSheet.showConfirm(act, HanDesignTokens.isLight(), title, message, posLabel, "取消", onConfirm, null);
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
        HanModalSheet.showTextPreview(act, HanDesignTokens.isLight(),
            "ADB 合法授权命令", "需在电脑终端通过 ADB 执行",
            cmdText, "一键复制", new Runnable() {
                public void run() { copyToClipboard(cmdText); }
            });
    }

    // ───────────────────────── Tab 4: 行程哨兵与互联 ─────────────────────────

    private void buildTripSentryHubTab(final BydHal.Snapshot s) {
        final Context ctx = getContext();
        final SharedPreferences sp = ctx.getSharedPreferences(BydHanDmiProfile.PREF_FILE, Context.MODE_PRIVATE);
        final BydTripLedger ledger = BydTripLedger.getInstance(ctx);
        if (s.demoMode) {
            ledger.seedDemoHistoryIfEmpty(s.trim, s.timestampMs > 0 ? s.timestampMs : System.currentTimeMillis());
        }
        final JSONObject lJson = ledger.toSummaryJson(s);
        final BydSentryTelemetry sentry = BydSentryTelemetry.getInstance(ctx);
        final BydSentryTelemetry.BatteryHealth bh = BydSentryTelemetry.evaluate12VGuardian(s.voltage12V, s.socPct);

        // 1) 行程与实测续航账本
        LinearLayout tripCard = card("DM-i 行程账本与实测纯电续航");
        String bmsEv = lJson.has("bms_ev_range_km") ? lJson.optInt("bms_ev_range_km", 0) + " km" : "—";
        String projEv = lJson.has("projected_ev_range_km") ? lJson.optInt("projected_ev_range_km", 0) + " km" : "—";
        String rollKwh = String.format(Locale.US, "%.1f", lJson.optDouble("rolling_kwh_per_100km", 0.0));
        String r50Kwh = String.format(Locale.US, "%.1f", lJson.optDouble("recent_50km_kwh_per_100km", 0.0));
        LinearLayout tRow = new LinearLayout(ctx);
        tRow.addView(chipInfo("表显纯电", bmsEv, HanDesignTokens.textSecondary(HanDesignTokens.isLight())), new LinearLayout.LayoutParams(0, -2, 1));
        tRow.addView(chipInfo("实测预估", projEv, HanDesignTokens.STATUS_OK), weightLp(1, 6));
        tRow.addView(chipInfo("滚动能耗", rollKwh + " 度/百km", HanDesignTokens.textPrimary(HanDesignTokens.isLight())), weightLp(1, 6));
        tRow.addView(chipInfo("近50km", r50Kwh + " 度/百km", HanDesignTokens.textPrimary(HanDesignTokens.isLight())), weightLp(1, 6));
        tripCard.addView(tRow, topLp(8));

        JSONArray trips = lJson.optJSONArray("trips");
        JSONArray charges = lJson.optJSONArray("charges");
        JSONArray drains = lJson.optJSONArray("parked_drains");
        JSONArray daily = lJson.optJSONArray("daily_7d");
        boolean lfpDue = lJson.optBoolean("lfp_calibration_due", false);
        String summaryLine = String.format(Locale.US,
            "行程 %d 条 · 充电 %d 条 · 驻车掉电 %d 条 · 近 7 日趋势 %d 天%s",
            trips != null ? trips.length() : 0,
            charges != null ? charges.length() : 0,
            drains != null ? drains.length() : 0,
            daily != null ? daily.length() : 0,
            lfpDue ? " · 建议本月慢充至100%校准刀片电池" : "");
        TextView sumTv = tv(summaryLine, 12, lfpDue ? HanDesignTokens.STATUS_WARN : HanDesignTokens.textSecondary(HanDesignTokens.isLight()), false);
        sumTv.setSingleLine(false);
        tripCard.addView(sumTv, topLp(8));

        if (trips != null && trips.length() > 0) {
            int show = Math.min(3, trips.length());
            for (int i = 0; i < show; i++) {
                JSONObject tr = trips.optJSONObject(i);
                if (tr == null) continue;
                String line = String.format(Locale.US, "最近行程 #%d：%.1f km（EV %.1f / HEV %.1f km）· %.1f kWh/100km · SOC %d%%→%d%%",
                    i + 1,
                    tr.optDouble("distance_km", 0.0),
                    tr.optDouble("ev_km", 0.0),
                    tr.optDouble("hev_km", 0.0),
                    tr.optDouble("kwh_per_100km", 0.0),
                    tr.optInt("start_soc", 0),
                    tr.optInt("end_soc", 0));
                tripCard.addView(tv(line, 11, HanDesignTokens.textSecondary(HanDesignTokens.isLight()), false), topLp(4));
            }
        }
        if (drains != null && drains.length() > 0) {
            JSONObject dr = drains.optJSONObject(0);
            if (dr != null) {
                String dLine = String.format(Locale.US, "最新驻车掉电：停放 %.1f h，SOC %d%%→%d%%（约 %.2f%%/天）",
                    dr.optDouble("hours_parked", 0.0),
                    dr.optInt("start_soc", 0),
                    dr.optInt("end_soc", 0),
                    dr.optDouble("soc_drop_per_day", 0.0));
                tripCard.addView(tv(dLine, 11, HanDesignTokens.textSecondary(HanDesignTokens.isLight()), false), topLp(4));
            }
        }
        content.addView(tripCard);

        // 2) 12V 护电与本地驻车哨兵
        LinearLayout sentryCard = card("12V 双重护电与零流量本地哨兵");
        int bhColor = bh == BydSentryTelemetry.BatteryHealth.CRITICAL_CUTOFF ? HanDesignTokens.STATUS_DANGER
            : bh == BydSentryTelemetry.BatteryHealth.LOW_WARN ? HanDesignTokens.STATUS_WARN : HanDesignTokens.STATUS_OK;
        String bhLabel = bh == BydSentryTelemetry.BatteryHealth.CRITICAL_CUTOFF ? "临界断电保护"
            : bh == BydSentryTelemetry.BatteryHealth.LOW_WARN ? "偏低预警 (<12.2V)" : "健康";
        LinearLayout sRow = new LinearLayout(ctx);
        sRow.addView(statusChip("12V 护电", bhLabel, bhColor), new LinearLayout.LayoutParams(0, -2, 1));
        sRow.addView(statusChip("本地哨兵", sentry.isArmed() ? "已布防" : "未开启", sentry.isArmed() ? HanDesignTokens.STATUS_OK : HanDesignTokens.textSecondary(HanDesignTokens.isLight())), weightLp(1, 8));
        sRow.addView(statusChip("断电锁存", sentry.isAutoCutoffTriggered() ? "已触发" : "正常", sentry.isAutoCutoffTriggered() ? HanDesignTokens.STATUS_DANGER : HanDesignTokens.textSecondary(HanDesignTokens.isLight())), weightLp(1, 8));
        sentryCard.addView(sRow, topLp(8));

        TextView armBtn = toggleBtn(sentry.isArmed() ? "关闭本地驻车哨兵" : "开启本地驻车哨兵（<11.8V自动断电）", sentry.isArmed(), new OnClickListener() {
            public void onClick(View v) {
                if (!sentry.isArmed() && BydSentryTelemetry.evaluate12VGuardian(s.voltage12V, s.socPct) == BydSentryTelemetry.BatteryHealth.CRITICAL_CUTOFF) {
                    toast("12V 电压或 SOC 过低，已阻止开启哨兵保护电瓶");
                    return;
                }
                sentry.setArmed(ctx, !sentry.isArmed());
                refresh();
            }
        });
        sentryCard.addView(armBtn, topLp(8, px(38)));

        List<BydSentryTelemetry.GuardEvent> events = sentry.getEvents();
        if (events != null && !events.isEmpty()) {
            int max = Math.min(3, events.size());
            for (int i = 0; i < max; i++) {
                BydSentryTelemetry.GuardEvent ev = events.get(i);
                sentryCard.addView(tv("• [" + ev.severity + "] " + ev.type + "：" + ev.detail, 11, HanDesignTokens.textSecondary(HanDesignTokens.isLight()), false), topLp(4));
            }
        } else {
            sentryCard.addView(tv("暂无异常哨兵事件（停稳锁车且驻车开启后本地记录，零云端轮询）。", 11, HanDesignTokens.textSecondary(HanDesignTokens.isLight()), false), topLp(6));
        }
        content.addView(sentryCard, topLp(10));

        // 3) 座舱智能自动化
        LinearLayout autoCard = card("上电智能自动化与方向盘语音键");
        final boolean autoSeat = sp.getBoolean(BydCabinAutomation.PREF_AUTO_SEAT_THERMAL, false);
        final boolean autoPm = sp.getBoolean(BydCabinAutomation.PREF_AUTO_PURIFIER_PM25, false);
        String hw = sp.getString("hw", "generic");
        boolean swVoiceDefault = "byd".equals(hw)
                || ("auto".equals(hw) && BydHal.detect(ctx))
                || sp.getBoolean(BydHal.PREF_DEMO, false);
        final boolean swVoice = sp.getBoolean(BydCabinAutomation.PREF_SW_VOICE_ASSIST, swVoiceDefault);
        LinearLayout aRow = new LinearLayout(ctx);
        aRow.addView(toggleBtn("座椅温控", autoSeat, new OnClickListener() {
            public void onClick(View v) {
                sp.edit().putBoolean(BydCabinAutomation.PREF_AUTO_SEAT_THERMAL, !autoSeat).apply();
                refresh();
            }
        }), new LinearLayout.LayoutParams(0, px(38), 1));
        aRow.addView(toggleBtn("自动绿净", autoPm, new OnClickListener() {
            public void onClick(View v) {
                sp.edit().putBoolean(BydCabinAutomation.PREF_AUTO_PURIFIER_PM25, !autoPm).apply();
                refresh();
            }
        }), weightLp(1, 6, px(38)));
        aRow.addView(toggleBtn("语音键", swVoice, new OnClickListener() {
            public void onClick(View v) {
                sp.edit().putBoolean(BydCabinAutomation.PREF_SW_VOICE_ASSIST, !swVoice).apply();
                refresh();
            }
        }), weightLp(1, 6, px(38)));
        autoCard.addView(aRow, topLp(8));
        content.addView(autoCard, topLp(10));

        // 4) DiLink 分屏与手机互联接收端
        LinearLayout linkCard = card("DiLink 分屏与手机互联中心");
        TextView splitBtn = actionBtn("一键分屏：高德导航 + 音乐", new OnClickListener() {
            public void onClick(View v) {
                if (s.speedKmh != null && !Float.isNaN(s.speedKmh.floatValue()) && s.speedKmh.floatValue() > 30.0f) {
                    toast("车速超过 30 km/h 时禁止重新编排分屏应用");
                    return;
                }
                String navPkg = firstInstalledPkg(ctx, new String[]{"com.byd.automap", "com.autonavi.amapauto", "com.byd.launchermap", "com.baidu.naviauto"});
                String musPkg = firstInstalledPkg(ctx, new String[]{"com.luna.music.car", "com.tencent.qqmusiccar", "cn.kuwo.kwmusiccar", "com.netease.cloudmusic.iot"});
                boolean ok = BydCarActions.launchSplitScreenPair(ctx, navPkg, musPkg);
                toast(ok ? "已发起分屏启动：" + navPkg + " + " + musPkg : "当前设备不支持或未找到对应导航/音乐应用");
            }
        });
        linkCard.addView(splitBtn, topLp(8, px(38)));

        final List<String[]> found = BydCarActions.detectInstalledInterconnectApps(ctx);
        if (found.isEmpty()) {
            linkCard.addView(tv("未检测到 DiPlay / DiAuto / HiCar / CarLife / CarLink 接收端。", 11, HanDesignTokens.textSecondary(HanDesignTokens.isLight()), false), topLp(8));
        } else {
            LinearLayout icRow = new LinearLayout(ctx);
            icRow.setOrientation(LinearLayout.VERTICAL);
            int max = Math.min(4, found.size());
            for (int i = 0; i < max; i++) {
                final String[] item = found.get(i);
                TextView btn = actionBtn(item[1] + " (" + item[2] + ")", new OnClickListener() {
                    public void onClick(View v) {
                        boolean ok = BydCarActions.launchInterconnect(ctx, item[0]);
                        toast(ok ? "已启动 " + item[1] : "无法启动 " + item[1]);
                    }
                });
                icRow.addView(btn, topLp(6, px(36)));
            }
            linkCard.addView(icRow, topLp(4));
        }
        content.addView(linkCard, topLp(10));

        // 5) 遥测 Webhook 预览与测试推送
        LinearLayout whCard = card("遥测 Webhook（企微 / 钉钉 / 飞书 / HA / ABRP）");
        final String whType = sp.getString(BydSentryTelemetry.PREF_WEBHOOK_TYPE, "wecom");
        final boolean whSet = sp.getString(BydSentryTelemetry.PREF_WEBHOOK_URL, "").trim().length() > 0;
        whCard.addView(tv("当前渠道：" + whType + " · URL：" + (whSet ? "已安全配置（请在设置中修改）" : "未配置"), 12, HanDesignTokens.textSecondary(HanDesignTokens.isLight()), false), topLp(6));
        LinearLayout whBtns = new LinearLayout(ctx);
        whBtns.addView(actionBtn("预览报文 JSON", new OnClickListener() {
            public void onClick(View v) {
                JSONObject p;
                if ("dingtalk".equals(whType)) p = BydSentryTelemetry.buildDingTalkPayload(s, lJson, "座舱预览");
                else if ("feishu".equals(whType)) p = BydSentryTelemetry.buildFeishuPayload(s, lJson, "座舱预览");
                else if ("home_assistant".equals(whType)) p = BydSentryTelemetry.buildHomeAssistantPayload(s, lJson);
                else if ("abrp".equals(whType)) p = BydSentryTelemetry.buildAbrpPayload(s, lJson, Double.NaN, Double.NaN);
                else p = BydSentryTelemetry.buildWeComPayload(s, lJson, "座舱预览");
                final String txt = p != null ? p.toString() : "{}";
                try {
                    HanModalSheet previewSheet = HanModalSheet.showTextPreview(ctx, HanDesignTokens.isLight(),
                        "遥测报文预览 (" + whType + ")", "脱敏 JSON 负载",
                        txt, "复制", new Runnable() {
                            public void run() { copyToClipboard(txt); }
                        });
                    if (!previewSheet.isShowing()) {
                        toast(txt.length() > 80 ? txt.substring(0, 80) + "…" : txt);
                    }
                } catch (Throwable ignored) {
                    toast(txt.length() > 80 ? txt.substring(0, 80) + "…" : txt);
                }
            }
        }), new LinearLayout.LayoutParams(0, px(38), 1));
        whBtns.addView(actionBtn("发送测试推送", new OnClickListener() {
            public void onClick(View v) {
                if (!whSet) {
                    toast("请先在 设置 → 车辆 → DSHGO 中配置合法的 Webhook URL");
                    return;
                }
                new Thread(new Runnable() {
                    public void run() {
                        final BydHal.OpResult r = BydSentryTelemetry.pushToConfiguredWebhook(ctx, s, lJson, whType, "StradaOS 测试推送");
                        post(new Runnable() {
                            public void run() { toast(r != null ? r.message : "推送结束"); }
                        });
                    }
                }, "BydWebhookTest").start();
            }
        }), weightLp(1, 8, px(38)));
        whCard.addView(whBtns, topLp(8));
        content.addView(whCard, topLp(10));
    }

    private static String firstInstalledPkg(Context ctx, String[] pkgs) {
        if (ctx == null || pkgs == null || pkgs.length == 0) return "";
        try {
            android.content.pm.PackageManager pm = ctx.getPackageManager();
            for (int i = 0; i < pkgs.length; i++) {
                if (pm.getLaunchIntentForPackage(pkgs[i]) != null) return pkgs[i];
            }
        } catch (Throwable ignored) { }
        return pkgs[0];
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
        if (r != null && r.message.length() > 0) showInlineFeedback(r.message, r.ok);
        refresh();
    }

    private void showInlineFeedback(String msg, boolean ok) {
        if (msg == null || msg.trim().length() == 0 || !open) return;
        if (pendingFeedbackHide != null) {
            feedbackTv.removeCallbacks(pendingFeedbackHide);
            pendingFeedbackHide = null;
        }
        boolean light = HanDesignTokens.isLight();
        int bgCol = ok
            ? (light ? 0xF014532D : 0xF2123B2A)
            : (light ? 0xF078350F : 0xF24A2C0F);
        int fgCol = ok ? 0xFFECFDF5 : 0xFFFEF3C7;
        int stroke = ok ? HanDesignTokens.STATUS_OK : HanDesignTokens.STATUS_WARN;
        feedbackTv.setText(msg);
        feedbackTv.setTextColor(fgCol);
        feedbackTv.setBackground(HanDesignTokens.roundRectPx(bgCol, px(16), (stroke & 0x00FFFFFF) | 0x88000000, Math.max(1, px(1))));
        HanMotion.fadeSlideIn(feedbackTv, 8f);
        pendingFeedbackHide = new Runnable() {
            public void run() {
                HanMotion.fadeSlideOut(feedbackTv, 6f, null);
            }
        };
        feedbackTv.postDelayed(pendingFeedbackHide, 2600L);
    }

    private void toast(String msg) {
        showInlineFeedback(msg, true);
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
        box.setBackground(round(HanDesignTokens.surfaceControl(HanDesignTokens.isLight()), 14));
        box.addView(tv(label, 12, HanDesignTokens.textSecondary(HanDesignTokens.isLight()), false));
        LinearLayout row = new LinearLayout(getContext());
        row.setGravity(Gravity.CENTER_VERTICAL);
        TextView minus = pill("−", HanDesignTokens.surfaceControl(HanDesignTokens.isLight()), HanDesignTokens.textPrimary(HanDesignTokens.isLight()));
        minus.setOnClickListener(new OnClickListener() {
            public void onClick(View v) { apply(BydHal.setAcTemp(getContext(), zone, tempC - 1)); }
        });
        TextView val = tv(tempC + "°C", 22, HanDesignTokens.textPrimary(HanDesignTokens.isLight()), true);
        val.setGravity(Gravity.CENTER);
        TextView plus = pill("+", HanDesignTokens.surfaceControl(HanDesignTokens.isLight()), HanDesignTokens.textPrimary(HanDesignTokens.isLight()));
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
        int bg = level == 0 ? HanDesignTokens.surfaceControl(HanDesignTokens.isLight()) : (heating ? 0xFFE06C3A : ACCENT);
        int fg = level == 0 ? HanDesignTokens.textPrimary(HanDesignTokens.isLight()) : 0xFFFFFFFF;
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
        final TextView titleTv = tv(label + "：" + pct + "%", 13, HanDesignTokens.textSecondary(HanDesignTokens.isLight()), true);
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
        int accent = lv == 2 ? HanDesignTokens.STATUS_DANGER : lv == 1 ? HanDesignTokens.STATUS_WARN : lv == 0 ? HanDesignTokens.STATUS_OK : HanDesignTokens.textMuted(HanDesignTokens.isLight());
        GradientDrawable g = new GradientDrawable();
        g.setColor(HanDesignTokens.surfaceControl(HanDesignTokens.isLight()));
        g.setCornerRadius(px(14));
        g.setStroke(Math.max(1, px(1)), (accent & 0x00FFFFFF) | 0x55000000);
        cell.setBackground(g);
        cell.addView(tv(pos, 12, HanDesignTokens.textSecondary(HanDesignTokens.isLight()), false));
        cell.addView(tv(kpa != null ? BydHanDmiProfile.formatBar(kpa.intValue()) + " bar" : "—", 20, HanDesignTokens.textPrimary(HanDesignTokens.isLight()), true), topLp(2));
        cell.addView(tv(kpa != null ? kpa + " kPa · " + BydHanDmiProfile.tyreAlertLabel(kpa.intValue()) : "暂无数据", 11, accent, true), topLp(2));
        return cell;
    }

    private LinearLayout card(String title) {
        LinearLayout c = new LinearLayout(getContext());
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(px(16), px(14), px(16), px(14));
        c.setBackground(HanDesignTokens.roundRectPx(
            HanDesignTokens.surfaceCard(HanDesignTokens.isLight()), px(18),
            HanDesignTokens.hairline(HanDesignTokens.isLight()), Math.max(1, px(1))));
        TextView t = tv(title, 12.5f, HanDesignTokens.textSecondary(HanDesignTokens.isLight()), true);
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
        c.setBackground(HanDesignTokens.roundRectPx(
            HanDesignTokens.surfaceCard(HanDesignTokens.isLight()), px(16),
            HanDesignTokens.hairline(HanDesignTokens.isLight()), Math.max(1, px(1))));
        c.addView(tv(label, 12, HanDesignTokens.textSecondary(HanDesignTokens.isLight()), false));
        TextView v = tv(value, 20.5f, valColor, true);
        v.setSingleLine(true);
        v.setEllipsize(TextUtils.TruncateAt.END);
        c.addView(v, topLp(4));
        TextView s = tv(sub, 11, HanDesignTokens.textMuted(HanDesignTokens.isLight()), false);
        s.setSingleLine(true);
        s.setEllipsize(TextUtils.TruncateAt.END);
        c.addView(s, topLp(2));
        return c;
    }

    private View chipInfo(String label, String value, int color) {
        LinearLayout c = new LinearLayout(getContext());
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(px(10), px(8), px(10), px(8));
        c.setBackground(HanDesignTokens.roundRectPx(
            HanDesignTokens.surfaceControl(HanDesignTokens.isLight()), px(12),
            HanDesignTokens.hairline(HanDesignTokens.isLight()), Math.max(1, px(1))));
        c.addView(tv(label, 11, HanDesignTokens.textSecondary(HanDesignTokens.isLight()), false));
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
        g.setColor(HanDesignTokens.surfaceControl(HanDesignTokens.isLight()));
        g.setCornerRadius(px(12));
        g.setStroke(Math.max(1, px(1)), (color & 0x00FFFFFF) | 0x55000000);
        c.setBackground(g);
        c.addView(tv(label, 12, HanDesignTokens.textSecondary(HanDesignTokens.isLight()), false));
        c.addView(tv(state, 14, color, true), topLp(2));
        return c;
    }

    private TextView toggleBtn(String text, boolean active, OnClickListener listener) {
        TextView b = pill(text, active ? ACCENT : HanDesignTokens.surfaceControl(HanDesignTokens.isLight()),
            active ? 0xFFFFFFFF : HanDesignTokens.textPrimary(HanDesignTokens.isLight()));
        b.setOnClickListener(listener);
        return b;
    }

    private TextView actionBtn(String text, OnClickListener listener) {
        TextView b = pill(text, HanDesignTokens.surfaceControl(HanDesignTokens.isLight()), HanDesignTokens.textPrimary(HanDesignTokens.isLight()));
        b.setOnClickListener(listener);
        return b;
    }

    private TextView tv(String s, float size, int color, boolean bold) {
        TextView t = new TextView(getContext());
        t.setText(s != null ? s : "");
        t.setTextSize(TypedValue.COMPLEX_UNIT_PX, size * k * HanDesignTokens.fontScale());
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
        HanMotion.attachPressFeedback(t);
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
