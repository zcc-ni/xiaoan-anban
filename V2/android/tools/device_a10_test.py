#!/usr/bin/env python3
"""A10 真机自测：安装 APK，用合成样例走通样例上报 + I04 + I05（固定响应 stub）。

只操作本机唯一 ADB 设备；不打印设备序列号；不使用真实语音、密钥或真实用户内容。
可重复运行：清空 App 数据 -> 启动 stub -> adb reverse -> 安装/启动 -> 样例断言 -> 清理 reverse。
"""
from __future__ import annotations

import hashlib
import os
import re
import socket
import subprocess
import sys
import threading
import time
import xml.etree.ElementTree as ET
from pathlib import Path

HERE = Path(__file__).resolve().parent
ROOT = HERE.parent
sys.path.insert(0, str(HERE))
from contract_stub import make_server  # noqa: E402

TOOLS = Path(os.environ.get("XIAOAN_TOOLS") or
             (Path.home() / "Documents" / "deepseek-harness" / "default-workspace" / ".tools"))
ADB = TOOLS / "android-sdk" / "platform-tools" / "adb.exe"
APK = ROOT / "artifacts" / "xiaoan-v2-A-r1.apk"
SHA_FILE = Path(str(APK) + ".sha256")
PKG = "com.xiaoan.v2"
ELDER_SAMPLE_LAMP = "修灯提醒（OPEN）"
ELDER_SAMPLE_ALERT = "摔倒求助（ALERT）"
ELDER_SAMPLE_RESOLVED = "灯已经修好了（RESOLVED）"
ELDER_SAMPLE_DENY = "谢绝分享（DENY）"
SUMMARY_LAMP = "家里可能需要修灯，方便时联系确认。"
SUMMARY_URGENT = "老人端检测到可能的安全求助，请立即联系确认。"
BOUNDS_RE = re.compile(r"\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]")


def free_port(start: int = 18000) -> int:
    for port in range(start, start + 60):
        with socket.socket(socket.AF_INET, socket.SOCK_STREAM) as s:
            try:
                s.bind(("127.0.0.1", port))
                return port
            except OSError:
                continue
    raise RuntimeError("no free local port for stub")


