# V2 Android · 构建与设备信息（A-r1 → A-r4）

- 记录时间：2026-12-19 11:50 +08:00（初版 00:37，随 A-r2/A-r3/A-r4 更新）
- 任务：01/A00、A10、A30 已通过；A20 派次1 阻塞（待模型决策）；A20/2 现场口述等待用户；A40 改版提测（A-r4）
- 执行工具：DSH（本机）；实际开发模型：**未核实**（会话标识 `deepseek-v4.1-flash-1214`；任务板指定 dsv4.1flash，本机无法独立核验其映射）
- 当前规则：`V2/tasks/LIVE.md`（2026-12-19 10:20 起）优先。强制真实模式；无样例/模拟/预置数据；A 不自动触发录音/模型调用；K40 本轮只运行老人端；证据脱敏（无 Token/密钥/PIN/序列号/真实音频/原文）。

## 产物（历史与候选）

| 版本 | 任务/状态 | versionCode | APK | 字节数 | SHA256 |
|---|---|---|---|---|---|
| A-r1 | A00/A10 通过（保留） | 10 | `artifacts/xiaoan-v2-A-r1.apk` | 2,633,377 | `62e259a48b177dbbe5360359bf58421c117c1145e853d374ab1b4c35d4c9ed9a` |
| A-r2 | A20 派次1 阻塞（保留） | 11 | `artifacts/xiaoan-v2-A-r2.apk` | 2,692,813 | `5c31c14a885400a5a91a9b88ca1e020dfa68bc007be9a3f84c55376c12ef1f92` |
| A-r3 | A30 通过（保留） | 12 | `artifacts/xiaoan-v2-A-r3.apk` | 2,702,821 | `6c732e56bb8089fb6dd509e81be6d5de41d938f7d8e4aac5107e9fa5d1e5834a` |
| A-r4 | A40 提测 / A20-2 失败轮次证据（保留） | 13 | `artifacts/xiaoan-v2-A-r4.apk` | 2,742,853 | `5790e58475469a8c4b7cc55214ac0c2e229e325193b777468d1f57c59cbc8084` |
| A-r5 | A20/3 无音频误判整改 + A40 UI（保留） | 14 | `artifacts/xiaoan-v2-A-r5.apk` | 2,745,813 | `56baa22a333491dc64c48b0ebbb9c967fa872dde9b4d87a46fa9967dd9d96110` |
| A-r6 | A50 V3 主动服务初版（保留） | 15 | `artifacts/xiaoan-v2-A-r6.apk` | 2,760,893 | `3dd6a2c95c81972d0826ca93f7ed1ac8b87dba135def99ad382369be62078cba` |
| A-r7 | A50 派次 2 修复老人端服务名称可见（K40 当前安装；保留） | 16 | `artifacts/xiaoan-v2-A-r7.apk` | 2,761,089 | `1a254d75e5470efb26f94682e149bf55458090c5f81583db76b486d7d7ce3bca` |
| A-r8 | 整合 C-r1 子女源码统一候选（当前候选；A 未改子女源码） | 17 | `artifacts/xiaoan-v2-A-r8.apk` | 2,764,469 | `50992be577550c98ed81d60d11f16723adf075edcb4ec1fb43550f06e77e8d12` |

- 包名 `com.xiaoan.v2`；应用名 小安 V2；minSdk 24 / targetSdk 35 / compileSdk 35；AGP 8.7.3；Kotlin 2.0.21；依赖 `core-ktx:1.13.1`、OkHttp 4.12.0、JUnit 4.13.2、org.json 20240303、mockwebserver 4.12.0。
- 每版 `.sha256` 位于 artifacts 同目录；A-r1/A-r2/A-r3 产物与证据保留未改；A-r4 为当前候选，`versionName=A-r4 versionCode=13`。
- AStudio 在 10:19 曾重复接单并产出样例模式草稿；按 10:20 更新保留其 UI 改动、移除样例/注入/造事件路径后由 dsh 重建 A-r4；草稿不在证据中。

## A-r4 单测与真机证据

