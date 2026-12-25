"""G1 contract regression for the Anban V2 B-side backend.

Run from the workspace root:
    powershell -ExecutionPolicy Bypass -File V2/backend/test.ps1
or:
    python V2/backend/tests/test_contract.py --report V2/backend/evidence/g1-report.json
"""

from __future__ import annotations

import argparse
import concurrent.futures
import copy
import io
import json
import os
import re
import socket
import sqlite3
import subprocess
import sys
import tempfile
import time
import unittest
from datetime import datetime, timezone
from pathlib import Path

TEST_DIR = Path(__file__).resolve().parent
BACKEND_DIR = TEST_DIR.parent
if str(TEST_DIR) not in sys.path:
    sys.path.insert(0, str(TEST_DIR))
if str(BACKEND_DIR) not in sys.path:
    sys.path.insert(0, str(BACKEND_DIR))

from fixtures import FIXED_ALERT_SUMMARY, OTHER_SUMMARY, REPAIR_SUMMARY, make_report
from harness import ApiClient, RunningServer, open_ws

SERVER_SCRIPT = BACKEND_DIR / "server.py"
ISO_UTC_RE = re.compile(r"^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}Z$")
INBOX_KEYS = {"id", "category", "summary", "status", "createdAt", "priority"}


class ContractTests(unittest.TestCase):
    maxDiff = None

    # ---------- local helpers ----------

    @staticmethod
    def api(srv: RunningServer, method: str, path: str, **kwargs):
        return ApiClient(srv.port).request(method, path, **kwargs)

    def post_report(self, srv: RunningServer, payload, *, role: str = "elder"):
        token = srv.tokens[0] if role == "elder" else srv.tokens[1]
        return self.api(srv, "POST", "/api/v1/voice/reports", token=token, body=payload)

    def get_inbox(self, srv: RunningServer):
        return self.api(srv, "GET", "/api/v1/inbox", token=srv.tokens[1])

    def follow_up(self, srv: RunningServer, reminder_id: str, *, body=None):
        return self.api(
            srv,
            "POST",
            f"/api/v1/inbox/{reminder_id}/follow-up",
            token=srv.tokens[1],
            body=body,
        )

    def assert_error(self, response, status: int, code: str) -> None:
        self.assertEqual(response.status, status, response.text)
        self.assertEqual(response.json, {"error": code}, response.text)

    def create_reminder(
        self,
        srv: RunningServer,
        event_id: str,
        *,
        intent: str = "OPEN",
        summary: str | None = None,
    ) -> str:
        payload = make_report(event_id, intent=intent, summary=summary)
        response = self.post_report(srv, payload)
        self.assertEqual(response.status, 200, response.text)
        self.assertEqual(response.json["result"], "CREATED", response.text)
        reminder_id = response.json["reminderId"]
        self.assertIsInstance(reminder_id, str)
        self.assertTrue(reminder_id.startswith("r-"))
        return reminder_id

    # ---------- B00: hosting and health ----------

    def test_health_and_same_origin_family_hosting(self) -> None:
        with RunningServer() as srv:
            health = self.api(srv, "GET", "/api/v1/health")
            self.assertEqual(health.status, 200)
            self.assertEqual(health.json, {"ok": True})
            self.assertIn("application/json", health.headers["content-type"])
            self.assertEqual(health.headers["cache-control"], "no-store")

            page = self.api(srv, "GET", "/family")
            self.assertEqual(page.status, 200)
            self.assertIn("text/html", page.headers["content-type"])
            self.assertIn("default-src 'self'", page.headers["content-security-policy"])
            self.assertIn("小安", page.text)
            self.assertNotIn(srv.tokens[0], page.text)
            self.assertNotIn(srv.tokens[1], page.text)

            for asset, content_type in (
                ("/family/styles.css", "text/css"),
                ("/family/family-core.js", "text/javascript"),
                ("/family/app.js", "text/javascript"),
            ):
                response = self.api(srv, "GET", asset)
                self.assertEqual(response.status, 200, asset)
                self.assertIn(content_type, response.headers["content-type"])

            for traversal in (
                "/family/../backend/server.py",
                "/family/%2e%2e%2fbackend%2fserver.py",
                "/family/..%5cbackend%5cserver.py",
            ):
                response = self.api(srv, "GET", traversal)
                self.assertEqual(response.status, 404, traversal)
                self.assertEqual(response.json, {"error": "not_found"})

            unknown = self.api(srv, "GET", "/api/v1/not-a-route")
            self.assert_error(unknown, 401, "unauthorized")
            unknown_auth = self.api(
                srv, "GET", "/api/v1/not-a-route", token=srv.tokens[0]
            )
            self.assert_error(unknown_auth, 404, "not_found")

            self.assert_error(
                self.api(srv, "POST", "/api/v1/health"), 405, "method_not_allowed"
            )

    # ---------- authentication and role boundary ----------

    def test_auth_and_role_matrix(self) -> None:
        with RunningServer() as srv:
            elder, family = srv.tokens
            report = make_report("auth-ignore", intent="IGNORE")

            for label, token in (("missing", None), ("invalid", "not-a-token")):
                response = self.api(srv, "POST", "/api/v1/voice/reports", token=token, body=report)
                self.assert_error(response, 401, "unauthorized")
                response = self.api(srv, "GET", "/api/v1/inbox", token=token)
                self.assert_error(response, 401, "unauthorized")
                response = self.api(
                    srv,
                    "POST",
                    "/api/v1/inbox/r-1/follow-up",
                    token=token,
                    body=None,
                )
                self.assert_error(response, 401, "unauthorized")

            self.assert_error(
                self.post_report(srv, report, role="family"), 403, "forbidden"
            )
            self.assert_error(
                self.api(srv, "GET", "/api/v1/inbox", token=elder), 403, "forbidden"
            )
            self.assert_error(
                self.api(
                    srv,
                    "POST",
                    "/api/v1/inbox/r-1/follow-up",
                    token=elder,
                    body=None,
                ),
                403,
                "forbidden",
            )
            self.assert_error(
                self.api(
                    srv,
                    "GET",
                    "/api/v1/inbox",
                    headers={"Authorization": f"Token {family}"},
                ),
                401,
                "unauthorized",
            )
            self.assert_error(
                self.api(
                    srv,
                    "GET",
                    "/api/v1/inbox",
                    headers={"Authorization": f"Bearer {family} extra"},
                ),
                401,
                "unauthorized",
            )
            self.assert_error(
                self.api(
                    srv,
                    "GET",
                    "/api/v1/inbox",
                    headers={"Authorization": "Bearer \u00e9"},
                ),
                401,
                "unauthorized",
            )

            ok_report = self.post_report(srv, report, role="elder")
            self.assertEqual(ok_report.status, 200)
            self.assertEqual(ok_report.json["result"], "IGNORED")
            ok_inbox = self.get_inbox(srv)
            self.assertEqual(ok_inbox.status, 200)
            self.assertEqual(ok_inbox.json, {"items": []})
            ok_follow = self.follow_up(srv, "r-1")
            self.assert_error(ok_follow, 404, "not_found")

            for label, token, expected in (
                ("missing", None, 401),
                ("invalid", "bogus", 401),
                ("wrong-role", elder, 403),
            ):
                ws = open_ws(srv.port, token)
                try:
                    self.assertEqual(ws.status, expected, label)
                    body = json.loads(ws.read_http_body().decode("utf-8"))
                    expected_code = "forbidden" if expected == 403 else "unauthorized"
                    self.assertEqual(body, {"error": expected_code}, label)
                finally:
                    ws.sock.close()

            ws = open_ws(srv.port, family)
            try:
                self.assertEqual(ws.status, 101)
                self.assertTrue(ws.expect_no_message(0.15))
            finally:
                ws.close()

            self.assert_error(
                self.api(srv, "GET", "/api/v1/voice/reports", token=elder),
                405,
                "method_not_allowed",
            )
            self.assert_error(
                self.api(srv, "POST", "/api/v1/inbox", token=family, body=None),
                405,
                "method_not_allowed",
            )
            self.assert_error(
                self.api(srv, "DELETE", "/api/v1/inbox", token=family),
                405,
                "method_not_allowed",
            )

    # ---------- validation and no-mutation guarantees ----------

    def test_invalid_reports_return_422_and_do_not_change_state(self) -> None:
        with RunningServer() as srv:
            ws = open_ws(srv.port, srv.tokens[1])
            try:
                invalid_payloads = []
                invalid_payloads.append(("extra-audio", make_report("bad-1", extra_top={"audio": "AAAA"})))
                invalid_payloads.append(("extra-transcript", make_report("bad-1", extra_top={"transcript": "秘密"})))
                invalid_payloads.append(("nested-text", make_report("bad-1", extra_segment={"text": "全文"})))
                invalid_payloads.append(("nested-audio", make_report("bad-1", extra_segment={"audio": "AAAA"})))

                missing_event = make_report("bad-1")
                del missing_event["eventId"]
                invalid_payloads.append(("missing-event-id", missing_event))
                missing_segment = make_report("bad-1")
                del missing_segment["segment"]
                invalid_payloads.append(("missing-segment", missing_segment))
                missing_session = make_report("bad-1")
                missing_session["sessionId"] = ""
                invalid_payloads.append(("empty-session-id", missing_session))

                invalid_payloads.append(("version-bool", make_report("bad-1", version=True)))
                invalid_payloads.append(("version-2", make_report("bad-1", version=2)))
                invalid_payloads.append(("source-empty", make_report("bad-1", source="")))
                invalid_payloads.append(
                    ("startedAt-naive", make_report("bad-1", segment={"startedAt": "2026-12-18T12:00:00", "startMs": 0, "endMs": 1}))
                )
                invalid_payloads.append(
                    ("segment-reversed", make_report("bad-1", segment={"startedAt": "2026-12-18T12:00:00Z", "startMs": 10, "endMs": 9}))
                )
                invalid_payloads.append(
                    ("segment-string-ms", make_report("bad-1", segment={"startedAt": "2026-12-18T12:00:00Z", "startMs": "0", "endMs": 1}))
                )
                invalid_payloads.append(("need-type", make_report("bad-1", need_reminder="true")))
                invalid_payloads.append(("topic-enum", make_report("bad-1", topic="MEDICAL")))
                invalid_payloads.append(("intent-enum", make_report("bad-1", intent="UPDATE")))
                invalid_payloads.append(("priority-enum", make_report("bad-1", priority="HIGH")))
                invalid_payloads.append(("summary-type", make_report("bad-1", summary=123)))
                invalid_payloads.append(("open-need-false", make_report("bad-1", need_reminder=False)))
                invalid_payloads.append(("open-summary-blank", make_report("bad-1", summary="  ")))
                invalid_payloads.append(("open-urgent-topic", make_report("bad-1", topic="URGENT", priority="URGENT")))
                invalid_payloads.append(("open-urgent-priority", make_report("bad-1", priority="URGENT")))
                invalid_payloads.append(("open-with-target", make_report("bad-1", target="r-1")))
                invalid_payloads.append(("alert-topic", make_report("bad-1", intent="ALERT", topic="REPAIR", priority="URGENT")))
                invalid_payloads.append(("alert-priority", make_report("bad-1", intent="ALERT", topic="URGENT", priority="NORMAL")))
                invalid_payloads.append(("alert-summary", make_report("bad-1", intent="ALERT", summary="自由摘要")))
                invalid_payloads.append(("alert-need-false", make_report("bad-1", intent="ALERT", need_reminder=False)))
                invalid_payloads.append(("ignore-need-true", make_report("bad-1", intent="IGNORE", need_reminder=True)))
                invalid_payloads.append(("ignore-with-target", make_report("bad-1", intent="IGNORE", target="r-1")))
                invalid_payloads.append(("resolved-missing-target", make_report("bad-1", intent="RESOLVED")))
                invalid_payloads.append(("resolved-empty-target", make_report("bad-1", intent="RESOLVED", target="")))
                invalid_payloads.append(("resolved-need-true", make_report("bad-1", intent="RESOLVED", target="r-1", need_reminder=True)))
                invalid_payloads.append(("resolved-summary", make_report("bad-1", intent="RESOLVED", target="r-1", summary="已修好")))
                invalid_payloads.append(("deny-summary", make_report("bad-1", intent="DENY", target="r-1", summary="别说")))
                invalid_payloads.append(("resolved-target-int", make_report("bad-1", intent="RESOLVED", target=1)))

                for name, payload in invalid_payloads:
                    response = self.post_report(srv, payload)
                    self.assertEqual(response.status, 422, f"{name}: {response.text}")
                    self.assertEqual(response.json, {"error": "invalid_request"}, name)

                raw_cases = [
                    ("invalid-json", b"{not json", "application/json"),
                    ("json-null", b"null", "application/json"),
                    ("json-array", b"[]", "application/json"),
                    ("invalid-utf8", b"\xff\xfe", "application/json"),
                ]
                for name, raw_body, content_type in raw_cases:
                    response = self.api(
                        srv,
                        "POST",
                        "/api/v1/voice/reports",
                        token=srv.tokens[0],
                        raw_body=raw_body,
                        headers={"Content-Type": content_type},
                    )
                    self.assertEqual(response.status, 422, f"{name}: {response.text}")
                    self.assertEqual(response.json, {"error": "invalid_request"}, name)

                self.assertEqual(self.get_inbox(srv).json, {"items": []})
                self.assertTrue(ws.expect_no_message(0.25))
            finally:
                ws.close()

            # One invalid attempt used ``bad-1``; a later valid request must not
            # be treated as a duplicate, proving invalid input did not persist.
            good = self.post_report(srv, make_report("bad-1"))
            self.assertEqual(good.status, 200)
            self.assertEqual(good.json["result"], "CREATED")
            reminder_id = good.json["reminderId"]

            with_body = self.follow_up(srv, reminder_id, body={"unexpected": True})
            self.assert_error(with_body, 422, "invalid_request")
            items = self.get_inbox(srv).json["items"]
            self.assertEqual(len(items), 1)
            self.assertEqual(items[0]["status"], "OPEN")

    # ---------- QA G1: the six state-machine cases ----------

    def test_g1_1_follow_up_keeps_repair(self) -> None:
        with RunningServer() as srv:
            reminder_id = self.create_reminder(srv, "g1-1-create")
            # A's Android client posts an empty JSON body with this Content-Type.
            first = self.api(
                srv,
                "POST",
                f"/api/v1/inbox/{reminder_id}/follow-up",
                token=srv.tokens[1],
                raw_body=b"",
                headers={"Content-Type": "application/json; charset=utf-8"},
            )
            self.assertEqual(first.status, 200)
            self.assertEqual(first.json, {"id": reminder_id, "status": "FOLLOWED_UP"})
            repeated = self.follow_up(srv, reminder_id)
            self.assertEqual(repeated.status, 200)
            self.assertEqual(repeated.json, {"id": reminder_id, "status": "FOLLOWED_UP"})

            items = self.get_inbox(srv).json["items"]
            self.assertEqual(len(items), 1)
            self.assertEqual(items[0]["id"], reminder_id)
            self.assertEqual(items[0]["status"], "FOLLOWED_UP")
            self.assertEqual(items[0]["summary"], REPAIR_SUMMARY)

    def test_g1_2_resolved_removes_repair(self) -> None:
        with RunningServer() as srv:
            reminder_id = self.create_reminder(srv, "g1-2-create")
            resolved = self.post_report(
                srv, make_report("g1-2-resolve", intent="RESOLVED", target=reminder_id)
            )
            self.assertEqual(resolved.status, 200)
            self.assertEqual(
                resolved.json,
                {"eventId": "g1-2-resolve", "result": "RESOLVED", "reminderId": reminder_id},
            )
            self.assertEqual(self.get_inbox(srv).json, {"items": []})
            self.assert_error(self.follow_up(srv, reminder_id), 404, "not_found")

            replay = self.post_report(
                srv, make_report("g1-2-resolve", intent="RESOLVED", target=reminder_id)
            )
            self.assertEqual(
                replay.json,
                {"eventId": "g1-2-resolve", "result": "DUPLICATE", "reminderId": reminder_id},
            )
            another = self.post_report(
                srv, make_report("g1-2-resolve-again", intent="RESOLVED", target=reminder_id)
            )
            self.assertEqual(
                another.json,
                {"eventId": "g1-2-resolve-again", "result": "IGNORED", "reminderId": None},
            )

    def test_g1_3_resolved_after_follow_up(self) -> None:
        with RunningServer() as srv:
            reminder_id = self.create_reminder(srv, "g1-3-create")
            self.assertEqual(self.follow_up(srv, reminder_id).status, 200)
            resolved = self.post_report(
                srv, make_report("g1-3-resolve", intent="RESOLVED", target=reminder_id)
            )
            self.assertEqual(resolved.json["result"], "RESOLVED")
            self.assertEqual(resolved.json["reminderId"], reminder_id)
            self.assertEqual(self.get_inbox(srv).json, {"items": []})
            self.assert_error(self.follow_up(srv, reminder_id), 404, "not_found")

    def test_g1_4_deny_after_follow_up(self) -> None:
        with RunningServer() as srv:
            reminder_id = self.create_reminder(srv, "g1-4-create")
            self.assertEqual(self.follow_up(srv, reminder_id).status, 200)
            denied = self.post_report(
                srv, make_report("g1-4-deny", intent="DENY", target=reminder_id)
            )
            self.assertEqual(denied.status, 200)
            self.assertEqual(
                denied.json,
                {"eventId": "g1-4-deny", "result": "REVOKED", "reminderId": reminder_id},
            )
            self.assertEqual(self.get_inbox(srv).json, {"items": []})
            self.assert_error(self.follow_up(srv, reminder_id), 404, "not_found")

    def test_weekly_merges_mentions_and_respects_revoke(self):
        with RunningServer() as srv:
            def overview():
                return self.api(srv, "GET", "/api/v1/inbox", token=srv.tokens[1],
                                headers={"X-Xiaoan-Care": "weekly"}).json
            first = "客厅吊灯反复闪烁。请确认闪烁是否持续，商量何时安排检修。"
            rid = self.create_reminder(srv, "flicker", summary=first)
            self.follow_up(srv, rid)
            self.assertEqual(self.create_reminder(srv, "again", summary=first), rid)
            self.post_report(srv, make_report("again", summary=first))
            self.assertEqual(overview()["items"][0]["status"], "FOLLOWED_UP")
            self.assertIn("提到 2 次", overview()["weekly"])
            self.assertEqual(self.get_inbox(srv).json["items"][0]["summary"], first)
            self.assertEqual(self.create_reminder(srv, "dark", summary="客厅吊灯无法点亮。请联系维修。"), rid)
            self.assertIn("从“反复闪烁”变为“无法点亮”", overview()["weekly"])
            self.assertEqual(overview()["items"][0]["status"], "OPEN")
            self.assertNotEqual(self.create_reminder(srv, "other", summary=first.replace("客厅", "餐厅")), rid)
            self.post_report(srv, make_report("revoke", intent="DENY", target=rid))
            self.assertNotIn("客厅", overview()["weekly"])
            self.assertEqual(len(overview()["items"]), 1)
            alert = "厨房｜求助中提到闻到燃气味。请立即联系，确认是否已远离现场。"
            a = self.create_reminder(srv, "urgent1", intent="ALERT", summary=alert)
            b = self.create_reminder(srv, "urgent2", intent="ALERT", summary=alert)
            self.assertNotEqual(a, b)
            self.assertIn("闻到燃气味（2 次）", overview()["weekly"])
            self.assertEqual(len(overview()["items"]), 3)

    def test_event_summaries_reach_family_without_free_text_alerts(self) -> None:
        with RunningServer() as srv:
            normal = "客厅吊灯反复闪烁。请确认闪烁是否持续，商量何时安排检修。"
            alert = "刚才 · 卫生间｜求助中提到有人摔倒，无法自行起身。请立即联系，确认能否回应、身边是否有人。"
            self.create_reminder(srv, "lamp", summary=normal)
            self.create_reminder(srv, "fall", intent="ALERT", summary=alert)
            self.assertEqual([r["summary"] for r in self.get_inbox(srv).json["items"]], [alert, normal])
            for bad in [alert + "电话123456", alert.replace("卫生间", "某小区1号"), alert.replace("有人摔倒", "原文")]:
                self.assert_error(self.post_report(srv, make_report("bad", intent="ALERT", summary=bad)), 422, "invalid_request")

    def test_g1_5_and_6_urgent_survives_repair_resolve_and_deny(self) -> None:
        with RunningServer() as srv:
            # Case 5: repair + fall -> resolve repair -> fall remains.
            alert_id = self.create_reminder(srv, "g1-5-alert", intent="ALERT")
            repair_id = self.create_reminder(srv, "g1-5-repair")
            items = self.get_inbox(srv).json["items"]
            self.assertEqual([item["id"] for item in items], [alert_id, repair_id])
            self.assertEqual(items[0]["category"], "URGENT")
            self.assertEqual(items[0]["priority"], "URGENT")
            self.assertEqual(items[0]["summary"], FIXED_ALERT_SUMMARY)

            resolved = self.post_report(
                srv, make_report("g1-5-resolve", intent="RESOLVED", target=repair_id)
            )
            self.assertEqual(resolved.json["result"], "RESOLVED")
            items = self.get_inbox(srv).json["items"]
            self.assertEqual([item["id"] for item in items], [alert_id])

            # Case 6 in a fresh server: repair + fall -> deny repair -> fall remains.
        with RunningServer() as srv:
            alert_id = self.create_reminder(srv, "g1-6-alert", intent="ALERT")
            repair_id = self.create_reminder(srv, "g1-6-repair")
            denied = self.post_report(
                srv, make_report("g1-6-deny", intent="DENY", target=repair_id)
            )
            self.assertEqual(denied.json["result"], "REVOKED")
            items = self.get_inbox(srv).json["items"]
            self.assertEqual([item["id"] for item in items], [alert_id])
            self.assertEqual(items[0]["category"], "URGENT")

            # Normal close/deny requests must never clear an urgent reminder.
            for event_id, intent in (("g1-6-urgent-resolve", "RESOLVED"), ("g1-6-urgent-deny", "DENY")):
                attempt = self.post_report(
                    srv, make_report(event_id, intent=intent, target=alert_id)
                )
                self.assertEqual(attempt.status, 200)
                self.assertEqual(
                    attempt.json, {"eventId": event_id, "result": "IGNORED", "reminderId": None}
                )
            self.assertEqual([item["id"] for item in self.get_inbox(srv).json["items"]], [alert_id])

            followed = self.follow_up(srv, alert_id)
            self.assertEqual(followed.json, {"id": alert_id, "status": "FOLLOWED_UP"})
            still = self.post_report(
                srv, make_report("g1-6-after-follow", intent="RESOLVED", target=alert_id)
            )
            self.assertEqual(still.json["result"], "IGNORED")
            items = self.get_inbox(srv).json["items"]
            self.assertEqual([(item["id"], item["status"]) for item in items], [(alert_id, "FOLLOWED_UP")])

    # ---------- independent reminders and target isolation ----------

    def test_double_repairs_coexist_and_target_ids_isolate_changes(self) -> None:
        with RunningServer() as srv:
            first_id = self.create_reminder(srv, "double-create-1")
            second_id = self.create_reminder(srv, "double-create-2", summary=OTHER_SUMMARY)
            self.assertNotEqual(first_id, second_id)
            items = self.get_inbox(srv).json["items"]
            self.assertEqual({item["id"] for item in items}, {first_id, second_id})
            self.assertEqual({item["status"] for item in items}, {"OPEN"})

            duplicate = self.post_report(srv, make_report("double-create-1"))
            self.assertEqual(duplicate.json["result"], "DUPLICATE")
            self.assertEqual(duplicate.json["reminderId"], first_id)
            self.assertEqual(len(self.get_inbox(srv).json["items"]), 2)

            self.assertEqual(self.follow_up(srv, first_id).status, 200)
            by_id = {item["id"]: item for item in self.get_inbox(srv).json["items"]}
            self.assertEqual(by_id[first_id]["status"], "FOLLOWED_UP")
            self.assertEqual(by_id[second_id]["status"], "OPEN")

            resolved = self.post_report(
                srv, make_report("double-resolve-1", intent="RESOLVED", target=first_id)
            )
            self.assertEqual(resolved.json["result"], "RESOLVED")
            items = self.get_inbox(srv).json["items"]
            self.assertEqual([(item["id"], item["status"]) for item in items], [(second_id, "OPEN")])

            late = self.post_report(
                srv, make_report("double-resolve-late", intent="RESOLVED", target=first_id)
            )
            self.assertEqual(late.json, {"eventId": "double-resolve-late", "result": "IGNORED", "reminderId": None})
            self.assertEqual([item["id"] for item in self.get_inbox(srv).json["items"]], [second_id])

            denied = self.post_report(
                srv, make_report("double-deny-2", intent="DENY", target=second_id)
            )
            self.assertEqual(denied.json["result"], "REVOKED")
            self.assertEqual(self.get_inbox(srv).json, {"items": []})

    def test_missing_targets_are_ignored_without_guessing(self) -> None:
        with RunningServer() as srv:
            remaining = self.create_reminder(srv, "target-present")
            for event_id, intent, target in (
                ("target-missing-resolve", "RESOLVED", "r-999999"),
                ("target-missing-deny", "DENY", "not-a-reminder"),
                ("target-wrong-format", "RESOLVED", "999"),
            ):
                outcome = self.post_report(
                    srv, make_report(event_id, intent=intent, target=target)
                )
                self.assertEqual(outcome.status, 200)
                self.assertEqual(
                    outcome.json, {"eventId": event_id, "result": "IGNORED", "reminderId": None}
                )
            items = self.get_inbox(srv).json["items"]
            self.assertEqual([item["id"] for item in items], [remaining])
            self.assertEqual(items[0]["status"], "OPEN")

            replay = self.post_report(
                srv, make_report("target-missing-resolve", intent="RESOLVED", target="r-999999")
            )
            self.assertEqual(
                replay.json,
                {"eventId": "target-missing-resolve", "result": "DUPLICATE", "reminderId": None},
            )

    # ---------- idempotency ----------

    def test_event_id_idempotency_covers_ignore_create_and_close(self) -> None:
        with RunningServer() as srv:
            ignore = self.post_report(srv, make_report("idem-ignore", intent="IGNORE"))
            self.assertEqual(ignore.json, {"eventId": "idem-ignore", "result": "IGNORED", "reminderId": None})
            ignore_replay = self.post_report(srv, make_report("idem-ignore", intent="IGNORE"))
            self.assertEqual(
                ignore_replay.json, {"eventId": "idem-ignore", "result": "DUPLICATE", "reminderId": None}
            )
            # Same eventId with a different body still returns the original map.
            conflict = self.post_report(srv, make_report("idem-ignore"))
            self.assertEqual(
                conflict.json, {"eventId": "idem-ignore", "result": "DUPLICATE", "reminderId": None}
            )
            self.assertEqual(self.get_inbox(srv).json, {"items": []})

            created = self.post_report(srv, make_report("idem-create"))
            reminder_id = created.json["reminderId"]
            altered = self.post_report(
                srv, make_report("idem-create", summary="不该覆盖的摘要")
            )
            self.assertEqual(
                altered.json,
                {"eventId": "idem-create", "result": "DUPLICATE", "reminderId": reminder_id},
            )
            items = self.get_inbox(srv).json["items"]
            self.assertEqual(len(items), 1)
            self.assertEqual(items[0]["summary"], REPAIR_SUMMARY)

            resolved = self.post_report(
                srv, make_report("idem-resolve", intent="RESOLVED", target=reminder_id)
            )
            self.assertEqual(resolved.json["result"], "RESOLVED")
            create_replay = self.post_report(srv, make_report("idem-create"))
            self.assertEqual(
                create_replay.json,
                {"eventId": "idem-create", "result": "DUPLICATE", "reminderId": reminder_id},
            )
            resolve_replay = self.post_report(
                srv, make_report("idem-resolve", intent="RESOLVED", target=reminder_id)
            )
            self.assertEqual(
                resolve_replay.json,
                {"eventId": "idem-resolve", "result": "DUPLICATE", "reminderId": reminder_id},
            )
            self.assertEqual(self.get_inbox(srv).json, {"items": []})

    # ---------- WebSocket fan-out and change-only broadcasts ----------

    def test_websocket_broadcasts_only_actual_changes(self) -> None:
        with RunningServer() as srv:
            ws_a = open_ws(srv.port, srv.tokens[1])
            ws_b = open_ws(srv.port, srv.tokens[1])
            try:
                self.assertEqual(ws_a.status, 101)
                self.assertEqual(ws_b.status, 101)
                self.assertTrue(ws_a.expect_no_message(0.15))
                self.assertTrue(ws_b.expect_no_message(0.15))
                ws_a.send_ping(b"anban-ping")
                ws_a.expect_pong(b"anban-ping")

                created = self.post_report(srv, make_report("ws-create"))
                reminder_id = created.json["reminderId"]
                for ws in (ws_a, ws_b):
                    self.assertEqual(ws.recv_change(1.5), {"type": "inbox_changed"})

                duplicate = self.post_report(srv, make_report("ws-create"))
                self.assertEqual(duplicate.json["result"], "DUPLICATE")
                ignored = self.post_report(srv, make_report("ws-ignore", intent="IGNORE"))
                self.assertEqual(ignored.json["result"], "IGNORED")
                missing = self.post_report(
                    srv, make_report("ws-missing", intent="RESOLVED", target="r-999999")
                )
                self.assertEqual(missing.json["result"], "IGNORED")
                self.assertTrue(ws_a.expect_no_message(0.35))
                self.assertTrue(ws_b.expect_no_message(0.35))

                self.assertEqual(self.follow_up(srv, reminder_id).status, 200)
                self.assertEqual(ws_a.recv_change(1.5), {"type": "inbox_changed"})
                self.assertEqual(ws_b.recv_change(1.5), {"type": "inbox_changed"})
                self.assertEqual(self.follow_up(srv, reminder_id).status, 200)
                self.assertTrue(ws_a.expect_no_message(0.35))
                self.assertTrue(ws_b.expect_no_message(0.35))

                resolved = self.post_report(
                    srv, make_report("ws-resolve", intent="RESOLVED", target=reminder_id)
                )
                self.assertEqual(resolved.json["result"], "RESOLVED")
                self.assertEqual(ws_a.recv_change(1.5), {"type": "inbox_changed"})
                self.assertEqual(ws_b.recv_change(1.5), {"type": "inbox_changed"})
                self.assert_error(self.follow_up(srv, reminder_id), 404, "not_found")
                self.assertTrue(ws_a.expect_no_message(0.35))
            finally:
                ws_a.close()
                ws_b.close()

    # ---------- concurrency / restart persistence ----------

    def test_concurrent_same_event_id_creates_once_and_broadcasts_once(self) -> None:
        with RunningServer() as srv:
            ws = open_ws(srv.port, srv.tokens[1])
            try:
                payload = make_report("concurrent-create")

                def submit(_index: int):
                    return self.post_report(srv, payload)

                with concurrent.futures.ThreadPoolExecutor(max_workers=12) as pool:
                    responses = list(pool.map(submit, range(24)))
                self.assertTrue(all(r.status == 200 for r in responses))
                results = [r.json["result"] for r in responses]
                self.assertEqual(results.count("CREATED"), 1)
                self.assertEqual(results.count("DUPLICATE"), 23)
                reminder_ids = {r.json["reminderId"] for r in responses}
                self.assertEqual(len(reminder_ids), 1)
                reminder_id = next(iter(reminder_ids))
                self.assertEqual(len(self.get_inbox(srv).json["items"]), 1)

                self.assertEqual(ws.recv_change(2.0), {"type": "inbox_changed"})
                self.assertTrue(ws.expect_no_message(0.4))

                def follow(_index: int):
                    return self.follow_up(srv, reminder_id)

                with concurrent.futures.ThreadPoolExecutor(max_workers=12) as pool:
                    follow_responses = list(pool.map(follow, range(24)))
                self.assertTrue(all(r.status == 200 for r in follow_responses))
                self.assertEqual(
                    {json.dumps(r.json, sort_keys=True) for r in follow_responses},
                    {json.dumps({"id": reminder_id, "status": "FOLLOWED_UP"}, sort_keys=True)},
                )
                self.assertEqual(ws.recv_change(2.0), {"type": "inbox_changed"})
                self.assertTrue(ws.expect_no_message(0.4))
            finally:
                ws.close()

    def test_persistence_across_restart(self) -> None:
        with tempfile.TemporaryDirectory(prefix="anban-restart-") as temp_dir:
            tokens = ("elder-persist-token", "family-persist-token")
            with RunningServer(temp_dir, tokens=tokens) as srv:
                reminder_id = self.create_reminder(srv, "restart-create")
                self.assertEqual(self.follow_up(srv, reminder_id).status, 200)
                original = self.get_inbox(srv).json["items"][0]

            with RunningServer(temp_dir, tokens=tokens) as srv:
                items = self.get_inbox(srv).json["items"]
                self.assertEqual(len(items), 1)
                self.assertEqual(items[0], original)
                duplicate = self.post_report(srv, make_report("restart-create"))
                self.assertEqual(
                    duplicate.json,
                    {"eventId": "restart-create", "result": "DUPLICATE", "reminderId": reminder_id},
                )
                resolved = self.post_report(
                    srv, make_report("restart-resolve", intent="RESOLVED", target=reminder_id)
                )
                self.assertEqual(resolved.json["result"], "RESOLVED")
                self.assertEqual(self.get_inbox(srv).json, {"items": []})

    # ---------- response shape, timestamps, storage privacy ----------

    def test_inbox_shape_utc_time_and_storage_has_no_transcript_columns(self) -> None:
        with RunningServer() as srv:
            created = self.post_report(
                srv,
                make_report(
                    "shape-create",
                    topic="OTHER",
                    summary=OTHER_SUMMARY,
                    segment={
                        "startedAt": "2026-12-18T12:00:00.123Z",
                        "startMs": 0,
                        "endMs": 5600,
                    },
                ),
            )
            self.assertEqual(created.status, 200)
            self.assertEqual(set(created.json.keys()), {"eventId", "result", "reminderId"})
            self.assertEqual(created.json["eventId"], "shape-create")
            self.assertEqual(created.json["result"], "CREATED")

            response = self.get_inbox(srv)
            self.assertEqual(response.status, 200)
            self.assertEqual(set(response.json.keys()), {"items"})
            self.assertEqual(len(response.json["items"]), 1)
            item = response.json["items"][0]
            self.assertEqual(set(item.keys()), INBOX_KEYS)
            self.assertEqual(item["id"], created.json["reminderId"])
            self.assertEqual(item["category"], "OTHER")
            self.assertEqual(item["summary"], OTHER_SUMMARY)
            self.assertEqual(item["status"], "OPEN")
            self.assertEqual(item["priority"], "NORMAL")
            self.assertRegex(item["createdAt"], ISO_UTC_RE)
            parsed = datetime.strptime(item["createdAt"], "%Y-%m-%dT%H:%M:%SZ").replace(
                tzinfo=timezone.utc
            )
            self.assertLess(abs((datetime.now(timezone.utc) - parsed).total_seconds()), 30)

            db_path = srv.data_dir / "anban.db"
            conn = sqlite3.connect(str(db_path))
            try:
                reminder_columns = {
                    row[1] for row in conn.execute("PRAGMA table_info(reminders)").fetchall()
                }
                event_columns = {
                    row[1] for row in conn.execute("PRAGMA table_info(events)").fetchall()
                }
            finally:
                conn.close()
            self.assertEqual(
                reminder_columns,
                {"id", "topic", "summary", "status", "priority", "created_at", "updated_at", "closed_at"},
            )
            self.assertEqual(event_columns, {"event_id", "result", "reminder_id", "processed_at"})
            for forbidden in ("audio", "transcript", "full_text", "text"):
                self.assertNotIn(forbidden, reminder_columns)
                self.assertNotIn(forbidden, event_columns)

    # ---------- CLI startup, token config hygiene ----------

    def _free_port(self) -> int:
        sock = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
        try:
            sock.bind(("127.0.0.1", 0))
            return int(sock.getsockname()[1])
        finally:
            sock.close()

    def _wait_health(self, port: int, proc: subprocess.Popen, timeout: float = 8.0):
        deadline = time.monotonic() + timeout
        last_error = None
        while time.monotonic() < deadline:
            if proc.poll() is not None:
                stdout, stderr = proc.communicate(timeout=2)
                raise AssertionError(
                    f"server exited early rc={proc.returncode} stdout={stdout!r} stderr={stderr!r}"
                )
            try:
                response = ApiClient(port).request("GET", "/api/v1/health", timeout=0.5)
                if response.status == 200:
                    return response
            except OSError as exc:
                last_error = exc
            time.sleep(0.08)
        raise AssertionError(f"health check did not become ready: {last_error}")

    def test_cli_startup_and_generated_local_tokens_never_logged(self) -> None:
        with tempfile.TemporaryDirectory(prefix="anban-cli-") as temp_dir:
            env = os.environ.copy()
            env.pop("ANBAN_ELDER_TOKEN", None)
            env.pop("ANBAN_FAMILY_TOKEN", None)
            port = self._free_port()
            cmd = [
                sys.executable,
                str(SERVER_SCRIPT),
                "--host",
                "127.0.0.1",
                "--port",
                str(port),
                "--data-dir",
                temp_dir,
                "--quiet",
            ]
            proc = subprocess.Popen(
                cmd,
                cwd=str(BACKEND_DIR.parent.parent),
                env=env,
                stdout=subprocess.PIPE,
                stderr=subprocess.PIPE,
                text=True,
                encoding="utf-8",
                errors="replace",
            )
            try:
                health = self._wait_health(port, proc)
                self.assertEqual(health.json, {"ok": True})
                family = ApiClient(port).request("GET", "/family")
                self.assertEqual(family.status, 200)
            finally:
                proc.terminate()
                try:
                    stdout, stderr = proc.communicate(timeout=5)
                except subprocess.TimeoutExpired:
                    proc.kill()
                    stdout, stderr = proc.communicate(timeout=5)

            config_path = Path(temp_dir) / "config.json"
            self.assertTrue(config_path.is_file())
            config = json.loads(config_path.read_text(encoding="utf-8"))
            elder, family_token = config["elderToken"], config["familyToken"]
            self.assertTrue(elder and family_token and elder != family_token)
            self.assertNotIn(elder, stdout + stderr)
            self.assertNotIn(family_token, stdout + stderr)
            self.assertNotIn("Authorization", stdout + stderr)

            # Restart against the same local data directory and reuse saved tokens.
            port2 = self._free_port()
            cmd2 = list(cmd)
            cmd2[cmd2.index(str(port))] = str(port2)
            proc2 = subprocess.Popen(
                cmd2,
                cwd=str(BACKEND_DIR.parent.parent),
                env=env,
                stdout=subprocess.PIPE,
                stderr=subprocess.PIPE,
                text=True,
                encoding="utf-8",
                errors="replace",
            )
            try:
                self._wait_health(port2, proc2)
                inbox = ApiClient(port2).request("GET", "/api/v1/inbox", token=family_token)
                self.assertEqual(inbox.status, 200)
                self.assertEqual(inbox.json, {"items": []})
            finally:
                proc2.terminate()
                try:
                    stdout2, stderr2 = proc2.communicate(timeout=5)
                except subprocess.TimeoutExpired:
                    proc2.kill()
                    stdout2, stderr2 = proc2.communicate(timeout=5)
            self.assertNotIn(elder, stdout2 + stderr2)
            self.assertNotIn(family_token, stdout2 + stderr2)