class Device:
    def __init__(self) -> None:
        raw = subprocess.run([str(ADB), "devices"], capture_output=True, timeout=20)
        text = raw.stdout.decode("utf-8", "replace")
        devices = []
        for line in text.splitlines()[1:]:
            parts = line.split()
            if len(parts) >= 2 and parts[1] == "device":
                devices.append(parts[0])
        if len(devices) != 1:
            raise RuntimeError(f"expected exactly one ADB device in state device, got {len(devices)}")
        self.serial = devices[0]
        self.model = self.shell("getprop", "ro.product.model").strip()
        self.android = self.shell("getprop", "ro.build.version.release").strip()
        wm = self.shell("wm", "size")
        m = re.search(r"(\d+)x(\d+)", wm)
        if not m:
            raise RuntimeError("cannot determine screen size")
        self.width, self.height = int(m.group(1)), int(m.group(2))

    def _run(self, args: list[str], timeout: int = 40) -> subprocess.CompletedProcess:
        return subprocess.run([str(ADB), "-s", self.serial, *args], capture_output=True, timeout=timeout)

    def shell(self, *args: str, timeout: int = 40) -> str:
        raw = self._run(["shell", *args], timeout=timeout)
        text = raw.stdout.decode("utf-8", "replace")
        if raw.returncode != 0:
            err = raw.stderr.decode("utf-8", "replace")
            raise RuntimeError(f"adb shell {args[0]} failed: {err[:200]}")
        return text

    def dump(self) -> list[tuple[str, str, str]]:
        last = ""
        for _ in range(4):
            self._run(["shell", "uiautomator", "dump", "/sdcard/window.xml"], timeout=30)
            raw = self._run(["exec-out", "cat", "/sdcard/window.xml"], timeout=30)
            xml = raw.stdout.decode("utf-8", "replace").strip()
            last = xml[:120]
            if xml.startswith("<?xml"):
                try:
                    root = ET.fromstring(xml)
                    nodes = []
                    for node in root.iter("node"):
                        text = (node.get("text") or "").strip()
                        desc = (node.get("content-desc") or "").strip()
                        bounds = node.get("bounds") or ""
                        if text or desc:
                            nodes.append((text or desc, bounds, node.get("class") or ""))
                    return nodes
                except ET.ParseError as exc:
                    last = f"parse error: {exc}"
            time.sleep(0.4)
        raise RuntimeError(f"uiautomator dump failed: {last}")

    @staticmethod
    def all_text(nodes: list[tuple[str, str, str]]) -> str:
        return "\n".join(t for t, _, _ in nodes)

    def scroll_down(self, steps: int = 1) -> None:
        x = self.width // 2
        for _ in range(steps):
            self._run(["shell", "input", "swipe", str(x), str(int(self.height * 0.76)),
                       str(x), str(int(self.height * 0.30)), "260"], timeout=20)
            time.sleep(0.45)

    def scroll_top(self, steps: int = 8) -> None:
        x = self.width // 2
        for _ in range(steps):
            self._run(["shell", "input", "swipe", str(x), str(int(self.height * 0.32)),
                       str(x), str(int(self.height * 0.80)), "220"], timeout=20)
            time.sleep(0.35)

    def find(self, needle: str, exact: bool = False, max_scrolls: int = 0):
        for attempt in range(max_scrolls + 1):
            nodes = self.dump()
            for text, bounds, _ in nodes:
                if (text == needle if exact else needle in text):
                    m = BOUNDS_RE.match(bounds)
                    if m:
                        x1, y1, x2, y2 = (int(v) for v in m.groups())
                        return (x1 + x2) // 2, (y1 + y2) // 2
            if attempt < max_scrolls:
                self.scroll_down()
        return None

    def wait_text(self, needle: str, timeout: float = 10.0, exact: bool = False,
                  scroll: bool = False, to_top: bool = False) -> bool:
        deadline = time.time() + timeout
        while time.time() < deadline:
            if to_top:
                self.scroll_top()
            nodes = self.dump()
            texts = self.all_text(nodes)
            if exact:
                if any(t == needle for t, _, _ in nodes):
                    return True
            elif needle in texts:
                return True
            if scroll:
                self.scroll_down()
            time.sleep(0.35)
        return False

    def tap_text(self, label: str, exact: bool = True, max_scrolls: int = 5) -> None:
        pos = self.find(label, exact=exact, max_scrolls=max_scrolls)
        if pos is None:
            raise RuntimeError(f"UI text not found: {label}")
        self._run(["shell", "input", "tap", str(pos[0]), str(pos[1])], timeout=20)
        time.sleep(0.9)

    def back(self) -> None:
        self._run(["shell", "input", "keyevent", "4"], timeout=20)
        time.sleep(0.9)


