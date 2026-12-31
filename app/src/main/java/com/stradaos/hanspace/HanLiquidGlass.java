package com.stradaos.hanspace;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.os.Build;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Locale;

/**
 * HanSpace 4.2 Glisse Optical Liquid Glass Engine (L1 Single Source of Truth).
 *
 * Adapted from MagicView/TaoView's GlisseLiquidGlass & GlassDepthOverlay optical model for
 * pure Java 8 / Android API 16+ (DiLink 4.0 API 29 & API 31+):
 * 1. Exact circular / approximate superellipse signed-distance edge estimator ({@link #edgeOf}),
 *    matched at exponent 2.0 to Android's native {@code drawRoundRect} corners to guarantee
 *    zero corner double-contour gaps.
 * 2. Directional diagonal rim lighting (facing = |nx + ny|), razor hairline, optical bevel glow,
 *    and subtle RGB prismatic chromatic dispersion baked into a compact size-independent
 *    Nine-Slice bitmap atlas (cached directly per surface for zero per-frame lookup/alloc).
 * 3. Unified L1/L2/L3 optical depth overlay (left-biased 0.38 top inner specular highlight,
 *    smooth vertical top sheen, inner bottom grounding shade, crisp dark outer contrast hairline).
 * 4. Dual material style hot-switching: Liquid Glass ("liquid", default) vs Matte Glass ("classic").
 *
 * Layer contract: L1 — depends ONLY on L0 {@link HanPrefs} and {@link HanDesignTokens}.
 */
public final class HanLiquidGlass {

    public static final String MATERIAL_LIQUID  = "liquid";
    public static final String MATERIAL_CLASSIC = "classic";

    /** Optical surface depth tiers matching MagicView's L1 / L2 / L3 glass architecture. */
    public static final int TIER_L1 = 1; // Home floating cards
    public static final int TIER_L2 = 2; // Dock & top floating capsules
    public static final int TIER_L3 = 3; // Modal sheets & slide-out cockpit drawers

    // Exponent 2.0 matches Canvas.drawRoundRect circular arcs 1:1 (eliminates 2.1px corner mismatch)
    private static final double DEFAULT_EXPONENT = 2.0;
    private static final double RIM_WIDTH_DP     = 1.25;
    private static final double EDGE_WIDTH_DP    = 0.55;
    private static final int NINE_SLICE_STRIP_PX = 4;
    private static final int MAX_ATLAS_CACHE     = 24;
    private static final int MAX_TILE_PX         = 96;

    private static final Object PREF_LOCK = new Object();
    private static volatile boolean cachedLiquid = true;
    private static volatile boolean prefLoaded   = false;

    private static final Object ATLAS_LOCK = new Object();
    private static final LinkedHashMap<String, RimNineSlice> ATLAS_CACHE =
        new LinkedHashMap<String, RimNineSlice>(16, 0.75f, true);

    private HanLiquidGlass() { }

    // ───────────────────────── Material Preference SSOT ─────────────────────────

    public static String normalizeMaterial(String raw) {
        if (raw == null) return MATERIAL_LIQUID;
        String s = raw.trim().toLowerCase(Locale.US);
        if ("classic".equals(s) || "matte".equals(s) || "magic".equals(s)) return MATERIAL_CLASSIC;
        return MATERIAL_LIQUID;
    }

    /** Fast cached reader for onDraw hot paths (call {@link #isLiquidGlass(Context)} when Context is available). */
    public static boolean isLiquidGlass() {
        return cachedLiquid;
    }

    public static boolean isLiquidGlass(Context c) {
        if (prefLoaded || c == null) return cachedLiquid;
        synchronized (PREF_LOCK) {
            if (!prefLoaded) {
                SharedPreferences sp = HanPrefs.open(c);
                if (sp != null) {
                    cachedLiquid = MATERIAL_LIQUID.equals(
                        normalizeMaterial(sp.getString(HanPrefs.KEY_GLASS_MATERIAL, MATERIAL_LIQUID)));
                    prefLoaded = true;
                }
            }
            return cachedLiquid;
        }
    }

    public static boolean setLiquidGlass(Context c, boolean liquid) {
        synchronized (PREF_LOCK) {
            if (c != null) {
                SharedPreferences.Editor ed = HanPrefs.edit(c);
                if (ed == null) return false;
                ed.putString(HanPrefs.KEY_GLASS_MATERIAL, liquid ? MATERIAL_LIQUID : MATERIAL_CLASSIC).apply();
            }
            cachedLiquid = liquid;
            prefLoaded = true;
            return true;
        }
    }

