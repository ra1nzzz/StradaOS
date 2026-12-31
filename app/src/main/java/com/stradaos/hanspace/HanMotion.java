package com.stradaos.hanspace;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.AnimatorSet;
import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.provider.Settings;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.animation.Interpolator;
import android.widget.HorizontalScrollView;
import android.widget.SeekBar;
import android.widget.TextView;

/**
 * HanSpace Canonical Motion System (L1 Single Source of Truth, Apple HIG-calibrated).
 *
 * Design principles:
 * 1. One shared motion language across every screen, sheet, drawer, card, number, and button.
 * 2. GPU-composited properties only (translationX/Y, scaleX/Y, alpha) — zero layout thrashing.
 * 3. Property-scoped animator ownership: press feedback, number rolling, confirmation pulses,
 *    and error nudges run on dedicated ObjectAnimator slots so they never cancel visibility or
 *    semantic transitions on the same view.
 * 4. Separate Reduce Motion policies:
 *    - System ANIMATOR_DURATION_SCALE == 0: synchronous terminal state + immediate completion callback.
 *    - HanSpace "lite_static": restrained opacity-only crossfade (zero spatial displacement).
 * 5. 1:1 interruptible DrawerDragHelper with DOWN-origin arbitration, active pointer tracking,
 *    axis locking, mid-flight takeover rebasing, and reverse-fling cancellation.
 *
 * Layer contract: L1 — depends ONLY on L0 {@link HanPrefs}. Pure Java 8 / minSdk 16 compatible.
 */
public final class HanMotion {

    private HanMotion() { }

    // ── Canonical Durations (ms) ──
    public static final long DUR_PRESS_DOWN   = 95L;
    public static final long DUR_PRESS_UP     = 200L;
    public static final long DUR_MICRO        = 140L;
    public static final long DUR_CONTENT      = 175L;
    public static final long DUR_ENTER        = 240L;
    public static final long DUR_EXIT         = 165L;
    public static final long DUR_DRAWER_ENTER = 270L;
    public static final long DUR_DRAWER_EXIT  = 185L;
    public static final long DUR_REDUCED      = 75L;
    public static final long MIN_CONFIRM_DWELL_MS = 350L;

    // ── Closed-Form Damped Harmonic Oscillator (ported from MagicView AnalyticSpring1D.cs) ──

    public static final SpringSpec SPRING_PILL_LEAD  = new SpringSpec(0.18, 0.04);
    public static final SpringSpec SPRING_PILL_TRAIL = new SpringSpec(0.30, 0.12);
    public static final SpringSpec SPRING_SWITCH     = new SpringSpec(0.22, 0.14);
    public static final SpringSpec SPRING_SNAP       = new SpringSpec(0.20, 0.06);

    /** Closed-form damped harmonic oscillator specification (durationSeconds, bounce). */
    public static final class SpringSpec {
        public final double durationSeconds;
        public final double bounce;

        public SpringSpec(double durationSeconds, double bounce) {
            this.durationSeconds = (isFinite(durationSeconds) && durationSeconds > 0.0) ? durationSeconds : 0.0;
            this.bounce = isFinite(bounce) ? Math.max(-0.95, Math.min(0.95, bounce)) : 0.0;
        }

        public double omega() {
            return durationSeconds > 1e-6 ? (2.0 * Math.PI / durationSeconds) : 0.0;
        }

        public double zeta() {
            return bounce >= 0.0
                ? Math.max(0.05, 1.0 - bounce)
                : 1.0 / Math.max(0.05, 1.0 + bounce);
        }

        /** Evaluates exact next (position, velocity) into out[0..1]. */
        public void sample(double pos, double vel, double target, double dt, double[] out) {
            if (!isFinite(target)) {
                out[0] = 0.0;
                out[1] = 0.0;
                return;
            }
            if (durationSeconds <= 1e-6 || !isFinite(pos) || !isFinite(vel)) {
                out[0] = target;
                out[1] = 0.0;
                return;
            }
            if (!isFinite(dt) || dt <= 0.0) {
                out[0] = pos;
                out[1] = vel;
                return;
            }
            double w = omega();
            double z = zeta();
            double x0 = pos - target;
            double x, v;
            if (Math.abs(z - 1.0) < 1e-4) {
                double e = Math.exp(-w * dt);
                double c = vel + w * x0;
                x = (x0 + c * dt) * e;
                v = (vel - w * c * dt) * e;
            } else if (z < 1.0) {
                double wd = w * Math.sqrt(1.0 - z * z);
                double e = Math.exp(-z * w * dt);
                double b = (vel + z * w * x0) / wd;
                double cos = Math.cos(wd * dt);
                double sin = Math.sin(wd * dt);
                x = e * (x0 * cos + b * sin);
                v = e * ((b * wd - x0 * z * w) * cos - (x0 * wd + b * z * w) * sin);
            } else {
                double s = Math.sqrt(z * z - 1.0);
                double r1 = -w * (z - s);
                double r2 = -w * (z + s);
                double c2 = (vel - r1 * x0) / (r2 - r1);
                double c1 = x0 - c2;
                double e1 = Math.exp(r1 * dt);
                double e2 = Math.exp(r2 * dt);
                x = c1 * e1 + c2 * e2;
                v = c1 * r1 * e1 + c2 * r2 * e2;
            }
            double resPos = target + x;
            if (!isFinite(resPos) || !isFinite(v)) {
                out[0] = target;
                out[1] = 0.0;
            } else {
                out[0] = resPos;
                out[1] = v;
            }
        }
    }

    private static boolean isFinite(double v) {
        return !Double.isNaN(v) && !Double.isInfinite(v);
    }

