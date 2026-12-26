package com.stradaos.launcher;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.net.URLEncoder;
import java.util.Locale;

/**
 * China GB 3095-2012 / HJ 633-2012 AQI calculator, BYD cabin air recommendation,
 * QWeather / Open-Meteo air-quality fetcher, and optional Amap reverse geocoder.
 */
public final class ChinaWeatherAir {
    // Official HJ 633-2012 24-hour concentration breakpoints (ug/m3) and matching IAQI values.
    private static final double[] PM25_BP = {0, 35, 75, 115, 150, 250, 350, 500};
    private static final double[] PM10_BP = {0, 50, 150, 250, 350, 420, 500, 600};
    private static final double[] IAQI_BP = {0, 50, 100, 150, 200, 300, 400, 500};

    public static final class AirQuality {
        public int pm25;
        public int pm10;
        public int aqi;
        public String label;
        public String source;
        public long fetchedAt;
    }

    private ChinaWeatherAir() { }

    // ── Pure GB 3095-2012 / HJ 633-2012 AQI calculations ──

    public static int calcIaqiPm25(double pm25) {
        return calcIaqi(pm25, PM25_BP);
    }

    public static int calcIaqiPm10(double pm10) {
        return calcIaqi(pm10, PM10_BP);
    }

    public static int calcChinaAqi(double pm25, double pm10) {
        int aqi = Math.max(calcIaqiPm25(pm25), calcIaqiPm10(pm10));
        if (aqi < 0) return 0;
        return aqi > 500 ? 500 : aqi;
    }

    public static String aqiGradeLabel(int aqi) {
        if (aqi <= 50) return "优";
        if (aqi <= 100) return "良";
        if (aqi <= 150) return "轻度污染";
        if (aqi <= 200) return "中度污染";
        if (aqi <= 300) return "重度污染";
        return "严重污染";
    }

    /**
     * Practical Chinese recommendation combining BYD Han DM-i cabin PM2.5 and outdoor PM2.5.
     * Pass negative values when a sensor reading is unavailable.
     */
    public static String cabinAirAdvice(int cabinPm25, int outdoorPm25) {
        if (cabinPm25 < 0 && outdoorPm25 < 0) {
            return "暂无 PM2.5 数据，建议保持空调自动模式。";
        }
        if (outdoorPm25 >= 150) {
            return "车外重度污染，建议关闭车窗，开启内循环+绿净负离子净化。";
        }
        if (outdoorPm25 >= 75) {
            return "车外空气较差，建议关闭车窗，开启内循环+绿净负离子净化。";
        }
        if (cabinPm25 >= 75 && outdoorPm25 >= 0 && outdoorPm25 < 35) {
            return "车外空气优良且车内 PM2.5 偏高，可开窗通风或切换外循环快速换气。";
        }
        if (cabinPm25 >= 35 && outdoorPm25 >= 0 && outdoorPm25 + 10 < cabinPm25) {
            return "车外空气优于车内，建议短时开窗通风或切换外循环。";
        }
        if (cabinPm25 >= 50) {
            return "车内 PM2.5 偏高，建议开启内循环+绿净负离子净化。";
        }
        if (outdoorPm25 >= 35) {
            return "室外空气良好，建议自动循环，敏感人群可开启绿净负离子。";
        }
        return "车内外空气优良，可开窗通风或使用外循环保持空气清新。";
    }

    // ── Network fetchers (synchronous; call off main thread) ──

    /**
     * Fetches outdoor air quality using optional {@code qweather_key} in {@code launcher}
     * SharedPreferences, falling back to keyless Open-Meteo air-quality API.
     * Never throws; returns null on failure.
     */
    public static AirQuality fetchAirQuality(Context ctx, double wgsLat, double wgsLon) {
        if (!validCoords(wgsLat, wgsLon)) return null;
        if (ctx != null) {
            try { Net.init(ctx); } catch (Throwable ignored) { }
        }
        String qKey = "";
        if (ctx != null) {
            try {
                SharedPreferences p = ctx.getSharedPreferences("launcher", 0);
                qKey = safeTrim(p.getString("qweather_key", ""));
            } catch (Throwable ignored) { }
        }
        if (qKey.length() > 0) {
            try {
                String url = String.format(Locale.US,
                        "https://devapi.qweather.com/v7/air/now?location=%.2f,%.2f&key=%s",
                        wgsLon, wgsLat, enc(qKey));
                AirQuality q = parseQWeatherAirJson(new String(Net.get(url, 8000), "UTF-8"));
                if (q != null) return q;
            } catch (Throwable ignored) { }
        }
        try {
            String url = String.format(Locale.US,
                    "https://air-quality-api.open-meteo.com/v1/air-quality?latitude=%.4f&longitude=%.4f&current=pm2_5,pm10",
                    wgsLat, wgsLon);
            return parseOpenMeteoAirJson(new String(Net.get(url, 8000), "UTF-8"));
        } catch (Throwable ignored) {
            return null;
        }
    }

