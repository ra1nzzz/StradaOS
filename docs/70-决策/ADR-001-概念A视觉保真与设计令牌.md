---
id: adr-001
title: ADR-001 概念 A 1:1 视觉保真、午夜蓝灰设计令牌与统一弹窗体系
type: adr
status: accepted
owner: hanspace-ui
updated_at: 2026-12-31
---

# ADR-001：概念 A 1:1 视觉保真、午夜蓝灰设计令牌与统一弹窗体系

返回：[项目知识库总索引](../INDEX.md) · 关联需求：[比亚迪汉车机产品合同](../20-需求/比亚迪汉车机产品合同.md)（`REQ-01`、`REQ-02`）

## 背景与问题

早期在功能扩展阶段，首页叠加了过多额外控件，且子面板、弹窗与设置抽屉混用了硬编码色值、Unicode Emoji 图标以及 Android 原生灰色 `AlertDialog`，导致座舱视觉割裂、违背方案 A Fluid Glass 极简玻璃质感。

## 决策

1. **首页零堆砌（Concept A 1:1 保真）**：`HanSpaceView`、`HanAiPilotCard`、`HanMapCard`、`HanMusicLyricsView` 严格遵循方案 A 构图与通透留白；全部扩展能力下沉至控制中心、宽屏 Left Navigation Rail 设置抽屉、可选布局预设与全局悬浮引擎。
2. **单一视觉令牌源（`HanDesignTokens`）**：午夜蓝灰暗色阶梯（`#0E1A2C` / `#111D2E` / `#18273B` / `#21334C` + `0x2A9CC8F5` 冷冰微光描边）与雪域昼间阶梯统一由 L0 `HanDesignTokens` 定义；颜色透明度合成统一收口至 `HanDesignTokens.withAlphaByte`。
3. **100% 矢量细线图标与零 Emoji**：全部功能图标由 `HanDockIcons` 矢量绘制，核心 UI 类严禁出现 Unicode Emoji。
4. **统一弹窗容器（`HanModalSheet`）**：所有确认对话框、长文本预览、参数编辑弹窗统一由 `HanModalSheet` 承载；HanSpace / BYD / DSHGO 63 类严禁引入或实例化原生 `AlertDialog`。

## 后果与防回归门禁

- **正向收益**：车机主界面与二级抽屉/弹层拥有一致的对比度（WCAG 2.1 AA ≥ 4.5:1）、≥ 48dp 车规触控热区和视觉气质。
- **自动化守卫**：`BydChinaDshGoTest` 校验 WCAG 对比度与核心 UI 零 Emoji；`ArchitectureGovernanceTest` 静态扫描 63 类确保零 `AlertDialog` 导入与构造。
