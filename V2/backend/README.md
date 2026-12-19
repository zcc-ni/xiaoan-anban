# 安伴 V2 · B 端后端（B-r2）

本目录实现接口基线 01 的本地轻后端、SQLite 持久化、子女 WebSocket 广播、`/family` 同源托管、B30 合成事件工具与回归。只使用 Python 标准库（Python 3.11+；当前实测 3.12.13、SQLite 3.53.1），不依赖本机 ADB、Android 工程或外网。

- **B-r2**：在 B-r1 基础上补齐 B20 本机启动交接/离线重试/真实后端延迟与断线重连验证，以及 B30 合成事件工具；接口与 B-r1 保持兼容。
- **B-r1 证据保留**：`evidence/g1-backend-report.json`、`evidence/g1-web-report.json`、`evidence/B-r1-family-auth.png`、`evidence/B-r1-summary.md` 不覆盖；见 [evidence/B-r2-summary.md](evidence/B-r2-summary.md) 与历史记录。

## 1. 快速启动（从工作区根目录执行）

### 方式 A：B20 本机交接包（后台启动/状态/停止）

```powershell
powershell -ExecutionPolicy Bypass -File V2/backend/local-kit/start-local.ps1
powershell -ExecutionPolicy Bypass -File V2/backend/local-kit/status-local.ps1
powershell -ExecutionPolicy Bypass -File V2/backend/local-kit/stop-local.ps1
```

`start-local.ps1` 在后台启动后端，等待健康检查 200 后打印 `family_url`、`health_url`、`data_dir`、`config_path`、`state_file`、`log_file` 并写本机 `service.json`；不打印 Token、不安装服务。详见 [local-kit/README.md](local-kit/README.md)。

### 方式 B：前台运行（B-r1 可复现入口）

```powershell
powershell -ExecutionPolicy Bypass -File V2/backend/run.ps1
```

