# A-r1 真实浏览器 / 真实后端 / 真机联调结果（供 A10 验收与 B20 共用）

- 记录时间：2026-12-19 00:47 +08:00
- 执行方：A（DSH 本机）；实际开发模型：未核实（会话标识 `deepseek-v4.1-flash-1214`）
- 实际 B 端版本：**B-r2**（当前工作区 `V2/backend`、`V2/web` 实际代码；`test.ps1` 回归报告内 `version` 也为 `B-r2`；B-r1 报告未被本机修改）
- A 端版本：**A-r1**（`com.xiaoan.v2`，versionCode 10，SHA256 `62e259a48b177dbbe5360359bf58421c117c1145e853d374ab1b4c35d4c9ed9a`）
- 设备：Redmi K40 `M2012K11AC`，Android 13（不记录序列号）
- 浏览器：真实 Google Chrome `159.0.8154.108`（headless，CDP 驱动；真实页面 JS、真实 HTTP、真实 2 秒轮询；非模拟 DOM）
- 运行方式：`a10_real_backend_e2e.py` 启动 B 后端（临时数据目录、演示 Token 仅运行时环境）+ 真实 Chrome + `adb reverse` 真机；未修改 B 端文件
- 证据：[device-real-A-r1.log](device-real-A-r1.log)、[web-family-A-r1.png](web-family-A-r1.png)

## 1. 真实 Chrome 登录 `/family`

- 通过 CDP `Input.insertText` 在真实 `input[type=password]` 输入家庭 Token（脚本只检查长度，不打印 Token），点击“连接”。
- 结果：`dashboard` 显示、`auth-panel` 隐藏、连接条 `已连接 · 每 2 秒自动刷新`；空数据时初始空态正常。
- 对应 B 端 handoff（`B-r2-A10-real-browser-handoff.md`）中“真实浏览器内输入 Token 后操作”的缺证项，由本机实测补齐。

## 2. 同提醒 ID：手机样例 ↔ 真实网页跟进

| 步骤 | 结果 |
|---|---|
| 真机老人端样例 OPEN（修灯） | 真实 B 后端 `CREATED`，`reminderId=r-1` |
| 真实 Chrome `/family` | 2 秒轮询后出现同一 `r-1` 卡片（仅摘要、ID、状态；无私密原文） |
| 真机子女端 I04 | 显示同 `r-1` 摘要与 ID；无完整转写/隐私句 |
| 真实 Chrome 点“标记已跟进” | 反馈“已将 r-1 标记为已跟进。”；卡片移入已跟进；真实后端 `status=FOLLOWED_UP` |
| 真机子女端点“刷新提醒” | 同 `r-1` 显示“已跟进 · 提醒仍保留” |
| 真机老人端再创建新样例并真机点“已跟进” | 新 `r-2` 写入 `FOLLOWED_UP`；真实 Chrome 2 秒轮询自动移入已跟进（含 `r-1`、`r-2`，无重复） |
| 真机 ALERT（摔倒求助） | 新 `r-3` `priority=URGENT`；真实 Chrome 紧急横幅显示 + 紧急卡片置顶；真机子女端显示“【紧急】安全求助” |
| 最终活动集合 | `r-3(OPEN/URGENT)` + `r-1(FOLLOWED_UP,NORMAL)` + `r-2(FOLLOWED_UP,NORMAL)`；紧急未被普通跟进清除 |

真实 Chrome 点击跟进到卡片刻级更新的页面内耗时记录：`webMs=156`（Web 发起跟进，包含立即刷新）；手机发起 `r-2` 跟进后 Web 轮询看到约 `webWaitMs=877`（含观察起点；网页固定 2 秒轮询）。

## 3. 写入至真实页面可见耗时（3 次）

方法：真实 Chrome 页面保持打开；脚本启动 Node watcher（每 50ms 读取真实 DOM 卡片文本），0.6 秒后向真实 B 后端直接 `POST /api/v1/voice/reports` 创建带唯一标记的合成普通提醒；记录 **POST 返回完成时刻** 到 **真实 DOM 卡片可见时刻** 的差值；未使用模拟 DOM/时钟。

| 合成提醒 | reminderId | POST 完成 → 页面可见 |
|---|---|---|
| `A10-VIS-01` | r-4 | **267 ms** |
| `A10-VIS-02` | r-5 | **1306 ms** |
| `A10-VIS-03` | r-6 | **1360 ms** |

三次均 ≤ 3000ms，最大 1360ms（真实 2 秒轮询；与 B20 的模拟 DOM 2004–2014ms 同量级，真实浏览器证据在此）。

## 4. 断线与恢复（真实 Chrome，保持同一后端端口/数据目录）

| 步骤 | 结果 |
|---|---|
| 停止后端进程 | 真实页面在 **1649 ms** 内显示离线状态 `离线 · 保留上次数据`，黄色离线条出现；待跟进/已跟进列表保留（`pending=[r-3,r-4,r-5,r-6]`，`followed=[r-1,r-2]`） |
| 同端口/同数据目录重启后端 | 真实页面约 **2000 ms** 内自动恢复 `已连接 · 每 2 秒自动刷新`，离线横幅消失；列表按 ID 对账一致、无重复、无丢失 |

## 5. 复跑命令与限制

- 从工作区根目录：`python V2\android\tools\a10_real_backend_e2e.py`（需先安装 A-r1；Python 3.11+；本机实测 Python 3.12.14、Node v24.21.0、Chrome 159）。
- 日志：`device-real-A-r1.log` 共 **22/22 PASS**（含上述登录、同 ID 跟进、紧急、3 次可见延迟、断线保留、重连对账；0 失败）。
- 脚本使用演示占位 Token（由运行时环境传给临时后端，并在浏览器真实输入），不打印 Token/序列号，只使用合成数据。
- 上述结果属于 A 端自测与联调观察，**不代替协调人验收**；B20 可引用本文件与日志/截图作为真实浏览器补证。
