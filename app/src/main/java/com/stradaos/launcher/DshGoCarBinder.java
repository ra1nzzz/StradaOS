package com.stradaos.launcher;

import android.content.Context;
import android.content.SharedPreferences;
import android.location.Location;
import android.location.LocationManager;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Binds all 20 DshGoVehicleTools.DshGoVehicleAdapter methods to the real
 * StradaOS BYD Han DM-i (2022) HAL, China ecosystem helpers, trip ledger,
 * sentry/telemetry guardian, cabin automation, OBD-II, and DtcInfo.
 */
public final class DshGoCarBinder implements DshGoVehicleTools.DshGoVehicleAdapter {

    private static DshGoCarBinder instance;

    private final Context app;
    private volatile double lastLat = Double.NaN;
    private volatile double lastLon = Double.NaN;
    private volatile double lastOutdoorTempC = Double.NaN;

    private DshGoCarBinder(Context app) {
        this.app = app.getApplicationContext();
    }

    public static synchronized void bind(Context ctx) {
        if (ctx == null) return;
        Context appCtx = ctx.getApplicationContext();
        if (instance == null || instance.app != appCtx) {
            instance = new DshGoCarBinder(appCtx);
        }
        DshGoVehicleTools.setAdapter(instance);
    }

    public static synchronized void updateEnvironment(double lat, double lon, double outdoorTempC) {
        if (instance == null) return;
        if (!Double.isNaN(lat) && !Double.isNaN(lon)) {
            instance.lastLat = lat;
            instance.lastLon = lon;
        }
        if (!Double.isNaN(outdoorTempC)) {
            instance.lastOutdoorTempC = outdoorTempC;
            try {
                BydCabinAutomation.applyStartupRulesIfDue(instance.app, instance.snap(), outdoorTempC);
            } catch (Throwable ignored) { }
        }
    }

    private SharedPreferences prefs() {
        return app.getSharedPreferences(BydHanDmiProfile.PREF_FILE, Context.MODE_PRIVATE);
    }

    private BydHal.Snapshot snap() {
        return BydHal.readSnapshot(app);
    }

    @Override
    public JSONObject queryVehicleStatus(String scope) {
        String sc = scope != null ? scope.trim().toLowerCase(Locale.US) : "all";
        BydHal.Snapshot s = snap();
        String trim = BydHanDmiProfile.normalizeTrim(s.trim != null ? s.trim : BydHanDmiProfile.getSavedTrim(app));
        BydHanDmiProfile.TrimSpec spec = BydHanDmiProfile.getSpec(trim);

        JSONObject o = new JSONObject();
        put(o, "trim", trim);
        put(o, "model", spec.displayName);
        put(o, "hardware_detected", s.hardwareDetected);
        put(o, "demo_mode", s.demoMode);
        put(o, "battery_kwh", spec.batteryKwh);
        put(o, "soc_pct", s.socPct);
        put(o, "soh_pct", s.sohPct);
        put(o, "target_soc_pct", s.socTargetPct);
        put(o, "ev_range_km", s.evRangeKm);
        put(o, "fuel_range_km", s.fuelRangeKm);
        if (s.evRangeKm != null && s.fuelRangeKm != null) {
            put(o, "total_range_km", s.evRangeKm.intValue() + s.fuelRangeKm.intValue());
        }
        put(o, "odo_km", s.totalOdoKm);
        put(o, "ev_odo_km", s.evOdoKm);
        put(o, "hev_odo_km", s.hevOdoKm);
        put(o, "drive_mode", s.driveMode);
        put(o, "gear", s.gear);
        put(o, "speed_kmh", s.speedKmh);
        put(o, "voltage_12v", s.voltage12V);
        put(o, "energy_feedback", s.energyFeedback);
        put(o, "charging", s.charging);
        put(o, "doors_locked", s.allLocked);
        put(o, "window_state", s.windowState);
        put(o, "sunroof_pct", s.sunroofPct);
        put(o, "sunshade_pct", s.sunshadePct);
        put(o, "ac_on", s.acOn);
        put(o, "driver_temp_c", s.acTempLeftC);
        put(o, "passenger_temp_c", s.acTempRightC);
        put(o, "wind_level", s.acWindLevel);
        put(o, "cycle_mode", s.acCycleMode);
        put(o, "purifier_on", s.pm25PowerOn);
        put(o, "anion_on", s.anionOn);
        put(o, "cabin_pm25", s.pm25In);
        put(o, "outdoor_pm25", s.pm25Out);
        put(o, "driver_heat", s.driverHeat);
        put(o, "driver_vent", s.driverVent);
        put(o, "pass_heat", s.passHeat);
        put(o, "pass_vent", s.passVent);
        put(o, "steering_heat", s.steeringHeat);
        put(o, "drl_on", s.drlOn);
        put(o, "engine_voice_sim_on", s.engineVoiceSimOn);
        put(o, "denied_devices", s.deniedDeviceCount);

        JSONObject tyres = new JSONObject();
        put(tyres, "fl_kpa", s.tyreFlKpa);
        put(tyres, "fr_kpa", s.tyreFrKpa);
        put(tyres, "rl_kpa", s.tyreRlKpa);
        put(tyres, "rr_kpa", s.tyreRrKpa);
        put(tyres, "target_kpa", BydHanDmiProfile.TYRE_TARGET_KPA);
        put(o, "tyres", tyres);

        String msg;
        if ("tyre".equals(sc)) {
            msg = formatTyreSummary(s);
        } else if ("power".equals(sc)) {
            msg = String.format(Locale.US, "汉 DM-i %sKM：电量 %s，%s 模式，保电目标 %s，纯电续航 %s，燃油续航 %s。",
                trim,
                pct(s.socPct),
                val(s.driveMode, "--"),
                pct(s.socTargetPct),
                km(s.evRangeKm),
                km(s.fuelRangeKm));
        } else if ("air".equals(sc)) {
            msg = String.format(Locale.US, "车内 PM2.5：%s，室外：%s，绿净%s，负离子%s。",
                ug(s.pm25In),
                ug(s.pm25Out),
                Boolean.TRUE.equals(s.pm25PowerOn) ? "开启" : "关闭",
                Boolean.TRUE.equals(s.anionOn) ? "开启" : "关闭");
        } else if ("ac".equals(sc)) {
            msg = String.format(Locale.US, "空调%s，主驾 %s / 副驾 %s，风量 %s 档，循环 %s。",
                Boolean.TRUE.equals(s.acOn) ? "已开启" : "已关闭",
                deg(s.acTempLeftC),
                deg(s.acTempRightC),
                s.acWindLevel != null ? String.valueOf(s.acWindLevel) : "--",
                s.acCycleMode != null ? (s.acCycleMode.intValue() == 1 ? "内循环" : "外循环") : "--");
        } else if ("doors".equals(sc)) {
            msg = String.format(Locale.US, "门锁：%s，天窗：%s，遮阳帘：%s。",
                Boolean.TRUE.equals(s.allLocked) ? "已全部上锁" : s.allLocked == null ? "未知" : "未全部上锁",
                pct(s.sunroofPct),
                pct(s.sunshadePct));
        } else {
            msg = BydHal.formatSummary(s);
            if (msg.length() == 0) msg = "当前暂无比亚迪车辆状态数据（可在设置中开启演示模式或授予 DiLink 权限）。";
        }
        put(o, "message", msg);
        put(o, "ok", true);
        return o;
    }

