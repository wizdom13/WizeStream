#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
DIAGNOSTICS_DIR="$ROOT_DIR/app/build/outputs/plugin-compatibility-diagnostics"
DEVICE_SERIAL="${ANDROID_SERIAL:-emulator-5554}"
mkdir -p "$DIAGNOSTICS_DIR"
cd "$ROOT_DIR"

diagnose() {
    printf '\nCommand:'
    printf ' %q' "$@"
    printf '\n'
    if timeout --signal=TERM --kill-after=2s 15s "$@"; then
        return 0
    else
        printf 'Diagnostic exit status: %s\n' "$?"
    fi
}

collect_preinstall_diagnostics() {
    date -u '+%Y-%m-%dT%H:%M:%SZ'
    diagnose adb -s "$DEVICE_SERIAL" get-state
    diagnose adb -s "$DEVICE_SERIAL" shell getprop sys.boot_completed
    diagnose adb -s "$DEVICE_SERIAL" shell pm path android
    diagnose free -m
    diagnose df -h "$ROOT_DIR"
    diagnose adb -s "$DEVICE_SERIAL" shell cat /proc/meminfo
    diagnose adb -s "$DEVICE_SERIAL" shell df -h /data
    diagnose find "$ROOT_DIR/app/build/outputs/apk" -type f \
        -name '*pluginCompatibility*.apk' -printf '%s bytes %p\n'
}

wait_for_package_manager() {
    local deadline=$((SECONDS + 90))
    local consecutive=0 state boot package attempt=0
    while (( SECONDS < deadline )); do
        attempt=$((attempt + 1))
        if state=$(timeout --signal=TERM --kill-after=2s 5s adb -s "$DEVICE_SERIAL" get-state 2>/dev/null) \
            && [[ "$state" == device ]] \
            && boot=$(timeout --signal=TERM --kill-after=2s 5s adb -s "$DEVICE_SERIAL" shell getprop sys.boot_completed 2>/dev/null) \
            && [[ "${boot//$'\r'/}" == 1 ]] \
            && package=$(timeout --signal=TERM --kill-after=2s 5s adb -s "$DEVICE_SERIAL" shell pm path android 2>/dev/null) \
            && [[ "$package" == package:* ]]; then
            consecutive=$((consecutive + 1))
            if (( consecutive >= 2 )); then
                printf 'Emulator and package manager ready after %s checks.\n' "$attempt"
                return 0
            fi
        else
            consecutive=0
        fi
        printf 'Waiting for stable emulator/package-manager readiness (check %s).\n' "$attempt"
        sleep 3
    done
    printf 'Emulator/package manager did not become stable before APK installation.\n' >&2
    return 1
}

finish() {
    local test_exit=$?
    trap - EXIT
    set +e
    timeout --signal=TERM --kill-after=2s 15s \
        adb -s "$DEVICE_SERIAL" logcat -d -b all -v threadtime \
        > "$DIAGNOSTICS_DIR/logcat-final.txt" 2>&1
    kill "$LOGCAT_PID" 2>/dev/null
    wait "$LOGCAT_PID" 2>/dev/null
    exit "$test_exit"
}

# Keep logs already received if the emulator stops responding during installation.
timeout --signal=TERM --kill-after=2s 40m \
    adb -s "$DEVICE_SERIAL" logcat -b all -v threadtime \
    > "$DIAGNOSTICS_DIR/logcat-stream.txt" 2>&1 < /dev/null &
LOGCAT_PID=$!
trap finish EXIT
trap 'exit 130' INT
trap 'exit 143' TERM

collect_preinstall_diagnostics > "$DIAGNOSTICS_DIR/pre-install.txt" 2>&1 || true
cat "$DIAGNOSTICS_DIR/pre-install.txt" || true

# Require two successful probes rather than trusting a single boot-completed signal.
wait_for_package_manager

gradle_args=(connectedPluginCompatibilityAndroidTest \
    -PpluginCompatibilityTest=true -PreleaseAbi=x86_64 \
    -Pandroid.testInstrumentationRunnerArguments.class=org.schabi.newpipe.plugin.PluginPackageCompatibilityTest \
    -Pandroid.testInstrumentationRunnerArguments.requireNativePluginFixture=true \
    --stacktrace --max-workers=2 \
    '-Dorg.gradle.jvmargs=-Xmx4096M --add-opens jdk.compiler/com.sun.tools.javac.model=ALL-UNNAMED')

# On API 24 the ADB shell can time out during install-write even after boot.
# Retry only the pre-instrumentation transport failure, never a test result.
run_compatibility_tests() {
    local log="$DIAGNOSTICS_DIR/gradle-$1.txt"
    local -a statuses
    if ./gradlew "${gradle_args[@]}" 2>&1 | tee "$log"; then
        return 0
    else
        statuses=("${PIPESTATUS[@]}")
    fi
    if (( statuses[1] != 0 )); then return "${statuses[1]}"; fi
    # UTP prints "Starting 0 tests" and "Finished 0 tests" after a failed install.
    # A positive count or any instrumentation activity still rules out a retry.
    if [[ "$1" == first ]] \
        && grep -Fq 'com.android.ddmlib.ShellCommandUnresponsiveException' "$log" \
        && grep -Fq 'Failed to install-write all apks' "$log" \
        && ! grep -Eq '(Starting|Finished) [1-9][0-9]* tests?|[1-9][0-9]* tests? completed|AssertionError|INSTALL_FAILED_|Test failed|INSTRUMENTATION_FAILED|Process crashed|TestRunner.*started:' "$log" \
        && ! grep -Eq 'TestRunner.*started:' "$DIAGNOSTICS_DIR/logcat-stream.txt"; then
        printf 'ADB shell timed out during plugin APK installation. Rechecking readiness for one retry.\n'
        wait_for_package_manager || return "${statuses[0]}"
        run_compatibility_tests second
        return $?
    fi
    return "${statuses[0]}"
}

run_compatibility_tests first
