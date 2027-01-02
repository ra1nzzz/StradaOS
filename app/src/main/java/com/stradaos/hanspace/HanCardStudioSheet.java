package com.stradaos.hanspace;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

import java.io.File;
import java.util.Locale;

/**
 * HanSpace 3.3 Obsidian-Graphite / Alabaster Visual Studios (zero emojis, >=44-48dp targets):
 * 1) Card DIY Layout Studio (Left / Center / Right widgets incl. han_car_model, column ratios, glass alpha/radius)
 * 2) Theme Pack + Wallpaper Gallery + Performance Governor (5 free packs, 3 perf modes, 4 live + 9 HD + image/video)
 * 3) Car Owner Utility Toolbox (RAM/Storage/Traffic monitor, safe cache cleanup, DiLink boot delay, Han paint & SFX)
 * Strict Java 8 / minSdk 16 compatible.
 */
public final class HanCardStudioSheet {

    public interface StudioHost {
        void onSelectMapBackdrop(boolean mapOn);
        void onApplyWallpaperMode(String mode);
        void onPickCustomWallpaperImage();
        void onPickCustomWallpaperVideo();
        void onApplyThemePack(HanThemeWorkshop.ThemePack pack);
        void onPerfModeChanged(String perfMode);
        void onCompatBlurChanged(boolean compatOn);
        void onGlassMaterialChanged(boolean liquid);
        void onRefreshAll();
    }

    private static final String[][] WIDGET_CHOICES = {
        {"ai_pilot", "大肥鱼副驾"},
        {"amap_nav", "高德透明图"},
        {"han_car_model", "汉龙颜车模"},
        {"music_lyrics", "音乐与歌词"},
        {"vehicle_telemetry", "三电与胎压"},
        {"ac_seat_quick", "空调与绿净"},
        {"trip_energy", "行程与7日能耗"},
        {"sentry_12v", "12V与哨兵"},
        {"weather_lunar", "天气与农历"},
        {"quick_apps", "收藏快捷应用"},
        {"spacer", "纯透壁纸窗"}
    };

    private HanCardStudioSheet() { }

    // ───────────────────────── 1. Visual Card DIY Layout Studio ─────────────────────────

    public static void openCardStudio(final Context c, final boolean light, final StudioHost host) {
        final HanModalSheet sheet = new HanModalSheet(c, "卡片工坊 · 自由布局",
            "编排左 / 中 / 右栏组件、列宽比例与玻璃质感 · 无限撤销", light, 0.86f, 0.86f);
        final CockpitLayoutSpec.LayoutStore store = CockpitLayoutSpec.LayoutStore.getInstance();

        final int[] scrollGen = {0};
        final Runnable[] renderRef = new Runnable[1];
        final Runnable render = new Runnable() {
            public void run() {
                final int gen = ++scrollGen[0];
                final int savedY = sheet.getScrollView().getScrollY();
                sheet.getBody().removeAllViews();
                CockpitLayoutSpec cur = store.getCurrent();
                String curL = colFirstType(cur, 0, "ai_pilot");
                String curM = colFirstType(cur, 1, "amap_nav");
                String curR = colFirstType(cur, 2, "music_lyrics");

                sheet.addSection(buildColumnPicker(c, sheet, light, "左栏主卡片", "left_widget", curL, store, host, renderRef), 0);
                sheet.addSection(buildColumnPicker(c, sheet, light, "中栏主卡片（高德透明图 / 汉龙颜车模 / 纯透壁纸）", "center_widget", curM, store, host, renderRef), 12);
                sheet.addSection(buildColumnPicker(c, sheet, light, "右栏主卡片", "right_widget", curR, store, host, renderRef), 12);

                // Column ratio presets
                LinearLayout ratioCard = sheet.sectionCard("列宽比例");
                LinearLayout rRow = new LinearLayout(c);
                final String[] rLabels = {"均衡 26:48:26", "大地图 22:56:22", "宽左驾 38:38:24", "宽音乐 24:34:42"};
                final double[][] ratios = {
                    {0.26, 0.48, 0.26},
                    {0.22, 0.56, 0.22},
                    {0.38, 0.38, 0.24},
                    {0.24, 0.34, 0.42}
                };
                for (int i = 0; i < rLabels.length; i++) {
                    final double[] wts = ratios[i];
                    addChip(c, rRow, rLabels[i], false, light, sheet.px(44), i == 0 ? 0 : sheet.px(8), new View.OnClickListener() {
                        public void onClick(View v) {
                            JSONObject patch = new JSONObject();
                            try {
                                patch.put("left_weight", wts[0]);
                                patch.put("center_weight", wts[1]);
                                patch.put("right_weight", wts[2]);
                            } catch (Throwable ignored) { }
                            store.applyPatch(patch);
                            if (host != null) host.onRefreshAll();
                            renderRef[0].run();
                        }
                    });
                }
                LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(-1, -2);
                rlp.topMargin = sheet.px(10);
                ratioCard.addView(rRow, rlp);
                sheet.addSection(ratioCard, 12);

                // Frosted glass alpha & corner radius
                LinearLayout glassCard = sheet.sectionCard("玻璃通透度与圆角");
                float curAlpha = cur.theme != null ? cur.theme.glassAlpha : 0.78f;
                int curRad = cur.theme != null ? cur.theme.cornerRadiusDp : 24;
                LinearLayout aRow = new LinearLayout(c);
                final float[] alphas = {0.52f, 0.68f, 0.78f, 0.90f};
                final String[] aLabels = {"通透 52%", "轻盈 68%", "标准 78%", "厚实 90%"};
                for (int i = 0; i < alphas.length; i++) {
                    final float al = alphas[i];
                    addChip(c, aRow, aLabels[i], Math.abs(curAlpha - al) < 0.06f, light, sheet.px(44), i == 0 ? 0 : sheet.px(8), new View.OnClickListener() {
                        public void onClick(View v) {
                            JSONObject p = new JSONObject();
                            try { p.put("glass_alpha", al); } catch (Throwable ignored) { }
                            store.applyPatch(p);
                            renderRef[0].run();
                        }
                    });
                }
                LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(-1, -2);
                alp.topMargin = sheet.px(10);
                glassCard.addView(aRow, alp);

                LinearLayout radRow = new LinearLayout(c);
                final int[] rads = {16, 22, 26, 30};
                for (int i = 0; i < rads.length; i++) {
                    final int rd = rads[i];
                    addChip(c, radRow, "圆角 " + rd + "dp", Math.abs(curRad - rd) <= 2, light, sheet.px(44), i == 0 ? 0 : sheet.px(8), new View.OnClickListener() {
                        public void onClick(View v) {
                            JSONObject p = new JSONObject();
                            try { p.put("corner_radius_dp", rd); } catch (Throwable ignored) { }
                            store.applyPatch(p);
                            renderRef[0].run();
                        }
                    });
                }
                LinearLayout.LayoutParams radLp = new LinearLayout.LayoutParams(-1, -2);
                radLp.topMargin = sheet.px(8);
                glassCard.addView(radRow, radLp);
                sheet.addSection(glassCard, 12);

                // Quick actions footer
                LinearLayout footRow = new LinearLayout(c);
                addIconChip(c, footRow, HanDockIcons.IconKind.CAR_TOP, "龙颜车模舞台",
                    CockpitLayoutSpec.PRESET_CAR_STAGE.equals(cur.presetId), light, sheet.px(48), 0, new View.OnClickListener() {
                        public void onClick(View v) {
                            store.applyPreset(CockpitLayoutSpec.PRESET_CAR_STAGE);
                            if (host != null) host.onSelectMapBackdrop(false);
                            renderRef[0].run();
                        }
                    });
                addChip(c, footRow, store.canUndo() ? "撤销上一步 (" + store.undoDepth() + ")" : "暂无撤销",
                    false, light, sheet.px(48), sheet.px(10), new View.OnClickListener() {
                        public void onClick(View v) {
                            if (store.canUndo()) {
                                store.undo();
                                renderRef[0].run();
                            }
                        }
                    });
                final TextView resetBtn = HanModalSheet.pill(c, "恢复默认三栏",
                    HanDesignTokens.surfaceControl(light), HanDesignTokens.textPrimary(light), 12f);
                resetBtn.setOnClickListener(new View.OnClickListener() {
                    public void onClick(View v) {
                        HanMotion.armOrExecute(resetBtn, "再点一次恢复",
                            HanDesignTokens.STATUS_DANGER, 0xFFFFFFFF,
                            new Runnable() {
                                public void run() {
                                    store.resetToDefault();
                                    if (host != null) host.onSelectMapBackdrop(true);
                                    sheet.showInlineFeedback("已恢复默认三栏（可随时点「撤销上一步」还原）", true);
                                    renderRef[0].run();
                                }
                            }, 2800L);
                    }
                });
                LinearLayout.LayoutParams resetLp = new LinearLayout.LayoutParams(0, sheet.px(48), 1f);
                resetLp.leftMargin = sheet.px(10);
                footRow.addView(resetBtn, resetLp);
                sheet.addSection(footRow, 14);
                sheet.getScrollView().post(new Runnable() {
                    public void run() {
                        if (sheet.isShowing() && !sheet.isDismissing() && gen == scrollGen[0]) {
                            sheet.getScrollView().scrollTo(0, savedY);
                        }
                    }
                });
            }
        };
        renderRef[0] = render;
        render.run();
        sheet.show();
    }