    @Override
    public float getVehicleSpeedKmh() {
        BydHal.Snapshot s = snap();
        if (s.speedKmh != null && !Float.isNaN(s.speedKmh.floatValue())) {
            return Math.max(0f, s.speedKmh.floatValue());
        }
        if (BydHal.isDemoMode(app)) return 0f;
        return Float.NaN;
    }

    @Override
    public JSONObject controlAc(JSONObject args) {
        String action = args.optString("action", "on").toLowerCase(Locale.US);
        BydHal.OpResult r;
        if ("off".equals(action)) {
            r = BydHal.setAcPower(app, false);
        } else if ("max_cool".equals(action)) {
            BydHal.setAcPower(app, true);
            BydHal.setAcTemp(app, 1, BydHanDmiProfile.AC_MIN_TEMP_C);
            BydHal.setAcTemp(app, 2, BydHanDmiProfile.AC_MIN_TEMP_C);
            BydHal.setAcCycle(app, true);
            r = BydHal.setAcWindLevel(app, BydHanDmiProfile.AC_MAX_WIND);
            if (r.ok) r = opOk("已开启最大制冷（17°C，风量 7 档，内循环）。");
        } else if ("set_temp".equals(action)) {
            int temp = clamp((int) Math.round(args.optDouble("temp_c", 22)),
                BydHanDmiProfile.AC_MIN_TEMP_C, BydHanDmiProfile.AC_MAX_TEMP_C);
            String zone = args.optString("zone", "both").toLowerCase(Locale.US);
            if ("driver".equals(zone)) {
                r = BydHal.setAcTemp(app, 1, temp);
            } else if ("passenger".equals(zone)) {
                r = BydHal.setAcTemp(app, 2, temp);
            } else {
                BydHal.OpResult r1 = BydHal.setAcTemp(app, 1, temp);
                BydHal.OpResult r2 = BydHal.setAcTemp(app, 2, temp);
                r = r1.ok && r2.ok ? opOk("双区空调温度已调至 " + temp + "°C。") : (!r1.ok ? r1 : r2);
            }
            if (args.has("wind_level") && r.ok) {
                BydHal.setAcWindLevel(app, args.optInt("wind_level", 3));
            }
        } else if ("temp_up".equals(action) || "temp_down".equals(action)) {
            int delta = "temp_up".equals(action) ? 1 : -1;
            BydHal.Snapshot s = snap();
            int baseL = s.acTempLeftC != null ? s.acTempLeftC.intValue() : 22;
            int baseR = s.acTempRightC != null ? s.acTempRightC.intValue() : baseL;
            int nl = clamp(baseL + delta, BydHanDmiProfile.AC_MIN_TEMP_C, BydHanDmiProfile.AC_MAX_TEMP_C);
            int nr = clamp(baseR + delta, BydHanDmiProfile.AC_MIN_TEMP_C, BydHanDmiProfile.AC_MAX_TEMP_C);
            BydHal.OpResult r1 = BydHal.setAcTemp(app, 1, nl);
            BydHal.OpResult r2 = BydHal.setAcTemp(app, 2, nr);
            r = r1.ok && r2.ok ? opOk("空调温度已调至 " + nl + "°C。") : (!r1.ok ? r1 : r2);
        } else if ("set_wind".equals(action)) {
            int lv = clamp(args.optInt("wind_level", 3), BydHanDmiProfile.AC_MIN_WIND, BydHanDmiProfile.AC_MAX_WIND);
            r = BydHal.setAcWindLevel(app, lv);
        } else if ("cycle".equals(action)) {
            String cy = args.optString("cycle", "INTERNAL").toUpperCase(Locale.US);
            if ("AUTO".equals(cy)) {
                r = BydHal.setAcControlMode(app, 0);
            } else {
                r = BydHal.setAcCycle(app, !"EXTERNAL".equals(cy));
            }
        } else if ("defrost_front".equals(action)) {
            r = BydHal.setAcDefrost(app, true, args.optBoolean("on", true));
        } else if ("defrost_rear".equals(action)) {
            r = BydHal.setAcDefrost(app, false, args.optBoolean("on", true));
        } else {
            r = BydHal.setAcPower(app, args.optBoolean("on", true));
        }
        return opToJson(r);
    }

