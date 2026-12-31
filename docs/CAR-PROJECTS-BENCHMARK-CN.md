# 16 组（28 个）比亚迪 DiLink 与全球/中国车机开源项目深度横评与架构借鉴报告

> 📌 **权威知识库入口**：本文档保留为净室调研与开源许可证合规基线；最新项目状态、架构分层与工程规范请见 [项目知识库总索引](INDEX.md) 与 [工程规范与并行协作契约](30-开发/工程规范与并行协作契约.md)。

> **调研基准日期**：2026-12-26（所有星标数、语言、许可证、分支、包名、广播动作、阈值与公式均通过只读 `gh api` 源码查证）。
> **目标车型与平台**：2022 款比亚迪汉 DM-i（121KM / 242KM，中国大陆版，DiLink 4.0，15.6 英寸可旋转 Pad `1920×1080`，Android 10 / API 29）。
> **StradaOS 工程边界**：Android Java 8（`minSdk 16` / GitHub `targetSdk 28` / Play `minSdk 23, targetSdk 36`）+ Go 1.24 零外部依赖伴生守护进程 `dshgo-runtime/`（v1.1.0，20 工具 / 3 视图）；**全程严禁 `FakeContext`、`PermissionBypassContext`、`BydPermissionContext`、包名伪造、逆向闭源或绕过任何权限校验**。

---

## 一、执行摘要

本报告系统性对比了 **A 组 10 组（17 个）比亚迪 DiLink / 比亚迪车控生态项目** 与 **B 组 6 组（11 个）全球及中国主流车机 / 互联开源项目**，共 **16 组、28 个仓库**。

核心结论如下：
1. **许可证分层清晰，决定复用方式**：
   - **GPL-3.0 兼容可直接借鉴设计或适配移植**：`Overdrive-release(-cn)`（MIT）、`hass-byd-vehicle` / `pyBYD`（MIT）、`commaai/openpilot`（MIT）、`BimmerGestalt/AAIdrive`（MIT）、`YouTH996/youth-ui`（Apache-2.0）、`3freet/BYD-Assistant-NG`（GPL-3.0）、`jasoisjaso/byd-nag-killer`（GPL-3.0）、`shihabal3amri/DiPlay`（GPL-3.0）、`PimpinPumpkin/Vela`（GPL-3.0）、`opencardev/crankshaft`（GPL-3.0）。
   - **仅做净室协议/数学规律研究（严禁拷贝源码与图标）**：`AndyShaman/BYDMate`（PolyForm Noncommercial 1.0.0）、`angoikon/byd-trip-stats`（BSL-1.1，2030-03-08 才转为 MIT）、`DiAuto` / `byd-hud` / `byd-turnsignal-cameraview` / `open-headunit` / `teslamate` / `Gearslip`（AGPL-3.0）、`wheregoes/*` / `XuMaoyin/ddmusic` / `openauto` / `openlauncher`（无根目录标准许可证或仅 README 徽章）。
   - **彻底跳过**：`UnrealSalty/Strike`（闭源 EULA §2–3 明确禁止逆向与衍生实现）、`flydoos/BYDCarHelper`（无源码且 2024-10-16 因厂商投诉停更）。
2. **DiLink 4.0（2022 汉 DM-i 中国版）最关键的平台陷阱**：
   - **Android 版本无法区分 DiLink 3 与 DiLink 4**（两者均为 Android 10 / API 29）；`BYDAutoFeatureIds` 中 2,291/3,219 个常量会随 `sys.car.protocol`（经典 CAN / CAN-FD / Toyota）变化，必须按字段名动态解析。
   - **DiLink 3 的 `AutoContainer`（16/17/18/39）代码绝不可发往 DiLink 4**；DiLink 4 仪表视频投射使用 `com.xdja.containerservice` 提供的 `fission_bg_xdjaVirtualSurface`（1920×720）。
   - **`com.byd.clusterdebug` 独立 HUD 广播（`byd.hud.NAVIGATION`）仅适配 DiLink 5.1**（版本 `10601004` + 固定 SHA-256 签名），在 2022 汉 DM-i DiLink 4.0 上应优先走 `AUTONAVI_STANDARD_BROADCAST_SEND`（`com.byd.amapservice` / `com.example.amapservice`）。
   - **`com.byd.vehiclesettings` 内的 `UnsupportActivity` 劫持了约 60 个标准 `android.settings.*` Intent**，调用 `startActivity` 虽“成功”却只显示“多媒体系统不支持此操作”。
