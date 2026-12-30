package com.stradaos.hanspace;

import android.app.Dialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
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
 * Reusable Fluid Glass modal sheet matching HanSpace 3.1 Concept A palette.
 * Replaces raw grey Android AlertDialogs and legacy StradaOS screens.
 * Strict Java 8 / minSdk 16 compatible.
 */
public final class HanModalSheet {

    private final Dialog dialog;
    private final Context ctx;
    private final float d;
    private final boolean light;
    private final LinearLayout headerRow;
    private final TextView titleTv;
    private final TextView subTv;
    private final LinearLayout topArea;
    private final ScrollView scrollView;
    private final LinearLayout body;

    public HanModalSheet(Context context, String title, String subtitle, boolean light,
                         float widthFraction, float heightFraction) {
        this.ctx = context;
        this.light = light;
        DisplayMetrics dm = context.getResources().getDisplayMetrics();
        this.d = dm != null && dm.density > 0f ? dm.density : 1f;
        int screenW = dm != null ? dm.widthPixels : 1280;
        int screenH = dm != null ? dm.heightPixels : 720;

        dialog = new Dialog(context);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        Window win = dialog.getWindow();
        if (win != null) {
            win.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            win.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            win.setDimAmount(light ? 0.35f : 0.62f);
            win.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        }

        LinearLayout card = new LinearLayout(context);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(px(20), px(16), px(20), px(16));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(light ? 0xF2EEF4FC : 0xEB0B172B);
        bg.setCornerRadius(px(24));
        bg.setStroke(Math.max(1, px(1)), light ? 0x260F235E : 0x4488CCFF);
        card.setBackground(bg);

        // Header
        headerRow = new LinearLayout(context);
        headerRow.setOrientation(LinearLayout.HORIZONTAL);
        headerRow.setGravity(Gravity.CENTER_VERTICAL);

        LinearLayout titles = new LinearLayout(context);
        titles.setOrientation(LinearLayout.VERTICAL);
        titleTv = tv(context, title != null ? title : "", 18, light ? 0xFF0E1D3B : 0xFFFFFFFF, true);
        titleTv.setSingleLine(true);
        titleTv.setEllipsize(TextUtils.TruncateAt.END);
        titles.addView(titleTv);

        subTv = tv(context, subtitle != null ? subtitle : "", 11.5f, light ? 0xFF4D6485 : 0xB8CFE6FF, false);
        subTv.setSingleLine(true);
        subTv.setEllipsize(TextUtils.TruncateAt.END);
        if (subtitle == null || subtitle.length() == 0) subTv.setVisibility(View.GONE);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-1, -2);
        slp.topMargin = px(2);
        titles.addView(subTv, slp);
        headerRow.addView(titles, new LinearLayout.LayoutParams(0, -2, 1f));

        TextView closeBtn = pill(context, "关闭", light ? 0x160F235E : 0x24FFFFFF, light ? 0xFF0E1D3B : 0xFFFFFFFF, 12);
        closeBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { dismiss(); }
        });
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(-2, px(36));
        clp.leftMargin = px(12);
        headerRow.addView(closeBtn, clp);
        card.addView(headerRow, new LinearLayout.LayoutParams(-1, -2));

        topArea = new LinearLayout(context);
        topArea.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams talp = new LinearLayout.LayoutParams(-1, -2);
        talp.topMargin = px(10);
        card.addView(topArea, talp);

        View div = new View(context);
        div.setBackgroundColor(light ? 0x1A0F235E : 0x24FFFFFF);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(-1, Math.max(1, px(0.8f)));
        dlp.topMargin = px(8);
        dlp.bottomMargin = px(8);
        card.addView(div, dlp);

        scrollView = new ScrollView(context);
        scrollView.setVerticalScrollBarEnabled(false);
        body = new LinearLayout(context);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(0, px(2), 0, px(12));
        scrollView.addView(body, new FrameLayout.LayoutParams(-1, -2));
        card.addView(scrollView, new LinearLayout.LayoutParams(-1, 0, 1f));

        int w = Math.min(screenW - px(28), Math.max(px(340), Math.round(screenW * widthFraction)));
        int h = Math.min(screenH - px(28), Math.max(px(300), Math.round(screenH * heightFraction)));
        dialog.setContentView(card, new ViewGroup.LayoutParams(w, h));
        if (win != null) {
            win.setLayout(w, h);
            win.setGravity(Gravity.CENTER);
        }
        card.setScaleX(0.95f);
        card.setScaleY(0.95f);
        card.setAlpha(0f);
        card.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(210L).start();
    }

    public LinearLayout getTopArea() { return topArea; }
    public LinearLayout getBody() { return body; }
    public ScrollView getScrollView() { return scrollView; }
    public Dialog getDialog() { return dialog; }

    public void setSubtitle(String text) {
        subTv.setText(text != null ? text : "");
        subTv.setVisibility(text != null && text.length() > 0 ? View.VISIBLE : View.GONE);
    }

    public void show() {
        try { dialog.show(); } catch (Throwable ignored) { }
    }

    public void dismiss() {
        try { dialog.dismiss(); } catch (Throwable ignored) { }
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
        t.setPadding(Math.round(14 * den), Math.round(6 * den), Math.round(14 * den), Math.round(6 * den));
        GradientDrawable g = new GradientDrawable();
        g.setColor(bgColor);
        g.setCornerRadius(Math.round(14 * den));
        t.setBackground(g);
        return t;
    }

    public static GradientDrawable roundBg(Context c, int bgColor, float radiusDp, int strokeColor) {
        float den = c.getResources().getDisplayMetrics().density;
        GradientDrawable g = new GradientDrawable();
        g.setColor(bgColor);
        g.setCornerRadius(Math.round(radiusDp * den));
        if ((strokeColor >>> 24) > 0) g.setStroke(Math.max(1, Math.round(1 * den)), strokeColor);
        return g;
    }

    public LinearLayout sectionCard(String header) {
        LinearLayout box = new LinearLayout(ctx);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(px(14), px(12), px(14), px(12));
        box.setBackground(roundBg(ctx, light ? 0x100F235E : 0x18FFFFFF, 16, light ? 0x160F235E : 0x28FFFFFF));
        if (header != null && header.length() > 0) {
            TextView h = tv(ctx, header, 12.5f, light ? 0xFF28466E : 0xCC9AD0FF, true);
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
