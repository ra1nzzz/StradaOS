package com.stradaos.launcher;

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
        "com.autonavi.minimap",
        "com.baidu.naviauto",
        "com.baidu.BaiduMap",
        "com.tencent.wecarnavi",
        "com.huawei.maps.app"
    };

    public static final String SCHEME_BYD = "bydautomap";
    public static final String SCHEME_AMAP_AUTO = "androidauto";
    public static final String SCHEME_AMAP_MOBILE = "amapuri";
    public static final String SCHEME_BAIDU = "baidumap";

    public static final String ACTION_AMAP_RECV = "AUTONAVI_STANDARD_BROADCAST_RECV";
    public static final String ACTION_AMAP_SEND = "AUTONAVI_STANDARD_BROADCAST_SEND";

    public static final int KEY_TYPE_GUIDE_INFO = 10001;
    public static final int KEY_TYPE_STATE_CHANGE = 10019;
    public static final int KEY_TYPE_EXIT_NAVI = 10021;
    public static final int KEY_TYPE_TRAFFIC_TOGGLE = 10034;
    public static final int KEY_TYPE_KEYWORD_SEARCH = 10036;
    public static final int KEY_TYPE_COORD_NAVI = 10038;
    public static final int KEY_TYPE_SPECIAL_DEST = 10040;

    private static final int RECEIVER_EXPORTED_FLAG = 2; // Context.RECEIVER_EXPORTED (API 33+)
    private static final String SOURCE_APP = "StradaOS";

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

    // ── Live Amap Auto HUD broadcast receiver ──

    public static synchronized void registerHudReceiver(Context ctx, final HudListener listener) {
        if (ctx == null) return;
        unregisterHudReceiver(ctx);
        hudListener = listener;
        BroadcastReceiver rx = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                if (intent == null || !ACTION_AMAP_SEND.equals(intent.getAction())) return;
                HudState st = parseHudIntent(intent);
                if (st == null) return;
                lastHud = st;
                HudListener l = hudListener;
                if (l != null) l.onHudUpdate(st);
            }
        };
        IntentFilter filter = new IntentFilter(ACTION_AMAP_SEND);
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
     * Parses KEY_TYPE 10001 (guide info) or 10019 (navigation state change) from an Amap Auto broadcast.
     */
    public static HudState parseHudIntent(Intent intent) {
        if (intent == null) return null;
        int keyType = intent.getIntExtra("KEY_TYPE", -1);
        if (keyType != KEY_TYPE_GUIDE_INFO && keyType != KEY_TYPE_STATE_CHANGE) return null;
        HudState prev = lastHud;
        HudState st = prev != null ? prev.copy() : new HudState();
        st.updatedAtMs = System.currentTimeMillis();
        if (keyType == KEY_TYPE_GUIDE_INFO) {
            if (intent.hasExtra("CUR_ROAD_NAME")) st.curRoadName = nonNull(intent.getStringExtra("CUR_ROAD_NAME"));
            if (intent.hasExtra("NEXT_ROAD_NAME")) st.nextRoadName = nonNull(intent.getStringExtra("NEXT_ROAD_NAME"));
            if (intent.hasExtra("SEG_REMAIN_DIS")) st.segRemainDisM = intent.getIntExtra("SEG_REMAIN_DIS", st.segRemainDisM);
            if (intent.hasExtra("ROUTE_REMAIN_DIS")) st.routeRemainDisM = intent.getIntExtra("ROUTE_REMAIN_DIS", st.routeRemainDisM);
            if (intent.hasExtra("ROUTE_REMAIN_TIME")) st.routeRemainTimeS = intent.getIntExtra("ROUTE_REMAIN_TIME", st.routeRemainTimeS);
            if (intent.hasExtra("CUR_SPEED")) st.curSpeedKmh = intent.getIntExtra("CUR_SPEED", st.curSpeedKmh);
            if (intent.hasExtra("LIMITED_SPEED")) st.limitedSpeedKmh = intent.getIntExtra("LIMITED_SPEED", st.limitedSpeedKmh);
            if (intent.hasExtra("CAMERA_DIST")) st.cameraDistM = intent.getIntExtra("CAMERA_DIST", st.cameraDistM);
            if (intent.hasExtra("CAMERA_SPEED")) st.cameraSpeedKmh = intent.getIntExtra("CAMERA_SPEED", st.cameraSpeedKmh);
            if (intent.hasExtra("ETA_TEXT")) st.etaText = nonNull(intent.getStringExtra("ETA_TEXT"));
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
            }
            st.icon = iconVal;
            st.maneuverArrow = mapAutoNaviIconToArrow(st.icon);
            st.navigating = true;
        } else {
            int state = intent.hasExtra("EXTRA_STATE")
                    ? intent.getIntExtra("EXTRA_STATE", -1)
                    : intent.getIntExtra("TYPE", -1);
            st.navState = state;
            if (state == 8 || state == 10) st.navigating = true;
            else if (state == 9 || state == 12 || state == 4) st.navigating = false;
        }
        return st;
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
