# B-r1 脱敏自测结果（B00 / B10 / B11）

- 版本：`B-r1`
- 记录时间：2026-12-19 00:03 +08:00
- 执行方：客户机 B（AStudio）。实际可核实模型：AStudio `astron_context` 返回 `caller.model=xdeepseek-flash-in`；与任务指定 `dsv4.1flash` 的对应关系未核实。
- 环境：Windows NT 10.0.26300.0；Windows PowerShell 5.1.26100.10248；Python 3.12.13；SQLite 3.53.1；Node.js v24.19.0。
- 数据边界：只使用合成事件、临时数据目录与运行时生成的临时 Token；无真实语音、问答原文、设备序列号、生产凭据或本机绝对路径写入本证据。

## 1. 启动与健康（B00）

| 项目 | 命令 | 实际结果 |
|---|---|---|
| 默认配置 | Python 调用 `load_config(data_dir=<临时目录>)`，不设 Token 环境变量 | `host=0.0.0.0`、`port=8000`；自动生成互异随机 Token 的 `config.json`；数据目录初始化成功 |
| 根目录启动脚本 | `powershell -NoProfile -ExecutionPolicy Bypass -File V2/backend/run.ps1 -BindHost 127.0.0.1 -DataDir <临时目录> -Quiet`（未传 `-Port`） | 默认 8000 监听成功；`GET /api/v1/health` 返回 200 `{"ok":true}`；退出后 8000 已释放 |
| 同源网页启动 | 另一次显式临时端口启动，`GET /family` | 200，返回含“小安”的子女 HTML；同源 CSS/JS 均 200 |
| Token 日志卫生 | 16 项后端回归中的 CLI 启停用例 | 生成的 Token 未出现在 stdout/stderr；复用数据目录重启后可用原 Token 访问 `/inbox` |

## 2. 一条命令 G1 回归（B10 + B11）

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File V2/backend/test.ps1 -ReportDir V2/backend/evidence
```

- 后端：16/16 通过，0 失败、0 错误、0 跳过；用时 6.125s；报告时间 `2026-12-18T16:02:47Z`。
- 网页：9/9 通过，0 失败；用时 0.01s（模拟时钟）；报告时间 `2026-12-18T16:02:53Z`。
- 语法检查：`python -m compileall` 与 `node --check` 均通过；随后清理了 Python 缓存目录，不纳入交付。
- 报告文件：
  - `V2/backend/evidence/g1-backend-report.json`（SHA-256 `c2a2893a404e569ad3fc78c3eaf851c70103dc04c91e90c301698b307e23606f`）
  - `V2/backend/evidence/g1-web-report.json`（SHA-256 `600d62fb7ada4dece4869ae8d95265e31329ef1c1020e24f4615619e9f45ebc5`）

### QA G1 六条状态用例（均 PASS）

| 用例 | 后端测试 | 观察结果 |
|---|---|---|
| 修灯 → 跟进 | `test_g1_1_follow_up_keeps_repair` | 记录保留为 `FOLLOWED_UP`；重复跟进仍 200；兼容 A 端空 body + JSON Content-Type |
| 修灯 → 修好 | `test_g1_2_resolved_removes_repair` | 按目标 ID 返回 `RESOLVED` 并移出活动列表；关闭后跟进 404；重放返回 `DUPLICATE` 与原 ID |
| 修灯 → 跟进 → 修好 | `test_g1_3_resolved_after_follow_up` | 已跟进普通提醒可被指定目标关闭并移除 |
| 修灯 → 跟进 → 拒绝 | `test_g1_4_deny_after_follow_up` | 已跟进普通提醒可被指定目标撤销并移除 |
| 跌倒 + 修灯 → 修好修灯 | `test_g1_5_and_6_urgent_survives_repair_resolve_and_deny` | 只关闭修灯，紧急提醒仍保留且置顶 |
| 跌倒 + 修灯 → 拒绝修灯 | 同上 | 只撤销修灯，紧急提醒仍保留；普通 `RESOLVED` / `DENY` 指向紧急提醒返回 `IGNORED` 且不移除 |

### 其他已验证项

- 两条维修提醒并存，互不合并；跟进或关闭第一条不影响第二条。
- `eventId` 重放在 `IGNORE`、`CREATE`、`RESOLVED` 及冲突载荷下均返回原映射；关闭后重放不复活；24 并发同 `eventId` 仅 1 次创建、1 次 WS 广播。
- 缺失/无效 Bearer 为 401，角色不符为 403；非 ASCII 鉴权头不导致 500；WebSocket 握手同样执行 401/403。
- 顶层与 `segment` 内未知字段（含 `audio`、`transcript`）、错误枚举/类型/时间/目标/模板等 39 组无效输入全部 422，状态不变且不占用 `eventId`。
- 目标缺失、格式不对、已关闭或紧急时 `RESOLVED` / `DENY` 返回 `IGNORED`、`reminderId=null`，不猜测目标。
- WS 双客户端收到广播；仅新建、首次跟进、关闭/撤销实际变更时广播；重复创建/忽略/IGNORED/重复跟进/404 不广播；ping/pong 通过。
- SQLite 重启后保留列表、状态和去重映射；库表不含音频/转写列。
- 网页 9 项：字段与紧急优先排序、内存 Token、2 秒串行轮询、离线保留与恢复、格式异常、空态、跟进 200/404、失败可重试、401 暂停与重连、后台暂停/回前台刷新。

## 3. 真实浏览器与模拟边界

- **真实浏览器**：使用 AStudio 内置浏览器打开临时服务器的 `/family`，页面与 CSS、core JS、app JS 均返回 200；修正 `style-src` 以兼容宿主浏览器控件注入后，重载未出现页面 CSP 报错。初始页脱敏截图：`V2/backend/evidence/B-r1-family-auth.png`。
- **未在真实浏览器自动完成的部分**：内置浏览器把 `input[type=password]` 视为人工登录字段，拒绝自动输入；因此未在真实浏览器中自动输入 Token 并点击后续页面。Token 之后的交互由 Node DOM 行为测试（模拟 DOM/fetch/时钟）与后端真实 HTTP/WS 套接字回归分别覆盖，未把这部分写成“真实浏览器全链路已通过”。
- **模拟与真实区分**：后端测试使用真实本地 HTTP/WS 服务、真实 SQLite 文件与真实线程并发，事件为合成；网页行为测试使用模拟 DOM/fetch/时钟；浏览器检查使用真实内置浏览器但停在 Token 输入前；未使用 Android 真机、ADB、真实音频或外部模型。
- **跨端同一 ID 联调**：当前 B 端由同一套契约字段和 ID 完成创建、网页逻辑跟进与关闭；与 A 端真机/样例 APK 的同 ID 现场联调尚待协调人切换真实后端后验收，B 未自行声称通过。

## 4. 待协调人验收与后续

- 本轮提测 B00、B10、B11（`01` 轮，派次 1，版本 `B-r1`），不自行判定验收通过。
- B20、B30 在任务板仍为“待前置”，本轮未接单、未声明完成。网页现已具备紧急置顶、空态、离线保留/恢复基础，待 B20 正式派发后按验收项完善；B30 重放脚本待派发后实现。
