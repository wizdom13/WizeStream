#!/usr/bin/env python3
"""Read-only ADB capture of matched short and extended playback workloads."""
import argparse
import csv
import json
import math
import os
from pathlib import Path
import re
import statistics
import subprocess
import time


FIELDS = ("phase", "elapsed_s", "phase_s", "pid", "status", "pss_kib",
          "java_pss_kib", "native_pss_kib", "graphics_pss_kib", "cpu_percent",
          "battery_deci_c", "thermal_status", "frames", "janky_frames",
          "interval_frames", "interval_janky_percent", "timed_frames",
          "frame_p95_ms", "frame_max_ms", "cache_kib", "code_cache_kib",
          "images_kib", "player_kib")
METRICS = FIELDS[5:]
MATCH = ("package", "model", "sdk", "fingerprint", "workload", "case_id",
         "mode", "minutes", "interval", "idle_minutes", "recovery_minutes", "cache", "interaction")


def number(pattern, text, cast=int):
    match = re.search(pattern, text, re.MULTILINE)
    return cast(match.group(1)) if match else None


def memory(text):
    pss = number(r"^\s*TOTAL PSS:\s*(\d+)", text)
    if pss is None:
        pss = number(r"^\s*TOTAL\s+(\d+)\s+\d+", text)
    return {"pss_kib": pss,
            "java_pss_kib": number(r"^\s*Java Heap:\s*(\d+)", text),
            "native_pss_kib": number(r"^\s*Native Heap:\s*(\d+)", text),
            "graphics_pss_kib": number(r"^\s*Graphics:\s*(\d+)", text)}


class Adb:
    def __init__(self, serial):
        self.command = ["adb"] + (["-s", serial] if serial else [])

    def shell(self, *args):
        try:
            result = subprocess.run(self.command + ["shell", *args], text=True,
                                    capture_output=True, timeout=20, check=False)
            return result.stdout if result.returncode == 0 else ""
        except subprocess.TimeoutExpired:
            return ""

    def pid(self, package):
        found = self.shell("pidof", package).split()
        if len(found) == 1 and found[0].isdigit():
            return int(found[0])
        for command in (("ps", "-A"), ("ps",)):
            lines = self.shell(*command).splitlines()
            if not lines or "PID" not in lines[0].split():
                continue
            column = lines[0].split().index("PID")
            for line in lines[1:]:
                fields = line.split()
                if len(fields) > column and fields[-1] == package and fields[column].isdigit():
                    return int(fields[column])
        return None


class FrameWindow:
    """Keep only the previous counters and timestamp, never window names or dumps."""

    def __init__(self):
        self.previous = None
        self.latest = None

    def sample(self, graphics, row):
        counts = row["frames"], row["janky_frames"]
        previous, self.previous = self.previous, counts
        if previous and None not in counts + previous:
            total, janky = (a - b for a, b in zip(counts, previous))
            if 0 <= janky <= total:
                row["interval_frames"] = total
                if total:
                    row["interval_janky_percent"] = round(100 * janky / total, 2)

        # The platform retains a small rolling history. Each window may have a
        # different column layout. Skip incomplete, flagged and repeated frames.
        durations = []
        newest = self.latest
        for block in graphics.split("---PROFILEDATA---")[1::2]:
            rows = csv.DictReader(block.strip().splitlines())
            for frame in rows:
                try:
                    start = int(frame["IntendedVsync"])
                    end = int(frame["FrameCompleted"])
                    if int(frame["Flags"]) or not 0 < start < end < 2**63 - 1:
                        continue
                except (KeyError, TypeError, ValueError):
                    continue
                if self.latest is None or start > self.latest:
                    durations.append((end - start) / 1_000_000)
                    newest = max(newest or 0, start)
        # First snapshot in each phase is the baseline, including idle frames.
        if self.latest is not None and durations:
            durations.sort()
            row["timed_frames"] = len(durations)
            row["frame_p95_ms"] = round(durations[math.ceil(len(durations) * .95) - 1], 2)
            row["frame_max_ms"] = round(durations[-1], 2)
        self.latest = newest


