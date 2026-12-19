"""Strict request validation for the elder voice-report contract."""

from __future__ import annotations

from datetime import datetime
from typing import Any

FIXED_ALERT_SUMMARY = "老人端检测到可能的安全求助，请立即联系确认。"

TOPICS = {"REPAIR", "OTHER", "URGENT"}
INTENTS = {"OPEN", "RESOLVED", "DENY", "IGNORE", "ALERT"}
PRIORITIES = {"NORMAL", "URGENT"}

ALLOWED_KEYS = {
    "eventId",
    "sessionId",
    "version",
    "source",
    "segment",
    "needReminder",
    "topic",
    "intent",
    "priority",
    "summary",
}
TARGET_KEY = "targetReminderId"
SEGMENT_KEYS = {"startedAt", "startMs", "endMs"}


class ValidationError(ValueError):
    """The report violates the published request schema."""


def _require_object(value: Any, name: str) -> dict[str, Any]:
    if not isinstance(value, dict):
        raise ValidationError(f"{name} must be an object")
    return value


def _require_exact_keys(
    obj: dict[str, Any], required: set[str], allowed: set[str], name: str
) -> None:
    keys = set(obj.keys())
    missing = required - keys
    if missing:
        raise ValidationError(f"{name} missing required fields")
    unknown = keys - allowed
    if unknown:
        raise ValidationError(f"{name} contains unknown fields")


def _require_string(
    value: Any, name: str, *, nonempty: bool = True, max_len: int = 4096
) -> str:
    if not isinstance(value, str):
        raise ValidationError(f"{name} must be a string")
    if len(value) > max_len:
        raise ValidationError(f"{name} is too long")
    if "\x00" in value:
        raise ValidationError(f"{name} contains NUL")
    if nonempty and not value.strip():
        raise ValidationError(f"{name} must not be empty")
    return value


def _require_int(value: Any, name: str, *, minimum: int = 0) -> int:
    if type(value) is not int:
        raise ValidationError(f"{name} must be an integer")
    if value < minimum:
        raise ValidationError(f"{name} is out of range")
    return value


def _validate_started_at(value: Any) -> None:
    text = _require_string(value, "segment.startedAt", max_len=64)
    candidate = text[:-1] + "+00:00" if text.endswith(("Z", "z")) else text
    try:
        parsed = datetime.fromisoformat(candidate)
    except ValueError as exc:
        raise ValidationError("segment.startedAt must be ISO 8601") from exc
    if parsed.tzinfo is None or parsed.utcoffset() is None:
        raise ValidationError("segment.startedAt must include a timezone")


def validate_report(payload: Any) -> dict[str, Any]:
    """Validate one elder report and return the normalized, stored subset.

    Validation is intentionally strict: unknown keys at the top level or inside
    ``segment`` are rejected, including any accidental audio/transcript fields.
    """

    raw = _require_object(payload, "body")

    # Find the intent early so targetReminderId presence can be checked without
    # ever accepting arbitrary extra fields.
    allowed_for_intent = ALLOWED_KEYS
    raw_intent = raw.get("intent")
    if isinstance(raw_intent, str) and raw_intent in {"RESOLVED", "DENY"}:
        allowed_for_intent = ALLOWED_KEYS | {TARGET_KEY}
    _require_exact_keys(raw, ALLOWED_KEYS, allowed_for_intent, "body")

    event_id = _require_string(raw["eventId"], "eventId", max_len=200)
    session_id = _require_string(raw["sessionId"], "sessionId", max_len=200)
    source = _require_string(raw["source"], "source", max_len=64)

    version = raw["version"]
    if type(version) is not int or version != 1:
        raise ValidationError("version must be 1")

    segment = _require_object(raw["segment"], "segment")
    _require_exact_keys(segment, SEGMENT_KEYS, SEGMENT_KEYS, "segment")
    _validate_started_at(segment["startedAt"])
    start_ms = _require_int(segment["startMs"], "segment.startMs")
    end_ms = _require_int(segment["endMs"], "segment.endMs")
    if end_ms < start_ms:
        raise ValidationError("segment.endMs must be >= startMs")

    need_reminder = raw["needReminder"]
    if type(need_reminder) is not bool:
        raise ValidationError("needReminder must be a boolean")

    topic = raw["topic"]
    if not isinstance(topic, str) or topic not in TOPICS:
        raise ValidationError("topic is invalid")
    intent = raw["intent"]
    if not isinstance(intent, str) or intent not in INTENTS:
        raise ValidationError("intent is invalid")
    priority = raw["priority"]
    if not isinstance(priority, str) or priority not in PRIORITIES:
        raise ValidationError("priority is invalid")
    summary = _require_string(raw["summary"], "summary", nonempty=False)

    target_reminder_id: str | None = None
    if intent in {"RESOLVED", "DENY"}:
        target_reminder_id = _require_string(
            raw.get(TARGET_KEY), TARGET_KEY, max_len=200
        )
        if need_reminder is not False:
            raise ValidationError("RESOLVED/DENY requires needReminder=false")
        if summary != "":
            raise ValidationError("RESOLVED/DENY requires an empty summary")
    else:
        if TARGET_KEY in raw:
            raise ValidationError("targetReminderId is only valid for RESOLVED/DENY")

        if intent == "OPEN":
            if need_reminder is not True:
                raise ValidationError("OPEN requires needReminder=true")
            if topic not in {"REPAIR", "OTHER"} or priority != "NORMAL":
                raise ValidationError("OPEN requires a normal topic/priority")
            if not summary.strip():
                raise ValidationError("OPEN requires a non-empty summary")
        elif intent == "ALERT":
            if need_reminder is not True:
                raise ValidationError("ALERT requires needReminder=true")
            if topic != "URGENT" or priority != "URGENT":
                raise ValidationError("ALERT requires URGENT topic and priority")
            if summary != FIXED_ALERT_SUMMARY:
                raise ValidationError("ALERT summary must use the fixed template")
        else:  # IGNORE
            if need_reminder is not False:
                raise ValidationError("IGNORE requires needReminder=false")

    return {
        "eventId": event_id,
        "sessionId": session_id,
        "version": version,
        "source": source,
        "needReminder": need_reminder,
        "topic": topic,
        "intent": intent,
        "priority": priority,
        "summary": summary,
        "targetReminderId": target_reminder_id,
    }