    @Override
    public JSONObject controlSeatComfort(JSONObject args) {
        String target = args.optString("target", "driver").toLowerCase(Locale.US);
        String feature = args.optString("feature", "vent").toLowerCase(Locale.US);
        int level = clamp(args.optInt("level", 1), BydHal.SEAT_OFF, BydHal.SEAT_HIGH);

        if ("steering".equals(target)) {
            return opToJson(BydHal.setSteeringHeat(app, level > 0));
        }
        boolean heating = "heat".equals(feature);
        if ("both".equals(target)) {
            BydHal.OpResult r1 = BydHal.setSeatComfort(app, 1, heating, level);
            BydHal.OpResult r2 = BydHal.setSeatComfort(app, 2, heating, level);
            if (r1.ok && r2.ok) {
                return opToJson(opOk("已将前排座椅" + (heating ? "加热" : "通风") + (level == 0 ? "关闭。" : "设为 " + level + " 档。")));
            }
            return opToJson(!r1.ok ? r1 : r2);
        }
        int seat = "passenger".equals(target) ? 2 : 1;
        return opToJson(BydHal.setSeatComfort(app, seat, heating, level));
    }

    @Override
    public JSONObject controlWindowsSunroof(JSONObject args) {
        String target = args.optString("target", "windows").toLowerCase(Locale.US);
        String action = args.optString("action", "open").toLowerCase(Locale.US);
        int pct = args.has("percent") ? clamp(args.optInt("percent", 50), 0, 100) : -1;

        if ("sunshade".equals(target)) {
            int p = "close".equals(action) ? 0 : (pct >= 0 ? pct : 100);
            return opToJson(BydHal.setSunshade(app, p));
        }
        if ("sunroof".equals(target)) {
            int p;
            if ("close".equals(action)) p = 0;
            else if ("ventilate".equals(action)) p = pct >= 0 ? Math.min(pct, 20) : 15;
            else p = pct >= 0 ? pct : 80;
            return opToJson(BydHal.setSunroof(app, p));
        }
        int winAct;
        if ("close".equals(action)) winAct = BydHal.WIN_CLOSE;
        else if ("ventilate".equals(action)) winAct = BydHal.WIN_VENT;
        else winAct = BydHal.WIN_OPEN;
        return opToJson(BydHal.setWindows(app, winAct));
    }

    @Override
    public JSONObject controlAirPurifier(JSONObject args) {
        String action = args.optString("action", "on").toLowerCase(Locale.US);
        boolean on = !"off".equals(action);
        return opToJson(BydHal.setAirPurifier(app, on));
    }

    @Override
    public JSONObject controlDrivingFeatures(JSONObject args) {
        List<String> msgs = new ArrayList<String>();
        boolean anyOk = false;
        BydHal.OpResult lastErr = null;

        if (args.has("drive_mode")) {
            BydHal.OpResult r = BydHal.setDriveMode(app, args.optString("drive_mode", "EV"));
            if (r.ok) { anyOk = true; msgs.add(r.message); } else lastErr = r;
        }
        if (args.has("soc_target")) {
            int target = clamp(args.optInt("soc_target", 25), 20, 70);
            BydHal.OpResult r = BydHal.setSocTarget(app, target);
            if (r.ok) { anyOk = true; msgs.add(r.message); } else lastErr = r;
        }
        if (args.has("energy_feedback")) {
            int fb = args.optInt("energy_feedback", BydHal.FEEDBACK_STANDARD) >= 2
                ? BydHal.FEEDBACK_LARGE : BydHal.FEEDBACK_STANDARD;
            BydHal.OpResult r = BydHal.setEnergyFeedback(app, fb);
            if (r.ok) { anyOk = true; msgs.add(r.message); } else lastErr = r;
        }
        if (args.has("engine_voice_simulator")) {
            BydHal.OpResult r = BydHal.setEngineVoiceSimulator(app, args.optBoolean("engine_voice_simulator", false));
            if (r.ok) { anyOk = true; msgs.add(r.message); } else lastErr = r;
        }
        if (args.has("drl")) {
            BydHal.OpResult r = BydHal.setDrl(app, args.optBoolean("drl", true));
            if (r.ok) { anyOk = true; msgs.add(r.message); } else lastErr = r;
        }

        if (!anyOk && lastErr != null) return opToJson(lastErr);
        JSONObject o = new JSONObject();
        put(o, "ok", lastErr == null || anyOk);
        put(o, "message", msgs.isEmpty() ? "未指定需要修改的驾驶参数。" : join(msgs, "；"));
        return o;
    }

    @Override
    public JSONObject controlDoorLock(String action) {
        boolean lock = !"unlock".equalsIgnoreCase(action);
        return opToJson(BydHal.setDoorLock(app, lock));
    }

