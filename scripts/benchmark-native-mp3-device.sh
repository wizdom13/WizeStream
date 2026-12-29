#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
set -euo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")/.."
backend="${1:?Usage: $0 java|native OUTPUT_DIRECTORY [30|292]}"
out="${2:?Provide an evidence output directory}"
seconds="${3:-30}"
case "$seconds" in
    30|292) ;;
    *) echo "Use 30 or 292 seconds" >&2; exit 2 ;;
esac
case "$backend" in
    java) enabled=false ;;
    native) enabled=true ;;
    *) echo "Backend must be java or native" >&2; exit 2 ;;
esac
# A single attached, authorized test phone; do not collect its serial.
test "$(adb devices | awk 'NR > 1 && $2 == "device" { n++ } END { print n+0 }')" -eq 1
test "$(adb shell getprop ro.kernel.qemu | tr -d '\r')" != 1
test "$(adb shell getprop ro.boot.qemu | tr -d '\r')" != 1
abi="$(adb shell getprop ro.product.cpu.abi | tr -d '\r')"
case "$abi" in
    arm64-v8a|armeabi-v7a) ;;
    *) echo "Physical ARM device required, got $abi" >&2; exit 1 ;;
esac
git diff --quiet
git diff --cached --quiet
commit="$(git rev-parse HEAD)"
run_id="$(date +%s)-$$"
mkdir -p "$out"
evidence="$out/$backend-$run_id"
mkdir "$evidence"
adb shell dumpsys battery | awk '/^[[:space:]]*temperature:/ { print $2 }' > "$evidence/battery-temperature-before.txt"
./gradlew --no-daemon clean -DskipFormatKtlint
if [ "$enabled" = true ]; then
    bash scripts/build-native-mp3-probe.sh "$abi" candidate
fi
# Read continuously so long runs cannot lose the first trials to log rotation.
# Retain only the benchmark tags within this run's markers.
stream="$evidence/stream"
mkfifo "$stream"
adb logcat -T 1 -v brief -s NativeMp3PhysicalBenchmark:I Mp3FromAudio:D > "$stream" &
logger=$!
awk -v id="$run_id" 'index($0, "BEGIN " id) { active=1 } active { print; fflush() } index($0, "END " id) { active=0 }' \
    < "$stream" > "$evidence/conversion.log" &
reader=$!
stop_capture() {
    kill "$logger" 2>/dev/null || true
    wait "$logger" || true
    wait "$reader"
    rm -f "$stream"
}
trap stop_capture EXIT
./gradlew :app:connectedDebugAndroidTest \
    "-PnativeMp3Candidate=$enabled" \
    -Pandroid.testInstrumentationRunnerArguments.class=us.shandian.giga.postprocessing.NativeMp3PhysicalBenchmarkTest \
    -Pandroid.testInstrumentationRunnerArguments.nativeMp3PhysicalBenchmark=true \
    "-Pandroid.testInstrumentationRunnerArguments.nativeMp3BenchmarkBackend=$backend" \
    "-Pandroid.testInstrumentationRunnerArguments.nativeMp3BenchmarkSeconds=$seconds" \
    "-Pandroid.testInstrumentationRunnerArguments.nativeMp3BenchmarkRun=$run_id" \
    "-Pandroid.testInstrumentationRunnerArguments.nativeMp3BenchmarkCommit=$commit" \
    -DskipFormatKtlint
for attempt in {1..10}; do
    if grep -Fq "END $run_id" "$evidence/conversion.log"; then break; fi
    sleep 1
done
trap - EXIT
stop_capture
adb shell dumpsys battery | awk '/^[[:space:]]*temperature:/ { print $2 }' > "$evidence/battery-temperature-after.txt"
python3 scripts/mp3_benchmark_report.py "$evidence" "$run_id" "$backend" "$seconds"
printf 'Verified benchmark evidence: %s\n' "$evidence"
