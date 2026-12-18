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
grep -qE ' (passed|assertion:|analysis_error:)' leak-summary.txt || {
    echo "The leak listener reported no checks" >&2
    exit 1
}
