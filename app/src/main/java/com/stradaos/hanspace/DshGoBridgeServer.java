package com.stradaos.hanspace;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URLEncoder;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Lightweight pure-Java HTTP/1.1 ServerSocket bridge exposing DSHGO plugin views,
 * prompt/session APIs, and MCP JSON-RPC 2.0.
 *
 * Security invariants:
 * - Non-loopback binds ALWAYS require Authorization: Bearer <token> checked in constant time.
 * - Loopback binds allow optional token (if provided when configured, still validated).
 * - Never executes arbitrary shell commands; all actions pass through DshGoVehicleTools + SafetyGate.
 * - CORS wildcard headers are intentionally omitted.
 */
public final class DshGoBridgeServer {

    public static final String DEFAULT_HOST = "127.0.0.1";
    public static final int DEFAULT_PORT = 18765;
    public static final String RUNTIME_NAME = "stradaos-dshgo";
    public static final String RUNTIME_VERSION = "1.4.0";
    public static final String VEHICLE_ID = "byd-han-dmi-2022";

    public interface ProactivePushHandler {
        DshGoProactiveHub.PushResult onProactivePush(JSONObject payload);
    }

    private static final int MAX_HEADER_BYTES = 16384;
    private static final int MAX_BODY_BYTES = 1024 * 1024;
    private static final int SOCKET_TIMEOUT_MS = 30000;
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    private final DshGoRuntime runtime;
    private final String host;
    private final int requestedPort;
    private final String bearerToken;
    private final boolean loopback;
    private final boolean requireToken;

    private final AtomicBoolean running = new AtomicBoolean(false);
    private ServerSocket serverSocket;
    private Thread acceptThread;
    private ExecutorService pool;
    private volatile int boundPort;
    private volatile Context appCtx;
    private volatile ProactivePushHandler proactivePushHandler;

    public DshGoBridgeServer(DshGoRuntime runtime) {
        this(runtime, DEFAULT_HOST, DEFAULT_PORT, "");
    }

    public DshGoBridgeServer(DshGoRuntime runtime, String host, int port, String bearerToken) {
        this.runtime = runtime;
        this.host = (host != null && host.trim().length() > 0) ? host.trim() : DEFAULT_HOST;
        this.requestedPort = port >= 0 ? port : DEFAULT_PORT;
        this.loopback = isLoopbackHost(this.host);
        this.requireToken = !this.loopback;
        if (bearerToken != null && bearerToken.trim().length() > 0) {
            this.bearerToken = bearerToken.trim();
        } else if (this.requireToken) {
            this.bearerToken = generateToken();
        } else {
            this.bearerToken = "";
        }
    }

    public void setAppContext(Context ctx) {
        this.appCtx = ctx != null ? ctx.getApplicationContext() : null;
    }

    public void setProactivePushHandler(ProactivePushHandler handler) {
        this.proactivePushHandler = handler;
    }

    public static String generateToken() {
        byte[] raw = new byte[32];
        SECURE_RANDOM.nextBytes(raw);
        StringBuilder sb = new StringBuilder(raw.length * 2);
        for (byte b : raw) {
            int v = b & 0xFF;
            if (v < 16) sb.append('0');
            sb.append(Integer.toHexString(v));
        }
        return sb.toString();
    }

    public static boolean isLoopbackHost(String h) {
        if (h == null || h.trim().isEmpty()) return true;
        String x = h.trim().toLowerCase(Locale.US);
        if ("127.0.0.1".equals(x) || "localhost".equals(x) || "::1".equals(x) || "0:0:0:0:0:0:0:1".equals(x)) {
            return true;
        }
        if ("0.0.0.0".equals(x) || "::".equals(x)) {
            return false;
        }
        try {
            return InetAddress.getByName(x).isLoopbackAddress();
        } catch (Throwable ignored) {
            return false;
        }
    }

    public synchronized void start() throws IOException {
        if (running.get()) return;
        ServerSocket ss = new ServerSocket();
        ss.setReuseAddress(true);
        ss.bind(new InetSocketAddress(InetAddress.getByName(host), requestedPort), 32);
        this.serverSocket = ss;
        this.boundPort = ss.getLocalPort();
        this.running.set(true);
        this.pool = Executors.newFixedThreadPool(8, new ThreadFactory() {
            private int idx = 0;
            @Override
            public synchronized Thread newThread(Runnable r) {
                Thread t = new Thread(r, "dshgo-bridge-" + (++idx));
                t.setDaemon(true);
                return t;
            }
        });
        this.acceptThread = new Thread(new Runnable() {
            @Override
            public void run() {
                acceptLoop();
            }
        }, "dshgo-bridge-accept");
        this.acceptThread.setDaemon(true);
        this.acceptThread.start();
    }

    public synchronized void stop() {
        running.set(false);
        if (serverSocket != null) {
            try { serverSocket.close(); } catch (Throwable ignored) { }
            serverSocket = null;
        }
        if (pool != null) {
            pool.shutdownNow();
            pool = null;
        }
        acceptThread = null;
        boundPort = 0;
    }

    public boolean isRunning() {
        return running.get();
    }

    public int getPort() {
        return boundPort > 0 ? boundPort : requestedPort;
    }

    public String getHost() {
        return host;
    }

    public String getToken() {
        return bearerToken;
    }

    public boolean isTokenRequired() {
        return requireToken;
    }

    public String getPairingUrl(Context ctx) {
        String ip = loopback ? "127.0.0.1" : findLanIpv4();
        int p = getPort();
        StringBuilder sb = new StringBuilder();
        sb.append("dshgo://pair?host=").append(urlEnc(ip)).append("&port=").append(p);
        if (bearerToken.length() > 0) {
            sb.append("&token=").append(urlEnc(bearerToken));
        }
        return sb.toString();
    }