    private static LinearLayout buildColumnPicker(final Context c, HanModalSheet sheet, boolean light,
                                                  String title, final String patchKey, String selectedType,
                                                  final CockpitLayoutSpec.LayoutStore store, final StudioHost host,
                                                  final Runnable[] renderRef) {
        LinearLayout card = sheet.sectionCard(title);
        int perRow = 4;
        for (int i = 0; i < WIDGET_CHOICES.length; i += perRow) {
            LinearLayout row = new LinearLayout(c);
            for (int j = 0; j < perRow; j++) {
                int idx = i + j;
                if (idx >= WIDGET_CHOICES.length) {
                    row.addView(new View(c), new LinearLayout.LayoutParams(0, 1, 1f));
                    continue;
                }
                final String wId = WIDGET_CHOICES[idx][0];
                final String wLbl = WIDGET_CHOICES[idx][1];
                addChip(c, row, wLbl, wId.equals(selectedType), light, sheet.px(44), j == 0 ? 0 : sheet.px(8), new View.OnClickListener() {
                    public void onClick(View v) {
                        JSONObject patch = new JSONObject();
                        try { patch.put(patchKey, wId); } catch (Throwable ignored) { }
                        store.applyPatch(patch);
                        if ("han_car_model".equals(wId) || "spacer".equals(wId)) {
                            if (host != null) host.onSelectMapBackdrop(false);
                        } else if ("amap_nav".equals(wId) && "center_widget".equals(patchKey)) {
                            if (host != null) host.onSelectMapBackdrop(true);
                        }
                        if (host != null) host.onRefreshAll();
                        renderRef[0].run();
                    }
                });
            }
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(-1, -2);
            rlp.topMargin = sheet.px(8);
            card.addView(row, rlp);
        }
        return card;
    }

    private static String colFirstType(CockpitLayoutSpec spec, int idx, String def) {
        if (spec == null || spec.columns == null || idx >= spec.columns.size()) return def;
        CockpitLayoutSpec.ColumnSpec col = spec.columns.get(idx);
        if (col == null || col.widgets == null || col.widgets.isEmpty()) return def;
        return col.widgets.get(0).type;
    }

    // ───────────────────────── 2. Theme Pack + Wallpaper Gallery + Perf Governor ─────────────────────────