    /** Interruptible 1D analytical spring; {@link #retarget(double)} preserves live velocity. */
    public static final class AnalyticSpring1D {
        private double pos;
        private double vel;
        private double target;
        private boolean settled;
        private final double posEps;
        private final double velEps;
        private final double[] sampleBuf = new double[2];

        private AnalyticSpring1D(double value, double posEps, double velEps) {
            double safeVal = isFinite(value) ? value : 0.0;
            this.pos = safeVal;
            this.vel = 0.0;
            this.target = safeVal;
            this.settled = true;
            this.posEps = (isFinite(posEps) && posEps > 0.0) ? posEps : 0.0015;
            this.velEps = (isFinite(velEps) && velEps > 0.0) ? velEps : 0.015;
        }

        public static AnalyticSpring1D create(double value, double posEps, double velEps) {
            return new AnalyticSpring1D(value, posEps, velEps);
        }

        public static AnalyticSpring1D normalized(double value) {
            return new AnalyticSpring1D(value, 0.0015, 0.015);
        }

        public double getPos() { return pos; }
        public double getVel() { return vel; }
        public double getTarget() { return target; }
        public boolean isSettled() { return settled; }

        public void snap(double value) {
            double safeVal = isFinite(value) ? value : 0.0;
            this.pos = safeVal;
            this.vel = 0.0;
            this.target = safeVal;
            this.settled = true;
        }

        public void retarget(double nextTarget) {
            if (!isFinite(nextTarget)) return;
            this.target = nextTarget;
            if (Math.abs(pos - nextTarget) > posEps || Math.abs(vel) > velEps) {
                this.settled = false;
            } else {
                this.pos = nextTarget;
                this.vel = 0.0;
                this.settled = true;
            }
        }

        public boolean step(SpringSpec spec, double dt) {
            if (settled || !isFinite(dt) || dt <= 0.0 || spec == null) return false;
            spec.sample(pos, vel, target, dt, sampleBuf);
            double nextPos = sampleBuf[0];
            double nextVel = sampleBuf[1];
            if (!isFinite(nextPos) || !isFinite(nextVel)
                || (Math.abs(nextPos - target) <= posEps && Math.abs(nextVel) <= velEps)) {
                pos = target;
                vel = 0.0;
                settled = true;
            } else {
                pos = nextPos;
                vel = nextVel;
            }
            return true;
        }
    }

    public static final float PRESS_SCALE_CONTROL = 0.955f;
    public static final float PRESS_SCALE_CARD    = 0.975f;
    public static final float PRESS_ALPHA         = 0.86f;

    // ── Canonical Curves (API 16+ safe, zero PathInterpolator dependency) ──

    /** Apple HIG confident deceleration: cubic-bezier(0.16, 1, 0.3, 1). */
    public static final Interpolator EASE_OUT_EXPO = new CubicBezier(0.16f, 1.0f, 0.30f, 1.0f);

    /** Fast, clean exit deceleration: 1 - (1 - t)^4. */
    public static final Interpolator EASE_OUT_FAST = new Interpolator() {
        @Override
        public float getInterpolation(float t) {
            float u = 1f - clamp01(t);
            return 1f - u * u * u * u;
        }
    };

    /** Smooth symmetric fade curve for opacity & reduced-motion crossfades. */
    public static final Interpolator EASE_IN_OUT = new Interpolator() {
        @Override
        public float getInterpolation(float t) {
            float x = clamp01(t);
            return x * x * (3f - 2f * x);
        }
    };

    /** Restrained snappy spring for tactile release & subtle confirmation: cubic-bezier(0.22, 1.06, 0.36, 1). */
    public static final Interpolator SPRING_SNAPPY = new CubicBezier(0.22f, 1.06f, 0.36f, 1.0f);

    private static final class CubicBezier implements Interpolator {
        private final float x1, y1, x2, y2;

        CubicBezier(float x1, float y1, float x2, float y2) {
            this.x1 = x1;
            this.y1 = y1;
            this.x2 = x2;
            this.y2 = y2;
        }

        private static float bezier(float a, float b, float t) {
            float u = 1f - t;
            return 3f * u * u * t * a + 3f * u * t * t * b + t * t * t;
        }

        @Override
        public float getInterpolation(float x) {
            if (x <= 0f) return 0f;
            if (x >= 1f) return 1f;
            float lo = 0f, hi = 1f, t = x;
            for (int i = 0; i < 16; i++) {
                float v = bezier(x1, x2, t);
                if (Math.abs(v - x) < 0.0005f) break;
                if (v < x) lo = t; else hi = t;
                t = (lo + hi) * 0.5f;
            }
            return bezier(y1, y2, t);
        }
    }

    private static float clamp01(float t) {
        return t < 0f ? 0f : (t > 1f ? 1f : t);
    }

    private static float density(View v) {
        if (v != null && v.getResources() != null && v.getResources().getDisplayMetrics() != null) {
            float d = v.getResources().getDisplayMetrics().density;
            if (d > 0f) return d;
        }
        return 1f;
    }

    private static void cancelTaggedAnimator(View v, int tagId) {
        if (v == null) return;
        Object obj = v.getTag(tagId);
        if (obj instanceof Animator) {
            ((Animator) obj).cancel();
            v.setTag(tagId, null);
        }
    }

    // ───────────────────────── Reduce Motion & Performance Governance ─────────────────────────

    /** Pure JVM-testable Reduce Motion check: system animator scale <= 0 OR lite_static perf mode. */
    public static boolean isReducedMotion(float systemAnimatorScale, String perfMode) {
        if (systemAnimatorScale <= 0.01f) return true;
        return perfMode != null && "lite_static".equalsIgnoreCase(perfMode.trim());
    }

