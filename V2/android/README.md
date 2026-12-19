# V2 Android · A（本机）工程

- 当前候选版本：**A-r8**（`versionCode 17`，`versionName A-r8`，SHA256 `50992be577550c98ed81d60d11f16723adf075edcb4ec1fb43550f06e77e8d12`；A-r8 = A-r7 + C-r1 子女源码整合，A 仅版本变更与正式构建，未改子女源码）；A-r7（`1a254d75…`，A50 名称修复/K40 当前安装）、A-r6、A-r5、A-r4 及 A-r1–A-r3 全部保留未改。
- 任务：01/A40/1（Android 五页原型改版；LIVE.md 2026-12-19 10:20 起强制真实模式）；A20/2（现场口述复测，等待用户真人口述）；A30/A10/A00 已通过，保留 A-r1/A-r2/A-r3 证据。
- 本轮规则（优先）：见 `V2/tasks/LIVE.md`、`V2/tasks/A.md` 顶部。只允许用户手动开始后真人现场讲话、K40 麦克风、真实模型；**禁止**样例/模拟/TTS/播放音频/造事件/回放/自动重试模型；K40 只运行老人端、不切换角色。按 QA“01 轮模拟器调整”：A 独占 K40 老人端、Android 公共层与统一出包；A50 已把子女原生界面交 C50/C 在 Android 模拟器验证/继续（模拟器满足独立设备条件）；B 接回 Web 与浏览器回归。A 不操作模拟器/K40 子女角色。
- 设备：唯一真机 Redmi K40（`M2012K11AC`，Android 13）；证据不记录设备序列号；测试 PIN 仅运行时环境变量使用，不落盘/不记录。
- 工单/记录：[A.md](../tasks/A.md)、[01-A40.md](../tasks/records/01-A40.md)、[01-A20.md](../tasks/records/01-A20.md)、[UI-brief.md](../tasks/records/UI-brief.md)
- 项目讨论：[A10](../../discussions/2026-12-19-a10-android-A.md)（历史）、[A20/A30](../../discussions/2026-12-19-a20-a30-android-A.md)（历史）、[A40](../../discussions/2026-12-19-a40-android-A.md)（本轮）
- 构建工具与版本：[BUILD_INFO.md](BUILD_INFO.md)

## 1. A-r4 改版内容

### 1.1 角色入口与老人端（K40 本轮实测）

| 页面 | 实现 | 说明 |
|---|---|---|
| 角色入口 | `MainActivity` | 声波标识、暖色渐变与冷暖光晕、双色标题“小安在，安静守护家。”、隐私说明（完整对话只留此机、子女端只看摘要）、两张整卡可点双色角色卡（我是老人/我是子女）、底部真实设备说明与“连接设置”次入口。无 Token/密钥/样例/调试文案。 |
| 连接设置次入口 | `SetupActivity` + `SettingsForm` | 角色隔离设置：老人端仅老人字段（地址/老人端 Token/GPT Endpoint/模型 ID/API Key）；子女端仅地址/子女端 Token；凭据栏始终空白、只显示占位提示，不回显已保存值；无样例开关。 |
| 老人端守护 | `ElderActivity`（守护/记录/设置底栏） | 暖白暂停卡、运行深青绿渐变卡、麦克风、单一开始/暂停、仅运行中显示真实时长、服务状态、真实模式说明、最近记录/查看全部/空态。无样例按钮/开关、无预填记录；缺真实配置/权限时显示告警且点击开始不启动服务/不采集/不调用模型。 |
| 老人端记录 | `ElderActivity` 记录页 | 只留本机提示、“仅本机”、日期/段数、逐句完整文字时间轴、事件标签（用户化结局文案，不显示 eventId/reminderId/内部备注）；空态。 |
| 老人端设置 | `SettingsForm.ElderSettingsForm` / `SetupActivity` | 分组表单（局域网后端/GPT 直连）、真实模式固定提示（音频送所选模型处理、完整记录只存本机）、保存校验、拒绝样例/模拟；切换角色先停服务/清通知再回角色入口。 |
| 键盘/字体/返回 | 共用 | 设置页 Endpoint 聚焦弹 IME、首次返回只收键盘；1.3x 字体下角色/守护/记录/设置可滚动访问；记录/设置返回先回守护，守护返回角色入口并停服务/清通知；老人正文 18sp、主标题 24–28sp、触控目标 ≥48dp。 |

### 1.2 子女端 APK（已改版，本轮 K40 未运行/未验收）

