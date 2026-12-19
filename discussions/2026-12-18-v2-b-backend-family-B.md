# 2026-12-18 V2 B 端实现记录（B00 / B10 / B11）

- 记录方：客户机 B（AStudio）
- 任务轮次：`01` 轮，派次 1
- 交付版本：`B-r1`
- 实际可核实模型：AStudio `astron_context` 返回 `caller.model=xdeepseek-flash-in`；与任务指定 `dsv4.1flash` 的对应关系未核实。该差异仅记录开发工具事实，不改变应用语音模型。

## 用户需求与输入

用户要求以 B 开发工程师身份读取 `AGENTS.md`、`V2/tasks/PROMPT-B.md`、`V2/TASKS.md`、`V2/tasks/B.md`、`V2/tasks/CONTRACT.md`、`V2/tasks/QA.md`，以任务板为唯一派发来源，只执行派给 B 且未提测的任务，自行完成后端、数据库、子女 Web、接口与模拟事件测试，在 `V2/tasks/B.md` 末尾追加回执，完成后继续监听任务板，空闲每 60 秒轮询，不能持续轮询时如实报告。

开工时任务板派发状态：

- B00：已派发，待回执（建立可复现启动命令与健康检查）。
- B10：已派发（接口 01、幂等、按 ID 操作、WS、G1 回归）。
- B11：已派发（`/family` 最小网页，接入真实 API）。
- B20、B30：待前置，尚未派发，因此不接单、不声明完成。

## 决定

1. 后端只用 Python 标准库，避免安装依赖；HTTP、SQLite、自实现的最小 RFC 6455 WebSocket 同进程运行，默认 `0.0.0.0:8000`。
2. SQLite 采用 WAL、单连接加锁、状态变更与 `eventId` 映射同事务提交；只保存摘要与枚举/时间/状态，不建音频或全文列。
3. 严格校验上报：未知字段（含 `segment` 内）422；`OPEN` 仅接受普通主题/优先级；`ALERT` 必须 `URGENT/URGENT` 且摘要精确为固定模板“老人端检测到可能的安全求助，请立即联系确认。”；`RESOLVED`/`DENY` 必须带目标 ID、`needReminder=false`、空摘要，只关闭匹配的普通活动提醒。
4. 重复 `eventId` 始终返回 `DUPLICATE` 与原 `reminderId`（含 `IGNORED` 的 `null`），不重建、不广播；只有新建、首次跟进、关闭、撤销广播 `inbox_changed`。
5. Token 仅来自进程环境或本机临时数据目录生成的 `config.json`；不写源码、文档、日志、URL；启动脚本自动发现 Python/Node，不写死本机绝对路径。
6. `/family` 使用纯本地 HTML/CSS/JS，不使用原型内存逻辑、外部资源或浏览器存储；Token 仅存 JS 闭包内存。前台每 2 秒在上一次请求完成后再调度下一次，失败保留旧数据并提示，跟进/404 立即刷新，401/403 暂停刷新并要求重新输入。
7. 为兼容 AStudio 内置浏览器控件注入，`/family` 的 CSP `style-src` 允许 `'unsafe-inline'`；脚本仍仅允许同源。页面自身无内联脚本/样式属性。
8. 只修改 `V2/backend/`、`V2/web/`、`V2/tasks/B.md`（追加回执）及本讨论记录；未修改 A 端工程、任务板、契约、QA 或项目公共文件。

## 验证结果

- `powershell -NoProfile -ExecutionPolicy Bypass -File V2/backend/run.ps1`：默认配置核实为 `0.0.0.0:8000`；带临时数据目录与 `-BindHost 127.0.0.1` 实测默认 8000 健康检查 200、`/family` 200，退出后端口释放。
- `powershell -NoProfile -ExecutionPolicy Bypass -File V2/backend/test.ps1 -ReportDir V2/backend/evidence`：
  - 后端契约/G1 回归 16/16 通过：涵盖 G1 六例、两条维修并存、重放、越权、禁传字段 422、紧急不可误删、并发与重启持久化、WS 实际变更广播与 ping/pong。
  - 网页行为测试 9/9 通过：紧急优先、空态、2 秒串行轮询、离线保留/恢复、401 暂停/重连、跟进与 404、失败重试。
- 真实内置浏览器打开 `/family`：HTML/CSS/JS 200，页面初始渲染正常；修正 `style-src` 后无页面 CSP 报错。浏览器工具禁止自动填写 `password` 字段，因此未在真实浏览器自动输入 Token；Token 之后的 UI 行为由 Node DOM 模拟测试与后端真实 HTTP/WS 测试分别覆盖，未宣称真实浏览器全链路通过。
- 脱敏证据：`V2/backend/evidence/B-r1-summary.md`、`g1-backend-report.json`、`g1-web-report.json`、`B-r1-family-auth.png`；`V2/tasks/B.md` 已追加接单、进行中与提测回执。

## 未完成 / 待后续

- 待协调人验收 B00/B10/B11；不自行判定通过。
- 与 A 端真实 APK/样例的同 ID 现场联调尚未进行；等待协调人切换真实后端后验收。
- B20、B30 未派发，未实现 B30 重放脚本，也未正式交付 B20 启动包。
- 任务板监听：当前为交互式单轮会话，完成提测并复查任务板后若仍无新派发，按 60 秒间隔在本会话内检查；会话结束后不保留后台常驻进程；下次恢复先重读任务板与 `V2/tasks/B.md` 末尾。
