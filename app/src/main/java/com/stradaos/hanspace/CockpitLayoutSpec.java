package com.stradaos.hanspace;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.regex.Pattern;

/**
 * Declarative JSON layout DSL for the HanSpace 2.0 cockpit with strict validation,
 * guaranteed Base 3-Column Fallback on malformed payloads, 5 built-in presets,
 * patch composition, and a 5-step undo store. Pure Java (org.json only).
 */
public final class CockpitLayoutSpec {

    public static final int SCHEMA_VERSION = 1;
    public static final int MAX_JSON_BYTES = 32768;
    public static final String PREF_LAYOUT_JSON = HanPrefs.KEY_LAYOUT_JSON;
    public static final String PREF_AUTO_DRIVE_LAYOUT = HanPrefs.KEY_AUTO_DRIVE_LAYOUT;
    public static final String PREF_DRIVING_PRESET = HanPrefs.KEY_DRIVING_PRESET;

    public static final String PRESET_DEFAULT = "default_three_col";
    public static final String PRESET_NAV_FOCUS = "nav_focus";
    public static final String PRESET_PILOT_COMPANION = "pilot_companion";
    public static final String PRESET_MUSIC_THEATER = "music_theater";
    public static final String PRESET_EV_GEEK = "ev_geek";
    public static final String PRESET_PARKED_LOUNGE = "parked_lounge";
    public static final String PRESET_CAR_STAGE = "car_stage";

    public static final String[] PRESET_IDS = {
        PRESET_DEFAULT,
        PRESET_NAV_FOCUS,
        PRESET_PILOT_COMPANION,
        PRESET_MUSIC_THEATER,
        PRESET_EV_GEEK,
        PRESET_PARKED_LOUNGE,
        PRESET_CAR_STAGE
    };

    public static final String[] ALLOWED_WIDGETS = {
        "ai_pilot",
        "amap_nav",
        "music_lyrics",
        "vehicle_telemetry",
        "ac_seat_quick",
        "trip_energy",
        "sentry_12v",
        "weather_lunar",
        "quick_apps",
        "custom_card",
        "spacer",
        "han_car_model"
    };

    public static final String[] WALLPAPER_MODES = {
        HanPrefs.WALLPAPER_LIVE_OCEAN,
        HanPrefs.WALLPAPER_LIVE_STARLIGHT,
        HanPrefs.WALLPAPER_LIVE_RAIN_NEON,
        HanPrefs.WALLPAPER_LIVE_DAWN,
        HanPrefs.WALLPAPER_VIDEO
    };

    private static final Set<String> WIDGET_SET = new HashSet<String>(Arrays.asList(ALLOWED_WIDGETS));
    private static final Set<String> WALLPAPER_SET = new HashSet<String>(Arrays.asList(WALLPAPER_MODES));
    private static final Pattern HEX_COLOR = Pattern.compile("^#[0-9A-Fa-f]{6}$");
    private static final Pattern MIRAGE_WALLPAPER = Pattern.compile("^mirage:[A-Za-z0-9_\\-]{1,32}$");

    public static boolean isAllowedWallpaperMode(String mode) {
        if (mode == null) return false;
        String m = mode.trim();
        if (m.isEmpty()) return true;
        return WALLPAPER_SET.contains(m) || MIRAGE_WALLPAPER.matcher(m).matches();
    }

    public static final class WidgetSpec {
        public final String type;
        public final float heightWeight;
        public final String title;
        public final JSONObject params;

        public WidgetSpec(String type, float heightWeight, String title, JSONObject params) {
            this.type = type;
            this.heightWeight = Math.max(0.15f, heightWeight);
            this.title = title != null ? title : "";
            this.params = copyJson(params);
        }

        public JSONObject toJson() {
            JSONObject o = new JSONObject();
            put(o, "type", type);
            put(o, "heightWeight", round2(heightWeight));
            if (title.length() > 0) put(o, "title", title);
            if (params.length() > 0) put(o, "params", copyJson(params));
            return o;
        }
    }

