# B20 本机启动交接包（B-r2）

本目录把后端、子女 Web 和本地运行管理脚本放在同一个工作区入口，供验收/演示电脑按需启动，**不安装 Windows 服务、不写注册表、不要求管理员权限**。运行数据、PID 状态和日志都留在本机临时目录。

## 1. 文件

| 文件 | 用途 |
|---|---|
| `start-local.ps1` | 后台启动后端（默认 `0.0.0.0:8000`），等待健康检查 200 后写本机状态文件并打印 URL |
| `launch_local.py` | `start-local.ps1` 调用的无窗口分离启动器（`close_fds`，避免后台服务占用调用方 stdout 管道） |
| `status-local.ps1` | 检查受管进程和 `/api/v1/health`，不打印 Token |
| `stop-local.ps1` | 校验 PID 命令行归属后停止受管进程并移除状态文件；不删数据库和配置 |
| `../server.py`、`../anban/` | 后端源码（SQLite、HTTP API、WS） |
| `../../web/family/` | 同源 `/family` 网页及本地静态资源 |

不复制旧原型、不依赖 Android SDK/ADB、不读取其他机器路径。

## 2. 快速开始（工作区根目录）

```powershell
powershell -ExecutionPolicy Bypass -File V2/backend/local-kit/start-local.ps1
powershell -ExecutionPolicy Bypass -File V2/backend/local-kit/status-local.ps1
powershell -ExecutionPolicy Bypass -File V2/backend/local-kit/stop-local.ps1
```

`start-local.ps1` 成功时会输出（路径为本机临时目录，不含 Token）：

```text
status=running
pid=<本机进程号>
family_url=http://127.0.0.1:8000/family
health_url=http://127.0.0.1:8000/api/v1/health
data_dir=<本机临时目录>\anban-v2
config_path=<本机临时目录>\anban-v2\config.json
state_file=<本机临时目录>\anban-v2\service.json
log_file=<本机临时目录>\anban-v2\server.err.log
lan_url_hint=http://<this-pc-lan-ip>:8000/family
```

同一数据目录重复执行 `start-local.ps1` 会输出 `status=already_running`，不会启动第二份进程。

### 自定义端口/数据目录

```powershell
powershell -ExecutionPolicy Bypass -File V2/backend/local-kit/start-local.ps1 -BindHost 127.0.0.1 -Port 18000 -DataDir "$env:TEMP\anban-demo" -Quiet
powershell -ExecutionPolicy Bypass -File V2/backend/local-kit/status-local.ps1 -DataDir "$env:TEMP\anban-demo"
powershell -ExecutionPolicy Bypass -File V2/backend/local-kit/stop-local.ps1 -DataDir "$env:TEMP\anban-demo"
```

三个脚本的 `-DataDir` 必须一致；`server.err.log` 仍在同一本机临时数据目录中，日志不记录请求体、鉴权头或 Token。脚本先校验状态文件里的 PID 命令行包含 `server.py` 和对应数据目录，才允许停止，避免 PID 复用误杀其它进程。

## 3. Token 怎么交接

任选一种，Token 都**不写工单、讨论、README、URL 或共享文件**：

1. **自动生成（推荐）**：启动前不设 `ANBAN_ELDER_TOKEN` / `ANBAN_FAMILY_TOKEN`。后端首次启动在 `data_dir\config.json` 生成两个互异随机 Token。演示人员在本机打开该文件，分别填入老人手机/APK 与子女网页/APK。`config.json` 位于本机临时目录，不提交、不共享。
2. **运行环境显式注入**：在启动服务的同一 PowerShell 进程中设置两个互异变量后再运行脚本；子进程继承后优先于 `config.json`。再次强调：不要粘贴到任务回执或讨论记录。

`status-local.ps1` 和 `stop-local.ps1` 都不需要读取 Token。健康检查与 `/family` 也不暴露 Token。

## 4. 本机验收操作（脱敏检查表）

1. `start-local.ps1` 后运行 `status-local.ps1`，确认 `health_ok=True`、`status=running`。
2. 浏览器打开 `family_url`（局域网另一设备可用 `lan_url_hint` 中的本机 IP 替换占位符），输入 `FAMILY_TOKEN` 后应看到“已连接 · 每 2 秒自动刷新”和空态。
3. 用 B30 工具或老人端发普通/紧急合成事件，确认 3 秒内页面出现目标，紧急卡片与横幅置顶；点“标记已跟进”后该 ID 进入已跟进且其它卡片不变。
4. 点“断开”或执行 `stop-local.ps1` 模拟断线：页面保留上次列表与统计、显示黄色离线横幅和“立即重试”，不会清空；恢复后 2 秒内自动重连，按完整快照对账，不产生重复 ID；也可点“立即重试”。
5. 需要让真机访问时，确保电脑和手机同一 Wi-Fi（手机填电脑局域网 IP:8000）或按 A 端说明使用 `adb reverse tcp:8000 tcp:8000`；USB/ADB 操作只由 A 端负责。
6. 结束后执行 `stop-local.ps1`；若只是暂停演示请保留数据目录，若要换场次可指定新的 `-DataDir`。

## 5. 已知边界与真实浏览器补证

- AStudio 内置浏览器把 `input[type=password]` 视为人工登录字段，禁止自动化输入，所以 B 端没有在真实浏览器中自动完成 Token 输入后的页面操作。B 端已交付：
  - 初始页真实浏览器加载与静态资源/ CSP 验证；
  - **真实 `app.js` + 真实本地 HTTP 后端 + 真实 2 秒时钟 + 模拟 DOM** 的端到端延迟、跟进、断线保留、重启恢复和重连对账测试（见 `../evidence/b-r2-live-e2e.json`）。
- 按 QA 2026-12-19 00:05 要求：该缺证已明确注明，并与 A10 本机实测共用结果——请 A 端按 [B-r2-A10 真实浏览器交接](../../backend/evidence/B-r2-A10-real-browser-handoff.md) 在第 4 节操作后记录真实浏览器实测结果；B 端不把模拟 DOM 结果写成真实浏览器全链路通过。
- 系统通知、锁屏、APK 接收与 USB 转发属于 A 端范围；B 端未操作真机。
