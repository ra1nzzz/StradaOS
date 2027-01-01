package com.stradaos.hanspace;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;

import org.json.JSONArray;
import org.json.JSONObject;

import java.lang.reflect.Method;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * China in-car navigation integration for 2022 BYD Han DM-i (BYD AutoMap, Amap Auto/Mobile,
 * Baidu NaviAuto/Map, Tencent WeCarNavi, Petal Maps), Amap Auto HUD broadcast bridge,
 * and optional Amap Web Service POI / charging-station search.
 */
public final class ChinaCarNav {
    public static final String[] CN_NAV_PKGS = {
        "com.byd.automap",
        "com.byd.launchermap",
        "com.byd.naviauto",
        "com.autonavi.amapauto",
        "com.autonavi.amapautoclone",
        "com.autonavi.amapauto.chenmo",
        "com.autonavi.minimap",
        "com.baidu.naviauto",
        "com.baidu.mapauto",
        "com.baidu.BaiduMap",
        "com.sogou.map.android.maps",
        "com.tencent.wecarnavi",
        "com.huawei.maps.app"
    };

    public static final String SCHEME_BYD = "bydautomap";
    public static final String SCHEME_AMAP_AUTO = "androidauto";
    public static final String SCHEME_AMAP_MOBILE = "amapuri";
    public static final String SCHEME_BAIDU = "baidumap";

    public static final String ACTION_AMAP_RECV = "AUTONAVI_STANDARD_BROADCAST_RECV";
    public static final String ACTION_AMAP_SEND = "AUTONAVI_STANDARD_BROADCAST_SEND";
    public static final String ACTION_AMAP_SEND_ALT = "com.autonavi.amapauto.broadcast.send";
    public static final String ACTION_BYD_MAP_SEND = "com.byd.automap.broadcast.send";

    public static final int KEY_TYPE_GUIDE_INFO = 10001;
    public static final int KEY_TYPE_STATE_CHANGE = 10019;
    public static final int KEY_TYPE_EXIT_NAVI = 10021;
    public static final int KEY_TYPE_REQUEST_GUIDE_INFO = 10030;
    public static final int KEY_TYPE_TRAFFIC_TOGGLE = 10034;
    public static final int KEY_TYPE_KEYWORD_SEARCH = 10036;
    public static final int KEY_TYPE_COORD_NAVI = 10038;
    public static final int KEY_TYPE_SPECIAL_DEST = 10040;
    public static final int KEY_TYPE_LANE_INFO = 13012;
    public static final int KEY_TYPE_CUR_ROAD = 60021;
    public static final int KEY_TYPE_TRAFFIC_LIGHT = 60073;

    private static final int RECEIVER_EXPORTED_FLAG = 2; // Context.RECEIVER_EXPORTED (API 33+)
    private static final String SOURCE_APP = "StradaOS";
    private static final long BROADCAST_PRIORITY_WINDOW_MS = 8000L;
    private static final long CUR_ROAD_TTL_MS = 60000L;
    private static volatile long lastBroadcastHudAtMs;
    private static volatile long lastClusterLogHudAtMs;
    private static volatile long lastOverlayHudAtMs;
    private static volatile boolean overlayHudActive;
    private static volatile String overlayHudPkg = "";
    private static volatile String lastKnownCurRoad = "";
    private static volatile long lastKnownCurRoadAtMs;

    public static final class HudState {
        public String curRoadName = "";
        public String nextRoadName = "";
        public int segRemainDisM = -1;
        public int routeRemainDisM = -1;
        public int routeRemainTimeS = -1;
        public int curSpeedKmh = -1;
        public int limitedSpeedKmh = -1;
        public int cameraDistM = -1;
        public int icon;
        public int navState = -1;
        public boolean navigating;
        public long updatedAtMs;
        public String maneuverArrow = "";
        public String laneInfo = "";
        public int cameraSpeedKmh = -1;
        public String etaText = "";
        public int roundaboutNum = -1;

        public HudState() { }

        public HudState(String curRoadName, String nextRoadName, int segRemainDisM,
                        int routeRemainDisM, int routeRemainTimeS, int curSpeedKmh,
                        int limitedSpeedKmh, int cameraDistM, int icon, int navState,
                        boolean navigating, long updatedAtMs,
                        String maneuverArrow, String laneInfo, int cameraSpeedKmh,
                        String etaText, int roundaboutNum) {
            this.curRoadName = nonNull(curRoadName);
            this.nextRoadName = nonNull(nextRoadName);
            this.segRemainDisM = segRemainDisM;
            this.routeRemainDisM = routeRemainDisM;
            this.routeRemainTimeS = routeRemainTimeS;
            this.curSpeedKmh = curSpeedKmh;
            this.limitedSpeedKmh = limitedSpeedKmh;
            this.cameraDistM = cameraDistM;
            this.icon = icon;
            this.navState = navState;
            this.navigating = navigating;
            this.updatedAtMs = updatedAtMs;
            this.maneuverArrow = nonNull(maneuverArrow);
            this.laneInfo = nonNull(laneInfo);
            this.cameraSpeedKmh = cameraSpeedKmh;
            this.etaText = nonNull(etaText);
            this.roundaboutNum = roundaboutNum;
        }

        HudState copy() {
            return new HudState(curRoadName, nextRoadName, segRemainDisM, routeRemainDisM,
                    routeRemainTimeS, curSpeedKmh, limitedSpeedKmh, cameraDistM, icon,
                    navState, navigating, updatedAtMs, maneuverArrow, laneInfo,
                    cameraSpeedKmh, etaText, roundaboutNum);
        }

        public JSONObject toJson() {
            JSONObject o = new JSONObject();
            try {
                o.put("cur_road_name", nonNull(curRoadName));
                o.put("next_road_name", nonNull(nextRoadName));
                o.put("seg_remain_dis_m", segRemainDisM);
                o.put("route_remain_dis_m", routeRemainDisM);
                o.put("route_remain_time_s", routeRemainTimeS);
                o.put("cur_speed_kmh", curSpeedKmh);
                o.put("limited_speed_kmh", limitedSpeedKmh);
                o.put("camera_dist_m", cameraDistM);
                o.put("camera_speed_kmh", cameraSpeedKmh);
                o.put("icon", icon);
                o.put("maneuver_arrow", nonNull(maneuverArrow));
                o.put("lane_info", nonNull(laneInfo));
                o.put("eta_text", nonNull(etaText));
                o.put("roundabout_num", roundaboutNum);
                o.put("nav_state", navState);
                o.put("navigating", navigating);
                o.put("updated_at_ms", updatedAtMs);
            } catch (Throwable ignored) { }
            return o;
        }
    }

    public interface HudListener {
        void onHudUpdate(HudState state);
    }

    public static volatile HudState lastHud;
    private static BroadcastReceiver hudReceiver;
    private static HudListener hudListener;

    private ChinaCarNav() { }

    // ── Pure URI builders (no Android Context required) ──

    public static String buildHomeUri(String scheme) {
        String s = normalizeScheme(scheme);
        if (SCHEME_BYD.equals(s)) return "bydautomap://launch_go_home";
        if (SCHEME_AMAP_AUTO.equals(s)) return "androidauto://navi2SpecialDest?dest=home";
        if (SCHEME_BAIDU.equals(s)) return "baidumap://map/navi?query=" + enc("家") + "&src=" + SOURCE_APP;
        return "amapuri://navi2SpecialDest?dest=home";
    }

    public static String buildCompanyUri(String scheme) {
        String s = normalizeScheme(scheme);
        if (SCHEME_BYD.equals(s)) return "bydautomap://launch_go_company";
        if (SCHEME_AMAP_AUTO.equals(s)) return "androidauto://navi2SpecialDest?dest=crop";
        if (SCHEME_BAIDU.equals(s)) return "baidumap://map/navi?query=" + enc("公司") + "&src=" + SOURCE_APP;
        return "amapuri://navi2SpecialDest?dest=crop";
    }

    public static String buildChargingUri(String scheme) {
        String s = normalizeScheme(scheme);
        if (SCHEME_BYD.equals(s)) return "bydautomap://launch_go_charge";
        return buildSearchNearbyUri(s, "充电站");
    }

    public static String buildKeywordNaviUri(String scheme, String destination) {
        String s = normalizeScheme(scheme);
        String d = safeTrim(destination);
        if (SCHEME_BYD.equals(s)) return "bydautomap://launch_navi?destination=" + enc(d);
        if (SCHEME_AMAP_AUTO.equals(s)) {
            return "androidauto://keywordNavi?sourceApplication=" + SOURCE_APP
                + "&keywords=" + enc(d) + "&style=2";
        }
        if (SCHEME_BAIDU.equals(s)) return "baidumap://map/navi?query=" + enc(d) + "&src=" + SOURCE_APP;
        return "amapuri://route/plan/?sourceApplication=" + SOURCE_APP
            + "&dname=" + enc(d) + "&dev=0&t=0";
    }

