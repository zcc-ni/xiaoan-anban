"""Minimal RFC 6455 WebSocket support for inbox_changed broadcasts.

Python's standard library has no WebSocket server, so this module implements
only what V2 needs: authenticated upgrade in the HTTP layer, ping/pong, close,
small bounded client frames, and server-to-client JSON text broadcasts.
"""

from __future__ import annotations

import hashlib
import base64
import json
import socket
import struct
import threading
from typing import BinaryIO

WS_GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11"
MAX_FRAME_PAYLOAD = 64 * 1024

OP_CONT = 0x0
OP_TEXT = 0x1
OP_BINARY = 0x2
OP_CLOSE = 0x8
OP_PING = 0x9
OP_PONG = 0xA


class ProtocolError(Exception):
    def __init__(self, code: int = 1002, message: str = "protocol error") -> None:
        super().__init__(message)
        self.code = code


class ConnectionClosed(Exception):
    pass


def websocket_accept(key: str) -> str:
    digest = hashlib.sha1((key + WS_GUID).encode("ascii")).digest()
    return base64.b64encode(digest).decode("ascii")


def validate_key(key: str | None) -> bool:
    if not key:
        return False
    try:
        raw = base64.b64decode(key.encode("ascii"), validate=True)
    except (ValueError, UnicodeEncodeError):
        return False
    return len(raw) == 16


def encode_frame(opcode: int, payload: bytes = b"") -> bytes:
    length = len(payload)
    first = 0x80 | (opcode & 0x0F)
    if length < 126:
        header = bytes((first, length))
    elif length < 65536:
        header = bytes((first, 126)) + struct.pack("!H", length)
    else:
        header = bytes((first, 127)) + struct.pack("!Q", length)
    return header + payload


def _read_exact(rfile: BinaryIO, count: int) -> bytes:
    chunks = bytearray()
    while len(chunks) < count:
        chunk = rfile.read(count - len(chunks))
        if not chunk:
            raise ConnectionClosed("socket closed")
        chunks.extend(chunk)
    return bytes(chunks)


def read_client_frame(rfile: BinaryIO) -> tuple[bool, int, bytes]:
    header = _read_exact(rfile, 2)
    first, second = header[0], header[1]
    fin = bool(first & 0x80)
    if first & 0x70:
        raise ProtocolError(1002, "reserved bits must be zero")
    opcode = first & 0x0F
    masked = bool(second & 0x80)
    if not masked:
        raise ProtocolError(1002, "client frames must be masked")
    length = second & 0x7F
    if length == 126:
        length = struct.unpack("!H", _read_exact(rfile, 2))[0]
    elif length == 127:
        raw_len = _read_exact(rfile, 8)
        if raw_len[0] & 0x80:
            raise ProtocolError(1002, "invalid frame length")
        length = struct.unpack("!Q", raw_len)[0]
    if opcode >= 0x8 and (not fin or length > 125):
        raise ProtocolError(1002, "invalid control frame")
    if length > MAX_FRAME_PAYLOAD:
        raise ProtocolError(1009, "frame too large")
    mask = _read_exact(rfile, 4)
    payload = bytearray(_read_exact(rfile, length))
    for index in range(length):
        payload[index] ^= mask[index % 4]
    return fin, opcode, bytes(payload)


class WsClient:
    def __init__(self, sock: socket.socket, rfile: BinaryIO) -> None:
        self._sock = sock
        self._rfile = rfile
        self._send_lock = threading.Lock()
        self._closed = False

    def send_frame(self, opcode: int, payload: bytes = b"") -> None:
        frame = encode_frame(opcode, payload)
        with self._send_lock:
            if self._closed:
                raise ConnectionClosed("connection already closed")
            self._sock.sendall(frame)

    def send_change(self) -> None:
        payload = json.dumps(
            {"type": "inbox_changed"}, separators=(",", ":"), ensure_ascii=False
        ).encode("utf-8")
        self.send_frame(OP_TEXT, payload)

    def close(self, code: int = 1000, reason: str = "") -> None:
        with self._send_lock:
            if self._closed:
                return
            self._closed = True
            payload = struct.pack("!H", code) + reason.encode("utf-8")[:123]
            try:
                self._sock.sendall(encode_frame(OP_CLOSE, payload))
            except OSError:
                pass
            try:
                self._sock.shutdown(socket.SHUT_RDWR)
            except OSError:
                pass

    def run_reader(self) -> None:
        fragment_opcode: int | None = None
        fragment = bytearray()
        try:
            while True:
                fin, opcode, payload = read_client_frame(self._rfile)
                if opcode == OP_CLOSE:
                    try:
                        self.send_frame(OP_CLOSE, payload[:2] if payload else b"")
                    except (ConnectionClosed, OSError):
                        pass
                    return
                if opcode == OP_PING:
                    self.send_frame(OP_PONG, payload)
                    continue
                if opcode == OP_PONG:
                    continue
                if opcode in (OP_TEXT, OP_BINARY):
                    if fin:
                        fragment_opcode = None
                        fragment.clear()
                    else:
                        fragment_opcode = opcode
                        fragment = bytearray(payload)
                    continue
                if opcode == OP_CONT:
                    if fragment_opcode is None:
                        raise ProtocolError(1002, "unexpected continuation")
                    fragment.extend(payload)
                    if len(fragment) > MAX_FRAME_PAYLOAD:
                        raise ProtocolError(1009, "message too large")
                    if fin:
                        fragment_opcode = None
                        fragment.clear()
                    continue
                raise ProtocolError(1002, "unknown opcode")
        except (ConnectionClosed, OSError):
            return
        except ProtocolError as exc:
            self.close(exc.code, str(exc))
            return


class WsHub:
    """Thread-safe registry of authenticated family WebSocket clients."""

    def __init__(self) -> None:
        self._lock = threading.Lock()
        self._clients: set[WsClient] = set()

    def add(self, client: WsClient) -> None:
        with self._lock:
            self._clients.add(client)

    def remove(self, client: WsClient) -> None:
        with self._lock:
            self._clients.discard(client)

    def client_count(self) -> int:
        with self._lock:
            return len(self._clients)

    def broadcast_inbox_changed(self) -> None:
        with self._lock:
            clients = list(self._clients)
        for client in clients:
            try:
                client.send_change()
            except (ConnectionClosed, OSError):
                self.remove(client)
                client.close()

    def close_all(self) -> None:
        with self._lock:
            clients = list(self._clients)
            self._clients.clear()
        for client in clients:
            client.close(1001, "server shutdown")
