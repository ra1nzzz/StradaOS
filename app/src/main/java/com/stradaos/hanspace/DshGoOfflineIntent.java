package com.stradaos.hanspace;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Deterministic fast-path Chinese offline intent matcher (<15ms, zero network/API-key dependency).
 * High-risk commands (door locks, clear DTC) still emit tool calls routed through DshGoSafetyGate.
 */
public final class DshGoOfflineIntent {

    private static final Pattern TEMP_PAT = Pattern.compile("(1[7-9]|2[0-9]|3[0-2])(?:\\.\\d)?\\s*度");
    private static final Pattern WIND_PAT = Pattern.compile("(?:风量|风速).*?([1-7])");
    private static final Pattern PCT_PAT = Pattern.compile("(\\d{1,3})\\s*%");
    private static final Pattern SOC_PAT = Pattern.compile("(\\d{2})\\s*%?");
    private static final Pattern PLAY_ARTIST_SONG = Pattern.compile("(?:播放|来一首|放一首|听)(.{1,16}?)的(.{1,24})");
    private static final Pattern PLAY_KEYWORD = Pattern.compile("(?:播放|来一首|放一首|听)(.{1,30})");
    private static final Pattern NAV_TO = Pattern.compile("(?:导航去|帮我导航去|带我去|导航到|去)(.{1,32})");
    private static final Pattern NAV_NEARBY = Pattern.compile("(?:附近|找附近|搜附近|最近的)(.{1,24})");
    private static final Pattern OPEN_APP = Pattern.compile("(?:打开|启动)(.{1,20})");

    private DshGoOfflineIntent() { }

    public static final class IntentCall {
        public final String toolName;
        public final JSONObject args;
        public final String label;

        public IntentCall(String toolName, JSONObject args, String label) {
            this.toolName = toolName;
            this.args = args != null ? args : new JSONObject();
            this.label = label != null ? label : toolName;
        }
    }

