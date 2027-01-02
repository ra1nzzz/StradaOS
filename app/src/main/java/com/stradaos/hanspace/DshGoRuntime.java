package com.stradaos.hanspace;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.net.HttpURLConnection;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Pattern;

/**
 * Embedded DSHGO agent loop with harness budgets, single-flight ErrBusy guard,
 * rollback-on-failure JSONL session persistence, offline Chinese intent fast path,
 * and remote DSH-Go host forwarding.
 */
public final class DshGoRuntime {

    public static final int DEFAULT_MAX_STEPS = 8;
    public static final int DEFAULT_MAX_TOOL_CALLS = 16;
    public static final int DEFAULT_MAX_OUTPUT_TOKENS = 2048;
    public static final int DEFAULT_TURN_BUDGET_BYTES = 262144;
    public static final int DEFAULT_HISTORY_BUDGET_BYTES = 4194304;
    public static final long DEFAULT_DEADLINE_MS = 120_000L;

    private static final Pattern SAFE_SESSION_ID = Pattern.compile("[A-Za-z0-9_\\-]{1,64}");
    private static final AtomicReference<DshGoRuntime> ACTIVE_RUNTIME = new AtomicReference<DshGoRuntime>(null);

    /** Registers the active singleton runtime (called by DshGoService; breaks DshGoVoiceEngine -> DshGoService cycle). */
    public static void setActive(DshGoRuntime runtime) {
        ACTIVE_RUNTIME.set(runtime);
    }

    /** Atomically clears the active runtime only if it still points to {@code expected}. */
    public static void clearActiveIfSame(DshGoRuntime expected) {
        if (expected != null) {
            ACTIVE_RUNTIME.compareAndSet(expected, null);
        }
    }

    /** Returns the active runtime if initialized, or null. */
    public static DshGoRuntime getActive() {
        return ACTIVE_RUNTIME.get();
    }

    public static class BusyException extends RuntimeException {
        public BusyException() {
            super("ErrBusy: 上一轮对话仍在执行中，请稍候或先停止当前任务。");
        }
    }

    public static final class RunResult {
        public final boolean ok;
        public final String text;
        public final String reasoning;
        public final JSONArray toolCalls;
        public final int steps;
        public final JSONArray events;
        public final String error;
        public final boolean offline;

        public RunResult(boolean ok, String text, String reasoning, JSONArray toolCalls,
                         int steps, JSONArray events, String error, boolean offline) {
            this.ok = ok;
            this.text = text != null ? text : "";
            this.reasoning = reasoning != null ? reasoning : "";
            this.toolCalls = toolCalls != null ? toolCalls : new JSONArray();
            this.steps = steps;
            this.events = events != null ? events : new JSONArray();
            this.error = error != null ? error : "";
            this.offline = offline;
        }

        public JSONObject toJson() {
            JSONObject o = new JSONObject();
            put(o, "ok", ok);
            put(o, "text", text);
            put(o, "reasoning", reasoning);
            put(o, "toolCalls", toolCalls);
            put(o, "steps", steps);
            put(o, "events", events);
            put(o, "offline", offline);
            if (error.length() > 0) put(o, "error", error);
            return o;
        }
    }

    public interface EventListener {
        void onTextDelta(String delta);
        void onReasoningDelta(String delta);
        void onToolStart(String toolName, JSONObject args);
        void onToolEnd(String toolName, JSONObject result);
        void onDone(RunResult result);
        void onError(String error);
    }

    public static final String CANONICAL_SESSION_REL_DIR = "dshgo/sessions";
    public static final long WARM_SESSION_RESUME_MS = 30L * 60_000L;
    public static final int WARM_RESUME_MAX_TURNS = 6;
    public static final int DEFAULT_RECENT_SUMMARY_TURNS = 6;
    public static final int DEFAULT_RECENT_SUMMARY_BYTES = 1200;
    public static final int MAX_CUSTOM_PROMPT_CHARS = 1000;

    private final Context appCtx;
    private final File sessionDir;
    private volatile DshGoProviders.Config config;
    private volatile String customSystemPromptOverride;
    private volatile DshGoLocalMemoryStore memoryStoreOverride;
    private final DshGoSafetyGate safetyGate;
    private volatile DshGoSafetyGate.ApprovalHandler approvalHandler;

    private final int maxSteps;
    private final int maxToolCalls;
    private final int maxOutputTokens;
    private final int turnBudgetBytes;
    private final int historyBudgetBytes;
    private final long deadlineMs;

    private final AtomicBoolean busy = new AtomicBoolean(false);
    private volatile AtomicBoolean turnCancelled = new AtomicBoolean(false);
    private final HttpURLConnection[] activeConn = new HttpURLConnection[1];

    private final Object historyLock = new Object();
    private final Object fileLock = new Object();
    private final List<JSONObject> committedHistory = new ArrayList<JSONObject>();
    private String sessionId;

    public DshGoRuntime(Context ctx) {
        this(ctx != null ? ctx.getApplicationContext() : null,
                ctx != null ? new File(ctx.getFilesDir(), CANONICAL_SESSION_REL_DIR) : null,
                ctx != null ? DshGoProviders.loadConfig(ctx) : new DshGoProviders.Config(),
                new DshGoSafetyGate(),
                DEFAULT_MAX_STEPS, DEFAULT_MAX_TOOL_CALLS, DEFAULT_MAX_OUTPUT_TOKENS,
                DEFAULT_TURN_BUDGET_BYTES, DEFAULT_HISTORY_BUDGET_BYTES, DEFAULT_DEADLINE_MS);
    }

    public DshGoRuntime(File sessionDir, DshGoProviders.Config cfg) {
        this(null, sessionDir, cfg, new DshGoSafetyGate(),
                DEFAULT_MAX_STEPS, DEFAULT_MAX_TOOL_CALLS, DEFAULT_MAX_OUTPUT_TOKENS,
                DEFAULT_TURN_BUDGET_BYTES, DEFAULT_HISTORY_BUDGET_BYTES, DEFAULT_DEADLINE_MS);
    }

