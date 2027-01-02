package com.stradaos.hanspace;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import javax.net.ssl.SSLSocketFactory;

/**
 * Pure-Java RFC 6455 WebSocket client supporting both StepFun StepAudio 3 Realtime
 * and OpenAI-compatible realtime voice protocols. Zero external deps, minSdk 16 safe,
 * with keepalive pings, response_id stale-chunk discard, and call_id deduplication.
 */
public final class DshGoRealtimeClient {

    private static final String WS_GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11";
    private static final int MAX_FRAME_BYTES = 4 * 1024 * 1024;
    private static final long KEEPALIVE_INTERVAL_MS = 20000L;
    private static final int MAX_TRACKED_IDS = 128;

    private static final SecureRandom RNG = new SecureRandom();
    private static final AtomicInteger EVENT_SEQ = new AtomicInteger(0);
    private static final char[] B64_ALPHABET =
            "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/".toCharArray();
    private static final int[] B64_DECODE = buildDecodeTable();

    public interface Listener {
        void onConnected();
        void onSessionUpdated();
        void onAudioDelta(byte[] pcm16);
        void onTranscriptDelta(String delta);
        void onInputTranscript(String transcript);
        void onFunctionCall(String callId, String name, String arguments);
        void onError(String message);
        void onClosed();
    }

    public interface LifecycleListener {
        void onSessionCreated(String sessionId);
        void onSpeechStarted();
        void onSpeechStopped();
        void onThinkingDelta(String delta);
        void onAudioDone(String responseId);
        void onResponseDone(String responseId, String status);
    }

    private final String wsUrl;
    private final String apiKey;
    private final Listener listener;
    private volatile LifecycleListener lifecycleListener;

    private final Object sendLock = new Object();
    private final Object stateLock = new Object();
    private final AtomicBoolean connected = new AtomicBoolean(false);
    private final AtomicBoolean closing = new AtomicBoolean(false);
    private final AtomicBoolean sessionCreated = new AtomicBoolean(false);
    private final CountDownLatch sessionCreatedBarrier = new CountDownLatch(1);
    private volatile CountDownLatch sessionUpdatedBarrier;

    private final Set<String> activeResponseIds = new HashSet<String>();
    private final LinkedHashSet<String> discardedResponseIds = new LinkedHashSet<String>();
    private final LinkedHashSet<String> emittedCallIds = new LinkedHashSet<String>();
    private String currentResponseId = "";
    private boolean responseInProgress = false;
    private long responseCreateSentAtMs = 0L;

    private Socket socket;
    private BufferedInputStream in;
    private OutputStream out;
    private Thread readThread;
    private Thread pingThread;

    public DshGoRealtimeClient(String wsUrl, String apiKey, Listener listener) {
        this.wsUrl = wsUrl != null ? wsUrl.trim() : "";
        this.apiKey = apiKey != null ? apiKey.trim() : "";
        this.listener = listener;
    }

    public void setLifecycleListener(LifecycleListener l) {
        this.lifecycleListener = l;
    }

    public static boolean isStepFunEndpoint(String url) {
        if (url == null || url.isEmpty()) return false;
        String lower = url.toLowerCase(Locale.US);
        return lower.contains("api.stepfun.com")
                || lower.contains("api.stepfun.ai")
                || lower.contains("stepaudio")
                || lower.contains("step-");
    }

    /**
     * Pure JVM-testable classifier for benign Realtime RTT race errors (e.g. client sent
     * response.cancel just as server emitted response.done, or server_vad auto-created a response
     * milliseconds before client sent response.create).
     */
    public static boolean isBenignRaceError(String code, String message) {
        String c = code != null ? code.toLowerCase(Locale.US) : "";
        String m = message != null ? message.toLowerCase(Locale.US) : "";
        if (c.contains("response_cancel_not_active") || c.contains("no_active_response")
                || c.contains("conversation_already_has_active_response")) {
            return true;
        }
        return m.contains("no ongoing")
                || m.contains("no active response")
                || m.contains("cancellation failed")
                || m.contains("cancel failed")
                || m.contains("already has an active response")
                || m.contains("active response in progress");
    }

    private static boolean isAlreadyActiveResponseError(String code, String message) {
        String c = code != null ? code.toLowerCase(Locale.US) : "";
        String m = message != null ? message.toLowerCase(Locale.US) : "";
        return c.contains("conversation_already_has_active_response")
                || m.contains("already has an active response")
                || m.contains("active response in progress");
    }

    public static JSONObject buildSessionUpdateJson(String instructions, JSONArray tools, String voice) {
        return buildSessionUpdateJson(instructions, tools, voice, false, false, 300, 500, 2500);
    }

