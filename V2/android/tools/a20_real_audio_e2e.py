#!/usr/bin/env python3
"""A20 真实音频链路真机自测（A-r2）：真实麦克风 + VAD 切段 + 临时 WAV + 本机假 GPT 端点 + 真实 B 后端 + 本机记录/清理/锁屏。

重要：GPT 端点为本机 fake GPT（不是真实 GPT-6.3；真实模型凭据缺失，按 QA 标明阻塞）；
音频由手机音乐播放器真实发声，由手机麦克风真实采集；仅用合成音与合成字段。
不打印 Token、设备序列号或真实语音。
"""
from __future__ import annotations

import json
import os
import shutil
import sqlite3
import subprocess
import sys
import tempfile
import threading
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
from fake_gpt_server import make_server as make_fake_gpt  # noqa: E402

APK = ANDROID / "artifacts" / "xiaoan-v2-A-r2.apk"
SHA_FILE = Path(str(APK) + ".sha256")
BACKEND_SERVER = V2 / "backend" / "server.py"
LOCAL_WAV = Path.home() / "Documents/deepseek-harness/default-workspace/.tools/tmp/a20-audio/repair.wav"
ELDER_TOKEN = "elder-demo-token"
FAMILY_TOKEN = "family-demo-token"
DEVICE_PIN = os.environ.get("XIAOAN_PIN", "")  # runtime only for lockscreen test; never logged/written
LAMP_SUMMARY = "家里可能需要修灯，方便时联系确认。"
URGENT_SUMMARY = "老人端检测到可能的安全求助，请立即联系确认。"


