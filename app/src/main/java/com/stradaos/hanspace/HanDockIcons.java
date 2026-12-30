package com.stradaos.hanspace;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.Build;
import android.os.SystemClock;
import android.view.View;

import java.util.Locale;

/**
 * HanSpace 3.0（Concept A · Fluid Glass）原生细线矢量图标库、发光语音球与底部流动青色声波。
 * 兼容 minSdk 16 / Java 8；零每帧对象分配风暴。
 */
public final class HanDockIcons {

    public enum IconKind {
        HOME,
        NAV,
        PHONE,
        CAR,
        APPS,
        MUSIC,
        SETTINGS,
        CHEVRON_L,
        CHEVRON_R,
        MORE,
        EXPAND,
        SEARCH,
        PLAY,
        PAUSE,
        PREV,
        NEXT,
        SHUFFLE,
        HEART,
        SEAT_VENT,
        SEAT_HEAT,
        AC_FAN,
        PALETTE,
        MIC,
        ARROW_STRAIGHT,
        ARROW_LEFT,
        ARROW_RIGHT,
        ARROW_UTURN,
        BOLT
    }

    private HanDockIcons() { }

    // ───────────────────────── 细线矢量图标视图 ─────────────────────────

    public static final class IconView extends View {
        private IconKind kind;
        private int color;
        private float strokeDp = 1.8f;
        private boolean filled = false;

        private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private final RectF rect = new RectF();

        public IconView(Context context) {
            this(context, IconKind.HOME, 0xFFFFFFFF);
        }

        public IconView(Context context, IconKind kind, int color) {
            super(context);
            this.kind = kind != null ? kind : IconKind.HOME;
            this.color = color;
            stroke.setStyle(Paint.Style.STROKE);
            stroke.setStrokeCap(Paint.Cap.ROUND);
            stroke.setStrokeJoin(Paint.Join.ROUND);
            fill.setStyle(Paint.Style.FILL);
        }

        public void setIcon(IconKind kind) {
            this.kind = kind != null ? kind : IconKind.HOME;
            invalidate();
        }

        public IconKind getIcon() {
            return kind;
        }

        public void setColor(int color) {
            this.color = color;
            invalidate();
        }

        public void setStrokeDp(float dp) {
            this.strokeDp = dp > 0.5f ? dp : 1.8f;
            invalidate();
        }

        public void setFilled(boolean filled) {
            this.filled = filled;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas c) {
            super.onDraw(c);
            int w = getWidth() - getPaddingLeft() - getPaddingRight();
            int h = getHeight() - getPaddingTop() - getPaddingBottom();
            if (w <= 0 || h <= 0) return;

            float density = getResources().getDisplayMetrics() != null
                ? getResources().getDisplayMetrics().density : 1f;
            float size = Math.min(w, h);
            float ox = getPaddingLeft() + (w - size) * 0.5f;
            float oy = getPaddingTop() + (h - size) * 0.5f;
            float s = size / 24f;

            stroke.setColor(color);
            stroke.setStrokeWidth(Math.max(1.2f, strokeDp * density) / Math.max(0.25f, s));
            fill.setColor(color);

            int save = c.save();
            c.translate(ox, oy);
            c.scale(s, s);
            drawGlyph(c, kind, stroke, fill, path, rect, filled);
            c.restoreToCount(save);
        }
    }

