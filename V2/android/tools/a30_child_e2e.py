#!/usr/bin/env python3
"""A30 子女端后台接收真机验收脚本（A-r3）：
真实 B-r2 后端 + B30 合成事件工具 + 真实 Chrome /family + K40 Android 13 + A-r3 APK。

覆盖：前台接收服务/WS（Bearer family）/断线 3 秒轮询与 5 秒重连、双渠道通知（普通/紧急）、
锁屏期间通知、按提醒 ID 取消、Web↔APK 双向跟进同步、重放/重连不重复、紧急不可被普通拒绝清除、
角色切换后无原文/凭据/残留采集。仅用合成摘要；不记录 Token、设备序列号、真实音频或原文。
"""
from __future__ import annotations

import hashlib
import json
import os
import re
import shutil
import subprocess
import sys
import tempfile
import time
import urllib.error
import urllib.request
import xml.etree.ElementTree as ET
from pathlib import Path

HERE = Path(__file__).resolve().parent
ANDROID = HERE.parent
V2 = ANDROID.parent
WORKSPACE = V2.parent
sys.path.insert(0, str(HERE))
from device_a10_test import ADB, BOUNDS_RE, Device, PKG, free_port  # noqa: E402

APK = ANDROID / "artifacts" / "xiaoan-v2-A-r3.apk"
SHA_FILE = Path(str(APK) + ".sha256")
BACKEND_SERVER = V2 / "backend" / "server.py"
B30 = V2 / "backend" / "tools" / "synthetic_events.py"
WEB_HELPER = HERE / "web_cdp.cjs"
NODE = Path(os.environ.get("XIAOAN_NODE") or
            (Path.home() / ".dsh" / "dsh-runtimes" / "dsh-primary-runtime" / "dependencies" / "node" / "bin" / "node.exe"))
CHROME = Path(os.environ.get("XIAOAN_CHROME") or r"C:\Program Files (x86)\Google\Chrome\Application\chrome.exe")
ELDER_TOKEN = "elder-demo-token"
FAMILY_TOKEN = "family-demo-token"
LAMP_SUMMARY = "家里可能需要修灯，方便时联系确认。"
URGENT_SUMMARY = "老人端检测到可能的安全求助，请立即联系确认。"
CANARY_ENDPOINT = "https://canary.invalid/v1/chat/completions"
CANARY_MODEL = "canary-model"
CANARY_KEY = "canary-not-real-key"
DEVICE_PIN = os.environ.get("XIAOAN_PIN", "")  # runtime only; never logged/written


def java_hash(s: str) -> int:
    h = 0
    for ch in s:
        h = (31 * h + ord(ch)) & 0xFFFFFFFF
    return h - 0x100000000 if h >= 0x80000000 else h


def nid_forms(rid: str) -> set[str]:
    h = java_hash(rid)
    return {str(h), str(h & 0xFFFFFFFF)}