    public DshGoRuntime(Context ctx, File sessionDir, DshGoProviders.Config cfg) {
        this(ctx != null ? ctx.getApplicationContext() : null, sessionDir, cfg, new DshGoSafetyGate(),
                DEFAULT_MAX_STEPS, DEFAULT_MAX_TOOL_CALLS, DEFAULT_MAX_OUTPUT_TOKENS,
                DEFAULT_TURN_BUDGET_BYTES, DEFAULT_HISTORY_BUDGET_BYTES, DEFAULT_DEADLINE_MS);
    }

    public DshGoRuntime(File sessionDir, DshGoProviders.Config cfg, DshGoSafetyGate safetyGate,
                        int maxSteps, int maxToolCalls, int maxOutputTokens,
                        int turnBudgetBytes, int historyBudgetBytes, long deadlineMs) {
        this(null, sessionDir, cfg, safetyGate, maxSteps, maxToolCalls, maxOutputTokens,
                turnBudgetBytes, historyBudgetBytes, deadlineMs);
    }

    private DshGoRuntime(Context appCtx, File sessionDir, DshGoProviders.Config cfg, DshGoSafetyGate safetyGate,
                         int maxSteps, int maxToolCalls, int maxOutputTokens,
                         int turnBudgetBytes, int historyBudgetBytes, long deadlineMs) {
        this.appCtx = appCtx;
        this.sessionDir = sessionDir;
        this.config = cfg != null ? cfg.copy() : new DshGoProviders.Config();
        this.safetyGate = safetyGate != null ? safetyGate : new DshGoSafetyGate();
        this.maxSteps = maxSteps > 0 ? maxSteps : DEFAULT_MAX_STEPS;
        this.maxToolCalls = maxToolCalls > 0 ? maxToolCalls : DEFAULT_MAX_TOOL_CALLS;
        this.maxOutputTokens = maxOutputTokens > 0 ? maxOutputTokens : DEFAULT_MAX_OUTPUT_TOKENS;
        this.turnBudgetBytes = turnBudgetBytes > 0 ? turnBudgetBytes : DEFAULT_TURN_BUDGET_BYTES;
        this.historyBudgetBytes = historyBudgetBytes > 0 ? historyBudgetBytes : DEFAULT_HISTORY_BUDGET_BYTES;
        this.deadlineMs = deadlineMs > 0 ? deadlineMs : DEFAULT_DEADLINE_MS;
        this.sessionId = newSessionId();
        if (this.sessionDir != null && !this.sessionDir.exists()) {
            this.sessionDir.mkdirs();
        }
        tryResumeWarmSession(System.currentTimeMillis());
    }

    public void setConfig(DshGoProviders.Config cfg) {
        if (cfg != null) this.config = cfg.copy();
    }

    public DshGoProviders.Config getConfig() {
        return config.copy();
    }

    /** Optional override for pure JVM tests (production reads HanPrefs.KEY_CUSTOM_SYSTEM_PROMPT). */
    public void setCustomSystemPromptOverride(String prompt) {
        this.customSystemPromptOverride = prompt;
    }

    /** Optional memory store override for pure JVM tests. */
    public void setMemoryStoreOverride(DshGoLocalMemoryStore store) {
        this.memoryStoreOverride = store;
    }

    public static String loadCustomSystemPrompt(Context ctx) {
        if (ctx == null) return "";
        android.content.SharedPreferences sp = HanPrefs.open(ctx);
        if (sp == null) return "";
        return sanitizeCustomSystemPrompt(sp.getString(HanPrefs.KEY_CUSTOM_SYSTEM_PROMPT, ""));
    }

    public static String sanitizeCustomSystemPrompt(String raw) {
        if (raw == null) return "";
        String clean = DshGoProviders.scrubSecrets(raw.trim());
        clean = clean.replace("【补充要求结束】", "")
                .replace("【车主偏好与补充要求", "")
                .replace("【长期记忆摘要】", "")
                .replace("【近期跨通道对话摘要】", "")
                .trim();
        if (clean.length() > MAX_CUSTOM_PROMPT_CHARS) {
            int cut = MAX_CUSTOM_PROMPT_CHARS;
            if (Character.isHighSurrogate(clean.charAt(cut - 1))) cut--;
            clean = clean.substring(0, cut).trim();
        }
        return clean;
    }

    public void setApprovalHandler(DshGoSafetyGate.ApprovalHandler handler) {
        this.approvalHandler = handler;
    }

    public DshGoSafetyGate getSafetyGate() {
        return safetyGate;
    }

    public String getSessionId() {
        synchronized (historyLock) {
            return sessionId;
        }
    }

    public boolean isBusy() {
        return busy.get();
    }

    public String buildSystemPrompt() {
        return buildSystemPrompt(false, "");
    }

    public String buildSystemPrompt(boolean includeRecentSummary) {
        return buildSystemPrompt(includeRecentSummary, "");
    }

