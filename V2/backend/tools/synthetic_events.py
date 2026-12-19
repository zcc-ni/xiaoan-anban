#!/usr/bin/env python3
"""B30 synthetic event tool for Anban V2.

Only fixed synthetic summaries are accepted; the tool never reads real voice
recordings, transcripts, or arbitrary summary text. Tokens are resolved from
runtime environment variables or a local config.json and are never printed.
"""

from __future__ import annotations

import argparse
import copy
import json
import os
import secrets
import sys
import tempfile
import urllib.error
import urllib.request
from datetime import datetime, timezone
from pathlib import Path
from typing import Any

FIXED_REPAIR_SUMMARY = "家里可能需要修灯，方便时联系确认。"
FIXED_OTHER_SUMMARY = "家里可能有事，方便时联系确认。"
FIXED_ALERT_SUMMARY = "老人端检测到可能的安全求助，请立即联系确认。"

DEFAULT_URL = "http://127.0.0.1:8000"
DEFAULT_SESSION_ID = "sess-b30-synthetic"
STATE_FILENAME = "synthetic-b30-state.json"
STATE_VERSION = 1


class ToolError(Exception):
    def __init__(self, message: str, exit_code: int = 1, code: str | None = None):
        super().__init__(message)
        self.exit_code = exit_code
        self.code = code


def utc_now() -> str:
    return (
        datetime.now(timezone.utc)
        .replace(microsecond=0)
        .isoformat()
        .replace("+00:00", "Z")
    )


def resolve_data_dir(args: argparse.Namespace) -> Path:
    raw = args.data_dir or os.environ.get("ANBAN_DATA_DIR")
    if raw:
        return Path(raw).expanduser().resolve()
    return (Path(tempfile.gettempdir()) / "anban-v2").resolve()


def resolve_state_path(args: argparse.Namespace) -> Path:
    if args.state_file:
        return Path(args.state_file).expanduser().resolve()
    return resolve_data_dir(args) / STATE_FILENAME


def resolve_config_path(args: argparse.Namespace) -> Path:
    if args.config:
        return Path(args.config).expanduser().resolve()
    return resolve_data_dir(args) / "config.json"


def resolve_base_url(args: argparse.Namespace) -> str:
    raw = args.url or os.environ.get("ANBAN_URL") or DEFAULT_URL
    return raw.strip().rstrip("/")


def resolve_token(role: str, args: argparse.Namespace) -> str:
    env_name = "ANBAN_ELDER_TOKEN" if role == "elder" else "ANBAN_FAMILY_TOKEN"
    config_key = "elderToken" if role == "elder" else "familyToken"
    from_env = os.environ.get(env_name, "").strip()
    if from_env:
        return from_env
    config_path = resolve_config_path(args)
    if config_path.is_file():
        try:
            config = json.loads(config_path.read_text(encoding="utf-8"))
        except (OSError, ValueError) as exc:
            raise ToolError(
                f"cannot read local token config: {config_path}", 2, "config_error"
            ) from exc
        value = config.get(config_key) if isinstance(config, dict) else None
        if isinstance(value, str) and value.strip():
            return value.strip()
    raise ToolError(
        f"missing {env_name}; set it in this local process or provide --config/--data-dir",
        2,
        "missing_token",
    )


def validate_identifier(value: str, name: str) -> str:
    if not isinstance(value, str) or not value.strip():
        raise ToolError(f"{name} must not be empty", 2, "invalid_argument")
    if len(value) > 200:
        raise ToolError(f"{name} is too long", 2, "invalid_argument")
    if any(ch.isspace() for ch in value):
        raise ToolError(f"{name} must not contain whitespace", 2, "invalid_argument")
    return value


def make_event_id(prefix: str) -> str:
    stamp = datetime.now(timezone.utc).strftime("%Y%m%dT%H%M%SZ")
    return f"evt-b30-{prefix}-{stamp}-{secrets.token_hex(3)}"


def load_state(path: Path) -> dict[str, Any]:
    if not path.exists():
        return {"version": STATE_VERSION, "events": {}, "order": []}
    try:
        data = json.loads(path.read_text(encoding="utf-8"))
    except (OSError, ValueError) as exc:
        raise ToolError(f"cannot read local state file: {path}", 2, "state_error") from exc
    if not isinstance(data, dict) or not isinstance(data.get("events"), dict):
        raise ToolError(f"invalid local state file: {path}", 2, "state_error")
    if not isinstance(data.get("order"), list):
        raise ToolError(f"invalid local state file: {path}", 2, "state_error")
    return data