    /** Invalidates in-process preference cache (useful after preference restore or in unit tests). */
    public static void invalidateMaterialCache() {
        synchronized (PREF_LOCK) {
            prefLoaded = false;
        }
    }

    public static String materialLabel(boolean liquid) {
        return liquid ? "液态玻璃" : "磨砂玻璃";
    }

    // ───────────────────────── Glisse Edge Estimator (Exact Circular / Approx Superellipse) ─────────────────────────

    /** Signed distance (< 0 inside, > 0 outside) and outward unit normal (nx, ny). */
    public static final class EdgeSample {
        public final double distance;
        public final double nx;
        public final double ny;

        public EdgeSample(double distance, double nx, double ny) {
            this.distance = distance;
            this.nx = nx;
            this.ny = ny;
        }
    }

    /**
     * Signed distance and outward unit normal for rounded rectangles (exact Euclidean SDF at
     * exponent 2.0; eased gradient-based superellipse estimator for exponent > 2.0).
     */
    public static EdgeSample edgeOf(double x, double y, double halfWidth, double halfHeight,
                                    double radius, double exponent) {
        double hw = Math.max(0.5, halfWidth);
        double hh = Math.max(0.5, halfHeight);
        double r = clamp(radius, 0.0, Math.min(hw, hh));
        double exp = clamp(exponent, 2.0, 6.0);

        double qx = Math.abs(x) - hw + r;
        double qy = Math.abs(y) - hh + r;

        double dist;
        double nx;
        double ny;

        if (qx > 0.0 && qy > 0.0) {
            if (Math.abs(exp - 2.0) < 1e-6 || r <= 1e-6) {
                double len = Math.sqrt(qx * qx + qy * qy);
                dist = len - r;
                if (len > 1e-9) {
                    nx = qx / len;
                    ny = qy / len;
                } else {
                    nx = 0.7071067811865475;
                    ny = 0.7071067811865475;
                }
            } else {
                double most = Math.max(qx, qy);
                double across = qx / most;
                double down = qy / most;
                double aPowE = Math.pow(across, exp);
                double dPowE = Math.pow(down, exp);
                double ratio = Math.pow(aPowE + dPowE, 1.0 / exp);
                double level = most * ratio;

                double gnx = Math.pow(across, exp - 1.0);
                double gny = Math.pow(down, exp - 1.0);
                double len = Math.sqrt(gnx * gnx + gny * gny);
                double slope = len / Math.max(1e-9, Math.pow(ratio, exp - 1.0));
                double depth = r - level;
                double eased = depth > 0.0 ? slope + ((1.0 - slope) * depth) / r : slope;
                dist = -Math.min(r, depth / Math.max(1e-9, eased));
                nx = gnx / Math.max(1e-9, len);
                ny = gny / Math.max(1e-9, len);
            }
        } else if (qx > qy) {
            dist = qx - r;
            nx = 1.0;
            ny = 0.0;
        } else {
            dist = qy - r;
            nx = 0.0;
            ny = 1.0;
        }

        double sx = x < 0.0 ? -nx : nx;
        double sy = y < 0.0 ? -ny : ny;
        return new EdgeSample(dist, sx, sy);
    }

    // ───────────────────────── Size-Independent 9-Slice Chromatic Rim Atlas ─────────────────────────

    public static final class RimNineSlice {
        public final Bitmap atlas;
        public final int tilePx;
        public final int stripPx;

        RimNineSlice(Bitmap atlas, int tilePx, int stripPx) {
            this.atlas = atlas;
            this.tilePx = tilePx;
            this.stripPx = stripPx;
        }
    }

    /**
     * Pure JVM-testable nine-slice corner geometry helper ensuring short capsules (like the 58u
     * Dock with 29u radius) NEVER fall back to stretching the entire square atlas horizontally.
     * Writes {cornerW, cornerH, srcCornerW, srcCornerH} into out4.
     */
    public static void computeNineSliceCorners(int tilePx, int dstW, int dstH, float[] out4) {
        float cw = Math.min(tilePx, dstW * 0.5f);
        float ch = Math.min(tilePx, dstH * 0.5f);
        float scw = Math.max(1f, Math.min(tilePx, cw));
        float sch = Math.max(1f, Math.min(tilePx, ch));
        out4[0] = cw;
        out4[1] = ch;
        out4[2] = scw;
        out4[3] = sch;
    }

