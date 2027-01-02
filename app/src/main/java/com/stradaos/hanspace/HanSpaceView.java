package com.stradaos.hanspace;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * HanSpace 3.0 — Pure Concept A ("Fluid Glass") flagship cockpit shell.
 *
 * Layers:
 * 0) Full-bleed Cristal.Stage (live RenderNode blur on API 31+, 1/8 box blur on API 16-30)
 *    hosting HanWallpaperView (index 0) and full-screen LiveMapView (index 1).
 * 1) Minimal 38dp floating top typography (left: "21:38"; right: "24° 晴", "P · 88% EV", MORE menu).
 * 2) Dynamic CockpitLayoutEngine stage (left & right frosted Cristal.Glass cards floating over
 *    the live map, wide unobstructed center corridor, automatic retract during map exploration
 *    and instant auto-expand on navigation start or 15s idle).
 * 3) Centered floating 56dp Cristal.Glass capsule bottom dock:
 *    < 22° > · Home · Nav · Car · [44dp VoiceOrbView] · Apps · Music · Settings · < 23° >
 */
public class HanSpaceView extends FrameLayout implements CockpitLayoutSpec.LayoutStore.Listener, BydHal.Listener {

    public interface Host {
        void onOpenSettings();
        void onOpenApps();
        void onOpenBydCockpit();
        void onToggleBydCockpit();
        void onOpenDshGoPanel();
        void onOpenNavSearch();
        void onOpenAmapApp();
        void onOpenMusicApp();
        void onMediaKey(int keyCode);
        void onShowMapDiag();
        void onDemoModeToggled(boolean on);
        void onPickCustomWallpaperImage();
        void onPickCustomWallpaperVideo();
        void onPickCustomAvatarImage();
        void onScreenControl(String action, int value, String orientation);
        void onOpenSetupWizard();
        void onReturnFactoryHome();
        void onRunInternalSearch(String query);
        void onThemeLightModeChanged(boolean preferLight);
    }

    private static final long MANUAL_OVERRIDE_GRACE_MS = 90_000L;
    private static final long MAP_EXPLORE_IDLE_EXPAND_MS = 15_000L;
    private static final String PREF_MAP_BACKDROP = HanPrefs.KEY_MAP_BACKDROP;

    private final float k;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private boolean light = false;
    private boolean portrait = false;
    private int accent = HanSpace.SAPPHIRE;
    private int ambientColor = HanSpace.SAPPHIRE;
    private boolean autoDriveLayout = false;
    private boolean mapBackdrop = true;
    private boolean prevNavActive = false;
    private boolean exploringMap = false;
    private long manualOverrideUntilMs = 0L;
    private int lastDriveState = -1;
    private int demoCycle = 0; // 0=off, 1=parked P, 2=driving D 48km/h
    private Host host;

    private final Cristal.Stage glassStage;
    private final HanWallpaperView wallpaperView;
    private final MapAtmosphereScrimView atmosphereScrim;
    private View liveMapRef;

    private final LinearLayout topBar;
    private final TextView clockTv;
    private String lastDateLunarStr = "";
    private final TextView wxTv;
    private final LinearLayout bydCapWrap;
    private final View channelDot;
    private final TextView bydCapTv;
    private final TextView evBadgeTv;
    private final TextView featCapTv;
    private final FrameLayout moreBtn;
    private final HanDockIcons.IconView moreIc;

    private final HanAiPilotCard aiCard;
    private final HanMapCard mapCard;
    private final HanMusicLyricsView musicCard;
    private final CockpitLayoutEngine stage;

    // Global top-center floating nav HUD shown in Wallpaper / Car-Model layouts when mapCard is detached
    private final FrameLayout floatingNavHudWrap;
    private final HanDockIcons.IconView floatHudArrowIc;
    private final TextView floatHudDistTv;
    private final TextView floatHudStreetTv;
    private final TextView floatHudEtaTv;
    private final TextView floatHudLimitTv;

    // Embedded center-corridor live VirtualDisplay floating navigation window (below Dock & panels)
    private final FrameLayout centerNavHostLayer;
    private HanFloatingAppView centerNavFloatView;
    private LayoutParams centerNavFloatLp;
    private String dismissedCenterNavPkg = "";
    private long dismissedCenterNavAtMs;

    private final FrameLayout dockWrap;
    private final LinearLayout dockRow;
    private final TextView acLeftValTv;
    private final TextView acRightValTv;
    private final HanDockIcons.VoiceOrbView voiceOrb;
    private final HanDockIcons.IconView[] dockIcons = new HanDockIcons.IconView[6];
    private final HanDockIcons.IconView[] acChevrons = new HanDockIcons.IconView[4];

    private BydHal.Snapshot lastSnap;
    private Weather.Now lastWx;
    private final CockpitLayoutSpec.LayoutStore store;
    private boolean released = false;
    private Integer lastAcLeftTemp = null;
    private Integer lastAcRightTemp = null;
    private boolean lastFeatVisible = false;

    /** Non-interactive top horizon & bottom dock midnight-navy atmospheric scrim (Concept A). */
    private static final class MapAtmosphereScrimView extends View {
        private final android.graphics.Paint topPaint = new android.graphics.Paint();
        private final android.graphics.Paint botPaint = new android.graphics.Paint();
        private boolean light;
        private int lastW = -1, lastH = -1;
        private boolean lastLight;

        MapAtmosphereScrimView(Context c, boolean light) {
            super(c);
            this.light = light;
            setClickable(false);
            setFocusable(false);
        }

        void setLightMode(boolean light) {
            if (this.light != light) {
                this.light = light;
                lastH = -1;
                invalidate();
            }
        }

        @Override
        protected void onDraw(android.graphics.Canvas c) {
            int w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            int topH = Math.max(1, Math.round(h * 0.16f));
            int botH = Math.max(1, Math.round(h * 0.14f));
            if (lastW != w || lastH != h || lastLight != light) {
                lastW = w; lastH = h; lastLight = light;
                int topCol = light ? 0x00ECF3FC : 0x00132134;
                topPaint.setShader(new android.graphics.LinearGradient(0, 0, 0, topH,
                    new int[]{topCol | (light ? 0xB8000000 : 0xEE000000),
                              topCol | (light ? 0x66000000 : 0x99000000), topCol},
                    new float[]{0f, 0.48f, 1f}, android.graphics.Shader.TileMode.CLAMP));
                int botCol = light ? 0x00E4EEF9 : 0x000B1626;
                botPaint.setShader(new android.graphics.LinearGradient(0, h - botH, 0, h,
                    new int[]{botCol, botCol | (light ? 0x60000000 : 0x96000000)},
                    new float[]{0f, 1f}, android.graphics.Shader.TileMode.CLAMP));
            }
            c.drawRect(0, 0, w, topH, topPaint);
            c.drawRect(0, h - botH, w, h, botPaint);
        }
    }

    private final Runnable idleExpandTask = new Runnable() {
        public void run() {
            if (released || !exploringMap) return;
            exploringMap = false;
            if (liveMapRef instanceof LiveMapView) ((LiveMapView) liveMapRef).follow();
            applyMapExploreRetract(false);
        }
    };

    /** Pure helper: returns true strictly on false -> true navigation transition. */
    public static boolean shouldExpandOnNavTransition(boolean prevNavigating, boolean nowNavigating) {
        return !prevNavigating && nowNavigating;
    }