- 默认监听 `0.0.0.0:8000`，同源网页为 `http://127.0.0.1:8000/family`。
- `run.ps1` 依次寻找 `ANBAN_PYTHON`、PATH 中可用的 Python 3.11+、AStudio 随附 Python；始终不写死本机用户路径。
- 可选参数：`-BindHost 127.0.0.1 -Port 8000 -DataDir <本机临时目录> -Quiet`；也可直接运行 `python V2/backend/server.py`。
- 运行数据默认放在 Python 临时目录下的 `anban-v2/`（Windows 通常为 `%TEMP%\anban-v2\`）：`anban.db` 与首次生成的 `config.json`。不写入共享工作区或 Android 目录。

健康检查（无需鉴权）：

```powershell
curl.exe -s -i http://127.0.0.1:8000/api/v1/health
```

期望：`HTTP/1.1 200 OK`，正文严格为 `{"ok":true}`。

## 2. 运行时 Token 配置

Token 只允许来自运行时配置，不写入源码、README、工单、日志、URL 或讨论记录。

方式 A（推荐演示前显式设置）：启动服务前在**运行服务的本机进程环境**同时设置两个互不相同、无空格的变量：

```powershell
$env:ANBAN_ELDER_TOKEN = "<本机临时设置老人端 Token>"
$env:ANBAN_FAMILY_TOKEN = "<本机临时设置子女端 Token>"
powershell -ExecutionPolicy Bypass -File V2/backend/run.ps1
```

方式 B（本机自动生成）：不设置上述环境变量即可。首次启动会生成随机 Token 写入数据目录的 `config.json`，权限在支持的平台设为仅当前用户可读；启动日志只打印数据目录与配置路径，不打印 Token 值。演示人员在**本机**读取该文件后输入到老人端/子女页；不要把文件内容复制进共享目录或工单。

只设置其中一个变量、两个变量相同、含空白或配置文件损坏时，服务会拒绝启动并给出不含密钥的错误信息。

## 3. 接口与状态规则

完整基线见 [CONTRACT.md](../tasks/CONTRACT.md)。实现补充如下，均不新增客户端字段：

| 方法与路径 | 角色 | 行为 |
|---|---|---|
| `GET /api/v1/health` | 公开 | `200 {"ok":true}` |
| `GET /family`、`/family/*` | 公开 | 同源托管 `V2/web/family/` 静态资源；只允许固定白名单文件名 |
| `POST /api/v1/voice/reports` | 老人 Bearer | 严格校验；创建、去重、关闭或忽略；成功 `200 {"eventId","result","reminderId"}`；无效 `422 {"error":"invalid_request"}` |
| `GET /api/v1/inbox` | 子女 Bearer | 只返回 `OPEN` / `FOLLOWED_UP`；字段严格为 `id/category/summary/status/createdAt/priority` |
| `POST /api/v1/inbox/{id}/follow-up` | 子女 Bearer | 要求空请求体；成功/重复跟进 `200 {"id","status":"FOLLOWED_UP"}`；不存在或已关闭 `404 {"error":"not_found"}` |
| `WS /api/v1/child/stream` | 子女 Bearer | 握手成功后接收文本帧 `{"type":"inbox_changed"}`；支持 ping/pong 与 close |

鉴权规则：

- 缺失、格式错误或无效 Token → `401 {"error":"unauthorized"}`。
- 角色不符 → `403 {"error":"forbidden"}`（例如老人 Token 访问 `/inbox` 或 WS）。
- 同一路径的错误统一为 `{"error":"代码"}`；未知路由为 404，方法不符为 405。

上报校验与脱敏边界：

- 顶层只允许架构 §4.1 字段；`targetReminderId` 只在 `RESOLVED` / `DENY` 中允许且必填。`segment` 只允许 `startedAt/startMs/endMs`。
- 任何位置出现 `audio`、`transcript`、完整文本或其他未知字段均返回 `422`，且不写入提醒或 `eventId` 映射。
- `version` 必须为 `1`；`startedAt` 必须含时区且可解析；`startMs/endMs` 为非负整数且 `endMs >= startMs`。
- `OPEN`：仅接受 `REPAIR/OTHER` + `NORMAL`、`needReminder=true`、非空摘要。
- `ALERT`：仅接受 `topic=URGENT`、`priority=URGENT`、`needReminder=true`，摘要必须精确等于固定最小模板 `老人端检测到可能的安全求助，请立即联系确认。`。
- `IGNORE`：`needReminder=false`，不创建提醒；`RESOLVED` / `DENY`：`needReminder=false`、摘要为空串、必须带 `targetReminderId`。
- 每个已接受的 `eventId`（包括 `IGNORED`）都落库去重；重放同一 `eventId` 返回原 `reminderId` 与 `DUPLICATE`，不重建、不广播。
- `RESOLVED` / `DENY` 只按 `targetReminderId` 关闭匹配的普通活动提醒（`OPEN` 或 `FOLLOWED_UP`）；目标缺失、已关闭、格式不对或为紧急提醒时返回 `IGNORED`、`reminderId=null`，不按主题猜测、不批量处理。
- 请求体上限 64 KiB；无效上报不会写入提醒或事件映射。
- SQLite 只建 `reminders` 与 `events` 两张表，没有音频/转写/完整文本列；服务不记录请求体或鉴权头。

广播时机：

- 仅在真正发生状态变更时广播 `inbox_changed`：新建提醒、`OPEN → FOLLOWED_UP`、普通提醒被 `RESOLVED` / `REVOKED`。
- 重复 `eventId`、`IGNORE`、`IGNORED`、重复跟进、关闭后 404 均不广播。
- I04 排序为紧急优先，其次按内部递增 ID 倒序（新提醒在前）；网页再分为待跟进/已跟进两组并保持紧急优先。

## 4. 回归入口

### 4.1 B-r2 全量回归（推荐）

```powershell
powershell -ExecutionPolicy Bypass -File V2/backend/test-r2.ps1
```

需要 Python 3.11+ 与 Node.js 18+（分别可用 `ANBAN_PYTHON`、`ANBAN_NODE` 指定）。依次运行：

1. `tests/test_contract.py`（16 项）：B-r1 契约/G1 回归，真实 HTTP/WS 套接字、临时端口、临时 SQLite、随机临时 Token、合成事件。
2. `V2/web/tests/family-web.test.cjs`（9 项）：网页纯逻辑与模拟 DOM/fetch/时钟行为。
3. `tests/test_synthetic_events.py`（10 项）：B30 合成事件工具子进程自测（创建普通/紧急、原 ID 重放、指定目标关闭/撤销、错误与隐私边界）。
4. `V2/web/tests/live-family-e2e.cjs`（1 项含 9 条断言）：真实 `app.js` + 真实本地后端 + 真实 2 秒时钟 + 模拟 DOM 的写入至页面延迟、跟进、断线保留、重启重连与对账检查（约 20 秒）。

生成 B-r2 脱敏报告（新文件名，不覆盖 B-r1 报告）：

```powershell
powershell -ExecutionPolicy Bypass -File V2/backend/test-r2.ps1 -ReportDir V2/backend/evidence
```

写出：`V2/backend/evidence/b-r2-g1-backend.json`、`b-r2-g1-web.json`、`b-r2-b30-tool.json`、`b-r2-live-e2e.json`。已有脱敏结果见 [evidence/B-r2-summary.md](evidence/B-r2-summary.md)。

### 4.2 B-r1 基线入口（保留可复现）

```powershell
powershell -ExecutionPolicy Bypass -File V2/backend/test.ps1
```

运行前两项（16 项 + 9 项）。基线入口保留 B-r1 版本标注；B-r2 全量入口 `test-r2.ps1` 以 `--version B-r2` 运行同一套用例。需要留报告时用 `-ReportDir <目录>`；**不要再指向现有 `V2/backend/evidence` 覆盖 B-r1 的 `g1-*-report.json`**，请另存到本机临时目录或新文件名。单独运行：`python V2/backend/tests/test_contract.py`、`node V2/web/tests/family-web.test.cjs`（均为 B-r1 标注）；B-r2 标注用 `test-r2.ps1` 或给脚本加 `--version B-r2`。

### B30 合成事件工具

详见 [tools/README.md](tools/README.md)。工作区根目录示例：

```powershell
powershell -ExecutionPolicy Bypass -File V2/backend/tools/synthetic-events.ps1 create-normal --event-id evt-repair-1
powershell -ExecutionPolicy Bypass -File V2/backend/tools/synthetic-events.ps1 create-urgent --event-id evt-fall-1
powershell -ExecutionPolicy Bypass -File V2/backend/tools/synthetic-events.ps1 replay --event-id evt-repair-1
powershell -ExecutionPolicy Bypass -File V2/backend/tools/synthetic-events.ps1 resolve --target r-1 --event-id evt-resolve-1
powershell -ExecutionPolicy Bypass -File V2/backend/tools/synthetic-events.ps1 revoke --target r-2 --event-id evt-revoke-1
powershell -ExecutionPolicy Bypass -File V2/backend/tools/synthetic-events.ps1 inbox
```

## 5. 测试覆盖（16 项后端 + 9 项网页 + 10 项 B30 工具 + B20 实时链路）

- 健康检查、同源 `/family` 与静态资源、路径穿越拦截、CSP/安全头。
- 缺失/错误 Token、角色越权、非 ASCII 鉴权头、WS 握手 401/403。
- 39 组无效上报（未知字段、嵌套 audio/transcript、枚举/类型/时间/模板/目标错误）均为 422 且不污染状态或事件映射。
- QA G1 六例：修灯跟进保留、修好移除、跟进后修好、跟进后拒绝、跌倒与修灯并存时修好、跌倒与修灯并存时拒绝。
- 两条维修并存、按 ID 只关闭目标、紧急不可被普通 `RESOLVED` / `DENY` 清除、目标缺失/已关闭/紧急均 `IGNORED`。
- `eventId` 重放（含冲突载荷、关闭后重放、并发 24 次）不重建/不重复广播；重启后状态与去重仍持久化。
- WS 双客户端扇出、只在实际变更时广播、ping/pong。
- 网页：内嵌核心校验、紧急置顶与分组、2 秒串行轮询、离线保留旧数据并恢复、格式异常保留、空态、跟进空 body 与 404 刷新、失败可重试、401 暂停与重连、隐藏页暂停/回前台立即刷新、Token 不写浏览器存储/URL。
- B30 工具：固定普通/紧急创建、精确原 ID 重放、指定目标关闭/撤销、不误伤其他维修与紧急、缺失/错误 Token 恢复、拒绝任意摘要/Token 参数、本地重复 ID 拒绝。
- B20 实时链路：真实 `app.js` + 真实本地 HTTP/SQLite + 真实 2 秒时钟（模拟 DOM），覆盖三次写入至页面显示 ≤3 秒、两项跟进、断线保留旧列表与立即重试按钮、同端口重启恢复/自动重连、重连后关闭/新建/重放按 ID 对账、断开停止轮询。

## 6. 当前边界与遗留

- B00/B10/B11 的 B-r1 分项已由协调人通过；B-r2 新增 B20、B30 提测内容，不重复已通过派次。
- **真实浏览器登录后操作仍缺证**：AStudio 内置浏览器禁止自动填写 `password` 字段；B 端仅用真实内置浏览器验证初始加载/CSP，没有冒称完成浏览器内登录。按 QA 要求，真实 `app.js` + 真实 HTTP + 真实时钟 + 模拟 DOM 已覆盖等价流程，交接步骤见 [evidence/B-r2-A10-real-browser-handoff.md](evidence/B-r2-A10-real-browser-handoff.md)，需与 A10 本机实测共用结论。
- 真机、ADB、Android 通知、USB 转发及 A30 真机对账属于 A 端；B 端未操作、未验证。
- 当前仅提供局域网 HTTP 演示基线，不做 TLS、设备配对、长期云存储；请只在可信局域网内演示。
- 实际可核实开发模型：AStudio `astron_context` 返回 `caller.model = xdeepseek-flash-in`；与任务指定 `dsv4.1flash` 的对应关系未核实，不改动应用语音模型。
