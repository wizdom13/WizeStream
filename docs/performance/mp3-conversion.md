# MP3 conversion performance

MP3 conversion keeps the selected bitrate, PCM decoder, LAME quality and metadata
unchanged. The source file is not replaced until conversion completes.

The conversion reads the source size once before transcoding, instead of querying
storage for every decoded PCM buffer. This is particularly relevant for SAF
destinations: `DocumentFile.length()` can query its content provider. Encoded
output is buffered in the temporary file. The final copy still uses the existing
cancellation and replacement path.

## Measure before further tuning

On the same device, use the same downloaded audio source, output bitrate and
destination (repeat separately for app-accessible filesystem and SAF storage).
Compare at least three successful conversions per build without concurrent
downloads. Keep the original test input intact between runs. Compare logcat
`Mp3FromAudio` timing entries for transcoding and replacement, as well as the
overall duration. Verify the output plays to completion with the expected
duration, bitrate, metadata and artwork. Test cancellation before replacement.

The successful conversion log also separates `codecAndInput` (extractor reads,
codec queueing and dequeue waits), `encode` (PCM preparation and Java LAME,
excluding measured output writes), `tempOutput` (buffered destination writes,
flush and close, including metadata), and `encoderFinish` (encoder finalization
excluding output writes). These are wall-clock intervals, not CPU utilization
or independent measurements of asynchronous decoder execution. Setup, buffer
release, cleanup and other unclassified time remain in the aggregate transcode
duration, and later artwork finalization is excluded. No content URI, filename
or title is logged. Compare the stage measurements before selecting a native
backend or changing the pipeline; an end-to-end speedup has not been measured.

## Opt-in host encoder comparison (#1709)

The JVM benchmark compares the production `JavaLamePcmEncoder` with FFmpeg's
native `libmp3lame` using the same deterministic signed 16-bit, 44.1 kHz stereo
PCM at 192 kbps and requested encoder quality 7. Both outputs are checked by
`ffprobe` for codec, rate, channels, duration and bitrate. Each backend is warmed
once and then measured three times in alternating order. Timings include reading
PCM and writing output; native timing also includes FFmpeg process startup.
This is not a perceptual quality-equivalence test.

Run on a development host with the project toolchain and FFmpeg/ffprobe:

```sh
WIZESTREAM_MP3_BENCHMARK=1 ./gradlew :app:testDebugUnitTest \
  --tests us.shandian.giga.postprocessing.Mp3EncoderBenchmarkTest
```

The default fixture is 180 seconds; set `WIZESTREAM_MP3_BENCHMARK_SECONDS` to
5–180 seconds for shorter runs. The dedicated CI workflow uses 30 seconds and
publishes the observed times. Ordinary JVM tests skip the benchmark. No native
library is added to the APK and no production encoder is changed.

Host measurements isolate encoding from Android MediaCodec, storage providers,
metadata/artwork handling and final replacement. They cannot establish a
speedup on the reporter's phone. A native Android backend is a separate decision
requiring matched-device measurements, binary-size/ABI and license review,
metadata and cancellation/rollback verification. Do not infer a numerical
improvement until the benchmark has actually run.

## Android native LAME probe (experimental)

Build the pinned LAME 3.100 source with the repository's NDK on a Linux host:

```sh
scripts/build-native-mp3-probe.sh x86_64
./gradlew :app:connectedDebugAndroidTest \\
  -Pandroid.testInstrumentationRunnerArguments.class=us.shandian.giga.postprocessing.NativeMp3AndroidBenchmarkTest \\
  -Pandroid.testInstrumentationRunnerArguments.nativeMp3Benchmark=true
```

For an ARM device, select `arm64-v8a` or `armeabi-v7a` instead. The script
verifies the official source archive's SHA-256 before extracting it and uses
only its encoder library, not its command-line frontend or decoder. The
wrapper and generated JNI library are used only in the instrumentation APK.
Ordinary tests skip this experiment unless explicitly enabled. Default debug
and release application APKs retain the existing Java encoder.

The Android test compares warm Java and JNI runs on the same deterministic
PCM at identical bitrate, sample rate, channel count and requested quality;
it validates each output's MP3 MIME, sample rate, channels, estimated bitrate
and duration with Android's extractor. It does not establish perceptual quality
or end-to-end conversion speed. The workflow publishes observed timings, without
a speed assertion. A physical-device run, codec/metadata/cancellation coverage,
ABI/size review and distribution/license review are still required before any
production integration.

Source provenance: https://sourceforge.net/projects/lame/files/lame/3.100/lame-3.100.tar.gz/download
(LAME 3.100, LGPL-2.0-or-later). The pinned archive and license can be obtained
from that release; https://download.videolan.org/pub/contrib/lame/ mirrors the
same archive. No prebuilt native binaries are committed.

## Opt-in application encoder candidate

This draft connects the tested native LAME bridge to the normal MP3 conversion
pipeline, but **normal releases remain Java-only**. Build the candidate library
for each ABI required by the target APK, then opt in explicitly:

```sh
bash scripts/build-native-mp3-probe.sh x86_64 candidate
./gradlew :app:assembleDebug -PnativeMp3Candidate=true
```

The native library is loaded only for the opted-in APK. If the library is missing
or initialization fails, Java LAME is used before PCM is written. A native
encoding failure after output begins discards the temporary result and restarts
from the unchanged download; cancellation and storage errors are not treated as
encoder fallback conditions. Existing metadata and final replacement paths are
retained. Native LAME's license and pinned source reference are included in the
candidate assets. Do not distribute the candidate as a production release before
completing corresponding-source/relinking obligations, license review, release
reproducibility, installed ABI tests, end-to-end conversion and cancellation tests,
and physical ARM device performance measurements.

### Candidate-specific automated qualification

The `Native MP3 application candidate` workflow builds the actual application JNI
library for ARM64, ARMv7 and x86-64, checks its exports and ELF alignment, and
runs the mono/stereo candidate test on an API 35 emulator with
`-PnativeMp3Candidate=true`. The required-test flag fails instead of skipping
if the application backend was not enabled; the test also requires the native
encoder and its packaged source/license assets. The workflow checks the debug
APK for the expected candidate library and absence of the instrumentation probe.
These are candidate checks only, not evidence of physical ARM-device results,
end-to-end cancellation/metadata verification, release reproducibility with
native code, or completed distribution-license review.
