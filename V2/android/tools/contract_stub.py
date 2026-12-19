#!/usr/bin/env python3
"""A10 固定响应联调 Stub（仅本机自测用，不替代 B 的真实后端）。

实现接口基线 01 的最小内存状态机：
- GET  /api/v1/health
- POST /api/v1/voice/reports（老人 Bearer）
- GET  /api/v1/inbox（子女 Bearer）
- POST /api/v1/inbox/{id}/follow-up（子女 Bearer，空请求体）

不实现 WebSocket；A10 的子女端只需刷新 I04。日志只保留合成数据，不记录 Authorization 值。
"""
from __future__ import annotations

import argparse
import json
import re
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

ELDER_TOKEN = "elder-demo-token"
FAMILY_TOKEN = "family-demo-token"

ALLOWED_TOP = {
    "eventId", "sessionId", "version", "source", "segment",
    "needReminder", "topic", "intent", "priority", "summary", "targetReminderId",
}
ALLOWED_SEGMENT = {"startedAt", "startMs", "endMs"}
TOPICS = {"REPAIR", "OTHER", "URGENT"}
INTENTS = {"OPEN", "RESOLVED", "DENY", "IGNORE", "ALERT"}
PRIORITIES = {"NORMAL", "URGENT"}
FOLLOW_RE = re.compile(r"^/api/v1/inbox/([^/]+)/follow-up$")


def utc_now() -> str:
    return time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime())


class StubState:
    def __init__(self) -> None:
        self.lock = threading.RLock()
        self.reminders: dict[str, dict] = {}
        self.events: dict[str, dict] = {}
        self.next_id = 1
        self.public_log: list[dict] = []

    def record(self, method: str, path: str, status: int, note: str = "") -> None:
        entry = {"method": method, "path": path, "status": status, "note": note}
        with self.lock:
            self.public_log.append(entry)

    def create_reminder(self, category: str, summary: str, priority: str) -> dict:
        rid = f"r-a10-{self.next_id}"
        self.next_id += 1
        item = {
            "id": rid,
            "category": category,
            "summary": summary,
            "status": "OPEN",
            "createdAt": utc_now(),
            "priority": priority,
        }
        self.reminders[rid] = item
        return item

    def active_items(self) -> list[dict]:
        return [dict(item) for item in self.reminders.values() if item["status"] in ("OPEN", "FOLLOWED_UP")]


class StubHandler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"
    server_version = "xiaoan-a10-stub/1.0"

    @property
    def state(self) -> StubState:
        return self.server.state  # type: ignore[attr-defined]

    def log_message(self, fmt: str, *args) -> None:
        return

    def _send(self, code: int, obj: dict) -> None:
        payload = json.dumps(obj, ensure_ascii=False, separators=(",", ":")).encode("utf-8")
        self.send_response(code)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(payload)))
        self.end_headers()
        self.wfile.write(payload)

    def _error(self, code: int, error: str, method: str, path: str, note: str = "") -> None:
        self.state.record(method, path, code, note or error)
        self._send(code, {"error": error})

    def _bearer(self) -> str:
        auth = self.headers.get("Authorization", "")
        if not auth.startswith("Bearer "):
            return ""
        return auth[len("Bearer "):].strip()

    def _require_role(self, role: str) -> bool:
        token = self._bearer()
        expected = ELDER_TOKEN if role == "elder" else FAMILY_TOKEN
        if not token:
            self._error(401, "unauthorized", self.command, self.path)
            return False
        if token != expected:
            self._error(403, "forbidden", self.command, self.path)
            return False
        return True

    def _read_json(self):
        try:
            length = int(self.headers.get("Content-Length", "0") or "0")
        except ValueError:
            length = 0
        raw = self.rfile.read(length) if length > 0 else b""
        if not raw:
            return None
        try:
            return json.loads(raw.decode("utf-8"))
        except Exception:
            return "INVALID"

    def do_GET(self) -> None:  # noqa: N802
        path = self.path.split("?", 1)[0]
        if path == "/api/v1/health":
            self.state.record("GET", path, 200, "health")
            self._send(200, {"ok": True})
            return
        if path == "/api/v1/inbox":
            if not self._require_role("family"):
                return
            with self.state.lock:
                items = self.state.active_items()
            self.state.record("GET", path, 200, f"items={len(items)}")
            self._send(200, {"items": items})
            return
        self._error(404, "not_found", "GET", path)

    def do_POST(self) -> None:  # noqa: N802
        path = self.path.split("?", 1)[0]
        if path == "/api/v1/voice/reports":
            self._handle_report(path)
            return
        match = FOLLOW_RE.match(path)
        if match:
            self._handle_follow_up(match.group(1), path)
            return
        self._error(404, "not_found", "POST", path)

    def do_PUT(self) -> None:  # noqa: N802
        self._error(405, "method_not_allowed", "PUT", self.path)

    def _handle_report(self, path: str) -> None:
        if not self._require_role("elder"):
            return
        body = self._read_json()
        if body == "INVALID" or not isinstance(body, dict):
            self._error(422, "invalid_json", "POST", path)
            return
        error = validate_report(body)
        if error:
            self._error(422, error, "POST", path, f"invalid={error}")
            return
        event_id = body["eventId"]
        with self.state.lock:
            prev = self.state.events.get(event_id)
            if prev is not None:
                response = {
                    "eventId": event_id,
                    "result": "DUPLICATE",
                    "reminderId": prev.get("reminderId"),
                }
                self.state.record("POST", path, 200, f"event={event_id} DUPLICATE")
                self._send(200, response)
                return

            intent = body["intent"]
            if intent in ("OPEN", "ALERT"):
                category = body["topic"]
                priority = "URGENT" if intent == "ALERT" else body["priority"]
                item = self.state.create_reminder(category, body["summary"], priority)
                response = {"eventId": event_id, "result": "CREATED", "reminderId": item["id"]}
                note = f"event={event_id} CREATED {item['id']}"
            elif intent == "IGNORE":
                response = {"eventId": event_id, "result": "IGNORED", "reminderId": None}
                note = f"event={event_id} IGNORED"
            else:
                target = body.get("targetReminderId", "")
                item = self.state.reminders.get(target)
                removable = item is not None and item["status"] in ("OPEN", "FOLLOWED_UP") \
                    and item["category"] != "URGENT" and item["priority"] != "URGENT"
                if removable:
                    self.state.reminders.pop(target, None)
                    result = "RESOLVED" if intent == "RESOLVED" else "REVOKED"
                    note = f"event={event_id} {result} target={target}"
                else:
                    result = "IGNORED"
                    note = f"event={event_id} IGNORED target={target}"
                response = {"eventId": event_id, "result": result, "reminderId": None}
            self.state.events[event_id] = dict(response)
            self.state.record("POST", path, 200, note)
        self._send(200, response)

    def _handle_follow_up(self, reminder_id: str, path: str) -> None:
        if not self._require_role("family"):
            return
        # 契约：空请求体；忽略 Content-Length 读取，仍消费 body 以保持连接正确。
        try:
            length = int(self.headers.get("Content-Length", "0") or "0")
        except ValueError:
            length = 0
        if length > 0:
            self.rfile.read(length)
        with self.state.lock:
            item = self.state.reminders.get(reminder_id)
            if item is None or item["status"] not in ("OPEN", "FOLLOWED_UP"):
                self.state.record("POST", path, 404, f"follow_up {reminder_id} missing/closed")
                self._send(404, {"error": "not_found"})
                return
            item["status"] = "FOLLOWED_UP"
            self.state.record("POST", path, 200, f"follow_up {reminder_id} FOLLOWED_UP")
            self._send(200, {"id": reminder_id, "status": "FOLLOWED_UP"})
        return