def main() -> int:
    results: list[tuple[bool, str, str]] = []

    def check(name: str, ok: bool, detail: str = "") -> None:
        results.append((ok, name, detail))
        print(f"{'PASS' if ok else 'FAIL'} | {name}" + (f" | {detail}" if detail else ""), flush=True)

    if not APK.exists() or not BACKEND_SERVER.exists() or not LOCAL_WAV.exists():
        print("FAIL | missing APK/backend/local synthetic WAV")
        return 2
    actual_hash = __import__("hashlib").sha256(APK.read_bytes()).hexdigest()
    expected_hash = SHA_FILE.read_text(encoding="ascii").split()[0] if SHA_FILE.exists() else ""
    check("A-r2 APK SHA256 matches manifest", actual_hash == expected_hash, actual_hash[:16] + "...")
    print(f"INFO | apk={APK.name} bytes={APK.stat().st_size} sha256={actual_hash[:16]}...", flush=True)

    dev = Device()
    print(f"INFO | device model={dev.model} android={dev.android}", flush=True)
    backend_port = free_port(18400)
    fake_gpt_port = free_port(18500)
    data_dir = tempfile.mkdtemp(prefix="a20-real-backend-")
    backend = None
    fake_srv, fake_state = make_fake_gpt("127.0.0.1", fake_gpt_port)
    threading.Thread(target=fake_srv.serve_forever, daemon=True).start()
    print(f"INFO | fake GPT (NOT real GPT-6.3) on 127.0.0.1:{fake_gpt_port}; B backend on local port {backend_port}", flush=True)

    def http_json(method: str, path: str, token: str | None = None):
        headers = {"Accept": "application/json", "Content-Type": "application/json"}
        if token:
            headers["Authorization"] = "Bearer " + token
        req = urllib.request.Request(f"http://127.0.0.1:{backend_port}{path}", data=b"{}" if method == "POST" else None,
                                     headers=headers, method=method)
        try:
            with urllib.request.urlopen(req, timeout=5) as resp:
                return resp.status, json.loads(resp.read().decode("utf-8", "replace") or "{}")
        except urllib.error.HTTPError as exc:
            return exc.code, exc.read().decode("utf-8", "replace")

    def inbox() -> list[dict]:
        st, body = http_json("GET", "/api/v1/inbox", FAMILY_TOKEN)
        return body.get("items", []) if st == 200 and isinstance(body, dict) else []

    def wait_until(pred, timeout=12.0):
        deadline = time.time() + timeout
        while time.time() < deadline:
            if pred():
                return True
            time.sleep(0.25)
        return False

    def db_snapshot() -> tuple[list[dict], list[dict]]:
        tmp = tempfile.mkdtemp(prefix="a20-db-")
        try:
            for suffix in ("", "-wal", "-shm"):
                r = dev._run(["exec-out", "run-as", PKG, "cat", f"databases/xiaoan_v2.db{suffix}"], timeout=30)
                if r.returncode == 0 and r.stdout:
                    Path(tmp, f"xiaoan_v2.db{suffix}").write_bytes(r.stdout)
            db_path = Path(tmp, "xiaoan_v2.db")
            if not db_path.exists():
                return [], []
            con = sqlite3.connect(str(db_path))
            con.row_factory = sqlite3.Row
            segs = []
            for r in con.execute("SELECT * FROM segments ORDER BY created_at ASC"):
                row = dict(r)
                row["lines"] = [dict(l) for l in con.execute(
                    "SELECT start_ms, end_ms, text FROM lines WHERE event_id=? ORDER BY line_index ASC",
                    (row["event_id"],))]
                segs.append(row)
            links = [dict(r) for r in con.execute("SELECT reminder_id, topic, status FROM reminder_links")]
            con.close()
            return segs, links
        except Exception as exc:
            print(f"INFO | db snapshot unavailable: {type(exc).__name__}: {str(exc)[:100]}", flush=True)
            return [], []
        finally:
            shutil.rmtree(tmp, ignore_errors=True)

    def shell_cache_files() -> list[str]:
        r = dev._run(["shell", "run-as", PKG, "ls", "cache"], timeout=20)
        return [x.strip() for x in r.stdout.decode("utf-8", "replace").splitlines() if x.strip()]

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
                        print(f"INFO | MIUI install prompt accepted ({text})", flush=True)
                        tapped = True
                        break
            time.sleep(0.7 if tapped else 0.5)
        if proc.poll() is None:
            proc.kill()
            return False, "install timeout"
        out, err = proc.communicate(timeout=20)
        text = (out + err).decode("utf-8", "replace").strip().replace(dev.serial, "<serial>")
        last = text.splitlines()[-1] if text else "no output"
        return proc.returncode == 0 and "Success" in text, last[:140]

    def write_real_mode_prefs() -> None:
        xml = f"""<?xml version='1.0' encoding='utf-8' standalone='yes' ?>
<map>
    <string name="serverBaseUrl">http://127.0.0.1:8000</string>
    <string name="elderToken">{ELDER_TOKEN}</string>
    <string name="familyToken">{FAMILY_TOKEN}</string>
    <string name="gptEndpoint">http://127.0.0.1:8001/v1/chat/completions</string>
    <string name="gptModel">fake-gpt</string>
    <string name="gptApiKey">test-key-not-real</string>
    <boolean name="gptMock" value="false" />
</map>
"""
        tmp = Path(tempfile.mkdtemp(prefix="a20-prefs-"))
        p = tmp / "xiaoan_v2_prefs.xml"
        p.write_text(xml, encoding="utf-8")
        dev._run(["shell", "am", "force-stop", PKG])
        dev._run(["push", str(p), "/data/local/tmp/a20_real_prefs.xml"], timeout=30)
        dev._run(["shell", "run-as", PKG, "mkdir", "-p", "shared_prefs"], timeout=20)
        r = dev._run(["shell", "run-as", PKG, "cp", "/data/local/tmp/a20_real_prefs.xml", "shared_prefs/xiaoan_v2_prefs.xml"], timeout=20)
        dev._run(["shell", "rm", "-f", "/data/local/tmp/a20_real_prefs.xml"])
        shutil.rmtree(tmp, ignore_errors=True)
        if r.returncode != 0:
            raise RuntimeError("failed to write app prefs via run-as")

    def top_activity() -> str:
        out = dev.shell("dumpsys", "activity", "activities")
        for line in out.splitlines():
            if "topResumedActivity" in line or "mResumedActivity" in line:
                return line.strip()
        return ""

    def unlock_device() -> bool:
        """Wake/dismiss keyguard using runtime XIAOAN_PIN if needed; PIN never printed."""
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

    def ensure_elder_foreground() -> None:
        # stop music task; Android should bring our previous task (ElderActivity) back to front
        dev._run(["shell", "am", "force-stop", "com.miui.player"], timeout=20)
        time.sleep(0.9)

    def grant_mic_dialog_if_any() -> bool:
        """Tap the persistent '仅在使用中允许' choice if a system permission dialog is showing."""
        for label in ("仅在使用中允许", "始终允许", "本次运行允许"):
            pos = dev.find(label, exact=True, max_scrolls=0)
            if pos:
                dev._run(["shell", "input", "tap", str(pos[0]), str(pos[1])], timeout=20)
                time.sleep(0.9)
                print(f"INFO | mic permission dialog answered with '{label}'", flush=True)
                return True
        return False

    def reset_app_data_keep_permissions() -> None:
        """Clear app DB/prefs/files without pm clear, preserving persistent runtime permissions."""
        dev._run(["shell", "am", "force-stop", PKG], timeout=20)
        time.sleep(0.4)
        for sub in ("databases", "files", "shared_prefs", "cache"):
            dev._run(["shell", "run-as", PKG, "rm", "-rf", sub], timeout=20)

    def start_music(wav_name: str) -> None:
        dev._run(["shell", "am", "force-stop", "com.miui.player"], timeout=20)
        time.sleep(0.7)
        dev._run(["shell", "am", "start", "-n", "com.miui.player/.phone.ui.AudioPreview",
                  "-a", "android.intent.action.VIEW", "-d", f"file:///sdcard/Download/{wav_name}",
                  "-t", "audio/wav"], timeout=30)
        time.sleep(1.0)
        # permission dialog may appear if music data permission was not yet granted
        pos = dev.find("始终允许", exact=True, max_scrolls=0)
        if pos:
            dev._run(["shell", "input", "tap", str(pos[0]), str(pos[1])], timeout=20)
            time.sleep(0.5)
        time.sleep(0.4)
        # keep the synthetic playback quiet-but-audible (about half volume; user asked for lower test sound)
        dev._run(["shell", "settings", "put", "system", "volume_music", "7"], timeout=20)
        dev._run(["shell", "settings", "put", "system", "volume_music_speaker", "70"], timeout=20)
        # make sure AudioPreview is actually playing (pause control visible)
        playing = False
        try:
            txt = dev.all_text(dev.dump())
            playing = "暂停" in txt
            if not playing:
                dev._run(["shell", "input", "keyevent", "126"], timeout=20)  # MEDIA_PLAY
                time.sleep(0.5)
                txt = dev.all_text(dev.dump())
                playing = "暂停" in txt
        except Exception:
            pass

    def wav_clean() -> bool:
        names = shell_cache_files()
        return not any(n.startswith("seg_") for n in names)

    try:
        # unlock K40 if prior run left it on the keyguard; PIN is runtime-only
        unlocked = unlock_device()
        check("device is awake and unlocked for UI automation", unlocked, "keyguard dismissed (PIN not recorded)")

        ok, detail = install_apk()
        check("A-r2 APK installed", ok, detail)
        if not ok:
            raise RuntimeError("install failed")
        reset_app_data_keep_permissions()
        write_real_mode_prefs()
        pkg_state = dev.shell("dumpsys", "package", PKG)
        check("microphone permission held persistently (no pm clear after grant)",
              "RECORD_AUDIO: granted=true" in pkg_state, "will still accept MIUI dialog if prompted at start")
        for remote in ("a20_repair_a.wav", "a20_repair_b.wav", "a20_urgent_c.wav", "a20_ignore_d.wav"):
            dev._run(["push", str(LOCAL_WAV), f"/sdcard/Download/{remote}"], timeout=30)

        # B backend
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

        # adb reverse: device 8000 -> B backend, device 8001 -> fake GPT
        for port in ("8000", "8001"):
            dev._run(["reverse", "--remove", f"tcp:{port}"], timeout=20)
        r1 = dev._run(["reverse", "tcp:8000", f"tcp:{backend_port}"], timeout=20)
        r2 = dev._run(["reverse", "tcp:8001", f"tcp:{fake_gpt_port}"], timeout=20)
        check("adb reverse maps 8000->backend and 8001->fake GPT", r1.returncode == 0 and r2.returncode == 0)

        dev._run(["shell", "am", "start", "-W", "-n", f"{PKG}/.MainActivity"], timeout=40)
        time.sleep(1.0)
        dev.tap_text("进入老人端", exact=True)
        time.sleep(0.8)
        elder_text = dev.all_text(dev.dump())
        check("real mode screen shown (sample mode off via injected local config)",
              "真实模式（麦克风 → GPT 直连 → 本机记录）" in elder_text and "样例口述" not in elder_text,
              "prefs local; UI real mode")
        dev.tap_text("开始守护", exact=True, max_scrolls=4)
        started = dev.wait_text("守护中（真实模式）", timeout=4)
        if not started:
            # MIUI may show a runtime mic dialog on first start after upgrade; choose the persistent option
            if grant_mic_dialog_if_any():
                started = dev.wait_text("守护中（真实模式）", timeout=8, to_top=True)
        check("real mode guard started", started, "persistent permission or dialog allowed")

        # A) real mic -> VAD -> temp WAV -> fake GPT (repair with malicious summary) -> 3s -> B backend
        fake_state.set_default("repair")
        gpt_before = fake_state.request_count()
        items_before = {x["id"] for x in inbox()}
        start_music("a20_repair_a.wav")
        got_req = wait_until(lambda: fake_state.request_count() > gpt_before, timeout=10)
        got_item = wait_until(lambda: any(x["id"] not in items_before for x in inbox()), timeout=14)
        time.sleep(0.8)
        new_items = [x for x in inbox() if x["id"] not in items_before]
        reqs = fake_state.requests[gpt_before:]
        first_req = reqs[0] if reqs else {}
        check("real microphone audio reached fake GPT with input_audio WAV base64",
              got_req and first_req.get("had_input_audio") is True and int(first_req.get("audio_base64_len", 0)) > 10000
              and first_req.get("model") == "fake-gpt" and first_req.get("response_format") == {"type": "json_object"},
              f"audioBase64Len={first_req.get('audio_base64_len')} requests={len(reqs)}")
        check("real audio segment report created fixed-summary reminder in B backend after 3s window",
              got_item and len(new_items) >= 1 and all(x["summary"] == LAMP_SUMMARY for x in new_items)
              and all(x["category"] == "REPAIR" for x in new_items),
              "new=" + str([(x["id"], x["summary"]) for x in new_items]))
        check("backend never receives private/full transcript or model summary",
              "旧鞋" not in json.dumps(new_items, ensure_ascii=False), "no 旧鞋 in I04")
        segs, links = db_snapshot()
        real_segs = [s for s in segs if s["source"] == "real"]
        sent = [s for s in real_segs if s["outcome"] in ("sent_created", "sent_duplicate")]
        check("local SQLite stores real transcript/time axis and fixed summary, while backend only has fixed summary",
              len(sent) >= 1
              and any("旧鞋" in l["text"] for s in sent for l in s["lines"])
              and all(s["summary"] == LAMP_SUMMARY for s in sent)
              and "旧鞋" not in json.dumps(new_items, ensure_ascii=False),
              "realSegs=" + str([(s["outcome"], len(s["lines"])) for s in real_segs]))
        check("temporary WAV removed from app cache after processing", wav_clean(), "cache has no seg_*.wav")
        ensure_elder_foreground()
        check("elder UI background-return shows real report state and no error",
              PKG in top_activity() and dev.wait_text("守护中（真实模式）", timeout=8, to_top=True)
              and dev.wait_text("已上报修灯提醒", timeout=8, to_top=True),
              "music app backgrounded; service reported")

        # B) model failure visible (fake GPT returns invalid JSON); no new backend item
        fake_state.set_default("invalid")
        gpt_before = fake_state.request_count()
        items_before = {x["id"] for x in inbox()}
        segs_before, _ = db_snapshot()
        fails_before = sum(1 for s in segs_before if s["outcome"] == "model_failed")
        start_music("a20_repair_b.wav")
        wait_until(lambda: fake_state.request_count() > gpt_before, timeout=10)
        wait_until(lambda: sum(1 for s in db_snapshot()[0] if s["outcome"] == "model_failed") > fails_before, timeout=12)
        time.sleep(1.2)
        segs_after, _ = db_snapshot()
        fails_after = sum(1 for s in segs_after if s["outcome"] == "model_failed")
        check("invalid model response becomes visible model_failed segment; no backend reminder",
              fails_after > fails_before and {x["id"] for x in inbox()} == items_before,
              f"modelFailedRows +{fails_after - fails_before}; backend unchanged")
        ensure_elder_foreground()
        check("model failure message visible on elder UI after returning",
              PKG in top_activity() and dev.wait_text("错误/提示：模型失败", timeout=8, to_top=True)
              and dev.wait_text("最近结果：模型失败，未上报（未识别）", timeout=8, to_top=True),
              "error/report visible at top")

        # C) urgent + deny real audio: safety priority minimal template immediately
        fake_state.set_default("urgent_deny")
        gpt_before = fake_state.request_count()
        items_before = {x["id"] for x in inbox()}
        start_music("a20_urgent_c.wav")
        got_urgent = wait_until(lambda: any(x["id"] not in items_before and x["priority"] == "URGENT" for x in inbox()), timeout=14)
        new_items = [x for x in inbox() if x["id"] not in items_before]
        urgent = next((x for x in new_items if x["priority"] == "URGENT"), None)
        check("real audio urgent+deny still yields URGENT minimal template",
              got_urgent and urgent is not None and urgent["summary"] == URGENT_SUMMARY
              and urgent["category"] == "URGENT" and urgent["priority"] == "URGENT",
              f"reminderId={urgent['id'] if urgent else 'none'} new={[(x['id'], x['priority']) for x in new_items]}")
        ensure_elder_foreground()
        dev.wait_text("守护中（真实模式）", timeout=8, to_top=True)
        real_urgent_local = [s for s in db_snapshot()[0] if s["source"] == "real" and "我摔倒了" in "".join(l["text"] for l in s["lines"])]
        check("local timeline keeps urgent transcript and shows sent_created",
              any(s["outcome"] in ("sent_created", "sent_duplicate") for s in real_urgent_local)
              and all(s["summary"] == URGENT_SUMMARY for s in real_urgent_local if s["outcome"] in ("sent_created", "sent_duplicate")),
              "urgent local rows=" + str([s["outcome"] for s in real_urgent_local]))

        # D) lockscreen capture: phone music as source, lock screen, ensure segment captured while asleep
        fake_state.set_default("ignore")
        gpt_before = fake_state.request_count()
        segs_before, _ = db_snapshot()
        ignored_before = sum(1 for s in segs_before if s["outcome"] == "ignored" and s["source"] == "real")
        start_music("a20_ignore_d.wav")
        time.sleep(0.7)
        dev._run(["shell", "input", "keyevent", "26"], timeout=20)  # power -> screen off / keyguard
        time.sleep(0.8)
        power = dev.shell("dumpsys", "power")
        asleep = ("mWakefulness=Asleep" in power) or ("mWakefulness=Dozing" in power)
        t_locked = time.time()
        got_locked_req = wait_until(lambda: fake_state.request_count() > gpt_before, timeout=12)
        got_locked_db = wait_until(
            lambda: sum(1 for s in db_snapshot()[0] if s["outcome"] == "ignored" and s["source"] == "real") > ignored_before,
            timeout=12,
        )
        power_after = dev.shell("dumpsys", "power")
        check("screen was locked/asleep while real capture ran",
              asleep and ("mWakefulness=Asleep" in power_after or "mWakefulness=Dozing" in power_after),
              "power state asleep during capture window")
        check("lockscreen real capture reached fake GPT and local model/ignored timeline",
              got_locked_req and got_locked_db,
              f"requestCount={fake_state.request_count() - gpt_before} afterLock={time.time() - t_locked:.1f}s")
        check("temporary WAV clean after lockscreen capture", wav_clean(), "no seg_*.wav in cache")

        # unlock: wake then dismiss keyguard/PIN if needed (device PIN supplied via runtime env)
        unlocked_after = unlock_device()
        check("device unlocked after lockscreen test", unlocked_after, "keyguard dismissed (PIN not recorded)")
        dev._run(["shell", "am", "force-stop", "com.miui.player"], timeout=20)
        time.sleep(0.6)
        print("INFO | top after unlock/stop music: " + top_activity()[:120], flush=True)

        # stop guard; final checks
        time.sleep(0.6)
        try:
            top_text = dev.all_text(dev.dump())
            if "进入老人端" in top_text:
                dev.tap_text("进入老人端", exact=True)
                time.sleep(0.8)
                top_text = dev.all_text(dev.dump())
            if "暂停守护" in top_text or "开始守护" in top_text:
                dev.scroll_top(10)
                dev.tap_text("暂停守护", exact=True, max_scrolls=8)
                time.sleep(0.8)
        except Exception as exc:
            print("INFO | stop guard UI step: " + str(exc)[:120], flush=True)
        check("temporary WAV cleanup after all real segments", wav_clean(), "cache clean")
        segs, links = db_snapshot()
        check("real-mode records include repair, model_failed, urgent, ignored without losing local transcript",
              any(s["source"] == "real" and s["outcome"] in ("sent_created", "sent_duplicate") for s in segs)
              and any(s["source"] == "real" and s["outcome"] == "model_failed" for s in segs)
              and any(s["source"] == "real" and s["outcome"] == "ignored" for s in segs),
              "outcomes=" + ",".join(str(s["outcome"]) for s in segs if s["source"] == "real"))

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
        for port in ("8000", "8001"):
            try:
                dev._run(["reverse", "--remove", f"tcp:{port}"], timeout=20)
            except Exception:
                pass
        try:
            dev._run(["shell", "am", "force-stop", PKG], timeout=20)
        except Exception:
            pass
        try:
            dev._run(["shell", "am", "force-stop", "com.miui.player"], timeout=20)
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
        try:
            fake_srv.shutdown()
            fake_srv.server_close()
        except Exception:
            pass
        shutil.rmtree(data_dir, ignore_errors=True)


if __name__ == "__main__":
    raise SystemExit(main())
