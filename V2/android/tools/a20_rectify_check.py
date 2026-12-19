#!/usr/bin/env python3
"""A20/3 整改非业务检查：仅安装 A-r5 升级、核对版本/历史失败记录保留/无服务无配置；不调用模型、不清数据、不新增业务记录。"""
from __future__ import annotations

import hashlib
import subprocess
import sys
import time
from pathlib import Path

HERE = Path(__file__).resolve().parent
ANDROID = HERE.parent
sys.path.insert(0, str(HERE))
from device_a10_test import ADB, BOUNDS_RE, Device, PKG  # noqa: E402

APK = ANDROID / "artifacts" / "xiaoan-v2-A-r5.apk"
SHA_FILE = Path(str(APK) + ".sha256")
OUT = ANDROID / "evidence" / "a20-rectify-A-r5-history.png"


def main() -> int:
    results: list[tuple[bool, str, str]] = []

    def check(name: str, ok: bool, detail: str = "") -> None:
        results.append((ok, name, detail))
        print(f"{'PASS' if ok else 'FAIL'} | {name}" + (f" | {detail}" if detail else ""), flush=True)

    actual = hashlib.sha256(APK.read_bytes()).hexdigest()
    expected = SHA_FILE.read_text(encoding="ascii").split()[0] if SHA_FILE.exists() else ""
    check("A-r5 APK SHA matches manifest", actual == expected, actual[:16] + "...")
    dev = Device()
    print(f"INFO | device model={dev.model} android={dev.android}", flush=True)

    def install() -> tuple[bool, str]:
        proc = subprocess.Popen([str(ADB), "-s", dev.serial, "install", "-r", str(APK)],
                                stdout=subprocess.PIPE, stderr=subprocess.PIPE)
        deadline = time.time() + 110
        while proc.poll() is None and time.time() < deadline:
            try:
                for text, bounds, _ in dev.dump():
                    if text in ("继续安装", "仍要安装", "允许安装"):
                        m = BOUNDS_RE.match(bounds)
                        if m:
                            x1, y1, x2, y2 = (int(v) for v in m.groups())
                            dev._run(["shell", "input", "tap", str((x1 + x2) // 2), str((y1 + y2) // 2)], timeout=20)
                            print(f"INFO | MIUI install prompt accepted ({text})", flush=True)
                            break
            except Exception:
                pass
            time.sleep(0.7)
        if proc.poll() is None:
            proc.kill(); return False, "install timeout"
        out, err = proc.communicate(timeout=20)
        txt = (out + err).decode("utf-8", "replace").replace(dev.serial, "<serial>")
        return proc.returncode == 0 and "Success" in txt, (txt.strip().splitlines()[-1] if txt.strip() else "no output")[:140]

    try:
        ok, detail = install()
        check("A-r5 installed as in-place upgrade (data preserved)", ok, detail)
        if not ok:
            raise RuntimeError("install failed")
        ver = dev.shell("dumpsys", "package", PKG)
        check("installed package is A-r5 / versionCode 14", "versionName=A-r5" in ver and "versionCode=14" in ver, "A-r5")
        prefs = dev._run(["shell", "run-as", PKG, "ls", "shared_prefs"], timeout=20).stdout.decode("utf-8", "replace").strip()
        check("real-model test config remains cleared (no prefs; no accidental model readiness)", prefs == "", f"shared_prefs={prefs!r}")
        # launch and enter elder paused (no start/no model)
        dev._run(["shell", "am", "start", "-W", "-n", f"{PKG}/.MainActivity"], timeout=40)
        time.sleep(1.2)
        t = dev.all_text(dev.dump())
        if "进入老人端" in t:
            pos = dev.find("进入老人端", exact=True, max_scrolls=4)
            if pos:
                dev._run(["shell", "input", "tap", str(pos[0]), str(pos[1])], timeout=20)
                time.sleep(1.2)
        t = dev.all_text(dev.dump())
        check("elder guard paused with missing-config warning (no service running)",
              "守护已暂停" in t and "开始前还需完成" in t and "ElderService" not in dev.shell("dumpsys", "activity", "services", PKG),
              "paused, config gate")
        check("recent failure records preserved after upgrade",
              ("未收到音频" in t) or ("未提供音频" in t), "recent placeholder failure text present")
        pos = dev.find("记录", exact=True, max_scrolls=4)
        if pos:
            dev._run(["shell", "input", "tap", str(pos[0]), str(pos[1])], timeout=20)
            time.sleep(1.0)
            tl = dev.all_text(dev.dump())
            check("timeline preserved 7 historical failure segments",
                  "共 7 段" in tl and "未生成提醒" in tl, "共 7 段 / 未生成提醒")
            raw = dev._run(["exec-out", "screencap", "-p"], timeout=25).stdout
            if raw[:8] == b"\x89PNG\r\n\x1a\n":
                OUT.write_bytes(raw)
                print(f"INFO | screenshot {OUT.name} bytes={len(raw)}", flush=True)
            dev.back(); time.sleep(.8)
        else:
            check("timeline preserved 7 historical failure segments", False, "records tab not found")
        t2 = dev.all_text(dev.dump())
        check("K40 left paused (not running); A did not start/stop guard",
              "开始守护" in t2 and "ElderService" not in dev.shell("dumpsys", "activity", "services", PKG),
              "guard paused")
        passed = sum(1 for ok, _, _ in results if ok)
        print(f"SUMMARY pass={passed} fail={len(results) - passed}", flush=True)
        return 0 if passed == len(results) else 1
    except Exception as exc:
        print("FAIL | exception | " + str(exc).replace(dev.serial, "<serial>")[:300], flush=True)
        return 1
    finally:
        print("INFO | no model calls / no audio / no config change / no data clear in this check", flush=True)


if __name__ == "__main__":
    raise SystemExit(main())
