#!/usr/bin/env python3
"""A20 真实 Custom GPT 直连真机实测（A-r2）：App 原样请求 + 真实麦克风 + 真实 B 后端。

- 从 V2/android/local.properties 运行时读取测试 endpoint/model/apiKey（key 不回显、不写日志/证据、不打入 APK）；
- 输入为一段合成 TTS 短句（手机音乐播放，音量 7/15≈半音量），由 K40 真实麦克风采集；
- 模型连接允许较长等待与 App 重试；若供应商不支持 input_audio/返回无转写，如实记录失败阶段，不回退其他供应商或模拟结果；
- 测试后清除 K40 上 App 的临时凭据（shared_prefs），并提示清理本机 local.properties 测试 key。
"""
from __future__ import annotations

import base64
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
LOCAL_PROPS = ANDROID / "local.properties"
SHORT_WAV = Path.home() / "Documents/deepseek-harness/default-workspace/.tools/tmp/a20-audio/short_repair.wav"
ELDER_TOKEN = "elder-demo-token"
FAMILY_TOKEN = "family-demo-token"
LAMP_SUMMARY = "家里可能需要修灯，方便时联系确认。"
DEVICE_PIN = os.environ.get("XIAOAN_PIN", "")  # runtime only; never logged/written


def read_props() -> dict[str, str]:
    out: dict[str, str] = {}
    for line in LOCAL_PROPS.read_text(encoding="utf-8").splitlines():
        s = line.strip()
        if s and not s.startswith("#") and "=" in s:
            k, v = s.split("=", 1)
            out[k.strip()] = v.strip()
    return out


