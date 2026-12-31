package com.stradaos.hanspace;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.graphics.SurfaceTexture;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Build;
import android.os.SystemClock;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;

import java.io.File;

/**
 * HanSpace 3.2 unified wallpaper engine (minSdk 16 safe):
 * 1. Truly zero-allocation procedural live wallpapers (live_ocean, live_starlight, live_rain_neon, live_dawn)
 *    using cached unit RadialGradients + Matrix transforms (eliminates per-frame GC pauses on DiLink 4.0)
 *    governed by {@link HanThemeWorkshop} performance modes (60fps / 30fps / static lite).
 * 2. Static HD Mirage wallpapers (mirage:<id>, incl. mirage:own via Mirage.ownFile()).
 * 3. Muted looping local video live wallpaper (video via TextureView + MediaPlayer,
 *    center-crop transform matrix, automatic fallback to live_ocean on error).
 */
public class HanWallpaperView extends FrameLayout {

    public static final String PREF_WALL_MODE = "hanspace_wall_mode";
    public static final String PREF_WALL_VIDEO = "hanspace_wall_video";
    public static final String MODE_LIVE_OCEAN = HanPrefs.WALLPAPER_LIVE_OCEAN;
    public static final String MODE_LIVE_STARLIGHT = HanPrefs.WALLPAPER_LIVE_STARLIGHT;
    public static final String MODE_LIVE_RAIN_NEON = HanPrefs.WALLPAPER_LIVE_RAIN_NEON;
    public static final String MODE_LIVE_DAWN = HanPrefs.WALLPAPER_LIVE_DAWN;
    public static final String MODE_VIDEO = HanPrefs.WALLPAPER_VIDEO;

    private final LiveCanvasView liveView;
    private final ImageView staticView;
    private final View scrimView;
    private TextureView videoView;
    private MediaPlayer mediaPlayer;
    private Surface videoSurface;

    private String mode = MODE_LIVE_OCEAN;
    private boolean light = false;
    private int ambientColor = HanSpace.CYAN;
    private boolean released = false;
    private int lastW = 0, lastH = 0;
    private Runnable onBackdropUpdated;

    public void setOnBackdropUpdatedListener(Runnable listener) {
        this.onBackdropUpdated = listener;
    }

    private void notifyBackdropUpdated() {
        if (onBackdropUpdated != null && !released) onBackdropUpdated.run();
    }

    public HanWallpaperView(Context c) {
        super(c);
        liveView = new LiveCanvasView(c);
        addView(liveView, new LayoutParams(-1, -1));

        staticView = new ImageView(c);
        staticView.setScaleType(ImageView.ScaleType.CENTER_CROP);
        staticView.setVisibility(GONE);
        addView(staticView, new LayoutParams(-1, -1));

        scrimView = new View(c);
        addView(scrimView, new LayoutParams(-1, -1));

        setLightMode(false);
        setMode(loadMode(c));
    }

    public static String loadMode(Context ctx) {
        if (ctx == null) return MODE_LIVE_OCEAN;
        try {
            SharedPreferences sp = ctx.getSharedPreferences("launcher", Context.MODE_PRIVATE);
            String m = sp.getString(PREF_WALL_MODE, MODE_LIVE_OCEAN);
            return CockpitLayoutSpec.isAllowedWallpaperMode(m) ? m : MODE_LIVE_OCEAN;
        } catch (Throwable ignored) {
            return MODE_LIVE_OCEAN;
        }
    }

    public static void saveMode(Context ctx, String mode) {
        if (ctx == null) return;
        String safe = CockpitLayoutSpec.isAllowedWallpaperMode(mode) ? mode : MODE_LIVE_OCEAN;
        try {
            ctx.getSharedPreferences("launcher", Context.MODE_PRIVATE)
                .edit().putString(PREF_WALL_MODE, safe).apply();
        } catch (Throwable ignored) { }
    }

    public static void saveVideoUri(Context ctx, String uriOrPath) {
        if (ctx == null) return;
        try {
            SharedPreferences.Editor ed = ctx.getSharedPreferences("launcher", Context.MODE_PRIVATE).edit();
            if (uriOrPath == null || uriOrPath.trim().length() == 0) ed.remove(PREF_WALL_VIDEO);
            else ed.putString(PREF_WALL_VIDEO, uriOrPath.trim());
            ed.apply();
        } catch (Throwable ignored) { }
    }

