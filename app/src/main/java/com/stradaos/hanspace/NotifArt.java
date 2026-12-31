package com.stradaos.hanspace;

import android.accessibilityservice.AccessibilityService;
import android.app.Notification;
import android.graphics.Bitmap;
import android.os.Parcelable;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityEvent;
import android.widget.FrameLayout;
import android.widget.RemoteViews;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/**
 * Lee SOLO la notificación de Open Headunit (pista + carátula de Android Auto).
 * Hay que activarlo una vez en Ajustes → Accesibilidad → "Carátula de Android Auto".
 */
public class NotifArt extends AccessibilityService {

    public interface Listener { void onAaNotification(Bitmap art, List<String> texts); }

    static Listener listener;
    static Bitmap lastArt;
    static List<String> lastTexts = new ArrayList<String>();
    static long lastAt;
    static boolean running;

    /*
     * Pista leída de la notificación multimedia de Open Headunit: título, artista, «mm:ss / mm:ss» y el botón
     * del medio («Pausa» = sonando). Sirve cuando el celular de Android Auto NO está emparejado por Bluetooth:
     * ahí la notificación es la única fuente de la canción.
     */
    static String lastTitle, lastArtist;
    static long lastPosMs = -1, lastDurMs = -1;
    static Boolean lastPlaying;

    private static final java.util.regex.Pattern PROGRESS =
            java.util.regex.Pattern.compile("^(\\d{1,3}):(\\d{2})(?:\\s*/\\s*(\\d{1,3}):(\\d{2}))?$");
    private static final java.util.regex.Pattern PROGRESS_FULL =
            java.util.regex.Pattern.compile("^\\d{1,3}:\\d{2}\\s*/\\s*\\d{1,3}:\\d{2}$");
    // Textos del botón del medio en los idiomas de Open Headunit.
    private static final String[] PAUSE = {"pause", "pausa", "pausar", "pauze", "pauza", "pauză", "пауза", "pozastavit",
            "szünet", "jeda", "duraklat", "tạm dừng", "暫停", "暂停", "一時停止", "일시중지", "إيقاف مؤقت", "रोकें",
            "หยุดชั่วคราว", "პაუზა"};
    private static final String[] PLAY = {"play", "reproducir", "wiedergabe", "lecture", "riproduci", "afspelen",
            "odtwórz", "reproduzir", "redare", "воспроизвести", "відтворити", "přehrát", "lejátszás", "putar", "oynat",
            "phát", "播放", "再生", "재생", "تشغيل", "चलाएं", "เล่น", "დაკვრა"};

    /** Lo que se saca de los textos de la notificación. */
    private static class Parsed {
        String title, sub;
        final List<String> others = new ArrayList<String>();
        final List<String> buttons = new ArrayList<String>();
    }

    @Override
    protected void onServiceConnected() {
        running = true;
        self = this;
        autoEnableGuardOnBind();
        applyGuard();
    }

    // ───── 2.47 / 4.3.0: BYD DiLink + 布丁桌面双通道 HOME 键返回守护 ─────
    static final String PREF_HOME_GUARD_USER_OFF = "home_guard_user_off";
    private static NotifArt self;
    /** true mientras el usuario abrió el launcher de fábrica/布丁桌面 desde HanSpace: no se le saca de ahí. */
    static volatile boolean factoryAllowed;
    static volatile long factoryAllowedAt;
    static volatile long guardAt;
    static volatile int guardCount;
    static volatile String lastGuardFromPkg = "";
    static volatile String lastGuardReason = "";
    static volatile String lastForegroundPkg = "";
    static volatile String conflictLauncherPkg = "";
    static volatile long lastHomeKeyAt;
    /** «paquete/actividad» de las otras pantallas de inicio (conservado por compatibilidad). */
    static volatile java.util.HashSet<String> homes = new java.util.HashSet<String>();
    /** Paquetes de launchers descubiertos vía CATEGORY_HOME. */
    static volatile java.util.HashSet<String> homePackages = new java.util.HashSet<String>();
    /** Paquetes de launchers aprendidos dinámicamente justo tras pulsar HOME (ej. 布丁桌面 BYD 定制版). */
    static volatile java.util.HashSet<String> detectedHomePackages = new java.util.HashSet<String>();