    public static String buildSearchNearbyUri(String scheme, String keyword) {
        String s = normalizeScheme(scheme);
        String kw = safeTrim(keyword);
        if (SCHEME_BYD.equals(s)) return "bydautomap://search_nearby?keyword=" + enc(kw);
        if (SCHEME_AMAP_AUTO.equals(s)) {
            return "androidauto://arroundpoi?sourceApplication=" + SOURCE_APP
                + "&keywords=" + enc(kw) + "&dev=0";
        }
        if (SCHEME_BAIDU.equals(s)) {
            return "baidumap://map/place/nearby?query=" + enc(kw) + "&src=" + SOURCE_APP;
        }
        return "amapuri://poi?sourceApplication=" + SOURCE_APP + "&keywords=" + enc(kw);
    }

    public static String buildCoordNaviUri(String scheme, String name, double gcjLat, double gcjLon) {
        String s = normalizeScheme(scheme);
        String n = safeTrim(name);
        String latS = String.format(Locale.US, "%.6f", gcjLat);
        String lonS = String.format(Locale.US, "%.6f", gcjLon);
        if (SCHEME_BYD.equals(s)) {
            return "bydautomap://navi?lat=" + latS + "&lon=" + lonS
                + "&poiname=" + enc(n) + "&dev=0";
        }
        if (SCHEME_AMAP_AUTO.equals(s)) {
            return "androidauto://navi?sourceApplication=" + SOURCE_APP
                + "&poiname=" + enc(n) + "&lat=" + latS + "&lon=" + lonS + "&dev=0&style=2";
        }
        if (SCHEME_BAIDU.equals(s)) {
            return "baidumap://map/navi?location=" + latS + "," + lonS
                + "&query=" + enc(n) + "&coord_type=gcj02&src=" + SOURCE_APP;
        }
        return "amapuri://navi?sourceApplication=" + SOURCE_APP
            + "&poiname=" + enc(n) + "&lat=" + latS + "&lon=" + lonS + "&dev=0&style=2";
    }

    public static String buildExitNaviUri(String scheme) {
        String s = normalizeScheme(scheme);
        if (SCHEME_BYD.equals(s)) return "bydautomap://exit_navi";
        if (SCHEME_AMAP_AUTO.equals(s)) return "androidauto://navi?sourceApplication=" + SOURCE_APP + "&exit=1";
        if (SCHEME_BAIDU.equals(s)) return "baidumap://map/navi/exit?src=" + SOURCE_APP;
        return "amapuri://navi/exit?sourceApplication=" + SOURCE_APP;
    }

    // ── Amap Auto Standard Broadcast protocol ──

    /**
     * Builds an AUTONAVI_STANDARD_BROADCAST_RECV intent.
     * Coordinates for KEY_TYPE 10038 are expected in WGS-84 and converted to GCJ-02 here.
     */
    public static Intent buildAmapBroadcastIntent(int keyType, String name, String keyword,
                                                  double wgsLat, double wgsLon,
                                                  int dest, boolean trafficOn) {
        Intent i = new Intent(ACTION_AMAP_RECV);
        i.putExtra("KEY_TYPE", keyType);
        i.putExtra("SOURCE_APP", SOURCE_APP);
        if (keyType == KEY_TYPE_COORD_NAVI) {
            double[] gcj = ChinaGeo.wgs84ToGcj02(wgsLat, wgsLon);
            i.putExtra("POINAME", safeTrim(name));
            i.putExtra("LAT", gcj[0]);
            i.putExtra("LON", gcj[1]);
            i.putExtra("DEV", 0); // 0 = already GCJ-02
            i.putExtra("STYLE", 2);
        } else if (keyType == KEY_TYPE_SPECIAL_DEST) {
            i.putExtra("DEST", dest == 1 ? 1 : 0); // 0 = home, 1 = company
            i.putExtra("IS_START_NAVI", 0);
        } else if (keyType == KEY_TYPE_KEYWORD_SEARCH) {
            i.putExtra("KEYWORDS", safeTrim(keyword));
        } else if (keyType == KEY_TYPE_TRAFFIC_TOGGLE) {
            // 1 = enable live traffic layer, 0 = disable
            i.putExtra("EXTRA_STATE", trafficOn ? 1 : 0);
        }
        return i;
    }

    public static Intent buildAmapBroadcastIntent(int keyType) {
        return buildAmapBroadcastIntent(keyType, "", "", 0.0, 0.0, 0, false);
    }

    public static boolean sendAmapBroadcast(Context ctx, int keyType, String name, String keyword,
                                            double wgsLat, double wgsLon,
                                            int dest, boolean trafficOn) {
        if (ctx == null) return false;
        boolean sent = false;
        String[] targets = {"com.byd.automap", "com.byd.launchermap", "com.byd.naviauto", "com.autonavi.amapauto"};
        for (int i = 0; i < targets.length; i++) {
            if (!isInstalled(ctx, targets[i])) continue;
            try {
                Intent intent = buildAmapBroadcastIntent(keyType, name, keyword, wgsLat, wgsLon, dest, trafficOn);
                intent.setPackage(targets[i]);
                ctx.sendBroadcast(intent);
                sent = true;
            } catch (Throwable ignored) { }
        }
        if (!sent) {
            try {
                Intent intent = buildAmapBroadcastIntent(keyType, name, keyword, wgsLat, wgsLon, dest, trafficOn);
                PackageManager pm = ctx.getPackageManager();
                boolean hasReceiver = pm != null && !pm.queryBroadcastReceivers(intent, 0).isEmpty();
                ctx.sendBroadcast(intent);
                sent = hasReceiver;
            } catch (Throwable ignored) { }
        }
        return sent;
    }

    // ── Package detection & high-level launchers ──

    public static String detectedPackage(Context ctx) {
        if (ctx == null) return null;
        for (int i = 0; i < CN_NAV_PKGS.length; i++) {
            if (isInstalled(ctx, CN_NAV_PKGS[i])) return CN_NAV_PKGS[i];
        }
        return null;
    }

    public static boolean navigateHome(Context ctx) {
        if (ctx == null) return false;
        boolean bcast = sendAmapBroadcast(ctx, KEY_TYPE_SPECIAL_DEST, "", "", 0.0, 0.0, 0, false);
        String pkg = detectedPackage(ctx);
        if (launchUriWithFallback(ctx, pkg,
                buildHomeUri(SCHEME_BYD),
                buildHomeUri(SCHEME_AMAP_AUTO),
                buildHomeUri(SCHEME_AMAP_MOBILE),
                buildHomeUri(SCHEME_BAIDU))) return true;
        return bcast;
    }

    public static boolean navigateCompany(Context ctx) {
        if (ctx == null) return false;
        boolean bcast = sendAmapBroadcast(ctx, KEY_TYPE_SPECIAL_DEST, "", "", 0.0, 0.0, 1, false);
        String pkg = detectedPackage(ctx);
        if (launchUriWithFallback(ctx, pkg,
                buildCompanyUri(SCHEME_BYD),
                buildCompanyUri(SCHEME_AMAP_AUTO),
                buildCompanyUri(SCHEME_AMAP_MOBILE),
                buildCompanyUri(SCHEME_BAIDU))) return true;
        return bcast;
    }

    public static boolean navigateChargingStation(Context ctx) {
        if (ctx == null) return false;
        String pkg = detectedPackage(ctx);
        if (pkg != null && pkg.startsWith("com.byd.")) {
            if (startView(ctx, pkg, buildChargingUri(SCHEME_BYD))) return true;
        }
        return searchNearby(ctx, "充电站");
    }

    public static boolean navigateKeyword(Context ctx, String destination) {
        if (ctx == null) return false;
        String dest = safeTrim(destination);
        if (dest.length() == 0) return false;
        String pkg = detectedPackage(ctx);
        if (launchUriWithFallback(ctx, pkg,
                buildKeywordNaviUri(SCHEME_BYD, dest),
                buildKeywordNaviUri(SCHEME_AMAP_AUTO, dest),
                buildKeywordNaviUri(SCHEME_AMAP_MOBILE, dest),
                buildKeywordNaviUri(SCHEME_BAIDU, dest))) return true;
        return sendAmapBroadcast(ctx, KEY_TYPE_KEYWORD_SEARCH, "", dest, 0.0, 0.0, 0, false);
    }

    public static boolean searchNearby(Context ctx, String keyword) {
        if (ctx == null) return false;
        String kw = safeTrim(keyword);
        if (kw.length() == 0) return false;
        String pkg = detectedPackage(ctx);
        if (launchUriWithFallback(ctx, pkg,
                buildSearchNearbyUri(SCHEME_BYD, kw),
                buildSearchNearbyUri(SCHEME_AMAP_AUTO, kw),
                buildSearchNearbyUri(SCHEME_AMAP_MOBILE, kw),
                buildSearchNearbyUri(SCHEME_BAIDU, kw))) return true;
        return sendAmapBroadcast(ctx, KEY_TYPE_KEYWORD_SEARCH, "", kw, 0.0, 0.0, 0, false);
    }

