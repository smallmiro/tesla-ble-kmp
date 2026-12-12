import json
from datetime import datetime, timezone
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest

from roadmo_drive_window import summarize


def clock(seconds):
    return datetime(2026, 12, 12, 1, 0, seconds, tzinfo=timezone.utc)


def record(second, event, **fields):
    return json.dumps({"timestamp": clock(second).isoformat(), "event": event, "fields": fields})


class DriveWindowTest(unittest.TestCase):
    def test_counts_completions_and_frames_independently_across_rotations(self):
        with TemporaryDirectory() as folder:
            first = Path(folder) / "one"
            second = Path(folder) / "two"
            first.write_text("\n".join([
                record(0, "ble.bootstrap", diagnostics_schema="2"),
                record(1, "query.finished", category="DRIVE", outcome="success"),
                record(2, "infotainment_reply", authentication="gcm-failed", fault_verification="unverified",
                       reported_fault="MESSAGEFAULT_ERROR_RESPONSE_MTU_EXCEEDED"),
                record(2, "query.finished", category="CHARGE", outcome="uncertain", last_unverified_fault="private"),
            ]))
            second.write_text("\n".join([
                record(3, "query.finished", category="DRIVE", outcome="uncertain", last_unverified_fault="private"),
                record(5, "query.finished", category="DRIVE", outcome="success"),
                record(6, "ble.link_lost"), record(8, "query.finished", category="DRIVE", outcome="failure"),
            ]))
            summary = summarize([second, first], clock(1), clock(8))
            self.assertEqual({"success": 2, "uncertain": 1, "failure": 0, "other": 0}, summary["queries"]["DRIVE"])
            self.assertEqual(1, summary["queries"]["CHARGE"]["uncertain"])
            self.assertEqual(1, summary["unverified_size_frames"])
            self.assertEqual(1, summary["link_losses"])
            self.assertEqual(4000, summary["longest_drive_success_gap_ms"])
            self.assertEqual(0, summary["leading_ms"])
            self.assertEqual(3000, summary["trailing_ms"])
            self.assertNotIn("private", json.dumps(summary))
            empty = summarize([first, second], clock(6), clock(8))
            self.assertIsNone(empty["longest_drive_success_gap_ms"])
            self.assertEqual(2000, empty["window_without_drive_success_ms"])


if __name__ == "__main__":
    unittest.main()