    /**
     * Reverse-geocodes WGS-84 coordinates into a Chinese city/district label using optional
     * {@code amap_key} in {@code launcher} SharedPreferences (WGS-84 converted to GCJ-02).
     * Never throws; returns null when key is missing, outside China, or request fails.
     */
    public static String reverseGeocodeCity(Context ctx, double wgsLat, double wgsLon) {
        if (ctx == null || !validCoords(wgsLat, wgsLon)) return null;
        if (!ChinaGeo.inChinaMainland(wgsLat, wgsLon)) return null;
        String key;
        try {
            SharedPreferences p = ctx.getSharedPreferences("launcher", 0);
            key = safeTrim(p.getString("amap_key", ""));
        } catch (Throwable ignored) {
            return null;
        }
        if (key.length() == 0) return null;
        try {
            Net.init(ctx);
            double[] gcj = ChinaGeo.wgs84ToGcj02(wgsLat, wgsLon);
            String url = String.format(Locale.US,
                    "https://restapi.amap.com/v3/geocode/regeo?key=%s&location=%.6f,%.6f&extensions=base&output=JSON",
                    enc(key), gcj[1], gcj[0]);
            return parseAmapRegeoJson(new String(Net.get(url, 8000), "UTF-8"));
        } catch (Throwable ignored) {
            return null;
        }
    }

    // ── Pure JSON parsers (unit-testable) ──

    public static AirQuality parseQWeatherAirJson(String json) {
        if (json == null || json.length() == 0) return null;
        try {
            JSONObject root = new JSONObject(json);
            if (!"200".equals(root.optString("code", ""))) return null;
            JSONObject now = root.optJSONObject("now");
            if (now == null) return null;
            double pm25 = parseDouble(now.optString("pm2p5", ""), -1);
            double pm10 = parseDouble(now.optString("pm10", ""), -1);
            int aqi = (int) Math.round(parseDouble(now.optString("aqi", ""), -1));
            if (pm25 < 0 && pm10 < 0 && aqi < 0) return null;
            AirQuality q = new AirQuality();
            q.pm25 = pm25 >= 0 ? (int) Math.round(pm25) : -1;
            q.pm10 = pm10 >= 0 ? (int) Math.round(pm10) : -1;
            q.aqi = aqi >= 0 ? Math.min(500, aqi) : calcChinaAqi(Math.max(0, pm25), Math.max(0, pm10));
            String cat = safeTrim(now.optString("category", ""));
            q.label = cat.length() > 0 ? cat : aqiGradeLabel(q.aqi);
            q.source = "qweather";
            q.fetchedAt = System.currentTimeMillis();
            return q;
        } catch (Throwable ignored) {
            return null;
        }
    }

    public static AirQuality parseOpenMeteoAirJson(String json) {
        if (json == null || json.length() == 0) return null;
        try {
            JSONObject root = new JSONObject(json);
            JSONObject cur = root.optJSONObject("current");
            if (cur == null) return null;
            double pm25 = cur.optDouble("pm2_5", Double.NaN);
            double pm10 = cur.optDouble("pm10", Double.NaN);
            if (Double.isNaN(pm25) && Double.isNaN(pm10)) return null;
            double v25 = Double.isNaN(pm25) ? 0.0 : Math.max(0.0, pm25);
            double v10 = Double.isNaN(pm10) ? 0.0 : Math.max(0.0, pm10);
            AirQuality q = new AirQuality();
            q.pm25 = Double.isNaN(pm25) ? -1 : (int) Math.round(v25);
            q.pm10 = Double.isNaN(pm10) ? -1 : (int) Math.round(v10);
            q.aqi = calcChinaAqi(v25, v10);
            q.label = aqiGradeLabel(q.aqi);
            q.source = "open-meteo";
            q.fetchedAt = System.currentTimeMillis();
            return q;
        } catch (Throwable ignored) {
            return null;
        }
    }

    public static String parseAmapRegeoJson(String json) {
        if (json == null || json.length() == 0) return null;
        try {
            JSONObject root = new JSONObject(json);
            if (!"1".equals(root.optString("status", ""))) return null;
            JSONObject regeo = root.optJSONObject("regeocode");
            if (regeo == null) return null;
            JSONObject ac = regeo.optJSONObject("addressComponent");
            if (ac == null) return null;
            // Amap returns an empty JSON array [] for "city" in direct-controlled municipalities.
            String city = optText(ac, "city");
            String province = optText(ac, "province");
            String district = optText(ac, "district");
            String base = city.length() > 0 ? city : province;
            String out = (base + district).trim();
            return out.length() > 0 ? out : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    // ── Helpers ──

    private static int calcIaqi(double conc, double[] bp) {
        if (Double.isNaN(conc) || Double.isInfinite(conc) || conc <= 0.0) return 0;
        int last = bp.length - 1;
        if (conc >= bp[last]) return 500;
        for (int i = 0; i < last; i++) {
            double bpLo = bp[i];
            double bpHi = bp[i + 1];
            if (conc <= bpHi) {
                double iLo = IAQI_BP[i];
                double iHi = IAQI_BP[i + 1];
                double val = (iHi - iLo) / (bpHi - bpLo) * (conc - bpLo) + iLo;
                return (int) Math.ceil(val - 1e-9);
            }
        }
        return 500;
    }

    private static boolean validCoords(double lat, double lon) {
        return !Double.isNaN(lat) && !Double.isInfinite(lat)
            && !Double.isNaN(lon) && !Double.isInfinite(lon)
            && lat >= -90.0 && lat <= 90.0 && lon >= -180.0 && lon <= 180.0;
    }

    private static double parseDouble(String s, double def) {
        try {
            if (s == null || s.trim().length() == 0) return def;
            return Double.parseDouble(s.trim());
        } catch (Throwable ignored) {
            return def;
        }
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
}
