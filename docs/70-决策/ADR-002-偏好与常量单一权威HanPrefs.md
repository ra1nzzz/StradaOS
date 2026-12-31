---
id: adr-002
title: ADR-002 偏好文件、共享键与壁纸模式单一权威 HanPrefs
type: adr
status: accepted
owner: hanspace-architecture
updated_at: 2026-12-31
---

# ADR-002：偏好文件、共享键与壁纸模式单一权威 `HanPrefs`

返回：[项目知识库总索引](../INDEX.md) · 关联：[状态所有权与数据流地图](../10-架构/状态所有权与数据流地图.md)

## 背景与问题

在 Wave 2 之前，全仓有 **10 个独立业务类** 各自声明 `PREF_FILE = "launcher"`，并且跨模块共享偏好键与壁纸模式常量分散于 `HanWallpaperView`、`HanThemeWorkshop`、`CockpitLayoutSpec`、`DshGoProviders` 等上层视图/服务中，直接诱发 `HanThemeWorkshop ↔ HanWallpaperView` 循环依赖与键名漂移风险。

## 决策

1. 新建零向上依赖的 L0 纯基础类 `HanPrefs`（`app/src/main/java/com/stradaos/hanspace/HanPrefs.java`）。
2. 将 `"launcher"` 偏好文件名、安全访问器 `open(Context)` / `edit(Context)`、全部跨模块共享偏好键（`KEY_*`）以及规范壁纸模式常量（`WALLPAPER_*`）收口为唯一权威来源。
3. 全部 10 个既有 `PREF_FILE` 持有者与 4 个共享常量消费者在同一波次（`095d80d`）全部迁移引用 `HanPrefs`，同时保持 `PREF_FILE` 物理文件名仍为 `"launcher"`，实现 **100% 现有用户数据向后兼容**。

## 后果与防回归门禁

- **Deletion Test**：若删去 `HanPrefs`，字面量 `"launcher"` 与跨模块常量会立刻重新扩散并重建视图↔配置循环依赖；因此 `HanPrefs` 是真深度窄接口。
- **自动化守卫**：`ArchitectureGovernanceTest` 强制断言 L0 `HanPrefs` 零向上依赖，且全仓仅允许 `HanPrefs.java` 定义字面量 `PREF_FILE = "launcher"`。
