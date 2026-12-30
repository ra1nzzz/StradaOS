package com.stradaos.launcher;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.Build;
import android.os.SystemClock;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;

/**
 * DeepSeek 鲸鱼娘（大肥鱼）60fps 分层矢量 Canvas 视图。
 * 规范化 400×440 画板适配横竖屏与任意卡片尺寸；兼容 minSdk 16（API 16-17 自动启用软件层保障 clipPath）。
 * 零 lambda、零每帧对象分配风暴。
 */
public class WhaleGirlAvatarView extends View {

    public interface OnAvatarInteractionListener {
        void onAvatarTapped(String bubbleText);
    }

    private static final float ART_W = 400f;
    private static final float ART_H = 440f;

    // 规范配色（DeepSeek 鲸鱼娘深海蓝 + 暖桃肌 + 宝石蓝金饰）
    private static final int COL_BG_TOP = 0xFF071636;
    private static final int COL_BG_MID = 0xFF0E2B63;
    private static final int COL_BG_BOT = 0xFF050E24;

    private static final int COL_HAIR_DARK = 0xFF11275C;
    private static final int COL_HAIR_MID = 0xFF2C5CE6;
    private static final int COL_HAIR_LIGHT = 0xFF72C9FF;
    private static final int COL_HAIR_HIGHLIGHT = 0xFF9BE8FF;
    private static final int COL_OUTLINE = 0xFF0A1940;

    private static final int COL_TAIL_TOP = 0xFF183B8C;
    private static final int COL_TAIL_MID = 0xFF2D65DB;
    private static final int COL_TAIL_UNDER = 0xFFB8D4FF;

    private static final int COL_SKIN = 0xFFFFE9DE;
    private static final int COL_SKIN_SHADOW = 0xFFE8B9AC;
    private static final int COL_SKIN_LINE = 0xFF8C5B57;
    private static final int COL_BLUSH = 0xFFFF94B2;

    private static final int COL_SCLERA = 0xFFF5F9FF;
    private static final int COL_LIMBAL = 0xFF0F235E;
    private static final int COL_IRIS_TOP = 0xFF15368A;
    private static final int COL_IRIS_MID = 0xFF346BFF;
    private static final int COL_IRIS_BOT = 0xFF7CE0FF;
    private static final int COL_PUPIL = 0xFF0B1B47;

    private static final int COL_BODICE = 0xFF162F6B;
    private static final int COL_BODICE_HI = 0xFF274FA6;
    private static final int COL_WHITE = 0xFFF7FAFF;
    private static final int COL_WHITE_SHADE = 0xFFCDE0FF;
    private static final int COL_GOLD = 0xFFF6D365;
    private static final int COL_GOLD_SPARK = 0xFFF3CE6E;
    private static final int COL_GEM = 0xFF3B82F6;

    // 12 颗背景上升气泡的固定种子参数：{x, phase, speed, radius, alpha}
    private static final float[][] BUBBLES = {
        {42f, 0.05f, 0.08f, 6.0f, 0.22f},
        {86f, 0.42f, 0.11f, 4.2f, 0.18f},
        {118f, 0.78f, 0.07f, 8.0f, 0.16f},
        {154f, 0.21f, 0.10f, 3.6f, 0.20f},
        {248f, 0.63f, 0.09f, 5.2f, 0.22f},
        {286f, 0.14f, 0.12f, 7.2f, 0.17f},
        {324f, 0.88f, 0.07f, 4.8f, 0.24f},
        {362f, 0.50f, 0.10f, 6.5f, 0.18f},
        {64f, 0.66f, 0.06f, 3.4f, 0.16f},
        {346f, 0.29f, 0.08f, 3.8f, 0.19f},
        {192f, 0.91f, 0.09f, 4.4f, 0.14f},
        {305f, 0.37f, 0.06f, 5.8f, 0.15f}
    };

    private final WhaleAvatarEngine engine = new WhaleAvatarEngine();
    private OnAvatarInteractionListener interactionListener;
    private int ambientAccent = 0xFF3B82F6;
    private boolean animating = false;
    private long lastTickUptimeMs = 0L;

    // 预分配绘制对象（零 GC 风暴）
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path tmpPath = new Path();
    private final Path clipPath = new Path();
    private final RectF tmpRect = new RectF();
    private final RectF bgRect = new RectF();

    private Shader bgShader;
    private Shader backHairShader;
    private Shader frontHairShader;
    private Shader tailShader;
    private Shader irisShader;
    private Shader gemShader;
    private Shader haloShader;
    private int shaderAccent = -1;
    private int lastW = -1;
    private int lastH = -1;
    private float inkWidth = 2.2f;

    public WhaleGirlAvatarView(Context context) {
        super(context);
        init();
    }

    public WhaleGirlAvatarView(Context context, AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    public WhaleGirlAvatarView(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        init();
    }

    private void init() {
        fillPaint.setStyle(Paint.Style.FILL);
        strokePaint.setStyle(Paint.Style.STROKE);
        strokePaint.setStrokeCap(Paint.Cap.ROUND);
        strokePaint.setStrokeJoin(Paint.Join.ROUND);
        textPaint.setTextAlign(Paint.Align.CENTER);
        textPaint.setTypeface(Typeface.DEFAULT_BOLD);
        ensureShaders();
    }

    private void ensureShaders() {
        if (backHairShader == null) {
            backHairShader = new LinearGradient(
                200f, 90f, 200f, 430f,
                new int[]{COL_HAIR_DARK, COL_HAIR_MID, COL_HAIR_LIGHT},
                new float[]{0.0f, 0.58f, 1.0f},
                Shader.TileMode.CLAMP
            );
            frontHairShader = new LinearGradient(
                200f, 98f, 200f, 250f,
                new int[]{COL_HAIR_DARK, COL_HAIR_MID, 0xFF56ADFF},
                new float[]{0.0f, 0.62f, 1.0f},
                Shader.TileMode.CLAMP
            );
            tailShader = new LinearGradient(
                215f, 360f, 345f, 230f,
                new int[]{COL_TAIL_TOP, COL_TAIL_MID, COL_HAIR_LIGHT},
                new float[]{0.0f, 0.68f, 1.0f},
                Shader.TileMode.CLAMP
            );
            irisShader = new LinearGradient(
                0f, -18f, 0f, 18f,
                new int[]{COL_IRIS_TOP, COL_IRIS_MID, COL_IRIS_BOT},
                new float[]{0.0f, 0.56f, 1.0f},
                Shader.TileMode.CLAMP
            );
            gemShader = new LinearGradient(
                194f, 266f, 206f, 286f,
                new int[]{0xFF9CE6FF, COL_GEM, 0xFF1A3A9C},
                new float[]{0.0f, 0.45f, 1.0f},
                Shader.TileMode.CLAMP
            );
        }
        if (bgShader == null || shaderAccent != ambientAccent) {
            shaderAccent = ambientAccent;
            bgShader = new RadialGradient(
                200f, 185f, 275f,
                new int[]{blendAlpha(ambientAccent, 0x55), COL_BG_MID, COL_BG_TOP, COL_BG_BOT},
                new float[]{0.0f, 0.34f, 0.72f, 1.0f},
                Shader.TileMode.CLAMP
            );
            haloShader = new RadialGradient(
                200f, 188f, 145f,
                new int[]{blendAlpha(ambientAccent, 0x66), blendAlpha(COL_HAIR_LIGHT, 0x26), 0x00000000},
                new float[]{0.0f, 0.52f, 1.0f},
                Shader.TileMode.CLAMP
            );
        }
    }

    // ───────────────────────── 对外公开 API ─────────────────────────

    public WhaleAvatarEngine getEngine() {
        return engine;
    }

    public void setState(WhaleAvatarEngine.AvatarState s) {
        engine.setState(s);
        ensureAnimationRunning();
    }

    public void setExpression(WhaleAvatarEngine.ExpressionKind e, float intensity) {
        engine.setBackendExpression(e, intensity, System.currentTimeMillis());
        ensureAnimationRunning();
    }

    public void feedPcm16(byte[] pcm, int len) {
        engine.feedPcm16(pcm, len);
    }

    public void feedMicEnergy(float rms) {
        engine.feedMicEnergy(rms);
    }

    public void setSyntheticSpeaking(boolean on) {
        engine.feedSyntheticSpeech(on, 0.016f);
        ensureAnimationRunning();
    }

    public void scheduleSpeechText(String text) {
        engine.scheduleSpeechText(text, System.currentTimeMillis());
        ensureAnimationRunning();
    }

    public void setVehicleSpeedKmh(float kmh) {
        engine.setVehicleSpeedKmh(kmh);
    }

    public void setAmbientAccent(int color) {
        if (this.ambientAccent != color) {
            this.ambientAccent = color;
            ensureShaders();
            invalidateSelfCompat();
        }
    }

    public void setOnAvatarInteractionListener(OnAvatarInteractionListener l) {
        this.interactionListener = l;
    }

    // ───────────────────────── 生命周期与 60fps 驱动 ─────────────────────────

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (Build.VERSION.SDK_INT < 18) {
            setLayerType(LAYER_TYPE_SOFTWARE, null);
        }
        lastTickUptimeMs = SystemClock.uptimeMillis();
        ensureAnimationRunning();
    }

