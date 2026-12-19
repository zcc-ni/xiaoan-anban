# A30 试跑失败阶段与复测结论（A-r3，2026-12-19 03:20 +08:00）

对象：`V2/android/tools/a30_child_e2e.py`（真实 B-r2 后端 + B30 合成事件工具 + 真实 Chrome `/family` + K40 Android 13 + A-r3 APK）。
目的：按 QA 02:57 要求留存 A30 试跑失败阶段与复测结论；最终日志已脱敏，不含设备序列号、Token、PIN、模型 Key、真实音频或原文。仅使用固定合成摘要。

## 试跑 1（约 02:49–02:56；未作为证据保留原始日志）

结果：执行到断线重连阶段前为 37 PASS / 5 FAIL，随后被测试台 adb 传输超时中断。逐项定位：

1. FGS 通知即时断言：脚本用 `cmd notification list` 断言启动后立刻出现 FGS 通知 id 1002，当时列表未返回该项；随后 `dumpsys activity services` 证明 `isForeground=true foregroundId=1002`。修正：以 foreground service 状态 + FGS notification 字段为准；最终运行通过。失败阶段=断言方式（测试台），非服务未启动。
2. 通知渠道解析：脚本读取 `dumpsys notification --noredact` 首次出现的渠道名（NotificationRecord 行），未取到 `mImportance`；修正为解析 `NotificationChannel{mId=...}` 定义块。复测得到 normal importance=3、urgent importance=4、urgent 震动模式 `[0,500,300,500]`；并保留逐通知 channelMap 核对（r-1/r-2 normal，r-3 urgent）。失败阶段=测试台解析错误。
3. Web 跟进后取消断言：单 ID 辅助函数把其它正常通知算作“未匹配”，导致 ra 已单独取消、rb/ru 仍在时误判 FAIL；修正为按全部已知 ID 检查未匹配集合为空。应用行为实际正确（ra 取消，rb/ru 保留）。失败阶段=测试断言错误。
4. 断线前活动集合预期：脚本误以为 ra+ru，实际 rb 已跟进但按契约仍在活动列表（FOLLOWED_UP 保留），应为 ra+rb+ru；修正预期与重连后 UI 计数为 3。失败阶段=测试断言错误。
5. 测试台 adb 传输超时：断线等待期间 `input swipe` 命令超时（当时设备仍亮屏解锁；应用/服务未崩溃），测试中断。处理：重启本机 adb server 并重加 reverse 映射，不影响设备端应用与服务状态。失败阶段=测试台 adb 传输。

## 试跑 2（约 03:01–03:06；未作为证据保留原始日志）

结果：41 PASS / 1 FAIL，随后在断线 UI 等待中 `adb exec-out cat /sdcard/window.xml` 传输超时，测试中断；应用侧此前链路全部通过（含通知、双向跟进、B30 关闭/撤销、紧急保护）。
处理：在测试脚本加入 adb 传输超时自动恢复（仅重启本机 adb server 并重加 reverse，重试当前 UI 命令）；应用代码不变。

## 复测 3（最终，`V2/android/evidence/a30-child-A-r3.log`）

结果：**58 PASS / 0 FAIL**。断线阶段出现 3 次 `INFO | adb transport timeout; restarting local adb server and re-adding reverse`（测试台传输层自动恢复，重试后通过；应用代码未因此修改），随后断线保留/重连/去重/逐 ID 取消/角色隔离全部通过。

关键复测结论：
- 锁屏期间 `deviceLocked=1` 时通过 WS/通知链路收到 3 条提醒；逐 ID 通知可得；normal 渠道默认、urgent 渠道高优先级+震动；通知记录渠道映射正确。
- Web 跟进 ra → 仅 ra 通知取消、APK UI 自动同步；APK 跟进 rb → 仅 rb 通知取消、Web 自动同步。
- B30 重放 ra → DUPLICATE 且无重复通知/卡片；B30 resolve rc → 仅 rc 通知取消；B30 revoke urgent → IGNORED，urgent 保留。
- 断线时服务保持运行、通知保留、UI 显示断开/轮询兜底与保留上次；同端口同数据重启后 WS 重连、无重复通知；replay 仍 DUPLICATE；新 rd 通知可达并按 ID 取消。
- 切角色：ChildService/ElderService 停止、reminder/FGS 通知清除、无残留采集；角色入口/子女端无 Token、真实 key、GPT canary、私有原文；切角色后再进子女端仅摘要、接收服务保持未开启。
- 脱敏：最终日志无设备标识；历史试跑异常中的设备标识已清理/替换，所有证据与记录不含 Token、PIN、模型 Key、真实音频或原文。

## 后续

A30 交付 A-r3；G3 验收由协调人执行，A 不自行宣布通过。A20 真实 Custom GPT 识别仍阻塞，按 QA 02:57 暂停重复调用、待模型决策。临时测试密钥仍在 `V2/android/local.properties`（仅本机运行时读取，未进入日志/记录/APK）；请协调人/用户按 QA 清除或轮换，K40 上 App 侧真实 key 已清除。
