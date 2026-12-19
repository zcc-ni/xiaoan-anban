#!/usr/bin/env python3
"""A 端后台任务板轮询：60 秒一次，发现新派发 / 退回整改 / 待补证时输出并退出，交给会话处理。

只读 V2/TASKS.md、V2/tasks/records/、V2/tasks/QA.md；空闲时不写任何文件。
用法：python V2/android/tools/watch_tasks.py --interval 60 --max-minutes 420
退出码：0 = 有触发；2 = 达到最长监听时间；其他 = 读取错误。
"""
from __future__ import annotations

import argparse
import json
import re
import sys
import time
from datetime import datetime
from pathlib import Path

HERE = Path(__file__).resolve().parent
V2 = HERE.parents[1]  # .../V2/android/tools -> .../V2
TASKS_FILE = V2 / "TASKS.md"
QA_FILE = V2 / "tasks" / "QA.md"
RECORDS_DIR = V2 / "tasks" / "records"

A_ROW_RE = re.compile(r"^\|\s*(A\d+)\s*\|")
A_RECORD_RE = re.compile(r"^\d+-A\d+\.md$")
BASELINE_ACTION_RE = re.compile(r"退回整改|待补证|补证|整改|阻塞|重新派|派次\s*[2-9]")
DISPATCH_RE = re.compile(r"^(已派发|退回整改)")
QA_ACTION_RE = re.compile(r"(A00|A10|A20|A30|A40|A50).*(退回|待补|补证|整改|阻塞)|(退回|待补|补证|整改|阻塞).*(A00|A10|A20|A30|A40|A50)")


def now() -> str:
    return datetime.now().astimezone().strftime("%Y-%m-%d %H:%M:%S %z")


def read_a_rows() -> dict[str, str]:
    rows: dict[str, str] = {}
    if not TASKS_FILE.exists():
        return rows
    for line in TASKS_FILE.read_text(encoding="utf-8").splitlines():
        m = A_ROW_RE.match(line)
        if not m:
            continue
        cells = [c.strip() for c in line.split("|")]
        if len(cells) >= 8:
            rows[m.group(1)] = cells[6]
    return rows


def read_a_records() -> set[str]:
    if not RECORDS_DIR.exists():
        return set()
    return {p.name for p in RECORDS_DIR.iterdir() if p.is_file() and A_RECORD_RE.match(p.name)}


def read_qa_lines() -> set[str]:
    if not QA_FILE.exists():
        return set()
    return {line.strip() for line in QA_FILE.read_text(encoding="utf-8").splitlines() if line.strip()}


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--interval", type=int, default=60)
    parser.add_argument("--max-minutes", type=int, default=420)
    args = parser.parse_args()
    interval = max(10, args.interval)
    try:
        sys.stdout.reconfigure(encoding="utf-8", errors="replace")
    except Exception:
        pass

    base_rows = read_a_rows()
    base_records = read_a_records()
    base_qa = read_qa_lines()
    started = time.time()
    deadline = started + max(1, args.max_minutes) * 60
    print(f"WATCH_START {now()} interval={interval}s maxMinutes={args.max_minutes} "
          f"baselineA={json.dumps(base_rows, ensure_ascii=False)} "
          f"baselineRecords={sorted(base_records)}", flush=True)

    while time.time() < deadline:
        time.sleep(interval)
        try:
            cur_rows = read_a_rows()
            cur_records = read_a_records()
            cur_qa = read_qa_lines()
        except Exception as exc:  # transient file lock / partial read: keep watching
            print(f"WATCH_READ_RETRY {now()} error={type(exc).__name__}: {exc}", flush=True)
            continue

        reasons: list[str] = []
        for name in sorted(cur_records - base_records):
            reasons.append(f"new_a_record={name}")
        for tid, status in cur_rows.items():
            if tid in base_rows:
                old = base_rows[tid]
                if status != old and BASELINE_ACTION_RE.search(status):
                    reasons.append(f"a_task_action={tid}: {old} -> {status}")
            elif DISPATCH_RE.match(status):
                reasons.append(f"new_dispatch={tid}: {status}")
        new_qa = sorted(line for line in (cur_qa - base_qa) if QA_ACTION_RE.search(line))
        for line in new_qa[:3]:
            reasons.append("qa_action=" + line[:160])

        if reasons:
            print(f"WATCH_TRIGGER {now()} reasons={json.dumps(reasons, ensure_ascii=False)}", flush=True)
            print("WATCH_A_ROWS " + json.dumps(cur_rows, ensure_ascii=False), flush=True)
            print("WATCH_A_RECORDS " + json.dumps(sorted(cur_records), ensure_ascii=False), flush=True)
            return 0

    print(f"WATCH_TIMEOUT {now()} no A dispatch/rectification detected", flush=True)
    return 2


if __name__ == "__main__":
    raise SystemExit(main())
