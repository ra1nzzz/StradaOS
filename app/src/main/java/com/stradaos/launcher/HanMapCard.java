package com.stradaos.launcher;

import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

/**
 * HanSpace 3.0 (Concept A · Fluid Glass) transparent center map overlay.
 *
 * The outer FrameLayout is completely transparent and non-clickable so all drags,
 * pinches, and taps pass straight through to the full-bleed LiveMapView beneath.
 * - Top-center: floating Cristal.Glass turn-by-turn HUD card (or slim search pill when idle)
 * - Bottom-center (shown only when side cards are retracted during map exploration):
 *   compact floating quick-nav, zoom, recenter, and "展开卡片" capsule bar.
 */
public class HanMapCard extends FrameLayout {

    public interface Host {
        void onOpenNavSearch();
        void onOpenAmapApp();
        void onShowMapDiag();
        void onRequestRetractToggle(boolean retract);
        void onRecenterMap();
        void onZoomMap(int delta);
    }

    private final float k;
    private boolean light = false;
    private int accent = HanSpace.SAPPHIRE;
    private Host host;
    private Cristal.Stage glassStage;

    private FrameLayout hudCardWrap;
    private LinearLayout hudRow;
    private HanDockIcons.IconView hudArrowIc;
    private LinearLayout hudTextCol;
    private TextView hudDistTv;
    private TextView hudStreetTv;
    private TextView hudEtaTv;
    private TextView speedLimitTv;

    private LinearLayout idleSearchPill;
    private HanDockIcons.IconView searchIc;
    private TextView searchTv;

    private FrameLayout retractedWrap;
    private LinearLayout retractedBar;
    private TextView[] retractedBtns;

    private boolean hasHud = false;
    private boolean retractedMode = false;

    public HanMapCard(Context c, float scale) {
        super(c);
        this.k = scale > 0f ? scale : 1f;
        setBackgroundColor(0x00000000);
        setClickable(false);
        setFocusable(false);
        setClipChildren(false);
        buildOverlays(null);
    }

    public void setGlassStage(Cristal.Stage stage) {
        if (this.glassStage == stage) return;
        this.glassStage = stage;
        removeAllViews();
        buildOverlays(stage);
        setRetractedControlsVisible(retractedMode, false);
        applyPalette();
    }

