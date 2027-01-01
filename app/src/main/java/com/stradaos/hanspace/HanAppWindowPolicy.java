package com.stradaos.hanspace;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ActivityInfo;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Rect;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Pure L1 windowing policy for 2022 BYD Han DM-i (DiLink 4.0):
 * 1) Recognizes all navigation apps that should float in the center stage when returning to HanSpace.
 * 2) Unified, manifest-driven classifier for portrait / phone-edition apps (zero brittle app-by-app
 *    maintenance): detects portrait-oriented apps (e.g. Douyin, Quark, Xunlei, WeChat, Xiaohongshu)
 *    AND standard user-installed Android phone apps while automatically keeping OEM/BYD, TV/Leanback,
 *    HD, Car/Auto/IoT editions, Launchers, and landscape-native apps fullscreen.
 * 3) Computes non-overlapping center-nav and portrait-phone window bounds for landscape/portrait screens.
 *
 * Strict L1 purity: depends ONLY on HanPrefs & ChinaCarNav. Java 8 / minSdk 16 compatible.
 */
public final class HanAppWindowPolicy {

    public static final String PREF_NAV_HOME_FLOAT = "han_nav_home_float";
    public static final String PREF_PORTRAIT_APP_FLOAT = "han_portrait_app_float";
    public static final String PREF_APP_FLOAT_OVERRIDES = "han_app_float_overrides";

    public static final int OVERRIDE_AUTO = 0;
    public static final int OVERRIDE_FORCE_FLOAT = 1;
    public static final int OVERRIDE_FORCE_FULL = 2;

    /** Car / TV / HD / landscape-native package markers that must NOT be forced into portrait phone windows. */
    private static final String[] CAR_OR_LANDSCAPE_MARKERS = {
        ".auto",
        ".car",
        ".iot",
        ".tv",
        ".hd",
        ".desktop",
        "musiccar",
        "markethd",
        "karaoketv",
        "bydmusic",
        "bydauto",
        "carstatus",
        "vehicleplayer",
        "carlauncher",
        "carplay",
        "hicar",
        "carlife",
        "amapauto",
        "naviauto",
        "mapauto",
        "wecarnavi",
        "automap"
    };

    private static volatile Set<String> cachedHomePkgs = new HashSet<String>();
    private static volatile long cachedHomePkgsAtMs;

    private HanAppWindowPolicy() { }

    public static boolean isNavHomeFloatEnabled(Context ctx) {
        SharedPreferences sp = HanPrefs.open(ctx);
        return sp == null || sp.getBoolean(PREF_NAV_HOME_FLOAT, true);
    }

    public static void setNavHomeFloatEnabled(Context ctx, boolean enabled) {
        SharedPreferences.Editor ed = HanPrefs.edit(ctx);
        if (ed != null) ed.putBoolean(PREF_NAV_HOME_FLOAT, enabled).apply();
    }

    public static boolean isPortraitAppFloatEnabled(Context ctx) {
        SharedPreferences sp = HanPrefs.open(ctx);
        return sp == null || sp.getBoolean(PREF_PORTRAIT_APP_FLOAT, true);
    }

    public static void setPortraitAppFloatEnabled(Context ctx, boolean enabled) {
        SharedPreferences.Editor ed = HanPrefs.edit(ctx);
        if (ed != null) ed.putBoolean(PREF_PORTRAIT_APP_FLOAT, enabled).apply();
    }

    public static int getAppOverride(Context ctx, String pkg) {
        if (pkg == null || pkg.trim().length() == 0) return OVERRIDE_AUTO;
        SharedPreferences sp = HanPrefs.open(ctx);
        if (sp == null) return OVERRIDE_AUTO;
        Map<String, Integer> map = parseOverrides(sp.getString(PREF_APP_FLOAT_OVERRIDES, ""));
        Integer v = map.get(pkg.trim());
        return v != null ? v.intValue() : OVERRIDE_AUTO;
    }