    /**
     * Navigates to a WGS-84 coordinate, automatically converting to GCJ-02 for Chinese nav apps.
     */
    public static boolean navigateCoords(Context ctx, String name, double wgsLat, double wgsLon) {
        if (ctx == null || Double.isNaN(wgsLat) || Double.isNaN(wgsLon)) return false;
        double[] gcj = ChinaGeo.wgs84ToGcj02(wgsLat, wgsLon);
        String pkg = detectedPackage(ctx);
        if (launchUriWithFallback(ctx, pkg,
                buildCoordNaviUri(SCHEME_BYD, name, gcj[0], gcj[1]),
                buildCoordNaviUri(SCHEME_AMAP_AUTO, name, gcj[0], gcj[1]),
                buildCoordNaviUri(SCHEME_AMAP_MOBILE, name, gcj[0], gcj[1]),
                buildCoordNaviUri(SCHEME_BAIDU, name, gcj[0], gcj[1]))) return true;
        return sendAmapBroadcast(ctx, KEY_TYPE_COORD_NAVI, name, "", wgsLat, wgsLon, 0, false);
    }

    public static boolean exitNavigation(Context ctx) {
        if (ctx == null) return false;
        boolean bcast = sendAmapBroadcast(ctx, KEY_TYPE_EXIT_NAVI, "", "", 0.0, 0.0, 0, false);
        String pkg = detectedPackage(ctx);
        boolean uriOk = launchUriWithFallback(ctx, pkg,
                buildExitNaviUri(SCHEME_BYD),
                buildExitNaviUri(SCHEME_AMAP_AUTO),
                buildExitNaviUri(SCHEME_AMAP_MOBILE),
                buildExitNaviUri(SCHEME_BAIDU));
        return bcast || uriOk;
    }

    public static boolean toggleTraffic(Context ctx, boolean on) {
        return sendAmapBroadcast(ctx, KEY_TYPE_TRAFFIC_TOGGLE, "", "", 0.0, 0.0, 0, on);
    }

    // ── Live Amap Auto HUD broadcast receiver + Notification fallback ──

    /** Actively asks BYD AutoMap / Amap Auto to re-broadcast current TBT guide info (KEY_TYPE 10030). */
    public static boolean requestGuideInfo(Context ctx) {
        if (ctx == null) return false;
        return sendAmapBroadcast(ctx, KEY_TYPE_REQUEST_GUIDE_INFO, "", "", 0.0, 0.0, 0, false);
    }

    /** Returns true if the package is a known Chinese navigation app whose ongoing notification carries TBT info. */
    public static boolean isKnownNavPackage(String pkg) {
        if (pkg == null) return false;
        String p = pkg.trim();
        for (int i = 0; i < CN_NAV_PKGS.length; i++) {
            if (CN_NAV_PKGS[i].equals(p)) return true;
        }
        String low = p.toLowerCase(Locale.US);
        return low.contains("autonavi") || low.contains("automap") || low.contains("naviauto")
                || low.contains("mapauto") || low.contains("wecarnavi")
                || low.equals("com.baidu.baidumap") || low.equals("com.sogou.map.android.maps");
    }

    /** Synthesizes concise Chinese remaining distance + time summary when ETA_TEXT is absent in 10001. */
    public static String formatRemainSummary(int routeRemainDisM, int routeRemainTimeS) {
        StringBuilder sb = new StringBuilder();
        if (routeRemainDisM > 0) {
            sb.append("剩 ");
            if (routeRemainDisM >= 1000) {
                sb.append(String.format(Locale.US, "%.1fkm", routeRemainDisM / 1000f));
            } else {
                sb.append(routeRemainDisM).append("m");
            }
        }
        if (routeRemainTimeS > 0) {
            int mins = Math.max(1, (routeRemainTimeS + 30) / 60);
            if (sb.length() > 0) sb.append(" · ");
            if (mins >= 60) {
                int h = mins / 60;
                int m = mins % 60;
                sb.append(h).append("小时");
                if (m > 0) sb.append(m).append("分");
            } else {
                sb.append(mins).append("分钟");
            }
        }
        return sb.toString();
    }

