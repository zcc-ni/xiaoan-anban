# 安伴｜AI 控屏（老人语音提需求 / 子女经老人需求启动）与无协助码

## 用户需求

- 老人和小安说完需求后，小安可以根据需求自行控制屏幕、操作手机。
- 该功能对子女也开放，但必须老人先向子女提出需求，子女才可启动 AI 控制屏幕操作手机。
- 不需要任何协助码。

## 实现决定

### 1. 无障碍控屏服务（K40 真机）

- 新增 `XiaoanScreenService`（AccessibilityService，`res/xml/xiaoan_screen_service.xml`）：
  - 读取当前活动窗口可见元素（文本、描述、class、`clickable/editable/scrollable/checkable/checked`），密码框内容不读取；
  - 只执行白名单动作：`TAP`（点击/手势点按）、`SET_TEXT`、`OPEN_SETTINGS`（WIFI/BLUETOOTH/SOUND/DISPLAY/BATTERY/DATE）、`BACK`、`HOME`、`SWIPE_UP/DOWN`、`WAIT`；
  - 操作期间屏幕顶部显示常驻“小安正在操作…”+“停止”悬浮条（`TYPE_ACCESSIBILITY_OVERLAY`），操作结束自动隐藏；
  - 服务断开时立即请求停止 Agent。
- 新增 `ScreenPolicy` / `ScreenControl` / `ScreenAgent`（`ScreenControl.kt`）：
  - Agent 最多 8 步：当前屏幕快照 → 模型单步 JSON 规划 → 安全校验 → 执行 → 等待约 0.9s → 下一步；
  - 敏感目标/页面/输入直接拦截：支付、付款、购买、转账、红包、银行卡、密码、验证码、删除、卸载、安装、授权、注销、恢复出厂、贷款、充值、提现、身份证等；
  - 敏感目标（老人需求）在进入屏幕前就拒绝，提示“不能代你操作，请自己处理或让家人陪着”；
  - 操作期间 `ScreenControl` 单飞（同一时刻只允许一个 Agent），用户可点悬浮条或页面“停止操作”终止。
- `Gpt.kt`：新增 `SCREEN_SYSTEM_PROMPT` 与 `Gpt.planScreen()`（单步规划）；`ASK_SYSTEM_PROMPT` 增加 `operate` 字段（是否要求小安直接操作手机），危险问题优先（danger=true 时 operate 必须为 false）。

### 2. 老人语音 → 小安自行操作手机

- 首页问小安流程（`ElderActivity`）扩展 `AskState.OPERATING`：
  - 模型返回 `operate=true`（且非危险）→ 本机转写文字作为目标 → 在仍处于前台时先恢复守护 → `ScreenAgent.run(config, goal)` 控制屏幕 → 结束时页面显示“已完成/未能操作/已停止”；
  - 若模型没给 `operate`，用 `ScreenPolicy.looksOperable()` 对“帮我打开/调大…无线、蓝牙、声音、亮度、设置”等明显请求兜底；询问“怎么/如何…”不算操作；
  - 操作期间可点“停止操作”；切页/离开会停止操作并恢复守护；无障碍未开启时提示“请先在手机设置 → 无障碍里开启小安屏幕操作”，并提供跳转按钮；
  - 问小安结果面板新增“请家人帮我办这件事”按钮（识别出需求且非进行中时显示），把识别出的需求发给子女。

### 3. 老人先提需求，子女才可启动 AI 控屏（后端 + 两端）

- 后端 `V2/backend/anban/assist.py` 在同一 `/api/v1/assist/*` 路由下新增（15 分钟有效，内存态）：
  - `screen_request`（老人）：`{protocol:"screen-v1", text}` → 生成 `ELDER_REQUESTED` 需求；
  - `screen_list`（子女）：查看需求及状态；
  - `screen_start`（子女）：仅对 `ELDER_REQUESTED` 需求生效 → `STARTED`；无/过期返回 410 `no_request`，已处理返回 409 `stale`；
  - `screen_poll`（老人端）：原子领取一条 `STARTED` 任务（置 `RUNNING` 并返回 `goal`），没有则 `requestId:null`；
  - `screen_ack`（老人端）：回报 `DONE/FAILED/STOPPED` 与说明；
  - `screen_status`（子女端）：查看状态与说明。
