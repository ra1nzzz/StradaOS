package com.stradaos.hanspace;

import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.view.View;

/**
 * HanSpace 3.3 Concept A Midnight-Slate & Alabaster Automotive Design Tokens.
 *
 * Harmonized 1:1 with HanSpace Concept A Fluid Glass ({@link HanSpace}, {@link Cristal.Glass#softRim()},
 * and {@link MapStyle#hanSpaceNightFilter(int)}):
 * - Deep Midnight-Slate glass surfaces (#0E1A2C -> #111D2E -> #18273B -> #21334C) with delicate cool-ice softRim
 * - Crisp Alabaster daylight mode (#EEF4FC -> #F6F9FE -> #FFFFFF)
 * - WCAG 2.1 AA (>= 4.5:1) verified text contrast hierarchy
 * - Automotive 48dp minimum touch-target discipline
 * Strict Java 8 / minSdk 16 compatible.
 */
public final class HanDesignTokens {

    private HanDesignTokens() { }

    // ── L0 Single Source of Truth for Active Runtime Visual State ──
    private static volatile boolean runtimeLight = false;
    private static volatile boolean runtimeMapLight = false;
    private static volatile int runtimeMapStyle = 0;
    private static volatile float runtimeFontScale = 1.0f;
    private static volatile int runtimeAccent = 0xFF38BDF8;

    public static void setRuntimeState(boolean light, boolean mapLight, int mapStyle, float fontScale, int accent) {
        runtimeLight = light;
        runtimeMapLight = mapLight;
        runtimeMapStyle = mapStyle & 3;
        runtimeFontScale = (fontScale >= 0.75f && fontScale <= 1.6f) ? fontScale : 1.0f;
        runtimeAccent = (accent & 0x00FFFFFF) != 0 ? (accent | 0xFF000000) : ACCENT_EV;
    }

    public static void setRuntimeLight(boolean light) { runtimeLight = light; }
    public static void setRuntimeMapState(boolean mapLight, int mapStyle) {
        runtimeMapLight = mapLight;
        runtimeMapStyle = mapStyle & 3;
    }
    public static void setRuntimeFontScale(float scale) {
        runtimeFontScale = (scale >= 0.75f && scale <= 1.6f) ? scale : 1.0f;
    }
    public static void setRuntimeAccent(int accent) {
        if ((accent & 0x00FFFFFF) != 0) runtimeAccent = accent | 0xFF000000;
    }

    public static boolean isLight() { return runtimeLight; }
    public static boolean isMapLight() { return runtimeMapLight; }
    public static int mapStyle() { return runtimeMapStyle; }
    public static float fontScale() { return runtimeFontScale; }
    public static int accentColor() { return runtimeAccent; }

    // ── Semantic Accent Palette (Concept A Sapphire-Cobalt harmony) ──
    public static final int ACCENT_PRIMARY = 0xFF2B6DF6;   // Flagship cobalt-sapphire (>= 4.5:1 with white text)
    public static final int ACCENT_EV      = 0xFF38BDF8;   // Concept A sapphire-cyan highlight
    public static final int STATUS_OK      = 0xFF22C58B;   // Emerald telemetry ok
    public static final int STATUS_WARN    = 0xFFEAB760;   // Warm amber warning
    public static final int STATUS_DANGER  = 0xFFED6262;   // Soft coral alert
    public static final int STATUS_INFO    = 0xFF55B4FF;   // Concept A cool sky indicator

    // ── Spacing, Radii & Automotive Ergonomics (dp) ──
    public static final int SPACE_XS  = 4;
    public static final int SPACE_SM  = 8;
    public static final int SPACE_MD  = 12;
    public static final int SPACE_LG  = 16;
    public static final int SPACE_XL  = 20;
    public static final int SPACE_2XL = 24;

    public static final int RADIUS_CHIP  = 12;
    public static final int RADIUS_CARD  = 18;
    public static final int RADIUS_SHEET = 24;
    public static final int RADIUS_DOCK  = 29;

    /** Minimum automotive touch target floor per Android automotive ergonomics. */
    public static final int TOUCH_MIN_DP = 48;

    // ── Midnight-Slate & Alabaster Surface Ladder ──

    public static int bgCanvas(boolean light) {
        return light ? 0xFFEEF4FC : 0xFF0E1A2C;
    }

    /** Primary frosted modal sheet surface matching Concept A midnight-slate atmosphere. */
    public static int surfaceSheet(boolean light) {
        return light ? 0xF7F6F9FE : 0xF0111D2E;
    }

    /** Left navigation rail surface inside landscape sheets. */
    public static int surfaceRail(boolean light) {
        return light ? 0xFFE9F0FA : 0xFF0D1726;
    }

    /** Frosted glass card veil floating over live map or dynamic wallpaper. */
    public static int surfaceGlassVeil(boolean light) {
        return light ? 0xB8FFFFFF : 0xA4223246;
    }

    /** Dock / floating capsule glass veil. */
    public static int surfaceDockVeil(boolean light) {
        return light ? 0xCCF4F8FF : 0xB8243548;
    }

    /** Elevated section / group surface inside sheets (tonal elevation, subtle softRim). */
    public static int surfaceCard(boolean light) {
        return light ? 0xFFFFFFFF : 0xFF18273B;
    }

