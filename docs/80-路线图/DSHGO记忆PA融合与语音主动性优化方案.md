---
id: roadmap-dshgo-memory-pa-voice-v44
title: HanSpace v4.4.0：DSH-Go 记忆与 PA 融合、语音主动汇报与 API 余额守护方案
type: canonical
status: implemented
owner: hanspace-architecture
updated_at: 2027-01-01
---

# HanSpace v4.4.0：DSH-Go 记忆与 PA 融合、语音主动汇报与 API 余额守护方案

返回：[项目知识库总索引](../INDEX.md) · 关联：[当前状态](../00-项目/当前状态.md) · [优化任务池与待决策项](优化任务池与待决策项.md) · [系统架构与分层依赖图](../10-架构/系统架构与分层依赖图.md)

> 本文档为下一波次（**Wave 9 / 目标版本 `4.4.0`**）的云端可直接执行实施方案，覆盖实车反馈的 5 项核心体验与智能化升级，严格遵守 Java 8 / `minSdk 16`、无环分层 DAG（`Tarjan SCC == 0`）、零 UI Emoji、`HanModalSheet` 统一弹层与 `HanConfigVault` 防卸载备份契约。

---

## 一、当前实车基线快照（已在本分支实车验证）

在进入 Wave 9 前，2022 款比亚迪汉 DM-i（DiLink 4.0 / API 29 / `1920×1080`）实车已落地并验证以下能力：

1. **中栏全画幅导航玻璃浮窗**：高德车机版返回桌面后通过 Shizuku `VirtualDisplay` 自动托管至中栏 `Cristal.Glass` 浮窗，去除原生黑条、左右保留 `14dp` 侧栏呼吸边距、顶部覆盖纯 SVG 胶囊按钮与拖拽条。
2. **统一竖屏 / 手机版应用自动浮窗**：`HanAppWindowPolicy` 基于 `AndroidManifest` 方向策略自动识别抖音（`720×1280@190dpi`）、BYD 106 款平行视界 App（`1440×1280@300dpi` + GPU `2.03×` 中央裁切）与常规手机 App（`720×1280@280dpi`），通过进程内主线程 `WindowManager` 绕过 BYD `ssc_skip`，`FLAG_NOT_FOCUSABLE` 保持沉浸 Dock，`DESTROY_CONTENT_ON_REMOVAL (256)` 保证点 `×` 彻底关闭。
3. **双通道 HOME 返回守卫**：`NotifArt` + `BydShellDaemon` UID-2000 零 CPU `logcat WindowManager` HOME 键监听。
4. **实时语音「退下 / 挂断」三层双保险**：`DshGoLocalReflex.END_SESSION` 本地确定性反射 + `DshGoVoiceEngine.scheduleGracefulEndSession`（立刻停麦、清连续对话窗口、告别语音播完 `450ms` 自动断链、`4.5s` 硬超时兜底）+ `whale_persona_voice(action="end_session")`（已加入 `DshGoSafetyGate` `CABIN_ACTUATION` 白名单）+ `HanAiPilotCard` 状态复位。

---

## 二、总体目标与架构演进原则

| 优先级 | 模块 | 核心痛点 | 设计原则 |
| :--- | :--- | :--- | :--- |
| **P0** | **A. 实时语音工具查询主动汇报** | 查天气/车况/远端任务后常需追问第二遍才播报结果 | 事件驱动「待汇报队列」替代 2s 盲等丢单，保证查完 100% 自动播报 |
| **P0** | **B. DSH-Go 原生 Memory + PA 融合** | 车机端缺跨会话长期记忆与主动副驾建议 | **在线优先复用 DSH-Go 宿主的 Memory 与 ProactiveAgent（PA）**，离线提供本地轻量镜像与静默降级 |
| **P1** | **C. 语音/文本统一记忆回流 + 重启热续聊** | StepAudio 3 挂断即失忆且与文字割裂；重启不回填 JSONL | 统一时间线双写 + 实时建连摘要预注入 + 30 分钟内热会话恢复 |
| **P1** | **D. 系统提示词可定制化** | 提示词硬编码，车主无法追加个人习惯/称呼/偏好 | 独立追加段存入 `HanPrefs` 并同步 `HanConfigVault` 防卸载 |
| **P1** | **E. API 余额查询与告急提醒** | DeepSeek / 阶跃语音欠费前无感知，上车突发 402 | 对接官方余额 API + 低频巡检 + 实时 402 捕获 + 防打扰阈值提醒/手机推送 |

