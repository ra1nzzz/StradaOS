package com.stradaos.launcher;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

/**
 * HanSpace 2.0 center-column navigation card wrapping StradaOS's real LiveMapView
 * with rounded minSdk-16-safe clipping, floating HUD/search header, quick BYD/AutoNavi
 * destination pills, and compact map zoom/center controls.
 */
public class HanMapCard extends FrameLayout {

    public interface Host {
        void onOpenNavSearch();
        void onOpenAmapApp();
        void onShowMapDiag();
    }

    private final float k;
    private boolean light = false;
    private int accent = HanSpace.CYAN;
    private Host host;

    private final FrameLayout mapHost;
    private final LinearLayout placeholder;
    private View mapView;

    private final LinearLayout topBar;
    private final TextView hudArrowTv;
    private final TextView hudMainTv;
    private final TextView hudSubTv;
    private final TextView speedLimitTv;

    private final LinearLayout zoomCol;
    private final LinearLayout bottomBar;
    private final TextView[] bottomPills = new TextView[4];
    private final TextView[] zoomBtns = new TextView[3];

    private final Path clipPath = new Path();
    private final RectF clipRect = new RectF();
    private boolean hasHud = false;

    public HanMapCard(Context c, float scale) {
        super(c);
        this.k = scale > 0f ? scale : 1f;
        setWillNotDraw(false);
        if (Build.VERSION.SDK_INT < 18) {
            setLayerType(LAYER_TYPE_SOFTWARE, null);
        }

        mapHost = new FrameLayout(c);
        addView(mapHost, new LayoutParams(-1, -1));

        // Clean fallback placeholder when LiveMapView is disabled
        placeholder = new LinearLayout(c);
        placeholder.setOrientation(LinearLayout.VERTICAL);
        placeholder.setGravity(Gravity.CENTER);
        placeholder.setPadding(px(20), px(20), px(20), px(20));
        TextView phTitle = tv("高德中国道路图 · 导航舞台", 18, HanSpace.textPrimary(light), true);
        phTitle.setGravity(Gravity.CENTER);
        TextView phSub = tv("开启「实时地图」或点击下方快捷按钮拉起高德/比亚迪导航", 12, HanSpace.textSecondary(light), false);
        phSub.setGravity(Gravity.CENTER);
        placeholder.addView(phTitle);
        placeholder.addView(phSub, topMargin(8));
        mapHost.addView(placeholder, new LayoutParams(-1, -1));

        // Top floating search / live HUD bar
        topBar = new LinearLayout(c);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setPadding(px(12), px(8), px(12), px(8));
        topBar.setOnClickListener(new OnClickListener() {
            public void onClick(View v) {
                if (host != null) host.onOpenNavSearch();
            }
        });
        hudArrowTv = tv("⌖", 20, HanSpace.CYAN, true);
        hudArrowTv.setGravity(Gravity.CENTER);
        topBar.addView(hudArrowTv, new LinearLayout.LayoutParams(px(34), px(34)));

        LinearLayout textCol = new LinearLayout(c);
        textCol.setOrientation(LinearLayout.VERTICAL);
        hudMainTv = tv("搜索目的地 / 高德导航", 14, HanSpace.textPrimary(light), true);
        hudMainTv.setSingleLine(true);
        hudMainTv.setEllipsize(TextUtils.TruncateAt.END);
        hudSubTv = tv("GCJ-02 实时路网 · 点击搜索或长按地图选点", 11, HanSpace.textSecondary(light), false);
        hudSubTv.setSingleLine(true);
        hudSubTv.setEllipsize(TextUtils.TruncateAt.END);
        textCol.addView(hudMainTv);
        textCol.addView(hudSubTv, topMargin(2));
        LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(0, -2, 1f);
        tLp.leftMargin = px(8);
        topBar.addView(textCol, tLp);

        speedLimitTv = tv("", 13, 0xFF1A1A1A, true);
        speedLimitTv.setGravity(Gravity.CENTER);
        speedLimitTv.setVisibility(GONE);
        GradientDrawable limBg = new GradientDrawable();
        limBg.setShape(GradientDrawable.OVAL);
        limBg.setColor(0xFFFFFFFF);
        limBg.setStroke(Math.max(2, px(2.5f)), 0xFFE53935);
        speedLimitTv.setBackground(limBg);
        LinearLayout.LayoutParams limLp = new LinearLayout.LayoutParams(px(34), px(34));
        limLp.leftMargin = px(8);
        topBar.addView(speedLimitTv, limLp);

        LayoutParams topLp = new LayoutParams(-1, -2, Gravity.TOP);
        topLp.setMargins(px(10), px(10), px(10), 0);
        addView(topBar, topLp);

        // Right-side compact map zoom/center controls
        zoomCol = new LinearLayout(c);
        zoomCol.setOrientation(LinearLayout.VERTICAL);
        String[] zLabels = {"+", "−", "⌖"};
        for (int i = 0; i < zLabels.length; i++) {
            final int idx = i;
            TextView zb = tv(zLabels[i], i == 1 ? 18 : 16, HanSpace.textPrimary(light), true);
            zb.setGravity(Gravity.CENTER);
            zb.setOnClickListener(new OnClickListener() {
                public void onClick(View v) { handleZoomAction(idx); }
            });
            zoomBtns[i] = zb;
            LinearLayout.LayoutParams zLp = new LinearLayout.LayoutParams(px(36), px(36));
            if (i > 0) zLp.topMargin = px(6);
            zoomCol.addView(zb, zLp);
        }
        LayoutParams zColLp = new LayoutParams(-2, -2, Gravity.END | Gravity.CENTER_VERTICAL);
        zColLp.rightMargin = px(10);
        addView(zoomCol, zColLp);

        // Bottom floating quick nav pills
        bottomBar = new LinearLayout(c);
        bottomBar.setOrientation(LinearLayout.HORIZONTAL);
        bottomBar.setGravity(Gravity.CENTER_VERTICAL);
        String[] labels = {"回家", "去公司", "充电站", "高德车机"};
        for (int i = 0; i < labels.length; i++) {
            final int idx = i;
            TextView bp = tv(labels[i], 12, HanSpace.textPrimary(light), true);
            bp.setSingleLine(true);
            bp.setEllipsize(TextUtils.TruncateAt.END);
            bp.setGravity(Gravity.CENTER);
            bp.setPadding(px(8), px(8), px(8), px(8));
            bp.setOnClickListener(new OnClickListener() {
                public void onClick(View v) { handleQuickNav(idx); }
            });
            bottomPills[i] = bp;
            LinearLayout.LayoutParams bpLp = new LinearLayout.LayoutParams(0, px(36), 1f);
            if (i > 0) bpLp.leftMargin = px(6);
            bottomBar.addView(bp, bpLp);
        }
        LayoutParams botLp = new LayoutParams(-1, -2, Gravity.BOTTOM);
        botLp.setMargins(px(10), 0, px(10), px(10));
        addView(bottomBar, botLp);

        applyPalette();
    }