    public static RimNineSlice getOrCreateRimNineSlice(float radiusPx, float density, boolean light, int tier) {
        float safeDen = (density > 0.5f && density <= 4.5f) ? density : 1f;
        double maxRadiusForCap = Math.max(0.0, MAX_TILE_PX - 3.0 * safeDen);
        double clampedRadius = clamp(radiusPx, 0.0, Math.min(44.0 * safeDen, maxRadiusForCap));
        double maxBevel = (tier == TIER_L3 ? 13.0 : 11.5) * safeDen;
        int tilePx = Math.max(16, (int) Math.ceil(Math.max(clampedRadius, maxBevel) + 3.0 * safeDen));
        if (tilePx > MAX_TILE_PX) tilePx = MAX_TILE_PX;

        int rKey = (int) Math.round(clampedRadius * 2.0);
        int dKey = (int) Math.round(safeDen * 10.0);
        String key = tilePx + "|" + rKey + "|" + dKey + "|" + (light ? 1 : 0) + "|" + tier;

        synchronized (ATLAS_LOCK) {
            RimNineSlice existing = ATLAS_CACHE.get(key);
            if (existing != null && existing.atlas != null && !existing.atlas.isRecycled()) {
                return existing;
            }
        }

        double shine = light
            ? (tier == TIER_L3 ? 0.60 : 0.70)
            : (tier == TIER_L3 ? 0.44 : 0.54);
        double dispersion = light ? 0.48 : 0.68;
        double edgeAlpha = light
            ? (tier == TIER_L3 ? 0.24 : 0.28)
            : (tier == TIER_L3 ? 0.24 : 0.26);

        int atlasPx = tilePx * 2 + NINE_SLICE_STRIP_PX;
        Bitmap bmp = generateRimBitmap(atlasPx, atlasPx, clampedRadius, DEFAULT_EXPONENT,
            shine, dispersion, edgeAlpha, safeDen, light);
        RimNineSlice created = new RimNineSlice(bmp, tilePx, NINE_SLICE_STRIP_PX);

        synchronized (ATLAS_LOCK) {
            RimNineSlice winner = ATLAS_CACHE.get(key);
            if (winner != null && winner.atlas != null && !winner.atlas.isRecycled()) {
                bmp.recycle();
                return winner;
            }
            if (ATLAS_CACHE.size() >= MAX_ATLAS_CACHE) {
                Iterator<String> it = ATLAS_CACHE.keySet().iterator();
                if (it.hasNext()) {
                    it.next();
                    it.remove(); // Do not eagerly recycle evicted bitmap (may still be bound in HW display list)
                }
            }
            ATLAS_CACHE.put(key, created);
            return created;
        }
    }

