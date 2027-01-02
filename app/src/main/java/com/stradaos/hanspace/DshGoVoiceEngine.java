package com.stradaos.hanspace;

import android.content.Context;
import android.content.Intent;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioRecord;
import android.media.AudioTrack;
import android.media.MediaRecorder;
import android.media.audiofx.AcousticEchoCanceler;
import android.media.audiofx.NoiseSuppressor;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Unified realtime voice engine supporting three modes:
 * - MODE_AUTO ("auto"): prefers StepAudio 3 Realtime WS, gracefully falls back to local ASR.
 * - MODE_REALTIME_WS ("realtime_ws"): full-duplex 24kHz PCM16 streaming via DshGoRealtimeClient.
 * - MODE_HYBRID ("hybrid"): exclusive SpeechRecognizer + chunked TTS (no simultaneous AudioRecord).
 */
public final class DshGoVoiceEngine {

    public static final String MODE_AUTO = DshGoProviders.VOICE_MODE_AUTO;
    public static final String MODE_HYBRID = DshGoProviders.VOICE_MODE_HYBRID;
    public static final String MODE_REALTIME_WS = DshGoProviders.VOICE_MODE_REALTIME_WS;

    public static final int SAMPLE_RATE_IN = 24000;
    public static final int SAMPLE_RATE_OUT = 24000;
    public static final int FRAME_BYTES_24K = 960; // 20ms @ 24kHz mono PCM16
    private static final int FALLBACK_RATE_16K = 16000;
    private static final int FRAME_BYTES_16K = 640; // 20ms @ 16kHz mono PCM16

    private static final float BARGE_IN_RMS_THRESHOLD = 0.12f;
    private static final int BARGE_IN_FRAMES = 5;
    private static final long ECHO_TAIL_GUARD_MS = 850L;
    private static final int ECHO_BARGE_STREAK_FRAMES = 10;
    private static final long STANDBY_BACKOFF_MIN_MS = 400L;
    private static final long STANDBY_BACKOFF_MAX_MS = 2000L;
    private static final long STANDBY_RESUME_DELAY_MS = 400L;
    private static final long IDLE_WATCHDOG_TICK_MS = 5000L;
    private static final long AUTO_END_SAFETY_MS = 4500L;
    private static final long AUTO_END_DRAIN_MS = 450L;
    private static final long POST_TOOL_FLUSH_DELAY_MS = 120L;
    private static final long POST_TOOL_WATCHDOG_MS = 6000L;
    private static final long LONG_TOOL_FEEDBACK_MS = 2500L;
    private static final long WAKE_DEDUP_WINDOW_MS = 1400L;
    private static final long VAD_WAKE_COOLDOWN_MS = 2400L;

    /**
     * Event-driven post-tool {@code response.create} state machine (Wave 9 Module A).
     * Guarantees 100% proactive voice reporting even when model transition speech outlasts
     * fast tool completion (>2s) — never clears pending state on a busy reject and never
     * double-sends {@code response.create}.
     */
    public static final class PostToolReportGate {
        private final AtomicInteger activeTools = new AtomicInteger(0);
        private final AtomicBoolean pendingReady = new AtomicBoolean(false);
        private final AtomicInteger watchdogRetries = new AtomicInteger(0);
        private int turnEpoch = 0;
        private boolean userSpeaking = false;

        /** Registers an active tool call and returns the current turn epoch to guard against barge-in. */
        public synchronized int onToolStarted() {
            activeTools.incrementAndGet();
            return turnEpoch;
        }

        /** Backwards-compatible overload for current epoch; returns true when all tools finished and report is armed. */
        public synchronized boolean onToolFinished(boolean outputSubmitted) {
            return onToolFinished(turnEpoch, outputSubmitted);
        }

        /**
         * Completes a tool started at {@code startedEpoch}. If the user barged in mid-tool
         * ({@code startedEpoch != turnEpoch}), avoids arming a stale post-tool {@code response.create}.
         */
        public synchronized boolean onToolFinished(int startedEpoch, boolean outputSubmitted) {
            int remaining = activeTools.decrementAndGet();
            if (remaining < 0) {
                activeTools.set(0);
                remaining = 0;
            }
            if (outputSubmitted && startedEpoch == turnEpoch) {
                pendingReady.set(true);
            }
            if (remaining == 0 && pendingReady.get()) {
                watchdogRetries.set(0);
                return true;
            }
            return false;
        }

        /** Called on server_vad speech_started: advances turn epoch, marks user speaking, cancels stale pending flush. */
        public synchronized void onSpeechStarted() {
            turnEpoch++;
            userSpeaking = true;
            pendingReady.set(false);
            watchdogRetries.set(0);
        }

        /** Called on server_vad speech_stopped: clears userSpeaking flag. */
        public synchronized void onSpeechStopped() {
            userSpeaking = false;
        }

        public synchronized boolean isUserSpeaking() {
            return userSpeaking;
        }

        public synchronized int getTurnEpoch() {
            return turnEpoch;
        }

        public int activeToolCount() {
            return activeTools.get();
        }

        public boolean isPendingReady() {
            return pendingReady.get();
        }

        public synchronized boolean isReadyToFlush() {
            return activeTools.get() == 0 && pendingReady.get() && !userSpeaking;
        }

        /**
         * Attempts to flush a single {@code response.create} when idle.
         * Never clears {@code pendingReady} if transition speech is still playing, the user is
         * currently speaking, or the server still has an active response.
         */
        public synchronized boolean tryFlush(DshGoRealtimeClient client, boolean speaking) {
            if (client == null || !client.isConnected()) return false;
            if (activeTools.get() > 0 || !pendingReady.get() || userSpeaking) return false;
            if (speaking || client.hasActiveResponse()) return false;
            if (client.sendResponseCreateIfIdle()) {
                pendingReady.set(false);
                watchdogRetries.set(0);
                return true;
            }
            return false;
        }

        /**
         * 6s watchdog recovery: resets wedged {@code responseInProgress} once (e.g. lost packet)
         * and retries sending a single {@code response.create}.
         */
        public synchronized boolean tryWatchdogRecover(DshGoRealtimeClient client) {
            if (client == null || !client.isConnected()) return false;
            if (activeTools.get() > 0 || !pendingReady.get() || userSpeaking) return false;
            if (watchdogRetries.getAndIncrement() >= 1) return false;
            client.forceResetResponseIdle();
            if (client.sendResponseCreateIfIdle()) {
                pendingReady.set(false);
                return true;
            }
            return false;
        }

        public synchronized void reset() {
            activeTools.set(0);
            pendingReady.set(false);
            watchdogRetries.set(0);
            turnEpoch++;
            userSpeaking = false;
        }

        public synchronized void clearPendingOnly() {
            pendingReady.set(false);
            watchdogRetries.set(0);
        }
    }

    public interface Listener {
        void onStateChanged(String state);
        void onMicRms(float rms);
        void onTtsRms(float rms);
        void onPartialTranscript(String text);
        void onFinalTranscript(String text);
        void onAssistantAudioDelta(byte[] pcm16, int len);
        void onAssistantTranscriptDelta(String text);
        void onBargeIn();
        void onError(String msg);
    }

    public interface WakeListener {
        void onWakeTriggered(String wakeWord, String remainderCommand, boolean noWakeQuick);
        void onStandbyStateChanged(boolean standbyActive, String statusText);
    }

    public interface RealtimeEventListener {
        void onRealtimeSessionState(boolean active, String label, int elapsedSec);
        void onRealtimeUserTranscript(String text);
        void onRealtimeThinkingDelta(String delta);
        void onRealtimeToolEvent(String toolName, boolean done, String summary);
        void onRealtimeFallbackToLocal(String reason);
        void onRealtimeResponseDone(String responseId, String status);
    }

    private final Context appCtx;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final DshGoLocalReflex reflex = new DshGoLocalReflex();
    private final DshGoSpeechChunker chunker = new DshGoSpeechChunker();

    private volatile Listener listener;
    private volatile WakeListener wakeListener;
    private volatile RealtimeEventListener realtimeEventListener;
    private volatile DshGoSafetyGate.ApprovalHandler approvalHandler;

    private volatile String voiceMode = MODE_AUTO;
    private volatile String wakeWordsCsv = DshGoWakeWordMatcher.DEFAULT_WAKE_WORD;
    private volatile boolean wakeEnabled = true;
    private volatile int continuousDialogSec = DshGoWakeWordMatcher.DEFAULT_CONTINUOUS_SEC;
    private volatile boolean allowNoWakeQuick = true;
    private volatile long continuousUntilMs = 0L;
    private volatile boolean strictEchoGuard = true;

    private final AtomicBoolean released = new AtomicBoolean(false);
    private final AtomicBoolean listening = new AtomicBoolean(false);
    private final AtomicBoolean speaking = new AtomicBoolean(false);
    private final AtomicBoolean realtimeSessionActive = new AtomicBoolean(false);
    private final AtomicBoolean wakeStandbyActive = new AtomicBoolean(false);
    private final AtomicBoolean standbyUnavailableNotified = new AtomicBoolean(false);
    private final AtomicInteger sessionGen = new AtomicInteger(0);
    private final AtomicInteger ttsSeq = new AtomicInteger(0);
    private final PostToolReportGate postToolGate = new PostToolReportGate();
    private volatile int postToolTargetGen = -1;
    private final AtomicBoolean pendingAutoEndSession = new AtomicBoolean(false);
    private final AtomicBoolean autoEndDrainArmed = new AtomicBoolean(false);
    private final AtomicInteger vadWakeGen = new AtomicInteger(0);
    private volatile String pendingAutoEndReason = "已退下，回到待命";

    private volatile long realtimeStartMs = 0L;
    private volatile long lastActivityMs = 0L;
    private volatile long lastPlaybackWriteMs = 0L;
    private volatile float lastSpeakerRms = 0f;
    private volatile int activeIdleTimeoutSec = 60;
    private volatile CountDownLatch audioDoneLatch;
    private volatile CountDownLatch responseDoneLatch;
    private volatile int activeCaptureRate = SAMPLE_RATE_IN;
    private volatile String lastWakeKey = "";
    private volatile long lastWakeAtMs = 0L;
    private volatile String lastAssistantSpoken = "";
    private volatile long lastAssistantSpokenAtMs = 0L;
    private volatile String activeRealtimeUserTurn = "";
    private volatile String standbyStatusDetail = "";

