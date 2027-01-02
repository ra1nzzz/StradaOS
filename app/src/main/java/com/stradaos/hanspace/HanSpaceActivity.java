package com.stradaos.hanspace;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.ClipData;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.res.Configuration;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.MediaStore;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * HanSpace 4.0 — Dedicated BYD Han DM-i (DiLink 4.0) Flagship Cockpit Activity (DEC-01).
 *
 * Replaces the legacy 23,326-line multi-theme StradaOS Main Activity with a focused L5
 * Composition Root tailored exclusively for the 2022 BYD Han 15.6" rotating screen:
 * - Full-bleed Concept A Fluid Glass stage ({@link HanSpaceView} + {@link LiveMapView})
 * - BYD DiLink HAL, Shizuku autoservice, AutoNavi TBT/HUD, DSHGO AI Copilot & Whale avatar
 * - Unified MediaSession ({@link MediaWatcher}) + broadcast ({@link NowPlaying}) + online cover art
 * - Adaptive 1920x1080 landscape <-> 1080x1920 portrait rotation with zero AlertDialog popups
 *
 * Pure Java 8 / minSdk 16 compatible.
 */
public class HanSpaceActivity extends Activity {

    private static final int SDK = Build.VERSION.SDK_INT;
    private static final int REQ_DSHGO_VOICE = 91;
    private static final int REQ_WALL_VIDEO = 92;
    private static final int REQ_AUDIO_PERM = 93;
    private static final int REQ_AVATAR_IMAGE = 94;
    private static final int REQ_WALL_IMAGE = 95;

    // BYD Han default seed coordinates (Shenzhen) when GPS has no initial fix
    private static final double DEFAULT_LAT = 22.5431;
    private static final double DEFAULT_LON = 114.0579;
    private static final long WEATHER_REFRESH_MS = 25L * 60L * 1000L;

    private static final String[] CHINA_NAV_PKGS = {
        "com.autonavi.amapauto",
        "com.byd.automap",
        "com.byd.launchermap",
        "com.byd.naviauto",
        "com.autonavi.minimap",
        "com.baidu.BaiduMap.auto",
        "com.baidu.BaiduMap",
        "com.tencent.map"
    };

    private static final String[] CHINA_MUSIC_PKGS = {
        "com.luna.music.car",
        "com.luna.music",
        "cn.kuwo.kwmusiccar",
        "com.tencent.qqmusiccar",
        "com.netease.cloudmusic.iot",
        "com.kugou.android.auto",
        "com.tencent.qqmusic",
        "com.netease.cloudmusic",
        "com.byd.music",
        "com.byd.avc.music"
    };

    private SharedPreferences prefs;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private FrameLayout root;
    private FrameLayout stageHost;

    private HanSpaceView hanSpaceView;
    private LiveMapView liveMap;
    private BydCockpitPanel bydCockpitPanel;
    private DshGoPanel dshGoPanel;
    private View screenOffOverlay;

    private float scale = 1f;
    private boolean portrait = false;
    private boolean lightMode = false;
    private int builtW = 0;
    private int builtH = 0;

    // Immersive size-storm circuit breaker
    private long stormStartMs = 0L;
    private int stormCount = 0;
    private boolean noImmersive = false;

    // BYD HAL & AutoNavi HUD state
    private boolean bydStarted = false;

    // Location, Navigation & Weather state
    private LocationManager lm;
    private boolean gpsOn = false;
    private double wLat = Double.NaN;
    private double wLon = Double.NaN;
    private long lastFixAt = 0L;
    private long locSavedAt = 0L;
    private float stableBearing = Float.NaN;
    private float lastSpeedKmh = 0f;
    private boolean lastGpsOk = false;
    private long weatherFetchedAt = 0L;
    private Weather.Now weatherNow;

    // Unified Media playback state
    private MediaWatcher mediaWatcher;
    private NowPlaying nowPlaying;
    private String curTitle, curArtist, curSource, curOrigin;
    private Bitmap curArt;
    private String coverAsked, coverKey;
    private Bitmap coverArt;
    private Boolean playingState;
    private long durMs = -1L;
    private long posBaseMs = 0L;
    private long posBaseAt = 0L;
    private boolean posKnown = false;

    private boolean timeReceiverRegistered = false;

    // ───────────────────────── Lifecycle ─────────────────────────

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        // Attach L5 BYD observer coordinator & diagnostics before UI construction
        try { BydVehicleCoordinator.attach(getApplicationContext()); } catch (Throwable ignored) { }
        Guard.install(this);
        Guard.startWatchdog();
        Net.init(getApplicationContext());