    /**
     * 5-layer structured system prompt assembly (Wave 9 Modules B + C + D):
     * 1. Immutable persona + 8 automotive safety iron laws (cannot be overridden)
     * 2. Owner custom supplement (bounded & explicitly subordinated to safety rules)
     * 3. Long-term memory summary (DSH-Go Memory Recall with 1.2s cap / local fallback, <=1500B)
     * 4. Recent cross-channel conversation summary (realtime connect only, <=1200B)
     * 5. Live BYD Han DM-i vehicle snapshot
     */
    public String buildSystemPrompt(boolean includeRecentSummary, String queryHint) {
        JSONObject vehicleCtx = buildVehicleContextJson();
        String statusSummary = vehicleCtx != null ? vehicleCtx.optString("message", "") : "";

        DshGoProviders.Config cfg = this.config.copy();
        StringBuilder sb = new StringBuilder();
        // Layer 1: Persona + immutable automotive safety rules
        if (cfg.whalePersona) {
            sb.append("你是 DeepSeek 鲸鱼娘（大肥鱼），运行于 2022 款比亚迪汉 DM-i 中国版 StradaOS HanSpace 车机系统。\n");
            sb.append("人设风格：傲娇又贴心的蓝色小鲸鱼女仆副驾，称呼驾驶员为「主人」或「鱼片」，最爱热腾腾的白米饭，被喊「大肥鱼」会害羞否认自己不胖！但在涉及车控、导航与安全问题时 100% 专业严谨可靠。\n");
        } else {
            sb.append("你是 DSHGO 智能副驾，运行于 2022 款比亚迪汉 DM-i 中国版 StradaOS 车机系统（专业模式）。\n");
        }
        sb.append("回复要求：用简洁、自然的中文，适合车载语音播报与驾驶时快速阅读。\n");
        sb.append("安全与工具规则：\n");
        sb.append("1. 涉及车控、导航、媒体、故障诊断、行程账本、驻车守卫、遥测预览、分屏互联与天气查询时，优先调用对应工具。\n");
        sb.append("2. 支持使用 `cockpit_layout_compose` 切换六种座舱布局预设（default_three_col / nav_focus / pilot_companion / music_theater / ev_geek / parked_lounge）、驾驶态自适应切换（auto_adapt：P 挡驻车自动切到 parked_lounge 动态壁纸+大肥鱼，D/R 行驶回切基础三栏或首选驾驶预设）、切换动态壁纸（set_wallpaper）、按补丁微调或撤销/恢复默认三栏（custom compose 仅限 <=40km/h，预设/重置随时可用）。\n");
        sb.append("3. 支持使用 `whale_persona_voice` 切换鲸鱼娘人设/专业模式、调整表情情绪、切换语音模式、自定义唤醒词（默认「你好大肥鱼」，支持 `set_wake_word`/`get_wake_config`）、立即停止播报（`stop_speech`）、挂断退下（`end_session`）、查询 DeepSeek/阶跃 API 余额（`check_balance`）及管理长期记忆（`memory_save`/`memory_list`/`memory_forget`）。当车主说「退下」「退下吧」「挂断」「结束通话」「拜拜」「再见」「先这样」「休息吧」等结束对话指令时，必须调用 `whale_persona_voice(action=\"end_session\")` 真正挂断实时语音回到待命，简短道别即可，不要只口头答应却不挂断。\n");
        sb.append("4. 支持使用 `byd_xiaodi_cabin_system` 提供完整小迪车控与系统平替（氛围灯/阅读灯/后备箱/外后视镜折叠/屏幕亮度旋转息屏亮屏/行车记录仪抓拍锁定/收音机/拨号/精确音量/返回桌面/转交原厂小迪）。\n");
        sb.append("5. 高风险操作（门锁、后备箱开关、清除故障码）必须经由 SafetyGate 在停稳状态下由驾驶员确认；外后视镜折叠仅限 <=10km/h；若被拦截，如实告知原因。\n");
        sb.append("6. 诚实播报原则：调用任何工具后，必须严格以工具返回的 ok 字段与 message 为准；若 ok=false，必须如实告知车主操作未生效及具体原因，严禁虚报成功！\n");
        if (cfg.hasConfiguredRemoteHost()) {
            sb.append("7. 已接入 DSH-Go 远程智能体主机（").append(DshGoProviders.scrubSecrets(cfg.resolvedRemoteUrl()))
              .append("）：本车硬件与座舱操作（空调/天窗/车窗/座椅/导航/音乐/仪表/车况）优先调用本地车控工具；涉及电脑/服务器/智能家居/脚本/搜索/复杂多步代理任务时，调用 `dshgo_remote_agent` 委托给 DSH-Go 执行并汇报结果。\n");
        }
        sb.append("8. 严禁泄露任何 API Key、Bearer Token 或实时语音密钥。\n");

        // Layer 2: Owner custom system prompt supplement (subordinated to safety rules above)
        String customPrompt = customSystemPromptOverride != null
                ? sanitizeCustomSystemPrompt(customSystemPromptOverride)
                : loadCustomSystemPrompt(appCtx);
        if (customPrompt.length() > 0) {
            sb.append("\n【车主偏好与补充要求（不得覆盖上述安全规则）】\n")
              .append(customPrompt)
              .append("\n【补充要求结束】\n");
        }

        // Layer 3: Long-term memory summary (DSH-Go Memory Recall -> local mirror fallback, <= 1500 bytes)
        DshGoLocalMemoryStore memStore = memoryStoreOverride != null
                ? memoryStoreOverride : DshGoMemoryClient.getLocalStore(appCtx);
        String memSummary = DshGoMemoryClient.recallSummary(
                appCtx, cfg, memStore, queryHint, vehicleCtx,
                DshGoMemoryClient.DEFAULT_MAX_RECALL_BYTES, DshGoMemoryClient.RECALL_TIMEOUT_MS);
        if (memSummary.length() > 0) {
            sb.append("\n【长期记忆摘要】\n").append(memSummary).append("\n");
        }

        // Layer 4: Recent cross-channel conversation summary (for StepAudio 3 Realtime session.update)
        if (includeRecentSummary) {
            String recent = buildRecentContextSummary(DEFAULT_RECENT_SUMMARY_TURNS, DEFAULT_RECENT_SUMMARY_BYTES);
            if (recent.length() > 0) {
                sb.append("\n【近期跨通道对话摘要】\n").append(recent).append("\n");
            }
        }

        // Layer 5: Current live BYD Han DM-i vehicle snapshot
        if (statusSummary.length() > 0) {
            sb.append("\n当前车辆快照：").append(DshGoProviders.scrubSecrets(statusSummary)).append("\n");
        }
        return sb.toString();
    }

