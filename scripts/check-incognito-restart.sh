#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
set -euo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")/.."

# Use the two fresh debug APKs from connectedCheck. Never replace existing data.
package=org.wisso.newpipematerial.debug
[[ "$(adb shell getprop ro.kernel.qemu | tr -d '\r')" == 1 ]]
for name in "$package" "$package.test"; do
    if adb shell pm path "$name" | grep -q '^package:'; then
        echo "An empty test emulator is required" >&2
        exit 1
    fi
done
adb install -t app/build/outputs/apk/debug/*.apk
trap 'adb uninstall "$package" >/dev/null' EXIT
adb install -t app/build/outputs/apk/androidTest/debug/*.apk
trap 'adb uninstall "$package.test" >/dev/null; adb uninstall "$package" >/dev/null' EXIT
for phase in seed private verify; do
    adb shell am force-stop "$package"
    # Hosted actions can supply a socket for stderr. Write to the inherited
    # descriptor directly and check the complete output without reopening it.
    timeout 90s adb shell am instrument -w \
        -e class org.schabi.newpipe.local.history.IncognitoRestartTest \
        -e incognitoRestart "$phase" \
        "$package.test/androidx.test.runner.AndroidJUnitRunner" \
        | tr -d '\r' | awk '
            { print }
            $0 == "OK (1 test)" { passed = 1 }
            END { exit !passed }
        ' >&2
done
