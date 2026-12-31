package com.stradaos.hanspace;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * 2022 比亚迪汉 DM-i 行程、充电、驻车掉电（Vampire Drain）与 7 日能耗账本。
 * 采用纯 Java 8 / minSdk 16 写法（无 lambda、无 java.time、无 StandardCharsets）。
 * 数据持久化于 SharedPreferences("launcher") 的 "byd_trip_ledger_v1" 键（带环形上限保护）。
 */
public final class BydTripLedger {

    public static final String PREF_FILE = HanPrefs.PREF_FILE;
    public static final String PREF_KEY = "byd_trip_ledger_v1";

    public static final int MAX_TRIPS = 30;
    public static final int MAX_CHARGES = 20;
    public static final int MAX_DRAINS = 15;
    public static final int MAX_DAILY_BUCKETS = 14;

    private static final double MIN_TRIP_KM = 0.2;
    private static final long MIN_TRIP_MS = 60000L;
    private static final long MIN_PARK_DRAIN_MS = 3600000L;
    private static final long LFP_CAL_DUE_MS = 30L * 86400000L;
    private static final double MIN_KWH_PER_100 = 9.0;
    private static final double MAX_KWH_PER_100 = 35.0;
    private static final double FALLBACK_121_KWH_100 = 15.2;
    private static final double FALLBACK_242_KWH_100 = 15.8;

    public static final class TripRecord {
        public final long startMs;
        public final long endMs;
        public final double distanceKm;
        public final double evKm;
        public final double hevKm;
        public final int startSoc;
        public final int endSoc;
        public final double kwhUsed;
        public final double kwhPer100Km;
        public final double avgSpeedKmh;
        public final double maxSpeedKmh;

        public TripRecord(long startMs, long endMs, double distanceKm, double evKm, double hevKm,
                          int startSoc, int endSoc, double kwhUsed, double kwhPer100Km,
                          double avgSpeedKmh, double maxSpeedKmh) {
            this.startMs = startMs;
            this.endMs = endMs;
            this.distanceKm = distanceKm;
            this.evKm = evKm;
            this.hevKm = hevKm;
            this.startSoc = startSoc;
            this.endSoc = endSoc;
            this.kwhUsed = kwhUsed;
            this.kwhPer100Km = kwhPer100Km;
            this.avgSpeedKmh = avgSpeedKmh;
            this.maxSpeedKmh = maxSpeedKmh;
        }

        public JSONObject toJson() {
            JSONObject o = new JSONObject();
            try {
                o.put("start_ms", startMs);
                o.put("end_ms", endMs);
                o.put("distance_km", round2(distanceKm));
                o.put("ev_km", round2(evKm));
                o.put("hev_km", round2(hevKm));
                o.put("start_soc", startSoc);
                o.put("end_soc", endSoc);
                o.put("kwh_used", round2(kwhUsed));
                o.put("kwh_per_100km", round2(kwhPer100Km));
                o.put("avg_speed_kmh", round1(avgSpeedKmh));
                o.put("max_speed_kmh", round1(maxSpeedKmh));
            } catch (Throwable ignored) { }
            return o;
        }

        static TripRecord fromJson(JSONObject o) {
            if (o == null) return null;
            return new TripRecord(
                o.optLong("start_ms", 0L),
                o.optLong("end_ms", 0L),
                o.optDouble("distance_km", 0.0),
                o.optDouble("ev_km", 0.0),
                o.optDouble("hev_km", 0.0),
                o.optInt("start_soc", 0),
                o.optInt("end_soc", 0),
                o.optDouble("kwh_used", 0.0),
                o.optDouble("kwh_per_100km", 0.0),
                o.optDouble("avg_speed_kmh", 0.0),
                o.optDouble("max_speed_kmh", 0.0)
            );
        }
    }

    public static final class ChargeRecord {
        public final long startMs;
        public final long endMs;
        public final int startSoc;
        public final int endSoc;
        public final double kwhAdded;
        public final float peakKw;
        public final boolean fastCharge;

        public ChargeRecord(long startMs, long endMs, int startSoc, int endSoc,
                            double kwhAdded, float peakKw, boolean fastCharge) {
            this.startMs = startMs;
            this.endMs = endMs;
            this.startSoc = startSoc;
            this.endSoc = endSoc;
            this.kwhAdded = kwhAdded;
            this.peakKw = peakKw;
            this.fastCharge = fastCharge;
        }

