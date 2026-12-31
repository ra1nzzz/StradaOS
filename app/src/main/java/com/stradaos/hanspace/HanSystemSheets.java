package com.stradaos.hanspace;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.drawable.Drawable;
import android.net.Uri;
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
    }

    private HanSystemSheets() { }

    // ───────────────────────── 1. Chunked Control Center (3 Groups x <=4 Tiles) ─────────────────────────

    public static void openControlCenter(final Context c, final boolean light, boolean mapBackdrop,
                                         boolean autoDrive, String demoLabel, final Actions act) {
        final HanModalSheet sheet = new HanModalSheet(c, "控制中心",
            "座舱视觉、车辆智驾与系统维护", light, 0.78f, 0.86f);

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
                public void onClick(View v) { sheet.dismiss(); if (act != null) act.onOpenCardStudio(); }
            },
            HanDockIcons.IconKind.PALETTE, "主题 · 壁纸 · 性能", "5 套免费主题与帧率护航", false,
            new View.OnClickListener() {
                public void onClick(View v) { sheet.dismiss(); if (act != null) act.onOpenWallpaperPicker(); }
            });
        sheet.addSection(gVisual, 0);

        // Group 2: 车辆与智驾 (borderless section group)
        LinearLayout gVehicle = controlGroup(c, sheet, light, "车辆与智驾");
        addTilePair(c, sheet, light, gVehicle,
            HanDockIcons.IconKind.CAR, "汉 DM-i 车控舱", "三电、胎压、门窗与哨兵总览", false,
            new View.OnClickListener() {
                public void onClick(View v) { sheet.dismiss(); if (act != null) act.onOpenBydCockpit(); }
            },
            HanDockIcons.IconKind.APPS, "布局预设 (7 套)", "含龙颜车模与驻车休憩", false,
            new View.OnClickListener() {
                public void onClick(View v) { sheet.dismiss(); openPresetSheet(c, light, act); }
            });
        addTilePair(c, sheet, light, gVehicle,
            HanDockIcons.IconKind.BOLT, autoDrive ? "驾驶智适应 · 开" : "驾驶智适应 · 关",
            "P 挡休憩 / D 挡自动切驾驶布局", autoDrive,
            new View.OnClickListener() {
                public void onClick(View v) { sheet.dismiss(); if (act != null) act.onToggleAutoDriveLayout(); }
            },
            HanDockIcons.IconKind.MIC, "大肥鱼智能副驾", "形象切换与完整语音面板", false,
            new View.OnClickListener() {
                public void onClick(View v) { sheet.dismiss(); if (act != null) act.onOpenAvatarMenu(); }
            });
        sheet.addSection(gVehicle, 12);

        // Group 3: 系统与维护 (borderless section group — fits cleanly above fold on 15.6")
        LinearLayout gSystem = controlGroup(c, sheet, light, "系统与维护");
        addTilePair(c, sheet, light, gSystem,
            HanDockIcons.IconKind.SETTINGS, "设置中心", "Shizuku / HUD / 盲区 / 自动化", false,
            new View.OnClickListener() {
                public void onClick(View v) { sheet.dismiss(); openSettingsSheet(c, light, 0, act); }
            },
            HanDockIcons.IconKind.TOOLBOX, "车主工具箱", "内存清理、开机延时与汉原厂漆", false,
            new View.OnClickListener() {
                public void onClick(View v) { sheet.dismiss(); if (act != null) act.onOpenToolbox(); }
            });
        addTilePair(c, sheet, light, gSystem,
            HanDockIcons.IconKind.SHIELD, "授权与权限向导", "Shizuku 直连与保活引导", false,
            new View.OnClickListener() {
                public void onClick(View v) { sheet.dismiss(); if (act != null) act.onOpenSetupWizard(); }
            },
            HanDockIcons.IconKind.SLIDERS, demoLabel != null ? demoLabel : "仿真模式", "切换关 / P 挡 / D 挡仿真",
            BydHal.isDemoMode(c),
            new View.OnClickListener() {
                public void onClick(View v) { sheet.dismiss(); if (act != null) act.onCycleDemoMode(); }
            });
        sheet.addSection(gSystem, 12);

        // Utility Footer Strip
        LinearLayout footRow = new LinearLayout(c);
        addIconBtn(c, footRow, HanDockIcons.IconKind.SLIDERS, "BYD ADB 调试", false, light, sheet.px(44), 0, new View.OnClickListener() {
            public void onClick(View v) {
                sheet.dismiss();
                if (!BydCarActions.openAdbSettings(c)) toast(c, "未找到 BYD 工程调试 ADB 入口");
            }
        });
        addIconBtn(c, footRow, HanDockIcons.IconKind.MIC, "展开 DSHGO 面板", false, light, sheet.px(44), sheet.px(8), new View.OnClickListener() {
            public void onClick(View v) { sheet.dismiss(); if (act != null) act.onOpenDshGoPanel(); }
        });
        addIconBtn(c, footRow, HanDockIcons.IconKind.EXIT_HOME, "返回原车界面", false, light, sheet.px(44), sheet.px(8), new View.OnClickListener() {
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
        return tile;
    }

    public static void openPresetSheet(final Context c, final boolean light, final Actions act) {
        final HanModalSheet sheet = new HanModalSheet(c, "座舱布局预设", "实时切换并自动保存", light, 0.58f, 0.72f);
        String curPreset = CockpitLayoutSpec.LayoutStore.getInstance().getCurrent().presetId;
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
        for (int i = 0; i < presets.length; i++) {
            final String pid = presets[i][0];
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
            sheet.addSection(row, i == 0 ? 0 : 8);
        }
        sheet.show();
    }

    // ───────────────────────── 2. Climate & Seat Comfort Drawer ─────────────────────────

    public static void openClimateSheet(final Context c, final boolean light, final Actions act) {
        final HanModalSheet sheet = new HanModalSheet(c, "双区空调与座椅舒适",
            channelStatusText(c), light, 0.78f, 0.82f);
        final TextView resultBar = HanModalSheet.tv(c, "点击任意控制项立即下发，执行回执在此显示", 12,
            HanDesignTokens.textSecondary(light), true);
        resultBar.setPadding(sheet.px(14), sheet.px(9), sheet.px(14), sheet.px(9));
        resultBar.setBackground(HanModalSheet.roundBg(c, HanDesignTokens.surfaceCard(light), 12, HanDesignTokens.hairline(light)));
        sheet.getTopArea().addView(resultBar, new LinearLayout.LayoutParams(-1, -2));

        final Runnable[] rebuildHolder = new Runnable[1];
        final Runnable rebuild = new Runnable() {
            public void run() {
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
                    public void onClick(View v) { showOp(resultBar, BydHal.setAcPower(c, !acOn), act, rebuildHolder[0]); }
                });
                addToggleBtn(c, row1, autoMode ? "AUTO 自动" : "手动模式", autoMode, light, sheet.px(48), sheet.px(8), new View.OnClickListener() {
                    public void onClick(View v) { showOp(resultBar, BydHal.setAcControlMode(c, autoMode ? 1 : 0), act, rebuildHolder[0]); }
                });
                addToggleBtn(c, row1, recirc ? "内循环" : "外循环", recirc, light, sheet.px(48), sheet.px(8), new View.OnClickListener() {
                    public void onClick(View v) { showOp(resultBar, BydHal.setAcCycle(c, !recirc), act, rebuildHolder[0]); }
                });
                LinearLayout.LayoutParams r1lp = new LinearLayout.LayoutParams(-1, -2);
                r1lp.topMargin = sheet.px(10);
                modeCard.addView(row1, r1lp);

                LinearLayout row2 = new LinearLayout(c);
                addToggleBtn(c, row2, "前除霜", defF, light, sheet.px(46), 0, new View.OnClickListener() {
                    public void onClick(View v) { showOp(resultBar, BydHal.setAcDefrost(c, true, !defF), act, rebuildHolder[0]); }
                });
                addToggleBtn(c, row2, "后除霜", defR, light, sheet.px(46), sheet.px(8), new View.OnClickListener() {
                    public void onClick(View v) { showOp(resultBar, BydHal.setAcDefrost(c, false, !defR), act, rebuildHolder[0]); }
                });
                final boolean purOn = s != null && Boolean.TRUE.equals(s.pm25PowerOn);
                addToggleBtn(c, row2, purOn ? "绿净净化中" : "绿净净化", purOn, light, sheet.px(46), sheet.px(8), new View.OnClickListener() {
                    public void onClick(View v) { showOp(resultBar, BydHal.setAirPurifier(c, !purOn), act, rebuildHolder[0]); }
                });
                LinearLayout.LayoutParams r2lp = new LinearLayout.LayoutParams(-1, -2);
                r2lp.topMargin = sheet.px(8);
                modeCard.addView(row2, r2lp);
                sheet.addSection(modeCard, 0);

                // Dual-zone temperatures
                LinearLayout tempCard = sheet.sectionCard("双区温度（17–32°C）");
                LinearLayout tRow = new LinearLayout(c);
                tRow.addView(tempZoneBox(c, "主驾温度", tL, 1, light, sheet, resultBar, act, rebuildHolder), new LinearLayout.LayoutParams(0, -2, 1f));
                LinearLayout.LayoutParams rightLp = new LinearLayout.LayoutParams(0, -2, 1f);
                rightLp.leftMargin = sheet.px(12);
                tRow.addView(tempZoneBox(c, "副驾温度", tR, 2, light, sheet, resultBar, act, rebuildHolder), rightLp);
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
                        public void onClick(View v) { showOp(resultBar, BydHal.setAcWindLevel(c, target), act, rebuildHolder[0]); }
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
                    public void onClick(View v) { showOp(resultBar, BydHal.setSeatComfort(c, 1, false, (dV + 1) % 3), act, rebuildHolder[0]); }
                });
                addIconBtn(c, s1, HanDockIcons.IconKind.SEAT_HEAT, "主驾加热：" + seatLabel(dH), dH > 0, light, sheet.px(46), sheet.px(8), new View.OnClickListener() {
                    public void onClick(View v) { showOp(resultBar, BydHal.setSeatComfort(c, 1, true, (dH + 1) % 3), act, rebuildHolder[0]); }
                });
                LinearLayout.LayoutParams s1lp = new LinearLayout.LayoutParams(-1, -2);
                s1lp.topMargin = sheet.px(10);
                seatCard.addView(s1, s1lp);

                LinearLayout s2 = new LinearLayout(c);
                addIconBtn(c, s2, HanDockIcons.IconKind.SEAT_VENT, "副驾通风：" + seatLabel(pV), pV > 0, light, sheet.px(46), 0, new View.OnClickListener() {
                    public void onClick(View v) { showOp(resultBar, BydHal.setSeatComfort(c, 2, false, (pV + 1) % 3), act, rebuildHolder[0]); }
                });
                addIconBtn(c, s2, HanDockIcons.IconKind.SEAT_HEAT, "副驾加热：" + seatLabel(pH), pH > 0, light, sheet.px(46), sheet.px(8), new View.OnClickListener() {
                    public void onClick(View v) { showOp(resultBar, BydHal.setSeatComfort(c, 2, true, (pH + 1) % 3), act, rebuildHolder[0]); }
                });
                LinearLayout.LayoutParams s2lp = new LinearLayout.LayoutParams(-1, -2);
                s2lp.topMargin = sheet.px(8);
                seatCard.addView(s2, s2lp);

                LinearLayout s3 = new LinearLayout(c);
                addToggleBtn(c, s3, stH ? "方向盘加热：已开启" : "方向盘加热：已关闭", stH, light, sheet.px(46), 0, new View.OnClickListener() {
                    public void onClick(View v) { showOp(resultBar, BydHal.setSteeringHeat(c, !stH), act, rebuildHolder[0]); }
                });
                LinearLayout.LayoutParams s3lp = new LinearLayout.LayoutParams(-1, -2);
                s3lp.topMargin = sheet.px(8);
                seatCard.addView(s3, s3lp);
                sheet.addSection(seatCard, 12);

                if (!BydShizukuBridge.isReady(c) && !BydHal.isDemoMode(c)) {
                    LinearLayout cta = HanModalSheet.iconPill(c, HanDockIcons.IconKind.BOLT,
                        "未连接 Shizuku · 一键授权 autoservice 直连控车",
                        HanDesignTokens.ACCENT_PRIMARY, 0xFFFFFFFF, 0, 12.5f);
                    cta.setMinimumHeight(sheet.px(48));
                    cta.setOnClickListener(new View.OnClickListener() {
                        public void onClick(View v) {
                            sheet.dismiss();
                            if (act != null) act.onOpenSetupWizard();
                        }
                    });
                    sheet.addSection(cta, 12);
                }
            }
        };
        rebuildHolder[0] = rebuild;
        rebuild.run();
        sheet.show();
    }

    private static View tempZoneBox(final Context c, String title, final int temp, final int zone,
                                    boolean light, HanModalSheet sheet, final TextView resultBar,
                                    final Actions act, final Runnable[] rebuildHolder) {
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        box.setPadding(sheet.px(12), sheet.px(10), sheet.px(12), sheet.px(10));
        box.setBackground(HanModalSheet.roundBg(c, HanDesignTokens.surfaceControl(light), 14, 0));
        box.addView(HanModalSheet.tv(c, title, 11.5f, HanDesignTokens.textSecondary(light), false));
        LinearLayout row = new LinearLayout(c);
        row.setGravity(Gravity.CENTER_VERTICAL);
        TextView minus = HanModalSheet.pill(c, "−", HanDesignTokens.surfaceCard(light), HanDesignTokens.textPrimary(light), 18);
        minus.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { showOp(resultBar, BydHal.setAcTemp(c, zone, temp - 1), act, rebuildHolder[0]); }
        });
        TextView val = HanModalSheet.tv(c, temp + "°", 26, HanDesignTokens.textPrimary(light), true);
        val.setGravity(Gravity.CENTER);
        TextView plus = HanModalSheet.pill(c, "+", HanDesignTokens.surfaceCard(light), HanDesignTokens.textPrimary(light), 18);
        plus.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { showOp(resultBar, BydHal.setAcTemp(c, zone, temp + 1), act, rebuildHolder[0]); }
        });
        row.addView(minus, new LinearLayout.LayoutParams(sheet.px(48), sheet.px(46)));
        row.addView(val, new LinearLayout.LayoutParams(0, -2, 1f));
        row.addView(plus, new LinearLayout.LayoutParams(sheet.px(48), sheet.px(46)));
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(-1, -2);
        rlp.topMargin = sheet.px(8);
        box.addView(row, rlp);
        return box;
    }

    private static void showOp(TextView bar, BydHal.OpResult r, Actions act, Runnable rebuild) {
        if (r != null) {
            bar.setText((r.ok ? "已执行 · " : "提示 · ") + r.message);
            bar.setTextColor(r.ok ? HanDesignTokens.STATUS_OK : HanDesignTokens.STATUS_WARN);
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
                if (q.length() == 0) { toast(c, "请输入目的地关键词"); return; }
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

        // Split & HUD / Cluster bridge
        LinearLayout linkCard = sheet.sectionCard("分屏、W-HUD 抬头显示与仪表盘投射");
        LinearLayout lr = new LinearLayout(c);
        addIconBtn(c, lr, HanDockIcons.IconKind.SPLIT_SCREEN, "1:2 分屏高德", false, light, sheet.px(48), 0, new View.OnClickListener() {
            public void onClick(View v) {
                sheet.dismiss();
                BydCarActions.launchSplitScreenPair(c, "com.autonavi.amapauto", c.getPackageName());
            }
        });
        final boolean hudOn = BydClusterHudBridge.isHudSyncEnabled(c);
        addToggleBtn(c, lr, hudOn ? "W-HUD 同步：开" : "W-HUD 同步：关", hudOn, light, sheet.px(48), sheet.px(8), new View.OnClickListener() {
            public void onClick(View v) {
                BydClusterHudBridge.setHudSyncEnabled(c, !hudOn);
                toast(c, !hudOn ? "已开启 W-HUD 导航同步（DEV=1007）" : "已关闭 W-HUD 导航同步");
                sheet.dismiss();
            }
        });
        addNavChip(c, lr, "投射高德到仪表", sheet.px(8), sheet.px(48), light, new View.OnClickListener() {
            public void onClick(View v) {
                BydHal.OpResult r = BydClusterHudBridge.projectAppToCluster(c, "com.autonavi.amapauto");
                toast(c, r.message);
            }
        });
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
                    activeCat[0] = idx;
                    renderRef[0].run();
                }
            });
            catBtns[i] = b;
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(0, sheet.px(40), 1f);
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

                        cell.setOnClickListener(new View.OnClickListener() {
                            public void onClick(View v) {
                                sheet.dismiss();
                                try {
                                    Intent li = pm.getLaunchIntentForPackage(pkg);
                                    if (li != null) {
                                        NotifArt.noteLaunch(li);
                                        c.startActivity(li.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                                    }
                                } catch (Throwable ignored) { toast(c, "无法启动 " + label); }
                            }
                        });
                        cell.setOnLongClickListener(new View.OnLongClickListener() {
                            public boolean onLongClick(View v) {
                                openAppActionMenu(c, light, pkg, label, renderRef[0]);
                                return true;
                            }
                        });
                        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, -2, 1f);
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
        final HanModalSheet sheet = new HanModalSheet(c, label, pkg, light, 0.50f, 0.62f);
        HanDockIcons.IconKind[] icons = {
            HanDockIcons.IconKind.APPS,
            HanDockIcons.IconKind.STAR,
            HanDockIcons.IconKind.SPLIT_SCREEN,
            HanDockIcons.IconKind.SPLIT_SCREEN,
            HanDockIcons.IconKind.RADAR,
            HanDockIcons.IconKind.SETTINGS
        };
        String[] items = {
            "直接打开应用",
            isFav ? "取消收藏置顶" : "收藏置顶到快捷卡片",
            "分屏启动（左 1/3 · 与汉Space 共存）",
            "分屏启动（右 2/3 · 主屏交互）",
            "投射到仪表盘（xdja/fission）",
            "查看系统应用信息"
        };
        for (int i = 0; i < items.length; i++) {
            final int w = i;
            LinearLayout row = HanModalSheet.iconPill(c, icons[i], items[i],
                HanDesignTokens.surfaceCard(light), HanDesignTokens.textPrimary(light), HanDesignTokens.hairline(light), 13.5f);
            row.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            row.setMinimumHeight(sheet.px(48));
            row.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    sheet.dismiss();
                    if (w == 0) {
                        try {
                            Intent li = c.getPackageManager().getLaunchIntentForPackage(pkg);
                            if (li != null) {
                                NotifArt.noteLaunch(li);
                                c.startActivity(li.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                            }
                        } catch (Throwable ignored) { }
                    } else if (w == 1) {
                        boolean nowFav = HanThemeWorkshop.toggleFavoriteApp(c, pkg);
                        toast(c, nowFav ? ("已收藏置顶：" + label) : ("已取消收藏：" + label));
                        if (onFavChanged != null) onFavChanged.run();
                    } else if (w == 2) {
                        BydCarActions.launchSplitScreenPair(c, pkg, c.getPackageName());
                    } else if (w == 3) {
                        BydCarActions.launchSplitScreenPair(c, c.getPackageName(), pkg);
                    } else if (w == 4) {
                        toast(c, BydClusterHudBridge.projectAppToCluster(c, pkg).message);
                    } else {
                        try {
                            c.startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + pkg)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                        } catch (Throwable ignored) { }
                    }
                }
            });
            sheet.addSection(row, i == 0 ? 0 : 8);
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
        final String[] tabNames = {"车控与 Shizuku", "语音与大肥鱼", "导航 · HUD · 盲区", "自动化规则", "外观与悬浮窗", "账本与诊断"};
        final HanDockIcons.IconKind[] tabIcons = {
            HanDockIcons.IconKind.CAR,
            HanDockIcons.IconKind.MIC,
            HanDockIcons.IconKind.RADAR,
            HanDockIcons.IconKind.BOLT,
            HanDockIcons.IconKind.PALETTE,
            HanDockIcons.IconKind.SHIELD
        };
        final int[] curTab = {Math.max(0, Math.min(tabNames.length - 1, initialTab))};
        final boolean useRail = sheet.isLandscape();
        final LinearLayout[] navCells = new LinearLayout[tabNames.length];
        final HanDockIcons.IconView[] navIcons = new HanDockIcons.IconView[tabNames.length];
        final TextView[] navTexts = new TextView[tabNames.length];
        final Runnable[] renderRef = new Runnable[1];

        if (useRail) {
            LinearLayout rail = sheet.enableLeftRail(192);
            for (int i = 0; i < tabNames.length; i++) {
                final int idx = i;
                LinearLayout item = new LinearLayout(c);
                item.setOrientation(LinearLayout.HORIZONTAL);
                item.setGravity(Gravity.CENTER_VERTICAL);
                item.setPadding(sheet.px(12), 0, sheet.px(12), 0);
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
                        curTab[0] = idx;
                        renderRef[0].run();
                    }
                });
                navCells[i] = item;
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
                        curTab[0] = idx;
                        renderRef[0].run();
                    }
                });
                navCells[i] = item;
                navIcons[i] = iv;
                navTexts[i] = tv;
                LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(-2, sheet.px(42));
                if (i > 0) ilp.leftMargin = sheet.px(6);
                tabRow.addView(item, ilp);
            }
            hsv.addView(tabRow);
            sheet.getTopArea().addView(hsv, new LinearLayout.LayoutParams(-1, -2));
        }

        final Runnable render = new Runnable() {
            public void run() {
                for (int i = 0; i < navCells.length; i++) {
                    boolean sel = i == curTab[0];
                    navCells[i].setBackground(HanModalSheet.roundBg(c,
                        sel ? HanDesignTokens.ACCENT_PRIMARY : (useRail ? 0x00000000 : HanDesignTokens.surfaceControl(light)),
                        12, 0));
                    int fg = sel ? 0xFFFFFFFF : HanDesignTokens.textSecondary(light);
                    navIcons[i].setColor(fg);
                    navTexts[i].setTextColor(fg);
                }
                sheet.getBody().removeAllViews();
                sheet.getScrollView().scrollTo(0, 0);
                int t = curTab[0];
                if (t == 0) buildShizukuTab(c, sheet, light, act, renderRef[0]);
                else if (t == 1) buildVoiceTab(c, sheet, light, act, renderRef[0]);
                else if (t == 2) buildHudBlindSpotTab(c, sheet, light, act, renderRef[0]);
                else if (t == 3) buildAutomationTab(c, sheet, light, act, renderRef[0]);
                else if (t == 4) buildUiCapsuleTab(c, sheet, light, act, renderRef[0]);
                else buildLedgerDiagTab(c, sheet, light, act, renderRef[0]);
            }
        };
        renderRef[0] = render;
        render.run();
        sheet.show();
    }

    private static void buildShizukuTab(final Context c, HanModalSheet sheet, final boolean light, final Actions act, final Runnable refresh) {
        LinearLayout stCard = sheet.sectionCard("控车通道与 Shizuku 状态");
        boolean ready = BydShizukuBridge.isReady(c);
        boolean autoOk = BydAutoServiceClient.isConnected();
        boolean wss = BydAdbKeeper.hasWriteSecureSettings(c);
        String msg = "Shizuku：" + BydShizukuBridge.describeStatus(c)
            + "\nautoservice 直连：" + (autoOk ? "已连接（空调 / 座椅 / 车窗 / HUD / 诊断可用）" : "未连接（点击下方授权并连接）")
            + "\nADB 冷启动保活：" + (wss ? "已永久获授 WRITE_SECURE_SETTINGS" : "未固化（建议用 Shizuku 一键固化）");
        addInfoText(c, stCard, msg, light, sheet.px(8));
        LinearLayout btnRow = new LinearLayout(c);
        addToggleBtn(c, btnRow, ready ? "重新连接 autoservice" : "一键授权 Shizuku", true, light, sheet.px(46), 0, new View.OnClickListener() {
            public void onClick(View v) {
                if (!BydShizukuBridge.isInstalled(c)) { toast(c, "请先安装 Shizuku"); return; }
                if (!BydShizukuBridge.isBinderAlive()) { BydCarActions.openShizukuApp(c); return; }
                BydShizukuBridge.requestPermission(new BydShizukuBridge.PermissionCallback() {
                    public void onResult(boolean granted) {
                        if (!granted) { toast(c, "Shizuku 授权未通过"); return; }
                        toast(c, "正在固化权限并连接 autoservice…");
                        BydShizukuBridge.grantAllAndPersistViaShizuku(c, new BydShizukuBridge.GrantCallback() {
                            public void onFinished(int ok, int total, String summary) {
                                toast(c, summary);
                                new Thread(new Runnable() {
                                    public void run() { BydAutoServiceClient.ensureConnected(c); }
                                }).start();
                                if (act != null) act.onRefreshTelemetry();
                                if (refresh != null) refresh.run();
                            }
                        });
                    }
                });
            }
        });
        addNavChip(c, btnRow, "打开 BYD ADB 菜单", sheet.px(8), sheet.px(46), light, new View.OnClickListener() {
            public void onClick(View v) {
                if (!BydCarActions.openAdbSettings(c)) toast(c, "未找到 BYD 工程调试 ADB 入口");
            }
        });
        LinearLayout.LayoutParams brlp = new LinearLayout.LayoutParams(-1, -2);
        brlp.topMargin = sheet.px(10);
        stCard.addView(btnRow, brlp);
        sheet.addSection(stCard, 0);

        LinearLayout demoCard = sheet.sectionCard("仿真调试与权限向导");
        LinearLayout dRow = new LinearLayout(c);
        addNavChip(c, dRow, "切换演示模式 (关 / P / D)", 0, sheet.px(46), light, new View.OnClickListener() {
            public void onClick(View v) {
                if (act != null) act.onCycleDemoMode();
                if (refresh != null) refresh.run();
            }
        });
        addNavChip(c, dRow, "打开 4 页权限向导", sheet.px(8), sheet.px(46), light, new View.OnClickListener() {
            public void onClick(View v) {
                sheet.dismiss();
                if (act != null) act.onOpenSetupWizard();
            }
        });
        LinearLayout.LayoutParams drlp = new LinearLayout.LayoutParams(-1, -2);
        drlp.topMargin = sheet.px(10);
        demoCard.addView(dRow, drlp);
        sheet.addSection(demoCard, 12);
    }

    private static void buildVoiceTab(final Context c, HanModalSheet sheet, final boolean light, final Actions act, final Runnable refresh) {
        final DshGoProviders.Config cfg = DshGoProviders.loadConfig(c);
        LinearLayout vCard = sheet.sectionCard("语音引擎与大模型配置");
        String curModeLabel = DshGoVoiceEngine.MODE_REALTIME_WS.equals(cfg.voiceMode) ? "实时全双工 (StepAudio 3)"
            : DshGoVoiceEngine.MODE_HYBRID.equals(cfg.voiceMode) ? "纯本地 ASR / 混合"
            : "自动降级 (优先实时)";
        addInfoText(c, vCard, "当前语音模式：" + curModeLabel
            + "\n当前对话后端：" + cfg.mode + (cfg.hasApiKey() ? "（已配置密钥）" : "（离线快捷模式，无需密钥）")
            + "\n唤醒词：" + c.getSharedPreferences(DshGoProviders.PREF_FILE, Context.MODE_PRIVATE)
                .getString(DshGoProviders.PREF_WAKE_WORD, DshGoWakeWordMatcher.DEFAULT_WAKE_WORD), light, sheet.px(8));
        LinearLayout r1 = new LinearLayout(c);
        final String[] modes = {DshGoVoiceEngine.MODE_AUTO, DshGoVoiceEngine.MODE_REALTIME_WS, DshGoVoiceEngine.MODE_HYBRID};
        final String[] labels = {"自动降级", "实时全双工", "本地 ASR"};
        for (int i = 0; i < modes.length; i++) {
            final String m = modes[i];
            addToggleBtn(c, r1, labels[i], m.equals(cfg.voiceMode), light, sheet.px(46), i == 0 ? 0 : sheet.px(8), new View.OnClickListener() {
                public void onClick(View v) {
                    DshGoProviders.Config nc = DshGoProviders.loadConfig(c);
                    nc.voiceMode = m;
                    DshGoProviders.saveConfig(c, nc);
                    if (act != null) act.onReloadVoiceSettings();
                    if (refresh != null) refresh.run();
                }
            });
        }
        LinearLayout.LayoutParams r1lp = new LinearLayout.LayoutParams(-1, -2);
        r1lp.topMargin = sheet.px(10);
        vCard.addView(r1, r1lp);

        LinearLayout r2 = new LinearLayout(c);
        addNavChip(c, r2, "自定义唤醒词", 0, sheet.px(46), light, new View.OnClickListener() {
            public void onClick(View v) {
                if (act != null) act.onOpenWakeCustomizer();
            }
        });
        addNavChip(c, r2, "大肥鱼形象与皮肤", sheet.px(8), sheet.px(46), light, new View.OnClickListener() {
            public void onClick(View v) {
                if (act != null) act.onOpenAvatarMenu();
            }
        });
        addNavChip(c, r2, "大模型与语音 API 配置", sheet.px(8), sheet.px(46), light, new View.OnClickListener() {
            public void onClick(View v) {
                openAiApiConfigSheet(c, light, act, refresh);
            }
        });
        LinearLayout.LayoutParams r2lp = new LinearLayout.LayoutParams(-1, -2);
        r2lp.topMargin = sheet.px(8);
        vCard.addView(r2, r2lp);

        LinearLayout r3 = new LinearLayout(c);
        addNavChip(c, r3, "打开 DSHGO 对话面板", 0, sheet.px(44), light, new View.OnClickListener() {
            public void onClick(View v) {
                sheet.dismiss();
                if (act != null) act.onOpenDshGoPanel();
            }
        });
        LinearLayout.LayoutParams r3lp = new LinearLayout.LayoutParams(-1, -2);
        r3lp.topMargin = sheet.px(8);
        vCard.addView(r3, r3lp);
        sheet.addSection(vCard, 0);
    }

    /** Native HanModalSheet for configuring LLM provider, API key, StepAudio 3 key & voice (P1 #7). */
    private static void openAiApiConfigSheet(final Context c, final boolean light, final Actions act, final Runnable refresh) {
        final HanModalSheet sheet = new HanModalSheet(c, "大模型与 StepAudio 3 配置",
            "配置对话模型渠道、API Key 与实时语音音色", light, 0.78f, 0.84f);
        final DshGoProviders.Config cfg = DshGoProviders.loadConfig(c);
        final String[] selMode = {cfg.mode != null ? cfg.mode : DshGoProviders.MODE_OFFLINE};
        final String[] selProv = {cfg.providerId != null ? cfg.providerId : "deepseek"};
        final String[] selVoice = {cfg.realtimeVoice != null && cfg.realtimeVoice.length() > 0
            ? cfg.realtimeVoice : DshGoProviders.DEFAULT_REALTIME_VOICE};

        final EditText baseEt = styledInput(c, sheet, light, "API Base URL（留空使用渠道默认）", cfg.baseUrl, false);
        final EditText modelEt = styledInput(c, sheet, light, "模型名称（如 deepseek-chat / qwen-plus）", cfg.model, false);
        final EditText keyEt = styledInput(c, sheet, light, "LLM API Key（sk-...）", cfg.apiKey, true);
        final EditText rtKeyEt = styledInput(c, sheet, light, "StepAudio 3 Realtime API Key（可选）", cfg.realtimeApiKey, true);

        final Runnable[] renderRef = new Runnable[1];
        final Runnable render = new Runnable() {
            public void run() {
                sheet.getBody().removeAllViews();

                LinearLayout mCard = sheet.sectionCard("1. 对话后端模式");
                LinearLayout mRow = new LinearLayout(c);
                final String[] mIds = {DshGoProviders.MODE_OFFLINE, DshGoProviders.MODE_EMBEDDED, DshGoProviders.MODE_REMOTE};
                final String[] mLbls = {"离线快捷（免密钥）", "直连云端大模型", "远程 DSH-Go 主机"};
                for (int i = 0; i < mIds.length; i++) {
                    final String mid = mIds[i];
                    addToggleBtn(c, mRow, mLbls[i], mid.equals(selMode[0]), light, sheet.px(44), i == 0 ? 0 : sheet.px(8), new View.OnClickListener() {
                        public void onClick(View v) { selMode[0] = mid; renderRef[0].run(); }
                    });
                }
                LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(-1, -2);
                mlp.topMargin = sheet.px(8);
                mCard.addView(mRow, mlp);
                sheet.addSection(mCard, 0);

                LinearLayout pCard = sheet.sectionCard("2. 大模型渠道预设");
                int cols = 3;
                for (int i = 0; i < DshGoProviders.PRESETS.length; i += cols) {
                    LinearLayout row = new LinearLayout(c);
                    for (int j = 0; j < cols; j++) {
                        int idx = i + j;
                        if (idx >= DshGoProviders.PRESETS.length) {
                            row.addView(new View(c), new LinearLayout.LayoutParams(0, 1, 1f));
                            continue;
                        }
                        final String[] pr = DshGoProviders.PRESETS[idx];
                        addToggleBtn(c, row, pr[1], pr[0].equals(selProv[0]), light, sheet.px(42), j == 0 ? 0 : sheet.px(6), new View.OnClickListener() {
                            public void onClick(View v) {
                                selProv[0] = pr[0];
                                if (pr[2].length() > 0) baseEt.setText(pr[2]);
                                if (pr[3].length() > 0) modelEt.setText(pr[3]);
                                renderRef[0].run();
                            }
                        });
                    }
                    LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(-1, -2);
                    rlp.topMargin = sheet.px(6);
                    pCard.addView(row, rlp);
                }
                sheet.addSection(pCard, 12);

                LinearLayout kCard = sheet.sectionCard("3. 接口地址、模型与密钥");
                attachSingleParent(kCard, baseEt, sheet.px(44), sheet.px(8));
                attachSingleParent(kCard, modelEt, sheet.px(44), sheet.px(8));
                attachSingleParent(kCard, keyEt, sheet.px(44), sheet.px(8));
                attachSingleParent(kCard, rtKeyEt, sheet.px(44), sheet.px(8));
                sheet.addSection(kCard, 12);

                LinearLayout vCard2 = sheet.sectionCard("4. StepAudio 3 实时语音音色");
                for (int i = 0; i < DshGoProviders.STEPFUN_VOICES.length; i += 2) {
                    LinearLayout row = new LinearLayout(c);
                    for (int j = 0; j < 2 && (i + j) < DshGoProviders.STEPFUN_VOICES.length; j++) {
                        final String[] vr = DshGoProviders.STEPFUN_VOICES[i + j];
                        addToggleBtn(c, row, vr[1], vr[0].equals(selVoice[0]), light, sheet.px(42), j == 0 ? 0 : sheet.px(8), new View.OnClickListener() {
                            public void onClick(View v) { selVoice[0] = vr[0]; renderRef[0].run(); }
                        });
                    }
                    LinearLayout.LayoutParams vlp = new LinearLayout.LayoutParams(-1, -2);
                    vlp.topMargin = sheet.px(6);
                    vCard2.addView(row, vlp);
                }
                sheet.addSection(vCard2, 12);

                TextView save = HanModalSheet.pill(c, "保存模型与语音配置", HanDesignTokens.ACCENT_PRIMARY, 0xFFFFFFFF, 13.5f);
                save.setMinimumHeight(sheet.px(48));
                save.setOnClickListener(new View.OnClickListener() {
                    public void onClick(View v) {
                        DshGoProviders.Config nc = DshGoProviders.loadConfig(c);
                        nc.mode = selMode[0];
                        nc.providerId = selProv[0];
                        nc.baseUrl = baseEt.getText().toString().trim();
                        nc.model = modelEt.getText().toString().trim();
                        nc.apiKey = keyEt.getText().toString().trim();
                        nc.realtimeApiKey = rtKeyEt.getText().toString().trim();
                        nc.realtimeVoice = selVoice[0];
                        DshGoProviders.saveConfig(c, nc);
                        DshGoService.reloadConfig(c);
                        if (act != null) act.onReloadVoiceSettings();
                        toast(c, "已保存模型与 StepAudio 3 语音配置");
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

    private static EditText styledInput(Context c, HanModalSheet sheet, boolean light, String hint, String value, boolean secret) {
        EditText et = new EditText(c);
        et.setSingleLine(true);
        et.setHint(hint);
        et.setHintTextColor(HanDesignTokens.textMuted(light));
        et.setTextColor(HanDesignTokens.textPrimary(light));
        if (secret) et.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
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

    private static void buildHudBlindSpotTab(final Context c, HanModalSheet sheet, final boolean light, final Actions act, final Runnable refresh) {
        final boolean hudOn = BydClusterHudBridge.isHudSyncEnabled(c);
        LinearLayout hCard = sheet.sectionCard("原车 W-HUD 抬头显示与仪表盘投射（DEV=1007）");
        BydClusterHudBridge.DisplayCandidate cd = BydClusterHudBridge.detectClusterDisplay(c);
        addInfoText(c, hCard, "副屏仪表检测：" + (cd != null ? (cd.name + " (ID=" + cd.displayId + ")") : "未检测到 xdja/fission 仪表投射面"), light, sheet.px(8));
        LinearLayout hr = new LinearLayout(c);
        addToggleBtn(c, hr, hudOn ? "W-HUD 同步：开" : "W-HUD 同步：关", hudOn, light, sheet.px(46), 0, new View.OnClickListener() {
            public void onClick(View v) {
                BydClusterHudBridge.setHudSyncEnabled(c, !hudOn);
                BydHal.OpResult r = BydClusterHudBridge.setHudMasterSwitch(c, !hudOn);
                toast(c, r.message);
                if (refresh != null) refresh.run();
            }
        });
        addNavChip(c, hr, "P 挡测试 W-HUD", sheet.px(8), sheet.px(46), light, new View.OnClickListener() {
            public void onClick(View v) {
                BydHal.OpResult r = BydClusterHudBridge.testHudInPark(c, BydHal.readSnapshot(c));
                toast(c, r.message);
            }
        });
        addNavChip(c, hr, "投射高德到仪表", sheet.px(8), sheet.px(46), light, new View.OnClickListener() {
            public void onClick(View v) {
                toast(c, BydClusterHudBridge.projectAppToCluster(c, "com.autonavi.amapauto").message);
            }
        });
        LinearLayout.LayoutParams hrlp = new LinearLayout.LayoutParams(-1, -2);
        hrlp.topMargin = sheet.px(10);
        hCard.addView(hr, hrlp);
        sheet.addSection(hCard, 0);

        final boolean bsOn = BydBlindSpotController.isEnabled(c);
        final boolean bsAvm = BydBlindSpotController.isAutoAvmEnabled(c);
        LinearLayout bCard = sheet.sectionCard("打转向灯盲区辅助（1200ms 闪烁防抖）");
        LinearLayout br = new LinearLayout(c);
        addToggleBtn(c, br, bsOn ? "盲区提示卡：开" : "盲区提示卡：关", bsOn, light, sheet.px(46), 0, new View.OnClickListener() {
            public void onClick(View v) {
                BydBlindSpotController.setEnabled(c, !bsOn);
                if (refresh != null) refresh.run();
            }
        });
        addToggleBtn(c, br, bsAvm ? "自动调360侧视：开" : "自动调360侧视：关", bsAvm, light, sheet.px(46), sheet.px(8), new View.OnClickListener() {
            public void onClick(View v) {
                BydBlindSpotController.setAutoAvmEnabled(c, !bsAvm);
                if (refresh != null) refresh.run();
            }
        });
        LinearLayout.LayoutParams brlp = new LinearLayout.LayoutParams(-1, -2);
        brlp.topMargin = sheet.px(10);
        bCard.addView(br, brlp);
        LinearLayout pr = new LinearLayout(c);
        addNavChip(c, pr, "预览左转向卡片", 0, sheet.px(44), light, new View.OnClickListener() {
            public void onClick(View v) { BydBlindSpotController.preview(c, BydBlindSpotController.SIDE_LEFT); }
        });
        addNavChip(c, pr, "预览右转向卡片", sheet.px(8), sheet.px(44), light, new View.OnClickListener() {
            public void onClick(View v) { BydBlindSpotController.preview(c, BydBlindSpotController.SIDE_RIGHT); }
        });
        LinearLayout.LayoutParams prlp = new LinearLayout.LayoutParams(-1, -2);
        prlp.topMargin = sheet.px(8);
        bCard.addView(pr, prlp);
        sheet.addSection(bCard, 12);
    }

    private static void buildAutomationTab(final Context c, HanModalSheet sheet, final boolean light, final Actions act, final Runnable refresh) {
        final BydAutomationEngine eng = BydAutomationEngine.getInstance(c);
        final boolean volPause = BydAutomationEngine.isVolumeKnobPauseEnabled(c);

        LinearLayout topCard = sheet.sectionCard("WHEN → THEN 自动化引擎（安全限速门控）");
        LinearLayout tr = new LinearLayout(c);
        addIconBtn(c, tr, HanDockIcons.IconKind.PLUS, "新建规则", true, light, sheet.px(46), 0, new View.OnClickListener() {
            public void onClick(View v) { openNewRuleSheet(c, light, eng, refresh); }
        });
        addToggleBtn(c, tr, volPause ? "音量旋钮改暂停：开" : "音量旋钮改暂停：关", volPause, light, sheet.px(46), sheet.px(8), new View.OnClickListener() {
            public void onClick(View v) {
                BydAutomationEngine.setVolumeKnobPauseEnabled(c, !volPause);
                if (refresh != null) refresh.run();
            }
        });
        LinearLayout.LayoutParams trlp = new LinearLayout.LayoutParams(-1, -2);
        trlp.topMargin = sheet.px(10);
        topCard.addView(tr, trlp);
        sheet.addSection(topCard, 0);

        List<BydAutomationEngine.Rule> rules = eng.getRules();
        for (int i = 0; i < rules.size(); i++) {
            final BydAutomationEngine.Rule r = rules.get(i);
            LinearLayout rc = sheet.sectionCard(r.name + (r.fireCount > 0 ? " · 已触发 " + r.fireCount + " 次" : ""));
            addInfoText(c, rc, r.describeSummary(), light, sheet.px(6));
            LinearLayout actions = new LinearLayout(c);
            addToggleBtn(c, actions, r.enabled ? "已启用" : "已停用", r.enabled, light, sheet.px(42), 0, new View.OnClickListener() {
                public void onClick(View v) {
                    eng.toggleRule(c, r.id, !r.enabled);
                    if (refresh != null) refresh.run();
                }
            });
            addNavChip(c, actions, "试运行", sheet.px(8), sheet.px(42), light, new View.OnClickListener() {
                public void onClick(View v) {
                    toast(c, eng.dryRun(c, r));
                    if (act != null) act.onRefreshTelemetry();
                    if (refresh != null) refresh.run();
                }
            });
            addNavChip(c, actions, "删除", sheet.px(8), sheet.px(42), light, new View.OnClickListener() {
                public void onClick(View v) {
                    eng.deleteRule(c, r.id);
                    if (refresh != null) refresh.run();
                }
            });
            LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(-1, -2);
            alp.topMargin = sheet.px(8);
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

    private static void buildUiCapsuleTab(final Context c, HanModalSheet sheet, final boolean light, final Actions act, final Runnable refresh) {
        final boolean capOn = HanFloatingCapsuleService.isEnabled(c);
        final String curFloatMode = HanFloatingCapsuleService.getDisplayMode(c);
        LinearLayout cCard = sheet.sectionCard("全局灵动悬浮引擎（R 挡倒车自动隐藏 · 绝不遮挡 360° 影像）");
        addInfoText(c, cCard, "切到原生高德、视频或其他应用时自动浮现；支持三形态一键切换，长按悬浮窗亦可随时切换形态。", light, sheet.px(8));
        LinearLayout cr = new LinearLayout(c);
        addToggleBtn(c, cr, capOn ? "悬浮引擎：已启用" : "悬浮引擎：已关闭", capOn, light, sheet.px(46), 0, new View.OnClickListener() {
            public void onClick(View v) {
                if (!capOn && !HanFloatingCapsuleService.canDrawOverlay(c)) {
                    toast(c, "请先授予「显示在其他应用上层」悬浮窗权限");
                    try {
                        c.startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + c.getPackageName())).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                    } catch (Throwable ignored) { }
                    return;
                }
                HanFloatingCapsuleService.setEnabled(c, !capOn);
                if (act != null) act.onRefreshTelemetry();
                if (refresh != null) refresh.run();
            }
        });
        addIconBtn(c, cr, HanDockIcons.IconKind.PALETTE, "主题 · 壁纸 · 性能", false, light, sheet.px(46), sheet.px(8), new View.OnClickListener() {
            public void onClick(View v) { if (act != null) act.onOpenWallpaperPicker(); }
        });
        addIconBtn(c, cr, HanDockIcons.IconKind.TOOLBOX, "车主工具箱", false, light, sheet.px(46), sheet.px(8), new View.OnClickListener() {
            public void onClick(View v) { if (act != null) act.onOpenToolbox(); }
        });
        LinearLayout.LayoutParams crlp = new LinearLayout.LayoutParams(-1, -2);
        crlp.topMargin = sheet.px(10);
        cCard.addView(cr, crlp);

        LinearLayout mr = new LinearLayout(c);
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
        for (int i = 0; i < fModes.length; i++) {
            final String fm = fModes[i];
            addIconBtn(c, mr, fIcons[i], fLabels[i], fm.equals(curFloatMode), light, sheet.px(44), i == 0 ? 0 : sheet.px(8), new View.OnClickListener() {
                public void onClick(View v) {
                    HanFloatingCapsuleService.setDisplayMode(c, fm);
                    toast(c, "悬浮形态已切至：" + HanFloatingCapsuleService.modeLabel(fm));
                    if (act != null) act.onRefreshTelemetry();
                    if (refresh != null) refresh.run();
                }
            });
        }
        LinearLayout.LayoutParams mrlp = new LinearLayout.LayoutParams(-1, -2);
        mrlp.topMargin = sheet.px(8);
        cCard.addView(mr, mrlp);
        sheet.addSection(cCard, 0);

        LinearLayout lCard = sheet.sectionCard("座舱布局 DIY、龙颜车模与防丢行程开机延时");
        addInfoText(c, lCard, "性能档位：" + HanThemeWorkshop.perfModeLabel(HanThemeWorkshop.getPerfMode(c))
            + " · DiLink 开机安全延时：" + HanThemeWorkshop.getBootDelaySec(c) + " 秒", light, sheet.px(8));
        LinearLayout lr = new LinearLayout(c);
        addNavChip(c, lr, "7 套布局预设", 0, sheet.px(46), light, new View.OnClickListener() {
            public void onClick(View v) { openPresetSheet(c, light, act); }
        });
        addIconBtn(c, lr, HanDockIcons.IconKind.LAYERS, "卡片自由工坊", false, light, sheet.px(46), sheet.px(8), new View.OnClickListener() {
            public void onClick(View v) { if (act != null) act.onOpenCardStudio(); }
        });
        addNavChip(c, lr, "切换 P/D 智适应", sheet.px(8), sheet.px(46), light, new View.OnClickListener() {
            public void onClick(View v) { if (act != null) act.onToggleAutoDriveLayout(); }
        });
        LinearLayout.LayoutParams lrlp = new LinearLayout.LayoutParams(-1, -2);
        lrlp.topMargin = sheet.px(10);
        lCard.addView(lr, lrlp);
        sheet.addSection(lCard, 12);

        // DEC-03: Visual Performance & Compatible Snapshot Blur Toggle (Bypass RenderEffect on API 31+ emulators/GPUs)
        final boolean compatBlur = HanThemeWorkshop.isCompatSnapshotBlurEnabled(c);
        LinearLayout blurCard = sheet.sectionCard("视觉性能与毛玻璃渲染引擎");
        addInfoText(c, blurCard, "当前路径：" + HanThemeWorkshop.blurEngineStatusLabel(c)
            + "\n开启「兼容快照模糊」后将在 Android 12/13+ 上绕过硬件 RenderEffect，改用 1/8 盒式快照模糊，避免部分模拟器或非标准 GPU 渲染偏差。",
            light, sheet.px(8));
        LinearLayout br = new LinearLayout(c);
        addToggleBtn(c, br, compatBlur ? "兼容快照模糊（绕过 RenderEffect）：开" : "兼容快照模糊（绕过 RenderEffect）：关",
            compatBlur, light, sheet.px(48), 0, new View.OnClickListener() {
                public void onClick(View v) {
                    boolean next = !compatBlur;
                    if (act != null) act.onToggleCompatSnapshotBlur(next);
                    else HanThemeWorkshop.setCompatSnapshotBlurEnabled(c, next);
                    toast(c, next ? "已切换至兼容快照模糊（绕过 RenderEffect）" : "已切回默认毛玻璃渲染策略");
                    if (refresh != null) refresh.run();
                }
            });
        LinearLayout.LayoutParams brlp = new LinearLayout.LayoutParams(-1, -2);
        brlp.topMargin = sheet.px(10);
        blurCard.addView(br, brlp);
        sheet.addSection(blurCard, 12);
    }

    private static void buildLedgerDiagTab(final Context c, HanModalSheet sheet, final boolean light, final Actions act, final Runnable refresh) {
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
        addNavChip(c, prRow, "同步 BMS energydata", 0, sheet.px(46), light, new View.OnClickListener() {
            public void onClick(View v) {
                BydEnergyDataSync.SyncResult r = BydEnergyDataSync.syncNow(c);
                toast(c, r.message);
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
                toast(c, r.ok ? ("扫描完成：" + r.respondingCount + "/" + r.totalCount + " 响应正常") : r.blockedReason);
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
        final EditText urlEt = styledInput(c, sheet, light, "https://qyapi.weixin.qq.com/cgi-bin/webhook/send?key=...", curUrl, false);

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
                            toast(c, "URL 未通过 SSRF 安全校验（公网须 HTTPS，禁止回环地址）");
                            return;
                        }
                        SharedPreferences.Editor ed = HanPrefs.edit(c);
                        if (ed != null) {
                            ed.putString(BydSentryTelemetry.PREF_WEBHOOK_URL, u);
                            ed.putString(BydSentryTelemetry.PREF_WEBHOOK_TYPE, selType[0]);
                            ed.apply();
                        }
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
                    toast(c, "已更新油电单价");
                    sheet.dismiss();
                    if (refresh != null) refresh.run();
                } catch (Throwable ignored) { toast(c, "请输入有效数字"); }
            }
        });
        sheet.addSection(save, 14);
        sheet.show();
    }

    private static String channelStatusText(Context c) {
        if (BydHal.isDemoMode(c)) return "当前通道 · 演示沙盒模式（模拟汉 DM-i 数据）";
        if (BydAutoServiceClient.isConnected()) return "当前通道 · Shizuku autoservice 直连（UID 2000）";
        if (BydShizukuBridge.isReady(c)) return "当前通道 · Shizuku 已授权，点击按钮将自动建立直连";
        return "当前通道 · 受限只读（请授权 Shizuku 以控制实车空调与车身）";
    }

    private static String seatLabel(int lv) {
        return lv <= 0 ? "关" : lv == 1 ? "低档" : "高档";
    }

    private static void addInfoText(Context c, LinearLayout parent, String text, boolean light, int topPx) {
        TextView t = HanModalSheet.tv(c, text, 12.5f, HanDesignTokens.textSecondary(light), false);
        t.setLineSpacing(5f, 1.06f);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = topPx;
        parent.addView(t, lp);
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