    public static void openWallpaperAndThemeSheet(final Context c, final boolean light,
                                                  final boolean mapBackdrop, final StudioHost host) {
        final HanModalSheet sheet = new HanModalSheet(c, "主题工坊 · 壁纸与性能",
            "6 套汉 DM-i 主题、液态折光材质、9 款高清壁纸与帧率护航 · 永久免费", light, 0.86f, 0.86f);

        final int[] scrollGen = {0};
        final Runnable[] renderRef = new Runnable[1];
        final Runnable render = new Runnable() {
            public void run() {
                final int gen = ++scrollGen[0];
                final int savedY = sheet.getScrollView().getScrollY();
                sheet.getBody().removeAllViews();
                String curPack = HanThemeWorkshop.getSavedPackId(c);
                String curWall = HanWallpaperView.loadMode(c);
                String curPerf = HanThemeWorkshop.getPerfMode(c);
                final boolean isLiquid = HanLiquidGlass.isLiquidGlass(c);

                // Section 0: Dual Optical Material Style (Liquid Glass vs Matte Glass, instant hot-switch)
                final HanUiControls.HanSegmentedBar[] siblingPerfSeg = new HanUiControls.HanSegmentedBar[1];
                LinearLayout matCard = sheet.sectionCard("玻璃材质");
                HanUiControls.HanSegmentedBar matSeg = new HanUiControls.HanSegmentedBar(
                    c, new String[]{"液态玻璃", "磨砂玻璃"}, null,
                    isLiquid ? 0 : 1, light, 48);
                matSeg.setOnSegmentSelectedListener(new HanUiControls.OnSegmentSelectedListener() {
                    public void onSegmentSelected(int index) {
                        boolean nextLiquid = index == 0;
                        if (host != null) host.onGlassMaterialChanged(nextLiquid);
                        else HanLiquidGlass.setLiquidGlass(c, nextLiquid);
                        sheet.refreshGlassSurface();
                        if (siblingPerfSeg[0] != null) siblingPerfSeg[0].refreshMaterial();
                        sheet.showInlineFeedback("已切换为" + HanLiquidGlass.materialLabel(nextLiquid), true);
                    }
                });
                LinearLayout.LayoutParams matLp = new LinearLayout.LayoutParams(-1, -2);
                matLp.topMargin = sheet.px(10);
                matCard.addView(matSeg, matLp);
                TextView matHint = HanModalSheet.tv(c,
                    "液态玻璃带边缘高光与柔和折光，磨砂玻璃更沉稳柔和。切换后立即生效。",
                    12f, HanDesignTokens.textSecondary(light), false);
                LinearLayout.LayoutParams mhlp = new LinearLayout.LayoutParams(-1, -2);
                mhlp.topMargin = sheet.px(8);
                matCard.addView(matHint, mhlp);
                sheet.addSection(matCard, 0);

                // Section A: 6 Free One-Tap Theme Packs
                LinearLayout packCard = sheet.sectionCard("一键主题套装（联动强调色 · 背景 · 汉原厂车漆）");
                for (int i = 0; i < HanThemeWorkshop.PACKS.length; i++) {
                    final HanThemeWorkshop.ThemePack pk = HanThemeWorkshop.PACKS[i];
                    boolean active = pk.id.equals(curPack);
                    LinearLayout row = new LinearLayout(c);
                    row.setOrientation(LinearLayout.HORIZONTAL);
                    row.setGravity(Gravity.CENTER_VERTICAL);
                    row.setPadding(sheet.px(14), sheet.px(12), sheet.px(14), sheet.px(12));
                    row.setBackground(HanModalSheet.roundBg(c,
                        active ? HanDesignTokens.accentWash(pk.accentColor, light) : HanDesignTokens.surfaceControl(light),
                        14, active ? HanDesignTokens.accentStroke(pk.accentColor, light) : 0));

                    View swatch = new View(c);
                    GradientDrawable sd = new GradientDrawable();
                    sd.setShape(GradientDrawable.OVAL);
                    sd.setColor(pk.accentColor);
                    swatch.setBackground(sd);
                    row.addView(swatch, new LinearLayout.LayoutParams(sheet.px(22), sheet.px(22)));

                    LinearLayout info = new LinearLayout(c);
                    info.setOrientation(LinearLayout.VERTICAL);
                    info.addView(HanModalSheet.tv(c, pk.name, 14f, HanDesignTokens.textPrimary(light), true));
                    TextView sub = HanModalSheet.tv(c, pk.subtitle, 11.5f, HanDesignTokens.textSecondary(light), false);
                    LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-1, -2);
                    slp.topMargin = sheet.px(2);
                    info.addView(sub, slp);
                    LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(0, -2, 1f);
                    ilp.leftMargin = sheet.px(12);
                    row.addView(info, ilp);

                    TextView applyBtn = HanModalSheet.pill(c, active ? "使用中" : "套用",
                        active ? pk.accentColor : HanDesignTokens.surfaceCard(light),
                        active ? 0xFFFFFFFF : HanDesignTokens.textPrimary(light), 12f);
                    row.addView(applyBtn, new LinearLayout.LayoutParams(-2, sheet.px(36)));
                    row.setOnClickListener(new View.OnClickListener() {
                        public void onClick(View v) {
                            HanThemeWorkshop.savePackId(c, pk.id);
                            HanCarModelView.savePaint(c, pk.carPaintId);
                            if (host != null) host.onApplyThemePack(pk);
                            if (pk.preferLight != light) {
                                // Dismiss dark/light modal when switching theme polarity so no stale-polarity modal lingers
                                toast(c, "已套用主题：" + pk.name);
                                sheet.dismiss();
                                return;
                            }
                            sheet.refreshGlassSurface();
                            sheet.showInlineFeedback("已套用主题：" + pk.name, true);
                            renderRef[0].run();
                        }
                    });
                    HanMotion.attachPressFeedback(row, HanMotion.PRESS_SCALE_CARD);
                    LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(-1, -2);
                    rlp.topMargin = sheet.px(8);
                    packCard.addView(row, rlp);
                }
                sheet.addSection(packCard, 12);

                // Section B: Performance Governor & DEC-03 Compatible Snapshot Blur
                final boolean compatBlur = HanThemeWorkshop.isCompatSnapshotBlurEnabled(c);
                LinearLayout perfCard = sheet.sectionCard("显示效果与流畅度");
                final String[] perfIds = {HanThemeWorkshop.PERF_SMOOTH_60, HanThemeWorkshop.PERF_BALANCED_30, HanThemeWorkshop.PERF_LITE_STATIC};
                final String[] perfLbls = {"流畅 60 帧", "均衡 30 帧", "静态省电"};
                int perfIdx = HanThemeWorkshop.PERF_BALANCED_30.equals(curPerf) ? 1
                    : (HanThemeWorkshop.PERF_LITE_STATIC.equals(curPerf) ? 2 : 0);
                HanUiControls.HanSegmentedBar perfSeg = new HanUiControls.HanSegmentedBar(
                    c, perfLbls, null, perfIdx, light, 48);
                siblingPerfSeg[0] = perfSeg;
                perfSeg.setOnSegmentSelectedListener(new HanUiControls.OnSegmentSelectedListener() {
                    public void onSegmentSelected(int index) {
                        String pid = perfIds[index];
                        HanThemeWorkshop.setPerfMode(c, pid);
                        if (host != null) host.onPerfModeChanged(pid);
                        sheet.showInlineFeedback("显示效果已切至：" + perfLbls[index], true);
                    }
                });
                LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(-1, -2);
                plp.topMargin = sheet.px(10);
                perfCard.addView(perfSeg, plp);

                if (Build.VERSION.SDK_INT >= 31) {
                    perfCard.addView(HanUiControls.insetDivider(c, light, sheet.px(10)));
                    perfCard.addView(HanUiControls.settingSwitchRow(c, light,
                        "背景模糊兼容模式", "背景出现闪烁或模糊异常时开启",
                        compatBlur, new HanUiControls.OnCheckedChangeListener() {
                            public void onCheckedChanged(boolean next) {
                                if (host != null) host.onCompatBlurChanged(next);
                                else HanThemeWorkshop.setCompatSnapshotBlurEnabled(c, next);
                                sheet.showInlineFeedback(next ? "已开启背景模糊兼容模式" : "已恢复硬件实时模糊", true);
                                renderRef[0].run();
                            }
                        }));
                }

                TextView blurHint = HanModalSheet.tv(c, "当前背景模糊：" + HanThemeWorkshop.blurEngineStatusLabel(c),
                    11.5f, HanDesignTokens.textSecondary(light), false);
                LinearLayout.LayoutParams bhlp = new LinearLayout.LayoutParams(-1, -2);
                bhlp.topMargin = sheet.px(6);
                perfCard.addView(blurHint, bhlp);
                sheet.addSection(perfCard, 12);

                // Section C: Backdrop & Live Wallpapers with Active Preview Banner (zero emojis)
                LinearLayout liveCard = sheet.sectionCard("全屏背景与实时动态壁纸");

                // Active Wallpaper Visual Preview Banner (16:9 widescreen card)
                FrameLayout previewBox = new FrameLayout(c);
                GradientDrawable fallbackGrad = HanWallpaperView.buildLivePreviewGradient(curWall, mapBackdrop, light);
                fallbackGrad.setCornerRadius(sheet.px(14));
                previewBox.setBackground(fallbackGrad);
                HanWallpaperView.clipRounded(previewBox, sheet.px(14));

                final ImageView previewIv = new ImageView(c);
                previewIv.setScaleType(ImageView.ScaleType.CENTER_CROP);
                previewBox.addView(previewIv, new FrameLayout.LayoutParams(-1, -1));

                View scrim = new View(c);
                scrim.setBackground(new GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM, new int[]{0x10000000, 0x33040A18, 0xC8040A18}));
                previewBox.addView(scrim, new FrameLayout.LayoutParams(-1, -1));

                LinearLayout capRow = new LinearLayout(c);
                capRow.setOrientation(LinearLayout.HORIZONTAL);
                capRow.setGravity(Gravity.CENTER_VERTICAL);
                capRow.setPadding(sheet.px(14), sheet.px(10), sheet.px(14), sheet.px(10));

                LinearLayout capTxt = new LinearLayout(c);
                capTxt.setOrientation(LinearLayout.VERTICAL);
                String activeTitle = mapBackdrop ? "全屏高德地图" : HanWallpaperView.modeLabel(curWall);
                String activeSub = mapBackdrop ? "实时矢量导航底图"
                    : HanWallpaperView.MODE_VIDEO.equals(curWall)
                        ? formatVideoSourceCaption(HanWallpaperView.loadVideoUri(c))
                    : ("mirage:own".equals(curWall) ? "本地导入图片 · 离线保存"
                    : (curWall.startsWith("mirage:") ? "内置高清静态壁纸 · 离线即用" : "实时程序化动态极光壁纸"));
                TextView capTitleTv = HanModalSheet.tv(c, "当前壁纸 · " + activeTitle, 13.5f, 0xFFFFFFFF, true);
                capTitleTv.setSingleLine(true);
                capTitleTv.setEllipsize(TextUtils.TruncateAt.END);
                capTxt.addView(capTitleTv);
                TextView capSubTv = HanModalSheet.tv(c, activeSub, 11.5f, 0xD8E2ECFA, false);
                capSubTv.setSingleLine(true);
                capSubTv.setEllipsize(TextUtils.TruncateAt.MIDDLE);
                LinearLayout.LayoutParams cslp = new LinearLayout.LayoutParams(-1, -2);
                cslp.topMargin = sheet.px(2);
                capTxt.addView(capSubTv, cslp);
                capRow.addView(capTxt, new LinearLayout.LayoutParams(0, -2, 1f));

                if (!mapBackdrop && (HanWallpaperView.MODE_VIDEO.equals(curWall) || "mirage:own".equals(curWall))) {
                    final boolean isVid = HanWallpaperView.MODE_VIDEO.equals(curWall);
                    TextView quickBtn = HanModalSheet.tv(c, isVid ? "更换视频" : "更换图片", 12f, 0xFFFFFFFF, true);
                    quickBtn.setPadding(sheet.px(12), sheet.px(6), sheet.px(12), sheet.px(6));
                    quickBtn.setBackground(HanModalSheet.roundBg(c, 0x552E7BFF, 10, 0x9960A5FA));
                    quickBtn.setOnClickListener(new View.OnClickListener() {
                        public void onClick(View v) {
                            sheet.dismiss();
                            if (host != null) {
                                if (isVid) host.onPickCustomWallpaperVideo();
                                else host.onPickCustomWallpaperImage();
                            }
                        }
                    });
                    LinearLayout.LayoutParams qblp = new LinearLayout.LayoutParams(-2, -2);
                    qblp.leftMargin = sheet.px(10);
                    capRow.addView(quickBtn, qblp);
                }
                FrameLayout.LayoutParams crlp = new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM);
                previewBox.addView(capRow, crlp);