def save_state(path: Path, state: dict[str, Any]) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    temp_path = path.with_name(path.name + ".tmp")
    temp_path.write_text(
        json.dumps(state, ensure_ascii=False, indent=2) + "\n", encoding="utf-8"
    )
    os.replace(temp_path, path)


def _request_json(
    method: str,
    url: str,
    *,
    token: str,
    payload: dict[str, Any] | None = None,
    timeout: float = 10.0,
) -> Any:
    headers = {
        "Authorization": f"Bearer {token}",
        "Accept": "application/json",
    }
    data = None
    if payload is not None:
        headers["Content-Type"] = "application/json; charset=utf-8"
        data = json.dumps(payload, ensure_ascii=False, separators=(",", ":")).encode(
            "utf-8"
        )
    request = urllib.request.Request(url, data=data, method=method, headers=headers)
    opener = urllib.request.build_opener(urllib.request.ProxyHandler({}))
    try:
        with opener.open(request, timeout=timeout) as response:
            raw = response.read().decode("utf-8")
            return json.loads(raw)
    except urllib.error.HTTPError as exc:
        error_code = f"http_{exc.code}"
        try:
            body = json.loads(exc.read().decode("utf-8", errors="replace"))
            if isinstance(body, dict) and isinstance(body.get("error"), str):
                error_code = body["error"]
        except (ValueError, OSError):
            pass
        raise ToolError(
            f"server returned HTTP {exc.code} ({error_code})",
            1,
            error_code,
        ) from exc
    except urllib.error.URLError as exc:
        raise ToolError(
            "cannot reach backend; verify the server is running and --url is correct",
            1,
            "connection_failed",
        ) from exc
    except (TimeoutError, ValueError, OSError) as exc:
        raise ToolError(
            "backend response was not valid JSON or timed out", 1, "bad_response"
        ) from exc


def post_report(
    args: argparse.Namespace, payload: dict[str, Any], *, token_role: str = "elder"
) -> dict[str, Any]:
    token = resolve_token(token_role, args)
    base_url = resolve_base_url(args)
    response = _request_json(
        "POST", f"{base_url}/api/v1/voice/reports", token=token, payload=payload
    )
    if not isinstance(response, dict) or not isinstance(response.get("result"), str):
        raise ToolError("backend report response missing result", 1, "bad_response")
    if response.get("eventId") != payload.get("eventId"):
        raise ToolError("backend report response eventId mismatch", 1, "bad_response")
    return response


def build_segment() -> dict[str, Any]:
    return {"startedAt": utc_now(), "startMs": 0, "endMs": 5600}


def build_normal_payload(
    *,
    event_id: str,
    session_id: str,
    topic: str,
) -> dict[str, Any]:
    summary = FIXED_REPAIR_SUMMARY if topic == "REPAIR" else FIXED_OTHER_SUMMARY
    return {
        "eventId": event_id,
        "sessionId": session_id,
        "version": 1,
        "source": "android_mic",
        "segment": build_segment(),
        "needReminder": True,
        "topic": topic,
        "intent": "OPEN",
        "priority": "NORMAL",
        "summary": summary,
    }


def build_urgent_payload(*, event_id: str, session_id: str) -> dict[str, Any]:
    return {
        "eventId": event_id,
        "sessionId": session_id,
        "version": 1,
        "source": "android_mic",
        "segment": build_segment(),
        "needReminder": True,
        "topic": "URGENT",
        "intent": "ALERT",
        "priority": "URGENT",
        "summary": FIXED_ALERT_SUMMARY,
    }


def build_close_payload(
    *,
    event_id: str,
    session_id: str,
    target_reminder_id: str,
    intent: str,
) -> dict[str, Any]:
    return {
        "eventId": event_id,
        "sessionId": session_id,
        "version": 1,
        "source": "android_mic",
        "segment": build_segment(),
        "needReminder": False,
        "topic": "REPAIR",
        "intent": intent,
        "priority": "NORMAL",
        "summary": "",
        "targetReminderId": target_reminder_id,
    }


