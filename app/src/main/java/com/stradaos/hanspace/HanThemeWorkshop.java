package com.stradaos.hanspace;

import android.app.ActivityManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.net.TrafficStats;
import android.os.Build;
import android.os.Environment;
import android.os.StatFs;
import android.text.TextUtils;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * HanSpace 3.2 Theme Packs, Performance Governor, DiLink Trip-Safe Boot Delay,
 * Pinned Favorite Apps store, and Car Owner Toolbox utilities (zero VIP / zero ads).
 * Strict Java 8 / minSdk 16 compatible.
 */
public final class HanThemeWorkshop {

    public static final String PREF_FILE = HanPrefs.PREF_FILE;
    public static final String PREF_THEME_PACK = "hanspace_theme_pack";
    public static final String PREF_PERF_MODE = "hanspace_perf_mode";
    public static final String PREF_BOOT_DELAY_SEC = "byd_boot_delay_sec";
    public static final String PREF_FAV_APPS = "hanspace_fav_apps";
    public static final String PREF_CAR_SFX = "hanspace_car_sfx";
    public static final String PREF_COMPAT_SNAPSHOT_BLUR = HanPrefs.KEY_COMPAT_SNAPSHOT_BLUR;

    // Performance governor modes (eliminates lag on Snapdragon 665/690 DiLink units)
    public static final String PERF_SMOOTH_60 = "smooth_60";
    public static final String PERF_BALANCED_30 = "balanced_30";
    public static final String PERF_LITE_STATIC = "lite_static";

    public static final int DEFAULT_BOOT_DELAY_SEC = 4;
    public static final int MAX_FAV_APPS = 8;

    private static long sessionRxBaseline = -1L;
    private static long sessionTxBaseline = -1L;

    public static final class ThemePack {
        public final String id;
        public final String name;
        public final String subtitle;
        public final String accentHex;
        public final int accentColor;
        public final String wallpaperMode;
        public final String carPaintId;
        public final float glassAlpha;
        public final int cornerRadiusDp;
        public final boolean preferLight;

        public ThemePack(String id, String name, String subtitle, String accentHex, int accentColor,
                         String wallpaperMode, String carPaintId, float glassAlpha, int cornerRadiusDp,
                         boolean preferLight) {
            this.id = id;
            this.name = name;
            this.subtitle = subtitle;
            this.accentHex = accentHex;
            this.accentColor = accentColor;
            this.wallpaperMode = wallpaperMode;
            this.carPaintId = carPaintId;
            this.glassAlpha = glassAlpha;
            this.cornerRadiusDp = cornerRadiusDp;
            this.preferLight = preferLight;
        }
    }

    public static final ThemePack[] PACKS = {
        new ThemePack(
            "ocean_whale", "深海鲸光", "星际钴蓝 · 极光蓝汉车模",
            "#4D6BFF", 0xFF4D6BFF, HanPrefs.WALLPAPER_LIVE_OCEAN,
            "aurora_blue", 0.78f, 24, false),
        new ThemePack(
            "liquid_glisse", "液态流光", "Glissé 通透折光 · 单点钴蓝 · 玄空黑曜石",
            "#3D7FFF", 0xFF3D7FFF, HanPrefs.WALLPAPER_LIVE_STARLIGHT,
            "obsidian_black", 0.72f, 24, false),
        new ThemePack(
            "dragon_crimson", "龙颜赤焰", "赤帝红韵 · 晨曦鎏金光晕",
            "#D94653", 0xFFD94653, HanPrefs.WALLPAPER_LIVE_DAWN,
            "emperor_red", 0.78f, 22, false),
        new ThemePack(
            "cyber_neon", "玄空石墨", "雨夜静谧 · 玄空黑曜石",
            "#25D9D0", 0xFF25D9D0, HanPrefs.WALLPAPER_LIVE_RAIN_NEON,
            "obsidian_black", 0.76f, 24, false),
        new ThemePack(
            "jade_mountain", "千山墨翠", "国风千山翠 · 星海流光",
            "#22C58B", 0xFF22C58B, HanPrefs.WALLPAPER_LIVE_STARLIGHT,
            "emerald_green", 0.78f, 22, false),
        new ThemePack(
            "alabaster_minimal", "极简雪域", "雪域白车漆 · 液态高清静谧",
            "#3B63F6", 0xFF3B63F6, "mirage:liquido",
            "snow_white", 0.86f, 20, true)
    };

    public static final class ToolboxStats {
        public final long availRamMb;
        public final long totalRamMb;
        public final long freeStorageMb;
        public final long totalStorageMb;
        public final long appCacheKb;
        public final long sessionDataKb;