    public HanSpaceView(Context c, float scale, boolean portrait, boolean light, int accent) {
        super(c);
        this.k = scale > 0f ? scale : 1f;
        this.portrait = portrait;
        this.light = light;
        this.accent = (accent != 0xFFFE3211 && (accent & 0x00FFFFFF) != 0) ? (accent | 0xFF000000) : HanSpace.SAPPHIRE;
        this.store = CockpitLayoutSpec.LayoutStore.getInstance();
        setBackgroundColor(HanSpace.base(light));
        setClipChildren(false);

        final SharedPreferences sp = c.getSharedPreferences("launcher", Context.MODE_PRIVATE);
        this.autoDriveLayout = sp.getBoolean(DshGoProviders.PREF_AUTO_DRIVE_LAYOUT, false);
        this.mapBackdrop = sp.getBoolean(PREF_MAP_BACKDROP, true);
        this.demoCycle = BydHal.isDemoMode(c) ? 1 : 0;
        store.attachPersist(new CockpitLayoutSpec.LayoutStore.Persist() {
            public String load(String key) { return sp.getString(key, null); }
            public void save(String key, String value) { sp.edit().putString(key, value).apply(); }
        });
        store.loadFromPersist();

        // ── Layer 0: Full-bleed Live Blurred Glass Stage (Wallpaper + Map) ──
        boolean liveBlur = Cristal.shouldUseLiveBlur(
            Build.VERSION.SDK_INT, HanThemeWorkshop.isCompatSnapshotBlurEnabled(c));
        glassStage = new Cristal.Stage(c, k, liveBlur, HanSpace.base(light));
        addView(glassStage, new LayoutParams(-1, -1));

        wallpaperView = new HanWallpaperView(c);
        wallpaperView.setLightMode(light);
        wallpaperView.setAmbientColor(ambientColor);
        wallpaperView.setOnBackdropUpdatedListener(new Runnable() {
            public void run() {
                if (!released) glassStage.invalidateBackdrop();
            }
        });
        glassStage.addView(wallpaperView, new LayoutParams(-1, -1));

        // ── Layer 0.5: Concept A Deep Midnight-Navy Horizon & Bottom Dock Vignette ──
        atmosphereScrim = new MapAtmosphereScrimView(c, light);
        addView(atmosphereScrim, new LayoutParams(-1, -1));

        // ── Layer 1: Ultra-Minimal Concept A Top Status Bar (21:38 | 24° 晴 · P · 88% [EV] · •••) ──
        topBar = new LinearLayout(c);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setPadding(px(22), 0, px(22), 0);
        topBar.setBackgroundColor(0x00000000);
        topBar.setClickable(false);

        clockTv = tv("21:38", 19, HanSpace.textPrimary(light), true);
        clockTv.setShadowLayer(px(4), 0f, px(1), light ? 0x44FFFFFF : 0x99000000);
        clockTv.setOnClickListener(new OnClickListener() {
            public void onClick(View v) {
                if (lastDateLunarStr.length() > 0) {
                    Toast.makeText(getContext(), lastDateLunarStr, Toast.LENGTH_SHORT).show();
                }
            }
        });
        HanMotion.attachPressFeedback(clockTv);
        topBar.addView(clockTv);

        topBar.addView(new View(c), new LinearLayout.LayoutParams(0, 1, 1f));

        wxTv = tv("24° 晴", 13f, HanSpace.textPrimary(light), true);
        wxTv.setShadowLayer(px(3), 0f, px(1), light ? 0x44FFFFFF : 0x99000000);
        wxTv.setPadding(px(6), 0, px(12), 0);
        topBar.addView(wxTv);

        featCapTv = tv("", 10f, HanSpace.textPrimary(light), true);
        featCapTv.setSingleLine(true);
        featCapTv.setGravity(Gravity.CENTER);
        featCapTv.setPadding(px(9), 0, px(9), 0);
        featCapTv.setVisibility(GONE);
        featCapTv.setOnClickListener(new OnClickListener() {
            public void onClick(View v) { openSettingsSheet(2); }
        });
        HanMotion.attachPressFeedback(featCapTv);
        LinearLayout.LayoutParams fcLp = new LinearLayout.LayoutParams(-2, px(24));
        fcLp.rightMargin = px(8);
        topBar.addView(featCapTv, fcLp);

        // Single sleek Concept A vehicle status pill: [dot] P · 88% [EV]
        bydCapWrap = new LinearLayout(c);
        bydCapWrap.setContentDescription("车辆状态与车控舱");
        bydCapWrap.setOrientation(LinearLayout.HORIZONTAL);
        bydCapWrap.setGravity(Gravity.CENTER_VERTICAL);
        bydCapWrap.setPadding(px(10), 0, px(8), 0);
        bydCapWrap.setOnClickListener(new OnClickListener() {
            public void onClick(View v) { if (host != null) host.onOpenBydCockpit(); }
        });
        bydCapWrap.setOnLongClickListener(new OnLongClickListener() {
            public boolean onLongClick(View v) { openSettingsSheet(0); return true; }
        });
        HanMotion.attachPressFeedback(bydCapWrap);

        channelDot = new View(c);
        LinearLayout.LayoutParams dotLp = new LinearLayout.LayoutParams(px(6), px(6));
        dotLp.rightMargin = px(6);
        bydCapWrap.addView(channelDot, dotLp);

        bydCapTv = tv("P · —%", 11.5f, HanSpace.textPrimary(light), true);
        bydCapTv.setSingleLine(true);
        bydCapWrap.addView(bydCapTv);

        evBadgeTv = tv("EV", 8.5f, 0xFF0E1D3B, true);
        evBadgeTv.setSingleLine(true);
        evBadgeTv.setGravity(Gravity.CENTER);
        evBadgeTv.setPadding(px(4.5f), px(1.5f), px(4.5f), px(1.5f));
        LinearLayout.LayoutParams evLp = new LinearLayout.LayoutParams(-2, -2);
        evLp.leftMargin = px(5);
        bydCapWrap.addView(evBadgeTv, evLp);

        topBar.addView(bydCapWrap, new LinearLayout.LayoutParams(-2, px(26)));

        moreBtn = new FrameLayout(c);
        moreBtn.setContentDescription("控制中心");
        moreIc = new HanDockIcons.IconView(c, HanDockIcons.IconKind.MORE, HanSpace.textPrimary(light));
        moreIc.setStrokeDp(2.0f);
        moreBtn.addView(moreIc, new LayoutParams(px(18), px(18), Gravity.CENTER));
        moreBtn.setOnClickListener(new OnClickListener() {
            public void onClick(View v) { openControlCenter(); }
        });
        HanMotion.attachPressFeedback(moreBtn);
        LinearLayout.LayoutParams mLp = new LinearLayout.LayoutParams(px(44), px(40));
        mLp.leftMargin = px(4);
        topBar.addView(moreBtn, mLp);

        LayoutParams tbLp = new LayoutParams(-1, px(40), Gravity.TOP);
        tbLp.topMargin = px(6);
        addView(topBar, tbLp);

        // ── Layer 2: Persistent Core Cards + Dynamic Cristal.Glass Stage ──
        aiCard = new HanAiPilotCard(c, k);
        aiCard.setLightMode(light);
        aiCard.setAmbientAccent(this.accent);
        aiCard.setHost(new HanAiPilotCard.Host() {
            public void onExpandFullPanel() { if (host != null) host.onOpenDshGoPanel(); }
            public void onPersonaChanged(boolean whalePersona) { refreshAll(); }
            public void onLayoutOrTelemetryChanged() { refreshAll(); }
            public void onPickCustomAvatarImage() { if (host != null) host.onPickCustomAvatarImage(); }
            public void onVoiceOrbUpdate(float rms, String state) {
                if (voiceOrb != null) {
                    voiceOrb.setEnergy(rms);
                    voiceOrb.setState(state);
                }
            }
            public void onOpenChannelSettings() { openSettingsSheet(0); }
        });

        mapCard = new HanMapCard(c, k);
        mapCard.setGlassStage(glassStage);
        mapCard.setLightMode(light);
        mapCard.setAccentColor(ambientColor);
        mapCard.setHost(new HanMapCard.Host() {
            public void onOpenNavSearch() { openNavSheet(); }
            public void onOpenAmapApp() { if (host != null) host.onOpenAmapApp(); }
            public void onShowMapDiag() { if (host != null) host.onShowMapDiag(); }
            public void onRequestRetractToggle(boolean retract) { onMapExploreChanged(retract); }
            public void onRecenterMap() {
                if (liveMapRef instanceof LiveMapView) ((LiveMapView) liveMapRef).follow();
                onMapExploreChanged(false);
            }
            public void onZoomMap(int delta) {
                if (liveMapRef instanceof LiveMapView) ((LiveMapView) liveMapRef).zoomBy(delta);
                scheduleIdleExpand();
            }
        });

        // CRITICAL: Pass global scale factor k so right music card aligns 1:1 with Concept A proportions
        musicCard = new HanMusicLyricsView(c, k);
        musicCard.setLightMode(light);
        musicCard.setAccentColor(ambientColor);
        musicCard.setHost(new HanMusicLyricsView.Host() {
            public void onMediaKey(int keyCode) { if (host != null) host.onMediaKey(keyCode); }
            public void onOpenMusicApp() { if (host != null) host.onOpenMusicApp(); }
            public void onAmbientColor(int color) { applyAmbientColor(color); }
        });

        stage = new CockpitLayoutEngine(c, k, portrait, aiCard, mapCard, musicCard);
        stage.setGlassStage(glassStage);
        stage.setLightMode(light);
        stage.setAccentColor(this.accent);
        stage.setHost(new CockpitLayoutEngine.Host() {
            public void onOpenBydCockpit() { if (host != null) host.onOpenBydCockpit(); }
            public void onOpen360() { BydCarActions.open360Panorama(getContext()); }
            public void onOpenAmap() { if (host != null) host.onOpenAmapApp(); }
            public void onOpenMusic() { if (host != null) host.onOpenMusicApp(); }
            public void onOpenInterconnect() {
                if (!BydCarActions.launchInterconnect(getContext(), "diplay")) {
                    if (host != null) host.onOpenBydCockpit();
                }
            }
            public void onOpenApps() { openAppCenterSheet(); }
            public void onOpenWallpaperPicker() { openWallpaperPicker(); }
            public void onFallback(String reason) {
                Toast.makeText(getContext(), "布局校验未通过，已自动回退至基础三栏：" + reason, Toast.LENGTH_SHORT).show();
            }
            public void onActuation() { refreshAll(); }
        });
        LayoutParams stLp = new LayoutParams(-1, -1);
        stLp.setMargins(px(20), px(52), px(20), px(78));
        addView(stage, stLp);

        // ── Layer 2.5: Global Top-Center Floating Navigation HUD (active in Wallpaper / Car-Model layouts) ──
        floatingNavHudWrap = new Cristal.Glass(c, k, 22f, light, HanSpace.dockVeil(light), glassStage).softRim().tier(HanLiquidGlass.TIER_L2);
        floatingNavHudWrap.setClickable(true);
        floatingNavHudWrap.setVisibility(GONE);
        floatingNavHudWrap.setOnClickListener(new OnClickListener() {
            public void onClick(View v) { if (host != null) host.onOpenAmapApp(); }
        });
        HanMotion.attachPressFeedback(floatingNavHudWrap);
        LinearLayout fHudRow = new LinearLayout(c);
        fHudRow.setOrientation(LinearLayout.HORIZONTAL);
        fHudRow.setGravity(Gravity.CENTER_VERTICAL);
        fHudRow.setPadding(px(16), px(10), px(16), px(10));

        floatHudArrowIc = new HanDockIcons.IconView(c, HanDockIcons.IconKind.ARROW_STRAIGHT, HanSpace.textPrimary(light));
        floatHudArrowIc.setStrokeDp(2.5f);
        fHudRow.addView(floatHudArrowIc, new LinearLayout.LayoutParams(px(28), px(28)));

        LinearLayout fHudTextCol = new LinearLayout(c);
        fHudTextCol.setOrientation(LinearLayout.VERTICAL);
        LinearLayout fHudTopLine = new LinearLayout(c);
        fHudTopLine.setOrientation(LinearLayout.HORIZONTAL);
        fHudTopLine.setGravity(Gravity.CENTER_VERTICAL);

        floatHudDistTv = tv("", 19f, HanSpace.textPrimary(light), true);
        floatHudDistTv.setSingleLine(true);
        fHudTopLine.addView(floatHudDistTv);

        floatHudStreetTv = tv("", 13.5f, HanSpace.textPrimary(light), true);
        floatHudStreetTv.setSingleLine(true);
        floatHudStreetTv.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams fsLp = new LinearLayout.LayoutParams(0, -2, 1f);
        fsLp.leftMargin = px(10);
        fHudTopLine.addView(floatHudStreetTv, fsLp);
        fHudTextCol.addView(fHudTopLine, new LinearLayout.LayoutParams(-1, -2));

        floatHudEtaTv = tv("", 11f, HanSpace.textSecondary(light), false);
        floatHudEtaTv.setSingleLine(true);
        floatHudEtaTv.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams feLp = new LinearLayout.LayoutParams(-1, -2);
        feLp.topMargin = px(2);
        fHudTextCol.addView(floatHudEtaTv, feLp);

        LinearLayout.LayoutParams ftcLp = new LinearLayout.LayoutParams(0, -2, 1f);
        ftcLp.leftMargin = px(12);
        fHudRow.addView(fHudTextCol, ftcLp);

        floatHudLimitTv = tv("", 12f, 0xFF1A1F2B, true);
        floatHudLimitTv.setGravity(Gravity.CENTER);
        floatHudLimitTv.setVisibility(GONE);
        GradientDrawable limBg = new GradientDrawable();
        limBg.setShape(GradientDrawable.OVAL);
        limBg.setColor(0xFFF8FAFC);
        limBg.setStroke(px(2.5f), 0xFFEF4444);
        floatHudLimitTv.setBackground(limBg);
        LinearLayout.LayoutParams flLp = new LinearLayout.LayoutParams(px(34), px(34));
        flLp.leftMargin = px(10);
        fHudRow.addView(floatHudLimitTv, flLp);

        floatingNavHudWrap.addView(fHudRow, new LayoutParams(-1, -2));
        LayoutParams fhLp = new LayoutParams(px(360), -2, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        fhLp.topMargin = px(56);
        addView(floatingNavHudWrap, fhLp);

        // ── Layer 2.8: Center-Corridor Live VirtualDisplay Nav Host (strictly below Dock & Modal Sheets) ──
        centerNavHostLayer = new FrameLayout(c);
        centerNavHostLayer.setClipChildren(false);
        centerNavHostLayer.setClickable(false);
        addView(centerNavHostLayer, new LayoutParams(-1, -1));

        // ── Layer 3: Centered Floating Capsule Bottom Dock (58u, 29u radius, L2 Glisse Liquid Glass) ──
        dockWrap = new Cristal.Glass(c, k, 29f, light, HanSpace.dockVeil(light), glassStage).softRim().tier(HanLiquidGlass.TIER_L2);
        dockWrap.setClickable(true);
        dockRow = new LinearLayout(c);
        dockRow.setOrientation(LinearLayout.HORIZONTAL);
        dockRow.setGravity(Gravity.CENTER_VERTICAL);
        dockRow.setPadding(px(16), 0, px(16), 0);

        // Left AC zone stepper (< cool-blue | 22° | warm-coral >)
        acChevrons[0] = addAcArrow(dockRow, HanDockIcons.IconKind.CHEVRON_L, HanSpace.AC_COOL, new OnClickListener() {
            public void onClick(View v) { stepAcTemp(1, -1); }
        });
        acLeftValTv = tv("—°", 16.5f, HanSpace.textPrimary(light), true);
        acLeftValTv.setContentDescription("主驾空调");
        acLeftValTv.setGravity(Gravity.CENTER);
        acLeftValTv.setOnClickListener(new OnClickListener() {
            public void onClick(View v) { openClimateSheet(); }
        });
        HanMotion.attachPressFeedback(acLeftValTv);
        dockRow.addView(acLeftValTv, new LinearLayout.LayoutParams(px(44), px(48)));
        acChevrons[1] = addAcArrow(dockRow, HanDockIcons.IconKind.CHEVRON_R, HanSpace.AC_WARM, new OnClickListener() {
            public void onClick(View v) { stepAcTemp(1, 1); }
        });

        addDivider(dockRow);

        // Left 3 crisp Concept A thin-line icon items (主页 / 导航 / 车控)
        addDockIconItem(dockRow, 0, HanDockIcons.IconKind.HOME, "主页", 2, new OnClickListener() {
            public void onClick(View v) { onMapExploreChanged(false); }
        }, null);
        addDockIconItem(dockRow, 1, HanDockIcons.IconKind.NAV, "导航", 6, new OnClickListener() {
            public void onClick(View v) { openNavSheet(); }
        }, new OnLongClickListener() {
            public boolean onLongClick(View v) { onMapExploreChanged(!exploringMap); return true; }
        });
        addDockIconItem(dockRow, 2, HanDockIcons.IconKind.CAR, "车控", 6, new OnClickListener() {
            public void onClick(View v) { if (host != null) host.onToggleBydCockpit(); }
        }, new OnLongClickListener() {
            public boolean onLongClick(View v) { BydCarActions.open360Panorama(getContext()); return true; }
        });

        // Center Hero: 44u luminous sapphire-cyan fluid plasma VoiceOrbView
        voiceOrb = new HanDockIcons.VoiceOrbView(c);
        voiceOrb.setAccentColor(this.accent);
        voiceOrb.setOnClickListener(new OnClickListener() {
            public void onClick(View v) { aiCard.toggleVoice(); }
        });
        voiceOrb.setOnLongClickListener(new OnLongClickListener() {
            public boolean onLongClick(View v) { aiCard.openWakeCustomizerDialog(); return true; }
        });
        HanMotion.attachPressFeedback(voiceOrb, 0.93f);
        LinearLayout.LayoutParams orbLp = new LinearLayout.LayoutParams(px(46), px(46));
        orbLp.leftMargin = px(14);
        orbLp.rightMargin = px(14);
        dockRow.addView(voiceOrb, orbLp);

        // Right 3 crisp Concept A thin-line icon items (应用 / 自动化 / 设置)
        addDockIconItem(dockRow, 3, HanDockIcons.IconKind.APPS, "应用", 0, new OnClickListener() {
            public void onClick(View v) { openAppCenterSheet(); }
        }, null);
        addDockIconItem(dockRow, 4, HanDockIcons.IconKind.BOLT, "自动化", 6, new OnClickListener() {
            public void onClick(View v) { openSettingsSheet(3); }
        }, null);
        addDockIconItem(dockRow, 5, HanDockIcons.IconKind.SETTINGS, "设置", 6, new OnClickListener() {
            public void onClick(View v) { openSettingsSheet(0); }
        }, new OnLongClickListener() {
            public boolean onLongClick(View v) { if (host != null) host.onOpenSetupWizard(); return true; }
        });

        addDivider(dockRow);

        // Right AC zone stepper (< cool-blue | 23° | warm-coral >)
        acChevrons[2] = addAcArrow(dockRow, HanDockIcons.IconKind.CHEVRON_L, HanSpace.AC_COOL, new OnClickListener() {
            public void onClick(View v) { stepAcTemp(2, -1); }
        });
        acRightValTv = tv("—°", 16.5f, HanSpace.textPrimary(light), true);
        acRightValTv.setContentDescription("副驾空调");
        acRightValTv.setGravity(Gravity.CENTER);
        acRightValTv.setOnClickListener(new OnClickListener() {
            public void onClick(View v) { openClimateSheet(); }
        });
        HanMotion.attachPressFeedback(acRightValTv);
        dockRow.addView(acRightValTv, new LinearLayout.LayoutParams(px(44), px(48)));
        acChevrons[3] = addAcArrow(dockRow, HanDockIcons.IconKind.CHEVRON_R, HanSpace.AC_WARM, new OnClickListener() {
            public void onClick(View v) { stepAcTemp(2, 1); }
        });

        dockWrap.addView(dockRow, new LayoutParams(-2, -1, Gravity.CENTER));
        LayoutParams dkLp = new LayoutParams(-2, px(58), Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        dkLp.bottomMargin = px(10);
        addView(dockWrap, dkLp);

        // Register UiBridge for DSHGO v1.3.0 + StepAudio 3 + Navigation auto-expand
        DshGoCarBinder.setUiBridge(new DshGoCarBinder.UiBridge() {
            public void onPersonaChanged(final boolean whalePersona) {
                post(new Runnable() { public void run() { if (!released) aiCard.setPersona(whalePersona); } });
            }
            public void onEmotionTriggered(final String emotion, final float intensity) {
                post(new Runnable() {
                    public void run() {
                        if (released) return;
                        try {
                            aiCard.triggerEmotion(WhaleAvatarEngine.ExpressionKind.valueOf(emotion), intensity);
                        } catch (Throwable ignored) {
                            aiCard.triggerEmotion(WhaleAvatarEngine.ExpressionKind.HAPPY, intensity);
                        }
                    }
                });
            }
            public void onVoiceModeChanged(final String mode) {
                post(new Runnable() { public void run() { if (!released) aiCard.syncVoiceMode(mode); } });
            }
            public void onStopSpeechRequested() {
                post(new Runnable() { public void run() { if (!released) aiCard.interruptSpeech(); } });
            }
            public void onEndVoiceSessionRequested() {
                post(new Runnable() { public void run() { if (!released) aiCard.requestGracefulEndVoiceSession(); } });
            }
            public void onWallpaperChanged(final String mode) {
                post(new Runnable() { public void run() { if (!released) applyWallpaperMode(mode); } });
            }
            public void onAutoDriveLayoutChanged(final boolean enabled) {
                post(new Runnable() {
                    public void run() {
                        if (released) return;
                        autoDriveLayout = enabled;
                        manualOverrideUntilMs = 0L;
                        lastDriveState = -1;
                        refreshAll();
                    }
                });
            }
            public void onWakeConfigChanged() {
                post(new Runnable() { public void run() { if (!released) aiCard.reloadWakeConfig(); } });
            }
            public void onScreenControlRequested(final String action, final int value, final String orientation) {
                post(new Runnable() {
                    public void run() { if (!released && host != null) host.onScreenControl(action, value, orientation); }
                });
            }
            public void onNavigationStarted() {
                post(new Runnable() { public void run() { if (!released) onNavigationStartedInternal(); } });
            }
        });

        store.addListener(this);
        BydHal.addListener(this);
        if (!sp.contains(CockpitLayoutSpec.PREF_LAYOUT_JSON)) {
            store.applyPreset(CockpitLayoutSpec.PRESET_DEFAULT);
        }
        stage.render(store.getCurrent());
        syncBackdropVisibility();
        applyPalette();
        updateClock(new Date());
        refreshAll();
        post(new Runnable() { public void run() { updateMapPads(); } });
    }

    public void setHost(Host host) { this.host = host; }

    public void setPortrait(boolean portrait) {
        if (this.portrait == portrait) return;
        this.portrait = portrait;
        stage.setPortrait(portrait);
        post(new Runnable() { public void run() { updateMapPads(); } });
    }

    public void reloadPerfMode() {
        if (released) return;
        wallpaperView.reloadPerfMode();
    }

    public void applyThemePack(HanThemeWorkshop.ThemePack pack) {
        if (released || pack == null) return;
        this.accent = pack.accentColor | 0xFF000000;
        HanDesignTokens.setRuntimeAccent(this.accent);
        if ("liquid_glisse".equals(pack.id)) {
            applyGlassMaterial(true);
        }
        applyAmbientColor(this.accent);
        aiCard.setAmbientAccent(this.accent);
        mapCard.setAccentColor(this.accent);
        if (voiceOrb != null) voiceOrb.setAccentColor(this.accent);
        stage.setAccentColor(this.accent);

        HanWallpaperView.saveMode(getContext(), pack.wallpaperMode);
        wallpaperView.setMode(pack.wallpaperMode);
        mapBackdrop = false;
        SharedPreferences.Editor ed = HanPrefs.edit(getContext());
        if (ed != null) {
            ed.putBoolean(PREF_MAP_BACKDROP, false);
            ed.putBoolean("hanspace_custom_accent", true);
            ed.putInt("accent_color", this.accent);
            ed.putString("theme_mode", pack.preferLight ? "light" : "dark");
            ed.apply();
        }
        JSONObject patch = new JSONObject();
        try {
            patch.put("accent", pack.accentHex);
            patch.put("glass_alpha", pack.glassAlpha);
            patch.put("corner_radius_dp", pack.cornerRadiusDp);
            patch.put("wallpaper_mode", pack.wallpaperMode);
        } catch (Throwable ignored) { }
        store.applyPatch(patch);
        if (pack.preferLight != this.light && host != null) {
            host.onThemeLightModeChanged(pack.preferLight);
            return;
        }
        applyPalette();
        syncBackdropVisibility();
        glassStage.invalidateBackdrop();
        refreshAll();
    }

    public void attachMapView(View mapView) {
        if (this.liveMapRef == mapView) return;
        if (this.liveMapRef != null && this.liveMapRef.getParent() == glassStage) {
            glassStage.removeView(this.liveMapRef);
        }
        this.liveMapRef = mapView;
        if (mapView != null) {
            if (mapView.getParent() instanceof ViewGroup) {
                ((ViewGroup) mapView.getParent()).removeView(mapView);
            }
            glassStage.addView(mapView, 1, new LayoutParams(-1, -1));
        }
        syncBackdropVisibility();
        post(new Runnable() { public void run() { updateMapPads(); } });
    }

    public void onMapExploreChanged(boolean exploring) {
        if (released) return;
        ui.removeCallbacks(idleExpandTask);
        this.exploringMap = exploring;
        applyMapExploreRetract(exploring);
        if (exploring) {
            scheduleIdleExpand();
        }
    }

    private void onNavigationStartedInternal() {
        ui.removeCallbacks(idleExpandTask);
        exploringMap = false;
        if (liveMapRef instanceof LiveMapView) ((LiveMapView) liveMapRef).follow();
        applyMapExploreRetract(false);
    }

    private void scheduleIdleExpand() {
        ui.removeCallbacks(idleExpandTask);
        ui.postDelayed(idleExpandTask, MAP_EXPLORE_IDLE_EXPAND_MS);
    }

    private void applyMapExploreRetract(boolean retracted) {
        stage.setSideCardsRetracted(retracted, true);
        mapCard.setRetractedControlsVisible(retracted, true);
        updateMapPads();
    }

    private void updateMapPads() {
        if (!(liveMapRef instanceof LiveMapView)) return;
        LiveMapView lm = (LiveMapView) liveMapRef;
        float dockPad = px(74);
        if (exploringMap || portrait) {
            lm.setPads(0f, 0f, dockPad);
        } else {
            float lw = stage.getSideColumnWidthPx(true);
            float rw = stage.getSideColumnWidthPx(false);
            if (lw <= 0f) lw = getWidth() * 0.26f;
            if (rw <= 0f) rw = getWidth() * 0.26f;
            lm.setPads(lw + px(18), rw + px(18), dockPad);
        }
    }

    private boolean isMapBackdropActive() {
        CockpitLayoutSpec cur = store.getCurrent();
        boolean isLounge = CockpitLayoutSpec.PRESET_PARKED_LOUNGE.equals(cur.presetId)
            || CockpitLayoutSpec.PRESET_CAR_STAGE.equals(cur.presetId);
        boolean hasMapWidget = false;
        if (cur.columns != null) {
            for (int ci = 0; ci < cur.columns.size(); ci++) {
                java.util.List<CockpitLayoutSpec.WidgetSpec> ws = cur.columns.get(ci).widgets;
                for (int wi = 0; wi < ws.size(); wi++) {
                    if ("amap_nav".equals(ws.get(wi).type)) hasMapWidget = true;
                }
            }
        }
        return mapBackdrop && liveMapRef != null && !isLounge && hasMapWidget;
    }

    private void syncBackdropVisibility() {
        boolean showMap = isMapBackdropActive();
        if (liveMapRef != null) {
            liveMapRef.setVisibility(showMap ? VISIBLE : GONE);
        }
        wallpaperView.setVisibility(showMap ? GONE : VISIBLE);
        glassStage.invalidateBackdrop();
    }

    public void wakeFromHardwareButton() {
        if (!released) aiCard.wakeFromHardwareButton();
    }

    public void reloadWakeConfig() {
        if (!released) aiCard.reloadWakeConfig();
    }

    public void reloadVoiceSettings() {
        if (!released) aiCard.reloadVoiceSettings();
    }

    public void reloadAvatarStyle() {
        if (!released) aiCard.reloadAvatarStyle();
    }

    /** DEC-03: Hot-switches Cristal.Stage between RenderEffect live blur and 1/8 boxBlur snapshots. */
    public void reloadBlurMode() {
        if (released) return;
        boolean wantLive = Cristal.shouldUseLiveBlur(
            Build.VERSION.SDK_INT, HanThemeWorkshop.isCompatSnapshotBlurEnabled(getContext()));
        glassStage.setLiveBlur(wantLive);
    }

    /** Centralized single-path material hot-switch updating prefs, all Glass cards, and Dock. */
    public void applyGlassMaterial(boolean liquid) {
        HanLiquidGlass.setLiquidGlass(getContext(), liquid);
        reloadGlassMaterial();
    }

    /** Hot-switches every glass card & Dock between Liquid Glass and Matte Glass without restart. */
    public void reloadGlassMaterial() {
        if (released) return;
        glassStage.invalidateAllGlasses();
        applyPalette();
        invalidate();
    }

    public String blurStageInfo() {
        return glassStage != null ? glassStage.info() : "";
    }

    public void openWakeTestFromWizard() {
        if (!released) aiCard.openWakeTestDialog();
    }

    public void refreshWallpaperAfterPick() {
        if (released) return;
        mapBackdrop = false;
        SharedPreferences.Editor ed = HanPrefs.edit(getContext());
        if (ed != null) ed.putBoolean(PREF_MAP_BACKDROP, false).apply();
        syncBackdropVisibility();
        wallpaperView.setMode(HanWallpaperView.loadMode(getContext()));
        wallpaperView.refreshCustomImageIfActive();
        glassStage.invalidateBackdrop();
    }

    public void applyWallpaperMode(String mode) {
        if (released) return;
        HanWallpaperView.saveMode(getContext(), mode);
        mapBackdrop = false;
        SharedPreferences.Editor ed = HanPrefs.edit(getContext());
        if (ed != null) ed.putBoolean(PREF_MAP_BACKDROP, false).apply();
        syncBackdropVisibility();
        wallpaperView.setMode(mode);
        glassStage.invalidateBackdrop();
        Toast.makeText(getContext(), "已切换壁纸：" + HanWallpaperView.modeLabel(mode), Toast.LENGTH_SHORT).show();
    }

    public void updateClock(Date now) {
        if (now == null) now = new Date();
        SimpleDateFormat hm = new SimpleDateFormat("HH:mm", Locale.US);
        SimpleDateFormat md = new SimpleDateFormat("M月d日 E", Locale.CHINA);
        String hmStr = hm.format(now);
        String dlStr = md.format(now) + " · " + ChinaLunar.formatTodayBadge();
        lastDateLunarStr = dlStr;
        clockTv.setText(hmStr);
        stage.updateClockText(hmStr, dlStr);
    }

    public void updateWeather(Weather.Now wx) {
        this.lastWx = wx;
        if (wx == null) {
            wxTv.setText("24° 晴");
        } else {
            String unitSuffix = "F".equals(wx.unit) ? "°F" : "°";
            wxTv.setText(Math.round(wx.temp) + unitSuffix + " " + Weather.describeZh(wx.code));
        }
        stage.refreshTelemetryWidgets(lastSnap, safeLedger(), lastWx, null);
    }

    public void updateSpeedKmh(float kmh) {
        aiCard.setVehicleSpeedKmh(kmh);
    }

    public void updateTrack(String title, String artist, String source, Bitmap art, boolean playing, long posMs, long durMs) {
        musicCard.updateTrack(title, artist, source, art, playing, posMs, durMs);
    }

    public void updateLiveLyric(String line) {
        musicCard.updateLiveLyric(line);
    }

    public void updateProgress(long posMs, long durMs, boolean playing) {
        musicCard.updatePosition(posMs, durMs, playing);
    }

    public void updateNavHud(String arrow, String dist, String street, String eta, int speedLimit) {
        updateNavHudRich(null, arrow, dist, street, eta, speedLimit);
    }

    public void updateNavHudRich(ChinaCarNav.HudState rich, String arrow, String dist, String street, String eta, int speedLimit) {
        boolean nowNav = (street != null && street.trim().length() > 0)
            || (dist != null && dist.trim().length() > 0)
            || (eta != null && eta.trim().length() > 0)
            || (rich != null && rich.navigating);
        if (shouldExpandOnNavTransition(prevNavActive, nowNav)) {
            onNavigationStartedInternal();
        }
        prevNavActive = nowNav;
        mapCard.updateHudRich(rich, arrow, dist, street, eta, speedLimit);
        updateFloatingNavHud(rich, arrow, dist, street, eta, speedLimit, nowNav);
    }

    private void updateFloatingNavHud(ChinaCarNav.HudState rich, String arrow, String dist, String street,
                                      String eta, int speedLimit, boolean nowNav) {
        if (floatingNavHudWrap == null) return;
        if (nowNav) {
            String effArrow = (arrow != null && arrow.trim().length() > 0) ? arrow
                : (rich != null && rich.maneuverArrow != null ? rich.maneuverArrow : "");
            String effDist = (dist != null && dist.trim().length() > 0) ? dist
                : (rich != null && rich.segRemainDisM > 0
                    ? (rich.segRemainDisM >= 1000 ? String.format(Locale.US, "%.1f km", rich.segRemainDisM / 1000f) : (rich.segRemainDisM + " m"))
                    : "");
            String effStreet = (street != null && street.trim().length() > 0) ? street
                : (rich != null && rich.nextRoadName != null && rich.nextRoadName.trim().length() > 0
                    ? ("进入 " + rich.nextRoadName.trim())
                    : (rich != null && rich.curRoadName != null && rich.curRoadName.trim().length() > 0
                        ? rich.curRoadName.trim() : "高德导航中"));
            String effEta = (eta != null && eta.trim().length() > 0) ? eta
                : (rich != null && rich.etaText != null && rich.etaText.trim().length() > 0
                    ? rich.etaText.trim()
                    : (rich != null ? ChinaCarNav.formatRemainSummary(rich.routeRemainDisM, rich.routeRemainTimeS) : ""));
            int effLimit = speedLimit > 0 ? speedLimit
                : (rich != null && rich.limitedSpeedKmh > 0 ? rich.limitedSpeedKmh : 0);

            floatHudArrowIc.setIcon(HanMapCard.mapArrowKind(effArrow));
            floatHudDistTv.setText(effDist);
            floatHudDistTv.setVisibility(effDist.length() > 0 ? VISIBLE : GONE);
            floatHudStreetTv.setText(effStreet);
            floatHudEtaTv.setText(effEta);
            floatHudEtaTv.setVisibility(effEta.length() > 0 ? VISIBLE : GONE);
            if (effLimit > 0 && effLimit <= 200) {
                floatHudLimitTv.setText(String.valueOf(effLimit));
                floatHudLimitTv.setVisibility(VISIBLE);
            } else {
                floatHudLimitTv.setVisibility(GONE);
            }
        }
        syncFloatingNavHudVisibility();
    }

    public boolean isCenterNavFloatVisible() {
        return centerNavFloatView != null && centerNavFloatView.getVisibility() == VISIBLE;
    }

    public String getHostedCenterNavPkg() {
        return centerNavFloatView != null ? centerNavFloatView.getHostedPackage() : "";
    }

    /**
     * Shows any returning navigation app live inside HanSpace's center corridor as a 60fps
     * VirtualDisplay floating window (zero restart, full multitouch, draggable, below Dock/Sheets).
     */
    public boolean showCenterNavFloat(final String navPkg) {
        if (released || navPkg == null || navPkg.trim().length() == 0) return false;
        final String pkg = navPkg.trim();
        if (!HanAppWindowPolicy.isNavHomeFloatEnabled(getContext())) return false;
        if (!HanWindowBridge.isReady(getContext())) return false;
        if (pkg.equals(dismissedCenterNavPkg) && (System.currentTimeMillis() - dismissedCenterNavAtMs) < 12_000L) {
            return false;
        }
        dismissedCenterNavPkg = "";

        if (centerNavFloatView != null) {
            if (centerNavFloatView.isShowingPackage(pkg)) {
                centerNavFloatView.setVisibility(VISIBLE);
                centerNavFloatView.resumeSurface();
                syncFloatingNavHudVisibility();
                return true;
            }
            removeCenterNavFloatView(false);
        }

        android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
        int sw = getWidth() > 0 ? getWidth() : dm.widthPixels;
        int sh = getHeight() > 0 ? getHeight() : dm.heightPixels;
        int[] xywh = computeLiveCenterNavBounds(sw, sh);

        CockpitLayoutSpec curSpec = store.getCurrent();
        float radDp = (curSpec != null && curSpec.theme != null) ? curSpec.theme.cornerRadiusDp : 24f;
        float gAlpha = (curSpec != null && curSpec.theme != null) ? curSpec.theme.glassAlpha : 0.78f;

        centerNavFloatView = new HanFloatingAppView(getContext(), k, light, false, false, false,
            glassStage, radDp, gAlpha);
        centerNavFloatView.setHost(new HanFloatingAppView.Host() {
            public void onDragDelta(int dx, int dy) {
                if (centerNavFloatView == null || centerNavFloatLp == null) return;
                int maxX = Math.max(0, (getWidth() > 0 ? getWidth() : dm.widthPixels) - centerNavFloatLp.width);
                int maxY = Math.max(0, (getHeight() > 0 ? getHeight() : dm.heightPixels) - px(120));
                centerNavFloatLp.leftMargin = Math.max(0, Math.min(maxX, centerNavFloatLp.leftMargin + dx));
                centerNavFloatLp.topMargin = Math.max(px(48), Math.min(maxY, centerNavFloatLp.topMargin + dy));
                centerNavFloatView.setLayoutParams(centerNavFloatLp);
            }

            public void onResizeDelta(int dw, int dh) { }

            public void onMinimizeRequested() {
                closeCenterNavFloat(true);
            }

            public void onExpandToFullscreen(String expandedPkg, int displayId) {
                ui.post(new Runnable() {
                    public void run() {
                        removeCenterNavFloatView(false);
                        syncFloatingNavHudVisibility();
                    }
                });
            }

            public void onClosed(final String closedPkg, final boolean userDismissed) {
                ui.post(new Runnable() {
                    public void run() {
                        if (userDismissed && closedPkg != null) {
                            dismissedCenterNavPkg = closedPkg;
                            dismissedCenterNavAtMs = System.currentTimeMillis();
                        }
                        removeCenterNavFloatView(false);
                        syncFloatingNavHudVisibility();
                    }
                });
            }
        });

        centerNavFloatLp = new LayoutParams(xywh[2], xywh[3], Gravity.TOP | Gravity.LEFT);
        centerNavFloatLp.leftMargin = xywh[0];
        centerNavFloatLp.topMargin = xywh[1];
        centerNavHostLayer.addView(centerNavFloatView, centerNavFloatLp);
        centerNavFloatView.attachPackage(pkg, true);
        HanMotion.fadeSlideIn(centerNavFloatView, 12f);
        syncFloatingNavHudVisibility();
        return true;
    }

    /** Computes exact non-overlapping center corridor between measured left & right cockpit columns. */
    private int[] computeLiveCenterNavBounds(int sw, int sh) {
        int[] fallback = HanAppWindowPolicy.computeCenterNavBounds(sw, sh);
        if (stage == null || sw < sh) return fallback;
        int stLeft = stage.getLeft();
        int stTop = stage.getTop();
        int stRight = stage.getRight();
        int stBottom = stage.getBottom();
        if (stRight <= stLeft || stBottom <= stTop) return fallback;
        int leftColW = stage.getSideColumnWidthPx(true);
        int rightColW = stage.getSideColumnWidthPx(false);
        int gap = px(14);
        if (leftColW > 0 && rightColW > 0) {
            int cLeft = stLeft + leftColW + gap;
            int cRight = stRight - rightColW - gap;
            int cW = cRight - cLeft;
            int cH = stBottom - stTop;
            if (cW >= px(280) && cH >= px(260)) {
                return new int[]{cLeft, stTop, cW, cH};
            }
        }
        return new int[]{fallback[0], stTop, fallback[2], Math.max(px(260), stBottom - stTop)};
    }

    /** Called by HanAppLauncher when the user taps a nav app icon: seamlessly expands back to fullscreen. */
    public boolean releaseCenterNavIfHosting(String pkg) {
        if (centerNavFloatView != null && pkg != null && pkg.equals(centerNavFloatView.getHostedPackage())) {
            centerNavFloatView.expandToFullscreen();
            return true;
        }
        return false;
    }

    public void onHostResume() {
        if (centerNavFloatView != null && centerNavFloatView.getVisibility() == VISIBLE) {
            centerNavFloatView.resumeSurface();
        }
    }

    public void onHostStop() {
        if (centerNavFloatView != null) {
            centerNavFloatView.pauseSurface();
        }
    }

    public void closeCenterNavFloat(boolean userDismissed) {
        if (centerNavFloatView != null) {
            centerNavFloatView.closeAndRelease(userDismissed);
        } else {
            removeCenterNavFloatView(false);
        }
    }

    private void removeCenterNavFloatView(boolean releaseVd) {
        if (centerNavFloatView != null) {
            HanFloatingAppView v = centerNavFloatView;
            centerNavFloatView = null;
            centerNavFloatLp = null;
            if (releaseVd) {
                v.setHost(null);
                v.closeAndRelease(false);
            }
            centerNavHostLayer.removeView(v);
        }
    }

    private void syncFloatingNavHudVisibility() {
        if (floatingNavHudWrap == null) return;
        boolean showFloat = prevNavActive && !isCenterNavFloatVisible()
            && (mapCard == null || mapCard.getParent() == null);
        floatingNavHudWrap.setVisibility(showFloat ? VISIBLE : GONE);
    }

    public void refreshAll() {
        if (released) return;
        Context c = getContext();
        BydHal.Snapshot s = BydHal.readSnapshot(c);
        lastSnap = s;
        if (s != null) {
            boolean hasLive = s.hardwareDetected || s.demoMode || s.socPct != null;
            if (hasLive) {
                String gear = (s.gear != null && s.gear.trim().length() > 0) ? s.gear.trim() : "—";
                String soc = s.socPct != null ? s.socPct + "%" : "—%";
                String mode = (s.driveMode != null && s.driveMode.trim().length() > 0) ? s.driveMode.trim() : "";
                bydCapTv.setText((s.demoMode ? "演示 · " : "") + gear + " · " + soc);
                if (mode.length() > 0) {
                    evBadgeTv.setText(mode);
                    evBadgeTv.setVisibility(VISIBLE);
                } else {
                    evBadgeTv.setVisibility(GONE);
                }
            } else {
                bydCapTv.setText("汉 DM-i");
                evBadgeTv.setVisibility(GONE);
            }
            if (s.acTempLeftC != null) {
                int lTemp = s.acTempLeftC.intValue();
                if (lastAcLeftTemp != null && lastAcLeftTemp.intValue() != lTemp) {
                    HanMotion.animateNumberStep(acLeftValTv, lTemp + "°", lTemp - lastAcLeftTemp.intValue());
                } else {
                    acLeftValTv.setText(lTemp + "°");
                }
                lastAcLeftTemp = Integer.valueOf(lTemp);
            } else {
                lastAcLeftTemp = null;
                acLeftValTv.setText("—°");
            }
            Integer rightTempObj = s.acTempRightC != null ? s.acTempRightC : s.acTempLeftC;
            if (rightTempObj != null) {
                int rTemp = rightTempObj.intValue();
                if (lastAcRightTemp != null && lastAcRightTemp.intValue() != rTemp) {
                    HanMotion.animateNumberStep(acRightValTv, rTemp + "°", rTemp - lastAcRightTemp.intValue());
                } else {
                    acRightValTv.setText(rTemp + "°");
                }
                lastAcRightTemp = Integer.valueOf(rTemp);
            } else {
                lastAcRightTemp = null;
                acRightValTv.setText("—°");
            }
            aiCard.setVehicleSpeedKmh(s.speedKmh != null ? s.speedKmh.floatValue() : 0f);
            updateAdaptiveLayout(s);
        }
        int dotCol;
        if (BydHal.isDemoMode(c)) {
            dotCol = 0xFF38BDF8;
        } else if (BydAutoServiceClient.isConnected()) {
            dotCol = 0xFF2CE6B3;
        } else if (BydShizukuBridge.isReady(c)) {
            dotCol = 0xFF60A5FA;
        } else {
            dotCol = 0xFFFACC15;
        }
        GradientDrawable dotBg = new GradientDrawable();
        dotBg.setShape(GradientDrawable.OVAL);
        dotBg.setColor(dotCol);
        channelDot.setBackground(dotBg);

        StringBuilder feat = new StringBuilder();
        if (BydClusterHudBridge.isHudSyncEnabled(c)) feat.append("HUD");
        if (BydBlindSpotController.isEnabled(c)) {
            if (feat.length() > 0) feat.append("·");
            feat.append("盲区");
        }
        if (HanFloatingCapsuleService.isEnabled(c)) {
            if (feat.length() > 0) feat.append("·");
            String fm = HanFloatingCapsuleService.getDisplayMode(c);
            feat.append(HanFloatingCapsuleService.MODE_LYRICS_BAR.equals(fm) ? "悬浮词"
                : HanFloatingCapsuleService.MODE_ASSISTIVE_BALL.equals(fm) ? "小白点" : "胶囊");
        }
        boolean featNow = feat.length() > 0;
        if (featNow) {
            featCapTv.setText(feat.toString());
            if (!lastFeatVisible) {
                HanMotion.fadeSlideIn(featCapTv, -3f);
            } else {
                featCapTv.setVisibility(VISIBLE);
            }
        } else if (lastFeatVisible) {
            HanMotion.fadeSlideOut(featCapTv, -3f, null);
        } else {
            featCapTv.setVisibility(GONE);
        }
        lastFeatVisible = featNow;
        aiCard.refreshChannelPill();
        boolean dmOn = BydHal.isDemoMode(getContext());
        if (!dmOn) demoCycle = 0;
        else if (demoCycle == 0) demoCycle = 1;
        stage.refreshTelemetryWidgets(lastSnap, safeLedger(), lastWx, null);
    }

    private void updateAdaptiveLayout(BydHal.Snapshot s) {
        if (!autoDriveLayout || s == null) return;
        long now = System.currentTimeMillis();
        if (now < manualOverrideUntilMs) return;
        String gear = s.gear != null ? s.gear.trim().toUpperCase(Locale.US) : "P";
        float spd = s.speedKmh != null ? s.speedKmh.floatValue() : 0f;
        int nextState = lastDriveState;
        if ("D".equals(gear) || "R".equals(gear) || spd >= 5.0f) nextState = 1;
        else if ("P".equals(gear) || (spd < 2.0f && !"D".equals(gear) && !"R".equals(gear))) nextState = 0;
        if (nextState == -1 || nextState == lastDriveState) return;
        if (nextState == 0 && prevNavActive) return;
        lastDriveState = nextState;
        CockpitLayoutSpec target = CockpitLayoutSpec.resolveAdaptiveLayout(gear, spd,
            getContext().getSharedPreferences("launcher", Context.MODE_PRIVATE)
                .getString(CockpitLayoutSpec.PREF_DRIVING_PRESET, CockpitLayoutSpec.PRESET_DEFAULT));
        if (target != null && !target.presetId.equals(store.getCurrent().presetId)) {
            store.applyPreset(target.presetId);
        }
    }

    public void onSnapshot(BydHal.Snapshot s) {
        post(new Runnable() { public void run() { if (!released) refreshAll(); } });
    }

    public void onLayoutChanged(final CockpitLayoutSpec spec) {
        post(new Runnable() {
            public void run() {
                if (released) return;
                stage.render(spec);
                String savedWall = HanWallpaperView.loadMode(getContext());
                boolean hasUserWall = HanWallpaperView.hasUserSavedMode(getContext());
                boolean isPresetDefaultWall = CockpitLayoutSpec.PRESET_PARKED_LOUNGE.equals(spec.presetId)
                    || CockpitLayoutSpec.PRESET_CAR_STAGE.equals(spec.presetId);
                if (spec.theme != null && spec.theme.wallpaperMode != null && spec.theme.wallpaperMode.length() > 0) {
                    if (!hasUserWall) {
                        wallpaperView.setMode(spec.theme.wallpaperMode);
                    } else if (!HanWallpaperView.isCustomLocalMode(savedWall)
                            && !isPresetDefaultWall
                            && !spec.theme.wallpaperMode.equals(savedWall)) {
                        HanWallpaperView.saveMode(getContext(), spec.theme.wallpaperMode);
                        wallpaperView.setMode(spec.theme.wallpaperMode);
                    }
                }
                syncBackdropVisibility();
                syncFloatingNavHudVisibility();
                refreshAll();
                post(new Runnable() { public void run() { updateMapPads(); } });
            }
        });
    }

    public void release() {
        released = true;
        ui.removeCallbacksAndMessages(null);
        store.removeListener(this);
        BydHal.removeListener(this);
        DshGoCarBinder.setUiBridge(null);
        wallpaperView.release();
        aiCard.release();
    }

    public void openSettingsSheet(int initialTab) {
        HanSystemSheets.openSettingsSheet(getContext(), light, initialTab, buildSheetActions());
    }

    public void openAppCenterSheet() {
        HanSystemSheets.openAppCenter(getContext(), light);
    }

    public void openNavSheet() {
        HanSystemSheets.openNavSheet(getContext(), light, buildSheetActions());
    }

    public void openClimateSheet() {
        HanSystemSheets.openClimateSheet(getContext(), light, buildSheetActions());
    }

    private HanSystemSheets.Actions buildSheetActions() {
        return new HanSystemSheets.Actions() {
            public void onToggleMapBackdrop() { toggleMapBackdrop(); }
            public void onSelectPreset(String presetId) {
                if ("__UNDO__".equals(presetId)) {
                    if (!store.canUndo()) Toast.makeText(getContext(), "没有可撤销的历史布局", Toast.LENGTH_SHORT).show();
                    else {
                        manualOverrideUntilMs = System.currentTimeMillis() + MANUAL_OVERRIDE_GRACE_MS;
                        store.undo();
                    }
                    return;
                }
                manualOverrideUntilMs = System.currentTimeMillis() + MANUAL_OVERRIDE_GRACE_MS;
                if (CockpitLayoutSpec.PRESET_DEFAULT.equals(presetId)) {
                    mapBackdrop = true;
                    getContext().getSharedPreferences("launcher", Context.MODE_PRIVATE)
                        .edit().putBoolean(PREF_MAP_BACKDROP, true).apply();
                }
                store.applyPreset(presetId);
            }
            public void onToggleAutoDriveLayout() { toggleAutoDriveLayout(); }
            public void onSetAutoDriveLayout(boolean enabled) { setAutoDriveLayout(enabled); }
            public void onOpenAvatarMenu() { aiCard.openStyleMenu(); }
            public void onOpenWallpaperPicker() { openWallpaperPicker(); }
            public void onOpenSetupWizard() { if (host != null) host.onOpenSetupWizard(); }
            public void onCycleDemoMode() { cycleDemoMode(); }
            public void onOpenDshGoPanel() { if (host != null) host.onOpenDshGoPanel(); }
            public void onOpenBydCockpit() { if (host != null) host.onOpenBydCockpit(); }
            public void onReturnFactoryHome() { if (host != null) host.onReturnFactoryHome(); }
            public void onRefreshTelemetry() { refreshAll(); }
            public void onReloadVoiceSettings() { aiCard.reloadVoiceSettings(); }
            public void onOpenWakeCustomizer() { aiCard.openWakeCustomizerDialog(); }
            public void onRunInternalSearch(String query) { if (host != null) host.onRunInternalSearch(query); }
            public void onOpenCardStudio() { openCardStudio(); }
            public void onOpenToolbox() { openToolbox(); }
            public void onToggleCompatSnapshotBlur(boolean compatOn) {
                HanThemeWorkshop.setCompatSnapshotBlurEnabled(getContext(), compatOn);
                reloadBlurMode();
            }
            public void onGlassMaterialChanged(boolean liquid) {
                applyGlassMaterial(liquid);
            }
        };
    }

    private HanCardStudioSheet.StudioHost buildStudioHost() {
        return new HanCardStudioSheet.StudioHost() {
            public void onSelectMapBackdrop(boolean mapOn) {
                selectMapBackdropInternal(mapOn);
            }
            public void onApplyWallpaperMode(String mode) { applyWallpaperMode(mode); }
            public void onPickCustomWallpaperImage() { if (host != null) host.onPickCustomWallpaperImage(); }
            public void onPickCustomWallpaperVideo() { if (host != null) host.onPickCustomWallpaperVideo(); }
            public void onApplyThemePack(HanThemeWorkshop.ThemePack pack) { applyThemePack(pack); }
            public void onPerfModeChanged(String perfMode) { reloadPerfMode(); }
            public void onCompatBlurChanged(boolean compatOn) {
                HanThemeWorkshop.setCompatSnapshotBlurEnabled(getContext(), compatOn);
                reloadBlurMode();
            }
            public void onGlassMaterialChanged(boolean liquid) {
                applyGlassMaterial(liquid);
            }
            public void onRefreshAll() { refreshAll(); }
        };
    }

    public void openCardStudio() {
        HanCardStudioSheet.openCardStudio(getContext(), light, buildStudioHost());
    }

    public void openToolbox() {
        HanCardStudioSheet.openToolboxSheet(getContext(), light, buildStudioHost());
    }

    private void openControlCenter() {
        String demoLabel = demoCycle == 0 ? "演示模式：关"
            : demoCycle == 1 ? "演示：驻车 P 挡"
            : "演示：行车 D 48";
        HanSystemSheets.openControlCenter(getContext(), light, isMapBackdropActive(), autoDriveLayout, demoLabel, buildSheetActions());
    }

    private void selectMapBackdropInternal(boolean mapOn) {
        mapBackdrop = mapOn;
        getContext().getSharedPreferences("launcher", Context.MODE_PRIVATE)
            .edit().putBoolean(PREF_MAP_BACKDROP, mapOn).apply();
        if (mapOn) {
            manualOverrideUntilMs = System.currentTimeMillis() + MANUAL_OVERRIDE_GRACE_MS;
            if (!isMapBackdropActive()) {
                store.applyPreset(CockpitLayoutSpec.PRESET_DEFAULT);
            }
        }
        syncBackdropVisibility();
        syncFloatingNavHudVisibility();
    }

    private void toggleMapBackdrop() {
        boolean next = !isMapBackdropActive();
        selectMapBackdropInternal(next);
        Toast.makeText(getContext(), next ? "已切换为全屏高德地图背景" : "已切换为动态壁纸背景", Toast.LENGTH_SHORT).show();
    }

    private void toggleAutoDriveLayout() {
        setAutoDriveLayout(!autoDriveLayout);
    }

    private void setAutoDriveLayout(boolean enabled) {
        if (autoDriveLayout == enabled) return;
        autoDriveLayout = enabled;
        manualOverrideUntilMs = 0L;
        lastDriveState = -1;
        SharedPreferences.Editor ed = HanPrefs.edit(getContext());
        if (ed != null) ed.putBoolean(DshGoProviders.PREF_AUTO_DRIVE_LAYOUT, autoDriveLayout).apply();
        Toast.makeText(getContext(), autoDriveLayout ? "已开启根据挡位自动切换布局" : "已切换为手动固定布局", Toast.LENGTH_SHORT).show();
        refreshAll();
    }

    private void cycleDemoMode() {
        demoCycle = (demoCycle + 1) % 3;
        if (demoCycle == 0) {
            BydHal.setDemoMode(getContext(), false);
            Toast.makeText(getContext(), "已关闭仿真模式", Toast.LENGTH_SHORT).show();
            if (host != null) host.onDemoModeToggled(false);
        } else if (demoCycle == 1) {
            BydHal.setDemoMode(getContext(), true);
            BydHal.setDemoGearForTest(getContext(), "P");
            BydTripLedger.getInstance(getContext()).seedDemoHistoryIfEmpty(BydHanDmiProfile.getSavedTrim(getContext()), System.currentTimeMillis());
            if (!musicCard.isDemoActive()) musicCard.startDemoPreview();
            manualOverrideUntilMs = 0L;
            Toast.makeText(getContext(), "驻车仿真（P 挡 0 km/h）", Toast.LENGTH_SHORT).show();
            if (host != null) host.onDemoModeToggled(true);
        } else {
            BydHal.setDemoMode(getContext(), true);
            BydHal.setDemoGearForTest(getContext(), "D");
            manualOverrideUntilMs = 0L;
            Toast.makeText(getContext(), "行车仿真（D 挡 48 km/h）", Toast.LENGTH_SHORT).show();
            if (host != null) host.onDemoModeToggled(true);
        }
        refreshAll();
    }

    private void openAcQuickSheet() {
        openClimateSheet();
    }

    private void stepAcTemp(int zone, int delta) {
        int cur = zone == 2
            ? (lastSnap != null && lastSnap.acTempRightC != null ? lastSnap.acTempRightC.intValue() : 23)
            : (lastSnap != null && lastSnap.acTempLeftC != null ? lastSnap.acTempLeftC.intValue() : 22);
        int next = Math.max(17, Math.min(32, cur + delta));
        BydHal.OpResult r = BydHal.setAcTemp(getContext(), zone, next);
        if (r != null && !r.ok) {
            HanMotion.shakeError(zone == 2 ? acRightValTv : acLeftValTv);
            Toast.makeText(getContext(), r.message, Toast.LENGTH_SHORT).show();
        }
        refreshAll();
    }

    public void openWallpaperPicker() {
        HanCardStudioSheet.openWallpaperAndThemeSheet(getContext(), light, isMapBackdropActive(), buildStudioHost());
    }

    private void showPresetMenu() {
        HanSystemSheets.openPresetSheet(getContext(), light, buildSheetActions());
    }

    private void applyAmbientColor(int color) {
        this.ambientColor = color | 0xFF000000;
        wallpaperView.setAmbientColor(this.ambientColor);
        musicCard.setAccentColor(this.ambientColor);
    }

    private void applyPalette() {
        setBackgroundColor(HanSpace.base(light));
        int primary = HanSpace.textPrimary(light);
        clockTv.setTextColor(primary);
        wxTv.setTextColor(primary);
        featCapTv.setTextColor(primary);
        featCapTv.setBackground(round(HanSpace.blendAlpha(accent, light ? 0.20f : 0.30f), 12, HanSpace.glassRim(light)));
        bydCapTv.setTextColor(primary);
        bydCapWrap.setBackground(round(light ? 0xCCF2F7FF : 0x8A17273C, 13, HanSpace.glassRim(light)));
        evBadgeTv.setTextColor(light ? 0xFFFFFFFF : 0xFF102038);
        evBadgeTv.setBackground(round(light ? 0xFF102247 : 0xE6F2F8FF, 4, 0));
        moreBtn.setBackground(null);
        moreIc.setColor(primary);
        if (dockWrap instanceof Cristal.Glass) {
            ((Cristal.Glass) dockWrap).setVeil(HanSpace.dockVeil(light));
        }
        if (floatingNavHudWrap instanceof Cristal.Glass) {
            ((Cristal.Glass) floatingNavHudWrap).setVeil(HanSpace.dockVeil(light));
        }
        if (floatHudArrowIc != null) floatHudArrowIc.setColor(light ? 0xFF0D6E52 : 0xFF38F2C4);
        if (floatHudDistTv != null) floatHudDistTv.setTextColor(primary);
        if (floatHudStreetTv != null) floatHudStreetTv.setTextColor(primary);
        if (floatHudEtaTv != null) floatHudEtaTv.setTextColor(HanSpace.textSecondary(light));
        acLeftValTv.setTextColor(primary);
        acRightValTv.setTextColor(primary);
        int iconCol = light ? 0xFF122342 : 0xEBF0F7FF;
        for (int i = 0; i < dockIcons.length; i++) if (dockIcons[i] != null) dockIcons[i].setColor(iconCol);
        if (acChevrons[0] != null) acChevrons[0].setColor(HanSpace.AC_COOL);
        if (acChevrons[1] != null) acChevrons[1].setColor(HanSpace.AC_WARM);
        if (acChevrons[2] != null) acChevrons[2].setColor(HanSpace.AC_COOL);
        if (acChevrons[3] != null) acChevrons[3].setColor(HanSpace.AC_WARM);
        atmosphereScrim.setLightMode(light);
        wallpaperView.setLightMode(light);
    }

    private void addDockIconItem(LinearLayout parent, int slot, HanDockIcons.IconKind kind, String contentDesc,
                                 int leftMarginDp, OnClickListener click, OnLongClickListener longClick) {
        FrameLayout cell = new FrameLayout(getContext());
        cell.setContentDescription(contentDesc);
        HanDockIcons.IconView iv = new HanDockIcons.IconView(getContext(), kind, light ? 0xFF122342 : 0xEBF0F7FF);
        iv.setStrokeDp(1.65f);
        cell.addView(iv, new LayoutParams(px(21), px(21), Gravity.CENTER));
        cell.setOnClickListener(click);
        if (longClick != null) cell.setOnLongClickListener(longClick);
        HanMotion.attachPressFeedback(cell);
        dockIcons[slot] = iv;
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(px(44), px(46));
        if (leftMarginDp > 0) lp.leftMargin = px(leftMarginDp);
        parent.addView(cell, lp);
    }

    private HanDockIcons.IconView addAcArrow(LinearLayout parent, HanDockIcons.IconKind kind, int color, OnClickListener click) {
        FrameLayout box = new FrameLayout(getContext());
        HanDockIcons.IconView iv = new HanDockIcons.IconView(getContext(), kind, color);
        iv.setStrokeDp(1.9f);
        box.addView(iv, new LayoutParams(px(15), px(15), Gravity.CENTER));
        box.setOnClickListener(click);
        HanMotion.attachPressFeedback(box);
        parent.addView(box, new LinearLayout.LayoutParams(px(34), px(48)));
        return iv;
    }

    private void addDivider(LinearLayout parent) {
        View d = new View(getContext());
        d.setBackgroundColor(light ? 0x26102247 : 0x2EB8DCFF);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Math.max(1, px(1)), px(24));
        lp.leftMargin = px(10);
        lp.rightMargin = px(10);
        parent.addView(d, lp);
    }

    private JSONObject safeLedger() {
        try {
            return BydTripLedger.getInstance(getContext()).toSummaryJson(lastSnap);
        } catch (Throwable ignored) {
            return null;
        }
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

    private int px(float dp) { return Math.round(dp * k); }
}