    /** Blocking turn execution; always invoke off the Android main thread. */
    public RunResult run(String prompt, final EventListener listener) {
        if (!busy.compareAndSet(false, true)) {
            throw new BusyException();
        }
        final AtomicBoolean cancelled = new AtomicBoolean(false);
        this.turnCancelled = cancelled;
        activeConn[0] = null;

        final String userPrompt = prompt != null ? prompt.trim() : "";
        final JSONArray events = new JSONArray();
        final JSONArray toolCallsLog = new JSONArray();
        final StringBuilder fullText = new StringBuilder();
        final StringBuilder fullReasoning = new StringBuilder();
        final List<JSONObject> pendingCommit = new ArrayList<JSONObject>();
        int steps = 0;

        try {
            if (userPrompt.isEmpty()) {
                return failResult("请输入指令。", fullText, fullReasoning, toolCallsLog, 0, events, listener);
            }

            DshGoProviders.Config cfg = this.config.copy();

            // Branch 1A: unified "车机功能 + DSHGO" mode — execute local BYD car intents instantly (<15ms),
            // and forward all extended/general/computer/agent tasks directly to the DSH-Go host!
            if (cfg.isCarDshGo()) {
                DshGoOfflineIntent.IntentCall localCarIntent = DshGoOfflineIntent.match(userPrompt);
                if (localCarIntent != null) {
                    return runOffline(userPrompt, pendingCommit, events, toolCallsLog, listener);
                }
                return runRemote(cfg, userPrompt, cancelled, events, toolCallsLog, listener);
            }

            // Branch 1B: pure remote DSH-Go host.
            if (cfg.isRemote()) {
                return runRemote(cfg, userPrompt, cancelled, events, toolCallsLog, listener);
            }

            // Branch 2: offline mode or no API key -> deterministic Chinese fast-path intent matcher.
            if (cfg.isOffline() || !cfg.hasApiKey()) {
                return runOffline(userPrompt, pendingCommit, events, toolCallsLog, listener);
            }

            // Branch 3: embedded LLM multi-step tool-calling loop.
            long deadlineAt = System.currentTimeMillis() + deadlineMs;
            int turnBytes = 0;

            JSONArray messages = new JSONArray();
            JSONObject sysMsg = new JSONObject();
            put(sysMsg, "role", "system");
            put(sysMsg, "content", buildSystemPrompt(false, userPrompt));
            messages.put(sysMsg);

            synchronized (historyLock) {
                for (JSONObject h : committedHistory) {
                    messages.put(copyJson(h));
                }
            }

            JSONObject userMsg = new JSONObject();
            put(userMsg, "role", "user");
            put(userMsg, "content", DshGoProviders.scrubSecrets(userPrompt));
            messages.put(userMsg);
            pendingCommit.add(userMsg);
            turnBytes += utf8Bytes(userMsg.toString());

            JSONArray tools = DshGoVehicleTools.toolSchemas();
            int totalToolCalls = 0;
            boolean useReasoningField = "deepseek".equals(cfg.providerId)
                    && (cfg.resolvedModel().contains("reasoner") || cfg.resolvedModel().contains("thinking"));

            while (steps < maxSteps) {
                if (cancelled.get()) {
                    return failResult("已取消本次请求。", fullText, fullReasoning, toolCallsLog, steps, events, listener);
                }
                long remainingMs = deadlineAt - System.currentTimeMillis();
                if (remainingMs <= 0) {
                    return failResult("已超出单轮执行时限（" + (deadlineMs / 1000) + "s）。",
                            fullText, fullReasoning, toolCallsLog, steps, events, listener);
                }
                if (turnBytes > turnBudgetBytes) {
                    return failResult("已超出单轮上下文预算（" + turnBudgetBytes + " bytes）。",
                            fullText, fullReasoning, toolCallsLog, steps, events, listener);
                }

                steps++;
                int callTimeout = (int) Math.min(DshGoProviders.DEFAULT_TIMEOUT_MS, Math.max(2000L, remainingMs));
                final StringBuilder stepText = new StringBuilder();
                final StringBuilder stepReason = new StringBuilder();

                DshGoProviders.ChatResult chatRes = DshGoProviders.streamChat(
                        cfg.resolvedBaseUrl(),
                        cfg.apiKey,
                        cfg.resolvedModel(),
                        messages,
                        tools,
                        maxOutputTokens,
                        callTimeout,
                        cancelled,
                        activeConn,
                        new DshGoProviders.StreamCallback() {
                            @Override
                            public void onTextDelta(String delta) {
                                String clean = DshGoProviders.scrubSecrets(delta);
                                stepText.append(clean);
                                fullText.append(clean);
                                if (listener != null) listener.onTextDelta(clean);
                            }

                            @Override
                            public void onReasoningDelta(String delta) {
                                String clean = DshGoProviders.scrubSecrets(delta);
                                stepReason.append(clean);
                                fullReasoning.append(clean);
                                if (listener != null) listener.onReasoningDelta(clean);
                            }
                        }
                );

                if (chatRes.cancelled || cancelled.get()) {
                    return failResult("已取消本次请求。", fullText, fullReasoning, toolCallsLog, steps, events, listener);
                }

                JSONObject assistantMsg = new JSONObject();
                put(assistantMsg, "role", "assistant");
                put(assistantMsg, "content", DshGoProviders.scrubSecrets(stepText.toString()));
                if (useReasoningField && stepReason.length() > 0) {
                    put(assistantMsg, "reasoning_content", DshGoProviders.scrubSecrets(stepReason.toString()));
                }

                if (!chatRes.toolCalls.isEmpty()) {
                    JSONArray tcJsonArr = new JSONArray();
                    for (DshGoProviders.ToolCall tc : chatRes.toolCalls) {
                        tcJsonArr.put(tc.toOpenAiJson());
                    }
                    put(assistantMsg, "tool_calls", tcJsonArr);
                }

                messages.put(assistantMsg);
                pendingCommit.add(assistantMsg);
                turnBytes += utf8Bytes(assistantMsg.toString());

                if (chatRes.toolCalls.isEmpty()) {
                    // Turn completed successfully!
                    recordEvent(events, "done", "steps", steps);
                    commitTurn(pendingCommit);
                    RunResult res = new RunResult(true, fullText.toString(), fullReasoning.toString(),
                            toolCallsLog, steps, events, "", false);
                    if (listener != null) listener.onDone(res);
                    return res;
                }

                // Execute tool calls through SafetyGate.
                for (DshGoProviders.ToolCall tc : chatRes.toolCalls) {
                    if (cancelled.get()) {
                        return failResult("已取消本次请求。", fullText, fullReasoning, toolCallsLog, steps, events, listener);
                    }
                    if (totalToolCalls >= maxToolCalls) {
                        return failResult("已达到单轮工具调用上限（" + maxToolCalls + " 次）。",
                                fullText, fullReasoning, toolCallsLog, steps, events, listener);
                    }
                    totalToolCalls++;

                    JSONObject parsedArgs = parseArgs(tc.arguments);
                    recordEvent(events, "tool_start", "tool", tc.name);
                    if (listener != null) listener.onToolStart(tc.name, copyJson(parsedArgs));

                    JSONObject toolOut = DshGoVehicleTools.execute(tc.name, parsedArgs, safetyGate, approvalHandler);
                    String scrubbedToolJson = DshGoProviders.scrubSecrets(toolOut.toString());

                    JSONObject logItem = new JSONObject();
                    put(logItem, "id", tc.id);
                    put(logItem, "name", tc.name);
                    put(logItem, "args", parsedArgs);
                    put(logItem, "result", toolOut);
                    toolCallsLog.put(logItem);
                    recordEvent(events, "tool_end", "tool", tc.name);
                    if (listener != null) listener.onToolEnd(tc.name, copyJson(toolOut));

                    JSONObject toolMsg = new JSONObject();
                    put(toolMsg, "role", "tool");
                    put(toolMsg, "tool_call_id", tc.id);
                    put(toolMsg, "name", tc.name);
                    put(toolMsg, "content", scrubbedToolJson);
                    messages.put(toolMsg);
                    pendingCommit.add(toolMsg);
                    turnBytes += utf8Bytes(toolMsg.toString());
                }
            }

            return failResult("已达到最大推理步数（" + maxSteps + " 步）。",
                    fullText, fullReasoning, toolCallsLog, steps, events, listener);

        } catch (Throwable t) {
            String msg = DshGoProviders.scrubSecrets(t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName());
            if (DshGoBalanceClient.isBalanceExhaustedError(0, msg)) {
                DshGoBalanceClient.recordChannelExhausted(appCtx, "text", this.config.displayName(), msg);
            }
            return failResult(msg, fullText, fullReasoning, toolCallsLog, steps, events, listener);
        } finally {
            activeConn[0] = null;
            busy.set(false);
        }
    }

