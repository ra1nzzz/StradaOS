package com.stradaos.hanspace;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * HanSpace 3.1 (Concept A · Fluid Glass) left frosted-glass card:
 * - Transparent outer surface (hosted inside Cristal.Glass over live blurred map)
 * - Minimal centered header + tappable Shizuku/HAL channel status pill
 * - Subtle top-left MIC icon (wake standby / simulate / customizer) and top-right
 *   PALETTE icon (1-tap portrait ↔ chibi toggle; long-press full avatar & pet menu)
 * - True-to-art WhaleGirlAvatarView hero stage (~48%) + curved glowing VoiceWaveView
 * - Multi-line full-width assistant pill chat zone (~36%) preventing error clipping
 * - Quick-command chip strip + permanent glass EditText / Send / Mic bottom bar
 */
public class HanAiPilotCard extends LinearLayout {

    public interface Host {
        void onExpandFullPanel();
        void onPersonaChanged(boolean whalePersona);
        void onLayoutOrTelemetryChanged();
        void onPickCustomAvatarImage();
        void onVoiceOrbUpdate(float rms, String state);
        void onOpenChannelSettings();
    }

    private static final String[][] CHIP_COMMANDS = {
        {"空调22°", "把空调调到22度"},
        {"极速降温", "极速降温"},
        {"开绿净", "打开绿净空气净化"},
        {"去充电站", "导航去附近充电站"},
        {"P挡诊断", "执行全车模块诊断"},
        {"油耗统计", "查看油耗统计"}
    };

    private static final class ChatEntry {
        final boolean isUser;
        String text;
        String reasoning;
        final List<String> toolChips = new ArrayList<String>();
        ChatEntry(boolean isUser, String text) {
            this.isUser = isUser;
            this.text = text != null ? text : "";
            this.reasoning = "";
        }
    }

    private final float k;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private boolean light = false;
    private int accent = HanSpace.SAPPHIRE;
    private boolean whalePersona = true;
    private volatile boolean released = false;
    private volatile boolean busy = false;
    private volatile boolean micActive = false;
    private volatile boolean speakingActive = false;
    private volatile boolean realtimeActive = false;
    private ChatEntry activeRealtimeReply;
    private boolean wakeStandby = false;
    private String wakeWordCsv = DshGoWakeWordMatcher.DEFAULT_WAKE_WORD;
    private boolean wakeEnabled = true;
    private int continuousSec = DshGoWakeWordMatcher.DEFAULT_CONTINUOUS_SEC;
    private boolean allowNoWakeQuick = true;
    private Host host;

    private final TextView subHeaderTv;
    private final TextView titleHeaderTv;
    private final FrameLayout micCornerBtn;
    private final HanDockIcons.IconView micCornerIc;
    private final FrameLayout styleCornerBtn;
    private final HanDockIcons.IconView styleCornerIc;
    private final LinearLayout topBannerBox;
    private final WhaleGirlAvatarView avatarView;
    private final HanDockIcons.VoiceWaveView voiceWave;
    private final ScrollView chatScroll;
    private final LinearLayout chatList;

    private final List<ChatEntry> entries = new ArrayList<ChatEntry>();
    private volatile DshGoVoiceEngine voiceEngine;
    private DshGoRuntime localFallbackRuntime;

    private DshGoProactiveHub.VoiceBusySupplier voiceBusySupplier;
    private DshGoProactiveHub.ProactiveSuggestion activePaBanner;
    private DshGoBalanceClient.AccountBalance activeBalanceBanner;
    private String dismissedBalanceKey = "";
    private final Runnable paExpireTask = new Runnable() {
        public void run() {
            if (released) return;
            DshGoProactiveHub.ProactiveSuggestion cur = activePaBanner;
            if (cur != null) {
                activePaBanner = null;
                rebuildTopBanners();
                Context app = getContext() != null ? getContext().getApplicationContext() : null;
                if (app != null) {
                    DshGoProactiveHub.getInstance(app).submitFeedbackAsync(app, cur.id, "expired");
                }
            }
        }
    };

    private final DshGoProactiveHub.UiListener paUiListener = new DshGoProactiveHub.UiListener() {
        public void onProactiveSuggestion(final DshGoProactiveHub.ProactiveSuggestion suggestion, final boolean allowSpeak) {
            if (suggestion == null || released) return;
            ui.post(new Runnable() {
                public void run() {
                    if (released) return;
                    activePaBanner = suggestion;
                    rebuildTopBanners();
                    ui.removeCallbacks(paExpireTask);
                    long ttlMs = Math.max(15000L, suggestion.ttlSec * 1000L);
                    ui.postDelayed(paExpireTask, ttlMs);
                    DshGoVoiceEngine ve = voiceEngine;
                    if (allowSpeak && !busy && !realtimeActive && !micActive && !speakingActive && ve != null) {
                        String spoken = suggestion.body.length() > 0 ? suggestion.body : suggestion.title;
                        if (spoken.length() > 0) {
                            avatarView.scheduleSpeechText(spoken);
                            ve.speakStreamingDelta(spoken);
                            ve.flushSpeech();
                        }
                    }
                }
            });
        }

        public void onProactiveDismissed(final String suggestionId) {
            if (released) return;
            ui.post(new Runnable() {
                public void run() {
                    if (released) return;
                    if (activePaBanner != null && (suggestionId == null || suggestionId.length() == 0
                            || suggestionId.equals(activePaBanner.id))) {
                        activePaBanner = null;
                        ui.removeCallbacks(paExpireTask);
                        rebuildTopBanners();
                    }
                }
            });
        }
    };

    private final DshGoBalanceClient.BalanceListener balanceUiListener = new DshGoBalanceClient.BalanceListener() {
        public void onBalanceUpdated(final DshGoBalanceClient.BalanceSnapshot snapshot) {
            if (released) return;
            ui.post(new Runnable() {
                public void run() {
                    if (released) return;
                    updateBalanceBannerFromSnapshot(snapshot);
                }
            });
        }

        public void onBalanceAlert(final DshGoBalanceClient.AccountBalance urgent, final String voicePrompt, final boolean critical) {
            if (released) return;
            ui.post(new Runnable() {
                public void run() {
                    if (released) return;
                    if (urgent != null) {
                        dismissedBalanceKey = "";
                        activeBalanceBanner = urgent;
                        rebuildTopBanners();
                    }
                    Context app = getContext() != null ? getContext().getApplicationContext() : null;
                    DshGoVoiceEngine ve = voiceEngine;
                    if (app != null && DshGoBalanceClient.isVoiceAlertEnabled(app)
                            && !busy && !realtimeActive && !micActive && !speakingActive
                            && ve != null && voicePrompt != null && voicePrompt.length() > 0) {
                        avatarView.scheduleSpeechText(voicePrompt);
                        ve.speakStreamingDelta(voicePrompt);
                        ve.flushSpeech();
                    }
                }
            });
        }
    };

