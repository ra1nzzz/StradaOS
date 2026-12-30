package com.stradaos.launcher;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.SystemClock;
import android.text.TextUtils;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Flagship HanSpace 2.0 right-column frosted-glass music player card featuring
 * ambient album-cover glow, ocean-whale vinyl placeholder, slim gradient progress bar,
 * 5-line smoothly interpolated synced lyrics canvas, 14-bar fluid ocean spectrum fallback,
 * and built-in looping demo preview mode. Compatible with API 16+ / Java 8.
 */
public class HanMusicLyricsView extends LinearLayout {
    private static final int DEFAULT_ACCENT = 0xFF3366FF;
    private static final long DEMO_DURATION_MS = 68000L;
    private static final String DEMO_TITLE = "海风与鲸歌";
    private static final String DEMO_ARTIST = "深蓝领航员 · Demo";
    private static final String DEMO_SOURCE = "演示试听";

    public interface AmbientColorListener {
        void onAmbientColor(int color);
    }

    public interface Host {
        void onMediaKey(int keyCode);
        void onOpenMusicApp();
        void onAmbientColor(int color);
    }

    private Host host;
    private AmbientColorListener ambientListener;

    private boolean lightMode;
    private int accentColor = DEFAULT_ACCENT;
    private int extractedAmbient = DEFAULT_ACCENT;

    // Real track snapshot (retained while demo mode temporarily overrides display).
    private String realTitle = "";
    private String realArtist = "";
    private String realSource = "";
    private Bitmap realArt;
    private boolean realPlaying;
    private long realPosMs;
    private long realDurMs;
    private long realPosAnchorElapsed;
    private String activeFetchKey = "";
    private List<ChinaCarMedia.LrcLine> realLyrics = Collections.emptyList();

    // Demo preview state.
    private boolean demoActive;
    private boolean demoPlaying;
    private long demoPosAnchorMs;
    private long demoAnchorElapsed;
    private List<ChinaCarMedia.LrcLine> demoLyrics = Collections.emptyList();

    // UI views.
    private LinearLayout sourcePill;
    private View sourceDot;
    private TextView sourceTv;
    private TextView demoChipTv;
    private TextView openAppTv;
    private CoverGlowView coverView;
    private TextView titleTv;
    private TextView artistTv;
    private GlassControlButton prevBtn;
    private GlassControlButton playBtn;
    private GlassControlButton nextBtn;
    private GradientProgressView progressView;
    private TextView posTimeTv;
    private TextView durTimeTv;
    private SyncedLyricsCanvas lyricsCanvas;

    private long lastTimeLabelSec = -1L;
    private long lastDurLabelSec = -1L;

    public HanMusicLyricsView(Context context) {
        super(context);
        init(context);
    }

    public HanMusicLyricsView(Context context, AttributeSet attrs) {
        super(context, attrs);
        init(context);
    }

    /**
     * Fast pure-Java pixel sampling favoring saturated mid-tones from album artwork.
     * Falls back to {@code 0xFF3366FF} when art is null, empty, or monochrome.
     */
    public static int extractAmbientColor(Bitmap art) {
        if (art == null || art.isRecycled()) return DEFAULT_ACCENT;
        int w = art.getWidth();
        int h = art.getHeight();
        if (w <= 0 || h <= 0) return DEFAULT_ACCENT;

        int buckets = 12;
        float[] weightSum = new float[buckets];
        float[] rSum = new float[buckets];
        float[] gSum = new float[buckets];
        float[] bSum = new float[buckets];
        float[] hsv = new float[3];

        int stepX = Math.max(1, w / 16);
        int stepY = Math.max(1, h / 16);
        try {
            for (int y = stepY / 2; y < h; y += stepY) {
                for (int x = stepX / 2; x < w; x += stepX) {
                    int px = art.getPixel(x, y);
                    if (Color.alpha(px) < 128) continue;
                    Color.colorToHSV(px, hsv);
                    float s = hsv[1];
                    float v = hsv[2];
                    if (v < 0.22f || (s < 0.14f && v > 0.85f) || s < 0.12f) continue;
                    float midTone = 1.0f - Math.abs(v - 0.58f) * 1.1f;
                    if (midTone < 0.15f) midTone = 0.15f;
                    float weight = s * midTone;
                    int b = ((int) (hsv[0] / 30.0f)) % buckets;
                    if (b < 0) b += buckets;
                    weightSum[b] += weight;
                    rSum[b] += Color.red(px) * weight;
                    gSum[b] += Color.green(px) * weight;
                    bSum[b] += Color.blue(px) * weight;
                }
            }
        } catch (Throwable ignored) {
            return DEFAULT_ACCENT;
        }

        int best = -1;
        float bestW = 0.0f;
        for (int i = 0; i < buckets; i++) {
            if (weightSum[i] > bestW) {
                bestW = weightSum[i];
                best = i;
            }
        }
        if (best < 0 || bestW < 0.2f) return DEFAULT_ACCENT;

        int avgR = clampByte(Math.round(rSum[best] / bestW));
        int avgG = clampByte(Math.round(gSum[best] / bestW));
        int avgB = clampByte(Math.round(bSum[best] / bestW));
        Color.RGBToHSV(avgR, avgG, avgB, hsv);
        if (hsv[1] < 0.42f) hsv[1] = 0.42f;
        if (hsv[1] > 0.88f) hsv[1] = 0.88f;
        if (hsv[2] < 0.55f) hsv[2] = 0.55f;
        if (hsv[2] > 0.90f) hsv[2] = 0.90f;
        return Color.HSVToColor(0xFF, hsv);
    }

    public void setHost(Host host) {
        this.host = host;
    }

    public void setAmbientColorListener(AmbientColorListener listener) {
        this.ambientListener = listener;
    }