    public String getDisplayEndpoint() {
        String ip = loopback ? "127.0.0.1" : findLanIpv4();
        return "http://" + ip + ":" + getPort();
    }

    private void acceptLoop() {
        while (running.get()) {
            try {
                final Socket s = serverSocket.accept();
                s.setSoTimeout(SOCKET_TIMEOUT_MS);
                ExecutorService p = this.pool;
                if (p == null || p.isShutdown()) {
                    try { s.close(); } catch (Throwable ignored) { }
                    break;
                }
                p.execute(new Runnable() {
                    @Override
                    public void run() {
                        handleClient(s);
                    }
                });
            } catch (IOException e) {
                if (!running.get()) break;
            }
        }
    }

    private void handleClient(Socket sock) {
        try {
            BufferedInputStream in = new BufferedInputStream(sock.getInputStream());
            OutputStream out = sock.getOutputStream();

            HttpRequest req = readRequest(in);
            if (req == null) return;
            if (req.tooLarge) {
                writeJson(out, 413, "Payload Too Large", errorJson("Request body too large"));
                return;
            }
            if (req.badRequest) {
                writeJson(out, 400, "Bad Request", errorJson("Malformed HTTP request"));
                return;
            }

            if (!isAuthorized(req.headers.get("authorization"))) {
                Map<String, String> extra = new HashMap<String, String>();
                extra.put("WWW-Authenticate", "Bearer realm=\"stradaos-dshgo\"");
                writeJson(out, 401, "Unauthorized", errorJson("Missing or invalid Bearer token"), extra);
                return;
            }

            route(req, out);
        } catch (Throwable ignored) {
            // Avoid leaking stack traces or secrets to remote sockets.
        } finally {
            try { sock.close(); } catch (Throwable ignored) { }
        }
    }

    private void route(HttpRequest req, OutputStream out) throws IOException {
        String m = req.method;
        String p = req.path;

        if ("GET".equals(m) && "/dsh-go/v1/capabilities".equals(p)) {
            JSONObject o = new JSONObject();
            put(o, "protocol", 1);
            put(o, "runtime", RUNTIME_NAME);
            put(o, "version", RUNTIME_VERSION);
            put(o, "vehicle", VEHICLE_ID);
            JSONArray fam = new JSONArray();
            fam.put("native-plugins");
            fam.put("mcp");
            fam.put("sessions");
            fam.put("proactive");
            put(o, "families", fam);
            JSONObject caps = new JSONObject();
            put(caps, "prompt", true);
            put(caps, "memory", false);
            put(caps, "proactive", false);
            put(caps, "proactive_push", true);
            put(caps, "mcp_callback", true);
            put(o, "capabilities", caps);
            JSONObject eps = new JSONObject();
            put(eps, "proactive_push", "/v1/proactive/push");
            put(eps, "prompt", "/api/dsh/v1/prompt");
            put(eps, "sessions", "/api/dsh/v1/sessions");
            put(eps, "mcp", "/mcp");
            put(o, "endpoints", eps);
            put(o, "toolsCount", DshGoVehicleTools.TOOL_NAMES.length);
            writeJson(out, 200, "OK", o);
            return;
        }

        if ("GET".equals(m) && "/dsh-go/v1/contributions".equals(p)) {
            writeJson(out, 200, "OK", buildContributions());
            return;
        }

        if ("GET".equals(m) && "/dsh-go/v1/views/byd.han.dmi/cockpit".equals(p)) {
            writeJson(out, 200, "OK", buildCockpitView());
            return;
        }

        if ("GET".equals(m) && "/dsh-go/v1/views/byd.han.dmi/trips".equals(p)) {
            writeJson(out, 200, "OK", buildTripsView());
            return;
        }

        if ("GET".equals(m) && "/dsh-go/v1/views/byd.han.dmi/sentry".equals(p)) {
            writeJson(out, 200, "OK", buildSentryView());
            return;
        }

        if ("GET".equals(m) && "/dsh-go/v1/views/byd.han.dmi/layout".equals(p)) {
            writeJson(out, 200, "OK", buildLayoutView());
            return;
        }

        if ("POST".equals(m) && "/dsh-go/v1/invoke".equals(p)) {
            handleInvoke(req.body, out);
            return;
        }

        if ("GET".equals(m) && "/api/dsh/v1/sessions".equals(p)) {
            JSONObject o = new JSONObject();
            put(o, "ok", true);
            put(o, "sessions", runtime != null ? runtime.listSessions() : new JSONArray());
            writeJson(out, 200, "OK", o);
            return;
        }

        if ("POST".equals(m) && "/api/dsh/v1/prompt".equals(p)) {
            handlePrompt(req.body, out);
            return;
        }

        if ("POST".equals(m) && ("/v1/proactive/push".equals(p) || "/dsh-go/v1/proactive/push".equals(p))) {
            handleProactivePush(req.body, out);
            return;
        }

        if ("POST".equals(m) && "/mcp".equals(p)) {
            handleMcp(req.body, out);
            return;
        }

        writeJson(out, 404, "Not Found", errorJson("Unknown endpoint: " + p));
    }

    private void handleProactivePush(String body, OutputStream out) throws IOException {
        JSONObject payload;
        try {
            payload = (body != null && body.trim().length() > 0) ? new JSONObject(body) : new JSONObject();
        } catch (JSONException e) {
            writeJson(out, 400, "Bad Request", errorJson("Invalid JSON body"));
            return;
        }
        ProactivePushHandler custom = this.proactivePushHandler;
        DshGoProactiveHub.PushResult res;
        if (custom != null) {
            res = custom.onProactivePush(payload);
        } else {
            res = DshGoProactiveHub.getInstance(appCtx).acceptIncomingPush(appCtx, payload);
        }
        JSONObject resp = new JSONObject();
        boolean accepted = res != null && res.accepted;
        put(resp, "ok", accepted);
        put(resp, "accepted", accepted);
        put(resp, "reason", res != null ? res.reason : "rejected");
        if (res != null && res.suggestion != null) {
            put(resp, "suggestion_id", res.suggestion.id);
            put(resp, "allow_speak", res.allowSpeak);
        }
        writeJson(out, accepted ? 200 : 202, accepted ? "OK" : "Accepted", resp);
    }

