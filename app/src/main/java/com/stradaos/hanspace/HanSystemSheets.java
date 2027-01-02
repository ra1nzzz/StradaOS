package com.stradaos.hanspace;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * HanSpace 3.3 Obsidian-Graphite / Alabaster Automotive System Sheets.
 * Zero emojis, zero AlertDialog popups, landscape Left Navigation Rail, chunked Control Center,
 * and >=46-48dp driver-grade touch targets.
 * Strict Java 8 / minSdk 16 compatible.
 */
public final class HanSystemSheets {

    public interface Actions {
        void onToggleMapBackdrop();
        void onSelectPreset(String presetId);
        void onToggleAutoDriveLayout();
        void onSetAutoDriveLayout(boolean enabled);
        void onOpenAvatarMenu();
        void onOpenWallpaperPicker();
        void onOpenSetupWizard();
        void onCycleDemoMode();
        void onOpenDshGoPanel();
        void onOpenBydCockpit();
        void onReturnFactoryHome();
        void onRefreshTelemetry();
        void onReloadVoiceSettings();
        void onOpenWakeCustomizer();
        void onRunInternalSearch(String query);
        void onOpenCardStudio();
        void onOpenToolbox();
        void onToggleCompatSnapshotBlur(boolean compatOn);
        void onGlassMaterialChanged(boolean liquid);
    }

    private HanSystemSheets() { }

    // ───────────────────────── 1. Chunked Control Center (3 Groups x <=4 Tiles) ─────────────────────────

    public static void openControlCenter(final Context c, final boolean light, boolean mapBackdrop,
                                         boolean autoDrive, String demoLabel, final Actions act) {
        final HanModalSheet sheet = new HanModalSheet(c, "控制中心",
            "座舱视觉、车辆智驾与系统维护", light, 0.78f, 0.86f);

        // Quick Material Switcher Strip (Liquid Glass vs Matte Glass, instant hot-switch)
        boolean curLiquid = HanLiquidGlass.isLiquidGlass(c);
        HanUiControls.HanSegmentedBar matSeg = new HanUiControls.HanSegmentedBar(
            c, new String[]{"液态玻璃", "磨砂玻璃"}, null,
            curLiquid ? 0 : 1, light, 48);
        matSeg.setOnSegmentSelectedListener(new HanUiControls.OnSegmentSelectedListener() {
            public void onSegmentSelected(int index) {
                boolean next = index == 0;
                if (act != null) act.onGlassMaterialChanged(next);
                else HanLiquidGlass.setLiquidGlass(c, next);
                sheet.refreshGlassSurface();
                sheet.showInlineFeedback("已切换为" + HanLiquidGlass.materialLabel(next), true);
            }
        });
        sheet.addSection(matSeg, 0);

        // Group 1: 座舱视觉 (borderless section group — zero nested card boxes)
        LinearLayout gVisual = controlGroup(c, sheet, light, "座舱视觉");
        addTilePair(c, sheet, light, gVisual,
            HanDockIcons.IconKind.NAV, mapBackdrop ? "背景 · 高德实时图" : "背景 · 动态壁纸",
            mapBackdrop ? "点击切换至动态壁纸" : "点击切回全屏高德", mapBackdrop,
            new View.OnClickListener() {
                public void onClick(View v) { sheet.dismiss(); if (act != null) act.onToggleMapBackdrop(); }
            },
            HanDockIcons.IconKind.CAR_TOP, "龙颜车模舞台", "汉 DM-i 交互车模与胎压", false,
            new View.OnClickListener() {
                public void onClick(View v) { sheet.dismiss(); if (act != null) act.onSelectPreset(CockpitLayoutSpec.PRESET_CAR_STAGE); }
            });
        addTilePair(c, sheet, light, gVisual,
            HanDockIcons.IconKind.LAYERS, "卡片自由工坊", "DIY 左/中/右栏组件与通透度", false,
            new View.OnClickListener() {
                public void onClick(View v) { sheet.dismissImmediate(); if (act != null) act.onOpenCardStudio(); }
            },
            HanDockIcons.IconKind.PALETTE, "主题 · 壁纸 · 显示", "6 套免费主题与液态折光", false,
            new View.OnClickListener() {
                public void onClick(View v) { sheet.dismissImmediate(); if (act != null) act.onOpenWallpaperPicker(); }
            });
        sheet.addSection(gVisual, 10);

        // Group 2: 车辆与智驾 (borderless section group)
        LinearLayout gVehicle = controlGroup(c, sheet, light, "车辆与智驾");
        addTilePair(c, sheet, light, gVehicle,
            HanDockIcons.IconKind.CAR, "汉 DM-i 车控舱", "三电、胎压、门窗与哨兵总览", false,
            new View.OnClickListener() {
                public void onClick(View v) { sheet.dismissImmediate(); if (act != null) act.onOpenBydCockpit(); }
            },
            HanDockIcons.IconKind.APPS, "布局预设 (7 套)", "含龙颜车模与驻车休憩", false,
            new View.OnClickListener() {
                public void onClick(View v) { sheet.dismissImmediate(); openPresetSheet(c, light, act); }
            });
        addTilePair(c, sheet, light, gVehicle,
            HanDockIcons.IconKind.BOLT, autoDrive ? "驾驶智适应 · 开" : "驾驶智适应 · 关",
            "P 挡休憩 / D 挡自动切驾驶布局", autoDrive,
            new View.OnClickListener() {
                public void onClick(View v) { sheet.dismiss(); if (act != null) act.onToggleAutoDriveLayout(); }
            },
            HanDockIcons.IconKind.MIC, "大肥鱼智能副驾", "形象切换与完整语音面板", false,
            new View.OnClickListener() {
                public void onClick(View v) { sheet.dismissImmediate(); if (act != null) act.onOpenAvatarMenu(); }
            });
        final boolean navFloatOn = HanAppWindowPolicy.isNavHomeFloatEnabled(c);
        final boolean portFloatOn = HanAppWindowPolicy.isPortraitAppFloatEnabled(c);
        addTilePair(c, sheet, light, gVehicle,
            HanDockIcons.IconKind.NAV, navFloatOn ? "导航居中浮窗 · 开" : "导航居中浮窗 · 关",
            "导航回主页自动居中浮窗显示", navFloatOn,
            new View.OnClickListener() {
                public void onClick(View v) {
                    boolean next = !HanAppWindowPolicy.isNavHomeFloatEnabled(c);
                    HanAppWindowPolicy.setNavHomeFloatEnabled(c, next);
                    sheet.dismiss();
                    toast(c, next ? "已开启：导航返回主页自动居中浮窗" : "已关闭：导航返回主页自动浮窗");
                }
            },
            HanDockIcons.IconKind.SPLIT_SCREEN, portFloatOn ? "竖屏应用浮窗 · 开" : "竖屏应用浮窗 · 关",
            "手机版应用启动直接小窗不旋屏", portFloatOn,
            new View.OnClickListener() {
                public void onClick(View v) {
                    boolean next = !HanAppWindowPolicy.isPortraitAppFloatEnabled(c);
                    HanAppWindowPolicy.setPortraitAppFloatEnabled(c, next);
                    sheet.dismiss();
                    toast(c, next ? "已开启：手机竖屏应用自动浮窗启动" : "已关闭：手机竖屏应用自动浮窗");
                }
            });
        sheet.addSection(gVehicle, 12);

        // Group 3: 系统与维护 (borderless section group — fits cleanly above fold on 15.6")
        LinearLayout gSystem = controlGroup(c, sheet, light, "系统与维护");
        addTilePair(c, sheet, light, gSystem,
            HanDockIcons.IconKind.SETTINGS, "设置中心", "车控授权 / HUD / 盲区 / 自动化", false,
            new View.OnClickListener() {
                public void onClick(View v) { sheet.dismissImmediate(); openSettingsSheet(c, light, 0, act); }
            },
            HanDockIcons.IconKind.TOOLBOX, "车主工具箱", "内存清理、开机延时与汉原厂漆", false,
            new View.OnClickListener() {
                public void onClick(View v) { sheet.dismissImmediate(); if (act != null) act.onOpenToolbox(); }
            });
        boolean demoActive = BydHal.isDemoMode(c);
        addTilePair(c, sheet, light, gSystem,
            HanDockIcons.IconKind.SHIELD, "授权与权限向导", "一键权限体检与保活引导", false,
            new View.OnClickListener() {
                public void onClick(View v) { sheet.dismissImmediate(); if (act != null) act.onOpenSetupWizard(); }
            },
            demoActive ? HanDockIcons.IconKind.SLIDERS : HanDockIcons.IconKind.AC_FAN,
            demoActive ? (demoLabel != null ? demoLabel : "退出演示模式") : "双区空调与座椅",
            demoActive ? "点击切换或退出演示模式" : "温度、风量、通风加热与绿净",
            demoActive,
            new View.OnClickListener() {
                public void onClick(View v) {
                    if (demoActive) {
                        sheet.dismiss();
                        if (act != null) act.onCycleDemoMode();
                    } else {
                        sheet.dismissImmediate();
                        openClimateSheet(c, light, act);
                    }
                }
            });
        sheet.addSection(gSystem, 12);

        // Utility Footer Strip (daily driver focused; developer debug lives in Settings)
        LinearLayout footRow = new LinearLayout(c);
        addIconBtn(c, footRow, HanDockIcons.IconKind.MIC, "大肥鱼对话面板", false, light, sheet.px(46), 0, new View.OnClickListener() {
            public void onClick(View v) { sheet.dismissImmediate(); if (act != null) act.onOpenDshGoPanel(); }
        });
        addIconBtn(c, footRow, HanDockIcons.IconKind.LOCK, "OTA 与密钥备份", false, light, sheet.px(46), sheet.px(10), new View.OnClickListener() {
            public void onClick(View v) { sheet.dismissImmediate(); openSettingsSheet(c, light, 6, act); }
        });
        addIconBtn(c, footRow, HanDockIcons.IconKind.EXIT_HOME, "返回原车界面", false, light, sheet.px(46), sheet.px(10), new View.OnClickListener() {
            public void onClick(View v) { sheet.dismiss(); if (act != null) act.onReturnFactoryHome(); }
        });
        sheet.addSection(footRow, 12);
        sheet.show();
    }

    private static LinearLayout controlGroup(Context c, HanModalSheet sheet, boolean light, String title) {
        LinearLayout wrap = new LinearLayout(c);
        wrap.setOrientation(LinearLayout.VERTICAL);
        TextView hdr = HanModalSheet.tv(c, title, 12.5f, HanDesignTokens.textSecondary(light), true);
        hdr.setPadding(sheet.px(2), 0, 0, sheet.px(2));
        wrap.addView(hdr);
        return wrap;
    }

    private static void addTilePair(Context c, HanModalSheet sheet, boolean light, LinearLayout parent,
                                    HanDockIcons.IconKind ic1, String t1, String s1, boolean on1, View.OnClickListener l1,
                                    HanDockIcons.IconKind ic2, String t2, String s2, boolean on2, View.OnClickListener l2) {
        LinearLayout row = new LinearLayout(c);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.addView(buildControlTile(c, sheet, light, ic1, t1, s1, on1, l1), new LinearLayout.LayoutParams(0, -2, 1f));
        LinearLayout.LayoutParams lp2 = new LinearLayout.LayoutParams(0, -2, 1f);
        lp2.leftMargin = sheet.px(10);
        row.addView(buildControlTile(c, sheet, light, ic2, t2, s2, on2, l2), lp2);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(-1, -2);
        rlp.topMargin = sheet.px(8);
        parent.addView(row, rlp);
    }