    private void buildOverlays(Cristal.Stage stage) {
        Context c = getContext();

        // ── Top-Center Floating Turn HUD / Search Card ──
        hudCardWrap = stage != null
            ? new Cristal.Glass(c, k, 24f, light, HanSpace.glassVeil(light), stage)
            : new FrameLayout(c);
        hudCardWrap.setClickable(true);
        hudCardWrap.setOnClickListener(new OnClickListener() {
            public void onClick(View v) {
                if (host != null) host.onOpenNavSearch();
            }
        });

        hudRow = new LinearLayout(c);
        hudRow.setOrientation(LinearLayout.HORIZONTAL);
        hudRow.setGravity(Gravity.CENTER_VERTICAL);
        hudRow.setPadding(px(16), px(12), px(16), px(12));

        hudArrowIc = new HanDockIcons.IconView(c, HanDockIcons.IconKind.ARROW_STRAIGHT, 0xFFFFFFFF);
        hudArrowIc.setStrokeDp(2.4f);
        hudRow.addView(hudArrowIc, new LinearLayout.LayoutParams(px(34), px(34)));

        hudTextCol = new LinearLayout(c);
        hudTextCol.setOrientation(LinearLayout.VERTICAL);
        hudDistTv = tv("", 24, 0xFFFFFFFF, true);
        hudDistTv.setSingleLine(true);
        hudStreetTv = tv("", 13, 0xEEFFFFFF, true);
        hudStreetTv.setSingleLine(true);
        hudStreetTv.setEllipsize(TextUtils.TruncateAt.END);
        hudEtaTv = tv("", 11, 0xCCBFD4F2, false);
        hudEtaTv.setSingleLine(true);
        hudEtaTv.setEllipsize(TextUtils.TruncateAt.END);
        hudTextCol.addView(hudDistTv);
        hudTextCol.addView(hudStreetTv, topMargin(2));
        hudTextCol.addView(hudEtaTv, topMargin(2));
        LinearLayout.LayoutParams txLp = new LinearLayout.LayoutParams(0, -2, 1f);
        txLp.leftMargin = px(12);
        hudRow.addView(hudTextCol, txLp);

        speedLimitTv = tv("", 13, 0xFF1A1A1A, true);
        speedLimitTv.setGravity(Gravity.CENTER);
        speedLimitTv.setVisibility(GONE);
        GradientDrawable limBg = new GradientDrawable();
        limBg.setShape(GradientDrawable.OVAL);
        limBg.setColor(0xFFFFFFFF);
        limBg.setStroke(Math.max(2, px(2.5f)), 0xFFE53935);
        speedLimitTv.setBackground(limBg);
        LinearLayout.LayoutParams limLp = new LinearLayout.LayoutParams(px(36), px(36));
        limLp.leftMargin = px(10);
        hudRow.addView(speedLimitTv, limLp);
        hudRow.setVisibility(GONE);
        hudCardWrap.addView(hudRow, new LayoutParams(-1, -2));

        idleSearchPill = new LinearLayout(c);
        idleSearchPill.setOrientation(LinearLayout.HORIZONTAL);
        idleSearchPill.setGravity(Gravity.CENTER);
        idleSearchPill.setPadding(px(18), px(10), px(18), px(10));
        searchIc = new HanDockIcons.IconView(c, HanDockIcons.IconKind.SEARCH, HanSpace.textPrimary(light));
        searchIc.setStrokeDp(1.8f);
        idleSearchPill.addView(searchIc, new LinearLayout.LayoutParams(px(17), px(17)));
        searchTv = tv("搜索目的地 · 高德导航", 13, HanSpace.textPrimary(light), true);
        searchTv.setSingleLine(true);
        searchTv.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(-2, -2);
        sLp.leftMargin = px(8);
        idleSearchPill.addView(searchTv, sLp);
        hudCardWrap.addView(idleSearchPill, new LayoutParams(-2, -2, Gravity.CENTER));

        LayoutParams topLp = new LayoutParams(-2, -2, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        topLp.topMargin = px(8);
        addView(hudCardWrap, topLp);

        // ── Retracted-Mode Floating Controls Capsule (hidden until side cards retract) ──
        retractedWrap = stage != null
            ? new Cristal.Glass(c, k, 22f, light, HanSpace.glassVeil(light), stage)
            : new FrameLayout(c);
        retractedWrap.setClickable(true);
        retractedWrap.setVisibility(GONE);
        retractedWrap.setAlpha(0f);

        retractedBar = new LinearLayout(c);
        retractedBar.setOrientation(LinearLayout.HORIZONTAL);
        retractedBar.setGravity(Gravity.CENTER_VERTICAL);
        retractedBar.setPadding(px(10), px(6), px(10), px(6));

        String[] labels = {"回家", "去公司", "充电站", "搜索", "高德", "+", "−", "⌖", "展开卡片"};
        retractedBtns = new TextView[labels.length];
        for (int i = 0; i < labels.length; i++) {
            final int idx = i;
            TextView b = tv(labels[i], i == 8 ? 11 : 11.5f, i == 8 ? 0xFFFFFFFF : HanSpace.textPrimary(light), true);
            b.setGravity(Gravity.CENTER);
            b.setSingleLine(true);
            int padH = (i >= 5 && i <= 7) ? px(9) : px(10);
            b.setPadding(padH, px(7), padH, px(7));
            b.setOnClickListener(new OnClickListener() {
                public void onClick(View v) { handleRetractedAction(idx); }
            });
            retractedBtns[i] = b;
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(-2, px(32));
            if (i > 0) blp.leftMargin = px(5);
            retractedBar.addView(b, blp);
        }
        retractedWrap.addView(retractedBar, new LayoutParams(-2, -2));

        LayoutParams botLp = new LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        botLp.bottomMargin = px(12);
        addView(retractedWrap, botLp);

        applyPalette();
    }

    public void setHost(Host host) {
        this.host = host;
    }

    /** Kept for compatibility; Concept A mounts LiveMapView full-bleed on HanSpaceView's Cristal.Stage. */
    public void attachMapView(View view) { }

    public void setRetractedControlsVisible(final boolean visible, boolean animate) {
        this.retractedMode = visible;
        if (retractedWrap == null) return;
        retractedWrap.animate().cancel();
        if (!animate) {
            retractedWrap.setAlpha(visible ? 1f : 0f);
            retractedWrap.setVisibility(visible ? VISIBLE : GONE);
            return;
        }
        if (visible) {
            retractedWrap.setVisibility(VISIBLE);
            retractedWrap.setTranslationY(px(14));
            retractedWrap.animate().alpha(1f).translationY(0f).setDuration(260L)
                .setInterpolator(new Cristal.Spring()).start();
        } else {
            retractedWrap.animate().alpha(0f).translationY(px(14)).setDuration(200L)
                .withEndAction(new Runnable() {
                    public void run() {
                        if (!retractedMode && retractedWrap != null) retractedWrap.setVisibility(GONE);
                    }
                }).start();
        }
    }

    public void updateHud(String arrow, String dist, String street, String eta, int speedLimit) {
        boolean active = (street != null && street.trim().length() > 0)
            || (dist != null && dist.trim().length() > 0)
            || (eta != null && eta.trim().length() > 0);
        hasHud = active;
        if (active) {
            hudArrowIc.setIcon(mapArrowKind(arrow));
            hudDistTv.setText(dist != null ? dist : "");
            hudStreetTv.setText(street != null && street.length() > 0 ? street : "正在导航");
            hudEtaTv.setText(eta != null ? eta : "");
            hudRow.setVisibility(VISIBLE);
            idleSearchPill.setVisibility(GONE);
            LayoutParams lp = (LayoutParams) hudCardWrap.getLayoutParams();
            lp.width = Math.min(px(330), Math.max(px(230), getWidth() > 0 ? getWidth() - px(24) : px(280)));
            hudCardWrap.setLayoutParams(lp);
        } else {
            hudRow.setVisibility(GONE);
            idleSearchPill.setVisibility(VISIBLE);
            LayoutParams lp = (LayoutParams) hudCardWrap.getLayoutParams();
            lp.width = -2;
            hudCardWrap.setLayoutParams(lp);
        }
        if (speedLimit > 0 && speedLimit <= 200) {
            speedLimitTv.setText(String.valueOf(speedLimit));
            speedLimitTv.setVisibility(VISIBLE);
        } else {
            speedLimitTv.setVisibility(GONE);
        }
        applyTopStyle();
    }

    public void setLightMode(boolean light) {
        if (this.light == light) return;
        this.light = light;
        if (hudCardWrap instanceof Cristal.Glass) {
            ((Cristal.Glass) hudCardWrap).setVeil(HanSpace.glassVeil(light));
        }
        if (retractedWrap instanceof Cristal.Glass) {
            ((Cristal.Glass) retractedWrap).setVeil(HanSpace.glassVeil(light));
        }
        applyPalette();
    }

    public void setAccentColor(int accent) {
        this.accent = accent | 0xFF000000;
        applyPalette();
    }

    private void handleRetractedAction(int idx) {
        Context c = getContext();
        if (idx == 0) {
            if (!ChinaCarNav.navigateHome(c) && host != null) host.onOpenNavSearch();
        } else if (idx == 1) {
            if (!ChinaCarNav.navigateCompany(c) && host != null) host.onOpenNavSearch();
        } else if (idx == 2) {
            if (!ChinaCarNav.navigateChargingStation(c) && host != null) host.onOpenNavSearch();
        } else if (idx == 3) {
            if (host != null) host.onOpenNavSearch();
        } else if (idx == 4) {
            if (host != null) host.onOpenAmapApp();
        } else if (idx == 5) {
            if (host != null) host.onZoomMap(1);
        } else if (idx == 6) {
            if (host != null) host.onZoomMap(-1);
        } else if (idx == 7) {
            if (host != null) host.onRecenterMap();
        } else if (idx == 8) {
            if (host != null) host.onRequestRetractToggle(false);
        }
    }

    private void applyPalette() {
        applyTopStyle();
        if (retractedWrap != null && !(retractedWrap instanceof Cristal.Glass)) {
            retractedWrap.setBackground(round(HanSpace.glassVeil(light), 22, HanSpace.glassRim(light)));
        }
        if (retractedBtns != null) {
            for (int i = 0; i < retractedBtns.length; i++) {
                boolean isExpand = i == 8;
                boolean isCharge = i == 2;
                int bg = isExpand ? accent
                    : isCharge ? HanSpace.blendAlpha(accent, light ? 0.18f : 0.28f)
                    : HanSpace.blendAlpha(light ? 0xFF0F235E : 0xFFFFFFFF, light ? 0.08f : 0.10f);
                int stroke = isExpand ? 0x00000000 : HanSpace.glassRim(light);
                retractedBtns[i].setBackground(round(bg, 14, stroke));
                retractedBtns[i].setTextColor(isExpand ? 0xFFFFFFFF : HanSpace.textPrimary(light));
            }
        }
    }

    private void applyTopStyle() {
        if (hudCardWrap != null && !(hudCardWrap instanceof Cristal.Glass)) {
            hudCardWrap.setBackground(round(HanSpace.glassVeil(light), 24, HanSpace.glassRim(light)));
        }
        int primary = HanSpace.textPrimary(light);
        int secondary = HanSpace.textSecondary(light);
        hudArrowIc.setColor(hasHud ? (light ? 0xFF0D6E52 : 0xFFFFFFFF) : primary);
        hudDistTv.setTextColor(primary);
        hudStreetTv.setTextColor(primary);
        hudEtaTv.setTextColor(secondary);
        searchIc.setColor(primary);
        searchTv.setTextColor(primary);
    }

    private static HanDockIcons.IconKind mapArrowKind(String arrow) {
        if (arrow == null) return HanDockIcons.IconKind.ARROW_STRAIGHT;
        if (arrow.contains("↙") || arrow.contains("←") || arrow.contains("↖") || arrow.contains("左")) {
            return HanDockIcons.IconKind.ARROW_LEFT;
        }
        if (arrow.contains("↘") || arrow.contains("→") || arrow.contains("↗") || arrow.contains("右")) {
            return HanDockIcons.IconKind.ARROW_RIGHT;
        }
        if (arrow.contains("↺") || arrow.contains("↻") || arrow.contains("掉头")) {
            return HanDockIcons.IconKind.ARROW_UTURN;
        }
        return HanDockIcons.IconKind.ARROW_STRAIGHT;
    }

    private TextView tv(String text, float sp, int color, boolean bold) {
        TextView t = new TextView(getContext());
        t.setText(text != null ? text : "");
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
        if ((stroke >>> 24) > 0) d.setStroke(Math.max(1, px(1)), stroke);
        return d;
    }

    private LinearLayout.LayoutParams topMargin(float dp) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-2, -2);
        p.topMargin = px(dp);
        return p;
    }

    private int px(float dp) { return Math.round(dp * k); }
}