    @Override
    public JSONObject chinaNavigate(JSONObject args) {
        String action = args.optString("action", "keyword").toLowerCase(Locale.US);
        boolean ok;
        String msg;
        if ("home".equals(action)) {
            ok = ChinaCarNav.navigateHome(app);
            msg = ok ? "已发起导航：回家。" : "未找到可用的高德/BYD 导航应用。";
        } else if ("company".equals(action)) {
            ok = ChinaCarNav.navigateCompany(app);
            msg = ok ? "已发起导航：去公司。" : "未找到可用的高德/BYD 导航应用。";
        } else if ("charging".equals(action)) {
            ok = ChinaCarNav.navigateChargingStation(app);
            msg = ok ? "已发起附近充电站搜索与导航。" : "未找到可用的高德/BYD 导航应用。";
        } else if ("nearby".equals(action)) {
            String kw = args.optString("keyword", "充电站");
            ok = ChinaCarNav.searchNearby(app, kw);
            msg = ok ? "正在周边搜索：" + kw + "。" : "未能发起周边搜索。";
        } else if ("exit".equals(action)) {
            ok = ChinaCarNav.exitNavigation(app);
            msg = ok ? "已请求退出导航。" : "当前未能退出导航。";
        } else {
            String dest = args.optString("destination", args.optString("keyword", ""));
            ok = dest.trim().length() > 0 && ChinaCarNav.navigateKeyword(app, dest);
            msg = ok ? "已发起导航至：" + dest + "。" : "目的地无效或未安装高德/BYD 地图。";
        }
        JSONObject o = new JSONObject();
        put(o, "ok", ok);
        put(o, "action", action);
        put(o, "message", msg);
        return o;
    }

    @Override
    public JSONObject chinaPlayMusic(JSONObject args) {
        String mode = args.optString("mode", "");
        String song = args.optString("song", "");
        String artist = args.optString("artist", "");
        String kw = args.optString("keyword", "");
        String playlist = args.optString("playlist", "");
        ChinaCarMedia.LaunchResult r = ChinaCarMedia.playSodaMusic(app, mode, song, artist, kw, playlist);
        JSONObject o = new JSONObject();
        put(o, "ok", r.ok);
        put(o, "pkg", r.pkg);
        put(o, "label", r.label);
        put(o, "message", r.message);
        return o;
    }

    @Override
    public JSONObject mediaControl(JSONObject args) {
        String action = args.optString("action", "toggle");
        int volumePct = args.optInt("volume_pct", -1);
        int step = args.optInt("step", 8);
        ChinaCarMedia.LaunchResult r = ChinaCarMedia.sendMediaAction(app, action, volumePct, step);
        JSONObject o = new JSONObject();
        put(o, "ok", r.ok);
        put(o, "action", action);
        put(o, "message", r.message);
        return o;
    }

    @Override
    public JSONObject launchApp(String appName) {
        String name = appName != null ? appName.trim() : "";
        String low = name.toLowerCase(Locale.US);
        if (low.contains("360") || name.contains("全景") || name.contains("影像")) {
            boolean ok = BydCarActions.open360Panorama(app);
            if (ok) {
                JSONObject o = new JSONObject();
                put(o, "ok", true);
                put(o, "app_name", name);
                put(o, "pkg", BydCarActions.PKG_AVC);
                put(o, "message", "已打开 360° 全景影像。");
                return o;
            }
        }
        ChinaCarMedia.LaunchResult r = ChinaCarMedia.launchByAlias(app, name);
        JSONObject o = new JSONObject();
        put(o, "ok", r.ok);
        put(o, "pkg", r.pkg);
        put(o, "label", r.label);
        put(o, "message", r.message);
        return o;
    }

    @Override
    public JSONObject diagnoseObd(JSONObject args) {
        String action = args.optString("action", "read").toLowerCase(Locale.US);
        JSONObject o = new JSONObject();
        if ("clear_dtc".equals(action) || "clear".equals(action)) {
            if (!Obd.running()) {
                put(o, "ok", false);
                put(o, "message", "OBD 扫描仪未连接，无法清除故障码。");
                return o;
            }
            int prev = Obd.dtcs != null ? Obd.dtcs.size() : 0;
            Obd.requestClear();
            put(o, "ok", true);
            put(o, "requested", true);
            put(o, "previous_dtc_count", prev);
            put(o, "message", "已向 OBD 扫描仪发送清除故障码指令（当前记录 " + prev + " 条，请稍后复检）。");
            return o;
        }

        List<String> dtcs = Obd.dtcs != null ? new ArrayList<String>(Obd.dtcs) : new ArrayList<String>();
        List<String> pending = Obd.pending != null ? new ArrayList<String>(Obd.pending) : new ArrayList<String>();
        JSONArray arr = new JSONArray();
        for (String code : dtcs) {
            DtcInfo.Entry e = DtcInfo.get(app, code);
            JSONObject item = new JSONObject();
            put(item, "code", code);
            put(item, "severity", e.severity);
            put(item, "summary", e.es != null ? e.es : (e.en != null ? e.en : DtcInfo.system(code)));
            if (e.advice != null) put(item, "advice", e.advice);
            arr.put(item);
        }
        JSONArray pendArr = new JSONArray();
        for (String code : pending) pendArr.put(code);

        put(o, "ok", true);
        put(o, "obd_running", Obd.running());
        put(o, "obd_status", Obd.status);
        put(o, "mil", Obd.mil);
        put(o, "dtcs", arr);
        put(o, "pending_dtcs", pendArr);
        if (!Obd.running()) {
            put(o, "message", "OBD 扫描仪当前未连接（可在设置 → 车辆 → OBD-II 扫描仪 中开启）。");
        } else if (dtcs.isEmpty() && pending.isEmpty()) {
            put(o, "message", "OBD 体检正常：未检测到当前或待确认故障码。");
        } else {
            put(o, "message", "检测到 " + dtcs.size() + " 条故障码、" + pending.size() + " 条待确认故障码：" + join(dtcs, ", "));
        }
        return o;
    }

