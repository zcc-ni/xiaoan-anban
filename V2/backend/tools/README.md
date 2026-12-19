# B30 合成事件工具（`synthetic-events`，B-r2）

本工具在电脑上向本机后端提交**固定合成摘要**事件，用于配合老人 APK、子女 Web、子女 APK 联调与对账。它只生成合成数据，不接受任意摘要或真实语音/全文，也不把 Token 写入输出、状态文件或日志。

## 1. 运行前提

1. 按 [B20 本机启动交接](../local-kit/README.md) 或 [后端 README](../README.md) 在工作区根目录启动后端。
2. 工具默认访问 `http://127.0.0.1:8000`，可用 `--url` 或 `ANBAN_URL` 修改。
3. 工具需要 `ANBAN_ELDER_TOKEN`（创建/重放/关闭/撤销）或 `ANBAN_FAMILY_TOKEN`（`inbox` 查询）。按以下优先级读取本地运行时配置，均不在控制台回显 Token：
   - 当前进程同名环境变量；
   - `--config <本机 config.json>`，或 `--data-dir <数据目录>` 下的 `config.json`，默认 `%TEMP%\anban-v2\config.json`。
4. 如果启动后端时用了自定义 `-DataDir`，调用工具时传同一个 `--data-dir`，即可共用配置并默认把合成事件状态存到该目录的 `synthetic-b30-state.json`；也可用 `--state-file` 指定本机状态文件。

PowerShell 包装脚本会自动寻找 Python 3.11+；也可用 `python V2/backend/tools/synthetic_events.py ...`。以下都在**工作区根目录**执行。

## 2. 命令

```powershell
# 创建普通提醒（默认 REPAIR；--topic OTHER 为其他类固定合成摘要）
powershell -ExecutionPolicy Bypass -File V2/backend/tools/synthetic-events.ps1 create-normal --event-id evt-repair-1

# 创建紧急安全求助（固定 URGENT/ALERT 模板）
powershell -ExecutionPolicy Bypass -File V2/backend/tools/synthetic-events.ps1 create-urgent --event-id evt-fall-1

# 按原 eventId 重放原请求（使用本地保存的完全相同 payload）
powershell -ExecutionPolicy Bypass -File V2/backend/tools/synthetic-events.ps1 replay --event-id evt-repair-1

# 按目标提醒 ID 关闭（RESOLVED）
powershell -ExecutionPolicy Bypass -File V2/backend/tools/synthetic-events.ps1 resolve --target r-1 --event-id evt-resolve-1

# 按目标提醒 ID 撤销（DENY）
powershell -ExecutionPolicy Bypass -File V2/backend/tools/synthetic-events.ps1 revoke --target r-2 --event-id evt-revoke-1

# 查看当前活动列表，用于与网页/APK 对账
powershell -ExecutionPolicy Bypass -File V2/backend/tools/synthetic-events.ps1 inbox

# 查看本地已记录合成事件（不发网络请求）
powershell -ExecutionPolicy Bypass -File V2/backend/tools/synthetic-events.ps1 events
```

说明：

- `r-1`、`r-2` 只是示例；实际目标 ID 必须取自 `create-normal` / `create-urgent` 输出的 `reminderId`。工具不会猜测目标，也不会按主题批量关闭。
- `resolve` / `revoke` 的 `--event-id` 省略时自动生成新的 `evt-b30-resolve-...` / `evt-b30-revoke-...`；`create-*` 省略时也会生成唯一事件 ID。
- `replay` 必须带本地状态文件中保存的原始 `eventId`；它使用完全相同的事件字段再次 POST，不重新生成摘要/时间。网络失败后记录仍在，可修复 Token 或网络后用同一命令恢复。
- 创建类命令若在本地状态中重复使用已有 `eventId` 会拒绝并返回 `event_id_exists`，不会覆盖原 payload；请用 `replay` 或换新 ID。
- 成功输出单行 JSON；错误输出到 stderr 的 JSON `{"error":"代码","message":"..."}`。退出码：`0` 后端 200（含 `DUPLICATE`/`IGNORED`）；`1` 连接或后端拒绝；`2` 本地参数/状态/Token 配置错误。
- 状态文件默认位于后端临时数据目录的 `synthetic-b30-state.json`，仅本机使用，不共享、不进版本库，也不含 Token。

