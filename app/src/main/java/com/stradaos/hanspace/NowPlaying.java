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

                Track t = new Track();
                t.title = str(x, "track", "title", "song", "name", "com.maxmpz.audioplayer.TRACK", "id3_title", "music_title", "TITLE");
                t.artist = str(x, "artist", "singer", "id3_artist", "music_artist", "ARTIST");
                t.album = str(x, "album", "id3_album", "music_album", "ALBUM");
                if (x.containsKey("playing")) t.playing = bool(x.get("playing"));
                else if (x.containsKey("isPlaying")) t.playing = bool(x.get("isPlaying"));
                else if (x.containsKey("playstate")) t.playing = bool(x.get("playstate"));
                t.durationMs = num(x, "duration", "length", "total_time", "DURATION");
                t.positionMs = num(x, "position", "playbackPosition", "current_time", "POSITION");
                if (t.durationMs > 0L && t.durationMs < 36000L) t.durationMs *= 1000L;
                if (t.positionMs > 0L && t.durationMs > 0L && t.positionMs < 36000L
                        && t.durationMs >= 36000L && t.positionMs * 1000L <= t.durationMs) {
                    t.positionMs *= 1000L;
                }
                t.source = sourceFromAction(action);
                if (t.title == null && t.artist == null && t.playing == null) return;
                emit(t);
            } catch (Throwable ignored) { }
        }
    };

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

    private static String sourceFromAction(String a) {
        String l = a.toLowerCase(Locale.US);
        if (l.contains("bluetooth") || l.contains(".bt") || l.contains("avrcp") || l.contains("a2dp")) return "蓝牙音乐";
        if (l.contains("spotify")) return "Spotify";
        if (l.contains("maxmpz")) return "Poweramp";
        if (l.contains("vlc")) return "VLC";
        return "车载音乐";
    }

    private static String str(Bundle x, String... keys) {
        for (int i = 0; i < keys.length; i++) {
            Object o = x.get(keys[i]);
            if (o instanceof String) {
                String v = ((String) o).trim();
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
