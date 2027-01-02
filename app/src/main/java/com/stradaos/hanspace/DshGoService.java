package com.stradaos.hanspace;

import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.IBinder;

/**
 * Android Service managing the singleton DshGoRuntime and DshGoBridgeServer lifecycle.
 * Uses plain startService() so it stays compatible with Android 4.1 (minSdk 16) through targetSdk 36.
 */
public class DshGoService extends Service {

    private static DshGoRuntime sRuntime;
    private static DshGoBridgeServer sBridge;
    private static boolean sRunning;
    private static DshGoBalanceClient.BalanceListener sBalanceListener;
    private static Thread sBootThread;

    public static synchronized void ensureStarted(Context ctx) {
        if (ctx == null) return;
        Context app = ctx.getApplicationContext();
        Net.init(app);
        ensureInstances(app);
        try {
            app.startService(new Intent(app, DshGoService.class));
        } catch (Throwable ignored) {
            // Even if background start restrictions trigger on Android 8+, in-process singletons remain active.
        }
    }

    public static synchronized void stopService(Context ctx) {
        cleanupLifecycleLocked();
        if (ctx != null) {
            try {
                ctx.getApplicationContext().stopService(new Intent(ctx.getApplicationContext(), DshGoService.class));
            } catch (Throwable ignored) { }
        }
    }

    public static synchronized void reloadConfig(Context ctx) {
        if (ctx == null) return;
        Context app = ctx.getApplicationContext();
        DshGoProviders.Config cfg = DshGoProviders.loadConfig(app);
        if (sRuntime == null) {
            sRuntime = new DshGoRuntime(app);
        } else {
            sRuntime.setConfig(cfg);
        }
        DshGoRuntime.setActive(sRuntime);
        String bindHost = cfg.lanEnabled ? "0.0.0.0" : DshGoBridgeServer.DEFAULT_HOST;
        int port = cfg.bridgePort;
        String token = ensureTokenForConfig(app, cfg);

        boolean needRestart = sBridge == null
                || !sBridge.isRunning()
                || !bindHost.equals(sBridge.getHost())
                || port != sBridge.getPort()
                || !token.equals(sBridge.getToken());
        if (needRestart) {
            stopBridgeLocked();
            startBridgeLocked(app, bindHost, port, token);
        }
        ensureHooksAndBootLocked(app);
    }

    public static synchronized String rotateBridgeToken(Context ctx) {
        if (ctx == null) return "";
        Context app = ctx.getApplicationContext();
        String newToken = DshGoBridgeServer.generateToken();
        app.getSharedPreferences(DshGoProviders.PREF_FILE, Context.MODE_PRIVATE)
                .edit()
                .putString(DshGoProviders.PREF_BRIDGE_TOKEN, newToken)
                .apply();
        reloadConfig(app);
        return newToken;
    }

    public static synchronized DshGoRuntime getRuntime() {
        return sRuntime;
    }

    public static synchronized DshGoBridgeServer getBridge() {
        return sBridge;
    }

    public static synchronized boolean isRunning() {
        return sRunning || (sBridge != null && sBridge.isRunning());
    }

    private static void ensureInstances(final Context app) {
        DshGoProviders.Config cfg = DshGoProviders.loadConfig(app);
        if (sRuntime == null) {
            sRuntime = new DshGoRuntime(app);
        } else {
            sRuntime.setConfig(cfg);
        }
        DshGoRuntime.setActive(sRuntime);
        String bindHost = cfg.lanEnabled ? "0.0.0.0" : DshGoBridgeServer.DEFAULT_HOST;
        String token = ensureTokenForConfig(app, cfg);
        if (sBridge == null || !sBridge.isRunning()) {
            startBridgeLocked(app, bindHost, cfg.bridgePort, token);
        }
        ensureHooksAndBootLocked(app);
    }

    private static void ensureHooksAndBootLocked(final Context app) {
        if (sBalanceListener == null) {
            sBalanceListener = new DshGoBalanceClient.BalanceListener() {
                @Override
                public void onBalanceUpdated(DshGoBalanceClient.BalanceSnapshot snapshot) { }

                @Override
                public void onBalanceAlert(DshGoBalanceClient.AccountBalance urgent, String voicePrompt, boolean critical) {
                    DshGoProactiveHub.getInstance(app).reportBalanceLowEvent(app, urgent, critical);
                }
            };
            DshGoBalanceClient.addListener(sBalanceListener);
        }
        if (sBootThread == null) {
            Thread boot = new Thread(new Runnable() {
                @Override
                public void run() {
                    try {
                        Thread.sleep(10000L);
                        if (Thread.currentThread().isInterrupted()) return;
                        DshGoProactiveHub.getInstance(app).triggerCabinBootAsync(app);
                        Thread.sleep(5000L);
                        if (Thread.currentThread().isInterrupted()) return;
                        DshGoBalanceClient.refreshAll(app, false, DshGoBalanceClient.STARTUP_CACHE_TTL_MS);
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                    } catch (Throwable ignored) { }
                }
            }, "dshgo-boot-tasks");
            boot.setDaemon(true);
            sBootThread = boot;
            boot.start();
        }
    }

    private static void cleanupLifecycleLocked() {
        stopBridgeLocked();
        if (sBalanceListener != null) {
            DshGoBalanceClient.removeListener(sBalanceListener);
            sBalanceListener = null;
        }
        if (sBootThread != null) {
            try { sBootThread.interrupt(); } catch (Throwable ignored) { }
            sBootThread = null;
        }
        if (sRuntime != null) {
            DshGoRuntime.clearActiveIfSame(sRuntime);
            sRuntime.close();
            sRuntime = null;
        }
        sRunning = false;
    }

    private static String ensureTokenForConfig(Context app, DshGoProviders.Config cfg) {
        String token = cfg.bridgeToken != null ? cfg.bridgeToken.trim() : "";
        if (cfg.lanEnabled && token.isEmpty()) {
            token = DshGoBridgeServer.generateToken();
            SharedPreferences p = app.getSharedPreferences(DshGoProviders.PREF_FILE, Context.MODE_PRIVATE);
            p.edit().putString(DshGoProviders.PREF_BRIDGE_TOKEN, token).apply();
        }
        return token;
    }

    private static void startBridgeLocked(Context app, String host, int port, String token) {
        try {
            DshGoBridgeServer srv = new DshGoBridgeServer(sRuntime, host, port, token);
            srv.setAppContext(app);
            srv.start();
            sBridge = srv;
            sRunning = true;
        } catch (Throwable ignored) {
            sBridge = null;
            sRunning = false;
        }
    }

    private static void stopBridgeLocked() {
        if (sBridge != null) {
            try { sBridge.stop(); } catch (Throwable ignored) { }
            sBridge = null;
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        try { BydVehicleCoordinator.attach(getApplicationContext()); } catch (Throwable ignored) { }
        synchronized (DshGoService.class) {
            Net.init(getApplicationContext());
            ensureInstances(getApplicationContext());
            sRunning = true;
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        synchronized (DshGoService.class) {
            ensureInstances(getApplicationContext());
            sRunning = true;
        }
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        synchronized (DshGoService.class) {
            cleanupLifecycleLocked();
        }
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
