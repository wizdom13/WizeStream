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


class FrameWindowTest(unittest.TestCase):
    @staticmethod
    def sample(window, lines, frames=100, janky=5):
        row = {"frames": frames, "janky_frames": janky}
        text = "---PROFILEDATA---\nFlags,IntendedVsync,Other,FrameCompleted,\n"
        window.sample(text + lines + "\n---PROFILEDATA---", row)
        return row

    def test_rolling_buffer_and_counter_reset(self):
        window = benchmark.FrameWindow()
        first = "0,1000000,0,6000000,"
        self.assertNotIn("frame_p95_ms", self.sample(window, first))
        lines = first + "\n0,12000000,0,42000000,\n1,16000000,0,99000000,\nbad"
        row = self.sample(window, lines, 120, 7)
        self.assertEqual(row["interval_janky_percent"], 10)
        self.assertEqual(row["timed_frames"], 1)
        self.assertEqual(row["frame_p95_ms"], 30)
        repeat = self.sample(window, lines, 2, 1)
        self.assertNotIn("frame_max_ms", repeat)
        self.assertNotIn("interval_frames", repeat)

    def test_percentile_excludes_tail_and_unfinished_rows(self):
        window = benchmark.FrameWindow()
        self.sample(window, "0,1,0,100,")
        lines = [f"0,{i},0,{i + i * 1000000}," for i in range(2, 22)]
        lines.extend(["0,22,0,9223372036854775807,", "0,23,0,1,"])
        row = self.sample(window, "\n".join(lines))
        self.assertEqual(row["frame_p95_ms"], 20)
        self.assertEqual(row["frame_max_ms"], 21)
        self.assertNotIn("interval_janky_percent", row)

    def test_cache_is_opt_in_and_missing_sizes_are_unknown(self):
        class CacheAdb(FakeAdb):
            def shell(self, *args):
                if args[0] == "run-as":
                    return "123 cache/image_cache" if args[-1] == "cache/image_cache" else ""
                return super().shell(*args)

        adb = CacheAdb([42] * 4)
        self.assertNotIn("images_kib", benchmark.snapshot(adb, "org.example.app", 42))
        row = benchmark.snapshot(adb, "org.example.app", 42, cache=True)
        self.assertEqual(row["images_kib"], 123)
        self.assertIsNone(row["player_kib"])


if __name__ == "__main__":
    unittest.main()
