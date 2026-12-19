# 安伴 · V1 归档与联调测试讨论（2026-12-18）

## 用户需求

- 阅读 `C:\Users\13127\Documents\deepseek-harness\default-workspace\HANDOFF.md`。
- 将当前文件夹内的旧文档归档。
- 当前项目各部分已完成：把项目拉取到当前文件夹内新建的文件夹，作为 V1 版本。
- 针对 V1 做联调测试，且联调测试要做前端展示。
- 不对新规划（语音/GPT-6.3/Android 路线）做任何变更；本窗口仅用于 V1 版本。

## 回复摘要与执行决定

- 旧文档归档到 `D:\old_omi\archive\v0.2-old-docs\`：旧 README、PRD、docs/competitor-analysis.md、discussions/、2026-12-18-discussion.md。旧代码与 AGENTS.md 保留在原处。
- 从 HANDOFF 工作区的 `.tools\repo-sync`（已无冲突合并四分支的 `integration` 6f6df33）克隆到 `D:\old_omi\V1`，本地分支改名 `v1`；同时把 `main`、`feat/core`、`feat/extract`、`feat/elder`、`feat/family` 建立为本地分支，远端地址指向 GitHub 仓库但未 fetch/未 push；不改原 `team-project`。
- 联调包含：A/B 单元测试、D 的 T01–T08 端到端（fixture 与 deepseek 假上游协议）、C/D 真实 Chrome headless 前端展示与截图。
- 联调发现真实浏览器阻断问题并已在 V1 本地提交 `2236549` 修复：静态 `.js` MIME 类型、令牌表单防原生 GET 回退、子女端 favicon 404；未推送、未改动其他分支或新规划。

## 验证结果

- A `tests/core/test_backend.py -v`：14/14 通过。
- B `tests/extract/test_extract.py -v`：16/16 通过。
- D `tests/e2e/smoke.py`（fixture，含 jsdom UI）：8/8 通过。
- D `tests/e2e/smoke.py --mode deepseek` + 本地假上游：8/8 通过（协议链路，非真实模型）。
- 真实 Chrome 159 headless 前端验证：13/13 通过，13 张截图在 `D:\old_omi\reports\v1-frontend\screenshots\`。
- 详细报告：`D:\old_omi\reports\V1-联调测试报告.md`。

## 在线服务与实时复测

- V1 服务常驻启动在 `http://127.0.0.1:8899`（fixture 模式，演示数据库 `V1\data\demo.db`）。
- 老人端 `http://127.0.0.1:8899/elder/`（`<redacted-token>`）；子女端 `http://127.0.0.1:8899/family/`（`<redacted-token>`）。
- 在常驻服务上再次用真实 Chrome 完成双端互联测试：13/13 通过，证据在 `D:\old_omi\reports\v1-live-test\`（13 张截图 + 结果 JSON）。

## 遗留 / 未验证

- 真实 DeepSeek 密钥与模型调用未验证（无官方 key）；`deepseek` 仅假上游协议链路。
- 语音/Android 新规划未触碰；V1 为 Web 静默服务合并版。
- 截图已通过真实渲染与 DOM 断言生成，但本模型无图片输入能力，未做像素级目视审阅。
