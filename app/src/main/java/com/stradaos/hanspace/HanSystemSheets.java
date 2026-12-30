package com.stradaos.hanspace;

import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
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
import android.view.ViewGroup;
import android.widget.CheckBox;
import android.widget.EditText;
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
 * Native Fluid Glass sheets replacing raw AlertDialogs and legacy StradaOS grey/red screens:
 * 1) Control Center Grid (•••)
 * 2) Climate & Seat Comfort Drawer (with live Shizuku/SDK channel & inline error feedback)
 * 3) AutoNavi Navigation Sheet (editable Home/Company, EV charger, 1:2 split, W-HUD, Cluster)
 * 4) Categorized App Center (search, category tabs, long-press split-screen & cluster projection)
 * 5) 6-Tab Native HanSpace Settings & BYDMate Hub (Shizuku, Voice, HUD/Blind-Spot, Automation, UI/Capsule, Ledger/Diagnostics)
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
    }

    private HanSystemSheets() { }

    // ───────────────────────── 1. Control Center Grid ─────────────────────────

    public static void openControlCenter(final Context c, final boolean light, boolean mapBackdrop,
                                         boolean autoDrive, String demoLabel, final Actions act) {
        final HanModalSheet sheet = new HanModalSheet(c, "汉Space 控制中心",
            "快捷切换背景、布局、授权与仿真模式", light, 0.72f, 0.72f);

        String[] titles = {
            mapBackdrop ? "背景：高德地图" : "背景：动态壁纸",
            "布局预设",
            autoDrive ? "智适应布局：开" : "智适应布局：关",
            "大肥鱼形象",
            "壁纸与视频",
            "6页完整设置",
            "Shizuku/权限向导",
            "BYD ADB 菜单",
            demoLabel,
            "完整智能副驾",
            "汉DM-i 车控舱",
            "返回原车桌面"
        };
        String[] subs = {
            mapBackdrop ? "点击切至动态壁纸" : "点击切回全屏高德",
            "6 套座舱布局一键切",
            "P 挡休憩 / D 挡驾驶",
            "立绘 / Q版 / 自定义",
            "4 动态 + 9 高清 + 视频",
            "自动化/HUD/盲区/账本",
            "一键授权与保活",
            "免 QuickShortcutMaker",
            "切换 P/D 仿真测试",
            "展开 DSHGO 面板",
            "三电/胎压/门窗总览",
            "退出汉Space 回到原车"
        };

        LinearLayout grid = new LinearLayout(c);
        grid.setOrientation(LinearLayout.VERTICAL);
        for (int i = 0; i < titles.length; i += 2) {
            LinearLayout row = new LinearLayout(c);
            row.setOrientation(LinearLayout.HORIZONTAL);
            for (int j = 0; j < 2 && (i + j) < titles.length; j++) {
                final int idx = i + j;
                LinearLayout tile = new LinearLayout(c);
                tile.setOrientation(LinearLayout.VERTICAL);
                tile.setPadding(sheet.px(14), sheet.px(12), sheet.px(14), sheet.px(12));
                tile.setBackground(HanModalSheet.roundBg(c, light ? 0x140F235E : 0x1F203A66, 16, light ? 0x1E0F235E : 0x386EB8FF));
                tile.addView(HanModalSheet.tv(c, titles[idx], 13.5f, light ? 0xFF0E1D3B : 0xFFFFFFFF, true));
                TextView st = HanModalSheet.tv(c, subs[idx], 11f, light ? 0xFF536C8F : 0xB8CFE6FF, false);
                LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-1, -2);
                slp.topMargin = sheet.px(3);
                tile.addView(st, slp);
                tile.setOnClickListener(new View.OnClickListener() {
                    public void onClick(View v) {
                        sheet.dismiss();
                        if (idx == 0 && act != null) act.onToggleMapBackdrop();
                        else if (idx == 1) openPresetSheet(c, light, act);
                        else if (idx == 2 && act != null) act.onToggleAutoDriveLayout();
                        else if (idx == 3 && act != null) act.onOpenAvatarMenu();
                        else if (idx == 4 && act != null) act.onOpenWallpaperPicker();
                        else if (idx == 5) openSettingsSheet(c, light, 0, act);
                        else if (idx == 6 && act != null) act.onOpenSetupWizard();
                        else if (idx == 7) {
                            if (!BydCarActions.openAdbSettings(c)) toast(c, "未找到 BYD 工程调试 ADB 入口");
                        } else if (idx == 8 && act != null) act.onCycleDemoMode();
                        else if (idx == 9 && act != null) act.onOpenDshGoPanel();
                        else if (idx == 10 && act != null) act.onOpenBydCockpit();
                        else if (idx == 11 && act != null) act.onReturnFactoryHome();
                    }
                });
                LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, -2, 1f);
                if (j > 0) tlp.leftMargin = sheet.px(10);
                row.addView(tile, tlp);
            }
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(-1, -2);
            if (i > 0) rlp.topMargin = sheet.px(10);
            grid.addView(row, rlp);
        }
        sheet.addSection(grid, 0);
        sheet.show();
    }

    public static void openPresetSheet(final Context c, final boolean light, final Actions act) {
        final HanModalSheet sheet = new HanModalSheet(c, "选择座舱布局预设", "实时切换并自动保存", light, 0.56f, 0.68f);
        String[][] presets = {
            {CockpitLayoutSpec.PRESET_DEFAULT, "基础三栏（方案 A · 默认）", "全屏 3D 高德 + 左右磨砂悬浮卡"},
            {CockpitLayoutSpec.PRESET_PARKED_LOUNGE, "驻车休憩（壁纸 + 大肥鱼）", "动态壁纸、天气、大肥鱼陪伴"},
            {CockpitLayoutSpec.PRESET_NAV_FOCUS, "导航优先", "极宽地图视野 + 精简副驾卡"},
            {CockpitLayoutSpec.PRESET_PILOT_COMPANION, "大肥鱼伴驾", "放大立绘互动区与实时对话"},
            {CockpitLayoutSpec.PRESET_MUSIC_THEATER, "音乐剧场", "大幅居中歌词与唱片光晕"},
            {CockpitLayoutSpec.PRESET_EV_GEEK, "极客三电", "SOC/油电里程/胎压/哨兵聚合"},
            {"__UNDO__", "撤销上一步布局", "恢复上一个保存的布局快照"}
        };
        for (int i = 0; i < presets.length; i++) {
            final String pid = presets[i][0];
            LinearLayout row = new LinearLayout(c);
            row.setOrientation(LinearLayout.VERTICAL);
            row.setPadding(sheet.px(14), sheet.px(12), sheet.px(14), sheet.px(12));
            row.setBackground(HanModalSheet.roundBg(c, light ? 0x120F235E : 0x1BFFFFFF, 14, light ? 0x1C0F235E : 0x2E88CCFF));
            row.addView(HanModalSheet.tv(c, presets[i][1], 14, light ? 0xFF0E1D3B : 0xFFFFFFFF, true));
            TextView sub = HanModalSheet.tv(c, presets[i][2], 11.5f, light ? 0xFF536C8F : 0xB8CFE6FF, false);
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-1, -2);
            slp.topMargin = sheet.px(2);
            row.addView(sub, slp);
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
            channelStatusText(c), light, 0.78f, 0.80f);
        final TextView resultBar = HanModalSheet.tv(c, "点击任意按钮立即下发，结果将在此完整显示", 12,
            light ? 0xFF28466E : 0xFF7CE0FF, true);
        resultBar.setPadding(sheet.px(12), sheet.px(8), sheet.px(12), sheet.px(8));
        resultBar.setBackground(HanModalSheet.roundBg(c, light ? 0x12186AE0 : 0x26186AE0, 12, 0x4438BDF8));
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
                addToggleBtn(c, row1, acOn ? "A/C 已开启" : "A/C 已关闭", acOn, light, sheet.px(44), 0, new View.OnClickListener() {
                    public void onClick(View v) { showOp(resultBar, BydHal.setAcPower(c, !acOn), act, rebuildHolder[0]); }
                });
                addToggleBtn(c, row1, autoMode ? "AUTO 自动" : "手动模式", autoMode, light, sheet.px(44), sheet.px(8), new View.OnClickListener() {
                    public void onClick(View v) { showOp(resultBar, BydHal.setAcControlMode(c, autoMode ? 1 : 0), act, rebuildHolder[0]); }
                });
                addToggleBtn(c, row1, recirc ? "内循环" : "外循环", recirc, light, sheet.px(44), sheet.px(8), new View.OnClickListener() {
                    public void onClick(View v) { showOp(resultBar, BydHal.setAcCycle(c, !recirc), act, rebuildHolder[0]); }
                });
                LinearLayout.LayoutParams r1lp = new LinearLayout.LayoutParams(-1, -2);
                r1lp.topMargin = sheet.px(8);
                modeCard.addView(row1, r1lp);

                LinearLayout row2 = new LinearLayout(c);
                addToggleBtn(c, row2, "前除霜", defF, light, sheet.px(40), 0, new View.OnClickListener() {
                    public void onClick(View v) { showOp(resultBar, BydHal.setAcDefrost(c, true, !defF), act, rebuildHolder[0]); }
                });
                addToggleBtn(c, row2, "后除霜", defR, light, sheet.px(40), sheet.px(8), new View.OnClickListener() {
                    public void onClick(View v) { showOp(resultBar, BydHal.setAcDefrost(c, false, !defR), act, rebuildHolder[0]); }
                });
                final boolean purOn = s != null && Boolean.TRUE.equals(s.pm25PowerOn);
                addToggleBtn(c, row2, purOn ? "绿净净化中" : "绿净净化", purOn, light, sheet.px(40), sheet.px(8), new View.OnClickListener() {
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
                trLp.topMargin = sheet.px(8);
                tempCard.addView(tRow, trLp);
                sheet.addSection(tempCard, 10);

                // Fan speed 1..7
                LinearLayout windCard = sheet.sectionCard("风量调节（当前 " + wind + " 档 · Shizuku 直写 fid 501219340）");
                LinearLayout wRow = new LinearLayout(c);
                for (int lv = 1; lv <= 7; lv++) {
                    final int target = lv;
                    addToggleBtn(c, wRow, String.valueOf(lv), wind == lv, light, sheet.px(42), lv == 1 ? 0 : sheet.px(6), new View.OnClickListener() {
                        public void onClick(View v) { showOp(resultBar, BydHal.setAcWindLevel(c, target), act, rebuildHolder[0]); }
                    });
                }
                LinearLayout.LayoutParams wlLp = new LinearLayout.LayoutParams(-1, -2);
                wlLp.topMargin = sheet.px(8);
                windCard.addView(wRow, wlLp);
                sheet.addSection(windCard, 10);

                // Seats & steering wheel
                LinearLayout seatCard = sheet.sectionCard("座椅通风 / 加热与方向盘加热");
                final int dV = s != null && s.driverVent != null ? s.driverVent.intValue() : 0;
                final int dH = s != null && s.driverHeat != null ? s.driverHeat.intValue() : 0;
                final int pV = s != null && s.passVent != null ? s.passVent.intValue() : 0;
                final int pH = s != null && s.passHeat != null ? s.passHeat.intValue() : 0;
                final boolean stH = s != null && Boolean.TRUE.equals(s.steeringHeat);
                LinearLayout s1 = new LinearLayout(c);
                addToggleBtn(c, s1, "主驾通风：" + seatLabel(dV), dV > 0, light, sheet.px(42), 0, new View.OnClickListener() {
                    public void onClick(View v) { showOp(resultBar, BydHal.setSeatComfort(c, 1, false, (dV + 1) % 3), act, rebuildHolder[0]); }
                });
                addToggleBtn(c, s1, "主驾加热：" + seatLabel(dH), dH > 0, light, sheet.px(42), sheet.px(8), new View.OnClickListener() {
                    public void onClick(View v) { showOp(resultBar, BydHal.setSeatComfort(c, 1, true, (dH + 1) % 3), act, rebuildHolder[0]); }
                });
                LinearLayout.LayoutParams s1lp = new LinearLayout.LayoutParams(-1, -2);
                s1lp.topMargin = sheet.px(8);
                seatCard.addView(s1, s1lp);

                LinearLayout s2 = new LinearLayout(c);
                addToggleBtn(c, s2, "副驾通风：" + seatLabel(pV), pV > 0, light, sheet.px(42), 0, new View.OnClickListener() {
                    public void onClick(View v) { showOp(resultBar, BydHal.setSeatComfort(c, 2, false, (pV + 1) % 3), act, rebuildHolder[0]); }
                });
                addToggleBtn(c, s2, "副驾加热：" + seatLabel(pH), pH > 0, light, sheet.px(42), sheet.px(8), new View.OnClickListener() {
                    public void onClick(View v) { showOp(resultBar, BydHal.setSeatComfort(c, 2, true, (pH + 1) % 3), act, rebuildHolder[0]); }
                });
                LinearLayout.LayoutParams s2lp = new LinearLayout.LayoutParams(-1, -2);
                s2lp.topMargin = sheet.px(8);
                seatCard.addView(s2, s2lp);

                LinearLayout s3 = new LinearLayout(c);
                addToggleBtn(c, s3, stH ? "方向盘加热：已开启" : "方向盘加热：已关闭", stH, light, sheet.px(40), 0, new View.OnClickListener() {
                    public void onClick(View v) { showOp(resultBar, BydHal.setSteeringHeat(c, !stH), act, rebuildHolder[0]); }
                });
                LinearLayout.LayoutParams s3lp = new LinearLayout.LayoutParams(-1, -2);
                s3lp.topMargin = sheet.px(8);
                seatCard.addView(s3, s3lp);
                sheet.addSection(seatCard, 10);

                // Quick Shizuku connect CTA if not ready
                if (!BydShizukuBridge.isReady(c) && !BydHal.isDemoMode(c)) {
                    TextView cta = HanModalSheet.pill(c, "⚡ 未连接 Shizuku · 点此一键授权 autoservice 直连控车", 0xFF0A84FF, 0xFFFFFFFF, 12.5f);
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
        box.setPadding(sheet.px(10), sheet.px(8), sheet.px(10), sheet.px(8));
        box.setBackground(HanModalSheet.roundBg(c, light ? 0x0E0F235E : 0x18FFFFFF, 14, 0));
        box.addView(HanModalSheet.tv(c, title, 11.5f, light ? 0xFF536C8F : 0xB8CFE6FF, false));
        LinearLayout row = new LinearLayout(c);
        row.setGravity(Gravity.CENTER_VERTICAL);
        TextView minus = HanModalSheet.pill(c, "−", light ? 0x1A0F235E : 0x26FFFFFF, light ? 0xFF0E1D3B : 0xFFFFFFFF, 18);
        minus.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { showOp(resultBar, BydHal.setAcTemp(c, zone, temp - 1), act, rebuildHolder[0]); }
        });
        TextView val = HanModalSheet.tv(c, temp + "°", 24, light ? 0xFF0E1D3B : 0xFFFFFFFF, true);
        val.setGravity(Gravity.CENTER);
        TextView plus = HanModalSheet.pill(c, "+", light ? 0x1A0F235E : 0x26FFFFFF, light ? 0xFF0E1D3B : 0xFFFFFFFF, 18);
        plus.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { showOp(resultBar, BydHal.setAcTemp(c, zone, temp + 1), act, rebuildHolder[0]); }
        });
        row.addView(minus, new LinearLayout.LayoutParams(sheet.px(44), sheet.px(40)));
        row.addView(val, new LinearLayout.LayoutParams(0, -2, 1f));
        row.addView(plus, new LinearLayout.LayoutParams(sheet.px(44), sheet.px(40)));
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(-1, -2);
        rlp.topMargin = sheet.px(6);
        box.addView(row, rlp);
        return box;
    }

    private static void showOp(TextView bar, BydHal.OpResult r, Actions act, Runnable rebuild) {
        if (r != null) {
            bar.setText((r.ok ? "✓ " : "⚠ ") + r.message);
            bar.setTextColor(r.ok ? 0xFF2CE6B3 : 0xFFFFB454);
        }
        if (act != null) act.onRefreshTelemetry();
        if (rebuild != null) rebuild.run();
    }

    // ───────────────────────── 3. China AutoNavi Navigation Sheet ─────────────────────────

    public static void openNavSheet(final Context c, final boolean light, final Actions act) {
        final HanModalSheet sheet = new HanModalSheet(c, "高德导航与仪表联动",
            "一键发起路线规划、1/3+2/3 分屏或同步至原车 W-HUD", light, 0.72f, 0.76f);
        final SharedPreferences sp = c.getSharedPreferences("launcher", Context.MODE_PRIVATE);

        LinearLayout searchCard = sheet.sectionCard("输入目的地");
        LinearLayout sRow = new LinearLayout(c);
        final EditText et = new EditText(c);
        et.setSingleLine(true);
        et.setHint("搜索地点，例如：深圳湾万象城、充电站");
        et.setHintTextColor(light ? 0xFF6A81A2 : 0x88BFD8FF);
        et.setTextColor(light ? 0xFF0E1D3B : 0xFFFFFFFF);
        et.setPadding(sheet.px(12), sheet.px(10), sheet.px(12), sheet.px(10));
        et.setBackground(HanModalSheet.roundBg(c, light ? 0x100F235E : 0x22FFFFFF, 12, light ? 0x220F235E : 0x3388CCFF));
        sRow.addView(et, new LinearLayout.LayoutParams(0, sheet.px(44), 1f));

        TextView goBtn = HanModalSheet.pill(c, "高德出发", 0xFF0A84FF, 0xFFFFFFFF, 13);
        goBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                String q = et.getText().toString().trim();
                if (q.length() == 0) { toast(c, "请输入目的地关键词"); return; }
                saveRecentNav(sp, q);
                sheet.dismiss();
                if (!ChinaCarNav.navigateKeyword(c, q) && act != null) act.onRunInternalSearch(q);
            }
        });
        LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(-2, sheet.px(44));
        glp.leftMargin = sheet.px(8);
        sRow.addView(goBtn, glp);
        LinearLayout.LayoutParams srlp = new LinearLayout.LayoutParams(-1, -2);
        srlp.topMargin = sheet.px(8);
        searchCard.addView(sRow, srlp);
        sheet.addSection(searchCard, 0);

        // Quick destinations
        LinearLayout qCard = sheet.sectionCard("常用与补能");
        LinearLayout qr = new LinearLayout(c);
        addNavChip(c, qr, "🏠 回家", 0, sheet.px(42), light, new View.OnClickListener() {
            public void onClick(View v) {
                sheet.dismiss();
                if (!ChinaCarNav.navigateHome(c)) toast(c, "请在高德车机版先设置「家」地址");
            }
        });
        addNavChip(c, qr, "🏢 去公司", sheet.px(8), sheet.px(42), light, new View.OnClickListener() {
            public void onClick(View v) {
                sheet.dismiss();
                if (!ChinaCarNav.navigateCompany(c)) toast(c, "请在高德车机版先设置「公司」地址");
            }
        });
        addNavChip(c, qr, "⚡ 快充站", sheet.px(8), sheet.px(42), light, new View.OnClickListener() {
            public void onClick(View v) {
                sheet.dismiss();
                if (!ChinaCarNav.navigateChargingStation(c)) ChinaCarNav.navigateKeyword(c, "充电站");
            }
        });
        addNavChip(c, qr, "⛽ 加油站", sheet.px(8), sheet.px(42), light, new View.OnClickListener() {
            public void onClick(View v) {
                sheet.dismiss();
                ChinaCarNav.navigateKeyword(c, "加油站");
            }
        });
        LinearLayout.LayoutParams qrlp = new LinearLayout.LayoutParams(-1, -2);
        qrlp.topMargin = sheet.px(8);
        qCard.addView(qr, qrlp);
        sheet.addSection(qCard, 10);

        // Split & HUD / Cluster bridge
        LinearLayout linkCard = sheet.sectionCard("分屏、W-HUD 抬头显示与仪表盘投射");
        LinearLayout lr = new LinearLayout(c);
        addNavChip(c, lr, "1:2 分屏高德", 0, sheet.px(42), light, new View.OnClickListener() {
            public void onClick(View v) {
                sheet.dismiss();
                BydCarActions.launchSplitScreenPair(c, "com.autonavi.amapauto", c.getPackageName());
            }
        });
        final boolean hudOn = BydClusterHudBridge.isHudSyncEnabled(c);
        addNavChip(c, lr, hudOn ? "W-HUD 同步：开" : "W-HUD 同步：关", sheet.px(8), sheet.px(42), light, new View.OnClickListener() {
            public void onClick(View v) {
                BydClusterHudBridge.setHudSyncEnabled(c, !hudOn);
                toast(c, !hudOn ? "已开启 W-HUD 导航同步（DEV=1007）" : "已关闭 W-HUD 导航同步");
                sheet.dismiss();
            }
        });
        addNavChip(c, lr, "投射高德到仪表", sheet.px(8), sheet.px(42), light, new View.OnClickListener() {
            public void onClick(View v) {
                BydHal.OpResult r = BydClusterHudBridge.projectAppToCluster(c, "com.autonavi.amapauto");
                toast(c, r.message);
            }
        });
        LinearLayout.LayoutParams lrlp = new LinearLayout.LayoutParams(-1, -2);
        lrlp.topMargin = sheet.px(8);
        linkCard.addView(lr, lrlp);
        sheet.addSection(linkCard, 10);

        // Recent searches
        String histRaw = sp.getString("hanspace_nav_recent", "");
        if (histRaw != null && histRaw.length() > 0) {
            LinearLayout hCard = sheet.sectionCard("最近搜索");
            String[] items = histRaw.split("\\|");
            for (int i = 0; i < items.length && i < 6; i++) {
                final String dest = items[i];
                if (dest.trim().length() == 0) continue;
                TextView row = HanModalSheet.tv(c, "↗ " + dest, 13, light ? 0xFF0E1D3B : 0xFFEAF4FF, false);
                row.setPadding(sheet.px(10), sheet.px(10), sheet.px(10), sheet.px(10));
                row.setBackground(HanModalSheet.roundBg(c, light ? 0x0A0F235E : 0x14FFFFFF, 10, 0));
                row.setOnClickListener(new View.OnClickListener() {
                    public void onClick(View v) {
                        sheet.dismiss();
                        ChinaCarNav.navigateKeyword(c, dest);
                    }
                });
                LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(-1, -2);
                hlp.topMargin = sheet.px(6);
                hCard.addView(row, hlp);
            }
            sheet.addSection(hCard, 10);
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
            "轻点打开应用 · 长按支持 1/3+2/3 分屏或投射仪表盘", light, 0.86f, 0.84f);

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
        searchEt.setHintTextColor(light ? 0xFF6A81A2 : 0x88BFD8FF);
        searchEt.setTextColor(light ? 0xFF0E1D3B : 0xFFFFFFFF);
        searchEt.setPadding(sheet.px(12), sheet.px(8), sheet.px(12), sheet.px(8));
        searchEt.setBackground(HanModalSheet.roundBg(c, light ? 0x100F235E : 0x20FFFFFF, 12, light ? 0x200F235E : 0x3388CCFF));
        sheet.getTopArea().addView(searchEt, new LinearLayout.LayoutParams(-1, sheet.px(40)));

        final String[] cats = {"全部", "导航", "影音", "比亚迪原车", "工具"};
        final int[] activeCat = {0};
        final TextView[] catBtns = new TextView[cats.length];
        LinearLayout catRow = new LinearLayout(c);
        catRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams crlp = new LinearLayout.LayoutParams(-1, -2);
        crlp.topMargin = sheet.px(8);
        sheet.getTopArea().addView(catRow, crlp);

        final Runnable[] renderRef = new Runnable[1];
        for (int i = 0; i < cats.length; i++) {
            final int idx = i;
            TextView b = HanModalSheet.pill(c, cats[i], 0, 0, 12);
            b.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    activeCat[0] = idx;
                    renderRef[0].run();
                }
            });
            catBtns[i] = b;
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(0, sheet.px(34), 1f);
            if (i > 0) blp.leftMargin = sheet.px(6);
            catRow.addView(b, blp);
        }

        final Runnable render = new Runnable() {
            public void run() {
                for (int i = 0; i < catBtns.length; i++) {
                    boolean sel = i == activeCat[0];
                    catBtns[i].setBackground(HanModalSheet.roundBg(c,
                        sel ? 0xFF0A84FF : (light ? 0x100F235E : 0x1AFFFFFF), 12, 0));
                    catBtns[i].setTextColor(sel ? 0xFFFFFFFF : (light ? 0xFF0E1D3B : 0xCCFFFFFF));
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
                    if (!matchesCategory(activeCat[0], pkg, label)) continue;
                    filtered.add(ri);
                }
                int cols = c.getResources().getDisplayMetrics().widthPixels >= c.getResources().getDisplayMetrics().heightPixels ? 5 : 3;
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
                        cell.setPadding(sheet.px(6), sheet.px(10), sheet.px(6), sheet.px(10));
                        cell.setBackground(HanModalSheet.roundBg(c, light ? 0x0A0F235E : 0x12FFFFFF, 14, 0));

                        ImageView iv = new ImageView(c);
                        try {
                            Drawable ic = ri.loadIcon(pm);
                            iv.setImageDrawable(ic);
                        } catch (Throwable ignored) { }
                        cell.addView(iv, new LinearLayout.LayoutParams(sheet.px(44), sheet.px(44)));

                        TextView tv = HanModalSheet.tv(c, label, 11.5f, light ? 0xFF0E1D3B : 0xFFF0F6FF, false);
                        tv.setSingleLine(true);
                        tv.setEllipsize(TextUtils.TruncateAt.END);
                        tv.setGravity(Gravity.CENTER);
                        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(-1, -2);
                        tlp.topMargin = sheet.px(6);
                        cell.addView(tv, tlp);

                        cell.setOnClickListener(new View.OnClickListener() {
                            public void onClick(View v) {
                                sheet.dismiss();
                                try {
                                    Intent li = pm.getLaunchIntentForPackage(pkg);
                                    if (li != null) c.startActivity(li.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                                } catch (Throwable ignored) { toast(c, "无法启动 " + label); }
                            }
                        });
                        cell.setOnLongClickListener(new View.OnLongClickListener() {
                            public boolean onLongClick(View v) {
                                openAppActionMenu(c, pkg, label);
                                return true;
                            }
                        });
                        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, -2, 1f);
                        if (j > 0) clp.leftMargin = sheet.px(8);
                        row.addView(cell, clp);
                    }
                    LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(-1, -2);
                    if (i > 0) rlp.topMargin = sheet.px(8);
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

    private static boolean matchesCategory(int catIdx, String pkg, String label) {
        if (catIdx == 0) return true;
        String p = pkg.toLowerCase(Locale.US);
        String l = label.toLowerCase(Locale.US);
        if (catIdx == 1) return p.contains("map") || p.contains("navi") || p.contains("amap") || l.contains("地图") || l.contains("导航");
        if (catIdx == 2) return p.contains("music") || p.contains("video") || p.contains("luna") || p.contains("qq") || p.contains("kuwo") || p.contains("kugou") || p.contains("bilibili") || l.contains("音乐") || l.contains("视频") || l.contains("电台") || l.contains("收音");
        if (catIdx == 3) return p.startsWith("com.byd.") || l.contains("迪") || l.contains("全景") || l.contains("记录仪");
        return !matchesCategory(1, pkg, label) && !matchesCategory(2, pkg, label) && !matchesCategory(3, pkg, label);
    }

    private static void openAppActionMenu(final Context c, final String pkg, final String label) {
        String[] items = {
            "直接打开",
            "分屏启动（左 1/3 · 与汉Space 共存）",
            "分屏启动（右 2/3 · 主屏交互）",
            "投射到仪表盘（xdja/fission）",
            "查看应用信息"
        };
        new AlertDialog.Builder(c)
            .setTitle(label)
            .setItems(items, new DialogInterface.OnClickListener() {
                public void onClick(DialogInterface d, int w) {
                    if (w == 0) {
                        try {
                            Intent li = c.getPackageManager().getLaunchIntentForPackage(pkg);
                            if (li != null) c.startActivity(li.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                        } catch (Throwable ignored) { }
                    } else if (w == 1) {
                        BydCarActions.launchSplitScreenPair(c, pkg, c.getPackageName());
                    } else if (w == 2) {
                        BydCarActions.launchSplitScreenPair(c, c.getPackageName(), pkg);
                    } else if (w == 3) {
                        toast(c, BydClusterHudBridge.projectAppToCluster(c, pkg).message);
                    } else {
                        try {
                            c.startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + pkg)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                        } catch (Throwable ignored) { }
                    }
                }
            })
            .setNegativeButton("取消", null)
            .show();
    }

    // ───────────────────────── 5. 6-Tab Native HanSpace Settings Hub ─────────────────────────

    public static void openSettingsSheet(final Context c, final boolean light, int initialTab, final Actions act) {
        final HanModalSheet sheet = new HanModalSheet(c, "汉Space 设置中心",
            "2022 比亚迪汉 DM-i 专版 · v3.1.0", light, 0.88f, 0.86f);
        final String[] tabNames = {"车控与Shizuku", "语音与大肥鱼", "导航·HUD·盲区", "自动化规则", "外观与悬浮窗", "账本与诊断"};
        final int[] curTab = {Math.max(0, Math.min(tabNames.length - 1, initialTab))};
        final TextView[] tabViews = new TextView[tabNames.length];

        HorizontalScrollView hsv = new HorizontalScrollView(c);
        hsv.setHorizontalScrollBarEnabled(false);
        LinearLayout tabRow = new LinearLayout(c);
        tabRow.setOrientation(LinearLayout.HORIZONTAL);
        final Runnable[] renderRef = new Runnable[1];
        for (int i = 0; i < tabNames.length; i++) {
            final int idx = i;
            TextView tv = HanModalSheet.pill(c, tabNames[i], 0, 0, 12);
            tv.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    curTab[0] = idx;
                    renderRef[0].run();
                }
            });
            tabViews[i] = tv;
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(-2, sheet.px(36));
            if (i > 0) tlp.leftMargin = sheet.px(6);
            tabRow.addView(tv, tlp);
        }
        hsv.addView(tabRow);
        sheet.getTopArea().addView(hsv, new LinearLayout.LayoutParams(-1, -2));

        final Runnable render = new Runnable() {
            public void run() {
                for (int i = 0; i < tabViews.length; i++) {
                    boolean sel = i == curTab[0];
                    tabViews[i].setBackground(HanModalSheet.roundBg(c,
                        sel ? 0xFF0A84FF : (light ? 0x100F235E : 0x1AFFFFFF), 12, 0));
                    tabViews[i].setTextColor(sel ? 0xFFFFFFFF : (light ? 0xFF0E1D3B : 0xCCFFFFFF));
                }
                sheet.getBody().removeAllViews();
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
            + "\nautoservice 直连：" + (autoOk ? "✓ 已连接（空调/座椅/车窗/HUD/诊断可用）" : "未连接（点击下方授权并连接）")
            + "\nADB 冷启动保活：" + (wss ? "✓ 已永久获授 WRITE_SECURE_SETTINGS" : "未固化（建议用 Shizuku 一键固化）");
        addInfoText(c, stCard, msg, light, sheet.px(8));
        LinearLayout btnRow = new LinearLayout(c);
        addNavChip(c, btnRow, ready ? "重新连接 autoservice" : "一键授权 Shizuku", 0, sheet.px(42), light, new View.OnClickListener() {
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
        addNavChip(c, btnRow, "打开 BYD ADB 菜单", sheet.px(8), sheet.px(42), light, new View.OnClickListener() {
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
        addNavChip(c, dRow, "切换演示模式 (关/P/D)", 0, sheet.px(42), light, new View.OnClickListener() {
            public void onClick(View v) {
                if (act != null) act.onCycleDemoMode();
                if (refresh != null) refresh.run();
            }
        });
        addNavChip(c, dRow, "打开 4 页权限向导", sheet.px(8), sheet.px(42), light, new View.OnClickListener() {
            public void onClick(View v) {
                sheet.dismiss();
                if (act != null) act.onOpenSetupWizard();
            }
        });
        LinearLayout.LayoutParams drlp = new LinearLayout.LayoutParams(-1, -2);
        drlp.topMargin = sheet.px(8);
        demoCard.addView(dRow, drlp);
        sheet.addSection(demoCard, 10);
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
            addToggleBtn(c, r1, labels[i], m.equals(cfg.voiceMode), light, sheet.px(40), i == 0 ? 0 : sheet.px(8), new View.OnClickListener() {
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
        addNavChip(c, r2, "自定义唤醒词", 0, sheet.px(42), light, new View.OnClickListener() {
            public void onClick(View v) {
                if (act != null) act.onOpenWakeCustomizer();
            }
        });
        addNavChip(c, r2, "大肥鱼形象与皮肤", sheet.px(8), sheet.px(42), light, new View.OnClickListener() {
            public void onClick(View v) {
                if (act != null) act.onOpenAvatarMenu();
            }
        });
        addNavChip(c, r2, "完整对话/API 设置", sheet.px(8), sheet.px(42), light, new View.OnClickListener() {
            public void onClick(View v) {
                sheet.dismiss();
                if (act != null) act.onOpenDshGoPanel();
            }
        });
        LinearLayout.LayoutParams r2lp = new LinearLayout.LayoutParams(-1, -2);
        r2lp.topMargin = sheet.px(8);
        vCard.addView(r2, r2lp);
        sheet.addSection(vCard, 0);
    }

    private static void buildHudBlindSpotTab(final Context c, HanModalSheet sheet, final boolean light, final Actions act, final Runnable refresh) {
        final boolean hudOn = BydClusterHudBridge.isHudSyncEnabled(c);
        LinearLayout hCard = sheet.sectionCard("原车 W-HUD 抬头显示与仪表盘投射（DEV=1007）");
        BydClusterHudBridge.DisplayCandidate cd = BydClusterHudBridge.detectClusterDisplay(c);
        addInfoText(c, hCard, "副屏仪表检测：" + (cd != null ? ("✓ " + cd.name + " (ID=" + cd.displayId + ")") : "未检测到 xdja/fission 仪表投射面"), light, sheet.px(6));
        LinearLayout hr = new LinearLayout(c);
        addToggleBtn(c, hr, hudOn ? "W-HUD 同步：开" : "W-HUD 同步：关", hudOn, light, sheet.px(42), 0, new View.OnClickListener() {
            public void onClick(View v) {
                BydClusterHudBridge.setHudSyncEnabled(c, !hudOn);
                BydHal.OpResult r = BydClusterHudBridge.setHudMasterSwitch(c, !hudOn);
                toast(c, r.message);
                if (refresh != null) refresh.run();
            }
        });
        addNavChip(c, hr, "P 挡测试 W-HUD", sheet.px(8), sheet.px(42), light, new View.OnClickListener() {
            public void onClick(View v) {
                BydHal.OpResult r = BydClusterHudBridge.testHudInPark(c, BydHal.readSnapshot(c));
                toast(c, r.message);
            }
        });
        addNavChip(c, hr, "投射高德到仪表", sheet.px(8), sheet.px(42), light, new View.OnClickListener() {
            public void onClick(View v) {
                toast(c, BydClusterHudBridge.projectAppToCluster(c, "com.autonavi.amapauto").message);
            }
        });
        LinearLayout.LayoutParams hrlp = new LinearLayout.LayoutParams(-1, -2);
        hrlp.topMargin = sheet.px(8);
        hCard.addView(hr, hrlp);
        sheet.addSection(hCard, 0);

        final boolean bsOn = BydBlindSpotController.isEnabled(c);
        final boolean bsAvm = BydBlindSpotController.isAutoAvmEnabled(c);
        LinearLayout bCard = sheet.sectionCard("打转向灯盲区辅助（1200ms 闪烁防抖）");
        LinearLayout br = new LinearLayout(c);
        addToggleBtn(c, br, bsOn ? "盲区提示卡：开" : "盲区提示卡：关", bsOn, light, sheet.px(42), 0, new View.OnClickListener() {
            public void onClick(View v) {
                BydBlindSpotController.setEnabled(c, !bsOn);
                if (refresh != null) refresh.run();
            }
        });
        addToggleBtn(c, br, bsAvm ? "自动调360侧视：开" : "自动调360侧视：关", bsAvm, light, sheet.px(42), sheet.px(8), new View.OnClickListener() {
            public void onClick(View v) {
                BydBlindSpotController.setAutoAvmEnabled(c, !bsAvm);
                if (refresh != null) refresh.run();
            }
        });
        LinearLayout.LayoutParams brlp = new LinearLayout.LayoutParams(-1, -2);
        brlp.topMargin = sheet.px(8);
        bCard.addView(br, brlp);
        LinearLayout pr = new LinearLayout(c);
        addNavChip(c, pr, "预览左转向卡片", 0, sheet.px(38), light, new View.OnClickListener() {
            public void onClick(View v) { BydBlindSpotController.preview(c, BydBlindSpotController.SIDE_LEFT); }
        });
        addNavChip(c, pr, "预览右转向卡片", sheet.px(8), sheet.px(38), light, new View.OnClickListener() {
            public void onClick(View v) { BydBlindSpotController.preview(c, BydBlindSpotController.SIDE_RIGHT); }
        });
        LinearLayout.LayoutParams prlp = new LinearLayout.LayoutParams(-1, -2);
        prlp.topMargin = sheet.px(8);
        bCard.addView(pr, prlp);
        sheet.addSection(bCard, 10);
    }

    private static void buildAutomationTab(final Context c, HanModalSheet sheet, final boolean light, final Actions act, final Runnable refresh) {
        final BydAutomationEngine eng = BydAutomationEngine.getInstance(c);
        final boolean volPause = BydAutomationEngine.isVolumeKnobPauseEnabled(c);

        LinearLayout topCard = sheet.sectionCard("WHEN → THEN 自动化引擎（安全限速门控）");
        LinearLayout tr = new LinearLayout(c);
        addNavChip(c, tr, "+ 新建规则", 0, sheet.px(40), light, new View.OnClickListener() {
            public void onClick(View v) { openNewRuleDialog(c, eng, refresh); }
        });
        addToggleBtn(c, tr, volPause ? "音量旋钮改暂停：开" : "音量旋钮改暂停：关", volPause, light, sheet.px(40), sheet.px(8), new View.OnClickListener() {
            public void onClick(View v) {
                BydAutomationEngine.setVolumeKnobPauseEnabled(c, !volPause);
                if (refresh != null) refresh.run();
            }
        });
        LinearLayout.LayoutParams trlp = new LinearLayout.LayoutParams(-1, -2);
        trlp.topMargin = sheet.px(8);
        topCard.addView(tr, trlp);
        sheet.addSection(topCard, 0);

        List<BydAutomationEngine.Rule> rules = eng.getRules();
        for (int i = 0; i < rules.size(); i++) {
            final BydAutomationEngine.Rule r = rules.get(i);
            LinearLayout rc = sheet.sectionCard(r.name + (r.fireCount > 0 ? " · 已触发 " + r.fireCount + " 次" : ""));
            addInfoText(c, rc, r.describeSummary(), light, sheet.px(4));
            LinearLayout actions = new LinearLayout(c);
            addToggleBtn(c, actions, r.enabled ? "已启用" : "已停用", r.enabled, light, sheet.px(36), 0, new View.OnClickListener() {
                public void onClick(View v) {
                    eng.toggleRule(c, r.id, !r.enabled);
                    if (refresh != null) refresh.run();
                }
            });
            addNavChip(c, actions, "试运行", sheet.px(8), sheet.px(36), light, new View.OnClickListener() {
                public void onClick(View v) {
                    toast(c, eng.dryRun(c, r));
                    if (act != null) act.onRefreshTelemetry();
                    if (refresh != null) refresh.run();
                }
            });
            addNavChip(c, actions, "删除", sheet.px(8), sheet.px(36), light, new View.OnClickListener() {
                public void onClick(View v) {
                    eng.deleteRule(c, r.id);
                    if (refresh != null) refresh.run();
                }
            });
            LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(-1, -2);
            alp.topMargin = sheet.px(6);
            rc.addView(actions, alp);
            sheet.addSection(rc, 8);
        }

        List<String> logs = eng.getLogs();
        if (!logs.isEmpty()) {
            LinearLayout lc = sheet.sectionCard("最近触发日志");
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < Math.min(8, logs.size()); i++) {
                if (i > 0) sb.append('\n');
                sb.append(logs.get(i));
            }
            addInfoText(c, lc, sb.toString(), light, sheet.px(6));
            sheet.addSection(lc, 10);
        }
    }

    private static void openNewRuleDialog(final Context c, final BydAutomationEngine eng, final Runnable refresh) {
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
        final LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(36, 16, 36, 0);
        final EditText nameEt = new EditText(c);
        nameEt.setHint("规则名称，例如：天热开通风");
        box.addView(nameEt);
        final EditText valEt = new EditText(c);
        valEt.setHint("阈值数字，例如：25");
        valEt.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        valEt.setText("25");
        box.addView(valEt);
        final CheckBox askCb = new CheckBox(c);
        askCb.setText("执行前弹出 15s 确认框");
        box.addView(askCb);

        new AlertDialog.Builder(c)
            .setTitle("新建规则 · 第1步：选择触发条件")
            .setSingleChoiceItems(trgLabels, 0, new DialogInterface.OnClickListener() {
                public void onClick(DialogInterface d, int w) { selT[0] = w; }
            })
            .setPositiveButton("下一步", new DialogInterface.OnClickListener() {
                public void onClick(DialogInterface d, int w) {
                    new AlertDialog.Builder(c)
                        .setTitle("第2步：选择执行动作与阈值")
                        .setSingleChoiceItems(actLabels, 0, new DialogInterface.OnClickListener() {
                            public void onClick(DialogInterface d2, int w2) { selA[0] = w2; }
                        })
                        .setView(box)
                        .setPositiveButton("保存并启用", new DialogInterface.OnClickListener() {
                            public void onClick(DialogInterface d2, int w2) {
                                String nm = nameEt.getText().toString().trim();
                                String vl = valEt.getText().toString().trim();
                                if (nm.length() == 0) nm = trgLabels[selT[0]] + " " + vl + " → " + actLabels[selA[0]];
                                eng.addRule(c, new BydAutomationEngine.Rule(null, nm, true, trgs[selT[0]], vl.length() > 0 ? vl : "20", acts[selA[0]], "", 300, askCb.isChecked()));
                                if (refresh != null) refresh.run();
                            }
                        })
                        .setNegativeButton("取消", null)
                        .show();
                }
            })
            .setNegativeButton("取消", null)
            .show();
    }

    private static void buildUiCapsuleTab(final Context c, HanModalSheet sheet, final boolean light, final Actions act, final Runnable refresh) {
        final boolean capOn = HanFloatingCapsuleService.isEnabled(c);
        LinearLayout cCard = sheet.sectionCard("全局 7 字段悬浮车况胶囊（后台自动显示）");
        addInfoText(c, cCard, "切到原生高德、视频等其他应用时，顶层显示挡位/车速、SOC%、EV/燃油续航、内外温度、12V电压与通道状态。", light, sheet.px(6));
        LinearLayout cr = new LinearLayout(c);
        addToggleBtn(c, cr, capOn ? "悬浮胶囊：已启用" : "悬浮胶囊：已关闭", capOn, light, sheet.px(42), 0, new View.OnClickListener() {
            public void onClick(View v) {
                if (!capOn && !HanFloatingCapsuleService.canDrawOverlay(c)) {
                    toast(c, "请先授予「显示在其他应用上层」悬浮窗权限");
                    try {
                        c.startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + c.getPackageName())).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                    } catch (Throwable ignored) { }
                    return;
                }
                HanFloatingCapsuleService.setEnabled(c, !capOn);
                if (refresh != null) refresh.run();
            }
        });
        addNavChip(c, cr, "切换背景(地图/壁纸)", sheet.px(8), sheet.px(42), light, new View.OnClickListener() {
            public void onClick(View v) { if (act != null) act.onToggleMapBackdrop(); }
        });
        addNavChip(c, cr, "壁纸选择器", sheet.px(8), sheet.px(42), light, new View.OnClickListener() {
            public void onClick(View v) { if (act != null) act.onOpenWallpaperPicker(); }
        });
        LinearLayout.LayoutParams crlp = new LinearLayout.LayoutParams(-1, -2);
        crlp.topMargin = sheet.px(8);
        cCard.addView(cr, crlp);
        sheet.addSection(cCard, 0);

        LinearLayout lCard = sheet.sectionCard("座舱布局与自适应");
        LinearLayout lr = new LinearLayout(c);
        addNavChip(c, lr, "6 套布局预设", 0, sheet.px(42), light, new View.OnClickListener() {
            public void onClick(View v) { openPresetSheet(c, light, act); }
        });
        addNavChip(c, lr, "切换 P/D 智适应布局", sheet.px(8), sheet.px(42), light, new View.OnClickListener() {
            public void onClick(View v) { if (act != null) act.onToggleAutoDriveLayout(); }
        });
        LinearLayout.LayoutParams lrlp = new LinearLayout.LayoutParams(-1, -2);
        lrlp.topMargin = sheet.px(8);
        lCard.addView(lr, lrlp);
        sheet.addSection(lCard, 10);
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
        addInfoText(c, insCard, isb.toString(), light, sheet.px(6));

        LinearLayout prRow = new LinearLayout(c);
        addNavChip(c, prRow, "同步 BMS energydata", 0, sheet.px(40), light, new View.OnClickListener() {
            public void onClick(View v) {
                BydEnergyDataSync.SyncResult r = BydEnergyDataSync.syncNow(c);
                toast(c, r.message);
                if (refresh != null) refresh.run();
            }
        });
        addNavChip(c, prRow, String.format(Locale.US, "电价 ¥%.2f / 油价 ¥%.2f", ePrice, fPrice), sheet.px(8), sheet.px(40), light, new View.OnClickListener() {
            public void onClick(View v) { openTariffDialog(c, refresh); }
        });
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(-1, -2);
        plp.topMargin = sheet.px(8);
        insCard.addView(prRow, plp);
        sheet.addSection(insCard, 0);

        // P-gear manual-only diagnostics
        LinearLayout dCard = sheet.sectionCard("P 挡只读全车模块诊断（仅手动触发）");
        BydDiagnosticsManager.ScanReport rep = BydDiagnosticsManager.getLastReport();
        if (rep == null) {
            addInfoText(c, dCard, "点击下方按钮在 P 挡静止状态扫描 11 个车辆模块健康度、电芯压差、12V 电瓶与胎压。", light, sheet.px(6));
        } else {
            StringBuilder dsb = new StringBuilder();
            dsb.append("上次扫描：").append(rep.timestampText).append(" · 响应 ")
                .append(rep.respondingCount).append("/").append(rep.totalCount);
            if (rep.maintenanceSummary.length() > 0) dsb.append('\n').append(rep.maintenanceSummary);
            for (int i = 0; i < rep.alerts.size(); i++) dsb.append("\n• ").append(rep.alerts.get(i));
            addInfoText(c, dCard, dsb.toString(), light, sheet.px(6));
        }
        TextView scanBtn = HanModalSheet.pill(c, "🔍 执行 P 挡只读模块扫描", 0xFF0A84FF, 0xFFFFFFFF, 13);
        scanBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                BydDiagnosticsManager.ScanReport r = BydDiagnosticsManager.runManualScan(c);
                toast(c, r.ok ? ("扫描完成：" + r.respondingCount + "/" + r.totalCount + " 响应正常") : r.blockedReason);
                if (refresh != null) refresh.run();
            }
        });
        LinearLayout.LayoutParams sblp = new LinearLayout.LayoutParams(-1, sheet.px(42));
        sblp.topMargin = sheet.px(8);
        dCard.addView(scanBtn, sblp);
        sheet.addSection(dCard, 10);
    }

    private static void openTariffDialog(final Context c, final Runnable refresh) {
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(36, 16, 36, 0);
        final EditText eEt = new EditText(c);
        eEt.setHint("电价（元/kWh）");
        eEt.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        eEt.setText(String.format(Locale.US, "%.2f", BydEnergyDataSync.getElecPrice(c)));
        box.addView(eEt);
        final EditText fEt = new EditText(c);
        fEt.setHint("油价（元/L）");
        fEt.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        fEt.setText(String.format(Locale.US, "%.2f", BydEnergyDataSync.getFuelPrice(c)));
        box.addView(fEt);
        new AlertDialog.Builder(c)
            .setTitle("设置电价与油价")
            .setView(box)
            .setPositiveButton("保存", new DialogInterface.OnClickListener() {
                public void onClick(DialogInterface d, int w) {
                    try {
                        BydEnergyDataSync.savePrices(c, Float.parseFloat(eEt.getText().toString()), Float.parseFloat(fEt.getText().toString()));
                        toast(c, "已更新油电单价");
                        if (refresh != null) refresh.run();
                    } catch (Throwable ignored) { toast(c, "请输入有效数字"); }
                }
            })
            .setNegativeButton("取消", null)
            .show();
    }

    private static String channelStatusText(Context c) {
        if (BydHal.isDemoMode(c)) return "当前通道：演示沙盒模式（模拟汉 DM-i 数据）";
        if (BydAutoServiceClient.isConnected()) return "当前通道：✓ Shizuku autoservice 直连（UID 2000）";
        if (BydShizukuBridge.isReady(c)) return "当前通道：Shizuku 已授权，点击按钮将自动建立直连";
        return "当前通道：受限只读（请连接并授权 Shizuku 以控制实车空调/车身）";
    }

    private static String seatLabel(int lv) {
        return lv <= 0 ? "关" : lv == 1 ? "低档" : "高档";
    }

    private static void addInfoText(Context c, LinearLayout parent, String text, boolean light, int topPx) {
        TextView t = HanModalSheet.tv(c, text, 12, light ? 0xFF28466E : 0xCCDFEFFF, false);
        t.setLineSpacing(4f, 1.05f);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = topPx;
        parent.addView(t, lp);
    }

    private static void addToggleBtn(Context c, LinearLayout row, String label, boolean active,
                                     boolean light, int hPx, int leftMarginPx, View.OnClickListener l) {
        TextView b = HanModalSheet.pill(c, label,
            active ? 0xFF0A84FF : (light ? 0x160F235E : 0x22FFFFFF),
            active ? 0xFFFFFFFF : (light ? 0xFF0E1D3B : 0xFFEAF4FF), 12);
        b.setOnClickListener(l);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, hPx, 1f);
        lp.leftMargin = leftMarginPx;
        row.addView(b, lp);
    }

    private static void addNavChip(Context c, LinearLayout row, String label, int leftMarginPx,
                                   int hPx, boolean light, View.OnClickListener l) {
        TextView b = HanModalSheet.pill(c, label,
            light ? 0x160F235E : 0x22FFFFFF,
            light ? 0xFF0E1D3B : 0xFFFFFFFF, 12);
        b.setOnClickListener(l);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, hPx, 1f);
        lp.leftMargin = leftMarginPx;
        row.addView(b, lp);
    }

    private static void toast(Context c, String msg) {
        try { Toast.makeText(c, msg, Toast.LENGTH_SHORT).show(); } catch (Throwable ignored) { }
    }
}
