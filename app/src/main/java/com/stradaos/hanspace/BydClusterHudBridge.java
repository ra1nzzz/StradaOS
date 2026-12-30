package com.stradaos.hanspace;

import android.app.ActivityOptions;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.hardware.display.DisplayManager;
import android.os.Build;
import android.view.Display;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Clean-room BYD W-HUD (DEV=1007) windshield navigation bridge and instrument cluster
 * display picker / app projection helper for 2022 BYD Han DM-i (DiLink 4.0).
 *
 * Uses documented public BYD instrument FIDs over {@link BydAutoServiceClient} (Shizuku UID 2000).
 * Strict Java 8 / minSdk 16 compatible.
 */
public final class BydClusterHudBridge {

    public static final String PREF_HUD_SYNC = "byd_whud_sync_enabled";

    // Verified Instrument NAV FIDs on DEV=1007
    public static final int DEV_INSTRUMENT = 1007;
    public static final int FID_TURN_KIND = 1139806224;
    public static final int FID_GUIDE_ROAD_AHEAD = 1139806256;
    public static final int FID_TURN_DIST_M = 1139806232;
    public static final int FID_NEXT_PATHNAME = 1140461576; // UTF-16LE bytes without BOM
    public static final int FID_REST_MILEAGE_M = 1139810344;
    public static final int FID_REST_HOURS = 1139810320;
    public static final int FID_REST_MINUTES = 1139810328;

    public static final int TURN_NONE = 0;
    public static final int TURN_STRAIGHT = 9;
    public static final int TURN_LEFT = 7;
    public static final int TURN_RIGHT = 8;
    public static final int TURN_UTURN = 5;

    public static final class DisplayCandidate {
        public final int displayId;
        public final String name;
        public final int ownerUid;
        public final boolean isPrivate;
        public DisplayCandidate(int displayId, String name, int ownerUid, boolean isPrivate) {
            this.displayId = displayId;
            this.name = name != null ? name : "";
            this.ownerUid = ownerUid;
            this.isPrivate = isPrivate;
        }
    }

    private static final int FIRST_APP_UID = 10000;
    private static String lastHudSignature = "";

    private BydClusterHudBridge() { }

    public static boolean isHudSyncEnabled(Context c) {
        if (c == null) return false;
        return c.getSharedPreferences("launcher", Context.MODE_PRIVATE).getBoolean(PREF_HUD_SYNC, false);
    }

    public static void setHudSyncEnabled(Context c, boolean enabled) {
        if (c == null) return;
        c.getSharedPreferences("launcher", Context.MODE_PRIVATE).edit().putBoolean(PREF_HUD_SYNC, enabled).apply();
    }

    /** Toggles the vehicle's factory HUD master switch (DEV=1023, FID=1276174371; 1=on, 2=off). */
    public static BydHal.OpResult setHudMasterSwitch(Context c, boolean on) {
        if (BydHal.isDemoMode(c)) {
            return BydHal.OpResult.ok(on ? "W-HUD 已开启（演示）" : "W-HUD 已关闭（演示）");
        }
        BydAutoServiceClient.WriteResult wr = BydAutoServiceClient.writeInt(
            c, BydAutoServiceClient.DEV_SETTING, BydAutoServiceClient.FID_W_HUD_SWITCH,
            on ? 1 : 2, on ? "W-HUD 已开启" : "W-HUD 已关闭");
        return new BydHal.OpResult(wr.ok, wr.message, !wr.ok);
    }

    /** Maps a Chinese maneuver arrow string into BYD Instrument TURN_KIND code. */
    public static int mapArrowToTurnKind(String arrow) {
        if (arrow == null || arrow.trim().length() == 0) return TURN_NONE;
        if (arrow.contains("↙") || arrow.contains("←") || arrow.contains("↖") || arrow.contains("左")) return TURN_LEFT;
        if (arrow.contains("↘") || arrow.contains("→") || arrow.contains("↗") || arrow.contains("右")) return TURN_RIGHT;
        if (arrow.contains("↺") || arrow.contains("↻") || arrow.contains("掉头")) return TURN_UTURN;
        return TURN_STRAIGHT;
    }