def snapshot(adb, package, pid, window=None, cache=False):
    before = adb.pid(package)
    if before != pid:
        return {"pid": before, "status": "process_changed"}
    result = memory(adb.shell("dumpsys", "meminfo", str(pid)))
    cpu = adb.shell("dumpsys", "cpuinfo")
    result["cpu_percent"] = number(r"^\s*([\d.]+)%\s+" + str(pid) + r"/" + re.escape(package) + r":", cpu, float)
    result["battery_deci_c"] = number(r"^\s*temperature:\s*(-?\d+)", adb.shell("dumpsys", "battery"))
    result["thermal_status"] = number(r"^\s*Thermal Status:\s*([0-6])\b", adb.shell("dumpsys", "thermalservice"))
    graphics = adb.shell("dumpsys", "gfxinfo", package, "framestats")
    result["frames"] = number(r"^\s*Total frames rendered:\s*(\d+)", graphics)
    result["janky_frames"] = number(r"^\s*Janky frames:\s*(\d+)", graphics)
    if window is not None:
        window.sample(graphics, result)
    if cache:
        result.update({key + "_kib": value for key, value in cache_sizes(adb, package).items()})
    after = adb.pid(package)
    if after != pid:
        return {"pid": after, "status": "process_changed"}
    return dict(result, pid=pid, status="ok" if result["pss_kib"] is not None else "missing_pss")


def cache_sizes(adb, package):
    paths = {"cache": "cache", "code_cache": "code_cache", "images": "cache/image_cache",
             "player": f"/sdcard/Android/data/{package}/cache/exoplayer"}
    # One missing folder must not turn other readings into zero or hide them.
    result = {}
    for key, path in paths.items():
        output = adb.shell("run-as", package, "du", "-sk", path)
        result[key] = number(r"^\s*(\d+)\s+" + re.escape(path) + r"\s*$", output)
    return result


def phase(adb, args, writer, stream, pid, start, name, minutes):
    phase_start = time.monotonic()
    duration = minutes * 60
    window = FrameWindow()
    target = 0
    while True:
        time.sleep(max(0, phase_start + target - time.monotonic()))
        at = time.monotonic()
        row = snapshot(adb, args.package, pid, window, args.cache)
        writer.writerow(dict(row, phase=name, elapsed_s=round(at - start, 1),
                             phase_s=round(at - phase_start, 1)))
        stream.flush()
        print(f"{name}: {round(at - phase_start)}s, PSS {row.get('pss_kib')} KiB ({row['status']})", flush=True)
        if row["status"] == "process_changed":
            return False
        if at - phase_start >= duration:
            return True
        # Do not catch up missed samples with a burst of expensive ADB calls.
        target = min(duration, max(target + args.interval,
                                   (int((time.monotonic() - phase_start) / args.interval) + 1) * args.interval))


def capture(args):
    adb = Adb(args.serial)
    if not adb.shell("pm", "path", args.package).startswith("package:"):
        raise SystemExit("Package not installed or ADB device unavailable")
    package_info = adb.shell("dumpsys", "package", args.package)
    metadata = {key: getattr(args, key) for key in MATCH if hasattr(args, key)}
    metadata.update(label=args.label, model=adb.shell("getprop", "ro.product.model").strip(),
                    sdk=adb.shell("getprop", "ro.build.version.sdk").strip(),
                    fingerprint=adb.shell("getprop", "ro.build.fingerprint").strip(),
                    version_code=number(r"\bversionCode=(\d+)", package_info),
                    status="incomplete")
    if args.expected_version_code is not None and metadata["version_code"] != args.expected_version_code:
        raise SystemExit("Installed version code does not match expected build")
    input("Open the app, stop playback, settle at Home, then press Enter for idle samples: ")
    pid = adb.pid(args.package)
    if pid is None:
        raise SystemExit("App process not found; open the app first")
    args.output.mkdir(parents=True, exist_ok=False)
    manifest = args.output / "manifest.json"
    def save():
        manifest.write_text(json.dumps(metadata, indent=2) + "\n", encoding="utf-8")
    save()
    start = time.monotonic()
    try:
        with (args.output / "samples.csv").open("w", newline="", encoding="utf-8") as stream:
            writer = csv.DictWriter(stream, fieldnames=FIELDS)
            writer.writeheader()
            if args.cache:
                metadata["cache_before_kib"] = cache_sizes(adb, args.package)
            for name, minutes, prompt in (("idle", args.idle_minutes, None),
                                          ("playback", args.minutes, "Start matched playback, then press Enter: "),
                                          ("recovery", args.recovery_minutes, "Stop and dismiss playback (do not force-stop), then press Enter: ")):
                if prompt:
                    input(prompt)
                if not phase(adb, args, writer, stream, pid, start, name, minutes):
                    metadata["status"] = "process_changed"
                    return
            if args.cache:
                metadata["cache_after_kib"] = cache_sizes(adb, args.package)
            metadata["status"] = "complete"
    finally:
        save()


