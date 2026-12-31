package com.stradaos.hanspace;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.View;

/**
 * HanSpace 2.0 flagship cockpit theme for the 2022 BYD Han DM-i (China Edition).
 * Deep-ocean obsidian palette with DeepSeek cobalt & ocean-cyan aurora orbs,
 * translucent frosted glass cards, and crisp alabaster light mode.
 */
final class HanSpace {
    private HanSpace() { }

    static final String ID = "hanspace";
    static final int COBALT = 0xFF4D6BFE;
    static final int CYAN = 0xFF60D5FF;
    static final int SAPPHIRE = 0xFF38BDF8;
    static final int ORB_BLUE = 0xFF3B82F6;
    static final int INDIGO = 0xFF283593;
    static final int AC_COOL = 0xFF55B4FF;
    static final int AC_WARM = 0xFFFF7A7A;

    static int base(boolean light) { return light ? 0xFFEEF4FC : 0xFF0E1A2C; }
    static int glass(boolean light) { return light ? 0xD8FFFFFF : 0xC4233246; }
    static int glassVeil(boolean light) { return light ? 0xB8FFFFFF : 0xA4223246; }
    static int dockVeil(boolean light) { return light ? 0xCCF4F8FF : 0xB8243548; }
    static int glassRim(boolean light) { return light ? 0x33102247 : 0x429CC8F5; }
    static int glassEdge(boolean light) { return light ? 0x220F235E : 0x4D88C8FF; }
    static int pill(boolean light) { return light ? 0xD8F2F7FF : 0xCC18263A; }
    static int pillEdge(boolean light) { return light ? 0x302C5CE6 : 0x4488C8FF; }
    static int pillIcon(boolean light) { return light ? 0xFF102247 : 0xFFEAF3FF; }
    static int soft(boolean light) { return light ? 0x1815368A : 0x2460D5FF; }
    static float mapAlpha(boolean light) { return light ? 0.94f : 0.92f; }
    static boolean grain(boolean light) { return !light; }

    static int textPrimary(boolean light) { return light ? 0xFF0E1D3B : 0xFFF4F8FF; }
    static int textSecondary(boolean light) { return light ? 0xFF445980 : 0xFFA4BCD8; }
    static int textMuted(boolean light) { return light ? 0xFF6F84A8 : 0xFF7B94B8; }

    static void paint(Canvas c, int w, int h, boolean light, int accent) {
        if (c == null || w <= 0 || h <= 0) return;
        int effAccent = (accent & 0x00FFFFFF) != 0 ? (accent | 0xFF000000) : COBALT;
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);