    @Override
    protected void onDetachedFromWindow() {
        animating = false;
        super.onDetachedFromWindow();
    }

    @Override
    protected void onVisibilityChanged(View changedView, int visibility) {
        super.onVisibilityChanged(changedView, visibility);
        if (visibility == VISIBLE && getWindowVisibility() == VISIBLE) {
            lastTickUptimeMs = SystemClock.uptimeMillis();
            ensureAnimationRunning();
        } else {
            animating = false;
        }
    }

    @Override
    protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        if (visibility == VISIBLE && getVisibility() == VISIBLE) {
            lastTickUptimeMs = SystemClock.uptimeMillis();
            ensureAnimationRunning();
        } else {
            animating = false;
        }
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        lastW = w;
        lastH = h;
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
            return true;
        }
        if (event.getActionMasked() == MotionEvent.ACTION_UP) {
            float w = Math.max(1f, getWidth());
            float h = Math.max(1f, getHeight());
            float nx = Math.max(0f, Math.min(1f, event.getX() / w));
            float ny = Math.max(0f, Math.min(1f, event.getY() / h));
            String bubble = engine.onUserTap(nx, ny, System.currentTimeMillis());
            if (interactionListener != null) {
                interactionListener.onAvatarTapped(bubble);
            }
            ensureAnimationRunning();
            return true;
        }
        return super.onTouchEvent(event);
    }

    private void ensureAnimationRunning() {
        if (getVisibility() == VISIBLE && getWindowVisibility() == VISIBLE) {
            animating = true;
            invalidateSelfCompat();
        }
    }

    private void invalidateSelfCompat() {
        if (Build.VERSION.SDK_INT >= 16) {
            postInvalidateOnAnimation();
        } else {
            invalidate();
        }
    }

    // ───────────────────────── 主渲染管线 ─────────────────────────

    @Override
    protected void onDraw(Canvas c) {
        super.onDraw(c);
        int w = lastW > 0 ? lastW : getWidth();
        int h = lastH > 0 ? lastH : getHeight();
        if (w <= 0 || h <= 0) return;

        ensureShaders();

        long nowUp = SystemClock.uptimeMillis();
        float dt = lastTickUptimeMs > 0L ? (nowUp - lastTickUptimeMs) / 1000f : 0.016f;
        lastTickUptimeMs = nowUp;
        if (dt < 0.0f || dt > 0.1f) dt = 0.016f;

        WhaleAvatarEngine.FrameState fs = engine.update(dt, System.currentTimeMillis());

        float scale = Math.min(w / ART_W, h / ART_H);
        float offsetX = (w - ART_W * scale) * 0.5f;
        float offsetY = (h - ART_H * scale) * 0.5f;
        float dp = getResources().getDisplayMetrics() != null ? getResources().getDisplayMetrics().density : 1f;
        if (dp <= 0f) dp = 1f;
        float unit = Math.min(w, h);
        float inkPx = Math.max(1.5f * dp, Math.min(2.8f * dp, unit * 0.014f));
        inkWidth = inkPx / Math.max(0.05f, scale);

        // 圆角深海背景铺满整个视图
        float bgRadius = Math.min(w, h) * 0.065f;
        bgRect.set(0f, 0f, w, h);
        clipPath.reset();
        clipPath.addRoundRect(bgRect, bgRadius, bgRadius, Path.Direction.CW);

        int rootSave = c.save();
        try {
            c.clipPath(clipPath);
        } catch (Throwable ignored) { }

        // 背景与极光渐变
        c.save();
        c.translate(offsetX, offsetY);
        c.scale(scale, scale);

        drawBackdropAndBubbles(c, fs);

        // 呼吸缩放与发声前吸气肩胸轻抬（以底部中心为支点）
        c.save();
        c.translate(0f, -fs.inhaleLift * 3.8f);
        c.scale(1.0f + (fs.breathScale - 1.0f) * 0.45f, fs.breathScale, 200f, 420f);

        drawBackHair(c, fs);
        drawWhaleTail(c, fs);
        drawMaidOutfit(c, fs);
        drawHeadGroup(c, fs);
        drawStateEffects(c, fs);

        c.restore();

        drawStatePill(c, fs);
        drawBubbleIfAny(c, fs);

        c.restore();

        // 细微玻璃描边
        strokePaint.setShader(null);
        strokePaint.setColor(0x28A6D8FF);
        strokePaint.setStrokeWidth(Math.max(1f, scale * 1.6f));
        tmpRect.set(1f, 1f, w - 1f, h - 1f);
        c.drawRoundRect(tmpRect, bgRadius, bgRadius, strokePaint);

        c.restoreToCount(rootSave);

        if (animating && getVisibility() == VISIBLE && getWindowVisibility() == VISIBLE) {
            invalidateSelfCompat();
        }
    }

    // ───────────────────────── 图层 1：深海极光、气泡与声浪光环 ─────────────────────────

    private void drawBackdropAndBubbles(Canvas c, WhaleAvatarEngine.FrameState fs) {
        fillPaint.setShader(bgShader);
        fillPaint.setColor(0xFFFFFFFF);
        c.drawRect(-120f, -120f, ART_W + 120f, ART_H + 120f, fillPaint);

        // 柔和深海极光椭圆
        float shift = (float) Math.sin(fs.timeSec * 0.35) * 18f;
        fillPaint.setShader(null);
        fillPaint.setColor(blendAlpha(COL_HAIR_LIGHT, 0x1A));
        tmpRect.set(30f + shift, 35f, 310f + shift, 195f);
        c.drawOval(tmpRect, fillPaint);

        fillPaint.setColor(blendAlpha(ambientAccent, 0x22));
        tmpRect.set(95f - shift, 110f, 375f - shift, 285f);
        c.drawOval(tmpRect, fillPaint);

        // 声浪脉动光环
        float haloScale = 0.92f + fs.auraPulse * 0.08f + fs.voiceEnergy * 0.24f;
        c.save();
        c.scale(haloScale, haloScale, 200f, 188f);
        fillPaint.setShader(haloShader);
        c.drawCircle(200f, 188f, 145f, fillPaint);
        c.restore();

        // 细环语音涟漪
        strokePaint.setShader(null);
        int ringColor = fs.state == WhaleAvatarEngine.AvatarState.ERROR ? 0xFFFF6B6B
            : fs.state == WhaleAvatarEngine.AvatarState.WAITING ? 0xFFFFC154
            : fs.state == WhaleAvatarEngine.AvatarState.SUCCESS ? COL_GOLD_SPARK
            : COL_HAIR_LIGHT;
        float ringR = 110f + fs.auraPulse * 12f + fs.voiceEnergy * 28f;
        int ringAlpha = Math.min(220, Math.round(42f + fs.voiceEnergy * 135f + fs.auraPulse * 28f));
        strokePaint.setColor(blendAlpha(ringColor, ringAlpha));
        strokePaint.setStrokeWidth(2.2f + fs.voiceEnergy * 2.8f);
        c.drawCircle(200f, 188f, ringR, strokePaint);

        // 上升半透明水泡
        for (int i = 0; i < BUBBLES.length; i++) {
            float[] b = BUBBLES[i];
            float prog = (b[1] + fs.timeSec * b[2]) % 1.0f;
            float by = ART_H - prog * (ART_H + 30f);
            float bx = b[0] + (float) Math.sin(fs.timeSec * 1.1 + i * 1.7) * 6f;
            float br = b[3];
            int a = Math.round(b[4] * 255f * (1f - Math.abs(prog - 0.5f) * 0.8f));

            fillPaint.setShader(null);
            fillPaint.setColor(blendAlpha(0xFFBCE6FF, a / 2));
            c.drawCircle(bx, by, br, fillPaint);

            strokePaint.setColor(blendAlpha(0xFFE0F5FF, a));
            strokePaint.setStrokeWidth(1.1f);
            c.drawCircle(bx, by, br, strokePaint);

            fillPaint.setColor(blendAlpha(0xFFFFFFFF, Math.min(220, a + 40)));
            c.drawCircle(bx - br * 0.34f, by - br * 0.34f, br * 0.24f, fillPaint);
        }
    }

    // ───────────────────────── 图层 2：后层波浪长发 ─────────────────────────

    private void drawBackHair(Canvas c, WhaleAvatarEngine.FrameState fs) {
        float rootSway = fs.hairSway * 10f;
        float tipSway = fs.hairTipSway * 22f;
        c.save();
        c.rotate(fs.headRoll * 2.2f, 200f, 180f);

        tmpPath.reset();
        tmpPath.moveTo(118f, 165f);
        tmpPath.cubicTo(94f, 210f, 80f + rootSway * 0.6f, 295f, 92f + tipSway * 0.95f, 388f);
        tmpPath.quadTo(106f + tipSway, 405f, 128f + tipSway * 0.85f, 376f);
        tmpPath.quadTo(140f + tipSway * 0.72f, 412f, 168f + tipSway * 0.55f, 404f);
        tmpPath.quadTo(196f + tipSway * 0.45f, 422f, 224f + tipSway * 0.45f, 404f);
        tmpPath.quadTo(252f + tipSway * 0.65f, 414f, 268f + tipSway * 0.85f, 378f);
        tmpPath.quadTo(292f + tipSway, 406f, 306f + tipSway * 0.95f, 386f);
        tmpPath.cubicTo(318f + rootSway * 0.6f, 295f, 306f, 210f, 282f, 165f);
        tmpPath.cubicTo(266f, 96f, 134f, 96f, 118f, 165f);
        tmpPath.close();

        fillPaint.setShader(backHairShader);
        c.drawPath(tmpPath, fillPaint);

        // 柔和发尾冰蓝挑染光泽
        fillPaint.setShader(null);
        fillPaint.setColor(0x368EE2FF);
        tmpRect.set(96f + tipSway * 0.7f, 315f, 145f + tipSway * 0.7f, 392f);
        c.drawOval(tmpRect, fillPaint);
        tmpRect.set(254f + tipSway * 0.7f, 315f, 302f + tipSway * 0.7f, 392f);
        c.drawOval(tmpRect, fillPaint);

        strokePaint.setColor(COL_OUTLINE);
        strokePaint.setStrokeWidth(inkWidth);
        c.drawPath(tmpPath, strokePaint);
        c.restore();
    }

    // ───────────────────────── 图层 3：大鲸鱼尾（双叶尾鳍） ─────────────────────────

    private void drawWhaleTail(Canvas c, WhaleAvatarEngine.FrameState fs) {
        c.save();
        // 第一级：尾根随动旋转
        c.rotate(fs.tailWag * 12f, 224f, 355f);
        // 第二级：尾叶梢部相对滞后摆动偏移
        float flukeLag = (fs.tailTipWag - fs.tailWag) * 26f;

        // 主体尾干 + 右侧上扬双叶尾鳍
        tmpPath.reset();
        tmpPath.moveTo(222f, 354f);
        tmpPath.cubicTo(270f, 368f, 326f, 336f, 330f + flukeLag * 0.45f, 272f);
        // 右上尾叶
        tmpPath.cubicTo(352f + flukeLag * 0.7f, 266f, 374f + flukeLag, 240f - flukeLag * 0.2f, 366f + flukeLag, 218f - flukeLag * 0.25f);
        tmpPath.cubicTo(346f + flukeLag * 0.85f, 218f, 330f + flukeLag * 0.55f, 232f, 320f + flukeLag * 0.5f, 252f);
        // 尾鳍中间凹口 + 左上尾叶
        tmpPath.cubicTo(306f + flukeLag * 0.55f, 230f, 282f + flukeLag * 0.8f, 222f + flukeLag * 0.15f, 268f + flukeLag * 0.9f, 232f + flukeLag * 0.2f);
        tmpPath.cubicTo(266f + flukeLag * 0.7f, 250f, 284f + flukeLag * 0.4f, 270f, 306f + flukeLag * 0.35f, 274f);
        // 尾干上沿回到腰际
        tmpPath.cubicTo(300f + flukeLag * 0.18f, 314f, 268f, 332f, 224f, 322f);
        tmpPath.close();

        fillPaint.setShader(tailShader);
        c.drawPath(tmpPath, fillPaint);

        // 浅薰衣草蓝腹部内侧反光条（经典鲸鱼娘配色 #B8D4FF）
        tmpPath.reset();
        tmpPath.moveTo(228f, 344f);
        tmpPath.cubicTo(272f, 355f, 316f + flukeLag * 0.25f, 326f, 322f + flukeLag * 0.42f, 272f);
        tmpPath.cubicTo(312f + flukeLag * 0.38f, 274f, 306f + flukeLag * 0.35f, 276f, 304f + flukeLag * 0.35f, 278f);
        tmpPath.cubicTo(298f + flukeLag * 0.18f, 318f, 266f, 337f, 226f, 330f);
        tmpPath.close();
        fillPaint.setShader(null);
        fillPaint.setColor(COL_TAIL_UNDER);
        c.drawPath(tmpPath, fillPaint);

        // 尾鳍高光弧
        strokePaint.setColor(0x99A6EEFF);
        strokePaint.setStrokeWidth(inkWidth);
        tmpPath.reset();
        tmpPath.moveTo(327f + flukeLag * 0.55f, 256f);
        tmpPath.quadTo(344f + flukeLag * 0.8f, 235f, 356f + flukeLag * 0.95f, 226f - flukeLag * 0.2f);
        c.drawPath(tmpPath, strokePaint);
        tmpPath.reset();
        tmpPath.moveTo(304f + flukeLag * 0.45f, 262f);
        tmpPath.quadTo(286f + flukeLag * 0.65f, 248f, 277f + flukeLag * 0.85f, 237f + flukeLag * 0.15f);
        c.drawPath(tmpPath, strokePaint);

        // 完整轮廓描边
        tmpPath.reset();
        tmpPath.moveTo(222f, 354f);
        tmpPath.cubicTo(270f, 368f, 326f, 336f, 330f + flukeLag * 0.45f, 272f);
        tmpPath.cubicTo(352f + flukeLag * 0.7f, 266f, 374f + flukeLag, 240f - flukeLag * 0.2f, 366f + flukeLag, 218f - flukeLag * 0.25f);
        tmpPath.cubicTo(346f + flukeLag * 0.85f, 218f, 330f + flukeLag * 0.55f, 232f, 320f + flukeLag * 0.5f, 252f);
        tmpPath.cubicTo(306f + flukeLag * 0.55f, 230f, 282f + flukeLag * 0.8f, 222f + flukeLag * 0.15f, 268f + flukeLag * 0.9f, 232f + flukeLag * 0.2f);
        tmpPath.cubicTo(266f + flukeLag * 0.7f, 250f, 284f + flukeLag * 0.4f, 270f, 306f + flukeLag * 0.35f, 274f);
        tmpPath.cubicTo(300f + flukeLag * 0.18f, 314f, 268f, 332f, 224f, 322f);
        tmpPath.close();
        strokePaint.setColor(COL_OUTLINE);
        strokePaint.setStrokeWidth(inkWidth);
        c.drawPath(tmpPath, strokePaint);

        c.restore();
    }

    // ───────────────────────── 图层 4：女仆领航员服饰 + 蓝宝石颈结 ─────────────────────────

    private void drawMaidOutfit(Canvas c, WhaleAvatarEngine.FrameState fs) {
        // 颈部
        fillPaint.setShader(null);
        fillPaint.setColor(COL_SKIN);
        tmpRect.set(184f, 230f, 216f, 272f);
        c.drawRect(tmpRect, fillPaint);

        // 下巴投影
        fillPaint.setColor(COL_SKIN_SHADOW);
        tmpPath.reset();
        tmpPath.moveTo(184f, 238f);
        tmpPath.quadTo(200f, 256f, 216f, 238f);
        tmpPath.lineTo(216f, 256f);
        tmpPath.quadTo(200f, 266f, 184f, 256f);
        tmpPath.close();
        c.drawPath(tmpPath, fillPaint);

        // 白色泡泡袖与双肩衬衣
        tmpPath.reset();
        tmpPath.moveTo(132f, 278f);
        tmpPath.quadTo(112f, 304f, 108f, 368f);
        tmpPath.lineTo(136f, 412f);
        tmpPath.lineTo(264f, 412f);
        tmpPath.lineTo(292f, 368f);
        tmpPath.quadTo(288f, 304f, 268f, 278f);
        tmpPath.quadTo(240f, 254f, 200f, 254f);
        tmpPath.quadTo(160f, 254f, 132f, 278f);
        tmpPath.close();
        fillPaint.setColor(COL_WHITE);
        c.drawPath(tmpPath, fillPaint);

        // 袖口褶皱阴影
        fillPaint.setColor(COL_WHITE_SHADE);
        tmpPath.reset();
        tmpPath.moveTo(114f, 338f);
        tmpPath.quadTo(126f, 344f, 134f, 364f);
        tmpPath.lineTo(122f, 386f);
        tmpPath.close();
        c.drawPath(tmpPath, fillPaint);
        tmpPath.reset();
        tmpPath.moveTo(286f, 338f);
        tmpPath.quadTo(274f, 344f, 266f, 364f);
        tmpPath.lineTo(278f, 386f);
        tmpPath.close();
        c.drawPath(tmpPath, fillPaint);

        strokePaint.setColor(COL_OUTLINE);
        strokePaint.setStrokeWidth(inkWidth);
        tmpPath.reset();
        tmpPath.moveTo(132f, 278f);
        tmpPath.quadTo(112f, 304f, 108f, 368f);
        tmpPath.lineTo(136f, 412f);
        tmpPath.lineTo(264f, 412f);
        tmpPath.lineTo(292f, 368f);
        tmpPath.quadTo(288f, 304f, 268f, 278f);
        tmpPath.quadTo(240f, 254f, 200f, 254f);
        tmpPath.quadTo(160f, 254f, 132f, 278f);
        tmpPath.close();
        c.drawPath(tmpPath, strokePaint);

        // 深蓝胸衣裙身 (#162F6B)
        tmpPath.reset();
        tmpPath.moveTo(148f, 274f);
        tmpPath.quadTo(174f, 294f, 200f, 282f);
        tmpPath.quadTo(226f, 294f, 252f, 274f);
        tmpPath.lineTo(268f, 412f);
        tmpPath.lineTo(132f, 412f);
        tmpPath.close();
        fillPaint.setColor(COL_BODICE);
        c.drawPath(tmpPath, fillPaint);

        // 胸衣高光面板
        fillPaint.setColor(COL_BODICE_HI);
        tmpPath.reset();
        tmpPath.moveTo(164f, 296f);
        tmpPath.lineTo(236f, 296f);
        tmpPath.lineTo(244f, 355f);
        tmpPath.lineTo(156f, 355f);
        tmpPath.close();
        c.drawPath(tmpPath, fillPaint);

        // 白色蕾丝荷叶边围裙胸前片
        fillPaint.setColor(COL_WHITE);
        tmpPath.reset();
        tmpPath.moveTo(160f, 336f);
        tmpPath.lineTo(240f, 336f);
        tmpPath.lineTo(256f, 412f);
        tmpPath.lineTo(144f, 412f);
        tmpPath.close();
        c.drawPath(tmpPath, fillPaint);

        // 荷叶边波浪装饰
        for (int i = 0; i < 6; i++) {
            float rx = 148f + i * 20.8f;
            fillPaint.setColor(COL_WHITE);
            c.drawCircle(rx, 336f, 8.5f, fillPaint);
            strokePaint.setColor(COL_WHITE_SHADE);
            strokePaint.setStrokeWidth(1.5f);
            c.drawCircle(rx, 336f, 8.5f, strokePaint);
        }

        // 白色翻领
        fillPaint.setColor(COL_WHITE);
        tmpPath.reset();
        tmpPath.moveTo(176f, 255f);
        tmpPath.lineTo(200f, 280f);
        tmpPath.lineTo(152f, 286f);
        tmpPath.quadTo(158f, 264f, 176f, 255f);
        tmpPath.close();
        c.drawPath(tmpPath, fillPaint);
        tmpPath.reset();
        tmpPath.moveTo(224f, 255f);
        tmpPath.lineTo(200f, 280f);
        tmpPath.lineTo(248f, 286f);
        tmpPath.quadTo(242f, 264f, 224f, 255f);
        tmpPath.close();
        c.drawPath(tmpPath, fillPaint);

        // 小金色四芒星点缀 (#F3CE6E)
        drawFourPointStar(c, 168f, 314f, 5.8f, COL_GOLD_SPARK);
        drawFourPointStar(c, 232f, 314f, 5.8f, COL_GOLD_SPARK);
        drawFourPointStar(c, 200f, 368f, 4.6f, COL_GOLD_SPARK);

        // 金色边缘细线
        strokePaint.setColor(COL_GOLD);
        strokePaint.setStrokeWidth(1.5f);
        c.drawLine(152f, 286f, 198f, 280f, strokePaint);
        c.drawLine(248f, 286f, 202f, 280f, strokePaint);

        // 深蓝领结（随呼吸轻轻起伏）
        float bowSway = (fs.breathScale - 1.0f) * 18f;
        // 飘带
        fillPaint.setColor(0xFF1A3D94);
        tmpPath.reset();
        tmpPath.moveTo(194f, 280f);
        tmpPath.lineTo(176f - bowSway, 322f);
        tmpPath.lineTo(190f - bowSway, 316f);
        tmpPath.lineTo(198f, 286f);
        tmpPath.close();
        c.drawPath(tmpPath, fillPaint);
        tmpPath.reset();
        tmpPath.moveTo(206f, 280f);
        tmpPath.lineTo(224f + bowSway, 322f);
        tmpPath.lineTo(210f + bowSway, 316f);
        tmpPath.lineTo(202f, 286f);
        tmpPath.close();
        c.drawPath(tmpPath, fillPaint);

        // 左翼蝴蝶结
        tmpPath.reset();
        tmpPath.moveTo(196f, 276f);
        tmpPath.cubicTo(172f, 260f, 152f, 272f, 156f, 290f);
        tmpPath.cubicTo(164f, 298f, 184f, 294f, 196f, 282f);
        tmpPath.close();
        c.drawPath(tmpPath, fillPaint);
        strokePaint.setColor(COL_OUTLINE);
        strokePaint.setStrokeWidth(2.0f);
        c.drawPath(tmpPath, strokePaint);

        // 右翼蝴蝶结
        tmpPath.reset();
        tmpPath.moveTo(204f, 276f);
        tmpPath.cubicTo(228f, 260f, 248f, 272f, 244f, 290f);
        tmpPath.cubicTo(236f, 298f, 216f, 294f, 204f, 282f);
        tmpPath.close();
        fillPaint.setColor(0xFF1A3D94);
        c.drawPath(tmpPath, fillPaint);
        c.drawPath(tmpPath, strokePaint);

        // 金边蓝宝石领结胸针
        fillPaint.setColor(COL_GOLD);
        tmpRect.set(190f, 264f, 210f, 289f);
        c.drawOval(tmpRect, fillPaint);
        fillPaint.setShader(gemShader);
        tmpRect.set(193.5f, 267.5f, 206.5f, 285.5f);
        c.drawOval(tmpRect, fillPaint);
        fillPaint.setShader(null);
        fillPaint.setColor(0xCCFFFFFF);
        c.drawCircle(197.5f, 273f, 2.2f, fillPaint);
        strokePaint.setColor(COL_OUTLINE);
        strokePaint.setStrokeWidth(1.5f);
        tmpRect.set(190f, 264f, 210f, 289f);
        c.drawOval(tmpRect, strokePaint);
    }

    // ───────────────────────── 图层 5：头部、五官、前发与呆毛 ─────────────────────────

    private void drawHeadGroup(Canvas c, WhaleAvatarEngine.FrameState fs) {
        c.save();
        c.translate(fs.headYaw * 5.2f, fs.headPitch * 4.5f);
        c.rotate(fs.headRoll * 4.8f, 200f, 242f);

        // 小耳朵
        fillPaint.setShader(null);
        fillPaint.setColor(COL_SKIN);
        tmpRect.set(134f, 180f, 152f, 208f);
        c.drawOval(tmpRect, fillPaint);
        tmpRect.set(248f, 180f, 266f, 208f);
        c.drawOval(tmpRect, fillPaint);
        fillPaint.setColor(COL_SKIN_SHADOW);
        tmpRect.set(139f, 187f, 148f, 201f);
        c.drawOval(tmpRect, fillPaint);
        tmpRect.set(252f, 187f, 261f, 201f);
        c.drawOval(tmpRect, fillPaint);

        // 圆润微嘟脸型（anime-pilot 比例：眼线约 38% 高度处）
        tmpPath.reset();
        tmpPath.moveTo(142f, 174f);
        tmpPath.cubicTo(142f, 128f, 258f, 128f, 258f, 174f);
        tmpPath.cubicTo(260f, 214f, 240f, 238f, 200f, 246f);
        tmpPath.cubicTo(160f, 238f, 140f, 214f, 142f, 174f);
        tmpPath.close();

        fillPaint.setColor(COL_SKIN);
        c.drawPath(tmpPath, fillPaint);

        // 刘海投影色块 (#E8B9AC)
        fillPaint.setColor(blendAlpha(COL_SKIN_SHADOW, 0x99));
        tmpPath.reset();
        tmpPath.moveTo(143f, 168f);
        tmpPath.cubicTo(146f, 128f, 254f, 128f, 257f, 168f);
        tmpPath.quadTo(234f, 176f, 218f, 162f);
        tmpPath.quadTo(200f, 184f, 184f, 164f);
        tmpPath.quadTo(164f, 178f, 143f, 168f);
        tmpPath.close();
        c.drawPath(tmpPath, fillPaint);

        // 动态害羞腮红 (#FF94B2)
        int blushAlpha = Math.round(fs.blush * 165f);
        if (blushAlpha > 4) {
            fillPaint.setColor(blendAlpha(COL_BLUSH, blushAlpha));
            tmpRect.set(149f, 201f, 177f, 216f);
            c.drawOval(tmpRect, fillPaint);
            tmpRect.set(223f, 201f, 251f, 216f);
            c.drawOval(tmpRect, fillPaint);
            if (fs.blush > 0.55f) {
                strokePaint.setColor(blendAlpha(0xFFFF6D96, Math.round((fs.blush - 0.35f) * 240f)));
                strokePaint.setStrokeWidth(1.5f);
                c.drawLine(157f, 211f, 160f, 205f, strokePaint);
                c.drawLine(163f, 212f, 166f, 206f, strokePaint);
                c.drawLine(169f, 211f, 172f, 205f, strokePaint);
                c.drawLine(230f, 211f, 233f, 205f, strokePaint);
                c.drawLine(236f, 212f, 239f, 206f, strokePaint);
                c.drawLine(242f, 211f, 245f, 205f, strokePaint);
            }
        }

        // 温柔棕色脸部外轮廓
        tmpPath.reset();
        tmpPath.moveTo(142f, 174f);
        tmpPath.cubicTo(142f, 128f, 258f, 128f, 258f, 174f);
        tmpPath.cubicTo(260f, 214f, 240f, 238f, 200f, 246f);
        tmpPath.cubicTo(160f, 238f, 140f, 214f, 142f, 174f);
        tmpPath.close();
        strokePaint.setColor(COL_SKIN_LINE);
        strokePaint.setStrokeWidth(inkWidth);
        c.drawPath(tmpPath, strokePaint);

        // 双眼
        drawAnimeEye(c, 172f, 189f, true, fs);
        drawAnimeEye(c, 228f, 189f, false, fs);

        // 小巧鼻影点
        fillPaint.setColor(0xB8D89A8E);
        tmpRect.set(198.4f, 206f, 201.6f, 209.2f);
        c.drawOval(tmpRect, fillPaint);

        // 动态嘴巴
        drawMouth(c, fs);

        // 眉毛（略高于睫毛，微压刘海下层以保证可读性）
        drawBrow(c, 171f, 164f, true, fs);
        drawBrow(c, 229f, 164f, false, fs);

        // 前发刘海 + 两侧内扣鬓发 + 发环青光
        drawFrontHairAndBangs(c, fs);

        // 白色蕾丝女仆发带
        drawMaidHeadband(c);

        // 弹簧呆毛
        drawAhoge(c, fs);

        c.restore();
    }

    private void drawAnimeEye(Canvas c, float cx, float cy, boolean isLeft, WhaleAvatarEngine.FrameState fs) {
        float openRatio = Math.max(0.0f, 1.0f - fs.blinkClose);
        float rx = 16.5f;
        float ry = (19.0f * (1.0f + fs.eyeWide * 0.65f));
        float dir = isLeft ? 1.0f : -1.0f;

        if (openRatio < 0.22f) {
            // 闭合笑眼/眨眼睫毛弧
            strokePaint.setColor(COL_OUTLINE);
            strokePaint.setStrokeWidth(3.4f);
            tmpPath.reset();
            tmpPath.moveTo(cx - rx * 0.95f, cy + 2f);
            tmpPath.quadTo(cx, cy + (fs.smile > 0.6f ? -6f : 7f), cx + rx * 0.95f, cy + 2f);
            c.drawPath(tmpPath, strokePaint);
            return;
        }

        c.save();
        c.translate(cx, cy);
        c.scale(1.0f, Math.max(0.18f, openRatio));

        // 眼眶轮廓裁剪
        clipPath.reset();
        clipPath.moveTo(-rx, 1f);
        clipPath.cubicTo(-rx * 0.85f, -ry * 1.05f, rx * 0.85f, -ry * 1.05f, rx, 1f);
        clipPath.cubicTo(rx * 0.82f, ry * 0.96f, -rx * 0.82f, ry * 0.96f, -rx, 1f);
        clipPath.close();

        int s = c.save();
        try {
            c.clipPath(clipPath);
        } catch (Throwable ignored) { }

        // 冷白巩膜
        fillPaint.setShader(null);
        fillPaint.setColor(COL_SCLERA);
        c.drawRect(-rx - 2f, -ry - 2f, rx + 2f, ry + 2f, fillPaint);

        // 虹膜偏移（跟随注视）
        float gx = fs.gazeX * 4.4f;
        float gy = fs.gazeY * 2.8f;
        c.save();
        c.translate(gx, gy);

        // 深蓝虹膜外环
        fillPaint.setColor(COL_LIMBAL);
        tmpRect.set(-12.2f, -15.2f, 12.2f, 15.2f);
        c.drawOval(tmpRect, fillPaint);

        // 分层蓝→冰青虹膜渐变
        fillPaint.setShader(irisShader);
        tmpRect.set(-10.8f, -13.6f, 10.8f, 13.6f);
        c.drawOval(tmpRect, fillPaint);

        // 底部冰晶发光弧
        fillPaint.setShader(null);
        fillPaint.setColor(0xD8A8F0FF);
        tmpRect.set(-8.2f, 3.0f, 8.2f, 11.8f);
        c.drawOval(tmpRect, fillPaint);

        // 柔和深瞳孔
        fillPaint.setColor(COL_PUPIL);
        tmpRect.set(-5.0f, -6.4f, 5.0f, 6.4f);
        c.drawOval(tmpRect, fillPaint);

        // 双重清亮高光点
        fillPaint.setColor(0xFFFFFFFF);
        c.drawCircle(-4.6f, -6.2f, 3.4f, fillPaint);
        c.drawCircle(4.4f, 5.2f, 1.85f, fillPaint);
        if (fs.expression == WhaleAvatarEngine.ExpressionKind.HAPPY
            || fs.state == WhaleAvatarEngine.AvatarState.SPEAKING) {
            drawFourPointStar(c, 5.2f, -4.6f, 2.8f, 0xFFF7FEFF);
        }
        c.restore();

        // 上眼睑柔和阴影
        fillPaint.setShader(null);
        fillPaint.setColor(0x4A183B8C);
        c.drawRect(-rx - 2f, -ry - 2f, rx + 2f, -ry * 0.44f, fillPaint);

        c.restoreToCount(s);

        // 浓密深蓝上睫毛弧 + 外眼角翘梢
        strokePaint.setShader(null);
        strokePaint.setColor(COL_OUTLINE);
        strokePaint.setStrokeWidth(4.0f);
        tmpPath.reset();
        tmpPath.moveTo(-rx * 1.04f, 0.5f);
        tmpPath.cubicTo(-rx * 0.72f, -ry * 1.06f, rx * 0.72f, -ry * 1.06f, rx * 1.06f, 0.5f);
        c.drawPath(tmpPath, strokePaint);

        // 外眼角上扬小睫毛簇
        float outerX = -dir * rx;
        strokePaint.setStrokeWidth(2.6f);
        c.drawLine(outerX, -2f, outerX - dir * 4.2f, -6.2f, strokePaint);

        // 细微双眼皮折线与下眼睑点缀
        strokePaint.setColor(0x998C5B57);
        strokePaint.setStrokeWidth(1.3f);
        tmpPath.reset();
        tmpPath.moveTo(-rx * 0.65f, -ry * 1.12f);
        tmpPath.quadTo(0f, -ry * 1.32f, rx * 0.65f, -ry * 1.12f);
        c.drawPath(tmpPath, strokePaint);

        strokePaint.setStrokeWidth(1.2f);
        tmpPath.reset();
        tmpPath.moveTo(-rx * 0.42f, ry * 0.85f);
        tmpPath.quadTo(0f, ry * 0.96f, rx * 0.42f, ry * 0.85f);
        c.drawPath(tmpPath, strokePaint);

        c.restore();
    }

    private void drawBrow(Canvas c, float cx, float cy, boolean isLeft, WhaleAvatarEngine.FrameState fs) {
        float dir = isLeft ? 1.0f : -1.0f;
        float lift = fs.eyeWide * 10f;
        float tilt = fs.browTilt * 5.2f;
        strokePaint.setShader(null);
        strokePaint.setColor(0xFF1A3780);
        strokePaint.setStrokeWidth(2.3f);
        tmpPath.reset();
        tmpPath.moveTo(cx - dir * 13f, cy - lift + tilt * 0.35f);
        tmpPath.quadTo(cx, cy - lift - 3.2f, cx + dir * 12f, cy - lift - tilt);
        c.drawPath(tmpPath, strokePaint);
    }

    private void drawMouth(Canvas c, WhaleAvatarEngine.FrameState fs) {
        float cx = 200f;
        float cy = 223f;
        // 双唇闭合音 (b/p/m)：微微向内抿唇，压闭口型
        if (fs.mouthPinch > 0.45f) {
            float mw = 7.2f + fs.mouthWidth * 3.8f;
            strokePaint.setColor(0xFF8A4248);
            strokePaint.setStrokeWidth(Math.max(inkWidth * 0.95f, 1.8f));
            tmpPath.reset();
            tmpPath.moveTo(cx - mw, cy + 0.8f);
            tmpPath.quadTo(cx, cy - 1.4f, cx + mw, cy + 0.8f);
            c.drawPath(tmpPath, strokePaint);
            return;
        }
        if (fs.mouthOpen > 0.07f) {
            float widthScale = 0.60f + fs.mouthWidth * 0.72f - fs.mouthRound * 0.34f;
            float roundBoost = 1.0f + fs.mouthRound * 0.42f;
            float mw = (7.2f + fs.smile * 3.4f) * Math.max(0.45f, widthScale);
            float mh = (2.8f + fs.mouthOpen * 12.2f) * roundBoost;
            tmpPath.reset();
            tmpPath.moveTo(cx - mw, cy - mh * 0.22f);
            tmpPath.quadTo(cx, cy - mh * (0.55f + fs.mouthRound * 0.25f), cx + mw, cy - mh * 0.22f);
            tmpPath.cubicTo(cx + mw * (0.78f + fs.mouthRound * 0.22f), cy + mh * 0.98f,
                cx - mw * (0.78f + fs.mouthRound * 0.22f), cy + mh * 0.98f, cx - mw, cy - mh * 0.22f);
            tmpPath.close();

            fillPaint.setShader(null);
            fillPaint.setColor(0xFF7B2B3A);
            c.drawPath(tmpPath, fillPaint);

            // 珊瑚粉舌尖
            fillPaint.setColor(0xFFF27B86);
            tmpRect.set(cx - mw * 0.60f, cy + mh * 0.16f, cx + mw * 0.60f, cy + mh * 0.86f);
            c.drawOval(tmpRect, fillPaint);

            // 上牙微光（圆口 o/u 时收敛）
            if (fs.mouthOpen > 0.30f && fs.mouthRound < 0.65f) {
                fillPaint.setColor(0xF0FFF7F5);
                tmpRect.set(cx - mw * 0.56f, cy - mh * 0.30f, cx + mw * 0.56f, cy - mh * 0.02f);
                c.drawRoundRect(tmpRect, 2f, 2f, fillPaint);
            }

            strokePaint.setColor(0xFF8A4248);
            strokePaint.setStrokeWidth(Math.max(1.4f, inkWidth * 0.78f));
            c.drawPath(tmpPath, strokePaint);
        } else if (fs.expression == WhaleAvatarEngine.ExpressionKind.SHY_TSUNDERE) {
            // 可爱傲娇小嘟嘴 / 猫嘴
            strokePaint.setColor(0xFF8A4248);
            strokePaint.setStrokeWidth(Math.max(1.6f, inkWidth * 0.88f));
            tmpPath.reset();
            tmpPath.moveTo(cx - 8f, cy + 2f);
            tmpPath.quadTo(cx - 3.5f, cy - 2.5f, cx, cy + 1f);
            tmpPath.quadTo(cx + 3.5f, cy - 2.5f, cx + 8f, cy + 2f);
            c.drawPath(tmpPath, strokePaint);
        } else {
            float curve = 1.5f + fs.smile * 7.2f;
            float mw = (7.8f + fs.smile * 3.8f) * (0.75f + fs.mouthWidth * 0.45f);
            strokePaint.setColor(0xFF8A4248);
            strokePaint.setStrokeWidth(Math.max(1.6f, inkWidth * 0.88f));
            tmpPath.reset();
            tmpPath.moveTo(cx - mw, cy - curve * 0.25f);
            tmpPath.quadTo(cx, cy + curve, cx + mw, cy - curve * 0.25f);
            c.drawPath(tmpPath, strokePaint);
        }
    }

    private void drawFrontHairAndBangs(Canvas c, WhaleAvatarEngine.FrameState fs) {
        float rootSway = fs.hairSway * 6.5f;
        float tipSway = fs.hairTipSway * 15f;

        // 左侧内扣鬓发（两级随动）
        tmpPath.reset();
        tmpPath.moveTo(148f, 126f);
        tmpPath.cubicTo(118f, 152f, 114f + rootSway * 0.7f, 212f, 134f + tipSway, 266f);
        tmpPath.quadTo(150f + tipSway * 0.8f, 250f, 152f + rootSway * 0.5f, 224f);
        tmpPath.quadTo(140f, 200f, 152f, 162f);
        tmpPath.close();
        fillPaint.setShader(frontHairShader);
        c.drawPath(tmpPath, fillPaint);
        strokePaint.setColor(COL_OUTLINE);
        strokePaint.setStrokeWidth(inkWidth);
        c.drawPath(tmpPath, strokePaint);

        // 右侧内扣鬓发（两级随动）
        tmpPath.reset();
        tmpPath.moveTo(252f, 126f);
        tmpPath.cubicTo(282f, 152f, 286f + rootSway * 0.7f, 212f, 266f + tipSway, 266f);
        tmpPath.quadTo(250f + tipSway * 0.8f, 250f, 248f + rootSway * 0.5f, 224f);
        tmpPath.quadTo(260f, 200f, 248f, 162f);
        tmpPath.close();
        fillPaint.setShader(frontHairShader);
        c.drawPath(tmpPath, fillPaint);
        c.drawPath(tmpPath, strokePaint);

        // 头顶蓬松主发冠 + 碎刘海
        tmpPath.reset();
        tmpPath.moveTo(128f, 174f);
        tmpPath.cubicTo(124f, 102f, 276f, 102f, 272f, 174f);
        tmpPath.quadTo(256f, 178f, 246f, 162f);
        tmpPath.quadTo(240f, 178f, 224f, 168f);
        tmpPath.quadTo(212f, 184f, 202f, 158f);
        tmpPath.quadTo(194f, 188f, 176f, 166f);
        tmpPath.quadTo(164f, 178f, 152f, 162f);
        tmpPath.quadTo(142f, 178f, 128f, 174f);
        tmpPath.close();
        fillPaint.setShader(frontHairShader);
        c.drawPath(tmpPath, fillPaint);

        // 天使环发光青色高光弧 (#9BE8FF)
        strokePaint.setShader(null);
        strokePaint.setColor(0xB89BE8FF);
        strokePaint.setStrokeWidth(4.5f);
        tmpPath.reset();
        tmpPath.moveTo(148f, 142f);
        tmpPath.quadTo(200f, 124f, 252f, 142f);
        c.drawPath(tmpPath, strokePaint);

        strokePaint.setColor(0xCCFFFFFF);
        strokePaint.setStrokeWidth(2.0f);
        tmpPath.reset();
        tmpPath.moveTo(162f, 138f);
        tmpPath.quadTo(194f, 129f, 214f, 133f);
        c.drawPath(tmpPath, strokePaint);

        // 清晰发际轮廓（统一墨线宽）
        tmpPath.reset();
        tmpPath.moveTo(128f, 174f);
        tmpPath.cubicTo(124f, 102f, 276f, 102f, 272f, 174f);
        tmpPath.quadTo(256f, 178f, 246f, 162f);
        tmpPath.quadTo(240f, 178f, 224f, 168f);
        tmpPath.quadTo(212f, 184f, 202f, 158f);
        tmpPath.quadTo(194f, 188f, 176f, 166f);
        tmpPath.quadTo(164f, 178f, 152f, 162f);
        tmpPath.quadTo(142f, 178f, 128f, 174f);
        tmpPath.close();
        strokePaint.setColor(COL_OUTLINE);
        strokePaint.setStrokeWidth(inkWidth);
        c.drawPath(tmpPath, strokePaint);
    }

    private void drawMaidHeadband(Canvas c) {
        fillPaint.setShader(null);
        // 蕾丝扇形花边
        for (int i = 0; i < 9; i++) {
            float t = i / 8.0f;
            float angle = (float) (Math.PI * (0.16 + t * 0.68));
            float fx = 200f - (float) Math.cos(angle) * 68f;
            float fy = 166f - (float) Math.sin(angle) * 58f;
            fillPaint.setColor(COL_WHITE);
            c.drawCircle(fx, fy, 9.2f, fillPaint);
            strokePaint.setColor(COL_WHITE_SHADE);
            strokePaint.setStrokeWidth(Math.max(1.2f, inkWidth * 0.6f));
            c.drawCircle(fx, fy, 9.2f, strokePaint);
        }

        // 发带主体弧带
        tmpPath.reset();
        tmpPath.moveTo(136f, 146f);
        tmpPath.cubicTo(162f, 102f, 238f, 102f, 264f, 146f);
        tmpPath.quadTo(232f, 120f, 200f, 120f);
        tmpPath.quadTo(168f, 120f, 136f, 146f);
        tmpPath.close();
        fillPaint.setColor(COL_WHITE);
        c.drawPath(tmpPath, fillPaint);
        strokePaint.setColor(COL_OUTLINE);
        strokePaint.setStrokeWidth(inkWidth);
        c.drawPath(tmpPath, strokePaint);

        // 两侧深蓝小发结
        fillPaint.setColor(COL_GEM);
        c.drawCircle(140f, 142f, 5.2f, fillPaint);
        c.drawCircle(260f, 142f, 5.2f, fillPaint);
        drawFourPointStar(c, 200f, 114f, 4.2f, COL_GOLD_SPARK);
    }

    private void drawAhoge(Canvas c, WhaleAvatarEngine.FrameState fs) {
        c.save();
        c.rotate(fs.ahogeAngle * 18f, 200f, 116f);

        tmpPath.reset();
        tmpPath.moveTo(195f, 116f);
        tmpPath.cubicTo(188f, 92f, 212f, 70f, 224f, 80f);
        tmpPath.cubicTo(212f, 82f, 204f, 96f, 206f, 116f);
        tmpPath.close();
        fillPaint.setShader(null);
        fillPaint.setColor(COL_HAIR_MID);
        c.drawPath(tmpPath, fillPaint);
        strokePaint.setColor(COL_OUTLINE);
        strokePaint.setStrokeWidth(inkWidth);
        c.drawPath(tmpPath, strokePaint);

        strokePaint.setColor(COL_HAIR_HIGHLIGHT);
        strokePaint.setStrokeWidth(Math.max(1.2f, inkWidth * 0.7f));
        c.drawLine(200f, 102f, 212f, 84f, strokePaint);

        c.restore();
    }

    // ───────────────────────── 图层 6：状态动效、状态胶囊与互动气泡 ─────────────────────────

    private void drawStateEffects(Canvas c, WhaleAvatarEngine.FrameState fs) {
        if (fs.state == WhaleAvatarEngine.AvatarState.THINKING) {
            for (int i = 0; i < 3; i++) {
                float p = (float) Math.sin(fs.timeSec * 4.0 - i * 0.9);
                float r = 4.2f + i * 1.4f + Math.max(0f, p) * 1.6f;
                int a = Math.round(130f + Math.max(0f, p) * 120f);
                fillPaint.setShader(null);
                fillPaint.setColor(blendAlpha(COL_HAIR_LIGHT, a));
                c.drawCircle(274f + i * 14f, 128f - i * 12f, r, fillPaint);
            }
        } else if (fs.state == WhaleAvatarEngine.AvatarState.LISTENING) {
            strokePaint.setShader(null);
            for (int i = 0; i < 2; i++) {
                float phase = ((fs.timeSec * 1.8f + i * 0.5f) % 1.0f);
                int a = Math.round((1f - phase) * 180f);
                strokePaint.setColor(blendAlpha(COL_HAIR_LIGHT, a));
                strokePaint.setStrokeWidth(2.5f);
                float rad = 14f + phase * 18f;
                tmpRect.set(116f - rad, 186f - rad, 116f + rad, 186f + rad);
                c.drawArc(tmpRect, 130f, 100f, false, strokePaint);
                tmpRect.set(284f - rad, 186f - rad, 284f + rad, 186f + rad);
                c.drawArc(tmpRect, -50f, 100f, false, strokePaint);
            }
        } else if (fs.state == WhaleAvatarEngine.AvatarState.SUCCESS
            || fs.expression == WhaleAvatarEngine.ExpressionKind.HAPPY) {
            float bob = (float) Math.sin(fs.timeSec * 3.5) * 4f;
            drawFourPointStar(c, 108f, 134f + bob, 9.0f, COL_GOLD_SPARK);
            drawFourPointStar(c, 294f, 124f - bob, 7.6f, 0xFFFFEB99);
            drawFourPointStar(c, 278f, 168f + bob * 0.6f, 5.5f, COL_HAIR_HIGHLIGHT);
        }
    }

    private void drawStatePill(Canvas c, WhaleAvatarEngine.FrameState fs) {
        String label = stateLabel(fs.state);
        int dotColor = fs.state == WhaleAvatarEngine.AvatarState.ERROR ? 0xFFFF6B6B
            : fs.state == WhaleAvatarEngine.AvatarState.WAITING ? 0xFFFFC154
            : fs.state == WhaleAvatarEngine.AvatarState.SUCCESS ? 0xFF34D399
            : fs.state == WhaleAvatarEngine.AvatarState.LISTENING ? COL_HAIR_LIGHT
            : fs.state == WhaleAvatarEngine.AvatarState.SPEAKING ? 0xFF60A5FA
            : 0xFF8AB4FF;

        textPaint.setTextSize(13.5f);
        float tw = textPaint.measureText(label);
        float pw = tw + 38f;
        float ph = 26f;
        float px = (ART_W - pw) * 0.5f;
        float py = ART_H - 36f;

        fillPaint.setShader(null);
        fillPaint.setColor(0xB809183A);
        tmpRect.set(px, py, px + pw, py + ph);
        c.drawRoundRect(tmpRect, 13f, 13f, fillPaint);

        strokePaint.setColor(0x5572C9FF);
        strokePaint.setStrokeWidth(1.2f);
        c.drawRoundRect(tmpRect, 13f, 13f, strokePaint);

        fillPaint.setColor(dotColor);
        c.drawCircle(px + 14f, py + ph * 0.5f, 4.2f, fillPaint);

        textPaint.setColor(0xFFF0F6FF);
        c.drawText(label, px + 24f + tw * 0.5f, py + ph * 0.5f + 4.8f, textPaint);
    }

    private void drawBubbleIfAny(Canvas c, WhaleAvatarEngine.FrameState fs) {
        String txt = fs.ambientBubbleText;
        if (txt == null || txt.length() == 0) return;

        textPaint.setTextSize(14.5f);
        String line1 = txt;
        String line2 = "";
        if (txt.length() > 14) {
            int split = Math.min(13, txt.length() / 2 + 2);
            line1 = txt.substring(0, split);
            line2 = txt.substring(split);
        }
        float w1 = textPaint.measureText(line1);
        float w2 = line2.length() > 0 ? textPaint.measureText(line2) : 0f;
        float bw = Math.min(ART_W - 36f, Math.max(w1, w2) + 34f);
        float bh = line2.length() > 0 ? 52f : 36f;
        float bx = (ART_W - bw) * 0.5f;
        float by = 14f;

        fillPaint.setShader(null);
        fillPaint.setColor(0xECFFFFFF);
        tmpRect.set(bx, by, bx + bw, by + bh);
        c.drawRoundRect(tmpRect, 16f, 16f, fillPaint);

        // 气泡小尾巴
        tmpPath.reset();
        tmpPath.moveTo(192f, by + bh - 1f);
        tmpPath.lineTo(200f, by + bh + 10f);
        tmpPath.lineTo(208f, by + bh - 1f);
        tmpPath.close();
        c.drawPath(tmpPath, fillPaint);

        strokePaint.setColor(0xFF4F8DFF);
        strokePaint.setStrokeWidth(1.8f);
        c.drawRoundRect(tmpRect, 16f, 16f, strokePaint);

        textPaint.setColor(0xFF102A63);
        if (line2.length() > 0) {
            c.drawText(line1, bx + bw * 0.5f, by + 22f, textPaint);
            c.drawText(line2, bx + bw * 0.5f, by + 41f, textPaint);
        } else {
            c.drawText(line1, bx + bw * 0.5f, by + 23f, textPaint);
        }
    }

    private void drawFourPointStar(Canvas c, float cx, float cy, float r, int color) {
        tmpPath.reset();
        float inner = r * 0.28f;
        tmpPath.moveTo(cx, cy - r);
        tmpPath.quadTo(cx + inner, cy - inner, cx + r, cy);
        tmpPath.quadTo(cx + inner, cy + inner, cx, cy + r);
        tmpPath.quadTo(cx - inner, cy + inner, cx - r, cy);
        tmpPath.quadTo(cx - inner, cy - inner, cx, cy - r);
        tmpPath.close();
        fillPaint.setShader(null);
        fillPaint.setColor(color);
        c.drawPath(tmpPath, fillPaint);
    }

    private static String stateLabel(WhaleAvatarEngine.AvatarState s) {
        if (s == null) return "大肥鱼 · 待机";
        switch (s) {
            case LISTENING: return "大肥鱼 · 聆听中";
            case THINKING: return "大肥鱼 · 思考中";
            case SPEAKING: return "大肥鱼 · 说话中";
            case WORKING: return "大肥鱼 · 执行中";
            case WAITING: return "大肥鱼 · 待确认";
            case SUCCESS: return "大肥鱼 · 已完成";
            case ERROR: return "大肥鱼 · 需检查";
            case IDLE:
            default: return "大肥鱼 · 待机中";
        }
    }

    private static int blendAlpha(int color, int alpha) {
        int a = Math.max(0, Math.min(255, alpha));
        return (color & 0x00FFFFFF) | (a << 24);
    }
}
