# Local embedded chapters

Local playback and Description consume the same bounded chapter metadata. Existing ID3v2.3/v2.4 CHAP/CTOC and Nero MP4/M4A chpl tables remain supported.

Additional formats:
- Xiph-style CHAPTERnnn / CHAPTERnnnNAME comments in the first Vorbis or Opus logical Ogg stream and in FLAC Vorbis comments. Times are in hours, minutes and seconds with optional fractions; subsecond precision is retained to milliseconds.
- Native FLAC CUESHEET audio tracks using INDEX 01 offsets and the STREAMINFO sample rate. Lead-out and pregap index 00 are not chapters; unnamed tracks use localized fallback chapter labels. Explicit chapter comments take precedence over the cue sheet.

The existing 4 MiB read budget, 128 KiB single-metadata-payload/packet limit, bounded structures and chapter count, file slice checks and cancellation remain. Oversized Ogg comment packets (including large embedded artwork) are unsupported rather than decoded. Multiplexed/interleaved or chained streams are not scanned for alternative chapter packets. Missing, conflicting or damaged metadata fails softly. No network requests, audio decoding or file changes are required.

QuickTime timed-text chapter tracks, Matroska/WebM chapters, external cue sheets and hierarchical/ordered chapter timelines still need separate implementation and real media fixtures. Synthetic tests do not establish device decoder or player UI compatibility.

Format references: [Xiph chapter extension](https://wiki.xiph.org/Chapter_Extension), [RFC 9639 FLAC metadata](https://www.rfc-editor.org/rfc/rfc9639.html).
