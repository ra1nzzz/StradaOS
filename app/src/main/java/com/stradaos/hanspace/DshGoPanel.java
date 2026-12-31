package com.stradaos.hanspace;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.speech.tts.TextToSpeech;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Slide-over glassmorphic DSHGO agent panel for StradaOS (2022 BYD Han DM-i).
 * Supports streaming DeepSeek reasoning_content, tool call badges, inline SafetyGate
 * HIGH_RISK approval cards with countdown, voice input hook, TTS output, and QR pairing.
 */
public class DshGoPanel extends FrameLayout {

    public interface Host {
        View backdrop();
        void onClosed();
        void requestVoiceInput();
        void openSettings();
    }

    private static final String[][] QUICK_SCENES = {
        {"极速降温", "极速降温"},
        {"冬季暖车", "冬季暖车"},
        {"胎压电量", "查询胎压和剩余电量"},
        {"附近快充", "导航去附近充电站"},
        {"保电顾问", "给我DM-i保电建议"},
        {"雾霾绿净", "雾霾绿净"}
    };

    private final float k;
    private final Host host;
    private final boolean left;
    private final ImageView blur;
    private final View dim;
    private final LinearLayout sheet;
    private final float sheetW;
    private final HanMotion.DrawerDragHelper dragHelper;

    private final TextView titleTv;
    private final TextView badgeTv;
    private final TextView micBtn;
    private final TextView ttsBtn;
    private final TextView qrBtn;
    private final TextView setBtn;
    private final TextView resetBtn;
    private final FrameLayout closeBtn;
    private final HanDockIcons.IconView closeIc;
    private final List<TextView> quickSceneBtns = new ArrayList<TextView>();
    private LinearLayout welcomeCardView;
    private TextView welcomeTitleTv;
    private TextView welcomeDescTv;
    private final LinearLayout composer;
    private final ScrollView scroll;
    private final LinearLayout messagesBox;
    private final EditText inputEt;
    private final TextView sendBtn;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final List<Runnable> pendingCancels = new ArrayList<Runnable>();

    private boolean open;
    private boolean busy;
    private boolean ttsMuted;
    private Bitmap shot;
    private TextToSpeech tts;
    private boolean ttsReady;
    private int ttsSeq;