    private JSONObject buildContributions() {
        JSONObject cockpitPanel = new JSONObject();
        put(cockpitPanel, "id", "cockpit");
        put(cockpitPanel, "title", "2022 汉 DM-i 车控");
        put(cockpitPanel, "viewPath", "/dsh-go/v1/views/byd.han.dmi/cockpit");

        JSONObject tripsPanel = new JSONObject();
        put(tripsPanel, "id", "trips");
        put(tripsPanel, "title", "能耗与行程账本");
        put(tripsPanel, "viewPath", "/dsh-go/v1/views/byd.han.dmi/trips");

        JSONObject sentryPanel = new JSONObject();
        put(sentryPanel, "id", "sentry");
        put(sentryPanel, "title", "驻车守卫与遥测");
        put(sentryPanel, "viewPath", "/dsh-go/v1/views/byd.han.dmi/sentry");

        JSONObject layoutPanel = new JSONObject();
        put(layoutPanel, "id", "layout");
        put(layoutPanel, "title", "座舱动态布局与人设");
        put(layoutPanel, "viewPath", "/dsh-go/v1/views/byd.han.dmi/layout");

        JSONArray panels = new JSONArray();
        panels.put(cockpitPanel);
        panels.put(tripsPanel);
        panels.put(sentryPanel);
        panels.put(layoutPanel);

        JSONArray actions = new JSONArray();
        actions.put(actionDecl("cool_down", "极速降温"));
        actions.put(actionDecl("warm_up", "冬季暖车"));
        actions.put(actionDecl("purify_air", "雾霾绿净"));
        actions.put(actionDecl("highway_save", "长途保电"));
        actions.put(actionDecl("camp_rest", "露营小憩"));
        actions.put(actionDecl("arm_sentry", "开启哨兵"));
        actions.put(actionDecl("disarm_sentry", "关闭哨兵"));
        actions.put(actionDecl("preview_telemetry", "预览遥测"));
        actions.put(actionDecl("detect_interconnect", "检测互联"));
        actions.put(actionDecl("layout_reset", "恢复三栏布局"));
        actions.put(actionDecl("layout_nav_focus", "导航优先布局"));
        actions.put(actionDecl("layout_ev_geek", "极客三电布局"));
        actions.put(actionDecl("toggle_whale_persona", "切换鲸鱼娘人设"));

        JSONObject plugin = new JSONObject();
        put(plugin, "id", "byd.han.dmi");
        put(plugin, "name", "比亚迪汉 DM-i");
        put(plugin, "version", RUNTIME_VERSION);
        put(plugin, "panels", panels);
        put(plugin, "actions", actions);

        JSONArray plugins = new JSONArray();
        plugins.put(plugin);

        JSONObject root = new JSONObject();
        put(root, "protocol", 1);
        put(root, "plugins", plugins);
        return root;
    }

    /** Builds a @dsh-go/plugin-kit v1 JSON view reflecting the live vehicle snapshot. */
    private JSONObject buildCockpitView() {
        JSONObject st;
        try {
            st = DshGoVehicleTools.getAdapter().queryVehicleStatus("all");
        } catch (Throwable t) {
            st = new JSONObject();
        }
        if (st == null) st = new JSONObject();

        int soc = st.optInt("soc_pct", 0);
        int evKm = st.optInt("ev_range_km", 0);
        int fuelKm = st.optInt("fuel_range_km", 0);
        int totalKm = st.optInt("total_range_km", evKm + fuelKm);
        int tempC = st.optInt("driver_temp_c", 22);
        int cabinPm25 = st.optInt("cabin_pm25", 0);
        int outdoorPm25 = st.optInt("outdoor_pm25", 0);
        boolean acOn = st.optBoolean("ac_on", false);
        String mode = st.optString("drive_mode", "EV");
        String gear = st.optString("gear", "P");
        double speed = st.optDouble("speed_kmh", 0.0);
        boolean locked = st.optBoolean("doors_locked", true);
        int targetSoc = st.optInt("target_soc_pct", 25);

        JSONObject rowMetrics = new JSONObject();
        put(rowMetrics, "type", "row");
        JSONArray mChildren = new JSONArray();
        mChildren.put(metricNode("soc", "电量 SOC", soc + "%", mode + " · 目标 " + targetSoc + "%"));
        mChildren.put(metricNode("ev_range", "纯电续航", evKm + " km", "综合 " + totalKm + " km"));
        mChildren.put(metricNode("cabin_pm25", "车内 PM2.5", String.valueOf(cabinPm25), "室外 " + outdoorPm25));
        put(rowMetrics, "children", mChildren);

        JSONObject socProgress = new JSONObject();
        put(socProgress, "type", "progress");
        put(socProgress, "label", "刀片电池电量");
        put(socProgress, "value", soc);
        put(socProgress, "max", 100);

        JSONArray kvItems = new JSONArray();
        kvItems.put(kvNode("车型", st.optString("model", "2022 比亚迪汉 DM-i")));
        kvItems.put(kvNode("挡位 / 车速", gear + " · " + String.format(Locale.US, "%.0f km/h", speed)));
        kvItems.put(kvNode("空调状态", (acOn ? "开启 " : "关闭 ") + tempC + "°C"));
        kvItems.put(kvNode("门锁状态", locked ? "已上锁" : "已解锁"));
        JSONObject tyres = st.optJSONObject("tyres");
        if (tyres != null) {
            kvItems.put(kvNode("四轮胎压", tyres.optInt("fl_kpa", 250) + " / " + tyres.optInt("fr_kpa", 250)
                    + " / " + tyres.optInt("rl_kpa", 250) + " / " + tyres.optInt("rr_kpa", 250) + " kPa"));
        }
        JSONObject kvBlock = new JSONObject();
        put(kvBlock, "type", "keyValue");
        put(kvBlock, "items", kvItems);

        JSONArray actItems = new JSONArray();
        actItems.put(actionDecl("cool_down", "极速降温"));
        actItems.put(actionDecl("warm_up", "冬季暖车"));
        actItems.put(actionDecl("purify_air", "雾霾绿净"));
        actItems.put(actionDecl("highway_save", "长途保电"));
        actItems.put(actionDecl("camp_rest", "露营小憩"));
        JSONObject actBlock = new JSONObject();
        put(actBlock, "type", "actions");
        put(actBlock, "items", actItems);

        JSONArray stackChildren = new JSONArray();
        stackChildren.put(rowMetrics);
        stackChildren.put(socProgress);
        stackChildren.put(kvBlock);
        stackChildren.put(actBlock);

        JSONObject root = new JSONObject();
        put(root, "protocol", 1);
        put(root, "pluginId", "byd.han.dmi");
        put(root, "viewId", "cockpit");
        put(root, "type", "stack");
        put(root, "title", "2022 汉 DM-i 智能座舱");
        put(root, "children", stackChildren);
        return root;
    }