        public JSONObject toJson() {
            JSONObject o = new JSONObject();
            try {
                o.put("start_ms", startMs);
                o.put("end_ms", endMs);
                o.put("start_soc", startSoc);
                o.put("end_soc", endSoc);
                o.put("kwh_added", round2(kwhAdded));
                o.put("peak_kw", round1(peakKw));
                o.put("fast_charge", fastCharge);
            } catch (Throwable ignored) { }
            return o;
        }

        static ChargeRecord fromJson(JSONObject o) {
            if (o == null) return null;
            return new ChargeRecord(
                o.optLong("start_ms", 0L),
                o.optLong("end_ms", 0L),
                o.optInt("start_soc", 0),
                o.optInt("end_soc", 0),
                o.optDouble("kwh_added", 0.0),
                (float) o.optDouble("peak_kw", 0.0),
                o.optBoolean("fast_charge", false)
            );
        }
    }

    public static final class ParkedDrainRecord {
        public final long parkedStartMs;
        public final long wakeMs;
        public final double hoursParked;
        public final int startSoc;
        public final int endSoc;
        public final double socDropPerDay;
        public final Float start12V;
        public final Float end12V;

        public ParkedDrainRecord(long parkedStartMs, long wakeMs, double hoursParked,
                                 int startSoc, int endSoc, double socDropPerDay,
                                 Float start12V, Float end12V) {
            this.parkedStartMs = parkedStartMs;
            this.wakeMs = wakeMs;
            this.hoursParked = hoursParked;
            this.startSoc = startSoc;
            this.endSoc = endSoc;
            this.socDropPerDay = socDropPerDay;
            this.start12V = start12V;
            this.end12V = end12V;
        }

        public JSONObject toJson() {
            JSONObject o = new JSONObject();
            try {
                o.put("parked_start_ms", parkedStartMs);
                o.put("wake_ms", wakeMs);
                o.put("hours_parked", round2(hoursParked));
                o.put("start_soc", startSoc);
                o.put("end_soc", endSoc);
                o.put("soc_drop_per_day", round2(socDropPerDay));
                if (start12V != null) o.put("start_12v", round2(start12V.doubleValue()));
                if (end12V != null) o.put("end_12v", round2(end12V.doubleValue()));
            } catch (Throwable ignored) { }
            return o;
        }

        static ParkedDrainRecord fromJson(JSONObject o) {
            if (o == null) return null;
            Float s12 = o.has("start_12v") ? Float.valueOf((float) o.optDouble("start_12v", 0.0)) : null;
            Float e12 = o.has("end_12v") ? Float.valueOf((float) o.optDouble("end_12v", 0.0)) : null;
            return new ParkedDrainRecord(
                o.optLong("parked_start_ms", 0L),
                o.optLong("wake_ms", 0L),
                o.optDouble("hours_parked", 0.0),
                o.optInt("start_soc", 0),
                o.optInt("end_soc", 0),
                o.optDouble("soc_drop_per_day", 0.0),
                s12,
                e12
            );
        }
    }

    public static final class DailyBucket {
        public final String date;
        public double totalKm;
        public double evKm;
        public double hevKm;
        public double kwhUsed;
        public double chargeKwhAdded;
        public int tripCount;

        public DailyBucket(String date) {
            this.date = date;
        }

        public JSONObject toJson() {
            JSONObject o = new JSONObject();
            try {
                o.put("date", date);
                o.put("total_km", round2(totalKm));
                o.put("ev_km", round2(evKm));
                o.put("hev_km", round2(hevKm));
                o.put("kwh_used", round2(kwhUsed));
                o.put("charge_kwh_added", round2(chargeKwhAdded));
                o.put("trip_count", tripCount);
            } catch (Throwable ignored) { }
            return o;
        }

        static DailyBucket fromJson(JSONObject o) {
            if (o == null) return null;
            String d = o.optString("date", "");
            if (d.length() == 0) return null;
            DailyBucket b = new DailyBucket(d);
            b.totalKm = o.optDouble("total_km", 0.0);
            b.evKm = o.optDouble("ev_km", 0.0);
            b.hevKm = o.optDouble("hev_km", 0.0);
            b.kwhUsed = o.optDouble("kwh_used", 0.0);
            b.chargeKwhAdded = o.optDouble("charge_kwh_added", 0.0);
            b.tripCount = o.optInt("trip_count", 0);
            return b;
        }
    }

    private static final Object INST_LOCK = new Object();
    private static BydTripLedger instance;

    private final Context appCtx;
    private String trim = BydHanDmiProfile.TRIM_121;
    private final List<TripRecord> trips = new ArrayList<TripRecord>();
    private final List<ChargeRecord> charges = new ArrayList<ChargeRecord>();
    private final List<ParkedDrainRecord> drains = new ArrayList<ParkedDrainRecord>();
    private final TreeMap<String, DailyBucket> dailyBuckets = new TreeMap<String, DailyBucket>();
    private long lastFullChargeMs = 0L;