    @Override
    public JSONObject energyAdvisor(JSONObject args) {
        BydHal.Snapshot s = snap();
        String trim = BydHanDmiProfile.normalizeTrim(s.trim != null ? s.trim : BydHanDmiProfile.getSavedTrim(app));
        int soc = s.socPct != null ? s.socPct.intValue() : 65;
        int target = s.socTargetPct != null ? s.socTargetPct.intValue() : 25;
        String mode = s.driveMode != null ? s.driveMode : "EV";
        double tempC = !Double.isNaN(lastOutdoorTempC) ? lastOutdoorTempC : 24.0;
        double plannedKm = args.optDouble("planned_km", 45.0);
        boolean highway = args.optBoolean("highway", false);

        BydHanDmiProfile.EnergyAdvice adv = BydHanDmiProfile.adviseEnergy(trim, soc, target, mode, tempC, plannedKm, highway);
        JSONObject o = new JSONObject();
        put(o, "ok", true);
        put(o, "trim", trim);
        put(o, "soc_pct", soc);
        put(o, "outdoor_temp_c", tempC);
        put(o, "estimated_ev_km", adv.estimatedEvKm);
        put(o, "usable_ev_km", adv.usableEvKm);
        put(o, "temp_factor", adv.tempFactor);
        put(o, "speed_factor", adv.speedFactor);
        put(o, "recommended_mode", adv.recommendedMode);
        put(o, "recommended_soc_target", adv.recommendedSocTarget);
        put(o, "charging_advice", adv.chargingAdvice);
        put(o, "reason", adv.reason);
        put(o, "needs_full_calibration_tip", adv.needsFullCalibrationTip);
        put(o, "message", String.format(Locale.US,
            "汉 DM-i %sKM：当前电量 %d%%，预估纯电续航 %d km（可用约 %d km）；建议 %s 模式，SOC 保电目标 %d%%。%s %s",
            trim, soc, adv.estimatedEvKm, adv.usableEvKm, adv.recommendedMode, adv.recommendedSocTarget,
            adv.reason, adv.chargingAdvice));
        return o;
    }

    @Override
    public JSONObject maintenanceManager(JSONObject args) {
        String action = args.optString("action", "status").toLowerCase(Locale.US);
        JSONObject o = new JSONObject();
        if ("install_templates".equals(action)) {
            int added = BydHanDmiProfile.installMaintenanceTemplates(app);
            put(o, "ok", true);
            put(o, "installed", added);
            put(o, "message", added > 0
                ? ("已导入 " + added + " 项 2022 汉 DM-i 双里程保养模板。")
                : "2022 汉 DM-i 双里程保养模板已存在，无需重复导入。");
            return o;
        }
        BydHal.Snapshot s = snap();
        SharedPreferences p = prefs();
        double odoKm = s.totalOdoKm != null ? s.totalOdoKm.doubleValue()
            : p.getFloat(BydHanDmiProfile.PREF_ODO_BASE, 0f) + p.getFloat(BydHanDmiProfile.PREF_ODO_GPS_M, 0f) / 1000.0;
        int hevKm = s.hevOdoKm != null ? s.hevOdoKm.intValue() : 0;
        JSONArray items;
        try {
            items = new JSONArray(p.getString(BydHanDmiProfile.PREF_MAINT, "[]"));
        } catch (Throwable e) {
            items = new JSONArray();
        }
        put(o, "ok", true);
        put(o, "odo_km", odoKm);
        put(o, "hev_km", hevKm);
        put(o, "count", items.length());
        put(o, "items", items);
        put(o, "message", String.format(Locale.US,
            "当前总里程约 %.0f km（HEV %d km），共有 %d 项保养提醒记录。建议每月至少一次慢充至 100%% 校准刀片电池。",
            odoKm, hevKm, items.length()));
        return o;
    }

    @Override
    public JSONObject weatherAndAir(JSONObject args) {
        BydHal.Snapshot s = snap();
        double[] latLon = currentLatLon();
        ChinaWeatherAir.AirQuality aq = null;
        String city = args.optString("city", "");
        if (!Double.isNaN(latLon[0]) && !Double.isNaN(latLon[1])) {
            aq = ChinaWeatherAir.fetchAirQuality(app, latLon[0], latLon[1]);
            if (city.length() == 0) {
                String g = ChinaWeatherAir.reverseGeocodeCity(app, latLon[0], latLon[1]);
                if (g != null) city = g;
            }
        }
        if (city.length() == 0) city = prefs().getString("city_name", "当前位置");
        int cabinPm = s.pm25In != null ? s.pm25In.intValue() : -1;
        int outPm = aq != null ? aq.pm25 : (s.pm25Out != null ? s.pm25Out.intValue() : -1);
        int aqi = aq != null ? aq.aqi : (outPm >= 0 ? ChinaWeatherAir.calcChinaAqi(outPm, -1) : -1);
        String label = aq != null && aq.label != null ? aq.label : (aqi >= 0 ? ChinaWeatherAir.aqiGradeLabel(aqi) : "未知");
        String advice = ChinaWeatherAir.cabinAirAdvice(cabinPm, outPm);

        JSONObject o = new JSONObject();
        put(o, "ok", true);
        put(o, "city", city);
        put(o, "cabin_pm25", cabinPm);
        put(o, "outdoor_pm25", outPm);
        put(o, "aqi", aqi);
        put(o, "aqi_label", label);
        put(o, "advice", advice);
        put(o, "message", String.format(Locale.US, "%s：室外 AQI %s（%s），室外 PM2.5 %s，车内 PM2.5 %s。%s",
            city,
            aqi >= 0 ? String.valueOf(aqi) : "--",
            label,
            outPm >= 0 ? outPm + " µg/m³" : "--",
            cabinPm >= 0 ? cabinPm + " µg/m³" : "--",
            advice));
        return o;
    }