def submit_new_event(
    args: argparse.Namespace,
    *,
    action: str,
    kind: str,
    payload: dict[str, Any],
    extra: dict[str, Any] | None = None,
) -> dict[str, Any]:
    state_path = resolve_state_path(args)
    event_id = payload["eventId"]
    state = load_state(state_path)
    if event_id in state["events"]:
        raise ToolError(
            f"eventId already exists in local state: {event_id}; use replay --event-id {event_id} instead",
            2,
            "event_id_exists",
        )
    resolve_token("elder", args)

    state["events"][event_id] = {
        "kind": kind,
        "payload": copy.deepcopy(payload),
        "createdAt": utc_now(),
        "result": None,
        "reminderId": None,
    }
    if event_id not in state["order"]:
        state["order"].append(event_id)
    save_state(state_path, state)

    response = post_report(args, payload)
    state["events"][event_id]["result"] = response.get("result")
    state["events"][event_id]["reminderId"] = response.get("reminderId")
    save_state(state_path, state)

    output: dict[str, Any] = {
        "action": action,
        "eventId": response.get("eventId", event_id),
        "result": response.get("result"),
        "reminderId": response.get("reminderId"),
    }
    if extra:
        output.update(extra)
    return output


def cmd_create_normal(args: argparse.Namespace) -> dict[str, Any]:
    event_id = args.event_id or make_event_id("normal")
    validate_identifier(event_id, "eventId")
    session_id = validate_identifier(args.session_id, "sessionId")
    payload = build_normal_payload(
        event_id=event_id, session_id=session_id, topic=args.topic
    )
    return submit_new_event(
        args,
        action="create-normal",
        kind="create-normal",
        payload=payload,
        extra={"topic": args.topic, "priority": "NORMAL", "intent": "OPEN"},
    )


def cmd_create_urgent(args: argparse.Namespace) -> dict[str, Any]:
    event_id = args.event_id or make_event_id("urgent")
    validate_identifier(event_id, "eventId")
    session_id = validate_identifier(args.session_id, "sessionId")
    payload = build_urgent_payload(event_id=event_id, session_id=session_id)
    return submit_new_event(
        args,
        action="create-urgent",
        kind="create-urgent",
        payload=payload,
        extra={"topic": "URGENT", "priority": "URGENT", "intent": "ALERT"},
    )


def cmd_replay(args: argparse.Namespace) -> dict[str, Any]:
    event_id = validate_identifier(args.event_id, "eventId")
    state_path = resolve_state_path(args)
    state = load_state(state_path)
    record = state["events"].get(event_id)
    if not isinstance(record, dict) or not isinstance(record.get("payload"), dict):
        raise ToolError(
            f"eventId not found in local state: {event_id}", 2, "unknown_event_id"
        )
    payload = copy.deepcopy(record["payload"])
    if payload.get("eventId") != event_id:
        raise ToolError("local state payload eventId mismatch", 2, "state_error")
    resolve_token("elder", args)

    response = post_report(args, payload)
    replayed_at = utc_now()
    record["lastReplay"] = {
        "at": replayed_at,
        "result": response.get("result"),
        "reminderId": response.get("reminderId"),
    }
    save_state(state_path, state)
    return {
        "action": "replay",
        "eventId": response.get("eventId", event_id),
        "result": response.get("result"),
        "reminderId": response.get("reminderId"),
        "replayedAt": replayed_at,
        "originalKind": record.get("kind"),
    }


def _cmd_close(args: argparse.Namespace, intent: str) -> dict[str, Any]:
    target = validate_identifier(args.target, "targetReminderId")
    event_id = args.event_id or make_event_id("resolve" if intent == "RESOLVED" else "revoke")
    validate_identifier(event_id, "eventId")
    session_id = validate_identifier(args.session_id, "sessionId")
    payload = build_close_payload(
        event_id=event_id,
        session_id=session_id,
        target_reminder_id=target,
        intent=intent,
    )
    action = "resolve" if intent == "RESOLVED" else "revoke"
    return submit_new_event(
        args,
        action=action,
        kind=action,
        payload=payload,
        extra={"targetReminderId": target, "intent": intent},
    )


def cmd_resolve(args: argparse.Namespace) -> dict[str, Any]:
    return _cmd_close(args, "RESOLVED")


def cmd_revoke(args: argparse.Namespace) -> dict[str, Any]:
    return _cmd_close(args, "DENY")


