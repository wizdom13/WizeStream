# History navigation freeze investigation

Issue [#1897](https://github.com/wizdom13/WizeStream/issues/1897) reports an unresponsive
interface on WizeStream 1.57.0 when opening History quickly, usually during playback.
Audio continues. The report does not yet contain a main-thread stack, ANR report,
exact Samsung model, Android/One UI version, or the navigation entry used.

## Native reproduction coverage

`HistoryHomeNavigationTest` uses the real MainActivity, Home navigation controls,
History fragment, file-backed SQLite database with WAL, and bundled local MP4 through
the normal player entry point. It runs with and without active playback. Its phases
cover first History view creation, rapid visits through retained and destroyed pager
views, Activity pause/resume, and Activity recreation with History selected.

History begins outside the pager's retained neighbor. Test data has 5,000 streams by
default; it must produce a complete list while keeping offscreen rows recycled.
Playback must retain its queue, play intent, and error-free state through navigation.
After a video surface reattaches, the test allows bounded buffering before requiring
active playback and real position advancement; it never sends a recovery play command.
The fixture isolates and restores the background-on-app-switch preference so another
test's minimize setting cannot deliberately pause this playback scenario.
The test deliberately does not replace the History data source or player with mocks.

Run on a disposable emulator or test device with the usual project Android toolchain:

```sh
bash scripts/connected-tests-with-previews.sh \
  -Pandroid.testInstrumentationRunnerArguments.class=org.schabi.newpipe.local.history.HistoryHomeNavigationTest
```

To use the existing large-history workload size:

```sh
bash scripts/connected-tests-with-previews.sh \
  -Pandroid.testInstrumentationRunnerArguments.class=org.schabi.newpipe.local.history.HistoryHomeNavigationTest \
  -Pandroid.testInstrumentationRunnerArguments.historyNavigationStreams=67000
```

The fixture restores its database reference and changed preferences and removes its
database/video after the test. Instrumentation is not intended to run against a user's
only installation or replace a backup.

## Evidence captured

`HistoryNavigationBenchmark` logs the device/API, test phase, first/complete visible
row counts, layout latency, maximum main-thread heartbeat delay, and frame gap.
Playback checks also record changes in the queue, readiness, play intent, suppression,
and error state to distinguish surface reattachment from a pause or player failure.
A background watchdog samples the main-thread stack when a heartbeat has waited at
least one second, even when the UI cannot service an instrumentation callback.
Timeouts and assertion failures also capture all thread stacks.

The trace performs file writes on its worker, outside measured main-thread callbacks.
Trace files are written under the app's external `files/history-navigation` directory.
The native CI wrapper copies them to
`app/build/reports/androidTests/connected/history-navigation/`; CI retains the
`history-navigation-api…` artifact on success and failure. Device logcat remains in
the existing Android test reports on failure. The one-second stack threshold is a
diagnostic trigger, not proof of an Android ANR. Navigation fails if its measured
main-thread heartbeat delay reaches five seconds or an action cannot complete within
ten seconds.

## Remaining reproduction limits

- A fresh Activity in an instrumentation process is not a process-cold launch. The
  fixture database is opened while seeding. Record a separate app restart while
  collecting system tracing/logcat to investigate cold database or startup contention.
- Local MP4 playback removes extractor/network variability. Repeat with the reporter's
  service/video and player mode once known.
- These tests exercise the Home pager. Compare the drawer History entry separately,
  because it installs a fragment directly in the activity's content host.
- Emulator timing or a passing test does not establish what happened on the reporter's
  Samsung device. Use a stack/ANR or system trace captured while the interface is still
  frozen, before removing the app from Recents, to distinguish layout work, allocation
  pressure, locks, database waits, and player/navigation work.

Keep the issue open until that evidence identifies and verifies a correction. Ask the
reporter for the exact model and Android/One UI version, the History entry/rapid-tap
sequence, approximate history size/import/filter state, and playback service/mode.
The app version and playback association are already supplied. Do not ask the reporter
to delete history or clear app data to perform the initial diagnosis.


## Six-tab heap-exhaustion workload (#1410)

The recurring 1.60.0 report includes an allocation failure at a 256 MiB Java heap
limit, and earlier testing reported approximately 67,000 history entries and six
Home tabs. Reuse the isolated file-backed fixture to collect evidence from repeated
large History hydration and distant pager visits. The test uses six visible tabs
(Blank, Subscriptions, Bookmarks, What's New, For You, History); it does not claim
to reproduce the reporter's precise library, settings or all of their tabs.

Run this opt-in baseline workload on a disposable device or emulator:

```sh
bash scripts/connected-tests-with-previews.sh \
  -Pandroid.testInstrumentationRunnerArguments.class=org.schabi.newpipe.local.history.HistoryHomeNavigationTest#historySixTabLargeLibraryMemoryStress \
  -Pandroid.testInstrumentationRunnerArguments.historyNavigationStreams=67000 \
  -Pandroid.testInstrumentationRunnerArguments.historyMemoryStress=true
```

Repeat with `-Pandroid.testInstrumentationRunnerArguments.historyMemoryPlayback=true`
to keep deterministic local video playback active. Use the existing refresh-overlap
test with the 67,000-stream argument for the separate in-flight feed case. The
six-tab fixture has no seeded subscriptions and is not the other reporter's
300-channel scenario.

Trace checkpoints include Java heap used/committed/maximum bytes, native allocator
bytes, PSS KiB and runtime GC count before activity launch, after settled History
loads, after distant tab visits and after activity close. No forced GC or arbitrary
memory-pass threshold is used. Compare the same build type, device and workload;
heap growth alone does not prove a leak. Preserve the trace/logcat if the app
crashes before a final checkpoint. The test now checks the complete logical row count, bounded resident metadata windows
and recycled visible rows rather than requiring all History entries to remain in memory.

## Thirty- and sixty-minute active-playback soak

The short stress test is not a sustained memory acceptance test. The opt-in
`historySixTabActivePlaybackMemorySoak` uses the same isolated 67,000-entry database,
six-tab navigation pattern and repeating local video. After the initial History load,
it repeats navigation and playback checks for at least 30 or 60 minutes, targeting one
round every 30 seconds. It records per-round memory checkpoints, checks playback
again at the end, and records memory after the Activity closes. Slow navigation can
reduce the number of completed rounds; the actual timestamps remain in the trace.
The ordinary four-round test and its timeout are unchanged. The trace includes the
requested duration, actual active elapsed time and completed round count; a recorder
close alone does not establish that the workload passed.

Run only on a disposable, authorized test device (not the user's production profile).
Keep the device awake and connected throughout. From the matching checkout, install
the debug app and instrumentation APK, then run the test directly:

```sh
./gradlew :app:installDebug :app:installDebugAndroidTest -DskipFormatKtlint
adb shell pm list instrumentation
adb shell am instrument -w -r \\
  -e class 'org.schabi.newpipe.local.history.HistoryHomeNavigationTest#historySixTabActivePlaybackMemorySoak' \\
  -e historyNavigationStreams 67000 \\
  -e historyMemorySoak true \\
  -e historyMemorySoakMinutes 30 \\
  org.wisso.newpipematerial.debug.test/androidx.test.runner.AndroidJUnitRunner
```

Use the listed instrumentation component if it differs from the default debug
component. Do not use the 20-minute `connected-tests-with-previews.sh` CI wrapper
for this longer workload. Preserve the instrumentation result, the trace from
`/sdcard/Android/data/org.wisso.newpipematerial.debug/files/history-navigation/`,
and logcat on completion or failure. Use `historyMemorySoakMinutes 60` for the matched one-hour run. The soak has a
65-minute test timeout and
does not force GC or infer leak freedom from a passing run. It does not reproduce
network extraction, cross-service switching, or the reporter's exact device.