`ChildActivity` 按共用 UI 规范实现并编入 A-r4：标题“家里的小安提醒”、实际连接状态条 + “只看摘要”、全部/待跟进/已跟进筛选（刷新/重连保持筛选/滚动）、紧急置顶与其他筛选下紧急跳转提示、普通白卡/紧急红卡固定安全文案、提交中防重复/失败重试、离线保留/上次更新时间/重试、底部次要工具条（开始/停止接收、刷新提醒、开启通知、切换角色）；只使用 `Config.loadChild`，不接触老人 Token/GPT 配置/原文；与 `ChildService` WS/轮询/重连、双通道通知、按 ID 取消兼容。  
**本轮限制**：K40 只运行老人端、不进入子女角色，且无真实事件，不造数据 → 05/06/07 截图、子女端真机通知/断线/跟进/角色切换待验；单元测试 `InboxUiLogicTest`/`InboxReconcileTest`/`NetTest` 通过。

### 1.3 LIVE 强制真实模式与安全门槛

- `Config.load` 强制 `gptMock=false` 并迁移旧 `gptMock=true`；默认不内置任何演示 Token（服务端地址默认 `http://127.0.0.1:8000`，Token/模型密钥为空）。`Samples.kt` 已移除；UI 无样例按钮/样例开关；旧样例/造事件脚本 `a40_ui_e2e.py`/`a40_quick.py` 已移除，A20/A30 旧脚本仅作历史证据、不再运行。
- `RealModeGate` 检查：有效服务端地址、老人端 Token、模型 Endpoint(http/https)、模型 ID、API Key、麦克风权限；缺任一项显示明确提示，`ElderActivity` 与 `ElderService` 双重拦截，不启动服务/不采集/不调用模型。
- `ElderService` 每段语音只调用一次真实模型（移除模型自动重试，避免后台重复扣费）；保留 3 秒窗口/本机拦截/按目标 ID 撤销/紧急优先/固定模板/临时 WAV 清理/本机 SQLite/私有会话 Markdown/后端上报重试（非模型调用）。模型失败显示用户化错误，不伪装成功。
- `HumanText`/`RealModeGate` 纯逻辑有单测（7 项）；`InboxUiLogic` 13 项、`InboxReconcile` 7 项、`GptParser` 11 项（A20/3 无音频占位/结构识别）、`ActiveHomeUiLogic` 7 项等共 **56 项 A-r6 单测**全部通过。
- **A20/3 无音频误判整改（A-r5）**：`GptParser` 对无音频元数据（`hasAudio/audioReceived/audioProvided/audioDetected=false`、`noAudio=true`）、全部显式转写时长为零/负、整段仅无音频/不可转写占位文本（多信号、非单词命中；真实长句含相关词不误判）抛 `IOException`，由 `ElderService` 记 `model_failed`、老人端可见“模型识别失败/未生成提醒”、不写入原文/不发送提醒；历史 7 段失败记录保留不改写。真实模型/请求格式未变（按 QA 禁止重试/切换/模拟）；静态核对与供应商未知点见 `V2/tasks/records/01-A20.md` 派次 3。

### 1.4 A20/2 现场口述轮次（已执行，失败，配置已清理）

- 2026-12-19 12:11–12:12 用户自行在 K40 手动开始并暂停一轮（A 只读观察到前台运行；未开始/未调用模型）。本机会话 7 段真实模型调用全部无有效转写（1 段 model_failed；6 段模型返回占位式“无音频”文本记为 ignored），语义匹配不成立；无提醒/本机无 reminder_links/后端 0 条/Web B-r3 仍空态 0 条，无同 ID 可核对。结论：失败；G2 仍失败/阻塞；不重复请求口述、不切供应商、不回退样例。
- 轮次后已停止真实事件监听并清除 K40 真实测试配置（保留 7 段失败记录；重启后暂停页显示缺配置提示）；`V2/android/local.properties` 测试 key 仍由用户/协调人维护，建议轮换/清除。详细结果/证据见 `V2/tasks/records/01-A20.md`、`evidence/a20-round2-live-A-r4.log`、`discussions/2026-12-19-live-round-failure-A.md`；分类缺口（占位文本未判 model_failed）记录待协调人决策，本轮不改代码/不重复调用。
- Web B-r3 本机确认（C 接管前）：真实 Chrome 登录/连接成功、空态、360/768/1366、焦点、浏览器离线/恢复 13/13 PASS，实际版本 B-r3（文件哈希与 B40 交接一致）；证据 `evidence/a40-web-b-r3.log`、`evidence/a40/web-b-r3/`。真实同 ID/双向同步/独立子女设备仍待验。
- A20/3 退回整改（QA 12:20）：A-r5 对无音频占位结构判识别失败（A-r4 保留）；45 单测；K40 原地升级保留 7 段历史；静态核查录音/请求/供应商公开页面（未调用 API、未改模型、未重试）；供应商音频输入支持仍未知，G2 仍阻塞；详见 `01-A20.md` 派次 3。

