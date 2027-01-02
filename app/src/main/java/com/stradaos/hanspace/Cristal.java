package com.stradaos.hanspace;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.Build;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.widget.FrameLayout;

import java.util.ArrayList;
import java.util.List;

/**
 * HanSpace Fluid Glass rendering engine.
 *
 * Provides two blur paths behind floating glass surfaces:
 * 1) Hardware RenderNode / RenderEffect live blur on Android 12+ ({@link CristalLive}), unless
 *    DEC-03 compatible snapshot blur is enabled (or auto-enabled on commercial emulators).
 * 2) Compatible 1/8-scale {@link Mirage#boxBlur} snapshot blur (Android 10 DiLink 4.0 native path
 *    and API 31+ fallback path).
 * Supports zero-restart runtime switching via {@link Stage#setLiveBlur(boolean)}.
 * Pure Java 8 / minSdk 16 compatible.
 */
final class Cristal {
    private Cristal() { }

    static int base(boolean light) { return light ? 0xFFE3E8EE : 0xFF0B1320; }

    /** Pure DEC-03 decision: whether Stage should use API 31+ RenderEffect live blur. */
    static boolean shouldUseLiveBlur(int sdkInt, boolean compatSnapshotBlur) {
        return sdkInt >= 31 && !compatSnapshotBlur;
    }

    /** cubic-bezier(.22,1.12,.36,1) spring interpolator (API 16+ safe without PathInterpolator). */
    static final class Spring implements android.view.animation.Interpolator {
        private static float b(float a, float c, float t) {
            float u = 1f - t;
            return 3f * u * u * t * a + 3f * u * t * t * c + t * t * t;
        }

        @Override
        public float getInterpolation(float x) {
            if (x <= 0f) return 0f;
            if (x >= 1f) return 1f;
            float lo = 0f, hi = 1f, t = x;
            for (int i = 0; i < 18; i++) {
                float v = b(0.22f, 0.36f, t);
                if (Math.abs(v - x) < 0.0005f) break;
                if (v < x) lo = t; else hi = t;
                t = (lo + hi) / 2f;
            }
            return b(1.12f, 1f, t);
        }
    }

    /** Hosts the full-bleed wallpaper & LiveMapView and supplies blurred backdrop frames to Glass panels. */
    static final class Stage extends FrameLayout {
        private static final int Q = 8; // 1/8 scale snapshot for low-cost boxBlur
        private boolean live;
        private boolean attached;
        private Object node; // RenderNode (API 31+)
        private Bitmap photo;
        private final List<Glass> glasses = new ArrayList<Glass>();
        private final float s;
        private final int fallback;
        private int seq = -1;
        private int backdropVersion = 0;
        private long cost = 8;
        private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);

        Stage(Context c, float s, boolean live, int fallback) {
            super(c);
            this.s = s;
            this.live = shouldUseLiveBlur(Build.VERSION.SDK_INT, !live);
            this.fallback = fallback;
        }

        boolean isLiveBlur() { return live; }

        /** Runtime zero-restart switch between GPU RenderEffect live blur and 1/8 boxBlur snapshots (DEC-03). */
        void setLiveBlur(boolean wantLive) {
            boolean next = shouldUseLiveBlur(Build.VERSION.SDK_INT, !wantLive);
            if (this.live == next) return;
            this.live = next;
            removeCallbacks(shoot);
            node = null;
            seq = -1;
            for (int i = 0; i < glasses.size(); i++) {
                glasses.get(i).resetBlurCache();
            }
            if (next) {
                photo = null;
            } else if (attached) {
                post(shoot);
            }
            invalidate();
            for (int i = 0; i < glasses.size(); i++) {
                glasses.get(i).invalidate();
            }
        }

        void add(Glass g) { if (g != null && !glasses.contains(g)) glasses.add(g); }
        void remove(Glass g) { glasses.remove(g); }

        /** Hot-refreshes every registered Glass panel when material style toggles (Liquid <-> Classic). */
        void invalidateAllGlasses() {
            for (int i = 0; i < glasses.size(); i++) {
                glasses.get(i).onMaterialChanged();
            }
        }

        /** Notifies snapshot blur stage that wallpaper / theme / visibility backdrop changed (P1 #4). */
        void invalidateBackdrop() {
            backdropVersion++;
            seq = -1;
            if (!live && attached) {
                post(new Runnable() {
                    public void run() {
                        try { if (!live && attached && isShown()) take(true); }
                        catch (Throwable ignored) { }
                    }
                });
            }
            invalidate();
        }

        void kids(Canvas c) { super.dispatchDraw(c); }

        Object node() { return node; }
        Bitmap photo() { return photo != null && !photo.isRecycled() ? photo : null; }