    public static JSONObject buildSessionUpdateJson(String instructions, JSONArray tools, String voice,
                                                    boolean stepFunDialect, boolean enableWebSearch,
                                                    int vadPrefixMs, int vadSilenceMs, int vadEnergyThreshold) {
        JSONObject session = new JSONObject();
        JSONArray modalities = new JSONArray();
        if (stepFunDialect) {
            modalities.put("text");
            modalities.put("audio");
            put(session, "modalities", modalities);
            put(session, "instructions", instructions != null ? instructions : "");
            put(session, "voice", (voice != null && voice.trim().length() > 0) ? voice.trim() : DshGoProviders.DEFAULT_REALTIME_VOICE);
            put(session, "input_audio_format", "pcm16");
            put(session, "output_audio_format", "pcm16");
            JSONObject vad = new JSONObject();
            put(vad, "type", "server_vad");
            put(vad, "prefix_padding_ms", Math.max(0, vadPrefixMs));
            put(vad, "silence_duration_ms", Math.max(100, vadSilenceMs));
            put(vad, "energy_awakeness_threshold", Math.max(100, vadEnergyThreshold));
            put(session, "turn_detection", vad);

            JSONArray stepTools = wrapToolsForStepFun(tools);
            if (enableWebSearch) {
                JSONObject wsTool = new JSONObject();
                put(wsTool, "type", "web_search");
                stepTools.put(wsTool);
            }
            if (stepTools.length() > 0) {
                put(session, "tools", stepTools);
                put(session, "tool_choice", "auto");
            }
        } else {
            modalities.put("audio");
            modalities.put("text");
            put(session, "modalities", modalities);
            put(session, "instructions", instructions != null ? instructions : "");
            put(session, "voice", (voice != null && voice.trim().length() > 0) ? voice.trim() : "alloy");
            put(session, "input_audio_format", "pcm16");
            put(session, "output_audio_format", "pcm16");
            JSONObject tx = new JSONObject();
            put(tx, "model", "whisper-1");
            put(session, "input_audio_transcription", tx);
            JSONObject vad = new JSONObject();
            put(vad, "type", "server_vad");
            put(vad, "threshold", 0.5);
            put(vad, "prefix_padding_ms", Math.max(0, vadPrefixMs));
            put(vad, "silence_duration_ms", Math.max(100, vadSilenceMs));
            put(session, "turn_detection", vad);
            if (tools != null && tools.length() > 0) {
                put(session, "tools", flattenToolsForRealtime(tools));
                put(session, "tool_choice", "auto");
            }
        }

        JSONObject root = new JSONObject();
        put(root, "event_id", "client_" + EVENT_SEQ.incrementAndGet());
        put(root, "type", "session.update");
        put(root, "session", session);
        return root;
    }

    private static JSONArray wrapToolsForStepFun(JSONArray tools) {
        JSONArray out = new JSONArray();
        if (tools == null) return out;
        for (int i = 0; i < tools.length(); i++) {
            JSONObject t = tools.optJSONObject(i);
            if (t == null) continue;
            if (t.optJSONObject("function") != null && "function".equals(t.optString("type", ""))) {
                out.put(copyJson(t));
            } else if ("web_search".equals(t.optString("type", ""))) {
                out.put(copyJson(t));
            } else if (t.has("name")) {
                JSONObject fn = new JSONObject();
                put(fn, "name", t.optString("name", ""));
                put(fn, "description", t.optString("description", ""));
                JSONObject params = t.has("parameters") ? t.optJSONObject("parameters") : t.optJSONObject("inputSchema");
                if (params != null) put(fn, "parameters", copyJson(params));
                JSONObject wrap = new JSONObject();
                put(wrap, "type", "function");
                put(wrap, "function", fn);
                out.put(wrap);
            }
        }
        return out;
    }

    private static JSONArray flattenToolsForRealtime(JSONArray tools) {
        JSONArray out = new JSONArray();
        for (int i = 0; i < tools.length(); i++) {
            JSONObject t = tools.optJSONObject(i);
            if (t == null) continue;
            JSONObject fn = t.optJSONObject("function");
            if (fn != null && "function".equals(t.optString("type", ""))) {
                JSONObject rt = new JSONObject();
                put(rt, "type", "function");
                put(rt, "name", fn.optString("name", ""));
                put(rt, "description", fn.optString("description", ""));
                JSONObject params = fn.optJSONObject("parameters");
                if (params != null) put(rt, "parameters", copyJson(params));
                out.put(rt);
            } else {
                out.put(copyJson(t));
            }
        }
        return out;
    }

    public boolean isConnected() {
        return connected.get();
    }

    public boolean hasActiveResponse() {
        synchronized (stateLock) {
            return responseInProgress || !activeResponseIds.isEmpty();
        }
    }