    private static View buildControlTile(Context c, HanModalSheet sheet, boolean light,
                                         HanDockIcons.IconKind icon, String title, String sub,
                                         boolean active, View.OnClickListener click) {
        LinearLayout tile = new LinearLayout(c);
        tile.setOrientation(LinearLayout.HORIZONTAL);
        tile.setGravity(Gravity.CENTER_VERTICAL);
        tile.setPadding(sheet.px(12), sheet.px(10), sheet.px(12), sheet.px(10));
        tile.setMinimumHeight(sheet.px(54));
        tile.setBackground(HanModalSheet.roundBg(c,
            active ? HanDesignTokens.accentWash(HanDesignTokens.ACCENT_PRIMARY, light) : HanDesignTokens.surfaceCard(light),
            14, active ? HanDesignTokens.accentStroke(HanDesignTokens.ACCENT_PRIMARY, light) : HanDesignTokens.hairline(light)));

        FrameLayout badge = new FrameLayout(c);
        badge.setBackground(HanModalSheet.roundBg(c,
            active ? HanDesignTokens.ACCENT_PRIMARY : HanDesignTokens.surfaceControl(light), 10, 0));
        HanDockIcons.IconView iv = new HanDockIcons.IconView(c, icon,
            active ? 0xFFFFFFFF : HanDesignTokens.textPrimary(light));
        iv.setStrokeDp(1.75f);
        badge.addView(iv, new FrameLayout.LayoutParams(sheet.px(18), sheet.px(18), Gravity.CENTER));
        tile.addView(badge, new LinearLayout.LayoutParams(sheet.px(36), sheet.px(36)));

        LinearLayout texts = new LinearLayout(c);
        texts.setOrientation(LinearLayout.VERTICAL);
        TextView tt = HanModalSheet.tv(c, title, 13.5f, HanDesignTokens.textPrimary(light), true);
        tt.setSingleLine(true);
        tt.setEllipsize(TextUtils.TruncateAt.END);
        texts.addView(tt);
        TextView st = HanModalSheet.tv(c, sub, 11f, HanDesignTokens.textSecondary(light), false);
        st.setSingleLine(true);
        st.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-1, -2);
        slp.topMargin = sheet.px(2);
        texts.addView(st, slp);

        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, -2, 1f);
        tlp.leftMargin = sheet.px(10);
        tile.addView(texts, tlp);
        tile.setOnClickListener(click);
        HanMotion.attachPressFeedback(tile, HanMotion.PRESS_SCALE_CARD);
        return tile;
    }

    public static void openPresetSheet(final Context c, final boolean light, final Actions act) {
        final HanModalSheet sheet = new HanModalSheet(c, "座舱布局预设", "实时切换并自动保存", light, 0.58f, 0.72f);
        CockpitLayoutSpec.LayoutStore store = CockpitLayoutSpec.LayoutStore.getInstance();
        String curPreset = store.getCurrent().presetId;
        boolean canUndo = store.canUndo();
        String[][] presets = {
            {CockpitLayoutSpec.PRESET_DEFAULT, "基础三栏（默认）", "全屏 3D 高德 + 左右磨砂悬浮卡"},
            {CockpitLayoutSpec.PRESET_CAR_STAGE, "龙颜车模舞台（比亚迪汉专享）", "居中交互汉 DM-i 车模 + 胎压/灯效/门窗联动"},
            {CockpitLayoutSpec.PRESET_PARKED_LOUNGE, "驻车休憩", "动态壁纸、天气与大肥鱼陪伴"},
            {CockpitLayoutSpec.PRESET_NAV_FOCUS, "导航优先", "极宽地图视野 + 精简副驾卡"},
            {CockpitLayoutSpec.PRESET_PILOT_COMPANION, "大肥鱼伴驾", "放大立绘互动区与实时对话"},
            {CockpitLayoutSpec.PRESET_MUSIC_THEATER, "音乐剧场", "大幅居中歌词与唱片光晕"},
            {CockpitLayoutSpec.PRESET_EV_GEEK, "极客三电", "SOC / 油电里程 / 胎压 / 哨兵聚合"},
            {"__UNDO__", "撤销上一步布局", "恢复上一个保存的布局快照"}
        };
        int added = 0;
        for (int i = 0; i < presets.length; i++) {
            final String pid = presets[i][0];
            if ("__UNDO__".equals(pid) && !canUndo) continue;
            boolean sel = pid.equals(curPreset);
            LinearLayout row = new LinearLayout(c);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(sheet.px(16), sheet.px(12), sheet.px(16), sheet.px(12));
            row.setMinimumHeight(sheet.px(54));
            row.setBackground(HanModalSheet.roundBg(c,
                sel ? HanDesignTokens.accentWash(HanDesignTokens.ACCENT_PRIMARY, light) : HanDesignTokens.surfaceCard(light),
                14, sel ? HanDesignTokens.accentStroke(HanDesignTokens.ACCENT_PRIMARY, light) : HanDesignTokens.hairline(light)));

            LinearLayout texts = new LinearLayout(c);
            texts.setOrientation(LinearLayout.VERTICAL);
            texts.addView(HanModalSheet.tv(c, presets[i][1], 14, HanDesignTokens.textPrimary(light), true));
            TextView sub = HanModalSheet.tv(c, presets[i][2], 11.5f, HanDesignTokens.textSecondary(light), false);
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-1, -2);
            slp.topMargin = sheet.px(2);
            texts.addView(sub, slp);
            row.addView(texts, new LinearLayout.LayoutParams(0, -2, 1f));

            if (sel) {
                HanDockIcons.IconView chk = new HanDockIcons.IconView(c, HanDockIcons.IconKind.CHECK, HanDesignTokens.ACCENT_PRIMARY);
                chk.setStrokeDp(2.0f);
                row.addView(chk, new LinearLayout.LayoutParams(sheet.px(18), sheet.px(18)));
            }
            row.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    sheet.dismiss();
                    if (act != null) act.onSelectPreset(pid);
                }
            });
            HanMotion.attachPressFeedback(row, HanMotion.PRESS_SCALE_CARD);
            sheet.addSection(row, added == 0 ? 0 : 8);
            added++;
        }
        sheet.show();
    }

    // ───────────────────────── 2. Climate & Seat Comfort Drawer ─────────────────────────

    public static void openClimateSheet(final Context c, final boolean light, final Actions act) {
        final HanModalSheet sheet = new HanModalSheet(c, "双区空调与座椅舒适",
            channelStatusText(c), light, 0.78f, 0.82f);

        final int[] scrollGen = {0};
        final Runnable[] rebuildHolder = new Runnable[1];
        final Runnable rebuild = new Runnable() {
            public void run() {
                final int gen = ++scrollGen[0];
                final int savedY = sheet.getScrollView().getScrollY();
                sheet.getBody().removeAllViews();
                BydHal.Snapshot s = BydHal.readSnapshot(c);
                sheet.setSubtitle(channelStatusText(c));
                final boolean acOn = s != null && Boolean.TRUE.equals(s.acOn);
                final boolean autoMode = s != null && s.acControlMode != null && s.acControlMode.intValue() == 0;
                final boolean recirc = s != null && s.acCycleMode != null && s.acCycleMode.intValue() == 1;
                final boolean defF = s != null && Boolean.TRUE.equals(s.acDefrostFront);
                final boolean defR = s != null && Boolean.TRUE.equals(s.acDefrostRear);
                final int tL = s != null && s.acTempLeftC != null ? s.acTempLeftC.intValue() : 22;
                final int tR = s != null && s.acTempRightC != null ? s.acTempRightC.intValue() : 23;
                final int wind = s != null && s.acWindLevel != null ? s.acWindLevel.intValue() : 3;

                // AC power & quick modes
                LinearLayout modeCard = sheet.sectionCard("空调模式");
                LinearLayout row1 = new LinearLayout(c);
                addToggleBtn(c, row1, acOn ? "A/C 已开启" : "A/C 已关闭", acOn, light, sheet.px(48), 0, new View.OnClickListener() {
                    public void onClick(View v) { showOp(sheet, BydHal.setAcPower(c, !acOn), act, rebuildHolder[0]); }
                });
                addToggleBtn(c, row1, autoMode ? "AUTO 自动" : "手动模式", autoMode, light, sheet.px(48), sheet.px(8), new View.OnClickListener() {
                    public void onClick(View v) { showOp(sheet, BydHal.setAcControlMode(c, autoMode ? 1 : 0), act, rebuildHolder[0]); }
                });
                addToggleBtn(c, row1, recirc ? "内循环" : "外循环", recirc, light, sheet.px(48), sheet.px(8), new View.OnClickListener() {
                    public void onClick(View v) { showOp(sheet, BydHal.setAcCycle(c, !recirc), act, rebuildHolder[0]); }
                });
                LinearLayout.LayoutParams r1lp = new LinearLayout.LayoutParams(-1, -2);
                r1lp.topMargin = sheet.px(10);
                modeCard.addView(row1, r1lp);

                LinearLayout row2 = new LinearLayout(c);
                addToggleBtn(c, row2, "前除霜", defF, light, sheet.px(46), 0, new View.OnClickListener() {
                    public void onClick(View v) { showOp(sheet, BydHal.setAcDefrost(c, true, !defF), act, rebuildHolder[0]); }
                });
                addToggleBtn(c, row2, "后除霜", defR, light, sheet.px(46), sheet.px(8), new View.OnClickListener() {
                    public void onClick(View v) { showOp(sheet, BydHal.setAcDefrost(c, false, !defR), act, rebuildHolder[0]); }
                });
                final boolean purOn = s != null && Boolean.TRUE.equals(s.pm25PowerOn);
                addToggleBtn(c, row2, purOn ? "绿净净化中" : "绿净净化", purOn, light, sheet.px(46), sheet.px(8), new View.OnClickListener() {
                    public void onClick(View v) { showOp(sheet, BydHal.setAirPurifier(c, !purOn), act, rebuildHolder[0]); }
                });
                LinearLayout.LayoutParams r2lp = new LinearLayout.LayoutParams(-1, -2);
                r2lp.topMargin = sheet.px(8);
                modeCard.addView(row2, r2lp);
                sheet.addSection(modeCard, 0);

                // Dual-zone temperatures
                LinearLayout tempCard = sheet.sectionCard("双区温度（17–32°C）");
                LinearLayout tRow = new LinearLayout(c);
                tRow.addView(tempZoneBox(c, "主驾温度", tL, 1, light, sheet, act, rebuildHolder), new LinearLayout.LayoutParams(0, -2, 1f));
                LinearLayout.LayoutParams rightLp = new LinearLayout.LayoutParams(0, -2, 1f);
                rightLp.leftMargin = sheet.px(12);
                tRow.addView(tempZoneBox(c, "副驾温度", tR, 2, light, sheet, act, rebuildHolder), rightLp);
                LinearLayout.LayoutParams trLp = new LinearLayout.LayoutParams(-1, -2);
                trLp.topMargin = sheet.px(10);
                tempCard.addView(tRow, trLp);
                sheet.addSection(tempCard, 12);

                // Fan speed 1..7
                LinearLayout windCard = sheet.sectionCard("风量调节（当前 " + wind + " 档）");
                LinearLayout wRow = new LinearLayout(c);
                for (int lv = 1; lv <= 7; lv++) {
                    final int target = lv;
                    addToggleBtn(c, wRow, String.valueOf(lv), wind == lv, light, sheet.px(46), lv == 1 ? 0 : sheet.px(6), new View.OnClickListener() {
                        public void onClick(View v) { showOp(sheet, BydHal.setAcWindLevel(c, target), act, rebuildHolder[0]); }
                    });
                }
                LinearLayout.LayoutParams wlLp = new LinearLayout.LayoutParams(-1, -2);
                wlLp.topMargin = sheet.px(10);
                windCard.addView(wRow, wlLp);
                sheet.addSection(windCard, 12);

                // Seats & steering wheel
                LinearLayout seatCard = sheet.sectionCard("座椅通风 / 加热与方向盘加热");
                final int dV = s != null && s.driverVent != null ? s.driverVent.intValue() : 0;
                final int dH = s != null && s.driverHeat != null ? s.driverHeat.intValue() : 0;
                final int pV = s != null && s.passVent != null ? s.passVent.intValue() : 0;
                final int pH = s != null && s.passHeat != null ? s.passHeat.intValue() : 0;
                final boolean stH = s != null && Boolean.TRUE.equals(s.steeringHeat);
                LinearLayout s1 = new LinearLayout(c);
                addIconBtn(c, s1, HanDockIcons.IconKind.SEAT_VENT, "主驾通风：" + seatLabel(dV), dV > 0, light, sheet.px(46), 0, new View.OnClickListener() {
                    public void onClick(View v) { showOp(sheet, BydHal.setSeatComfort(c, 1, false, (dV + 1) % 3), act, rebuildHolder[0]); }
                });
                addIconBtn(c, s1, HanDockIcons.IconKind.SEAT_HEAT, "主驾加热：" + seatLabel(dH), dH > 0, light, sheet.px(46), sheet.px(8), new View.OnClickListener() {
                    public void onClick(View v) { showOp(sheet, BydHal.setSeatComfort(c, 1, true, (dH + 1) % 3), act, rebuildHolder[0]); }
                });
                LinearLayout.LayoutParams s1lp = new LinearLayout.LayoutParams(-1, -2);
                s1lp.topMargin = sheet.px(10);
                seatCard.addView(s1, s1lp);

                LinearLayout s2 = new LinearLayout(c);
                addIconBtn(c, s2, HanDockIcons.IconKind.SEAT_VENT, "副驾通风：" + seatLabel(pV), pV > 0, light, sheet.px(46), 0, new View.OnClickListener() {
                    public void onClick(View v) { showOp(sheet, BydHal.setSeatComfort(c, 2, false, (pV + 1) % 3), act, rebuildHolder[0]); }
                });
                addIconBtn(c, s2, HanDockIcons.IconKind.SEAT_HEAT, "副驾加热：" + seatLabel(pH), pH > 0, light, sheet.px(46), sheet.px(8), new View.OnClickListener() {
                    public void onClick(View v) { showOp(sheet, BydHal.setSeatComfort(c, 2, true, (pH + 1) % 3), act, rebuildHolder[0]); }
                });
                LinearLayout.LayoutParams s2lp = new LinearLayout.LayoutParams(-1, -2);
                s2lp.topMargin = sheet.px(8);
                seatCard.addView(s2, s2lp);

                LinearLayout s3 = new LinearLayout(c);
                addToggleBtn(c, s3, stH ? "方向盘加热：已开启" : "方向盘加热：已关闭", stH, light, sheet.px(46), 0, new View.OnClickListener() {
                    public void onClick(View v) { showOp(sheet, BydHal.setSteeringHeat(c, !stH), act, rebuildHolder[0]); }
                });
                LinearLayout.LayoutParams s3lp = new LinearLayout.LayoutParams(-1, -2);
                s3lp.topMargin = sheet.px(8);
                seatCard.addView(s3, s3lp);
                sheet.addSection(seatCard, 12);

                if (!BydShizukuBridge.isReady(c) && !BydHal.isDemoMode(c)) {
                    LinearLayout cta = HanModalSheet.iconPill(c, HanDockIcons.IconKind.BOLT,
                        "尚未连接实车控车 · 点此一键授权",
                        HanDesignTokens.ACCENT_PRIMARY, 0xFFFFFFFF, 0, 12.5f);
                    cta.setMinimumHeight(sheet.px(48));
                    cta.setOnClickListener(new View.OnClickListener() {
                        public void onClick(View v) {
                            sheet.dismissImmediate();
                            if (act != null) act.onOpenSetupWizard();
                        }
                    });
                    sheet.addSection(cta, 12);
                }
                sheet.getScrollView().post(new Runnable() {
                    public void run() {
                        if (sheet.isShowing() && !sheet.isDismissing() && gen == scrollGen[0]) {
                            sheet.getScrollView().scrollTo(0, savedY);
                        }
                    }
                });
            }
        };
        rebuildHolder[0] = rebuild;
        rebuild.run();
        sheet.show();
    }

    private static View tempZoneBox(final Context c, String title, final int temp, final int zone,
                                    boolean light, final HanModalSheet sheet,
                                    final Actions act, final Runnable[] rebuildHolder) {
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        box.setPadding(sheet.px(12), sheet.px(10), sheet.px(12), sheet.px(10));
        box.setBackground(HanModalSheet.roundBg(c, HanDesignTokens.surfaceControl(light), 14, 0));
        box.addView(HanModalSheet.tv(c, title, 11.5f, HanDesignTokens.textSecondary(light), false));
        LinearLayout row = new LinearLayout(c);
        row.setGravity(Gravity.CENTER_VERTICAL);
        final boolean atMin = temp <= BydHanDmiProfile.AC_MIN_TEMP_C;
        final boolean atMax = temp >= BydHanDmiProfile.AC_MAX_TEMP_C;
        TextView minus = HanModalSheet.pill(c, "−", HanDesignTokens.surfaceCard(light), HanDesignTokens.textPrimary(light), 18);
        minus.setEnabled(!atMin);
        minus.setAlpha(atMin ? 0.42f : 1f);
        minus.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                int target = Math.max(BydHanDmiProfile.AC_MIN_TEMP_C, temp - 1);
                showOp(sheet, BydHal.setAcTemp(c, zone, target), act, rebuildHolder[0]);
            }
        });
        TextView val = HanModalSheet.tv(c, temp + "°", 26, HanDesignTokens.textPrimary(light), true);
        val.setGravity(Gravity.CENTER);
        TextView plus = HanModalSheet.pill(c, "+", HanDesignTokens.surfaceCard(light), HanDesignTokens.textPrimary(light), 18);
        plus.setEnabled(!atMax);
        plus.setAlpha(atMax ? 0.42f : 1f);
        plus.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                int target = Math.min(BydHanDmiProfile.AC_MAX_TEMP_C, temp + 1);
                showOp(sheet, BydHal.setAcTemp(c, zone, target), act, rebuildHolder[0]);
            }
        });
        row.addView(minus, new LinearLayout.LayoutParams(sheet.px(48), sheet.px(46)));
        row.addView(val, new LinearLayout.LayoutParams(0, -2, 1f));
        row.addView(plus, new LinearLayout.LayoutParams(sheet.px(48), sheet.px(46)));
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(-1, -2);
        rlp.topMargin = sheet.px(8);
        box.addView(row, rlp);
        return box;
    }

    /** Pure JVM-testable helper: replaces raw BYD reflection class errors with plain driver Chinese. */
    public static String sanitizeVehicleOpMessage(String raw) {
        if (raw == null || raw.trim().length() == 0) return "未连接到实车车控服务，请先完成授权或开启演示模式";
        String s = raw.trim();
        if (s.contains("BYDAuto") || s.contains("未找到类") || s.contains("ClassNotFound") || s.contains("NoSuchMethod")) {
            return "未连接到实车车控服务，请先在设置中完成授权或开启演示模式";
        }
        return s;
    }

    private static void showOp(HanModalSheet sheet, BydHal.OpResult r, Actions act, Runnable rebuild) {
        if (r != null && sheet != null) {
            String msg = r.ok ? r.message : sanitizeVehicleOpMessage(r.message);
            sheet.showInlineFeedback((r.ok ? "已执行 · " : "提示 · ") + msg, r.ok);
        }
        if (act != null) act.onRefreshTelemetry();
        if (rebuild != null) rebuild.run();
    }

    // ───────────────────────── 3. China AutoNavi Navigation Sheet ─────────────────────────

    public static void openNavSheet(final Context c, final boolean light, final Actions act) {
        final HanModalSheet sheet = new HanModalSheet(c, "高德导航与仪表联动",
            "路线规划、1/3+2/3 分屏与原车 W-HUD 抬头同步", light, 0.74f, 0.78f);
        final SharedPreferences sp = c.getSharedPreferences("launcher", Context.MODE_PRIVATE);

        LinearLayout searchCard = sheet.sectionCard("输入目的地");
        LinearLayout sRow = new LinearLayout(c);
        final EditText et = new EditText(c);
        et.setSingleLine(true);
        et.setHint("搜索地点，例如：深圳湾万象城、充电站");
        et.setHintTextColor(HanDesignTokens.textMuted(light));
        et.setTextColor(HanDesignTokens.textPrimary(light));
        et.setPadding(sheet.px(14), sheet.px(10), sheet.px(14), sheet.px(10));
        et.setBackground(HanModalSheet.roundBg(c, HanDesignTokens.surfaceControl(light), 12, HanDesignTokens.hairline(light)));
        sRow.addView(et, new LinearLayout.LayoutParams(0, sheet.px(48), 1f));

        TextView goBtn = HanModalSheet.pill(c, "高德出发", HanDesignTokens.ACCENT_PRIMARY, 0xFFFFFFFF, 13.5f);
        goBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                String q = et.getText().toString().trim();
                if (q.length() == 0) {
                    HanMotion.shakeError(et);
                    sheet.showInlineFeedback("请输入目的地关键词", false);
                    return;
                }
                saveRecentNav(sp, q);
                sheet.dismiss();
                if (!ChinaCarNav.navigateKeyword(c, q) && act != null) act.onRunInternalSearch(q);
            }
        });
        LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(-2, sheet.px(48));
        glp.leftMargin = sheet.px(10);
        sRow.addView(goBtn, glp);
        LinearLayout.LayoutParams srlp = new LinearLayout.LayoutParams(-1, -2);
        srlp.topMargin = sheet.px(10);
        searchCard.addView(sRow, srlp);
        sheet.addSection(searchCard, 0);

        // Quick destinations (vector icons, zero emojis)
        LinearLayout qCard = sheet.sectionCard("常用与补能");
        LinearLayout qr = new LinearLayout(c);
        addIconBtn(c, qr, HanDockIcons.IconKind.HOME_DEST, "回家", false, light, sheet.px(48), 0, new View.OnClickListener() {
            public void onClick(View v) {
                sheet.dismiss();
                if (!ChinaCarNav.navigateHome(c)) toast(c, "请在高德车机版先设置「家」地址");
            }
        });
        addIconBtn(c, qr, HanDockIcons.IconKind.WORK_DEST, "去公司", false, light, sheet.px(48), sheet.px(8), new View.OnClickListener() {
            public void onClick(View v) {
                sheet.dismiss();
                if (!ChinaCarNav.navigateCompany(c)) toast(c, "请在高德车机版先设置「公司」地址");
            }
        });
        addIconBtn(c, qr, HanDockIcons.IconKind.BOLT, "快充站", false, light, sheet.px(48), sheet.px(8), new View.OnClickListener() {
            public void onClick(View v) {
                sheet.dismiss();
                if (!ChinaCarNav.navigateChargingStation(c)) ChinaCarNav.navigateKeyword(c, "充电站");
            }
        });
        addIconBtn(c, qr, HanDockIcons.IconKind.NAV, "加油站", false, light, sheet.px(48), sheet.px(8), new View.OnClickListener() {
            public void onClick(View v) {
                sheet.dismiss();
                ChinaCarNav.navigateKeyword(c, "加油站");
            }
        });
        LinearLayout.LayoutParams qrlp = new LinearLayout.LayoutParams(-1, -2);
        qrlp.topMargin = sheet.px(10);
        qCard.addView(qr, qrlp);
        sheet.addSection(qCard, 12);

        // Split & HUD / Cluster bridge (only show cluster projection when a secondary cluster display exists)
        boolean hasCluster = BydClusterHudBridge.detectClusterDisplay(c) != null;
        LinearLayout linkCard = sheet.sectionCard(hasCluster ? "分屏、W-HUD 抬头显示与仪表盘投射" : "分屏与 W-HUD 抬头显示");
        LinearLayout lr = new LinearLayout(c);
        addIconBtn(c, lr, HanDockIcons.IconKind.SPLIT_SCREEN, "1:2 分屏高德", false, light, sheet.px(48), 0, new View.OnClickListener() {
            public void onClick(View v) {
                sheet.dismiss();
                BydCarActions.launchSplitScreenPair(c, "com.autonavi.amapauto", c.getPackageName());
            }
        });
        final boolean[] hudOnRef = {BydClusterHudBridge.isHudSyncEnabled(c)};
        addToggleBtn(c, lr, hudOnRef[0] ? "W-HUD 同步：开" : "W-HUD 同步：关", hudOnRef[0], light, sheet.px(48), sheet.px(8), new View.OnClickListener() {
            public void onClick(View v) {
                hudOnRef[0] = !hudOnRef[0];
                BydClusterHudBridge.setHudSyncEnabled(c, hudOnRef[0]);
                BydHal.OpResult r = BydClusterHudBridge.setHudMasterSwitch(c, hudOnRef[0]);
                sheet.showInlineFeedback(r != null && r.ok
                    ? (hudOnRef[0] ? "已开启 W-HUD 抬头导航同步" : "已关闭 W-HUD 抬头导航同步")
                    : sanitizeVehicleOpMessage(r != null ? r.message : ""), r != null && r.ok);
                if (v instanceof TextView) {
                    TextView b = (TextView) v;
                    b.setText(hudOnRef[0] ? "W-HUD 同步：开" : "W-HUD 同步：关");
                    b.setBackground(HanModalSheet.roundBg(c,
                        hudOnRef[0] ? HanDesignTokens.ACCENT_PRIMARY : HanDesignTokens.surfaceControl(light),
                        HanDesignTokens.RADIUS_CHIP, 0));
                    b.setTextColor(hudOnRef[0] ? 0xFFFFFFFF : HanDesignTokens.textPrimary(light));
                }
            }
        });
        if (hasCluster) {
            addNavChip(c, lr, "投射高德到仪表", sheet.px(8), sheet.px(48), light, new View.OnClickListener() {
                public void onClick(View v) {
                    BydHal.OpResult r = BydClusterHudBridge.projectAppToCluster(c, "com.autonavi.amapauto");
                    sheet.showInlineFeedback(r.message, r.ok);
                }
            });
        }
        LinearLayout.LayoutParams lrlp = new LinearLayout.LayoutParams(-1, -2);
        lrlp.topMargin = sheet.px(10);
        linkCard.addView(lr, lrlp);
        sheet.addSection(linkCard, 12);

        // Recent searches
        String histRaw = sp.getString("hanspace_nav_recent", "");
        if (histRaw != null && histRaw.length() > 0) {
            LinearLayout hCard = sheet.sectionCard("最近搜索");
            String[] items = histRaw.split("\\|");
            for (int i = 0; i < items.length && i < 6; i++) {
                final String dest = items[i];
                if (dest.trim().length() == 0) continue;
                TextView row = HanModalSheet.tv(c, dest, 13.5f, HanDesignTokens.textPrimary(light), false);
                row.setPadding(sheet.px(14), sheet.px(12), sheet.px(14), sheet.px(12));
                row.setBackground(HanModalSheet.roundBg(c, HanDesignTokens.surfaceControl(light), 12, 0));
                row.setOnClickListener(new View.OnClickListener() {
                    public void onClick(View v) {
                        sheet.dismiss();
                        ChinaCarNav.navigateKeyword(c, dest);
                    }
                });
                HanMotion.attachPressFeedback(row);
                LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(-1, -2);
                hlp.topMargin = sheet.px(8);
                hCard.addView(row, hlp);
            }
            sheet.addSection(hCard, 12);
        }
        sheet.show();
    }

    private static void saveRecentNav(SharedPreferences sp, String q) {
        String old = sp.getString("hanspace_nav_recent", "");
        List<String> list = new ArrayList<String>();
        list.add(q);
        for (String item : old.split("\\|")) {
            if (item.trim().length() > 0 && !item.equals(q) && list.size() < 6) list.add(item);
        }
        sp.edit().putString("hanspace_nav_recent", TextUtils.join("|", list)).apply();
    }

    // ───────────────────────── 4. Categorized App Center ─────────────────────────

    public static void openAppCenter(final Context c, final boolean light) {
        final HanModalSheet sheet = new HanModalSheet(c, "应用中心",
            "轻点打开 · 长按可收藏置顶、1:2 分屏或投射至仪表盘", light, 0.86f, 0.86f);

        final PackageManager pm = c.getPackageManager();
        final List<ResolveInfo> allApps = new ArrayList<ResolveInfo>();
        try {
            Intent mainIntent = new Intent(Intent.ACTION_MAIN);
            mainIntent.addCategory(Intent.CATEGORY_LAUNCHER);
            List<ResolveInfo> found = pm.queryIntentActivities(mainIntent, 0);
            if (found != null) {
                for (int i = 0; i < found.size(); i++) {
                    ResolveInfo ri = found.get(i);
                    if (ri.activityInfo != null && !c.getPackageName().equals(ri.activityInfo.packageName)) {
                        allApps.add(ri);
                    }
                }
            }
        } catch (Throwable ignored) { }
        Collections.sort(allApps, new Comparator<ResolveInfo>() {
            public int compare(ResolveInfo a, ResolveInfo b) {
                return String.valueOf(a.loadLabel(pm)).compareToIgnoreCase(String.valueOf(b.loadLabel(pm)));
            }
        });

        final EditText searchEt = new EditText(c);
        searchEt.setSingleLine(true);
        searchEt.setHint("搜索应用名称或包名…");
        searchEt.setHintTextColor(HanDesignTokens.textMuted(light));
        searchEt.setTextColor(HanDesignTokens.textPrimary(light));
        searchEt.setPadding(sheet.px(14), sheet.px(10), sheet.px(14), sheet.px(10));
        searchEt.setBackground(HanModalSheet.roundBg(c, HanDesignTokens.surfaceControl(light), 12, HanDesignTokens.hairline(light)));
        sheet.getTopArea().addView(searchEt, new LinearLayout.LayoutParams(-1, sheet.px(44)));

        final String[] cats = {"全部", "收藏", "导航", "影音", "比亚迪原车", "工具"};
        final int[] activeCat = {0};
        final TextView[] catBtns = new TextView[cats.length];
        LinearLayout catRow = new LinearLayout(c);
        catRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams crlp = new LinearLayout.LayoutParams(-1, -2);
        crlp.topMargin = sheet.px(10);
        sheet.getTopArea().addView(catRow, crlp);

        final Runnable[] renderRef = new Runnable[1];
        for (int i = 0; i < cats.length; i++) {
            final int idx = i;
            TextView b = HanModalSheet.pill(c, cats[i], 0, 0, 12.5f);
            b.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    if (activeCat[0] == idx) return;
                    activeCat[0] = idx;
                    renderRef[0].run();
                    sheet.getScrollView().scrollTo(0, 0);
                    HanMotion.animateContentSwitch(sheet.getBody());
                }
            });
            catBtns[i] = b;
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(0, sheet.px(44), 1f);
            if (i > 0) blp.leftMargin = sheet.px(6);
            catRow.addView(b, blp);
        }

        final Runnable render = new Runnable() {
            public void run() {
                for (int i = 0; i < catBtns.length; i++) {
                    boolean sel = i == activeCat[0];
                    catBtns[i].setBackground(HanModalSheet.roundBg(c,
                        sel ? HanDesignTokens.ACCENT_PRIMARY : HanDesignTokens.surfaceControl(light), 12, 0));
                    catBtns[i].setTextColor(sel ? 0xFFFFFFFF : HanDesignTokens.textSecondary(light));
                }
                sheet.getBody().removeAllViews();
                String kw = searchEt.getText().toString().trim().toLowerCase(Locale.US);
                List<ResolveInfo> filtered = new ArrayList<ResolveInfo>();
                for (int i = 0; i < allApps.size(); i++) {
                    ResolveInfo ri = allApps.get(i);
                    String label = String.valueOf(ri.loadLabel(pm));
                    String pkg = ri.activityInfo.packageName;
                    if (kw.length() > 0 && !label.toLowerCase(Locale.US).contains(kw) && !pkg.toLowerCase(Locale.US).contains(kw)) {
                        continue;
                    }
                    if (!matchesCategory(c, activeCat[0], pkg, label)) continue;
                    filtered.add(ri);
                }
                if (filtered.isEmpty()) {
                    LinearLayout empty = sheet.sectionCard(
                        activeCat[0] == 1 && kw.length() == 0 ? "还没有收藏的应用" : "未找到匹配的应用");
                    addInfoText(c, empty, activeCat[0] == 1 && kw.length() == 0
                        ? "长按任意应用图标即可收藏置顶，一键出现在座舱快捷应用卡片中。"
                        : "可以尝试清空搜索词，或切换到「全部」分类查看已安装的本机应用。", light, sheet.px(6));
                    LinearLayout er = new LinearLayout(c);
                    if (kw.length() > 0) {
                        addNavChip(c, er, "清空搜索关键词", 0, sheet.px(44), light, new View.OnClickListener() {
                            public void onClick(View v) { searchEt.setText(""); }
                        });
                    }
                    if (activeCat[0] != 0) {
                        addToggleBtn(c, er, "查看全部应用", true, light, sheet.px(44), kw.length() > 0 ? sheet.px(8) : 0, new View.OnClickListener() {
                            public void onClick(View v) {
                                activeCat[0] = 0;
                                if (searchEt.getText().length() > 0) searchEt.setText("");
                                renderRef[0].run();
                                HanMotion.animateContentSwitch(sheet.getBody());
                            }
                        });
                    }
                    if (er.getChildCount() > 0) {
                        LinearLayout.LayoutParams erlp = new LinearLayout.LayoutParams(-1, -2);
                        erlp.topMargin = sheet.px(12);
                        empty.addView(er, erlp);
                    }
                    sheet.addSection(empty, 8);
                    return;
                }
                int cols = sheet.isLandscape() ? 5 : 3;
                for (int i = 0; i < filtered.size(); i += cols) {
                    LinearLayout row = new LinearLayout(c);
                    row.setOrientation(LinearLayout.HORIZONTAL);
                    for (int j = 0; j < cols; j++) {
                        int idx = i + j;
                        if (idx >= filtered.size()) {
                            row.addView(new View(c), new LinearLayout.LayoutParams(0, 1, 1f));
                            continue;
                        }
                        final ResolveInfo ri = filtered.get(idx);
                        final String pkg = ri.activityInfo.packageName;
                        final String label = String.valueOf(ri.loadLabel(pm));
                        LinearLayout cell = new LinearLayout(c);
                        cell.setOrientation(LinearLayout.VERTICAL);
                        cell.setGravity(Gravity.CENTER_HORIZONTAL);
                        cell.setPadding(sheet.px(8), sheet.px(12), sheet.px(8), sheet.px(12));
                        cell.setBackground(HanModalSheet.roundBg(c, HanDesignTokens.surfaceCard(light), 14, 0));

                        ImageView iv = new ImageView(c);
                        try {
                            Drawable ic = ri.loadIcon(pm);
                            iv.setImageDrawable(ic);
                        } catch (Throwable ignored) { }
                        cell.addView(iv, new LinearLayout.LayoutParams(sheet.px(46), sheet.px(46)));

                        TextView tv = HanModalSheet.tv(c, label, 12f, HanDesignTokens.textPrimary(light), false);
                        tv.setSingleLine(true);
                        tv.setEllipsize(TextUtils.TruncateAt.END);
                        tv.setGravity(Gravity.CENTER);
                        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(-1, -2);
                        tlp.topMargin = sheet.px(7);
                        cell.addView(tv, tlp);

                        if (HanAppWindowPolicy.shouldLaunchInPortraitFloat(c, pkg)) {
                            TextView fTag = HanModalSheet.tv(c, "浮窗", 9.5f,
                                light ? 0xFF0E5A9E : 0xFF7DD3FC, true);
                            fTag.setGravity(Gravity.CENTER);
                            fTag.setPadding(sheet.px(6), sheet.px(1), sheet.px(6), sheet.px(1));
                            fTag.setBackground(HanModalSheet.roundBg(c,
                                light ? 0x1A0F4C81 : 0x2638BDF8, 8, 0));
                            LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(-2, -2);
                            flp.topMargin = sheet.px(3);
                            cell.addView(fTag, flp);
                        }

                        cell.setOnClickListener(new View.OnClickListener() {
                            public void onClick(View v) {
                                sheet.dismiss();
                                if (!HanAppLauncher.launchPackage(c, pkg)) {
                                    toast(c, "无法启动 " + label);
                                }
                            }
                        });
                        cell.setOnLongClickListener(new View.OnLongClickListener() {
                            public boolean onLongClick(View v) {
                                openAppActionMenu(c, light, pkg, label, renderRef[0]);
                                return true;
                            }
                        });
                        HanMotion.attachPressFeedback(cell, HanMotion.PRESS_SCALE_CARD);
                        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, -1, 1f);
                        if (j > 0) clp.leftMargin = sheet.px(10);
                        row.addView(cell, clp);
                    }
                    LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(-1, -2);
                    if (i > 0) rlp.topMargin = sheet.px(10);
                    sheet.getBody().addView(row, rlp);
                }
            }
        };
        renderRef[0] = render;
        searchEt.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            public void onTextChanged(CharSequence s, int start, int before, int count) { render.run(); }
            public void afterTextChanged(Editable s) { }
        });
        render.run();
        sheet.show();
    }

    private static boolean matchesCategory(Context c, int catIdx, String pkg, String label) {
        if (catIdx == 0) return true;
        if (catIdx == 1) return HanThemeWorkshop.isFavoriteApp(c, pkg);
        String p = pkg.toLowerCase(Locale.US);
        String l = label.toLowerCase(Locale.US);
        if (catIdx == 2) return p.contains("map") || p.contains("navi") || p.contains("amap") || l.contains("地图") || l.contains("导航");
        if (catIdx == 3) return p.contains("music") || p.contains("video") || p.contains("luna") || p.contains("qq") || p.contains("kuwo") || p.contains("kugou") || p.contains("bilibili") || l.contains("音乐") || l.contains("视频") || l.contains("电台") || l.contains("收音");
        if (catIdx == 4) return p.startsWith("com.byd.") || l.contains("迪") || l.contains("全景") || l.contains("记录仪");
        return !matchesCategory(c, 2, pkg, label) && !matchesCategory(c, 3, pkg, label) && !matchesCategory(c, 4, pkg, label);
    }

    private static void openAppActionMenu(final Context c, boolean light, final String pkg, final String label, final Runnable onFavChanged) {
        final boolean isFav = HanThemeWorkshop.isFavoriteApp(c, pkg);
        final boolean hasCluster = BydClusterHudBridge.detectClusterDisplay(c) != null;
        final int curMode = HanAppWindowPolicy.getAppOverride(c, pkg);
        final String modeLabel = curMode == HanAppWindowPolicy.OVERRIDE_FORCE_FLOAT
            ? "启动模式：始终浮窗（点此改为始终全屏）"
            : curMode == HanAppWindowPolicy.OVERRIDE_FORCE_FULL
                ? "启动模式：始终全屏（点此恢复自动识别）"
                : "启动模式：自动识别（点此设为始终浮窗）";
        final HanModalSheet sheet = new HanModalSheet(c, label, pkg, light, 0.50f, 0.72f);
        HanDockIcons.IconKind[] icons = {
            HanDockIcons.IconKind.SPLIT_SCREEN,
            HanDockIcons.IconKind.APPS,
            HanDockIcons.IconKind.SLIDERS,
            HanDockIcons.IconKind.STAR,
            HanDockIcons.IconKind.SPLIT_SCREEN,
            HanDockIcons.IconKind.SPLIT_SCREEN,
            HanDockIcons.IconKind.RADAR,
            HanDockIcons.IconKind.SETTINGS
        };
        String[] items = {
            "小窗浮窗打开（9:16 不旋屏）",
            "全屏直接打开应用",
            modeLabel,
            isFav ? "取消收藏置顶" : "收藏置顶到快捷卡片",
            "分屏启动（左 1/3 · 与汉Space 共存）",
            "分屏启动（右 2/3 · 主屏交互）",
            "投射到仪表盘",
            "查看系统应用信息"
        };
        int added = 0;
        for (int i = 0; i < items.length; i++) {
            if (i == 6 && !hasCluster) continue;
            final int w = i;
            LinearLayout row = HanModalSheet.iconPill(c, icons[i], items[i],
                HanDesignTokens.surfaceCard(light), HanDesignTokens.textPrimary(light), HanDesignTokens.hairline(light), 13.5f);
            row.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            row.setMinimumHeight(sheet.px(48));
            row.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    sheet.dismiss();
                    if (w == 0) {
                        HanAppLauncher.launchPackageInFloat(c, pkg);
                    } else if (w == 1) {
                        HanAppLauncher.launchPackageFullscreen(c, pkg);
                    } else if (w == 2) {
                        int nextMode = curMode == HanAppWindowPolicy.OVERRIDE_AUTO
                            ? HanAppWindowPolicy.OVERRIDE_FORCE_FLOAT
                            : (curMode == HanAppWindowPolicy.OVERRIDE_FORCE_FLOAT
                                ? HanAppWindowPolicy.OVERRIDE_FORCE_FULL
                                : HanAppWindowPolicy.OVERRIDE_AUTO);
                        HanAppWindowPolicy.setAppOverride(c, pkg, nextMode);
                        toast(c, nextMode == HanAppWindowPolicy.OVERRIDE_FORCE_FLOAT
                            ? (label + " 已设为始终浮窗启动")
                            : nextMode == HanAppWindowPolicy.OVERRIDE_FORCE_FULL
                                ? (label + " 已设为始终全屏启动")
                                : (label + " 已恢复自动识别"));
                        if (onFavChanged != null) onFavChanged.run();
                    } else if (w == 3) {
                        boolean nowFav = HanThemeWorkshop.toggleFavoriteApp(c, pkg);
                        toast(c, nowFav ? ("已收藏置顶：" + label) : ("已取消收藏：" + label));
                        if (onFavChanged != null) onFavChanged.run();
                    } else if (w == 4) {
                        BydCarActions.launchSplitScreenPair(c, pkg, c.getPackageName());
                    } else if (w == 5) {
                        BydCarActions.launchSplitScreenPair(c, c.getPackageName(), pkg);
                    } else if (w == 6) {
                        toast(c, BydClusterHudBridge.projectAppToCluster(c, pkg).message);
                    } else {
                        try {
                            c.startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + pkg)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                        } catch (Throwable ignored) { }
                    }
                }
            });
            sheet.addSection(row, added == 0 ? 0 : 8);
            added++;
        }
        sheet.show();
    }

    // ───────────────────────── 5. 6-Section Settings Hub (Landscape Left Rail / Portrait Tabs) ─────────────────────────

    private static String appVersionBadge(Context c) {
        try {
            android.content.pm.PackageInfo pi = c.getPackageManager().getPackageInfo(c.getPackageName(), 0);
            if (pi != null && pi.versionName != null && pi.versionName.length() > 0) {
                return "v" + pi.versionName + " (" + pi.versionCode + ")";
            }
        } catch (Throwable ignored) { }
        return "SemVer 2.0";
    }

    public static void openSettingsSheet(final Context c, final boolean light, int initialTab, final Actions act) {
        final HanModalSheet sheet = new HanModalSheet(c, "设置中心",
            "2022 比亚迪汉 DM-i 专版 · " + appVersionBadge(c), light, 0.88f, 0.88f);
        final String[] tabNames = {"车控与 Shizuku", "语音与大肥鱼", "导航 · HUD · 盲区", "自动化规则", "外观与悬浮窗", "账本与诊断", "更新与配置备份"};
        final HanDockIcons.IconKind[] tabIcons = {
            HanDockIcons.IconKind.CAR,
            HanDockIcons.IconKind.MIC,
            HanDockIcons.IconKind.RADAR,
            HanDockIcons.IconKind.BOLT,
            HanDockIcons.IconKind.PALETTE,
            HanDockIcons.IconKind.SHIELD,
            HanDockIcons.IconKind.LOCK
        };
        final int[] curTab = {Math.max(0, Math.min(tabNames.length - 1, initialTab))};
        final int[] scrollGen = {0};
        final boolean useRail = sheet.isLandscape();
        final LinearLayout[] navCells = new LinearLayout[tabNames.length];
        final View[] navBars = new View[tabNames.length];
        final HanDockIcons.IconView[] navIcons = new HanDockIcons.IconView[tabNames.length];
        final TextView[] navTexts = new TextView[tabNames.length];
        final Runnable[] switchTabRef = new Runnable[1];
        final Runnable[] refreshSameTabRef = new Runnable[1];

        if (useRail) {
            LinearLayout rail = sheet.enableLeftRail(198);
            for (int i = 0; i < tabNames.length; i++) {
                final int idx = i;
                LinearLayout item = new LinearLayout(c);
                item.setOrientation(LinearLayout.HORIZONTAL);
                item.setGravity(Gravity.CENTER_VERTICAL);
                item.setPadding(sheet.px(6), 0, sheet.px(12), 0);

                View bar = new View(c);
                LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(sheet.px(3.5f), sheet.px(22));
                blp.rightMargin = sheet.px(9);
                item.addView(bar, blp);

                HanDockIcons.IconView iv = new HanDockIcons.IconView(c, tabIcons[i], HanDesignTokens.textSecondary(light));
                iv.setStrokeDp(1.75f);
                item.addView(iv, new LinearLayout.LayoutParams(sheet.px(18), sheet.px(18)));
                TextView tv = HanModalSheet.tv(c, tabNames[i], 13f, HanDesignTokens.textSecondary(light), true);
                tv.setSingleLine(true);
                tv.setEllipsize(TextUtils.TruncateAt.END);
                LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, -2, 1f);
                tlp.leftMargin = sheet.px(10);
                item.addView(tv, tlp);
                item.setOnClickListener(new View.OnClickListener() {
                    public void onClick(View v) {
                        if (curTab[0] == idx) return;
                        curTab[0] = idx;
                        switchTabRef[0].run();
                    }
                });
                HanMotion.attachPressFeedback(item);
                navCells[i] = item;
                navBars[i] = bar;
                navIcons[i] = iv;
                navTexts[i] = tv;
                LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(-1, sheet.px(48));
                if (i > 0) ilp.topMargin = sheet.px(6);
                rail.addView(item, ilp);
            }
        } else {
            HorizontalScrollView hsv = new HorizontalScrollView(c);
            hsv.setHorizontalScrollBarEnabled(false);
            LinearLayout tabRow = new LinearLayout(c);
            tabRow.setOrientation(LinearLayout.HORIZONTAL);
            for (int i = 0; i < tabNames.length; i++) {
                final int idx = i;
                LinearLayout item = new LinearLayout(c);
                item.setOrientation(LinearLayout.HORIZONTAL);
                item.setGravity(Gravity.CENTER);
                item.setPadding(sheet.px(12), 0, sheet.px(12), 0);
                HanDockIcons.IconView iv = new HanDockIcons.IconView(c, tabIcons[i], HanDesignTokens.textSecondary(light));
                iv.setStrokeDp(1.7f);
                item.addView(iv, new LinearLayout.LayoutParams(sheet.px(15), sheet.px(15)));
                TextView tv = HanModalSheet.tv(c, tabNames[i], 12f, HanDesignTokens.textSecondary(light), true);
                tv.setSingleLine(true);
                LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(-2, -2);
                tlp.leftMargin = sheet.px(6);
                item.addView(tv, tlp);
                item.setOnClickListener(new View.OnClickListener() {
                    public void onClick(View v) {
                        if (curTab[0] == idx) return;
                        curTab[0] = idx;
                        switchTabRef[0].run();
                    }
                });
                HanMotion.attachPressFeedback(item);
                navCells[i] = item;
                navIcons[i] = iv;
                navTexts[i] = tv;
                LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(-2, sheet.px(44));
                if (i > 0) ilp.leftMargin = sheet.px(6);
                tabRow.addView(item, ilp);
            }
            hsv.addView(tabRow);
            sheet.getTopArea().addView(hsv, new LinearLayout.LayoutParams(-1, -2));
        }

        final Runnable buildBody = new Runnable() {
            public void run() {
                for (int i = 0; i < navCells.length; i++) {
                    boolean sel = i == curTab[0];
                    HanUiControls.styleRailNavItem(c, navCells[i], navBars[i], navIcons[i], navTexts[i], sel, light, useRail);
                }
                sheet.getBody().removeAllViews();
                int t = curTab[0];
                if (t == 0) buildShizukuTab(c, sheet, light, act, curTab, refreshSameTabRef[0]);
                else if (t == 1) buildVoiceTab(c, sheet, light, act, refreshSameTabRef[0]);
                else if (t == 2) buildHudBlindSpotTab(c, sheet, light, act, refreshSameTabRef[0]);
                else if (t == 3) buildAutomationTab(c, sheet, light, act, refreshSameTabRef[0]);
                else if (t == 4) buildUiCapsuleTab(c, sheet, light, act, refreshSameTabRef[0]);
                else if (t == 5) buildLedgerDiagTab(c, sheet, light, act, refreshSameTabRef[0]);
                else buildOtaAndVaultTab(c, sheet, light, act, refreshSameTabRef[0]);
            }
        };
        refreshSameTabRef[0] = new Runnable() {
            public void run() {
                final int gen = ++scrollGen[0];
                final int tabAtRefresh = curTab[0];
                final int savedY = sheet.getScrollView().getScrollY();
                buildBody.run();
                sheet.getScrollView().post(new Runnable() {
                    public void run() {
                        if (sheet.isShowing() && !sheet.isDismissing() && gen == scrollGen[0] && tabAtRefresh == curTab[0]) {
                            sheet.getScrollView().scrollTo(0, savedY);
                        }
                    }
                });
            }
        };
        switchTabRef[0] = new Runnable() {
            public void run() {
                scrollGen[0]++;
                buildBody.run();
                sheet.getScrollView().scrollTo(0, 0);
                HanMotion.animateContentSwitch(sheet.getBody());
            }
        };
        buildBody.run();
        sheet.show();
    }

    private static void buildShizukuTab(final Context c, final HanModalSheet sheet, final boolean light, final Actions act, final int[] curTab, final Runnable refresh) {
        LinearLayout stCard = sheet.sectionCard("实车控车与 Shizuku 状态");
        boolean installed = BydShizukuBridge.isInstalled(c);
        boolean binderAlive = installed && BydShizukuBridge.isBinderAlive();
        boolean ready = BydShizukuBridge.isReady(c);
        boolean autoOk = BydAutoServiceClient.isConnected();
        boolean wss = BydAdbKeeper.hasWriteSecureSettings(c);
        String msg = "Shizuku 服务：" + BydShizukuBridge.describeStatus(c)
            + "\n实车控车通道：" + (autoOk ? "已直连（空调 / 座椅 / 车窗 / HUD / 诊断可用）" : "待连接（完成授权后自动连接）")
            + "\n系统设置权限：" + (wss ? "已获得（启动时尝试自动恢复连接）" : "尚未授予（建议授权以减少重复设置）");
        addInfoText(c, stCard, msg, light, sheet.px(8));

        String smartCtaLabel = autoOk ? "已连接 · 刷新状态"
            : ready ? "立即连接实车控车"
            : binderAlive ? "一键授权 Shizuku"
            : installed ? "前往启动 Shizuku"
            : "查看车控连接向导";

        LinearLayout btnRow = new LinearLayout(c);
        addToggleBtn(c, btnRow, smartCtaLabel, true, light, sheet.px(46), 0, new View.OnClickListener() {
            public void onClick(View v) {
                // Re-read live connection state at click time (never rely on stale render-time flags)
                boolean nowInstalled = BydShizukuBridge.isInstalled(c);
                boolean nowAlive = nowInstalled && BydShizukuBridge.isBinderAlive();
                boolean nowReady = BydShizukuBridge.isReady(c);
                boolean nowAutoOk = BydAutoServiceClient.isConnected();
                if (nowAutoOk) {
                    sheet.showInlineFeedback("实车控车已连接，正在刷新状态…", true);
                    if (act != null) act.onRefreshTelemetry();
                    if (refresh != null && sheet.isShowing() && curTab[0] == 0) refresh.run();
                    return;
                }
                if (!nowInstalled) {
                    sheet.dismissImmediate();
                    if (act != null) act.onOpenSetupWizard();
                    return;
                }
                if (!nowAlive) {
                    sheet.showInlineFeedback("请在 Shizuku 中点击启动后返回本页", false);
                    BydCarActions.openShizukuApp(c);
                    return;
                }
                if (nowReady) {
                    sheet.showInlineFeedback("正在连接实车控车通道…", true);
                    new Thread(new Runnable() {
                        public void run() {
                            final boolean ok = BydAutoServiceClient.ensureConnected(c);
                            sheet.getBody().post(new Runnable() {
                                public void run() {
                                    if (!sheet.isShowing() || sheet.isDismissing()) return;
                                    sheet.showInlineFeedback(ok ? "实车控车通道已连接" : "未检测到比亚迪车机服务，可开启演示模式预览", ok);
                                    if (act != null) act.onRefreshTelemetry();
                                    if (refresh != null && curTab[0] == 0) refresh.run();
                                }
                            });
                        }
                    }).start();
                    return;
                }
                BydShizukuBridge.requestPermission(new BydShizukuBridge.PermissionCallback() {
                    public void onResult(boolean granted) {
                        if (!sheet.isShowing() || sheet.isDismissing()) return;
                        if (!granted) { sheet.showInlineFeedback("Shizuku 授权未通过", false); return; }
                        sheet.showInlineFeedback("正在批量授权并连接实车控车…", true);
                        BydShizukuBridge.grantAllAndPersistViaShizuku(c, new BydShizukuBridge.GrantCallback() {
                            public void onFinished(int ok, int total, String summary) {
                                if (!sheet.isShowing() || sheet.isDismissing()) return;
                                boolean fullOk = total > 0 && ok >= total;
                                String fb = fullOk ? summary
                                    : (ok > 0 ? ("已完成 " + ok + " 项授权，另有 " + (total - ok) + " 项待处理") : summary);
                                sheet.showInlineFeedback(fb, fullOk);
                                new Thread(new Runnable() {
                                    public void run() {
                                        BydAutoServiceClient.ensureConnected(c);
                                        HanConfigVault.VaultResult vr = HanConfigVault.restoreIfNeeded(c);
                                        if (vr != null && vr.ok && vr.restored) {
                                            DshGoMemoryClient.reloadLocalStore(c);
                                            DshGoService.reloadConfig(c);
                                        }
                                    }
                                }).start();
                                if (act != null) act.onRefreshTelemetry();
                                if (refresh != null && curTab[0] == 0) refresh.run();
                            }
                        });
                    }
                });
            }
        });
        addNavChip(c, btnRow, "车机调试开关", sheet.px(8), sheet.px(46), light, new View.OnClickListener() {
            public void onClick(View v) {
                if (!BydCarActions.openAdbSettings(c)) sheet.showInlineFeedback("当前设备未提供车机工程调试入口", false);
            }
        });
        LinearLayout.LayoutParams brlp = new LinearLayout.LayoutParams(-1, -2);
        brlp.topMargin = sheet.px(10);
        stCard.addView(btnRow, brlp);
        sheet.addSection(stCard, 0);

        LinearLayout demoCard = sheet.sectionCard("演示体验与权限向导");
        LinearLayout dRow = new LinearLayout(c);
        boolean demoOn = BydHal.isDemoMode(c);
        addToggleBtn(c, dRow, demoOn ? "演示模式：开（点击切换）" : "开启演示模式（无车体验）", demoOn, light, sheet.px(46), 0, new View.OnClickListener() {
            public void onClick(View v) {
                if (act != null) act.onCycleDemoMode();
                if (refresh != null) refresh.run();
            }
        });
        addNavChip(c, dRow, "权限体检与向导", sheet.px(8), sheet.px(46), light, new View.OnClickListener() {
            public void onClick(View v) {
                sheet.dismissImmediate();
                if (act != null) act.onOpenSetupWizard();
            }
        });
        LinearLayout.LayoutParams drlp = new LinearLayout.LayoutParams(-1, -2);
        drlp.topMargin = sheet.px(10);
        demoCard.addView(dRow, drlp);
        sheet.addSection(demoCard, 12);
    }

    private static String buildVoiceSummaryText(Context c, DshGoProviders.Config cfg) {
        String vm = DshGoProviders.normalizeVoiceMode(cfg.voiceMode);
        String curModeLabel = DshGoVoiceEngine.MODE_REALTIME_WS.equals(vm) ? "实时全双工 (StepAudio 3)"
            : DshGoVoiceEngine.MODE_HYBRID.equals(vm) ? "纯本地语音识别"
            : "自动选择（优先实时）";
        String backendLabel;
        if (cfg.isCarDshGo() || DshGoProviders.MODE_REMOTE.equals(cfg.mode)) {
            backendLabel = cfg.hasConfiguredRemoteHost()
                ? ("车机功能 + DSHGO（" + cfg.resolvedRemoteUrl() + "）")
                : "车机功能 + DSHGO（待填写主机地址）";
        } else if (DshGoProviders.MODE_EMBEDDED.equals(cfg.mode) && cfg.hasApiKey()) {
            backendLabel = cfg.displayName() + " 云端大模型";
        } else {
            backendLabel = "离线快捷车控（免密钥）";
        }
        boolean hasRtKey = DshGoProviders.nonEmpty(cfg.realtimeApiKey);
        String rtLabel;
        if (!hasRtKey) {
            rtLabel = "未配置 · 使用本地/云端识别";
        } else if (DshGoVoiceEngine.MODE_HYBRID.equals(vm)) {
            rtLabel = "已配置（" + findVoiceLabel(cfg.realtimeVoice) + "）· 当前关闭实时语音";
        } else {
            rtLabel = "已配置（" + findVoiceLabel(cfg.realtimeVoice) + "）· 优先实时全双工";
        }
        boolean hasSysAsr = false;
        try {
            hasSysAsr = android.speech.SpeechRecognizer.isRecognitionAvailable(c);
        } catch (Throwable ignored) { }
        String wakeEngineLabel = hasSysAsr
            ? "系统语音 + DiLink VAD 双待命"
            : (DshGoProviders.hasCloudAsrConfig(cfg)
                ? "DiLink 专版 · 本地 VAD + StepAudio 2.5 唤醒待命"
                : "待配置阶跃星辰/云端 Key（DiLink 无系统语音引擎）");
        return "语音模式：" + curModeLabel
            + "\n对话引擎：" + backendLabel
            + "\n实时语音：" + rtLabel + " · 防回声闭麦：" + (cfg.realtimeEchoGuard ? "开" : "关")
            + "\n唤醒待命：" + wakeEngineLabel
            + "\n唤醒词：" + c.getSharedPreferences(DshGoProviders.PREF_FILE, Context.MODE_PRIVATE)
                .getString(DshGoProviders.PREF_WAKE_WORD, DshGoWakeWordMatcher.DEFAULT_WAKE_WORD);
    }

    private static void buildVoiceTab(final Context c, final HanModalSheet sheet, final boolean light, final Actions act, final Runnable refresh) {
        final DshGoProviders.Config cfg = DshGoProviders.loadConfig(c);
        LinearLayout vCard = sheet.sectionCard("语音引擎与大模型配置");
        final TextView summaryTv = addInfoText(c, vCard, buildVoiceSummaryText(c, cfg), light, sheet.px(8));

        final String[] modes = {DshGoVoiceEngine.MODE_AUTO, DshGoVoiceEngine.MODE_REALTIME_WS, DshGoVoiceEngine.MODE_HYBRID};
        final String[] labels = {"自动选择", "实时全双工", "本地识别"};
        int modeIdx = DshGoVoiceEngine.MODE_REALTIME_WS.equals(cfg.voiceMode) ? 1
            : (DshGoVoiceEngine.MODE_HYBRID.equals(cfg.voiceMode) ? 2 : 0);
        HanUiControls.HanSegmentedBar modeSeg = new HanUiControls.HanSegmentedBar(c, labels, null, modeIdx, light, 48);
        modeSeg.setOnSegmentSelectedListener(new HanUiControls.OnSegmentSelectedListener() {
            public void onSegmentSelected(int index) {
                DshGoProviders.Config nc = DshGoProviders.loadConfig(c);
                nc.voiceMode = modes[index];
                DshGoProviders.saveConfig(c, nc);
                HanConfigVault.backupAsync(c);
                summaryTv.setText(buildVoiceSummaryText(c, nc));
                if (act != null) act.onReloadVoiceSettings();
                sheet.showInlineFeedback("语音模式已切至：" + labels[index], true);
            }
        });
        LinearLayout.LayoutParams r1lp = new LinearLayout.LayoutParams(-1, -2);
        r1lp.topMargin = sheet.px(10);
        vCard.addView(modeSeg, r1lp);

        LinearLayout r2 = new LinearLayout(c);
        addNavChip(c, r2, "自定义唤醒词", 0, sheet.px(48), light, new View.OnClickListener() {
            public void onClick(View v) {
                if (act != null) act.onOpenWakeCustomizer();
            }
        });
        addNavChip(c, r2, "大肥鱼形象与皮肤", sheet.px(8), sheet.px(48), light, new View.OnClickListener() {
            public void onClick(View v) {
                if (act != null) act.onOpenAvatarMenu();
            }
        });
        addNavChip(c, r2, "模型与实时语音配置", sheet.px(8), sheet.px(48), light, new View.OnClickListener() {
            public void onClick(View v) {
                openAiApiConfigSheet(c, light, act, refresh);
            }
        });
        LinearLayout.LayoutParams r2lp = new LinearLayout.LayoutParams(-1, -2);
        r2lp.topMargin = sheet.px(10);
        vCard.addView(r2, r2lp);

        LinearLayout r3 = new LinearLayout(c);
        addNavChip(c, r3, "打开大肥鱼完整对话面板", 0, sheet.px(48), light, new View.OnClickListener() {
            public void onClick(View v) {
                sheet.dismissImmediate();
                if (act != null) act.onOpenDshGoPanel();
            }
        });
        LinearLayout.LayoutParams r3lp = new LinearLayout.LayoutParams(-1, -2);
        r3lp.topMargin = sheet.px(8);
        vCard.addView(r3, r3lp);
        sheet.addSection(vCard, 0);

        // ── Wave 9 Module E: Multi-Provider API Balance Monitor & Alert Guard ──
        LinearLayout balCard = sheet.sectionCard("API 账户余额与低余额预警");
        final TextView balInfoTv = addInfoText(c, balCard, formatBalanceCardText(c, DshGoBalanceClient.loadCached(c)), light, sheet.px(6));
        LinearLayout balBtnRow = new LinearLayout(c);
        final boolean[] balRefreshing = {false};
        addToggleBtn(c, balBtnRow, "立即刷新余额", true, light, sheet.px(46), 0, new View.OnClickListener() {
            public void onClick(View v) {
                if (balRefreshing[0]) return;
                balRefreshing[0] = true;
                final Context app = c.getApplicationContext();
                sheet.showInlineFeedback("正在查询云端与 StepAudio 3 账户余额…", true);
                new Thread(new Runnable() {
                    public void run() {
                        final DshGoBalanceClient.BalanceSnapshot bs = DshGoBalanceClient.refreshAll(app, true, 0L);
                        new android.os.Handler(android.os.Looper.getMainLooper()).post(new Runnable() {
                            public void run() {
                                balRefreshing[0] = false;
                                if (!sheet.isShowing() || sheet.isDismissing()) return;
                                if (balInfoTv.getParent() != null) {
                                    balInfoTv.setText(formatBalanceCardText(app, bs));
                                }
                                sheet.showInlineFeedback(bs != null ? bs.formatVoiceSummary() : "余额查询未返回结果", bs != null);
                            }
                        });
                    }
                }, "HanBalanceRefresh").start();
            }
        });
        LinearLayout.LayoutParams bblp = new LinearLayout.LayoutParams(-1, -2);
        bblp.topMargin = sheet.px(8);
        balCard.addView(balBtnRow, bblp);

        TextView thTitle = HanModalSheet.tv(c, "余额预警阈值（低于阈值时 24 小时最多提醒一次，≤¥1 或 402 立即提醒）",
            11.5f, HanDesignTokens.textSecondary(light), true);
        LinearLayout.LayoutParams ttlp = new LinearLayout.LayoutParams(-1, -2);
        ttlp.topMargin = sheet.px(10);
        balCard.addView(thTitle, ttlp);
        final float[] thVals = {0f, 2f, 5f, 10f, 20f};
        final String[] thLabels = {"关闭", "¥2", "¥5", "¥10", "¥20"};
        float curTh = DshGoBalanceClient.getAlertThreshold(c);
        int thIdx = 2;
        for (int i = 0; i < thVals.length; i++) {
            if (Math.abs(curTh - thVals[i]) < 0.25f) { thIdx = i; break; }
        }
        HanUiControls.HanSegmentedBar thSeg = new HanUiControls.HanSegmentedBar(c, thLabels, null, thIdx, light, 44);
        thSeg.setOnSegmentSelectedListener(new HanUiControls.OnSegmentSelectedListener() {
            public void onSegmentSelected(int index) {
                Context app = c.getApplicationContext();
                DshGoBalanceClient.setAlertThreshold(app, thVals[index]);
                DshGoBalanceClient.notifyThresholdChanged(app);
                HanConfigVault.backupAsync(app);
                sheet.showInlineFeedback(thVals[index] <= 0f ? "已关闭低余额主动提醒" : ("已设置低余额阈值：" + thLabels[index]), true);
            }
        });
        LinearLayout.LayoutParams tslp = new LinearLayout.LayoutParams(-1, -2);
        tslp.topMargin = sheet.px(6);
        balCard.addView(thSeg, tslp);

        balCard.addView(HanUiControls.insetDivider(c, light, sheet.px(8)));
        balCard.addView(HanUiControls.settingSwitchRow(c, light,
            "低余额空闲轻语音提醒",
            "仅在非通话空闲时段轻声提醒一次，绝不打断实时对话",
            DshGoBalanceClient.isVoiceAlertEnabled(c),
            new HanUiControls.OnCheckedChangeListener() {
                public void onCheckedChanged(boolean next) {
                    DshGoBalanceClient.setVoiceAlertEnabled(c, next);
                    HanConfigVault.backupAsync(c);
                }
            }));
        balCard.addView(HanUiControls.insetDivider(c, light, sheet.px(4)));
        balCard.addView(HanUiControls.settingSwitchRow(c, light,
            "低余额同步推送到 Webhook",
            "通过已配置的企业微信 / 飞书 / 钉钉 Webhook 同步通知手机",
            DshGoBalanceClient.isWebhookAlertEnabled(c),
            new HanUiControls.OnCheckedChangeListener() {
                public void onCheckedChanged(boolean next) {
                    DshGoBalanceClient.setWebhookAlertEnabled(c, next);
                    HanConfigVault.backupAsync(c);
                }
            }));
        sheet.addSection(balCard, 12);

        // ── Wave 9 Module B: DSH-Go Memory & Proactive Assistant (PA) ──
        SharedPreferences sp = HanPrefs.open(c);
        boolean remoteLink = sp == null || sp.getBoolean(HanPrefs.KEY_DSHGO_MEMORY_PA_LINK, true);
        DshGoLocalMemoryStore memStore = DshGoMemoryClient.getLocalStore(c);
        final int memCount = memStore != null ? memStore.listAll().size() : 0;
        LinearLayout paCard = sheet.sectionCard("DSH-Go 记忆与 PA 主动副驾");
        final TextView memStatusTv = addInfoText(c, paCard,
            "本机离线记忆镜像：" + memCount + " / " + DshGoLocalMemoryStore.MAX_ITEMS + " 条（已自动纳入配置保险箱）"
                + "\n行驶中所有 PA 建议均采用非阻塞顶部轻横幅，点击执行仍严格经过 SafetyGate 安全门控。",
            light, sheet.px(6));
        paCard.addView(HanUiControls.settingSwitchRow(c, light,
            "开启 PA 主动副驾建议",
            "响应上车开机、P↔D 换挡、低电/低续航与远程 DSH-Go 主动建议（30 分钟防打扰冷却）",
            DshGoProactiveHub.isPaEnabled(c),
            new HanUiControls.OnCheckedChangeListener() {
                public void onCheckedChanged(boolean next) {
                    DshGoProactiveHub.setPaEnabled(c, next);
                    HanConfigVault.backupAsync(c);
                    sheet.showInlineFeedback(next ? "已开启 PA 主动副驾" : "已暂停 PA 主动副驾", true);
                }
            }));
        paCard.addView(HanUiControls.insetDivider(c, light, sheet.px(4)));
        paCard.addView(HanUiControls.settingSwitchRow(c, light,
            "PA 建议空闲轻语音播报",
            "仅在空闲且允许播报时轻声提示，语音对话期间自动静音",
            DshGoProactiveHub.isPaVoiceEnabled(c),
            new HanUiControls.OnCheckedChangeListener() {
                public void onCheckedChanged(boolean next) {
                    DshGoProactiveHub.setPaVoiceEnabled(c, next);
                    HanConfigVault.backupAsync(c);
                }
            }));
        paCard.addView(HanUiControls.insetDivider(c, light, sheet.px(4)));
        paCard.addView(HanUiControls.settingSwitchRow(c, light,
            "联动远程 DSH-Go 记忆与 PA 能力",
            "自动探测主机 /dsh-go/v1/capabilities；主机离线或 404 时静默退回本机记忆",
            remoteLink,
            new HanUiControls.OnCheckedChangeListener() {
                public void onCheckedChanged(boolean next) {
                    SharedPreferences.Editor ed = HanPrefs.edit(c);
                    if (ed != null) ed.putBoolean(HanPrefs.KEY_DSHGO_MEMORY_PA_LINK, next).apply();
                    HanConfigVault.backupAsync(c);
                }
            }));
        LinearLayout memRow = new LinearLayout(c);
        addNavChip(c, memRow, "查看已记住内容", 0, sheet.px(44), light, new View.OnClickListener() {
            public void onClick(View v) {
                sheet.showInlineFeedback(DshGoMemoryClient.listMemoriesSummary(c), true);
            }
        });
        final TextView clearMemBtn = HanModalSheet.pill(c, "清空本机记忆",
            HanDesignTokens.accentWash(HanDesignTokens.STATUS_DANGER, light),
            HanDesignTokens.STATUS_DANGER, 12.5f);
        clearMemBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                HanMotion.armOrExecute(clearMemBtn, "再点确认清空",
                    HanDesignTokens.STATUS_DANGER, 0xFFFFFFFF,
                    new Runnable() {
                        public void run() {
                            DshGoLocalMemoryStore st = DshGoMemoryClient.getLocalStore(c);
                            if (st != null) st.clearAll();
                            HanConfigVault.backupAsync(c);
                            memStatusTv.setText("本机离线记忆镜像：0 / " + DshGoLocalMemoryStore.MAX_ITEMS + " 条（已清空）");
                            sheet.showInlineFeedback("已清空本机长期记忆", true);
                        }
                    }, 2800L);
            }
        });
        LinearLayout.LayoutParams cml = new LinearLayout.LayoutParams(0, sheet.px(44), 1f);
        cml.leftMargin = sheet.px(8);
        memRow.addView(clearMemBtn, cml);
        LinearLayout.LayoutParams mrlp = new LinearLayout.LayoutParams(-1, -2);
        mrlp.topMargin = sheet.px(8);
        paCard.addView(memRow, mrlp);
        sheet.addSection(paCard, 12);

        // ── Wave 9 Module D: Customizable System Prompt Supplement (<=1000 chars) ──
        String curCustomPrompt = sp != null ? sp.getString(HanPrefs.KEY_CUSTOM_SYSTEM_PROMPT, "") : "";
        if (curCustomPrompt == null) curCustomPrompt = "";
        LinearLayout promptCard = sheet.sectionCard("自定义系统提示词（人设与习惯补充）");
        addInfoText(c, promptCard,
            "8 条车控安全底线不可覆盖，您的补充内容会自动追加在安全规则之后，并同步加密备份至配置保险箱。",
            light, sheet.px(6));
        final EditText customPromptEt = new EditText(c);
        customPromptEt.setSingleLine(false);
        customPromptEt.setMinLines(3);
        customPromptEt.setMaxLines(6);
        customPromptEt.setGravity(Gravity.TOP | Gravity.START);
        customPromptEt.setHint("例如：请始终称呼我为「舰长」，回复不超过 30 字，偏好空调 23°C 轻风，每周五提醒检查胎压。");
        customPromptEt.setHintTextColor(HanDesignTokens.textMuted(light));
        customPromptEt.setTextColor(HanDesignTokens.textPrimary(light));
        customPromptEt.setFilters(new android.text.InputFilter[] {
            new android.text.InputFilter.LengthFilter(DshGoRuntime.MAX_CUSTOM_PROMPT_CHARS)
        });
        customPromptEt.setText(curCustomPrompt);
        customPromptEt.setPadding(sheet.px(12), sheet.px(10), sheet.px(12), sheet.px(10));
        customPromptEt.setBackground(HanModalSheet.roundBg(c, HanDesignTokens.surfaceControl(light), 12, HanDesignTokens.hairline(light)));
        LinearLayout.LayoutParams cpLp = new LinearLayout.LayoutParams(-1, -2);
        cpLp.topMargin = sheet.px(8);
        promptCard.addView(customPromptEt, cpLp);

        final TextView counterTv = HanModalSheet.tv(c,
            curCustomPrompt.length() + " / " + DshGoRuntime.MAX_CUSTOM_PROMPT_CHARS + " 字",
            11.5f, HanDesignTokens.textMuted(light), false);
        counterTv.setGravity(Gravity.END);
        LinearLayout.LayoutParams cntLp = new LinearLayout.LayoutParams(-1, -2);
        cntLp.topMargin = sheet.px(4);
        promptCard.addView(counterTv, cntLp);
        customPromptEt.addTextChangedListener(new android.text.TextWatcher() {
            public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                int len = s != null ? s.length() : 0;
                counterTv.setText(len + " / " + DshGoRuntime.MAX_CUSTOM_PROMPT_CHARS + " 字");
            }
            public void afterTextChanged(android.text.Editable s) { }
        });

        LinearLayout pBtnRow = new LinearLayout(c);
        addToggleBtn(c, pBtnRow, "保存补充提示词", true, light, sheet.px(46), 0, new View.OnClickListener() {
            public void onClick(View v) {
                String clean = DshGoRuntime.sanitizeCustomSystemPrompt(customPromptEt.getText().toString());
                SharedPreferences.Editor ed = HanPrefs.edit(c);
                if (ed != null) ed.putString(HanPrefs.KEY_CUSTOM_SYSTEM_PROMPT, clean).apply();
                customPromptEt.setText(clean);
                HanConfigVault.backupAsync(c);
                DshGoService.reloadConfig(c);
                sheet.showInlineFeedback(clean.length() > 0 ? "已保存自定义提示词并备份（下轮对话生效）" : "已清空补充提示词，使用默认人设", true);
            }
        });
        final TextView resetPromptBtn = HanModalSheet.pill(c, "恢复默认",
            HanDesignTokens.surfaceControl(light), HanDesignTokens.textPrimary(light), 12.5f);
        resetPromptBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                HanMotion.armOrExecute(resetPromptBtn, "再点确认恢复",
                    HanDesignTokens.STATUS_WARN, 0xFFFFFFFF,
                    new Runnable() {
                        public void run() {
                            customPromptEt.setText("");
                            SharedPreferences.Editor ed = HanPrefs.edit(c);
                            if (ed != null) ed.putString(HanPrefs.KEY_CUSTOM_SYSTEM_PROMPT, "").apply();
                            HanConfigVault.backupAsync(c);
                            DshGoService.reloadConfig(c);
                            sheet.showInlineFeedback("已恢复默认系统提示词", true);
                        }
                    }, 2800L);
            }
        });
        LinearLayout.LayoutParams rpl = new LinearLayout.LayoutParams(0, sheet.px(46), 1f);
        rpl.leftMargin = sheet.px(8);
        pBtnRow.addView(resetPromptBtn, rpl);
        LinearLayout.LayoutParams pbrLp = new LinearLayout.LayoutParams(-1, -2);
        pbrLp.topMargin = sheet.px(8);
        promptCard.addView(pBtnRow, pbrLp);
        sheet.addSection(promptCard, 12);
    }

    private static String formatBalanceCardText(Context c, DshGoBalanceClient.BalanceSnapshot snap) {
        if (snap == null) {
            return "尚未查询过 API 账户余额。点击「立即刷新余额」可读取 DeepSeek / StepAudio 3 / 硅基流动 / Kimi 官方余额。";
        }
        StringBuilder sb = new StringBuilder();
        if (snap.realtimeAccount != null) {
            sb.append("实时语音 · ").append(snap.realtimeAccount.formatCompact());
        }
        if (snap.textAccount != null) {
            if (sb.length() > 0) sb.append('\n');
            sb.append("文本模型 · ").append(snap.textAccount.formatCompact());
        }
        if (snap.checkedAtMs > 0L) {
            try {
                String t = new java.text.SimpleDateFormat("MM-dd HH:mm", Locale.CHINA).format(new java.util.Date(snap.checkedAtMs));
                sb.append("\n上次查询：").append(t);
            } catch (Throwable ignored) { }
        }
        return sb.toString();
    }

    private static String findVoiceLabel(String voiceId) {
        if (voiceId != null) {
            for (int i = 0; i < DshGoProviders.STEPFUN_VOICES.length; i++) {
                if (DshGoProviders.STEPFUN_VOICES[i][0].equals(voiceId)) return DshGoProviders.STEPFUN_VOICES[i][1];
            }
        }
        return "默认音色";
    }

    /** Pure JVM-testable validator for custom Realtime WebSocket overrides (must be wss:// with host and no userinfo). */
    public static boolean isValidRealtimeWsUrl(String url) {
        if (url == null) return false;
        String u = url.trim();
        if (u.length() == 0) return false;
        try {
            java.net.URI uri = java.net.URI.create(u);
            if (!"wss".equalsIgnoreCase(uri.getScheme())) return false;
            String host = uri.getHost();
            if (host == null || host.trim().length() == 0) return false;
            if (uri.getUserInfo() != null) return false;
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    /**
     * Self-explanatory AI & Voice Configuration Sheet:
     * - Supports unified "车机功能+DSHGO" mode (local car fast-path + remote DSH-Go agent + local MCP bridge),
     *   Cloud LLM mode, and Offline Car Control mode.
     * - Decouples Text/Agent engine (Card A) from Realtime Full-Duplex Voice (Card B) with cabin echo guard toggle.
     * - Isolates Cloud vs DSH-Go credential drafts so keys never leak across destinations.
     */
    private static void openAiApiConfigSheet(final Context c, final boolean light, final Actions act, final Runnable refresh) {
        final HanModalSheet sheet = new HanModalSheet(c, "车机功能 + DSHGO 与语音",
            "车机指令本地直达，复杂任务无缝交给 DSH-Go 主机；实时语音独立配置", light, 0.80f, 0.86f);
        final DshGoProviders.Config cfg = DshGoProviders.loadConfig(c);
        final String initMode = (DshGoProviders.MODE_REMOTE.equals(cfg.mode) || cfg.isCarDshGo())
            ? DshGoProviders.MODE_CAR_DSHGO
            : (cfg.mode != null ? cfg.mode : DshGoProviders.MODE_OFFLINE);
        final String[] selMode = {initMode};
        final String origProv = (cfg.providerId != null && !"dshgo_remote".equals(cfg.providerId))
            ? cfg.providerId : "deepseek";
        final String[] selProv = {origProv};
        final String origCloudKey = cfg.apiKey != null ? cfg.apiKey : "";
        final String[] selVoice = {cfg.realtimeVoice != null && cfg.realtimeVoice.length() > 0
            ? cfg.realtimeVoice : DshGoProviders.DEFAULT_REALTIME_VOICE};
        final boolean[] echoGuard = {cfg.realtimeEchoGuard};
        final boolean customRtInitial = cfg.realtimeWsUrl != null
            && cfg.realtimeWsUrl.trim().length() > 0
            && !DshGoProviders.DEFAULT_REALTIME_URL.equals(cfg.realtimeWsUrl.trim());
        final boolean[] showAdvancedRtUrl = {customRtInitial};

        // Separate Cloud & DSH-Go EditTexts so switching modes NEVER leaks credentials across destinations!
        final EditText cloudBaseEt = styledInput(c, sheet, light, "接口地址（选渠道后自动填，留空用默认）", cfg.baseUrl, false, true);
        final EditText cloudModelEt = styledInput(c, sheet, light, "模型名称（如 deepseek-chat / step-2-mini / qwen-plus）", cfg.model, false, true);
        final EditText cloudKeyEt = styledInput(c, sheet, light, "云端大模型 API Key（sk-...）", cfg.apiKey, true, false);
        final EditText remoteUrlEt = styledInput(c, sheet, light, "DSH-Go 主机地址（如 http://192.168.1.10:8080）", cfg.remoteBaseUrl, false, true);
        final EditText remoteTokenEt = styledInput(c, sheet, light, "DSH-Go 访问令牌 / Token（可选）", cfg.remoteToken, true, false);

        final EditText rtKeyEt = styledInput(c, sheet, light, "阶跃星辰 Key（同时驱动实时语音 + DiLink 语音唤醒）", cfg.realtimeApiKey, true, false);
        final EditText rtUrlEt = styledInput(c, sheet, light, "自定义 wss:// 地址（留空默认连 StepFun）",
            customRtInitial ? cfg.realtimeWsUrl : "", false, true);
        rtUrlEt.setVisibility(customRtInitial ? View.VISIBLE : View.GONE);

        final int[] scrollGen = {0};
        final Runnable[] renderRef = new Runnable[1];
        final Runnable render = new Runnable() {
            public void run() {
                final int gen = ++scrollGen[0];
                final int savedY = sheet.getScrollView().getScrollY();
                sheet.getBody().removeAllViews();

                boolean isCarDshGo = DshGoProviders.MODE_CAR_DSHGO.equals(selMode[0])
                    || DshGoProviders.MODE_REMOTE.equals(selMode[0]);
                boolean isCloud = DshGoProviders.MODE_EMBEDDED.equals(selMode[0]);

                // Card A: Car Control + DSH-Go / Cloud LLM / Offline
                LinearLayout textCard = sheet.sectionCard("对话与智能体引擎");
                addInfoText(c, textCard, "推荐「车机功能+DSHGO」：常用空调/天窗/导航/音乐本地毫秒执行，其余全部交由 DSH-Go 执行。", light, sheet.px(4));

                final String[] mIds = {DshGoProviders.MODE_CAR_DSHGO, DshGoProviders.MODE_EMBEDDED, DshGoProviders.MODE_OFFLINE};
                final String[] mLbls = {"车机功能+DSHGO", "云端模型", "离线车控"};
                int mIdx = isCarDshGo ? 0 : (isCloud ? 1 : 2);
                HanUiControls.HanSegmentedBar modeSeg = new HanUiControls.HanSegmentedBar(c, mLbls, null, mIdx, light, 48);
                modeSeg.setOnSegmentSelectedListener(new HanUiControls.OnSegmentSelectedListener() {
                    public void onSegmentSelected(int index) {
                        String mid = mIds[index];
                        if (mid.equals(selMode[0])) return;
                        selMode[0] = mid;
                        renderRef[0].run();
                        scrollGen[0]++;
                        sheet.getScrollView().scrollTo(0, 0);
                        HanMotion.animateContentSwitch(sheet.getBody());
                    }
                });
                LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(-1, -2);
                mlp.topMargin = sheet.px(10);
                textCard.addView(modeSeg, mlp);

                if (isCarDshGo) {
                    String bridgeHint = DshGoRuntime.resolveLocalBridgeUrl(cfg);
                    String info = "本地已内置 24 项比亚迪汉 DM-i 车控/导航/音乐工具，同时自动将当前车况与本机 MCP 桥接地址"
                        + (bridgeHint.length() > 0 ? ("（" + bridgeHint + "/mcp）") : "（可在桥接设置中开启）")
                        + "同步给 DSH-Go 主机（自动兼容 /api/dsh/v1/prompt 与 /v1/chat/completions）。";
                    addInfoText(c, textCard, info, light, sheet.px(8));
                    attachSingleParent(textCard, remoteUrlEt, sheet.px(48), sheet.px(10));
                    attachSingleParent(textCard, remoteTokenEt, sheet.px(48), sheet.px(8));

                    LinearLayout probeRow = new LinearLayout(c);
                    addNavChip(c, probeRow, "一键测试 DSH-Go 连接", 0, sheet.px(44), light, new View.OnClickListener() {
                        public void onClick(View v) {
                            final String u = remoteUrlEt.getText().toString().trim();
                            final String tk = remoteTokenEt.getText().toString().trim();
                            sheet.showInlineFeedback("正在探测 DSH-Go 主机…", true);
                            new Thread(new Runnable() {
                                public void run() {
                                    final String res = DshGoProviders.testRemoteDshGo(u, tk);
                                    final boolean ok = res != null && (res.startsWith("OK:") || res.startsWith("连接成功"));
                                    new android.os.Handler(android.os.Looper.getMainLooper()).post(new Runnable() {
                                        public void run() {
                                            if (sheet.isShowing()) sheet.showInlineFeedback(res, ok);
                                        }
                                    });
                                }
                            }, "DshGoProbe").start();
                        }
                    });
                    LinearLayout.LayoutParams prLp = new LinearLayout.LayoutParams(-1, -2);
                    prLp.topMargin = sheet.px(8);
                    textCard.addView(probeRow, prLp);
                } else if (isCloud) {
                    List<String[]> cloudPresets = new ArrayList<String[]>();
                    for (int i = 0; i < DshGoProviders.PRESETS.length; i++) {
                        if (!"dshgo_remote".equals(DshGoProviders.PRESETS[i][0])) {
                            cloudPresets.add(DshGoProviders.PRESETS[i]);
                        }
                    }
                    int cols = 3;
                    for (int i = 0; i < cloudPresets.size(); i += cols) {
                        LinearLayout row = new LinearLayout(c);
                        for (int j = 0; j < cols; j++) {
                            int idx = i + j;
                            if (idx >= cloudPresets.size()) {
                                row.addView(new View(c), new LinearLayout.LayoutParams(0, 1, 1f));
                                continue;
                            }
                            final String[] pr = cloudPresets.get(idx);
                            addToggleBtn(c, row, pr[1], pr[0].equals(selProv[0]), light, sheet.px(48), j == 0 ? 0 : sheet.px(6), new View.OnClickListener() {
                                public void onClick(View v) {
                                    if (!pr[0].equals(selProv[0])) {
                                        // P0-02: Never let an old provider's secret follow a new provider destination!
                                        cloudKeyEt.setText(pr[0].equals(origProv) ? origCloudKey : "");
                                        selProv[0] = pr[0];
                                        cloudBaseEt.setText(pr[2] != null ? pr[2] : "");
                                        cloudModelEt.setText(pr[3] != null ? pr[3] : "");
                                        if (pr[3] == null || pr[3].length() == 0) {
                                            cloudModelEt.setHint("请输入该渠道模型名称或接入点 ID");
                                        } else {
                                            cloudModelEt.setHint("模型名称（如 " + pr[3] + "）");
                                        }
                                        renderRef[0].run();
                                    }
                                }
                            });
                        }
                        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(-1, -2);
                        rlp.topMargin = sheet.px(6);
                        textCard.addView(row, rlp);
                    }
                    attachSingleParent(textCard, cloudBaseEt, sheet.px(48), sheet.px(10));
                    attachSingleParent(textCard, cloudModelEt, sheet.px(48), sheet.px(8));
                    attachSingleParent(textCard, cloudKeyEt, sheet.px(48), sheet.px(8));
                } else {
                    addInfoText(c, textCard, "纯离线模式支持空调、座椅、天窗、导航与音乐等常用车控指令，无需网络密钥；下方仍可单独配置实时语音。", light, sheet.px(8));
                }
                sheet.addSection(textCard, 0);

                // Card B: Independent StepAudio 3 Realtime Full-Duplex Voice + DiLink VAD/ASR Wake
                LinearLayout rtCard = sheet.sectionCard("实时语音与唤醒（StepAudio 3 · 独立配置）");
                addInfoText(c, rtCard, "填入阶跃星辰 Key 后，不仅支持 StepAudio 3 全双工实时语音，还会在关闭实时语音时自动启用「本地 VAD + StepAudio 2.5 ASR」支持比亚迪车机「你好大肥鱼」唤醒。", light, sheet.px(4));
                attachSingleParent(rtCard, rtKeyEt, sheet.px(48), sheet.px(10));

                rtCard.addView(HanUiControls.insetDivider(c, light, sheet.px(10)));
                rtCard.addView(HanUiControls.settingSwitchRow(c, light,
                    "车载播报防回声闭麦（推荐）",
                    "AI 说话期间及结束后 850ms 自动静音麦克风，防止车机扬声器外放被重复录入当指令",
                    echoGuard[0], new HanUiControls.OnCheckedChangeListener() {
                        public void onCheckedChanged(boolean next) {
                            echoGuard[0] = next;
                        }
                    }));

                rtCard.addView(HanUiControls.insetDivider(c, light, sheet.px(10)));
                TextView vTitle = HanModalSheet.tv(c, "语音音色", 12.5f, HanDesignTokens.textSecondary(light), true);
                LinearLayout.LayoutParams vtlp = new LinearLayout.LayoutParams(-1, -2);
                vtlp.topMargin = sheet.px(10);
                rtCard.addView(vTitle, vtlp);
                for (int i = 0; i < DshGoProviders.STEPFUN_VOICES.length; i += 2) {
                    LinearLayout row = new LinearLayout(c);
                    for (int j = 0; j < 2 && (i + j) < DshGoProviders.STEPFUN_VOICES.length; j++) {
                        final String[] vr = DshGoProviders.STEPFUN_VOICES[i + j];
                        addToggleBtn(c, row, vr[1], vr[0].equals(selVoice[0]), light, sheet.px(48), j == 0 ? 0 : sheet.px(8), new View.OnClickListener() {
                            public void onClick(View v) { selVoice[0] = vr[0]; renderRef[0].run(); }
                        });
                    }
                    LinearLayout.LayoutParams vlp = new LinearLayout.LayoutParams(-1, -2);
                    vlp.topMargin = sheet.px(6);
                    rtCard.addView(row, vlp);
                }

                rtCard.addView(HanUiControls.insetDivider(c, light, sheet.px(10)));
                rtCard.addView(HanUiControls.settingSwitchRow(c, light,
                    "自定义连接地址（高级）",
                    "默认直连 StepFun 官方实时语音，开启后可替换为兼容 wss:// 地址",
                    showAdvancedRtUrl[0], new HanUiControls.OnCheckedChangeListener() {
                        public void onCheckedChanged(boolean next) {
                            showAdvancedRtUrl[0] = next;
                            rtUrlEt.setVisibility(next ? View.VISIBLE : View.GONE);
                        }
                    }));
                attachSingleParent(rtCard, rtUrlEt, sheet.px(48), sheet.px(6));
                rtUrlEt.setVisibility(showAdvancedRtUrl[0] ? View.VISIBLE : View.GONE);
                sheet.addSection(rtCard, 12);

                TextView save = HanModalSheet.pill(c, "保存配置并加密备份", HanDesignTokens.ACCENT_PRIMARY, 0xFFFFFFFF, 13.5f);
                save.setMinimumHeight(sheet.px(48));
                save.setOnClickListener(new View.OnClickListener() {
                    public void onClick(View v) {
                        String customUrl = showAdvancedRtUrl[0] ? rtUrlEt.getText().toString().trim() : "";
                        if (customUrl.length() > 0 && !isValidRealtimeWsUrl(customUrl)) {
                            HanMotion.shakeError(rtUrlEt);
                            sheet.showInlineFeedback("请输入有效的安全语音地址（wss://...）", false);
                            return;
                        }
                        DshGoProviders.Config nc = DshGoProviders.loadConfig(c);
                        nc.mode = selMode[0];
                        if (DshGoProviders.MODE_EMBEDDED.equals(nc.mode)) {
                            nc.providerId = selProv[0];
                            nc.baseUrl = cloudBaseEt.getText().toString().trim();
                            nc.model = cloudModelEt.getText().toString().trim();
                            nc.apiKey = cloudKeyEt.getText().toString().trim();
                        } else if (DshGoProviders.MODE_CAR_DSHGO.equals(nc.mode) || DshGoProviders.MODE_REMOTE.equals(nc.mode)) {
                            nc.remoteBaseUrl = remoteUrlEt.getText().toString().trim();
                            nc.remoteToken = remoteTokenEt.getText().toString().trim();
                        }
                        nc.realtimeApiKey = rtKeyEt.getText().toString().trim();
                        nc.realtimeWsUrl = customUrl.length() > 0 ? customUrl : DshGoProviders.DEFAULT_REALTIME_URL;
                        nc.realtimeVoice = selVoice[0];
                        nc.realtimeEchoGuard = echoGuard[0];
                        DshGoProviders.saveConfig(c, nc);
                        DshGoBalanceClient.clearCache(c);
                        DshGoMemoryClient.invalidateCapabilitiesCache();
                        HanConfigVault.backupAsync(c);
                        DshGoService.reloadConfig(c);
                        if (act != null) act.onReloadVoiceSettings();
                        toast(c, "已保存配置（已加密备份至本机公共目录）");
                        sheet.dismiss();
                        if (refresh != null) refresh.run();
                    }
                });
                sheet.addSection(save, 14);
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

    private static EditText styledInput(Context c, HanModalSheet sheet, boolean light, String hint, String value, boolean secret, boolean uriNoSpellcheck) {
        EditText et = new EditText(c);
        et.setSingleLine(true);
        et.setHint(hint);
        et.setHintTextColor(HanDesignTokens.textMuted(light));
        et.setTextColor(HanDesignTokens.textPrimary(light));
        if (secret) {
            et.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        } else if (uriNoSpellcheck) {
            et.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        }
        if (value != null && value.length() > 0) et.setText(value);
        et.setPadding(sheet.px(12), sheet.px(10), sheet.px(12), sheet.px(10));
        et.setBackground(HanModalSheet.roundBg(c, HanDesignTokens.surfaceControl(light), 12, HanDesignTokens.hairline(light)));
        return et;
    }

    private static void attachSingleParent(LinearLayout parent, View child, int heightPx, int topMarginPx) {
        if (child.getParent() instanceof LinearLayout) {
            ((LinearLayout) child.getParent()).removeView(child);
        }
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, heightPx);
        lp.topMargin = topMarginPx;
        parent.addView(child, lp);
    }

    private static void buildHudBlindSpotTab(final Context c, final HanModalSheet sheet, final boolean light, final Actions act, final Runnable refresh) {
        final boolean hudOn = BydClusterHudBridge.isHudSyncEnabled(c);
        BydClusterHudBridge.DisplayCandidate cd = BydClusterHudBridge.detectClusterDisplay(c);
        LinearLayout hCard = sheet.sectionCard(cd != null ? "原车 W-HUD 抬头显示与仪表盘投射" : "原车 W-HUD 抬头显示");
        hCard.addView(HanUiControls.settingSwitchRow(c, light,
            "W-HUD 导航信息同步",
            cd != null ? ("已检测到仪表投射屏：" + cd.name) : "实时将高德导航转向与车速推送至前风挡 W-HUD",
            hudOn, new HanUiControls.OnCheckedChangeListener() {
                public void onCheckedChanged(boolean next) {
                    BydHal.OpResult r = BydClusterHudBridge.setHudMasterSwitch(c, next);
                    boolean ok = r != null && r.ok;
                    if (ok) {
                        BydClusterHudBridge.setHudSyncEnabled(c, next);
                    } else if (refresh != null) {
                        refresh.run();
                    }
                    sheet.showInlineFeedback(sanitizeVehicleOpMessage(r != null ? r.message : null), ok);
                }
            }));
        LinearLayout hr = new LinearLayout(c);
        addNavChip(c, hr, "P 挡测试 W-HUD", 0, sheet.px(48), light, new View.OnClickListener() {
            public void onClick(View v) {
                BydHal.OpResult r = BydClusterHudBridge.testHudInPark(c, BydHal.readSnapshot(c));
                sheet.showInlineFeedback(sanitizeVehicleOpMessage(r != null ? r.message : null), r != null && r.ok);
            }
        });
        if (cd != null) {
            addNavChip(c, hr, "投射高德到仪表", sheet.px(8), sheet.px(48), light, new View.OnClickListener() {
                public void onClick(View v) {
                    BydHal.OpResult r = BydClusterHudBridge.projectAppToCluster(c, "com.autonavi.amapauto");
                    sheet.showInlineFeedback(sanitizeVehicleOpMessage(r != null ? r.message : null), r != null && r.ok);
                }
            });
        }
        LinearLayout.LayoutParams hrlp = new LinearLayout.LayoutParams(-1, -2);
        hrlp.topMargin = sheet.px(8);
        hCard.addView(hr, hrlp);
        sheet.addSection(hCard, 0);

        final boolean bsOn = BydBlindSpotController.isEnabled(c);
        final boolean bsAvm = BydBlindSpotController.isAutoAvmEnabled(c);
        LinearLayout bCard = sheet.sectionCard("转向盲区辅助");
        bCard.addView(HanUiControls.settingSwitchRow(c, light,
            "转向灯盲区提示卡", "拨动左右转向灯时在屏幕边缘浮现提示卡",
            bsOn, new HanUiControls.OnCheckedChangeListener() {
                public void onCheckedChanged(boolean next) {
                    BydBlindSpotController.setEnabled(c, next);
                    sheet.showInlineFeedback(next ? "已开启转向盲区提示" : "已关闭转向盲区提示", true);
                }
            }));
        bCard.addView(HanUiControls.insetDivider(c, light, sheet.px(4)));
        bCard.addView(HanUiControls.settingSwitchRow(c, light,
            "转向时自动显示侧视画面", "变道与转弯时自动触发原车全景侧视画面",
            bsAvm, new HanUiControls.OnCheckedChangeListener() {
                public void onCheckedChanged(boolean next) {
                    BydBlindSpotController.setAutoAvmEnabled(c, next);
                    sheet.showInlineFeedback(next ? "打转向灯时将自动唤起 360 侧视" : "已关闭自动唤起 360 侧视", true);
                }
            }));
        LinearLayout pr = new LinearLayout(c);
        addNavChip(c, pr, "预览左转向卡片", 0, sheet.px(48), light, new View.OnClickListener() {
            public void onClick(View v) { BydBlindSpotController.preview(c, BydBlindSpotController.SIDE_LEFT); }
        });
        addNavChip(c, pr, "预览右转向卡片", sheet.px(8), sheet.px(48), light, new View.OnClickListener() {
            public void onClick(View v) { BydBlindSpotController.preview(c, BydBlindSpotController.SIDE_RIGHT); }
        });
        LinearLayout.LayoutParams prlp = new LinearLayout.LayoutParams(-1, -2);
        prlp.topMargin = sheet.px(8);
        bCard.addView(pr, prlp);
        sheet.addSection(bCard, 12);
    }

    private static void buildAutomationTab(final Context c, final HanModalSheet sheet, final boolean light, final Actions act, final Runnable refresh) {
        final BydAutomationEngine eng = BydAutomationEngine.getInstance(c);
        final boolean volPause = BydAutomationEngine.isVolumeKnobPauseEnabled(c);

        LinearLayout topCard = sheet.sectionCard("智能场景自动化（行驶时限制部分操作）");
        topCard.addView(HanUiControls.settingSwitchRow(c, light,
            "静音时暂停播放", "按中控音量滚轮静音时同步暂停音乐，再按恢复播放",
            volPause, new HanUiControls.OnCheckedChangeListener() {
                public void onCheckedChanged(boolean next) {
                    BydAutomationEngine.setVolumeKnobPauseEnabled(c, next);
                    sheet.showInlineFeedback(next ? "已启用音量静音键暂停媒体" : "已关闭音量静音键暂停媒体", true);
                }
            }));
        LinearLayout tr = new LinearLayout(c);
        addIconBtn(c, tr, HanDockIcons.IconKind.PLUS, "新建场景规则", true, light, sheet.px(48), 0, new View.OnClickListener() {
            public void onClick(View v) { openNewRuleSheet(c, light, eng, refresh); }
        });
        LinearLayout.LayoutParams trlp = new LinearLayout.LayoutParams(-1, -2);
        trlp.topMargin = sheet.px(8);
        topCard.addView(tr, trlp);
        sheet.addSection(topCard, 0);

        List<BydAutomationEngine.Rule> rules = eng.getRules();
        for (int i = 0; i < rules.size(); i++) {
            final BydAutomationEngine.Rule r = rules.get(i);
            LinearLayout rc = sheet.sectionCard(null);
            final TextView delBtn = HanModalSheet.pill(c, "删除",
                HanDesignTokens.accentWash(HanDesignTokens.STATUS_DANGER, light),
                HanDesignTokens.STATUS_DANGER, 12.5f);
            rc.addView(HanUiControls.settingSwitchRow(c, light,
                r.name + (r.fireCount > 0 ? " · 已触发 " + r.fireCount + " 次" : ""),
                r.describeSummary(), r.enabled,
                new HanUiControls.OnCheckedChangeListener() {
                    public void onCheckedChanged(boolean next) {
                        HanMotion.disarmButton(delBtn);
                        eng.toggleRule(c, r.id, next);
                        sheet.showInlineFeedback(next ? ("已启用规则：" + r.name) : ("已停用规则：" + r.name), true);
                    }
                }));
            LinearLayout actions = new LinearLayout(c);
            addNavChip(c, actions, "试运行", 0, sheet.px(48), light, new View.OnClickListener() {
                public void onClick(View v) {
                    HanMotion.disarmButton(delBtn);
                    sheet.showInlineFeedback(eng.dryRun(c, r), true);
                    if (act != null) act.onRefreshTelemetry();
                }
            });
            delBtn.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    HanMotion.armOrExecute(delBtn, "再点一次删除",
                        HanDesignTokens.STATUS_DANGER, 0xFFFFFFFF,
                        new Runnable() {
                            public void run() {
                                eng.deleteRule(c, r.id);
                                sheet.showInlineFeedback("已删除规则：" + r.name, true);
                                if (refresh != null) refresh.run();
                            }
                        }, 2800L);
                }
            });
            LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(0, sheet.px(48), 1f);
            dlp.leftMargin = sheet.px(8);
            actions.addView(delBtn, dlp);
            LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(-1, -2);
            alp.topMargin = sheet.px(6);
            rc.addView(actions, alp);
            sheet.addSection(rc, 10);
        }

        List<String> logs = eng.getLogs();
        if (!logs.isEmpty()) {
            LinearLayout lc = sheet.sectionCard("最近触发日志");
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < Math.min(8, logs.size()); i++) {
                if (i > 0) sb.append('\n');
                sb.append(logs.get(i));
            }
            addInfoText(c, lc, sb.toString(), light, sheet.px(8));
            sheet.addSection(lc, 12);
        }
    }

    /** Native HanModalSheet replacing legacy AlertDialog rule creator. */
    private static void openNewRuleSheet(final Context c, final boolean light, final BydAutomationEngine eng, final Runnable refresh) {
        final HanModalSheet sheet = new HanModalSheet(c, "新建自动化规则", "选择触发条件、阈值与执行动作", light, 0.72f, 0.80f);
        final String[] trgs = {
            BydAutomationEngine.TRG_SOC_LT, BydAutomationEngine.TRG_OUT_TEMP_GT,
            BydAutomationEngine.TRG_OUT_TEMP_LT, BydAutomationEngine.TRG_PM25_GT,
            BydAutomationEngine.TRG_SPEED_GT, BydAutomationEngine.TRG_VOLT12_LT
        };
        final String[] trgLabels = {"电量 < (%)", "车外 > (°C)", "车外 < (°C)", "PM2.5 >", "车速 > (km/h)", "12V < (V)"};
        final String[] acts = {
            BydAutomationEngine.ACT_AC_RECIRC_ON, BydAutomationEngine.ACT_AC_ON_22,
            BydAutomationEngine.ACT_SEAT_VENT_HIGH, BydAutomationEngine.ACT_SEAT_HEAT_STEERING,
            BydAutomationEngine.ACT_PURIFIER_ON, BydAutomationEngine.ACT_SUNSHADE_CLOSE,
            BydAutomationEngine.ACT_WINDOWS_VENT, BydAutomationEngine.ACT_SENTRY_DISARM
        };
        final String[] actLabels = new String[acts.length];
        for (int i = 0; i < acts.length; i++) actLabels[i] = BydAutomationEngine.actionLabel(acts[i]);
        final int[] selT = {0}, selA = {0};

        final EditText nameEt = new EditText(c);
        nameEt.setSingleLine(true);
        nameEt.setHint("规则名称，例如：天热开通风（留空自动生成）");
        nameEt.setTextColor(HanDesignTokens.textPrimary(light));
        nameEt.setHintTextColor(HanDesignTokens.textMuted(light));
        nameEt.setPadding(sheet.px(12), sheet.px(10), sheet.px(12), sheet.px(10));
        nameEt.setBackground(HanModalSheet.roundBg(c, HanDesignTokens.surfaceControl(light), 12, HanDesignTokens.hairline(light)));

        final EditText valEt = new EditText(c);
        valEt.setSingleLine(true);
        valEt.setHint("阈值数字，例如：25");
        valEt.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        valEt.setText("25");
        valEt.setTextColor(HanDesignTokens.textPrimary(light));
        valEt.setHintTextColor(HanDesignTokens.textMuted(light));
        valEt.setPadding(sheet.px(12), sheet.px(10), sheet.px(12), sheet.px(10));
        valEt.setBackground(HanModalSheet.roundBg(c, HanDesignTokens.surfaceControl(light), 12, HanDesignTokens.hairline(light)));

        final CheckBox askCb = new CheckBox(c);
        askCb.setText("执行前弹出 15 秒安全确认框");
        askCb.setTextColor(HanDesignTokens.textPrimary(light));

        final Runnable[] renderRef = new Runnable[1];
        final Runnable render = new Runnable() {
            public void run() {
                sheet.getBody().removeAllViews();
                LinearLayout tCard = sheet.sectionCard("1. 触发条件");
                for (int i = 0; i < trgLabels.length; i += 3) {
                    LinearLayout row = new LinearLayout(c);
                    for (int j = 0; j < 3 && (i + j) < trgLabels.length; j++) {
                        final int idx = i + j;
                        addToggleBtn(c, row, trgLabels[idx], selT[0] == idx, light, sheet.px(42), j == 0 ? 0 : sheet.px(6), new View.OnClickListener() {
                            public void onClick(View v) { selT[0] = idx; renderRef[0].run(); }
                        });
                    }
                    LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(-1, -2);
                    rlp.topMargin = sheet.px(8);
                    tCard.addView(row, rlp);
                }
                sheet.addSection(tCard, 0);

                LinearLayout aCard = sheet.sectionCard("2. 执行动作");
                for (int i = 0; i < actLabels.length; i += 2) {
                    LinearLayout row = new LinearLayout(c);
                    for (int j = 0; j < 2 && (i + j) < actLabels.length; j++) {
                        final int idx = i + j;
                        addToggleBtn(c, row, actLabels[idx], selA[0] == idx, light, sheet.px(42), j == 0 ? 0 : sheet.px(6), new View.OnClickListener() {
                            public void onClick(View v) { selA[0] = idx; renderRef[0].run(); }
                        });
                    }
                    LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(-1, -2);
                    rlp.topMargin = sheet.px(8);
                    aCard.addView(row, rlp);
                }
                sheet.addSection(aCard, 12);

                LinearLayout pCard = sheet.sectionCard("3. 名称与阈值");
                if (nameEt.getParent() instanceof LinearLayout) ((LinearLayout) nameEt.getParent()).removeView(nameEt);
                if (valEt.getParent() instanceof LinearLayout) ((LinearLayout) valEt.getParent()).removeView(valEt);
                if (askCb.getParent() instanceof LinearLayout) ((LinearLayout) askCb.getParent()).removeView(askCb);
                LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(-1, sheet.px(44));
                nlp.topMargin = sheet.px(8);
                pCard.addView(nameEt, nlp);
                LinearLayout.LayoutParams vlp = new LinearLayout.LayoutParams(-1, sheet.px(44));
                vlp.topMargin = sheet.px(8);
                pCard.addView(valEt, vlp);
                LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(-1, -2);
                clp.topMargin = sheet.px(8);
                pCard.addView(askCb, clp);
                sheet.addSection(pCard, 12);

                TextView saveBtn = HanModalSheet.pill(c, "保存并启用规则", HanDesignTokens.ACCENT_PRIMARY, 0xFFFFFFFF, 13.5f);
                saveBtn.setMinimumHeight(sheet.px(48));
                saveBtn.setOnClickListener(new View.OnClickListener() {
                    public void onClick(View v) {
                        String nm = nameEt.getText().toString().trim();
                        String vl = valEt.getText().toString().trim();
                        if (nm.length() == 0) nm = trgLabels[selT[0]] + " " + vl + " → " + actLabels[selA[0]];
                        eng.addRule(c, new BydAutomationEngine.Rule(null, nm, true, trgs[selT[0]], vl.length() > 0 ? vl : "20", acts[selA[0]], "", 300, askCb.isChecked()));
                        sheet.dismiss();
                        if (refresh != null) refresh.run();
                    }
                });
                sheet.addSection(saveBtn, 14);
            }
        };
        renderRef[0] = render;
        render.run();
        sheet.show();
    }

    private static void buildUiCapsuleTab(final Context c, final HanModalSheet sheet, final boolean light, final Actions act, final Runnable refresh) {
        final boolean isLiquid = HanLiquidGlass.isLiquidGlass(c);
        final HanUiControls.HanSegmentedBar[] siblingFloatSeg = new HanUiControls.HanSegmentedBar[1];
        LinearLayout glassCard = sheet.sectionCard("玻璃材质");
        HanUiControls.HanSegmentedBar matSeg = new HanUiControls.HanSegmentedBar(
            c, new String[]{"液态玻璃", "磨砂玻璃"}, null,
            isLiquid ? 0 : 1, light, 48);
        matSeg.setOnSegmentSelectedListener(new HanUiControls.OnSegmentSelectedListener() {
            public void onSegmentSelected(int index) {
                boolean next = index == 0;
                if (act != null) act.onGlassMaterialChanged(next);
                else HanLiquidGlass.setLiquidGlass(c, next);
                sheet.refreshGlassSurface();
                if (siblingFloatSeg[0] != null) siblingFloatSeg[0].refreshMaterial();
                sheet.showInlineFeedback("已切换为" + HanLiquidGlass.materialLabel(next), true);
            }
        });
        LinearLayout.LayoutParams matLp = new LinearLayout.LayoutParams(-1, -2);
        matLp.topMargin = sheet.px(10);
        glassCard.addView(matSeg, matLp);

        if (Build.VERSION.SDK_INT >= 31) {
            final boolean compatBlur = HanThemeWorkshop.isCompatSnapshotBlurEnabled(c);
            glassCard.addView(HanUiControls.insetDivider(c, light, sheet.px(10)));
            glassCard.addView(HanUiControls.settingSwitchRow(c, light,
                "背景模糊兼容模式",
                "背景出现闪烁或模糊异常时开启 · 当前：" + HanThemeWorkshop.blurEngineStatusLabel(c),
                compatBlur, new HanUiControls.OnCheckedChangeListener() {
                    public void onCheckedChanged(boolean next) {
                        if (act != null) act.onToggleCompatSnapshotBlur(next);
                        else HanThemeWorkshop.setCompatSnapshotBlurEnabled(c, next);
                        sheet.showInlineFeedback(next ? "已开启背景模糊兼容模式" : "已恢复硬件实时模糊", true);
                        if (refresh != null) refresh.run();
                    }
                }));
        } else {
            addInfoText(c, glassCard, "液态玻璃带边缘高光与柔和折光，磨砂玻璃更沉稳柔和。切换后立即生效；背景模糊已自动适配（"
                + HanThemeWorkshop.blurEngineStatusLabel(c) + "）。", light, sheet.px(8));
        }
        sheet.addSection(glassCard, 0);

        final boolean capOn = HanFloatingCapsuleService.isEnabled(c);
        final String curFloatMode = HanFloatingCapsuleService.getDisplayMode(c);
        LinearLayout cCard = sheet.sectionCard("全局悬浮窗（倒车时自动隐藏）");
        cCard.addView(HanUiControls.settingSwitchRow(c, light,
            "切换到其他应用时显示悬浮窗",
            "在原生高德、视频或其他应用上自动浮现，长按悬浮窗可随时切换形态",
            capOn, new HanUiControls.OnCheckedChangeListener() {
                public void onCheckedChanged(boolean next) {
                    if (next && !HanFloatingCapsuleService.canDrawOverlay(c)) {
                        sheet.showInlineFeedback("请先在系统设置中开启悬浮窗权限", false);
                        if (Build.VERSION.SDK_INT >= 23) {
                            try {
                                c.startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + c.getPackageName())).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                            } catch (Throwable ignored) { }
                        }
                        if (refresh != null) refresh.run();
                        return;
                    }
                    HanFloatingCapsuleService.setEnabled(c, next);
                    sheet.showInlineFeedback(next ? "已启用全局悬浮窗" : "已关闭全局悬浮窗", true);
                    if (act != null) act.onRefreshTelemetry();
                }
            }));

        final String[] fModes = {
            HanFloatingCapsuleService.MODE_CAPSULE,
            HanFloatingCapsuleService.MODE_LYRICS_BAR,
            HanFloatingCapsuleService.MODE_ASSISTIVE_BALL
        };
        final HanDockIcons.IconKind[] fIcons = {
            HanDockIcons.IconKind.CAR,
            HanDockIcons.IconKind.LYRICS,
            HanDockIcons.IconKind.FLOAT_BALL
        };
        final String[] fLabels = {"车况+歌词胶囊", "悬浮歌词条", "全局小白点"};
        int fIdx = HanFloatingCapsuleService.MODE_LYRICS_BAR.equals(curFloatMode) ? 1
            : (HanFloatingCapsuleService.MODE_ASSISTIVE_BALL.equals(curFloatMode) ? 2 : 0);
        HanUiControls.HanSegmentedBar floatSeg = new HanUiControls.HanSegmentedBar(c, fLabels, fIcons, fIdx, light, 48);
        siblingFloatSeg[0] = floatSeg;
        floatSeg.setOnSegmentSelectedListener(new HanUiControls.OnSegmentSelectedListener() {
            public void onSegmentSelected(int index) {
                String fm = fModes[index];
                HanFloatingCapsuleService.setDisplayMode(c, fm);
                sheet.showInlineFeedback("悬浮形态已切至：" + HanFloatingCapsuleService.modeLabel(fm), true);
                if (act != null) act.onRefreshTelemetry();
            }
        });
        LinearLayout.LayoutParams mrlp = new LinearLayout.LayoutParams(-1, -2);
        mrlp.topMargin = sheet.px(8);
        cCard.addView(floatSeg, mrlp);
        sheet.addSection(cCard, 12);

        boolean autoDriveOn = HanPrefs.open(c) != null && HanPrefs.open(c).getBoolean(DshGoProviders.PREF_AUTO_DRIVE_LAYOUT, false);
        LinearLayout lCard = sheet.sectionCard("座舱布局与工坊");
        lCard.addView(HanUiControls.settingSwitchRow(c, light,
            "根据挡位自动切换布局",
            "挂入 P 挡时切换至休憩布局，挂 D 挡恢复驾驶导航三栏",
            autoDriveOn, new HanUiControls.OnCheckedChangeListener() {
                public void onCheckedChanged(boolean next) {
                    if (act != null) act.onSetAutoDriveLayout(next);
                    else if (refresh != null) refresh.run();
                }
            }));
        lCard.addView(HanUiControls.insetDivider(c, light, sheet.px(4)));
        lCard.addView(HanUiControls.settingActionRow(c, light,
            HanDockIcons.IconKind.APPS, "座舱布局预设", "一键切换龙颜车模舞台与常用三栏布局", "7 套",
            new View.OnClickListener() {
                public void onClick(View v) { openPresetSheet(c, light, act); }
            }));
        lCard.addView(HanUiControls.insetDivider(c, light, sheet.px(4)));
        LinearLayout lr = new LinearLayout(c);
        addIconBtn(c, lr, HanDockIcons.IconKind.PALETTE, "主题 · 壁纸 · 性能", false, light, sheet.px(48), 0, new View.OnClickListener() {
            public void onClick(View v) { if (act != null) act.onOpenWallpaperPicker(); }
        });
        addIconBtn(c, lr, HanDockIcons.IconKind.LAYERS, "卡片自由工坊", false, light, sheet.px(48), sheet.px(8), new View.OnClickListener() {
            public void onClick(View v) { if (act != null) act.onOpenCardStudio(); }
        });
        addIconBtn(c, lr, HanDockIcons.IconKind.TOOLBOX, "车主工具箱", false, light, sheet.px(48), sheet.px(8), new View.OnClickListener() {
            public void onClick(View v) { if (act != null) act.onOpenToolbox(); }
        });
        LinearLayout.LayoutParams lrlp = new LinearLayout.LayoutParams(-1, -2);
        lrlp.topMargin = sheet.px(10);
        lCard.addView(lr, lrlp);
        sheet.addSection(lCard, 12);
    }

    private static void buildLedgerDiagTab(final Context c, final HanModalSheet sheet, final boolean light, final Actions act, final Runnable refresh) {
        BydHal.Snapshot s = BydHal.readSnapshot(c);
        float ePrice = BydEnergyDataSync.getElecPrice(c);
        float fPrice = BydEnergyDataSync.getFuelPrice(c);
        List<BydEnergyDataSync.EnergyRecord> cached = BydEnergyDataSync.loadCachedRecords(c);
        List<String> insights = BydEnergyDataSync.buildLocalInsights(s, cached, ePrice, fPrice);

        LinearLayout insCard = sheet.sectionCard("DM-i 油电账本与本地离线洞察（不联网）");
        StringBuilder isb = new StringBuilder();
        for (int i = 0; i < insights.size(); i++) {
            if (i > 0) isb.append('\n');
            isb.append("• ").append(insights.get(i));
        }
        addInfoText(c, insCard, isb.toString(), light, sheet.px(8));

        LinearLayout prRow = new LinearLayout(c);
        addNavChip(c, prRow, "同步车辆能耗记录", 0, sheet.px(46), light, new View.OnClickListener() {
            public void onClick(View v) {
                BydEnergyDataSync.SyncResult r = BydEnergyDataSync.syncNow(c);
                sheet.showInlineFeedback(r.message, r.ok);
                if (refresh != null) refresh.run();
            }
        });
        addNavChip(c, prRow, String.format(Locale.US, "电价 ¥%.2f / 油价 ¥%.2f", ePrice, fPrice), sheet.px(8), sheet.px(46), light, new View.OnClickListener() {
            public void onClick(View v) { openTariffSheet(c, light, refresh); }
        });
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(-1, -2);
        plp.topMargin = sheet.px(10);
        insCard.addView(prRow, plp);
        sheet.addSection(insCard, 0);

        LinearLayout dCard = sheet.sectionCard("P 挡只读全车模块诊断（仅手动触发）");
        BydDiagnosticsManager.ScanReport rep = BydDiagnosticsManager.getLastReport();
        if (rep == null) {
            addInfoText(c, dCard, "点击下方按钮在 P 挡静止状态扫描 11 个车辆模块健康度、电芯压差、12V 电瓶与胎压。", light, sheet.px(8));
        } else {
            StringBuilder dsb = new StringBuilder();
            dsb.append("上次扫描：").append(rep.timestampText).append(" · 响应 ")
                .append(rep.respondingCount).append("/").append(rep.totalCount);
            if (rep.maintenanceSummary.length() > 0) dsb.append('\n').append(rep.maintenanceSummary);
            for (int i = 0; i < rep.alerts.size(); i++) dsb.append("\n• ").append(rep.alerts.get(i));
            addInfoText(c, dCard, dsb.toString(), light, sheet.px(8));
        }
        LinearLayout scanBtn = HanModalSheet.iconPill(c, HanDockIcons.IconKind.SEARCH, "执行 P 挡只读模块扫描",
            HanDesignTokens.ACCENT_PRIMARY, 0xFFFFFFFF, 0, 13.5f);
        scanBtn.setMinimumHeight(sheet.px(48));
        scanBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                BydDiagnosticsManager.ScanReport r = BydDiagnosticsManager.runManualScan(c);
                sheet.showInlineFeedback(r.ok ? ("扫描完成：" + r.respondingCount + "/" + r.totalCount + " 响应正常") : r.blockedReason, r.ok);
                if (refresh != null) refresh.run();
            }
        });
        LinearLayout.LayoutParams sblp = new LinearLayout.LayoutParams(-1, sheet.px(48));
        sblp.topMargin = sheet.px(10);
        dCard.addView(scanBtn, sblp);
        sheet.addSection(dCard, 12);

        // Sentry Webhook configuration (replaces legacy Main settings entry)
        SharedPreferences sp = HanPrefs.open(c);
        String whUrl = sp != null ? sp.getString(BydSentryTelemetry.PREF_WEBHOOK_URL, "") : "";
        String whType = sp != null ? sp.getString(BydSentryTelemetry.PREF_WEBHOOK_TYPE, "wecom") : "wecom";
        LinearLayout wCard = sheet.sectionCard("驻车哨兵与 12V 告警推送（Webhook）");
        addInfoText(c, wCard, (whUrl != null && whUrl.length() > 0)
            ? ("当前通道：" + whType + " · 已配置安全地址（公网仅允许 HTTPS）")
            : "未配置 Webhook 地址（可推送企业微信 / 飞书 / 钉钉 / 局域网 Home Assistant）", light, sheet.px(8));
        LinearLayout wr = new LinearLayout(c);
        addNavChip(c, wr, "配置 Webhook 地址", 0, sheet.px(46), light, new View.OnClickListener() {
            public void onClick(View v) { openWebhookSheet(c, light, refresh); }
        });
        LinearLayout.LayoutParams wrlp = new LinearLayout.LayoutParams(-1, -2);
        wrlp.topMargin = sheet.px(10);
        wCard.addView(wr, wrlp);
        sheet.addSection(wCard, 12);
    }

    private static void openWebhookSheet(final Context c, final boolean light, final Runnable refresh) {
        final HanModalSheet sheet = new HanModalSheet(c, "配置哨兵推送 Webhook",
            "公网强制 HTTPS，HTTP 仅限 RFC1918 内网", light, 0.62f, 0.58f);
        final SharedPreferences sp = HanPrefs.open(c);
        String curUrl = sp != null ? sp.getString(BydSentryTelemetry.PREF_WEBHOOK_URL, "") : "";
        final String[] selType = {sp != null ? sp.getString(BydSentryTelemetry.PREF_WEBHOOK_TYPE, "wecom") : "wecom"};
        final EditText urlEt = styledInput(c, sheet, light, "https://qyapi.weixin.qq.com/cgi-bin/webhook/send?key=...", curUrl, false, true);

        final Runnable[] renderRef = new Runnable[1];
        final Runnable render = new Runnable() {
            public void run() {
                sheet.getBody().removeAllViews();
                LinearLayout tCard = sheet.sectionCard("推送平台类型");
                LinearLayout tRow = new LinearLayout(c);
                final String[] ids = {"wecom", "feishu", "dingtalk", "ha"};
                final String[] lbls = {"企业微信", "飞书", "钉钉", "Home Assistant"};
                for (int i = 0; i < ids.length; i++) {
                    final String id = ids[i];
                    addToggleBtn(c, tRow, lbls[i], id.equals(selType[0]), light, sheet.px(42), i == 0 ? 0 : sheet.px(6), new View.OnClickListener() {
                        public void onClick(View v) { selType[0] = id; renderRef[0].run(); }
                    });
                }
                LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(-1, -2);
                tlp.topMargin = sheet.px(8);
                tCard.addView(tRow, tlp);
                attachSingleParent(tCard, urlEt, sheet.px(46), sheet.px(10));
                sheet.addSection(tCard, 0);

                TextView save = HanModalSheet.pill(c, "校验并保存 Webhook", HanDesignTokens.ACCENT_PRIMARY, 0xFFFFFFFF, 13.5f);
                save.setMinimumHeight(sheet.px(48));
                save.setOnClickListener(new View.OnClickListener() {
                    public void onClick(View v) {
                        String u = urlEt.getText().toString().trim();
                        if (u.length() > 0 && !BydSentryTelemetry.isAllowedWebhookUrl(u)) {
                            HanMotion.shakeError(urlEt);
                            sheet.showInlineFeedback("地址未通过安全校验：公网需使用 HTTPS，不支持本机回环地址", false);
                            return;
                        }
                        SharedPreferences.Editor ed = HanPrefs.edit(c);
                        if (ed != null) {
                            ed.putString(BydSentryTelemetry.PREF_WEBHOOK_URL, u);
                            ed.putString(BydSentryTelemetry.PREF_WEBHOOK_TYPE, selType[0]);
                            ed.apply();
                        }
                        HanConfigVault.backupAsync(c);
                        toast(c, u.length() > 0 ? "已保存哨兵 Webhook 配置" : "已清空 Webhook 配置");
                        sheet.dismiss();
                        if (refresh != null) refresh.run();
                    }
                });
                sheet.addSection(save, 14);
            }
        };
        renderRef[0] = render;
        render.run();
        sheet.show();
    }

    /** Native HanModalSheet replacing legacy AlertDialog tariff editor. */
    private static void openTariffSheet(final Context c, boolean light, final Runnable refresh) {
        final HanModalSheet sheet = new HanModalSheet(c, "设置电价与油价", "用于 DM-i 本地能耗费用核算", light, 0.50f, 0.50f);
        LinearLayout card = sheet.sectionCard("能源单价");
        card.addView(HanModalSheet.tv(c, "电价（元 / kWh）", 12f, HanDesignTokens.textSecondary(light), false));
        final EditText eEt = new EditText(c);
        eEt.setSingleLine(true);
        eEt.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        eEt.setText(String.format(Locale.US, "%.2f", BydEnergyDataSync.getElecPrice(c)));
        eEt.setTextColor(HanDesignTokens.textPrimary(light));
        eEt.setPadding(sheet.px(12), sheet.px(10), sheet.px(12), sheet.px(10));
        eEt.setBackground(HanModalSheet.roundBg(c, HanDesignTokens.surfaceControl(light), 12, HanDesignTokens.hairline(light)));
        LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(-1, sheet.px(46));
        elp.topMargin = sheet.px(6);
        card.addView(eEt, elp);

        TextView fl = HanModalSheet.tv(c, "油价（元 / L）", 12f, HanDesignTokens.textSecondary(light), false);
        LinearLayout.LayoutParams fllp = new LinearLayout.LayoutParams(-1, -2);
        fllp.topMargin = sheet.px(12);
        card.addView(fl, fllp);
        final EditText fEt = new EditText(c);
        fEt.setSingleLine(true);
        fEt.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        fEt.setText(String.format(Locale.US, "%.2f", BydEnergyDataSync.getFuelPrice(c)));
        fEt.setTextColor(HanDesignTokens.textPrimary(light));
        fEt.setPadding(sheet.px(12), sheet.px(10), sheet.px(12), sheet.px(10));
        fEt.setBackground(HanModalSheet.roundBg(c, HanDesignTokens.surfaceControl(light), 12, HanDesignTokens.hairline(light)));
        LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(-1, sheet.px(46));
        flp.topMargin = sheet.px(6);
        card.addView(fEt, flp);
        sheet.addSection(card, 0);

        TextView save = HanModalSheet.pill(c, "保存单价", HanDesignTokens.ACCENT_PRIMARY, 0xFFFFFFFF, 13.5f);
        save.setMinimumHeight(sheet.px(48));
        save.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                try {
                    BydEnergyDataSync.savePrices(c, Float.parseFloat(eEt.getText().toString()), Float.parseFloat(fEt.getText().toString()));
                    HanConfigVault.backupAsync(c);
                    toast(c, "已更新油电单价");
                    sheet.dismiss();
                    if (refresh != null) refresh.run();
                } catch (Throwable ignored) {
                    HanMotion.shakeError(eEt);
                    sheet.showInlineFeedback("请输入有效的电价和油价数字", false);
                }
            }
        });
        sheet.addSection(save, 14);
        sheet.show();
    }

    // ───────────────────────── 6. OTA Updater (Multi-Mirror GitHub) & Uninstall-Proof Config Vault ─────────────────────────

    private static void buildOtaAndVaultTab(final Context c, final HanModalSheet sheet, final boolean light,
                                            final Actions act, final Runnable refresh) {
        // ── Card 1: Built-in OTA Updater with Multi-Scheme GitHub Mirror Acceleration ──
        final String curMirror = HanOtaUpdater.getMirrorId(c);
        LinearLayout otaCard = sheet.sectionCard("在线 OTA 更新（内置 GitHub 多镜像加速）");
        final TextView otaStatusTv = addInfoText(c, otaCard,
            "当前版本：" + appVersionBadge(c)
                + "\n加速方案：" + HanOtaUpdater.mirrorDisplayName(curMirror)
                + "\n升级机制：自动 SHA-256 校验 + 升级前自动加密备份 API Key + 多节点故障自动切换",
            light, sheet.px(6));

        otaCard.addView(HanUiControls.settingSwitchRow(c, light,
            "启动时静默检查更新",
            "每 12 小时自动通过国内加速镜像检测一次新版本（不弹窗打扰驾驶）",
            HanOtaUpdater.isAutoCheckEnabled(c),
            new HanUiControls.OnCheckedChangeListener() {
                public void onCheckedChanged(boolean next) {
                    HanOtaUpdater.setAutoCheckEnabled(c, next);
                    HanConfigVault.backupAsync(c);
                    sheet.showInlineFeedback(next ? "已开启静默更新检查" : "已关闭自动更新检查", true);
                }
            }));

        final LinearLayout releaseBox = new LinearLayout(c);
        releaseBox.setOrientation(LinearLayout.VERTICAL);
        releaseBox.setVisibility(View.GONE);
        releaseBox.setPadding(sheet.px(12), sheet.px(10), sheet.px(12), sheet.px(10));
        releaseBox.setBackground(HanModalSheet.roundBg(c, HanDesignTokens.surfaceControl(light), 12, HanDesignTokens.hairline(light)));
        final TextView releaseTv = HanModalSheet.tv(c, "", 12.5f, HanDesignTokens.textPrimary(light), false);
        releaseTv.setLineSpacing(4f, 1.08f);
        releaseBox.addView(releaseTv);
        final LinearLayout dlActionRow = new LinearLayout(c);
        dlActionRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams dlrLp = new LinearLayout.LayoutParams(-1, -2);
        dlrLp.topMargin = sheet.px(10);
        releaseBox.addView(dlActionRow, dlrLp);

        final HanOtaUpdater.ReleaseInfo[] latestRel = new HanOtaUpdater.ReleaseInfo[1];
        final java.io.File[] downloadedApk = new java.io.File[1];
        final java.util.concurrent.atomic.AtomicBoolean[] cancelRef = new java.util.concurrent.atomic.AtomicBoolean[1];

        final Runnable[] renderReleaseActionsRef = new Runnable[1];
        renderReleaseActionsRef[0] = new Runnable() {
            public void run() {
                dlActionRow.removeAllViews();
                final HanOtaUpdater.ReleaseInfo rel = latestRel[0];
                if (rel == null) return;
                if (downloadedApk[0] != null && downloadedApk[0].isFile()) {
                    final java.io.File apk = downloadedApk[0];
                    if (BydShizukuBridge.isReady(c)) {
                        addToggleBtn(c, dlActionRow, "Shizuku 静默升级", true, light, sheet.px(46), 0, new View.OnClickListener() {
                            public void onClick(View v) {
                                sheet.showInlineFeedback("已备份配置，正在通过 Shizuku 静默安装…", true);
                                HanOtaUpdater.installApk(c, apk, true, new HanOtaUpdater.InstallCallback() {
                                    public void onResult(boolean ok, String msg) {
                                        if (sheet.isShowing()) sheet.showInlineFeedback(msg, ok);
                                    }
                                });
                            }
                        });
                        addNavChip(c, dlActionRow, "系统安装器安装", sheet.px(8), sheet.px(46), light, new View.OnClickListener() {
                            public void onClick(View v) {
                                HanOtaUpdater.installApk(c, apk, false, new HanOtaUpdater.InstallCallback() {
                                    public void onResult(boolean ok, String msg) {
                                        if (sheet.isShowing()) sheet.showInlineFeedback(msg, ok);
                                    }
                                });
                            }
                        });
                    } else {
                        addToggleBtn(c, dlActionRow, "立即安装 v" + rel.versionName, true, light, sheet.px(46), 0, new View.OnClickListener() {
                            public void onClick(View v) {
                                HanOtaUpdater.installApk(c, apk, false, new HanOtaUpdater.InstallCallback() {
                                    public void onResult(boolean ok, String msg) {
                                        if (sheet.isShowing()) sheet.showInlineFeedback(msg, ok);
                                    }
                                });
                            }
                        });
                    }
                    return;
                }
                if (cancelRef[0] != null) {
                    addNavChip(c, dlActionRow, "取消下载", 0, sheet.px(46), light, new View.OnClickListener() {
                        public void onClick(View v) {
                            if (cancelRef[0] != null) cancelRef[0].set(true);
                        }
                    });
                    return;
                }
                addToggleBtn(c, dlActionRow, "多镜像加速下载 v" + rel.versionName, true, light, sheet.px(46), 0, new View.OnClickListener() {
                    public void onClick(View v) {
                        final java.util.concurrent.atomic.AtomicBoolean cancel = new java.util.concurrent.atomic.AtomicBoolean(false);
                        cancelRef[0] = cancel;
                        releaseTv.setText("正在通过「" + HanOtaUpdater.mirrorDisplayName(HanOtaUpdater.getMirrorId(c)) + "」连接下载…");
                        renderReleaseActionsRef[0].run();
                        HanOtaUpdater.downloadApkAsync(c, rel, cancel, new HanOtaUpdater.DownloadCallback() {
                            public void onProgress(long downloadedBytes, long totalBytes, int percent, int speedKbps, String mirrorLabel) {
                                if (!sheet.isShowing() || sheet.isDismissing()) return;
                                String dlMb = String.format(Locale.US, "%.2f", downloadedBytes / 1048576.0);
                                String totMb = totalBytes > 0L ? String.format(Locale.US, "%.2f", totalBytes / 1048576.0) : "?";
                                String pctStr = percent >= 0 ? (percent + "%") : "下载中";
                                String spdStr = speedKbps > 0 ? (" · " + speedKbps + " KB/s") : "";
                                releaseTv.setText("正在下载 HanSpace v" + rel.versionName + "（" + mirrorLabel + "）\n进度："
                                    + pctStr + " · " + dlMb + " / " + totMb + " MB" + spdStr);
                            }

                            public void onSuccess(java.io.File apkFile, String mirrorLabel) {
                                cancelRef[0] = null;
                                downloadedApk[0] = apkFile;
                                if (!sheet.isShowing() || sheet.isDismissing()) return;
                                releaseTv.setText("下载并校验完成（SHA-256 ✓ · 节点：" + mirrorLabel + "）\n文件：" + apkFile.getName()
                                    + "\n点击下方安装，安装前将自动加密备份全部 API Key。");
                                sheet.showInlineFeedback("新版本已就绪（" + mirrorLabel + "），点击安装", true);
                                renderReleaseActionsRef[0].run();
                            }

                            public void onError(String message) {
                                cancelRef[0] = null;
                                if (!sheet.isShowing() || sheet.isDismissing()) return;
                                releaseTv.setText("下载未完成：" + message + "\n可切换下方其他 GitHub 加速镜像后重试。");
                                sheet.showInlineFeedback(message, false);
                                renderReleaseActionsRef[0].run();
                            }
                        });
                    }
                });
            }
        };

        LinearLayout otaBtnRow = new LinearLayout(c);
        addToggleBtn(c, otaBtnRow, "立即检查更新", true, light, sheet.px(46), 0, new View.OnClickListener() {
            public void onClick(View v) {
                sheet.showInlineFeedback("正在通过加速镜像检查最新版本…", true);
                otaStatusTv.setText("当前版本：" + appVersionBadge(c) + "\n正在连接加速镜像检测更新…");
                HanOtaUpdater.checkForUpdateAsync(c, new HanOtaUpdater.CheckCallback() {
                    public void onResult(HanOtaUpdater.CheckResult res) {
                        if (!sheet.isShowing() || sheet.isDismissing()) return;
                        if (!res.ok || res.release == null) {
                            otaStatusTv.setText("当前版本：" + appVersionBadge(c)
                                + "\n检测失败：" + res.error + "（可点右侧「镜像测速优选」切换线路）");
                            sheet.showInlineFeedback("检查更新失败：" + res.error, false);
                            return;
                        }
                        HanOtaUpdater.ReleaseInfo rel = res.release;
                        latestRel[0] = rel;
                        downloadedApk[0] = null;
                        String sizeMb = rel.sizeBytes > 0L
                            ? String.format(Locale.US, "%.2f MB", rel.sizeBytes / 1048576.0) : "未知大小";
                        otaStatusTv.setText("当前版本：v" + res.localVersionName + " (" + res.localVersionCode + ")"
                            + "\n云端最新：v" + rel.versionName + (rel.versionCode > 0 ? (" (" + rel.versionCode + ")") : "")
                            + " · " + sizeMb + " · 节点：" + res.usedMirror
                            + "\n状态：" + (res.hasUpdate ? "发现可升级新版本" : "当前已是最新版本（也可重新下载覆盖）"));
                        StringBuilder sb = new StringBuilder();
                        sb.append(res.hasUpdate ? "发现新版本 v" : "云端版本 v").append(rel.versionName);
                        if (rel.publishedAt.length() > 0) sb.append(" · ").append(rel.publishedAt);
                        for (int i = 0; i < rel.changelog.size(); i++) {
                            sb.append("\n• ").append(rel.changelog.get(i));
                        }
                        releaseTv.setText(sb.toString());
                        releaseBox.setVisibility(View.VISIBLE);
                        renderReleaseActionsRef[0].run();
                        sheet.showInlineFeedback(res.hasUpdate
                            ? ("发现新版本 v" + rel.versionName + "（" + res.usedMirror + "）")
                            : ("已是最新版本 v" + res.localVersionName), true);
                    }
                });
            }
        });
        addNavChip(c, otaBtnRow, "镜像测速优选", sheet.px(8), sheet.px(46), light, new View.OnClickListener() {
            public void onClick(View v) {
                sheet.showInlineFeedback("正在并发测试全部 GitHub 加速镜像延迟…", true);
                HanOtaUpdater.probeMirrorsAsync(c, new HanOtaUpdater.ProbeCallback() {
                    public void onFinished(List<HanOtaUpdater.ProbeResult> results) {
                        if (!sheet.isShowing() || sheet.isDismissing()) return;
                        StringBuilder sb = new StringBuilder("镜像测速结果（点击下方方案即可切换）：");
                        String fastestId = null;
                        for (int i = 0; i < results.size(); i++) {
                            HanOtaUpdater.ProbeResult pr = results.get(i);
                            if (pr.reachable && fastestId == null) fastestId = pr.mirrorId;
                            sb.append("\n").append(pr.reachable ? "✓ " : "✕ ")
                                .append(pr.mirrorLabel).append(" · ")
                                .append(pr.reachable ? (pr.latencyMs + "ms (" + pr.detail + ")") : pr.detail);
                        }
                        otaStatusTv.setText(sb.toString());
                        sheet.showInlineFeedback(fastestId != null
                            ? ("测速完成，最快节点：" + HanOtaUpdater.mirrorDisplayName(fastestId))
                            : "所有镜像节点均超时，请检查车机网络连接", fastestId != null);
                    }
                });
            }
        });
        LinearLayout.LayoutParams obLp = new LinearLayout.LayoutParams(-1, -2);
        obLp.topMargin = sheet.px(8);
        otaCard.addView(otaBtnRow, obLp);

        LinearLayout.LayoutParams rbLp = new LinearLayout.LayoutParams(-1, -2);
        rbLp.topMargin = sheet.px(10);
        otaCard.addView(releaseBox, rbLp);

        otaCard.addView(HanUiControls.insetDivider(c, light, sheet.px(10)));
        TextView mTitle = HanModalSheet.tv(c, "GitHub 镜像加速方案（共 " + HanOtaUpdater.MIRRORS.length + " 套，单节点失败自动容灾）",
            12f, HanDesignTokens.textSecondary(light), true);
        LinearLayout.LayoutParams mtLp = new LinearLayout.LayoutParams(-1, -2);
        mtLp.topMargin = sheet.px(8);
        otaCard.addView(mTitle, mtLp);

        for (int i = 0; i < HanOtaUpdater.MIRRORS.length; i += 2) {
            LinearLayout mRow = new LinearLayout(c);
            for (int j = 0; j < 2 && (i + j) < HanOtaUpdater.MIRRORS.length; j++) {
                final String[] m = HanOtaUpdater.MIRRORS[i + j];
                addToggleBtn(c, mRow, m[1], m[0].equals(curMirror), light, sheet.px(44), j == 0 ? 0 : sheet.px(6), new View.OnClickListener() {
                    public void onClick(View v) {
                        HanOtaUpdater.setMirrorId(c, m[0]);
                        HanConfigVault.backupAsync(c);
                        sheet.showInlineFeedback("已切换 OTA 镜像方案：" + m[1], true);
                        if (refresh != null) refresh.run();
                    }
                });
            }
            LinearLayout.LayoutParams mrLp = new LinearLayout.LayoutParams(-1, -2);
            mrLp.topMargin = sheet.px(6);
            otaCard.addView(mRow, mrLp);
        }

        if (HanOtaUpdater.MIRROR_CUSTOM.equals(curMirror)) {
            final EditText customEt = styledInput(c, sheet, light,
                "自定义加速前缀，例如 https://my-ghproxy.example.com/",
                HanOtaUpdater.getCustomMirrorPrefix(c), false, true);
            attachSingleParent(otaCard, customEt, sheet.px(46), sheet.px(8));
            TextView saveCustom = HanModalSheet.pill(c, "保存自定义加速前缀", HanDesignTokens.ACCENT_PRIMARY, 0xFFFFFFFF, 12.5f);
            saveCustom.setMinimumHeight(sheet.px(44));
            saveCustom.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    String prefix = HanOtaUpdater.normalizeCustomPrefix(customEt.getText().toString());
                    if (prefix.length() == 0) {
                        HanMotion.shakeError(customEt);
                        sheet.showInlineFeedback("请输入有效的 https:// 或 http:// 加速域名", false);
                        return;
                    }
                    HanOtaUpdater.setCustomMirrorPrefix(c, prefix);
                    HanConfigVault.backupAsync(c);
                    sheet.showInlineFeedback("已保存自定义镜像前缀：" + prefix, true);
                    if (refresh != null) refresh.run();
                }
            });
            LinearLayout.LayoutParams scLp = new LinearLayout.LayoutParams(-1, sheet.px(44));
            scLp.topMargin = sheet.px(6);
            otaCard.addView(saveCustom, scLp);
        }
        sheet.addSection(otaCard, 0);

        // ── Card 2: Uninstall-Proof Encrypted Local Config Vault ──
        final HanConfigVault.VaultStatus vs = HanConfigVault.inspectStatus(c);
        LinearLayout vaultCard = sheet.sectionCard("本地配置保险箱（卸载重装自动免重填 API Key）");
        String vaultDesc = "存储位置：" + vs.path
            + "\n加密方式：AES-256-GCM 认证加密（无明文密钥，独立于卸载即清空的 App 私有目录）"
            + "\n备份状态：" + (vs.hasBackup
                ? ("已备份 · " + vs.formatUpdatedTime()
                    + (vs.appVersion.length() > 0 ? (" · v" + vs.appVersion) : "")
                    + "\n包含项目：" + vs.keySummary)
                : "尚未创建外部备份（点击下方「立即加密备份」或保存任意 Key 时自动生成）")
            + "\n读写通道：" + (vs.storageGranted ? "外部存储权限已授权 ✓"
                : (vs.shizukuReady ? "Shizuku 兜底通道已就绪 ✓" : "待授存储权限（可点权限向导或 Shizuku 一键授权）"));
        addInfoText(c, vaultCard, vaultDesc, light, sheet.px(6));

        LinearLayout vRow = new LinearLayout(c);
        addToggleBtn(c, vRow, "立即加密备份", true, light, sheet.px(46), 0, new View.OnClickListener() {
            public void onClick(View v) {
                HanConfigVault.VaultResult r = HanConfigVault.backupNow(c);
                sheet.showInlineFeedback(r.message, r.ok);
                if (!r.ok && !HanConfigVault.hasStoragePermission(c) && act != null) {
                    act.onOpenSetupWizard();
                    return;
                }
                if (refresh != null) refresh.run();
            }
        });
        addNavChip(c, vRow, "立即恢复配置", sheet.px(8), sheet.px(46), light, new View.OnClickListener() {
            public void onClick(View v) {
                HanConfigVault.VaultResult r = HanConfigVault.restoreNow(c);
                if (r.ok) {
                    DshGoMemoryClient.reloadLocalStore(c);
                    DshGoService.reloadConfig(c);
                    if (act != null) act.onReloadVoiceSettings();
                }
                sheet.showInlineFeedback(r.message, r.ok);
                if (refresh != null) refresh.run();
            }
        });
        addNavChip(c, vRow, "复制备份路径", sheet.px(8), sheet.px(46), light, new View.OnClickListener() {
            public void onClick(View v) {
                try {
                    android.content.ClipboardManager cm = (android.content.ClipboardManager) c.getSystemService(Context.CLIPBOARD_SERVICE);
                    if (cm != null) {
                        cm.setPrimaryClip(android.content.ClipData.newPlainText("HanSpace Vault", vs.path));
                        sheet.showInlineFeedback("已复制备份路径：" + vs.path, true);
                    }
                } catch (Throwable ignored) { }
            }
        });
        LinearLayout.LayoutParams vrLp = new LinearLayout.LayoutParams(-1, -2);
        vrLp.topMargin = sheet.px(10);
        vaultCard.addView(vRow, vrLp);
        sheet.addSection(vaultCard, 12);

        // ── Card 3: NetEase & In-Car Music Metadata / Lyrics Sync Diagnostics ──
        boolean nlOk = Build.VERSION.SDK_INT < 21 || MediaWatcher.hasNotificationAccess(c);
        boolean szOk = BydShizukuBridge.isReady(c);
        LinearLayout mediaCard = sheet.sectionCard("音乐同步体检（网易云 / QQ / 汽水 / 酷我）");
        addInfoText(c, mediaCard,
            "通知读取权（MediaListener）：" + (nlOk ? "已开启 ✓（支持歌名、歌手、封面与状态栏歌词同步）" : "未开启（暂停/切歌键仍可用，但歌名与歌词无法读取）")
                + "\nShizuku 媒体会话兜底：" + (szOk ? "已就绪 ✓（即使系统限制通知权限也能同步曲目）" : "未连接（可选）"),
            light, sheet.px(6));
        LinearLayout mBtnRow = new LinearLayout(c);
        addToggleBtn(c, mBtnRow, nlOk ? "重新同步当前播放曲目" : "一键开启网易云/音乐同步", !nlOk, light, sheet.px(46), 0, new View.OnClickListener() {
            public void onClick(View v) {
                if (Build.VERSION.SDK_INT >= 21) {
                    boolean autoOk = MediaWatcher.tryAutoEnableNotificationAccess(c, new Runnable() {
                        public void run() {
                            if (sheet.isShowing() && refresh != null) refresh.run();
                        }
                    });
                    if (autoOk) {
                        sheet.showInlineFeedback("已开启并刷新媒体同步，切回音乐播放即可显示歌名与歌词", true);
                        return;
                    }
                    try {
                        c.startActivity(new Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS")
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                        sheet.showInlineFeedback("请在系统列表中勾选「汉Space · 媒体同步」", true);
                    } catch (Throwable ignored) {
                        sheet.showInlineFeedback("当前车机隐藏了通知权页面，建议先在「车控与 Shizuku」一键授权", false);
                    }
                }
            }
        });
        LinearLayout.LayoutParams mbLp = new LinearLayout.LayoutParams(-1, -2);
        mbLp.topMargin = sheet.px(10);
        mediaCard.addView(mBtnRow, mbLp);
        sheet.addSection(mediaCard, 12);
    }

    private static String channelStatusText(Context c) {
        if (BydHal.isDemoMode(c)) return "当前模式 · 演示模式（模拟汉 DM-i 实车控制）";
        if (BydAutoServiceClient.isConnected()) return "当前状态 · 已直连实车车控通道";
        if (BydShizukuBridge.isReady(c)) return "当前状态 · Shizuku 已就绪，操作时自动连接实车";
        return "当前状态 · 只读预览（授权后可控制实车空调与车窗）";
    }

    private static String seatLabel(int lv) {
        return lv <= 0 ? "关" : lv == 1 ? "低档" : "高档";
    }

    private static TextView addInfoText(Context c, LinearLayout parent, String text, boolean light, int topPx) {
        TextView t = HanModalSheet.tv(c, text, 12.5f, HanDesignTokens.textSecondary(light), false);
        t.setLineSpacing(5f, 1.06f);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = topPx;
        parent.addView(t, lp);
        return t;
    }

    private static void addToggleBtn(Context c, LinearLayout row, String label, boolean active,
                                     boolean light, int hPx, int leftMarginPx, View.OnClickListener l) {
        TextView b = HanModalSheet.pill(c, label,
            active ? HanDesignTokens.ACCENT_PRIMARY : HanDesignTokens.surfaceControl(light),
            active ? 0xFFFFFFFF : HanDesignTokens.textPrimary(light), 12.5f);
        b.setOnClickListener(l);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, hPx, 1f);
        lp.leftMargin = leftMarginPx;
        row.addView(b, lp);
    }

    private static void addIconBtn(Context c, LinearLayout row, HanDockIcons.IconKind icon, String label,
                                   boolean active, boolean light, int hPx, int leftMarginPx, View.OnClickListener l) {
        LinearLayout b = HanModalSheet.iconPill(c, icon, label,
            active ? HanDesignTokens.ACCENT_PRIMARY : HanDesignTokens.surfaceControl(light),
            active ? 0xFFFFFFFF : HanDesignTokens.textPrimary(light), 0, 12.5f);
        b.setOnClickListener(l);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, hPx, 1f);
        lp.leftMargin = leftMarginPx;
        row.addView(b, lp);
    }

    private static void addNavChip(Context c, LinearLayout row, String label, int leftMarginPx,
                                   int hPx, boolean light, View.OnClickListener l) {
        TextView b = HanModalSheet.pill(c, label,
            HanDesignTokens.surfaceControl(light),
            HanDesignTokens.textPrimary(light), 12.5f);
        b.setOnClickListener(l);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, hPx, 1f);
        lp.leftMargin = leftMarginPx;
        row.addView(b, lp);
    }

    private static void toast(Context c, String msg) {
        try { Toast.makeText(c, msg, Toast.LENGTH_SHORT).show(); } catch (Throwable ignored) { }
    }
}
