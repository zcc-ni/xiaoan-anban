"""Synthetic event factories for contract tests. No real audio or transcripts."""

from __future__ import annotations

from typing import Any

FIXED_ALERT_SUMMARY = "老人端检测到可能的安全求助，请立即联系确认。"
REPAIR_SUMMARY = "家里可能需要修灯，方便时联系确认。"
OTHER_SUMMARY = "家里可能有事，方便时联系确认。"


def make_report(
    event_id: str,
    *,
    intent: str = "OPEN",
    topic: str | None = None,
    priority: str | None = None,
    summary: str | None = None,
    need_reminder: bool | None = None,
    target: str | None = None,
    session_id: str = "sess-synthetic-1",
    version: int = 1,
    source: str = "android_mic",
    segment: dict[str, Any] | None = None,
    extra_top: dict[str, Any] | None = None,
    extra_segment: dict[str, Any] | None = None,
) -> dict[str, Any]:
    if topic is None:
        topic = "URGENT" if intent == "ALERT" else "REPAIR"
    if priority is None:
        priority = "URGENT" if intent == "ALERT" else "NORMAL"
    if summary is None:
        if intent == "OPEN":
            summary = REPAIR_SUMMARY
        elif intent == "ALERT":
            summary = FIXED_ALERT_SUMMARY
        else:
            summary = ""
    if need_reminder is None:
        need_reminder = intent in {"OPEN", "ALERT"}

    seg = {
        "startedAt": "2026-12-18T12:00:00Z",
        "startMs": 0,
        "endMs": 5600,
    }
    if segment is not None:
        seg = dict(segment)
    if extra_segment:
        seg.update(extra_segment)

    payload: dict[str, Any] = {
        "eventId": event_id,
        "sessionId": session_id,
        "version": version,
        "source": source,
        "segment": seg,
        "needReminder": need_reminder,
        "topic": topic,
        "intent": intent,
        "priority": priority,
        "summary": summary,
    }
    if target is not None:
        payload["targetReminderId"] = target
    if extra_top:
        payload.update(extra_top)
    return payload
