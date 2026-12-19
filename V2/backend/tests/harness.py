"""Test harness: in-process live server, HTTP client, and raw WebSocket client."""

from __future__ import annotations

import base64
import http.client
import json
import os
import secrets
import socket
import struct
import sys
import tempfile
import threading
import time
from dataclasses import dataclass
from pathlib import Path
from typing import Any

BACKEND_ROOT = Path(__file__).resolve().parent.parent
if str(BACKEND_ROOT) not in sys.path:
    sys.path.insert(0, str(BACKEND_ROOT))

from server import build_server

TOKEN_KEYS = ("ANBAN_ELDER_TOKEN", "ANBAN_FAMILY_TOKEN")
MISSING = object()


@dataclass
class Response:
    status: int
    headers: dict[str, str]
    body: bytes
    json: Any

    @property
    def text(self) -> str:
        return self.body.decode("utf-8", errors="replace")


class RunningServer:
    def __init__(
        self,
        data_dir: str | Path | None = None,
        tokens: tuple[str, str] | None = None,
        quiet: bool = True,
    ) -> None:
        self._owned_tmp = None
        if data_dir is None:
            self._owned_tmp = tempfile.TemporaryDirectory(prefix="anban-test-")
            data_dir = self._owned_tmp.name
        self.data_dir = Path(data_dir)
        self.tokens = tokens or (
            "elder-" + secrets.token_urlsafe(24),
            "family-" + secrets.token_urlsafe(24),
        )
        self.quiet = quiet
        self._old_env: dict[str, str | None] = {}
        self.httpd = None
        self.store = None
        self.hub = None
        self.thread = None
        self.port = None

    def __enter__(self) -> "RunningServer":
        for key, value in zip(TOKEN_KEYS, self.tokens):
            self._old_env[key] = os.environ.get(key)
            os.environ[key] = value
        try:
            self.httpd, self.store, self.hub, _config = build_server(
                host="127.0.0.1",
                port=0,
                data_dir=str(self.data_dir),
                quiet=self.quiet,
            )
            self.port = int(self.httpd.server_address[1])
            self.thread = threading.Thread(
                target=self.httpd.serve_forever,
                kwargs={"poll_interval": 0.02},
                daemon=True,
            )
            self.thread.start()
        except Exception:
            self._restore_env()
            if self._owned_tmp is not None:
                self._owned_tmp.cleanup()
            raise
        return self

    def __exit__(self, exc_type, exc, tb) -> None:
        try:
            if self.httpd is not None:
                self.httpd.shutdown()
            if self.thread is not None:
                self.thread.join(timeout=3)
            if self.httpd is not None:
                self.httpd.server_close()
            if self.hub is not None:
                self.hub.close_all()
            if self.store is not None:
                self.store.close()
        finally:
            self._restore_env()
            if self._owned_tmp is not None:
                self._owned_tmp.cleanup()

    def _restore_env(self) -> None:
        for key, old in self._old_env.items():
            if old is None:
                os.environ.pop(key, None)
            else:
                os.environ[key] = old
        self._old_env.clear()


class ApiClient:
    def __init__(self, port: int) -> None:
        self.port = port

    def request(
        self,
        method: str,
        path: str,
        *,
        token: str | None = None,
        body: Any = MISSING,
        raw_body: bytes | None = None,
        headers: dict[str, str] | None = None,
        timeout: float = 3.0,
    ) -> Response:
        request_headers = dict(headers or {})
        if token is not None:
            request_headers["Authorization"] = f"Bearer {token}"
        data: bytes | None
        if raw_body is not None:
            data = raw_body
        elif body is MISSING or body is None:
            data = None
        elif isinstance(body, (bytes, bytearray)):
            data = bytes(body)
        else:
            data = json.dumps(body, ensure_ascii=False).encode("utf-8")
            request_headers.setdefault("Content-Type", "application/json; charset=utf-8")

        conn = http.client.HTTPConnection("127.0.0.1", self.port, timeout=timeout)
        try:
            conn.request(method, path, body=data, headers=request_headers)
            raw = conn.getresponse()
            payload = raw.read()
            response_headers = {k.lower(): v for k, v in raw.getheaders()}
            parsed = None
            if payload and "application/json" in response_headers.get(
                "content-type", ""
            ):
                parsed = json.loads(payload.decode("utf-8"))
            return Response(raw.status, response_headers, payload, parsed)
        finally:
            conn.close()