    public HanAiPilotCard(Context c, float scale) {
        super(c);
        this.k = scale > 0f ? scale : 1f;
        setOrientation(VERTICAL);
        setBackgroundColor(0x00000000);
        setPadding(px(14), px(14), px(14), px(12));

        SharedPreferences sp = c.getSharedPreferences(DshGoProviders.PREF_FILE, Context.MODE_PRIVATE);
        whalePersona = sp.getBoolean(DshGoProviders.PREF_WHALE_PERSONA, true);
        wakeWordCsv = sp.getString(DshGoProviders.PREF_WAKE_WORD, DshGoWakeWordMatcher.DEFAULT_WAKE_WORD);
        wakeEnabled = sp.getBoolean(DshGoProviders.PREF_WAKE_ENABLED, true);
        continuousSec = sp.getInt(DshGoProviders.PREF_CONTINUOUS_DIALOG_SEC, DshGoWakeWordMatcher.DEFAULT_CONTINUOUS_SEC);
        allowNoWakeQuick = sp.getBoolean(DshGoProviders.PREF_NOWAKE_QUICK, true);

        // ── Minimal Centered Header + Whisper-Subtle Borderless Corner Icons (Concept A) ──
        FrameLayout header = new FrameLayout(c);

        micCornerBtn = new FrameLayout(c);
        micCornerBtn.setContentDescription("语音唤醒待命");
        micCornerIc = new HanDockIcons.IconView(c, HanDockIcons.IconKind.MIC, HanSpace.textPrimary(light));
        micCornerIc.setStrokeDp(1.65f);
        micCornerBtn.addView(micCornerIc, new FrameLayout.LayoutParams(px(15), px(15), Gravity.CENTER));
        micCornerBtn.setOnClickListener(new OnClickListener() {
            public void onClick(View v) { onWakePillShortTap(); }
        });
        micCornerBtn.setOnLongClickListener(new OnLongClickListener() {
            public boolean onLongClick(View v) {
                openWakeCustomizerDialog();
                return true;
            }
        });
        HanMotion.attachPressFeedback(micCornerBtn);
        header.addView(micCornerBtn, new FrameLayout.LayoutParams(px(44), px(44), Gravity.START | Gravity.CENTER_VERTICAL));

        LinearLayout titleCol = new LinearLayout(c);
        titleCol.setOrientation(VERTICAL);
        titleCol.setGravity(Gravity.CENTER_HORIZONTAL);
        titleHeaderTv = tv(whalePersona ? "Hi, 大肥鱼" : "Hi, DSHGO", 16.5f, HanSpace.textPrimary(light), true);
        titleHeaderTv.setSingleLine(true);
        titleHeaderTv.setGravity(Gravity.CENTER_HORIZONTAL);
        titleHeaderTv.setOnClickListener(new OnClickListener() {
            public void onClick(View v) { setPersona(!whalePersona); }
        });
        HanMotion.attachPressFeedback(titleHeaderTv);
        subHeaderTv = tv("", 12f, HanSpace.textSecondary(light), false);
        subHeaderTv.setSingleLine(true);
        subHeaderTv.setEllipsize(TextUtils.TruncateAt.END);
        subHeaderTv.setGravity(Gravity.CENTER_HORIZONTAL);
        subHeaderTv.setVisibility(GONE);
        titleCol.addView(titleHeaderTv, new LayoutParams(-2, -2));
        LayoutParams shLp = new LayoutParams(-2, -2);
        shLp.topMargin = px(2);
        titleCol.addView(subHeaderTv, shLp);
        FrameLayout.LayoutParams titleColLp = new FrameLayout.LayoutParams(-1, -2, Gravity.CENTER);
        titleColLp.leftMargin = px(52);
        titleColLp.rightMargin = px(52);
        header.addView(titleCol, titleColLp);

        styleCornerBtn = new FrameLayout(c);
        styleCornerBtn.setContentDescription("切换大肥鱼形象");
        styleCornerIc = new HanDockIcons.IconView(c, HanDockIcons.IconKind.PALETTE, HanSpace.textPrimary(light));
        styleCornerIc.setStrokeDp(1.65f);
        styleCornerBtn.addView(styleCornerIc, new FrameLayout.LayoutParams(px(15), px(15), Gravity.CENTER));
        styleCornerBtn.setOnClickListener(new OnClickListener() {
            public void onClick(View v) { quickToggleAvatarStyle(); }
        });
        styleCornerBtn.setOnLongClickListener(new OnLongClickListener() {
            public boolean onLongClick(View v) {
                openStyleMenu();
                return true;
            }
        });
        HanMotion.attachPressFeedback(styleCornerBtn);
        header.addView(styleCornerBtn, new FrameLayout.LayoutParams(px(44), px(44), Gravity.END | Gravity.CENTER_VERTICAL));

        addView(header, new LayoutParams(-1, -2));

        // ── Wave 9 Non-Blocking Top Banner Container (PA Suggestion + Low-Balance Alert, GONE when idle) ──
        topBannerBox = new LinearLayout(c);
        topBannerBox.setOrientation(VERTICAL);
        topBannerBox.setVisibility(GONE);
        LayoutParams tbLp = new LayoutParams(-1, -2);
        tbLp.topMargin = px(4);
        addView(topBannerBox, tbLp);

        // ── Generous Whale-Girl Hero Stage (~63% height, full-width Concept A framing) ──
        FrameLayout avatarStage = new FrameLayout(c);
        avatarStage.setClipChildren(false);
        avatarView = new WhaleGirlAvatarView(c);
        avatarView.setAmbientAccent(HanSpace.SAPPHIRE);
        String savedStyle = c.getSharedPreferences("launcher", Context.MODE_PRIVATE)
            .getString(WhaleGirlAvatarView.PREF_AVATAR_STYLE, WhaleGirlAvatarView.MODE_PORTRAIT);
        avatarView.setAvatarStyle(savedStyle);
        avatarView.setOnAvatarInteractionListener(new WhaleGirlAvatarView.OnAvatarInteractionListener() {
            public void onAvatarTapped(String bubbleText) {
                if (bubbleText != null && bubbleText.length() > 0 && entries.size() <= 1) {
                    appendAssistantBubble(bubbleText, "");
                }
            }
        });
        FrameLayout.LayoutParams avImgLp = new FrameLayout.LayoutParams(-1, -1);
        avImgLp.bottomMargin = px(18);
        avatarStage.addView(avatarView, avImgLp);

        voiceWave = new HanDockIcons.VoiceWaveView(c);
        voiceWave.setAccentColor(HanSpace.SAPPHIRE);
        avatarStage.addView(voiceWave, new FrameLayout.LayoutParams(-1, px(54), Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL));

        LayoutParams avLp = new LayoutParams(-1, 0, 0.70f);
        avLp.topMargin = px(2);
        addView(avatarStage, avLp);

        // ── Clean Floating Pill Chat Zone (~30%, centered rhythm below arc like Concept A) ──
        chatScroll = new ScrollView(c);
        chatScroll.setVerticalScrollBarEnabled(false);
        chatScroll.setFillViewport(true);
        chatList = new LinearLayout(c);
        chatList.setOrientation(VERTICAL);
        chatList.setGravity(Gravity.CENTER_VERTICAL);
        chatList.setPadding(px(2), px(4), px(2), px(4));
        chatList.setOnClickListener(new OnClickListener() {
            public void onClick(View v) { openComposeSheet(); }
        });
        chatScroll.addView(chatList, new FrameLayout.LayoutParams(-1, -2));

        LayoutParams scLp = new LayoutParams(-1, 0, 0.30f);
        scLp.topMargin = px(4);
        addView(chatScroll, scLp);

        if (whalePersona) {
            entries.add(new ChatEntry(false, "主人好呀，空调、导航、音乐都可以直接吩咐我～"));
        } else {
            entries.add(new ChatEntry(false, "DSHGO 已就绪，轻点此气泡或下方光球开始控车。"));
        }
        rebuildChatViews();
        initVoiceEngine(sp.getString(DshGoProviders.PREF_VOICE_MODE, DshGoVoiceEngine.MODE_AUTO));
        registerProactiveAndBalanceHooks(c);
        applyPalette();
    }

    /** Sleek Concept A Fluid Glass modal sheet for text typing, quick vehicle commands & Shizuku channel check. */
    public void openComposeSheet() {
        final Context c = getContext();
        final HanModalSheet sheet = new HanModalSheet(
            c, whalePersona ? "与大肥鱼对话" : "DSHGO 指令输入", "输入指令或一键快捷控车", light, 0.54f, 0.66f);

        // 1. Live Shizuku / HAL channel banner (semantic status dot, zero emoji)
        String chLabel;
        int chDotCol;
        if (BydHal.isDemoMode(c)) {
            chLabel = "演示模式 · 离线与语音控车已就绪（点此设置）";
            chDotCol = HanDesignTokens.STATUS_WARN;
        } else if (BydAutoServiceClient.isConnected()) {
            chLabel = "已直连实车 · 语音控车已就绪";
            chDotCol = HanDesignTokens.STATUS_OK;
        } else if (BydShizukuBridge.isReady(c)) {
            chLabel = "Shizuku 已授权 · 发送指令自动连接实车";
            chDotCol = HanDesignTokens.STATUS_INFO;
        } else {
            chLabel = "当前只读预览 · 设置车控权限";
            chDotCol = HanDesignTokens.STATUS_WARN;
        }
        LinearLayout chRow = new LinearLayout(c);
        chRow.setOrientation(HORIZONTAL);
        chRow.setGravity(Gravity.CENTER_VERTICAL);
        chRow.setPadding(px(14), px(10), px(14), px(10));
        chRow.setBackground(round(HanDesignTokens.surfaceCard(light), 14, HanDesignTokens.hairline(light)));
        chRow.addView(HanDesignTokens.statusDot(c, chDotCol, px(7)), new LinearLayout.LayoutParams(px(7), px(7)));
        TextView chTv = tv(chLabel, 12f, HanDesignTokens.textPrimary(light), true);
        LinearLayout.LayoutParams chtLp = new LinearLayout.LayoutParams(0, -2, 1f);
        chtLp.leftMargin = px(8);
        chRow.addView(chTv, chtLp);
        chRow.setOnClickListener(new OnClickListener() {
            public void onClick(View v) {
                sheet.dismissImmediate();
                if (host != null) host.onOpenChannelSettings();
            }
        });
        HanMotion.attachPressFeedback(chRow, HanMotion.PRESS_SCALE_CARD);
        LinearLayout.LayoutParams chLp = new LinearLayout.LayoutParams(-1, -2);
        chLp.bottomMargin = px(12);
        sheet.getBody().addView(chRow, chLp);

        // 2. Quick-command 2-row grid
        for (int row = 0; row < 2; row++) {
            LinearLayout r = new LinearLayout(c);
            r.setOrientation(HORIZONTAL);
            for (int col = 0; col < 3; col++) {
                int idx = row * 3 + col;
                if (idx >= CHIP_COMMANDS.length) break;
                final String cmd = CHIP_COMMANDS[idx][1];
                TextView btn = tv(CHIP_COMMANDS[idx][0], 12f, HanSpace.textPrimary(light), true);
                btn.setGravity(Gravity.CENTER);
                btn.setSingleLine(true);
                btn.setPadding(px(8), px(10), px(8), px(10));
                btn.setBackground(round(light ? 0x160F235E : 0x22FFFFFF, 14, HanSpace.glassRim(light)));
                btn.setOnClickListener(new OnClickListener() {
                    public void onClick(View v) {
                        sheet.dismiss();
                        submitPrompt(cmd);
                    }
                });
                HanMotion.attachPressFeedback(btn);
                LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(0, -2, 1f);
                if (col > 0) blp.leftMargin = px(8);
                r.addView(btn, blp);
            }
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(-1, -2);
            rlp.bottomMargin = px(8);
            sheet.getBody().addView(r, rlp);
        }

        // 3. Input row (EditText + Send + Voice)
        final LinearLayout bar = new LinearLayout(c);
        bar.setOrientation(HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(px(12), px(6), px(6), px(6));
        bar.setBackground(round(light ? 0x140F235E : 0x24FFFFFF, 16, HanSpace.glassRim(light)));

        final EditText et = new EditText(c);
        et.setSingleLine(true);
        et.setBackgroundColor(0x00000000);
        et.setTextSize(TypedValue.COMPLEX_UNIT_PX, 13f * k * HanDesignTokens.fontScale());
        et.setTextColor(HanSpace.textPrimary(light));
        et.setHintTextColor(HanSpace.textMuted(light));
        et.setHint(whalePersona ? "和大肥鱼说点什么… 例如：把空调调到22度" : "输入控车或导航指令…");
        et.setImeOptions(EditorInfo.IME_ACTION_SEND);
        et.setInputType(InputType.TYPE_CLASS_TEXT);
        et.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            public boolean onEditorAction(TextView v, int actionId, KeyEvent event) {
                if (actionId == EditorInfo.IME_ACTION_SEND || actionId == EditorInfo.IME_ACTION_DONE) {
                    String q = et.getText() != null ? et.getText().toString().trim() : "";
                    if (q.length() > 0) {
                        sheet.dismiss();
                        submitPrompt(q);
                    } else {
                        HanMotion.shakeError(bar);
                        sheet.showInlineFeedback("请先输入指令或点上方快捷按钮", false);
                    }
                    return true;
                }
                return false;
            }
        });
        bar.addView(et, new LinearLayout.LayoutParams(0, -2, 1f));

