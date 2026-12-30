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
    private final TextView wxTv;
    private final TextView bydCapTv;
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

        // ── Layer 1: Ultra-Clean Floating Minimal Top Bar (38dp, NO opaque box) ──
        topBar = new LinearLayout(c);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setPadding(px(20), 0, px(20), 0);
        topBar.setBackgroundColor(0x00000000);
        topBar.setClickable(false);

        clockTv = tv("21:38", 20, HanSpace.textPrimary(light), true);
        clockTv.setShadowLayer(px(4), 0f, px(1), light ? 0x55FFFFFF : 0xAA000000);
        topBar.addView(clockTv);

        topBar.addView(new View(c), new LinearLayout.LayoutParams(0, 1, 1f));

        wxTv = tv("24° 晴", 12, HanSpace.textPrimary(light), true);
        wxTv.setShadowLayer(px(4), 0f, px(1), light ? 0x55FFFFFF : 0xAA000000);
        wxTv.setPadding(px(6), 0, px(10), 0);
        topBar.addView(wxTv);

        bydCapTv = tv("P · 88% EV", 11, HanSpace.textPrimary(light), true);
        bydCapTv.setSingleLine(true);
        bydCapTv.setGravity(Gravity.CENTER);
        bydCapTv.setPadding(px(12), 0, px(12), 0);
        bydCapTv.setOnClickListener(new OnClickListener() {
            public void onClick(View v) { if (host != null) host.onOpenBydCockpit(); }
        });
        topBar.addView(bydCapTv, new LinearLayout.LayoutParams(-2, px(26)));

        moreBtn = new FrameLayout(c);
        moreIc = new HanDockIcons.IconView(c, HanDockIcons.IconKind.MORE, HanSpace.textPrimary(light));
        moreIc.setStrokeDp(2.0f);
        moreBtn.addView(moreIc, new LayoutParams(px(18), px(18), Gravity.CENTER));
        moreBtn.setOnClickListener(new OnClickListener() {
            public void onClick(View v) { openControlCenter(); }
        });
        LinearLayout.LayoutParams mLp = new LinearLayout.LayoutParams(px(30), px(28));
        mLp.leftMargin = px(8);
        topBar.addView(moreBtn, mLp);

        LayoutParams tbLp = new LayoutParams(-1, px(38), Gravity.TOP);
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
        });

        mapCard = new HanMapCard(c, k);
        mapCard.setGlassStage(glassStage);
        mapCard.setLightMode(light);
        mapCard.setAccentColor(ambientColor);
        mapCard.setHost(new HanMapCard.Host() {
            public void onOpenNavSearch() { if (host != null) host.onOpenNavSearch(); }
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
            public void onOpenApps() { if (host != null) host.onOpenApps(); }
            public void onOpenWallpaperPicker() { openWallpaperPicker(); }
            public void onFallback(String reason) {
                Toast.makeText(getContext(), "布局校验未通过，已自动回退至基础三栏：" + reason, Toast.LENGTH_SHORT).show();
            }
            public void onActuation() { refreshAll(); }
        });
        LayoutParams stLp = new LayoutParams(-1, -1);
        stLp.setMargins(px(18), px(48), px(18), px(76));
        addView(stage, stLp);

        // ── Layer 3: Centered Floating Capsule Bottom Dock (56dp, 28dp radius Cristal.Glass) ──
        dockWrap = new Cristal.Glass(c, k, 28f, light, HanSpace.glassVeil(light), glassStage);
        dockWrap.setClickable(true);
        dockRow = new LinearLayout(c);
        dockRow.setOrientation(LinearLayout.HORIZONTAL);
        dockRow.setGravity(Gravity.CENTER_VERTICAL);
        dockRow.setPadding(px(16), 0, px(16), 0);

        // Left AC zone stepper (< 22° >)
        acChevrons[0] = addDockIcon(dockRow, HanDockIcons.IconKind.CHEVRON_L, px(26), px(15), 0, new OnClickListener() {
            public void onClick(View v) { stepAcTemp(1, -1); }
        }, null);
        acLeftValTv = tv("22°", 15, HanSpace.textPrimary(light), true);
        acLeftValTv.setGravity(Gravity.CENTER);
        acLeftValTv.setOnClickListener(new OnClickListener() {
            public void onClick(View v) { openAcQuickSheet(); }
        });
        dockRow.addView(acLeftValTv, new LinearLayout.LayoutParams(px(36), px(38)));
        acChevrons[1] = addDockIcon(dockRow, HanDockIcons.IconKind.CHEVRON_R, px(26), px(15), 0, new OnClickListener() {
            public void onClick(View v) { stepAcTemp(1, 1); }
        }, null);

        addDivider(dockRow);

        // Left 3 minimalist vector icons
        dockIcons[0] = addDockIcon(dockRow, HanDockIcons.IconKind.HOME, px(40), px(20), 6, new OnClickListener() {
            public void onClick(View v) { onMapExploreChanged(false); }
        }, null);
        dockIcons[1] = addDockIcon(dockRow, HanDockIcons.IconKind.NAV, px(40), px(20), 6, new OnClickListener() {
            public void onClick(View v) {
                if (exploringMap) { if (host != null) host.onOpenNavSearch(); }
                else onMapExploreChanged(true);
            }
        }, null);
        dockIcons[2] = addDockIcon(dockRow, HanDockIcons.IconKind.CAR, px(40), px(20), 6, new OnClickListener() {
            public void onClick(View v) { if (host != null) host.onOpenBydCockpit(); }
        }, new OnLongClickListener() {
            public boolean onLongClick(View v) { BydCarActions.open360Panorama(getContext()); return true; }
        });

        // Center Hero: 44dp animated sapphire-cyan VoiceOrbView
        voiceOrb = new HanDockIcons.VoiceOrbView(c);
        voiceOrb.setAccentColor(this.accent);
        voiceOrb.setOnClickListener(new OnClickListener() {
            public void onClick(View v) { aiCard.toggleVoice(); }
        });
        voiceOrb.setOnLongClickListener(new OnLongClickListener() {
            public boolean onLongClick(View v) { aiCard.openWakeCustomizerDialog(); return true; }
        });
        LinearLayout.LayoutParams orbLp = new LinearLayout.LayoutParams(px(44), px(44));
        orbLp.leftMargin = px(14);
        orbLp.rightMargin = px(14);
        dockRow.addView(voiceOrb, orbLp);

        // Right 3 minimalist vector icons
        dockIcons[3] = addDockIcon(dockRow, HanDockIcons.IconKind.APPS, px(40), px(20), 0, new OnClickListener() {
            public void onClick(View v) { if (host != null) host.onOpenApps(); }
        }, null);
        dockIcons[4] = addDockIcon(dockRow, HanDockIcons.IconKind.MUSIC, px(40), px(20), 6, new OnClickListener() {
            public void onClick(View v) { if (host != null) host.onOpenMusicApp(); }
        }, null);
        dockIcons[5] = addDockIcon(dockRow, HanDockIcons.IconKind.SETTINGS, px(40), px(20), 6, new OnClickListener() {
            public void onClick(View v) { if (host != null) host.onOpenSettings(); }
        }, new OnLongClickListener() {
            public boolean onLongClick(View v) { if (host != null) host.onOpenSetupWizard(); return true; }
        });

        addDivider(dockRow);

        // Right AC zone stepper (< 23° >)
        acChevrons[2] = addDockIcon(dockRow, HanDockIcons.IconKind.CHEVRON_L, px(26), px(15), 0, new OnClickListener() {
            public void onClick(View v) { stepAcTemp(2, -1); }
        }, null);
        acRightValTv = tv("23°", 15, HanSpace.textPrimary(light), true);
        acRightValTv.setGravity(Gravity.CENTER);
        acRightValTv.setOnClickListener(new OnClickListener() {
            public void onClick(View v) { openAcQuickSheet(); }
        });
        dockRow.addView(acRightValTv, new LinearLayout.LayoutParams(px(36), px(38)));
        acChevrons[3] = addDockIcon(dockRow, HanDockIcons.IconKind.CHEVRON_R, px(26), px(15), 0, new OnClickListener() {
            public void onClick(View v) { stepAcTemp(2, 1); }
        }, null);

        dockWrap.addView(dockRow, new LayoutParams(-2, -1, Gravity.CENTER));
        LayoutParams dkLp = new LayoutParams(-2, px(56), Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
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
        // Ensure Concept A 3-column default if user had no custom preset locked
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
        BydHal.Snapshot s = BydHal.readSnapshot(getContext());
        lastSnap = s;
        if (s != null) {
            String gear = s.gear != null ? s.gear : "P";
            String soc = s.socPct != null ? s.socPct + "%" : "—%";
            String mode = s.driveMode != null && s.driveMode.length() > 0 ? s.driveMode : "EV";
            bydCapTv.setText(gear + " · " + soc + " " + mode);
            int lTemp = s.acTempLeftC != null ? s.acTempLeftC.intValue() : 22;
            int rTemp = s.acTempRightC != null ? s.acTempRightC.intValue() : lTemp;
            acLeftValTv.setText(lTemp + "°");
            acRightValTv.setText(rTemp + "°");
            aiCard.setVehicleSpeedKmh(s.speedKmh != null ? s.speedKmh.floatValue() : 0f);
            updateAdaptiveLayout(s);
        }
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

    private void openControlCenter() {
        String bgLabel = mapBackdrop ? "切换背景：当前【全屏高德地图】→ 动态壁纸" : "切换背景：当前【动态壁纸】→ 全屏高德地图";
        String autoLabel = autoDriveLayout ? "驾驶态智适应：已开启（点击关闭）" : "驾驶态智适应：已关闭（点击开启）";
        String demoLabel = demoCycle == 0 ? "仿真演示：关 → 驻车 P 挡"
            : demoCycle == 1 ? "仿真演示：驻车 P → 行车 D 48km/h"
            : "仿真演示：行车 D → 关闭";
        String[] items = {
            bgLabel,
            "布局预设（三栏 / 休憩 / 导航 / 伴驾 / 剧场 / 极客）",
            autoLabel,
            "大肥鱼形象（立绘 / Q版15动画 / 自定义 / 投喂）",
            "壁纸选择器（4 动态 + 9 高清 + 视频）",
            "使用向导与一键 ADB / Shizuku 授权",
            "直达 BYD ADB 开启菜单（免 QuickShortcutMaker）",
            demoLabel,
            "展开完整 DSHGO 智能副驾面板",
            "返回比亚迪原车界面"
        };
        new AlertDialog.Builder(getContext())
            .setTitle("HanSpace 控制中心")
            .setItems(items, new DialogInterface.OnClickListener() {
                public void onClick(DialogInterface d, int w) {
                    if (w == 0) toggleMapBackdrop();
                    else if (w == 1) showPresetMenu();
                    else if (w == 2) toggleAutoDriveLayout();
                    else if (w == 3) aiCard.openStyleMenu();
                    else if (w == 4) openWallpaperPicker();
                    else if (w == 5) { if (host != null) host.onOpenSetupWizard(); }
                    else if (w == 6) {
                        if (!BydCarActions.openAdbSettings(getContext())) {
                            Toast.makeText(getContext(), "未找到 BYD 工程调试 ADB 入口", Toast.LENGTH_SHORT).show();
                        }
                    } else if (w == 7) cycleDemoMode();
                    else if (w == 8) { if (host != null) host.onOpenDshGoPanel(); }
                    else if (host != null) host.onReturnFactoryHome();
                }
            })
            .setNegativeButton("取消", null)
            .show();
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
        final boolean acOn = lastSnap != null && Boolean.TRUE.equals(lastSnap.acOn);
        final int ventLv = lastSnap != null && lastSnap.driverVent != null ? lastSnap.driverVent.intValue() : 0;
        final int heatLv = lastSnap != null && lastSnap.driverHeat != null ? lastSnap.driverHeat.intValue() : 0;
        String[] items = {
            acOn ? "关闭空调（AC）" : "开启空调（AC）",
            "主驾座椅通风（当前 " + ventLv + " 档）",
            "主驾座椅加热（当前 " + heatLv + " 档）",
            "切换绿净 PM2.5 净化",
            "打开 BYD 完整车控舱"
        };
        new AlertDialog.Builder(getContext())
            .setTitle("快捷空调与座椅")
            .setItems(items, new DialogInterface.OnClickListener() {
                public void onClick(DialogInterface d, int w) {
                    if (w == 0) BydHal.setAcPower(getContext(), !acOn);
                    else if (w == 1) BydHal.setSeatComfort(getContext(), 1, false, (ventLv + 1) % 3);
                    else if (w == 2) BydHal.setSeatComfort(getContext(), 1, true, (heatLv + 1) % 3);
                    else if (w == 3) BydHal.setAirPurifier(getContext(), !(lastSnap != null && Boolean.TRUE.equals(lastSnap.pm25PowerOn)));
                    else if (host != null) host.onOpenBydCockpit();
                    refreshAll();
                }
            })
            .setNegativeButton("关闭", null)
            .show();
    }

    private void stepAcTemp(int zone, int delta) {
        int cur = zone == 2
            ? (lastSnap != null && lastSnap.acTempRightC != null ? lastSnap.acTempRightC.intValue() : 23)
            : (lastSnap != null && lastSnap.acTempLeftC != null ? lastSnap.acTempLeftC.intValue() : 22);
        int next = Math.max(16, Math.min(32, cur + delta));
        BydHal.setAcTemp(getContext(), zone, next);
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
        new AlertDialog.Builder(getContext())
            .setTitle("切换动态座舱布局")
            .setItems(PRESET_LABELS, new DialogInterface.OnClickListener() {
                public void onClick(DialogInterface d, int which) {
                    if (which == 6) {
                        if (!store.canUndo()) Toast.makeText(getContext(), "没有可撤销的历史布局", Toast.LENGTH_SHORT).show();
                        else {
                            manualOverrideUntilMs = System.currentTimeMillis() + MANUAL_OVERRIDE_GRACE_MS;
                            store.undo();
                        }
                        return;
                    }
                    manualOverrideUntilMs = System.currentTimeMillis() + MANUAL_OVERRIDE_GRACE_MS;
                    if (which == 0) {
                        mapBackdrop = true;
                        getContext().getSharedPreferences("launcher", Context.MODE_PRIVATE)
                            .edit().putBoolean(PREF_MAP_BACKDROP, true).apply();
                        store.applyPreset(CockpitLayoutSpec.PRESET_DEFAULT);
                    } else if (which == 1) store.applyPreset(CockpitLayoutSpec.PRESET_PARKED_LOUNGE);
                    else if (which == 2) store.applyPreset(CockpitLayoutSpec.PRESET_NAV_FOCUS);
                    else if (which == 3) store.applyPreset(CockpitLayoutSpec.PRESET_PILOT_COMPANION);
                    else if (which == 4) store.applyPreset(CockpitLayoutSpec.PRESET_MUSIC_THEATER);
                    else store.applyPreset(CockpitLayoutSpec.PRESET_EV_GEEK);
                }
            })
            .setNegativeButton("取消", null)
            .show();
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
        clockTv.setTextColor(primary);
        wxTv.setTextColor(primary);
        bydCapTv.setTextColor(primary);
        bydCapTv.setBackground(round(HanSpace.glassVeil(light), 13, HanSpace.glassRim(light)));
        moreBtn.setBackground(round(HanSpace.glassVeil(light), 14, HanSpace.glassRim(light)));
        moreIc.setColor(primary);
        if (dockWrap instanceof Cristal.Glass) {
            ((Cristal.Glass) dockWrap).setVeil(HanSpace.glassVeil(light));
        }
        acLeftValTv.setTextColor(primary);
        acRightValTv.setTextColor(primary);
        for (int i = 0; i < dockIcons.length; i++) if (dockIcons[i] != null) dockIcons[i].setColor(primary);
        for (int i = 0; i < acChevrons.length; i++) if (acChevrons[i] != null) acChevrons[i].setColor(HanSpace.textSecondary(light));
        wallpaperView.setLightMode(light);
    }

    private HanDockIcons.IconView addDockIcon(LinearLayout parent, HanDockIcons.IconKind kind, int boxPx, int icPx, int leftMarginDp,
                                              OnClickListener click, OnLongClickListener longClick) {
        FrameLayout box = new FrameLayout(getContext());
        HanDockIcons.IconView iv = new HanDockIcons.IconView(getContext(), kind, HanSpace.textPrimary(light));
        iv.setStrokeDp(1.8f);
        box.addView(iv, new LayoutParams(icPx, icPx, Gravity.CENTER));
        box.setOnClickListener(click);
        if (longClick != null) box.setOnLongClickListener(longClick);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(boxPx, px(40));
        if (leftMarginDp > 0) lp.leftMargin = px(leftMarginDp);
        parent.addView(box, lp);
        return iv;
    }

    private void addDivider(LinearLayout parent) {
        View d = new View(getContext());
        d.setBackgroundColor(HanSpace.glassRim(light));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Math.max(1, px(1)), px(22));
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
