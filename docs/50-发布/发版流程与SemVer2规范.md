---
id: rel-semver-process
title: 发版流程与 SemVer 2.0 规范
type: canonical
status: active
owner: hanspace-release
updated_at: 2026-12-31
---

# 发版流程与 SemVer 2.0 规范

返回：[项目知识库总索引](../INDEX.md) · 相关决策：[ADR-004 SemVer 2.0 严格发版机制](../70-决策/ADR-004-SemVer2严格发版机制.md)

## 一、SemVer 2.0 强制规则

1. **禁止同版本重复打包**：凡代码、资源、UI 或打包配置发生变化后重新发布 APK，**必须递增** `versionName`（严格遵循 `MAJOR.MINOR.PATCH[-prerelease][+build]`）并**单调递增** `versionCode`。
2. **版本语义定义**：
   - `MAJOR`：破坏性包名/存储/架构不兼容变更（如 `3.0.0` 迁移至 `com.stradaos.hanspace`、`4.0.0` 彻底剥离 `-Phome`/`-Pplay`/非汉主题/OBD 并启用独立 `HanSpaceActivity`）。
   - `MINOR`：向后兼容的新增能力、重大架构治理里程碑或模块重构（如 `3.3.0`、`3.4.0`）。
   - `PATCH`：缺陷修复、实机仿真微调或文档同步打包（如 `3.3.1`）。
3. **CI 字面量契约**：`app/build.gradle` 中必须保持直接字面量格式：
   - `versionCode <整数>`
   - `versionName '<X.Y.Z>'`
   因为 `.github/workflows/release.yml` 直接正则提取该字面量。

## 二、标准发版步骤

1. **递增版本**：
   ```bash
   ./gradlew bumpSemver -Pbump=patch   # 或 minor / major，可选 -Ppre=rc.1
   ```
2. **同步更新知识库**：更新 [当前状态](../00-项目/当前状态.md) 与本页发版记录表，确保代码版本与文档版本完全一致。
3. **全门禁验证**：
   - `./gradlew testDebugUnitTest assembleRelease`
   - `python3 .github/scripts/i18n_check.py`
   - `python3 <skill>/scripts/audit_knowledge_base.py docs`
   - `cd dshgo-runtime && go test ./...`
4. **APK 产物核验（`aapt2`）**：
   - 核验 `package: name='com.stradaos.hanspace'`、`versionCode`、`versionName`；
   - 核验 `AndroidManifest.xml` 无 `android.intent.category.HOME`；
   - 核验单 `classes.dex` 与核心静态资源完整。
5. **实机仿真视觉回归**：安装新版本 APK 至 API 29 `1920×1080` AVD，确认设置中心动态徽章显示新 `vX.Y.Z (versionCode)` 且核心界面无回归。

## 三、近期发版证据链

| 版本 | `versionCode` | 对应 Git Commit / Tree | 产物文件名 | 验证状态 |
| :--- | ---: | :--- | :--- | :--- |
| `3.2.0` | 99 | `6d90654e4478` / tree `7674be86fd07` | `HanSpace-3.2.0.apk` | `origin/main` 方案 A 1:1 视觉保真基线 |
| `3.3.1` | 101 | `f513dc8ab649` / tree `92871e5553bb` | `HanSpace-3.3.1.apk` | API 29 11 项仿真修复 + SemVer 2.0 引入；本地工作区已验证 |
| `3.4.0` | 102 | `fde5821` | `HanSpace-3.4.0.apk`（3.77 MB） | 40/40 JUnit（含 `ArchitectureGovernanceTest`）、`i18n_check` 0 错、`audit_knowledge_base` 0 issues、`aapt2` 与 API 29 五屏仿真零崩溃已验证 |
| `4.0.0` | 103 | `refactor/arch-governance`（`0709083` → `ebdcfe3` → `70326f2`） | `HanSpace-4.0.0.apk`（2.98 MB / 3,126,815 bytes） | DEC-01 独立 `HanSpaceActivity` + DEC-02 纯汉专版剥离（净删 77 类 / 55,051 行，APK 瘦身 20.9%）+ DEC-03 兼容快照模糊开关；42/42 JUnit（含 10 项架构守卫）、对抗性复审 13 项清零、`i18n_check` 0 错、`audit_knowledge_base` 34 文件 / 20 ID / 0 issues、`aapt2` `HAS_CATEGORY_HOME=False`、API 29 五屏仿真（首页/车控舱/设置+DEC-03/大模型API配置/竖屏旋转）零崩溃已验证（实车 DiLink 4.0 待车主实测） |
| `4.1.0` | 104 | `main`（由 `refactor/arch-governance` `3d37a16` → `723607c` → `7b61431` 快进合并） | `HanSpace-4.1.0.apk`（3.00 MB / 3,145,004 bytes） | Wave 7 车规 UX 8 原则重构 + Apple HIG L1 `HanMotion` 属性隔离动效与 1:1 跟手抽屉 + 零重排浮动反馈 + 悬浮窗前台独占 + 诚实遥测；GPT（`gpt-6.3-astra`）独立复审 17 项 P1 与关键 P2 全部清零；44/44 JUnit（含 11 项架构守卫）、`i18n_check` 2618/2618 0 错、`audit_knowledge_base` 35 文件 / 21 ID / 0 issues、`aapt2` `HAS_CATEGORY_HOME=False`、单 `classes.dex`（1,391,592 bytes）、API 29 十七屏仿真与 `dumpsys gfxinfo` 全通过 |
| `4.2.0` | 105 | `main`（Wave 8 借鉴 MagicView 液态玻璃光学与车规控件升级快进合并） | `HanSpace-4.2.0.apk`（3.02 MB / 3,163,300 bytes） | 新增 L1 `HanLiquidGlass`（Glissé 九宫格折光描边 + L1/L2/L3 光学深度 + 液态/磨砂免重启热切换 + 第 6 套「液态流光」主题）、`AnalyticSpring1D` + `elapsedRealtime()` 内联两步确认、L2 `HanUiControls`（48dp `HanToggleSwitch`、双弹簧液态 `HanSegmentedBar`、设置行与克制侧栏）及独立解耦版模型/StepAudio 3 配置；GPT（`gpt-6.3-astra`）独立复审 2 P0 与全 P1 清零；45/45 JUnit（含 11 项架构守卫）、`i18n_check` 2618/2618 0 错、`audit_knowledge_base` 36 文件 / 22 ID / 0 issues、`aapt2` `HAS_CATEGORY_HOME=False`、单 `classes.dex`（1,426,144 bytes）、两轮 API 29 实机仿真截屏（液态/磨砂 × 暗色/极简雪域浅色 × 车控舱 × 模型语音）零崩溃全通过（实车 DiLink 4.0 待车主实测） |