    public static final class ColumnSpec {
        public final float weight;
        public final List<WidgetSpec> widgets;

        public ColumnSpec(float weight, List<WidgetSpec> widgets) {
            this.weight = Math.max(0.15f, weight);
            this.widgets = Collections.unmodifiableList(new ArrayList<WidgetSpec>(widgets));
        }

        public JSONObject toJson() {
            JSONObject o = new JSONObject();
            put(o, "weight", round2(weight));
            JSONArray wArr = new JSONArray();
            for (WidgetSpec w : widgets) wArr.put(w.toJson());
            put(o, "widgets", wArr);
            return o;
        }
    }

    public static final class ThemeSpec {
        public final String accentHex;
        public final float glassAlpha;
        public final int cornerRadiusDp;
        public final String wallpaperMode;
        public final boolean floatingCards;

        public ThemeSpec(String accentHex, float glassAlpha, int cornerRadiusDp) {
            this(accentHex, glassAlpha, cornerRadiusDp, "", true);
        }

        public ThemeSpec(String accentHex, float glassAlpha, int cornerRadiusDp,
                         String wallpaperMode, boolean floatingCards) {
            this.accentHex = (accentHex != null && HEX_COLOR.matcher(accentHex).matches()) ? accentHex.toUpperCase(Locale.US) : "#3B82F6";
            this.glassAlpha = clamp(glassAlpha, 0.35f, 0.95f);
            this.cornerRadiusDp = Math.max(8, Math.min(32, cornerRadiusDp));
            String wm = wallpaperMode != null ? wallpaperMode.trim() : "";
            this.wallpaperMode = isAllowedWallpaperMode(wm) ? wm : "";
            this.floatingCards = floatingCards;
        }

        public JSONObject toJson() {
            JSONObject o = new JSONObject();
            put(o, "accentHex", accentHex);
            put(o, "glassAlpha", round2(glassAlpha));
            put(o, "cornerRadiusDp", cornerRadiusDp);
            put(o, "wallpaperMode", wallpaperMode);
            put(o, "floatingCards", floatingCards);
            return o;
        }
    }

    public final int version;
    public final String presetId;
    public final List<ColumnSpec> columns;
    public final ThemeSpec theme;
    public final boolean fallbackTriggered;
    public final String validationError;

    public CockpitLayoutSpec(int version, String presetId, List<ColumnSpec> columns, ThemeSpec theme,
                             boolean fallbackTriggered, String validationError) {
        this.version = version;
        this.presetId = presetId != null ? presetId : PRESET_DEFAULT;
        this.columns = Collections.unmodifiableList(new ArrayList<ColumnSpec>(columns));
        this.theme = theme != null ? theme : new ThemeSpec("#3B82F6", 0.78f, 20);
        this.fallbackTriggered = fallbackTriggered;
        this.validationError = validationError != null ? validationError : "";
    }

    public JSONObject toJson() {
        JSONObject o = new JSONObject();
        put(o, "version", version);
        put(o, "presetId", presetId);
        JSONArray cArr = new JSONArray();
        for (ColumnSpec c : columns) cArr.put(c.toJson());
        put(o, "columns", cArr);
        put(o, "theme", theme.toJson());
        put(o, "fallbackTriggered", fallbackTriggered);
        if (validationError.length() > 0) put(o, "validationError", validationError);
        return o;
    }

    public static CockpitLayoutSpec defaultThreeColumn() {
        return defaultThreeColumn(false, "");
    }

    private static CockpitLayoutSpec defaultThreeColumn(boolean fallback, String error) {
        List<ColumnSpec> cols = new ArrayList<ColumnSpec>();
        cols.add(col(0.28f, w("ai_pilot")));
        cols.add(col(0.44f, w("amap_nav")));
        cols.add(col(0.28f, w("music_lyrics")));
        return new CockpitLayoutSpec(SCHEMA_VERSION, PRESET_DEFAULT, cols,
                new ThemeSpec("#3B82F6", 0.78f, 20), fallback, error);
    }

