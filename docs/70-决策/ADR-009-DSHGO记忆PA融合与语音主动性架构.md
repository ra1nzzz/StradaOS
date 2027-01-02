---
id: adr-009-dshgo-memory-pa-voice
title: ADR-009 DSH-Go 记忆/PA 融合、实时语音工具主动汇报与 API 余额守护架构
type: canonical
status: active
owner: hanspace-architecture
updated_at: 2027-01-01
---

# ADR-009 DSH-Go 记忆/PA 融合、实时语音工具主动汇报与 API 余额守护架构

返回：[项目知识库总索引](../INDEX.md) · 关联：[系统架构与分层依赖图](../10-架构/系统架构与分层依赖图.md) · [v4.4.0 实施方案](../80-路线图/DSHGO记忆PA融合与语音主动性优化方案.md) · [ADR-008 液态玻璃光学材质与车规控件体系](ADR-008-液态玻璃光学材质与车规控件体系.md)

## 背景与核心痛点

在 2022 款比亚迪汉 DM-i（DiLink 4.0）实车演进至 `4.3.0` 后，用户集中反馈了五项高优先级智能副驾体验缺口：

1. **实时语音工具查询沉默**：StepAudio 3 Realtime 在模型说过渡语（常耗时 2.5–3.5s）同时发起工具调用时，原 2s 固定等待超时后清空了 `pendingToolResponseCreate` 标志且 `onResponseDone` 无补发机制，导致查天气/车况/远端任务后需追问第二遍才播报结果。
2. **缺乏跨会话长期记忆与主动副驾（PA）**：车机端与 DSH-Go 宿主之间的记忆和主动建议尚未打通，且在无网/车库环境下缺少轻量本地镜像与优雅降级。
3. **跨通道上下文割裂与冷启动失忆**：StepAudio 3 实时语音与文字对话各自为政，挂断后上下文不回流；重启 App 后不热恢复近期 JSONL 会话。
4. **系统提示词不可定制**：车主无法在不破坏车规安全铁律的前提下追加个人偏好与称呼要求。
5. **API 账户欠费无预警**：DeepSeek 与阶跃星辰 StepAudio 3 欠费前缺乏巡检与 402 即时捕获，易在行车语音中突发断联。

## 决策内容

### 1. 模块 A：事件驱动 `PostToolReportGate` 与响应生命周期顺序修正

- 在 `DshGoVoiceEngine` 引入事件驱动状态机 `PostToolReportGate`，以单调 `turnEpoch`、`userSpeaking` 门控与 `activeTools` 计数取代 2s 盲等：
  - 工具完成后若模型仍在播报过渡语，保留 `pendingReady = true`，由 `onAudioDone` / `onResponseDone` 精确触发单次 `response.create`；若 6 秒内丢包卡死，单次 `tryWatchdogRecover` 强制复位并补发。
  - 若用户在工具执行期间打断（`speech_started`），递增 `turnEpoch` 并标记 `userSpeaking = true`，彻底阻断过期工具触发幽灵回复；工具执行抛异常时同样回传结构化错误 `function_call_output`，防止 `call_id` 悬空。
  - 耗时超 2.5s 的慢工具自动刷新副标题「正在查询结果…」，并在 `HanAiPilotCard` 对进行中/已完成工具芯片就地去重。
- 在 `DshGoRealtimeClient` 修正 `response.done` / `response.cancelled` 与 `response.audio.done` 语义：
  - `response.audio.done` 强制校验 `isStaleOrDiscarded(rid)`，丢弃被打断旧响应的迟到事件。
  - `response.done` 先派发 `output[]` 中的全部并行 `function_call`，再释放 `responseInProgress` 并通知 `onResponseDone`，杜绝多工具并发抢跑；已丢弃响应的迟到 `response.done` 不清理新响应状态也不触发回调。

### 2. 模块 B：在线优先复用 DSH-Go Memory + PA 与离线轻量降级

新增 3 个严守分层 DAG（`Tarjan SCC == 0`）的深模块，并由 `ArchitectureGovernanceTest` 机器锁定依赖白名单：

- **L1 `DshGoLocalMemoryStore`**（仅依赖 `HanPrefs`、`DshGoProviders`）：持久化上限 50 条 / 16KB UTF-8 至 `files/dshgo/memory/memory_v1.json`，并同步清洗后的 JSON 镜像至 `HanPrefs.KEY_LOCAL_MEMORY_SNAPSHOT` 纳入 `HanConfigVault` 防卸载备份；车主显式记住的条目带 `pinned` 标记，远端批量合并时优先驱逐未固定条目；原子写盘采用 `tmp -> fsync -> renameTo` 消除崩溃截断窗口。
- **L2 `DshGoMemoryClient`**（仅依赖 `DshGoLocalMemoryStore`、`DshGoProviders`、`HanPrefs`）：
  - 零配置探测 `GET {remoteBase}/dsh-go/v1/capabilities`（10 分钟缓存，缓存键绑定 `baseUrl + SHA-256(token)`，支持保存配置即时失效）。
  - 严格同源路径校验 `sanitizeRelativePath` + `joinSameOriginPath` 与 `setInstanceFollowRedirects(false)`，阻断恶意或失陷远端通过绝对 URL/重定向窃取 Bearer Token。
  - 轮前召回 `recallSummary` 对能力探测与 `POST recall` 共享 `1200ms` 总预算，超时/404/离线静默降级至本地镜像；远端回流仅持久化显式/结构化长期记忆（`user`/`preference`/`place`/`fact`）。
