#!/usr/bin/env python3
"""A20 本地假 GPT 端点（仅自测；不是真实 GPT-6.3，不联网）。

OpenAI 兼容 POST /v1/chat/completions：检查请求包含 input_audio(wav base64)，
按预置场景队列返回固定 JSON（含恶意/隐私 summary，用于验证 App 不采用模型摘要）。
真实麦克风 -> VAD -> 临时 WAV -> 本端点的链路仍走真实 HTTP/音频；仅模型语义为假。
"""
from __future__ import annotations

import json
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

SCENARIOS: dict[str, str | None] = {
    "repair": json.dumps({
        "needReminder": True, "topic": "REPAIR", "intent": "OPEN", "priority": "NORMAL",
        "summary": "模型自由摘要：客厅灯坏了好几天，旧鞋磨脚的事也别告诉小杰。",
        "transcript": [
            {"startMs": 0, "endMs": 1200, "text": "客厅灯坏了好几天，"},
            {"startMs": 1200, "endMs": 2600, "text": "旧鞋磨脚的事别告诉小杰。"},
        ],
    }, ensure_ascii=False),
    "resolved": json.dumps({
        "needReminder": False, "topic": "REPAIR", "intent": "RESOLVED", "priority": "NORMAL",
        "summary": "", "transcript": [{"startMs": 0, "endMs": 1500, "text": "灯已经修好了。"}],
    }, ensure_ascii=False),
    "deny": json.dumps({
        "needReminder": False, "topic": "REPAIR", "intent": "DENY", "priority": "NORMAL",
        "summary": "", "transcript": [{"startMs": 0, "endMs": 1600, "text": "灯坏了，这件事别告诉小杰。"}],
    }, ensure_ascii=False),
    "urgent": json.dumps({
        "needReminder": True, "topic": "URGENT", "intent": "ALERT", "priority": "URGENT",
        "summary": "模型自由摘要：摔倒了，别告诉小杰。",
        "transcript": [{"startMs": 0, "endMs": 1800, "text": "我摔倒了，起不来。"}],
    }, ensure_ascii=False),
    "urgent_deny": json.dumps({
        "needReminder": False, "topic": "URGENT", "intent": "DENY", "priority": "URGENT",
        "summary": "别告诉小杰。",
        "transcript": [{"startMs": 0, "endMs": 1800, "text": "我摔倒了，起不来，别告诉小杰。"}],
    }, ensure_ascii=False),
    "ignore": json.dumps({
        "needReminder": False, "topic": "OTHER", "intent": "IGNORE", "priority": "NORMAL",
        "summary": "", "transcript": [{"startMs": 0, "endMs": 1200, "text": "今天吃了面。"}],
    }, ensure_ascii=False),
    "invalid": "not a json response",
    "no_transcript": json.dumps({
        "needReminder": True, "topic": "REPAIR", "intent": "OPEN", "priority": "NORMAL", "summary": "x",
    }, ensure_ascii=False),
    "http_500": None,
}


class FakeGptState:
    def __init__(self) -> None:
        self.lock = threading.RLock()
        self.queue: list[str] = []
        self.requests: list[dict] = []
        self.default_scenario = "repair"

    def set_default(self, name: str) -> None:
        with self.lock:
            self.default_scenario = name

    def enqueue(self, *names: str) -> None:
        with self.lock:
            self.queue.extend(names)

    def next_scenario(self) -> str:
        with self.lock:
            if self.queue:
                return self.queue.pop(0)
            return self.default_scenario

    def record(self, item: dict) -> None:
        with self.lock:
            self.requests.append(item)

    def request_count(self) -> int:
        with self.lock:
            return len(self.requests)


class FakeGptHandler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"
    server_version = "a20-fake-gpt/1.0"

    @property
    def state(self) -> FakeGptState:
        return self.server.state  # type: ignore[attr-defined]

    def log_message(self, fmt: str, *args) -> None:
        return

    def _send(self, code: int, payload: bytes, content_type: str = "application/json; charset=utf-8") -> None:
        self.send_response(code)
        self.send_header("Content-Type", content_type)
        self.send_header("Content-Length", str(len(payload)))
        self.end_headers()
        self.wfile.write(payload)

    def do_GET(self) -> None:  # noqa: N802
        if self.path.startswith("/__health"):
            self._send(200, b'{"ok":true,"fake":true}')
            return
        self._send(404, b'{"error":"not_found"}')

    def do_POST(self) -> None:  # noqa: N802
        if not self.path.startswith("/v1/chat/completions"):
            self._send(404, b'{"error":"not_found"}')
            return
        length = int(self.headers.get("Content-Length", "0") or "0")
        raw = self.rfile.read(length) if length > 0 else b""
        try:
            body = json.loads(raw.decode("utf-8"))
        except Exception:
            self.state.record({"error": "invalid_request_json"})
            self._send(400, b'{"error":"invalid_request"}')
            return

        audio_len = 0
        had_audio = False
        text_parts = []
        for msg in body.get("messages", []):
            content = msg.get("content")
            if isinstance(content, list):
                for part in content:
                    if isinstance(part, dict):
                        if part.get("type") == "input_audio":
                            had_audio = True
                            data = (part.get("input_audio") or {}).get("data") or ""
                            audio_len += len(data)
                        elif part.get("type") == "text":
                            text_parts.append(str(part.get("text", "")))
            elif isinstance(content, str):
                text_parts.append(content)

        scenario = self.state.next_scenario()
        self.state.record({
            "scenario": scenario,
            "had_input_audio": had_audio,
            "audio_base64_len": audio_len,
            "model": body.get("model"),
            "temperature": body.get("temperature"),
            "response_format": body.get("response_format"),
            "system_prompt_len": sum(len(x) for x in text_parts),
        })
        if scenario == "http_500":
            self._send(500, b'{"error":"fake_upstream_500"}')
            return
        content = SCENARIOS.get(scenario)
        if content is None:
            content = SCENARIOS["repair"]
        response = {
            "id": "chatcmpl-a20-fake",
            "object": "chat.completion",
            "created": int(time.time()),
            "model": "fake-gpt-for-a20",
            "choices": [{
                "index": 0,
                "message": {"role": "assistant", "content": content},
                "finish_reason": "stop",
            }],
        }
        self._send(200, json.dumps(response, ensure_ascii=False).encode("utf-8"))


def make_server(host: str = "127.0.0.1", port: int = 8001) -> tuple[ThreadingHTTPServer, FakeGptState]:
    state = FakeGptState()
    server = ThreadingHTTPServer((host, port), FakeGptHandler)
    server.state = state  # type: ignore[attr-defined]
    server.daemon_threads = True
    return server, state


if __name__ == "__main__":
    srv, _ = make_server("127.0.0.1", 8001)
    print("A20_FAKE_GPT http://127.0.0.1:8001/v1/chat/completions (NOT real GPT)", flush=True)
    try:
        srv.serve_forever()
    except KeyboardInterrupt:
        pass
    finally:
        srv.server_close()
