package com.stradaos.launcher;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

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

    public static boolean openAdbSettings(Context ctx) {
        if (ctx == null) return false;
        if (startComponent(ctx, "com.byd.byddevelopmenttools", "com.byd.byddevelopmenttools.ADBSettingsActivity")) {
            return true;
        }
        if (startAction(ctx, Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)) return true;
        return startAction(ctx, Settings.ACTION_SETTINGS);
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
            ? packageName.trim() : "com.stradaos.launcher";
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