    public static void setAppOverride(Context ctx, String pkg, int mode) {
        if (pkg == null || pkg.trim().length() == 0) return;
        SharedPreferences sp = HanPrefs.open(ctx);
        if (sp == null) return;
        Map<String, Integer> map = parseOverrides(sp.getString(PREF_APP_FLOAT_OVERRIDES, ""));
        String key = pkg.trim();
        if (mode == OVERRIDE_AUTO) map.remove(key);
        else map.put(key, Integer.valueOf(mode));
        sp.edit().putString(PREF_APP_FLOAT_OVERRIDES, serializeOverrides(map)).apply();
    }

    static Map<String, Integer> parseOverrides(String raw) {
        Map<String, Integer> out = new HashMap<String, Integer>();
        if (raw == null || raw.trim().length() == 0) return out;
        String[] entries = raw.split(";");
        for (int i = 0; i < entries.length; i++) {
            String e = entries[i].trim();
            int eq = e.indexOf('=');
            if (eq <= 0 || eq >= e.length() - 1) continue;
            String p = e.substring(0, eq).trim();
            String v = e.substring(eq + 1).trim();
            if ("1".equals(v) || "float".equalsIgnoreCase(v)) out.put(p, Integer.valueOf(OVERRIDE_FORCE_FLOAT));
            else if ("2".equals(v) || "full".equalsIgnoreCase(v)) out.put(p, Integer.valueOf(OVERRIDE_FORCE_FULL));
        }
        return out;
    }

    static String serializeOverrides(Map<String, Integer> map) {
        if (map == null || map.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, Integer> e : map.entrySet()) {
            if (e.getValue() == null || e.getValue().intValue() == OVERRIDE_AUTO) continue;
            if (sb.length() > 0) sb.append(';');
            sb.append(e.getKey()).append('=').append(e.getValue().intValue());
        }
        return sb.toString();
    }

    /** Recognizes all in-car and mobile navigation apps (AutoMap, Amap, Baidu, Sogou, Tencent, Petal, Google, Waze). */
    public static boolean isNavigationApp(String pkg) {
        if (pkg == null) return false;
        String p = pkg.trim();
        if (p.length() == 0) return false;
        if (ChinaCarNav.isKnownNavPackage(p)) return true;
        String low = p.toLowerCase(Locale.US);
        return low.equals("com.sogou.map.android.maps")
                || low.equals("com.tencent.map")
                || low.equals("com.google.android.apps.maps")
                || low.equals("com.waze")
                || low.contains(".mapauto")
                || low.contains(".naviauto")
                || low.contains(".automap");
    }

    public static boolean isPortraitOrientation(int screenOrientation) {
        return screenOrientation == ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                || screenOrientation == ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
                || screenOrientation == ActivityInfo.SCREEN_ORIENTATION_REVERSE_PORTRAIT
                || screenOrientation == ActivityInfo.SCREEN_ORIENTATION_USER_PORTRAIT;
    }

    public static boolean isLandscapeOrientation(int screenOrientation) {
        return screenOrientation == ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                || screenOrientation == ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                || screenOrientation == ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE
                || screenOrientation == ActivityInfo.SCREEN_ORIENTATION_USER_LANDSCAPE;
    }

    public static boolean isSystemOrCarNativePackage(String pkg) {
        if (pkg == null) return true;
        String low = pkg.trim().toLowerCase(Locale.US);
        if (low.length() == 0) return true;
        if ("android".equals(low)
                || low.startsWith("com.stradaos.")
                || low.startsWith("com.byd.")
                || low.startsWith("com.android.")
                || low.startsWith("com.sfcar.")
                || low.startsWith("com.huiaichang.")
                || low.startsWith("moe.shizuku.")
                || low.startsWith("l1tech.com.")
                || low.equals("com.cardevbridge")
                || low.equals("com.example.byd")
                || low.equals("com.example.amapservice")
                || low.equals("com.xdja.containerservice")) {
            return true;
        }
        for (int i = 0; i < CAR_OR_LANDSCAPE_MARKERS.length; i++) {
            if (low.contains(CAR_OR_LANDSCAPE_MARKERS[i])) return true;
        }
        return false;
    }

    /** Backwards-compatible JVM-testable overload. */
    public static boolean classifyPortraitPhoneApp(String pkg, int launcherOrient,
                                                   int portraitActCount, int landActCount,
                                                   boolean isSystemApp, int userOverride) {
        int approxTotal = Math.max(portraitActCount + landActCount, 10);
        return classifyPortraitPhoneApp(pkg, launcherOrient, portraitActCount, landActCount,
                approxTotal, isSystemApp, false, userOverride);
    }

