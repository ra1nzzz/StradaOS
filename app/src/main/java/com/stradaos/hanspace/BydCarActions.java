package com.stradaos.hanspace;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.res.Configuration;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * BYD DiLink 4.0 系统快捷跳转、360 全景、旋转屏、合法权限检查与 ADB 授权指引。
 * 绝不使用任何权限绕过或隐藏后门，仅提供公开 Intent 跳转与标准 adb shell pm grant 指引。
 */
public final class BydCarActions {

    public static final String PKG_AVC = "com.byd.avc";
    public static final String ACTION_AUTO_VIDEO_BUTTON = "com.byd.ACTION_AUTO_VIDEO_BUTTON";
    public static final String ACTION_ROTATE_SCREEN = "com.byd.ACTION_ROTATE_SCREEN";

    /** DiLink 4.0 常见需声明/授权的 BYD 权限清单（实车上写权限与部分 *_GET 仍可能受系统签名限制） */
    public static final String[] BYD_PERMISSIONS = {
        "android.permission.BYDAUTO_AC_COMMON",
        "android.permission.BYDAUTO_BODYWORK_COMMON",
        "android.permission.BYDAUTO_DOOR_LOCK_COMMON",
        "android.permission.BYDAUTO_SETTING_COMMON",
        "android.permission.BYDAUTO_TYRE_COMMON",
        "android.permission.BYDAUTO_PM2P5_COMMON",
        "android.permission.BYDAUTO_LIGHT_COMMON",
        "android.permission.BYDAUTO_ENGINE_COMMON",
        "android.permission.BYDAUTO_STATISTIC_COMMON",
        "android.permission.BYDAUTO_SPEED_COMMON",
        "android.permission.BYDAUTO_GEARBOX_COMMON",
        "android.permission.BYDAUTO_CHARGING_COMMON"
    };

    /** 分屏辅助常量（DiLink 与 Android 7.0+ 标准多窗口） */
    public static final int FLAG_ACTIVITY_LAUNCH_ADJACENT = 0x00001000;
    public static final int FLAG_ACTIVITY_MULTIPLE_TASK = 0x08000000;
    public static final String CAT_BYD_SPLIT_PRIMARY = "byd.intent.category.START_IVI_PRIMARY";
    public static final String CAT_BYD_SPLIT_SECOND = "byd.intent.category.START_IVI_SECOND";
    public static final String ACTION_BYD_TOGGLE_SPLIT = "byd.intent.action.toggleSplitScreen";
    public static final int BYD_SPLIT_FLAGS = 0x18033000;

    /** 已核实的手机互联 / 投屏应用清单：{包名, 显示名, 协议标识} */
    public static final String[][] INTERCONNECT_APPS = {
        {"com.shihab.diplay", "DiPlay", "carplay"},
        {"com.shihab.diplay.hudtest", "DiPlay (HUD Test)", "carplay"},
        {"com.andrerinas.headunitrevived", "DiAuto", "androidauto"},
        {"com.google.android.projection.gearhead", "Android Auto", "androidauto"},
        {"com.byd.hicar", "BYD HiCar", "hicar"},
        {"com.huawei.hicar", "Huawei HiCar", "hicar"},
        {"com.baidu.carlifevehicle", "百度 CarLife 车机版", "carlife"},
        {"com.baidu.carlife", "百度 CarLife", "carlife"},
        {"com.carlink.car", "Carlink", "carlink"},
        {"com.syu.carlink", "Carlink (SYU)", "carlink"},
        {"cn.manstep.phonemirrorBox", "AutoKit / 亿连盒子", "carplay"},
        {"com.zjinnova.zlink", "Zlink", "carplay"},
        {"com.zjinnova.zlink5", "Zlink 5", "carplay"},
        {"com.autokit", "AutoKit", "carplay"},
        {"com.suding.speedplay", "SpeedPlay", "carplay"},
        {"com.tlink.carplay", "Tlink CarPlay", "carplay"},
        {"net.easyconn.carman", "亿连驾驶助手", "carlink"},
        {"com.carbit", "CarbitLink", "carlink"}
    };

    private BydCarActions() { }

    // ───────────────────────── 360 全景与旋转屏 ─────────────────────────

