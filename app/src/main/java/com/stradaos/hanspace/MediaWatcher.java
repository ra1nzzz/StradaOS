package com.stradaos.hanspace;

import android.annotation.TargetApi;
import android.content.ComponentName;
import android.content.Context;
import android.graphics.Bitmap;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import java.util.ArrayList;
import java.util.List;

/**
 * Android 5+ active MediaSession observer for HanSpace music & lyrics sync.
 * Pure Java 8 / zero third-party headunit vendor hacks.
 */
@TargetApi(21)
public class MediaWatcher {
    private static volatile MediaWatcher instance;
    private final Context ctx;
    private final NowPlaying.Listener listener;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private MediaSessionManager msm;
    private MediaController current;
    private volatile boolean stopped;
    private final List<MediaController> all = new ArrayList<MediaController>();
    private final List<MediaController.Callback> allCb = new ArrayList<MediaController.Callback>();

    public MediaWatcher(Context c, NowPlaying.Listener l) {
        ctx = c.getApplicationContext();
        listener = l;
        instance = this;
    }

    static void kick(Context c) {
        MediaWatcher w = instance;
        if (w != null) w.start();
    }

    public static boolean hasNotificationAccess(Context c) {
        if (c == null) return false;
        try {
            String flat = android.provider.Settings.Secure.getString(
                c.getContentResolver(), "enabled_notification_listeners");
            return flat != null && flat.contains(c.getPackageName());
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static boolean seekActiveTo(long posMs) {
        MediaWatcher w = instance;
        if (w == null || w.current == null) return false;
        try {
            w.current.getTransportControls().seekTo(Math.max(0L, posMs));
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    public boolean start() {
        stopped = false;
        try {
            msm = (MediaSessionManager) ctx.getSystemService(Context.MEDIA_SESSION_SERVICE);
            if (msm == null) return false;
            ComponentName cn = new ComponentName(ctx, MediaListener.class);
            msm.removeOnActiveSessionsChangedListener(sessions);
            msm.addOnActiveSessionsChangedListener(sessions, cn);
            pick(msm.getActiveSessions(cn));
            return true;
        } catch (Throwable e) {
            return false;
        }
    }

    public void stop() {
        stopped = true;
        ui.removeCallbacksAndMessages(null);
        try { if (msm != null) msm.removeOnActiveSessionsChangedListener(sessions); } catch (Throwable ignored) { }
        if (current != null) try { current.unregisterCallback(cb); } catch (Throwable ignored) { }
        current = null;
        watchAll(null);
        if (instance == this) instance = null;
    }

    public boolean hasSession() { return current != null; }

    /** Controls: 1 = next, -1 = previous, 0 = play/pause. Returns false when no active session. */
    public boolean command(int which) {
        MediaController c = current;
        if (c == null) return false;
        try {
            MediaController.TransportControls tc = c.getTransportControls();
            if (which == 1) tc.skipToNext();
            else if (which == -1) tc.skipToPrevious();
            else {
                PlaybackState st = c.getPlaybackState();
                if (st != null && st.getState() == PlaybackState.STATE_PLAYING) tc.pause();
                else tc.play();
            }
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean playing(MediaController m) {
        try {
            PlaybackState st = m.getPlaybackState();
            return st != null && (st.getState() == PlaybackState.STATE_PLAYING || st.getState() == PlaybackState.STATE_BUFFERING);
        } catch (Throwable e) {
            return false;
        }
    }

    private static boolean same(MediaController a, MediaController b) {
        return a != null && b != null && a.getSessionToken().equals(b.getSessionToken());
    }

    private void watchAll(List<MediaController> list) {
        for (int i = 0; i < all.size(); i++) {
            try { all.get(i).unregisterCallback(allCb.get(i)); } catch (Throwable ignored) { }
        }
        all.clear();
        allCb.clear();
        if (list == null) return;
        for (int i = 0; i < list.size(); i++) {
            final MediaController m = list.get(i);
            MediaController.Callback c = new MediaController.Callback() {
                @Override
                public void onPlaybackStateChanged(PlaybackState st) {
                    if (st != null && st.getState() == PlaybackState.STATE_PLAYING
                            && (current == null || (!same(current, m) && !playing(current)))) {
                        switchTo(m);
                    }
                }
            };
            try {
                m.registerCallback(c, ui);
                all.add(m);
                allCb.add(c);
            } catch (Throwable ignored) { }
        }
    }

    private void switchTo(MediaController best) {
        if (same(current, best)) { emit(); return; }
        if (current != null) try { current.unregisterCallback(cb); } catch (Throwable ignored) { }
        current = best;
        if (current != null) {
            try { current.registerCallback(cb, ui); } catch (Throwable ignored) { }
        }
        emit();
    }

    private final MediaSessionManager.OnActiveSessionsChangedListener sessions =
        new MediaSessionManager.OnActiveSessionsChangedListener() {
            @Override
            public void onActiveSessionsChanged(List<MediaController> list) { pick(list); }
        };

    private void pick(List<MediaController> list) {
        if (stopped) return;
        watchAll(list);
        MediaController best = null;
        if (list != null) {
            for (int i = 0; i < list.size(); i++) {
                MediaController m = list.get(i);
                if (playing(m)) { best = m; break; }
            }
            if (best == null && current != null) {
                for (int i = 0; i < list.size(); i++) {
                    if (same(list.get(i), current)) { best = list.get(i); break; }
                }
            }
            if (best == null && !list.isEmpty()) best = list.get(0);
        }
        switchTo(best);
    }

    private final MediaController.Callback cb = new MediaController.Callback() {
        @Override public void onMetadataChanged(MediaMetadata m) { if (!stopped) emit(); }
        @Override public void onPlaybackStateChanged(PlaybackState s) { if (!stopped) emit(); }
        @Override public void onSessionDestroyed() { if (!stopped) start(); }
    };

    private void emit() {
        if (stopped) return;
        final NowPlaying.Track t = new NowPlaying.Track();
        t.origin = "ms";
        if (current == null) {
            t.clear = true;
            t.artSet = true;
        } else {
            try {
                t.source = String.valueOf(ctx.getPackageManager().getApplicationLabel(
                    ctx.getPackageManager().getApplicationInfo(current.getPackageName(), 0)));
            } catch (Throwable e) {
                t.source = current.getPackageName();
            }
            MediaMetadata m = current.getMetadata();
            if (m != null) {
                t.title = m.getString(MediaMetadata.METADATA_KEY_TITLE);
                if (t.title == null) t.title = m.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE);
                t.artist = m.getString(MediaMetadata.METADATA_KEY_ARTIST);
                if (t.artist == null) t.artist = m.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE);
                t.album = m.getString(MediaMetadata.METADATA_KEY_ALBUM);
                long d = m.getLong(MediaMetadata.METADATA_KEY_DURATION);
                if (d > 0) t.durationMs = d;
                Bitmap art = m.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART);
                if (art == null) art = m.getBitmap(MediaMetadata.METADATA_KEY_ART);
                if (art == null) art = m.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON);
                t.art = art;
                t.artSet = true;
            }
            PlaybackState st = current.getPlaybackState();
            if (st != null) {
                t.playing = st.getState() == PlaybackState.STATE_PLAYING
                    || st.getState() == PlaybackState.STATE_BUFFERING;
                long pos = st.getPosition();
                if (pos >= 0) {
                    if (Boolean.TRUE.equals(t.playing) && st.getLastPositionUpdateTime() > 0) {
                        pos += (long) ((SystemClock.elapsedRealtime() - st.getLastPositionUpdateTime()) * st.getPlaybackSpeed());
                    }
                    t.positionMs = pos;
                }
            }
        }
        if (listener != null) listener.onTrack(t);
    }
}
