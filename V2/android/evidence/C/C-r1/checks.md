# C-r1 源码自检

基于 A-r7，未出 APK。Android Studio 内置 Kotlin 编译器，JBR，JVM 17，Android SDK 36 的 android.jar，AndroidX Core 1.13.1、OkHttp 4.12.0、Okio 3.6.0。编译本机临时副本的全部生产 Kotlin 与本次新增测试，退出码 0。公共 Ui.kt 的系统栏 API 有弃用警告。项目正式 compileSdk 35 由 A 构建核对。
JUnitCore com.xiaoan.v2.ChildInboxPresentationTest（JUnit 4.13.2），OK (6 tests)。仅测纯界面状态与排版选择，无业务数据、网络、APK 构建或模拟响应。未运行旧场景回归。

- android/app/src/main/java/com/xiaoan/v2/ChildInboxPresentation.kt SHA256 bde8b8d2108b8e84ab79f96dfb733db5d5076e4c89e189d005cf3d10bb09b9a4
- android/app/src/test/java/com/xiaoan/v2/ChildInboxPresentationTest.kt SHA256 1ededf5a431c3004dde2c0c12e65c4398fb101471bad573890be765100d9e06b
- android/app/src/main/java/com/xiaoan/v2/ChildActivity.kt SHA256 c41b532d1ce65a2aec15a89617dcbc995d0cc63f333441694941ce0c97a66b7c