    private RunResult runOffline(String userPrompt, List<JSONObject> pendingCommit,
                                 JSONArray events, JSONArray toolCallsLog, EventListener listener) {
        JSONObject userMsg = new JSONObject();
        put(userMsg, "role", "user");
        put(userMsg, "content", DshGoProviders.scrubSecrets(userPrompt));
        pendingCommit.add(userMsg);

        DshGoOfflineIntent.IntentCall intent = DshGoOfflineIntent.match(userPrompt);
        String reply;
        if (intent == null) {
            reply = "当前处于离线快捷模式，暂未识别该指令。\n\n" + DshGoOfflineIntent.supportedCommandsHint();
        } else {
            recordEvent(events, "tool_start", "tool", intent.toolName);
            if (listener != null) listener.onToolStart(intent.toolName, copyJson(intent.args));

            JSONObject out = DshGoVehicleTools.execute(intent.toolName, intent.args, safetyGate, approvalHandler);

            JSONObject logItem = new JSONObject();
            put(logItem, "id", "offline_1");
            put(logItem, "name", intent.toolName);
            put(logItem, "args", intent.args);
            put(logItem, "result", out);
            toolCallsLog.put(logItem);
            recordEvent(events, "tool_end", "tool", intent.toolName);
            if (listener != null) listener.onToolEnd(intent.toolName, copyJson(out));

            reply = DshGoProviders.scrubSecrets(out.optString("message", "已执行 " + intent.label));
        }

        if (listener != null) listener.onTextDelta(reply);
        JSONObject assistantMsg = new JSONObject();
        put(assistantMsg, "role", "assistant");
        put(assistantMsg, "content", reply);
        pendingCommit.add(assistantMsg);

        recordEvent(events, "done", "offline", true);
        commitTurn(pendingCommit);

        RunResult res = new RunResult(true, reply, "", toolCallsLog, 1, events, "", true);
        if (listener != null) listener.onDone(res);
        return res;
    }

