# SPDX-License-Identifier: GPL-3.0-or-later
"""Join the four production postprocessor records to the physical ARM benchmark."""
import json
import re
import sys
from pathlib import Path

TIMING = re.compile(
    r"MP3 conversion timing \(ms\): transcode=(\d+), replace=(\d+), backend=(java|native), "
    r"codecAndInput=(\d+), encode=(\d+), tempOutput=(\d+), encoderFinish=(\d+)$")
STAGES = ("transcode", "replace", "codecAndInput", "encode", "tempOutput", "encoderFinish")


def report(lines, run_id, backend, seconds):
    timings = []
    result = None
    retry = False
    started = ended = False
    for line in lines:
        if line.endswith("BEGIN " + run_id):
            if started:
                raise ValueError("Duplicate run")
            started = True
        if not started or ended:
            continue
        if "Native MP3 encoding failed; retrying with Java" in line:
            retry = True
        match = TIMING.search(line)
        if match:
            transcode, replace, actual, *stages = match.groups()
            timings.append({
                "actualBackend": actual,
                "fallback": retry or actual != backend,
                "stagesMs": dict(zip(STAGES, map(int, [transcode, replace, *stages]))),
            })
            retry = False
        marker = f"RESULT {run_id} "
        if marker in line:
            if result is not None:
                raise ValueError("Duplicate result")
            result = json.loads(line.split(marker, 1)[1])
        if line.endswith("END " + run_id):
            ended = True

    if not ended or retry or not result or len(timings) != 4:
        raise ValueError("Incomplete conversion log")
    if result["backend"] != backend or result["seconds"] != seconds:
        raise ValueError("Unexpected benchmark configuration")
    conversions = result["conversions"]
    if len(conversions) != 4 or [row["warmup"] for row in conversions] != [True, False, False, False]:
        raise ValueError("Expected one warm-up and three trials")
    if [row["elapsedMs"] for row in conversions[1:]] != result["trialsMs"]:
        raise ValueError("Unexpected trial order")
    for conversion, timing in zip(conversions, timings):
        conversion.update(timing)
    result["accepted"] = not any(row["fallback"] for row in conversions)
    return result


if __name__ == "__main__":
    folder, run, requested, duration = sys.argv[1:]
    directory = Path(folder)
    data = report((directory / "conversion.log").read_text().splitlines(),
                  run, requested, int(duration))
    (directory / "result.json").write_text(json.dumps(data, indent=2) + "\n")
    if not data["accepted"]:
        sys.exit("Encoder fallback or mismatch, evidence retained but comparison rejected")