    /** Parses distance text like "350m" or "1.2公里" into meters. */
    public static int parseDistanceMeters(String distText) {
        if (distText == null) return 0;
        String t = distText.trim().toLowerCase(Locale.US);
        try {
            if (t.contains("km") || t.contains("公里")) {
                String num = t.replaceAll("[^0-9.]", "");
                return num.length() > 0 ? Math.round(Float.parseFloat(num) * 1000f) : 0;
            }
            String num = t.replaceAll("[^0-9.]", "");
            return num.length() > 0 ? Math.round(Float.parseFloat(num)) : 0;
        } catch (Throwable ignored) {
            return 0;
        }
    }

    /** Pushes navigation guidance to W-HUD (DEV=1007) when HUD sync is enabled and Shizuku is alive. */
    public static boolean pushHudGuidance(Context c, String arrow, String distText, String streetName) {
        if (c == null || !isHudSyncEnabled(c)) return false;
        int turnKind = mapArrowToTurnKind(arrow);
        int distM = parseDistanceMeters(distText);
        String road = (streetName != null && streetName.trim().length() > 0) ? streetName.trim() : " ";
        String sig = turnKind + "|" + distM + "|" + road;
        if (sig.equals(lastHudSignature)) return true;
        if (!BydShizukuBridge.isReady(c)) return false;
        lastHudSignature = sig;
        boolean ok = BydAutoServiceClient.writeInt(c, DEV_INSTRUMENT, FID_TURN_KIND, turnKind, "HUD转向").ok;
        BydAutoServiceClient.writeInt(c, DEV_INSTRUMENT, FID_GUIDE_ROAD_AHEAD, turnKind, "HUD前方");
        BydAutoServiceClient.writeInt(c, DEV_INSTRUMENT, FID_TURN_DIST_M, Math.max(0, distM), "HUD距离");
        try {
            byte[] utf16 = road.getBytes("UTF-16LE");
            BydAutoServiceClient.writeBuffer(c, DEV_INSTRUMENT, FID_NEXT_PATHNAME, utf16, "HUD路名");
        } catch (Throwable ignored) { }
        return ok;
    }

    /** Clears W-HUD navigation fields (single space buffer avoids firmware rejection). */
    public static void clearHud(Context c) {
        lastHudSignature = "";
        if (c == null || !BydShizukuBridge.isReady(c)) return;
        BydAutoServiceClient.writeInt(c, DEV_INSTRUMENT, FID_TURN_KIND, TURN_NONE, "清除HUD");
        BydAutoServiceClient.writeInt(c, DEV_INSTRUMENT, FID_GUIDE_ROAD_AHEAD, TURN_NONE, "清除HUD");
        BydAutoServiceClient.writeInt(c, DEV_INSTRUMENT, FID_TURN_DIST_M, 0, "清除HUD");
        try {
            BydAutoServiceClient.writeBuffer(c, DEV_INSTRUMENT, FID_NEXT_PATHNAME, " ".getBytes("UTF-16LE"), "清除路名");
        } catch (Throwable ignored) { }
    }

    /** Conservative P-gear test showing a sample left-turn prompt on the windshield HUD. */
    public static BydHal.OpResult testHudInPark(Context c, BydHal.Snapshot s) {
        if (s == null || !"P".equals(s.gear) || (s.speedKmh != null && s.speedKmh.floatValue() > 0.5f)) {
            return BydHal.OpResult.fail("为保障行车安全，W-HUD 测试仅限 P 挡静止状态执行。", false);
        }
        if (s.demoMode) {
            return BydHal.OpResult.ok("W-HUD 测试帧已发送：左转 200m 科技南路（演示）");
        }
        if (!BydShizukuBridge.isReady(c)) {
            return BydHal.OpResult.fail("请先连接并授权 Shizuku，再测试 W-HUD 投射。", true);
        }
        boolean ok = BydAutoServiceClient.writeInt(c, DEV_INSTRUMENT, FID_TURN_KIND, TURN_LEFT, "HUD测试").ok;
        BydAutoServiceClient.writeInt(c, DEV_INSTRUMENT, FID_GUIDE_ROAD_AHEAD, TURN_LEFT, "HUD测试");
        BydAutoServiceClient.writeInt(c, DEV_INSTRUMENT, FID_TURN_DIST_M, 200, "HUD测试");
        try {
            BydAutoServiceClient.writeBuffer(c, DEV_INSTRUMENT, FID_NEXT_PATHNAME, "科技南路".getBytes("UTF-16LE"), "HUD测试路名");
        } catch (Throwable ignored) { }
        return ok
            ? BydHal.OpResult.ok("已向 W-HUD 发送测试指令（左转 200m 科技南路）")
            : BydHal.OpResult.fail("W-HUD 写入失败，请确认本车配备 HUD 且 Shizuku 已连接", false);
    }