        requestWindowFeature(Window.FEATURE_NO_TITLE);
        getWindow().setFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN, WindowManager.LayoutParams.FLAG_FULLSCREEN);

        prefs = HanPrefs.open(this);
        try {
            HanConfigVault.VaultResult restored = HanConfigVault.restoreIfNeeded(this);
            if (restored != null && restored.ok && restored.restored) {
                DshGoMemoryClient.reloadLocalStore(this);
                toast("已自动恢复本地备份配置（" + restored.summary + "）");
            }
        } catch (Throwable ignored) { }
        I18n.init(this, prefs);
        Mirage.init(this, prefs);
        ensureDefaultPrefs();
        syncVisualRuntimeState();

        getWindow().setBackgroundDrawable(new ColorDrawable(HanDesignTokens.bgCanvas(lightMode)));

        lm = (LocationManager) getSystemService(LOCATION_SERVICE);
        LiveMapView.speedSrc = new LiveMapView.Speed() {
            public float kmh() {
                BydHal.Snapshot snap = BydHal.lastSnapshot();
                if (snap != null && snap.speedKmh != null) return snap.speedKmh.floatValue();
                return lastGpsOk ? lastSpeedKmh : Float.NaN;
            }
        };
        LiveMapView.headingUp = prefs.getBoolean("map_heading", false);
        LiveMapView.carLow = prefs.getInt("map_car_pos", 0) == 1;
        LiveMapView.tilt3d = prefs.getBoolean("map_tilt", true);
        if (Nav.restore(this)) {
            LiveMapView.headingUp = true;
        }

        root = new FrameLayout(this) {
            @Override
            protected void onSizeChanged(int w, int h, int oldw, int oldh) {
                super.onSizeChanged(w, h, oldw, oldh);
                if (w > 0 && h > 0 && (w != builtW || h != builtH)) {
                    // Ignore BYD's 90px system status/nav bar transiently showing/hiding on HOME press
                    // so we never tear down HanSpaceView or orphan an active live Center Nav VirtualDisplay!
                    if (builtW > 0 && builtH > 0 && w == builtW && Math.abs(h - builtH) <= 130) {
                        immersive();
                        return;
                    }
                    builtW = w;
                    builtH = h;
                    checkSizeStorm(w, h);
                    final int fw = w, fh = h;
                    post(new Runnable() {
                        public void run() { rebuildStage(fw, fh); }
                    });
                }
            }
        };
        root.setBackgroundColor(HanDesignTokens.bgCanvas(lightMode));
        setContentView(root);

        try { BydAdbKeeper.applyOnBootOrLaunch(this); } catch (Throwable ignored) { }
        DshGoCarBinder.bind(this);
        startByd();
        DshGoService.ensureStarted(this);

        initMediaPipelines();
        registerTimeReceiver();
        handleDebugIntent(getIntent());

        ui.postDelayed(new Runnable() {
            public void run() {
                if (isFinishing()) return;
                try {
                    HanOtaUpdater.maybeAutoCheckQuietly(HanSpaceActivity.this, new HanOtaUpdater.CheckCallback() {
                        public void onResult(HanOtaUpdater.CheckResult res) {
                            if (isFinishing() || res == null || !res.hasUpdate || res.release == null) return;
                            toast("发现汉Space 新版本 v" + res.release.versionName + "，可在「设置 → 更新与配置备份」一键升级");
                        }
                    });
                } catch (Throwable ignored) { }
            }
        }, 6000L);
    }

    @Override
    protected void onResume() {
        super.onResume();
        immersive();
        try { HanFloatingCapsuleService.setHanSpaceForeground(this, true); } catch (Throwable ignored) { }
        try {
            HanConfigVault.VaultResult vr = HanConfigVault.restoreIfNeeded(this);
            if (vr != null && vr.ok && vr.restored) {
                DshGoMemoryClient.reloadLocalStore(this);
                DshGoService.reloadConfig(this);
                toast("已自动恢复本地备份配置（" + vr.summary + "）");
            }
        } catch (Throwable ignored) { }
        if (mediaWatcher != null && SDK >= 21) {
            try { mediaWatcher.refresh(); } catch (Throwable ignored) { }
        }
        try { MediaListener.syncActiveNotifications(); } catch (Throwable ignored) { }
        try { NotifArt.pollNavOverlayNow(); } catch (Throwable ignored) { }
        try {
            HanWindowBridge.ensureConnectedAsync(this);
            final boolean wantGuard = !prefs.getBoolean(NotifArt.PREF_HOME_GUARD_USER_OFF, false);
            final Context appCtxGuard = getApplicationContext() != null ? getApplicationContext() : this;
            new Thread(new Runnable() {
                public void run() {
                    HanWindowBridge.configureHomeGuard(appCtxGuard, wantGuard, 0L);
                }
            }, "HanHomeGuardSync").start();
        } catch (Throwable ignored) { }
        pollBydNavLogAsync();
        startGps();
        if (hanSpaceView != null) {
            hanSpaceView.updateClock(new Date());
            hanSpaceView.refreshAll();
            updateNavHud();
            try {
                String returnNavPkg = NotifArt.consumePendingReturnNavPkg();
                if (returnNavPkg != null && returnNavPkg.length() > 0) {
                    hanSpaceView.showCenterNavFloat(returnNavPkg);
                } else if (hanSpaceView.isCenterNavFloatVisible()) {
                    hanSpaceView.onHostResume();
                } else if (HanAppWindowPolicy.isNavHomeFloatEnabled(this) && HanWindowBridge.isReady(this)) {
                    // Fallback detection when AccessibilityService is unbound/disabled: inspect the stack right behind HanSpace
                    final Context appCtx = getApplicationContext() != null ? getApplicationContext() : this;
                    final String myPkg = getPackageName();
                    new Thread(new Runnable() {
                        public void run() {
                            final String prevPkg = HanWindowBridge.getPreviousDisplay0Package(appCtx, myPkg);
                            if (HanAppWindowPolicy.isNavigationApp(prevPkg)) {
                                ui.post(new Runnable() {
                                    public void run() {
                                        if (!isFinishing() && hanSpaceView != null && !hanSpaceView.isCenterNavFloatVisible()) {
                                            hanSpaceView.showCenterNavFloat(prevPkg);
                                        }
                                    }
                                });
                            }
                        }
                    }, "HanNavReturnFallback").start();
                }
            } catch (Throwable ignored) { }
        }
        try { ChinaCarNav.requestGuideInfo(this); } catch (Throwable ignored) { }
        maybeRefreshWeather(false);
        ui.removeCallbacks(clockAndProgressTick);
        ui.post(clockAndProgressTick);
    }

    @Override
    protected void onPause() {
        super.onPause();
        ui.removeCallbacks(clockAndProgressTick);
        ui.removeCallbacks(gpsStopDelayed);
        ui.postDelayed(gpsStopDelayed, 4000L);
        if (!isFinishing()) {
            try { HanFloatingCapsuleService.setHanSpaceForeground(this, false); } catch (Throwable ignored) { }
        } else {
            try { HanFloatingCapsuleService.hide(this); } catch (Throwable ignored) { }
        }
    }

    @Override
    protected void onStop() {
        super.onStop();
        if (hanSpaceView != null) {
            try { hanSpaceView.onHostStop(); } catch (Throwable ignored) { }
        }
    }

    @Override
    protected void onDestroy() {
        ui.removeCallbacksAndMessages(null);
        stopGps();
        stopByd();
        if (timeReceiverRegistered) {
            try { unregisterReceiver(timeReceiver); } catch (Throwable ignored) { }
            timeReceiverRegistered = false;
        }
        NotifArt.listener = null;
        NotifArt.navReturnListener = null;
        HanAppLauncher.setCenterNavReleaseHook(null);
        if (hanSpaceView != null) {
            try { hanSpaceView.closeCenterNavFloat(false); } catch (Throwable ignored) { }
        }
        LiveMapView.speedSrc = null;
        if (mediaWatcher != null) {
            try { mediaWatcher.stop(); } catch (Throwable ignored) { }
            mediaWatcher = null;
        }
        if (nowPlaying != null) {
            try { nowPlaying.stop(); } catch (Throwable ignored) { }
            nowPlaying = null;
        }
        if (dshGoPanel != null) {
            try { dshGoPanel.destroy(); } catch (Throwable ignored) { }
            dshGoPanel = null;
        }
        if (hanSpaceView != null) {
            try { hanSpaceView.release(); } catch (Throwable ignored) { }
            hanSpaceView = null;
        }
        super.onDestroy();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        closeDrawers();
        if (intent != null && intent.getBooleanExtra("hanspace_from_home", false)) {
            if (HanAppFloatService.hasExpandedFloat()) {
                HanAppFloatService.minimizeActive();
            }
        }
        handleDebugIntent(intent);
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) immersive();
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        // Orientation / screen-size changes are handled deterministically once root.onSizeChanged fires;
        // handle system dark/light theme changes immediately here.
        if ("system".equals(prefs.getString("theme_mode", "dark"))) {
            boolean wasLight = lightMode;
            syncVisualRuntimeState();
            if (wasLight != lightMode && builtW > 0 && builtH > 0) {
                rebuildStage(builtW, builtH);
            }
        }
    }

    @Override
    public void onBackPressed() {
        if (screenOffOverlay != null) {
            handleScreenControl("screen_on", 0, "");
            return;
        }
        if (dshGoPanel != null && dshGoPanel.isOpen()) {
            dshGoPanel.close();
            return;
        }
        if (bydCockpitPanel != null && bydCockpitPanel.isOpen()) {
            bydCockpitPanel.close();
            return;
        }
        if (liveMap != null && liveMap.isExploring()) {
            liveMap.follow();
            if (hanSpaceView != null) hanSpaceView.onMapExploreChanged(false);
        }
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (event != null && event.getRepeatCount() == 0
                && keyCode == KeyEvent.KEYCODE_VOLUME_MUTE
                && BydAutomationEngine.isVolumeKnobPauseEnabled(this)) {
            sendMediaKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE);
            return true;
        }
        if (prefs != null && event != null && event.getRepeatCount() == 0
                && prefs.getBoolean(BydCabinAutomation.PREF_SW_VOICE_ASSIST, true)) {
            // 231=KEYCODE_VOICE_ASSIST, 219=KEYCODE_ASSIST, 84=KEYCODE_SEARCH, 320/328=BYD DiLink mic buttons
            if (keyCode == 231 || keyCode == 219 || keyCode == KeyEvent.KEYCODE_SEARCH
                    || keyCode == 320 || keyCode == 328) {
                if (hanSpaceView != null) hanSpaceView.wakeFromHardwareButton();
                else openDshGoPanel();
                return true;
            }
        }
        return super.onKeyDown(keyCode, event);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        boolean granted = grantResults != null && grantResults.length > 0
            && grantResults[0] == PackageManager.PERMISSION_GRANTED;
        if (requestCode == REQ_AUDIO_PERM) {
            toast(granted ? "已授予权限，语音待命与定位已刷新" : "未授予所需权限，可在权限向导中重试");
            if (granted && hanSpaceView != null) hanSpaceView.reloadWakeConfig();
            if (granted) {
                stopGps();
                startGps();
                seedLastLocation();
                try {
                    HanConfigVault.VaultResult vr = HanConfigVault.restoreIfNeeded(this);
                    if (vr != null && vr.ok && vr.restored) {
                        DshGoMemoryClient.reloadLocalStore(this);
                        DshGoService.reloadConfig(this);
                        toast("已自动恢复本地备份配置（" + vr.summary + "）");
                    } else if (HanConfigVault.hasLocalCredentials(prefs)) {
                        HanConfigVault.backupAsync(this);
                    }
                } catch (Throwable ignored) { }
            }
        }
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (res != RESULT_OK || data == null) return;
        if (req == REQ_DSHGO_VOICE) {
            if (dshGoPanel != null) {
                ArrayList<String> matches = data.getStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS);
                if (matches != null && !matches.isEmpty()) dshGoPanel.onVoiceResult(matches.get(0));
            }
        } else if (req == REQ_WALL_VIDEO) {
            final Uri uri = extractPickedUri(data);
            if (uri == null) {
                toast("未获取到视频文件，请重试");
                return;
            }
            if (SDK >= 19) {
                try {
                    getContentResolver().takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
                } catch (Throwable ignored) { }
            }
            importVideoWallpaperAsync(uri);
        } else if (req == REQ_WALL_IMAGE) {
            final Uri uri = extractPickedUri(data);
            if (uri == null) {
                toast("未获取到图片文件，请重试");
                return;
            }
            saveOwnWallpaperAsync(new CarPhoto.Opener() {
                public InputStream open() throws Exception { return getContentResolver().openInputStream(uri); }
            });
        } else if (req == REQ_AVATAR_IMAGE) {
            final Uri uri = extractPickedUri(data);
            if (uri == null) return;
            saveCustomAvatarAsync(new CarPhoto.Opener() {
                public InputStream open() throws Exception { return getContentResolver().openInputStream(uri); }
            });
        }
    }

    // ───────────────────────── Stage Construction & Visual State ─────────────────────────

    private void ensureDefaultPrefs() {
        if (prefs == null) return;
        SharedPreferences.Editor ed = prefs.edit();
        boolean dirty = false;
        if (prefs.getInt("map_provider", 0) == 0) {
            ed.putInt("map_provider", 7); // AutoNavi China tiles
            dirty = true;
        }
        if (!prefs.contains("map_tilt")) {
            ed.putBoolean("map_tilt", true);
            dirty = true;
        }
        if (!prefs.contains("boot_open")) {
            ed.putBoolean("boot_open", true);
            dirty = true;
        }
        if (!prefs.contains(HanPrefs.KEY_HIDE_NAVBAR)) {
            ed.putBoolean(HanPrefs.KEY_HIDE_NAVBAR, true);
            dirty = true;
        }
        if (dirty) ed.apply();
    }

    private void syncVisualRuntimeState() {
        String mode = prefs.getString("theme_mode", "dark");
        if ("light".equals(mode)) {
            lightMode = true;
        } else if ("system".equals(mode)) {
            int uiNight = getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
            lightMode = uiNight != Configuration.UI_MODE_NIGHT_YES;
        } else {
            lightMode = false;
        }

        String mapMode = prefs.getString("map_mode", "same");
        boolean mapLight = "light".equals(mapMode) || ("same".equals(mapMode) && lightMode);
        int mapStyle = mapLight ? MapStyle.day(prefs) : MapStyle.night(prefs);

        int fs = prefs.getInt("font_size", 1);
        float fontScale = fs == 0 ? 0.9f : fs == 2 ? 1.12f : fs == 3 ? 1.25f : 1.0f;

        int accent = prefs.getBoolean("hanspace_custom_accent", false)
            ? prefs.getInt("accent_color", HanSpace.SAPPHIRE)
            : HanSpace.SAPPHIRE;
        if (accent == 0xFFFE3211 || (accent & 0x00FFFFFF) == 0) accent = HanSpace.SAPPHIRE;

        HanDesignTokens.setRuntimeState(lightMode, mapLight, mapStyle, fontScale, accent);
    }

    private static float computeScale(int w, int h, boolean vertical) {
        if (w <= 0 || h <= 0) return 1f;
        return vertical ? (w / 720f) : Math.min(w / 1024f, h / 600f);
    }

    private void rebuildStage(int w, int h) {
        if (isFinishing() || root == null || w <= 0 || h <= 0) return;
        syncVisualRuntimeState();

        portrait = h >= w * 1.05f;
        scale = computeScale(w, h, portrait);

        final String restoreCenterNavPkg = hanSpaceView != null ? hanSpaceView.getHostedCenterNavPkg() : "";
        if (hanSpaceView != null) {
            try { hanSpaceView.closeCenterNavFloat(false); } catch (Throwable ignored) { }
            try { hanSpaceView.release(); } catch (Throwable ignored) { }
            hanSpaceView = null;
        }
        if (dshGoPanel != null) {
            try { dshGoPanel.destroy(); } catch (Throwable ignored) { }
            dshGoPanel = null;
        }
        if (bydCockpitPanel != null) {
            try { bydCockpitPanel.closeNow(); } catch (Throwable ignored) { }
            bydCockpitPanel = null;
        }
        screenOffOverlay = null;
        root.removeAllViews();
        root.setBackgroundColor(HanDesignTokens.bgCanvas(lightMode));

        stageHost = new FrameLayout(this);
        root.addView(stageHost, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        if (prefs.getBoolean("map_live", true)) {
            liveMap = new LiveMapView(this, scale, 0f);
            liveMap.soft = false;
            liveMap.setOwnButtons(false);
            liveMap.setDragExplores(true);
            liveMap.exploreListener = new LiveMapView.Listener() {
                public void onExplore(boolean on) {
                    if (hanSpaceView != null) hanSpaceView.onMapExploreChanged(on);
                }
            };
            liveMap.setOnLongClickListener(new View.OnLongClickListener() {
                public boolean onLongClick(View v) {
                    double[] p = liveMap != null ? liveMap.pressedLatLon() : null;
                    if (p != null) showNavHereSheet(p[0], p[1]);
                    else showMapDiagSheet();
                    return true;
                }
            });
            seedLastLocation();
        } else {
            liveMap = null;
            seedLastLocation();
        }

        hanSpaceView = new HanSpaceView(this, scale, portrait, lightMode, HanDesignTokens.accentColor());
        hanSpaceView.setHost(buildHanSpaceHost());
        hanSpaceView.attachMapView(liveMap);
        HanAppLauncher.setCenterNavReleaseHook(new HanAppLauncher.CenterNavReleaseHook() {
            public boolean releaseIfHosting(String pkg) {
                return hanSpaceView != null && hanSpaceView.releaseCenterNavIfHosting(pkg);
            }
        });
        NotifArt.navReturnListener = new NotifArt.NavReturnListener() {
            public void onReturnedFromNav(final String navPkg) {
                ui.post(new Runnable() {
                    public void run() {
                        if (isFinishing() || hanSpaceView == null) return;
                        String consumed = NotifArt.consumePendingReturnNavPkg();
                        String target = (consumed != null && consumed.length() > 0) ? consumed : navPkg;
                        if (target != null && target.length() > 0) {
                            hanSpaceView.showCenterNavFloat(target);
                        }
                    }
                });
            }
        };
        try { HanWindowBridge.ensureConnectedAsync(this); } catch (Throwable ignored) { }
        stageHost.addView(hanSpaceView, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        hanSpaceView.updateClock(new Date());
        if (weatherNow != null) hanSpaceView.updateWeather(weatherNow);
        hanSpaceView.updateSpeedKmh(lastGpsOk ? lastSpeedKmh : 0f);
        maybeRefreshWeather(false);
        renderTrack();
        updateNavHud();
        if (restoreCenterNavPkg != null && restoreCenterNavPkg.length() > 0) {
            ui.postDelayed(new Runnable() {
                public void run() {
                    if (!isFinishing() && hanSpaceView != null && !hanSpaceView.isCenterNavFloatVisible()) {
                        hanSpaceView.showCenterNavFloat(restoreCenterNavPkg);
                    }
                }
            }, 220L);
        }
    }

    private HanSpaceView.Host buildHanSpaceHost() {
        return new HanSpaceView.Host() {
            public void onOpenSettings() {
                if (hanSpaceView != null) hanSpaceView.openSettingsSheet(0);
            }
            public void onOpenApps() {
                if (hanSpaceView != null) hanSpaceView.openAppCenterSheet();
            }
            public void onOpenBydCockpit() { openBydCockpit(); }
            public void onToggleBydCockpit() { toggleBydCockpit(); }
            public void onOpenDshGoPanel() { openDshGoPanel(); }
            public void onOpenNavSearch() {
                if (hanSpaceView != null) hanSpaceView.openNavSheet();
            }
            public void onOpenAmapApp() {
                String p = firstInstalled(CHINA_NAV_PKGS);
                if (p != null && launchPkg(p)) return;
                if (hanSpaceView != null) hanSpaceView.openNavSheet();
            }
            public void onOpenMusicApp() { openMusicApp(); }
            public void onMediaKey(int keyCode) { sendMediaKey(keyCode); }
            public void onShowMapDiag() { showMapDiagSheet(); }
            public void onDemoModeToggled(boolean on) {
                startByd();
                if (hanSpaceView != null) hanSpaceView.refreshAll();
            }
            public void onPickCustomWallpaperImage() { openLocalImageWallpaperSheet(); }
            public void onPickCustomWallpaperVideo() { openLocalVideoWallpaperSheet(); }
            public void onPickCustomAvatarImage() { pickImage(REQ_AVATAR_IMAGE, "选择大肥鱼自定义形象图片"); }
            public void onScreenControl(String action, int value, String orientation) {
                handleScreenControl(action, value, orientation);
            }
            public void onOpenSetupWizard() { showBydPermissionWizard(); }
            public void onReturnFactoryHome() { openFactoryLauncher(); }
            public void onRunInternalSearch(String query) { runInternalMapSearch(query); }
            public void onThemeLightModeChanged(boolean preferLight) {
                prefs.edit().putString("theme_mode", preferLight ? "light" : "dark").apply();
                if (builtW > 0 && builtH > 0) rebuildStage(builtW, builtH);
            }
        };
    }

    // ───────────────────────── BYD HAL, Cockpit & DSHGO Drawers ─────────────────────────

    private final BydHal.Listener bydListener = new BydHal.Listener() {
        public void onSnapshot(BydHal.Snapshot s) {
            ui.post(new Runnable() {
                public void run() {
                    if (hanSpaceView != null) hanSpaceView.refreshAll();
                }
            });
        }
    };

    private final ChinaCarNav.HudListener bydHudListener = new ChinaCarNav.HudListener() {
        public void onHudUpdate(final ChinaCarNav.HudState state) {
            ui.post(new Runnable() {
                public void run() {
                    renderExternalNavHud(state);
                }
            });
        }
    };

    private void renderExternalNavHud(ChinaCarNav.HudState state) {
        if (hanSpaceView == null) return;
        if (state != null && state.navigating) {
            String arrow = (state.maneuverArrow != null && state.maneuverArrow.trim().length() > 0)
                ? state.maneuverArrow : "↑";
            String dist = state.segRemainDisM > 0 ? (state.segRemainDisM >= 1000
                ? String.format(Locale.US, "%.1f km", state.segRemainDisM / 1000f)
                : state.segRemainDisM + " m") : "";
            String street = (state.nextRoadName != null && state.nextRoadName.trim().length() > 0)
                ? state.nextRoadName.trim()
                : ((state.curRoadName != null && state.curRoadName.trim().length() > 0)
                    ? state.curRoadName.trim() : "高德导航中");
            String eta = (state.etaText != null && state.etaText.trim().length() > 0)
                ? state.etaText.trim()
                : ChinaCarNav.formatRemainSummary(state.routeRemainDisM, state.routeRemainTimeS);
            hanSpaceView.updateNavHudRich(state, arrow, dist, street, eta, state.limitedSpeedKmh);
        } else {
            hanSpaceView.updateNavHud("", "", "", "", 0);
            BydClusterHudBridge.clearHud(HanSpaceActivity.this);
        }
    }

    private void startByd() {
        if (bydStarted) return;
        bydStarted = true;
        try { BydVehicleCoordinator.attach(getApplicationContext()); } catch (Throwable ignored) { }
        try { BydHal.addListener(bydListener); } catch (Throwable e) { Guard.log("BYD HAL: " + e); }
        try { ChinaCarNav.registerHudReceiver(this, bydHudListener); } catch (Throwable ignored) { }
        try { BydHal.readSnapshot(this); } catch (Throwable ignored) { }
    }

    private void stopByd() {
        if (!bydStarted) return;
        bydStarted = false;
        try { BydHal.removeListener(bydListener); } catch (Throwable ignored) { }
        try { ChinaCarNav.unregisterHudReceiver(this); } catch (Throwable ignored) { }
    }

    private void toggleBydCockpit() {
        if (bydCockpitPanel != null && bydCockpitPanel.isOpen()) {
            bydCockpitPanel.close();
            return;
        }
        openBydCockpit();
    }

    private void openBydCockpit() {
        if (bydCockpitPanel != null && bydCockpitPanel.isOpen()) {
            bydCockpitPanel.refresh();
            return;
        }
        if (dshGoPanel != null && dshGoPanel.isOpen()) dshGoPanel.closeNow();
        if (root == null || root.getWidth() <= 0 || scale <= 0f) return;
        // BydCockpitPanel expects raw pixel dimensions for boardW/boardH (P1 #3)
        float bwPx = root.getWidth();
        float bhPx = root.getHeight();
        if (bydCockpitPanel == null) {
            bydCockpitPanel = new BydCockpitPanel(this, scale, bwPx, bhPx, true, new BydCockpitPanel.Host() {
                public View backdrop() { return root; }
                public void onClosed() {
                    if (hanSpaceView != null) hanSpaceView.refreshAll();
                }
            });
            root.addView(bydCockpitPanel, BydCockpitPanel.match());
        } else {
            bydCockpitPanel.resize(bwPx, bhPx);
        }
        bydCockpitPanel.refresh();
        bydCockpitPanel.open();
    }

    private void openDshGoPanel() {
        if (dshGoPanel != null && dshGoPanel.isOpen()) {
            dshGoPanel.refreshHeader();
            return;
        }
        DshGoCarBinder.bind(this);
        DshGoService.ensureStarted(this);
        if (bydCockpitPanel != null && bydCockpitPanel.isOpen()) bydCockpitPanel.closeNow();
        if (root == null || root.getWidth() <= 0 || scale <= 0f) return;
        if (dshGoPanel == null) {
            dshGoPanel = new DshGoPanel(this, scale, root.getWidth() / scale, root.getHeight() / scale, false,
                new DshGoPanel.Host() {
                    public View backdrop() { return root; }
                    public void onClosed() { }
                    public void requestVoiceInput() { requestSystemVoiceInput(); }
                    public void openSettings() {
                        if (dshGoPanel != null && dshGoPanel.isOpen()) dshGoPanel.closeNow();
                        if (hanSpaceView != null) hanSpaceView.openSettingsSheet(1);
                    }
                });
            root.addView(dshGoPanel, DshGoPanel.match());
        }
        dshGoPanel.refreshHeader();
        dshGoPanel.open();
    }

    private void closeDrawers() {
        if (dshGoPanel != null && dshGoPanel.isOpen()) dshGoPanel.closeNow();
        if (bydCockpitPanel != null && bydCockpitPanel.isOpen()) bydCockpitPanel.closeNow();
    }

    private void requestSystemVoiceInput() {
        try {
            Intent i = new Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
            i.putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
            i.putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE, "zh-CN");
            i.putExtra(android.speech.RecognizerIntent.EXTRA_PROMPT, "请说出您的指令");
            startActivityForResult(i, REQ_DSHGO_VOICE);
        } catch (Throwable e) {
            toast("此车机未安装系统语音识别服务");
        }
    }

    private void showBydPermissionWizard() {
        BydSetupWizardDialog.show(this, scale, lightMode, new BydSetupWizardDialog.Host() {
            public void onRequestRuntimePermissions(String[] perms) {
                if (perms == null || perms.length == 0) return;
                if (SDK >= 23) {
                    try {
                        requestPermissions(perms, REQ_AUDIO_PERM);
                    } catch (Throwable e) {
                        toast("无法弹出系统权限请求，请前往应用详情页开启");
                        BydCarActions.openAppDetails(HanSpaceActivity.this);
                    }
                } else {
                    toast("当前系统版本无需运行时动态授权");
                }
            }

            public void onOpenVoiceSettings() {
                if (hanSpaceView != null) hanSpaceView.openSettingsSheet(1);
            }

            public void onTestWakeWord() {
                if (hanSpaceView != null) hanSpaceView.openWakeTestFromWizard();
            }
        });
    }

    // ───────────────────────── GPS, Map, Navigation & Weather ─────────────────────────

    private final Runnable gpsStopDelayed = new Runnable() {
        public void run() { stopGps(); }
    };

    private final LocationListener gpsListener = new LocationListener() {
        public void onLocationChanged(Location l) { onLocationFix(l, true); }
        public void onStatusChanged(String p, int st, Bundle ex) { }
        public void onProviderEnabled(String p) { }
        public void onProviderDisabled(String p) { }
    };

    private final LocationListener netListener = new LocationListener() {
        public void onLocationChanged(Location l) {
            if (SystemClock.elapsedRealtime() - lastFixAt > 8000L) onLocationFix(l, false);
        }
        public void onStatusChanged(String p, int st, Bundle ex) { }
        public void onProviderEnabled(String p) { }
        public void onProviderDisabled(String p) { }
    };

    private void startGps() {
        ui.removeCallbacks(gpsStopDelayed);
        if (gpsOn || lm == null) return;
        boolean startedAny = false;
        try {
            lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, gpsListener);
            startedAny = true;
        } catch (Throwable ignored) { }
        try {
            lm.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 10000L, 0f, netListener);
            startedAny = true;
        } catch (Throwable ignored) { }
        gpsOn = startedAny;
        if (!startedAny) {
            lastGpsOk = false;
            lastSpeedKmh = 0f;
            if (hanSpaceView != null) hanSpaceView.updateSpeedKmh(0f);
        }
    }

    private void stopGps() {
        ui.removeCallbacks(gpsStopDelayed);
        gpsOn = false;
        if (lm == null) return;
        try { lm.removeUpdates(gpsListener); } catch (Throwable ignored) { }
        try { lm.removeUpdates(netListener); } catch (Throwable ignored) { }
    }

    private void onLocationFix(Location l, boolean fromGps) {
        if (!isValidLocation(l)) return;
        if (fromGps) lastFixAt = SystemClock.elapsedRealtime();
        wLat = l.getLatitude();
        wLon = l.getLongitude();
        saveLocation(l);
        float kmh = l.hasSpeed() ? l.getSpeed() * 3.6f : 0f;
        lastGpsOk = true;
        lastSpeedKmh = kmh;
        DshGoCarBinder.updateEnvironment(wLat, wLon, weatherNow != null ? weatherNow.temp : Double.NaN);
        if (hanSpaceView != null) hanSpaceView.updateSpeedKmh(kmh);
        feedMap(l);
        maybeRefreshWeather(false);
    }

    private void seedLastLocation() {
        Location best = null;
        if (lm != null) {
            String[] providers = {LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER, "passive"};
            for (int i = 0; i < providers.length; i++) {
                try {
                    Location l = lm.getLastKnownLocation(providers[i]);
                    if (isValidLocation(l) && (best == null || l.getTime() > best.getTime())) best = l;
                } catch (Throwable ignored) { }
            }
        }
        if (best != null) {
            feedMap(best);
            return;
        }
        Location saved = loadSavedLocation();
        double lat = saved != null ? saved.getLatitude() : DEFAULT_LAT;
        double lon = saved != null ? saved.getLongitude() : DEFAULT_LON;
        if (Double.isNaN(wLat) || Double.isNaN(wLon)) {
            wLat = lat;
            wLon = lon;
        }
        DshGoCarBinder.updateEnvironment(wLat, wLon, weatherNow != null ? weatherNow.temp : Double.NaN);
        if (liveMap != null && !liveMap.hasFix()) {
            liveMap.setPosition(lat, lon, Float.NaN, 0f);
        }
    }

    private void feedMap(Location l) {
        if (!isValidLocation(l)) return;
        wLat = l.getLatitude();
        wLon = l.getLongitude();
        Nav.noteFix(l);
        if (Nav.active != null) {
            Nav.onLocation(this, l, false, new Runnable() {
                public void run() {
                    if (Nav.active == null) {
                        LiveMapView.headingUp = prefs.getBoolean("map_heading", false);
                        toast("已到达目的地");
                    }
                    updateNavHud();
                    if (liveMap != null) liveMap.invalidate();
                }
            });
            updateNavHud();
        }
        try { RoadInfo.update(this, l); } catch (Throwable ignored) { }
        if (liveMap == null) return;
        float kmh = l.hasSpeed() ? l.getSpeed() * 3.6f : 0f;
        float br = stableBearing = smoothBearing(stableBearing, l.hasBearing() ? l.getBearing() : Float.NaN, kmh);
        liveMap.setPosition(l.getLatitude(), l.getLongitude(), br, kmh);
        if (LiveMapView.roadLabel) RoadName.update(this, l.getLatitude(), l.getLongitude(), br);
        CrossNames.update(l.getLatitude(), l.getLongitude(), l.hasBearing() && kmh > 4f ? l.getBearing() : Float.NaN, kmh);
        // Never mutate liveMap visibility here; HanSpaceView.syncBackdropVisibility() is SSOT (P0 #1).
    }

    /** Pure mapper from internal Nav.Step.icon (0..9) to arrow glyph (P0 #2 safety fix). */
    static String mapInternalNavIconToArrow(int icon) {
        switch (icon) {
            case 1: return "↗";
            case 2: return "→";
            case 3: return "↘";
            case 4: return "↶";
            case 5: return "↙";
            case 6: return "←";
            case 7: return "↖";
            case 8: return "⟳";
            case 9: return "⚑";
            default: return "↑";
        }
    }

    private void updateNavHud() {
        if (hanSpaceView == null) return;
        Nav.Route r = Nav.active;
        if (r == null) {
            ChinaCarNav.HudState ext = ChinaCarNav.lastHud;
            if (ext != null && ext.navigating
                    && (System.currentTimeMillis() - ext.updatedAtMs) < 120_000L) {
                renderExternalNavHud(ext);
                return;
            }
            hanSpaceView.updateNavHud("", "", "", "", 0);
            return;
        }
        Nav.Step st = Nav.currentStep();
        String arrow = st != null ? mapInternalNavIconToArrow(st.icon) : "↑";
        String dist = Nav.rerouting ? "重新规划中…"
            : Nav.offlineOffRoute ? Nav.fmtStepDist(Nav.offRouteM, false)
            : Nav.fmtStepDist(Nav.distToStepM, false);
        String street = st != null && st.instruction != null ? I18n.t(st.instruction)
            : (r.destName != null ? r.destName : "");
        String eta = Nav.fmtEta(this, Nav.remDurS, Nav.remDistM, false);
        int limit = RoadInfo.limit();
        hanSpaceView.updateNavHud(arrow, dist, street, eta, Math.max(0, limit));
    }

    private void runInternalMapSearch(String query) {
        if (query == null || query.trim().length() == 0) return;
        final String q = query.trim();
        toast("正在搜索：" + q);
        double lat = Double.isNaN(wLat) ? DEFAULT_LAT : wLat;
        double lon = Double.isNaN(wLon) ? DEFAULT_LON : wLon;
        Nav.search(this, q, lat, lon, false, new Nav.SearchCb() {
            public void onResult(final List<Nav.Place> places, final String error) {
                ui.post(new Runnable() {
                    public void run() {
                        if (isFinishing()) return;
                        if (places == null || places.isEmpty()) {
                            toast(error != null ? error : "未找到目的地：" + q);
                            return;
                        }
                        showSearchResultsSheet(q, places);
                    }
                });
            }
        });
    }

    private void showSearchResultsSheet(String query, final List<Nav.Place> places) {
        final HanModalSheet sheet = new HanModalSheet(this, "搜索结果 · " + query,
            "选择地点启动内置路线引导", lightMode, 0.62f, 0.72f);
        int count = Math.min(8, places.size());
        for (int i = 0; i < count; i++) {
            final Nav.Place p = places.get(i);
            String label = p.name + (p.sub != null && p.sub.length() > 0 ? "\n" + p.sub : "");
            LinearLayout row = HanModalSheet.iconPill(this, HanDockIcons.IconKind.NAV, label,
                HanDesignTokens.surfaceCard(lightMode), HanDesignTokens.textPrimary(lightMode),
                HanDesignTokens.hairline(lightMode), 13f);
            row.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            row.setMinimumHeight(sheet.px(52));
            row.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    sheet.dismiss();
                    startInternalNav(p);
                }
            });
            sheet.addSection(row, i == 0 ? 0 : 8);
        }
        sheet.show();
    }

    private void showNavHereSheet(final double lat, final double lon) {
        final Nav.Place p = Nav.pointPlace(lat, lon);
        if (liveMap != null) liveMap.setPin(lat, lon);
        String msg = p.name + (p.sub != null && p.sub.length() > 0 ? "\n" + p.sub : "");
        HanModalSheet.showConfirm(this, lightMode, "导航至此地点", msg, "开始导航", "取消",
            new Runnable() {
                public void run() {
                    if (liveMap != null) liveMap.setPin(Double.NaN, 0);
                    startInternalNav(p);
                }
            },
            new Runnable() {
                public void run() {
                    if (liveMap != null) liveMap.setPin(Double.NaN, 0);
                }
            });
    }

    private void startInternalNav(Nav.Place dest) {
        double lat = Double.isNaN(wLat) ? DEFAULT_LAT : wLat;
        double lon = Double.isNaN(wLon) ? DEFAULT_LON : wLon;
        toast("正在规划路线：" + dest.name);
        Nav.startRoute(this, lat, lon, dest, new Nav.RouteCb() {
            public void onRoute(final Nav.Route r, final String error) {
                ui.post(new Runnable() {
                    public void run() {
                        if (isFinishing()) return;
                        if (r == null) {
                            toast(error != null ? error : "路线规划失败");
                            return;
                        }
                        LiveMapView.headingUp = true;
                        updateNavHud();
                        if (liveMap != null) {
                            liveMap.follow();
                            liveMap.invalidate();
                        }
                    }
                });
            }
        });
    }

    private void showMapDiagSheet() {
        StringBuilder sb = new StringBuilder();
        sb.append("模糊渲染引擎：").append(HanThemeWorkshop.blurEngineStatusLabel(this));
        if (hanSpaceView != null && hanSpaceView.blurStageInfo().length() > 0) {
            sb.append(" (").append(hanSpaceView.blurStageInfo()).append(")");
        }
        sb.append("\n当前坐标：").append(Double.isNaN(wLat) ? "未定位" : String.format(Locale.US, "%.4f, %.4f", wLat, wLon));
        sb.append("\n\n").append(liveMap != null ? liveMap.diag() : "实时地图背景已关闭");
        HanModalSheet.showTextPreview(this, lightMode, "地图与渲染诊断",
            "GPS · 实时地图 · 毛玻璃引擎状态", sb.toString(), null, null);
    }

    private void maybeRefreshWeather(boolean force) {
        if (Double.isNaN(wLat) || Double.isNaN(wLon)) return;
        long now = SystemClock.elapsedRealtime();
        if (!force && weatherFetchedAt != 0L && now - weatherFetchedAt < WEATHER_REFRESH_MS) return;
        weatherFetchedAt = now;
        Weather.fetch(this, wLat, wLon, new Weather.Listener() {
            public void onWeather(final Weather.Now n, String error) {
                if (n == null) return;
                ui.post(new Runnable() {
                    public void run() {
                        weatherNow = n;
                        DshGoCarBinder.updateEnvironment(wLat, wLon, n.temp);
                        if (hanSpaceView != null) hanSpaceView.updateWeather(n);
                    }
                });
            }
        });
    }

    // ───────────────────────── Unified Media Pipeline ─────────────────────────

    private void initMediaPipelines() {
        nowPlaying = new NowPlaying(this, new NowPlaying.Listener() {
            public void onTrack(final NowPlaying.Track t) {
                ui.post(new Runnable() { public void run() { showTrack(t); } });
            }
        });
        try { nowPlaying.start(); } catch (Throwable ignored) { }

        if (SDK >= 21) {
            try {
                mediaWatcher = new MediaWatcher(this, new NowPlaying.Listener() {
                    public void onTrack(final NowPlaying.Track t) {
                        ui.post(new Runnable() { public void run() { showTrack(t); } });
                    }
                });
                mediaWatcher.start();
                final MediaWatcher mw = mediaWatcher;
                ChinaCarMedia.setMediaControllerHook(new ChinaCarMedia.MediaControllerHook() {
                    public boolean dispatchTransport(String action) {
                        return mw != null && mw.hasSession() && mw.commandAction(action);
                    }
                });
            } catch (Throwable ignored) {
                mediaWatcher = null;
            }
        }

        NotifArt.listener = new NotifArt.Listener() {
            public void onAaNotification(final Bitmap art, final List<String> texts) {
                ui.post(new Runnable() {
                    public void run() {
                        if (art != null && curTitle != null) {
                            curArt = art;
                            renderTrack();
                        }
                    }
                });
            }
        };
    }

    private void showTrack(NowPlaying.Track t) {
        if (t == null) return;
        long now = SystemClock.elapsedRealtime();

        if (t.liveLyric != null && t.liveLyric.length() > 0 && hanSpaceView != null) {
            hanSpaceView.updateLiveLyric(t.liveLyric);
        }

        boolean hasContent = t.title != null || t.artist != null;
        if (curOrigin != null && !curOrigin.equals(t.origin) && !hasContent && !t.clear) {
            if (t.artSet && t.art != null && curArt == null && curTitle != null) {
                curArt = t.art;
                renderTrack();
            }
            return;
        }

        if (t.clear) {
            if (curOrigin != null && !curOrigin.equals(t.origin)) return;
            curOrigin = null;
            curTitle = curArtist = curSource = null;
            curArt = null;
            durMs = -1L;
            posKnown = false;
            playingState = Boolean.FALSE;
            renderTrack();
            return;
        }
        if (hasContent) curOrigin = t.origin;
        boolean newTrack = t.title != null && !t.title.equals(curTitle);
        if (newTrack) {
            posBaseMs = 0L;
            posBaseAt = now;
            posKnown = true;
            durMs = -1L;
            if (!t.artSet) curArt = null;
        }
        if (t.title != null) curTitle = t.title;
        if (t.artist != null) curArtist = t.artist;
        else if (newTrack) curArtist = null;
        if (t.source != null) curSource = t.source;
        if (t.durationMs > 0L) durMs = t.durationMs;
        if (t.artSet) curArt = t.art;
        if (t.positionMs >= 0L) {
            posBaseMs = t.positionMs;
            posBaseAt = now;
            posKnown = true;
        } else {
            posBaseMs = currentTrackPosMs();
            posBaseAt = now;
        }
        if (t.playing != null) playingState = t.playing;
        renderTrack();
    }

    private long currentTrackPosMs() {
        long p = posBaseMs;
        if (Boolean.TRUE.equals(playingState)) p += Math.max(0L, SystemClock.elapsedRealtime() - posBaseAt);
        if (durMs > 0L && p > durMs) p = durMs;
        return p;
    }

    private boolean isMusicPlaying() {
        if (playingState != null) return playingState.booleanValue();
        try {
            AudioManager am = (AudioManager) getSystemService(AUDIO_SERVICE);
            return am != null && am.isMusicActive();
        } catch (Throwable ignored) {
            return false;
        }
    }

    private void renderTrack() {
        if (hanSpaceView == null) return;
        boolean on = isMusicPlaying();
        Bitmap art = curArt != null ? curArt : (curTitle != null && curTitle.length() > 0 ? onlineCover() : null);
        hanSpaceView.updateTrack(curTitle, curArtist, curSource, art, on, posKnown ? currentTrackPosMs() : 0L, durMs);
    }

    private Bitmap onlineCover() {
        if (curTitle == null || curTitle.length() == 0) return null;
        final String artistSafe = curArtist != null ? curArtist : "";
        final String key = CoverFetch.key(artistSafe, curTitle);
        if (key.equals(coverKey)) return coverArt;
        if (key.equals(coverAsked)) return null;
        coverAsked = key;
        ui.postDelayed(new Runnable() {
            public void run() {
                String nowArtist = curArtist != null ? curArtist : "";
                if (curArt != null || curTitle == null || !key.equals(CoverFetch.key(nowArtist, curTitle))) {
                    return;
                }
                CoverFetch.fetch(HanSpaceActivity.this, nowArtist, curTitle, new CoverFetch.Listener() {
                    public void onCover(final String k, final Bitmap art) {
                        if (art == null) return;
                        ui.post(new Runnable() {
                            public void run() {
                                coverKey = k;
                                coverArt = art;
                                renderTrack();
                            }
                        });
                    }
                });
            }
        }, 1800L);
        return null;
    }

    private void sendMediaKey(int keyCode) {
        final String action;
        if (keyCode == KeyEvent.KEYCODE_MEDIA_NEXT) {
            action = "next";
        } else if (keyCode == KeyEvent.KEYCODE_MEDIA_PREVIOUS) {
            action = "previous";
        } else if (keyCode == KeyEvent.KEYCODE_MEDIA_PLAY) {
            action = "play";
        } else if (keyCode == KeyEvent.KEYCODE_MEDIA_PAUSE) {
            action = "pause";
        } else {
            action = "toggle";
        }
        new Thread(new Runnable() {
            public void run() {
                try {
                    ChinaCarMedia.sendMediaAction(HanSpaceActivity.this, action, -1, 8);
                } catch (Throwable ignored) { }
            }
        }, "HanMediaKey").start();
    }

    private void openMusicApp() {
        String saved = prefs.getString("music_app", null);
        if (saved != null && saved.length() > 0 && launchPkg(saved)) return;
        String pkg = firstInstalled(CHINA_MUSIC_PKGS);
        if (pkg != null && launchPkg(pkg)) return;
        if (hanSpaceView != null) hanSpaceView.openAppCenterSheet();
    }

    // ───────────────────────── Pickers, Screen Control & System Actions ─────────────────────────

    private Uri extractPickedUri(Intent data) {
        if (data == null) return null;
        Uri u = data.getData();
        if (u != null) return u;
        if (SDK >= 16) {
            try {
                ClipData cd = data.getClipData();
                if (cd != null && cd.getItemCount() > 0 && cd.getItemAt(0) != null) {
                    return cd.getItemAt(0).getUri();
                }
            } catch (Throwable ignored) { }
        }
        return null;
    }

    private void pickImage(int reqCode, String title) {
        try {
            if (SDK >= 19) {
                Intent doc = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                doc.addCategory(Intent.CATEGORY_OPENABLE);
                doc.setType("image/*");
                doc.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                if (doc.resolveActivity(getPackageManager()) != null) {
                    startActivityForResult(doc, reqCode);
                    return;
                }
            }
            Intent i = new Intent(Intent.ACTION_GET_CONTENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("image/*");
            startActivityForResult(Intent.createChooser(i, title), reqCode);
        } catch (Throwable e) {
            toast("无法打开图片选择器");
        }
    }

    private void pickVideo() {
        try {
            if (SDK >= 19) {
                Intent doc = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                doc.addCategory(Intent.CATEGORY_OPENABLE);
                doc.setType("video/*");
                doc.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
                if (doc.resolveActivity(getPackageManager()) != null) {
                    startActivityForResult(doc, REQ_WALL_VIDEO);
                    return;
                }
            }
            Intent i = new Intent(Intent.ACTION_GET_CONTENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("video/*");
            startActivityForResult(Intent.createChooser(i, "选择本地视频壁纸"), REQ_WALL_VIDEO);
        } catch (Throwable e) {
            toast("无法打开视频选择器");
        }
    }

    private static final class LocalMediaItem {
        final String path;
        final String name;
        final int width;
        final int height;
        final long sizeBytes;
        final int priority;

        LocalMediaItem(String path, String name, int width, int height, long sizeBytes, int priority) {
            this.path = path;
            this.name = name;
            this.width = width;
            this.height = height;
            this.sizeBytes = sizeBytes;
            this.priority = priority;
        }
    }

    private void openLocalVideoWallpaperSheet() {
        final HanModalSheet sheet = new HanModalSheet(
            this, "选择本地视频壁纸", "实时帧预览 · 点选车机本地 MP4/MOV 作为静音循环动态壁纸", lightMode, 0.78f, 0.84f);
        final LinearLayout listWrap = new LinearLayout(this);
        listWrap.setOrientation(LinearLayout.VERTICAL);
        listWrap.addView(HanModalSheet.tv(this, "正在扫描车机本地视频…", 13f,
            HanDesignTokens.textSecondary(lightMode), false));
        sheet.addSection(listWrap, 0);

        TextView sysBtn = HanModalSheet.pill(this, "从系统文件管理器选择…",
            HanDesignTokens.surfaceControl(lightMode), HanDesignTokens.textPrimary(lightMode), 13.5f);
        sysBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                sheet.dismiss();
                pickVideo();
            }
        });
        sysBtn.setMinimumHeight(sheet.px(46));
        sheet.addSection(sysBtn, 12);
        sheet.show();

        final String curPath = HanWallpaperView.loadVideoUri(this);
        final boolean curIsVideo = HanWallpaperView.MODE_VIDEO.equals(HanWallpaperView.loadMode(this));
        new Thread(new Runnable() {
            public void run() {
                final List<LocalMediaItem> items = scanLocalVideos();
                ui.post(new Runnable() {
                    public void run() {
                        if (!sheet.isShowing()) return;
                        listWrap.removeAllViews();
                        if (items.isEmpty()) {
                            listWrap.addView(HanModalSheet.tv(HanSpaceActivity.this,
                                "未扫描到可读本地视频（可将 MP4 放入 /sdcard/Download/HanWallpapers，或点击下方系统文件管理器选择）",
                                12.5f, HanDesignTokens.textSecondary(lightMode), false));
                            return;
                        }
                        renderLocalMediaGallery(sheet, listWrap, items, true, curIsVideo ? curPath : "");
                    }
                });
            }
        }, "HanScanVideos").start();
    }

    private void openLocalImageWallpaperSheet() {
        final HanModalSheet sheet = new HanModalSheet(
            this, "选择本地图片壁纸", "高清缩略图预览 · 点选车机本地图片一键设为壁纸", lightMode, 0.78f, 0.84f);
        final LinearLayout listWrap = new LinearLayout(this);
        listWrap.setOrientation(LinearLayout.VERTICAL);
        listWrap.addView(HanModalSheet.tv(this, "正在扫描车机本地图片…", 13f,
            HanDesignTokens.textSecondary(lightMode), false));
        sheet.addSection(listWrap, 0);

        TextView sysBtn = HanModalSheet.pill(this, "从系统文件管理器选择…",
            HanDesignTokens.surfaceControl(lightMode), HanDesignTokens.textPrimary(lightMode), 13.5f);
        sysBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                sheet.dismiss();
                pickImage(REQ_WALL_IMAGE, "选择本地图片壁纸");
            }
        });
        sysBtn.setMinimumHeight(sheet.px(46));
        sheet.addSection(sysBtn, 12);
        sheet.show();

        new Thread(new Runnable() {
            public void run() {
                final List<LocalMediaItem> items = scanLocalImages();
                ui.post(new Runnable() {
                    public void run() {
                        if (!sheet.isShowing()) return;
                        listWrap.removeAllViews();
                        if (items.isEmpty()) {
                            listWrap.addView(HanModalSheet.tv(HanSpaceActivity.this,
                                "未扫描到可读本地图片，请点击下方「从系统文件管理器选择…」导入",
                                12.5f, HanDesignTokens.textSecondary(lightMode), false));
                            return;
                        }
                        renderLocalMediaGallery(sheet, listWrap, items, false, "");
                    }
                });
            }
        }, "HanScanImages").start();
    }

    private void renderLocalMediaGallery(final HanModalSheet sheet, LinearLayout container,
                                         List<LocalMediaItem> items, final boolean isVideo,
                                         String activePath) {
        final int limit = Math.min(items.size(), 24);
        final ImageView[] thumbTargets = new ImageView[limit];
        final String[] thumbPaths = new String[limit];
        int cols = 2;

        for (int i = 0; i < limit; i += cols) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            for (int j = 0; j < cols; j++) {
                int idx = i + j;
                if (idx >= limit) {
                    row.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));
                    continue;
                }
                final LocalMediaItem it = items.get(idx);
                boolean active = activePath != null && activePath.length() > 0 && it.path.equals(activePath);

                LinearLayout card = new LinearLayout(this);
                card.setOrientation(LinearLayout.VERTICAL);
                card.setPadding(sheet.px(8), sheet.px(8), sheet.px(8), sheet.px(10));
                int bg = active
                    ? HanDesignTokens.withAlpha(HanDesignTokens.ACCENT_PRIMARY, lightMode ? 0.16f : 0.24f)
                    : HanDesignTokens.surfaceControl(lightMode);
                int stroke = active ? HanDesignTokens.ACCENT_PRIMARY : HanDesignTokens.hairline(lightMode);
                card.setBackground(HanModalSheet.roundBg(this, bg, 16, stroke));

                // 16:9 visual preview frame
                FrameLayout thumbBox = new FrameLayout(this);
                GradientDrawable placeholder = HanWallpaperView.buildLivePreviewGradient(
                    isVideo ? HanWallpaperView.MODE_LIVE_RAIN_NEON : HanWallpaperView.MODE_LIVE_OCEAN, false, lightMode);
                placeholder.setCornerRadius(sheet.px(11));
                thumbBox.setBackground(placeholder);
                HanWallpaperView.clipRounded(thumbBox, sheet.px(11));

                ImageView iv = new ImageView(this);
                iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
                thumbBox.addView(iv, new FrameLayout.LayoutParams(-1, -1));
                thumbTargets[idx] = iv;
                thumbPaths[idx] = it.path;

                View scrim = new View(this);
                scrim.setBackground(new GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM, new int[]{0x26000000, 0x00000000, 0x80040A18}));
                thumbBox.addView(scrim, new FrameLayout.LayoutParams(-1, -1));

                // Top-left resolution / format pill
                String resBadge = isVideo
                    ? (it.width >= 3800 ? "4K 视频" : (it.width > 0 ? (it.height + "P 视频") : "本地视频"))
                    : (it.width >= 3800 ? "4K 图片" : (it.width > 0 ? (it.width + "×" + it.height) : "高清图片"));
                TextView leftBadge = HanModalSheet.tv(this, resBadge, 10.5f, 0xFFFFFFFF, true);
                leftBadge.setPadding(sheet.px(8), sheet.px(3), sheet.px(8), sheet.px(3));
                leftBadge.setBackground(HanModalSheet.roundBg(this, 0x88081224, 8, 0x33FFFFFF));
                FrameLayout.LayoutParams lblp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.START);
                lblp.topMargin = sheet.px(7);
                lblp.leftMargin = sheet.px(7);
                thumbBox.addView(leftBadge, lblp);

                // Top-right status pill
                TextView rightBadge = HanModalSheet.tv(this, active ? "当前使用" : "设为壁纸", 10.5f, 0xFFFFFFFF, true);
                rightBadge.setPadding(sheet.px(8), sheet.px(3), sheet.px(8), sheet.px(3));
                rightBadge.setBackground(HanModalSheet.roundBg(this,
                    active ? HanDesignTokens.ACCENT_PRIMARY : 0x77081224, 8,
                    active ? 0 : 0x33FFFFFF));
                FrameLayout.LayoutParams rblp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.END);
                rblp.topMargin = sheet.px(7);
                rblp.rightMargin = sheet.px(7);
                thumbBox.addView(rightBadge, rblp);

                card.addView(thumbBox, new LinearLayout.LayoutParams(-1, sheet.px(142)));

                TextView nameTv = HanModalSheet.tv(this, it.name, 13f,
                    HanDesignTokens.textPrimary(lightMode), true);
                nameTv.setSingleLine(true);
                nameTv.setEllipsize(TextUtils.TruncateAt.MIDDLE);
                LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(-1, -2);
                nlp.topMargin = sheet.px(8);
                nlp.leftMargin = sheet.px(4);
                nlp.rightMargin = sheet.px(4);
                card.addView(nameTv, nlp);

                String parentName = new File(it.path).getParentFile() != null
                    ? new File(it.path).getParentFile().getName() : "";
                String meta = formatFileSize(it.sizeBytes) + (parentName.length() > 0 ? (" · " + parentName) : "");
                TextView subTv = HanModalSheet.tv(this, meta, 11.5f,
                    HanDesignTokens.textSecondary(lightMode), false);
                subTv.setSingleLine(true);
                subTv.setEllipsize(TextUtils.TruncateAt.END);
                LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-1, -2);
                slp.topMargin = sheet.px(2);
                slp.leftMargin = sheet.px(4);
                slp.rightMargin = sheet.px(4);
                card.addView(subTv, slp);

                card.setOnClickListener(new View.OnClickListener() {
                    public void onClick(View v) {
                        sheet.dismiss();
                        if (isVideo) {
                            applyLocalVideoWallpaperPath(it.path, it.name);
                        } else {
                            saveOwnWallpaperAsync(new CarPhoto.Opener() {
                                public InputStream open() throws Exception { return new FileInputStream(it.path); }
                            });
                        }
                    }
                });

                LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, -2, 1f);
                if (j > 0) clp.leftMargin = sheet.px(10);
                row.addView(card, clp);
            }
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(-1, -2);
            if (i > 0) rlp.topMargin = sheet.px(10);
            container.addView(row, rlp);
        }

        // Decode thumbnails asynchronously off UI thread (cancels automatically if sheet closes)
        new Thread(new Runnable() {
            public void run() {
                for (int k = 0; k < limit; k++) {
                    if (!sheet.isShowing()) return;
                    final ImageView iv = thumbTargets[k];
                    final String path = thumbPaths[k];
                    if (iv == null || path == null) continue;
                    final Bitmap bm = isVideo
                        ? HanWallpaperView.decodeVideoThumbnail(HanSpaceActivity.this, path, 420, 236)
                        : HanWallpaperView.decodeImageThumbnail(path, 420, 236);
                    if (bm != null && !bm.isRecycled()) {
                        ui.post(new Runnable() {
                            public void run() {
                                if (sheet.isShowing() && !bm.isRecycled()) {
                                    iv.setImageBitmap(bm);
                                }
                            }
                        });
                    }
                }
            }
        }, isVideo ? "HanVidThumbs" : "HanImgThumbs").start();
    }

    private List<LocalMediaItem> scanLocalVideos() {
        Map<String, LocalMediaItem> map = new LinkedHashMap<String, LocalMediaItem>();
        Cursor cur = null;
        try {
            String[] proj = {
                MediaStore.Video.Media.DATA,
                MediaStore.Video.Media.DISPLAY_NAME,
                MediaStore.Video.Media.WIDTH,
                MediaStore.Video.Media.HEIGHT,
                MediaStore.Video.Media.SIZE
            };
            cur = getContentResolver().query(
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI, proj, null, null,
                MediaStore.Video.Media.DATE_MODIFIED + " DESC");
            if (cur != null) {
                while (cur.moveToNext()) {
                    String path = cur.getString(0);
                    String name = cur.getString(1);
                    int w = cur.getInt(2);
                    int h = cur.getInt(3);
                    long sz = cur.getLong(4);
                    addMediaCandidate(map, path, name, w, h, sz, true);
                }
            }
        } catch (Throwable ignored) {
        } finally {
            if (cur != null) { try { cur.close(); } catch (Throwable ignored) { } }
        }
        File ext = Environment.getExternalStorageDirectory();
        if (ext != null) {
            String[] dirs = {"Download", "Movies", "DCIM", "HanSpace"};
            for (int i = 0; i < dirs.length; i++) {
                scanMediaDir(new File(ext, dirs[i]), map, true, 0);
            }
        }
        List<LocalMediaItem> out = new ArrayList<LocalMediaItem>(map.values());
        Collections.sort(out, new Comparator<LocalMediaItem>() {
            public int compare(LocalMediaItem a, LocalMediaItem b) {
                if (a.priority != b.priority) return b.priority - a.priority;
                return a.name.compareToIgnoreCase(b.name);
            }
        });
        return out;
    }

    private List<LocalMediaItem> scanLocalImages() {
        Map<String, LocalMediaItem> map = new LinkedHashMap<String, LocalMediaItem>();
        Cursor cur = null;
        try {
            String[] proj = {
                MediaStore.Images.Media.DATA,
                MediaStore.Images.Media.DISPLAY_NAME,
                MediaStore.Images.Media.WIDTH,
                MediaStore.Images.Media.HEIGHT,
                MediaStore.Images.Media.SIZE
            };
            cur = getContentResolver().query(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI, proj, null, null,
                MediaStore.Images.Media.DATE_MODIFIED + " DESC");
            if (cur != null) {
                while (cur.moveToNext()) {
                    String path = cur.getString(0);
                    String name = cur.getString(1);
                    int w = cur.getInt(2);
                    int h = cur.getInt(3);
                    long sz = cur.getLong(4);
                    addMediaCandidate(map, path, name, w, h, sz, false);
                }
            }
        } catch (Throwable ignored) {
        } finally {
            if (cur != null) { try { cur.close(); } catch (Throwable ignored) { } }
        }
        File ext = Environment.getExternalStorageDirectory();
        if (ext != null) {
            String[] dirs = {"Pictures", "Download", "DCIM", "HanSpace"};
            for (int i = 0; i < dirs.length; i++) {
                scanMediaDir(new File(ext, dirs[i]), map, false, 0);
            }
        }
        List<LocalMediaItem> out = new ArrayList<LocalMediaItem>(map.values());
        Collections.sort(out, new Comparator<LocalMediaItem>() {
            public int compare(LocalMediaItem a, LocalMediaItem b) {
                if (a.priority != b.priority) return b.priority - a.priority;
                return a.name.compareToIgnoreCase(b.name);
            }
        });
        return out;
    }

    private void scanMediaDir(File dir, Map<String, LocalMediaItem> map, boolean video, int depth) {
        if (dir == null || !dir.isDirectory() || depth > 3 || map.size() >= 60) return;
        File[] kids = dir.listFiles();
        if (kids == null) return;
        for (int i = 0; i < kids.length && map.size() < 60; i++) {
            File f = kids[i];
            String n = f.getName();
            if (n.startsWith(".")) continue;
            if (f.isDirectory()) {
                scanMediaDir(f, map, video, depth + 1);
            } else if (f.isFile()) {
                String low = n.toLowerCase(Locale.US);
                boolean match = video
                    ? (low.endsWith(".mp4") || low.endsWith(".mov") || low.endsWith(".mkv") || low.endsWith(".webm"))
                    : (low.endsWith(".jpg") || low.endsWith(".jpeg") || low.endsWith(".png") || low.endsWith(".webp"));
                if (match) addMediaCandidate(map, f.getAbsolutePath(), n, 0, 0, f.length(), video);
            }
        }
    }

    private void addMediaCandidate(Map<String, LocalMediaItem> map, String path, String name,
                                   int w, int h, long sz, boolean video) {
        if (path == null || path.length() == 0) return;
        File f = new File(path);
        if (!f.exists() || !f.isFile() || !f.canRead()) return;
        long realSz = f.length();
        if (realSz < (video ? 32768L : 81920L)) return;
        if (!video && w > 0 && h > 0 && Math.max(w, h) < 800) return;
        String key = f.getAbsolutePath();
        if (map.containsKey(key)) return;
        String displayName = (name != null && name.trim().length() > 0) ? name.trim() : f.getName();
        if (HanWallpaperView.isDashcamOrTimestampMedia(key, displayName, video)) return;
        String lowPath = key.toLowerCase(Locale.US);
        int prio = 50;
        if (lowPath.contains("hanwallpapers") || displayName.contains("哲风壁纸")) prio += 45;
        if (lowPath.contains("wallpaper") || lowPath.contains("/download/")) prio += 30;
        if (lowPath.contains("/movies/") || lowPath.contains("/pictures/")) prio += 20;
        if (video && w > 0 && w <= 1920) prio += 10;
        map.put(key, new LocalMediaItem(key, displayName, w, h, realSz > 0 ? realSz : sz, prio));
    }

    private static String formatFileSize(long bytes) {
        if (bytes < 1024L * 1024L) return Math.max(1L, bytes / 1024L) + " KB";
        return String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0));
    }

    private void applyLocalVideoWallpaperPath(String path, String displayName) {
        if (path == null || path.trim().length() == 0) {
            toast("视频路径无效");
            return;
        }
        HanWallpaperView.saveVideoUri(this, path.trim());
        HanWallpaperView.saveMode(this, HanWallpaperView.MODE_VIDEO);
        HanConfigVault.backupAsync(this);
        if (hanSpaceView != null) hanSpaceView.refreshWallpaperAfterPick();
        toast("已应用本地视频壁纸" + (displayName != null && displayName.length() > 0 ? ("：" + displayName) : ""));
    }

    private void importVideoWallpaperAsync(final Uri uri) {
        toast("正在导入本地视频壁纸…");
        new Thread(new Runnable() {
            public void run() {
                String resolved = resolveReadableFilePath(uri);
                String name = "";
                if (resolved != null && resolved.length() > 0) {
                    name = new File(resolved).getName();
                } else {
                    File dst = HanWallpaperView.ownVideoFile(HanSpaceActivity.this);
                    if (dst != null) {
                        File tmp = new File(dst.getParentFile(), dst.getName() + ".tmp");
                        InputStream in = null;
                        FileOutputStream out = null;
                        try {
                            in = getContentResolver().openInputStream(uri);
                            if (in != null) {
                                out = new FileOutputStream(tmp);
                                byte[] buf = new byte[65536];
                                long total = 0L;
                                long limit = 200L * 1024L * 1024L;
                                int n;
                                while ((n = in.read(buf)) > 0) {
                                    total += n;
                                    if (total > limit) throw new IllegalStateException("视频超过 200MB 上限");
                                    out.write(buf, 0, n);
                                }
                                out.flush();
                                out.close();
                                out = null;
                                if (total > 0L) {
                                    if (dst.exists()) dst.delete();
                                    if (tmp.renameTo(dst)) {
                                        resolved = dst.getAbsolutePath();
                                        name = "已导入视频";
                                    }
                                }
                            }
                        } catch (Throwable e) {
                            Guard.log("HanSpace import video: " + e);
                            try { if (tmp.exists()) tmp.delete(); } catch (Throwable ignored) { }
                        } finally {
                            if (in != null) { try { in.close(); } catch (Throwable ignored) { } }
                            if (out != null) { try { out.close(); } catch (Throwable ignored) { } }
                        }
                    }
                    if (resolved == null || resolved.length() == 0) {
                        resolved = uri.toString();
                    }
                }
                final String finalPath = resolved;
                final String finalName = name;
                ui.post(new Runnable() {
                    public void run() {
                        applyLocalVideoWallpaperPath(finalPath, finalName);
                    }
                });
            }
        }, "HanImportVideo").start();
    }

    private String resolveReadableFilePath(Uri uri) {
        if (uri == null) return null;
        try {
            if ("file".equalsIgnoreCase(uri.getScheme())) {
                String p = uri.getPath();
                if (p != null) {
                    File f = new File(p);
                    if (f.exists() && f.isFile() && f.canRead() && f.length() > 0L) return f.getAbsolutePath();
                }
            }
            if ("com.android.externalstorage.documents".equals(uri.getAuthority())) {
                String seg = uri.getLastPathSegment();
                if (seg != null && seg.startsWith("primary:")) {
                    File ext = Environment.getExternalStorageDirectory();
                    if (ext != null) {
                        File f = new File(ext, seg.substring(8));
                        if (f.exists() && f.isFile() && f.canRead() && f.length() > 0L) return f.getAbsolutePath();
                    }
                }
            }
            Cursor c = null;
            try {
                c = getContentResolver().query(uri, new String[]{"_data"}, null, null, null);
                if (c != null && c.moveToFirst()) {
                    String p = c.getString(0);
                    if (p != null && p.length() > 0) {
                        File f = new File(p);
                        if (f.exists() && f.isFile() && f.canRead() && f.length() > 0L) return f.getAbsolutePath();
                    }
                }
            } finally {
                if (c != null) { try { c.close(); } catch (Throwable ignored) { } }
            }
        } catch (Throwable ignored) { }
        return null;
    }

    private void saveOwnWallpaperAsync(final CarPhoto.Opener opener) {
        new Thread(new Runnable() {
            public void run() {
                boolean ok = false;
                try {
                    if (Mirage.app == null) Mirage.init(HanSpaceActivity.this, prefs);
                    Bitmap src = CarPhoto.decode(opener);
                    if (src != null) {
                        float k = Math.min(1f, 1600f / Math.max(src.getWidth(), src.getHeight()));
                        Bitmap b = k < 1f ? Bitmap.createScaledBitmap(src,
                            Math.max(1, Math.round(src.getWidth() * k)),
                            Math.max(1, Math.round(src.getHeight() * k)), true) : src;
                        FileOutputStream out = new FileOutputStream(Mirage.ownFile());
                        try {
                            ok = b.compress(Bitmap.CompressFormat.JPEG, 88, out);
                        } finally {
                            out.close();
                        }
                        if (b != src) b.recycle();
                        src.recycle();
                    }
                } catch (Throwable e) {
                    Guard.log("HanSpace wallpaper: " + e);
                }
                final boolean fok = ok;
                ui.post(new Runnable() {
                    public void run() {
                        if (!fok) { toast("无法读取所选图片"); return; }
                        HanWallpaperView.saveMode(HanSpaceActivity.this, "mirage:own");
                        HanConfigVault.backupAsync(HanSpaceActivity.this);
                        if (hanSpaceView != null) hanSpaceView.refreshWallpaperAfterPick();
                        toast("已应用自定义本地图片壁纸");
                    }
                });
            }
        }, "HanOwnWall").start();
    }

    private void saveCustomAvatarAsync(final CarPhoto.Opener opener) {
        new Thread(new Runnable() {
            public void run() {
                boolean ok = false;
                try {
                    Bitmap src = CarPhoto.decode(opener);
                    if (src != null) {
                        float k = Math.min(1f, 1024f / Math.max(src.getWidth(), src.getHeight()));
                        Bitmap b = k < 1f ? Bitmap.createScaledBitmap(src,
                            Math.max(1, Math.round(src.getWidth() * k)),
                            Math.max(1, Math.round(src.getHeight() * k)), true) : src;
                        File outF = WhaleGirlAvatarView.customAvatarFile(HanSpaceActivity.this);
                        FileOutputStream out = new FileOutputStream(outF);
                        try {
                            ok = b.compress(Bitmap.CompressFormat.PNG, 100, out);
                        } finally {
                            out.close();
                        }
                        if (b != src) b.recycle();
                        src.recycle();
                    }
                } catch (Throwable e) {
                    Guard.log("HanSpace avatar: " + e);
                }
                final boolean fok = ok;
                ui.post(new Runnable() {
                    public void run() {
                        if (!fok) { toast("无法读取所选形象图片"); return; }
                        prefs.edit().putString(WhaleGirlAvatarView.PREF_AVATAR_STYLE, WhaleGirlAvatarView.MODE_CUSTOM).apply();
                        if (hanSpaceView != null) hanSpaceView.reloadAvatarStyle();
                        toast("已导入自定义虚拟形象（支持透明 PNG 呼吸微动）");
                    }
                });
            }
        }, "HanOwnAvatar").start();
    }

    private void handleScreenControl(String action, int value, String orientation) {
        if ("screen_brightness".equals(action)) {
            BydCarActions.adjustScreenBrightness(this, this, value, true);
        } else if ("screen_rotate".equals(action)) {
            if ("portrait".equalsIgnoreCase(orientation)) {
                BydCarActions.setLandscape(this, false);
            } else if ("landscape".equalsIgnoreCase(orientation)) {
                BydCarActions.setLandscape(this, true);
            } else {
                BydCarActions.setLandscape(this, portrait);
            }
        } else if ("screen_off".equals(action)) {
            if (screenOffOverlay == null && root != null) {
                View blk = new View(this);
                blk.setBackgroundColor(0xFF000000);
                blk.setOnClickListener(new View.OnClickListener() {
                    public void onClick(View v) { handleScreenControl("screen_on", 0, ""); }
                });
                screenOffOverlay = blk;
                root.addView(blk, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            }
        } else if ("screen_on".equals(action)) {
            if (screenOffOverlay != null && root != null) {
                root.removeView(screenOffOverlay);
                screenOffOverlay = null;
            }
        } else if ("go_home".equals(action)) {
            closeDrawers();
        }
    }

    private void openFactoryLauncher() {
        List<ResolveInfo> homes = queryOtherHomes();
        if (homes.isEmpty()) {
            toast("未找到原车系统主页入口");
            return;
        }
        if (homes.size() == 1) {
            launchHomeActivity(homes.get(0));
            return;
        }
        final PackageManager pm = getPackageManager();
        final HanModalSheet sheet = new HanModalSheet(this, "选择原车主页",
            "临时切回比亚迪原车系统界面", lightMode, 0.52f, 0.60f);
        for (int i = 0; i < homes.size(); i++) {
            final ResolveInfo ri = homes.get(i);
            String label = String.valueOf(ri.loadLabel(pm));
            LinearLayout row = HanModalSheet.iconPill(this, HanDockIcons.IconKind.EXIT_HOME, label,
                HanDesignTokens.surfaceCard(lightMode), HanDesignTokens.textPrimary(lightMode),
                HanDesignTokens.hairline(lightMode), 13.5f);
            row.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            row.setMinimumHeight(sheet.px(48));
            row.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    sheet.dismiss();
                    launchHomeActivity(ri);
                }
            });
            sheet.addSection(row, i == 0 ? 0 : 8);
        }
        sheet.show();
    }

    private List<ResolveInfo> queryOtherHomes() {
        List<ResolveInfo> out = new ArrayList<ResolveInfo>();
        try {
            Intent q = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
            List<ResolveInfo> found = getPackageManager().queryIntentActivities(q, 0);
            if (found != null) {
                for (int i = 0; i < found.size(); i++) {
                    ResolveInfo r = found.get(i);
                    if (r.activityInfo == null) continue;
                    String p = r.activityInfo.packageName;
                    String n = r.activityInfo.name;
                    if (getPackageName().equals(p) || p.startsWith("com.stradaos.")
                            || (n != null && n.endsWith("FallbackHome"))
                            || "com.android.provision".equals(p) || r.priority < 0) continue;
                    out.add(r);
                }
            }
        } catch (Throwable ignored) { }
        return out;
    }

    private void launchHomeActivity(ResolveInfo r) {
        NotifArt.allowFactoryLauncherTemporarily();
        final Context appCtx = getApplicationContext() != null ? getApplicationContext() : this;
        new Thread(new Runnable() {
            public void run() {
                HanWindowBridge.configureHomeGuard(appCtx, true, 15_000L);
            }
        }, "HanHomeGuardPause").start();
        try {
            Intent i = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                .setComponent(new ComponentName(r.activityInfo.packageName, r.activityInfo.name))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
            startActivity(i);
        } catch (Throwable e) {
            toast("无法启动原车主页");
        }
    }

    // ───────────────────────── Clock, Tickers, Helpers & Immersive Mode ─────────────────────────

    private final BroadcastReceiver timeReceiver = new BroadcastReceiver() {
        public void onReceive(Context c, Intent i) {
            if (hanSpaceView != null) hanSpaceView.updateClock(new Date());
        }
    };

    private void registerTimeReceiver() {
        IntentFilter f = new IntentFilter(Intent.ACTION_TIME_TICK);
        f.addAction(Intent.ACTION_TIME_CHANGED);
        f.addAction(Intent.ACTION_TIMEZONE_CHANGED);
        try {
            registerReceiver(timeReceiver, f);
            timeReceiverRegistered = true;
        } catch (Throwable ignored) { }
    }

    private int overlayPollTick;
    private volatile boolean navLogPollBusy;
    private final Runnable clockAndProgressTick = new Runnable() {
        public void run() {
            if (isFinishing()) return;
            if (hanSpaceView != null) {
                hanSpaceView.updateClock(new Date());
                boolean playingNow = isMusicPlaying();
                if (posKnown && (durMs > 0L || playingNow)) {
                    hanSpaceView.updateProgress(currentTrackPosMs(), durMs, playingNow);
                }
                if (mediaWatcher != null && SDK >= 21 && (curTitle == null || curTitle.length() == 0) && playingNow) {
                    mediaWatcher.pollShizukuMediaSessionIfNeeded(false);
                }
                if ((++overlayPollTick & 1) == 0) {
                    try { NotifArt.pollNavOverlayNow(); } catch (Throwable ignored) { }
                    pollBydNavLogAsync();
                }
            }
            ui.postDelayed(this, 1000L);
        }
    };

    private void pollBydNavLogAsync() {
        if (navLogPollBusy || isFinishing()) return;
        if (ChinaCarNav.hasFreshDirectBroadcast()) return;
        if (!BydShizukuBridge.isReady(this)) return;
        navLogPollBusy = true;
        final Context appCtx = getApplicationContext();
        new Thread(new Runnable() {
            public void run() {
                try {
                    String log = BydAutoServiceClient.readBydNavLog(appCtx);
                    if (log != null && log.length() > 0) {
                        ChinaCarNav.onBydAmapServiceLog(log);
                    }
                } catch (Throwable ignored) {
                } finally {
                    navLogPollBusy = false;
                }
            }
        }, "BydNavLogPoll").start();
    }

    private void checkSizeStorm(int w, int h) {
        long now = SystemClock.uptimeMillis();
        if (now - stormStartMs > 6000L) {
            stormStartMs = now;
            stormCount = 0;
        }
        if (++stormCount >= 5 && !noImmersive) {
            noImmersive = true;
            Guard.log("HanSpaceActivity size storm (" + w + "x" + h + "): disabling immersive flags");
            try { getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_VISIBLE); } catch (Throwable ignored) { }
            try { getWindow().clearFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN); } catch (Throwable ignored) { }
        }
    }

    @SuppressWarnings("deprecation")
    private void immersive() {
        if (noImmersive) return;
        int nav = SDK >= 19 && prefs != null && prefs.getBoolean(HanPrefs.KEY_HIDE_NAVBAR, true)
            ? (View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION) : 0;
        try {
            getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_FULLSCREEN
                    | nav
                    | 0x00001000 /* SYSTEM_UI_FLAG_IMMERSIVE_STICKY */);
        } catch (Throwable ignored) { }
    }

    private void handleDebugIntent(Intent i) {
        if (i == null || !getPackageName().endsWith(".debug")) return;
        final String action = i.getStringExtra("han_action");
        if (action == null || action.length() == 0) return;
        ui.postDelayed(new Runnable() {
            public void run() {
                if (isFinishing() || hanSpaceView == null) return;
                if ("settings".equals(action)) hanSpaceView.openSettingsSheet(0);
                else if ("settings_ui".equals(action)) hanSpaceView.openSettingsSheet(4);
                else if ("cockpit".equals(action)) openBydCockpit();
                else if ("dshgo".equals(action)) openDshGoPanel();
                else if ("apps".equals(action)) hanSpaceView.openAppCenterSheet();
                else if ("nav".equals(action)) hanSpaceView.openNavSheet();
                else if ("studio".equals(action)) hanSpaceView.openCardStudio();
                else if ("wallpaper".equals(action)) hanSpaceView.openWallpaperPicker();
            }
        }, 500L);
    }

    private String firstInstalled(String[] pkgs) {
        PackageManager pm = getPackageManager();
        for (int i = 0; i < pkgs.length; i++) {
            try {
                if (pm.getLaunchIntentForPackage(pkgs[i]) != null) return pkgs[i];
            } catch (Throwable ignored) { }
        }
        return null;
    }

    private boolean launchPkg(String pkg) {
        return HanAppLauncher.launchPackage(this, pkg);
    }

    private static boolean isValidLocation(Location l) {
        if (l == null) return false;
        double la = l.getLatitude(), lo = l.getLongitude();
        if (Double.isNaN(la) || Double.isNaN(lo) || Math.abs(la) > 90.0 || Math.abs(lo) > 180.0) return false;
        return Math.abs(la) > 0.0001 || Math.abs(lo) > 0.0001;
    }

    private void saveLocation(Location l) {
        long now = SystemClock.elapsedRealtime();
        if (locSavedAt != 0L && now - locSavedAt < 120000L) return;
        locSavedAt = now;
        float lat = (float) l.getLatitude();
        float lon = (float) l.getLongitude();
        prefs.edit()
            .putFloat("last_lat", lat)
            .putFloat("last_lon", lon)
            .putFloat("sun_lat", lat)
            .putFloat("sun_lon", lon)
            .apply();
    }

    private Location loadSavedLocation() {
        if (prefs == null || !prefs.contains("last_lat")) return null;
        Location l = new Location("saved");
        l.setLatitude(prefs.getFloat("last_lat", 0f));
        l.setLongitude(prefs.getFloat("last_lon", 0f));
        return isValidLocation(l) ? l : null;
    }

    static float smoothBearing(float prev, float raw, float kmh) {
        if (Float.isNaN(raw) || kmh <= 4f) return prev;
        if (Float.isNaN(prev)) return raw;
        float d = ((raw - prev) % 360f + 540f) % 360f - 180f;
        float ad = Math.abs(d);
        if (ad < 1.5f) return prev;
        if (ad >= 12f) return raw;
        float a = ad < 4.5f ? 0.15f : 0.35f + 0.65f * (ad - 4.5f) / 7.5f;
        return ((prev + d * a) % 360f + 360f) % 360f;
    }

    private void toast(String msg) {
        try { Toast.makeText(this, msg, Toast.LENGTH_SHORT).show(); } catch (Throwable ignored) { }
    }
}