                View borderOverlay = new View(c);
                borderOverlay.setBackground(HanModalSheet.roundBg(c, 0x00000000, 14, HanDesignTokens.hairline(light)));
                previewBox.addView(borderOverlay, new FrameLayout.LayoutParams(-1, -1));

                LinearLayout.LayoutParams pblp = new LinearLayout.LayoutParams(-1, sheet.px(156));
                pblp.topMargin = sheet.px(10);
                liveCard.addView(previewBox, pblp);

                if (!mapBackdrop && (HanWallpaperView.MODE_VIDEO.equals(curWall) || curWall.startsWith("mirage:"))) {
                    final String snapWall = curWall;
                    final String snapVid = HanWallpaperView.loadVideoUri(c);
                    new Thread(new Runnable() {
                        public void run() {
                            Bitmap bm = null;
                            try {
                                if (HanWallpaperView.MODE_VIDEO.equals(snapWall)) {
                                    bm = HanWallpaperView.decodeVideoThumbnail(c, snapVid, 640, 360);
                                } else if (snapWall.startsWith("mirage:")) {
                                    if (Mirage.app == null) Mirage.init(c.getApplicationContext(), HanPrefs.open(c));
                                    bm = Mirage.decode(snapWall.substring(7), 640, 360);
                                }
                            } catch (Throwable ignored) { }
                            final Bitmap res = bm;
                            previewIv.post(new Runnable() {
                                public void run() {
                                    if (res != null && !res.isRecycled() && sheet.isShowing()) {
                                        previewIv.setImageBitmap(res);
                                    }
                                }
                            });
                        }
                    }, "HanWallCurPrev").start();
                }

