---
id: adr-004
title: ADR-004 SemVer 2.0 严格递增发版与 CI 字面量兼容契约
type: adr
status: accepted
owner: hanspace-release
updated_at: 2026-12-31
---

# ADR-004：SemVer 2.0 严格递增发版与 CI 字面量兼容契约

返回：[项目知识库总索引](../INDEX.md) · 关联：[发版流程与 SemVer 2.0 规范](../50-发布/发版流程与SemVer2规范.md)

## 背景与问题

在快速多轮打包调试期间，曾出现沿用相同版本号覆盖输出 APK 的情况，导致在本地模拟器或车机覆盖安装时难以区分新旧构建、甚至触发安装器缓存/版本识别混淆。同时，上游 `.github/workflows/release.yml` 与 `play.yml` 通过正则直接从 `app/build.gradle` 读取字面量 `versionName 'X.Y.Z'`。

## 决策

1. **严格 SemVer 2.0 约束**：在 `app/build.gradle` 构建配置期自动校验 `versionName` 必须符合 SemVer 2.0 正则（`MAJOR.MINOR.PATCH[-prerelease][+build]`），并且每次新交付 APK 必须同步递增 `versionName` 与单调递增 `versionCode`。
2. **标准递增任务 `bumpSemver`**：提供 `./gradlew bumpSemver -Pbump=patch|minor|major [-Ppre=...]`，以原地精准改写 `app/build.gradle` 中的字面量行，避免引入破坏上游 CI 正则的外部属性文件。
3. **UI 版本号动态读取**：`HanSystemSheets` 通过 `PackageManager.getPackageInfo(...)` 动态展示真实 `vX.Y.Z (versionCode)`，彻底消除源码硬编码版本号漂移。

## 后果与防回归门禁

- **正向收益**：每一个交付 APK 均具备全球唯一可追溯版本标识，且与 GitHub Actions 现有发布流水线 100% 兼容。
- **自动化守卫**：Gradle 配置阶段校验 + `BydChinaDshGoTest` SemVer 2.0 正则测试 + 发版 `aapt2` 验证。