    /**
     * Conservative selector for BYD cluster projection display.
     * Excludes display 0 (head unit) and app-owned FLAG_PRIVATE displays (ownerUid >= 10000).
     */
    public static DisplayCandidate pickClusterDisplay(List<DisplayCandidate> candidates) {
        if (candidates == null || candidates.isEmpty()) return null;
        List<DisplayCandidate> eligible = new ArrayList<DisplayCandidate>();
        for (int i = 0; i < candidates.size(); i++) {
            DisplayCandidate d = candidates.get(i);
            if (d == null || d.displayId == 0) continue;
            if (d.isPrivate && d.ownerUid >= FIRST_APP_UID) continue;
            eligible.add(d);
        }
        if (eligible.isEmpty()) return null;
        List<DisplayCandidate> fission = new ArrayList<DisplayCandidate>();
        List<DisplayCandidate> cluster = new ArrayList<DisplayCandidate>();
        for (int i = 0; i < eligible.size(); i++) {
            DisplayCandidate d = eligible.get(i);
            String low = d.name.toLowerCase(Locale.US);
            if (low.contains("xdja") || low.contains("fission")) fission.add(d);
            else if (low.contains("cluster")) cluster.add(d);
        }
        List<DisplayCandidate> pool = !fission.isEmpty() ? fission : cluster;
        if (pool.isEmpty()) return null;
        DisplayCandidate best = pool.get(0);
        for (int i = 1; i < pool.size(); i++) {
            if (pool.get(i).displayId < best.displayId) best = pool.get(i);
        }
        return best;
    }

    public static DisplayCandidate detectClusterDisplay(Context c) {
        if (c == null || Build.VERSION.SDK_INT < 17) return null;
        try {
            DisplayManager dm = (DisplayManager) c.getSystemService(Context.DISPLAY_SERVICE);
            if (dm != null) {
                Display[] ds = dm.getDisplays();
                List<DisplayCandidate> list = new ArrayList<DisplayCandidate>();
                for (int i = 0; i < ds.length; i++) {
                    Display d = ds[i];
                    boolean priv = (d.getFlags() & Display.FLAG_PRIVATE) != 0;
                    list.add(new DisplayCandidate(d.getDisplayId(), d.getName(), 0, priv));
                }
                DisplayCandidate picked = pickClusterDisplay(list);
                if (picked != null) return picked;
            }
        } catch (Throwable ignored) { }
        return null;
    }

    /** Launches the target package onto BYD's instrument cluster display if present. */
    public static BydHal.OpResult projectAppToCluster(Context c, String pkg) {
        if (c == null || pkg == null || pkg.length() == 0) {
            return BydHal.OpResult.fail("未指定要投射的应用", false);
        }
        DisplayCandidate target = detectClusterDisplay(c);
        if (target == null) {
            return BydHal.OpResult.fail("未检测到副屏仪表投射面（xdja/fission）；DiLink 4.0 部分车型需先开启投屏开关", false);
        }
        // Try standard API 26+ launchDisplayId first
        if (Build.VERSION.SDK_INT >= 26) {
            try {
                Intent launch = c.getPackageManager().getLaunchIntentForPackage(pkg);
                if (launch != null) {
                    launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    ActivityOptions opts = ActivityOptions.makeBasic();
                    Method setId = ActivityOptions.class.getMethod("setLaunchDisplayId", int.class);
                    setId.invoke(opts, Integer.valueOf(target.displayId));
                    c.startActivity(launch, opts.toBundle());
                    return BydHal.OpResult.ok("已投射到仪表盘（Display " + target.displayId + "）");
                }
            } catch (Throwable ignored) { }
        }
        if (BydShizukuBridge.isReady(c) && BydAutoServiceClient.projectAppToDisplay(c, pkg, target.displayId)) {
            return BydHal.OpResult.ok("已通过 Shizuku 投射到仪表盘（Display " + target.displayId + "）");
        }
        return BydHal.OpResult.fail("投射失败：请确认已授权 Shizuku 且仪表盘支持自由投射", true);
    }
}