    // 活跃行程状态
    private boolean tripActive = false;
    private long tripStartMs = 0L;
    private long tripLastMs = 0L;
    private Integer tripStartOdo = null;
    private Integer tripLastOdo = null;
    private Integer tripLastEvOdo = null;
    private Integer tripLastHevOdo = null;
    private double tripEvKm = 0.0;
    private double tripHevKm = 0.0;
    private double tripTotalKm = 0.0;
    private Integer tripStartSoc = null;
    private Integer tripLastSoc = null;
    private double tripSpeedSum = 0.0;
    private int tripSpeedCount = 0;
    private double tripMaxSpeed = 0.0;
    private String tripTrim = BydHanDmiProfile.TRIM_121;

    // 活跃充电状态
    private boolean chargeActive = false;
    private long chargeStartMs = 0L;
    private Integer chargeStartSoc = null;
    private Integer chargeLastSoc = null;
    private float chargePeakKw = 0f;
    private String chargeTrim = BydHanDmiProfile.TRIM_121;

    // 驻车掉电监测状态
    private boolean parkedActive = false;
    private long parkedStartMs = 0L;
    private Integer parkedStartSoc = null;
    private Float parkedStart12V = null;
    private Integer parkedStartOdo = null;

    private BydTripLedger(Context appCtx, String initialTrim) {
        this.appCtx = appCtx;
        this.trim = BydHanDmiProfile.normalizeTrim(initialTrim);
        if (this.appCtx != null) {
            loadFromPrefs();
        }
    }

    public static BydTripLedger getInstance(Context ctx) {
        synchronized (INST_LOCK) {
            if (instance == null) {
                Context app = ctx != null ? ctx.getApplicationContext() : null;
                if (app == null) app = ctx;
                instance = new BydTripLedger(app, BydHanDmiProfile.getSavedTrim(app));
            }
            return instance;
        }
    }

    public static BydTripLedger createInMemory(String trim) {
        return new BydTripLedger(null, trim);
    }

    // ───────────────────────── 核心采样入口 ─────────────────────────

    public void onSnapshot(BydHal.Snapshot snap) {
        if (snap == null) return;
        long ts = snap.timestampMs > 0L ? snap.timestampMs : System.currentTimeMillis();
        onSnapshot(snap, ts);
    }

    public synchronized void onSnapshot(BydHal.Snapshot snap, long nowMs) {
        if (snap == null) return;
        long ts = nowMs > 0L ? nowMs : System.currentTimeMillis();
        if (snap.trim != null && snap.trim.length() > 0) {
            trim = BydHanDmiProfile.normalizeTrim(snap.trim);
        }
        boolean dirty = false;

        boolean isCharging = Boolean.TRUE.equals(snap.charging);
        boolean isDriving = isDrivingState(snap, isCharging);
        boolean isParkedClean = !isDriving && !isCharging && isParkedGear(snap.gear);

        // 1) 驾驶行程状态机：P -> 行驶 -> P
        if (isDriving) {
            if (!tripActive) {
                startTrip(snap, ts);
            } else {
                updateTrip(snap, ts);
            }
        } else if (tripActive) {
            if (finalizeTrip(snap, ts)) dirty = true;
        }

        // 2) 充电会话状态机：false -> true -> false
        if (isCharging) {
            if (!chargeActive) {
                startCharge(snap, ts);
            } else {
                updateCharge(snap);
            }
        } else if (chargeActive) {
            if (finalizeCharge(snap, ts)) dirty = true;
        }

        // 3) 驻车掉电（Vampire Drain）监测：GAP >= 1h 且 Δodo < 1km
        if (isParkedClean) {
            if (!parkedActive) {
                parkedActive = true;
                parkedStartMs = ts;
                parkedStartSoc = snap.socPct;
                parkedStart12V = snap.voltage12V;
                parkedStartOdo = snap.totalOdoKm;
            } else if (ts - parkedStartMs >= MIN_PARK_DRAIN_MS) {
                if (tryRecordParkedDrain(snap, ts)) {
                    dirty = true;
                }
                parkedStartMs = ts;
                parkedStartSoc = snap.socPct;
                parkedStart12V = snap.voltage12V;
                parkedStartOdo = snap.totalOdoKm;
            }
        } else if (parkedActive) {
            if (ts - parkedStartMs >= MIN_PARK_DRAIN_MS) {
                if (tryRecordParkedDrain(snap, ts)) {
                    dirty = true;
                }
            }
            parkedActive = false;
            parkedStartMs = 0L;
            parkedStartSoc = null;
            parkedStart12V = null;
            parkedStartOdo = null;
        }

        if (dirty) saveToPrefs();
    }

