"""SQLite persistence and reminder state machine."""

from __future__ import annotations

import sqlite3
import threading
from dataclasses import dataclass
from datetime import datetime, timezone
from pathlib import Path
from typing import Any

from . import care

ACTIVE_STATUSES = ("OPEN", "FOLLOWED_UP")
CLOSED_STATUSES = ("RESOLVED", "REVOKED")


def utc_now() -> str:
    return (
        datetime.now(timezone.utc)
        .replace(microsecond=0)
        .isoformat()
        .replace("+00:00", "Z")
    )


@dataclass(frozen=True)
class ReportOutcome:
    event_id: str
    result: str
    reminder_id: str | None
    changed: bool


@dataclass(frozen=True)
class FollowUpOutcome:
    reminder_id: str
    status: str
    changed: bool


class ReminderStore:
    """Serializes state transitions through one SQLite connection and a lock.

    Each mutation and its event-id deduplication record commit atomically before
    the HTTP layer broadcasts ``inbox_changed``.
    """

    def __init__(self, db_path: Path) -> None:
        self.db_path = Path(db_path)
        self.db_path.parent.mkdir(parents=True, exist_ok=True)
        self._lock = threading.RLock()
        self._conn = sqlite3.connect(
            str(self.db_path),
            check_same_thread=False,
            isolation_level=None,
            timeout=5.0,
        )
        self._conn.row_factory = sqlite3.Row
        with self._lock:
            self._conn.execute("PRAGMA journal_mode=WAL")
            self._conn.execute("PRAGMA synchronous=NORMAL")
            self._conn.execute("PRAGMA foreign_keys=ON")
            self._conn.execute("PRAGMA busy_timeout=5000")
            self._create_schema()

    def _create_schema(self) -> None:
        self._conn.executescript(
            """
            CREATE TABLE IF NOT EXISTS reminders (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                topic TEXT NOT NULL CHECK (topic IN ('REPAIR', 'OTHER', 'URGENT')),
                summary TEXT NOT NULL,
                status TEXT NOT NULL CHECK (
                    status IN ('OPEN', 'FOLLOWED_UP', 'RESOLVED', 'REVOKED')
                ),
                priority TEXT NOT NULL CHECK (priority IN ('NORMAL', 'URGENT')),
                created_at TEXT NOT NULL,
                updated_at TEXT NOT NULL,
                closed_at TEXT
            );

            CREATE TABLE IF NOT EXISTS events (
                event_id TEXT PRIMARY KEY,
                result TEXT NOT NULL,
                reminder_id TEXT,
                processed_at TEXT NOT NULL
            );

            CREATE INDEX IF NOT EXISTS idx_reminders_active
                ON reminders (priority, id);
            CREATE INDEX IF NOT EXISTS idx_event_mentions ON events(reminder_id, result, processed_at);
            CREATE INDEX IF NOT EXISTS idx_event_time ON events(result, processed_at);
            CREATE TABLE IF NOT EXISTS lamp_history (
                event_id TEXT PRIMARY KEY REFERENCES events(event_id),
                issue TEXT NOT NULL
            );
            """
        )

    def close(self) -> None:
        with self._lock:
            self._conn.close()

    @staticmethod
    def _api_id(row_id: int) -> str:
        return f"r-{row_id}"

    @staticmethod
    def _row_to_item(row: sqlite3.Row) -> dict[str, Any]:
        return {
            "id": f"r-{row['id']}",
            "category": row["topic"],
            "summary": row["summary"],
            "status": row["status"],
            "createdAt": row["created_at"],
            "priority": row["priority"],
        }

    def get_inbox(self) -> list[dict[str, Any]]:
        with self._lock:
            rows = self._conn.execute(
                """
                SELECT id, topic, summary, status, priority, created_at
                FROM reminders
                WHERE status IN ('OPEN', 'FOLLOWED_UP')
                ORDER BY
                    CASE priority WHEN 'URGENT' THEN 0 ELSE 1 END,
                    id DESC
                """
            ).fetchall()
            return [self._row_to_item(row) for row in rows]

    def family_overview(self):
        with self._lock:
            items = self.get_inbox()
            return {"items": items, "weekly": care.weekly(self._conn, items, utc_now())}

    def process_report(self, report: dict[str, Any]) -> ReportOutcome:
        """Apply a validated report atomically and idempotently."""

        event_id = report["eventId"]
        intent = report["intent"]
        topic = report["topic"]
        summary = care.stable_summary(topic, report["summary"])
        priority = report["priority"]
        target_id = report.get("targetReminderId")

        with self._lock:
            self._conn.execute("BEGIN IMMEDIATE")
            try:
                duplicate = self._conn.execute(
                    "SELECT result, reminder_id FROM events WHERE event_id = ?",
                    (event_id,),
                ).fetchone()
                if duplicate is not None:
                    self._conn.execute("COMMIT")
                    return ReportOutcome(
                        event_id=event_id,
                        result="DUPLICATE",
                        reminder_id=duplicate["reminder_id"],
                        changed=False,
                    )

                now = utc_now()
                changed = False
                reminder_id: str | None = None

                repeat = care.find_repeat(self._conn, topic, summary, now) if intent == "OPEN" else None
                if repeat:
                    reminder_id = self._api_id(repeat["id"])
                    # Keep the existing client contract and link all mentions to the same card.
                    result = "CREATED"
                    changed = repeat["summary"] != summary
                    if changed:
                        self._conn.execute(
                            "UPDATE reminders SET summary=?, updated_at=?, status='OPEN' WHERE id=?",
                            (summary, now, repeat["id"]),
                        )
                elif intent in {"OPEN", "ALERT"}:
                    cursor = self._conn.execute(
                        """
                        INSERT INTO reminders
                            (topic, summary, status, priority, created_at, updated_at)
                        VALUES (?, ?, 'OPEN', ?, ?, ?)
                        """,
                        (topic, summary, priority, now, now),
                    )
                    reminder_id = self._api_id(int(cursor.lastrowid))
                    result = "CREATED"
                    changed = True
                elif intent == "IGNORE":
                    result = "IGNORED"
                else:
                    target = None
                    if isinstance(target_id, str):
                        target = self._conn.execute(
                            """
                            SELECT id, status, priority
                            FROM reminders
                            WHERE ('r-' || id) = ?
                            """,
                            (target_id,),
                        ).fetchone()

                    is_match = (
                        target is not None
                        and target["status"] in ACTIVE_STATUSES
                        and target["priority"] == "NORMAL"
                    )
                    if not is_match:
                        result = "IGNORED"
                    else:
                        status = "RESOLVED" if intent == "RESOLVED" else "REVOKED"
                        self._conn.execute(
                            """
                            UPDATE reminders
                            SET status = ?, updated_at = ?, closed_at = ?
                            WHERE id = ?
                            """,
                            (status, now, now, target["id"]),
                        )
                        result = status
                        reminder_id = self._api_id(target["id"])
                        changed = True

                self._conn.execute(
                    """
                    INSERT INTO events (event_id, result, reminder_id, processed_at)
                    VALUES (?, ?, ?, ?)
                    """,
                    (event_id, result, reminder_id, now),
                )
                if intent == "OPEN" and topic == "REPAIR":
                    lamp = care.LAMP.match(summary)
                    if lamp:
                        self._conn.execute("INSERT INTO lamp_history VALUES (?, ?)", (event_id, lamp["issue"]))
                if result == "REVOKED":
                    self._conn.execute(
                        "DELETE FROM lamp_history WHERE event_id IN (SELECT event_id FROM events WHERE reminder_id=?)",
                        (reminder_id,),
                    )
                self._conn.execute("COMMIT")
            except Exception:
                self._conn.execute("ROLLBACK")
                raise

            return ReportOutcome(
                event_id=event_id,
                result=result,
                reminder_id=reminder_id,
                changed=changed,
            )

    def follow_up(self, reminder_id: str) -> FollowUpOutcome | None:
        """Mark one active reminder as FOLLOWED_UP. Closed/missing -> None."""

        with self._lock:
            self._conn.execute("BEGIN IMMEDIATE")
            try:
                row = self._conn.execute(
                    """
                    SELECT id, status
                    FROM reminders
                    WHERE ('r-' || id) = ?
                    """,
                    (reminder_id,),
                ).fetchone()
                if row is None or row["status"] not in ACTIVE_STATUSES:
                    self._conn.execute("ROLLBACK")
                    return None

                changed = row["status"] == "OPEN"
                if changed:
                    self._conn.execute(
                        """
                        UPDATE reminders
                        SET status = 'FOLLOWED_UP', updated_at = ?
                        WHERE id = ?
                        """,
                        (utc_now(), row["id"]),
                    )
                self._conn.execute("COMMIT")
            except Exception:
                self._conn.execute("ROLLBACK")
                raise

            return FollowUpOutcome(
                reminder_id=reminder_id,
                status="FOLLOWED_UP",
                changed=changed,
            )
