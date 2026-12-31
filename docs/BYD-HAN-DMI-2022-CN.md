# StradaOS × 2022 款比亚迪汉 DM-i（中国版）与 DSHGO 智能体运行时指南

> 📌 **权威知识库入口**：本文档保留为面向车主的**操作配置镜像**。当前产品版本、分层架构图、状态所有权、SemVer 2.0 发版契约、ADR 决策与最新活跃问题，请以唯一权威知识库 [项目知识库总索引](INDEX.md) 与 [当前状态](00-项目/当前状态.md) 为准（自 3.0.0 起默认汉专版包名为 `com.stradaos.hanspace`，`-Phome` / `-Pplay` 变体保留 `com.stradaos.launcher`）。

本文档面向 **2022 款比亚迪汉 DM-i（121KM / 242KM）** 及 **DiLink 4.0（15.6 英寸可旋转 Pad，1920×1080）** 车机用户，说明如何安全、合规地部署 StradaOS 中国版适配层、国内导航/音频/空气质量生态、**HanSpace 旗舰座舱（DeepSeek 鲸鱼娘“大肥鱼” / 动态壁纸 / 驻车与行车自适应布局）**，以及内置 **DSHGO 智能副驾** 与独立 Go 守护进程 `dshgo-car-agent`。

> 📘 **生态横评报告**：参阅 [16 组（28 个）比亚迪 DiLink 与全球/中国车机开源项目深度横评与架构借鉴报告](CAR-PROJECTS-BENCHMARK-CN.md)。
>
> **安全与合规声明**：StradaOS 全程**不使用** `FakeContext`、隐藏签名伪造或任何权限绕过手段。所有 BYD D++ 车控接口仅通过真实 `ApplicationContext` 反射调用；若车机未授予对应权限，系统会优雅降级并展示清晰授权指引，也可随时开启「演示仿真沙盒模式」进行无实车体验。

---

## 一、支持车型参数与默认配置

| 项目 | 121KM 版本 | 242KM 版本 |
| :--- | :--- | :--- |
| 动力平台 | 1.5Ti 骁云插混专用涡轮增压 + EHS 电混系统 | 1.5Ti 骁云插混专用涡轮增压 + EHS 电混系统 |
| 刀片电池容量（LFP） | 18.3 kWh | 37.5 kWh |
| NEDC / WLTC 纯电续航 | 121 km（WLTC 约 101 km） | 242 km（WLTC 约 206 km） |
| 胎压标准 | 250 kPa（2.5 bar），轮胎规格 245/45 R19 | 250 kPa（2.5 bar），轮胎规格 245/45 R19 |
| 空调 / 座椅控制范围 | 双区 17–32°C、风量 1–7 档、前排通风/加热 0–2 档（自动映射 SDK 1–3） | 同左 |
| 屏幕模拟器预设 | 15.6" BYD DiLink Pad 横屏 `1920×1080` | 同左 |

首次全新安装且系统语言为中文或检测到 BYD DiLink 环境时，StradaOS 会自动预填以下默认值（升级或已有配置不会被覆盖）：
- 车辆名称：`比亚迪汉 DM-i 2022`
- OBD 车型：`比亚迪 汉 DM-i 2022款 1.5Ti EHS混动`
- 排量：`1.5 L`
- 硬件平台：`auto`（自动识别 FYT / BYD DiLink）

### DM-i 双里程保养模板
在 **设置 → 车辆 → 比亚迪汉 DM-i 2022 & DiLink 4.0 → 导入 DM-i 双里程保养模板** 中可一键导入 5 项保养提醒：
1. DM-i 首保（HEV 3,500 km / 6 个月）
2. DM-i 机油机滤（HEV 5,000 km / 12 个月）
3. 空调 / 空气滤芯（总里程 20,000 km / 12 个月）
4. 刹车油 / EHS 变速箱油（总里程 40,000 km / 24 个月）
5. 磷酸铁锂（LFP）刀片电池月度满充校准（建议每月慢充至 100%）

---

## 二、DiLink 4.0 合规授权与 ADB 命令

GitHub / 直装 APK 在 `app/src/main/AndroidManifest.xml` 中声明了官方 BYD D++ 权限（Google Play `-Pplay` 构建会通过 `tools:node="remove"` 完整剥离，确保商店审核干净）。

在 **设置 → 车辆 → 比亚迪汉 DM-i 2022 & DiLink 4.0 → DiLink 权限与自启动向导** 中，您可以：
- 一键查看每一项 `BYDAUTO_*_COMMON` 权限的授权状态
- 一键复制针对当前包名的 `adb shell pm grant` 命令
- 快捷跳转自启动管理、BYD 车辆设置、开发者 / ADB 设置、悬浮窗权限与系统应用详情页

