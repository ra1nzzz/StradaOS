---
id: adr-006-pure-hanspace-activity
title: ADR-006 独立 HanSpaceActivity、纯汉专版剥离与兼容快照模糊
type: canonical
status: accepted
owner: hanspace-architecture
updated_at: 2026-12-31
---

# ADR-006 独立 `HanSpaceActivity`、纯汉专版剥离与兼容快照模糊

返回：[项目知识库总索引](../INDEX.md) · 关联：[系统架构与分层依赖图](../10-架构/系统架构与分层依赖图.md) · [优化任务池与待决策项](../80-路线图/优化任务池与待决策项.md)

## 一、背景与产品拍板（2026-12-31）

完成 Wave 1–5 架构治理后，仓库中仍残留 101 个上游 StradaOS 通用类（59,710 行，其中单文件 `Main.java` 达 23,326 行）及 `-Phome` / `-Pplay` 多变体构建负担。同时，Android 12/13+ 商业模拟器（如应用宝 `Androws`）与部分非标准 GPU 在 `CristalLive` 硬件 `RenderEffect` 路径上存在潜在渲染偏差。

产品负责人于 2026-12-31 正式拍板以下三项架构决策：

- **`DEC-01` = 另起**：为比亚迪汉专版另起独立主宿主 `HanSpaceActivity`，彻底替代 23,326 行上游遗留 `Main.java`。
- **`DEC-02` = 剥离**：将仓库彻底专版化为纯 HanSpace 仓库，剥离 `-Phome` / `-Pplay` 变体、10 套非汉主题、传统 OBD-II（ELM327）、非比亚迪车机适配（FYT/HCN/Topway/NWD/Link/VideoCard）以及 Play 商店脚本。
- **`DEC-03` = 是**：暴露 Android 12/13+「兼容快照模糊（绕过 `RenderEffect`）」开关，并对已知商业模拟器默认自动降级，支持零重启热切换。

## 二、具体架构决策

### 1. DEC-01：独立 L5 组合根 `HanSpaceActivity`

- 新建 `HanSpaceActivity.java`（1,479 行，较 `Main.java` 23,326 行缩减 **93.7%**），承担全屏沉浸式、比亚迪 15.6" 旋转屏（`1920×1080 ↔ 1080×1920`）尺度计算、`HanSpaceView` + `LiveMapView` 舞台装配、BYD HAL / 高德 HUD / DSHGO / 媒体 / 天气 / 定位生命周期编排。
- 将全仓零散的 `Main.LIGHT` / `Main.MAP_LIGHT` / `Main.MAP_STYLE` / `Main.FONT` / `Main.RED` / `Main.BG` / `ObdDialogs.GOOD/AMBER/DANGER` / `Aurora.a` 运行时视觉状态统一收口至 L0 `HanDesignTokens`，维持 L0 零向上依赖纯洁性。
- `BootReceiver` 与 `NotifArt` 迁移至 `HanSpaceActivity`；`HanFloatingCapsuleService` 通过 `getLaunchIntentForPackage` 回到前台，避免与 `HanSpaceActivity` 形成 L5↔L4 循环依赖。
- 全仓实现零 `AlertDialog`（包含新增的大模型 / StepAudio 3 API 配置面板与驻车哨兵 Webhook 配置面板，均基于 `HanModalSheet` 原生实现）。

### 2. DEC-02：纯比亚迪汉专版彻底剥离

- **源码精简**：删除 `Main.java` 及 76 个上游遗留类（共 **77** 个 Java 文件）；将 `Cristal`、`Mirage`、`CarPhoto`、`MediaListener`、`MediaWatcher`、`NowPlaying`、`NotifArt`、`Guard` 精简为纯 HanSpace 基础设施；主仓从 **164 文件 / 98,853 行** 收敛至 **88 文件 / 52,311 行（净删 47.1%）**。
- **构建与目录精简**：`app/build.gradle` 彻底移除 `-Pplay` / `-Phome` / `TrialKey` / Google Billing / `hiddenapi` / `legacyRcJar`，收敛为单一权威 `com.stradaos.hanspace` 目标；移除 `app/src/{play,home,github,hiddenapi,legacy}`、`assets/{ic,obd,guide}`、`fastlane/`、`worker/`、`link/` 及 28 个 Play/OBD/上游主题脚本与工作流。
- **MCP 诊断契约兼容**：`DshGoCarBinder.diagnoseObd()` 从已删除的 ELM327 `Obd`/`DtcInfo` 平滑迁移至比亚迪原生 P 挡 11 模块只读诊断 `BydDiagnosticsManager`，保持与 `dshgo-runtime/` Go MCP 工具名零破坏。

### 3. DEC-03：Android 12/13+ 兼容快照模糊开关

- 在 L0 `HanPrefs` 登记权威键 `KEY_COMPAT_SNAPSHOT_BLUR = "hanspace_compat_snapshot_blur"`。
- 在 `HanThemeWorkshop` 提供纯函数检测 `isKnownCompatBlurDevice(...)`（识别 `androws`/`tencent`/`ranchu`/`goldfish`/`ttvm`/`vbox`/`nox`/`bluestacks` 等商业模拟器，不误伤真实比亚迪 DiLink 硬件），用户显式切换后始终优先遵守用户设置。
- 在 `Cristal.Stage` 提供纯决策函数 `shouldUseLiveBlur(sdkInt, compatSnapshotBlur)` 与零重启热切换 `setLiveBlur(boolean)`；同时在 `Cristal.Stage` 异常兜底与 `Glass` 附着/分离生命周期中彻底消除画布栈泄漏与死视图泄漏。
- 在设置中心「外观与悬浮窗」与「主题·壁纸·性能」双入口暴露 48dp 切换按钮及当前毛玻璃路径实时状态文案。

## 三、机器可执行防回归守卫

- `ArchitectureGovernanceTest` 升级：
  - 全仓范围（88 类）零 `AlertDialog` 断言；
  - 新增 `testPureHanSpaceSpecializationNoUpstreamLegacy` 永久阻断已剥离类、多变体目录与 `-Pplay`/`-Phome` 回归；
  - 63 类 HanSpace 子系统（含 `HanSpaceActivity`）保持 Tarjan SCC `== 0` 严格无环 DAG。
- `BydChinaDshGoTest` 新增 `testDec01Dec02Dec03PureHanSpaceAndCompatBlur`（覆盖 `smoothBearing`、内部导航转向箭头映射、DEC-03 决策矩阵、模拟器识别、原生 BYD 诊断委托）。
- 按 SemVer 2.0 规范递增主版本号：`3.4.0 (102)` → **`4.0.0 (103)`**。
