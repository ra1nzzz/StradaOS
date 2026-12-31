package com.stradaos.hanspace;

import android.app.Activity;
import android.app.Dialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.DialogInterface;
import android.content.SharedPreferences;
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

import java.util.List;

/**
 * 汉Space 2.2 四标签权限体检、ADB 授权脚本复制、StepAudio 3 实时语音概览与快速上手向导对话框。
 * 兼容 Java 8 / minSdk 16，零 lambda、零外部依赖。
 */
public final class BydSetupWizardDialog {

    public interface Host {
        void onRequestRuntimePermissions(String[] perms);
        void onOpenVoiceSettings();
        void onTestWakeWord();
    }

    private static final String[] TAB_NAMES = {
        "权限体检与开启",
        "一键复制 ADB",
        "语音与实时对话",
        "快速上手攻略"
    };

    private static final String[] ADB_MODES = {
        "全部推荐命令",
        "仅 BYD 车控",
        "主屏与小迪共存"
    };

    private final Activity act;
    private final float k;
    private final boolean light;
    private final Host host;
    private final Dialog dialog;
    private final FrameLayout rootOverlay;
    private final LinearLayout root;

    private final int bgCard;
    private final int bgInner;
    private final int bgBtn;
    private final int fgText;
    private final int fgSoft;
    private final int fgMuted;
    private final int accent = HanDesignTokens.ACCENT_PRIMARY;
    private final int good = HanDesignTokens.STATUS_OK;
    private final int warn = HanDesignTokens.STATUS_WARN;

    private final TextView feedbackTv;
    private final TextView[] tabViews = new TextView[TAB_NAMES.length];
    private final ScrollView scroll;
    private final LinearLayout body;

    private int activeTab = 0;
    private int adbPreset = 0;
    private int scrollRestoreGen = 0;
    private boolean dismissing = false;
    private boolean finalized = false;
    private Runnable pendingFeedbackHide;

    private BydSetupWizardDialog(Activity act, float scale, boolean light, Host host) {
        this.act = act;
        this.k = scale > 0f ? scale : 1f;
        this.light = light;
        this.host = host;

        bgCard = HanDesignTokens.surfaceSheet(light);
        bgInner = HanDesignTokens.surfaceCard(light);
        bgBtn = HanDesignTokens.surfaceControl(light);
        fgText = HanDesignTokens.textPrimary(light);
        fgSoft = HanDesignTokens.textSecondary(light);
        fgMuted = HanDesignTokens.textMuted(light);

        dialog = new Dialog(act) {
            @Override public void cancel() { dismissAnimated(null); }
            @Override public void onBackPressed() { dismissAnimated(null); }
        };
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setOnDismissListener(new DialogInterface.OnDismissListener() {
            @Override public void onDismiss(DialogInterface d) { finalizeWizardLifecycle(); }
        });
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            dialog.getWindow().setDimAmount(light ? 0.34f : 0.64f);
        }

        DisplayMetrics dm = act.getResources().getDisplayMetrics();
        int screenW = dm != null ? dm.widthPixels : 1280;
        int screenH = dm != null ? dm.heightPixels : 720;
        int dlgW = Math.round(screenW * (screenW < screenH ? 0.95f : 0.86f));
        int dlgH = Math.round(screenH * 0.86f);

        rootOverlay = new FrameLayout(act);
        root = new LinearLayout(act);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(px(20), px(16), px(20), px(16));
        root.setBackground(HanDesignTokens.roundRectPx(
            bgCard, px(HanDesignTokens.RADIUS_SHEET),
            HanDesignTokens.hairlineStrong(light), Math.max(1, px(1))));
        rootOverlay.addView(root, new FrameLayout.LayoutParams(-1, -1));

        // 顶部标题栏
        LinearLayout head = new LinearLayout(act);
        head.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout titles = new LinearLayout(act);
        titles.setOrientation(LinearLayout.VERTICAL);
        titles.addView(tv("权限体检与上手向导", 20, fgText, true));
        titles.addView(tv("比亚迪汉 DM-i · 车控授权与语音配置一站检查", 12, fgMuted, false));
        head.addView(titles, new LinearLayout.LayoutParams(0, -2, 1));

