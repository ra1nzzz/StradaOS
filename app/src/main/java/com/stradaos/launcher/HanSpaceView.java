package com.stradaos.launcher;

import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.RadialGradient;
import android.graphics.Shader;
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

import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * HanSpace 2.0 full-screen flagship cockpit shell for the 2022 BYD Han DM-i (China Edition).
 *
 * Structure:
 * - Slim top frosted status bar (clock, date + Lunar badge, weather/AQI, BYD telemetry capsule,
 *   layout preset menu, demo toggle, settings gear)
 * - Middle dynamic stage rendered by {@link CockpitLayoutEngine} subscribed to
 *   {@link CockpitLayoutSpec.LayoutStore} (hot-reloading live on DSHGO voice/text/MCP actions!)
 * - Slim bottom floating dock (dual-zone AC quick stepper + seat vent + 360°/cockpit/大肥鱼/互联/应用/实时语音)
 * - Subtle ocean ambient glow overlay smoothly tinted by current album art.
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
        void onScreenControl(String action, int value, String orientation);
        void onOpenSetupWizard();
    }

    private static final long MANUAL_OVERRIDE_GRACE_MS = 90_000L;

    private static final String[] PRESET_LABELS = {
        "驻车休憩（壁纸+大肥鱼）", "基础三栏（兜底）", "导航优先", "大肥鱼伴驾", "音乐剧场", "极客三电", "撤销上一步"
    };

    private final float k;
    private boolean light = false;
    private boolean portrait = false;
    private int accent = HanSpace.COBALT;
    private int ambientColor = HanSpace.CYAN;
    private boolean autoDriveLayout = true;
    private long manualOverrideUntilMs = 0L;
    private int lastDriveState = -1; // -1=init, 0=parked, 1=driving
    private int demoCycle = 0; // 0=off, 1=parked P, 2=driving D 48km/h
    private Host host;

    private final HanWallpaperView wallpaperView;
    private final View ambientOverlay;
    private final LinearLayout topBar;
    private final TextView clockTv;
    private final TextView dateLunarTv;
    private final TextView wxAqiTv;
    private final TextView bydCapTv;
    private final TextView autoPill;
    private final TextView wallPill;
    private final TextView wizardPill;
    private final TextView layoutPill;
    private final TextView demoPill;
    private final TextView gearPill;

    private final HanAiPilotCard aiCard;
    private final HanMapCard mapCard;
    private final HanMusicLyricsView musicCard;
    private final CockpitLayoutEngine stage;

    private final LinearLayout bottomDock;
    private final TextView acPowBtn, acMinusBtn, acTempTv, acPlusBtn, seatVentBtn;
    private final TextView[] dockBtns = new TextView[6];

    private BydHal.Snapshot lastSnap;
    private Weather.Now lastWx;
    private final CockpitLayoutSpec.LayoutStore store;
    private boolean released = false;

    public HanSpaceView(Context c, float scale, boolean portrait, boolean light, int accent) {
        super(c);
        this.k = scale > 0f ? scale : 1f;
        this.portrait = portrait;
        this.light = light;
        this.accent = (accent & 0x00FFFFFF) != 0 ? (accent | 0xFF000000) : HanSpace.COBALT;
        this.store = CockpitLayoutSpec.LayoutStore.getInstance();
        setBackgroundColor(0x00000000);

        final SharedPreferences sp = c.getSharedPreferences("launcher", Context.MODE_PRIVATE);
        autoDriveLayout = sp.getBoolean(DshGoProviders.PREF_AUTO_DRIVE_LAYOUT, true);
        demoCycle = BydHal.isDemoMode() ? 1 : 0;
        store.attachPersist(new CockpitLayoutSpec.LayoutStore.Persist() {
            public String load(String key) { return sp.getString(key, null); }
            public void save(String key, String value) { sp.edit().putString(key, value).apply(); }
        });
        store.loadFromPersist();

        // ── 0) Full-bleed Unified Wallpaper Engine ──
        wallpaperView = new HanWallpaperView(c);
        wallpaperView.setLightMode(light);
        wallpaperView.setAmbientColor(ambientColor);
        addView(wallpaperView, new LayoutParams(-1, -1));

        // Ambient glow tint overlay driven by album art extraction
        ambientOverlay = new View(c) {
            @Override
            protected void onDraw(Canvas canvas) {
                int w = getWidth(), h = getHeight();
                if (w <= 0 || h <= 0) return;
                android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
                p.setShader(new RadialGradient(w * 0.85f, h * 0.48f, Math.max(w, h) * 0.46f,
                    new int[]{HanSpace.blendAlpha(ambientColor, light ? 0.08f : 0.14f), 0},
                    new float[]{0f, 1f}, Shader.TileMode.CLAMP));
                canvas.drawRect(0, 0, w, h, p);
            }
        };
        addView(ambientOverlay, new LayoutParams(-1, -1));

        LinearLayout rootCol = new LinearLayout(c);
        rootCol.setOrientation(LinearLayout.VERTICAL);
        rootCol.setPadding(px(12), px(10), px(12), px(10));
        addView(rootCol, new LayoutParams(-1, -1));

        // ── 1) Slim Top Frosted Status Bar (46dp) ──
        topBar = new LinearLayout(c);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setPadding(px(12), 0, px(8), 0);

        clockTv = tv("12:00", 19, HanSpace.textPrimary(light), true);
        topBar.addView(clockTv);

        dateLunarTv = tv("", 11, HanSpace.textSecondary(light), false);
        dateLunarTv.setSingleLine(true);
        dateLunarTv.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams dlLp = new LinearLayout.LayoutParams(-2, -2);
        dlLp.leftMargin = px(8);
        topBar.addView(dateLunarTv, dlLp);

        wxAqiTv = pill("24° 晴 · 优", 11);
        LinearLayout.LayoutParams wxLp = new LinearLayout.LayoutParams(-2, px(30));
        wxLp.leftMargin = px(8);
        topBar.addView(wxAqiTv, wxLp);

        topBar.addView(new View(c), new LinearLayout.LayoutParams(0, 1, 1f));

        bydCapTv = pill("P · 0 km/h · —%", 11);
        bydCapTv.setOnClickListener(new OnClickListener() {
            public void onClick(View v) { if (host != null) host.onOpenBydCockpit(); }
        });
        topBar.addView(bydCapTv, new LinearLayout.LayoutParams(-2, px(30)));

        autoPill = pill(autoDriveLayout ? "智适应" : "手动", 10);
        autoPill.setOnClickListener(new OnClickListener() {
            public void onClick(View v) { toggleAutoDriveLayout(); }
        });
        LinearLayout.LayoutParams auLp = new LinearLayout.LayoutParams(-2, px(30));
        auLp.leftMargin = px(4);
        topBar.addView(autoPill, auLp);

        wallPill = pill("壁纸", 10);
        wallPill.setOnClickListener(new OnClickListener() {
            public void onClick(View v) { openWallpaperPicker(); }
        });
        LinearLayout.LayoutParams wlLp = new LinearLayout.LayoutParams(-2, px(30));
        wlLp.leftMargin = px(4);
        topBar.addView(wallPill, wlLp);

        wizardPill = pill("向导", 10);
        wizardPill.setOnClickListener(new OnClickListener() {
            public void onClick(View v) { if (host != null) host.onOpenSetupWizard(); }
        });
        LinearLayout.LayoutParams wzLp = new LinearLayout.LayoutParams(-2, px(30));
        wzLp.leftMargin = px(4);
        topBar.addView(wizardPill, wzLp);

        layoutPill = pill("三栏 ▾", 10);
        layoutPill.setOnClickListener(new OnClickListener() {
            public void onClick(View v) { showPresetMenu(); }
        });
        LinearLayout.LayoutParams lLp = new LinearLayout.LayoutParams(-2, px(30));
        lLp.leftMargin = px(4);
        topBar.addView(layoutPill, lLp);

        demoPill = pill("仿真", 10);
        demoPill.setOnClickListener(new OnClickListener() {
            public void onClick(View v) { cycleDemoMode(); }
        });
        LinearLayout.LayoutParams dLp = new LinearLayout.LayoutParams(-2, px(30));
        dLp.leftMargin = px(4);
        topBar.addView(demoPill, dLp);

        gearPill = pill("⚙", 14);
        gearPill.setOnClickListener(new OnClickListener() {
            public void onClick(View v) { if (host != null) host.onOpenSettings(); }
        });
        LinearLayout.LayoutParams gLp = new LinearLayout.LayoutParams(px(30), px(30));
        gLp.leftMargin = px(4);
        topBar.addView(gearPill, gLp);

        rootCol.addView(topBar, new LinearLayout.LayoutParams(-1, px(46)));

        // ── 2) Persistent Core Cards + Dynamic Layout Stage ──
        aiCard = new HanAiPilotCard(c, k);
        aiCard.setLightMode(light);
        aiCard.setAmbientAccent(this.accent);
        aiCard.setHost(new HanAiPilotCard.Host() {
            public void onExpandFullPanel() { if (host != null) host.onOpenDshGoPanel(); }
            public void onPersonaChanged(boolean whalePersona) { refreshAll(); }
            public void onLayoutOrTelemetryChanged() { refreshAll(); }
        });

        mapCard = new HanMapCard(c, k);
        mapCard.setLightMode(light);
        mapCard.setAccentColor(ambientColor);
        mapCard.setHost(new HanMapCard.Host() {
            public void onOpenNavSearch() { if (host != null) host.onOpenNavSearch(); }
            public void onOpenAmapApp() { if (host != null) host.onOpenAmapApp(); }
            public void onShowMapDiag() { if (host != null) host.onShowMapDiag(); }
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
        LinearLayout.LayoutParams stLp = new LinearLayout.LayoutParams(-1, 0, 1f);
        stLp.topMargin = px(10);
        stLp.bottomMargin = px(10);
        rootCol.addView(stage, stLp);

        // ── 3) Slim Bottom Floating Dock (52dp) ──
        bottomDock = new LinearLayout(c);
        bottomDock.setOrientation(LinearLayout.HORIZONTAL);
        bottomDock.setGravity(Gravity.CENTER_VERTICAL);
        bottomDock.setPadding(px(10), 0, px(10), 0);

        acPowBtn = pill("AC", 12);
        acPowBtn.setOnClickListener(new OnClickListener() {
            public void onClick(View v) {
                boolean on = lastSnap != null && Boolean.TRUE.equals(lastSnap.acOn);
                BydHal.setAcPower(getContext(), !on);
                refreshAll();
            }
        });
        bottomDock.addView(acPowBtn, new LinearLayout.LayoutParams(px(44), px(36)));

        acMinusBtn = pill("−", 16);
        acMinusBtn.setOnClickListener(new OnClickListener() {
            public void onClick(View v) {
                int cur = curTemp();
                BydHal.setAcTemp(getContext(), 1, cur - 1);
                BydHal.setAcTemp(getContext(), 2, cur - 1);
                refreshAll();
            }
        });
        bottomDock.addView(acMinusBtn, dockLp(px(36), 6));

        acTempTv = tv("22°C", 15, HanSpace.textPrimary(light), true);
        acTempTv.setGravity(Gravity.CENTER);
        bottomDock.addView(acTempTv, dockLp(px(48), 4));

        acPlusBtn = pill("+", 16);
        acPlusBtn.setOnClickListener(new OnClickListener() {
            public void onClick(View v) {
                int cur = curTemp();
                BydHal.setAcTemp(getContext(), 1, cur + 1);
                BydHal.setAcTemp(getContext(), 2, cur + 1);
                refreshAll();
            }
        });
        bottomDock.addView(acPlusBtn, dockLp(px(36), 4));

        seatVentBtn = pill("座椅通风", 11);
        seatVentBtn.setOnClickListener(new OnClickListener() {
            public void onClick(View v) {
                int lv = lastSnap != null && lastSnap.driverVent != null ? lastSnap.driverVent.intValue() : 0;
                BydHal.setSeatComfort(getContext(), 1, false, (lv + 1) % 3);
                refreshAll();
            }
        });
        bottomDock.addView(seatVentBtn, dockLp(-2, 8));

        bottomDock.addView(new View(c), new LinearLayout.LayoutParams(0, 1, 1f));

        String[] dLabels = {"360°", "车控舱", "大肥鱼", "互联", "应用", "实时语音"};
        for (int i = 0; i < dLabels.length; i++) {
            final int idx = i;
            TextView b = pill(dLabels[i], 12);
            b.setOnClickListener(new OnClickListener() {
                public void onClick(View v) { handleDockClick(idx); }
            });
            dockBtns[i] = b;
            bottomDock.addView(b, dockLp(idx == 5 ? px(84) : -2, idx == 0 ? 0 : 6));
        }
        rootCol.addView(bottomDock, new LinearLayout.LayoutParams(-1, px(52)));

        // Register UiBridge for DSHGO v1.2.0 whale_persona_voice live control
        DshGoCarBinder.setUiBridge(new DshGoCarBinder.UiBridge() {
            public void onPersonaChanged(final boolean whalePersona) {
                post(new Runnable() { public void run() { if (!released) aiCard.setPersona(whalePersona); } });
            }
            public void onEmotionTriggered(final String emotion, final float intensity) {
                post(new Runnable() {
                    public void run() {
                        if (released) return;
                        try {
                            WhaleAvatarEngine.ExpressionKind ek = WhaleAvatarEngine.ExpressionKind.valueOf(emotion);
                            aiCard.triggerEmotion(ek, intensity);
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
                        styleAutoPill();
                        refreshAll();
                    }
                });
            }
            public void onWakeConfigChanged() {
                post(new Runnable() { public void run() { if (!released) aiCard.reloadWakeConfig(); } });
            }
            public void onScreenControlRequested(final String action, final int value, final String orientation) {
                post(new Runnable() {
                    public void run() {
                        if (!released && host != null) host.onScreenControl(action, value, orientation);
                    }
                });
            }
        });

        store.addListener(this);
        BydHal.addListener(this);
        // Initial adaptive load: showcase parked_lounge wallpaper + floating whale-girl + clock when parked & enabled
        BydHal.Snapshot bootSnap = BydHal.readSnapshot(c);
        if (autoDriveLayout) {
            CockpitLayoutSpec adaptive = resolveAdaptive(bootSnap);
            if (adaptive != null) store.applyPreset(adaptive.presetId);
        }
        stage.render(store.getCurrent());
        applyPalette();
        updateClock(new Date());
        refreshAll();
    }

    public void setHost(Host host) { this.host = host; }

    public void attachMapView(View mapView) {
        mapCard.attachMapView(mapView);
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

    public void openWakeTestFromWizard() {
        if (!released) aiCard.openWakeTestDialog();
    }

    public void refreshWallpaperAfterPick() {
        if (released) return;
        wallpaperView.setMode(HanWallpaperView.loadMode(getContext()));
        wallpaperView.refreshCustomImageIfActive();
    }

    public void applyWallpaperMode(String mode) {
        if (released) return;
        HanWallpaperView.saveMode(getContext(), mode);
        wallpaperView.setMode(mode);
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
            wxAqiTv.setText("24° 晴 · 优");
        } else {
            String unit = wx.unit != null ? wx.unit : "C";
            String aqiPart = wx.aqi >= 0 ? (" · " + (wx.aqiLabel != null ? wx.aqiLabel : "AQI") + " " + wx.aqi) : "";
            wxAqiTv.setText(Math.round(wx.temp) + "°" + unit + " " + Weather.describe(wx.code) + aqiPart);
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
        mapCard.updateHud(arrow, dist, street, eta, speedLimit);
    }

    public void refreshAll() {
        if (released) return;
        BydHal.Snapshot s = BydHal.readSnapshot(getContext());
        lastSnap = s;
        if (s != null) {
            String gear = s.gear != null ? s.gear : "P";
            int spd = s.speedKmh != null ? Math.round(s.speedKmh.floatValue()) : 0;
            String soc = s.socPct != null ? s.socPct + "%" : "—%";
            String ev = s.evRangeKm != null ? s.evRangeKm + "km" : "—";
            bydCapTv.setText(gear + " · " + spd + " km/h · " + soc + " · " + ev);
            acTempTv.setText(curTemp() + "°C");
            boolean acOn = Boolean.TRUE.equals(s.acOn);
            acPowBtn.setBackground(round(acOn ? HanSpace.blendAlpha(accent, 0.45f) : HanSpace.pill(light), 12,
                acOn ? HanSpace.CYAN : HanSpace.pillEdge(light)));
            int vLv = s.driverVent != null ? s.driverVent.intValue() : 0;
            seatVentBtn.setText(vLv == 0 ? "座椅通风" : ("通风 " + vLv + "档"));
            aiCard.setVehicleSpeedKmh(s.speedKmh != null ? s.speedKmh.floatValue() : 0f);
            updateAdaptiveLayout(s);
        }
        boolean demo = BydHal.isDemoMode();
        if (!demo) demoCycle = 0;
        demoPill.setText(demoCycle == 2 ? "行车仿真" : demoCycle == 1 ? "驻车仿真" : (demo ? "仿真 ON" : "仿真"));
        demoPill.setBackground(round(demo ? HanSpace.blendAlpha(HanSpace.CYAN, light ? 0.30f : 0.36f) : HanSpace.pill(light),
            12, demo ? HanSpace.CYAN : HanSpace.pillEdge(light)));
        styleAutoPill();
        layoutPill.setText(shortPresetName(stage.getCurrentSpec().presetId) + " ▾");
        stage.refreshTelemetryWidgets(lastSnap, safeLedger(), lastWx, null);
    }

    private void updateAdaptiveLayout(BydHal.Snapshot s) {
        if (!autoDriveLayout || s == null) return;
        long now = System.currentTimeMillis();
        if (now < manualOverrideUntilMs) return;
        String gear = s.gear != null ? s.gear.trim().toUpperCase(Locale.US) : "P";
        float spd = s.speedKmh != null ? s.speedKmh.floatValue() : 0f;
        int nextState = lastDriveState;
        if ("D".equals(gear) || "R".equals(gear) || spd >= 5.0f) {
            nextState = 1; // driving
        } else if ("P".equals(gear) || (spd < 2.0f && !"D".equals(gear) && !"R".equals(gear))) {
            nextState = 0; // parked
        }
        if (nextState == -1 || nextState == lastDriveState) return;
        lastDriveState = nextState;
        CockpitLayoutSpec target = resolveAdaptive(s);
        if (target != null && !target.presetId.equals(store.getCurrent().presetId)) {
            store.applyPreset(target.presetId);
        }
    }

    private CockpitLayoutSpec resolveAdaptive(BydHal.Snapshot s) {
        SharedPreferences sp = getContext().getSharedPreferences("launcher", Context.MODE_PRIVATE);
        String prefDrive = sp.getString(CockpitLayoutSpec.PREF_DRIVING_PRESET, CockpitLayoutSpec.PRESET_DEFAULT);
        String gear = (s != null && s.gear != null) ? s.gear : "P";
        float spd = (s != null && s.speedKmh != null) ? s.speedKmh.floatValue() : 0f;
        return CockpitLayoutSpec.resolveAdaptiveLayout(gear, spd, prefDrive);
    }

    public void onSnapshot(BydHal.Snapshot s) {
        post(new Runnable() { public void run() { if (!released) refreshAll(); } });
    }

    public void onLayoutChanged(final CockpitLayoutSpec spec) {
        post(new Runnable() {
            public void run() {
                if (released) return;
                stage.render(spec);
                layoutPill.setText(shortPresetName(spec.presetId) + " ▾");
                if (spec.theme != null && spec.theme.wallpaperMode != null && spec.theme.wallpaperMode.length() > 0) {
                    wallpaperView.setMode(spec.theme.wallpaperMode);
                }
                refreshAll();
            }
        });
    }

    public void release() {
        released = true;
        store.removeListener(this);
        BydHal.removeListener(this);
        DshGoCarBinder.setUiBridge(null);
        wallpaperView.release();
        aiCard.release();
    }

    private void handleDockClick(int idx) {
        if (idx == 0) BydCarActions.open360Panorama(getContext());
        else if (idx == 1) { if (host != null) host.onOpenBydCockpit(); }
        else if (idx == 2) { if (host != null) host.onOpenDshGoPanel(); }
        else if (idx == 3) {
            if (!BydCarActions.launchInterconnect(getContext(), "diplay")) {
                Toast.makeText(getContext(), "未检测到 DiPlay，已打开车控舱互联页", Toast.LENGTH_SHORT).show();
                if (host != null) host.onOpenBydCockpit();
            }
        } else if (idx == 4) { if (host != null) host.onOpenApps(); }
        else aiCard.toggleVoice();
    }

    private void toggleAutoDriveLayout() {
        autoDriveLayout = !autoDriveLayout;
        manualOverrideUntilMs = 0L;
        lastDriveState = -1;
        getContext().getSharedPreferences("launcher", Context.MODE_PRIVATE)
            .edit().putBoolean(DshGoProviders.PREF_AUTO_DRIVE_LAYOUT, autoDriveLayout).apply();
        styleAutoPill();
        Toast.makeText(getContext(), autoDriveLayout ? "已开启驾驶态自适应布局（驻车休憩 / 行车三栏）" : "已切为手动固定布局", Toast.LENGTH_SHORT).show();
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
            Toast.makeText(getContext(), "驻车仿真（P 挡 0 km/h · 休憩壁纸）", Toast.LENGTH_SHORT).show();
            if (host != null) host.onDemoModeToggled(true);
        } else {
            BydHal.setDemoMode(getContext(), true);
            BydHal.setDemoGearForTest(getContext(), "D");
            manualOverrideUntilMs = 0L;
            Toast.makeText(getContext(), "行车仿真（D 挡 48 km/h · 基础三栏）", Toast.LENGTH_SHORT).show();
            if (host != null) host.onDemoModeToggled(true);
        }
        refreshAll();
    }

    public void openWallpaperPicker() {
        final int liveCount = 4;
        final int mirageCount = Mirage.WALLS.length;
        final String[] labels = new String[liveCount + mirageCount + 2];
        final String[] modes = new String[liveCount + mirageCount + 2];
        labels[0] = "🌊 深海鲸光极光（动态 60fps）"; modes[0] = HanWallpaperView.MODE_LIVE_OCEAN;
        labels[1] = "✨ 星海流光粒子（动态 60fps）"; modes[1] = HanWallpaperView.MODE_LIVE_STARLIGHT;
        labels[2] = "🌃 雨夜霓虹倒影（动态 60fps）"; modes[2] = HanWallpaperView.MODE_LIVE_RAIN_NEON;
        labels[3] = "🌅 晨曦流云（动态 60fps）"; modes[3] = HanWallpaperView.MODE_LIVE_DAWN;
        for (int i = 0; i < mirageCount; i++) {
            labels[liveCount + i] = "🖼 高清壁纸 · " + Mirage.WALL_NAMES[i];
            modes[liveCount + i] = "mirage:" + Mirage.WALLS[i];
        }
        labels[liveCount + mirageCount] = "📷 选本地图片（自定义壁纸）"; modes[liveCount + mirageCount] = "__PICK_IMAGE__";
        labels[liveCount + mirageCount + 1] = "🎬 选本地视频壁纸（静音循环）"; modes[liveCount + mirageCount + 1] = "__PICK_VIDEO__";

        new AlertDialog.Builder(getContext())
            .setTitle("选择 HanSpace 动态 / 高清壁纸")
            .setItems(labels, new DialogInterface.OnClickListener() {
                public void onClick(DialogInterface d, int which) {
                    String m = modes[which];
                    if ("__PICK_IMAGE__".equals(m)) {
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
                    if (which == 0) store.applyPreset(CockpitLayoutSpec.PRESET_PARKED_LOUNGE);
                    else if (which == 1) store.applyPreset(CockpitLayoutSpec.PRESET_DEFAULT);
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
        ambientOverlay.invalidate();
        wallpaperView.setAmbientColor(this.ambientColor);
        aiCard.setAmbientAccent(this.ambientColor);
        mapCard.setAccentColor(this.ambientColor);
        musicCard.setAccentColor(this.ambientColor);
    }

    private void styleAutoPill() {
        autoPill.setText(autoDriveLayout ? "智适应" : "手动");
        autoPill.setBackground(round(
            autoDriveLayout ? HanSpace.blendAlpha(0xFF2CE6B3, light ? 0.22f : 0.28f) : HanSpace.pill(light),
            12,
            autoDriveLayout ? 0xFF2CE6B3 : HanSpace.pillEdge(light)));
        autoPill.setTextColor(HanSpace.textPrimary(light));
    }

    private void applyPalette() {
        topBar.setBackground(round(HanSpace.pill(light), 18, HanSpace.pillEdge(light)));
        bottomDock.setBackground(round(HanSpace.pill(light), 20, HanSpace.pillEdge(light)));
        clockTv.setTextColor(HanSpace.textPrimary(light));
        dateLunarTv.setTextColor(HanSpace.textSecondary(light));
        acTempTv.setTextColor(HanSpace.textPrimary(light));
        TextView[] pills = {wxAqiTv, bydCapTv, wallPill, wizardPill, layoutPill, gearPill, acMinusBtn, acPlusBtn, seatVentBtn};
        for (int i = 0; i < pills.length; i++) {
            pills[i].setBackground(round(HanSpace.pill(light), 12, HanSpace.pillEdge(light)));
            pills[i].setTextColor(HanSpace.textPrimary(light));
        }
        styleAutoPill();
        for (int i = 0; i < dockBtns.length; i++) {
            boolean voice = i == 5;
            dockBtns[i].setBackground(round(
                voice ? HanSpace.blendAlpha(accent, light ? 0.25f : 0.45f) : HanSpace.pill(light),
                14,
                voice ? HanSpace.CYAN : HanSpace.pillEdge(light)));
            dockBtns[i].setTextColor(voice ? 0xFFFFFFFF : HanSpace.textPrimary(light));
        }
        wallpaperView.setLightMode(light);
        ambientOverlay.invalidate();
    }

    private JSONObject safeLedger() {
        try {
            return BydTripLedger.getInstance(getContext()).toSummaryJson(lastSnap);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private int curTemp() {
        if (lastSnap != null && lastSnap.acTempLeftC != null) return lastSnap.acTempLeftC.intValue();
        return 22;
    }

    private static String shortPresetName(String id) {
        if (CockpitLayoutSpec.PRESET_PARKED_LOUNGE.equals(id)) return "休憩";
        if (CockpitLayoutSpec.PRESET_NAV_FOCUS.equals(id)) return "导航";
        if (CockpitLayoutSpec.PRESET_PILOT_COMPANION.equals(id)) return "伴驾";
        if (CockpitLayoutSpec.PRESET_MUSIC_THEATER.equals(id)) return "剧场";
        if (CockpitLayoutSpec.PRESET_EV_GEEK.equals(id)) return "极客";
        return "三栏";
    }

    private TextView pill(String text, float sp) {
        TextView t = tv(text, sp, HanSpace.textPrimary(light), true);
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        t.setGravity(Gravity.CENTER);
        t.setPadding(px(10), 0, px(10), 0);
        t.setBackground(round(HanSpace.pill(light), 12, HanSpace.pillEdge(light)));
        return t;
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

    private LinearLayout.LayoutParams dockLp(int w, float leftDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(w, px(36));
        lp.leftMargin = px(leftDp);
        return lp;
    }

    private int px(float dp) { return Math.round(dp * k); }
}