    public static CockpitLayoutSpec preset(String presetId) {
        String id = presetId != null ? presetId.trim().toLowerCase(Locale.US) : "";
        if (PRESET_DEFAULT.equals(id)) {
            return defaultThreeColumn(false, "");
        }
        if (PRESET_NAV_FOCUS.equals(id)) {
            List<ColumnSpec> cols = new ArrayList<ColumnSpec>();
            cols.add(col(0.22f, w("ai_pilot")));
            cols.add(col(0.56f, w("amap_nav")));
            cols.add(col(0.22f, w("music_lyrics", 0.58f), w("vehicle_telemetry", 0.42f)));
            return new CockpitLayoutSpec(SCHEMA_VERSION, PRESET_NAV_FOCUS, cols,
                    new ThemeSpec("#2563EB", 0.80f, 18), false, "");
        }
        if (PRESET_PILOT_COMPANION.equals(id)) {
            List<ColumnSpec> cols = new ArrayList<ColumnSpec>();
            cols.add(col(0.40f, w("ai_pilot")));
            cols.add(col(0.36f, w("amap_nav")));
            cols.add(col(0.24f, w("music_lyrics")));
            return new CockpitLayoutSpec(SCHEMA_VERSION, PRESET_PILOT_COMPANION, cols,
                    new ThemeSpec("#38BDF8", 0.76f, 22), false, "");
        }
        if (PRESET_MUSIC_THEATER.equals(id)) {
            List<ColumnSpec> cols = new ArrayList<ColumnSpec>();
            cols.add(col(0.24f, w("ai_pilot")));
            cols.add(col(0.32f, w("amap_nav")));
            cols.add(col(0.44f, w("music_lyrics")));
            return new CockpitLayoutSpec(SCHEMA_VERSION, PRESET_MUSIC_THEATER, cols,
                    new ThemeSpec("#60A5FA", 0.74f, 24), false, "");
        }
        if (PRESET_EV_GEEK.equals(id)) {
            List<ColumnSpec> cols = new ArrayList<ColumnSpec>();
            cols.add(col(0.28f, w("ai_pilot", 0.62f), w("ac_seat_quick", 0.38f)));
            cols.add(col(0.40f, w("amap_nav")));
            cols.add(col(0.32f, w("vehicle_telemetry", 0.36f), w("trip_energy", 0.34f), w("sentry_12v", 0.30f)));
            return new CockpitLayoutSpec(SCHEMA_VERSION, PRESET_EV_GEEK, cols,
                    new ThemeSpec("#10B981", 0.82f, 18), false, "");
        }
        if (PRESET_PARKED_LOUNGE.equals(id)) {
            List<ColumnSpec> cols = new ArrayList<ColumnSpec>();
            cols.add(col(0.30f, w("ai_pilot")));
            cols.add(col(0.40f, w("spacer")));
            cols.add(col(0.30f, w("weather_lunar", 0.44f), w("music_lyrics", 0.56f)));
            return new CockpitLayoutSpec(SCHEMA_VERSION, PRESET_PARKED_LOUNGE, cols,
                    new ThemeSpec("#38BDF8", 0.60f, 24, "live_ocean", true), false, "");
        }
        if (PRESET_CAR_STAGE.equals(id)) {
            List<ColumnSpec> cols = new ArrayList<ColumnSpec>();
            cols.add(col(0.27f, w("ai_pilot")));
            cols.add(col(0.46f, w("han_car_model")));
            cols.add(col(0.27f, w("music_lyrics")));
            return new CockpitLayoutSpec(SCHEMA_VERSION, PRESET_CAR_STAGE, cols,
                    new ThemeSpec("#38BDF8", 0.72f, 26, "live_ocean", true), false, "");
        }
        return defaultThreeColumn(true, "未知预设：" + presetId + "，已回退至默认三栏布局。");
    }

