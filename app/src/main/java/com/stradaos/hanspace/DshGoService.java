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
        stopBridgeLocked();
        if (sRuntime != null) {
            DshGoRuntime.clearActiveIfSame(sRuntime);
            sRuntime.close();
            sRuntime = null;
        }
        sRunning = false;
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
            startBridgeLocked(bindHost, port, token);
        }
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

    private static void ensureInstances(Context app) {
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
            startBridgeLocked(bindHost, cfg.bridgePort, token);
        }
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

    private static void startBridgeLocked(String host, int port, String token) {
        try {
            DshGoBridgeServer srv = new DshGoBridgeServer(sRuntime, host, port, token);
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
            stopBridgeLocked();
            if (sRuntime != null) {
                DshGoRuntime.clearActiveIfSame(sRuntime);
                sRuntime.close();
                sRuntime = null;
            }
            sRunning = false;
        }
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