class WsConnection:
    def __init__(self, port: int, token: str | None = None) -> None:
        self.port = int(port)
        self.sock = socket.create_connection(("127.0.0.1", self.port), timeout=3.0)
        self.sock.settimeout(3.0)
        self.buffer = bytearray()
        key = base64.b64encode(os.urandom(16)).decode("ascii")
        lines = [
            "GET /api/v1/child/stream HTTP/1.1",
            f"Host: 127.0.0.1:{self.port}",
            "Upgrade: websocket",
            "Connection: Upgrade",
            "Sec-WebSocket-Version: 13",
            f"Sec-WebSocket-Key: {key}",
        ]
        if token is not None:
            lines.append(f"Authorization: Bearer {token}")
        self.sock.sendall(("\r\n".join(lines) + "\r\n\r\n").encode("ascii"))

        deadline = time.monotonic() + 3.0
        while b"\r\n\r\n" not in self.buffer:
            remaining = deadline - time.monotonic()
            if remaining <= 0:
                raise TimeoutError("websocket handshake timed out")
            self.sock.settimeout(remaining)
            chunk = self.sock.recv(4096)
            if not chunk:
                raise EOFError("connection closed during websocket handshake")
            self.buffer.extend(chunk)
        split_at = self.buffer.index(b"\r\n\r\n") + 4
        raw_head = bytes(self.buffer[:split_at]).decode("latin1")
        del self.buffer[:split_at]
        head_lines = raw_head.split("\r\n")
        self.status_line = head_lines[0]
        self.status = int(self.status_line.split(" ", 2)[1])
        self.headers: dict[str, str] = {}
        for line in head_lines[1:]:
            if ":" in line:
                name, value = line.split(":", 1)
                self.headers[name.strip().lower()] = value.strip()

    def read_http_body(self) -> bytes:
        length = int(self.headers.get("content-length", "0"))
        return self._recv_exact(length, time.monotonic() + 3.0)

    def _recv_exact(self, count: int, deadline: float) -> bytes:
        while len(self.buffer) < count:
            remaining = deadline - time.monotonic()
            if remaining <= 0:
                raise TimeoutError("timed out waiting for data")
            self.sock.settimeout(remaining)
            chunk = self.sock.recv(4096)
            if not chunk:
                raise EOFError("connection closed")
            self.buffer.extend(chunk)
        result = bytes(self.buffer[:count])
        del self.buffer[:count]
        return result

    def _send_masked(self, opcode: int, payload: bytes = b"") -> None:
        mask = os.urandom(4)
        length = len(payload)
        first = 0x80 | opcode
        if length < 126:
            header = bytes((first, 0x80 | length))
        elif length < 65536:
            header = bytes((first, 0x80 | 126)) + struct.pack("!H", length)
        else:
            header = bytes((first, 0x80 | 127)) + struct.pack("!Q", length)
        masked = bytes(byte ^ mask[i % 4] for i, byte in enumerate(payload))
        self.sock.sendall(header + mask + masked)

    def _read_frame(self, deadline: float) -> tuple[int, bytes]:
        head = self._recv_exact(2, deadline)
        first, second = head[0], head[1]
        opcode = first & 0x0F
        masked = bool(second & 0x80)
        length = second & 0x7F
        if length == 126:
            length = struct.unpack("!H", self._recv_exact(2, deadline))[0]
        elif length == 127:
            length = struct.unpack("!Q", self._recv_exact(8, deadline))[0]
        mask = self._recv_exact(4, deadline) if masked else None
        payload = self._recv_exact(length, deadline)
        if mask is not None:
            payload = bytes(byte ^ mask[i % 4] for i, byte in enumerate(payload))
        return opcode, payload

    def send_ping(self, payload: bytes = b"ping") -> None:
        self._send_masked(0x9, payload)

    def expect_pong(self, payload: bytes = b"ping", timeout: float = 1.5) -> None:
        deadline = time.monotonic() + timeout
        while True:
            opcode, frame = self._read_frame(deadline)
            if opcode == 0xA:
                if frame != payload:
                    raise AssertionError(
                        f"unexpected pong payload: {frame!r} != {payload!r}"
                    )
                return
            if opcode == 0x8:
                raise EOFError("server sent close frame")
            if opcode == 0x9:
                self._send_masked(0xA, frame)
                continue
            raise AssertionError(f"expected pong, got opcode {opcode}")

    def recv_text(self, timeout: float = 1.5) -> str:
        deadline = time.monotonic() + timeout
        while True:
            opcode, payload = self._read_frame(deadline)
            if opcode == 0x9:
                self._send_masked(0xA, payload)
                continue
            if opcode == 0x8:
                raise EOFError("server sent close frame")
            if opcode == 0x1:
                return payload.decode("utf-8")
            raise AssertionError(f"unexpected websocket opcode: {opcode}")

    def recv_change(self, timeout: float = 1.5) -> dict[str, Any]:
        payload = json.loads(self.recv_text(timeout))
        return payload

    def expect_no_message(self, timeout: float = 0.35) -> bool:
        try:
            message = self.recv_text(timeout)
        except (TimeoutError, socket.timeout):
            return True
        raise AssertionError(f"unexpected websocket message: {message!r}")

    def close(self) -> None:
        try:
            self._send_masked(0x8, struct.pack("!H", 1000))
        except OSError:
            pass
        try:
            self.sock.close()
        except OSError:
            pass


def open_ws(port: int, token: str | None = None) -> WsConnection:
    return WsConnection(port, token)