---

## 三、分模块详细设计

### 模块 A（P0）：实时语音工具查询「主动汇报」修复

#### 1. 已定位的精确根因
- 在 `DshGoVoiceEngine.handleRealtimeToolCall()` 中，当模型边说过渡语（如「好的主人，大肥鱼马上帮你查一下哦～」，常耗时 `2.5–3.5s`）边发起 `function_call` 时：
  1. 工具快速执行完毕并调用 `client.sendToolOutputOnly(callId, result)` 将结果写入远端会话。
  2. 工具线程调用 `client.awaitResponseIdle(TOOL_AUDIO_WAIT_MS)`，但 `TOOL_AUDIO_WAIT_MS` 仅 `2000ms` 且**未检查返回值**。
  3. 2 秒超时后，过渡语仍未结束（`responseInProgress == true`），代码却先执行 `pendingToolResponseCreate.compareAndSet(true, false)` **清除了待触发标志**，紧接着 `client.sendResponseCreateIfIdle()` 因检测到活跃响应直接返回 `false` 放弃发送 `response.create`。
  4. 数百毫秒后过渡语播完 `response.done` 到达，由于标志已清零且 `onResponseDone` 无补发机制，**查询结果滞留在上下文中彻底沉默**，直到车主追问第二遍才顺带念出。
- 次生竞态：`DshGoRealtimeClient.handleMessage()` 在 `response.done` 分支中先遍历 `output[]` 触发 `emitFunctionCallDedup`，之后才进入 `synchronized (stateLock)` 清除 `responseInProgress = false`，导致极速工具线程撞锁。

#### 2. 精确改造方案
1. **修正 `DshGoRealtimeClient.java` 的 `response.done` 状态清理顺序**：
   - 先在 `synchronized (stateLock)` 中完成 `activeResponseIds.remove(rid)`、`responseInProgress = false`、`responseCreateSentAtMs = 0L` 与 `stateLock.notifyAll()`，再遍历 `output[]` 触发 `emitFunctionCallDedup(...)` 与 `lc.onResponseDone(rid, status)`。
2. **在 `DshGoVoiceEngine.java` 将 `pendingToolResponseCreate` 改为事件驱动状态机**：
   - 新增状态位：`pendingToolResponseReady`（已有工具结果提交完毕、等待 `response.create` 播报）与 `postToolWatchdogTask`（8s 安全兜底）。
   - 工具线程 `finally` 逻辑：
     - `int remaining = activeToolCount.decrementAndGet();`
     - 当 `remaining <= 0` 时，先标记 `pendingToolResponseReady.set(true)`，尝试 `tryFlushPostToolResponse(client, expectedGen)`：
       - 若 `!client.hasActiveResponse() && !speaking.get()` 且 `client.sendResponseCreateIfIdle()` **返回 `true`**，才将 `pendingToolResponseReady` 置为 `false` 并取消兜底计时。
       - 若当前仍在播过渡语导致 `sendResponseCreateIfIdle()` 返回 `false`，**绝对不清除 `pendingToolResponseReady`**，等待事件触发！
   - 在 `onAudioDone` 与 `onResponseDone` 回调中（在 `!pendingAutoEndSession.get()` 前提下）：
     - 若 `activeToolCount.get() == 0 && pendingToolResponseReady.get()`，延迟 `120ms`（避免贴边撞帧）立即调用 `tryFlushPostToolResponse(...)` 补发一次 `response.create`！
   - 兜底重试：若 `pendingToolResponseReady` 持续 `6s` 仍未收到新的 `response.created`（例如网络抖动或 `response.done` 丢失），自动清理卡死的 `responseInProgress` 并在连接存活时补发一次 `response.create`（最多重试 1 次）。
