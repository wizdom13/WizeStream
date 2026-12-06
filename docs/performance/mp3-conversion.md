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
