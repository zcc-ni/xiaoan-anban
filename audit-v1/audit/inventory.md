# V1 项目画像

- 根目录：`D:\old_omi\V1`
- 生成时间：2026-12-18 22:21
- 规模：22 个代码文件 / 5292 有效行

## 技术栈

| 项 | 值 |
| --- | --- |
| 框架/库 | 未识别 |
| 数据库 | SQLite |
| 中间件 | 未识别 |
| npm 依赖 | 3 个 |
| Maven 依赖 | 0 个 |
| Python 依赖 | 36 个 |
| Rust 依赖 | 0 个 |

## 语言分布

| 语言 | 文件 | 有效行 |
| --- | ---: | ---: |
| py | 19 | 3018 |
| js | 3 | 2274 |

## 目录分布（有效行 Top）

| 目录 | 有效行 |
| --- | ---: |
| `tests` | 2717 |
| `web` | 1574 |
| `server` | 1001 |

## 最大文件

| 文件 | 有效行 |
| --- | ---: |
| `web/elder/app.js` | 1080 |
| `tests/e2e/smoke.py` | 876 |
| `tests/e2e/ui_smoke.cjs` | 700 |
| `tests/core/test_backend.py` | 575 |
| `web/family/family.js` | 494 |
| `tests/extract/test_extract.py` | 268 |
| `server/extract/__init__.py` | 267 |
| `server/core/service.py` | 259 |
| `tests/extract/fake_deepseek.py` | 196 |
| `server/core/db.py` | 113 |

## 入口

- 未识别到标准入口，按 `package.json` / `pom.xml` / 启动脚本定位

## Python 结构指标

- 解析文件 19 个，函数 175 个，类 19 个
- 超过 80 行的函数：2 个（最多列 20）
- 参数超过 5 个的函数：3 个
- 嵌套超过 4 层的函数：0 个
- 裸 except：0 处

## 规则集

- 生效 65 条（内置 165），新增 0，覆盖 0，禁用 100
- 指纹 `fdfacf21`：与历史报告对比结论前，先确认指纹一致
- 来源：`D:\old_omi\audit-v1\engineering.json`

## 初筛命中

- 共 31 条候选：P2 14、P3 17
- 候选不等于结论，必须逐条回原文件复核（见 SKILL.md 第 3 步）

## 配置与脚本

- 配置文件 3 个，脚本 0 个，测试 10 个

## 资料盘点（项目目录内）

文档 9 份，截图 0 张。

| 类别 | 份数 | 代表文件 |
| --- | ---: | --- |
| 需求 | 1 | `requirements.txt` |
| 接口 | 1 | `docs/API.md` |
| 手册 | 4 | `README.md`、`server/extract/README.md`、`tests/extract/README.md` |
| 其他 | 3 | `DEMO.md`、`docs/A_BACKEND.md`、`docs/TASKS.md` |

**缺资料**：部署（审计时只能靠代码反推口径，结论置信度下降）

## 未纳入扫描

- 目录：.cache、.git、.idea、.mypy_cache、.next、.nuxt、.pytest_cache、.ruff_cache、.svn、.venv、.vscode、__pycache__、audit、build、coverage、dist、docs、env、htmlcov、libs、logs、models、node_modules、out、site-packages、target、vendor、venv
- 单文件超过 2048 KB 的跳过
