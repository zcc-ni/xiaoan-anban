# A20/3 无音频误判整改与请求静态核查

- 时间：2026-12-19 12:28 +08:00；执行端：本机 DSH；实际模型：未核实（会话标识 `deepseek-v4.1-flash-1214`）
- 触发：任务板 12:20 将 A20 退回整改（派次 3），QA 12:20 要求修正无音频占位误判并静态核查请求；禁止重试/重新要求口述/播放或模拟音频/切换接口或模型。
- 结果：A-r5 已交付（A-r4 保留）；分类误判已按返回结构修正并有单测；请求/供应商支持静态核查已完成事实/未知点/最小建议；G2 仍阻塞，不自行判通过。

## 用户/QA 要求摘要

- QA 12:20：A20/2 真实轮次 7 段、1 model_failed、6 段无音频占位被记为 ignored、0 有效转写/0 提醒；明确无输入/不可转写占位必须标记识别失败并对老人可见，不作为原文、闲聊或有效语义，不发提醒；结合返回结构区分真实话语，不以包含单个词为唯一判据；保留历史记录。
- 静态核查录音编码、请求格式、供应商支持范围，报告已证实事实、未知点、最小可行修正建议；仅允许非业务构建、静态检查、既有脱敏证据；禁止重试、重新请求口述、播放或模拟、切换接口或模型。
- A 追加 01-A20.md 派次 3、版本、检查结果、未验项；分类修正不能代替 G2 真人通过；C40 可继续、C41 非空联调待验。

## 实际完成

### 1. A20/3 分类修正（A-r5，`GptParser.kt`）

- 结构优先识别失败：
  1. 元数据明确无音频：`hasAudio/audioReceived/audioProvided/audioDetected=false` 或 `noAudio=true`；
  2. `transcript` 全部显式时间戳 `endMs<=startMs`（零/负时长，无真实语音覆盖）；
  3. 整段每一行均为无音频/不可转写占位文本。
- 占位文本判定为整段、多信号（无输入表述 + 音频词 + 无法转写/检测不到/裸失败短句；英文 No audio / Unable to transcribe），不是单词包含；真实长句含“没有声音/未收到音频，无法转写”等词不误判；有单测覆盖。
- 失败路径：`GptParser` 抛 `IOException` → `ElderService.handleModelFailure` 记 `model_failed`、`AppState.lastError`；老人端显示“模型识别失败/未生成提醒”，时间轴/最近记录为“模型识别失败 · 未发送/本次未识别到文字”；不写转写行、不进入隐私/外发、不发提醒。
- 历史记录：不迁移/不删除/不清库；A20/2 的 7 段真实失败记录保留（6 条旧 ignored 占位不追溯改写）；仅 A-r5 起的新返回使用新判定。
- 未改请求格式、未改模型/Endpoint/供应商、未调用真实 API、未重试、未重新要求口述、未播放/模拟音频。

### 2. 静态核查

