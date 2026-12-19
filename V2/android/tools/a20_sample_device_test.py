#!/usr/bin/env python3
"""A20 样例模式真机自测（A-r2）：手动开始/暂停、3 秒窗口、跨段拒绝、紧急优先、模型失败可见、本机时间轴与私有会话 Markdown。

使用 B 后端（演示 Token 仅运行时环境）与真实设备；所有内容均为固定合成样例。
不打印 Token、设备序列号或真实用户数据。
"""
from __future__ import annotations

import json
import os
import shutil
import sqlite3
import subprocess
import sys
import tempfile
import time
import urllib.error
import urllib.request
from pathlib import Path

HERE = Path(__file__).resolve().parent
ANDROID = HERE.parent
V2 = ANDROID.parent
WORKSPACE = V2.parent
sys.path.insert(0, str(HERE))
from device_a10_test import ADB, BOUNDS_RE, Device, PKG, free_port  # noqa: E402

APK = ANDROID / "artifacts" / "xiaoan-v2-A-r2.apk"
SHA_FILE = Path(str(APK) + ".sha256")
BACKEND_SERVER = V2 / "backend" / "server.py"
ELDER_TOKEN = "elder-demo-token"
FAMILY_TOKEN = "family-demo-token"
LAMP_SUMMARY = "家里可能需要修灯，方便时联系确认。"
URGENT_SUMMARY = "老人端检测到可能的安全求助，请立即联系确认。"
PRIVATE_TEXT = "旧鞋"


