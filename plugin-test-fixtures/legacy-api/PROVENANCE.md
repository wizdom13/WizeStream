# Pinned legacy item interfaces

These four Java files are copied verbatim from the public API of
[PipePipeExtractor commit e9818f8ef16d3720107c51f6ee157aecb1da2b70](https://github.com/InfinityLoop1308/PipePipeExtractor/tree/e9818f8ef16d3720107c51f6ee157aecb1da2b70/extractor/src/main/java/org/schabi/newpipe/extractor).
Their upstream license is GPL-3.0-or-later; copyright notices remain in the original files and the
full license is included in `LICENSE`.

| File relative to `src/main/java/org/schabi/newpipe/extractor` | SHA-256 |
| --- | --- |
| `InfoItemExtractor.java` | `7c609feb7b0bf373f0db9311c3774b52be5074a34b7c24a21b7ff09e54945644` |
| `channel/ChannelInfoItemExtractor.java` | `d0130dd6b919742d3936281693b2ab42d7de60fcfa8b3897e44d288605b34536` |
| `playlist/PlaylistInfoItemExtractor.java` | `e03f0a395810ffa45c3111dfd1574eb02c1e516947a338899c947de8fbd63615` |
| `stream/StreamInfoItemExtractor.java` | `1485791b4b0c6a2f85c7ab29d586ac4653e793ee495fbeab88cf54c84fe964c1` |

The standalone fixture build replaces the matching interface classes in a copy of the host SDK.
The resulting jar is compile-only for the generic legacy fixture; neither these interfaces nor
the other SDK classes are included in a fixture or an application artifact. This is a focused
frozen item ABI, not a copy of the upstream service implementations or a claim to freeze the
entire legacy extractor SDK.

This snapshot requires the old thumbnail-URL getter and lacks newer host item methods such as
image-list thumbnails, album URL, upcoming state, and content availability. The fixture inherits
its other legacy defaults and is DEX-compiled at API 24. Host collector tests therefore continue
to exercise adaptation of genuinely older interface implementations against the API-23 host.

Do not update the snapshot just because the host SDK adds a method. Changing these files changes
the older binary contract under test and requires an explicit compatibility-review decision.