    /** Builds a @dsh-go/plugin-kit v1 JSON view for the DM-i trip & energy ledger. */
    private JSONObject buildTripsView() {
        DshGoSafetyGate gate = runtime != null ? runtime.getSafetyGate() : new DshGoSafetyGate();
        JSONObject reqArgs = new JSONObject();
        put(reqArgs, "scope", "summary");
        JSONObject res = DshGoVehicleTools.execute("byd_trip_energy_ledger", reqArgs, gate, null);
        JSONObject data = res.optJSONObject("data");
        if (data == null) data = new JSONObject();

        int bmsEv = data.optInt("bms_ev_range_km", 0);
        int projEv = data.optInt("projected_ev_range_km", bmsEv);
        double ratio = data.optDouble("range_realism_ratio", 1.0);
        double rolling = data.optDouble("rolling_kwh_per_100km", 0.0);
        double recent50 = data.optDouble("recent_50km_kwh_per_100km", rolling);
        boolean calDue = data.optBoolean("lfp_calibration_due", false);
        JSONArray trips = data.optJSONArray("trips");
        JSONArray charges = data.optJSONArray("charges");
        JSONArray drains = data.optJSONArray("parked_drains");
        JSONArray daily = data.optJSONArray("daily_7d");

        JSONObject rowMetrics = new JSONObject();
        put(rowMetrics, "type", "row");
        JSONArray mChildren = new JSONArray();
        mChildren.put(metricNode("bms_ev_range", "表显纯电", bmsEv + " km", "BMS 估算"));
        mChildren.put(metricNode("projected_ev_range", "实际预估", projEv + " km",
                String.format(Locale.US, "达成率 %.0f%%", ratio * 100.0)));
        mChildren.put(metricNode("rolling_kwh_100km", "百公里电耗",
                String.format(Locale.US, "%.1f kWh", rolling),
                String.format(Locale.US, "近50km %.1f", recent50)));
        put(rowMetrics, "children", mChildren);

        JSONObject realismProgress = new JSONObject();
        put(realismProgress, "type", "progress");
        put(realismProgress, "label", "续航真实达成率");
        put(realismProgress, "value", Math.max(0, Math.min(100, (int) Math.round(ratio * 100.0))));
        put(realismProgress, "max", 100);

        JSONArray kvItems = new JSONArray();
        kvItems.put(kvNode("车型配置", "汉 DM-i " + data.optString("trim", "121") + "KM"));
        kvItems.put(kvNode("行程记录", (trips != null ? trips.length() : 0) + " 条"));
        kvItems.put(kvNode("充电记录", (charges != null ? charges.length() : 0) + " 条"));
        kvItems.put(kvNode("驻车掉电", (drains != null ? drains.length() : 0) + " 条"));
        kvItems.put(kvNode("7日趋势", (daily != null ? daily.length() : 0) + " 天"));
        kvItems.put(kvNode("刀片满电校准", calDue ? "建议本月慢充至 100%" : "无需校准"));
        JSONObject kvBlock = new JSONObject();
        put(kvBlock, "type", "keyValue");
        put(kvBlock, "items", kvItems);

        JSONArray stackChildren = new JSONArray();
        stackChildren.put(rowMetrics);
        stackChildren.put(realismProgress);
        stackChildren.put(kvBlock);

        JSONObject root = new JSONObject();
        put(root, "protocol", 1);
        put(root, "pluginId", "byd.han.dmi");
        put(root, "viewId", "trips");
        put(root, "type", "stack");
        put(root, "title", "汉 DM-i 能耗与行程账本");
        put(root, "children", stackChildren);
        put(root, "data", data);
        return root;
    }