    private static Bitmap generateRimBitmap(int w, int h, double radiusPx, double exponent,
                                            double shine, double dispersion, double edgeAlpha,
                                            double density, boolean light) {
        double rimWidth = Math.max(0.85, RIM_WIDTH_DP * density);
        double edgeWidth = Math.max(0.50, EDGE_WIDTH_DP * density);
        double bevelWidth = clamp(Math.min(w, h) * 0.14, 5.0 * density, 14.0 * density);
        double margin = Math.ceil(Math.max(rimWidth * 1.5, bevelWidth) + 2.0);

        double halfW = w * 0.5;
        double halfH = h * 0.5;
        double innerX = Math.max(0.0, halfW - Math.max(radiusPx, margin) - 1.0);
        double innerY = Math.max(0.0, halfH - Math.max(radiusPx, margin) - 1.0);

        int[] pixels = new int[w * h];

        for (int py = 0; py < h; py++) {
            double cy = (py + 0.5) - halfH;
            double absY = Math.abs(cy);
            int row = py * w;
            for (int px = 0; px < w; px++) {
                double cx = (px + 0.5) - halfW;
                if (Math.abs(cx) < innerX && absY < innerY) continue;

                EdgeSample edge = edgeOf(cx, cy, halfW, halfH, radiusPx, exponent);
                double depth = -edge.distance;
                double cover = clamp(0.5 + depth, 0.0, 1.0);
                if (cover <= 0.002 || depth > margin) continue;

                double facing = Math.abs(edge.nx + edge.ny);
                double facingUnit = Math.min(1.0, facing);
                double facingPow = Math.pow(facingUnit, 1.5);

                double along = Math.max(0.0, depth) / (rimWidth * Math.sqrt(Math.max(1.0, facing)));
                double rimLight = along < 1.0
                    ? shine * facingPow * (1.0 - Math.pow(along, 1.5)) * cover
                    : 0.0;

                double lined = clamp(1.0 - Math.abs(depth - edgeWidth * 0.5) / Math.max(0.5, edgeWidth), 0.0, 1.0) * cover;
                double hairline = edgeAlpha * lined * (1.0 - rimLight);

                double bevelT = clamp(depth / bevelWidth, 0.0, 1.0);
                double bevelGlow = depth <= bevelWidth
                    ? Math.pow(1.0 - bevelT, 2.8) * Math.pow(facingUnit, 1.25) * shine * 0.34 * cover
                    : 0.0;

                double alpha = clamp(rimLight + hairline + bevelGlow, 0.0, 1.0);
                if (alpha <= 0.003) continue;

                double diag = -(edge.nx + edge.ny) * 0.7071067811865475;
                double dispAmt = dispersion * (rimLight * 0.55 + bevelGlow * 1.15);

                double rCol, gCol, bCol;
                if (light) {
                    double specWeight = clamp(rimLight / Math.max(0.001, alpha), 0.0, 1.0);
                    if (diag >= 0.0) {
                        rCol = 0.86 + 0.14 * specWeight - dispAmt * 0.18;
                        gCol = 0.93 + 0.07 * specWeight - dispAmt * 0.04;
                        bCol = 1.0;
                    } else {
                        rCol = 0.24 + 0.48 * specWeight;
                        gCol = 0.38 + 0.42 * specWeight;
                        bCol = 0.64 + 0.30 * specWeight;
                    }
                } else {
                    rCol = 1.0;
                    gCol = 1.0;
                    bCol = 1.0;
                    if (dispAmt > 0.001) {
                        if (diag >= 0.0) {
                            double strength = Math.min(0.45, dispAmt * diag * 0.85);
                            rCol = 1.0 - strength * 0.42;
                            gCol = 1.0 - strength * 0.06;
                            bCol = 1.0;
                        } else {
                            double strength = Math.min(0.45, dispAmt * (-diag) * 0.85);
                            rCol = 1.0;
                            gCol = 1.0 - strength * 0.26;
                            bCol = 1.0;
                        }
                    }
                }

                int a8 = clamp255(Math.round(alpha * 255.0));
                int r8 = clamp255(Math.round(rCol * 255.0));
                int g8 = clamp255(Math.round(gCol * 255.0));
                int b8 = clamp255(Math.round(bCol * 255.0));
                pixels[row + px] = (a8 << 24) | (r8 << 16) | (g8 << 8) | b8;
            }
        }

        Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        bmp.setPixels(pixels, 0, w, 0, 0, w, h);
        return bmp;
    }