通过 ADB（仅限车主本人开启车机开发者调试后合规授予；默认汉专版包名为 `com.stradaos.hanspace`，若安装 `-Phome` 通用桌面版则替换为 `com.stradaos.launcher`）：
```bash
PKG=com.stradaos.hanspace
adb shell pm grant $PKG android.permission.BYDAUTO_AC_COMMON
adb shell pm grant $PKG android.permission.BYDAUTO_BODYWORK_COMMON
adb shell pm grant $PKG android.permission.BYDAUTO_DOOR_LOCK_COMMON
adb shell pm grant $PKG android.permission.BYDAUTO_SETTING_COMMON
adb shell pm grant $PKG android.permission.BYDAUTO_TYRE_COMMON
adb shell pm grant $PKG android.permission.BYDAUTO_LIGHT_COMMON
adb shell pm grant $PKG android.permission.BYDAUTO_PM2P5_COMMON
adb shell pm grant $PKG android.permission.BYDAUTO_ENERGY_COMMON
adb shell pm grant $PKG android.permission.BYDAUTO_ENGINE_COMMON
adb shell pm grant $PKG android.permission.BYDAUTO_SPEED_COMMON
adb shell pm grant $PKG android.permission.BYDAUTO_GEARBOX_COMMON
adb shell pm grant $PKG android.permission.BYDAUTO_STATISTIC_COMMON
adb shell pm grant $PKG android.permission.BYDAUTO_CHARGING_COMMON
adb shell pm grant $PKG android.permission.BYDAUTO_INSTRUMENT_COMMON
```

> 提示：若部分 DiLink 系统版本将 BYD 权限设为 signature/privileged 级别导致 `pm grant` 不生效，请在车控舱开启 **「演示仿真沙盒模式」** 或搭配支持的标准蓝牙 ELM327 OBD-II 扫描仪使用。

---

## 三、中国生态适配（高德 / 汽水音乐 / 酷我 + LRC / 农历 / 空气质量）

1. **高德中国道路图、GCJ-02 与扩展 HUD（`ChinaCarNav`）**：
   - `LiveMapView` 内置 `高德中国道路图`（索引 7，`webrd01.is.autonavi.com`，最大缩放 18 级，深色模式自动适配）。
   - 当使用 GCJ-02 图源且车辆位于中国大陆范围内时，GPS 定位、路线折线、途经点、测速雷达、事件与目的地自动由 WGS-84 转换为 GCJ-02 渲染；点击/探索反查坐标时自动逆转换回 WGS-84；海外及 OSM 图源保持 100% 原生 WGS-84。
   - 中文环境下未手动固定图源且 OSM 不可达时，自动平滑回退至高德中国道路图。
   - 支持 `bydautomap://`、`androidauto://`（高德车机版）、高德手机版及百度地图车机版 URI；扩展 `HudState` 解析 `NEW_ICON`、`CAMERA_SPEED`/`CAMERA_DIST`、`DRIVE_WAYS`/`LANE_INFO`、`ETA_TEXT`、`ROUNG_ABOUT_NUM` 并输出 `maneuverArrow` 与 `toJson()`。
   - 可选配置 **高德开放平台 Web Key（`amap_key`）** 以启用高德 POI 搜索（结果自动 GCJ-02 → WGS-84）与逆地理编码。
2. **音乐、酷我车机广播、`.lrc` 歌词与封面（`ChinaCarMedia`）**：
   - 自动将汽水音乐车机版（`com.luna.music.car`）、QQ 音乐车机版、网易云音乐车机版、酷狗/酷我（`cn.kuwo.kwmusiccar`）/喜马拉雅等纳入音乐包列表。
   - 支持汽水音乐 `AUTOVOICE` 点歌、歌单、播放模式（`{"pattern":"RANDOM"}`）与收藏指令；新增酷我车机 11 个标准 `cn.kuwo.kwmusicauto.action.*` 动作（绝不伪造 `com.netease.cloudmusic.iot` 包名）。
   - 内置纯 Java 8 `.lrc` 同步歌词解析器（支持 `[mm:ss.xx]`/`[mm:ss.xxx]`/`[mm:ss]`、多时间戳、`[offset:+/-ms]` 与二分检索）。
   - `CoverFetch` 在中文环境、包含 CJK 字符或海外音乐库未命中时，自动回退国内音源封面抓取（iTunes CN / 网易云音乐）。
3. **离线农历与空气质量（`ChinaLunar` & `ChinaWeatherAir`）**：
   - 内置 `1900–2100` 纯 Java 农历查询表（干支、生肖、闰月、24 节气与常见传统/公历节日），于「比亚迪车控舱」头部实时展示。
   - 严格按照 **GB 3095-2012 / HJ 633-2012** 计算 IAQI / AQI 与等级标签；可选配置 `qweather_key`，留空自动回退 Open-Meteo。

---

## 四、行程账本、12V 护电哨兵、智能自动化与分屏互联（v1.1.0+）

在 **比亚迪车控舱 → 「行程哨兵与互联」** 第 5 个标签页中集成：

1. **DM-i 行程与实测续航账本（`BydTripLedger`）**：
   - `P → D/R/N → P` 自动记录行程（过滤 `< 0.2 km` 且 `< 60 s` 微移动，上限 30 条），充电会话（含 `>= 15 kW` 快充标记与超过 30 天触发的 LFP 刀片电池满充校准提示，上限 20 条），以及驻车 `>= 1 h` 且里程变化 `< 1 km` 的掉电追踪（`%/天`，上限 15 条）。
   - 滚动加权 `kWh/100km` 与近 50km 能耗对比表显与实测预估纯电续航；支持近 7 天按日汇总趋势（`java.util.Calendar`，上限 14 天）。
