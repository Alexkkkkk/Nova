"""Regression tests for live snapshots and GitHub sync metadata."""
from __future__ import annotations

import json
import tempfile
import unittest
from pathlib import Path

from training.live_sync import LiveSync


class LiveSyncPushTests(unittest.TestCase):
    def test_successful_push_persists_timestamp_remotely_and_locally(self) -> None:
        with tempfile.TemporaryDirectory() as temp:
            sync = LiveSync(
                run_id="test-run",
                out_dir=temp,
                http_port=0,
                github=False,
                verbose=False,
            )
            sync._github = True  # Mock the transport; no credentials or network are used.
            pushed_live: list[dict] = []

            def put(path: str, text: str, _message: str) -> bool:
                if path.endswith("live.json"):
                    pushed_live.append(json.loads(text))
                return True

            sync._put = put  # type: ignore[method-assign]
            sync.update(step=1, total_steps=10, loss=0.5)
            sync.flush()

            self.assertTrue(sync.push())
            self.assertEqual(1, len(pushed_live))
            pushed_timestamp = pushed_live[0]["git_synced_at"]
            self.assertIsNotNone(pushed_timestamp)

            local = json.loads(sync.live_path.read_text(encoding="utf-8"))
            self.assertEqual(pushed_timestamp, local["git_synced_at"])

    def test_failed_live_put_restores_previous_timestamp(self) -> None:
        with tempfile.TemporaryDirectory() as temp:
            sync = LiveSync(
                run_id="test-run",
                out_dir=temp,
                http_port=0,
                github=False,
                verbose=False,
            )
            sync._github = True
            sync._s["git_synced_at"] = 123.0

            def fail(_path: str, _text: str, _message: str) -> bool:
                sync._git_error = "offline"
                return False

            sync._put = fail  # type: ignore[method-assign]
            self.assertFalse(sync.push())
            expected = sync._iso(123.0)
            self.assertEqual(expected, sync.snapshot()["git_synced_at"])
            self.assertEqual(expected, json.loads(sync.live_path.read_text(encoding="utf-8"))["git_synced_at"])


if __name__ == "__main__":
    unittest.main()