    /** Builds a @dsh-go/plugin-kit v1 JSON view combining sentry status and telemetry preview. */
    private JSONObject buildSentryView() {
        DshGoSafetyGate gate = runtime != null ? runtime.getSafetyGate() : new DshGoSafetyGate();
        JSONObject sentryArgs = new JSONObject();
        put(sentryArgs, "action", "status");
        JSONObject sentryRes = DshGoVehicleTools.execute("byd_sentry_guardian", sentryArgs, gate, null);
        JSONObject sentry = sentryRes.optJSONObject("data");
        if (sentry == null) sentry = new JSONObject();

        JSONObject telArgs = new JSONObject();
        put(telArgs, "action", "preview");
        put(telArgs, "target", "configured");
        JSONObject telRes = DshGoVehicleTools.execute("byd_telemetry_push", telArgs, gate, null);
        JSONObject telemetry = telRes.optJSONObject("data");
        if (telemetry == null) telemetry = new JSONObject();

        String health = sentry.optString("battery_health", "NORMAL");
        double v12 = sentry.optDouble("voltage_12v", 0.0);
        boolean armed = sentry.optBoolean("armed", false);
        boolean cutoff = sentry.optBoolean("auto_cutoff_triggered", false);
        int evtCount = sentry.optInt("event_count", 0);
        String target = telemetry.optString("target", "configured");

        JSONObject rowMetrics = new JSONObject();
        put(rowMetrics, "type", "row");
        JSONArray mChildren = new JSONArray();
        mChildren.put(metricNode("battery_health", "12V 守卫状态", health, cutoff ? "已触发低压断电" : "阈值 12.2V/11.8V"));
        mChildren.put(metricNode("voltage_12v", "小电瓶电压", String.format(Locale.US, "%.1f V", v12),
                "动力电池 " + sentry.optInt("soc_pct", 0) + "%"));
        mChildren.put(metricNode("sentry_armed", "驻车哨兵", armed ? "已布防" : "未布防", "事件 " + evtCount + " 条"));
        put(rowMetrics, "children", mChildren);

        JSONArray kvItems = new JSONArray();
        kvItems.put(kvNode("低压断电保护", cutoff ? "已触发自动撤防" : "正常待命"));
        kvItems.put(kvNode("异常事件计数", String.valueOf(evtCount)));
        kvItems.put(kvNode("遥测预览通道", target));
        kvItems.put(kvNode("安全策略", "禁止原始 URL 注入，仅使用本机配置"));
        JSONObject kvBlock = new JSONObject();
        put(kvBlock, "type", "keyValue");
        put(kvBlock, "items", kvItems);

        JSONArray actItems = new JSONArray();
        actItems.put(actionDecl("arm_sentry", "开启哨兵"));
        actItems.put(actionDecl("disarm_sentry", "关闭哨兵"));
        actItems.put(actionDecl("preview_telemetry", "预览遥测"));
        actItems.put(actionDecl("detect_interconnect", "检测互联"));
        JSONObject actBlock = new JSONObject();
        put(actBlock, "type", "actions");
        put(actBlock, "items", actItems);

        JSONArray stackChildren = new JSONArray();
        stackChildren.put(rowMetrics);
        stackChildren.put(kvBlock);
        stackChildren.put(actBlock);

        JSONObject root = new JSONObject();
        put(root, "protocol", 1);
        put(root, "pluginId", "byd.han.dmi");
        put(root, "viewId", "sentry");
        put(root, "type", "stack");
        put(root, "title", "驻车守卫与遥测预览");
        put(root, "children", stackChildren);
        put(root, "sentry", sentry);
        put(root, "telemetry_preview", telemetry);
        return root;
    }

    /** Builds a @dsh-go/plugin-kit v1 JSON view for the dynamic HanSpace 2.0 layout & whale persona. */
    private JSONObject buildLayoutView() {
        DshGoSafetyGate gate = runtime != null ? runtime.getSafetyGate() : new DshGoSafetyGate();
        JSONObject layoutArgs = new JSONObject();
        put(layoutArgs, "action", "get");
        JSONObject layoutRes = DshGoVehicleTools.execute("cockpit_layout_compose", layoutArgs, gate, null);
        JSONObject layoutData = layoutRes.optJSONObject("data");
        if (layoutData == null) layoutData = new JSONObject();

        JSONObject personaArgs = new JSONObject();
        put(personaArgs, "action", "status");
        JSONObject personaRes = DshGoVehicleTools.execute("whale_persona_voice", personaArgs, gate, null);
        JSONObject personaData = personaRes.optJSONObject("data");
        if (personaData == null) personaData = new JSONObject();

        JSONObject curLayout = layoutData.optJSONObject("layout");
        String presetId = curLayout != null ? curLayout.optString("presetId", CockpitLayoutSpec.PRESET_DEFAULT) : CockpitLayoutSpec.PRESET_DEFAULT;
        boolean fallback = curLayout != null && curLayout.optBoolean("fallbackTriggered", false);
        int colCount = curLayout != null && curLayout.optJSONArray("columns") != null ? curLayout.optJSONArray("columns").length() : 3;
        boolean personaOn = personaData.optBoolean("persona_enabled", true);
        String voiceMode = personaData.optString("voice_mode", DshGoProviders.VOICE_MODE_HYBRID);

        JSONObject rowMetrics = new JSONObject();
        put(rowMetrics, "type", "row");
        JSONArray mChildren = new JSONArray();
        mChildren.put(metricNode("layout_preset", "当前布局预设", presetId, colCount + " 栏"));
        mChildren.put(metricNode("whale_persona", "鲸鱼娘人设", personaOn ? "已开启" : "专业模式",
                "情绪 " + personaData.optString("emotion", "neutral")));
        mChildren.put(metricNode("voice_mode", "语音引擎", voiceMode,
                "撤销栈 " + layoutData.optInt("undo_depth", 0)));
        put(rowMetrics, "children", mChildren);

        JSONArray kvItems = new JSONArray();
        kvItems.put(kvNode("回退保护", fallback ? "已触发默认三栏回退" : "布局校验通过"));
        kvItems.put(kvNode("安全限速", "custom compose 仅限 <= 40 km/h；预设/重置随时可用"));
        kvItems.put(kvNode("可用预设", "default_three_col / nav_focus / pilot_companion / music_theater / ev_geek / parked_lounge"));
        JSONObject kvBlock = new JSONObject();
        put(kvBlock, "type", "keyValue");
        put(kvBlock, "items", kvItems);

        JSONArray actItems = new JSONArray();
        actItems.put(actionDecl("layout_reset", "恢复三栏布局"));
        actItems.put(actionDecl("layout_nav_focus", "导航优先布局"));
        actItems.put(actionDecl("layout_ev_geek", "极客三电布局"));
        actItems.put(actionDecl("toggle_whale_persona", "切换鲸鱼娘人设"));
        JSONObject actBlock = new JSONObject();
        put(actBlock, "type", "actions");
        put(actBlock, "items", actItems);

        JSONArray stackChildren = new JSONArray();
        stackChildren.put(rowMetrics);
        stackChildren.put(kvBlock);
        stackChildren.put(actBlock);

        JSONObject root = new JSONObject();
        put(root, "protocol", 1);
        put(root, "pluginId", "byd.han.dmi");
        put(root, "viewId", "layout");
        put(root, "type", "stack");
        put(root, "title", "HanSpace 2.0 动态布局与鲸鱼娘人设");
        put(root, "children", stackChildren);
        put(root, "layout", layoutData);
        put(root, "persona", personaData);
        return root;
    }

