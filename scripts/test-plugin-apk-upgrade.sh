#!/usr/bin/env bash
set -euo pipefail

# Only operate on a disposable, fresh emulator. Never clear or uninstall an
# existing application, and never install a release-signed application.
DEVICE_SERIAL="${ANDROID_SERIAL:-emulator-5554}"
HOST_PACKAGE=org.wisso.newpipematerial.debug
TEST_PACKAGE="$HOST_PACKAGE.test"
TEST_CLASS=org.schabi.newpipe.plugin.PluginApkUpgradeTest
APK_DIR="${1:?Usage: test-plugin-apk-upgrade.sh APK_DIRECTORY}"
LOG_DIR="$APK_DIR/results"
mkdir -p "$LOG_DIR"
adb_device() {
    adb -s "$DEVICE_SERIAL" "$@"
}

[[ "$DEVICE_SERIAL" == emulator-* ]]
[[ "$(adb_device shell getprop ro.kernel.qemu | tr -d '\r')" == 1 ]]
if adb_device shell pm path "$HOST_PACKAGE" | grep -q '^package:'; then
    echo "Refusing to replace an existing host on a non-fresh test device" >&2
    exit 1
fi
if adb_device shell pm path "$TEST_PACKAGE" | grep -q '^package:'; then
    echo "Refusing to replace an existing test package" >&2
    exit 1
fi

run_phase() {
    local stage="$1" phase="$2" version="$3"
    adb_device shell am force-stop "$HOST_PACKAGE"
    adb_device shell am instrument -w \
        -e class "$TEST_CLASS" \
        -e pluginUpgradePhase "$phase" \
        -e pluginUpgradeVersion "$version" \
        "$TEST_PACKAGE/androidx.test.runner.AndroidJUnitRunner" \
        | tr -d '\r' | tee "$LOG_DIR/$stage-$phase.txt"
    grep -Fx 'OK (1 test)' "$LOG_DIR/$stage-$phase.txt"
    ! grep -Eq 'FAILURES!!!|INSTRUMENTATION_FAILED|INSTRUMENTATION_ABORTED' "$LOG_DIR/$stage-$phase.txt"
}

install_stage() {
    local stage="$1"
    shift
    adb_device install "$@" -t "$APK_DIR/$stage/host.apk"
    adb_device install "$@" -t "$APK_DIR/$stage/test.apk"
}

install_stage baseline
run_phase baseline seed 1059000
# Ensure normal startup works even before the first update.
run_phase baseline verify 1059000
install_stage reported -r
run_phase reported verify 1060000
install_stage candidate -r
run_phase candidate verify "$(cat "$APK_DIR/candidate/version-code")"
