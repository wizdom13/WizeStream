# Continuous on-device translation foundation

Continuous translation is a best-effort display enhancement, not a playback
dependency. Every surface must display its original text immediately and only
apply a translated result while its source and time window are still current.

The reusable main-thread-owned session admits at most one logical active
request, 16 pending unique inputs and 128 in-memory cached entries. It limits
inputs to 1024 UTF-16 code units and outputs to 2048. It coalesces repeated
texts, prefers recent pending work, ignores expired results and uses a
two-second request timeout. When a new uncached text arrives, an already expired active
request is retired immediately rather than blocking the new text. Repeated pending
inputs retain their longest useful deadline. Reset and close release the owned pending requests
and cache. The target locale is part of cache ownership. Platform requests use
the existing Android on-device-only backend; no network translator is added.

These are per-session logical limits, not measured heap or latency results.
Canceling a request releases its UI references but cannot guarantee the
platform has stopped all underlying work. Rendering must use cache-only
lookup; integrations must not call the backend on every frame, enqueue hidden
chat messages, or replace stored source captions. Reset on source, profile,
seek-generation and preference changes, and close on owner destruction.

The JVM fixture exercises a 10,000-message burst, duplicate work, bounded
cache eviction, expired results, timeout, target change and lifecycle cleanup.
Before enabling a surface by default, measure heap, frame gaps and translation
latency on real supported devices using identical playback and input workloads.
No automatic surface is enabled by this foundation alone.


## Native measurement workload

Run on a disposable device or emulator using the repository Android toolchain:

```sh
bash scripts/connected-tests-with-previews.sh \
  -Pandroid.testInstrumentationRunnerArguments.class=org.schabi.newpipe.util.RealtimeTranslationPerformanceTest
adb logcat -d -s RealtimeTranslationPerf:I
```

The Android CI progress stream includes the `RealtimeTranslationPerf` tag so
successful synthetic measurements and unavailable-model skips remain visible
in job logs without requiring a failed-test report. Only aggregate fixture
measurements are logged; this does not establish real-device playback speed.

The synthetic backend uses 20 main-thread batches of 500 offered texts and
settles bounded queues between bursts. It exercises cache turnover and
repeated retirement while reporting total wall time, maximum main-thread
batch duration, Java heap used bytes and process PSS (initial, sampled peak,
and final). It asserts resource ownership and queue/cache limits, not a
device-dependent speed or heap threshold. The fake backend retains only
one active callback. No forced GC is performed.

On API 31+, a second test checks the existing on-device backend for an
available fixture language pair and attempts three short translations.
It reports successful latency observations and the number of deadline
fallbacks, never the input or translated text. Missing capabilities are
skipped; a capability that fails to translate is reported as a fallback.
No network translation or model installation is requested.

Compare the same device, app locale, build type and workload. A native
synthetic test is not proof of smooth player rendering. Separately compare
danmaku, live chat and caption playback with translation off/on using the
same media, density of text, playback speed and display refresh rate.
Record frame gaps, seek correctness, late-cue fallback and heap/PSS during
a long session and after leaving playback. Actual timing depends on the
installed Android model and the device. No measurements are claimed until
the tests are run and the logs are collected.

## Emulator qualification evidence (2026-12-15)

The instrumentation fixture introduced by #2024 ran in the successful CI
workflow for #2523 (head `672f385a8fbf70d96c1c07838e8eb70d7e44a211`).
The fixture's blob `05a47ab34a7a9ad8c26694f0246a670522c40f16` also
matches the version in integrated commit
`d6bc80bb3595f120ac4a8231b72ad09fdbe2637e`.
An additional successful #2521 run used the same fixture.

All four observations below offered 10,000 synthetic inputs and completed
344 backend requests. Heap and PSS values are initial / sampled peak /
final, as logged by the test.

| CI job | Android API | Elapsed (ms) | Max main batch (ms) | Java heap (bytes) | Process PSS (KiB) |
| --- | ---: | ---: | ---: | --- | --- |
| [#2523 API 23 shard 1](https://github.com/wizdom13/WizeStream/actions/runs/49525412972/job/152524207634) | 23 | 281 | 4.39479 | 145427264 / 147651616 / 147651616 | 389691 / 389691 / 386151 |
| [#2523 API 35](https://github.com/wizdom13/WizeStream/actions/runs/49525412972/job/152524207636) | 35 | 119 | 2.466358 | 76711856 / 78612400 / 78612400 | 697286 / 699178 / 699178 |
| [#2523 API 37](https://github.com/wizdom13/WizeStream/actions/runs/49525412972/job/152524207672) | 37 | 203 | 6.531659 | 46682096 / 48582640 / 48582640 | 543881 / 545761 / 545761 |
| [#2521 API 35](https://github.com/wizdom13/WizeStream/actions/runs/49524503666/job/152511123619) | 35 | 259 | 12.624525 | 100007936 / 101056512 / 72322928 | 750484 / 751500 / 691912 |

These are emulator instrumentation observations with a synthetic backend,
not isolated heap measurements of the translation session, sustained
playback benchmarks or device-independent performance guarantees. The
API 35 and API 37 logs above report that no compatible on-device model
was available, so the real-backend latency test was skipped. Real model
latency, frame pacing during translated playback and long-session memory
behavior on physical devices remain unqualified. The original #2024
pre-merge workflow conclusion is not changed by this later evidence.
