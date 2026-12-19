#!/usr/bin/env python3
"""A50 派次 2：K40 办事页 1.3x 字号首屏/滚动截图 + 名称可见几何检查；不启动守护/不调用模型/不改数据。"""
from __future__ import annotations

import re
import sys
import time
import xml.etree.ElementTree as ET
from pathlib import Path

HERE = Path(__file__).resolve().parent
ANDROID = HERE.parent
sys.path.insert(0, str(HERE))
from device_a10_test import Device, PKG  # noqa: E402

OUT_TOP = ANDROID / "evidence" / "a50-elder-active-font-large-top.png"
OUT_BOTTOM = ANDROID / "evidence" / "a50-elder-active-font-large-bottom.png"


def main() -> int:
    dev = Device()
    orig = dev.shell("settings", "get", "system", "font_scale").strip() or "1.0"
    results = []

    def check(name: str, ok: bool, detail: str = "") -> None:
        results.append(ok)
        print(("PASS" if ok else "FAIL") + " | " + name + (" | " + detail if detail else ""), flush=True)

    def nodes() -> list[dict]:
        for _ in range(3):
            try:
                dev._run(["shell", "uiautomator", "dump", "/sdcard/a50f.xml"], timeout=25)
                raw = dev._run(["exec-out", "cat", "/sdcard/a50f.xml"], timeout=25).stdout
                root = ET.fromstring(raw.decode("utf-8", "replace"))
                out = []
                for n in root.iter("node"):
                    m = re.match(r"\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]", n.attrib.get("bounds", ""))
                    if not m:
                        continue
                    x1, y1, x2, y2 = (int(v) for v in m.groups())
                    out.append({"text": n.attrib.get("text", ""), "desc": n.attrib.get("content-desc", ""),
                                "x1": x1, "y1": y1, "x2": x2, "y2": y2, "w": x2 - x1, "h": y2 - y1,
                                "cy": (y1 + y2) // 2})
                return out
            except Exception:
                time.sleep(0.3)
        return []

    def texts() -> str:
        return "\n".join((n["text"] or n["desc"]) for n in nodes() if (n["text"] or n["desc"]))

    def shot(path: Path) -> bool:
        raw = dev._run(["exec-out", "screencap", "-p"], timeout=25).stdout
        if raw[:8] == b"\x89PNG\r\n\x1a\n":
            path.write_bytes(raw)
            print(f"INFO | screenshot {path.name} bytes={len(raw)}", flush=True)
            return True
        return False

    def name_ok(ns: list[dict], names: list[str]) -> tuple[bool, str]:
        sw = dev.width
        ok = True
        msgs = []
        notices = [n for n in ns if n["text"] == "暂未开放" and n["w"] > 0 and n["h"] > 0]
        for nm in names:
            tn = next((n for n in ns if n["text"] == nm and n["w"] > 80 and n["h"] > 20 and n["x2"] <= sw), None)
            if tn is None:
                ok = False
                msgs.append(nm + ":missing_or_zero_width")
                continue
            near = [n for n in notices if abs(n["cy"] - tn["cy"]) <= max(70, tn["h"])]
            if not near:
                ok = False
                msgs.append(nm + ":no_notice")
                continue
            nt = min(near, key=lambda x: abs(x["x1"] - tn["x2"]))
            if nt["w"] > sw * 0.45 or nt["x1"] < tn["x2"] - 2:
                ok = False
                msgs.append(f"{nm}:bad_notice(w={nt['w']},title_right={tn['x2']},notice_left={nt['x1']})")
            else:
                msgs.append(f"{nm}:title_w={tn['w']},notice_w={nt['w']}")
        if any(n["w"] > sw * 0.45 for n in notices):
            ok = False
            msgs.append("wide_notice")
        return ok, "; ".join(msgs)

    try:
        check("font-scale precondition: A-r7 installed", "versionName=A-r7" in dev.shell("dumpsys", "package", PKG))
        check("test config still cleared; history intact", dev._run(["shell", "run-as", PKG, "ls", "shared_prefs"], timeout=20).stdout.decode().strip() == "", "prefs empty")
        dev.shell("settings", "put", "system", "font_scale", "1.3")
        time.sleep(1.2)
        dev._run(["shell", "am", "force-stop", PKG], timeout=20)
        time.sleep(0.4)
        dev._run(["shell", "am", "start", "-W", "-n", f"{PKG}/.MainActivity"], timeout=40)
        time.sleep(1.2)
        if "进入老人端" in texts():
            pos = dev.find("进入老人端", exact=True, max_scrolls=4)
            if pos:
                dev._run(["shell", "input", "tap", str(pos[0]), str(pos[1])], timeout=20)
                time.sleep(1.2)
        pos = dev.find("办事", exact=True, max_scrolls=4)
        if pos:
            dev._run(["shell", "input", "tap", str(pos[0]), str(pos[1])], timeout=20)
            time.sleep(1.0)
        top_ns = nodes()
        top_t = texts()
        check("1.3x first screen shows entry/status", all(x in top_t for x in ["今天想办什么？", "打给小安", "麦克风未开启"]), "top")
        check("screenshot 1.3x first screen", shot(OUT_TOP))
        top_names = [n for n in ["帮我选东西", "谁能帮我", "最近办过的事"] if any(x["text"] == n and x["w"] > 80 for x in top_ns)]
        top_ok = True
        top_detail = "visible=" + ",".join(top_names)
        if top_names:
            top_ok, d = name_ok(top_ns, top_names)
            top_detail += "; " + d
        check("1.3x first screen visible service titles readable and notice not full-width", top_ok, top_detail)

        # scroll to bottom in steps, collecting all visible names (some may already fit first screen)
        seen: dict[str, tuple[bool, str]] = {}
        for _ in range(4):
            ns = nodes()
            names_here = [n for n in ["帮我选东西", "谁能帮我", "最近办过的事"] if any(x["text"] == n and x["w"] > 80 for x in ns)]
            ok_here, d_here = name_ok(ns, names_here) if names_here else (True, "no names in viewport")
            for n in names_here:
                seen[n] = (ok_here, d_here)
            t = texts()
            if "以上入口暂未接入" in t:
                break
            dev.scroll_down()
            time.sleep(0.5)
        bottom_t = texts()
        check("1.3x bottom shows last service name and no-access note", "最近办过的事" in bottom_t and "以上入口暂未接入" in bottom_t, "bottom")
        check("screenshot 1.3x scrolled bottom", shot(OUT_BOTTOM))
        all_ok = all(seen.get(n, (False, "not visible"))[0] for n in ["帮我选东西", "谁能帮我", "最近办过的事"])
        check("1.3x all three service names readable at some viewport with non-wide notice",
              all_ok, "; ".join(f"{n}={seen.get(n, ('missing',''))[1]}" for n in ["帮我选东西", "谁能帮我", "最近办过的事"]))
        tabs = bottom_t
        check("1.3x four tabs still visible", all(x in tabs for x in ["办事", "守护", "记录", "设置"]), "tabs")
        check("1.3x no guard service started", "ElderService" not in dev.shell("dumpsys", "activity", "services", PKG))
        passed = sum(1 for x in results if x)
        print(f"SUMMARY pass={passed} fail={len(results) - passed}", flush=True)
        return 0 if passed == len(results) else 1
    except Exception as exc:
        print("FAIL | exception | " + str(exc)[:220], flush=True)
        return 1
    finally:
        try:
            dev.shell("settings", "put", "system", "font_scale", orig if orig not in ("", "null") else "1.0")
            time.sleep(0.8)
            dev._run(["shell", "am", "force-stop", PKG], timeout=20)
            time.sleep(0.4)
            dev._run(["shell", "am", "start", "-W", "-n", f"{PKG}/.MainActivity"], timeout=40)
            time.sleep(1.1)
            t = texts()
            if "进入老人端" in t:
                p = dev.find("进入老人端", exact=True, max_scrolls=4)
                if p:
                    dev._run(["shell", "input", "tap", str(p[0]), str(p[1])], timeout=20)
                    time.sleep(1.1)
            p = dev.find("办事", exact=True, max_scrolls=4)
            if p:
                dev._run(["shell", "input", "tap", str(p[0]), str(p[1])], timeout=20)
                time.sleep(0.8)
            print("INFO | restored font scale=" + dev.shell("settings", "get", "system", "font_scale").strip() + "; K40 left on 办事 entry", flush=True)
        except Exception:
            pass
        print("INFO | font check: no service/model/API/config/data change; no child role switch", flush=True)


if __name__ == "__main__":
    raise SystemExit(main())
