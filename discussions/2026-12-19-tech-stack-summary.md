# 小安技术栈核对

## 用户需求

了解项目实际使用的技术栈，用于项目介绍。

## 回复摘要

Android 双角色客户端使用 Kotlin 和原生 View。Vosk 负责手机本地中文转写，系统 TTS 朗读回答。通过 OpenAI 兼容 API 调用配置为 gpt-6.3-astra 的模型。屏幕操作使用 Android 无障碍服务。Python 标准库提供 HTTP 和 WebSocket 服务，数据存储使用 SQLite、JSON 和 Markdown。家人网页使用原生 HTML、CSS、JavaScript。

## 决定

按 A-r23 实际实现描述，区分安卓子女端的 WebSocket 通知与网页端的定时轮询。

## 验证结果

静态核对 Gradle 依赖、语音与屏幕服务、模型配置、记忆存储、后端路由和网页请求代码。本轮未重新构建或调用模型。