    private long standbyBackoffMs = STANDBY_BACKOFF_MIN_MS;
    private SpeechRecognizer standbyRecognizer;
    private AudioRecord vadWakeRecord;
    private NoiseSuppressor vadWakeNs;
    private Thread vadWakeThread;
    private final ExecutorService asrProbeExec = Executors.newSingleThreadExecutor();
    private boolean standbyPausedForTts;
    private final Runnable standbyRestartTask = new Runnable() {
        @Override public void run() { startStandbyRecognizerNow(); }
    };
    private final Runnable idleWatchdogTask = new Runnable() {
        @Override public void run() { onIdleWatchdogTick(); }
    };
    private final Runnable postToolFlushTask = new Runnable() {
        @Override public void run() {
            final DshGoRealtimeClient c = rtClient;
            final int gen = postToolTargetGen;
            if (c == null || released.get() || pendingAutoEndSession.get()) return;
            if (!realtimeSessionActive.get() || sessionGen.get() != gen) return;
            tryFlushPostToolResponseAsync(c, gen, false);
        }
    };
    private final Runnable postToolWatchdogTask = new Runnable() {
        @Override public void run() {
            final DshGoRealtimeClient c = rtClient;
            final int gen = postToolTargetGen;
            if (c == null || released.get() || pendingAutoEndSession.get()) return;
            if (!realtimeSessionActive.get() || sessionGen.get() != gen) return;
            if (!postToolGate.isReadyToFlush()) return;
            tryFlushPostToolResponseAsync(c, gen, true);
        }
    };
    private final Runnable autoEndSessionTask = new Runnable() {
        @Override public void run() {
            if (!released.get() && (realtimeSessionActive.get() || rtClient != null)) {
                stopRealtimeSession(pendingAutoEndReason);
            } else {
                pendingAutoEndSession.set(false);
                autoEndDrainArmed.set(false);
            }
        }
    };

    private AudioRecord audioRecord;
    private AcousticEchoCanceler aec;
    private NoiseSuppressor ns;
    private Thread captureThread;
    private AudioTrack audioTrack;
    private SpeechRecognizer speechRecognizer;
    private TextToSpeech tts;
    private boolean ttsReady;
    private DshGoRealtimeClient rtClient;

    public DshGoVoiceEngine(Context ctx, Listener listener) {
        this.appCtx = ctx != null ? ctx.getApplicationContext() : null;
        this.listener = listener;
        if (this.appCtx != null) {
            try {
                this.strictEchoGuard = DshGoProviders.loadConfig(this.appCtx).realtimeEchoGuard;
            } catch (Throwable ignored) { }
        }
        initTts();
    }

    public static String normalizeVoiceMode(String mode) {
        return DshGoProviders.normalizeVoiceMode(mode);
    }

    public void setStrictEchoGuard(boolean strict) {
        this.strictEchoGuard = strict;
    }

    public boolean isStrictEchoGuard() {
        return strictEchoGuard;
    }

    public String getStandbyStatusDetail() {
        return standbyStatusDetail;
    }

    /**
     * Pure JVM-testable adaptive cabin echo gate for full-duplex car audio (default non-strict threshold).
     */
    public static boolean shouldGateEchoFrame(boolean playbackActive, float micRms,
                                              float speakerRms, int loudStreakFrames) {
        return shouldGateEchoFrame(playbackActive, false, micRms, speakerRms, loudStreakFrames);
    }

    /**
     * Pure JVM-testable car cabin echo gate:
     * - When {@code strictGuard == true} (default for 12-speaker BYD Dynaudio cabins), ALL frames
     *   captured during assistant playback + 850ms drain tail are replaced with digital silence so
     *   StepAudio 3 never hears its own voice as a new command.
     * - When {@code strictGuard == false}, allows sustained loud human barge-in above an adaptive floor.
     */
    public static boolean shouldGateEchoFrame(boolean playbackActive, boolean strictGuard,
                                              float micRms, float speakerRms, int loudStreakFrames) {
        if (!playbackActive) return false;
        if (strictGuard) return true;
        float adaptiveFloor = Math.max(0.24f, Math.min(0.65f, speakerRms * 1.85f));
        return !(micRms >= adaptiveFloor && loudStreakFrames >= ECHO_BARGE_STREAK_FRAMES);
    }

    /**
     * Secondary text-level self-echo filter: returns true if an input transcript closely echoes what
     * the assistant just spoke within the past 4.5 seconds.
     */
    public static boolean isLikelySelfEchoTranscript(String heard, String lastAssistantSpoken, long ageMs) {
        if (heard == null || lastAssistantSpoken == null || ageMs < 0L || ageMs > 4500L) return false;
        String h = normalizeEchoCompare(heard);
        String a = normalizeEchoCompare(lastAssistantSpoken);
        if (h.length() < 4 || a.length() < 4) return false;
        return a.contains(h) || (h.length() >= 8 && h.contains(a));
    }

