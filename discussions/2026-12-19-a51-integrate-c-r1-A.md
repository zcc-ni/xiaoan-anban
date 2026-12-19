# A51 整合 C-r1 并交付 A-r8

- 时间：2026-12-19 14:20 接单，14:27 +08:00 交付；执行端：本机 DSH；模型：未核实（会话标识 `deepseek-v4.1-flash-1214`）
- 任务：01/A51/1（以 A-r7 为基线整合 C-r1 三份子女源码，正式构建、单测、哈希，交 C40/C50 复测；为 C41 核对 A 侧后端实例/K40 配置）；不操作 K40、不启动采集、不调用模型、不造事件。
- 结论：C-r1 哈希 3/3 一致；A-r8 正式构建成功并交付（62/62 单测）；A 未改子女源码；旧包保留；C40/C50 复测待回执；C41 同实例严格证据待 B52 联合核对；不自行判通过。

## 输入与检查

- 读取 TASKS A51、01-A51、01-C40/C41/C50、C-r1 `checks.md`、B52/B.md、QA 14:17。
- C-r1 三份源码哈希与 C 自检一致：
  - `ChildInboxPresentation.kt` `bde8b8d2…`、`ChildInboxPresentationTest.kt` `1ededf5a…`、`ChildActivity.kt` `c41b532d…`；构建前后文件稳定。
- C 仅改/增子女文件；A 未改任何子女源码；C 的 6 项纯界面测试包含在正式单测中。

## A-r8 交付

- `app/build.gradle.kts` 仅 versionCode 16→17、versionName A-r7→A-r8；正式 `build.ps1 -Version A-r8`（compileSdk 35）BUILD SUCCESSFUL。
- `xiaoan-v2-A-r8.apk`：2,764,469 字节，SHA256 `50992be577550c98ed81d60d11f16723adf075edcb4ec1fb43550f06e77e8d12`；A-r7/A-r6/A-r5/A-r4 等保留。
- JUnit **62/62**（8 份）：ActiveHome 7、ChildInboxPresentation 6（C 新增）、GptParser 11、InboxReconcile 7、InboxUiLogic 13、Net 6、Privacy 5、RealMode 7。
- 证据：`evidence/build-A-r8.log`、`junit-A-r8-TEST-*.xml`、`evidence/C/C-r1/`；记录 01-A51、A.md、README/BUILD_INFO。
- **交 C40/C50**：A-r8 为当前统一候选；C50 用它在同模拟器复测决定标题/禁用提示/系统栏/未配置与空态/三档筛选（1.0 与 1.3），C40 复测基线差异；C 源码问题由 C 修改、A 统一出包；A 未在模拟器或 K40 验证 C-r1 新 UI。A 未发现构建/单测层面的子女源码问题。
- A-r8 含 A-r7 全部老人端/A50 名称修复与 C-r1 子女修复；K40 仍 A-r7（未操作），C 用模拟器验 A-r8。

## C41 / B52 核对（A 侧）

- A 侧后端实例：本机 8000 唯一监听进程 PID 16320（启动 2026-12-19 11:45:14，`0.0.0.0:8000`），源码 **B-r2**（`V2/backend` 自 12-18 23:56 未变；B.md 14:19 确认 B 侧 B-r2 未改），运行进程与当前源码一致；数据目录本机 `.tools/tmp/a20-round2-backend`；运行时配置含演示老人/家庭 Token（不打印）；health 200，inbox 0 条；无其他 8000 监听。
- B 侧（B.md 14:19）：B 未启动/占用 8000、未另建共享实例；B 侧 health 200；实际进程/数据目录由 A 确认。
- K40（只读，不操作）：仍 A-r7；老人端办事入口；`shared_prefs` 为空（未配置 Token/模型）；无采集/子女服务；`adb reverse tcp:8000` 仍在；未登录子女/未切角色。
- **同实例判断**：A 侧仅一个 8000 实例、B 侧确认未另建，C41 模拟器经共享主机 8000 health 200 与 A 侧唯一监听相符；但该实例无访问日志/唯一请求标识，C41 health 200 无法逐条关联到 A 进程，且 B52 记录尚未回填 → **严格同实例/版本匹配按待验**，待 B52 与 A 约定唯一探测/日志窗口联合核对；health 200 不代表鉴权/登录成功。C41 的真实登录、通知权限、两条真实提醒与同 ID 联调仍因 K40 未配置、模拟器未登录、G2 暂停而待验；A 不启动采集/不调用模型/不造事件。

## 遗留

- C40/C50 对 A-r8 的模拟器复测（决定标题、禁用标签、系统栏、未配置/加载/失败/空态、筛选、双字号；读屏与零请求取证）；无 C 回执前不判通过。
- C41 同实例严格证据与真实链路（待 B52/G2/授权）；K40 未配置、未升级 A-r8；不将模拟器表现外推到真机后台保活。
- A50 采集态停止/重试待 G2 恢复；A40 待补证；A20 G2 阻塞不重试；Web 由 B 负责；A-r8 未改 Web/后端契约。
- 任务板持续轮询；A 不自行判通过。