    public synchronized void flushActiveTrip(long nowMs) {
        long ts = nowMs > 0L ? nowMs : System.currentTimeMillis();
        boolean dirty = false;
        if (tripActive) {
            if (finalizeTrip(null, ts)) dirty = true;
        }
        if (chargeActive) {
            if (finalizeCharge(null, ts)) dirty = true;
        }
        if (dirty) saveToPrefs();
    }

    // ───────────────────────── 行程 / 充电 / 驻车状态机 ─────────────────────────

    private void startTrip(BydHal.Snapshot snap, long ts) {
        tripActive = true;
        tripStartMs = ts;
        tripLastMs = ts;
        tripStartOdo = snap.totalOdoKm;
        tripLastOdo = snap.totalOdoKm;
        tripLastEvOdo = snap.evOdoKm;
        tripLastHevOdo = snap.hevOdoKm;
        tripEvKm = 0.0;
        tripHevKm = 0.0;
        tripTotalKm = 0.0;
        tripStartSoc = snap.socPct;
        tripLastSoc = snap.socPct;
        tripSpeedSum = 0.0;
        tripSpeedCount = 0;
        tripMaxSpeed = 0.0;
        tripTrim = trim;
        if (snap.speedKmh != null && snap.speedKmh.floatValue() >= 0f) {
            double spd = snap.speedKmh.doubleValue();
            tripSpeedSum += spd;
            tripSpeedCount++;
            if (spd > tripMaxSpeed) tripMaxSpeed = spd;
        }
    }

    private void updateTrip(BydHal.Snapshot snap, long ts) {
        long dtMs = ts - tripLastMs;
        double dTotal = 0.0;
        if (snap.totalOdoKm != null && tripLastOdo != null) {
            int diff = snap.totalOdoKm.intValue() - tripLastOdo.intValue();
            if (diff > 0) dTotal = diff;
            tripLastOdo = snap.totalOdoKm;
        } else if (snap.totalOdoKm != null) {
            tripStartOdo = snap.totalOdoKm;
            tripLastOdo = snap.totalOdoKm;
        }

        double dEv = 0.0;
        double dHev = 0.0;
        boolean usedSubOdo = false;
        if (snap.evOdoKm != null && tripLastEvOdo != null) {
            int diff = snap.evOdoKm.intValue() - tripLastEvOdo.intValue();
            if (diff > 0) {
                dEv = diff;
                usedSubOdo = true;
            }
            tripLastEvOdo = snap.evOdoKm;
        } else if (snap.evOdoKm != null) {
            tripLastEvOdo = snap.evOdoKm;
        }
        if (snap.hevOdoKm != null && tripLastHevOdo != null) {
            int diff = snap.hevOdoKm.intValue() - tripLastHevOdo.intValue();
            if (diff > 0) {
                dHev = diff;
                usedSubOdo = true;
            }
            tripLastHevOdo = snap.hevOdoKm;
        } else if (snap.hevOdoKm != null) {
            tripLastHevOdo = snap.hevOdoKm;
        }

        double spd = snap.speedKmh != null && snap.speedKmh.floatValue() >= 0f ? snap.speedKmh.doubleValue() : -1.0;
        if (spd >= 0.0) {
            tripSpeedSum += spd;
            tripSpeedCount++;
            if (spd > tripMaxSpeed) tripMaxSpeed = spd;
        }

        if (dTotal <= 0.0 && usedSubOdo) {
            dTotal = dEv + dHev;
        } else if (dTotal <= 0.0 && spd > 0.5 && dtMs > 0L && dtMs <= 300000L) {
            dTotal = spd * (dtMs / 3600000.0);
        }

        if (dTotal > 0.0) {
            tripTotalKm += dTotal;
            if (usedSubOdo) {
                tripEvKm += dEv;
                tripHevKm += dHev;
            } else if ("HEV".equalsIgnoreCase(snap.driveMode)) {
                tripHevKm += dTotal;
            } else {
                tripEvKm += dTotal;
            }
        }

        if (snap.socPct != null) {
            if (tripStartSoc == null) tripStartSoc = snap.socPct;
            tripLastSoc = snap.socPct;
        }
        tripLastMs = ts;
    }