        public ToolboxStats(long availRamMb, long totalRamMb, long freeStorageMb,
                            long totalStorageMb, long appCacheKb, long sessionDataKb) {
            this.availRamMb = availRamMb;
            this.totalRamMb = totalRamMb;
            this.freeStorageMb = freeStorageMb;
            this.totalStorageMb = totalStorageMb;
            this.appCacheKb = appCacheKb;
            this.sessionDataKb = sessionDataKb;
        }

        public int ramUsedPct() {
            if (totalRamMb <= 0L) return 0;
            long used = Math.max(0L, totalRamMb - availRamMb);
            return (int) Math.min(100L, Math.round((used * 100.0) / totalRamMb));
        }
    }

    private HanThemeWorkshop() { }

    // ───────────────────────── Theme Packs ─────────────────────────

    public static ThemePack findPack(String id) {
        if (id != null) {
            String key = id.trim().toLowerCase(Locale.US);
            for (int i = 0; i < PACKS.length; i++) {
                if (PACKS[i].id.equals(key) || PACKS[i].name.equals(id.trim())) {
                    return PACKS[i];
                }
            }
        }
        return PACKS[0];
    }

    public static String getSavedPackId(Context c) {
        if (c == null) return PACKS[0].id;
        try {
            return c.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE)
                .getString(PREF_THEME_PACK, PACKS[0].id);
        } catch (Throwable ignored) {
            return PACKS[0].id;
        }
    }

    public static void savePackId(Context c, String id) {
        if (c == null) return;
        ThemePack p = findPack(id);
        try {
            c.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE)
                .edit().putString(PREF_THEME_PACK, p.id).apply();
        } catch (Throwable ignored) { }
    }

    // ───────────────────────── Performance Governor ─────────────────────────

    public static String normalizePerfMode(String mode) {
        if (mode == null) return PERF_SMOOTH_60;
        String m = mode.trim().toLowerCase(Locale.US);
        if (PERF_BALANCED_30.equals(m) || "30".equals(m) || "balanced".equals(m)) return PERF_BALANCED_30;
        if (PERF_LITE_STATIC.equals(m) || "static".equals(m) || "lite".equals(m)) return PERF_LITE_STATIC;
        return PERF_SMOOTH_60;
    }

    public static long frameIntervalMsForPerf(String mode) {
        String m = normalizePerfMode(mode);
        if (PERF_LITE_STATIC.equals(m)) return 0L; // static single-frame
        if (PERF_BALANCED_30.equals(m)) return 33L;
        return 16L;
    }

    public static String perfModeLabel(String mode) {
        String m = normalizePerfMode(mode);
        if (PERF_BALANCED_30.equals(m)) return "均衡 30fps（护航省电）";
        if (PERF_LITE_STATIC.equals(m)) return "极速静态（低配零卡顿）";
        return "丝滑 60fps（旗舰动效）";
    }

    public static String getPerfMode(Context c) {
        if (c == null) return PERF_SMOOTH_60;
        try {
            return normalizePerfMode(c.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE)
                .getString(PREF_PERF_MODE, PERF_SMOOTH_60));
        } catch (Throwable ignored) {
            return PERF_SMOOTH_60;
        }
    }

    public static void setPerfMode(Context c, String mode) {
        if (c == null) return;
        try {
            c.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE)
                .edit().putString(PREF_PERF_MODE, normalizePerfMode(mode)).apply();
        } catch (Throwable ignored) { }
    }

    // ───────────────────────── DEC-03: Compat Snapshot Blur (Bypass RenderEffect on API 31+) ─────────────────────────

    /**
     * Pure detector for commercial emulators / non-standard virtual GPUs (e.g. Tencent Androws,
     * Android Studio ranchu/goldfish, VirtualBox, Nox, BlueStacks) where RenderEffect / RuntimeShader
     * on API 31+ can exhibit rendering distortion or flicker.
     */
    public static boolean isKnownCompatBlurDevice(String fingerprint, String model, String hardware, String product) {
        String combined = ((fingerprint != null ? fingerprint : "") + " "
            + (model != null ? model : "") + " "
            + (hardware != null ? hardware : "") + " "
            + (product != null ? product : "")).toLowerCase(Locale.US);
        return combined.contains("androws")
            || combined.contains("tencent")
            || combined.contains("ttvm")
            || combined.contains("ranchu")
            || combined.contains("goldfish")
            || combined.contains("vbox")
            || combined.contains("bluestacks")
            || combined.contains("nox")
            || combined.contains("genymotion")
            || combined.contains("emulator");
    }

    public static boolean isKnownCompatBlurDevice() {
        return isKnownCompatBlurDevice(Build.FINGERPRINT, Build.MODEL, Build.HARDWARE, Build.PRODUCT);
    }

    /**
     * Returns true when compatible 1/8 boxBlur snapshot mode is enabled (bypassing API 31+ RenderEffect).
     * Respects explicit user preference first; otherwise auto-enables on known commercial emulators.
     */
    public static boolean isCompatSnapshotBlurEnabled(Context c) {
        if (c != null) {
            try {
                SharedPreferences sp = HanPrefs.open(c);
                if (sp != null) {
                    if (sp.contains(PREF_COMPAT_SNAPSHOT_BLUR)) {
                        return sp.getBoolean(PREF_COMPAT_SNAPSHOT_BLUR, false);
                    }
                    if (sp.contains("cr_live") && !sp.getBoolean("cr_live", true)) {
                        return true;
                    }
                }
            } catch (Throwable ignored) { }
        }
        return isKnownCompatBlurDevice();
    }

    public static void setCompatSnapshotBlurEnabled(Context c, boolean enabled) {
        if (c == null) return;
        try {
            SharedPreferences.Editor ed = HanPrefs.edit(c);
            if (ed != null) {
                ed.putBoolean(PREF_COMPAT_SNAPSHOT_BLUR, enabled);
                ed.putBoolean("cr_live", !enabled);
                ed.apply();
            }
        } catch (Throwable ignored) { }
    }

    public static String blurEngineStatusLabel(int sdkInt, boolean compatEnabled) {
        if (sdkInt < 31) {
            return "API " + sdkInt + " · 1/8 硬件无关快照模糊（DiLink 原生路径）";
        }
        if (compatEnabled) {
            return "API " + sdkInt + " · 兼容快照模糊（已绕过 RenderEffect）";
        }
        return "API " + sdkInt + " · GPU RenderEffect 实时毛玻璃";
    }

    public static String blurEngineStatusLabel(Context c) {
        return blurEngineStatusLabel(Build.VERSION.SDK_INT, isCompatSnapshotBlurEnabled(c));
    }

    // ───────────────────────── DiLink Trip-Safe Boot Delay ─────────────────────────

    /** Pure clamp: 0..15 seconds (default 4s lets DiLink trip logger initialize first). */
    public static int clampBootDelaySec(int sec) {
        if (sec < 0) return 0;
        if (sec > 15) return 15;
        return sec;
    }

    public static int getBootDelaySec(Context c) {
        if (c == null) return DEFAULT_BOOT_DELAY_SEC;
        try {
            return clampBootDelaySec(c.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE)
                .getInt(PREF_BOOT_DELAY_SEC, DEFAULT_BOOT_DELAY_SEC));
        } catch (Throwable ignored) {
            return DEFAULT_BOOT_DELAY_SEC;
        }
    }

    public static void setBootDelaySec(Context c, int sec) {
        if (c == null) return;
        try {
            c.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE)
                .edit().putInt(PREF_BOOT_DELAY_SEC, clampBootDelaySec(sec)).apply();
        } catch (Throwable ignored) { }
    }

    // ───────────────────────── Car Model Sound FX toggle ─────────────────────────

    public static boolean isCarSfxEnabled(Context c) {
        if (c == null) return true;
        try {
            return c.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE)
                .getBoolean(PREF_CAR_SFX, true);
        } catch (Throwable ignored) {
            return true;
        }
    }

    public static void setCarSfxEnabled(Context c, boolean on) {
        if (c == null) return;
        try {
            c.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE)
                .edit().putBoolean(PREF_CAR_SFX, on).apply();
        } catch (Throwable ignored) { }
    }

    // ───────────────────────── Favorite / Pinned Apps ─────────────────────────

    public static List<String> parseFavCsv(String csv) {
        List<String> out = new ArrayList<String>();
        if (csv == null || csv.trim().length() == 0) return out;
        String[] parts = csv.split(",");
        for (int i = 0; i < parts.length; i++) {
            String p = parts[i] != null ? parts[i].trim() : "";
            if (p.length() > 0 && !out.contains(p) && out.size() < MAX_FAV_APPS) {
                out.add(p);
            }
        }
        return out;
    }

    public static String toggleFavInCsv(String csv, String pkg) {
        String p = pkg != null ? pkg.trim() : "";
        if (p.length() == 0) return csv != null ? csv : "";
        List<String> list = parseFavCsv(csv);
        if (list.contains(p)) {
            list.remove(p);
        } else {
            if (list.size() >= MAX_FAV_APPS) list.remove(list.size() - 1);
            list.add(0, p);
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < list.size(); i++) {
            if (i > 0) sb.append(',');
            sb.append(list.get(i));
        }
        return sb.toString();
    }

    public static List<String> getFavoriteApps(Context c) {
        if (c == null) return new ArrayList<String>();
        try {
            String raw = c.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE)
                .getString(PREF_FAV_APPS, "");
            return parseFavCsv(raw);
        } catch (Throwable ignored) {
            return new ArrayList<String>();
        }
    }

    public static boolean isFavoriteApp(Context c, String pkg) {
        if (pkg == null || pkg.length() == 0) return false;
        return getFavoriteApps(c).contains(pkg);
    }

    public static boolean toggleFavoriteApp(Context c, String pkg) {
        if (c == null || pkg == null || pkg.trim().length() == 0) return false;
        SharedPreferences sp = c.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE);
        String oldCsv = sp.getString(PREF_FAV_APPS, "");
        String nextCsv = toggleFavInCsv(oldCsv, pkg);
        sp.edit().putString(PREF_FAV_APPS, nextCsv).apply();
        return parseFavCsv(nextCsv).contains(pkg.trim());
    }

    // ───────────────────────── Car Owner Toolbox Diagnostics & Safe Cleanup ─────────────────────────

    public static ToolboxStats collectToolboxStats(Context c) {
        long availRamMb = 0L, totalRamMb = 0L;
        long freeStorageMb = 0L, totalStorageMb = 0L;
        long appCacheKb = 0L;
        long sessionDataKb = 0L;
        if (c != null) {
            try {
                ActivityManager am = (ActivityManager) c.getSystemService(Context.ACTIVITY_SERVICE);
                if (am != null) {
                    ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
                    am.getMemoryInfo(mi);
                    availRamMb = mi.availMem / (1024L * 1024L);
                    totalRamMb = mi.totalMem / (1024L * 1024L);
                }
            } catch (Throwable ignored) { }
            try {
                File dataDir = Environment.getDataDirectory();
                StatFs sf = new StatFs(dataDir.getPath());
                long bs = getStatBlockSize(sf);
                freeStorageMb = (getStatAvailBlocks(sf) * bs) / (1024L * 1024L);
                totalStorageMb = (getStatTotalBlocks(sf) * bs) / (1024L * 1024L);
            } catch (Throwable ignored) { }
            try {
                appCacheKb = dirSizeBytes(c.getCacheDir()) / 1024L;
            } catch (Throwable ignored) { }
            try {
                long rx = TrafficStats.getTotalRxBytes();
                long tx = TrafficStats.getTotalTxBytes();
                if (rx >= 0 && tx >= 0) {
                    if (sessionRxBaseline < 0L) {
                        sessionRxBaseline = rx;
                        sessionTxBaseline = tx;
                    }
                    sessionDataKb = Math.max(0L, (rx - sessionRxBaseline) + (tx - sessionTxBaseline)) / 1024L;
                }
            } catch (Throwable ignored) { }
        }
        return new ToolboxStats(availRamMb, totalRamMb, freeStorageMb, totalStorageMb, appCacheKb, sessionDataKb);
    }

    /** Safely clears only HanSpace's own cache directory (no KILL_BACKGROUND_PROCESSES needed). */
    public static long clearAppCachesSafe(Context c) {
        if (c == null) return 0L;
        long before = 0L;
        try {
            File cache = c.getCacheDir();
            before = dirSizeBytes(cache);
            deleteChildren(cache);
            File ext = c.getExternalCacheDir();
            if (ext != null) {
                before += dirSizeBytes(ext);
                deleteChildren(ext);
            }
            System.gc();
        } catch (Throwable ignored) { }
        return before / 1024L;
    }

    public static String formatDataSizeKb(long kb) {
        if (kb >= 1024L * 1024L) return String.format(Locale.US, "%.2f GB", kb / (1024.0 * 1024.0));
        if (kb >= 1024L) return String.format(Locale.US, "%.1f MB", kb / 1024.0);
        return kb + " KB";
    }

    @SuppressWarnings("deprecation")
    private static long getStatBlockSize(StatFs sf) {
        return Build.VERSION.SDK_INT >= 18 ? sf.getBlockSizeLong() : (long) sf.getBlockSize();
    }

    @SuppressWarnings("deprecation")
    private static long getStatAvailBlocks(StatFs sf) {
        return Build.VERSION.SDK_INT >= 18 ? sf.getAvailableBlocksLong() : (long) sf.getAvailableBlocks();
    }

    @SuppressWarnings("deprecation")
    private static long getStatTotalBlocks(StatFs sf) {
        return Build.VERSION.SDK_INT >= 18 ? sf.getBlockCountLong() : (long) sf.getBlockCount();
    }

    private static long dirSizeBytes(File f) {
        if (f == null || !f.exists()) return 0L;
        if (f.isFile()) return f.length();
        File[] kids = f.listFiles();
        if (kids == null) return 0L;
        long sum = 0L;
        for (int i = 0; i < kids.length; i++) sum += dirSizeBytes(kids[i]);
        return sum;
    }

    private static void deleteChildren(File dir) {
        if (dir == null || !dir.isDirectory()) return;
        File[] kids = dir.listFiles();
        if (kids == null) return;
        for (int i = 0; i < kids.length; i++) {
            File k = kids[i];
            if (k.isDirectory()) deleteChildren(k);
            try { k.delete(); } catch (Throwable ignored) { }
        }
    }
}
