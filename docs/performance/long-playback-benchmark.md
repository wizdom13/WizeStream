# Matched long-playback memory and thermal benchmark

Related: [#1971](https://github.com/wizdom13/WizeStream/issues/1971). This is an operator-driven physical-device procedure, not a CI test that runs for an hour.

Use the same phone, OS build, APK variant, copied test profile, video, codec, resolution (720p), player mode, screen brightness/refresh rate, network, battery range, charging state, ambient temperature and optional feature settings. Record any differences separately. Let the phone return to its baseline thermal state before each run. Do not delete user data or disable features just to improve a result. Use a disposable test profile and non-private media identifiers in the output label.

Run two workloads independently: a known local 720p video long enough for the entire test, and the same long public YouTube 720p video on both versions. Record the selected codec and whether the hardware decoder is actually used from the device's player/decoder diagnostics. The local case isolates network/extractor variability; repeat the online case to detect provider-related changes. Repeat each case at least three times, alternating version order when feasible. Start with 30 minutes; use 60 minutes for extended retention. Separately repeat player start/stop, playlist navigation and window changes.

```sh
python3 scripts/benchmark-playback-memory.py capture \
  --label v1.59.0 --expected-version-code 1059000 \
  --case-id local-avc-720p --workload local720p --mode fullscreen \
  --minutes 30 --output /tmp/wize-baseline

python3 scripts/benchmark-playback-memory.py capture \
  --label candidate --expected-version-code 1060000 \
  --case-id local-avc-720p --workload local720p --mode fullscreen \
  --minutes 30 --output /tmp/wize-candidate

python3 scripts/benchmark-playback-memory.py compare \
  /tmp/wize-baseline /tmp/wize-candidate
```

Use the actual candidate version code and commit label. For a debug APK, use the matching debug package on both runs. Use ANDROID_SERIAL or --serial to select a connected device; its serial is not written. The script prompts for 5 minutes of idle Home, playback, then 5 minutes after stopping and dismissing the player (not force-stopping the app). Stop early if the device is uncomfortably hot or Android warns about temperature. Interrupted runs remain incomplete; a disappeared or replaced PID is recorded and stops the run.

The script writes CSV numeric samples and JSON metadata (model, OS build fingerprint, version code, workload labels and capture state). It makes read-only ADB calls, never clears app data and does not save raw system dumps, media titles, URLs, device serials or other process names. Optional --cache takes aggregate directory size snapshots at each sample and at the start and end through run-as on debuggable builds only. On release builds record Settings → Apps → WizeStream → Storage cache size separately; inaccessible or unsupported measurements are unknown, not zero.

PSS, Java/native/graphics PSS, rolling dumpsys CPU percentage, battery temperature, thermal status and cumulative UI frame counts are distinct metrics. CPU is not a precise interval counter; cumulative janky frames must be differenced and compared to total frames, not treated as decoded-video frames. Measurements are sequential ADB samples, not simultaneous. Compare missing data and phase sample counts before interpreting the summaries; a larger sample count is not an improvement. Compare repeated median and peak PSS, growth during playback, post-stop recovery, CPU and thermal trends, and capture decoder evidence separately. PSS can remain high after objects become reclaimable; a leak needs retention evidence.

The comparison rejects mismatched recorded workloads and incomplete captures. No fixed memory or temperature pass threshold is assumed before collecting baselines. Keep raw device traces and heap dumps private and redact any media paths, identifiers or titles before sharing. This procedure has not yet produced physical-device results.

## Investigating #1858 and #2182

Use a five-minute playback phase for UI comparisons. Choose one interaction per
run with `--interaction steady`, `--interaction tabs` or `--interaction scroll`.
This labels the operator's actions and prevents unlike comparisons. It does
not drive the phone. During tabs runs switch between the same two tabs every
five seconds. During scroll runs repeat a similar scroll in the same list.
Compare idle, local720p, youtube720p and live720p captures separately, keeping
the player visible in the same mode. Repeat the steady workload with
`--minutes 480` on a monitored test device for the reported long session.

The interval frame count and janky percentage use differences between cumulative
UI counters. The percentage is blank on reset, inconsistent readings or zero
frames. Frame p95 and maximum are computed from new, unflagged completed rows
in the platform's rolling frame history across windows. The first reading per
phase sets a baseline. The history may cover only the most recent part of an
interval. Check timed_frames for coverage. These are UI rendering durations.
Use separate player counters for video drops.

With `--cache`, samples also include internal cache, code cache, the Coil image
subdirectory and the primary external ExoPlayer cache in KiB where readable.
Images are included in the internal total. Do not add these columns together.
Keep cache sampling identical between runs because the directory walks add
overhead. No cache is cleared. Compare timing spikes with thermal status,
memory and the debug process report's GC counters before drawing conclusions.