3. **本轮（v1.1.0）已在 StradaOS 中落地的核心能力**：
   - `ChinaLunar`（1900–2100 农历/干支/生肖/24 节气/节假日）
   - `ChinaCarMedia` 增强（`.lrc` 同步歌词解析与二分检索 + 酷我车机 `cn.kuwo.kwmusiccar` 11 个标准广播动作，拒绝伪造包名）
   - `ChinaCarNav` 增强（`NEW_ICON`、`CAMERA_SPEED`、`CAMERA_DIST`、`DRIVE_WAYS`/`LANE_INFO`、`ETA_TEXT`、`ROUNG_ABOUT_NUM` 扩展 HUD 模型）
   - `BydTripLedger`（`P->D/R->P` 行程、充电与 LFP 月度校准、驻车掉电 `%/day`、实测折算纯电续航 vs 表显、近 50km 与 7 日趋势）
   - `BydSentryTelemetry`（12V `12.2V` 预警 / `11.8V` 或 `SOC < 15%` 锁存断电、零流量本地驻车哨兵、企微/钉钉/飞书/HA/ABRP 报文构建与严格 SSRF 校验）
   - `BydCabinAutomation`（电瓶健康门控的上电自动座椅温控/方向盘加热/PM2.5 绿净 + 30 分钟冷却）
   - `BydCarActions`（18 个已验证互联接收端包名探测、Android 7+ / DiLink 导航+音乐一键分屏）
   - Android Java 与 Go 1.24 `dshgo-runtime` 全面对齐至 **v1.1.0 / 20 个 MCP 工具 / 3 个贡献视图**（`cockpit`、`trips`、`sentry`），并在 `split_screen` 增加 `> 30 km/h` 硬拦截安全规则。

---

## 二、16 组（28 个仓库）全景对比矩阵