    @Override
    public JSONObject runSceneMacro(String scene) {
        String sc = scene != null ? scene.trim().toLowerCase(Locale.US) : "";
        JSONObject o = new JSONObject();
        String msg;
        if ("cool_down".equals(sc) || "极速降温".equals(sc)) {
            BydHal.setAcPower(app, true);
            BydHal.setAcTemp(app, 1, 18);
            BydHal.setAcTemp(app, 2, 18);
            BydHal.setAcWindLevel(app, 6);
            BydHal.setAcCycle(app, true);
            BydHal.setSeatComfort(app, 1, false, BydHal.SEAT_HIGH);
            BydHal.setSeatComfort(app, 2, false, BydHal.SEAT_HIGH);
            BydHal.setSunshade(app, 0);
            msg = "已执行「极速降温」：空调 18°C 风量 6 档内循环、前排座椅通风 2 档、关闭遮阳帘。";
        } else if ("warm_up".equals(sc) || "冬季暖车".equals(sc)) {
            BydHal.setAcPower(app, true);
            BydHal.setAcTemp(app, 1, 25);
            BydHal.setAcTemp(app, 2, 25);
            BydHal.setAcWindLevel(app, 4);
            BydHal.setAcDefrost(app, true, true);
            BydHal.setSeatComfort(app, 1, true, BydHal.SEAT_HIGH);
            BydHal.setSeatComfort(app, 2, true, BydHal.SEAT_HIGH);
            BydHal.setSteeringHeat(app, true);
            msg = "已执行「冬季暖车」：空调 25°C、前除霜、前排座椅加热 2 档、方向盘加热开启。";
        } else if ("air_purify".equals(sc) || "purify_air".equals(sc) || "雾霾绿净".equals(sc)) {
            BydHal.setWindows(app, BydHal.WIN_CLOSE);
            BydHal.setSunroof(app, 0);
            BydHal.setAcPower(app, true);
            BydHal.setAcCycle(app, true);
            BydHal.setAirPurifier(app, true);
            msg = "已执行「雾霾绿净」：关闭车窗天窗、切换内循环并开启绿净负离子净化。";
        } else if ("long_trip".equals(sc) || "highway_save".equals(sc) || "长途保电".equals(sc)) {
            BydHal.setDriveMode(app, "HEV");
            BydHal.setSocTarget(app, 50);
            BydHal.setEnergyFeedback(app, BydHal.FEEDBACK_STANDARD);
            msg = "已执行「长途保电」：切换 HEV 混动模式、SOC 保电目标 50%、标准动能回收。";
        } else if ("camping".equals(sc) || "camp_rest".equals(sc) || "露营小憩".equals(sc)) {
            BydHal.setWindows(app, BydHal.WIN_CLOSE);
            BydHal.setSunroof(app, 0);
            BydHal.setSunshade(app, 0);
            BydHal.setAcPower(app, true);
            BydHal.setAcTemp(app, 1, 23);
            BydHal.setAcTemp(app, 2, 23);
            BydHal.setAcWindLevel(app, 2);
            msg = "已执行「露营小憩」：空调恒温 23°C 轻风，关闭车窗天窗与遮阳帘。";
        } else {
            put(o, "ok", false);
            put(o, "scene", sc);
            put(o, "message", "未知场景宏：" + sc);
            return o;
        }
        put(o, "ok", true);
        put(o, "scene", sc);
        put(o, "message", msg);
        return o;
    }

    @Override
    public JSONObject queryTripEnergyLedger(JSONObject args) {
        BydHal.Snapshot s = snap();
        BydTripLedger ledger = BydTripLedger.getInstance(app);
        if (s.demoMode) {
            ledger.seedDemoHistoryIfEmpty(s.trim, s.timestampMs > 0 ? s.timestampMs : System.currentTimeMillis());
        }
        JSONObject full = ledger.toSummaryJson(s);
        String scope = args != null ? args.optString("scope", "summary").trim().toLowerCase(Locale.US) : "summary";
        JSONObject o = new JSONObject();
        put(o, "ok", true);
        put(o, "scope", scope);
        if ("trips".equals(scope)) {
            put(o, "trips", full.optJSONArray("trips"));
            put(o, "message", "已读取最近 " + (full.optJSONArray("trips") != null ? full.optJSONArray("trips").length() : 0) + " 条行驶行程记录。");
        } else if ("charges".equals(scope)) {
            put(o, "charges", full.optJSONArray("charges"));
            put(o, "lfp_calibration_due", full.optBoolean("lfp_calibration_due", false));
            put(o, "message", "已读取最近 " + (full.optJSONArray("charges") != null ? full.optJSONArray("charges").length() : 0)
                + " 条充电记录" + (full.optBoolean("lfp_calibration_due", false) ? "（建议慢充至 100% 校准刀片电池）。" : "。"));
        } else if ("drains".equals(scope)) {
            put(o, "parked_drains", full.optJSONArray("parked_drains"));
            put(o, "message", "已读取驻车掉电检测记录（" + (full.optJSONArray("parked_drains") != null ? full.optJSONArray("parked_drains").length() : 0) + " 条）。");
        } else if ("daily".equals(scope)) {
            put(o, "daily_7d", full.optJSONArray("daily_7d"));
            put(o, "rolling_kwh_per_100km", full.opt("rolling_kwh_per_100km"));
            put(o, "recent_50km_kwh_per_100km", full.opt("recent_50km_kwh_per_100km"));
            put(o, "message", "已读取近 7 天 DM-i 能耗与里程趋势。");
        } else if ("range".equals(scope)) {
            put(o, "bms_ev_range_km", full.opt("bms_ev_range_km"));
            put(o, "projected_ev_range_km", full.opt("projected_ev_range_km"));
            put(o, "range_realism_ratio", full.opt("range_realism_ratio"));
            put(o, "rolling_kwh_per_100km", full.opt("rolling_kwh_per_100km"));
            put(o, "recent_50km_kwh_per_100km", full.opt("recent_50km_kwh_per_100km"));
            put(o, "message", String.format(Locale.US,
                "表显纯电续航 %s km，实测折算续航 %s km（近 50 km 能耗 %s kWh/100km）。",
                full.opt("bms_ev_range_km"), full.opt("projected_ev_range_km"), full.opt("recent_50km_kwh_per_100km")));
        } else {
            o = full;
            put(o, "ok", true);
            put(o, "scope", "summary");
            put(o, "message", String.format(Locale.US,
                "汉 DM-i 行程账本：表显纯电 %s km / 实测预估 %s km，滚动能耗 %s kWh/100km，行程 %d 条 / 充电 %d 条。",
                full.opt("bms_ev_range_km"),
                full.opt("projected_ev_range_km"),
                full.opt("rolling_kwh_per_100km"),
                full.optJSONArray("trips") != null ? full.optJSONArray("trips").length() : 0,
                full.optJSONArray("charges") != null ? full.optJSONArray("charges").length() : 0));
        }
        return o;
    }