| 证据 | 结果/内容 |
|---|---|
| `evidence/build-A-r4.log` | Gradle 测试 + 构建成功；A-r4 APK/SHA256 |
| `evidence/junit-A-r4-TEST-com.xiaoan.v2.NetTest.xml` | 6 项：契约/字段/401/403/422/empty body/health |
| `evidence/junit-A-r4-TEST-com.xiaoan.v2.PrivacyPolicyTest.xml` | 5 项：固定模板/紧急优先/3 秒窗口/目标唯一 |
| `evidence/junit-A-r4-TEST-com.xiaoan.v2.GptParserTest.xml` | 5 项：模型 JSON/缺转写/非法 JSON/时间轴钳制 |
| `evidence/junit-A-r5-TEST-com.xiaoan.v2.GptParserTest.xml` | 11 项：A20/3 新增无音频元数据/零时长/整段占位/真实长句不误判等 6 项；A-r5 合计 45 项全通过 |
| `evidence/a20-rectify-A-r5.log` | K40 非业务升级 8/8 PASS：A-r5 安装、版本、配置仍为空、7 段历史失败记录保留、无服务/无模型调用 |
| `evidence/a20-rectify-A-r5-history.png` | A-r5 升级后记录页“共 7 段 / 未生成提醒”（历史保留，无用户实说话语） |
| `evidence/a50-active-A-r6.log` | A-r6 K40 A50 非业务检查 27/27 + 1.3x 字号 3 项（历史；名称布局问题由派次 2 修复） |
| `evidence/a50-active-A-r7.log` | A-r7 K40 检查 **29/29**：名称 583px、提示 190px、不占满行/不重叠；四个禁用入口 enabled=false/clickable=false；逐一点击无副作用；历史/配置/无服务保持 |
| `evidence/a50-font-A-r7.log` | A-r7 1.3x 字号 **10/10**：首屏/滚动三项名称可见（539px vs 234px）、四栏导航、无服务；恢复 1.0 |
| `evidence/a50-ocr-A-r7.log` | Windows OCR 对 A-r7 版本化四张截图：正常/1.3x 首屏与滚动均读到“帮我选东西/谁能帮我/最近办过的事”与 4 个“暂未开放”；QA 13:25 名称整改通过 |
| `evidence/a50-elder-active-top-A-r7.png` / `...-scroll-A-r7.png` / `a50-elder-active-font-large-top-A-r7.png` / `...-scroll-A-r7.png` | A-r7 版本化两字号首屏/滚动截图（后续按版本命名；A-r6 同名默认截图在 A-r7 复测时被覆盖，历史说明见 A50 记录；A-r6 旧字体截图归档 `...-A-r6.png`） |
| `junit-A-r7-TEST-*.xml` | 7 份，合计 **56** 项全通过；A-r6 JUnit 同为 56 |
| `evidence/junit-A-r4-TEST-com.xiaoan.v2.InboxReconcileTest.xml` | 7 项：通知对账/去重/按 ID 取消/WS URL |
| `evidence/junit-A-r4-TEST-com.xiaoan.v2.InboxUiLogicTest.xml` | 9 项：三档筛选/紧急置顶/紧急跳转提示/空态区分/时长标签 |
| `evidence/junit-A-r4-TEST-com.xiaoan.v2.RealModePolicyTest.xml` | 7 项：真实配置/权限硬门槛、缺项提示、HumanText 去技术化/结局文案 |
| `evidence/a40-live-ui-A-r4.log` | K40 无业务数据真机检查 **37 PASS / 0 FAIL**：角色入口/老人设置空白凭据/无样例开关/键盘/缺配置禁启/空记录/系统返回/1.3x 字体/设置页无服务启动；0 模型调用/0 后端/0 配置注入/0 事件/0 音频 |
| `evidence/a40/` 截图 | `01-role-select.png`、`02-elder-paused.png`（缺配置）、`02-elder-paused-ready.png`（配置就绪暂停态，无凭据）、`02c-start-blocked-missing-config.png`、`03-timeline-empty.png`、`04-settings.png`（空白凭据）、`04b-settings-keyboard.png`、`04c-settings-after-keyboard.png`、`09-role-font-large.png`、`09b-elder-font-large.png`、`09c-settings-font-large.png` |
| 待验（不伪造） | 运行态/真实记录/真实转写/提醒 ID/Web 同 ID 双向跟进/锁屏真实通知（需用户真人口述）；子女原生 UI 按模拟器分工交 C50/C 在 Android 模拟器验证（A-r6 基线；A 仅构建/单测/静态）；A50 采集态停止真机待用户手动开始守护验证 |

历史 A-r1/A-r2/A-r3 证据保留：`device-stub-A-r1.log`、`device-real-A-r1.log`、`A-r1-real-browser-results.md`、`web-family-A-r1.png`、`b-test-ps1-rerun-*`、`a20-*-A-r2.log`、`a30-child-A-r3.log`、`a30-trial-notes-A-r3.md`、`a30-*.png`、对应 JUnit/构建日志。

## 工具链版本（本机实测）

| 工具 | 路径/版本 |
|---|---|
| JDK | `.tools/jdk17`：OpenJDK 17.0.21.1（Temurin-17.0.21.1+2） |
| Gradle | `.tools/gradle-8.9`：Gradle 8.9 |
| Android SDK | `.tools/android-sdk`：platforms `android-35`；build-tools `35.0.0`（另有 34.0.0） |
| Android Gradle Plugin / Kotlin | AGP 8.7.3 / Kotlin 2.0.21 |
| Platform-Tools / adb | adb 1.0.41，Version 37.0.3-16887417 |
| Python（构建测试脚本/真机辅助） | DSH runtime 3.12.14（B 后端要求 3.11+） |
| Node.js / Chrome（历史 Web 联调，A40 检查未用） | Node v24.21.0；Chrome 159.0.8154.108 |

