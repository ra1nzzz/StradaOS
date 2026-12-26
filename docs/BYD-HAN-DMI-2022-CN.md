# StradaOS × 2022 款比亚迪汉 DM-i（中国版）与 DSHGO 智能体运行时指南

本文档面向 **2022 款比亚迪汉 DM-i（121KM / 242KM）** 及 **DiLink 4.0（15.6 英寸可旋转 Pad，1920×1080）** 车机用户，说明如何安全、合规地部署 StradaOS 中国版适配层、国内导航/音频/空气质量生态，以及内置 **DSHGO 智能副驾** 与独立 Go 守护进程 `dshgo-car-agent`。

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

通过 ADB（仅限车主本人开启车机开发者调试后合规授予）：
```bash
PKG=com.stradaos.launcher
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

## 三、中国生态适配（高德 / 汽水音乐 / GB 3095-2012 AQI）

1. **高德中国道路图与 GCJ-02 坐标系**：
   - `LiveMapView` 内置 `高德中国道路图`（索引 7，`webrd01.is.autonavi.com`，最大缩放 18 级，深色模式自动适配）。
   - 当使用 GCJ-02 图源且车辆位于中国大陆范围内时，GPS 定位、路线折线、途经点、测速雷达、事件与目的地自动由 WGS-84 转换为 GCJ-02 渲染；点击/探索反查坐标时自动逆转换回 WGS-84；海外及 OSM 图源保持 100% 原生 WGS-84。
   - 中文环境下未手动固定图源且 OSM 不可达时，自动平滑回退至高德中国道路图。
2. **导航联动（`ChinaCarNav`）**：
   - 支持 `bydautomap://`、`androidauto://`（高德车机版）、高德手机版及百度地图车机版 URI 与高德标准广播（回家、去公司、附近充电站、关键词/周边搜索、退出导航、HUD 路况接收）。
   - 可选配置 **高德开放平台 Web Key（`amap_key`）** 以启用高德 POI 搜索（结果自动 GCJ-02 → WGS-84）与逆地理编码（支持直辖市 `city: []` 兼容）。
3. **音乐与封面（`ChinaCarMedia`）**：
   - 自动将汽水音乐车机版（`com.luna.music.car`）、QQ 音乐车机版、网易云音乐车机版、酷狗/酷我/喜马拉雅等纳入音乐包列表。
   - 支持汽水音乐 `AUTOVOICE` 点歌、歌单、播放模式与收藏指令，以及 38 个常见车机应用中文别名启动。
   - `CoverFetch` 在中文环境、包含 CJK 字符或海外音乐库未命中时，自动回退国内音源封面抓取（iTunes CN / 网易云音乐）并缓存于 `cacheDir/covers/`。
4. **空气质量与绿净联动（`ChinaWeatherAir`）**：
   - 严格按照 **GB 3095-2012 / HJ 633-2012** 分段断点计算 IAQI / AQI 与等级标签（优 / 良 / 轻度污染 / 中度污染 / 重度污染 / 严重污染）。
   - 可选配置 **和风天气 Key（`qweather_key`）**；留空时自动回退 Open-Meteo 空气质量接口。
   - `Weather.Now` 附带 `pm25`、`aqi` 与 `aqiLabel`，并联动给出车内通风/绿净负离子建议。

---

## 四、内置 DSHGO 智能副驾与国内大模型渠道

在主界面 Dock / 设置中可快捷启动 **「DSHGO 智能副驾」** 与 **「比亚迪车控舱」**（另提供「360° 全景影像」「附近充电站」快捷按钮）。

### 运行模式
- **`embedded`（本机引擎）**：直接在车机端以 SSE 流式调用兼容 OpenAI 的大模型接口，完整支持 DeepSeek `reasoning_content` 折叠展示、多步工具调用与会话 JSONL 持久化（自动脱敏 `sk-...`、`Bearer ...`、`api_key=`）。
- **`offline`（离线直控）**：无需联网或 API Key，通过确定性中文意图引擎直接响应空调、座椅通风/加热、天窗、门锁、充电站导航、汽水音乐点歌、场景宏、胎压电量查询及 360 全景。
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

