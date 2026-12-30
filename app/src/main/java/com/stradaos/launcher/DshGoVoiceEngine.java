package com.stradaos.launcher;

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

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Unified realtime voice engine supporting two modes (HeartBeat-derived):
 * - MODE_HYBRID: AudioRecord RMS/VAD barge-in + Android SpeechRecognizer + chunked TTS.
 * - MODE_REALTIME_WS: Full-duplex PCM16 streaming via DshGoRealtimeClient + AudioTrack.
 */
public final class DshGoVoiceEngine {

    public static final String MODE_HYBRID = "hybrid";
    public static final String MODE_REALTIME_WS = "realtime_ws";

    private static final int SAMPLE_RATE_IN = 16000;
    private static final int SAMPLE_RATE_OUT = 24000;
    private static final float BARGE_IN_RMS_THRESHOLD = 0.055f;
    private static final int BARGE_IN_FRAMES = 3;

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

    private static final long STANDBY_BACKOFF_MIN_MS = 400L;
    private static final long STANDBY_BACKOFF_MAX_MS = 2000L;
    private static final long STANDBY_RESUME_DELAY_MS = 350L;

    private final Context appCtx;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final DshGoLocalReflex reflex = new DshGoLocalReflex();
    private final DshGoSpeechChunker chunker = new DshGoSpeechChunker();

    private volatile Listener listener;
    private volatile WakeListener wakeListener;
    private volatile String voiceMode = MODE_HYBRID;
    private volatile String wakeWordsCsv = DshGoWakeWordMatcher.DEFAULT_WAKE_WORD;
    private volatile boolean wakeEnabled = true;
    private volatile int continuousDialogSec = DshGoWakeWordMatcher.DEFAULT_CONTINUOUS_SEC;
    private volatile boolean allowNoWakeQuick = true;
    private volatile long continuousUntilMs = 0L;

    private final AtomicBoolean listening = new AtomicBoolean(false);
    private final AtomicBoolean speaking = new AtomicBoolean(false);
    private final AtomicBoolean wakeStandbyActive = new AtomicBoolean(false);
    private final AtomicBoolean standbyUnavailableNotified = new AtomicBoolean(false);
    private final AtomicInteger ttsSeq = new AtomicInteger(0);

    private long standbyBackoffMs = STANDBY_BACKOFF_MIN_MS;
    private SpeechRecognizer standbyRecognizer;
    private boolean standbyPausedForTts;
    private final Runnable standbyRestartTask = new Runnable() {
        @Override public void run() {
            startStandbyRecognizerNow();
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
        initTts();
    }

    public DshGoLocalReflex getReflex() {
        return reflex;
    }

    public DshGoSpeechChunker getChunker() {
        return chunker;
    }

    public void setListener(Listener l) {
        this.listener = l;
    }

    public void setWakeListener(WakeListener l) {
        this.wakeListener = l;
    }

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
        this.voiceMode = MODE_REALTIME_WS.equals(mode) ? MODE_REALTIME_WS : MODE_HYBRID;
    }

    public String getVoiceMode() {
        return voiceMode;
    }

    public boolean isListening() {
        return listening.get();
    }

    public boolean isSpeaking() {
        return speaking.get();
    }

    public boolean isWakeStandbyActive() {
        return wakeStandbyActive.get();
    }