2. **12V 双重护电与零流量本地哨兵（`BydSentryTelemetry`）**：
   - 护电分级：`NORMAL`、`LOW_WARN`（`< 12.2 V` 或 `SOC < 20%`）、`CRITICAL_CUTOFF`（`< 11.8 V` 或 `SOC < 15%`）。
   - 驻车哨兵零云端轮询，本地记录异常事件（上限 50 条：锁车开门、驻车未锁超 3 分钟、胎压异常/压差 `>= 25 kPa`、车内 `PM2.5 >= 115`）；触发 `CRITICAL_CUTOFF` 时自动撤防并锁存保护标志。
   - 支持 **企微 / 钉钉 / 飞书 / Home Assistant / ABRP** 报文预览与配置化推送；**安全防护**：工具 Schema 严禁传入任意 `url`，运行时强制校验 `isAllowedWebhookUrl`（公网须 HTTPS、HTTP 仅限 RFC1918 局域网 IP、拒绝回环/`169.254.*`/含账号密码 URL），且 `CRITICAL_CUTOFF` 时禁止推送。
3. **座舱智能自动化与方向盘语音键（`BydCabinAutomation`）**：
   - 设置开关：`byd_sw_voice`（方向盘 `320`/`328` 与系统语音键 `231`/`219`/`84` 一键呼出 DSHGO，不抢占 `312`/返回/媒体键）、`byd_auto_seat_thermal`（`>= 30°C` 主驾高档通风、`<= 10°C` 座椅与方向盘加热）、`byd_auto_purifier_pm25`（`PM2.5 >= 75` 开启绿净）。
   - 电瓶非 `NORMAL` 时自动抑制自动化，带 30 分钟冷却周期。
4. **DiLink 分屏与手机互联中心（`BydCarActions`）**：
   - 内置 18 个已验证接收端目录（含 `com.shihab.diplay`、`.hudtest`、`com.andrerinas.headunitrevived`、`com.google.android.projection.gearhead`、`com.byd.hicar`、`com.huawei.hicar`、`com.baidu.carlifevehicle`、`com.baidu.carlife`、`com.carlink.car`、`com.syu.carlink`、`cn.manstep.phonemirrorBox`、`com.zjinnova.zlink[5]`、`com.autokit`、`com.suding.speedplay`、`com.tlink.carplay`、`net.easyconn.carman`、`com.carbit`），Play 版同步写入 `<queries>`。
   - 支持导航+音乐一键分屏（`SDK_INT >= 24`，DiLink `START_IVI_PRIMARY`/`SECOND` + Android 标准并排回退）；**车速 `> 30 km/h` 时安全门控硬性拦截重排分屏**。

---

## 五、内置 DSHGO 智能副驾与国内大模型渠道（v1.3.0）

### 运行模式
- **`embedded`（本机引擎）**：SSE 流式调用兼容 OpenAI 的大模型接口，完整支持 DeepSeek `reasoning_content` 折叠展示、多步工具调用与会话 JSONL 自动脱敏。
- **`offline`（离线直控）**：无需联网或 API Key，通过确定性中英文意图引擎覆盖全部车控、行程账本、哨兵护电、遥测预览/推送、分屏与手机互联、动态布局与壁纸切换、唤醒词设置及原车「你好小迪」常用控制。
- **`remote`（远程主机）**：连接外部局域网 `dshgo-car-agent` 或 DSH-Go 主机。

### 预设国内大模型渠道（`DshGoProviders` & `DtcInfo`）
| ID | 渠道 | 默认 Base URL | 默认模型 |
| :--- | :--- | :--- | :--- |
| `deepseek` | DeepSeek（深度求索） | `https://api.deepseek.com` | `deepseek-chat` |
| `volcengine` | 豆包（火山方舟） | `https://ark.cn-beijing.volces.com/api/v3` | （按接入点填写） |
| `qwen` | 通义千问（百炼） | `https://dashscope.aliyuncs.com/compatible-mode/v1` | `qwen-plus` |
| `zhipu` | 智谱 GLM | `https://open.bigmodel.cn/api/paas/v4` | `glm-4-flash` |
| `moonshot` | Kimi（月之暗面） | `https://api.moonshot.cn/v1` | `moonshot-v1-8k` |
| `siliconflow` | 硅基流动（SiliconFlow） | `https://api.siliconflow.cn/v1` | `deepseek-ai/DeepSeek-V3` |

