package com.stradaos.hanspace;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.AssetManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.Build;
import android.os.SystemClock;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * HanSpace 3.0 鲸鱼娘（大肥鱼）真立绘 / Q版精灵表 / 自定义照片网格驱动视图。
 * - 透明背景（直接透出外层 Cristal.Glass 毛玻璃实时地图）。
 * - 零手绘角色 Bezier 路径；默认 `MODE_PORTRAIT` 使用 5 张 512×640 像素对齐立绘 + 8×10 `drawBitmapMesh` 形变交叉淡入淡出。
 * - `MODE_CHIBI` 懒加载 `assets/whale_sprites/manifest.json` 与 15 张 MIT RGBA 精灵表，支持运动与互动动作。
 * - `MODE_CUSTOM` 安全降采样加载 `hanspace_custom_avatar.png`（缺失/损坏自动回退立绘）。
 */
public class WhaleGirlAvatarView extends View {

    public interface OnAvatarInteractionListener {
        void onAvatarTapped(String bubbleText);
    }

    public static final String MODE_PORTRAIT = "portrait";
    public static final String MODE_CHIBI = "chibi";
    public static final String MODE_CUSTOM = "custom";
    public static final String PREF_AVATAR_STYLE = "hanspace_avatar_style";
    private static final String PREF_FILE = "launcher";
    private static final String CUSTOM_AVATAR_NAME = "hanspace_custom_avatar.png";
    private static final long PET_BURST_MS = 3500L;
    private static final int MAX_CUSTOM_DIM = 1024;

    private final WhaleAvatarEngine engine = new WhaleAvatarEngine();
    private OnAvatarInteractionListener interactionListener;
    private String avatarStyle = MODE_PORTRAIT;
    private int ambientAccent = 0xFF38BDF8;
    private boolean animating = false;
    private boolean paused = false;
    private long lastTickUptimeMs = 0L;
    private long lastActiveUptimeMs = SystemClock.uptimeMillis();

    // 互动与精灵状态跟踪
    private float tapBounce = 0f;
    private float tapBounceVel = 0f;
    private String activePetAction = "";
    private long petActionUntilMs = 0L;
    private String currentSpriteState = "idle";
    private long spriteStateStartMs = SystemClock.uptimeMillis();

    // 懒加载位图缓存（在 release() 时回收）
    private boolean portraitTried = false;
    private Bitmap bmpNeutral;
    private Bitmap bmpBlink;
    private Bitmap bmpTalk;
    private Bitmap bmpHappy;
    private Bitmap bmpShy;

    private boolean customTried = false;
    private Bitmap bmpCustom;

    private WhaleSpriteManifest spriteManifest;
    private boolean manifestTried = false;
    private final Map<String, Bitmap> spriteCache = new HashMap<String, Bitmap>();

    // 预分配绘制对象（零每帧 GC 风暴）
    private final float[] meshVerts = new float[WhaleMeshDeformer.FLOAT_COUNT];
    private final Paint bmpPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint auraPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint shadowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bubblePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bubbleStroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Rect srcRect = new Rect();
    private final RectF dstRect = new RectF();
    private final RectF bubbleRect = new RectF();
    private final Path bubbleTail = new Path();

    private Shader auraShader;
    private int auraShaderAccent = -1;
    private int auraShaderW = -1;
    private int auraShaderH = -1;

    public WhaleGirlAvatarView(Context context) {
        super(context);
        init(context);
    }

    public WhaleGirlAvatarView(Context context, AttributeSet attrs) {
        super(context, attrs);
        init(context);
    }

    public WhaleGirlAvatarView(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        init(context);
    }

