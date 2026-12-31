package com.stradaos.hanspace;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.AudioManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.KeyEvent;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * China in-car media, app alias launcher, SodaMusic (汽水音乐车机版) BYD AutoVoice controller,
 * AudioManager/media-key control, and China album-cover fallback (iTunes CN + NetEase Cloud Music).
 */
public final class ChinaCarMedia {
    public static final String[] CN_MUSIC_PKGS = {
        "com.luna.music.car",
        "com.luna.music",
        "com.tencent.qqmusiccar",
        "com.tencent.qqmusic",
        "com.netease.cloudmusic.iot",
        "com.netease.cloudmusic",
        "com.kugou.android.auto",
        "com.kugou.android",
        "cn.kuwo.kwmusiccar",
        "cn.kuwo.player",
        "com.ximalaya.ting.android.car",
        "com.edog.car",
        "tv.danmaku.bili",
        "com.xiaodianshi.tv.yst"
    };

    public static final String[] CN_PROJECTION_PKGS = {
        "com.huawei.hicar",
        "com.carlink.car",
        "net.easyconn.carman",
        "com.baidu.carlife",
        "com.vivo.carlauncher"
    };

    public static final String SODA_PKG = "com.luna.music.car";
    public static final String SODA_RECEIVER = "com.luna.music.car.adaption.platform.BYDMediaReceiverImpl";
    public static final String ACTION_BYD_OP = "com.byd.action.AUTOVOICE_COMMON_OPERATION";
    public static final String ACTION_BYD_CTRL = "com.byd.action.AUTOVOICE_COMMON_CONTROL";
    public static final String EXTRA_OP_METHOD = "EXTRA_COMMON_OPERATION_METHOD";
    public static final String EXTRA_OP_PARAM = "EXTRA_COMMON_OPERATION_PARAM";
    public static final String EXTRA_CTRL_METHOD = "EXTRA_COMMON_CONTROL_METHOD";
    public static final String EXTRA_CTRL_PARAM = "EXTRA_COMMON_CONTROL_PARAM";
    public static final long SODA_WARMUP_MS = 1800L;

    // Kuwo Car Music (package kwmusiccar; broadcast action prefix kwmusicauto).
    public static final String KUWO_PKG = "cn.kuwo.kwmusiccar";
    public static final String ACTION_KUWO_SEARCH_MUSIC = "cn.kuwo.kwmusicauto.action.SEARCH_MUSIC";
    public static final String ACTION_KUWO_PLAY_MUSIC = "cn.kuwo.kwmusicauto.action.PLAY_MUSIC";
    public static final String ACTION_KUWO_PLAY_SONGLIST = "cn.kuwo.kwmusicauto.action.SEARCH_AND_PLAY_MUSIC_BY_SONGLISTID";
    public static final String ACTION_KUWO_PLAY_ALBUM = "cn.kuwo.kwmusicauto.action.PLAY_ALBUM";
    public static final String ACTION_KUWO_RANDOM_PLAY = "cn.kuwo.kwmusicauto.action.RANDOM_PLAY_MUSIC";
    public static final String ACTION_KUWO_STARTAPP = "cn.kuwo.kwmusicauto.action.STARTAPP";
    public static final String ACTION_KUWO_JUMP = "cn.kuwo.kwmusicauto.action.JUMP";
    public static final String ACTION_KUWO_PLAY_INDEX = "cn.kuwo.kwmusicauto.action.PLAY_MUSIC_INDEX";
    public static final String ACTION_KUWO_PLAY_BY_TYPE = "cn.kuwo.kwmusicauto.action.PLAY_MUSIC_BY_TYPE";
    public static final String ACTION_KUWO_PAGE_OPERATION = "cn.kuwo.kwmusicauto.action.PAGE_OPERATION";
    public static final String ACTION_KUWO_MEDIA_BUTTON = "cn.kuwo.kwmusicauto.action.MEDIA_BUTTON";

    private static final Pattern LRC_TIME_PATTERN = Pattern.compile("^\\[(\\d{1,3}):(\\d{2})(?:[.:](\\d{1,3}))?\\]");
    private static final Pattern LRC_OFFSET_PATTERN = Pattern.compile("^\\[offset\\s*:\\s*([+-]?\\d+)\\s*\\]$", Pattern.CASE_INSENSITIVE);
    private static final Pattern LRC_META_PATTERN = Pattern.compile("^\\[[a-zA-Z]+:.*\\]$");

    private static final String PREF_LAST_VOL = "cn_media_last_vol";

    public static final class LrcLine implements Comparable<LrcLine> {
        public final long timeMs;
        public final String text;

        public LrcLine(long timeMs, String text) {
            this.timeMs = timeMs;
            this.text = text == null ? "" : text;
        }

        @Override
        public int compareTo(LrcLine other) {
            if (other == null) return 1;
            return timeMs < other.timeMs ? -1 : (timeMs > other.timeMs ? 1 : 0);
        }

        @Override
        public String toString() {
            return "[" + timeMs + "]" + text;
        }
    }

    public static final class LaunchResult {
        public final boolean ok;
        public final String pkg;
        public final String label;
        public final String message;

        public LaunchResult(boolean ok, String pkg, String label, String message) {
            this.ok = ok;
            this.pkg = pkg == null ? "" : pkg;
            this.label = label == null ? "" : label;
            this.message = message == null ? "" : message;
        }

        @Override
        public String toString() {
            return "LaunchResult{ok=" + ok + ", pkg=" + pkg + ", label=" + label + ", msg=" + message + "}";
        }
    }

    private static final class AliasEntry {
        final String label;
        final String[] aliases;
        final String[] pkgs;

        AliasEntry(String label, String[] aliases, String[] pkgs) {
            this.label = label;
            this.aliases = aliases;
            this.pkgs = pkgs;
        }
    }

