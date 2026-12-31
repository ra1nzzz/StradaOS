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
        BOLT,
        // HanSpace 3.3 automotive chrome vector set (zero UI emojis)
        CLOSE,
        CHEVRON_D,
        HOME_DEST,
        WORK_DEST,
        SPLIT_SCREEN,
        LAYERS,
        TOOLBOX,
        SPEED_CAM,
        CLEAN,
        LOCK,
        UNLOCK,
        SUNROOF,
        WINDOWS,
        LYRICS,
        FLOAT_BALL,
        VOLUME_UP,
        VOLUME_DOWN,
        SHIELD,
        RADAR,
        CAR_TOP,
        SLIDERS,
        STAR,
        TARGET,
        PLUS,
        MINUS,
        EXIT_HOME,
        CHECK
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

            float size = Math.min(w, h);
            float ox = getPaddingLeft() + (w - size) * 0.5f;
            float oy = getPaddingTop() + (h - size) * 0.5f;
            float s = size / 24f;

            stroke.setColor(color);
            stroke.setStrokeWidth(Math.max(1.1f, strokeDp));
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
            case CLOSE:
                c.drawLine(6.5f, 6.5f, 17.5f, 17.5f, st);
                c.drawLine(17.5f, 6.5f, 6.5f, 17.5f, st);
                break;
            case CHEVRON_D:
                p.moveTo(6.5f, 9.5f);
                p.lineTo(12f, 15f);
                p.lineTo(17.5f, 9.5f);
                c.drawPath(p, st);
                break;
            case HOME_DEST:
                p.moveTo(4.5f, 11.2f);
                p.lineTo(12f, 4.5f);
                p.lineTo(19.5f, 11.2f);
                c.drawPath(p, st);
                p.reset();
                p.moveTo(6.8f, 10.5f);
                p.lineTo(6.8f, 19.2f);
                p.lineTo(17.2f, 19.2f);
                p.lineTo(17.2f, 10.5f);
                c.drawPath(p, st);
                c.drawLine(12f, 19.2f, 12f, 14.5f, st);
                break;
            case WORK_DEST:
                r.set(5.5f, 4.5f, 18.5f, 19.5f);
                c.drawRoundRect(r, 1.5f, 1.5f, st);
                c.drawLine(9f, 8.5f, 10.5f, 8.5f, st);
                c.drawLine(13.5f, 8.5f, 15f, 8.5f, st);
                c.drawLine(9f, 12.2f, 10.5f, 12.2f, st);
                c.drawLine(13.5f, 12.2f, 15f, 12.2f, st);
                c.drawLine(10.5f, 19.5f, 10.5f, 15.8f, st);
                c.drawLine(13.5f, 19.5f, 13.5f, 15.8f, st);
                break;
            case SPLIT_SCREEN:
                r.set(4f, 5.5f, 20f, 18.5f);
                c.drawRoundRect(r, 2f, 2f, st);
                c.drawLine(10f, 5.8f, 10f, 18.2f, st);
                break;
            case LAYERS:
                p.moveTo(12f, 4.5f);
                p.lineTo(19.5f, 8.5f);
                p.lineTo(12f, 12.5f);
                p.lineTo(4.5f, 8.5f);
                p.close();
                c.drawPath(p, st);
                p.reset();
                p.moveTo(4.5f, 12.5f);
                p.lineTo(12f, 16.5f);
                p.lineTo(19.5f, 12.5f);
                p.moveTo(4.5f, 16f);
                p.lineTo(12f, 20f);
                p.lineTo(19.5f, 16f);
                c.drawPath(p, st);
                break;
            case TOOLBOX:
                r.set(4.5f, 8f, 19.5f, 19f);
                c.drawRoundRect(r, 2f, 2f, st);
                p.moveTo(9f, 8f);
                p.lineTo(9f, 5.8f);
                p.quadTo(9f, 4.8f, 10f, 4.8f);
                p.lineTo(14f, 4.8f);
                p.quadTo(15f, 4.8f, 15f, 5.8f);
                p.lineTo(15f, 8f);
                c.drawPath(p, st);
                c.drawLine(4.8f, 12.8f, 19.2f, 12.8f, st);
                c.drawLine(10.5f, 12.8f, 13.5f, 12.8f, st);
                break;
            case SPEED_CAM:
                r.set(4.5f, 7.2f, 19.5f, 18.2f);
                c.drawRoundRect(r, 2.2f, 2.2f, st);
                p.moveTo(8.5f, 7.2f);
                p.lineTo(9.8f, 5.2f);
                p.lineTo(14.2f, 5.2f);
                p.lineTo(15.5f, 7.2f);
                c.drawPath(p, st);
                c.drawCircle(12f, 12.7f, 2.8f, st);
                break;
            case CLEAN:
                p.moveTo(12f, 4f);
                p.lineTo(13.6f, 9.6f);
                p.lineTo(19.2f, 11.2f);
                p.lineTo(13.6f, 12.8f);
                p.lineTo(12f, 18.4f);
                p.lineTo(10.4f, 12.8f);
                p.lineTo(4.8f, 11.2f);
                p.lineTo(10.4f, 9.6f);
                p.close();
                c.drawPath(p, st);
                c.drawCircle(17.8f, 6.2f, 1.0f, fl);
                break;
            case LOCK:
                r.set(6f, 10.5f, 18f, 19.5f);
                c.drawRoundRect(r, 2f, 2f, st);
                r.set(8.5f, 5f, 15.5f, 12f);
                c.drawArc(r, 180f, 180f, false, st);
                c.drawLine(8.5f, 8.5f, 8.5f, 10.5f, st);
                c.drawLine(15.5f, 8.5f, 15.5f, 10.5f, st);
                c.drawCircle(12f, 15f, 1.1f, fl);
                break;
            case UNLOCK:
                r.set(6f, 10.5f, 18f, 19.5f);
                c.drawRoundRect(r, 2f, 2f, st);
                r.set(8.5f, 5f, 15.5f, 12f);
                c.drawArc(r, 180f, 145f, false, st);
                c.drawLine(8.5f, 8.5f, 8.5f, 10.5f, st);
                c.drawCircle(12f, 15f, 1.1f, fl);
                break;
            case SUNROOF:
                r.set(5f, 6.5f, 19f, 17.5f);
                c.drawRoundRect(r, 2.5f, 2.5f, st);
                c.drawLine(5.5f, 11.5f, 18.5f, 11.5f, st);
                p.moveTo(9.5f, 15.2f);
                p.lineTo(12f, 13.0f);
                p.lineTo(14.5f, 15.2f);
                c.drawPath(p, st);
                break;
            case WINDOWS:
                p.moveTo(5.5f, 18.5f);
                p.lineTo(5.5f, 11f);
                p.lineTo(10.5f, 6f);
                p.lineTo(18.5f, 6f);
                p.lineTo(18.5f, 18.5f);
                p.close();
                c.drawPath(p, st);
                c.drawLine(6f, 13.5f, 18f, 13.5f, st);
                break;
            case LYRICS:
                c.drawLine(5f, 7f, 19f, 7f, st);
                c.drawLine(5f, 12f, 15f, 12f, st);
                c.drawLine(5f, 17f, 12f, 17f, st);
                c.drawCircle(17.5f, 16.5f, 2f, st);
                break;
            case FLOAT_BALL:
                c.drawCircle(12f, 12f, 7.5f, st);
                c.drawCircle(12f, 12f, 3.0f, fl);
                break;
            case VOLUME_UP:
                p.moveTo(4.5f, 9.8f);
                p.lineTo(8f, 9.8f);
                p.lineTo(12f, 6.2f);
                p.lineTo(12f, 17.8f);
                p.lineTo(8f, 14.2f);
                p.lineTo(4.5f, 14.2f);
                p.close();
                c.drawPath(p, st);
                c.drawLine(15.5f, 12f, 19.5f, 12f, st);
                c.drawLine(17.5f, 10f, 17.5f, 14f, st);
                break;
            case VOLUME_DOWN:
                p.moveTo(4.5f, 9.8f);
                p.lineTo(8f, 9.8f);
                p.lineTo(12f, 6.2f);
                p.lineTo(12f, 17.8f);
                p.lineTo(8f, 14.2f);
                p.lineTo(4.5f, 14.2f);
                p.close();
                c.drawPath(p, st);
                c.drawLine(15.5f, 12f, 19.5f, 12f, st);
                break;
            case SHIELD:
                p.moveTo(12f, 4.2f);
                p.lineTo(18.5f, 6.8f);
                p.lineTo(18.5f, 12.2f);
                p.cubicTo(18.5f, 16.2f, 15.6f, 18.8f, 12f, 20f);
                p.cubicTo(8.4f, 18.8f, 5.5f, 16.2f, 5.5f, 12.2f);
                p.lineTo(5.5f, 6.8f);
                p.close();
                c.drawPath(p, st);
                break;
            case RADAR:
                c.drawCircle(12f, 12f, 7.5f, st);
                c.drawCircle(12f, 12f, 3.8f, st);
                c.drawLine(12f, 12f, 17.2f, 6.8f, st);
                c.drawCircle(12f, 12f, 1.1f, fl);
                break;
            case CAR_TOP:
                r.set(7.5f, 4.2f, 16.5f, 19.8f);
                c.drawRoundRect(r, 3.6f, 3.6f, st);
                r.set(9.2f, 8.2f, 14.8f, 15.6f);
                c.drawRoundRect(r, 1.6f, 1.6f, st);
                c.drawLine(5.8f, 9.5f, 7.4f, 9.5f, st);
                c.drawLine(16.6f, 9.5f, 18.2f, 9.5f, st);
                break;
            case SLIDERS:
                c.drawLine(4.5f, 7.5f, 19.5f, 7.5f, st);
                c.drawCircle(9.5f, 7.5f, 2f, fl);
                c.drawLine(4.5f, 12f, 19.5f, 12f, st);
                c.drawCircle(15f, 12f, 2f, fl);
                c.drawLine(4.5f, 16.5f, 19.5f, 16.5f, st);
                c.drawCircle(10.5f, 16.5f, 2f, fl);
                break;
            case STAR:
                p.moveTo(12f, 4.2f);
                p.lineTo(14.3f, 9.1f);
                p.lineTo(19.6f, 9.8f);
                p.lineTo(15.7f, 13.5f);
                p.lineTo(16.7f, 18.8f);
                p.lineTo(12f, 16.2f);
                p.lineTo(7.3f, 18.8f);
                p.lineTo(8.3f, 13.5f);
                p.lineTo(4.4f, 9.8f);
                p.lineTo(9.7f, 9.1f);
                p.close();
                c.drawPath(p, filled ? fl : st);
                break;
            case TARGET:
                c.drawCircle(12f, 12f, 5.2f, st);
                c.drawCircle(12f, 12f, 1.3f, fl);
                c.drawLine(12f, 4f, 12f, 6.8f, st);
                c.drawLine(12f, 17.2f, 12f, 20f, st);
                c.drawLine(4f, 12f, 6.8f, 12f, st);
                c.drawLine(17.2f, 12f, 20f, 12f, st);
                break;
            case PLUS:
                c.drawLine(12f, 6f, 12f, 18f, st);
                c.drawLine(6f, 12f, 18f, 12f, st);
                break;
            case MINUS:
                c.drawLine(6f, 12f, 18f, 12f, st);
                break;
            case EXIT_HOME:
                p.moveTo(10f, 5.5f);
                p.lineTo(5.5f, 5.5f);
                p.lineTo(5.5f, 18.5f);
                p.lineTo(10f, 18.5f);
                c.drawPath(p, st);
                c.drawLine(10f, 12f, 19f, 12f, st);
                p.reset();
                p.moveTo(15.2f, 8.2f);
                p.lineTo(19.2f, 12f);
                p.lineTo(15.2f, 15.8f);
                c.drawPath(p, st);
                break;
            case CHECK:
                p.moveTo(5.5f, 12.2f);
                p.lineTo(10f, 16.8f);
                p.lineTo(18.8f, 7.5f);
                c.drawPath(p, st);
                break;
            default:
                break;
        }
    }

    // ───────────────────────── 发光流体蓝宝石语音球（底栏 44dp 核心） ─────────────────────────

    public static final class VoiceOrbView extends View {
        private float energy = 0f;
        private float smoothedEnergy = 0f;
        private String state = "idle";
        private int accentColor = 0xFF38BDF8;
        private boolean animating = false;
        private long startMs = SystemClock.uptimeMillis();

        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path clipCircle = new Path();
        private final RectF tmpRect = new RectF();
        private Shader orbShader;
        private Shader glowShader;
        private Shader specShader;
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
            // Keep Concept A sapphire-cyan identity; ignore default legacy StradaOS red
            int eff = (color == 0xFFFE3211 || (color & 0x00FFFFFF) == 0) ? 0xFF38BDF8 : (color | 0xFF000000);
            if (this.accentColor != eff) {
                this.accentColor = eff;
                lastColor = -1;
                invalidateCompat();
            }
        }

        private int activePrimary() {
            if ("error".equals(state)) return 0xFFFF5A6E;
            if ("realtime".equals(state) || "speaking".equals(state)) return 0xFF66E2FF;
            if ("listening".equals(state)) return 0xFF42CAFF;
            if ("thinking".equals(state)) return 0xFF7B96FF;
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
            float baseR = minDim * 0.40f;
            if (orbShader == null || lastSize != minDim || lastColor != pri) {
                lastSize = minDim;
                lastColor = pri;
                glowShader = new RadialGradient(cx, cy, minDim * 0.56f,
                    new int[]{withAlpha(pri, 0xAA), withAlpha(0xFF38BDF8, 0x3E), 0x00000000},
                    new float[]{0.0f, 0.58f, 1.0f}, Shader.TileMode.CLAMP);
                orbShader = new RadialGradient(cx - baseR * 0.24f, cy - baseR * 0.24f, baseR * 1.38f,
                    new int[]{0xFFF4FEFF, 0xFF8EF4FF, pri, 0xFF2563EB, 0xFF1D3B9E},
                    new float[]{0.0f, 0.24f, 0.50f, 0.80f, 1.0f}, Shader.TileMode.CLAMP);
                specShader = new RadialGradient(cx - baseR * 0.28f, cy - baseR * 0.32f, baseR * 0.72f,
                    new int[]{0xCCFFFFFF, 0x4CE0FCFF, 0x00FFFFFF},
                    new float[]{0.0f, 0.50f, 1.0f}, Shader.TileMode.CLAMP);
            }

            float t = (SystemClock.uptimeMillis() - startMs) / 1000f;
            smoothedEnergy += (energy - smoothedEnergy) * 0.24f;
            boolean liveVoice = "listening".equals(state) || "speaking".equals(state) || "realtime".equals(state);
            float pulse = (float) Math.sin(t * (liveVoice ? 4.2 : 1.6));
            float scale = 1.0f + pulse * 0.035f + smoothedEnergy * 0.11f;
            float r = baseR * scale;

            // 外层柔和蓝宝石光晕
            fill.setShader(glowShader);
            c.drawCircle(cx, cy, minDim * (0.47f + smoothedEnergy * 0.05f + pulse * 0.015f), fill);

            // 流体玻璃球主体
            fill.setShader(orbShader);
            c.drawCircle(cx, cy, r, fill);

            // 内部流光旋转波纹（Concept A 液态蓝宝石流体质感）
            int save = c.save();
            if (Build.VERSION.SDK_INT >= 18) {
                clipCircle.reset();
                clipCircle.addCircle(cx, cy, r, Path.Direction.CW);
                try { c.clipPath(clipCircle); } catch (Throwable ignored) { }
            }
            fill.setShader(null);
            float ang1 = t * (liveVoice ? 75f : 26f);
            c.save();
            c.rotate(ang1, cx, cy);
            fill.setColor(0x529CF4FF);
            tmpRect.set(cx - r * 0.92f, cy - r * 0.18f, cx + r * 0.92f, cy + r * 0.88f);
            c.drawOval(tmpRect, fill);
            c.restore();

            c.save();
            c.rotate(-ang1 * 0.65f + 45f, cx, cy);
            fill.setColor(0x467698FF);
            tmpRect.set(cx - r * 0.82f, cy - r * 0.72f, cx + r * 0.82f, cy + r * 0.20f);
            c.drawOval(tmpRect, fill);
            c.restore();

            // 顶部柔和高光折射
            fill.setShader(specShader);
            c.drawCircle(cx, cy, r, fill);
            fill.setShader(null);

            // 仅在语音聆听/播报/实时通话态浮现灵动声波条；待命态保持纯净流体光球
            if (liveVoice || "thinking".equals(state)) {
                stroke.setShader(null);
                stroke.setColor(0xF0FFFFFF);
                float barStroke = Math.max(1.8f, r * 0.10f);
                stroke.setStrokeWidth(barStroke);
                float step = r * 0.26f;
                for (int i = -2; i <= 2; i++) {
                    float dist = Math.abs(i) / 2.2f;
                    float wave = 0.5f + 0.5f * (float) Math.sin(t * 7.0f + i * 1.15f);
                    float amp = (0.18f + smoothedEnergy * 0.42f + wave * 0.26f) * (1.0f - dist * 0.55f);
                    float hh = Math.max(r * 0.08f, r * amp);
                    float bx = cx + i * step;
                    c.drawLine(bx, cy - hh, bx, cy + hh, stroke);
                }
            }
            c.restoreToCount(save);

            // 极细冰蓝微光轮廓（告别生硬粗白框）
            stroke.setShader(null);
            stroke.setColor(0x66C4F4FF);
            stroke.setStrokeWidth(Math.max(1f, minDim * 0.022f));
            c.drawCircle(cx, cy, r, stroke);

            if (animating && getVisibility() == VISIBLE && getWindowVisibility() == VISIBLE) {
                invalidateCompat();
            }
        }
    }

    // ───────────────────────── 弯曲发光青色频谱光带（Concept A 立绘腰部托弧） ─────────────────────────

    public static final class VoiceWaveView extends View {
        private static final int STEPS = 44;
        private static final int EQ_BARS = 19;

        private float energy = 0f;
        private float smoothed = 0f;
        private boolean active = false;
        private int accentColor = 0xFF56D8FF;
        private boolean animating = false;
        private long startMs = SystemClock.uptimeMillis();

        private final Paint ribbonPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint barPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path arcPath = new Path();
        private final RectF barRect = new RectF();
        private Shader glowShader;
        private Shader coreShader;
        private Shader underBloomShader;
        private int lastW = -1;
        private int lastH = -1;
        private int lastAccent = -1;

        public VoiceWaveView(Context context) {
            super(context);
            ribbonPaint.setStyle(Paint.Style.STROKE);
            ribbonPaint.setStrokeCap(Paint.Cap.ROUND);
            ribbonPaint.setStrokeJoin(Paint.Join.ROUND);
            barPaint.setStyle(Paint.Style.FILL);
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
            int eff = (color == 0xFFFE3211 || (color & 0x00FFFFFF) == 0) ? 0xFF56D8FF : (color | 0xFF000000);
            if (this.accentColor != eff) {
                this.accentColor = eff;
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

            if (lastW != w || lastH != h || lastAccent != accentColor || coreShader == null) {
                lastW = w;
                lastH = h;
                lastAccent = accentColor;
                glowShader = new LinearGradient(0f, 0f, w, 0f,
                    new int[]{0x00000000, withAlpha(accentColor, 0x7A), 0xCCA8F4FF, withAlpha(accentColor, 0x7A), 0x00000000},
                    new float[]{0f, 0.16f, 0.5f, 0.84f, 1f}, Shader.TileMode.CLAMP);
                coreShader = new LinearGradient(0f, 0f, w, 0f,
                    new int[]{0x00000000, withAlpha(accentColor, 0xD8), 0xFFF2FDFF, withAlpha(accentColor, 0xD8), 0x00000000},
                    new float[]{0f, 0.18f, 0.5f, 0.82f, 1f}, Shader.TileMode.CLAMP);
                underBloomShader = new RadialGradient(w * 0.5f, h * 0.56f, w * 0.44f,
                    new int[]{withAlpha(accentColor, 0x56), withAlpha(accentColor, 0x1A), 0x00000000},
                    new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP);
            }

            float target = active ? Math.max(0.45f, energy) : Math.max(0.24f, energy * 0.85f);
            smoothed += (target - smoothed) * 0.22f;
            float t = (SystemClock.uptimeMillis() - startMs) / 1000f;

            // 1. 底部青色柔光漫射（自然托起立绘腰部）
            barPaint.setShader(underBloomShader);
            c.drawRect(0f, 0f, w, h, barPaint);
            barPaint.setShader(null);

            // 2. 向下微弯的青色流光弧线（精准贴合立绘底弧）
            float edgeY = h * 0.14f;
            float dipY = h * 0.58f;
            buildArcPath(arcPath, w, edgeY, dipY, 0f, 0f);
            ribbonPaint.setShader(glowShader);
            ribbonPaint.setStrokeWidth(Math.max(5.5f, h * 0.20f));
            c.drawPath(arcPath, ribbonPaint);

            // 副微动光带
            buildArcPath(arcPath, w, edgeY, dipY, h * 0.06f * smoothed, t * 2.6f);
            ribbonPaint.setShader(glowShader);
            ribbonPaint.setStrokeWidth(Math.max(2.6f, h * 0.08f));
            c.drawPath(arcPath, ribbonPaint);

            // 核心冰白青弧线
            buildArcPath(arcPath, w, edgeY, dipY, 0f, 0f);
            ribbonPaint.setShader(coreShader);
            ribbonPaint.setStrokeWidth(Math.max(1.8f, h * 0.055f));
            c.drawPath(arcPath, ribbonPaint);

            // 3. 居中对称发光青白频谱竖条（Concept A 标志细节：修长高对比青白声波）
            float spanW = w * 0.42f;
            float barW = Math.max(2.0f, spanW / (EQ_BARS * 2.10f));
            float step = spanW / Math.max(1, EQ_BARS - 1);
            float startX = (w - spanW) * 0.5f;
            float maxBarH = h * (active ? 0.88f : 0.74f);
            for (int i = 0; i < EQ_BARS; i++) {
                float u = i / (float) (EQ_BARS - 1);
                float dist = Math.abs(u - 0.5f) * 2.0f; // 0 at center, 1 at edge
                float bell = (float) Math.pow(Math.max(0f, 1f - dist), 1.30);
                float osc = 0.60f + 0.40f * (float) Math.sin(t * (active ? 6.2f : 2.2f) + i * 0.85f);
                float bh = Math.max(barW * 1.6f, maxBarH * bell * (0.58f + 0.42f * smoothed * osc));
                float bx = startX + i * step;
                float normX = bx / (float) w;
                float cy = edgeY + (dipY - edgeY) * (4f * normX * (1f - normX));
                int barAlpha = Math.round(255f * (0.48f + 0.52f * bell));
                barPaint.setColor(withAlpha(dist < 0.40f ? 0xFFF2FEFF : 0xFF7CEEFF, barAlpha));
                barRect.set(bx - barW * 0.5f, cy - bh * 0.5f, bx + barW * 0.5f, cy + bh * 0.5f);
                c.drawRoundRect(barRect, barW * 0.5f, barW * 0.5f, barPaint);
            }

            if (animating && getVisibility() == VISIBLE && getWindowVisibility() == VISIBLE) {
                invalidateCompat();
            }
        }

        private static void buildArcPath(Path out, int w, float edgeY, float dipY, float rippleAmp, float phase) {
            out.reset();
            for (int i = 0; i <= STEPS; i++) {
                float u = i / (float) STEPS;
                float x = u * w;
                float parabola = 4f * u * (1f - u); // 0 at edges, 1 at center
                float y = edgeY + (dipY - edgeY) * parabola;
                if (rippleAmp > 0.01f) {
                    y += (float) Math.sin(u * Math.PI * 4.0 + phase) * rippleAmp * parabola;
                }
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
