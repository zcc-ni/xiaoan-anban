#!/usr/bin/env python3
"""A50 / A-r6 非业务真机检查（K40 老人端“办事”入口）。

只做：原地升级 A-r6、保留历史/数据、打开“办事”页、检查禁用语义与点击无副作用、检查记录/设置/返回仍可达、截图；
不启动守护、不读取/播放音频、不调用模型、不注入配置、不切子女角色、不造事件、不新增业务数据。
"""
from __future__ import annotations

import hashlib
import re
import sqlite3
import subprocess
import sys
import tempfile
import time
import xml.etree.ElementTree as ET
from pathlib import Path

HERE = Path(__file__).resolve().parent
ANDROID = HERE.parent
sys.path.insert(0, str(HERE))
from device_a10_test import ADB, BOUNDS_RE, Device, PKG  # noqa: E402

APK = ANDROID / "artifacts" / "xiaoan-v2-A-r7.apk"
SHA_FILE = Path(str(APK) + ".sha256")
OUT = ANDROID / "evidence" / "a50-elder-active-entry.png"
OUT_BOTTOM = ANDROID / "evidence" / "a50-elder-active-entry-bottom.png"
DB_COPY = Path(tempfile.gettempdir()) / "a50-check.db"


def main() -> int:
    results: list[tuple[bool, str, str]] = []

    def check(name: str, ok: bool, detail: str = "") -> None:
        results.append((ok, name, detail))
        print(f"{'PASS' if ok else 'FAIL'} | {name}" + (f" | {detail}" if detail else ""), flush=True)

    actual = hashlib.sha256(APK.read_bytes()).hexdigest()
    expected = SHA_FILE.read_text(encoding="ascii").split()[0] if SHA_FILE.exists() else ""
    check("A-r7 APK SHA matches manifest", actual == expected, actual[:16] + "...")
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

    def xml_nodes() -> list[dict]:
        for _ in range(3):
            try:
                dev._run(["shell", "uiautomator", "dump", "/sdcard/a50.xml"], timeout=25)
                raw = dev._run(["exec-out", "cat", "/sdcard/a50.xml"], timeout=25).stdout
                root = ET.fromstring(raw.decode("utf-8", "replace"))
                out = []
                for n in root.iter("node"):
                    b = n.attrib.get("bounds", "")
                    m = re.match(r"\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]", b)
                    if not m:
                        continue
                    x1, y1, x2, y2 = (int(v) for v in m.groups())
                    out.append({
                        "text": n.attrib.get("text", ""), "desc": n.attrib.get("content-desc", ""),
                        "enabled": n.attrib.get("enabled"), "clickable": n.attrib.get("clickable"),
                        "focused": n.attrib.get("focused"), "cx": (x1 + x2) // 2, "cy": (y1 + y2) // 2,
                        "x1": x1, "y1": y1, "x2": x2, "y2": y2, "w": x2 - x1, "h": y2 - y1,
                    })
                return out
            except Exception:
                time.sleep(0.3)
        return []

    def texts(nodes=None) -> str:
        ns = xml_nodes() if nodes is None else nodes
        return "\n".join((n["text"] or n["desc"]) for n in ns if (n["text"] or n["desc"]))

    def tap_text(label: str) -> bool:
        pos = dev.find(label, exact=True, max_scrolls=3)
        if not pos:
            return False
        dev._run(["shell", "input", "tap", str(pos[0]), str(pos[1])], timeout=20)
        time.sleep(0.9)
        return True

    def service_running() -> bool:
        return "ElderService" in dev.shell("dumpsys", "activity", "services", PKG)

    def segments() -> int:
        raw = dev._run(["exec-out", "run-as", PKG, "cat", "databases/xiaoan_v2.db"], timeout=20).stdout
        if not raw.startswith(b"SQLite format 3"):
            return -1
        DB_COPY.write_bytes(raw)
        try:
            con = sqlite3.connect(str(DB_COPY))
            n = con.execute("select count(*) from segments").fetchone()[0]
            con.close()
            return int(n)
        except Exception:
            return -1

    try:
        ok, detail = install()
        check("A-r7 installed as in-place upgrade (data preserved)", ok, detail)
        if not ok:
            raise RuntimeError("install failed")
        ver = dev.shell("dumpsys", "package", PKG)
        check("installed package is A-r7 / versionCode 16", "versionName=A-r7" in ver and "versionCode=16" in ver, "A-r7")
        prefs = dev._run(["shell", "run-as", PKG, "ls", "shared_prefs"], timeout=20).stdout.decode("utf-8", "replace").strip()
        check("test config still cleared (no model readiness; no side effects)", prefs == "", f"shared_prefs={prefs!r}")
        before_segments = segments()
        check("history preserved before check", before_segments == 7, f"segments={before_segments}")
        check("no guard service running before", not service_running())

        dev._run(["shell", "am", "start", "-W", "-n", f"{PKG}/.MainActivity"], timeout=40)
        time.sleep(1.2)
        t0 = texts()
        if "进入老人端" in t0:
            pos = dev.find("进入老人端", exact=True, max_scrolls=4)
            if pos:
                dev._run(["shell", "input", "tap", str(pos[0]), str(pos[1])], timeout=20)
                time.sleep(1.2)
        guard = texts()
        check("elder enters on guard paused page with missing-config warning", "守护已暂停" in guard and "开始前还需完成" in guard, "guard default")
        check("4 primary tabs present (办事/守护/记录/设置)", all(x in guard for x in ["办事", "守护", "记录", "设置"]), "four tabs")
        check("open 办事 tab", tap_text("办事"))
        t = texts()
        check("办事 page header and title shown", "老人端 · 主动服务" in t and "办事" in t and "今天想办什么？" in t, "active entry")
        need = ["打给小安", "应用内 AI 语音助手", "暂未开放", "常用服务", "帮我选东西", "谁能帮我", "麦克风未开启"]
        check("办事 page top entry vocabulary and real inactive status", all(x in t for x in need), "missing=" + ",".join(x for x in need if x not in t))
        check("no fake call/running controls or history read on 办事 page",
              all(x not in t for x in ["正在采集", "通话中", "拨号", "共 7 段", "未生成提醒", "已守护"]), "inactive/no history")
        check("disabled taps precondition: no service, config still empty, history unchanged",
              (not service_running()) and segments() == 7, "no start/no capture")

        nodes_top = xml_nodes()
        disabled_top = [n for n in nodes_top if "暂未开放，当前不可用" in (n["desc"] or "")]
        sw = dev.width
        # A50 派次 2：名称必须真实可见（非 0 宽/裁切），禁用标记不得占满整行；同时保留禁用语义。
        def visible_name(nodes: list[dict], name: str) -> dict | None:
            for n in nodes:
                if n["text"] == name and n["w"] > 80 and n["h"] > 20 and n["x1"] >= 0 and n["x2"] <= sw:
                    return n
            return None

        def name_and_notice_ok(nodes: list[dict], names: list[str]) -> tuple[bool, str]:
            msgs = []
            ok = True
            notices = [n for n in nodes if n["text"] == "暂未开放" and n["w"] > 0 and n["h"] > 0]
            for nm in names:
                tn = visible_name(nodes, nm)
                if tn is None:
                    ok = False
                    msgs.append(nm + ":missing_or_zero_width")
                    continue
                # 与同一垂直带的禁用标记并排；标记宽度必须明显小于整行，不得把名称挤没
                same_row = [x for x in notices if abs((x["cy"]) - tn["cy"]) <= max(60, tn["h"])]
                if not same_row:
                    ok = False
                    msgs.append(nm + ":no_notice")
                    continue
                nt = min(same_row, key=lambda x: abs(x["x1"] - tn["x2"]))
                if nt["w"] > sw * 0.45 or nt["x1"] < tn["x2"] - 2:
                    ok = False
                    msgs.append(f"{nm}:bad_notice(w={nt['w']},title_right={tn['x2']},notice_left={nt['x1']})")
                else:
                    msgs.append(f"{nm}:title_w={tn['w']},notice_w={nt['w']}")
            bad_wide_notices = [n for n in notices if n["w"] > sw * 0.45]
            if bad_wide_notices:
                ok = False
                msgs.append("wide_notice_count=" + str(len(bad_wide_notices)))
            return ok, "; ".join(msgs)

        ok_top, detail_top = name_and_notice_ok(nodes_top, ["帮我选东西", "谁能帮我"])
        check("normal font: top visible service names readable and notice not full-width", ok_top, detail_top)
        check("top viewport unopened entries are enabled=false and clickable=false",
              len(disabled_top) >= 3 and all(n["enabled"] == "false" and n["clickable"] == "false" for n in disabled_top),
              f"top_disabled={len(disabled_top)} semantics={[(n['enabled'], n['clickable']) for n in disabled_top][:4]}")
        shot_ok = False
        raw = dev._run(["exec-out", "screencap", "-p"], timeout=25).stdout
        if raw[:8] == b"\x89PNG\r\n\x1a\n":
            OUT.write_bytes(raw)
            shot_ok = True
            print(f"INFO | screenshot {OUT.name} bytes={len(raw)}", flush=True)
        check("screenshot 办事 entry (top)", shot_ok)

        def tap_disabled_no_side_effect(entries: list[dict], baseline_text: set[str]) -> bool:
            for n in entries:
                dev._run(["shell", "input", "tap", str(n["cx"]), str(n["cy"])], timeout=20)
                time.sleep(0.6)
                after_nodes = xml_nodes()
                after_text = set(x for x in texts(after_nodes).split("\n") if x.strip())
                if service_running() or after_text != baseline_text or segments() != 7:
                    return False
                top = dev.shell("dumpsys", "activity", "activities")
                if "topResumedActivity" in top and f"{PKG}/.ElderActivity" not in top:
                    return False
            return True

        side_effect_top = not tap_disabled_no_side_effect(disabled_top, set(x for x in t.split("\n") if x.strip()))
        # 常用服务第 3 项可能位于首屏下方：滚动后检查禁用语义并点击，防止只测到可见前两项
        dev.scroll_down()
        time.sleep(0.6)
        t_bottom = texts()
        nodes_bottom = xml_nodes()
        disabled_bottom = [n for n in nodes_bottom if "暂未开放，当前不可用" in (n["desc"] or "")]
        all_labels = [n["desc"] for n in disabled_top + disabled_bottom]
        check("办事 page bottom service entry and no-access note visible",
              "最近办过的事" in t_bottom and "暂未开放" in t_bottom and "以上入口暂未接入" in t_bottom,
              "scrolled bottom")
        ok_bottom, detail_bottom = name_and_notice_ok(nodes_bottom, ["最近办过的事"])
        check("normal font: bottom visible service name readable and notice not full-width", ok_bottom, detail_bottom)
        check("all four unopened entries expose disabled screen-reader semantics",
              any("打给小安" in x for x in all_labels) and any("帮我选东西" in x for x in all_labels)
              and any("谁能帮我" in x for x in all_labels) and any("最近办过的事" in x for x in all_labels),
              f"disabled_labels={len(all_labels)}")
        check("bottom unopened entry (最近办过的事) is enabled=false and clickable=false",
              any("最近办过的事" in (n["desc"] or "") for n in disabled_bottom)
              and all(n["enabled"] == "false" and n["clickable"] == "false" for n in disabled_bottom),
              f"bottom_disabled={len(disabled_bottom)}")
        raw_b = dev._run(["exec-out", "screencap", "-p"], timeout=25).stdout
        if raw_b[:8] == b"\x89PNG\r\n\x1a\n":
            OUT_BOTTOM.write_bytes(raw_b)
            print(f"INFO | screenshot {OUT_BOTTOM.name} bytes={len(raw_b)}", flush=True)
        side_effect_bottom = not tap_disabled_no_side_effect(disabled_bottom, set(x for x in t_bottom.split("\n") if x.strip()))
        check("tapping each unopened entry has no side effects (no service/dialog/page/data/network path)",
              (not side_effect_top) and (not side_effect_bottom), "all 4 disabled entries tapped; screen/service/data unchanged")
        check("no guard/mic/service started and no new segments after taps",
              (not service_running()) and segments() == 7 and "麦克风未开启" in t, "no capture")

        # keep original navigation reachable
        check("记录 tab reachable from 办事", tap_text("记录") and "共 7 段" in texts() and "未生成提醒" in texts())
        check("设置 tab reachable from 记录", tap_text("设置") and "老人端 · 连接与模型" in texts())
        check("办事 tab reachable again from 设置", tap_text("办事"))
        dev.scroll_top(4)
        time.sleep(0.4)
        check("办事 page reopened (top) from 设置", "今天想办什么？" in texts() and "麦克风未开启" in texts())
        dev.back(); time.sleep(0.9)
        g2 = texts()
        check("system back from 办事 returns to guard page", "老人端 · 静默守护" in g2 and "开始守护" in g2)
        check("back to 办事 for final entry state", tap_text("办事"))
        dev.scroll_top(4)
        time.sleep(0.4)
        check("final state paused/no service/no config/data intact",
              (not service_running()) and segments() == 7 and "麦克风未开启" in texts(), "left on 办事 entry")
        passed = sum(1 for ok, _, _ in results if ok)
        print(f"SUMMARY pass={passed} fail={len(results) - passed}", flush=True)
        return 0 if passed == len(results) else 1
    except Exception as exc:
        print("FAIL | exception | " + str(exc).replace(dev.serial, "<serial>")[:300], flush=True)
        return 1
    finally:
        print("INFO | A50 check: no guard start, no audio, no model/API call, no config/data edit, no child role switch", flush=True)


if __name__ == "__main__":
    raise SystemExit(main())