    // 38 China in-car & BYD Han DM-i app aliases.
    private static final AliasEntry[] ALIASES = {
        new AliasEntry("汽水音乐", new String[]{"汽水音乐", "汽水", "汽水车载", "汽水音乐车机版", "soda", "sodamusic"},
                new String[]{"com.luna.music.car", "com.luna.music"}),
        new AliasEntry("QQ音乐", new String[]{"qq音乐", "qqmusic", "qq音乐车载", "qq音乐车机版", "腾讯音乐"},
                new String[]{"com.tencent.qqmusiccar", "com.tencent.qqmusic"}),
        new AliasEntry("网易云音乐", new String[]{"网易云音乐", "网易云", "云音乐", "netease", "cloudmusic"},
                new String[]{"com.netease.cloudmusic.iot", "com.netease.cloudmusic"}),
        new AliasEntry("酷狗音乐", new String[]{"酷狗音乐", "酷狗", "酷狗车载", "kugou"},
                new String[]{"com.kugou.android.auto", "com.kugou.android"}),
        new AliasEntry("酷我音乐", new String[]{"酷我音乐", "酷我", "酷我车载", "kuwo"},
                new String[]{"cn.kuwo.kwmusiccar", "cn.kuwo.player"}),
        new AliasEntry("喜马拉雅", new String[]{"喜马拉雅", "喜马拉雅车载", "听书", "播客", "ximalaya"},
                new String[]{"com.ximalaya.ting.android.car", "com.ximalaya.ting.android"}),
        new AliasEntry("高德地图", new String[]{"高德地图", "高德", "高德导航", "高德车机版", "amap", "导航", "地图"},
                new String[]{"com.byd.automap", "com.autonavi.amapauto", "com.autonavi.minimap"}),
        new AliasEntry("百度地图", new String[]{"百度地图", "百度导航", "baidumap", "百度"},
                new String[]{"com.baidu.naviauto", "com.baidu.BaiduMap"}),
        new AliasEntry("腾讯地图", new String[]{"腾讯地图", "腾讯导航", "wecarnavi"},
                new String[]{"com.tencent.wecarnavi", "com.tencent.map"}),
        new AliasEntry("花瓣地图", new String[]{"花瓣地图", "华为地图", "petalmaps"},
                new String[]{"com.huawei.maps.app"}),
        new AliasEntry("微信", new String[]{"微信", "微信车载", "wechat", "wx"},
                new String[]{"com.tencent.mm", "com.tencent.wecar"}),
        new AliasEntry("B站", new String[]{"b站", "哔哩哔哩", "bilibili", "小电视", "云视听小电视"},
                new String[]{"tv.danmaku.bili", "com.xiaodianshi.tv.yst", "com.bilibili.app.in"}),
        new AliasEntry("抖音", new String[]{"抖音", "抖音车载", "douyin", "tiktok"},
                new String[]{"com.ss.android.ugc.aweme", "com.ss.android.ugc.aweme.lite"}),
        new AliasEntry("车辆设置", new String[]{"车辆设置", "汽车设置", "车机设置", "车辆控制", "迪粉设置", "byd设置"},
                new String[]{"com.byd.settings", "com.byd.carsettings", "com.byd.vehiclesettings", "com.byd.ac"}),
        new AliasEntry("系统设置", new String[]{"系统设置", "设置", "安卓设置", "settings"},
                new String[]{"com.android.settings"}),
        new AliasEntry("360全景", new String[]{"360全景", "全景影像", "360影像", "全景", "倒车影像", "环视", "avm"},
                new String[]{"com.byd.avm", "com.byd.panoramic", "com.byd.camera360", "com.byd.backview"}),
        new AliasEntry("行车记录仪", new String[]{"行车记录仪", "记录仪", "dvr"},
                new String[]{"com.byd.dvr", "com.byd.recorder"}),
        new AliasEntry("媒体中心", new String[]{"媒体中心", "多媒体", "本地音乐", "音乐", "music"},
                new String[]{"com.byd.mediacenter", "com.byd.music", "com.android.music"}),
        new AliasEntry("收音机", new String[]{"收音机", "电台", "fm", "radio"},
                new String[]{"com.byd.radio", "com.android.fmradio"}),
        new AliasEntry("蓝牙音乐", new String[]{"蓝牙音乐", "bt音乐", "bluetoothmusic"},
                new String[]{"com.byd.btmusic", "com.byd.bluetooth"}),
        new AliasEntry("蓝牙电话", new String[]{"蓝牙电话", "电话", "拨号", "phone"},
                new String[]{"com.byd.phone", "com.android.dialer", "com.android.contacts"}),
        new AliasEntry("应用市场", new String[]{"应用市场", "应用商店", "软件商店", "byd应用市场", "appstore"},
                new String[]{"com.byd.appstore", "com.byd.store", "com.huawei.appmarket"}),
        new AliasEntry("文件管理", new String[]{"文件管理", "文件管理器", "文件", "files"},
                new String[]{"com.byd.filemanager", "com.android.documentsui", "com.android.fileexplorer"}),
        new AliasEntry("浏览器", new String[]{"浏览器", "网页", "browser", "chrome", "夸克"},
                new String[]{"com.byd.browser", "com.android.browser", "com.android.chrome", "com.quark.browser"}),
        new AliasEntry("HiCar", new String[]{"hicar", "华为hicar", "华为互联", "智行"},
                new String[]{"com.huawei.hicar"}),
        new AliasEntry("CarLife", new String[]{"carlife", "百度carlife", "百度互联"},
                new String[]{"com.baidu.carlife"}),
        new AliasEntry("CarLink", new String[]{"carlink", "iccoa"},
                new String[]{"com.carlink.car"}),
        new AliasEntry("亿连", new String[]{"亿连", "easyconn", "亿连驾驶助手"},
                new String[]{"net.easyconn.carman"}),
        new AliasEntry("vivo车联", new String[]{"vivo车联", "joviincar", "vivocar"},
                new String[]{"com.vivo.carlauncher"}),
        new AliasEntry("爱奇艺", new String[]{"爱奇艺", "iqiyi", "奇异果"},
                new String[]{"com.qiyi.video.pad", "com.qiyi.video"}),
        new AliasEntry("腾讯视频", new String[]{"腾讯视频", "qq视频", "wetv"},
                new String[]{"com.tencent.qqlive"}),
        new AliasEntry("优酷", new String[]{"优酷", "优酷视频", "youku"},
                new String[]{"com.youku.phone", "com.youku.tv"}),
        new AliasEntry("芒果TV", new String[]{"芒果tv", "芒果", "mgtv"},
                new String[]{"com.hunantv.imgo.activity"}),
        new AliasEntry("空调", new String[]{"空调", "空调控制", "hvac"},
                new String[]{"com.byd.ac", "com.byd.hvac"}),
        new AliasEntry("能源管理", new String[]{"能源管理", "能耗", "电量管理", "能量流"},
                new String[]{"com.byd.energy", "com.byd.ev"}),
        new AliasEntry("比亚迪云服务", new String[]{"比亚迪云服务", "云服务", "王朝", "byd云服务"},
                new String[]{"com.byd.cloud", "com.byd.aicare"}),
        new AliasEntry("全民K歌", new String[]{"全民k歌", "唱吧", "ktv", "k歌"},
                new String[]{"com.tencent.karaoke", "com.changba"}),
        new AliasEntry("电子狗", new String[]{"电子狗", "云狗", "edog"},
                new String[]{"com.edog.car"})
    };

