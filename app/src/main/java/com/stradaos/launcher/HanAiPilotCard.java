package com.stradaos.launcher;

import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * HanSpace 2.0 left-column flagship card: DeepSeek 鲸鱼娘（大肥鱼）60fps procedural avatar,
 * compact DSHGO live chat transcript (with thinking line & tool execution chips),
 * HeartBeat realtime/hybrid voice dock with barge-in & energy meter, and quick-action chips.
 */
public class HanAiPilotCard extends LinearLayout {

    public interface Host {
        void onExpandFullPanel();
        void onPersonaChanged(boolean whalePersona);
        void onLayoutOrTelemetryChanged();
    }

    private static final String[] QUICK_CHIPS = {
        "驻车壁纸", "降温22°", "氛围灯冰蓝", "恢复三栏", "你胖了"
    };
    private static final String[] QUICK_PROMPTS = {
        "切换到驻车休憩模式", "把空调调到22度", "把氛围灯调成冰蓝色",
        "恢复默认三栏布局", "大肥鱼你胖了"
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
    private int accent = HanSpace.COBALT;
    private boolean whalePersona = true;
    private boolean busy = false;
    private boolean micActive = false;
    private boolean speakingActive = false;
    private boolean realtimeActive = false;
    private ChatEntry activeRealtimeReply;
    private boolean wakeStandby = false;
    private String wakeWordCsv = DshGoWakeWordMatcher.DEFAULT_WAKE_WORD;
    private boolean wakeEnabled = true;
    private int continuousSec = DshGoWakeWordMatcher.DEFAULT_CONTINUOUS_SEC;
    private boolean allowNoWakeQuick = true;
    private Host host;

    private final WhaleGirlAvatarView avatarView;
    private final TextView statePill;
    private final TextView wakePill;
    private final TextView personaPill;
    private final TextView expandBtn;
    private final FrameLayout avatarFrame;
    private final ScrollView chatScroll;
    private final LinearLayout chatList;
    private final View energyBar;
    private final TextView micBtn;
    private final TextView inputPill;
    private final TextView[] quickViews = new TextView[QUICK_CHIPS.length];

    private final List<ChatEntry> entries = new ArrayList<ChatEntry>();
    private DshGoVoiceEngine voiceEngine;
    private DshGoRuntime localFallbackRuntime;

    public HanAiPilotCard(Context c, float scale) {
        super(c);
        this.k = scale > 0f ? scale : 1f;
        setOrientation(VERTICAL);
        setPadding(px(12), px(12), px(12), px(12));

        SharedPreferences sp = c.getSharedPreferences(DshGoProviders.PREF_FILE, Context.MODE_PRIVATE);
        whalePersona = sp.getBoolean(DshGoProviders.PREF_WHALE_PERSONA, true);
        wakeWordCsv = sp.getString(DshGoProviders.PREF_WAKE_WORD, DshGoWakeWordMatcher.DEFAULT_WAKE_WORD);
        wakeEnabled = sp.getBoolean(DshGoProviders.PREF_WAKE_ENABLED, true);
        continuousSec = sp.getInt(DshGoProviders.PREF_CONTINUOUS_DIALOG_SEC, DshGoWakeWordMatcher.DEFAULT_CONTINUOUS_SEC);
        allowNoWakeQuick = sp.getBoolean(DshGoProviders.PREF_NOWAKE_QUICK, true);

        // ── Top Avatar Stage (~52% height) ──
        avatarFrame = new FrameLayout(c);
        avatarView = new WhaleGirlAvatarView(c);
        avatarView.setAmbientAccent(accent);
        avatarView.setOnAvatarInteractionListener(new WhaleGirlAvatarView.OnAvatarInteractionListener() {
            public void onAvatarTapped(String bubbleText) {
                if (bubbleText != null && bubbleText.length() > 0 && entries.size() <= 1) {
                    appendAssistantBubble(bubbleText, "");
                }
            }
        });
        avatarFrame.addView(avatarView, new FrameLayout.LayoutParams(-1, -1));

        LinearLayout overlayTop = new LinearLayout(c);
        overlayTop.setOrientation(HORIZONTAL);
        overlayTop.setGravity(Gravity.CENTER_VERTICAL);
        overlayTop.setPadding(px(8), px(8), px(8), 0);

        statePill = pill("待机", 11);
        overlayTop.addView(statePill, new LayoutParams(-2, px(26)));

        wakePill = pill(formatWakeLabel(), 10);
        wakePill.setOnClickListener(new OnClickListener() {
            public void onClick(View v) { onWakePillShortTap(); }
        });
        wakePill.setOnLongClickListener(new OnLongClickListener() {
            public boolean onLongClick(View v) {
                openWakeCustomizerDialog();
                return true;
            }
        });
        LayoutParams wkLp = new LayoutParams(-2, px(26));
        wkLp.leftMargin = px(5);
        overlayTop.addView(wakePill, wkLp);

        View spacer = new View(c);
        overlayTop.addView(spacer, new LayoutParams(0, 1, 1f));

        personaPill = pill(whalePersona ? "🐋 大肥鱼" : "🤖 专业", 11);
        personaPill.setOnClickListener(new OnClickListener() {
            public void onClick(View v) { setPersona(!whalePersona); }
        });
        overlayTop.addView(personaPill, new LayoutParams(-2, px(26)));

        expandBtn = pill("↗", 13);
        expandBtn.setOnClickListener(new OnClickListener() {
            public void onClick(View v) { if (host != null) host.onExpandFullPanel(); }
        });
        LayoutParams exLp = new LayoutParams(px(28), px(26));
        exLp.leftMargin = px(5);
        overlayTop.addView(expandBtn, exLp);

        avatarFrame.addView(overlayTop, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));
        LayoutParams avLp = new LayoutParams(-1, 0, 0.52f);
        addView(avatarFrame, avLp);

        // ── Middle Chat Transcript (~32% height) ──
        chatScroll = new ScrollView(c);
        chatScroll.setVerticalScrollBarEnabled(false);
        chatList = new LinearLayout(c);
        chatList.setOrientation(VERTICAL);
        chatList.setPadding(px(2), px(6), px(2), px(6));
        chatScroll.addView(chatList, new FrameLayout.LayoutParams(-1, -2));
        LayoutParams scLp = new LayoutParams(-1, 0, 0.34f);
        scLp.topMargin = px(8);
        addView(chatScroll, scLp);

        // ── Bottom Voice Energy Bar + Input + Quick Chips ──
        FrameLayout energyTrack = new FrameLayout(c);
        energyTrack.setBackground(round(HanSpace.soft(light), 3, 0x00000000));
        energyBar = new View(c);
        energyBar.setBackground(round(HanSpace.CYAN, 3, 0x00000000));
        energyTrack.addView(energyBar, new FrameLayout.LayoutParams(px(24), -1, Gravity.START));
        LayoutParams etLp = new LayoutParams(-1, px(4));
        etLp.topMargin = px(6);
        addView(energyTrack, etLp);

        LinearLayout inputRow = new LinearLayout(c);
        inputRow.setOrientation(HORIZONTAL);
        inputRow.setGravity(Gravity.CENTER_VERTICAL);

        micBtn = pill("🎤", 14);
        micBtn.setOnClickListener(new OnClickListener() {
            public void onClick(View v) { toggleVoice(); }
        });
        inputRow.addView(micBtn, new LayoutParams(px(40), px(38)));

        inputPill = tv("和鲸鱼娘说点什么…", 12, HanSpace.textSecondary(light), false);
        inputPill.setSingleLine(true);
        inputPill.setEllipsize(TextUtils.TruncateAt.END);
        inputPill.setGravity(Gravity.CENTER_VERTICAL);
        inputPill.setPadding(px(12), 0, px(12), 0);
        inputPill.setOnClickListener(new OnClickListener() {
            public void onClick(View v) { openPromptDialog(); }
        });
        LayoutParams inLp = new LayoutParams(0, px(38), 1f);
        inLp.leftMargin = px(6);
        inputRow.addView(inputPill, inLp);

        LayoutParams irLp = new LayoutParams(-1, -2);
        irLp.topMargin = px(6);
        addView(inputRow, irLp);

        HorizontalScrollView chipScroll = new HorizontalScrollView(c);
        chipScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout chipRow = new LinearLayout(c);
        chipRow.setOrientation(HORIZONTAL);
        for (int i = 0; i < QUICK_CHIPS.length; i++) {
            final int idx = i;
            TextView ch = pill(QUICK_CHIPS[i], 11);
            ch.setOnClickListener(new OnClickListener() {
                public void onClick(View v) { submitPrompt(QUICK_PROMPTS[idx]); }
            });
            quickViews[i] = ch;
            LayoutParams clp = new LayoutParams(-2, px(28));
            if (i > 0) clp.leftMargin = px(6);
            chipRow.addView(ch, clp);
        }
        chipScroll.addView(chipRow, new FrameLayout.LayoutParams(-2, -2));
        LayoutParams csLp = new LayoutParams(-1, -2);
        csLp.topMargin = px(6);
        addView(chipScroll, csLp);

        // Starter welcome bubble so emulator immediately feels alive
        String welcome = whalePersona
            ? "主人好呀～我是汉 DM-i 的 DeepSeek 鲸鱼娘！空调、高德、歌词还是三电数据，尽管吩咐我哟～"
            : "DSHGO 智能副驾已就绪。支持 22 项车控、导航、行程账本与动态座舱布局指令。";
        entries.add(new ChatEntry(false, welcome));
        rebuildChatViews();
        initVoiceEngine(sp.getString(DshGoProviders.PREF_VOICE_MODE, DshGoVoiceEngine.MODE_HYBRID));
        applyPalette();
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
        applyPalette();
    }

