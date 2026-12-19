# 模型更新与家庭远程协助

## 用户需求

独立完成项目同步、内置指定 Custom 模型连接和子女用 AI 协助老人操作手机的方案，不派发其他代理。

## 回复摘要

本机是共享目录主机。V2 Android 已包含最近讨论的单端界面和 23 点提示，V3 为设计文档。根目录及 V2 没有 Git 远端，未拉取独立的 V1。基于现有共享源码构建 A-r9，版本号 18。

## 决定

使用 gpt-6.2-sol 和 https://api.openai-next.com/v1/chat/completions。专用 debug 构建通过 XIAOAN_PRIVATE_DEMO_KEY 注入已有本地密钥，锁定模型，不回显。普通构建不内置密钥。专用包可被提取凭据，仅留本机，演示后轮换。家庭后端地址及角色 Token 继续单独配置。

[远程方案](../V3/REMOTE-ASSIST.md) 采用 AI 解析、子女确认、老人逐次授权和本机受限执行。尚未上线。

## 验证结果

离线 testDebugUnitTest 和 assembleDebug 成功，62 项通过，零跳过。已核对 APK 版本和 DEX 内三项连接配置。未安装、未录音、未请求模型，真实音频兼容性和双机操作待验。