    /**
     * Unified structural portrait / phone-edition app classifier (zero hardcoded phone-app list).
     *
     * Priority:
     * 1) Explicit user override (FORCE_FLOAT / FORCE_FULL)
     * 2) Never treat HanSpace, Navigation apps, OEM/System/Car/TV/HD/Auto/Launcher apps as portrait phone apps
     * 3) Explicit launcher screenOrientation: portrait -> true, landscape -> false
     * 4) Manifest Activity orientation distribution:
     *    - portraitActCount > 0 && portraitActCount >= landActCount -> true (e.g. Douyin 4P/0L, Quark 142P/17L, Xunlei 931P/15L)
     *    - landActCount > 0 && landActCount * 5 >= totalActCount (>=20% explicitly landscape) -> false (landscape apps/games)
     * 5) Remaining user-installed 3rd-party apps (non-system, non-car/TV/HD, not landscape) are standard
     *    Android mobile phone apps -> true!
     */
    public static boolean classifyPortraitPhoneApp(String pkg, int launcherOrient,
                                                   int portraitActCount, int landActCount,
                                                   int totalActCount, boolean isSystemApp,
                                                   boolean isTvOrHomeApp, int userOverride) {
        if (pkg == null || pkg.trim().length() == 0) return false;
        String p = pkg.trim();
        if (p.startsWith("com.stradaos.")) return false;
        if (userOverride == OVERRIDE_FORCE_FLOAT) return true;
        if (userOverride == OVERRIDE_FORCE_FULL) return false;
        if (isNavigationApp(p)) return false;
        if (isTvOrHomeApp || isSystemOrCarNativePackage(p)) return false;
        if (isPortraitOrientation(launcherOrient)) return true;
        if (isLandscapeOrientation(launcherOrient)) return false;
        if (isSystemApp) return false;
        if (portraitActCount > 0 && portraitActCount >= landActCount) return true;
        int total = Math.max(1, totalActCount);
        if (landActCount > 0 && landActCount * 5 >= total) return false;
        // Unified rule: any remaining non-system, non-car/TV, non-landscape user-installed Android APK
        // is a mobile phone-edition app (e.g., v2rayNG, Salt Player, Poweramp, ADBHelper, StreamMusic, WeChat, etc.)
        return true;
    }

    private static Set<String> getHomePackagesCached(PackageManager pm) {
        long now = System.currentTimeMillis();
        if (cachedHomePkgsAtMs > 0L && (now - cachedHomePkgsAtMs) < 30_000L) {
            return cachedHomePkgs;
        }
        Set<String> homes = new HashSet<String>();
        try {
            Intent home = new Intent(Intent.ACTION_MAIN);
            home.addCategory(Intent.CATEGORY_HOME);
            List<ResolveInfo> list = pm.queryIntentActivities(home, 0);
            if (list != null) {
                for (int i = 0; i < list.size(); i++) {
                    ResolveInfo r = list.get(i);
                    if (r != null && r.activityInfo != null && r.activityInfo.packageName != null) {
                        homes.add(r.activityInfo.packageName);
                    }
                }
            }
        } catch (Throwable ignored) { }
        cachedHomePkgs = homes;
        cachedHomePkgsAtMs = now;
        return homes;
    }