    private void init(Context context) {
        if (context != null) {
            try {
                SharedPreferences p = context.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE);
                avatarStyle = normalizeStyle(p.getString(PREF_AVATAR_STYLE, MODE_PORTRAIT));
            } catch (Throwable ignored) {
                avatarStyle = MODE_PORTRAIT;
            }
        }
        shadowPaint.setStyle(Paint.Style.FILL);
        bubblePaint.setStyle(Paint.Style.FILL);
        bubbleStroke.setStyle(Paint.Style.STROKE);
        bubbleStroke.setStrokeCap(Paint.Cap.ROUND);
        bubbleStroke.setStrokeJoin(Paint.Join.ROUND);
        textPaint.setTextAlign(Paint.Align.CENTER);
        textPaint.setTypeface(Typeface.DEFAULT_BOLD);
    }

    // ───────────────────────── 对外公开 API（100% 向后兼容） ─────────────────────────

    public static File customAvatarFile(Context ctx) {
        if (ctx == null) return new File(CUSTOM_AVATAR_NAME);
        return new File(ctx.getFilesDir(), CUSTOM_AVATAR_NAME);
    }

    public WhaleAvatarEngine getEngine() {
        return engine;
    }

    public String getAvatarStyle() {
        return avatarStyle;
    }

    public void setAvatarStyle(String style) {
        String norm = normalizeStyle(style);
        this.avatarStyle = norm;
        Context c = getContext();
        if (c != null) {
            try {
                SharedPreferences p = c.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE);
                p.edit().putString(PREF_AVATAR_STYLE, norm).apply();
            } catch (Throwable ignored) { }
        }
        if (MODE_CUSTOM.equals(norm)) {
            customTried = false;
        }
        ensureAnimationRunning();
    }

    public void reloadCustomAvatar() {
        if (bmpCustom != null && !bmpCustom.isRecycled()) {
            bmpCustom.recycle();
        }
        bmpCustom = null;
        customTried = false;
        invalidateSelfCompat();
    }

    public void triggerPetAction(String action) {
        if (action == null || action.trim().length() == 0) return;
        String act = action.trim().toLowerCase(Locale.US);
        activePetAction = act;
        petActionUntilMs = SystemClock.uptimeMillis() + PET_BURST_MS;
        lastActiveUptimeMs = SystemClock.uptimeMillis();
        tapBounceVel = -2.2f;
        if ("joy".equals(act) || "celebrate".equals(act)) {
            engine.setBackendExpression(WhaleAvatarEngine.ExpressionKind.HAPPY, 1.0f, System.currentTimeMillis());
        } else if ("play".equals(act)) {
            engine.setBackendExpression(WhaleAvatarEngine.ExpressionKind.SHY_TSUNDERE, 0.9f, System.currentTimeMillis());
        } else if ("eat".equals(act)) {
            engine.setBackendExpression(WhaleAvatarEngine.ExpressionKind.SMILE, 0.95f, System.currentTimeMillis());
        }
        ensureAnimationRunning();
    }

    public void setState(WhaleAvatarEngine.AvatarState s) {
        engine.setState(s);
        if (s != null && s != WhaleAvatarEngine.AvatarState.IDLE) {
            lastActiveUptimeMs = SystemClock.uptimeMillis();
        }
        ensureAnimationRunning();
    }

    public void setExpression(WhaleAvatarEngine.ExpressionKind e, float intensity) {
        engine.setBackendExpression(e, intensity, System.currentTimeMillis());
        lastActiveUptimeMs = SystemClock.uptimeMillis();
        ensureAnimationRunning();
    }

    public void setAttention(WhaleAvatarEngine.AttentionTarget t) {
        engine.setAttention(t);
    }

    public void feedPcm16(byte[] pcm, int len) {
        engine.feedPcm16(pcm, len);
        lastActiveUptimeMs = SystemClock.uptimeMillis();
    }

    public void feedMicEnergy(float rms) {
        engine.feedMicEnergy(rms);
        if (rms > 0.05f) {
            lastActiveUptimeMs = SystemClock.uptimeMillis();
        }
    }

    public void setSyntheticSpeaking(boolean on) {
        engine.feedSyntheticSpeech(on, 0.016f);
        if (on) lastActiveUptimeMs = SystemClock.uptimeMillis();
        ensureAnimationRunning();
    }

    public void scheduleSpeechText(String text) {
        engine.scheduleSpeechText(text, System.currentTimeMillis());
        if (text != null && text.length() > 0) {
            lastActiveUptimeMs = SystemClock.uptimeMillis();
        }
        ensureAnimationRunning();
    }

    public void clearSpeechText() {
        engine.clearSpeechText();
    }

    public void setVehicleSpeedKmh(float kmh) {
        engine.setVehicleSpeedKmh(kmh);
    }

    public void setAmbientAccent(int color) {
        if (this.ambientAccent != color) {
            this.ambientAccent = color;
            auraShaderAccent = -1;
            invalidateSelfCompat();
        }
    }

    public void setOnAvatarInteractionListener(OnAvatarInteractionListener l) {
        this.interactionListener = l;
    }

    public String triggerTapReaction() {
        return onUserTap(0.5f, 0.42f);
    }

    public String onUserTap(float nx, float ny) {
        String bubble = engine.onUserTap(nx, ny, System.currentTimeMillis());
        lastActiveUptimeMs = SystemClock.uptimeMillis();
        tapBounceVel = -2.6f;
        activePetAction = ((SystemClock.uptimeMillis() & 1L) == 0L) ? "play" : "joy";
        petActionUntilMs = SystemClock.uptimeMillis() + PET_BURST_MS;
        if (interactionListener != null) {
            interactionListener.onAvatarTapped(bubble);
        }
        ensureAnimationRunning();
        return bubble;
    }

    public void pause() {
        paused = true;
        animating = false;
    }

    public void resume() {
        paused = false;
        lastTickUptimeMs = SystemClock.uptimeMillis();
        ensureAnimationRunning();
    }

    public void release() {
        animating = false;
        paused = true;
        recycleSafe(bmpNeutral);
        recycleSafe(bmpBlink);
        recycleSafe(bmpTalk);
        recycleSafe(bmpHappy);
        recycleSafe(bmpShy);
        bmpNeutral = null;
        bmpBlink = null;
        bmpTalk = null;
        bmpHappy = null;
        bmpShy = null;
        portraitTried = false;

        recycleSafe(bmpCustom);
        bmpCustom = null;
        customTried = false;

        for (Map.Entry<String, Bitmap> e : spriteCache.entrySet()) {
            recycleSafe(e.getValue());
        }
        spriteCache.clear();
    }

    // ───────────────────────── 生命周期与触摸 ─────────────────────────

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        paused = false;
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
        if (!paused && visibility == VISIBLE && getWindowVisibility() == VISIBLE) {
            lastTickUptimeMs = SystemClock.uptimeMillis();
            ensureAnimationRunning();
        } else {
            animating = false;
        }
    }

    @Override
    protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        if (!paused && visibility == VISIBLE && getVisibility() == VISIBLE) {
            lastTickUptimeMs = SystemClock.uptimeMillis();
            ensureAnimationRunning();
        } else {
            animating = false;
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        int act = event.getActionMasked();
        if (act == MotionEvent.ACTION_DOWN) {
            return true;
        }
        if (act == MotionEvent.ACTION_UP) {
            float w = Math.max(1f, getWidth());
            float h = Math.max(1f, getHeight());
            float nx = Math.max(0f, Math.min(1f, event.getX() / w));
            float ny = Math.max(0f, Math.min(1f, event.getY() / h));
            onUserTap(nx, ny);
            return true;
        }
        return super.onTouchEvent(event);
    }

    private void ensureAnimationRunning() {
        if (!paused && getVisibility() == VISIBLE && getWindowVisibility() == VISIBLE) {
            animating = true;
            invalidateSelfCompat();
        }
    }

    private void invalidateSelfCompat() {
        if (Build.VERSION.SDK_INT >= 16) postInvalidateOnAnimation();
        else invalidate();
    }

    // ───────────────────────── 主渲染管线（透明毛玻璃底） ─────────────────────────

    @Override
    protected void onDraw(Canvas c) {
        super.onDraw(c);
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;

        long nowUp = SystemClock.uptimeMillis();
        float dt = lastTickUptimeMs > 0L ? (nowUp - lastTickUptimeMs) / 1000f : 0.016f;
        lastTickUptimeMs = nowUp;
        if (dt < 0f || dt > 0.1f) dt = 0.016f;

        // 轻弹阻尼回正
        float accel = -65f * tapBounce - 9.5f * tapBounceVel;
        tapBounceVel += accel * dt;
        tapBounce += tapBounceVel * dt;
        if (Math.abs(tapBounce) < 0.0005f && Math.abs(tapBounceVel) < 0.001f) {
            tapBounce = 0f;
            tapBounceVel = 0f;
        }

        if (activePetAction.length() > 0 && nowUp > petActionUntilMs) {
            activePetAction = "";
        }

        WhaleAvatarEngine.FrameState fs = engine.update(dt, System.currentTimeMillis());
        drawTranslucentAura(c, w, h, fs);

        String activeStyle = avatarStyle;
        if (MODE_CUSTOM.equals(activeStyle)) {
            ensureCustomLoaded();
            if (bmpCustom != null && !bmpCustom.isRecycled()) {
                drawMeshPortrait(c, w, h, bmpCustom, null, fs);
            } else {
                ensurePortraitLoaded();
                drawPortraitMode(c, w, h, fs);
            }
        } else if (MODE_CHIBI.equals(activeStyle)) {
            ensureManifestLoaded();
            drawChibiMode(c, w, h, fs, nowUp);
        } else {
            ensurePortraitLoaded();
            drawPortraitMode(c, w, h, fs);
        }

        drawTapBubble(c, w, h, fs);

        if (animating && !paused && getVisibility() == VISIBLE && getWindowVisibility() == VISIBLE) {
            invalidateSelfCompat();
        }
    }

    private final Path waistClipPath = new Path();
    private final Paint bokehPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final android.graphics.Matrix bokehMatrix = new android.graphics.Matrix();
    private RadialGradient bokehUnitCyan;
    private RadialGradient bokehUnitBlue;

    private void drawTranslucentAura(Canvas c, int w, int h, WhaleAvatarEngine.FrameState fs) {
        int coolAccent = HanSpace.SAPPHIRE;
        if (auraShader == null || auraShaderAccent != coolAccent || auraShaderW != w || auraShaderH != h) {
            auraShaderAccent = coolAccent;
            auraShaderW = w;
            auraShaderH = h;
            float cx = w * 0.5f;
            float cy = h * 0.50f;
            float rad = Math.min(w, h) * 0.52f;
            auraShader = new RadialGradient(
                cx, cy, Math.max(1f, rad),
                new int[]{withAlpha(coolAccent, 0x34), withAlpha(0xFF7CE0FF, 0x16), 0x00000000},
                new float[]{0.0f, 0.54f, 1.0f},
                Shader.TileMode.CLAMP
            );
        }
        float scale = 0.96f + fs.auraPulse * 0.05f + fs.voiceEnergy * 0.12f;
        int alpha = Math.round(255f * clamp(0.72f + fs.voiceEnergy * 0.28f, 0.55f, 1.0f));
        auraPaint.setShader(auraShader);
        auraPaint.setAlpha(alpha);
        c.save();
        c.scale(scale, scale, w * 0.5f, h * 0.50f);
        c.drawRect(0f, 0f, w, h, auraPaint);
        c.restore();

        // Dreamy soft-gradient out-of-focus blue bokeh lights (zero hard disc edges, portrait-safe)
        float t = fs.timeSec;
        float ref = Math.min(w, h);
        float spread = Math.min(w * 0.36f, ref * 0.44f);
        float cx = w * 0.5f;
        drawBokehOrb(c, cx - spread * 0.86f, h * 0.44f + (float) Math.sin(t * 0.8) * h * 0.014f, ref * 0.13f, true, 0.22f);
        drawBokehOrb(c, cx + spread * 0.88f, h * 0.48f + (float) Math.cos(t * 0.7) * h * 0.016f, ref * 0.15f, false, 0.24f);
        drawBokehOrb(c, cx - spread * 0.72f, h * 0.67f + (float) Math.cos(t * 0.9 + 1.0) * h * 0.010f, ref * 0.10f, true, 0.18f);
        drawBokehOrb(c, cx + spread * 0.74f, h * 0.71f + (float) Math.sin(t * 0.6 + 2.0) * h * 0.010f, ref * 0.11f, false, 0.20f);
        drawBokehOrb(c, cx + spread * 0.56f, h * 0.25f + (float) Math.sin(t * 0.5) * h * 0.008f, ref * 0.075f, true, 0.14f);
    }

    private void drawBokehOrb(Canvas c, float cx, float cy, float r, boolean cyan, float alpha) {
        if (r <= 1f) return;
        if (bokehUnitCyan == null) {
            bokehUnitCyan = new RadialGradient(0f, 0f, 1f,
                new int[]{0xFF8CEEFF, 0x886CD8FF, 0x006CD8FF},
                new float[]{0f, 0.52f, 1f}, Shader.TileMode.CLAMP);
            bokehUnitBlue = new RadialGradient(0f, 0f, 1f,
                new int[]{0xFF6CC4FF, 0x884CA8FF, 0x004CA8FF},
                new float[]{0f, 0.52f, 1f}, Shader.TileMode.CLAMP);
        }
        RadialGradient g = cyan ? bokehUnitCyan : bokehUnitBlue;
        bokehMatrix.reset();
        bokehMatrix.postScale(r, r);
        bokehMatrix.postTranslate(cx, cy);
        g.setLocalMatrix(bokehMatrix);
        bokehPaint.setShader(g);
        bokehPaint.setAlpha(Math.max(0, Math.min(255, Math.round(alpha * 255f))));
        c.drawCircle(cx, cy, r, bokehPaint);
        bokehPaint.setShader(null);
        bokehPaint.setAlpha(255);
    }

    // ───────────────────────── 模式 1：像素对齐立绘 + 网格形变 ─────────────────────────

    private void drawPortraitMode(Canvas c, int w, int h, WhaleAvatarEngine.FrameState fs) {
        if (bmpNeutral == null || bmpNeutral.isRecycled()) {
            // 资产缺失时回退 Q 版精灵表
            ensureManifestLoaded();
            drawChibiMode(c, w, h, fs, SystemClock.uptimeMillis());
            return;
        }
        drawMeshPortrait(c, w, h, bmpNeutral, fs, fs);
    }

    private void drawMeshPortrait(Canvas c, int w, int h, Bitmap base, WhaleAvatarEngine.FrameState overlays,
                                  WhaleAvatarEngine.FrameState fs) {
        float bw = Math.max(1f, base.getWidth());
        float bh = Math.max(1f, base.getHeight());
        // Crop outer transparent padding so whale-girl fills Concept A framing generously
        float scale = Math.min((w * 1.14f) / bw, (h * 1.08f) / bh);
        float dstW = bw * scale;
        float dstH = bh * scale;
        float dstL = (w - dstW) * 0.5f;
        // Seat portrait flush into the bottom curved wave cradle
        float dstT = h - dstH + h * 0.02f;

        WhaleMeshDeformer.buildDeformedVerts(meshVerts, dstL, dstT, dstW, dstH, fs, tapBounce);

        int save = c.save();
        if (Build.VERSION.SDK_INT >= 18) {
            float bow = Math.max(8f, h * 0.095f);
            float rimY = h - bow;
            waistClipPath.reset();
            waistClipPath.moveTo(0f, 0f);
            waistClipPath.lineTo(w, 0f);
            waistClipPath.lineTo(w, rimY);
            waistClipPath.quadTo(w * 0.5f, h + bow * 0.45f, 0f, rimY);
            waistClipPath.close();
            try {
                c.clipPath(waistClipPath);
            } catch (Throwable ignored) { }
        }

        bmpPaint.setAlpha(255);
        c.drawBitmapMesh(base, WhaleMeshDeformer.MESH_COLS, WhaleMeshDeformer.MESH_ROWS,
            meshVerts, 0, null, 0, bmpPaint);

        if (overlays != null) {
            // 1) 表情层（happy / shy）使用完全一致的网格顶点，锐利无重影
            if (overlays.expression == WhaleAvatarEngine.ExpressionKind.SHY_TSUNDERE && isUsable(bmpShy)) {
                int a = Math.round(255f * clamp(overlays.blush, 0.55f, 1.0f));
                drawOverlayMesh(c, bmpShy, a);
            } else if (overlays.expression == WhaleAvatarEngine.ExpressionKind.HAPPY && isUsable(bmpHappy)) {
                drawOverlayMesh(c, bmpHappy, 255);
            } else if (overlays.expression == WhaleAvatarEngine.ExpressionKind.SMILE && isUsable(bmpHappy)) {
                int a = Math.round(255f * clamp(overlays.smile * 0.75f, 0.25f, 0.85f));
                drawOverlayMesh(c, bmpHappy, a);
            }

            // 2) 口型层（talk）：双唇闭合音 b/p/m 时强制压闭
            if (overlays.mouthOpen > 0.08f && overlays.mouthPinch <= 0.45f && isUsable(bmpTalk)) {
                int a = Math.round(255f * clamp((overlays.mouthOpen - 0.05f) * 1.45f, 0f, 1f));
                drawOverlayMesh(c, bmpTalk, a);
            }

            // 3) 眨眼层（blink）
            if (overlays.blinkClose > 0.12f && isUsable(bmpBlink)) {
                int a = Math.round(255f * clamp(overlays.blinkClose, 0f, 1f));
                drawOverlayMesh(c, bmpBlink, a);
            }
        }
        c.restoreToCount(save);
    }

    private void drawOverlayMesh(Canvas c, Bitmap overlay, int alpha) {
        if (alpha <= 3) return;
        bmpPaint.setAlpha(Math.max(0, Math.min(255, alpha)));
        c.drawBitmapMesh(overlay, WhaleMeshDeformer.MESH_COLS, WhaleMeshDeformer.MESH_ROWS,
            meshVerts, 0, null, 0, bmpPaint);
        bmpPaint.setAlpha(255);
    }

    // ───────────────────────── 模式 2：15 张 Q 版鲸鱼娘精灵表 ─────────────────────────

    private void drawChibiMode(Canvas c, int w, int h, WhaleAvatarEngine.FrameState fs, long nowUp) {
        if (spriteManifest == null || spriteManifest.size() == 0) return;

        long idleDur = Math.max(0L, nowUp - lastActiveUptimeMs);
        String desired = WhaleSpriteManifest.mapEngineToSpriteState(
            fs.state, fs.expression, activePetAction, idleDur);
        if (!desired.equals(currentSpriteState)) {
            currentSpriteState = desired;
            spriteStateStartMs = nowUp;
        }
        WhaleSpriteManifest.StateSpec spec = spriteManifest.getState(currentSpriteState);
        if (spec == null) spec = spriteManifest.getState("idle");
        if (spec == null) return;

        Bitmap sheet = loadSpriteSheet(spec.sheet);
        if (!isUsable(sheet)) return;

        int frameIdx = WhaleSpriteManifest.computeFrameIndex(
            spec, nowUp - spriteStateStartMs, fs.blinkClose);
        int frameW = sheet.getWidth() / spec.frames;
        int frameH = sheet.getHeight();
        if (frameW <= 0 || frameH <= 0) return;
        srcRect.set(frameIdx * frameW, 0, (frameIdx + 1) * frameW, frameH);

        float box = Math.min(w * 0.86f, h * 0.84f);
        float cx = w * 0.5f;
        float bottomY = h * 0.90f;

        // 柔和半透明地面阴影
        shadowPaint.setColor(0x28041028);
        dstRect.set(cx - box * 0.28f, bottomY - box * 0.06f, cx + box * 0.28f, bottomY + box * 0.03f);
        c.drawOval(dstRect, shadowPaint);

        // manifest 运动修饰（float / wiggle / tilt / shake）
        float tx = 0f;
        float ty = 0f;
        float rot = 0f;
        float t = fs.timeSec;
        if ("float".equals(spec.motion)) {
            ty = (float) Math.sin(t * 2.4) * (box * 0.035f);
        } else if ("wiggle".equals(spec.motion)) {
            rot = (float) Math.sin(t * 4.6) * 4.5f;
        } else if ("tilt".equals(spec.motion)) {
            rot = (float) Math.sin(t * 3.2) * 7.5f;
        } else if ("shake".equals(spec.motion)) {
            tx = (float) Math.sin(t * 28.0) * (box * 0.025f);
        }

        float sx = 1.0f + (fs.breathScale - 1.0f) * 0.6f - tapBounce * 0.08f;
        float sy = fs.breathScale + tapBounce * 0.08f;

        c.save();
        c.translate(cx + tx, bottomY + ty);
        c.rotate(rot);
        c.scale(sx, sy);
        dstRect.set(-box * 0.5f, -box, box * 0.5f, 0f);
        bmpPaint.setAlpha(255);
        c.drawBitmap(sheet, srcRect, dstRect, bmpPaint);
        c.restore();
    }

    // ───────────────────────── 半透明互动气泡 ─────────────────────────

    private void drawTapBubble(Canvas c, int w, int h, WhaleAvatarEngine.FrameState fs) {
        String txt = fs.ambientBubbleText;
        if (txt == null || txt.length() == 0) return;

        float density = getResources().getDisplayMetrics() != null
            ? getResources().getDisplayMetrics().density : 1f;
        float sp = Math.max(11f * density, Math.min(14.5f * density, w * 0.042f));
        textPaint.setTextSize(sp);

        String[] lines = new String[3];
        int lineCount = 0;
        float maxTextW = Math.max(40f * density, w * 0.80f);
        String rem = txt.trim();
        while (rem.length() > 0 && lineCount < 3) {
            int count = textPaint.breakText(rem, true, maxTextW, null);
            if (count <= 0) count = Math.min(rem.length(), 1);
            if (lineCount == 2 && count < rem.length()) {
                int cut = Math.max(1, count - 1);
                lines[lineCount++] = rem.substring(0, cut) + "…";
                break;
            }
            lines[lineCount++] = rem.substring(0, count);
            rem = rem.substring(count).trim();
        }
        if (lineCount == 0) return;

        float maxLineW = 0f;
        for (int i = 0; i < lineCount; i++) {
            float lw = textPaint.measureText(lines[i]);
            if (lw > maxLineW) maxLineW = lw;
        }
        float padX = 14f * density;
        float bw = Math.min(w - 16f * density, maxLineW + padX * 2f);
        float bh = lineCount == 1 ? (sp * 2.15f) : (lineCount == 2 ? (sp * 2.95f) : (sp * 3.80f));
        float bx = (w - bw) * 0.5f;
        float by = 8f * density;

        bubbleRect.set(bx, by, bx + bw, by + bh);
        float rad = lineCount >= 3 ? (16f * density) : (bh * 0.44f);
        bubblePaint.setColor(0xD80E2042);
        c.drawRoundRect(bubbleRect, rad, rad, bubblePaint);

        bubbleTail.reset();
        bubbleTail.moveTo(w * 0.5f - 6f * density, by + bh - 1f);
        bubbleTail.lineTo(w * 0.5f, by + bh + 7f * density);
        bubbleTail.lineTo(w * 0.5f + 6f * density, by + bh - 1f);
        bubbleTail.close();
        c.drawPath(bubbleTail, bubblePaint);

        bubbleStroke.setColor(0x887CE0FF);
        bubbleStroke.setStrokeWidth(Math.max(1.2f, 1.2f * density));
        c.drawRoundRect(bubbleRect, rad, rad, bubbleStroke);

        textPaint.setColor(0xFFF4F9FF);
        if (lineCount == 1) {
            c.drawText(lines[0], w * 0.5f, by + bh * 0.62f, textPaint);
        } else if (lineCount == 2) {
            c.drawText(lines[0], w * 0.5f, by + bh * 0.42f, textPaint);
            c.drawText(lines[1], w * 0.5f, by + bh * 0.78f, textPaint);
        } else {
            c.drawText(lines[0], w * 0.5f, by + bh * 0.28f, textPaint);
            c.drawText(lines[1], w * 0.5f, by + bh * 0.55f, textPaint);
            c.drawText(lines[2], w * 0.5f, by + bh * 0.82f, textPaint);
        }
    }

    // ───────────────────────── 资产懒加载 ─────────────────────────

    private void ensurePortraitLoaded() {
        if (portraitTried) return;
        portraitTried = true;
        Context c = getContext();
        if (c == null) return;
        AssetManager am = c.getAssets();
        bmpNeutral = loadAssetBitmap(am, "whale_portrait/neutral.png");
        bmpBlink = loadAssetBitmap(am, "whale_portrait/blink.png");
        bmpTalk = loadAssetBitmap(am, "whale_portrait/talk.png");
        bmpHappy = loadAssetBitmap(am, "whale_portrait/happy.png");
        bmpShy = loadAssetBitmap(am, "whale_portrait/shy.png");
    }

    private void ensureManifestLoaded() {
        if (manifestTried) return;
        manifestTried = true;
        Context c = getContext();
        if (c == null) {
            spriteManifest = WhaleSpriteManifest.empty();
            return;
        }
        String json = readAssetText(c.getAssets(), "whale_sprites/manifest.json");
        spriteManifest = WhaleSpriteManifest.parseJson(json);
    }

    private Bitmap loadSpriteSheet(String fileName) {
        if (fileName == null || fileName.length() == 0) return null;
        Bitmap cached = spriteCache.get(fileName);
        if (isUsable(cached)) return cached;
        Context c = getContext();
        if (c == null) return null;
        Bitmap bm = loadAssetBitmap(c.getAssets(), "whale_sprites/" + fileName);
        if (isUsable(bm)) {
            spriteCache.put(fileName, bm);
        }
        return bm;
    }

    private void ensureCustomLoaded() {
        if (customTried) return;
        customTried = true;
        Context c = getContext();
        if (c == null) return;
        File f = customAvatarFile(c);
        if (!f.exists() || !f.isFile()) return;
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(f.getAbsolutePath(), bounds);
            int sample = 1;
            int maxDim = Math.max(bounds.outWidth, bounds.outHeight);
            while (maxDim / sample > MAX_CUSTOM_DIM) {
                sample *= 2;
            }
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inSampleSize = sample;
            opts.inPreferredConfig = Bitmap.Config.ARGB_8888;
            bmpCustom = BitmapFactory.decodeFile(f.getAbsolutePath(), opts);
        } catch (Throwable ignored) {
            bmpCustom = null;
        }
    }

    private static Bitmap loadAssetBitmap(AssetManager am, String path) {
        InputStream in = null;
        try {
            in = am.open(path);
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inPreferredConfig = Bitmap.Config.ARGB_8888;
            return BitmapFactory.decodeStream(in, null, opts);
        } catch (Throwable ignored) {
            return null;
        } finally {
            if (in != null) {
                try { in.close(); } catch (Throwable ignored) { }
            }
        }
    }

    private static String readAssetText(AssetManager am, String path) {
        InputStream in = null;
        try {
            in = am.open(path);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) >= 0) {
                out.write(buf, 0, n);
            }
            return new String(out.toByteArray(), "UTF-8");
        } catch (Throwable ignored) {
            return "";
        } finally {
            if (in != null) {
                try { in.close(); } catch (Throwable ignored) { }
            }
        }
    }

    private static String normalizeStyle(String style) {
        if (style == null) return MODE_PORTRAIT;
        String s = style.trim().toLowerCase(Locale.US);
        if (MODE_CHIBI.equals(s)) return MODE_CHIBI;
        if (MODE_CUSTOM.equals(s)) return MODE_CUSTOM;
        return MODE_PORTRAIT;
    }

    private static boolean isUsable(Bitmap b) {
        return b != null && !b.isRecycled();
    }

    private static void recycleSafe(Bitmap b) {
        if (b != null && !b.isRecycled()) {
            try { b.recycle(); } catch (Throwable ignored) { }
        }
    }

    private static float clamp(float v, float lo, float hi) {
        if (v < lo) return lo;
        if (v > hi) return hi;
        return v;
    }

    private static int withAlpha(int color, int alpha) {
        int a = Math.max(0, Math.min(255, alpha));
        return (color & 0x00FFFFFF) | (a << 24);
    }
}
