# 安伴｜项目现状检查、模型识别失败定位与首页语音助手/自动守护改造

## 用户需求

- 检查 `D:\old_omi` 项目现状（只检查代码和业务功能）。
- 老人端出现“模式/模型识别失败”，定位原因；测试机 K40 已接通本机，可做联调。
- 守护模式进行中时进入问小安：自动暂停守护，问完后自动重启守护（全程自动，老人无感）。
- 问小安分析老人问题；危险问题推送给子女端。
- 老人端进入默认开启守护模式，不需要手动开启。
- 点击问小安（打给小安）不做页面跳转，做成首页内直接录音的语音助手；不需要“问小安”页面。
- 首页上端不要“正在采集”显示，也不要停止功能。

## 项目现状（代码与业务功能）

- **V1**：Python 后端 + 静态老人/子女网页，`fixture` 固定样例与 `deepseek` 协议链路；演示级，保留在 `V1/`，非当前主线。
- **V2**：当前主线。Android 老人端/子女端（`V2/android`）+ Python 后端（`V2/backend`，当前本机 8010 实例运行正常）+ 子女端 Web（`V2/web`）。
  - 老人端：登录/配置 → 守护采集（AudioRecord 16k 单声道、VAD 切段、临时 WAV）→ 本机 Vosk 转写 → 模型分析出提醒/求助 → 固定模板上报 `/api/v1/voice/reports` → 本机时间轴与私有 Markdown。
  - 子女端：APK 与 Web 复用 `GET /api/v1/inbox`、`POST /api/v1/inbox/{id}/follow-up`、WS `/api/v1/child/stream`；紧急提醒置顶提示。
  - 另有“问小安”与“家人协助（8010 协助接口）”增量；V3 主动服务仅少量入口，其余保持“暂未开放”。
- **V3**：只有设计稿与范围说明（`V3/ACTIVE.md`、`design/`），没有独立实现；多数入口尚未接入后端。
- 检查中发现并顺手修复的既有界面缺陷：`ElderActivity.buildSettingsSection` 中箭头 `TextView` 默认 `MATCH_PARENT`，把左侧标题列挤成 0 宽，导致设置页“守护管理 / 记录管理 / 开发设置”三张卡片只剩空白和箭头。已给箭头显式 `WRAP_CONTENT`。

## “模型识别失败”原因（已定位）

- K40 升级前实际安装的是 **A-r14（versionCode 23，17:03 安装）**，不是已构建的 A-r15/A-r16；A-r15/A-r16 及对应 APK 未安装到测试机（`artifacts/` 当时只到 A-r8）。
- A-r14 仍走旧链路：`Gpt.analyzeAudio` 把 WAV 以 `input_audio` 发给模型。K40 本机数据库 `segments.note` 与聊天记录（17:09、17:24、17:30 三轮真实守护）显示：
  - `模型失败：模型响应缺少转写`
  - `模型失败：模型响应未包含可识别语音（转写时长为零）`
  - 部分被记为 `ignored` 的记录，其 `lines` 是模型占位文本：“未收到音频，无法转写。”“未提供音频，无法转写。”或复述提示词。
- 结论：模型接口没有收到/处理音频，返回的是无音频占位或零时长转写，`ElderService` 统一记为“模型失败”，老人端统一显示“模型识别失败”。
- 源码中 A-r15 已改为本机 Vosk 转写后把文字发给模型，A-r16 将内置模型从 `gpt-6.2-sol` 改为 `gpt-6.3-astra`；这些改动此前没有形成安装到 K40 的包。
- 附带问题：旧 `ElderService` 把本机 Vosk 的“未识别到语音”等异常也归入 `handleModelFailure`，也会显示成“模型识别失败”；本轮首页助手中已将“没听清（本机识别为空）”和模型错误分开提示。

## 本轮决定与代码改动（A-r17，versionCode 26）

- **默认自动守护**：`ElderActivity` 首次 `onResume` 自动调用 `startGuardService()`；配置缺失/无麦克风权限时在首页显示提示或请求权限。用户仍可在设置 → 守护管理里手动暂停/开始（首页不再出现采集状态和停止按钮）。
- **首页内嵌语音助手（无跳转）**：
  - 删除 `QuestionActivity.kt` 及 Manifest 入口；首页“打给小安”卡片成为唯一入口。
  - 点击卡片：若守护运行中，先自动暂停（释放麦克风，`GuardHandoff` 记住原守护起点）→ 停留 `ElderActivity` → 本页 `AudioRecord` 录音（再点一下结束；检测到说话后静音 1.2s 自动结束；最长 12s；8s 无声自动结束）→ `LocalSpeech` 本机 Vosk 转写 → `Gpt.ask` 分析（`{answer, danger}`）→ 首页显示“你问的是… + 回答”；若危险，显示红色提醒条并推送子女端 → 本轮结束自动重启守护，计时沿用原起点。
  - 录音/识别/模型处理中可点“取消这次提问”；切到其他页、按 Home 离开也会取消本轮并自动恢复守护；离开老人端（切换角色/返回）时不恢复守护。