    /**
     * Blocks until the current server response finishes ({@code response.done} / cancel / close)
     * or {@code timeoutMs} elapses. Used before sending {@code response.create} after tool outputs.
     */
    public boolean awaitResponseIdle(long timeoutMs) {
        long deadline = System.currentTimeMillis() + Math.max(0L, timeoutMs);
        synchronized (stateLock) {
            while ((responseInProgress || !activeResponseIds.isEmpty()) && connected.get() && !closing.get()) {
                long rem = deadline - System.currentTimeMillis();
                if (rem <= 0L) return false;
                try {
                    stateLock.wait(rem);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    return false;
                }
            }
            return !responseInProgress && activeResponseIds.isEmpty();
        }
    }

    public synchronized void connect(int timeoutMs) throws IOException {
        if (connected.get()) return;
        closing.set(false);

        URI uri;
        try {
            uri = URI.create(wsUrl);
        } catch (IllegalArgumentException e) {
            throw new IOException("Invalid WebSocket URL");
        }
        String scheme = uri.getScheme() != null ? uri.getScheme().toLowerCase(Locale.US) : "";
        boolean secure;
        if ("wss".equals(scheme)) {
            secure = true;
        } else if ("ws".equals(scheme)) {
            secure = false;
        } else {
            throw new IOException("Unsupported WebSocket scheme: " + scheme);
        }
        String host = uri.getHost();
        if (host == null || host.isEmpty()) throw new IOException("Missing WebSocket host");
        int port = uri.getPort() > 0 ? uri.getPort() : (secure ? 443 : 80);
        String path = (uri.getRawPath() == null || uri.getRawPath().isEmpty()) ? "/" : uri.getRawPath();
        if (uri.getRawQuery() != null && uri.getRawQuery().length() > 0) {
            path = path + "?" + uri.getRawQuery();
        }

        int effTimeout = timeoutMs > 0 ? timeoutMs : 10000;
        Socket raw = new Socket();
        raw.connect(new InetSocketAddress(host, port), effTimeout);
        raw.setSoTimeout(0);
        Socket sock = secure
                ? ((SSLSocketFactory) SSLSocketFactory.getDefault()).createSocket(raw, host, port, true)
                : raw;

        this.socket = sock;
        this.in = new BufferedInputStream(sock.getInputStream());
        this.out = sock.getOutputStream();

        byte[] nonce = new byte[16];
        RNG.nextBytes(nonce);
        String wsKey = base64Encode(nonce, 0, nonce.length);
        String hostHeader = ((secure && port == 443) || (!secure && port == 80)) ? host : (host + ":" + port);

        StringBuilder req = new StringBuilder();
        req.append("GET ").append(path).append(" HTTP/1.1\r\n");
        req.append("Host: ").append(hostHeader).append("\r\n");
        req.append("Upgrade: websocket\r\n");
        req.append("Connection: Upgrade\r\n");
        req.append("Sec-WebSocket-Key: ").append(wsKey).append("\r\n");
        req.append("Sec-WebSocket-Version: 13\r\n");
        if (apiKey.length() > 0) {
            req.append("Authorization: Bearer ").append(apiKey).append("\r\n");
        }
        req.append("\r\n");
        out.write(req.toString().getBytes("ISO-8859-1"));
        out.flush();

        String respHdr = readHttpHeaders(in);
        if (!respHdr.startsWith("HTTP/1.1 101") && !respHdr.startsWith("HTTP/1.0 101")) {
            close();
            int eol = respHdr.indexOf('\r');
            if (eol < 0) eol = respHdr.indexOf('\n');
            String statusLine = (eol > 0 ? respHdr.substring(0, eol) : respHdr).trim();
            throw new IOException("WebSocket upgrade failed: " + DshGoProviders.scrubSecrets(statusLine));
        }
        String expectedAccept = computeAccept(wsKey);
        if (!headerContainsValue(respHdr, "sec-websocket-accept", expectedAccept)) {
            close();
            throw new IOException("Invalid Sec-WebSocket-Accept header");
        }

        connected.set(true);
        if (listener != null) listener.onConnected();

        readThread = new Thread(new Runnable() {
            @Override public void run() { readLoop(); }
        }, "dshgo-rt-ws");
        readThread.setDaemon(true);
        readThread.start();

        pingThread = new Thread(new Runnable() {
            @Override public void run() { pingLoop(); }
        }, "dshgo-rt-ping");
        pingThread.setDaemon(true);
        pingThread.start();
    }

    public boolean awaitSessionCreated(long timeoutMs) {
        if (sessionCreated.get()) return true;
        try {
            return sessionCreatedBarrier.await(timeoutMs > 0 ? timeoutMs : 3000L, TimeUnit.MILLISECONDS);
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
            return sessionCreated.get();
        }
    }

