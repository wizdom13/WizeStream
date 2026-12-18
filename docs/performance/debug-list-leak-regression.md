# Debug list leak regression

LeakCanary 2.14 is already bundled in debug builds. Automatic dumping now defaults on when the user has no existing preference. The Debug Settings switch still opts out immediately. Entering incognito retires automatic dumping for the lifetime of that process, including after returning to public mode.

Heap dumps may contain private data, credentials or media metadata and can cause stalls. Use a disposable debug profile and disable dumping for real user data or performance measurements. Do not publish or upload raw heap dumps. Existing stored preferences are preserved. The debug-only guard is not a guarantee that an in-flight dump can be recalled.

The normal debug Android test APK includes leakcanary-android-instrumentation at the existing version. RetiredInfoListLeakTest uses the real InfoListAdapter, repeatedly removes its RecyclerView without replacing the adapter, marks both objects as retired and invokes DetectLeaksAfterTestSuccess. The test fails if application leaks are detected. The initial CI scope is API 28 through 35 to avoid costly heap analysis on the Android 6 memory-limited runner and unqualified newer platform behavior. Other tests retain their usual execution; LeakCanary disables automatic background dumping during instrumentation.

Run the targeted regression with:

    ./gradlew :app:connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=org.schabi.newpipe.info_list.RetiredInfoListLeakTest

The source set and instrumentation dependency are excluded from the minified plugin-compatibility test configuration. Release app dependencies are unchanged.

A passing synthetic adapter regression does not establish that every screen or the original reported device is leak-free. Repeat Search and Home navigation on a disposable debug device and inspect the retention trace before closing #2377.

## Optional instrumentation audit

Run Instrumentation leak audit manually. Start with smoke, then use full for the entire debug suite on API 35. Normal CI is unchanged. The listener checks successful tests only and respects SkipLeakDetection. The dedicated retired adapter regression keeps its own blocking rule.

Compare per-test durations and repeat assertion findings on a disposable device before adding blocking checks. An analysis error requires investigation and does not establish a leak. Ordinary test failures still fail the run. The seven-day summary includes test names, result types and elapsed time only. Never attach raw heaps or device logs.
