package com.stradaos.hanspace;

import android.content.ContentResolver;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;
import android.provider.Settings;

import java.lang.reflect.Method;
import java.net.InetSocketAddress;
import java.net.Socket;

/**
 * Cold-boot self-heal helper for 2022 BYD Han DM-i (DiLink 4.0).
 * Uses legitimately granted WRITE_SECURE_SETTINGS (never bypasses OS checks) to:
 * 1) Re-enable adb_enabled=1 and disable adb_allowed_connection_time expiry (0).
 * 2) Re-attach NotifArt AccessibilityService if home_guard was turned on.
 */
public final class BydAdbKeeper {

    public static final String PREF_ADB_KEEPALIVE = "byd_adb_keepalive";
    private static final String KEY_ADB_ALLOWED_TIME = "adb_allowed_connection_time";
    private static final String KEY_ADB_WIFI_ENABLED = "adb_wifi_enabled";
    private static final String PROP_BYD_WIRESS_ENABLE = "persist.sys.adb.wiress.enable";
    private static final String PROP_BYD_WIRESS_CONN = "sys.connect.adb.wiress";

    private BydAdbKeeper() { }

    public static boolean hasWriteSecureSettings(Context ctx) {
        if (ctx == null) return false;
        try {
            if (Build.VERSION.SDK_INT >= 23) {
                return ctx.checkSelfPermission("android.permission.WRITE_SECURE_SETTINGS")
                    == PackageManager.PERMISSION_GRANTED;
            }
            PackageManager pm = ctx.getPackageManager();
            return pm != null && pm.checkPermission("android.permission.WRITE_SECURE_SETTINGS",
                ctx.getPackageName()) == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static boolean isAdbSettingEnabled(Context ctx) {
        if (ctx == null) return false;
        try {
            ContentResolver cr = ctx.getContentResolver();
            if (Build.VERSION.SDK_INT >= 17) {
                return Settings.Global.getInt(cr, Settings.Global.ADB_ENABLED, 0) == 1;
            }
            return Settings.Secure.getInt(cr, Settings.Secure.ADB_ENABLED, 0) == 1;
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static boolean isLocalAdbPortOpen(int timeoutMs) {
        int timeout = timeoutMs > 0 ? timeoutMs : 300;
        Socket s = new Socket();
        try {
            s.connect(new InetSocketAddress("127.0.0.1", 5555), timeout);
            return true;
        } catch (Throwable ignored) {
            return false;
        } finally {
            try { s.close(); } catch (Throwable ignored) { }
        }
    }

    public static String readBydWirelessAdbProps() {
        String p1 = getSysProp(PROP_BYD_WIRESS_ENABLE);
        String p2 = getSysProp(PROP_BYD_WIRESS_CONN);
        return PROP_BYD_WIRESS_ENABLE + "=" + (p1.length() > 0 ? p1 : "unset")
            + ", " + PROP_BYD_WIRESS_CONN + "=" + (p2.length() > 0 ? p2 : "unset");
    }

    private static String getSysProp(String key) {
        try {
            Class<?> cls = Class.forName("android.os.SystemProperties");
            Method m = cls.getMethod("get", String.class);
            Object v = m.invoke(null, key);
            return v != null ? String.valueOf(v).trim() : "";
        } catch (Throwable ignored) {
            return "";
        }
    }

    /**
     * Pure testable helper: appends component to colon-separated accessibility service CSV
     * without duplicating or dropping existing services.
     */
    public static String mergeAccessibilityServiceList(String currentCsv, String component) {
        String target = component != null ? component.trim() : "";
        if (target.length() == 0) {
            return currentCsv != null ? currentCsv.trim() : "";
        }
        StringBuilder out = new StringBuilder();
        boolean found = false;
        if (currentCsv != null && currentCsv.trim().length() > 0) {
            String[] parts = currentCsv.split(":");
            for (int i = 0; i < parts.length; i++) {
                String entry = parts[i] != null ? parts[i].trim() : "";
                if (entry.length() == 0) continue;
                if (entry.equals(target)) {
                    found = true;
                }
                if (out.length() > 0) out.append(':');
                out.append(entry);
            }
        }
        if (!found) {
            if (out.length() > 0) out.append(':');
            out.append(target);
        }
        return out.toString();
    }

    /**
     * Pure testable helper: appends component to colon-separated notification listener CSV
     * without duplicating or dropping existing listeners.
     */
    public static String mergeNotificationListenerList(String currentCsv, String component) {
        return mergeAccessibilityServiceList(currentCsv, component);
    }

    /**
     * Auto-enables HanSpace MediaListener via WRITE_SECURE_SETTINGS (never bypasses OS checks).
     * Returns true if MediaListener is already enabled or was newly appended.
     */
    public static boolean ensureNotificationListenerEnabled(Context ctx) {
        if (ctx == null) return false;
        try {
            ContentResolver cr = ctx.getContentResolver();
            String cur = Settings.Secure.getString(cr, "enabled_notification_listeners");
            String comp = ctx.getPackageName() + "/com.stradaos.hanspace.MediaListener";
            if (cur != null && (cur.contains(comp) || cur.contains(ctx.getPackageName() + "/.MediaListener"))) {
                return true;
            }
            if (!hasWriteSecureSettings(ctx)) return false;
            String merged = mergeNotificationListenerList(cur, comp);
            Settings.Secure.putString(cr, "enabled_notification_listeners", merged);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static boolean applyOnBootOrLaunch(Context ctx) {
        if (ctx == null) return false;
        if (!hasWriteSecureSettings(ctx)) return false;

        boolean applied = false;
        ContentResolver cr = ctx.getContentResolver();
        SharedPreferences prefs = HanPrefs.open(ctx);

        if (prefs.getBoolean(PREF_ADB_KEEPALIVE, true)) {
            try {
                if (Build.VERSION.SDK_INT >= 17) {
                    Settings.Global.putInt(cr, Settings.Global.ADB_ENABLED, 1);
                    Settings.Global.putLong(cr, KEY_ADB_ALLOWED_TIME, 0L);
                    if (Build.VERSION.SDK_INT >= 30) {
                        try {
                            Settings.Global.putInt(cr, KEY_ADB_WIFI_ENABLED, 1);
                        } catch (Throwable ignored) { }
                    }
                    applied = true;
                } else {
                    Settings.Secure.putInt(cr, Settings.Secure.ADB_ENABLED, 1);
                    applied = true;
                }
            } catch (Throwable ignored) { }
        }

        if (ensureNotificationListenerEnabled(ctx)) {
            applied = true;
        }

        if (prefs.getBoolean("home_guard", false) && !isAccessibilityGuardEnabled(ctx)) {
            try {
                String cur = Settings.Secure.getString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
                String comp = ctx.getPackageName() + "/com.stradaos.hanspace.NotifArt";
                String merged = mergeAccessibilityServiceList(cur, comp);
                Settings.Secure.putString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, merged);
                Settings.Secure.putInt(cr, Settings.Secure.ACCESSIBILITY_ENABLED, 1);
                NotifArt.refresh();
                applied = true;
            } catch (Throwable ignored) { }
        }

        return applied;
    }

    /** Canonical L1 check whether HanSpace NotifArt AccessibilityService guard is active. */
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
}
