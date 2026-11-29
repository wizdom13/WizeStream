# Voice-over translation

Issue: [#1790](https://github.com/wizdom13/WizeStream/issues/1790).

## First version

Translation is an experimental, explicit action in the main/popup player's audio menu and the background queue's audio menu. The action is available even when there are no separate native audio tracks or only one. Opening either menu does not make a translation request.

The caller accepts standard on-demand YouTube videos only: extractor privacy must be `PUBLIC`, the video must not require membership, the ID must be canonical, and duration must be known and between one second and four hours. Live/dynamic timelines, other services, unlisted/private videos, local files, and live/post-live stream types are excluded. Unknown source language defaults to automatic detection and can be overridden manually. The initial classic-voice targets are Russian, English, and Kazakh; server availability can still vary by video and language pair.

The Material dialog displays the canonical video URL, source/target languages, and the Yandex disclosure before the user selects Translate. The provider receives only a reconstructed canonical URL, duration, language choices, and protocol/session fields. It never receives source media URLs, YouTube cookies, account tokens, titles, or original audio. Account-required and audio-upload-required responses are terminal outcomes with explanatory UI. The translation is not exported to downloads or casting.

## Ownership and cancellation

`Player` owns `VoiceOverController`, independently of its main, popup, and background UIs. `VoiceOverRequestCoordinator` binds an attempt to the current profile, the actual queue-item object, and a request generation. Identity comparison deliberately distinguishes equal/repeated video URLs. Queue events cancel work as soon as the logical selection changes, including while the next source is still loading. Completion checks the current queue/source/profile again before starting audio. Progress and completions from canceled or replaced attempts are ignored.

Closing the progress dialog leaves the request running; its Cancel/Stop button cancels it. The audio menu can reopen progress or retry a terminal result. Moving between player UIs retains the service-owned session. Engine recovery detaches the companion before releasing the old engine and reattaches it to the replacement. A full playback teardown cancels requests and releases the companion. There is no automatic translation, adjacent-item prefetch, persistent audio URL, or cross-video cache.

## Playback

The existing ExoPlayer remains the master for video, captions, queue position, pause, speed, and pitch. A second audio-only ExoPlayer plays the completed translation with no competing audio focus. Media3 1.11.1's experimental CompositionPlayer was evaluated, but its available commands and renderer path do not preserve the existing runtime speed/pitch, native captions, and queue/track integration as a direct replacement.

The companion mirrors discontinuities, seeks, repeat, speed, and pitch. Drift checks run every 250 ms, allow 150 ms of ordinary drift, and rate-limit ordinary corrective seeks to once per second. Explicit discontinuities bypass that cooldown. The voice stays muted until aligned. Buffering, decoding failure, stop, and teardown restore original audio using the current composed mute/focus/sleep-fade/user-volume gain, rather than a saved volume value. The initial mix uses 15% original and 85% voice gain. Silence skipping and audio tunneling are temporarily disabled while the companion is active, and current user preferences are reapplied when it stops.

The translated voice has a separate audio session. Equalizer, VolumeBoost, and the primary visualizer/dynamics processing remain attached to the original player's audio session. Shared mute, focus, independent volume, sleep fade, and equalizer headroom apply to both outputs.

## Provider and attribution

The native Kotlin provider adapts the signed protobuf protocol from [FOSWLY/vot.js at 990c9c1f632558a471f534cba3a633ee54ff9647](https://github.com/FOSWLY/vot.js/tree/990c9c1f632558a471f534cba3a633ee54ff9647), version 3.2.5. Audio-origin behavior was checked against [voice-over-translation at b2210b7cad3f536447b3bea8ea6cc0cd9aa0ac5b](https://github.com/ilyhalight/voice-over-translation/tree/b2210b7cad3f536447b3bea8ea6cc0cd9aa0ac5b). The MIT notice is retained in the adapted source and packaged in About → Licenses.

Each request has a bounded ten-minute deadline and bounded session renewal/polling. Partial content is never played; only a finished response with the validated HTTPS audio origin can start playback. Responses, redirects, credentials, and body sizes are constrained. The HTTP clients are isolated from browsing/extractor clients while respecting the installed application proxy and legacy TLS configuration. This is an unofficial provider protocol and can require maintenance when the service changes.

## Validation

Provider tests use independently encoded protobuf/signature fixtures and terminating fake HTTP calls. They exercise waiting/partial/finished responses, uploads/login requirements, errors, session expiry, deadlines, response validation, and cancellation without contacting Yandex.

Coordinator and playback tests cover explicit start, duplicate queue occurrences, profile changes, stale progress/results, pause/buffering/seek/speed/repeat, gain restoration, and engine replacement. UI tests exercise actual menu actions and dialogs rather than reading production source.

`VoiceOverPlaybackDeviceTest` plays an existing local video/caption fixture, a generated original tone, and a generated MP3 voice tone through real Media3 engines. Its synthetic HTTPS URL is resolved exclusively to a local file. It verifies advancing audio outputs, caption delivery, playback synchronization, mute, repeat, and engine replacement. It is included in the focused API 28/37 CI selections as well as the full device suites.

No live Yandex request or original-audio upload is needed for the automated tests. Offline protocol and playback validation cannot guarantee that the external service will accept every otherwise eligible public video.