    private static final String[] KNOWN_CAR_LAUNCHERS = {
        // BYD factory DiLink launchers
        "com.byd.launcher",
        "com.byd.launchermap",
        "com.byd.launcher3",
        "com.byd.carlauncher",
        "com.byd.home",
        "com.android.launcher3",
        "com.android.launcher",
        // 布丁桌面 / 布丁UI (标准版与 BYD 定制版)
        "com.sfcar.launcher",
        "com.sfcar.launcher.byd",
        "com.sfcar.pudding",
        "com.sfcar.ui",
        "com.buding.launcher",
        "com.pudding.launcher",
        "com.pudding.carlauncher",
        "com.pudding.ui",
        // 其它常见中国车机桌面
        "com.dudu.launcher",
        "com.dudu.carlauncher",
        "cn.dudu.launcher",
        "com.qing.launcher",
        "com.byd.difen",
        "com.miktone.bydlauncher",
        "com.diyou.launcher",
        "com.softartstudio.carwebguru",
        "altergames.carlauncher",
        "com.fcc.launcher"
    };

    private static final String[] SYSTEM_OR_NON_HOME_PREFIXES = {
        "android",
        "com.android.systemui",
        "com.byd.systemui",
        "com.android.settings",
        "com.byd.settings",
        "com.android.permissioncontroller",
        "com.google.android.permissioncontroller",
        "com.android.packageinstaller",
        "com.byd.automap",
        "com.autonavi.",
        "com.baidu.",
        "com.tencent.wecarnavi",
        "com.netease.cloudmusic",
        "com.tencent.qqmusic",
        "cn.kuwo.",
        "com.kugou.",
        "com.luna.music",
        "com.byd.music",
        "moe.shizuku."
    };

    private final android.os.Handler mainHandler = new android.os.Handler(android.os.Looper.getMainLooper());
    private android.content.BroadcastReceiver homeKeyReceiver;
    private boolean homeKeyRegistered;
    private String lastGuardPkg = "";
    private long burstWindowStartMs;
    private int burstCount;
    private long burstMuteUntilMs;
    private Runnable pendingVerifyRunnable;

    /** 标记用户主动从汉Space切回原车/布丁桌面，允许短时停留并在打开其他应用后自动恢复 HOME 守护。 */
    static void allowFactoryLauncherTemporarily() {
        factoryAllowed = true;
        factoryAllowedAt = android.os.SystemClock.elapsedRealtime();
    }

    /** StradaOS abre otra app: si es el launcher de fábrica o 布丁桌面, se deja ahí temporalmente. */
    static void noteLaunch(android.content.Intent i) {
        if (i == null) return;
        try {
            String p = i.getComponent() != null ? i.getComponent().getPackageName() : i.getPackage();
            if (p == null && i.getCategories() != null && i.getCategories().contains(android.content.Intent.CATEGORY_HOME)) {
                allowFactoryLauncherTemporarily();
                return;
            }
            if (p != null) {
                if (homePackages.contains(p) || detectedHomePackages.contains(p) || isKnownCarLauncherPackage(p)) {
                    allowFactoryLauncherTemporarily();
                    return;
                }
                for (String h : homes) {
                    if (h.startsWith(p + "/")) {
                        allowFactoryLauncherTemporarily();
                        return;
                    }
                }
            }
        } catch (Throwable ignored) { }
    }

    static boolean guardOn(android.content.Context c) {
        android.content.SharedPreferences sp = HanPrefs.open(c);
        return sp != null && sp.getBoolean("home_guard", false);
    }

    private void autoEnableGuardOnBind() {
        try {
            android.content.SharedPreferences sp = HanPrefs.open(this);
            if (sp != null && !sp.getBoolean("home_guard", false)
                    && !sp.getBoolean(PREF_HOME_GUARD_USER_OFF, false)) {
                sp.edit().putBoolean("home_guard", true).apply();
            }
        } catch (Throwable ignored) { }
    }

    /** Vuelve a leer el ajuste: con la vuelta activa escucha también las ventanas que se abren (de todas las apps) y la tecla HOME. */
    static void refresh() {
        NotifArt s = self;
        if (s != null && running) s.applyGuard();
    }

