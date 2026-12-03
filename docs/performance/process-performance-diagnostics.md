# Long-duration process performance capture

Related reports: [#1971](https://github.com/wizdom13/WizeStream/issues/1971), [#1904](https://github.com/wizdom13/WizeStream/issues/1904), [#1410](https://github.com/wizdom13/WizeStream/issues/1410), [#1795](https://github.com/wizdom13/WizeStream/issues/1795).

In a debug build, open **Settings → Debug → Record memory and performance** and choose 30 or 60 minutes. Use the app normally. Stop manually if needed, then open **Memory and performance report** and copy or clear it. A new capture replaces the previous completed capture; an active capture cannot be replaced accidentally.

One worker samples used/committed/maximum Java heap, native allocator bytes, process PSS (KiB), cumulative process CPU time since start, Linux thread count, battery temperature (tenths of a degree Celsius) and Android thermal status (API 29+), approximately every 30 seconds. Native allocator bytes are not total native memory; battery temperature is not decoder temperature; cumulative process CPU can exceed wall time on multiple cores. Unsupported measurements are null.

A coalesced main-thread snapshot records numeric state, buffered duration, dimensions and decoder counters of the current WizeStream playback engine, including audio and popup modes. A weak reference does not retain an old engine. The timestamp and engine epoch distinguish old snapshots and counter resets; a pending main-thread request is reported separately. The browser-only session engine and other processes are not tracked.

The capture is process-wide, including normal profile changes, but never records media titles, URLs, profile identifiers, paths, comments, thread names, stacks or headers. Device model and app version are included. Reports contain at most 121 samples, stay in memory and disappear if the process dies. Nothing is uploaded. Sampling stops on Stop/Clear, elapsed duration or sampling failure. There is no new service or wake lock; a sleeping device may delay sampling.

PSS growth alone does not establish a leak. Compare idle, steady playback, transitions and post-stop samples. Use matched release builds and external ADB measurements to quantify debug/profiler overhead. Use heap dominators and native allocation profiling for retention, and Perfetto or decoder traces for CPU attribution. Disk-cache size, individual worker ownership, hardware acceleration and physical-device behavior require separate measurements. No reporter fix is claimed.