### 23 个车控与生态工具及安全门控（`DshGoSafetyGate`）
- **`SAFE_READ`**：`byd_query_vehicle_status`、`obd_diagnose_health(read)`、`dmi_energy_advisor`、`dmi_maintenance_manager(status)`、`china_weather_air`、`byd_trip_energy_ledger`、`byd_sentry_guardian(status/events)`、`byd_telemetry_push(preview)`、`byd_split_interconnect(detect)`、`cockpit_layout_compose(get/list_presets)`、`whale_persona_voice(get_wake_config)`、`byd_xiaodi_cabin_system(status)`。
- **`CABIN_ACTUATION`**：空调、座椅通风/加热、方向盘加热、绿净、驾驶模式、导航、媒体、场景宏、`byd_sentry_guardian(arm/disarm)`、`byd_telemetry_push(push)`、`byd_split_interconnect(interconnect/split_screen)`、`cockpit_layout_compose(compose/preset/reset/undo/auto_adapt/set_wallpaper)`、`whale_persona_voice(set_persona/set_emotion/set_voice_mode/stop_speech/set_wake_word)`、`byd_xiaodi_cabin_system`（氛围灯、阅读灯、后视镜折叠/展开、屏幕亮度/旋转/息屏/亮屏/回到桌面、行车记录仪、收音机、安全拨号 `ACTION_DIAL`、音量、转交原车小迪）。
  - **车速 > 60 km/h**：完全打开车窗或天窗自动降级为透气微开（遮阳帘除外）。
  - **车速 > 40 km/h**：拦截 `cockpit_layout_compose` 重组布局。
  - **车速 > 30 km/h**：**硬性拦截 `byd_split_interconnect(action=split_screen)`**。
  - **车速 > 10 km/h**：**硬性拦截 `byd_xiaodi_cabin_system(action=mirror_fold/mirror_unfold)`**（车速未知时 fail-closed）。
- **`HIGH_RISK`**：`byd_control_door_lock`、`obd_diagnose_health(action=clear_dtc)` / `obd_clear_dtc`（**车速 > 1 km/h 硬性拦截**），以及 `byd_xiaodi_cabin_system(action=trunk_open/trunk_close)`（**车速 > 3 km/h 硬性拦截**）。驻车停稳时必须弹出驾驶员确认卡片（60 秒超时默认拒绝 / fail-closed）。

---

## 六、移动端 dsh-Go 蜂巢扫码与 MCP 配对（4 视图 / 23 工具）

开启 **设置 → 车辆 → DSHGO 智能体运行时 → 启用 DSHGO 后台桥接服务** 后，内置 `DshGoBridgeServer` v1.3.0 默认监听 `127.0.0.1:18765`：
- `GET /dsh-go/v1/capabilities`：运行时能力、`version: "1.3.0"` 与 `toolsCount: 23`
- `GET /dsh-go/v1/contributions`：贡献视图清单（`byd.han.dmi/cockpit`、`byd.han.dmi/trips`、`byd.han.dmi/sentry`、`byd.han.dmi/layout`）
- `GET /dsh-go/v1/views/byd.han.dmi/cockpit`：实时座舱 JSON 卡片视图
- `GET /dsh-go/v1/views/byd.han.dmi/trips`：DM-i 行程账本与实测续航视图
- `GET /dsh-go/v1/views/byd.han.dmi/sentry`：12V 护电哨兵与遥测预览视图
- `GET /dsh-go/v1/views/byd.han.dmi/layout`：HanSpace 动态布局 DSL、6 套预设、11 种组件与壁纸状态视图
- `POST /dsh-go/v1/invoke`：通过 `DshGoSafetyGate` 执行指定工具或快捷动作
- `GET /api/dsh/v1/sessions`、`POST /api/dsh/v1/prompt`：会话列表与对话入口
- `POST /mcp`：标准 MCP JSON-RPC（`initialize`、`tools/list` 返回全部 **23 个工具**、`tools/call` 经安全门控执行）

如需手机端 `dsh-Go` 或局域网 MCP 客户端连接：开启 **「局域网配对（MCP / dsh-Go）」**（强制 Bearer 令牌恒定时间鉴权），并在 DSHGO 面板顶部扫码配对或随时在设置中轮换令牌。

---

## 七、独立 Go `dshgo-car-agent` ARM64 交叉编译与运行（v1.3.0）

仓库 `dshgo-runtime/` 目录下提供零外部依赖的 Go 1.24 独立车端智能体守护进程（已与 Android 端对齐至 v1.3.0 / 23 工具 / 4 视图 / 6 预设 / 11 组件，同时支持 `AndroidProxyBridge`）。

```bash
cd dshgo-runtime
bash build-android-arm64.sh
file dist/dshgo-car-agent-android-arm64

# 运行测试与静态检查
go vet ./...
go test -v -race -timeout 60s ./...

# 离线直控守护进程（仅本机回环，免令牌）
./dist/dshgo-car-agent-android-arm64 --listen 127.0.0.1:18766 --provider offline --trim 242

# 连接 DeepSeek 并代理车控到 StradaOS Android 桥接服务（非回环监听强制要求 --auth-token）
export DEEPSEEK_API_KEY="sk-your-key"
./dist/dshgo-car-agent-android-arm64 \
  --listen 0.0.0.0:18766 \
  --auth-token "$(openssl rand -hex 24)" \
  --provider deepseek \
  --model deepseek-chat \
  --android-bridge http://127.0.0.1:18765 \
  --trim 242
```

---