    private boolean finalizeTrip(BydHal.Snapshot snap, long ts) {
        if (snap != null) {
            updateTrip(snap, ts);
        }
        tripActive = false;
        long endMs = ts >= tripStartMs ? ts : tripLastMs;
        long durationMs = Math.max(0L, endMs - tripStartMs);
        double distKm = tripTotalKm;
        if (tripStartOdo != null && tripLastOdo != null) {
            double odoDelta = tripLastOdo.intValue() - tripStartOdo.intValue();
            if (odoDelta > distKm) distKm = odoDelta;
        }
        if (distKm < MIN_TRIP_KM || durationMs < MIN_TRIP_MS) {
            return false;
        }

        int sSoc = tripStartSoc != null ? tripStartSoc.intValue() : 0;
        int eSoc = tripLastSoc != null ? tripLastSoc.intValue() : sSoc;
        double capKwh = BydHanDmiProfile.getSpec(tripTrim).batteryKwh;
        double kwhUsed = Math.max(0.0, sSoc - eSoc) / 100.0 * capKwh;
        double kwhPer100 = distKm > 0.0 ? (kwhUsed / distKm) * 100.0 : 0.0;
        double avgSpd = tripSpeedCount > 0 ? (tripSpeedSum / tripSpeedCount) : (durationMs > 0L ? distKm / (durationMs / 3600000.0) : 0.0);

        TripRecord rec = new TripRecord(
            tripStartMs, endMs, distKm, tripEvKm, tripHevKm,
            sSoc, eSoc, kwhUsed, kwhPer100, avgSpd, tripMaxSpeed
        );
        appendTrip(rec);
        DailyBucket b = getOrCreateBucket(dayKey(endMs));
        b.totalKm += distKm;
        b.evKm += tripEvKm;
        b.hevKm += tripHevKm;
        b.kwhUsed += kwhUsed;
        b.tripCount++;
        trimDailyBuckets();
        return true;
    }

    private void startCharge(BydHal.Snapshot snap, long ts) {
        chargeActive = true;
        chargeStartMs = ts;
        chargeStartSoc = snap.socPct;
        chargeLastSoc = snap.socPct;
        chargePeakKw = extractChargeKw(snap.batteryPowerKw);
        chargeTrim = trim;
    }

    private void updateCharge(BydHal.Snapshot snap) {
        if (snap.socPct != null) {
            if (chargeStartSoc == null) chargeStartSoc = snap.socPct;
            chargeLastSoc = snap.socPct;
        }
        float kw = extractChargeKw(snap.batteryPowerKw);
        if (kw > chargePeakKw) chargePeakKw = kw;
    }

    private boolean finalizeCharge(BydHal.Snapshot snap, long ts) {
        if (snap != null) updateCharge(snap);
        chargeActive = false;
        int sSoc = chargeStartSoc != null ? chargeStartSoc.intValue() : 0;
        int eSoc = chargeLastSoc != null ? chargeLastSoc.intValue() : sSoc;
        if (eSoc <= sSoc && ts - chargeStartMs < MIN_TRIP_MS) {
            return false;
        }
        double capKwh = BydHanDmiProfile.getSpec(chargeTrim).batteryKwh;
        double kwhAdded = Math.max(0.0, eSoc - sSoc) / 100.0 * capKwh;
        boolean fast = chargePeakKw >= 15.0f;
        ChargeRecord rec = new ChargeRecord(chargeStartMs, Math.max(chargeStartMs, ts), sSoc, eSoc, kwhAdded, chargePeakKw, fast);
        appendCharge(rec);
        if (eSoc >= 99 && ts > lastFullChargeMs) {
            lastFullChargeMs = ts;
        }
        DailyBucket b = getOrCreateBucket(dayKey(ts));
        b.chargeKwhAdded += kwhAdded;
        trimDailyBuckets();
        return true;
    }

    private boolean tryRecordParkedDrain(BydHal.Snapshot snap, long ts) {
        if (parkedStartSoc == null || snap.socPct == null) return false;
        int sSoc = parkedStartSoc.intValue();
        int eSoc = snap.socPct.intValue();
        if (eSoc > sSoc) return false;
        if (parkedStartOdo != null && snap.totalOdoKm != null) {
            if (Math.abs(snap.totalOdoKm.intValue() - parkedStartOdo.intValue()) >= 1) {
                return false;
            }
        }
        double hours = (ts - parkedStartMs) / 3600000.0;
        if (hours < 1.0) return false;
        double dropPerDay = (sSoc - eSoc) / (hours / 24.0);
        ParkedDrainRecord rec = new ParkedDrainRecord(
            parkedStartMs, ts, hours, sSoc, eSoc, dropPerDay, parkedStart12V, snap.voltage12V
        );
        appendDrain(rec);
        return true;
    }

