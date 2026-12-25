# 小安 V2 · 应用与服务

当前 Android 老人端、Android 家人端、网页家人端和家庭后端均在此目录开发。请先阅读[项目首页](../README.md)，了解本地启动、语音依赖、权限和测试方式。

## 代码入口

- [Android 工程](android/)包含两个角色。老人端提取[事件摘要](android/app/src/main/java/com/xiaoan/v2/EventSummary.kt)，家人端在[提醒页面](android/app/src/main/java/com/xiaoan/v2/ChildActivity.kt)查看进展和周报。
- [家庭后端](backend/server.py)托管网页，处理角色认证、提醒和协助请求。[事件存储](backend/anban/store.py)负责幂等和状态变更，[关怀模块](backend/anban/care.py)负责合并与汇总。
- [网页家人端](web/family/)由后端同源提供，无需额外打包。

## 收件箱兼容性

家人端请求 `GET /api/v1/inbox`，携带 `X-Xiaoan-Care: weekly` 时会同时收到 `items` 和 `weekly`。后台通知仍使用基础收件箱，避免因为次数更新重复提醒。旧后端没有周报字段时，客户端隐藏周报入口。

[设计文档](docs/)、[历史任务板](TASKS.md)和[早期原型](prototype/)保留原阶段的设计与验收记录。版本信息和功能范围以当前源码为准。
