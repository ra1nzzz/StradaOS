package com.stradaos.hanspace;

import android.annotation.TargetApi;
import android.content.ComponentName;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.AudioManager;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSession;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Android 5+ active MediaSession observer for HanSpace music & lyrics sync.
 * Features:
 * - Smart scoring across multiple active sessions (prefers playing + titled China music apps)
 * - Direct MediaSession.Token & notification metadata/artwork/status-bar-lyric fallback via {@link MediaListener}
 * - Album art URI async fetch (http/https/content) for players like NetEase Car that omit inline bitmaps
 * - Zero-permission Shizuku {@code dumpsys media_session} fallback when DiLink blocks NotificationListenerService
 * Pure Java 8 / minSdk 16 compatible.
 */
@TargetApi(21)
public class MediaWatcher {
    private static final String[] KNOWN_MUSIC_PKGS = {
        "com.netease.cloudmusic.iot",
        "com.netease.cloudmusic",
        "com.netease.cloudmusic.car",
        "com.luna.music.car",
        "com.luna.music",
        "com.tencent.qqmusiccar",
        "com.tencent.qqmusic",
        "cn.kuwo.kwmusiccar",
        "cn.kuwo.player",
        "com.kugou.android.auto",
        "com.kugou.android",
        "com.ximalaya.ting.android.car",
        "com.byd.music",
        "com.byd.mediacenter",
        "com.byd.btmusic",
        "com.byd.avc.music",
        "com.spotify.music",
        "com.apple.android.music"
    };

    private static final Pattern STATE_NUM_PAT = Pattern.compile("state=(?:[A-Z_]+\\()?(\\d+)");
    private static final Pattern POS_NUM_PAT = Pattern.compile("position=(-?\\d+)");

    private static volatile MediaWatcher instance;
    private final Context ctx;
    private final NowPlaying.Listener listener;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private MediaSessionManager msm;
    private MediaController current;
    private volatile boolean stopped;
    private final List<MediaController> all = new ArrayList<MediaController>();
    private final List<MediaController.Callback> allCb = new ArrayList<MediaController.Callback>();

    private volatile String lastArtUriFetched = "";
    private volatile long lastShizukuPollMs = 0L;
    private volatile boolean shizukuPollInFlight = false;
    private volatile String lastNotifPkg = "";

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

    public static boolean isKnownMusicPackage(String pkg) {
        if (pkg == null || pkg.length() == 0) return false;
        String l = pkg.toLowerCase(Locale.US);
        for (int i = 0; i < KNOWN_MUSIC_PKGS.length; i++) {
            if (l.equals(KNOWN_MUSIC_PKGS[i])) return true;
        }
        return l.contains("cloudmusic") || l.contains("qqmusic") || l.contains("kuwo")
                || l.contains("kugou") || l.contains("luna.music") || l.contains("byd.music")
                || l.contains("byd.btmusic") || l.contains("mediacenter");
    }

    public static String friendlySourceName(Context ctx, String pkg) {
        if (pkg == null || pkg.length() == 0) return "车载音乐";
        String l = pkg.toLowerCase(Locale.US);
        if (l.contains("netease") || l.contains("cloudmusic")) return "网易云音乐";
        if (l.contains("luna.music")) return "汽水音乐";
        if (l.contains("qqmusic")) return "QQ音乐";
        if (l.contains("kuwo")) return "酷我音乐";
        if (l.contains("kugou")) return "酷狗音乐";
        if (l.contains("ximalaya")) return "喜马拉雅";
        if (l.contains("btmusic") || l.contains("bluetooth")) return "蓝牙音乐";
        if (l.contains("byd.")) return "比亚迪音乐";
        if (ctx != null) {
            try {
                return String.valueOf(ctx.getPackageManager().getApplicationLabel(
                        ctx.getPackageManager().getApplicationInfo(pkg, 0)));
            } catch (Throwable ignored) { }
        }
        return pkg;
    }

