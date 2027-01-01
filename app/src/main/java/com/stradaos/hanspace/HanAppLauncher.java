package com.stradaos.hanspace;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;

/**
 * L4 unified app launcher for HanSpace.
 * Automatically launches portrait / phone-edition apps in a 9:16 floating window
 * (HanAppFloatService + HanWindowBridge VirtualDisplay, avoiding BYD physical screen rotation),
 * and coordinates navigation app fullscreen <-> center-float transitions cleanly.
 */
public final class HanAppLauncher {

    public interface CenterNavReleaseHook {
        boolean releaseIfHosting(String pkg);
    }

    private static volatile CenterNavReleaseHook centerNavHook;

    private HanAppLauncher() { }

    public static void setCenterNavReleaseHook(CenterNavReleaseHook hook) {
        centerNavHook = hook;
    }

    /**
     * Launches a package using the smart windowing policy:
     * - Portrait / phone apps -> 9:16 floating window (when enabled, overlay granted & Shizuku ready)
     * - Navigation apps -> fullscreen on display 0 (and records nav session so returning Home floats it in center)
     * - Landscape / car apps -> fullscreen on display 0
     */
    public static boolean launchPackage(Context ctx, String pkg) {
        return launchPackage(ctx, pkg, false);
    }

    public static boolean launchPackageFullscreen(Context ctx, String pkg) {
        return launchPackage(ctx, pkg, true);
    }

    public static boolean launchPackageInFloat(Context ctx, String pkg) {
        if (ctx == null || pkg == null || pkg.trim().length() == 0) return false;
        String p = pkg.trim();
        if (HanAppFloatService.canDrawOverlay(ctx) && HanWindowBridge.isReady(ctx)) {
            if (HanAppFloatService.openPortraitFloat(ctx, p, false)) {
                return true;
            }
        }
        return launchPackageFullscreen(ctx, p);
    }

    private static boolean launchPackage(Context ctx, String pkg, boolean forceFullscreen) {
        if (ctx == null || pkg == null || pkg.trim().length() == 0) return false;
        String p = pkg.trim();

        if (!forceFullscreen
                && HanAppWindowPolicy.shouldLaunchInPortraitFloat(ctx, p)
                && HanAppFloatService.canDrawOverlay(ctx)
                && HanWindowBridge.isReady(ctx)) {
            if (HanAppFloatService.openPortraitFloat(ctx, p, false)) {
                return true;
            }
        }

        if (forceFullscreen) {
            HanAppFloatService.allowFullscreenTemporarily(p);
        }

        // If this nav app is currently hosted in HanSpace's center floating window, expand it seamlessly!
        CenterNavReleaseHook hook = centerNavHook;
        if (hook != null && hook.releaseIfHosting(p)) {
            return true;
        }

        try {
            PackageManager pm = ctx.getPackageManager();
            if (pm == null) return false;
            Intent li = pm.getLaunchIntentForPackage(p);
            if (li == null) return false;
            li.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            NotifArt.noteLaunch(li);
            if (HanAppWindowPolicy.isNavigationApp(p)) {
                NotifArt.noteNavAppEntered(p);
            }
            ctx.startActivity(li);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }
}