    /** Tappable control, tile, or chip resting fill. */
    public static int surfaceControl(boolean light) {
        return light ? 0xFFE7EEF8 : 0xFF21334C;
    }

    /** Translucent pill fill over glass cards or map. */
    public static int surfacePill(boolean light) {
        return light ? 0xDCF2F7FF : 0xCC162438;
    }

    /** Delicate cool-ice hairline rim matching Cristal.Glass.softRim(). */
    public static int hairline(boolean light) {
        return light ? 0x1A102247 : 0x2A9CC8F5;
    }

    /** Slightly firmer softRim for floating focal elements (modals, floating overlays). */
    public static int hairlineStrong(boolean light) {
        return light ? 0x28102247 : 0x429CC8F5;
    }

    /** Quiet horizontal/vertical separator line. */
    public static int divider(boolean light) {
        return light ? 0x16102247 : 0x1FA8D0FF;
    }

    // ── Text Contrast Ladder (WCAG 2.1 AA >= 4.5:1 on surfaceSheet & surfaceCard) ──

    public static int textPrimary(boolean light) {
        return light ? 0xFF0E1D3B : 0xFFF4F8FF;
    }

    public static int textSecondary(boolean light) {
        return light ? 0xFF42587A : 0xFFAEC5E0;
    }

    public static int textMuted(boolean light) {
        return light ? 0xFF566B8A : 0xFF8CA6C7;
    }

    /** Restrained accent wash for active chips/banners. */
    public static int accentWash(int accentColor, boolean light) {
        return withAlpha(accentColor, light ? 0.14f : 0.22f);
    }

    public static int accentStroke(int accentColor, boolean light) {
        return withAlpha(accentColor, light ? 0.38f : 0.52f);
    }

    public static int withAlpha(int argb, float alpha) {
        int a = Math.max(0, Math.min(255, Math.round(alpha * 255f)));
        return (a << 24) | (argb & 0x00FFFFFF);
    }

    public static int withAlphaByte(int argb, int alpha) {
        int a = Math.max(0, Math.min(255, alpha));
        return (a << 24) | (argb & 0x00FFFFFF);
    }

    public static GradientDrawable roundRect(Context c, int fillColor, float radiusDp, int strokeColor, float strokeDp) {
        float den = (c != null && c.getResources() != null && c.getResources().getDisplayMetrics() != null)
            ? c.getResources().getDisplayMetrics().density : 1f;
        GradientDrawable g = new GradientDrawable();
        g.setColor(fillColor);
        g.setCornerRadius(Math.round(radiusDp * den));
        if ((strokeColor >>> 24) > 0 && strokeDp > 0f) {
            g.setStroke(Math.max(1, Math.round(strokeDp * den)), strokeColor);
        }
        return g;
    }

    public static GradientDrawable roundRectPx(int fillColor, int radiusPx, int strokeColor, int strokePx) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fillColor);
        g.setCornerRadius(Math.max(0, radiusPx));
        if ((strokeColor >>> 24) > 0 && strokePx > 0) {
            g.setStroke(strokePx, strokeColor);
        }
        return g;
    }

    /** Circular status dot View (replaces colored-circle status emojis in pills and sheets). */
    public static View statusDot(Context c, int color, int sizePx) {
        View dot = new View(c);
        dot.setBackground(circleDrawable(color));
        dot.setMinimumWidth(sizePx);
        dot.setMinimumHeight(sizePx);
        return dot;
    }

    public static GradientDrawable circleDrawable(int color) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.OVAL);
        d.setColor(color);
        return d;
    }

    // ── Pure JVM Verification Helpers (WCAG 2.1 Contrast & Zero-Emoji Guard) ──

    public static double relativeLuminance(int argb) {
        double r = linearizeChannel((argb >> 16) & 0xFF);
        double g = linearizeChannel((argb >> 8) & 0xFF);
        double b = linearizeChannel(argb & 0xFF);
        return 0.2126 * r + 0.7152 * g + 0.0722 * b;
    }

    private static double linearizeChannel(int c8) {
        double s = c8 / 255.0;
        return s <= 0.03928 ? (s / 12.92) : Math.pow((s + 0.055) / 1.055, 2.4);
    }

    public static double contrastRatio(int fgRgb, int bgRgb) {
        double l1 = relativeLuminance(fgRgb);
        double l2 = relativeLuminance(bgRgb);
        double hi = Math.max(l1, l2);
        double lo = Math.min(l1, l2);
        return (hi + 0.05) / (lo + 0.05);
    }

    /** Returns true if text contains pictographic/emoji codepoints banned from UI chrome. */
    public static boolean containsUiEmoji(String text) {
        if (text == null || text.length() == 0) return false;
        int i = 0;
        int len = text.length();
        while (i < len) {
            int cp = text.codePointAt(i);
            i += Character.charCount(cp);
            if ((cp >= 0x1F300 && cp <= 0x1FAFF)
                || (cp >= 0x2600 && cp <= 0x26FF)
                || (cp >= 0x2700 && cp <= 0x27BF && cp != 0x2713 && cp != 0x2715)
                || (cp >= 0x23E9 && cp <= 0x23FA)) {
                return true;
            }
        }
        return false;
    }
}