- `ElderService`（默认自动运行的前台守护服务）新增控屏轮询线程：约每 3 秒 `screen_poll`；领取到任务后 `controlBusy=true`（守护采集丢弃音频、不转写不调用模型），执行 `ScreenAgent(config, goal)`，完成后 `screen_ack`；守护停止时同时请求停止屏幕操作。
- `AssistRemote.kt`：Android 统一封装以上接口。
- `AssistActivity` 重写为**无协助码**流程：
  - 老人端：填写需求 → “把需求发给家人”（`screen_request`），页面明确说明无需协助码；
  - 子女端：直接显示老人发来的需求列表（无需输入任何码）；对等待中的需求显示“让小安操作手机”按钮（`screen_start`），并自动轮询进度/结果显示“小安正在操作 / 已完成 / 未完成 / 已停止”；过期提示“请让老人重新发一次”。

## 验证结果

- Android 单元测试：**94/94 通过**（新增 `ScreenPolicyTest` 9 项：动作白名单解析、敏感目标/密码框/敏感输入拦截、开关设置白名单、`ScreenAgent` 无无障碍权限降级、单飞/停止状态；`QuestionSafetyTest` 新增 `operate` 解析与“危险优先”1 项）。
- 后端协助测试：**7/7 通过**（新增 `test_screen_control_requires_elder_request`：无需求启动被拒 410、角色校验、协议/文本校验、列表、启动、原子领取、状态查询、结果回报、重复/非法回报、过期拒绝）。
- K40 真机联调（A-r18 / versionCode 27，SHA256 `f9f90bc3c6e98875db7ca6ffa68010ec863cd51c5913880d95d5b9b0a6b7b5ec`；8010 后端已重启加载新接口）：
  - 通过 adb 启用无障碍服务 `com.xiaoan.v2/com.xiaoan.v2.XiaoanScreenService`，`dumpsys accessibility` 显示“小安屏幕操作”已启用并已绑定；
  - 子女未收到老人需求时调用 `screen_start` → `410 no_request`；
  - 老人发起“打开无线网络设置”需求 → 子女列表可见 → 子女启动 → 老人端守护轮询领取（`STARTED → RUNNING`）→ 小安实际把 K40 切到系统 `com.android.settings/.Settings$WifiSettingsActivity` → `DONE：无线网络设置已打开。`（约 6 秒）；
  - 老人需求“打开蓝牙设置，把蓝牙关掉” → 小安打开蓝牙设置并实际点开关关闭（`settings get global bluetooth_on`：1 → 0）→ `DONE：蓝牙已经关闭了。`；
  - 补齐 `checked` 状态后，“打开蓝牙设置，把蓝牙打开” → 小安点开关打开（`bluetooth_on`：0 → 1）→ `DONE：蓝牙已经打开。`（期间一次模型超时返回 `FAILED：模型暂时不可用`，重试成功，属供应商抖动的降级表现）；
  - 子女 APK 的 AssistActivity 已核对：页面无“8 位协助码”输入，显示“老人发来的需求 · AI 操作手机”、各需求状态、等待中的“让小安操作手机”按钮；点击已过期需求提示“这条需求已过期或不存在，请让老人重新发一次。”；
  - 老人端 `operate` 分类经同一模型提示词离线验证：“帮我打开无线网络设置/把蓝牙打开/把声音调大一点”→`operate:true`；“今天天气怎么样/帮我转账/着火了”→`operate:false`（转账被拒答，着火优先 danger）。
- 模型提示词完整跑通单步规划受供应商偶发超时影响（一次 45 秒超时后返回“模型暂时不可用，小安已停止操作”，未执行错误动作；重试正常）。

## 待验与说明

- “老人对着首页小安说一句操作类需求 → 小安自行操作屏幕”的整条语音路径：模型 `operate` 判断与 `ScreenAgent` 均已在真机验证，但联调期间未等到真人现场说出操作类语音，故该入口的**语音端到端**留待真人试说（如“帮我打开蓝牙设置”）；首次使用前需在系统“无障碍”中开启“小安屏幕操作”（K40 已通过 adb 开启）。
- 控屏过程中会把当前屏幕可见文字（不含密码框）发送给模型用于选择下一步；涉及敏感操作会直接停止；屏幕顶部始终有“停止”悬浮条。
- 旧版 Web 子女页中的“8 位协助码”历史引导界面本轮未改（Android 两端已完全无码；后端旧 guide 接口保留兼容）；如需 Web 同步去码可继续调整。
- 联调结束后已恢复 K40 的窗口/过渡/动画缩放为 1.0，蓝牙已恢复开启，停留在老人端首页且守护运行中。