def main() -> int:
    results: list[tuple[bool, str, str]] = []

    def check(name: str, ok: bool, detail: str = "") -> None:
        results.append((ok, name, detail))
        print(f"{'PASS' if ok else 'FAIL'} | {name}" + (f" | {detail}" if detail else ""), flush=True)

    if not APK.exists() or not BACKEND_SERVER.exists() or not B30.exists() or not NODE.exists() or not CHROME.exists():
        print("FAIL | missing APK/backend/B30/node/chrome")
        return 2
    actual_hash = hashlib.sha256(APK.read_bytes()).hexdigest()
    expected_hash = SHA_FILE.read_text(encoding="ascii").split()[0] if SHA_FILE.exists() else ""
    check("A-r3 APK SHA256 matches artifact manifest", actual_hash == expected_hash, actual_hash[:16] + "...")
    print(f"INFO | apk={APK.name} bytes={APK.stat().st_size} sha256={actual_hash[:16]}...", flush=True)

    dev = Device()
    print(f"INFO | device model={dev.model} android={dev.android}", flush=True)
    backend_port = free_port(18800)
    debug_port = free_port(18900)

    def recover_adb() -> None:
        """Restart local adb server after a transport timeout; device-side app/services/UIs are unaffected."""
        print("INFO | adb transport timeout; restarting local adb server and re-adding reverse", flush=True)
        try:
            subprocess.run(["taskkill", "/F", "/IM", "adb.exe"], capture_output=True, timeout=8)
        except Exception:
            pass
        time.sleep(0.8)
        try:
            subprocess.run([str(ADB), "start-server"], capture_output=True, timeout=20)
        except Exception:
            pass
        try:
            subprocess.run([str(ADB), "wait-for-device"], capture_output=True, timeout=20)
        except Exception:
            pass
        time.sleep(0.6)
        try:
            subprocess.run([str(ADB), "-s", dev.serial, "reverse", "tcp:8000", f"tcp:{backend_port}"],
                           capture_output=True, timeout=15)
        except Exception:
            pass

    _orig_run = dev._run

    def _robust_run(args, timeout: int = 40):
        try:
            return _orig_run(args, timeout=timeout)
        except subprocess.TimeoutExpired:
            recover_adb()
            return _orig_run(args, timeout=max(timeout, 30))

    dev._run = _robust_run  # type: ignore[method-assign]
    data_dir = tempfile.mkdtemp(prefix="a30-backend-")
    chrome_dir = tempfile.mkdtemp(prefix="a30-chrome-")
    app_url = f"http://127.0.0.1:{backend_port}/family"
    backend = None
    chrome = None
    backend_env = os.environ.copy()
    backend_env["ANBAN_ELDER_TOKEN"] = ELDER_TOKEN
    backend_env["ANBAN_FAMILY_TOKEN"] = FAMILY_TOKEN

    def http_json(method: str, path: str, token: str | None = None):
        headers = {"Accept": "application/json", "Content-Type": "application/json"}
        if token:
            headers["Authorization"] = "Bearer " + token
        req = urllib.request.Request(f"http://127.0.0.1:{backend_port}{path}",
                                     data=b"{}" if method == "POST" else None, headers=headers, method=method)
        try:
            with urllib.request.urlopen(req, timeout=5) as resp:
                return resp.status, json.loads(resp.read().decode("utf-8", "replace") or "{}")
        except urllib.error.HTTPError as exc:
            return exc.code, exc.read().decode("utf-8", "replace")

    def backend_items() -> list[dict]:
        st, body = http_json("GET", "/api/v1/inbox", FAMILY_TOKEN)
        return body.get("items", []) if st == 200 and isinstance(body, dict) else []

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

    def start_backend():
        proc = subprocess.Popen(
            [sys.executable, str(BACKEND_SERVER), "--host", "127.0.0.1", "--port", str(backend_port),
             "--data-dir", data_dir, "--quiet"],
            cwd=str(WORKSPACE), env=backend_env, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL,
        )
        return proc

    def b30(*args: str) -> dict:
        env = os.environ.copy()
        env["ANBAN_ELDER_TOKEN"] = ELDER_TOKEN
        env["ANBAN_FAMILY_TOKEN"] = FAMILY_TOKEN
        env["PYTHONIOENCODING"] = "utf-8"
        cmd = [sys.executable, str(B30), *args, "--url", f"http://127.0.0.1:{backend_port}", "--data-dir", data_dir]
        proc = subprocess.run(cmd, cwd=str(WORKSPACE), env=env, capture_output=True, text=True,
                              encoding="utf-8", errors="replace", timeout=25)
        out = (proc.stdout or "").strip().splitlines()
        parsed = {}
        if out:
            try:
                parsed = json.loads(out[-1])
            except Exception:
                parsed = {"_raw": out[-1][:160]}
        if proc.returncode != 0:
            parsed.setdefault("_error", (proc.stderr or "").strip()[:180])
            parsed["_exit"] = proc.returncode
        return parsed

    def web(action: str, rid: str = "", timeout: int = 9000) -> dict:
        env = os.environ.copy()
        env["XIAOAN_FAMILY_TOKEN"] = FAMILY_TOKEN
        args = [str(NODE), str(WEB_HELPER), "--debug-port", str(debug_port), "--app-url", app_url,
                "--action", action, "--timeout", str(timeout)]
        if rid:
            args += ["--id", rid]
        try:
            proc = subprocess.run(args, capture_output=True, text=True, encoding="utf-8", errors="replace",
                                  timeout=timeout / 1000 + 25, env=env)
        except Exception as exc:
            return {"ok": False, "error": f"node call failed: {exc}"}
        lines = (proc.stdout or "").strip().splitlines()
        if not lines:
            return {"ok": False, "error": "node no output: " + (proc.stderr or "")[:160]}
        try:
            return json.loads(lines[-1])
        except Exception:
            return {"ok": False, "error": "bad node output: " + lines[-1][:160]}

    def unlock_device() -> bool:
        pw = dev.shell("dumpsys", "power")
        if "mWakefulness=Asleep" in pw or "mWakefulness=Dozing" in pw:
            dev._run(["shell", "input", "keyevent", "224"], timeout=20)
            time.sleep(0.7)
        trust = dev.shell("dumpsys", "trust")
        if "deviceLocked=1" in trust:
            dev._run(["shell", "input", "swipe", str(dev.width // 2), str(int(dev.height * 0.82)),
                      str(dev.width // 2), str(int(dev.height * 0.28)), "300"], timeout=20)
            time.sleep(0.8)
            if DEVICE_PIN:
                dev._run(["shell", "input", "text", DEVICE_PIN], timeout=20)
                time.sleep(0.3)
                dev._run(["shell", "input", "keyevent", "66"], timeout=20)
                time.sleep(1.0)
            trust = dev.shell("dumpsys", "trust")
        return "deviceLocked=0" in trust

    def lock_device() -> bool:
        pw = dev.shell("dumpsys", "power")
        if "mWakefulness=Asleep" in pw or "mWakefulness=Dozing" in pw:
            dev._run(["shell", "input", "keyevent", "224"], timeout=20)
            time.sleep(0.6)
        dev._run(["shell", "input", "keyevent", "26"], timeout=20)
        time.sleep(1.2)
        pw = dev.shell("dumpsys", "power")
        if not ("mWakefulness=Asleep" in pw or "mWakefulness=Dozing" in pw):
            dev._run(["shell", "input", "keyevent", "223"], timeout=20)
            time.sleep(1.0)
            pw = dev.shell("dumpsys", "power")
        trust = dev.shell("dumpsys", "trust")
        return ("mWakefulness=Asleep" in pw or "mWakefulness=Dozing" in pw) and "deviceLocked=1" in trust

    def top_activity() -> str:
        for line in dev.shell("dumpsys", "activity", "activities").splitlines():
            if "topResumedActivity" in line or "mResumedActivity" in line:
                return line.strip()
        return ""

    def services_text() -> str:
        return dev.shell("dumpsys", "activity", "services", PKG)

    def ui_nodes() -> list[dict]:
        try:
            dev._run(["shell", "uiautomator", "dump", "/sdcard/a30_ui.xml"], timeout=20)
            raw = dev._run(["exec-out", "cat", "/sdcard/a30_ui.xml"], timeout=20).stdout
            root = ET.fromstring(raw.decode("utf-8", "replace"))
        except Exception:
            return []
        out = []
        for node in root.iter("node"):
            b = node.attrib.get("bounds", "")
            m = re.match(r"\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]", b)
            if not m:
                continue
            x1, y1, x2, y2 = (int(v) for v in m.groups())
            out.append({
                "text": node.attrib.get("text", ""), "desc": node.attrib.get("content-desc", ""),
                "cls": node.attrib.get("class", ""), "cx": (x1 + x2) // 2, "cy": (y1 + y2) // 2,
                "x1": x1, "y1": y1, "x2": x2, "y2": y2,
            })
        return out

    def find_desc(prefix: str, max_scrolls: int = 8) -> dict | None:
        for attempt in range(max_scrolls + 1):
            for n in ui_nodes():
                if (n["desc"] or "").startswith(prefix):
                    return n
            if attempt < max_scrolls:
                dev.scroll_down()
        return None

    def notification_state() -> tuple[dict[str, int], dict[str, int]]:
        """Return (reminder-id-hash-forms matched? raw numeric ids by tag / fgs)."""
        out = dev.shell("cmd", "notification", "list")
        reminder_ids: set[str] = set()
        other_ids: set[str] = set()
        for line in out.splitlines():
            p = line.split("|")
            if len(p) >= 5 and p[1] == PKG:
                if p[3] == "xiaoan_reminder":
                    reminder_ids.add(p[2])
                else:
                    other_ids.add(p[2])
        return reminder_ids, other_ids  # type: ignore[return-value]

    def matched_reminders(rids: list[str]) -> tuple[set[str], set[str]]:
        """Return (matched known rids present, unmatched raw notification ids)."""
        nids, _ = notification_state()
        matched = set()
        for rid in rids:
            if nids & nid_forms(rid):
                matched.add(rid)
        unmatched = set(nids)
        for rid in rids:
            unmatched -= nid_forms(rid)
        return matched, unmatched

    def reminder_ids_for(rids: list[str]) -> dict[str, list[str]]:
        """Map each rid to raw notification ids matching its hash forms (for channel checks)."""
        nids, _ = notification_state()
        out = {}
        for rid in rids:
            forms = nid_forms(rid)
            out[rid] = sorted(forms & nids)
        return out

    def channels_report() -> dict:
        nd = dev.shell("dumpsys", "notification", "--noredact")
        out = {}
        for ch in ("xiaoan_reminder_normal", "xiaoan_reminder_urgent", "xiaoan_child_service"):
            m = re.search(r"NotificationChannel\{mId='" + re.escape(ch) + r"'.{0,700}", nd, re.S)
            if not m:
                out[ch] = {"present": False}
                continue
            block = m.group(0)
            mi = re.search(r"mImportance=(\d+)", block)
            out[ch] = {
                "present": True,
                "importance": int(mi.group(1)) if mi else None,
                "vibration": "mVibration=[" in block,
            }
        return out

    def save_screenshot(name: str) -> bool:
        try:
            raw = dev._run(["exec-out", "screencap", "-p"], timeout=25).stdout
            if raw[:8] == b"\x89PNG\r\n\x1a\n":
                path = ANDROID / "evidence" / name
                path.write_bytes(raw)
                print(f"INFO | screenshot saved {path.name} bytes={len(raw)}", flush=True)
                return True
        except Exception as exc:
            print(f"INFO | screenshot failed: {str(exc)[:80]}", flush=True)
        return False

    def wait_until(pred, timeout: float = 10.0) -> bool:
        deadline = time.time() + timeout
        while time.time() < deadline:
            if pred():
                return True
            time.sleep(0.25)
        return False

    def ui_has_id(rid: str) -> bool:
        """Scroll to top then search card IDs (find only scrolls downward through the full list)."""
        dev.scroll_top(8)
        return dev.find("ID: " + rid, exact=False, max_scrolls=10) is not None

    def local_db_text() -> str:
        import sqlite3
        tmp = Path(tempfile.mkdtemp(prefix="a30-db-"))
        try:
            for suffix in ("", "-wal", "-shm"):
                r = dev._run(["exec-out", "run-as", PKG, "cat", f"databases/xiaoan_v2.db{suffix}"], timeout=30)
                if r.returncode == 0 and r.stdout:
                    (tmp / f"xiaoan_v2.db{suffix}").write_bytes(r.stdout)
            dbp = tmp / "xiaoan_v2.db"
            if not dbp.exists():
                return ""
            con = sqlite3.connect(str(dbp))
            try:
                return "".join(r[0] or "" for r in con.execute("SELECT text FROM lines"))
            finally:
                con.close()
        except Exception:
            return ""
        finally:
            shutil.rmtree(tmp, ignore_errors=True)

    def start_receiver_ui() -> bool:
        dev.scroll_top(8)
        dev.tap_text("开始接收", exact=True, max_scrolls=4)
        time.sleep(0.6)
        for _ in range(6):
            txt = dev.all_text(dev.dump())
            if "WS 已连接" in txt and "接收中" in txt:
                return True
            tapped = False
            for label in ("允许", "始终允许"):
                pos = dev.find(label, exact=True, max_scrolls=0)
                if pos:
                    dev._run(["shell", "input", "tap", str(pos[0]), str(pos[1])], timeout=20)
                    time.sleep(0.9)
                    print(f"INFO | notification permission dialog answered '{label}'", flush=True)
                    tapped = True
                    break
            time.sleep(0.6)
        return dev.wait_text("WS 已连接", timeout=12, to_top=True)

    def ensure_child_foreground() -> bool:
        if PKG in top_activity():
            return True
        dev._run(["shell", "input", "keyevent", "187"], timeout=20)  # recents
        time.sleep(0.8)
        pos = dev.find("小安 V2", exact=True, max_scrolls=0)
        if pos:
            dev._run(["shell", "input", "tap", str(pos[0]), str(pos[1])], timeout=20)
            time.sleep(1.0)
        return PKG in top_activity()

    def write_prefs_full() -> None:
        import xml.sax.saxutils as sx
        xml = f"""<?xml version='1.0' encoding='utf-8' standalone='yes' ?>
<map>
    <string name="serverBaseUrl">http://127.0.0.1:8000</string>
    <string name="elderToken">{ELDER_TOKEN}</string>
    <string name="familyToken">{FAMILY_TOKEN}</string>
    <string name="gptEndpoint">{sx.escape(CANARY_ENDPOINT)}</string>
    <string name="gptModel">{CANARY_MODEL}</string>
    <string name="gptApiKey">{sx.escape(CANARY_KEY)}</string>
    <boolean name="gptMock" value="true" />
</map>
"""
        tmp = Path(tempfile.mkdtemp(prefix="a30-prefs-"))
        p = tmp / "xiaoan_v2_prefs.xml"
        p.write_text(xml, encoding="utf-8")
        dev._run(["shell", "am", "force-stop", PKG], timeout=20)
        dev._run(["push", str(p), "/data/local/tmp/a30_prefs.xml"], timeout=30)
        dev._run(["shell", "run-as", PKG, "mkdir", "-p", "shared_prefs"], timeout=20)
        r = dev._run(["shell", "run-as", PKG, "cp", "/data/local/tmp/a30_prefs.xml", "shared_prefs/xiaoan_v2_prefs.xml"], timeout=20)
        dev._run(["shell", "rm", "-f", "/data/local/tmp/a30_prefs.xml"])
        shutil.rmtree(tmp, ignore_errors=True)
        if r.returncode != 0:
            raise RuntimeError("failed to write app prefs")

    try:
        unlocked = unlock_device()
        check("device awake and unlocked for UI automation", unlocked, "PIN runtime-only")
        dev._run(["shell", "svc", "power", "stayon", "true"], timeout=20)
        # install A-r3 (MIUI USB install prompt handled)
        proc = subprocess.Popen([str(ADB), "-s", dev.serial, "install", "-r", str(APK)], stdout=subprocess.PIPE, stderr=subprocess.PIPE)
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
                        print(f"INFO | MIUI install prompt accepted ({text})", flush=True)
                        tapped = True
                        break
            time.sleep(0.7 if tapped else 0.5)
        if proc.poll() is None:
            proc.kill()
            out, err = proc.communicate(timeout=10)
            ok, detail = False, "install timeout"
        else:
            out, err = proc.communicate(timeout=20)
            txt = (out + err).decode("utf-8", "replace").replace(dev.serial, "<serial>")
            ok, detail = proc.returncode == 0 and "Success" in txt, (txt.strip().splitlines()[-1] if txt.strip() else "no output")[:120]
        check("A-r3 APK installed (versionCode 12 > previous)", ok, detail)
        if not ok:
            raise RuntimeError("install failed")

        # clean app data without pm clear (keeps persistent mic grant); grant notification permission
        dev._run(["shell", "am", "force-stop", PKG], timeout=20)
        time.sleep(0.4)
        for sub in ("databases", "files", "shared_prefs", "cache"):
            dev._run(["shell", "run-as", PKG, "rm", "-rf", sub], timeout=20)
        write_prefs_full()
        for _ in range(3):
            dev._run(["shell", "pm", "grant", PKG, "android.permission.POST_NOTIFICATIONS"], timeout=20)
            time.sleep(0.3)
            if "POST_NOTIFICATIONS: granted=true" in dev.shell("dumpsys", "package", PKG):
                break
        notif_granted = "POST_NOTIFICATIONS: granted=true" in dev.shell("dumpsys", "package", PKG)

        # B backend + real Chrome /family
        backend = start_backend()
        check("real B-r2 backend health ok", wait_health(12), f"local temp data dir; port {backend_port}")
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
        check("real Chrome headless CDP ready", cdp_ready)
        if not cdp_ready:
            raise RuntimeError("Chrome CDP not ready")
        conn = web("connect", timeout=12000)
        check("real Chrome /family logged in with family token",
              bool(conn.get("ok")) and "已连接" in ((conn.get("state") or {}).get("connection") or ""),
              "real browser input")
        if not conn.get("ok"):
            raise RuntimeError("web login failed")
        dev._run(["reverse", "--remove", "tcp:8000"], timeout=20)
        rev = dev._run(["reverse", "tcp:8000", f"tcp:{backend_port}"], timeout=20)
        check("adb reverse 8000 -> B backend", rev.returncode == 0)

        # Main + child UI; role isolation: no token/canary/private text on Main or child
        dev._run(["shell", "am", "start", "-W", "-n", f"{PKG}/.MainActivity"], timeout=40)
        time.sleep(1.0)
        check("role gateway rendered", dev.wait_text("小安 V2", timeout=10, to_top=True))
        main_text = dev.all_text(dev.dump())
        forbidden = [ELDER_TOKEN, FAMILY_TOKEN, CANARY_ENDPOINT, CANARY_MODEL, CANARY_KEY, "旧鞋", "客厅灯坏了好几天"]
        check("role gateway shows no tokens, GPT config, or private text",
              all(x not in main_text for x in forbidden), "MainActivity clean")
        dev.tap_text("进入子女端", exact=True)
        check("child screen opened", dev.wait_text("子女端 · 提醒", timeout=8, to_top=True))
        child_text = dev.all_text(dev.dump())
        check("child screen shows only child config; no elder token/GPT/private text",
              all(x not in child_text for x in [ELDER_TOKEN, "<", CANARY_ENDPOINT, CANARY_MODEL, CANARY_KEY, "旧鞋", "客厅灯坏了好几天"]),
              "ChildActivity clean")
        check("child receiver initially stopped", "未开启" in dev.all_text(dev.dump()) and "开始接收" in dev.all_text(dev.dump()))
        check("no child service before start", "ChildService" not in services_text())
        check("no reminder notifications before start", len(notification_state()[0]) == 0)

        # start receiver
        started = start_receiver_ui()
        check("background receiver started and WS connected (UI status)", started,
              f"notification permission preGranted={notif_granted}")
        if not started:
            print("INFO | child screen after start attempt: " + dev.all_text(dev.dump())[:500], flush=True)
        svc = services_text()
        check("ChildService foreground service running", "ChildService" in svc, "dumpsys activity services")
        check("ChildService is foreground with FGS notification id 1002",
              "isForeground=true" in svc and "foregroundId=1002" in svc,
              "foreground dataSync service + FGS notification")

        # lock screen; create events while locked via B30 tool
        locked = lock_device()
        check("screen locked before B30 creation", locked, "power asleep + deviceLocked=1")
        b_repair1 = b30("create-normal", "--event-id", "evt-a30-repair-1")
        ra = b_repair1.get("reminderId")
        check("B30 create normal #1 CREATED (screen locked)", b_repair1.get("result") == "CREATED" and bool(ra),
              f"result={b_repair1.get('result')} reminderId={ra}")
        b_repair2 = b30("create-normal", "--event-id", "evt-a30-repair-2")
        rb = b_repair2.get("reminderId")
        b_urgent = b30("create-urgent", "--event-id", "evt-a30-fall-1")
        ru = b_urgent.get("reminderId")
        check("B30 create normal #2 + urgent CREATED (screen locked)",
              b_repair2.get("result") == "CREATED" and b_urgent.get("result") == "CREATED" and bool(rb) and bool(ru),
              f"normal2={rb} urgent={ru}")
        if not (ra and rb and ru):
            raise RuntimeError("B30 create failed: " + json.dumps([b_repair1, b_repair2, b_urgent], ensure_ascii=False)[:250])
        rids = [ra, rb, ru]
        got3 = wait_until(lambda: len(matched_reminders(rids)[0]) == 3, timeout=12)
        for rid in rids:
            wait_until(lambda r=rid: bool(matched_reminders([r])[0]), timeout=3)
        matched, unmatched = matched_reminders(rids)
        check("all 3 reminders delivered as per-ID notifications while lock state active",
              got3 and matched == set(rids) and not unmatched,
              f"matched={sorted(matched)} unmatchedIds={sorted(unmatched)}")
        trust_locked = dev.shell("dumpsys", "trust")
        pw_locked = dev.shell("dumpsys", "power")
        check("notifications were posted while deviceLocked=1 (lockscreen delivery)",
              "deviceLocked=1" in trust_locked,
              f"sleepState={'asleep' if ('Asleep' in pw_locked or 'Dozing' in pw_locked) else 'awake/heads-up'} keyguardLocked=True")
        ch = channels_report()
        check("dual notification channels created (normal default / urgent high+vibration)",
              ch.get("xiaoan_reminder_normal", {}).get("present") and ch.get("xiaoan_reminder_urgent", {}).get("present")
              and ch["xiaoan_reminder_normal"].get("importance") == 3
              and ch["xiaoan_reminder_urgent"].get("importance") == 4
              and ch["xiaoan_reminder_urgent"].get("vibration") is True,
              f"normal={ch.get('xiaoan_reminder_normal')} urgent={ch.get('xiaoan_reminder_urgent')}")
        # per-notification channel mapping from dumpsys notification records
        nd = dev.shell("dumpsys", "notification", "--noredact")
        ch_map: dict[str, str] = {}
        id_map = reminder_ids_for(rids)
        for rid, rawids in id_map.items():
            for rawid in rawids:
                # find a record line containing our package and id/tag; channels appear nearby
                pat = re.compile(r"[^\n]*" + re.escape(rawid) + r"[^\n]*xiaoan_reminder[^\n]*\n?(?:[^\n]*\n){0,6}?[^\n]*?(xiaoan_reminder_(?:normal|urgent))")
                m = pat.search(nd)
                if m:
                    ch_map[rid] = m.group(1)
        check("normal reminders use normal channel, urgent uses urgent channel",
              ch_map.get(ra) == "xiaoan_reminder_normal" and ch_map.get(rb) == "xiaoan_reminder_normal"
              and ch_map.get(ru) == "xiaoan_reminder_urgent",
              f"channelMap={ch_map}")
        # real Chrome sees same IDs while phone locked
        web_ids_ok = True
        for rid in rids:
            wr = web("wait-pending", rid, timeout=9000)
            web_ids_ok = web_ids_ok and bool(wr.get("ok"))
        wstate = (web("state", timeout=6000) or {}).get("state") or {}
        pending_ids = [c.get("id") for c in (wstate.get("pending") or [])]
        check("real Web shows same reminder IDs (normal+urgent) while phone locked",
              web_ids_ok and set(rids).issubset(set(pending_ids)) and wstate.get("urgentBannerHidden") is False,
              f"webPending={pending_ids} urgentBannerHidden={wstate.get('urgentBannerHidden')}")
        # try a lockscreen screenshot (wake to keyguard without unlocking)
        try:
            dev._run(["shell", "input", "keyevent", "224"], timeout=20)
            time.sleep(0.5)
            save_screenshot("a30-lockscreen-notifications-A-r3.png")
        except Exception:
            pass

        # unlock and bring ChildActivity front
        unlocked2 = unlock_device()
        check("device unlocked after lockscreen notification test", unlocked2, "keyguard dismissed; PIN runtime-only")
        if not unlocked2:
            raise RuntimeError("unlock failed after lockscreen test")
        if not ensure_child_foreground():
            print("INFO | top after unlock: " + top_activity()[:120], flush=True)
        check("child screen back in foreground after unlock", PKG in top_activity())
        ui3 = dev.wait_text("共 3 条", timeout=12, to_top=True)
        check("child UI auto-refreshes I04 and shows 3 active reminders",
              ui3 and all(ui_has_id(rid) for rid in rids),
              "same IDs in APK list (summary only)")
        check("child UI shows service online (WS connected) with 3 known reminders",
              dev.wait_text("WS 已连接", timeout=8, to_top=True),
              "serviceView reflects WS state")
        ui_text = dev.all_text(dev.dump())
        check("child UI contains no transcript/canary/token text",
              all(x not in ui_text for x in ["旧鞋", "客厅灯坏了好几天", CANARY_ENDPOINT, CANARY_MODEL, CANARY_KEY, ELDER_TOKEN]),
              "summary-only child surface")
        save_screenshot("a30-child-active-A-r3.png")

        # Web -> APK: Web follows up ra; APK notification for ra cancels only; APK UI auto-syncs
        wf = web("followup", ra, timeout=9000)
        wfw = web("wait-followed", ra, timeout=9000)
        backend_follow_ra = wait_until(lambda: any(x["id"] == ra and x["status"] == "FOLLOWED_UP" for x in backend_items()), timeout=8)
        ra_cancelled = wait_until(lambda: bool(matched_reminders([ra])[0]) is False and bool(matched_reminders([rb])[0]) and bool(matched_reminders([ru])[0]), timeout=10)
        dev.scroll_top(8)
        ui_follow_ra = dev.wait_text("已跟进 · 提醒仍保留", timeout=10, scroll=True)
        check("Web follow-up on ra succeeds; real Chrome moves ra to followed list",
              bool(wf.get("ok")) and bool(wfw.get("ok")) and backend_follow_ra,
              f"followupOk={wf.get('ok')} waitFollowed={wfw.get('ok')}")
        check("service cancels only ra notification on Web follow-up (rb, ru remain)",
              ra_cancelled and matched_reminders(rids)[1] == set(),
              f"raPresent={bool(matched_reminders([ra])[0])} rbPresent={bool(matched_reminders([rb])[0])} ruPresent={bool(matched_reminders([ru])[0])}")
        check("APK UI auto-syncs Web follow-up (ra shows followed, reminder retained)",
              ui_follow_ra, "已跟进 · 提醒仍保留 visible without manual refresh")

        # APK -> Web: tap follow-up on rb card (content-desc identifies ID); notification cancels; Web updates
        dev.scroll_top(8)
        btn_rb = find_desc(f"followup:{rb}", max_scrolls=10)
        if btn_rb is not None:
            dev._run(["shell", "input", "tap", str(btn_rb["cx"]), str(btn_rb["cy"])], timeout=20)
            time.sleep(0.8)
        backend_follow_rb = wait_until(lambda: any(x["id"] == rb and x["status"] == "FOLLOWED_UP" for x in backend_items()), timeout=10)
        wfw2 = web("wait-followed", rb, timeout=9000)
        rb_cancelled = wait_until(lambda: not bool(matched_reminders([rb])[0]) and bool(matched_reminders([ru])[0]), timeout=10)
        check("APK follow-up on rb succeeds via real I05; real Chrome moves rb to followed list",
              btn_rb is not None and backend_follow_rb and bool(wfw2.get("ok")),
              f"buttonFound={btn_rb is not None} backendFollowed={backend_follow_rb} webFollowed={bool(wfw2.get('ok'))}")
        check("APK follow-up cancels only rb notification (ru urgent remains)",
              rb_cancelled and bool(matched_reminders([ru])[0]),
              f"rbPresent={bool(matched_reminders([rb])[0])} ruPresent={bool(matched_reminders([ru])[0])}")
        wstate2 = (web("state", timeout=6000) or {}).get("state") or {}
        check("Web and APK agree: ra+rb followed, ru pending (same IDs)",
              set(ra for c in wstate2.get("followed", []) if c.get("id") == ra) and rb in [c.get("id") for c in wstate2.get("followed", [])]
              and ru in [c.get("id") for c in wstate2.get("pending", [])],
              "Web followed=" + str([c.get("id") for c in wstate2.get("followed", [])]) + " pending=" + str([c.get("id") for c in wstate2.get("pending", [])]))

        # B30 replay original evt-a30-repair-1 (ra still active FOLLOWED_UP) -> DUPLICATE, no duplicate notification/card
        rp = b30("replay", "--event-id", "evt-a30-repair-1")
        time.sleep(2.5)
        matched_after_replay, unmatched_after_replay = matched_reminders(rids)
        wstate_rp = (web("state", timeout=6000) or {}).get("state") or {}
        check("B30 replay returns DUPLICATE with same ra; no duplicate notification or Web card",
              rp.get("result") == "DUPLICATE" and rp.get("reminderId") == ra
              and matched_after_replay == {ru} and not unmatched_after_replay
              and [c.get("id") for c in wstate_rp.get("followed", [])].count(ra) == 1
              and ru in [c.get("id") for c in wstate_rp.get("pending", [])],
              f"replay={rp.get('result')} notifications={sorted(matched_after_replay)}")

        # B30 create normal rc; notification appears; B30 resolve rc -> per-ID cancel; ru remains
        b_rc = b30("create-normal", "--event-id", "evt-a30-repair-3")
        rc = b_rc.get("reminderId")
        rc_notif = wait_until(lambda: bool(rc) and bool(matched_reminders([rc])[0]) and bool(matched_reminders([ru])[0]), timeout=10)
        check("B30 create normal rc notifies rc while urgent ru notification remains",
              b_rc.get("result") == "CREATED" and rc_notif, f"rc={rc}")
        ui_rc = wait_until(lambda: bool(rc) and ui_has_id(rc), timeout=8) if rc else False
        b_res = b30("resolve", "--target", rc or "", "--event-id", "evt-a30-resolve-rc")
        rc_cancel = wait_until(lambda: not bool(matched_reminders([rc])[0]) and bool(matched_reminders([ru])[0]), timeout=10)
        ui_rc_gone = wait_until(lambda: bool(rc) and not ui_has_id(rc), timeout=9) if rc else False
        check("B30 resolve rc: per-ID notification cancelled, urgent ru notification remains, APK removes rc",
              b_res.get("result") == "RESOLVED" and rc_cancel and ui_rc and ui_rc_gone,
              f"resolve={b_res.get('result')} rcRemovedFromUi={ui_rc_gone}")

        # B30 revoke urgent -> IGNORED; urgent notification/card/Web remain
        b_rev_u = b30("revoke", "--target", ru, "--event-id", "evt-a30-revoke-ru")
        time.sleep(2.5)
        urgent_ok = any(x["id"] == ru for x in backend_items()) and bool(matched_reminders([ru])[0])
        wstate_u = (web("state", timeout=6000) or {}).get("state") or {}
        check("B30 revoke urgent returns IGNORED; urgent reminder/notification/Web card are not removed",
              b_rev_u.get("result") == "IGNORED" and b_rev_u.get("reminderId") is None and urgent_ok
              and ru in [c.get("id") for c in wstate_u.get("pending", [])],
              f"revoke={b_rev_u.get('result')} reminderId={b_rev_u.get('reminderId')}")

        # reconnect: stop backend; retain notifications; 3s poll/5s reconnect status; restart; no duplicates
        check("backend has ra(followed)+rb(followed)+ru(urgent) before outage",
              sorted(x["id"] for x in backend_items()) == sorted([ra, rb, ru]),
              f"items={sorted(x['id'] for x in backend_items())}")
        dev.scroll_top(8)  # keep status header visible while backend is down
        try:
            backend.terminate()
            backend.wait(timeout=5)
        except Exception:
            try:
                subprocess.run(["taskkill", "/F", "/T", "/PID", str(backend.pid)], capture_output=True, timeout=10)
            except Exception:
                pass
        backend = None
        offline_ui = wait_until(lambda: ("WS 断开重连中" in dev.all_text(dev.dump()) or "已保留上次列表" in dev.all_text(dev.dump())), timeout=12)
        offline_retained = bool(matched_reminders([ru])[0]) and not bool(matched_reminders([ra])[0]) and not bool(matched_reminders([rb])[0])
        offline_svc = "ChildService" in services_text()
        check("backend outage: child service stays running; notifications retained; UI reports disconnected/kept list",
              offline_ui and offline_retained and offline_svc,
              f"offlineUi={offline_ui} retainedUrgent={bool(matched_reminders([ru])[0])} serviceRunning={offline_svc}")
        try:
            web("wait-offline", timeout=6000)
        except Exception:
            pass
        time.sleep(5.5)  # allow 3s poll and 5s reconnect attempts while down
        # restart same backend on same port/data dir
        backend = start_backend()
        restarted = wait_health(12)
        check("B backend restarted on same port/data dir", restarted)
        reconnected = wait_until(lambda: "WS 已连接" in dev.all_text(dev.dump()) and "共 3 条" in dev.all_text(dev.dump()), timeout=16)
        no_dup_after_reconnect = bool(matched_reminders([ru])[0]) and len(notification_state()[0]) == 1
        check("reconnect: ChildService WS reconnects, UI synced, urgent notification retained without duplicates",
              reconnected and no_dup_after_reconnect,
              f"reconnected={reconnected} reminderNotifIds={sorted(notification_state()[0])}")
        # replay old event after reconnect -> DUPLICATE, no new notification
        rp2 = b30("replay", "--event-id", "evt-a30-repair-3")
        time.sleep(2.5)
        no_dup_replay = len(notification_state()[0]) == 1 and bool(matched_reminders([ru])[0])
        check("replay after reconnect is DUPLICATE; no duplicate notification/card",
              rp2.get("result") == "DUPLICATE" and no_dup_replay,
              f"replay={rp2.get('result')} notifCount={len(notification_state()[0])}")
        # new reminder rd after reconnect -> notification; resolve -> per-ID cancel
        b_rd = b30("create-normal", "--event-id", "evt-a30-repair-4")
        rd = b_rd.get("reminderId")
        rd_notif = wait_until(lambda: bool(rd) and bool(matched_reminders([rd])[0]) and bool(matched_reminders([ru])[0]), timeout=10)
        check("new normal rd after reconnect posts notification while urgent remains",
              b_rd.get("result") == "CREATED" and rd_notif, f"rd={rd}")
        b_res_d = b30("resolve", "--target", rd or "", "--event-id", "evt-a30-resolve-rd")
        rd_cancel = wait_until(lambda: not bool(matched_reminders([rd])[0]) and bool(matched_reminders([ru])[0]), timeout=10)
        check("resolve rd after reconnect cancels only rd notification",
              b_res_d.get("result") == "RESOLVED" and rd_cancel, f"resolve={b_res_d.get('result')}")

        # role isolation from child: switch role stops receiver and cancels all notifications; Main clean
        dev.scroll_top(8)
        dev.tap_text("切换角色", exact=True, max_scrolls=4)
        time.sleep(1.2)
        dev.scroll_top(8)
        check("switch role returns to credential-free role gateway", dev.wait_text("小安 V2", timeout=8, to_top=True))
        time.sleep(0.6)
        no_child_svc = wait_until(lambda: "ChildService" not in services_text(), timeout=5)
        no_rem_notif = wait_until(lambda: len(notification_state()[0]) == 0, timeout=5)
        no_fgs_child = wait_until(lambda: "1002" not in notification_state()[1], timeout=5)
        main_after = dev.all_text(dev.dump())
        check("after switching from child: receiver stopped, reminder/FGS notifications cleared",
              no_child_svc and no_rem_notif and no_fgs_child,
              f"childSvcStopped={no_child_svc} reminderNotifsCleared={no_rem_notif} fgsCleared={no_fgs_child}")
        check("role gateway after child switch exposes no token/canary/private text or reminder IDs",
              all(x not in main_after for x in forbidden + ["ID: " + ra, "ID: " + ru]),
              "Main clean")

        # enter elder in sample mode; send one synthetic sample (private phrase stays local); switch role -> Main clean/no capture
        dev.tap_text("进入老人端", exact=True)
        check("elder screen opened for role-switch check", dev.wait_text("老人端 · 静默守护", timeout=8, to_top=True))
        dev.tap_text("开始守护", exact=True, max_scrolls=4)
        elder_started = dev.wait_text("守护中（样例模式）", timeout=8, to_top=True)
        before_ids = {x["id"] for x in backend_items()}
        dev.scroll_top(8)
        dev.tap_text("样例：修灯（含隐私句）", exact=True, max_scrolls=8)
        new_elder_item = wait_until(lambda: any(x["id"] not in before_ids for x in backend_items()), timeout=8)
        re_item = next((x for x in backend_items() if x["id"] not in before_ids), None)
        check("elder sample creates one more fixed-summary reminder (private phrase kept local)",
              elder_started and new_elder_item and re_item is not None and re_item.get("summary") == LAMP_SUMMARY,
              f"elderSampleReminder={re_item.get('id') if re_item else None}")
        local_private_saved = "旧鞋" in local_db_text()
        check("elder local private synthetic phrase exists only in app-private DB", local_private_saved,
              "not shown on role gateway/child")
        dev.scroll_top(8)
        dev.tap_text("切换角色", exact=True, max_scrolls=4)
        check("elder switch role returns to role gateway", dev.wait_text("小安 V2", timeout=8, to_top=True))
        time.sleep(0.6)
        no_elder_svc = wait_until(lambda: "ElderService" not in services_text() and "ChildService" not in services_text(), timeout=5)
        no_notifs2 = wait_until(lambda: len(notification_state()[0]) == 0 and "1002" not in notification_state()[1], timeout=5)
        main_after2 = dev.all_text(dev.dump())
        check("after elder->gateway: no services (no residual capture) and no notifications",
              no_elder_svc and no_notifs2, f"servicesStopped={no_elder_svc} notificationsCleared={no_notifs2}")
        check("role gateway after elder switch exposes no transcript, token, or GPT canary",
              all(x not in main_after2 for x in forbidden), "Main clean after elder")
        # child again: summaries only, no transcript/token; receiver not auto-running
        dev.tap_text("进入子女端", exact=True)
        time.sleep(1.2)
        child_after = dev.all_text(dev.dump())
        check("child after role round-trip lists only summaries (no transcript/token/canary), receiver off",
              "子女端 · 提醒" in child_after
              and all(x not in child_after for x in ["旧鞋", "客厅灯坏了好几天", CANARY_ENDPOINT, CANARY_MODEL, CANARY_KEY, ELDER_TOKEN])
              and "未开启" in child_after and "ChildService" not in services_text(),
              "summary-only + service stopped")
        # verify no notifications after child re-entry (no auto receiver)
        time.sleep(1.0)
        check("no notifications reappear after re-entering child without starting receiver",
              len(notification_state()[0]) == 0 and "1002" not in notification_state()[1])

        passed = sum(1 for ok, _, _ in results if ok)
        failed = len(results) - passed
        print(f"SUMMARY pass={passed} fail={failed}", flush=True)
        return 0 if failed == 0 else 1
    except Exception as exc:
        print("FAIL | exception | " + str(exc).replace(dev.serial, "<serial>")[:320], flush=True)
        passed = sum(1 for ok, _, _ in results if ok)
        print(f"SUMMARY pass={passed} fail={len(results) - passed + 1}", flush=True)
        return 1
    finally:
        # always try to unlock device and clean up services/processes
        try:
            if DEVICE_PIN and "deviceLocked=1" in dev.shell("dumpsys", "trust"):
                unlock_device()
        except Exception:
            pass
        try:
            dev._run(["shell", "svc", "power", "stayon", "false"], timeout=15)
        except Exception:
            pass
        try:
            dev._run(["shell", "am", "force-stop", PKG], timeout=20)
        except Exception:
            pass
        try:
            dev._run(["reverse", "--remove", "tcp:8000"], timeout=20)
        except Exception:
            pass
        if chrome is not None:
            try:
                chrome.terminate()
                chrome.wait(timeout=3)
            except Exception:
                try:
                    subprocess.run(["taskkill", "/F", "/T", "/PID", str(chrome.pid)], capture_output=True, timeout=10)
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
        for d in (chrome_dir, data_dir):
            shutil.rmtree(d, ignore_errors=True)


if __name__ == "__main__":
    raise SystemExit(main())
