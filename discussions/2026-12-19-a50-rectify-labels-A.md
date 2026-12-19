# A50 派次 2 整改：老人端“办事”服务名称不可见

- 时间：2026-12-19 13:19 +08:00；执行端：本机 DSH；模型：未核实（会话标识 `deepseek-v4.1-flash-1214`）
- 触发：QA 13:05 退回 01/A50/1，派次 2；A-r6 的办事页截图中只用图标与“暂未开放”，正常及 1.3x 字号均缺服务名称；要求修复布局，让三项名称与禁用标记同时可见、允许换行、避免裁切与过大留白，保留读屏/禁用行为；子女代码不动；按新版本统一出包并补哈希、两字号首屏/滚动截图、目视逐行核实。
- 结果：A-r7 修复并验证通过（29/29 + 10/10 + OCR 四截图）；子女 UI 交接不变；不自行宣布 A50 通过。

## 根因与修复

- 根因：`Ui.text` 默认 `layoutParams = MATCH_PARENT`。`buildDisabledServiceRow` 给名称显式设置了 `weight=1`（宽 0 权重 1），但“暂未开放”提示未显式改 LP，沿用 `MATCH_PARENT`，在横向行内占满宽度，把名称挤成 0 宽；hero 内提示同样被拉满整行。控件树仍有文字节点，所以早期“控件树命中”检查未发现视觉缺失。
- 修复（仅老人端 `ElderActivity.kt`，未改 `Ui.text` 全局默认，未动已交 C 的子女文件）：
  - 服务行“暂未开放”提示显式 `WRAP_CONTENT` + `marginStart=8dp` + 垂直居中；名称保持 `weight=1`、允许换行、不设 maxLines；行高 wrap；禁用语义/读屏/无监听不变。
  - hero 内提示显式 `WRAP_CONTENT` + 水平居中，不再占满整行。
- 版本：**A-r7**（versionCode 16，2,761,089 字节，SHA256 `1a254d75e5470efb26f94682e149bf55458090c5f81583db76b486d7d7ce3bca`）；A-r6 保留；仅 `ElderActivity.kt` + `build.gradle.kts` 变化；子女文件 mtime/内容未动（`ChildActivity.kt` 仍 12:47:36），13:02 交接继续有效。

## 验证（K40）

- 构建：`build-A-r7.log` BUILD SUCCESSFUL；JUnit **56/56**。
- `a50_active_check.py`（A-r7）：**29/29 PASS**（`evidence/a50-active-A-r7.log`）：
  - 原地升级保留 7 段历史、配置空、无服务；4 tab；办事页真实“麦克风未开启”；
  - 正常字号：顶部名称节点宽 **583px**，提示 **190px**（不重叠、不占满行，远小于屏宽）；顶部/底部视口四个未开放入口均 `enabled=false/clickable=false`；逐一点击仍无服务/弹窗/权限/页面/数据变化；记录/设置/返回复测通过。
- `a50_font_check.py`（1.3x）：**10/10 PASS**（`evidence/a50-font-A-r7.log`）：首屏三项名称均可见（539px vs 234px），滚动到底仍可见“最近办过的事”/无接入说明/四栏导航；恢复 1.0。
- 截图路数：`a50-elder-active-entry.png`（正常首屏）、`a50-elder-active-entry-bottom.png`（正常滚动到底；正常字号三项名称与说明已全部首屏可见，故与首屏一致）、`a50-elder-active-font-large-top.png`、`a50-elder-active-font-large-bottom.png`（1.3x 首屏/滚动）。A-r6 旧 `a50-elder-active-font-large.png` 仅历史保留。
- 目视旁证：本模型不支持图像输入，不能像人一样直接“看图”；使用 Windows.Media.Ocr 对四张实际截图像素 OCR（`evidence/a50-ocr-A-r7.log`），四张均读出“帮我选东西”“谁能帮我”“最近办过的事”和 4 个“暂未开放”；同时做控件几何宽度/相邻位置核对。A-r6 旧截图 OCR 曾证实只有“暂未开放”无名称，修复后 OCR 已见三名称。另以截图文件供人目检。
- 未验不变：采集态真机顶部停止/重试（无配置/未自动开始守护）；子女 UI 由 C50/C 在 Android 模拟器验证；真实提醒/同 ID/Web/锁屏无真实事件；A40 待补证、A20 G2 阻塞不重试。

## 交付/记录

- A-r7 APK/SHA；`evidence/a50-active-A-r7.log`、`a50-font-A-r7.log`、`a50-ocr-A-r7.log`、四张 A-r7 截图；`evidence/build-A-r7.log`、`junit-A-r7-TEST-*.xml`（56）。
- `01-A50.md` 派次 2、`A.md` 派次 2 回执、README/BUILD_INFO；工具 `a50_font_check.py`、`ocr_png.ps1`。
- 子女 UI 交接不变（A.md 13:02）；K40 保留老人角色/办事入口/配置空/无服务；不自行判通过。
