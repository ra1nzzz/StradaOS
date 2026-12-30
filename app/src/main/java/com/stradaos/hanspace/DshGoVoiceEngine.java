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

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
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

    public static final String MODE_AUTO = "auto";
    public static final String MODE_HYBRID = "hybrid";
    public static final String MODE_REALTIME_WS = "realtime_ws";

    public static final int SAMPLE_RATE_IN = 24000;
    public static final int SAMPLE_RATE_OUT = 24000;
    public static final int FRAME_BYTES_24K = 960; // 20ms @ 24kHz mono PCM16
    private static final int FALLBACK_RATE_16K = 16000;
    private static final int FRAME_BYTES_16K = 640; // 20ms @ 16kHz mono PCM16

    private static final float BARGE_IN_RMS_THRESHOLD = 0.055f;
    private static final int BARGE_IN_FRAMES = 3;
    private static final long STANDBY_BACKOFF_MIN_MS = 400L;
    private static final long STANDBY_BACKOFF_MAX_MS = 2000L;
    private static final long STANDBY_RESUME_DELAY_MS = 350L;
    private static final long IDLE_WATCHDOG_TICK_MS = 5000L;
    private static final long TOOL_AUDIO_WAIT_MS = 2500L;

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

    private final AtomicBoolean listening = new AtomicBoolean(false);
    private final AtomicBoolean speaking = new AtomicBoolean(false);
    private final AtomicBoolean realtimeSessionActive = new AtomicBoolean(false);
    private final AtomicBoolean wakeStandbyActive = new AtomicBoolean(false);
    private final AtomicBoolean standbyUnavailableNotified = new AtomicBoolean(false);
    private final AtomicInteger ttsSeq = new AtomicInteger(0);
    private final AtomicInteger activeToolCount = new AtomicInteger(0);

    private volatile long realtimeStartMs = 0L;
    private volatile long lastActivityMs = 0L;
    private volatile int activeIdleTimeoutSec = 60;
    private volatile CountDownLatch audioDoneLatch;
    private volatile int activeCaptureRate = SAMPLE_RATE_IN;

    private long standbyBackoffMs = STANDBY_BACKOFF_MIN_MS;
    private SpeechRecognizer standbyRecognizer;
    private boolean standbyPausedForTts;
    private final Runnable standbyRestartTask = new Runnable() {
        @Override public void run() { startStandbyRecognizerNow(); }
    };
    private final Runnable idleWatchdogTask = new Runnable() {
        @Override public void run() { onIdleWatchdogTick(); }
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
        initTts();
    }

    public static String normalizeVoiceMode(String mode) {
        if (mode == null) return MODE_AUTO;
        String m = mode.trim().toLowerCase(Locale.US);
        if (MODE_REALTIME_WS.equals(m)) return MODE_REALTIME_WS;
        if (MODE_HYBRID.equals(m)) return MODE_HYBRID;
        return MODE_AUTO;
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
        if (!wakeEnabled) return false;
        DshGoWakeWordMatcher.MatchResult mr =
                DshGoWakeWordMatcher.match(phrase, wakeWordsCsv, allowNoWakeQuick);
        if (!mr.matched) {
            if (isContinuousWindowActive() && phrase != null && phrase.trim().length() > 0) {
                openContinuousWindow();
                emitWakeTriggered("", phrase.trim(), false);
                return true;
            }
            return false;
        }
        openContinuousWindow();
        emitWakeTriggered(mr.matchedWakeWord, mr.remainderCommand, mr.noWakeQuickCommand);
        return true;
    }

    public void startWakeStandby() {
        if (!wakeEnabled) {
            emitStandby(false, "语音唤醒已关闭");
            return;
        }
        if (appCtx == null) return;
        wakeStandbyActive.set(true);
        standbyUnavailableNotified.set(false);
        standbyBackoffMs = STANDBY_BACKOFF_MIN_MS;
        main.post(new Runnable() {
            @Override public void run() {
                if (!wakeStandbyActive.get() || realtimeSessionActive.get()) return;
                try {
                    if (!SpeechRecognizer.isRecognitionAvailable(appCtx)) {
                        wakeStandbyActive.set(false);
                        if (standbyUnavailableNotified.compareAndSet(false, true)) {
                            emitStandby(false, "离线唤醒待命(模拟/按键可用)");
                        }
                        return;
                    }
                } catch (Throwable t) {
                    wakeStandbyActive.set(false);
                    if (standbyUnavailableNotified.compareAndSet(false, true)) {
                        emitStandby(false, "离线唤醒待命(模拟/按键可用)");
                    }
                    return;
                }
                emitStandby(true, "唤醒待命：" + wakeWordsCsv);
                startStandbyRecognizerNow();
            }
        });
    }

    public void stopWakeStandby() {
        wakeStandbyActive.set(false);
        standbyPausedForTts = false;
        main.removeCallbacks(standbyRestartTask);
        main.post(new Runnable() {
            @Override public void run() { stopStandbyRecognizerNow(); }
        });
        emitStandby(false, "唤醒待命已停止");
    }

    public void startListening() {
        if (!listening.compareAndSet(false, true)) return;
        main.removeCallbacks(standbyRestartTask);
        main.post(new Runnable() {
            @Override public void run() { stopStandbyRecognizerNow(); }
        });
        emitState("listening");

        String mode = normalizeVoiceMode(voiceMode);
        if (MODE_HYBRID.equals(mode)) {
            startHybridRecognizer();
        } else {
            startRealtimeSession(MODE_AUTO.equals(mode));
        }
    }

    public void stopListening() {
        if (!listening.compareAndSet(true, false)) return;
        if (realtimeSessionActive.get()) {
            stopRealtimeSession("已结束实时语音通话");
            return;
        }
        stopMicCapture();
        stopHybridRecognizer();
        emitState(speaking.get() ? "speaking" : "idle");
        scheduleStandbyResumeIfNeeded();
    }

    public void stopRealtimeSession(String reason) {
        boolean wasActive = realtimeSessionActive.getAndSet(false);
        listening.set(false);
        speaking.set(false);
        main.removeCallbacks(idleWatchdogTask);
        releaseAudioDoneLatch();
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
        }
        scheduleStandbyResumeIfNeeded();
    }

    public boolean sendRealtimeTextTurn(String text) {
        DshGoRealtimeClient c = rtClient;
        if (c == null || !c.isConnected() || !realtimeSessionActive.get()) return false;
        touchActivity();
        return c.sendUserTextMessage(text);
    }

    public void speakStreamingDelta(String delta) {
        List<String> clauses = chunker.pushDelta(delta);
        for (String c : clauses) {
            speakClause(c);
        }
    }

    public void flushSpeech() {
        List<String> clauses = chunker.flush();
        for (String c : clauses) {
            speakClause(c);
        }
    }

    public void interruptSpeech() {
        chunker.reset();
        releaseAudioDoneLatch();
        boolean wasSpeaking = speaking.getAndSet(false);
        if (tts != null) {
            try { tts.stop(); } catch (Throwable ignored) { }
        }
        if (rtClient != null && rtClient.isConnected()) {
            rtClient.cancelResponse();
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
        listening.set(false);
        speaking.set(false);
        realtimeSessionActive.set(false);
        wakeStandbyActive.set(false);
        standbyPausedForTts = false;
        main.removeCallbacks(standbyRestartTask);
        main.removeCallbacks(idleWatchdogTask);
        releaseAudioDoneLatch();
        stopMicCapture();
        stopHybridRecognizer();
        main.post(new Runnable() {
            @Override public void run() { stopStandbyRecognizerNow(); }
        });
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

    private void releaseAudioDoneLatch() {
        CountDownLatch l = audioDoneLatch;
        if (l != null) {
            l.countDown();
            audioDoneLatch = null;
        }
    }

    private void onIdleWatchdogTick() {
        if (!realtimeSessionActive.get()) return;
        long now = System.currentTimeMillis();
        int elapsed = (int) Math.max(0L, (now - realtimeStartMs) / 1000L);
        long idleMs = Math.max(0L, now - lastActivityMs);
        int idleLimit = activeIdleTimeoutSec;
        if (idleLimit > 0 && !speaking.get() && activeToolCount.get() == 0 && idleMs >= idleLimit * 1000L) {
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
        main.post(new Runnable() {
            @Override public void run() { stopStandbyRecognizerNow(); }
        });
    }

    private void scheduleStandbyResumeIfNeeded() {
        if (!wakeStandbyActive.get() || listening.get() || speaking.get() || realtimeSessionActive.get()) return;
        standbyPausedForTts = false;
        main.removeCallbacks(standbyRestartTask);
        main.postDelayed(standbyRestartTask, STANDBY_RESUME_DELAY_MS);
    }

    private void startStandbyRecognizerNow() {
        if (!wakeStandbyActive.get() || listening.get() || speaking.get()
                || realtimeSessionActive.get() || standbyPausedForTts || appCtx == null) {
            return;
        }
        try {
            if (!SpeechRecognizer.isRecognitionAvailable(appCtx)) {
                wakeStandbyActive.set(false);
                if (standbyUnavailableNotified.compareAndSet(false, true)) {
                    emitStandby(false, "离线唤醒待命(模拟/按键可用)");
                }
                return;
            }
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
                    if (!wakeStandbyActive.get() || listening.get() || speaking.get()
                            || realtimeSessionActive.get() || standbyPausedForTts) return;
                    long delay = standbyBackoffMs;
                    standbyBackoffMs = Math.min(STANDBY_BACKOFF_MAX_MS, standbyBackoffMs * 2L);
                    main.removeCallbacks(standbyRestartTask);
                    main.postDelayed(standbyRestartTask, delay);
                }
                @Override public void onResults(Bundle results) {
                    stopStandbyRecognizerNow();
                    standbyBackoffMs = STANDBY_BACKOFF_MIN_MS;
                    ArrayList<String> list = results != null
                            ? results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION) : null;
                    if (list != null && !list.isEmpty()) {
                        String heard = list.get(0);
                        DshGoWakeWordMatcher.MatchResult mr =
                                DshGoWakeWordMatcher.match(heard, wakeWordsCsv, allowNoWakeQuick);
                        if (mr.matched) {
                            openContinuousWindow();
                            emitWakeTriggered(mr.matchedWakeWord, mr.remainderCommand, mr.noWakeQuickCommand);
                        } else if (isContinuousWindowActive() && heard != null && heard.trim().length() > 0) {
                            openContinuousWindow();
                            emitWakeTriggered("", heard.trim(), false);
                        }
                    }
                    scheduleStandbyResumeIfNeeded();
                }
                @Override public void onPartialResults(Bundle partialResults) { }
                @Override public void onEvent(int eventType, Bundle params) { }
            });
            Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
            intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
            intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "zh-CN");
            intent.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
            standbyRecognizer.startListening(intent);
        } catch (Throwable t) {
            stopStandbyRecognizerNow();
            if (wakeStandbyActive.get() && !listening.get() && !speaking.get()
                    && !realtimeSessionActive.get() && !standbyPausedForTts) {
                long delay = standbyBackoffMs;
                standbyBackoffMs = Math.min(STANDBY_BACKOFF_MAX_MS, standbyBackoffMs * 2L);
                main.removeCallbacks(standbyRestartTask);
                main.postDelayed(standbyRestartTask, delay);
            }
        }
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
                                        speaking.set(true);
                                        pauseStandbyForTts();
                                        emitState("speaking");
                                        emitTtsRms(0.45f);
                                    }
                                    @Override public void onDone(String utteranceId) {
                                        speaking.set(false);
                                        emitTtsRms(0f);
                                        emitState(listening.get() ? "listening" : "idle");
                                        scheduleStandbyResumeIfNeeded();
                                    }
                                    @Override public void onError(String utteranceId) {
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
        if (!ttsReady || tts == null) return;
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

    private void startMicCapture() {
        if (appCtx == null) return;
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
            audioRecord.startRecording();
            captureThread = new Thread(new Runnable() {
                @Override public void run() {
                    byte[] pcm = new byte[readBytes];
                    int bargeFrames = 0;
                    while (listening.get() && audioRecord != null) {
                        int n;
                        try {
                            n = audioRecord.read(pcm, 0, pcm.length);
                        } catch (Throwable e) {
                            break;
                        }
                        if (n <= 0) continue;
                        float rms = computePcm16Rms(pcm, n);
                        emitMicRms(rms);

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

                        if (realtimeSessionActive.get() && rtClient != null && rtClient.isConnected()) {
                            if (activeCaptureRate == FALLBACK_RATE_16K) {
                                byte[] up = resample16kTo24k(pcm, n);
                                if (up.length > 0) rtClient.appendInputAudio(up, up.length);
                            } else {
                                rtClient.appendInputAudio(pcm, n);
                            }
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
        if (appCtx == null) return;
        main.post(new Runnable() {
            @Override public void run() {
                try {
                    if (!SpeechRecognizer.isRecognitionAvailable(appCtx)) {
                        emitError("当前车机/模拟器未安装系统语音识别服务，请使用文字或实时语音模式");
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

    private void startRealtimeSession(final boolean isAutoMode) {
        if (appCtx == null) return;
        final DshGoProviders.Config cfg = DshGoProviders.loadConfig(appCtx);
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

        Thread t = new Thread(new Runnable() {
            @Override public void run() {
                DshGoRealtimeClient client = null;
                try {
                    client = new DshGoRealtimeClient(cfg.realtimeWsUrl, cfg.realtimeApiKey, new DshGoRealtimeClient.Listener() {
                        @Override public void onConnected() { }
                        @Override public void onSessionUpdated() { }
                        @Override public void onAudioDelta(byte[] pcm16) {
                            touchActivity();
                            speaking.set(true);
                            if (audioDoneLatch == null) {
                                audioDoneLatch = new CountDownLatch(1);
                            }
                            float rms = computePcm16Rms(pcm16, pcm16.length);
                            emitTtsRms(rms);
                            if (listener != null) listener.onAssistantAudioDelta(pcm16, pcm16.length);
                            if (audioTrack != null) {
                                try { audioTrack.write(pcm16, 0, pcm16.length); } catch (Throwable ignored) { }
                            }
                        }
                        @Override public void onTranscriptDelta(String delta) {
                            touchActivity();
                            if (listener != null) listener.onAssistantTranscriptDelta(delta);
                        }
                        @Override public void onInputTranscript(String transcript) {
                            touchActivity();
                            // Realtime mode emits user transcript ONLY via RealtimeEventListener (never emitFinal).
                            emitRealtimeUserTranscript(transcript);
                        }
                        @Override public void onFunctionCall(String callId, String name, String arguments) {
                            handleRealtimeToolCall(callId, name, arguments);
                        }
                        @Override public void onError(String message) {
                            emitError(message);
                        }
                        @Override public void onClosed() {
                            if (realtimeSessionActive.getAndSet(false)) {
                                listening.set(false);
                                speaking.set(false);
                                main.removeCallbacks(idleWatchdogTask);
                                releaseAudioDoneLatch();
                                stopMicCapture();
                                emitTtsRms(0f);
                                emitState("idle");
                                emitRealtimeState(false, "实时语音连接已断开", 0);
                                scheduleStandbyResumeIfNeeded();
                            }
                        }
                    });
                    client.setLifecycleListener(new DshGoRealtimeClient.LifecycleListener() {
                        @Override public void onSessionCreated(String sessionId) { touchActivity(); }
                        @Override public void onSpeechStarted() {
                            touchActivity();
                            releaseAudioDoneLatch();
                            speaking.set(false);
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
                        @Override public void onSpeechStopped() { touchActivity(); }
                        @Override public void onThinkingDelta(String delta) {
                            touchActivity();
                            emitRealtimeThinking(delta);
                        }
                        @Override public void onAudioDone(String responseId) {
                            touchActivity();
                            releaseAudioDoneLatch();
                            speaking.set(false);
                            emitTtsRms(0f);
                            if (realtimeSessionActive.get()) emitState("listening");
                        }
                        @Override public void onResponseDone(String responseId, String status) {
                            touchActivity();
                            releaseAudioDoneLatch();
                            speaking.set(false);
                            emitTtsRms(0f);
                            if (realtimeSessionActive.get()) emitState("listening");
                        }
                    });

                    rtClient = client;
                    client.connect(10000);
                    client.awaitSessionCreated(3000L);
                    JSONArray tools = DshGoVehicleTools.toolSchemas();
                    String instr = DshGoService.getRuntime() != null ? DshGoService.getRuntime().buildSystemPrompt() : "";
                    boolean updated = client.sendSessionUpdate(
                            instr, tools, cfg.realtimeVoice, cfg.realtimeWebSearch,
                            cfg.realtimeVadSilenceMs, cfg.realtimeVadEnergy, 5000L);
                    if (!updated) {
                        throw new RuntimeException("session.updated 等待超时");
                    }

                    // Open AudioTrack and 24kHz AudioRecord ONLY after session.updated succeeds.
                    initAudioTrack();
                    realtimeSessionActive.set(true);
                    long now = System.currentTimeMillis();
                    realtimeStartMs = now;
                    lastActivityMs = now;
                    startMicCapture();
                    emitRealtimeState(true, "StepAudio 3 实时通话中", 0);
                    main.removeCallbacks(idleWatchdogTask);
                    main.postDelayed(idleWatchdogTask, IDLE_WATCHDOG_TICK_MS);
                } catch (Throwable e) {
                    if (client != null) {
                        try { client.close(); } catch (Throwable ignored) { }
                    }
                    if (rtClient == client) rtClient = null;
                    realtimeSessionActive.set(false);
                    stopMicCapture();
                    String reason = "实时语音连接失败，已自动降级到本地 ASR："
                            + DshGoProviders.scrubSecrets(String.valueOf(e.getMessage()));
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

    private void handleRealtimeToolCall(final String callId, final String toolName, final String rawArgs) {
        final DshGoRealtimeClient client = rtClient;
        if (client == null || !client.isConnected()) return;
        activeToolCount.incrementAndGet();
        touchActivity();
        Thread t = new Thread(new Runnable() {
            @Override public void run() {
                try {
                    JSONObject argsObj;
                    try {
                        argsObj = (rawArgs != null && rawArgs.trim().length() > 0)
                                ? new JSONObject(rawArgs) : new JSONObject();
                    } catch (JSONException e) {
                        argsObj = new JSONObject();
                    }
                    emitRealtimeTool(toolName, false, "执行中…");
                    DshGoSafetyGate gate = (DshGoService.getRuntime() != null)
                            ? DshGoService.getRuntime().getSafetyGate() : new DshGoSafetyGate();
                    JSONObject result = DshGoVehicleTools.execute(toolName, argsObj, gate, approvalHandler);
                    String summary = result != null ? result.optString("message", toolName) : toolName;
                    emitRealtimeTool(toolName, true, summary);

                    client.sendToolOutputOnly(callId, result);
                    CountDownLatch latch = audioDoneLatch;
                    if (speaking.get() && latch != null) {
                        try { latch.await(TOOL_AUDIO_WAIT_MS, TimeUnit.MILLISECONDS); } catch (InterruptedException ignored) { }
                    }
                    client.sendResponseCreate();
                } catch (Throwable e) {
                    emitRealtimeTool(toolName, true, "工具执行异常");
                } finally {
                    touchActivity();
                    activeToolCount.decrementAndGet();
                }
            }
        }, "dshgo-rt-tool");
        t.setDaemon(true);
        t.start();
    }

    @SuppressWarnings("deprecation")
    private void initAudioTrack() {
        if (audioTrack != null) return;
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

    private void emitWakeTriggered(final String wakeWord, final String remainder, final boolean noWakeQuick) {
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
}