    /**
     * Zero-allocation nine-slice rim draw with independent horizontal/vertical corner caps.
     * Wide short capsules (like the 58u Dock) preserve crisp unstretched corners and stretch only
     * the flat top/bottom strips, skipping zero-extent edges cleanly.
     */
    public static void drawNineSlice(Canvas c, RimNineSlice ns, int w, int h,
                                     Paint paint, Rect src, RectF dst, float[] cornerBuf) {
        if (c == null || ns == null || ns.atlas == null || ns.atlas.isRecycled() || w < 4 || h < 4) return;
        int tile = ns.tilePx;
        int strip = ns.stripPx;
        int rightSrcX = tile + strip;
        int botSrcY = tile + strip;
        int atlasEnd = tile * 2 + strip;

        computeNineSliceCorners(tile, w, h, cornerBuf);
        float cw = cornerBuf[0];
        float ch = cornerBuf[1];
        int scw = Math.round(cornerBuf[2]);
        int sch = Math.round(cornerBuf[3]);

        float rightX = w - cw;
        float botY = h - ch;
        boolean hasMidW = (rightX - cw) > 0.5f;
        boolean hasMidH = (botY - ch) > 0.5f;

        // 4 corners (cropped proportionally from outer edges so radius stays crisp even when ch < tile)
        src.set(0, 0, scw, sch);
        dst.set(0f, 0f, cw, ch);
        c.drawBitmap(ns.atlas, src, dst, paint);

        src.set(atlasEnd - scw, 0, atlasEnd, sch);
        dst.set(rightX, 0f, w, ch);
        c.drawBitmap(ns.atlas, src, dst, paint);

        src.set(0, atlasEnd - sch, scw, atlasEnd);
        dst.set(0f, botY, cw, h);
        c.drawBitmap(ns.atlas, src, dst, paint);

        src.set(atlasEnd - scw, atlasEnd - sch, atlasEnd, atlasEnd);
        dst.set(rightX, botY, w, h);
        c.drawBitmap(ns.atlas, src, dst, paint);

        // 4 stretched flat edges (only drawn when non-zero span exists)
        if (hasMidW) {
            src.set(tile, 0, rightSrcX, sch);
            dst.set(cw, 0f, rightX, ch);
            c.drawBitmap(ns.atlas, src, dst, paint);

            src.set(tile, atlasEnd - sch, rightSrcX, atlasEnd);
            dst.set(cw, botY, rightX, h);
            c.drawBitmap(ns.atlas, src, dst, paint);
        }
        if (hasMidH) {
            src.set(0, tile, scw, botSrcY);
            dst.set(0f, ch, cw, botY);
            c.drawBitmap(ns.atlas, src, dst, paint);

            src.set(atlasEnd - scw, tile, atlasEnd, botSrcY);
            dst.set(rightX, ch, w, botY);
            c.drawBitmap(ns.atlas, src, dst, paint);
        }
    }

    // ───────────────────────── Unified Optical Depth Overlay (GlassDepthOverlay) ─────────────────────────

    /** Per-surface shader & atlas cache eliminating per-frame allocations and lock lookups in onDraw(). */
    public static final class DepthPaintCache {
        int w = -1, h = -1, tier = -1;
        float cachedRadius = Float.NaN;
        float cachedDensity = Float.NaN;
        boolean light, liquid;
        RimNineSlice cachedRim;
        final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        final Paint bitmapPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        final Path clipPath = new Path();
        final Rect tmpSrc = new Rect();
        final RectF tmpDst = new RectF();
        final float[] cornerBuf = new float[4];
        Shader topSheenShader;
        Shader topHighlightShader;
        Shader bottomShadeShader;

        public DepthPaintCache() {
            strokePaint.setStyle(Paint.Style.STROKE);
        }

        void ensureResources(int w, int h, float radiusPx, float density, int tier, boolean light, boolean liquid) {
            if (this.w == w && this.h == h && this.tier == tier
                && this.light == light && this.liquid == liquid
                && this.cachedRadius == radiusPx && this.cachedDensity == density
                && (!liquid || (cachedRim != null && cachedRim.atlas != null && !cachedRim.atlas.isRecycled()))) {
                return;
            }
            this.w = w;
            this.h = h;
            this.tier = tier;
            this.light = light;
            this.liquid = liquid;
            this.cachedRadius = radiusPx;
            this.cachedDensity = density;

            // Smooth vertical top zenith sheen (zero horizontal cutoff seam on wide cards)
            float sheenH = Math.max(12f * density, h * 0.38f);
            int sheenTop = light
                ? (liquid ? 0x36FFFFFF : 0x1EFFFFFF)
                : (liquid ? (tier == TIER_L3 ? 0x1AE8F4FF : 0x22E8F4FF) : 0x12FFFFFF);
            int sheenMid = light ? 0x0EFFFFFF : (liquid ? 0x08C8E4FF : 0x00FFFFFF);
            topSheenShader = new LinearGradient(0f, 0f, 0f, sheenH,
                new int[]{sheenTop, sheenMid, 0x00FFFFFF},
                new float[]{0f, 0.45f, 1f}, Shader.TileMode.CLAMP);

            // MagicView GlassDepthOverlay left-biased specular top highlight (peak at 0.38)
            int peakA;
            if (light) {
                peakA = liquid ? 0xD8 : 0xA8;
            } else if (liquid) {
                peakA = (tier == TIER_L1) ? 0x42 : (tier == TIER_L2 ? 0x54 : 0x5C);
            } else {
                peakA = (tier == TIER_L1) ? 0x30 : (tier == TIER_L2 ? 0x44 : 0x4E);
            }
            int peakCol = (peakA << 24) | 0x00FFFFFF;
            topHighlightShader = new LinearGradient(0f, 0f, w, 0f,
                new int[]{0x00FFFFFF, peakCol, 0x00FFFFFF},
                new float[]{0f, 0.38f, 1f}, Shader.TileMode.CLAMP);

            // Grounding inner bottom shade
            float shadeH = Math.min(7f * density, Math.max(2f * density, h * 0.055f));
            int botA = light ? 0x14 : (tier == TIER_L3 ? 0x34 : (tier == TIER_L2 ? 0x26 : 0x1E));
            bottomShadeShader = new LinearGradient(0f, h - shadeH, 0f, h,
                new int[]{0x00000000, (botA << 24)}, null, Shader.TileMode.CLAMP);

            clipPath.reset();
            tmpDst.set(0f, 0f, w, h);
            clipPath.addRoundRect(tmpDst, radiusPx, radiusPx, Path.Direction.CW);

            if (liquid) {
                cachedRim = getOrCreateRimNineSlice(radiusPx, density, light, tier);
            } else {
                cachedRim = null;
            }
        }
    }