    public static IntentCall match(String userText) {
        if (userText == null) return null;
        String raw = clean(userText);
        if (raw.isEmpty()) return null;
        String lower = raw.toLowerCase(Locale.US);
        boolean isOff = containsAny(lower, "关闭", "关掉", "关了", "停止", "取消") || lower.equals("关");

        // 0. Explicit Memory & API Balance fast-paths (Wave 9 Modules B + E — must run BEFORE AC/window/nav
        //    so phrases like "记住我空调喜欢23度" save a preference rather than actuating AC immediately).
        if (containsAny(lower, "查余额", "查一下余额", "查api余额", "查一下api余额", "api余额", "api 余额",
                "deepseek余额", "deepseek 余额", "阶跃余额", "阶跃还剩多少钱", "语音余额",
                "账户余额", "模型余额")
                || (lower.contains("还剩多少钱") && containsAny(lower, "api", "模型", "语音", "deepseek", "阶跃", "额度", "大肥鱼"))) {
            JSONObject a = obj("action", "check_balance");
            put(a, "force_refresh", true);
            return call("whale_persona_voice", a, "查询 API 账户余额");
        }
        if (containsAny(lower, "查看你记住了什么", "你记住了什么", "你记得什么", "查看记忆", "我的记忆", "长期记忆")) {
            return call("whale_persona_voice", obj("action", "memory_list"), "查看长期记忆");
        }
        Matcher forgetMatcher = Pattern.compile("(?:忘掉关于|忘记关于|删除关于|忘掉|忘记)(.+?)(?:的记忆|记忆)?$").matcher(raw);
        if (forgetMatcher.find() && (lower.contains("记忆") || containsAny(lower, "忘掉关于", "忘记关于", "删除关于", "忘掉我", "忘记我"))) {
            String q = stripTail(forgetMatcher.group(1));
            if (q.length() >= 1) {
                JSONObject a = obj2("action", "memory_forget", "memory_query", q);
                return call("whale_persona_voice", a, "遗忘记忆：" + q);
            }
        }
        Matcher memSaveMatcher = Pattern.compile("^(?:请|帮我)?记住(?:一下)?[：:，,\\s]*(.{2,120})").matcher(raw);
        if (memSaveMatcher.find()) {
            String memText = stripTail(memSaveMatcher.group(1));
            if (memText.length() >= 2) {
                String mType = (memText.contains("家在") || memText.contains("公司在") || memText.contains("地址") || memText.contains("小区"))
                        ? "place"
                        : ((memText.contains("喜欢") || memText.contains("习惯") || memText.contains("空调") || memText.contains("称呼"))
                            ? "preference" : "fact");
                JSONObject a = obj2("action", "memory_save", "memory_text", memText);
                put(a, "memory_type", mType);
                return call("whale_persona_voice", a, "记住偏好/事实");
            }
        }

        // 1. Scene macros (highest priority for combined comfort actions).
        if (containsAny(lower, "极速降温", "一键降温", "太热了", "快热死了")) {
            return call("dshgo_scene_macro", obj("scene", "cool_down"), "极速降温");
        }
        if (containsAny(lower, "冬季暖车", "一键暖车", "好冷", "太冷了", "暖车")) {
            return call("dshgo_scene_macro", obj("scene", "warm_up"), "冬季暖车");
        }
        if (containsAny(lower, "雾霾绿净", "一键绿净", "净化空气", "除霾")) {
            return call("dshgo_scene_macro", obj("scene", "purify_air"), "雾霾绿净");
        }
        if (containsAny(lower, "长途保电", "高速保电", "保电模式")) {
            return call("dshgo_scene_macro", obj("scene", "highway_save"), "长途保电");
        }
        if (containsAny(lower, "露营小憩", "小憩模式", "午休模式", "休息模式")) {
            return call("dshgo_scene_macro", obj("scene", "camp_rest"), "露营小憩");
        }
        if (containsAny(lower, "一键通勤", "通勤模式")) {
            return call("dshgo_scene_macro", obj("scene", "commute"), "一键通勤");
        }

        // 2. Door lock (ALWAYS routed to tool so SafetyGate enforces parked + approval).
        if (containsAny(lower, "解锁车门", "解锁", "开锁", "打开车锁", "开门锁")) {
            return call("byd_control_door_lock", obj("action", "unlock"), "解锁车门");
        }
        if (containsAny(lower, "锁车", "锁门", "锁上车门", "全车上锁", "上锁")) {
            return call("byd_control_door_lock", obj("action", "lock"), "锁定车门");
        }

        // 3. OBD diagnostics & clear DTC (clear_dtc routed through SafetyGate HIGH_RISK).
        if (containsAny(lower, "清除故障码", "清空故障码", "消码", "清码")) {
            return call("obd_diagnose_health", obj("action", "clear_dtc"), "清除故障码");
        }
        if (containsAny(lower, "故障诊断", "故障码", "检测故障", "车况诊断", "obd")) {
            return call("obd_diagnose_health", obj("action", "read"), "故障诊断");
        }

        // 3b. BYDMate clean-room parity voice shortcuts (HUD / cluster / blind-spot / capsule / diagnostics / fuel).
        if (containsAny(lower, "打开hud", "开启hud", "抬头显示", "关闭hud", "关掉hud")) {
            return call("byd_xiaodi_cabin_system", obj("action", isOff ? "hud_off" : "hud_on"), isOff ? "关闭 W-HUD" : "开启 W-HUD");
        }
        if (containsAny(lower, "投射到仪表", "投屏到仪表", "仪表投射", "仪表导航")) {
            return call("byd_xiaodi_cabin_system", obj("action", "cluster_project"), "投射到仪表盘");
        }
        if (containsAny(lower, "盲区影像", "盲区辅助", "转向盲区")) {
            return call("byd_xiaodi_cabin_system", obj("action", isOff ? "blindspot_off" : "blindspot_on"), isOff ? "关闭盲区辅助" : "开启盲区辅助");
        }
        if (containsAny(lower, "龙颜车模", "车模模式", "车模舞台", "切到车模", "显示车模")) {
            return call("cockpit_layout_compose", obj2("action", "preset", "preset_id", CockpitLayoutSpec.PRESET_CAR_STAGE), "龙颜车模舞台");
        }
        if (containsAny(lower, "桌面歌词", "悬浮歌词", "歌词悬浮")) {
            return call("byd_xiaodi_cabin_system", obj("action", isOff ? "floating_lyrics_off" : "floating_lyrics_on"), isOff ? "关闭桌面悬浮歌词" : "开启桌面悬浮歌词");
        }
        if (containsAny(lower, "小白点", "悬浮球")) {
            return call("byd_xiaodi_cabin_system", obj("action", isOff ? "capsule_off" : "floating_ball_on"), isOff ? "关闭全局小白点" : "开启全局小白点");
        }
        if (containsAny(lower, "赤帝红", "玄空黑", "雪域白", "时光灰", "千山翠", "极光蓝") && containsAny(lower, "车漆", "颜色", "换成", "切换")) {
            String paint = lower.contains("赤帝红") ? "emperor_red"
                : lower.contains("玄空黑") ? "obsidian_black"
                : lower.contains("雪域白") ? "snow_white"
                : lower.contains("时光灰") ? "time_grey"
                : lower.contains("千山翠") ? "emerald_green" : "aurora_blue";
            return call("byd_xiaodi_cabin_system", obj2("action", "car_paint", "color", paint), "切换汉车模车漆");
        }
        if (containsAny(lower, "省电模式", "静态省电", "均衡模式", "流畅模式", "60帧", "30帧")) {
            String pm = containsAny(lower, "静态", "省电") ? HanThemeWorkshop.PERF_LITE_STATIC
                : containsAny(lower, "均衡", "30帧") ? HanThemeWorkshop.PERF_BALANCED_30
                : HanThemeWorkshop.PERF_SMOOTH_60;
            return call("byd_xiaodi_cabin_system", obj2("action", "perf_mode", "color", pm), "切换渲染性能档位");
        }
        if (containsAny(lower, "悬浮窗", "车况胶囊", "悬浮胶囊")) {
            return call("byd_xiaodi_cabin_system", obj("action", isOff ? "capsule_off" : "capsule_on"), isOff ? "关闭悬浮胶囊" : "开启悬浮胶囊");
        }
        if (containsAny(lower, "全车模块诊断", "模块诊断", "ecu诊断", "扫故障码")) {
            return call("byd_xiaodi_cabin_system", obj("action", "module_diag"), "P挡模块只读诊断");
        }

        // 4. Maintenance / energy advisor / trip ledger / sentry / telemetry / weather / cabin air.
        if (containsAny(lower, "最近行程", "行程记录", "行程统计", "能耗趋势", "电耗趋势", "7日能耗", "七日能耗",
                "充电记录", "实际续航", "真实续航", "预估续航", "驻车掉电", "掉电统计", "油耗统计", "油耗",
                "trip stats", "trip ledger", "projected range", "vampire drain", "charge history")) {
            String scope = containsAny(lower, "充电记录", "charge history") ? "charges"
                    : containsAny(lower, "掉电", "vampire drain") ? "drains"
                    : containsAny(lower, "趋势", "7日", "七日") ? "daily"
                    : containsAny(lower, "实际续航", "真实续航", "预估续航", "projected range") ? "range"
                    : containsAny(lower, "行程", "trip") ? "trips"
                    : "summary";
            return call("byd_trip_energy_ledger", obj("scope", scope), "行程与能耗账本");
        }
        if (containsAny(lower, "开启哨兵", "打开哨兵", "启动哨兵", "关闭哨兵", "关掉哨兵", "退出哨兵",
                "哨兵模式", "哨兵状态", "哨兵事件", "哨兵记录", "驻车守卫", "电瓶保护", "12v状态", "12v电压",
                "12v电瓶", "小电瓶", "sentry mode", "sentry status", "sentry events", "arm sentry", "disarm sentry",
                "turn on sentry", "turn off sentry", "parking guard")) {
            String action = containsAny(lower, "关闭哨兵", "关掉哨兵", "退出哨兵", "撤防", "disarm", "turn off sentry") ? "disarm"
                    : containsAny(lower, "开启哨兵", "打开哨兵", "启动哨兵", "布防", "arm sentry", "turn on sentry") ? "arm"
                    : containsAny(lower, "事件", "记录", "日志", "events") ? "events"
                    : "status";
            String label = "arm".equals(action) ? "开启驻车哨兵"
                    : "disarm".equals(action) ? "关闭驻车哨兵"
                    : "events".equals(action) ? "哨兵事件记录"
                    : "哨兵与12V状态";
            return call("byd_sentry_guardian", obj("action", action), label);
        }
        if (containsAny(lower, "推送车况", "发送车况", "车况推送", "推送遥测", "预览遥测", "遥测预览",
                "企业微信", "钉钉", "飞书", "home assistant", "homeassistant", "abrp",
                "push telemetry", "preview telemetry", "send telemetry")) {
            String target = containsAny(lower, "企业微信", "wecom") ? "wecom"
                    : containsAny(lower, "钉钉", "dingtalk") ? "dingtalk"
                    : containsAny(lower, "飞书", "feishu") ? "feishu"
                    : containsAny(lower, "home assistant", "homeassistant") ? "home_assistant"
                    : lower.contains("abrp") ? "abrp"
                    : "configured";
            String action = containsAny(lower, "预览", "preview", "查看", "看下", "看一下") ? "preview" : "push";
            JSONObject a = obj2("action", action, "target", target);
            return call("byd_telemetry_push", a, "preview".equals(action) ? "预览遥测报告" : "推送车况遥测");
        }
        if (containsAny(lower, "保养提醒", "保养", "首保", "机油", "换油")) {
            return call("dmi_maintenance_manager", obj("action", "status"), "保养提醒");
        }
        if (containsAny(lower, "保电建议", "保电顾问", "能耗建议", "混动建议", "续航建议", "用ev还是hev")) {
            return call("dmi_energy_advisor", new JSONObject(), "保电顾问");
        }
        if (containsAny(lower, "天气", "室外空气", "aqi", "外面空气")) {
            return call("china_weather_air", new JSONObject(), "天气与空气");
        }
        if (containsAny(lower, "pm2.5", "pm25", "绿净", "空气净化", "负离子", "空气质量")) {
            boolean explicitToggle = containsAny(lower, "打开", "开启", "启动", "关闭", "关掉", "关了");
            if (!explicitToggle && containsAny(lower, "pm2.5", "pm25", "空气质量", "多少", "怎么样", "如何", "查询", "状态")) {
                return call("byd_query_vehicle_status", obj("scope", "air"), "空气质量查询");
            }
            return call("byd_control_air_purifier", obj2("action", isOff ? "off" : "on", "anion", !isOff),
                    isOff ? "关闭绿净" : "打开绿净");
        }

        // 5. Steering wheel & seat comfort.
        if (containsAny(lower, "方向盘加热", "方向盘")) {
            int level = isOff ? 0 : parseLevel(lower, 1);
            JSONObject a = new JSONObject();
            put(a, "target", "steering");
            put(a, "feature", "heat");
            put(a, "level", level);
            return call("byd_control_seat_comfort", a, level == 0 ? "关闭方向盘加热" : "打开方向盘加热");
        }
        if (lower.contains("座椅") && (lower.contains("通风") || lower.contains("加热"))) {
            String target = lower.contains("副驾") ? "passenger"
                    : (lower.contains("前排") || lower.contains("两个") || lower.contains("全车")) ? "both"
                    : "driver";
            String feature = lower.contains("通风") ? "vent" : "heat";
            int level = isOff ? 0 : parseLevel(lower, 1);
            JSONObject a = new JSONObject();
            put(a, "target", target);
            put(a, "feature", feature);
            put(a, "level", level);
            return call("byd_control_seat_comfort", a, "座椅" + ("vent".equals(feature) ? "通风" : "加热"));
        }

        // 6. Windows / sunroof / sunshade.
        if (lower.contains("遮阳帘")) {
            String action = isOff ? "close" : "open";
            JSONObject a = obj("target", "sunshade");
            put(a, "action", action);
            int pct = parsePercent(lower);
            if (pct >= 0) put(a, "percent", pct);
            return call("byd_control_windows_sunroof", a, isOff ? "关闭遮阳帘" : "打开遮阳帘");
        }
        if (lower.contains("天窗")) {
            String action = containsAny(lower, "透气", "微开", "翘起", "一条缝") ? "ventilate" : (isOff ? "close" : "open");
            JSONObject a = obj("target", "sunroof");
            put(a, "action", action);
            int pct = parsePercent(lower);
            if (pct >= 0) put(a, "percent", pct);
            return call("byd_control_windows_sunroof", a, "控制天窗");
        }
        if (containsAny(lower, "车窗", "窗户") || lower.equals("透气") || lower.contains("开窗透气")) {
            String action = containsAny(lower, "透气", "微开", "留缝", "一条缝") ? "ventilate"
                    : (containsAny(lower, "关闭", "关掉", "关窗", "升起", "升窗", "全关") ? "close" : "open");
            return call("byd_control_windows_sunroof", obj2("target", "windows", "action", action), "控制车窗");
        }

        // 7. Air conditioning.
        if (containsAny(lower, "最大制冷", "强力制冷", "极速制冷")) {
            return call("byd_control_ac", obj("action", "max_cool"), "最大制冷");
        }
        if (containsAny(lower, "前除霜", "除雾", "前风挡除雾")) {
            return call("byd_control_ac", obj2("action", "defrost_front", "on", !isOff), isOff ? "关闭前除霜" : "打开前除霜");
        }
        if (containsAny(lower, "后除霜", "后窗除雾")) {
            return call("byd_control_ac", obj2("action", "defrost_rear", "on", !isOff), isOff ? "关闭后除霜" : "打开后除霜");
        }
        if (lower.contains("内循环")) {
            return call("byd_control_ac", obj2("action", "cycle", "cycle", "INTERNAL"), "空调内循环");
        }
        if (lower.contains("外循环")) {
            return call("byd_control_ac", obj2("action", "cycle", "cycle", "EXTERNAL"), "空调外循环");
        }
        if (lower.contains("空调") || TEMP_PAT.matcher(raw).find()) {
            Matcher tm = TEMP_PAT.matcher(raw);
            if (tm.find()) {
                int temp = Integer.parseInt(tm.group(1));
                JSONObject a = new JSONObject();
                put(a, "action", "set_temp");
                put(a, "temp_c", temp);
                put(a, "on", true);
                return call("byd_control_ac", a, "空调调至 " + temp + "°C");
            }
            Matcher wm = WIND_PAT.matcher(raw);
            if (wm.find()) {
                int lvl = Integer.parseInt(wm.group(1));
                JSONObject a = new JSONObject();
                put(a, "action", "set_wind");
                put(a, "wind_level", lvl);
                return call("byd_control_ac", a, "风量 " + lvl + " 档");
            }
            if (containsAny(lower, "调高", "升高", "高一点", "热一点")) {
                return call("byd_control_ac", obj("action", "temp_up"), "调高空调温度");
            }
            if (containsAny(lower, "调低", "降低", "低一点", "冷一点")) {
                return call("byd_control_ac", obj("action", "temp_down"), "调低空调温度");
            }
            if (isOff) {
                return call("byd_control_ac", obj("action", "off"), "关闭空调");
            }
            return call("byd_control_ac", obj("action", "on"), "打开空调");
        }

        // 8. Navigation.
        if (containsAny(lower, "退出导航", "结束导航", "停止导航", "取消导航")) {
            return call("china_navigate", obj("action", "exit"), "退出导航");
        }
        if (containsAny(lower, "回家")) {
            return call("china_navigate", obj("action", "home"), "导航回家");
        }
        if (containsAny(lower, "去公司", "回公司")) {
            return call("china_navigate", obj("action", "company"), "导航去公司");
        }
        if (containsAny(lower, "充电站", "快充", "充电桩")) {
            return call("china_navigate", obj("action", "charging"), "附近充电站");
        }
        Matcher nm = NAV_NEARBY.matcher(raw);
        if (nm.find()) {
            String kw = stripTail(nm.group(1));
            if (!kw.isEmpty()) {
                return call("china_navigate", obj2("action", "nearby", "keyword", kw), "搜索附近" + kw);
            }
        }
        Matcher nt = NAV_TO.matcher(raw);
        if (nt.find()) {
            String dest = stripTail(nt.group(1));
            if (!dest.isEmpty() && !dest.contains("哪")) {
                return call("china_navigate", obj2("action", "keyword", "destination", dest), "导航去" + dest);
            }
        }

        // 9. Driving features.
        if (lower.contains("动能回收")) {
            int fb = containsAny(lower, "较大", "强", "高", "2", "二") ? 2 : 1;
            return call("byd_control_driving_features", objInt("energy_feedback", fb),
                    fb == 2 ? "动能回收设为较大" : "动能回收设为标准");
        }
        if (lower.contains("保电目标") || (lower.contains("soc") && lower.contains("目标"))) {
            Matcher sm = SOC_PAT.matcher(raw);
            if (sm.find()) {
                int target = Math.max(20, Math.min(70, Integer.parseInt(sm.group(1))));
                return call("byd_control_driving_features", objInt("soc_target", target), "保电目标 " + target + "%");
            }
        }
        if (containsAny(lower, "纯电模式", "ev模式", "切换ev", "切到ev")) {
            return call("byd_control_driving_features", obj("drive_mode", "EV"), "切换纯电 EV 模式");
        }
        if (containsAny(lower, "混动模式", "hev模式", "切换hev", "切到hev")) {
            return call("byd_control_driving_features", obj("drive_mode", "HEV"), "切换混动 HEV 模式");
        }
        if (lower.contains("模拟声浪")) {
            JSONObject a = new JSONObject();
            put(a, "engine_voice_simulator", !isOff);
            return call("byd_control_driving_features", a, isOff ? "关闭模拟声浪" : "打开模拟声浪");
        }

        // 10. Media controls & music playback.
        if (containsAny(lower, "下一首", "下一曲", "切歌", "换一首", "换首歌", "跳过这首")) {
            return call("car_media_control", obj("action", "next"), "下一首");
        }
        if (containsAny(lower, "上一首", "上一曲", "重听上一首")) {
            return call("car_media_control", obj("action", "previous"), "上一首");
        }
        if (containsAny(lower, "暂停音乐", "暂停播放", "停止播放", "别放了") || lower.equals("暂停")) {
            return call("car_media_control", obj("action", "pause"), "暂停播放");
        }
        if (containsAny(lower, "继续播放", "恢复播放", "开始播放", "恢复音乐", "继续放歌")
                || lower.equals("播放") || lower.equals("播放音乐") || lower.equals("放音乐")
                || lower.equals("放歌") || lower.equals("听歌") || lower.equals("听音乐")
                || (lower.contains("恢复") && lower.contains("播放"))) {
            return call("car_media_control", obj("action", "play"), "继续播放");
        }
        if (containsAny(lower, "音量调大", "大声点", "声音大一点", "提高音量", "加音量")) {
            return call("car_media_control", obj("action", "volume_up"), "调大音量");
        }
        if (containsAny(lower, "音量调小", "小声点", "声音小一点", "降低音量", "减音量")) {
            return call("car_media_control", obj("action", "volume_down"), "调小音量");
        }
        if (lower.contains("取消静音")) {
            return call("car_media_control", obj("action", "unmute"), "取消静音");
        }
        if (lower.contains("静音")) {
            return call("car_media_control", obj("action", "mute"), "静音");
        }
        Matcher pas = PLAY_ARTIST_SONG.matcher(raw);
        if (pas.find()) {
            String artist = stripTail(pas.group(1));
            String song = stripTail(pas.group(2));
            if (!artist.isEmpty() && !song.isEmpty()) {
                JSONObject a = new JSONObject();
                put(a, "mode", "search");
                put(a, "artist", artist);
                put(a, "song", song);
                return call("china_play_music", a, "播放 " + artist + "《" + song + "》");
            }
        }
        Matcher pk = PLAY_KEYWORD.matcher(raw);
        if (pk.find()) {
            String kw = stripTail(pk.group(1));
            if (!kw.isEmpty()) {
                JSONObject a = new JSONObject();
                put(a, "mode", "search");
                put(a, "keyword", kw);
                return call("china_play_music", a, "播放 " + kw);
            }
        }

        // 11. Vehicle status queries.
        if (lower.contains("胎压") && containsAny(lower, "电量", "续航", "油量", "soc")) {
            return call("byd_query_vehicle_status", obj("scope", "all"), "查询胎压与电量");
        }
        if (lower.contains("胎压")) {
            return call("byd_query_vehicle_status", obj("scope", "tyre"), "查询胎压");
        }
        if (containsAny(lower, "电量", "续航", "油量", "soc", "还剩多少电")) {
            return call("byd_query_vehicle_status", obj("scope", "power"), "查询电量续航");
        }
        if (containsAny(lower, "车辆状态", "车况", "查询状态", "状态报告")) {
            return call("byd_query_vehicle_status", obj("scope", "all"), "查询车辆状态");
        }

        // 11.5 Split-screen & phone interconnect (before generic OPEN_APP).
        if (containsAny(lower, "开启分屏", "打开分屏", "导航音乐分屏", "分屏模式", "分屏",
                "split screen", "split_screen",
                "carplay", "android auto", "androidauto", "hicar", "carlife", "carlink",
                "diplay", "diauto", "投屏互联", "手机互联", "互联应用")) {
            if (containsAny(lower, "分屏", "split screen", "split_screen")) {
                return call("byd_split_interconnect", obj("action", "split_screen"), "开启导航音乐分屏");
            }
            if (containsAny(lower, "检测", "有哪些", "已安装", "支持什么", "互联应用", "detect")) {
                return call("byd_split_interconnect", obj("action", "detect"), "检测手机互联应用");
            }
            String proto = lower.contains("diplay") ? "diplay"
                    : lower.contains("diauto") ? "diauto"
                    : lower.contains("carplay") ? "carplay"
                    : containsAny(lower, "android auto", "androidauto") ? "androidauto"
                    : lower.contains("hicar") ? "hicar"
                    : lower.contains("carlife") ? "carlife"
                    : lower.contains("carlink") ? "carlink"
                    : "";
            JSONObject a = obj("action", "interconnect");
            if (!proto.isEmpty()) put(a, "protocol", proto);
            return call("byd_split_interconnect", a, proto.isEmpty() ? "投屏互联" : ("连接 " + proto));
        }

        // 11.6 Dynamic cockpit layout & whale persona / voice intents (before generic OPEN_APP).
        if (containsAny(lower, "驻车模式", "休憩模式", "驻车休憩", "看壁纸", "壁纸模式", "parked lounge")) {
            return call("cockpit_layout_compose", obj2("action", "preset", "preset_id", CockpitLayoutSpec.PRESET_PARKED_LOUNGE), "切换驻车休憩壁纸模式");
        }
        if (containsAny(lower, "驾驶态自适应", "自动切换布局", "智能适应布局", "auto adapt layout", "auto adapt")) {
            boolean disable = containsAny(lower, "关闭", "关掉", "禁用", "off", "disable");
            JSONObject a = obj("action", "auto_adapt");
            put(a, "enabled", !disable);
            return call("cockpit_layout_compose", a, disable ? "关闭驾驶态自适应布局" : "开启驾驶态自适应布局");
        }
        if (containsAny(lower, "深海壁纸", "鲸光壁纸", "动态壁纸")) {
            return call("cockpit_layout_compose", obj2("action", "set_wallpaper", "wallpaper_mode", "live_ocean"), "切换深海鲸光壁纸");
        }
        if (containsAny(lower, "星海壁纸", "星空壁纸")) {
            return call("cockpit_layout_compose", obj2("action", "set_wallpaper", "wallpaper_mode", "live_starlight"), "切换星海壁纸");
        }
        if (containsAny(lower, "雨夜壁纸", "霓虹壁纸")) {
            return call("cockpit_layout_compose", obj2("action", "set_wallpaper", "wallpaper_mode", "live_rain_neon"), "切换雨夜霓虹壁纸");
        }
        if (containsAny(lower, "晨曦壁纸", "流云壁纸")) {
            return call("cockpit_layout_compose", obj2("action", "set_wallpaper", "wallpaper_mode", "live_dawn"), "切换晨曦流云壁纸");
        }
        if (lower.contains("视频壁纸")) {
            return call("cockpit_layout_compose", obj2("action", "set_wallpaper", "wallpaper_mode", "video"), "切换视频壁纸");
        }
        if (lower.contains("极光壁纸")) {
            return call("cockpit_layout_compose", obj2("action", "set_wallpaper", "wallpaper_mode", "mirage:boreal"), "切换极光壁纸");
        }
        if (containsAny(lower, "放大地图", "导航优先", "地图布局", "nav focus")) {
            return call("cockpit_layout_compose", obj2("action", "preset", "preset_id", CockpitLayoutSpec.PRESET_NAV_FOCUS), "切换导航优先布局");
        }
        if (containsAny(lower, "恢复默认三栏", "恢复三栏", "默认三栏", "默认布局", "reset layout", "three column")) {
            return call("cockpit_layout_compose", obj("action", "reset"), "恢复默认三栏布局");
        }
        if (containsAny(lower, "极客三电", "三电布局", "ev geek")) {
            return call("cockpit_layout_compose", obj2("action", "preset", "preset_id", CockpitLayoutSpec.PRESET_EV_GEEK), "切换极客三电布局");
        }
        if (containsAny(lower, "伴驾布局", "大肥鱼伴驾", "pilot companion")) {
            return call("cockpit_layout_compose", obj2("action", "preset", "preset_id", CockpitLayoutSpec.PRESET_PILOT_COMPANION), "切换大肥鱼伴驾布局");
        }
        if (containsAny(lower, "音乐剧场", "歌词布局", "music theater")) {
            return call("cockpit_layout_compose", obj2("action", "preset", "preset_id", CockpitLayoutSpec.PRESET_MUSIC_THEATER), "切换音乐剧场布局");
        }
        if (containsAny(lower, "撤销布局", "undo layout")) {
            return call("cockpit_layout_compose", obj("action", "undo"), "撤销布局变更");
        }
        if (containsAny(lower, "当前布局", "布局预设", "list presets")) {
            return call("cockpit_layout_compose", obj("action", "get"), "查询当前布局");
        }

        // Wake-word customization
        if (raw.contains("恢复默认唤醒词")) {
            JSONObject a = obj2("action", "set_wake_word", "wake_word", DshGoWakeWordMatcher.DEFAULT_WAKE_WORD);
            return call("whale_persona_voice", a, "恢复默认唤醒词");
        }
        if (containsAny(lower, "关闭语音唤醒", "关掉语音唤醒", "禁用语音唤醒")) {
            JSONObject a = obj("action", "set_wake_word");
            put(a, "wake_enabled", false);
            return call("whale_persona_voice", a, "关闭语音唤醒");
        }
        if (containsAny(lower, "开启语音唤醒", "打开语音唤醒", "启用语音唤醒")) {
            JSONObject a = obj("action", "set_wake_word");
            put(a, "wake_enabled", true);
            return call("whale_persona_voice", a, "开启语音唤醒");
        }
        Matcher wwMatcher = Pattern.compile("(?:把唤醒词改成|修改唤醒词为|唤醒词改为|唤醒词改成)(.{2,18})").matcher(raw);
        if (wwMatcher.find()) {
            String nw = stripTail(wwMatcher.group(1));
            if (!nw.isEmpty()) {
                JSONObject a = obj2("action", "set_wake_word", "wake_word", nw);
                return call("whale_persona_voice", a, "修改唤醒词为 " + nw);
            }
        }

        if (containsAny(lower, "闭嘴", "别说了", "停止播报", "停止说话", "stop talking", "stop speaking")) {
            return call("whale_persona_voice", obj("action", "stop_speech"), "停止语音播报");
        }
        if (DshGoLocalReflex.matchesEndSession(raw)) {
            return call("whale_persona_voice", obj("action", "end_session"), "退下并结束语音通话");
        }
        if (containsAny(lower, "开启鲸鱼娘", "大肥鱼人设", "切换大肥鱼", "打开大肥鱼", "开启大肥鱼", "whale persona")) {
            JSONObject a = obj("action", "set_persona");
            put(a, "enabled", true);
            return call("whale_persona_voice", a, "开启鲸鱼娘人设");
        }
        if (containsAny(lower, "专业模式", "关闭人设", "关闭鲸鱼娘", "关闭大肥鱼")) {
            JSONObject a = obj("action", "set_persona");
            put(a, "enabled", false);
            return call("whale_persona_voice", a, "切换专业模式");
        }
        if (containsAny(lower, "你胖了", "大肥鱼")) {
            JSONObject a = obj2("action", "set_emotion", "emotion", "shy_tsundere");
            return call("whale_persona_voice", a, "逗弄大肥鱼");
        }

        // 11.7 XiaoDi cabin & system parity (byd_xiaodi_cabin_system).
        if (containsAny(lower, "呼叫小迪", "转交小迪", "打开小迪", "叫小迪", "唤醒小迪")) {
            return call("byd_xiaodi_cabin_system", obj("action", "handoff_xiaodi"), "转交原厂小迪");
        }
        if (lower.contains("氛围灯")) {
            JSONObject a = obj("action", "ambient_light");
            put(a, "on", !isOff);
            String col = parseAmbientColor(lower);
            if (!col.isEmpty()) put(a, "color", col);
            int pct = parsePercent(lower);
            if (pct >= 0) put(a, "brightness", pct);
            return call("byd_xiaodi_cabin_system", a, isOff ? "关闭氛围灯" : "控制氛围灯");
        }
        if (containsAny(lower, "阅读灯", "车内灯", "顶灯")) {
            JSONObject a = obj("action", "cabin_light");
            put(a, "on", !isOff);
            return call("byd_xiaodi_cabin_system", a, isOff ? "关闭车内灯" : "打开车内灯");
        }
        if (lower.contains("后备箱") || lower.contains("尾门")) {
            String act = containsAny(lower, "关闭", "关掉", "关上", "关") ? "trunk_close" : "trunk_open";
            return call("byd_xiaodi_cabin_system", obj("action", act), "trunk_close".equals(act) ? "关闭后备箱" : "打开后备箱");
        }
        if (lower.contains("后视镜")) {
            String act = containsAny(lower, "展开", "打开", "撑开") ? "mirror_unfold" : "mirror_fold";
            return call("byd_xiaodi_cabin_system", obj("action", act), "mirror_fold".equals(act) ? "折叠后视镜" : "展开后视镜");
        }
        if (containsAny(lower, "屏幕亮度", "调亮屏幕", "屏幕亮一点", "亮一点屏幕", "调暗屏幕", "屏幕暗一点")) {
            int pct = parsePercent(lower);
            JSONObject a = obj("action", "screen_brightness");
            if (pct >= 0) put(a, "brightness", pct);
            else put(a, "brightness", containsAny(lower, "暗", "低") ? 30 : 85);
            return call("byd_xiaodi_cabin_system", a, "调节屏幕亮度");
        }
        if (containsAny(lower, "旋转屏幕", "竖屏", "横屏", "翻转屏幕")) {
            String ori = lower.contains("竖屏") ? "portrait" : lower.contains("横屏") ? "landscape" : "toggle";
            return call("byd_xiaodi_cabin_system", obj2("action", "screen_rotate", "orientation", ori), "旋转屏幕");
        }
        if (containsAny(lower, "息屏", "关屏", "熄屏")) {
            return call("byd_xiaodi_cabin_system", obj("action", "screen_off"), "息屏");
        }
        if (containsAny(lower, "亮屏", "点亮屏幕")) {
            return call("byd_xiaodi_cabin_system", obj("action", "screen_on"), "亮屏");
        }
        if (containsAny(lower, "回到桌面", "返回桌面", "回桌面", "回首页")) {
            return call("byd_xiaodi_cabin_system", obj("action", "go_home"), "返回桌面");
        }
        if (containsAny(lower, "紧急录影", "锁定录像", "锁定视频", "记录仪锁")) {
            return call("byd_xiaodi_cabin_system", obj("action", "dashcam_lock"), "记录仪紧急锁存");
        }
        if (containsAny(lower, "记录仪抓拍", "抓拍", "拍张照", "拍照")) {
            return call("byd_xiaodi_cabin_system", obj("action", "dashcam_photo"), "行车记录仪抓拍");
        }
        if (containsAny(lower, "打开收音机", "收音机", "听广播", "调频")) {
            return call("byd_xiaodi_cabin_system", obj("action", "open_radio"), "打开收音机");
        }
        Matcher dialM = Pattern.compile("(?:打电话给|拨打电话给|拨打|致电)(.{1,20})").matcher(raw);
        if (dialM.find()) {
            String who = stripTail(dialM.group(1));
            if (!who.isEmpty()) {
                JSONObject a = obj("action", "dial_phone");
                if (who.matches("^[0-9+\\-\\s]{3,20}$")) put(a, "phone_number", who.replace(" ", ""));
                else put(a, "contact_name", who);
                return call("byd_xiaodi_cabin_system", a, "拨号 " + who);
            }
        }
        Matcher volM = Pattern.compile("音量(?:调到|设为|设置为|调至)\\s*(\\d{1,3})\\s*%?").matcher(raw);
        if (volM.find()) {
            int pct = Math.max(0, Math.min(100, Integer.parseInt(volM.group(1))));
            JSONObject a = obj("action", "set_volume");
            put(a, "volume_pct", pct);
            return call("byd_xiaodi_cabin_system", a, "音量设为 " + pct + "%");
        }

        // 12. App launching (after hardware commands so "打开空调/天窗/哨兵/CarPlay/大肥鱼/小迪/收音机" never triggers app launch).
        if (containsAny(lower, "360全景", "全景影像", "打开360")) {
            return call("car_launch_app", obj("app_name", "360全景"), "打开 360 全景");
        }
        Matcher appm = OPEN_APP.matcher(raw);
        if (appm.find()) {
            String app = stripTail(appm.group(1));
            if (!app.isEmpty()) {
                return call("car_launch_app", obj("app_name", app), "打开 " + app);
            }
        }

        return null;
    }