- **L2 `DshGoProactiveHub`**（仅依赖 `BydHal`、`BydSentryTelemetry`、`DshGoBalanceClient`、`DshGoMemoryClient`、`DshGoProviders`、`HanPrefs`）：
  - 挂载至 `BydVehicleCoordinator` 接收 `BydHal.Snapshot`，跨机械换挡过渡态 `R`/`N` 跟踪稳定 `P↔D` 挡位（`P→R→N→D` 触发 `departure`，`D→R→P` 触发 `arrival`），以及单程低电（`<18%`）/低续航（`<80km`）触发（远端不可达或失败时自动启用本地安全兜底建议）。
  - 接入 `DshGoBridgeServer` 的 `POST /v1/proactive/push`（受 Bearer Token 保护，同时 `DshGoBridgeServer` 诚实宣告 `memory: false, proactive: false, proactive_push: true`），执行 30 分钟同类防打扰冷却、通话/静音检测（`AudioManager`）与语音忙态互斥。
  - **绝对安全底线**：PA 永不自主执行任何车控工具；卡片显式展示真实目标工具名防伪造；点击执行经由 `DshGoSafetyGate`，实车非演示模式下若无法获取实时车速（`NaN`），高风险动作直接 fail-closed 拦截。
- **Go 伴生运行时同步（`dshgo-runtime/carbridge/bridge.go`）**：实现 `/api/dsh/v1/memory/recall`（同时返回 `summary` 与 `profile_summary`）、`/api/dsh/v1/memory/capture`（锁外写响应、原子递增 ID、原始对话轮次与持久记忆分池存储）、`/api/dsh/v1/proactive/evaluate`（支持 `vehicle_context`/`vehicle_state` 及 `departure`/`arrival`/`low_energy`/`api_balance_low`/`cabin_boot`）与 `/api/dsh/v1/proactive/feedback`；双端补齐 `dshgo_scene_macro("commute")` 一键通勤场景宏契约对齐。

### 3. 模块 C & D：跨通道统一记忆、30 分钟热续聊与 5 层系统提示词

- `DshGoVoiceEngine` 在实时语音最终轮次完成时（跳过 `cancelled` 且在工具执行期间暂存合并过渡语与播报语）通过 `DshGoRuntime.recordExternalTurn("realtime", ...)` 统一写入 `committedHistory`、JSONL（由独立 `fileLock` 串行化）与异步 Memory Capture；`DshGoRuntime` 自动合并连续同角色纯文本消息，确保严格交替模型（如 `deepseek-reasoner`）永不因 `[assistant, assistant]` 报错。
- 启动时 `tryResumeWarmSession` 自动热恢复 30 分钟内最近 JSONL 会话（最多回填 6 轮有效对话），实时语音建连通过 `buildSystemPrompt(true, "")` 预注入 5 层结构化提示词：不可覆盖人设与 8 条车规安全铁律 → 车主自定义补充段（剥离分隔符注入并限长 1000 字）→ 长期记忆摘要（`<=1500B`）→ 近期跨通道摘要（`<=1200B`）→ 实时汉 DM-i 车况快照。

### 4. 模块 E：多厂商 API 余额守护（L1 `DshGoBalanceClient`）

- 新增 L1 `DshGoBalanceClient`（仅依赖 `DshGoProviders`、`HanPrefs`）：支持 DeepSeek、阶跃星辰（`.com`/`.ai` 自动切换）、硅基流动、Kimi 官方余额端点，采用严格 `URI.getHost()` 官方域名白名单（禁止把第三方代理 Key 发往官方域名）与禁用重定向、128KB 响应上限。
- 实时 402 捕获覆盖文本直连、远程 DSH-Go、StepAudio 3 WS 建连握手与会话错误事件，使用边界正则避免 `trace_id=40219`/`402ms` 误报；支持分通道 24h 防打扰冷却、`≤¥1` / 402 15 分钟红线升级、错误时不覆盖历史有效读数与缓存时间戳、阈值切换即时刷新 UI，以及语音「查一下余额」与 Webhook 联动。

## 独立对抗评审与质量实证

- **独立只读对抗评审（`research` 审查代理）**：针对 Wave 9 全量变更检出 **2 项 P0**（远端能力路径 SSRF/Token 泄露风险、`commute` 场景宏跨端失配）、**9 项 P1**（WS `response.audio.done`/`response.done` 竞态、工具打断 epoch 门控、跨通道同角色合并、WS 握手 402 识别与正则误报、余额跨通道冷却与错缓存、能力探测超时预算与缓存键、pinned 记忆保护与 Go 原始对话污染、UI 释放后回调与 Supplier 竞态、机械换挡跨 R/N 与真实静音/通话检测）及 **10 项 P2** 缺陷，已 **100% 闭环修复**并新增 `testWave9AdversarialReviewRegressions` 与 Go 端契约回归测试永久防回流。
- **自动化验证门禁**：详见 [当前状态](../00-项目/当前状态.md) 与 [进度与治理台账](../00-项目/进度与治理台账.md)。

## 后果与 Deletion Test

- 4 个新增类（`DshGoLocalMemoryStore`、`DshGoMemoryClient`、`DshGoProactiveHub`、`DshGoBalanceClient`）均以窄接口承担独立状态与网络/降级边界，无任何环状依赖；若删除则记忆存储、防打扰冷却、同源安全校验与多厂商余额解析将退化为散落于 `DshGoRuntime` 与 UI 层的紧耦合代码。
- 真实比亚迪汉 DiLink 4.0 车机上的 StepAudio 3 外放回声/工具播报链路、实车 `P↔D` 挡位跳变与局域网真 DSH-Go 宿主联调仍作为 `GAP-03` 留待装车实测。