| 组号 | 仓库 | Stars | 语言 | 许可证与兼容性 | 平台 / DiLink | 核心强项 | 2022 汉 DM-i 中国版局限 |
|---:|---|---:|---|---|---|---|---|
| 1 | `shihabal3amri/DiAuto` | 629 | Kotlin | `AGPL-3.0`（仅协议借鉴） | Android Auto 车机（`minSdk 16`，D3/D5.1） | A2DP 音频焦点防自暂停、HUD/仪表广播、方向盘 312 键 | 国内缺 GMS/AA 环境；含 NC 图标不可拷贝 |
| 2 | `AndyShaman/BYDMate` | 620 | Kotlin | `PolyForm NC 1.0.0`（禁拷代码/图标） | DiLink 3/4/5/5.1/UI7，含汉与 DM-i | 25km/3km 能耗滞回、1/3+2/3 分屏、`DEV=1007` HUD FID | 俄语/Yandex 主导；NC 许可不兼容 GPL-3.0 |
| 3 | `UnrealSalty/Strike` | 534 | 无源码 | 闭源 EULA（**彻底跳过**） | D3/4/5/100/300（需本地 ADB 5555） | 哨兵/行车记录概念与低电暂停策略 | 闭源且 EULA 禁止借鉴重建；依赖 Cloudflare/zrok |
| 4a | `yash-srivastava/Overdrive-release` | 523 | Java | `MIT`（兼容） | DiLink 3/4/5（`minSdk 28`） | `BatteryPowerData`、`Di5KeepAliveVoltageGuard`、`SocCutoffMonitor` | 后台守护依赖 `app_process` + `PermissionBypassContext` |
| 4b | `komes2018/Overdrive-release-cn` | 43 | Java | `MIT`（兼容） | DiLink 3/4/5 中国版 | 企微/钉钉/飞书直推、零轮询 `ParkingDrainTracker`、HA MQTT | 同样包含禁止采用的绕过上下文与强杀导航/酷我逻辑 |
| 5a | `jkaberg/hass-byd-vehicle` | 365 | Python | `MIT`（兼容） | HA 云轮询集成 | 完整 11 平台实体命名与能力门控 | **无中国大陆服务器**；高频轮询每小时耗电约 0.1 kWh |
| 5b | `jkaberg/pyBYD` | 142 | Python | `MIT`（兼容） | Python 3.11+ 客户端 | `-129` 哨兵值、`ChargingState=15`、反向座椅指令枚举 | 仅海外节点；需 Bangcle 云加密 |
| 6 | `flydoos/BYDCarHelper` | 298 | 无源码 | `MulanPSL-2.0`（已停更） | Windows `.NET` + PC 微信 | 近 50km vs 累计能耗、7 日趋势、**`oilXh=-1` ≥1000km bug** | 2024-10-16 厂商投诉停更；微信注入路线不可取 |
| 7 | `angoikon/byd-trip-stats` | 109 | Kotlin | `BSL-1.1`（2030 前不兼容） | D3/D5/D100（`minSdk 29`） | 滚动 Wh/km 实测续航、防 GPS 漂移、`R` 挡隐藏浮窗 | BSL-1.1 限制商业/衍生复用；依赖 `com.byd.data.collect` |
| 8a | `wheregoes/byd-dolphin-hacking` | 92 | Java/Docs | 无标准许可证（仅事实参考） | DiLink 3.0 Android 10 | `DiCarServer` 架构、145 个权限清单、Han 外置扬声器说明 | 仅海豚实测，无 DM-i 验证 |
| 8b | `wheregoes/byd-apps` | 67 | Java | 无标准许可证（**拒绝绕过**） | DiLink 3.0 Android 10 | `MY_PACKAGE_REPLACED` 独立过滤器、`SET_SECURE` 锁状态坑 | 依赖被 StradaOS 严禁的 `BydPermissionContext` |
| 9a | `sunlixWhyNotAvailable/byd-turnsignal-cameraview` | 58 | Java | `AGPL-3.0`（仅策略借鉴） | DiLink 5.0（海狮 07 实测） | `500ms` 失效保护与超速即关策略、`KEYCODE_AUTO_*` 反射 | DiLink 4.0 未验证；含本地 ADB 工作线程 |
| 9b | `sunlixWhyNotAvailable/byd-hud` | 41 | Java | `AGPL-3.0`（仅协议借鉴） | DiLink 5.0（海狮 07 / 腾势 N9） | SOME/IP 主题 ID、百度/高德车道 FID、`30011` 仪表协议 | 目标为 Google Maps/Waze；DiLink 4 可能无 SOME/IP |
| 10a | `3freet/BYD-Assistant-NG` | 34 | Kotlin | `GPL-3.0`（兼容） | DiLink 3/4/5（`minSdk 24`） | **`BYDAutoFeatureIds` 动态名解析**、320/328 语音键、自启动 Intent | 依赖 Gemini Live（国内受限） |
| 10b | `jasoisjaso/byd-nag-killer` | 42 | Java | `GPL-3.0`（兼容） | DiLink 5 / Shark 6 / 海狮 07 | 纯 Java `Seats`（`16/24°C` + 反向读写）、`0x30200000` 分屏 | `ts-framework.jar` 常量解析仅适用 DiLink 5 |
| 10c | `YouTH996/youth-ui` | 18 | Java | `Apache-2.0`（兼容） | 中国区 DiLink 桌面 | 离线农历、灵动岛歌词级联、TCP `9010` 投屏、三栏布局 | `adblib` 回退与非官方歌词接口波动；`minSdk 25` |
| 10d | `XuMaoyin/ddmusic` | 11 | Java | 无标准许可证（仅协议参考） | 中国区 DiLink 小迪白名单 | 11 个酷我旧动作、8 个 `AUTOVOICE_*`、`<=96B` UTF-16LE 仪表曲名 | v1.0.19+ 伪造网易云包名（**严禁效仿**） |
| 11 | `commaai/openpilot` | 66,828 | Python | `MIT`（兼容） | Linux / 专用硬件 | 行车/驻车 UI 复杂度门控、优先级告警队列、12V LPF + 热迟滞 | 专用硬件功耗测量 API，安卓车机无直接电流读数 |
| 12 | `shihabal3amri/DiPlay` | 15,013 | Kotlin | `GPL-3.0`（兼容） | Android & DiLink 3/4/5/5.1 | `duckAudio` 会话防卡死、PCM dB 缩放、光感夜间模式、`EMBED_MAP` | CarPlay 配件私钥风险不可搬运；`minSdk 24` |
| 13 | `teslamate-org/teslamate` | 9,452 | Elixir/Rust | `AGPL-3.0`（仅公式借鉴） | 服务端 Postgres/Grafana | `GenStateMachine`、假唤醒探测、冷天 LFP 掉电保护、充电效率 | 面向特斯拉云 API；需改写为 DM-i 双能源本地状态机 |
| 14a | `andreknieriem/open-headunit` | 4,009 | Kotlin/C++ | `AGPL-3.0`（仅模式借鉴） | 通用车机（**同 `minSdk 16`**） | 全量接收端 `<queries>`、GAL 蓝牙防解绑、`APP_REV_DATA` 帧 | 依赖 GMS AA；旧版 `APP_REV_DATA` 需在汉上实测 |
| 14b | `f1xpl/openauto` | 2,954 | C++ | 无根目录 LICENSE（GPLv3+ 头） | Linux / 树莓派 | AA 通道拆分与旋钮滚动输入过滤 | 2024 年后上游趋于静止，面向桌面 Linux |
| 14c | `opencardev/crankshaft` | 2,709 | Python | `GPL-3.0`（兼容） | 树莓派 OS | **ADR-0001 核心/客户端严格解耦**（契合 Java ↔ Go 分离） | 非 Android 生态 |
| 15 | `PimpinPumpkin/Vela` | 3,156 | Kotlin | `GPL-3.0`（兼容） | 无 GMS 导航（`minSdk 26`） | 零 GMS 隐私清单、gzip TSV + `0.1°` 空间网格测速眼、车道箭头图 | 上游数据偏欧美且 WGS-84；国内需高德/GCJ-02 镜像 |
| 16a | `BimmerGestalt/AAIdrive` | 750 | Kotlin | `MIT`（兼容） | 宝马 iDrive 手机端桥接 | `CDS_normal`/`CDS_personal` 权限分级、动态媒体发现 | iDrive 协议不适用于 DiLink |
| 16b | `twinksoftware/Gearslip` | 601 | Kotlin | `AGPL-3.0`（仅协议借鉴） | Android 12+ 手机端 AA 替代 | `IMapVoice.aidl` 语音通道仲裁、旋钮焦点环 | `minSdk 31`；未列出 BYD 汉 DM-i |
| 16c | `tanzhiping01/CarMode` | 456 | 闭源发布 | 仓库 `GPL-3.0`（源码未公开） | Android 13+/iOS 16.4+ | 浏览器 H.264/MSE 投屏（端口 `8787`）、国内手机互联生态矩阵 | 源码不公开无法审计；端口可能被安全软件拦截 |
| 16d | `dw2lam/openlauncher` | 270 | Kotlin | 无根目录 LICENSE（徽章 MIT） | 通用车机（`minSdk 21`） | 离线天文日出日落（`90.833°`）、`getInstalledApplications(0)`、`sessionToken` 去重 | 缺 BYD HAL 与国内接收端目录 |