3. **长耗时查询过程反馈**：
   - 若工具执行超过 `2500ms`（典型如 `china_weather_air`、`dshgo_remote_agent`、余额查询）且当前无模型语音播报，向 `HanAiPilotCard` 发状态提示「正在查询结果…」，避免车内出现体感黑洞。

---

### 模块 B（P0）：接入 DSH-Go 原生 Memory（记忆）与 PA（ProactiveAgent）

#### 1. 架构定位：远端 DSH-Go 优先 + 本地轻量降级
- **DSH-Go 生态对齐**：DSH-Go（DeepSeek Harness + `pa-dsh` ProactiveAgent + `dsh-auto-memory`）本身具备跨端共享长期记忆（`memoryService`: `capture / recall / stats`）与主动建议引擎（`suggestService`: 事件驱动评估 + 主动推送 + 反馈闭环）。
- **车机端原则**：当用户配置了 DSH-Go 主机地址（`cfg.hasConfiguredRemoteHost()`，覆盖 `MODE_CAR_DSHGO`、`MODE_REMOTE`，或在 `MODE_EMBEDDED` 下额外启用「关联 DSH-Go 记忆与 PA」开关）时，车机作为 **DSH-Go 的车载端传感器与语音交互终端**，直接对接 DSH-Go 的 Memory 与 PA；未配置或断网时无缝回退到本地轻量记忆缓存，不影响任何车控主链路。

#### 2. 能力自动发现协议（Zero-Config Capability Discovery）
- 扩展 `DshGoProviders.testRemoteDshGo()` 与启动探测，请求 `GET {remoteBase}/dsh-go/v1/capabilities`（Bearer Token 鉴权，缓存 10 分钟）：
  ```json
  {
    "ok": true,
    "capabilities": {
      "prompt": true,
      "memory": true,
      "proactive": true,
      "mcp_callback": true
    },
    "endpoints": {
      "memory_recall": "/api/dsh/v1/memory/recall",
      "memory_capture": "/api/dsh/v1/memory/capture",
      "proactive_evaluate": "/api/dsh/v1/proactive/evaluate",
      "proactive_feedback": "/api/dsh/v1/proactive/feedback"
    }
  }
  ```
- 若远端返回 `404` 或未声明 `memory` / `proactive`，客户端自动标记对应远端能力为 `false`，**零报错静默回退本地模式**（并支持在 `dshgo-runtime/` 伴生 Go 服务中同步提供标准实现与 Mock 契约）。

#### 3. DSH-Go Memory 双向集成设计
- **新增 L1/L2 模块 `DshGoMemoryClient.java`**（严格遵循 DAG：仅依赖 `HanPrefs`、`DshGoProviders`、`Net`，不依赖 UI 与 `DshGoService`）：
  1. **读路径（Pre-Speech / Pre-Turn Unconditional Recall）**：
     - 文本提问前 & StepAudio 3 建连 `session.update` 前，先以 `1200ms` 短超时并发调用 `POST {memory_recall}`：
       - 请求体：`{"query": promptOrWakeHint, "source": "byd-han-dmi", "vehicle_context": {...}, "max_bytes": 1500}`
       - 响应：`{"ok": true, "profile_summary": "...", "memories": [{"id": "...", "type": "user|preference|place|fact", "text": "..."}]}`
     - 命中结果同步缓存到本地热内存（TTL 5 分钟）与本地镜像文件，**不阻塞主交互**（超时 `1200ms` 即用上次本地缓存快照兜底，确保车机语音延迟零恶化）。
  2. **写路径（Post-Turn Async Capture）**：
     - 文本 `DshGoRuntime.commitTurn()` 完成时 & StepAudio 3 挂断/轮次结束时，异步 `POST {memory_capture}` 上送脱敏后的对话轮次 + 关键车辆事件（例如常去目的地、常用空调温度、显式「记住我…」指令），由 DSH-Go 记忆引擎完成提取、去重与三层沉淀。
  3. **本地离线轻量镜像 `DshGoLocalMemoryStore`**（无远端主机或断网时的兜底）：
     - 存储于 `files/dshgo/memory/memory_v1.json`（上限 **50 条 / 16KB**，支持 `user / place / preference / fact` 四类条目），同步以脱敏压缩字段纳入 `HanConfigVault`（AES-256-GCM 跨卸载恢复）。
     - 扩展 `whale_persona_voice` 或离线快路径支持语音显式指令：「记住我家在……」「记住我空调喜欢 23 度」「查看你记住了什么」「忘掉关于……的记忆」（若连上 DSH-Go 则双写远端，离线则写本地镜像并在恢复联网后增量同步）。