    public void setHost(Host host) {
        this.host = host;
    }

    public void attachMapView(View view) {
        if (mapView == view) return;
        if (mapView != null) {
            mapHost.removeView(mapView);
            mapView = null;
        }
        if (view != null) {
            ViewGroup parent = view.getParent() instanceof ViewGroup ? (ViewGroup) view.getParent() : null;
            if (parent != null) parent.removeView(view);
            mapView = view;
            mapHost.addView(view, 0, new LayoutParams(-1, -1));
            placeholder.setVisibility(GONE);
        } else {
            placeholder.setVisibility(VISIBLE);
        }
        zoomCol.setVisibility(view != null ? VISIBLE : GONE);
    }

    public void updateHud(String arrow, String dist, String street, String eta, int speedLimit) {
        boolean active = (street != null && street.trim().length() > 0)
            || (dist != null && dist.trim().length() > 0)
            || (eta != null && eta.trim().length() > 0);
        hasHud = active;
        if (active) {
            hudArrowTv.setText(arrow != null && arrow.length() > 0 ? arrow : "↑");
            String main = (dist != null && dist.length() > 0 ? dist + "  " : "")
                + (street != null && street.length() > 0 ? street : "正在导航");
            hudMainTv.setText(main.trim());
            hudSubTv.setText(eta != null && eta.length() > 0 ? eta : "点击切换目的地");
        } else {
            hudArrowTv.setText("⌖");
            hudMainTv.setText("搜索目的地 / 高德导航");
            hudSubTv.setText("GCJ-02 实时路网 · 点击搜索或长按地图选点");
        }
        if (speedLimit > 0 && speedLimit <= 200) {
            speedLimitTv.setText(String.valueOf(speedLimit));
            speedLimitTv.setVisibility(VISIBLE);
        } else {
            speedLimitTv.setVisibility(GONE);
        }
        applyTopBarStyle();
    }