    public static String loadVideoUri(Context ctx) {
        if (ctx == null) return "";
        try {
            String v = ctx.getSharedPreferences("launcher", Context.MODE_PRIVATE).getString(PREF_WALL_VIDEO, "");
            return v != null ? v.trim() : "";
        } catch (Throwable ignored) {
            return "";
        }
    }

    public static String modeLabel(String mode) {
        if (MODE_LIVE_STARLIGHT.equals(mode)) return "星海流光";
        if (MODE_LIVE_RAIN_NEON.equals(mode)) return "雨夜霓虹";
        if (MODE_LIVE_DAWN.equals(mode)) return "晨曦流云";
        if (MODE_VIDEO.equals(mode)) return "本地视频壁纸";
        if (mode != null && mode.startsWith("mirage:")) {
            String id = mode.substring(7);
            if ("own".equals(id)) return "自定义图片";
            return "高清壁纸 · " + Mirage.wallName(id);
        }
        return "深海鲸光极光";
    }

    public String getMode() {
        return mode;
    }

    public void reloadPerfMode() {
        liveView.reloadPerfMode();
    }

    public void setLightMode(boolean light) {
        this.light = light;
        liveView.setLight(light);
        scrimView.setBackgroundColor(light ? 0x26FFFFFF : 0x33050A16);
    }

    public void setAmbientColor(int color) {
        this.ambientColor = color | 0xFF000000;
        liveView.setAmbient(this.ambientColor);
    }

    public void setMode(String requestedMode) {
        String safe = (requestedMode != null && CockpitLayoutSpec.isAllowedWallpaperMode(requestedMode))
            ? requestedMode : MODE_LIVE_OCEAN;
        if (safe.length() == 0) safe = MODE_LIVE_OCEAN;
        this.mode = safe;

        stopVideo();
        if (safe.startsWith("mirage:")) {
            liveView.setRunning(false);
            liveView.setVisibility(GONE);
            staticView.setVisibility(VISIBLE);
            loadStaticMirage(safe.substring(7));
        } else if (MODE_VIDEO.equals(safe)) {
            staticView.setVisibility(GONE);
            String uriStr = loadVideoUri(getContext());
            if (uriStr.length() > 0 && Build.VERSION.SDK_INT >= 14) {
                liveView.setRunning(false);
                liveView.setVisibility(GONE);
                startVideo(uriStr);
            } else {
                this.mode = MODE_LIVE_OCEAN;
                liveView.setMode(MODE_LIVE_OCEAN);
                liveView.setVisibility(VISIBLE);
                liveView.setRunning(true);
            }
        } else {
            staticView.setVisibility(GONE);
            liveView.setMode(safe);
            liveView.setVisibility(VISIBLE);
            liveView.setRunning(!released && getVisibility() == VISIBLE);
        }
    }

    public void refreshCustomImageIfActive() {
        if ("mirage:own".equals(mode)) {
            loadStaticMirage("own");
        }
    }

    public void release() {
        released = true;
        liveView.setRunning(false);
        stopVideo();
        staticView.setImageDrawable(null);
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        lastW = w;
        lastH = h;
        if (mode != null && mode.startsWith("mirage:") && w > 0 && h > 0) {
            loadStaticMirage(mode.substring(7));
        }
        applyVideoCenterCrop();
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (!released && liveView.getVisibility() == VISIBLE) liveView.setRunning(true);
    }

    @Override
    protected void onDetachedFromWindow() {
        liveView.setRunning(false);
        stopVideo();
        super.onDetachedFromWindow();
    }

    @Override
    protected void onVisibilityChanged(View changedView, int visibility) {
        super.onVisibilityChanged(changedView, visibility);
        if (visibility != VISIBLE) {
            liveView.setRunning(false);
            if (mediaPlayer != null) {
                try { if (mediaPlayer.isPlaying()) mediaPlayer.pause(); } catch (Throwable ignored) { }
            }
        } else if (!released) {
            if (liveView.getVisibility() == VISIBLE) liveView.setRunning(true);
            if (mediaPlayer != null) {
                try { mediaPlayer.start(); } catch (Throwable ignored) { }
            }
        }
    }