---

## 三、分组核心技术拆解

### A 组（1–10）：比亚迪 DiLink 与车控生态
1. **`DiAuto`**：针对 AOSP `A2dpSinkStreamHandler` 在失去音频焦点时向手机回发 AVRCP `PAUSE` 的死循环，设计 `PlaybackFocusPolicy`；并明确指出 DiLink 3/4 `AUTONAVI_STANDARD_BROADCAST_SEND` 需将 `0–9m` 距离钳位至 `>= 10m` 避免仪表显示乱码/“现在”。
2. **`BYDMate`**：揭示比亚迪原厂能耗表偏低 10–30%，用 `25 km` 滚动基线对比 `3 km` 短窗口（`0.90/1.10` 进入、`0.95/1.05` 退出、`30s` 防抖）；同时完整记录 `START_IVI_PRIMARY`/`SECOND`（`0x18033000`, `450ms` 间隔）、`toggleSplitScreen`（`600ms`）与 `DEV=1007` 仪表 CAN FID（`1139806224` 等）。
3. **`Strike`**：闭源产品，仅作为风险警示记录；其 EULA 明确禁止任何形式的衍生复用。
4. **`Overdrive-release` & `Overdrive-release-cn`（MIT）**：给出最具工程价值的 **12V + 高压双保险阈值**：`BatteryPowerData`（有效 `9.0–16.0V`、预警 `<11.5V`、严重 `<10.5V`）、`BatteryVoltageMonitorV2`（`>12.5V` 允许休眠、`<=12.0V` 唤醒补电）、`Di5KeepAliveVoltageGuard`（**`11.8V` 连续 3 样本、120s 过期、锁存防虚电反弹**）、`SocCutoffMonitor`（`10%` + `60s` 宽限）。中国版 Fork 提供了无需代理的企微/钉钉/飞书 Webhook 格式与零轮询 `ParkingDrainTracker`（最小停放 `120s`）。
5. **`hass-byd-vehicle` & `pyBYD`（MIT）**：虽无中国大陆云节点且轮询耗电，但沉淀了最干净的字段规范（车内温度 `-129` 哨兵、`ChargingState=15` 误命名陷阱、座椅读取 `1/2/3` 与写入 `3/2/1` 反转规律）。
6. **`BYDCarHelper`**：记录了中国版 DM-i 经典痛点——近 50km 能耗与累计能耗拆分、7 日曲线趋势、充电免打扰推送，以及**燃油续航 `>= 1000 km` 时返回 `oilXh = -1` 的接口 Bug**。
7. **`byd-trip-stats`**：展示了 PHEV 滚动 `10/100/500 km` `Wh/km` 折算真实纯电续航（20 km 坐标下限）、`P` 挡屏蔽室内 GPS 漂移（解决 6.9 km/h 假行程）、DiLink 5 `getTotalMileageValue()` 由 `int` 漂移为 `float` 的兼容性坑，以及 **`R` 挡强制隐藏浮窗**以防遮挡倒车影像。
8. **`byd-dolphin-hacking` & `byd-apps`**：梳理了 `com.byd.car.server` 与 145 项 `BYDAUTO_*` 权限；揭示了两个极具价值的工程细节——`MY_PACKAGE_REPLACED` 必须置于不含 `CATEGORY_DEFAULT` 的独立 `<intent-filter>` 中，以及锁状态须判断 `>= SET_SECURE` 而非 `== 1`。
9. **`byd-turnsignal-cameraview` & `byd-hud`**：给出 `500ms` 速度过期 + 超速立即关闭盲区触发的硬安全策略，完整记录 `com.ts.car.someip.service` 主题 ID（`0x000B010A00010000L`, `0x4010a00018001L..3L`）、`HudRoadPayload` 字段与 `427_827_416` 车道 FID，以及 `312` 键在不同车型上分别对应语音长按与 `304` 的分歧。
10. **生态四件套（`BYD-Assistant-NG`, `byd-nag-killer`, `youth-ui`, `ddmusic`）**：
    - `BYD-Assistant-NG`（GPL-3.0）：**DiLink 4.0 最关键发现**——`BYDAutoFeatureIds` 动态字段名解析与 `android.intent.action.BYD_APPSTARTMANAGEMENT`，以及方向盘语音键 `320`（短按）/ `328`（长按）。
    - `byd-nag-killer`（GPL-3.0）：纯 Java 的 `Seats` 温控（`16/24°C`、读 `1-3`/写 `3-1` 反转）与 `--windowingMode 3|4 -f 0x30200000` 分屏参数及 `phoneOnScreen()` 互联让位判断。
    - `youth-ui`（Apache-2.0）：纯 Java 离线农历 `1900–2100`、QQ/网易云/汽水歌词级联抓取、灵动岛跑马灯、TCP `9010`（`_youthcast._tcp`）投屏瓷贴与仅在空调/360 前台接管方向盘的克制设计。
    - `ddmusic`：完整考证了酷我车机 `cn.kuwo.kwmusiccar` 的 11 个 `cn.kuwo.kwmusicauto.action.*` 动作与小迪 8 个 `AUTOVOICE_*` 动作，以及 `.lrc` 时间轴解析和 `<= 96B` UTF-16LE 仪表曲名规则。

