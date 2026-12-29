# SPDX-License-Identifier: GPL-3.0-or-later
import importlib.util
import json
import pathlib
import unittest

SPEC = importlib.util.spec_from_file_location(
    "report", pathlib.Path(__file__).resolve().parents[1] / "mp3_benchmark_report.py")
benchmark = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(benchmark)


class ReportTest(unittest.TestCase):
    def log(self, backend="native", seconds=292):
        result = {"backend": backend, "seconds": seconds, "trialsMs": [11, 12, 13],
                  "conversions": [{"elapsedMs": 10 + i, "warmup": i == 0, "thermalAfter": None}
                                  for i in range(4)]}
        rows = [f"MP3 conversion timing (ms): transcode=7, replace=1, backend={backend}, "
                f"codecAndInput=2, encode={i}, tempOutput=1, encoderFinish=0" for i in range(4)]
        return ["I/Test: BEGIN 123", *rows, "I/Test: RESULT 123 " + json.dumps(result), "I/Test: END 123"]

    def test_reports_ordered_stages_including_warmup(self):
        for backend, seconds in (("native", 292), ("java", 30)):
            data = benchmark.report(self.log(backend, seconds), "123", backend, seconds)
            self.assertTrue(data["accepted"])
            self.assertEqual([0, 1, 2, 3], [row["stagesMs"]["encode"] for row in data["conversions"]])
            self.assertIsNone(data["conversions"][0]["thermalAfter"])

    def test_keeps_and_rejects_fallback(self):
        log = self.log()
        log[2] = log[2].replace("backend=native", "backend=java")
        log.insert(2, "Native MP3 encoding failed; retrying with Java")
        data = benchmark.report(log, "123", "native", 292)
        self.assertFalse(data["accepted"])
        self.assertEqual("java", data["conversions"][1]["actualBackend"])
        self.assertEqual([False, True, False, False], [row["fallback"] for row in data["conversions"]])

    def test_rejects_incomplete_mixed_and_mismatched_evidence(self):
        log = self.log()
        for rows in (log[:-1], log[1:], log[:2] + log[3:], log[:2] + log[1:],
                     self.log(seconds=30), self.log(backend="java")):
            with self.assertRaises(ValueError):
                benchmark.report(rows, "123", "native", 292)
