package com.stradaos.hanspace;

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
    private LinearLayout laneCameraRow;
    private TextView laneArrowsTv;
    private LinearLayout camAlertWrap;
    private TextView camAlertTv;

    private LinearLayout idleSearchPill;
    private HanDockIcons.IconView searchIc;
    private TextView searchTv;
    private LinearLayout quickDestRow;
    private TextView[] quickDestBtns;

    private LinearLayout rightCtrlCol;
    private TextView[] rightCtrlBtns;
    private String lastHudPushKey = "";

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

        // ── Top-Center Single Floating Turn HUD / Search Card (Concept A pure unobstructed corridor) ──
        hudCardWrap = stage != null
            ? new Cristal.Glass(c, k, 22f, light, HanSpace.glassVeil(light), stage).softRim().tier(HanLiquidGlass.TIER_L2)
            : new FrameLayout(c);
        hudCardWrap.setClickable(true);
        hudCardWrap.setOnClickListener(new OnClickListener() {
            public void onClick(View v) {
                if (host != null) host.onOpenNavSearch();
            }
        });
        HanMotion.attachPressFeedback(hudCardWrap, HanMotion.PRESS_SCALE_CARD);

        hudRow = new LinearLayout(c);
        hudRow.setOrientation(LinearLayout.HORIZONTAL);
        hudRow.setGravity(Gravity.CENTER_VERTICAL);
        hudRow.setPadding(px(18), px(12), px(18), px(12));

        hudArrowIc = new HanDockIcons.IconView(c, HanDockIcons.IconKind.ARROW_STRAIGHT, 0xFFFFFFFF);
        hudArrowIc.setStrokeDp(2.5f);
        hudRow.addView(hudArrowIc, new LinearLayout.LayoutParams(px(36), px(36)));

        hudTextCol = new LinearLayout(c);
        hudTextCol.setOrientation(LinearLayout.VERTICAL);
        hudDistTv = tv("", 24, 0xFFFFFFFF, true);
        hudDistTv.setSingleLine(true);
        hudStreetTv = tv("", 13, 0xEEFFFFFF, true);
        hudStreetTv.setSingleLine(true);
        hudStreetTv.setEllipsize(TextUtils.TruncateAt.END);
        hudEtaTv = tv("", 10.5f, 0xCCBFD4F2, false);
        hudEtaTv.setSingleLine(true);
        hudEtaTv.setEllipsize(TextUtils.TruncateAt.END);
        hudTextCol.addView(hudDistTv);
        hudTextCol.addView(hudStreetTv, topMargin(2));
        hudTextCol.addView(hudEtaTv, topMargin(2));
        LinearLayout.LayoutParams txLp = new LinearLayout.LayoutParams(0, -2, 1f);
        txLp.leftMargin = px(14);
        hudRow.addView(hudTextCol, txLp);

        speedLimitTv = tv("", 13, 0xFF1A1A1A, true);
        speedLimitTv.setGravity(Gravity.CENTER);
        speedLimitTv.setVisibility(GONE);
        GradientDrawable limBg = new GradientDrawable();
        limBg.setShape(GradientDrawable.OVAL);
        limBg.setColor(0xFFFFFFFF);
        limBg.setStroke(Math.max(2, px(2.5f)), 0xFFE53935);
        speedLimitTv.setBackground(limBg);
        LinearLayout.LayoutParams limLp = new LinearLayout.LayoutParams(px(34), px(34));
        limLp.leftMargin = px(10);
        hudRow.addView(speedLimitTv, limLp);
        hudRow.setVisibility(GONE);

        LinearLayout hudStack = new LinearLayout(c);
        hudStack.setOrientation(LinearLayout.VERTICAL);
        hudStack.addView(hudRow, new LinearLayout.LayoutParams(-1, -2));

        laneCameraRow = new LinearLayout(c);
        laneCameraRow.setOrientation(LinearLayout.HORIZONTAL);
        laneCameraRow.setGravity(Gravity.CENTER_VERTICAL);
        laneCameraRow.setPadding(px(16), 0, px(16), px(10));
        laneCameraRow.setVisibility(GONE);

        laneArrowsTv = tv("", 12.5f, HanDesignTokens.ACCENT_EV, true);
        laneArrowsTv.setSingleLine(true);
        laneArrowsTv.setPadding(px(9), px(3), px(9), px(3));
        laneArrowsTv.setVisibility(GONE);
        laneCameraRow.addView(laneArrowsTv, new LinearLayout.LayoutParams(-2, -2));

        camAlertWrap = new LinearLayout(c);
        camAlertWrap.setOrientation(LinearLayout.HORIZONTAL);
        camAlertWrap.setGravity(Gravity.CENTER_VERTICAL);
        camAlertWrap.setPadding(px(9), px(3), px(10), px(3));
        camAlertWrap.setBackground(round(0xE0C93B3B, 10, 0x33FFFFFF));
        camAlertWrap.setVisibility(GONE);
        HanDockIcons.IconView camIc = new HanDockIcons.IconView(c, HanDockIcons.IconKind.SPEED_CAM, 0xFFFFFFFF);
        camIc.setStrokeDp(1.75f);
        camAlertWrap.addView(camIc, new LinearLayout.LayoutParams(px(13), px(13)));
        camAlertTv = tv("", 11f, 0xFFFFFFFF, true);
        camAlertTv.setSingleLine(true);
        LinearLayout.LayoutParams catLp = new LinearLayout.LayoutParams(-2, -2);
        catLp.leftMargin = px(5);
        camAlertWrap.addView(camAlertTv, catLp);
        LinearLayout.LayoutParams calp = new LinearLayout.LayoutParams(-2, -2);
        calp.leftMargin = px(8);
        laneCameraRow.addView(camAlertWrap, calp);

        hudStack.addView(laneCameraRow, new LinearLayout.LayoutParams(-1, -2));
        hudCardWrap.addView(hudStack, new LayoutParams(-1, -2));

        idleSearchPill = new LinearLayout(c);
        idleSearchPill.setOrientation(LinearLayout.HORIZONTAL);
        idleSearchPill.setGravity(Gravity.CENTER);
        idleSearchPill.setPadding(px(18), px(9), px(20), px(9));
        searchIc = new HanDockIcons.IconView(c, HanDockIcons.IconKind.SEARCH, HanSpace.textPrimary(light));
        searchIc.setStrokeDp(1.75f);
        idleSearchPill.addView(searchIc, new LinearLayout.LayoutParams(px(15), px(15)));
        searchTv = tv("搜索目的地 · 高德导航", 12.5f, HanSpace.textPrimary(light), true);
        searchTv.setSingleLine(true);
        searchTv.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(-2, -2);
        sLp.leftMargin = px(8);
        idleSearchPill.addView(searchTv, sLp);
        hudCardWrap.addView(idleSearchPill, new LayoutParams(-2, -2, Gravity.CENTER));

        LayoutParams topLp = new LayoutParams(-2, -2, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        topLp.topMargin = px(4);
        addView(hudCardWrap, topLp);

        quickDestRow = null;
        quickDestBtns = null;
        rightCtrlCol = null;
        rightCtrlBtns = null;

        // ── Retracted-Mode Floating Controls Capsule (hidden until side cards retract during map pan) ──
        retractedWrap = stage != null
            ? new Cristal.Glass(c, k, 22f, light, HanSpace.glassVeil(light), stage).softRim().tier(HanLiquidGlass.TIER_L2)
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
            HanMotion.attachPressFeedback(b);
            retractedBtns[i] = b;
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(-2, px(38));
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
        if (rightCtrlBtns != null && rightCtrlBtns.length > 3 && rightCtrlBtns[3] != null) {
            rightCtrlBtns[3].setText(visible ? "还原" : "全屏");
        }
        if (retractedWrap == null) return;
        retractedWrap.animate().cancel();
        if (!animate) {
            retractedWrap.setAlpha(visible ? 1f : 0f);
            retractedWrap.setTranslationY(0f);
            retractedWrap.setVisibility(visible ? VISIBLE : GONE);
            return;
        }
        if (visible) {
            HanMotion.fadeSlideIn(retractedWrap, 12f);
        } else {
            HanMotion.fadeSlideOut(retractedWrap, 10f, null);
        }
    }

    /** Pure JVM-testable helper: formats AutoNavi DRIVE_WAYS / laneInfo codes into arrow badges. */
    public static String formatLaneArrows(String raw) {
        if (raw == null || raw.trim().length() == 0) return "";
        String t = raw.trim();
        if (t.contains("↑") || t.contains("←") || t.contains("→") || t.contains("↺")) {
            return t.replace(",", " ").replace("|", " ").trim();
        }
        String[] parts = t.split("[,;|\\s]+");
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < parts.length && i < 8; i++) {
            String p = parts[i].trim();
            if (p.length() == 0) continue;
            String sym;
            if ("0".equals(p)) sym = "↑";
            else if ("1".equals(p)) sym = "←";
            else if ("2".equals(p)) sym = "↖";
            else if ("3".equals(p)) sym = "→";
            else if ("4".equals(p)) sym = "↗";
            else if ("5".equals(p) || "8".equals(p)) sym = "↺";
            else if ("6".equals(p)) sym = "↑←";
            else if ("7".equals(p)) sym = "↑→";
            else sym = "↑";
            if (sb.length() > 0) sb.append(" · ");
            sb.append(sym);
        }
        return sb.toString();
    }

    /** Pure JVM-testable helper: formats electronic-eye speed camera warning badge (zero emoji). */
    public static String formatCameraAlert(int cameraDistM, int cameraSpeedKmh) {
        if (cameraDistM <= 0 && cameraSpeedKmh <= 0) return "";
        StringBuilder sb = new StringBuilder("测速 ");
        if (cameraDistM > 0) sb.append(cameraDistM).append("m");
        if (cameraSpeedKmh > 0 && cameraSpeedKmh <= 200) {
            if (cameraDistM > 0) sb.append(" · ");
            sb.append("限速 ").append(cameraSpeedKmh);
        }
        return sb.toString();
    }

    public void updateHud(final String arrow, final String dist, final String street, String eta, int speedLimit) {
        updateHudRich(null, arrow, dist, street, eta, speedLimit);
    }

    public void updateHudRich(ChinaCarNav.HudState rich, String arrow, String dist, String street, String eta, int speedLimit) {
        String effArrow = (arrow != null && arrow.trim().length() > 0) ? arrow
            : (rich != null && rich.maneuverArrow != null ? rich.maneuverArrow : "");
        String effDist = (dist != null && dist.trim().length() > 0) ? dist
            : (rich != null && rich.segRemainDisM > 0
                ? (rich.segRemainDisM >= 1000 ? String.format(java.util.Locale.US, "%.1f km", rich.segRemainDisM / 1000f) : (rich.segRemainDisM + " m"))
                : "");
        String effStreet = (street != null && street.trim().length() > 0) ? street
            : (rich != null && rich.nextRoadName != null && rich.nextRoadName.trim().length() > 0
                ? ("进入 " + rich.nextRoadName.trim())
                : (rich != null && rich.curRoadName != null && rich.curRoadName.trim().length() > 0
                    ? rich.curRoadName.trim()
                    : (rich != null && rich.navigating ? "高德导航中" : "")));
        String effEta = (eta != null && eta.trim().length() > 0) ? eta
            : (rich != null && rich.etaText != null && rich.etaText.trim().length() > 0
                ? rich.etaText.trim()
                : (rich != null ? ChinaCarNav.formatRemainSummary(rich.routeRemainDisM, rich.routeRemainTimeS) : ""));
        int effLimit = speedLimit > 0 ? speedLimit
            : (rich != null && rich.limitedSpeedKmh > 0 ? rich.limitedSpeedKmh : 0);

        final boolean active = (effStreet != null && effStreet.trim().length() > 0)
            || (effDist != null && effDist.trim().length() > 0)
            || (effEta != null && effEta.trim().length() > 0)
            || (rich != null && rich.navigating);
        boolean stateChanged = (active != hasHud);
        hasHud = active;
        if (active) {
            hudArrowIc.setIcon(mapArrowKind(effArrow));
            hudDistTv.setText(effDist != null ? effDist : "");
            hudStreetTv.setText(effStreet != null && effStreet.length() > 0 ? effStreet : "正在导航");
            hudEtaTv.setText(effEta != null ? effEta : "");
            hudRow.setVisibility(VISIBLE);
            idleSearchPill.setVisibility(GONE);
            if (quickDestRow != null) quickDestRow.setVisibility(GONE);
            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) hudCardWrap.getLayoutParams();
            lp.width = Math.min(px(340), Math.max(px(230), getWidth() > 0 ? getWidth() - px(24) : px(280)));
            hudCardWrap.setLayoutParams(lp);
        } else {
            hudRow.setVisibility(GONE);
            idleSearchPill.setVisibility(VISIBLE);
            if (quickDestRow != null) quickDestRow.setVisibility(VISIBLE);
            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) hudCardWrap.getLayoutParams();
            lp.width = -2;
            hudCardWrap.setLayoutParams(lp);
        }
        if (stateChanged && hudCardWrap != null && hudCardWrap.getWidth() > 0) {
            HanMotion.animateContentSwitch(hudCardWrap);
        }
        if (effLimit > 0 && effLimit <= 200) {
            speedLimitTv.setText(String.valueOf(effLimit));
            speedLimitTv.setVisibility(VISIBLE);
        } else {
            speedLimitTv.setVisibility(GONE);
        }
        if (laneCameraRow != null) {
            String laneTxt = rich != null ? formatLaneArrows(rich.laneInfo) : "";
            String camTxt = rich != null ? formatCameraAlert(rich.cameraDistM, rich.cameraSpeedKmh) : "";
            boolean showLane = active && laneTxt.length() > 0;
            boolean showCam = active && camTxt.length() > 0;
            if (laneArrowsTv != null) {
                laneArrowsTv.setText("车道 " + laneTxt);
                laneArrowsTv.setVisibility(showLane ? VISIBLE : GONE);
            }
            if (camAlertWrap != null && camAlertTv != null) {
                camAlertTv.setText(camTxt);
                camAlertWrap.setVisibility(showCam ? VISIBLE : GONE);
            }
            laneCameraRow.setVisibility((showLane || showCam) ? VISIBLE : GONE);
        }
        applyTopStyle();
        forwardHudAsync(active, effArrow, effDist, effStreet);
    }

    private void forwardHudAsync(final boolean active, final String arrow, final String dist, final String street) {
        final Context appCtx = getContext() != null ? getContext().getApplicationContext() : null;
        if (appCtx == null) return;
        try {
            if (!BydClusterHudBridge.isHudSyncEnabled(appCtx)) return;
        } catch (Throwable ignored) {
            return;
        }
        String key = active + "|" + (arrow != null ? arrow : "") + "|" + (dist != null ? dist : "") + "|" + (street != null ? street : "");
        if (key.equals(lastHudPushKey)) return;
        lastHudPushKey = key;
        new Thread(new Runnable() {
            public void run() {
                try {
                    if (active) BydClusterHudBridge.pushHudGuidance(appCtx, arrow, dist, street);
                    else BydClusterHudBridge.clearHud(appCtx);
                } catch (Throwable ignored) { }
            }
        }, "HanHudSync").start();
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

    private void handleQuickDest(int idx) {
        Context c = getContext();
        if (idx == 0) {
            if (!ChinaCarNav.navigateHome(c)) {
                Toast.makeText(c, "请先在高德设置「家」或搜索目的地", Toast.LENGTH_SHORT).show();
                if (host != null) host.onOpenNavSearch();
            }
        } else if (idx == 1) {
            if (!ChinaCarNav.navigateCompany(c)) {
                Toast.makeText(c, "请先在高德设置「公司」或搜索目的地", Toast.LENGTH_SHORT).show();
                if (host != null) host.onOpenNavSearch();
            }
        } else if (idx == 2) {
            if (!ChinaCarNav.navigateChargingStation(c) && !ChinaCarNav.navigateKeyword(c, "充电站") && host != null) {
                host.onOpenNavSearch();
            }
        }
    }

    private void handleRightCtrl(int idx) {
        if (idx == 0) {
            if (host != null) host.onZoomMap(1);
        } else if (idx == 1) {
            if (host != null) host.onZoomMap(-1);
        } else if (idx == 2) {
            if (host != null) host.onRecenterMap();
        } else if (idx == 3) {
            if (host != null) host.onRequestRetractToggle(!retractedMode);
        } else if (idx == 4) {
            if (host != null) host.onOpenAmapApp();
        }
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
        int glassBg = light ? 0xDDF2F6FC : 0xB80E1E38;
        int rim = HanSpace.glassRim(light);
        if (quickDestBtns != null) {
            for (int i = 0; i < quickDestBtns.length; i++) {
                boolean isCharge = i == 2;
                quickDestBtns[i].setBackground(round(
                    isCharge ? HanSpace.blendAlpha(accent, light ? 0.22f : 0.34f) : glassBg, 15, rim));
                quickDestBtns[i].setTextColor(HanSpace.textPrimary(light));
            }
        }
        if (rightCtrlBtns != null) {
            for (int i = 0; i < rightCtrlBtns.length; i++) {
                boolean isAmap = i == 4;
                rightCtrlBtns[i].setBackground(round(
                    isAmap ? HanSpace.blendAlpha(accent, light ? 0.22f : 0.38f) : glassBg, 12, rim));
                rightCtrlBtns[i].setTextColor(HanSpace.textPrimary(light));
            }
        }
        if (laneArrowsTv != null) {
            laneArrowsTv.setBackground(round(
                HanDesignTokens.accentWash(HanDesignTokens.ACCENT_EV, light), 10,
                HanDesignTokens.accentStroke(HanDesignTokens.ACCENT_EV, light)));
            laneArrowsTv.setTextColor(light ? 0xFF0E6F6B : HanDesignTokens.ACCENT_EV);
        }
        if (retractedWrap != null && !(retractedWrap instanceof Cristal.Glass)) {
            retractedWrap.setBackground(round(HanSpace.glassVeil(light), 22, rim));
        }
        if (retractedBtns != null) {
            for (int i = 0; i < retractedBtns.length; i++) {
                boolean isExpand = i == 8;
                boolean isCharge = i == 2;
                int bg = isExpand ? accent
                    : isCharge ? HanSpace.blendAlpha(accent, light ? 0.18f : 0.28f)
                    : HanSpace.blendAlpha(light ? 0xFF0F235E : 0xFFFFFFFF, light ? 0.08f : 0.10f);
                int stroke = isExpand ? 0x00000000 : rim;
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

    static HanDockIcons.IconKind mapArrowKind(String arrow) {
        if (arrow == null) return HanDockIcons.IconKind.ARROW_STRAIGHT;
        if (arrow.contains("↙") || arrow.contains("←") || arrow.contains("↖") || arrow.contains("左")) {
            return HanDockIcons.IconKind.ARROW_LEFT;
        }
        if (arrow.contains("↘") || arrow.contains("→") || arrow.contains("↗") || arrow.contains("右")) {
            return HanDockIcons.IconKind.ARROW_RIGHT;
        }
        if (arrow.contains("↺") || arrow.contains("↻") || arrow.contains("↶") || arrow.contains("↷") || arrow.contains("掉头")) {
            return HanDockIcons.IconKind.ARROW_UTURN;
        }
        return HanDockIcons.IconKind.ARROW_STRAIGHT;
    }

    private TextView tv(String text, float sp, int color, boolean bold) {
        TextView t = new TextView(getContext());
        t.setText(text != null ? text : "");
        t.setTextSize(TypedValue.COMPLEX_UNIT_PX, sp * k * HanDesignTokens.fontScale());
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
