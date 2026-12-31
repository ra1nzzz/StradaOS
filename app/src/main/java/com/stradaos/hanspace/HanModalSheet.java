package com.stradaos.hanspace;

import android.app.Dialog;
import android.content.Context;
import android.content.DialogInterface;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.text.TextUtils;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/**
 * HanSpace 3.3+ Concept A Midnight-Slate / Alabaster Automotive Modal Sheet.
 *
 * Single canonical modal dialog component across HanSpace / BYD / DSHGO UI:
 * - Midnight-Slate frosted dark surface (#F0111D2E) / Alabaster light surface (#F7F6F9FE)
 * - Delicate cool-ice softRim hairline frame matching Cristal.Glass.softRim()
 * - 44dp vector close icon button (replaces text "关闭")
 * - Optional Android expanded-width Left Navigation Rail on landscape screens (1920x1080)
 * - Reusable confirmation & monospace text-preview sheet factories (zero AlertDialog fallback)
 * Strict Java 8 / minSdk 16 compatible.
 */
public final class HanModalSheet {

    private final Dialog dialog;
    private final Context ctx;
    private final float d;
    private final boolean light;
    private final boolean landscape;
    private final FrameLayout cardOverlay;
    private final LinearLayout card;
    private final LinearLayout headerRow;
    private final TextView titleTv;
    private final TextView subTv;
    private final TextView feedbackTv;
    private final LinearLayout topArea;
    private final LinearLayout contentSplit;
    private final LinearLayout leftRail;
    private final View railDivider;
    private final ScrollView scrollView;
    private final LinearLayout body;
    private boolean dismissing = false;
    private boolean finalized = false;
    private Runnable pendingFeedbackHide;
    private DialogInterface.OnDismissListener externalDismissListener;

    public HanModalSheet(Context context, String title, String subtitle, boolean light,
                         float widthFraction, float heightFraction) {
        if (context == null) throw new IllegalArgumentException("HanModalSheet requires non-null Context");
        this.ctx = context;
        this.light = light;
        DisplayMetrics dm = context.getResources().getDisplayMetrics();
        this.d = dm != null && dm.density > 0f ? dm.density : 1f;
        int screenW = dm != null ? dm.widthPixels : 1280;
        int screenH = dm != null ? dm.heightPixels : 720;
        this.landscape = screenW >= screenH;

        dialog = new Dialog(context) {
            @Override
            public void cancel() {
                HanModalSheet.this.dismiss();
            }

            @Override
            public void onBackPressed() {
                HanModalSheet.this.dismiss();
            }
        };
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setOnDismissListener(new DialogInterface.OnDismissListener() {
            @Override
            public void onDismiss(DialogInterface d) {
                finalizeDismissLifecycle();
                if (externalDismissListener != null) externalDismissListener.onDismiss(d);
            }
        });
        Window win = dialog.getWindow();
        if (win != null) {
            win.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            win.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            win.setDimAmount(light ? 0.34f : 0.64f);
            win.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        }

        cardOverlay = new FrameLayout(context);
        card = new LinearLayout(context);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(px(22), px(18), px(22), px(18));
        card.setBackground(HanLiquidGlass.createSheetDrawable(
            context, light, HanDesignTokens.RADIUS_SHEET, HanLiquidGlass.TIER_L3));
        cardOverlay.addView(card, new FrameLayout.LayoutParams(-1, -1));

        // Header
        headerRow = new LinearLayout(context);
        headerRow.setOrientation(LinearLayout.HORIZONTAL);
        headerRow.setGravity(Gravity.CENTER_VERTICAL);

        LinearLayout titles = new LinearLayout(context);
        titles.setOrientation(LinearLayout.VERTICAL);
        titleTv = tv(context, title != null ? title : "", 19, HanDesignTokens.textPrimary(light), true);
        titleTv.setSingleLine(true);
        titleTv.setEllipsize(TextUtils.TruncateAt.END);
        titles.addView(titleTv);

        subTv = tv(context, subtitle != null ? subtitle : "", 12f, HanDesignTokens.textSecondary(light), false);
        subTv.setSingleLine(true);
        subTv.setEllipsize(TextUtils.TruncateAt.END);
        if (subtitle == null || subtitle.length() == 0) subTv.setVisibility(View.GONE);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-1, -2);
        slp.topMargin = px(3);
        titles.addView(subTv, slp);
        headerRow.addView(titles, new LinearLayout.LayoutParams(0, -2, 1f));

