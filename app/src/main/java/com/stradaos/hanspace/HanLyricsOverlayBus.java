package com.stradaos.hanspace;

import android.os.SystemClock;

import java.util.Collections;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Zero-allocation in-process bus synchronizing live track metadata, playback anchor,
 * and parsed .lrc lyrics from {@link HanMusicLyricsView} to {@link HanFloatingCapsuleService}
 * so global desktop floating lyrics & the assistive ball stay frame-accurate in background.
 * Strict Java 8 / minSdk 16 compatible.
 */
public final class HanLyricsOverlayBus {

    public static final class TrackState {
        public final String title;
        public final String artist;
        public final String source;
        public final boolean playing;
        public final long posMs;
        public final long durMs;
        public final long anchorElapsedMs;
        public final int accentColor;
        public final List<ChinaCarMedia.LrcLine> lyrics;

        public TrackState(String title, String artist, String source, boolean playing,
                          long posMs, long durMs, long anchorElapsedMs, int accentColor,
                          List<ChinaCarMedia.LrcLine> lyrics) {
            this.title = title != null ? title : "";
            this.artist = artist != null ? artist : "";
            this.source = source != null ? source : "";
            this.playing = playing;
            this.posMs = Math.max(0L, posMs);
            this.durMs = Math.max(0L, durMs);
            this.anchorElapsedMs = anchorElapsedMs;
            this.accentColor = accentColor != 0 ? (accentColor | 0xFF000000) : HanSpace.CYAN;
            this.lyrics = lyrics != null ? lyrics : Collections.<ChinaCarMedia.LrcLine>emptyList();
        }

        public long estimatedPositionMs(long nowElapsedMs) {
            if (!playing) return posMs;
            long delta = Math.max(0L, nowElapsedMs - anchorElapsedMs);
            long raw = posMs + delta;
            if (durMs > 0L && raw > durMs) return durMs;
            return raw;
        }
    }

    public static final class LyricPair {
        public final String currentLine;
        public final String nextLine;
        public final int activeIndex;

        public LyricPair(String currentLine, String nextLine, int activeIndex) {
            this.currentLine = currentLine != null ? currentLine : "";
            this.nextLine = nextLine != null ? nextLine : "";
            this.activeIndex = activeIndex;
        }
    }

    public interface Listener {
        void onTrackStateChanged(TrackState state);
    }

    private static final CopyOnWriteArrayList<Listener> LISTENERS = new CopyOnWriteArrayList<Listener>();
    private static volatile TrackState current = new TrackState("", "", "", false, 0L, 0L, 0L, HanSpace.CYAN, Collections.<ChinaCarMedia.LrcLine>emptyList());

    private HanLyricsOverlayBus() { }

    public static void addListener(Listener l) {
        if (l != null && !LISTENERS.contains(l)) LISTENERS.add(l);
    }

    public static void removeListener(Listener l) {
        if (l != null) LISTENERS.remove(l);
    }

    public static TrackState getCurrent() {
        return current;
    }

    public static void publish(String title, String artist, String source, boolean playing,
                               long posMs, long durMs, int accentColor,
                               List<ChinaCarMedia.LrcLine> lyrics) {
        long now = 0L;
        try { now = SystemClock.elapsedRealtime(); } catch (Throwable ignored) { now = System.currentTimeMillis(); }
        TrackState next = new TrackState(title, artist, source, playing, posMs, durMs, now, accentColor, lyrics);
        current = next;
        for (int i = 0; i < LISTENERS.size(); i++) {
            try { LISTENERS.get(i).onTrackStateChanged(next); } catch (Throwable ignored) { }
        }
    }

    public static void resetForTest() {
        current = new TrackState("", "", "", false, 0L, 0L, 0L, HanSpace.CYAN, Collections.<ChinaCarMedia.LrcLine>emptyList());
    }

    /** Pure JVM-testable helper: binary-searches active and upcoming synced lyric lines. */
    public static LyricPair resolveCurrentAndNextLine(List<ChinaCarMedia.LrcLine> lines, long posMs) {
        if (lines == null || lines.isEmpty()) return new LyricPair("", "", -1);
        long safePos = Math.max(0L, posMs);
        int lo = 0;
        int hi = lines.size() - 1;
        int ans = 0;
        if (safePos < lines.get(0).timeMs) {
            String first = lines.get(0).text != null ? lines.get(0).text : "";
            String second = lines.size() > 1 && lines.get(1).text != null ? lines.get(1).text : "";
            return new LyricPair(first, second, 0);
        }
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            if (lines.get(mid).timeMs <= safePos) {
                ans = mid;
                lo = mid + 1;
            } else {
                hi = mid - 1;
            }
        }
        String cur = lines.get(ans).text != null ? lines.get(ans).text : "";
        String nxt = (ans + 1 < lines.size() && lines.get(ans + 1).text != null) ? lines.get(ans + 1).text : "";
        return new LyricPair(cur, nxt, ans);
    }
}