### 16 个车控与生态工具及三层安全门控（`DshGoSafetyGate`）
- **`SAFE_READ`**：`byd_query_vehicle_status`、`obd_diagnose_health(read)`、`dmi_energy_advisor`、`dmi_maintenance_manager(status)`、`china_weather_air` 等，任意车速自动允许。
- **`CABIN_ACTUATION`**：空调、座椅通风/加热、方向盘加热、绿净、驾驶模式、导航、媒体、场景宏（`极速降温` / `冬季暖车` / `雾霾绿净` / `长途保电` / `露营小憩`）。**当车速 > 60 km/h 时**，完全打开车窗或天窗会自动降级为透气微开（`ventilate`），布艺遮阳帘除外。
- **`HIGH_RISK`**：`byd_control_door_lock`、`obd_diagnose_health(action=clear_dtc)` / `obd_clear_dtc`。**当车速 > 1 km/h 时硬性拦截**；驻车停稳时必须弹出驾驶员确认卡片（60 秒超时默认拒绝 / 无确认通道 fail-closed）。

---

## 五、移动端 dsh-Go 蜂巢扫码与 MCP 配对

开启 **设置 → 车辆 → DSHGO 智能体运行时 → 启用 DSHGO 后台桥接服务** 后，内置 `DshGoBridgeServer` 默认监听 `127.0.0.1:18765`：
- `GET /dsh-go/v1/capabilities`：运行时能力与车型信息
- `GET /dsh-go/v1/contributions`：贡献视图列表（`byd.han.dmi/cockpit`）
- `GET /dsh-go/v1/views/byd.han.dmi/cockpit`：实时座舱 JSON 卡片视图
- `POST /dsh-go/v1/invoke`：通过 `DshGoSafetyGate` 执行指定工具
- `GET /api/dsh/v1/sessions`、`POST /api/dsh/v1/prompt`：会话列表与对话入口
- `POST /mcp`：标准 MCP JSON-RPC（`initialize`、`tools/list` 返回全部 16 个工具、`tools/call` 经安全门控执行）

如需手机端 `dsh-Go` 或局域网 MCP 客户端连接：
1. 开启 **「局域网配对（MCP / dsh-Go）」**（此时绑定 `0.0.0.0:18765` 并**强制校验恒定时间 Bearer 令牌**，无有效令牌返回 HTTP 401）。
2. 在 DSHGO 面板顶部点击配对二维码图标，使用手机扫码获取连接地址与令牌。
3. 可随时在设置中点击 **「桥接服务状态与令牌」** 轮换令牌。

---

## 六、独立 Go `dshgo-car-agent` ARM64 交叉编译与运行

仓库 `dshgo-runtime/` 目录下提供零外部依赖的 Go 1.24 独立车端智能体守护进程（同时兼容 HTTP、MCP HTTP、MCP Stdio 及代理转发到 Android 桥接服务）。

### 交叉编译 Android ARM64
```bash
cd dshgo-runtime
bash build-android-arm64.sh
file dist/dshgo-car-agent-android-arm64
```
产物位于 `dshgo-runtime/dist/dshgo-car-agent-android-arm64`（stripped `ELF 64-bit LSB pie executable, ARM aarch64`）。

### 常用运行方式
```bash
# 1) 离线直控守护进程（仅本机回环，免令牌）
./dshgo-car-agent-android-arm64 --listen 127.0.0.1:18766 --provider offline --trim 242

# 2) 连接 DeepSeek 并代理车控到 StradaOS Android 桥接服务（非回环监听强制要求 --auth-token）
export DEEPSEEK_API_KEY="sk-your-key"
./dshgo-car-agent-android-arm64 \
  --listen 0.0.0.0:18766 \
  --auth-token "$(openssl rand -hex 24)" \
  --provider deepseek \
  --model deepseek-chat \
  --android-bridge http://127.0.0.1:18765 \
  --trim 242

# 3) 单次命令行调用
./dshgo-car-agent-android-arm64 --provider offline --once "查询胎压和剩余电量"

# 4) MCP Stdio 模式（供桌面/IDE Agent 直连）
./dshgo-car-agent-android-arm64 --provider offline --mcp-stdio
```

运行测试与静态检查：
```bash
cd dshgo-runtime
go vet ./...
go test -v -race -timeout 60s ./...
```