    /** Resolves adaptive layout between parked lounge (P gear, <=1 km/h) and driving preset. */
    public static CockpitLayoutSpec resolveAdaptiveLayout(String gear, float speedKmh, String preferredDrivingPreset) {
        String g = gear != null ? gear.trim().toUpperCase(Locale.US) : "";
        boolean parkedSpeed = Float.isNaN(speedKmh) || speedKmh <= 1.0f;
        if ("P".equals(g) && parkedSpeed) {
            return preset(PRESET_PARKED_LOUNGE);
        }
        boolean moving = !Float.isNaN(speedKmh) && speedKmh > 1.0f;
        if (moving || "D".equals(g) || "R".equals(g) || "N".equals(g)) {
            String pref = preferredDrivingPreset != null ? preferredDrivingPreset.trim().toLowerCase(Locale.US) : "";
            if (!pref.isEmpty() && !PRESET_PARKED_LOUNGE.equals(pref)) {
                CockpitLayoutSpec chosen = preset(pref);
                if (!chosen.fallbackTriggered) return chosen;
            }
            return defaultThreeColumn(false, "");
        }
        return defaultThreeColumn(false, "");
    }

    public static JSONArray listPresetsJson() {
        JSONArray arr = new JSONArray();
        String[][] meta = {
            {PRESET_DEFAULT, "默认三栏（稳态）"},
            {PRESET_NAV_FOCUS, "导航优先（大图）"},
            {PRESET_PILOT_COMPANION, "大肥鱼伴驾"},
            {PRESET_MUSIC_THEATER, "音乐剧场"},
            {PRESET_EV_GEEK, "极客三电"},
            {PRESET_PARKED_LOUNGE, "驻车休憩（壁纸+大肥鱼）"},
            {PRESET_CAR_STAGE, "龙颜车模舞台（比亚迪汉交互车模）"}
        };
        for (String[] row : meta) {
            JSONObject o = new JSONObject();
            put(o, "id", row[0]);
            put(o, "label", row[1]);
            arr.put(o);
        }
        return arr;
    }

