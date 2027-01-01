package com.stradaos.hanspace;

import java.util.Locale;

/**
 * Deterministic low-latency local voice reflex engine (HeartBeat-derived).
 * Handles barge-in stop/cancel, mute/volume, and pending SafetyGate voice approvals
 * with a 30s idempotency guard and zero network round trips.
 */
public final class DshGoLocalReflex {

    public enum CommandKind {
        NOOP,
        STOP_SPEECH,
        END_SESSION,
        CANCEL_TASK,
        MUTE,
        UNMUTE,
        VOLUME_UP,
        VOLUME_DOWN,
        APPROVAL_CONFIRM,
        APPROVAL_REJECT
    }

    public static final long IDEMPOTENCY_MS = 30000L;

    public static final class Decision {
        public final CommandKind kind;
        public final String reason;
        public final long timestampMs;

        public Decision(CommandKind kind, String reason, long timestampMs) {
            this.kind = kind != null ? kind : CommandKind.NOOP;
            this.reason = reason != null ? reason : "";
            this.timestampMs = timestampMs;
        }
    }

    private CommandKind lastKind = CommandKind.NOOP;
    private long lastTimestampMs = -1L;

    public synchronized Decision evaluate(String transcript, boolean isSpeaking,
                                          boolean hasActiveTask, boolean hasPendingApproval,
                                          long nowMs) {
        String norm = normalize(transcript);
        if (norm.isEmpty()) {
            return new Decision(CommandKind.NOOP, "empty", nowMs);
        }

        CommandKind matched = CommandKind.NOOP;
        String reason = "no_match";

        // Priority 1: STOP_SPEECH (only when speaking).
        if (isSpeaking && matchesStopSpeech(norm)) {
            matched = CommandKind.STOP_SPEECH;
            reason = "stop_speech";
        }
        // Priority 2: END_SESSION (dismiss / hang up active voice session or task).
        else if (hasActiveTask && matchesEndSessionNormalized(norm)) {
            matched = CommandKind.END_SESSION;
            reason = "end_session";
        }
        // Priority 3: CANCEL_TASK (only when a task is active).
        else if (hasActiveTask && matchesCancelTask(norm)) {
            matched = CommandKind.CANCEL_TASK;
            reason = "cancel_task";
        }
        // Priority 3: UNMUTE before MUTE so "取消静音" does not trigger MUTE.
        else if (matchesUnmute(norm)) {
            matched = CommandKind.UNMUTE;
            reason = "unmute";
        } else if (matchesMute(norm)) {
            matched = CommandKind.MUTE;
            reason = "mute";
        }
        // Priority 4: VOLUME_UP / VOLUME_DOWN.
        else if (matchesVolumeUp(norm)) {
            matched = CommandKind.VOLUME_UP;
            reason = "volume_up";
        } else if (matchesVolumeDown(norm)) {
            matched = CommandKind.VOLUME_DOWN;
            reason = "volume_down";
        }
        // Priority 5: APPROVAL_REJECT before CONFIRM so "不允许/不确认" never confirms.
        else if (hasPendingApproval && matchesApprovalReject(norm)) {
            matched = CommandKind.APPROVAL_REJECT;
            reason = "approval_reject";
        } else if (hasPendingApproval && matchesApprovalConfirm(norm)) {
            matched = CommandKind.APPROVAL_CONFIRM;
            reason = "approval_confirm";
        }

        if (matched == CommandKind.NOOP) {
            return new Decision(CommandKind.NOOP, reason, nowMs);
        }

        // Idempotency guard: suppress repeated identical reflex command within 30s.
        if (matched == lastKind && lastTimestampMs >= 0L
                && nowMs >= lastTimestampMs && (nowMs - lastTimestampMs) < IDEMPOTENCY_MS) {
            return new Decision(CommandKind.NOOP, "idempotent_repeat", nowMs);
        }

        lastKind = matched;
        lastTimestampMs = nowMs;
        return new Decision(matched, reason, nowMs);
    }

    public synchronized void reset() {
        lastKind = CommandKind.NOOP;
        lastTimestampMs = -1L;
    }

    /**
     * Stateless deterministic check for dismiss/hang-up phrases ("退下", "挂断", "拜拜", "先这样", etc.)
     * used directly by active realtime voice sessions without a 30s lockout.
     */
    public static boolean matchesEndSession(String rawTranscript) {
        String norm = normalize(rawTranscript);
        return !norm.isEmpty() && matchesEndSessionNormalized(norm);
    }

    /**
     * Stateless deterministic check for immediate speech interruption phrases ("闭嘴", "别说了", etc.).
     */
    public static boolean matchesStopSpeechText(String rawTranscript) {
        String norm = normalize(rawTranscript);
        return !norm.isEmpty() && matchesStopSpeech(norm);
    }

    private static String normalize(String raw) {
        if (raw == null) return "";
        String t = raw.trim().toLowerCase(Locale.US);
        t = t.replaceAll("[。！？!?，,；;~～\\s]+", " ").trim();
        while (t.endsWith(".") || t.endsWith("!") || t.endsWith("?")
                || t.endsWith("。") || t.endsWith("！") || t.endsWith("？")) {
            t = t.substring(0, t.length() - 1).trim();
        }
        return t;
    }