    /**
     * Paints the unified Glisse + GlassDepthOverlay optical stack on top of any glass surface:
     * vertical top sheen + left-biased 0.38 top inner specular line + bottom shade + 9-slice
     * chromatic rim (in Liquid Glass mode) + crisp dark outer contrast hairline (L2/L3).
     */
    public static void drawOpticalOverlay(Canvas c, int w, int h, float radiusPx, float density,
                                          int tier, boolean light, boolean liquid, DepthPaintCache cache) {
        if (c == null || cache == null || w < 6 || h < 6) return;
        float r = Math.min(radiusPx, Math.min(w, h) * 0.5f);
        float px1 = Math.max(1f, density);
        cache.ensureResources(w, h, r, density, tier, light, liquid);

        boolean canClip = !c.isHardwareAccelerated() || Build.VERSION.SDK_INT >= 18;
        int save = -1;
        if (canClip) {
            save = c.save();
            c.clipPath(cache.clipPath);
        }

        // 1. Smooth vertical top sheen (rounded on API 16-17 fallback when HW clipPath unavailable)
        float sheenH = Math.max(12f * density, h * 0.38f);
        cache.fillPaint.setShader(cache.topSheenShader);
        if (canClip) {
            c.drawRect(0f, 0f, w, sheenH, cache.fillPaint);
        } else {
            cache.tmpDst.set(0f, 0f, w, h);
            c.drawRoundRect(cache.tmpDst, r, r, cache.fillPaint);
        }

        // 2. Left-biased top inner specular highlight (peak at x = 0.38)
        float insetX = Math.min(w * 0.22f, Math.max(4f * density, r * 0.48f));
        cache.fillPaint.setShader(cache.topHighlightShader);
        c.drawRect(insetX, px1, w - insetX, px1 * 2.2f, cache.fillPaint);

        // 3. Subtle inner bottom shade
        float shadeH = Math.min(7f * density, Math.max(2f * density, h * 0.055f));
        cache.fillPaint.setShader(cache.bottomShadeShader);
        if (canClip) {
            c.drawRect(0f, h - px1 - shadeH, w, h - px1, cache.fillPaint);
        } else {
            cache.tmpDst.set(0f, 0f, w, h);
            c.drawRoundRect(cache.tmpDst, r, r, cache.fillPaint);
        }
        cache.fillPaint.setShader(null);

        if (canClip && save >= 0) {
            c.restoreToCount(save);
        }

        // 4. Glisse 9-slice chromatic specular rim in Liquid Glass mode (zero lookup/alloc on hit)
        if (liquid && cache.cachedRim != null) {
            drawNineSlice(c, cache.cachedRim, w, h, cache.bitmapPaint, cache.tmpSrc, cache.tmpDst, cache.cornerBuf);
        } else {
            cache.strokePaint.setStrokeWidth(px1);
            cache.strokePaint.setColor(tier == TIER_L3
                ? HanDesignTokens.hairlineStrong(light) : HanDesignTokens.hairline(light));
            float half = px1 * 0.5f;
            cache.tmpDst.set(half, half, w - half, h - half);
            c.drawRoundRect(cache.tmpDst, Math.max(0f, r - half), Math.max(0f, r - half), cache.strokePaint);
        }

        // 5. Crisp outer contrast hairline on L2/L3 (prevents glass bleeding into bright/dark surroundings)
        if (tier >= TIER_L2) {
            cache.strokePaint.setStrokeWidth(Math.max(1f, 0.75f * density));
            cache.strokePaint.setColor(light ? 0x1A102247 : (tier == TIER_L3 ? 0x52000000 : 0x3C000000));
            float half = cache.strokePaint.getStrokeWidth() * 0.5f;
            cache.tmpDst.set(half, half, w - half, h - half);
            c.drawRoundRect(cache.tmpDst, Math.max(0f, r - half), Math.max(0f, r - half), cache.strokePaint);
        }
    }

