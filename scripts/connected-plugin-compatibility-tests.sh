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

./gradlew connectedPluginCompatibilityAndroidTest \
    -PpluginCompatibilityTest=true -PreleaseAbi=x86_64 \
    -Pandroid.testInstrumentationRunnerArguments.class=org.schabi.newpipe.plugin.PluginPackageCompatibilityTest \
    -Pandroid.testInstrumentationRunnerArguments.requireNativePluginFixture=true \
    --stacktrace --max-workers=2 \
    '-Dorg.gradle.jvmargs=-Xmx4096M --add-opens jdk.compiler/com.sun.tools.javac.model=ALL-UNNAMED'
