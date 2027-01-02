package com.stradaos.hanspace;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Registry of all 24 BYD Han DM-i, China ecosystem, and DSH-Go remote agent tools,
 * OpenAI/MCP JSON schemas, pluggable DshGoVehicleAdapter interface (with built-in DemoAdapter fallback),
 * and SafetyGate-enforced execution entrypoint.
 */
public final class DshGoVehicleTools {

    public interface DshGoVehicleAdapter {
        JSONObject queryVehicleStatus(String scope);
        float getVehicleSpeedKmh();
        JSONObject controlAc(JSONObject args);
        JSONObject controlSeatComfort(JSONObject args);
        JSONObject controlWindowsSunroof(JSONObject args);
        JSONObject controlAirPurifier(JSONObject args);
        JSONObject controlDrivingFeatures(JSONObject args);
        JSONObject controlDoorLock(String action);
        JSONObject chinaNavigate(JSONObject args);
        JSONObject chinaPlayMusic(JSONObject args);
        JSONObject mediaControl(JSONObject args);
        JSONObject launchApp(String appName);
        JSONObject diagnoseObd(JSONObject args);
        JSONObject energyAdvisor(JSONObject args);
        JSONObject maintenanceManager(JSONObject args);
        JSONObject weatherAndAir(JSONObject args);
        JSONObject runSceneMacro(String scene);
        JSONObject queryTripEnergyLedger(JSONObject args);
        JSONObject manageSentryGuardian(JSONObject args);
        JSONObject pushTelemetryReport(JSONObject args);
        JSONObject controlSplitInterconnect(JSONObject args);
        JSONObject composeCockpitLayout(JSONObject args);
        JSONObject controlWhalePersonaVoice(JSONObject args);
        JSONObject controlXiaoDiCabinSystem(JSONObject args);
        JSONObject delegateToDshGo(JSONObject args);
    }

    public static final String[] TOOL_NAMES = {
        "byd_query_vehicle_status",
        "byd_control_ac",
        "byd_control_seat_comfort",
        "byd_control_windows_sunroof",
        "byd_control_air_purifier",
        "byd_control_driving_features",
        "byd_control_door_lock",
        "china_navigate",
        "china_play_music",
        "car_media_control",
        "car_launch_app",
        "obd_diagnose_health",
        "dmi_energy_advisor",
        "dmi_maintenance_manager",
        "china_weather_air",
        "dshgo_scene_macro",
        "byd_trip_energy_ledger",
        "byd_sentry_guardian",
        "byd_telemetry_push",
        "byd_split_interconnect",
        "cockpit_layout_compose",
        "whale_persona_voice",
        "byd_xiaodi_cabin_system",
        "dshgo_remote_agent"
    };

    private static final DemoAdapter DEFAULT_DEMO = new DemoAdapter();
    private static DshGoVehicleAdapter activeAdapter = DEFAULT_DEMO;

    private DshGoVehicleTools() { }

    public static synchronized void setAdapter(DshGoVehicleAdapter adapter) {
        activeAdapter = adapter != null ? adapter : DEFAULT_DEMO;
    }

    public static synchronized DshGoVehicleAdapter getAdapter() {
        return activeAdapter;
    }

    public static DemoAdapter getDemoAdapter() {
        return DEFAULT_DEMO;
    }

    /** Executes a registered tool through DshGoSafetyGate before invoking the active adapter. */
    public static JSONObject execute(String toolName, JSONObject args, DshGoSafetyGate gate,
                                     DshGoSafetyGate.ApprovalHandler approval) {
        String name = toolName != null ? toolName.trim() : "";
        JSONObject inArgs = args != null ? args : new JSONObject();
        DshGoSafetyGate effGate = gate != null ? gate : new DshGoSafetyGate();
        DshGoVehicleAdapter adapter = getAdapter();

        float speedKmh;
        try {
            speedKmh = adapter.getVehicleSpeedKmh();
        } catch (Throwable t) {
            speedKmh = Float.NaN;
        }

        DshGoSafetyGate.Decision decision = effGate.evaluate(name, inArgs, speedKmh, approval);
        if (!decision.allowed) {
            JSONObject blocked = new JSONObject();
            put(blocked, "ok", false);
            put(blocked, "tool", name);
            put(blocked, "blocked", true);
            put(blocked, "risk", decision.risk.name());
            put(blocked, "message", decision.reason);
            put(blocked, "safety_note", decision.reason);
            put(blocked, "data", new JSONObject());
            return blocked;
        }

        JSONObject effArgs = decision.effectiveArgs;
        JSONObject raw;
        try {
            raw = dispatch(adapter, name, effArgs);
        } catch (Throwable t) {
            JSONObject err = new JSONObject();
            put(err, "ok", false);
            put(err, "tool", name);
            put(err, "message", "执行失败：" + DshGoProviders.scrubSecrets(String.valueOf(t.getMessage())));
            put(err, "data", new JSONObject());
            return err;
        }

        if (raw == null) raw = new JSONObject();
        boolean ok = raw.has("ok") ? raw.optBoolean("ok", true) : true;
        String msg = optStr(raw, "message");
        if (msg.isEmpty()) msg = ok ? ("已执行 " + name) : ("执行未完成：" + name);
        if (decision.modified && decision.reason.length() > 0) {
            msg = msg + "（" + decision.reason + "）";
        }

        JSONObject out = new JSONObject();
        put(out, "ok", ok);
        put(out, "tool", name);
        put(out, "risk", decision.risk.name());
        put(out, "message", DshGoProviders.scrubSecrets(msg));
        if (decision.modified) {
            put(out, "modified", true);
            put(out, "safety_note", decision.reason);
        }
        put(out, "data", raw);
        return out;
    }

    private static JSONObject dispatch(DshGoVehicleAdapter adapter, String name, JSONObject args) {
        if ("byd_query_vehicle_status".equals(name)) {
            return adapter.queryVehicleStatus(args.optString("scope", "all"));
        } else if ("byd_control_ac".equals(name)) {
            return adapter.controlAc(args);
        } else if ("byd_control_seat_comfort".equals(name)) {
            return adapter.controlSeatComfort(args);
        } else if ("byd_control_windows_sunroof".equals(name)) {
            return adapter.controlWindowsSunroof(args);
        } else if ("byd_control_air_purifier".equals(name)) {
            return adapter.controlAirPurifier(args);
        } else if ("byd_control_driving_features".equals(name)) {
            return adapter.controlDrivingFeatures(args);
        } else if ("byd_control_door_lock".equals(name)) {
            return adapter.controlDoorLock(args.optString("action", "lock"));
        } else if ("china_navigate".equals(name)) {
            return adapter.chinaNavigate(args);
        } else if ("china_play_music".equals(name)) {
            return adapter.chinaPlayMusic(args);
        } else if ("car_media_control".equals(name)) {
            return adapter.mediaControl(args);
        } else if ("car_launch_app".equals(name)) {
            return adapter.launchApp(args.optString("app_name", args.optString("app", "")));
        } else if ("obd_diagnose_health".equals(name)) {
            return adapter.diagnoseObd(args);
        } else if ("obd_clear_dtc".equals(name)) {
            JSONObject clearArgs = new JSONObject();
            put(clearArgs, "action", "clear_dtc");
            return adapter.diagnoseObd(clearArgs);
        } else if ("dmi_energy_advisor".equals(name)) {
            return adapter.energyAdvisor(args);
        } else if ("dmi_maintenance_manager".equals(name)) {
            return adapter.maintenanceManager(args);
        } else if ("china_weather_air".equals(name)) {
            return adapter.weatherAndAir(args);
        } else if ("dshgo_scene_macro".equals(name)) {
            return adapter.runSceneMacro(args.optString("scene", ""));
        } else if ("byd_trip_energy_ledger".equals(name)) {
            return adapter.queryTripEnergyLedger(args);
        } else if ("byd_sentry_guardian".equals(name)) {
            return adapter.manageSentryGuardian(args);
        } else if ("byd_telemetry_push".equals(name)) {
            return adapter.pushTelemetryReport(stripRawUrls(args));
        } else if ("byd_split_interconnect".equals(name)) {
            return adapter.controlSplitInterconnect(args);
        } else if ("cockpit_layout_compose".equals(name)) {
            return adapter.composeCockpitLayout(args);
        } else if ("whale_persona_voice".equals(name)) {
            return adapter.controlWhalePersonaVoice(args);
        } else if ("byd_xiaodi_cabin_system".equals(name)) {
            return adapter.controlXiaoDiCabinSystem(args);
        } else if ("dshgo_remote_agent".equals(name)) {
            return adapter.delegateToDshGo(args);
        }
        JSONObject unknown = new JSONObject();
        put(unknown, "ok", false);
        put(unknown, "message", "未知工具：" + name);
        return unknown;
    }

    private static JSONObject stripRawUrls(JSONObject args) {
        JSONObject clean = new JSONObject();
        if (args == null) return clean;
        if (args.has("action")) put(clean, "action", args.optString("action", "preview"));
        if (args.has("target")) put(clean, "target", args.optString("target", "configured"));
        if (args.has("note")) put(clean, "note", args.optString("note", ""));
        return clean;
    }

    /** OpenAI function-calling schema array for all 23 tools. */
    public static JSONArray toolSchemas() {
        JSONArray arr = new JSONArray();
        JSONArray defs = buildToolDefs();
        for (int i = 0; i < defs.length(); i++) {
            JSONObject d = defs.optJSONObject(i);
            if (d == null) continue;
            JSONObject fn = new JSONObject();
            put(fn, "name", d.optString("name"));
            put(fn, "description", d.optString("description"));
            put(fn, "parameters", d.optJSONObject("inputSchema"));
            JSONObject wrap = new JSONObject();
            put(wrap, "type", "function");
            put(wrap, "function", fn);
            arr.put(wrap);
        }
        return arr;
    }

    /** MCP tools/list schema array for all 23 tools. */
    public static JSONArray mcpToolSchemas() {
        return buildToolDefs();
    }

