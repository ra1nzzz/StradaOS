package com.stradaos.hanspace;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.List;
import java.util.Locale;

/**
 * Dynamic declarative layout renderer for HanSpace 2.0.
 * Converts any {@link CockpitLayoutSpec} into a multi-column frosted cockpit tree while
 * preserving persistent {@link HanAiPilotCard}, {@link HanMapCard}, and {@link HanMusicLyricsView}
 * instances across live switches. Guarantees automatic fallback to the Base 3-Column layout on any error.
 */
public class CockpitLayoutEngine extends FrameLayout {

    public interface Host {
        void onOpenBydCockpit();
        void onOpen360();
        void onOpenAmap();
        void onOpenMusic();
        void onOpenInterconnect();
        void onOpenApps();
        void onOpenWallpaperPicker();
        void onFallback(String reason);
        void onActuation();
    }

    private final float k;
    private boolean light = false;
    private boolean portrait = false;
    private int accent = HanSpace.COBALT;
    private Host host;

    private final HanAiPilotCard aiCard;
    private final HanMapCard mapCard;
    private final HanMusicLyricsView musicCard;

    private CockpitLayoutSpec currentSpec;
    private String lastRenderedPresetId = null;
    private Cristal.Stage glassStage;
    private final java.util.List<View> leftSideCols = new java.util.ArrayList<View>();
    private final java.util.List<View> rightSideCols = new java.util.ArrayList<View>();
    private boolean sideRetracted = false;
    private BydHal.Snapshot lastSnap;
    private JSONObject lastLedger;
    private Weather.Now lastWeather;
    private ChinaLunar.LunarDate lastLunar;
    private String lastClockHm = "12:00";
    private String lastDateLunar = "";

    // Live-updated telemetry TextViews inside dynamically created widget cards
    private TextView vtSocTv, vtEvTv, vtFuelTv, vtGearTv, vt12vTv;
    private TextView[] vtTyreTvs = new TextView[4];
    private TextView acStateTv, acLeftTv, acRightTv, acWindTv, acPurTv;
    private TextView trBmsTv, trProjTv, trRollTv, trSummaryTv;
    private LinearLayout trBarsRow;
    private TextView snHealthTv, snArmTv, snCountTv;
    private TextView wlClockTv, wlDateTv, wlTempTv, wlDescTv, wlAqiTv, wlLunarTv;
    private HanCarModelView carModelView;

    public CockpitLayoutEngine(Context c, float scale, boolean portrait,
                               HanAiPilotCard aiCard, HanMapCard mapCard, HanMusicLyricsView musicCard) {
        super(c);
        this.k = scale > 0f ? scale : 1f;
        this.portrait = portrait;
        this.aiCard = aiCard;
        this.mapCard = mapCard;
        this.musicCard = musicCard;
        this.currentSpec = CockpitLayoutSpec.defaultThreeColumn();
        setClipChildren(false);
        setClipToPadding(false);
        setBackgroundColor(0x00000000);
        setClickable(false);
    }

    public void setHost(Host host) { this.host = host; }

    public void setGlassStage(Cristal.Stage stage) {
        this.glassStage = stage;
    }

    public boolean isSideCardsRetracted() {
        return sideRetracted;
    }

    public int getSideColumnWidthPx(boolean left) {
        java.util.List<View> list = left ? leftSideCols : rightSideCols;
        int maxW = 0;
        for (int i = 0; i < list.size(); i++) {
            int w = list.get(i).getWidth();
            if (w > maxW) maxW = w;
        }
        return maxW;
    }

    public void setSideCardsRetracted(final boolean retracted, boolean animate) {
        this.sideRetracted = retracted;
        applySideRetractList(leftSideCols, -1f, retracted, animate);
        applySideRetractList(rightSideCols, 1f, retracted, animate);
    }

    private void applySideRetractList(java.util.List<View> cols, float dir, final boolean retracted, boolean animate) {
        boolean reduced = HanMotion.isReducedMotion(getContext());
        for (int i = 0; i < cols.size(); i++) {
            final View v = cols.get(i);
            v.animate().cancel();
            int w = v.getWidth() > 0 ? v.getWidth() : px(300);
            float tx = (!reduced && retracted) ? dir * (w + px(40)) : 0f;
            float alpha = retracted ? 0f : 1f;
            if (!animate) {
                v.setTranslationX(tx);
                v.setAlpha(alpha);
                v.setVisibility(retracted ? INVISIBLE : VISIBLE);
            } else if (reduced) {
                if (!retracted) v.setVisibility(VISIBLE);
                v.setTranslationX(0f);
                v.animate().alpha(alpha)
                    .setDuration(HanMotion.DUR_REDUCED)
                    .setInterpolator(HanMotion.EASE_IN_OUT)
                    .withEndAction(new Runnable() {
                        public void run() {
                            if (retracted && sideRetracted) v.setVisibility(INVISIBLE);
                        }
                    }).start();
            } else {
                if (!retracted) v.setVisibility(VISIBLE);
                v.animate().translationX(tx).alpha(alpha)
                    .setDuration(retracted ? HanMotion.DUR_DRAWER_EXIT : HanMotion.DUR_DRAWER_ENTER)
                    .setInterpolator(retracted ? HanMotion.EASE_OUT_FAST : HanMotion.EASE_OUT_EXPO)
                    .withLayer()
                    .withEndAction(new Runnable() {
                        public void run() {
                            if (retracted && sideRetracted) v.setVisibility(INVISIBLE);
                        }
                    }).start();
            }
        }
    }