## 八、HanSpace 2.1 旗舰座舱（v1.3.0）

安装后首次启动默认进入 **HanSpace · 大肥鱼座舱**（原有 StradaOS 主题仍可在 **设置 → 个性化** 自由切换）：

- **驻车休憩 + 驾驶态自适应（`parked_lounge` ↔ 基础三栏）**：
  - `P` 挡默认呈现 **驻车休憩壁纸模式**（左 `ai_pilot` 大肥鱼 / 中 `spacer` 全幅透出动态壁纸 / 右巨型浮雕时钟 + 农历 + 天气 AQI + 同步歌词）；挂 `D`/`R` 挡或车速 `>= 5 km/h` 自动切回基础三栏（左大肥鱼 / 中高德 / 右歌词），手动切换预设后享有 90s 保护窗口。
  - 顶栏 **`仿真`** 胶囊循环演示：`关闭 → 驻车仿真(P 挡) → 行车仿真(D 挡 48 km/h) → 关闭`。
- **统一动态壁纸引擎（`HanWallpaperView`）**：
  - 4 款 60fps 零分配动态着色壁纸（`live_ocean` 深海鲸光极光 / `live_starlight` 星海流光粒子 / `live_rain_neon` 雨夜霓虹倒影 / `live_dawn` 晨曦流云）、9 张 `Mirage` 高清静态图、自定义本地图片（`mirage:own`），以及静音循环本地视频壁纸（`video`，异常自动回退 `live_ocean`）。
- **DeepSeek 鲸鱼娘（大肥鱼）2.1 物理动画（`WhaleAvatarEngine` + `WhaleGirlAvatarView`）**：
  - **闭式阻尼谐振弹簧**（欠阻尼/临界/过阻尼精确解析解，`dt=2.0s` 无条件稳定）、**二段根→梢滞后跟随**（`hairTipSway` / `tailTipWag`）、**中文拼音前瞻唇形同步**（`120ms` 预判、`b/p/m` 闭唇强制夹紧、`i/e/u/o/a` 音素过渡、开口前 `inhaleLift` 吸气抬胸）、**离散眼跳 `SaccadeController`**（`400–1400ms` 凝视 + `70ms` 缓动跳跃）与屏幕空间归一化描边粗细。
- **自定义唤醒词与原车「你好小迪」全能力对齐（v1.3.0 / 23 工具）**：
  - **`DshGoWakeWordMatcher`**：默认唤醒词 **`你好大肥鱼`**（支持逗号分隔自定义、同音字归一化、编辑距离 `<= 1` 模糊匹配、一句话拆分指令与免唤醒安全快捷指令；排除锁车/解锁/后备箱/消码等高危词）。无系统 ASR 的模拟器上点击唤醒胶囊即可一键模拟测试。
  - **第 23 个工具 `byd_xiaodi_cabin_system`**：支持氛围灯（开关/亮度/颜色）、阅读灯、后备箱（`HIGH_RISK` 须 `<= 3 km/h` + 确认）、后视镜折叠/展开（`<= 10 km/h`）、屏幕亮度/横竖屏旋转/息屏/亮屏/回到桌面、行车记录仪抓拍/紧急录影、收音机、安全拨号（`ACTION_DIAL`）、精确音量，以及转交原车「你好小迪」。
- **动态布局与语音栈**：11 种组件（新增 `spacer`）、6 个预设（新增 `parked_lounge`）、`ThemeSpec` 壁纸与浮动玻璃参数、`DshGoVoiceEngine` 修复混合模式麦克风争用。

---

## 九、StepAudio 3 Realtime 全双工语音与 4 页使用/ADB 向导（HanSpace 2.2）

- **StepAudio 3 阶跃星辰全双工实时语音（默认模型 `stepaudio-3-realtime`）**：
  - 自动迁移旧地址 `model=step-1o-audio` / `stepaudio-3-realtime-preview` → `model=stepaudio-3-realtime`。
  - 双协议支持：StepFun 方言（嵌套 `function` 工具、可选 `{"type":"web_search"}`、`energy_awakeness_threshold`、`silence_duration_ms`、`qingchunshaonv` 等 6 种音色及自定义复刻音色 ID）与 OpenAI Realtime 协议。
  - **24kHz/20ms 全双工音频**（960B mono PCM16；硬件不支持 24kHz 时自动 16kHz 采样并线性插值上采样至 24kHz）。
  - **20s WebSocket 心跳**、`session.created` → `session.update` → `session.updated` 握手屏障、`response_id` 过期音频帧打断丢弃、`response.done` 工具调用去重与 `sendToolOutputOnly` + `sendResponseCreate` 闭环执行，全量经过 `DshGoSafetyGate`（高风险动作弹出 60s 倒计时确认弹窗，超时自动拒绝）。
  - **自动降级与计费保护**：默认模式为 **`auto`（实时优先）**，无 Key 或断网时自动无缝降级到本地 ASR 并提示；支持 `0–600s` 空闲自动挂断（默认 `60s`）。