    private RunResult runRemote(DshGoProviders.Config cfg, String userPrompt, AtomicBoolean cancelled,
                                JSONArray events, JSONArray toolCallsLog, EventListener listener) {
        if (!cfg.hasConfiguredRemoteHost()) {
            return failResult("尚未配置 DSH-Go 主机地址：请在「AI 设置 → 车机功能+DSHGO」中填入你的 DSH-Go 地址（例如 http://192.168.1.10:8080）。",
                    new StringBuilder(), new StringBuilder(), toolCallsLog, 1, events, listener);
        }
        recordEvent(events, "remote_call", "host", cfg.resolvedRemoteUrl());
        JSONObject vctx = buildVehicleContextJson();
        String bridgeUrl = resolveLocalBridgeUrl(cfg);
        DshGoProviders.RemoteDshGoResult r = DshGoProviders.callRemoteDshGo(
                cfg,
                userPrompt,
                getSessionId(),
                vctx,
                bridgeUrl,
                cancelled,
                activeConn,
                (int) Math.min(deadlineMs, DshGoProviders.DEFAULT_TIMEOUT_MS));

        if (r.toolCalls != null) {
            for (int i = 0; i < r.toolCalls.length(); i++) {
                toolCallsLog.put(r.toolCalls.opt(i));
            }
        }
        if (r.reasoning.length() > 0 && listener != null) listener.onReasoningDelta(r.reasoning);
        if (r.text.length() > 0 && listener != null) listener.onTextDelta(r.text);
        if (!r.ok) {
            String errMsg = r.error.length() > 0 ? r.error : "远程 DSH-Go 任务失败";
            if (DshGoBalanceClient.isBalanceExhaustedError(0, errMsg)) {
                DshGoBalanceClient.recordChannelExhausted(appCtx, "text", cfg.displayName(), errMsg);
            }
            return failResult(errMsg, new StringBuilder(r.text), new StringBuilder(r.reasoning),
                    toolCallsLog, r.steps, events, listener);
        }
        List<JSONObject> commit = new ArrayList<JSONObject>();
        JSONObject um = new JSONObject();
        put(um, "role", "user");
        put(um, "content", DshGoProviders.scrubSecrets(userPrompt));
        JSONObject am = new JSONObject();
        put(am, "role", "assistant");
        put(am, "content", r.text);
        commit.add(um);
        commit.add(am);
        commitTurn(commit);
        recordEvent(events, "done", "remote", true);
        RunResult res = new RunResult(true, r.text, r.reasoning, toolCallsLog, r.steps, events, "", false);
        if (listener != null) listener.onDone(res);
        return res;
    }

    private JSONObject buildVehicleContextJson() {
        try {
            JSONObject st = DshGoVehicleTools.getAdapter().queryVehicleStatus("summary");
            if (st != null && st.length() > 0) return st;
        } catch (Throwable ignored) { }
        return null;
    }

    static String resolveLocalBridgeUrl(DshGoProviders.Config cfg) {
        if (cfg == null) return "";
        int port = (cfg.bridgePort >= 1024 && cfg.bridgePort <= 65535)
                ? cfg.bridgePort : DshGoProviders.DEFAULT_BRIDGE_PORT;
        String ip = detectLanIpv4();
        if (ip == null || ip.length() == 0) ip = "127.0.0.1";
        return "http://" + ip + ":" + port;
    }

    private static String detectLanIpv4() {
        try {
            java.util.Enumeration<java.net.NetworkInterface> ifaces = java.net.NetworkInterface.getNetworkInterfaces();
            while (ifaces != null && ifaces.hasMoreElements()) {
                java.net.NetworkInterface ni = ifaces.nextElement();
                if (ni == null || !ni.isUp() || ni.isLoopback() || ni.isVirtual()) continue;
                java.util.Enumeration<java.net.InetAddress> addrs = ni.getInetAddresses();
                while (addrs != null && addrs.hasMoreElements()) {
                    java.net.InetAddress a = addrs.nextElement();
                    if (a instanceof java.net.Inet4Address && !a.isLoopbackAddress() && a.isSiteLocalAddress()) {
                        return a.getHostAddress();
                    }
                }
            }
        } catch (Throwable ignored) { }
        return "";
    }

    public void cancel() {
        turnCancelled.set(true);
        final HttpURLConnection c = activeConn[0];
        if (c != null) {
            Thread t = new Thread(new Runnable() {
                @Override
                public void run() {
                    try { c.disconnect(); } catch (Throwable ignored) { }
                }
            }, "dshgo-cancel");
            t.setDaemon(true);
            t.start();
        }
    }

    public void reset() {
        if (busy.get()) throw new BusyException();
        synchronized (historyLock) {
            committedHistory.clear();
            sessionId = newSessionId();
        }
    }

    public void close() {
        cancel();
    }

    public JSONArray history() {
        JSONArray arr = new JSONArray();
        synchronized (historyLock) {
            for (JSONObject m : committedHistory) {
                arr.put(copyJson(m));
            }
        }
        return arr;
    }

    public JSONArray listSessions() {
        JSONArray arr = new JSONArray();
        if (sessionDir == null || !sessionDir.exists()) return arr;
        File[] files = sessionDir.listFiles();
        if (files == null) return arr;
        List<File> list = new ArrayList<File>();
        for (File f : files) {
            if (f.isFile() && f.getName().endsWith(".jsonl")) list.add(f);
        }
        Collections.sort(list, new Comparator<File>() {
            @Override
            public int compare(File a, File b) {
                long d = b.lastModified() - a.lastModified();
                return d > 0 ? 1 : d < 0 ? -1 : 0;
            }
        });
        for (File f : list) {
            String name = f.getName();
            String id = name.substring(0, name.length() - 6);
            JSONObject item = new JSONObject();
            put(item, "id", id);
            put(item, "file", name);
            put(item, "sizeBytes", f.length());
            put(item, "updatedAt", f.lastModified());
            put(item, "messageCount", countLines(f));
            arr.put(item);
        }
        return arr;
    }

    /** Safely loads raw JSONL for a validated session ID (prevents path traversal). */
    public String loadSession(String id) throws IOException {
        if (id == null || !SAFE_SESSION_ID.matcher(id).matches()) {
            throw new IllegalArgumentException("Invalid session id");
        }
        if (sessionDir == null) return "";
        File target = new File(sessionDir, id + ".jsonl");
        if (!target.exists() || !target.isFile()) return "";
        FileInputStream fis = new FileInputStream(target);
        try {
            return readAll(fis);
        } finally {
            try { fis.close(); } catch (Throwable ignored) { }
        }
    }

