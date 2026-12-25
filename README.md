<p align="center">
  <img src="V2/android/app/src/main/res/drawable-nodpi/xiaoan_sprout.png" width="132" alt="小安的小芽形象">
</p>

<h1 align="center">小安 · 安伴</h1>
<p align="center"><strong>让每一代人，都能与世界共振</strong></p>

小安是一款面向老人和家人的纯软件 AI 助手。老人可以直接说出想做的事，遇到困难时再邀请家人协助。家人可以在手机或浏览器里查看事件摘要、跟进事项和近七天的变化。

[下载 Android 演示包](https://github.com/zcc-ni/xiaoan-anban/releases/latest) · [观看 90 秒路演《共振》](./小安-共振-90秒路演版.mp4) · [本地体验](#本地体验) · [Android 构建](#android-构建) · [数据与权限](#数据与权限) · [开发与验证](#开发与验证)

## 一件事如何被持续跟进

假设老人周一说“客厅吊灯一直闪”，周三又提到同一件事，周五说“现在完全不亮了”。

| 时间 | 家人端看到的变化 |
| --- | --- |
| 周一 | 收到客厅吊灯闪烁的提醒，可标记为已跟进 |
| 周三 | 记录第二次提及，保留原来的跟进状态 |
| 周五 | 同一张卡片更新为无法点亮，重新进入待跟进 |
| 查看周报 | 看到近七天提及次数、涉及天数，以及从闪烁到无法点亮的变化 |

当前使用规则关联事件。明确房间与灯具的维修提醒按最近一次提及滚动七天匹配；其他符合条件的普通摘要仅在 24 小时内完全相同时合并。已撤回或已解决的事项不会继续合并。每次独立的紧急求助都会单独送达，同一次网络重试不会重复建卡。

## 三个使用入口

| 入口 | 可以做什么 |
| --- | --- |
| Android 老人端 | 语音问答、朗读回答、开启语音守护、请求小安操作手机或邀请家人协助 |
| Android 家人端 | 接收提醒、标记跟进、查看周报，在老人发出请求后启动 AI 控屏协助 |
| 网页家人端 | 查看与筛选提醒、跟进事项、展开周报、通过协助码预览和发送协助方案 |

老人发出的控屏请求有效期为 15 分钟。手机操作依赖老人端启用无障碍服务。涉及付款确认等敏感步骤时，设计上由本人接手。网页协助与 Android 控屏入口的能力不同。

## 本地体验

只体验提醒和周报时，准备 Python 3.11+ 和浏览器即可。以下命令从仓库根目录执行，后端使用 Python 标准库。

```bash
python V2/backend/server.py --host 127.0.0.1 --port 8000
```

1. 打开 [家人端](http://127.0.0.1:8000/family)。可通过[健康检查](http://127.0.0.1:8000/api/v1/health)确认服务已启动。
2. 根据终端打印的 runtime config 路径，在本机打开自动生成的 `config.json`，用 `familyToken` 登录。老人端使用单独的 `elderToken`。
3. 在另一个终端执行下方命令生成一条普通测试提醒。进入家人端，展开“家庭关怀周报”，再将提醒标记为已跟进。

```bash
python V2/backend/tools/synthetic_events.py create-normal
```

以上步骤使用默认临时数据目录。可用 `--data-dir` 为服务和测试工具指定相同的独立目录，避免测试提醒混入真实家庭数据。使用环境变量配置时，需同时设置不同的 `ANBAN_ELDER_TOKEN` 和 `ANBAN_FAMILY_TOKEN`。

连接真机时，将服务绑定到电脑的可信局域网地址，手机填写同一地址和端口。手机上的 127.0.0.1 指向手机自身。当前演示服务使用 HTTP，请勿直接暴露到公网。

## Android 构建

工程位于 [V2/android](V2/android/)。使用 JDK 17、Gradle 8.9、Android SDK 35，最低 Android 7.0（API 24）。项目未附带 Gradle Wrapper。

先在本机准备以下语音依赖。仓库不包含 AAR 和离线模型，缺失时无法完整构建并使用语音功能。

```text
V2/android/speech/
├── jna.aar
├── vosk.aar
└── assets/
    └── vosk-model-small-cn-0.22/
        ├── am/
        ├── conf/
        └── ...
```

使用 Android 版 JNA、Vosk AAR，按上面的文件名放置，中文模型解压后避免重复嵌套目录。配置好 Android SDK 路径后执行：

```bash
cd V2/android
gradle testDebugUnitTest assembleDebug
```

调试包位于 `app/build/outputs/apk/debug/app-debug.apk`。安装后选择角色，配置后端地址和对应令牌。老人端语音识别使用 Vosk，语音播报使用系统中文 TTS。

模型默认配置为 Custom 的 `gpt-6.3-astra`，使用 Chat Completions 接口。老人端按应用设置配置可用的模型凭据，后端问答和协助使用 `XIAOAN_ASSIST_KEY`。使用自己的凭据，勿将密钥、运行配置或包含密钥的调试包公开。

## 数据与权限

- 开启守护需要麦克风权限。语音在本机转写，语义分析和问答可能向配置的模型服务发送文本及相关上下文。
- 完整问答保存在老人手机。家庭提醒共享事件摘要，不自动公开整段对话。主动委托协助会传递该次任务内容。
- 周报从已共享的事件记录生成，按北京时间展示过去七天的数据。撤回的事件不会出现在周报中。没有记录不能证明全天守护或老人安全。
- 本项目仍处于演示与验证阶段。网络、系统后台限制和模型识别都可能影响提醒送达，不能作为唯一的紧急求助方式。

## 开发与验证

| 目录 | 主要内容 |
| --- | --- |
| [Android](V2/android/app/src/main/java/com/xiaoan/v2/) | Kotlin、OkHttp、Vosk、TTS、无障碍服务 |
| [家庭后端](V2/backend/anban/) | Python、SQLite、HTTP、WebSocket |
| [网页家人端](V2/web/family/) | 原生 HTML、CSS、JavaScript |
| [事件关联与周报](V2/backend/anban/care.py) | 合并规则、时间窗口、周报生成 |
| [主动服务设计](V3/ACTIVE.md) | 交互设计与产品规划，功能以当前源码为准 |

从根目录运行后端和网页回归测试，网页测试需要 Node.js。

```bash
python -X utf8 -m unittest discover -s V2/backend/tests
node V2/web/tests/family-web.test.cjs
```

Windows 终端如遇中文编码问题，先在 PowerShell 中执行 `$env:PYTHONUTF8="1"`，使测试子进程也使用 UTF-8。Android 测试见上方构建命令。

**A-r24 升级提示**  此版包含事件摘要、连续跟进和家庭周报。公开演示包不预置家庭令牌或模型密钥，升级后请检查角色设置。周报与事件合并还需要同步更新并重启家庭后端，单独升级手机无法启用完整功能。