    private void handleInvoke(String body, OutputStream out) throws IOException {
        JSONObject req;
        try {
            req = body.trim().isEmpty() ? new JSONObject() : new JSONObject(body);
        } catch (JSONException e) {
            writeJson(out, 400, "Bad Request", errorJson("Invalid JSON body"));
            return;
        }
        String actionId = req.optString("action", req.optString("id", req.optString("tool", ""))).trim();
        JSONObject args = req.optJSONObject("args");
        if (args == null) args = new JSONObject();
        if (actionId.isEmpty()) {
            writeJson(out, 400, "Bad Request", errorJson("Missing action or tool name"));
            return;
        }

        String toolName;
        JSONObject effArgs;
        if ("cool_down".equals(actionId) || "warm_up".equals(actionId)
                || "purify_air".equals(actionId) || "highway_save".equals(actionId)
                || "camp_rest".equals(actionId)) {
            toolName = "dshgo_scene_macro";
            effArgs = new JSONObject();
            put(effArgs, "scene", actionId);
        } else if ("arm_sentry".equals(actionId)) {
            toolName = "byd_sentry_guardian";
            effArgs = new JSONObject();
            put(effArgs, "action", "arm");
        } else if ("disarm_sentry".equals(actionId)) {
            toolName = "byd_sentry_guardian";
            effArgs = new JSONObject();
            put(effArgs, "action", "disarm");
        } else if ("preview_telemetry".equals(actionId)) {
            toolName = "byd_telemetry_push";
            effArgs = new JSONObject();
            put(effArgs, "action", "preview");
            if (args.has("target")) put(effArgs, "target", args.optString("target", "configured"));
            if (args.has("note")) put(effArgs, "note", args.optString("note", ""));
        } else if ("detect_interconnect".equals(actionId)) {
            toolName = "byd_split_interconnect";
            effArgs = new JSONObject();
            put(effArgs, "action", "detect");
        } else if ("layout_reset".equals(actionId)) {
            toolName = "cockpit_layout_compose";
            effArgs = new JSONObject();
            put(effArgs, "action", "reset");
        } else if ("layout_nav_focus".equals(actionId)) {
            toolName = "cockpit_layout_compose";
            effArgs = new JSONObject();
            put(effArgs, "action", "preset");
            put(effArgs, "preset_id", CockpitLayoutSpec.PRESET_NAV_FOCUS);
        } else if ("layout_ev_geek".equals(actionId)) {
            toolName = "cockpit_layout_compose";
            effArgs = new JSONObject();
            put(effArgs, "action", "preset");
            put(effArgs, "preset_id", CockpitLayoutSpec.PRESET_EV_GEEK);
        } else if ("toggle_whale_persona".equals(actionId)) {
            toolName = "whale_persona_voice";
            effArgs = new JSONObject();
            put(effArgs, "action", "set_persona");
            if (args.has("enabled")) {
                put(effArgs, "enabled", args.optBoolean("enabled", true));
            } else {
                boolean cur = true;
                try {
                    JSONObject st = DshGoVehicleTools.getAdapter().controlWhalePersonaVoice(new JSONObject());
                    if (st != null && st.has("persona_enabled")) cur = st.optBoolean("persona_enabled", true);
                } catch (Throwable ignored) { }
                put(effArgs, "enabled", !cur);
            }
        } else {
            toolName = actionId;
            effArgs = args;
        }

        DshGoSafetyGate gate = runtime != null ? runtime.getSafetyGate() : new DshGoSafetyGate();
        JSONObject res = DshGoVehicleTools.execute(toolName, effArgs, gate, null);
        boolean ok = res.optBoolean("ok", false);
        writeJson(out, ok ? 200 : 403, ok ? "OK" : "Forbidden", res);
    }

    private void handlePrompt(String body, OutputStream out) throws IOException {
        if (runtime == null) {
            writeJson(out, 503, "Service Unavailable", errorJson("Runtime unavailable"));
            return;
        }
        JSONObject req;
        try {
            req = new JSONObject(body);
        } catch (JSONException e) {
            writeJson(out, 400, "Bad Request", errorJson("Invalid JSON body"));
            return;
        }
        String prompt = req.optString("prompt", "").trim();
        if (prompt.isEmpty()) {
            writeJson(out, 400, "Bad Request", errorJson("Missing prompt"));
            return;
        }
        try {
            DshGoRuntime.RunResult res = runtime.run(prompt, null);
            writeJson(out, res.ok ? 200 : 500, res.ok ? "OK" : "Internal Server Error", res.toJson());
        } catch (DshGoRuntime.BusyException busy) {
            writeJson(out, 409, "Conflict", errorJson(busy.getMessage()));
        }
    }

