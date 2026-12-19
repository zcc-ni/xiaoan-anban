# 小安 V2 · 静默语音守护（真实手机演示）

**协作入口** [任务板](TASKS.md) · [本机 A](tasks/A.md) · [另一台 B 请先接单](tasks/B.md) · [验收](tasks/QA.md)

- 版本：v0.1 设计评审稿
- 日期：2026-12-18
- 当前阶段：**PRD / 用户流程 / 技术架构 / 设计原型已完成；V2 正式实现尚未开工**
- 当前测试资源：**一部 Android 真机 + 电脑**。先按[设计评审与两人分工](docs/REVIEW_ONE_PHONE.md)分段联调。下文及原设计中的双机同时演示保留为待验证目标，不使用雷电模拟器。
- V1 与旧文档保持独立：`../V1/`、`../archive/`

## 交付物

| 交付物 | 文件 |
|---|---|
| PRD 文档 | [docs/PRD.md](docs/PRD.md) |
| PRD 总览图 | [docs/images/prd-overview.png](docs/images/prd-overview.png) · [HTML 源文件](docs/diagrams/prd-overview.html) |
| 用户流程与状态图 | [docs/images/user-journey.png](docs/images/user-journey.png) · [HTML 源文件](docs/diagrams/user-journey.html) |
| 技术架构图 | [docs/images/technical-architecture.png](docs/images/technical-architecture.png) · [HTML 源文件](docs/diagrams/technical-architecture.html) |
| 技术架构说明 | [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) |
| 真实手机演示指南 | [docs/DEMO_REAL_PHONE.md](docs/DEMO_REAL_PHONE.md) |
| 可点击设计原型 | [prototype/index.html](prototype/index.html) |
| 设计原型总览图 | [docs/images/prototype-overview.png](docs/images/prototype-overview.png) · [HTML 源文件](docs/diagrams/prototype-board.html) |
| 设计原型说明 | [prototype/README.md](prototype/README.md) |

## 一句话产品

> 老人在 Android 手机上手动开启“小安”，像平常一样说话；App 直连 GPT-6.3 理解语音。完整文字和时间轴只留在老人这台手机，子女端只收到必要的摘要与安全求助。

## 核心决定

1. **主演示**：老人 Android 真机 + 电脑后端与子女 Web。同期开发同一 APK 的子女角色，单独实测通知。
2. **单 APK 双角色**：同一 Android 安装包承载老人端与子女端。
3. **App 直连 GPT-6.3**：后端不做 ASR、不代理 GPT，只接收摘要事件、做幂等/状态与 WebSocket 广播。
4. **隐私边界**：完整转写与时间轴只在老人手机 SQLite；后端与子女端永远没有全文/音频。
5. **安全优先**：火情、燃气、跌倒、明确呼救、突发不适等使用 `URGENT/ALERT`，高优先级通知 + 震动；优先于“别告诉”；不做医疗诊断。
6. **样例模式可回退**：GPT 或网络不可用时明确切到样例模式，不伪装真实调用。

## 快速查看

1. 直接打开设计原型：[prototype/index.html](prototype/index.html)（浏览器即可，无需服务）。
2. 看整体设计：[设计原型总览图](docs/images/prototype-overview.png)。
3. 看产品与技术方案：[PRD 总览图](docs/images/prd-overview.png)、[用户流程与状态图](docs/images/user-journey.png)、[技术架构图](docs/images/technical-architecture.png)。
4. 真机演示前阅读：[DEMO_REAL_PHONE.md](docs/DEMO_REAL_PHONE.md)。

## 目录结构

```text
V2/
├── README.md
├── docs/
│   ├── PRD.md
│   ├── ARCHITECTURE.md
│   ├── DEMO_REAL_PHONE.md
│   ├── diagrams/           # 图表与原型总览的 HTML 源文件
│   └── images/             # 渲染后的 PNG 图
├── prototype/
│   ├── index.html          # 可点击原型
│   ├── styles.css
│   ├── app.js
│   ├── README.md
│   └── screenshots/        # 各页面与总览截图
└── scripts/
    ├── capture.cjs         # 本地 HTML → PNG 截图（仅文档/设计稿用）
    ├── proto-check.cjs     # 原型交互自检
    └── probes/             # 布局检查脚本
```

## 当前状态与下一步

- 已完成：PRD 图、用户流程与状态图、技术架构图、可点击设计原型、真实手机演示文档。
- 已验证：原型交互自检 23/23 通过；各页面无内容溢出（详见讨论记录）；文档/设计图渲染无错误。
- 尚未完成：
  1. V2 正式 Android / 子女 Web / 后端实现（当前 V2 只有设计与文档；`.tools/xiaoan-app` 与 `.tools/proto-backend` 是参考原型）。
  2. 真实 GPT-6.3 音频请求验证（需 endpoint / 模型 ID / API Key）。
  3. 两台真实手机安装、权限、锁屏后台、通知到达与端到端联调。
- 评审本设计后，再开始实现与真机验证。