## 3. 本机配合老人 APK / 子女端步骤

1. 在本机启动后端（推荐 `start-local.ps1`），确认 `health_url` 返回 `{"ok":true}`，记下本机局域网 IP。
2. 老人 APK 配置后端地址（同一 Wi-Fi 用电脑局域网 IP:8000；USB 场景按 A 端说明做 `adb reverse tcp:8000 tcp:8000`），老人端填 `ELDER_TOKEN`；子女 Web 打开 `/family` 输入 `FAMILY_TOKEN`；子女 APK 填同一后端地址与 `FAMILY_TOKEN`。Token 只在本机输入，不写入工单或讨论。
3. 电脑运行工具，建议按下面顺序核对：

| 步骤 | 工具命令 | 期望后端/网页/APK 对账结果（A30 真机由 A 验证） |
|---|---|---|
| 1 | `create-normal --event-id evt-repair-1` | 返回 `CREATED` 与 `reminderId`（记为 `r-a`）；Web/APK 出现同一 ID 的普通提醒 |
| 2 | `create-normal --event-id evt-repair-2` | 返回另一 ID（`r-b`）；两条维修并存，不合并 |
| 3 | `create-urgent --event-id evt-fall-1` | 返回紧急 ID（`r-u`）；Web/APK 紧急置顶，模板固定 |
| 4 | `replay --event-id evt-repair-1` | 返回 `DUPLICATE` 与原 `r-a`；Web/APK 不新增卡片、不重复通知 |
| 5 | `resolve --target r-a --event-id evt-resolve-a` | 返回 `RESOLVED` 与 `r-a`；Web/APK 移除 `r-a`，`r-b`/`r-u` 保留 |
| 6 | `revoke --target r-b --event-id evt-revoke-b` | 返回 `REVOKED` 与 `r-b`；Web/APK 移除 `r-b`，紧急 `r-u` 保留 |
| 7 | `revoke --target r-u --event-id evt-revoke-u` | 返回 `IGNORED`、`reminderId=null`；紧急提醒不得被普通拒绝清除 |
| 8 | `inbox` | 只剩紧急 `r-u`（状态按两端实际跟进同步） |
| 9 | Web 点“标记已跟进” `r-u`；APK 侧再新建/跟进另一条 | A30 真机核对：Web 与 APK 同一 ID 状态一致、断线重连不重复、通知按 ID 取消 |

4. 若 `replay` 返回 `DUPLICATE` 但 `reminderId` 为空，说明原事件是 `IGNORED`（如目标无效），不会创建提醒；检查原始返回与目标 ID 后换新 `eventId` 再操作。
5. 结束后用 `stop-local.ps1` 停止服务；数据保留在本机临时目录的 `anban.db`，如需清空演示场次，在服务停止后由本机管理员删除该空数据库文件或换 `-DataDir` 重新开始（本工具不提供删除远端数据的命令）。

## 4. 自测与脱敏证据

```powershell
python V2/backend/tests/test_synthetic_events.py
# 或通过完整 B-r2 回归入口：
powershell -ExecutionPolicy Bypass -File V2/backend/test-r2.ps1
```

B-r2 实测 10 项通过（`B-r2` 报告见 `V2/backend/evidence/b-r2-b30-tool.json`）：普通/紧急创建、固定合成摘要、`inbox`、`events`、原 ID 精确重放不重复、指定目标关闭/撤销、紧急与其它维修不受误伤、缺失/错误 Token 安全失败并可用精确重放恢复、拒绝任意摘要与 `--token` 参数、本地重复 `eventId` 拒绝、空列表及自动 ID 唯一性。

真机对账（双渠道通知、锁屏、网页与 APK 互相跟进）属于 A30 范围，B 端未代测、未声称通过；本工具只提供可重复的 PC 合成事件输入与对账依据。