- **4 页使用向导与一键 ADB 授权（顶栏「向导」按钮）**：
  1. **权限体检与开启**：8 项权限状态实时检测（麦克风、定位、悬浮窗、通知使用权 `MediaListener`、修改系统设置、BYD D++ `x/12`、本地 ASR、原车小迪），每项提供直达按钮。
  2. **一键复制 ADB**：3 套分类脚本（全部推荐命令 / 仅 BYD 车控 / 默认桌面与小迪共存），支持 USB/无线 ADB 教程及一键剪贴板复制。
  3. **语音与实时对话**：汇总语音模式、模型、音色、API Key 状态、唤醒词、计费提示（`0.65元/分` 空闲自动挂断），直达配置与唤醒模拟测试。
  4. **快速上手攻略**：驻车/行车自适应演示、动态/视频壁纸切换、自定义唤醒词与高频「你好小迪」平替口令速查。

---

## 十、HanSpace 3.0 · 纯方案 A 无界流体悬浮座舱（Fluid Glass）

- **全屏实时模糊玻璃舞台（`Cristal.Stage` + `Cristal.Glass`）**：
  - 默认以全屏高德暗色 3D 地图（`LiveMapView.tilt3d = true`）为底，左右悬浮两张 `28dp` 圆角 `Cristal.Glass` 实时模糊卡片（宽敞黄金比例 **`0.26 | 0.48 | 0.26`**，Android 12+ 原生 `RenderNode` 硬件模糊，Android 4.1–11 为 `1/8` 降采样快照模糊）。
  - 顶栏精简为无底框悬浮 `38dp` 极简排版（左 **`21:38`**，右 **`24° 晴`** / **`P · 88% EV`** / **`•••` 控制中心**）。
  - 底部居中 **`56dp`** 悬浮胶囊 Dock（双区温度 `< 22° >` / `< 23° >`、Home/Nav/Car/Apps/Music/Settings 原生细线矢量图标，居中 **`44dp` `VoiceOrbView` 蓝青呼吸光球**）。
- **地图操作自动收起与导航自动展开**：
  - 拖动/缩放地图或点击 Dock `Nav` 图标时，左右玻璃卡片通过 `Cristal.Spring` 平滑滑出屏幕两侧（`340ms`），底部浮现快捷操作胶囊（回家/去公司/充电站/搜索/高德/`+`/`−`/`⌖`/`展开卡片`）；**开始导航**（`shouldExpandOnNavTransition`）或点击归位 / `15s` 无操作时自动平滑弹回（`400ms`）。
- **方案 3 原画双形态活图（彻底移除旧版手工 Canvas 贝塞尔小人）**：
  - **`portrait`（默认，二次元半身立绘）**：`assets/whale_portrait/{neutral,blink,talk,happy,shy}.png`（`512×640` 像素对齐 RGBA），通过纯 Java `WhaleMeshDeformer`（`8×10` 网格、底边钉死、头/胸呼吸/两段式发梢摆动）驱动 `canvas.drawBitmapMesh` 并叠加同网格透明 crossfade 眨眼/口型/表情与底部 **`VoiceWaveView`** 声波曲线。
  - **`chibi`（Q 版大肥鱼 · 15 套动态精灵）**：`assets/whale_sprites/manifest.json` + 15 张 RGBA 精灵表，支持 `idle/working/celebrate/error/disappointed/joy/eat/play/drag/walk/sleep/wake/welcome/think/wait`，点击右上角调色盘图标一键在「立绘 ↔ Q 版」间切换；长按支持导入自定义透明 PNG（`custom`）、投喂/玩耍互动与完整面板。
  - **MIT 署名**：`whale_sprites/` 资源附带 `app/src/main/assets/whale_sprites/NOTICE.txt`，严格遵循原项目 MIT 许可署名要求。

---

## 十一、比亚迪车机「不支持安装桌面类应用」免拦截方案（3.0.0 / `com.stradaos.hanspace`）

- **两层根因**：
  1. 比亚迪 DiLink 3.0/4.0/5.0 安装器会扫描 APK 的 `AndroidManifest.xml` 中全部 `<activity>`；包含 `<category android:name="android.intent.category.HOME"/>` 且 `enabled=true && exported=true`（如旧版 `Main`）会直接弹框拒装并提示「不支持安装桌面类应用」。
  2. 部分 DiLink 版本还会启发式拦截包含 `.launcher` 包名/Action、任务管理/后台清理权限（`REORDER_TASKS`/`KILL_BACKGROUND_PROCESSES`）以及中文标签含「桌面」字样的应用。
- **默认比亚迪专享版（SemVer 2.0 `3.0.0` / `versionCode 97`）**：
  - 包名迁移为 **`com.stradaos.hanspace`**，默认输出 **`HanSpace-3.0.0.apk`**（非 debuggable 签名 Release 包，应用名「汉Space」）。
  - `app/src/main/AndroidManifest.xml` 彻底移除 `CATEGORY_HOME`、`FakeHome`、`PinActivity`、`FytMusicService`（含 `com.fyt.launcher.music`）、`REORDER_TASKS` 和 `KILL_BACKGROUND_PROCESSES`，仅保留 `MAIN` + `LAUNCHER`，且 `android:excludeFromRecents="false"`。
  - `app/src/main/res/values-zh/strings.xml` 移除所有「桌面」字样，无障碍服务名改为 **`汉Space 座舱协同与媒体辅助`**。
  - 通过 **`BootReceiver`** 开机自启 + **`NotifArt`** 无障碍服务按主页键快速返回汉Space；控制中心右上角 `•••` →「返回比亚迪原车界面」自动放行切回原厂界面。