    public boolean sendSessionUpdate(String instructions, JSONArray tools, String voice, long timeoutMs) {
        boolean isStep = isStepFunEndpoint(wsUrl);
        return sendSessionUpdate(instructions, tools, voice, isStep, 300, 2500, timeoutMs);
    }

    public boolean sendSessionUpdate(String instructions, JSONArray tools, String voice,
                                     boolean enableWebSearch, int vadSilenceMs, int vadEnergyThreshold,
                                     long timeoutMs) {
        CountDownLatch barrier = new CountDownLatch(1);
        this.sessionUpdatedBarrier = barrier;
        boolean stepFun = isStepFunEndpoint(wsUrl);
        JSONObject payload = buildSessionUpdateJson(
                instructions, tools, voice, stepFun, enableWebSearch, 300, vadSilenceMs, vadEnergyThreshold);
        if (!sendText(payload.toString())) {
            this.sessionUpdatedBarrier = null;
            return false;
        }
        try {
            return barrier.await(timeoutMs > 0 ? timeoutMs : 5000L, TimeUnit.MILLISECONDS);
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
            return false;
        } finally {
            if (this.sessionUpdatedBarrier == barrier) this.sessionUpdatedBarrier = null;
        }
    }

    public boolean appendInputAudio(byte[] pcm16, int len) {
        if (pcm16 == null || len <= 0) return false;
        JSONObject o = new JSONObject();
        put(o, "event_id", "client_" + EVENT_SEQ.incrementAndGet());
        put(o, "type", "input_audio_buffer.append");
        put(o, "audio", base64Encode(pcm16, 0, Math.min(len, pcm16.length)));
        return sendText(o.toString());
    }

    public boolean commitInputAudio() {
        JSONObject o = new JSONObject();
        put(o, "event_id", "client_" + EVENT_SEQ.incrementAndGet());
        put(o, "type", "input_audio_buffer.commit");
        return sendText(o.toString());
    }

    /**
     * Cancels the currently active server response, if any.
     * Avoids sending {@code response.cancel} when no server response is in progress so StepAudio 3
     * does not emit spurious "no ongoing response" errors.
     */
    public boolean cancelResponse() {
        boolean hadActive;
        synchronized (stateLock) {
            hadActive = responseInProgress || !activeResponseIds.isEmpty();
            discardActiveResponsesLocked();
            responseInProgress = false;
            currentResponseId = "";
            responseCreateSentAtMs = 0L;
            stateLock.notifyAll();
        }
        if (!hadActive) return false;
        JSONObject o = new JSONObject();
        put(o, "event_id", "client_" + EVENT_SEQ.incrementAndGet());
        put(o, "type", "response.cancel");
        return sendText(o.toString());
    }

    public boolean sendToolOutputOnly(String callId, JSONObject output) {
        JSONObject item = new JSONObject();
        put(item, "type", "function_call_output");
        put(item, "call_id", callId != null ? callId : "");
        put(item, "output", output != null ? DshGoProviders.scrubSecrets(output.toString()) : "{}");
        JSONObject createItem = new JSONObject();
        put(createItem, "event_id", "client_" + EVENT_SEQ.incrementAndGet());
        put(createItem, "type", "conversation.item.create");
        put(createItem, "item", item);
        return sendText(createItem.toString());
    }

    public boolean sendResponseCreate() {
        synchronized (stateLock) {
            responseCreateSentAtMs = System.currentTimeMillis();
        }
        JSONObject createResp = new JSONObject();
        put(createResp, "event_id", "client_" + EVENT_SEQ.incrementAndGet());
        put(createResp, "type", "response.create");
        return sendText(createResp.toString());
    }

    /**
     * Sends {@code response.create} only when no response is active or recently requested,
     * preventing duplicate overlapping responses after multi-tool execution or server_vad triggers.
     */
    public boolean sendResponseCreateIfIdle() {
        long now = System.currentTimeMillis();
        synchronized (stateLock) {
            if (responseInProgress || !activeResponseIds.isEmpty()) return false;
            if (responseCreateSentAtMs > 0L && (now - responseCreateSentAtMs) < 2000L) return false;
            responseCreateSentAtMs = now;
        }
        JSONObject createResp = new JSONObject();
        put(createResp, "event_id", "client_" + EVENT_SEQ.incrementAndGet());
        put(createResp, "type", "response.create");
        boolean sent = sendText(createResp.toString());
        if (!sent) {
            synchronized (stateLock) {
                if (responseCreateSentAtMs == now) responseCreateSentAtMs = 0L;
            }
        }
        return sent;
    }