    private static final Map<String, AliasEntry> EXACT_ALIAS_MAP = new LinkedHashMap<String, AliasEntry>();

    static {
        for (int i = 0; i < ALIASES.length; i++) {
            AliasEntry e = ALIASES[i];
            EXACT_ALIAS_MAP.put(normalizeAppName(e.label), e);
            for (int j = 0; j < e.aliases.length; j++) {
                EXACT_ALIAS_MAP.put(normalizeAppName(e.aliases[j]), e);
            }
        }
    }

    private ChinaCarMedia() { }

    // ── App alias resolution & launch ──

    /**
     * Normalizes a Chinese or English app name for alias lookup (lowercase ASCII, full-width
     * letters/digits folded to half-width, whitespace and decorative punctuation stripped).
     */
    public static String normalizeAppName(String raw) {
        if (raw == null) return "";
        StringBuilder sb = new StringBuilder(raw.length());
        for (int i = 0; i < raw.length(); i++) {
            char ch = raw.charAt(i);
            if (ch >= '\uFF01' && ch <= '\uFF5E') ch = (char) (ch - 0xFEE0);
            if (Character.isWhitespace(ch) || ch == '-' || ch == '_' || ch == '·'
                    || ch == '.' || ch == '/' || ch == '（' || ch == '）'
                    || ch == '(' || ch == ')' || ch == '「' || ch == '」') continue;
            sb.append(Character.toLowerCase(ch));
        }
        return sb.toString();
    }

    /**
     * Returns candidate Android package names for a Chinese/English app alias, or an empty array.
     */
    public static String[] resolveAliasPackages(String rawName) {
        AliasEntry entry = findAliasEntry(rawName);
        if (entry == null) return new String[0];
        String[] copy = new String[entry.pkgs.length];
        System.arraycopy(entry.pkgs, 0, copy, 0, entry.pkgs.length);
        return copy;
    }

    public static LaunchResult launchByAlias(Context ctx, String rawName) {
        if (ctx == null) return new LaunchResult(false, "", rawName, "Context 不可用");
        String norm = normalizeAppName(rawName);
        if (norm.length() == 0) return new LaunchResult(false, "", "", "应用名称为空");
        PackageManager pm;
        try {
            pm = ctx.getPackageManager();
        } catch (Throwable e) {
            return new LaunchResult(false, "", rawName, "无法访问 PackageManager");
        }
        if (pm == null) return new LaunchResult(false, "", rawName, "无法访问 PackageManager");

        AliasEntry entry = findAliasEntry(rawName);
        String label = entry != null ? entry.label : rawName.trim();
        if (entry != null) {
            for (int i = 0; i < entry.pkgs.length; i++) {
                String pkg = entry.pkgs[i];
                if (launchPackage(ctx, pm, pkg)) {
                    return new LaunchResult(true, pkg, label, "已打开 " + label);
                }
            }
        }

        // Fallback: scan installed launcher apps by display label.
        try {
            Intent q = new Intent(Intent.ACTION_MAIN);
            q.addCategory(Intent.CATEGORY_LAUNCHER);
            List<ResolveInfo> apps = pm.queryIntentActivities(q, 0);
            if (apps != null) {
                for (int i = 0; i < apps.size(); i++) {
                    ResolveInfo ri = apps.get(i);
                    if (ri == null || ri.activityInfo == null) continue;
                    CharSequence cs = ri.loadLabel(pm);
                    String appLabel = cs != null ? cs.toString() : "";
                    String appNorm = normalizeAppName(appLabel);
                    if (appNorm.length() == 0) continue;
                    if (appNorm.equals(norm) || appNorm.contains(norm)
                            || (norm.length() >= 2 && norm.contains(appNorm))) {
                        String pkg = ri.activityInfo.packageName;
                        if (launchPackage(ctx, pm, pkg)) {
                            return new LaunchResult(true, pkg, appLabel, "已打开 " + appLabel);
                        }
                    }
                }
            }
        } catch (Throwable ignored) { }

        return new LaunchResult(false, "", label, "未找到已安装应用: " + label);
    }

    // ── SodaMusic (com.luna.music.car) BYD AutoVoice controller ──

    /**
     * Pure JSON builder for SodaMusic {@code searchMusic} AutoVoice parameter.
     */
    public static String buildSearchMusicJson(String song, String artist, String keyword) {
        JSONObject o = new JSONObject();
        String s = safeTrim(song);
        String a = safeTrim(artist);
        String k = safeTrim(keyword);
        try {
            if (s.length() > 0) o.put("song", s);
            if (a.length() > 0) o.put("artist", a);
            if (k.length() > 0) {
                o.put("keyword", k);
            } else if (a.length() > 0 || s.length() > 0) {
                o.put("keyword", (a + " " + s).trim());
            } else {
                o.put("keyword", "");
            }
        } catch (Throwable ignored) { }
        return o.toString();
    }

    /**
     * Pure JSON builder for SodaMusic {@code playPlaylist} AutoVoice parameter.
     */
    public static String buildPlaylistJson(String playlist) {
        JSONObject o = new JSONObject();
        try {
            o.put("playlist", safeTrim(playlist));
        } catch (Throwable ignored) { }
        return o.toString();
    }

    /**
     * Pure JSON builder for SodaMusic play pattern ({@code CYCLE} / {@code RANDOM} / {@code LOOP}).
     */
    public static String buildPlayPatternJson(String pattern) {
        String p = normalizePlayPattern(pattern);
        JSONObject o = new JSONObject();
        try {
            o.put("pattern", p);
        } catch (Throwable ignored) { }
        return o.toString();
    }

