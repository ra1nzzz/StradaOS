package com.stradaos.hanspace;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;

/**
 * HanSpace 4.2 Flagship Automotive UI Control Kit (L2 Deep Module).
 *
 * Inspired by MagicView/TaoView's LiquidGlass & Settings ergonomics and Apple HIG:
 * 1. {@link HanToggleSwitch}: 50x28dp capsule track inside a 54x48dp automotive touch zone driven by
 *    {@link HanMotion.AnalyticSpring1D}, standard Android View click/press lifecycle, and full
 *    Switch accessibility semantics.
 * 2. {@link HanSegmentedBar}: Segmented tab/mode bar (>=48dp touch height) with dual-spring liquid
 *    stretch capsule indicator (leading 0.18s + trailing 0.30s AnalyticSpring1D springs, 0% idle CPU,
 *    zero per-frame shader allocations, live material hot-sync).
 * 3. {@link #settingSwitchRow} / {@link #settingActionRow}: Standardized setting rows with inset dividers.
 * 4. {@link #styleRailNavItem}: Restrained translucent accent wash + crisp vertical pill indicator.
 *
 * Layer contract: L2 — depends ONLY on L0 {@link HanDesignTokens} and L1 {@link HanMotion},
 * {@link HanLiquidGlass}, {@link HanDockIcons}. Pure Java 8 / minSdk 16 compatible.
 */
public final class HanUiControls {

    /** WCAG 2.1 AA >= 5.5:1 cobalt accent text/fill for light mode & white-on-blue segmented pills. */
    private static final int LIGHT_ACCENT_TEXT = 0xFF1554B8;
    private static final int SOLID_SELECTED_BG = 0xFF1D5CE0;

    private HanUiControls() { }

    private static int dp(Context c, float dpVal) {
        float den = (c != null && c.getResources() != null && c.getResources().getDisplayMetrics() != null)
            ? c.getResources().getDisplayMetrics().density : 1f;
        return Math.round(dpVal * den);
    }