    @Override
    public JSONObject manageSentryGuardian(JSONObject args) {
        BydHal.Snapshot s = snap();
        BydTripLedger ledger = BydTripLedger.getInstance(app);
        BydSentryTelemetry sentry = BydSentryTelemetry.getInstance(app);
        String action = args != null ? args.optString("action", "status").trim().toLowerCase(Locale.US) : "status";
        JSONObject ledgerJson = ledger.toSummaryJson(s);

        if ("arm".equals(action)) {
            BydSentryTelemetry.BatteryHealth h = BydSentryTelemetry.evaluate12VGuardian(s.voltage12V, s.socPct);
            if (h == BydSentryTelemetry.BatteryHealth.CRITICAL_CUTOFF) {
                JSONObject o = sentry.toSentryJson(s, ledgerJson);
                put(o, "ok", false);
                put(o, "message", "12V 小电瓶或高压电量低于保护阈值（11.8V / 15%），已拒绝开启本地驻车哨兵。");
                return o;
            }
            sentry.setArmed(app, true);
            JSONObject o = sentry.toSentryJson(s, ledgerJson);
            put(o, "ok", true);
            put(o, "message", "已开启本地零流量驻车哨兵与 12V 护电守护。");
            return o;
        }
        if ("disarm".equals(action)) {
            sentry.setArmed(app, false);
            JSONObject o = sentry.toSentryJson(s, ledgerJson);
            put(o, "ok", true);
            put(o, "message", "已关闭本地驻车哨兵。");
            return o;
        }
        JSONObject o = sentry.toSentryJson(s, ledgerJson);
        put(o, "ok", true);
        if ("events".equals(action)) {
            JSONArray evs = o.optJSONArray("events");
            put(o, "message", "当前共有 " + (evs != null ? evs.length() : 0) + " 条驻车哨兵/护电记录。");
        } else {
            BydSentryTelemetry.BatteryHealth h = BydSentryTelemetry.evaluate12VGuardian(s.voltage12V, s.socPct);
            put(o, "message", String.format(Locale.US,
                "驻车哨兵：%s，12V 护电状态：%s（%s），自动断电保护：%s。",
                sentry.isArmed() ? "已布防" : "未开启",
                h.name(),
                s.voltage12V != null ? String.format(Locale.US, "%.1fV", s.voltage12V.floatValue()) : "无读数",
                sentry.isAutoCutoffTriggered() ? "已触发" : "正常"));
        }
        return o;
    }

    @Override
    public JSONObject pushTelemetryReport(JSONObject args) {
        BydHal.Snapshot s = snap();
        JSONObject ledgerJson = BydTripLedger.getInstance(app).toSummaryJson(s);
        String action = args != null ? args.optString("action", "preview").trim().toLowerCase(Locale.US) : "preview";
        String target = args != null ? args.optString("target", "configured").trim().toLowerCase(Locale.US) : "configured";
        String note = args != null ? args.optString("note", "") : "";

        if ("push".equals(action)) {
            // URL is strictly read from SharedPreferences inside pushToConfiguredWebhook; raw URL args are ignored.
            BydHal.OpResult r = BydSentryTelemetry.pushToConfiguredWebhook(app, s, ledgerJson, target, note);
            return opToJson(r);
        }

        String effTarget = "configured".equals(target)
            ? prefs().getString(BydSentryTelemetry.PREF_WEBHOOK_TYPE, "wecom").trim().toLowerCase(Locale.US)
            : target;
        JSONObject payload;
        double[] ll = currentLatLon();
        if ("dingtalk".equals(effTarget)) {
            payload = BydSentryTelemetry.buildDingTalkPayload(s, ledgerJson, note);
        } else if ("feishu".equals(effTarget)) {
            payload = BydSentryTelemetry.buildFeishuPayload(s, ledgerJson, note);
        } else if ("home_assistant".equals(effTarget)) {
            payload = BydSentryTelemetry.buildHomeAssistantPayload(s, ledgerJson);
        } else if ("abrp".equals(effTarget)) {
            payload = BydSentryTelemetry.buildAbrpPayload(s, ledgerJson, ll[0], ll[1]);
        } else {
            payload = BydSentryTelemetry.buildWeComPayload(s, ledgerJson, note);
        }
        JSONObject o = new JSONObject();
        put(o, "ok", true);
        put(o, "action", "preview");
        put(o, "target", effTarget);
        put(o, "webhook_configured", prefs().getString(BydSentryTelemetry.PREF_WEBHOOK_URL, "").trim().length() > 0);
        put(o, "payload", payload);
        put(o, "message", "已生成 " + effTarget + " 遥测报文预览（未发送外网）。");
        return o;
    }