    public boolean isContinuousWindowActive() {
        return System.currentTimeMillis() < continuousUntilMs;
    }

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
                if (!wakeStandbyActive.get()) return;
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
            @Override public void run() {
                stopStandbyRecognizerNow();
            }
        });
        emitStandby(false, "唤醒待命已停止");
    }

    public void startListening() {
        if (!listening.compareAndSet(false, true)) return;
        // Release standby SpeechRecognizer before active capture to eliminate mic contention.
        main.removeCallbacks(standbyRestartTask);
        main.post(new Runnable() {
            @Override public void run() { stopStandbyRecognizerNow(); }
        });
        emitState("listening");
        if (MODE_REALTIME_WS.equals(voiceMode)) {
            startMicCapture();
            startRealtimeSession();
        } else {
            // Hybrid mode uses SpeechRecognizer exclusively (no simultaneous AudioRecord!).
            startHybridRecognizer();
        }
    }

    public void stopListening() {
        if (!listening.compareAndSet(true, false)) return;
        stopMicCapture();
        if (MODE_REALTIME_WS.equals(voiceMode)) {
            if (rtClient != null && rtClient.isConnected()) {
                rtClient.commitInputAudio();
            }
        } else {
            stopHybridRecognizer();
        }
        emitState(speaking.get() ? "speaking" : "idle");
        scheduleStandbyResumeIfNeeded();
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
        wakeStandbyActive.set(false);
        standbyPausedForTts = false;
        main.removeCallbacks(standbyRestartTask);
        stopMicCapture();
        stopHybridRecognizer();
        main.post(new Runnable() {
            @Override public void run() { stopStandbyRecognizerNow(); }
        });
        if (rtClient != null) {
            rtClient.close();
            rtClient = null;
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
        if (!wakeStandbyActive.get() || listening.get() || speaking.get()) return;
        standbyPausedForTts = false;
        main.removeCallbacks(standbyRestartTask);
        main.postDelayed(standbyRestartTask, STANDBY_RESUME_DELAY_MS);
    }

    private void startStandbyRecognizerNow() {
        if (!wakeStandbyActive.get() || listening.get() || speaking.get() || standbyPausedForTts || appCtx == null) {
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
                    if (!wakeStandbyActive.get() || listening.get() || speaking.get() || standbyPausedForTts) return;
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
            if (wakeStandbyActive.get() && !listening.get() && !speaking.get() && !standbyPausedForTts) {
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
        final int minBuf = AudioRecord.getMinBufferSize(
                SAMPLE_RATE_IN, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        if (minBuf <= 0) {
            return;
        }
        try {
            int bufSize = Math.max(minBuf, 3200);
            audioRecord = new AudioRecord(
                    MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                    SAMPLE_RATE_IN, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, bufSize);
            if (audioRecord.getState() != AudioRecord.STATE_INITIALIZED) {
                audioRecord.release();
                audioRecord = null;
                return;
            }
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

            audioRecord.startRecording();
            captureThread = new Thread(new Runnable() {
                @Override public void run() {
                    byte[] pcm = new byte[1280]; // 40ms @ 16kHz PCM16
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
                                    interruptSpeech();
                                    emitBargeIn();
                                }
                            } else {
                                bargeFrames = 0;
                            }
                        } else {
                            bargeFrames = 0;
                        }

                        if (MODE_REALTIME_WS.equals(voiceMode) && rtClient != null && rtClient.isConnected()) {
                            rtClient.appendInputAudio(pcm, n);
                        }
                    }
                }
            }, "dshgo-mic");
            captureThread.setDaemon(true);
            captureThread.start();
        } catch (Throwable e) {
            // Gracefully degrade on emulators or denied RECORD_AUDIO without crashing.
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
                            stopMicCapture();
                            emitState("idle");
                        }
                        @Override public void onResults(Bundle results) {
                            listening.set(false);
                            stopMicCapture();
                            ArrayList<String> list = results != null
                                    ? results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION) : null;
                            if (list != null && !list.isEmpty()) {
                                emitFinal(list.get(0));
                            }
                            emitState("idle");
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

    private void startRealtimeSession() {
        if (appCtx == null) return;
        final DshGoProviders.Config cfg = DshGoProviders.loadConfig(appCtx);
        if (!DshGoProviders.nonEmpty(cfg.realtimeWsUrl)) {
            emitError("未配置实时语音 WebSocket 地址");
            listening.set(false);
            return;
        }
        Thread t = new Thread(new Runnable() {
            @Override public void run() {
                try {
                    initAudioTrack();
                    rtClient = new DshGoRealtimeClient(cfg.realtimeWsUrl, cfg.realtimeApiKey, new DshGoRealtimeClient.Listener() {
                        @Override public void onConnected() { emitState("listening"); }
                        @Override public void onSessionUpdated() { }
                        @Override public void onAudioDelta(byte[] pcm16) {
                            speaking.set(true);
                            float rms = computePcm16Rms(pcm16, pcm16.length);
                            emitTtsRms(rms);
                            if (listener != null) listener.onAssistantAudioDelta(pcm16, pcm16.length);
                            if (audioTrack != null) {
                                try { audioTrack.write(pcm16, 0, pcm16.length); } catch (Throwable ignored) { }
                            }
                        }
                        @Override public void onTranscriptDelta(String delta) {
                            if (listener != null) listener.onAssistantTranscriptDelta(delta);
                        }
                        @Override public void onInputTranscript(String transcript) {
                            emitFinal(transcript);
                        }
                        @Override public void onFunctionCall(String callId, String name, String arguments) {
                            // Tool dispatch runs on a caller-owned worker or SafetyGate helper.
                        }
                        @Override public void onError(String message) {
                            emitError(message);
                        }
                        @Override public void onClosed() {
                            speaking.set(false);
                            emitTtsRms(0f);
                        }
                    });
                    rtClient.connect(10000);
                    JSONArray tools = DshGoVehicleTools.toolSchemas();
                    String instr = DshGoService.getRuntime() != null ? DshGoService.getRuntime().buildSystemPrompt() : "";
                    rtClient.sendSessionUpdate(instr, tools, "alloy", 5000L);
                } catch (Throwable e) {
                    emitError("实时语音连接失败：" + DshGoProviders.scrubSecrets(String.valueOf(e.getMessage())));
                    listening.set(false);
                    stopMicCapture();
                }
            }
        }, "dshgo-rt-connect");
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
                    Math.max(minBuf, 4800), AudioTrack.MODE_STREAM);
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
                @Override public void run() {
                    wl.onWakeTriggered(wakeWord, remainder, noWakeQuick);
                }
            });
        }
    }

    private void emitStandby(final boolean active, final String status) {
        final WakeListener wl = this.wakeListener;
        if (wl != null) {
            main.post(new Runnable() {
                @Override public void run() {
                    wl.onStandbyStateChanged(active, status);
                }
            });
        }
    }
}
