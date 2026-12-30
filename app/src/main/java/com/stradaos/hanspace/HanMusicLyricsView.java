package com.stradaos.hanspace;

import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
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
import android.media.AudioManager;
import android.os.Build;
import android.os.SystemClock;
import android.provider.Settings;
import android.text.TextUtils;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Concept A (HanSpace 3.1 · Fluid Glass) right frosted-glass music & synced-lyrics card.
 * Uses a transparent outer backdrop so the parent Cristal.Glass live blurred map shines behind,
 * accented only by a subtle radial album-art ambient glow.
 * Strict Java 8 / API 16+ compatible (zero lambdas, zero forbidden APIs).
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

    // Subtle radial ambient glow painted directly on the transparent outer card.
    private final Paint ambientPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private int cachedGlowW;
    private int cachedGlowH;
    private int cachedGlowColor;
    private boolean cachedGlowLight;

    // Real track snapshot (preserved while demo preview temporarily overrides display).
    private String realTitle = "";
    private String realArtist = "";
    private String realSource = "";
    private String realLyricSource = "";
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

    // Toggle states for Shuffle / Heart vector icons.
    private boolean shuffleOn;
    private boolean heartOn;
    private boolean seekingDrag;

    // UI views.
    private TextView sourcePillTv;
    private TextView permPillTv;
    private CoverGlowView coverView;
    private TextView titleTv;
    private TextView artistTv;
    private SlimProgressView progressView;
    private TextView posTimeTv;
    private TextView durTimeTv;
    private TextView volDownBtn;
    private TextView volUpBtn;
    private VectorTransportButton prevBtn;
    private VectorTransportButton playBtn;
    private VectorTransportButton nextBtn;
    private VectorTransportButton shuffleBtn;
    private VectorTransportButton heartBtn;
    private View dividerView;
    private LinearLayout lyricsHeaderRow;
    private TextView lyricsTitleTv;
    private TextView lyricsMetaTv;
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
        cachedGlowColor = 0; // force ambient shader rebuild
        applyTheme();
    }

    public void setAccentColor(int accent) {
        this.accentColor = accent == 0 ? DEFAULT_ACCENT : (accent | 0xFF000000);
        cachedGlowColor = 0;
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
                cachedGlowColor = 0;
                notifyAmbient(extractedAmbient);
            }
        }

        if (trackChanged) {
            activeFetchKey = newKey;
            realLyrics = Collections.emptyList();
            realLyricSource = "";
            if (newTitle.length() > 0) {
                final String expectedKey = newKey;
                ChinaLyricsFetcher.fetchAsync(getContext(), newTitle, newArtist,
                        new ChinaLyricsFetcher.Listener() {
                            @Override
                            public void onLyrics(String trackKey, List<ChinaCarMedia.LrcLine> lines, String src) {
                                if (!expectedKey.equals(activeFetchKey)) return;
                                realLyrics = lines != null ? lines : Collections.<ChinaCarMedia.LrcLine>emptyList();
                                realLyricSource = safeTrim(src);
                                if (!demoActive) {
                                    lyricsCanvas.setLyrics(realLyrics);
                                    updateLyricsMetaLabel();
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
            progressView.setProgress(realDurMs > 0L ? (float) realPosMs / (float) realDurMs : 0f, realDurMs > 0L);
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
        cachedGlowColor = 0;
        notifyAmbient(accentColor);
        refreshDisplayFromState();
        applyTheme();
        lyricsCanvas.kickAnimation();
    }

    public boolean isDemoActive() {
        return demoActive;
    }

    // ── Ambient outer backdrop (transparent for Cristal.Glass live blur) ──

    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth();
        int h = getHeight();
        if (w > 0 && h > 0) {
            int glowAlpha = lightMode ? 0x1E : 0x2A;
            if (cachedGlowW != w || cachedGlowH != h || cachedGlowColor != accentColor || cachedGlowLight != lightMode) {
                cachedGlowW = w;
                cachedGlowH = h;
                cachedGlowColor = accentColor;
                cachedGlowLight = lightMode;
                float cx = w * 0.5f;
                float cy = Math.min(h * 0.20f, dp(96));
                float radius = Math.max(w, h) * 0.62f;
                ambientPaint.setShader(new RadialGradient(cx, cy, radius,
                        new int[]{blendAlpha(accentColor, glowAlpha), blendAlpha(accentColor, glowAlpha / 3), 0x00000000},
                        new float[]{0.0f, 0.45f, 1.0f},
                        Shader.TileMode.CLAMP));
            }
            canvas.drawRect(0f, 0f, w, h, ambientPaint);
        }
        super.onDraw(canvas);
    }

    // ── Initialization & Concept A Fluid Glass layout ──

    private void init(Context ctx) {
        setOrientation(VERTICAL);
        setGravity(Gravity.CENTER_HORIZONTAL);
        setWillNotDraw(false);
        setPadding(dp(16), dp(12), dp(16), dp(14));

        // 0. Top music source switcher + conditional MediaListener permission banner
        LinearLayout topSourceRow = new LinearLayout(ctx);
        topSourceRow.setOrientation(HORIZONTAL);
        topSourceRow.setGravity(Gravity.CENTER_VERTICAL);
        sourcePillTv = new TextView(ctx);
        sourcePillTv.setText("🎵 汽水音乐 ▾");
        sourcePillTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
        sourcePillTv.setTypeface(Typeface.DEFAULT_BOLD);
        sourcePillTv.setSingleLine(true);
        sourcePillTv.setEllipsize(TextUtils.TruncateAt.END);
        sourcePillTv.setPadding(dp(10), dp(4), dp(10), dp(4));
        sourcePillTv.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) { openMusicSourcePicker(); }
        });
        topSourceRow.addView(sourcePillTv, new LinearLayout.LayoutParams(-2, dp(26)));

        topSourceRow.addView(new View(ctx), new LinearLayout.LayoutParams(0, 1, 1.0f));

        permPillTv = new TextView(ctx);
        permPillTv.setText("开启媒体同步");
        permPillTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f);
        permPillTv.setTypeface(Typeface.DEFAULT_BOLD);
        permPillTv.setSingleLine(true);
        permPillTv.setPadding(dp(9), dp(4), dp(9), dp(4));
        permPillTv.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) { openNotificationListenerSettings(); }
        });
        topSourceRow.addView(permPillTv, new LinearLayout.LayoutParams(-2, dp(26)));

        LinearLayout.LayoutParams tsLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        tsLp.bottomMargin = dp(8);
        addView(topSourceRow, tsLp);

        // 1. Centered rounded-square album cover (92dp x 92dp, 16dp radius, subtle shadow)
        int coverBox = dp(98);
        coverView = new CoverGlowView(ctx);
        coverView.setClickable(true);
        coverView.setContentDescription("打开音乐应用");
        coverView.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                if (host != null) host.onOpenMusicApp();
            }
        });
        LinearLayout.LayoutParams coverLp = new LinearLayout.LayoutParams(coverBox, coverBox);
        coverLp.gravity = Gravity.CENTER_HORIZONTAL;
        coverLp.bottomMargin = dp(5);
        addView(coverView, coverLp);

        // 2. Centered bold song title (17sp) + muted artist (11.5sp)
        titleTv = new TextView(ctx);
        titleTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        titleTv.setTypeface(Typeface.DEFAULT_BOLD);
        titleTv.setSingleLine(true);
        titleTv.setEllipsize(TextUtils.TruncateAt.END);
        titleTv.setGravity(Gravity.CENTER);
        titleTv.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                if (host != null) host.onOpenMusicApp();
            }
        });
        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        titleLp.bottomMargin = dp(2);
        addView(titleTv, titleLp);

        artistTv = new TextView(ctx);
        artistTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        artistTv.setSingleLine(true);
        artistTv.setEllipsize(TextUtils.TruncateAt.END);
        artistTv.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams artistLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        artistLp.bottomMargin = dp(10);
        addView(artistTv, artistLp);

        // 3. Touch-seekable progress bar (22dp hit target) + tabular timestamps
        progressView = new SlimProgressView(ctx);
        LinearLayout.LayoutParams progLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(22));
        addView(progressView, progLp);

        LinearLayout timeRow = new LinearLayout(ctx);
        timeRow.setOrientation(HORIZONTAL);
        posTimeTv = makeTimeTextView(ctx);
        posTimeTv.setText("00:00");
        timeRow.addView(posTimeTv);
        timeRow.addView(new View(ctx), new LinearLayout.LayoutParams(0, 1, 1.0f));
        durTimeTv = makeTimeTextView(ctx);
        durTimeTv.setText("00:00");
        timeRow.addView(durTimeTv);
        LinearLayout.LayoutParams timeLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        timeLp.topMargin = dp(1);
        timeLp.bottomMargin = dp(10);
        addView(timeRow, timeLp);

        // 4. Playback control row flanked by compact Volume − / + buttons
        LinearLayout ctrlRow = new LinearLayout(ctx);
        ctrlRow.setOrientation(HORIZONTAL);
        ctrlRow.setGravity(Gravity.CENTER);

        volDownBtn = makeVolBtn(ctx, "−", AudioManager.ADJUST_LOWER);
        volDownBtn.setContentDescription("减小音量");
        ctrlRow.addView(volDownBtn, makeCtrlLp(32, 6));

        prevBtn = new VectorTransportButton(ctx, VectorTransportButton.KIND_PREV);
        prevBtn.setContentDescription("上一首");
        prevBtn.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                onControlClick(KeyEvent.KEYCODE_MEDIA_PREVIOUS);
            }
        });
        ctrlRow.addView(prevBtn, makeCtrlLp(32, 7));

        playBtn = new VectorTransportButton(ctx, VectorTransportButton.KIND_PLAY_PAUSE);
        playBtn.setContentDescription("播放/暂停");
        playBtn.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                onControlClick(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE);
            }
        });
        ctrlRow.addView(playBtn, makeCtrlLp(42, 7));

        nextBtn = new VectorTransportButton(ctx, VectorTransportButton.KIND_NEXT);
        nextBtn.setContentDescription("下一首");
        nextBtn.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                onControlClick(KeyEvent.KEYCODE_MEDIA_NEXT);
            }
        });
        ctrlRow.addView(nextBtn, makeCtrlLp(32, 6));

        shuffleBtn = new VectorTransportButton(ctx, VectorTransportButton.KIND_SHUFFLE);
        shuffleBtn.setContentDescription("随机/循环");
        shuffleBtn.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                shuffleOn = !shuffleOn;
                shuffleBtn.setToggled(shuffleOn);
                try {
                    ChinaCarMedia.controlSodaPattern(getContext(), shuffleOn ? "RANDOM" : "CYCLE");
                } catch (Throwable ignored) { }
            }
        });
        ctrlRow.addView(shuffleBtn, makeCtrlLp(28, 4));

        heartBtn = new VectorTransportButton(ctx, VectorTransportButton.KIND_HEART);
        heartBtn.setContentDescription("喜欢");
        heartBtn.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                heartOn = !heartOn;
                heartBtn.setToggled(heartOn);
                try {
                    ChinaCarMedia.collectSodaCurrent(getContext(), heartOn);
                } catch (Throwable ignored) { }
            }
        });
        ctrlRow.addView(heartBtn, makeCtrlLp(28, 6));

        volUpBtn = makeVolBtn(ctx, "+", AudioManager.ADJUST_RAISE);
        volUpBtn.setContentDescription("增大音量");
        ctrlRow.addView(volUpBtn, makeCtrlLp(32, 0));

        LinearLayout.LayoutParams ctrlRowLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        ctrlRowLp.bottomMargin = dp(10);
        addView(ctrlRow, ctrlRowLp);

        // 5. Thin hairline divider + clean "歌词" header (tap toggles demo preview cleanly)
        dividerView = new View(ctx);
        LinearLayout.LayoutParams divLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Math.max(1, dp(0.8f)));
        divLp.bottomMargin = dp(6);
        addView(dividerView, divLp);

        lyricsHeaderRow = new LinearLayout(ctx);
        lyricsHeaderRow.setOrientation(HORIZONTAL);
        lyricsHeaderRow.setGravity(Gravity.CENTER_VERTICAL);
        lyricsHeaderRow.setPadding(0, dp(2), 0, dp(4));
        lyricsHeaderRow.setClickable(true);
        lyricsHeaderRow.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                toggleDemoPreview();
            }
        });

        lyricsTitleTv = new TextView(ctx);
        lyricsTitleTv.setText("歌词");
        lyricsTitleTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        lyricsTitleTv.setTypeface(Typeface.DEFAULT_BOLD);
        lyricsHeaderRow.addView(lyricsTitleTv);

        lyricsHeaderRow.addView(new View(ctx), new LinearLayout.LayoutParams(0, 1, 1.0f));

        lyricsMetaTv = new TextView(ctx);
        lyricsMetaTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        lyricsMetaTv.setSingleLine(true);
        lyricsMetaTv.setEllipsize(TextUtils.TruncateAt.END);
        lyricsMetaTv.setGravity(Gravity.END);
        lyricsHeaderRow.addView(lyricsMetaTv, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        addView(lyricsHeaderRow, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        // 6. Spacious 5-line centered synced lyrics canvas (long-press toggles demo preview too)
        lyricsCanvas = new SyncedLyricsCanvas(ctx);
        lyricsCanvas.setMinimumHeight(dp(110));
        lyricsCanvas.setLongClickable(true);
        lyricsCanvas.setOnLongClickListener(new OnLongClickListener() {
            @Override
            public boolean onLongClick(View v) {
                toggleDemoPreview();
                return true;
            }
        });
        addView(lyricsCanvas, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1.0f));

        refreshDisplayFromState();
        applyTheme();
    }

    @Override
    public void onWindowFocusChanged(boolean hasWindowFocus) {
        super.onWindowFocusChanged(hasWindowFocus);
        if (hasWindowFocus) updatePermissionBanner();
    }

    private TextView makeVolBtn(Context ctx, String label, final int direction) {
        TextView b = new TextView(ctx);
        b.setText(label);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setGravity(Gravity.CENTER);
        b.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                try {
                    AudioManager am = (AudioManager) getContext().getSystemService(Context.AUDIO_SERVICE);
                    if (am != null) am.adjustStreamVolume(AudioManager.STREAM_MUSIC, direction, AudioManager.FLAG_SHOW_UI);
                } catch (Throwable ignored) { }
            }
        });
        return b;
    }

    private void openMusicSourcePicker() {
        final String[] labels = {"汽水音乐", "QQ音乐车机", "网易云音乐", "酷我音乐", "蓝牙音乐", "演示歌词试听"};
        final String[] keys = {"汽水音乐", "QQ音乐", "网易云", "酷我", "蓝牙音乐", "__DEMO__"};
        new AlertDialog.Builder(getContext())
            .setTitle("选择音乐音源")
            .setItems(labels, new DialogInterface.OnClickListener() {
                public void onClick(DialogInterface d, int which) {
                    String key = keys[which];
                    if ("__DEMO__".equals(key)) {
                        toggleDemoPreview();
                        return;
                    }
                    try {
                        String[] pkgs = ChinaCarMedia.resolveAliasPackages(key);
                        android.content.pm.PackageManager pm = getContext().getPackageManager();
                        for (int i = 0; i < pkgs.length; i++) {
                            Intent li = pm.getLaunchIntentForPackage(pkgs[i]);
                            if (li != null) {
                                getContext().startActivity(li.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                                return;
                            }
                        }
                    } catch (Throwable ignored) { }
                    if (host != null) host.onOpenMusicApp();
                    else Toast.makeText(getContext(), "未安装 " + labels[which], Toast.LENGTH_SHORT).show();
                }
            })
            .setNegativeButton("取消", null)
            .show();
    }

    private void openNotificationListenerSettings() {
        Context c = getContext();
        try {
            c.startActivity(new Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (Throwable ignored) {
            try {
                c.startActivity(new Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            } catch (Throwable ignored2) { }
        }
    }

    private void updatePermissionBanner() {
        if (permPillTv == null) return;
        boolean show = !demoActive && !MediaWatcher.hasNotificationAccess(getContext());
        permPillTv.setVisibility(show ? VISIBLE : GONE);
    }

    private void toggleDemoPreview() {
        if (demoActive) stopDemoPreview();
        else startDemoPreview();
    }

    private void stopDemoPreview() {
        demoActive = false;
        demoPlaying = false;
        accentColor = extractedAmbient;
        cachedGlowColor = 0;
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
            sourcePillTv.setText("🎵 演示试听 ▾");
            titleTv.setText(DEMO_TITLE);
            artistTv.setText(DEMO_ARTIST);
            coverView.setArtwork(null, true);
            coverView.setPlaying(demoPlaying);
            playBtn.setPlaying(demoPlaying);
            lyricsCanvas.setLyrics(demoLyrics);
            lyricsCanvas.setPlaying(demoPlaying);
            long pos = currentPositionMs();
            updateTimeLabels(pos, DEMO_DURATION_MS);
            progressView.setProgress((float) pos / (float) DEMO_DURATION_MS, true);
            updateLyricsMetaLabel();
            updatePermissionBanner();
            return;
        }
        String srcLbl = realSource.length() > 0 ? formatSourceLabel(realSource) : "选择音源";
        sourcePillTv.setText("🎵 " + srcLbl + " ▾");
        titleTv.setText(realTitle.length() > 0 ? realTitle : "未在播放 · 轻点选择音源");
        artistTv.setText(realArtist.length() > 0 ? realArtist : "支持汽水 / QQ / 网易云 / 酷我 / 蓝牙歌词同步");
        coverView.setArtwork(realArt, false);
        coverView.setPlaying(realPlaying);
        playBtn.setPlaying(realPlaying);
        lyricsCanvas.setLyrics(realLyrics);
        lyricsCanvas.setPlaying(realPlaying);
        long pos = currentPositionMs();
        updateTimeLabels(pos, realDurMs);
        progressView.setProgress(realDurMs > 0L ? (float) pos / (float) realDurMs : 0f, realDurMs > 0L);
        updateLyricsMetaLabel();
        updatePermissionBanner();
    }

    private void updateLyricsMetaLabel() {
        if (demoActive) {
            lyricsMetaTv.setText(DEMO_SOURCE + " · 轻点关闭");
            return;
        }
        if ("netease".equalsIgnoreCase(realLyricSource)) {
            lyricsMetaTv.setText("网易云 · " + (realArtist.length() > 0 ? realArtist : "同步歌词"));
        } else if ("lrclib".equalsIgnoreCase(realLyricSource)) {
            lyricsMetaTv.setText("LRCLIB · " + (realArtist.length() > 0 ? realArtist : "同步歌词"));
        } else if ("cache".equalsIgnoreCase(realLyricSource)) {
            lyricsMetaTv.setText(formatSourceLabel(realSource) + " · 已缓存");
        } else if (realTitle.length() > 0) {
            lyricsMetaTv.setText(formatSourceLabel(realSource) + " · 轻点演示");
        } else {
            lyricsMetaTv.setText("轻点演示");
        }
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

    private GradientDrawable pillDrawable(int bg, int radiusDp, int stroke) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(bg);
        g.setCornerRadius(dp(radiusDp));
        if ((stroke >>> 24) > 0) g.setStroke(Math.max(1, dp(1)), stroke);
        return g;
    }

    private void applyTheme() {
        // Transparent outer background: parent Cristal.Glass owns frosted blur & border.
        clearBackground();

        int primaryText = lightMode ? 0xFF0E2040 : 0xFFFFFFFF;
        int mutedText = lightMode ? 0xFF536C8F : 0xB8DDEEFF;
        int timeText = lightMode ? 0xFF6A81A2 : 0x99CFE6FA;
        int dividerColor = lightMode ? 0x1F0E2040 : 0x26FFFFFF;
        int pillBg = lightMode ? 0x160F235E : 0x24FFFFFF;
        int pillStroke = lightMode ? 0x220F235E : 0x33FFFFFF;

        sourcePillTv.setTextColor(primaryText);
        sourcePillTv.setBackground(pillDrawable(pillBg, 13, pillStroke));
        permPillTv.setTextColor(0xFFFFFFFF);
        permPillTv.setBackground(pillDrawable(0xCC0A84FF, 13, 0));
        volDownBtn.setTextColor(primaryText);
        volDownBtn.setBackground(pillDrawable(pillBg, 16, pillStroke));
        volUpBtn.setTextColor(primaryText);
        volUpBtn.setBackground(pillDrawable(pillBg, 16, pillStroke));

        titleTv.setTextColor(primaryText);
        artistTv.setTextColor(mutedText);
        posTimeTv.setTextColor(timeText);
        durTimeTv.setTextColor(timeText);
        dividerView.setBackgroundColor(dividerColor);
        lyricsTitleTv.setTextColor(demoActive ? mixColors(accentColor, 0xFF7CE0FF, 0.5f) : (lightMode ? 0xFF28426A : 0xCCFFFFFF));
        lyricsMetaTv.setTextColor(timeText);

        coverView.setColors(accentColor, lightMode);
        progressView.setColors(accentColor, lightMode);
        prevBtn.setColors(accentColor, lightMode);
        playBtn.setColors(accentColor, lightMode);
        nextBtn.setColors(accentColor, lightMode);
        shuffleBtn.setColors(accentColor, lightMode);
        heartBtn.setColors(accentColor, lightMode);
        lyricsCanvas.setColors(accentColor, lightMode);
        invalidate();
    }

    private static final class Api21 {
        static void setTabular(TextView tv) {
            try {
                tv.setFontFeatureSettings("tnum");
            } catch (Throwable ignored) { }
        }
    }

    private TextView makeTimeTextView(Context ctx) {
        TextView tv = new TextView(ctx);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
        tv.setTypeface(Typeface.MONOSPACE);
        if (Build.VERSION.SDK_INT >= 21) {
            Api21.setTabular(tv);
        }
        return tv;
    }

    private LinearLayout.LayoutParams makeCtrlLp(int sizeDp, int rightMarginDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp));
        lp.rightMargin = dp(rightMarginDp);
        return lp;
    }

    private void notifyAmbient(int color) {
        if (host != null) host.onAmbientColor(color);
        if (ambientListener != null) ambientListener.onAmbientColor(color);
    }

    private int dp(float v) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()));
    }

    private void clearBackground() {
        if (Build.VERSION.SDK_INT >= 16) setBackground(null);
        else clearBgLegacy();
    }

    @SuppressWarnings("deprecation")
    private void clearBgLegacy() {
        setBackgroundDrawable(null);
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

    private static int clampByte(int v) {
        return v < 0 ? 0 : (v > 255 ? 255 : v);
    }

    private static String safeTrim(String s) {
        return s == null ? "" : s.trim();
    }

    // ── Centered 92dp rounded-square cover with soft shadow & ocean-vinyl fallback ──

    private final class CoverGlowView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();
        private final RectF shadowRect = new RectF();
        private final RectF arcRect = new RectF();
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
                spinDeg = (spinDeg + dtSec * 16.0f) % 360.0f;
                invalidate();
            }
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float w = getWidth();
            float h = getHeight();
            if (w <= 0 || h <= 0) return;

            float side = Math.min(dp(92), Math.min(w, h) - dp(12));
            float left = (w - side) * 0.5f;
            float top = (h - side) * 0.5f - dp(1);
            float radius = dp(16);
            rect.set(left, top, left + side, top + side);

            // Soft layered drop shadow + subtle ambient color lift underneath cover.
            paint.setStyle(Paint.Style.FILL);
            paint.setShader(null);
            shadowRect.set(rect.left + dp(2), rect.top + dp(5), rect.right - dp(2), rect.bottom + dp(6));
            paint.setColor(light ? 0x220A1E3D : 0x55000814);
            canvas.drawRoundRect(shadowRect, radius, radius, paint);

            float cx = rect.centerX();
            float cy = rect.centerY();
            paint.setShader(new RadialGradient(cx, cy + dp(3), side * 0.66f,
                    new int[]{blendAlpha(accent, light ? 0x33 : 0x4A), 0x00000000},
                    null, Shader.TileMode.CLAMP));
            canvas.drawCircle(cx, cy + dp(3), side * 0.66f, paint);
            paint.setShader(null);

            clipPath.reset();
            clipPath.addRoundRect(rect, radius, radius, Path.Direction.CW);

            if (art != null && !art.isRecycled()) {
                canvas.save();
                canvas.clipPath(clipPath);
                int bw = art.getWidth();
                int bh = art.getHeight();
                int crop = Math.min(bw, bh);
                int sx = (bw - crop) / 2;
                int sy = (bh - crop) / 2;
                srcRect.set(sx, sy, sx + crop, sy + crop);
                canvas.drawBitmap(art, srcRect, rect, paint);
                canvas.restore();
            } else {
                canvas.save();
                canvas.clipPath(clipPath);
                paint.setShader(new LinearGradient(rect.left, rect.top, rect.right, rect.bottom,
                        demoVinyl ? 0xFF13367A : 0xFF0F2654, 0xFF071226, Shader.TileMode.CLAMP));
                canvas.drawRect(rect, paint);
                paint.setShader(null);

                float discR = side * 0.40f;
                canvas.save();
                canvas.rotate(spinDeg, cx, cy);
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(0xD8081224);
                canvas.drawCircle(cx, cy, discR, paint);

                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(dp(0.8f));
                paint.setColor(0x2E8ED8FF);
                canvas.drawCircle(cx, cy, discR * 0.84f, paint);
                canvas.drawCircle(cx, cy, discR * 0.66f, paint);
                canvas.drawCircle(cx, cy, discR * 0.48f, paint);

                paint.setColor(0x4D9CE0FF);
                arcRect.set(cx - discR * 0.76f, cy - discR * 0.76f, cx + discR * 0.76f, cy + discR * 0.76f);
                canvas.drawArc(arcRect, -50, 38, false, paint);
                canvas.restore();

                float centerR = discR * 0.34f;
                paint.setStyle(Paint.Style.FILL);
                paint.setShader(new LinearGradient(cx - centerR, cy - centerR, cx + centerR, cy + centerR,
                        mixColors(accent, 0xFF7CE0FF, 0.55f), accent, Shader.TileMode.CLAMP));
                canvas.drawCircle(cx, cy, centerR, paint);
                paint.setShader(null);
                drawWhaleTail(canvas, cx, cy, centerR * 0.62f);
                canvas.restore();
            }

            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(dp(0.8f));
            paint.setColor(light ? 0x260E2040 : 0x38FFFFFF);
            canvas.drawRoundRect(rect, radius, radius, paint);
        }

        private void drawWhaleTail(Canvas canvas, float cx, float cy, float s) {
            whaleTailPath.reset();
            whaleTailPath.moveTo(cx, cy + s * 0.72f);
            whaleTailPath.quadTo(cx - s * 0.08f, cy + s * 0.10f, cx - s * 0.92f, cy - s * 0.25f);
            whaleTailPath.quadTo(cx - s * 0.42f, cy - s * 0.56f, cx, cy - s * 0.08f);
            whaleTailPath.quadTo(cx + s * 0.42f, cy - s * 0.56f, cx + s * 0.92f, cy - s * 0.25f);
            whaleTailPath.quadTo(cx + s * 0.08f, cy + s * 0.10f, cx, cy + s * 0.72f);
            whaleTailPath.close();
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0xF2FFFFFF);
            canvas.drawPath(whaleTailPath, paint);
        }
    }

    // ── Slim 3dp crisp white progress bar with 10dp thumb dot ──

    private final class SlimProgressView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF track = new RectF();
        private final RectF fill = new RectF();
        private float progress;
        private boolean showThumb;
        private int accent = DEFAULT_ACCENT;
        private boolean light;

        SlimProgressView(Context ctx) {
            super(ctx);
            setClickable(true);
        }

        void setProgress(float p, boolean hasDuration) {
            if (seekingDrag) return;
            progress = p < 0f ? 0f : (p > 1f ? 1f : p);
            showThumb = hasDuration;
            invalidate();
        }

        void setColors(int acc, boolean isLight) {
            accent = acc;
            light = isLight;
            invalidate();
        }

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            long dur = currentDurationMs();
            if (dur <= 0L) return super.onTouchEvent(event);
            float thumbR = dp(5);
            float trackW = Math.max(1f, getWidth() - thumbR * 2f);
            float frac = (event.getX() - thumbR) / trackW;
            if (frac < 0f) frac = 0f;
            if (frac > 1f) frac = 1f;
            long targetMs = Math.round(frac * dur);
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                seekingDrag = true;
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                progress = frac;
                showThumb = true;
                updateTimeLabels(targetMs, dur);
                invalidate();
                return true;
            } else if (action == MotionEvent.ACTION_MOVE) {
                progress = frac;
                updateTimeLabels(targetMs, dur);
                invalidate();
                return true;
            } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                seekingDrag = false;
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(false);
                if (action == MotionEvent.ACTION_UP) {
                    progress = frac;
                    if (demoActive) {
                        demoPosAnchorMs = targetMs;
                        demoAnchorElapsed = SystemClock.elapsedRealtime();
                        lyricsCanvas.kickAnimation();
                    } else {
                        MediaWatcher.seekActiveTo(targetMs);
                        realPosMs = targetMs;
                        realPosAnchorElapsed = SystemClock.elapsedRealtime();
                    }
                    updateTimeLabels(targetMs, dur);
                }
                invalidate();
                return true;
            }
            return super.onTouchEvent(event);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float w = getWidth();
            float h = getHeight();
            if (w <= 0) return;

            float barH = dp(3);
            float cy = h * 0.5f;
            float thumbR = dp(5);
            track.set(thumbR, cy - barH * 0.5f, w - thumbR, cy + barH * 0.5f);

            paint.setStyle(Paint.Style.FILL);
            paint.setColor(light ? 0x260E2040 : 0x36FFFFFF);
            canvas.drawRoundRect(track, barH * 0.5f, barH * 0.5f, paint);

            float fillW = track.width() * progress;
            int fillCol = light ? 0xFF0E2040 : 0xFFFFFFFF;
            if (fillW > 0.5f) {
                fill.set(track.left, track.top, track.left + fillW, track.bottom);
                paint.setColor(fillCol);
                canvas.drawRoundRect(fill, barH * 0.5f, barH * 0.5f, paint);
            }

            if (showThumb) {
                float px = track.left + fillW;
                paint.setColor(light ? 0x280E2040 : blendAlpha(mixColors(accent, 0xFFFFFFFF, 0.7f), 0x4D));
                canvas.drawCircle(px, cy, thumbR + dp(2), paint);
                paint.setColor(fillCol);
                canvas.drawCircle(px, cy, thumbR, paint);
            }
        }
    }

    // ── Vector Canvas transport buttons (no emoji) ──

    private final class VectorTransportButton extends View {
        static final int KIND_PREV = 0;
        static final int KIND_PLAY_PAUSE = 1;
        static final int KIND_NEXT = 2;
        static final int KIND_SHUFFLE = 3;
        static final int KIND_HEART = 4;

        private final int kind;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private final RectF oval = new RectF();
        private boolean playing;
        private boolean toggled;
        private int accent = DEFAULT_ACCENT;
        private boolean light;

        VectorTransportButton(Context ctx, int kind) {
            super(ctx);
            this.kind = kind;
            setClickable(true);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
        }

        void setPlaying(boolean p) {
            playing = p;
            invalidate();
        }

        void setToggled(boolean t) {
            toggled = t;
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
            float r = Math.min(w, h) * 0.5f;

            if (kind == KIND_PLAY_PAUSE) {
                // Solid crisp white 44dp circle with dark icon (inverted on light mode).
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(light ? 0x220E2040 : 0x40000814);
                canvas.drawCircle(cx, cy + dp(1.5f), r - dp(0.5f), paint);

                paint.setColor(light ? 0xFF0E2040 : 0xFFFFFFFF);
                canvas.drawCircle(cx, cy, r - dp(1), paint);

                paint.setColor(light ? 0xFFFFFFFF : 0xFF0B1528);
                float s = r * 0.34f;
                if (playing) {
                    float barW = s * 0.52f;
                    float gap = s * 0.34f;
                    oval.set(cx - gap - barW, cy - s, cx - gap, cy + s);
                    canvas.drawRoundRect(oval, dp(1.8f), dp(1.8f), paint);
                    oval.set(cx + gap, cy - s, cx + gap + barW, cy + s);
                    canvas.drawRoundRect(oval, dp(1.8f), dp(1.8f), paint);
                } else {
                    path.reset();
                    path.moveTo(cx - s * 0.50f, cy - s * 0.96f);
                    path.lineTo(cx + s * 1.05f, cy);
                    path.lineTo(cx - s * 0.50f, cy + s * 0.96f);
                    path.close();
                    canvas.drawPath(path, paint);
                }
                return;
            }

            int baseIcon = light ? 0xCC0E2040 : 0xE6FFFFFF;
            int mutedIcon = light ? 0x8028426A : 0x99DDEEFF;
            float strokeW = dp(1.7f);

            if (kind == KIND_PREV) {
                float s = r * 0.42f;
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(baseIcon);
                oval.set(cx - s * 0.95f, cy - s * 0.85f, cx - s * 0.62f, cy + s * 0.85f);
                canvas.drawRoundRect(oval, dp(1), dp(1), paint);
                path.reset();
                path.moveTo(cx + s * 0.82f, cy - s * 0.85f);
                path.lineTo(cx - s * 0.45f, cy);
                path.lineTo(cx + s * 0.82f, cy + s * 0.85f);
                path.close();
                canvas.drawPath(path, paint);
            } else if (kind == KIND_NEXT) {
                float s = r * 0.42f;
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(baseIcon);
                oval.set(cx + s * 0.62f, cy - s * 0.85f, cx + s * 0.95f, cy + s * 0.85f);
                canvas.drawRoundRect(oval, dp(1), dp(1), paint);
                path.reset();
                path.moveTo(cx - s * 0.82f, cy - s * 0.85f);
                path.lineTo(cx + s * 0.45f, cy);
                path.lineTo(cx - s * 0.82f, cy + s * 0.85f);
                path.close();
                canvas.drawPath(path, paint);
            } else if (kind == KIND_SHUFFLE) {
                float s = r * 0.46f;
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(strokeW);
                paint.setColor(toggled ? mixColors(accent, 0xFF7CE0FF, 0.5f) : mutedIcon);
                // Two crossing curves + small arrowheads
                path.reset();
                path.moveTo(cx - s, cy - s * 0.48f);
                path.lineTo(cx - s * 0.42f, cy - s * 0.48f);
                path.cubicTo(cx - s * 0.08f, cy - s * 0.48f, cx + s * 0.08f, cy + s * 0.48f, cx + s * 0.45f, cy + s * 0.48f);
                path.lineTo(cx + s * 0.92f, cy + s * 0.48f);
                canvas.drawPath(path, paint);

                path.reset();
                path.moveTo(cx - s, cy + s * 0.48f);
                path.lineTo(cx - s * 0.42f, cy + s * 0.48f);
                path.cubicTo(cx - s * 0.08f, cy + s * 0.48f, cx + s * 0.08f, cy - s * 0.48f, cx + s * 0.45f, cy - s * 0.48f);
                path.lineTo(cx + s * 0.92f, cy - s * 0.48f);
                canvas.drawPath(path, paint);

                // Arrow tips
                path.reset();
                path.moveTo(cx + s * 0.62f, cy - s * 0.78f);
                path.lineTo(cx + s * 0.96f, cy - s * 0.48f);
                path.lineTo(cx + s * 0.62f, cy - s * 0.18f);
                canvas.drawPath(path, paint);

                path.reset();
                path.moveTo(cx + s * 0.62f, cy + s * 0.18f);
                path.lineTo(cx + s * 0.96f, cy + s * 0.48f);
                path.lineTo(cx + s * 0.62f, cy + s * 0.78f);
                canvas.drawPath(path, paint);
            } else if (kind == KIND_HEART) {
                float s = r * 0.44f;
                path.reset();
                path.moveTo(cx, cy + s * 0.85f);
                path.cubicTo(cx - s * 1.15f, cy + s * 0.18f, cx - s * 1.10f, cy - s * 0.92f, cx, cy - s * 0.30f);
                path.cubicTo(cx + s * 1.10f, cy - s * 0.92f, cx + s * 1.15f, cy + s * 0.18f, cx, cy + s * 0.85f);
                path.close();
                if (toggled) {
                    paint.setStyle(Paint.Style.FILL);
                    paint.setColor(0xFFFF5E8A);
                    canvas.drawPath(path, paint);
                } else {
                    paint.setStyle(Paint.Style.STROKE);
                    paint.setStrokeWidth(strokeW);
                    paint.setColor(mutedIcon);
                    canvas.drawPath(path, paint);
                }
            }
        }
    }

    // ── Spacious 5-line synced lyrics canvas + thin cyan/white spectrum fallback ──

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
        private int specGradH;
        private int specGradColor;
        private boolean specGradLight;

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
            specGradColor = 0;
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
                progressView.setProgress(dur > 0L ? (float) pos / (float) dur : 0f, dur > 0L);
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
            float alphaLerp = 1.0f - (float) Math.exp(-8.5 * dt);
            smoothIdx += (targetIdx - smoothIdx) * alphaLerp;
            boolean settling = Math.abs(targetIdx - smoothIdx) >= 0.002f;
            if (!settling) smoothIdx = targetIdx;

            float cx = w * 0.5f;
            float cy = h * 0.5f;
            float lineStep = Math.max(dp(26), Math.min(dp(38), h / 5.0f));
            float maxTextW = w - dp(8);

            int baseIdx = Math.round(smoothIdx);
            int start = Math.max(0, baseIdx - 2);
            int end = Math.min(lines.size() - 1, baseIdx + 2);

            int activeCol = light ? 0xFF0A214A : 0xFFFFFFFF;
            int idleCol = light ? 0xFF3E5980 : 0xFFDCEEFF;
            int glowCol = mixColors(accent, 0xFF7CE0FF, 0.55f);

            for (int i = start; i <= end; i++) {
                float delta = i - smoothIdx;
                float dist = Math.abs(delta);
                if (dist > 2.6f) continue;

                float y = cy + delta * lineStep;
                boolean isCenter = dist < 0.48f;
                float sp = isCenter ? 15.0f : (dist < 1.4f ? 12.0f : 11.5f);
                float pxSize = TypedValue.applyDimension(
                        TypedValue.COMPLEX_UNIT_SP, sp, getResources().getDisplayMetrics());

                int alpha;
                if (dist < 0.5f) {
                    alpha = 255;
                } else if (dist < 1.5f) {
                    alpha = Math.round(255f - (dist - 0.5f) * 105f); // 255 -> 150
                } else {
                    alpha = Math.round(150f - (dist - 1.5f) * 85f);  // 150 -> 65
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
                    glowPaint.setColor(blendAlpha(glowCol, light ? 0x20 : 0x42));
                    canvas.drawText(text, cx, baseline + dp(0.6f), glowPaint);
                    canvas.drawText(text, cx - dp(0.7f), baseline, glowPaint);
                    canvas.drawText(text, cx + dp(0.7f), baseline, glowPaint);
                }

                textPaint.setColor(blendAlpha(isCenter ? activeCol : idleCol, alpha));
                canvas.drawText(text, cx, baseline, textPaint);
            }
            return settling;
        }

        private void drawSpectrum(Canvas canvas, int w, int h) {
            float sidePad = dp(18);
            float availW = w - sidePad * 2;
            float gap = dp(6);
            float barW = Math.max(dp(2.5f), Math.min(dp(4.0f), (availW - gap * (SPEC_BARS - 1)) / SPEC_BARS));
            float startX = (w - (barW * SPEC_BARS + gap * (SPEC_BARS - 1))) * 0.5f;
            float maxBarH = h * 0.52f;
            float minBarH = dp(5);
            float midY = h * 0.44f;

            if (specGradH != h || specGradColor != accent || specGradLight != light) {
                specGradH = h;
                specGradColor = accent;
                specGradLight = light;
                int topCol = light ? mixColors(accent, 0xFF0E2040, 0.3f) : 0xFFFFFFFF;
                int botCol = blendAlpha(mixColors(accent, 0xFF7CE0FF, 0.65f), light ? 0x99 : 0xB8);
                barPaint.setShader(new LinearGradient(0, midY - maxBarH * 0.5f, 0, midY + maxBarH * 0.5f,
                        topCol, botCol, Shader.TileMode.CLAMP));
            }

            boolean active = isCurrentlyPlaying();
            barPaint.setStyle(Paint.Style.FILL);
            for (int i = 0; i < SPEC_BARS; i++) {
                float normCenter = 1.0f - Math.abs((i - (SPEC_BARS - 1) * 0.5f) / (SPEC_BARS * 0.5f));
                float wave = 0.5f + 0.5f * (float) Math.sin(phaseSec * (active ? 3.2f : 1.0f) + i * 0.68f)
                        * (0.65f + 0.35f * (float) Math.cos(phaseSec * (active ? 2.1f : 0.7f) - i * 0.42f));
                float amp = active ? (0.16f + 0.84f * wave * (0.45f + 0.55f * normCenter))
                                   : (0.10f + 0.08f * wave * (0.5f + 0.5f * normCenter));
                float bh = Math.max(minBarH, maxBarH * amp);
                float left = startX + i * (barW + gap);
                barRect.set(left, midY - bh * 0.5f, left + barW, midY + bh * 0.5f);
                canvas.drawRoundRect(barRect, barW * 0.5f, barW * 0.5f, barPaint);
            }

            textPaint.setTextSize(TypedValue.applyDimension(
                    TypedValue.COMPLEX_UNIT_SP, 11.5f, getResources().getDisplayMetrics()));
            textPaint.setTypeface(Typeface.DEFAULT);
            textPaint.setColor(light ? 0xFF567093 : 0xA8CFE6FA);
            String hint = realTitle.length() > 0 ? "暂无同步歌词" : "轻点「歌词」试听滚动歌词";
            canvas.drawText(hint, w * 0.5f, midY + maxBarH * 0.5f + dp(22), textPaint);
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