- 已证实事实：
  - 录音：`AudioRecord` MIC、16kHz、单声道、PCM16、100ms 块；RMS VAD，最长 15s；`Wav.writeWav` 标准 RIFF/WAVE 头（PCM、单声道、16bit、16kHz），临时 WAV 处理后删除。
  - 请求：`POST {gptEndpoint}`（`/v1/chat/completions`）；Bearer 仅请求头；JSON model + messages（system + user content：text 与 `input_audio={data: Base64.NO_WRAP(wav), format:"wav"}`）、temperature=0、response_format json_object；无 stream；连接 8s/读 45s/写 15s；请求形状符合 OpenAI Chat Completions 的 `input_audio` 常见写法。
  - 音频确实随请求发送：A20/1 假 GPT 收到 `input_audio` base64 243,260 字符；同供应商/同模型用已知 4.22s 16k mono 16bit WAV 直连对照仍返回占位无音频文本；A20/2 7 段真实调用同样失败。不是仅由 K40 麦克风/VAD 导致；客户端漏发音频无证据/反证。
  - 外部公开页面静态核对（2026-12-19 12:25 +08，仅抓取页面，未调用 API；外部内容仅作参考）：[模型页](https://labs.next-router.org/models/gpt-6.3-astra) 为 OpenAI Chat（含 Responses 入口），未见 `input_audio`/音频输入支持确认；[输入文件页](https://labs.next-router.org/docs/files) OpenAI Chat 行仅列图像最多 8 个且标注“还没带文件实测过”，未列音频；[快速开始](https://labs.next-router.org/docs) 说明请求经 NextRouter 原样转发到 `api.openai-next.com`。
- 未知点：
  - 该路由/模型是否支持 Chat Completions `input_audio`（或仅 Responses API/其他字段/格式）；
  - 若支持，所需 `modalities`/格式（如 pcm16）/文件上传等方式；公开页无音频输入示例；
  - A20/2 第 1 段 `model_failed` 的具体原因（无原始响应留存）与其余 6 段占位差异；
  - 供应商对音频的解码/限制及返回占位的原因；无授权新调用，无法进一步实测。
- 最小可行修正建议（待用户/协调人决定；A 未执行）：
  1. 保留 A20/3 分类修正（A-r5），先杜绝占位当原文/假 IGNORE（不解决识别能力）；
  2. 向供应商确认该模型音频输入方式；若支持，按其示例在另行授权的任务中调整请求并安排一次获批真人语音；若不支持，用户决定更换已确认音频可用的 OpenAI 兼容模型/Endpoint（A 不自动切换/不重试）；
  3. 若沿用文本模型，可讨论“独立 STT + 原模型分析”的合规拆分（新增第三方音频处理，须用户明确授权后设计；本轮未做）。

### 3. 构建/检查

- `build.ps1 -Version A-r5`：BUILD SUCCESSFUL；`xiaoan-v2-A-r5.apk` 2,745,813 字节，SHA256 `56baa22a333491dc64c48b0ebbb9c967fa872dde9b4d87a46fa9967dd9d96110`；A-r4 保留。
- JUnit A-r5：**45/45**（Net 6、Privacy 5、GptParser 11、InboxReconcile 7、InboxUiLogic 9、RealModePolicy 7）；GptParser 新增 6 项：零时长占位、无时长占位集合、伪造正时长占位、无音频元数据、真实长句含音频词/占位短语不误判、零时长变体。
- K40 非业务检查（`a20_rectify_check.py`，8/8 PASS）：仅 `install -r` A-r5，不清数据/不写配置/不启动守护/不调用模型；版本 A-r5/14；`shared_prefs` 为空；暂停页缺配置提示；历史 7 段失败记录与最近占位失败文本保留；无服务；留在暂停页。证据 `evidence/a20-rectify-A-r5.log`、`evidence/a20-rectify-A-r5-history.png`。

## 决定与分工

- A20/3 只交分类修正与静态核查；不做供应商切换、请求形状尝试、音频回放/模拟或真人重试；不自行判 G2 通过。
- A40 仍为待补证：A-r5 UI 与 A-r4 相同；本轮无新 A40 成功链路/同 ID/独立子女设备证据；A-r4 保留。C40/C41 不受本轮 A 阻塞，真实非空联调仍待用户决定与后续轮次。
- K40 保持老人端、暂停、缺配置、保留历史失败记录；不切角色。Web B-r3/后端可作只读支持。
- 任务板继续轮询；等待 QA/协调人对供应商兼容方案及是否批准新的验证方式作出决定。

## 证据与记录

- `V2/tasks/records/01-A20.md` 派次 3、`01-A40.md` A-r5 关系说明、`V2/tasks/A.md` 回执。
- `V2/android/evidence/build-A-r5.log`、`junit-A-r5-TEST-*.xml`、`a20-rectify-A-r5.log`、`a20-rectify-A-r5-history.png`。
- `V2/android/tools/a20_rectify_check.py`（非业务升级/历史检查）。
- 不保存/提交：真实音频、用户实说话语原文、密钥、PIN、设备序列号；供应商页面核对仅静态、未调用 API。