    @Override
    public JSONObject controlSplitInterconnect(JSONObject args) {
        String action = args != null ? args.optString("action", "detect").trim().toLowerCase(Locale.US) : "detect";
        JSONObject o = new JSONObject();
        if ("interconnect".equals(action)) {
            String target = args != null ? args.optString("protocol", args.optString("primary_pkg", "diplay")) : "diplay";
            boolean ok = BydCarActions.launchInterconnect(app, target);
            put(o, "ok", ok);
            put(o, "action", "interconnect");
            put(o, "target", target);
            put(o, "message", ok ? ("已尝试启动手机互联：" + target + "。") : ("未在当前车机检测到可用的手机互联应用：" + target + "。"));
            return o;
        }
        if ("split_screen".equals(action)) {
            String pNav = args != null ? args.optString("primary_pkg", "") : "";
            String pMedia = args != null ? args.optString("secondary_pkg", "") : "";
            if (pNav.trim().length() == 0) {
                pNav = firstInstalledPkg(new String[]{"com.byd.automap", "com.autonavi.amapauto", "com.byd.launchermap", "com.baidu.naviauto"});
            }
            if (pMedia.trim().length() == 0) {
                pMedia = firstInstalledPkg(new String[]{"com.luna.music.car", "com.tencent.qqmusiccar", "cn.kuwo.kwmusiccar", "com.netease.cloudmusic.iot"});
            }
            boolean ok = BydCarActions.launchSplitScreenPair(app, pNav, pMedia);
            put(o, "ok", ok);
            put(o, "action", "split_screen");
            put(o, "primary_pkg", pNav);
            put(o, "secondary_pkg", pMedia);
            put(o, "message", ok ? ("已请求分屏启动：" + pNav + " + " + pMedia + "。") : "当前环境不支持或未找到可分屏的导航/音乐应用。");
            return o;
        }
        List<String[]> found = BydCarActions.detectInstalledInterconnectApps(app);
        JSONArray arr = new JSONArray();
        for (int i = 0; i < found.size(); i++) {
            String[] row = found.get(i);
            JSONObject item = new JSONObject();
            put(item, "pkg", row[0]);
            put(item, "label", row[1]);
            put(item, "protocol", row[2]);
            arr.put(item);
        }
        put(o, "ok", true);
        put(o, "action", "detect");
        put(o, "count", arr.length());
        put(o, "installed_apps", arr);
        put(o, "message", arr.length() > 0 ? ("检测到 " + arr.length() + " 个已安装的手机互联接收端。") : "当前未检测到第三方 CarPlay/AA/HiCar/CarLife 接收端。");
        return o;
    }

    private String firstInstalledPkg(String[] pkgs) {
        if (pkgs == null || pkgs.length == 0) return "";
        try {
            android.content.pm.PackageManager pm = app.getPackageManager();
            for (int i = 0; i < pkgs.length; i++) {
                if (pm.getLaunchIntentForPackage(pkgs[i]) != null) return pkgs[i];
            }
        } catch (Throwable ignored) { }
        return pkgs[0];
    }

    private double[] currentLatLon() {
        if (!Double.isNaN(lastLat) && !Double.isNaN(lastLon)) {
            return new double[]{lastLat, lastLon};
        }
        SharedPreferences p = prefs();
        if (p.contains("sun_lat") && p.contains("sun_lon")) {
            return new double[]{p.getFloat("sun_lat", 0f), p.getFloat("sun_lon", 0f)};
        }
        try {
            LocationManager lm = (LocationManager) app.getSystemService(Context.LOCATION_SERVICE);
            if (lm != null) {
                Location loc = lm.getLastKnownLocation(LocationManager.GPS_PROVIDER);
                if (loc == null) loc = lm.getLastKnownLocation(LocationManager.NETWORK_PROVIDER);
                if (loc != null) return new double[]{loc.getLatitude(), loc.getLongitude()};
            }
        } catch (Throwable ignored) { }
        return new double[]{Double.NaN, Double.NaN};
    }

    private static String formatTyreSummary(BydHal.Snapshot s) {
        return String.format(Locale.US,
            "四轮胎压：左前 %s / 右前 %s / 左后 %s / 右后 %s（标准 %d kPa）。",
            tyreItem(s.tyreFlKpa), tyreItem(s.tyreFrKpa), tyreItem(s.tyreRlKpa), tyreItem(s.tyreRrKpa),
            BydHanDmiProfile.TYRE_TARGET_KPA);
    }

    private static String tyreItem(Integer kpa) {
        if (kpa == null) return "--";
        return kpa.intValue() + " kPa(" + BydHanDmiProfile.tyreAlertLabel(kpa.intValue()) + ")";
    }

    private static BydHal.OpResult opOk(String msg) {
        return new BydHal.OpResult(true, msg, false);
    }

    private static JSONObject opToJson(BydHal.OpResult r) {
        JSONObject o = new JSONObject();
        put(o, "ok", r != null && r.ok);
        put(o, "permission_denied", r != null && r.permissionDenied);
        put(o, "message", r != null ? r.message : "操作无返回。");
        return o;
    }

    private static int clamp(int v, int lo, int hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }

    private static String val(String v, String fallback) {
        return v != null && v.length() > 0 ? v : fallback;
    }

    private static String pct(Integer v) { return v != null ? v.intValue() + "%" : "--"; }
    private static String km(Integer v) { return v != null ? v.intValue() + " km" : "--"; }
    private static String deg(Integer v) { return v != null ? v.intValue() + "°C" : "--"; }
    private static String ug(Integer v) { return v != null ? v.intValue() + " µg/m³" : "--"; }

    private static void put(JSONObject o, String k, Object v) {
        try {
            if (v != null) o.put(k, v);
        } catch (JSONException ignored) { }
    }

    private static String join(List<String> list, String sep) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < list.size(); i++) {
            if (i > 0) sb.append(sep);
            sb.append(list.get(i));
        }
        return sb.toString();
    }
}
