package com.stradaos.launcher;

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
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import javax.net.ssl.SSLSocketFactory;

/**
 * Minimal pure-Java RFC 6455 WebSocket client for OpenAI-compatible realtime voice APIs
 * (HeartBeat-derived). Zero external deps, minSdk 16 compatible, includes pure-Java Base64.
 */
public final class DshGoRealtimeClient {

    private static final String WS_GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11";
    private static final int MAX_FRAME_BYTES = 4 * 1024 * 1024;
    private static final SecureRandom RNG = new SecureRandom();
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

    private final String wsUrl;
    private final String apiKey;
    private final Listener listener;

    private final Object sendLock = new Object();
    private final AtomicBoolean connected = new AtomicBoolean(false);
    private final AtomicBoolean closing = new AtomicBoolean(false);
    private volatile CountDownLatch sessionBarrier;
    private Socket socket;
    private BufferedInputStream in;
    private OutputStream out;
    private Thread readThread;

    public DshGoRealtimeClient(String wsUrl, String apiKey, Listener listener) {
        this.wsUrl = wsUrl != null ? wsUrl.trim() : "";
        this.apiKey = apiKey != null ? apiKey.trim() : "";
        this.listener = listener;
    }

    public static JSONObject buildSessionUpdateJson(String instructions, JSONArray tools, String voice) {
        JSONObject session = new JSONObject();
        JSONArray modalities = new JSONArray();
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
        put(vad, "prefix_padding_ms", 300);
        put(vad, "silence_duration_ms", 500);
        put(session, "turn_detection", vad);
        if (tools != null && tools.length() > 0) {
            put(session, "tools", flattenToolsForRealtime(tools));
            put(session, "tool_choice", "auto");
        }
        JSONObject root = new JSONObject();
        put(root, "type", "session.update");
        put(root, "session", session);
        return root;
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
                if (params != null) put(rt, "parameters", params);
                out.put(rt);
            } else {
                out.put(t);
            }
        }
        return out;
    }

    public boolean isConnected() {
        return connected.get();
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
        String scheme = uri.getScheme() != null ? uri.getScheme().toLowerCase(java.util.Locale.US) : "";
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
        raw.setSoTimeout(0); // Read loop blocks until frame or close.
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
            throw new IOException("WebSocket upgrade failed");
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
    }

    public boolean sendSessionUpdate(String instructions, JSONArray tools, String voice, long timeoutMs) {
        CountDownLatch barrier = new CountDownLatch(1);
        this.sessionBarrier = barrier;
        JSONObject payload = buildSessionUpdateJson(instructions, tools, voice);
        if (!sendText(payload.toString())) {
            this.sessionBarrier = null;
            return false;
        }
        try {
            return barrier.await(timeoutMs > 0 ? timeoutMs : 5000L, TimeUnit.MILLISECONDS);
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
            return false;
        } finally {
            if (this.sessionBarrier == barrier) this.sessionBarrier = null;
        }
    }

    public boolean appendInputAudio(byte[] pcm16, int len) {
        if (pcm16 == null || len <= 0) return false;
        JSONObject o = new JSONObject();
        put(o, "type", "input_audio_buffer.append");
        put(o, "audio", base64Encode(pcm16, 0, Math.min(len, pcm16.length)));
        return sendText(o.toString());
    }

    public boolean commitInputAudio() {
        JSONObject o = new JSONObject();
        put(o, "type", "input_audio_buffer.commit");
        return sendText(o.toString());
    }

    public boolean cancelResponse() {
        JSONObject o = new JSONObject();
        put(o, "type", "response.cancel");
        return sendText(o.toString());
    }

    public boolean sendToolOutput(String callId, JSONObject output) {
        JSONObject item = new JSONObject();
        put(item, "type", "function_call_output");
        put(item, "call_id", callId != null ? callId : "");
        put(item, "output", output != null ? DshGoProviders.scrubSecrets(output.toString()) : "{}");
        JSONObject createItem = new JSONObject();
        put(createItem, "type", "conversation.item.create");
        put(createItem, "item", item);
        if (!sendText(createItem.toString())) return false;
        JSONObject createResp = new JSONObject();
        put(createResp, "type", "response.create");
        return sendText(createResp.toString());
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
        CountDownLatch barrier = this.sessionBarrier;
        if (barrier != null) barrier.countDown();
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

    private void handleMessage(String raw) {
        if (raw == null || raw.isEmpty()) return;
        JSONObject msg;
        try {
            msg = new JSONObject(raw);
        } catch (JSONException ignored) {
            return;
        }
        String type = msg.optString("type", "");
        if ("session.updated".equals(type)) {
            CountDownLatch barrier = this.sessionBarrier;
            if (barrier != null) barrier.countDown();
            if (listener != null) listener.onSessionUpdated();
        } else if ("response.audio.delta".equals(type)) {
            String b64 = msg.optString("delta", "");
            if (b64.length() > 0 && listener != null) {
                byte[] pcm = base64Decode(b64);
                if (pcm.length > 0) listener.onAudioDelta(pcm);
            }
        } else if ("response.audio_transcript.delta".equals(type)) {
            String delta = msg.optString("delta", "");
            if (delta.length() > 0 && listener != null) listener.onTranscriptDelta(delta);
        } else if ("conversation.item.input_audio_transcription.completed".equals(type)) {
            String tx = msg.optString("transcript", "");
            if (tx.length() > 0 && listener != null) listener.onInputTranscript(tx);
        } else if ("response.function_call_arguments.done".equals(type)) {
            if (listener != null) {
                listener.onFunctionCall(
                        msg.optString("call_id", ""),
                        msg.optString("name", ""),
                        msg.optString("arguments", "{}"));
            }
        } else if ("error".equals(type)) {
            JSONObject errObj = msg.optJSONObject("error");
            String errMsg = errObj != null ? errObj.optString("message", errObj.toString()) : msg.toString();
            notifyError(DshGoProviders.scrubSecrets(errMsg));
        }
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
            String k = line.substring(0, c).trim().toLowerCase(java.util.Locale.US);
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