    /**
     * Launches SodaMusic if needed and sends the BYD AutoVoice operation broadcast after an
     * 1800ms cold-start warmup delay on the main looper.
     */
    public static LaunchResult playSodaMusic(final Context ctx, String mode,
                                             String song, String artist,
                                             String keyword, String playlist) {
        if (ctx == null) return new LaunchResult(false, SODA_PKG, "汽水音乐", "Context 不可用");
        final Context app = ctx.getApplicationContext() != null ? ctx.getApplicationContext() : ctx;
        PackageManager pm = app.getPackageManager();
        boolean carInstalled = pm != null && launchPackage(app, pm, SODA_PKG);
        if (!carInstalled) {
            // Fallback to phone edition if car edition is absent.
            boolean phoneInstalled = pm != null && launchPackage(app, pm, "com.luna.music");
            if (!phoneInstalled) {
                return new LaunchResult(false, SODA_PKG, "汽水音乐", "未安装汽水音乐车机版");
            }
            return new LaunchResult(true, "com.luna.music", "汽水音乐", "已打开汽水音乐");
        }

        String m = safeTrim(mode).toLowerCase(Locale.US);
        String pl = safeTrim(playlist);
        String s = safeTrim(song);
        String a = safeTrim(artist);
        String kw = safeTrim(keyword);

        if ("open".equals(m) || (pl.length() == 0 && s.length() == 0 && a.length() == 0 && kw.length() == 0)) {
            return new LaunchResult(true, SODA_PKG, "汽水音乐", "已打开汽水音乐");
        }

        final String opMethod;
        final String opParam;
        final String summary;
        if ("playlist".equals(m) || (pl.length() > 0 && s.length() == 0 && kw.length() == 0)) {
            opMethod = "playPlaylist";
            opParam = buildPlaylistJson(pl);
            summary = "已请求汽水音乐播放歌单: " + pl;
        } else {
            opMethod = "searchMusic";
            opParam = buildSearchMusicJson(s, a, kw);
            String desc = kw.length() > 0 ? kw : (a + " " + s).trim();
            summary = "已请求汽水音乐播放: " + desc;
        }

        new Handler(Looper.getMainLooper()).postDelayed(new Runnable() {
            @Override
            public void run() {
                sendSodaBroadcast(app, ACTION_BYD_OP, EXTRA_OP_METHOD, opMethod, EXTRA_OP_PARAM, opParam);
            }
        }, SODA_WARMUP_MS);

        return new LaunchResult(true, SODA_PKG, "汽水音乐", summary);
    }

    public static boolean controlSodaPattern(Context ctx, String pattern) {
        if (ctx == null) return false;
        return sendSodaBroadcast(ctx, ACTION_BYD_CTRL,
                EXTRA_CTRL_METHOD, "setPlayPattern",
                EXTRA_CTRL_PARAM, buildPlayPatternJson(pattern));
    }

    public static boolean collectSodaCurrent(Context ctx, boolean collect) {
        if (ctx == null) return false;
        String param = "{\"collect\":" + collect + "}";
        return sendSodaBroadcast(ctx, ACTION_BYD_CTRL,
                EXTRA_CTRL_METHOD, collect ? "collect" : "uncollect",
                EXTRA_CTRL_PARAM, param);
    }

    // ── Synchronized .lrc lyrics parser & lookup ──

    /**
     * Parses standard .lrc lyrics supporting [mm:ss.xx], [mm:ss.xxx], [mm:ss], [mm:ss:xx],
     * multi-timestamp lines ([00:10.00][00:30.00]text), and [offset:+/-ms].
     * Positive [offset:+N] shifts lyrics earlier by N ms (timestamp - offset, clamped >= 0).
     * Metadata tags ([ti:...], [ar:...], [al:...], etc.) are ignored; result is sorted ascending.
     */
    public static List<LrcLine> parseLrc(String rawLrc) {
        List<LrcLine> result = new ArrayList<LrcLine>();
        if (rawLrc == null || rawLrc.length() == 0) return result;
        String src = rawLrc;
        if (src.charAt(0) == '\uFEFF') src = src.substring(1);

        long offsetMs = 0L;
        List<Long> rawTimes = new ArrayList<Long>();
        List<String> rawTexts = new ArrayList<String>();

        String[] lines = src.split("\\r\\n|\\r|\\n");
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i].trim();
            if (line.length() == 0) continue;

            Matcher offsetMatcher = LRC_OFFSET_PATTERN.matcher(line);
            if (offsetMatcher.matches()) {
                try { offsetMs = Long.parseLong(offsetMatcher.group(1)); }
                catch (NumberFormatException ignored) { }
                continue;
            }

            List<Long> stamps = new ArrayList<Long>();
            String rest = line;
            while (rest.length() > 0 && rest.charAt(0) == '[') {
                Matcher tm = LRC_TIME_PATTERN.matcher(rest);
                if (!tm.find()) break;
                long min = Long.parseLong(tm.group(1));
                long sec = Long.parseLong(tm.group(2));
                String fracStr = tm.group(3);
                long ms = 0L;
                if (fracStr != null) {
                    long frac = Long.parseLong(fracStr);
                    if (fracStr.length() == 1) ms = frac * 100L;
                    else if (fracStr.length() == 2) ms = frac * 10L;
                    else ms = frac;
                }
                stamps.add(Long.valueOf(min * 60000L + sec * 1000L + ms));
                rest = rest.substring(tm.end());
            }

