"""HTTP API, same-origin family page hosting, and WebSocket upgrade."""

from __future__ import annotations

import hmac
import json
import re
import sys
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from typing import Any
from urllib.parse import unquote, urlsplit

from . import __version__
from .ask import AnswerService, AskError
from .assist import Assist, AssistError
from .store import ReminderStore
from .validation import ValidationError, validate_report
from .ws import (
    ConnectionClosed,
    WsClient,
    WsHub,
    websocket_accept,
    validate_key,
)

MAX_BODY_BYTES = 64 * 1024
FOLLOWUP_RE = re.compile(r"^/api/v1/inbox/([^/]+)/follow-up$")
STATIC_NAME_RE = re.compile(r"^[A-Za-z0-9._-]+$")
STATIC_TYPES = {
    ".html": "text/html; charset=utf-8",
    ".js": "text/javascript; charset=utf-8",
    ".css": "text/css; charset=utf-8",
    ".svg": "image/svg+xml",
    ".png": "image/png",
    ".ico": "image/x-icon",
}
HTML_CSP = (
    "default-src 'self'; script-src 'self'; style-src 'self' 'unsafe-inline'; "
    "connect-src 'self'; img-src 'self' data:; font-src 'self'; "
    "base-uri 'none'; form-action 'self'; frame-ancestors 'none'"
)


class AnbanHTTPServer(ThreadingHTTPServer):
    daemon_threads = True
    allow_reuse_address = True
    request_queue_size = 64

    def __init__(
        self,
        server_address: tuple[str, int],
        *,
        elder_token: str,
        family_token: str,
        store: ReminderStore,
        hub: WsHub,
        web_dir: Path,
        quiet: bool = False,
    ) -> None:
        self.elder_token = elder_token
        self.family_token = family_token
        self.store = store
        self.assist = Assist(store.db_path.parent / "conversations")
        self.answerer = AnswerService()
        self.hub = hub
        self.web_dir = Path(web_dir).resolve()
        self.quiet = quiet
        self.local_family_demo = False
        super().__init__(server_address, AnbanRequestHandler)