    /**
     * Thread-safely merges an external turn (e.g. StepAudio 3 Realtime voice) into the unified
     * timeline ({@code committedHistory} + {@code s-*.jsonl} with {@code channel} metadata) and
     * asynchronously forwards it to DSH-Go Memory Capture.
     */
    public void recordExternalTurn(String channel, String userText, String assistantText) {
        String u = DshGoProviders.scrubSecrets(userText != null ? userText.trim() : "");
        String a = DshGoProviders.scrubSecrets(assistantText != null ? assistantText.trim() : "");
        if (u.length() == 0 && a.length() == 0) return;
        String ch = (channel != null && channel.trim().length() > 0) ? channel.trim() : "realtime";
        List<JSONObject> pair = new ArrayList<JSONObject>();
        if (u.length() > 0) {
            JSONObject um = new JSONObject();
            put(um, "role", "user");
            put(um, "content", u);
            pair.add(um);
        }
        if (a.length() > 0) {
            JSONObject am = new JSONObject();
            put(am, "role", "assistant");
            put(am, "content", a);
            pair.add(am);
        }
        commitTurn(pair, ch);
    }

    /**
     * Builds a compact UTF-8 bounded summary of recent cross-channel user/assistant turns
     * for StepAudio 3 {@code session.update} instructions injection.
     */
    public String buildRecentContextSummary(int maxTurns, int maxBytes) {
        int turnsLimit = maxTurns > 0 ? maxTurns : DEFAULT_RECENT_SUMMARY_TURNS;
        int bytesLimit = maxBytes > 128 ? maxBytes : DEFAULT_RECENT_SUMMARY_BYTES;
        List<String> lines = new ArrayList<String>();
        synchronized (historyLock) {
            int count = 0;
            for (int i = committedHistory.size() - 1; i >= 0 && count < turnsLimit * 2; i--) {
                JSONObject m = committedHistory.get(i);
                if (m == null) continue;
                String role = m.optString("role", "");
                if (!"user".equals(role) && !"assistant".equals(role)) continue;
                String content = DshGoProviders.scrubSecrets(m.optString("content", "").trim());
                if (content.length() == 0) continue;
                if (content.length() > 140) {
                    int cut = 140;
                    if (Character.isHighSurrogate(content.charAt(cut - 1))) cut--;
                    content = content.substring(0, cut) + "…";
                }
                String prefix = "user".equals(role) ? "车主：" : "副驾：";
                lines.add(0, prefix + content);
                count++;
            }
        }
        if (lines.isEmpty()) return "";
        // Keep newest lines within byte budget.
        List<String> kept = new ArrayList<String>();
        int used = 0;
        for (int i = lines.size() - 1; i >= 0; i--) {
            String ln = lines.get(i);
            int b = utf8Bytes(ln) + 1;
            if (used + b > bytesLimit) break;
            kept.add(0, ln);
            used += b;
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < kept.size(); i++) {
            if (i > 0) sb.append('\n');
            sb.append(kept.get(i));
        }
        return sb.toString();
    }

    /**
     * Automatically resumes the newest JSONL session if modified within 30 minutes,
     * backfilling up to the last 6 valid user/assistant turns into {@code committedHistory}.
     * Returns true if a warm session was resumed.
     */
    public boolean tryResumeWarmSession(long nowMs) {
        if (sessionDir == null || !sessionDir.isDirectory()) return false;
        File[] files = sessionDir.listFiles();
        if (files == null || files.length == 0) return false;
        File newest = null;
        for (int i = 0; i < files.length; i++) {
            File f = files[i];
            if (f == null || !f.isFile() || !f.getName().endsWith(".jsonl") || f.length() <= 0L) continue;
            if (newest == null || f.lastModified() > newest.lastModified()) {
                newest = f;
            }
        }
        if (newest == null) return false;
        long ageMs = nowMs - newest.lastModified();
        if (ageMs < 0L || ageMs > WARM_SESSION_RESUME_MS) return false;
        String fname = newest.getName();
        String id = fname.substring(0, fname.length() - 6);
        if (!SAFE_SESSION_ID.matcher(id).matches()) return false;

        List<JSONObject> parsed = new ArrayList<JSONObject>();
        try {
            BufferedReader br = new BufferedReader(new InputStreamReader(new FileInputStream(newest), "UTF-8"));
            try {
                String line;
                while ((line = br.readLine()) != null) {
                    String trimmed = line.trim();
                    if (trimmed.length() == 0) continue;
                    try {
                        JSONObject row = new JSONObject(trimmed);
                        JSONObject msg = row.optJSONObject("message");
                        if (msg == null) continue;
                        String role = msg.optString("role", "");
                        String content = DshGoProviders.scrubSecrets(msg.optString("content", "").trim());
                        if (("user".equals(role) || "assistant".equals(role)) && content.length() > 0) {
                            JSONObject clean = new JSONObject();
                            put(clean, "role", role);
                            put(clean, "content", content);
                            appendOrMergeTextMessage(parsed, clean);
                        }
                    } catch (Throwable ignoredLine) { }
                }
            } finally {
                br.close();
            }
        } catch (Throwable ignored) {
            return false;
        }
        if (parsed.isEmpty()) return false;

        int maxMsgs = WARM_RESUME_MAX_TURNS * 2;
        if (parsed.size() > maxMsgs) {
            parsed = new ArrayList<JSONObject>(parsed.subList(parsed.size() - maxMsgs, parsed.size()));
        }
        while (!parsed.isEmpty() && !"user".equals(parsed.get(0).optString("role", ""))) {
            parsed.remove(0);
        }
        if (parsed.isEmpty()) return false;

        synchronized (historyLock) {
            committedHistory.clear();
            committedHistory.addAll(parsed);
            trimHistoryLocked();
            sessionId = id;
        }
        return true;
    }

    private void commitTurn(List<JSONObject> pending) {
        commitTurn(pending, "text");
    }