    // ───────────────────────── Reusable L3 Optical Glass Sheet Drawable ─────────────────────────

    /**
     * Drop-in Drawable for HanModalSheet, BydCockpitPanel, and DshGoPanel.
     * Renders smoked-glass legibility gradient + Glisse optical rim + depth overlay.
     */
    public static Drawable createSheetDrawable(Context c, boolean light, float radiusDp, int tier) {
        float den = (c != null && c.getResources() != null && c.getResources().getDisplayMetrics() != null)
            ? c.getResources().getDisplayMetrics().density : 1f;
        return new OpticalSheetDrawable(light, radiusDp * den, den, tier, isLiquidGlass(c));
    }

    private static final class OpticalSheetDrawable extends Drawable {
        private final boolean light;
        private final float radiusPx;
        private final float density;
        private final int tier;
        private final boolean liquid;
        private final DepthPaintCache cache = new DepthPaintCache();
        private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint layerPaint = new Paint();
        private final RectF bgRect = new RectF();
        private int lastBgH = -1;
        private int drawableAlpha = 255;
        private ColorFilter drawableFilter;

        OpticalSheetDrawable(boolean light, float radiusPx, float density, int tier, boolean liquid) {
            this.light = light;
            this.radiusPx = radiusPx;
            this.density = density > 0.5f ? density : 1f;
            this.tier = tier;
            this.liquid = liquid;
        }

        @Override
        public void draw(Canvas canvas) {
            Rect b = getBounds();
            int w = b.width();
            int h = b.height();
            if (w <= 0 || h <= 0 || drawableAlpha <= 0) return;

            if (h != lastBgH) {
                lastBgH = h;
                int topCol;
                int botCol;
                if (light) {
                    topCol = liquid ? 0xF2F8FBFF : 0xF8F6F9FE;
                    botCol = liquid ? 0xF6EDF3FC : 0xFBEFF4FC;
                } else {
                    topCol = liquid ? 0xE8162336 : 0xF2121E30;
                    botCol = liquid ? 0xF20D1726 : 0xF60C1524;
                }
                bgPaint.setShader(new LinearGradient(0f, 0f, 0f, h, topCol, botCol, Shader.TileMode.CLAMP));
            }

            float r = Math.min(radiusPx, Math.min(w, h) * 0.5f);
            boolean needLayer = drawableAlpha < 255 || drawableFilter != null;
            int save;
            if (needLayer) {
                layerPaint.setAlpha(drawableAlpha);
                layerPaint.setColorFilter(drawableFilter);
                bgRect.set(b.left, b.top, b.right, b.bottom);
                save = saveLayerCompat(canvas, bgRect, layerPaint);
            } else {
                save = canvas.save();
            }
            canvas.translate(b.left, b.top);
            bgRect.set(0f, 0f, w, h);
            canvas.drawRoundRect(bgRect, r, r, bgPaint);
            drawOpticalOverlay(canvas, w, h, r, density, tier, light, liquid, cache);
            canvas.restoreToCount(save);
        }

        @SuppressWarnings("deprecation")
        private static int saveLayerCompat(Canvas canvas, RectF bounds, Paint paint) {
            if (Build.VERSION.SDK_INT >= 21) {
                return canvas.saveLayer(bounds, paint);
            }
            return canvas.saveLayer(bounds, paint, Canvas.ALL_SAVE_FLAG);
        }

        @Override
        public void setAlpha(int alpha) {
            drawableAlpha = Math.max(0, Math.min(255, alpha));
            invalidateSelf();
        }

        @Override
        public void setColorFilter(ColorFilter cf) {
            drawableFilter = cf;
            invalidateSelf();
        }

        @SuppressWarnings("deprecation")
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    private static double clamp(double v, double lo, double hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }

    private static int clamp255(long v) {
        return v < 0L ? 0 : (v > 255L ? 255 : (int) v);
    }
}
