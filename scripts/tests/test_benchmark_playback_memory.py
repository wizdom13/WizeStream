import importlib.util
import pathlib
import unittest


SPEC = importlib.util.spec_from_file_location(
    "benchmark", pathlib.Path(__file__).resolve().parents[1] / "benchmark-playback-memory.py")
benchmark = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(benchmark)


class FakeAdb:
    def __init__(self, pids):
        self.pids = iter(pids)

    def pid(self, package):
        return next(self.pids)

    def shell(self, *args):
        return {"meminfo": "TOTAL PSS: 1234\n Java Heap: 345\n Native Heap: 567\n Graphics: 89",
                "cpuinfo": "  99% 20/other: x\n  7.5% 42/org.example.app: y",
                "battery": "  temperature: 315", "thermalservice": " Thermal Status: 2",
                "gfxinfo": "Total frames rendered: 100\nJanky frames: 5"}.get(args[1], "")


class BenchmarkTest(unittest.TestCase):
    def test_pss_modern_legacy_missing(self):
        self.assertEqual(benchmark.memory("TOTAL PSS: 1234")["pss_kib"], 1234)
        self.assertEqual(benchmark.memory(" TOTAL  500  10  20")["pss_kib"], 500)
        self.assertIsNone(benchmark.memory("TOTAL SWAP PSS: 99")["pss_kib"])

    def test_snapshot_filters_other_processes(self):
        row = benchmark.snapshot(FakeAdb([42, 42]), "org.example.app", 42)
        self.assertEqual(row["status"], "ok")
        self.assertEqual(row["cpu_percent"], 7.5)
        self.assertEqual(row["battery_deci_c"], 315)
        self.assertEqual(row["thermal_status"], 2)
        self.assertEqual(row["janky_frames"], 5)

    def test_restart_during_sample_discards_mixed_metrics(self):
        for pids in ([99], [42, 99], [42, None]):
            row = benchmark.snapshot(FakeAdb(pids), "org.example.app", 42)
            self.assertEqual(row["status"], "process_changed")
            self.assertNotIn("pss_kib", row)


if __name__ == "__main__":
    unittest.main()