def cmd_inbox(args: argparse.Namespace) -> dict[str, Any]:
    token = resolve_token("family", args)
    base_url = resolve_base_url(args)
    response = _request_json("GET", f"{base_url}/api/v1/inbox", token=token)
    if not isinstance(response, dict) or not isinstance(response.get("items"), list):
        raise ToolError("backend inbox response missing items", 1, "bad_response")
    return response


def cmd_events(args: argparse.Namespace) -> dict[str, Any]:
    state_path = resolve_state_path(args)
    state = load_state(state_path)
    entries = []
    for event_id in state.get("order", []):
        record = state["events"].get(event_id)
        if not isinstance(record, dict):
            continue
        payload = record.get("payload") or {}
        entry = {
            "eventId": event_id,
            "kind": record.get("kind"),
            "createdAt": record.get("createdAt"),
            "result": record.get("result"),
            "reminderId": record.get("reminderId"),
        }
        if payload.get("targetReminderId"):
            entry["targetReminderId"] = payload.get("targetReminderId")
        if isinstance(record.get("lastReplay"), dict):
            entry["lastReplay"] = record.get("lastReplay")
        entries.append(entry)
    return {"events": entries}


def build_parser() -> argparse.ArgumentParser:
    common = argparse.ArgumentParser(add_help=False)
    common.add_argument("--url", default=None, help="backend base URL (default http://127.0.0.1:8000)")
    common.add_argument("--data-dir", default=None, help="local data dir for config/state (default temp/anban-v2)")
    common.add_argument("--config", default=None, help="local token config.json path")
    common.add_argument("--state-file", default=None, help="local synthetic event state JSON path")

    parser = argparse.ArgumentParser(
        description="Anban V2 B30 synthetic event tool (fixed synthetic summaries only)"
    )
    sub = parser.add_subparsers(dest="command", required=True)

    p_normal = sub.add_parser("create-normal", parents=[common], help="create normal synthetic reminder")
    p_normal.add_argument("--topic", choices=["REPAIR", "OTHER"], default="REPAIR")
    p_normal.add_argument("--event-id", default=None)
    p_normal.add_argument("--session-id", default=DEFAULT_SESSION_ID)
    p_normal.set_defaults(func=cmd_create_normal)

    p_urgent = sub.add_parser("create-urgent", parents=[common], help="create urgent ALERT synthetic reminder")
    p_urgent.add_argument("--event-id", default=None)
    p_urgent.add_argument("--session-id", default=DEFAULT_SESSION_ID)
    p_urgent.set_defaults(func=cmd_create_urgent)

    p_replay = sub.add_parser("replay", parents=[common], help="replay an original eventId with the exact stored payload")
    p_replay.add_argument("--event-id", required=True)
    p_replay.set_defaults(func=cmd_replay)

    p_resolve = sub.add_parser("resolve", parents=[common], help="close one normal reminder by targetReminderId (RESOLVED)")
    p_resolve.add_argument("--target", required=True, help="targetReminderId returned by creation")
    p_resolve.add_argument("--event-id", default=None)
    p_resolve.add_argument("--session-id", default=DEFAULT_SESSION_ID)
    p_resolve.set_defaults(func=cmd_resolve)

    p_revoke = sub.add_parser("revoke", parents=[common], help="revoke one normal reminder by targetReminderId (DENY)")
    p_revoke.add_argument("--target", required=True, help="targetReminderId returned by creation")
    p_revoke.add_argument("--event-id", default=None)
    p_revoke.add_argument("--session-id", default=DEFAULT_SESSION_ID)
    p_revoke.set_defaults(func=cmd_revoke)

    p_inbox = sub.add_parser("inbox", parents=[common], help="read current active inbox for reconciliation")
    p_inbox.set_defaults(func=cmd_inbox)

    p_events = sub.add_parser("events", parents=[common], help="list locally recorded synthetic events")
    p_events.set_defaults(func=cmd_events)

    return parser


def main(argv: list[str] | None = None) -> int:
    parser = build_parser()
    args = parser.parse_args(argv)
    try:
        result = args.func(args)
    except ToolError as exc:
        error_payload: dict[str, Any] = {"error": exc.code or "error", "message": str(exc)}
        sys.stderr.write(json.dumps(error_payload, ensure_ascii=False) + "\n")
        return exc.exit_code
    sys.stdout.write(json.dumps(result, ensure_ascii=False, separators=(",", ":")) + "\n")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
