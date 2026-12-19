# 安伴｜问小安自动发家人协助（无设置入口）与小安语音回答（TTS）

## 用户需求

- 老人端设置中的“家人协助 · 接收请求”入口不需要，直接在问小安中执行；问小安根据老人的明确需求向子女发送协助请求。
- 小安能否调用喇叭：小安的回答不再使用文字方式，而是采用语音回答。

## 实现

### 1. 去掉设置里的“家人协助 · 接收请求”入口

- `ElderActivity.buildManagementPage()` 删除“家人协助 · 接收请求”按钮；老人端设置只剩守护管理、记录管理、开发设置三项（已真机核对）。
- 老人端不再进入独立协助页；`AssistActivity` 保留给子女端使用（老人端无入口）。

### 2. 问小安根据老人明确需求自动向子女发送协助请求

- `Gpt.ASK_SYSTEM_PROMPT` 增加第三个判断字段 `assist`，输出 JSON 改为：
  `{"answer":"...", "danger":false, "operate":false, "assist":false}`
  - `assist=true` 仅当老人明确请求家人协助（“叫女儿来帮我”“让儿子帮我处理”“找家人来帮忙”“我不方便，叫孩子过来看看”“帮我告诉家人我需要帮忙”）；
  - 小安自己能回答/能自己操作（operate=true）时 assist=false；danger=true 时 assist=false（危险由 danger 提醒家人，不重复发）。
- `QuestionSafety`：`QuestionVerdict` 增加 `assist`；解析模型 `assist`；模型未给该字段时用 `looksFamilyHelp()` 本地兜底（家人称呼 + 求助/联系动作，排除“女儿的电话是多少”等纯信息询问）；危险或 operate 时不会走本地兜底 assist。
- 首页问小安流程（`ElderActivity`）：
  - 老人说话 → 本机 Vosk 转写 → 模型返回 `assist=true` 时，问小安**自动调用 `AssistRemote.requestHelp(config, 识别出的需求文字)`** 向子女发送协助请求（`/api/v1/assist/screen_request`，15 分钟有效）；
  - 首页面板状态显示“已把需求发给家人，家人可以让小安帮忙操作手机。操作时屏幕上会显示“停止”按钮。”，失败提示检查家庭后端；
  - 不再显示、也不需要“请家人帮我办这件事”按钮；
  - 问答私有 Markdown 记录增加 `## 家人协助` 小节（已/未能发送协助请求）。

### 3. 小安语音回答（TTS，不再用文字展示回答）

- 新增 `VoiceSpeaker.kt`：封装系统 `TextToSpeech`（`Locale.CHINA`，必要时回退 `SIMPLIFIED_CHINESE`，语速 0.95，音频属性 MEDIA/SPEECH）；初始化未完成时缓存待播文本；没有可用中文语音引擎时回调 `onUnavailable`。
- `AndroidManifest.xml` 增加 Android 11+ 包可见性声明：
  ```xml
  <queries><intent><action android:name="android.intent.action.TTS_SERVICE" /></intent></queries>
  ```
  （联调中发现缺少该声明时 MIUI 的 AppsFilter 会拦截绑定讯飞/小爱 TTS 服务，导致无法播报。）
- `ElderActivity`：
  - 新增 `AskState.SPEAKING`：模型返回回答后，首页不再把回答文字写进 `askAnswer`（保持隐藏），改为通过 `VoiceSpeaker.speak(reply)` 播报；面板显示“小安正在说话…”；
  - 播报期间守护保持暂停，**等 TTS 播完（最长 30 秒超时保护）后再恢复守护**，避免守护把喇叭里小安的声音当成老人说话录进去；
  - 播报中可点“停止播放”（或切页/离开），会立即停止 TTS 并恢复守护；
  - 仅当手机没有可用中文语音引擎/播放失败时，降级显示文字回答并提示“语音回答暂时不可用，已改为文字显示”；
  - 首页提示改为“小安会用语音回答你；判断有危险时会立即提醒家人。”；识别到的老人原话“你问的是：…”仍保留显示；危险提醒、协助、屏幕操作、付款接手等状态提示仍以文字展示；
  - `onDestroy` 释放 TTS 资源。

## 验证结果

- Android 单元测试：**96/96 通过**（新增 `parsesAssistFlagAndFamilyHelpFallback`：assist 解析、显式 false、危险优先不重复、缺失时本地兜底、operate 不误判 assist、正反例）。
- 设置页核对：K40 老人端设置页仅显示 守护管理 / 记录管理 / 开发设置，没有“家人协助 · 接收请求”。
- 模型提示词离线验证（同一 `ASK_SYSTEM_PROMPT` 直连 `gpt-6.3-astra`）：
  - “叫女儿来帮我”“让儿子帮我处理一下这件事”“我不方便，叫孩子过来看看”→ `assist:true, operate:false`；
  - “今天天气怎么样”“给女儿打个电话”→ `assist:false`；“帮我打开蓝牙设置”→ `operate:true, assist:false`；“着火了”→ `danger:true, assist:false`。
- K40 真机语音回答实测（A-r20 / versionCode 29，SHA256 `593d7438ffe8e5d5de781d4f0021c706e7373cfe64be2c821efaa63a0f40cd4e`）：
  - 用户对着首页“打给小安”分别说了“今天天气怎么样”“今天青岛天气怎么样”；
  - 本机记录生成：提问“今天青岛天气怎么样”，回复“我现在看不到实时天气。您可以打开手机上的天气应用，查看青岛今天的温度、下雨情况和空气质量。”；
  - 页面仅显示“你问的是：今天青岛天气怎么样”与状态，**没有显示回答文字**；
  - 系统日志（`com.xiaomi.mibrain.speech` 的 TtsService / CloudTtsEngine）显示 20:14:16–20:14:25 实际合成并播放了整段回答（`onSynthesizeText Start: text=我现在看不到实时天气。……空气质量。` → `CloudEngineListener onStart` → `onEnd`）；
  - 播报结束后 `ElderService` 自动恢复运行；首页回到“打给小安 / 再点一下，可以继续问”。

## 待验与说明

- “问小安自动发家人协助”的真人语音端到端：模型 `assist=true` 判定与 `AssistRemote.requestHelp` 接口均已验证，但联调观察窗口内用户未再说“叫女儿来帮我”这类话，故该语音入口的最终链路留待真人试说；说出后子女端“请小安帮忙”页会立即出现这条等待中的需求，子女点“让小安操作手机”即可启动 AI 控屏。
- TTS 在 K40 上使用系统默认的 `com.xiaomi.mibrain.speech/.tts.TtsService`（云+本地引擎，本次在线合成正常，耗时约 9 秒）；若断网且本地引擎未初始化，可能播报失败并触发 30 秒超时后恢复守护，后续可按需下载系统离线中文语音数据。
- 联调后 K40 停留在老人端首页、守护运行中，动画缩放已恢复为 1.0；8010 后端运行中并默认启用本机子女 Web 免 Token。