                LinearLayout row1 = new LinearLayout(c);
                addIconChip(c, row1, HanDockIcons.IconKind.NAV, "全屏高德地图", mapBackdrop, light, sheet.px(46), 0, new View.OnClickListener() {
                    public void onClick(View v) {
                        sheet.dismiss();
                        if (host != null) host.onSelectMapBackdrop(true);
                    }
                });
                addChip(c, row1, "深海鲸光", !mapBackdrop && HanWallpaperView.MODE_LIVE_OCEAN.equals(curWall), light, sheet.px(46), sheet.px(8), new View.OnClickListener() {
                    public void onClick(View v) {
                        sheet.dismiss();
                        if (host != null) host.onApplyWallpaperMode(HanWallpaperView.MODE_LIVE_OCEAN);
                    }
                });
                addChip(c, row1, "星海流光", !mapBackdrop && HanWallpaperView.MODE_LIVE_STARLIGHT.equals(curWall), light, sheet.px(46), sheet.px(8), new View.OnClickListener() {
                    public void onClick(View v) {
                        sheet.dismiss();
                        if (host != null) host.onApplyWallpaperMode(HanWallpaperView.MODE_LIVE_STARLIGHT);
                    }
                });
                LinearLayout.LayoutParams r1lp = new LinearLayout.LayoutParams(-1, -2);
                r1lp.topMargin = sheet.px(10);
                liveCard.addView(row1, r1lp);

                LinearLayout row2 = new LinearLayout(c);
                addChip(c, row2, "雨夜霓虹", !mapBackdrop && HanWallpaperView.MODE_LIVE_RAIN_NEON.equals(curWall), light, sheet.px(46), 0, new View.OnClickListener() {
                    public void onClick(View v) {
                        sheet.dismiss();
                        if (host != null) host.onApplyWallpaperMode(HanWallpaperView.MODE_LIVE_RAIN_NEON);
                    }
                });
                addChip(c, row2, "晨曦流云", !mapBackdrop && HanWallpaperView.MODE_LIVE_DAWN.equals(curWall), light, sheet.px(46), sheet.px(8), new View.OnClickListener() {
                    public void onClick(View v) {
                        sheet.dismiss();
                        if (host != null) host.onApplyWallpaperMode(HanWallpaperView.MODE_LIVE_DAWN);
                    }
                });
                addChip(c, row2, "本地相册图片", !mapBackdrop && "mirage:own".equals(curWall), light, sheet.px(46), sheet.px(8), new View.OnClickListener() {
                    public void onClick(View v) {
                        sheet.dismiss();
                        if (host != null) host.onPickCustomWallpaperImage();
                    }
                });
                addChip(c, row2, "本地视频壁纸", !mapBackdrop && HanWallpaperView.MODE_VIDEO.equals(curWall), light, sheet.px(46), sheet.px(8), new View.OnClickListener() {
                    public void onClick(View v) {
                        sheet.dismiss();
                        if (host != null) host.onPickCustomWallpaperVideo();
                    }
                });
                LinearLayout.LayoutParams r2lp = new LinearLayout.LayoutParams(-1, -2);
                r2lp.topMargin = sheet.px(8);
                liveCard.addView(row2, r2lp);
                sheet.addSection(liveCard, 12);

