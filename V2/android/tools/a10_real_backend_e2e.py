#!/usr/bin/env python3
"""A10 真实后端 + 真实 Chrome 网页 + 真机 APK 的同 ID 联调。

- 后端：V2/backend/server.py（B 端代码，按 README 方式直接启动；本机临时数据目录）
- 网页：真实 Chrome headless 通过 CDP 打开 /family，真实输入 Token 连接、真实 2 秒轮询
- 手机：本机唯一 ADB 设备，已安装 artifacts/xiaoan-v2-A-r1.apk（先跑 device_a10_test.py）
- 只使用固定合成样例与演示 Token；不打印 Token、设备序列号或真实语音/原文。
"""
from __future__ import annotations

import json
import os
import shutil
import socket
import subprocess
import sys
import tempfile
import time
import urllib.error
import urllib.request
import uuid
from datetime import datetime, timezone
from pathlib import Path

HERE = Path(__file__).resolve().parent
ANDROID = HERE.parent
V2 = ANDROID.parent
WORKSPACE = V2.parent
sys.path.insert(0, str(HERE))
from device_a10_test import (  # noqa: E402
    Device, ELDER_SAMPLE_ALERT, ELDER_SAMPLE_LAMP, PKG, SUMMARY_LAMP, SUMMARY_URGENT,
    free_port,
)

BACKEND_SERVER = V2 / "backend" / "server.py"
WEB_HELPER = HERE / "web_cdp.cjs"
NODE = Path(os.environ.get("XIAOAN_NODE") or
            (Path.home() / ".dsh" / "dsh-runtimes" / "dsh-primary-runtime" / "dependencies" / "node" / "bin" / "node.exe"))
CHROME = Path(os.environ.get("XIAOAN_CHROME") or r"C:\Program Files (x86)\Google\Chrome\Application\chrome.exe")
ELDER_TOKEN = "elder-demo-token"   # demo placeholder, runtime env for B backend only
FAMILY_TOKEN = "family-demo-token"  # demo placeholder, runtime env / browser input only
WEB_SHOT = ANDROID / "evidence" / "web-family-A-r1.png"


