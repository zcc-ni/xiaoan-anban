# 双端设置去掉卡片

## 用户需求

去掉老人端和子女端设置中的所有卡片，保留设置内容和功能。

## 实现

- 原生 Android 共享设置分组 `AnbanPanels.group` 去掉白底、描边、圆角、阴影和嵌套内边距，改为普通分组标题与内容间距。
- 老人端 `SettingsForm` 的后端/GPT 表单容器改为无背景、无阴影、无圆角；提示条也改为普通说明文本。
- 子女端设置页不再使用守护管理/连接设置卡片分组，直接显示分组标题、按钮和表单。
- 设置按钮自身保留可操作样式；业务按钮、输入框、保存校验和角色切换逻辑不变。

## 验证

- `gradle -p Z:\V2\android :app:assembleDebug --no-daemon`：`BUILD SUCCESSFUL`。
- APK 已安装到 `emulator-5554` 并启动，当前前台为 `MainActivity`。