- **可选通用桌面版 / Play 版**：`-Phome` 合并 `app/src/home/AndroidManifest.xml`（保留 `com.stradaos.launcher`、`CATEGORY_HOME`、`FytMusicService` 等）；`-Pplay` 保留于 `app/src/play/AndroidManifest.xml`（同时剔除 Shizuku 与 `WRITE_SECURE_SETTINGS`）。

---

## 十二、Shizuku 原生集成、断电防掉 ADB 与免 QuickShortcutMaker 直达

- **断电掉 ADB 本质区分**：
  - **永久落盘（断电不掉）**：`pm grant`（含 `WRITE_SECURE_SETTINGS`、`RECORD_AUDIO`、`ACCESS_FINE_LOCATION`、12 项 `BYDAUTO_*_COMMON`）、`appops set`（悬浮窗、`WRITE_SETTINGS`）、`cmd notification allow_listener`（`MediaListener`）以及 `settings put global adb_allowed_connection_time 0` 写入系统持久化数据库，断电重启后依然有效。
  - **易失内存态（冷启动重置）**：DiLink 4.0 深度休眠/断电冷启动会终止 `adbd`（5555 端口）和 Shizuku server 进程，并可能把 `adb_enabled` 置回 `0` 或关闭第三方无障碍服务。
- **原生 Shizuku v11–v13 桥接（零 `androidx` 依赖）**：
  - 新增官方 Apache-2.0 AIDL（`IRemoteProcess`、`IShizukuApplication`、`IShizukuServiceConnection`、`IShizukuService`）、`BinderContainer`、`BydShizukuProvider` 和 `BydShizukuBridge`，支持一键弹窗申请授权并批量执行 `pm grant` / `appops` / `allow_listener` / `adb_allowed_connection_time 0` / `persist.sys.adb.wiress.enable true`。
- **开机自愈（`BydAdbKeeper`）**：
  - 在 `BootReceiver.onReceive` 与 `Main.onCreate` 中，若已永久获授 `WRITE_SECURE_SETTINGS`，自动恢复 `adb_enabled=1`、`adb_allowed_connection_time=0`（API 30+ 同步 `adb_wifi_enabled=1`）并无损合并恢复 `NotifArt` 无障碍服务（不丢弃已有其他无障碍服务）。
- **内置直达 BYD ADB 菜单（替代 QuickShortcutMaker）**：
  - `BydCarActions.openAdbSettings` 依次尝试已知 DiLink 组件/Action 并扫描 `com.byd.byddevelopmenttools`、`com.byd.engineeringmode`、`com.byd.testtools` 中导出的含 `ADB`/`Debug`/`Development` 的 Activity，在向导和控制中心均可一键直达。

---

## 十三、HanSpace 3.2.0 → 3.3.0 · 方案 A 1:1 视觉保真（`6d90654`）与全面超越重构

- **100% 完整保留方案 A Fluid Glass 主界面 1:1 视觉保真（继承 `6d90654`）**：
  - 完整保留深海午夜地图滤镜（`MapStyle.hanSpaceNightFilter`）、`Cristal.Glass.softRim()` 细冰蓝微光描边、极简顶栏（`21:38 | 24° 晴 · P · 88% [EV] · •••`）、纯图标胶囊底栏（冷蓝 `<` / 暖红 `>` 双区空调 + 蓝宝石流光语音球）、63% 大幅大肥鱼立绘与弧形频谱光带、无遮挡中央 3D 地图视廊，以及按全局比例 `k` 对齐的纯音乐歌词卡。
  - **主屏零堆砌原则**：不向方案 A 首页添加快捷胶囊、文字标签或右侧工具栏；所有高级能力收纳入控制中心、设置抽屉、可选布局预设与悬浮引擎，完整保持方案 A 呼吸感。
- **统一方案 A 午夜蓝灰设计令牌（`HanDesignTokens`）与 100% 去 Emoji 矢量图标（`HanDockIcons`）**：
  - 抽屉与弹窗全面对齐方案 A 午夜蓝灰阶梯（`#0E1A2C` / `#111D2E` / `#18273B` / `#21334C` + `0x2A9CC8F5` 冷冰微光描边）与雪域昼间模式，主/副/弱文本均通过 **WCAG 2.1 AA（≥ 4.5:1）** 单元测试校验。
  - 保留方案 A 蓝宝石流光球与弧形频谱光带，扩展 27 枚统一细线矢量图标与语义状态圆点，清零 10 个核心 UI 类中的 Emoji 并由单元测试静态守护。
