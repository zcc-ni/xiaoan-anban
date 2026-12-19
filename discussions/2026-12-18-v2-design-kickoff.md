# 2026-12-18 V2 设计启动：PRD 图、技术架构图与设计原型

## 用户需求

1. 在当前目录 `D:\old_omi` 内为 **V2** 单独创建文件夹。
2. 先产出：**PRD 图**、**技术架构图**、**设计原型**。
3. 随后补充决定：**放弃使用雷电模拟器方案，采用真实手机做演示的方案。**

## 回复摘要

- 已创建 `D:\old_omi\V2\` 独立目录，未改动 V1、`archive` 及旧 `.tools` 原型。
- 已产出：
  - `V2/docs/PRD.md` 与 PRD 总览图 `V2/docs/images/prd-overview.png`
  - 用户流程与状态图 `V2/docs/images/user-journey.png`
  - 技术架构图 `V2/docs/images/technical-architecture.png` 与 `V2/docs/ARCHITECTURE.md`
  - 真实手机演示指南 `V2/docs/DEMO_REAL_PHONE.md`
  - 可点击设计原型 `V2/prototype/index.html`（含老人端守护、本机记录、设置、子女端提醒/紧急求助/空状态）
  - 设计原型总览图 `V2/docs/images/prototype-overview.png`
- 所有 V2 文档与设计均明确：**两台真实 Android 手机演示，不再使用雷电模拟器**；服务端地址填电脑局域网 IP，不填 `10.0.2.2`。

## 决定

- V2 作为独立工作区目录保存；当前阶段只交付设计与文档，正式实现后续另起步骤。
- 演示设备采用**真实 Android 手机**（老人机 + 子女机）和电脑后端，连接同一 Wi-Fi；必要时用手机热点或 USB 真机 `adb reverse` 作为网络备用。
- V2 定位沿用新规划：老人手动开启守护，App 直连 GPT-6.3，完整文字仅存老人手机，子女端只看摘要，安全求助优先。
- V1（`D:\old_omi\V1`）与旧原型（`.tools`）均不做改动。

## 验证结果（2026-12-18 22:55 前后）

- 图表渲染：
  - PRD 总览图：1600×1499，556,932 字节。
  - 用户流程与状态图：1680×1167，378,469 字节。
  - 技术架构图：1600×1815，555,472 字节。
  - 设计原型总览图：1880×1100，500,756 字节。
  - 本地 Markdown 链接、HTML 本地引用检查：无缺失。
- 原型自检 `V2/scripts/proto-check.cjs`：**23 项全部通过，0 失败**；覆盖角色入口、手动开始守护、未开始样例不生效、本机完整时间轴、子女端只显示摘要且不含隐私句、通知样式、已跟进、修好关闭、拒绝撤销、摔倒紧急求助、闲聊不产生提醒、重置、无页面脚本错误。
- 布局检查：7 个原型页面在 560×920 捕获画布中完整显示（手机内容基准 390×844）；页面内容无横向溢出；唯一被检测到的 `mic-orb` 5px 超出是装饰性麦克风光环的伪元素，不影响布局。
- 设计原型总览图：6 张页面截图全部加载成功，文档宽度 1880，无溢出。
- 尚未验证：V2 正式实现、两台真实手机安装/权限/锁屏后台/通知到达、真实 GPT-6.3 音频调用（仍缺 endpoint/model/key 与真机执行）。

## 产出位置

- 总览：`V2/README.md`
- 设计图：`V2/docs/images/*.png`（HTML 源文件在 `V2/docs/diagrams/`）
- 交互原型：`V2/prototype/index.html`
- 截图：`V2/prototype/screenshots/*.png`
- 文档：`V2/docs/PRD.md`、`V2/docs/ARCHITECTURE.md`、`V2/docs/DEMO_REAL_PHONE.md`