    public static boolean open360Panorama(Context ctx) {
        if (ctx == null) return false;
        if (launchPackage(ctx, PKG_AVC)) return true;
        try {
            Intent b = new Intent(ACTION_AUTO_VIDEO_BUTTON);
            b.addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES);
            ctx.sendBroadcast(b);
            return true;
        } catch (Throwable ignored) { }
        return false;
    }

    public static boolean toggleScreenRotation(Activity act) {
        if (act == null) return false;
        int ori = act.getResources().getConfiguration().orientation;
        boolean toLandscape = ori != Configuration.ORIENTATION_LANDSCAPE;
        return setLandscape(act, toLandscape);
    }

    public static boolean setLandscape(Activity act, boolean landscape) {
        if (act == null) return false;
        try {
            // 发送 DiLink 旋转屏提示广播（若固件支持则带动电机；不支持时由 Activity 方向切换兜底）
            Intent b = new Intent(ACTION_ROTATE_SCREEN);
            b.putExtra("orientation", landscape ? "landscape" : "portrait");
            act.sendBroadcast(b);
        } catch (Throwable ignored) { }
        try {
            act.setRequestedOrientation(landscape
                ? ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                : ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    // ───────────────────────── DiLink 与 Android 设置深链 ─────────────────────────

    private static final String[][] BYD_ADB_COMPONENTS = {
        {"com.byd.byddevelopmenttools", "com.byd.byddevelopmenttools.ADBSettingsActivity"},
        {"com.byd.byddevelopmenttools", "com.byd.byddevelopmenttools.DevelopmentSettingsActivity"},
        {"com.byd.engineeringmode", "com.byd.engineeringmode.ADBActivity"},
        {"com.byd.testtools", "com.byd.testtools.ADBSettingsActivity"}
    };

    private static final String[] BYD_ADB_ACTIONS = {
        "android.byd.intent.action.ADB_SETTINGS",
        "android.byd.intent.action.DEVELOPMENT_SETTINGS"
    };

    private static final String[] BYD_ADB_PKGS = {
        "com.byd.byddevelopmenttools",
        "com.byd.engineeringmode",
        "com.byd.testtools"
    };

    public static boolean openAdbSettings(Context ctx) {
        if (ctx == null) return false;
        for (int i = 0; i < BYD_ADB_COMPONENTS.length; i++) {
            if (startComponent(ctx, BYD_ADB_COMPONENTS[i][0], BYD_ADB_COMPONENTS[i][1])) {
                return true;
            }
        }
        for (int i = 0; i < BYD_ADB_ACTIONS.length; i++) {
            if (startAction(ctx, BYD_ADB_ACTIONS[i])) return true;
        }
        if (launchExportedActivityByKeyword(ctx, BYD_ADB_PKGS, "adb")) return true;
        if (launchExportedActivityByKeyword(ctx, BYD_ADB_PKGS, "debug")) return true;
        if (launchExportedActivityByKeyword(ctx, BYD_ADB_PKGS, "development")) return true;
        if (startAction(ctx, Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)) return true;
        return startAction(ctx, Settings.ACTION_SETTINGS);
    }

    public static boolean openShizukuApp(Context ctx) {
        if (ctx == null) return false;
        return launchPackage(ctx, BydShizukuBridge.SHIZUKU_PKG);
    }

    private static boolean launchExportedActivityByKeyword(Context ctx, String[] pkgs, String keywordLower) {
        PackageManager pm = ctx.getPackageManager();
        if (pm == null) return false;
        for (int i = 0; i < pkgs.length; i++) {
            String pkg = pkgs[i];
            try {
                android.content.pm.PackageInfo pi = pm.getPackageInfo(pkg, PackageManager.GET_ACTIVITIES);
                if (pi == null || pi.activities == null) continue;
                for (int j = 0; j < pi.activities.length; j++) {
                    ActivityInfo ai = pi.activities[j];
                    if (ai == null || !ai.exported || ai.name == null) continue;
                    String lower = ai.name.toLowerCase(Locale.US);
                    if (lower.indexOf(keywordLower) >= 0 && startComponent(ctx, pkg, ai.name)) {
                        return true;
                    }
                }
            } catch (Throwable ignored) { }
        }
        return false;
    }

    public static boolean openAutoStartSettings(Context ctx) {
        if (ctx == null) return false;
        if (startComponent(ctx, "com.byd.appstartmanagement", "com.byd.appstartmanagement.frame.AppStartManagement")) {
            return true;
        }
        if (openAppDetails(ctx)) return true;
        return startAction(ctx, Settings.ACTION_SETTINGS);
    }

    public static boolean openAccessibilitySettings(Context ctx) {
        if (ctx == null) return false;
        if (startComponent(ctx, "com.byd.systemsettings", "com.byd.systemsettings.accessibility.AccessibilityMainActivity")) {
            return true;
        }
        if (startAction(ctx, Settings.ACTION_ACCESSIBILITY_SETTINGS)) return true;
        return startAction(ctx, Settings.ACTION_SETTINGS);
    }

    public static boolean openCarSettings(Context ctx) {
        if (ctx == null) return false;
        if (launchPackage(ctx, "com.byd.carsettings")) return true;
        if (launchPackage(ctx, "com.byd.systemsettings")) return true;
        return startAction(ctx, Settings.ACTION_SETTINGS);
    }

    public static boolean openOverlaySettings(Context ctx) {
        if (ctx == null) return false;
        if (Build.VERSION.SDK_INT >= 23) {
            try {
                Intent i = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + ctx.getPackageName()));
                addNewTaskIfNeeded(ctx, i);
                ctx.startActivity(i);
                return true;
            } catch (Throwable ignored) { }
        }
        if (openAppDetails(ctx)) return true;
        return startAction(ctx, Settings.ACTION_SETTINGS);
    }

    public static boolean openAppDetails(Context ctx) {
        if (ctx == null) return false;
        try {
            Intent i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:" + ctx.getPackageName()));
            addNewTaskIfNeeded(ctx, i);
            ctx.startActivity(i);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    // ───────────────────────── 合法 ADB 授权指引与权限状态 ─────────────────────────

    /**
     * 生成标准 ADB 授权命令清单（供开发者/车机调试时手动执行，绝不绕过系统校验）。
     */
    public static List<String> buildAdbGrantCommands(String packageName) {
        String pkg = (packageName != null && packageName.trim().length() > 0)
            ? packageName.trim() : "com.stradaos.hanspace";
        List<String> cmds = new ArrayList<String>();
        for (int i = 0; i < BYD_PERMISSIONS.length; i++) {
            cmds.add("adb shell pm grant " + pkg + " " + BYD_PERMISSIONS[i]);
        }
        cmds.add("adb shell appops set " + pkg + " SYSTEM_ALERT_WINDOW allow");
        return Collections.unmodifiableList(cmds);
    }

    public static String checkPermissionStatus(Context ctx) {
        if (ctx == null) return "无有效 Context，无法检查权限。";
        String pkg = ctx.getPackageName();
        PackageManager pm = ctx.getPackageManager();
        StringBuilder sb = new StringBuilder();
        sb.append("包名：").append(pkg).append('\n');

        boolean overlayOk = Build.VERSION.SDK_INT < 23 || canDrawOverlaysSafe(ctx);
        sb.append(overlayOk ? "✓ " : "✕ ").append("悬浮窗权限 (SYSTEM_ALERT_WINDOW)：")
            .append(overlayOk ? "已授权" : "未授权").append('\n');

        boolean locOk = isGranted(ctx, pm, pkg, "android.permission.ACCESS_FINE_LOCATION");
        sb.append(locOk ? "✓ " : "✕ ").append("定位权限 (ACCESS_FINE_LOCATION)：")
            .append(locOk ? "已授权" : "未授权").append('\n');

        sb.append('\n').append("BYD 车机权限状态：\n");
        int grantedCount = 0;
        for (int i = 0; i < BYD_PERMISSIONS.length; i++) {
            String perm = BYD_PERMISSIONS[i];
            boolean g = isGranted(ctx, pm, pkg, perm);
            if (g) grantedCount++;
            String shortName = perm.replace("android.permission.", "");
            sb.append(g ? "✓ " : "○ ").append(shortName)
                .append(g ? "：已授权" : "：未授权/受系统签名限制")
                .append('\n');
        }
        sb.append("\n已获 BYD 权限：").append(grantedCount).append(" / ").append(BYD_PERMISSIONS.length);
        if (grantedCount == 0) {
            sb.append("\n提示：部分 DiLink 4.0 固件将写入与核心读取设为系统签名权限，")
              .append("普通第三方应用可通过下方「车控/调试/自启动」入口配置或开启「演示沙盒」体验完整界面。");
        }
        return sb.toString();
    }

    private static boolean canDrawOverlaysSafe(Context ctx) {
        if (Build.VERSION.SDK_INT < 23) return true;
        try {
            return Settings.canDrawOverlays(ctx);
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean isGranted(Context ctx, PackageManager pm, String pkg, String perm) {
        try {
            if (Build.VERSION.SDK_INT >= 23) {
                return ctx.checkSelfPermission(perm) == PackageManager.PERMISSION_GRANTED;
            }
            return pm != null && pm.checkPermission(perm, pkg) == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable ignored) {
            return false;
        }
    }

    // ───────────────────────── 手机互联与分屏协同 ─────────────────────────

    /**
     * 扫描车机已安装的手机互联/投屏应用，返回 {包名, 显示名, 协议标识} 列表。
     */
    public static List<String[]> detectInstalledInterconnectApps(Context ctx) {
        List<String[]> found = new ArrayList<String[]>();
        if (ctx == null) return found;
        PackageManager pm = ctx.getPackageManager();
        if (pm == null) return found;
        for (int i = 0; i < INTERCONNECT_APPS.length; i++) {
            String[] item = INTERCONNECT_APPS[i];
            try {
                pm.getPackageInfo(item[0], 0);
                found.add(new String[]{item[0], item[1], item[2]});
            } catch (Throwable ignored) { }
        }
        return found;
    }

    /**
     * 根据包名或协议别名（diplay / diauto / carplay / androidauto / hicar / carlife / carlink）启动互联应用。
     */
    public static boolean launchInterconnect(Context ctx, String protocolOrPkg) {
        if (ctx == null || protocolOrPkg == null) return false;
        String key = protocolOrPkg.trim();
        if (key.length() == 0) return false;
        String lower = key.toLowerCase(Locale.US);

        // 1) 直接按包名启动
        if (key.indexOf('.') >= 0) {
            return launchPackage(ctx, key);
        }
        // 2) 特定应用别名优先
        if ("diplay".equals(lower)) {
            if (launchPackage(ctx, "com.shihab.diplay")) return true;
            if (launchPackage(ctx, "com.shihab.diplay.hudtest")) return true;
        } else if ("diauto".equals(lower)) {
            if (launchPackage(ctx, "com.andrerinas.headunitrevived")) return true;
        }
        // 3) 协议别名归一化
        String proto = lower;
        if ("android_auto".equals(lower) || "aa".equals(lower)) proto = "androidauto";
        else if ("carplay".equals(lower) || "diplay".equals(lower)) proto = "carplay";
        else if ("huawei_hicar".equals(lower)) proto = "hicar";
        else if ("baidu_carlife".equals(lower)) proto = "carlife";
        else if ("easyconn".equals(lower) || "carbit".equals(lower)) proto = "carlink";

        for (int i = 0; i < INTERCONNECT_APPS.length; i++) {
            String[] item = INTERCONNECT_APPS[i];
            if (item[2].equals(proto) && launchPackage(ctx, item[0])) {
                return true;
            }
        }
        return false;
    }

    /**
     * 启动导航 + 音乐双应用分屏（Android 7.0+ / SDK_INT >= 24）。
     * 在 BYD 车机上优先尝试 DiLink 分屏 Category（间隔 450ms），并回退到标准 ADJACENT 多窗口标志。
     */
    public static boolean launchSplitScreenPair(final Context ctx, String primaryNavPkg, final String secondaryMediaPkg) {
        if (ctx == null || Build.VERSION.SDK_INT < 24) return false;
        if (primaryNavPkg == null || primaryNavPkg.trim().length() == 0) return false;
        if (secondaryMediaPkg == null || secondaryMediaPkg.trim().length() == 0) return false;

        final PackageManager pm = ctx.getPackageManager();
        if (pm == null) return false;
        Intent primary = pm.getLaunchIntentForPackage(primaryNavPkg.trim());
        final Intent secondary = pm.getLaunchIntentForPackage(secondaryMediaPkg.trim());
        if (primary == null || secondary == null) return false;

        final boolean onByd = BydHal.detect(ctx);
        try {
            if (onByd) {
                primary.addCategory(CAT_BYD_SPLIT_PRIMARY);
                primary.addFlags(BYD_SPLIT_FLAGS);
            } else {
                primary.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | FLAG_ACTIVITY_MULTIPLE_TASK);
            }
            ctx.startActivity(primary);
        } catch (Throwable ignored) {
            Intent fallbackPrimary = pm.getLaunchIntentForPackage(primaryNavPkg.trim());
            if (fallbackPrimary == null) return false;
            try {
                fallbackPrimary.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                ctx.startActivity(fallbackPrimary);
            } catch (Throwable ignored2) {
                return false;
            }
        }

        final Runnable launchSecond = new Runnable() {
            @Override
            public void run() {
                try {
                    if (onByd) {
                        secondary.addCategory(CAT_BYD_SPLIT_SECOND);
                        secondary.addFlags(BYD_SPLIT_FLAGS | FLAG_ACTIVITY_LAUNCH_ADJACENT);
                    } else {
                        secondary.addFlags(FLAG_ACTIVITY_LAUNCH_ADJACENT | Intent.FLAG_ACTIVITY_NEW_TASK | FLAG_ACTIVITY_MULTIPLE_TASK);
                    }
                    ctx.startActivity(secondary);
                } catch (Throwable ignored) {
                    try {
                        Intent fb = pm.getLaunchIntentForPackage(secondaryMediaPkg.trim());
                        if (fb != null) {
                            fb.addFlags(FLAG_ACTIVITY_LAUNCH_ADJACENT | Intent.FLAG_ACTIVITY_NEW_TASK);
                            ctx.startActivity(fb);
                        }
                    } catch (Throwable ignored2) { }
                }
            }
        };

        try {
            new Handler(Looper.getMainLooper()).postDelayed(launchSecond, onByd ? 450L : 200L);
            return true;
        } catch (Throwable ignored) {
            launchSecond.run();
            return true;
        }
    }

    // ───────────────────────── 小迪同款车控 / 媒体 / 通话 / 亮度 ─────────────────────────

    public static final String[] XIAODI_PKGS = {
        "com.byd.autovoice",
        "com.byd.aivoice",
        "com.iflytek.cutefly.speechclient"
    };

    private static final String[] DASHCAM_PKGS = {
        "com.byd.dvr",
        "com.byd.dashcam",
        "com.byd.avc"
    };

    private static final String[] RADIO_PKGS = {
        "com.byd.radio",
        "com.byd.fm",
        "com.android.fmradio",
        "com.byd.mediacenter"
    };

    /**
     * 触发行车记录仪操作：mode = "photo"（抓拍）、"lock_video"（紧急录影锁定）、"open"（打开应用）。
     */
    public static boolean triggerDashcam(Context ctx, String mode) {
        if (ctx == null) return false;
        String m = mode != null ? mode.trim().toLowerCase(Locale.US) : "open";
        if ("photo".equals(m) || "capture".equals(m)) {
            try {
                Intent b = new Intent("com.byd.dvr.action.CAPTURE_PHOTO");
                b.addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES);
                ctx.sendBroadcast(b);
                return true;
            } catch (Throwable ignored) { }
        } else if ("lock_video".equals(m) || "lock".equals(m) || "emergency".equals(m)) {
            try {
                Intent b = new Intent("com.byd.dvr.action.LOCK_VIDEO");
                b.addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES);
                ctx.sendBroadcast(b);
                return true;
            } catch (Throwable ignored) { }
        }
        for (int i = 0; i < DASHCAM_PKGS.length; i++) {
            if (launchPackage(ctx, DASHCAM_PKGS[i])) return true;
        }
        return false;
    }

    public static boolean launchRadio(Context ctx) {
        if (ctx == null) return false;
        for (int i = 0; i < RADIO_PKGS.length; i++) {
            if (launchPackage(ctx, RADIO_PKGS[i])) return true;
        }
        return false;
    }

    /**
     * 仅使用 ACTION_DIAL 调起拨号盘，绝不直接静默拨出（不使用 ACTION_CALL）。
     */
    public static boolean openDialer(Context ctx, String phoneOrQuery) {
        if (ctx == null) return false;
        String raw = phoneOrQuery != null ? phoneOrQuery.trim() : "";
        StringBuilder digits = new StringBuilder();
        for (int i = 0; i < raw.length(); i++) {
            char ch = raw.charAt(i);
            if ((ch >= '0' && ch <= '9') || ch == '+' || ch == '*' || ch == '#') {
                digits.append(ch);
            }
        }
        try {
            Intent i;
            if (digits.length() > 0) {
                i = new Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + digits.toString()));
            } else {
                i = new Intent(Intent.ACTION_DIAL);
            }
            addNewTaskIfNeeded(ctx, i);
            ctx.startActivity(i);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static boolean isStockXiaoDiInstalled(Context ctx) {
        if (ctx == null) return false;
        PackageManager pm = ctx.getPackageManager();
        if (pm == null) return false;
        for (int i = 0; i < XIAODI_PKGS.length; i++) {
            try {
                pm.getPackageInfo(XIAODI_PKGS[i], 0);
                return true;
            } catch (Throwable ignored) { }
        }
        return false;
    }

    public static boolean handoffToStockXiaoDi(Context ctx) {
        if (ctx == null) return false;
        for (int i = 0; i < XIAODI_PKGS.length; i++) {
            if (launchPackage(ctx, XIAODI_PKGS[i])) return true;
        }
        try {
            Intent b = new Intent("com.byd.action.AUTOVOICE_START");
            b.addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES);
            ctx.sendBroadcast(b);
            return isStockXiaoDiInstalled(ctx);
        } catch (Throwable ignored) {
            return false;
        }
    }

    /**
     * 安全调节屏幕亮度（优先调整当前 Activity 窗口亮度，无需危险权限 WRITE_SETTINGS）。
     *
     * @param deltaOrAbsPct 目标百分比（absolute=true: 5..100）或增减步长（absolute=false: -100..100）
     */
    public static boolean adjustScreenBrightness(Activity act, Context ctx, int deltaOrAbsPct, boolean absolute) {
        if (act != null && act.getWindow() != null) {
            try {
                android.view.WindowManager.LayoutParams lp = act.getWindow().getAttributes();
                float cur = lp.screenBrightness;
                if (cur < 0f) cur = 0.6f;
                float next = absolute
                    ? (deltaOrAbsPct / 100.0f)
                    : (cur + deltaOrAbsPct / 100.0f);
                if (next < 0.05f) next = 0.05f;
                if (next > 1.0f) next = 1.0f;
                lp.screenBrightness = next;
                act.getWindow().setAttributes(lp);
                return true;
            } catch (Throwable ignored) { }
        }
        return false;
    }

    // ───────────────────────── 详细权限体检与分类 ADB 脚本 ─────────────────────────

    public static final class PermissionItem {
        public final String id;
        public final String title;
        public final String description;
        public final boolean granted;
        public final boolean required;
        public final String actionKey;

        public PermissionItem(String id, String title, String description,
                              boolean granted, boolean required, String actionKey) {
            this.id = id != null ? id : "";
            this.title = title != null ? title : "";
            this.description = description != null ? description : "";
            this.granted = granted;
            this.required = required;
            this.actionKey = actionKey != null ? actionKey : "";
        }
    }

    public static boolean isNotificationListenerEnabled(Context ctx) {
        if (ctx == null) return false;
        try {
            String flat = Settings.Secure.getString(ctx.getContentResolver(), "enabled_notification_listeners");
            if (flat == null || flat.length() == 0) return false;
            String pkgPrefix = ctx.getPackageName() + "/";
            String[] parts = flat.split(":");
            for (int i = 0; i < parts.length; i++) {
                String entry = parts[i];
                if (entry.startsWith(pkgPrefix) && entry.contains("MediaListener")) {
                    return true;
                }
            }
        } catch (Throwable ignored) { }
        return false;
    }

    public static boolean canWriteSystemSettings(Context ctx) {
        if (ctx == null) return false;
        if (Build.VERSION.SDK_INT < 23) return true;
        try {
            return Settings.System.canWrite(ctx);
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static boolean openNotificationListenerSettings(Context ctx) {
        if (ctx == null) return false;
        if (startAction(ctx, "android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS")) return true;
        if (openAppDetails(ctx)) return true;
        return startAction(ctx, Settings.ACTION_SETTINGS);
    }

    public static boolean openWriteSettings(Context ctx) {
        if (ctx == null) return false;
        if (Build.VERSION.SDK_INT >= 23) {
            try {
                Intent i = new Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS,
                    Uri.parse("package:" + ctx.getPackageName()));
                addNewTaskIfNeeded(ctx, i);
                ctx.startActivity(i);
                return true;
            } catch (Throwable ignored) { }
        }
        if (openAppDetails(ctx)) return true;
        return startAction(ctx, Settings.ACTION_SETTINGS);
    }

    public static List<PermissionItem> inspectDetailedPermissions(Context ctx) {
        List<PermissionItem> list = new ArrayList<PermissionItem>();
        if (ctx == null) return list;
        String pkg = ctx.getPackageName();
        PackageManager pm = ctx.getPackageManager();

        boolean micOk = isGranted(ctx, pm, pkg, "android.permission.RECORD_AUDIO");
        list.add(new PermissionItem(
            "record_audio",
            "麦克风语音权限 (RECORD_AUDIO)",
            micOk ? "可用于「你好大肥鱼」唤醒与 StepAudio 3 实时语音" : "未授权，语音唤醒与实时对话不可用",
            micOk, true, "runtime_audio"
        ));

        boolean locOk = isGranted(ctx, pm, pkg, "android.permission.ACCESS_FINE_LOCATION");
        list.add(new PermissionItem(
            "location",
            "精确定位权限 (ACCESS_FINE_LOCATION)",
            locOk ? "可用于导航、车速、天气与附近充电站" : "未授权，地图定位与附近搜索受限",
            locOk, true, "runtime_location"
        ));

        boolean overlayOk = Build.VERSION.SDK_INT < 23 || canDrawOverlaysSafe(ctx);
        list.add(new PermissionItem(
            "overlay",
            "悬浮窗权限 (SYSTEM_ALERT_WINDOW)",
            overlayOk ? "可用于开机自启与车控浮窗提醒" : "Android 10+ 建议开启以支持自启和浮窗",
            overlayOk, false, "overlay"
        ));

        boolean notifOk = isNotificationListenerEnabled(ctx);
        list.add(new PermissionItem(
            "notif_listener",
            "通知使用权 (MediaListener)",
            notifOk ? "已开启，可读取汽水/QQ/网易云实时歌名与封面" : "开启后可自动同步当前播放歌曲与动态歌词",
            notifOk, false, "notif_listener"
        ));

        boolean writeOk = canWriteSystemSettings(ctx);
        list.add(new PermissionItem(
            "write_settings",
            "修改系统设置 (WRITE_SETTINGS)",
            writeOk ? "已开启，可调节全局屏幕亮度" : "未开启时仅调整当前应用窗口亮度",
            writeOk, false, "write_settings"
        ));

        int bydGranted = 0;
        for (int i = 0; i < BYD_PERMISSIONS.length; i++) {
            if (isGranted(ctx, pm, pkg, BYD_PERMISSIONS[i])) bydGranted++;
        }
        list.add(new PermissionItem(
            "byd_hal",
            "BYD D++ 车控权限 (" + bydGranted + "/12)",
            bydGranted == BYD_PERMISSIONS.length
                ? "12 项 BYDAUTO_*_COMMON 已全部授权"
                : "已授权 " + bydGranted + "/12；实车部分写入可能受系统签名限制，未授权可用演示沙盒",
            bydGranted > 0, false, "adb_guide"
        ));

        boolean asrOk = false;
        try {
            asrOk = android.speech.SpeechRecognizer.isRecognitionAvailable(ctx);
        } catch (Throwable ignored) { }
        list.add(new PermissionItem(
            "local_asr",
            "本地语音识别引擎 (ASR)",
            asrOk ? "系统已安装可用 SpeechRecognizer，可作离线降级兜底" : "系统无内置 ASR 服务，建议配置 StepAudio 3 实时语音或使用按键输入",
            asrOk, false, "accessibility"
        ));

        boolean xiaoDiOk = isStockXiaoDiInstalled(ctx);
        list.add(new PermissionItem(
            "xiaodi",
            "原厂小迪语音共存检测",
            xiaoDiOk ? "已检测到原厂小迪，大肥鱼支持一键转交调用" : "未检测到原厂小迪包（非比亚迪车机属正常）",
            xiaoDiOk, false, "car_settings"
        ));

        return list;
    }

    private static String normalizePkg(String packageName) {
        return (packageName != null && packageName.trim().length() > 0)
            ? packageName.trim() : "com.stradaos.hanspace";
    }

    /** 全部推荐 ADB 授权脚本（含永久固化/语音/定位/悬浮窗/亮度/媒体监听/12项BYD）。 */
    public static String buildRecommendedAdbScript(String packageName) {
        String pkg = normalizePkg(packageName);
        StringBuilder sb = new StringBuilder();
        sb.append("# 汉Space 推荐一键授权脚本（USB 或无线 ADB 终端执行一次，权限断电不掉）\n");
        sb.append("adb shell pm grant ").append(pkg).append(" android.permission.WRITE_SECURE_SETTINGS\n");
        sb.append("adb shell pm grant ").append(pkg).append(" android.permission.RECORD_AUDIO\n");
        sb.append("adb shell pm grant ").append(pkg).append(" android.permission.ACCESS_FINE_LOCATION\n");
        sb.append("adb shell pm grant ").append(pkg).append(" android.permission.ACCESS_COARSE_LOCATION\n");
        sb.append("adb shell appops set ").append(pkg).append(" SYSTEM_ALERT_WINDOW allow\n");
        sb.append("adb shell appops set ").append(pkg).append(" WRITE_SETTINGS allow\n");
        sb.append("adb shell cmd notification allow_listener ").append(pkg).append("/com.stradaos.hanspace.MediaListener\n");
        sb.append("\n# 防掉 ADB 授权与无线调试续期（建议）\n");
        sb.append("adb shell settings put global adb_allowed_connection_time 0\n");
        sb.append("adb shell settings put global adb_enabled 1\n");
        sb.append("adb shell setprop persist.sys.adb.wiress.enable true\n");
        sb.append("\n# BYD D++ 车控权限（12 项）\n");
        sb.append(buildBydOnlyAdbScript(pkg));
        return sb.toString();
    }

    /** 仅 12 项 BYD D++ 权限授权脚本。 */
    public static String buildBydOnlyAdbScript(String packageName) {
        String pkg = normalizePkg(packageName);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < BYD_PERMISSIONS.length; i++) {
            sb.append("adb shell pm grant ").append(pkg).append(' ').append(BYD_PERMISSIONS[i]);
            if (i < BYD_PERMISSIONS.length - 1) sb.append('\n');
        }
        return sb.toString();
    }

    public static boolean hasHomeCategory(Context ctx) {
        if (ctx == null) return false;
        try {
            Intent i = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
            i.setPackage(ctx.getPackageName());
            PackageManager pm = ctx.getPackageManager();
            if (pm == null) return false;
            List<ResolveInfo> list = pm.queryIntentActivities(i, 0);
            return list != null && !list.isEmpty();
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static boolean isAccessibilityGuardEnabled(Context ctx) {
        if (ctx == null) return false;
        if (NotifArt.running) return true;
        try {
            String flat = Settings.Secure.getString(
                ctx.getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            if (flat == null || flat.length() == 0) return false;
            String pkgPrefix = ctx.getPackageName() + "/";
            String[] parts = flat.split(":");
            for (int i = 0; i < parts.length; i++) {
                String entry = parts[i];
                if (entry.startsWith(pkgPrefix) && entry.contains("NotifArt")) {
                    return true;
                }
            }
        } catch (Throwable ignored) { }
        return false;
    }

    /** 可选比亚迪协同模式无障碍守护、通用版默认入口与原厂小迪语音共存/恢复脚本（全部注释化，按需取消注释执行）。 */
    public static String buildLauncherAndXiaoDiAdbScript(String packageName) {
        String pkg = normalizePkg(packageName);
        StringBuilder sb = new StringBuilder();
        sb.append("# [推荐] 比亚迪协同模式：开启汉Space无障碍主页键守护\n");
        sb.append("# adb shell settings put secure enabled_accessibility_services ").append(pkg).append("/com.stradaos.hanspace.NotifArt\n");
        sb.append("# adb shell settings put secure accessibility_enabled 1\n\n");
        sb.append("# [仅 -Phome 通用版可用；比亚迪专享包已移除 CATEGORY_HOME 以通过车机安装校验]\n");
        sb.append("# adb shell cmd package set-home-activity ").append(pkg).append("/com.stradaos.hanspace.Main\n\n");
        sb.append("# [可选] 临时停用原厂小迪语音（避免抢占麦克风，可随时恢复）\n");
        sb.append("# adb shell pm disable-user --user 0 com.byd.autovoice\n\n");
        sb.append("# [恢复] 重新启用原厂小迪语音\n");
        sb.append("# adb shell pm enable --user 0 com.byd.autovoice\n");
        return sb.toString();
    }

    // ───────────────────────── Intent 启动工具 ─────────────────────────

    private static boolean startComponent(Context ctx, String pkg, String cls) {
        try {
            Intent i = new Intent();
            i.setComponent(new ComponentName(pkg, cls));
            addNewTaskIfNeeded(ctx, i);
            ctx.startActivity(i);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean launchPackage(Context ctx, String pkg) {
        try {
            PackageManager pm = ctx.getPackageManager();
            if (pm == null) return false;
            Intent i = pm.getLaunchIntentForPackage(pkg);
            if (i == null) return false;
            addNewTaskIfNeeded(ctx, i);
            ctx.startActivity(i);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean startAction(Context ctx, String action) {
        try {
            Intent i = new Intent(action);
            addNewTaskIfNeeded(ctx, i);
            ctx.startActivity(i);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static void addNewTaskIfNeeded(Context ctx, Intent i) {
        if (!(ctx instanceof Activity)) {
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        }
    }
}