    private static JSONArray buildToolDefs() {
        JSONArray arr = new JSONArray();

        arr.put(def("byd_query_vehicle_status",
                "查询 2022 比亚迪汉 DM-i 车辆状态（电量、纯电/燃油续航、胎压、空调、门窗、空气PM2.5、车速挡位）。",
                schema(new String[0],
                        "scope", propEnum("string", "查询范围", new String[]{"all", "summary", "power", "tyre", "ac", "air", "doors"}))));

        arr.put(def("byd_control_ac",
                "控制双区自动空调（开关、17-32°C调温、风量1-7、内外循环、前后除霜、最大制冷）。",
                schema(new String[]{"action"},
                        "action", propEnum("string", "动作", new String[]{"on", "off", "set_temp", "temp_up", "temp_down", "set_wind", "cycle", "defrost_front", "defrost_rear", "max_cool"}),
                        "temp_c", prop("number", "目标温度（17-32°C）"),
                        "zone", propEnum("string", "温区", new String[]{"both", "driver", "passenger"}),
                        "wind_level", prop("integer", "风量档位（1-7）"),
                        "cycle", propEnum("string", "循环模式", new String[]{"INTERNAL", "EXTERNAL", "AUTO"}),
                        "on", prop("boolean", "除霜或空调开关状态"))));

        arr.put(def("byd_control_seat_comfort",
                "控制前排主/副驾座椅通风与加热（0关/1低/2高）及方向盘加热。",
                schema(new String[]{"target", "feature", "level"},
                        "target", propEnum("string", "目标位置", new String[]{"driver", "passenger", "both", "steering"}),
                        "feature", propEnum("string", "功能", new String[]{"vent", "heat"}),
                        "level", prop("integer", "档位：0=关闭，1=低档，2=高档"))));

        arr.put(def("byd_control_windows_sunroof",
                "控制四门车窗、全景天窗和遮阳帘（车速>60km/h时完全开启自动降级为透气微开）。",
                schema(new String[]{"target", "action"},
                        "target", propEnum("string", "部位", new String[]{"windows", "sunroof", "sunshade"}),
                        "action", propEnum("string", "动作", new String[]{"open", "open_full", "close", "ventilate"}),
                        "percent", prop("integer", "开启百分比 0-100"))));

        arr.put(def("byd_control_air_purifier",
                "控制 BYD 绿净系统（PM2.5净化与负离子）。",
                schema(new String[]{"action"},
                        "action", propEnum("string", "动作", new String[]{"on", "off", "auto"}),
                        "anion", prop("boolean", "负离子开关"))));

        arr.put(def("byd_control_driving_features",
                "设置 DM-i 驾驶参数：EV/HEV 模式、SOC 保电目标、动能回收档位（1标准/2较大）、模拟声浪、日行灯。",
                schema(new String[0],
                        "drive_mode", propEnum("string", "驱动模式", new String[]{"EV", "HEV"}),
                        "soc_target", prop("integer", "SOC 保电目标（20-70%）"),
                        "energy_feedback", prop("integer", "动能回收：1=标准，2=较大"),
                        "engine_voice_simulator", prop("boolean", "低速提示/模拟声浪"),
                        "drl", prop("boolean", "日间行车灯"))));

        arr.put(def("byd_control_door_lock",
                "【高风险】锁定或解锁全车门锁。仅允许停稳（<=1km/h）并经驾驶员二次确认后执行。",
                schema(new String[]{"action"},
                        "action", propEnum("string", "门锁动作", new String[]{"lock", "unlock"}))));

        arr.put(def("china_navigate",
                "中国车机导航控制（高德/BYD地图）：回家、去公司、附近充电站、关键词导航、周边搜索、退出导航。",
                schema(new String[]{"action"},
                        "action", propEnum("string", "导航动作", new String[]{"home", "company", "charging", "keyword", "nearby", "exit"}),
                        "destination", prop("string", "目的地名称"),
                        "keyword", prop("string", "周边搜索关键词"))));

        arr.put(def("china_play_music",
                "在汽水音乐等国内车机播放器中点歌或播放歌单。",
                schema(new String[0],
                        "mode", propEnum("string", "播放模式", new String[]{"search", "playlist"}),
                        "artist", prop("string", "歌手"),
                        "song", prop("string", "歌曲名"),
                        "keyword", prop("string", "搜索关键词"),
                        "playlist", prop("string", "歌单名称"))));

        arr.put(def("car_media_control",
                "车机媒体与音量控制（播放/暂停/上/下一首/音量增减/设置百分比/静音）。",
                schema(new String[]{"action"},
                        "action", propEnum("string", "媒体动作", new String[]{"play", "pause", "toggle", "next", "previous", "volume_up", "volume_down", "set_volume", "mute", "unmute"}),
                        "volume_pct", prop("integer", "目标音量 0-100"),
                        "step", prop("integer", "音量调整步进"))));

        arr.put(def("car_launch_app",
                "按中文别名打开车机应用（如 360全景、汽水音乐、高德、B站、车辆设置等）。",
                schema(new String[]{"app_name"},
                        "app_name", prop("string", "应用名称或别名"))));

        arr.put(def("obd_diagnose_health",
                "OBD 健康诊断：读取故障码（安全只读）或清除故障码（clear_dtc，高风险需停稳+确认）。",
                schema(new String[0],
                        "action", propEnum("string", "诊断动作", new String[]{"read", "clear_dtc"}))));

        arr.put(def("dmi_energy_advisor",
                "根据汉 DM-i 车型（121KM/242KM）、电量、室外温度与计划里程给出 EV/HEV 与保电建议。",
                schema(new String[0],
                        "planned_km", prop("number", "计划行驶里程（km）"),
                        "highway", prop("boolean", "是否以高速路段为主"))));

        arr.put(def("dmi_maintenance_manager",
                "查看或管理 DM-i 双里程保养提醒（首保、HEV机油、滤芯、制动液/EHS油、月度LFP满电校准）。",
                schema(new String[0],
                        "action", propEnum("string", "操作", new String[]{"status", "install_templates"}))));

        arr.put(def("china_weather_air",
                "查询室外天气与国标 GB 3095-2012 AQI/PM2.5，并给出车内通风/绿净建议。",
                schema(new String[0],
                        "city", prop("string", "可选城市名"))));

        arr.put(def("dshgo_scene_macro",
                "执行一键座舱场景宏（极速降温、冬季暖车、雾霾绿净、长途保电、露营小憩、一键通勤）。",
                schema(new String[]{"scene"},
                        "scene", propEnum("string", "场景标识", new String[]{"cool_down", "warm_up", "purify_air", "highway_save", "camp_rest", "commute"}))));

        arr.put(def("byd_trip_energy_ledger",
                "查询 2022 汉 DM-i 行程账本、充电记录、驻车掉电（vampire drain）、7日能耗趋势及基于真实电耗的预估纯电续航。",
                schema(new String[0],
                        "scope", propEnum("string", "查询范围", new String[]{"summary", "trips", "charges", "drains", "daily", "range"}))));

        arr.put(def("byd_sentry_guardian",
                "管理本地驻车守卫/哨兵与 12V 电瓶保护（NORMAL / <12.2V告警 / <11.8V自动断电撤防）。",
                schema(new String[0],
                        "action", propEnum("string", "守卫操作", new String[]{"status", "events", "arm", "disarm"}))));

        arr.put(def("byd_telemetry_push",
                "预览或向本机已配置的安全 Webhook 通道推送车况遥测（禁止传入原始 URL，仅允许使用已配置的目标通道）。",
                schema(new String[]{"action"},
                        "action", propEnum("string", "遥测动作", new String[]{"preview", "push"}),
                        "target", propEnum("string", "推送目标通道", new String[]{"configured", "wecom", "dingtalk", "feishu", "home_assistant", "abrp"}),
                        "note", prop("string", "可选备注说明"))));

        arr.put(def("byd_split_interconnect",
                "检测已安装的手机互联/投屏应用（DiPlay/DiAuto/HiCar/CarLife/Carlink 等）、发起互联或编排分屏（车速>30km/h时禁止分屏重排）。",
                schema(new String[]{"action"},
                        "action", propEnum("string", "互联或分屏动作", new String[]{"detect", "interconnect", "split_screen"}),
                        "protocol", propEnum("string", "互联协议", new String[]{"diplay", "diauto", "carplay", "androidauto", "hicar", "carlife", "carlink"}),
                        "primary_pkg", prop("string", "分屏主应用包名（默认导航）"),
                        "secondary_pkg", prop("string", "分屏副应用包名（默认音乐）"))));

        arr.put(def("cockpit_layout_compose",
                "查询或动态编排 HanSpace 2.1 座舱布局（6 种预设含 parked_lounge、驾驶态自适应、壁纸模式切换、补丁微调、5步撤销、恢复默认三栏）。custom compose 仅限 <=40km/h。",
                schema(new String[]{"action"},
                        "action", propEnum("string", "布局操作", new String[]{"get", "list_presets", "preset", "compose", "undo", "reset", "auto_adapt", "set_wallpaper"}),
                        "preset_id", propEnum("string", "预设标识", CockpitLayoutSpec.PRESET_IDS),
                        "enabled", prop("boolean", "是否开启驾驶态自适应布局（auto_adapt）"),
                        "wallpaper_mode", prop("string", "壁纸模式（live_ocean/live_starlight/live_rain_neon/live_dawn/video/mirage:<id>）"),
                        "patch", prop("object", "布局补丁（left_weight/center_weight/right_weight/left_widget/center_widget/right_widget/accent/glass_alpha/corner_radius_dp/wallpaper_mode/floating_cards/custom_card/layout）"),
                        "layout", prop("object", "完整布局 JSON（可选）"))));

        arr.put(def("whale_persona_voice",
                "控制 DeepSeek 鲸鱼娘（大肥鱼）人设开关、表情情绪、语音模式、自定义唤醒词（默认「你好大肥鱼」）、立即停止播报、挂断/退下、查询 DeepSeek/阶跃星辰 API 账户余额（check_balance），以及管理长期记忆（memory_save/memory_list/memory_forget）。",
                schema(new String[]{"action"},
                        "action", propEnum("string", "人设/语音/唤醒/余额/记忆操作", new String[]{
                            "status", "set_persona", "set_emotion", "voice_mode",
                            "stop_speech", "end_session", "set_wake_word", "get_wake_config",
                            "check_balance", "memory_save", "memory_list", "memory_forget"
                        }),
                        "enabled", prop("boolean", "是否启用鲸鱼娘人设（false=专业模式）"),
                        "emotion", propEnum("string", "表情情绪", new String[]{"neutral", "smile", "happy", "shy_tsundere", "thinking_up", "surprised", "sleepy", "alert"}),
                        "voice_mode", propEnum("string", "语音模式（auto=实时优先自动降级本地/realtime_ws/hybrid）", new String[]{DshGoProviders.VOICE_MODE_AUTO, DshGoProviders.VOICE_MODE_REALTIME_WS, DshGoProviders.VOICE_MODE_HYBRID}),
                        "wake_word", prop("string", "自定义唤醒词（逗号分隔，每个 2-16 字）"),
                        "wake_enabled", prop("boolean", "是否启用语音唤醒待命"),
                        "continuous_dialog_sec", prop("integer", "连续对话窗口时长（0-120秒）"),
                        "nowake_quick", prop("boolean", "是否允许免唤醒安全高频指令"),
                        "force_refresh", prop("boolean", "check_balance 是否强制联网刷新余额（默认 true）"),
                        "memory_text", prop("string", "要记住的车主偏好/常去地点/事实（memory_save）"),
                        "memory_type", propEnum("string", "记忆类别", new String[]{"user", "preference", "place", "fact"}),
                        "memory_query", prop("string", "要遗忘的记忆关键词（memory_forget）"))));

        arr.put(def("byd_xiaodi_cabin_system",
                "比亚迪原厂小迪车控与系统平替：氛围灯、阅读灯、电动后备箱（高风险停稳确认）、外后视镜折叠（<=10km/h）、屏幕亮度/旋转/息屏/亮屏、记录仪抓拍锁定、收音机、拨号（仅跳转拨号盘）、精确音量、返回桌面、转交原厂小迪。",
                schema(new String[]{"action"},
                        "action", propEnum("string", "小迪车控动作", new String[]{
                            "ambient_light", "cabin_light", "trunk_open", "trunk_close",
                            "mirror_fold", "mirror_unfold", "screen_brightness", "screen_rotate",
                            "screen_off", "screen_on", "dashcam_photo", "dashcam_lock",
                            "open_radio", "dial_phone", "set_volume", "go_home", "handoff_xiaodi"
                        }),
                        "on", prop("boolean", "灯具等开关状态"),
                        "brightness", prop("integer", "亮度百分比 0-100"),
                        "color", prop("string", "氛围灯颜色"),
                        "orientation", propEnum("string", "屏幕方向", new String[]{"landscape", "portrait", "toggle"}),
                        "volume_pct", prop("integer", "精确音量 0-100"),
                        "phone_number", prop("string", "拨号号码"),
                        "contact_name", prop("string", "联系人名称"))));

        arr.put(def("dshgo_remote_agent",
                "将复杂任务（联网深度检索、文档/日程/智能家居/外部脚本、多步工具编排）委托给用户自建的远程 DSH-Go Agent 主机执行，并自动附带当前比亚迪汉 DM-i 车况与本地车控 MCP 桥接地址。",
                schema(new String[]{"task"},
                        "task", prop("string", "要交由远程 DSH-Go 执行的完整任务指令"),
                        "include_vehicle_context", prop("boolean", "是否附带实时车况摘要（默认 true）"))));

        return arr;
    }

