#!/usr/bin/env python3
"""A20/2 真人口述轮次只读监听：等待本机真实 B-r2 后端出现真实事件（不调用模型、不造事件、不写入配置）。

仅轮询 GET /api/v1/inbox（家庭只读 Token 运行时环境或演示占位）；出现活动提醒即打印脱敏 ID/类别/优先级并退出 0；
超时退出 1。不输出原文、摘要全文、凭据或设备标识。
"""
from __future__ import annotations

import json
import os
import sys
import time
import urllib.request

BASE = os.environ.get("A20_ROUND2_BASE", "http://127.0.0.1:8000")
FAMILY = os.environ.get("ANBAN_FAMILY_TOKEN", "family-demo-token")
TIMEOUT_S = int(os.environ.get("A20_ROUND2_WATCH_SECONDS", "1800"))


def inbox() -> list[dict]:
    req = urllib.request.Request(
        BASE.rstrip("/") + "/api/v1/inbox",
        headers={"Authorization": "Bearer " + FAMILY, "Accept": "application/json"},
    )
    with urllib.request.urlopen(req, timeout=5) as resp:
        body = json.loads(resp.read().decode("utf-8", "replace") or "{}")
        return body.get("items", []) if isinstance(body, dict) else []


def main() -> int:
    deadline = time.time() + TIMEOUT_S
    while time.time() < deadline:
        try:
            items = inbox()
            if items:
                print("ROUND2_EVENT observed", "items=" + str(len(items)), flush=True)
                for it in items:
                    print("ITEM id={} category={} priority={} status={}".format(
                        it.get("id"), it.get("category"), it.get("priority"), it.get("status")), flush=True)
                return 0
        except Exception:
            pass
        time.sleep(3.0)
    print("ROUND2_WATCH_TIMEOUT no_event", flush=True)
    return 1


if __name__ == "__main__":
    raise SystemExit(main())