    /** Live Android inspection combining PackageManager activity metadata, TV/Home checks, and user overrides. */
    public static boolean isPortraitPhoneApp(Context ctx, String pkg) {
        if (ctx == null || pkg == null || pkg.trim().length() == 0) return false;
        String p = pkg.trim();
        int override = getAppOverride(ctx, p);
        if (override == OVERRIDE_FORCE_FLOAT) return true;
        if (override == OVERRIDE_FORCE_FULL) return false;
        if (p.startsWith("com.stradaos.") || isNavigationApp(p) || isSystemOrCarNativePackage(p)) {
            return false;
        }
        int launcherOrient = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED;
        int portraitCnt = 0;
        int landCnt = 0;
        int totalCnt = 0;
        boolean isSys = false;
        boolean isTvOrHome = false;
        try {
            PackageManager pm = ctx.getPackageManager();
            if (pm != null) {
                if (getHomePackagesCached(pm).contains(p)) {
                    isTvOrHome = true;
                }
                if (!isTvOrHome && android.os.Build.VERSION.SDK_INT >= 21) {
                    Intent lb = pm.getLeanbackLaunchIntentForPackage(p);
                    Intent norm = pm.getLaunchIntentForPackage(p);
                    if (lb != null && norm == null) {
                        isTvOrHome = true;
                    }
                }
                Intent launch = pm.getLaunchIntentForPackage(p);
                if (launch != null) {
                    ResolveInfo ri = pm.resolveActivity(launch, 0);
                    if (ri != null && ri.activityInfo != null) {
                        launcherOrient = ri.activityInfo.screenOrientation;
                    }
                }
                PackageInfo pi = pm.getPackageInfo(p, PackageManager.GET_ACTIVITIES);
                if (pi != null) {
                    if (pi.applicationInfo != null) {
                        isSys = (pi.applicationInfo.flags & ApplicationInfo.FLAG_SYSTEM) != 0;
                    }
                    if (pi.activities != null) {
                        totalCnt = pi.activities.length;
                        for (int i = 0; i < pi.activities.length; i++) {
                            int o = pi.activities[i].screenOrientation;
                            if (isPortraitOrientation(o)) portraitCnt++;
                            else if (isLandscapeOrientation(o)) landCnt++;
                        }
                    }
                }
            }
        } catch (Throwable ignored) { }
        return classifyPortraitPhoneApp(p, launcherOrient, portraitCnt, landCnt, totalCnt, isSys, isTvOrHome, override);
    }

    public static boolean shouldLaunchInPortraitFloat(Context ctx, String pkg) {
        return isPortraitAppFloatEnabled(ctx) && isPortraitPhoneApp(ctx, pkg);
    }

    /**
     * Computes the exact center-corridor bounds for the embedded floating Navigation window on HanSpace.
     * On 1920x1080 landscape, sits cleanly between left AI card (~28%) and right Music card (~28%),
     * below the top status bar and above the bottom floating dock.
     */
    public static int[] computeCenterNavBounds(int screenW, int screenH) {
        int sw = Math.max(640, screenW);
        int sh = Math.max(480, screenH);
        if (sw >= sh) {
            int sideMargin = Math.round(sw * 0.285f);
            int w = Math.max(480, Math.min(920, sw - sideMargin * 2));
            int left = (sw - w) / 2;
            int top = Math.max(54, Math.round(sh * 0.056f));
            int bottomPad = Math.max(92, Math.round(sh * 0.094f));
            int h = Math.max(360, sh - top - bottomPad);
            return new int[]{left, top, w, h};
        } else {
            int w = Math.round(sw * 0.88f);
            int h = Math.round(sh * 0.46f);
            int left = (sw - w) / 2;
            int top = Math.round(sh * 0.22f);
            return new int[]{left, top, w, h};
        }
    }

    /**
     * Computes crisp 9:16 portrait smartphone floating window bounds (x, y, w, h) centered on screen.
     */
    public static int[] computePortraitFloatBounds(int screenW, int screenH) {
        int sw = Math.max(640, screenW);
        int sh = Math.max(480, screenH);
        if (sw >= sh) {
            int h = Math.max(520, Math.min(920, Math.round(sh * 0.84f)));
            int w = Math.max(340, Math.min(540, Math.round(h * 9f / 16f)));
            int left = (sw - w) / 2;
            int top = Math.max(48, (sh - h) / 2 - Math.round(sh * 0.02f));
            return new int[]{left, top, w, h};
        } else {
            int w = Math.round(sw * 0.78f);
            int h = Math.round(sh * 0.72f);
            return new int[]{(sw - w) / 2, (sh - h) / 2, w, h};
        }
    }

    public static Rect toRect(int[] xywh) {
        if (xywh == null || xywh.length < 4) return new Rect(0, 0, 500, 860);
        return new Rect(xywh[0], xywh[1], xywh[0] + xywh[2], xywh[1] + xywh[3]);
    }
}