    private static boolean matchesStopSpeech(String s) {
        String c = s.replace(" ", "");
        return containsAny(c, "闭嘴", "别说了", "不要说了", "停止说话", "停止播报", "停下来别说", "安静", "住口")
                || equalsAny(s, "stop", "stop speaking", "stop talking", "be quiet", "shut up", "quiet", "hush");
    }

    private static boolean matchesEndSessionNormalized(String s) {
        String c = s.replace(" ", "");
        if (c.isEmpty() || c.contains("唤醒")) return false;

        // English dismiss/hang-up phrases (with optional polite prefix).
        String en = s;
        if (en.startsWith("ok ")) en = en.substring(3).trim();
        else if (en.startsWith("okay ")) en = en.substring(5).trim();
        else if (en.startsWith("thanks ")) en = en.substring(7).trim();
        else if (en.startsWith("thank you ")) en = en.substring(10).trim();
        if (equalsAny(en, "goodbye", "good bye", "bye", "bye bye", "byebye",
                "hang up", "end call", "end session", "end voice", "dismiss",
                "go to sleep", "stand by", "standby", "that is all", "thats all", "that's all",
                "see you", "see ya", "you may go", "you can go")) {
            return true;
        }

        // Guard against long conversational sentences accidentally matching short closing words.
        if (c.length() > 14) return false;
        if (containsAny(c, "播放", "导航", "搜索", "查一下", "翻译", "唱一首")) return false;

        // Tier A: explicit dismiss / hang-up / standby commands.
        if (containsAny(c,
                "退下", "退场", "告退",
                "挂断", "挂电话", "挂了吧", "挂掉",
                "结束通话", "结束语音", "结束对话",
                "退出语音", "退出通话", "退出对话",
                "关闭语音", "关掉语音", "关闭通话", "关掉通话", "关闭实时语音", "关掉实时语音",
                "回去待命", "回到待命", "进入待命", "退回待命", "待命吧",
                "不用聊了", "不聊了", "下去吧", "休息吧", "去休息", "歇着吧", "你可以走了", "你先走吧")) {
            return true;
        }

        // Tier B: short polite closings without task/query prefixes.
        if (c.length() <= 10
                && !containsAny(c, "打开", "把", "帮我", "查", "搜", "问", "唱", "放", "调", "去")) {
            return containsAny(c,
                    "先这样", "就这样", "没事了", "没啥事了", "没有事了",
                    "不用了", "不需要了", "再见", "拜拜", "回见");
        }
        return false;
    }

    private static boolean matchesCancelTask(String s) {
        String c = s.replace(" ", "");
        return containsAny(c, "取消任务", "停止任务", "中止任务", "不要做了", "别做了", "算了", "中止")
                || equalsAny(s, "cancel", "cancel task", "abort", "stop task", "never mind");
    }

    private static boolean matchesUnmute(String s) {
        String c = s.replace(" ", "");
        return containsAny(c, "取消静音", "解除静音", "打开声音", "恢复声音")
                || equalsAny(s, "unmute", "sound on");
    }

    private static boolean matchesMute(String s) {
        String c = s.replace(" ", "");
        return containsAny(c, "静音", "关闭声音", "关掉声音")
                || equalsAny(s, "mute", "sound off");
    }

    private static boolean matchesVolumeUp(String s) {
        String c = s.replace(" ", "");
        return containsAny(c, "大声点", "声音大一点", "大一点声", "音量调大", "提高音量", "加音量", "调大音量")
                || equalsAny(s, "volume up", "louder", "turn up", "turn it up");
    }

    private static boolean matchesVolumeDown(String s) {
        String c = s.replace(" ", "");
        return containsAny(c, "小声点", "声音小一点", "小一点声", "音量调小", "降低音量", "减音量", "调小音量")
                || equalsAny(s, "volume down", "quieter", "turn down", "turn it down");
    }

    private static boolean matchesApprovalReject(String s) {
        String c = s.replace(" ", "");
        return containsAny(c, "不允许", "不确认", "不同意", "拒绝", "取消执行", "不执行", "不要执行")
                || equalsAny(s, "deny", "reject", "no", "cancel", "abort", "do not allow", "disallow");
    }

    private static boolean matchesApprovalConfirm(String s) {
        String c = s.replace(" ", "");
        return equalsAny(c, "确认", "允许", "同意", "确定", "好的", "执行", "可以", "允许执行", "确认执行", "好", "是")
                || equalsAny(s, "confirm", "approve", "allow", "yes", "ok", "okay", "proceed");
    }

    private static boolean containsAny(String haystack, String... needles) {
        for (String n : needles) {
            if (haystack.contains(n)) return true;
        }
        return false;
    }

    private static boolean equalsAny(String s, String... candidates) {
        for (String c : candidates) {
            if (s.equals(c)) return true;
        }
        return false;
    }
}