    /** Pure JVM-testable check for Android system "Remove animations" (duration scale == 0). */
    public static boolean isSystemAnimationsDisabled(float systemAnimatorScale) {
        return systemAnimatorScale <= 0.01f;
    }

    public static boolean isSystemAnimationsDisabled(Context c) {
        return isSystemAnimationsDisabled(readSystemAnimatorScale(c));
    }

    /** Reads Android system "Remove animations" setting + HanSpace perf mode safely (API 16+). */
    public static boolean isReducedMotion(Context c) {
        if (c == null) return false;
        float sysScale = readSystemAnimatorScale(c);
        if (sysScale <= 0.01f) return true;
        String perf = null;
        try {
            SharedPreferences sp = HanPrefs.open(c);
            if (sp != null) perf = sp.getString("hanspace_perf_mode", "smooth_60");
        } catch (Throwable ignored) { }
        return isReducedMotion(sysScale, perf);
    }

    public static float readSystemAnimatorScale(Context c) {
        if (c == null) return 1f;
        try {
            if (Build.VERSION.SDK_INT >= 17) {
                return Settings.Global.getFloat(c.getContentResolver(), Settings.Global.ANIMATOR_DURATION_SCALE, 1f);
            }
            return readLegacyAnimatorScale(c);
        } catch (Throwable ignored) {
            return 1f;
        }
    }

    @SuppressWarnings("deprecation")
    private static float readLegacyAnimatorScale(Context c) {
        return Settings.System.getFloat(c.getContentResolver(), Settings.System.ANIMATOR_DURATION_SCALE, 1f);
    }

    /** Pure JVM-testable effective duration helper. */
    public static long effectiveDuration(long baseMs, boolean reduced) {
        if (baseMs <= 0L) return 0L;
        return reduced ? Math.min(DUR_REDUCED, baseMs) : baseMs;
    }

    // ───────────────────────── 1. Tactile Press Feedback (Property-Scoped, Zero Collision) ─────────────────────────

    public static void attachPressFeedback(View view) {
        attachPressFeedback(view, PRESS_SCALE_CONTROL);
    }