    public static CockpitLayoutSpec parseOrFallback(String json) {
        if (json == null || json.trim().isEmpty()) {
            return defaultThreeColumn(true, "布局 JSON 为空，已回退默认三栏。");
        }
        int bytes;
        try {
            bytes = json.getBytes("UTF-8").length;
        } catch (Throwable e) {
            bytes = json.length() * 2;
        }
        if (bytes > MAX_JSON_BYTES) {
            return defaultThreeColumn(true, "布局 JSON 超过 32KB 上限，已回退默认三栏。");
        }

        JSONObject root;
        try {
            root = new JSONObject(json);
        } catch (JSONException e) {
            return defaultThreeColumn(true, "布局 JSON 解析失败：" + e.getMessage());
        }

        int ver = root.optInt("version", SCHEMA_VERSION);
        if (ver != SCHEMA_VERSION) {
            return defaultThreeColumn(true, "不支持的布局版本：" + ver);
        }
        String presetId = root.optString("presetId", "custom").trim();
        if (presetId.isEmpty()) presetId = "custom";

        JSONArray colsArr = root.optJSONArray("columns");
        if (colsArr == null || colsArr.length() < 1 || colsArr.length() > 4) {
            return defaultThreeColumn(true, "列数量必须在 1–4 之间，已回退默认三栏。");
        }

        List<ColumnSpec> rawCols = new ArrayList<ColumnSpec>();
        float totalWeight = 0f;
        for (int i = 0; i < colsArr.length(); i++) {
            JSONObject cObj = colsArr.optJSONObject(i);
            if (cObj == null) {
                return defaultThreeColumn(true, "第 " + (i + 1) + " 列格式非法。");
            }
            float cw = (float) cObj.optDouble("weight", 1.0 / colsArr.length());
            if (Float.isNaN(cw) || Float.isInfinite(cw)) {
                return defaultThreeColumn(true, "第 " + (i + 1) + " 列权重非法。");
            }
            cw = Math.max(0.15f, cw);
            JSONArray wArr = cObj.optJSONArray("widgets");
            if (wArr == null || wArr.length() < 1 || wArr.length() > 4) {
                return defaultThreeColumn(true, "第 " + (i + 1) + " 列组件数量必须在 1–4 之间。");
            }
            List<WidgetSpec> widgets = new ArrayList<WidgetSpec>();
            for (int j = 0; j < wArr.length(); j++) {
                JSONObject wObj = wArr.optJSONObject(j);
                if (wObj == null) {
                    return defaultThreeColumn(true, "第 " + (i + 1) + " 列组件 " + (j + 1) + " 格式非法。");
                }
                String type = wObj.optString("type", "").trim();
                if (!WIDGET_SET.contains(type)) {
                    return defaultThreeColumn(true, "不支持的组件类型：" + type + "，已回退默认三栏。");
                }
                float hw = (float) wObj.optDouble("heightWeight", 1.0 / wArr.length());
                if (Float.isNaN(hw) || Float.isInfinite(hw)) {
                    return defaultThreeColumn(true, "组件权重非法：" + type);
                }
                String title = wObj.optString("title", "");
                JSONObject params = wObj.optJSONObject("params");
                widgets.add(new WidgetSpec(type, hw, title, params));
            }
            rawCols.add(new ColumnSpec(cw, widgets));
            totalWeight += cw;
        }

        // Normalize column weights to sum to 1.0f.
        List<ColumnSpec> normalized = new ArrayList<ColumnSpec>();
        for (ColumnSpec c : rawCols) {
            normalized.add(new ColumnSpec(c.weight / totalWeight, c.widgets));
        }

        ThemeSpec theme;
        JSONObject tObj = root.optJSONObject("theme");
        if (tObj != null) {
            String hex = tObj.optString("accentHex", "#3B82F6").trim();
            if (!HEX_COLOR.matcher(hex).matches()) {
                return defaultThreeColumn(true, "非法主题色：" + hex + "，必须为 #RRGGBB。");
            }
            double ga = tObj.optDouble("glassAlpha", 0.78);
            if (Double.isNaN(ga) || Double.isInfinite(ga)) ga = 0.78;
            int radius = tObj.optInt("cornerRadiusDp", 20);
            String wm = tObj.optString("wallpaperMode", "").trim();
            if (!isAllowedWallpaperMode(wm)) {
                return defaultThreeColumn(true, "不支持的壁纸模式：" + wm);
            }
            boolean floating = tObj.optBoolean("floatingCards", true);
            theme = new ThemeSpec(hex, (float) ga, radius, wm, floating);
        } else {
            theme = new ThemeSpec("#3B82F6", 0.78f, 20);
        }

        return new CockpitLayoutSpec(SCHEMA_VERSION, presetId, normalized, theme, false, "");
    }