    private static void drawGlyph(Canvas c, IconKind k, Paint st, Paint fl, Path p, RectF r, boolean filled) {
        p.reset();
        switch (k) {
            case HOME:
                p.moveTo(4f, 11f);
                p.lineTo(12f, 4f);
                p.lineTo(20f, 11f);
                c.drawPath(p, st);
                p.reset();
                p.moveTo(6.5f, 10.5f);
                p.lineTo(6.5f, 19.5f);
                p.lineTo(17.5f, 19.5f);
                p.lineTo(17.5f, 10.5f);
                c.drawPath(p, st);
                break;
            case NAV:
                p.moveTo(4f, 11.5f);
                p.lineTo(19.5f, 4.5f);
                p.lineTo(12.5f, 20f);
                p.lineTo(10.8f, 13.2f);
                p.close();
                c.drawPath(p, filled ? fl : st);
                break;
            case PHONE:
                p.moveTo(7.2f, 4.5f);
                p.lineTo(9.8f, 8.2f);
                p.lineTo(8.0f, 10.4f);
                p.cubicTo(9.2f, 13.0f, 11.0f, 14.8f, 13.6f, 16.0f);
                p.lineTo(15.8f, 14.2f);
                p.lineTo(19.5f, 16.8f);
                p.cubicTo(19.0f, 19.6f, 15.8f, 20.5f, 13.0f, 19.2f);
                p.cubicTo(8.8f, 17.4f, 6.6f, 15.2f, 4.8f, 11.0f);
                p.cubicTo(3.5f, 8.2f, 4.4f, 5.0f, 7.2f, 4.5f);
                c.drawPath(p, filled ? fl : st);
                break;
            case CAR:
                p.moveTo(5f, 12.5f);
                p.lineTo(7.2f, 7.5f);
                p.lineTo(16.8f, 7.5f);
                p.lineTo(19f, 12.5f);
                p.lineTo(20f, 13.2f);
                p.lineTo(20f, 17.5f);
                p.lineTo(4f, 17.5f);
                p.lineTo(4f, 13.2f);
                p.close();
                c.drawPath(p, st);
                c.drawLine(5.5f, 12.5f, 18.5f, 12.5f, st);
                c.drawCircle(7.8f, 15.2f, 0.9f, fl);
                c.drawCircle(16.2f, 15.2f, 0.9f, fl);
                c.drawLine(6.2f, 17.5f, 6.2f, 19.2f, st);
                c.drawLine(17.8f, 17.5f, 17.8f, 19.2f, st);
                break;
            case APPS:
                for (int gy = 0; gy < 2; gy++) {
                    for (int gx = 0; gx < 2; gx++) {
                        float rx = 5f + gx * 8.5f;
                        float ry = 5f + gy * 8.5f;
                        r.set(rx, ry, rx + 5.5f, ry + 5.5f);
                        c.drawRoundRect(r, 1.5f, 1.5f, filled ? fl : st);
                    }
                }
                break;
            case MUSIC:
                p.moveTo(9.5f, 16.5f);
                p.lineTo(9.5f, 6.2f);
                p.lineTo(18.5f, 4.5f);
                p.lineTo(18.5f, 14.8f);
                c.drawPath(p, st);
                c.drawCircle(7.3f, 16.8f, 2.3f, st);
                c.drawCircle(16.3f, 15.1f, 2.3f, st);
                break;
            case SETTINGS:
                c.drawCircle(12f, 12f, 3.2f, st);
                for (int i = 0; i < 8; i++) {
                    double a = i * (Math.PI / 4.0);
                    float x1 = 12f + (float) Math.cos(a) * 6.0f;
                    float y1 = 12f + (float) Math.sin(a) * 6.0f;
                    float x2 = 12f + (float) Math.cos(a) * 8.6f;
                    float y2 = 12f + (float) Math.sin(a) * 8.6f;
                    c.drawLine(x1, y1, x2, y2, st);
                }
                c.drawCircle(12f, 12f, 6.0f, st);
                break;
            case CHEVRON_L:
                p.moveTo(15f, 6f);
                p.lineTo(9f, 12f);
                p.lineTo(15f, 18f);
                c.drawPath(p, st);
                break;
            case CHEVRON_R:
                p.moveTo(9f, 6f);
                p.lineTo(15f, 12f);
                p.lineTo(9f, 18f);
                c.drawPath(p, st);
                break;
            case MORE:
                c.drawCircle(6f, 12f, 1.5f, fl);
                c.drawCircle(12f, 12f, 1.5f, fl);
                c.drawCircle(18f, 12f, 1.5f, fl);
                break;
            case EXPAND:
                p.moveTo(14f, 5f);
                p.lineTo(19f, 5f);
                p.lineTo(19f, 10f);
                p.moveTo(19f, 5f);
                p.lineTo(13.5f, 10.5f);
                p.moveTo(10f, 19f);
                p.lineTo(5f, 19f);
                p.lineTo(5f, 14f);
                p.moveTo(5f, 19f);
                p.lineTo(10.5f, 13.5f);
                c.drawPath(p, st);
                break;
            case SEARCH:
                c.drawCircle(10.8f, 10.8f, 5.8f, st);
                c.drawLine(15.2f, 15.2f, 19.5f, 19.5f, st);
                break;
            case PLAY:
                p.moveTo(8f, 5.5f);
                p.lineTo(18.5f, 12f);
                p.lineTo(8f, 18.5f);
                p.close();
                c.drawPath(p, fl);
                break;
            case PAUSE:
                r.set(7.2f, 5.5f, 10.2f, 18.5f);
                c.drawRoundRect(r, 1f, 1f, fl);
                r.set(13.8f, 5.5f, 16.8f, 18.5f);
                c.drawRoundRect(r, 1f, 1f, fl);
                break;
            case PREV:
                c.drawLine(6.8f, 6f, 6.8f, 18f, st);
                p.moveTo(17.5f, 6f);
                p.lineTo(9.2f, 12f);
                p.lineTo(17.5f, 18f);
                p.close();
                c.drawPath(p, fl);
                break;
            case NEXT:
                c.drawLine(17.2f, 6f, 17.2f, 18f, st);
                p.moveTo(6.5f, 6f);
                p.lineTo(14.8f, 12f);
                p.lineTo(6.5f, 18f);
                p.close();
                c.drawPath(p, fl);
                break;
            case SHUFFLE:
                p.moveTo(4f, 7.5f);
                p.cubicTo(9f, 7.5f, 11f, 16.5f, 18.5f, 16.5f);
                p.moveTo(4f, 16.5f);
                p.cubicTo(9f, 16.5f, 11f, 7.5f, 18.5f, 7.5f);
                p.moveTo(16.2f, 5.2f);
                p.lineTo(19f, 7.5f);
                p.lineTo(16.2f, 9.8f);
                p.moveTo(16.2f, 14.2f);
                p.lineTo(19f, 16.5f);
                p.lineTo(16.2f, 18.8f);
                c.drawPath(p, st);
                break;
            case HEART:
                p.moveTo(12f, 19.2f);
                p.cubicTo(5f, 14.6f, 3.8f, 10.6f, 5.2f, 7.6f);
                p.cubicTo(6.5f, 5.0f, 10.0f, 5.0f, 12f, 8.0f);
                p.cubicTo(14.0f, 5.0f, 17.5f, 5.0f, 18.8f, 7.6f);
                p.cubicTo(20.2f, 10.6f, 19f, 14.6f, 12f, 19.2f);
                p.close();
                c.drawPath(p, filled ? fl : st);
                break;
            case SEAT_VENT:
                p.moveTo(8f, 6f);
                p.lineTo(10f, 14f);
                p.lineTo(18f, 14f);
                c.drawPath(p, st);
                c.drawLine(6f, 17.5f, 18f, 17.5f, st);
                p.reset();
                p.moveTo(12f, 10f);
                p.quadTo(14f, 8f, 16f, 10f);
                p.moveTo(12f, 6.5f);
                p.quadTo(14f, 4.5f, 16f, 6.5f);
                c.drawPath(p, st);
                break;
            case SEAT_HEAT:
                p.moveTo(6.5f, 15.5f);
                p.lineTo(8.5f, 19f);
                p.lineTo(17.5f, 19f);
                c.drawPath(p, st);
                for (int i = 0; i < 3; i++) {
                    float wx = 8.5f + i * 3.5f;
                    p.reset();
                    p.moveTo(wx, 14f);
                    p.quadTo(wx - 1.5f, 11.5f, wx, 9.5f);
                    p.quadTo(wx + 1.5f, 7.5f, wx, 5.5f);
                    c.drawPath(p, st);
                }
                break;
            case AC_FAN:
                c.drawCircle(12f, 12f, 1.8f, fl);
                for (int i = 0; i < 3; i++) {
                    c.save();
                    c.rotate(i * 120f, 12f, 12f);
                    p.reset();
                    p.moveTo(12f, 10.2f);
                    p.cubicTo(14.8f, 8.2f, 15.2f, 4.5f, 12f, 4.5f);
                    p.cubicTo(9.4f, 4.5f, 9.4f, 8.5f, 12f, 10.2f);
                    c.drawPath(p, st);
                    c.restore();
                }
                break;
            case PALETTE:
                p.moveTo(12f, 4.5f);
                p.cubicTo(17.2f, 4.5f, 20f, 8.2f, 19.6f, 12.2f);
                p.cubicTo(19.3f, 14.8f, 16.5f, 14.2f, 15.2f, 15.5f);
                p.cubicTo(14.0f, 16.8f, 15.2f, 19.5f, 12f, 19.5f);
                p.cubicTo(7.2f, 19.5f, 4.4f, 16.0f, 4.4f, 12f);
                p.cubicTo(4.4f, 7.8f, 7.6f, 4.5f, 12f, 4.5f);
                p.close();
                c.drawPath(p, st);
                c.drawCircle(8.6f, 11.2f, 1.1f, fl);
                c.drawCircle(11.6f, 8.5f, 1.1f, fl);
                c.drawCircle(15.2f, 10.2f, 1.1f, fl);
                break;
            case MIC:
                r.set(9f, 4.5f, 15f, 13.5f);
                c.drawRoundRect(r, 3f, 3f, st);
                r.set(6.5f, 9f, 17.5f, 16f);
                c.drawArc(r, 0f, 180f, false, st);
                c.drawLine(12f, 16f, 12f, 19.5f, st);
                c.drawLine(8.8f, 19.5f, 15.2f, 19.5f, st);
                break;
            case ARROW_STRAIGHT:
                c.drawLine(12f, 19.5f, 12f, 5.5f, st);
                p.moveTo(7.5f, 10f);
                p.lineTo(12f, 5.2f);
                p.lineTo(16.5f, 10f);
                c.drawPath(p, st);
                break;
            case ARROW_LEFT:
                p.moveTo(15.5f, 19.5f);
                p.lineTo(15.5f, 11f);
                p.quadTo(15.5f, 7.5f, 11.5f, 7.5f);
                p.lineTo(6f, 7.5f);
                p.moveTo(9.8f, 4.5f);
                p.lineTo(5.8f, 7.5f);
                p.lineTo(9.8f, 10.5f);
                c.drawPath(p, st);
                break;
            case ARROW_RIGHT:
                p.moveTo(8.5f, 19.5f);
                p.lineTo(8.5f, 11f);
                p.quadTo(8.5f, 7.5f, 12.5f, 7.5f);
                p.lineTo(18f, 7.5f);
                p.moveTo(14.2f, 4.5f);
                p.lineTo(18.2f, 7.5f);
                p.lineTo(14.2f, 10.5f);
                c.drawPath(p, st);
                break;
            case ARROW_UTURN:
                p.moveTo(17f, 19.5f);
                p.lineTo(17f, 9.5f);
                p.cubicTo(17f, 4.8f, 8.5f, 4.8f, 8.5f, 9.5f);
                p.lineTo(8.5f, 16.5f);
                p.moveTo(5.2f, 13.2f);
                p.lineTo(8.5f, 16.8f);
                p.lineTo(11.8f, 13.2f);
                c.drawPath(p, st);
                break;
            case BOLT:
                p.moveTo(13.5f, 3.5f);
                p.lineTo(6.5f, 13f);
                p.lineTo(12f, 13f);
                p.lineTo(10.5f, 20.5f);
                p.lineTo(17.5f, 11f);
                p.lineTo(12f, 11f);
                p.close();
                c.drawPath(p, st);
                break;
            default:
                break;
        }
    }

