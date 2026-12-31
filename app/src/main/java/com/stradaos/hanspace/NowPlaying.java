package com.stradaos.hanspace;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Bitmap;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;

import java.util.Locale;

/**
 * Standard Android music broadcast & Bluetooth AVRCP track observer for HanSpace.
 * Complements {@link MediaWatcher} (Android 5+ MediaSessionManager) for car music apps
 * and Bluetooth A2DP/AVRCP sources that emit metadata broadcasts.
 * Pure Java 8 / minSdk 16 compatible.
 */
public class NowPlaying {

    public static class Track {
        public String title, artist, album, source;
        public String liveLyric;
        public Boolean playing;
        public long durationMs = -1L;
        public long positionMs = -1L;
        public Bitmap art;
        public boolean artSet;
        public boolean clear;
        public String origin = "bc";
    }

    public interface Listener {
        void onTrack(Track t);
    }

    private static final String[] ACTIONS = {
        "com.android.music.metachanged",
        "com.android.music.playstatechanged",
        "com.android.music.playbackcomplete",
        "com.android.music.queuechanged",
        "com.android.music.updateprogress",
        "com.netease.cloudmusic.metachanged",
        "com.netease.cloudmusic.playstatechanged",
        "com.netease.cloudmusic.playbackcomplete",
        "com.netease.cloudmusic.updateprogress",
        "com.netease.cloudmusic.lyric",
        "com.tencent.qqmusic.metachanged",
        "com.tencent.qqmusic.playstatechanged",
        "com.tencent.qqmusiccar.metachanged",
        "com.tencent.qqmusiccar.playstatechanged",
        "cn.kuwo.kwmusiccar.metachanged",
        "cn.kuwo.kwmusicauto.action.MEDIA_INFO",
        "com.kugou.android.metachanged",
        "com.luna.music.metachanged",
        "com.byd.music.metachanged",
        "com.byd.mediacenter.metachanged",
        "com.spotify.music.metadatachanged",
        "com.spotify.music.playbackstatechanged",
        "com.maxmpz.audioplayer.TRACK_CHANGED",
        "com.maxmpz.audioplayer.STATUS_CHANGED",
        "org.videolan.vlc.metachanged",
        "android.bluetooth.avrcp-controller.profile.action.TRACK_EVENT",
        "com.android.bluetooth.a2dpsink.action.METADATA_CHANGED",
        "com.android.music.bluetooth.metachanged"
    };

    private final Context ctx;
    private final Listener listener;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private boolean registered;
    private String btTitle, btArtist;

    public NowPlaying(Context c, Listener l) {
        ctx = c.getApplicationContext();
        listener = l;
    }

    public void start() {
        if (registered) return;
        IntentFilter f = new IntentFilter();
        for (int i = 0; i < ACTIONS.length; i++) f.addAction(ACTIONS[i]);
        try {
            ctx.registerReceiver(receiver, f);
            registered = true;
        } catch (Throwable ignored) { }
    }

    public void stop() {
        if (!registered) return;
        try { ctx.unregisterReceiver(receiver); } catch (Throwable ignored) { }
        registered = false;
    }

