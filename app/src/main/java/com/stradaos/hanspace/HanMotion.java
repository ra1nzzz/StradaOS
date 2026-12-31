package com.stradaos.hanspace;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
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
import android.view.animation.Interpolator;
import android.widget.TextView;

/**
 * HanSpace Canonical Motion System (L1 Single Source of Truth, Apple HIG-calibrated).
 *
 * Design principles:
 * 1. One shared motion language across every screen, sheet, drawer, card, number, and button.
 * 2. GPU-composited properties only (translationX/Y, scaleX/Y, alpha) — zero layout thrashing.
 * 3. Always interruptible: every transition cancels prior animators cleanly so rapid taps never jump or stick.
 * 4. Exits are ~30% faster than entrances; high-frequency driving controls respond in <= 180ms.
 * 5. Strictly respects system "Reduce Motion" (ANIMATOR_DURATION_SCALE == 0) and HanSpace "lite_static" mode
 *    by replacing spatial movement with fast, legible opacity/state transitions.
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
    public static final long DUR_REDUCED      = 95L;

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

    // ───────────────────────── Reduce Motion & Performance Governance ─────────────────────────

    /** Pure JVM-testable Reduce Motion check: system animator scale <= 0 OR lite_static perf mode. */
    public static boolean isReducedMotion(float systemAnimatorScale, String perfMode) {
        if (systemAnimatorScale <= 0.01f) return true;
        return perfMode != null && "lite_static".equalsIgnoreCase(perfMode.trim());
    }

    /** Reads Android system "Remove animations" setting + HanSpace perf mode safely (API 16+). */
    public static boolean isReducedMotion(Context c) {
        if (c == null) return false;
        float sysScale = readSystemAnimatorScale(c);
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

    // ───────────────────────── 1. Tactile Press Feedback (Interruptible) ─────────────────────────

    public static void attachPressFeedback(View view) {
        attachPressFeedback(view, PRESS_SCALE_CONTROL);
    }

    /**
     * Attaches subtle Apple-style tactile press compression & spring release without consuming clicks.
     * Respects Reduce Motion (opacity-only when reduced). Safe alongside OnClickListener / OnLongClickListener.
     */
    public static void attachPressFeedback(final View view, final float pressedScale) {
        if (view == null) return;
        view.setOnTouchListener(new View.OnTouchListener() {
            private boolean pressed = false;

            @Override
            public boolean onTouch(View v, MotionEvent e) {
                if (!v.isClickable() && !v.isLongClickable()) return false;
                int action = e.getActionMasked();
                if (action == MotionEvent.ACTION_DOWN) {
                    pressed = true;
                    boolean reduced = isReducedMotion(v.getContext());
                    v.animate().cancel();
                    if (reduced) {
                        v.animate().alpha(0.80f).setDuration(60L).setInterpolator(EASE_IN_OUT).start();
                    } else {
                        v.animate()
                            .scaleX(pressedScale)
                            .scaleY(pressedScale)
                            .alpha(PRESS_ALPHA)
                            .setDuration(DUR_PRESS_DOWN)
                            .setInterpolator(EASE_OUT_FAST)
                            .start();
                    }
                    try { v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY); } catch (Throwable ignored) { }
                } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                    if (pressed) {
                        pressed = false;
                        boolean reduced = isReducedMotion(v.getContext());
                        v.animate().cancel();
                        if (reduced) {
                            v.animate().alpha(1f).setDuration(DUR_REDUCED).setInterpolator(EASE_IN_OUT).start();
                        } else {
                            v.animate()
                                .scaleX(1f)
                                .scaleY(1f)
                                .alpha(1f)
                                .setDuration(DUR_PRESS_UP)
                                .setInterpolator(SPRING_SNAPPY)
                                .start();
                        }
                    }
                }
                return false;
            }
        });
    }

    // ───────────────────────── 2. Modal Sheet Enter / Exit ─────────────────────────

    public static void animateSheetEnter(View card) {
        if (card == null) return;
        boolean reduced = isReducedMotion(card.getContext());
        card.animate().cancel();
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
                .withLayer()
                .start();
        }
    }

    public static void animateSheetExit(final View card, final Runnable onDone) {
        if (card == null) {
            if (onDone != null) onDone.run();
            return;
        }
        boolean reduced = isReducedMotion(card.getContext());
        card.animate().cancel();
        if (reduced) {
            card.animate()
                .alpha(0f)
                .setDuration(DUR_REDUCED)
                .setInterpolator(EASE_IN_OUT)
                .withEndAction(new Runnable() {
                    public void run() { if (onDone != null) onDone.run(); }
                }).start();
        } else {
            float dy = 8f * density(card);
            card.animate()
                .scaleX(0.97f)
                .scaleY(0.97f)
                .translationY(dy)
                .alpha(0f)
                .setDuration(DUR_EXIT)
                .setInterpolator(EASE_OUT_FAST)
                .withLayer()
                .withEndAction(new Runnable() {
                    public void run() { if (onDone != null) onDone.run(); }
                }).start();
        }
    }

    // ───────────────────────── 3. Side Drawer Enter / Exit & 1:1 Interactive Drag ─────────────────────────

    public static void animateDrawerEnter(View sheet, View dim, View blur, boolean fromLeft,
                                          float travelPx, boolean animateBlurNow, Runnable onSheetEnd) {
        if (sheet == null) return;
        boolean reduced = isReducedMotion(sheet.getContext());
        sheet.animate().cancel();
        if (dim != null) dim.animate().cancel();
        if (blur != null) blur.animate().cancel();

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
        // Interruptible: only reset offscreen if sheet isn't already mid-flight
        if (sheet.getAlpha() < 0.05f || Math.abs(sheet.getTranslationX()) < 1f) {
            sheet.setTranslationX(startX);
        }
        sheet.setAlpha(1f);
        sheet.animate()
            .translationX(0f)
            .setDuration(DUR_DRAWER_ENTER)
            .setInterpolator(EASE_OUT_EXPO)
            .withLayer()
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
        if (sheet == null) {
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
            .withLayer()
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
     * Enables 1:1 finger-tracking horizontal swipe-to-dismiss on a side drawer container.
     * Tracks pointer translation + dim/blur alpha continuously, commits close on >28% travel or fast fling,
     * and smoothly rebounds back to rest if released early.
     */
    public static final class DrawerDragHelper {
        private final View sheet;
        private final View dim;
        private final View blur;
        private final boolean fromLeft;
        private final Runnable onCommitClose;
        private final float touchSlop;
        private float downX, downY;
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

        public boolean onInterceptTouchEvent(MotionEvent e) {
            int action = e.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                downX = e.getRawX();
                downY = e.getRawY();
                dragging = false;
                recycleTracker();
                velocityTracker = VelocityTracker.obtain();
                velocityTracker.addMovement(e);
            } else if (action == MotionEvent.ACTION_MOVE) {
                if (velocityTracker != null) velocityTracker.addMovement(e);
                float dx = e.getRawX() - downX;
                float dy = e.getRawY() - downY;
                boolean dismissDir = fromLeft ? (dx < -touchSlop * 1.4f) : (dx > touchSlop * 1.4f);
                if (dismissDir && Math.abs(dx) > Math.abs(dy) * 1.6f) {
                    if (isHorizontalControlAt(sheet, e.getRawX(), e.getRawY(), dx)) {
                        return false;
                    }
                    dragging = true;
                    sheet.animate().cancel();
                    if (dim != null) dim.animate().cancel();
                    if (blur != null) blur.animate().cancel();
                    return true;
                }
            } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                dragging = false;
                recycleTracker();
            }
            return false;
        }

        public boolean onTouchEvent(MotionEvent e) {
            if (!dragging) return false;
            if (velocityTracker != null) velocityTracker.addMovement(e);
            int action = e.getActionMasked();
            float w = Math.max(200f, sheet.getWidth());
            float rawDx = e.getRawX() - downX;
            float clampedDx = fromLeft ? Math.min(0f, rawDx) : Math.max(0f, rawDx);

            if (action == MotionEvent.ACTION_MOVE) {
                sheet.setTranslationX(clampedDx);
                float progress = 1f - Math.min(1f, Math.abs(clampedDx) / w);
                if (dim != null) dim.setAlpha(progress);
                if (blur != null) blur.setAlpha(progress);
                return true;
            }
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                float vx = 0f;
                if (velocityTracker != null) {
                    velocityTracker.computeCurrentVelocity(1000);
                    vx = velocityTracker.getXVelocity();
                }
                recycleTracker();
                dragging = false;
                float flingThreshold = 750f * density(sheet);
                boolean fastDismiss = fromLeft ? (vx < -flingThreshold) : (vx > flingThreshold);
                boolean farEnough = Math.abs(clampedDx) > w * 0.28f;
                if (action == MotionEvent.ACTION_UP && (fastDismiss || farEnough)) {
                    if (onCommitClose != null) onCommitClose.run();
                } else {
                    long dur = isReducedMotion(sheet.getContext()) ? DUR_REDUCED : DUR_ENTER;
                    sheet.animate().translationX(0f).setDuration(dur).setInterpolator(EASE_OUT_EXPO).start();
                    if (dim != null) dim.animate().alpha(1f).setDuration(dur).setInterpolator(EASE_OUT_EXPO).start();
                    if (blur != null) blur.animate().alpha(1f).setDuration(dur).setInterpolator(EASE_OUT_EXPO).start();
                }
                return true;
            }
            return false;
        }

        private void recycleTracker() {
            if (velocityTracker != null) {
                try { velocityTracker.recycle(); } catch (Throwable ignored) { }
                velocityTracker = null;
            }
        }

        private static boolean isHorizontalControlAt(View root, float rawX, float rawY, float dx) {
            if (root == null || root.getVisibility() != View.VISIBLE) return false;
            int[] loc = new int[2];
            root.getLocationOnScreen(loc);
            if (rawX < loc[0] || rawX > loc[0] + root.getWidth()
                    || rawY < loc[1] || rawY > loc[1] + root.getHeight()) {
                return false;
            }
            if (root instanceof android.widget.SeekBar) return true;
            if (root instanceof android.widget.HorizontalScrollView) {
                int dir = dx > 0f ? -1 : 1;
                if (root.canScrollHorizontally(dir)) return true;
            }
            if (root instanceof android.view.ViewGroup) {
                android.view.ViewGroup vg = (android.view.ViewGroup) root;
                for (int i = vg.getChildCount() - 1; i >= 0; i--) {
                    if (isHorizontalControlAt(vg.getChildAt(i), rawX, rawY, dx)) return true;
                }
            }
            return false;
        }
    }

    // ───────────────────────── 4. Tab / Content Crossfade ─────────────────────────

    /** Subtle spatial crossfade when switching tabs, filters, or wizard pages (never on same-tab refresh). */
    public static void animateContentSwitch(View container) {
        if (container == null) return;
        boolean reduced = isReducedMotion(container.getContext());
        container.animate().cancel();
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

    // ───────────────────────── 5. Numeric Step Transition (Temperature / Counters) ─────────────────────────

    /**
     * Directional micro-roll for stepped numeric readouts (e.g., dual-zone AC 22° -> 23°).
     * direction > 0 slides upward from below (warming/increment); direction < 0 slides downward from above (cooling/decrement).
     */
    public static void animateNumberStep(TextView tv, String nextText, int direction) {
        if (tv == null) return;
        String safe = nextText != null ? nextText : "";
        CharSequence cur = tv.getText();
        if (cur != null && safe.contentEquals(cur)) return;
        tv.setText(safe);
        boolean reduced = isReducedMotion(tv.getContext());
        tv.animate().cancel();
        if (reduced || direction == 0) {
            tv.setTranslationY(0f);
            tv.setAlpha(0.72f);
            tv.animate().alpha(1f).setDuration(DUR_REDUCED).setInterpolator(EASE_IN_OUT).start();
        } else {
            float offset = (direction > 0 ? 7f : -7f) * density(tv);
            tv.setTranslationY(offset);
            tv.setAlpha(0.35f);
            tv.animate()
                .translationY(0f)
                .alpha(1f)
                .setDuration(DUR_CONTENT)
                .setInterpolator(EASE_OUT_EXPO)
                .start();
        }
    }

    // ───────────────────────── 6. Reveal / Dismiss (Interruptible) ─────────────────────────

    public static void fadeSlideIn(View v, float fromDyDp) {
        if (v == null) return;
        boolean reduced = isReducedMotion(v.getContext());
        v.animate().cancel();
        v.setVisibility(View.VISIBLE);
        if (reduced) {
            v.setTranslationY(0f);
            v.setAlpha(0f);
            v.animate().alpha(1f).setDuration(DUR_REDUCED).setInterpolator(EASE_IN_OUT).start();
        } else {
            if (v.getAlpha() < 0.05f) {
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
        if (v.getVisibility() != View.VISIBLE) {
            v.setVisibility(View.GONE);
            if (onEnd != null) onEnd.run();
            return;
        }
        boolean reduced = isReducedMotion(v.getContext());
        v.animate().cancel();
        final Runnable done = new Runnable() {
            public void run() {
                v.setVisibility(View.GONE);
                v.setTranslationY(0f);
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

    // ───────────────────────── 7. Icon Swap, Confirmation Pulse & Error Nudge ─────────────────────────

    public static void animateIconSwap(final View v, final Runnable swapAction) {
        if (v == null) {
            if (swapAction != null) swapAction.run();
            return;
        }
        boolean reduced = isReducedMotion(v.getContext());
        v.animate().cancel();
        if (reduced) {
            if (swapAction != null) swapAction.run();
            v.setAlpha(0.75f);
            v.animate().alpha(1f).setDuration(DUR_REDUCED).setInterpolator(EASE_IN_OUT).start();
            return;
        }
        v.animate().scaleX(0.84f).scaleY(0.84f).alpha(0.35f).setDuration(70L).setInterpolator(EASE_OUT_FAST)
            .withEndAction(new Runnable() {
                public void run() {
                    if (swapAction != null) swapAction.run();
                    v.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(DUR_MICRO)
                        .setInterpolator(SPRING_SNAPPY).start();
                }
            }).start();
    }

    public static void pulseConfirm(final View v) {
        if (v == null || isReducedMotion(v.getContext())) return;
        v.animate().cancel();
        v.animate().scaleX(1.035f).scaleY(1.035f).setDuration(85L).setInterpolator(EASE_OUT_FAST)
            .withEndAction(new Runnable() {
                public void run() {
                    v.animate().scaleX(1f).scaleY(1f).setDuration(140L).setInterpolator(SPRING_SNAPPY).start();
                }
            }).start();
    }

    /** Restrained Apple-style horizontal error nudge for invalid/empty form input (no-op on Reduce Motion). */
    public static void shakeError(final View v) {
        if (v == null || isReducedMotion(v.getContext())) return;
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
            @Override
            public void onAnimationEnd(Animator animation) { v.setTranslationX(0f); }
            @Override
            public void onAnimationCancel(Animator animation) { v.setTranslationX(0f); }
        });
        va.start();
    }

    private static final Runnable NO_OP = new Runnable() {
        public void run() { }
    };
}