### 1.5 A50 / V3 主动服务（A-r6）

- 老人端新增一级“办事”（底部导航：办事/守护/记录/设置；默认仍进守护）。办事页：真实服务状态条（无采集“麦克风未开启”；采集时顶部“正在采集 · 来源：手机麦克风”+ 实际时长 + “停止”/“正在停止”/失败“重试停止”；不取消已发事项）、主入口“打给小安”、常用服务“帮我选东西/谁能帮我/最近办过的事”，全部“暂未开放”且禁用（`enabled=false`/`clickable=false`/读屏说明），无监听、不采集、不建任务、不读历史；“最近办过的事”不与记录页混淆。A 未自动启动采集来测试停止态（LIVE）；K40 验证了 inactive/禁用/无副作用。
- 子女 APK“家里的事”：紧急待处理提示前置于委托区；委托区“请小安帮忙 / 帮家人把管家里的字调大一档”、决定区“需要我决定的事 / 帮家人看商品 / 给出建议”仅禁用入口；家庭提醒独立区块含“只看摘要”、三档筛选、按 ID 展开/收起（仅接口允许字段、不编造）、展开态“已跟进”及范围说明“只标记你已跟进，不会关闭家人的事项”；保留接收服务/通知/离线/重试/工具条；无未读数/绑定/在线/授权结论。**按模拟器分工，子女原生 UI 已明确交 C50/C 在 Android 模拟器验证/继续修改**；A 仅构建/单测/静态并保留统一出包，不再操作子女界面；详见 `01-A50.md` 交接段。
- 真机/单测：A-r7；JUnit 56/56；K40 `a50_active_check.py` 29/29（含名称宽度/提示不占满行几何核对）、`a50_font_check.py` 10/10（1.3x）、`a50-ocr-A-r7.log` 用 Windows OCR 读取四张截图确认三项名称与 4 个“暂未开放”可见；QA 13:25 名称整改通过、A50 待补证（采集态停止/重试待 G2）。**版本化截图**：`a50-elder-active-top-A-r7.png`、`a50-elder-active-scroll-A-r7.png`、`a50-elder-active-font-large-top-A-r7.png`、`a50-elder-active-font-large-scroll-A-r7.png`；A-r6 默认字号同名截图在 A-r7 复测时被覆盖（历史说明见 `01-A50.md`），A-r6 旧字体截图归档为 `a50-elder-active-font-large-scroll-A-r6.png`；后续截图按版本命名不再覆盖。修复详见 `V2/tasks/records/01-A50.md`。

## 2. 产物与历史保留

| 版本 | 说明 | APK/证据 |
|---|---|---|
| A-r1 | A00/A10 通过，保留 | `artifacts/xiaoan-v2-A-r1.apk`（SHA256 `62e259a4…`）、device-stub/real-A-r1 日志等 |
| A-r2 | A20 派次1（真实麦克风/隐私链路；真实 Custom 音频识别阻塞） | `artifacts/xiaoan-v2-A-r2.apk`（`5c31c14a…`）、a20-*-A-r2 日志 |
| A-r3 | A30 通过（子女后台通知/重连/角色隔离） | `artifacts/xiaoan-v2-A-r3.apk`（`6c732e56…`）、`evidence/a30-*`、JUnit 23 |
| A-r4 | A40 改版提测（保留；versionCode 13） | `artifacts/xiaoan-v2-A-r4.apk`（`5790e584…`，2,742,853 字节）、`evidence/build-A-r4.log`、6 份 JUnit（39）、`evidence/a40-live-ui-A-r4.log`、`evidence/a40/*.png` |
| A-r5 | A20/3 整改 + A40 UI | 14 | `artifacts/xiaoan-v2-A-r5.apk`（`56baa22a…`，2,745,813 字节）、`evidence/build-A-r5.log`、6 份 JUnit（45）、`evidence/a20-rectify-A-r5.log`、`evidence/a20-rectify-A-r5-history.png` |
| A-r6 | A50 V3 主动服务初版（保留；老人端名称布局问题已由 A-r7 修） | 15 | `artifacts/xiaoan-v2-A-r6.apk`（`3dd6a2c9…`，2,760,893 字节）、`evidence/build-A-r6.log`、7 份 JUnit（56） |
| A-r7 | A50 派次 2 修复老人端服务名称可见（K40 当前安装；保留） | 16 | `artifacts/xiaoan-v2-A-r7.apk`（`1a254d75…`，2,761,089 字节）、`evidence/build-A-r7.log`、7 份 JUnit（56）、`evidence/a50-active-A-r7.log`、`a50-font-A-r7.log`、`a50-ocr-A-r7.log`、版本化截图 |
| A-r8 | 整合 C-r1 子女源码统一候选（当前候选；versionCode 17） | `artifacts/xiaoan-v2-A-r8.apk`（`50992be5…`，2,764,469 字节）、`evidence/build-A-r8.log`、8 份 JUnit（62，含 C 新增 ChildInboxPresentation 6）、C-r1 哈希见 `evidence/C/C-r1/checks.md` |

