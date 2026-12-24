#!/usr/bin/env bash
# Each trusted runner has its own loopback, ADB server, home and read-only SDK.
# Share four lock files across all matrices, workflows and concurrent PRs.
set -euo pipefail
: "${WIZE_CI_SLOT:?Requires an isolated local runner}" "${RUNNER_TEMP:?}" "${ANDROID_HOME:?}"
: "${DEVICE_API:?}" "${DEVICE_TESTS:?}"
[[ "$RUNNER_NAME" == "$WIZE_CI_SLOT" && -w /dev/kvm ]]
case "$DEVICE_API" in
    23) arch=x86 ;;
    24|28|29|35|37.0) arch=x86_64 ;;
    *) echo "Unsupported local API level $DEVICE_API" >&2; exit 2 ;;
esac
ram=${DEVICE_RAM:-3072M}
[[ "$ram" =~ ^[0-9]+M$ ]]
package="system-images;android-$DEVICE_API;default;$arch"
[[ -s "$ANDROID_HOME/${package//;/\/}/system.img" ]]
export PATH="$ANDROID_HOME/cmdline-tools/22.0/bin:$ANDROID_HOME/platform-tools:$ANDROID_HOME/emulator:$PATH"

acquire_device() {
    local file
    for file in /opt/device-locks/device-{1..4}; do
        exec {lock}<"$file"
        if flock -n "$lock"; then
            echo "Using ${file##*/} on $RUNNER_NAME"
            return 0
        fi
        exec {lock}<&-
    done
    return 1
}

until acquire_device; do
    if (( SECONDS >= 2400 )); then
        echo 'Timed out waiting for an emulator slot' >&2
        exit 1
    fi
    sleep 3
done

# Keep the lock in this shell only. Gradle, adb and emulator processes may outlive a step.
(
    exec {lock}<&-
    temp=$(mktemp -d "$RUNNER_TEMP/wize-avd.XXXXXXXX")
    export ANDROID_AVD_HOME="$temp"
    emulator_pid=
    # ShellCheck does not track EXIT traps inside a subshell.
    # shellcheck disable=SC2317
    cleanup() {
        if [[ -n "$emulator_pid" ]]; then
            timeout 8 adb -s emulator-5554 emu kill >/dev/null 2>&1 || true
            kill "$emulator_pid" 2>/dev/null || true
            timeout 15 tail --pid="$emulator_pid" -f /dev/null || kill -KILL "$emulator_pid" 2>/dev/null || true
            wait "$emulator_pid" 2>/dev/null || true
            # Drop stale offline entries before this slot starts another job.
            timeout 8 adb kill-server >/dev/null 2>&1 || true
        fi
        rm -rf -- "$temp"
    }
    trap cleanup EXIT
    trap 'exit 130' INT
    trap 'exit 143' TERM
    adb start-server
    if adb devices | tail -n +2 | grep -q '[[:alnum:]]'; then
        echo 'This runner already has an Android device attached' >&2
        exit 1
    fi
    avdmanager create avd --name test --package "$package" --force <<<no
    grep -Fx "target=android-$DEVICE_API" "$temp/test.ini"
    emulator -avd test -port 5554 -no-window -no-audio -no-boot-anim -no-snapshot \
        -gpu swiftshader -camera-back none -camera-front none -no-metrics \
        -cores 2 -memory "${ram%M}" -accel on >"$temp/boot.log" 2>&1 &
    emulator_pid=$!
    deadline=$((SECONDS + 240))
    until [[ "$(timeout 5 adb -s emulator-5554 shell getprop sys.boot_completed 2>/dev/null | tr -d '\r' || true)" == 1 ]]; do
        if ! kill -0 "$emulator_pid" 2>/dev/null || (( SECONDS >= deadline )); then
            tail -80 "$temp/boot.log" >&2
            exit 1
        fi
        sleep 2
    done
    [[ "$(adb shell getprop ro.build.version.sdk | tr -d '\r')" == "${DEVICE_API%%.*}" ]]
    for setting in window_animation_scale transition_animation_scale animator_duration_scale; do
        adb shell settings put global "$setting" 0
    done
    # The workflow shares this literal script with its GitHub-hosted step via a YAML alias.
    bash -e -o pipefail -c "$DEVICE_TESTS"
)