        TextView sendBtn = tv("发送", 12.5f, 0xFFFFFFFF, true);
        sendBtn.setGravity(Gravity.CENTER);
        sendBtn.setBackground(round(HanDesignTokens.ACCENT_PRIMARY, 12, 0));
        sendBtn.setPadding(px(16), px(9), px(16), px(9));
        sendBtn.setOnClickListener(new OnClickListener() {
            public void onClick(View v) {
                String q = et.getText() != null ? et.getText().toString().trim() : "";
                if (q.length() > 0) {
                    sheet.dismiss();
                    submitPrompt(q);
                } else {
                    HanMotion.shakeError(bar);
                    sheet.showInlineFeedback("请先输入指令或点上方快捷按钮", false);
                }
            }
        });
        HanMotion.attachPressFeedback(sendBtn);
        LinearLayout.LayoutParams sblp = new LinearLayout.LayoutParams(-2, px(42));
        sblp.leftMargin = px(8);
        bar.addView(sendBtn, sblp);

        TextView voiceBtn = tv("语音", 12.5f, HanDesignTokens.textPrimary(light), true);
        voiceBtn.setGravity(Gravity.CENTER);
        voiceBtn.setBackground(round(HanDesignTokens.surfaceControl(light), 12, HanDesignTokens.hairline(light)));
        voiceBtn.setPadding(px(14), px(9), px(14), px(9));
        voiceBtn.setOnClickListener(new OnClickListener() {
            public void onClick(View v) {
                sheet.dismiss();
                toggleVoice();
            }
        });
        HanMotion.attachPressFeedback(voiceBtn);
        LinearLayout.LayoutParams vblp = new LinearLayout.LayoutParams(-2, px(42));
        vblp.leftMargin = px(6);
        bar.addView(voiceBtn, vblp);

        LinearLayout.LayoutParams barLp = new LinearLayout.LayoutParams(-1, -2);
        barLp.topMargin = px(4);
        sheet.getBody().addView(bar, barLp);