def summary(directory):
    meta = json.loads((directory / "manifest.json").read_text(encoding="utf-8"))
    with (directory / "samples.csv").open(newline="", encoding="utf-8") as stream:
        rows = list(csv.DictReader(stream))
    meta.setdefault("interaction", "steady")
    phases = {}
    for phase_name in ("idle", "playback", "recovery"):
        phase_rows = [row for row in rows if row["phase"] == phase_name and row["status"] != "process_changed"]
        metrics = {}
        for key in METRICS:
            values = [float(row[key]) for row in phase_rows if row.get(key) not in (None, "")]
            if values:
                metrics[key] = {"count": len(values), "median": statistics.median(values),
                                "max": max(values), "first": values[0], "last": values[-1]}
        phases[phase_name] = {"samples": len(phase_rows), "metrics": metrics}
    return meta, phases


def compare(baseline, candidate):
    a, a_phases = summary(baseline)
    b, b_phases = summary(candidate)
    if a["status"] != "complete" or b["status"] != "complete":
        raise SystemExit("Incomplete capture or process restart; examine the individual evidence first")
    mismatches = [key for key in MATCH if a.get(key) != b.get(key)]
    if mismatches:
        raise SystemExit("Workloads do not match: " + ", ".join(mismatches))
    return {"baseline": a["label"], "candidate": b["label"],
            "baseline_phases": a_phases, "candidate_phases": b_phases}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(dest="command", required=True)
    record = commands.add_parser("capture")
    record.add_argument("--output", required=True, type=Path)
    record.add_argument("--label", required=True)
    record.add_argument("--case-id", required=True, help="Non-private label for the matched video and codec")
    record.add_argument("--package", default="org.wisso.newpipematerial")
    record.add_argument("--serial", default=os.environ.get("ANDROID_SERIAL"))
    record.add_argument("--expected-version-code", type=int)
    record.add_argument("--workload", choices=("local720p", "youtube720p", "live720p"), required=True)
    record.add_argument("--interaction", choices=("steady", "tabs", "scroll"), default="steady")
    record.add_argument("--mode", choices=("inline", "fullscreen", "popup"), required=True)
    record.add_argument("--minutes", type=int, choices=(5, 30, 60, 480), default=30)
    record.add_argument("--interval", type=int, choices=(30, 60), default=30)
    record.add_argument("--idle-minutes", type=int, choices=(5, 10), default=5)
    record.add_argument("--recovery-minutes", type=int, choices=(5, 10), default=5)
    record.add_argument("--cache", action="store_true", help="Sample debug-only cache sizes throughout the run")
    compare_parser = commands.add_parser("compare")
    compare_parser.add_argument("baseline", type=Path)
    compare_parser.add_argument("candidate", type=Path)
    args = parser.parse_args()
    if args.command == "capture":
        if not re.fullmatch(r"[A-Za-z0-9_]+(?:\.[A-Za-z0-9_]+)+", args.package):
            parser.error("Invalid package name")
        capture(args)
    else:
        print(json.dumps(compare(args.baseline, args.candidate), indent=2))


if __name__ == "__main__":
    main()