    public static CockpitLayoutSpec composeFromPatch(CockpitLayoutSpec base, JSONObject patch) {
        CockpitLayoutSpec effectiveBase = base != null ? base : defaultThreeColumn();
        if (patch == null || patch.length() == 0) {
            return effectiveBase;
        }
        if (patch.has("layout") && patch.optJSONObject("layout") != null) {
            return parseOrFallback(patch.optJSONObject("layout").toString());
        }

        JSONObject root = effectiveBase.toJson();
        put(root, "presetId", "custom");
        JSONArray cols = root.optJSONArray("columns");
        if (cols == null || cols.length() == 0) {
            cols = defaultThreeColumn().toJson().optJSONArray("columns");
            put(root, "columns", cols);
        }

        applyColumnWeightPatch(cols, 0, patch, "left_weight");
        applyColumnWeightPatch(cols, 1, patch, "center_weight");
        applyColumnWeightPatch(cols, 2, patch, "right_weight");

        applyColumnWidgetPatch(cols, 0, patch, "left_widget");
        applyColumnWidgetPatch(cols, 1, patch, "center_widget");
        applyColumnWidgetPatch(cols, 2, patch, "right_widget");

        if (patch.has("custom_card")) {
            Object cc = patch.opt("custom_card");
            JSONObject params = new JSONObject();
            String title = "自定义卡片";
            if (cc instanceof JSONObject) {
                JSONObject ccObj = (JSONObject) cc;
                title = ccObj.optString("title", title);
                put(params, "body", ccObj.optString("body", ""));
            } else if (cc != null) {
                put(params, "body", String.valueOf(cc));
            }
            JSONObject targetCol = cols.optJSONObject(cols.length() - 1);
            if (targetCol != null) {
                JSONArray wArr = targetCol.optJSONArray("widgets");
                if (wArr != null && wArr.length() < 4) {
                    JSONObject cardObj = new JSONObject();
                    put(cardObj, "type", "custom_card");
                    put(cardObj, "heightWeight", 0.35);
                    put(cardObj, "title", title);
                    put(cardObj, "params", params);
                    wArr.put(cardObj);
                }
            }
        }

        JSONObject theme = root.optJSONObject("theme");
        if (theme == null) {
            theme = new JSONObject();
            put(root, "theme", theme);
        }
        if (patch.has("accent")) {
            put(theme, "accentHex", patch.optString("accent", "#3B82F6"));
        }
        if (patch.has("glass_alpha")) {
            put(theme, "glassAlpha", patch.optDouble("glass_alpha", 0.78));
        }
        if (patch.has("corner_radius_dp")) {
            put(theme, "cornerRadiusDp", patch.optInt("corner_radius_dp", 20));
        }
        if (patch.has("wallpaper_mode")) {
            put(theme, "wallpaperMode", patch.optString("wallpaper_mode", ""));
        }
        if (patch.has("floating_cards")) {
            put(theme, "floatingCards", patch.optBoolean("floating_cards", true));
        }

        return parseOrFallback(root.toString());
    }

    private static void applyColumnWeightPatch(JSONArray cols, int idx, JSONObject patch, String key) {
        if (!patch.has(key) || idx >= cols.length()) return;
        JSONObject col = cols.optJSONObject(idx);
        if (col != null) {
            put(col, "weight", patch.optDouble(key, col.optDouble("weight", 0.33)));
        }
    }

    private static void applyColumnWidgetPatch(JSONArray cols, int idx, JSONObject patch, String key) {
        if (!patch.has(key) || idx >= cols.length()) return;
        String wType = patch.optString(key, "").trim();
        JSONObject col = cols.optJSONObject(idx);
        if (col != null) {
            JSONArray wArr = new JSONArray();
            JSONObject wObj = new JSONObject();
            put(wObj, "type", wType);
            put(wObj, "heightWeight", 1.0);
            wArr.put(wObj);
            put(col, "widgets", wArr);
        }
    }

    private static ColumnSpec col(float weight, WidgetSpec... widgets) {
        return new ColumnSpec(weight, Arrays.asList(widgets));
    }

    private static WidgetSpec w(String type) {
        return new WidgetSpec(type, 1.0f, "", new JSONObject());
    }

    private static WidgetSpec w(String type, float heightWeight) {
        return new WidgetSpec(type, heightWeight, "", new JSONObject());
    }

    private static float clamp(float v, float lo, float hi) {
        if (Float.isNaN(v) || Float.isInfinite(v)) return lo;
        return Math.max(lo, Math.min(hi, v));
    }

    private static double round2(float v) {
        return Math.round(v * 100.0) / 100.0;
    }

    private static JSONObject copyJson(JSONObject src) {
        if (src == null) return new JSONObject();
        try {
            return new JSONObject(src.toString());
        } catch (JSONException e) {
            return new JSONObject();
        }
    }

