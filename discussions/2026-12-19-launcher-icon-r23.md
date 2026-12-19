# 安伴｜桌面图标更换为“小安小芽”并重新打包安装（A-r23）

## 用户需求

- 重新打包 APK，将桌面图标换成 `黑客松宣传/12-小安-小芽透明底.png`（绿色叶片包裹黄色小芽，透明底），然后安装到调试机 K40（用户已手动删除旧版）。

## 实现

- 用源图生成多密度启动图标（暖白 `#FFFDF8` 背景，主体完整居中不裁切）：
  - `res/mipmap-mdpi/ic_launcher.png` 48px、`mipmap-hdpi` 72px、`mipmap-xhdpi` 96px、`mipmap-xxhdpi` 144px、`mipmap-xxxhdpi` 192px；
- 自适应图标（API 26+）：
  - `res/mipmap-anydpi-v26/ic_launcher.xml`（背景 `@color/ic_launcher_background`，前景 `@mipmap/ic_launcher_foreground`）；
  - `res/mipmap-xxxhdpi/ic_launcher_foreground.png` 432px（透明底，小芽置于 66/108 安全区内）；
  - `res/values/colors.xml` 定义 `ic_launcher_background=#FFFDF8`。
- `AndroidManifest.xml` 的 `<application>` 增加 `android:icon="@mipmap/ic_launcher"` 与 `android:roundIcon="@mipmap/ic_launcher"`。
- 版本升至 **A-r23 / versionCode 32**；产物 `V2/android/artifacts/xiaoan-v2-A-r23.apk`（90,735,804 字节，SHA256 `59c2dd4ac40cbfecc26d425d3f20dfd0471c244b55bba78c9de7584b7c90683f`）。

## 验证结果

- 单测随构建重跑通过；`aapt2 dump badging`：`package versionCode=32 versionName=A-r23`，`application-icon` 全部指向 `res/mipmap-anydpi-v26/ic_launcher.xml`，APK 内含各密度 `ic_launcher.png` 与 `ic_launcher_foreground.png`。
- 图标预览核对：绿色深浅两片叶子包裹黄色小芽、居中完整、无变形/裁切、暖白背景。
- K40：确认旧包不在（用户已手动卸载）→ 全新安装 A-r23（versionCode 32）成功；授予麦克风、通知权限；已开启无障碍“小安屏幕操作”并显示已绑定；启动后停在角色入口页。
- 桌面实拍核对：K40 桌面第二页第三行出现“小安 V2”图标，画面为绿色叶片包裹黄色小芽、白色圆角背景。

## 说明

- 此次为用户手动卸载后的全新安装（旧对话/记忆已随卸载清除）；首次问天气需说一次城市（如“青岛今天天气怎么样”）让长期记忆学到城市。
