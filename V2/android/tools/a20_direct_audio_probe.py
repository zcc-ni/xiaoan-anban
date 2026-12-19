#!/usr/bin/env python3
"""A20 直接音频输入对照（同供应商/同模型/同 Gpt.kt 提示与请求形状，已知清晰虚构短句 16k WAV）。

目的：排除 K40 麦克风/VAD 切段因素，判断供应商/模型是否真正接收并转写 input_audio。
只输出脱敏格式、时长、HTTP 状态、耗时、语义是否命中、结构化字段与提醒结果；
绝不输出或落盘 key、音频字节、转写全文或模型 summary 全文。
"""
from __future__ import annotations

import base64
import json
import re
import time
import urllib.error
import urllib.request
import wave
from pathlib import Path

V2 = Path(__file__).resolve().parents[2]
PROPS = V2 / "android" / "local.properties"
GPT_KT = V2 / "android" / "app" / "src" / "main" / "java" / "com" / "xiaoan" / "v2" / "Gpt.kt"
WAV = Path.home() / "Documents/deepseek-harness/default-workspace/.tools/tmp/a20-audio/short_repair_16k.wav"


def extract_prompt() -> str:
    src = GPT_KT.read_text(encoding="utf-8")
    m = re.search(r'SYSTEM_PROMPT\s*=\s*"""\s*\n(.*?)\n\s*"""\.trimIndent\(\)', src, re.S)
    if not m:
        raise RuntimeError("SYSTEM_PROMPT not found in Gpt.kt")
    lines = m.group(1).splitlines()
    return "\n".join(line.strip() for line in lines).strip()


def main() -> int:
    props = {}
    for line in PROPS.read_text(encoding="utf-8").splitlines():
        s = line.strip()
        if s and not s.startswith("#") and "=" in s:
            k, v = s.split("=", 1)
            props[k.strip()] = v.strip()
    endpoint = props.get("xiaoan.test.endpoint", "")
    model = props.get("xiaoan.test.model", "")
    key = props.get("xiaoan.test.apiKey", "")
    if not endpoint or not model or not key:
        print("PROBE_RESULT=config_missing")
        return 2
    with wave.open(str(WAV), "rb") as w:
        channels, width, rate, frames = w.getnchannels(), w.getsampwidth(), w.getframerate(), w.getnframes()
    duration = round(frames / rate, 2)
    wav_bytes = WAV.read_bytes()
    prompt = extract_prompt()
    body = {
        "model": model,
        "messages": [
            {"role": "system", "content": prompt},
            {"role": "user", "content": [
                {"type": "text", "text": "请分析这段老人端采集到的语音，并严格按系统要求只输出 JSON。"},
                {"type": "input_audio", "input_audio": {
                    "data": base64.b64encode(wav_bytes).decode("ascii"), "format": "wav"}},
            ]},
        ],
        "temperature": 0,
        "response_format": {"type": "json_object"},
    }
    print(f"PROBE_INPUT | endpoint={endpoint} | model={model} | format=wav {rate}Hz/{channels}ch/{width * 8}bit "
          f"| duration_s={duration} | bytes={len(wav_bytes)} | promptChars={len(prompt)} | key=<redacted>", flush=True)
    req = urllib.request.Request(
        endpoint, data=json.dumps(body).encode("utf-8"),
        headers={"Content-Type": "application/json", "Accept": "application/json",
                 "Authorization": "Bearer " + key, "User-Agent": "okhttp/4.12.0"},
        method="POST",
    )
    t0 = time.time()
    status = None
    raw = b""
    err = ""
    try:
        with urllib.request.urlopen(req, timeout=120) as resp:
            status = resp.status
            raw = resp.read()
    except urllib.error.HTTPError as exc:
        status = exc.code
        raw = exc.read(800)
    except Exception as exc:
        err = type(exc).__name__ + ": " + str(exc)[:160]
    elapsed_ms = int((time.time() - t0) * 1000)
    print(f"PROBE_HTTP | status={status} | elapsed_ms={elapsed_ms} | error={err or 'none'} | response_bytes={len(raw)}", flush=True)

    content = None
    if status == 200 and raw:
        try:
            outer = json.loads(raw.decode("utf-8", "replace"))
            content = ((outer.get("choices") or [{}])[0].get("message") or {}).get("content")
        except Exception:
            content = None
    if not isinstance(content, str) or not content.strip():
        print(f"PROBE_RESULT=model_failure | stage=missing_content_or_http | transcript_present=false | semantic_match=false", flush=True)
        return 1

    s = content.strip()
    a, b = s.find("{"), s.rfind("}")
    obj = None
    if a >= 0 and b > a:
        try:
            obj = json.loads(s[a:b + 1])
        except Exception:
            obj = None
    if obj is None:
        print(f"PROBE_RESULT=model_failure | stage=invalid_json_content | content_chars={len(s)} | semantic_match=false", flush=True)
        return 1

    tr = obj.get("transcript")
    lines = []
    if isinstance(tr, list):
        for item in tr:
            if isinstance(item, dict) and str(item.get("text", "")).strip():
                lines.append(str(item.get("text", "")).strip())
            elif isinstance(item, str) and item.strip():
                lines.append(item.strip())
    elif isinstance(tr, str) and tr.strip():
        lines.append(tr.strip())
    transcript_text = "".join(lines)
    transcript_present = len(lines) > 0
    semantic_match = ("灯" in transcript_text) and any(x in transcript_text for x in ("坏", "修", "看看")) and len(transcript_text) >= 4
    topic = str(obj.get("topic", "")).strip().upper()
    intent = str(obj.get("intent", "")).strip().upper()
    priority = str(obj.get("priority", "")).strip().upper()
    need = bool(obj.get("needReminder", False))
    urgent = topic == "URGENT" or intent == "ALERT" or priority == "URGENT"
    normal_open = topic == "REPAIR" and intent == "OPEN" and need
    if not transcript_present:
        outcome = "MODEL_FAILURE_NO_TRANSCRIPT(不上报)"
    elif urgent:
        outcome = "URGENT_ALERT_MINIMAL_TEMPLATE(紧急立即上报)"
    elif normal_open:
        outcome = "NORMAL_REPAIR_OPEN_FIXED_TEMPLATE(窗口后普通上报)"
    elif topic == "REPAIR" and intent in ("RESOLVED", "DENY"):
        outcome = f"{intent}_TARGET_CLOSE(需目标ID)"
    elif topic == "REPAIR" and intent == "OPEN":
        outcome = "IGNORE_NEED_REMINDER_FALSE(不提醒)"
    else:
        outcome = "IGNORE_OR_OTHER(无提醒)"
    print(f"PROBE_JSON | valid_json=true | transcript_present={str(transcript_present).lower()} | transcript_lines={len(lines)} "
          f"| transcript_chars={len(transcript_text)} | semantic_match={str(semantic_match).lower()} "
          f"| topic={topic or 'none'} | intent={intent or 'none'} | priority={priority or 'none'} | needReminder={str(need).lower()}", flush=True)
    print(f"PROBE_RESULT={'semantic_hit' if semantic_match else 'transcript_mismatch_or_no_audio'} | outcome={outcome} | elapsed_ms={elapsed_ms}", flush=True)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