class AnbanRequestHandler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"
    server_version = "AnbanV2"
    sys_version = ""

    @property
    def app(self) -> AnbanHTTPServer:
        return self.server  # type: ignore[return-value]

    def version_string(self) -> str:
        return f"AnbanV2/{__version__}"

    def log_message(self, format: str, *args: Any) -> None:
        # Intentionally do not log headers, request bodies, or query strings.
        return

    def log_request(self, code: Any = "-", size: Any = "-") -> None:
        if self.app.quiet:
            return
        path = urlsplit(getattr(self, "path", "")).path
        command = getattr(self, "command", "-")
        sys.stderr.write(f"{self.log_date_time_string()} {command} {path} {code}\n")

    # ---------- response helpers ----------

    def _send_bytes(
        self,
        status: int,
        body: bytes,
        content_type: str,
        *,
        headers: dict[str, str] | None = None,
        close: bool = False,
    ) -> None:
        self.send_response(status)
        self.send_header("Content-Type", content_type)
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Cache-Control", "no-store")
        self.send_header("X-Content-Type-Options", "nosniff")
        self.send_header("Referrer-Policy", "no-referrer")
        if headers:
            for key, value in headers.items():
                self.send_header(key, value)
        if close:
            self.close_connection = True
            self.send_header("Connection", "close")
        self.end_headers()
        if self.command != "HEAD":
            self.wfile.write(body)

    def _send_json(
        self,
        status: int,
        payload: dict[str, Any],
        *,
        headers: dict[str, str] | None = None,
        close: bool = False,
    ) -> None:
        body = json.dumps(
            payload, ensure_ascii=False, separators=(",", ":")
        ).encode("utf-8")
        extra = dict(headers or {})
        if status == 401:
            extra.setdefault("WWW-Authenticate", "Bearer")
        self._send_bytes(
            status,
            body,
            "application/json; charset=utf-8",
            headers=extra,
            close=close,
        )

    def _error(
        self,
        status: int,
        code: str,
        *,
        headers: dict[str, str] | None = None,
        close: bool = False,
    ) -> None:
        self._send_json(status, {"error": code}, headers=headers, close=close)

    # ---------- authentication / routing helpers ----------

    def _local_family_page(self) -> bool:
        host, port = self.connection.getsockname()[:2]
        authority = f"{host}:{port}"
        return (self.app.local_family_demo and self.client_address[0] == host
                and self.headers.get_all("Host", []) == [authority]
                and self.headers.get_all("Origin", []) in ([], ["http://" + authority])
                and (self.headers.get("Sec-Fetch-Site", "none") in ("none", "same-origin")
                     or self.headers.get("Sec-Fetch-Mode") == "navigate"))

    def _authenticate(self) -> str | None:
        values = self.headers.get_all("Authorization", [])
        if (not values and self.headers.get_all("X-Xiaoan-Demo", []) == ["family"]
                and self._local_family_page()):
            return "family"
        if len(values) != 1:
            self._error(401, "unauthorized")
            return None
        parts = values[0].strip().split()
        if len(parts) != 2 or parts[0].lower() != "bearer" or not parts[1]:
            self._error(401, "unauthorized")
            return None
        token = parts[1]
        token_bytes = token.encode("utf-8", errors="surrogatepass")
        if hmac.compare_digest(
            token_bytes, self.app.elder_token.encode("utf-8")
        ):
            return "elder"
        if hmac.compare_digest(
            token_bytes, self.app.family_token.encode("utf-8")
        ):
            return "family"
        self._error(401, "unauthorized")
        return None

    def _authorize(self, role: str) -> bool:
        actual = self._authenticate()
        if actual is None:
            return False
        if actual != role:
            self._error(403, "forbidden")
            return False
        return True

    def _path(self) -> str:
        return urlsplit(self.path).path

    # ---------- HTTP methods ----------

    def do_GET(self) -> None:
        path = self._path()

        if path == "/api/v1/health":
            self._send_json(200, {"ok": True})
            return
        if path in ("/family", "/family/"):
            self._serve_web_file("index.html")
            return
        if path.startswith("/family/"):
            name = unquote(path[len("/family/") :])
            self._serve_web_file(name)
            return
        if path == "/":
            self._send_bytes(302, b"", "text/plain; charset=utf-8", headers={"Location": "/family"})
            return
        if path == "/favicon.ico":
            self._send_bytes(204, b"", "image/x-icon")
            return

        if path.startswith("/api/"):
            if path == "/api/v1/voice/reports":
                if not self._authorize("elder"):
                    return
                self._error(405, "method_not_allowed", headers={"Allow": "POST"})
                return
            if path == "/api/v1/inbox":
                if not self._authorize("family"):
                    return
                self._handle_inbox_get()
                return
            if path == "/api/v1/child/stream":
                if not self._authorize("family"):
                    return
                self._handle_websocket()
                return
            followup = FOLLOWUP_RE.fullmatch(path)
            if followup is not None:
                if not self._authorize("family"):
                    return
                self._error(405, "method_not_allowed", headers={"Allow": "POST"})
                return
            if self._authenticate() is None:
                return
            self._error(404, "not_found")
            return

        self._error(404, "not_found")

    def do_POST(self) -> None:
        path = self._path()
        if path.startswith("/api/v1/assist/"):
            role = self._authenticate()
            if not role:
                self.close_connection = True
                return
            ok, body = self._read_json_body()
            if ok:
                try:
                    reply = self.app.assist.handle(role, path[15:], body)
                except AssistError as exc:
                    self._error(exc.status, exc.code)
                else:
                    self._send_json(200, reply)
            return

        if path == "/api/v1/ask":
            role = self._authenticate()
            if not role:
                self.close_connection = True
                return
            ok, body = self._read_json_body()
            if ok:
                try:
                    if (not isinstance(body, dict)
                            or not set(body).issubset({"question", "city", "history", "memory", "related"})
                            or "question" not in body):
                        raise AskError(422, "invalid_request")
                    reply = self.app.answerer.answer(
                        body["question"], body.get("city", ""),
                        history=body.get("history"), memory=body.get("memory"), related=body.get("related"),
                    )
                except AskError as exc:
                    self._error(exc.status, exc.code)
                else:
                    self._send_json(200, reply)
            return

        if path == "/api/v1/health":
            self._error(405, "method_not_allowed", headers={"Allow": "GET"})
            return
        if path == "/api/v1/voice/reports":
            if not self._authorize("elder"):
                return
            self._handle_report_post()
            return
        if path == "/api/v1/inbox":
            if not self._authorize("family"):
                return
            self._error(405, "method_not_allowed", headers={"Allow": "GET"})
            return
        followup = FOLLOWUP_RE.fullmatch(path)
        if followup is not None:
            if not self._authorize("family"):
                return
            self._handle_followup_post(followup.group(1))
            return
        if path == "/api/v1/child/stream":
            if not self._authorize("family"):
                return
            self._error(405, "method_not_allowed", headers={"Allow": "GET"})
            return
        if path.startswith("/api/"):
            if self._authenticate() is None:
                return
            self._error(404, "not_found")
            return

        self._error(404, "not_found")

    def do_PUT(self) -> None:
        self._handle_other_method("GET, POST")

    def do_PATCH(self) -> None:
        self._handle_other_method("GET, POST")

    def do_DELETE(self) -> None:
        self._handle_other_method("GET, POST")

    def do_OPTIONS(self) -> None:
        self._handle_other_method("GET, POST")

    def do_HEAD(self) -> None:
        self._handle_other_method("GET, POST")

    def _handle_other_method(self, allow: str) -> None:
        path = self._path()
        if path == "/api/v1/health":
            self._error(405, "method_not_allowed", headers={"Allow": "GET"})
            return
        if path == "/api/v1/voice/reports":
            if not self._authorize("elder"):
                return
            self._error(405, "method_not_allowed", headers={"Allow": "POST"})
            return
        if path == "/api/v1/inbox":
            if not self._authorize("family"):
                return
            self._error(405, "method_not_allowed", headers={"Allow": "GET"})
            return
        if FOLLOWUP_RE.fullmatch(path) is not None:
            if not self._authorize("family"):
                return
            self._error(405, "method_not_allowed", headers={"Allow": "POST"})
            return
        if path == "/api/v1/child/stream":
            if not self._authorize("family"):
                return
            self._error(405, "method_not_allowed", headers={"Allow": "GET"})
            return
        if path.startswith("/api/"):
            if self._authenticate() is None:
                return
            self._error(404, "not_found")
            return
        self._error(404, "not_found")

    # ---------- request body helpers ----------

    def _read_json_body(self) -> tuple[bool, Any]:
        """Return ``(ok, payload)``; ``ok=False`` means an error was sent."""

        if self.headers.get("Transfer-Encoding"):
            self._error(422, "invalid_request", close=True)
            return False, None
        raw_length = self.headers.get("Content-Length")
        if raw_length is None:
            self._error(422, "invalid_request")
            return False, None
        try:
            length = int(raw_length)
        except ValueError:
            self._error(422, "invalid_request", close=True)
            return False, None
        if length < 0:
            self._error(422, "invalid_request", close=True)
            return False, None
        if length > MAX_BODY_BYTES:
            self._error(422, "invalid_request", close=True)
            return False, None
        try:
            raw = self.rfile.read(length)
        except OSError:
            self._error(422, "invalid_request", close=True)
            return False, None
        if len(raw) != length:
            self._error(422, "invalid_request", close=True)
            return False, None
        try:
            text = raw.decode("utf-8")
            payload = json.loads(
                text,
                parse_constant=lambda _value: (_ for _ in ()).throw(
                    ValueError("non-finite number")
                ),
            )
        except (UnicodeDecodeError, ValueError):
            self._error(422, "invalid_request")
            return False, None
        return True, payload

    def _require_empty_body(self) -> bool:
        if self.headers.get("Transfer-Encoding"):
            self._error(422, "invalid_request", close=True)
            return False
        raw_length = self.headers.get("Content-Length")
        if raw_length is None:
            return True
        try:
            length = int(raw_length)
        except ValueError:
            self._error(422, "invalid_request", close=True)
            return False
        if length < 0:
            self._error(422, "invalid_request", close=True)
            return False
        if length == 0:
            return True
        if length <= MAX_BODY_BYTES:
            try:
                self.rfile.read(length)
                self._error(422, "invalid_request")
            except OSError:
                self._error(422, "invalid_request", close=True)
            return False
        self._error(422, "invalid_request", close=True)
        return False

    # ---------- API handlers ----------

    def _handle_report_post(self) -> None:
        ok, payload = self._read_json_body()
        if not ok:
            return
        try:
            report = validate_report(payload)
        except ValidationError:
            self._error(422, "invalid_request")
            return

        outcome = self.app.store.process_report(report)
        if outcome.changed:
            self.app.hub.broadcast_inbox_changed()
        self._send_json(
            200,
            {
                "eventId": outcome.event_id,
                "result": outcome.result,
                "reminderId": outcome.reminder_id,
            },
        )

    def _handle_inbox_get(self) -> None:
        if self.headers.get("X-Xiaoan-Care") == "weekly":
            self._send_json(200, self.app.store.family_overview())
            return
        items = self.app.store.get_inbox()
        self._send_json(200, {"items": items})

    def _handle_followup_post(self, raw_id: str) -> None:
        if not self._require_empty_body():
            return
        reminder_id = unquote(raw_id)
        if not reminder_id or "/" in reminder_id or "\x00" in reminder_id:
            self._error(404, "not_found")
            return
        outcome = self.app.store.follow_up(reminder_id)
        if outcome is None:
            self._error(404, "not_found")
            return
        if outcome.changed:
            self.app.hub.broadcast_inbox_changed()
        self._send_json(200, {"id": outcome.reminder_id, "status": outcome.status})

    # ---------- WebSocket ----------

    def _handle_websocket(self) -> None:
        upgrade = self.headers.get("Upgrade", "").strip().lower()
        connection_tokens = {
            token.strip().lower()
            for token in self.headers.get("Connection", "").split(",")
        }
        version = self.headers.get("Sec-WebSocket-Version", "").strip()
        key = self.headers.get("Sec-WebSocket-Key", "").strip()
        if (
            upgrade != "websocket"
            or "upgrade" not in connection_tokens
            or version != "13"
            or not validate_key(key)
        ):
            self._error(400, "bad_websocket_request")
            return

        accept = websocket_accept(key)
        response = (
            "HTTP/1.1 101 Switching Protocols\r\n"
            "Upgrade: websocket\r\n"
            "Connection: Upgrade\r\n"
            f"Sec-WebSocket-Accept: {accept}\r\n"
            "\r\n"
        )
        self.wfile.write(response.encode("ascii"))
        self.wfile.flush()

        client = WsClient(self.connection, self.rfile)
        self.app.hub.add(client)
        try:
            client.run_reader()
        finally:
            self.app.hub.remove(client)
            self.close_connection = True

    # ---------- same-origin web ----------

    def _serve_web_file(self, name: str) -> None:
        if not name or not STATIC_NAME_RE.fullmatch(name) or name.startswith("."):
            self._error(404, "not_found")
            return
        suffix = Path(name).suffix.lower()
        content_type = STATIC_TYPES.get(suffix)
        if content_type is None:
            self._error(404, "not_found")
            return
        family_dir = (self.app.web_dir / "family").resolve()
        target = (family_dir / name).resolve()
        try:
            target.relative_to(family_dir)
        except ValueError:
            self._error(404, "not_found")
            return
        if not target.is_file():
            self._error(404, "not_found")
            return
        try:
            body = target.read_bytes()
        except OSError:
            self._error(500, "web_unavailable")
            return
        headers: dict[str, str] = {}
        if suffix == ".html":
            if name == "index.html" and self._local_family_page():
                body = body.replace(b'id="auth-panel"', b'id="auth-panel" data-local-family="yes" hidden', 1)
            headers["Content-Security-Policy"] = HTML_CSP
            headers["X-Frame-Options"] = "DENY"
        self._send_bytes(200, body, content_type, headers=headers)