#### 4. DSH-Go PA（ProactiveAgent）双向集成设计
- **新增 L2 模块 `DshGoProactiveHub.java`**（订阅 `BydHal.SnapshotObserver` 与语音生命周期事件）：
  1. **车机主动事件上报（Car -> DSH-Go PA）**：
     - 节流触发点（避免高频刷接口）：
       - `cabin_boot`：上电/打开 HanSpace 满 10 秒后触发一次（适合播报通勤路况、今日日程、天气穿衣提醒）
       - `gear_transition`：`P -> D`（出发前建议：充电枪/胎压/常去通勤导航）与 `D -> P`（到达驻车建议：行程能耗总结/驻车哨兵提醒）
       - `low_energy`：SOC 低于 `18%` 或综合续航低于 `80km`（沿途快充站建议，单次行程仅触发 1 次）
       - `api_balance_low`：余额低于告急阈值时上报 PA（联动手机端提醒）
     - 调用 `POST {proactive_evaluate}`，携带 `event_type`、`vehicle_context`、`car_bridge_url`、`timestamp_ms`，接收 0..N 条结构化 `ProactiveSuggestion`。
  2. **远端主动下推入口（DSH-Go PA -> Car）**：
     - 在 `DshGoBridgeServer.java`（`:18765`）新增受恒定时间 Bearer Token 保护的端点 `POST /v1/proactive/push`：
       ```json
       {
         "id": "pa-20270102-001",
         "title": "前方深南大道拥堵",
         "body": "检测到去公司常规路线拥堵约 18 分钟，建议改走滨海大道，需要现在切换高德导航吗？",
         "priority": "normal",
         "speak": true,
         "ttl_sec": 300,
         "action_label": "切换导航",
         "action_tool": "china_navigate",
         "action_args": {"destination": "公司"}
       }
       ```
  3. **车规防打扰与安全守卫（PA Safety & UX Guard）**：
     - **驾驶安全**：`speedKmh > 0` 绝不弹阻断式对话框；仅通过 `HanAiPilotCard` 顶部温和建议条或轻量气泡展示（含「执行 / 忽略」两键）。
     - **语音播报克制**：实时通话中、媒体通话中或静音/免打扰开启时禁止强行插播；同类建议冷却 `30` 分钟；设置页提供「PA 主动建议总开关」与「允许行车语音轻播报开关」。
     - **动作安全闭环**：用户点击「执行」或口头同意时，仍必须通过 `DshGoVehicleTools.execute(..., safetyGate, approvalHandler)`，**绝不绕过 SafetyGate**。
     - **反馈闭环**：用户采纳、忽略或超时消失时，异步回调 `POST {proactive_feedback}`（`accepted / dismissed / expired`），让 DSH-Go PA 持续学习车主偏好。

---

### 模块 C（P1）：语音 / 文本统一记忆回流 + 重启热会话续聊

1. **统一时间线回流**：
   - 在 `DshGoRuntime.java` 新增线程安全方法 `recordExternalTurn(String channel, String userText, String assistantText)`：
     - 将 StepAudio 3 实时通话的每轮完整问答（脱敏后）同步写入 `committedHistory` 与当前 `s-*.jsonl`（附加 `"channel": "realtime"` 元字段），并触发模块 B 的 `memory_capture`。
   - 解决现状痛点：**用「你好大肥鱼」语音聊完退下后，紧接着打字追问，或 2 分钟后再喊大肥鱼，上下文完整衔接！**