        @Override
        protected void dispatchDraw(Canvas c) {
            if (live && c.isHardwareAccelerated()) {
                try {
                    boolean first = node == null;
                    node = CristalLive.record(this, node);
                    CristalLive.draw(c, node);
                    if (first) {
                        for (int i = 0; i < glasses.size(); i++) glasses.get(i).invalidate();
                    }
                    return;
                } catch (Throwable e) {
                    Guard.log("Cristal: live blur fallback to snapshot: " + e);
                    setLiveBlur(false);
                }
            }
            super.dispatchDraw(c);
        }

        @Override
        protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            attached = true;
            if (!live) post(shoot);
        }

        @Override
        protected void onDetachedFromWindow() {
            attached = false;
            removeCallbacks(shoot);
            super.onDetachedFromWindow();
        }

        private long every() { return Math.max(Build.VERSION.SDK_INT < 21 ? 700 : 350, Math.min(3000, cost * 30)); }

        private final Runnable shoot = new Runnable() {
            public void run() {
                if (live || !attached) return;
                try { if (isShown()) take(false); }
                catch (Throwable e) { Guard.log("Cristal: snapshot blur: " + e); }
                postDelayed(this, every());
            }
        };

        void take(boolean force) {
            int w = getWidth(), h = getHeight();
            if (live || w <= 0 || h <= 0) return;
            LiveMapView map = null;
            for (int i = 0; i < getChildCount(); i++) {
                if (getChildAt(i) instanceof LiveMapView) map = (LiveMapView) getChildAt(i);
            }
            boolean seen = map != null && map.getVisibility() == VISIBLE;
            // When wallpaper is visible (map GONE), track backdropVersion AND allow periodic refresh for live animated wallpapers
            int now = seen ? map.drawSeq : (-1000 - backdropVersion);
            boolean wallpaperDynamic = !seen && isWallpaperAnimated();
            if (!force && !wallpaperDynamic && photo != null && now == seq) return;
            long t0 = SystemClock.uptimeMillis();
            int bw = Math.max(16, w / Q), bh = Math.max(16, h / Q);
            Bitmap raw = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(raw);
            c.drawColor(fallback);
            c.scale(bw / (float) w, bh / (float) h);
            for (int i = 0; i < getChildCount(); i++) {
                View v = getChildAt(i);
                if (v.getVisibility() != VISIBLE) continue;
                if (v instanceof LiveMapView) ((LiveMapView) v).snapshot(c);
                else if (v instanceof HanWallpaperView && ((HanWallpaperView) v).snapshotTo(c, bw, bh)) {
                    // Rendered live video frame into low-res blur buffer.
                } else v.draw(c);
            }
            Mirage.boxBlur(raw, Math.max(2, Math.round(9 * s / Q)), 3);
            Bitmap out = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888);
            paint.setColorFilter(vivid());
            new Canvas(out).drawBitmap(raw, 0, 0, paint);
            raw.recycle();
            photo = out;
            seq = now;
            long dt = SystemClock.uptimeMillis() - t0;
            cost = (cost * 3 + dt) / 4;
            for (int i = 0; i < glasses.size(); i++) glasses.get(i).invalidate();
        }

        private boolean isWallpaperAnimated() {
            for (int i = 0; i < getChildCount(); i++) {
                View v = getChildAt(i);
                if (v instanceof HanWallpaperView && v.getVisibility() == VISIBLE) {
                    String m = ((HanWallpaperView) v).getMode();
                    return m != null && !m.startsWith("mirage:");
                }
            }
            return false;
        }

        String info() { return live ? "RenderEffect 实时" : "快照模糊 每 " + every() + " ms (" + cost + " ms)"; }
    }

    static ColorMatrixColorFilter vivid() {
        ColorMatrix m = new ColorMatrix();
        m.setSaturation(1.15f);
        return new ColorMatrixColorFilter(m);
    }

    /** Frosted glass panel sampling blurred Stage pixels with Glisse Liquid Glass & Concept A lighting. */
    static class Glass extends FrameLayout {
        final float s, radius;
        final boolean light;
        private final Stage stage;
        private int veil;
        private int tier = HanLiquidGlass.TIER_L1;
        private boolean shadow = true;
        private boolean softRim = false;
        private Object node;
        private Bitmap shade;
        private int shadeW, shadeH;
        private final Paint pBack = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        private final Paint pVeil = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint pGlow = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint pRim = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint pLine = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint pShade = new Paint(Paint.FILTER_BITMAP_FLAG);
        private final RectF r = new RectF();
        private final Path clip = new Path();
        private final Matrix m = new Matrix();
        private final int[] la = new int[2], lb = new int[2];
        private Bitmap shaderOf;
        private float gw = -1, gh = -1, rimAt = Float.NaN;
        private final HanLiquidGlass.DepthPaintCache opticalCache = new HanLiquidGlass.DepthPaintCache();

        Glass(Context c, float s, float radiusDp, boolean light, int veil, Stage stage) {
            super(c);
            this.s = s;
            this.light = light;
            this.veil = veil;
            this.stage = stage;
            radius = radiusDp * s;
            HanLiquidGlass.isLiquidGlass(c);
            setWillNotDraw(false);
            pRim.setStyle(Paint.Style.STROKE);
            pRim.setStrokeWidth(Math.max(1f, 1.4f * s));
            pLine.setStyle(Paint.Style.STROKE);
            pLine.setStrokeWidth(Math.max(1f, 0.8f * s));
            pLine.setColor(light ? 0x99FFFFFF : 0x24FFFFFF);
            if (stage != null) stage.add(this);
        }

        Glass tier(int glassTier) {
            this.tier = glassTier;
            invalidate();
            return this;
        }

        void onMaterialChanged() {
            gw = -1;
            rimAt = Float.NaN;
            invalidate();
        }

        void resetBlurCache() {
            node = null;
            shaderOf = null;
            pBack.setShader(null);
        }

        @Override
        protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            if (stage != null) stage.add(this);
        }

        @Override
        protected void onDetachedFromWindow() {
            if (stage != null) stage.remove(this);
            resetBlurCache();
            super.onDetachedFromWindow();
        }

        Glass flat() { shadow = false; return this; }

        Glass softRim() {
            softRim = true;
            pRim.setStrokeWidth(Math.max(1f, 0.95f * s));
            pLine.setStrokeWidth(Math.max(0.8f, 0.65f * s));
            pLine.setColor(light ? 0x70FFFFFF : 0x18B8DCFF);
            gw = -1;
            rimAt = Float.NaN;
            invalidate();
            return this;
        }

        void setVeil(int v) { if (v != veil) { veil = v; invalidate(); } }

        private float rad() { return Math.min(radius, Math.min(getWidth(), getHeight()) / 2f); }

        @Override
        protected void onSizeChanged(int w, int h, int ow, int oh) {
            super.onSizeChanged(w, h, ow, oh);
            clip.reset();
            r.set(0, 0, w, h);
            clip.addRoundRect(r, rad(), rad(), Path.Direction.CW);
        }

        @Override
        protected void onDraw(Canvas c) {
            int w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            float k = rad();
            boolean liquid = HanLiquidGlass.isLiquidGlass();
            if (shadow) drawShadow(c, w, h, k);
            getLocationInWindow(la);
            if (!back(c, w, h, k, liquid)) {
                pVeil.setColor(base(light));
                r.set(0, 0, w, h);
                c.drawRoundRect(r, k, k, pVeil);
            }
            r.set(0, 0, w, h);
            // Smoked-glass tint with guaranteed legibility floor in Liquid & Classic modes
            int effVeil = veil;
            if (liquid) {
                int a = (veil >>> 24) & 0xFF;
                int rgb = veil & 0x00FFFFFF;
                // Slightly more luminous crystalline translucency while guarding >=4.5:1 text contrast
                int minA = light ? 0xBA : 0x8E;
                int targetA = Math.max(minA, Math.round(a * (light ? 0.96f : 0.90f)));
                effVeil = (targetA << 24) | rgb;
            }
            pVeil.setColor(effVeil);
            c.drawRoundRect(r, k, k, pVeil);

            if (liquid) {
                // MagicView Glisse superellipse chromatic rim + top dome sheen + 0.38 left-biased specular
                HanLiquidGlass.drawOpticalOverlay(c, w, h, k, s, tier, light, true, opticalCache);
                return;
            }

            if (w != gw || h != gh) {
                gw = w; gh = h;
                rimAt = Float.NaN;
                int glowTop = softRim ? (light ? 0x44FFFFFF : 0x1CD8EEFF) : (light ? 0x59FFFFFF : 0x2EFFFFFF);
                pGlow.setShader(new LinearGradient(0, 0, Math.min(w, h) * 0.35f, h * 0.5f, glowTop, 0x00FFFFFF, Shader.TileMode.CLAMP));
            }
            c.drawRoundRect(r, k, k, pGlow);
            float e = pLine.getStrokeWidth() / 2 + pRim.getStrokeWidth() * 0.6f;
            r.set(e, e, w - e, h - e);
            c.drawRoundRect(r, k - e, k - e, pLine);
            rim(w, h);
            e = pRim.getStrokeWidth() / 2;
            r.set(e, e, w - e, h - e);
            c.drawRoundRect(r, k - e, k - e, pRim);
        }

        private void rim(float w, float h) {
            View root = getRootView();
            float W = root != null && root.getWidth() > 0 ? root.getWidth() : w;
            float at = Math.round((la[0] + w / 2) / W * 24) / 24f;
            if (at == rimAt) return;
            rimAt = at;
            double a = Math.toRadians(118 + 44 * Math.max(-0.2f, Math.min(1.2f, at)));
            float vx = (float) Math.sin(a), vy = (float) -Math.cos(a), len = Math.abs(w * vx) + Math.abs(h * vy);
            float x0 = w / 2 - vx * len / 2, y0 = h / 2 - vy * len / 2;
            int[] cols = softRim
                ? new int[]{light ? 0xCCFFFFFF : 0x62B8DCFF, light ? 0x66FFFFFF : 0x288EC4F5, light ? 0x30FFFFFF : 0x12FFFFFF, light ? 0xAAFFFFFF : 0x449CC8F5}
                : new int[]{light ? 0xFFFFFFFF : 0xE6FFFFFF, light ? 0x80FFFFFF : 0x30FFFFFF, light ? 0x40FFFFFF : 0x08FFFFFF, light ? 0xE6FFFFFF : 0x80FFFFFF};
            pRim.setShader(new LinearGradient(x0, y0, x0 + vx * len, y0 + vy * len,
                cols, new float[]{0f, 0.28f, 0.6f, 1f}, Shader.TileMode.CLAMP));
        }

        private boolean back(Canvas c, int w, int h, float k, boolean liquid) {
            if (stage == null || stage.getWidth() <= 0) return false;
            stage.getLocationInWindow(lb);
            float dx = lb[0] - la[0], dy = lb[1] - la[1];
            if (stage.isLiveBlur() && c.isHardwareAccelerated()) {
                if (stage.node() == null) return false;
                c.save();
                try {
                    c.clipPath(clip);
                    node = CristalLive.glass(c, node, stage.node(), dx, dy, w, h, k, s, light);
                    return true;
                } catch (Throwable e) {
                    Guard.log("Cristal: glass live blur fallback: " + e);
                    stage.setLiveBlur(false);
                    return false;
                } finally {
                    c.restore();
                }
            }
            Bitmap b = stage.photo();
            if (b == null) return false;
            if (b != shaderOf) {
                pBack.setShader(new BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP));
                shaderOf = b;
            }
            // Consistent seamless backdrop on both snapshot blur (API 29/compat) and live RenderNode blur (API 31+)
            m.setScale(stage.getWidth() / (float) b.getWidth(), stage.getHeight() / (float) b.getHeight());
            m.postTranslate(dx, dy);
            pBack.getShader().setLocalMatrix(m);
            r.set(0, 0, w, h);
            c.drawRoundRect(r, k, k, pBack);
            return true;
        }

        private void drawShadow(Canvas c, int w, int h, float k) {
            float pad = 34 * s, q = 0.16f;
            if (shade == null || shadeW != w || shadeH != h) {
                shadeW = w; shadeH = h;
                int bw = Math.max(8, Math.round((w + 2 * pad) * q)), bh = Math.max(8, Math.round((h + 2 * pad) * q));
                try { shade = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888); } catch (Throwable e) { shade = null; return; }
                Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
                p.setColor(light ? 0x47283C5A : 0x80000000);
                r.set(pad * q, pad * q, (pad + w) * q, (pad + h) * q);
                new Canvas(shade).drawRoundRect(r, k * q, k * q, p);
                Mirage.boxBlur(shade, Math.max(1, Math.round(10 * s * q)), 3);
            }
            r.set(-pad, -pad + 10 * s, w + pad, h + pad + 10 * s);
            c.drawBitmap(shade, null, r, pShade);
        }

        interface Swipe { void to(boolean right); }
        private Swipe swipe;
        private float x0, y0;
        private boolean sliding;
        void setSwipe(Swipe sw) { swipe = sw; }

        @Override
        public boolean onInterceptTouchEvent(MotionEvent e) {
            if (swipe == null) return false;
            int a = e.getActionMasked();
            if (a == MotionEvent.ACTION_DOWN) { x0 = e.getX(); y0 = e.getY(); sliding = false; }
            else if (a == MotionEvent.ACTION_MOVE && !sliding) {
                float dx = e.getX() - x0, dy = e.getY() - y0;
                if (Math.abs(dx) > Math.max(22 * s, ViewConfiguration.get(getContext()).getScaledTouchSlop())
                        && Math.abs(dx) > 1.8f * Math.abs(dy)) sliding = true;
            }
            return sliding;
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            if (swipe == null) return super.onTouchEvent(e);
            int a = e.getActionMasked();
            if (a == MotionEvent.ACTION_DOWN) { x0 = e.getX(); y0 = e.getY(); return true; }
            if (a == MotionEvent.ACTION_UP) {
                float dx = e.getX() - x0;
                if (Math.abs(dx) > 46 * s && Math.abs(dx) > 1.5f * Math.abs(e.getY() - y0)) swipe.to(dx > 0);
                sliding = false;
            }
            return true;
        }
    }
}
