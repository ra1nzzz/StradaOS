package com.stradaos.launcher;

import java.util.Locale;

/**
 * China mainland coordinate conversions (WGS-84 / GCJ-02 / BD-09) and tile-provider detection.
 * Pure Java with zero Android dependencies so JVM unit tests run directly.
 */
public final class ChinaGeo {
    private static final double PI = Math.PI;
    private static final double X_PI = Math.PI * 3000.0 / 180.0;
    private static final double A = 6378245.0; // Krasovsky 1940 semi-major axis (m)
    private static final double EE = 0.00669342162296594323; // eccentricity squared

    private static final String[] GCJ02_DOMAINS = {
        "autonavi.com",
        "amap.com",
        "gtimg.com",
        "qq.com"
    };

    private ChinaGeo() { }

    /**
     * Returns true when coordinates lie within the standard China GCJ-02 bounding box.
     */
    public static boolean inChinaMainland(double lat, double lon) {
        if (!isFinite(lat) || !isFinite(lon)) return false;
        return lon >= 72.004 && lon <= 137.8347 && lat >= 0.8293 && lat <= 55.8271;
    }

    /**
     * Converts WGS-84 {lat, lon} to GCJ-02 {gcjLat, gcjLon}.
     * Coordinates outside China are returned unchanged.
     */
    public static double[] wgs84ToGcj02(double lat, double lon) {
        if (!inChinaMainland(lat, lon)) return new double[]{lat, lon};
        double[] d = delta(lat, lon);
        return new double[]{lat + d[0], lon + d[1]};
    }

    /**
     * Converts GCJ-02 {lat, lon} back to WGS-84 {wgsLat, wgsLon} using fixed-point refinement.
     * Round-trip error is typically well below 1e-8 degrees (< 0.01 m).
     * Coordinates outside China are returned unchanged.
     */
    public static double[] gcj02ToWgs84(double lat, double lon) {
        if (!inChinaMainland(lat, lon)) return new double[]{lat, lon};
        double[] d = delta(lat, lon);
        double wLat = lat - d[0];
        double wLon = lon - d[1];
        for (int i = 0; i < 10; i++) {
            if (!inChinaMainland(wLat, wLon)) break;
            double[] est = wgs84ToGcj02(wLat, wLon);
            double errLat = est[0] - lat;
            double errLon = est[1] - lon;
            wLat -= errLat;
            wLon -= errLon;
            if (Math.abs(errLat) < 1e-9 && Math.abs(errLon) < 1e-9) break;
        }
        return new double[]{wLat, wLon};
    }

    /**
     * Converts GCJ-02 {lat, lon} to Baidu BD-09 {bdLat, bdLon}.
     */
    public static double[] gcj02ToBd09(double lat, double lon) {
        if (!isFinite(lat) || !isFinite(lon)) return new double[]{lat, lon};
        double z = Math.sqrt(lon * lon + lat * lat) + 0.00002 * Math.sin(lat * X_PI);
        double theta = Math.atan2(lat, lon) + 0.000003 * Math.cos(lon * X_PI);
        double bdLon = z * Math.cos(theta) + 0.0065;
        double bdLat = z * Math.sin(theta) + 0.006;
        return new double[]{bdLat, bdLon};
    }

    /**
     * Converts Baidu BD-09 {lat, lon} to GCJ-02 {gcjLat, gcjLon}.
     */
    public static double[] bd09ToGcj02(double lat, double lon) {
        if (!isFinite(lat) || !isFinite(lon)) return new double[]{lat, lon};
        double x = lon - 0.0065;
        double y = lat - 0.006;
        double z = Math.sqrt(x * x + y * y) - 0.00002 * Math.sin(y * X_PI);
        double theta = Math.atan2(y, x) - 0.000003 * Math.cos(x * X_PI);
        double gcjLon = z * Math.cos(theta);
        double gcjLat = z * Math.sin(theta);
        return new double[]{gcjLat, gcjLon};
    }

    /**
     * Converts WGS-84 {lat, lon} to Baidu BD-09 {bdLat, bdLon}.
     * Coordinates outside China are returned unchanged.
     */
    public static double[] wgs84ToBd09(double lat, double lon) {
        if (!inChinaMainland(lat, lon)) return new double[]{lat, lon};
        double[] gcj = wgs84ToGcj02(lat, lon);
        return gcj02ToBd09(gcj[0], gcj[1]);
    }