2. **StepAudio 3 建连热摘要注入**：
   - `DshGoRuntime.java` 新增 `buildRecentContextSummary(int maxTurns, int maxBytes)`（默认最近 `6` 轮 / `<= 1200` 字节）。
   - `DshGoVoiceEngine.startRealtimeSession()` 下发 `session.update` 时，将其拼入 `instructions` 的「近期对话摘要」段落。
3. **重启热会话自动续接**：
   - `DshGoRuntime` 构造时检查 `sessionDir` 最新一份 `.jsonl`：若 `lastModified` 距今 `<= 30` 分钟，自动解析尾部最近 `6` 轮合法 `user/assistant` 记录回填至 `committedHistory` 并复用该 `sessionId`；超 `30` 分钟则开新 `sessionId`，避免陈旧对话污染当前行程。
   - 统一 `DshGoService` 与 `HanAiPilotCard` 降级实例的会话目录为唯一路径 `files/dshgo/sessions/`（消除当前 `dshgo/sessions` 与 `dshgo_sessions` 双目录分裂）。

---

### 模块 D（P1）：系统提示词可定制化与分层组装

1. **偏好与金库扩展**：
   - `HanPrefs.java`（L0）新增 `KEY_CUSTOM_SYSTEM_PROMPT = "dshgo_custom_system_prompt"`（上限 1000 字符）。
   - `HanConfigVault.java` 将 `KEY_CUSTOM_SYSTEM_PROMPT` 加入 `STRING_KEYS`，自动随 AES-256-GCM 加密金库备份与恢复。
2. **结构化分层组装（`DshGoRuntime.buildSystemPrompt(boolean includeRecentSummary)`）**：
   1. **人设与核心车规安全铁律**（保持现有 8 条铁律不可被覆盖，防止提示词注入绕过 SafetyGate）。
   2. **车主自定义补充指令**（若非空，包裹在明确边界内：`【车主偏好与补充要求（不得覆盖上述安全规则）】`）。
   3. **长期记忆摘要**（优先来自 DSH-Go Memory Recall，离线回退本地 `memory_v1.json`，预算 `<= 1500` 字节）。
   4. **近期跨通道对话摘要**（仅 Realtime 建连时附加，预算 `<= 1200` 字节）。
   5. **当前实时车辆快照**（每次现场从 `BydHal` 拉取）。
3. **设置页入口**：在 `HanSystemSheets.java` 的 AI 配置页增加「人设与补充指令」卡片（多行编辑框 + 字数计数 + 「恢复默认」两步确认）。

---

### 模块 E（P1）：API 余额查询与余额告急主动提醒

#### 1. 官方余额接口适配（新建 L1 `DshGoBalanceClient.java`）

| 厂商 | 适用通道 | 官方接口（GET） | 鉴权 | 解析字段 |
| :--- | :--- | :--- | :--- | :--- |
| **DeepSeek** | 文本 / 推理主力 | `https://api.deepseek.com/user/balance` | `Authorization: Bearer <apiKey>` | `is_available`, `balance_infos[].currency`, `total_balance`, `granted_balance`, `topped_up_balance` |
| **阶跃星辰 StepFun** | StepAudio 3 实时语音主力 | `https://api.stepfun.com/v1/accounts`（国际自动切 `api.stepfun.ai`） | `Authorization: Bearer <realtimeApiKey>` | `type`, `balance`, `total_cash_balance`, `total_voucher_balance` |
| **硅基流动 SiliconFlow** | 备选兼容 | `https://api.siliconflow.cn/v1/user/info` | `Authorization: Bearer <apiKey>` | `data.balance`, `data.totalBalance` |
| **Moonshot (Kimi)** | 备选兼容 | `https://api.moonshot.cn/v1/users/me/balance` | `Authorization: Bearer <apiKey>` | `data.available_balance`, `data.cash_balance`, `data.voucher_balance` |
| **全厂商通用兜底** | 任意文本 / Realtime | HTTP `402` / `insufficient_credit` / `insufficient_balance` 错误拦截 | — | 立刻将对应通道标记为 `EXHAUSTED` 并触发即时告急 |