def main() -> int:
    results: list[tuple[bool, str, str]] = []

    def check(name: str, ok: bool, detail: str = "") -> None:
        results.append((ok, name, detail))
        print(f"{'PASS' if ok else 'FAIL'} | {name}" + (f" | {detail}" if detail else ""), flush=True)

    if not ADB.exists():
        print(f"FAIL | adb missing: {ADB}")
        return 2
    if not APK.exists():
        print(f"FAIL | APK missing: {APK}")
        return 2

    # 1) artifact hash
    actual_hash = hashlib.sha256(APK.read_bytes()).hexdigest()
    expected_hash = SHA_FILE.read_text(encoding="ascii").split()[0] if SHA_FILE.exists() else ""
    check("APK SHA256 matches artifact manifest", actual_hash == expected_hash, actual_hash[:16] + "...")
    print(f"INFO | apk={APK.name} bytes={APK.stat().st_size} sha256={actual_hash}", flush=True)

    # 2) device (no serial in logs)
    try:
        dev = Device()
    except Exception as exc:
        print(f"FAIL | device setup: {exc}")
        return 2
    print(f"INFO | device model={dev.model} android={dev.android} screen={dev.width}x{dev.height}", flush=True)

    # 3) stub server + adb reverse
    stub_port = free_port()
    server, state = make_server("127.0.0.1", stub_port)
    threading.Thread(target=server.serve_forever, daemon=True).start()
    print(f"INFO | a10 stub listening on 127.0.0.1:{stub_port} (synthetic data)", flush=True)

    def reverse_add() -> None:
        dev._run(["reverse", "--remove", "tcp:8000"], timeout=20)
        raw = dev._run(["reverse", "tcp:8000", f"tcp:{stub_port}"], timeout=20)
        if raw.returncode != 0:
            raise RuntimeError("adb reverse failed: " + raw.stderr.decode("utf-8", "replace")[:160])

    def reverse_remove() -> None:
        dev._run(["reverse", "--remove", "tcp:8000"], timeout=20)

    try:
        reverse_add()

        # 4) clean install / launch
        clear = dev._run(["shell", "pm", "clear", PKG], timeout=30)
        if clear.returncode != 0:
            print("INFO | pm clear did not report success (package may be new)", flush=True)

        def install_with_miui_prompt() -> tuple[bool, str]:
            proc = subprocess.Popen(
                [str(ADB), "-s", dev.serial, "install", "-r", str(APK)],
                stdout=subprocess.PIPE, stderr=subprocess.PIPE,
            )
            deadline = time.time() + 100
            taps = 0
            while proc.poll() is None and time.time() < deadline:
                nodes = dev.dump()
                dialog = None
                for text, bounds, _ in nodes:
                    if text in ("继续安装", "仍要安装", "允许安装"):
                        dialog = text
                        m = BOUNDS_RE.match(bounds)
                        if m:
                            x1, y1, x2, y2 = (int(v) for v in m.groups())
                            dev._run(["shell", "input", "tap", str((x1 + x2) // 2), str((y1 + y2) // 2)], timeout=20)
                            taps += 1
                        break
                if dialog:
                    print(f"INFO | MIUI USB install prompt accepted ({dialog})", flush=True)
                    time.sleep(0.7)
                else:
                    time.sleep(0.5)
            if proc.poll() is None:
                proc.kill()
                return False, "install timeout waiting for MIUI prompt"
            out, err = proc.communicate(timeout=20)
            text = (out + err).decode("utf-8", "replace").strip().replace(dev.serial, "<serial>")
            last_line = text.splitlines()[-1] if text else "no output"
            return proc.returncode == 0 and "Success" in text, last_line[:140]

        installed, install_detail = install_with_miui_prompt()
        check("APK installed to physical device", installed, install_detail)
        if not installed:
            raise RuntimeError("install failed: " + install_detail)

        dev._run(["shell", "am", "force-stop", PKG], timeout=20)
        dev._run(["shell", "am", "start", "-W", "-n", f"{PKG}/.MainActivity"], timeout=40)
        time.sleep(1.0)
        if not dev.wait_text("小安 V2", timeout=10, to_top=True):
            raise RuntimeError("MainActivity did not render")
        main_nodes = dev.dump()
        main_text = dev.all_text(main_nodes)
        check("dual-role entry visible", "进入老人端" in main_text and "进入子女端" in main_text,
              "MainActivity role buttons")
        check("default server is loopback for adb reverse (no emulator address)",
              "127.0.0.1:8000" in main_text and "10.0.2.2" not in main_text,
              "server field 127.0.0.1:8000; no 10.0.2.2")

        # 5) elder: sample OPEN
        def wait_until(predicate, timeout: float = 8.0, label: str = "condition") -> bool:
            deadline = time.time() + timeout
            while time.time() < deadline:
                if predicate():
                    return True
                time.sleep(0.25)
            return False

        dev.scroll_top()
        dev.tap_text("进入老人端", exact=True)
        check("elder role opened", dev.wait_text("老人端 · 样例上报", timeout=8, to_top=True))
        dev.scroll_top()
        dev.tap_text(ELDER_SAMPLE_LAMP, exact=True)
        wait_until(lambda: len(state.active_items()) >= 1, label="first reminder created")
        ok = dev.wait_text("result=CREATED", timeout=10, to_top=True)
        active = state.active_items()
        lamp = active[0] if active else None
        check("sample OPEN created reminder via contract stub",
              ok and lamp is not None and lamp["summary"] == SUMMARY_LAMP and lamp["status"] == "OPEN",
              f"reminderId={lamp['id'] if lamp else 'none'} response=CREATED")
        if not lamp:
            raise RuntimeError("OPEN did not create reminder")
        lamp_id = lamp["id"]
        dev.scroll_top()
        top_text = dev.all_text(dev.dump())
        check("created reminderId shown in target/result for close flow", lamp_id in top_text,
              f"reminderId={lamp_id}")

        # 6) elder: sample urgent ALERT (must not be cleared later by ordinary close operations)
        dev.scroll_top()
        dev.tap_text(ELDER_SAMPLE_ALERT, exact=True, max_scrolls=5)
        wait_until(lambda: any(x["priority"] == "URGENT" for x in state.active_items()),
                   label="urgent reminder created")
        ok = dev.wait_text("result=CREATED", timeout=10, to_top=True)
        active = state.active_items()
        urgent = next((x for x in active if x["priority"] == "URGENT"), None)
        check("sample ALERT created URGENT reminder",
              ok and urgent is not None and urgent["category"] == "URGENT" and urgent["summary"] == SUMMARY_URGENT,
              f"reminderId={urgent['id'] if urgent else 'none'} priority=URGENT")
        if not urgent:
            raise RuntimeError("ALERT did not create urgent reminder")
        urgent_id = urgent["id"]

        # 7) child: I04 list only shows summaries / urgent badge
        dev.back()
        if not dev.wait_text("小安 V2", timeout=8, to_top=True):
            raise RuntimeError("did not return to role entry")
        dev.scroll_top()
        dev.tap_text("进入子女端", exact=True)
        check("child role opened", dev.wait_text("子女端 · 提醒", timeout=8, to_top=True))
        check("I04 list shows synthetic lamp summary", dev.wait_text(SUMMARY_LAMP, timeout=10, scroll=True),
              "summary visible")
        # scroll back up then find urgent card summary/badge
        dev.scroll_top()
        check("I04 list shows urgent safety summary", dev.wait_text(SUMMARY_URGENT, timeout=10, scroll=True),
              "urgent summary visible")
        child_text = dev.all_text(dev.dump())
        check("child UI has no full transcript/private sample sentence",
              "旧鞋" not in child_text and "客厅灯坏了好几天" not in child_text,
              "privacy: summaries only")
        check("urgent card uses emergency label", "【紧急】安全求助" in child_text or dev.wait_text("【紧急】安全求助", timeout=5, scroll=True),
              "urgent badge")
        all_stub_text = str(state.reminders) + str(state.events)
        check("stub never received full transcript or private sentence",
              "旧鞋" not in all_stub_text and "客厅灯坏了好几天" not in all_stub_text,
              "backend data has summaries only")

        # 8) child: I05 follow-up on lamp (first card). The first exact '已跟进' is the button
        dev.scroll_top()
        dev.tap_text("已跟进", exact=True, max_scrolls=5)
        deadline = time.time() + 8
        while time.time() < deadline:
            if state.reminders.get(lamp_id, {}).get("status") == "FOLLOWED_UP":
                break
            time.sleep(0.3)
        lamp_after = state.reminders.get(lamp_id)
        urgent_after = state.reminders.get(urgent_id)
        check("I05 follow-up marks only lamp reminder FOLLOWED_UP",
              lamp_after is not None and lamp_after["status"] == "FOLLOWED_UP"
              and urgent_after is not None and urgent_after["status"] == "OPEN",
              f"lamp={lamp_after['status'] if lamp_after else 'missing'} urgent={urgent_after['status'] if urgent_after else 'missing'}")
        check("follow-up status visible in child UI",
              dev.wait_text("已跟进 · 提醒仍保留", timeout=8, scroll=True),
              "followed-up note visible")

        # 9) elder: create another lamp, then RESOLVED with auto target; urgent must stay
        dev.back()
        if not dev.wait_text("小安 V2", timeout=8, to_top=True):
            raise RuntimeError("did not return to role entry")
        dev.scroll_top()
        dev.tap_text("进入老人端", exact=True)
        dev.wait_text("老人端 · 样例上报", timeout=8, to_top=True)
        dev.scroll_top()
        dev.tap_text(ELDER_SAMPLE_LAMP, exact=True)
        wait_until(lambda: any(x["id"] not in (lamp_id, urgent_id) and x["status"] == "OPEN"
                               and x["priority"] == "NORMAL" for x in state.active_items()),
                   label="second lamp created")
        new_lamp = next((x for x in state.active_items()
                        if x["id"] not in (lamp_id, urgent_id)
                        and x["status"] == "OPEN" and x["priority"] == "NORMAL"), None)
        if not new_lamp:
            raise RuntimeError("second normal reminder missing")
        second_lamp_id = new_lamp["id"]
        # target auto-filled with newest CREATED id
        dev.scroll_top()
        check("second CREATED auto-targets reminderId", second_lamp_id in dev.all_text(dev.dump()),
              f"target={second_lamp_id}")
        dev.scroll_top()
        dev.tap_text(ELDER_SAMPLE_RESOLVED, exact=True, max_scrolls=5)
        wait_until(lambda: second_lamp_id not in state.reminders, label="target resolved")
        ok = dev.wait_text("result=RESOLVED", timeout=10, to_top=True)
        check("RESOLVED closes only target lamp and preserves urgent reminder",
              ok and second_lamp_id not in state.reminders and urgent_id in state.reminders
              and state.reminders[urgent_id]["status"] == "OPEN",
              f"removed={second_lamp_id} urgent={urgent_id} still active")

        # 10) elder: one more lamp, then DENY -> REVOKED; urgent still preserved
        dev.scroll_top()
        dev.tap_text(ELDER_SAMPLE_LAMP, exact=True, max_scrolls=5)
        wait_until(lambda: any(x["id"] not in (lamp_id, urgent_id, second_lamp_id)
                               and x["status"] == "OPEN" and x["priority"] == "NORMAL"
                               for x in state.active_items()),
                   label="third lamp created")
        third_lamp = next((x for x in state.active_items()
                           if x["id"] not in (lamp_id, urgent_id, second_lamp_id)
                           and x["status"] == "OPEN" and x["priority"] == "NORMAL"), None)
        if not third_lamp:
            raise RuntimeError("third normal reminder missing")
        third_lamp_id = third_lamp["id"]
        dev.scroll_top()
        dev.tap_text(ELDER_SAMPLE_DENY, exact=True, max_scrolls=5)
        wait_until(lambda: third_lamp_id not in state.reminders, label="target revoked")
        ok = dev.wait_text("result=REVOKED", timeout=10, to_top=True)
        check("DENY revokes only target lamp; urgent reminder still preserved",
              ok and third_lamp_id not in state.reminders and urgent_id in state.reminders
              and state.reminders[urgent_id]["status"] == "OPEN",
              f"removed={third_lamp_id} urgent={urgent_id} still active")

        # 11) child list reflects authoritative I04 after re-entry
        dev.back()
        dev.wait_text("小安 V2", timeout=8, to_top=True)
        dev.scroll_top()
        dev.tap_text("进入子女端", exact=True)
        dev.wait_text("子女端 · 提醒", timeout=8, to_top=True)
        lamp_visible = dev.wait_text(SUMMARY_LAMP, timeout=10, to_top=True)
        dev.scroll_top()
        urgent_visible = dev.wait_text(SUMMARY_URGENT, timeout=10, scroll=True)
        check("child list still shows followed lamp and urgent, without closed/revoked lamps",
              lamp_visible and urgent_visible,
              "urgent + followed lamp remain")
        final_active = state.active_items()
        check("final I04 active set is lamp(FOLLOWED_UP)+urgent(OPEN)",
              len(final_active) == 2
              and any(x["id"] == lamp_id and x["status"] == "FOLLOWED_UP" for x in final_active)
              and any(x["id"] == urgent_id and x["status"] == "OPEN" for x in final_active),
              f"active={[(x['id'], x['status']) for x in final_active]}")

        # 12) sanitized stub request log
        print("INFO | stub requests (sanitized):", flush=True)
        for entry in state.public_log:
            print("  " + f"{entry['method']} {entry['path']} -> {entry['status']} | {entry['note']}", flush=True)

        passed = sum(1 for ok, _, _ in results if ok)
        failed = len(results) - passed
        print(f"SUMMARY pass={passed} fail={failed}", flush=True)
        return 0 if failed == 0 else 1
    except Exception as exc:
        msg = str(exc).replace(dev.serial, "<serial>") if 'dev' in locals() else str(exc)
        print(f"FAIL | exception | {msg[:300]}", flush=True)
        passed = sum(1 for ok, _, _ in results if ok)
        failed = len(results) - passed + 1
        print(f"SUMMARY pass={passed} fail={failed}", flush=True)
        return 1
    finally:
        reverse_remove()
        try:
            dev._run(["shell", "am", "force-stop", PKG], timeout=20)
        except Exception:
            pass
        try:
            server.shutdown()
            server.server_close()
        except Exception:
            pass


if __name__ == "__main__":
    raise SystemExit(main())