        sheet.show();
    }

    public void refreshChannelPill() {
        // Channel status now lives cleanly in the top status pill and compose sheet.
    }

    public void setHost(Host host) {
        this.host = host;
    }

    public void setLightMode(boolean light) {
        if (this.light == light) return;
        this.light = light;
        applyPalette();
        rebuildChatViews();
    }

    public void setAmbientAccent(int accent) {
        this.accent = accent | 0xFF000000;
        avatarView.setAmbientAccent(this.accent);
        voiceWave.setAccentColor(this.accent);
        applyPalette();
    }

    public void setVehicleSpeedKmh(float kmh) {
        avatarView.setVehicleSpeedKmh(kmh);
    }

    public void triggerEmotion(WhaleAvatarEngine.ExpressionKind kind, float intensity) {
        avatarView.setExpression(kind, intensity);
    }

    public void reloadAvatarStyle() {
        String st = getContext().getSharedPreferences("launcher", Context.MODE_PRIVATE)
            .getString(WhaleGirlAvatarView.PREF_AVATAR_STYLE, WhaleGirlAvatarView.MODE_PORTRAIT);
        avatarView.reloadCustomAvatar();
        avatarView.setAvatarStyle(st);
    }

    public void quickToggleAvatarStyle() {
        String cur = avatarView.getAvatarStyle();
        String next = WhaleGirlAvatarView.MODE_CHIBI.equals(cur)
            ? WhaleGirlAvatarView.MODE_PORTRAIT : WhaleGirlAvatarView.MODE_CHIBI;
        saveAndApplyAvatarStyle(next);
        Toast.makeText(getContext(), WhaleGirlAvatarView.MODE_CHIBI.equals(next)
            ? "已切换：Q版大肥鱼（15 套动态精灵）" : "已切换：二次元半身立绘（默认）", Toast.LENGTH_SHORT).show();
    }

    public void openStyleMenu() {
        final HanModalSheet sheet = new HanModalSheet(getContext(), "大肥鱼形象与互动",
            "切换立绘风格、自定义图片或互动彩蛋", light, 0.50f, 0.62f);
        final HanDockIcons.IconKind[] icons = {
            HanDockIcons.IconKind.PALETTE,
            HanDockIcons.IconKind.STAR,
            HanDockIcons.IconKind.LAYERS,
            HanDockIcons.IconKind.HEART,
            HanDockIcons.IconKind.BOLT,
            HanDockIcons.IconKind.EXPAND
        };
        final String[] items = {
            "二次元半身立绘（默认）",
            "Q版大肥鱼（15 套动态精灵）",
            "导入自定义形象图片",
            "投喂大肥鱼",
            "陪大肥鱼玩耍",
            "展开完整智能对话面板"
        };
        for (int i = 0; i < items.length; i++) {
            final int w = i;
            LinearLayout row = HanModalSheet.iconPill(getContext(), icons[i], items[i],
                HanDesignTokens.surfaceCard(light), HanDesignTokens.textPrimary(light),
                HanDesignTokens.hairline(light), 13.5f);
            row.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            row.setMinimumHeight(sheet.px(48));
            row.setOnClickListener(new OnClickListener() {
                public void onClick(View v) {
                    sheet.dismiss();
                    if (w == 0) saveAndApplyAvatarStyle(WhaleGirlAvatarView.MODE_PORTRAIT);
                    else if (w == 1) saveAndApplyAvatarStyle(WhaleGirlAvatarView.MODE_CHIBI);
                    else if (w == 2) { if (host != null) host.onPickCustomAvatarImage(); }
                    else if (w == 3) {
                        avatarView.triggerPetAction("eat");
                        avatarView.setExpression(WhaleAvatarEngine.ExpressionKind.HAPPY, 0.95f);
                        appendAssistantBubble("唔姆唔姆～热腾腾的白米饭最棒啦！", "");
                    } else if (w == 4) {
                        avatarView.triggerPetAction("play");
                        avatarView.setExpression(WhaleAvatarEngine.ExpressionKind.HAPPY, 1.0f);
                        appendAssistantBubble("嘿嘿，转个圈圈给主人看～", "");
                    } else if (host != null) {
                        host.onExpandFullPanel();
                    }
                }
            });
            sheet.addSection(row, i == 0 ? 0 : 8);
        }
        sheet.show();
    }

    private void saveAndApplyAvatarStyle(String style) {
        getContext().getSharedPreferences("launcher", Context.MODE_PRIVATE)
            .edit().putString(WhaleGirlAvatarView.PREF_AVATAR_STYLE, style).apply();
        avatarView.setAvatarStyle(style);
    }

    public void setPersona(boolean whale) {
        this.whalePersona = whale;
        titleHeaderTv.setText(whale ? "Hi, 大肥鱼" : "Hi, DSHGO");
        try {
            SharedPreferences sp = getContext().getSharedPreferences(DshGoProviders.PREF_FILE, Context.MODE_PRIVATE);
            sp.edit().putBoolean(DshGoProviders.PREF_WHALE_PERSONA, whale).apply();
            DshGoProviders.Config cfg = DshGoProviders.loadConfig(getContext());
            cfg.whalePersona = whale;
            DshGoProviders.saveConfig(getContext(), cfg);
            DshGoRuntime rt = DshGoService.getRuntime();
            if (rt != null) rt.setConfig(cfg);
            if (localFallbackRuntime != null) localFallbackRuntime.setConfig(cfg);
        } catch (Throwable ignored) { }
        avatarView.setExpression(whale ? WhaleAvatarEngine.ExpressionKind.HAPPY : WhaleAvatarEngine.ExpressionKind.NEUTRAL, 0.8f);
        if (host != null) host.onPersonaChanged(whale);
    }

    public void syncVoiceMode(String mode) {
        if (voiceEngine != null) {
            voiceEngine.setVoiceMode(DshGoVoiceEngine.normalizeVoiceMode(mode));
        }
    }

    public void reloadVoiceSettings() {
        DshGoProviders.Config cfg = DshGoProviders.loadConfig(getContext());
        if (voiceEngine != null) {
            voiceEngine.setVoiceMode(DshGoVoiceEngine.normalizeVoiceMode(cfg.voiceMode));
            voiceEngine.setStrictEchoGuard(cfg.realtimeEchoGuard);
        }
        reloadWakeConfig();
    }

    public void openWakeTestDialog() {
        openWakeSimulateDialog();
    }

    public void toggleVoice() {
        if (voiceEngine == null) {
            openPromptDialog();
            return;
        }
        if (realtimeActive || voiceEngine.isRealtimeSessionActive()) {
            voiceEngine.stopRealtimeSession("已挂断实时语音，回到待命");
            realtimeActive = false;
            activeRealtimeReply = null;
            micActive = false;
            speakingActive = false;
            avatarView.setSyntheticSpeaking(false);
            updateStateUi(WhaleAvatarEngine.AvatarState.IDLE, "车载语音助手");
            return;
        }
        if (speakingActive) {
            interruptSpeech();
            return;
        }
        if (micActive) {
            voiceEngine.stopListening();
            micActive = false;
            updateStateUi(WhaleAvatarEngine.AvatarState.IDLE, "车载语音助手");
        } else {
            voiceEngine.startListening();
        }
    }

    public void interruptSpeech() {
        if (voiceEngine != null) voiceEngine.interruptSpeech();
        speakingActive = false;
        avatarView.setSyntheticSpeaking(false);
        updateStateUi(WhaleAvatarEngine.AvatarState.IDLE, "车载语音助手");
    }

    public void requestGracefulEndVoiceSession() {
        if (voiceEngine != null && (realtimeActive || voiceEngine.isRealtimeSessionActive())) {
            voiceEngine.scheduleGracefulEndSession("已退下，回到待命");
            subHeaderTv.setText("即将退下…");
            subHeaderTv.setTextColor(HanSpace.textSecondary(light));
            subHeaderTv.setVisibility(VISIBLE);
            return;
        }
        interruptSpeech();
    }

    private String lastSubmittedPrompt = "";
    private long lastSubmittedAtMs = 0L;

    public void submitPrompt(String rawPrompt) {
        final String prompt = rawPrompt != null ? rawPrompt.trim() : "";
        if (prompt.length() == 0) return;

        long nowMs = System.currentTimeMillis();
        if (prompt.equals(lastSubmittedPrompt) && (nowMs - lastSubmittedAtMs) < 1200L) {
            return;
        }
        lastSubmittedPrompt = prompt;
        lastSubmittedAtMs = nowMs;

        if (voiceEngine != null) {
            boolean rtOn = realtimeActive || voiceEngine.isRealtimeSessionActive();
            if (rtOn && DshGoLocalReflex.matchesEndSession(prompt)) {
                appendEntry(new ChatEntry(true, prompt));
                voiceEngine.stopRealtimeSession("已退下，回到待命");
                realtimeActive = false;
                activeRealtimeReply = null;
                micActive = false;
                speakingActive = false;
                avatarView.setSyntheticSpeaking(false);
                updateStateUi(WhaleAvatarEngine.AvatarState.IDLE, "车载语音助手");
                return;
            }
            DshGoLocalReflex.Decision dec = voiceEngine.getReflex().evaluate(
                prompt, speakingActive, busy || rtOn, false, nowMs);
            if (dec.kind == DshGoLocalReflex.CommandKind.STOP_SPEECH
                    || dec.kind == DshGoLocalReflex.CommandKind.END_SESSION) {
                interruptSpeech();
                return;
            }
            // If StepAudio 3 Realtime call is active, route text into the same session so local TTS
            // and Realtime never answer the same command twice.
            if (rtOn) {
                activeRealtimeReply = null;
                appendEntry(new ChatEntry(true, prompt));
                if (voiceEngine.sendRealtimeTextTurn(prompt)) {
                    avatarView.setExpression(WhaleAvatarEngine.ExpressionKind.THINKING_UP, 0.7f);
                    return;
                }
            }
        }
        if (busy) {
            Toast.makeText(getContext(), "大肥鱼正在思考上一条指令，请稍等～", Toast.LENGTH_SHORT).show();
            return;
        }

        if (prompt.contains("你胖") || prompt.contains("肥鱼")) {
            avatarView.setExpression(WhaleAvatarEngine.ExpressionKind.SHY_TSUNDERE, 1.0f);
        } else {
            avatarView.setExpression(WhaleAvatarEngine.ExpressionKind.THINKING_UP, 0.7f);
        }
        avatarView.getEngine().setAttention(WhaleAvatarEngine.AttentionTarget.THINK_UP);

        appendEntry(new ChatEntry(true, prompt));
        final ChatEntry reply = new ChatEntry(false, "思考中…");
        appendEntry(reply);
        busy = true;
        updateStateUi(WhaleAvatarEngine.AvatarState.THINKING, "正在思考…");

        final Context appCtx = getContext().getApplicationContext();
        DshGoCarBinder.bind(appCtx);
        new Thread(new Runnable() {
            public void run() {
                final DshGoRuntime rt = resolveRuntime(appCtx);
                final StringBuilder textBuf = new StringBuilder();
                final StringBuilder reasonBuf = new StringBuilder();
                final boolean[] speechScheduled = {false};
                DshGoRuntime.RunResult res = rt.run(prompt, new DshGoRuntime.EventListener() {
                    public void onTextDelta(final String delta) {
                        if (delta == null || delta.length() == 0) return;
                        textBuf.append(delta);
                        if (voiceEngine != null) voiceEngine.speakStreamingDelta(delta);
                        final String curTxt = textBuf.toString();
                        ui.post(new Runnable() {
                            public void run() {
                                reply.text = curTxt;
                                if (!speechScheduled[0] && curTxt.length() >= 4) {
                                    speechScheduled[0] = true;
                                    avatarView.scheduleSpeechText(curTxt);
                                }
                                avatarView.setSyntheticSpeaking(true);
                                updateStateUi(WhaleAvatarEngine.AvatarState.SPEAKING, "正在播报…");
                                rebuildChatViews();
                            }
                        });
                    }

                    public void onReasoningDelta(String delta) {
                        if (delta == null) return;
                        reasonBuf.append(delta);
                        final String curR = reasonBuf.toString();
                        ui.post(new Runnable() {
                            public void run() {
                                reply.reasoning = curR;
                                rebuildChatViews();
                            }
                        });
                    }

                    public void onToolStart(final String toolName, JSONObject args) {
                        ui.post(new Runnable() {
                            public void run() {
                                updateStateUi(WhaleAvatarEngine.AvatarState.WORKING, "正在执行 " + shortToolLabel(toolName));
                                avatarView.getEngine().setAttention(
                                    "amap_nav".equals(toolName) || "china_navigate".equals(toolName)
                                        ? WhaleAvatarEngine.AttentionTarget.MAP_CENTER
                                        : "china_play_music".equals(toolName)
                                            ? WhaleAvatarEngine.AttentionTarget.MUSIC_RIGHT
                                            : WhaleAvatarEngine.AttentionTarget.USER);
                            }
                        });
                    }

                    public void onToolEnd(final String toolName, final JSONObject result) {
                        final String chip = (result != null && result.optBoolean("ok", true) ? "✓ " : "! ")
                            + shortToolLabel(toolName);
                        ui.post(new Runnable() {
                            public void run() {
                                reply.toolChips.add(chip);
                                rebuildChatViews();
                                if (host != null) host.onLayoutOrTelemetryChanged();
                            }
                        });
                    }

                    public void onDone(DshGoRuntime.RunResult result) { }
                    public void onError(String error) { }
                });
                if (voiceEngine != null) voiceEngine.flushSpeech();
                final DshGoRuntime.RunResult finalRes = res;
                ui.post(new Runnable() {
                    public void run() {
                        busy = false;
                        if (finalRes != null && finalRes.ok) {
                            if (finalRes.text != null && finalRes.text.length() > 0) reply.text = finalRes.text;
                            if (finalRes.reasoning != null && finalRes.reasoning.length() > 0) reply.reasoning = finalRes.reasoning;
                            if (reply.text.length() == 0) reply.text = "搞定啦～";
                            avatarView.scheduleSpeechText(reply.text);
                            avatarView.setExpression(WhaleAvatarEngine.ExpressionKind.SMILE, 0.8f);
                            updateStateUi(WhaleAvatarEngine.AvatarState.SUCCESS, "已完成");
                            if (host != null) host.onLayoutOrTelemetryChanged();
                        } else {
                            String err = finalRes != null && finalRes.error.length() > 0 ? finalRes.error : "调用失败";
                            reply.text = "呜…出错啦：" + err;
                            avatarView.scheduleSpeechText(reply.text);
                            avatarView.setExpression(WhaleAvatarEngine.ExpressionKind.ALERT, 0.9f);
                            updateStateUi(WhaleAvatarEngine.AvatarState.ERROR, "调用异常");
                        }
                        avatarView.setSyntheticSpeaking(false);
                        avatarView.getEngine().setAttention(WhaleAvatarEngine.AttentionTarget.USER);
                        rebuildChatViews();
                        ui.postDelayed(new Runnable() {
                            public void run() {
                                if (!busy && !micActive && !speakingActive && !realtimeActive) {
                                    updateStateUi(WhaleAvatarEngine.AvatarState.IDLE, "车载语音助手");
                                }
                            }
                        }, 1800);
                    }
                });
            }
        }, "HanAiPilotTurn").start();
    }

    public void release() {
        released = true;
        ui.removeCallbacksAndMessages(null);
        Context app = getContext() != null ? getContext().getApplicationContext() : null;
        if (app != null) {
            try {
                DshGoProactiveHub hub = DshGoProactiveHub.getInstance(app);
                hub.removeUiListener(paUiListener);
                hub.clearVoiceBusySupplierIfSame(voiceBusySupplier);
            } catch (Throwable ignored) { }
        }
        voiceBusySupplier = null;
        try { DshGoBalanceClient.removeListener(balanceUiListener); } catch (Throwable ignored) { }
        DshGoVoiceEngine ve = voiceEngine;
        voiceEngine = null;
        if (ve != null) {
            try { ve.release(); } catch (Throwable ignored) { }
        }
        if (localFallbackRuntime != null) {
            try { localFallbackRuntime.close(); } catch (Throwable ignored) { }
            localFallbackRuntime = null;
        }
        avatarView.release();
    }

    private void registerProactiveAndBalanceHooks(Context c) {
        if (c == null) return;
        Context app = c.getApplicationContext();
        DshGoProactiveHub hub = DshGoProactiveHub.getInstance(app);
        voiceBusySupplier = new DshGoProactiveHub.VoiceBusySupplier() {
            public boolean isVoiceBusy() {
                DshGoVoiceEngine ve = voiceEngine;
                return busy || micActive || speakingActive || realtimeActive
                        || (ve != null && (ve.isListening() || ve.isSpeaking() || ve.isRealtimeSessionActive()));
            }
        };
        hub.setVoiceBusySupplier(voiceBusySupplier);
        hub.addUiListener(paUiListener);
        DshGoProactiveHub.ProactiveSuggestion existing = hub.getActiveSuggestion();
        if (existing != null) {
            activePaBanner = existing;
            long remMs = (existing.createdAtMs + existing.ttlSec * 1000L) - System.currentTimeMillis();
            ui.removeCallbacks(paExpireTask);
            ui.postDelayed(paExpireTask, Math.max(1000L, remMs));
        }
        DshGoBalanceClient.addListener(balanceUiListener);
        DshGoBalanceClient.BalanceSnapshot cachedBal = DshGoBalanceClient.loadCached(app);
        if (cachedBal != null) {
            updateBalanceBannerFromSnapshot(cachedBal);
        } else {
            rebuildTopBanners();
        }
    }

    private void updateBalanceBannerFromSnapshot(DshGoBalanceClient.BalanceSnapshot snap) {
        Context app = getContext() != null ? getContext().getApplicationContext() : null;
        if (app == null || snap == null) return;
        float threshold = DshGoBalanceClient.getAlertThreshold(app);
        DshGoBalanceClient.AccountBalance urgent = snap.findMostUrgentAlert(threshold);
        if (urgent == null) {
            activeBalanceBanner = null;
            dismissedBalanceKey = "";
        } else {
            String key = urgent.channel + ":" + urgent.status;
            if (!key.equals(dismissedBalanceKey)) {
                activeBalanceBanner = urgent;
            }
        }
        rebuildTopBanners();
    }

    private void rebuildTopBanners() {
        topBannerBox.removeAllViews();
        final Context c = getContext();
        if (c == null) return;
        boolean any = false;

        if (activeBalanceBanner != null) {
            final DshGoBalanceClient.AccountBalance ab = activeBalanceBanner;
            boolean critical = DshGoBalanceClient.STATUS_EXHAUSTED.equals(ab.status)
                    || (ab.hasNumericBalance() && ab.totalBalance <= DshGoBalanceClient.CRITICAL_REDLINE_BALANCE);
            int dotCol = critical ? HanDesignTokens.STATUS_DANGER : HanDesignTokens.STATUS_WARN;
            int bgCol = light ? 0xE6FFF4E5 : (critical ? 0xCC4A1B24 : 0xCC423117);
            int strokeCol = HanSpace.blendAlpha(dotCol, 0.55f);

            LinearLayout bar = new LinearLayout(c);
            bar.setOrientation(HORIZONTAL);
            bar.setGravity(Gravity.CENTER_VERTICAL);
            bar.setPadding(px(10), px(7), px(8), px(7));
            bar.setBackground(round(bgCol, 12, strokeCol));
            bar.addView(HanDesignTokens.statusDot(c, dotCol, px(7)), new LayoutParams(px(7), px(7)));

            String txt = DshGoBalanceClient.STATUS_EXHAUSTED.equals(ab.status)
                    ? (ab.providerLabel + " 余额已耗尽（402）")
                    : (ab.providerLabel + " 余额告急：" + ab.currencySymbol()
                        + String.format(Locale.US, "%.2f", ab.totalBalance));
            TextView msgTv = tv(txt, 11f, HanSpace.textPrimary(light), true);
            msgTv.setSingleLine(true);
            msgTv.setEllipsize(TextUtils.TruncateAt.END);
            LayoutParams mtLp = new LayoutParams(0, -2, 1f);
            mtLp.leftMargin = px(6);
            bar.addView(msgTv, mtLp);

            TextView closeBtn = tv("关闭", 10.5f, HanSpace.textSecondary(light), true);
            closeBtn.setPadding(px(8), px(4), px(8), px(4));
            closeBtn.setBackground(round(HanDesignTokens.surfaceControl(light), 8, 0));
            closeBtn.setOnClickListener(new OnClickListener() {
                public void onClick(View v) {
                    dismissedBalanceKey = ab.channel + ":" + ab.status;
                    activeBalanceBanner = null;
                    rebuildTopBanners();
                }
            });
            HanMotion.attachPressFeedback(closeBtn);
            LayoutParams cbLp = new LayoutParams(-2, -2);
            cbLp.leftMargin = px(6);
            bar.addView(closeBtn, cbLp);
            topBannerBox.addView(bar, new LayoutParams(-1, -2));
            any = true;
        }

        if (activePaBanner != null) {
            final DshGoProactiveHub.ProactiveSuggestion s = activePaBanner;
            int accentCol = "high".equals(s.priority) ? HanDesignTokens.STATUS_WARN : HanSpace.SAPPHIRE;
            int bgCol = light ? 0xE6EAF4FF : 0xCC1C354A;
            int strokeCol = HanSpace.blendAlpha(accentCol, 0.55f);

            LinearLayout card = new LinearLayout(c);
            card.setOrientation(VERTICAL);
            card.setPadding(px(10), px(8), px(10), px(8));
            card.setBackground(round(bgCol, 13, strokeCol));

            LinearLayout titleRow = new LinearLayout(c);
            titleRow.setOrientation(HORIZONTAL);
            titleRow.setGravity(Gravity.CENTER_VERTICAL);
            titleRow.addView(HanDesignTokens.statusDot(c, accentCol, px(7)), new LayoutParams(px(7), px(7)));
            TextView tTv = tv(s.title, 11.5f, HanSpace.textPrimary(light), true);
            tTv.setSingleLine(true);
            tTv.setEllipsize(TextUtils.TruncateAt.END);
            LayoutParams ttLp = new LayoutParams(0, -2, 1f);
            ttLp.leftMargin = px(6);
            titleRow.addView(tTv, ttLp);
            card.addView(titleRow, new LayoutParams(-1, -2));

            if (s.body.length() > 0) {
                TextView bTv = tv(s.body, 10.5f, HanSpace.textSecondary(light), false);
                bTv.setMaxLines(3);
                bTv.setEllipsize(TextUtils.TruncateAt.END);
                bTv.setLineSpacing(px(1.5f), 1.0f);
                LayoutParams btLp = new LayoutParams(-1, -2);
                btLp.topMargin = px(4);
                card.addView(bTv, btLp);
            }

            LinearLayout actRow = new LinearLayout(c);
            actRow.setOrientation(HORIZONTAL);
            actRow.setGravity(Gravity.CENTER_VERTICAL);
            if (s.hasAction()) {
                // Explicitly show target tool label so untrusted actionLabel can never spoof tool intent.
                TextView toolHint = tv("操作：" + shortToolLabel(s.actionTool), 9.5f, HanSpace.textMuted(light), false);
                toolHint.setSingleLine(true);
                toolHint.setEllipsize(TextUtils.TruncateAt.END);
                actRow.addView(toolHint, new LayoutParams(0, -2, 1f));

                TextView runBtn = tv(s.actionLabel.length() > 0 ? s.actionLabel : "执行", 11f, 0xFFFFFFFF, true);
                runBtn.setPadding(px(12), px(5), px(12), px(5));
                runBtn.setBackground(round(HanDesignTokens.ACCENT_PRIMARY, 9, 0));
                runBtn.setOnClickListener(new OnClickListener() {
                    public void onClick(View v) {
                        executePaSuggestionViaSafetyGate(s);
                    }
                });
                HanMotion.attachPressFeedback(runBtn);
                LayoutParams rl = new LayoutParams(-2, -2);
                rl.leftMargin = px(6);
                actRow.addView(runBtn, rl);
            } else {
                actRow.addView(new View(c), new LayoutParams(0, 1, 1f));
            }
            TextView dismissBtn = tv("忽略", 11f, HanSpace.textSecondary(light), true);
            dismissBtn.setPadding(px(12), px(5), px(12), px(5));
            dismissBtn.setBackground(round(HanDesignTokens.surfaceControl(light), 9, 0));
            dismissBtn.setOnClickListener(new OnClickListener() {
                public void onClick(View v) {
                    activePaBanner = null;
                    ui.removeCallbacks(paExpireTask);
                    rebuildTopBanners();
                    Context app = getContext() != null ? getContext().getApplicationContext() : null;
                    if (app != null) {
                        DshGoProactiveHub.getInstance(app).submitFeedbackAsync(app, s.id, "dismissed");
                    }
                }
            });
            HanMotion.attachPressFeedback(dismissBtn);
            LayoutParams dlp = new LayoutParams(-2, -2);
            dlp.leftMargin = px(6);
            actRow.addView(dismissBtn, dlp);

            LayoutParams arLp = new LayoutParams(-1, -2);
            arLp.topMargin = px(6);
            card.addView(actRow, arLp);

            LayoutParams cLp = new LayoutParams(-1, -2);
            if (any) cLp.topMargin = px(5);
            topBannerBox.addView(card, cLp);
            any = true;
        }

        topBannerBox.setVisibility(any ? VISIBLE : GONE);
    }

    private void executePaSuggestionViaSafetyGate(final DshGoProactiveHub.ProactiveSuggestion s) {
        if (s == null || !s.hasAction() || released) return;
        activePaBanner = null;
        ui.removeCallbacks(paExpireTask);
        rebuildTopBanners();
        final Context appCtx = getContext().getApplicationContext();
        DshGoCarBinder.bind(appCtx);
        DshGoProactiveHub.getInstance(appCtx).submitFeedbackAsync(appCtx, s.id, "accepted");
        new Thread(new Runnable() {
            public void run() {
                // Fail-closed: never allow a HIGH_RISK PA suggestion to show a modal or actuate when
                // live vehicle speed is unknown/unavailable (could be driving without HAL telemetry).
                if (DshGoSafetyGate.classify(s.actionTool, s.actionArgs) == DshGoSafetyGate.Risk.HIGH_RISK
                        && !BydHal.isDemoMode(appCtx)) {
                    BydHal.Snapshot snap = BydHal.readSnapshot(appCtx);
                    if (snap == null || snap.speedKmh == null || Float.isNaN(snap.speedKmh.floatValue())) {
                        ui.post(new Runnable() {
                            public void run() {
                                if (released) return;
                                appendAssistantBubble("安全拦截：未获取到实时车速，已阻止高风险主动建议（"
                                        + shortToolLabel(s.actionTool) + "），请在停稳并连接车控后手动操作。", "");
                            }
                        });
                        return;
                    }
                }
                DshGoRuntime rt = resolveRuntime(appCtx);
                DshGoSafetyGate gate = rt != null ? rt.getSafetyGate() : new DshGoSafetyGate();
                final JSONObject res = DshGoVehicleTools.execute(
                        s.actionTool, s.actionArgs, gate, createSafetyApprovalHandler());
                ui.post(new Runnable() {
                    public void run() {
                        if (released) return;
                        String msg = res != null ? res.optString("message", res.optString("error", "已执行建议")) : "已执行建议";
                        appendAssistantBubble(msg, "");
                        if (host != null) host.onLayoutOrTelemetryChanged();
                    }
                });
            }
        }, "HanPaExec").start();
    }

    private DshGoSafetyGate.ApprovalHandler createSafetyApprovalHandler() {
        return new DshGoSafetyGate.ApprovalHandler() {
            public boolean approve(final String toolName, final JSONObject args, final String reason, final long timeoutMs) {
                if (released) return false;
                final boolean[] result = {false};
                final java.util.concurrent.CountDownLatch latch = new java.util.concurrent.CountDownLatch(1);
                final HanModalSheet[] holder = new HanModalSheet[1];
                ui.post(new Runnable() {
                    public void run() {
                        if (released) {
                            latch.countDown();
                            return;
                        }
                        try {
                            String title = "高风险语音操作确认：" + shortToolLabel(toolName);
                            String msg = (reason != null && reason.length() > 0 ? reason : "涉及车辆安全状态变更，请驾驶员确认执行。")
                                + "\n\n（未操作将在 " + Math.max(10, timeoutMs / 1000L) + " 秒后自动取消）";
                            HanModalSheet sheet = HanModalSheet.showConfirm(
                                getContext(), light, title, msg, "确认执行", "取消", false,
                                new Runnable() {
                                    public void run() {
                                        result[0] = true;
                                        latch.countDown();
                                    }
                                },
                                new Runnable() {
                                    public void run() {
                                        result[0] = false;
                                        latch.countDown();
                                    }
                                });
                            holder[0] = sheet;
                            if (!sheet.isShowing()) {
                                latch.countDown();
                            }
                        } catch (Throwable ignored) {
                            latch.countDown();
                        }
                    }
                });
                try {
                    long waitMs = timeoutMs > 0L ? Math.min(60000L, timeoutMs) : 60000L;
                    latch.await(waitMs, java.util.concurrent.TimeUnit.MILLISECONDS);
                } catch (InterruptedException ignored) { }
                ui.post(new Runnable() {
                    public void run() {
                        if (holder[0] != null && holder[0].isShowing()) {
                            holder[0].dismiss();
                        }
                    }
                });
                return result[0];
            }
        };
    }

    private DshGoRuntime resolveRuntime(Context appCtx) {
        DshGoRuntime svcRt = DshGoService.getRuntime();
        if (svcRt != null) return svcRt;
        if (localFallbackRuntime == null) {
            File dir = new File(appCtx.getFilesDir(), DshGoRuntime.CANONICAL_SESSION_REL_DIR);
            DshGoProviders.Config cfg = DshGoProviders.loadConfig(appCtx);
            if (DshGoProviders.MODE_EMBEDDED.equals(cfg.mode) && (cfg.apiKey == null || cfg.apiKey.trim().length() == 0)) {
                cfg.mode = DshGoProviders.MODE_OFFLINE;
            }
            localFallbackRuntime = new DshGoRuntime(appCtx, dir, cfg);
        } else {
            DshGoProviders.Config cfg = DshGoProviders.loadConfig(appCtx);
            if (DshGoProviders.MODE_EMBEDDED.equals(cfg.mode) && (cfg.apiKey == null || cfg.apiKey.trim().length() == 0)) {
                cfg.mode = DshGoProviders.MODE_OFFLINE;
            }
            localFallbackRuntime.setConfig(cfg);
        }
        return localFallbackRuntime;
    }

    private void initVoiceEngine(String mode) {
        try {
            voiceEngine = new DshGoVoiceEngine(getContext().getApplicationContext(), new DshGoVoiceEngine.Listener() {
                public void onStateChanged(final String state) {
                    ui.post(new Runnable() {
                        public void run() {
                            if ("listening".equals(state)) {
                                micActive = true;
                                speakingActive = false;
                                updateStateUi(WhaleAvatarEngine.AvatarState.LISTENING, "倾听中…");
                            } else if ("speaking".equals(state)) {
                                speakingActive = true;
                                updateStateUi(WhaleAvatarEngine.AvatarState.SPEAKING, "播报中…");
                            } else {
                                micActive = false;
                                speakingActive = false;
                                if (!busy && !realtimeActive) updateStateUi(WhaleAvatarEngine.AvatarState.IDLE, "车载语音助手");
                            }
                            emitOrb(0f, state);
                        }
                    });
                }

                public void onMicRms(final float rms) {
                    ui.post(new Runnable() {
                        public void run() {
                            avatarView.feedMicEnergy(rms);
                            voiceWave.setEnergy(rms);
                            voiceWave.setActive(micActive || realtimeActive || speakingActive);
                            emitOrb(rms, realtimeActive ? "realtime" : (micActive ? "listening" : "idle"));
                        }
                    });
                }

                public void onTtsRms(final float rms) {
                    ui.post(new Runnable() {
                        public void run() {
                            avatarView.feedMicEnergy(rms);
                            voiceWave.setEnergy(rms);
                            voiceWave.setActive(rms > 0.02f || speakingActive || realtimeActive);
                            emitOrb(rms, realtimeActive ? "realtime" : (speakingActive ? "speaking" : "idle"));
                        }
                    });
                }

                public void onPartialTranscript(final String text) {
                    ui.post(new Runnable() {
                        public void run() {
                            if (text != null && text.length() > 0) {
                                subHeaderTv.setText(text);
                                subHeaderTv.setVisibility(VISIBLE);
                            }
                        }
                    });
                }

                public void onFinalTranscript(final String text) {
                    ui.post(new Runnable() {
                        public void run() {
                            if (voiceEngine != null && (realtimeActive || voiceEngine.isRealtimeSessionActive())) return;
                            if (text != null && text.trim().length() > 0) submitPrompt(text);
                        }
                    });
                }

                public void onAssistantAudioDelta(byte[] pcm16, int len) {
                    avatarView.feedPcm16(pcm16, len);
                }

                public void onAssistantTranscriptDelta(final String delta) {
                    if (delta == null || delta.length() == 0) return;
                    ui.post(new Runnable() {
                        public void run() {
                            if (activeRealtimeReply == null) {
                                activeRealtimeReply = new ChatEntry(false, "");
                                appendEntry(activeRealtimeReply);
                            }
                            activeRealtimeReply.text = activeRealtimeReply.text + delta;
                            avatarView.scheduleSpeechText(delta);
                            avatarView.setState(WhaleAvatarEngine.AvatarState.SPEAKING);
                            rebuildChatViews();
                        }
                    });
                }

                public void onBargeIn() {
                    ui.post(new Runnable() {
                        public void run() {
                            speakingActive = false;
                            activeRealtimeReply = null;
                            avatarView.setSyntheticSpeaking(false);
                            updateStateUi(WhaleAvatarEngine.AvatarState.LISTENING, realtimeActive ? "实时倾听中" : "倾听中…");
                        }
                    });
                }

                public void onError(final String msg) {
                    ui.post(new Runnable() {
                        public void run() {
                            if (!realtimeActive) {
                                micActive = false;
                                emitOrb(0f, "error");
                            }
                            if (msg != null && msg.length() > 0) {
                                Toast.makeText(getContext(), msg, Toast.LENGTH_SHORT).show();
                            }
                        }
                    });
                }
            });
            voiceEngine.setVoiceMode(DshGoVoiceEngine.normalizeVoiceMode(mode));
            voiceEngine.setRealtimeEventListener(new DshGoVoiceEngine.RealtimeEventListener() {
                public void onRealtimeSessionState(final boolean active, final String label, final int elapsedSec) {
                    ui.post(new Runnable() {
                        public void run() {
                            realtimeActive = active;
                            if (!active) {
                                activeRealtimeReply = null;
                                micActive = false;
                                speakingActive = false;
                                avatarView.setSyntheticSpeaking(false);
                                voiceWave.setActive(false);
                                if (!busy) {
                                    updateStateUi(WhaleAvatarEngine.AvatarState.IDLE, "车载语音助手");
                                } else {
                                    subHeaderTv.setText("正在思考…");
                                    subHeaderTv.setVisibility(VISIBLE);
                                }
                            } else {
                                voiceWave.setActive(true);
                                int mm = elapsedSec / 60;
                                int ss = elapsedSec % 60;
                                subHeaderTv.setText(String.format(Locale.US, "实时通话 %02d:%02d", mm, ss));
                                subHeaderTv.setTextColor(light ? 0xFF006B50 : 0xFF2CE6B3);
                                subHeaderTv.setVisibility(VISIBLE);
                                emitOrb(0.28f, "realtime");
                            }
                        }
                    });
                }

                public void onRealtimeUserTranscript(final String text) {
                    if (text == null || text.trim().length() == 0) return;
                    final String clean = text.trim();
                    ui.post(new Runnable() {
                        public void run() {
                            activeRealtimeReply = null;
                            appendEntry(new ChatEntry(true, clean));
                            if (realtimeActive && DshGoLocalReflex.matchesEndSession(clean)) {
                                subHeaderTv.setText("即将退下…");
                                subHeaderTv.setTextColor(HanSpace.textSecondary(light));
                                subHeaderTv.setVisibility(VISIBLE);
                            }
                        }
                    });
                }

                public void onRealtimeThinkingDelta(final String delta) {
                    if (delta == null || delta.length() == 0) return;
                    ui.post(new Runnable() {
                        public void run() {
                            if (activeRealtimeReply == null) {
                                activeRealtimeReply = new ChatEntry(false, "");
                                appendEntry(activeRealtimeReply);
                            }
                            activeRealtimeReply.reasoning = activeRealtimeReply.reasoning + delta;
                            avatarView.setState(WhaleAvatarEngine.AvatarState.THINKING);
                            rebuildChatViews();
                        }
                    });
                }

                public void onRealtimeToolEvent(final String toolName, final boolean done, final String summary) {
                    if (released) return;
                    ui.post(new Runnable() {
                        public void run() {
                            if (released) return;
                            if (activeRealtimeReply == null) {
                                activeRealtimeReply = new ChatEntry(false, "");
                                appendEntry(activeRealtimeReply);
                            }
                            String label = shortToolLabel(toolName);
                            String pendingChip = "… " + label;
                            String doneChip = "✓ " + label;
                            int idx = activeRealtimeReply.toolChips.indexOf(pendingChip);
                            if (done) {
                                if (idx >= 0) activeRealtimeReply.toolChips.set(idx, doneChip);
                                else if (!activeRealtimeReply.toolChips.contains(doneChip)) activeRealtimeReply.toolChips.add(doneChip);
                            } else {
                                if (idx < 0) activeRealtimeReply.toolChips.add(pendingChip);
                                if (summary != null && summary.trim().length() > 0) {
                                    subHeaderTv.setText(label + " · " + summary.trim());
                                    subHeaderTv.setTextColor(HanSpace.textSecondary(light));
                                    subHeaderTv.setVisibility(VISIBLE);
                                }
                            }
                            rebuildChatViews();
                            if (done && host != null) host.onLayoutOrTelemetryChanged();
                        }
                    });
                }

                public void onRealtimeFallbackToLocal(final String reason) {
                    if (released) return;
                    ui.post(new Runnable() {
                        public void run() {
                            if (released) return;
                            realtimeActive = false;
                            activeRealtimeReply = null;
                            subHeaderTv.setText("本地语音降级");
                            subHeaderTv.setTextColor(light ? 0xFF815400 : 0xFFF6C344);
                            subHeaderTv.setVisibility(VISIBLE);
                            emitOrb(0f, "idle");
                            if (reason != null && reason.length() > 0) {
                                Toast.makeText(getContext(), reason, Toast.LENGTH_SHORT).show();
                            }
                        }
                    });
                }

                public void onRealtimeResponseDone(final String responseId, final String status) {
                    if (released) return;
                    ui.post(new Runnable() {
                        public void run() {
                            if (released) return;
                            activeRealtimeReply = null;
                            speakingActive = false;
                            avatarView.setSyntheticSpeaking(false);
                        }
                    });
                }
            });
            voiceEngine.setApprovalHandler(createSafetyApprovalHandler());
            voiceEngine.setWakeListener(new DshGoVoiceEngine.WakeListener() {
                public void onWakeTriggered(final String wakeWord, final String remainderCommand, final boolean noWakeQuick) {
                    ui.post(new Runnable() {
                        public void run() {
                            avatarView.setExpression(WhaleAvatarEngine.ExpressionKind.SURPRISED, 0.9f);
                            avatarView.getEngine().setAttention(WhaleAvatarEngine.AttentionTarget.USER);
                            if (remainderCommand != null && remainderCommand.trim().length() > 0) {
                                String rem = remainderCommand.trim();
                                if (voiceEngine != null && (realtimeActive || voiceEngine.isRealtimeSessionActive())) {
                                    voiceEngine.sendRealtimeTextTurn(rem);
                                } else {
                                    submitPrompt(rem);
                                }
                            } else {
                                updateStateUi(WhaleAvatarEngine.AvatarState.LISTENING, "我在听～");
                                avatarView.scheduleSpeechText("主人，我在听呢～");
                                if (voiceEngine != null) voiceEngine.startListening();
                            }
                        }
                    });
                }

                public void onStandbyStateChanged(final boolean standbyActive, final String statusText) {
                    ui.post(new Runnable() {
                        public void run() {
                            wakeStandby = standbyActive;
                            styleCornerIcons();
                        }
                    });
                }
            });
            DshGoProviders.Config initCfg = DshGoProviders.loadConfig(getContext());
            voiceEngine.setVoiceMode(DshGoVoiceEngine.normalizeVoiceMode(mode != null ? mode : initCfg.voiceMode));
            voiceEngine.setStrictEchoGuard(initCfg.realtimeEchoGuard);
            voiceEngine.setWakeConfig(wakeWordCsv, wakeEnabled, continuousSec, allowNoWakeQuick);
            if (wakeEnabled) voiceEngine.startWakeStandby();
        } catch (Throwable ignored) {
            voiceEngine = null;
        }
    }

    public void wakeFromHardwareButton() {
        avatarView.setExpression(WhaleAvatarEngine.ExpressionKind.HAPPY, 0.9f);
        avatarView.getEngine().setAttention(WhaleAvatarEngine.AttentionTarget.USER);
        if (realtimeActive && voiceEngine != null) {
            toggleVoice();
            return;
        }
        if (speakingActive) {
            interruptSpeech();
            return;
        }
        if (voiceEngine != null) {
            updateStateUi(WhaleAvatarEngine.AvatarState.LISTENING, "倾听中…");
            voiceEngine.startListening();
        } else {
            openPromptDialog();
        }
    }

    public void triggerSimulatedWake(String phrase) {
        String p = (phrase != null && phrase.trim().length() > 0)
            ? phrase.trim() : (firstWakeWord() + "，把空调调到22度");
        if (voiceEngine != null) {
            voiceEngine.simulateWakePhrase(p);
        } else {
            DshGoWakeWordMatcher.MatchResult mr = DshGoWakeWordMatcher.match(p, wakeWordCsv, allowNoWakeQuick);
            if (mr.matched && mr.remainderCommand.length() > 0) submitPrompt(mr.remainderCommand);
            else if (mr.matched) openPromptDialog();
            else submitPrompt(p);
        }
    }

    public void reloadWakeConfig() {
        SharedPreferences sp = getContext().getSharedPreferences(DshGoProviders.PREF_FILE, Context.MODE_PRIVATE);
        wakeWordCsv = sp.getString(DshGoProviders.PREF_WAKE_WORD, DshGoWakeWordMatcher.DEFAULT_WAKE_WORD);
        wakeEnabled = sp.getBoolean(DshGoProviders.PREF_WAKE_ENABLED, true);
        continuousSec = sp.getInt(DshGoProviders.PREF_CONTINUOUS_DIALOG_SEC, DshGoWakeWordMatcher.DEFAULT_CONTINUOUS_SEC);
        allowNoWakeQuick = sp.getBoolean(DshGoProviders.PREF_NOWAKE_QUICK, true);
        if (voiceEngine != null) {
            voiceEngine.setWakeConfig(wakeWordCsv, wakeEnabled, continuousSec, allowNoWakeQuick);
            if (wakeEnabled) voiceEngine.startWakeStandby();
            else voiceEngine.stopWakeStandby();
        }
        styleCornerIcons();
    }

    private void onWakePillShortTap() {
        boolean asrOk = false;
        try { asrOk = android.speech.SpeechRecognizer.isRecognitionAvailable(getContext()); } catch (Throwable ignored) { }
        if (!asrOk) {
            openWakeSimulateDialog();
            return;
        }
        wakeEnabled = !wakeEnabled;
        getContext().getSharedPreferences(DshGoProviders.PREF_FILE, Context.MODE_PRIVATE)
            .edit().putBoolean(DshGoProviders.PREF_WAKE_ENABLED, wakeEnabled).apply();
        reloadWakeConfig();
        Toast.makeText(getContext(), wakeEnabled ? ("已开启语音唤醒「" + firstWakeWord() + "」") : "已关闭语音唤醒待命", Toast.LENGTH_SHORT).show();
    }

    private void openWakeSimulateDialog() {
        final Context c = getContext();
        final HanModalSheet sheet = new HanModalSheet(c, "模拟语音唤醒测试",
            "输入唤醒短语体验一句话直达控制（长按左上角麦克风可自定义唤醒词）", light, 0.50f, 0.44f);
        final EditText et = new EditText(c);
        et.setSingleLine(true);
        et.setText(firstWakeWord() + "，把空调调到22度");
        et.setTextColor(HanDesignTokens.textPrimary(light));
        et.setHintTextColor(HanDesignTokens.textMuted(light));
        et.setPadding(sheet.px(14), sheet.px(12), sheet.px(14), sheet.px(12));
        et.setBackground(HanModalSheet.roundBg(c, HanDesignTokens.surfaceControl(light), 14, HanDesignTokens.hairline(light)));
        sheet.addSection(et, 0);

        LinearLayout btnRow = new LinearLayout(c);
        btnRow.setOrientation(HORIZONTAL);
        TextView customBtn = HanModalSheet.pill(c, "自定义唤醒词",
            HanDesignTokens.surfaceControl(light), HanDesignTokens.textPrimary(light), 13.5f);
        customBtn.setOnClickListener(new OnClickListener() {
            public void onClick(View v) { sheet.dismiss(); openWakeCustomizerDialog(); }
        });
        btnRow.addView(customBtn, new LinearLayout.LayoutParams(0, sheet.px(46), 1f));

        TextView fireBtn = HanModalSheet.pill(c, "触发唤醒",
            HanDesignTokens.ACCENT_PRIMARY, 0xFFFFFFFF, 13.5f);
        fireBtn.setOnClickListener(new OnClickListener() {
            public void onClick(View v) { sheet.dismiss(); triggerSimulatedWake(et.getText().toString()); }
        });
        LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(0, sheet.px(46), 1f);
        flp.leftMargin = sheet.px(10);
        btnRow.addView(fireBtn, flp);
        sheet.addSection(btnRow, 16);
        sheet.show();
    }

    public void openWakeCustomizerDialog() {
        final Context c = getContext();
        final HanModalSheet sheet = new HanModalSheet(c, "自定义唤醒词设置",
            "配置离线唤醒词、免唤醒快捷控车与连续对话窗口", light, 0.54f, 0.62f);
        LinearLayout card = sheet.sectionCard("唤醒参数");

        card.addView(HanModalSheet.tv(c, "唤醒词（逗号分隔，2–16 字）", 12f, HanDesignTokens.textSecondary(light), true));
        final EditText wordsEt = new EditText(c);
        wordsEt.setSingleLine(true);
        wordsEt.setText(wakeWordCsv);
        wordsEt.setTextColor(HanDesignTokens.textPrimary(light));
        wordsEt.setPadding(sheet.px(12), sheet.px(10), sheet.px(12), sheet.px(10));
        wordsEt.setBackground(HanModalSheet.roundBg(c, HanDesignTokens.surfaceControl(light), 12, HanDesignTokens.hairline(light)));
        LinearLayout.LayoutParams wlp = new LinearLayout.LayoutParams(-1, -2);
        wlp.topMargin = sheet.px(6);
        card.addView(wordsEt, wlp);

        final android.widget.CheckBox cbEnabled = new android.widget.CheckBox(c);
        cbEnabled.setText("开启语音唤醒待命");
        cbEnabled.setTextColor(HanDesignTokens.textPrimary(light));
        cbEnabled.setChecked(wakeEnabled);
        LinearLayout.LayoutParams c1 = new LinearLayout.LayoutParams(-1, -2);
        c1.topMargin = sheet.px(10);
        card.addView(cbEnabled, c1);

        final android.widget.CheckBox cbNoWake = new android.widget.CheckBox(c);
        cbNoWake.setText("允许免唤醒快捷控车（仅限安全指令）");
        cbNoWake.setTextColor(HanDesignTokens.textPrimary(light));
        cbNoWake.setChecked(allowNoWakeQuick);
        card.addView(cbNoWake);

        TextView secHdr = HanModalSheet.tv(c, "连续对话窗口（5–30 秒）", 12f, HanDesignTokens.textSecondary(light), true);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-1, -2);
        slp.topMargin = sheet.px(10);
        card.addView(secHdr, slp);
        final EditText secEt = new EditText(c);
        secEt.setSingleLine(true);
        secEt.setInputType(InputType.TYPE_CLASS_NUMBER);
        secEt.setText(String.valueOf(continuousSec));
        secEt.setTextColor(HanDesignTokens.textPrimary(light));
        secEt.setPadding(sheet.px(12), sheet.px(10), sheet.px(12), sheet.px(10));
        secEt.setBackground(HanModalSheet.roundBg(c, HanDesignTokens.surfaceControl(light), 12, HanDesignTokens.hairline(light)));
        LinearLayout.LayoutParams selp = new LinearLayout.LayoutParams(-1, -2);
        selp.topMargin = sheet.px(6);
        card.addView(secEt, selp);
        sheet.addSection(card, 0);

        LinearLayout btnRow = new LinearLayout(c);
        btnRow.setOrientation(HORIZONTAL);
        TextView testBtn = HanModalSheet.pill(c, "测试唤醒",
            HanDesignTokens.surfaceControl(light), HanDesignTokens.textPrimary(light), 13.5f);
        testBtn.setOnClickListener(new OnClickListener() {
            public void onClick(View v) { sheet.dismiss(); openWakeSimulateDialog(); }
        });
        btnRow.addView(testBtn, new LinearLayout.LayoutParams(0, sheet.px(46), 1f));

        TextView saveBtn = HanModalSheet.pill(c, "保存",
            HanDesignTokens.ACCENT_PRIMARY, 0xFFFFFFFF, 13.5f);
        saveBtn.setOnClickListener(new OnClickListener() {
            public void onClick(View v) {
                String norm = DshGoWakeWordMatcher.normalizeWakeWordCsvString(wordsEt.getText().toString());
                int sec = DshGoWakeWordMatcher.DEFAULT_CONTINUOUS_SEC;
                try { sec = Integer.parseInt(secEt.getText().toString().trim()); } catch (Throwable ignored) { }
                if (sec < 5) sec = 5;
                if (sec > 30) sec = 30;
                c.getSharedPreferences(DshGoProviders.PREF_FILE, Context.MODE_PRIVATE).edit()
                    .putString(DshGoProviders.PREF_WAKE_WORD, norm)
                    .putBoolean(DshGoProviders.PREF_WAKE_ENABLED, cbEnabled.isChecked())
                    .putBoolean(DshGoProviders.PREF_NOWAKE_QUICK, cbNoWake.isChecked())
                    .putInt(DshGoProviders.PREF_CONTINUOUS_DIALOG_SEC, sec)
                    .apply();
                HanConfigVault.backupAsync(c);
                reloadWakeConfig();
                sheet.dismiss();
                Toast.makeText(c, "已保存唤醒词：" + norm, Toast.LENGTH_SHORT).show();
            }
        });
        LinearLayout.LayoutParams svlp = new LinearLayout.LayoutParams(0, sheet.px(46), 1f);
        svlp.leftMargin = sheet.px(10);
        btnRow.addView(saveBtn, svlp);
        sheet.addSection(btnRow, 14);
        sheet.show();
    }

    private void openPromptDialog() {
        openComposeSheet();
    }

    private void appendAssistantBubble(String text, String reasoning) {
        ChatEntry e = new ChatEntry(false, text);
        e.reasoning = reasoning != null ? reasoning : "";
        appendEntry(e);
    }

    private void appendEntry(ChatEntry e) {
        entries.add(e);
        while (entries.size() > 8) entries.remove(0);
        rebuildChatViews();
    }

    private void rebuildChatViews() {
        chatList.removeAllViews();
        Context c = getContext();
        int start = Math.max(0, entries.size() - 4);
        for (int i = start; i < entries.size(); i++) {
            ChatEntry e = entries.get(i);
            LinearLayout wrap = new LinearLayout(c);
            wrap.setOrientation(VERTICAL);
            wrap.setGravity(e.isUser ? Gravity.END : Gravity.START);
            LinearLayout bubble = new LinearLayout(c);
            bubble.setOrientation(VERTICAL);
            bubble.setPadding(px(12), px(8), px(12), px(8));
            bubble.setOnClickListener(new OnClickListener() {
                public void onClick(View v) {
                    openComposeSheet();
                }
            });
            // Concept A exact sampled bubble palette (#48515A neutral-slate user, #2D4C60 cyan-rimmed assistant)
            int bg = e.isUser
                ? (light ? 0xD8E2ECFA : 0xBA3F4C5D)
                : (light ? 0xD8DFF4FF : 0xBF22455B);
            int stroke = e.isUser
                ? (light ? 0x33102247 : 0x36B0D2F2)
                : HanSpace.blendAlpha(HanSpace.SAPPHIRE, light ? 0.38f : 0.62f);
            bubble.setBackground(round(bg, 15, stroke));
            if (e.reasoning != null && e.reasoning.length() > 0) {
                TextView rTv = tv("思考 · " + (e.reasoning.length() > 42 ? e.reasoning.substring(0, 42) + "…" : e.reasoning),
                    9.5f, HanSpace.textMuted(light), false);
                rTv.setSingleLine(true);
                rTv.setEllipsize(TextUtils.TruncateAt.END);
                bubble.addView(rTv);
            }
            TextView msgTv = tv(e.text, 11.5f, HanSpace.textPrimary(light), false);
            msgTv.setSingleLine(false);
            msgTv.setHorizontallyScrolling(false);
            msgTv.setMaxLines(16);
            msgTv.setEllipsize(TextUtils.TruncateAt.END);
            msgTv.setLineSpacing(px(2.5f), 1.0f);
            bubble.addView(msgTv, new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));
            if (!e.toolChips.isEmpty()) {
                LinearLayout chips = new LinearLayout(c);
                chips.setOrientation(HORIZONTAL);
                int max = Math.min(3, e.toolChips.size());
                for (int j = 0; j < max; j++) {
                    TextView ct = tv(e.toolChips.get(j), 9.5f, HanSpace.SAPPHIRE, true);
                    ct.setPadding(px(6), px(2), px(6), px(2));
                    ct.setBackground(round(0x2838BDF8, 8, 0x4438BDF8));
                    LayoutParams clp = new LayoutParams(-2, -2);
                    if (j > 0) clp.leftMargin = px(4);
                    chips.addView(ct, clp);
                }
                LayoutParams chLp = new LayoutParams(-2, -2);
                chLp.topMargin = px(4);
                bubble.addView(chips, chLp);
            }
            LayoutParams bLp = new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
            if (e.isUser) bLp.leftMargin = px(24);
            else bLp.rightMargin = px(12);
            wrap.addView(bubble, bLp);
            LayoutParams wLp = new LayoutParams(-1, -2);
            if (i > start) wLp.topMargin = px(7);
            chatList.addView(wrap, wLp);
        }
        chatScroll.post(new Runnable() {
            public void run() { chatScroll.fullScroll(View.FOCUS_DOWN); }
        });
    }

    private void updateStateUi(WhaleAvatarEngine.AvatarState state, String label) {
        avatarView.setState(state);
        boolean showSub = label != null && label.trim().length() > 0 && state != WhaleAvatarEngine.AvatarState.IDLE;
        subHeaderTv.setText(showSub ? label : "");
        subHeaderTv.setVisibility(showSub ? VISIBLE : GONE);
        int col = state == WhaleAvatarEngine.AvatarState.ERROR ? (light ? 0xFFB42335 : 0xFFFF6B7A)
            : state == WhaleAvatarEngine.AvatarState.LISTENING ? (light ? 0xFF006B50 : 0xFF2CE6B3)
            : state == WhaleAvatarEngine.AvatarState.SPEAKING ? (light ? 0xFF1554B8 : HanSpace.SAPPHIRE)
            : HanSpace.textSecondary(light);
        subHeaderTv.setTextColor(col);
        voiceWave.setActive(state == WhaleAvatarEngine.AvatarState.LISTENING
            || state == WhaleAvatarEngine.AvatarState.SPEAKING || realtimeActive);
        emitOrb(state == WhaleAvatarEngine.AvatarState.IDLE ? 0f : 0.3f, state.name().toLowerCase(Locale.US));
    }

    private void emitOrb(float rms, String state) {
        if (host != null) host.onVoiceOrbUpdate(rms, state != null ? state : "idle");
    }

    private String firstWakeWord() {
        List<String> list = DshGoWakeWordMatcher.normalizeWakeWordCsv(wakeWordCsv);
        return list.isEmpty() ? DshGoWakeWordMatcher.DEFAULT_WAKE_WORD : list.get(0);
    }

    private void styleCornerIcons() {
        // Concept A whisper-subtle borderless corner icons (no bulky grey circles)
        if (wakeStandby) {
            micCornerBtn.setBackground(round(HanSpace.blendAlpha(0xFF2CE6B3, 0.22f), 13, 0x662CE6B3));
            micCornerIc.setColor(0xFF2CE6B3);
            micCornerBtn.setAlpha(0.95f);
        } else {
            micCornerBtn.setBackground(null);
            micCornerIc.setColor(wakeEnabled ? HanSpace.textSecondary(light) : HanSpace.textMuted(light));
            micCornerBtn.setAlpha(0.55f);
        }
        styleCornerBtn.setBackground(null);
        styleCornerIc.setColor(HanSpace.textSecondary(light));
        styleCornerBtn.setAlpha(0.55f);
    }

    private void applyPalette() {
        subHeaderTv.setTextColor(HanSpace.textSecondary(light));
        titleHeaderTv.setTextColor(HanSpace.textPrimary(light));
        styleCornerIcons();
        rebuildTopBanners();
    }

    private static String shortToolLabel(String name) {
        if ("byd_query_vehicle_status".equals(name)) return "车况查询";
        if ("byd_control_ac".equals(name)) return "空调";
        if ("byd_control_seat_comfort".equals(name)) return "座椅";
        if ("byd_control_windows_sunroof".equals(name)) return "车窗天窗";
        if ("byd_control_air_purifier".equals(name)) return "绿净";
        if ("byd_control_driving_features".equals(name)) return "驾驶模式";
        if ("byd_control_door_lock".equals(name)) return "门锁";
        if ("china_navigate".equals(name)) return "高德导航";
        if ("china_play_music".equals(name)) return "音乐";
        if ("car_media_control".equals(name)) return "媒体控制";
        if ("car_launch_app".equals(name)) return "启动应用";
        if ("obd_diagnose_health".equals(name)) return "车辆诊断";
        if ("dmi_energy_advisor".equals(name)) return "能耗建议";
        if ("dmi_maintenance_manager".equals(name)) return "保养提醒";
        if ("china_weather_air".equals(name)) return "天气空气";
        if ("dshgo_scene_macro".equals(name)) return "场景宏";
        if ("byd_trip_energy_ledger".equals(name)) return "行程账本";
        if ("byd_sentry_guardian".equals(name)) return "驻车哨兵";
        if ("byd_telemetry_push".equals(name)) return "遥测";
        if ("byd_split_interconnect".equals(name)) return "分屏互联";
        if ("cockpit_layout_compose".equals(name)) return "座舱布局";
        if ("whale_persona_voice".equals(name)) return "大肥鱼语音";
        if ("byd_xiaodi_cabin_system".equals(name)) return "小迪座舱";
        if ("dshgo_remote_agent".equals(name)) return "DSH-Go 远端";
        return name != null ? name : "工具";
    }

    private TextView tv(String text, float sp, int color, boolean bold) {
        TextView t = new TextView(getContext());
        t.setText(text != null ? text : "");
        t.setTextSize(TypedValue.COMPLEX_UNIT_PX, sp * k * HanDesignTokens.fontScale());
        t.setTextColor(color);
        t.setIncludeFontPadding(false);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    private GradientDrawable round(int bg, float radDp, int stroke) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(bg);
        d.setCornerRadius(px(radDp));
        if ((stroke >>> 24) > 0) d.setStroke(Math.max(1, px(1)), stroke);
        return d;
    }

    private int px(float dp) { return Math.round(dp * k); }
}