            if (stamps.isEmpty()) {
                if (LRC_META_PATTERN.matcher(line).matches()) continue;
                continue;
            }
            String text = rest.trim();
            if (text.length() == 0) continue;
            for (int j = 0; j < stamps.size(); j++) {
                rawTimes.add(stamps.get(j));
                rawTexts.add(text);
            }
        }

        for (int i = 0; i < rawTimes.size(); i++) {
            long adjusted = rawTimes.get(i).longValue() - offsetMs;
            if (adjusted < 0L) adjusted = 0L;
            result.add(new LrcLine(adjusted, rawTexts.get(i)));
        }
        Collections.sort(result);
        return result;
    }

    /**
     * Binary-searches an ascending list of LrcLine entries for the active line at {@code positionMs}.
     * Returns "" when the list is empty or {@code positionMs} precedes the first timestamp.
     */
    public static String findActiveLyricLine(List<LrcLine> lines, long positionMs) {
        if (lines == null || lines.isEmpty() || positionMs < lines.get(0).timeMs) return "";
        int lo = 0;
        int hi = lines.size() - 1;
        int ans = 0;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            if (lines.get(mid).timeMs <= positionMs) {
                ans = mid;
                lo = mid + 1;
            } else {
                hi = mid - 1;
            }
        }
        return lines.get(ans).text;
    }

    // ── Kuwo Car Music (cn.kuwo.kwmusiccar / cn.kuwo.kwmusicauto) broadcasts ──

    /**
     * Builds a broadcast Intent targeting Kuwo Car Music ({@code cn.kuwo.kwmusiccar}).
     * Uses SEARCH_MUSIC when keyword or artist is provided, otherwise PLAY_MUSIC to resume.
     */
    public static Intent buildKuwoPlayIntent(String keyword, String artist) {
        String kw = safeTrim(keyword);
        String ar = safeTrim(artist);
        boolean hasQuery = kw.length() > 0 || ar.length() > 0;
        Intent intent = new Intent(hasQuery ? ACTION_KUWO_SEARCH_MUSIC : ACTION_KUWO_PLAY_MUSIC);
        intent.setPackage(KUWO_PKG);
        if (hasQuery) {
            if (kw.length() > 0) intent.putExtra("name", kw);
            if (ar.length() > 0) intent.putExtra("singer", ar);
            String combined = (ar + " " + kw).trim();
            intent.putExtra("EXTRA_KEYWORDS_SEARCH", combined);
            intent.putExtra("kuwo_key", combined);
            intent.putExtra("kuwo_auto_play", true);
        }
        return intent;
    }

    /**
     * Sends a verified Kuwo Car Music control broadcast ({@code play}/{@code pause}/{@code toggle}/
     * {@code next}/{@code prev}/{@code exit}) to {@code cn.kuwo.kwmusiccar}.
     */
    public static boolean sendKuwoControlBroadcast(Context ctx, String cmd) {
        if (ctx == null) return false;
        String c = normalizeAppName(cmd);
        try {
            if ("exit".equals(c) || "close".equals(c) || "退出".equals(c)) {
                Intent i = new Intent(ACTION_KUWO_PAGE_OPERATION);
                i.setPackage(KUWO_PKG);
                i.putExtra("EXTRA_PAGE_TYPE", "EXIT");
                i.putExtra("EXTRA_OPERATION", "CLOSE");
                ctx.sendBroadcast(i);
                return true;
            }
            int keyCode;
            String extraCmd;
            if ("play".equals(c) || "播放".equals(c)) {
                keyCode = KeyEvent.KEYCODE_MEDIA_PLAY;
                extraCmd = "PLAY";
            } else if ("pause".equals(c) || "暂停".equals(c)) {
                keyCode = KeyEvent.KEYCODE_MEDIA_PAUSE;
                extraCmd = "PAUSE";
            } else if ("toggle".equals(c) || "playpause".equals(c) || "播放暂停".equals(c)) {
                keyCode = KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE;
                extraCmd = "PLAY_PAUSE";
            } else if ("next".equals(c) || "下一首".equals(c)) {
                keyCode = KeyEvent.KEYCODE_MEDIA_NEXT;
                extraCmd = "NEXT";
            } else if ("prev".equals(c) || "previous".equals(c) || "上一首".equals(c)) {
                keyCode = KeyEvent.KEYCODE_MEDIA_PREVIOUS;
                extraCmd = "PRE";
            } else {
                return false;
            }
            long now = SystemClock.uptimeMillis();
            Intent down = new Intent(ACTION_KUWO_MEDIA_BUTTON);
            down.setPackage(KUWO_PKG);
            down.putExtra(Intent.EXTRA_KEY_EVENT, new KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0));
            down.putExtra("EXTRA_CMD", extraCmd);
            ctx.sendBroadcast(down);
            Intent up = new Intent(ACTION_KUWO_MEDIA_BUTTON);
            up.setPackage(KUWO_PKG);
            up.putExtra(Intent.EXTRA_KEY_EVENT, new KeyEvent(now, now, KeyEvent.ACTION_UP, keyCode, 0));
            up.putExtra("EXTRA_CMD", extraCmd);
            ctx.sendBroadcast(up);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    // ── MediaController transport hook (wired by HanSpaceActivity to avoid L2->L3 cycle with MediaWatcher) ──

    public interface MediaControllerHook {
        boolean dispatchTransport(String action);
    }

    private static volatile MediaControllerHook controllerHook;

    public static void setMediaControllerHook(MediaControllerHook hook) {
        controllerHook = hook;
    }

    /**
     * Multi-app China music launcher/player: prefers SodaMusic when installed (with BYD AutoVoice search),
     * otherwise gracefully uses the user's selected/installed China player (NetEase Cloud Music, Kuwo,
     * QQ Music, Kugou, BYD Music) instead of failing with "未安装汽水音乐车机版".
     */
    public static LaunchResult playChinaMusic(Context ctx, String mode,
                                              String song, String artist,
                                              String keyword, String playlist) {
        if (ctx == null) return new LaunchResult(false, "", "音乐", "Context 不可用");
        String s = safeTrim(song);
        String a = safeTrim(artist);
        String kw = safeTrim(keyword);
        String pl = safeTrim(playlist);
        String query = kw.length() > 0 ? kw : (a + " " + s).trim();
        boolean isGenericPlay = query.length() == 0 && pl.length() == 0
                || "音乐".equals(query) || "歌".equals(query) || "歌曲".equals(query) || "网易云".equals(query) || "网易云音乐".equals(query);

        PackageManager pm = ctx.getPackageManager();
        if (pm != null && isPkgInstalled(pm, SODA_PKG) && !query.contains("网易云")) {
            return playSodaMusic(ctx, mode, song, artist, keyword, playlist);
        }

        // Determine preferred installed China music player (saved music_app first, then NetEase/Kuwo/QQ/Kugou/Soda/BYD).
        String savedPkg = "";
        try {
            savedPkg = safeTrim(ctx.getSharedPreferences(HanPrefs.PREF_FILE, Context.MODE_PRIVATE).getString("music_app", ""));
        } catch (Throwable ignored) { }

        if (isGenericPlay) {
            LaunchResult playRes = sendMediaAction(ctx, "play", -1, 1);
            if (savedPkg.length() > 0 && pm != null && isPkgInstalled(pm, savedPkg)) {
                AudioManager am = null;
                try { am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE); } catch (Throwable ignored) { }
                if (am == null || !am.isMusicActive()) {
                    launchPackage(ctx, pm, savedPkg);
                    final Context appCtx = ctx.getApplicationContext() != null ? ctx.getApplicationContext() : ctx;
                    new Handler(Looper.getMainLooper()).postDelayed(new Runnable() {
                        @Override public void run() { sendMediaAction(appCtx, "play", -1, 1); }
                    }, 900L);
                }
                return new LaunchResult(true, savedPkg, friendlyMusicLabel(savedPkg), "已恢复 " + friendlyMusicLabel(savedPkg) + " 播放");
            }
            if (playRes.ok) return playRes;
        }

        if (pm != null && isPkgInstalled(pm, KUWO_PKG) && (savedPkg.length() == 0 || KUWO_PKG.equals(savedPkg))) {
            launchPackage(ctx, pm, KUWO_PKG);
            final Context appCtx = ctx.getApplicationContext() != null ? ctx.getApplicationContext() : ctx;
            final Intent ki = buildKuwoPlayIntent(kw.length() > 0 ? kw : s, a);
            new Handler(Looper.getMainLooper()).postDelayed(new Runnable() {
                @Override public void run() {
                    try { appCtx.sendBroadcast(ki); } catch (Throwable ignored) { }
                }
            }, 1000L);
            return new LaunchResult(true, KUWO_PKG, "酷我音乐",
                    query.length() > 0 ? ("已请求酷我音乐播放：" + query) : "已打开酷我音乐并继续播放");
        }

        String targetPkg = (savedPkg.length() > 0 && pm != null && isPkgInstalled(pm, savedPkg)) ? savedPkg : "";
        if (targetPkg.length() == 0 && pm != null) {
            String[] order = {
                "com.netease.cloudmusic.iot", "com.netease.cloudmusic",
                "com.tencent.qqmusiccar", "com.tencent.qqmusic",
                "com.kugou.android.auto", "com.kugou.android",
                "com.luna.music.car", "com.luna.music",
                "cn.kuwo.kwmusiccar", "com.byd.mediacenter", "com.byd.music"
            };
            for (int i = 0; i < order.length; i++) {
                if (isPkgInstalled(pm, order[i])) {
                    targetPkg = order[i];
                    break;
                }
            }
        }
        if (targetPkg.length() > 0 && pm != null) {
            String lbl = friendlyMusicLabel(targetPkg);
            if (query.length() > 0) {
                try {
                    Intent search = new Intent("android.media.action.MEDIA_PLAY_FROM_SEARCH");
                    search.setPackage(targetPkg);
                    search.putExtra("query", query);
                    search.putExtra(android.app.SearchManager.QUERY, query);
                    search.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    if (search.resolveActivity(pm) != null) {
                        ctx.startActivity(search);
                        return new LaunchResult(true, targetPkg, lbl, "已请求 " + lbl + " 搜索播放：" + query);
                    }
                } catch (Throwable ignored) { }
            }
            if (launchPackage(ctx, pm, targetPkg)) {
                final Context appCtx = ctx.getApplicationContext() != null ? ctx.getApplicationContext() : ctx;
                new Handler(Looper.getMainLooper()).postDelayed(new Runnable() {
                    @Override public void run() { sendMediaAction(appCtx, "play", -1, 1); }
                }, 900L);
                return new LaunchResult(true, targetPkg, lbl,
                        query.length() > 0 ? ("已打开 " + lbl + "（请点选播放：" + query + "）") : ("已打开 " + lbl + " 并恢复播放"));
            }
        }
        return playSodaMusic(ctx, mode, song, artist, keyword, playlist);
    }

    private static boolean isPkgInstalled(PackageManager pm, String pkg) {
        try {
            return pm.getLaunchIntentForPackage(pkg) != null;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static String friendlyMusicLabel(String pkg) {
        if (pkg == null) return "音乐";
        if (pkg.contains("netease")) return "网易云音乐";
        if (pkg.contains("qqmusic")) return "QQ音乐";
        if (pkg.contains("kuwo")) return "酷我音乐";
        if (pkg.contains("kugou")) return "酷狗音乐";
        if (pkg.contains("luna")) return "汽水音乐";
        if (pkg.contains("ximalaya")) return "喜马拉雅";
        if (pkg.contains("byd")) return "比亚迪音乐";
        return "音乐";
    }

    // ── System media keys & volume control ──

    /**
     * 4-layer reliable car media control for BYD DiLink 4.0 (NetEase / QQ / Kuwo / Soda / BYD Music):
     * 1. Active MediaController.TransportControls (via MediaControllerHook)
     * 2. Shizuku UID 2000 `input keyevent` (works across processes even when NotificationListener is off)
     * 3. AudioManager.dispatchMediaKeyEvent (+ KEYCODE_MEDIA_PLAY_PAUSE fallback when PLAY is ignored)
     * 4. Targeted ACTION_MEDIA_BUTTON broadcast to the user's saved music app package
     */
    public static LaunchResult sendMediaAction(Context ctx, String action, int volumePct, int step) {
        if (ctx == null) return new LaunchResult(false, "", "", "Context 不可用");
        String act = normalizeAppName(action);
        AudioManager am;
        try {
            am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
        } catch (Throwable ignored) {
            am = null;
        }
        if (am == null) return new LaunchResult(false, "", "", "AudioManager 不可用");

        int steps = step <= 0 ? 1 : (step > 5 ? 5 : step);
        try {
            if ("play".equals(act) || "播放".equals(act) || "resume".equals(act) || "继续播放".equals(act)) {
                dispatchReliableMediaTransport(ctx, am, "play", KeyEvent.KEYCODE_MEDIA_PLAY);
                return new LaunchResult(true, "", "媒体控制", "已播放");
            }
            if ("pause".equals(act) || "暂停".equals(act) || "stop".equals(act) || "停止".equals(act)) {
                dispatchReliableMediaTransport(ctx, am, "pause", KeyEvent.KEYCODE_MEDIA_PAUSE);
                return new LaunchResult(true, "", "媒体控制", "已暂停");
            }
            if ("toggle".equals(act) || "playpause".equals(act) || "播放暂停".equals(act)) {
                dispatchReliableMediaTransport(ctx, am, "toggle", KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE);
                return new LaunchResult(true, "", "媒体控制", "已切换播放/暂停");
            }
            if ("next".equals(act) || "下一首".equals(act) || "nexttrack".equals(act)) {
                dispatchReliableMediaTransport(ctx, am, "next", KeyEvent.KEYCODE_MEDIA_NEXT);
                return new LaunchResult(true, "", "媒体控制", "已切换下一首");
            }
            if ("previous".equals(act) || "prev".equals(act) || "上一首".equals(act) || "previoustrack".equals(act)) {
                dispatchReliableMediaTransport(ctx, am, "previous", KeyEvent.KEYCODE_MEDIA_PREVIOUS);
                return new LaunchResult(true, "", "媒体控制", "已切换上一首");
            }
            if ("volumeup".equals(act) || "volup".equals(act) || "音量加".equals(act) || "大声".equals(act)) {
                for (int i = 0; i < steps; i++) {
                    am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, 0);
                }
                return new LaunchResult(true, "", "音量", "已调高音量");
            }
            if ("volumedown".equals(act) || "voldown".equals(act) || "音量减".equals(act) || "小声".equals(act)) {
                for (int i = 0; i < steps; i++) {
                    am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, 0);
                }
                return new LaunchResult(true, "", "音量", "已调低音量");
            }
            if ("setvolume".equals(act) || "volume".equals(act) || "音量".equals(act)) {
                int pct = volumePct < 0 ? 0 : (volumePct > 100 ? 100 : volumePct);
                int max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
                int target = Math.round(max * pct / 100.0f);
                am.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0);
                return new LaunchResult(true, "", "音量", "音量已设为 " + pct + "%");
            }
            if ("mute".equals(act) || "静音".equals(act)) {
                int cur = am.getStreamVolume(AudioManager.STREAM_MUSIC);
                if (cur > 0) {
                    try {
                        ctx.getSharedPreferences(HanPrefs.PREF_FILE, 0).edit().putInt(PREF_LAST_VOL, cur).apply();
                    } catch (Throwable ignored) { }
                }
                am.setStreamVolume(AudioManager.STREAM_MUSIC, 0, 0);
                return new LaunchResult(true, "", "音量", "已静音");
            }
            if ("unmute".equals(act) || "取消静音".equals(act)) {
                int max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
                int restore = Math.max(1, Math.round(max * 0.4f));
                try {
                    SharedPreferences sp = ctx.getSharedPreferences(HanPrefs.PREF_FILE, 0);
                    int saved = sp.getInt(PREF_LAST_VOL, 0);
                    if (saved > 0 && saved <= max) restore = saved;
                } catch (Throwable ignored) { }
                am.setStreamVolume(AudioManager.STREAM_MUSIC, restore, 0);
                return new LaunchResult(true, "", "音量", "已取消静音");
            }
            return new LaunchResult(false, "", "媒体控制", "不支持的媒体指令: " + action);
        } catch (Throwable e) {
            return new LaunchResult(false, "", "媒体控制", "媒体控制失败: " + e.getMessage());
        }
    }

    private static void dispatchReliableMediaTransport(Context ctx, AudioManager am, String canonical, int keyCode) {
        // Layer 1: Active MediaController.TransportControls (proven working on NetEase Cloud Music!)
        MediaControllerHook hook = controllerHook;
        if (hook != null) {
            try {
                if (hook.dispatchTransport(canonical)) return;
            } catch (Throwable ignored) { }
        }

        // Layer 2: Shizuku UID 2000 `input keyevent` (reliable system-level media key injection on DiLink 4.0)
        boolean wasActive = false;
        try { wasActive = am.isMusicActive(); } catch (Throwable ignored) { }
        if (BydShizukuBridge.isReady(ctx)) {
            try {
                int effKey = keyCode;
                if ("play".equals(canonical) && !wasActive) {
                    // NetEase & many CN players respond more reliably to KEYCODE_MEDIA_PLAY_PAUSE (85) when paused.
                    BydShizukuBridge.ShellResult r1 = BydShizukuBridge.execShell("input keyevent " + KeyEvent.KEYCODE_MEDIA_PLAY);
                    try { Thread.sleep(160L); } catch (InterruptedException ignored) { }
                    if (!am.isMusicActive()) {
                        BydShizukuBridge.execShell("input keyevent " + KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE);
                    }
                    if (r1 != null && r1.exitCode == 0) return;
                } else {
                    BydShizukuBridge.ShellResult r = BydShizukuBridge.execShell("input keyevent " + effKey);
                    if (r != null && r.exitCode == 0) return;
                }
            } catch (Throwable ignored) { }
        }

        // Layer 3: AudioManager.dispatchMediaKeyEvent (+ PLAY_PAUSE fallback if PLAY ignored when paused)
        dispatchMediaKey(ctx, am, keyCode);
        if ("play".equals(canonical) && !wasActive) {
            try { Thread.sleep(160L); } catch (InterruptedException ignored) { }
            if (!am.isMusicActive()) {
                dispatchMediaKey(ctx, am, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE);
            }
        }

        // Layer 4: Targeted ACTION_MEDIA_BUTTON broadcast to saved music player package (e.g. NetEase)
        try {
            String savedPkg = safeTrim(ctx.getSharedPreferences(HanPrefs.PREF_FILE, Context.MODE_PRIVATE).getString("music_app", ""));
            if (savedPkg.length() > 0) {
                long now = SystemClock.uptimeMillis();
                Intent iDown = new Intent(Intent.ACTION_MEDIA_BUTTON);
                iDown.setPackage(savedPkg);
                iDown.putExtra(Intent.EXTRA_KEY_EVENT, new KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0));
                ctx.sendBroadcast(iDown);
                Intent iUp = new Intent(Intent.ACTION_MEDIA_BUTTON);
                iUp.setPackage(savedPkg);
                iUp.putExtra(Intent.EXTRA_KEY_EVENT, new KeyEvent(now, now, KeyEvent.ACTION_UP, keyCode, 0));
                ctx.sendBroadcast(iUp);
            }
        } catch (Throwable ignored) { }
    }

    // ── China album cover fallback (iTunes CN + NetEase Cloud Music) ──

    /**
     * Fetches album cover artwork from disk cache, iTunes CN, or NetEase Cloud Music.
     * Synchronous network call — invoke off the main thread. Returns null on failure.
     */
    public static Bitmap fetchChinaCover(Context ctx, String artist, String title) {
        if (ctx == null) return null;
        String a = safeTrim(artist);
        String t = safeTrim(title);
        if (a.length() == 0 && t.length() == 0) return null;
        try {
            File dir = new File(ctx.getCacheDir(), "covers");
            String key = CoverFetch.key(a, t);
            File file = new File(dir, key + ".jpg");
            if (file.exists() && file.length() > 0) {
                Bitmap cached = BitmapFactory.decodeFile(file.getAbsolutePath());
                if (cached != null) return cached;
            }
            Net.init(ctx);
            String term = (a + " " + t).trim();

            Bitmap bmp = fetchItunesCnCover(term, dir, file);
            if (bmp != null) return bmp;

            return fetchNeteaseCover(term, dir, file);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Bitmap fetchItunesCnCover(String term, File dir, File file) {
        try {
            String url = "https://itunes.apple.com/search?country=CN&media=music&limit=3&term=" + enc(term);
            String body = new String(Net.get(url, 8000), "UTF-8");
            JSONObject root = new JSONObject(body);
            JSONArray results = root.optJSONArray("results");
            if (results == null) return null;
            for (int i = 0; i < results.length(); i++) {
                JSONObject item = results.optJSONObject(i);
                if (item == null) continue;
                String art = safeTrim(item.optString("artworkUrl100", ""));
                if (art.length() == 0) continue;
                String big = art.replace("100x100bb", "600x600bb");
                byte[] img = Net.get(ensureHttps(big), 10000);
                Bitmap b = BitmapFactory.decodeByteArray(img, 0, img.length);
                if (b != null) {
                    saveCover(dir, file, img);
                    return b;
                }
            }
        } catch (Throwable ignored) { }
        return null;
    }

    private static Bitmap fetchNeteaseCover(String term, File dir, File file) {
        try {
            String url = "https://music.163.com/api/search/get?type=1&limit=3&s=" + enc(term);
            String body = new String(Net.get(url, 8000), "UTF-8");
            JSONObject root = new JSONObject(body);
            JSONObject result = root.optJSONObject("result");
            if (result == null) return null;
            JSONArray songs = result.optJSONArray("songs");
            if (songs == null) return null;
            for (int i = 0; i < songs.length(); i++) {
                JSONObject song = songs.optJSONObject(i);
                if (song == null) continue;
                String pic = extractNeteasePicUrl(song);
                if (pic.length() == 0) continue;
                byte[] img = Net.get(ensureHttps(pic), 10000);
                Bitmap b = BitmapFactory.decodeByteArray(img, 0, img.length);
                if (b != null) {
                    saveCover(dir, file, img);
                    return b;
                }
            }
        } catch (Throwable ignored) { }
        return null;
    }

    private static String extractNeteasePicUrl(JSONObject song) {
        JSONObject album = song.optJSONObject("album");
        if (album == null) album = song.optJSONObject("al");
        if (album == null) return "";
        String pic = safeTrim(album.optString("picUrl", ""));
        if (pic.length() == 0) pic = safeTrim(album.optString("blurPicUrl", ""));
        return pic;
    }

    // ── Helpers ──

    private static AliasEntry findAliasEntry(String rawName) {
        String norm = normalizeAppName(rawName);
        if (norm.length() == 0) return null;
        AliasEntry exact = EXACT_ALIAS_MAP.get(norm);
        if (exact != null) return exact;
        if (norm.length() < 2) return null;
        for (int i = 0; i < ALIASES.length; i++) {
            AliasEntry e = ALIASES[i];
            String lNorm = normalizeAppName(e.label);
            if (lNorm.contains(norm) || (lNorm.length() >= 2 && norm.contains(lNorm))) return e;
            for (int j = 0; j < e.aliases.length; j++) {
                String aNorm = normalizeAppName(e.aliases[j]);
                if (aNorm.length() >= 2 && (aNorm.contains(norm) || norm.contains(aNorm))) return e;
            }
        }
        return null;
    }

    private static String normalizePlayPattern(String pattern) {
        String p = normalizeAppName(pattern);
        if (p.contains("random") || p.contains("shuffle") || p.contains("随机")) return "RANDOM";
        if (p.contains("loop") || p.contains("single") || p.contains("one") || p.contains("单曲")) return "LOOP";
        return "CYCLE";
    }

    private static boolean sendSodaBroadcast(Context ctx, String action,
                                             String methodKey, String methodVal,
                                             String paramKey, String paramVal) {
        try {
            Intent i = new Intent(action);
            i.setComponent(new ComponentName(SODA_PKG, SODA_RECEIVER));
            i.putExtra(methodKey, methodVal);
            i.putExtra(paramKey, paramVal);
            ctx.sendBroadcast(i);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean launchPackage(Context ctx, PackageManager pm, String pkg) {
        try {
            Intent i = pm.getLaunchIntentForPackage(pkg);
            if (i == null) return false;
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(i);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static void dispatchMediaKey(Context ctx, AudioManager am, int keyCode) {
        long now = SystemClock.uptimeMillis();
        KeyEvent down = new KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0);
        KeyEvent up = new KeyEvent(now, now, KeyEvent.ACTION_UP, keyCode, 0);
        if (Build.VERSION.SDK_INT >= 19) {
            am.dispatchMediaKeyEvent(down);
            am.dispatchMediaKeyEvent(up);
            return;
        }
        Intent iDown = new Intent(Intent.ACTION_MEDIA_BUTTON);
        iDown.putExtra(Intent.EXTRA_KEY_EVENT, down);
        ctx.sendOrderedBroadcast(iDown, null);
        Intent iUp = new Intent(Intent.ACTION_MEDIA_BUTTON);
        iUp.putExtra(Intent.EXTRA_KEY_EVENT, up);
        ctx.sendOrderedBroadcast(iUp, null);
    }

    private static void saveCover(File dir, File target, byte[] bytes) {
        if (bytes == null || bytes.length == 0) return;
        File tmp = new File(dir, target.getName() + ".tmp");
        FileOutputStream fos = null;
        try {
            if (!dir.exists() && !dir.mkdirs()) return;
            fos = new FileOutputStream(tmp);
            fos.write(bytes);
            fos.flush();
            fos.close();
            fos = null;
            if (target.exists()) target.delete();
            tmp.renameTo(target);
        } catch (Throwable ignored) {
            try { if (tmp.exists()) tmp.delete(); } catch (Throwable ignored2) { }
        } finally {
            if (fos != null) {
                try { fos.close(); } catch (Throwable ignored) { }
            }
        }
    }

    private static String ensureHttps(String url) {
        if (url != null && url.startsWith("http://")) {
            return "https://" + url.substring(7);
        }
        return url;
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
