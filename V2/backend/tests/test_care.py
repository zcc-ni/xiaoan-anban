import sys
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from anban.store import ReminderStore
from fixtures import make_report


class WeeklyTests(unittest.TestCase):
    def test_days_window_follow_up_and_new_episode(self):
        with tempfile.TemporaryDirectory() as directory:
            store = ReminderStore(Path(directory) / "care.db")
            try:
                lamp = "卧室台灯无法点亮。请确认是否影响日常照明。"
                with patch("anban.store.utc_now", return_value="2026-12-10T15:00:00Z"):
                    first = store.process_report(make_report("a", summary="刚才" + lamp))
                    store.follow_up(first.reminder_id)
                with patch("anban.store.utc_now", return_value="2026-12-12T16:00:00Z"):
                    repeat = store.process_report(make_report("b", summary="今晚" + lamp))
                    self.assertEqual(first.reminder_id, repeat.reminder_id)
                    self.assertFalse(repeat.changed)
                    self.assertIn("涉及 2 天", store.family_overview()["weekly"])
                with patch("anban.store.utc_now", return_value="2026-12-19T16:00:00Z"):
                    self.assertIn("共 0 件事", store.family_overview()["weekly"])
                    self.assertEqual(len(store.get_inbox()), 1)
                    new = store.process_report(make_report("c", summary=lamp))
                    self.assertNotEqual(new.reminder_id, first.reminder_id)
                    store.process_report(make_report("d", intent="RESOLVED", target=new.reminder_id))
                    self.assertIn("已解决 1 件", store.family_overview()["weekly"])
                    again = store.process_report(make_report("e", summary=lamp))
                    self.assertNotEqual(again.reminder_id, new.reminder_id)
            finally:
                store.close()