    /**
     * Converts Baidu BD-09 {lat, lon} to WGS-84 {wgsLat, wgsLon}.
     * Coordinates outside China are returned unchanged.
     */
    public static double[] bd09ToWgs84(double lat, double lon) {
        if (!inChinaMainland(lat, lon)) return new double[]{lat, lon};
        double[] gcj = bd09ToGcj02(lat, lon);
        return gcj02ToWgs84(gcj[0], gcj[1]);
    }

    /**
     * Converts an interleaved WGS-84 polyline {lat0, lon0, lat1, lon1, ...} into GCJ-02.
     */
    public static double[] convertPolylineToGcj02(double[] wgsPts) {
        if (wgsPts == null) return null;
        double[] out = new double[wgsPts.length];
        int i = 0;
        for (; i + 1 < wgsPts.length; i += 2) {
            double[] p = wgs84ToGcj02(wgsPts[i], wgsPts[i + 1]);
            out[i] = p[0];
            out[i + 1] = p[1];
        }
        if (i < wgsPts.length) out[i] = wgsPts[i];
        return out;
    }

    /**
     * Returns true if the tile URL template belongs to a known GCJ-02 Chinese map provider.
     * Parses the host manually because tile templates often contain {x}/{y}/{z} placeholders
     * that cause java.net.URI parsing to fail.
     */
    public static boolean isGcj02Provider(String tileUrl) {
        if (tileUrl == null) return false;
        String s = tileUrl.trim().toLowerCase(Locale.US);
        if (s.length() == 0) return false;
        int schemeEnd = s.indexOf("://");
        int hostStart = schemeEnd >= 0 ? schemeEnd + 3 : 0;
        int hostEnd = s.length();
        for (int i = hostStart; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch == '/' || ch == '?' || ch == '#' || ch == ':') {
                hostEnd = i;
                break;
            }
        }
        String host = s.substring(hostStart, hostEnd);
        int at = host.lastIndexOf('@');
        if (at >= 0) host = host.substring(at + 1);
        for (int i = 0; i < GCJ02_DOMAINS.length; i++) {
            String d = GCJ02_DOMAINS[i];
            if (host.equals(d) || host.endsWith("." + d)) return true;
        }
        return false;
    }

    private static double[] delta(double lat, double lon) {
        double dLat = transformLat(lon - 105.0, lat - 35.0);
        double dLon = transformLon(lon - 105.0, lat - 35.0);
        double radLat = lat / 180.0 * PI;
        double magic = Math.sin(radLat);
        magic = 1.0 - EE * magic * magic;
        double sqrtMagic = Math.sqrt(magic);
        dLat = (dLat * 180.0) / ((A * (1.0 - EE)) / (magic * sqrtMagic) * PI);
        dLon = (dLon * 180.0) / (A / sqrtMagic * Math.cos(radLat) * PI);
        return new double[]{dLat, dLon};
    }

    private static double transformLat(double x, double y) {
        double ret = -100.0 + 2.0 * x + 3.0 * y + 0.2 * y * y + 0.1 * x * y + 0.2 * Math.sqrt(Math.abs(x));
        ret += (20.0 * Math.sin(6.0 * x * PI) + 20.0 * Math.sin(2.0 * x * PI)) * 2.0 / 3.0;
        ret += (20.0 * Math.sin(y * PI) + 40.0 * Math.sin(y / 3.0 * PI)) * 2.0 / 3.0;
        ret += (160.0 * Math.sin(y / 12.0 * PI) + 320.0 * Math.sin(y * PI / 30.0)) * 2.0 / 3.0;
        return ret;
    }

    private static double transformLon(double x, double y) {
        double ret = 300.0 + x + 2.0 * y + 0.1 * x * x + 0.1 * x * y + 0.1 * Math.sqrt(Math.abs(x));
        ret += (20.0 * Math.sin(6.0 * x * PI) + 20.0 * Math.sin(2.0 * x * PI)) * 2.0 / 3.0;
        ret += (20.0 * Math.sin(x * PI) + 40.0 * Math.sin(x / 3.0 * PI)) * 2.0 / 3.0;
        ret += (150.0 * Math.sin(x / 12.0 * PI) + 300.0 * Math.sin(x / 30.0 * PI)) * 2.0 / 3.0;
        return ret;
    }

    private static boolean isFinite(double v) {
        return !Double.isNaN(v) && !Double.isInfinite(v);
    }
}