    private static JSONObject def(String name, String desc, JSONObject inputSchema) {
        JSONObject o = new JSONObject();
        put(o, "name", name);
        put(o, "description", desc);
        put(o, "inputSchema", inputSchema);
        return o;
    }

    private static JSONObject schema(String[] required, Object... kv) {
        JSONObject s = new JSONObject();
        JSONObject props = new JSONObject();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            put(props, String.valueOf(kv[i]), kv[i + 1]);
        }
        put(s, "type", "object");
        put(s, "properties", props);
        if (required != null && required.length > 0) {
            JSONArray req = new JSONArray();
            for (String r : required) req.put(r);
            put(s, "required", req);
        }
        return s;
    }

    private static JSONObject prop(String type, String desc) {
        JSONObject p = new JSONObject();
        put(p, "type", type);
        put(p, "description", desc);
        return p;
    }

    private static JSONObject propEnum(String type, String desc, String[] values) {
        JSONObject p = prop(type, desc);
        JSONArray en = new JSONArray();
        for (String v : values) en.put(v);
        put(p, "enum", en);
        return p;
    }

    static void put(JSONObject o, String k, Object v) {
        try { o.put(k, v); } catch (JSONException ignored) { }
    }

    private static String optStr(JSONObject o, String k) {
        if (o == null || !o.has(k) || o.isNull(k)) return "";
        return o.optString(k, "");
    }

    /**
     * Built-in realistic 2022 BYD Han DM-i (121KM / 242KM) in-memory simulator adapter.
     * Used standalone on emulators, JVM tests, and before Wave 2 binds real BydHal.
     */
    public static final class DemoAdapter implements DshGoVehicleAdapter {
        private String trim = "121";
        private int socPct = 78;
        private int targetSocPct = 25;
        private int fuelPct = 82;
        private double odoKm = 26840.0;
        private double hevKm = 11230.0;
        private String driveMode = "EV";
        private String gear = "P";
        private float speedKmh = 0.0f;
        private float voltage12v = 13.2f;
        private int energyFeedback = 1; // 1=标准, 2=较大
        private boolean engineVoiceSimulator = false;
        private boolean drlOn = true;

        private boolean acOn = false;
        private int driverTempC = 22;
        private int passengerTempC = 22;
        private int windLevel = 3;
        private String cycleMode = "AUTO";
        private boolean defrostFront = false;
        private boolean defrostRear = false;

        private int driverSeatVent = 0;
        private int driverSeatHeat = 0;
        private int passengerSeatVent = 0;
        private int passengerSeatHeat = 0;
        private boolean steeringHeat = false;

        private String windowsState = "closed";
        private int sunroofPct = 0;
        private int sunshadePct = 35;
        private boolean doorsLocked = true;

        private boolean purifierOn = false;
        private boolean anionOn = false;
        private int cabinPm25 = 14;
        private int outdoorPm25 = 46;
        private int outdoorTempC = 26;
        private final int[] tyreKpa = {250, 248, 251, 249};

        private String activeNav = "";
        private String playingMedia = "";
        private int volumePct = 42;
        private boolean muted = false;
        private String lastScene = "";
        private final List<String> dtcs = new ArrayList<String>();
        private boolean sentryArmed = false;
        private boolean sentryAutoCutoff = false;
        private final List<JSONObject> sentryEvents = new ArrayList<JSONObject>();
        private boolean whalePersonaEnabled = true;
        private String whaleEmotion = "neutral";
        private String voiceMode = DshGoProviders.VOICE_MODE_HYBRID;
        private String wakeWord = DshGoWakeWordMatcher.DEFAULT_WAKE_WORD;
        private boolean wakeEnabled = true;
        private int continuousDialogSec = DshGoWakeWordMatcher.DEFAULT_CONTINUOUS_SEC;
        private boolean noWakeQuick = true;
        private boolean autoDriveLayout = true;
        private String wallpaperMode = "live_ocean";
        private boolean ambientLightOn = true;
        private int ambientLightBrightness = 65;
        private String ambientLightColor = "ice_blue";
        private boolean cabinLightOn = false;
        private boolean trunkOpen = false;
        private boolean mirrorsFolded = false;
        private int screenBrightnessPct = 75;
        private String screenOrientation = "landscape";
        private boolean screenOn = true;

        public synchronized void reset() {
            trim = "121";
            socPct = 78;
            targetSocPct = 25;
            fuelPct = 82;
            odoKm = 26840.0;
            hevKm = 11230.0;
            driveMode = "EV";
            gear = "P";
            speedKmh = 0.0f;
            voltage12v = 13.2f;
            energyFeedback = 1;
            engineVoiceSimulator = false;
            drlOn = true;
            acOn = false;
            driverTempC = 22;
            passengerTempC = 22;
            windLevel = 3;
            cycleMode = "AUTO";
            defrostFront = false;
            defrostRear = false;
            driverSeatVent = 0;
            driverSeatHeat = 0;
            passengerSeatVent = 0;
            passengerSeatHeat = 0;
            steeringHeat = false;
            windowsState = "closed";
            sunroofPct = 0;
            sunshadePct = 35;
            doorsLocked = true;
            purifierOn = false;
            anionOn = false;
            cabinPm25 = 14;
            outdoorPm25 = 46;
            outdoorTempC = 26;
            tyreKpa[0] = 250;
            tyreKpa[1] = 248;
            tyreKpa[2] = 251;
            tyreKpa[3] = 249;
            activeNav = "";
            playingMedia = "";
            volumePct = 42;
            muted = false;
            lastScene = "";
            dtcs.clear();
            sentryArmed = false;
            sentryAutoCutoff = false;
            sentryEvents.clear();
            whalePersonaEnabled = true;
            whaleEmotion = "neutral";
            voiceMode = DshGoProviders.VOICE_MODE_HYBRID;
            wakeWord = DshGoWakeWordMatcher.DEFAULT_WAKE_WORD;
            wakeEnabled = true;
            continuousDialogSec = DshGoWakeWordMatcher.DEFAULT_CONTINUOUS_SEC;
            noWakeQuick = true;
            autoDriveLayout = true;
            wallpaperMode = "live_ocean";
            ambientLightOn = true;
            ambientLightBrightness = 65;
            ambientLightColor = "ice_blue";
            cabinLightOn = false;
            trunkOpen = false;
            mirrorsFolded = false;
            screenBrightnessPct = 75;
            screenOrientation = "landscape";
            screenOn = true;
        }

        public synchronized void setTrim(String newTrim) {
            trim = "242".equals(newTrim) ? "242" : "121";
        }

        public synchronized void setSpeedKmh(float speed) {
            this.speedKmh = Math.max(0.0f, speed);
            this.gear = this.speedKmh > 0.5f ? "D" : "P";
        }

        public synchronized void setSocPct(int soc) {
            this.socPct = Math.max(0, Math.min(100, soc));
        }

        public synchronized void setVoltage12v(float volts) {
            this.voltage12v = Math.max(0.0f, volts);
        }

        public synchronized void addDemoDtc(String code) {
            if (code != null && code.trim().length() > 0 && !dtcs.contains(code.trim())) {
                dtcs.add(code.trim());
            }
        }

        private int evRangeKm() {
            int fullNedc = "242".equals(trim) ? 242 : 121;
            return Math.round(fullNedc * (socPct / 100.0f));
        }

        private int fuelRangeKm() {
            return Math.round(980 * (fuelPct / 100.0f));
        }

        @Override
        public synchronized JSONObject queryVehicleStatus(String scope) {
            String sc = scope != null ? scope.trim().toLowerCase(Locale.US) : "all";
            JSONObject o = new JSONObject();
            int evKm = evRangeKm();
            int fuelKm = fuelRangeKm();
            put(o, "trim", trim);
            put(o, "model", "2022 比亚迪汉 DM-i " + trim + "KM");
            put(o, "battery_kwh", "242".equals(trim) ? 37.5 : 18.3);
            put(o, "soc_pct", socPct);
            put(o, "target_soc_pct", targetSocPct);
            put(o, "ev_range_km", evKm);
            put(o, "fuel_range_km", fuelKm);
            put(o, "total_range_km", evKm + fuelKm);
            put(o, "fuel_pct", fuelPct);
            put(o, "odo_km", odoKm);
            put(o, "hev_km", hevKm);
            put(o, "drive_mode", driveMode);
            put(o, "gear", gear);
            put(o, "speed_kmh", speedKmh);
            put(o, "voltage_12v", voltage12v);
            put(o, "energy_feedback", energyFeedback);
            put(o, "doors_locked", doorsLocked);
            put(o, "windows_state", windowsState);
            put(o, "sunroof_pct", sunroofPct);
            put(o, "sunshade_pct", sunshadePct);
            put(o, "ac_on", acOn);
            put(o, "driver_temp_c", driverTempC);
            put(o, "passenger_temp_c", passengerTempC);
            put(o, "wind_level", windLevel);
            put(o, "cycle_mode", cycleMode);
            put(o, "purifier_on", purifierOn);
            put(o, "anion_on", anionOn);
            put(o, "cabin_pm25", cabinPm25);
            put(o, "outdoor_pm25", outdoorPm25);
            put(o, "outdoor_temp_c", outdoorTempC);
            JSONObject tyres = new JSONObject();
            put(tyres, "fl_kpa", tyreKpa[0]);
            put(tyres, "fr_kpa", tyreKpa[1]);
            put(tyres, "rl_kpa", tyreKpa[2]);
            put(tyres, "rr_kpa", tyreKpa[3]);
            put(tyres, "target_kpa", 250);
            put(o, "tyres", tyres);
            put(o, "active_nav", activeNav);
            put(o, "playing_media", playingMedia);
            put(o, "volume_pct", volumePct);
            put(o, "last_scene", lastScene);

            String msg;
            if ("tyre".equals(sc)) {
                msg = String.format(Locale.US, "四轮胎压：左前 %d / 右前 %d / 左后 %d / 右后 %d kPa（标准 250 kPa，正常）。",
                        tyreKpa[0], tyreKpa[1], tyreKpa[2], tyreKpa[3]);
            } else if ("power".equals(sc)) {
                msg = String.format(Locale.US, "当前电量 %d%%（%s 模式，保电目标 %d%%），纯电续航 %d km，燃油续航 %d km，总续航 %d km。",
                        socPct, driveMode, targetSocPct, evKm, fuelKm, evKm + fuelKm);
            } else if ("air".equals(sc)) {
                msg = String.format(Locale.US, "车内 PM2.5：%d µg/m³，室外：%d µg/m³，绿净%s，负离子%s。",
                        cabinPm25, outdoorPm25, purifierOn ? "开启" : "关闭", anionOn ? "开启" : "关闭");
            } else {
                msg = String.format(Locale.US, "汉 DM-i %sKM：电量 %d%%（%s），纯电 %d km / 综合 %d km，空调 %s %d°C，车内 PM2.5 %d，胎压正常（248-251 kPa）。",
                        trim, socPct, driveMode, evKm, evKm + fuelKm, acOn ? "开" : "关", driverTempC, cabinPm25);
            }
            put(o, "message", msg);
            return o;
        }

        @Override
        public synchronized float getVehicleSpeedKmh() {
            return speedKmh;
        }

        @Override
        public synchronized JSONObject controlAc(JSONObject args) {
            String action = args.optString("action", "on").toLowerCase(Locale.US);
            String msg;
            if ("off".equals(action)) {
                acOn = false;
                msg = "已关闭空调。";
            } else if ("max_cool".equals(action)) {
                acOn = true;
                driverTempC = 17;
                passengerTempC = 17;
                windLevel = 7;
                cycleMode = "INTERNAL";
                msg = "已开启最大制冷（17°C，风量 7 档，内循环）。";
            } else if ("set_temp".equals(action)) {
                int t = Math.max(17, Math.min(32, (int) Math.round(args.optDouble("temp_c", driverTempC))));
                String zone = args.optString("zone", "both").toLowerCase(Locale.US);
                if ("driver".equals(zone)) driverTempC = t;
                else if ("passenger".equals(zone)) passengerTempC = t;
                else { driverTempC = t; passengerTempC = t; }
                if (args.optBoolean("on", true)) acOn = true;
                msg = "已将空调温度调至 " + t + "°C。";
            } else if ("temp_up".equals(action)) {
                driverTempC = Math.min(32, driverTempC + 1);
                passengerTempC = Math.min(32, passengerTempC + 1);
                acOn = true;
                msg = "空调温度已调高至 " + driverTempC + "°C。";
            } else if ("temp_down".equals(action)) {
                driverTempC = Math.max(17, driverTempC - 1);
                passengerTempC = Math.max(17, passengerTempC - 1);
                acOn = true;
                msg = "空调温度已调低至 " + driverTempC + "°C。";
            } else if ("set_wind".equals(action)) {
                windLevel = Math.max(1, Math.min(7, args.optInt("wind_level", windLevel)));
                acOn = true;
                msg = "已将空调风量调至 " + windLevel + " 档。";
            } else if ("cycle".equals(action)) {
                String cy = args.optString("cycle", "INTERNAL").toUpperCase(Locale.US);
                cycleMode = "EXTERNAL".equals(cy) ? "EXTERNAL" : "AUTO".equals(cy) ? "AUTO" : "INTERNAL";
                msg = "空调已切换为" + ("INTERNAL".equals(cycleMode) ? "内循环" : "EXTERNAL".equals(cycleMode) ? "外循环" : "自动循环") + "。";
            } else if ("defrost_front".equals(action)) {
                defrostFront = args.optBoolean("on", true);
                if (defrostFront) acOn = true;
                msg = defrostFront ? "已开启前风挡除霜。" : "已关闭前风挡除霜。";
            } else if ("defrost_rear".equals(action)) {
                defrostRear = args.optBoolean("on", true);
                msg = defrostRear ? "已开启后窗除霜。" : "已关闭后窗除霜。";
            } else {
                acOn = true;
                msg = "已打开空调（" + driverTempC + "°C，风量 " + windLevel + " 档）。";
            }
            JSONObject o = new JSONObject();
            put(o, "ac_on", acOn);
            put(o, "driver_temp_c", driverTempC);
            put(o, "passenger_temp_c", passengerTempC);
            put(o, "wind_level", windLevel);
            put(o, "cycle_mode", cycleMode);
            put(o, "defrost_front", defrostFront);
            put(o, "defrost_rear", defrostRear);
            put(o, "message", msg);
            return o;
        }

        @Override
        public synchronized JSONObject controlSeatComfort(JSONObject args) {
            String target = args.optString("target", "driver").toLowerCase(Locale.US);
            String feature = args.optString("feature", "vent").toLowerCase(Locale.US);
            int level = Math.max(0, Math.min(2, args.optInt("level", 1)));
            String msg;
            if ("steering".equals(target)) {
                steeringHeat = level > 0;
                msg = steeringHeat ? "已打开方向盘加热。" : "已关闭方向盘加热。";
            } else {
                boolean isHeat = "heat".equals(feature);
                if ("driver".equals(target) || "both".equals(target)) {
                    if (isHeat) { driverSeatHeat = level; if (level > 0) driverSeatVent = 0; }
                    else { driverSeatVent = level; if (level > 0) driverSeatHeat = 0; }
                }
                if ("passenger".equals(target) || "both".equals(target)) {
                    if (isHeat) { passengerSeatHeat = level; if (level > 0) passengerSeatVent = 0; }
                    else { passengerSeatVent = level; if (level > 0) passengerSeatHeat = 0; }
                }
                String who = "passenger".equals(target) ? "副驾" : "both".equals(target) ? "前排" : "主驾";
                String fn = isHeat ? "加热" : "通风";
                msg = level == 0 ? ("已关闭" + who + "座椅" + fn + "。") : ("已将" + who + "座椅" + fn + "设为 " + level + " 档。");
            }
            JSONObject o = new JSONObject();
            put(o, "driver_vent", driverSeatVent);
            put(o, "driver_heat", driverSeatHeat);
            put(o, "passenger_vent", passengerSeatVent);
            put(o, "passenger_heat", passengerSeatHeat);
            put(o, "steering_heat", steeringHeat);
            put(o, "message", msg);
            return o;
        }

        @Override
        public synchronized JSONObject controlWindowsSunroof(JSONObject args) {
            String target = args.optString("target", "windows").toLowerCase(Locale.US);
            String action = args.optString("action", "open").toLowerCase(Locale.US);
            int pct = args.has("percent") ? Math.max(0, Math.min(100, args.optInt("percent", 50))) : -1;
            String msg;
            if ("sunshade".equals(target)) {
                sunshadePct = "close".equals(action) ? 0 : (pct >= 0 ? pct : 100);
                msg = sunshadePct == 0 ? "已关闭遮阳帘。" : "已将遮阳帘调至 " + sunshadePct + "%。";
            } else if ("sunroof".equals(target)) {
                if ("close".equals(action)) { sunroofPct = 0; msg = "已关闭全景天窗。"; }
                else if ("ventilate".equals(action)) { sunroofPct = pct >= 0 ? Math.min(pct, 20) : 15; msg = "已将天窗设为透气微开（" + sunroofPct + "%）。"; }
                else { sunroofPct = pct >= 0 ? pct : 80; msg = "已开启全景天窗至 " + sunroofPct + "%。"; }
            } else {
                if ("close".equals(action)) { windowsState = "closed"; msg = "已关闭全部车窗。"; }
                else if ("ventilate".equals(action)) { windowsState = "ventilate"; msg = "已将四门车窗设为透气微开。"; }
                else { windowsState = "open"; msg = "已降下四门车窗。"; }
            }
            JSONObject o = new JSONObject();
            put(o, "windows_state", windowsState);
            put(o, "sunroof_pct", sunroofPct);
            put(o, "sunshade_pct", sunshadePct);
            put(o, "message", msg);
            return o;
        }

        @Override
        public synchronized JSONObject controlAirPurifier(JSONObject args) {
            String action = args.optString("action", "on").toLowerCase(Locale.US);
            purifierOn = !"off".equals(action);
            anionOn = args.has("anion") ? args.optBoolean("anion", purifierOn) : purifierOn;
            if (purifierOn && cabinPm25 > 12) cabinPm25 = Math.max(8, cabinPm25 - 6);
            JSONObject o = new JSONObject();
            put(o, "purifier_on", purifierOn);
            put(o, "anion_on", anionOn);
            put(o, "cabin_pm25", cabinPm25);
            put(o, "message", purifierOn ? ("已开启绿净与负离子净化，车内 PM2.5 约 " + cabinPm25 + " µg/m³。") : "已关闭绿净系统。");
            return o;
        }

        @Override
        public synchronized JSONObject controlDrivingFeatures(JSONObject args) {
            List<String> changes = new ArrayList<String>();
            if (args.has("drive_mode")) {
                String dm = args.optString("drive_mode", "EV").toUpperCase(Locale.US);
                driveMode = "HEV".equals(dm) ? "HEV" : "EV";
                changes.add("模式 " + driveMode);
            }
            if (args.has("soc_target")) {
                targetSocPct = Math.max(20, Math.min(70, args.optInt("soc_target", targetSocPct)));
                changes.add("保电目标 " + targetSocPct + "%");
            }
            if (args.has("energy_feedback")) {
                energyFeedback = args.optInt("energy_feedback", 1) >= 2 ? 2 : 1;
                changes.add("动能回收" + (energyFeedback == 2 ? "较大" : "标准"));
            }
            if (args.has("engine_voice_simulator")) {
                engineVoiceSimulator = args.optBoolean("engine_voice_simulator", engineVoiceSimulator);
                changes.add("模拟声浪" + (engineVoiceSimulator ? "开" : "关"));
            }
            if (args.has("drl")) {
                drlOn = args.optBoolean("drl", drlOn);
                changes.add("日行灯" + (drlOn ? "开" : "关"));
            }
            JSONObject o = new JSONObject();
            put(o, "drive_mode", driveMode);
            put(o, "target_soc_pct", targetSocPct);
            put(o, "energy_feedback", energyFeedback);
            put(o, "engine_voice_simulator", engineVoiceSimulator);
            put(o, "drl_on", drlOn);
            put(o, "message", changes.isEmpty() ? "未变更驾驶参数。" : ("已更新：" + join(changes, "、") + "。"));
            return o;
        }

        @Override
        public synchronized JSONObject controlDoorLock(String action) {
            boolean lock = !"unlock".equalsIgnoreCase(action);
            doorsLocked = lock;
            JSONObject o = new JSONObject();
            put(o, "doors_locked", doorsLocked);
            put(o, "message", lock ? "已锁定全车门锁。" : "已解锁全车门锁。");
            return o;
        }

        @Override
        public synchronized JSONObject chinaNavigate(JSONObject args) {
            String action = args.optString("action", "keyword").toLowerCase(Locale.US);
            String msg;
            if ("exit".equals(action)) {
                activeNav = "";
                msg = "已退出导航。";
            } else if ("home".equals(action)) {
                activeNav = "家";
                msg = "已发起高德/迪联导航：回家。";
            } else if ("company".equals(action)) {
                activeNav = "公司";
                msg = "已发起导航：去公司。";
            } else if ("charging".equals(action)) {
                activeNav = "附近充电站";
                msg = "正在搜索附近快充站（支持国标直流快充）。";
            } else if ("nearby".equals(action)) {
                String kw = args.optString("keyword", "加油站");
                activeNav = "附近" + kw;
                msg = "正在搜索附近 " + kw + "。";
            } else {
                String dest = args.optString("destination", args.optString("keyword", "目的地"));
                activeNav = dest;
                msg = "已发起导航至：" + dest + "。";
            }
            JSONObject o = new JSONObject();
            put(o, "active_nav", activeNav);
            put(o, "message", msg);
            return o;
        }

        @Override
        public synchronized JSONObject chinaPlayMusic(JSONObject args) {
            String artist = args.optString("artist", "");
            String song = args.optString("song", "");
            String kw = args.optString("keyword", "");
            String playlist = args.optString("playlist", "");
            if (playlist.length() > 0) playingMedia = "歌单：" + playlist;
            else if (artist.length() > 0 || song.length() > 0) playingMedia = (artist + " " + song).trim();
            else playingMedia = kw.length() > 0 ? kw : "每日推荐";
            JSONObject o = new JSONObject();
            put(o, "playing_media", playingMedia);
            put(o, "player", "汽水音乐车机版");
            put(o, "message", "正在汽水音乐中播放：" + playingMedia + "。");
            return o;
        }

        @Override
        public synchronized JSONObject mediaControl(JSONObject args) {
            String action = args.optString("action", "toggle").toLowerCase(Locale.US);
            int step = Math.max(1, args.optInt("step", 8));
            String msg;
            if ("volume_up".equals(action)) {
                volumePct = Math.min(100, volumePct + step);
                muted = false;
                msg = "音量已调至 " + volumePct + "%。";
            } else if ("volume_down".equals(action)) {
                volumePct = Math.max(0, volumePct - step);
                msg = "音量已调至 " + volumePct + "%。";
            } else if ("set_volume".equals(action)) {
                volumePct = Math.max(0, Math.min(100, args.optInt("volume_pct", volumePct)));
                muted = false;
                msg = "音量已设为 " + volumePct + "%。";
            } else if ("mute".equals(action)) {
                muted = true;
                msg = "已静音。";
            } else if ("unmute".equals(action)) {
                muted = false;
                msg = "已取消静音（" + volumePct + "%）。";
            } else if ("next".equals(action)) {
                msg = "已切换下一首。";
            } else if ("previous".equals(action)) {
                msg = "已切换上一首。";
            } else if ("pause".equals(action)) {
                msg = "已暂停播放。";
            } else if ("play".equals(action)) {
                msg = "已恢复播放。";
            } else {
                msg = "已切换播放/暂停状态。";
            }
            JSONObject o = new JSONObject();
            put(o, "action", action);
            put(o, "volume_pct", volumePct);
            put(o, "muted", muted);
            put(o, "message", msg);
            return o;
        }

        @Override
        public synchronized JSONObject launchApp(String appName) {
            String app = (appName != null && appName.trim().length() > 0) ? appName.trim() : "应用";
            JSONObject o = new JSONObject();
            put(o, "app_name", app);
            put(o, "simulated", true);
            put(o, "message", "已请求启动车机应用：" + app + "。");
            return o;
        }

        @Override
        public synchronized JSONObject diagnoseObd(JSONObject args) {
            String action = args.optString("action", "read").toLowerCase(Locale.US);
            JSONObject o = new JSONObject();
            if ("clear_dtc".equals(action) || "clear".equals(action)) {
                int count = dtcs.size();
                dtcs.clear();
                put(o, "cleared_count", count);
                put(o, "dtcs", new JSONArray());
                put(o, "message", "已清除 " + count + " 条 OBD 故障码。");
                return o;
            }
            JSONArray arr = new JSONArray();
            for (String code : dtcs) arr.put(code);
            put(o, "dtcs", arr);
            put(o, "voltage_12v", voltage12v);
            put(o, "message", dtcs.isEmpty()
                    ? String.format(Locale.US, "OBD 体检正常：无故障码，12V 蓄电池 %.1fV。", voltage12v)
                    : "检测到故障码：" + join(dtcs, ", ") + "。");
            return o;
        }

        @Override
        public synchronized JSONObject energyAdvisor(JSONObject args) {
            double plannedKm = args.optDouble("planned_km", 45.0);
            boolean highway = args.optBoolean("highway", false);
            double factor = outdoorTempC < -5 ? 0.72 : outdoorTempC < 5 ? 0.84 : 1.0;
            int estEv = (int) Math.round(evRangeKm() * factor);
            String recMode = (highway || plannedKm > estEv * 0.8) ? "HEV" : "EV";
            int recTarget = highway ? 50 : 25;
            JSONObject o = new JSONObject();
            put(o, "trim", trim);
            put(o, "soc_pct", socPct);
            put(o, "estimated_ev_km", estEv);
            put(o, "recommended_mode", recMode);
            put(o, "recommended_soc_target", recTarget);
            put(o, "message", String.format(Locale.US,
                    "汉 DM-i %sKM：当前电量 %d%%，预估纯电续航 %d km；建议 %s 模式，SOC 保电目标 %d%%。",
                    trim, socPct, estEv, recMode, recTarget));
            return o;
        }

        @Override
        public synchronized JSONObject maintenanceManager(JSONObject args) {
            String action = args.optString("action", "status").toLowerCase(Locale.US);
            JSONObject o = new JSONObject();
            double nextOilKm = 15000.0;
            double remainOil = Math.max(0.0, nextOilKm - hevKm);
            put(o, "odo_km", odoKm);
            put(o, "hev_km", hevKm);
            put(o, "next_oil_hev_km", nextOilKm);
            put(o, "remain_oil_km", remainOil);
            put(o, "lfp_calibration_due", true);
            if ("install_templates".equals(action)) {
                put(o, "installed", 5);
                put(o, "message", "已导入 5 项 DM-i 双里程保养模板（首保/机油/滤芯/EHS油/LFP月度满充）。");
            } else {
                put(o, "message", String.format(Locale.US,
                        "总里程 %.0f km / HEV 里程 %.0f km：距下次机油保养约 %.0f km（HEV）；建议每月慢充至 100%% 校准刀片电池。",
                        odoKm, hevKm, remainOil));
            }
            return o;
        }

        @Override
        public synchronized JSONObject weatherAndAir(JSONObject args) {
            JSONObject o = new JSONObject();
            put(o, "city", args.optString("city", "深圳"));
            put(o, "outdoor_temp_c", outdoorTempC);
            put(o, "outdoor_pm25", outdoorPm25);
            put(o, "cabin_pm25", cabinPm25);
            put(o, "aqi", 64);
            put(o, "aqi_label", "良");
            String advice = outdoorPm25 > 75 ? "室外颗粒物偏高，建议保持内循环并开启绿净负离子。" : "空气良好，可按需外循环或微开天窗透气。";
            put(o, "advice", advice);
            put(o, "message", String.format(Locale.US, "当前室外 %d°C，PM2.5 %d（良）；车内 PM2.5 %d。%s",
                    outdoorTempC, outdoorPm25, cabinPm25, advice));
            return o;
        }

        @Override
        public synchronized JSONObject runSceneMacro(String scene) {
            String sc = scene != null ? scene.trim().toLowerCase(Locale.US) : "";
            lastScene = sc;
            String msg;
            if ("cool_down".equals(sc)) {
                acOn = true; driverTempC = 18; passengerTempC = 18; windLevel = 6; cycleMode = "INTERNAL";
                driverSeatVent = 2; passengerSeatVent = 2; sunshadePct = 0;
                msg = "已执行「极速降温」：空调 18°C 风量 6 档内循环、前排座椅通风 2 档、关闭遮阳帘。";
            } else if ("warm_up".equals(sc)) {
                acOn = true; driverTempC = 25; passengerTempC = 25; windLevel = 4; defrostFront = true;
                driverSeatHeat = 2; passengerSeatHeat = 2; steeringHeat = true;
                msg = "已执行「冬季暖车」：空调 25°C、前除霜、主副驾座椅加热 2 档、方向盘加热开启。";
            } else if ("purify_air".equals(sc)) {
                acOn = true; cycleMode = "INTERNAL"; purifierOn = true; anionOn = true;
                windowsState = "closed"; sunroofPct = 0; cabinPm25 = Math.min(cabinPm25, 10);
                msg = "已执行「雾霾绿净」：关闭车窗天窗、切换内循环、开启绿净与负离子净化。";
            } else if ("highway_save".equals(sc)) {
                driveMode = "HEV"; targetSocPct = 50; energyFeedback = 1;
                msg = "已执行「长途保电」：切换 HEV 混动模式，SOC 保电目标 50%，动能回收标准。";
            } else if ("camp_rest".equals(sc) || "camping".equals(sc) || "露营小憩".equals(sc)) {
                acOn = true; driverTempC = 23; passengerTempC = 23; windLevel = 2;
                sunshadePct = 0; sunroofPct = 0; windowsState = "closed";
                msg = "已执行「露营小憩」：空调恒温 23°C 轻风，关闭车窗与遮阳帘。";
            } else if ("commute".equals(sc) || "通勤".equals(sc) || "一键通勤".equals(sc)) {
                acOn = true; driverTempC = 23; passengerTempC = 23; windLevel = 3;
                cycleMode = "EXTERNAL"; purifierOn = true;
                msg = "已执行「一键通勤」：空调恒温 23°C 3 档风，开启绿净空气净化，一路顺风。";
            } else {
                JSONObject err = new JSONObject();
                put(err, "ok", false);
                put(err, "message", "未知场景宏：" + sc);
                return err;
            }
            JSONObject o = new JSONObject();
            put(o, "scene", sc);
            put(o, "message", msg);
            return o;
        }

        private String evaluateDemoBatteryHealth() {
            if ((voltage12v > 1.0f && voltage12v < 11.8f) || (socPct > 0 && socPct < 15)) {
                return "CRITICAL_CUTOFF";
            }
            if ((voltage12v > 1.0f && voltage12v < 12.2f) || (socPct > 0 && socPct < 20)) {
                return "LOW_WARN";
            }
            return "NORMAL";
        }

        private void appendSentryEvent(String type, String detail) {
            JSONObject ev = new JSONObject();
            put(ev, "ts", System.currentTimeMillis());
            put(ev, "type", type);
            put(ev, "detail", detail);
            sentryEvents.add(ev);
            while (sentryEvents.size() > 50) sentryEvents.remove(0);
        }

        @Override
        public synchronized JSONObject queryTripEnergyLedger(JSONObject args) {
            String scope = args != null ? args.optString("scope", "summary").trim().toLowerCase(Locale.US) : "summary";
            double batteryKwh = "242".equals(trim) ? 37.5 : 18.3;
            double rollingKwh = "242".equals(trim) ? 15.8 : 15.2;
            double recent50Kwh = "242".equals(trim) ? 15.4 : 14.9;
            int bmsEv = evRangeKm();
            double usableKwh = batteryKwh * Math.max(0, socPct - 5) / 100.0;
            int projEv = (int) Math.round((usableKwh / rollingKwh) * 100.0);
            double ratio = bmsEv > 0 ? Math.round((projEv / (double) bmsEv) * 100.0) / 100.0 : 1.0;

            JSONArray trips = new JSONArray();
            JSONObject t1 = new JSONObject();
            put(t1, "distance_km", 28.4);
            put(t1, "ev_km", 24.0);
            put(t1, "hev_km", 4.4);
            put(t1, "kwh_used", 4.2);
            put(t1, "kwh_per_100km", 14.8);
            put(t1, "avg_speed_kmh", 42.5);
            trips.put(t1);
            JSONObject t2 = new JSONObject();
            put(t2, "distance_km", 16.2);
            put(t2, "ev_km", 16.2);
            put(t2, "hev_km", 0.0);
            put(t2, "kwh_used", 2.5);
            put(t2, "kwh_per_100km", 15.4);
            put(t2, "avg_speed_kmh", 31.8);
            trips.put(t2);

            JSONArray charges = new JSONArray();
            JSONObject c1 = new JSONObject();
            put(c1, "start_soc", 32);
            put(c1, "end_soc", 95);
            put(c1, "kwh_added", Math.round(batteryKwh * 0.63 * 10.0) / 10.0);
            put(c1, "peak_kw", "242".equals(trim) ? 68.0 : 18.0);
            put(c1, "fast_charge", "242".equals(trim));
            charges.put(c1);

            JSONArray drains = new JSONArray();
            JSONObject d1 = new JSONObject();
            put(d1, "hours_parked", 14.5);
            put(d1, "start_soc", 79);
            put(d1, "end_soc", 78);
            put(d1, "soc_drop_per_day", 1.66);
            put(d1, "start_12v", 12.8);
            put(d1, "end_12v", 12.6);
            drains.put(d1);

            JSONArray daily = new JSONArray();
            double[] kms = {24.0, 38.5, 19.2, 44.6, 12.0, 31.4, 28.4};
            for (int i = 0; i < kms.length; i++) {
                JSONObject day = new JSONObject();
                put(day, "day_offset", -(kms.length - 1 - i));
                put(day, "total_km", kms[i]);
                put(day, "kwh_used", Math.round(kms[i] * rollingKwh) / 100.0);
                daily.put(day);
            }

            JSONObject o = new JSONObject();
            put(o, "trim", trim);
            put(o, "scope", scope);
            put(o, "bms_ev_range_km", bmsEv);
            put(o, "projected_ev_range_km", projEv);
            put(o, "range_realism_ratio", ratio);
            put(o, "rolling_kwh_per_100km", rollingKwh);
            put(o, "recent_50km_kwh_per_100km", recent50Kwh);
            put(o, "lfp_calibration_due", true);
            put(o, "trips", trips);
            put(o, "charges", charges);
            put(o, "parked_drains", drains);
            put(o, "daily_7d", daily);
            put(o, "message", String.format(Locale.US,
                    "汉 DM-i %sKM 行程账本：表显纯电 %d km，按近期 %.1f kWh/100km 预估实际 %d km（达成率 %.0f%%）；驻车掉电约 1.7%%/天，建议本月慢充至 100%% 校准。",
                    trim, bmsEv, rollingKwh, projEv, ratio * 100.0));
            return o;
        }

        @Override
        public synchronized JSONObject manageSentryGuardian(JSONObject args) {
            String action = args != null ? args.optString("action", "status").trim().toLowerCase(Locale.US) : "status";
            String health = evaluateDemoBatteryHealth();
            String msg;
            boolean ok = true;

            if ("CRITICAL_CUTOFF".equals(health) && sentryArmed) {
                sentryArmed = false;
                sentryAutoCutoff = true;
                appendSentryEvent("LOW_12V_CUTOFF", String.format(Locale.US, "检测到低压风险（12V %.1fV / SOC %d%%），已自动断电撤防。", voltage12v, socPct));
            }

            if ("arm".equals(action)) {
                if ("CRITICAL_CUTOFF".equals(health)) {
                    ok = false;
                    sentryArmed = false;
                    sentryAutoCutoff = true;
                    appendSentryEvent("LOW_12V_CUTOFF", "拒绝布防：当前 12V 或动力电池电量低于安全阈值。");
                    msg = String.format(Locale.US, "拒绝开启哨兵：12V 电压 %.1fV / SOC %d%% 处于 CRITICAL_CUTOFF 保护状态。", voltage12v, socPct);
                } else {
                    sentryArmed = true;
                    sentryAutoCutoff = false;
                    appendSentryEvent("SENTRY_ARMED", "驾驶员已开启驻车守卫。");
                    msg = "已开启驻车哨兵守卫（12V 保护阈值：告警 <12.2V / 自动撤防 <11.8V）。";
                }
            } else if ("disarm".equals(action)) {
                sentryArmed = false;
                appendSentryEvent("SENTRY_DISARMED", "驾驶员已关闭驻车守卫。");
                msg = "已关闭驻车哨兵守卫。";
            } else if ("events".equals(action)) {
                msg = sentryEvents.isEmpty() ? "暂无驻车守卫异常事件。" : ("共记录 " + sentryEvents.size() + " 条驻车守卫事件。");
            } else {
                msg = String.format(Locale.US, "哨兵%s，12V 守卫状态：%s（%.1fV / SOC %d%%），事件 %d 条。",
                        sentryArmed ? "已布防" : "未布防", health, voltage12v, socPct, sentryEvents.size());
            }

            JSONArray evArr = new JSONArray();
            for (JSONObject ev : sentryEvents) evArr.put(ev);

            JSONObject o = new JSONObject();
            put(o, "ok", ok);
            put(o, "armed", sentryArmed);
            put(o, "auto_cutoff_triggered", sentryAutoCutoff);
            put(o, "battery_health", health);
            put(o, "voltage_12v", voltage12v);
            put(o, "soc_pct", socPct);
            put(o, "event_count", sentryEvents.size());
            put(o, "events", evArr);
            put(o, "message", msg);
            return o;
        }

        @Override
        public synchronized JSONObject pushTelemetryReport(JSONObject args) {
            String action = args != null ? args.optString("action", "preview").trim().toLowerCase(Locale.US) : "preview";
            String target = args != null ? args.optString("target", "configured").trim().toLowerCase(Locale.US) : "configured";
            String note = args != null ? DshGoProviders.scrubSecrets(args.optString("note", "")) : "";
            String health = evaluateDemoBatteryHealth();
            boolean ok = true;
            if ("push".equals(action) && "CRITICAL_CUTOFF".equals(health)) {
                ok = false;
            }

            String summary = String.format(Locale.US,
                    "2022 汉 DM-i %sKM | SOC %d%% | 12V %.1fV (%s) | 空调 %s %d°C | PM2.5 %d",
                    trim, socPct, voltage12v, health, acOn ? "开" : "关", driverTempC, cabinPm25);
            if (note.length() > 0) summary += " | 备注：" + note;

            JSONObject payload = new JSONObject();
            if ("wecom".equals(target) || "dingtalk".equals(target)) {
                put(payload, "msgtype", "markdown");
                JSONObject md = new JSONObject();
                put(md, "title", "StradaOS 车况遥测");
                put(md, "text", summary);
                put(payload, "markdown", md);
            } else if ("feishu".equals(target)) {
                put(payload, "msg_type", "text");
                JSONObject content = new JSONObject();
                put(content, "text", summary);
                put(payload, "content", content);
            } else if ("home_assistant".equals(target)) {
                put(payload, "state", driveMode);
                JSONObject attr = new JSONObject();
                put(attr, "soc_pct", socPct);
                put(attr, "voltage_12v", voltage12v);
                put(attr, "battery_health", health);
                put(attr, "cabin_pm25", cabinPm25);
                put(payload, "attributes", attr);
            } else if ("abrp".equals(target)) {
                JSONObject tlm = new JSONObject();
                put(tlm, "soc", socPct);
                put(tlm, "batt_volt", voltage12v);
                put(tlm, "speed", speedKmh);
                put(tlm, "ext_temp", outdoorTempC);
                put(payload, "tlm", tlm);
            } else {
                put(payload, "summary", summary);
            }

            String msg;
            if (!ok) {
                msg = "12V 处于 CRITICAL_CUTOFF 保护状态，已阻止遥测推送。";
            } else if ("push".equals(action)) {
                msg = "演示模式：已生成发往 " + target + " 的车况遥测报文（未实际外发网络，且不接受外部原始 URL）。";
            } else {
                msg = "已预览 " + target + " 遥测报文：" + summary;
            }

            JSONObject o = new JSONObject();
            put(o, "ok", ok);
            put(o, "action", action);
            put(o, "target", target);
            put(o, "battery_health", health);
            put(o, "simulated", true);
            put(o, "payload", payload);
            put(o, "message", msg);
            return o;
        }

        @Override
        public synchronized JSONObject controlSplitInterconnect(JSONObject args) {
            String action = args != null ? args.optString("action", "detect").trim().toLowerCase(Locale.US) : "detect";
            String protocol = args != null ? args.optString("protocol", "").trim().toLowerCase(Locale.US) : "";
            JSONObject o = new JSONObject();
            put(o, "action", action);
            put(o, "simulated", true);

            if ("split_screen".equals(action)) {
                String primary = args != null ? args.optString("primary_pkg", "com.autonavi.amapauto") : "com.autonavi.amapauto";
                String secondary = args != null ? args.optString("secondary_pkg", "com.luna.music.car") : "com.luna.music.car";
                if (primary.isEmpty()) primary = "com.autonavi.amapauto";
                if (secondary.isEmpty()) secondary = "com.luna.music.car";
                put(o, "primary_pkg", primary);
                put(o, "secondary_pkg", secondary);
                put(o, "message", "演示模式：已编排导航与音乐分屏（" + primary + " + " + secondary + "）。");
                return o;
            }

            if ("interconnect".equals(action)) {
                String targetProto = protocol.isEmpty() ? "carplay" : protocol;
                String pkg = "diplay".equals(targetProto) || "carplay".equals(targetProto) ? "com.shihab.diplay"
                        : "diauto".equals(targetProto) ? "com.andrerinas.headunitrevived"
                        : "androidauto".equals(targetProto) ? "com.google.android.projection.gearhead"
                        : "hicar".equals(targetProto) ? "com.huawei.hicar"
                        : "carlife".equals(targetProto) ? "com.baidu.carlifevehicle"
                        : "carlink".equals(targetProto) ? "com.carlink.car"
                        : "com.shihab.diplay";
                put(o, "protocol", targetProto);
                put(o, "pkg", pkg);
                put(o, "message", "演示模式：已请求拉起互联协议 " + targetProto + "（" + pkg + "）。");
                return o;
            }

            JSONArray apps = new JSONArray();
            String[][] catalog = {
                {"com.shihab.diplay", "DiPlay (CarPlay)", "carplay"},
                {"com.andrerinas.headunitrevived", "DiAuto / OpenHeadunit", "androidauto"},
                {"com.huawei.hicar", "Huawei HiCar", "hicar"},
                {"com.baidu.carlifevehicle", "Baidu CarLife+", "carlife"},
                {"com.carlink.car", "Carlink / ICCOA", "carlink"}
            };
            for (String[] row : catalog) {
                JSONObject item = new JSONObject();
                put(item, "pkg", row[0]);
                put(item, "label", row[1]);
                put(item, "protocol", row[2]);
                apps.put(item);
            }
            put(o, "apps", apps);
            put(o, "count", apps.length());
            put(o, "message", "已列出 " + apps.length() + " 个常见比亚迪车机投屏互联通道（演示列表）。");
            return o;
        }

        @Override
        public synchronized JSONObject composeCockpitLayout(JSONObject args) {
            CockpitLayoutSpec.LayoutStore store = CockpitLayoutSpec.LayoutStore.getInstance();
            String action = args != null ? args.optString("action", "get").trim().toLowerCase(Locale.US) : "get";
            CockpitLayoutSpec spec;
            String msg;
            boolean ok = true;

            if ("list_presets".equals(action)) {
                JSONObject o = new JSONObject();
                put(o, "ok", true);
                put(o, "action", action);
                put(o, "presets", CockpitLayoutSpec.listPresetsJson());
                put(o, "current_preset", store.getCurrent().presetId);
                put(o, "auto_drive_layout", autoDriveLayout);
                put(o, "wallpaper_mode", wallpaperMode);
                put(o, "message", "可用座舱预设：default_three_col、nav_focus、pilot_companion、music_theater、ev_geek、parked_lounge。");
                return o;
            } else if ("auto_adapt".equals(action)) {
                autoDriveLayout = args != null ? args.optBoolean("enabled", true) : true;
                spec = autoDriveLayout
                        ? CockpitLayoutSpec.resolveAdaptiveLayout(gear, speedKmh, CockpitLayoutSpec.PRESET_DEFAULT)
                        : store.getCurrent();
                if (autoDriveLayout) {
                    store.applyPreset(spec.presetId);
                }
                msg = autoDriveLayout
                        ? ("已开启驾驶态自适应布局（当前 " + gear + " 挡 → " + spec.presetId + "）。")
                        : "已关闭驾驶态自适应布局。";
            } else if ("set_wallpaper".equals(action)) {
                String wm = args != null ? args.optString("wallpaper_mode", "live_ocean").trim() : "live_ocean";
                if (!CockpitLayoutSpec.isAllowedWallpaperMode(wm)) {
                    JSONObject err = new JSONObject();
                    put(err, "ok", false);
                    put(err, "action", action);
                    put(err, "message", "不支持的壁纸模式：" + wm);
                    return err;
                }
                wallpaperMode = wm;
                JSONObject patch = new JSONObject();
                put(patch, "wallpaper_mode", wm);
                spec = store.applyPatch(patch);
                msg = "已切换动态壁纸模式：" + wm + "。";
            } else if ("preset".equals(action)) {
                String presetId = args != null ? args.optString("preset_id", CockpitLayoutSpec.PRESET_DEFAULT) : CockpitLayoutSpec.PRESET_DEFAULT;
                spec = store.applyPreset(presetId);
                if (spec.theme.wallpaperMode.length() > 0) wallpaperMode = spec.theme.wallpaperMode;
                msg = spec.fallbackTriggered
                        ? ("预设无效，已安全回退默认三栏：" + spec.validationError)
                        : ("已切换座舱布局预设：" + spec.presetId + "。");
            } else if ("compose".equals(action)) {
                JSONObject layoutObj = args != null ? args.optJSONObject("layout") : null;
                JSONObject patchObj = args != null ? args.optJSONObject("patch") : null;
                if (layoutObj != null) {
                    spec = store.applyJson(layoutObj.toString());
                } else if (patchObj != null) {
                    spec = store.applyPatch(patchObj);
                } else {
                    spec = store.applyPatch(args);
                }
                if (spec.theme.wallpaperMode.length() > 0) wallpaperMode = spec.theme.wallpaperMode;
                msg = spec.fallbackTriggered
                        ? ("自定义布局校验未通过，已回退默认三栏：" + spec.validationError)
                        : "已应用自定义座舱布局编排。";
            } else if ("undo".equals(action)) {
                if (!store.canUndo()) {
                    spec = store.getCurrent();
                    msg = "当前没有可撤销的布局记录。";
                } else {
                    spec = store.undo();
                    msg = "已撤销至上一布局：" + spec.presetId + "。";
                }
            } else if ("reset".equals(action)) {
                spec = store.resetToDefault();
                msg = "已恢复默认稳态三栏布局（default_three_col）。";
            } else {
                spec = store.getCurrent();
                msg = "当前座舱布局：" + spec.presetId + "（" + spec.columns.size() + " 栏）。";
            }

            JSONObject o = new JSONObject();
            put(o, "ok", ok);
            put(o, "action", action);
            put(o, "layout", spec.toJson());
            put(o, "undo_depth", store.undoDepth());
            put(o, "auto_drive_layout", autoDriveLayout);
            put(o, "wallpaper_mode", wallpaperMode);
            put(o, "fallback_triggered", spec.fallbackTriggered);
            put(o, "message", msg);
            return o;
        }

        @Override
        public synchronized JSONObject controlWhalePersonaVoice(JSONObject args) {
            String action = args != null ? args.optString("action", "status").trim().toLowerCase(Locale.US) : "status";
            String msg;
            if ("set_persona".equals(action)) {
                whalePersonaEnabled = args != null && args.optBoolean("enabled", true);
                whaleEmotion = whalePersonaEnabled ? "smile" : "neutral";
                msg = whalePersonaEnabled
                        ? "已开启 DeepSeek 鲸鱼娘（大肥鱼）人设～主人，我在听呢！"
                        : "已切换至专业副驾模式。";
            } else if ("set_emotion".equals(action)) {
                String emo = args != null ? args.optString("emotion", "smile").trim().toLowerCase(Locale.US) : "smile";
                whaleEmotion = emo.isEmpty() ? "smile" : emo;
                msg = "shy_tsundere".equals(whaleEmotion)
                        ? "呜哇！别喊大肥鱼啦…不对，我才不胖！"
                        : ("已更新鲸鱼娘表情：" + whaleEmotion + "。");
            } else if ("voice_mode".equals(action)) {
                String vm = args != null ? args.optString("voice_mode", DshGoProviders.VOICE_MODE_AUTO).trim().toLowerCase(Locale.US) : DshGoProviders.VOICE_MODE_AUTO;
                voiceMode = DshGoProviders.normalizeVoiceMode(vm);
                msg = "已切换语音模式为：" + voiceMode + "。";
            } else if ("set_wake_word".equals(action)) {
                if (args != null && args.has("wake_word")) {
                    wakeWord = DshGoWakeWordMatcher.normalizeWakeWordCsvString(args.optString("wake_word", wakeWord));
                }
                if (args != null && args.has("wake_enabled")) {
                    wakeEnabled = args.optBoolean("wake_enabled", wakeEnabled);
                }
                if (args != null && args.has("continuous_dialog_sec")) {
                    continuousDialogSec = Math.max(0, Math.min(120, args.optInt("continuous_dialog_sec", continuousDialogSec)));
                }
                if (args != null && args.has("nowake_quick")) {
                    noWakeQuick = args.optBoolean("nowake_quick", noWakeQuick);
                }
                msg = String.format(Locale.US, "已更新唤醒设置：唤醒词「%s」，%s，连续对话 %ds。",
                        wakeWord, wakeEnabled ? "已开启" : "已关闭", continuousDialogSec);
            } else if ("get_wake_config".equals(action)) {
                msg = String.format(Locale.US, "当前唤醒词「%s」（%s），连续对话 %ds，免唤醒高频指令%s。",
                        wakeWord, wakeEnabled ? "已开启" : "已关闭", continuousDialogSec, noWakeQuick ? "开" : "关");
            } else if ("stop_speech".equals(action)) {
                msg = "已立即停止语音播报。";
            } else if ("end_session".equals(action)) {
                msg = "已退下并结束实时语音通话，回到待命状态。";
            } else if ("check_balance".equals(action)) {
                msg = "API 账户余额（演示）：阶跃星辰 StepAudio 3 ¥18.50；DeepSeek ¥32.40。";
            } else if ("memory_save".equals(action)) {
                String txt = args != null ? args.optString("memory_text", "").trim() : "";
                msg = txt.length() > 0 ? ("好的，已记住：「" + txt + "」。") : "请告诉我需要记住的内容。";
            } else if ("memory_list".equals(action)) {
                msg = "当前本地记忆（演示）：喜欢空调 22°C；默认唤醒词「你好大肥鱼」。";
            } else if ("memory_forget".equals(action)) {
                String q = args != null ? args.optString("memory_query", "").trim() : "";
                msg = q.length() > 0 ? ("已遗忘关于「" + q + "」的记忆。") : "请告知需要遗忘的关键词。";
            } else {
                msg = String.format(Locale.US, "当前人设：%s，表情：%s，语音模式：%s，唤醒词「%s」。",
                        whalePersonaEnabled ? "鲸鱼娘（大肥鱼）" : "专业模式", whaleEmotion, voiceMode, wakeWord);
            }
            JSONObject o = new JSONObject();
            put(o, "ok", true);
            put(o, "action", action);
            put(o, "persona_enabled", whalePersonaEnabled);
            put(o, "emotion", whaleEmotion);
            put(o, "voice_mode", voiceMode);
            put(o, "wake_word", wakeWord);
            put(o, "wake_enabled", wakeEnabled);
            put(o, "continuous_dialog_sec", continuousDialogSec);
            put(o, "nowake_quick", noWakeQuick);
            put(o, "message", msg);
            return o;
        }

        @Override
        public synchronized JSONObject controlXiaoDiCabinSystem(JSONObject args) {
            String action = args != null ? args.optString("action", "status").trim().toLowerCase(Locale.US) : "status";
            JSONObject o = new JSONObject();
            put(o, "action", action);
            put(o, "simulated", true);
            String msg;

            if ("ambient_light".equals(action)) {
                if (args != null && args.has("on")) ambientLightOn = args.optBoolean("on", ambientLightOn);
                if (args != null && args.has("brightness")) {
                    ambientLightBrightness = Math.max(0, Math.min(100, args.optInt("brightness", ambientLightBrightness)));
                }
                if (args != null && args.has("color") && args.optString("color", "").trim().length() > 0) {
                    ambientLightColor = args.optString("color", ambientLightColor).trim();
                }
                put(o, "ambient_light_on", ambientLightOn);
                put(o, "ambient_light_brightness", ambientLightBrightness);
                put(o, "ambient_light_color", ambientLightColor);
                msg = ambientLightOn
                        ? ("已开启氛围灯（" + ambientLightColor + "，" + ambientLightBrightness + "%）。")
                        : "已关闭氛围灯。";
            } else if ("cabin_light".equals(action)) {
                cabinLightOn = args == null || args.optBoolean("on", true);
                put(o, "cabin_light_on", cabinLightOn);
                msg = cabinLightOn ? "已打开车内阅读灯。" : "已关闭车内阅读灯。";
            } else if ("trunk_open".equals(action)) {
                trunkOpen = true;
                put(o, "trunk_open", true);
                msg = "已打开电动后备箱。";
            } else if ("trunk_close".equals(action)) {
                trunkOpen = false;
                put(o, "trunk_open", false);
                msg = "已关闭电动后备箱。";
            } else if ("mirror_fold".equals(action)) {
                mirrorsFolded = true;
                put(o, "mirrors_folded", true);
                msg = "已折叠外后视镜。";
            } else if ("mirror_unfold".equals(action)) {
                mirrorsFolded = false;
                put(o, "mirrors_folded", false);
                msg = "已展开外后视镜。";
            } else if ("screen_brightness".equals(action)) {
                screenBrightnessPct = Math.max(5, Math.min(100, args != null ? args.optInt("brightness", screenBrightnessPct) : screenBrightnessPct));
                put(o, "screen_brightness_pct", screenBrightnessPct);
                msg = "已将屏幕亮度调至 " + screenBrightnessPct + "%。";
            } else if ("screen_rotate".equals(action)) {
                String ori = args != null ? args.optString("orientation", "toggle").toLowerCase(Locale.US) : "toggle";
                if ("toggle".equals(ori)) {
                    screenOrientation = "landscape".equals(screenOrientation) ? "portrait" : "landscape";
                } else {
                    screenOrientation = "portrait".equals(ori) ? "portrait" : "landscape";
                }
                put(o, "screen_orientation", screenOrientation);
                msg = "已切换屏幕方向：" + ("portrait".equals(screenOrientation) ? "竖屏" : "横屏") + "。";
            } else if ("screen_off".equals(action)) {
                screenOn = false;
                put(o, "screen_on", false);
                msg = "已进入息屏模式。";
            } else if ("screen_on".equals(action)) {
                screenOn = true;
                put(o, "screen_on", true);
                msg = "已点亮屏幕。";
            } else if ("dashcam_photo".equals(action)) {
                msg = "已触发行车记录仪抓拍（演示）。";
            } else if ("dashcam_lock".equals(action)) {
                msg = "已触发行车记录仪紧急锁存录像（演示）。";
            } else if ("open_radio".equals(action)) {
                msg = "已请求打开车载收音机（演示）。";
            } else if ("dial_phone".equals(action)) {
                String who = args != null ? args.optString("phone_number", args.optString("contact_name", "")) : "";
                put(o, "target", who);
                msg = "已打开系统拨号盘（ACTION_DIAL，不会自动呼出）：" + who + "。";
            } else if ("set_volume".equals(action)) {
                volumePct = Math.max(0, Math.min(100, args != null ? args.optInt("volume_pct", volumePct) : volumePct));
                muted = false;
                put(o, "volume_pct", volumePct);
                msg = "已将媒体音量精确设为 " + volumePct + "%。";
            } else if ("go_home".equals(action)) {
                msg = "已返回 StradaOS HanSpace 主桌面。";
            } else if ("handoff_xiaodi".equals(action)) {
                msg = "已请求唤醒/转交比亚迪原厂小迪语音（演示）。";
            } else {
                msg = String.format(Locale.US, "小迪平替状态：氛围灯%s，后备箱%s，后视镜%s，亮度%d%%。",
                        ambientLightOn ? "开" : "关", trunkOpen ? "开" : "关", mirrorsFolded ? "折叠" : "展开", screenBrightnessPct);
            }
            put(o, "ok", true);
            put(o, "message", msg);
            return o;
        }

        @Override
        public JSONObject delegateToDshGo(JSONObject args) {
            String task = args != null ? args.optString("task", args.optString("prompt", "")).trim() : "";
            JSONObject o = new JSONObject();
            if (task.length() == 0) {
                put(o, "ok", false);
                put(o, "message", "请提供要交由 DSH-Go 执行的任务内容。");
                return o;
            }
            put(o, "ok", true);
            put(o, "demo", true);
            put(o, "task", task);
            put(o, "message", "【DSH-Go 演示】已将任务「" + task + "」委派给远程 DSH-Go 主机处理完成。");
            return o;
        }
    }

    private static String join(List<String> items, String sep) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < items.size(); i++) {
            if (i > 0) sb.append(sep);
            sb.append(items.get(i));
        }
        return sb.toString();
    }
}