    private void applyGuard() {
        try {
            android.accessibilityservice.AccessibilityServiceInfo info = getServiceInfo();
            boolean on = guardOn(this);
            if (info != null) {
                if (on) {
                    info.eventTypes = AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED
                            | AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED;
                    info.packageNames = null;
                    info.notificationTimeout = 80;
                    homes = otherHomes(this);
                    homePackages = otherHomePackages(this);
                } else {
                    info.eventTypes = AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED;
                    info.packageNames = new String[]{"com.andrerinas.headunitrevived"};
                }
                setServiceInfo(info);
            }
            if (on) {
                registerHomeKeyReceiver();
            } else {
                unregisterHomeKeyReceiver();
            }
        } catch (Throwable ignored) { }
    }

    private void registerHomeKeyReceiver() {
        if (homeKeyRegistered) return;
        try {
            homeKeyReceiver = new android.content.BroadcastReceiver() {
                @Override
                public void onReceive(android.content.Context context, android.content.Intent intent) {
                    if (intent == null) return;
                    if (!android.content.Intent.ACTION_CLOSE_SYSTEM_DIALOGS.equals(intent.getAction())) return;
                    String reason = intent.getStringExtra("reason");
                    if (!isHomeKeyReason(reason)) return;
                    if (!guardOn(NotifArt.this)) return;
                    long now = android.os.SystemClock.elapsedRealtime();
                    lastHomeKeyAt = now;
                    factoryAllowed = false;
                    // 若当前在其他应用（如高德/网易云/设置），立即拉起汉Space；
                    // 若当前已在汉Space，则等待 200ms 校验并在桌面切入瞬间由 onWindow 夺回。
                    boolean alreadyInHanSpace = getPackageName().equals(lastForegroundPkg);
                    if (!alreadyInHanSpace) {
                        bringHanSpaceToFront("homekey", lastForegroundPkg != null ? lastForegroundPkg : "");
                    } else {
                        scheduleVerifyForeground("homekey_recheck", "home");
                    }
                }
            };
            android.content.IntentFilter filter = new android.content.IntentFilter(android.content.Intent.ACTION_CLOSE_SYSTEM_DIALOGS);
            registerReceiver(homeKeyReceiver, filter);
            homeKeyRegistered = true;
        } catch (Throwable ignored) { }
    }

    private void unregisterHomeKeyReceiver() {
        if (!homeKeyRegistered || homeKeyReceiver == null) return;
        try {
            unregisterReceiver(homeKeyReceiver);
        } catch (Throwable ignored) { }
        homeKeyRegistered = false;
        homeKeyReceiver = null;
    }

    /** Pure JVM-testable check for HOME key broadcast reason strings on Android / BYD DiLink. */
    static boolean isHomeKeyReason(String reason) {
        if (reason == null) return false;
        String r = reason.trim().toLowerCase(java.util.Locale.US);
        return "homekey".equals(r) || "dream".equals(r) || "byd_home".equals(r) || "car_home".equals(r);
    }

    /** Pure JVM-testable recognition of BYD factory launchers, 布丁桌面 (com.sfcar.launcher), and China car launchers. */
    static boolean isKnownCarLauncherPackage(String pkg) {
        if (pkg == null) return false;
        String p = pkg.trim().toLowerCase(java.util.Locale.US);
        if (p.length() == 0 || p.startsWith("com.stradaos.")) return false;
        for (int i = 0; i < KNOWN_CAR_LAUNCHERS.length; i++) {
            if (KNOWN_CAR_LAUNCHERS[i].equals(p)) return true;
        }
        // Heuristic coverage for BYD-repackaged 布丁桌面 / 嘟嘟桌面 / 车机桌面 variants
        if (p.startsWith("com.sfcar.") || p.contains("buding") || p.contains("pudding")) {
            return !p.contains("music") && !p.contains("map") && !p.contains("navi");
        }
        if (p.endsWith(".launcher") || p.endsWith(".carlauncher") || p.endsWith(".launchermap")) {
            return true;
        }
        return false;
    }

