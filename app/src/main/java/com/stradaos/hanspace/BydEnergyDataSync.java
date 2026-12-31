package com.stradaos.hanspace;

import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Clean-room BYD energydata BMS SQLite sync, DM-i hybrid fuel-counter trip math (0.1 L step),
 * configurable electricity/fuel tariff calculator, and local offline 7-day driving insights.
 * Zero external network calls. Strict Java 8 / minSdk 16 compatible.
 */
public final class BydEnergyDataSync {

    public static final String PREF_FILE = HanPrefs.PREF_FILE;
    public static final String PREF_ELEC_PRICE = "byd_elec_price_yuan";
    public static final String PREF_FUEL_PRICE = "byd_fuel_price_yuan";
    public static final String PREF_ENERGY_CACHE = "byd_energydata_trips_json";
    public static final String PREF_ENERGY_LAST_SYNC = "byd_energydata_last_sync_ms";
    public static final String PREF_ENERGY_SRC_MTIME = "byd_energydata_src_mtime";

    public static final double MAX_TRIP_LITERS = 60.0;
    public static final double HEV_KM_SLACK = 1.0;

    private static final String[] ENERGY_DIRS = {"/storage/emulated/0/energydata", "/sdcard/energydata"};
    private static final String[] DB_NAMES = {"EC_database.db", "energydata.db", "energy.db", "EnergyConsumption.db"};

    public static final class EnergyRecord {
        public final long id;
        public final long startSec;
        public final long endSec;
        public final long durationSec;
        public final double tripKm;
        public final double electricityKwh;
        public EnergyRecord(long id, long startSec, long endSec, long durationSec,
                            double tripKm, double electricityKwh) {
            this.id = id;
            this.startSec = startSec;
            this.endSec = endSec;
            this.durationSec = durationSec;
            this.tripKm = tripKm;
            this.electricityKwh = electricityKwh;
        }
        public double kwhPer100km() {
            return tripKm > 0.05 ? (electricityKwh / tripKm) * 100.0 : 0.0;
        }
    }

    public static final class SyncResult {
        public final boolean ok;
        public final int recordCount;
        public final String source;
        public final String message;
        public final List<EnergyRecord> records;
        public SyncResult(boolean ok, int recordCount, String source, String message, List<EnergyRecord> records) {
            this.ok = ok;
            this.recordCount = recordCount;
            this.source = source != null ? source : "";
            this.message = message != null ? message : "";
            this.records = records != null ? records : new ArrayList<EnergyRecord>();
        }
    }

    public static final class TariffStats {
        public final double elecYuanPerKwh;
        public final double fuelYuanPerL;
        public final double totalKm;
        public final double evKm;
        public final double hevKm;
        public final double totalKwh;
        public final double totalLiters;
        public final double elecCostYuan;
        public final double fuelCostYuan;
        public TariffStats(double elecYuanPerKwh, double fuelYuanPerL, double totalKm,
                           double evKm, double hevKm, double totalKwh, double totalLiters) {
            this.elecYuanPerKwh = elecYuanPerKwh;
            this.fuelYuanPerL = fuelYuanPerL;
            this.totalKm = totalKm;
            this.evKm = evKm;
            this.hevKm = hevKm;
            this.totalKwh = totalKwh;
            this.totalLiters = totalLiters;
            this.elecCostYuan = totalKwh * elecYuanPerKwh;
            this.fuelCostYuan = totalLiters * fuelYuanPerL;
        }
        public double totalCostYuan() {
            return elecCostYuan + fuelCostYuan;
        }
        public double kwhPer100km() {
            return evKm > 0.1 ? (totalKwh / evKm) * 100.0 : (totalKm > 0.1 ? (totalKwh / totalKm) * 100.0 : 0.0);
        }
        public double litersPer100km() {
            return hevKm > 0.1 ? (totalLiters / hevKm) * 100.0 : (totalKm > 0.1 ? (totalLiters / totalKm) * 100.0 : 0.0);
        }
    }

    private BydEnergyDataSync() { }

    // ── Pure DM-i Fuel & Hybrid Math (unit-testable on JVM) ──

