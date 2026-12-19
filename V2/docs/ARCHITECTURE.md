# 小安 V2 · 技术架构说明

> **当前演示方案**见[设计评审与分工](REVIEW_ONE_PHONE.md)。老人使用 Android 真机，子女使用电脑 Web。同期交付含子女角色的 APK，分时实测系统通知。以下 v0.1 中双机要求及未包含 Web 的范围以本补充为准，原图保留作历史参考。

- 版本：v0.1（设计稿）
- 日期：2026-12-18
- 对应架构图：[technical-architecture.png](images/technical-architecture.png) · [源文件](diagrams/technical-architecture.html)
- 对应 PRD：[PRD.md](PRD.md)
- **演示设备：两台真实 Android 手机，不再使用雷电模拟器**

## 1. 架构总览

```text
老人端 Android 实机 ── HTTPS（音频段 + 提示词）──▶ GPT-6.3 云端
        │                                             ▲
        │ 局域网 HTTP：仅摘要/枚举/时间轴               │ 转写 + 分析 JSON
        ▼                                             │
电脑后端（0.0.0.0:8000）◀──────────────────────────────┘（返回给 App）
        ▲
        │ 同一局域网：WS inbox_changed + I04/I05
        ▼
子女端 Android 实机
```

- **App 直连 GPT-6.3**：后端不接音频、不做 ASR 代理、不代理 GPT。
- **后端只做轻量事件与状态**：鉴权、`eventId` 幂等、提醒状态、WebSocket 广播、I04/I05。
- **完整文字只在老人手机本地**：子女端永远只拿到摘要、类别、优先级、状态、时间。

## 2. 组件职责

### 2.1 老人端 Android（同一 APK）

| 组件 | 职责 |
|---|---|
| `RoleActivity` / 角色入口 | 选择老人端或子女端；入口设置 |
| `ElderHome` | 手动“开始守护/暂停”、状态显示、样例口述入口、最近本机记录 |
| `ElderService`（前台服务） | `microphone` 类型前台服务 + 常驻通知；`AudioRecord` 16kHz/mono/16-bit；自适应 RMS VAD（约 300ms 预卷、静音约 800ms 结束、最长约 15s、最短约 0.5s）；临时 WAV 放 cache；成功后删除，失败短时重试后删除 |
| `GptClient` | 直连 GPT-6.3，OpenAI 兼容 `chat/completions`；携带 `input_audio`（base64 WAV）；要求 JSON 输出并做枚举/时间轴归一化；失败/非 JSON 时有本地兜底或报错 |
| `LocalDb`（SQLite） | `transcript_segments`：`event_id / session_id / started_at / start_ms / end_ms / text`；`transcript_lines`：逐句 `start_ms / end_ms / text`。**仅本机，不上传** |
| `ReportClient` | `POST /api/v1/voice/reports`；只发 `eventId/sessionId/version/source/segment/needReminder/topic/intent/priority/summary`；Bearer elder token |
| `ConfigStore` | `SharedPreferences`：服务端地址、老人/子女 Token、GPT endpoint/model/key、样例模式；不写日志、不入库 |
| `Timeline` | 本机记录页：完整逐句文字 + 起止时间 + 事件标注 |

### 2.2 GPT-6.3 云端

- 协议：OpenAI 兼容 `POST {endpoint}`（`chat/completions`）；消息内容包含 `type: input_audio`，`input_audio.data` 为 base64 WAV，`format: wav`；`response_format: json_object`。
- 返回：`transcript[{startMs,endMs,text}]` + `needReminder` + `topic` + `intent` + `priority` + `summary`。
- 业务规则：隐私句可转写但不进入摘要；安全求助优先于“别告诉”；只输出 JSON；非法枚举由 App 回落为 `OTHER/IGNORE`。
- 不做长期存储；密钥只在老人手机本机配置。

### 2.3 局域网轻后端（电脑）

定位：**只让“摘要事件”可靠地到达子女端**。

