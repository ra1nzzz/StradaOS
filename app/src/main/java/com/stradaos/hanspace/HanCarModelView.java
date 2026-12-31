package com.stradaos.hanspace;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.LightingColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.media.AudioManager;
import android.media.ToneGenerator;
import android.os.SystemClock;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.widget.Toast;

import java.io.InputStream;
import java.util.Locale;

/**
 * Interactive BYD Han DM-i Showroom Digital Twin Stage (HanSpace 3.3).
 *
 * Renders an original studio-lit orthographic top-down fastback EV sedan asset
 * ({@code assets/han_car/han_studio_top.png}) with metallic BYD Han 6-paint grading,
 * soft studio floor reflection & contact shadow, luminous Dragon-Face DRL / Chinese-knot
 * ruby taillights / turn signals / charging wave overlays, minimalist technical leader-line
 * 4-wheel TPMS telemetry callouts, and interactive hit zones (zero emojis, zero VIP paywalls).
 * Strict Java 8 / minSdk 16 compatible.
 */
public class HanCarModelView extends View {

    public interface Host {
        void onOpenCockpit();
        void onActuation();
    }

    public static final String PREF_CAR_PAINT = "hanspace_car_paint";
    public static final String STUDIO_ASSET_PATH = "han_car/han_studio_top.png";

    public static final class PaintSpec {
        public final String id;
        public final String name;
        public final int bodyDark;
        public final int bodyMid;
        public final int bodyHighlight;
        public final int rimTint;
        public final int filterMul;
        public final int filterAdd;

        public PaintSpec(String id, String name, int bodyDark, int bodyMid, int bodyHighlight,
                         int rimTint, int filterMul, int filterAdd) {
            this.id = id;
            this.name = name;
            this.bodyDark = bodyDark;
            this.bodyMid = bodyMid;
            this.bodyHighlight = bodyHighlight;
            this.rimTint = rimTint;
            this.filterMul = filterMul;
            this.filterAdd = filterAdd;
        }
    }

    public static final PaintSpec[] PAINTS = {
        new PaintSpec("aurora_blue",    "极光蓝", 0xFF102A63, 0xFF2B5CE6, 0xFF60A5FA, 0xFF7CA4FF, 0xFFB8CEFF, 0x00060D20),
        new PaintSpec("emperor_red",    "赤帝红", 0xFF6B0F1E, 0xFFC82838, 0xFFEF4444, 0xFFFCA5A5, 0xFFF5B2BA, 0x00180406),
        new PaintSpec("obsidian_black", "玄空黑", 0xFF0A0F19, 0xFF222836, 0xFF475569, 0xFF94A3B8, 0xFF747D8C, 0x00000000),
        new PaintSpec("snow_white",     "雪域白", 0xFF94A3B8, 0xFFE2E8F0, 0xFFFFFFFF, 0xFFE2E8F0, 0xFFFFFFFF, 0x0024272C),
        new PaintSpec("time_grey",      "时光灰", 0xFF273140, 0xFF647082, 0xFF94A3B8, 0xFFCBD5E1, 0xFFFFFFFF, 0x00000000),
        new PaintSpec("emerald_green",  "千山翠", 0xFF073B30, 0xFF176B58, 0xFF2DD4BF, 0xFF5EEAD4, 0xFFAEE2D7, 0x00031410)
    };

    public static final String ZONE_NONE = "none";
    public static final String ZONE_HEADLIGHT = "headlight";
    public static final String ZONE_SUNROOF = "sunroof";
    public static final String ZONE_TRUNK = "trunk";
    public static final String ZONE_WINDOWS = "windows";
    public static final String ZONE_CABIN = "cabin";
    public static final String ZONE_PAINT_CHIP = "paint_chip";