    /**
     * Attempts silent auto-enable of MediaListener via WRITE_SECURE_SETTINGS or Shizuku.
     * Returns true if immediately granted via WRITE_SECURE_SETTINGS or Shizuku command dispatched.
     */
    public static boolean tryAutoEnableNotificationAccess(final Context ctx, final Runnable onReady) {
        if (ctx == null) return false;
        if (hasNotificationAccess(ctx)) {
            kick(ctx);
            MediaListener.syncActiveNotifications();
            if (onReady != null) onReady.run();
            return true;
        }
        if (BydAdbKeeper.ensureNotificationListenerEnabled(ctx)) {
            kick(ctx);
            MediaListener.syncActiveNotifications();
            if (onReady != null) onReady.run();
            return true;
        }
        if (BydShizukuBridge.isReady(ctx)) {
            final Context app = ctx.getApplicationContext();
            final String comp = app.getPackageName() + "/com.stradaos.hanspace.MediaListener";
            new Thread(new Runnable() {
                @Override
                public void run() {
                    BydShizukuBridge.execShell("cmd notification allow_listener " + comp);
                    BydShizukuBridge.ShellResult cur = BydShizukuBridge.execShell("settings get secure enabled_notification_listeners");
                    String merged = BydAdbKeeper.mergeNotificationListenerList(
                            cur.exitCode == 0 && !"null".equalsIgnoreCase(cur.output) ? cur.output : "", comp);
                    BydShizukuBridge.execShell("settings put secure enabled_notification_listeners " + merged);
                    new Handler(Looper.getMainLooper()).post(new Runnable() {
                        @Override
                        public void run() {
                            kick(app);
                            MediaListener.syncActiveNotifications();
                            if (onReady != null) onReady.run();
                        }
                    });
                }
            }, "HanMediaAllow").start();
            return true;
        }
        return false;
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

    /** Called by {@link MediaListener} when a media notification exposes EXTRA_MEDIA_SESSION. */
    static void attachTokenFromNotification(final MediaSession.Token token, final String pkg) {
        final MediaWatcher w = instance;
        if (w == null || token == null || w.stopped || Build.VERSION.SDK_INT < 21) return;
        w.ui.post(new Runnable() {
            @Override
            public void run() {
                if (w.stopped) return;
                try {
                    MediaController mc = new MediaController(w.ctx, token);
                    if (w.current == null
                            || (!hasTitle(w.current) && hasTitle(mc))
                            || (!playing(w.current) && playing(mc))
                            || (same(w.current, mc))) {
                        w.switchTo(mc);
                    }
                } catch (Throwable ignored) { }
            }
        });
    }

    /** Called by {@link MediaListener} with fallback metadata/art/lyric parsed from media notifications. */
    static void onNotificationTrack(final String pkg, final String rawTitle, final String rawArtist,
                                    final String rawAlbum, final Bitmap art, final String liveLyric,
                                    final boolean ongoing) {
        final MediaWatcher w = instance;
        if (w == null || w.stopped) return;
        w.ui.post(new Runnable() {
            @Override
            public void run() {
                if (w.stopped || w.listener == null) return;
                boolean currentHasTitle = w.current != null && hasTitle(w.current);
                boolean samePkgAsCurrent = w.current != null && pkg != null && pkg.equals(w.current.getPackageName());

                // Always forward live status-bar lyric line (e.g., NetEase tickerText) without clobbering title.
                if (liveLyric != null && liveLyric.length() > 0 && currentHasTitle) {
                    NowPlaying.Track lt = new NowPlaying.Track();
                    lt.origin = "ms";
                    lt.liveLyric = liveLyric;
                    if (art != null && !hasArt(w.current)) {
                        lt.art = art;
                        lt.artSet = true;
                    }
                    w.listener.onTrack(lt);
                    return;
                }

                // If active MediaSession lacks title (or doesn't exist), emit full notification track!
                if (!currentHasTitle || (samePkgAsCurrent && !hasTitle(w.current))) {
                    String[] ta = splitTitleArtistIfCombined(rawTitle, rawArtist);
                    if ((ta[0] == null || ta[0].length() == 0) && (liveLyric == null || liveLyric.length() == 0)) {
                        return;
                    }
                    w.lastNotifPkg = pkg != null ? pkg : "";
                    NowPlaying.Track t = new NowPlaying.Track();
                    t.origin = "nl";
                    t.source = friendlySourceName(w.ctx, pkg);
                    t.title = ta[0];
                    t.artist = ta[1];
                    t.album = rawAlbum;
                    t.liveLyric = liveLyric;
                    if (art != null) {
                        t.art = art;
                        t.artSet = true;
                    }
                    boolean audioOn = isAudioMusicActive(w.ctx);
                    t.playing = Boolean.valueOf(audioOn || ongoing);
                    w.listener.onTrack(t);
                } else if (samePkgAsCurrent && art != null && !hasArt(w.current)) {
                    NowPlaying.Track at = new NowPlaying.Track();
                    at.origin = "ms";
                    at.art = art;
                    at.artSet = true;
                    w.listener.onTrack(at);
                }
            }
        });
    }

    static void onNotificationRemoved(final String pkg) {
        final MediaWatcher w = instance;
        if (w == null || w.stopped) return;
        w.ui.post(new Runnable() {
            @Override
            public void run() {
                if (w.stopped || w.listener == null) return;
                if (w.current == null && pkg != null && pkg.equals(w.lastNotifPkg) && !isAudioMusicActive(w.ctx)) {
                    w.lastNotifPkg = "";
                    NowPlaying.Track t = new NowPlaying.Track();
                    t.origin = "nl";
                    t.playing = Boolean.FALSE;
                    w.listener.onTrack(t);
                }
            }
        });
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
            MediaListener.syncActiveNotifications();
            return true;
        } catch (Throwable e) {
            return false;
        }
    }