    /**
     * Watchdog recovery hook: clears a wedged responseInProgress state if a server response.done
     * packet was dropped by transient mobile-network loss.
     */
    public void forceResetResponseIdle() {
        synchronized (stateLock) {
            activeResponseIds.clear();
            currentResponseId = "";
            responseInProgress = false;
            responseCreateSentAtMs = 0L;
            stateLock.notifyAll();
        }
    }

    public boolean sendToolOutput(String callId, JSONObject output) {
        if (!sendToolOutputOnly(callId, output)) return false;
        return sendResponseCreateIfIdle();
    }

    public boolean sendUserTextMessage(String text) {
        if (text == null || text.trim().isEmpty()) return false;
        if (hasActiveResponse()) {
            cancelResponse();
        }
        JSONObject contentPart = new JSONObject();
        put(contentPart, "type", "input_text");
        put(contentPart, "text", DshGoProviders.scrubSecrets(text.trim()));
        JSONArray contentArr = new JSONArray();
        contentArr.put(contentPart);
        JSONObject item = new JSONObject();
        put(item, "type", "message");
        put(item, "role", "user");
        put(item, "content", contentArr);
        JSONObject createItem = new JSONObject();
        put(createItem, "event_id", "client_" + EVENT_SEQ.incrementAndGet());
        put(createItem, "type", "conversation.item.create");
        put(createItem, "item", item);
        if (!sendText(createItem.toString())) return false;
        return sendResponseCreate();
    }

    public boolean sendText(String text) {
        if (!connected.get() || text == null) return false;
        try {
            sendFrame(0x1, text.getBytes("UTF-8"));
            return true;
        } catch (IOException e) {
            notifyError(DshGoProviders.scrubSecrets(String.valueOf(e.getMessage())));
            return false;
        }
    }

    public void close() {
        if (!closing.compareAndSet(false, true)) return;
        boolean wasConnected = connected.getAndSet(false);
        synchronized (stateLock) {
            activeResponseIds.clear();
            currentResponseId = "";
            responseInProgress = false;
            responseCreateSentAtMs = 0L;
            stateLock.notifyAll();
        }
        sessionCreatedBarrier.countDown();
        CountDownLatch barrier = this.sessionUpdatedBarrier;
        if (barrier != null) barrier.countDown();
        Thread pt = this.pingThread;
        this.pingThread = null;
        if (pt != null) pt.interrupt();
        if (wasConnected) {
            try { sendFrame(0x8, new byte[0]); } catch (Throwable ignored) { }
        }
        Socket s = this.socket;
        this.socket = null;
        if (s != null) {
            try { s.close(); } catch (Throwable ignored) { }
        }
        if (wasConnected && listener != null) {
            listener.onClosed();
        }
    }

    private void pingLoop() {
        while (connected.get() && !closing.get()) {
            try {
                Thread.sleep(KEEPALIVE_INTERVAL_MS);
            } catch (InterruptedException ie) {
                break;
            }
            if (!connected.get() || closing.get()) break;
            try {
                sendFrame(0x9, new byte[0]);
            } catch (IOException e) {
                if (!closing.get()) {
                    notifyError("WebSocket keepalive failed: " + DshGoProviders.scrubSecrets(String.valueOf(e.getMessage())));
                }
                close();
                break;
            }
        }
    }

    private void readLoop() {
        ByteArrayOutputStream fragBuf = new ByteArrayOutputStream();
        int fragOpcode = -1;
        try {
            while (connected.get() && !closing.get()) {
                int b0 = in.read();
                if (b0 < 0) break;
                int b1 = in.read();
                if (b1 < 0) break;
                boolean fin = (b0 & 0x80) != 0;
                int opcode = b0 & 0x0F;
                boolean masked = (b1 & 0x80) != 0;
                long len = b1 & 0x7F;
                if (len == 126) {
                    len = ((readByte() << 8) | readByte());
                } else if (len == 127) {
                    len = 0;
                    for (int i = 0; i < 8; i++) len = (len << 8) | readByte();
                }
                if (len < 0 || len > MAX_FRAME_BYTES) {
                    throw new IOException("WebSocket frame exceeds size limit");
                }
                byte[] mask = null;
                if (masked) {
                    mask = new byte[4];
                    readFully(in, mask, 0, 4);
                }
                byte[] payload = new byte[(int) len];
                if (len > 0) readFully(in, payload, 0, (int) len);
                if (masked && mask != null) {
                    for (int i = 0; i < payload.length; i++) payload[i] ^= mask[i & 3];
                }

                if (opcode == 0x8) {
                    break;
                } else if (opcode == 0x9) {
                    try { sendFrame(0xA, payload); } catch (IOException ignored) { }
                } else if (opcode == 0xA) {
                    // Pong ignored.
                } else if (opcode == 0x1 || opcode == 0x0) {
                    if (opcode == 0x1) {
                        fragOpcode = 0x1;
                        fragBuf.reset();
                    }
                    fragBuf.write(payload);
                    if (fin && fragOpcode == 0x1) {
                        handleMessage(new String(fragBuf.toByteArray(), "UTF-8"));
                        fragBuf.reset();
                        fragOpcode = -1;
                    }
                }
            }
        } catch (Throwable t) {
            if (!closing.get()) {
                notifyError(DshGoProviders.scrubSecrets(String.valueOf(t.getMessage())));
            }
        } finally {
            close();
        }
    }