                // Section D: 9 Built-in HD Static Wallpapers with Visual Thumbnail Previews
                LinearLayout hdCard = sheet.sectionCard("内置 9 款高清静态壁纸（离线预览 · 一键套用）");
                int cols = 3;
                final ImageView[] thumbViews = new ImageView[Mirage.WALLS.length];
                for (int i = 0; i < Mirage.WALLS.length; i += cols) {
                    LinearLayout row = new LinearLayout(c);
                    for (int j = 0; j < cols; j++) {
                        final int idx = i + j;
                        if (idx >= Mirage.WALLS.length) {
                            row.addView(new View(c), new LinearLayout.LayoutParams(0, 1, 1f));
                            continue;
                        }
                        final String modeId = "mirage:" + Mirage.WALLS[idx];
                        boolean sel = !mapBackdrop && modeId.equals(curWall);
                        FrameLayout tile = new FrameLayout(c);
                        tile.setBackground(HanModalSheet.roundBg(c,
                            HanDesignTokens.surfaceControl(light), 12,
                            sel ? HanDesignTokens.ACCENT_PRIMARY : HanDesignTokens.hairline(light)));
                        HanWallpaperView.clipRounded(tile, sheet.px(12));

                        ImageView iv = new ImageView(c);
                        iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
                        tile.addView(iv, new FrameLayout.LayoutParams(-1, -1));
                        thumbViews[idx] = iv;

                        View tileScrim = new View(c);
                        tileScrim.setBackground(new GradientDrawable(
                            GradientDrawable.Orientation.TOP_BOTTOM, new int[]{0x00000000, 0x26000000, 0xC8040A18}));
                        tile.addView(tileScrim, new FrameLayout.LayoutParams(-1, -1));

                        TextView lbl = HanModalSheet.tv(c, Mirage.WALL_NAMES[idx], 12.5f, 0xFFFFFFFF, true);
                        lbl.setPadding(sheet.px(10), sheet.px(6), sheet.px(10), sheet.px(7));
                        tile.addView(lbl, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));

                        if (sel) {
                            TextView badge = HanModalSheet.tv(c, "使用中", 10.5f, 0xFFFFFFFF, true);
                            badge.setPadding(sheet.px(7), sheet.px(2), sheet.px(7), sheet.px(2));
                            badge.setBackground(HanModalSheet.roundBg(c, HanDesignTokens.ACCENT_PRIMARY, 8, 0));
                            FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.END);
                            blp.topMargin = sheet.px(6);
                            blp.rightMargin = sheet.px(6);
                            tile.addView(badge, blp);
                        }

                        View frameStroke = new View(c);
                        frameStroke.setBackground(HanModalSheet.roundBg(c, 0x00000000, 12,
                            sel ? HanDesignTokens.ACCENT_PRIMARY : HanDesignTokens.hairline(light)));
                        tile.addView(frameStroke, new FrameLayout.LayoutParams(-1, -1));