    // ───────────────────────── 发光语音球（底栏 44dp 核心） ─────────────────────────

    public static final class VoiceOrbView extends View {
        private float energy = 0f;
        private float smoothedEnergy = 0f;
        private String state = "idle";
        private int accentColor = 0xFF38BDF8;
        private boolean animating = false;
        private long startMs = SystemClock.uptimeMillis();

        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path glyphPath = new Path();
        private final RectF tmpRect = new RectF();
        private Shader orbShader;
        private Shader glowShader;
        private int lastSize = -1;
        private int lastColor = -1;

        public VoiceOrbView(Context context) {
            super(context);
            stroke.setStyle(Paint.Style.STROKE);
            stroke.setStrokeCap(Paint.Cap.ROUND);
            stroke.setStrokeJoin(Paint.Join.ROUND);
        }

        public void setEnergy(float rms) {
            float e = Math.max(0f, Math.min(1f, (!Float.isNaN(rms) && !Float.isInfinite(rms)) ? rms : 0f));
            this.energy = e;
            ensureLoop();
        }

        public void setState(String state) {
            String next = state != null ? state.trim().toLowerCase(Locale.US) : "idle";
            if (!next.equals(this.state)) {
                this.state = next;
                lastColor = -1;
                ensureLoop();
            }
        }