    /** Pure JVM-testable check whether an Accessibility window class is a tiny transient overlay (not a screen). */
    static boolean isTransientOverlayClass(String className) {
        if (className == null || className.trim().length() == 0) return false;
        String c = className.toLowerCase(java.util.Locale.US);
        return c.contains("toast")
                || c.contains("inputmethod")
                || c.contains("softinput")
                || c.contains("volumedialog")
                || c.contains("statusbar")
                || c.contains("navigationbar")
                || c.contains("popupwindow");
    }

    /** Pure JVM-testable check whether a package is eligible to be auto-learned as the car's HOME launcher after homekey. */
    static boolean isAutoLearnableHomeCandidate(String pkg, String selfPkg) {
        if (pkg == null) return false;
        String p = pkg.trim().toLowerCase(java.util.Locale.US);
        if (p.length() == 0) return false;
        if (selfPkg != null && selfPkg.equalsIgnoreCase(p)) return false;
        if (p.startsWith("com.stradaos.")) return false;
        for (int i = 0; i < SYSTEM_OR_NON_HOME_PREFIXES.length; i++) {
            String pref = SYSTEM_OR_NON_HOME_PREFIXES[i];
            if (p.equals(pref) || p.startsWith(pref)) return false;
        }
        return true;
    }

    /**
     * Pure JVM-testable decision: should a TYPE_WINDOW_STATE_CHANGED event trigger returning to HanSpace?
     * Matches by package (never brittle exact Activity class), supporting both CATEGORY_HOME launchers
     * and BYD-adapted no-CATEGORY_HOME launchers like 布丁桌面 (com.sfcar.launcher).
     */
    static boolean shouldInterceptHomeWindow(String pkg, String className, String selfPkg,
                                             java.util.Set<String> discoveredHomePkgs,
                                             java.util.Set<String> learnedHomePkgs,
                                             long sinceHomeKeyMs) {
        if (pkg == null || pkg.trim().length() == 0) return false;
        if (selfPkg != null && selfPkg.equals(pkg)) return false;
        if (pkg.startsWith("com.stradaos.")) return false;
        if ("android".equals(pkg) || "com.android.systemui".equals(pkg) || "com.byd.systemui".equals(pkg)) {
            return false;
        }
        if (isTransientOverlayClass(className)) return false;
        if (discoveredHomePkgs != null && discoveredHomePkgs.contains(pkg)) return true;
        if (learnedHomePkgs != null && learnedHomePkgs.contains(pkg)) return true;
        if (isKnownCarLauncherPackage(pkg)) return true;
        if (sinceHomeKeyMs >= 0L && sinceHomeKeyMs <= 1800L && isAutoLearnableHomeCandidate(pkg, selfPkg)) {
            return true;
        }
        return false;
    }

    /** Actividades («paquete/clase») de las otras pantallas de inicio (el launcher de fábrica / 布丁桌面). */
    static java.util.HashSet<String> otherHomes(android.content.Context c) {
        java.util.HashSet<String> out = new java.util.HashSet<String>();
        try {
            android.content.Intent i = new android.content.Intent(android.content.Intent.ACTION_MAIN)
                    .addCategory(android.content.Intent.CATEGORY_HOME);
            java.util.List<android.content.pm.ResolveInfo> list = c.getPackageManager().queryIntentActivities(i, 0);
            if (list != null) {
                for (android.content.pm.ResolveInfo r : list) {
                    if (r == null || r.activityInfo == null) continue;
                    String p = r.activityInfo.packageName, n = r.activityInfo.name;
                    if (p == null || c.getPackageName().equals(p) || p.startsWith("com.stradaos.")
                            || (n != null && n.endsWith("FallbackHome"))
                            || "com.android.provision".equals(p) || "com.android.settings".equals(p)) continue;
                    out.add(p + "/" + n);
                    if (r.activityInfo.targetActivity != null) out.add(p + "/" + r.activityInfo.targetActivity);
                }
            }
        } catch (Throwable ignored) { }
        return out;
    }

