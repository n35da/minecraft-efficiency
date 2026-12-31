#!/usr/bin/env python3
"""Checks tools/players/gc_digest.py on a few lines in the JVM's own format."""
import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "players"))
import gc_digest  # noqa: E402

LOG = """\
[0.012s] Using G1
[12.500s] GC(3) Pause Young (Normal) (G1 Evacuation Pause) 4000M->900M(8192M) 21.500ms
[100.100s] GC(9) Pause Young (Concurrent Start) (G1 Humongous Allocation) 5000M->3000M(8192M) 30.250ms
[100.400s] GC(10) Concurrent Mark Cycle 200.000ms
[130.000s] GC(11) Pause Young (Normal) (GCLocker Initiated GC) 5200M->3100M(8192M) 10.000ms
[401.000s] Worker-Main-2: Retried waiting for GCLocker too often allocating 262147 words
[402.000s] GC(12) Pause Full (G1 Compaction Pause) 8150M->3823M(8192M) 900.000ms
""".splitlines()


class GcDigestTest(unittest.TestCase):
    def test_parts(self):
        parts = gc_digest.digest(LOG, [("measured", 90.0), ("stopping", 400.0)])
        self.assertEqual({"Young (Normal) (G1 Evacuation Pause)": 1}, parts["start"]["pauses"])
        self.assertEqual(2, sum(parts["measured"]["pauses"].values()))
        self.assertEqual(40.2, round(parts["measured"]["pause_ms"], 1))
        self.assertEqual(3100, parts["measured"]["heap_after_max_mb"])
        self.assertEqual(0, parts["measured"]["gave_up"])
        self.assertEqual(1, parts["stopping"]["gave_up"])
        self.assertEqual({"Full (G1 Compaction Pause)": 1}, parts["stopping"]["pauses"])

    def test_whole_log(self):
        parts = gc_digest.digest(LOG)
        self.assertEqual(["start"], list(parts))
        self.assertEqual(900.0, parts["start"]["longest_ms"])


if __name__ == "__main__":
    unittest.main()