        // Clean 44dp circular vector Close button (replaces text pill)
        FrameLayout closeBtn = new FrameLayout(context);
        closeBtn.setContentDescription("关闭");
        closeBtn.setBackground(roundBg(context, HanDesignTokens.surfaceControl(light), 22, HanDesignTokens.hairline(light)));
        HanDockIcons.IconView closeIc = new HanDockIcons.IconView(context, HanDockIcons.IconKind.CLOSE, HanDesignTokens.textPrimary(light));
        closeIc.setStrokeDp(1.9f);
        closeBtn.addView(closeIc, new FrameLayout.LayoutParams(px(18), px(18), Gravity.CENTER));
        closeBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { dismiss(); }
        });
        HanMotion.attachPressFeedback(closeBtn);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(px(44), px(44));
        clp.leftMargin = px(14);
        headerRow.addView(closeBtn, clp);
        card.addView(headerRow, new LinearLayout.LayoutParams(-1, -2));

        // Zero-reflow floating inline feedback pill overlay (anchored bottom-center; never shifts buttons!)
        feedbackTv = tv(context, "", 12.5f, HanDesignTokens.textPrimary(light), true);
        feedbackTv.setSingleLine(false);
        feedbackTv.setGravity(Gravity.CENTER);
        feedbackTv.setPadding(px(18), px(10), px(18), px(10));
        feedbackTv.setClickable(false);
        feedbackTv.setFocusable(false);
        feedbackTv.setVisibility(View.GONE);
        if (Build.VERSION.SDK_INT >= 21) {
            feedbackTv.setElevation(px(8));
        }
        FrameLayout.LayoutParams fblp = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        fblp.leftMargin = px(28);
        fblp.rightMargin = px(28);
        fblp.bottomMargin = px(18);
        cardOverlay.addView(feedbackTv, fblp);

        topArea = new LinearLayout(context);
        topArea.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams talp = new LinearLayout.LayoutParams(-1, -2);
        talp.topMargin = px(10);
        card.addView(topArea, talp);

        View div = new View(context);
        div.setBackgroundColor(HanDesignTokens.divider(light));
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(-1, Math.max(1, px(1)));
        dlp.topMargin = px(10);
        dlp.bottomMargin = px(10);
        card.addView(div, dlp);

        // Optional landscape Left Navigation Rail + main ScrollView split
        contentSplit = new LinearLayout(context);
        contentSplit.setOrientation(LinearLayout.HORIZONTAL);

        leftRail = new LinearLayout(context);
        leftRail.setOrientation(LinearLayout.VERTICAL);
        leftRail.setPadding(px(6), px(6), px(6), px(6));
        leftRail.setBackground(roundBg(context, HanDesignTokens.surfaceRail(light), 16, HanDesignTokens.hairline(light)));
        leftRail.setVisibility(View.GONE);
        contentSplit.addView(leftRail, new LinearLayout.LayoutParams(px(184), -1));

        railDivider = new View(context);
        railDivider.setVisibility(View.GONE);
        contentSplit.addView(railDivider, new LinearLayout.LayoutParams(px(14), -1));

        scrollView = new ScrollView(context);
        scrollView.setVerticalScrollBarEnabled(false);
        body = new LinearLayout(context);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(0, px(2), 0, px(14));
        scrollView.addView(body, new FrameLayout.LayoutParams(-1, -2));
        contentSplit.addView(scrollView, new LinearLayout.LayoutParams(0, -1, 1f));

        card.addView(contentSplit, new LinearLayout.LayoutParams(-1, 0, 1f));

        int w = Math.min(screenW - px(28), Math.max(px(360), Math.round(screenW * widthFraction)));
        int h = Math.min(screenH - px(28), Math.max(px(320), Math.round(screenH * heightFraction)));
        dialog.setContentView(cardOverlay, new ViewGroup.LayoutParams(w, h));
        if (win != null) {
            win.setLayout(w, h);
            win.setGravity(Gravity.CENTER);
        }
        cardOverlay.setAlpha(0f);
    }

    public boolean isLandscape() { return landscape; }
    public LinearLayout getTopArea() { return topArea; }
    public LinearLayout getBody() { return body; }
    public ScrollView getScrollView() { return scrollView; }
    public Dialog getDialog() { return dialog; }

    /** Enables the left navigation rail (intended for landscape screens). */
    public LinearLayout enableLeftRail(int widthDp) {
        LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) leftRail.getLayoutParams();
        lp.width = px(widthDp > 100 ? widthDp : 184);
        leftRail.setLayoutParams(lp);
        leftRail.setVisibility(View.VISIBLE);
        railDivider.setVisibility(View.VISIBLE);
        return leftRail;
    }

    /** Hot-refreshes sheet shell surface when glass material style changes while open. */
    public void refreshGlassSurface() {
        card.setBackground(HanLiquidGlass.createSheetDrawable(
            ctx, light, HanDesignTokens.RADIUS_SHEET, HanLiquidGlass.TIER_L3));
        card.invalidate();
    }

    public void setSubtitle(String text) {
        subTv.setText(text != null ? text : "");
        subTv.setVisibility(text != null && text.length() > 0 ? View.VISIBLE : View.GONE);
    }

    public boolean isShowing() {
        try { return dialog.isShowing(); } catch (Throwable ignored) { return false; }
    }

    public boolean isDismissing() {
        return dismissing;
    }

    public void setCancelable(boolean cancelable) {
        try { dialog.setCancelable(cancelable); } catch (Throwable ignored) { }
    }

    public void setOnDismissListener(DialogInterface.OnDismissListener listener) {
        this.externalDismissListener = listener;
    }

    private void finalizeDismissLifecycle() {
        if (finalized) return;
        finalized = true;
        dismissing = false;
        cardOverlay.animate().cancel();
        if (pendingFeedbackHide != null) {
            feedbackTv.removeCallbacks(pendingFeedbackHide);
            pendingFeedbackHide = null;
        }
        feedbackTv.animate().cancel();
        feedbackTv.setVisibility(View.GONE);
    }

    /** Zero-reflow floating inline feedback pill inside the sheet (never shifts controls below). */
    public void showInlineFeedback(String text, boolean ok) {
        if (text == null || text.trim().length() == 0 || dismissing) return;
        if (pendingFeedbackHide != null) {
            feedbackTv.removeCallbacks(pendingFeedbackHide);
            pendingFeedbackHide = null;
        }
        int bgCol = ok
            ? (light ? 0xF014532D : 0xF2123B2A)
            : (light ? 0xF078350F : 0xF24A2C0F);
        int fgCol = ok ? 0xFFECFDF5 : 0xFFFEF3C7;
        int stroke = ok ? HanDesignTokens.STATUS_OK : HanDesignTokens.STATUS_WARN;
        feedbackTv.setText(text);
        feedbackTv.setTextColor(fgCol);
        feedbackTv.setBackground(roundBg(ctx, bgCol, 16, (stroke & 0x00FFFFFF) | 0x88000000));
        HanMotion.fadeSlideIn(feedbackTv, 8f);
        pendingFeedbackHide = new Runnable() {
            public void run() {
                HanMotion.fadeSlideOut(feedbackTv, 6f, null);
            }
        };
        feedbackTv.postDelayed(pendingFeedbackHide, 2800L);
    }

    public boolean show() {
        try {
            dismissing = false;
            finalized = false;
            dialog.show();
            if (dialog.isShowing()) {
                HanMotion.animateSheetEnter(cardOverlay);
                return true;
            }
            return false;
        } catch (Throwable ignored) {
            return false;
        }
    }

    public void dismiss() {
        dismissThen(null);
    }

    /** Dismisses with unified exit motion and runs {@code onAfterDismiss} once after dialog removal. */
    public void dismissThen(final Runnable onAfterDismiss) {
        if (dismissing) return;
        try {
            if (!dialog.isShowing()) {
                finalizeDismissLifecycle();
                dialog.dismiss();
                if (onAfterDismiss != null) onAfterDismiss.run();
                return;
            }
            dismissing = true;
            HanMotion.animateSheetExit(cardOverlay, new Runnable() {
                public void run() {
                    try { dialog.dismiss(); } catch (Throwable ignored) { }
                    finalizeDismissLifecycle();
                    if (onAfterDismiss != null) onAfterDismiss.run();
                }
            });
        } catch (Throwable ignored) {
            finalizeDismissLifecycle();
            try { dialog.dismiss(); } catch (Throwable ignored2) { }
            if (onAfterDismiss != null) onAfterDismiss.run();
        }
    }

    public void dismissImmediate() {
        finalizeDismissLifecycle();
        try { dialog.dismiss(); } catch (Throwable ignored) { }
    }

    /** Canonical Midnight-Slate confirmation modal (replaces legacy AlertDialog.Builder). */
    public static HanModalSheet showConfirm(Context c, boolean light, String title, String message,
                                            String confirmLabel, String cancelLabel,
                                            final Runnable onConfirm, final Runnable onCancel) {
        return showConfirm(c, light, title, message, confirmLabel, cancelLabel, true, false, onConfirm, onCancel);
    }

    /** Canonical Midnight-Slate confirmation modal with explicit cancelable flag set before show(). */
    public static HanModalSheet showConfirm(Context c, boolean light, String title, String message,
                                            String confirmLabel, String cancelLabel, boolean cancelable,
                                            final Runnable onConfirm, final Runnable onCancel) {
        return showConfirm(c, light, title, message, confirmLabel, cancelLabel, cancelable, false, onConfirm, onCancel);
    }

    /** Canonical confirmation modal supporting destructive red primary button styling. */
    public static HanModalSheet showConfirm(Context c, boolean light, String title, String message,
                                            String confirmLabel, String cancelLabel, boolean cancelable, boolean destructive,
                                            final Runnable onConfirm, final Runnable onCancel) {
        final HanModalSheet sheet = new HanModalSheet(c, title, "", light, 0.46f, 0.42f);
        sheet.setCancelable(cancelable);
        final boolean[] decided = {false};
        TextView msgTv = tv(c, message != null ? message : "", 13.5f, HanDesignTokens.textSecondary(light), false);
        msgTv.setSingleLine(false);
        msgTv.setLineSpacing(sheet.px(3), 1f);
        sheet.addSection(msgTv, 0);

        LinearLayout btnRow = new LinearLayout(c);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        final TextView neg = pill(c, cancelLabel != null ? cancelLabel : "取消",
            HanDesignTokens.surfaceControl(light), HanDesignTokens.textPrimary(light), 13.5f);
        final TextView pos = pill(c, confirmLabel != null ? confirmLabel : "确认",
            destructive ? HanDesignTokens.STATUS_DANGER : HanDesignTokens.ACCENT_PRIMARY, 0xFFFFFFFF, 13.5f);
        neg.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (decided[0] || sheet.isDismissing()) return;
                decided[0] = true;
                neg.setEnabled(false);
                pos.setEnabled(false);
                sheet.dismissThen(onCancel);
            }
        });
        btnRow.addView(neg, new LinearLayout.LayoutParams(0, sheet.px(46), 1f));

        pos.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (decided[0] || sheet.isDismissing()) return;
                decided[0] = true;
                neg.setEnabled(false);
                pos.setEnabled(false);
                sheet.dismissThen(onConfirm);
            }
        });
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(0, sheet.px(46), 1f);
        plp.leftMargin = sheet.px(10);
        btnRow.addView(pos, plp);
        sheet.addSection(btnRow, 18);

        sheet.setOnDismissListener(new DialogInterface.OnDismissListener() {
            public void onDismiss(DialogInterface d) {
                if (!decided[0]) {
                    decided[0] = true;
                    if (onCancel != null) onCancel.run();
                }
            }
        });
        sheet.show();
        return sheet;
    }

    /** Canonical selectable monospace preview modal with optional Copy CTA. */
    public static HanModalSheet showTextPreview(Context c, boolean light, String title, String subtitle,
                                                String bodyText, String copyLabel, final Runnable onCopy) {
        final HanModalSheet sheet = new HanModalSheet(c, title, subtitle, light, 0.62f, 0.68f);
        TextView msgTv = tv(c, bodyText != null ? bodyText : "", 11.5f, HanDesignTokens.textPrimary(light), false);
        msgTv.setSingleLine(false);
        msgTv.setTypeface(Typeface.MONOSPACE);
        msgTv.setTextIsSelectable(true);
        msgTv.setPadding(sheet.px(14), sheet.px(12), sheet.px(14), sheet.px(12));
        msgTv.setBackground(roundBg(c, HanDesignTokens.surfaceCard(light), HanDesignTokens.RADIUS_CARD,
            HanDesignTokens.hairline(light)));
        sheet.addSection(msgTv, 0);

        LinearLayout btnRow = new LinearLayout(c);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        if (onCopy != null) {
            TextView cp = pill(c, copyLabel != null ? copyLabel : "一键复制",
                HanDesignTokens.ACCENT_PRIMARY, 0xFFFFFFFF, 13.5f);
            cp.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    onCopy.run();
                    sheet.showInlineFeedback("已复制到剪贴板", true);
                }
            });
            btnRow.addView(cp, new LinearLayout.LayoutParams(0, sheet.px(46), 1f));
        }
        TextView cls = pill(c, "关闭", HanDesignTokens.surfaceControl(light), HanDesignTokens.textPrimary(light), 13.5f);
        cls.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { sheet.dismiss(); }
        });
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, sheet.px(46), 1f);
        if (onCopy != null) clp.leftMargin = sheet.px(10);
        btnRow.addView(cls, clp);
        sheet.addSection(btnRow, 14);
        sheet.show();
        return sheet;
    }

    public int px(float dp) {
        return Math.round(dp * d);
    }

    public static TextView tv(Context c, String text, float sp, int color, boolean bold) {
        TextView t = new TextView(c);
        t.setText(text != null ? text : "");
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        t.setIncludeFontPadding(false);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    public static TextView pill(Context c, String text, int bgColor, int fgColor, float sp) {
        float den = c.getResources().getDisplayMetrics().density;
        TextView t = tv(c, text, sp, fgColor, true);
        t.setGravity(Gravity.CENTER);
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        t.setPadding(Math.round(14 * den), Math.round(8 * den), Math.round(14 * den), Math.round(8 * den));
        GradientDrawable g = new GradientDrawable();
        g.setColor(bgColor);
        g.setCornerRadius(Math.round(HanDesignTokens.RADIUS_CHIP * den));
        t.setBackground(g);
        HanMotion.attachPressFeedback(t);
        return t;
    }

    /** Crisp icon + label pill button (replaces emoji-prefixed pills). */
    public static LinearLayout iconPill(Context c, HanDockIcons.IconKind icon, String text,
                                        int bgColor, int fgColor, int strokeColor, float sp) {
        float den = c.getResources().getDisplayMetrics().density;
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.HORIZONTAL);
        box.setGravity(Gravity.CENTER);
        box.setPadding(Math.round(12 * den), Math.round(8 * den), Math.round(14 * den), Math.round(8 * den));
        box.setBackground(roundBg(c, bgColor, HanDesignTokens.RADIUS_CHIP, strokeColor));
        if (icon != null) {
            HanDockIcons.IconView iv = new HanDockIcons.IconView(c, icon, fgColor);
            iv.setStrokeDp(1.75f);
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(Math.round(16 * den), Math.round(16 * den));
            ilp.rightMargin = Math.round(7 * den);
            box.addView(iv, ilp);
        }
        TextView t = tv(c, text, sp, fgColor, true);
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        box.addView(t);
        HanMotion.attachPressFeedback(box);
        return box;
    }

    public static GradientDrawable roundBg(Context c, int bgColor, float radiusDp, int strokeColor) {
        float den = c.getResources().getDisplayMetrics().density;
        GradientDrawable g = new GradientDrawable();
        g.setColor(bgColor);
        g.setCornerRadius(Math.round(radiusDp * den));
        if ((strokeColor >>> 24) > 0) g.setStroke(Math.max(1, Math.round(1 * den)), strokeColor);
        return g;
    }

    /** Tonal-elevation section container (no harsh neon borders). */
    public LinearLayout sectionCard(String header) {
        LinearLayout box = new LinearLayout(ctx);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(px(16), px(14), px(16), px(14));
        box.setBackground(roundBg(ctx, HanDesignTokens.surfaceCard(light), HanDesignTokens.RADIUS_CARD,
            HanDesignTokens.hairline(light)));
        if (header != null && header.length() > 0) {
            TextView h = tv(ctx, header, 12.5f, HanDesignTokens.textSecondary(light), true);
            box.addView(h);
        }
        return box;
    }

    public void addSection(View v, float topMarginDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = px(topMarginDp);
        body.addView(v, lp);
    }
}