    private static TextView labelTv(Context c, String text, float sp, int color, boolean bold) {
        TextView t = new TextView(c);
        t.setText(text != null ? text : "");
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        t.setIncludeFontPadding(false);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    // ───────────────────────── 1. Analytic-Spring Automotive Toggle Switch ─────────────────────────

    public interface OnCheckedChangeListener {
        void onCheckedChanged(boolean checked);
    }

    public static final class HanToggleSwitch extends View {
        private boolean checked;
        private boolean light;
        private final float d;
        private final HanMotion.AnalyticSpring1D progressSpring;
        private final HanMotion.AnalyticSpring1D squishSpring;
        private long lastFrameMs = 0L;
        private boolean animating = false;
        private OnCheckedChangeListener listener;

        private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint rimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint thumbShadowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint thumbPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF trackRect = new RectF();
        private final RectF thumbRect = new RectF();

        private final Runnable frameTicker = new Runnable() {
            @Override
            public void run() {
                if (!animating) return;
                long now = SystemClock.uptimeMillis();
                double dt = lastFrameMs > 0L ? Math.max(0.0, (now - lastFrameMs) / 1000.0) : 0.016;
                lastFrameMs = now;
                if (dt > 0.5) {
                    settleImmediately();
                    return;
                }
                if (dt > 0.0) {
                    progressSpring.step(HanMotion.SPRING_SWITCH, dt);
                    squishSpring.step(HanMotion.SPRING_PILL_LEAD, dt);
                }
                invalidate();
                if (progressSpring.isSettled() && squishSpring.isSettled()) {
                    animating = false;
                    lastFrameMs = 0L;
                } else {
                    postOnAnimation(this);
                }
            }
        };

        public HanToggleSwitch(Context c, boolean initialChecked, boolean light) {
            super(c);
            this.d = c.getResources().getDisplayMetrics().density;
            this.checked = initialChecked;
            this.light = light;
            this.progressSpring = HanMotion.AnalyticSpring1D.normalized(initialChecked ? 1.0 : 0.0);
            this.squishSpring = HanMotion.AnalyticSpring1D.normalized(0.0);
            setClickable(true);
            setFocusable(true);
            rimPaint.setStyle(Paint.Style.STROKE);
            rimPaint.setStrokeWidth(Math.max(1f, 0.9f * d));
        }

        public void setOnCheckedChangeListener(OnCheckedChangeListener l) {
            this.listener = l;
        }

        public boolean isChecked() {
            return checked;
        }

        public void setChecked(boolean next, boolean animate) {
            boolean changed = this.checked != next;
            this.checked = next;
            boolean allowAnim = animate && !HanMotion.isSystemAnimationsDisabled(getContext())
                && !HanMotion.isReducedMotion(getContext());
            if (!allowAnim) {
                settleImmediately();
            } else if (changed) {
                progressSpring.retarget(next ? 1.0 : 0.0);
                startAnimLoop();
            }
        }

        public void setLightMode(boolean light) {
            if (this.light != light) {
                this.light = light;
                invalidate();
            }
        }

        private void settleImmediately() {
            removeCallbacks(frameTicker);
            animating = false;
            lastFrameMs = 0L;
            if (progressSpring != null) progressSpring.snap(checked ? 1.0 : 0.0);
            if (squishSpring != null) squishSpring.snap(0.0);
            invalidate();
        }

        private void startAnimLoop() {
            if (animating) return;
            animating = true;
            lastFrameMs = SystemClock.uptimeMillis();
            postOnAnimation(frameTicker);
        }

        @Override
        public void setPressed(boolean pressed) {
            boolean prev = isPressed();
            super.setPressed(pressed);
            if (prev == pressed || squishSpring == null) return;
            if (HanMotion.isSystemAnimationsDisabled(getContext()) || HanMotion.isReducedMotion(getContext())) {
                squishSpring.snap(0.0);
                invalidate();
                return;
            }
            squishSpring.retarget(pressed && isEnabled() ? 1.0 : 0.0);
            startAnimLoop();
        }

        @Override
        public boolean performClick() {
            if (!isEnabled()) return false;
            super.performClick();
            try { performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY); } catch (Throwable ignored) { }
            boolean next = !checked;
            setChecked(next, true);
            if (listener != null) listener.onCheckedChanged(next);
            return true;
        }

        @Override
        public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
            super.onInitializeAccessibilityNodeInfo(info);
            info.setClassName(Switch.class.getName());
            info.setCheckable(true);
            info.setChecked(checked);
        }

