"""Self-tests for the B30 synthetic event command-line tool."""

from __future__ import annotations

import argparse
import json
import os
import subprocess
import sys
import time
import unittest
from datetime import datetime, timezone
from pathlib import Path
from typing import Any

TEST_DIR = Path(__file__).resolve().parent
BACKEND_DIR = TEST_DIR.parent
if str(TEST_DIR) not in sys.path:
    sys.path.insert(0, str(TEST_DIR))
if str(BACKEND_DIR) not in sys.path:
    sys.path.insert(0, str(BACKEND_DIR))

from harness import RunningServer

TOOL_PATH = BACKEND_DIR / "tools" / "synthetic_events.py"


class SyntheticToolTests(unittest.TestCase):
    maxDiff = None

    def run_tool(
        self,
        srv: RunningServer,
        state_file: Path,
        *args: str,
        tokens: tuple[str, str] | None = None,
        include_tokens: bool = True,
    ) -> subprocess.CompletedProcess[str]:
        env = os.environ.copy()
        env["PYTHONDONTWRITEBYTECODE"] = "1"
        if include_tokens:
            use_tokens = tokens or srv.tokens
            env["ANBAN_ELDER_TOKEN"] = use_tokens[0]
            env["ANBAN_FAMILY_TOKEN"] = use_tokens[1]
        else:
            env.pop("ANBAN_ELDER_TOKEN", None)
            env.pop("ANBAN_FAMILY_TOKEN", None)
        cmd = [
            sys.executable,
            "-B",
            str(TOOL_PATH),
            *args,
            "--url",
            f"http://127.0.0.1:{srv.port}",
            "--state-file",
            str(state_file),
        ]
        return subprocess.run(
            cmd,
            cwd=str(BACKEND_DIR.parent.parent),
            env=env,
            capture_output=True,
            text=True,
            encoding="utf-8",
            errors="replace",
            timeout=20,
        )

    def invite_tool(
        self,
        srv: RunningServer,
        state_file: Path,
        *args: str,
        tokens: tuple[str, str] | None = None,
        include_tokens: bool = True,
    ) -> dict[str, Any]:
        proc = self.run_tool(
            srv, state_file, *args, tokens=tokens, include_tokens=include_tokens
        )
        self.assertEqual(
            proc.returncode,
            0,
            f"stdout={proc.stdout!r} stderr={proc.stderr!r}",
        )
        self.assertEqual(proc.stderr, "")
        return json.loads(proc.stdout)

    def get_inbox(self, srv: RunningServer) -> list[dict[str, Any]]:
        proc = self.run_tool(srv, srv.data_dir / "unused-state.json", "inbox")
        self.assertEqual(proc.returncode, 0, proc.stderr)
        body = json.loads(proc.stdout)
        self.assertIn("items", body)
        return body["items"]

    def assert_no_tokens(self, srv: RunningServer, *texts: str) -> None:
        for text in texts:
            for token in srv.tokens:
                self.assertNotIn(token, text)

    def test_create_normal_and_urgent_and_inbox(self) -> None:
        with RunningServer() as srv:
            state_file = srv.data_dir / "synthetic-state.json"
            normal = self.invite_tool(
                srv,
                state_file,
                "create-normal",
                "--event-id",
                "evt-normal-1",
            )
            self.assertEqual(normal["action"], "create-normal")
            self.assertEqual(normal["eventId"], "evt-normal-1")
            self.assertEqual(normal["result"], "CREATED")
            self.assertEqual(normal["topic"], "REPAIR")
            normal_id = normal["reminderId"]
            self.assertTrue(normal_id.startswith("r-"))

            other = self.invite_tool(
                srv,
                state_file,
                "create-normal",
                "--event-id",
                "evt-other-1",
                "--topic",
                "OTHER",
            )
            self.assertEqual(other["result"], "CREATED")
            other_id = other["reminderId"]

            urgent = self.invite_tool(
                srv,
                state_file,
                "create-urgent",
                "--event-id",
                "evt-urgent-1",
            )
            self.assertEqual(urgent["action"], "create-urgent")
            self.assertEqual(urgent["result"], "CREATED")
            self.assertEqual(urgent["topic"], "URGENT")
            self.assertEqual(urgent["priority"], "URGENT")
            urgent_id = urgent["reminderId"]

            items = self.get_inbox(srv)
            self.assertEqual(len(items), 3)
            self.assertEqual(items[0]["id"], urgent_id)
            self.assertEqual(items[0]["category"], "URGENT")
            self.assertEqual(items[0]["priority"], "URGENT")
            self.assertEqual(
                items[0]["summary"],
                "老人端检测到可能的安全求助，请立即联系确认。",
            )
            by_id = {entry["id"]: entry for entry in items}
            self.assertEqual(
                by_id[normal_id]["summary"], "家里可能需要修灯，方便时联系确认。"
            )
            self.assertEqual(
                by_id[other_id]["summary"], "家里可能有事，方便时联系确认。"
            )
            self.assertEqual(set(by_id), {normal_id, other_id, urgent_id})
            self.assertEqual(set(by_id[normal_id]), {
                "id", "category", "summary", "status", "createdAt", "priority"
            })
            self.assertRegex(items[0]["createdAt"], r"^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}Z$")

            events = self.invite_tool(srv, state_file, "events")
            self.assertEqual(len(events["events"]), 3)
            self.assertEqual(
                {entry["eventId"] for entry in events["events"]},
                {"evt-normal-1", "evt-other-1", "evt-urgent-1"},
            )
            self.assertEqual({entry["result"] for entry in events["events"]}, {"CREATED"})

            state_text = state_file.read_text(encoding="utf-8")
            self.assert_no_tokens(
                srv, state_text, json.dumps(normal), json.dumps(urgent)
            )
            state = json.loads(state_text)
            self.assertEqual(state["version"], 1)
            self.assertEqual(
                state["events"]["evt-urgent-1"]["payload"]["summary"],
                "老人端检测到可能的安全求助，请立即联系确认。",
            )

    def test_replay_uses_exact_payload_and_does_not_duplicate(self) -> None:
        with RunningServer() as srv:
            state_file = srv.data_dir / "synthetic-state.json"
            created = self.invite_tool(
                srv,
                state_file,
                "create-normal",
                "--event-id",
                "evt-replay-1",
            )
            reminder_id = created["reminderId"]
            state_before = json.loads(state_file.read_text(encoding="utf-8"))
            payload_before = state_before["events"]["evt-replay-1"]["payload"]

            replay = self.invite_tool(
                srv,
                state_file,
                "replay",
                "--event-id",
                "evt-replay-1",
            )
            self.assertEqual(replay["action"], "replay")
            self.assertEqual(replay["eventId"], "evt-replay-1")
            self.assertEqual(replay["result"], "DUPLICATE")
            self.assertEqual(replay["reminderId"], reminder_id)
            self.assertEqual(replay["originalKind"], "create-normal")

            items = self.get_inbox(srv)
            self.assertEqual([item["id"] for item in items], [reminder_id])
            state_after = json.loads(state_file.read_text(encoding="utf-8"))
            self.assertEqual(
                state_after["events"]["evt-replay-1"]["payload"], payload_before
            )
            self.assertEqual(
                state_after["events"]["evt-replay-1"]["result"], "CREATED"
            )
            self.assertEqual(
                state_after["events"]["evt-replay-1"]["lastReplay"]["result"],
                "DUPLICATE",
            )

            replay_again = self.invite_tool(
                srv, state_file, "replay", "--event-id", "evt-replay-1"
            )
            self.assertEqual(replay_again["result"], "DUPLICATE")
            self.assertEqual(replay_again["reminderId"], reminder_id)
            self.assertEqual(len(self.get_inbox(srv)), 1)

            second = self.invite_tool(
                srv, state_file, "create-normal", "--event-id", "evt-replay-2"
            )
            self.assertNotEqual(second["reminderId"], reminder_id)
            first_again = self.invite_tool(
                srv, state_file, "replay", "--event-id", "evt-replay-1"
            )
            self.assertEqual(first_again["result"], "DUPLICATE")
            self.assertEqual(first_again["reminderId"], reminder_id)
            self.assertEqual(len(self.get_inbox(srv)), 2)

    def test_resolve_closes_only_target_and_keeps_urgent(self) -> None:
        with RunningServer() as srv:
            state_file = srv.data_dir / "synthetic-state.json"
            normal1 = self.invite_tool(
                srv, state_file, "create-normal", "--event-id", "evt-n1"
            )["reminderId"]
            normal2 = self.invite_tool(
                srv, state_file, "create-normal", "--event-id", "evt-n2"
            )["reminderId"]
            urgent = self.invite_tool(
                srv, state_file, "create-urgent", "--event-id", "evt-u1"
            )["reminderId"]

            resolved = self.invite_tool(
                srv,
                state_file,
                "resolve",
                "--target",
                normal1,
                "--event-id",
                "evt-resolve-n1",
            )
            self.assertEqual(resolved["action"], "resolve")
            self.assertEqual(resolved["result"], "RESOLVED")
            self.assertEqual(resolved["reminderId"], normal1)
            self.assertEqual(resolved["targetReminderId"], normal1)
            self.assertEqual(resolved["intent"], "RESOLVED")
            self.assertEqual(
                {item["id"] for item in self.get_inbox(srv)}, {normal2, urgent}
            )

            urgent_attempt = self.invite_tool(
                srv,
                state_file,
                "resolve",
                "--target",
                urgent,
                "--event-id",
                "evt-resolve-u1",
            )
            self.assertEqual(urgent_attempt["result"], "IGNORED")
            self.assertIsNone(urgent_attempt["reminderId"])
            self.assertIn(urgent, {item["id"] for item in self.get_inbox(srv)})

            replay_resolve = self.invite_tool(
                srv, state_file, "replay", "--event-id", "evt-resolve-n1"
            )
            self.assertEqual(replay_resolve["result"], "DUPLICATE")
            self.assertEqual(replay_resolve["reminderId"], normal1)
            self.assertEqual(
                {item["id"] for item in self.get_inbox(srv)}, {normal2, urgent}
            )

            closed_again = self.invite_tool(
                srv,
                state_file,
                "resolve",
                "--target",
                normal1,
                "--event-id",
                "evt-resolve-n1-again",
            )
            self.assertEqual(closed_again["result"], "IGNORED")
            self.assertIsNone(closed_again["reminderId"])
            self.assertEqual(
                {item["id"] for item in self.get_inbox(srv)}, {normal2, urgent}
            )

            resolved2 = self.invite_tool(
                srv,
                state_file,
                "resolve",
                "--target",
                normal2,
                "--event-id",
                "evt-resolve-n2",
            )
            self.assertEqual(resolved2["result"], "RESOLVED")
            self.assertEqual([item["id"] for item in self.get_inbox(srv)], [urgent])

    def test_revoke_closes_only_target_and_keeps_urgent(self) -> None:
        with RunningServer() as srv:
            state_file = srv.data_dir / "synthetic-state.json"
            normal1 = self.invite_tool(
                srv, state_file, "create-normal", "--event-id", "evt-rn1"
            )["reminderId"]
            normal2 = self.invite_tool(
                srv, state_file, "create-normal", "--event-id", "evt-rn2"
            )["reminderId"]
            urgent = self.invite_tool(
                srv, state_file, "create-urgent", "--event-id", "evt-ru1"
            )["reminderId"]

            revoked = self.invite_tool(
                srv,
                state_file,
                "revoke",
                "--target",
                normal1,
                "--event-id",
                "evt-revoke-n1",
            )
            self.assertEqual(revoked["action"], "revoke")
            self.assertEqual(revoked["result"], "REVOKED")
            self.assertEqual(revoked["reminderId"], normal1)
            self.assertEqual(revoked["intent"], "DENY")
            self.assertEqual(
                {item["id"] for item in self.get_inbox(srv)}, {normal2, urgent}
            )

            urgent_deny = self.invite_tool(
                srv,
                state_file,
                "revoke",
                "--target",
                urgent,
                "--event-id",
                "evt-revoke-u1",
            )
            self.assertEqual(urgent_deny["result"], "IGNORED")
            self.assertIsNone(urgent_deny["reminderId"])
            self.assertIn(urgent, {item["id"] for item in self.get_inbox(srv)})

            replay_revoke = self.invite_tool(
                srv, state_file, "replay", "--event-id", "evt-revoke-n1"
            )
            self.assertEqual(replay_revoke["result"], "DUPLICATE")
            self.assertEqual(replay_revoke["reminderId"], normal1)

            revoked2 = self.invite_tool(
                srv,
                state_file,
                "revoke",
                "--target",
                normal2,
                "--event-id",
                "evt-revoke-n2",
            )
            self.assertEqual(revoked2["result"], "REVOKED")
            self.assertEqual([item["id"] for item in self.get_inbox(srv)], [urgent])

    def test_missing_token_and_unknown_replay_fail_safely(self) -> None:
        with RunningServer() as srv:
            state_file = srv.data_dir / "synthetic-state.json"
            missing = self.run_tool(
                srv,
                state_file,
                "create-normal",
                "--event-id",
                "evt-missing-token",
                include_tokens=False,
            )
            self.assertEqual(missing.returncode, 2)
            self.assertEqual(missing.stdout, "")
            error = json.loads(missing.stderr)
            self.assertEqual(error["error"], "missing_token")
            self.assertFalse(state_file.exists())
            self.assertEqual(self.get_inbox(srv), [])
            self.assert_no_tokens(srv, missing.stderr, missing.stdout)

            unknown = self.run_tool(
                srv, state_file, "replay", "--event-id", "evt-does-not-exist"
            )
            self.assertEqual(unknown.returncode, 2)
            self.assertEqual(unknown.stdout, "")
            self.assertEqual(json.loads(unknown.stderr)["error"], "unknown_event_id")
            self.assert_no_tokens(srv, unknown.stderr)

    def test_wrong_token_can_be_recovered_with_exact_replay(self) -> None:
        with RunningServer() as srv:
            state_file = srv.data_dir / "synthetic-state.json"
            wrong_tokens = ("wrong-elder-token", "wrong-family-token")
            failed = self.run_tool(
                srv,
                state_file,
                "create-normal",
                "--event-id",
                "evt-uncertain-1",
                tokens=wrong_tokens,
            )
            self.assertEqual(failed.returncode, 1)
            self.assertEqual(failed.stdout, "")
            error = json.loads(failed.stderr)
            self.assertEqual(error["error"], "unauthorized")
            self.assert_no_tokens(
                srv, failed.stderr, state_file.read_text(encoding="utf-8")
            )
            state = json.loads(state_file.read_text(encoding="utf-8"))
            self.assertIsNone(state["events"]["evt-uncertain-1"]["result"])

            recovered = self.invite_tool(
                srv,
                state_file,
                "replay",
                "--event-id",
                "evt-uncertain-1",
            )
            self.assertEqual(recovered["result"], "CREATED")
            reminder_id = recovered["reminderId"]
            self.assertEqual(len(self.get_inbox(srv)), 1)

            replay_again = self.invite_tool(
                srv, state_file, "replay", "--event-id", "evt-uncertain-1"
            )
            self.assertEqual(replay_again["result"], "DUPLICATE")
            self.assertEqual(replay_again["reminderId"], reminder_id)
            self.assertEqual(len(self.get_inbox(srv)), 1)

    def test_duplicate_local_event_id_is_rejected_without_network(self) -> None:
        with RunningServer() as srv:
            state_file = srv.data_dir / "synthetic-state.json"
            first = self.invite_tool(
                srv, state_file, "create-normal", "--event-id", "evt-dup-local"
            )
            duplicate = self.run_tool(
                srv, state_file, "create-normal", "--event-id", "evt-dup-local"
            )
            self.assertEqual(duplicate.returncode, 2)
            self.assertEqual(json.loads(duplicate.stderr)["error"], "event_id_exists")
            self.assertEqual(len(self.get_inbox(srv)), 1)
            self.assertEqual(first["result"], "CREATED")

    def test_privacy_options_reject_arbitrary_summary_and_token_arguments(self) -> None:
        with RunningServer() as srv:
            state_file = srv.data_dir / "synthetic-state.json"
            with_summary = self.run_tool(
                srv,
                state_file,
                "create-normal",
                "--summary",
                "真实原文不应进入工具",
            )
            self.assertEqual(with_summary.returncode, 2)
            self.assertIn("unrecognized arguments", with_summary.stderr)
            self.assertFalse(state_file.exists())

            with_token = self.run_tool(
                srv,
                state_file,
                "inbox",
                "--token",
                "dummy-value",
            )
            self.assertEqual(with_token.returncode, 2)
            self.assertIn("unrecognized arguments: --token", with_token.stderr)
            self.assertEqual(with_token.stdout, "")

    def test_empty_inbox_after_all_closed(self) -> None:
        with RunningServer() as srv:
            state_file = srv.data_dir / "synthetic-state.json"
            reminder_id = self.invite_tool(
                srv, state_file, "create-normal", "--event-id", "evt-close-all"
            )["reminderId"]
            resolved = self.invite_tool(
                srv,
                state_file,
                "resolve",
                "--target",
                reminder_id,
                "--event-id",
                "evt-close-all-resolve",
            )
            self.assertEqual(resolved["result"], "RESOLVED")
            self.assertEqual(self.get_inbox(srv), [])

    def test_default_generated_event_ids_are_unique(self) -> None:
        with RunningServer() as srv:
            state_file = srv.data_dir / "synthetic-state.json"
            first = self.invite_tool(srv, state_file, "create-normal")
            second = self.invite_tool(srv, state_file, "create-normal")
            third = self.invite_tool(srv, state_file, "create-urgent")
            self.assertEqual(len({first["eventId"], second["eventId"], third["eventId"]}), 3)
            self.assertTrue(first["eventId"].startswith("evt-b30-normal-"))
            self.assertTrue(third["eventId"].startswith("evt-b30-urgent-"))
            self.assertEqual(len(self.get_inbox(srv)), 3)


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
    parser = argparse.ArgumentParser(description="B30 synthetic event tool tests")
    parser.add_argument("--report")
    args = parser.parse_args(argv)
    started = datetime.now(timezone.utc)
    clock = time.monotonic()
    suite = unittest.defaultTestLoader.loadTestsFromTestCase(SyntheticToolTests)
    runner = unittest.TextTestRunner(verbosity=2, resultclass=RecordingResult)
    result = runner.run(suite)
    summary = {
        "suite": "B30 synthetic event tool self-test",
        "version": "B-r2",
        "startedAt": started.replace(microsecond=0).isoformat().replace("+00:00", "Z"),
        "durationSeconds": round(time.monotonic() - clock, 3),
        "testsRun": result.testsRun,
        "passed": sum(1 for item in result.outcomes if item["status"] == "PASS"),
        "failed": len(result.failures),
        "errors": len(result.errors),
        "skipped": len(result.skipped),
        "outcomes": result.outcomes,
    }
    print(json.dumps({
        key: summary[key]
        for key in ("suite", "version", "testsRun", "passed", "failed", "errors", "skipped", "durationSeconds")
    }, ensure_ascii=False))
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