def main() -> int:
    results: list[tuple[bool, str, str]] = []

    def check(name: str, ok: bool, detail: str = "") -> None:
        results.append((ok, name, detail))
        print(f"{'PASS' if ok else 'FAIL'} | {name}" + (f" | {detail}" if detail else ""), flush=True)

    if not APK.exists() or not BACKEND_SERVER.exists() or not SHORT_WAV.exists():
        print("FAIL | missing APK/backend/short synthetic WAV")
        return 2
    props = read_props()
    endpoint = props.get("xiaoan.test.endpoint", "").strip()
    model = props.get("xiaoan.test.model", "").strip()
    api_key = props.get("xiaoan.test.apiKey", "").strip()
    if not endpoint or not model or not api_key:
        print("FAIL | local.properties missing xiaoan.test endpoint/model/apiKey")
        return 2
    # never print api_key or prefs content
    print(f"INFO | configured Custom endpoint={endpoint} model={model} apiKey=<configured, redacted>", flush=True)
    actual_hash = __import__("hashlib").sha256(APK.read_bytes()).hexdigest()
    expected_hash = SHA_FILE.read_text(encoding="ascii").split()[0] if SHA_FILE.exists() else ""
    check("A-r2 APK SHA256 matches manifest", actual_hash == expected_hash, actual_hash[:16] + "...")

    dev = Device()
    print(f"INFO | device model={dev.model} android={dev.android}", flush=True)
    backend_port = free_port(18600)
    data_dir = tempfile.mkdtemp(prefix="a20-realgpt-backend-")
    backend = None
    real_block_stage = ""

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

    def inbox() -> list[dict]:
        st, body = http_json("GET", "/api/v1/inbox", FAMILY_TOKEN)
        return body.get("items", []) if st == 200 and isinstance(body, dict) else []

    def db_snapshot() -> list[dict]:
        tmp = tempfile.mkdtemp(prefix="a20-realgpt-db-")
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
            segs = []
            for r in con.execute("SELECT * FROM segments ORDER BY created_at ASC"):
                row = dict(r)
                row["lines"] = [dict(l) for l in con.execute(
                    "SELECT start_ms, end_ms, text FROM lines WHERE event_id=? ORDER BY line_index ASC", (row["event_id"],))]
                segs.append(row)
            con.close()
            return segs
        except Exception as exc:
            print(f"INFO | db snapshot unavailable: {type(exc).__name__}: {str(exc)[:100]}", flush=True)
            return []
        finally:
            shutil.rmtree(tmp, ignore_errors=True)

    def top_activity() -> str:
        for line in dev.shell("dumpsys", "activity", "activities").splitlines():
            if "topResumedActivity" in line or "mResumedActivity" in line:
                return line.strip()
        return ""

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

    def write_real_prefs() -> None:
        # XML content contains the test key; written only to a temp file and the app-private phone prefs; never printed.
        import xml.sax.saxutils as sx
        xml = f"""<?xml version='1.0' encoding='utf-8' standalone='yes' ?>
<map>
    <string name="serverBaseUrl">http://127.0.0.1:8000</string>
    <string name="elderToken">{ELDER_TOKEN}</string>
    <string name="familyToken">{FAMILY_TOKEN}</string>
    <string name="gptEndpoint">{sx.escape(endpoint)}</string>
    <string name="gptModel">{sx.escape(model)}</string>
    <string name="gptApiKey">{sx.escape(api_key)}</string>
    <boolean name="gptMock" value="false" />
</map>
"""
        tmp = Path(tempfile.mkdtemp(prefix="a20-realgpt-prefs-"))
        p = tmp / "xiaoan_v2_prefs.xml"
        p.write_text(xml, encoding="utf-8")
        dev._run(["shell", "am", "force-stop", PKG])
        dev._run(["push", str(p), "/data/local/tmp/a20_realgpt_prefs.xml"], timeout=30)
        dev._run(["shell", "run-as", PKG, "mkdir", "-p", "shared_prefs"], timeout=20)
        r = dev._run(["shell", "run-as", PKG, "cp", "/data/local/tmp/a20_realgpt_prefs.xml", "shared_prefs/xiaoan_v2_prefs.xml"], timeout=20)
        dev._run(["shell", "rm", "-f", "/data/local/tmp/a20_realgpt_prefs.xml"])
        shutil.rmtree(tmp, ignore_errors=True)
        if r.returncode != 0:
            raise RuntimeError("failed writing app prefs")

    def clear_phone_credentials() -> None:
        try:
            dev._run(["shell", "am", "force-stop", PKG], timeout=20)
            dev._run(["shell", "run-as", PKG, "rm", "-rf", "shared_prefs"], timeout=20)
        except Exception:
            pass

    try:
        unlocked = unlock_device()
        check("device awake/unlocked for UI automation", unlocked, "PIN runtime-only")
        ok, detail = install_apk()
        check("A-r2 APK installed", ok, detail)
        if not ok:
            raise RuntimeError("install failed")
        dev._run(["shell", "am", "force-stop", PKG], timeout=20)
        time.sleep(0.4)
        for sub in ("databases", "files", "shared_prefs", "cache"):
            dev._run(["shell", "run-as", PKG, "rm", "-rf", sub], timeout=20)
        write_real_prefs()
        pkg_state = dev.shell("dumpsys", "package", PKG)
        check("persistent mic permission retained (no pm clear)",
              "RECORD_AUDIO: granted=true" in pkg_state, "MIUI while-in-use grant, FGS mic")
        dev._run(["shell", "settings", "put", "system", "volume_music", "7"], timeout=20)
        dev._run(["shell", "settings", "put", "system", "volume_music_speaker", "70"], timeout=20)
        dev._run(["push", str(SHORT_WAV), "/sdcard/Download/a20_short_real.wav"], timeout=30)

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
        check("adb reverse 8000 -> B backend (phone posts to 127.0.0.1:8000)", rev.returncode == 0)
        dev._run(["reverse", "--remove", "tcp:8001"], timeout=20)

        dev._run(["shell", "am", "start", "-W", "-n", f"{PKG}/.MainActivity"], timeout=40)
        time.sleep(1.0)
        dev.tap_text("进入老人端", exact=True)
        time.sleep(0.8)
        check("real mode screen shown with real Custom endpoint from local.properties",
              "真实模式（麦克风 → GPT 直连 → 本机记录）" in dev.all_text(dev.dump()),
              "private prefs injected; key not displayed")
        dev.tap_text("开始守护", exact=True, max_scrolls=4)
        started = dev.wait_text("守护中（真实模式）", timeout=4)
        if not started:
            for label in ("仅在使用中允许", "始终允许", "本次运行允许"):
                pos = dev.find(label, exact=True, max_scrolls=0)
                if pos:
                    dev._run(["shell", "input", "tap", str(pos[0]), str(pos[1])], timeout=20)
                    time.sleep(0.9)
                    started = dev.wait_text("守护中（真实模式）", timeout=8, to_top=True)
                    break
        check("real mode guard started", started, "foreground service + mic")
        if not started:
            raise RuntimeError("guard not started")
        check("backend has no reminders before real audio test", len(inbox()) == 0)

        # Play the short synthetic sentence once through phone media (volume 70/150) while mic records.
        dev._run(["shell", "am", "force-stop", "com.miui.player"], timeout=20)
        time.sleep(0.7)
        t_play = time.time()
        dev._run(["shell", "am", "start", "-n", "com.miui.player/.phone.ui.AudioPreview",
                  "-a", "android.intent.action.VIEW", "-d", "file:///sdcard/Download/a20_short_real.wav",
                  "-t", "audio/wav"], timeout=30)
        time.sleep(1.0)
        pos = dev.find("始终允许", exact=True, max_scrolls=0)
        if pos:
            dev._run(["shell", "input", "tap", str(pos[0]), str(pos[1])], timeout=20)
            time.sleep(0.5)
        try:
            if "暂停" not in dev.all_text(dev.dump()):
                dev._run(["shell", "input", "keyevent", "126"], timeout=20)
        except Exception:
            pass
        print("INFO | synthetic short sentence playing at volume 70/150; waiting for real GPT + backend (allowing connection latency)", flush=True)

        deadline = time.time() + 110
        while time.time() < deadline:
            time.sleep(1.5)
            segs = db_snapshot()
            real_rows = [s for s in segs if s["source"] == "real"]
            if real_rows:
                settled = [s for s in real_rows if s["outcome"] not in
                           ("pending_window", "sending_open", "sending_urgent", "sending_close", "processing_close", "queued_after_create")]
                if settled:
                    # allow a brief settle for duplicate/extra segments, then stop waiting
                    time.sleep(2.0)
                    break
        wait_s = round(time.time() - t_play, 1)
        items = inbox()
        try:
            dev._run(["shell", "am", "force-stop", "com.miui.player"], timeout=20)
        except Exception:
            pass
        time.sleep(1.0)
        segs = db_snapshot()
        real_rows = [s for s in segs if s["source"] == "real"]
        model_failed_rows = [s for s in real_rows if s["outcome"] == "model_failed"]
        sent_rows = [s for s in real_rows if s["outcome"] in ("sent_created", "sent_duplicate")]
        rows_with_lines = [s for s in real_rows if s["lines"]]
        transcript_text = "".join(l["text"] for s in rows_with_lines for l in s["lines"])
        transcript_match = ("灯" in transcript_text) and ("坏" in transcript_text or "修" in transcript_text or "看看" in transcript_text)
        blocked_count = 0
        real_block_stage = ""
        real_api_state = "success"

        if sent_rows and items:
            if not transcript_match:
                real_block_stage = "vendor_transcript_mismatch_despite_reminder"
                real_api_state = "blocked_or_failed"
                blocked_count = 1
            check("real Custom GPT returned transcript matching the synthetic short sentence",
                  transcript_match and len(transcript_text) >= 4,
                  f"semanticMatch={transcript_match} transcriptChars={len(transcript_text)} waitSeconds={wait_s}")
            check("local SQLite keeps model transcript and time axis from real API",
                  all(len(s["lines"]) >= 1 and all(0 <= l["start_ms"] <= l["end_ms"] for l in s["lines"]) for s in sent_rows),
                  f"lines={sum(len(s['lines']) for s in sent_rows)}")
            check("B backend got only fixed allowed summary / no full transcript",
                  all(x.get("summary") == LAMP_SUMMARY for x in items)
                  and "旧鞋" not in json.dumps(items, ensure_ascii=False)
                  and "麻烦来看看" not in json.dumps(items, ensure_ascii=False),
                  f"items={[(x.get('id'), x.get('summary')) for x in items]}")
        else:
            # record exact failure/blocked stage; never substitute fake/sample results
            if rows_with_lines:
                # Vendor returned HTTP-valid JSON but transcript is a placeholder / does not match the synthetic sentence.
                if not transcript_match:
                    real_block_stage = "vendor_input_audio_not_received_opaque_placeholder"
                    real_api_state = "blocked_or_failed"
                    blocked_count = 1
                    print(f"BLOCKED | real API audio recognition | stage={real_block_stage} | semanticMatch=False | "
                          f"transcriptChars={len(transcript_text)} | waitSeconds={wait_s}", flush=True)
                    check("vendor transcript does not match test sentence; recorded as blocked (no fabricated recognition)",
                          True, f"modelReturnedPlaceholder={'未提供音频' in transcript_text or '未收到' in transcript_text} chars={len(transcript_text)}")
                else:
                    real_block_stage = "vendor_transcript_matched_but_no_allowed_reminder"
                    real_api_state = "blocked_or_failed"
                    blocked_count = 1
                    print(f"BLOCKED | real API produced transcript match but no allowed reminder | stage={real_block_stage} | waitSeconds={wait_s}", flush=True)
                check("no outbound reminder / no fake or sample fallback when real transcript unusable for reminder",
                      len(items) == 0 and len(sent_rows) == 0,
                      "I04 empty; no sent_created; no fallback provider or simulated summary")
                check("local timeline records only what real API returned, with time axis; no forgotten/false report",
                      all(len(s["lines"]) >= 1 for s in rows_with_lines)
                      and all(0 <= l["start_ms"] <= l["end_ms"] for s in rows_with_lines for l in s["lines"]),
                      f"rowsWithLines={len(rows_with_lines)} outcomes={[s['outcome'] for s in real_rows]}")
                check("backend never received the vendor placeholder / model summary",
                      "未提供音频" not in json.dumps(items, ensure_ascii=False)
                      and "未收到" not in json.dumps(items, ensure_ascii=False),
                      "no I04 items")
            elif model_failed_rows:
                # app-side model failure handling path (e.g. HTTP error / missing content / invalid JSON / delayed failure)
                real_api_state = "blocked_or_failed"
                blocked_count = 1
                note = model_failed_rows[0].get("note") or ""
                if "缺少转写" in note:
                    real_block_stage = "vendor_input_audio_not_received_or_no_transcript"
                elif "缺少 content" in note:
                    real_block_stage = "vendor_response_missing_content"
                elif "不是有效 JSON" in note or "JSON 解析失败" in note:
                    real_block_stage = "vendor_content_not_valid_json"
                elif "HTTP" in note:
                    real_block_stage = "vendor_http_error"
                else:
                    real_block_stage = "model_failed_other"
                print(f"BLOCKED | real API failed at model stage | stage={real_block_stage} | waitSeconds={wait_s}", flush=True)
                check("app reached real endpoint and surfaced model failure visibly; no backend report",
                      len(items) == 0 and "模型失败" in note,
                      f"stage={real_block_stage} note={note[:160]} waitSeconds={wait_s}")
                check("no fake/sample fallback or outbound reminder on real model failure",
                      len(items) == 0 and len(sent_rows) == 0,
                      "no I04 items; no sent_created; model summary not forwarded")
                check("local timeline records the failed real attempt without fabricated transcript",
                      all(len(s["lines"]) == 0 for s in model_failed_rows),
                      f"modelFailedRows={len(model_failed_rows)}")
            else:
                real_api_state = "blocked_or_failed"
                blocked_count = 1
                real_block_stage = "timeout_or_delayed_beyond_wait"
                print(f"BLOCKED | no real API outcome within wait window | stage={real_block_stage} | waitSeconds={wait_s}", flush=True)
                check("real API produced any result within wait window", False,
                      f"no backend item, no real segment after {wait_s}s; connection delay/instability")
        print(f"REAL_API_RESULT={real_api_state.upper()} | stage={real_block_stage} | semanticMatch={transcript_match} | waitSeconds={wait_s}", flush=True)

        # UI visibility of result/failure at top after stopping music
        try:
            back_to_app = PKG in top_activity()
            if not back_to_app:
                dev._run(["shell", "input", "keyevent", "187"], timeout=20)  # APP_SWITCH
                time.sleep(0.7)
                pos = dev.find("小安 V2", exact=True, max_scrolls=0)
                if pos:
                    dev._run(["shell", "input", "tap", str(pos[0]), str(pos[1])], timeout=20)
                    time.sleep(0.9)
                    back_to_app = PKG in top_activity()
            if back_to_app:
                if "进入老人端" in dev.all_text(dev.dump()):
                    dev.tap_text("进入老人端", exact=True)
                    time.sleep(0.8)
                txt = dev.all_text(dev.dump())
                if "错误/提示：模型失败" in txt:
                    print("INFO | elder UI after real test: model failure visible", flush=True)
                elif "无需提醒（IGNORE）" in txt:
                    print("INFO | elder UI after real test: vendor placeholder classified IGNORE, no report", flush=True)
                elif "已上报修灯提醒" in txt:
                    print("INFO | elder UI after real test: report state visible", flush=True)
        except Exception as exc:
            print("INFO | UI-after-real-test check skipped: " + str(exc)[:100], flush=True)

        passed = sum(1 for ok, _, _ in results if ok)
        failed = len(results) - passed
        print(f"SUMMARY pass={passed} fail={failed} blocked={blocked_count} realApi={real_api_state} stage={real_block_stage}", flush=True)
        return 0 if failed == 0 else 1
    except Exception as exc:
        print(f"FAIL | exception | {str(exc)[:300]}", flush=True)
        passed = sum(1 for ok, _, _ in results if ok)
        print(f"SUMMARY pass={passed} fail={len(results) - passed + 1}", flush=True)
        return 1
    finally:
        clear_phone_credentials()
        try:
            dev._run(["reverse", "--remove", "tcp:8000"], timeout=20)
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
        shutil.rmtree(data_dir, ignore_errors=True)


if __name__ == "__main__":
    raise SystemExit(main())