    public void setLightMode(boolean light) {
        this.lightMode = light;
        applyTheme();
    }

    public void setAccentColor(int accent) {
        this.accentColor = accent == 0 ? DEFAULT_ACCENT : (accent | 0xFF000000);
        applyTheme();
    }

    public void updateTrack(String title, String artist, String source, Bitmap art,
                            boolean playing, long posMs, long durMs) {
        String newTitle = safeTrim(title);
        String newArtist = safeTrim(artist);
        String newKey = ChinaLyricsFetcher.cacheKey(newTitle, newArtist);
        boolean trackChanged = !newKey.equals(activeFetchKey);
        boolean artChanged = art != realArt;

        realTitle = newTitle;
        realArtist = newArtist;
        realSource = safeTrim(source);
        realArt = art;
        realPlaying = playing;
        realPosMs = Math.max(0L, posMs);
        realDurMs = Math.max(0L, durMs);
        realPosAnchorElapsed = SystemClock.elapsedRealtime();

        if (artChanged) {
            extractedAmbient = extractAmbientColor(art);
            if (!demoActive) {
                accentColor = extractedAmbient;
                notifyAmbient(extractedAmbient);
            }
        }

        if (trackChanged) {
            activeFetchKey = newKey;
            realLyrics = Collections.emptyList();
            if (newTitle.length() > 0) {
                final String expectedKey = newKey;
                ChinaLyricsFetcher.fetchAsync(getContext(), newTitle, newArtist,
                        new ChinaLyricsFetcher.Listener() {
                            @Override
                            public void onLyrics(String trackKey, List<ChinaCarMedia.LrcLine> lines, String src) {
                                if (!expectedKey.equals(activeFetchKey)) return;
                                realLyrics = lines != null ? lines : Collections.<ChinaCarMedia.LrcLine>emptyList();
                                if (!demoActive) {
                                    lyricsCanvas.setLyrics(realLyrics);
                                }
                            }
                        });
            }
        }

        if (!demoActive) {
            refreshDisplayFromState();
            applyTheme();
        }
    }

    public void updatePosition(long posMs, long durMs, boolean playing) {
        realPosMs = Math.max(0L, posMs);
        realDurMs = Math.max(0L, durMs);
        realPlaying = playing;
        realPosAnchorElapsed = SystemClock.elapsedRealtime();
        if (!demoActive) {
            playBtn.setPlaying(playing);
            coverView.setPlaying(playing);
            updateTimeLabels(realPosMs, realDurMs);
            progressView.setProgress(realDurMs > 0L ? (float) realPosMs / (float) realDurMs : 0f, realPlaying);
            lyricsCanvas.setPlaying(playing);
        }
    }

    public void startDemoPreview() {
        if (demoLyrics.isEmpty()) {
            demoLyrics = ChinaCarMedia.parseLrc(ChinaLyricsFetcher.buildDemoTrackLrc());
        }
        demoActive = true;
        demoPlaying = true;
        demoPosAnchorMs = 0L;
        demoAnchorElapsed = SystemClock.elapsedRealtime();
        accentColor = 0xFF288CFF;
        notifyAmbient(accentColor);
        refreshDisplayFromState();
        applyTheme();
        lyricsCanvas.kickAnimation();
    }

    public boolean isDemoActive() {
        return demoActive;
    }

    // ── Initialization & layout ──