- **原创影棚级 CGI 比亚迪汉俯视交互车模（`assets/han_car/han_studio_top.png` + `HanCarModelView` · 永久免费零会员）**：
  - 采用原创影棚级正交俯视纯电轿跑透明抠图 PNG（`323×640`，保留熏黑全景天窗实体质感），内置 **6 款比亚迪汉官方原厂车漆**（极光蓝 / 赤帝红 / 玄空黑 / 雪域白 / 时光灰 / 千山翠）。
  - 实车硬件实时联动：柔光地台投影、日行灯/中国结尾灯/转向灯动态叠加、去框技术引线四轮胎压 bar 读数与红黄绿预警、充电能量流与天窗/空调状态；支持点按车灯/天窗/车窗/座舱交互控车，内置于车控舱顶部并作为第 7 套布局预设 **「龙颜车模舞台（`car_stage`）」** 可选启用。
- **倒车自隐 · 三形态全局灵动悬浮引擎（`HanFloatingCapsuleService` + `HanLyricsOverlayBus`）**：
  - 切到高德/抖音/原车界面时支持 **3 种形态随时切换**：**车况+同步歌词胶囊** / **桌面双行悬浮 `.lrc` 歌词条** / **全局灵动小白点**（单击一键返回汉Space，长按展开主页/360°/切歌/切形态快捷栏）。
  - **倒车影像安全铁律**：订阅 `BydHal` 挡位，挂入 **`R` 挡瞬间自动隐藏悬浮窗**，绝不遮挡原车 360° 倒车影像，退出 `R` 挡自动恢复。
- **DiLink 防丢行程安全延时自启 + 导航活跃期增强 + 15.6" 旋转屏自适应**：
  - `BootReceiver` + `HanThemeWorkshop`：冷启动收到开机广播后立即自愈 ADB/无障碍，默认延时 **4 秒**（`0..15 秒` 可调）待原车行程守护初始化完毕后再拉起汉Space，规避 DiLink 小计里程/行程丢记录问题。
  - `HanMapCard.updateHudRich`：仅在导航活跃期（`hudCardWrap` 内）展示高德 TBT 实时车道箭头与电子眼测速红色预警徽章，待机态保持方案 A 地图视廊完全通透。
  - `Main.onConfigurationChanged`：15.6 英寸可旋转大屏在 `1920×1080` 横屏与 `1080×1920` 竖屏间实时自适应布局与车控舱尺寸。
- **大屏抽屉人因重构 + 真·零分配动态壁纸引擎（`HanModalSheet` + `HanSystemSheets` + `HanCardStudioSheet` + `HanWallpaperView`）**：
  - 15.6" 横屏下 6 页设置中心自动切换宽屏 **Left Navigation Rail**；控制中心按「座舱视觉 / 车辆与智驾 / 系统与维护」分 3 组呈现（每组 ≤ 4 项）；全量替换残留灰色 `AlertDialog`（大肥鱼菜单、音源选择、壁纸工坊、新建规则、油电单价）。
  - `HanWallpaperView.LiveCanvasView` 改用缓存单位 `RadialGradient` + `Matrix` 零分配渲染，提供 **丝滑 60fps / 均衡 30fps（推荐）/ 极速静态** 三档性能模式；配套可视化卡片工坊、5 套免费一键主题套装、应用收藏置顶与车主工具箱。

---

## 十四、HanSpace 3.3.1（`versionCode 101`）· 实机仿真复测修复与 SemVer 2.0 工程规范

- **SemVer 2.0 严格发版规范（`app/build.gradle`，详见 [发版流程与 SemVer 2.0 规范](50-发布/发版流程与SemVer2规范.md)）**：
  - 每次构建打包均遵循 **SemVer 2.0**（`MAJOR.MINOR.PATCH` + 单调递增 `versionCode`），绝不复用同一版本号覆盖打包；内置构建期 SemVer 2.0 校验与 `./gradlew bumpSemver -Pbump=patch|minor|major [-Ppre=rc.1]` 自动递增任务，同时保留 `versionName 'X.Y.Z'` 字面量格式兼容 GitHub Actions `release.yml` / `play.yml`。
  - 设置中心副标题动态读取 `PackageManager` 真实版本（`vX.Y.Z (versionCode)`），告别硬编码版本号。
- **Android 10（API 29）`1920×1080` / `1080×1920` 实机仿真逐屏修复**：
  - 默认开启粘性沉浸全屏（`hide_navbar = Prem.hanspace()`），消除底部系统导航栏黑边。
  - 重构大肥鱼立绘背景光斑为零分配柔和径向渐变散景、抬升居中青白声波条、收紧立绘与对话气泡间距（`0.70 / 0.30`）、增强底栏蓝宝石语音球流光。
  - 竖屏三叠模式下音乐卡按高度阈值（`430dp`）异步切换紧凑尺寸，消除底行裁切。
  - 汉 DM-i 车控舱 5 标签去省略号、4 张三电数值卡单行等高对齐并统一午夜蓝灰表面、移除重复标题与残余符号；影棚车模改用缓存径向渐变柔和地台投影并在未接实车时诚实显示 `—% · 待接入`。
  - 控制中心移除嵌套外框实现 3 组首屏全览，同步修复冷重启后演示态文字同步。