    private void handleMcp(String body, OutputStream out) throws IOException {
        JSONObject req;
        try {
            req = new JSONObject(body);
        } catch (JSONException e) {
            writeJson(out, 400, "Bad Request", rpcError(JSONObject.NULL, -32700, "Parse error"));
            return;
        }
        Object id = req.has("id") ? req.opt("id") : JSONObject.NULL;
        String method = req.optString("method", "");
        JSONObject params = req.optJSONObject("params");
        if (params == null) params = new JSONObject();

        if ("notifications/initialized".equals(method) || method.startsWith("notifications/")) {
            writeEmpty(out, 202, "Accepted");
            return;
        }

        if ("initialize".equals(method)) {
            JSONObject serverInfo = new JSONObject();
            put(serverInfo, "name", RUNTIME_NAME);
            put(serverInfo, "version", RUNTIME_VERSION);
            JSONObject caps = new JSONObject();
            put(caps, "tools", new JSONObject());
            JSONObject result = new JSONObject();
            put(result, "protocolVersion", "2024-11-05");
            put(result, "capabilities", caps);
            put(result, "serverInfo", serverInfo);
            writeJson(out, 200, "OK", rpcOk(id, result));
            return;
        }

        if ("tools/list".equals(method)) {
            JSONObject result = new JSONObject();
            put(result, "tools", DshGoVehicleTools.mcpToolSchemas());
            writeJson(out, 200, "OK", rpcOk(id, result));
            return;
        }

        if ("tools/call".equals(method)) {
            String toolName = params.optString("name", "").trim();
            JSONObject args = params.optJSONObject("arguments");
            if (args == null) args = new JSONObject();
            if (toolName.isEmpty()) {
                writeJson(out, 200, "OK", rpcError(id, -32602, "Missing tool name"));
                return;
            }
            DshGoSafetyGate gate = runtime != null ? runtime.getSafetyGate() : new DshGoSafetyGate();
            JSONObject toolRes = DshGoVehicleTools.execute(toolName, args, gate, null);
            JSONObject textPart = new JSONObject();
            put(textPart, "type", "text");
            put(textPart, "text", DshGoProviders.scrubSecrets(toolRes.toString()));
            JSONArray content = new JSONArray();
            content.put(textPart);
            JSONObject result = new JSONObject();
            put(result, "content", content);
            put(result, "isError", !toolRes.optBoolean("ok", false));
            writeJson(out, 200, "OK", rpcOk(id, result));
            return;
        }

        writeJson(out, 200, "OK", rpcError(id, -32601, "Method not found: " + method));
    }

    boolean isAuthorized(String authHeader) {
        if (requireToken) {
            return matchesBearer(authHeader, bearerToken);
        }
        // Loopback: optional token; if supplied and a token is configured, validate it.
        if (authHeader == null || authHeader.trim().isEmpty()) {
            return true;
        }
        if (bearerToken.isEmpty()) {
            return true;
        }
        return matchesBearer(authHeader, bearerToken);
    }

    private static boolean matchesBearer(String authHeader, String expectedToken) {
        if (authHeader == null || expectedToken == null || expectedToken.isEmpty()) return false;
        String trimmed = authHeader.trim();
        if (trimmed.length() <= 7) return false;
        if (!trimmed.substring(0, 7).equalsIgnoreCase("Bearer ")) return false;
        String provided = trimmed.substring(7).trim();
        return constantTimeEquals(expectedToken, provided);
    }

