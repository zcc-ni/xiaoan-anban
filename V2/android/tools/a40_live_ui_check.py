#!/usr/bin/env python3
"""A40 / A-r4 无业务数据真机检查（LIVE.md 合规，不调用模型、不注入配置、不造事件、不播放音频）。

范围（按 2026-12-19 10:20 后 A 工单/ LIVE.md）：
- K40 仅运行老人端与角色入口，全程不进入子女端、不切换角色；
- 安装 A-r4、清空旧测试数据（不写入任何 Token/模型配置）；B 后端/模型/样例/合成事件均不使用；
- 验证角色入口、老人端暂停态、缺配置明确提示且不启动、记录空态、设置（凭据栏空白、无样例开关）、
  键盘遮挡/收起、系统返回、字体放大（1.3x）、设置内不误停服务（无服务可停/校验未启动）；
- 真人口述、运行态时长、真实记录/摘要、子女 APK 与 Web 联调均为待验（无真实事件，不伪造）。
"""
from __future__ import annotations

import hashlib
import os
import re
import shutil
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

APK = ANDROID / "artifacts" / "xiaoan-v2-A-r4.apk"
SHA_FILE = Path(str(APK) + ".sha256")
OUT = ANDROID / "evidence" / "a40"


def main() -> int:
    results: list[tuple[bool, str, str]] = []

    def check(name: str, ok: bool, detail: str = "") -> None:
        results.append((ok, name, detail))
        print(f"{'PASS' if ok else 'FAIL'} | {name}" + (f" | {detail}" if detail else ""), flush=True)

    if not APK.exists():
        print("FAIL | A-r4 APK missing")
        return 2
    actual_hash = hashlib.sha256(APK.read_bytes()).hexdigest()
    expected_hash = SHA_FILE.read_text(encoding="ascii").split()[0] if SHA_FILE.exists() else ""
    check("A-r4 APK SHA256 matches artifact manifest", actual_hash == expected_hash, actual_hash[:16] + "...")
    print(f"INFO | apk={APK.name} bytes={APK.stat().st_size} sha256={actual_hash[:16]}... (LIVE mode, no model calls)", flush=True)
    OUT.mkdir(parents=True, exist_ok=True)

    dev = Device()
    print(f"INFO | device model={dev.model} android={dev.android}", flush=True)
    orig_font_scale = None
    try:
        orig_font_scale = dev.shell("settings", "get", "system", "font_scale").strip()
    except Exception:
        pass

    def ui_nodes() -> list[dict]:
        for _ in range(3):
            try:
                dev._run(["shell", "uiautomator", "dump", "/sdcard/a40_live_ui.xml"], timeout=25)
                raw = dev._run(["exec-out", "cat", "/sdcard/a40_live_ui.xml"], timeout=25).stdout
                root = ET.fromstring(raw.decode("utf-8", "replace"))
                out = []
                for node in root.iter("node"):
                    m = re.match(r"\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]", node.attrib.get("bounds", ""))
                    if not m:
                        continue
                    x1, y1, x2, y2 = (int(v) for v in m.groups())
                    out.append({
                        "text": node.attrib.get("text", ""), "desc": node.attrib.get("content-desc", ""),
                        "cls": node.attrib.get("class", ""), "cx": (x1 + x2) // 2, "cy": (y1 + y2) // 2,
                        "x1": x1, "y1": y1, "x2": x2, "y2": y2, "w": x2 - x1, "h": y2 - y1,
                        "focused": node.attrib.get("focused") == "true",
                    })
                return out
            except Exception:
                time.sleep(0.35)
        return []

    def texts(nodes=None) -> str:
        ns = ui_nodes() if nodes is None else nodes
        return "\n".join((n["text"] or n["desc"]) for n in ns if (n["text"] or n["desc"]))

    def wait_text(needle: str, timeout: float = 10.0, scroll: bool = False) -> bool:
        deadline = time.time() + timeout
        while time.time() < deadline:
            if needle in texts():
                return True
            if scroll:
                dev.scroll_down()
            time.sleep(0.3)
        return needle in texts()

    def find_desc(prefix: str) -> dict | None:
        for n in ui_nodes():
            if (n["desc"] or "").startswith(prefix):
                return n
        return None

    def tap_text(label: str, exact: bool = True, scrolls: int = 0) -> bool:
        pos = dev.find(label, exact=exact, max_scrolls=scrolls)
        if not pos:
            return False
        dev._run(["shell", "input", "tap", str(pos[0]), str(pos[1])], timeout=20)
        time.sleep(0.9)
        return True

    def tap_node(n: dict) -> None:
        dev._run(["shell", "input", "tap", str(n["cx"]), str(n["cy"])], timeout=20)
        time.sleep(0.8)

    def scroll_top() -> None:
        dev.scroll_top(10)
        time.sleep(0.35)

    def collect_texts(max_scrolls: int = 12) -> str:
        """Collect visible text across the current ScrollView; restores scroll to top afterwards."""
        scroll_top()
        parts: list[str] = []
        for i in range(max_scrolls + 1):
            t = texts()
            if t:
                parts.append(t)
            if i < max_scrolls:
                dev.scroll_down()
                time.sleep(0.16)
        scroll_top()
        return "\n".join(parts)

    def find_desc_scroll(prefix: str, max_scrolls: int = 12) -> dict | None:
        scroll_top()
        for i in range(max_scrolls + 1):
            n = find_desc(prefix)
            if n:
                return n
            if i < max_scrolls:
                dev.scroll_down()
                time.sleep(0.2)
        return None

    def wait_header(needle: str, timeout: float = 6.0) -> str:
        """Wait for a fixed page header to appear; never blindly sends extra back keys."""
        deadline = time.time() + timeout
        last = ""
        while time.time() < deadline:
            last = texts()
            if needle in last:
                return last
            time.sleep(0.5)
        return last

    def shot(name: str) -> bool:
        raw = dev._run(["exec-out", "screencap", "-p"], timeout=25).stdout
        if raw[:8] == b"\x89PNG\r\n\x1a\n":
            (OUT / name).write_bytes(raw)
            print(f"INFO | screenshot {name} bytes={len(raw)}", flush=True)
            return True
        print(f"INFO | screenshot failed {name}", flush=True)
        return False

    def services_text() -> str:
        return dev.shell("dumpsys", "activity", "services", PKG)

    def install_apk() -> tuple[bool, str]:
        proc = subprocess.Popen([str(ADB), "-s", dev.serial, "install", "-r", str(APK)],
                                stdout=subprocess.PIPE, stderr=subprocess.PIPE)
        deadline = time.time() + 110
        while proc.poll() is None and time.time() < deadline:
            tapped = False
            try:
                for text, bounds, _ in dev.dump():
                    if text in ("继续安装", "仍要安装", "允许安装"):
                        m = BOUNDS_RE.match(bounds)
                        if m:
                            x1, y1, x2, y2 = (int(v) for v in m.groups())
                            dev._run(["shell", "input", "tap", str((x1 + x2) // 2), str((y1 + y2) // 2)], timeout=20)
                            print(f"INFO | MIUI install prompt accepted ({text})", flush=True)
                            tapped = True
                            break
            except Exception:
                pass
            time.sleep(0.7 if tapped else 0.5)
        if proc.poll() is None:
            proc.kill()
            return False, "install timeout"
        out, err = proc.communicate(timeout=20)
        txt = (out + err).decode("utf-8", "replace").replace(dev.serial, "<serial>")
        last = txt.strip().splitlines()[-1] if txt.strip() else "no output"
        return proc.returncode == 0 and "Success" in txt, last[:140]

    try:
        ok, detail = install_apk()
        check("A-r4 APK installed on K40", ok, detail)
        if not ok:
            raise RuntimeError("install failed")
        ver = dev.shell("dumpsys", "package", PKG)
        check("installed package is A-r4 / versionCode 13", "versionName=A-r4" in ver and "versionCode=13" in ver, "A-r4")
        # 清空旧测试数据/旧配置（不写任何凭据或模型配置；不 pm clear 以免撤销持久麦克风授权）
        dev._run(["shell", "am", "force-stop", PKG], timeout=20)
        time.sleep(0.4)
        for sub in ("databases", "files", "shared_prefs", "cache"):
            dev._run(["shell", "run-as", PKG, "rm", "-rf", sub], timeout=20)
        mic_state = [l.strip() for l in ver.splitlines() if "RECORD_AUDIO: granted" in l]
        print(f"INFO | after reset mic permission state: {mic_state[:1]} (kept; not injected)", flush=True)

        # 启动前仅核对运行环境：无服务、无外部请求（不启动后端、不调用模型）
        dev._run(["shell", "am", "start", "-W", "-n", f"{PKG}/.MainActivity"], timeout=40)
        time.sleep(1.1)
        check("role gateway rendered", wait_text("小安 V2", timeout=10) and wait_text("我是老人", timeout=5) and wait_text("我是子女", timeout=5))
        role_text = collect_texts(3)
        check("role gateway: wave brand, two-color title/cards, privacy note, settings secondary link",
              all(x in role_text for x in [
                  "小安在，", "安静守护家。", "完整对话只留在这台手机", "子女端只看摘要，不看全文。",
                  "老人使用", "我是老人", "进入老人端", "家人使用", "我是子女", "进入子女端", "连接设置",
              ]), "01-role-select")
        forbidden = ["样例", "模拟", "Token", "API Key", "GPT", "旧鞋", "客厅灯", "eventId", "reminderId", "canary", "I04", "I05"]
        check("role gateway exposes no credentials/sample/debug/private text", all(x not in role_text for x in forbidden),
              "clean role entry")
        check("K40 stays on role gateway; no role service running", "ElderService" not in services_text() and "ChildService" not in services_text())
        check("screenshot 01 role select", shot("01-role-select.png"))

        # 设置次入口 → 老人端设置（真实模式；无样例开关；凭据栏空白）
        tap_text("连接设置")
        check("connection settings chooser offers elder/child role-isolated entries",
              wait_text("老人端设置", timeout=5) and wait_text("子女端设置", timeout=5))
        tap_text("老人端设置")
        check("elder settings opened from role secondary entry",
              wait_text("老人端 · 连接与模型", timeout=8) and wait_text("服务端地址", timeout=5))
        settings_text = collect_texts(6)
        need_settings = ["局域网后端", "服务端地址", "老人端 Token", "GPT 直连", "Endpoint", "模型 ID", "API Key",
                         "保存设置", "切换角色", "真实模式会把音频发送到所填模型服务处理", "完整逐句记录只保存在这台手机"]
        check("elder settings: grouped form and real-mode notice", all(x in settings_text for x in need_settings),
              "missing=" + ",".join(x for x in need_settings if x not in settings_text))
        check("elder settings: no sample switch/entry and no child token",
              all(x not in settings_text for x in ["样例", "模拟口述", "子女端 Token", "子女端设置"]),
              "sample switch removed")
        # 凭据栏空白：Token/API Key 输入框为空（显示占位提示，而不是已保存值）；不读取/不输出任何真实凭据
        token_node = find_desc_scroll("setupElderToken")
        key_node = find_desc_scroll("setupGptApiKey")
        cred_texts = [(token_node or {}).get("text", "<missing>"), (key_node or {}).get("text", "<missing>")]
        check("elder settings: Token and API Key fields are blank (placeholder only)",
              token_node is not None and key_node is not None
              and all(t in ("", "请输入老人端 Token", "请输入 API Key") for t in cred_texts),
              f"token/key field texts={cred_texts} (placeholder allowed, no saved values)")
        check("elder settings: no token/key values or sample/debug text on screen",
              all(x not in settings_text for x in ["elder-demo-token", "family-demo-token", "canary", "sk-", "CREATED", "eventId"]),
              "credentials blank")
        scroll_top()
        check("screenshot 04 settings (blank credentials)", shot("04-settings.png"))

        # 键盘遮挡：聚焦 Endpoint，键盘弹出，布局可滚动，返回先收起键盘、不离开设置
        ep = find_desc_scroll("setupGptEndpoint")
        kb_ok = False
        if ep:
            tap_node(ep)
            time.sleep(0.9)
            dev._run(["shell", "input", "text", "abc"], timeout=20)  # 非凭据占位输入，不保存
            time.sleep(0.7)
            ime = dev.shell("dumpsys", "input_method")
            nodes_kb = ui_nodes()
            focused = any(n["focused"] for n in nodes_kb)
            kb_ok = ("mInputShown=true" in ime or "mIsInputViewShown=true" in ime or "isInputViewShown=true" in ime) and focused
            check("keyboard opens on Endpoint field with focus; settings header remains visible",
                  kb_ok and "老人端 · 连接与模型" in texts(nodes_kb), "IME shown + focus")
            shot("04b-settings-keyboard.png")
            dev.back()
            time.sleep(0.8)
            check("first system back hides keyboard and stays on settings",
                  "老人端 · 连接与模型" in texts())
        else:
            check("keyboard test: Endpoint field located", False, "setupGptEndpoint not found")
        check("screenshot 04c settings after keyboard", shot("04c-settings-after-keyboard.png"))

        # 返回守护页（内部切页不误停服务；此处未启动服务，仍验证无服务被误启动）
        # 键盘收起后可能仍需一次返回；只在明确仍停留设置页时再补按一次，避免把守护页再次返回成角色入口。
        dev.back()
        guard_text = wait_header("老人端 · 静默守护", timeout=4.0)
        if "老人端 · 连接与模型" in guard_text and "老人端 · 静默守护" not in guard_text:
            time.sleep(0.5)
            dev.back()
            guard_text = wait_header("老人端 · 静默守护", timeout=5.0)
        guard_paused = "老人端 · 静默守护" in guard_text and "小安在等你" in guard_text
        check("system back from settings returns to elder guard page (not role gateway, no service started)",
              guard_paused and "开始守护" in guard_text and "ElderService" not in services_text())
        paused_text = collect_texts(6)
        need_paused = ["小安在等你", "守护已暂停", "随时可以开始", "点一下，开始守护", "开始守护",
                       "真实模式 · 语音守护", "音频会发送到所填模型服务处理", "完整记录只保存在这台手机",
                       "本机最近记录", "还没有本机记录", "查看全部", "守护", "记录", "设置"]
        check("elder guard paused: dark card off-state text, single start button, real-mode notice, empty recent",
              all(x in paused_text for x in need_paused) and "已守护" not in paused_text and "暂停守护" not in paused_text,
              "missing=" + ",".join(x for x in need_paused if x not in paused_text))
        check("elder guard removes samples: no sample buttons/switch or debug readouts",
              all(x not in paused_text for x in ["样例", "模拟口述", "模拟", "样例模式", "状态：", "模式：", "最近结果：", "eventId", "reminderId"]),
              "no sample/debug UI")
        check("elder guard shows explicit missing-config warning (no fake running)",
              "开始前还需完成" in paused_text and "设置" in paused_text and "ElderService" not in services_text(),
              "config gate visible")
        scroll_top()
        check("screenshot 02 elder paused (missing config, no samples)", shot("02-elder-paused.png"))

        # 缺配置点开始守护：不得启动录音/服务、不得调用模型；保持明确提示
        scroll_top()
        tap_text("开始守护")
        time.sleep(1.2)
        after_tap = collect_texts(4)
        check("tap start with incomplete config does NOT start ElderService/mic/model",
              "ElderService" not in services_text() and "开始守护" in after_tap and "开始前还需完成" in after_tap,
              "config gate blocks start")
        scroll_top()
        shot("02c-start-blocked-missing-config.png")

        # 记录页（空态，无预填记录）
        scroll_top()
        check("bottom nav records tab located", tap_text("记录"))
        check("records page opened", wait_text("老人端 · 本机记录", timeout=8) and wait_text("说过的话，", timeout=4))
        timeline_text = collect_texts(4)
        need_timeline = ["仅本机", "完整文字只保存在这台手机，不会上传给后端，也不会发给子女。", "共 0 段",
                         "还没有本机记录", "开始守护后，说过的话会按时间显示在这里。"]
        check("timeline empty state: privacy banner, 0 count, no prefilled records",
              all(x in timeline_text for x in need_timeline) and all(x not in timeline_text for x in ["旧鞋", "客厅灯坏", "已上报", "模型失败"]),
              "no prefilled/preloaded records")
        check("tab switch to records does not start any service", "ElderService" not in services_text())
        scroll_top()
        check("screenshot 03 timeline empty", shot("03-timeline-empty.png"))

        # 系统返回：记录 → 守护（内部），再次返回守护 → 角色入口；均不启动服务
        dev.back()
        guard_back = wait_header("老人端 · 静默守护", timeout=8.0)
        if "老人端 · 本机记录" in guard_back and "老人端 · 静默守护" not in guard_back:
            time.sleep(0.6)
            dev.back()
            guard_back = wait_header("老人端 · 静默守护", timeout=6.0)
        check("system back from records returns to guard page", "小安在等你" in guard_back and "开始守护" in guard_back)
        dev.back()
        time.sleep(1.2)
        check("system back from guard returns to role gateway without residual service",
              wait_text("小安 V2", timeout=8) and "ElderService" not in services_text() and "ChildService" not in services_text())
        check("role gateway after back stays clean", all(x not in texts() for x in forbidden))

        # 字体放大 1.3x（不产生业务数据）：角色入口、守护、记录、设置仍可用；结束后恢复
        try:
            dev.shell("settings", "put", "system", "font_scale", "1.3")
            time.sleep(1.2)
            dev._run(["shell", "am", "start", "-W", "-n", f"{PKG}/.MainActivity"], timeout=40)
            time.sleep(1.1)
            big_role = collect_texts(6)
            role_big_ok = all(x in big_role for x in ["小安在，", "我是老人", "进入老人端", "我是子女", "进入子女端"])
            check("font 1.3x: role gateway critical card text/CTAs visible (scrollable)", role_big_ok, "role title/cards")
            scroll_top()
            shot("09-role-font-large.png")
            tap_text("进入老人端")
            time.sleep(0.9)
            big_elder = collect_texts(7)
            elder_big_ok = all(x in big_elder for x in ["小安在等你", "开始守护", "守护已暂停", "开始前还需完成"])
            check("font 1.3x: elder guard critical status/start/warning visible (scrollable)", elder_big_ok, "elder paused")
            scroll_top()
            shot("09b-elder-font-large.png")
            # 底部导航在放大字体下仍可点击切换
            if tap_text("记录"):
                check("font 1.3x: records tab reachable", wait_text("老人端 · 本机记录", timeout=6))
            else:
                check("font 1.3x: records tab reachable", False, "records tab not found")
            scroll_top()
            if tap_text("设置"):
                check("font 1.3x: settings tab reachable", wait_text("老人端 · 连接与模型", timeout=6))
                big_settings = collect_texts(7)
                check("font 1.3x: save button and blank credentials accessible",
                      "保存设置" in big_settings and "服务端地址" in big_settings and "API Key" in big_settings)
                scroll_top()
                shot("09c-settings-font-large.png")
            else:
                check("font 1.3x: settings tab reachable", False, "settings tab not found")
        finally:
            try:
                if orig_font_scale and orig_font_scale not in ("null", ""):
                    dev.shell("settings", "put", "system", "font_scale", orig_font_scale)
                else:
                    dev.shell("settings", "delete", "system", "font_scale")
            except Exception:
                pass
            time.sleep(1.0)

        # 子端 APK / 真人口述相关项本轮不伪造：只记录待验
        print("INFO | pending (LIVE.md; not faked): real-person speech capture/transcript/reminder, "
              "running-state screenshots, child APK screens 05/06/07, Web same-ID follow-up, lockscreen notifications", flush=True)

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
        try:
            if orig_font_scale and orig_font_scale not in ("null", ""):
                dev.shell("settings", "put", "system", "font_scale", orig_font_scale)
            else:
                dev.shell("settings", "delete", "system", "font_scale")
        except Exception:
            pass
        try:
            dev._run(["shell", "am", "force-stop", PKG], timeout=20)
        except Exception:
            pass
        print("INFO | cleanup complete; no backend/model/event/config injection used", flush=True)


if __name__ == "__main__":
    raise SystemExit(main())
