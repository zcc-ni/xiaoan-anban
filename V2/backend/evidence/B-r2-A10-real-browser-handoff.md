# B-r2 真实浏览器补证交接（给 A10 / 协调人验收）

- 交接时间：2026-12-19 00:12 +08:00
- 原因：客户机 B 的 AStudio 内置浏览器把 `input[type=password]` 视为人工登录字段，拒绝自动输入，因此 B 端缺“真实浏览器内输入 Token 后跟进”的自动化证据；按 QA 2026-12-19 00:05 要求明确注明缺证，并请 A10 在本机实测共用结果。
- B 端已提供的替代证据（不能冒充真实浏览器）：`b-r2-live-e2e.json`——真实 `app.js`、真实本地 HTTP 后端、真实 SQLite、真实 2 秒时钟与模拟 DOM；包含写入到页面显示、跟进、断线保留、重启重连对账的实测延迟。
- B 端未做任何 A 端/USB/ADB/真机操作；请 A 侧执行并在 A 工单/QA 中记录真实结果。

## 1. 复跑命令（A 本机工作区根目录）

```powershell
# B-r2 全量回归；报告另存 A 本机临时目录，不覆盖共享 B-r1/B-r2 报告
powershell -ExecutionPolicy Bypass -File V2/backend/test-r2.ps1 -ReportDir "$env:TEMP\anban-a10-r2-report"

# 启动本机后端（默认 0.0.0.0:8000；也可指定 -Port/-DataDir）
powershell -ExecutionPolicy Bypass -File V2/backend/local-kit/start-local.ps1
powershell -ExecutionPolicy Bypass -File V2/backend/local-kit/status-local.ps1
```

需要 Python 3.11+ 与 Node.js 18+（或按 B 端 README 指定 `ANBAN_PYTHON` / `ANBAN_NODE`）。Token 从本机进程环境或 `data_dir\config.json` 获取，禁止粘贴到工单/日志/URL/讨论。

## 2. 真实浏览器操作步骤与记录项

1. 浏览器打开 `http://127.0.0.1:8000/family`，输入本机 `FAMILY_TOKEN` 点击“连接”；确认显示“已连接 · 每 2 秒自动刷新”与空态。
2. 用 B30 工具在本机提交合成事件（路径按实际返回 `reminderId` 记录）：
   - `create-normal --event-id evt-a10-repair-1`
   - `create-normal --event-id evt-a10-repair-2`
   - `create-urgent --event-id evt-a10-fall-1`
3. 记录三项：
   - 两次写入（记录 POST 返回完成时刻）到网页出现对应卡片的时间（目标 ≤3 秒；紧急卡片/横幅置顶）；
   - 两张普通卡片并存、紧急不被误删；
   - 点第一张普通卡片“标记已跟进”，确认只有该 ID 移入“已跟进”，再提交 `resolve --target <ID> --event-id evt-a10-resolve-1` 与 `revoke --target <另一 ID> --event-id evt-a10-revoke-1`，确认页面按 ID 更新且紧急仍在。
4. 断线与重连对账：
   - 保持网页打开，执行 `stop-local.ps1`（或断网）后等待约 2 秒：页面应保留上次列表/统计，出现黄色“连接中断”横幅和“立即重试”；
   - 执行 `start-local.ps1` 恢复同一端口/数据目录后等待约 2 秒：页面应自动恢复“已连接”、旧列表不丢不重复；
   - 恢复后提交一次 `replay --event-id evt-a10-repair-1`，确认返回 `DUPLICATE` 且页面不新增重复卡片。
5. 可选：用真实老人 APK 样例对照同一提醒 ID，完成网页/手机同 ID 跟进；真机系统通知与锁屏属于 A30。
6. 结束执行 `stop-local.ps1`。记录浏览器/系统版本、B-r2、命令、实际延迟、截图/日志相对路径、结论；只共享脱敏内容，不共享 Token、设备序列号、真实音频或问答原文。

## 3. B 端待验收项对应

| QA 要求 | B 端状态 | 证据 / 补证 |
|---|---|---|
| 紧急置顶、空态、错误恢复 | B-r2 已实现并自测 | `b-r2-g1-web.json`、`b-r2-live-e2e.json` |
| 本机启动交接 | B-r2 已交付 | `V2/backend/local-kit/README.md`、`start-local.ps1` / `status-local.ps1` / `stop-local.ps1` |
| 写入至页面显示 ≤3 秒 | 真实 HTTP/时钟/模拟 DOM 已实测 1.974–2.029 秒 | `b-r2-live-e2e.json`；真实浏览器请 A 侧补测 |
| 断线恢复与重连对账 | 已实测断线约 2.01 秒提示且保留旧列表，恢复约 2.02 秒自动重连且无重复 | `b-r2-live-e2e.json`；真实浏览器请 A 侧补测 |
| 真实浏览器登录后跟进 | **B 端缺证（password 字段限制）** | 请 A10 按上表操作并回填真实结果 |
| B30 合成事件工具 | B-r2 已实现并自测 10/10 | `V2/backend/tools/README.md`、`b-r2-b30-tool.json`；真机对账留 A30 |
