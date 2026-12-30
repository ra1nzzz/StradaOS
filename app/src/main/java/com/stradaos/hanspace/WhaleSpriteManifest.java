package com.stradaos.hanspace;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * 解析 `assets/whale_sprites/manifest.json` 的纯 Java 模型与帧调度器。
 * 零 android.* 依赖；严格遵循 Java 8 / minSdk 16 语法。
 */
public final class WhaleSpriteManifest {

    public static final String DEFAULT_CHARACTER_ID = "whale-girl";
    public static final long SLEEP_IDLE_TIMEOUT_MS = 60000L;

    public static final class StateSpec {
        public final String name;
        public final String sheet;
        public final int frames;
        public final int fps;
        public final String playback;
        public final String motion;
        public final int[] frameMs;
        public final int totalDurationMs;

        public StateSpec(String name, String sheet, int frames, int fps,
                         String playback, String motion, int[] frameMs) {
            this.name = name != null ? name : "";
            this.sheet = sheet != null ? sheet : "";
            this.frames = Math.max(1, frames);
            this.fps = Math.max(1, fps);
            this.playback = normalizePlayback(playback);
            this.motion = motion != null ? motion.trim().toLowerCase(Locale.US) : "";
            if (frameMs != null && frameMs.length == this.frames) {
                this.frameMs = new int[frameMs.length];
                int sum = 0;
                for (int i = 0; i < frameMs.length; i++) {
                    int d = Math.max(16, frameMs[i]);
                    this.frameMs[i] = d;
                    sum += d;
                }
                this.totalDurationMs = Math.max(16, sum);
            } else {
                this.frameMs = new int[0];
                int per = Math.max(16, (int) Math.round(1000.0 / this.fps));
                this.totalDurationMs = per * this.frames;
            }
        }

        private static String normalizePlayback(String pb) {
            if (pb == null) return "loop";
            String v = pb.trim().toLowerCase(Locale.US);
            if ("blink".equals(v) || "pingpong".equals(v) || "once".equals(v) || "loop".equals(v)) {
                return v;
            }
            return "loop";
        }
    }

    public final String characterId;
    public final String characterName;
    public final String credit;
    public final int stageSize;
    private final Map<String, StateSpec> states;

    private WhaleSpriteManifest(String characterId, String characterName, String credit,
                                int stageSize, Map<String, StateSpec> states) {
        this.characterId = characterId != null ? characterId : DEFAULT_CHARACTER_ID;
        this.characterName = characterName != null ? characterName : "鲸鱼娘";
        this.credit = credit != null ? credit : "";
        this.stageSize = stageSize > 0 ? stageSize : 110;
        this.states = Collections.unmodifiableMap(new LinkedHashMap<String, StateSpec>(states));
    }

    public static WhaleSpriteManifest empty() {
        return new WhaleSpriteManifest(DEFAULT_CHARACTER_ID, "鲸鱼娘", "", 110,
            new LinkedHashMap<String, StateSpec>());
    }

    public static WhaleSpriteManifest parseJson(String json) {
        if (json == null || json.trim().length() == 0) {
            return empty();
        }
        try {
            JSONObject root = new JSONObject(json);
            String charId = root.optString("default", DEFAULT_CHARACTER_ID);
            JSONObject chars = root.optJSONObject("characters");
            if (chars == null) return empty();
            JSONObject ch = chars.optJSONObject(charId);
            if (ch == null) {
                Iterator<String> keys = chars.keys();
                if (keys.hasNext()) {
                    charId = keys.next();
                    ch = chars.optJSONObject(charId);
                }
            }
            if (ch == null) return empty();
            String charName = ch.optString("name", "鲸鱼娘");
            String credit = ch.optString("credit", "");
            JSONObject meta = ch.optJSONObject("meta");
            int stageSize = meta != null ? meta.optInt("stageSize", 110) : 110;

            Map<String, StateSpec> map = new LinkedHashMap<String, StateSpec>();
            JSONObject stObj = ch.optJSONObject("states");
            if (stObj != null) {
                Iterator<String> it = stObj.keys();
                while (it.hasNext()) {
                    String key = it.next();
                    JSONObject s = stObj.optJSONObject(key);
                    if (s == null) continue;
                    String sheet = s.optString("sheet", key + ".png");
                    int frames = s.optInt("frames", 1);
                    int fps = s.optInt("fps", 2);
                    String playback = s.optString("playback", "loop");
                    String motion = s.optString("motion", "");
                    int[] frameMs = null;
                    JSONArray fmArr = s.optJSONArray("frameMs");
                    if (fmArr != null && fmArr.length() > 0) {
                        frameMs = new int[fmArr.length()];
                        for (int i = 0; i < fmArr.length(); i++) {
                            frameMs[i] = fmArr.optInt(i, 200);
                        }
                    }
                    map.put(key, new StateSpec(key, sheet, frames, fps, playback, motion, frameMs));
                }
            }
            return new WhaleSpriteManifest(charId, charName, credit, stageSize, map);
        } catch (Throwable ignored) {
            return empty();
        }
    }