    private static String normalizeEchoCompare(String s) {
        if (s == null) return "";
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (Character.isLetterOrDigit(ch) || (ch >= '\u4E00' && ch <= '\u9FFF')) {
                sb.append(Character.toLowerCase(ch));
            }
        }
        return sb.toString();
    }

    /**
     * Clamps server_vad silence duration for moving car cabins (>= 600ms) so natural mid-sentence
     * pauses ("把空调…调到22度") are never split into two competing responses.
     */
    public static int effectiveVadSilenceMs(int configuredMs) {
        return Math.max(600, Math.min(3000, configuredMs));
    }

    /** Linear interpolation upsampler from 16kHz mono PCM16LE to 24kHz mono PCM16LE. */
    public static byte[] resample16kTo24k(byte[] pcm16k, int len) {
        if (pcm16k == null || len < 2) return new byte[0];
        int usableLen = Math.min(len, pcm16k.length);
        int inSamples = usableLen / 2;
        if (inSamples <= 0) return new byte[0];
        int outSamples = (inSamples * 3) / 2;
        byte[] out = new byte[outSamples * 2];
        for (int i = 0; i < outSamples; i++) {
            double srcPos = (i * 2.0) / 3.0;
            int idx0 = (int) srcPos;
            if (idx0 >= inSamples) idx0 = inSamples - 1;
            int idx1 = Math.min(inSamples - 1, idx0 + 1);
            double frac = srcPos - idx0;
            int s0 = readSample16LE(pcm16k, idx0);
            int s1 = readSample16LE(pcm16k, idx1);
            int interp = (int) Math.round(s0 + (s1 - s0) * frac);
            if (interp > 32767) interp = 32767;
            else if (interp < -32768) interp = -32768;
            out[i * 2] = (byte) (interp & 0xFF);
            out[i * 2 + 1] = (byte) ((interp >> 8) & 0xFF);
        }
        return out;
    }

    private static int readSample16LE(byte[] pcm, int sampleIdx) {
        int lo = pcm[sampleIdx * 2] & 0xFF;
        int hi = pcm[sampleIdx * 2 + 1];
        return (short) ((hi << 8) | lo);
    }

    public DshGoLocalReflex getReflex() { return reflex; }
    public DshGoSpeechChunker getChunker() { return chunker; }
    public void setListener(Listener l) { this.listener = l; }
    public void setWakeListener(WakeListener l) { this.wakeListener = l; }
    public void setRealtimeEventListener(RealtimeEventListener l) { this.realtimeEventListener = l; }
    public void setApprovalHandler(DshGoSafetyGate.ApprovalHandler h) { this.approvalHandler = h; }

    public void setWakeConfig(String wakeWordsCsv, boolean enabled, int continuousDialogSec, boolean allowNoWakeQuick) {
        this.wakeWordsCsv = DshGoWakeWordMatcher.normalizeWakeWordCsvString(wakeWordsCsv);
        this.wakeEnabled = enabled;
        this.continuousDialogSec = Math.max(0, Math.min(120, continuousDialogSec));
        this.allowNoWakeQuick = allowNoWakeQuick;
        if (!enabled && wakeStandbyActive.get()) {
            stopWakeStandby();
        }
    }

    public void setVoiceMode(String mode) {
        this.voiceMode = normalizeVoiceMode(mode);
    }

    public String getVoiceMode() { return voiceMode; }
    public boolean isListening() { return listening.get(); }
    public boolean isSpeaking() { return speaking.get(); }
    public boolean isRealtimeSessionActive() { return realtimeSessionActive.get(); }
    public boolean isWakeStandbyActive() { return wakeStandbyActive.get(); }
    public boolean isContinuousWindowActive() { return System.currentTimeMillis() < continuousUntilMs; }

    public boolean simulateWakePhrase(String phrase) {
        if (!wakeEnabled || released.get()) return false;
        DshGoWakeWordMatcher.MatchResult mr =
                DshGoWakeWordMatcher.match(phrase, wakeWordsCsv, allowNoWakeQuick);
        if (!mr.matched) {
            if (isContinuousWindowActive() && phrase != null && phrase.trim().length() > 0) {
                openContinuousWindow();
                emitWakeTriggeredDedup("", phrase.trim(), false);
                return true;
            }
            return false;
        }
        openContinuousWindow();
        emitWakeTriggeredDedup(mr.matchedWakeWord, mr.remainderCommand, mr.noWakeQuickCommand);
        return true;
    }

    public void startWakeStandby() {
        if (released.get()) return;
        if (!wakeEnabled) {
            standbyStatusDetail = "语音唤醒已关闭";
            emitStandby(false, standbyStatusDetail);
            return;
        }
        if (appCtx == null) return;
        wakeStandbyActive.set(true);
        standbyUnavailableNotified.set(false);
        standbyBackoffMs = STANDBY_BACKOFF_MIN_MS;
        main.post(new Runnable() {
            @Override public void run() {
                if (released.get() || !wakeStandbyActive.get() || realtimeSessionActive.get() || listening.get()) return;
                boolean sysAsr = false;
                try {
                    sysAsr = SpeechRecognizer.isRecognitionAvailable(appCtx);
                } catch (Throwable ignored) { }
                if (sysAsr) {
                    standbyStatusDetail = "系统语音唤醒待命：" + wakeWordsCsv;
                    emitStandby(true, standbyStatusDetail);
                    startStandbyRecognizerNow();
                    return;
                }
                // BYD DiLink 4.0 China ROM typically has no Android SpeechRecognizer (no GMS).
                // Fall back to zero-idle-cost 16kHz local PCM VAD + StepAudio 2.5 ASR short-clip wake!
                DshGoProviders.Config cfg = DshGoProviders.loadConfig(appCtx);
                if (DshGoProviders.hasCloudAsrConfig(cfg)) {
                    standbyStatusDetail = "DiLink VAD+ASR 唤醒待命：" + wakeWordsCsv;
                    emitStandby(true, standbyStatusDetail);
                    startVadWakeStandbyNow();
                    return;
                }
                wakeStandbyActive.set(false);
                standbyStatusDetail = "DiLink 无系统语音服务（配置阶跃 Key 可启用「" + wakeWordsCsv + "」语音唤醒）";
                if (standbyUnavailableNotified.compareAndSet(false, true)) {
                    emitStandby(false, standbyStatusDetail);
                }
            }
        });
    }

    public void stopWakeStandby() {
        wakeStandbyActive.set(false);
        standbyPausedForTts = false;
        main.removeCallbacks(standbyRestartTask);
        stopVadWakeStandbyNow();
        main.post(new Runnable() {
            @Override public void run() { stopStandbyRecognizerNow(); }
        });
        standbyStatusDetail = "唤醒待命已停止";
        emitStandby(false, standbyStatusDetail);
    }

    public void startListening() {
        if (released.get()) return;
        if (!listening.compareAndSet(false, true)) return;
        final int gen = sessionGen.incrementAndGet();
        pendingAutoEndSession.set(false);
        autoEndDrainArmed.set(false);
        main.removeCallbacks(autoEndSessionTask);
        main.removeCallbacks(standbyRestartTask);
        stopVadWakeStandbyNow();
        main.post(new Runnable() {
            @Override public void run() { stopStandbyRecognizerNow(); }
        });
        // Ensure local Android TTS never speaks simultaneously with a new listening/realtime turn.
        chunker.reset();
        if (tts != null) {
            try { tts.stop(); } catch (Throwable ignored) { }
        }
        speaking.set(false);
        emitState("listening");

        String mode = normalizeVoiceMode(voiceMode);
        if (MODE_HYBRID.equals(mode)) {
            startHybridRecognizer();
        } else {
            startRealtimeSession(MODE_AUTO.equals(mode), gen);
        }
    }

    public void stopListening() {
        if (!listening.compareAndSet(true, false)) return;
        sessionGen.incrementAndGet();
        if (realtimeSessionActive.get() || rtClient != null) {
            stopRealtimeSession("已结束实时语音通话");
            return;
        }
        stopMicCapture();
        stopHybridRecognizer();
        emitState(speaking.get() ? "speaking" : "idle");
        scheduleStandbyResumeIfNeeded();
    }

    public void stopRealtimeSession(String reason) {
        sessionGen.incrementAndGet();
        boolean wasActive = realtimeSessionActive.getAndSet(false);
        listening.set(false);
        speaking.set(false);
        lastPlaybackWriteMs = 0L;
        lastSpeakerRms = 0f;
        activeRealtimeUserTurn = "";
        continuousUntilMs = 0L;
        postToolGate.reset();
        postToolTargetGen = -1;
        pendingAutoEndSession.set(false);
        autoEndDrainArmed.set(false);
        main.removeCallbacks(postToolFlushTask);
        main.removeCallbacks(postToolWatchdogTask);
        main.removeCallbacks(autoEndSessionTask);
        main.removeCallbacks(idleWatchdogTask);
        releaseLatches();
        stopMicCapture();
        DshGoRealtimeClient c = rtClient;
        rtClient = null;
        if (c != null) {
            try { c.close(); } catch (Throwable ignored) { }
        }
        if (audioTrack != null) {
            try { audioTrack.pause(); audioTrack.flush(); } catch (Throwable ignored) { }
        }
        emitTtsRms(0f);
        emitState("idle");
        if (wasActive) {
            emitRealtimeState(false, (reason != null && reason.length() > 0) ? reason : "实时语音已挂断", 0);
            if (appCtx != null) {
                DshGoBalanceClient.refreshAsync(appCtx, false, DshGoBalanceClient.POST_VOICE_CACHE_TTL_MS);
            }
        }
        scheduleStandbyResumeIfNeeded();
    }

    /**
     * Gracefully dismisses an active realtime voice session:
     * 1) Immediately stops 24kHz microphone capture so cabin noise/token spend stops at once.
     * 2) Clears the continuous-dialog window so standby does not immediately re-wake.
     * 3) Allows any brief farewell reply to finish draining (~450ms after onAudioDone/onResponseDone),
     *    with a hard 4.5s safety ceiling guaranteeing clean return to wake standby.
     */
    public void scheduleGracefulEndSession(String reason) {
        continuousUntilMs = 0L;
        if (!realtimeSessionActive.get() && rtClient == null) {
            interruptSpeech();
            return;
        }
        pendingAutoEndReason = (reason != null && reason.length() > 0) ? reason : "已退下，回到待命";
        boolean newlyArmed = pendingAutoEndSession.compareAndSet(false, true);
        postToolGate.clearPendingOnly();
        main.removeCallbacks(postToolFlushTask);
        main.removeCallbacks(postToolWatchdogTask);
        stopMicCapture();
        if (newlyArmed) {
            autoEndDrainArmed.set(false);
            main.removeCallbacks(autoEndSessionTask);
            main.postDelayed(autoEndSessionTask, AUTO_END_SAFETY_MS);
        }
    }

    private void maybeArmFastAutoEndDrain() {
        if (pendingAutoEndSession.get()
                && postToolGate.activeToolCount() == 0
                && !postToolGate.isPendingReady()
                && autoEndDrainArmed.compareAndSet(false, true)) {
            main.removeCallbacks(autoEndSessionTask);
            main.postDelayed(autoEndSessionTask, AUTO_END_DRAIN_MS);
        }
    }

    public boolean sendRealtimeTextTurn(String text) {
        DshGoRealtimeClient c = rtClient;
        if (c == null || !c.isConnected() || !realtimeSessionActive.get()) return false;
        touchActivity();
        if (text != null && text.trim().length() > 0) {
            activeRealtimeUserTurn = text.trim();
        }
        if (audioTrack != null && speaking.get()) {
            try {
                audioTrack.pause();
                audioTrack.flush();
                audioTrack.play();
            } catch (Throwable ignored) { }
        }
        speaking.set(false);
        lastPlaybackWriteMs = 0L;
        return c.sendUserTextMessage(text);
    }

    public void speakStreamingDelta(String delta) {
        // Never layer local Android TTS on top of an active full-duplex StepAudio 3 Realtime call.
        if (released.get() || realtimeSessionActive.get()) return;
        List<String> clauses = chunker.pushDelta(delta);
        for (String c : clauses) {
            speakClause(c);
        }
    }

    public void flushSpeech() {
        if (released.get() || realtimeSessionActive.get()) {
            chunker.reset();
            return;
        }
        List<String> clauses = chunker.flush();
        for (String c : clauses) {
            speakClause(c);
        }
    }

    public void interruptSpeech() {
        chunker.reset();
        releaseLatches();
        boolean wasSpeaking = speaking.getAndSet(false);
        lastPlaybackWriteMs = 0L;
        lastSpeakerRms = 0f;
        if (tts != null) {
            try { tts.stop(); } catch (Throwable ignored) { }
        }
        DshGoRealtimeClient c = rtClient;
        if (c != null && c.isConnected() && c.hasActiveResponse()) {
            c.cancelResponse();
        }
        if (audioTrack != null) {
            try {
                audioTrack.pause();
                audioTrack.flush();
                audioTrack.play();
            } catch (Throwable ignored) { }
        }
        if (wasSpeaking) {
            emitTtsRms(0f);
            emitState(listening.get() ? "listening" : "idle");
            scheduleStandbyResumeIfNeeded();
        }
    }

    public void release() {
        released.set(true);
        sessionGen.incrementAndGet();
        listening.set(false);
        speaking.set(false);
        realtimeSessionActive.set(false);
        wakeStandbyActive.set(false);
        standbyPausedForTts = false;
        continuousUntilMs = 0L;
        postToolGate.reset();
        postToolTargetGen = -1;
        pendingAutoEndSession.set(false);
        autoEndDrainArmed.set(false);
        main.removeCallbacks(postToolFlushTask);
        main.removeCallbacks(postToolWatchdogTask);
        main.removeCallbacks(autoEndSessionTask);
        main.removeCallbacks(standbyRestartTask);
        main.removeCallbacks(idleWatchdogTask);
        releaseLatches();
        stopMicCapture();
        stopVadWakeStandbyNow();
        stopHybridRecognizer();
        main.post(new Runnable() {
            @Override public void run() { stopStandbyRecognizerNow(); }
        });
        try { asrProbeExec.shutdownNow(); } catch (Throwable ignored) { }
        DshGoRealtimeClient c = rtClient;
        rtClient = null;
        if (c != null) {
            try { c.close(); } catch (Throwable ignored) { }
        }
        if (audioTrack != null) {
            try { audioTrack.stop(); audioTrack.release(); } catch (Throwable ignored) { }
            audioTrack = null;
        }
        if (tts != null) {
            try { tts.stop(); tts.shutdown(); } catch (Throwable ignored) { }
            tts = null;
            ttsReady = false;
        }
    }

    private void touchActivity() {
        lastActivityMs = System.currentTimeMillis();
    }

    private void releaseLatches() {
        CountDownLatch al = audioDoneLatch;
        if (al != null) {
            al.countDown();
            audioDoneLatch = null;
        }
        CountDownLatch rl = responseDoneLatch;
        if (rl != null) {
            rl.countDown();
            responseDoneLatch = null;
        }
    }

    private void releaseAudioDoneLatch() {
        CountDownLatch l = audioDoneLatch;
        if (l != null) {
            l.countDown();
            audioDoneLatch = null;
        }
    }

    private void releaseResponseDoneLatch() {
        CountDownLatch l = responseDoneLatch;
        if (l != null) {
            l.countDown();
            responseDoneLatch = null;
        }
    }

    private void onIdleWatchdogTick() {
        if (released.get() || !realtimeSessionActive.get() || pendingAutoEndSession.get()) return;
        long now = System.currentTimeMillis();
        int elapsed = (int) Math.max(0L, (now - realtimeStartMs) / 1000L);
        long idleMs = Math.max(0L, now - lastActivityMs);
        int idleLimit = activeIdleTimeoutSec;
        if (idleLimit > 0 && !speaking.get()
                && postToolGate.activeToolCount() == 0 && !postToolGate.isPendingReady()
                && idleMs >= idleLimit * 1000L) {
            stopRealtimeSession("实时语音空闲超时，已自动挂断回待命");
            return;
        }
        emitRealtimeState(true, "StepAudio 3 实时通话中", elapsed);
        main.postDelayed(idleWatchdogTask, IDLE_WATCHDOG_TICK_MS);
    }

    private void openContinuousWindow() {
        if (continuousDialogSec > 0) {
            continuousUntilMs = System.currentTimeMillis() + (continuousDialogSec * 1000L);
        } else {
            continuousUntilMs = 0L;
        }
    }

    private void pauseStandbyForTts() {
        if (!wakeStandbyActive.get()) return;
        standbyPausedForTts = true;
        main.removeCallbacks(standbyRestartTask);
        stopVadWakeStandbyNow();
        main.post(new Runnable() {
            @Override public void run() { stopStandbyRecognizerNow(); }
        });
    }

    private void scheduleStandbyResumeIfNeeded() {
        if (released.get() || listening.get() || speaking.get() || realtimeSessionActive.get()) return;
        if (!wakeEnabled) return;
        if (!wakeStandbyActive.get()) {
            // Re-arm standby automatically after realtime voice closes (e.g. if key was added later).
            wakeStandbyActive.set(true);
        }
        standbyPausedForTts = false;
        main.removeCallbacks(standbyRestartTask);
        main.postDelayed(standbyRestartTask, STANDBY_RESUME_DELAY_MS);
    }

    private void startStandbyRecognizerNow() {
        if (released.get() || !wakeStandbyActive.get() || listening.get() || speaking.get()
                || realtimeSessionActive.get() || standbyPausedForTts || appCtx == null) {
            return;
        }
        try {
            if (!SpeechRecognizer.isRecognitionAvailable(appCtx)) {
                DshGoProviders.Config cfg = DshGoProviders.loadConfig(appCtx);
                if (DshGoProviders.hasCloudAsrConfig(cfg)) {
                    standbyStatusDetail = "DiLink VAD+ASR 唤醒待命：" + wakeWordsCsv;
                    emitStandby(true, standbyStatusDetail);
                    startVadWakeStandbyNow();
                    return;
                }
                wakeStandbyActive.set(false);
                standbyStatusDetail = "DiLink 无系统语音服务（配置阶跃 Key 可启用「" + wakeWordsCsv + "」语音唤醒）";
                if (standbyUnavailableNotified.compareAndSet(false, true)) {
                    emitStandby(false, standbyStatusDetail);
                }
                return;
            }
            stopVadWakeStandbyNow();
            stopStandbyRecognizerNow();
            standbyRecognizer = SpeechRecognizer.createSpeechRecognizer(appCtx);
            standbyRecognizer.setRecognitionListener(new RecognitionListener() {
                @Override public void onReadyForSpeech(Bundle params) { }
                @Override public void onBeginningOfSpeech() { }
                @Override public void onRmsChanged(float rmsdB) { }
                @Override public void onBufferReceived(byte[] buffer) { }
                @Override public void onEndOfSpeech() { }
                @Override public void onError(int error) {
                    stopStandbyRecognizerNow();
                    if (released.get() || !wakeStandbyActive.get() || listening.get() || speaking.get()
                            || realtimeSessionActive.get() || standbyPausedForTts) return;
                    long delay = standbyBackoffMs;
                    standbyBackoffMs = Math.min(STANDBY_BACKOFF_MAX_MS, standbyBackoffMs * 2L);
                    main.removeCallbacks(standbyRestartTask);
                    main.postDelayed(standbyRestartTask, delay);
                }
                @Override public void onResults(Bundle results) {
                    stopStandbyRecognizerNow();
                    // Guard against race where realtime/active listening already started while standby was delivering.
                    if (released.get() || !wakeStandbyActive.get() || listening.get()
                            || speaking.get() || realtimeSessionActive.get() || standbyPausedForTts) {
                        return;
                    }
                    standbyBackoffMs = STANDBY_BACKOFF_MIN_MS;
                    ArrayList<String> list = results != null
                            ? results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION) : null;
                    if (list != null && !list.isEmpty()) {
                        handleStandbyTranscript(list.get(0), false);
                    }
                    scheduleStandbyResumeIfNeeded();
                }
                @Override public void onPartialResults(Bundle partialResults) {
                    if (released.get() || !wakeStandbyActive.get() || listening.get()
                            || speaking.get() || realtimeSessionActive.get() || standbyPausedForTts) {
                        return;
                    }
                    ArrayList<String> list = partialResults != null
                            ? partialResults.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION) : null;
                    if (list != null && !list.isEmpty()) {
                        String partial = list.get(0);
                        DshGoWakeWordMatcher.MatchResult mr =
                                DshGoWakeWordMatcher.match(partial, wakeWordsCsv, false);
                        if (mr.matched && mr.remainderCommand.length() == 0) {
                            stopStandbyRecognizerNow();
                            standbyBackoffMs = STANDBY_BACKOFF_MIN_MS;
                            openContinuousWindow();
                            emitWakeTriggeredDedup(mr.matchedWakeWord, "", false);
                        }
                    }
                }
                @Override public void onEvent(int eventType, Bundle params) { }
            });
            Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
            intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
            intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "zh-CN");
            intent.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
            standbyRecognizer.startListening(intent);
        } catch (Throwable t) {
            stopStandbyRecognizerNow();
            if (!released.get() && wakeStandbyActive.get() && !listening.get() && !speaking.get()
                    && !realtimeSessionActive.get() && !standbyPausedForTts) {
                long delay = standbyBackoffMs;
                standbyBackoffMs = Math.min(STANDBY_BACKOFF_MAX_MS, standbyBackoffMs * 2L);
                main.removeCallbacks(standbyRestartTask);
                main.postDelayed(standbyRestartTask, delay);
            }
        }
    }

    private void handleStandbyTranscript(String heard, boolean fromVadAsr) {
        if (heard == null || heard.trim().length() == 0) return;
        DshGoWakeWordMatcher.MatchResult mr =
                DshGoWakeWordMatcher.match(heard, wakeWordsCsv, allowNoWakeQuick);
        if (mr.matched) {
            if (fromVadAsr) stopVadWakeStandbyNow();
            openContinuousWindow();
            emitWakeTriggeredDedup(mr.matchedWakeWord, mr.remainderCommand, mr.noWakeQuickCommand);
        } else if (isContinuousWindowActive()) {
            if (DshGoLocalReflex.matchesEndSession(heard)) {
                continuousUntilMs = 0L;
                return;
            }
            if (fromVadAsr) stopVadWakeStandbyNow();
            openContinuousWindow();
            emitWakeTriggeredDedup("", heard.trim(), false);
        }
    }

    /**
     * Zero-GMS BYD DiLink 4.0 wake standby:
     * Continuously monitors 16kHz PCM energy locally (0 network cost in silence/driving noise),
     * and uploads only short speech clips (0.55s..2.8s) to StepAudio 2.5 ASR with wake-word hotwords.
     */
    private void startVadWakeStandbyNow() {
        if (appCtx == null || released.get() || !wakeStandbyActive.get()
                || listening.get() || speaking.get() || realtimeSessionActive.get() || standbyPausedForTts) {
            return;
        }
        stopVadWakeStandbyNow();
        final int myVadGen = vadWakeGen.incrementAndGet();
        final DshGoProviders.Config cfg = DshGoProviders.loadConfig(appCtx);
        if (!DshGoProviders.hasCloudAsrConfig(cfg)) return;

        int minBuf = AudioRecord.getMinBufferSize(
                FALLBACK_RATE_16K, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        if (minBuf <= 0) {
            standbyStatusDetail = "麦克风 16kHz 不可用，请检查录音权限";
            emitStandby(false, standbyStatusDetail);
            return;
        }
        AudioRecord ar = null;
        try {
            int bufSize = Math.max(minBuf, FRAME_BYTES_16K * 6);
            ar = new AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION,
                    FALLBACK_RATE_16K, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, bufSize);
            if (ar.getState() != AudioRecord.STATE_INITIALIZED) {
                ar.release();
                ar = new AudioRecord(MediaRecorder.AudioSource.MIC,
                        FALLBACK_RATE_16K, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, bufSize);
            }
            if (ar.getState() != AudioRecord.STATE_INITIALIZED) {
                ar.release();
                standbyStatusDetail = "麦克风初始化失败（请检查录音权限）";
                emitStandby(false, standbyStatusDetail);
                return;
            }
            vadWakeRecord = ar;
            try {
                if (NoiseSuppressor.isAvailable()) {
                    vadWakeNs = NoiseSuppressor.create(ar.getAudioSessionId());
                    if (vadWakeNs != null) vadWakeNs.setEnabled(true);
                }
            } catch (Throwable ignored) { }

            final AudioRecord localAr = ar;
            localAr.startRecording();
            vadWakeThread = new Thread(new Runnable() {
                @Override public void run() {
                    byte[] frame = new byte[FRAME_BYTES_16K];
                    // 15 frames (300ms) circular pre-roll so the first syllable ("你好") is never clipped.
                    final int preRollSlots = 15;
                    byte[][] preRoll = new byte[preRollSlots][FRAME_BYTES_16K];
                    int preRollIdx = 0;
                    int preRollCount = 0;

                    float noiseFloor = 0.022f;
                    int voiceStreak = 0;
                    int silenceStreak = 0;
                    boolean capturing = false;
                    long lastProbeAtMs = 0L;
                    ByteArrayOutputStream utt = new ByteArrayOutputStream(FALLBACK_RATE_16K * 6);

                    while (!released.get() && wakeStandbyActive.get()
                            && !listening.get() && !speaking.get() && !realtimeSessionActive.get()
                            && !standbyPausedForTts
                            && vadWakeGen.get() == myVadGen
                            && vadWakeRecord == localAr) {
                        int n;
                        try {
                            n = localAr.read(frame, 0, frame.length);
                        } catch (Throwable e) {
                            break;
                        }
                        if (n <= 0) continue;
                        float rms = computePcm16Rms(frame, n);
                        float triggerThresh = Math.max(0.048f, Math.min(0.22f, noiseFloor * 2.5f));
                        float holdThresh = triggerThresh * 0.65f;

                        if (!capturing) {
                            // Copy into pre-roll ring.
                            System.arraycopy(frame, 0, preRoll[preRollIdx], 0, Math.min(n, FRAME_BYTES_16K));
                            preRollIdx = (preRollIdx + 1) % preRollSlots;
                            if (preRollCount < preRollSlots) preRollCount++;

                            if (rms >= triggerThresh) {
                                voiceStreak++;
                                if (voiceStreak >= 5) { // 100ms sustained speech
                                    long now = System.currentTimeMillis();
                                    if (now - lastProbeAtMs >= VAD_WAKE_COOLDOWN_MS) {
                                        capturing = true;
                                        silenceStreak = 0;
                                        utt.reset();
                                        int startSlot = (preRollIdx - preRollCount + preRollSlots) % preRollSlots;
                                        for (int k = 0; k < preRollCount; k++) {
                                            utt.write(preRoll[(startSlot + k) % preRollSlots], 0, FRAME_BYTES_16K);
                                        }
                                    }
                                    voiceStreak = 0;
                                }
                            } else {
                                voiceStreak = 0;
                                // Slow adaptive noise floor tracking (cabin road/AC/music baseline).
                                noiseFloor = noiseFloor * 0.97f + Math.min(0.10f, rms) * 0.03f;
                                if (noiseFloor < 0.012f) noiseFloor = 0.012f;
                            }
                        } else {
                            utt.write(frame, 0, n);
                            if (rms < holdThresh) {
                                silenceStreak++;
                            } else {
                                silenceStreak = 0;
                            }
                            int bytesSoFar = utt.size();
                            // End utterance on 480ms silence (24 frames) or max 2.8s (89600 bytes @ 16kHz PCM16).
                            if (silenceStreak >= 24 || bytesSoFar >= (FALLBACK_RATE_16K * 2 * 28 / 10)) {
                                capturing = false;
                                silenceStreak = 0;
                                // Require at least 0.55s (17600 bytes) to ignore cabin knocks/beeps.
                                if (bytesSoFar >= (FALLBACK_RATE_16K * 2 * 55 / 100)) {
                                    lastProbeAtMs = System.currentTimeMillis();
                                    final byte[] pcmCopy = utt.toByteArray();
                                    final String snapWakeCsv = wakeWordsCsv;
                                    try {
                                        asrProbeExec.execute(new Runnable() {
                                            @Override public void run() {
                                                if (released.get() || listening.get() || realtimeSessionActive.get()
                                                        || vadWakeGen.get() != myVadGen) return;
                                                byte[] wav = DshGoProviders.buildWav16kMono(pcmCopy, pcmCopy.length);
                                                DshGoProviders.Config liveCfg = DshGoProviders.loadConfig(appCtx);
                                                String text = DshGoProviders.transcribeAudioWav(liveCfg, wav, snapWakeCsv, 4500);
                                                if (text != null && text.trim().length() > 0
                                                        && !released.get() && !listening.get() && !realtimeSessionActive.get()
                                                        && vadWakeGen.get() == myVadGen) {
                                                    handleStandbyTranscript(text.trim(), true);
                                                }
                                            }
                                        });
                                    } catch (Throwable ignored) { }
                                }
                                utt.reset();
                            }
                        }
                    }
                }
            }, "dshgo-vad-wake");
            vadWakeThread.setDaemon(true);
            vadWakeThread.start();
        } catch (Throwable t) {
            if (ar != null) {
                try { ar.release(); } catch (Throwable ignored) { }
            }
            stopVadWakeStandbyNow();
        }
    }

    private void stopVadWakeStandbyNow() {
        vadWakeGen.incrementAndGet();
        AudioRecord ar = vadWakeRecord;
        vadWakeRecord = null;
        if (ar != null) {
            try { ar.stop(); } catch (Throwable ignored) { }
            try { ar.release(); } catch (Throwable ignored) { }
        }
        if (vadWakeNs != null) {
            try { vadWakeNs.release(); } catch (Throwable ignored) { }
            vadWakeNs = null;
        }
        vadWakeThread = null;
    }

    private void stopStandbyRecognizerNow() {
        if (standbyRecognizer != null) {
            try { standbyRecognizer.stopListening(); } catch (Throwable ignored) { }
            try { standbyRecognizer.destroy(); } catch (Throwable ignored) { }
            standbyRecognizer = null;
        }
    }

    private void initTts() {
        if (appCtx == null || tts != null) return;
        try {
            tts = new TextToSpeech(appCtx, new TextToSpeech.OnInitListener() {
                @Override public void onInit(int status) {
                    if (status == TextToSpeech.SUCCESS && tts != null) {
                        try {
                            tts.setLanguage(Locale.SIMPLIFIED_CHINESE);
                            if (Build.VERSION.SDK_INT >= 21) {
                                VoiceModern.nav(tts);
                            }
                            if (Build.VERSION.SDK_INT >= 15) {
                                tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                                    @Override public void onStart(String utteranceId) {
                                        if (realtimeSessionActive.get()) return;
                                        speaking.set(true);
                                        pauseStandbyForTts();
                                        emitState("speaking");
                                        emitTtsRms(0.45f);
                                    }
                                    @Override public void onDone(String utteranceId) {
                                        if (realtimeSessionActive.get()) return;
                                        speaking.set(false);
                                        emitTtsRms(0f);
                                        emitState(listening.get() ? "listening" : "idle");
                                        scheduleStandbyResumeIfNeeded();
                                    }
                                    @Override public void onError(String utteranceId) {
                                        if (realtimeSessionActive.get()) return;
                                        speaking.set(false);
                                        emitTtsRms(0f);
                                        scheduleStandbyResumeIfNeeded();
                                    }
                                });
                            }
                            ttsReady = true;
                        } catch (Throwable ignored) { }
                    }
                }
            });
        } catch (Throwable ignored) { }
    }

    @SuppressWarnings("deprecation")
    private void speakClause(String clause) {
        if (clause == null || clause.trim().isEmpty()) return;
        if (!ttsReady || tts == null || realtimeSessionActive.get()) return;
        speaking.set(true);
        emitState("speaking");
        String uttId = "dshgo_v_" + ttsSeq.incrementAndGet();
        try {
            if (Build.VERSION.SDK_INT >= 21) {
                tts.speak(clause, TextToSpeech.QUEUE_ADD, null, uttId);
            } else {
                HashMap<String, String> params = new HashMap<String, String>();
                params.put(TextToSpeech.Engine.KEY_PARAM_UTTERANCE_ID, uttId);
                tts.speak(clause, TextToSpeech.QUEUE_ADD, params);
            }
        } catch (Throwable e) {
            emitError(String.valueOf(e.getMessage()));
        }
    }

    private void startMicCapture(final int expectedGen) {
        if (appCtx == null || released.get()) return;
        stopMicCapture();
        int chosenRate = SAMPLE_RATE_IN;
        int minBuf = AudioRecord.getMinBufferSize(
                SAMPLE_RATE_IN, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        if (minBuf <= 0) {
            chosenRate = FALLBACK_RATE_16K;
            minBuf = AudioRecord.getMinBufferSize(
                    FALLBACK_RATE_16K, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
            if (minBuf <= 0) return;
        }
        try {
            int frameBytes = (chosenRate == SAMPLE_RATE_IN) ? FRAME_BYTES_24K : FRAME_BYTES_16K;
            int bufSize = Math.max(minBuf, frameBytes * 4);
            audioRecord = new AudioRecord(
                    MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                    chosenRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, bufSize);
            if (audioRecord.getState() != AudioRecord.STATE_INITIALIZED) {
                audioRecord.release();
                audioRecord = null;
                if (chosenRate == SAMPLE_RATE_IN) {
                    chosenRate = FALLBACK_RATE_16K;
                    int fbMin = AudioRecord.getMinBufferSize(
                            FALLBACK_RATE_16K, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
                    if (fbMin <= 0) return;
                    audioRecord = new AudioRecord(
                            MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                            FALLBACK_RATE_16K, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
                            Math.max(fbMin, FRAME_BYTES_16K * 4));
                    if (audioRecord.getState() != AudioRecord.STATE_INITIALIZED) {
                        audioRecord.release();
                        audioRecord = null;
                        return;
                    }
                } else {
                    return;
                }
            }
            activeCaptureRate = chosenRate;
            int sessionId = audioRecord.getAudioSessionId();
            try {
                if (AcousticEchoCanceler.isAvailable()) {
                    aec = AcousticEchoCanceler.create(sessionId);
                    if (aec != null) aec.setEnabled(true);
                }
            } catch (Throwable ignored) { }
            try {
                if (NoiseSuppressor.isAvailable()) {
                    ns = NoiseSuppressor.create(sessionId);
                    if (ns != null) ns.setEnabled(true);
                }
            } catch (Throwable ignored) { }

            final int readBytes = (activeCaptureRate == SAMPLE_RATE_IN) ? FRAME_BYTES_24K : FRAME_BYTES_16K;
            final byte[] silence24k = new byte[FRAME_BYTES_24K];
            final AudioRecord localRecord = audioRecord;
            localRecord.startRecording();
            captureThread = new Thread(new Runnable() {
                @Override public void run() {
                    byte[] pcm = new byte[readBytes];
                    int bargeFrames = 0;
                    int loudStreak = 0;
                    while (!released.get() && listening.get()
                            && sessionGen.get() == expectedGen
                            && audioRecord == localRecord) {
                        int n;
                        try {
                            n = localRecord.read(pcm, 0, pcm.length);
                        } catch (Throwable e) {
                            break;
                        }
                        if (n <= 0) continue;
                        float rms = computePcm16Rms(pcm, n);
                        emitMicRms(rms);

                        boolean rtOn = realtimeSessionActive.get();
                        if (!rtOn) {
                            // Non-realtime local TTS mode only: allow local RMS barge-in.
                            if (speaking.get()) {
                                if (rms >= BARGE_IN_RMS_THRESHOLD) {
                                    bargeFrames++;
                                    if (bargeFrames >= BARGE_IN_FRAMES) {
                                        bargeFrames = 0;
                                        touchActivity();
                                        interruptSpeech();
                                        emitBargeIn();
                                    }
                                } else {
                                    bargeFrames = 0;
                                }
                            } else {
                                bargeFrames = 0;
                            }
                            continue;
                        }

                        // Realtime mode: NEVER trigger client-side response.cancel from noisy cabin RMS!
                        // Let StepAudio 3 server_vad be the single barge-in authority, and apply an
                        // adaptive echo gate while Dynaudio speakers are playing/draining so the model
                        // never hears its own voice and never spawns duplicate phantom responses.
                        DshGoRealtimeClient c = rtClient;
                        if (c == null || !c.isConnected()) continue;

                        long nowMs = System.currentTimeMillis();
                        boolean playbackActive = speaking.get()
                                || (lastPlaybackWriteMs > 0L && (nowMs - lastPlaybackWriteMs) < ECHO_TAIL_GUARD_MS);
                        boolean strict = strictEchoGuard;
                        if (playbackActive && !strict) {
                            float floor = Math.max(0.24f, Math.min(0.65f, lastSpeakerRms * 1.85f));
                            if (rms >= floor) loudStreak++;
                            else loudStreak = 0;
                        } else {
                            loudStreak = 0;
                        }

                        if (shouldGateEchoFrame(playbackActive, strict, rms, lastSpeakerRms, loudStreak)) {
                            c.appendInputAudio(silence24k, silence24k.length);
                        } else if (activeCaptureRate == FALLBACK_RATE_16K) {
                            byte[] up = resample16kTo24k(pcm, n);
                            if (up.length > 0) c.appendInputAudio(up, up.length);
                        } else {
                            c.appendInputAudio(pcm, n);
                        }
                    }
                }
            }, "dshgo-mic");
            captureThread.setDaemon(true);
            captureThread.start();
        } catch (Throwable e) {
            stopMicCapture();
        }
    }

    private void stopMicCapture() {
        AudioRecord ar = audioRecord;
        audioRecord = null;
        if (ar != null) {
            try { ar.stop(); } catch (Throwable ignored) { }
            try { ar.release(); } catch (Throwable ignored) { }
        }
        if (aec != null) {
            try { aec.release(); } catch (Throwable ignored) { }
            aec = null;
        }
        if (ns != null) {
            try { ns.release(); } catch (Throwable ignored) { }
            ns = null;
        }
        captureThread = null;
        emitMicRms(0f);
    }

    private void startHybridRecognizer() {
        if (appCtx == null || released.get()) return;
        main.post(new Runnable() {
            @Override public void run() {
                if (released.get() || realtimeSessionActive.get()) return;
                try {
                    if (!SpeechRecognizer.isRecognitionAvailable(appCtx)) {
                        DshGoProviders.Config cfg = DshGoProviders.loadConfig(appCtx);
                        if (DshGoProviders.hasCloudAsrConfig(cfg)) {
                            startCloudAsrSingleShot(cfg, sessionGen.get());
                            return;
                        }
                        emitError("当前车机未安装系统语音识别服务，请配置阶跃 Key 或使用文字输入");
                        listening.set(false);
                        emitState("idle");
                        return;
                    }
                    stopHybridRecognizerNow();
                    speechRecognizer = SpeechRecognizer.createSpeechRecognizer(appCtx);
                    speechRecognizer.setRecognitionListener(new RecognitionListener() {
                        @Override public void onReadyForSpeech(Bundle params) { emitState("listening"); }
                        @Override public void onBeginningOfSpeech() { emitState("listening"); }
                        @Override public void onRmsChanged(float rmsdB) {
                            float norm = Math.max(0f, Math.min(1f, (rmsdB + 2f) / 12f));
                            emitMicRms(norm);
                        }
                        @Override public void onBufferReceived(byte[] buffer) { }
                        @Override public void onEndOfSpeech() { emitState("thinking"); }
                        @Override public void onError(int error) {
                            listening.set(false);
                            emitState("idle");
                            scheduleStandbyResumeIfNeeded();
                        }
                        @Override public void onResults(Bundle results) {
                            listening.set(false);
                            if (released.get() || realtimeSessionActive.get()) return;
                            ArrayList<String> list = results != null
                                    ? results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION) : null;
                            if (list != null && !list.isEmpty()) {
                                emitFinal(list.get(0));
                            }
                            emitState("idle");
                            scheduleStandbyResumeIfNeeded();
                        }
                        @Override public void onPartialResults(Bundle partialResults) {
                            ArrayList<String> list = partialResults != null
                                    ? partialResults.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION) : null;
                            if (list != null && !list.isEmpty()) {
                                emitPartial(list.get(0));
                            }
                        }
                        @Override public void onEvent(int eventType, Bundle params) { }
                    });
                    Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
                    intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
                    intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "zh-CN");
                    intent.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
                    speechRecognizer.startListening(intent);
                } catch (Throwable e) {
                    emitError(String.valueOf(e.getMessage()));
                    listening.set(false);
                    emitState("idle");
                }
            }
        });
    }

    /**
     * One-shot 16kHz PCM VAD -> StepAudio 2.5 ASR recognizer for zero-GMS BYD DiLink 4.0 head units
     * when running in local/hybrid mode or after realtime fallback.
     */
    private void startCloudAsrSingleShot(final DshGoProviders.Config cfg, final int expectedGen) {
        emitState("listening");
        Thread t = new Thread(new Runnable() {
            @Override public void run() {
                AudioRecord ar = null;
                try {
                    int minBuf = AudioRecord.getMinBufferSize(
                            FALLBACK_RATE_16K, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
                    if (minBuf <= 0) {
                        emitError("麦克风初始化失败");
                        return;
                    }
                    int bufSize = Math.max(minBuf, FRAME_BYTES_16K * 6);
                    ar = new AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION,
                            FALLBACK_RATE_16K, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, bufSize);
                    if (ar.getState() != AudioRecord.STATE_INITIALIZED) {
                        ar.release();
                        ar = new AudioRecord(MediaRecorder.AudioSource.MIC,
                                FALLBACK_RATE_16K, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, bufSize);
                    }
                    if (ar.getState() != AudioRecord.STATE_INITIALIZED) {
                        emitError("麦克风权限未授予或被占用");
                        return;
                    }
                    ar.startRecording();
                    byte[] frame = new byte[FRAME_BYTES_16K];
                    ByteArrayOutputStream utt = new ByteArrayOutputStream(FALLBACK_RATE_16K * 10);
                    long startMs = System.currentTimeMillis();
                    boolean heardSpeech = false;
                    int silenceFrames = 0;
                    while (!released.get() && listening.get() && sessionGen.get() == expectedGen) {
                        int n = ar.read(frame, 0, frame.length);
                        if (n <= 0) continue;
                        float rms = computePcm16Rms(frame, n);
                        emitMicRms(rms);
                        utt.write(frame, 0, n);
                        if (rms >= 0.042f) {
                            heardSpeech = true;
                            silenceFrames = 0;
                        } else if (heardSpeech) {
                            silenceFrames++;
                        }
                        long elapsed = System.currentTimeMillis() - startMs;
                        if ((heardSpeech && silenceFrames >= 38) || (!heardSpeech && elapsed >= 4500L) || elapsed >= 7500L) {
                            break;
                        }
                    }
                    try { ar.stop(); } catch (Throwable ignored) { }
                    try { ar.release(); } catch (Throwable ignored) { }
                    ar = null;
                    emitMicRms(0f);
                    if (released.get() || sessionGen.get() != expectedGen) return;
                    if (!heardSpeech || utt.size() < 9600) {
                        return;
                    }
                    emitState("thinking");
                    byte[] pcm = utt.toByteArray();
                    byte[] wav = DshGoProviders.buildWav16kMono(pcm, pcm.length);
                    String text = DshGoProviders.transcribeAudioWav(cfg, wav, wakeWordsCsv, 6000);
                    if (!released.get() && sessionGen.get() == expectedGen && text != null && text.trim().length() > 0) {
                        emitFinal(text.trim());
                    }
                } catch (Throwable e) {
                    emitError("语音识别失败：" + DshGoProviders.scrubSecrets(String.valueOf(e.getMessage())));
                } finally {
                    if (ar != null) {
                        try { ar.stop(); } catch (Throwable ignored) { }
                        try { ar.release(); } catch (Throwable ignored) { }
                    }
                    listening.set(false);
                    emitMicRms(0f);
                    emitState(speaking.get() ? "speaking" : "idle");
                    scheduleStandbyResumeIfNeeded();
                }
            }
        }, "dshgo-cloud-asr");
        t.setDaemon(true);
        t.start();
    }

    private void stopHybridRecognizer() {
        main.post(new Runnable() {
            @Override public void run() { stopHybridRecognizerNow(); }
        });
    }

    private void stopHybridRecognizerNow() {
        if (speechRecognizer != null) {
            try { speechRecognizer.stopListening(); } catch (Throwable ignored) { }
            try { speechRecognizer.destroy(); } catch (Throwable ignored) { }
            speechRecognizer = null;
        }
    }

    private void startRealtimeSession(final boolean isAutoMode, final int myGen) {
        if (appCtx == null || released.get()) return;
        final DshGoProviders.Config cfg = DshGoProviders.loadConfig(appCtx);
        strictEchoGuard = cfg.realtimeEchoGuard;
        final boolean allowFallback = isAutoMode || cfg.voiceAutoFallback;
        if (!DshGoProviders.nonEmpty(cfg.realtimeWsUrl) || !DshGoProviders.nonEmpty(cfg.realtimeApiKey)) {
            if (allowFallback) {
                emitRealtimeFallback("未配置 StepAudio 3 API Key，已自动降级到本地 ASR");
                startHybridRecognizer();
            } else {
                emitError("未配置 StepAudio 3 API Key");
                listening.set(false);
                emitState("idle");
            }
            return;
        }
        activeIdleTimeoutSec = cfg.realtimeIdleTimeoutSec;
        lastAssistantSpoken = "";
        lastAssistantSpokenAtMs = 0L;

        // Close any leftover client before dialing a fresh session.
        DshGoRealtimeClient stale = rtClient;
        if (stale != null) {
            rtClient = null;
            try { stale.close(); } catch (Throwable ignored) { }
        }

        Thread t = new Thread(new Runnable() {
            @Override public void run() {
                DshGoRealtimeClient client = null;
                try {
                    final DshGoRealtimeClient[] selfRef = new DshGoRealtimeClient[1];
                    final StringBuilder currentAssistantTurn = new StringBuilder();
                    activeRealtimeUserTurn = "";
                    client = new DshGoRealtimeClient(cfg.realtimeWsUrl, cfg.realtimeApiKey, new DshGoRealtimeClient.Listener() {
                        @Override public void onConnected() { }
                        @Override public void onSessionUpdated() { }
                        @Override public void onAudioDelta(byte[] pcm16) {
                            if (released.get() || !realtimeSessionActive.get() || rtClient != selfRef[0]) return;
                            touchActivity();
                            speaking.set(true);
                            if (audioDoneLatch == null) {
                                audioDoneLatch = new CountDownLatch(1);
                            }
                            if (responseDoneLatch == null) {
                                responseDoneLatch = new CountDownLatch(1);
                            }
                            float rms = computePcm16Rms(pcm16, pcm16.length);
                            lastSpeakerRms = rms;
                            lastPlaybackWriteMs = System.currentTimeMillis();
                            emitTtsRms(rms);
                            if (listener != null) listener.onAssistantAudioDelta(pcm16, pcm16.length);
                            if (audioTrack != null) {
                                try { audioTrack.write(pcm16, 0, pcm16.length); } catch (Throwable ignored) { }
                            }
                        }
                        @Override public void onTranscriptDelta(String delta) {
                            if (released.get() || !realtimeSessionActive.get() || rtClient != selfRef[0]) return;
                            touchActivity();
                            if (delta != null && delta.length() > 0) {
                                synchronized (currentAssistantTurn) {
                                    currentAssistantTurn.append(delta);
                                    lastAssistantSpoken = currentAssistantTurn.toString();
                                }
                                lastAssistantSpokenAtMs = System.currentTimeMillis();
                            }
                            if (listener != null) listener.onAssistantTranscriptDelta(delta);
                        }
                        @Override public void onInputTranscript(String transcript) {
                            if (released.get() || !realtimeSessionActive.get() || rtClient != selfRef[0]) return;
                            long ageMs = System.currentTimeMillis() - lastAssistantSpokenAtMs;
                            if (strictEchoGuard && isLikelySelfEchoTranscript(transcript, lastAssistantSpoken, ageMs)) {
                                // Drop residual cabin echo if any slipped through.
                                return;
                            }
                            touchActivity();
                            if (transcript != null && transcript.trim().length() > 0) {
                                activeRealtimeUserTurn = transcript.trim();
                            }
                            // Realtime mode emits user transcript ONLY via RealtimeEventListener (never emitFinal).
                            emitRealtimeUserTranscript(transcript);
                            if (DshGoLocalReflex.matchesEndSession(transcript)) {
                                scheduleGracefulEndSession("已退下，回到待命");
                                return;
                            }
                            if (speaking.get() && DshGoLocalReflex.matchesStopSpeechText(transcript)) {
                                interruptSpeech();
                            }
                        }
                        @Override public void onFunctionCall(String callId, String name, String arguments) {
                            if (released.get() || !realtimeSessionActive.get() || rtClient != selfRef[0]) return;
                            handleRealtimeToolCall(selfRef[0], myGen, callId, name, arguments);
                        }
                        @Override public void onError(String message) {
                            if (released.get() || rtClient != selfRef[0]) return;
                            if (appCtx != null && DshGoBalanceClient.isBalanceExhaustedError(0, message)) {
                                DshGoBalanceClient.recordChannelExhausted(appCtx, "realtime", "阶跃星辰 StepAudio 3", message);
                            }
                            emitError(message);
                        }
                        @Override public void onClosed() {
                            if (rtClient != selfRef[0] && rtClient != null) return;
                            if (rtClient == selfRef[0]) rtClient = null;
                            if (realtimeSessionActive.getAndSet(false)) {
                                listening.set(false);
                                speaking.set(false);
                                lastPlaybackWriteMs = 0L;
                                lastSpeakerRms = 0f;
                                activeRealtimeUserTurn = "";
                                continuousUntilMs = 0L;
                                postToolGate.reset();
                                postToolTargetGen = -1;
                                pendingAutoEndSession.set(false);
                                autoEndDrainArmed.set(false);
                                main.removeCallbacks(postToolFlushTask);
                                main.removeCallbacks(postToolWatchdogTask);
                                main.removeCallbacks(autoEndSessionTask);
                                main.removeCallbacks(idleWatchdogTask);
                                releaseLatches();
                                stopMicCapture();
                                emitTtsRms(0f);
                                emitState("idle");
                                emitRealtimeState(false, "实时语音连接已断开", 0);
                                if (appCtx != null) {
                                    DshGoBalanceClient.refreshAsync(appCtx, false, DshGoBalanceClient.POST_VOICE_CACHE_TTL_MS);
                                }
                                scheduleStandbyResumeIfNeeded();
                            }
                        }
                    });
                    selfRef[0] = client;
                    client.setLifecycleListener(new DshGoRealtimeClient.LifecycleListener() {
                        @Override public void onSessionCreated(String sessionId) { touchActivity(); }
                        @Override public void onSpeechStarted() {
                            if (released.get() || rtClient != selfRef[0]) return;
                            touchActivity();
                            releaseLatches();
                            // User initiated a fresh utterance: advance turn epoch & cancel stale deferred post-tool flush.
                            postToolGate.onSpeechStarted();
                            synchronized (currentAssistantTurn) {
                                currentAssistantTurn.setLength(0);
                            }
                            main.removeCallbacks(postToolFlushTask);
                            main.removeCallbacks(postToolWatchdogTask);
                            speaking.set(false);
                            lastPlaybackWriteMs = 0L;
                            lastSpeakerRms = 0f;
                            if (audioTrack != null) {
                                try {
                                    audioTrack.pause();
                                    audioTrack.flush();
                                    audioTrack.play();
                                } catch (Throwable ignored) { }
                            }
                            emitTtsRms(0f);
                            emitBargeIn();
                        }
                        @Override public void onSpeechStopped() {
                            if (released.get() || rtClient != selfRef[0]) return;
                            touchActivity();
                            postToolGate.onSpeechStopped();
                        }
                        @Override public void onThinkingDelta(String delta) {
                            if (released.get() || rtClient != selfRef[0]) return;
                            touchActivity();
                            emitRealtimeThinking(delta);
                        }
                        @Override public void onAudioDone(String responseId) {
                            if (released.get() || rtClient != selfRef[0]) return;
                            touchActivity();
                            releaseAudioDoneLatch();
                            speaking.set(false);
                            lastPlaybackWriteMs = System.currentTimeMillis();
                            lastSpeakerRms = 0f;
                            emitTtsRms(0f);
                            if (realtimeSessionActive.get() && !pendingAutoEndSession.get()) {
                                emitState("listening");
                                schedulePostToolFlushIfReady(myGen);
                            }
                            maybeArmFastAutoEndDrain();
                        }
                        @Override public void onResponseDone(String responseId, String status) {
                            if (released.get() || rtClient != selfRef[0]) return;
                            touchActivity();
                            releaseLatches();
                            speaking.set(false);
                            lastSpeakerRms = 0f;
                            boolean isCancelled = "cancelled".equalsIgnoreCase(status);
                            boolean toolsPending = postToolGate.activeToolCount() > 0 || postToolGate.isPendingReady();
                            if (isCancelled) {
                                synchronized (currentAssistantTurn) {
                                    currentAssistantTurn.setLength(0);
                                }
                            } else if (toolsPending) {
                                // Transition speech finished while tool(s) are still executing or pending final report:
                                // hold activeRealtimeUserTurn and keep transition transcript to merge with post-tool speech.
                                synchronized (currentAssistantTurn) {
                                    if (currentAssistantTurn.length() > 0) {
                                        lastAssistantSpoken = currentAssistantTurn.toString();
                                        lastAssistantSpokenAtMs = System.currentTimeMillis();
                                        currentAssistantTurn.append('\n');
                                    }
                                }
                            } else {
                                String spokenTurn;
                                synchronized (currentAssistantTurn) {
                                    spokenTurn = currentAssistantTurn.toString().trim();
                                    if (spokenTurn.length() > 0) {
                                        lastAssistantSpoken = spokenTurn;
                                        lastAssistantSpokenAtMs = System.currentTimeMillis();
                                    }
                                    currentAssistantTurn.setLength(0);
                                }
                                String userTurn = activeRealtimeUserTurn;
                                if (userTurn.length() > 0 || spokenTurn.length() > 0) {
                                    activeRealtimeUserTurn = "";
                                    DshGoRuntime rt = DshGoRuntime.getActive();
                                    if (rt != null) {
                                        rt.recordExternalTurn("realtime", userTurn, spokenTurn);
                                    }
                                }
                            }
                            emitTtsRms(0f);
                            emitRealtimeResponseDone(responseId, status);
                            if (realtimeSessionActive.get() && !pendingAutoEndSession.get()) {
                                emitState("listening");
                                schedulePostToolFlushIfReady(myGen);
                            }
                            maybeArmFastAutoEndDrain();
                        }
                    });

                    if (released.get() || !listening.get() || sessionGen.get() != myGen) {
                        client.close();
                        return;
                    }
                    rtClient = client;
                    client.connect(10000);
                    if (released.get() || !listening.get() || sessionGen.get() != myGen) {
                        if (rtClient == client) rtClient = null;
                        client.close();
                        return;
                    }
                    client.awaitSessionCreated(3000L);
                    JSONArray tools = DshGoVehicleTools.toolSchemas();
                    DshGoRuntime activeRt = DshGoRuntime.getActive();
                    String instr = activeRt != null ? activeRt.buildSystemPrompt(true, "") : "";
                    int safeSilenceMs = effectiveVadSilenceMs(cfg.realtimeVadSilenceMs);
                    int safeEnergy = Math.max(3000, cfg.realtimeVadEnergy);
                    boolean updated = client.sendSessionUpdate(
                            instr, tools, cfg.realtimeVoice, cfg.realtimeWebSearch,
                            safeSilenceMs, safeEnergy, 5000L);
                    if (!updated) {
                        throw new RuntimeException("session.updated 等待超时");
                    }
                    if (released.get() || !listening.get() || sessionGen.get() != myGen) {
                        if (rtClient == client) rtClient = null;
                        client.close();
                        return;
                    }

                    // Open AudioTrack and 24kHz AudioRecord ONLY after session.updated succeeds.
                    initAudioTrack();
                    realtimeSessionActive.set(true);
                    long now = System.currentTimeMillis();
                    realtimeStartMs = now;
                    lastActivityMs = now;
                    startMicCapture(myGen);
                    emitRealtimeState(true, "StepAudio 3 实时通话中", 0);
                    main.removeCallbacks(idleWatchdogTask);
                    main.postDelayed(idleWatchdogTask, IDLE_WATCHDOG_TICK_MS);
                } catch (Throwable e) {
                    if (client != null) {
                        try { client.close(); } catch (Throwable ignored) { }
                    }
                    if (rtClient == client) rtClient = null;
                    if (released.get() || sessionGen.get() != myGen) return;
                    realtimeSessionActive.set(false);
                    stopMicCapture();
                    String rawErr = String.valueOf(e.getMessage());
                    if (appCtx != null && DshGoBalanceClient.isBalanceExhaustedError(0, rawErr)) {
                        DshGoBalanceClient.recordChannelExhausted(appCtx, "realtime", "阶跃星辰 StepAudio 3", rawErr);
                    }
                    String reason = "实时语音连接失败，已自动降级到本地 ASR："
                            + DshGoProviders.scrubSecrets(rawErr);
                    if (allowFallback) {
                        emitRealtimeFallback(reason);
                        startHybridRecognizer();
                    } else {
                        emitError(reason);
                        listening.set(false);
                        emitState("idle");
                    }
                }
            }
        }, "dshgo-rt-connect");
        t.setDaemon(true);
        t.start();
    }

    private void schedulePostToolFlushIfReady(int expectedGen) {
        if (released.get() || pendingAutoEndSession.get() || !realtimeSessionActive.get()) return;
        if (sessionGen.get() != expectedGen || !postToolGate.isReadyToFlush()) return;
        postToolTargetGen = expectedGen;
        main.removeCallbacks(postToolFlushTask);
        main.postDelayed(postToolFlushTask, POST_TOOL_FLUSH_DELAY_MS);
    }

    private void tryFlushPostToolResponseAsync(final DshGoRealtimeClient client, final int expectedGen, final boolean watchdogMode) {
        Thread ft = new Thread(new Runnable() {
            @Override public void run() {
                if (released.get() || pendingAutoEndSession.get() || !realtimeSessionActive.get()) return;
                if (sessionGen.get() != expectedGen || rtClient != client || !client.isConnected()) return;
                if (watchdogMode) {
                    // Clear potentially stuck playback state if server audio.done packet was lost.
                    speaking.set(false);
                    lastPlaybackWriteMs = 0L;
                    lastSpeakerRms = 0f;
                }
                boolean sent = watchdogMode
                        ? postToolGate.tryWatchdogRecover(client)
                        : postToolGate.tryFlush(client, speaking.get());
                if (sent) {
                    main.removeCallbacks(postToolWatchdogTask);
                }
            }
        }, watchdogMode ? "dshgo-rt-watchdog" : "dshgo-rt-flush");
        ft.setDaemon(true);
        ft.start();
    }

    private void handleRealtimeToolCall(final DshGoRealtimeClient client, final int expectedGen,
                                        final String callId, final String toolName, final String rawArgs) {
        if (client == null || !client.isConnected() || released.get()) return;
        final int toolEpoch = postToolGate.onToolStarted();
        postToolTargetGen = expectedGen;
        touchActivity();
        final AtomicBoolean toolDoneFlag = new AtomicBoolean(false);
        final Runnable slowToolHint = new Runnable() {
            @Override public void run() {
                if (!toolDoneFlag.get() && !released.get() && realtimeSessionActive.get()
                        && sessionGen.get() == expectedGen && !speaking.get()) {
                    emitRealtimeTool(toolName, false, "正在查询结果…");
                }
            }
        };
        main.postDelayed(slowToolHint, LONG_TOOL_FEEDBACK_MS);

        Thread t = new Thread(new Runnable() {
            @Override public void run() {
                boolean outputSubmitted = false;
                try {
                    JSONObject argsObj;
                    try {
                        argsObj = (rawArgs != null && rawArgs.trim().length() > 0)
                                ? new JSONObject(rawArgs) : new JSONObject();
                    } catch (JSONException e) {
                        argsObj = new JSONObject();
                    }
                    emitRealtimeTool(toolName, false, "执行中…");
                    DshGoRuntime activeRt = DshGoRuntime.getActive();
                    DshGoSafetyGate gate = (activeRt != null)
                            ? activeRt.getSafetyGate() : new DshGoSafetyGate();
                    JSONObject result = DshGoVehicleTools.execute(toolName, argsObj, gate, approvalHandler);
                    String summary = result != null ? result.optString("message", toolName) : toolName;
                    emitRealtimeTool(toolName, true, summary);

                    if (!released.get() && sessionGen.get() == expectedGen && client.isConnected()) {
                        outputSubmitted = client.sendToolOutputOnly(callId, result);
                    }
                } catch (Throwable e) {
                    String errMsg = "工具执行异常：" + DshGoProviders.scrubSecrets(String.valueOf(e.getMessage()));
                    emitRealtimeTool(toolName, true, errMsg);
                    if (!released.get() && sessionGen.get() == expectedGen && client.isConnected()) {
                        JSONObject errOut = new JSONObject();
                        try {
                            errOut.put("ok", false);
                            errOut.put("message", errMsg);
                        } catch (JSONException ignored) { }
                        outputSubmitted = client.sendToolOutputOnly(callId, errOut);
                    }
                } finally {
                    toolDoneFlag.set(true);
                    main.removeCallbacks(slowToolHint);
                    touchActivity();
                    boolean allDone = postToolGate.onToolFinished(toolEpoch, outputSubmitted);
                    if (allDone) {
                        if (pendingAutoEndSession.get()) {
                            postToolGate.clearPendingOnly();
                            maybeArmFastAutoEndDrain();
                        } else if (!released.get() && sessionGen.get() == expectedGen
                                && realtimeSessionActive.get() && rtClient == client && client.isConnected()) {
                            postToolTargetGen = expectedGen;
                            // Try immediate flush if model already finished speaking; otherwise keep pendingReady=true
                            // and arm 6s watchdog so onAudioDone/onResponseDone triggers 100% proactive speech!
                            boolean flushedNow = postToolGate.tryFlush(client, speaking.get());
                            if (!flushedNow) {
                                main.removeCallbacks(postToolWatchdogTask);
                                main.postDelayed(postToolWatchdogTask, POST_TOOL_WATCHDOG_MS);
                            } else {
                                main.removeCallbacks(postToolWatchdogTask);
                            }
                        }
                    }
                }
            }
        }, "dshgo-rt-tool");
        t.setDaemon(true);
        t.start();
    }

    @SuppressWarnings("deprecation")
    private void initAudioTrack() {
        if (audioTrack != null) {
            try {
                audioTrack.flush();
                if (audioTrack.getPlayState() != AudioTrack.PLAYSTATE_PLAYING) {
                    audioTrack.play();
                }
            } catch (Throwable ignored) { }
            return;
        }
        try {
            int minBuf = AudioTrack.getMinBufferSize(
                    SAMPLE_RATE_OUT, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT);
            if (minBuf <= 0) return;
            audioTrack = new AudioTrack(
                    AudioManager.STREAM_MUSIC,
                    SAMPLE_RATE_OUT, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT,
                    Math.max(minBuf, FRAME_BYTES_24K * 6), AudioTrack.MODE_STREAM);
            audioTrack.play();
        } catch (Throwable ignored) {
            audioTrack = null;
        }
    }

    public static float computePcm16Rms(byte[] pcm, int len) {
        if (pcm == null || len < 2) return 0f;
        int samples = Math.min(len, pcm.length) / 2;
        double sumSq = 0.0;
        for (int i = 0; i < samples; i++) {
            int lo = pcm[i * 2] & 0xFF;
            int hi = pcm[i * 2 + 1];
            short s = (short) ((hi << 8) | lo);
            double norm = s / 32768.0;
            sumSq += norm * norm;
        }
        return (float) Math.min(1.0, Math.sqrt(sumSq / samples));
    }

    private void emitState(String s) {
        Listener l = this.listener;
        if (l != null) l.onStateChanged(s);
    }

    private void emitMicRms(float rms) {
        Listener l = this.listener;
        if (l != null) l.onMicRms(rms);
    }

    private void emitTtsRms(float rms) {
        Listener l = this.listener;
        if (l != null) l.onTtsRms(rms);
    }

    private void emitPartial(String t) {
        Listener l = this.listener;
        if (l != null) l.onPartialTranscript(t);
    }

    private void emitFinal(String t) {
        Listener l = this.listener;
        if (l != null) l.onFinalTranscript(t);
    }

    private void emitBargeIn() {
        Listener l = this.listener;
        if (l != null) l.onBargeIn();
    }

    private void emitError(String msg) {
        Listener l = this.listener;
        if (l != null) l.onError(msg);
    }

    private void emitWakeTriggeredDedup(final String wakeWord, final String remainder, final boolean noWakeQuick) {
        String key = (wakeWord != null ? wakeWord : "") + "|" + (remainder != null ? remainder.trim() : "");
        long now = System.currentTimeMillis();
        if (key.equals(lastWakeKey) && (now - lastWakeAtMs) < WAKE_DEDUP_WINDOW_MS) {
            return;
        }
        lastWakeKey = key;
        lastWakeAtMs = now;
        final WakeListener wl = this.wakeListener;
        if (wl != null) {
            main.post(new Runnable() {
                @Override public void run() { wl.onWakeTriggered(wakeWord, remainder, noWakeQuick); }
            });
        }
    }

    private void emitStandby(final boolean active, final String status) {
        final WakeListener wl = this.wakeListener;
        if (wl != null) {
            main.post(new Runnable() {
                @Override public void run() { wl.onStandbyStateChanged(active, status); }
            });
        }
    }

    private void emitRealtimeState(final boolean active, final String label, final int elapsedSec) {
        final RealtimeEventListener rl = this.realtimeEventListener;
        if (rl != null) {
            main.post(new Runnable() {
                @Override public void run() { rl.onRealtimeSessionState(active, label, elapsedSec); }
            });
        }
    }

    private void emitRealtimeUserTranscript(final String text) {
        final RealtimeEventListener rl = this.realtimeEventListener;
        if (rl != null) {
            main.post(new Runnable() {
                @Override public void run() { rl.onRealtimeUserTranscript(text); }
            });
        }
    }

    private void emitRealtimeThinking(final String delta) {
        final RealtimeEventListener rl = this.realtimeEventListener;
        if (rl != null) {
            main.post(new Runnable() {
                @Override public void run() { rl.onRealtimeThinkingDelta(delta); }
            });
        }
    }

    private void emitRealtimeTool(final String toolName, final boolean done, final String summary) {
        final RealtimeEventListener rl = this.realtimeEventListener;
        if (rl != null) {
            main.post(new Runnable() {
                @Override public void run() { rl.onRealtimeToolEvent(toolName, done, summary); }
            });
        }
    }

    private void emitRealtimeFallback(final String reason) {
        final RealtimeEventListener rl = this.realtimeEventListener;
        if (rl != null) {
            main.post(new Runnable() {
                @Override public void run() { rl.onRealtimeFallbackToLocal(reason); }
            });
        }
    }

    private void emitRealtimeResponseDone(final String responseId, final String status) {
        final RealtimeEventListener rl = this.realtimeEventListener;
        if (rl != null) {
            main.post(new Runnable() {
                @Override public void run() { rl.onRealtimeResponseDone(responseId, status); }
            });
        }
    }
}