                        tile.setOnClickListener(new View.OnClickListener() {
                            public void onClick(View v) {
                                sheet.dismiss();
                                if (host != null) host.onApplyWallpaperMode(modeId);
                            }
                        });
                        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, sheet.px(102), 1f);
                        if (j > 0) tlp.leftMargin = sheet.px(8);
                        row.addView(tile, tlp);
                    }
                    LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(-1, -2);
                    hlp.topMargin = sheet.px(8);
                    hdCard.addView(row, hlp);
                }
                sheet.addSection(hdCard, 12);

                // Decode 9 built-in thumbnails asynchronously on one worker thread (zero UI jank)
                new Thread(new Runnable() {
                    public void run() {
                        if (Mirage.app == null) Mirage.init(c.getApplicationContext(), HanPrefs.open(c));
                        for (int k = 0; k < Mirage.WALLS.length; k++) {
                            if (!sheet.isShowing()) return;
                            final int pos = k;
                            final Bitmap bm = Mirage.decode(Mirage.WALLS[k], 320, 180);
                            if (bm != null && !bm.isRecycled()) {
                                final ImageView target = thumbViews[pos];
                                if (target != null) {
                                    target.post(new Runnable() {
                                        public void run() {
                                            if (sheet.isShowing() && !bm.isRecycled()) {
                                                target.setImageBitmap(bm);
                                            }
                                        }
                                    });
                                }
                            }
                        }
                    }
                }, "HanWallThumbs").start();
                sheet.getScrollView().post(new Runnable() {
                    public void run() {
                        if (sheet.isShowing() && !sheet.isDismissing() && gen == scrollGen[0]) {
                            sheet.getScrollView().scrollTo(0, savedY);
                        }
                    }
                });
            }
        };
        renderRef[0] = render;
        render.run();
        sheet.show();
    }

    // ───────────────────────── 3. Car Owner Utility Toolbox ─────────────────────────

    public static void openToolboxSheet(final Context c, final boolean light, final StudioHost host) {
        final HanModalSheet sheet = new HanModalSheet(c, "车主工具箱",
            "车机内存与存储体检 · 开机行程防丢延时 · 汉原厂车漆与音效", light, 0.84f, 0.84f);

        final int[] scrollGen = {0};
        final Runnable[] renderRef = new Runnable[1];
        final Runnable render = new Runnable() {
            public void run() {
                final int gen = ++scrollGen[0];
                final int savedY = sheet.getScrollView().getScrollY();
                sheet.getBody().removeAllViews();
                HanThemeWorkshop.ToolboxStats st = HanThemeWorkshop.collectToolboxStats(c);

                // 1. Live System Health KPI strip & Safe Cleanup
                LinearLayout sysCard = sheet.sectionCard("车机运行状态与安全缓存清理");
                LinearLayout kpiRow = new LinearLayout(c);
                kpiRow.addView(kpiBox(c, sheet, light, "可用内存", st.availRamMb + " MB", "已用 " + st.ramUsedPct() + "%"),
                    new LinearLayout.LayoutParams(0, -2, 1f));
                LinearLayout.LayoutParams k2 = new LinearLayout.LayoutParams(0, -2, 1f);
                k2.leftMargin = sheet.px(8);
                kpiRow.addView(kpiBox(c, sheet, light, "剩余存储", st.freeStorageMb + " MB", "共 " + st.totalStorageMb + " MB"), k2);
                LinearLayout.LayoutParams k3 = new LinearLayout.LayoutParams(0, -2, 1f);
                k3.leftMargin = sheet.px(8);
                kpiRow.addView(kpiBox(c, sheet, light, "应用缓存", HanThemeWorkshop.formatDataSizeKb(st.appCacheKb),
                    "流量 " + HanThemeWorkshop.formatDataSizeKb(st.sessionDataKb)), k3);
                LinearLayout.LayoutParams klp = new LinearLayout.LayoutParams(-1, -2);
                klp.topMargin = sheet.px(10);
                sysCard.addView(kpiRow, klp);

                LinearLayout sysBtns = new LinearLayout(c);
                addIconChip(c, sysBtns, HanDockIcons.IconKind.CLEAN, "清理本应用缓存", true, light, sheet.px(46), 0, new View.OnClickListener() {
                    public void onClick(View v) {
                        long freedKb = HanThemeWorkshop.clearAppCachesSafe(c);
                        sheet.showInlineFeedback("已释放缓存 " + HanThemeWorkshop.formatDataSizeKb(freedKb), true);
                        renderRef[0].run();
                    }
                });
                addChip(c, sysBtns, "刷新实时体检", false, light, sheet.px(46), sheet.px(8), new View.OnClickListener() {
                    public void onClick(View v) {
                        sheet.showInlineFeedback("已刷新内存与存储状态", true);
                        renderRef[0].run();
                    }
                });
                LinearLayout.LayoutParams sblp = new LinearLayout.LayoutParams(-1, -2);
                sblp.topMargin = sheet.px(10);
                sysCard.addView(sysBtns, sblp);
                sheet.addSection(sysCard, 0);

                // 2. DiLink Trip-Safe Boot Delay
                int curDelay = HanThemeWorkshop.getBootDelaySec(c);
                LinearLayout bootCard = sheet.sectionCard("DiLink 行程防丢 · 开机延时自启（当前 " + curDelay + " 秒）");
                TextView bHint = HanModalSheet.tv(c,
                    "冷启动时让原车后台先完成初始化（推荐 4 秒）再拉起汉Space，防止小计里程与行程记录丢失。",
                    12f, HanDesignTokens.textSecondary(light), false);
                bHint.setLineSpacing(4f, 1.05f);
                LinearLayout.LayoutParams bhlp = new LinearLayout.LayoutParams(-1, -2);
                bhlp.topMargin = sheet.px(8);
                bootCard.addView(bHint, bhlp);

                LinearLayout dRow = new LinearLayout(c);
                final int[] delays = {0, 3, 4, 6, 8};
                for (int i = 0; i < delays.length; i++) {
                    final int sec = delays[i];
                    String lbl = sec == 0 ? "立即 0s" : (sec == 4 ? "4s 推荐" : sec + "s");
                    addChip(c, dRow, lbl, curDelay == sec, light, sheet.px(44), i == 0 ? 0 : sheet.px(8), new View.OnClickListener() {
                        public void onClick(View v) {
                            HanThemeWorkshop.setBootDelaySec(c, sec);
                            sheet.showInlineFeedback("开机延时已设为 " + sec + " 秒", true);
                            renderRef[0].run();
                        }
                    });
                }
                LinearLayout.LayoutParams drlp = new LinearLayout.LayoutParams(-1, -2);
                drlp.topMargin = sheet.px(10);
                bootCard.addView(dRow, drlp);
                sheet.addSection(bootCard, 12);

                // 3. Official BYD Han 6-Color Car Paint Swatches & Sound FX
                String curPaint = HanCarModelView.loadSavedPaint(c);
                final boolean sfxOn = HanThemeWorkshop.isCarSfxEnabled(c);
                LinearLayout paintCard = sheet.sectionCard("比亚迪汉原厂 6 色车漆与互动音效");
                for (int i = 0; i < HanCarModelView.PAINTS.length; i += 3) {
                    LinearLayout pr = new LinearLayout(c);
                    for (int j = 0; j < 3 && (i + j) < HanCarModelView.PAINTS.length; j++) {
                        final HanCarModelView.PaintSpec ps = HanCarModelView.PAINTS[i + j];
                        boolean sel = ps.id.equals(curPaint);
                        LinearLayout cell = new LinearLayout(c);
                        cell.setOrientation(LinearLayout.HORIZONTAL);
                        cell.setGravity(Gravity.CENTER);
                        cell.setPadding(sheet.px(10), 0, sheet.px(10), 0);
                        cell.setBackground(HanModalSheet.roundBg(c,
                            sel ? HanDesignTokens.accentWash(HanDesignTokens.ACCENT_PRIMARY, light) : HanDesignTokens.surfaceControl(light),
                            12, sel ? HanDesignTokens.accentStroke(HanDesignTokens.ACCENT_PRIMARY, light) : 0));

                        View dot = new View(c);
                        dot.setBackground(HanDesignTokens.circleDrawable(ps.bodyHighlight));
                        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(sheet.px(12), sheet.px(12));
                        dlp.rightMargin = sheet.px(7);
                        cell.addView(dot, dlp);
                        cell.addView(HanModalSheet.tv(c, ps.name, 12.5f,
                            sel ? (light ? HanDesignTokens.ACCENT_PRIMARY : 0xFFFFFFFF) : HanDesignTokens.textPrimary(light), true));
                        cell.setOnClickListener(new View.OnClickListener() {
                            public void onClick(View v) {
                                HanCarModelView.savePaint(c, ps.id);
                                if (host != null) host.onRefreshAll();
                                sheet.showInlineFeedback("汉车模漆色已切至：" + ps.name, true);
                                renderRef[0].run();
                            }
                        });
                        HanMotion.attachPressFeedback(cell);
                        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, sheet.px(44), 1f);
                        if (j > 0) clp.leftMargin = sheet.px(8);
                        pr.addView(cell, clp);
                    }
                    LinearLayout.LayoutParams prlp = new LinearLayout.LayoutParams(-1, -2);
                    prlp.topMargin = sheet.px(8);
                    paintCard.addView(pr, prlp);
                }
                paintCard.addView(HanUiControls.insetDivider(c, light, sheet.px(10)));
                paintCard.addView(HanUiControls.settingSwitchRow(c, light,
                    "换挡与控车互动音效", "轻触车模门窗、车灯与挡位切换时播放提示音",
                    sfxOn, new HanUiControls.OnCheckedChangeListener() {
                        public void onCheckedChanged(boolean next) {
                            HanThemeWorkshop.setCarSfxEnabled(c, next);
                            sheet.showInlineFeedback(next ? "已开启控车互动音效" : "已静音控车互动音效", true);
                        }
                    }));
                sheet.addSection(paintCard, 12);

                // 4. Quick DiLink System Shortcuts
                LinearLayout linkCard = sheet.sectionCard("车机高频入口");
                LinearLayout lr = new LinearLayout(c);
                addChip(c, lr, "360° 全景", false, light, sheet.px(46), 0, new View.OnClickListener() {
                    public void onClick(View v) { BydCarActions.open360Panorama(c); }
                });
                addChip(c, lr, "自启动管理", false, light, sheet.px(46), sheet.px(8), new View.OnClickListener() {
                    public void onClick(View v) { BydCarActions.openAutoStartSettings(c); }
                });
                addChip(c, lr, "BYD 车机设置", false, light, sheet.px(46), sheet.px(8), new View.OnClickListener() {
                    public void onClick(View v) { BydCarActions.openCarSettings(c); }
                });
                addChip(c, lr, "车机调试开关", false, light, sheet.px(46), sheet.px(8), new View.OnClickListener() {
                    public void onClick(View v) {
                        if (!BydCarActions.openAdbSettings(c)) sheet.showInlineFeedback("当前设备未提供车机调试入口", false);
                    }
                });
                LinearLayout.LayoutParams lrlp = new LinearLayout.LayoutParams(-1, -2);
                lrlp.topMargin = sheet.px(10);
                linkCard.addView(lr, lrlp);
                sheet.addSection(linkCard, 12);
                sheet.getScrollView().post(new Runnable() {
                    public void run() {
                        if (sheet.isShowing() && !sheet.isDismissing() && gen == scrollGen[0]) {
                            sheet.getScrollView().scrollTo(0, savedY);
                        }
                    }
                });
            }
        };
        renderRef[0] = render;
        render.run();
        sheet.show();
    }

    private static View kpiBox(Context c, HanModalSheet sheet, boolean light, String label, String val, String sub) {
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(sheet.px(12), sheet.px(10), sheet.px(12), sheet.px(10));
        box.setBackground(HanModalSheet.roundBg(c, HanDesignTokens.surfaceControl(light), 14, 0));
        box.addView(HanModalSheet.tv(c, label, 11f, HanDesignTokens.textMuted(light), false));
        TextView v = HanModalSheet.tv(c, val, 16.5f, HanDesignTokens.textPrimary(light), true);
        LinearLayout.LayoutParams vlp = new LinearLayout.LayoutParams(-1, -2);
        vlp.topMargin = sheet.px(3);
        box.addView(v, vlp);
        TextView s = HanModalSheet.tv(c, sub, 10.5f, HanDesignTokens.textSecondary(light), false);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-1, -2);
        slp.topMargin = sheet.px(2);
        box.addView(s, slp);
        return box;
    }

    private static void addChip(Context c, LinearLayout row, String label, boolean active,
                                boolean light, int hPx, int leftMarginPx, View.OnClickListener click) {
        TextView b = HanModalSheet.pill(c, label,
            active ? HanDesignTokens.ACCENT_PRIMARY : HanDesignTokens.surfaceControl(light),
            active ? 0xFFFFFFFF : HanDesignTokens.textPrimary(light), 12f);
        b.setOnClickListener(click);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, hPx, 1f);
        lp.leftMargin = leftMarginPx;
        row.addView(b, lp);
    }

    private static void addIconChip(Context c, LinearLayout row, HanDockIcons.IconKind icon, String label,
                                    boolean active, boolean light, int hPx, int leftMarginPx, View.OnClickListener click) {
        LinearLayout b = HanModalSheet.iconPill(c, icon, label,
            active ? HanDesignTokens.ACCENT_PRIMARY : HanDesignTokens.surfaceControl(light),
            active ? 0xFFFFFFFF : HanDesignTokens.textPrimary(light), 0, 12f);
        b.setOnClickListener(click);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, hPx, 1f);
        lp.leftMargin = leftMarginPx;
        row.addView(b, lp);
    }

    private static String formatVideoSourceCaption(String src) {
        if (src == null || src.trim().length() == 0) return "尚未选择本地视频文件";
        String s = src.trim();
        if (s.startsWith("/")) {
            String name = new File(s).getName();
            return (name != null && name.length() > 0) ? name : s;
        }
        int slash = s.lastIndexOf('/');
        return (slash >= 0 && slash + 1 < s.length()) ? s.substring(slash + 1) : s;
    }

    private static void toast(Context c, String msg) {
        try { Toast.makeText(c, msg, Toast.LENGTH_SHORT).show(); } catch (Throwable ignored) { }
    }
}