#### 2. 偏好键与金库持久化
- `HanPrefs.java` 新增：
  - `KEY_BALANCE_ALERT_THRESHOLD = "dshgo_balance_alert_threshold"`（默认 `5.0f` 元，支持 `0` 关闭）
  - `KEY_BALANCE_ALERT_VOICE = "dshgo_balance_alert_voice"`（默认 `true`，允许轻语音提醒）
  - `KEY_BALANCE_ALERT_WEBHOOK = "dshgo_balance_alert_webhook"`（默认 `true`，联动 `BydSentryTelemetry` 企微/钉钉/飞书推手机）
  - `KEY_BALANCE_CACHE_JSON = "dshgo_balance_cache_json"`（本地缓存上次查询快照与时间戳）
  - `KEY_BALANCE_LAST_ALERT_MS = "dshgo_balance_last_alert_ms"`（24h 防刷屏冷却时间戳）
- 将阈值与开关纳入 `HanConfigVault` 防卸载备份。

#### 3. 查询入口、工具契约与主动提醒闭环
1. **工具与语音查询（保持精确 24 个注册工具不破坏契约！）**：
   - 在现有 `whale_persona_voice` 工具的 `action` 枚举中扩展 `"check_balance"`（并在 `DshGoSafetyGate` 列为 `Risk.SAFE_READ`），一次返回文本模型 + 实时语音双账户余额摘要。
   - `DshGoOfflineIntent` 增加中文快路径：「查余额 / 查一下 API 余额 / DeepSeek 余额 / 阶跃还剩多少钱 / 语音余额」。
2. **UI 可视化**：
   - `HanSystemSheets.java` AI 设置页顶部增加「API 账户余额」状态卡片：并行展示 DeepSeek 与 StepAudio 3 可用余额（含现金 / 赠金明细）、上次查询时间、「立即刷新」按钮与「告急阈值（元）」调节控件。
   - 若任一主力通道余额低于阈值或触发 `402`，在 `HanAiPilotCard` 顶部展示可关闭的温和警示条（如「StepAudio 3 余额告急：¥2.30」）。
3. **巡检节奏与防打扰策略**：
   - 启动 `15s` 后若缓存已超过 `6` 小时则静默刷新一次；每次 StepAudio 3 实时通话挂断后若缓存已超过 `30` 分钟则静默刷新一次；遇到 `HTTP 402` 立即无视缓存触发告警。
   - 低于阈值时：
     - 同一通道 `24` 小时内至多提醒一次（除非余额跌破次级红线 `¥1.00` 或触发 `402` 升级提醒）。
     - 若处于待命且开启轻语音，大肥鱼温和提醒一句（如「主人，阶跃语音余额只剩两块三啦，记得抽空充值哦」）。
     - 若已配置 `BydSentryTelemetry` Webhook 或 DSH-Go PA，同步发送手机端充值通知。

---

## 四、架构层级归属与治理红线检查

所有新增/改造类必须严格满足 `ArchitectureGovernanceTest` 全部 11 项机器守卫：

| 新增 / 改造类 | 所属层级 | 允许依赖范围 | 禁止依赖 |
| :--- | :--- | :--- | :--- |
| `HanPrefs`（改） | **L0** | 仅 Android `Context / SharedPreferences` | 零项目内任何类 |
| `DshGoBalanceClient`（新） | **L1** | `HanPrefs`, `DshGoProviders`, `Net` | 禁止依赖 `DshGoRuntime` / `DshGoService` / `Han*` UI |
| `DshGoLocalMemoryStore`（新） | **L1** | `HanPrefs`, `DshGoProviders` | 禁止依赖 `DshGoService` / `Han*` UI |
| `DshGoMemoryClient`（新） | **L2** | `HanPrefs`, `DshGoProviders`, `DshGoLocalMemoryStore`, `Net` | 禁止依赖 `DshGoService` / `Han*` UI |
| `DshGoProactiveHub`（新） | **L2** | `HanPrefs`, `DshGoProviders`, `BydHal`（仅通过 `SnapshotObserver`）, `DshGoBalanceClient`, `BydSentryTelemetry`, `Net` | 禁止依赖 `DshGoService` / `HanSpaceView` |
| `DshGoRealtimeClient` / `DshGoVoiceEngine`（改） | **L2** | 既有依赖 + `DshGoRuntime.getActive()` 定位器 | 禁止直接引用 `DshGoService` |
| `DshGoRuntime` / `DshGoVehicleTools` / `DshGoSafetyGate` / `DshGoOfflineIntent`（改） | **L2** | 既有依赖 + `DshGoBalanceClient` + `DshGoMemoryClient` | 禁止回环依赖 UI / Service |
| `DshGoBridgeServer` / `DshGoService`（改） | **L3** | 组装 `DshGoMemoryClient`、`DshGoProactiveHub`、暴露 `/v1/proactive/push` | 保持非回环 Bearer 强校验 |
| `HanAiPilotCard` / `HanSystemSheets` / `HanSpaceView`（改） | **L4** | 消费状态与回调展示，严格遵守零 Emoji 与 `HanModalSheet` | 禁止原生 `AlertDialog` |