    private void loadStaticMirage(final String id) {
        final int w = Math.max(640, lastW > 0 ? lastW : 1280);
        final int h = Math.max(360, lastH > 0 ? lastH : 720);
        new Thread(new Runnable() {
            public void run() {
                Bitmap bm = null;
                try {
                    if (Mirage.app == null) Mirage.init(getContext().getApplicationContext(),
                        getContext().getSharedPreferences("launcher", Context.MODE_PRIVATE));
                    if ("own".equals(id)) {
                        File f = Mirage.ownFile();
                        if (f != null && f.exists()) bm = Mirage.decode("own", w, h);
                    } else {
                        bm = Mirage.decode(id, w, h);
                    }
                } catch (Throwable ignored) { }
                final Bitmap result = bm;
                post(new Runnable() {
                    public void run() {
                        if (released || !("mirage:" + id).equals(mode)) return;
                        if (result != null && !result.isRecycled()) {
                            staticView.setImageBitmap(result);
                            notifyBackdropUpdated();
                        } else {
                            setMode(MODE_LIVE_OCEAN);
                        }
                    }
                });
            }
        }, "HanWallDecode").start();
    }

    private void startVideo(final String uriStr) {
        try {
            if (videoView == null) {
                videoView = new TextureView(getContext());
                videoView.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
                    public void onSurfaceTextureAvailable(SurfaceTexture st, int w, int h) {
                        openMediaPlayer(st, uriStr);
                    }
                    public void onSurfaceTextureSizeChanged(SurfaceTexture st, int w, int h) {
                        applyVideoCenterCrop();
                    }
                    public boolean onSurfaceTextureDestroyed(SurfaceTexture st) {
                        releasePlayerOnly();
                        return true;
                    }
                    public void onSurfaceTextureUpdated(SurfaceTexture st) { }
                });
                addView(videoView, 1, new LayoutParams(-1, -1));
            } else {
                videoView.setVisibility(VISIBLE);
                if (videoView.isAvailable()) {
                    openMediaPlayer(videoView.getSurfaceTexture(), uriStr);
                }
            }
        } catch (Throwable ignored) {
            fallbackToOcean();
        }
    }

    private void openMediaPlayer(SurfaceTexture st, String uriStr) {
        releasePlayerOnly();
        try {
            videoSurface = new Surface(st);
            MediaPlayer mp = new MediaPlayer();
            mp.setSurface(videoSurface);
            mp.setLooping(true);
            mp.setVolume(0f, 0f);
            mp.setOnPreparedListener(new MediaPlayer.OnPreparedListener() {
                public void onPrepared(MediaPlayer player) {
                    if (released) { releasePlayerOnly(); return; }
                    applyVideoCenterCrop();
                    try { player.start(); } catch (Throwable ignored) { fallbackToOcean(); }
                }
            });
            mp.setOnErrorListener(new MediaPlayer.OnErrorListener() {
                public boolean onError(MediaPlayer player, int what, int extra) {
                    fallbackToOcean();
                    return true;
                }
            });
            if (uriStr.startsWith("content://") || uriStr.startsWith("file://")) {
                mp.setDataSource(getContext(), Uri.parse(uriStr));
            } else {
                mp.setDataSource(uriStr);
            }
            mediaPlayer = mp;
            mp.prepareAsync();
        } catch (Throwable ignored) {
            fallbackToOcean();
        }
    }

    private void applyVideoCenterCrop() {
        if (videoView == null || mediaPlayer == null) return;
        try {
            int vw = videoView.getWidth(), vh = videoView.getHeight();
            int mw = mediaPlayer.getVideoWidth(), mh = mediaPlayer.getVideoHeight();
            if (vw <= 0 || vh <= 0 || mw <= 0 || mh <= 0) return;
            float sx = (float) vw / mw;
            float sy = (float) vh / mh;
            float scale = Math.max(sx, sy);
            float scaledW = mw * scale;
            float scaledH = mh * scale;
            Matrix m = new Matrix();
            m.setScale(scaledW / vw, scaledH / vh, vw * 0.5f, vh * 0.5f);
            videoView.setTransform(m);
        } catch (Throwable ignored) { }
    }

    private void fallbackToOcean() {
        post(new Runnable() {
            public void run() {
                if (released) return;
                stopVideo();
                mode = MODE_LIVE_OCEAN;
                liveView.setMode(MODE_LIVE_OCEAN);
                liveView.setVisibility(VISIBLE);
                liveView.setRunning(true);
            }
        });
    }

    private void stopVideo() {
        releasePlayerOnly();
        if (videoView != null) videoView.setVisibility(GONE);
    }

    private void releasePlayerOnly() {
        if (mediaPlayer != null) {
            try { mediaPlayer.stop(); } catch (Throwable ignored) { }
            try { mediaPlayer.release(); } catch (Throwable ignored) { }
            mediaPlayer = null;
        }
        if (videoSurface != null) {
            try { videoSurface.release(); } catch (Throwable ignored) { }
            videoSurface = null;
        }
    }

    /** Truly zero-allocation procedural live wallpaper canvas using cached unit RadialGradients + Matrix. */
    private static final class LiveCanvasView extends View {
        private static final int STAR_COUNT = 54;
        private static final int RAIN_COUNT = 44;
        private static final int ORB_SLOTS = 3;

        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
        private final Matrix orbMatrix = new Matrix();
        private final RadialGradient[] orbShaders = new RadialGradient[ORB_SLOTS];
        private final int[] orbColorKeys = new int[ORB_SLOTS];
        private final float[] orbStops = {0f, 0.55f, 1f};
        private final int[] orbTmpColors = new int[3];

        private final float[] sx = new float[STAR_COUNT];
        private final float[] sy = new float[STAR_COUNT];
        private final float[] sr = new float[STAR_COUNT];
        private final float[] sv = new float[STAR_COUNT];

        private final float[] rx = new float[RAIN_COUNT];
        private final float[] ry = new float[RAIN_COUNT];
        private final float[] rl = new float[RAIN_COUNT];
        private final float[] rs = new float[RAIN_COUNT];

        private String mode = MODE_LIVE_OCEAN;
        private boolean light = false;
        private int ambient = HanSpace.CYAN;
        private boolean running = false;
        private long frameIntervalMs = 16L;
        private long startMs = SystemClock.uptimeMillis();
        private int lastShaderW = -1, lastShaderH = -1, lastBgKey = -1;
        private LinearGradient bgGrad;
        private final int[] gradColors = new int[3];
        private final float[] gradPos = {0f, 0.52f, 1f};

        private final Runnable tick = new Runnable() {
            public void run() {
                if (!running) return;
                invalidate();
                if (frameIntervalMs > 0L) {
                    postDelayed(this, frameIntervalMs);
                }
            }
        };

        LiveCanvasView(Context c) {
            super(c);
            frameIntervalMs = HanThemeWorkshop.frameIntervalMsForPerf(HanThemeWorkshop.getPerfMode(c));
            long seed = 20220410L;
            for (int i = 0; i < STAR_COUNT; i++) {
                seed = seed * 6364136223846793005L + 1L;
                sx[i] = ((seed >>> 16) & 0xFFFF) / 65535f;
                seed = seed * 6364136223846793005L + 1L;
                sy[i] = ((seed >>> 16) & 0xFFFF) / 65535f;
                sr[i] = 1.1f + (i % 5) * 0.65f;
                sv[i] = 0.006f + (i % 7) * 0.0022f;
            }
            for (int i = 0; i < RAIN_COUNT; i++) {
                seed = seed * 6364136223846793005L + 1L;
                rx[i] = ((seed >>> 16) & 0xFFFF) / 65535f;
                seed = seed * 6364136223846793005L + 1L;
                ry[i] = ((seed >>> 16) & 0xFFFF) / 65535f;
                rl[i] = 0.05f + (i % 6) * 0.015f;
                rs[i] = 0.28f + (i % 5) * 0.09f;
            }
        }

        void reloadPerfMode() {
            frameIntervalMs = HanThemeWorkshop.frameIntervalMsForPerf(HanThemeWorkshop.getPerfMode(getContext()));
            removeCallbacks(tick);
            invalidate();
            if (running && frameIntervalMs > 0L) {
                postDelayed(tick, frameIntervalMs);
            }
        }

        void setMode(String m) {
            this.mode = m != null ? m : MODE_LIVE_OCEAN;
            lastBgKey = -1;
            invalidate();
        }

        void setLight(boolean l) {
            this.light = l;
            lastBgKey = -1;
            invalidate();
        }

        void setAmbient(int c) {
            this.ambient = c | 0xFF000000;
            invalidate();
        }

        void setRunning(boolean on) {
            if (this.running == on) return;
            this.running = on;
            removeCallbacks(tick);
            if (on) {
                frameIntervalMs = HanThemeWorkshop.frameIntervalMsForPerf(HanThemeWorkshop.getPerfMode(getContext()));
                invalidate();
                if (frameIntervalMs > 0L) {
                    postDelayed(tick, frameIntervalMs);
                }
            }
        }

        @Override
        protected void onDraw(Canvas c) {
            int w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            float t = frameIntervalMs > 0L ? (SystemClock.uptimeMillis() - startMs) * 0.001f : 2.4f;

            ensureBg(w, h);
            p.setShader(bgGrad);
            c.drawRect(0, 0, w, h, p);

            if (MODE_LIVE_STARLIGHT.equals(mode)) {
                drawStarlight(c, w, h, t);
            } else if (MODE_LIVE_RAIN_NEON.equals(mode)) {
                drawRainNeon(c, w, h, t);
            } else if (MODE_LIVE_DAWN.equals(mode)) {
                drawDawn(c, w, h, t);
            } else {
                drawOceanAurora(c, w, h, t);
            }
            p.setShader(null);
        }

        private void ensureBg(int w, int h) {
            int bgKey = (mode.hashCode() * 31) + (light ? 1 : 0);
            if (bgGrad != null && lastShaderW == w && lastShaderH == h && lastBgKey == bgKey) return;
            lastShaderW = w;
            lastShaderH = h;
            lastBgKey = bgKey;
            if (MODE_LIVE_DAWN.equals(mode)) {
                gradColors[0] = light ? 0xFFFCEFE8 : 0xFF1F1633;
                gradColors[1] = light ? 0xFFF7DDCF : 0xFF3E294D;
                gradColors[2] = light ? 0xFFE6ECF9 : 0xFF121B36;
            } else if (MODE_LIVE_RAIN_NEON.equals(mode)) {
                gradColors[0] = light ? 0xFFDCE5F2 : 0xFF060814;
                gradColors[1] = light ? 0xFFCBD9ED : 0xFF0D1428;
                gradColors[2] = light ? 0xFFBFD0EA : 0xFF171330;
            } else if (MODE_LIVE_STARLIGHT.equals(mode)) {
                gradColors[0] = light ? 0xFFEAF0FA : 0xFF02040D;
                gradColors[1] = light ? 0xFFDCE7F7 : 0xFF060C22;
                gradColors[2] = light ? 0xFFD1E1F5 : 0xFF0B1433;
            } else {
                gradColors[0] = light ? 0xFFF2F7FE : 0xFF061024;
                gradColors[1] = light ? 0xFFE4EEFC : 0xFF040916;
                gradColors[2] = light ? 0xFFD7E6FA : 0xFF02050D;
            }
            bgGrad = new LinearGradient(0, 0, 0, h, gradColors, gradPos, Shader.TileMode.CLAMP);
        }

        private void drawOceanAurora(Canvas c, int w, int h, float t) {
            float big = Math.max(w, h);
            float cx1 = w * (0.28f + 0.12f * (float) Math.sin(t * 0.23f));
            float cy1 = h * (0.34f + 0.08f * (float) Math.cos(t * 0.19f));
            drawOrb(c, 0, w, h, cx1, cy1, big * 0.50f, HanSpace.COBALT, light ? 0.22f : 0.36f);

            float cx2 = w * (0.72f + 0.11f * (float) Math.cos(t * 0.17f));
            float cy2 = h * (0.52f + 0.10f * (float) Math.sin(t * 0.21f));
            drawOrb(c, 1, w, h, cx2, cy2, big * 0.46f, ambient, light ? 0.18f : 0.28f);

            float cx3 = w * (0.50f + 0.16f * (float) Math.sin(t * 0.13f + 1.4f));
            float cy3 = h * (0.85f + 0.06f * (float) Math.cos(t * 0.25f));
            drawOrb(c, 2, w, h, cx3, cy3, big * 0.44f, 0xFF1D4ED8, light ? 0.12f : 0.30f);

            if (frameIntervalMs == 0L) return;
            p.setShader(null);
            int bubbleRgb = light ? 0x2563EB : 0x93E5FF;
            for (int i = 0; i < 24; i++) {
                float y = sy[i] - t * sv[i] * 2.1f;
                y = y - (float) Math.floor(y);
                float x = sx[i] + 0.015f * (float) Math.sin(t * 0.9f + i);
                int alpha = Math.round((light ? 26 : 52) * (0.35f + 0.65f * (float) Math.sin(y * 3.14159f)));
                p.setColor((alpha << 24) | bubbleRgb);
                c.drawCircle(x * w, y * h, sr[i] * (big * 0.0022f), p);
            }
        }

        private void drawStarlight(Canvas c, int w, int h, float t) {
            float big = Math.max(w, h);
            drawOrb(c, 0, w, h, w * 0.50f, h * 0.42f, big * 0.55f, 0xFF3B82F6, light ? 0.16f : 0.24f);
            drawOrb(c, 1, w, h, w * 0.78f, h * 0.25f, big * 0.36f, ambient, light ? 0.12f : 0.22f);
            p.setShader(null);
            int rgb = light ? 0x1E3A8A : 0xE6F4FF;
            for (int i = 0; i < STAR_COUNT; i++) {
                float px = (sx[i] + t * sv[i] * 0.35f);
                px = px - (float) Math.floor(px);
                float twinkle = 0.35f + 0.65f * (0.5f + 0.5f * (float) Math.sin(t * (1.2f + (i % 4) * 0.55f) + i * 1.7f));
                int a = Math.round((light ? 90 : 210) * twinkle);
                p.setColor((a << 24) | rgb);
                c.drawCircle(px * w, sy[i] * h, sr[i] * 1.35f, p);
            }
        }

        private void drawRainNeon(Canvas c, int w, int h, float t) {
            float big = Math.max(w, h);
            drawOrb(c, 0, w, h, w * 0.24f, h * 0.70f, big * 0.44f, 0xFFEC4899, light ? 0.14f : 0.26f);
            drawOrb(c, 1, w, h, w * 0.76f, h * 0.65f, big * 0.46f, 0xFF06B6D4, light ? 0.14f : 0.26f);
            drawOrb(c, 2, w, h, w * 0.52f, h * 0.30f, big * 0.38f, ambient, light ? 0.10f : 0.18f);
            if (frameIntervalMs == 0L) return;
            p.setShader(null);
            p.setStrokeCap(Paint.Cap.ROUND);
            for (int i = 0; i < RAIN_COUNT; i++) {
                float y = ry[i] + t * rs[i];
                y = y - (float) Math.floor(y);
                float x = rx[i] - y * 0.08f;
                x = x - (float) Math.floor(x);
                int rgb = (i % 3 == 0) ? 0xF472B6 : 0x67E8F9;
                int a = light ? 65 : 95;
                p.setColor((a << 24) | rgb);
                p.setStrokeWidth(1.2f + (i % 3) * 0.5f);
                c.drawLine(x * w, y * h, (x - 0.012f) * w, (y + rl[i]) * h, p);
            }
        }

        private void drawDawn(Canvas c, int w, int h, float t) {
            float big = Math.max(w, h);
            float sx1 = w * (0.50f + 0.10f * (float) Math.sin(t * 0.15f));
            drawOrb(c, 0, w, h, sx1, h * 0.72f, big * 0.55f, 0xFFF59E0B, light ? 0.24f : 0.30f);
            drawOrb(c, 1, w, h, w * 0.28f, h * 0.42f, big * 0.45f, 0xFFEC4899, light ? 0.16f : 0.24f);
            drawOrb(c, 2, w, h, w * 0.76f, h * 0.32f, big * 0.42f, 0xFF60A5FA, light ? 0.18f : 0.22f);
        }

        /** Zero-allocation cached unit RadialGradient scaled & translated via reusable Matrix. */
        private void drawOrb(Canvas c, int slot, int w, int h, float cx, float cy, float r, int color, float alpha) {
            int aKey = Math.round(alpha * 255f);
            int key = ((color & 0x00FFFFFF) << 8) | (aKey & 0xFF);
            RadialGradient rg = orbShaders[slot];
            if (rg == null || orbColorKeys[slot] != key) {
                orbTmpColors[0] = HanDesignTokens.withAlpha(color, alpha);
                orbTmpColors[1] = HanDesignTokens.withAlpha(color, alpha * 0.32f);
                orbTmpColors[2] = 0;
                rg = new RadialGradient(0f, 0f, 1f, orbTmpColors, orbStops, Shader.TileMode.CLAMP);
                orbShaders[slot] = rg;
                orbColorKeys[slot] = key;
            }
            orbMatrix.reset();
            orbMatrix.setScale(Math.max(1f, r), Math.max(1f, r));
            orbMatrix.postTranslate(cx, cy);
            rg.setLocalMatrix(orbMatrix);
            p.setShader(rg);
            c.drawRect(0, 0, w, h, p);
        }
    }
}