    private void init(Context ctx) {
        setOrientation(VERTICAL);
        int pad = dp(14);
        setPadding(pad, dp(12), pad, dp(12));

        // 1. Top row: source pill + spacer + demo lyrics chip + open app pill
        LinearLayout topRow = new LinearLayout(ctx);
        topRow.setOrientation(HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);

        sourcePill = new LinearLayout(ctx);
        sourcePill.setOrientation(HORIZONTAL);
        sourcePill.setGravity(Gravity.CENTER_VERTICAL);
        sourcePill.setPadding(dp(9), dp(4), dp(10), dp(4));

        sourceDot = new View(ctx);
        LinearLayout.LayoutParams dotLp = new LinearLayout.LayoutParams(dp(6), dp(6));
        dotLp.rightMargin = dp(6);
        sourcePill.addView(sourceDot, dotLp);

        sourceTv = new TextView(ctx);
        sourceTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        sourceTv.setTypeface(Typeface.DEFAULT_BOLD);
        sourceTv.setSingleLine(true);
        sourcePill.addView(sourceTv);
        topRow.addView(sourcePill);

        View spacer = new View(ctx);
        topRow.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1.0f));

        demoChipTv = makePillTextView(ctx, "演示歌词");
        demoChipTv.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                if (demoActive) stopDemoPreview();
                else startDemoPreview();
            }
        });
        LinearLayout.LayoutParams demoLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        demoLp.rightMargin = dp(6);
        topRow.addView(demoChipTv, demoLp);

        openAppTv = makePillTextView(ctx, "打开");
        openAppTv.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                if (host != null) host.onOpenMusicApp();
            }
        });
        topRow.addView(openAppTv);

        LinearLayout.LayoutParams topLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        topLp.bottomMargin = dp(12);
        addView(topRow, topLp);

        // 2. Hero row: cover glow + track info + circular glass controls
        LinearLayout heroRow = new LinearLayout(ctx);
        heroRow.setOrientation(HORIZONTAL);
        heroRow.setGravity(Gravity.CENTER_VERTICAL);

        int coverSize = dp(76);
        coverView = new CoverGlowView(ctx);
        LinearLayout.LayoutParams coverLp = new LinearLayout.LayoutParams(coverSize, coverSize);
        coverLp.rightMargin = dp(12);
        heroRow.addView(coverView, coverLp);

        LinearLayout infoCol = new LinearLayout(ctx);
        infoCol.setOrientation(VERTICAL);

        titleTv = new TextView(ctx);
        titleTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        titleTv.setTypeface(Typeface.DEFAULT_BOLD);
        titleTv.setSingleLine(true);
        titleTv.setEllipsize(TextUtils.TruncateAt.END);
        infoCol.addView(titleTv);

        artistTv = new TextView(ctx);
        artistTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        artistTv.setSingleLine(true);
        artistTv.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams artLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        artLp.topMargin = dp(2);
        artLp.bottomMargin = dp(8);
        infoCol.addView(artistTv, artLp);

        LinearLayout ctrlRow = new LinearLayout(ctx);
        ctrlRow.setOrientation(HORIZONTAL);
        ctrlRow.setGravity(Gravity.CENTER_VERTICAL);

        prevBtn = new GlassControlButton(ctx, GlassControlButton.KIND_PREV);
        prevBtn.setContentDescription("上一首");
        prevBtn.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                onControlClick(KeyEvent.KEYCODE_MEDIA_PREVIOUS);
            }
        });
        LinearLayout.LayoutParams prevLp = new LinearLayout.LayoutParams(dp(34), dp(34));
        prevLp.rightMargin = dp(10);
        ctrlRow.addView(prevBtn, prevLp);

        playBtn = new GlassControlButton(ctx, GlassControlButton.KIND_PLAY_PAUSE);
        playBtn.setContentDescription("播放/暂停");
        playBtn.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                onControlClick(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE);
            }
        });
        LinearLayout.LayoutParams playLp = new LinearLayout.LayoutParams(dp(40), dp(40));
        playLp.rightMargin = dp(10);
        ctrlRow.addView(playBtn, playLp);

        nextBtn = new GlassControlButton(ctx, GlassControlButton.KIND_NEXT);
        nextBtn.setContentDescription("下一首");
        nextBtn.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                onControlClick(KeyEvent.KEYCODE_MEDIA_NEXT);
            }
        });
        ctrlRow.addView(nextBtn, new LinearLayout.LayoutParams(dp(34), dp(34)));

        infoCol.addView(ctrlRow);
        heroRow.addView(infoCol, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.0f));

        LinearLayout.LayoutParams heroLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        heroLp.bottomMargin = dp(10);
        addView(heroRow, heroLp);

        // 3. Slim gradient progress bar + mm:ss row
        progressView = new GradientProgressView(ctx);
        LinearLayout.LayoutParams progLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(12));
        addView(progressView, progLp);

        LinearLayout timeRow = new LinearLayout(ctx);
        timeRow.setOrientation(HORIZONTAL);
        posTimeTv = new TextView(ctx);
        posTimeTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
        posTimeTv.setText("00:00");
        timeRow.addView(posTimeTv);
        View tSpacer = new View(ctx);
        timeRow.addView(tSpacer, new LinearLayout.LayoutParams(0, 1, 1.0f));
        durTimeTv = new TextView(ctx);
        durTimeTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
        durTimeTv.setText("00:00");
        timeRow.addView(durTimeTv);

        LinearLayout.LayoutParams timeLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        timeLp.bottomMargin = dp(8);
        addView(timeRow, timeLp);

        // 4. Multi-line live synced lyrics / 14-bar ocean spectrum canvas
        lyricsCanvas = new SyncedLyricsCanvas(ctx);
        lyricsCanvas.setMinimumHeight(dp(120));
        addView(lyricsCanvas, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1.0f));

        refreshDisplayFromState();
        applyTheme();
    }

    private void stopDemoPreview() {
        demoActive = false;
        demoPlaying = false;
        accentColor = extractedAmbient;
        notifyAmbient(accentColor);
        refreshDisplayFromState();
        applyTheme();
    }

    private void onControlClick(int keyCode) {
        if (demoActive) {
            long cur = currentPositionMs();
            if (keyCode == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) {
                demoPosAnchorMs = cur;
                demoAnchorElapsed = SystemClock.elapsedRealtime();
                demoPlaying = !demoPlaying;
                playBtn.setPlaying(demoPlaying);
                coverView.setPlaying(demoPlaying);
                lyricsCanvas.setPlaying(demoPlaying);
            } else if (keyCode == KeyEvent.KEYCODE_MEDIA_NEXT) {
                demoPosAnchorMs = (cur + 8000L) % DEMO_DURATION_MS;
                demoAnchorElapsed = SystemClock.elapsedRealtime();
            } else if (keyCode == KeyEvent.KEYCODE_MEDIA_PREVIOUS) {
                long prev = cur - 8000L;
                demoPosAnchorMs = prev < 0L ? 0L : prev;
                demoAnchorElapsed = SystemClock.elapsedRealtime();
            }
            lyricsCanvas.kickAnimation();
            return;
        }
        if (host != null) host.onMediaKey(keyCode);
    }

    private long currentPositionMs() {
        long now = SystemClock.elapsedRealtime();
        if (demoActive) {
            long raw = demoPlaying ? demoPosAnchorMs + Math.max(0L, now - demoAnchorElapsed) : demoPosAnchorMs;
            return raw % DEMO_DURATION_MS;
        }
        long raw = realPlaying ? realPosMs + Math.max(0L, now - realPosAnchorElapsed) : realPosMs;
        if (realDurMs > 0L && raw > realDurMs) raw = realDurMs;
        return Math.max(0L, raw);
    }

    private long currentDurationMs() {
        return demoActive ? DEMO_DURATION_MS : realDurMs;
    }

    private boolean isCurrentlyPlaying() {
        return demoActive ? demoPlaying : realPlaying;
    }

    private void refreshDisplayFromState() {
        if (demoActive) {
            sourceTv.setText(DEMO_SOURCE);
            titleTv.setText(DEMO_TITLE);
            artistTv.setText(DEMO_ARTIST);
            coverView.setArtwork(null, true);
            coverView.setPlaying(demoPlaying);
            playBtn.setPlaying(demoPlaying);
            lyricsCanvas.setLyrics(demoLyrics);
            lyricsCanvas.setPlaying(demoPlaying);
            long pos = currentPositionMs();
            updateTimeLabels(pos, DEMO_DURATION_MS);
            progressView.setProgress((float) pos / (float) DEMO_DURATION_MS, demoPlaying);
            return;
        }
        sourceTv.setText(formatSourceLabel(realSource));
        titleTv.setText(realTitle.length() > 0 ? realTitle : "暂无播放");
        artistTv.setText(realArtist.length() > 0 ? realArtist : "点击「演示歌词」预览深蓝歌词");
        coverView.setArtwork(realArt, false);
        coverView.setPlaying(realPlaying);
        playBtn.setPlaying(realPlaying);
        lyricsCanvas.setLyrics(realLyrics);
        lyricsCanvas.setPlaying(realPlaying);
        long pos = currentPositionMs();
        updateTimeLabels(pos, realDurMs);
        progressView.setProgress(realDurMs > 0L ? (float) pos / (float) realDurMs : 0f, realPlaying);
    }

    private void updateTimeLabels(long posMs, long durMs) {
        long pSec = Math.max(0L, posMs / 1000L);
        long dSec = Math.max(0L, durMs / 1000L);
        if (pSec != lastTimeLabelSec) {
            lastTimeLabelSec = pSec;
            posTimeTv.setText(formatMmSs(pSec));
        }
        if (dSec != lastDurLabelSec) {
            lastDurLabelSec = dSec;
            durTimeTv.setText(formatMmSs(dSec));
        }
    }

    private void applyTheme() {
        int bgTop = lightMode ? 0xE6F4F8FF : 0xD80A162B;
        int bgBot = lightMode ? 0xDCF0F6FF : 0xDE071022;
        int border = lightMode ? 0x33163B70 : blendAlpha(mixColors(accentColor, 0xFF72C9FF, 0.45f), 0x44);

        GradientDrawable cardBg = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{bgTop, bgBot});
        cardBg.setCornerRadius(dp(18));
        cardBg.setStroke(dp(1), border);
        setBackgroundDrawableCompat(this, cardBg);

        int primaryText = lightMode ? 0xFF0E2040 : 0xFFF2F8FF;
        int mutedText = lightMode ? 0xFF4F678A : 0xFFA4C6E6;
        int timeText = lightMode ? 0xFF6B81A3 : 0xFF7B9FC2;
        int chipBg = lightMode ? 0x1A1E3A6E : 0x24FFFFFF;
        int chipStroke = lightMode ? 0x2E1E3A6E : 0x38FFFFFF;

        titleTv.setTextColor(primaryText);
        artistTv.setTextColor(mutedText);
        posTimeTv.setTextColor(timeText);
        durTimeTv.setTextColor(timeText);

        GradientDrawable srcBg = new GradientDrawable();
        srcBg.setCornerRadius(dp(12));
        srcBg.setColor(blendAlpha(accentColor, lightMode ? 0x22 : 0x30));
        srcBg.setStroke(dp(1), blendAlpha(accentColor, lightMode ? 0x44 : 0x66));
        setBackgroundDrawableCompat(sourcePill, srcBg);
        sourceTv.setTextColor(lightMode ? darken(accentColor, 0.72f) : mixColors(accentColor, 0xFFFFFFFF, 0.45f));

        GradientDrawable dotBg = new GradientDrawable();
        dotBg.setShape(GradientDrawable.OVAL);
        dotBg.setColor(accentColor);
        setBackgroundDrawableCompat(sourceDot, dotBg);

        GradientDrawable demoBg = new GradientDrawable();
        demoBg.setCornerRadius(dp(12));
        if (demoActive) {
            demoBg.setColor(blendAlpha(accentColor, lightMode ? 0x33 : 0x55));
            demoBg.setStroke(dp(1), blendAlpha(accentColor, 0xAA));
            demoChipTv.setTextColor(lightMode ? 0xFF0B2552 : 0xFFFFFFFF);
        } else {
            demoBg.setColor(chipBg);
            demoBg.setStroke(dp(1), chipStroke);
            demoChipTv.setTextColor(mutedText);
        }
        setBackgroundDrawableCompat(demoChipTv, demoBg);

        GradientDrawable openBg = new GradientDrawable();
        openBg.setCornerRadius(dp(12));
        openBg.setColor(chipBg);
        openBg.setStroke(dp(1), chipStroke);
        setBackgroundDrawableCompat(openAppTv, openBg);
        openAppTv.setTextColor(primaryText);

        coverView.setColors(accentColor, lightMode);
        prevBtn.setColors(accentColor, lightMode);
        playBtn.setColors(accentColor, lightMode);
        nextBtn.setColors(accentColor, lightMode);
        progressView.setColors(accentColor, lightMode);
        lyricsCanvas.setColors(accentColor, lightMode);
    }

    private TextView makePillTextView(Context ctx, String label) {
        TextView tv = new TextView(ctx);
        tv.setText(label);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setSingleLine(true);
        tv.setPadding(dp(10), dp(4), dp(10), dp(4));
        return tv;
    }

    private void notifyAmbient(int color) {
        if (host != null) host.onAmbientColor(color);
        if (ambientListener != null) ambientListener.onAmbientColor(color);
    }

    private int dp(float v) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()));
    }

    private static void setBackgroundDrawableCompat(View v, GradientDrawable d) {
        if (Build.VERSION.SDK_INT >= 16) v.setBackground(d);
        else setBgLegacy(v, d);
    }

    @SuppressWarnings("deprecation")
    private static void setBgLegacy(View v, GradientDrawable d) {
        v.setBackgroundDrawable(d);
    }

    private static String formatSourceLabel(String src) {
        String s = safeTrim(src).toLowerCase(Locale.US);
        if (s.contains("luna") || s.contains("soda") || s.contains("汽水")) return "汽水音乐";
        if (s.contains("qq") || s.contains("tencent")) return "QQ音乐";
        if (s.contains("netease") || s.contains("cloudmusic") || s.contains("网易")) return "网易云";
        if (s.contains("kuwo") || s.contains("酷我")) return "酷我";
        if (s.contains("kugou") || s.contains("酷狗")) return "酷狗";
        if (s.contains("bt") || s.contains("bluetooth") || s.contains("蓝牙")) return "蓝牙";
        if (s.contains("demo") || s.contains("演示")) return "演示试听";
        if (src != null && src.trim().length() > 0) return src.trim();
        return "媒体播放";
    }

    private static String formatMmSs(long sec) {
        long m = sec / 60L;
        long s = sec % 60L;
        return String.format(Locale.US, "%02d:%02d", m, s);
    }

    private static int blendAlpha(int color, int alpha) {
        return (color & 0x00FFFFFF) | ((alpha & 0xFF) << 24);
    }

    private static int mixColors(int c1, int c2, float t) {
        float inv = 1.0f - t;
        int r = clampByte(Math.round(Color.red(c1) * inv + Color.red(c2) * t));
        int g = clampByte(Math.round(Color.green(c1) * inv + Color.green(c2) * t));
        int b = clampByte(Math.round(Color.blue(c1) * inv + Color.blue(c2) * t));
        return Color.argb(0xFF, r, g, b);
    }

    private static int darken(int color, float factor) {
        return Color.argb(0xFF,
                clampByte(Math.round(Color.red(color) * factor)),
                clampByte(Math.round(Color.green(color) * factor)),
                clampByte(Math.round(Color.blue(color) * factor)));
    }

    private static int clampByte(int v) {
        return v < 0 ? 0 : (v > 255 ? 255 : v);
    }

    private static String safeTrim(String s) {
        return s == null ? "" : s.trim();
    }

    // ── Inner custom view: rounded cover + ambient halo / ocean-whale vinyl placeholder ──

    private final class CoverGlowView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();
        private final Rect srcRect = new Rect();
        private final Path clipPath = new Path();
        private final Path whaleTailPath = new Path();
        private Bitmap art;
        private boolean demoVinyl;
        private boolean playing;
        private int accent = DEFAULT_ACCENT;
        private boolean light;
        private float spinDeg;

        CoverGlowView(Context ctx) {
            super(ctx);
        }

        void setArtwork(Bitmap b, boolean isDemo) {
            art = b;
            demoVinyl = isDemo;
            invalidate();
        }

        void setPlaying(boolean p) {
            playing = p;
            invalidate();
        }

        void setColors(int acc, boolean isLight) {
            accent = acc;
            light = isLight;
            invalidate();
        }

        void tickSpin(float dtSec) {
            if (art == null && playing) {
                spinDeg = (spinDeg + dtSec * 18.0f) % 360.0f;
                invalidate();
            }
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float w = getWidth();
            float h = getHeight();
            if (w <= 0 || h <= 0) return;
            float cx = w * 0.5f;
            float cy = h * 0.5f;
            float inset = dp(4);

            // Soft ambient halo glow behind album square.
            paint.setStyle(Paint.Style.FILL);
            paint.setShader(new RadialGradient(cx, cy, Math.max(w, h) * 0.56f,
                    new int[]{blendAlpha(accent, light ? 0x55 : 0x77), 0x00000000},
                    null, Shader.TileMode.CLAMP));
            canvas.drawCircle(cx, cy, Math.max(w, h) * 0.56f, paint);
            paint.setShader(null);

            rect.set(inset, inset, w - inset, h - inset);
            float radius = dp(14);
            clipPath.reset();
            clipPath.addRoundRect(rect, radius, radius, Path.Direction.CW);

            if (art != null && !art.isRecycled()) {
                canvas.save();
                canvas.clipPath(clipPath);
                int bw = art.getWidth();
                int bh = art.getHeight();
                int side = Math.min(bw, bh);
                int sx = (bw - side) / 2;
                int sy = (bh - side) / 2;
                srcRect.set(sx, sy, sx + side, sy + side);
                canvas.drawBitmap(art, srcRect, rect, paint);
                canvas.restore();
            } else {
                // Ocean-whale vinyl placeholder.
                canvas.save();
                canvas.clipPath(clipPath);
                paint.setShader(new LinearGradient(rect.left, rect.top, rect.right, rect.bottom,
                        demoVinyl ? 0xFF10306C : 0xFF0E234E, 0xFF071329, Shader.TileMode.CLAMP));
                canvas.drawRect(rect, paint);
                paint.setShader(null);

                float discR = rect.width() * 0.42f;
                canvas.save();
                canvas.rotate(spinDeg, cx, cy);
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(0xFF091428);
                canvas.drawCircle(cx, cy, discR, paint);

                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(dp(1));
                paint.setColor(0x2872C9FF);
                canvas.drawCircle(cx, cy, discR * 0.84f, paint);
                canvas.drawCircle(cx, cy, discR * 0.66f, paint);
                canvas.drawCircle(cx, cy, discR * 0.48f, paint);

                // Tiny shimmering cyan arc highlight
                paint.setColor(0x4572D6FF);
                RectF arc = new RectF(cx - discR * 0.76f, cy - discR * 0.76f, cx + discR * 0.76f, cy + discR * 0.76f);
                canvas.drawArc(arc, -48, 36, false, paint);
                canvas.restore();

                // Center ocean medallion + whale tail silhouette
                float centerR = discR * 0.34f;
                paint.setStyle(Paint.Style.FILL);
                paint.setShader(new LinearGradient(cx - centerR, cy - centerR, cx + centerR, cy + centerR,
                        mixColors(accent, 0xFF72D6FF, 0.55f), accent, Shader.TileMode.CLAMP));
                canvas.drawCircle(cx, cy, centerR, paint);
                paint.setShader(null);

                drawWhaleTail(canvas, cx, cy, centerR * 0.65f);
                canvas.restore();
            }

            // Crisp translucent glass rim
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(dp(1));
            paint.setColor(light ? 0x33163B70 : 0x44FFFFFF);
            canvas.drawRoundRect(rect, radius, radius, paint);
        }

        private void drawWhaleTail(Canvas canvas, float cx, float cy, float s) {
            whaleTailPath.reset();
            whaleTailPath.moveTo(cx, cy + s * 0.72f);
            whaleTailPath.quadTo(cx - s * 0.08f, cy + s * 0.1f, cx - s * 0.92f, cy - s * 0.25f);
            whaleTailPath.quadTo(cx - s * 0.42f, cy - s * 0.56f, cx, cy - s * 0.08f);
            whaleTailPath.quadTo(cx + s * 0.42f, cy - s * 0.56f, cx + s * 0.92f, cy - s * 0.25f);
            whaleTailPath.quadTo(cx + s * 0.08f, cy + s * 0.1f, cx, cy + s * 0.72f);
            whaleTailPath.close();
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0xF0FFFFFF);
            canvas.drawPath(whaleTailPath, paint);
        }
    }

    // ── Inner custom view: circular frosted glass prev / play-pause / next button ──

    private final class GlassControlButton extends View {
        static final int KIND_PREV = 0;
        static final int KIND_PLAY_PAUSE = 1;
        static final int KIND_NEXT = 2;

        private final int kind;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path tri = new Path();
        private boolean playing;
        private int accent = DEFAULT_ACCENT;
        private boolean light;

        GlassControlButton(Context ctx, int kind) {
            super(ctx);
            this.kind = kind;
            setClickable(true);
        }

        void setPlaying(boolean p) {
            playing = p;
            invalidate();
        }

        void setColors(int acc, boolean isLight) {
            accent = acc;
            light = isLight;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float w = getWidth();
            float h = getHeight();
            float cx = w * 0.5f;
            float cy = h * 0.5f;
            float r = Math.min(w, h) * 0.5f - dp(1.5f);

            paint.setStyle(Paint.Style.FILL);
            if (kind == KIND_PLAY_PAUSE) {
                paint.setShader(new RadialGradient(cx, cy, r * 1.15f,
                        new int[]{mixColors(accent, 0xFF72D6FF, 0.35f), accent},
                        null, Shader.TileMode.CLAMP));
                canvas.drawCircle(cx, cy, r, paint);
                paint.setShader(null);
            } else {
                paint.setColor(light ? 0x1A1E3A6E : 0x26FFFFFF);
                canvas.drawCircle(cx, cy, r, paint);
            }

            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(dp(1));
            paint.setColor(kind == KIND_PLAY_PAUSE ? 0x66FFFFFF : (light ? 0x331E3A6E : 0x44FFFFFF));
            canvas.drawCircle(cx, cy, r, paint);

            int iconColor = (kind == KIND_PLAY_PAUSE) ? 0xFFFFFFFF : (light ? 0xFF0E2040 : 0xFFF2F8FF);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(iconColor);

            float s = r * 0.42f;
            if (kind == KIND_PLAY_PAUSE) {
                if (playing) {
                    float barW = s * 0.56f;
                    float gap = s * 0.32f;
                    canvas.drawRoundRect(new RectF(cx - gap - barW, cy - s, cx - gap, cy + s), dp(2), dp(2), paint);
                    canvas.drawRoundRect(new RectF(cx + gap, cy - s, cx + gap + barW, cy + s), dp(2), dp(2), paint);
                } else {
                    tri.reset();
                    tri.moveTo(cx - s * 0.55f, cy - s * 0.95f);
                    tri.lineTo(cx + s * 1.05f, cy);
                    tri.lineTo(cx - s * 0.55f, cy + s * 0.95f);
                    tri.close();
                    canvas.drawPath(tri, paint);
                }
            } else if (kind == KIND_PREV) {
                canvas.drawRect(cx - s * 0.95f, cy - s * 0.85f, cx - s * 0.62f, cy + s * 0.85f, paint);
                tri.reset();
                tri.moveTo(cx + s * 0.85f, cy - s * 0.85f);
                tri.lineTo(cx - s * 0.48f, cy);
                tri.lineTo(cx + s * 0.85f, cy + s * 0.85f);
                tri.close();
                canvas.drawPath(tri, paint);
            } else {
                canvas.drawRect(cx + s * 0.62f, cy - s * 0.85f, cx + s * 0.95f, cy + s * 0.85f, paint);
                tri.reset();
                tri.moveTo(cx - s * 0.85f, cy - s * 0.85f);
                tri.lineTo(cx + s * 0.48f, cy);
                tri.lineTo(cx - s * 0.85f, cy + s * 0.85f);
                tri.close();
                canvas.drawPath(tri, paint);
            }
        }
    }

    // ── Inner custom view: slim gradient progress bar ──

    private final class GradientProgressView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF track = new RectF();
        private final RectF fill = new RectF();
        private float progress;
        private boolean playing;
        private int accent = DEFAULT_ACCENT;
        private boolean light;

        GradientProgressView(Context ctx) {
            super(ctx);
        }

        void setProgress(float p, boolean isPlaying) {
            progress = p < 0f ? 0f : (p > 1f ? 1f : p);
            playing = isPlaying;
            invalidate();
        }

        void setColors(int acc, boolean isLight) {
            accent = acc;
            light = isLight;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float w = getWidth();
            float h = getHeight();
            if (w <= 0) return;
            float barH = dp(4);
            float cy = h * 0.5f;
            float top = cy - barH * 0.5f;
            float bot = cy + barH * 0.5f;
            float pad = dp(4);

            track.set(pad, top, w - pad, bot);
            paint.setStyle(Paint.Style.FILL);
            paint.setShader(null);
            paint.setColor(light ? 0x261E3A6E : 0x28FFFFFF);
            canvas.drawRoundRect(track, barH * 0.5f, barH * 0.5f, paint);

            float fillW = track.width() * progress;
            if (fillW > 1f) {
                fill.set(track.left, top, track.left + fillW, bot);
                paint.setShader(new LinearGradient(track.left, cy, track.right, cy,
                        accent, 0xFF72D6FF, Shader.TileMode.CLAMP));
                canvas.drawRoundRect(fill, barH * 0.5f, barH * 0.5f, paint);
                paint.setShader(null);

                if (playing) {
                    float px = fill.right;
                    paint.setColor(blendAlpha(0xFF7CE0FF, 0x77));
                    canvas.drawCircle(px, cy, dp(5.5f), paint);
                    paint.setColor(0xFFFFFFFF);
                    canvas.drawCircle(px, cy, dp(2.8f), paint);
                }
            }
        }
    }

    // ── Inner custom view: 5-line synced lyrics canvas + 14-bar ocean spectrum fallback ──

    private final class SyncedLyricsCanvas extends View {
        private static final int SPEC_BARS = 14;
        private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint barPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF barRect = new RectF();
        private List<ChinaCarMedia.LrcLine> lines = Collections.emptyList();
        private boolean playing;
        private boolean attached;
        private int accent = DEFAULT_ACCENT;
        private boolean light;
        private float smoothIdx;
        private long lastFrameElapsed;
        private float phaseSec;

        SyncedLyricsCanvas(Context ctx) {
            super(ctx);
            textPaint.setTextAlign(Paint.Align.CENTER);
            glowPaint.setTextAlign(Paint.Align.CENTER);
        }

        void setLyrics(List<ChinaCarMedia.LrcLine> lrc) {
            lines = lrc != null ? lrc : Collections.<ChinaCarMedia.LrcLine>emptyList();
            smoothIdx = Math.max(0, findActiveIndex(currentPositionMs()));
            invalidate();
        }

        void setPlaying(boolean p) {
            playing = p;
            kickAnimation();
        }

        void setColors(int acc, boolean isLight) {
            accent = acc;
            light = isLight;
            invalidate();
        }

        void kickAnimation() {
            lastFrameElapsed = SystemClock.elapsedRealtime();
            scheduleFrame();
        }

        @Override
        protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            attached = true;
            lastFrameElapsed = SystemClock.elapsedRealtime();
            scheduleFrame();
        }

        @Override
        protected void onDetachedFromWindow() {
            attached = false;
            super.onDetachedFromWindow();
        }

        @Override
        protected void onVisibilityChanged(View changedView, int visibility) {
            super.onVisibilityChanged(changedView, visibility);
            if (visibility == VISIBLE) kickAnimation();
        }

        private void scheduleFrame() {
            if (!attached || getVisibility() != VISIBLE) return;
            if (Build.VERSION.SDK_INT >= 16) postInvalidateOnAnimation();
            else postInvalidateDelayed(16);
        }

        private int findActiveIndex(long posMs) {
            if (lines.isEmpty() || posMs < lines.get(0).timeMs) return 0;
            int lo = 0;
            int hi = lines.size() - 1;
            int ans = 0;
            while (lo <= hi) {
                int mid = (lo + hi) >>> 1;
                if (lines.get(mid).timeMs <= posMs) {
                    ans = mid;
                    lo = mid + 1;
                } else {
                    hi = mid - 1;
                }
            }
            return ans;
        }

        @Override
        protected void onDraw(Canvas canvas) {
            int w = getWidth();
            int h = getHeight();
            if (w <= 0 || h <= 0) return;

            long now = SystemClock.elapsedRealtime();
            float dt = lastFrameElapsed > 0L ? (now - lastFrameElapsed) / 1000.0f : 0.016f;
            if (dt < 0f || dt > 0.1f) dt = 0.016f;
            lastFrameElapsed = now;
            phaseSec += dt;

            long pos = currentPositionMs();
            long dur = currentDurationMs();
            if (isCurrentlyPlaying()) {
                updateTimeLabels(pos, dur);
                progressView.setProgress(dur > 0L ? (float) pos / (float) dur : 0f, true);
                coverView.tickSpin(dt);
            }

            boolean needsAnim = isCurrentlyPlaying();
            if (lines.isEmpty()) {
                drawSpectrum(canvas, w, h);
            } else {
                if (drawSyncedLyrics(canvas, w, h, pos, dt)) needsAnim = true;
            }

            if (attached && getVisibility() == VISIBLE && needsAnim) {
                scheduleFrame();
            }
        }

        private boolean drawSyncedLyrics(Canvas canvas, int w, int h, long posMs, float dt) {
            int targetIdx = findActiveIndex(posMs);
            float alphaLerp = 1.0f - (float) Math.exp(-9.0 * dt);
            smoothIdx += (targetIdx - smoothIdx) * alphaLerp;
            boolean settling = Math.abs(targetIdx - smoothIdx) >= 0.002f;
            if (!settling) smoothIdx = targetIdx;

            float cx = w * 0.5f;
            float cy = h * 0.5f;
            float lineStep = Math.max(dp(24), Math.min(dp(34), h / 5.0f));
            float maxTextW = w - dp(16);

            int baseIdx = Math.round(smoothIdx);
            int start = Math.max(0, baseIdx - 3);
            int end = Math.min(lines.size() - 1, baseIdx + 3);

            int activeCol = light ? 0xFF0A214A : 0xFFF3FAFF;
            int idleCol = light ? 0xFF3E5980 : 0xFFA5C8E8;
            int glowCol = mixColors(accent, 0xFF7CE0FF, 0.5f);

            for (int i = start; i <= end; i++) {
                float delta = i - smoothIdx;
                float dist = Math.abs(delta);
                if (dist > 2.8f) continue;

                float y = cy + delta * lineStep;
                float focus = 1.0f - Math.min(1.0f, dist / 2.6f);
                boolean isCenter = dist < 0.48f;

                float sp = 11.5f + focus * (isCenter ? 4.0f : 2.2f);
                float pxSize = TypedValue.applyDimension(
                        TypedValue.COMPLEX_UNIT_SP, sp, getResources().getDisplayMetrics());

                int alpha;
                if (dist < 0.5f) {
                    alpha = 255;
                } else if (dist < 1.5f) {
                    alpha = Math.round(255f - (dist - 0.5f) * 115f); // 255 -> 140
                } else {
                    alpha = Math.round(140f - (dist - 1.5f) * 90f);  // 140 -> 50
                }
                if (alpha < 0) alpha = 0;

                String text = fitText(lines.get(i).text, maxTextW, pxSize, isCenter);
                textPaint.setTextSize(pxSize);
                textPaint.setTypeface(isCenter ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
                Paint.FontMetrics fm = textPaint.getFontMetrics();
                float baseline = y - (fm.ascent + fm.descent) * 0.5f;

                if (isCenter) {
                    glowPaint.setTextSize(pxSize);
                    glowPaint.setTypeface(Typeface.DEFAULT_BOLD);
                    glowPaint.setColor(blendAlpha(glowCol, light ? 0x26 : 0x4A));
                    canvas.drawText(text, cx, baseline + dp(0.6f), glowPaint);
                    canvas.drawText(text, cx - dp(0.7f), baseline, glowPaint);
                    canvas.drawText(text, cx + dp(0.7f), baseline, glowPaint);
                }

                int baseColor = isCenter ? activeCol : idleCol;
                textPaint.setColor(blendAlpha(baseColor, alpha));
                canvas.drawText(text, cx, baseline, textPaint);
            }
            return settling;
        }

        private void drawSpectrum(Canvas canvas, int w, int h) {
            float sidePad = dp(10);
            float availW = w - sidePad * 2;
            float gap = dp(5);
            float barW = Math.max(dp(4), (availW - gap * (SPEC_BARS - 1)) / SPEC_BARS);
            float startX = (w - (barW * SPEC_BARS + gap * (SPEC_BARS - 1))) * 0.5f;
            float maxBarH = h * 0.62f;
            float minBarH = dp(6);
            float baselineY = h * 0.78f;

            boolean active = isCurrentlyPlaying();
            int topCol = mixColors(accent, 0xFF7CE0FF, 0.65f);
            int botCol = blendAlpha(accent, light ? 0xAA : 0xCC);
            barPaint.setStyle(Paint.Style.FILL);
            barPaint.setShader(new LinearGradient(0, baselineY - maxBarH, 0, baselineY,
                    topCol, botCol, Shader.TileMode.CLAMP));

            for (int i = 0; i < SPEC_BARS; i++) {
                float normCenter = 1.0f - Math.abs((i - (SPEC_BARS - 1) * 0.5f) / (SPEC_BARS * 0.5f));
                float wave = 0.5f + 0.5f * (float) Math.sin(phaseSec * (active ? 3.2f : 1.0f) + i * 0.65f)
                        * (0.65f + 0.35f * (float) Math.cos(phaseSec * (active ? 2.1f : 0.7f) - i * 0.41f));
                float amp = active ? (0.18f + 0.82f * wave * (0.45f + 0.55f * normCenter))
                                   : (0.08f + 0.10f * wave * (0.5f + 0.5f * normCenter));
                float bh = Math.max(minBarH, maxBarH * amp);
                float left = startX + i * (barW + gap);
                barRect.set(left, baselineY - bh, left + barW, baselineY);
                canvas.drawRoundRect(barRect, barW * 0.5f, barW * 0.5f, barPaint);
            }
            barPaint.setShader(null);

            textPaint.setTextSize(TypedValue.applyDimension(
                    TypedValue.COMPLEX_UNIT_SP, 11.5f, getResources().getDisplayMetrics()));
            textPaint.setTypeface(Typeface.DEFAULT);
            textPaint.setColor(light ? 0xFF567093 : 0xFF8FB4D8);
            String hint = realTitle.length() > 0 ? "暂无同步歌词 · 海洋律动" : "等待音乐播放 · 点击「演示歌词」预览";
            canvas.drawText(hint, w * 0.5f, baselineY + dp(18), textPaint);
        }

        private String fitText(String raw, float maxW, float pxSize, boolean bold) {
            if (raw == null || raw.length() == 0) return "";
            textPaint.setTextSize(pxSize);
            textPaint.setTypeface(bold ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            if (textPaint.measureText(raw) <= maxW) return raw;
            int n = raw.length();
            while (n > 2 && textPaint.measureText(raw.substring(0, n) + "…") > maxW) {
                n--;
            }
            return raw.substring(0, n) + "…";
        }
    }
}