    /** Package-level set of all other HOME launchers (plus current default HOME resolved via PackageManager). */
    static java.util.HashSet<String> otherHomePackages(android.content.Context c) {
        java.util.HashSet<String> out = new java.util.HashSet<String>();
        if (c == null) return out;
        try {
            android.content.Intent i = new android.content.Intent(android.content.Intent.ACTION_MAIN)
                    .addCategory(android.content.Intent.CATEGORY_HOME);
            android.content.pm.PackageManager pm = c.getPackageManager();
            java.util.List<android.content.pm.ResolveInfo> list = pm.queryIntentActivities(i, 0);
            if (list != null) {
                for (android.content.pm.ResolveInfo r : list) {
                    if (r == null || r.activityInfo == null) continue;
                    String p = r.activityInfo.packageName, n = r.activityInfo.name;
                    if (p == null || c.getPackageName().equals(p) || p.startsWith("com.stradaos.")
                            || (n != null && n.endsWith("FallbackHome"))
                            || "com.android.provision".equals(p) || "com.android.settings".equals(p)) continue;
                    out.add(p);
                }
            }
            android.content.pm.ResolveInfo def = pm.resolveActivity(i, android.content.pm.PackageManager.MATCH_DEFAULT_ONLY);
            if (def != null && def.activityInfo != null && def.activityInfo.packageName != null) {
                String dp = def.activityInfo.packageName;
                if (!c.getPackageName().equals(dp) && !dp.startsWith("com.stradaos.") && !"android".equals(dp)) {
                    out.add(dp);
                }
            }
        } catch (Throwable ignored) { }
        return out;
    }

    private void onWindow(AccessibilityEvent e) {
        CharSequence pkgCs = e.getPackageName();
        if (pkgCs == null) return;
        String pkg = pkgCs.toString();
        String cls = e.getClassName() != null ? e.getClassName().toString() : "";
        if (isTransientOverlayClass(cls)) return;
        if ("android".equals(pkg) || "com.android.systemui".equals(pkg) || "com.byd.systemui".equals(pkg)) return;

        lastForegroundPkg = pkg;
        if (getPackageName().equals(pkg)) {
            factoryAllowed = false;
            cancelPendingVerify();
            return;
        }
        if (!guardOn(this)) return;

        long now = android.os.SystemClock.elapsedRealtime();
        if (homePackages.isEmpty()) {
            homePackages = otherHomePackages(this);
        }
        long sinceHomeKey = lastHomeKeyAt > 0L ? (now - lastHomeKeyAt) : -1L;
        boolean isHomeTarget = shouldInterceptHomeWindow(pkg, cls, getPackageName(), homePackages, detectedHomePackages, sinceHomeKey);

        if (!isHomeTarget) {
            // 用户从原车/布丁桌面进入其他常规应用（如高德、网易云）后，自动解除临时放行
            if (factoryAllowed && (now - factoryAllowedAt) > 1500L) {
                factoryAllowed = false;
            }
            return;
        }

        // 若刚按过 HOME 键且捕获到未知包名（如 BYD 魔改布丁桌面），自动记住该桌面包名
        if (sinceHomeKey >= 0L && sinceHomeKey <= 1800L
                && !homePackages.contains(pkg) && !isKnownCarLauncherPackage(pkg)
                && isAutoLearnableHomeCandidate(pkg, getPackageName())) {
            java.util.HashSet<String> next = new java.util.HashSet<String>(detectedHomePackages);
            next.add(pkg);
            detectedHomePackages = next;
        }

        if (factoryAllowed) return;
        bringHanSpaceToFront("window", pkg);
    }

    private void bringHanSpaceToFront(final String reason, final String fromPkg) {
        long now = android.os.SystemClock.elapsedRealtime();
        if (now < burstMuteUntilMs) return;
        // 同包防抖 320ms；但若从比亚迪原厂桌面切到布丁桌面（双桌面竞态），立即抢回不等待
        if (fromPkg != null && fromPkg.equals(lastGuardPkg) && (now - guardAt) < 320L) {
            return;
        }
        if (burstWindowStartMs == 0L || (now - burstWindowStartMs) > 2500L) {
            burstWindowStartMs = now;
            burstCount = 0;
        }
        burstCount++;
        if (burstCount > 3) {
            conflictLauncherPkg = fromPkg != null ? fromPkg : "";
            burstMuteUntilMs = now + 1500L;
            Guard.note("Home guard conflict burst with " + conflictLauncherPkg);
            return;
        }

        guardAt = now;
        lastGuardPkg = fromPkg != null ? fromPkg : "";
        lastGuardFromPkg = lastGuardPkg;
        lastGuardReason = reason != null ? reason : "";
        guardCount++;

        launchHanSpacePrimary();
        scheduleVerifyForeground(reason, lastGuardPkg);
    }