    /** Parses a single JSON server event; public for deterministic JVM unit tests. */
    public void handleMessage(String raw) {
        if (raw == null || raw.isEmpty()) return;
        JSONObject msg;
        try {
            msg = new JSONObject(raw);
        } catch (JSONException ignored) {
            return;
        }
        String type = msg.optString("type", "");
        LifecycleListener lc = this.lifecycleListener;

        if ("session.created".equals(type)) {
            sessionCreated.set(true);
            sessionCreatedBarrier.countDown();
            JSONObject sess = msg.optJSONObject("session");
            String sid = sess != null ? sess.optString("id", "") : msg.optString("session_id", "");
            if (lc != null) lc.onSessionCreated(sid);
        } else if ("session.updated".equals(type)) {
            CountDownLatch barrier = this.sessionUpdatedBarrier;
            if (barrier != null) barrier.countDown();
            if (listener != null) listener.onSessionUpdated();
        } else if ("input_audio_buffer.speech_started".equals(type)) {
            synchronized (stateLock) {
                discardActiveResponsesLocked();
                responseInProgress = false;
                currentResponseId = "";
                responseCreateSentAtMs = 0L;
                stateLock.notifyAll();
            }
            if (lc != null) lc.onSpeechStarted();
        } else if ("input_audio_buffer.speech_stopped".equals(type)) {
            if (lc != null) lc.onSpeechStopped();
        } else if ("response.created".equals(type)) {
            String rid = extractResponseId(msg);
            synchronized (stateLock) {
                // Supersede any stale active response IDs so overlapping audio/text never interleaves.
                for (String oldId : activeResponseIds) {
                    if (!oldId.equals(rid)) discardedResponseIds.add(oldId);
                }
                activeResponseIds.clear();
                if (rid.length() > 0) {
                    activeResponseIds.add(rid);
                    discardedResponseIds.remove(rid);
                    currentResponseId = rid;
                }
                trimSetLocked(discardedResponseIds);
                responseInProgress = true;
                responseCreateSentAtMs = 0L;
            }
        } else if ("response.thinking.delta".equals(type)) {
            String rid = extractResponseId(msg);
            if (isStaleOrDiscarded(rid)) return;
            String delta = msg.optString("delta", "");
            if (delta.length() > 0 && lc != null) lc.onThinkingDelta(delta);
        } else if ("response.audio.delta".equals(type)) {
            String rid = extractResponseId(msg);
            if (isStaleOrDiscarded(rid)) return;
            String b64 = msg.optString("delta", "");
            if (b64.length() > 0 && listener != null) {
                byte[] pcm = base64Decode(b64);
                if (pcm.length > 0) listener.onAudioDelta(pcm);
            }
        } else if ("response.audio.done".equals(type)) {
            String rid = extractResponseId(msg);
            if (isStaleOrDiscarded(rid)) return;
            if (lc != null) lc.onAudioDone(rid);
        } else if ("response.audio_transcript.delta".equals(type) || "response.text.delta".equals(type)) {
            String rid = extractResponseId(msg);
            if (isStaleOrDiscarded(rid)) return;
            String delta = msg.optString("delta", "");
            if (delta.length() > 0 && listener != null) listener.onTranscriptDelta(delta);
        } else if ("conversation.item.input_audio_transcription.completed".equals(type)) {
            String tx = msg.optString("transcript", "");
            if (tx.length() > 0 && listener != null) listener.onInputTranscript(tx);
        } else if ("response.function_call_arguments.done".equals(type)) {
            String rid = extractResponseId(msg);
            if (isStaleOrDiscarded(rid)) return;
            emitFunctionCallDedup(
                    msg.optString("call_id", ""),
                    msg.optString("name", ""),
                    msg.optString("arguments", "{}"));
        } else if ("response.done".equals(type) || "response.cancelled".equals(type)) {
            JSONObject resp = msg.optJSONObject("response");
            String rid = extractResponseId(msg);
            String status = resp != null ? resp.optString("status", "")
                    : ("response.cancelled".equals(type) ? "cancelled" : msg.optString("status", ""));
            boolean wasDiscarded = isDiscarded(rid);
            // Dispatch any function_call outputs BEFORE releasing responseInProgress so parallel tool
            // handlers register with PostToolReportGate before any single fast tool can fire response.create.
            if (!wasDiscarded && !"cancelled".equalsIgnoreCase(status) && resp != null) {
                JSONArray outputs = resp.optJSONArray("output");
                if (outputs != null) {
                    for (int i = 0; i < outputs.length(); i++) {
                        JSONObject item = outputs.optJSONObject(i);
                        if (item != null && "function_call".equals(item.optString("type", ""))) {
                            emitFunctionCallDedup(
                                    item.optString("call_id", item.optString("id", "")),
                                    item.optString("name", ""),
                                    item.optString("arguments", "{}"));
                        }
                    }
                }
            }
            synchronized (stateLock) {
                boolean removedActive = false;
                if (rid.length() > 0) {
                    removedActive = activeResponseIds.remove(rid);
                    discardedResponseIds.remove(rid);
                    if (rid.equals(currentResponseId)) currentResponseId = "";
                } else if (!wasDiscarded) {
                    removedActive = responseInProgress || !activeResponseIds.isEmpty();
                    activeResponseIds.clear();
                    currentResponseId = "";
                }
                if (!wasDiscarded && (removedActive || activeResponseIds.isEmpty()) && activeResponseIds.isEmpty()) {
                    responseInProgress = false;
                    responseCreateSentAtMs = 0L;
                    stateLock.notifyAll();
                }
            }
            if (!wasDiscarded && lc != null) lc.onResponseDone(rid, status);
        } else if ("error".equals(type)) {
            JSONObject errObj = msg.optJSONObject("error");
            String errCode = errObj != null ? errObj.optString("code", "") : "";
            String errMsg = errObj != null ? errObj.optString("message", errObj.toString()) : msg.toString();
            if (isBenignRaceError(errCode, errMsg)) {
                synchronized (stateLock) {
                    responseCreateSentAtMs = 0L;
                    if (isAlreadyActiveResponseError(errCode, errMsg)) {
                        responseInProgress = true;
                    } else {
                        responseInProgress = false;
                        activeResponseIds.clear();
                        currentResponseId = "";
                        stateLock.notifyAll();
                    }
                }
                return;
            }
            synchronized (stateLock) {
                responseCreateSentAtMs = 0L;
                stateLock.notifyAll();
            }
            notifyError(DshGoProviders.scrubSecrets(errMsg));
        }
    }