    private static volatile Bitmap cachedStudioBmp;
    private static volatile boolean studioLoadAttempted;

    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
    private final Paint bmpPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG | Paint.DITHER_FLAG);
    private final Paint strokeP = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textP = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path lightPath = new Path();
    private final Rect srcRect = new Rect();
    private final RectF dstRect = new RectF();
    private final RectF rf = new RectF();
    private final RectF paintChipRect = new RectF();
    private final RectF[] actionChipRects = { new RectF(), new RectF(), new RectF(), new RectF() };

    private boolean lightMode = false;
    private boolean compactMode = false;
    private int accentColor = HanDesignTokens.ACCENT_PRIMARY;
    private String paintId = PAINTS[4].id; // 时光灰 neutral studio default unless user selected
    private BydHal.Snapshot snap;
    private Host host;

    private final float[] doorAnim = new float[6];
    private final long startMs = SystemClock.uptimeMillis();
    private long lastDrawMs = 0L;
    private boolean attached = false;
    private boolean cachedReducedMotion = false;
    private String lastGear = "P";
    private String transientBanner = "";
    private long bannerUntilMs = 0L;

    // Cached floor glow & contact shadow shaders to avoid per-frame allocations
    private Shader floorGlowShader;
    private Shader shadowUnitDark;
    private Shader shadowUnitLight;
    private int lastGlowW = -1, lastGlowH = -1, lastGlowCol = 0;
    private boolean lastGlowLight = false;

    private final Runnable animTick = new Runnable() {
        public void run() {
            if (!attached || getVisibility() != VISIBLE) return;
            invalidate();
            if (cachedReducedMotion) {
                long rem = bannerUntilMs - SystemClock.uptimeMillis();
                if (rem > 0L) postDelayed(this, rem + 32L);
                return;
            }
            long interval = HanThemeWorkshop.frameIntervalMsForPerf(HanThemeWorkshop.getPerfMode(getContext()));
            if (interval > 0L) {
                postDelayed(this, Math.max(28L, interval));
            }
        }
    };

    public HanCarModelView(Context c) {
        super(c);
        this.paintId = loadSavedPaint(c);
        strokeP.setStyle(Paint.Style.STROKE);
        strokeP.setStrokeCap(Paint.Cap.ROUND);
        strokeP.setStrokeJoin(Paint.Join.ROUND);
        textP.setTextAlign(Paint.Align.CENTER);
        setClickable(true);
    }

    public static PaintSpec findPaint(String id) {
        if (id != null) {
            String key = id.trim().toLowerCase(Locale.US);
            for (int i = 0; i < PAINTS.length; i++) {
                if (PAINTS[i].id.equals(key) || PAINTS[i].name.equals(id.trim())) {
                    return PAINTS[i];
                }
            }
        }
        return PAINTS[0];
    }

    public static String nextPaintId(String currentId) {
        for (int i = 0; i < PAINTS.length; i++) {
            if (PAINTS[i].id.equals(currentId)) {
                return PAINTS[(i + 1) % PAINTS.length].id;
            }
        }
        return PAINTS[0].id;
    }

    public static String loadSavedPaint(Context c) {
        if (c == null) return PAINTS[0].id;
        try {
            return findPaint(c.getSharedPreferences(HanThemeWorkshop.PREF_FILE, Context.MODE_PRIVATE)
                .getString(PREF_CAR_PAINT, PAINTS[0].id)).id;
        } catch (Throwable ignored) {
            return PAINTS[0].id;
        }
    }

    public static void savePaint(Context c, String id) {
        if (c == null) return;
        try {
            c.getSharedPreferences(HanThemeWorkshop.PREF_FILE, Context.MODE_PRIVATE)
                .edit().putString(PREF_CAR_PAINT, findPaint(id).id).apply();
        } catch (Throwable ignored) { }
    }

    /** Pure JVM-testable normalized hit-test inside the car silhouette (nx, ny in 0..1). */
    public static String hitTestZone(float nx, float ny) {
        if (nx > 0.72f && ny < 0.16f) return ZONE_PAINT_CHIP;
        if (nx < 0.24f || nx > 0.76f) return ZONE_NONE;
        if (ny >= 0.12f && ny < 0.28f) return ZONE_HEADLIGHT;
        if (ny >= 0.36f && ny < 0.56f && nx >= 0.36f && nx <= 0.64f) return ZONE_SUNROOF;
        if (ny >= 0.28f && ny < 0.68f && (nx < 0.36f || nx > 0.64f)) return ZONE_WINDOWS;
        if (ny >= 0.56f && ny < 0.72f) return ZONE_CABIN;
        if (ny >= 0.72f && ny <= 0.90f) return ZONE_TRUNK;
        return ZONE_NONE;
    }

    private Bitmap resolveStudioBitmap() {
        Bitmap bmp = cachedStudioBmp;
        if (bmp != null && !bmp.isRecycled()) return bmp;
        if (studioLoadAttempted) return null;
        studioLoadAttempted = true;
        InputStream is = null;
        try {
            is = getContext().getAssets().open(STUDIO_ASSET_PATH);
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inPreferredConfig = Bitmap.Config.ARGB_8888;
            bmp = BitmapFactory.decodeStream(is, null, opts);
            if (bmp != null && bmp.getWidth() > 0 && bmp.getHeight() > 0) {
                cachedStudioBmp = bmp;
                return bmp;
            }
        } catch (Throwable ignored) {
        } finally {
            if (is != null) {
                try { is.close(); } catch (Throwable ignored) { }
            }
        }
        return null;
    }

    public void setHost(Host host) { this.host = host; }
    public void setCompactMode(boolean compact) { this.compactMode = compact; invalidate(); }
    public void setLightMode(boolean light) { this.lightMode = light; lastGlowW = -1; invalidate(); }
    public void setAccentColor(int accent) { this.accentColor = accent | 0xFF000000; lastGlowW = -1; invalidate(); }

    public void setPaintId(String id) {
        String resolved = findPaint(id).id;
        boolean changed = !resolved.equals(this.paintId);
        this.paintId = resolved;
        savePaint(getContext(), this.paintId);
        if (changed) {
            showBanner("漆色已切换 · " + findPaint(this.paintId).name);
        }
        invalidate();
    }

    public void setSnapshot(BydHal.Snapshot s) {
        cachedReducedMotion = HanMotion.isReducedMotion(getContext());
        if (s != null && s.gear != null && !s.gear.equals(lastGear)) {
            lastGear = s.gear;
            playSoftChime(ToneGenerator.TONE_PROP_BEEP);
            showBanner("当前挡位 " + lastGear);
        }
        this.snap = s;
        invalidate();
    }

    private void showBanner(String msg) {
        this.transientBanner = msg != null ? msg : "";
        this.bannerUntilMs = SystemClock.uptimeMillis() + 2600L;
        if (attached && getVisibility() == VISIBLE) {
            removeCallbacks(animTick);
            post(animTick);
        }
    }

    private void playSoftChime(int tone) {
        if (!HanThemeWorkshop.isCarSfxEnabled(getContext())) return;
        try {
            ToneGenerator tg = new ToneGenerator(AudioManager.STREAM_SYSTEM, 28);
            tg.startTone(tone, 60);
            postDelayed(new Runnable() {
                public void run() { try { tg.release(); } catch (Throwable ignored) { } }
            }, 140L);
        } catch (Throwable ignored) { }
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        attached = true;
        cachedReducedMotion = HanMotion.isReducedMotion(getContext());
        removeCallbacks(animTick);
        post(animTick);
    }

    @Override
    protected void onDetachedFromWindow() {
        attached = false;
        removeCallbacks(animTick);
        super.onDetachedFromWindow();
    }

    @Override
    protected void onVisibilityChanged(View changedView, int visibility) {
        super.onVisibilityChanged(changedView, visibility);
        removeCallbacks(animTick);
        if (attached && visibility == VISIBLE) post(animTick);
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (e.getActionMasked() == MotionEvent.ACTION_UP) {
            int w = getWidth(), h = getHeight();
            if (w > 0 && h > 0) {
                float x = e.getX(), y = e.getY();
                if (paintChipRect.contains(x, y)) {
                    try { performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY); } catch (Throwable ignored) { }
                    setPaintId(nextPaintId(paintId));
                    playSoftChime(ToneGenerator.TONE_PROP_ACK);
                    return true;
                }
                if (!compactMode) {
                    if (actionChipRects[0].contains(x, y)) { fireZoneHaptic(); handleZoneTap(ZONE_HEADLIGHT); return true; }
                    if (actionChipRects[1].contains(x, y)) { fireZoneHaptic(); handleZoneTap(ZONE_SUNROOF); return true; }
                    if (actionChipRects[2].contains(x, y)) { fireZoneHaptic(); handleZoneTap(ZONE_WINDOWS); return true; }
                    if (actionChipRects[3].contains(x, y)) { fireZoneHaptic(); handleZoneTap(ZONE_CABIN); return true; }
                }
                String zone = hitTestZone(x / (float) w, y / (float) h);
                if (!ZONE_NONE.equals(zone)) fireZoneHaptic();
                handleZoneTap(zone);
                return true;
            }
        }
        return super.onTouchEvent(e);
    }

    private void fireZoneHaptic() {
        try { performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY); } catch (Throwable ignored) { }
    }

    private void handleZoneTap(String zone) {
        Context c = getContext();
        if (ZONE_HEADLIGHT.equals(zone)) {
            boolean curDrl = snap != null && Boolean.TRUE.equals(snap.drlOn);
            BydHal.OpResult r = BydHal.setDrl(c, !curDrl);
            playSoftChime(ToneGenerator.TONE_PROP_ACK);
            showBanner(r != null ? r.message : (curDrl ? "已关闭日行灯" : "已开启日行灯"));
            if (host != null) host.onActuation();
        } else if (ZONE_SUNROOF.equals(zone)) {
            int cur = snap != null && snap.sunroofPct != null ? snap.sunroofPct.intValue() : 0;
            int next = cur <= 5 ? 30 : (cur < 80 ? 100 : 0);
            BydHal.OpResult r = BydHal.setSunroof(c, next);
            playSoftChime(ToneGenerator.TONE_PROP_ACK);
            showBanner(r != null ? r.message : ("天窗开度 " + next + "%"));
            if (host != null) host.onActuation();
        } else if (ZONE_WINDOWS.equals(zone)) {
            int ws = snap != null && snap.windowState != null ? snap.windowState.intValue() : 0;
            int next = ws == BydHal.WIN_CLOSE ? BydHal.WIN_VENT : BydHal.WIN_CLOSE;
            BydHal.OpResult r = BydHal.setWindows(c, next);
            playSoftChime(ToneGenerator.TONE_PROP_ACK);
            showBanner(r != null ? r.message : (next == BydHal.WIN_VENT ? "车窗透气微开" : "一键升窗"));
            if (host != null) host.onActuation();
        } else if (ZONE_CABIN.equals(zone)) {
            boolean acOn = snap != null && Boolean.TRUE.equals(snap.acOn);
            BydHal.OpResult r = BydHal.setAcPower(c, !acOn);
            playSoftChime(ToneGenerator.TONE_PROP_ACK);
            showBanner(r != null ? r.message : (acOn ? "已关闭空调" : "已开启空调"));
            if (host != null) host.onActuation();
        } else if (ZONE_TRUNK.equals(zone)) {
            if (host != null) host.onOpenCockpit();
            else Toast.makeText(c, "后备箱操作请在车控舱确认", Toast.LENGTH_SHORT).show();
        } else {
            if (host != null) host.onOpenCockpit();
        }
        invalidate();
    }

    @Override
    protected void onDraw(Canvas c) {
        int w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;

        long now = SystemClock.uptimeMillis();
        boolean reduced = cachedReducedMotion;
        float t = reduced ? 0f : (now - startMs) * 0.001f;
        float dt = lastDrawMs > 0L ? Math.min(0.1f, (now - lastDrawMs) * 0.001f) : 0.033f;
        lastDrawMs = now;

        Boolean[] doors = snap != null ? snap.doorsOpen : null;
        for (int i = 0; i < 6; i++) {
            float target = (doors != null && i < doors.length && Boolean.TRUE.equals(doors[i])) ? 1f : 0f;
            if (reduced) {
                doorAnim[i] = target;
            } else {
                doorAnim[i] += (target - doorAnim[i]) * Math.min(1f, dt * 7f);
            }
        }

        PaintSpec ps = findPaint(paintId);
        float d = getResources().getDisplayMetrics() != null ? getResources().getDisplayMetrics().density : 1f;
        float cx = w * 0.50f;
        float topPad = compactMode ? Math.max(30f * d, h * 0.14f) : Math.max(40f * d, h * 0.13f);
        float botPad = compactMode ? Math.max(20f * d, h * 0.10f) : Math.max(52f * d, h * 0.16f);
        float availH = Math.max(60f, h - topPad - botPad);

        Bitmap studio = resolveStudioBitmap();
        float aspect = studio != null ? (studio.getWidth() / (float) studio.getHeight()) : 0.504f;
        float maxCarW = w * (compactMode ? 0.38f : 0.44f);
        float carH = Math.min(availH, maxCarW / aspect);
        float carW = carH * aspect;
        float top = topPad + (availH - carH) * 0.48f;
        float bot = top + carH;
        float left = cx - carW * 0.5f;
        float right = cx + carW * 0.5f;

        boolean charging = snap != null && Boolean.TRUE.equals(snap.charging);
        boolean acOn = snap != null && Boolean.TRUE.equals(snap.acOn);
        boolean drlOn = snap == null || !Boolean.FALSE.equals(snap.drlOn);
        boolean locked = snap == null || !Boolean.FALSE.equals(snap.allLocked);
        int turnSig = snap != null && snap.turnSignal != null ? snap.turnSignal.intValue() : 1;
        int sunroofPct = snap != null && snap.sunroofPct != null ? snap.sunroofPct.intValue() : 0;
        String gear = snap != null && snap.gear != null && snap.gear.trim().length() > 0 ? snap.gear.trim() : "—";
        Integer socObj = snap != null ? snap.socPct : null;
        boolean hasLiveTelemetry = snap != null && (snap.hardwareDetected || snap.demoMode || snap.socPct != null || snap.tyreFlKpa != null);

        // 1. Subtle studio cyclorama floor glow (cached shader, restrained alpha)
        int haloCol = charging ? HanDesignTokens.STATUS_OK
            : ("R".equals(gear) ? HanDesignTokens.STATUS_WARN : ps.rimTint);
        if (floorGlowShader == null || lastGlowW != w || lastGlowH != h || lastGlowCol != haloCol || lastGlowLight != lightMode) {
            lastGlowW = w;
            lastGlowH = h;
            lastGlowCol = haloCol;
            lastGlowLight = lightMode;
            floorGlowShader = new RadialGradient(cx, top + carH * 0.50f, Math.max(carW * 1.15f, carH * 0.60f),
                new int[]{HanDesignTokens.withAlpha(haloCol, lightMode ? 0.12f : 0.22f),
                          HanDesignTokens.withAlpha(haloCol, lightMode ? 0.03f : 0.06f), 0x00000000},
                new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP);
        }
        p.setShader(floorGlowShader);
        c.drawRect(0, 0, w, h, p);
        p.setShader(null);

        // Soft ambient studio floor shadow tucked strictly under the chassis (cached shader, zero GC)
        if (shadowUnitDark == null) {
            shadowUnitDark = new RadialGradient(0f, 0f, 1f,
                new int[]{0x52000000, 0x24000000, 0x00000000},
                new float[]{0f, 0.68f, 1f}, Shader.TileMode.CLAMP);
            shadowUnitLight = new RadialGradient(0f, 0f, 1f,
                new int[]{0x200F172A, 0x0C0F172A, 0x00000000},
                new float[]{0f, 0.68f, 1f}, Shader.TileMode.CLAMP);
        }
        c.save();
        c.translate(cx, top + carH * 0.515f);
        c.scale(carW * 0.50f, carH * 0.50f);
        p.setShader(lightMode ? shadowUnitLight : shadowUnitDark);
        c.drawCircle(0f, 0f, 1f, p);
        p.setShader(null);
        c.restore();

        // 2. Studio CGI Han render with official 6-paint metallic color grading
        if (studio != null && !studio.isRecycled()) {
            srcRect.set(0, 0, studio.getWidth(), studio.getHeight());
            dstRect.set(left, top, right, bot);
            if (ps.filterMul == 0xFFFFFFFF && ps.filterAdd == 0) {
                bmpPaint.setColorFilter(null);
            } else {
                bmpPaint.setColorFilter(new LightingColorFilter(ps.filterMul, ps.filterAdd));
            }
            c.drawBitmap(studio, srcRect, dstRect, bmpPaint);
            bmpPaint.setColorFilter(null);
        } else {
            // Minimal geometric fallback only when running without Android assets
            p.setColor(ps.bodyMid);
            rf.set(left + carW * 0.10f, top + carH * 0.03f, right - carW * 0.10f, bot - carH * 0.03f);
            c.drawRoundRect(rf, carW * 0.32f, carW * 0.32f, p);
        }

        // 3. Real-time BYD HAL luminous overlays calibrated to the CGI car silhouette
        float bodyL = left + carW * 0.11f;
        float bodyR = right - carW * 0.11f;
        float bodyW = bodyR - bodyL;

        // Dragon-Face DRL bloom across front LED strip
        if (drlOn) {
            float drlY = top + carH * 0.068f;
            strokeP.setColor(0x44B4E8FF);
            strokeP.setStrokeWidth(Math.max(4f, 5.0f * d));
            lightPath.reset();
            lightPath.moveTo(cx - bodyW * 0.39f, drlY + carH * 0.042f);
            lightPath.quadTo(cx, drlY - carH * 0.022f, cx + bodyW * 0.39f, drlY + carH * 0.042f);
            c.drawPath(lightPath, strokeP);

            strokeP.setColor(0xD8F2FAFF);
            strokeP.setStrokeWidth(Math.max(1.6f, 1.8f * d));
            c.drawPath(lightPath, strokeP);
        }

        // Chinese-knot ruby tail bar subtle breathing pulse
        float tailPulse = reduced ? 0.72f : (0.55f + 0.35f * (float) Math.sin(t * 2.0f));
        float tailY = bot - carH * 0.065f;
        strokeP.setColor(HanDesignTokens.withAlpha(0xFFFF2E4C, 0.32f * tailPulse));
        strokeP.setStrokeWidth(Math.max(4f, 5.2f * d));
        lightPath.reset();
        lightPath.moveTo(cx - bodyW * 0.38f, tailY - carH * 0.025f);
        lightPath.quadTo(cx, tailY + carH * 0.020f, cx + bodyW * 0.38f, tailY - carH * 0.025f);
        c.drawPath(lightPath, strokeP);

        // Panoramic sunroof opening indicator
        if (sunroofPct > 2) {
            float srTop = top + carH * 0.37f;
            float srH = carH * 0.21f * (sunroofPct / 100f);
            p.setColor(HanDesignTokens.withAlpha(HanDesignTokens.ACCENT_EV, 0.24f));
            rf.set(cx - bodyW * 0.26f, srTop, cx + bodyW * 0.26f, srTop + srH);
            c.drawRoundRect(rf, 4f * d, 4f * d, p);
            strokeP.setColor(HanDesignTokens.withAlpha(HanDesignTokens.ACCENT_EV, 0.78f));
            strokeP.setStrokeWidth(Math.max(1f, 1.1f * d));
            c.drawRoundRect(rf, 4f * d, 4f * d, strokeP);
        }

        // Cabin AC airflow ribbons when active
        if (acOn) {
            int tempC = snap != null && snap.acTempLeftC != null ? snap.acTempLeftC.intValue() : 22;
            int flowCol = tempC >= 25 ? HanDesignTokens.STATUS_WARN : HanDesignTokens.ACCENT_EV;
            strokeP.setColor(HanDesignTokens.withAlpha(flowCol, 0.65f));
            strokeP.setStrokeWidth(Math.max(1.2f, 1.5f * d));
            for (int i = -1; i <= 1; i++) {
                float fx = cx + i * bodyW * 0.11f;
                float phase = (t * 1.2f + i * 0.33f) % 1.0f;
                float fy0 = top + carH * (0.38f + phase * 0.17f);
                c.drawLine(fx, fy0, fx, fy0 + carH * 0.065f, strokeP);
            }
        }

        // Turn signal / hazard blinkers
        boolean blinkOn = ((int) (t * 2.4f)) % 2 == 0;
        if (blinkOn && (turnSig == 2 || turnSig == 6)) {
            drawTurnGlow(c, bodyL + bodyW * 0.08f, top + carH * 0.10f, bodyW * 0.08f);
            drawTurnGlow(c, bodyL + bodyW * 0.08f, bot - carH * 0.08f, bodyW * 0.08f);
        }
        if (blinkOn && (turnSig == 4 || turnSig == 6)) {
            drawTurnGlow(c, bodyR - bodyW * 0.08f, top + carH * 0.10f, bodyW * 0.08f);
            drawTurnGlow(c, bodyR - bodyW * 0.08f, bot - carH * 0.08f, bodyW * 0.08f);
        }

        // Door / trunk open arcs
        drawDoorWing(c, bodyL, top + carH * 0.36f, -1f, bodyW * 0.25f, carH * 0.14f, doorAnim[0], d);
        drawDoorWing(c, bodyR, top + carH * 0.36f, 1f, bodyW * 0.25f, carH * 0.14f, doorAnim[1], d);
        drawDoorWing(c, bodyL, top + carH * 0.56f, -1f, bodyW * 0.22f, carH * 0.13f, doorAnim[2], d);
        drawDoorWing(c, bodyR, top + carH * 0.56f, 1f, bodyW * 0.22f, carH * 0.13f, doorAnim[3], d);
        if (doorAnim[4] > 0.02f) {
            p.setColor(HanDesignTokens.withAlpha(HanDesignTokens.STATUS_WARN, 0.50f * doorAnim[4]));
            rf.set(cx - bodyW * 0.28f, bot - carH * 0.02f, cx + bodyW * 0.28f, bot + carH * 0.05f * doorAnim[4]);
            c.drawRoundRect(rf, 5f * d, 5f * d, p);
        }

        // Charging energy waves at rear-right charge port
        if (charging) {
            strokeP.setColor(HanDesignTokens.STATUS_OK);
            strokeP.setStrokeWidth(Math.max(1.4f, 1.6f * d));
            for (int i = 0; i < 3; i++) {
                float ph = (t * 0.95f + i * 0.33f) % 1.0f;
                float r = bodyW * (0.10f + ph * 0.24f);
                strokeP.setAlpha(Math.round((1f - ph) * 190));
                c.drawCircle(bodyR, top + carH * 0.74f, r, strokeP);
            }
            strokeP.setAlpha(255);
        }

        // 4. Minimalist technical leader-line 4-wheel TPMS telemetry callouts (zero clunky borders)
        float fTyreY = top + carH * 0.23f;
        float rTyreY = top + carH * 0.75f;
        drawTyreCallout(c, bodyL, fTyreY, true, "左前", snap != null ? snap.tyreFlKpa : Integer.valueOf(250), d);
        drawTyreCallout(c, bodyR, fTyreY, false, "右前", snap != null ? snap.tyreFrKpa : Integer.valueOf(250), d);
        drawTyreCallout(c, bodyL, rTyreY, true, "左后", snap != null ? snap.tyreRlKpa : Integer.valueOf(250), d);
        drawTyreCallout(c, bodyR, rTyreY, false, "右后", snap != null ? snap.tyreRrKpa : Integer.valueOf(250), d);

        // 5. Quiet Editorial Header: Han DM-i + semantic dot + paint swatch chip (ZERO emojis)
        float hdrY = compactMode ? 17f * d : 21f * d;
        float dotX = 14f * d;
        p.setColor(!hasLiveTelemetry ? HanDesignTokens.STATUS_WARN
            : (locked ? HanDesignTokens.STATUS_OK : HanDesignTokens.STATUS_WARN));
        c.drawCircle(dotX, hdrY - 3.5f * d, 3.2f * d, p);

        textP.setTextAlign(Paint.Align.LEFT);
        textP.setTypeface(Typeface.DEFAULT_BOLD);
        textP.setTextSize((compactMode ? 11.5f : 13f) * d);
        textP.setColor(HanDesignTokens.textPrimary(lightMode));
        String title = "汉 DM-i";
        c.drawText(title, dotX + 8f * d, hdrY, textP);
        float titleW = textP.measureText(title);

        textP.setTypeface(Typeface.DEFAULT);
        textP.setTextSize((compactMode ? 10.5f : 11.5f) * d);
        textP.setColor(HanDesignTokens.textSecondary(lightMode));
        String meta = hasLiveTelemetry
            ? ("  " + gear + " · " + (socObj != null ? socObj + "%" : "—%") + " · " + (locked ? "已落锁" : "未落锁"))
            : "  待接入车辆";
        c.drawText(meta, dotX + 8f * d + titleW, hdrY, textP);

        // Paint switcher chip with clean circular color swatch
        float chipW = 72f * d;
        float chipH = 26f * d;
        paintChipRect.set(w - chipW - 10f * d, hdrY - 17f * d, w - 10f * d, hdrY - 17f * d + chipH);
        p.setColor(HanDesignTokens.surfacePill(lightMode));
        c.drawRoundRect(paintChipRect, 13f * d, 13f * d, p);
        strokeP.setColor(HanDesignTokens.hairline(lightMode));
        strokeP.setStrokeWidth(Math.max(1f, d));
        c.drawRoundRect(paintChipRect, 13f * d, 13f * d, strokeP);

        // Color swatch dot inside pill
        p.setColor(ps.bodyHighlight);
        c.drawCircle(paintChipRect.left + 13f * d, paintChipRect.centerY(), 4.8f * d, p);
        strokeP.setColor(0x55FFFFFF);
        strokeP.setStrokeWidth(Math.max(0.8f, 0.8f * d));
        c.drawCircle(paintChipRect.left + 13f * d, paintChipRect.centerY(), 4.8f * d, strokeP);

        textP.setTextAlign(Paint.Align.LEFT);
        textP.setTypeface(Typeface.DEFAULT_BOLD);
        textP.setTextSize(10.5f * d);
        textP.setColor(HanDesignTokens.textPrimary(lightMode));
        c.drawText(ps.name, paintChipRect.left + 23f * d, paintChipRect.centerY() + 3.6f * d, textP);

        // 6. Bottom Interactive Control Chips (Full stage) or Transient Status Banner
        if (now < bannerUntilMs && transientBanner.length() > 0) {
            textP.setTextAlign(Paint.Align.CENTER);
            textP.setTypeface(Typeface.DEFAULT_BOLD);
            textP.setTextSize(11f * d);
            textP.setColor(HanDesignTokens.ACCENT_EV);
            c.drawText(transientBanner, cx, h - 12f * d, textP);
        } else if (!compactMode) {
            drawBottomControlRow(c, w, h, d, drlOn, sunroofPct > 2,
                snap != null && snap.windowState != null && snap.windowState.intValue() == BydHal.WIN_VENT, acOn);
        } else {
            textP.setTextAlign(Paint.Align.CENTER);
            textP.setTypeface(Typeface.DEFAULT);
            textP.setTextSize(10f * d);
            textP.setColor(HanDesignTokens.textMuted(lightMode));
            c.drawText("轻触车灯、天窗、车窗或座舱快捷控车", cx, h - 7f * d, textP);
        }
    }

    private void drawBottomControlRow(Canvas c, int w, int h, float d,
                                      boolean drlOn, boolean roofOpen, boolean winVent, boolean acOn) {
        String[] labels = {"日行灯", "天窗", "透气", "空调"};
        boolean[] active = {drlOn, roofOpen, winVent, acOn};
        float padH = 12f * d;
        float gap = 8f * d;
        float chipH = 32f * d;
        float y1 = h - 8f * d;
        float y0 = y1 - chipH;
        float chipW = (w - padH * 2f - gap * 3f) / 4f;
        if (chipW < 36f * d) return;

        for (int i = 0; i < 4; i++) {
            float x0 = padH + i * (chipW + gap);
            actionChipRects[i].set(x0, Math.max(0f, y0 - 8f * d), x0 + chipW, h);
            rf.set(x0, y0, x0 + chipW, y1);
            boolean on = active[i];
            p.setColor(on
                ? HanDesignTokens.accentWash(HanDesignTokens.ACCENT_PRIMARY, lightMode)
                : HanDesignTokens.surfacePill(lightMode));
            c.drawRoundRect(rf, 12f * d, 12f * d, p);
            strokeP.setColor(on
                ? HanDesignTokens.accentStroke(HanDesignTokens.ACCENT_PRIMARY, lightMode)
                : HanDesignTokens.hairline(lightMode));
            strokeP.setStrokeWidth(Math.max(1f, d));
            c.drawRoundRect(rf, 12f * d, 12f * d, strokeP);

            textP.setTextAlign(Paint.Align.CENTER);
            textP.setTypeface(Typeface.DEFAULT_BOLD);
            textP.setTextSize(10.8f * d);
            textP.setColor(on
                ? (lightMode ? HanDesignTokens.ACCENT_PRIMARY : 0xFFFFFFFF)
                : HanDesignTokens.textSecondary(lightMode));
            c.drawText(labels[i], rf.centerX(), rf.centerY() + 3.8f * d, textP);
        }
    }

    private void drawTurnGlow(Canvas c, float x, float y, float r) {
        p.setColor(0xD8EAB760);
        c.drawCircle(x, y, r, p);
    }

    private void drawDoorWing(Canvas c, float hingeX, float hingeY, float dir, float maxW, float len, float amt, float d) {
        if (amt <= 0.02f) return;
        strokeP.setColor(HanDesignTokens.STATUS_WARN);
        strokeP.setStrokeWidth(Math.max(2f, 2.2f * d));
        c.drawLine(hingeX, hingeY, hingeX + dir * maxW * amt, hingeY + len * 0.72f, strokeP);
    }

    /** Technical leader-line TPMS readout (no heavy boxed clutter). */
    private void drawTyreCallout(Canvas c, float wheelEdgeX, float cy, boolean isLeft,
                                 String posLabel, Integer kpa, float d) {
        int val = kpa != null ? kpa.intValue() : 250;
        int lv = BydHanDmiProfile.tyreAlertLevel(val);
        int dotCol = lv == 2 ? HanDesignTokens.STATUS_DANGER
            : lv == 1 ? HanDesignTokens.STATUS_WARN : HanDesignTokens.STATUS_OK;

        float margin = 10f * d;
        float lineGap = 6f * d;
        float anchorX = isLeft ? (wheelEdgeX - lineGap) : (wheelEdgeX + lineGap);
        float textX = isLeft ? Math.max(margin, wheelEdgeX - 30f * d) : Math.min(getWidth() - margin, wheelEdgeX + 30f * d);

        // Subtle technical leader line from wheel arch toward readout
        float lineEnd = isLeft ? Math.max(textX + 26f * d, anchorX - 18f * d) : Math.min(textX - 26f * d, anchorX + 18f * d);
        if ((isLeft && anchorX > lineEnd + 4f * d) || (!isLeft && lineEnd > anchorX + 4f * d)) {
            strokeP.setColor(HanDesignTokens.hairlineStrong(lightMode));
            strokeP.setStrokeWidth(Math.max(1f, 0.9f * d));
            c.drawLine(anchorX, cy, lineEnd, cy, strokeP);
            p.setColor(dotCol);
            c.drawCircle(anchorX, cy, 2.2f * d, p);
        }

        // Value text (tabular bold)
        String barTxt = kpa != null ? BydHanDmiProfile.formatBar(val) : "—";
        float alignX = isLeft ? Math.max(margin, Math.min(wheelEdgeX - 16f * d, getWidth() * 0.23f))
            : Math.min(getWidth() - margin, Math.max(wheelEdgeX + 16f * d, getWidth() * 0.77f));
        textP.setTextAlign(isLeft ? Paint.Align.RIGHT : Paint.Align.LEFT);
        textP.setTypeface(Typeface.DEFAULT_BOLD);
        textP.setTextSize((compactMode ? 12.5f : 14f) * d);
        textP.setColor(lv == 0 ? HanDesignTokens.textPrimary(lightMode) : dotCol);
        c.drawText(barTxt, alignX, cy + 2f * d, textP);

        // Quiet label + unit below
        textP.setTypeface(Typeface.DEFAULT);
        textP.setTextSize((compactMode ? 9.0f : 9.8f) * d);
        textP.setColor(HanDesignTokens.textMuted(lightMode));
        c.drawText(posLabel + " · bar", alignX, cy + 14.5f * d, textP);
    }
}
