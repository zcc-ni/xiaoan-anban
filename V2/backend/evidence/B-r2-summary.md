# B-r2 脱敏自测结果（B20 / B30）

- 版本：`B-r2`（保留 B-r1 报告不修改）
- 记录时间：2026-12-19 00:15:22 +08:00
- 执行方：客户机 B（AStudio）。实际可核实模型：AStudio `astron_context` 返回 `caller.model=xdeepseek-flash-in`；与指定 `dsv4.1flash` 的映射未核实。
- 环境：Windows NT 10.0.26300.0；Windows PowerShell 5.1.26100.10248；Python 3.12.13；SQLite 3.53.1；Node.js v24.19.0。
- 范围：B20 本机启动交接、网页错误恢复/断线重连、写入到页面 ≤3 秒证据；B30 合成事件工具。只使用合成数据、临时数据目录与临时 Token；无真实音频、问答原文、设备序列号或生产凭据。

## 1. 一条命令 B-r2 全量回归

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File V2/backend/test-r2.ps1 -ReportDir V2/backend/evidence
```

| 套件 | 结果 | 用时 | 报告 | SHA-256 |
|---|---|---|---|---|
| 后端契约/G1 | 16/16 PASS | 6.938s | `b-r2-g1-backend.json` | `3b56732aa92f683db3deede6fb67dcb57201d6ccedb5185eec79694d705d1cba` |
| 网页行为 | 9/9 PASS | 0.01s（模拟时钟） | `b-r2-g1-web.json` | `7537276d44e34bb478efa76c320ca7af0b9520f7eee0275d6db7ef33d497957c` |
| B30 合成事件工具 | 10/10 PASS | 21.594s | `b-r2-b30-tool.json` | `56089071f147811f9399bc5291216431a8300642f6d197489317b2b0daef1867` |
| B20 实时链路/断线恢复 | PASS（9 条断言） | 19.496s | `b-r2-live-e2e.json` | `cf243760d2f5e89fb08fcd09655d33f62020aaf502ab2f7c464fec1af5a81777` |

B-r1 已通过报告保持未修改（SHA-256 与 QA 验收时一致）：

- `g1-backend-report.json`: `c2a2893a404e569ad3fc78c3eaf851c70103dc04c91e90c301698b307e23606f`
- `g1-web-report.json`: `600d62fb7ada4dece4869ae8d95265e31329ef1c1020e24f4615619e9f45ebc5`
- `B-r1-family-auth.png`: `8c40314cecbb9f4456ec785e3065a3285d8acb837b12130093ebb4c4e0b6cc86`

## 2. B20：网页错误恢复与本机启动交接

### 2.1 网页增强

- B-r1 已有：紧急置顶与横幅、待跟进/已跟进分组、空态、2 秒串行轮询、离线保留旧数据、401 暂停/重连、404 刷新、失败重试。
- B-r2 新增：离线横幅内“立即重试”按钮（离线/网络错误时可立即触发一次拉取，提交中或鉴权失败时禁用）；恢复后以服务端完整活动集合按 ID 替换旧列表，不残留关闭项、不产生重复；断开时停止轮询并清空内存 Token。
- 页面版本标识更新为 `B-r2`；无外部脚本/样式/字体，Token 不写浏览器存储/Cookie/URL。

### 2.2 本机启动交接包（`V2/backend/local-kit/`）

- `start-local.ps1`：通过 `launch_local.py` 无窗口分离启动后端，等待健康检查 `{"ok":true}` 后将 PID/URL/数据目录/日志路径写入本机临时目录 `service.json`；重复启动返回 `already_running`；不打印 Token、不装服务。
- `launch_local.py`：使用 `close_fds` 与显式日志文件句柄，避免后台服务占用调用方 stdout 管道（实测被上层 PowerShell 捕获输出时可在 4.3 秒内完成 start/status/stop，不再挂起）。
- `status-local.ps1`：只检查受管 PID 与 health，不读取/输出 Token。
- `stop-local.ps1`：校验 PID 命令行包含 `server.py` 和对应数据目录后才停止，避免 PID 复用误杀；不删除数据库与配置。
- 手工验证（临时端口/临时目录/临时 Token，无真实凭据）：start=0、status=0（`status=running`）、再次 start=0（`already_running`）、stop=0、停止后 status=1（`not_running`）、监听端口已释放。
- 交接步骤与 Token 方式见 `V2/backend/local-kit/README.md`。

### 2.3 实时链路、延迟与断线恢复证据（`b-r2-live-e2e.json`）

测试性质：真实 `V2/web/family/app.js` 在模拟 DOM 中运行，真实 Node `fetch` 连接真实本地 Python 后端进程与临时 SQLite，使用真实墙钟 2 秒轮询。**不是真实浏览器、不是 Android 真机**，不替代 A 侧实机/浏览器验证。

- 初始：Bearer 连接成功，展示空态，Token 输入框值已清空。
- 写入到页面显示（目标 ≤3000ms）：

| 事件 | reminderId | 后端写入耗时 | 后端响应到页面 DOM 出现 | 请求发起到 DOM 出现 |
|---|---|---|---|---|
| 普通维修 1 | `r-1` | 10.13ms | **2006.67ms** | 2016.89ms |
| 普通维修 2 | `r-2` | 15.85ms | **2004.38ms** | 2020.24ms |
| 紧急求助 | `r-3` | 16.88ms | **2013.98ms** | 2030.87ms |

- 并发并存：两张普通维修与一张紧急并存，不合并；紧急 `r-3` 置顶并显示紧急横幅与统计。
- 页面跟进：点击 `r-1` 的跟进按钮后 `29.95ms` 反映到 DOM；后端 `r-1=FOLLOWED_UP`，`r-2/r-3=OPEN`。
- 断线：终止后端后 `2014.17ms` 检测到离线；黄色“连接中断”横幅出现、旧列表保留（待跟进 `r-3,r-2`、已跟进 `r-1`）、紧急横幅仍在、“立即重试”按钮存在且可点。
- 重启恢复：同一端口/数据目录重启后 `2012.24ms` 自动恢复“已连接”并完成快照对账，无重复 ID。
- 重连后对账：关闭 `r-2` 后 `1987.5ms` 从页面消失；新建 `r-4` 后 `1999.82ms` 出现；紧急保持置顶；重放原 `eventId` 返回 `DUPLICATE` 且不新增卡片；断开按钮停止轮询。

### 2.4 真实浏览器边界与 A10 共用补证

- 真实 AStudio 内置浏览器已打开 B-r2 的 `/family`：HTML、CSS、`family-core.js`、`app.js` 均返回 200；日志无页面 CSP/JS 错误（仅有宿主自身 debug 控制日志）。
- **缺证**：内置浏览器把 `input[type=password]` 视为人工登录字段，禁止自动填写，因此 B 端没有真实浏览器内输入 Token 后跟进的自动证据。尝试保存 B-r2 初始页截图时浏览器返回 `BrowserMalformedResponse`（retryable=false），未重试；保留 B-r1 初始页脱敏截图 `B-r1-family-auth.png`。
- 已按 QA 要求注明缺证并交付 [B-r2-A10-real-browser-handoff.md](B-r2-A10-real-browser-handoff.md)，供 A10 在本机真实浏览器中补测并与 B 端结果共用；B 端未把模拟 DOM 结果表述为真实浏览器通过。

## 3. B30：合成事件工具（`V2/backend/tools/`）

- 入口：`synthetic-events.ps1`（自动寻 Python）或 `python V2/backend/tools/synthetic_events.py`。
- 命令：`create-normal`（`REPAIR`/`OTHER` 固定合成摘要）、`create-urgent`（固定 URGENT/ALERT 模板）、`replay --event-id`（重放本地保存的完全相同 payload）、`resolve --target`、`revoke --target`、`inbox`、`events`。
- 安全/对账：只接受固定合成摘要，拒绝 `--summary`/`--token` 任意参数；Token 仅从进程环境或本机 `config.json` 读取且不出现在输出/状态；状态文件保存在本机临时数据目录；发送前先记录原 payload，网络/Token 失败后可用同一 `eventId` 精确恢复；不猜测或批量关闭目标。
- 自测：10/10 通过，涵盖普通/紧急创建、两条维修并存、按原 ID 重放不重复、指定目标关闭/撤销、紧急/其他维修不被误删、缺失与错误 Token、错误后精确恢复、本地重复 ID 拒绝、空列表与自动 ID 唯一。
- 包装脚本手工冒烟（真实本地后端）：`create-normal evt-wrap-n1` → `CREATED r-1`；`create-urgent evt-wrap-u1` → `CREATED r-2`；`replay evt-wrap-n1` → `DUPLICATE r-1`；`resolve --target r-1` → `RESOLVED r-1`；`inbox` 只剩紧急 `r-2`。
- 使用与 APK 配合步骤见 `V2/backend/tools/README.md`；A30 真机双渠道通知/锁屏/两端跟进对账未由 B 代测。

## 4. 遗留与待验收

- B20、B30（01 轮派次 1，版本 `B-r2`）等待 Codex 验收；B 端不自行判定通过，不重复已通过的 B00/B10/B11 派次 1。
- 真实浏览器登录后交互证据待 A10 本机补测（见交接文件）；A30 真机对账待 A 端执行。
- 浏览器截图工具 B-r2 初始页保存失败且返回不可重试错误，未伪造新截图；真实页面加载由 DOM 观察与网络/控制台日志佐证。