        @Override
        protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            invalidate();
        }

        @Override
        protected void onDetachedFromWindow() {
            settleImmediately();
            super.onDetachedFromWindow();
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            int w = Math.round(54f * d);
            int h = Math.round(48f * d); // Full automotive 48dp touch height
            setMeasuredDimension(resolveSize(w, widthMeasureSpec), resolveSize(h, heightMeasureSpec));
        }

        @Override
        protected void onDraw(Canvas c) {
            float w = getWidth();
            float h = getHeight();
            if (w <= 0f || h <= 0f) return;

            float trackW = Math.min(w, 50f * d);
            float trackH = 28f * d;
            float left = (w - trackW) * 0.5f;
            float top = (h - trackH) * 0.5f;
            float r = trackH * 0.5f;

            float p = clamp01((float) progressSpring.getPos());
            float sq = clamp01((float) squishSpring.getPos());

            int offBg = light ? 0xFFD0DCEB : 0xFF283A54;
            int onBg = SOLID_SELECTED_BG;
            trackPaint.setColor(lerpColor(offBg, onBg, p));
            trackRect.set(left, top, left + trackW, top + trackH);
            c.drawRoundRect(trackRect, r, r, trackPaint);

            int offRim = light ? 0x22102247 : 0x2E9CC8F5;
            int onRim = 0x58B4DCFF;
            rimPaint.setColor(lerpColor(offRim, onRim, p));
            float inset = rimPaint.getStrokeWidth() * 0.5f;
            trackRect.set(left + inset, top + inset, left + trackW - inset, top + trackH - inset);
            c.drawRoundRect(trackRect, r - inset, r - inset, rimPaint);

            float pad = 3f * d;
            float knobH = trackH - pad * 2f;
            float stretch = sq * 4.5f * d;
            float knobW = knobH + stretch;
            float travel = trackW - pad * 2f - knobW;
            float knobX = left + pad + travel * p;
            float knobY = top + pad;

            thumbShadowPaint.setColor(light ? 0x2E102247 : 0x4C000000);
            thumbRect.set(knobX, knobY + 1.2f * d, knobX + knobW, knobY + knobH + 1.2f * d);
            c.drawRoundRect(thumbRect, knobH * 0.5f, knobH * 0.5f, thumbShadowPaint);

            thumbPaint.setColor(0xFFFFFFFF);
            thumbRect.set(knobX, knobY, knobX + knobW, knobY + knobH);
            c.drawRoundRect(thumbRect, knobH * 0.5f, knobH * 0.5f, thumbPaint);
        }
    }

    // ───────────────────────── 2. Dual-Spring Liquid Stretch Segmented Bar ─────────────────────────

    public interface OnSegmentSelectedListener {
        void onSegmentSelected(int index);
    }

    /**
     * Segmented tab/mode bar (>=48dp touch height) featuring a two-spring liquid pill indicator
     * ported from MagicView's {@code LiquidPillSminLayer} (leading 0.18s + trailing 0.30s springs).
     * Zero per-frame shader allocations; 0% idle CPU once settled.
     */
    public static final class HanSegmentedBar extends FrameLayout {
        private final float d;
        private boolean light;
        private final String[] labels;
        private final LinearLayout row;
        private final TextView[] textViews;
        private final HanDockIcons.IconView[] iconViews;
        private int selectedIndex = 0;
        private OnSegmentSelectedListener listener;

        private final HanMotion.AnalyticSpring1D leadSpring;
        private final HanMotion.AnalyticSpring1D trailSpring;
        private boolean hasLayout = false;
        private boolean animating = false;
        private long lastFrameMs = 0L;

        private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint trackRimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint pillFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint pillSheenPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint pillRimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF trackRect = new RectF();
        private final RectF pillRect = new RectF();
        private float cachedSheenH = -1f;
        private boolean cachedSheenLight;

        private final Runnable frameTicker = new Runnable() {
            @Override
            public void run() {
                if (!animating) return;
                long now = SystemClock.uptimeMillis();
                double dt = lastFrameMs > 0L ? Math.max(0.0, (now - lastFrameMs) / 1000.0) : 0.016;
                lastFrameMs = now;
                if (dt > 0.5) {
                    settleImmediately();
                    return;
                }
                if (dt > 0.0) {
                    leadSpring.step(HanMotion.SPRING_PILL_LEAD, dt);
                    trailSpring.step(HanMotion.SPRING_PILL_TRAIL, dt);
                }
                invalidate();
                if (leadSpring.isSettled() && trailSpring.isSettled()) {
                    animating = false;
                    lastFrameMs = 0L;
                    updateSegmentColors();
                } else {
                    postOnAnimation(this);
                }
            }
        };

        public HanSegmentedBar(Context c, String[] labels, HanDockIcons.IconKind[] icons,
                               int initialIndex, boolean light, int heightDp) {
            super(c);
            this.d = c.getResources().getDisplayMetrics().density;
            this.light = light;
            this.labels = labels != null ? labels : new String[0];
            this.selectedIndex = Math.max(0, Math.min(this.labels.length - 1, initialIndex));
            this.leadSpring = HanMotion.AnalyticSpring1D.create(0.0, 0.25, 1.0);
            this.trailSpring = HanMotion.AnalyticSpring1D.create(0.0, 0.25, 1.0);
            setWillNotDraw(false);

            trackRimPaint.setStyle(Paint.Style.STROKE);
            trackRimPaint.setStrokeWidth(Math.max(1f, 0.9f * d));
            pillRimPaint.setStyle(Paint.Style.STROKE);
            pillRimPaint.setStrokeWidth(Math.max(1f, 1.0f * d));

            int pad = Math.round(4f * d);
            row = new LinearLayout(c);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setPadding(pad, 0, pad, 0); // Full vertical height stays clickable (>=48dp automotive floor)

            int n = this.labels.length;
            textViews = new TextView[n];
            iconViews = new HanDockIcons.IconView[n];
            int itemH = Math.round(Math.max(48, heightDp) * d);

            for (int i = 0; i < n; i++) {
                final int idx = i;
                LinearLayout seg = new LinearLayout(c);
                seg.setOrientation(LinearLayout.HORIZONTAL);
                seg.setGravity(Gravity.CENTER);
                seg.setFocusable(true);
                seg.setPadding(Math.round(8f * d), 0, Math.round(8f * d), 0);

                if (icons != null && i < icons.length && icons[i] != null) {
                    HanDockIcons.IconView iv = new HanDockIcons.IconView(c, icons[i], HanDesignTokens.textSecondary(light));
                    iv.setStrokeDp(1.7f);
                    LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(Math.round(15f * d), Math.round(15f * d));
                    ilp.rightMargin = Math.round(6f * d);
                    seg.addView(iv, ilp);
                    iconViews[i] = iv;
                }

                TextView tv = labelTv(c, this.labels[i], 13f, HanDesignTokens.textSecondary(light), true);
                tv.setGravity(Gravity.CENTER);
                tv.setSingleLine(true);
                tv.setEllipsize(TextUtils.TruncateAt.END);
                seg.addView(tv);
                textViews[i] = tv;

                seg.setOnClickListener(new OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        if (idx == selectedIndex) return;
                        setSelectedIndex(idx, true);
                        if (listener != null) listener.onSegmentSelected(idx);
                        // Re-sync label colors AFTER listener in case listener toggled global material!
                        refreshMaterial();
                    }
                });
                HanMotion.attachPressFeedback(seg, 0.97f);
                row.addView(seg, new LinearLayout.LayoutParams(0, itemH, 1f));
            }
            addView(row, new LayoutParams(-1, -2));
            updateSegmentColors();
        }

        public void setOnSegmentSelectedListener(OnSegmentSelectedListener l) {
            this.listener = l;
        }

        public int getSelectedIndex() {
            return selectedIndex;
        }

        public void setLightMode(boolean light) {
            this.light = light;
            cachedSheenH = -1f;
            updateSegmentColors();
            invalidate();
        }

        /** Synchronizes foreground text/icon contrast & sheen when Liquid/Matte material changes live. */
        public void refreshMaterial() {
            cachedSheenH = -1f;
            updateSegmentColors();
            invalidate();
        }

        public void setSelectedIndex(int index, boolean animate) {
            if (labels.length == 0) return;
            int clamped = Math.max(0, Math.min(labels.length - 1, index));
            this.selectedIndex = clamped;
            if (!hasLayout) {
                updateSegmentColors();
                invalidate();
                return;
            }
            double target = centerXForIndex(clamped);
            boolean allowAnim = animate && !HanMotion.isSystemAnimationsDisabled(getContext())
                && !HanMotion.isReducedMotion(getContext());
            if (!allowAnim) {
                settleImmediately();
            } else {
                leadSpring.retarget(target);
                trailSpring.retarget(target);
                updateSegmentColors();
                startAnimLoop();
            }
        }

        private void settleImmediately() {
            removeCallbacks(frameTicker);
            animating = false;
            lastFrameMs = 0L;
            if (hasLayout) {
                double target = centerXForIndex(selectedIndex);
                leadSpring.snap(target);
                trailSpring.snap(target);
            }
            updateSegmentColors();
            invalidate();
        }

        private void updateSegmentColors() {
            boolean liquid = HanLiquidGlass.isLiquidGlass(getContext());
            // Light mode uses dark accessible cobalt (#1554B8, >6:1) on crisp white glass pill;
            // Dark mode uses crisp white on deep sapphire (#1D5CE0, >5.5:1) pill.
            int selFg = light ? (liquid ? LIGHT_ACCENT_TEXT : 0xFFFFFFFF) : 0xFFFFFFFF;
            int idleFg = HanDesignTokens.textSecondary(light);
            for (int i = 0; i < textViews.length; i++) {
                boolean sel = i == selectedIndex;
                // While pill is still mid-flight in light matte mode, keep destination label readable until settled
                int fg = sel ? ((light && !liquid && animating) ? LIGHT_ACCENT_TEXT : selFg) : idleFg;
                if (row.getChildAt(i) != null) row.getChildAt(i).setSelected(sel);
                if (textViews[i] != null) {
                    textViews[i].setTextColor(fg);
                    textViews[i].setTypeface(sel ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
                }
                if (iconViews[i] != null) iconViews[i].setColor(fg);
            }
        }

        private double centerXForIndex(int idx) {
            int n = labels.length;
            if (n <= 0) return getWidth() * 0.5;
            float pad = 4f * d;
            float segW = Math.max(1f, (getWidth() - pad * 2f) / n);
            return pad + segW * (idx + 0.5f);
        }

        private void startAnimLoop() {
            if (animating) return;
            animating = true;
            lastFrameMs = SystemClock.uptimeMillis();
            postOnAnimation(frameTicker);
        }

        @Override
        protected void onSizeChanged(int w, int h, int ow, int oh) {
            super.onSizeChanged(w, h, ow, oh);
            if (w > 0 && h > 0) {
                double cx = centerXForIndex(selectedIndex);
                leadSpring.snap(cx);
                trailSpring.snap(cx);
                hasLayout = true;
                cachedSheenH = -1f;
            }
        }

        @Override
        protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            refreshMaterial();
        }

        @Override
        protected void onDetachedFromWindow() {
            settleImmediately();
            super.onDetachedFromWindow();
        }

        @Override
        protected void onDraw(Canvas c) {
            int w = getWidth();
            int h = getHeight();
            if (w <= 0 || h <= 0 || labels.length == 0) return;

            boolean liquid = HanLiquidGlass.isLiquidGlass(getContext());
            float trackRad = 14f * d;
            trackPaint.setColor(light
                ? (liquid ? 0xD4E6EEF9 : 0xFFE6EEF8)
                : (liquid ? 0xC8142134 : 0xFF152236));
            trackRect.set(0f, 0f, w, h);
            c.drawRoundRect(trackRect, trackRad, trackRad, trackPaint);

            trackRimPaint.setColor(HanDesignTokens.hairline(light));
            float inset = trackRimPaint.getStrokeWidth() * 0.5f;
            trackRect.set(inset, inset, w - inset, h - inset);
            c.drawRoundRect(trackRect, Math.max(0f, trackRad - inset), Math.max(0f, trackRad - inset), trackRimPaint);

            if (!hasLayout) return;

            float pad = 4f * d;
            float segW = (w - pad * 2f) / labels.length;
            float halfW = segW * 0.5f;
            float leadX = (float) leadSpring.getPos();
            float trailX = (float) trailSpring.getPos();
            float span = Math.abs(leadX - trailX);
            float squeeze = Math.min(2.2f * d, span * 0.015f);

            float pLeft = Math.max(pad, Math.min(leadX, trailX) - halfW);
            float pRight = Math.min(w - pad, Math.max(leadX, trailX) + halfW);
            float pTop = pad + squeeze;
            float pBot = h - pad - squeeze;
            float pRad = 11f * d;

            if (light && liquid) {
                pillFillPaint.setColor(0xF8FFFFFF);
                pillRimPaint.setColor(HanDesignTokens.accentStroke(SOLID_SELECTED_BG, true));
            } else if (liquid) {
                pillFillPaint.setColor(0xEC1D5CE0);
                pillRimPaint.setColor(0x68B8E2FF);
            } else {
                pillFillPaint.setColor(SOLID_SELECTED_BG);
                pillRimPaint.setColor(0x38FFFFFF);
            }
            pillRect.set(pLeft, pTop, pRight, pBot);
            c.drawRoundRect(pillRect, pRad, pRad, pillFillPaint);

            // Fixed resting sheen gradient (zero per-frame LinearGradient allocation during animation!)
            if (liquid) {
                if (cachedSheenH != h || cachedSheenLight != light || pillSheenPaint.getShader() == null) {
                    cachedSheenH = h;
                    cachedSheenLight = light;
                    pillSheenPaint.setShader(new LinearGradient(0f, pad, 0f, h - pad,
                        new int[]{light ? 0x50FFFFFF : 0x3CFFFFFF, 0x00FFFFFF},
                        new float[]{0f, 0.55f}, Shader.TileMode.CLAMP));
                }
                c.drawRoundRect(pillRect, pRad, pRad, pillSheenPaint);
            }

            float ri = pillRimPaint.getStrokeWidth() * 0.5f;
            pillRect.set(pLeft + ri, pTop + ri, pRight - ri, pBot - ri);
            c.drawRoundRect(pillRect, Math.max(0f, pRad - ri), Math.max(0f, pRad - ri), pillRimPaint);
        }
    }

    // ───────────────────────── 3. MagicView-Style Setting Rows & Dividers ─────────────────────────

    public static View insetDivider(Context c, boolean light, int topMarginPx) {
        View div = new View(c);
        div.setBackgroundColor(HanDesignTokens.divider(light));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, Math.max(1, dp(c, 0.8f)));
        lp.topMargin = topMarginPx;
        div.setLayoutParams(lp);
        return div;
    }

    /** Clean horizontal setting row: left title + concise subtitle, right spring HanToggleSwitch. */
    public static LinearLayout settingSwitchRow(Context c, boolean light,
                                                String title, String subtitle, boolean checked,
                                                final OnCheckedChangeListener onChanged) {
        LinearLayout row = new LinearLayout(c);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(c, 52));
        row.setPadding(dp(c, 2), dp(c, 6), dp(c, 2), dp(c, 6));

        LinearLayout texts = new LinearLayout(c);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.addView(labelTv(c, title, 14f, HanDesignTokens.textPrimary(light), true));
        if (subtitle != null && subtitle.length() > 0) {
            TextView st = labelTv(c, subtitle, 12f, HanDesignTokens.textSecondary(light), false);
            st.setSingleLine(false);
            st.setLineSpacing(dp(c, 2), 1f);
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-1, -2);
            slp.topMargin = dp(c, 2);
            texts.addView(st, slp);
        }
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, -2, 1f);
        tlp.rightMargin = dp(c, 14);
        row.addView(texts, tlp);

        final HanToggleSwitch sw = new HanToggleSwitch(c, checked, light);
        sw.setContentDescription(title);
        sw.setOnCheckedChangeListener(onChanged);
        row.addView(sw, new LinearLayout.LayoutParams(dp(c, 54), dp(c, 48)));

        // Single activation path: tapping anywhere on the row invokes sw.performClick()
        row.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (sw.isEnabled()) sw.performClick();
            }
        });
        return row;
    }

    /** Clean horizontal setting action row: left icon + title + subtitle, right value badge + chevron. */
    public static LinearLayout settingActionRow(Context c, boolean light,
                                                HanDockIcons.IconKind icon, String title, String subtitle,
                                                String valueBadge, View.OnClickListener onClick) {
        LinearLayout row = new LinearLayout(c);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(c, 52));
        row.setPadding(dp(c, 6), dp(c, 8), dp(c, 6), dp(c, 8));

        if (icon != null) {
            FrameLayout icBox = new FrameLayout(c);
            icBox.setBackground(HanDesignTokens.roundRect(c, HanDesignTokens.surfaceControl(light), 10f, 0, 0f));
            HanDockIcons.IconView iv = new HanDockIcons.IconView(c, icon, HanDesignTokens.textPrimary(light));
            iv.setStrokeDp(1.7f);
            icBox.addView(iv, new FrameLayout.LayoutParams(dp(c, 16), dp(c, 16), Gravity.CENTER));
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(c, 34), dp(c, 34));
            ilp.rightMargin = dp(c, 12);
            row.addView(icBox, ilp);
        }

        LinearLayout texts = new LinearLayout(c);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.addView(labelTv(c, title, 14f, HanDesignTokens.textPrimary(light), true));
        if (subtitle != null && subtitle.length() > 0) {
            TextView st = labelTv(c, subtitle, 12f, HanDesignTokens.textSecondary(light), false);
            st.setSingleLine(false);
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-1, -2);
            slp.topMargin = dp(c, 2);
            texts.addView(st, slp);
        }
        row.addView(texts, new LinearLayout.LayoutParams(0, -2, 1f));

        if (valueBadge != null && valueBadge.length() > 0) {
            TextView bv = labelTv(c, valueBadge, 12f, HanDesignTokens.textSecondary(light), true);
            bv.setSingleLine(true);
            bv.setPadding(dp(c, 10), dp(c, 4), dp(c, 10), dp(c, 4));
            bv.setBackground(HanDesignTokens.roundRect(c, HanDesignTokens.surfaceControl(light), 10f, HanDesignTokens.hairline(light), 1f));
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(-2, -2);
            blp.leftMargin = dp(c, 8);
            row.addView(bv, blp);
        }

        HanDockIcons.IconView chev = new HanDockIcons.IconView(c, HanDockIcons.IconKind.CHEVRON_R, HanDesignTokens.textMuted(light));
        chev.setStrokeDp(1.7f);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(dp(c, 14), dp(c, 14));
        clp.leftMargin = dp(c, 8);
        row.addView(chev, clp);

        row.setOnClickListener(onClick);
        HanMotion.attachPressFeedback(row, 0.98f);
        return row;
    }

    // ───────────────────────── 4. MagicView-Style Left Navigation Rail Item ─────────────────────────

    /**
     * Styles a Settings Left Navigation Rail item with restrained translucent accent wash +
     * crisp 3.5dp vertical luminous capsule indicator on the left edge (matching MagicView Settings).
     */
    public static void styleRailNavItem(Context c, LinearLayout cell, View indicatorBar,
                                        HanDockIcons.IconView icon, TextView label,
                                        boolean selected, boolean light, boolean isRail) {
        if (cell == null) return;
        cell.setSelected(selected);
        if (selected) {
            int bg = HanDesignTokens.accentWash(SOLID_SELECTED_BG, light);
            int stroke = HanDesignTokens.accentStroke(SOLID_SELECTED_BG, light);
            cell.setBackground(HanDesignTokens.roundRect(c, bg, 12f, stroke, 1f));
            int fg = light ? LIGHT_ACCENT_TEXT : 0xFFFFFFFF;
            int icCol = light ? LIGHT_ACCENT_TEXT : 0xFF66B2FF;
            if (icon != null) icon.setColor(icCol);
            if (label != null) {
                label.setTextColor(fg);
                label.setTypeface(Typeface.DEFAULT_BOLD);
            }
            if (indicatorBar != null) {
                indicatorBar.setVisibility(View.VISIBLE);
                indicatorBar.setBackground(HanDesignTokens.roundRect(c,
                    light ? LIGHT_ACCENT_TEXT : 0xFF4D94FF, 3f, 0, 0f));
            }
        } else {
            cell.setBackground(isRail ? null : HanDesignTokens.roundRect(c, HanDesignTokens.surfaceControl(light), 12f, 0, 0f));
            int fg = HanDesignTokens.textSecondary(light);
            if (icon != null) icon.setColor(fg);
            if (label != null) {
                label.setTextColor(fg);
                label.setTypeface(Typeface.DEFAULT);
            }
            if (indicatorBar != null) indicatorBar.setVisibility(View.INVISIBLE);
        }
    }

    private static float clamp01(float v) {
        return v < 0f ? 0f : (v > 1f ? 1f : v);
    }

    private static int lerpColor(int a, int b, float t) {
        float k = clamp01(t);
        int aa = (a >>> 24) & 0xFF, ar = (a >> 16) & 0xFF, ag = (a >> 8) & 0xFF, ab = a & 0xFF;
        int ba = (b >>> 24) & 0xFF, br = (b >> 16) & 0xFF, bg = (b >> 8) & 0xFF, bb = b & 0xFF;
        int oa = Math.round(aa + (ba - aa) * k);
        int or = Math.round(ar + (br - ar) * k);
        int og = Math.round(ag + (bg - ag) * k);
        int ob = Math.round(ab + (bb - ab) * k);
        return (oa << 24) | (or << 16) | (og << 8) | ob;
    }
}