    public void setVehicleSpeedKmh(float kmh) {
        avatarView.setVehicleSpeedKmh(kmh);
    }

    public void triggerEmotion(WhaleAvatarEngine.ExpressionKind kind, float intensity) {
        avatarView.setExpression(kind, intensity);
    }

    public void setPersona(boolean whale) {
        this.whalePersona = whale;
        personaPill.setText(whale ? "🐋 大肥鱼" : "🤖 专业");
        inputPill.setText(whale ? "和鲸鱼娘说点什么…" : "输入车控或布局指令…");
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
        }
        reloadWakeConfig();
    }

    public void openWakeTestDialog() {
        openWakeSimulateDialog();
    }

    public void toggleVoice() {
        if (voiceEngine == null) return;
        if (realtimeActive || voiceEngine.isRealtimeSessionActive()) {
            voiceEngine.stopRealtimeSession("已挂断实时语音，回到待命");
            realtimeActive = false;
            activeRealtimeReply = null;
            micActive = false;
            speakingActive = false;
            avatarView.setSyntheticSpeaking(false);
            updateStateUi(WhaleAvatarEngine.AvatarState.IDLE, "待机");
            applyMicStyle();
            return;
        }
        if (speakingActive) {
            interruptSpeech();
            return;
        }
        if (micActive) {
            voiceEngine.stopListening();
            micActive = false;
            updateStateUi(WhaleAvatarEngine.AvatarState.IDLE, "待机");
        } else {
            voiceEngine.startListening();
        }
        applyMicStyle();
    }

    public void interruptSpeech() {
        if (voiceEngine != null) voiceEngine.interruptSpeech();
        speakingActive = false;
        avatarView.setSyntheticSpeaking(false);
        updateStateUi(WhaleAvatarEngine.AvatarState.IDLE, "已打断");
    }

    public void submitPrompt(String rawPrompt) {
        final String prompt = rawPrompt != null ? rawPrompt.trim() : "";
        if (prompt.length() == 0) return;

        // Instant zero-latency local reflex check
        if (voiceEngine != null) {
            DshGoLocalReflex.Decision dec = voiceEngine.getReflex().evaluate(
                prompt, speakingActive, busy, false, System.currentTimeMillis());
            if (dec.kind == DshGoLocalReflex.CommandKind.STOP_SPEECH) {
                interruptSpeech();
                return;
            }
        }
        if (busy) {
            Toast.makeText(getContext(), "大肥鱼正在思考上一条指令，请稍等～", Toast.LENGTH_SHORT).show();
            return;
        }

        // Cute immediate reaction when teased about weight!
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
        updateStateUi(WhaleAvatarEngine.AvatarState.THINKING, "思考中");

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
                                updateStateUi(WhaleAvatarEngine.AvatarState.SPEAKING, "播报中");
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
                                updateStateUi(WhaleAvatarEngine.AvatarState.WORKING, "执行中");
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
                            updateStateUi(WhaleAvatarEngine.AvatarState.SUCCESS, "完成");
                            if (host != null) host.onLayoutOrTelemetryChanged();
                        } else {
                            String err = finalRes != null && finalRes.error.length() > 0 ? finalRes.error : "调用失败";
                            reply.text = "呜…出错啦：" + err;
                            avatarView.scheduleSpeechText(reply.text);
                            avatarView.setExpression(WhaleAvatarEngine.ExpressionKind.ALERT, 0.9f);
                            updateStateUi(WhaleAvatarEngine.AvatarState.ERROR, "异常");
                        }
                        avatarView.setSyntheticSpeaking(false);
                        avatarView.getEngine().setAttention(WhaleAvatarEngine.AttentionTarget.USER);
                        rebuildChatViews();
                        ui.postDelayed(new Runnable() {
                            public void run() {
                                if (!busy && !micActive && !speakingActive) {
                                    updateStateUi(WhaleAvatarEngine.AvatarState.IDLE, "待机");
                                }
                            }
                        }, 1800);
                    }
                });
            }
        }, "HanAiPilotTurn").start();
    }

    public void release() {
        ui.removeCallbacksAndMessages(null);
        if (voiceEngine != null) {
            try { voiceEngine.release(); } catch (Throwable ignored) { }
            voiceEngine = null;
        }
        if (localFallbackRuntime != null) {
            try { localFallbackRuntime.close(); } catch (Throwable ignored) { }
            localFallbackRuntime = null;
        }
    }

    private DshGoRuntime resolveRuntime(Context appCtx) {
        DshGoRuntime svcRt = DshGoService.getRuntime();
        if (svcRt != null) return svcRt;
        if (localFallbackRuntime == null) {
            File dir = new File(appCtx.getFilesDir(), "dshgo_sessions");
            DshGoProviders.Config cfg = DshGoProviders.loadConfig(appCtx);
            // Default to offline if no API key configured so emulator quick chips work instantly!
            if (DshGoProviders.MODE_EMBEDDED.equals(cfg.mode) && (cfg.apiKey == null || cfg.apiKey.trim().length() == 0)) {
                cfg.mode = DshGoProviders.MODE_OFFLINE;
            }
            localFallbackRuntime = new DshGoRuntime(dir, cfg);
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
                                updateStateUi(WhaleAvatarEngine.AvatarState.LISTENING, "倾听中");
                            } else if ("speaking".equals(state)) {
                                speakingActive = true;
                                updateStateUi(WhaleAvatarEngine.AvatarState.SPEAKING, "播报中");
                            } else {
                                micActive = false;
                                speakingActive = false;
                                if (!busy) updateStateUi(WhaleAvatarEngine.AvatarState.IDLE, "待机");
                            }
                            applyMicStyle();
                        }
                    });
                }

                public void onMicRms(final float rms) {
                    ui.post(new Runnable() {
                        public void run() {
                            avatarView.feedMicEnergy(rms);
                            updateEnergyBar(rms);
                        }
                    });
                }

                public void onTtsRms(final float rms) {
                    ui.post(new Runnable() {
                        public void run() {
                            avatarView.feedMicEnergy(rms);
                            updateEnergyBar(rms);
                        }
                    });
                }

                public void onPartialTranscript(final String text) {
                    ui.post(new Runnable() {
                        public void run() {
                            if (text != null && text.length() > 0) inputPill.setText(text);
                        }
                    });
                }

                public void onFinalTranscript(final String text) {
                    ui.post(new Runnable() {
                        public void run() {
                            inputPill.setText(whalePersona ? "和鲸鱼娘说点什么…" : "输入车控或布局指令…");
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
                            updateStateUi(WhaleAvatarEngine.AvatarState.LISTENING, realtimeActive ? "🟢 实时倾听" : "倾听中");
                        }
                    });
                }

                public void onError(final String msg) {
                    ui.post(new Runnable() {
                        public void run() {
                            micActive = false;
                            applyMicStyle();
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
                                if (!busy && !micActive && !speakingActive) {
                                    updateStateUi(WhaleAvatarEngine.AvatarState.IDLE, "待机");
                                }
                            } else {
                                int mm = elapsedSec / 60;
                                int ss = elapsedSec % 60;
                                String timeTag = String.format(Locale.US, "🟢 实时 %02d:%02d", mm, ss);
                                statePill.setText(timeTag);
                                statePill.setBackground(round(HanSpace.blendAlpha(0xFF2CE6B3, light ? 0.24f : 0.34f), 12, 0xFF2CE6B3));
                            }
                            applyMicStyle();
                        }
                    });
                }

                public void onRealtimeUserTranscript(final String text) {
                    if (text == null || text.trim().length() == 0) return;
                    ui.post(new Runnable() {
                        public void run() {
                            activeRealtimeReply = null;
                            appendEntry(new ChatEntry(true, text.trim()));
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
                    ui.post(new Runnable() {
                        public void run() {
                            if (activeRealtimeReply == null) {
                                activeRealtimeReply = new ChatEntry(false, "");
                                appendEntry(activeRealtimeReply);
                            }
                            activeRealtimeReply.toolChips.add((done ? "✓ " : "… ") + shortToolLabel(toolName));
                            rebuildChatViews();
                            if (done && host != null) host.onLayoutOrTelemetryChanged();
                        }
                    });
                }

                public void onRealtimeFallbackToLocal(final String reason) {
                    ui.post(new Runnable() {
                        public void run() {
                            realtimeActive = false;
                            activeRealtimeReply = null;
                            statePill.setText("本地ASR降级");
                            statePill.setBackground(round(HanSpace.blendAlpha(0xFFF6C344, light ? 0.24f : 0.32f), 12, 0xFFF6C344));
                            applyMicStyle();
                            if (reason != null && reason.length() > 0) {
                                Toast.makeText(getContext(), reason, Toast.LENGTH_SHORT).show();
                            }
                        }
                    });
                }
            });
            voiceEngine.setApprovalHandler(new DshGoSafetyGate.ApprovalHandler() {
                public boolean approve(final String toolName, final JSONObject args, final String reason, final long timeoutMs) {
                    final boolean[] result = {false};
                    final java.util.concurrent.CountDownLatch latch = new java.util.concurrent.CountDownLatch(1);
                    final AlertDialog[] holder = new AlertDialog[1];
                    ui.post(new Runnable() {
                        public void run() {
                            try {
                                String title = "高风险语音操作确认：" + shortToolLabel(toolName);
                                String msg = (reason != null && reason.length() > 0 ? reason : "涉及车辆安全状态变更，请驾驶员确认执行。")
                                    + "\n\n（未操作将在 " + Math.max(10, timeoutMs / 1000L) + " 秒后自动取消）";
                                AlertDialog dlg = new AlertDialog.Builder(getContext())
                                    .setTitle(title)
                                    .setMessage(msg)
                                    .setCancelable(false)
                                    .setPositiveButton("确认执行", new DialogInterface.OnClickListener() {
                                        public void onClick(DialogInterface d, int w) {
                                            result[0] = true;
                                            latch.countDown();
                                        }
                                    })
                                    .setNegativeButton("取消", new DialogInterface.OnClickListener() {
                                        public void onClick(DialogInterface d, int w) {
                                            result[0] = false;
                                            latch.countDown();
                                        }
                                    })
                                    .create();
                                holder[0] = dlg;
                                dlg.show();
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
                                try { holder[0].dismiss(); } catch (Throwable ignored) { }
                            }
                        }
                    });
                    return result[0];
                }
            });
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
                            wakePill.setText(formatWakeLabel());
                            styleWakePill();
                        }
                    });
                }
            });
            voiceEngine.setWakeConfig(wakeWordCsv, wakeEnabled, continuousSec, allowNoWakeQuick);
            if (wakeEnabled) voiceEngine.startWakeStandby();
        } catch (Throwable ignored) {
            voiceEngine = null;
        }
    }

    public void wakeFromHardwareButton() {
        avatarView.setExpression(WhaleAvatarEngine.ExpressionKind.HAPPY, 0.9f);
        avatarView.getEngine().setAttention(WhaleAvatarEngine.AttentionTarget.USER);
        if (speakingActive) {
            interruptSpeech();
            return;
        }
        if (voiceEngine != null) {
            updateStateUi(WhaleAvatarEngine.AvatarState.LISTENING, "倾听中");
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
            if (mr.matched) {
                if (mr.remainderCommand.length() > 0) submitPrompt(mr.remainderCommand);
                else openPromptDialog();
            } else {
                submitPrompt(p);
            }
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
        wakePill.setText(formatWakeLabel());
        styleWakePill();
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
        final EditText et = new EditText(getContext());
        et.setSingleLine(true);
        et.setText(firstWakeWord() + "，把空调调到22度");
        FrameLayout wrap = new FrameLayout(getContext());
        int pad = px(18);
        wrap.setPadding(pad, px(10), pad, 0);
        wrap.addView(et);
        new AlertDialog.Builder(getContext())
            .setTitle("模拟语音唤醒测试")
            .setMessage("当前设备未安装系统语音识别服务，可直接输入唤醒短语体验一句话直达控制（长按胶囊可自定义唤醒词）。")
            .setView(wrap)
            .setPositiveButton("触发唤醒", new DialogInterface.OnClickListener() {
                public void onClick(DialogInterface d, int w) {
                    triggerSimulatedWake(et.getText().toString());
                }
            })
            .setNeutralButton("自定义唤醒词", new DialogInterface.OnClickListener() {
                public void onClick(DialogInterface d, int w) { openWakeCustomizerDialog(); }
            })
            .setNegativeButton("取消", null)
            .show();
    }

    private void openWakeCustomizerDialog() {
        final LinearLayout box = new LinearLayout(getContext());
        box.setOrientation(VERTICAL);
        int pad = px(18);
        box.setPadding(pad, px(10), pad, 0);

        box.addView(tv("唤醒词（逗号分隔，2–16 字）：", 12, HanSpace.textPrimary(false), true));
        final EditText wordsEt = new EditText(getContext());
        wordsEt.setSingleLine(true);
        wordsEt.setText(wakeWordCsv);
        box.addView(wordsEt);

        final android.widget.CheckBox cbEnabled = new android.widget.CheckBox(getContext());
        cbEnabled.setText("开启语音唤醒待命");
        cbEnabled.setChecked(wakeEnabled);
        box.addView(cbEnabled);

        final android.widget.CheckBox cbNoWake = new android.widget.CheckBox(getContext());
        cbNoWake.setText("允许免唤醒快捷控车（仅限安全指令）");
        cbNoWake.setChecked(allowNoWakeQuick);
        box.addView(cbNoWake);

        box.addView(tv("连续对话窗口（5–30 秒）：", 12, HanSpace.textPrimary(false), true));
        final EditText secEt = new EditText(getContext());
        secEt.setSingleLine(true);
        secEt.setInputType(InputType.TYPE_CLASS_NUMBER);
        secEt.setText(String.valueOf(continuousSec));
        box.addView(secEt);

        new AlertDialog.Builder(getContext())
            .setTitle("自定义唤醒词设置")
            .setView(box)
            .setPositiveButton("保存", new DialogInterface.OnClickListener() {
                public void onClick(DialogInterface d, int w) {
                    String norm = DshGoWakeWordMatcher.normalizeWakeWordCsvString(wordsEt.getText().toString());
                    int sec = DshGoWakeWordMatcher.DEFAULT_CONTINUOUS_SEC;
                    try { sec = Integer.parseInt(secEt.getText().toString().trim()); } catch (Throwable ignored) { }
                    if (sec < 5) sec = 5;
                    if (sec > 30) sec = 30;
                    getContext().getSharedPreferences(DshGoProviders.PREF_FILE, Context.MODE_PRIVATE).edit()
                        .putString(DshGoProviders.PREF_WAKE_WORD, norm)
                        .putBoolean(DshGoProviders.PREF_WAKE_ENABLED, cbEnabled.isChecked())
                        .putBoolean(DshGoProviders.PREF_NOWAKE_QUICK, cbNoWake.isChecked())
                        .putInt(DshGoProviders.PREF_CONTINUOUS_DIALOG_SEC, sec)
                        .apply();
                    reloadWakeConfig();
                    Toast.makeText(getContext(), "已保存唤醒词：" + norm, Toast.LENGTH_SHORT).show();
                }
            })
            .setNeutralButton("测试唤醒", new DialogInterface.OnClickListener() {
                public void onClick(DialogInterface d, int w) { openWakeSimulateDialog(); }
            })
            .setNegativeButton("取消", null)
            .show();
    }

    private String firstWakeWord() {
        List<String> list = DshGoWakeWordMatcher.normalizeWakeWordCsv(wakeWordCsv);
        return list.isEmpty() ? DshGoWakeWordMatcher.DEFAULT_WAKE_WORD : list.get(0);
    }

    private String formatWakeLabel() {
        if (!wakeEnabled) return "🎙 唤醒关";
        String w = firstWakeWord();
        if (w.length() > 6) w = w.substring(0, 6) + "…";
        return "🎙 " + w;
    }

    private void styleWakePill() {
        int col = !wakeEnabled ? HanSpace.textMuted(light) : (wakeStandby ? 0xFF2CE6B3 : HanSpace.CYAN);
        wakePill.setTextColor(HanSpace.textPrimary(light));
        wakePill.setBackground(round(
            HanSpace.blendAlpha(col, wakeEnabled ? (light ? 0.18f : 0.25f) : 0.10f),
            12,
            HanSpace.blendAlpha(col, wakeEnabled ? 0.65f : 0.28f)));
    }

    private void openPromptDialog() {
        final EditText et = new EditText(getContext());
        et.setSingleLine(true);
        et.setInputType(InputType.TYPE_CLASS_TEXT);
        et.setHint(whalePersona ? "试试：放大地图 / 极客三电 / 降温22° / 你胖了" : "输入指令…");
        FrameLayout wrap = new FrameLayout(getContext());
        int pad = px(18);
        wrap.setPadding(pad, px(10), pad, 0);
        wrap.addView(et);
        new AlertDialog.Builder(getContext())
            .setTitle(whalePersona ? "DeepSeek 鲸鱼娘（大肥鱼）" : "DSHGO 智能副驾")
            .setView(wrap)
            .setPositiveButton("发送", new DialogInterface.OnClickListener() {
                public void onClick(DialogInterface d, int w) {
                    submitPrompt(et.getText().toString());
                }
            })
            .setNegativeButton("取消", null)
            .show();
    }

    private void appendAssistantBubble(String text, String reasoning) {
        ChatEntry e = new ChatEntry(false, text);
        e.reasoning = reasoning != null ? reasoning : "";
        appendEntry(e);
    }

    private void appendEntry(ChatEntry e) {
        entries.add(e);
        while (entries.size() > 14) entries.remove(0);
        rebuildChatViews();
    }

    private void rebuildChatViews() {
        chatList.removeAllViews();
        Context c = getContext();
        for (int i = 0; i < entries.size(); i++) {
            ChatEntry e = entries.get(i);
            LinearLayout wrap = new LinearLayout(c);
            wrap.setOrientation(VERTICAL);
            wrap.setGravity(e.isUser ? Gravity.END : Gravity.START);
            LinearLayout bubble = new LinearLayout(c);
            bubble.setOrientation(VERTICAL);
            bubble.setPadding(px(10), px(7), px(10), px(7));
            int bg = e.isUser
                ? (light ? 0xFF3B66FF : 0x664D6BFE)
                : (light ? 0xDDF1F6FD : 0xAA101E3A);
            int stroke = e.isUser ? 0x6660D5FF : HanSpace.glassEdge(light);
            bubble.setBackground(round(bg, 12, stroke));
            if (e.reasoning != null && e.reasoning.length() > 0) {
                TextView rTv = tv("💭 " + (e.reasoning.length() > 48 ? e.reasoning.substring(0, 48) + "…" : e.reasoning),
                    10, e.isUser ? 0xFFE2EEFF : HanSpace.textMuted(light), false);
                rTv.setSingleLine(true);
                rTv.setEllipsize(TextUtils.TruncateAt.END);
                bubble.addView(rTv);
            }
            TextView msgTv = tv(e.text, 12, e.isUser ? 0xFFFFFFFF : HanSpace.textPrimary(light), false);
            msgTv.setLineSpacing(px(2), 1.0f);
            bubble.addView(msgTv);
            if (!e.toolChips.isEmpty()) {
                LinearLayout chips = new LinearLayout(c);
                chips.setOrientation(HORIZONTAL);
                int max = Math.min(3, e.toolChips.size());
                for (int j = 0; j < max; j++) {
                    TextView ct = tv(e.toolChips.get(j), 10, HanSpace.CYAN, true);
                    ct.setPadding(px(6), px(2), px(6), px(2));
                    ct.setBackground(round(0x2860D5FF, 8, 0x4460D5FF));
                    LayoutParams clp = new LayoutParams(-2, -2);
                    if (j > 0) clp.leftMargin = px(4);
                    chips.addView(ct, clp);
                }
                LayoutParams chLp = new LayoutParams(-2, -2);
                chLp.topMargin = px(4);
                bubble.addView(chips, chLp);
            }
            wrap.addView(bubble, new LayoutParams(-2, -2));
            LayoutParams wLp = new LayoutParams(-1, -2);
            if (i > 0) wLp.topMargin = px(6);
            chatList.addView(wrap, wLp);
        }
        chatScroll.post(new Runnable() {
            public void run() { chatScroll.fullScroll(View.FOCUS_DOWN); }
        });
    }

    private void updateStateUi(WhaleAvatarEngine.AvatarState state, String label) {
        avatarView.setState(state);
        statePill.setText(label);
        int dotColor = state == WhaleAvatarEngine.AvatarState.ERROR ? 0xFFFF5C77
            : state == WhaleAvatarEngine.AvatarState.LISTENING ? 0xFF2CE6B3
            : state == WhaleAvatarEngine.AvatarState.SPEAKING ? HanSpace.CYAN
            : state == WhaleAvatarEngine.AvatarState.WORKING ? 0xFFF6D365
            : accent;
        statePill.setBackground(round(HanSpace.blendAlpha(dotColor, light ? 0.22f : 0.30f), 12, HanSpace.blendAlpha(dotColor, 0.7f)));
    }

    private void updateEnergyBar(float rms) {
        View parent = (View) energyBar.getParent();
        int maxW = parent != null ? parent.getWidth() : px(200);
        if (maxW <= 0) return;
        float clamped = Math.max(0.05f, Math.min(1f, rms * 2.2f));
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) energyBar.getLayoutParams();
        lp.width = Math.max(px(12), Math.round(maxW * clamped));
        energyBar.setLayoutParams(lp);
    }

    private void applyMicStyle() {
        boolean active = micActive || speakingActive || realtimeActive;
        int bg = active ? 0xFF2CE6B3 : HanSpace.pill(light);
        micBtn.setBackground(round(bg, 14, active ? 0xFF9EFFE5 : HanSpace.pillEdge(light)));
        micBtn.setTextColor(active ? 0xFF06211A : HanSpace.textPrimary(light));
        micBtn.setText((speakingActive || realtimeActive) ? "⏹" : "🎤");
    }

    private void applyPalette() {
        setBackground(round(HanSpace.glass(light), 22, HanSpace.glassEdge(light)));
        avatarFrame.setBackground(round(light ? 0xFFE3ECFA : 0xFF08142C, 18, HanSpace.blendAlpha(accent, 0.45f)));
        statePill.setTextColor(HanSpace.textPrimary(light));
        statePill.setBackground(round(HanSpace.pill(light), 12, HanSpace.pillEdge(light)));
        styleWakePill();
        personaPill.setTextColor(HanSpace.textPrimary(light));
        personaPill.setBackground(round(HanSpace.blendAlpha(accent, light ? 0.16f : 0.26f), 12, HanSpace.blendAlpha(accent, 0.6f)));
        expandBtn.setTextColor(HanSpace.textPrimary(light));
        expandBtn.setBackground(round(HanSpace.pill(light), 12, HanSpace.pillEdge(light)));
        inputPill.setBackground(round(HanSpace.pill(light), 14, HanSpace.pillEdge(light)));
        inputPill.setTextColor(HanSpace.textSecondary(light));
        applyMicStyle();
        for (int i = 0; i < quickViews.length; i++) {
            quickViews[i].setBackground(round(HanSpace.pill(light), 12, HanSpace.pillEdge(light)));
            quickViews[i].setTextColor(HanSpace.textPrimary(light));
        }
    }

    private static String shortToolLabel(String name) {
        if ("byd_control_ac".equals(name)) return "空调";
        if ("byd_control_seat_comfort".equals(name)) return "座椅";
        if ("byd_control_windows_sunroof".equals(name)) return "车窗天窗";
        if ("byd_control_air_purifier".equals(name)) return "绿净";
        if ("byd_control_driving_features".equals(name)) return "驾驶模式";
        if ("byd_control_door_lock".equals(name)) return "门锁";
        if ("china_navigate".equals(name)) return "高德导航";
        if ("china_play_music".equals(name)) return "音乐";
        if ("byd_trip_energy_ledger".equals(name)) return "行程账本";
        if ("byd_sentry_guardian".equals(name)) return "驻车哨兵";
        if ("byd_telemetry_push".equals(name)) return "遥测";
        if ("byd_split_interconnect".equals(name)) return "分屏互联";
        if ("cockpit_layout_compose".equals(name)) return "座舱布局";
        if ("whale_persona_voice".equals(name)) return "大肥鱼语音";
        if ("byd_xiaodi_cabin_system".equals(name)) return "小迪座舱";
        return name != null ? name : "工具";
    }

    private TextView pill(String text, float sp) {
        TextView t = tv(text, sp, HanSpace.textPrimary(light), true);
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        t.setGravity(Gravity.CENTER);
        t.setPadding(px(9), 0, px(9), 0);
        t.setBackground(round(HanSpace.pill(light), 12, HanSpace.pillEdge(light)));
        return t;
    }

    private TextView tv(String text, float sp, int color, boolean bold) {
        TextView t = new TextView(getContext());
        t.setText(text != null ? text : "");
        t.setTextSize(TypedValue.COMPLEX_UNIT_PX, sp * k * Main.FONT);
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