    public static synchronized void registerHudReceiver(Context ctx, final HudListener listener) {
        if (ctx == null) return;
        unregisterHudReceiver(ctx);
        hudListener = listener;
        BroadcastReceiver rx = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                if (intent == null) return;
                String act = intent.getAction();
                if (!ACTION_AMAP_SEND.equals(act) && !ACTION_AMAP_SEND_ALT.equals(act)
                        && !ACTION_BYD_MAP_SEND.equals(act)) {
                    return;
                }
                HudState st = parseHudIntent(intent);
                if (st == null) return;
                int kt = intent.getIntExtra("KEY_TYPE", -1);
                if (kt == KEY_TYPE_GUIDE_INFO || kt == KEY_TYPE_LANE_INFO || kt == KEY_TYPE_TRAFFIC_LIGHT) {
                    lastBroadcastHudAtMs = System.currentTimeMillis();
                } else if (kt == KEY_TYPE_STATE_CHANGE && !st.navigating) {
                    overlayHudActive = false;
                }
                lastHud = st;
                HudListener l = hudListener;
                if (l != null) l.onHudUpdate(st);
            }
        };
        IntentFilter filter = new IntentFilter(ACTION_AMAP_SEND);
        filter.addAction(ACTION_AMAP_SEND_ALT);
        filter.addAction(ACTION_BYD_MAP_SEND);
        Context app = ctx.getApplicationContext();
        if (app == null) app = ctx;
        try {
            if (Build.VERSION.SDK_INT >= 33) {
                // Reflection avoids compile-time dependency on API 33 overload while keeping Android 14+ compliant.
                Method m = Context.class.getMethod("registerReceiver",
                        BroadcastReceiver.class, IntentFilter.class, int.class);
                m.invoke(app, rx, filter, Integer.valueOf(RECEIVER_EXPORTED_FLAG));
            } else {
                app.registerReceiver(rx, filter);
            }
            hudReceiver = rx;
        } catch (Throwable ignored) {
            try {
                app.registerReceiver(rx, filter);
                hudReceiver = rx;
            } catch (Throwable ignored2) { }
        }
    }

    public static synchronized void unregisterHudReceiver(Context ctx) {
        hudListener = null;
        BroadcastReceiver rx = hudReceiver;
        hudReceiver = null;
        if (rx == null || ctx == null) return;
        try {
            Context app = ctx.getApplicationContext();
            if (app == null) app = ctx;
            app.unregisterReceiver(rx);
        } catch (Throwable ignored) { }
    }

    /**
     * Fallback TBT ingestion from AutoNavi / BYD AutoMap / Baidu ongoing notifications (via MediaListener).
     * Never overrides fresh (< 8s) rich AUTONAVI_STANDARD_BROADCAST_SEND (KEY_TYPE 10001) telemetry
     * or an active floating nav overlay window.
     */
    public static void onNavNotification(String pkg, String title, String text, String subText, boolean ongoing) {
        if (!isKnownNavPackage(pkg)) return;
        long now = System.currentTimeMillis();
        if (lastBroadcastHudAtMs > 0L && (now - lastBroadcastHudAtMs) < BROADCAST_PRIORITY_WINDOW_MS) {
            return;
        }
        if (overlayHudActive && lastOverlayHudAtMs > 0L && (now - lastOverlayHudAtMs) < BROADCAST_PRIORITY_WINDOW_MS) {
            return;
        }
        HudState parsed = parseNavNotification(pkg, title, text, subText, ongoing);
        if (parsed == null) return;
        parsed.updatedAtMs = now;
        lastHud = parsed;
        HudListener l = hudListener;
        if (l != null) l.onHudUpdate(parsed);
    }

    /** Clears notification-sourced HUD state when the nav app dismisses its ongoing navigation notification. */
    public static void onNavNotificationRemoved(String pkg) {
        if (!isKnownNavPackage(pkg)) return;
        long now = System.currentTimeMillis();
        if (lastBroadcastHudAtMs > 0L && (now - lastBroadcastHudAtMs) < BROADCAST_PRIORITY_WINDOW_MS) {
            return;
        }
        if (overlayHudActive && lastOverlayHudAtMs > 0L && (now - lastOverlayHudAtMs) < BROADCAST_PRIORITY_WINDOW_MS) {
            return;
        }
        HudState cur = lastHud;
        if (cur != null && cur.navigating) {
            HudState ended = cur.copy();
            ended.navigating = false;
            ended.updatedAtMs = now;
            lastHud = ended;
            HudListener l = hudListener;
            if (l != null) l.onHudUpdate(ended);
        }
    }

    /** Returns true if a direct rich AUTONAVI 10001 broadcast was received within the priority window. */
    public static boolean hasFreshDirectBroadcast() {
        return lastBroadcastHudAtMs > 0L
                && (System.currentTimeMillis() - lastBroadcastHudAtMs) < BROADCAST_PRIORITY_WINDOW_MS;
    }

    /**
     * Shizuku-sourced BYD AutoMap TBT ingestion from BYD AmapService / cluster bridge logs.
     * On DiLink 4.0, com.byd.automap sends explicit KEY_TYPE=10001 to com.example.amapservice;
     * parsing AmapService + AbsBYDAutoDevice cluster frames provides exact turn arrow, distance,
     * unmasked UTF-16LE next road name, remaining distance/time, and ETA even without a floating window.
     */
    public static void onBydAmapServiceLog(String rawLog) {
        if (rawLog == null || rawLog.trim().length() == 0) return;
        long now = System.currentTimeMillis();
        if (lastBroadcastHudAtMs > 0L && (now - lastBroadcastHudAtMs) < BROADCAST_PRIORITY_WINDOW_MS) {
            return;
        }
        HudState parsed = parseBydAmapServiceLog(rawLog);
        if (parsed == null) return;
        parsed.updatedAtMs = now;
        if (!parsed.navigating) {
            // Only clear if we were previously showing cluster-log or overlay BYD nav
            HudState cur = lastHud;
            if (cur != null && cur.navigating && !overlayHudActive) {
                lastClusterLogHudAtMs = 0L;
                lastHud = parsed;
                HudListener l = hudListener;
                if (l != null) l.onHudUpdate(parsed);
            }
            return;
        }
        lastClusterLogHudAtMs = now;
        HudState prev = lastHud;
        boolean same = prev != null && prev.navigating
                && prev.segRemainDisM == parsed.segRemainDisM
                && prev.routeRemainDisM == parsed.routeRemainDisM
                && prev.icon == parsed.icon
                && nonNull(prev.maneuverArrow).equals(nonNull(parsed.maneuverArrow))
                && nonNull(prev.nextRoadName).equals(nonNull(parsed.nextRoadName))
                && nonNull(prev.etaText).equals(nonNull(parsed.etaText));
        lastHud = parsed;
        if (!same || (now - prev.updatedAtMs) >= 3000L) {
            HudListener l = hudListener;
            if (l != null) l.onHudUpdate(parsed);
        }
    }

    /**
     * Pure JVM-testable parser for BYD DiLink 4.0 AmapService + AbsBYDAutoDevice nav log lines
     * (accepts either newline-separated or " | "-joined single-line daemon output).
     */
    public static HudState parseBydAmapServiceLog(String rawLog) {
        if (rawLog == null || rawLog.trim().length() == 0) return null;
        String[] lines = rawLog.split("\\r?\\n|\\s\\|\\s");
        Boolean navActive = null;
        int icon = 0;
        int segDistM = -1;
        int routeDistM = -1;
        int roundabout = -1;
        String maskedNextRoad = "";
        String decodedNextRoad = "";
        String etaText = "";
        String remDisAuto = "";
        String remTimeAuto = "";

        for (int i = 0; i < lines.length; i++) {
            String ln = lines[i] != null ? lines[i].trim() : "";
            if (ln.length() == 0) continue;

            if (ln.contains("mIsBYDMapNaving=") || ln.contains("mIsGAODENaving=")) {
                boolean bydOn = ln.contains("mIsBYDMapNaving=true");
                boolean gdOn = ln.contains("mIsGAODENaving=true");
                navActive = Boolean.valueOf(bydOn || gdOn);
            }

            int idx;
            if ((idx = ln.indexOf("NEW_ICON:")) >= 0) {
                int v = parseLeadingInt(ln.substring(idx + 9));
                if (v > 0) icon = v;
            } else if ((idx = ln.indexOf("SEG_REMAIN_DIS:")) >= 0 && !ln.contains("NEXT_SEG_REMAIN_DIS:")) {
                int v = parseLeadingInt(ln.substring(idx + 15));
                if (v >= 0) segDistM = v;
            } else if ((idx = ln.indexOf("ROUTE_REMAIN_DIS:")) >= 0) {
                int v = parseLeadingInt(ln.substring(idx + 17));
                if (v >= 0) routeDistM = v;
            } else if ((idx = ln.indexOf("ROUNG_ABOUT_NUM:")) >= 0 && !ln.contains("NEXT_ROUNG_ABOUT_NUM:")) {
                int v = parseLeadingInt(ln.substring(idx + 16));
                if (v >= 0) roundabout = v;
            } else if ((idx = ln.indexOf("NEXT_ROAD_NAME:")) >= 0 && !ln.contains("NEXT_NEXT_ROAD_NAME:")) {
                String r = ln.substring(idx + 15).trim();
                if (r.length() > 0) maskedNextRoad = r;
            } else if ((idx = ln.indexOf("ETA_TEXT string:")) >= 0) {
                String e = ln.substring(idx + 16).trim();
                if (e.length() > 0) etaText = e;
            } else if ((idx = ln.indexOf("ROUTE_REMAIN_DIS_AUTO:")) >= 0) {
                String d = ln.substring(idx + 22).trim();
                if (d.length() > 0) remDisAuto = d;
            } else if ((idx = ln.indexOf("ROUTE_REMAIN_TIME_AUTO:")) >= 0) {
                String t = ln.substring(idx + 23).trim();
                if (t.length() > 0) remTimeAuto = t;
            } else if (ln.contains("43fa1008") && ln.contains("bufferDataValue is [")) {
                int lb = ln.indexOf('[');
                int rb = ln.indexOf(']', lb + 1);
                if (lb >= 0 && rb > lb + 1) {
                    String s = decodeSignedUtf16LeArray(ln.substring(lb + 1, rb));
                    if (s.length() > 0) decodedNextRoad = s;
                }
            } else if (ln.contains("43f01018") || ln.contains("4ca00008")) {
                int iv = ln.indexOf("intValue is ");
                if (iv >= 0) {
                    int v = parseLeadingInt(ln.substring(iv + 12));
                    if (v >= 0) segDistM = v;
                }
            } else if (ln.contains("43e0003a")) {
                int iv = ln.indexOf("intValue is ");
                if (iv >= 0) {
                    int v = parseLeadingInt(ln.substring(iv + 12));
                    if (v > 0 && icon <= 0) icon = v;
                }
            }
        }

        if (Boolean.FALSE.equals(navActive)) {
            HudState off = new HudState();
            off.navigating = false;
            return off;
        }
        boolean hasData = segDistM >= 0 || icon > 0 || decodedNextRoad.length() > 0 || remDisAuto.length() > 0;
        if (!hasData) return null;
        if (navActive == null && segDistM < 0) return null;

        HudState st = new HudState();
        st.navigating = true;
        st.icon = icon;
        st.maneuverArrow = icon > 0 ? mapAutoNaviIconToArrow(icon) : "↑";
        if (st.maneuverArrow.length() == 0) st.maneuverArrow = "↑";
        st.segRemainDisM = segDistM;
        st.routeRemainDisM = routeDistM;
        st.roundaboutNum = roundabout;
        String road = decodedNextRoad.length() > 0 ? decodedNextRoad
                : (!maskedNextRoad.contains("...") ? maskedNextRoad : "");
        st.nextRoadName = road;
        if (remDisAuto.length() > 0 || remTimeAuto.length() > 0) {
            StringBuilder eb = new StringBuilder("剩 ");
            if (remDisAuto.length() > 0) eb.append(remDisAuto);
            if (remTimeAuto.length() > 0) {
                if (remDisAuto.length() > 0) eb.append(" · ");
                eb.append(remTimeAuto);
            }
            if (etaText.length() > 0) {
                eb.append(" · ").append(etaText.replace("预计", "").trim());
            }
            st.etaText = eb.toString();
        } else if (etaText.length() > 0) {
            st.etaText = etaText;
        } else if (routeDistM > 0) {
            st.etaText = formatRemainSummary(routeDistM, -1);
        }
        return st;
    }

    private static int parseLeadingInt(String s) {
        if (s == null) return -1;
        String t = s.trim();
        int end = 0;
        while (end < t.length() && Character.isDigit(t.charAt(end))) end++;
        if (end == 0) return -1;
        try { return Integer.parseInt(t.substring(0, end)); }
        catch (Throwable ignored) { return -1; }
    }

    /** Decodes Java Arrays.toString byte list (e.g. "-32, 101, 13, 84") as UTF-16LE text. */
    public static String decodeSignedUtf16LeArray(String csv) {
        if (csv == null || csv.trim().length() == 0) return "";
        String[] parts = csv.split(",");
        if (parts.length < 2) return "";
        byte[] bytes = new byte[parts.length];
        int n = 0;
        for (int i = 0; i < parts.length; i++) {
            try {
                int v = Integer.parseInt(parts[i].trim());
                bytes[n++] = (byte) v;
            } catch (Throwable ignored) { }
        }
        int even = n & ~1;
        if (even < 2) return "";
        try {
            String s = new String(bytes, 0, even, "UTF-16LE").replace("\u0000", "").trim();
            return s;
        } catch (Throwable ignored) {
            return "";
        }
    }

    /**
     * Accessibility-sourced TBT ingestion from BYD AutoMap / AutoNavi floating nav overlay windows.
     * On DiLink 4.0, com.byd.automap targets KEY_TYPE=10001 explicitly to com.example.amapservice,
     * so reading its visible floating nav card via NotifArt AccessibilityService provides real TBT.
     * Never overrides fresh (< 8s) rich KEY_TYPE=10001 broadcast telemetry or richer cluster-log arrow/road/ETA.
     */
    public static void onNavOverlaySnapshot(String pkg, List<String> tokens) {
        if (!isKnownNavPackage(pkg)) return;
        long now = System.currentTimeMillis();
        if (lastBroadcastHudAtMs > 0L && (now - lastBroadcastHudAtMs) < BROADCAST_PRIORITY_WINDOW_MS) {
            return;
        }
        HudState parsed = parseNavOverlayTexts(pkg, tokens);
        if (parsed == null) return;
        HudState prev = lastHud;
        boolean freshCluster = lastClusterLogHudAtMs > 0L
                && (now - lastClusterLogHudAtMs) < BROADCAST_PRIORITY_WINDOW_MS
                && prev != null && prev.navigating;
        if (freshCluster) {
            // Keep rich arrow, unmasked road name, and ETA from AmapService cluster log; update live distance
            HudState merged = prev.copy();
            if (parsed.segRemainDisM >= 0) merged.segRemainDisM = parsed.segRemainDisM;
            if (safeTrim(merged.nextRoadName).length() == 0 && safeTrim(parsed.nextRoadName).length() > 0) {
                merged.nextRoadName = parsed.nextRoadName;
            }
            if (safeTrim(merged.etaText).length() == 0 && safeTrim(parsed.etaText).length() > 0) {
                merged.etaText = parsed.etaText;
            }
            parsed = merged;
        } else {
            // Enrich compact BYD AutoMap floating widget ("← 73 米") with recent implicit 60021 road name
            if (safeTrim(parsed.nextRoadName).length() == 0 && safeTrim(parsed.curRoadName).length() == 0) {
                String road = lastKnownCurRoad;
                if (road != null && road.length() > 0 && (now - lastKnownCurRoadAtMs) < CUR_ROAD_TTL_MS) {
                    parsed.curRoadName = road;
                }
            }
            if (prev != null && prev.navigating && overlayHudActive
                    && safeTrim(parsed.maneuverArrow).length() == 0
                    && safeTrim(prev.maneuverArrow).length() > 0) {
                parsed.maneuverArrow = prev.maneuverArrow;
            }
            if (safeTrim(parsed.maneuverArrow).length() == 0) {
                parsed.maneuverArrow = "↑";
            }
        }
        parsed.updatedAtMs = now;
        overlayHudActive = true;
        overlayHudPkg = pkg;
        lastOverlayHudAtMs = now;
        boolean same = prev != null && prev.navigating
                && prev.segRemainDisM == parsed.segRemainDisM
                && nonNull(prev.maneuverArrow).equals(nonNull(parsed.maneuverArrow))
                && nonNull(prev.nextRoadName).equals(nonNull(parsed.nextRoadName))
                && nonNull(prev.curRoadName).equals(nonNull(parsed.curRoadName))
                && nonNull(prev.etaText).equals(nonNull(parsed.etaText))
                && prev.limitedSpeedKmh == parsed.limitedSpeedKmh;
        lastHud = parsed;
        if (!same || (now - prev.updatedAtMs) >= 3000L) {
            HudListener l = hudListener;
            if (l != null) l.onHudUpdate(parsed);
        }
    }

    /** Clears overlay-sourced HUD state when the nav app closes its floating overlay window. */
    public static void onNavOverlayCleared(String pkg) {
        if (!overlayHudActive) return;
        if (pkg != null && pkg.length() > 0 && overlayHudPkg.length() > 0 && !overlayHudPkg.equals(pkg)) {
            return;
        }
        overlayHudActive = false;
        overlayHudPkg = "";
        long now = System.currentTimeMillis();
        if (lastBroadcastHudAtMs > 0L && (now - lastBroadcastHudAtMs) < BROADCAST_PRIORITY_WINDOW_MS) {
            return;
        }
        HudState cur = lastHud;
        if (cur != null && cur.navigating) {
            HudState ended = cur.copy();
            ended.navigating = false;
            ended.updatedAtMs = now;
            lastHud = ended;
            HudListener l = hudListener;
            if (l != null) l.onHudUpdate(ended);
        }
    }

    /**
     * Pure JVM-testable parser for visible tokens extracted from BYD AutoMap / AutoNavi / Baidu
     * floating navigation overlay cards (handles split TextViews such as ["73", "米"] -> 73m).
     */
    public static HudState parseNavOverlayTexts(String pkg, List<String> rawTokens) {
        if (!isKnownNavPackage(pkg) || rawTokens == null || rawTokens.isEmpty()) return null;

        // Pass 1: separate @hint:/@desc: metadata FIRST so interleaved view-id hints never split ["73", "米"]
        List<String> plain = new ArrayList<String>(rawTokens.size());
        String explicitArrow = "";
        for (int k = 0; k < rawTokens.size(); k++) {
            String t = safeTrim(rawTokens.get(k));
            if (t.length() == 0) continue;
            if (t.startsWith("@hint:") || t.startsWith("@desc:")) {
                String hint = t.substring(6).trim();
                if (explicitArrow.length() == 0) {
                    String a = inferArrowFromOverlayHint(hint);
                    if (a.length() > 0) explicitArrow = a;
                }
            } else {
                plain.add(t);
            }
        }
        // Pass 2: merge adjacent pure-number + distance-unit pairs (e.g., "73" + "米" -> "73米")
        List<String> tokens = new ArrayList<String>(plain.size());
        int i = 0;
        while (i < plain.size()) {
            String t = plain.get(i);
            if (i + 1 < plain.size() && isPureNumberToken(t)) {
                String next = plain.get(i + 1);
                if (isDistanceUnitToken(next)) {
                    tokens.add(t + next);
                    i += 2;
                    continue;
                }
            }
            tokens.add(t);
            i++;
        }
        if (tokens.isEmpty() && explicitArrow.length() == 0) return null;

        int segDistM = -1;
        int speedLimit = -1;
        String nextRoad = "";
        String etaA = "";
        String etaB = "";
        String arrow = explicitArrow;
        boolean hasTurnCue = false;

        for (int idx = 0; idx < tokens.size(); idx++) {
            String tok = tokens.get(idx);
            if (isOverlayNoiseToken(tok)) continue;

            if (arrow.length() == 0) {
                String inferred = inferExplicitArrow(tok);
                if (inferred.length() > 0) {
                    arrow = inferred;
                    hasTurnCue = true;
                }
            }
            if (tok.contains("左转") || tok.contains("右转") || tok.contains("直行")
                    || tok.contains("掉头") || tok.contains("靠左") || tok.contains("靠右")
                    || tok.contains("环岛") || tok.contains("进入") || tok.contains("出口")) {
                hasTurnCue = true;
            }

            // Speed limit (e.g. "限速80" or "限速 60")
            if (speedLimit < 0 && tok.contains("限速")) {
                java.util.regex.Matcher sm = java.util.regex.Pattern
                        .compile("限速\\s*(\\d{2,3})").matcher(tok);
                if (sm.find()) {
                    try {
                        int lv = Integer.parseInt(sm.group(1));
                        if (lv >= 20 && lv <= 150) speedLimit = lv;
                    } catch (Throwable ignored) { }
                }
            }

            boolean isEtaTok = tok.contains("剩") || tok.contains("预计") || tok.contains("到达")
                    || tok.contains("分钟") || tok.contains("小时") || tok.contains("全程")
                    || tok.contains("距终点");
            if (isEtaTok) {
                if (etaA.length() == 0) etaA = tok;
                else if (etaB.length() == 0 && !etaA.equals(tok)) etaB = tok;
                continue;
            }

            int d = extractFirstDistanceMeters(tok);
            if (d >= 0 && segDistM < 0) {
                segDistM = d;
                // Check if the same token also carries "进入XX路"
                int ei = tok.indexOf("进入");
                if (ei >= 0 && ei + 2 < tok.length() && nextRoad.length() == 0) {
                    String tail = tok.substring(ei + 2).trim();
                    int cut = findClauseEnd(tail);
                    String candidate = (cut > 0 ? tail.substring(0, cut) : tail).trim();
                    if (candidate.length() >= 2 && !isOverlayNoiseToken(candidate)) {
                        nextRoad = candidate;
                    }
                }
                continue;
            }

            // Road / instruction text
            if (nextRoad.length() == 0 && !isPureNumberToken(tok) && tok.length() >= 2) {
                int ei = tok.indexOf("进入");
                if (ei >= 0 && ei + 2 < tok.length()) {
                    String tail = tok.substring(ei + 2).trim();
                    int cut = findClauseEnd(tail);
                    String candidate = (cut > 0 ? tail.substring(0, cut) : tail).trim();
                    if (candidate.length() >= 2 && !isOverlayNoiseToken(candidate)) {
                        nextRoad = candidate;
                        continue;
                    }
                }
                // Avoid pure clock like "23:15" or speed like "45km/h"
                if (!tok.matches("^\\d{1,2}:\\d{2}$") && !tok.toLowerCase(Locale.US).contains("km/h")) {
                    nextRoad = tok;
                }
            }
        }

        String eta = etaA;
        if (etaB.length() > 0) {
            eta = eta.length() > 0 ? (eta + " · " + etaB) : etaB;
        }
        if (nextRoad.length() > 28) nextRoad = nextRoad.substring(0, 28);

        // Require at least one real TBT signal so idle dialogs/buttons never trigger HUD
        if (segDistM < 0 && eta.length() == 0 && !hasTurnCue && explicitArrow.length() == 0) {
            return null;
        }

        HudState st = new HudState();
        st.navigating = true;
        st.segRemainDisM = segDistM;
        st.maneuverArrow = arrow.length() > 0 ? arrow : "↑";
        st.nextRoadName = nextRoad;
        st.curRoadName = "";
        st.etaText = eta;
        st.limitedSpeedKmh = speedLimit;
        return st;
    }

    private static boolean isPureNumberToken(String s) {
        return s != null && s.matches("^\\d+(?:\\.\\d+)?$");
    }

    private static boolean isDistanceUnitToken(String s) {
        if (s == null) return false;
        String t = s.trim();
        return "米".equals(t) || "公里".equals(t) || "米后".equals(t) || "公里后".equals(t)
                || "m".equalsIgnoreCase(t) || "km".equalsIgnoreCase(t)
                || "m后".equalsIgnoreCase(t) || "km后".equalsIgnoreCase(t);
    }

    private static boolean isOverlayNoiseToken(String s) {
        if (s == null) return true;
        String t = s.trim();
        if (t.length() == 0) return true;
        return "高德地图".equals(t) || "高德地图定制版".equals(t) || "高德导航".equals(t)
                || "百度地图".equals(t) || "地图服务".equals(t) || "定位服务".equals(t)
                || "位置服务".equals(t) || "正在后台运行".equals(t) || "后台运行中".equals(t)
                || "退出".equals(t) || "退出导航".equals(t) || "结束导航".equals(t)
                || "静音".equals(t) || "播报".equals(t) || "关闭".equals(t)
                || "展开".equals(t) || "收起".equals(t) || "全览".equals(t)
                || "路线".equals(t) || "设置".equals(t) || "刷新".equals(t)
                || "搜索".equals(t) || "回家".equals(t) || "去公司".equals(t)
                || "米".equals(t) || "公里".equals(t);
    }

    private static String inferExplicitArrow(String text) {
        if (text == null || text.length() == 0) return "";
        if (text.contains("←")) return "←";
        if (text.contains("→")) return "→";
        if (text.contains("↖")) return "↖";
        if (text.contains("↗")) return "↗";
        if (text.contains("↙")) return "↙";
        if (text.contains("↘")) return "↘";
        if (text.contains("↶")) return "↶";
        if (text.contains("↷")) return "↷";
        if (text.contains("◎")) return "◎";
        if (text.contains("⚑")) return "⚑";
        if (text.contains("右掉头")) return "↷";
        if (text.contains("掉头")) return "↶";
        if (text.contains("左前方") || text.contains("靠左")) return "↖";
        if (text.contains("右前方") || text.contains("靠右")) return "↗";
        if (text.contains("左后方")) return "↙";
        if (text.contains("右后方")) return "↘";
        if (text.contains("左转")) return "←";
        if (text.contains("右转")) return "→";
        if (text.contains("环岛")) return "◎";
        if (text.contains("目的地") || text.contains("到达终点")) return "⚑";
        if (text.contains("直行")) return "↑";
        return "";
    }

    private static String inferArrowFromOverlayHint(String hint) {
        if (hint == null || hint.length() == 0) return "";
        String zh = inferExplicitArrow(hint);
        if (zh.length() > 0) return zh;
        String low = hint.toLowerCase(Locale.US);
        // Check AutoNavi standard sou<N> / icon_<N> naming
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("(?:sou|turn_?icon_?|navi_?icon_?)(\\d{1,2})").matcher(low);
        if (m.find()) {
            try {
                int code = Integer.parseInt(m.group(1));
                String mapped = mapAutoNaviIconToArrow(code);
                if (mapped.length() > 0) return mapped;
            } catch (Throwable ignored) { }
        }
        if (low.contains("right_uturn") || low.contains("uturn_right")) return "↷";
        if (low.contains("uturn") || low.contains("u_turn")) return "↶";
        if (low.contains("left_front") || low.contains("slight_left") || low.contains("keep_left")) return "↖";
        if (low.contains("right_front") || low.contains("slight_right") || low.contains("keep_right")) return "↗";
        if (low.contains("left_back") || low.contains("sharp_left")) return "↙";
        if (low.contains("right_back") || low.contains("sharp_right")) return "↘";
        if (low.contains("turn_left") || low.contains("arrow_left") || low.endsWith("_left")) return "←";
        if (low.contains("turn_right") || low.contains("arrow_right") || low.endsWith("_right")) return "→";
        if (low.contains("roundabout")) return "◎";
        if (low.contains("dest") || low.contains("arrive") || low.contains("flag")) return "⚑";
        if (low.contains("straight")) return "↑";
        return "";
    }

    /**
     * Pure JVM-testable parser extracting TBT arrow, maneuver distance, next road, and remaining ETA
     * from AutoNavi / BYD AutoMap / Baidu Map ongoing navigation notifications.
     */
    public static HudState parseNavNotification(String pkg, String title, String text, String subText, boolean ongoing) {
        if (!isKnownNavPackage(pkg)) return null;
        String ti = safeTrim(title);
        String tx = safeTrim(text);
        String su = safeTrim(subText);
        if (ti.length() == 0 && tx.length() == 0) return null;
        String combined = ti + " " + tx + " " + su;
        // Reject generic foreground-service keepalive notifications (e.g. BYD AutoMap "高德地图定制版 / 地图服务")
        boolean hasDistance = extractFirstDistanceMeters(combined) >= 0;
        boolean hasTurnOrRoad = combined.contains("左转") || combined.contains("右转")
                || combined.contains("直行") || combined.contains("掉头")
                || combined.contains("靠左") || combined.contains("靠右")
                || combined.contains("环岛") || combined.contains("进入")
                || combined.contains("前方") || combined.contains("出口")
                || combined.contains("匝道") || combined.contains("目的地");
        boolean hasEta = combined.contains("剩余") || combined.contains("预计")
                || combined.contains("分钟") || combined.contains("小时");
        boolean hasActiveNavPhrase = combined.contains("正在导航") || combined.contains("导航中");
        if (!hasDistance && !hasTurnOrRoad && !hasEta && !hasActiveNavPhrase) {
            return null;
        }
        // Ignore generic idle/update notifications from map apps
        if ((combined.contains("更新") || combined.contains("离线地图") || combined.contains("下载"))
                && !hasTurnOrRoad && !hasActiveNavPhrase) {
            return null;
        }

        HudState st = new HudState();
        st.navigating = true;
        st.maneuverArrow = inferArrowFromChineseText(combined);
        st.segRemainDisM = extractFirstDistanceMeters(ti.length() > 0 ? ti : tx);

        // Extract ETA / remaining text (e.g., "剩余 12.5公里 25分钟" or "距目的地 8.3公里 预计16分钟")
        String eta = "";
        if (tx.contains("剩余") || tx.contains("预计") || tx.contains("分钟") || tx.contains("小时")) {
            eta = tx;
        } else if (su.contains("剩余") || su.contains("预计") || su.contains("分钟")) {
            eta = su;
        }
        st.etaText = eta;

        // Extract road / instruction label
        String road = "";
        int enterIdx = combined.indexOf("进入");
        if (enterIdx >= 0 && enterIdx + 2 < combined.length()) {
            String tail = combined.substring(enterIdx + 2).trim();
            int cut = findClauseEnd(tail);
            road = (cut > 0 ? tail.substring(0, cut) : tail).trim();
        }
        if (road.length() == 0) {
            road = ti.length() > 0 ? ti : tx;
        }
        if (road.length() > 28) road = road.substring(0, 28);
        st.nextRoadName = road;
        st.curRoadName = road;
        return st;
    }

    private static int findClauseEnd(String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '，' || c == ',' || c == '·' || c == ' ' || c == '；' || c == '|' || c == '\n') {
                return i;
            }
        }
        return -1;
    }

    private static String inferArrowFromChineseText(String text) {
        if (text == null) return "↑";
        if (text.contains("右掉头")) return "↷";
        if (text.contains("掉头")) return "↶";
        if (text.contains("左前方") || text.contains("靠左")) return "↖";
        if (text.contains("右前方") || text.contains("靠右")) return "↗";
        if (text.contains("左后方")) return "↙";
        if (text.contains("右后方")) return "↘";
        if (text.contains("左转")) return "←";
        if (text.contains("右转")) return "→";
        if (text.contains("环岛")) return "◎";
        if (text.contains("目的地") || text.contains("到达")) return "⚑";
        return "↑";
    }

    private static int extractFirstDistanceMeters(String text) {
        if (text == null || text.length() == 0) return -1;
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("(\\d+(?:\\.\\d+)?)\\s*(公里|km|KM|米|m|M)")
                .matcher(text);
        if (m.find()) {
            try {
                double v = Double.parseDouble(m.group(1));
                String u = m.group(2);
                if ("公里".equals(u) || "km".equalsIgnoreCase(u)) {
                    return (int) Math.round(v * 1000.0);
                }
                return (int) Math.round(v);
            } catch (Throwable ignored) { }
        }
        return -1;
    }

    /**
     * Maps AutoNavi ICON / NEW_ICON turn codes to crisp HUD arrow/symbol glyphs.
     */
    public static String mapAutoNaviIconToArrow(int icon) {
        switch (icon) {
            case 2: return "←";
            case 3: return "→";
            case 4:
            case 20:
            case 65: return "↖";
            case 5:
            case 21:
            case 66: return "↗";
            case 6:
            case 67: return "↙";
            case 7:
            case 68: return "↘";
            case 8: return "↶";
            case 19: return "↷";
            case 1:
            case 9:
            case 16:
            case 17:
            case 18: return "↑";
            case 10:
            case 11:
            case 12:
            case 22:
            case 23:
            case 24:
            case 25:
            case 26:
            case 27:
            case 28: return "◎";
            case 13: return "P";
            case 14: return "T";
            case 15: return "⚑";
            default: return icon > 0 ? "↑" : "";
        }
    }

    /**
     * Parses AutoNavi standard broadcasts:
     * - KEY_TYPE 10001 (guide info)
     * - KEY_TYPE 10019 (navigation state change)
     * - KEY_TYPE 13012 (lane info JSON / string)
     * - KEY_TYPE 60073 (traffic light countdown)
     */
    public static HudState parseHudIntent(Intent intent) {
        if (intent == null) return null;
        int keyType = intent.getIntExtra("KEY_TYPE", -1);
        if (keyType != KEY_TYPE_GUIDE_INFO
                && keyType != KEY_TYPE_STATE_CHANGE
                && keyType != KEY_TYPE_LANE_INFO
                && keyType != KEY_TYPE_CUR_ROAD
                && keyType != KEY_TYPE_TRAFFIC_LIGHT) {
            return null;
        }
        HudState prev = lastHud;
        HudState st = prev != null ? prev.copy() : new HudState();
        st.updatedAtMs = System.currentTimeMillis();
        if (keyType == KEY_TYPE_GUIDE_INFO) {
            if (intent.hasExtra("CUR_ROAD_NAME")) st.curRoadName = nonNull(intent.getStringExtra("CUR_ROAD_NAME"));
            else if (intent.hasExtra("EXTRA_CUR_ROAD_NAME")) st.curRoadName = nonNull(intent.getStringExtra("EXTRA_CUR_ROAD_NAME"));
            if (intent.hasExtra("NEXT_ROAD_NAME")) st.nextRoadName = nonNull(intent.getStringExtra("NEXT_ROAD_NAME"));
            else if (intent.hasExtra("EXTRA_NEXT_ROAD_NAME")) st.nextRoadName = nonNull(intent.getStringExtra("EXTRA_NEXT_ROAD_NAME"));
            if (intent.hasExtra("SEG_REMAIN_DIS")) st.segRemainDisM = intent.getIntExtra("SEG_REMAIN_DIS", st.segRemainDisM);
            if (intent.hasExtra("ROUTE_REMAIN_DIS")) st.routeRemainDisM = intent.getIntExtra("ROUTE_REMAIN_DIS", st.routeRemainDisM);
            if (intent.hasExtra("ROUTE_REMAIN_TIME")) st.routeRemainTimeS = intent.getIntExtra("ROUTE_REMAIN_TIME", st.routeRemainTimeS);
            if (intent.hasExtra("CUR_SPEED")) st.curSpeedKmh = intent.getIntExtra("CUR_SPEED", st.curSpeedKmh);
            if (intent.hasExtra("LIMITED_SPEED")) st.limitedSpeedKmh = intent.getIntExtra("LIMITED_SPEED", st.limitedSpeedKmh);
            if (intent.hasExtra("CAMERA_DIST")) st.cameraDistM = intent.getIntExtra("CAMERA_DIST", st.cameraDistM);
            if (intent.hasExtra("CAMERA_SPEED")) st.cameraSpeedKmh = intent.getIntExtra("CAMERA_SPEED", st.cameraSpeedKmh);
            if (intent.hasExtra("ETA_TEXT")) {
                st.etaText = nonNull(intent.getStringExtra("ETA_TEXT"));
            }
            if (safeTrim(st.etaText).length() == 0 && (st.routeRemainDisM > 0 || st.routeRemainTimeS > 0)) {
                st.etaText = formatRemainSummary(st.routeRemainDisM, st.routeRemainTimeS);
            }
            if (intent.hasExtra("ROUNG_ABOUT_NUM")) {
                // Intentional: AutoNavi Standard Broadcast spells roundabout exit count as ROUNG_ABOUT_NUM.
                st.roundaboutNum = intent.getIntExtra("ROUNG_ABOUT_NUM", st.roundaboutNum);
            }
            if (intent.hasExtra("DRIVE_WAYS")) {
                String lanes = readLaneExtra(intent, "DRIVE_WAYS");
                if (lanes.length() > 0) st.laneInfo = lanes;
            } else if (intent.hasExtra("LANE_INFO")) {
                String lanes = readLaneExtra(intent, "LANE_INFO");
                if (lanes.length() > 0) st.laneInfo = lanes;
            }
            int iconVal = st.icon;
            if (intent.hasExtra("ICON")) {
                int ic = intent.getIntExtra("ICON", -1);
                if (ic > 0) {
                    iconVal = ic;
                } else if (intent.hasExtra("NEW_ICON")) {
                    int nic = intent.getIntExtra("NEW_ICON", -1);
                    if (nic > 0) iconVal = nic;
                }
            } else if (intent.hasExtra("NEW_ICON")) {
                int nic = intent.getIntExtra("NEW_ICON", -1);
                if (nic > 0) iconVal = nic;
            } else if (intent.hasExtra("ICON_TYPE")) {
                int it = intent.getIntExtra("ICON_TYPE", -1);
                if (it > 0) iconVal = it;
            }
            st.icon = iconVal;
            st.maneuverArrow = mapAutoNaviIconToArrow(st.icon);
            if (st.maneuverArrow.length() == 0) st.maneuverArrow = "↑";
            st.navigating = true;
        } else if (keyType == KEY_TYPE_LANE_INFO) {
            String raw = readLaneExtra(intent, "EXTRA_DRIVE_WAY");
            if (raw.length() == 0) raw = readLaneExtra(intent, "DRIVE_WAYS");
            if (raw.length() == 0) raw = readLaneExtra(intent, "LANE_INFO");
            if (raw.length() > 0) {
                st.laneInfo = raw;
                st.navigating = true;
            } else {
                return null;
            }
        } else if (keyType == KEY_TYPE_CUR_ROAD) {
            String road = "";
            if (intent.hasExtra("curRoadName")) road = safeTrim(intent.getStringExtra("curRoadName"));
            else if (intent.hasExtra("CUR_ROAD_NAME")) road = safeTrim(intent.getStringExtra("CUR_ROAD_NAME"));
            else if (intent.hasExtra("EXTRA_CUR_ROAD_NAME")) road = safeTrim(intent.getStringExtra("EXTRA_CUR_ROAD_NAME"));
            if (road.length() == 0) return null;
            lastKnownCurRoad = road;
            lastKnownCurRoadAtMs = st.updatedAtMs;
            if (prev == null || !prev.navigating) return null;
            st.curRoadName = road;
            return st;
        } else if (keyType == KEY_TYPE_TRAFFIC_LIGHT) {
            int sec = intent.getIntExtra("EXTRA_WAIT_TIME",
                    intent.getIntExtra("TRAFFIC_LIGHT_COUNTDOWN", -1));
            if (sec > 0) {
                String base = formatRemainSummary(st.routeRemainDisM, st.routeRemainTimeS);
                st.etaText = base.length() > 0 ? ("红绿灯 " + sec + "s · " + base) : ("红绿灯 " + sec + "s");
                st.navigating = true;
            } else {
                return null;
            }
        } else {
            int state = intent.hasExtra("EXTRA_STATE")
                    ? intent.getIntExtra("EXTRA_STATE", -1)
                    : intent.getIntExtra("TYPE", -1);
            st.navState = state;
            Boolean nextNav = resolveStateChangeNavigating(state);
            if (nextNav == null) return null;
            st.navigating = nextNav.booleanValue();
            if (st.navigating && st.maneuverArrow.length() == 0) st.maneuverArrow = "↑";
            return st;
        }
        return st;
    }

    /**
     * Pure JVM-testable AutoNavi EXTRA_STATE interpreter for KEY_TYPE 10019.
     * Returns TRUE on nav start (8/10), FALSE on nav end/exit (3/9/12/24/39),
     * and null for non-terminal states like 2 (background) or 4 (route calc) so HUD stays intact.
     */
    public static Boolean resolveStateChangeNavigating(int state) {
        if (state == 8 || state == 10) return Boolean.TRUE;
        if (state == 3 || state == 9 || state == 12 || state == 24 || state == 39) return Boolean.FALSE;
        return null;
    }

    private static String readLaneExtra(Intent intent, String key) {
        String s = intent.getStringExtra(key);
        if (s != null && s.trim().length() > 0) return s.trim();
        int[] arr = intent.getIntArrayExtra(key);
        if (arr != null && arr.length > 0) {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < arr.length; i++) {
                if (i > 0) sb.append(',');
                sb.append(arr[i]);
            }
            return sb.toString();
        }
        return "";
    }

    // ── Optional Amap Web Service POI & charging-station search ──

    /**
     * Searches Chinese POIs / charging stations using optional {@code amap_key} in {@code launcher}
     * SharedPreferences. Returned GCJ-02 coordinates are converted back to WGS-84.
     * Never throws; returns an empty list on missing key or network error.
     */
    public static List<Nav.Place> searchPlaces(Context ctx, String query,
                                               double wgsLat, double wgsLon, int limit) {
        List<Nav.Place> empty = new ArrayList<Nav.Place>();
        if (ctx == null) return empty;
        String kw = safeTrim(query);
        if (kw.length() == 0) return empty;
        String key;
        try {
            SharedPreferences p = ctx.getSharedPreferences("launcher", 0);
            key = safeTrim(p.getString("amap_key", ""));
        } catch (Throwable ignored) {
            return empty;
        }
        if (key.length() == 0) return empty;
        int lim = limit <= 0 ? 10 : (limit > 25 ? 25 : limit);
        try {
            Net.init(ctx);
            boolean hasFix = !Double.isNaN(wgsLat) && !Double.isNaN(wgsLon)
                    && !(Math.abs(wgsLat) < 1e-4 && Math.abs(wgsLon) < 1e-4);
            String url;
            if (hasFix && isNearbyQuery(kw)) {
                double[] gcj = ChinaGeo.wgs84ToGcj02(wgsLat, wgsLon);
                url = "https://restapi.amap.com/v3/place/around?key=" + enc(key)
                    + "&location=" + String.format(Locale.US, "%.6f,%.6f", gcj[1], gcj[0])
                    + "&radius=15000&keywords=" + enc(kw)
                    + "&offset=" + lim + "&page=1&extensions=base&output=JSON";
            } else {
                StringBuilder sb = new StringBuilder();
                sb.append("https://restapi.amap.com/v3/place/text?key=").append(enc(key));
                sb.append("&keywords=").append(enc(kw));
                if (hasFix) {
                    double[] gcj = ChinaGeo.wgs84ToGcj02(wgsLat, wgsLon);
                    sb.append("&location=").append(String.format(Locale.US, "%.6f,%.6f", gcj[1], gcj[0]));
                }
                sb.append("&offset=").append(lim).append("&page=1&extensions=base&output=JSON");
                url = sb.toString();
            }
            byte[] data = Net.get(url, 10000);
            return parseAmapPoiJson(new String(data, "UTF-8"), lim);
        } catch (Throwable ignored) {
            return empty;
        }
    }

    /**
     * Parses an Amap v3 /place/text or /place/around response JSON, converting GCJ-02 to WGS-84.
     */
    public static List<Nav.Place> parseAmapPoiJson(String json, int limit) {
        List<Nav.Place> out = new ArrayList<Nav.Place>();
        if (json == null || json.length() == 0) return out;
        int lim = limit <= 0 ? 10 : limit;
        try {
            JSONObject root = new JSONObject(json);
            if (!"1".equals(root.optString("status", ""))) return out;
            JSONArray pois = root.optJSONArray("pois");
            if (pois == null) return out;
            for (int i = 0; i < pois.length() && out.size() < lim; i++) {
                JSONObject o = pois.optJSONObject(i);
                if (o == null) continue;
                String loc = safeTrim(o.optString("location", ""));
                int comma = loc.indexOf(',');
                if (comma <= 0 || comma >= loc.length() - 1) continue;
                double gcjLon, gcjLat;
                try {
                    gcjLon = Double.parseDouble(loc.substring(0, comma).trim());
                    gcjLat = Double.parseDouble(loc.substring(comma + 1).trim());
                } catch (NumberFormatException ignored) {
                    continue;
                }
                double[] wgs = ChinaGeo.gcj02ToWgs84(gcjLat, gcjLon);
                Nav.Place p = new Nav.Place();
                p.name = safeTrim(o.optString("name", ""));
                if (p.name.length() == 0) continue;
                String addr = optText(o, "address");
                String area = (optText(o, "cityname") + optText(o, "adname")).trim();
                p.sub = addr.length() > 0 ? addr : area;
                p.lat = wgs[0];
                p.lon = wgs[1];
                p.offline = false;
                out.add(p);
            }
        } catch (Throwable ignored) { }
        return out;
    }

    // ── Helpers ──

    private static boolean launchUriWithFallback(Context ctx, String preferredPkg,
                                                 String bydUri, String autoUri,
                                                 String mobileUri, String baiduUri) {
        if (preferredPkg != null) {
            if (preferredPkg.startsWith("com.byd.")) {
                if (startView(ctx, preferredPkg, bydUri)) return true;
                if (startView(ctx, preferredPkg, autoUri)) return true;
            } else if ("com.autonavi.amapauto".equals(preferredPkg)) {
                if (startView(ctx, preferredPkg, autoUri)) return true;
            } else if ("com.autonavi.minimap".equals(preferredPkg)) {
                if (startView(ctx, preferredPkg, mobileUri)) return true;
            } else if (preferredPkg.startsWith("com.baidu.")) {
                if (startView(ctx, preferredPkg, baiduUri)) return true;
            }
        }
        String[] uris = {bydUri, autoUri, mobileUri, baiduUri};
        for (int i = 0; i < uris.length; i++) {
            if (startView(ctx, null, uris[i])) return true;
        }
        return false;
    }

    private static boolean startView(Context ctx, String pkg, String uriStr) {
        try {
            Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(uriStr));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            if (pkg != null && pkg.length() > 0) i.setPackage(pkg);
            ctx.startActivity(i);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean isInstalled(Context ctx, String pkg) {
        try {
            PackageManager pm = ctx.getPackageManager();
            if (pm == null) return false;
            pm.getPackageInfo(pkg, 0);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static String normalizeScheme(String scheme) {
        String s = safeTrim(scheme).toLowerCase(Locale.US);
        if (s.equals("byd") || s.equals("bydautomap") || s.startsWith("com.byd.")) return SCHEME_BYD;
        if (s.equals("amapauto") || s.equals("androidauto") || s.equals("com.autonavi.amapauto")) return SCHEME_AMAP_AUTO;
        if (s.equals("baidu") || s.equals("baidumap") || s.startsWith("com.baidu.")) return SCHEME_BAIDU;
        return SCHEME_AMAP_MOBILE;
    }

    private static boolean isNearbyQuery(String kw) {
        return kw.contains("充电") || kw.contains("快充") || kw.contains("超充")
            || kw.contains("加油") || kw.contains("停车") || kw.contains("附近")
            || kw.contains("洗车") || kw.contains("卫生间") || kw.contains("服务区");
    }

    private static String optText(JSONObject o, String key) {
        Object v = o.opt(key);
        if (v == null || v instanceof JSONArray || JSONObject.NULL.equals(v)) return "";
        return String.valueOf(v).trim();
    }

    private static String enc(String s) {
        try {
            return URLEncoder.encode(s == null ? "" : s, "UTF-8").replace("+", "%20");
        } catch (Throwable ignored) {
            return s == null ? "" : s;
        }
    }

    private static String safeTrim(String s) {
        return s == null ? "" : s.trim();
    }

    private static String nonNull(String s) {
        return s == null ? "" : s;
    }
}