    private void emitFunctionCallDedup(String callId, String name, String arguments) {
        if (name == null || name.trim().isEmpty()) return;
        String id = callId != null ? callId.trim() : "";
        if (id.length() > 0) {
            synchronized (stateLock) {
                if (emittedCallIds.contains(id)) return;
                emittedCallIds.add(id);
                trimSetLocked(emittedCallIds);
            }
        }
        if (listener != null) {
            listener.onFunctionCall(id, name.trim(), arguments != null ? arguments : "{}");
        }
    }

    private boolean isDiscarded(String responseId) {
        if (responseId == null || responseId.isEmpty()) return false;
        synchronized (stateLock) {
            return discardedResponseIds.contains(responseId);
        }
    }

    private boolean isStaleOrDiscarded(String responseId) {
        if (responseId == null || responseId.isEmpty()) return false;
        synchronized (stateLock) {
            if (discardedResponseIds.contains(responseId)) return true;
            return currentResponseId.length() > 0 && !currentResponseId.equals(responseId);
        }
    }

    private void discardActiveResponsesLocked() {
        for (String id : activeResponseIds) {
            discardedResponseIds.add(id);
        }
        activeResponseIds.clear();
        trimSetLocked(discardedResponseIds);
    }

    private static void trimSetLocked(LinkedHashSet<String> set) {
        while (set.size() > MAX_TRACKED_IDS) {
            String first = set.iterator().next();
            set.remove(first);
        }
    }

    private static String extractResponseId(JSONObject msg) {
        String rid = msg.optString("response_id", "");
        if (rid.length() > 0) return rid;
        JSONObject resp = msg.optJSONObject("response");
        return resp != null ? resp.optString("id", "") : "";
    }

    private void sendFrame(int opcode, byte[] payload) throws IOException {
        synchronized (sendLock) {
            if (out == null) throw new IOException("WebSocket closed");
            byte[] data = payload != null ? payload : new byte[0];
            out.write(0x80 | (opcode & 0x0F));
            int len = data.length;
            if (len <= 125) {
                out.write(0x80 | len);
            } else if (len <= 65535) {
                out.write(0x80 | 126);
                out.write((len >> 8) & 0xFF);
                out.write(len & 0xFF);
            } else {
                out.write(0x80 | 127);
                long ll = len;
                for (int i = 7; i >= 0; i--) out.write((int) ((ll >> (i * 8)) & 0xFF));
            }
            byte[] mask = new byte[4];
            RNG.nextBytes(mask);
            out.write(mask);
            byte[] masked = new byte[len];
            for (int i = 0; i < len; i++) masked[i] = (byte) (data[i] ^ mask[i & 3]);
            if (len > 0) out.write(masked);
            out.flush();
        }
    }

