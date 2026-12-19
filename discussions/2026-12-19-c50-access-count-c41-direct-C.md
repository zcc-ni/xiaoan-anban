# 开发 C 同派次补证

依任务板要求，原模拟器单次直连 A 主机健康检查于 16:46:48 +08:00 返回 200，已回执待 A 后置核对及 B/QA 确认版本。隔离环境验证归档 APP，不覆盖演示。

独立 Android 15 API 35 x86_64 模拟器，1080×2340，默认字号；覆盖前无用户配置。正式 A-r8 / 17 安装后校验 base.apk SHA256 50992be577550c98ed81d60d11f16723adf075edcb4ec1fb43550f06e77e8d12。未覆盖演示模拟器。证据 V2/android/evidence/C/A-r8/isolated.png、access-count.md。
- Android UIAutomator 在原生子女页按无障碍描述定位两个入口，分别断言存在、含暂未开放、禁用、不可点击。两个节点均输出断言完成标志。只验读屏可获取的语义，未播放语音或验证实际朗读。
- 另在同一未连接页面，用本机 JDI 仅统计本应用方法进入次数，观察 10 秒，先后点委托和商品区各一次，前后核验仍为 ChildActivity。newCall=0 newWebSocket=0 childNetworkMethods=0 childUiTicks=19。监听覆盖 OkHttpClient.newCall/newWebSocket 及 Net.getInbox/followUp/executeJson。界面刷新计数为正，观察期间未发生上述请求。未记录请求参数、网络内容或凭据。仅适用于该页面与时段；非全设备抓包。调试转发已移除，临时模拟器已关闭。
- 登录、真实提醒及通知仍待验，G2 继续暂停。