### B 组（11–16）：全球与中国主流车机开源项目
11. **`openpilot`（MIT）**：以 `MainState`（`HOME`/`SETTINGS`/`ONROAD`）自动简化行车界面；`AlertManager` 按 `(priority 0..5, start_frame)` 裁决并发告警；`power_monitoring.py` 给出 12V LPF（`k=0.011`, `τ≈45s`）、`VBATT_PAUSE_CHARGING = 11.8V`、驻车 `300s` 宽限、`60s` 低压防抖与 `75°C` 驻车高温门控。
12. **`DiPlay`（GPL-3.0）**：独立验证了 DiLink 4.0 上的 `fission_bg_xdjaVirtualSurface`（1920×720）、`UnsupportActivity` 诱饵陷阱、`duckAudio` 会话防永久压音、`10^(db/20)` PCM 音量缩放、`CarPlayNightMode`（`30 lux`, `2s` 防抖, `18:00–06:00`）与 `com.shihab.diplay.action.EMBED_MAP` IPC。
13. **`teslamate`**：严密的车辆有限状态机（`pre_online_check` 区分假唤醒、`can_fall_asleep` 阻塞器、单调时间戳保护），以及带低温可用容量保护的驻车掉电查询（派生 `%/day = ΔSoC / (Δt_s / 86400)`）和充电效率公式 `LEAST(added / NULLIF(used, 0), 1.0) * 100`。
14. **`open-headunit` / `openauto` / `crankshaft`**：`open-headunit` 同为 `minSdk 16` 工程标杆，提供最全的车机接收端 `<queries>` 清单、GAL 蓝牙防解绑校验及旧款 `APP_REV_DATA` 面板帧解码；`crankshaft` 的 ADR-0001 从架构上背书了 StradaOS Java UI 与 Go 1.24 `dshgo-runtime` 的 HTTP/MCP 进程解耦。
15. **`Vela`（GPL-3.0）**：无 GMS 零追踪架构范本；`FlockCameras.kt` 用 gzip TSV + 扁平原始数组 + `0.1°` 空间哈希网格 + 朝向角过滤实现毫秒级离线电子眼查询；`PRIVACY.md` 外网端点清单值得 StradaOS 长期维护。
16. **`AAIdrive` / `Gearslip` / `CarMode` / `openlauncher`**：提炼出 `CDS_normal`/`CDS_personal` 数据分级、`IMapVoice.aidl` 单通道语音仲裁、国内手机互联生态矩阵（避免占用 `8787` 端口）、`getInstalledApplications(0)` 隐藏接收端发现、`MediaSession.Token` 去重与离线太阳天顶角 `90.833°` 日出日落计算。