    public StateSpec getState(String name) {
        return name != null ? states.get(name) : null;
    }

    public Map<String, StateSpec> getStates() {
        return states;
    }

    public int size() {
        return states.size();
    }

    /**
     * 计算当前帧下标：支持 blink / loop / pingpong / once 以及自定义 frameMs 时间表。
     */
    public static int computeFrameIndex(StateSpec spec, long stateElapsedMs, float blinkClose) {
        if (spec == null || spec.frames <= 1) return 0;
        int n = spec.frames;
        if ("blink".equals(spec.playback)) {
            if (blinkClose > 0.45f) return Math.min(1, n - 1);
            if (blinkClose > 0.15f) return Math.min(2, n - 1);
            return 0;
        }
        long elapsed = stateElapsedMs > 0L ? stateElapsedMs : 0L;
        boolean hasCustom = spec.frameMs != null && spec.frameMs.length == n;

        if ("once".equals(spec.playback)) {
            if (hasCustom) {
                long acc = 0L;
                for (int i = 0; i < n; i++) {
                    acc += spec.frameMs[i];
                    if (elapsed < acc) return i;
                }
                return n - 1;
            }
            long per = Math.max(16L, Math.round(1000.0 / spec.fps));
            int idx = (int) (elapsed / per);
            return idx >= n ? n - 1 : idx;
        }

        if ("pingpong".equals(spec.playback)) {
            int cycleLen = 2 * (n - 1);
            if (hasCustom) {
                long cycleMs = 0L;
                for (int c = 0; c < cycleLen; c++) {
                    int fi = c < n ? c : (cycleLen - c);
                    cycleMs += spec.frameMs[fi];
                }
                long mod = elapsed % Math.max(16L, cycleMs);
                long acc = 0L;
                for (int c = 0; c < cycleLen; c++) {
                    int fi = c < n ? c : (cycleLen - c);
                    acc += spec.frameMs[fi];
                    if (mod < acc) return fi;
                }
                return 0;
            }
            long per = Math.max(16L, Math.round(1000.0 / spec.fps));
            int pos = (int) ((elapsed / per) % cycleLen);
            return pos < n ? pos : (cycleLen - pos);
        }

        // 默认 loop
        if (hasCustom) {
            long mod = elapsed % Math.max(16L, (long) spec.totalDurationMs);
            long acc = 0L;
            for (int i = 0; i < n; i++) {
                acc += spec.frameMs[i];
                if (mod < acc) return i;
            }
            return n - 1;
        }
        long per = Math.max(16L, Math.round(1000.0 / spec.fps));
        return (int) ((elapsed / per) % n);
    }

    /**
     * 将引擎 8 状态 + 表情 + 互动动作 + 空闲休眠时间映射到 15 张 Q 版鲸鱼娘精灵表。
     */
    public static String mapEngineToSpriteState(WhaleAvatarEngine.AvatarState state,
                                                WhaleAvatarEngine.ExpressionKind expr,
                                                String activePetAction,
                                                long idleDurationMs) {
        if (activePetAction != null && activePetAction.length() > 0) {
            String act = activePetAction.trim().toLowerCase(Locale.US);
            if ("eat".equals(act) || "play".equals(act) || "joy".equals(act)
                || "celebrate".equals(act) || "welcome".equals(act)
                || "drag".equals(act) || "walk".equals(act) || "wake".equals(act)) {
                return act;
            }
        }
        if (state == null) state = WhaleAvatarEngine.AvatarState.IDLE;
        switch (state) {
            case ERROR:
                return "error";
            case THINKING:
                return "think";
            case WORKING:
                return "working";
            case WAITING:
                return "wait";
            case SUCCESS:
                return "celebrate";
            case SPEAKING:
                return expr == WhaleAvatarEngine.ExpressionKind.HAPPY ? "joy" : "welcome";
            case LISTENING:
                return "wake";
            case IDLE:
            default:
                if (idleDurationMs >= SLEEP_IDLE_TIMEOUT_MS) return "sleep";
                if (expr == WhaleAvatarEngine.ExpressionKind.HAPPY) return "joy";
                if (expr == WhaleAvatarEngine.ExpressionKind.SHY_TSUNDERE) return "play";
                if (expr == WhaleAvatarEngine.ExpressionKind.SLEEPY) return "sleep";
                if (expr == WhaleAvatarEngine.ExpressionKind.ALERT) return "disappointed";
                return "idle";
        }
    }
}