    private static String parseAmbientColor(String lower) {
        if (lower.contains("冰蓝")) return "ice_blue";
        if (lower.contains("红")) return "red";
        if (lower.contains("蓝")) return "blue";
        if (lower.contains("青")) return "cyan";
        if (lower.contains("紫")) return "purple";
        if (lower.contains("绿")) return "green";
        if (lower.contains("黄") || lower.contains("金")) return "amber";
        if (lower.contains("白")) return "white";
        return "";
    }

    public static String supportedCommandsHint() {
        return "离线模式支持高频车控指令：\n"
            + "• 空调：打开空调 / 关闭空调 / 空调22度 / 最大制冷 / 前除霜\n"
            + "• 座椅：主驾座椅通风 / 副驾座椅加热二档 / 打开方向盘加热\n"
            + "• 车窗：打开天窗 / 透气 / 关闭所有车窗 / 打开遮阳帘\n"
            + "• 门锁/后备箱/后视镜：锁车 / 解锁车门 / 打开后备箱（需停稳确认）/ 折叠后视镜（<=10km/h）\n"
            + "• 小迪车控平替：氛围灯蓝色80% / 打开阅读灯 / 屏幕亮度50% / 旋转屏幕 / 息屏 / 记录仪抓拍 / 打开收音机 / 拨打10086 / 呼叫小迪\n"
            + "• 绿净与查询：打开绿净 / 车内PM2.5 / 胎压多少 / 剩余电量 / 故障诊断\n"
            + "• 行程与能耗：最近行程 / 能耗趋势 / 充电记录 / 实际续航 / 驻车掉电\n"
            + "• 哨兵与遥测：开启哨兵 / 关闭哨兵 / 12V状态 / 预览遥测 / 推送车况到企业微信\n"
            + "• 互联与分屏：开启分屏 / 打开CarPlay / 打开HiCar / 打开CarLife / 投屏互联\n"
            + "• 布局与壁纸：驻车模式 / 驾驶态自适应 / 深海壁纸 / 星海壁纸 / 雨夜壁纸 / 极光壁纸 / 放大地图 / 极客三电 / 恢复三栏 / 撤销布局\n"
            + "• 唤醒与人设：把唤醒词改成小鲸鱼 / 恢复默认唤醒词 / 开启鲸鱼娘 / 专业模式 / 闭嘴\n"
            + "• 导航与媒体：导航回家 / 附近充电站 / 导航去深圳北站 / 播放周杰伦的晴天 / 下一首\n"
            + "• 场景宏：极速降温 / 冬季暖车 / 雾霾绿净 / 长途保电 / 露营小憩\n"
            + "• 应用：打开360全景 / 打开汽水音乐 / 打开高德 / 打开B站";
    }