---

## 四、明确拒绝的反模式与平台陷阱

| 反模式 / 陷阱 | 来源 | 风险与拒绝原因 | StradaOS 正确做法 |
|---|---|---|---|
| `FakeContext` / `BydPermissionContext` / `PermissionBypassContext` | `wheregoes/byd-apps`、`Overdrive` 守护进程 | 覆写 `checkPermission`/`enforcePermission` 伪造授权，违反安全与合规底线 | 仅使用真实 `ApplicationContext` 反射调用；无权限时优雅降级并展示 ADB 授权向导与演示沙盒 |
| 伪造 `applicationId = "com.netease.cloudmusic.iot"` | `XuMaoyin/ddmusic` v1.0.19+ | 冒充网易云物联网包名蹭小迪白名单，冲突真实应用且违背合规原则 | 保持 `com.stradaos.launcher` 合法包名，通过标准 `MEDIA_BUTTON` 与酷我车机广播合法联动 |
| 隐式 `startActivity(android.settings.*)` 盲目跳转 | `DiPlay` 实测文档 | BYD `com.byd.vehiclesettings` 拦截 ~60 个设置 Action 弹“不支持”，但调用返回成功 | 优先显式 `ComponentName` 并用 `resolveActivity` 过滤 `UnsupportActivity` 诱饵 |
| 在 DiLink 4.0 上发送 DiLink 3 `AutoContainer` 指令（16/17/18/39） | `DiPlay` 文档 | 会破坏 DiLink 4 原生仪表投射 | 绝不发送硬编码 `AutoContainer` 绑定指令；DiLink 4 优先使用 AMap 标准广播 |
| 无条件抢占方向盘键码 `312` | `DiAuto` vs `byd-turnsignal` 实测冲突 | DiLink 3 为语音长按，DiLink 5 映射为 `304`，强抢会破坏原车按键 | 仅响应已验证的 `320`/`328` 与系统语音键（231/219/84），保留 `312`、返回与媒体键不动 |
| 未验证 Webhook URL 直接 POST | 通用 SSRF 风险 | 大模型工具若接受任意 `url` 可被诱导访问 `127.0.0.1`/`169.254.169.254` 或明文外泄 | Tool Schema 禁止 `url` 参数并在运行时剥离；仅读 `SharedPreferences` 经 `isAllowedWebhookUrl` 校验（公网强制 HTTPS、HTTP 仅限 RFC1918 私网、拒绝回环/元数据/凭据 URL） |
| 直接拷贝 PolyForm NC / BSL-1.1 / 闭源 EULA / AGPL 代码与图标 | `Strike`、`BYDMate`、`byd-trip-stats` 等 | 许可证不兼容或违法 | 所有借鉴均按协议/公式规格做纯 Java 8 / Go 1.24 净室实现 |
| 依赖海外云轮询（`pyBYD`）或 PC 微信注入（`BYDCarHelper`） | `pyBYD`、`BYDCarHelper` | 国内无海外节点、高频耗电、已停更合规风险高 | 全部状态基于车机本地 HAL/演示沙盒采集，零云端轮询 |