- A-r4 截图索引（`evidence/a40/`）：`01-role-select.png`；`02-elder-paused.png`（LIVE 缺配置提示）、`02-elder-paused-ready.png`（配置就绪暂停态）、`02c-start-blocked-missing-config.png`；`03-timeline-empty.png`；`04-settings.png`（空白凭据）、`04b-settings-keyboard.png`、`04c-settings-after-keyboard.png`；`09-role-font-large.png`、`09b-elder-font-large.png`、`09c-settings-font-large.png`。待验：运行态、真实记录时间轴、子女端 05/06/07。
- 原 `V2/android/evidence` 中 A-r1/A-r2/A-r3 证据保留；A-r4 旧 AStudio 样例版草稿截图/脚本不纳入证据（备份在本机 `.tools/tmp/a40-studio-backup-1029`，不提交）。

## 3. 构建、测试与真机检查

```powershell
# 构建 + 单测 + A-r4 artifact（本机 DSH 下脚本自动本地暂存构建）
powershell.exe -NoProfile -ExecutionPolicy Bypass -File V2\android\scripts\build.ps1 -Version A-r4

# A40 LIVE 合规无业务数据真机检查（0 模型调用/0 后端/0 配置注入/0 事件/0 音频）
$env:TMP = "$env:USERPROFILE\Documents\deepseek-harness\default-workspace\.tools\tmp"; $env:TEMP = $env:TMP
python V2\android\tools\a40_live_ui_check.py
```

- A-r4 实测：`BUILD SUCCESSFUL`（`evidence/build-A-r4.log`）；JUnit 39/39（`junit-A-r4-TEST-*.xml`）；K40 真机检查 37/37 PASS（`evidence/a40-live-ui-A-r4.log`）。
- A20/2 真实口述：A 已准备后端/反向/入口，后台只读监听 `a20_round2_watch.py`；由用户手动开始并现场说话，A 不启动采集、不播放音频、不造事件、不调用模型。口述完成后按 `01-A20.md` 派次 2 记录脱敏核对结果。
- 旧脚本说明：`a20_sample_device_test.py`、`a20_real_audio_e2e.py`、`a20_real_gpt_e2e.py`、`a20_direct_audio_probe.py`、`a30_child_e2e.py` 仅保留为 A-r2/A-r3 历史证据，**LIVE 后不得作为 A-r4 测试依据或运行**（含样例/音频播放/配置注入/合成事件）。
- 本机 adb 若需重启：须设置可写 `TMP/TEMP`（如 `.tools\tmp`），否则 adb server 报 `adb.log Permission denied`；此为本机环境事项。

## 4. 已知限制/待验

1. 真实口述运行态、真实转写语义匹配、提醒 ID/状态、Web 同 ID 与延迟、锁屏真实通知：待用户真人口述轮次；不能以 HTTP 200 或旧样例替代。
2. 子女 APK 05/06/07 界面、通知、双向跟进、断线/角色切换：按模拟器分工已交 C50/C 在 Android 模拟器验证（A-r6 为基线；A 不再列“无第二台设备”为本机阻塞）；真实提醒/同 ID/锁屏通知仍待真实事件；Web 由 B51/C41 负责，A 不改 Web。
3. 原型截图对比：本模型无图像输入，无法逐像素目检原型 PNG；对照依据为 prototype HTML/CSS、色板采样与真机 UI 层级/断言；差异与待补截图已记录在 `01-A40.md`。
4. A20 原供应商/模型输入兼容性问题仍阻塞；A40 未调用外部模型；A20/2 若仍不匹配则保留失败并停止重复调用，不切换供应商/不回退样例。
5. 测试配置/凭据：`V2/android/local.properties` 仍含测试 key（仅本机，用户/协调人维护）；K40 App 私有 prefs 当前为 A20/2 真人口述准备含真实模型配置，口述轮次后应清除；A40 截图/证据/记录/APK 不含凭据值或设备标识。A40 证据/记录中无 PIN/序列号/密钥。