    private static int parseLevel(String lower, int defaultLevel) {
        if (containsAny(lower, "二档", "2档", "高档", "最大", "强档", "二级")) return 2;
        if (containsAny(lower, "一档", "1档", "低档", "弱档", "一级")) return 1;
        return defaultLevel;
    }

    private static int parsePercent(String lower) {
        Matcher m = PCT_PAT.matcher(lower);
        if (m.find()) {
            try {
                return Math.max(0, Math.min(100, Integer.parseInt(m.group(1))));
            } catch (NumberFormatException ignored) { }
        }
        return -1;
    }

    private static String clean(String s) {
        String t = s.trim();
        t = t.replaceAll("[。！？!?，,；;]+$", "").trim();
        String[] prefixes = {
            "你好大肥鱼", "你好小鲸鱼", "你好小迪", "大肥鱼", "小鲸鱼",
            "帮我", "请帮我", "请", "麻烦你", "麻烦", "能不能", "可以", "我想", "我要", "小迪", "你好"
        };
        boolean stripped = true;
        while (stripped) {
            stripped = false;
            for (String p : prefixes) {
                if (t.startsWith(p) && t.length() > p.length()) {
                    t = t.substring(p.length()).replaceAll("^[，,：:、\\s]+", "").trim();
                    stripped = true;
                }
            }
        }
        return t;
    }

    private static String stripTail(String s) {
        if (s == null) return "";
        return s.trim().replaceAll("(吧|一下|啊|呀|哦|呢)$", "").trim();
    }

    private static boolean containsAny(String haystack, String... needles) {
        for (String n : needles) {
            if (haystack.contains(n)) return true;
        }
        return false;
    }

    private static IntentCall call(String tool, JSONObject args, String label) {
        return new IntentCall(tool, args, label);
    }

    private static JSONObject obj(String k, String v) {
        JSONObject o = new JSONObject();
        put(o, k, v);
        return o;
    }

    private static JSONObject objInt(String k, int v) {
        JSONObject o = new JSONObject();
        put(o, k, v);
        return o;
    }

    private static JSONObject obj2(String k1, String v1, String k2, Object v2) {
        JSONObject o = new JSONObject();
        put(o, k1, v1);
        put(o, k2, v2);
        return o;
    }

    private static void put(JSONObject o, String k, Object v) {
        try { o.put(k, v); } catch (JSONException ignored) { }
    }
}
