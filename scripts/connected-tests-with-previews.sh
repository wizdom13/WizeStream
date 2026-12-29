#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"

collect_previews() {
    mkdir -p "$ROOT_DIR/app/build/reports/androidTests/connected"
    timeout 10s adb logcat -d -b main -b system -b crash \
        > "$ROOT_DIR/app/build/reports/androidTests/connected/device-logcat.txt" || true
    timeout 10s adb pull /sdcard/Download/wizestream-player-layout-previews \
        "${RUNNER_TEMP:-$ROOT_DIR/app/build/outputs}/player-layout-previews" || true
    local history_traces=/sdcard/Android/data/org.wisso.newpipematerial.debug/files/history-navigation
    if timeout 5s adb shell test -d "$history_traces"; then
        timeout 10s adb pull "$history_traces" \
            "$ROOT_DIR/app/build/reports/androidTests/connected/history-navigation" || true
    fi
    local playback_traces=/sdcard/Download/wizestream-playback-diagnostics
    if timeout 5s adb shell test -d "$playback_traces"; then
        timeout 10s adb pull "$playback_traces" \
            "$ROOT_DIR/app/build/reports/androidTests/connected/inline-playback" || true
    fi
    kill "$LOGCAT_PID" 2>/dev/null || true
}

# Keep the test command's exit status while collecting previews on both success and failure.
trap collect_previews EXIT
# Stream progress before a disconnected emulator can make its saved logs unavailable.
# Include native fatal signals and debugger backtraces, not only Java test progress.
adb logcat -b main -b system -b crash -v threadtime -s \
    TestRunner AndroidRuntime HistoryLoadingBenchmark HistoryNavigationBenchmark HistoryDiskStateStress:I \
    RealtimeTranslationPerf:I \
    libc:F DEBUG:I crash_dump32:I crash_dump64:I tombstoned:I &
LOGCAT_PID=$!
# Leave time for logs and reports before the enclosing CI job expires.
# Only the full API 35 suite needs the longer connected-test budget.
# Match the JVM and plugin qualification jobs: package the growing APK with a
# bounded worker pool and a 4 GiB Gradle heap, not the local 2 GiB default.
timeout --signal=TERM --kill-after=30s "${CONNECTED_TEST_TIMEOUT:-20m}" \
    "$ROOT_DIR/scripts/build.sh" connected --max-workers=2 \
    '-Dorg.gradle.jvmargs=-Xmx4096M --add-opens jdk.compiler/com.sun.tools.javac.model=ALL-UNNAMED' \
    "$@"

# Run once on a disposable full-suite emulator, after Gradle uninstalls its APKs.
if [[ "${GITHUB_ACTIONS:-}" == true && " $* " == *" -Pandroid.testInstrumentationRunnerArguments.shardIndex=0 "* ]]; then
    bash "$ROOT_DIR/scripts/check-incognito-restart.sh"
fi
