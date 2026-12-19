# A-r8 未开放入口复测

独立 Android 15 API 35 x86_64 模拟器，1080×2340，默认字号；覆盖前无用户配置。正式 A-r8 / 17 安装后校验 base.apk SHA256 50992be577550c98ed81d60d11f16723adf075edcb4ec1fb43550f06e77e8d12。未覆盖演示模拟器。证据 V2/android/evidence/C/A-r8/isolated.png、access-count.md。
- Android UIAutomator 在原生子女页按无障碍描述定位两个入口，分别断言存在、含暂未开放、禁用、不可点击。两个节点均输出断言完成标志。只验读屏可获取的语义，未播放语音或验证实际朗读。
- 另在同一未连接页面，用本机 JDI 仅统计本应用方法进入次数，观察 10 秒，先后点委托和商品区各一次，前后核验仍为 ChildActivity。newCall=0 newWebSocket=0 childNetworkMethods=0 childUiTicks=19。监听覆盖 OkHttpClient.newCall/newWebSocket 及 Net.getInbox/followUp/executeJson。界面刷新计数为正，观察期间未发生上述请求。未记录请求参数、网络内容或凭据。仅适用于该页面与时段；非全设备抓包。调试转发已移除，临时模拟器已关闭。
- 登录、真实提醒及通知仍待验，G2 继续暂停。

UIAutomator 断言输出摘录

    Accessibility: 请小安帮忙 label=true unavailable=true enabled=false clickable=false
    Accessibility: 帮家人看商品 label=true unavailable=true enabled=false clickable=false