---

## 五、借鉴成果 → StradaOS 实现映射表（v1.1.0）

| 借鉴来源 | 借鉴模式 / 规则 | StradaOS Android Java 8 落地 | Go 1.24 `dshgo-runtime` 落地 | DSHGO MCP 工具 / 视图 |
|---|---|---|---|---|
| `YouTH996/youth-ui` | 1900–2100 离线农历/节气/节日 | `ChinaLunar.java` + `BydCockpitPanel` 头部徽章 | — | 面板头部实时展示 |
| `XuMaoyin/ddmusic` + `DiAuto` | `.lrc` 歌词解析（偏移/多时间戳/二分）+ 酷我 11 个 `kwmusicauto` 动作 | `ChinaCarMedia.java`（`parseLrc`, `findActiveLyricLine`, `buildKuwoPlayIntent`, `sendKuwoControlBroadcast`） | — | `china_play_music` / `car_media_control` |
| `byd-hud` + `BYDMate` + `Vela` | `NEW_ICON`、`ROUNG_ABOUT_NUM`、`CAMERA_SPEED/DIST`、`DRIVE_WAYS`、`ETA_TEXT` | `ChinaCarNav.java`（扩展 `HudState` + `mapAutoNaviIconToArrow` + `toJson`） | — | `china_navigate` |
| `BYDMate` + `byd-trip-stats` + `teslamate` + `BYDCarHelper` | `P->D/R->P` 行程过滤、充电/LFP 校准、驻车掉电 `%/day`、滚动能耗与实测续航、7 日趋势 | `BydTripLedger.java` + `BydHal.readSnapshot` 挂钩 + `BydCockpitPanel` Tab 4 | `carbridge/bridge.go`（`byd_trip_energy_ledger` + `/views/byd.han.dmi/trips`） | `byd_trip_energy_ledger` + `byd.han.dmi/trips` |
| `Overdrive-release-cn` + `openpilot` + `BYDCarHelper` | `12.2V` 预警 / `11.8V` 锁存断电、SOC `15%`、本地哨兵异常、企微/钉钉/飞书/HA/ABRP 推送与 SSRF 防护 | `BydSentryTelemetry.java` + `Main.java`（masked & validated URL）+ `BydCockpitPanel` Tab 4 | `carbridge/bridge.go`（`byd_sentry_guardian`, `byd_telemetry_push`, `/views/byd.han.dmi/sentry`） | `byd_sentry_guardian`、`byd_telemetry_push` + `byd.han.dmi/sentry` |
| `BYDMate` + `byd-nag-killer` + `openpilot` | 电瓶健康门控的上电座椅温控/方向盘加热/PM2.5 自动绿净、30min 冷却 | `BydCabinAutomation.java` + `DshGoCarBinder.updateEnvironment` + `Main.java` 设置开关 | — | 座舱智能自动化 |
| `BYD-Assistant-NG` + `DiAuto` | 方向盘 `320`/`328` 与系统 `231/219/84` 语音呼出 AI（保留 `312` 不动） | `Main.java` `onKeyDown(...)` + `byd_sw_voice` 设置开关 | — | 唤醒 `DshGoPanel` |
| `DiPlay` + `open-headunit` + `BYDMate` + `byd-nag-killer` | 18 个互联接收端包名清单（含 `com.shihab.diplay`, `com.andrerinas.headunitrevived`, `com.huawei.hicar`, `com.baidu.carlifevehicle`, `com.carlink.car`）+ 分屏启动 + `>30km/h` 安全拦截 | `BydCarActions.java` + `play/AndroidManifest.xml` `<queries>` + `DshGoSafetyGate.java` + `BydCockpitPanel` Tab 4 | `harness/safety.go` + `carbridge/bridge.go`（`byd_split_interconnect`） | `byd_split_interconnect` |
| `crankshaft` ADR-0001 | 核心/客户端严格进程与版本契约解耦 | `DshGoBridgeServer.java`（v1.1.0, 3 视图）+ `DshGoVehicleTools.java`（20 工具） | `dshgo-runtime/`（v1.1.0, 20 工具, 3 视图, 零外部依赖） | `/dsh-go/v1/*` + `/mcp` |