    public DshGoPanel(Context c, float scale, float boardW, float boardH, boolean left, Host host) {
        super(c);
        this.k = scale;
        this.host = host;
        this.left = left;
        setVisibility(GONE);
        setClickable(true);

        blur = new ImageView(c);
        blur.setScaleType(ImageView.ScaleType.FIT_XY);
        addView(blur, new LayoutParams(-1, -1));

        dim = new View(c);
        dim.setBackgroundColor(HanDesignTokens.isLight() ? 0x66FFFFFF : 0x77000000);
        addView(dim, new LayoutParams(-1, -1));
        dim.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) { close(); }
        });

        boolean narrow = boardW < boardH;
        sheetW = narrow ? 0.94f * boardW : Math.min(0.76f * boardW, Math.max(0.58f * boardW, 620f));
        sheet = new LinearLayout(c);
        sheet.setOrientation(LinearLayout.VERTICAL);
        sheet.setPadding(px(18), px(14), px(18), px(14));
        sheet.setClickable(true);
        LayoutParams slp = new LayoutParams(px(sheetW), -1);
        slp.gravity = left ? Gravity.LEFT : Gravity.RIGHT;
        slp.topMargin = slp.bottomMargin = px(12);
        if (left) slp.leftMargin = px(12); else slp.rightMargin = px(12);
        addView(sheet, slp);

        dragHelper = new HanMotion.DrawerDragHelper(sheet, dim, blur, left, new Runnable() {
            @Override public void run() { close(); }
        });

        // ── Header ──
        LinearLayout head = new LinearLayout(c);
        head.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout titles = new LinearLayout(c);
        titles.setOrientation(LinearLayout.VERTICAL);
        titleTv = tv(I18n.t("大肥鱼智能副驾"), 20, HanDesignTokens.textPrimary(HanDesignTokens.isLight()), true);
        titles.addView(titleTv);
        badgeTv = tv("", 12, HanDesignTokens.textSecondary(HanDesignTokens.isLight()), false);
        badgeTv.setSingleLine(true);
        badgeTv.setEllipsize(TextUtils.TruncateAt.END);
        titles.addView(badgeTv);
        head.addView(titles, new LinearLayout.LayoutParams(0, -2, 1));

        micBtn = pill("语音", HanDesignTokens.surfaceControl(HanDesignTokens.isLight()), HanDesignTokens.textPrimary(HanDesignTokens.isLight()));
        micBtn.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) {
                if (DshGoPanel.this.host != null) DshGoPanel.this.host.requestVoiceInput();
            }
        });
        head.addView(micBtn, lp(-2, px(40), px(6), 0));

        ttsBtn = pill("播报", HanDesignTokens.surfaceControl(HanDesignTokens.isLight()), HanDesignTokens.textPrimary(HanDesignTokens.isLight()));
        ttsBtn.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) { toggleTtsMute(); }
        });
        head.addView(ttsBtn, lp(-2, px(40), px(6), 0));

        qrBtn = pill("配对", HanDesignTokens.surfaceControl(HanDesignTokens.isLight()), HanDesignTokens.textPrimary(HanDesignTokens.isLight()));
        qrBtn.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) { showPairingDialog(); }
        });
        head.addView(qrBtn, lp(-2, px(40), px(6), 0));

        setBtn = pill("设置", HanDesignTokens.surfaceControl(HanDesignTokens.isLight()), HanDesignTokens.textPrimary(HanDesignTokens.isLight()));
        setBtn.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) {
                if (DshGoPanel.this.host != null) {
                    closeNow();
                    DshGoPanel.this.host.openSettings();
                }
            }
        });
        head.addView(setBtn, lp(-2, px(40), px(6), 0));

        resetBtn = pill("清空", HanDesignTokens.surfaceControl(HanDesignTokens.isLight()), HanDesignTokens.textPrimary(HanDesignTokens.isLight()));
        resetBtn.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) { confirmResetSession(); }
        });
        head.addView(resetBtn, lp(-2, px(40), px(6), 0));

        closeBtn = new FrameLayout(c);
        closeBtn.setContentDescription("关闭");
        closeIc = new HanDockIcons.IconView(c, HanDockIcons.IconKind.CLOSE, HanDesignTokens.textPrimary(HanDesignTokens.isLight()));
        closeIc.setStrokeDp(1.9f);
        closeBtn.addView(closeIc, new LayoutParams(px(18), px(18), Gravity.CENTER));
        closeBtn.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) { close(); }
        });
        HanMotion.attachPressFeedback(closeBtn);
        head.addView(closeBtn, lp(px(44), px(44), px(6), 0));
        sheet.addView(head);

        // ── Quick scene pills row ──
        HorizontalScrollView hsv = new HorizontalScrollView(c);
        hsv.setHorizontalScrollBarEnabled(false);
        LinearLayout pillsRow = new LinearLayout(c);
        pillsRow.setOrientation(LinearLayout.HORIZONTAL);
        for (int i = 0; i < QUICK_SCENES.length; i++) {
            final String label = QUICK_SCENES[i][0];
            final String prompt = QUICK_SCENES[i][1];
            TextView p = pill(label, HanDesignTokens.surfaceControl(HanDesignTokens.isLight()), HanDesignTokens.textPrimary(HanDesignTokens.isLight()));
            p.setTextSize(TypedValue.COMPLEX_UNIT_PX, 13 * k * HanDesignTokens.fontScale());
            p.setOnClickListener(new OnClickListener() {
                @Override public void onClick(View v) { submitPrompt(prompt); }
            });
            LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(-2, px(40));
            if (i > 0) plp.leftMargin = px(8);
            pillsRow.addView(p, plp);
            quickSceneBtns.add(p);
        }
        hsv.addView(pillsRow);
        LinearLayout.LayoutParams hsvLp = new LinearLayout.LayoutParams(-1, -2);
        hsvLp.topMargin = px(10);
        sheet.addView(hsv, hsvLp);

        // ── Message stream ──
        scroll = new ScrollView(c);
        scroll.setFillViewport(false);
        messagesBox = new LinearLayout(c);
        messagesBox.setOrientation(LinearLayout.VERTICAL);
        messagesBox.setPadding(0, px(6), 0, px(10));
        scroll.addView(messagesBox, new FrameLayout.LayoutParams(-1, -2));
        LinearLayout.LayoutParams scLp = new LinearLayout.LayoutParams(-1, 0, 1);
        scLp.topMargin = px(8);
        sheet.addView(scroll, scLp);

        // ── Bottom composer ──
        composer = new LinearLayout(c);
        composer.setGravity(Gravity.CENTER_VERTICAL);
        composer.setPadding(px(12), px(8), px(8), px(8));

        inputEt = new EditText(c);
        inputEt.setHint("说点什么，比如：空调22度 / 附近快充 / 胎压多少");
        inputEt.setTextSize(TypedValue.COMPLEX_UNIT_PX, 15 * k * HanDesignTokens.fontScale());
        inputEt.setBackgroundColor(Color.TRANSPARENT);
        inputEt.setSingleLine(true);
        inputEt.setImeOptions(EditorInfo.IME_ACTION_SEND);
        inputEt.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override public boolean onEditorAction(TextView v, int actionId, KeyEvent event) {
                if (actionId == EditorInfo.IME_ACTION_SEND) {
                    onComposerAction();
                    return true;
                }
                return false;
            }
        });
        composer.addView(inputEt, new LinearLayout.LayoutParams(0, -2, 1));

        sendBtn = pill("发送", HanDesignTokens.accentColor(), 0xFFFFFFFF);
        sendBtn.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) { onComposerAction(); }
        });
        composer.addView(sendBtn, lp(-2, px(44), px(8), 0));

        LinearLayout.LayoutParams cpLp = new LinearLayout.LayoutParams(-1, -2);
        cpLp.topMargin = px(8);
        sheet.addView(composer, cpLp);

        applyThemeColors();
        addWelcomeCard();
        refreshHeader();
    }

    private void applyThemeColors() {
        boolean light = HanDesignTokens.isLight();
        dim.setBackgroundColor(light ? 0x5AFFFFFF : 0x77000000);
        sheet.setBackground(HanDesignTokens.roundRectPx(
            HanDesignTokens.surfaceSheet(light), px(24),
            HanDesignTokens.hairlineStrong(light), Math.max(1, px(1))));
        titleTv.setTextColor(HanDesignTokens.textPrimary(light));
        badgeTv.setTextColor(HanDesignTokens.textSecondary(light));
        int ctrlBg = HanDesignTokens.surfaceControl(light);
        int ctrlFg = HanDesignTokens.textPrimary(light);
        TextView[] hdrBtns = {micBtn, ttsBtn, qrBtn, setBtn, resetBtn};
        for (int i = 0; i < hdrBtns.length; i++) {
            hdrBtns[i].setBackground(round(ctrlBg, 12));
            hdrBtns[i].setTextColor(ctrlFg);
        }
        closeBtn.setBackground(round(ctrlBg, 22));
        closeIc.setColor(ctrlFg);
        for (int i = 0; i < quickSceneBtns.size(); i++) {
            quickSceneBtns.get(i).setBackground(round(ctrlBg, 12));
            quickSceneBtns.get(i).setTextColor(ctrlFg);
        }
        if (welcomeCardView != null) {
            welcomeCardView.setBackground(round(HanDesignTokens.surfaceCard(light), 16));
            if (welcomeTitleTv != null) welcomeTitleTv.setTextColor(HanDesignTokens.textPrimary(light));
            if (welcomeDescTv != null) welcomeDescTv.setTextColor(HanDesignTokens.textSecondary(light));
        }
        sendBtn.setBackground(round(busy ? HanDesignTokens.STATUS_WARN : HanDesignTokens.accentColor(), 12));
        composer.setBackground(HanDesignTokens.roundRectPx(
            HanDesignTokens.surfaceCard(light), px(16),
            HanDesignTokens.hairline(light), Math.max(1, px(1))));
        inputEt.setHintTextColor(HanDesignTokens.textSecondary(light));
        inputEt.setTextColor(HanDesignTokens.textPrimary(light));
    }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent ev) {
        if (open && dragHelper != null && dragHelper.onInterceptTouchEvent(ev)) {
            return true;
        }
        return super.onInterceptTouchEvent(ev);
    }

    @Override
    public boolean onTouchEvent(MotionEvent ev) {
        if (open && dragHelper != null && dragHelper.onTouchEvent(ev)) {
            return true;
        }
        return super.onTouchEvent(ev);
    }

    public boolean isOpen() {
        return open;
    }

    public void open() {
        if (open) return;
        open = true;
        applyThemeColors();
        DshGoService.ensureStarted(getContext());
        attachApprovalHandler();
        refreshHeader();
        initTtsIfNeeded();

        blur.setImageDrawable(null);
        blur.setAlpha(0f);
        dim.setAlpha(0f);
        if (Build.VERSION.SDK_INT >= 21) takeShot();
        setVisibility(VISIBLE);

        float travel = px(sheetW) + px(30);
        HanMotion.animateDrawerEnter(sheet, dim, blur, left, travel, true, null);
    }

    public void close() {
        if (!open) return;
        open = false;
        if (dragHelper != null) dragHelper.reset();
        hideKeyboard();
        cancelPendingApprovals();
        float travel = px(sheetW) + px(30);
        HanMotion.animateDrawerExit(sheet, dim, blur, left, travel, new Runnable() {
            @Override public void run() { finishClose(); }
        });
    }

    public void closeNow() {
        if (!open) return;
        open = false;
        if (dragHelper != null) dragHelper.reset();
        hideKeyboard();
        cancelPendingApprovals();
        finishClose();
    }

    @Override
    protected void onDetachedFromWindow() {
        if (dragHelper != null) dragHelper.reset();
        super.onDetachedFromWindow();
    }

    public void onVoiceResult(String text) {
        if (text == null || text.trim().isEmpty()) return;
        inputEt.setText(text.trim());
        submitPrompt(text.trim());
    }

    public void refreshHeader() {
        DshGoProviders.Config cfg = DshGoProviders.loadConfig(getContext());
        String modeLabel;
        if (cfg.isRemote()) {
            modeLabel = "远程 DSH-Go";
        } else if (cfg.isOffline() || !cfg.hasApiKey()) {
            modeLabel = "离线快捷模式";
        } else {
            modeLabel = cfg.displayName() + " · " + cfg.resolvedModel();
        }
        DshGoBridgeServer bridge = DshGoService.getBridge();
        if (bridge != null && bridge.isRunning()) {
            modeLabel += "  |  :" + bridge.getPort();
        }
        badgeTv.setText(modeLabel);
        ttsBtn.setText(ttsMuted ? "静音" : "播报");
        ttsBtn.setTextColor(ttsMuted ? HanDesignTokens.textSecondary(HanDesignTokens.isLight()) : HanDesignTokens.textPrimary(HanDesignTokens.isLight()));
    }

    public void submitPrompt(String rawPrompt) {
        final String prompt = rawPrompt != null ? rawPrompt.trim() : "";
        if (prompt.isEmpty()) return;
        if (busy) {
            Toast.makeText(getContext(), "上一轮指令执行中，请先点击停止", Toast.LENGTH_SHORT).show();
            return;
        }
        DshGoService.ensureStarted(getContext());
        DshGoService.reloadConfig(getContext());
        final DshGoRuntime rt = DshGoService.getRuntime();
        if (rt == null) return;
        attachApprovalHandler();
        refreshHeader();

        hideKeyboard();
        inputEt.setText("");
        addUserBubble(prompt);
        final AssistantCard card = addAssistantCard();
        setBusy(true);
        scrollToBottom();

        worker.execute(new Runnable() {
            @Override public void run() {
                try {
                    rt.run(prompt, new DshGoRuntime.EventListener() {
                        @Override public void onTextDelta(final String delta) {
                            main.post(new Runnable() {
                                @Override public void run() {
                                    card.appendText(delta);
                                    scrollToBottom();
                                }
                            });
                        }

                        @Override public void onReasoningDelta(final String delta) {
                            main.post(new Runnable() {
                                @Override public void run() {
                                    card.appendReasoning(delta);
                                    scrollToBottom();
                                }
                            });
                        }

                        @Override public void onToolStart(final String toolName, final JSONObject args) {
                            main.post(new Runnable() {
                                @Override public void run() {
                                    card.addToolStart(toolName);
                                    scrollToBottom();
                                }
                            });
                        }

                        @Override public void onToolEnd(final String toolName, final JSONObject result) {
                            main.post(new Runnable() {
                                @Override public void run() {
                                    boolean ok = result != null && result.optBoolean("ok", true);
                                    String note = result != null ? result.optString("safety_note", "") : "";
                                    card.finishTool(toolName, ok, note);
                                    scrollToBottom();
                                }
                            });
                        }

                        @Override public void onDone(final DshGoRuntime.RunResult result) {
                            main.post(new Runnable() {
                                @Override public void run() {
                                    if (result.text.length() > 0 && card.bodyText.length() == 0) {
                                        card.appendText(result.text);
                                    }
                                    card.finish();
                                    setBusy(false);
                                    scrollToBottom();
                                    if (!ttsMuted && result.text.length() > 0) speak(result.text);
                                }
                            });
                        }

                        @Override public void onError(final String error) {
                            main.post(new Runnable() {
                                @Override public void run() {
                                    card.showError(error);
                                    setBusy(false);
                                    scrollToBottom();
                                }
                            });
                        }
                    });
                } catch (final Throwable t) {
                    main.post(new Runnable() {
                        @Override public void run() {
                            card.showError(String.valueOf(t.getMessage()));
                            setBusy(false);
                            scrollToBottom();
                        }
                    });
                }
            }
        });
    }

    public void destroy() {
        cancelPendingApprovals();
        DshGoRuntime rt = DshGoService.getRuntime();
        if (rt != null) {
            rt.cancel();
            rt.setApprovalHandler(null);
        }
        worker.shutdownNow();
        if (tts != null) {
            try { tts.stop(); tts.shutdown(); } catch (Throwable ignored) { }
            tts = null;
        }
        if (shot != null) {
            shot.recycle();
            shot = null;
        }
    }

    private void onComposerAction() {
        if (busy) {
            cancelPendingApprovals();
            DshGoRuntime rt = DshGoService.getRuntime();
            if (rt != null) rt.cancel();
            setBusy(false);
            return;
        }
        String text = inputEt.getText() != null ? inputEt.getText().toString().trim() : "";
        if (text.isEmpty()) {
            HanMotion.shakeError(composer);
            inputEt.setHint("请先输入或点上方快捷场景…");
            return;
        }
        submitPrompt(text);
    }

    private void setBusy(boolean b) {
        busy = b;
        sendBtn.setText(b ? "停止" : "发送");
        sendBtn.setBackground(round(b ? HanDesignTokens.STATUS_WARN : HanDesignTokens.accentColor(), 12));
    }

    private void confirmResetSession() {
        if (messagesBox.getChildCount() <= 1 && !busy) {
            HanMotion.pulseConfirm(resetBtn);
            return;
        }
        HanModalSheet.showConfirm(getContext(), HanDesignTokens.isLight(),
            "清空当前对话？",
            "将清除本次会话记录并重置副驾上下文，已执行的车控设置不受影响。",
            "清空对话", "保留", true, true,
            new Runnable() {
                @Override public void run() { resetSession(); }
            }, null);
    }

    private void resetSession() {
        if (busy) {
            DshGoRuntime rt = DshGoService.getRuntime();
            if (rt != null) rt.cancel();
            cancelPendingApprovals();
            setBusy(false);
        }
        DshGoRuntime rt = DshGoService.getRuntime();
        if (rt != null) {
            try { rt.reset(); } catch (Throwable ignored) { }
        }
        messagesBox.removeAllViews();
        addWelcomeCard();
        HanMotion.animateContentSwitch(messagesBox);
    }

    private void attachApprovalHandler() {
        DshGoRuntime rt = DshGoService.getRuntime();
        if (rt == null) return;
        rt.setApprovalHandler(new DshGoSafetyGate.ApprovalHandler() {
            @Override public boolean approve(final String toolName, final JSONObject args,
                                             final String reason, final long timeoutMs) {
                final CountDownLatch latch = new CountDownLatch(1);
                final AtomicBoolean approved = new AtomicBoolean(false);
                final AtomicBoolean resolved = new AtomicBoolean(false);
                final Runnable[] cancelRef = new Runnable[1];

                main.post(new Runnable() {
                    @Override public void run() {
                        final LinearLayout card = new LinearLayout(getContext());
                        card.setOrientation(LinearLayout.VERTICAL);
                        card.setPadding(px(14), px(12), px(14), px(12));
                        GradientDrawable g = new GradientDrawable();
                        g.setColor((HanDesignTokens.STATUS_WARN & 0x00FFFFFF) | 0x26000000);
                        g.setCornerRadius(px(14));
                        g.setStroke(Math.max(1, px(1)), HanDesignTokens.STATUS_WARN);
                        card.setBackground(g);

                        TextView title = tv("安全确认 · 高风险操作", 15, HanDesignTokens.STATUS_WARN, true);
                        card.addView(title);
                        TextView desc = tv(reason + "（工具：" + toolName + "）", 13, HanDesignTokens.textPrimary(HanDesignTokens.isLight()), false);
                        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(-1, -2);
                        dlp.topMargin = px(4);
                        card.addView(desc, dlp);

                        final TextView timerTv = tv("", 12, HanDesignTokens.textSecondary(HanDesignTokens.isLight()), false);
                        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(-1, -2);
                        tlp.topMargin = px(4);
                        card.addView(timerTv, tlp);

                        final LinearLayout btns = new LinearLayout(getContext());
                        final TextView allowBtn = pill("允许执行", HanDesignTokens.STATUS_OK, 0xFFFFFFFF);
                        final TextView denyBtn = pill("拒绝", HanDesignTokens.STATUS_DANGER, 0xFFFFFFFF);
                        btns.addView(allowBtn, new LinearLayout.LayoutParams(0, px(38), 1));
                        LinearLayout.LayoutParams denyLp = new LinearLayout.LayoutParams(0, px(38), 1);
                        denyLp.leftMargin = px(10);
                        btns.addView(denyBtn, denyLp);
                        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(-1, -2);
                        blp.topMargin = px(10);
                        card.addView(btns, blp);

                        final long expireAt = System.currentTimeMillis() + timeoutMs;
                        final Runnable tick = new Runnable() {
                            @Override public void run() {
                                if (resolved.get()) return;
                                long leftSec = Math.max(0L, (expireAt - System.currentTimeMillis() + 999L) / 1000L);
                                timerTv.setText("请在 " + leftSec + " 秒内确认（超时自动拒绝）");
                                if (leftSec > 0) main.postDelayed(this, 1000L);
                            }
                        };

                        final Runnable finishAction = new Runnable() {
                            @Override public void run() {
                                if (resolved.compareAndSet(false, true)) {
                                    approved.set(false);
                                    allowBtn.setEnabled(false);
                                    denyBtn.setEnabled(false);
                                    btns.setVisibility(GONE);
                                    timerTv.setText("已取消/超时，操作未执行。");
                                    latch.countDown();
                                }
                            }
                        };
                        cancelRef[0] = finishAction;
                        synchronized (pendingCancels) { pendingCancels.add(finishAction); }

                        allowBtn.setOnClickListener(new OnClickListener() {
                            @Override public void onClick(View v) {
                                if (resolved.compareAndSet(false, true)) {
                                    approved.set(true);
                                    btns.setVisibility(GONE);
                                    timerTv.setText("✓ 驾驶员已允许执行。");
                                    timerTv.setTextColor(HanDesignTokens.STATUS_OK);
                                    synchronized (pendingCancels) { pendingCancels.remove(finishAction); }
                                    latch.countDown();
                                }
                            }
                        });
                        denyBtn.setOnClickListener(new OnClickListener() {
                            @Override public void onClick(View v) {
                                if (resolved.compareAndSet(false, true)) {
                                    approved.set(false);
                                    btns.setVisibility(GONE);
                                    timerTv.setText("✕ 驾驶员已拒绝。");
                                    timerTv.setTextColor(HanDesignTokens.STATUS_DANGER);
                                    synchronized (pendingCancels) { pendingCancels.remove(finishAction); }
                                    latch.countDown();
                                }
                            }
                        });

                        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(-1, -2);
                        clp.bottomMargin = px(8);
                        messagesBox.addView(card, clp);
                        HanMotion.animateInsert(card, 10f);
                        main.post(tick);
                        scrollToBottom();
                    }
                });

                try {
                    boolean ok = latch.await(timeoutMs, TimeUnit.MILLISECONDS);
                    if (!ok && cancelRef[0] != null) main.post(cancelRef[0]);
                    return ok && approved.get();
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    if (cancelRef[0] != null) main.post(cancelRef[0]);
                    return false;
                }
            }
        });
    }

    private void cancelPendingApprovals() {
        List<Runnable> copy;
        synchronized (pendingCancels) {
            copy = new ArrayList<Runnable>(pendingCancels);
            pendingCancels.clear();
        }
        for (Runnable r : copy) {
            main.post(r);
        }
    }

    private void addWelcomeCard() {
        welcomeCardView = new LinearLayout(getContext());
        welcomeCardView.setOrientation(LinearLayout.VERTICAL);
        welcomeCardView.setPadding(px(14), px(12), px(14), px(12));
        welcomeCardView.setBackground(round(HanDesignTokens.surfaceCard(HanDesignTokens.isLight()), 16));
        welcomeTitleTv = tv("你好，我是大肥鱼智能副驾", 15, HanDesignTokens.textPrimary(HanDesignTokens.isLight()), true);
        welcomeCardView.addView(welcomeTitleTv);
        welcomeDescTv = tv("可直接说「空调22度」「主驾座椅通风」「胎压多少」「附近快充」；涉及门锁等高风险操作会停稳并弹出确认卡片。", 13, HanDesignTokens.textSecondary(HanDesignTokens.isLight()), false);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(-1, -2);
        dlp.topMargin = px(4);
        welcomeCardView.addView(welcomeDescTv, dlp);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = px(8);
        messagesBox.addView(welcomeCardView, lp);
    }

    private void addUserBubble(String text) {
        LinearLayout row = new LinearLayout(getContext());
        row.setGravity(Gravity.RIGHT);
        TextView b = tv(text, 15, 0xFFFFFFFF, false);
        b.setPadding(px(14), px(10), px(14), px(10));
        b.setBackground(round(HanDesignTokens.accentColor(), 16));
        b.setMaxWidth(px(sheetW * 0.78f));
        row.addView(b, new LinearLayout.LayoutParams(-2, -2));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = px(8);
        messagesBox.addView(row, lp);
        HanMotion.animateInsert(row, 8f);
    }

    private AssistantCard addAssistantCard() {
        AssistantCard card = new AssistantCard(getContext());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = px(8);
        messagesBox.addView(card.root, lp);
        HanMotion.animateInsert(card.root, 8f);
        return card;
    }

    private final class AssistantCard {
        final LinearLayout root;
        final LinearLayout toolsRow;
        final TextView reasonToggle;
        final TextView reasonBody;
        final TextView replyTv;
        final StringBuilder bodyText = new StringBuilder();
        final StringBuilder reasonText = new StringBuilder();
        final HashMap<String, TextView> toolBadges = new HashMap<String, TextView>();
        boolean reasonExpanded;

        AssistantCard(Context c) {
            root = new LinearLayout(c);
            root.setOrientation(LinearLayout.VERTICAL);
            root.setPadding(px(14), px(10), px(14), px(10));
            root.setBackground(round(HanDesignTokens.isLight() ? 0x0E000000 : 0x16FFFFFF, 16));

            reasonToggle = tv("思考过程 ▸", 12, HanDesignTokens.textSecondary(HanDesignTokens.isLight()), true);
            reasonToggle.setVisibility(GONE);
            reasonToggle.setPadding(0, 0, 0, px(4));
            root.addView(reasonToggle);

            reasonBody = tv("", 12, HanDesignTokens.textSecondary(HanDesignTokens.isLight()), false);
            reasonBody.setVisibility(GONE);
            reasonBody.setPadding(px(10), px(6), px(10), px(6));
            reasonBody.setBackground(round(HanDesignTokens.isLight() ? 0x0A000000 : 0x12FFFFFF, 10));
            LinearLayout.LayoutParams rblp = new LinearLayout.LayoutParams(-1, -2);
            rblp.bottomMargin = px(6);
            root.addView(reasonBody, rblp);

            reasonToggle.setOnClickListener(new OnClickListener() {
                @Override public void onClick(View v) {
                    reasonExpanded = !reasonExpanded;
                    reasonToggle.setText(reasonExpanded ? "思考过程 ▾" : "思考过程 ▸");
                    if (reasonExpanded) {
                        HanMotion.fadeSlideIn(reasonBody, -4f);
                    } else {
                        HanMotion.fadeSlideOut(reasonBody, -4f, null);
                    }
                }
            });

            toolsRow = new LinearLayout(c);
            toolsRow.setOrientation(LinearLayout.VERTICAL);
            toolsRow.setVisibility(GONE);
            root.addView(toolsRow);

            replyTv = tv("正在思考…", 15, HanDesignTokens.textPrimary(HanDesignTokens.isLight()), false);
            replyTv.setLineSpacing(px(2), 1.15f);
            root.addView(replyTv);
        }

        void appendReasoning(String delta) {
            reasonText.append(delta);
            reasonToggle.setVisibility(VISIBLE);
            reasonBody.setText(reasonText.toString());
        }

        void appendText(String delta) {
            bodyText.append(delta);
            replyTv.setText(bodyText.toString());
        }

        void addToolStart(String name) {
            toolsRow.setVisibility(VISIBLE);
            TextView badge = tv("⟳ " + name, 12, HanDesignTokens.STATUS_WARN, true);
            badge.setPadding(px(10), px(4), px(10), px(4));
            badge.setBackground(round((HanDesignTokens.STATUS_WARN & 0x00FFFFFF) | 0x22000000, 10));
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(-2, -2);
            blp.bottomMargin = px(4);
            toolsRow.addView(badge, blp);
            toolBadges.put(name, badge);
        }

        void finishTool(String name, boolean ok, String note) {
            TextView badge = toolBadges.get(name);
            String prefix = ok ? "✓ " : "✕ ";
            int col = ok ? HanDesignTokens.STATUS_OK : HanDesignTokens.STATUS_DANGER;
            String label = prefix + name + (note != null && note.length() > 0 ? " · " + note : "");
            if (badge == null) {
                toolsRow.setVisibility(VISIBLE);
                badge = tv(label, 12, col, true);
                badge.setPadding(px(10), px(4), px(10), px(4));
                LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(-2, -2);
                blp.bottomMargin = px(4);
                toolsRow.addView(badge, blp);
                toolBadges.put(name, badge);
            } else {
                badge.setText(label);
                badge.setTextColor(col);
                badge.setBackground(round((col & 0x00FFFFFF) | 0x22000000, 10));
            }
        }

        void finish() {
            if (bodyText.length() == 0) {
                replyTv.setText("已完成。");
            }
        }

        void showError(String error) {
            String msg = bodyText.length() > 0 ? bodyText.toString() + "\n\n" : "";
            replyTv.setText(msg + "出错：" + error);
            replyTv.setTextColor(HanDesignTokens.STATUS_DANGER);
        }
    }

    private void showPairingDialog() {
        DshGoService.ensureStarted(getContext());
        final DshGoBridgeServer bridge = DshGoService.getBridge();
        if (bridge == null || !bridge.isRunning()) {
            Toast.makeText(getContext(), "桥接服务未启动", Toast.LENGTH_SHORT).show();
            return;
        }
        final SharedPreferences prefs = getContext().getSharedPreferences(DshGoProviders.PREF_FILE, Context.MODE_PRIVATE);
        final boolean lanOn = prefs.getBoolean(DshGoProviders.PREF_LAN_ENABLED, false);
        final String pairUrl = bridge.getPairingUrl(getContext());
        final String endpoint = bridge.getDisplayEndpoint();

        LinearLayout box = new LinearLayout(getContext());
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        box.setPadding(px(20), px(16), px(20), px(10));

        try {
            Bitmap qr = makeQrBitmap(pairUrl, px(220));
            ImageView iv = new ImageView(getContext());
            iv.setImageBitmap(qr);
            box.addView(iv, new LinearLayout.LayoutParams(px(220), px(220)));
        } catch (Throwable t) {
            box.addView(tv("无法生成二维码：" + t.getMessage(), 13, HanDesignTokens.STATUS_DANGER, false));
        }

        TextView info = tv("接口地址：" + endpoint
                + (lanOn ? "" : "\n点击下方按钮可开启局域网配对"),
                13, HanDesignTokens.textPrimary(HanDesignTokens.isLight()), false);
        info.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(-1, -2);
        ilp.topMargin = px(12);
        box.addView(info, ilp);

        final HanModalSheet sheet = new HanModalSheet(getContext(), "手机扫码配对",
                lanOn ? "局域网安全配对已开启" : "当前仅限本机连接，可一键开启局域网配对", HanDesignTokens.isLight(), 0.48f, 0.66f);
        sheet.addSection(box, 0);

        LinearLayout btnRow = new LinearLayout(getContext());
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        TextView toggleBtn = HanModalSheet.pill(getContext(),
                lanOn ? "关闭局域网" : "开启局域网配对",
                HanDesignTokens.ACCENT_PRIMARY, 0xFFFFFFFF, 13f);
        toggleBtn.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) {
                sheet.dismissImmediate();
                prefs.edit().putBoolean(DshGoProviders.PREF_LAN_ENABLED, !lanOn).apply();
                DshGoService.reloadConfig(getContext());
                refreshHeader();
                showPairingDialog();
            }
        });
        btnRow.addView(toggleBtn, new LinearLayout.LayoutParams(0, sheet.px(46), 1f));

        TextView copyBtn = HanModalSheet.pill(getContext(), "复制配对码",
                HanDesignTokens.surfaceControl(HanDesignTokens.isLight()), HanDesignTokens.textPrimary(HanDesignTokens.isLight()), 13f);
        copyBtn.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) {
                boolean ok = copyText("dshgo-pair", pairUrl);
                sheet.showInlineFeedback(ok ? "已复制配对链接到剪贴板" : "复制失败，请重试", ok);
            }
        });
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, sheet.px(46), 1f);
        clp.leftMargin = sheet.px(10);
        btnRow.addView(copyBtn, clp);
        sheet.addSection(btnRow, 14);
        sheet.show();
    }

    private static Bitmap makeQrBitmap(String text, int size) {
        io.nayuki.qrcodegen.QrCode q = io.nayuki.qrcodegen.QrCode.encodeText(text, io.nayuki.qrcodegen.QrCode.Ecc.MEDIUM);
        int border = 2;
        int n = q.size + border * 2;
        int scale = Math.max(1, size / n);
        Bitmap b = Bitmap.createBitmap(n * scale, n * scale, Bitmap.Config.RGB_565);
        b.eraseColor(Color.WHITE);
        Canvas c = new Canvas(b);
        Paint p = new Paint();
        p.setColor(Color.BLACK);
        for (int y = 0; y < q.size; y++) {
            for (int x = 0; x < q.size; x++) {
                if (q.getModule(x, y)) {
                    c.drawRect((x + border) * scale, (y + border) * scale,
                            (x + border + 1) * scale, (y + border + 1) * scale, p);
                }
            }
        }
        return b;
    }

    private void initTtsIfNeeded() {
        if (tts != null) return;
        try {
            tts = new TextToSpeech(getContext().getApplicationContext(), new TextToSpeech.OnInitListener() {
                @Override public void onInit(int status) {
                    if (status == TextToSpeech.SUCCESS && tts != null) {
                        try {
                            tts.setLanguage(Locale.SIMPLIFIED_CHINESE);
                            if (Build.VERSION.SDK_INT >= 21) VoiceModern.nav(tts);
                            ttsReady = true;
                        } catch (Throwable ignored) { }
                    }
                }
            });
        } catch (Throwable ignored) { }
    }

    private void toggleTtsMute() {
        ttsMuted = !ttsMuted;
        if (ttsMuted && tts != null) {
            try { tts.stop(); } catch (Throwable ignored) { }
        }
        refreshHeader();
    }

    @SuppressWarnings("deprecation")
    private void speak(String text) {
        if (!ttsReady || tts == null || text == null || text.trim().isEmpty()) return;
        String clean = text.length() > 180 ? text.substring(0, 180) : text;
        try {
            if (Build.VERSION.SDK_INT >= 21) {
                tts.speak(clean, TextToSpeech.QUEUE_FLUSH, null, "dshgo_" + (++ttsSeq));
            } else {
                HashMap<String, String> params = new HashMap<String, String>();
                params.put(TextToSpeech.Engine.KEY_PARAM_UTTERANCE_ID, "dshgo_" + (++ttsSeq));
                tts.speak(clean, TextToSpeech.QUEUE_FLUSH, params);
            }
        } catch (Throwable ignored) { }
    }

    private boolean copyText(String label, String text) {
        try {
            ClipboardManager cm = (ClipboardManager) getContext().getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(ClipData.newPlainText(label, text));
                return true;
            }
        } catch (Throwable ignored) { }
        return false;
    }

    private void takeShot() {
        View b = host != null ? host.backdrop() : null;
        if (b == null || b.getWidth() <= 0) return;
        try {
            int f = 6;
            int w = Math.max(1, b.getWidth() / f), h = Math.max(1, b.getHeight() / f);
            Bitmap bm = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            Canvas cv = new Canvas(bm);
            cv.drawColor(HanDesignTokens.bgCanvas(HanDesignTokens.isLight()));
            cv.scale(1f / f, 1f / f);
            int vis = getVisibility();
            if (b != this) setVisibility(INVISIBLE);
            try { b.draw(cv); } finally { setVisibility(vis); }
            Mirage.boxBlur(bm, 3, 2);
            shot = bm;
            blur.setImageBitmap(bm);
        } catch (Throwable t) {
            blur.setImageDrawable(null);
            blur.setBackgroundColor(HanDesignTokens.bgCanvas(HanDesignTokens.isLight()));
        }
    }

    private void finishClose() {
        setVisibility(GONE);
        blur.setImageDrawable(null);
        if (shot != null) { shot.recycle(); shot = null; }
        if (host != null) host.onClosed();
    }

    private void hideKeyboard() {
        try {
            InputMethodManager imm = (InputMethodManager) getContext().getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null) imm.hideSoftInputFromWindow(inputEt.getWindowToken(), 0);
        } catch (Throwable ignored) { }
    }

    private void scrollToBottom() {
        scroll.post(new Runnable() {
            @Override public void run() {
                scroll.fullScroll(View.FOCUS_DOWN);
            }
        });
    }

    private int px(float v) { return Math.round(v * k); }

    private TextView tv(String s, float size, int color, boolean bold) {
        TextView t = new TextView(getContext());
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_PX, size * k * HanDesignTokens.fontScale());
        t.setTextColor(color);
        t.setIncludeFontPadding(false);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    private TextView pill(String s, int bg, int fg) {
        TextView t = tv(s, 13, fg, true);
        t.setSingleLine(true);
        t.setGravity(Gravity.CENTER);
        t.setPadding(px(12), 0, px(12), 0);
        t.setMinWidth((int) Math.ceil(t.getPaint().measureText(s)) + px(24) + px(4));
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

    private LinearLayout.LayoutParams lp(int w, int h, int l, int t) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(w, h);
        p.leftMargin = l;
        p.topMargin = t;
        return p;
    }

    public static ViewGroup.LayoutParams match() {
        return new LayoutParams(-1, -1);
    }
}
