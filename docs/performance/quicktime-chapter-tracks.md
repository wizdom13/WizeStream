# QuickTime chapter tracks

The embedded-chapter reader first uses a valid Nero chapter list when present. If no Nero
markers are available, seekable MP4/M4A/MOV files may supply a conventional QuickTime
chapter track referenced by an audio or video track's `tref/chap` entry. Ordinary subtitle
tracks without that reference are never interpreted as chapters.

The fallback supports self-contained `text` and `tx3g` entries with `stts`, `stsc`, `stsz`
and `stco` or `co64` sample tables. Each chapter sample must be wholly within an `mdat`
payload; only its two-byte title length and title bytes are read. UTF-8 and BOM-marked
UTF-16 titles use the same title normalization as other embedded formats. A simple rate-one
edit (with an optional initial empty edit) is supported. External data references, fragmented
media, nonzero composition offsets, multiple sample descriptions and complex edit lists are
not interpreted. Existing 4 MiB metadata-read, 128 KiB payload, 4096 structure and 512 chapter
limits, cancellation and duration filtering still apply. Unknown-length providers retain
existing Nero support, but cannot use this positional sample-table fallback.

Fixture: `app/src/test/resources/local-chapters/quicktime.m4a.base64` contains a complete
four-second generated AAC silence file, with no Nero `chpl` atom. Generated using FFmpeg
7.1.5 with three chapters (0 ms Introduction; 1500 ms Résumé – فصل; 3500 ms Closing):

```sh
ffmpeg -f lavfi -i anullsrc=r=8000:cl=mono -f ffmetadata -i chapters.ffmetadata \
  -map 0:a -map_chapters 1 -t 4 -c:a aac -b:a 8k -movflags disable_chpl quicktime.m4a
ffprobe -v error -show_chapters -of compact quicktime.m4a
```

Decoded file SHA-256: `4462b40d65e16d49d2cbe39e606abbb63172bed9c0e583d725a0bcbca7bef5b3`.
FFprobe independently reported the three expected markers. The JVM tests also modify
track references, offsets, data-reference flags, sample counts and titles to verify that
malformed tables fail softly. Android decoder/UI verification is separate.