    /**
     * Attaches subtle Apple-style tactile press compression & spring release using a dedicated
     * AnimatorSet (never cancels the view's ViewPropertyAnimator or translation/visibility animations).
     * Always cleans up on UP/CANCEL/detach even if clickability changes mid-press; fires haptics on
     * confirmed tap release rather than on scroll-starting DOWN.
     */
    public static void attachPressFeedback(final View view, final float pressedScale) {
        if (view == null) return;
        view.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View v) { }
            @Override public void onViewDetachedFromWindow(View v) {
                cancelTaggedAnimator(v, R.id.han_motion_press_anim);
                v.setScaleX(1f);
                v.setScaleY(1f);
                if (v.getVisibility() == View.VISIBLE && v.getAlpha() < 1f) {
                    v.setAlpha(1f);
                }
            }
        });
        view.setOnTouchListener(new View.OnTouchListener() {
            private boolean pressed = false;

            @Override
            public boolean onTouch(View v, MotionEvent e) {
                int action = e.getActionMasked();
                if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                    if (pressed) {
                        pressed = false;
                        if (action == MotionEvent.ACTION_UP && isPointInside(v, e.getX(), e.getY())) {
                            try { v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY); } catch (Throwable ignored) { }
                        }
                        animatePressRelease(v);
                    }
                    return false;
                }
                if (action == MotionEvent.ACTION_DOWN) {
                    if (!v.isEnabled() || (!v.isClickable() && !v.isLongClickable())) return false;
                    pressed = true;
                    animatePressDown(v, pressedScale);
                }
                return false;
            }
        });
    }

    private static boolean isPointInside(View v, float x, float y) {
        return x >= 0f && y >= 0f && x <= v.getWidth() && y <= v.getHeight();
    }

    private static void animatePressDown(View v, float pressedScale) {
        cancelTaggedAnimator(v, R.id.han_motion_press_anim);
        if (isSystemAnimationsDisabled(v.getContext())) {
            v.setAlpha(0.84f);
            return;
        }
        boolean reduced = isReducedMotion(v.getContext());
        AnimatorSet set = new AnimatorSet();
        if (reduced) {
            set.play(ObjectAnimator.ofFloat(v, "alpha", v.getAlpha(), 0.80f));
            set.setDuration(60L);
            set.setInterpolator(EASE_IN_OUT);
        } else {
            set.playTogether(
                ObjectAnimator.ofFloat(v, "scaleX", v.getScaleX(), pressedScale),
                ObjectAnimator.ofFloat(v, "scaleY", v.getScaleY(), pressedScale),
                ObjectAnimator.ofFloat(v, "alpha", v.getAlpha(), PRESS_ALPHA)
            );
            set.setDuration(DUR_PRESS_DOWN);
            set.setInterpolator(EASE_OUT_FAST);
        }
        v.setTag(R.id.han_motion_press_anim, set);
        set.start();
    }

    private static void animatePressRelease(View v) {
        cancelTaggedAnimator(v, R.id.han_motion_press_anim);
        if (isSystemAnimationsDisabled(v.getContext())) {
            v.setScaleX(1f);
            v.setScaleY(1f);
            v.setAlpha(1f);
            return;
        }
        boolean reduced = isReducedMotion(v.getContext());
        AnimatorSet set = new AnimatorSet();
        if (reduced) {
            set.playTogether(
                ObjectAnimator.ofFloat(v, "scaleX", v.getScaleX(), 1f),
                ObjectAnimator.ofFloat(v, "scaleY", v.getScaleY(), 1f),
                ObjectAnimator.ofFloat(v, "alpha", v.getAlpha(), 1f)
            );
            set.setDuration(DUR_REDUCED);
            set.setInterpolator(EASE_IN_OUT);
        } else {
            set.playTogether(
                ObjectAnimator.ofFloat(v, "scaleX", v.getScaleX(), 1f),
                ObjectAnimator.ofFloat(v, "scaleY", v.getScaleY(), 1f),
                ObjectAnimator.ofFloat(v, "alpha", v.getAlpha(), 1f)
            );
            set.setDuration(DUR_PRESS_UP);
            set.setInterpolator(SPRING_SNAPPY);
        }
        v.setTag(R.id.han_motion_press_anim, set);
        set.start();
    }

    // ───────────────────────── 2. Modal Sheet Enter / Exit ─────────────────────────

    public static void animateSheetEnter(View card) {
        if (card == null) return;
        card.animate().cancel();
        if (isSystemAnimationsDisabled(card.getContext())) {
            card.setScaleX(1f);
            card.setScaleY(1f);
            card.setTranslationY(0f);
            card.setAlpha(1f);
            return;
        }
        boolean reduced = isReducedMotion(card.getContext());
        if (reduced) {
            card.setScaleX(1f);
            card.setScaleY(1f);
            card.setTranslationY(0f);
            card.setAlpha(0f);
            card.animate().alpha(1f).setDuration(DUR_REDUCED).setInterpolator(EASE_IN_OUT).start();
        } else {
            float dy = 14f * density(card);
            card.setScaleX(0.955f);
            card.setScaleY(0.955f);
            card.setTranslationY(dy);
            card.setAlpha(0f);
            card.animate()
                .scaleX(1f)
                .scaleY(1f)
                .translationY(0f)
                .alpha(1f)
                .setDuration(DUR_ENTER)
                .setInterpolator(EASE_OUT_EXPO)
                .start();
        }
    }

    public static void animateSheetExit(final View card, final Runnable onDone) {
        if (card == null || isSystemAnimationsDisabled(card.getContext())) {
            if (card != null) {
                card.animate().cancel();
                card.setAlpha(0f);
            }
            if (onDone != null) onDone.run();
            return;
        }
        boolean reduced = isReducedMotion(card.getContext());
        card.animate().cancel();
        final Runnable endTask = onDone != null ? onDone : NO_OP;
        if (reduced) {
            card.animate()
                .alpha(0f)
                .setDuration(DUR_REDUCED)
                .setInterpolator(EASE_IN_OUT)
                .withEndAction(endTask)
                .start();
        } else {
            float dy = 8f * density(card);
            card.animate()
                .scaleX(0.97f)
                .scaleY(0.97f)
                .translationY(dy)
                .alpha(0f)
                .setDuration(DUR_EXIT)
                .setInterpolator(EASE_OUT_FAST)
                .withEndAction(endTask)
                .start();
        }
    }

    // ───────────────────────── 3. Side Drawer Enter / Exit & 1:1 Interactive Drag ─────────────────────────

    public static void animateDrawerEnter(View sheet, View dim, View blur, boolean fromLeft,
                                          float travelPx, boolean animateBlurNow, Runnable onSheetEnd) {
        if (sheet == null) return;
        sheet.animate().cancel();
        if (dim != null) dim.animate().cancel();
        if (blur != null) blur.animate().cancel();

        if (isSystemAnimationsDisabled(sheet.getContext())) {
            sheet.setTranslationX(0f);
            sheet.setAlpha(1f);
            if (dim != null) dim.setAlpha(1f);
            if (blur != null && animateBlurNow) blur.setAlpha(1f);
            if (onSheetEnd != null) onSheetEnd.run();
            return;
        }

        boolean reduced = isReducedMotion(sheet.getContext());
        if (reduced) {
            sheet.setTranslationX(0f);
            sheet.setAlpha(0f);
            sheet.animate().alpha(1f).setDuration(DUR_REDUCED).setInterpolator(EASE_IN_OUT)
                .withEndAction(onSheetEnd != null ? onSheetEnd : NO_OP).start();
            if (dim != null) dim.animate().alpha(1f).setDuration(DUR_REDUCED).start();
            if (blur != null && animateBlurNow) blur.animate().alpha(1f).setDuration(DUR_REDUCED).start();
            return;
        }

        float startX = (fromLeft ? -1f : 1f) * travelPx;
        if (sheet.getAlpha() < 0.05f || Math.abs(sheet.getTranslationX()) < 1f) {
            sheet.setTranslationX(startX);
        }
        sheet.setAlpha(1f);
        sheet.animate()
            .translationX(0f)
            .setDuration(DUR_DRAWER_ENTER)
            .setInterpolator(EASE_OUT_EXPO)
            .withEndAction(onSheetEnd != null ? onSheetEnd : NO_OP)
            .start();
        if (dim != null) {
            dim.animate().alpha(1f).setDuration(DUR_DRAWER_ENTER).setInterpolator(EASE_OUT_EXPO).start();
        }
        if (blur != null && animateBlurNow) {
            blur.animate().alpha(1f).setDuration(DUR_DRAWER_ENTER).setInterpolator(EASE_OUT_EXPO).start();
        }
    }

    public static void animateDrawerExit(View sheet, View dim, View blur, boolean fromLeft,
                                         float travelPx, Runnable onDone) {
        if (sheet == null || isSystemAnimationsDisabled(sheet.getContext())) {
            if (sheet != null) {
                sheet.animate().cancel();
                sheet.setAlpha(0f);
            }
            if (dim != null) { dim.animate().cancel(); dim.setAlpha(0f); }
            if (blur != null) { blur.animate().cancel(); blur.setAlpha(0f); }
            if (onDone != null) onDone.run();
            return;
        }
        boolean reduced = isReducedMotion(sheet.getContext());
        sheet.animate().cancel();
        if (dim != null) dim.animate().cancel();
        if (blur != null) blur.animate().cancel();

        final Runnable endTask = onDone != null ? onDone : NO_OP;
        if (reduced) {
            sheet.animate().alpha(0f).setDuration(DUR_REDUCED).setInterpolator(EASE_IN_OUT)
                .withEndAction(endTask).start();
            if (dim != null) dim.animate().alpha(0f).setDuration(DUR_REDUCED).start();
            if (blur != null) blur.animate().alpha(0f).setDuration(DUR_REDUCED).start();
            return;
        }

        float endX = (fromLeft ? -1f : 1f) * travelPx;
        sheet.animate()
            .translationX(endX)
            .setDuration(DUR_DRAWER_EXIT)
            .setInterpolator(EASE_OUT_FAST)
            .withEndAction(endTask)
            .start();
        if (dim != null) {
            dim.animate().alpha(0f).setDuration(DUR_DRAWER_EXIT).setInterpolator(EASE_OUT_FAST).start();
        }
        if (blur != null) {
            blur.animate().alpha(0f).setDuration(DUR_DRAWER_EXIT).setInterpolator(EASE_OUT_FAST).start();
        }
    }

    /**
     * Enables Apple-grade 1:1 finger-tracking horizontal swipe-to-dismiss on a side drawer container:
     * - Arbitrates DOWN origin strictly inside sheet (backdrop touches never drag the drawer)
     * - Yields permanently for the entire gesture when DOWN lands on a SeekBar or scrollable HorizontalScrollView
     * - Locks vertical axis once vertical scroll exceeds touch slop
     * - Tracks active pointer ID (multi-touch safe) and rebases translation on mid-flight takeover (zero jump)
     * - Supports decisive reverse-fling cancellation back to open and full reduced-motion rebound
     */
    public static final class DrawerDragHelper {
        private final View sheet;
        private final View dim;
        private final View blur;
        private final boolean fromLeft;
        private final Runnable onCommitClose;
        private final float touchSlop;
        private final int[] tmpLoc = new int[2];

        private int activePointerId = MotionEvent.INVALID_POINTER_ID;
        private float downX, downY;
        private float takeoverX;
        private float startTranslationX;
        private boolean startedInSheet;
        private boolean blockedByChild;
        private boolean axisLockedVertical;
        private boolean dragging;
        private VelocityTracker velocityTracker;

        public DrawerDragHelper(View sheet, View dim, View blur, boolean fromLeft, Runnable onCommitClose) {
            this.sheet = sheet;
            this.dim = dim;
            this.blur = blur;
            this.fromLeft = fromLeft;
            this.onCommitClose = onCommitClose;
            this.touchSlop = ViewConfiguration.get(sheet.getContext()).getScaledTouchSlop();
        }

        public void reset() {
            activePointerId = MotionEvent.INVALID_POINTER_ID;
            startedInSheet = false;
            blockedByChild = false;
            axisLockedVertical = false;
            dragging = false;
            recycleTracker();
        }

        public boolean onInterceptTouchEvent(MotionEvent e) {
            int action = e.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                reset();
                activePointerId = e.getPointerId(0);
                downX = e.getX();
                downY = e.getY();
                float rawX = e.getRawX();
                float rawY = e.getRawY();
                startedInSheet = isInsideView(sheet, rawX, rawY, tmpLoc);
                if (!startedInSheet) return false;
                blockedByChild = isProtectedHorizontalControlAt(sheet, rawX, rawY, tmpLoc);
                if (blockedByChild) return false;
                velocityTracker = VelocityTracker.obtain();
                velocityTracker.addMovement(e);
                return false;
            }

            if (!startedInSheet || blockedByChild || axisLockedVertical) {
                if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) reset();
                return false;
            }

            if (action == MotionEvent.ACTION_MOVE) {
                int idx = e.findPointerIndex(activePointerId);
                if (idx < 0) return false;
                if (velocityTracker != null) velocityTracker.addMovement(e);
                float x = e.getX(idx);
                float y = e.getY(idx);
                float dx = x - downX;
                float dy = y - downY;
                if (Math.abs(dy) > touchSlop * 1.15f && Math.abs(dy) > Math.abs(dx) * 1.1f) {
                    axisLockedVertical = true;
                    recycleTracker();
                    return false;
                }
                boolean dismissDir = fromLeft ? (dx < -touchSlop * 1.4f) : (dx > touchSlop * 1.4f);
                if (dismissDir && Math.abs(dx) > Math.abs(dy) * 1.5f) {
                    dragging = true;
                    sheet.animate().cancel();
                    if (dim != null) dim.animate().cancel();
                    if (blur != null) blur.animate().cancel();
                    sheet.setAlpha(1f);
                    startTranslationX = sheet.getTranslationX();
                    takeoverX = x;
                    ViewParent parent = sheet.getParent();
                    if (parent != null) parent.requestDisallowInterceptTouchEvent(true);
                    return true;
                }
            } else if (action == MotionEvent.ACTION_POINTER_UP) {
                onSecondaryPointerUp(e);
            } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                reset();
            }
            return false;
        }

        public boolean onTouchEvent(MotionEvent e) {
            if (!dragging) return false;
            if (velocityTracker != null) velocityTracker.addMovement(e);
            int action = e.getActionMasked();
            float travel = Math.max(200f, sheet.getWidth());

            if (action == MotionEvent.ACTION_MOVE) {
                int idx = e.findPointerIndex(activePointerId);
                if (idx < 0) return true;
                float tx = startTranslationX + (e.getX(idx) - takeoverX);
                tx = fromLeft ? Math.max(-travel, Math.min(0f, tx)) : Math.min(travel, Math.max(0f, tx));
                sheet.setTranslationX(tx);
                float progress = 1f - Math.min(1f, Math.abs(tx) / travel);
                if (dim != null) dim.setAlpha(progress);
                if (blur != null) blur.setAlpha(progress);
                return true;
            }
            if (action == MotionEvent.ACTION_POINTER_UP) {
                onSecondaryPointerUp(e);
                return true;
            }
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                float vx = 0f;
                if (velocityTracker != null && activePointerId != MotionEvent.INVALID_POINTER_ID) {
                    velocityTracker.computeCurrentVelocity(1000);
                    vx = velocityTracker.getXVelocity(activePointerId);
                }
                float currentTx = sheet.getTranslationX();
                reset();
                float flingThreshold = 750f * density(sheet);
                boolean fastDismiss = fromLeft ? (vx < -flingThreshold) : (vx > flingThreshold);
                boolean fastRebound = fromLeft ? (vx > flingThreshold) : (vx < -flingThreshold);
                boolean farEnough = Math.abs(currentTx) > travel * 0.28f;
                if (action == MotionEvent.ACTION_UP && !fastRebound && (fastDismiss || farEnough)) {
                    if (onCommitClose != null) onCommitClose.run();
                } else {
                    reboundToRest();
                }
                return true;
            }
            return false;
        }

        private void onSecondaryPointerUp(MotionEvent e) {
            int pointerIndex = e.getActionIndex();
            int pointerId = e.getPointerId(pointerIndex);
            if (pointerId == activePointerId) {
                int newIdx = pointerIndex == 0 ? 1 : 0;
                if (newIdx < e.getPointerCount()) {
                    activePointerId = e.getPointerId(newIdx);
                    startTranslationX = sheet.getTranslationX();
                    takeoverX = e.getX(newIdx);
                    downX = e.getX(newIdx);
                    downY = e.getY(newIdx);
                } else {
                    activePointerId = MotionEvent.INVALID_POINTER_ID;
                }
            }
        }

        private void reboundToRest() {
            sheet.animate().cancel();
            if (dim != null) dim.animate().cancel();
            if (blur != null) blur.animate().cancel();
            if (isReducedMotion(sheet.getContext())) {
                sheet.setTranslationX(0f);
                sheet.setAlpha(1f);
                if (dim != null) dim.setAlpha(1f);
                if (blur != null) blur.setAlpha(1f);
                return;
            }
            sheet.animate().translationX(0f).alpha(1f).setDuration(DUR_ENTER).setInterpolator(EASE_OUT_EXPO).start();
            if (dim != null) dim.animate().alpha(1f).setDuration(DUR_ENTER).setInterpolator(EASE_OUT_EXPO).start();
            if (blur != null) blur.animate().alpha(1f).setDuration(DUR_ENTER).setInterpolator(EASE_OUT_EXPO).start();
        }

        private void recycleTracker() {
            if (velocityTracker != null) {
                try { velocityTracker.recycle(); } catch (Throwable ignored) { }
                velocityTracker = null;
            }
        }

        private static boolean isInsideView(View v, float rawX, float rawY, int[] loc) {
            if (v == null || v.getVisibility() != View.VISIBLE || v.getWidth() <= 0 || v.getHeight() <= 0) return false;
            v.getLocationOnScreen(loc);
            return rawX >= loc[0] && rawX <= loc[0] + v.getWidth()
                && rawY >= loc[1] && rawY <= loc[1] + v.getHeight();
        }

        private static boolean isProtectedHorizontalControlAt(View root, float rawX, float rawY, int[] loc) {
            if (!isInsideView(root, rawX, rawY, loc)) return false;
            if (root instanceof SeekBar) return true;
            if (root instanceof HorizontalScrollView) {
                if (root.canScrollHorizontally(-1) || root.canScrollHorizontally(1)) return true;
            }
            if (root instanceof ViewGroup) {
                ViewGroup vg = (ViewGroup) root;
                for (int i = vg.getChildCount() - 1; i >= 0; i--) {
                    if (isProtectedHorizontalControlAt(vg.getChildAt(i), rawX, rawY, loc)) return true;
                }
            }
            return false;
        }
    }

    // ───────────────────────── 4. Tab / Content Crossfade ─────────────────────────

    /** Subtle spatial crossfade when switching tabs, filters, or wizard pages (never on same-tab refresh). */
    public static void animateContentSwitch(View container) {
        if (container == null) return;
        container.animate().cancel();
        if (isSystemAnimationsDisabled(container.getContext())) {
            container.setTranslationY(0f);
            container.setAlpha(1f);
            return;
        }
        boolean reduced = isReducedMotion(container.getContext());
        container.setAlpha(0f);
        if (reduced) {
            container.setTranslationY(0f);
            container.animate().alpha(1f).setDuration(DUR_REDUCED).setInterpolator(EASE_IN_OUT).start();
        } else {
            container.setTranslationY(7f * density(container));
            container.animate()
                .alpha(1f)
                .translationY(0f)
                .setDuration(DUR_CONTENT)
                .setInterpolator(EASE_OUT_EXPO)
                .start();
        }
    }

    // ───────────────────────── 5. Numeric Step Transition (Property-Scoped, Zero Press Collision) ─────────────────────────

    /**
     * Directional micro-roll for stepped numeric readouts (e.g., dual-zone AC 22° -> 23°).
     * Uses a dedicated ObjectAnimator on translationY so press feedback on the same TextView never cancels it.
     */
    public static void animateNumberStep(final TextView tv, String nextText, int direction) {
        if (tv == null) return;
        String safe = nextText != null ? nextText : "";
        CharSequence cur = tv.getText();
        if (cur != null && safe.contentEquals(cur)) return;
        tv.setText(safe);
        cancelTaggedAnimator(tv, R.id.han_motion_step_anim);
        if (isSystemAnimationsDisabled(tv.getContext()) || isReducedMotion(tv.getContext()) || direction == 0) {
            tv.setTranslationY(0f);
            return;
        }
        float offset = (direction > 0 ? 7f : -7f) * density(tv);
        tv.setTranslationY(offset);
        ObjectAnimator anim = ObjectAnimator.ofFloat(tv, "translationY", offset, 0f);
        anim.setDuration(DUR_CONTENT);
        anim.setInterpolator(EASE_OUT_EXPO);
        anim.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animation) { tv.setTranslationY(0f); }
            @Override public void onAnimationCancel(Animator animation) { tv.setTranslationY(0f); }
        });
        tv.setTag(R.id.han_motion_step_anim, anim);
        anim.start();
    }

    // ───────────────────────── 6. Reveal / Insert / Dismiss (Interruptible) ─────────────────────────

    /** Explicitly animates a newly inserted VISIBLE view (e.g. new chat bubble or safety card). */
    public static void animateInsert(View v, float fromDyDp) {
        if (v == null) return;
        v.animate().cancel();
        v.setVisibility(View.VISIBLE);
        if (isSystemAnimationsDisabled(v.getContext())) {
            v.setAlpha(1f);
            v.setTranslationY(0f);
            return;
        }
        boolean reduced = isReducedMotion(v.getContext());
        v.setAlpha(0f);
        if (reduced) {
            v.setTranslationY(0f);
            v.animate().alpha(1f).setDuration(DUR_REDUCED).setInterpolator(EASE_IN_OUT).start();
        } else {
            v.setTranslationY(fromDyDp * density(v));
            v.animate()
                .alpha(1f)
                .translationY(0f)
                .setDuration(DUR_ENTER)
                .setInterpolator(EASE_OUT_EXPO)
                .start();
        }
    }

    /** Reveals a GONE/INVISIBLE view (or smoothly reverses an in-flight fadeSlideOut without flashing). */
    public static void fadeSlideIn(View v, float fromDyDp) {
        if (v == null) return;
        boolean wasVisible = v.getVisibility() == View.VISIBLE;
        v.animate().cancel();
        v.setVisibility(View.VISIBLE);
        if (isSystemAnimationsDisabled(v.getContext())) {
            v.setTranslationY(0f);
            v.setAlpha(1f);
            return;
        }
        boolean reduced = isReducedMotion(v.getContext());
        if (reduced) {
            v.setTranslationY(0f);
            if (!wasVisible) v.setAlpha(0f);
            v.animate().alpha(1f).setDuration(DUR_REDUCED).setInterpolator(EASE_IN_OUT).start();
        } else {
            if (!wasVisible) {
                v.setTranslationY(fromDyDp * density(v));
                v.setAlpha(0f);
            }
            v.animate()
                .alpha(1f)
                .translationY(0f)
                .setDuration(DUR_ENTER)
                .setInterpolator(EASE_OUT_EXPO)
                .start();
        }
    }

    public static void fadeSlideOut(final View v, float toDyDp, final Runnable onEnd) {
        if (v == null) {
            if (onEnd != null) onEnd.run();
            return;
        }
        if (v.getVisibility() != View.VISIBLE || isSystemAnimationsDisabled(v.getContext())) {
            v.animate().cancel();
            v.setVisibility(View.GONE);
            v.setTranslationY(0f);
            v.setAlpha(1f);
            if (onEnd != null) onEnd.run();
            return;
        }
        boolean reduced = isReducedMotion(v.getContext());
        v.animate().cancel();
        final Runnable done = new Runnable() {
            public void run() {
                v.setVisibility(View.GONE);
                v.setTranslationY(0f);
                v.setAlpha(1f);
                if (onEnd != null) onEnd.run();
            }
        };
        if (reduced) {
            v.animate().alpha(0f).setDuration(DUR_REDUCED).setInterpolator(EASE_IN_OUT)
                .withEndAction(done).start();
        } else {
            v.animate()
                .alpha(0f)
                .translationY(toDyDp * density(v))
                .setDuration(DUR_EXIT)
                .setInterpolator(EASE_OUT_FAST)
                .withEndAction(done)
                .start();
        }
    }

    // ───────────────────────── 7. Confirmation Pulse & Error Nudge (Property-Scoped) ─────────────────────────

    public static void pulseConfirm(final View v) {
        if (v == null || isReducedMotion(v.getContext())) return;
        cancelTaggedAnimator(v, R.id.han_motion_pulse_anim);
        ObjectAnimator sxUp = ObjectAnimator.ofFloat(v, "scaleX", v.getScaleX(), 1.05f);
        ObjectAnimator syUp = ObjectAnimator.ofFloat(v, "scaleY", v.getScaleY(), 1.05f);
        AnimatorSet up = new AnimatorSet();
        up.playTogether(sxUp, syUp);
        up.setDuration(75L);
        up.setInterpolator(EASE_OUT_FAST);

        ObjectAnimator sxDn = ObjectAnimator.ofFloat(v, "scaleX", 1.05f, 1f);
        ObjectAnimator syDn = ObjectAnimator.ofFloat(v, "scaleY", 1.05f, 1f);
        AnimatorSet down = new AnimatorSet();
        down.playTogether(sxDn, syDn);
        down.setDuration(145L);
        down.setInterpolator(SPRING_SNAPPY);

        AnimatorSet seq = new AnimatorSet();
        seq.playSequentially(up, down);
        seq.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationCancel(Animator animation) {
                v.setScaleX(1f);
                v.setScaleY(1f);
            }
        });
        v.setTag(R.id.han_motion_pulse_anim, seq);
        seq.start();
    }

    /** Restrained Apple-style horizontal error nudge (single owned animator per view; no-op on Reduce Motion). */
    public static void shakeError(final View v) {
        if (v == null || isReducedMotion(v.getContext())) return;
        cancelTaggedAnimator(v, R.id.han_motion_shake_anim);
        final float amp = 5f * density(v);
        ValueAnimator va = ValueAnimator.ofFloat(0f, 1f);
        va.setDuration(230L);
        va.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override
            public void onAnimationUpdate(ValueAnimator animation) {
                float t = ((Float) animation.getAnimatedValue()).floatValue();
                float decay = 1f - t;
                float dx = (float) Math.sin(t * Math.PI * 4.0) * amp * decay;
                v.setTranslationX(dx);
            }
        });
        va.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animation) { v.setTranslationX(0f); }
            @Override public void onAnimationCancel(Animator animation) { v.setTranslationX(0f); }
        });
        v.setTag(R.id.han_motion_shake_anim, va);
        va.start();
    }

    // ───────────────────────── 8. Inline Two-Step Destructive Confirmation (MagicView ArmOrExecute) ─────────────────────────

    private static final class ArmState {
        boolean armed;
        long armedAtMs;
        long expiresAtMs;
        CharSequence origText;
        android.content.res.ColorStateList origTextColors;
        android.graphics.drawable.Drawable origBg;
        Runnable resetTask;
        boolean detachHooked;
    }

    /** Pure JVM-testable confirmation window evaluator (0=re-arm/expired, 1=dwell ignore, 2=execute). */
    public static int evaluateArmConfirmWindow(long nowElapsedMs, long armedAtMs, long expiresAtMs) {
        if (nowElapsedMs >= expiresAtMs) return 0;
        if (nowElapsedMs - armedAtMs < MIN_CONFIRM_DWELL_MS) return 1;
        return 2;
    }

    /** Explicitly disarms any pending two-step confirmation on a button (e.g. when sibling state changes). */
    public static void disarmButton(TextView button) {
        if (button == null) return;
        Object tag = button.getTag(R.id.han_motion_arm_state);
        if (tag instanceof ArmState) {
            resetArmedButton(button, (ArmState) tag);
        }
    }

    /**
     * Non-modal two-step inline confirmation for medium-risk destructive actions (e.g. deleting an
     * automation rule or resetting layout). Uses monotonic {@code elapsedRealtime()} (survives sleep
     * safely by expiring!) with an explicit upper-bound deadline so delayed UI dispatch can NEVER
     * execute an expired confirmation.
     */
    public static boolean armOrExecute(final TextView button, String confirmLabel,
                                       int armedBgColor, int armedFgColor,
                                       Runnable execute, long timeoutMs) {
        if (button == null) return false;
        long now = android.os.SystemClock.elapsedRealtime();
        long hold = Math.max(1200L, Math.min(8000L, timeoutMs));
        Object tag = button.getTag(R.id.han_motion_arm_state);
        final ArmState st = (tag instanceof ArmState) ? (ArmState) tag : new ArmState();
        if (!(tag instanceof ArmState)) {
            button.setTag(R.id.han_motion_arm_state, st);
        }
        if (!st.detachHooked) {
            st.detachHooked = true;
            button.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
                @Override public void onViewAttachedToWindow(View v) { }
                @Override public void onViewDetachedFromWindow(View v) {
                    resetArmedButton(button, st);
                }
            });
        }

        if (st.armed) {
            int decision = evaluateArmConfirmWindow(now, st.armedAtMs, st.expiresAtMs);
            if (decision == 1) {
                return false;
            }
            if (decision == 2) {
                resetArmedButton(button, st);
                if (execute == null) return false;
                execute.run();
                return true;
            }
            // Expired before delayed reset ran -> reset and re-arm cleanly
            resetArmedButton(button, st);
        }

        st.origText = button.getText();
        st.origTextColors = button.getTextColors();
        st.origBg = button.getBackground();
        st.armed = true;
        st.armedAtMs = now;
        st.expiresAtMs = now + hold;

        button.setText(confirmLabel != null ? confirmLabel : "再点一次确认");
        button.setTextColor(armedFgColor);
        android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
        bg.setColor(armedBgColor);
        bg.setCornerRadius(Math.round(12f * density(button)));
        button.setBackground(bg);
        pulseConfirm(button);

        if (st.resetTask != null) button.removeCallbacks(st.resetTask);
        st.resetTask = new Runnable() {
            @Override
            public void run() {
                resetArmedButton(button, st);
            }
        };
        button.postDelayed(st.resetTask, hold);
        return false;
    }

    private static void resetArmedButton(TextView button, ArmState st) {
        if (st == null) return;
        if (st.resetTask != null && button != null) {
            button.removeCallbacks(st.resetTask);
            st.resetTask = null;
        }
        if (!st.armed || button == null) return;
        st.armed = false;
        st.armedAtMs = 0L;
        st.expiresAtMs = 0L;
        cancelTaggedAnimator(button, R.id.han_motion_pulse_anim);
        button.setScaleX(1f);
        button.setScaleY(1f);
        if (st.origText != null) button.setText(st.origText);
        if (st.origTextColors != null) button.setTextColor(st.origTextColors);
        button.setBackground(st.origBg);
    }

    private static final Runnable NO_OP = new Runnable() {
        public void run() { }
    };
}
