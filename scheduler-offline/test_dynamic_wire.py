"""Malformed wire cases that must never produce a candidate."""
import json
from pathlib import Path
import sys
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parent))

from dynamic_replan import solve


class DynamicWireTest(unittest.TestCase):
    def test_unknown_version_is_rejected_without_downgrading(self):
        result = solve(json.dumps({
            "contractVersion": "hc-scheduler-offline/0.3", "hashProfile": "JCS-SHA256",
            "correlationId": "request", "snapshotId": "snapshot", "snapshotHash": "0" * 64,
            "inputHash": "0" * 64, "payload": {},
        }).encode())
        self.assertEqual("UNSUPPORTED_CONTRACT", result["outcome"])
        self.assertEqual([], result["assignments"])

    def test_duplicate_keys_are_rejected(self):
        result = solve(b'{"payload":{}, "payload":{}}')
        self.assertEqual("INPUT_INVALID", result["outcome"])
        self.assertEqual([], result["assignments"])

    def test_oversized_integer_lexeme_returns_structured_rejection(self):
        result = solve(b"1" * 4500)
        self.assertEqual("INPUT_INVALID", result["outcome"])
        self.assertEqual([], result["assignments"])


if __name__ == "__main__":
    unittest.main()