| 组件 | 职责 |
|---|---|
| HTTP API | `/api/v1/health`、`/api/v1/settings`、`/api/v1/voice/reports`、`/api/v1/inbox`、`/api/v1/inbox/{id}/follow-up` |
| Auth | Bearer Token；老人端只用 `ELDER_TOKEN`，子女端用 `FAMILY_TOKEN`；演示用 token，不做 TLS/设备配对 |
| ReminderService | `eventId` 幂等；按时间轴区分不同提醒；`OPEN/ALERT` 建/更新；`RESOLVED/DENY` 关闭/撤销活动提醒；`IGNORE` 不创建；`FOLLOWED_UP` 保留提醒 |
| Storage | 只保存摘要、类别、意图、优先级、状态、segment 时间轴、事件；演示原型内存存储，正式版建议 SQLite；**不存音频、不存全文** |
| WebSocket Hub | `WS /api/v1/child/stream`；Bearer family token；广播 `{"type":"inbox_changed"}`；不广播全文/音频 |
| 网络监听 | `0.0.0.0:8000`，允许局域网访问；真实手机与电脑同一 Wi-Fi |

### 2.4 子女端 Android（同一 APK）

| 组件 | 职责 |
|---|---|
| `ChildHome` | 提醒列表：只显示摘要、类别、优先级、状态、时间；紧急卡片红色高亮；空状态 |
| `ChildService`（前台服务） | `dataSync` 类型前台服务 + 常驻通知；WS 连接（Bearer family token）；断线每约 5 秒重连；断线时每约 3 秒轮询 I04 兜底；WS 收到消息立即拉 I04 做差异 |
| `NotificationManager` | 普通渠道 `default`；紧急渠道 `high` + 震动；点击通知进入列表；提醒移除 / 关闭 / 撤销 / 已跟进时取消通知 |
| `NetClient` | I04 摘要列表、I05 已跟进 |
| `ConfigStore` | 服务端地址、family token（演示用；可在连接设置页面维护） |

## 3. 关键数据流

1. 老人点“开始守护” → 前台服务、常驻通知、`AudioRecord` 启动。
2. VAD 切出一段语音 → 临时 WAV → App 直连 GPT-6.3。
3. GPT 返回转写与业务 JSON；App 归一化。
4. 转写写入老人手机 SQLite；同时将摘要/枚举/segment 元数据 POST 到后端（Bearer elder token）。
5. 后端校验 token/version；按 `eventId` 去重；创建/更新/关闭/撤销提醒；WebSocket 广播 `inbox_changed`。
6. 子女端 WS 收到广播（或断线轮询）→ 拉 I04 → 做差异 → 本地通知；点击通知进入列表。
7. 子女点“已跟进” → I05 → 状态 `FOLLOWED_UP` → 本地通知取消，提醒保留。
8. 老人再次说“修好了”/“别告诉小杰” → 新的 `eventId` 上报 `RESOLVED`/`DENY` → 后端关闭/撤销活动提醒 → 广播 → 子女端列表刷新、通知取消。
9. 不同时间片再次出现提醒 → 新的 `eventId`，是新提醒（不按同主题合并）。

## 4. 接口契约（沿用现有原型与 A 后端约定）

### 4.1 `POST /api/v1/voice/reports`

请求头：`Authorization: Bearer <elderToken>`；`Content-Type: application/json`

```json
{
  "eventId": "segment-uuid",
  "sessionId": "monitor-session-uuid",
  "version": 1,
  "source": "android_mic",
  "segment": {
    "startedAt": "2026-12-18T12:00:00Z",
    "startMs": 0,
    "endMs": 5600
  },
  "needReminder": true,
  "topic": "REPAIR",
  "intent": "OPEN",
  "priority": "NORMAL",
  "summary": "家里可能需要修灯，方便时联系确认。"
}
```

返回语义：`CREATED / DUPLICATE / RESOLVED / REVOKED / IGNORED`。
`eventId` 唯一；**请求中绝不包含音频或完整转写**。

### 4.2 I04 / I05 与 WS

- `GET /api/v1/inbox`（Bearer family token）→ `{"items":[{id, category, summary, status, createdAt, priority}]}`。
- `POST /api/v1/inbox/{id}/follow-up`（Bearer family token）→ `FOLLOWED_UP`。
- `WS /api/v1/child/stream`（Bearer family token）→ 文本帧 `{"type":"inbox_changed"}`；子端收到后拉 I04 为准。
- 后端广播不带全文、不带音频。

### 4.3 枚举

- `topic`: `REPAIR | OTHER | URGENT`
- `intent`: `OPEN | RESOLVED | DENY | IGNORE | ALERT`
- `priority`: `NORMAL | URGENT`
- 状态：`OPEN`、`FOLLOWED_UP`；关闭/撤销后的活动提醒从 I04 移除。

## 5. 真实手机演示拓扑（本版决定）

