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

The aggregate timing includes extractor and decoder work, encoding and writes to
the temporary file. It does not isolate LAME CPU time, and excludes later
artwork finalization. No content URI, filename or title is logged. These changes
remove repeated I/O work; an end-to-end speedup has not been measured.