    private final BroadcastReceiver receiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent i) {
            try {
                if (i == null) return;
                String action = i.getAction();
                Bundle x = i.getExtras();
                if (action == null || x == null) return;
                if (AvrcpMeta.ACTION.equals(action) && Build.VERSION.SDK_INT >= 21 && handleAvrcp(x)) return;

                Track t = parseBroadcastExtras(action, x);
                if (t == null) return;
                emit(t);
            } catch (Throwable ignored) { }
        }
    };

    /** Pure helper to parse standard & Chinese music broadcast bundles (NetEase, QQ, Kuwo, BYD, AOSP). */
    public static Track parseBroadcastExtras(String action, Bundle x) {
        if (action == null || x == null) return null;
        Track t = new Track();
        t.title = str(x, "track", "title", "song", "songName", "song_name", "trackName",
                "name", "com.maxmpz.audioplayer.TRACK", "id3_title", "music_title", "TITLE");
        t.artist = str(x, "artist", "artistName", "artist_name", "singer", "singerName",
                "id3_artist", "music_artist", "ARTIST");
        t.album = str(x, "album", "albumName", "album_name", "id3_album", "music_album", "ALBUM");
        t.liveLyric = str(x, "lyric", "lrc", "currentLyric", "lyricLine", "LYRIC");
        if (x.containsKey("playing")) t.playing = bool(x.get("playing"));
        else if (x.containsKey("isPlaying")) t.playing = bool(x.get("isPlaying"));
        else if (x.containsKey("is_playing")) t.playing = bool(x.get("is_playing"));
        else if (x.containsKey("playstate")) t.playing = bool(x.get("playstate"));
        else if (x.containsKey("playState")) t.playing = bool(x.get("playState"));
        else if (x.containsKey("state")) t.playing = bool(x.get("state"));
        t.durationMs = num(x, "duration", "length", "total_time", "totalTime", "DURATION");
        t.positionMs = num(x, "position", "playbackPosition", "current_time", "curTime", "progress", "POSITION");
        if (t.durationMs > 0L && t.durationMs < 36000L) t.durationMs *= 1000L;
        if (t.positionMs > 0L && t.durationMs > 0L && t.positionMs < 36000L
                && t.durationMs >= 36000L && t.positionMs * 1000L <= t.durationMs) {
            t.positionMs *= 1000L;
        }
        t.source = sourceFromAction(action);
        if (t.title == null && t.artist == null && t.playing == null && t.liveLyric == null) return null;
        return t;
    }

    private boolean handleAvrcp(Bundle x) {
        Track t = new Track();
        t.origin = "bt";
        t.source = "蓝牙音乐";
        int got = AvrcpMeta.fill(x, t);
        if (got == 0) return false;
        if ((got & AvrcpMeta.META) != 0) {
            btTitle = t.title;
            btArtist = t.artist;
        } else {
            t.title = btTitle;
            t.artist = btArtist;
        }
        if (t.title == null && t.artist == null && t.playing == null) return true;
        emit(t);
        return true;
    }

    public static String sourceFromAction(String a) {
        if (a == null) return "车载音乐";
        String l = a.toLowerCase(Locale.US);
        if (l.contains("netease") || l.contains("cloudmusic")) return "网易云音乐";
        if (l.contains("qqmusic")) return "QQ音乐";
        if (l.contains("kuwo")) return "酷我音乐";
        if (l.contains("kugou")) return "酷狗音乐";
        if (l.contains("luna")) return "汽水音乐";
        if (l.contains("byd.")) return "比亚迪音乐";
        if (l.contains("bluetooth") || l.contains(".bt") || l.contains("avrcp") || l.contains("a2dp")) return "蓝牙音乐";
        if (l.contains("spotify")) return "Spotify";
        if (l.contains("maxmpz")) return "Poweramp";
        if (l.contains("vlc")) return "VLC";
        return "车载音乐";
    }

    private static String str(Bundle x, String... keys) {
        for (int i = 0; i < keys.length; i++) {
            Object o = x.get(keys[i]);
            if (o instanceof CharSequence) {
                String v = o.toString().trim();
                if (v.length() > 0 && !"Not Provided".equalsIgnoreCase(v) && !"unknown".equalsIgnoreCase(v)) {
                    return v;
                }
            }
        }
        return null;
    }

    private static long num(Bundle x, String... keys) {
        for (int i = 0; i < keys.length; i++) {
            Object o = x.get(keys[i]);
            if (o instanceof Number) return ((Number) o).longValue();
            if (o instanceof String) {
                try { return Long.parseLong(((String) o).trim()); } catch (Exception ignored) { }
            }
        }
        return -1L;
    }

    private static Boolean bool(Object o) {
        if (o instanceof Boolean) return (Boolean) o;
        if (o instanceof Number) {
            int v = ((Number) o).intValue();
            return v == 1 || v == 3;
        }
        if (o instanceof String) {
            String s = (String) o;
            return "true".equalsIgnoreCase(s) || "1".equals(s) || "playing".equalsIgnoreCase(s);
        }
        return null;
    }

    private void emit(final Track t) {
        if (listener == null) return;
        ui.post(new Runnable() {
            public void run() { listener.onTrack(t); }
        });
    }
}
