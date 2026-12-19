# 安伴｜嘈杂环境中的老人语音识别

## 用户需求

调研嘈杂环境下的声音识别方案。本轮按老人说话内容识别和说话人归属分析，仅考虑纯软件。

## 回复摘要

V2 Android 的 ElderService.kt 使用 16 kHz 单声道录音，依据音量是否超过 max(500, 估计底噪 × 2.5) 切段。轻声可能漏录，突发响声可能误触发。电视对白也是语音，单靠语音检测无法排除。

## 决定与建议

- 本轮仅调研。建议先用 sherpa-onnx 接入 Silero VAD，保留开头缓冲，沿用现有转写，单独对比 Android 系统降噪开关。
- 主动问答限定在用户发起的交互内。守护模式可在本人同意后评估本机声纹验证。多人重叠且归属不明时不写入个人事实，不自动通知子女。原文不自动共享。
- 若切段完整仍错字多，再对比中文识别模型。若主要是重叠语音，再评估目标说话人提取。

## 验证结果

已核对本地采集代码及 [Android 降噪接口](https://developer.android.com/reference/android/media/audiofx/NoiseSuppressor)、[Silero VAD](https://github.com/snakers4/silero-vad)、[sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx)、[3D-Speaker](https://github.com/modelscope/3D-Speaker) 的能力范围。未做真机测试。建议固定手机和距离，分别测试安静、风扇、电视、多人插话及纯背景，统计整句漏检率、每小时误触发次数、字错率和错误归属次数。