        // Deep-ocean vertical gradient base
        p.setShader(new LinearGradient(0, 0, 0, h,
            light ? new int[]{0xFFF4F8FE, 0xFFEAF2FC, 0xFFE0EBFA}
                  : new int[]{0xFF071124, 0xFF050A16, 0xFF03060E},
            new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, w, h, p);

        float big = Math.max(w, h);
        // Left avatar aurora orb (cobalt glow behind DeepSeek whale-girl)
        drawOrb(c, p, w, h, w * 0.16f, h * 0.34f, big * 0.44f, effAccent, light ? 0.16f : 0.28f);
        // Right lyrics/ocean aurora orb (cyan)
        drawOrb(c, p, w, h, w * 0.86f, h * 0.46f, big * 0.42f, CYAN, light ? 0.14f : 0.20f);
        // Subtle center-bottom indigo depth glow
        drawOrb(c, p, w, h, w * 0.52f, h * 0.92f, big * 0.48f, INDIGO, light ? 0.10f : 0.26f);
        // Faint top rim light across status bar horizon
        p.setShader(new LinearGradient(0, 0, w, 0,
            new int[]{0x00000000, HanDesignTokens.withAlpha(CYAN, light ? 0.18f : 0.16f), HanDesignTokens.withAlpha(effAccent, light ? 0.15f : 0.18f), 0x00000000},
            new float[]{0f, 0.32f, 0.68f, 1f}, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, w, Math.max(2f, h * 0.012f), p);
        p.setShader(null);
    }

    private static void drawOrb(Canvas c, Paint p, int w, int h, float cx, float cy, float r, int color, float alpha) {
        p.setShader(new RadialGradient(cx, cy, r,
            new int[]{HanDesignTokens.withAlpha(color, alpha), HanDesignTokens.withAlpha(color, alpha * 0.35f), 0},
            new float[]{0f, 0.52f, 1f}, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, w, h, p);
    }

    static int blendAlpha(int color, float alpha) {
        return HanDesignTokens.withAlpha(color, alpha);
    }

    static android.graphics.drawable.GradientDrawable floatingCardDrawable(boolean light, float glassAlpha, int radiusPx, int accentColor) {
        float clamped = glassAlpha < 0.35f ? 0.35f : (glassAlpha > 0.95f ? 0.95f : glassAlpha);
        int topAlpha = Math.max(70, Math.min(242, Math.round(clamped * 255f)));
        int botAlpha = Math.max(58, Math.min(238, Math.round(clamped * 228f)));
        int baseRgb = light ? 0x00FFFFFF : 0x000B152B;
        int botRgb = light ? 0x00ECF3FC : 0x00060D1E;
        android.graphics.drawable.GradientDrawable d = new android.graphics.drawable.GradientDrawable(
            android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
            new int[]{(topAlpha << 24) | baseRgb, (botAlpha << 24) | botRgb});
        d.setCornerRadius(Math.max(4, radiusPx));
        int stroke = (accentColor & 0x00FFFFFF) != 0
            ? blendAlpha(accentColor, light ? 0.28f : 0.42f)
            : glassEdge(light);
        d.setStroke(Math.max(1, radiusPx / 18), stroke);
        return d;
    }

    /** Compact thumbnail preview for Settings → Personalización. */
    static final class Thumb extends View {
        boolean selected;
        private final boolean portrait;
        private final boolean light;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rf = new RectF();

        Thumb(Context c, float s, boolean portrait, boolean light) {
            super(c);
            this.portrait = portrait;
            this.light = light;
        }

        @Override
        protected void onDraw(Canvas c) {
            int w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            paint(c, w, h, light, COBALT);
            float pad = Math.max(3f, w * 0.04f);
            float top = h * 0.13f, bot = h * 0.84f, gap = pad * 0.7f;
            // Status bar
            p.setColor(pill(light));
            rf.set(pad, pad * 0.7f, w - pad, top - pad * 0.4f);
            c.drawRoundRect(rf, 4f, 4f, p);
            if (portrait) {
                float rowH = (bot - top - 2 * gap) / 3f;
                drawCard(c, pad, top, w - pad, top + rowH, COBALT);
                drawCard(c, pad, top + rowH + gap, w - pad, top + 2 * rowH + gap, CYAN);
                drawCard(c, pad, top + 2 * (rowH + gap), w - pad, bot, 0xFF72C9FF);
            } else {
                float cw = w - 2 * pad - 2 * gap;
                float lW = cw * 0.28f, mW = cw * 0.44f;
                float x0 = pad, x1 = x0 + lW + gap, x2 = x1 + mW + gap;
                drawCard(c, x0, top, x0 + lW, bot, COBALT);
                drawCard(c, x1, top, x1 + mW, bot, 0xFF1F9D8F);
                drawCard(c, x2, top, w - pad, bot, CYAN);
            }
            // Bottom dock
            p.setColor(pill(light));
            rf.set(pad, bot + pad * 0.5f, w - pad, h - pad * 0.6f);
            c.drawRoundRect(rf, 4f, 4f, p);
            if (selected) {
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(Math.max(2f, w * 0.02f));
                p.setColor(CYAN);
                rf.set(1f, 1f, w - 1f, h - 1f);
                c.drawRoundRect(rf, 8f, 8f, p);
                p.setStyle(Paint.Style.FILL);
            }
        }

        private void drawCard(Canvas c, float l, float t, float r, float b, int accent) {
            rf.set(l, t, r, b);
            p.setStyle(Paint.Style.FILL);
            p.setColor(glass(light));
            c.drawRoundRect(rf, 6f, 6f, p);
            p.setColor(blendAlpha(accent, light ? 0.20f : 0.30f));
            c.drawCircle((l + r) * 0.5f, (t + b) * 0.45f, Math.min(r - l, b - t) * 0.26f, p);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(1f);
            p.setColor(glassEdge(light));
            c.drawRoundRect(rf, 6f, 6f, p);
            p.setStyle(Paint.Style.FILL);
        }
    }
}