    private android.content.Intent buildLaunchIntent() {
        android.content.Intent i = new android.content.Intent(this, HanSpaceActivity.class);
        i.setAction(android.content.Intent.ACTION_MAIN);
        i.addCategory(android.content.Intent.CATEGORY_LAUNCHER);
        i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK
                | android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP
                | android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP
                | android.content.Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
                | android.content.Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED
                | android.content.Intent.FLAG_ACTIVITY_NO_ANIMATION);
        return i;
    }

    private void launchHanSpacePrimary() {
        try {
            startActivity(buildLaunchIntent());
            Guard.note("Home guard (" + lastGuardReason + ") returned to HanSpace from " + lastGuardFromPkg);
        } catch (Throwable e) {
            Guard.note("Home guard startActivity err: " + e.getMessage());
        }
    }

    private void cancelPendingVerify() {
        if (pendingVerifyRunnable != null) {
            mainHandler.removeCallbacks(pendingVerifyRunnable);
            pendingVerifyRunnable = null;
        }
    }

    private void scheduleVerifyForeground(final String reason, final String fromPkg) {
        cancelPendingVerify();
        pendingVerifyRunnable = new Runnable() {
            @Override
            public void run() {
                pendingVerifyRunnable = null;
                if (!running || !guardOn(NotifArt.this) || factoryAllowed) return;
                if (getPackageName().equals(lastForegroundPkg)) return;
                // 若 260ms 后仍未回到汉Space（Android 10 后台拉起受限，或被布丁桌面再次压在底下），执行二次拉起 + Shizuku 兜底
                try {
                    int flags = android.app.PendingIntent.FLAG_UPDATE_CURRENT;
                    if (android.os.Build.VERSION.SDK_INT >= 23) {
                        flags |= android.app.PendingIntent.FLAG_IMMUTABLE;
                    }
                    android.app.PendingIntent pi = android.app.PendingIntent.getActivity(
                            NotifArt.this, 4301, buildLaunchIntent(), flags);
                    if (pi != null) pi.send();
                } catch (Throwable ignored) {
                    launchHanSpacePrimary();
                }
                if (BydShizukuBridge.isReady(NotifArt.this)) {
                    final String component = getPackageName() + "/com.stradaos.hanspace.HanSpaceActivity";
                    new Thread(new Runnable() {
                        @Override
                        public void run() {
                            try {
                                BydShizukuBridge.execShell(
                                        "am start --activity-reorder-to-front --activity-single-top -n " + component);
                            } catch (Throwable ignored) { }
                        }
                    }, "HomeGuardShizuku").start();
                }
            }
        };
        mainHandler.postDelayed(pendingVerifyRunnable, 260L);
    }

    /** Human-readable diagnostic summary for Setup Wizard (surfaces overlay requirement & Pudding conflicts). */
    static String describeGuardStatus(android.content.Context c) {
        if (c == null) return "无障碍守护未初始化";
        boolean acc = BydAdbKeeper.isAccessibilityGuardEnabled(c);
        boolean on = guardOn(c);
        boolean overlay = android.os.Build.VERSION.SDK_INT < 23
                || android.provider.Settings.canDrawOverlays(c);
        java.util.HashSet<String> pkgs = otherHomePackages(c);
        pkgs.addAll(detectedHomePackages);
        StringBuilder sb = new StringBuilder();
        sb.append("服务：").append(running ? "运行中" : (acc ? "已启用待连接" : "未开启"));
        sb.append(" · 开关：").append(on ? "开" : "关");
        sb.append(" · 悬浮窗：").append(overlay ? "已授权" : "未授权（Android 10 后台返回必开！）");
        if (!pkgs.isEmpty()) {
            sb.append("\n已识别桌面：");
            int shown = 0;
            for (String p : pkgs) {
                if (shown > 0) sb.append("、");
                sb.append(p);
                if (p.contains("sfcar") || p.contains("pudding") || p.contains("buding")) {
                    sb.append("(布丁)");
                }
                if (++shown >= 4) break;
            }
        }
        if (guardCount > 0) {
            sb.append("\n已触发返回 ").append(guardCount).append(" 次");
            if (lastGuardFromPkg != null && lastGuardFromPkg.length() > 0) {
                sb.append("（最近：").append(lastGuardFromPkg).append(" / ").append(lastGuardReason).append("）");
            }
        }
        if (conflictLauncherPkg != null && conflictLauncherPkg.length() > 0) {
            sb.append("\n⚠ 检测到与 ").append(conflictLauncherPkg)
              .append(" 互相抢占 HOME 键，请关闭其无障碍/HOME 接管开关。");
        }
        return sb.toString();
    }

    @Override
    public boolean onUnbind(android.content.Intent intent) {
        running = false;
        self = null;
        cancelPendingVerify();
        unregisterHomeKeyReceiver();
        return super.onUnbind(intent);
    }

    @Override
    public void onDestroy() {
        running = false;
        self = null;
        cancelPendingVerify();
        unregisterHomeKeyReceiver();
        super.onDestroy();
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent e) {
        try {
            if (e.getEventType() == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) { onWindow(e); return; }
            if (e.getEventType() != AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED) return;
            if (!"com.andrerinas.headunitrevived".equals(String.valueOf(e.getPackageName()))) return;
            Parcelable p = e.getParcelableData();
            if (!(p instanceof Notification)) return;
            Notification n = (Notification) p;
            List<String> texts = new ArrayList<String>();
            Parsed pr = new Parsed();
            for (CharSequence cs : e.getText()) if (cs != null && cs.length() > 0) texts.add(cs.toString());
            collect(n.contentView, texts, pr);
            try { collect(n.bigContentView, texts, pr); } catch (Throwable ignored) { }
            if (n.tickerText != null) texts.add(n.tickerText.toString());
            readExtras(n, pr);
            // Open Headunit también avisa la navegación, el arranque, etc. Solo sirve la de música:
            // trae carátula, el tiempo «mm:ss / mm:ss» o los botones anterior/pausa/siguiente.
            String[] act = actionTitles(n);
            boolean progress = false;
            for (String t : texts) if (PROGRESS_FULL.matcher(t.trim()).matches()) progress = true;
            if (pr.sub != null && PROGRESS.matcher(pr.sub.trim()).matches()) progress = true;
            if (n.largeIcon == null && !progress && act.length < 3 && pr.buttons.size() < 3) return;
            parse(pr, texts, act);
            lastArt = n.largeIcon;
            lastTexts = texts;
            lastAt = android.os.SystemClock.elapsedRealtime();
            if (listener != null) listener.onAaNotification(lastArt, texts);
        } catch (Throwable ignored) { }
    }

    private void collect(RemoteViews rv, List<String> out, Parsed pr) {
        if (rv == null) return;
        try {
            FrameLayout parent = new FrameLayout(this);
            View v = rv.apply(this, parent);
            walk(v, out, pr);
        } catch (Throwable ignored) { }
    }

    private static int sysId(String name) {
        try { return android.content.res.Resources.getSystem().getIdentifier(name, "id", "android"); }
        catch (Throwable e) { return 0; }
    }

    private void walk(View v, List<String> out, Parsed pr) {
        if (v instanceof TextView) {
            CharSequence t = ((TextView) v).getText();
            if (t != null && t.length() > 0) {
                String s = t.toString();
                out.add(s);
                int id = v.getId();
                if (v instanceof android.widget.Button) pr.buttons.add(s);
                else if (id == android.R.id.title) { if (pr.title == null) pr.title = s; }
                else if (id != 0 && id == sysId("time")) { /* hora del sistema */ }
                else if (v.getClass().getName().contains("DateTimeView") || v instanceof android.widget.Chronometer) { }
                else pr.others.add(s);
            }
        } else if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) walk(g.getChildAt(i), out, pr);
        }
    }

    /** Android 4.4+: título, texto y subtexto vienen ordenados en los extras. */
    private static void readExtras(Notification n, Parsed pr) {
        try {
            android.os.Bundle b = null;
            if (android.os.Build.VERSION.SDK_INT >= 19) b = n.extras;
            else {
                java.lang.reflect.Field f = Notification.class.getDeclaredField("extras");
                f.setAccessible(true);
                b = (android.os.Bundle) f.get(n);
            }
            if (b == null) return;
            CharSequence ti = b.getCharSequence("android.title"), tx = b.getCharSequence("android.text"),
                    su = b.getCharSequence("android.subText");
            if (ti != null && ti.length() > 0) pr.title = ti.toString();
            if (tx != null && tx.length() > 0) pr.others.add(0, tx.toString());
            if (su != null && su.length() > 0) pr.sub = su.toString();
        } catch (Throwable ignored) { }
    }

    /** Títulos de los botones de la notificación (en Android 4.1–4.3 el campo existe pero está oculto). */
    private static String[] actionTitles(Notification n) {
        try {
            java.lang.reflect.Field f = Notification.class.getDeclaredField("actions");
            f.setAccessible(true);
            Object[] a = (Object[]) f.get(n);
            if (a == null) return new String[0];
            String[] out = new String[a.length];
            for (int i = 0; i < a.length; i++) {
                java.lang.reflect.Field tf = a[i].getClass().getDeclaredField("title");
                tf.setAccessible(true);
                Object t = tf.get(a[i]);
                out[i] = t != null ? t.toString() : null;
            }
            return out;
        } catch (Throwable e) {
            return new String[0];
        }
    }

    private static boolean isClock(String s) {
        String x = s.trim().toLowerCase(java.util.Locale.ROOT);
        return x.matches("^\\d{1,2}:\\d{2}(\\s*(a|p)\\.?\\s*m\\.?)?$");
    }

    private static int labelState(String s) {
        if (s == null) return 0;
        String x = s.trim().toLowerCase(java.util.Locale.ROOT);
        for (String p : PAUSE) if (x.equals(p)) return 1;
        for (String p : PLAY) if (x.equals(p)) return 2;
        return 0;
    }

    private static void parse(Parsed pr, List<String> texts, String[] act) {
        String title = pr.title;
        String prog = null;
        if (pr.sub != null && PROGRESS.matcher(pr.sub.trim()).matches()) prog = pr.sub.trim();
        if (prog == null) for (String t : texts) if (PROGRESS_FULL.matcher(t.trim()).matches()) { prog = t.trim(); break; }
        if (prog == null) for (String t : pr.others) if (PROGRESS.matcher(t.trim()).matches() && !isClock(t)) { prog = t.trim(); break; }
        java.util.Set<String> labels = new java.util.HashSet<String>(pr.buttons);
        for (String a : act) if (a != null) labels.add(a);
        String artist = null;
        for (String t : pr.others) {
            String x = t.trim();
            if (x.length() == 0 || labels.contains(t) || x.equals(prog) || PROGRESS.matcher(x).matches()) continue;
            if (title == null) { title = x; continue; }
            if (x.equalsIgnoreCase(title.trim())) continue;
            artist = x;
            break;
        }
        long pos = -1, dur = -1;
        if (prog != null) {
            java.util.regex.Matcher m = PROGRESS.matcher(prog);
            if (m.matches()) {
                pos = (Long.parseLong(m.group(1)) * 60 + Long.parseLong(m.group(2))) * 1000;
                if (m.group(3) != null) dur = (Long.parseLong(m.group(3)) * 60 + Long.parseLong(m.group(4))) * 1000;
            }
        }
        // El botón del medio (anterior · pausa/reproducir · siguiente).
        int st = 0;
        if (act.length >= 3) st = labelState(act[1]);
        if (st == 0) for (String a : act) if ((st = labelState(a)) != 0) break;
        if (st == 0) for (String b : pr.buttons) if ((st = labelState(b)) != 0) break;
        lastTitle = title;
        lastArtist = artist;
        lastPosMs = pos;
        lastDurMs = dur;
        lastPlaying = st == 1 ? Boolean.TRUE : st == 2 ? Boolean.FALSE : null;
    }

    @Override
    public void onInterrupt() { }
}