        public void setAccentColor(int color) {
            if (this.accentColor != color) {
                this.accentColor = color;
                lastColor = -1;
                invalidateCompat();
            }
        }

        private int activePrimary() {
            if ("error".equals(state)) return 0xFFFF5A6E;
            if ("realtime".equals(state) || "speaking".equals(state)) return 0xFF56D8FF;
            if ("listening".equals(state)) return 0xFF38BDF8;
            if ("thinking".equals(state)) return 0xFF818CF8;
            return accentColor;
        }

        @Override
        protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            ensureLoop();
        }

        @Override
        protected void onDetachedFromWindow() {
            animating = false;
            super.onDetachedFromWindow();
        }

        @Override
        protected void onVisibilityChanged(View changedView, int visibility) {
            super.onVisibilityChanged(changedView, visibility);
            if (visibility == VISIBLE && getWindowVisibility() == VISIBLE) ensureLoop();
            else animating = false;
        }

        private void ensureLoop() {
            if (getVisibility() == VISIBLE && getWindowVisibility() == VISIBLE) {
                animating = true;
                invalidateCompat();
            }
        }

        private void invalidateCompat() {
            if (Build.VERSION.SDK_INT >= 16) postInvalidateOnAnimation();
            else invalidate();
        }

        @Override
        protected void onDraw(Canvas c) {
            super.onDraw(c);
            int w = getWidth();
            int h = getHeight();
            if (w <= 0 || h <= 0) return;

            float cx = w * 0.5f;
            float cy = h * 0.5f;
            int minDim = Math.min(w, h);
            int pri = activePrimary();
            if (orbShader == null || lastSize != minDim || lastColor != pri) {
                lastSize = minDim;
                lastColor = pri;
                float r = minDim * 0.36f;
                glowShader = new RadialGradient(cx, cy, minDim * 0.50f,
                    new int[]{withAlpha(pri, 0x99), withAlpha(pri, 0x26), 0x00000000},
                    new float[]{0.0f, 0.55f, 1.0f}, Shader.TileMode.CLAMP);
                orbShader = new RadialGradient(cx - r * 0.25f, cy - r * 0.28f, r * 1.35f,
                    new int[]{0xFFE6FAFF, pri, 0xFF1442A8},
                    new float[]{0.0f, 0.52f, 1.0f}, Shader.TileMode.CLAMP);
            }

            float t = (SystemClock.uptimeMillis() - startMs) / 1000f;
            smoothedEnergy += (energy - smoothedEnergy) * 0.25f;
            float pulse = (float) Math.sin(t * ("listening".equals(state) || "speaking".equals(state) || "realtime".equals(state) ? 4.2 : 1.8));
            float scale = 1.0f + pulse * 0.045f + smoothedEnergy * 0.14f;

            // 外层柔光晕
            fill.setShader(glowShader);
            c.drawCircle(cx, cy, minDim * (0.44f + smoothedEnergy * 0.06f + pulse * 0.02f), fill);

            // 玻璃光球主体
            float r = minDim * 0.35f * scale;
            fill.setShader(orbShader);
            c.drawCircle(cx, cy, r, fill);

            // 玻璃边缘高光环
            stroke.setShader(null);
            stroke.setColor(0xB8FFFFFF);
            stroke.setStrokeWidth(Math.max(1.2f, minDim * 0.025f));
            c.drawCircle(cx, cy, r, stroke);

            // 居中细线麦克风/声波图标
            float gs = r * 0.095f;
            int save = c.save();
            c.translate(cx - 12f * gs, cy - 12f * gs);
            c.scale(gs, gs);
            stroke.setColor(0xFFFFFFFF);
            stroke.setStrokeWidth(2.1f);
            fill.setShader(null);
            fill.setColor(0xFFFFFFFF);
            if ("speaking".equals(state) || "realtime".equals(state)) {
                float a = 2.5f + smoothedEnergy * 5.0f;
                c.drawLine(6f, 12f - a * 0.6f, 6f, 12f + a * 0.6f, stroke);
                c.drawLine(10f, 12f - a * 1.1f, 10f, 12f + a * 1.1f, stroke);
                c.drawLine(14f, 12f - a * 0.9f, 14f, 12f + a * 0.9f, stroke);
                c.drawLine(18f, 12f - a * 0.5f, 18f, 12f + a * 0.5f, stroke);
            } else {
                drawGlyph(c, IconKind.MIC, stroke, fill, glyphPath, tmpRect, false);
            }
            c.restoreToCount(save);

            if (animating && getVisibility() == VISIBLE && getWindowVisibility() == VISIBLE) {
                invalidateCompat();
            }
        }
    }

    // ───────────────────────── 流动青色水平声波（Concept A 立绘底部） ─────────────────────────

    public static final class VoiceWaveView extends View {
        private static final int STEPS = 48;

        private float energy = 0f;
        private float smoothed = 0f;
        private boolean active = false;
        private int accentColor = 0xFF56D8FF;
        private boolean animating = false;
        private long startMs = SystemClock.uptimeMillis();

        private final Paint ribbonPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path wavePath = new Path();
        private Shader glowShader;
        private Shader coreShader;
        private int lastW = -1;
        private int lastAccent = -1;

        public VoiceWaveView(Context context) {
            super(context);
            ribbonPaint.setStyle(Paint.Style.STROKE);
            ribbonPaint.setStrokeCap(Paint.Cap.ROUND);
            ribbonPaint.setStrokeJoin(Paint.Join.ROUND);
        }

        public void setEnergy(float rms) {
            this.energy = Math.max(0f, Math.min(1f, (!Float.isNaN(rms) && !Float.isInfinite(rms)) ? rms : 0f));
            ensureLoop();
        }

        public void setActive(boolean active) {
            this.active = active;
            ensureLoop();
        }

        public void setAccentColor(int color) {
            if (this.accentColor != color) {
                this.accentColor = color;
                lastAccent = -1;
                invalidateCompat();
            }
        }

        @Override
        protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            ensureLoop();
        }

        @Override
        protected void onDetachedFromWindow() {
            animating = false;
            super.onDetachedFromWindow();
        }

        @Override
        protected void onVisibilityChanged(View changedView, int visibility) {
            super.onVisibilityChanged(changedView, visibility);
            if (visibility == VISIBLE && getWindowVisibility() == VISIBLE) ensureLoop();
            else animating = false;
        }

        private void ensureLoop() {
            if (getVisibility() == VISIBLE && getWindowVisibility() == VISIBLE) {
                animating = true;
                invalidateCompat();
            }
        }

        private void invalidateCompat() {
            if (Build.VERSION.SDK_INT >= 16) postInvalidateOnAnimation();
            else invalidate();
        }

        @Override
        protected void onDraw(Canvas c) {
            super.onDraw(c);
            int w = getWidth();
            int h = getHeight();
            if (w <= 4 || h <= 4) return;

            if (lastW != w || lastAccent != accentColor || coreShader == null) {
                lastW = w;
                lastAccent = accentColor;
                glowShader = new LinearGradient(0f, 0f, w, 0f,
                    new int[]{0x00000000, withAlpha(accentColor, 0x70), 0xB89EEBFF, withAlpha(accentColor, 0x70), 0x00000000},
                    new float[]{0f, 0.2f, 0.5f, 0.8f, 1f}, Shader.TileMode.CLAMP);
                coreShader = new LinearGradient(0f, 0f, w, 0f,
                    new int[]{0x00000000, withAlpha(accentColor, 0xD0), 0xFFF2FCFF, withAlpha(accentColor, 0xD0), 0x00000000},
                    new float[]{0f, 0.22f, 0.5f, 0.78f, 1f}, Shader.TileMode.CLAMP);
            }

            float target = active ? Math.max(0.28f, energy) : Math.max(0.08f, energy * 0.85f);
            smoothed += (target - smoothed) * 0.22f;
            float t = (SystemClock.uptimeMillis() - startMs) / 1000f;
            float midY = h * 0.5f;
            float maxAmp = h * 0.42f * smoothed;

            // 外层宽光晕带
            buildWavePath(wavePath, w, midY, maxAmp * 1.15f, t * 2.8f, 2.2f);
            ribbonPaint.setShader(glowShader);
            ribbonPaint.setStrokeWidth(Math.max(4f, h * 0.16f));
            c.drawPath(wavePath, ribbonPaint);

            // 中层交错副波
            buildWavePath(wavePath, w, midY, -maxAmp * 0.72f, t * 3.6f + 1.4f, 3.1f);
            ribbonPaint.setShader(glowShader);
            ribbonPaint.setStrokeWidth(Math.max(2f, h * 0.08f));
            c.drawPath(wavePath, ribbonPaint);

            // 核心高亮细波
            buildWavePath(wavePath, w, midY, maxAmp * 0.90f, t * 3.2f + 0.5f, 2.6f);
            ribbonPaint.setShader(coreShader);
            ribbonPaint.setStrokeWidth(Math.max(1.8f, h * 0.055f));
            c.drawPath(wavePath, ribbonPaint);

            if (animating && getVisibility() == VISIBLE && getWindowVisibility() == VISIBLE) {
                invalidateCompat();
            }
        }

        private static void buildWavePath(Path out, int w, float midY, float amp, float phase, float cycles) {
            out.reset();
            for (int i = 0; i <= STEPS; i++) {
                float u = i / (float) STEPS;
                float x = u * w;
                float env = (float) Math.sin(u * Math.PI);
                env = env * env;
                float y = midY + (float) Math.sin(u * Math.PI * 2.0 * cycles + phase) * amp * env;
                if (i == 0) out.moveTo(x, y);
                else out.lineTo(x, y);
            }
        }
    }

    private static int withAlpha(int color, int alpha) {
        int a = Math.max(0, Math.min(255, alpha));
        return (color & 0x00FFFFFF) | (a << 24);
    }
}