def main() -> int:
    results: list[tuple[bool, str, str]] = []

    def check(name: str, ok: bool, detail: str = "") -> None:
        results.append((ok, name, detail))
        print(f"{'PASS' if ok else 'FAIL'} | {name}" + (f" | {detail}" if detail else ""), flush=True)

    if not NODE.exists():
        print(f"FAIL | node missing: {NODE}")
        return 2
    if not CHROME.exists():
        print(f"FAIL | chrome missing: {CHROME}")
        return 2
    if not BACKEND_SERVER.exists():
        print(f"FAIL | B backend missing: {BACKEND_SERVER}")
        return 2

    dev = Device()
    print(f"INFO | device model={dev.model} android={dev.android} screen={dev.width}x{dev.height}", flush=True)

    try:
        pm_path = dev.shell("pm", "path", PKG).strip()
    except Exception:
        pm_path = ""
    if "package:" not in pm_path:
        print("FAIL | A-r1 APK not installed; run tools/device_a10_test.py first")
        return 2

    backend_port = free_port(18100)
    debug_port = free_port(18200)
    data_dir = tempfile.mkdtemp(prefix="a10-real-backend-")
    chrome_dir = tempfile.mkdtemp(prefix="a10-chrome-")
    app_url = f"http://127.0.0.1:{backend_port}/family"
    backend = None
    chrome = None
    web_ok = 0

    def http_json(method: str, path: str, token: str | None = None, payload: dict | None = None):
        data = None
        headers = {"Accept": "application/json"}
        if payload is not None:
            data = json.dumps(payload).encode("utf-8")
            headers["Content-Type"] = "application/json"
        if token:
            headers["Authorization"] = "Bearer " + token
        req = urllib.request.Request(f"http://127.0.0.1:{backend_port}{path}", data=data, headers=headers, method=method)
        try:
            with urllib.request.urlopen(req, timeout=5) as resp:
                return resp.status, json.loads(resp.read().decode("utf-8", "replace") or "{}")
        except urllib.error.HTTPError as exc:
            return exc.code, exc.read().decode("utf-8", "replace")

    def backend_items() -> list[dict]:
        status, body = http_json("GET", "/api/v1/inbox", FAMILY_TOKEN)
        if status != 200 or not isinstance(body, dict):
            return []
        return body.get("items", [])

    def web(action: str, rid: str = "", timeout: int = 10000) -> dict:
        env = os.environ.copy()
        env["XIAOAN_FAMILY_TOKEN"] = FAMILY_TOKEN
        args = [
            str(NODE), str(WEB_HELPER), "--debug-port", str(debug_port), "--app-url", app_url,
            "--action", action, "--timeout", str(timeout),
        ]
        if rid:
            args += ["--id", rid]
        if action == "screenshot":
            args += ["--out", str(WEB_SHOT)]
        try:
            proc = subprocess.run(args, capture_output=True, text=True, encoding="utf-8", errors="replace",
                                  timeout=timeout / 1000 + 25, env=env)
        except Exception as exc:
            return {"ok": False, "error": f"node call failed: {exc}"}
        out = (proc.stdout or "").strip().splitlines()
        if not out:
            return {"ok": False, "error": "node produced no output: " + (proc.stderr or "")[:200]}
        try:
            result = json.loads(out[-1])
        except Exception:
            return {"ok": False, "error": "bad node output: " + out[-1][:200]}
        if not result.get("ok") and proc.stderr:
            result.setdefault("stderr", (proc.stderr or "")[:200])
        return result

    def wait_until(predicate, timeout: float = 8.0) -> bool:
        deadline = time.time() + timeout
        while time.time() < deadline:
            if predicate():
                return True
            time.sleep(0.25)
        return False

    def tap_button(label: str, max_scrolls: int = 6) -> bool:
        """Tap a real Button (not a TextView status) by label, scrolling if needed."""
        for attempt in range(max_scrolls + 1):
            for text, bounds, cls in dev.dump():
                if text == label and "Button" in cls:
                    import re
                    m = re.match(r"\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]", bounds)
                    if m:
                        x1, y1, x2, y2 = (int(v) for v in m.groups())
                        dev._run(["shell", "input", "tap", str((x1 + x2) // 2), str((y1 + y2) // 2)], timeout=20)
                        time.sleep(0.8)
                        return True
            if attempt < max_scrolls:
                dev.scroll_down()
        return False

    def phone_enter_role(label: str) -> None:
        dev.scroll_top()
        dev.tap_text(label, exact=True)

    backend_env = os.environ.copy()
    backend_env["ANBAN_ELDER_TOKEN"] = ELDER_TOKEN
    backend_env["ANBAN_FAMILY_TOKEN"] = FAMILY_TOKEN
    backend_args = [
        sys.executable, str(BACKEND_SERVER), "--host", "127.0.0.1", "--port", str(backend_port),
        "--data-dir", data_dir, "--quiet",
    ]

    def start_backend():
        return subprocess.Popen(
            backend_args, cwd=str(WORKSPACE), env=backend_env,
            stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL,
        )

    def stop_backend(proc) -> None:
        if proc is None:
            return
        try:
            proc.terminate()
            proc.wait(timeout=5)
        except Exception:
            try:
                subprocess.run(["taskkill", "/F", "/T", "/PID", str(proc.pid)], capture_output=True, timeout=10)
            except Exception:
                pass

    def wait_health(timeout: float = 10.0) -> bool:
        deadline = time.time() + timeout
        while time.time() < deadline:
            try:
                st, body = http_json("GET", "/api/v1/health")
                if st == 200 and body == {"ok": True}:
                    return True
            except Exception:
                pass
            time.sleep(0.2)
        return False

    def ids_of(state: dict) -> tuple[list[str], list[str]]:
        return (
            sorted(c.get("id", "") for c in state.get("pending", [])),
            sorted(c.get("id", "") for c in state.get("followed", [])),
        )

    def measure_display_latency(index: int) -> tuple[bool, int, str]:
        """Direct synthetic POST; real Chrome page polls every 2s; measure POST-complete -> card visible."""
        marker = f"A10-VIS-{index:02d}"
        env = os.environ.copy()
        env["XIAOAN_FAMILY_TOKEN"] = FAMILY_TOKEN
        args = [
            str(NODE), str(WEB_HELPER), "--debug-port", str(debug_port), "--app-url", app_url,
            "--action", "watch-summary", "--timeout", "8000", "--summary", marker,
        ]
        watcher = subprocess.Popen(args, stdout=subprocess.PIPE, stderr=subprocess.PIPE,
                                   text=True, encoding="utf-8", errors="replace", env=env)
        time.sleep(0.6)  # let the watcher attach before the synthetic write
        event_id = str(uuid.uuid4())
        payload = {
            "eventId": event_id,
            "sessionId": "a10-web-latency",
            "version": 1,
            "source": "android_mic",
            "segment": {
                "startedAt": datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
                "startMs": 0,
                "endMs": 1200,
            },
            "needReminder": True,
            "topic": "REPAIR",
            "intent": "OPEN",
            "priority": "NORMAL",
            "summary": marker,
        }
        status, body = http_json("POST", "/api/v1/voice/reports", ELDER_TOKEN, payload)
        t_write = int(time.time() * 1000)
        try:
            out, err = watcher.communicate(timeout=18)
        except Exception:
            watcher.kill()
            return False, -1, "watcher timeout"
        if status != 200 or not isinstance(body, dict) or body.get("result") != "CREATED":
            return False, -1, f"direct POST failed status={status} body={body}"
        lines = (out or "").strip().splitlines()
        if not lines:
            return False, -1, "watcher no output: " + (err or "")[:160]
        try:
            res = json.loads(lines[-1])
        except Exception:
            return False, -1, "watcher bad json: " + lines[-1][:120]
        if not res.get("ok"):
            return False, -1, "watcher did not see marker: " + json.dumps({k: res.get(k) for k in ("id", "elapsedMs")})
        latency = max(0, int(res.get("seenAtMs", 0)) - t_write)
        return True, latency, f"reminderId={res.get('id')} latencyMs={latency}"

    try:
        # 1) start real B backend on local temp data (runtime demo tokens)
        backend = start_backend()
        healthy = wait_health(10)
        print(f"INFO | B backend listening on 127.0.0.1:{backend_port} health={healthy} data_dir=<local temp>", flush=True)
        if not healthy:
            raise RuntimeError("B backend health check failed")

        # 2) start real Chrome headless and connect /family via real browser input
        chrome = subprocess.Popen(
            [str(CHROME), "--headless=new", "--disable-gpu", "--hide-scrollbars", "--no-first-run",
             "--no-default-browser-check", f"--remote-debugging-port={debug_port}", f"--user-data-dir={chrome_dir}",
             "--window-size=1280,1000", app_url],
            stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL,
        )
        cdp_ready = False
        for _ in range(60):
            try:
                with urllib.request.urlopen(f"http://127.0.0.1:{debug_port}/json/list", timeout=2) as resp:
                    targets = json.loads(resp.read().decode("utf-8", "replace"))
                    if any(t.get("type") == "page" for t in targets):
                        cdp_ready = True
                        break
            except Exception:
                pass
            time.sleep(0.2)
        print(f"INFO | Chrome headless real browser on debug port {debug_port} page_ready={cdp_ready}", flush=True)
        if not cdp_ready:
            raise RuntimeError("Chrome CDP did not become ready")

        conn = web("connect", timeout=12000)
        web_ok += 1 if conn.get("ok") else 0
        state = conn.get("state") or {}
        check("real Chrome /family login with family token",
              bool(conn.get("ok")) and state.get("dashboardHidden") is False and "已连接" in (state.get("connection") or ""),
              f"connection={state.get('connection')!r} authVisible={state.get('authVisible')} tokenEntered={conn.get('tokenEnteredViaRealBrowserInput')}")
        if not conn.get("ok"):
            raise RuntimeError("real browser login failed: " + json.dumps(conn.get("error") or conn.get("state") or {}, ensure_ascii=False)[:300])

        # 3) adb reverse: device default 127.0.0.1:8000 -> real B backend local port; fresh app data
        dev._run(["reverse", "--remove", "tcp:8000"], timeout=20)
        rev = dev._run(["reverse", "tcp:8000", f"tcp:{backend_port}"], timeout=20)
        if rev.returncode != 0:
            raise RuntimeError("adb reverse failed: " + rev.stderr.decode("utf-8", "replace")[:160])
        dev._run(["shell", "pm", "clear", PKG], timeout=30)
        dev._run(["shell", "am", "force-stop", PKG], timeout=20)
        dev._run(["shell", "am", "start", "-W", "-n", f"{PKG}/.MainActivity"], timeout=40)
        time.sleep(1.0)
        if not dev.wait_text("小安 V2", timeout=10, to_top=True):
            raise RuntimeError("MainActivity did not render")

        # 4) phone sample OPEN -> real backend; real Web sees same reminder ID
        phone_enter_role("进入老人端")
        if not dev.wait_text("老人端 · 样例上报", timeout=8, to_top=True):
            raise RuntimeError("elder role not opened")
        dev.scroll_top()
        dev.tap_text(ELDER_SAMPLE_LAMP, exact=True)
        wait_until(lambda: len(backend_items()) >= 1, timeout=8)
        items = backend_items()
        if not items:
            raise RuntimeError("phone sample did not reach real backend")
        rid1 = items[0]["id"]
        dev.wait_text("result=CREATED", timeout=8, to_top=True)
        check("phone sample OPEN stored in real B backend",
              items[0]["summary"] == SUMMARY_LAMP and items[0]["status"] == "OPEN" and items[0]["priority"] == "NORMAL",
              f"reminderId={rid1} result=CREATED")

        wp = web("wait-pending", rid1, timeout=9000)
        web_ok += 1 if wp.get("ok") else 0
        wstate = wp.get("state") or {}
        card1 = next((c for c in wstate.get("pending", []) if c.get("id") == rid1), None)
        check("real Web shows phone-created reminder with same ID",
              bool(wp.get("ok")) and card1 is not None and SUMMARY_LAMP in (card1.get("text") or ""),
              f"reminderId={rid1} waitMs={wp.get('elapsedMs')} cardFound={card1 is not None}")
        check("real Web renders only summary (no private/full text)",
              "旧鞋" not in (wstate.get("bodyText") or "") and "客厅灯坏了好几天" not in (wstate.get("bodyText") or ""),
              "privacy: summaries only")

        # phone child list shows the same ID + summary
        dev.back()
        dev.wait_text("小安 V2", timeout=8, to_top=True)
        phone_enter_role("进入子女端")
        check("phone child list shows real I04 reminder",
              dev.wait_text("子女端 · 提醒", timeout=8, to_top=True)
              and dev.wait_text(SUMMARY_LAMP, timeout=10, to_top=True)
              and dev.wait_text(rid1, timeout=10, scroll=True),
              f"reminderId={rid1} status pending")
        child_text = dev.all_text(dev.dump())
        check("phone child UI has no full transcript/private sample sentence",
              "旧鞋" not in child_text and "客厅灯坏了好几天" not in child_text,
              "privacy: summaries only")

        # 5) real Web follows up the same ID; backend + phone reflect it
        wf = web("followup", rid1, timeout=9000)
        web_ok += 1 if wf.get("ok") else 0
        fstate = wf.get("state") or {}
        followed_ids = [c.get("id") for c in fstate.get("followed", [])]
        pending_ids = [c.get("id") for c in fstate.get("pending", [])]
        check("real Web follow-up moves same reminder to followed",
              bool(wf.get("ok")) and rid1 in followed_ids and rid1 not in pending_ids,
              f"reminderId={rid1} webMs={wf.get('elapsedMs')} feedback={fstate.get('feedback')!r}")
        after_items = backend_items()
        target1 = next((x for x in after_items if x["id"] == rid1), None)
        check("real backend records FOLLOWED_UP for web-clicked ID",
              target1 is not None and target1["status"] == "FOLLOWED_UP",
              f"reminderId={rid1} status={target1['status'] if target1 else 'missing'}")

        dev.scroll_top()
        if not tap_button("刷新提醒", max_scrolls=3):
            raise RuntimeError("phone refresh button not found")
        phone_done = dev.wait_text("已跟进 · 提醒仍保留", timeout=10, scroll=True) and dev.wait_text(rid1, timeout=8, scroll=True)
        check("phone child I04 refresh reflects web follow-up for same ID", phone_done,
              f"reminderId={rid1} doneNote visible")

        # 6) second reminder: phone follows up; real Web updates by polling
        dev.back()
        dev.wait_text("小安 V2", timeout=8, to_top=True)
        phone_enter_role("进入老人端")
        dev.wait_text("老人端 · 样例上报", timeout=8, to_top=True)
        dev.scroll_top()
        dev.tap_text(ELDER_SAMPLE_LAMP, exact=True, max_scrolls=5)
        wait_until(lambda: any(x["id"] != rid1 and x["status"] == "OPEN" and x["priority"] == "NORMAL"
                               for x in backend_items()), timeout=8)
        items2 = backend_items()
        rid2 = next((x["id"] for x in items2 if x["id"] != rid1 and x["status"] == "OPEN" and x["priority"] == "NORMAL"), None)
        if not rid2:
            raise RuntimeError("second phone sample did not create reminder")
        check("second sample creates independent reminder (different time segment)",
              len([x for x in items2 if x["status"] == "OPEN"]) == 1 and rid2 != rid1,
              f"reminderId={rid2} active={[(x['id'], x['status']) for x in items2]}")
        dev.back()
        dev.wait_text("小安 V2", timeout=8, to_top=True)
        phone_enter_role("进入子女端")
        dev.wait_text("子女端 · 提醒", timeout=8, to_top=True)
        dev.scroll_top()
        if not tap_button("已跟进", max_scrolls=5):
            raise RuntimeError("phone follow-up button not found")
        wait_until(lambda: any(x["id"] == rid2 and x["status"] == "FOLLOWED_UP" for x in backend_items()), timeout=8)
        wfw = web("wait-followed", rid2, timeout=9000)
        web_ok += 1 if wfw.get("ok") else 0
        wstate2 = wfw.get("state") or {}
        check("phone I05 updates real Web by polling (same ID)",
              bool(wfw.get("ok"))
              and any(c.get("id") == rid2 for c in wstate2.get("followed", []))
              and not any(c.get("id") == rid2 for c in wstate2.get("pending", [])),
              f"reminderId={rid2} webWaitMs={wfw.get('elapsedMs')}")
        target2 = next((x for x in backend_items() if x["id"] == rid2), None)
        check("real backend records phone FOLLOWED_UP for second ID",
              target2 is not None and target2["status"] == "FOLLOWED_UP",
              f"reminderId={rid2} status={target2['status'] if target2 else 'missing'}")

        # 7) urgent ALERT appears as urgent card/banner on real Web and emergency card on phone
        dev.back()
        dev.wait_text("小安 V2", timeout=8, to_top=True)
        phone_enter_role("进入老人端")
        dev.wait_text("老人端 · 样例上报", timeout=8, to_top=True)
        dev.scroll_top()
        dev.tap_text(ELDER_SAMPLE_ALERT, exact=True, max_scrolls=5)
        wait_until(lambda: any(x["priority"] == "URGENT" for x in backend_items()), timeout=8)
        items3 = backend_items()
        rid3 = next((x["id"] for x in items3 if x["priority"] == "URGENT"), None)
        if not rid3:
            raise RuntimeError("urgent sample did not reach real backend")
        wu = web("wait-pending", rid3, timeout=9000)
        web_ok += 1 if wu.get("ok") else 0
        ust = wu.get("state") or {}
        ucard = next((c for c in ust.get("pending", []) if c.get("id") == rid3), None)
        check("real Web shows URGENT safety reminder first with urgent banner",
              bool(wu.get("ok")) and ucard is not None and "urgent" in (ucard.get("cls") or "")
              and ust.get("urgentBannerHidden") is False and SUMMARY_URGENT in (ucard.get("text") or ""),
              f"reminderId={rid3} urgentBannerHidden={ust.get('urgentBannerHidden')}")
        ws = web("screenshot")
        check("real Web screenshot saved (sanitized synthetic state)", bool(ws.get("ok")),
              f"{WEB_SHOT.name} bytes={ws.get('bytes')}")

        dev.back()
        dev.wait_text("小安 V2", timeout=8, to_top=True)
        phone_enter_role("进入子女端")
        dev.wait_text("子女端 · 提醒", timeout=8, to_top=True)
        check("phone child shows urgent safety reminder + emergency label",
              dev.wait_text(SUMMARY_URGENT, timeout=10, scroll=True)
              and dev.wait_text("【紧急】安全求助", timeout=8, scroll=True),
              f"reminderId={rid3}")
        final_backend = backend_items()
        check("final backend active set keeps urgent and both followed reminders",
              len(final_backend) == 3
              and any(x["id"] == rid1 and x["status"] == "FOLLOWED_UP" for x in final_backend)
              and any(x["id"] == rid2 and x["status"] == "FOLLOWED_UP" for x in final_backend)
              and any(x["id"] == rid3 and x["status"] == "OPEN" and x["priority"] == "URGENT" for x in final_backend),
              "active=" + str([(x["id"], x["status"], x["priority"]) for x in final_backend]))

        # 8) write-to-visible latency on real Chrome (direct synthetic event; page polls every 2s)
        latency_rows = []
        for idx in (1, 2, 3):
            ok_lat, latency_ms, detail = measure_display_latency(idx)
            latency_rows.append(latency_ms)
            check(f"real Chrome shows synthetic write #{idx} within 3s",
                  ok_lat and 0 <= latency_ms <= 3000,
                  detail)
        print("INFO | web_visibility_latency_ms=" + ",".join(str(x) for x in latency_rows), flush=True)

        # 9) real browser disconnect/recovery: stop same backend process, then restart same port/data
        state_before_res = web("state", timeout=5000)
        state_before = state_before_res.get("state") or {}
        before_ids = ids_of(state_before)
        check("pre-disconnect real Web state captured", bool(state_before_res.get("ok")), f"pending={before_ids[0]} followed={before_ids[1]}")

        t_stop = int(time.time() * 1000)
        stop_backend(backend)
        backend = None
        off = web("wait-offline", timeout=8000)
        off_state = off.get("state") or {}
        offline_ms = max(0, int(off.get("seenAtMs", 0)) - t_stop)
        check("real Web shows offline banner and retains last lists after backend stop",
              bool(off.get("ok")) and off_state.get("offlineBannerHidden") is False
              and ids_of(off_state) == before_ids,
              f"offlineShownMs={offline_ms} connection={off_state.get('connection')!r} listsRetained={ids_of(off_state) == before_ids}")

        t_restart = int(time.time() * 1000)
        backend = start_backend()
        healthy2 = wait_health(8)
        on = web("wait-online", timeout=10000)
        on_state = on.get("state") or {}
        online_ms = max(0, int(on.get("seenAtMs", 0)) - t_restart)
        check("real Web auto-reconnects after backend restart and reconciles without duplicates",
              healthy2 and bool(on.get("ok")) and "已连接" in (on_state.get("connection") or "")
              and on_state.get("offlineBannerHidden") is not False
              and ids_of(on_state) == before_ids,
              f"onlineMs={online_ms} connection={on_state.get('connection')!r} listsEqual={ids_of(on_state) == before_ids}")

        passed = sum(1 for ok, _, _ in results if ok)
        failed = len(results) - passed
        print(f"INFO | web_actions_ok={web_ok}", flush=True)
        print(f"SUMMARY pass={passed} fail={failed}", flush=True)
        return 0 if failed == 0 else 1
    except Exception as exc:
        print(f"FAIL | exception | {str(exc)[:300]}", flush=True)
        passed = sum(1 for ok, _, _ in results if ok)
        print(f"SUMMARY pass={passed} fail={len(results) - passed + 1}", flush=True)
        return 1
    finally:
        try:
            dev._run(["reverse", "--remove", "tcp:8000"], timeout=20)
        except Exception:
            pass
        try:
            dev._run(["shell", "am", "force-stop", PKG], timeout=20)
        except Exception:
            pass
        stop_backend(backend)
        if chrome is not None:
            try:
                chrome.terminate()
                chrome.wait(timeout=3)
            except Exception:
                try:
                    subprocess.run(["taskkill", "/F", "/T", "/PID", str(chrome.pid)], capture_output=True, timeout=10)
                except Exception:
                    pass
        for d in (chrome_dir, data_dir):
            try:
                shutil.rmtree(d, ignore_errors=True)
            except Exception:
                pass


if __name__ == "__main__":
    raise SystemExit(main())