> **关键不变量**：
> - `DshGoVehicleTools.toolSchemas().length()` 仍保持 **精确 `24` 个**（通过扩展 `whale_persona_voice` 的 `action` 枚举容纳 `check_balance` 与 `memory_manage`，或同步更新 `dshgo-runtime` 与全量断言）。
> - 纯 Java 8 / `minSdk 16`（禁止 lambda、`java.time`、`StandardCharsets`、`androidx`）。
> - 严禁任何明文 API Key 进入日志、JSONL、Memory 或 PA 上报体（全部强制经 `DshGoProviders.scrubSecrets()` 清洗）。

---

## 五、分阶段实施与验证清单（供云端会话按序推进）

1. **Phase 1 — 实时语音工具查询主动汇报修复（模块 A）**
   - 改造 `DshGoRealtimeClient.java` + `DshGoVoiceEngine.java`。
   - 新增 JVM 确定性协议单测：模拟「过渡语未完（`responseInProgress=true`）+ 工具先返回 + `response.done` 迟到 3s」场景，断言 `response.create` 最终必定精确发送 `1` 次且不重复、不丢失。
2. **Phase 2 — API 余额查询与告急守护（模块 E）**
   - 新增 `DshGoBalanceClient.java`（含纯 JVM JSON 解析器测试：DeepSeek / StepFun / SiliconFlow / Kimi / HTTP 402）。
   - 接入 `whale_persona_voice(action="check_balance")`、`DshGoSafetyGate(SAFE_READ)`、`DshGoOfflineIntent`、`HanConfigVault` 与设置页余额卡片 + 告急提醒冷却逻辑。
3. **Phase 3 — 语音/文本统一记忆回流、重启热续聊与提示词定制（模块 C + D）**
   - 统一 `files/dshgo/sessions/` 目录，实现 `DshGoRuntime.recordExternalTurn()`、`buildRecentContextSummary()`、30 分钟内热会话加载与 `KEY_CUSTOM_SYSTEM_PROMPT` 设置页入口。
   - 新增 JVM 回归测试验证语音轮次写入 JSONL、重启自动回填、超过 30 分钟开新会话、自定义提示词不覆盖安全铁律。
4. **Phase 4 — DSH-Go 原生 Memory & PA 双向桥接（模块 B）**
   - 新增 `DshGoLocalMemoryStore.java`、`DshGoMemoryClient.java`、`DshGoProactiveHub.java`，扩展 `DshGoBridgeServer` `/v1/proactive/push` 与 `dshgo-runtime/` Go 伴生契约端点。
   - 新增 JVM 单测覆盖能力发现回退、1.2s 超时本地兜底、行车中禁止阻断弹窗、PA 动作必须经过 SafetyGate、防刷屏冷却与反馈回传。
5. **Phase 5 — 全量门禁、交叉复审与发版（目标 `4.4.0`）**
   - 运行 `ArchitectureGovernanceTest`（11/11 全绿）、`BydChinaDshGoTest`（全绿）、`dshgo-runtime` `go test ./...`、Gradle / APK 构建与 API 29 仿真验收。
   - 按 SemVer 2.0 流程递增版本号并同步回填 [当前状态](../00-项目/当前状态.md) 与新 ADR 文档。