    private int readByte() throws IOException {
        int b = in.read();
        if (b < 0) throw new EOFException("Unexpected EOF in WebSocket frame");
        return b;
    }

    private static void readFully(InputStream in, byte[] buf, int off, int len) throws IOException {
        int pos = 0;
        while (pos < len) {
            int n = in.read(buf, off + pos, len - pos);
            if (n < 0) throw new EOFException("Unexpected EOF reading WebSocket payload");
            pos += n;
        }
    }

    private static String readHttpHeaders(InputStream in) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        int state = 0;
        while (bos.size() < 16384) {
            int b = in.read();
            if (b < 0) throw new EOFException("EOF during WebSocket handshake");
            bos.write(b);
            if (state == 0 && b == '\r') state = 1;
            else if (state == 1 && b == '\n') state = 2;
            else if (state == 2 && b == '\r') state = 3;
            else if (state == 3 && b == '\n') break;
            else state = 0;
        }
        return new String(bos.toByteArray(), "ISO-8859-1");
    }

    private static String computeAccept(String key) throws IOException {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-1");
            byte[] digest = md.digest((key + WS_GUID).getBytes("ISO-8859-1"));
            return base64Encode(digest, 0, digest.length);
        } catch (Throwable e) {
            throw new IOException("SHA-1 unavailable", e);
        }
    }

    private static boolean headerContainsValue(String headers, String lowerName, String expected) {
        String[] lines = headers.split("\\r?\\n");
        for (String line : lines) {
            int c = line.indexOf(':');
            if (c <= 0) continue;
            String k = line.substring(0, c).trim().toLowerCase(Locale.US);
            if (lowerName.equals(k)) {
                String v = line.substring(c + 1).trim();
                return expected.equals(v);
            }
        }
        return false;
    }

    private void notifyError(String msg) {
        if (listener != null) listener.onError(msg);
    }

    private static JSONObject copyJson(JSONObject src) {
        if (src == null) return new JSONObject();
        try {
            return new JSONObject(src.toString());
        } catch (JSONException e) {
            return new JSONObject();
        }
    }

    /** Pure-Java Base64 encoder (API 16+ and JVM unit-test safe). */
    public static String base64Encode(byte[] data, int off, int len) {
        if (data == null || len <= 0) return "";
        StringBuilder sb = new StringBuilder(((len + 2) / 3) * 4);
        int end = off + len;
        int i = off;
        while (i < end) {
            int b0 = data[i++] & 0xFF;
            int b1 = i < end ? (data[i++] & 0xFF) : -1;
            int b2 = i < end ? (data[i++] & 0xFF) : -1;
            sb.append(B64_ALPHABET[b0 >> 2]);
            sb.append(B64_ALPHABET[((b0 & 0x03) << 4) | (b1 >= 0 ? (b1 >> 4) : 0)]);
            sb.append(b1 >= 0 ? B64_ALPHABET[((b1 & 0x0F) << 2) | (b2 >= 0 ? (b2 >> 6) : 0)] : '=');
            sb.append(b2 >= 0 ? B64_ALPHABET[b2 & 0x3F] : '=');
        }
        return sb.toString();
    }

    /** Pure-Java Base64 decoder (API 16+ and JVM unit-test safe). */
    public static byte[] base64Decode(String b64) {
        if (b64 == null || b64.isEmpty()) return new byte[0];
        ByteArrayOutputStream bos = new ByteArrayOutputStream((b64.length() * 3) / 4);
        int buf = 0;
        int bits = 0;
        for (int i = 0; i < b64.length(); i++) {
            char ch = b64.charAt(i);
            if (ch == '=') break;
            if (ch > 127) continue;
            int v = B64_DECODE[ch];
            if (v < 0) continue;
            buf = (buf << 6) | v;
            bits += 6;
            if (bits >= 8) {
                bits -= 8;
                bos.write((buf >> bits) & 0xFF);
            }
        }
        return bos.toByteArray();
    }

    private static int[] buildDecodeTable() {
        int[] t = new int[128];
        for (int i = 0; i < t.length; i++) t[i] = -1;
        for (int i = 0; i < B64_ALPHABET.length; i++) t[B64_ALPHABET[i]] = i;
        return t;
    }

    private static void put(JSONObject o, String k, Object v) {
        try { o.put(k, v); } catch (JSONException ignored) { }
    }
}