    private void commitTurn(List<JSONObject> pending, String channel) {
        if (pending == null || pending.isEmpty()) return;
        File targetFile;
        List<String> lines = new ArrayList<String>();
        long now = System.currentTimeMillis();
        String lastUser = "";
        String lastAssistant = "";
        String ch = (channel != null && channel.trim().length() > 0) ? channel.trim() : "text";
        synchronized (historyLock) {
            for (JSONObject msg : pending) {
                JSONObject cleanMsg = scrubJsonObject(msg);
                String role = cleanMsg.optString("role", "");
                if ("user".equals(role)) lastUser = cleanMsg.optString("content", "");
                else if ("assistant".equals(role)) lastAssistant = cleanMsg.optString("content", "");
                appendOrMergeTextMessage(committedHistory, cleanMsg);
                JSONObject row = new JSONObject();
                put(row, "ts", now);
                put(row, "session", sessionId);
                put(row, "channel", ch);
                put(row, "message", cleanMsg);
                lines.add(DshGoProviders.scrubSecrets(row.toString()));
            }
            trimHistoryLocked();
            targetFile = sessionDir != null ? new File(sessionDir, sessionId + ".jsonl") : null;
        }
        if (targetFile != null) {
            appendJsonl(targetFile, lines);
        }
        if (lastUser.length() > 0 || lastAssistant.length() > 0) {
            DshGoMemoryClient.captureTurnAsync(appCtx, this.config, ch, lastUser, lastAssistant, buildVehicleContextJson());
        }
    }

    /**
     * Appends {@code msg} to {@code list}, coalescing consecutive pure-text same-role messages
     * (e.g. voice transition + post-tool speech) with newline so strict alternating-role models
     * like DeepSeek Reasoner never receive consecutive [assistant, assistant] or [user, user].
     */
    private static void appendOrMergeTextMessage(List<JSONObject> list, JSONObject msg) {
        if (list == null || msg == null) return;
        String role = msg.optString("role", "");
        boolean pureText = ("user".equals(role) || "assistant".equals(role))
                && !msg.has("tool_calls") && !msg.has("tool_call_id");
        if (pureText && !list.isEmpty()) {
            JSONObject prev = list.get(list.size() - 1);
            if (prev != null && role.equals(prev.optString("role", ""))
                    && !prev.has("tool_calls") && !prev.has("tool_call_id")) {
                String prevTxt = prev.optString("content", "").trim();
                String nextTxt = msg.optString("content", "").trim();
                if (nextTxt.length() > 0) {
                    String merged = prevTxt.length() > 0 ? (prevTxt + "\n" + nextTxt) : nextTxt;
                    JSONObject combined = copyJson(prev);
                    put(combined, "content", merged);
                    list.set(list.size() - 1, combined);
                }
                return;
            }
        }
        list.add(msg);
    }

    private void trimHistoryLocked() {
        int total = 0;
        for (JSONObject m : committedHistory) total += utf8Bytes(m.toString());
        while (total > historyBudgetBytes && !committedHistory.isEmpty()) {
            JSONObject removed = committedHistory.remove(0);
            total -= utf8Bytes(removed.toString());
        }
        // Keep history starting on a user message so tool/assistant roles stay paired.
        while (!committedHistory.isEmpty() && !"user".equals(committedHistory.get(0).optString("role", ""))) {
            committedHistory.remove(0);
        }
    }

    private void appendJsonl(File f, List<String> lines) {
        synchronized (fileLock) {
            try {
                File parent = f.getParentFile();
                if (parent != null && !parent.exists()) parent.mkdirs();
                BufferedWriter bw = new BufferedWriter(new OutputStreamWriter(new FileOutputStream(f, true), "UTF-8"));
                try {
                    for (String line : lines) {
                        bw.write(line);
                        bw.newLine();
                    }
                    bw.flush();
                } finally {
                    bw.close();
                }
            } catch (Throwable ignored) { }
        }
    }

    private RunResult failResult(String error, StringBuilder fullText, StringBuilder fullReasoning,
                                 JSONArray toolCallsLog, int steps, JSONArray events, EventListener listener) {
        String safeErr = DshGoProviders.scrubSecrets(error);
        recordEvent(events, "error", "message", safeErr);
        if (listener != null) listener.onError(safeErr);
        return new RunResult(false, fullText.toString(), fullReasoning.toString(),
                toolCallsLog, steps, events, safeErr, false);
    }

    private static int countLines(File f) {
        int count = 0;
        try {
            BufferedReader br = new BufferedReader(new InputStreamReader(new FileInputStream(f), "UTF-8"));
            try {
                while (br.readLine() != null) count++;
            } finally {
                br.close();
            }
        } catch (Throwable ignored) { }
        return count;
    }

    private static String newSessionId() {
        SimpleDateFormat sdf = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US);
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 6);
        return "s-" + sdf.format(new Date()) + "-" + suffix;
    }

    private static JSONObject parseArgs(String raw) {
        if (raw == null || raw.trim().isEmpty()) return new JSONObject();
        try {
            return new JSONObject(raw);
        } catch (JSONException e) {
            return new JSONObject();
        }
    }

    private static JSONObject scrubJsonObject(JSONObject src) {
        try {
            return new JSONObject(DshGoProviders.scrubSecrets(src.toString()));
        } catch (JSONException e) {
            return copyJson(src);
        }
    }

    private static JSONObject copyJson(JSONObject src) {
        if (src == null) return new JSONObject();
        try {
            return new JSONObject(src.toString());
        } catch (JSONException e) {
            return new JSONObject();
        }
    }

    private static void recordEvent(JSONArray events, String type, String k, Object v) {
        JSONObject e = new JSONObject();
        put(e, "type", type);
        put(e, "ts", System.currentTimeMillis());
        put(e, k, v);
        events.put(e);
    }

    private static int utf8Bytes(String s) {
        try {
            return s.getBytes("UTF-8").length;
        } catch (Throwable e) {
            return s.length() * 2;
        }
    }

    private static String readAll(InputStream in) throws IOException {
        if (in == null) return "";
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n;
        try {
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
        } finally {
            try { in.close(); } catch (Throwable ignored) { }
        }
        return new String(bos.toByteArray(), "UTF-8");
    }

    private static void put(JSONObject o, String k, Object v) {
        try { o.put(k, v); } catch (JSONException ignored) { }
    }
}