    private static boolean constantTimeEquals(String a, String b) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] da = md.digest(a.getBytes("UTF-8"));
            md.reset();
            byte[] db = md.digest(b.getBytes("UTF-8"));
            return MessageDigest.isEqual(da, db);
        } catch (Throwable e) {
            byte[] ba;
            byte[] bb;
            try {
                ba = a.getBytes("UTF-8");
                bb = b.getBytes("UTF-8");
            } catch (Throwable ex) {
                return false;
            }
            int diff = ba.length ^ bb.length;
            int max = Math.max(ba.length, bb.length);
            for (int i = 0; i < max; i++) {
                byte x = i < ba.length ? ba[i] : 0;
                byte y = i < bb.length ? bb[i] : 0;
                diff |= (x ^ y);
            }
            return diff == 0;
        }
    }

    private static final class HttpRequest {
        String method = "";
        String path = "";
        Map<String, String> headers = new HashMap<String, String>();
        String body = "";
        boolean badRequest;
        boolean tooLarge;
    }

    private static HttpRequest readRequest(BufferedInputStream in) throws IOException {
        HttpRequest req = new HttpRequest();
        ByteArrayOutputStream hdrBuf = new ByteArrayOutputStream();
        int state = 0;
        while (hdrBuf.size() < MAX_HEADER_BYTES) {
            int b = in.read();
            if (b < 0) {
                if (hdrBuf.size() == 0) return null;
                break;
            }
            hdrBuf.write(b);
            if (state == 0 && b == '\r') state = 1;
            else if (state == 1 && b == '\n') state = 2;
            else if (state == 2 && b == '\r') state = 3;
            else if (state == 3 && b == '\n') { state = 4; break; }
            else if (state == 0 && b == '\n') { state = 2; }
            else if (state == 2 && b == '\n') { state = 4; break; }
            else state = 0;
        }
        if (state != 4) {
            req.badRequest = true;
            return req;
        }

        String rawHdr = new String(hdrBuf.toByteArray(), "ISO-8859-1");
        String[] lines = rawHdr.split("\\r?\\n");
        if (lines.length == 0 || lines[0].trim().isEmpty()) {
            req.badRequest = true;
            return req;
        }
        String[] parts = lines[0].trim().split("\\s+");
        if (parts.length < 2) {
            req.badRequest = true;
            return req;
        }
        req.method = parts[0].toUpperCase(Locale.US);
        String target = parts[1];
        int q = target.indexOf('?');
        req.path = q >= 0 ? target.substring(0, q) : target;

        for (int i = 1; i < lines.length; i++) {
            String ln = lines[i];
            int colon = ln.indexOf(':');
            if (colon <= 0) continue;
            String k = ln.substring(0, colon).trim().toLowerCase(Locale.US);
            String v = ln.substring(colon + 1).trim();
            req.headers.put(k, v);
        }

        int contentLen = 0;
        String cl = req.headers.get("content-length");
        if (cl != null && cl.length() > 0) {
            try {
                contentLen = Integer.parseInt(cl.trim());
            } catch (NumberFormatException e) {
                req.badRequest = true;
                return req;
            }
            if (contentLen < 0) {
                req.badRequest = true;
                return req;
            }
            if (contentLen > MAX_BODY_BYTES) {
                req.tooLarge = true;
                return req;
            }
        }

        if (contentLen > 0) {
            byte[] buf = new byte[contentLen];
            int off = 0;
            while (off < contentLen) {
                int n = in.read(buf, off, contentLen - off);
                if (n < 0) break;
                off += n;
            }
            req.body = new String(buf, 0, off, "UTF-8");
        }
        return req;
    }

    private static void writeJson(OutputStream out, int code, String reason, JSONObject body) throws IOException {
        writeJson(out, code, reason, body, null);
    }

    private static void writeJson(OutputStream out, int code, String reason, JSONObject body,
                                  Map<String, String> extraHeaders) throws IOException {
        byte[] bytes = (body != null ? body.toString() : "{}").getBytes("UTF-8");
        StringBuilder sb = new StringBuilder();
        sb.append("HTTP/1.1 ").append(code).append(' ').append(reason).append("\r\n");
        sb.append("Content-Type: application/json; charset=UTF-8\r\n");
        sb.append("Content-Length: ").append(bytes.length).append("\r\n");
        sb.append("Cache-Control: no-store\r\n");
        sb.append("X-Content-Type-Options: nosniff\r\n");
        if (extraHeaders != null) {
            for (Map.Entry<String, String> e : extraHeaders.entrySet()) {
                sb.append(e.getKey()).append(": ").append(e.getValue()).append("\r\n");
            }
        }
        sb.append("Connection: close\r\n\r\n");
        out.write(sb.toString().getBytes("ISO-8859-1"));
        out.write(bytes);
        out.flush();
    }

    private static void writeEmpty(OutputStream out, int code, String reason) throws IOException {
        String hdr = "HTTP/1.1 " + code + " " + reason + "\r\nContent-Length: 0\r\nConnection: close\r\n\r\n";
        out.write(hdr.getBytes("ISO-8859-1"));
        out.flush();
    }

    private static JSONObject rpcOk(Object id, JSONObject result) {
        JSONObject o = new JSONObject();
        put(o, "jsonrpc", "2.0");
        put(o, "id", id != null ? id : JSONObject.NULL);
        put(o, "result", result);
        return o;
    }

    private static JSONObject rpcError(Object id, int code, String msg) {
        JSONObject err = new JSONObject();
        put(err, "code", code);
        put(err, "message", msg);
        JSONObject o = new JSONObject();
        put(o, "jsonrpc", "2.0");
        put(o, "id", id != null ? id : JSONObject.NULL);
        put(o, "error", err);
        return o;
    }

    private static JSONObject errorJson(String msg) {
        JSONObject o = new JSONObject();
        put(o, "ok", false);
        put(o, "error", DshGoProviders.scrubSecrets(msg));
        return o;
    }

    private static JSONObject actionDecl(String id, String label) {
        JSONObject a = new JSONObject();
        put(a, "id", id);
        put(a, "label", label);
        return a;
    }

    private static JSONObject metricNode(String id, String label, String value, String sub) {
        JSONObject m = new JSONObject();
        put(m, "type", "metric");
        put(m, "id", id);
        put(m, "label", label);
        put(m, "value", value);
        put(m, "subtitle", sub);
        return m;
    }

    private static JSONObject kvNode(String key, String value) {
        JSONObject kv = new JSONObject();
        put(kv, "key", key);
        put(kv, "value", value);
        return kv;
    }

    static String findLanIpv4() {
        try {
            Enumeration<NetworkInterface> ifaces = NetworkInterface.getNetworkInterfaces();
            while (ifaces != null && ifaces.hasMoreElements()) {
                NetworkInterface ni = ifaces.nextElement();
                if (ni == null || !ni.isUp() || ni.isLoopback()) continue;
                Enumeration<InetAddress> addrs = ni.getInetAddresses();
                while (addrs.hasMoreElements()) {
                    InetAddress addr = addrs.nextElement();
                    if (addr instanceof Inet4Address && !addr.isLoopbackAddress() && addr.isSiteLocalAddress()) {
                        return addr.getHostAddress();
                    }
                }
            }
        } catch (Throwable ignored) { }
        return "127.0.0.1";
    }

    private static String urlEnc(String s) {
        try {
            return URLEncoder.encode(s, "UTF-8");
        } catch (Throwable e) {
            return s;
        }
    }

    private static void put(JSONObject o, String k, Object v) {
        try { o.put(k, v); } catch (JSONException ignored) { }
    }
}