def validate_report(body: dict) -> str | None:
    unknown = set(body.keys()) - ALLOWED_TOP
    if unknown:
        return "unknown_field"
    required = {
        "eventId", "sessionId", "version", "source", "segment",
        "needReminder", "topic", "intent", "priority", "summary",
    }
    if not required.issubset(body.keys()):
        return "missing_field"
    if not isinstance(body["eventId"], str) or not body["eventId"].strip():
        return "invalid_eventId"
    if not isinstance(body["sessionId"], str) or not body["sessionId"].strip():
        return "invalid_sessionId"
    if body["version"] != 1:
        return "invalid_version"
    if body["source"] != "android_mic":
        return "invalid_source"
    if body["topic"] not in TOPICS:
        return "invalid_topic"
    if body["intent"] not in INTENTS:
        return "invalid_intent"
    if body["priority"] not in PRIORITIES:
        return "invalid_priority"
    if not isinstance(body["needReminder"], bool):
        return "invalid_needReminder"
    if not isinstance(body["summary"], str):
        return "invalid_summary"
    seg = body["segment"]
    if not isinstance(seg, dict) or set(seg.keys()) != ALLOWED_SEGMENT:
        return "invalid_segment"
    if not isinstance(seg["startedAt"], str) or not seg["startedAt"].strip():
        return "invalid_startedAt"
    if not isinstance(seg["startMs"], int) or isinstance(seg["startMs"], bool):
        return "invalid_startMs"
    if not isinstance(seg["endMs"], int) or isinstance(seg["endMs"], bool):
        return "invalid_endMs"
    if seg["startMs"] < 0 or seg["endMs"] < seg["startMs"]:
        return "invalid_segment_range"
    intent = body["intent"]
    if intent == "ALERT":
        if body["priority"] != "URGENT" or body["topic"] != "URGENT" or body["needReminder"] is not True:
            return "invalid_alert_mapping"
    if intent == "OPEN" and body["needReminder"] is not True:
        return "invalid_open_mapping"
    if intent in ("IGNORE", "RESOLVED", "DENY") and body["needReminder"] is not False:
        return "invalid_ignore_mapping"
    if intent in ("RESOLVED", "DENY") and body["summary"] != "":
        return "invalid_close_summary"
    target = body.get("targetReminderId")
    if target is not None and (not isinstance(target, str) or not target.strip()):
        return "invalid_targetReminderId"
    if intent not in ("RESOLVED", "DENY") and "targetReminderId" in body:
        return "unexpected_targetReminderId"
    return None


def make_server(host: str = "127.0.0.1", port: int = 8000) -> tuple[ThreadingHTTPServer, StubState]:
    state = StubState()
    server = ThreadingHTTPServer((host, port), StubHandler)
    server.state = state  # type: ignore[attr-defined]
    return server, state


def main() -> None:
    parser = argparse.ArgumentParser(description="Xiaoan V2 A10 contract stub (synthetic data only)")
    parser.add_argument("--host", default="127.0.0.1")
    parser.add_argument("--port", type=int, default=8000)
    args = parser.parse_args()
    server, _ = make_server(args.host, args.port)
    print(f"A10_STUB_LISTENING http://{args.host}:{args.port} (synthetic data only)", flush=True)
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        pass
    finally:
        server.server_close()


if __name__ == "__main__":
    main()