## 本机 DSH 构建与设备环境

1. JVM/Gradle 不能写共享工作区构建目录；`scripts/build.ps1` 将必要工程同步到 `.tools\v2-android-build` 本地暂存，生成仅指向本机 SDK 的暂存 `local.properties`，以 `.tools\v2-project-cache` 运行 Gradle，回拷 APK/JUnit 到 `V2/android/artifacts`、`V2/android/evidence`；共享目录不保留 `.gradle`/`app/build`/`local.properties`（`V2/android/local.properties` 仅本机测试配置，由用户/协调人维护）。
2. 脚本为 ASCII（Windows PowerShell 5.1 无 BOM 中文注释会吞行）。
3. 本机 adb 若需重启，须使 `TMP/TEMP` 指向可写目录（本机 `.tools\tmp`）；否则 adb server 报 `adb.log Permission denied`。测试辅助脚本继承该环境。
4. 真机：Redmi K40 `M2012K11AC` / Android 13；证据不输出序列号；`XIAOAN_PIN` 仅运行时解锁用，不落盘/不记录。MIUI USB 安装弹窗自动点“继续安装”；版本递增避免降级。
5. 权限：K40 麦克风已通过系统弹窗选择“仅在使用中允许”（持久运行时授权，`RECORD_AUDIO: granted=true`；非一次性）；A40 无业务数据检查保留授权、未触发录音；通知权限按 A30 历史证据保留。
6. A20/2 真人口述轮次（2026-12-19 12:11–12:12，用户手动开始/暂停）：本机会话 7 段真实模型调用全部无有效转写（1 段 model_failed + 6 段占位“无音频”文本记为 ignored）；0 提醒/本机无 reminder_links/后端 0/Web 空，无同 ID；结论失败；A 未调用模型/未造事件。轮次后已清除 K40 测试 prefs、停止事件监听；K40 暂停页为缺配置提示（保留 7 段失败记录）；`local.properties` 待用户/协调人轮换。证据 `evidence/a20-round2-live-A-r4.log`、`evidence/a40/02-elder-after-live-round-paused.png`、`03-timeline-live-round-failed.png`；Web B-r3 确认 `evidence/a40-web-b-r3.log`（13/13；实际版本 B-r3，哈希与 B40 交接一致）。
7. A20/3 退回整改（QA 12:20）：仅非业务构建/单测/静态检查/既有脱敏证据；`GptParser` 增加无音频占位结构识别失败（A-r5，45 单测）；K40 原地升级 A-r5 保留历史；静态核对录音（AudioRecord 16k/mono/16bit、WAV 标准头）与请求（chat/completions `input_audio` base64 wav），并核对供应商公开页面（未确认音频输入支持）；未调用 API/未改模型/未重试。待用户决定供应商兼容方案；G2 仍阻塞。证据 `evidence/build-A-r5.log`、`junit-A-r5-*`、`evidence/a20-rectify-A-r5.log`；记录 `V2/tasks/records/01-A20.md` 派次 3。

## 可复现命令（工作区根目录 `D:\old_omi`）

```powershell
# 构建 + 单测 + A-r4 artifact
powershell.exe -NoProfile -ExecutionPolicy Bypass -File V2\android\scripts\build.ps1 -Version A-r4

# LIVE 无业务数据真机检查（不带凭据/模型/事件；本轮已 37/37 PASS）
$env:TMP = "$env:USERPROFILE\Documents\deepseek-harness\default-workspace\.tools\tmp"; $env:TEMP = $env:TMP
python V2\android\tools\a40_live_ui_check.py

# A20/2 真实口述准备（仅说明；A 不得自行执行开始/语音/模型调用）
# 后端: 本机 B-r2 server.py --port 8000 --data-dir <空目录>（运行时演示 Token 环境）；adb reverse tcp:8000 tcp:8000
# K40: 打开小安 V2 → 我是老人（已在暂停页）→ 用户手动点“开始守护”→ 真人现场短句 → 暂停/告知 A
# 只读监听: python V2\android\tools\a20_round2_watch.py（仅轮询真实后端 inbox，出现真实事件退出，不造事件/不调用模型）
```

- 旧脚本（`a20_sample_device_test.py`、`a20_real_audio_e2e.py`、`a20_real_gpt_e2e.py`、`a20_direct_audio_probe.py`、`a30_child_e2e.py`、`a10_*`）只作历史证据/可复现旧版本，LIVE 后不得作为 A-r4 验收依据或再次运行；已移除 `a40_ui_e2e.py`、`a40_quick.py`。
- `a40_live_ui_check.py` 不启动后端/模型、不写 App 配置、不造事件、不播放音频、不进入子女角色；仅安装/清旧数据/UI/键盘/大字/系统返回。