        TextView refreshBtn = pill("刷新", bgBtn, fgText, 12.5f);
        refreshBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                renderTabPreserveScroll();
                showInlineFeedback("已重新检查车机权限状态", true);
            }
        });
        head.addView(refreshBtn, lp(px(68), px(42), px(8), 0));

        FrameLayout closeBtn = new FrameLayout(act);
        closeBtn.setContentDescription("关闭");
        closeBtn.setBackground(HanDesignTokens.roundRectPx(
            bgBtn, px(22), HanDesignTokens.hairline(light), Math.max(1, px(1))));
        HanDockIcons.IconView closeIc = new HanDockIcons.IconView(act, HanDockIcons.IconKind.CLOSE, fgText);
        closeIc.setStrokeDp(1.9f);
        closeBtn.addView(closeIc, new FrameLayout.LayoutParams(px(18), px(18), Gravity.CENTER));
        closeBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { dismissAnimated(null); }
        });
        HanMotion.attachPressFeedback(closeBtn);
        head.addView(closeBtn, lp(px(44), px(44), px(8), 0));
        root.addView(head);

        // Zero-reflow floating inline feedback pill anchored bottom-center
        feedbackTv = tv("", 12.5f, fgText, true);
        feedbackTv.setSingleLine(false);
        feedbackTv.setGravity(Gravity.CENTER);
        feedbackTv.setPadding(px(18), px(10), px(18), px(10));
        feedbackTv.setClickable(false);
        feedbackTv.setFocusable(false);
        feedbackTv.setVisibility(View.GONE);
        if (Build.VERSION.SDK_INT >= 21) feedbackTv.setElevation(px(8));
        FrameLayout.LayoutParams fbLp = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        fbLp.leftMargin = px(28);
        fbLp.rightMargin = px(28);
        fbLp.bottomMargin = px(18);
        rootOverlay.addView(feedbackTv, fbLp);

        // 4 个分段标签
        LinearLayout tabBar = new LinearLayout(act);
        tabBar.setOrientation(LinearLayout.HORIZONTAL);
        tabBar.setPadding(px(4), px(4), px(4), px(4));
        tabBar.setBackground(HanDesignTokens.roundRectPx(
            bgInner, px(14), HanDesignTokens.hairline(light), Math.max(1, px(1))));
        for (int i = 0; i < TAB_NAMES.length; i++) {
            final int idx = i;
            TextView tb = tv(TAB_NAMES[i], 13, fgSoft, true);
            tb.setGravity(Gravity.CENTER);
            tb.setSingleLine(true);
            tb.setEllipsize(TextUtils.TruncateAt.END);
            tb.setPadding(px(6), px(10), px(6), px(10));
            tb.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) { selectTab(idx); }
            });
            HanMotion.attachPressFeedback(tb);
            tabViews[i] = tb;
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, -2, 1);
            if (i > 0) tlp.leftMargin = px(4);
            tabBar.addView(tb, tlp);
        }
        LinearLayout.LayoutParams tabLp = new LinearLayout.LayoutParams(-1, -2);
        tabLp.topMargin = px(12);
        root.addView(tabBar, tabLp);

        // 主体滚动区域
        scroll = new ScrollView(act);
        scroll.setVerticalScrollBarEnabled(false);
        body = new LinearLayout(act);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(0, px(12), 0, px(12));
        scroll.addView(body, new ViewGroup.LayoutParams(-1, -2));
        LinearLayout.LayoutParams scLp = new LinearLayout.LayoutParams(-1, 0, 1);
        scLp.topMargin = px(4);
        root.addView(scroll, scLp);

        dialog.setContentView(rootOverlay, new ViewGroup.LayoutParams(dlgW, dlgH));
        if (dialog.getWindow() != null) {
            WindowManager.LayoutParams wp = dialog.getWindow().getAttributes();
            wp.width = dlgW;
            wp.height = dlgH;
            dialog.getWindow().setAttributes(wp);
        }
        rootOverlay.setAlpha(0f);

        updateTabStyles();
        renderTab();
    }

    public static void show(Activity act, float scale, boolean light, Host host) {
        if (act == null || act.isFinishing()) return;
        try {
            BydSetupWizardDialog w = new BydSetupWizardDialog(act, scale, light, host);
            w.dialog.show();
            HanMotion.animateSheetEnter(w.rootOverlay);
        } catch (Throwable ignored) { }
    }

    private void finalizeWizardLifecycle() {
        if (finalized) return;
        finalized = true;
        dismissing = false;
        scrollRestoreGen++;
        rootOverlay.animate().cancel();
        if (pendingFeedbackHide != null) {
            feedbackTv.removeCallbacks(pendingFeedbackHide);
            pendingFeedbackHide = null;
        }
        feedbackTv.animate().cancel();
        feedbackTv.setVisibility(View.GONE);
    }

    private void dismissAnimated(final Runnable onAfterDismiss) {
        if (dismissing) return;
        if (!dialog.isShowing()) {
            finalizeWizardLifecycle();
            if (onAfterDismiss != null) onAfterDismiss.run();
            return;
        }
        dismissing = true;
        HanMotion.animateSheetExit(rootOverlay, new Runnable() {
            public void run() {
                try { dialog.dismiss(); } catch (Throwable ignored) { }
                finalizeWizardLifecycle();
                if (onAfterDismiss != null) onAfterDismiss.run();
            }
        });
    }

    private void showInlineFeedback(String msg, boolean ok) {
        if (msg == null || msg.trim().length() == 0 || dismissing) return;
        if (pendingFeedbackHide != null) {
            feedbackTv.removeCallbacks(pendingFeedbackHide);
            pendingFeedbackHide = null;
        }
        int bgCol = ok
            ? (light ? 0xF014532D : 0xF2123B2A)
            : (light ? 0xF078350F : 0xF24A2C0F);
        int fgCol = ok ? 0xFFECFDF5 : 0xFFFEF3C7;
        int stroke = ok ? good : warn;
        feedbackTv.setText(msg);
        feedbackTv.setTextColor(fgCol);
        feedbackTv.setBackground(HanDesignTokens.roundRectPx(bgCol, px(16), (stroke & 0x00FFFFFF) | 0x88000000, Math.max(1, px(1))));
        HanMotion.fadeSlideIn(feedbackTv, 8f);
        pendingFeedbackHide = new Runnable() {
            public void run() {
                HanMotion.fadeSlideOut(feedbackTv, 6f, null);
            }
        };
        feedbackTv.postDelayed(pendingFeedbackHide, 2800L);
    }

    private void selectTab(int idx) {
        if (idx == activeTab) return;
        activeTab = idx;
        scrollRestoreGen++;
        updateTabStyles();
        renderTab();
        scroll.scrollTo(0, 0);
        HanMotion.animateContentSwitch(body);
    }

    private void renderTabPreserveScroll() {
        final int gen = ++scrollRestoreGen;
        final int tabAtRefresh = activeTab;
        final int sy = scroll.getScrollY();
        renderTab();
        scroll.post(new Runnable() {
            public void run() {
                if (!dismissing && !finalized && gen == scrollRestoreGen && tabAtRefresh == activeTab) {
                    scroll.scrollTo(0, sy);
                }
            }
        });
    }

    private void updateTabStyles() {
        for (int i = 0; i < tabViews.length; i++) {
            boolean sel = i == activeTab;
            tabViews[i].setBackground(round(sel ? accent : 0x00000000, 10));
            tabViews[i].setTextColor(sel ? 0xFFFFFFFF : fgSoft);
        }
    }

    private void renderTab() {
        body.removeAllViews();
        if (activeTab == 0) buildPermissionsTab();
        else if (activeTab == 1) buildAdbTab();
        else if (activeTab == 2) buildVoiceTab();
        else buildGuideTab();
    }

    // ───────────────────────── Tab 0: 权限体检与开启 ─────────────────────────

    private void buildPermissionsTab() {
        List<BydCarActions.PermissionItem> items = BydCarActions.inspectDetailedPermissions(act);
        int okCount = 0;
        for (int i = 0; i < items.size(); i++) {
            if (items.get(i).granted) okCount++;
        }

        LinearLayout sum = card("体检摘要：已就绪 " + okCount + " / " + items.size() + " 项");
        sum.addView(tv("以下均通过车机原厂系统设置安全开启，无需修改系统文件。", 12, fgSoft, false), topLp(4));
        LinearLayout quick = new LinearLayout(act);
        quick.addView(actionBtn("自启动管理", new View.OnClickListener() {
            public void onClick(View v) { BydCarActions.openAutoStartSettings(act); }
        }), new LinearLayout.LayoutParams(0, px(42), 1));
        quick.addView(actionBtn("车机设置", new View.OnClickListener() {
            public void onClick(View v) { BydCarActions.openCarSettings(act); }
        }), weightLp(1, 8, px(42)));
        quick.addView(actionBtn("车机调试开关", new View.OnClickListener() {
            public void onClick(View v) { BydCarActions.openAdbSettings(act); }
        }), weightLp(1, 8, px(42)));
        sum.addView(quick, topLp(8));
        body.addView(sum);

        final SharedPreferences sp = act.getSharedPreferences("launcher", Context.MODE_PRIVATE);
        final boolean bootOn = sp.getBoolean("boot_open", false);
        final boolean guardPref = sp.getBoolean("home_guard", false);
        final boolean accOn = BydCarActions.isAccessibilityGuardEnabled(act);
        final boolean guardActive = guardPref && accOn;

        LinearLayout coexist = card("与原车首页共存配置");
        TextView coDesc = tv(
            "汉Space 专为比亚迪车机适配，可直接安装且不覆盖原厂首页。开启以下两项即可开机进入并按 HOME 键直达：",
            12, fgSoft, false);
        coDesc.setSingleLine(false);
        coDesc.setLineSpacing(px(3), 1f);
        coexist.addView(coDesc, topLp(5));

        LinearLayout bootRow = new LinearLayout(act);
        bootRow.setOrientation(LinearLayout.HORIZONTAL);
        bootRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout bootInfo = new LinearLayout(act);
        bootInfo.setOrientation(LinearLayout.VERTICAL);
        bootInfo.addView(tv((bootOn ? "✓ 已开启 · " : "○ 已关闭 · ") + "开机自动启动汉Space",
            12, bootOn ? good : warn, true));
        TextView bootSub = tv("需同时开启车机「自启动管理」与「悬浮窗权限」", 11, fgMuted, false);
        bootSub.setSingleLine(false);
        bootInfo.addView(bootSub, topLp(2));
        bootRow.addView(bootInfo, new LinearLayout.LayoutParams(0, -2, 1));
        TextView bootBtn = pill(bootOn ? "关闭" : "开启", bootOn ? bgBtn : accent,
            bootOn ? fgText : 0xFFFFFFFF, 12.5f);
        bootBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                sp.edit().putBoolean("boot_open", !bootOn).apply();
                renderTabPreserveScroll();
                showInlineFeedback(!bootOn ? "已开启开机自启动" : "已关闭开机自启动", true);
            }
        });
        bootRow.addView(bootBtn, lp(px(76), px(40), px(10), 0));
        coexist.addView(bootRow, topLp(10));

        LinearLayout guardRow = new LinearLayout(act);
        guardRow.setOrientation(LinearLayout.HORIZONTAL);
        guardRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout guardInfo = new LinearLayout(act);
        guardInfo.setOrientation(LinearLayout.VERTICAL);
        guardInfo.addView(tv((guardActive ? "✓ 已开启 · " : "○ 未就绪 · ") + "按 HOME 键自动返回汉Space",
            12, guardActive ? good : warn, true));
        TextView guardSub = tv(accOn
            ? "双通道守护（HOME 广播 + 窗口监听，已适配布丁/原厂首页）"
            : "需开启「无障碍服务」与「悬浮窗权限」（Android 10 后台拉起必开）",
            11, fgMuted, false);
        guardSub.setSingleLine(false);
        guardInfo.addView(guardSub, topLp(2));
        guardRow.addView(guardInfo, new LinearLayout.LayoutParams(0, -2, 1));
        TextView guardBtn = pill(guardActive ? "关闭" : (accOn ? "开启" : "去开启"),
            guardActive ? bgBtn : accent, guardActive ? fgText : 0xFFFFFFFF, 12.5f);
        guardBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (guardActive) {
                    sp.edit()
                        .putBoolean("home_guard", false)
                        .putBoolean(NotifArt.PREF_HOME_GUARD_USER_OFF, true)
                        .apply();
                    NotifArt.refresh();
                    renderTabPreserveScroll();
                    showInlineFeedback("已暂停 HOME 键自动返回", true);
                } else {
                    sp.edit()
                        .putBoolean("home_guard", true)
                        .putBoolean(NotifArt.PREF_HOME_GUARD_USER_OFF, false)
                        .apply();
                    NotifArt.refresh();
                    if (!BydCarActions.isAccessibilityGuardEnabled(act)) {
                        showInlineFeedback("请在系统无障碍页面开启「汉Space 守护服务」", false);
                        BydCarActions.openAccessibilitySettings(act);
                    } else {
                        renderTabPreserveScroll();
                        showInlineFeedback("已开启 HOME 键自动返回（支持布丁/原车首页）", true);
                    }
                }
            }
        });
        guardRow.addView(guardBtn, lp(px(76), px(40), px(10), 0));
        coexist.addView(guardRow, topLp(10));

        TextView guardDiag = tv(NotifArt.describeGuardStatus(act)
            + "\n提示：若正在使用布丁桌面，请同时开启本应用「悬浮窗权限」，并关闭布丁桌面的「HOME 键接管/无障碍」避免互相抢占。",
            11, fgSoft, false);
        guardDiag.setSingleLine(false);
        guardDiag.setLineSpacing(px(2), 1f);
        guardDiag.setPadding(px(10), px(8), px(10), px(8));
        guardDiag.setBackground(round(bgInner, 10));
        coexist.addView(guardDiag, topLp(8));

        body.addView(coexist, topLp(10));
        body.addView(buildShizukuPersistCard(), topLp(10));

        for (int i = 0; i < items.size(); i++) {
            final BydCarActions.PermissionItem it = items.get(i);
            LinearLayout row = new LinearLayout(act);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(px(14), px(10), px(12), px(10));
            row.setBackground(round(bgInner, 14));

            LinearLayout info = new LinearLayout(act);
            info.setOrientation(LinearLayout.VERTICAL);
            String badge = it.granted ? "✓ 已开启 · " : (it.required ? "○ 必开 · " : "○ 可选 · ");
            TextView title = tv(badge + it.title, 13, it.granted ? good : (it.required ? warn : fgText), true);
            title.setSingleLine(true);
            title.setEllipsize(TextUtils.TruncateAt.END);
            info.addView(title);
            TextView desc = tv(it.description, 11, fgSoft, false);
            desc.setSingleLine(false);
            info.addView(desc, topLp(3));
            row.addView(info, new LinearLayout.LayoutParams(0, -2, 1));

            TextView btn = pill(labelForAction(it.actionKey, it.granted), it.granted ? bgBtn : accent,
                it.granted ? fgText : 0xFFFFFFFF, 12);
            btn.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) { handlePermAction(it.actionKey); }
            });
            row.addView(btn, lp(px(88), px(36), px(10), 0));

            body.addView(row, topLp(8));
        }
    }

    private LinearLayout buildShizukuPersistCard() {
        final SharedPreferences sp = act.getSharedPreferences("launcher", Context.MODE_PRIVATE);
        final boolean hasWss = BydAdbKeeper.hasWriteSecureSettings(act);
        final boolean keepOn = sp.getBoolean(BydAdbKeeper.PREF_ADB_KEEPALIVE, true);
        final boolean adbOn = BydAdbKeeper.isAdbSettingEnabled(act);

        LinearLayout box = card("车控授权与自动恢复（免连电脑）");
        String statusText = "Shizuku 服务：" + BydShizukuBridge.describeStatus(act)
            + "\n系统设置权限：" + (hasWss ? "✓ 已获得（开机将尝试自动恢复连接）" : "○ 待授权（通过 Shizuku 或电脑授权一次即可）")
            + "\n车机调试开关：" + (adbOn ? "✓ 已开启" : "○ 未开启（可点下方直达车机调试页面）");
        TextView stTv = tv(statusText, 12, fgSoft, false);
        stTv.setSingleLine(false);
        stTv.setLineSpacing(px(3), 1f);
        box.addView(stTv, topLp(6));

        LinearLayout keepRow = new LinearLayout(act);
        keepRow.setOrientation(LinearLayout.HORIZONTAL);
        keepRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout keepInfo = new LinearLayout(act);
        keepInfo.setOrientation(LinearLayout.VERTICAL);
        keepInfo.addView(tv((keepOn ? "✓ 已开启 · " : "○ 已关闭 · ") + "开机自动恢复调试与无障碍守护",
            12, keepOn ? good : warn, true));
        TextView keepSub = tv("完成一次授权后，每次通电自动维持状态，无需重复设置", 11, fgMuted, false);
        keepSub.setSingleLine(false);
        keepInfo.addView(keepSub, topLp(2));
        keepRow.addView(keepInfo, new LinearLayout.LayoutParams(0, -2, 1));
        TextView keepBtn = pill(keepOn ? "关闭" : "开启", keepOn ? bgBtn : accent,
            keepOn ? fgText : 0xFFFFFFFF, 12.5f);
        keepBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                sp.edit().putBoolean(BydAdbKeeper.PREF_ADB_KEEPALIVE, !keepOn).apply();
                if (!keepOn && hasWss) BydAdbKeeper.applyOnBootOrLaunch(act);
                renderTabPreserveScroll();
                showInlineFeedback(!keepOn ? "已开启开机自愈" : "已关闭开机自愈", true);
            }
        });
        keepRow.addView(keepBtn, lp(px(72), px(38), px(10), 0));
        box.addView(keepRow, topLp(8));

        LinearLayout btnRow = new LinearLayout(act);
        TextView grantBtn = pill("Shizuku 一键授权固化", accent, 0xFFFFFFFF, 12.5f);
        grantBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { handleShizukuGrantClick(); }
        });
        TextView adbBtn = pill("直达调试开关", bgBtn, fgText, 12.5f);
        adbBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (!BydCarActions.openAdbSettings(act)) {
                    showInlineFeedback("当前设备未提供车机工程调试入口", false);
                }
            }
        });
        TextView shizBtn = pill("打开 Shizuku", bgBtn, fgText, 12.5f);
        shizBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (!BydCarActions.openShizukuApp(act)) {
                    showInlineFeedback("车机尚未安装 Shizuku 应用", false);
                }
            }
        });
        btnRow.addView(grantBtn, new LinearLayout.LayoutParams(0, px(44), 1.35f));
        btnRow.addView(adbBtn, weightLp(1.05f, 8, px(44)));
        btnRow.addView(shizBtn, weightLp(0.95f, 8, px(44)));
        box.addView(btnRow, topLp(10));
        return box;
    }

    private void handleShizukuGrantClick() {
        if (!BydShizukuBridge.isInstalled(act)) {
            showInlineFeedback("车机尚未安装 Shizuku，可先安装或切到「一键复制 ADB」页授权", false);
            return;
        }
        if (!BydShizukuBridge.isBinderAlive()) {
            showInlineFeedback("Shizuku 尚未启动：请先点「直达调试开关」开启调试，再在 Shizuku 中点击启动", false);
            BydCarActions.openShizukuApp(act);
            return;
        }
        if (!BydShizukuBridge.isPermissionGranted()) {
            showInlineFeedback("请在弹窗中允许汉Space使用 Shizuku…", true);
            BydShizukuBridge.requestPermission(new BydShizukuBridge.PermissionCallback() {
                public void onResult(boolean granted) {
                    if (granted) {
                        runShizukuGrant();
                    } else {
                        showInlineFeedback("Shizuku 授权未通过", false);
                        renderTabPreserveScroll();
                    }
                }
            });
            return;
        }
        runShizukuGrant();
    }

    private void runShizukuGrant() {
        showInlineFeedback("正在批量授权并固化配置…", true);
        BydShizukuBridge.grantAllAndPersistViaShizuku(act, new BydShizukuBridge.GrantCallback() {
            public void onFinished(int okCount, int totalCount, String summary) {
                showInlineFeedback(summary, okCount > 0);
                renderTabPreserveScroll();
            }
        });
    }

    private String labelForAction(String key, boolean granted) {
        if ("adb_guide".equals(key)) return "ADB 命令";
        if ("runtime_audio".equals(key) || "runtime_location".equals(key)) {
            return granted ? "重新检查" : "申请权限";
        }
        return granted ? "查看" : "去开启";
    }

    private void handlePermAction(String key) {
        if ("runtime_audio".equals(key)) {
            if (host != null) {
                host.onRequestRuntimePermissions(new String[]{"android.permission.RECORD_AUDIO"});
            } else {
                BydCarActions.openAppDetails(act);
            }
        } else if ("runtime_location".equals(key)) {
            if (host != null) {
                host.onRequestRuntimePermissions(new String[]{
                    "android.permission.ACCESS_FINE_LOCATION",
                    "android.permission.ACCESS_COARSE_LOCATION"
                });
            } else {
                BydCarActions.openAppDetails(act);
            }
        } else if ("overlay".equals(key)) {
            BydCarActions.openOverlaySettings(act);
        } else if ("notif_listener".equals(key)) {
            BydCarActions.openNotificationListenerSettings(act);
        } else if ("write_settings".equals(key)) {
            BydCarActions.openWriteSettings(act);
        } else if ("adb_guide".equals(key)) {
            selectTab(1);
        } else if ("accessibility".equals(key)) {
            act.getSharedPreferences("launcher", Context.MODE_PRIVATE).edit()
                .putBoolean("home_guard", true)
                .putBoolean(NotifArt.PREF_HOME_GUARD_USER_OFF, false)
                .apply();
            NotifArt.refresh();
            BydCarActions.openAccessibilitySettings(act);
        } else {
            BydCarActions.openCarSettings(act);
        }
    }

    // ───────────────────────── Tab 1: 一键复制 ADB ─────────────────────────

    private void buildAdbTab() {
        body.addView(buildShizukuPersistCard());
        final String pkg = act.getPackageName();
        LinearLayout intro = card("当前包名：" + pkg);
        TextView tip = tv(
            "1. 可直接点上方「直达 BYD ADB 菜单」（替代 QuickShortcutMaker）开启车机无线 ADB。\n"
                + "2. 电脑终端执行：adb connect <车机IP>:5555\n"
                + "3. 选择下方脚本预设，一键复制并在电脑终端粘贴执行（授权一次后断电不掉）。",
            12, fgSoft, false);
        tip.setSingleLine(false);
        tip.setLineSpacing(px(3), 1f);
        intro.addView(tip, topLp(6));
        body.addView(intro, topLp(10));

        LinearLayout presetRow = new LinearLayout(act);
        for (int i = 0; i < ADB_MODES.length; i++) {
            final int idx = i;
            boolean sel = adbPreset == i;
            TextView pb = pill(ADB_MODES[i], sel ? accent : bgBtn, sel ? 0xFFFFFFFF : fgText, 12);
            pb.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    adbPreset = idx;
                    renderTab();
                }
            });
            presetRow.addView(pb, i == 0
                ? new LinearLayout.LayoutParams(0, px(38), 1)
                : weightLp(1, 8, px(38)));
        }
        body.addView(presetRow, topLp(10));

        final String script = adbPreset == 0
            ? BydCarActions.buildRecommendedAdbScript(pkg)
            : adbPreset == 1
                ? BydCarActions.buildBydOnlyAdbScript(pkg)
                : BydCarActions.buildLauncherAndXiaoDiAdbScript(pkg);

        LinearLayout box = new LinearLayout(act);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(px(14), px(12), px(14), px(12));
        box.setBackground(round(bgInner, 14));
        TextView codeTv = tv(script, 11, fgText, false);
        codeTv.setTypeface(Typeface.MONOSPACE);
        codeTv.setSingleLine(false);
        codeTv.setTextIsSelectable(true);
        codeTv.setLineSpacing(px(3), 1f);
        box.addView(codeTv);
        body.addView(box, topLp(10));

        TextView copyBtn = pill("一键复制当前授权命令", accent, 0xFFFFFFFF, 14);
        copyBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { copyText(script); }
        });
        body.addView(copyBtn, topLp(12, px(48)));
    }

    // ───────────────────────── Tab 2: 语音与实时对话 ─────────────────────────

    private void buildVoiceTab() {
        SharedPreferences p = act.getSharedPreferences("launcher", Context.MODE_PRIVATE);
        String voiceMode = p.getString("dshgo_voice_mode", "auto");
        String rtUrl = p.getString("dshgo_realtime_url", "wss://api.stepfun.com/v1/realtime?model=stepaudio-3-realtime");
        String rtVoice = p.getString("dshgo_realtime_voice", "qingchunshaonv");
        String rtKey = p.getString("dshgo_realtime_key", "");
        String apiKey = p.getString("dshgo_api_key", "");
        boolean hasKey = (rtKey != null && rtKey.trim().length() > 0)
            || (apiKey != null && apiKey.trim().length() > 0);
        String wakeWord = p.getString("dshgo_wake_word", "你好大肥鱼");
        int idleSec = p.getInt("dshgo_realtime_idle_sec", 60);
        boolean webSearch = p.getBoolean("dshgo_realtime_web_search", true);

        LinearLayout card1 = card("StepAudio 3 实时语音与大肥鱼配置");
        String info = "语音模式：" + voiceMode + "（auto 自动优先实时语音，无 Key/断网自动降级本地 ASR）\n"
            + "模型接口：" + extractModelLabel(rtUrl) + "\n"
            + "音色 ID：" + rtVoice + "\n"
            + "API Key 状态：" + (hasKey ? "✓ 已配置（安全隐藏）" : "○ 未配置（当前走本地 ASR / 离线快路）") + "\n"
            + "自定义唤醒词：「" + wakeWord + "」\n"
            + "联网搜索：" + (webSearch ? "已开启" : "已关闭") + "\n"
            + "空闲自动挂断：" + (idleSec > 0 ? idleSec + " 秒" : "已关闭（不推荐）");
        TextView infoTv = tv(info, 13, fgSoft, false);
        infoTv.setSingleLine(false);
        infoTv.setLineSpacing(px(4), 1f);
        card1.addView(infoTv, topLp(8));
        body.addView(card1);

        LinearLayout cost = card("省钱防忘挂提示（计费约 0.65元/分）");
        TextView costTv = tv(
            "StepAudio 3 实时双工通话按连接时长计费（约 0.65元/分）。\n"
                + "系统默认启用空闲自动挂断（60秒无语音/工具活动自动断开并回到本地待命），\n"
                + "确保既可随时喊「你好大肥鱼」秒醒，又不会忘记挂断浪费费用。",
            12, fgSoft, false);
        costTv.setSingleLine(false);
        costTv.setLineSpacing(px(3), 1f);
        cost.addView(costTv, topLp(6));
        body.addView(cost, topLp(10));

        LinearLayout btnRow = new LinearLayout(act);
        TextView cfgBtn = pill("设置语音与服务密钥", accent, 0xFFFFFFFF, 13);
        cfgBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                dismissAnimated(new Runnable() {
                    public void run() { if (host != null) host.onOpenVoiceSettings(); }
                });
            }
        });
        TextView testBtn = pill("模拟测试「你好大肥鱼」", bgBtn, fgText, 13);
        testBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                dismissAnimated(new Runnable() {
                    public void run() { if (host != null) host.onTestWakeWord(); }
                });
            }
        });
        btnRow.addView(cfgBtn, new LinearLayout.LayoutParams(0, px(46), 1));
        btnRow.addView(testBtn, weightLp(1, 10, px(46)));
        body.addView(btnRow, topLp(12));
    }

    // ───────────────────────── Tab 3: 快速上手攻略 ─────────────────────────

    private void buildGuideTab() {
        body.addView(guideCard(
            "0. 比亚迪车机共存桌面与返回原车桌面",
            "本包已移除桌面类声明 (CATEGORY_HOME)，可直接安装不报「不支持桌面类应用」。\n"
                + "请在「权限体检与开启」中开启【开机自动启动汉Space】和【按 HOME 键自动返回汉Space】（无障碍服务），"
                + "并在车机「自启动管理」允许汉Space自启。\n"
                + "随时可点击顶栏右上角「•••」控制中心 →「返回比亚迪原车桌面」无缝切回原厂桌面。"
        ));
        body.addView(guideCard(
            "1. 驻车壁纸 ↔ 行车三栏自适应",
            "挂 P 挡停稳时自动切换「驻车休憩」布局（全屏深海动态壁纸 + 大肥鱼 + 音乐歌词），"
                + "挂 D 挡行车时平滑恢复「三栏驾驶座舱」。无实车信号时可点顶栏「仿真」按键体验。"
        ), topLp(10));
        body.addView(guideCard(
            "2. 动态壁纸与视频壁纸切换",
            "可直接对大肥鱼说「换深海壁纸」「星海壁纸」「雨夜霓虹」「晨曦流云」「视频壁纸」，"
                + "或在主题设置中自由切换，卡片保持轻盈半透明玻璃质感。"
        ), topLp(10));
        body.addView(guideCard(
            "3. 唤醒词自定义与方向盘语音键",
            "默认唤醒词为「你好大肥鱼」（支持谐音容错，如「你好大飞鱼」）。"
                + "直接说「把唤醒词改成小鲸鱼」即可修改；说「恢复默认唤醒词」即可还原。"
                + "也可绑定方向盘语音键一键唤起。"
        ), topLp(10));
        body.addView(guideCard(
            "4. 高频「你好小迪」兼容口令速查",
            "• 空调座椅：「空调22度」「前除霜」「主驾座椅通风」「方向盘加热」\n"
                + "• 车身灯光：「氛围灯改冰海蓝」「亮度调到80%」「打开阅读灯」「折叠后视镜」\n"
                + "• 娱乐导航：「导航去深圳北站」「附近充电站」「播放周杰伦的晴天」「打开收音机」\n"
                + "• 安全车控：「打开后备箱」（需停稳二次确认）、「记录仪抓拍」「呼叫小迪」"
        ), topLp(10));
    }

    private LinearLayout guideCard(String title, String text) {
        LinearLayout c = card(title);
        TextView t = tv(text, 12, fgSoft, false);
        t.setSingleLine(false);
        t.setLineSpacing(px(4), 1f);
        c.addView(t, topLp(6));
        return c;
    }

    // ───────────────────────── 工具与 UI 工厂 ─────────────────────────

    private static String extractModelLabel(String url) {
        if (url == null || url.length() == 0) return "未配置";
        int idx = url.indexOf("model=");
        if (idx >= 0) {
            String sub = url.substring(idx + 6);
            int amp = sub.indexOf('&');
            return amp >= 0 ? sub.substring(0, amp) : sub;
        }
        return url.length() > 42 ? url.substring(0, 42) + "…" : url;
    }

    private void copyText(String text) {
        try {
            ClipboardManager cm = (ClipboardManager) act.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(ClipData.newPlainText("HanSpace 授权脚本", text));
                showInlineFeedback("已复制授权命令到剪贴板", true);
                return;
            }
        } catch (Throwable ignored) { }
        showInlineFeedback("复制失败，请长按代码框手动复制", false);
    }

    private LinearLayout card(String title) {
        LinearLayout c = new LinearLayout(act);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(px(16), px(14), px(16), px(14));
        c.setBackground(HanDesignTokens.roundRectPx(
            bgInner, px(HanDesignTokens.RADIUS_CARD),
            HanDesignTokens.hairline(light), Math.max(1, px(1))));
        TextView t = tv(title, 13, fgText, true);
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        c.addView(t);
        return c;
    }

    private TextView actionBtn(String s, View.OnClickListener l) {
        TextView b = pill(s, bgBtn, fgText, 12.5f);
        b.setOnClickListener(l);
        return b;
    }

    private TextView tv(String s, float size, int color, boolean bold) {
        TextView t = new TextView(act);
        t.setText(s != null ? s : "");
        t.setTextSize(TypedValue.COMPLEX_UNIT_PX, size * k);
        t.setTextColor(color);
        t.setIncludeFontPadding(false);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    private TextView pill(String s, int bg, int fg, float size) {
        TextView t = tv(s, size, fg, true);
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        t.setGravity(Gravity.CENTER);
        t.setPadding(px(10), 0, px(10), 0);
        t.setBackground(round(bg, 12));
        HanMotion.attachPressFeedback(t);
        return t;
    }

    private GradientDrawable round(int color, float r) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(px(r));
        return d;
    }

    private int px(float v) {
        return Math.round(v * k);
    }

    private LinearLayout.LayoutParams lp(int w, int h, int l, int t) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(w, h);
        p.leftMargin = l;
        p.topMargin = t;
        return p;
    }

    private LinearLayout.LayoutParams topLp(float topDp) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
        p.topMargin = px(topDp);
        return p;
    }

    private LinearLayout.LayoutParams topLp(float topDp, int h) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, h);
        p.topMargin = px(topDp);
        return p;
    }

    private LinearLayout.LayoutParams weightLp(float w, float leftDp, int h) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, h, w);
        p.leftMargin = px(leftDp);
        return p;
    }
}