    /** Computes trip fuel liters delta rounded to 0.1 L, rejecting counter glitches outside [0, 60 L]. */
    public static Double computeFuelLiters(Double startTotalL, Double endTotalL) {
        if (startTotalL == null || endTotalL == null) return null;
        double delta = endTotalL.doubleValue() - startTotalL.doubleValue();
        if (delta < 0.0 || delta > MAX_TRIP_LITERS) return null;
        return Double.valueOf(Math.round(delta * 10.0) / 10.0);
    }

    /** Computes engine HEV mileage delta, rejecting values outside [0, distanceKm + 1.0]. */
    public static Double computeHevKm(Double startHevKm, Double endHevKm, Double distanceKm) {
        if (startHevKm == null || endHevKm == null || distanceKm == null) return null;
        double delta = endHevKm.doubleValue() - startHevKm.doubleValue();
        if (delta < 0.0 || delta > distanceKm.doubleValue() + HEV_KM_SLACK) return null;
        return Double.valueOf(Math.round(delta * 10.0) / 10.0);
    }

    public static Double computeLitersPer100km(Double liters, Double km) {
        if (liters == null || km == null || km.doubleValue() <= 0.1) return null;
        return Double.valueOf(Math.round((liters.doubleValue() / km.doubleValue()) * 1000.0) / 10.0);
    }

