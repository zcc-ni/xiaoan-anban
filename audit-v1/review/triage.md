# 复核工作单：V1

- 生成时间：2026-12-18 22:21
- 候选：31 条 / 9 个文件　级别：P0 0　P1 0　P2 14　P3 17
- 置信度：高 0　中 31　低 0

**用法**：逐条判「真不真、严重不严重、影响面多大」，结论写回 `issues.json`。置信度低的先看，同规则同文件按一条处理。

## 复核顺序

| 序 | 文件 | P0 | P1 | P2 | 候选 |
| ---: | --- | ---: | ---: | ---: | ---: |
| 1 | `tests/extract/fake_deepseek.py` | 0 | 0 | 2 | 8 |
| 2 | `tests/e2e/smoke.py` | 0 | 0 | 2 | 7 |
| 3 | `tests/core/test_backend.py` | 0 | 0 | 2 | 6 |
| 4 | `tests/extract/test_extract.py` | 0 | 0 | 1 | 2 |
| 5 | `server/core/config.py` | 0 | 0 | 1 | 1 |
| 6 | `server/core/db.py` | 0 | 0 | 1 | 1 |
| 7 | `tests/extract/real_smoke.py` | 0 | 0 | 0 | 4 |
| 8 | `server/core/reset_demo.py` | 0 | 0 | 0 | 1 |
| 9 | `tests/e2e/test_server.py` | 0 | 0 | 0 | 1 |

## 跨文件重复模式

同一规则在多个文件出现，通常是同一类治理项，报告里合并成一条即可。

| 规则 | 级别 | 文件数 | 命中 | 说明 |
| --- | --- | ---: | ---: | --- |
| PY-PASSEXCEPT | P2 | 5 | 9 | 异常被静默丢弃 |
| PY-PRINT | P3 | 4 | 10 | print 输出 |
| PY-SYSPATH | P3 | 4 | 5 | 手工改 sys.path |
| PY-TASK | P2 | 3 | 3 | 未持有引用的 task |

## 1. `tests/extract/fake_deepseek.py`

P0 0　P1 0　P2 2　候选 8

| 判 | 级别 | 规则 | 行 | 置信度 | 命中说明 |
| --- | --- | --- | --- | --- | --- |
| [ ] | P2 | PY-PASSEXCEPT | 79 | medium | 异常被静默丢弃 |
| [ ] | P2 | PY-SLEEP | 109、225（2 处） | medium | 同步 sleep |
| [ ] | P3 | PY-THREAD | 167、171（2 处） | medium | 线程与锁 |
| [ ] | P3 | PY-PRINT | 220、222（3 处） | medium | print 输出 |

## 2. `tests/e2e/smoke.py`

P0 0　P1 0　P2 2　候选 7

| 判 | 级别 | 规则 | 行 | 置信度 | 命中说明 |
| --- | --- | --- | --- | --- | --- |
| [ ] | P2 | PY-PASSEXCEPT | 176、281（3 处） | medium | 异常被静默丢弃 |
| [ ] | P2 | PY-TASK | 626 | medium | 未持有引用的 task |
| [ ] | P3 | PY-PRINT | 41、892（3 处） | medium | print 输出 |

## 3. `tests/core/test_backend.py`

P0 0　P1 0　P2 2　候选 6

| 判 | 级别 | 规则 | 行 | 置信度 | 命中说明 |
| --- | --- | --- | --- | --- | --- |
| [ ] | P2 | PY-PASSEXCEPT | 31、737（3 处） | medium | 异常被静默丢弃 |
| [ ] | P2 | PY-TASK | 426 | medium | 未持有引用的 task |
| [ ] | P3 | PY-SYSPATH | 24、710（2 处） | medium | 手工改 sys.path |

## 4. `tests/extract/test_extract.py`

P0 0　P1 0　P2 1　候选 2

| 判 | 级别 | 规则 | 行 | 置信度 | 命中说明 |
| --- | --- | --- | --- | --- | --- |
| [ ] | P2 | PY-TASK | 135 | medium | 未持有引用的 task |
| [ ] | P3 | PY-SYSPATH | 26 | medium | 手工改 sys.path |

## 5. `server/core/config.py`

P0 0　P1 0　P2 1　候选 1

| 判 | 级别 | 规则 | 行 | 置信度 | 命中说明 |
| --- | --- | --- | --- | --- | --- |
| [ ] | P2 | PY-PASSEXCEPT | 13 | medium | 异常被静默丢弃 |

## 6. `server/core/db.py`

P0 0　P1 0　P2 1　候选 1

| 判 | 级别 | 规则 | 行 | 置信度 | 命中说明 |
| --- | --- | --- | --- | --- | --- |
| [ ] | P2 | PY-PASSEXCEPT | 102 | medium | 异常被静默丢弃 |

## 7. `tests/extract/real_smoke.py`

P0 0　P1 0　P2 0　候选 4

| 判 | 级别 | 规则 | 行 | 置信度 | 命中说明 |
| --- | --- | --- | --- | --- | --- |
| [ ] | P3 | PY-SYSPATH | 30 | medium | 手工改 sys.path |
| [ ] | P3 | PY-PRINT | 45、54（3 处） | medium | print 输出 |

## 8. `server/core/reset_demo.py`

P0 0　P1 0　P2 0　候选 1

| 判 | 级别 | 规则 | 行 | 置信度 | 命中说明 |
| --- | --- | --- | --- | --- | --- |
| [ ] | P3 | PY-PRINT | 14 | medium | print 输出 |

## 9. `tests/e2e/test_server.py`

P0 0　P1 0　P2 0　候选 1

| 判 | 级别 | 规则 | 行 | 置信度 | 命中说明 |
| --- | --- | --- | --- | --- | --- |
| [ ] | P3 | PY-SYSPATH | 17 | medium | 手工改 sys.path |
