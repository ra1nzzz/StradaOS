package com.stradaos.hanspace;

import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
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
    }

    private static final long MANUAL_OVERRIDE_GRACE_MS = 90_000L;
    private static final long MAP_EXPLORE_IDLE_EXPAND_MS = 15_000L;
    private static final String PREF_MAP_BACKDROP = "hanspace_map_backdrop";

    private static final String[] PRESET_LABELS = {
        "基础三栏（方案 A · 默认）", "驻车休憩（壁纸+大肥鱼）", "导航优先", "大肥鱼伴驾", "音乐剧场", "极客三电", "撤销上一步"
    };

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
    private View liveMapRef;

    private final LinearLayout topBar;
    private final TextView clockTv;
    private final TextView dateLunarTv;
    private final TextView wxTv;
    private final TextView channelCapTv;
    private final TextView bydCapTv;
    private final TextView featCapTv;
    private final FrameLayout moreBtn;
    private final HanDockIcons.IconView moreIc;

    private final HanAiPilotCard aiCard;
    private final HanMapCard mapCard;
    private final HanMusicLyricsView musicCard;
    private final CockpitLayoutEngine stage;

    private final FrameLayout dockWrap;
    private final LinearLayout dockRow;
    private final TextView acLeftValTv;
    private final TextView acRightValTv;
    private final HanDockIcons.VoiceOrbView voiceOrb;
    private final HanDockIcons.IconView[] dockIcons = new HanDockIcons.IconView[6];
    private final TextView[] dockLabels = new TextView[6];
    private final HanDockIcons.IconView[] acChevrons = new HanDockIcons.IconView[4];

    private BydHal.Snapshot lastSnap;
    private Weather.Now lastWx;
    private final CockpitLayoutSpec.LayoutStore store;
    private boolean released = false;

    private final Runnable idleExpandTask = new Runnable() {
        public void run() {
            if (released || !exploringMap) return;
            exploringMap = false;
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
        this.accent = (accent & 0x00FFFFFF) != 0 ? (accent | 0xFF000000) : HanSpace.SAPPHIRE;
        this.store = CockpitLayoutSpec.LayoutStore.getInstance();
        setBackgroundColor(HanSpace.base(light));
        setClipChildren(false);

        final SharedPreferences sp = c.getSharedPreferences("launcher", Context.MODE_PRIVATE);
        this.autoDriveLayout = sp.getBoolean(DshGoProviders.PREF_AUTO_DRIVE_LAYOUT, false);
        this.mapBackdrop = sp.getBoolean(PREF_MAP_BACKDROP, true);
        this.demoCycle = BydHal.isDemoMode() ? 1 : 0;
        store.attachPersist(new CockpitLayoutSpec.LayoutStore.Persist() {
            public String load(String key) { return sp.getString(key, null); }
            public void save(String key, String value) { sp.edit().putString(key, value).apply(); }
        });
        store.loadFromPersist();

        // ── Layer 0: Full-bleed Live Blurred Glass Stage (Wallpaper + Map) ──
        boolean liveBlur = Build.VERSION.SDK_INT >= 31 && sp.getBoolean("cr_live", true);
        glassStage = new Cristal.Stage(c, k, liveBlur, HanSpace.base(light));
        addView(glassStage, new LayoutParams(-1, -1));

        wallpaperView = new HanWallpaperView(c);
        wallpaperView.setLightMode(light);
        wallpaperView.setAmbientColor(ambientColor);
        glassStage.addView(wallpaperView, new LayoutParams(-1, -1));

        // ── Layer 1: Clean 44dp Floating Status Bar ──
        topBar = new LinearLayout(c);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setPadding(px(18), 0, px(18), 0);
        topBar.setBackgroundColor(0x00000000);
        topBar.setClickable(false);

        clockTv = tv("21:38", 20, HanSpace.textPrimary(light), true);
        clockTv.setShadowLayer(px(4), 0f, px(1), light ? 0x55FFFFFF : 0xAA000000);
        topBar.addView(clockTv);

        dateLunarTv = tv("", 11, HanSpace.textSecondary(light), false);
        dateLunarTv.setSingleLine(true);
        dateLunarTv.setEllipsize(TextUtils.TruncateAt.END);
        dateLunarTv.setShadowLayer(px(3), 0f, px(1), light ? 0x55FFFFFF : 0x88000000);
        LinearLayout.LayoutParams dLp = new LinearLayout.LayoutParams(-2, -2);
        dLp.leftMargin = px(10);
        topBar.addView(dateLunarTv, dLp);

        topBar.addView(new View(c), new LinearLayout.LayoutParams(0, 1, 1f));

        wxTv = tv("24° 晴", 11.5f, HanSpace.textPrimary(light), true);
        wxTv.setShadowLayer(px(4), 0f, px(1), light ? 0x55FFFFFF : 0xAA000000);
        wxTv.setPadding(px(6), 0, px(8), 0);
        topBar.addView(wxTv);

        channelCapTv = tv("🟡 只读", 10.5f, HanSpace.textPrimary(light), true);
        channelCapTv.setSingleLine(true);
        channelCapTv.setGravity(Gravity.CENTER);
        channelCapTv.setPadding(px(10), 0, px(10), 0);
        channelCapTv.setOnClickListener(new OnClickListener() {
            public void onClick(View v) { openSettingsSheet(0); }
        });
        LinearLayout.LayoutParams ccLp = new LinearLayout.LayoutParams(-2, px(28));
        ccLp.rightMargin = px(6);
        topBar.addView(channelCapTv, ccLp);

        featCapTv = tv("", 10f, HanSpace.textPrimary(light), true);
        featCapTv.setSingleLine(true);
        featCapTv.setGravity(Gravity.CENTER);
        featCapTv.setPadding(px(9), 0, px(9), 0);
        featCapTv.setVisibility(GONE);
        featCapTv.setOnClickListener(new OnClickListener() {
            public void onClick(View v) { openSettingsSheet(2); }
        });
        LinearLayout.LayoutParams fcLp = new LinearLayout.LayoutParams(-2, px(28));
        fcLp.rightMargin = px(6);
        topBar.addView(featCapTv, fcLp);

        bydCapTv = tv("P · —% EV", 11, HanSpace.textPrimary(light), true);
        bydCapTv.setSingleLine(true);
        bydCapTv.setGravity(Gravity.CENTER);
        bydCapTv.setPadding(px(12), 0, px(12), 0);
        bydCapTv.setOnClickListener(new OnClickListener() {
            public void onClick(View v) { if (host != null) host.onOpenBydCockpit(); }
        });
        topBar.addView(bydCapTv, new LinearLayout.LayoutParams(-2, px(28)));

        moreBtn = new FrameLayout(c);
        moreIc = new HanDockIcons.IconView(c, HanDockIcons.IconKind.MORE, HanSpace.textPrimary(light));
        moreIc.setStrokeDp(2.0f);
        moreBtn.addView(moreIc, new LayoutParams(px(18), px(18), Gravity.CENTER));
        moreBtn.setOnClickListener(new OnClickListener() {
            public void onClick(View v) { openControlCenter(); }
        });
        LinearLayout.LayoutParams mLp = new LinearLayout.LayoutParams(px(34), px(30));
        mLp.leftMargin = px(6);
        topBar.addView(moreBtn, mLp);

        LayoutParams tbLp = new LayoutParams(-1, px(44), Gravity.TOP);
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

        musicCard = new HanMusicLyricsView(c);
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
        stLp.setMargins(px(18), px(54), px(18), px(84));
        addView(stage, stLp);

        // ── Layer 3: Centered Floating Capsule Bottom Dock (64dp, 32dp radius Cristal.Glass) ──
        dockWrap = new Cristal.Glass(c, k, 32f, light, HanSpace.glassVeil(light), glassStage);
        dockWrap.setClickable(true);
        dockRow = new LinearLayout(c);
        dockRow.setOrientation(LinearLayout.HORIZONTAL);
        dockRow.setGravity(Gravity.CENTER_VERTICAL);
        dockRow.setPadding(px(14), 0, px(14), 0);

        // Left AC zone stepper (< 22° >)
        acChevrons[0] = addAcArrow(dockRow, HanDockIcons.IconKind.CHEVRON_L, new OnClickListener() {
            public void onClick(View v) { stepAcTemp(1, -1); }
        });
        acLeftValTv = tv("22°", 15, HanSpace.textPrimary(light), true);
        acLeftValTv.setGravity(Gravity.CENTER);
        acLeftValTv.setOnClickListener(new OnClickListener() {
            public void onClick(View v) { openClimateSheet(); }
        });
        dockRow.addView(acLeftValTv, new LinearLayout.LayoutParams(px(38), px(48)));
        acChevrons[1] = addAcArrow(dockRow, HanDockIcons.IconKind.CHEVRON_R, new OnClickListener() {
            public void onClick(View v) { stepAcTemp(1, 1); }
        });

        addDivider(dockRow);

        // Left 3 labeled dock items (主页 / 导航 / 车控)
        addLabeledDockItem(dockRow, 0, HanDockIcons.IconKind.HOME, "主页", 0, new OnClickListener() {
            public void onClick(View v) { onMapExploreChanged(false); }
        }, null);
        addLabeledDockItem(dockRow, 1, HanDockIcons.IconKind.NAV, "导航", 2, new OnClickListener() {
            public void onClick(View v) { openNavSheet(); }
        }, new OnLongClickListener() {
            public boolean onLongClick(View v) { onMapExploreChanged(!exploringMap); return true; }
        });
        addLabeledDockItem(dockRow, 2, HanDockIcons.IconKind.CAR, "车控", 2, new OnClickListener() {
            public void onClick(View v) { if (host != null) host.onOpenBydCockpit(); }
        }, new OnLongClickListener() {
            public boolean onLongClick(View v) { BydCarActions.open360Panorama(getContext()); return true; }
        });

        // Center Hero: 48dp animated sapphire-cyan VoiceOrbView
        voiceOrb = new HanDockIcons.VoiceOrbView(c);
        voiceOrb.setAccentColor(this.accent);
        voiceOrb.setOnClickListener(new OnClickListener() {
            public void onClick(View v) { aiCard.toggleVoice(); }
        });
        voiceOrb.setOnLongClickListener(new OnLongClickListener() {
            public boolean onLongClick(View v) { aiCard.openWakeCustomizerDialog(); return true; }
        });
        LinearLayout.LayoutParams orbLp = new LinearLayout.LayoutParams(px(48), px(48));
        orbLp.leftMargin = px(10);
        orbLp.rightMargin = px(10);
        dockRow.addView(voiceOrb, orbLp);

        // Right 3 labeled dock items (自动化 / 应用 / 设置)
        addLabeledDockItem(dockRow, 3, HanDockIcons.IconKind.BOLT, "自动化", 0, new OnClickListener() {
            public void onClick(View v) { openSettingsSheet(3); }
        }, null);
        addLabeledDockItem(dockRow, 4, HanDockIcons.IconKind.APPS, "应用", 2, new OnClickListener() {
            public void onClick(View v) { openAppCenterSheet(); }
        }, null);
        addLabeledDockItem(dockRow, 5, HanDockIcons.IconKind.SETTINGS, "设置", 2, new OnClickListener() {
            public void onClick(View v) { openSettingsSheet(0); }
        }, new OnLongClickListener() {
            public boolean onLongClick(View v) { if (host != null) host.onOpenSetupWizard(); return true; }
        });

        addDivider(dockRow);

        // Right AC zone stepper (< 23° >)
        acChevrons[2] = addAcArrow(dockRow, HanDockIcons.IconKind.CHEVRON_L, new OnClickListener() {
            public void onClick(View v) { stepAcTemp(2, -1); }
        });
        acRightValTv = tv("23°", 15, HanSpace.textPrimary(light), true);
        acRightValTv.setGravity(Gravity.CENTER);
        acRightValTv.setOnClickListener(new OnClickListener() {
            public void onClick(View v) { openClimateSheet(); }
        });
        dockRow.addView(acRightValTv, new LinearLayout.LayoutParams(px(38), px(48)));
        acChevrons[3] = addAcArrow(dockRow, HanDockIcons.IconKind.CHEVRON_R, new OnClickListener() {
            public void onClick(View v) { stepAcTemp(2, 1); }
        });

        dockWrap.addView(dockRow, new LayoutParams(-2, -1, Gravity.CENTER));
        LayoutParams dkLp = new LayoutParams(-2, px(64), Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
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

    private void syncBackdropVisibility() {
        boolean isLounge = CockpitLayoutSpec.PRESET_PARKED_LOUNGE.equals(store.getCurrent().presetId);
        boolean showMap = mapBackdrop && liveMapRef != null && !isLounge;
        if (liveMapRef != null) {
            liveMapRef.setVisibility(showMap ? VISIBLE : GONE);
        }
        wallpaperView.setVisibility(showMap ? GONE : VISIBLE);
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

    public void openWakeTestFromWizard() {
        if (!released) aiCard.openWakeTestDialog();
    }

    public void refreshWallpaperAfterPick() {
        if (released) return;
        wallpaperView.setMode(HanWallpaperView.loadMode(getContext()));
        wallpaperView.refreshCustomImageIfActive();
        mapBackdrop = false;
        getContext().getSharedPreferences("launcher", Context.MODE_PRIVATE)
            .edit().putBoolean(PREF_MAP_BACKDROP, false).apply();
        syncBackdropVisibility();
    }

    public void applyWallpaperMode(String mode) {
        if (released) return;
        HanWallpaperView.saveMode(getContext(), mode);
        wallpaperView.setMode(mode);
        mapBackdrop = false;
        getContext().getSharedPreferences("launcher", Context.MODE_PRIVATE)
            .edit().putBoolean(PREF_MAP_BACKDROP, false).apply();
        syncBackdropVisibility();
        Toast.makeText(getContext(), "已切换壁纸：" + HanWallpaperView.modeLabel(mode), Toast.LENGTH_SHORT).show();
    }

    public void updateClock(Date now) {
        if (now == null) now = new Date();
        SimpleDateFormat hm = new SimpleDateFormat("HH:mm", Locale.US);
        SimpleDateFormat md = new SimpleDateFormat("M月d日 E", Locale.CHINA);
        String hmStr = hm.format(now);
        String dlStr = md.format(now) + " · " + ChinaLunar.formatTodayBadge();
        clockTv.setText(hmStr);
        dateLunarTv.setText(dlStr);
        stage.updateClockText(hmStr, dlStr);
    }

    public void updateWeather(Weather.Now wx) {
        this.lastWx = wx;
        if (wx == null) {
            wxTv.setText("24° 晴");
        } else {
            String unit = wx.unit != null ? wx.unit : "C";
            wxTv.setText(Math.round(wx.temp) + "°" + unit + " " + Weather.describe(wx.code));
        }
        stage.refreshTelemetryWidgets(lastSnap, safeLedger(), lastWx, null);
    }

    public void updateSpeedKmh(float kmh) {
        aiCard.setVehicleSpeedKmh(kmh);
    }

    public void updateTrack(String title, String artist, String source, Bitmap art, boolean playing, long posMs, long durMs) {
        musicCard.updateTrack(title, artist, source, art, playing, posMs, durMs);
    }

    public void updateProgress(long posMs, long durMs, boolean playing) {
        musicCard.updatePosition(posMs, durMs, playing);
    }

    public void updateNavHud(String arrow, String dist, String street, String eta, int speedLimit) {
        boolean nowNav = (street != null && street.trim().length() > 0)
            || (dist != null && dist.trim().length() > 0)
            || (eta != null && eta.trim().length() > 0);
        if (shouldExpandOnNavTransition(prevNavActive, nowNav)) {
            onNavigationStartedInternal();
        }
        prevNavActive = nowNav;
        mapCard.updateHud(arrow, dist, street, eta, speedLimit);
    }

    public void refreshAll() {
        if (released) return;
        Context c = getContext();
        BydHal.Snapshot s = BydHal.readSnapshot(c);
        lastSnap = s;
        if (s != null) {
            String gear = s.gear != null ? s.gear : "P";
            String soc = s.socPct != null ? s.socPct + "%" : "—%";
            String mode = s.driveMode != null && s.driveMode.length() > 0 ? s.driveMode : "EV";
            String rangeSuffix = "";
            if (s.evRangeKm != null && s.evRangeKm.intValue() > 0) {
                rangeSuffix = " · " + s.evRangeKm + "km";
            } else if (s.fuelRangeKm != null && s.fuelRangeKm.intValue() > 0) {
                rangeSuffix = " · 油" + s.fuelRangeKm + "km";
            }
            bydCapTv.setText(gear + " · " + soc + " " + mode + rangeSuffix);
            int lTemp = s.acTempLeftC != null ? s.acTempLeftC.intValue() : 22;
            int rTemp = s.acTempRightC != null ? s.acTempRightC.intValue() : lTemp;
            acLeftValTv.setText(lTemp + "°");
            acRightValTv.setText(rTemp + "°");
            aiCard.setVehicleSpeedKmh(s.speedKmh != null ? s.speedKmh.floatValue() : 0f);
            updateAdaptiveLayout(s);
        }
        if (BydHal.isDemoMode(c)) {
            channelCapTv.setText("🧪 演示");
        } else if (BydAutoServiceClient.isConnected()) {
            channelCapTv.setText("🟢 直连");
        } else if (BydShizukuBridge.isReady(c)) {
            channelCapTv.setText("🔵 已授权");
        } else {
            channelCapTv.setText("🟡 只读");
        }
        StringBuilder feat = new StringBuilder();
        if (BydClusterHudBridge.isHudSyncEnabled(c)) feat.append("HUD");
        if (BydBlindSpotController.isEnabled(c)) {
            if (feat.length() > 0) feat.append("·");
            feat.append("盲区");
        }
        if (HanFloatingCapsuleService.isEnabled(c)) {
            if (feat.length() > 0) feat.append("·");
            feat.append("胶囊");
        }
        if (feat.length() > 0) {
            featCapTv.setText(feat.toString());
            featCapTv.setVisibility(VISIBLE);
        } else {
            featCapTv.setVisibility(GONE);
        }
        aiCard.refreshChannelPill();
        if (!BydHal.isDemoMode()) demoCycle = 0;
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
                if (spec.theme != null && spec.theme.wallpaperMode != null && spec.theme.wallpaperMode.length() > 0) {
                    wallpaperView.setMode(spec.theme.wallpaperMode);
                }
                syncBackdropVisibility();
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
        };
    }

    private void openControlCenter() {
        String demoLabel = demoCycle == 0 ? "演示模式：关"
            : demoCycle == 1 ? "演示：驻车 P 挡"
            : "演示：行车 D 48";
        HanSystemSheets.openControlCenter(getContext(), light, mapBackdrop, autoDriveLayout, demoLabel, buildSheetActions());
    }

    private void toggleMapBackdrop() {
        mapBackdrop = !mapBackdrop;
        getContext().getSharedPreferences("launcher", Context.MODE_PRIVATE)
            .edit().putBoolean(PREF_MAP_BACKDROP, mapBackdrop).apply();
        syncBackdropVisibility();
        Toast.makeText(getContext(), mapBackdrop ? "已切换为全屏高德地图背景" : "已切换为动态壁纸背景", Toast.LENGTH_SHORT).show();
    }

    private void toggleAutoDriveLayout() {
        autoDriveLayout = !autoDriveLayout;
        manualOverrideUntilMs = 0L;
        lastDriveState = -1;
        getContext().getSharedPreferences("launcher", Context.MODE_PRIVATE)
            .edit().putBoolean(DshGoProviders.PREF_AUTO_DRIVE_LAYOUT, autoDriveLayout).apply();
        Toast.makeText(getContext(), autoDriveLayout ? "已开启驾驶态自适应布局" : "已切换为手动固定布局", Toast.LENGTH_SHORT).show();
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
            Toast.makeText(getContext(), r.message, Toast.LENGTH_LONG).show();
        }
        refreshAll();
    }

    public void openWallpaperPicker() {
        final int liveCount = 4;
        final int mirageCount = Mirage.WALLS.length;
        final String[] labels = new String[liveCount + mirageCount + 3];
        final String[] modes = new String[liveCount + mirageCount + 3];
        labels[0] = "🗺 全屏高德实时地图（方案 A 默认）"; modes[0] = "__MAP__";
        labels[1] = "🌊 深海鲸光极光（动态 60fps）"; modes[1] = HanWallpaperView.MODE_LIVE_OCEAN;
        labels[2] = "✨ 星海流光粒子（动态 60fps）"; modes[2] = HanWallpaperView.MODE_LIVE_STARLIGHT;
        labels[3] = "🌃 雨夜霓虹倒影（动态 60fps）"; modes[3] = HanWallpaperView.MODE_LIVE_RAIN_NEON;
        labels[4] = "🌅 晨曦流云（动态 60fps）"; modes[4] = HanWallpaperView.MODE_LIVE_DAWN;
        for (int i = 0; i < mirageCount; i++) {
            labels[5 + i] = "🖼 高清壁纸 · " + Mirage.WALL_NAMES[i];
            modes[5 + i] = "mirage:" + Mirage.WALLS[i];
        }
        labels[5 + mirageCount] = "📷 选本地图片（自定义壁纸）"; modes[5 + mirageCount] = "__PICK_IMAGE__";
        labels[6 + mirageCount] = "🎬 选本地视频壁纸（静音循环）"; modes[6 + mirageCount] = "__PICK_VIDEO__";

        new AlertDialog.Builder(getContext())
            .setTitle("选择背景与动态壁纸")
            .setItems(labels, new DialogInterface.OnClickListener() {
                public void onClick(DialogInterface d, int which) {
                    String m = modes[which];
                    if ("__MAP__".equals(m)) {
                        mapBackdrop = true;
                        getContext().getSharedPreferences("launcher", Context.MODE_PRIVATE)
                            .edit().putBoolean(PREF_MAP_BACKDROP, true).apply();
                        syncBackdropVisibility();
                    } else if ("__PICK_IMAGE__".equals(m)) {
                        if (host != null) host.onPickCustomWallpaperImage();
                    } else if ("__PICK_VIDEO__".equals(m)) {
                        if (host != null) host.onPickCustomWallpaperVideo();
                    } else {
                        applyWallpaperMode(m);
                    }
                }
            })
            .setNegativeButton("取消", null)
            .show();
    }

    private void showPresetMenu() {
        HanSystemSheets.openPresetSheet(getContext(), light, buildSheetActions());
    }

    private void applyAmbientColor(int color) {
        this.ambientColor = color | 0xFF000000;
        wallpaperView.setAmbientColor(this.ambientColor);
        aiCard.setAmbientAccent(this.ambientColor);
        mapCard.setAccentColor(this.ambientColor);
        musicCard.setAccentColor(this.ambientColor);
        voiceOrb.setAccentColor(this.ambientColor);
    }

    private void applyPalette() {
        setBackgroundColor(HanSpace.base(light));
        int primary = HanSpace.textPrimary(light);
        int secondary = HanSpace.textSecondary(light);
        clockTv.setTextColor(primary);
        dateLunarTv.setTextColor(secondary);
        wxTv.setTextColor(primary);
        channelCapTv.setTextColor(primary);
        channelCapTv.setBackground(round(HanSpace.glassVeil(light), 14, HanSpace.glassRim(light)));
        featCapTv.setTextColor(primary);
        featCapTv.setBackground(round(HanSpace.blendAlpha(accent, light ? 0.20f : 0.30f), 14, HanSpace.glassRim(light)));
        bydCapTv.setTextColor(primary);
        bydCapTv.setBackground(round(HanSpace.glassVeil(light), 14, HanSpace.glassRim(light)));
        moreBtn.setBackground(round(HanSpace.glassVeil(light), 14, HanSpace.glassRim(light)));
        moreIc.setColor(primary);
        if (dockWrap instanceof Cristal.Glass) {
            ((Cristal.Glass) dockWrap).setVeil(HanSpace.glassVeil(light));
        }
        acLeftValTv.setTextColor(primary);
        acRightValTv.setTextColor(primary);
        for (int i = 0; i < dockIcons.length; i++) if (dockIcons[i] != null) dockIcons[i].setColor(primary);
        for (int i = 0; i < dockLabels.length; i++) if (dockLabels[i] != null) dockLabels[i].setTextColor(secondary);
        for (int i = 0; i < acChevrons.length; i++) if (acChevrons[i] != null) acChevrons[i].setColor(secondary);
        wallpaperView.setLightMode(light);
    }

    private void addLabeledDockItem(LinearLayout parent, int slot, HanDockIcons.IconKind kind, String label,
                                    int leftMarginDp, OnClickListener click, OnLongClickListener longClick) {
        LinearLayout cell = new LinearLayout(getContext());
        cell.setOrientation(LinearLayout.VERTICAL);
        cell.setGravity(Gravity.CENTER);
        HanDockIcons.IconView iv = new HanDockIcons.IconView(getContext(), kind, HanSpace.textPrimary(light));
        iv.setStrokeDp(1.75f);
        cell.addView(iv, new LinearLayout.LayoutParams(px(19), px(19)));
        TextView lb = tv(label, 9.5f, HanSpace.textSecondary(light), true);
        lb.setSingleLine(true);
        LinearLayout.LayoutParams lbLp = new LinearLayout.LayoutParams(-2, -2);
        lbLp.topMargin = px(3);
        cell.addView(lb, lbLp);
        cell.setOnClickListener(click);
        if (longClick != null) cell.setOnLongClickListener(longClick);
        dockIcons[slot] = iv;
        dockLabels[slot] = lb;
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(px(52), px(48));
        if (leftMarginDp > 0) lp.leftMargin = px(leftMarginDp);
        parent.addView(cell, lp);
    }

    private HanDockIcons.IconView addAcArrow(LinearLayout parent, HanDockIcons.IconKind kind, OnClickListener click) {
        FrameLayout box = new FrameLayout(getContext());
        HanDockIcons.IconView iv = new HanDockIcons.IconView(getContext(), kind, HanSpace.textSecondary(light));
        iv.setStrokeDp(1.8f);
        box.addView(iv, new LayoutParams(px(15), px(15), Gravity.CENTER));
        box.setOnClickListener(click);
        parent.addView(box, new LinearLayout.LayoutParams(px(28), px(48)));
        return iv;
    }

    private void addDivider(LinearLayout parent) {
        View d = new View(getContext());
        d.setBackgroundColor(HanSpace.glassRim(light));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Math.max(1, px(1)), px(26));
        lp.leftMargin = px(8);
        lp.rightMargin = px(8);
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

    private int px(float dp) { return Math.round(dp * k); }
}