    public void setLightMode(boolean light) {
        if (this.light == light) return;
        this.light = light;
        applyPalette();
    }

    public void setAccentColor(int accent) {
        this.accent = accent | 0xFF000000;
        applyPalette();
    }

    private void handleZoomAction(int idx) {
        if (!(mapView instanceof LiveMapView)) return;
        LiveMapView lm = (LiveMapView) mapView;
        if (idx == 0) lm.zoomBy(1);
        else if (idx == 1) lm.zoomBy(-1);
        else lm.follow();
    }

    private void handleQuickNav(int idx) {
        Context c = getContext();
        boolean ok = false;
        if (idx == 0) ok = ChinaCarNav.navigateHome(c);
        else if (idx == 1) ok = ChinaCarNav.navigateCompany(c);
        else if (idx == 2) ok = ChinaCarNav.navigateChargingStation(c);
        else {
            if (host != null) { host.onOpenAmapApp(); return; }
            ok = false;
        }
        if (!ok) {
            if (idx == 2 && host != null) host.onOpenNavSearch();
            else Toast.makeText(c, "未找到可用的高德或比亚迪导航应用", Toast.LENGTH_SHORT).show();
        }
    }

    private void applyPalette() {
        GradientDrawable cardBg = new GradientDrawable();
        cardBg.setColor(HanSpace.glass(light));
        cardBg.setCornerRadius(px(22));
        cardBg.setStroke(Math.max(1, px(1)), HanSpace.glassEdge(light));
        setBackground(cardBg);

        placeholder.setBackgroundColor(light ? 0xFFE3EDF9 : 0xFF0A1428);
        applyTopBarStyle();
        for (int i = 0; i < zoomBtns.length; i++) {
            zoomBtns[i].setBackground(round(HanSpace.pill(light), 18, HanSpace.pillEdge(light)));
            zoomBtns[i].setTextColor(HanSpace.textPrimary(light));
        }
        for (int i = 0; i < bottomPills.length; i++) {
            boolean charge = i == 2;
            bottomPills[i].setBackground(round(
                charge ? HanSpace.blendAlpha(accent, light ? 0.18f : 0.28f) : HanSpace.pill(light),
                14,
                charge ? HanSpace.blendAlpha(accent, 0.72f) : HanSpace.pillEdge(light)));
            bottomPills[i].setTextColor(HanSpace.textPrimary(light));
        }
        invalidate();
    }

    private void applyTopBarStyle() {
        topBar.setBackground(round(
            hasHud ? (light ? 0xEC0D6E52 : 0xE60B4F3E) : HanSpace.pill(light),
            16,
            hasHud ? 0x8860F2C2 : HanSpace.pillEdge(light)));
        hudArrowTv.setTextColor(hasHud ? 0xFFFFFFFF : accent);
        hudMainTv.setTextColor(hasHud ? 0xFFFFFFFF : HanSpace.textPrimary(light));
        hudSubTv.setTextColor(hasHud ? 0xDDF0FFF9 : HanSpace.textSecondary(light));
    }

    @Override
    protected void dispatchDraw(Canvas canvas) {
        int w = getWidth(), h = getHeight();
        if (w > 0 && h > 0) {
            float r = px(22);
            clipPath.reset();
            clipRect.set(0, 0, w, h);
            clipPath.addRoundRect(clipRect, r, r, Path.Direction.CW);
            int save = canvas.save();
            try {
                canvas.clipPath(clipPath);
                super.dispatchDraw(canvas);
            } finally {
                canvas.restoreToCount(save);
            }
            return;
        }
        super.dispatchDraw(canvas);
    }

    private TextView tv(String text, float sp, int color, boolean bold) {
        TextView t = new TextView(getContext());
        t.setText(text);
        t.setTextSize(TypedValue.COMPLEX_UNIT_PX, sp * k * Main.FONT);
        t.setTextColor(color);
        t.setIncludeFontPadding(false);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    private GradientDrawable round(int bg, float radDp, int stroke) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(bg);
        d.setCornerRadius(px(radDp));
        d.setStroke(Math.max(1, px(1)), stroke);
        return d;
    }

    private LinearLayout.LayoutParams topMargin(float dp) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-2, -2);
        p.topMargin = px(dp);
        return p;
    }

    private int px(float dp) { return Math.round(dp * k); }
}
