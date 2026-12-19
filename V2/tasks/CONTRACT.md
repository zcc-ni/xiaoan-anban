# 接口基线 01 · 双方按此开发

> **即时变更** 先读 V2/tasks/LIVE.md。只允许用户手动开启后真人现场讲话、K40 麦克风和真实模型。禁止播放音频、合成语音、样例、模拟响应、造事件或回放。旧回执及旧测试流程仅供追溯。A40 仅本机 dsh 续做，AStudio 请停止重复领取 A40，保留已有改动并在 B.md 接 B40。


沿用 [架构 §4](../docs/ARCHITECTURE.md) 的请求字段与枚举。以下为本轮细化，接口路径保留 v1。调试与演示均按 LIVE.md 使用现场真人语音。密钥仅运行时配置，不写工单、日志、URL 或源码。

- GET /api/v1/health → 200 {"ok":true}。GET /family 提供同源网页。其余接口 Bearer 鉴权，缺失或无效 401，角色不符 403。
- 老人 POST /api/v1/voice/reports。架构 §4.1 示例为普通创建，ALERT 配 URGENT，固定最小模板。禁止音频、转写及未知字段，包括 segment 内。无效请求 422，不改状态。重复 eventId 不重建、不再广播，返回原 reminderId。成功 200 示例如下。

~~~json
{"eventId":"evt-1","result":"CREATED","reminderId":"r-1"}
~~~

- RESOLVED / DENY 使用新 eventId，增加 targetReminderId，needReminder=false，summary 为空串。仅处理匹配的普通 OPEN 或 FOLLOWED_UP。目标不存在、缺失、已关闭或紧急时返回 IGNORED，不猜测目标。首次拒绝未外发的事项在本机拦截。result 可为 CREATED、DUPLICATE、RESOLVED、REVOKED、IGNORED。无对应提醒时 reminderId 为 null。
- 子女 GET /api/v1/inbox 只给活动集合，category 对应 topic，id 为 reminderId，时间为 UTC ISO 8601。示例见下。

~~~json
{"items":[{"id":"r-1","category":"REPAIR","summary":"家里可能需要修灯，方便时联系确认。","status":"OPEN","createdAt":"2026-12-18T12:00:00Z","priority":"NORMAL"}]}
~~~

- 子女 POST /api/v1/inbox/{id}/follow-up 空请求体，成功或重复跟进均 200 {"id":"r-1","status":"FOLLOWED_UP"}。不存在或已关闭返回 404，客户端刷新列表。错误统一 {"error":"代码"}。
- 每次实际变更后向子女 WS /api/v1/child/stream 广播 {"type":"inbox_changed"}。Android 首连、重连、收到广播即拉列表，断线时 3 秒轮询、5 秒重连。Web 前台每 2 秒串行拉取。失败保留上次成功数据并提示离线。通知按提醒 ID 独立取消。