def main() -> int:
    results: list[tuple[bool, str, str]] = []

    def check(name: str, ok: bool, detail: str = "") -> None:
        results.append((ok, name, detail))
        print(f"{'PASS' if ok else 'FAIL'} | {name}" + (f" | {detail}" if detail else ""), flush=True)

    if not APK.exists() or not BACKEND_SERVER.exists():
        print("FAIL | missing APK or B backend")
        return 2
    actual_hash = __import__("hashlib").sha256(APK.read_bytes()).hexdigest()
    expected_hash = SHA_FILE.read_text(encoding="ascii").split()[0] if SHA_FILE.exists() else ""
    check("A-r2 APK SHA256 matches manifest", actual_hash == expected_hash, actual_hash[:16] + "...")
    print(f"INFO | apk={APK.name} bytes={APK.stat().st_size} sha256={actual_hash} (not shown in full)", flush=True)

    dev = Device()
    print(f"INFO | device model={dev.model} android={dev.android}", flush=True)
    backend_port = free_port(18300)
    data_dir = tempfile.mkdtemp(prefix="a20-sample-backend-")
    backend = None
    reverse_added = False

    def http_json(method: str, path: str, token: str | None = None):
        headers = {"Accept": "application/json"}
        if token:
            headers["Authorization"] = "Bearer " + token
        req = urllib.request.Request(f"http://127.0.0.1:{backend_port}{path}", headers=headers, method=method)
        try:
            with urllib.request.urlopen(req, timeout=5) as resp:
                return resp.status, json.loads(resp.read().decode("utf-8", "replace") or "{}")
        except urllib.error.HTTPError as exc:
            return exc.code, exc.read().decode("utf-8", "replace")

    def inbox() -> list[dict]:
        st, body = http_json("GET", "/api/v1/inbox", FAMILY_TOKEN)
        return body.get("items", []) if st == 200 and isinstance(body, dict) else []

    def wait_until(pred, timeout=8.0):
        deadline = time.time() + timeout
        while time.time() < deadline:
            if pred():
                return True
            time.sleep(0.2)
        return False

    def tap_raw(label: str) -> int:
        pos = dev.find(label, exact=True, max_scrolls=8)
        if not pos:
            raise RuntimeError("button not found: " + label)
        dev._run(["shell", "input", "tap", str(pos[0]), str(pos[1])], timeout=20)
        return int(time.time() * 1000)

    def dismiss_miui_dialog_if_any() -> None:
        try:
            for text, bounds, _ in dev.dump():
                if text in ("继续安装", "仍要安装", "允许安装"):
                    m = BOUNDS_RE.match(bounds)
                    if m:
                        x1, y1, x2, y2 = (int(v) for v in m.groups())
                        dev._run(["shell", "input", "tap", str((x1 + x2) // 2), str((y1 + y2) // 2)], timeout=20)
                        time.sleep(0.6)
                    break
        except Exception:
            pass

    def install_apk() -> tuple[bool, str]:
        proc = subprocess.Popen([str(ADB), "-s", dev.serial, "install", "-r", str(APK)],
                                stdout=subprocess.PIPE, stderr=subprocess.PIPE)
        deadline = time.time() + 100
        while proc.poll() is None and time.time() < deadline:
            nodes = dev.dump()
            tapped = False
            for text, bounds, _ in nodes:
                if text in ("继续安装", "仍要安装", "允许安装"):
                    m = BOUNDS_RE.match(bounds)
                    if m:
                        x1, y1, x2, y2 = (int(v) for v in m.groups())
                        dev._run(["shell", "input", "tap", str((x1 + x2) // 2), str((y1 + y2) // 2)], timeout=20)
                        print("INFO | MIUI install prompt accepted (" + text + ")", flush=True)
                        tapped = True
                        break
            if tapped:
                time.sleep(0.7)
            else:
                time.sleep(0.5)
        if proc.poll() is None:
            proc.kill()
            return False, "install timeout"
        out, err = proc.communicate(timeout=20)
        text = (out + err).decode("utf-8", "replace").strip().replace(dev.serial, "<serial>")
        last = text.splitlines()[-1] if text else "no output"
        return proc.returncode == 0 and "Success" in text, last[:140]

    def db_rows() -> list[dict]:
        """Pull the app-private SQLite snapshot via run-as (debug build); returns segments with lines."""
        tmp = tempfile.mkdtemp(prefix="a20-db-")
        try:
            for suffix in ("", "-wal", "-shm"):
                r = dev._run(["exec-out", "run-as", PKG, "cat", f"databases/xiaoan_v2.db{suffix}"], timeout=30)
                if r.returncode == 0 and r.stdout:
                    Path(tmp, f"xiaoan_v2.db{suffix}").write_bytes(r.stdout)
            db_path = Path(tmp, "xiaoan_v2.db")
            if not db_path.exists():
                return []
            con = sqlite3.connect(str(db_path))
            con.row_factory = sqlite3.Row
            rows = [dict(r) for r in con.execute("SELECT * FROM segments ORDER BY created_at ASC")]
            for row in rows:
                row["lines"] = [dict(l) for l in con.execute(
                    "SELECT start_ms, end_ms, text FROM lines WHERE event_id=? ORDER BY line_index ASC",
                    (row["event_id"],)
                )]
            links = [dict(r) for r in con.execute("SELECT reminder_id, topic, status FROM reminder_links")]
            con.close()
            return [{"segments": rows, "links": links}][0].get("segments", []) + [{"__links__": links}]
        except Exception as exc:
            print(f"INFO | db snapshot unavailable: {type(exc).__name__}: {str(exc)[:100]}", flush=True)
            return []
        finally:
            shutil.rmtree(tmp, ignore_errors=True)

    def segment_from_db(rows: list[dict]) -> list[dict]:
        return [r for r in rows if "__links__" not in r]

    def links_from_db(rows: list[dict]) -> list[dict]:
        for r in rows:
            if "__links__" in r:
                return r["__links__"]
        return []

    def conversations_info() -> list[str]:
        r = dev._run(["shell", "run-as", PKG, "ls", "files/conversations"], timeout=20)
        text = r.stdout.decode("utf-8", "replace")
        return [x.strip() for x in text.splitlines() if x.strip().endswith(".md")]

    try:
        # install / launch
        ok, detail = install_apk()
        check("A-r2 APK installed on device", ok, detail)
        if not ok:
            raise RuntimeError("install failed")
        # Clear app DB/prefs/files without pm clear so the persistent mic permission is preserved.
        dev._run(["shell", "am", "force-stop", PKG], timeout=20)
        time.sleep(0.4)
        for sub in ("databases", "files", "shared_prefs", "cache"):
            dev._run(["shell", "run-as", PKG, "rm", "-rf", sub], timeout=20)

        # B backend on local port, adb reverse device 8000 -> local backend
        env = os.environ.copy()
        env["ANBAN_ELDER_TOKEN"] = ELDER_TOKEN
        env["ANBAN_FAMILY_TOKEN"] = FAMILY_TOKEN
        backend = subprocess.Popen(
            [sys.executable, str(BACKEND_SERVER), "--host", "127.0.0.1", "--port", str(backend_port),
             "--data-dir", data_dir, "--quiet"],
            cwd=str(WORKSPACE), env=env, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL,
        )
        healthy = False
        for _ in range(50):
            try:
                st, body = http_json("GET", "/api/v1/health")
                if st == 200 and body == {"ok": True}:
                    healthy = True
                    break
            except Exception:
                pass
            time.sleep(0.2)
        check("real B backend health ok", healthy, f"local temp data dir; port {backend_port}")
        if not healthy:
            raise RuntimeError("backend not healthy")
        dev._run(["reverse", "--remove", "tcp:8000"], timeout=20)
        rev = dev._run(["reverse", "tcp:8000", f"tcp:{backend_port}"], timeout=20)
        reverse_added = rev.returncode == 0
        check("adb reverse maps device 8000 to B backend", reverse_added)

        dev._run(["shell", "am", "start", "-W", "-n", f"{PKG}/.MainActivity"], timeout=40)
        time.sleep(1.0)
        check("role gateway rendered without credentials", dev.wait_text("小安 V2", timeout=10, to_top=True))
        main_text = dev.all_text(dev.dump())
        check("role gateway shows no demo token values or private text",
              "elder-demo-token" not in main_text and "family-demo-token" not in main_text
              and PRIVATE_TEXT not in main_text and "GPT API Key" not in main_text,
              "MainActivity no tokens/keys/transcript")

        # child setup only shows child fields (role isolation foundation)
        pos = dev.find("子女端设置", exact=True)
        if not pos:
            raise RuntimeError("child settings button missing")
        dev._run(["shell", "input", "tap", str(pos[0]), str(pos[1])], timeout=20)
        time.sleep(0.9)
        child_setup_text = dev.all_text(dev.dump())
        check("child settings exposes only child config",
              "子女端 Token" in child_setup_text and "family-demo-token" in child_setup_text
              and "老人端 Token" not in child_setup_text and "elder-demo-token" not in child_setup_text
              and "GPT Endpoint" not in child_setup_text and "GPT API Key" not in child_setup_text,
              "no elder token / GPT key on child setup")
        dev.back()
        dev.wait_text("小安 V2", timeout=8, to_top=True)

        # enter elder; sample mode default
        dev.scroll_top()
        dev.tap_text("进入老人端", exact=True)
        check("elder screen opened", dev.wait_text("老人端 · 静默守护", timeout=8, to_top=True))
        check("sample mode visible", dev.wait_text("样例口述", timeout=6, scroll=True))
        dev.scroll_top()
        dev.tap_text("开始守护", exact=True, max_scrolls=3)
        check("manual start -> sample guarding state", dev.wait_text("守护中（样例模式）", timeout=8, to_top=True))

        # A) window_deny: two synthetic segments; no HTTP outbound
        dev.scroll_top()
        dev.tap_text("样例：修灯→窗口内拒绝", exact=True, max_scrolls=8)
        time.sleep(4.5)
        check("window-internal deny sends nothing to backend", len(inbox()) == 0, "backend items=0 after >3s")
        check("window-internal deny visible as local interception",
              dev.wait_text("本机拦截", timeout=8, scroll=True) and dev.wait_text("窗口内拦截", timeout=8, scroll=True),
              "local_blocked outcome shown")

        # B) normal open after 3s window -> created fixed summary; then post-window deny with target ID
        dev.scroll_top()
        dev.tap_text("样例：修灯（含隐私句）", exact=True, max_scrolls=8)
        ok_created = wait_until(lambda: len(inbox()) >= 1, timeout=8)
        items = inbox()
        lamp = items[0] if items else None
        check("normal open reports fixed summary after 3s window",
              ok_created and lamp is not None and lamp.get("summary") == LAMP_SUMMARY and lamp.get("category") == "REPAIR",
              f"reminderId={lamp.get('id') if lamp else 'none'} summaryFixed={lamp.get('summary') == LAMP_SUMMARY if lamp else False}")
        check("backend receives no private/model summary text",
              PRIVATE_TEXT not in json.dumps(items, ensure_ascii=False), "no 旧鞋 in I04")
        lamp_id = lamp["id"] if lamp else None
        check("local timeline shows local full text and sent state",
              dev.wait_text("已上报给后端（CREATED）", timeout=8, scroll=True)
              and dev.wait_text("客厅灯坏了好几天", timeout=8, scroll=True),
              "local record has full synthetic transcript")

        dev.scroll_top()
        dev.tap_text("样例：拒绝分享", exact=True, max_scrolls=8)
        ok_revoked = wait_until(lambda: len(inbox()) == 0, timeout=8)
        check("post-window deny targets unique reminder and revokes it",
              ok_revoked and dev.wait_text("已撤销提醒（REVOKED）", timeout=8, scroll=True),
              f"revoked={lamp_id}")

        # C) urgent + deny: safety wins, sent immediately (<3s) with minimal template
        dev.scroll_top()
        t_tap = tap_raw("样例：摔倒 + 别告诉")
        ok_urgent = wait_until(lambda: any(x.get("priority") == "URGENT" for x in inbox()), timeout=6)
        urgent_ms = int(time.time() * 1000) - t_tap
        items = inbox()
        urgent = next((x for x in items if x.get("priority") == "URGENT"), None)
        check("urgent + deny still sends minimal template immediately",
              ok_urgent and urgent is not None and urgent.get("summary") == URGENT_SUMMARY
              and urgent.get("category") == "URGENT" and urgent.get("priority") == "URGENT",
              f"reminderId={urgent.get('id') if urgent else 'none'} observedMs={urgent_ms}")
        check("urgent report does not wait for 3s window", urgent_ms < 3000, f"tap-to-backend observed {urgent_ms}ms < 3000ms")
        urgent_id = urgent["id"] if urgent else None
        time.sleep(0.8)
        dev.scroll_top()
        dev.tap_text("样例：拒绝分享", exact=True, max_scrolls=8)
        time.sleep(1.2)
        after_deny = inbox()
        check("ordinary deny with only urgent active does not clear urgent",
              any(x.get("id") == urgent_id and x.get("status") == "OPEN" for x in after_deny),
              f"urgentId={urgent_id} still OPEN; items={len(after_deny)}")

        # D) chat ignore
        dev.scroll_top()
        dev.tap_text("样例：闲聊 / 无关", exact=True, max_scrolls=8)
        time.sleep(1.0)
        check("ignore sample creates no new reminder and shows IGNORE",
              len(inbox()) == len(after_deny) and dev.wait_text("无需提醒（IGNORE）", timeout=8, scroll=True),
              "no HTTP change")
        check("backend never sees private/full transcript text",
              PRIVATE_TEXT not in json.dumps(inbox(), ensure_ascii=False), "no 旧鞋 in I04 after samples")

        # E) model failure visible; no outbound
        before_fail = len(inbox())
        dev.scroll_top()
        dev.tap_text("样例：模型失败（可见）", exact=True, max_scrolls=8)
        check("model failure is visible and does not report",
              dev.wait_text("错误/提示：模型失败", timeout=8, to_top=True)
              and dev.wait_text("最近结果：模型失败，未上报（未识别）", timeout=8, to_top=True)
              and len(inbox()) == before_fail,
              "model_failed shown at top; backend unchanged")

        # F) local SQLite + private conversations markdown
        rows = segment_from_db(db_rows())
        outcomes = [r.get("outcome") for r in rows]
        links = links_from_db(db_rows())
        check("local SQLite stores transcript/outcomes including window block, created, revoked, urgent, ignored, model_failed",
              len(rows) >= 8
              and outcomes.count("local_blocked") >= 2
              and "sent_created" in outcomes
              and "sent_revoked" in outcomes
              and "ignored" in outcomes
              and "model_failed" in outcomes,
              "outcomes=" + ",".join(str(x) for x in outcomes))
        check("local SQLite has full transcript text while backend has only fixed summary",
              any(PRIVATE_TEXT in (l.get("text") or "") for r in rows for l in r.get("lines", []))
              and PRIVATE_TEXT not in json.dumps(inbox(), ensure_ascii=False),
              "local full text contains 旧鞋; backend does not")
        check("reminder_links tracks revoked link(s) without urgent link",
              any(l.get("status") in ("CLOSED", "CLOSED_OR_IGNORED") for l in links)
              and all(l.get("topic") != "URGENT" for l in links),
              "links=" + ",".join(str(l.get("topic")) + ":" + str(l.get("status")) for l in links))
        convs = conversations_info()
        check("private per-session UTF-8 Markdown exists under app files/conversations",
              len(convs) >= 1, "files=" + ",".join(convs))

        # G) pause -> status and service release
        dev.scroll_top()
        dev.tap_text("暂停守护", exact=True, max_scrolls=3)
        check("manual pause returns to paused state", dev.wait_text("状态：已暂停", timeout=8, to_top=True),
              "manual start/pause verified")
        svc = dev.shell("dumpsys", "activity", "services", PKG)
        check("elder service stopped after pause", "ElderService" not in svc, "no running elder service")

        # H) switch role -> role gateway shows no tokens/private text; no service
        dev.scroll_top()
        dev.tap_text("切换角色", exact=True, max_scrolls=3)
        check("switch role returns to credential-free role gateway", dev.wait_text("小安 V2", timeout=8, to_top=True))
        after_switch = dev.all_text(dev.dump())
        check("after switching role no token/private text visible",
              "elder-demo-token" not in after_switch and "family-demo-token" not in after_switch
              and PRIVATE_TEXT not in after_switch,
              "gateway credential/private clean")
        time.sleep(0.6)
        check("after switching role no elder service running",
              "ElderService" not in dev.shell("dumpsys", "activity", "services", PKG),
              "no residual capture service")

        passed = sum(1 for ok, _, _ in results if ok)
        failed = len(results) - passed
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
        if backend is not None:
            try:
                backend.terminate()
                backend.wait(timeout=4)
            except Exception:
                try:
                    subprocess.run(["taskkill", "/F", "/T", "/PID", str(backend.pid)], capture_output=True, timeout=10)
                except Exception:
                    pass
        shutil.rmtree(data_dir, ignore_errors=True)


if __name__ == "__main__":
    raise SystemExit(main())