    private static void put(JSONObject o, String k, Object v) {
        try { o.put(k, v); } catch (JSONException ignored) { }
    }

    /** Thread-safe layout state store with 5-step undo stack and optional persistence hook. */
    public static final class LayoutStore {

        public interface Listener {
            void onLayoutChanged(CockpitLayoutSpec spec);
        }

        public interface Persist {
            String load(String key);
            void save(String key, String value);
        }

        public static final int MAX_UNDO = 5;
        private static final LayoutStore INSTANCE = new LayoutStore();

        private final CopyOnWriteArrayList<Listener> listeners = new CopyOnWriteArrayList<Listener>();
        private final List<CockpitLayoutSpec> undoStack = new ArrayList<CockpitLayoutSpec>();
        private CockpitLayoutSpec current = defaultThreeColumn();
        private Persist persist;

        public static LayoutStore getInstance() {
            return INSTANCE;
        }

        public static LayoutStore createInMemory() {
            return new LayoutStore();
        }

        public synchronized CockpitLayoutSpec getCurrent() {
            return current;
        }

        public synchronized boolean canUndo() {
            return !undoStack.isEmpty();
        }

        public synchronized int undoDepth() {
            return undoStack.size();
        }

        public void addListener(Listener l) {
            if (l != null && !listeners.contains(l)) listeners.add(l);
        }

        public void removeListener(Listener l) {
            if (l != null) listeners.remove(l);
        }

        public synchronized void attachPersist(Persist p) {
            this.persist = p;
        }

        public synchronized CockpitLayoutSpec loadFromPersist() {
            if (persist == null) return current;
            String raw = persist.load(PREF_LAYOUT_JSON);
            if (raw != null && raw.trim().length() > 0) {
                CockpitLayoutSpec loaded = parseOrFallback(raw);
                current = loaded;
            }
            return current;
        }

        public CockpitLayoutSpec applyPreset(String presetId) {
            CockpitLayoutSpec next = preset(presetId);
            return commit(next, !next.fallbackTriggered);
        }

        public CockpitLayoutSpec applyJson(String json) {
            CockpitLayoutSpec next = parseOrFallback(json);
            return commit(next, !next.fallbackTriggered);
        }

        public CockpitLayoutSpec applyPatch(JSONObject patch) {
            CockpitLayoutSpec base;
            synchronized (this) {
                base = current;
            }
            CockpitLayoutSpec next = composeFromPatch(base, patch);
            return commit(next, !next.fallbackTriggered);
        }

        public CockpitLayoutSpec undo() {
            CockpitLayoutSpec prev;
            Persist p;
            synchronized (this) {
                if (undoStack.isEmpty()) return current;
                prev = undoStack.remove(undoStack.size() - 1);
                current = prev;
                p = persist;
            }
            if (p != null) {
                try { p.save(PREF_LAYOUT_JSON, prev.toJson().toString()); } catch (Throwable ignored) { }
            }
            notifyListeners(prev);
            return prev;
        }

        public CockpitLayoutSpec resetToDefault() {
            CockpitLayoutSpec next = defaultThreeColumn(false, "");
            return commit(next, true);
        }

        private CockpitLayoutSpec commit(CockpitLayoutSpec next, boolean shouldPersist) {
            Persist p;
            synchronized (this) {
                if (current != null) {
                    undoStack.add(current);
                    while (undoStack.size() > MAX_UNDO) undoStack.remove(0);
                }
                current = next;
                p = persist;
            }
            if (shouldPersist && p != null) {
                try { p.save(PREF_LAYOUT_JSON, next.toJson().toString()); } catch (Throwable ignored) { }
            }
            notifyListeners(next);
            return next;
        }

        private void notifyListeners(CockpitLayoutSpec spec) {
            for (Listener l : listeners) {
                try { l.onLayoutChanged(spec); } catch (Throwable ignored) { }
            }
        }
    }
}
