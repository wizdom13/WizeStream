# Local embedded chapters

Local playback and Description consume the same bounded chapter metadata. Existing ID3v2.3/v2.4 CHAP/CTOC and Nero MP4/M4A chpl tables remain supported.

Additional formats:
- Xiph-style CHAPTERnnn / CHAPTERnnnNAME comments in the first Vorbis or Opus logical Ogg stream and in FLAC Vorbis comments. Times are in hours, minutes and seconds with optional fractions; subsecond precision is retained to milliseconds.
- Native FLAC CUESHEET audio tracks using INDEX 01 offsets and the STREAMINFO sample rate. Lead-out and pregap index 00 are not chapters; unnamed tracks use localized fallback chapter labels. Explicit chapter comments take precedence over the cue sheet.

The existing 4 MiB read budget, 128 KiB single-metadata-payload/packet limit, bounded structures and chapter count, file slice checks and cancellation remain. Oversized Ogg comment packets (including large embedded artwork) are unsupported rather than decoded. Multiplexed/interleaved or chained streams are not scanned for alternative chapter packets. Missing, conflicting or damaged metadata fails softly. No network requests, audio decoding or file changes are required.

Matroska/WebM simple chapters use the default edition (or the first edition), nanosecond start times and visible, enabled local chapter markers. Nested simple chapters are flattened into the existing timestamp list, with the existing duration and title bounds. SeekHead may locate the Chapters element beyond media clusters; known-size elements can be skipped without reading media. An unindexed unknown-size cluster is not scanned. Ordered, hidden editions and linked/command chapters are not treated as ordinary local seek targets. The parser is covered by a complete generated MKV fixture independently checked by ffprobe and synthetic malformed/indexed cases.

QuickTime timed-text chapter tracks, external cue sheets and ordered or linked chapter playback still need separate implementation. Parser tests do not establish device decoder or player UI compatibility.

Format references: [Xiph chapter extension](https://wiki.xiph.org/Chapter_Extension), [RFC 9639 FLAC metadata](https://www.rfc-editor.org/rfc/rfc9639.html), [RFC 9559 Matroska](https://www.rfc-editor.org/rfc/rfc9559.html).

## Embedded Matroska subtitle metadata (#1977)

When Android's platform track extractor reports no subtitle tracks, local media
Details can now inspect the bounded Matroska/WebM Tracks element using the
existing positional-read and cancellation budgets. It records recognized text
and bitmap subtitle formats, explicit language (IETF preferred), default and
forced flags. Disabled tracks are ignored. No subtitle packets or codec-private
payloads are decoded, no permissions are expanded, and playback support is not
inferred from container metadata. Non-Matroska, missing, malformed, cancelled or
unsupported metadata leaves the existing behavior unchanged. The fallback runs
only on Details reads, not bulk library facet indexing. Partial platform track
lists and the reporter's exact files still require verification.