    /** Re-queries active sessions & notifications (call from onResume after returning from music apps). */
    public void refresh() {
        if (stopped) return;
        boolean ok = start();
        if (!ok || current == null || !hasTitle(current)) {
            MediaListener.syncActiveNotifications();
            pollShizukuMediaSessionIfNeeded(true);
        }
    }

    /**
     * Lightweight fallback using Shizuku {@code dumpsys media_session} when NotificationListenerService
     * is not granted or blocked by BYD DiLink, so NetEase Cloud Music title/artist/lyrics still work.
     */
    public void pollShizukuMediaSessionIfNeeded(boolean force) {
        if (stopped || listener == null) return;
        if (current != null && hasTitle(current)) return;
        if (!BydShizukuBridge.isReady(ctx)) return;
        if (!force && !isAudioMusicActive(ctx)) return;
        long now = SystemClock.elapsedRealtime();
        if (!force && now - lastShizukuPollMs < 3000L) return;
        if (shizukuPollInFlight) return;
        lastShizukuPollMs = now;
        shizukuPollInFlight = true;
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    BydShizukuBridge.ShellResult r = BydShizukuBridge.execShell("dumpsys media_session");
                    if (r.exitCode == 0 && r.output.length() > 0) {
                        final NowPlaying.Track parsed = parseDumpsysMediaSession(r.output);
                        if (parsed != null && !stopped) {
                            ui.post(new Runnable() {
                                @Override
                                public void run() {
                                    if (!stopped && listener != null && (current == null || !hasTitle(current))) {
                                        listener.onTrack(parsed);
                                    }
                                }
                            });
                        }
                    }
                } catch (Throwable ignored) {
                } finally {
                    shizukuPollInFlight = false;
                }
            }
        }, "HanShizukuMedia").start();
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
        if (which == 1) return commandAction("next");
        if (which == -1) return commandAction("previous");
        return commandAction("toggle");
    }

    /** Explicit MediaController transport dispatch ("play", "pause", "toggle", "next", "previous"). */
    public boolean commandAction(String action) {
        MediaController c = current;
        if (c == null) return false;
        try {
            MediaController.TransportControls tc = c.getTransportControls();
            if (tc == null) return false;
            if ("next".equals(action)) {
                tc.skipToNext();
            } else if ("previous".equals(action)) {
                tc.skipToPrevious();
            } else if ("play".equals(action)) {
                tc.play();
            } else if ("pause".equals(action)) {
                tc.pause();
            } else {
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
            return st != null && (st.getState() == PlaybackState.STATE_PLAYING
                    || st.getState() == PlaybackState.STATE_BUFFERING);
        } catch (Throwable e) {
            return false;
        }
    }

    private static boolean hasTitle(MediaController m) {
        if (m == null) return false;
        try {
            MediaMetadata md = m.getMetadata();
            if (md == null) return false;
            String t = nonBlank(md.getString(MediaMetadata.METADATA_KEY_TITLE));
            if (t == null) t = nonBlank(md.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE));
            return t != null;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean hasArt(MediaController m) {
        if (m == null) return false;
        try {
            MediaMetadata md = m.getMetadata();
            if (md == null) return false;
            return md.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART) != null
                    || md.getBitmap(MediaMetadata.METADATA_KEY_ART) != null
                    || md.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON) != null;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean same(MediaController a, MediaController b) {
        return a != null && b != null && a.getSessionToken().equals(b.getSessionToken());
    }

    private static boolean isAudioMusicActive(Context ctx) {
        if (ctx == null) return false;
        try {
            AudioManager am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
            return am != null && am.isMusicActive();
        } catch (Throwable ignored) {
            return false;
        }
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
                    if (st != null && (st.getState() == PlaybackState.STATE_PLAYING
                            || st.getState() == PlaybackState.STATE_BUFFERING)
                            && (current == null || (!same(current, m) && !playing(current)))) {
                        switchTo(m);
                    }
                }

                @Override
                public void onMetadataChanged(MediaMetadata metadata) {
                    if (metadata != null && hasTitle(m)
                            && (current == null || (!same(current, m) && (!playing(current) || !hasTitle(current))))) {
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
        int bestScore = -1;
        if (list != null) {
            for (int i = 0; i < list.size(); i++) {
                MediaController m = list.get(i);
                if (m == null) continue;
                int score = 0;
                if (playing(m)) score += 100;
                if (hasTitle(m)) score += 40;
                if (isKnownMusicPackage(m.getPackageName())) score += 20;
                if (same(m, current)) score += 5;
                if (score > bestScore) {
                    bestScore = score;
                    best = m;
                }
            }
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
            String pkg = current.getPackageName();
            t.source = friendlySourceName(ctx, pkg);
            MediaMetadata m = current.getMetadata();
            String artUri = null;
            if (m != null) {
                String rawTitle = nonBlank(m.getString(MediaMetadata.METADATA_KEY_TITLE));
                if (rawTitle == null) rawTitle = nonBlank(m.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE));

                String rawArtist = nonBlank(m.getString(MediaMetadata.METADATA_KEY_ARTIST));
                if (rawArtist == null) rawArtist = nonBlank(m.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST));
                if (rawArtist == null) rawArtist = nonBlank(m.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE));
                if (rawArtist == null) rawArtist = nonBlank(m.getString(MediaMetadata.METADATA_KEY_WRITER));
                if (rawArtist == null) rawArtist = nonBlank(m.getString(MediaMetadata.METADATA_KEY_AUTHOR));
                if (rawArtist == null) rawArtist = nonBlank(m.getString(MediaMetadata.METADATA_KEY_DISPLAY_DESCRIPTION));

                String[] split = splitTitleArtistIfCombined(rawTitle, rawArtist);
                t.title = split[0];
                t.artist = split[1];
                t.album = nonBlank(m.getString(MediaMetadata.METADATA_KEY_ALBUM));
                long d = m.getLong(MediaMetadata.METADATA_KEY_DURATION);
                if (d > 0) t.durationMs = d;

                Bitmap art = m.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART);
                if (art == null) art = m.getBitmap(MediaMetadata.METADATA_KEY_ART);
                if (art == null) art = m.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON);
                t.art = art;
                t.artSet = art != null;

                if (art == null) {
                    artUri = nonBlank(m.getString(MediaMetadata.METADATA_KEY_ALBUM_ART_URI));
                    if (artUri == null) artUri = nonBlank(m.getString(MediaMetadata.METADATA_KEY_ART_URI));
                    if (artUri == null) artUri = nonBlank(m.getString(MediaMetadata.METADATA_KEY_DISPLAY_ICON_URI));
                }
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
            if (artUri != null && !artUri.equals(lastArtUriFetched)) {
                fetchArtworkUriAsync(artUri, t.title);
            }
        }
        if (listener != null) listener.onTrack(t);
    }

    private void fetchArtworkUriAsync(final String uriStr, final String expectedTitle) {
        lastArtUriFetched = uriStr;
        new Thread(new Runnable() {
            @Override
            public void run() {
                Bitmap bmp = null;
                try {
                    if (uriStr.startsWith("http://") || uriStr.startsWith("https://")) {
                        Net.init(ctx);
                        String url = uriStr.startsWith("http://") ? ("https://" + uriStr.substring(7)) : uriStr;
                        byte[] data = Net.get(url, 8000);
                        if (data != null && data.length > 0) {
                            bmp = BitmapFactory.decodeByteArray(data, 0, data.length);
                        }
                    } else if (uriStr.startsWith("content://") || uriStr.startsWith("file://")) {
                        InputStream in = ctx.getContentResolver().openInputStream(Uri.parse(uriStr));
                        if (in != null) {
                            try {
                                bmp = BitmapFactory.decodeStream(in);
                            } finally {
                                try { in.close(); } catch (Throwable ignored) { }
                            }
                        }
                    }
                } catch (Throwable ignored) { }
                final Bitmap finalBmp = bmp;
                if (finalBmp != null && !stopped) {
                    ui.post(new Runnable() {
                        @Override
                        public void run() {
                            if (stopped || listener == null) return;
                            NowPlaying.Track at = new NowPlaying.Track();
                            at.origin = "ms";
                            at.title = expectedTitle;
                            at.art = finalBmp;
                            at.artSet = true;
                            listener.onTrack(at);
                        }
                    });
                }
            }
        }, "HanArtUri").start();
    }

    // ── Pure JVM-testable helpers ──

    /**
     * Splits combined "Title - Artist" metadata when artist is empty (common in Chinese car players).
     */
    public static String[] splitTitleArtistIfCombined(String rawTitle, String rawArtist) {
        String title = nonBlank(rawTitle);
        String artist = nonBlank(rawArtist);
        if (title != null && artist == null) {
            int sep = title.indexOf(" - ");
            if (sep > 0 && sep + 3 < title.length()) {
                String left = title.substring(0, sep).trim();
                String right = title.substring(sep + 3).trim();
                if (left.length() > 0 && right.length() > 0) {
                    return new String[]{left, right};
                }
            }
        }
        return new String[]{title, artist};
    }

    /**
     * Pure JVM-testable parser for Android {@code dumpsys media_session} output.
     * Picks the best active session (playing + non-empty metadata > known music pkg > active).
     */
    public static NowPlaying.Track parseDumpsysMediaSession(String dump) {
        if (dump == null || dump.length() == 0) return null;
        String[] lines = dump.split("\\r\\n|\\r|\\n");

        NowPlaying.Track bestTrack = null;
        int bestScore = -1;

        String curPkg = null;
        boolean curActive = false;
        int curState = -1;
        long curPos = -1L;
        String curDesc = null;

        for (int i = 0; i <= lines.length; i++) {
            String line = i < lines.length ? lines[i] : "";
            String trim = line.trim();
            boolean isSessionBoundary = (i == lines.length)
                    || (line.startsWith("  ") && !line.startsWith("    ")
                    && trim.contains("/") && trim.contains("(userId="));

            if (isSessionBoundary) {
                if (curPkg != null && (curActive || curDesc != null)) {
                    NowPlaying.Track cand = buildTrackFromDump(curPkg, curActive, curState, curPos, curDesc);
                    if (cand != null) {
                        int score = 0;
                        if (Boolean.TRUE.equals(cand.playing)) score += 100;
                        if (curActive) score += 30;
                        if (cand.title != null && cand.title.length() > 0) score += 50;
                        if (isKnownMusicPackage(curPkg)) score += 20;
                        if (score > bestScore) {
                            bestScore = score;
                            bestTrack = cand;
                        }
                    }
                }
                if (i == lines.length) break;
                curPkg = null;
                curActive = false;
                curState = -1;
                curPos = -1L;
                curDesc = null;
                int slash = trim.indexOf('/');
                if (slash > 0) curPkg = trim.substring(0, slash).trim();
                continue;
            }

            if (trim.startsWith("package=")) {
                curPkg = trim.substring("package=".length()).trim();
            } else if (trim.startsWith("active=")) {
                curActive = "true".equalsIgnoreCase(trim.substring("active=".length()).trim());
            } else if (trim.startsWith("state=PlaybackState")) {
                Matcher sm = STATE_NUM_PAT.matcher(trim);
                if (sm.find()) {
                    try { curState = Integer.parseInt(sm.group(1)); } catch (Throwable ignored) { }
                }
                Matcher pm = POS_NUM_PAT.matcher(trim);
                if (pm.find()) {
                    try { curPos = Long.parseLong(pm.group(1)); } catch (Throwable ignored) { }
                }
            } else if (trim.startsWith("metadata:")) {
                int idx = trim.indexOf("description=");
                if (idx >= 0) {
                    curDesc = trim.substring(idx + "description=".length()).trim();
                }
            }
        }
        return bestTrack;
    }

    private static NowPlaying.Track buildTrackFromDump(String pkg, boolean active, int state, long pos, String desc) {
        String title = null;
        String artist = null;
        String album = null;
        if (desc != null && desc.length() > 0 && !"null".equalsIgnoreCase(desc)) {
            String[] parts = desc.split(", ", 3);
            if (parts.length >= 1) title = cleanDumpField(parts[0]);
            if (parts.length >= 2) artist = cleanDumpField(parts[1]);
            if (parts.length >= 3) album = cleanDumpField(parts[2]);
            String[] split = splitTitleArtistIfCombined(title, artist);
            title = split[0];
            artist = split[1];
        }
        if (title == null && !active) return null;
        if (title == null && state != 3 && state != 6) return null;

        NowPlaying.Track t = new NowPlaying.Track();
        t.origin = "sz";
        t.source = friendlySourceName(null, pkg);
        t.title = title;
        t.artist = artist;
        t.album = album;
        if (state >= 0) {
            t.playing = Boolean.valueOf(state == 3 || state == 6);
        }
        if (pos >= 0L) t.positionMs = pos;
        return t;
    }

    private static String cleanDumpField(String s) {
        if (s == null) return null;
        String v = s.trim();
        if (v.length() == 0 || "null".equalsIgnoreCase(v) || "unknown".equalsIgnoreCase(v)) return null;
        return v;
    }

    private static String nonBlank(String s) {
        if (s == null) return null;
        String v = s.trim();
        if (v.length() == 0 || "null".equalsIgnoreCase(v) || "unknown".equalsIgnoreCase(v)) return null;
        return v;
    }
}

