#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
set -euo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")/.."
backend="${1:?Usage: $0 java|native OUTPUT_DIRECTORY}"
out="${2:?Provide an evidence output directory}"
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
./gradlew :app:connectedDebugAndroidTest \
    "-PnativeMp3Candidate=$enabled" \
    -Pandroid.testInstrumentationRunnerArguments.class=us.shandian.giga.postprocessing.NativeMp3PhysicalBenchmarkTest \
    -Pandroid.testInstrumentationRunnerArguments.nativeMp3PhysicalBenchmark=true \
    "-Pandroid.testInstrumentationRunnerArguments.nativeMp3BenchmarkBackend=$backend" \
    "-Pandroid.testInstrumentationRunnerArguments.nativeMp3BenchmarkRun=$run_id" \
    "-Pandroid.testInstrumentationRunnerArguments.nativeMp3BenchmarkCommit=$commit" \
    -DskipFormatKtlint
# Never clear the user's log buffer. Retain only the two benchmark tags and this run's interval.
adb logcat -d -v brief -s NativeMp3PhysicalBenchmark:I Mp3FromAudio:D \
    | awk -v id="$run_id" 'index($0, "BEGIN " id) { active=1 } active { print } index($0, "END " id) { active=0 }' \
    > "$evidence/conversion.log"
grep -F "RESULT $run_id " "$evidence/conversion.log" | sed "s/^.*RESULT $run_id //" > "$evidence/result.json"
test "$(wc -l < "$evidence/result.json")" -eq 1
grep -F "END $run_id" "$evidence/conversion.log"
# The backend log is provided by the end-to-end qualification change.
test "$(grep -c "backend=$backend," "$evidence/conversion.log" || true)" -eq 4
adb shell dumpsys battery | awk '/^[[:space:]]*temperature:/ { print $2 }' > "$evidence/battery-temperature-after.txt"
printf 'Verified benchmark evidence: %s\n' "$evidence"