    public static float getElecPrice(Context c) {
        if (c == null) return 0.65f;
        return c.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE).getFloat(PREF_ELEC_PRICE, 0.65f);
    }

    public static float getFuelPrice(Context c) {
        if (c == null) return 7.85f;
        return c.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE).getFloat(PREF_FUEL_PRICE, 7.85f);
    }

    public static void savePrices(Context c, float elecYuan, float fuelYuan) {
        if (c == null) return;
        c.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE).edit()
            .putFloat(PREF_ELEC_PRICE, Math.max(0.05f, Math.min(10.0f, elecYuan)))
            .putFloat(PREF_FUEL_PRICE, Math.max(1.0f, Math.min(30.0f, fuelYuan)))
            .apply();
    }

    // ── BMS energydata SQLite Sync ──

    public static SyncResult syncNow(Context ctx) {
        if (ctx == null) return new SyncResult(false, 0, "", "上下文为空", null);
        File localDb = new File(ctx.getFilesDir(), "vehicle_ec.db");
        String source = "";
        boolean copied = false;

        // 1) Try direct read/copy from /storage/emulated/0/energydata
        File direct = findEnergyDbDirect();
        if (direct != null && copyFile(direct, localDb)) {
            copyIfExists(new File(direct.getAbsolutePath() + "-wal"), new File(localDb.getAbsolutePath() + "-wal"));
            copyIfExists(new File(direct.getAbsolutePath() + "-shm"), new File(localDb.getAbsolutePath() + "-shm"));
            source = "direct:" + direct.getName();
            copied = true;
        }

        // 2) Fallback via Shizuku UID 2000 shell copy (for Android 11+ scoped storage)
        if (!copied && BydShizukuBridge.isReady(ctx)) {
            String resp = BydAutoServiceClient.copyEnergyDatabase(ctx, localDb.getAbsolutePath());
            if (resp != null && localDb.exists() && localDb.length() > 0) {
                source = "shizuku";
                copied = true;
            }
        }

        if (!copied && !(localDb.exists() && localDb.length() > 0)) {
            return new SyncResult(false, 0, "", "未找到 /sdcard/energydata 数据库（请授权存储或 Shizuku）", loadCachedRecords(ctx));
        }

        List<EnergyRecord> records = readSqlite(localDb);
        if (records.isEmpty()) {
            return new SyncResult(false, 0, source, "BMS 数据库无有效 EnergyConsumption 行程", loadCachedRecords(ctx));
        }
        saveCachedRecords(ctx, records, source);
        return new SyncResult(true, records.size(), source, "已同步 " + records.size() + " 条 BMS 真实能耗行程", records);
    }

    private static File findEnergyDbDirect() {
        for (int i = 0; i < ENERGY_DIRS.length; i++) {
            File d = new File(ENERGY_DIRS[i]);
            for (int j = 0; j < DB_NAMES.length; j++) {
                File f = new File(d, DB_NAMES[j]);
                if (f.exists() && f.isFile() && f.length() > 0 && f.canRead()) return f;
            }
            if (d.isDirectory()) {
                File[] list = d.listFiles();
                if (list != null) {
                    for (int k = 0; k < list.length; k++) {
                        if (list[k].isFile() && list[k].canRead() && list[k].getName().toLowerCase(Locale.US).endsWith(".db")) {
                            return list[k];
                        }
                    }
                }
            }
        }
        return null;
    }

    private static List<EnergyRecord> readSqlite(File dbFile) {
        List<EnergyRecord> out = new ArrayList<EnergyRecord>();
        SQLiteDatabase db = null;
        Cursor c = null;
        try {
            db = SQLiteDatabase.openDatabase(dbFile.getAbsolutePath(), null, SQLiteDatabase.OPEN_READONLY);
            c = db.rawQuery("SELECT _id, start_timestamp, end_timestamp, duration, trip, electricity FROM EnergyConsumption ORDER BY _id DESC LIMIT 200", null);
            int iId = c.getColumnIndex("_id");
            int iSt = c.getColumnIndex("start_timestamp");
            int iEt = c.getColumnIndex("end_timestamp");
            int iDur = c.getColumnIndex("duration");
            int iTrip = c.getColumnIndex("trip");
            int iElec = c.getColumnIndex("electricity");
            while (c.moveToNext()) {
                long id = iId >= 0 ? c.getLong(iId) : 0L;
                long st = iSt >= 0 ? c.getLong(iSt) : 0L;
                long et = iEt >= 0 ? c.getLong(iEt) : 0L;
                long dur = iDur >= 0 ? c.getLong(iDur) : 0L;
                double km = iTrip >= 0 ? c.getDouble(iTrip) : 0.0;
                double kwh = iElec >= 0 ? c.getDouble(iElec) : 0.0;
                if (km > 0.05 && km < 5000.0 && kwh >= 0.0 && kwh < 500.0) {
                    out.add(new EnergyRecord(id, st, et, dur, km, kwh));
                }
            }
        } catch (Throwable ignored) {
        } finally {
            if (c != null) try { c.close(); } catch (Throwable ignored) { }
            if (db != null) try { db.close(); } catch (Throwable ignored) { }
        }
        return out;
    }

    public static List<EnergyRecord> loadCachedRecords(Context ctx) {
        List<EnergyRecord> out = new ArrayList<EnergyRecord>();
        if (ctx == null) return out;
        try {
            String raw = ctx.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE).getString(PREF_ENERGY_CACHE, "");
            if (raw == null || raw.length() == 0) return out;
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                out.add(new EnergyRecord(
                    o.optLong("id"), o.optLong("st"), o.optLong("et"),
                    o.optLong("dur"), o.optDouble("km"), o.optDouble("kwh")));
            }
        } catch (Throwable ignored) { }
        return out;
    }

    private static void saveCachedRecords(Context ctx, List<EnergyRecord> list, String source) {
        try {
            JSONArray arr = new JSONArray();
            int n = Math.min(100, list.size());
            for (int i = 0; i < n; i++) {
                EnergyRecord r = list.get(i);
                JSONObject o = new JSONObject();
                o.put("id", r.id);
                o.put("st", r.startSec);
                o.put("et", r.endSec);
                o.put("dur", r.durationSec);
                o.put("km", r.tripKm);
                o.put("kwh", r.electricityKwh);
                arr.put(o);
            }
            ctx.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE).edit()
                .putString(PREF_ENERGY_CACHE, arr.toString())
                .putLong(PREF_ENERGY_LAST_SYNC, System.currentTimeMillis())
                .putString(PREF_ENERGY_SRC_MTIME, source != null ? source : "")
                .apply();
        } catch (Throwable ignored) { }
    }

    /** Generates up to 5 offline local driving & battery insights from snapshot + energy records. */
    public static List<String> buildLocalInsights(BydHal.Snapshot s, List<EnergyRecord> records,
                                                  double elecPrice, double fuelPrice) {
        List<String> out = new ArrayList<String>();
        if (records != null && !records.isEmpty()) {
            double totalKm = 0.0, totalKwh = 0.0;
            int shortTrips = 0;
            double best = 999.0, worst = 0.0;
            int sample = Math.min(30, records.size());
            for (int i = 0; i < sample; i++) {
                EnergyRecord r = records.get(i);
                totalKm += r.tripKm;
                totalKwh += r.electricityKwh;
                if (r.tripKm < 5.0) shortTrips++;
                double eff = r.kwhPer100km();
                if (eff > 1.0) {
                    if (eff < best) best = eff;
                    if (eff > worst) worst = eff;
                }
            }
            double avg = totalKm > 0.1 ? (totalKwh / totalKm) * 100.0 : 0.0;
            double cost = totalKwh * elecPrice;
            out.add(String.format(Locale.US, "近 %d 趟 BMS 实测 %.1f km · 均耗 %.1f kWh/100km（电费约 ¥%.1f）",
                sample, totalKm, avg, cost));
            if (best < 999.0 && worst > best) {
                out.add(String.format(Locale.US, "最佳单程 %.1f · 最高 %.1f kWh/100km，短途（<5km）占比 %d%%",
                    best, worst, Math.round(shortTrips * 100f / sample)));
            }
            if (avg > 17.5) {
                out.add("能耗偏高：建议切换「能量回馈：较大」并在高速长途使用 HEV 智能保电。");
            } else if (avg > 0.0 && avg <= 14.0) {
                out.add("电耗表现优秀：黄金脚法，当前电价下每公里成本仅约 ¥" + String.format(Locale.US, "%.2f", (avg / 100.0) * elecPrice) + "。");
            }
        } else if (s != null && s.demoMode) {
            out.add(String.format(Locale.US, "演示模式：按电价 ¥%.2f/度、油价 ¥%.2f/升估算，纯电百公里约 ¥%.1f。",
                elecPrice, fuelPrice, 13.8 * elecPrice));
        }

        if (s != null) {
            if (s.cellMaxMv != null && s.cellMinMv != null) {
                int diff = s.cellMaxMv.intValue() - s.cellMinMv.intValue();
                if (diff >= 50) {
                    out.add("电芯压差 " + diff + " mV 偏大，建议近期使用交流慢充至 100% 完成刀片电池均衡校准。");
                } else {
                    out.add("刀片电池电芯一致性良好（压差 " + diff + " mV）。");
                }
            }
            if (s.voltage12V != null && s.voltage12V.floatValue() < 12.2f) {
                out.add(String.format(Locale.US, "12V 小电瓶电压偏低（%.2fV），已建议暂停驻车哨兵以防亏电。", s.voltage12V.floatValue()));
            }
            if (s.evOdoKm != null && s.hevOdoKm != null && (s.evOdoKm.intValue() + s.hevOdoKm.intValue()) > 100) {
                int tot = s.evOdoKm.intValue() + s.hevOdoKm.intValue();
                int evPct = Math.round(s.evOdoKm.intValue() * 100f / tot);
                out.add("DM-i 里程结构：纯电 " + evPct + "%（" + s.evOdoKm + " km）/ 混动 " + (100 - evPct) + "%（" + s.hevOdoKm + " km）。");
            }
        }
        if (out.isEmpty()) {
            out.add("连接 Shizuku 后点击「同步 BMS」即可生成基于实车行程的本地离线洞察（不上传任何云端数据）。");
        }
        return out.size() > 5 ? out.subList(0, 5) : out;
    }

    private static void copyIfExists(File src, File dst) {
        if (src.exists() && src.isFile() && src.canRead()) copyFile(src, dst);
    }

    private static boolean copyFile(File src, File dst) {
        FileInputStream in = null;
        FileOutputStream out = null;
        try {
            File p = dst.getParentFile();
            if (p != null && !p.exists()) p.mkdirs();
            in = new FileInputStream(src);
            out = new FileOutputStream(dst);
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            out.flush();
            return dst.length() > 0;
        } catch (Throwable ignored) {
            return false;
        } finally {
            if (in != null) try { in.close(); } catch (Throwable ignored) { }
            if (out != null) try { out.close(); } catch (Throwable ignored) { }
        }
    }
}