    public void setLightMode(boolean light) {
        this.light = light;
        if (currentSpec != null) render(currentSpec);
    }

    public void setPortrait(boolean portrait) {
        if (this.portrait == portrait) return;
        this.portrait = portrait;
        if (currentSpec != null) render(currentSpec);
    }

    public void setAccentColor(int accent) {
        this.accent = accent | 0xFF000000;
        if (carModelView != null) carModelView.setAccentColor(this.accent);
    }

    public CockpitLayoutSpec getCurrentSpec() {
        return currentSpec;
    }

    public void updateClockText(String hhmm, String dateLunar) {
        if (hhmm != null && hhmm.length() > 0) this.lastClockHm = hhmm;
        if (dateLunar != null) this.lastDateLunar = dateLunar;
        if (wlClockTv != null) wlClockTv.setText(this.lastClockHm);
        if (wlDateTv != null && this.lastDateLunar.length() > 0) wlDateTv.setText(this.lastDateLunar);
    }

    public void render(CockpitLayoutSpec requested) {
        CockpitLayoutSpec spec = requested != null ? requested : CockpitLayoutSpec.defaultThreeColumn();
        currentSpec = spec;
        clearDynamicRefs();
        leftSideCols.clear();
        rightSideCols.clear();
        detachPersistent(aiCard);
        detachPersistent(mapCard);
        detachPersistent(musicCard);
        removeAllViews();

        try {
            int effAccent = parseHexColor(spec.theme != null ? spec.theme.accentHex : null, accent);
            float gAlpha = spec.theme != null ? clamp(spec.theme.glassAlpha, 0.35f, 0.95f) : 0.78f;
            int radiusDp = spec.theme != null ? Math.round(clamp(spec.theme.cornerRadiusDp, 16f, 32f)) : 28;
            boolean floating = spec.theme == null || spec.theme.floatingCards;
            if (aiCard != null) aiCard.setBackground(null);
            if (mapCard != null) mapCard.setBackground(null);
            if (musicCard != null) musicCard.setBackground(null);

            if (portrait) {
                ScrollView sv = new ScrollView(getContext());
                sv.setVerticalScrollBarEnabled(false);
                sv.setClipChildren(false);
                LinearLayout vCol = new LinearLayout(getContext());
                vCol.setOrientation(LinearLayout.VERTICAL);
                vCol.setClipChildren(false);
                for (int ci = 0; ci < spec.columns.size(); ci++) {
                    CockpitLayoutSpec.ColumnSpec col = spec.columns.get(ci);
                    for (int wi = 0; wi < col.widgets.size(); wi++) {
                        CockpitLayoutSpec.WidgetSpec ws = col.widgets.get(wi);
                        View raw = createWidgetView(ws, effAccent, gAlpha, radiusDp, floating);
                        View wv = wrapInGlassIfNeeded(ws.type, raw, radiusDp, gAlpha, effAccent, floating);
                        int hDp = "ai_pilot".equals(ws.type) ? 430
                            : "amap_nav".equals(ws.type) ? 300
                            : "han_car_model".equals(ws.type) ? 360
                            : "music_lyrics".equals(ws.type) ? 330
                            : "spacer".equals(ws.type) ? 140
                            : "weather_lunar".equals(ws.type) ? 200
                            : 170;
                        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, px(hDp));
                        if (vCol.getChildCount() > 0) lp.topMargin = px(12);
                        vCol.addView(wv, lp);
                    }
                }
                sv.addView(vCol, new FrameLayout.LayoutParams(-1, -2));
                addView(sv, new LayoutParams(-1, -1));
            } else {
                LinearLayout hRow = new LinearLayout(getContext());
                hRow.setOrientation(LinearLayout.HORIZONTAL);
                hRow.setClipChildren(false);
                hRow.setClipToPadding(false);
                int mapColIdx = findMapOrSpacerColumn(spec);
                boolean isConceptADefault = CockpitLayoutSpec.PRESET_DEFAULT.equals(spec.presetId) && spec.columns.size() == 3;
                float[] defaultWeights = {0.26f, 0.48f, 0.26f};
                for (int ci = 0; ci < spec.columns.size(); ci++) {
                    CockpitLayoutSpec.ColumnSpec col = spec.columns.get(ci);
                    LinearLayout colView = new LinearLayout(getContext());
                    colView.setOrientation(LinearLayout.VERTICAL);
                    colView.setClipChildren(false);
                    colView.setClipToPadding(false);
                    colView.setBackgroundColor(0x00000000);
                    colView.setClickable(false);
                    for (int wi = 0; wi < col.widgets.size(); wi++) {
                        CockpitLayoutSpec.WidgetSpec ws = col.widgets.get(wi);
                        View raw = createWidgetView(ws, effAccent, gAlpha, radiusDp, floating);
                        View wv = wrapInGlassIfNeeded(ws.type, raw, radiusDp, gAlpha, effAccent, floating);
                        float hw = ws.heightWeight > 0.05f ? ws.heightWeight : 1f;
                        LinearLayout.LayoutParams wLp = new LinearLayout.LayoutParams(-1, 0, hw);
                        if (wi > 0) wLp.topMargin = px(12);
                        colView.addView(wv, wLp);
                    }
                    float cw = isConceptADefault ? defaultWeights[ci] : (col.weight > 0.05f ? col.weight : 1f);
                    LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(0, -1, cw);
                    if (ci > 0) cLp.leftMargin = px(14);
                    hRow.addView(colView, cLp);
                    if (ci < mapColIdx) leftSideCols.add(colView);
                    else if (ci > mapColIdx) rightSideCols.add(colView);
                }
                addView(hRow, new LayoutParams(-1, -1));
                if (sideRetracted) setSideCardsRetracted(true, false);
            }
            if (lastSnap != null || lastWeather != null || lastLunar != null) {
                refreshTelemetryWidgets(lastSnap, lastLedger, lastWeather, lastLunar);
            }
            updateClockText(lastClockHm, lastDateLunar);
            String nextPresetId = spec.presetId != null ? spec.presetId : "";
            if (lastRenderedPresetId != null && !lastRenderedPresetId.equals(nextPresetId)) {
                HanMotion.animateContentSwitch(this);
            }
            lastRenderedPresetId = nextPresetId;
        } catch (Throwable t) {
            removeAllViews();
            clearDynamicRefs();
            leftSideCols.clear();
            rightSideCols.clear();
            detachPersistent(aiCard);
            detachPersistent(mapCard);
            detachPersistent(musicCard);
            buildGuaranteedFallback();
            if (host != null) host.onFallback(t.getMessage() != null ? t.getMessage() : "layout_render_error");
        }
    }

    private int findMapOrSpacerColumn(CockpitLayoutSpec spec) {
        for (int ci = 0; ci < spec.columns.size(); ci++) {
            List<CockpitLayoutSpec.WidgetSpec> ws = spec.columns.get(ci).widgets;
            for (int wi = 0; wi < ws.size(); wi++) {
                String t = ws.get(wi).type;
                if ("amap_nav".equals(t) || "spacer".equals(t) || "han_car_model".equals(t)) return ci;
            }
        }
        return spec.columns.size() / 2;
    }

    private View wrapInGlassIfNeeded(String type, View raw, int radiusDp, float gAlpha, int effAccent, boolean floating) {
        if ("amap_nav".equals(type) || "spacer".equals(type)) {
            return raw;
        }
        if (glassStage != null) {
            float radDp = radiusDp >= 8 && radiusDp <= 36 ? radiusDp : 24f;
            float clampedAlpha = gAlpha >= 0.35f && gAlpha <= 0.95f ? gAlpha : 0.78f;
            int baseVeil = HanSpace.glassVeil(light);
            int defaultA = (baseVeil >>> 24) & 0xFF;
            int scaledA = Math.max(72, Math.min(238, Math.round(defaultA * (clampedAlpha / 0.78f))));
            int veil = (scaledA << 24) | (baseVeil & 0x00FFFFFF);
            Cristal.Glass g = new Cristal.Glass(getContext(), k, radDp, light, veil, glassStage).softRim();
            g.setClickable(true);
            g.addView(raw, new FrameLayout.LayoutParams(-1, -1));
            return g;
        }
        FrameLayout f = new FrameLayout(getContext());
        f.setClickable(true);
        f.setBackground(floating ? HanSpace.floatingCardDrawable(light, gAlpha, px(radiusDp), effAccent)
            : round(HanSpace.glassVeil(light), radiusDp, HanSpace.glassRim(light)));
        f.addView(raw, new FrameLayout.LayoutParams(-1, -1));
        return f;
    }

    private void buildGuaranteedFallback() {
        currentSpec = CockpitLayoutSpec.defaultThreeColumn();
        LinearLayout hRow = new LinearLayout(getContext());
        hRow.setOrientation(portrait ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        hRow.setClipChildren(false);
        View[] views = {aiCard, mapCard, musicCard};
        String[] types = {"ai_pilot", "amap_nav", "music_lyrics"};
        float[] weights = {0.26f, 0.48f, 0.26f};
        for (int i = 0; i < views.length; i++) {
            View raw = views[i] != null ? views[i] : new View(getContext());
            View v = wrapInGlassIfNeeded(types[i], raw, 28, 0.78f, accent, true);
            LinearLayout.LayoutParams lp = portrait
                ? new LinearLayout.LayoutParams(-1, 0, weights[i])
                : new LinearLayout.LayoutParams(0, -1, weights[i]);
            if (i > 0) {
                if (portrait) lp.topMargin = px(12);
                else lp.leftMargin = px(14);
            }
            hRow.addView(v, lp);
        }
        addView(hRow, new LayoutParams(-1, -1));
    }

    public void refreshTelemetryWidgets(BydHal.Snapshot s, JSONObject ledger, Weather.Now wx, ChinaLunar.LunarDate lunar) {
        this.lastSnap = s;
        this.lastLedger = ledger;
        this.lastWeather = wx;
        this.lastLunar = lunar;

        if (s != null) {
            if (carModelView != null) {
                carModelView.setSnapshot(s);
                carModelView.setPaintId(HanCarModelView.loadSavedPaint(getContext()));
            }
            if (vtSocTv != null) vtSocTv.setText(s.socPct != null ? s.socPct + "%" : "—");
            if (vtEvTv != null) vtEvTv.setText(s.evRangeKm != null ? s.evRangeKm + " km" : "—");
            if (vtFuelTv != null) vtFuelTv.setText(s.fuelRangeKm != null ? s.fuelRangeKm + " km" : "—");
            if (vtGearTv != null) {
                vtGearTv.setText((s.gear != null ? s.gear : "P") + " · "
                    + (s.speedKmh != null ? Math.round(s.speedKmh.floatValue()) + " km/h" : "0 km/h"));
            }
            if (vt12vTv != null) {
                vt12vTv.setText(s.voltage12V != null ? String.format(Locale.US, "%.1fV", s.voltage12V.floatValue()) : "—");
                vt12vTv.setTextColor(s.voltage12V != null && s.voltage12V.floatValue() < 12.0f ? 0xFFFF6B7A : HanSpace.CYAN);
            }
            Integer[] tyres = {s.tyreFlKpa, s.tyreFrKpa, s.tyreRlKpa, s.tyreRrKpa};
            String[] pos = {"左前", "右前", "左后", "右后"};
            for (int i = 0; i < 4; i++) {
                if (vtTyreTvs[i] != null) {
                    int lv = tyres[i] != null ? BydHanDmiProfile.tyreAlertLevel(tyres[i].intValue()) : -1;
                    vtTyreTvs[i].setText(pos[i] + " " + (tyres[i] != null ? BydHanDmiProfile.formatBar(tyres[i].intValue()) : "—"));
                    vtTyreTvs[i].setTextColor(lv == 2 ? 0xFFFF6B7A : lv == 1 ? 0xFFF6C344 : HanSpace.textPrimary(light));
                }
            }
            if (acStateTv != null) acStateTv.setText(Boolean.TRUE.equals(s.acOn) ? "空调开" : "空调关");
            if (acLeftTv != null) acLeftTv.setText((s.acTempLeftC != null ? s.acTempLeftC.intValue() : 22) + "°");
            if (acRightTv != null) acRightTv.setText((s.acTempRightC != null ? s.acTempRightC.intValue() : 22) + "°");
            if (acWindTv != null) acWindTv.setText("风量 " + (s.acWindLevel != null ? s.acWindLevel.intValue() : 2) + "档");
            if (acPurTv != null) acPurTv.setText(Boolean.TRUE.equals(s.pm25PowerOn) ? "绿净开" : "绿净关");

            if (snHealthTv != null) {
                BydSentryTelemetry.BatteryHealth bh = BydSentryTelemetry.evaluate12VGuardian(s.voltage12V, s.socPct);
                snHealthTv.setText(bh == BydSentryTelemetry.BatteryHealth.CRITICAL_CUTOFF ? "临界断电"
                    : bh == BydSentryTelemetry.BatteryHealth.LOW_WARN ? "偏低预警" : "电瓶健康");
                snHealthTv.setTextColor(bh == BydSentryTelemetry.BatteryHealth.CRITICAL_CUTOFF ? 0xFFFF6B7A
                    : bh == BydSentryTelemetry.BatteryHealth.LOW_WARN ? 0xFFF6C344 : 0xFF2CE6B3);
            }
        }
        if (snArmTv != null || snCountTv != null) {
            try {
                BydSentryTelemetry st = BydSentryTelemetry.getInstance(getContext());
                if (snArmTv != null) snArmTv.setText(st.isArmed() ? "已布防" : "未开启");
                if (snCountTv != null) snCountTv.setText("异常事件 " + st.getEvents().size() + " 条");
            } catch (Throwable ignored) { }
        }
        if (ledger != null) {
            if (trBmsTv != null) trBmsTv.setText("表显 " + ledger.optInt("bms_ev_range_km", 0) + "km");
            if (trProjTv != null) trProjTv.setText("实测 " + ledger.optInt("projected_ev_range_km", 0) + "km");
            if (trRollTv != null) trRollTv.setText(String.format(Locale.US, "%.1f 度/百km", ledger.optDouble("rolling_kwh_per_100km", 0.0)));
            if (trSummaryTv != null) {
                JSONArray trips = ledger.optJSONArray("trips");
                JSONArray drains = ledger.optJSONArray("parked_drains");
                trSummaryTv.setText("行程 " + (trips != null ? trips.length() : 0)
                    + " · 驻车掉电 " + (drains != null ? drains.length() : 0)
                    + (ledger.optBoolean("lfp_calibration_due", false) ? " · 建议慢充校准" : ""));
            }
            if (trBarsRow != null) {
                trBarsRow.removeAllViews();
                JSONArray d7 = ledger.optJSONArray("daily_7d");
                int n = d7 != null ? Math.min(7, d7.length()) : 0;
                double maxKm = 1.0;
                for (int i = 0; i < n; i++) {
                    JSONObject b = d7.optJSONObject(i);
                    if (b != null) maxKm = Math.max(maxKm, b.optDouble("total_km", 0.0));
                }
                for (int i = 0; i < 7; i++) {
                    double km = (d7 != null && i < n && d7.optJSONObject(i) != null)
                        ? d7.optJSONObject(i).optDouble("total_km", 0.0) : 0.0;
                    int bh = Math.max(px(4), (int) Math.round(px(28) * (km / maxKm)));
                    FrameLayout slot = new FrameLayout(getContext());
                    View bar = new View(getContext());
                    bar.setBackground(round(km > 0 ? HanSpace.CYAN : HanSpace.soft(light), 3, 0));
                    slot.addView(bar, new FrameLayout.LayoutParams(-1, bh, Gravity.BOTTOM));
                    LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(0, px(30), 1f);
                    if (i > 0) slp.leftMargin = px(4);
                    trBarsRow.addView(slot, slp);
                }
            }
        }
        if (wlTempTv != null) {
            if (wx != null) {
                wlTempTv.setText(Math.round(wx.temp) + "°" + (wx.unit != null ? wx.unit : "C"));
                wlDescTv.setText((wx.city != null && wx.city.length() > 0 ? wx.city + " · " : "") + Weather.describeZh(wx.code));
                wlAqiTv.setText(wx.aqi >= 0 ? "AQI " + wx.aqi + " " + (wx.aqiLabel != null ? wx.aqiLabel : "") : "AQI —");
            } else {
                wlTempTv.setText("24°C");
                wlDescTv.setText("晴朗 · 等待实时定位");
                wlAqiTv.setText("AQI 优 36");
            }
        }
        if (wlLunarTv != null) {
            wlLunarTv.setText(lunar != null ? (lunar.ganZhiYear + lunar.zodiac + "年 " + lunar.monthText + lunar.dayText)
                : ChinaLunar.formatTodayBadge());
        }
    }

    private View createWidgetView(CockpitLayoutSpec.WidgetSpec ws, int effAccent, float gAlpha, int radiusDp, boolean floating) {
        String type = ws != null ? ws.type : "custom_card";
        if ("ai_pilot".equals(type) && aiCard != null) return aiCard;
        if ("amap_nav".equals(type) && mapCard != null) return mapCard;
        if ("music_lyrics".equals(type) && musicCard != null) return musicCard;

        if ("han_car_model".equals(type)) {
            HanCarModelView cm = new HanCarModelView(getContext());
            cm.setLightMode(light);
            cm.setAccentColor(effAccent);
            cm.setSnapshot(lastSnap);
            cm.setHost(new HanCarModelView.Host() {
                public void onOpenCockpit() { if (host != null) host.onOpenBydCockpit(); }
                public void onActuation() { if (host != null) host.onActuation(); }
            });
            carModelView = cm;
            return cm;
        }

        if ("spacer".equals(type)) {
            FrameLayout sp = new FrameLayout(getContext());
            sp.setBackgroundColor(0x00000000);
            sp.setClickable(true);
            sp.setLongClickable(true);
            sp.setOnClickListener(new OnClickListener() {
                public void onClick(View v) { if (host != null) host.onOpenWallpaperPicker(); }
            });
            sp.setOnLongClickListener(new OnLongClickListener() {
                public boolean onLongClick(View v) {
                    if (host != null) host.onOpenWallpaperPicker();
                    return true;
                }
            });
            if (CockpitLayoutSpec.PRESET_PARKED_LOUNGE.equals(currentSpec.presetId)) {
                TextView hint = tv("长按切换动态壁纸", 11, light ? 0xCC0E1D3B : 0xCCF2F7FF, true);
                hint.setPadding(px(14), px(7), px(14), px(7));
                hint.setBackground(round(HanSpace.pill(light), 16, HanSpace.pillEdge(light)));
                FrameLayout.LayoutParams hLp = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
                hLp.bottomMargin = px(12);
                sp.addView(hint, hLp);
            }
            return sp;
        }

        LinearLayout card = glassCard(ws != null && ws.title != null && ws.title.length() > 0 ? ws.title : defaultTitle(type),
            effAccent, gAlpha, radiusDp, floating);
        Context c = getContext();

        if ("vehicle_telemetry".equals(type)) {
            LinearLayout r1 = new LinearLayout(c);
            vtSocTv = metricBox(r1, "SOC", "—", 0xFF2CE6B3);
            vtEvTv = metricBox(r1, "纯电", "—", HanSpace.textPrimary(light));
            vtFuelTv = metricBox(r1, "燃油", "—", HanSpace.textPrimary(light));
            card.addView(r1, topLp(8));
            LinearLayout r2 = new LinearLayout(c);
            vtGearTv = miniBadge(r2, "P · 0 km/h", effAccent);
            vt12vTv = miniBadge(r2, "12.8V", HanSpace.CYAN);
            card.addView(r2, topLp(6));
            LinearLayout tr = new LinearLayout(c);
            for (int i = 0; i < 4; i++) {
                TextView tt = tv("—", 10, HanSpace.textSecondary(light), true);
                tt.setGravity(Gravity.CENTER);
                tt.setPadding(px(4), px(4), px(4), px(4));
                tt.setBackground(round(HanSpace.pill(light), 8, HanSpace.pillEdge(light)));
                vtTyreTvs[i] = tt;
                LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, -2, 1f);
                if (i > 0) tlp.leftMargin = px(4);
                tr.addView(tt, tlp);
            }
            card.addView(tr, topLp(6));
            card.setOnClickListener(new OnClickListener() {
                public void onClick(View v) { if (host != null) host.onOpenBydCockpit(); }
            });
            return card;
        }

        if ("ac_seat_quick".equals(type)) {
            LinearLayout top = new LinearLayout(c);
            acStateTv = actionPill(top, "空调", effAccent, new OnClickListener() {
                public void onClick(View v) {
                    boolean curOn = lastSnap != null && Boolean.TRUE.equals(lastSnap.acOn);
                    BydHal.setAcPower(getContext(), !curOn);
                    if (host != null) host.onActuation();
                }
            });
            acWindTv = actionPill(top, "风量 2档", HanSpace.pill(light), new OnClickListener() {
                public void onClick(View v) {
                    int lv = lastSnap != null && lastSnap.acWindLevel != null ? lastSnap.acWindLevel.intValue() : 2;
                    BydHal.setAcWindLevel(getContext(), lv >= 7 ? 1 : lv + 1);
                    if (host != null) host.onActuation();
                }
            });
            acPurTv = actionPill(top, "绿净", HanSpace.pill(light), new OnClickListener() {
                public void onClick(View v) {
                    boolean on = lastSnap != null && Boolean.TRUE.equals(lastSnap.pm25PowerOn);
                    BydHal.setAirPurifier(getContext(), !on);
                    if (host != null) host.onActuation();
                }
            });
            card.addView(top, topLp(8));

            LinearLayout temps = new LinearLayout(c);
            temps.addView(tempMini("主驾", 1), new LinearLayout.LayoutParams(0, -2, 1f));
            LinearLayout.LayoutParams rtLp = new LinearLayout.LayoutParams(0, -2, 1f);
            rtLp.leftMargin = px(6);
            temps.addView(tempMini("副驾", 2), rtLp);
            card.addView(temps, topLp(6));
            return card;
        }

        if ("trip_energy".equals(type)) {
            LinearLayout r = new LinearLayout(c);
            trBmsTv = miniBadge(r, "表显 —", HanSpace.pill(light));
            trProjTv = miniBadge(r, "实测 —", 0xFF2CE6B3);
            trRollTv = miniBadge(r, "— 度/百km", HanSpace.pill(light));
            card.addView(r, topLp(8));
            trBarsRow = new LinearLayout(c);
            trBarsRow.setOrientation(LinearLayout.HORIZONTAL);
            card.addView(trBarsRow, topLp(8));
            trSummaryTv = tv("等待 DM-i 行程统计…", 11, HanSpace.textSecondary(light), false);
            card.addView(trSummaryTv, topLp(6));
            return card;
        }

        if ("sentry_12v".equals(type)) {
            LinearLayout r = new LinearLayout(c);
            snHealthTv = miniBadge(r, "电瓶健康", 0xFF2CE6B3);
            snArmTv = miniBadge(r, "未开启", HanSpace.pill(light));
            card.addView(r, topLp(8));
            snCountTv = tv("异常事件 0 条", 11, HanSpace.textSecondary(light), false);
            card.addView(snCountTv, topLp(6));
            TextView toggle = tv("切换本地驻车哨兵", 11, HanSpace.textPrimary(light), true);
            toggle.setGravity(Gravity.CENTER);
            toggle.setPadding(px(8), px(6), px(8), px(6));
            toggle.setBackground(round(HanSpace.blendAlpha(effAccent, 0.25f), 10, HanSpace.blendAlpha(effAccent, 0.65f)));
            toggle.setOnClickListener(new OnClickListener() {
                public void onClick(View v) {
                    BydSentryTelemetry st = BydSentryTelemetry.getInstance(getContext());
                    st.setArmed(getContext(), !st.isArmed());
                    if (host != null) host.onActuation();
                }
            });
            HanMotion.attachPressFeedback(toggle);
            card.addView(toggle, topLp(6));
            return card;
        }

        if ("weather_lunar".equals(type)) {
            wlClockTv = tv(lastClockHm, 36, HanSpace.textPrimary(light), true);
            card.addView(wlClockTv, topLp(4));
            wlDateTv = tv(lastDateLunar.length() > 0 ? lastDateLunar : ChinaLunar.formatTodayBadge(), 11, HanSpace.CYAN, true);
            wlDateTv.setSingleLine(true);
            wlDateTv.setEllipsize(TextUtils.TruncateAt.END);
            card.addView(wlDateTv, topLp(2));

            LinearLayout top = new LinearLayout(c);
            top.setGravity(Gravity.CENTER_VERTICAL);
            wlTempTv = tv("24°C", 24, HanSpace.textPrimary(light), true);
            top.addView(wlTempTv);
            wlAqiTv = tv("AQI 优 36", 11, 0xFF2CE6B3, true);
            wlAqiTv.setPadding(px(8), px(4), px(8), px(4));
            wlAqiTv.setBackground(round(0x282CE6B3, 10, 0x552CE6B3));
            LinearLayout.LayoutParams aLp = new LinearLayout.LayoutParams(-2, -2);
            aLp.leftMargin = px(10);
            top.addView(wlAqiTv, aLp);
            card.addView(top, topLp(8));
            wlDescTv = tv("晴朗 · 适宜出行", 12, HanSpace.textSecondary(light), false);
            card.addView(wlDescTv, topLp(3));
            wlLunarTv = tv(ChinaLunar.formatTodayBadge(), 10, HanSpace.textMuted(light), false);
            card.addView(wlLunarTv, topLp(3));
            return card;
        }

        if ("quick_apps".equals(type)) {
            final List<String> favPkgs = HanThemeWorkshop.getFavoriteApps(c);
            final android.content.pm.PackageManager pm = c.getPackageManager();
            String[] defLabels = {"360°全景", "车控舱", "高德", "汽水音乐", "手机互联", "全部应用"};
            for (int row = 0; row < 2; row++) {
                LinearLayout lr = new LinearLayout(c);
                for (int col = 0; col < 3; col++) {
                    final int idx = row * 3 + col;
                    final String favPkg = (idx < favPkgs.size() && idx < 4) ? favPkgs.get(idx) : null;
                    String btnLabel = defLabels[idx];
                    if (favPkg != null) {
                        try {
                            android.content.pm.ApplicationInfo ai = pm.getApplicationInfo(favPkg, 0);
                            CharSequence cs = pm.getApplicationLabel(ai);
                            if (cs != null && cs.length() > 0) btnLabel = cs.toString();
                        } catch (Throwable ignored) { }
                    }
                    TextView b = tv(btnLabel, 11, HanSpace.textPrimary(light), true);
                    b.setSingleLine(true);
                    b.setEllipsize(TextUtils.TruncateAt.END);
                    b.setGravity(Gravity.CENTER);
                    b.setPadding(px(4), px(8), px(4), px(8));
                    b.setBackground(round(HanSpace.pill(light), 10, HanSpace.pillEdge(light)));
                    b.setOnClickListener(new OnClickListener() {
                        public void onClick(View v) {
                            if (favPkg != null) {
                                try {
                                    android.content.Intent li = pm.getLaunchIntentForPackage(favPkg);
                                    if (li != null) {
                                        c.startActivity(li.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK));
                                        return;
                                    }
                                } catch (Throwable ignored) { }
                            }
                            if (host == null) return;
                            if (idx == 0) host.onOpen360();
                            else if (idx == 1) host.onOpenBydCockpit();
                            else if (idx == 2) host.onOpenAmap();
                            else if (idx == 3) host.onOpenMusic();
                            else if (idx == 4) host.onOpenInterconnect();
                            else host.onOpenApps();
                        }
                    });
                    HanMotion.attachPressFeedback(b);
                    LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(0, -2, 1f);
                    if (col > 0) blp.leftMargin = px(6);
                    lr.addView(b, blp);
                }
                card.addView(lr, topLp(row == 0 ? 8 : 6));
            }
            return card;
        }

        // custom_card (DSHGO dynamically composed card)
        JSONObject p = ws != null && ws.params != null ? ws.params : new JSONObject();
        String kpi = p.optString("kpi", "");
        String sub = p.optString("subtitle", "");
        String body = p.optString("body", "");
        if (kpi.length() > 0) card.addView(tv(kpi, 26, HanSpace.CYAN, true), topLp(6));
        if (sub.length() > 0) card.addView(tv(sub, 12, HanSpace.textSecondary(light), true), topLp(3));
        if (body.length() > 0) card.addView(tv(body, 11, HanSpace.textPrimary(light), false), topLp(5));
        JSONArray chips = p.optJSONArray("chips");
        if (chips != null && chips.length() > 0) {
            LinearLayout cr = new LinearLayout(c);
            int max = Math.min(4, chips.length());
            for (int i = 0; i < max; i++) {
                TextView ct = tv(chips.optString(i, ""), 10, HanSpace.textPrimary(light), true);
                ct.setPadding(px(7), px(4), px(7), px(4));
                ct.setBackground(round(HanSpace.pill(light), 8, HanSpace.pillEdge(light)));
                LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(-2, -2);
                if (i > 0) clp.leftMargin = px(5);
                cr.addView(ct, clp);
            }
            card.addView(cr, topLp(6));
        }
        return card;
    }

    private View tempMini(String label, final int zone) {
        LinearLayout row = new LinearLayout(getContext());
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(px(6), px(4), px(6), px(4));
        row.setBackground(round(HanSpace.pill(light), 10, HanSpace.pillEdge(light)));
        TextView minus = tv("−", 14, HanSpace.textPrimary(light), true);
        minus.setGravity(Gravity.CENTER);
        minus.setOnClickListener(new OnClickListener() {
            public void onClick(View v) {
                int cur = getZoneTemp(zone);
                BydHal.setAcTemp(getContext(), zone, cur - 1);
                if (host != null) host.onActuation();
            }
        });
        HanMotion.attachPressFeedback(minus);
        TextView val = tv("22°", 14, HanSpace.textPrimary(light), true);
        val.setGravity(Gravity.CENTER);
        if (zone == 1) acLeftTv = val; else acRightTv = val;
        TextView plus = tv("+", 14, HanSpace.textPrimary(light), true);
        plus.setGravity(Gravity.CENTER);
        plus.setOnClickListener(new OnClickListener() {
            public void onClick(View v) {
                int cur = getZoneTemp(zone);
                BydHal.setAcTemp(getContext(), zone, cur + 1);
                if (host != null) host.onActuation();
            }
        });
        HanMotion.attachPressFeedback(plus);
        row.addView(minus, new LinearLayout.LayoutParams(px(24), px(26)));
        row.addView(val, new LinearLayout.LayoutParams(0, -2, 1f));
        row.addView(plus, new LinearLayout.LayoutParams(px(24), px(26)));
        return row;
    }

    private int getZoneTemp(int zone) {
        if (lastSnap == null) return 22;
        Integer t = zone == 2 ? lastSnap.acTempRightC : lastSnap.acTempLeftC;
        return t != null ? t.intValue() : 22;
    }

    private LinearLayout glassCard(String title, int effAccent, float glassAlpha, int radiusDp, boolean floating) {
        LinearLayout card = new LinearLayout(getContext());
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(px(14), px(12), px(14), px(12));
        if (glassStage != null) {
            card.setBackgroundColor(0x00000000);
        } else if (floating) {
            card.setBackground(HanSpace.floatingCardDrawable(light, glassAlpha, px(radiusDp), effAccent));
        } else {
            int baseColor = light ? 0xFFFFFF : 0x0D172C;
            int alphaByte = Math.max(85, Math.min(242, Math.round(glassAlpha * 255f)));
            int bg = (alphaByte << 24) | baseColor;
            card.setBackground(round(bg, radiusDp, HanSpace.blendAlpha(effAccent, light ? 0.25f : 0.35f)));
        }
        TextView titleTv = tv(title, 12, HanSpace.textSecondary(light), true);
        titleTv.setSingleLine(true);
        titleTv.setEllipsize(TextUtils.TruncateAt.END);
        card.addView(titleTv);
        return card;
    }

    private TextView metricBox(LinearLayout parent, String label, String val, int color) {
        LinearLayout box = new LinearLayout(getContext());
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(px(6), px(6), px(6), px(6));
        box.setBackground(round(HanSpace.pill(light), 10, HanSpace.pillEdge(light)));
        box.addView(tv(label, 10, HanSpace.textMuted(light), false));
        TextView vt = tv(val, 16, color, true);
        vt.setSingleLine(true);
        box.addView(vt, topLp(2));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1f);
        if (parent.getChildCount() > 0) lp.leftMargin = px(5);
        parent.addView(box, lp);
        return vt;
    }

    private TextView miniBadge(LinearLayout parent, String text, int tint) {
        TextView t = tv(text, 11, HanSpace.textPrimary(light), true);
        t.setGravity(Gravity.CENTER);
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        t.setPadding(px(6), px(5), px(6), px(5));
        t.setBackground(round(HanSpace.blendAlpha(tint, light ? 0.16f : 0.22f), 9, HanSpace.blendAlpha(tint, 0.55f)));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1f);
        if (parent.getChildCount() > 0) lp.leftMargin = px(5);
        parent.addView(t, lp);
        return t;
    }

    private TextView actionPill(LinearLayout parent, String text, int tint, OnClickListener onClick) {
        TextView t = miniBadge(parent, text, tint);
        t.setOnClickListener(onClick);
        HanMotion.attachPressFeedback(t);
        return t;
    }

    private void clearDynamicRefs() {
        vtSocTv = vtEvTv = vtFuelTv = vtGearTv = vt12vTv = null;
        vtTyreTvs = new TextView[4];
        acStateTv = acLeftTv = acRightTv = acWindTv = acPurTv = null;
        trBmsTv = trProjTv = trRollTv = trSummaryTv = null;
        trBarsRow = null;
        snHealthTv = snArmTv = snCountTv = null;
        wlClockTv = wlDateTv = wlTempTv = wlDescTv = wlAqiTv = wlLunarTv = null;
        carModelView = null;
    }

    private static void detachPersistent(View v) {
        if (v != null && v.getParent() instanceof ViewGroup) {
            ((ViewGroup) v.getParent()).removeView(v);
        }
    }

    private static String defaultTitle(String type) {
        if ("vehicle_telemetry".equals(type)) return "DM-i 三电与胎压";
        if ("ac_seat_quick".equals(type)) return "空调与绿净快捷";
        if ("trip_energy".equals(type)) return "行程与 7 日能耗";
        if ("sentry_12v".equals(type)) return "12V 护电与本地哨兵";
        if ("weather_lunar".equals(type)) return "天气 AQI 与农历";
        if ("quick_apps".equals(type)) return "快捷应用";
        if ("han_car_model".equals(type)) return "比亚迪汉 DM-i 交互车模";
        return "动态自定义卡片";
    }

    private static int parseHexColor(String hex, int fallback) {
        if (hex == null || hex.length() != 7 || hex.charAt(0) != '#') return fallback;
        try { return Color.parseColor(hex); } catch (Throwable ignored) { return fallback; }
    }

    private static float clamp(float v, float lo, float hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }

    private TextView tv(String text, float sp, int color, boolean bold) {
        TextView t = new TextView(getContext());
        t.setText(text != null ? text : "");
        t.setTextSize(TypedValue.COMPLEX_UNIT_PX, sp * k * HanDesignTokens.fontScale());
        t.setTextColor(color);
        t.setIncludeFontPadding(false);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    private GradientDrawable round(int bg, float radDp, int stroke) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(bg);
        d.setCornerRadius(px(radDp));
        if ((stroke >>> 24) > 0) d.setStroke(Math.max(1, px(1)), stroke);
        return d;
    }

    private LinearLayout.LayoutParams topLp(float dp) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
        p.topMargin = px(dp);
        return p;
    }

    private int px(float dp) { return Math.round(dp * k); }
}