    // ───────────────────────── 演示数据与续航预测 ─────────────────────────

    public synchronized void seedDemoHistoryIfEmpty(String trimArg, long nowMs) {
        if (!trips.isEmpty() || !charges.isEmpty() || !drains.isEmpty()) return;
        long base = nowMs > 0L ? nowMs : System.currentTimeMillis();
        String t = BydHanDmiProfile.normalizeTrim(trimArg != null ? trimArg : trim);
        trim = t;
        double cap = BydHanDmiProfile.getSpec(t).batteryKwh;
        long day = 86400000L;

        double[] dists = {24.6, 38.2, 16.4, 52.0, 29.8};
        double[] evRatios = {1.0, 0.92, 1.0, 0.65, 1.0};
        int[] daysAgo = {5, 4, 3, 2, 1};
        int[] sSocs = {86, 92, 74, 95, 82};
        double[] rates = {14.8, 15.6, 14.3, 16.4, 15.1};

        for (int i = 0; i < dists.length; i++) {
            double dist = dists[i];
            double ev = dist * evRatios[i];
            double hev = dist - ev;
            double kwh = (ev * rates[i]) / 100.0;
            int dropSoc = (int) Math.max(1, Math.round((kwh / cap) * 100.0));
            int sSoc = sSocs[i];
            int eSoc = Math.max(18, sSoc - dropSoc);
            long end = base - daysAgo[i] * day + 3600000L;
            long start = end - Math.round((dist / 36.0) * 3600000.0);
            double rate = ev > 0.0 ? (kwh / ev) * 100.0 : rates[i];
            TripRecord r = new TripRecord(start, end, dist, ev, hev, sSoc, eSoc, kwh, rate, 36.0 + i * 2.5, 68.0 + i * 7.0);
            appendTrip(r);
            DailyBucket b = getOrCreateBucket(dayKey(end));
            b.totalKm += dist;
            b.evKm += ev;
            b.hevKm += hev;
            b.kwhUsed += kwh;
            b.tripCount++;
        }

        long ch1End = base - 4 * day;
        double ch1Kwh = (55.0 / 100.0) * cap;
        appendCharge(new ChargeRecord(ch1End - 4 * 3600000L, ch1End, 37, 92, ch1Kwh, 6.6f, false));
        getOrCreateBucket(dayKey(ch1End)).chargeKwhAdded += ch1Kwh;

        long ch2End = base - 1 * day;
        double ch2Kwh = (74.0 / 100.0) * cap;
        float peak2 = BydHanDmiProfile.TRIM_242.equals(t) ? 62.0f : 6.8f;
        appendCharge(new ChargeRecord(ch2End - (peak2 >= 15f ? 2700000L : 5 * 3600000L), ch2End, 26, 100, ch2Kwh, peak2, peak2 >= 15f));
        getOrCreateBucket(dayKey(ch2End)).chargeKwhAdded += ch2Kwh;
        lastFullChargeMs = ch2End;

        long pEnd = base - 2 * day;
        long pStart = pEnd - 12 * 3600000L;
        appendDrain(new ParkedDrainRecord(pStart, pEnd, 12.0, 62, 61, 2.0, Float.valueOf(12.7f), Float.valueOf(12.5f)));

        trimDailyBuckets();
        saveToPrefs();
    }

    public synchronized double computeRollingKwhPer100Km() {
        double sumKwh = 0.0;
        double sumKm = 0.0;
        for (int i = 0; i < trips.size(); i++) {
            TripRecord r = trips.get(i);
            double refKm = r.evKm > 0.2 ? r.evKm : r.distanceKm;
            if (refKm > 0.0 && r.kwhUsed > 0.0) {
                sumKwh += r.kwhUsed;
                sumKm += refKm;
            }
        }
        if (sumKm <= 0.0) return fallbackKwhPer100(trim);
        return clampDouble((sumKwh / sumKm) * 100.0, MIN_KWH_PER_100, MAX_KWH_PER_100);
    }

    public synchronized double computeRecent50KmKwhPer100Km() {
        double sumKwh = 0.0;
        double sumKm = 0.0;
        for (int i = trips.size() - 1; i >= 0; i--) {
            TripRecord r = trips.get(i);
            double refKm = r.evKm > 0.2 ? r.evKm : r.distanceKm;
            if (refKm > 0.0 && r.kwhUsed > 0.0) {
                sumKwh += r.kwhUsed;
                sumKm += refKm;
                if (sumKm >= 50.0) break;
            }
        }
        if (sumKm <= 0.0) return fallbackKwhPer100(trim);
        return clampDouble((sumKwh / sumKm) * 100.0, MIN_KWH_PER_100, MAX_KWH_PER_100);
    }

