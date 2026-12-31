package com.stradaos.hanspace;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;

/**
 * BYD DiLink trip-safe boot receiver.
 * 1) Immediately restores legitimately granted ADB keepalive & accessibility guard via BydAdbKeeper.
 * 2) Applies a configurable DiLink boot grace delay (default 4s, tunable 0..15s in HanThemeWorkshop)
 *    before foregrounding HanSpace so BYD's factory trip/odometer daemon initializes cleanly and
 *    avoids the notorious "trip not recorded" bug seen on instant-takeover third-party launchers.
 * Strict Java 8 / minSdk 16 compatible.
 */
public class BootReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(final Context c, Intent i) {
        if (c == null) return;
        final Context appCtx = c.getApplicationContext() != null ? c.getApplicationContext() : c;
        try { BydVehicleCoordinator.attach(appCtx); } catch (Throwable ignored) { }
        try { BydAdbKeeper.applyOnBootOrLaunch(appCtx); } catch (Throwable ignored) { }
        android.content.SharedPreferences sp = HanPrefs.open(appCtx);
        if (sp == null || !sp.getBoolean("boot_open", false)) {
            return;
        }
        int delaySec = HanThemeWorkshop.getBootDelaySec(appCtx);
        if (delaySec <= 0) {
            launchMain(appCtx);
            return;
        }
        final PendingResult pending = goAsync();
        final long delayMs = delaySec * 1000L;
        new Handler(Looper.getMainLooper()).postDelayed(new Runnable() {
            public void run() {
                try {
                    launchMain(appCtx);
                } finally {
                    if (pending != null) {
                        try { pending.finish(); } catch (Throwable ignored) { }
                    }
                }
            }
        }, delayMs);
    }

    private static void launchMain(Context c) {
        try {
            c.startActivity(new Intent(c, HanSpaceActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT));
        } catch (Throwable ignored) { }
    }
}
