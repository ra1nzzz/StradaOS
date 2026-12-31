---
id: adr-007-motion-ux
title: ADR-007 统一动效语言与车规 UX 体验升级
type: canonical
status: active
owner: hanspace-architecture
updated_at: 2026-12-31
---

# ADR-007 统一动效语言与车规 UX 体验升级

返回：[项目知识库总索引](../INDEX.md) · 关联：[系统架构与分层依赖图](../10-架构/系统架构与分层依赖图.md) · [质量不变量与自动化门禁](../40-质量/质量不变量与自动化门禁.md)

## 背景与问题

在 `4.0.0` 完成独立 `HanSpaceActivity` 与纯汉专版剥离后，按「把复杂留给系统、用户体验至高无上」8 项交互原则与 Apple HIG 状态变化动效标准对全项目进行全量审视，暴露出四类结构性体验缺口：

1. **动效语言分散且易冲突**：各面板各自创建 `animate()` / `ObjectAnimator` / 硬编码曲线，按压缩放、数值步进、输入抖动与显隐动画共享同一个 `ViewPropertyAnimator` 通道，高频连击易触发动画相互取消、元素卡在半透明或错位；抽屉缺少跟手拖拽与可打断回弹；系统「减少动态效果」（`ANIMATOR_DURATION_SCALE == 0`）未与精简模式解耦。
2. **诚实遥测与容错不足**：车辆未连接时仪表/温控偶现硬编码兜底值（如 `"P"` 挡位或 `"22°"`），底层 BYD 错误码（如 `ac.BYDAutoAcDevice` 类名异常）直接透传给车主；弹窗反馈栏直接插拔布局引起按钮跳位（reflow），行车中易误触。
3. **跨弹层与悬浮窗焦点竞态**：弹窗间切换存在遮罩叠加/双击重入；`HanFloatingCapsuleService` 在 `HanSpaceActivity` 处于前台时仍附着全局悬浮胶囊，遮挡主屏问候语与左上角抽屉；抽屉打开入口混用 toggle 与幂等 open。
4. **深浅色热切换与信息渐进披露不一致**：部分子视图（如 AI 副驾快捷场景胶囊、发送按钮）未同步浅色「极简雪域」主题；离线/云端模式配置项未按需显隐；旧版触控区（更多按钮、温控箭头）小于车规舒适热区。

## 决策内容

### 1. 建立 L1 单一动效引擎 `HanMotion` 与属性隔离通道（`res/values/ids.xml`）

- 在 L1 层新增 `HanMotion`（仅依赖 `HanPrefs` / `HanDesignTokens`，维持 64 类 0 环严格分层 DAG），统一全仓物理曲线与节奏：
  - `DECEL`（减速进入）、`ACCEL`（加速退场）、`SPRING_SETTLE`（阻尼回弹）、`LINEAR`（匀速进度），收敛统一时长档位；
  - 新增 `app/src/main/res/values/ids.xml`（`han_motion_press_anim` / `han_motion_step_anim` / `han_motion_shake_anim` / `han_motion_pulse_anim`），按压、数值滚动、错误轻抖、确认轻弹均运行于各自独立的属性隔离 `ObjectAnimator` / `AnimatorSet` 槽位，彻底消除与 `ViewPropertyAnimator` 显隐过渡的取消竞态；
  - 明确分离系统级 `isSystemAnimationsDisabled(Context)`（`ANIMATOR_DURATION_SCALE == 0` 同步直达终态并即时触发回调）与精简静态模式（`lite_static`）；
  - 封装生产级 `DrawerDragHelper`：校验 `DOWN` 起点位于抽屉内部、对 `SeekBar` / `HorizontalScrollView` 永久让权、垂直轴锁定、多指 `activePointerId` 追踪、飞行中接管重基（mid-flight takeover rebasing）、反向轻扫取消（reverse-fling cancellation）、零 `onTouch` 临时数组分配，实现 1:1 跟手拖拽与可打断回弹。

### 2. 落地 8 项车规 UX 原则与无重排交互基础设施

- **零重排浮动反馈**：`HanModalSheet` / `BydCockpitPanel` / `BydSetupWizardDialog` 统一采用底部居中浮动胶囊反馈，触发提示时下方所有按钮 0px 位移，不打断车主连续点按。
- **统一退场与防重入**：返回键与空白处点击统一走平滑退场动画并清理生命周期；弹窗间切换使用 `dismissThen(Runnable)` / `dismissImmediate()`；高风险确认弹窗加 `decided[0] || sheet.isDismissing()` 双击防护；自动规则列表先锁存 `nextEnabled = !r.enabled` 再提交，删除按钮采用警示红样式。
- **诚实遥测与人话报错**：未连车时明确呈现 `"待接入车辆"` 与 `"—°"`（绝不伪造 `"P"` 挡位或 `"22°"`），演示模式清晰标注 `"演示 · "`；空调温控严格钳位 `17–32°C` 并在边界禁用步进按钮；`HanSystemSheets.sanitizeVehicleOpMessage()` 过滤底层类名与技术堆栈为简洁中文车规提示。
- **悬浮窗前台唯一所有权**：`HanFloatingCapsuleService.setHanSpaceForeground(Context, boolean)` 结合主线程同步 detach，保证 `HanSpaceActivity` 在前台时 `Total ViewRootImpl == 1`，彻底杜绝悬浮窗遮挡座舱主屏与抽屉。
- **深浅色双模式热同步与车规热区**：`DshGoPanel` / `BydCockpitPanel` / `HanSystemSheets` 完整响应「极简雪域」浅色热切换；放大主屏控制中心入口与空调温控热区；`HanMusicLyricsView` 播放/暂停按钮采用同步状态翻转 + `pulseConfirm`，并在减少动态效果下自动降频频谱（0fps）与歌词（500ms）。

### 3. 机器可执行守卫与实机帧率验收

- 在 `ArchitectureGovernanceTest` 固化 `HanMotion` L1 边界与 64 类 0 环守卫；在 `BydChinaDshGoTest` 补充 `HanMotion.isSystemAnimationsDisabled`、`HanFloatingCapsuleService.shouldAllowOverlayAttach`、`HanSystemSheets.sanitizeVehicleOpMessage` 单测（总计 44/44 绿灯）。
- 独立交叉复审（OpenAI Codex CLI `gpt-6.3-astra`）检出的全部 17 项 P1 与关键 P2 缺陷全部闭环修复。
- 通过 API 29 `1920×1080` 仿真器 17 屏实测（深色/浅色/减少动态效果/跟手滑动退场/零重排反馈）及 `dumpsys gfxinfo` 实测帧耗验证（软件光栅下 p50 26ms→24ms、p95 57ms→48ms、GPU 内存 66.70MB→54.85MB、图层泄漏 0.00 KB、0 崩溃）。

## 后果与影响

- **正向收益**：全项目拥有单一权威的动效曲线、手势跟手与无重排反馈原语；所有状态切换「有来有去」、可打断且尊重减少动态效果；深浅色体验与诚实遥测语义完全一致。
- **Deletion Test**：若删除 `HanMotion`，曲线常数、减少动态效果判断、属性槽位隔离与抽屉拖拽状态机将重新散落回 14+ 个 UI 类，导致竞态复发与节奏割裂；保留 `HanMotion` 作为 L1 深模块可最大化收敛复杂性。
- **遗留实车验证项**：DiLink 4.0 真机高刷硬件渲染下的实际帧时间、实车 Shizuku 空调/座椅响应与倒车影像瞬时退避，仍需车主实车安装验证（详见 [活跃问题与已知限制](../60-BUG/活跃问题与已知限制.md)）。