    public synchronized double computeProjectedEvRangeKm(BydHal.Snapshot snap) {
        String t = (snap != null && snap.trim != null) ? BydHanDmiProfile.normalizeTrim(snap.trim) : trim;
        int soc = (snap != null && snap.socPct != null) ? snap.socPct.intValue() : 0;
        double cap = BydHanDmiProfile.getSpec(t).batteryKwh;
        double usableKwh = cap * Math.max(0, soc - 5) / 100.0;
        double kwh100 = computeRollingKwhPer100Km();
        return round1((usableKwh / kwh100) * 100.0);
    }

    public synchronized boolean isLfpCalibrationDue(long nowMs) {
        if (lastFullChargeMs <= 0L) return true;
        return (nowMs - lastFullChargeMs) > LFP_CAL_DUE_MS;
    }

    public synchronized JSONObject toSummaryJson(BydHal.Snapshot currentSnap) {
        JSONObject out = new JSONObject();
        long now = (currentSnap != null && currentSnap.timestampMs > 0L)
            ? currentSnap.timestampMs : System.currentTimeMillis();
        String t = (currentSnap != null && currentSnap.trim != null)
            ? BydHanDmiProfile.normalizeTrim(currentSnap.trim) : trim;
        int bmsEvRange = (currentSnap != null && currentSnap.evRangeKm != null)
            ? currentSnap.evRangeKm.intValue() : 0;
        double projected = computeProjectedEvRangeKm(currentSnap);
        double ratio = bmsEvRange > 0 ? round2(projected / bmsEvRange) : 0.0;
        double rolling = computeRollingKwhPer100Km();
        double recent50 = computeRecent50KmKwhPer100Km();

        JSONArray tripArr = new JSONArray();
        for (int i = 0; i < trips.size(); i++) tripArr.put(trips.get(i).toJson());
        JSONArray chgArr = new JSONArray();
        for (int i = 0; i < charges.size(); i++) chgArr.put(charges.get(i).toJson());
        JSONArray drArr = new JSONArray();
        for (int i = 0; i < drains.size(); i++) drArr.put(drains.get(i).toJson());

        JSONArray dailyArr = new JSONArray();
        List<DailyBucket> allDays = new ArrayList<DailyBucket>(dailyBuckets.values());
        int startIdx = Math.max(0, allDays.size() - 7);
        for (int i = startIdx; i < allDays.size(); i++) {
            dailyArr.put(allDays.get(i).toJson());
        }

        try {
            out.put("trim", t);
            out.put("bms_ev_range_km", bmsEvRange);
            out.put("projected_ev_range_km", projected);
            out.put("range_realism_ratio", ratio);
            out.put("rolling_kwh_per_100km", round2(rolling));
            out.put("recent_50km_kwh_per_100km", round2(recent50));
            out.put("lfp_calibration_due", isLfpCalibrationDue(now));
            out.put("last_full_charge_ms", lastFullChargeMs);
            out.put("trips", tripArr);
            out.put("charges", chgArr);
            out.put("parked_drains", drArr);
            out.put("daily_7d", dailyArr);
        } catch (Throwable ignored) { }
        return out;
    }

    public synchronized List<TripRecord> getTrips() {
        return Collections.unmodifiableList(new ArrayList<TripRecord>(trips));
    }

    public synchronized List<ChargeRecord> getCharges() {
        return Collections.unmodifiableList(new ArrayList<ChargeRecord>(charges));
    }

    public synchronized List<ParkedDrainRecord> getParkedDrains() {
        return Collections.unmodifiableList(new ArrayList<ParkedDrainRecord>(drains));
    }

    public synchronized long getLastFullChargeMs() {
        return lastFullChargeMs;
    }

    // ───────────────────────── 持久化 ─────────────────────────

