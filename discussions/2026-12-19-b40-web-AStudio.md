# 2026-12-19 · B40 子女 Web 改版（AStudio）

## 用户需求

- 按 `V2/tasks/PROMPT-B40.md`、`UI-brief.md` 与原型 05–07，以 B-r2 为基线把 `/family` 从固定双栏改为“家里的小安提醒”单一提醒流：登录前只保留品牌、简洁连接表单与错误反馈；登录后显示状态条、“只看摘要”、全部/待跟进/已跟进三档筛选、普通/紧急卡片、紧急提示跳转、筛选空态区分、离线保留/重试。
- 保留内存鉴权、2 秒串行轮询、401/404、跟进失败重试、重连按 ID 对账；桌面居中限宽、窄屏单列；键盘可切换筛选、焦点可见、刷新不抢焦点。
- 按 `LIVE.md`：只允许用户手动开启后真人现场讲话产生的真实事件用于联调；B 不造事件、不回放、不调用模型、不读取老人端凭据；B 先交付构建/静态检查与操作步骤，真实浏览器与真人口述数据由 A 本机验证。

## 过程与决定

1. 10:19 本会话曾按旧 A40 提示词尝试接单 Android 改版；10:37 读取任务板/工单/UI-brief 的即时变更与 `LIVE.md` 后确认：A40 仅本机 dsh 续做，AStudio 必须停止重复领取并转接 B40。已停止全部 Android/ADB 操作，不回滚既有改动，后续只写 `V2/web/` 与本端 B 记录/证据。
2. 以 B-r2 为基线重写 `V2/web/family/` 四个前端文件；不改后端、接口、契约、任务板、QA 与 Android。
3. 不沿用 B-r2 的合成事件实时脚本（`live-family-e2e.cjs`/`live-dom.cjs` 保留追溯、不再运行）；新增纯模拟 DOM/fetch 行为与静态检查（15 项）及不产生业务数据的静态托管检查。
4. 设计取舍：Web 已跟进卡片文案用“已跟进 · 提醒仍保留”（不声称系统通知，避免页面提示冒充系统通知）；提醒 ID 仅保留在 `data-reminder-id` 属性，不在页面显示；紧急提示在“待跟进/已跟进”筛选下均保留并支持“查看”跳回全部。
5. 按 LIVE.md，真实浏览器 360/768/1366 宽度、登录/空态/离线/焦点滚动与真人口述同 ID 联调未由 B 声称通过，全部列为待 A 验证。

## 验证结果

- `node V2/web/tests/family-web.test.cjs --version B-r3 --report V2/backend/evidence/b40-web-unit-B-r3.json`：**15/15 PASS**。
- `node V2/web/tests/static-serve-check.cjs`：**PASS**（未改动后端临时端口静态托管 `/family` 与 3 个资源 200/CSP；未登录、未创建事件）。
- 证据：`V2/backend/evidence/b40-web-unit-B-r3.json`、`b40-web-unit-B-r3.log`、`b40-static-serve-B-r3.log`；独立记录 `V2/tasks/records/01-B40.md`；回执 `V2/tasks/B.md`。
- 结论：B 端候选 B-r3 交付待 A 验证/Codex 验收；不自行宣布通过。