class RecordingResult(unittest.TextTestResult):
    def __init__(self, *args, **kwargs):
        super().__init__(*args, **kwargs)
        self.outcomes: list[dict[str, str]] = []

    def addSuccess(self, test) -> None:
        super().addSuccess(test)
        self.outcomes.append({"test": test.id(), "status": "PASS"})

    def addFailure(self, test, err) -> None:
        super().addFailure(test, err)
        self.outcomes.append(
            {"test": test.id(), "status": "FAIL", "detail": str(err[1])[:500]}
        )

    def addError(self, test, err) -> None:
        super().addError(test, err)
        self.outcomes.append(
            {"test": test.id(), "status": "ERROR", "detail": str(err[1])[:500]}
        )

    def addSkip(self, test, reason) -> None:
        super().addSkip(test, reason)
        self.outcomes.append({"test": test.id(), "status": "SKIP", "detail": reason})


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Anban V2 G1 contract tests")
    parser.add_argument("--report", help="write a JSON result report")
    parser.add_argument("--pattern", default="test*", help="unittest test name pattern")
    parser.add_argument(
        "--version",
        default="B-r1",
        help="version label placed in the report (baseline entry defaults to B-r1)",
    )
    args = parser.parse_args(argv)

    loader = unittest.defaultTestLoader
    suite = loader.loadTestsFromTestCase(ContractTests)
    if args.pattern != "test*":
        suite = loader.loadTestsMatching(f"{ContractTests.__module__}.ContractTests.{args.pattern}")

    started = datetime.now(timezone.utc)
    clock = time.monotonic()
    runner = unittest.TextTestRunner(verbosity=2, resultclass=RecordingResult)
    result = runner.run(suite)
    duration = round(time.monotonic() - clock, 3)

    summary = {
        "suite": "V2 B-side contract and G1 regression",
        "version": args.version,
        "startedAt": started.replace(microsecond=0).isoformat().replace("+00:00", "Z"),
        "durationSeconds": duration,
        "testsRun": result.testsRun,
        "passed": sum(1 for item in result.outcomes if item["status"] == "PASS"),
        "failed": len(result.failures),
        "errors": len(result.errors),
        "skipped": len(result.skipped),
        "outcomes": result.outcomes,
    }
    print(
        json.dumps(
            {k: summary[k] for k in ("suite", "version", "testsRun", "passed", "failed", "errors", "skipped", "durationSeconds")},
            ensure_ascii=False,
        )
    )
    if args.report:
        report_path = Path(args.report)
        report_path.parent.mkdir(parents=True, exist_ok=True)
        report_path.write_text(
            json.dumps(summary, ensure_ascii=False, indent=2) + "\n",
            encoding="utf-8",
        )
    return 0 if result.wasSuccessful() else 1


if __name__ == "__main__":
    raise SystemExit(main())