    private void loadFromPrefs() {
        try {
            SharedPreferences p = appCtx.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE);
            String raw = p.getString(PREF_KEY, "");
            if (raw == null || raw.length() == 0) return;
            JSONObject o = new JSONObject(raw);
            trim = BydHanDmiProfile.normalizeTrim(o.optString("trim", trim));
            lastFullChargeMs = o.optLong("last_full_charge_ms", 0L);

            JSONArray ta = o.optJSONArray("trips");
            if (ta != null) {
                for (int i = 0; i < ta.length(); i++) {
                    TripRecord r = TripRecord.fromJson(ta.optJSONObject(i));
                    if (r != null) appendTrip(r);
                }
            }
            JSONArray ca = o.optJSONArray("charges");
            if (ca != null) {
                for (int i = 0; i < ca.length(); i++) {
                    ChargeRecord r = ChargeRecord.fromJson(ca.optJSONObject(i));
                    if (r != null) appendCharge(r);
                }
            }
            JSONArray da = o.optJSONArray("parked_drains");
            if (da != null) {
                for (int i = 0; i < da.length(); i++) {
                    ParkedDrainRecord r = ParkedDrainRecord.fromJson(da.optJSONObject(i));
                    if (r != null) appendDrain(r);
                }
            }
            JSONArray dArr = o.optJSONArray("daily");
            if (dArr != null) {
                for (int i = 0; i < dArr.length(); i++) {
                    DailyBucket b = DailyBucket.fromJson(dArr.optJSONObject(i));
                    if (b != null) dailyBuckets.put(b.date, b);
                }
                trimDailyBuckets();
            }
        } catch (Throwable ignored) { }
    }

    private void saveToPrefs() {
        if (appCtx == null) return;
        try {
            JSONObject o = new JSONObject();
            o.put("trim", trim);
            o.put("last_full_charge_ms", lastFullChargeMs);
            JSONArray ta = new JSONArray();
            for (int i = 0; i < trips.size(); i++) ta.put(trips.get(i).toJson());
            o.put("trips", ta);
            JSONArray ca = new JSONArray();
            for (int i = 0; i < charges.size(); i++) ca.put(charges.get(i).toJson());
            o.put("charges", ca);
            JSONArray da = new JSONArray();
            for (int i = 0; i < drains.size(); i++) da.put(drains.get(i).toJson());
            o.put("parked_drains", da);
            JSONArray dArr = new JSONArray();
            for (Map.Entry<String, DailyBucket> e : dailyBuckets.entrySet()) {
                dArr.put(e.getValue().toJson());
            }
            o.put("daily", dArr);
            SharedPreferences p = appCtx.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE);
            p.edit().putString(PREF_KEY, o.toString()).apply();
        } catch (Throwable ignored) { }
    }

    // ───────────────────────── 内部工具 ─────────────────────────

    private void appendTrip(TripRecord r) {
        trips.add(r);
        while (trips.size() > MAX_TRIPS) trips.remove(0);
    }

    private void appendCharge(ChargeRecord r) {
        charges.add(r);
        while (charges.size() > MAX_CHARGES) charges.remove(0);
    }

    private void appendDrain(ParkedDrainRecord r) {
        drains.add(r);
        while (drains.size() > MAX_DRAINS) drains.remove(0);
    }

    private DailyBucket getOrCreateBucket(String date) {
        DailyBucket b = dailyBuckets.get(date);
        if (b == null) {
            b = new DailyBucket(date);
            dailyBuckets.put(date, b);
        }
        return b;
    }

    private void trimDailyBuckets() {
        while (dailyBuckets.size() > MAX_DAILY_BUCKETS) {
            dailyBuckets.remove(dailyBuckets.firstKey());
        }
    }

    private static boolean isParkedGear(String gear) {
        return gear != null && "P".equalsIgnoreCase(gear.trim());
    }

    private static boolean isDrivingState(BydHal.Snapshot snap, boolean isCharging) {
        if (isCharging) return false;
        if (snap.speedKmh != null && snap.speedKmh.floatValue() > 2.0f) return true;
        if (snap.gear != null) {
            String g = snap.gear.trim().toUpperCase(Locale.US);
            if ("D".equals(g) || "R".equals(g) || "N".equals(g)) return true;
        }
        return false;
    }

    private static float extractChargeKw(Float powerKw) {
        if (powerKw == null) return 0f;
        float v = powerKw.floatValue();
        if (Float.isNaN(v) || Float.isInfinite(v)) return 0f;
        return v < 0f ? -v : v;
    }

    private static double fallbackKwhPer100(String trim) {
        return BydHanDmiProfile.TRIM_242.equals(trim) ? FALLBACK_242_KWH_100 : FALLBACK_121_KWH_100;
    }

    private static String dayKey(long ms) {
        Calendar cal = Calendar.getInstance();
        cal.setTimeInMillis(ms);
        return String.format(Locale.US, "%04d-%02d-%02d",
            cal.get(Calendar.YEAR), cal.get(Calendar.MONTH) + 1, cal.get(Calendar.DAY_OF_MONTH));
    }

    private static double clampDouble(double v, double lo, double hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    private static double round1(double v) {
        return Math.round(v * 10.0) / 10.0;
    }

    private static double round2(double v) {
        return Math.round(v * 100.0) / 100.0;
    }
}
