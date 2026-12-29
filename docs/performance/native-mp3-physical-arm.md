# Physical ARM native MP3 benchmark

Use a physical ARM test phone, with USB debugging enabled and exactly one authorized
device attached. Use a disposable debug installation (application ID ends in
`.debug`); do not replace the installed production app. Run from the same clean
commit after the end-to-end qualification change has supplied the backend timing log.
Use the pinned NDK and normal Android build toolchain.

```sh
bash scripts/benchmark-native-mp3-device.sh java /tmp/wizestream-mp3
bash scripts/benchmark-native-mp3-device.sh native /tmp/wizestream-mp3
```

The script performs a warm-up and three measured production conversions of the same
30-second stereo PCM WAV at 44.1 kHz and 192 kbps. It verifies output duration,
sample rate, channels, estimated bitrate, mission completion, and the completed
backend in every conversion log. After each timed conversion, Android decodes
the output and checks the frame count, signal level and fraction of energy at
220 Hz on the left and 330 Hz on the right. The result records those fractions
in trial order, including the warm-up. These synthetic checks detect silence
and channel swaps. Perceptual quality on music still requires separate testing.
The result includes device model, SDK, ABI,
commit and timings without a serial number or personal media. No log buffer is cleared.

Keep charging, battery range, background load and thermal conditions matched; cool
the phone between runs and repeat in reversed order. Record an operator confirmation
that the device is physical; the emulator checks are only conservative guards.
Compare medians and individual trials, and report any fallback, failure or mismatch
instead of treating that run as accepted.

The PCM fixture measures the actual postprocessor, but does not characterize long
compressed AAC/Opus sources, SAF providers or every ABI. Those workloads, installed
ARMv7/ARM64 compatibility, and real-device cancellation/recovery remain acceptance
requirements. This harness has not produced physical-device results. Do not enable
the native backend by default based on emulator timing or cross-compilation alone.

## Installable tester for #1709

Use the **Native MP3 installable test APK** Actions workflow instead of the ordinary
reproducibility artifact. It explicitly enables the native encoder, cross-builds both
ARM ABIs and verifies the debug-key-signed APK before uploading it with the exact
source and relinking materials. The package ends in `.mp3test`, separate from the
production and ordinary debug installations. No release signing keys are used.

Download the successful run's `wizestream-native-mp3-arm-test` archive, extract it,
verify `SHA256SUMS`, and install `WizeStream-MP3-Test.apk` on an ARM test device.
For repeat builds the runner's debug certificate may change: uninstall **only the
MP3 test package** before installing a differently signed tester (its test data will
be removed). Never uninstall the production package. Import no sensitive accounts
or production profiles into the disposable test installation.

Record file format, source duration, output bitrate, elapsed conversion time, device
and SDK, and the completed backend from the conversion log. A signed APK and a
packaged library do not prove native execution or speed: verify `backend=native`
for each conversion and report any fallback. The artifact is experimental, not a
production release; public distribution still requires the licensing acceptance
in native-mp3-licensing.md. Retain the corresponding source materials with the APK.

## Track-length comparison for #1709

The optional last argument selects 30 seconds (the default) or 292 seconds
(4 min 52 s). Repeat the baseline procedure above with the longer workload.

```sh
bash scripts/benchmark-native-mp3-device.sh java /tmp/wizestream-mp3 292
bash scripts/benchmark-native-mp3-device.sh native /tmp/wizestream-mp3 292
```

The input is written in one-second blocks outside the timed interval. Each
conversion in result.json includes warm-up status, elapsed time, actual
backend, fallback and Android thermal status immediately before and after
conversion (null before API 29). Battery temperature files are separate.
The transcode total includes codec/input, encoding, temporary output and
encoder finalization. Do not add the total to those individual durations.
Replacement is measured separately. When a retry occurs, the combined
timings include failed work. Keep that result for diagnosis and exclude
it from comparisons. Missing or ambiguous logs fail the run.

Compare only matched runs of the same length. Report the three measured
times, their median and range, and which stages varied. This controlled
PCM workload does not reproduce the reporter's source codec or storage.