**已放弃雷电模拟器方案，采用真实 Android 手机演示。**

```text
       同一 Wi-Fi / 同一局域网（演示现场）
┌─────────────┐           ┌────────────────────────┐          ┌─────────────┐
│ 老人端真机  │ ────────▶ │ 电脑后端 0.0.0.0:8000  │ ◀─────── │ 子女端真机  │
│ 同一 APK    │  局域网    │ 校验 / 状态 / WS 广播  │  局域网  │ 同一 APK    │
└──────┬──────┘           └────────────────────────┘          └─────────────┘
       │ 公网 HTTPS
       ▼
   GPT-6.3 云端（只用于该语音段的理解）
```

- 两台手机安装同一 APK；通过 USB 调试执行 `adb install -r`。
- App 服务端地址填写电脑的局域网 IP，例如 `http://192.168.1.163:8000`；**不要填 `10.0.2.2`**。
- 电脑防火墙允许 8000 端口入站；后端监听 `0.0.0.0:8000`。
- 若路由器开启 AP 隔离：把电脑和两台手机加入同一个手机热点，或对 USB 连接的真机使用 `adb reverse tcp:8000 tcp:8000`（仍为真机，不是模拟器）。
- 演示前逐台检查：麦克风权限、通知权限、电池优化白名单/允许后台运行、常驻通知可见。

详细准备步骤见 [DEMO_REAL_PHONE.md](DEMO_REAL_PHONE.md)。

## 6. 失败处理与后备

| 情况 | 处理 |
|---|---|
| GPT 请求失败/超时 | App 重试；持续失败记录错误；演示可切到已明确标注的样例模式 |
| GPT 返回非 JSON | 用本地保守规则解析/补齐；无法理解则 `OTHER/IGNORE` |
| 网络/后端不可达 | 老人端保留本机文字，摘要上报失败可重试；演示切样例模式或恢复网络 |
| 子女端 WS 断线 | 每约 5 秒重连；同时每约 3 秒轮询 I04 兜底 |
| 重复提交同一 `eventId` | 后端返回 `DUPLICATE`，不重复建提醒/推送 |
| 提醒关闭/撤销 | 后端移除活动提醒并广播；子女端取消通知、刷新列表 |
| 录音权限被拒 | 界面提示并阻止守护；不静默失败 |
| 原始音频处理完 | 删除临时 WAV；失败重试后删除，不长期保留 |

## 7. 安全与隐私边界

- 不诊断、不替代医生或 120；紧急提示使用安全求助模板。
- 安全求助优先于“别告诉”：命中火情/燃气/跌倒/明确呼救/突发不适等时仍上报。
- 老人端完整文字只存本机；后端和子女端都拿不到全文/音频。
- API Key 只保存在手机本机 `SharedPreferences`；不写入代码、仓库、日志或文档。
- 演示 token 只用于局域网演示；本阶段不做 TLS、设备配对与加密设计（已明确为非目标）。

## 8. 技术栈与实现映射

| 层 | 方案 | 备注 |
|---|---|---|
| Android App | Kotlin 原生、单 APK | 现有原型 `.tools/xiaoan-app`，minSdk 24 / target 35；V2 正式实现待评审后开工 |
| 音频 | `AudioRecord` + RMS VAD | 16k / mono / 16-bit；临时 WAV |
| 模型 | GPT-6.3（OpenAI 兼容） | `chat/completions` + `input_audio` |
| 本地存储 | SQLite + SharedPreferences | 仅文字时间轴与本机配置 |
| 后端 | Python 原型（标准库）；A 侧 FastAPI 可承接同协议 | 监听 `0.0.0.0:8000` |
| 推送 | 自建 WebSocket + 前台服务 + 本地通知 | 不引入 FCM/APNs |
| 演示设备 | 两台真实 Android 手机 | **不使用雷电模拟器** |

## 9. 当前验证状态

- 现有 `.tools` Android 原型：已编译 APK；JVM 单测 18/18 通过；原型后端 `/api/v1/health` 正常。
- 现有原型**尚未验证**：真实两台手机安装运行、真实麦克风/锁屏后台、真实通知到达、真实 GPT-6.3 音频请求。
- 本 V2 目录目前是设计与文档：**尚未写 V2 正式代码**；下一步按评审后的设计实现，并用两台真机完成 [PRD 验收脚本](PRD.md#92-90-秒验收脚本)。

