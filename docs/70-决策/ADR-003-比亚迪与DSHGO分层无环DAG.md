---
id: adr-003
title: ADR-003 比亚迪 HAL 与 DSHGO 分层无环 DAG 及组合根模式
type: adr
status: accepted
owner: hanspace-architecture
updated_at: 2026-12-31
---

# ADR-003：比亚迪 HAL 与 DSHGO 分层无环 DAG 及组合根模式

返回：[项目知识库总索引](../INDEX.md) · 关联：[系统架构与分层依赖图](../10-架构/系统架构与分层依赖图.md)

## 背景与问题

基线扫描（Tarjan 强连通分量分析）显示 HanSpace 63 个子系统类存在 **3 组循环依赖环（共 19 个类）**：
1. **BYD HAL 10 类大环**：`BydHal.readSnapshot()` 直接硬编码调用 `BydTripLedger`、`BydSentryTelemetry`、`BydBlindSpotController`、`BydAutomationEngine`，且 `BydHal`、`BydAutoServiceClient`、`BydShizukuBridge`、`BydCarActions` 之间互相引用座椅挡位、权限清单、错误码翻译与无障碍守卫开关。
2. **DSHGO 7 类环**：`DshGoVoiceEngine` 既定义语音模式常量供上层/配置层使用，又反向引用 `DshGoService.getRuntime()` 获取运行中的 `DshGoRuntime`。
3. **Theme 2 类环**：`HanThemeWorkshop` 反向引用视图层 `HanWallpaperView.MODE_LIVE_*`。

环状依赖导致多 Agent 无法独立修改单个子域，且难以编写隔离单测。

## 决策

1. **常量与纯函数下沉至 L0/L1**：
   - 壁纸模式归 L0 `HanPrefs.WALLPAPER_*`；
   - 语音模式常量与 `normalizeVoiceMode` 归 L1 `DshGoProviders`；
   - 座椅挡位、Shizuku 包名与 BYD 权限清单归 L1 `BydHanDmiProfile`；
   - 空调返回码说明 `describeAcReturnCode` 归 L0 `BydReflect`；
   - `isAccessibilityGuardEnabled` 归 L1 `BydAdbKeeper`。
2. **依赖倒置（Observer 模式 + 组合根）**：
   - `BydHal` 移除对 4 个下游服务的直接引用，暴露轻量 `SnapshotObserver` 观察者注册接口；
   - 新增 L5 组合根 `BydVehicleCoordinator.attach(Context)`，由 `Main.startByd()` 单点挂载 4 个领域观察者。
3. **运行时服务定位解环**：
   - `DshGoRuntime` 持有自身静态活跃引用（`setActive/getActive`），由 `DshGoService` 在生命周期中注册/注销；`DshGoVoiceEngine` 仅依赖下层 `DshGoRuntime`，不再反向导入 `DshGoService`。

## 后果与防回归门禁

- **实测结果**：Wave 3（`d284591`）后，全部 63 个 HanSpace / BYD / DSHGO / Cockpit / Whale / China 类收敛为 **0 个 SCC 循环、深度 0–10 的严格 DAG**，31/31 功能单测零回归。
- **自动化守卫**：`ArchitectureGovernanceTest` 每次执行 JUnit 均在源码上实时运行 Tarjan SCC 算法，一旦引入任何新循环依赖或 L0 向上引用立即失败。