- **危险问题推送子女端**：新增 `QuestionSafety.kt`：
  - 解析模型 JSON `{"answer": "...", "danger": true/false}`，容忍代码块与前后说明；模型未按 JSON 返回、缺少 `danger` 或模型调用失败时，用本地高置信危险词兜底（过滤“如果/假如/邻居家…”等假设句）。
  - 危险问题复用 `POST /api/v1/voice/reports`，`needReminder=true, topic=URGENT, intent=ALERT, priority=URGENT, summary=PrivacyPolicy.SUMMARY_URGENT, source=elder_question`，只发固定模板、不含提问原文；网络错误/5xx 用同一 `eventId` 重试，4xx 不重试。
  - 问答与推送结果保存在本机私有 `files/conversations/question_*.md`（含 `## 家人提醒`）。
- **模型提示词**：`Gpt.ask` 系统提示改为“回答问题 + 判断是否现实危险”，要求只输出 JSON；不加 `response_format` 以兼容当前接口。
- **守护接力**：新增 `GuardHandoff.kt`；`ElderService.ACTION_START` 支持恢复起点（`RESUME_BASE_ELAPSED`），启动成功/失败会通知状态，恢复时计时连续、界面不闪“已暂停”。
- **文案修正**：守护管理页说明改为“进入老人端会自动开启守护”；真实模式说明改为“语音在这台手机上转成文字，文字会发送到模型服务分析”。
- **版本与产物**：`V2/android/artifacts/xiaoan-v2-A-r17.apk`（85,387,370 字节，SHA256 `80c1bdf56aa90b8157007b263a1c182e8294ccd1d47ad91eed27f0983754d511`），已安装到 K40（versionCode 26 / versionName A-r17）。

## 验证结果

- **单元测试**：`build.ps1 -Version A-r17 -TestOnly`，84/84 通过（0 failures / 0 errors）。新增 `GuardHandoffTest` 5 项、`QuestionSafetyTest` 14 项（危险解析/回退/本地信号、固定模板与无原文、MockWebServer 成功/5xx 同 eventId 重试/4xx 不重试）。
- **K40 联调（本机 8010 后端）**：
  - 安装 A-r17 后从角色入口进入老人端，**未手动点“开始守护”**，`dumpsys activity services` 已出现 `ElderService`；首页截图与 `uiautomator` 均无“正在采集”状态条和“停止”按钮，仅“打给小安”卡片与设置齿轮。
  - 点“打给小安”：顶部 Activity 仍为 `ElderActivity`（无跳转），`ElderService` 暂停，页面显示“正在听，请说话…”与“取消这次提问”。
  - 取消这次提问 → 面板清空、`ElderService` 自动恢复；录音中切到设置页 → 自动取消并恢复守护。
  - 正常问题实测（本机识别→模型→回答→自动恢复守护）：家中环境音被识别为“怎么还没”，模型答“您是说什么事情还没到、还没完成吗？请再说清楚一点。”；另一轮真实说话识别为“我要在淘宝买可乐…”，模型给出购物步骤。两轮均未生成子女端提醒（inbox 数量 0/1 未增加），守护均自动恢复。
  - 危险问题实测：用户对 K40 说“着火了”，本机转写为“着火了”，模型答“马上离开着火处，别拿东西、别坐电梯…拨打119…”，页面显示已提醒家人；本机 `question_b83b0c24….md` 含 `## 家人提醒：已发送安全提醒（仅固定模板，不含提问原文）`；子女端 `GET /api/v1/inbox` 出现 1 条 `category=URGENT, status=OPEN, priority=URGENT, summary=老人端检测到可能的安全求助，请立即联系确认。`。
  - 模型提示词离线同格式验证（`gpt-6.3-astra`）：“着火了”→`danger:true`；“我胸口疼得厉害，喘不上气”→`danger:true`；“今天天气怎么样”→`danger:false`。
  - 联调结束后已恢复 K40 的 `animator_duration_scale/window_animation_scale/transition_animation_scale` 为 1.0。

## 待验与提醒

- 子女端 Web/子女 APK 的界面展示与通知由既有 inbox 轮询/WS 驱动；本轮已验证后端 inbox 出现 URGENT 固定模板提醒，未在 K40 上切子女角色截图确认。
- 本机 Vosk `vosk-model-small-cn-0.22` 对长句/环境音识别误差较大（测试中出现冗余字词），属模型精度问题，不影响本轮链路。
- `V2/android/local.properties` 含测试 API Key，并被内置进专用演示 APK；注意不要提交、外传或写入记录，建议后续轮换。
- K40 当前停留在老人端首页（最后一次问答结果可见），守护由应用自动运行。
