package com.stradaos.hanspace;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * L0 Single Source of Truth for HanSpace SharedPreferences file name,
 * cross-module preference keys, and canonical wallpaper mode identifiers.
 *
 * Layer contract: L0 foundation — MUST NOT import or reference any Han/Byd/DshGo/Main class.
 * Pure Java 8 / minSdk 16 compatible.
 */
public final class HanPrefs {

    /** Canonical SharedPreferences store shared across HanSpace, BYD HAL, and DSHGO modules. */
    public static final String PREF_FILE = "launcher";

    // ── Shared cross-module preference keys ──
    public static final String KEY_LAYOUT_JSON = "hanspace_layout_json";
    public static final String KEY_AUTO_DRIVE_LAYOUT = "byd_auto_drive_layout";
    public static final String KEY_DRIVING_PRESET = "hanspace_driving_preset";
    public static final String KEY_MAP_BACKDROP = "hanspace_map_backdrop";
    public static final String KEY_HIDE_NAVBAR = "hide_navbar";
    public static final String KEY_COMPAT_SNAPSHOT_BLUR = "hanspace_compat_snapshot_blur";
    public static final String KEY_GLASS_MATERIAL = "hanspace_glass_material";
    public static final String KEY_WALL_MODE = "hanspace_wall_mode";
    public static final String KEY_WALL_VIDEO = "hanspace_wall_video";

    // ── Wave 9: Custom system prompt, API balance guard & DSH-Go Memory / PA ──
    public static final String KEY_CUSTOM_SYSTEM_PROMPT = "dshgo_custom_system_prompt";
    public static final String KEY_BALANCE_ALERT_THRESHOLD = "dshgo_balance_alert_threshold";
    public static final String KEY_BALANCE_ALERT_VOICE = "dshgo_balance_alert_voice";
    public static final String KEY_BALANCE_ALERT_WEBHOOK = "dshgo_balance_alert_webhook";
    public static final String KEY_BALANCE_CACHE_JSON = "dshgo_balance_cache_json";
    public static final String KEY_BALANCE_LAST_ALERT_MS = "dshgo_balance_last_alert_ms";
    public static final String KEY_DSHGO_MEMORY_PA_LINK = "dshgo_memory_pa_link";
    public static final String KEY_PA_ENABLED = "dshgo_pa_enabled";
    public static final String KEY_PA_VOICE_ENABLED = "dshgo_pa_voice_enabled";
    public static final String KEY_LOCAL_MEMORY_SNAPSHOT = "dshgo_local_memory_snapshot";

    // ── Canonical live/video wallpaper mode identifiers ──
    public static final String WALLPAPER_LIVE_OCEAN = "live_ocean";
    public static final String WALLPAPER_LIVE_STARLIGHT = "live_starlight";
    public static final String WALLPAPER_LIVE_RAIN_NEON = "live_rain_neon";
    public static final String WALLPAPER_LIVE_DAWN = "live_dawn";
    public static final String WALLPAPER_VIDEO = "video";

    private HanPrefs() { }

    /** Opens the canonical HanSpace SharedPreferences store (returns null if ctx is null). */
    public static SharedPreferences open(Context ctx) {
        if (ctx == null) return null;
        return ctx.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE);
    }

    /** Convenience editor opener (returns null if ctx is null). */
    public static SharedPreferences.Editor edit(Context ctx) {
        SharedPreferences sp = open(ctx);
        return sp != null ? sp.edit() : null;
    }
}
