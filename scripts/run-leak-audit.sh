#!/usr/bin/env bash
set -euo pipefail
args=(-Pandroid.testInstrumentationRunnerArguments.listener=org.schabi.newpipe.leaks.LeakReportListener)
if [[ ${AUDIT_SCOPE:-smoke} != full ]]; then
    args+=(-Pandroid.testInstrumentationRunnerArguments.class=org.schabi.newpipe.player.ui.PlayerActionVisibilityViewsTest,org.schabi.newpipe.local.subscription.SubscriptionNameScrollingTest)
fi
adb logcat -c
adb logcat -v raw -s WizeStreamAudit:I > leak-summary.txt &
logger_pid=$!
trap 'kill "$logger_pid" 2>/dev/null || true' EXIT
./gradlew :app:connectedDebugAndroidTest -DskipFormatKtlint "${args[@]}"
# Drain the stream through a marker, even when a long audit exceeds the logcat buffer.
marker="audit-finished-$$"
adb shell log -p i -t WizeStreamAudit "$marker"
for attempt in {1..50}; do
    if grep -Fxq "$marker" leak-summary.txt; then break; fi
    sleep 0.1
done
grep -Fxq "$marker" leak-summary.txt || { echo "Incomplete leak log" >&2; exit 1; }
if grep -qE ' (assertion|analysis_error):' leak-summary.txt; then
    echo "Leak assertion or analysis failure. See leak-summary.txt" >&2
    exit 1
fi
grep -qE ' passed ' leak-summary.txt || {
    echo "The leak listener reported no checks" >&2
    exit 1
}
