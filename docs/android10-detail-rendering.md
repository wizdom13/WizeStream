# Android 10 detail-panel rendering workaround

Issue #1032 reports disappearing video details on a Motorola One Macro running Android 10.
The reporter confirmed persistence on v1.35.0 after the original text-only software layers.
The supplied recording also shows action icons disappearing while the channel image and
content below the panel remain visible, so the symptom is not restricted to text glyphs.

The follow-up rasterizes `detailContentRootLayout` as one software layer on Android 10.
This groups the title, channel labels, and action controls in the same bounded panel.
The player container and scrolling pager remain outside that layer. A defensive check
rejects any root containing a SurfaceView or TextureView to avoid rasterizing video output.
Visibility, opacity, selection, accessibility, and event handling are not rewritten.
Other Android versions retain their existing rendering path.

Tests cover layer scope, repeated application, unchanged child state, video-surface guards,
and the API 28/30 exclusions. They cannot reproduce the Motorola GPU/compositor behavior.
The exact device-specific cause remains unconfirmed: this is a targeted compatibility
workaround and #1032 must remain open until the reporter verifies a build containing it.

## Opt-in rendering diagnostics

The reporter still observes the issue on 1.52.2. The original screenshots include a state
where content outside the detail panel is also absent. Another software-layer workaround
is not established by that evidence.

Debug builds on Android 10 provide **Debug settings → Capture Android 10 detail rendering**.
Start the capture, return to the affected details screen within two minutes, and reproduce
the issue. Sampling lasts at most 30 seconds / 60 samples and pauses with the view lifecycle.
View recreation can continue the same bounded capture; changing profiles stops it. Sampling
does not redraw, invalidate, or change the rendering properties of any view.

Return to **Debug settings → View rendering report** to review, explicitly copy, or clear
the report. It remains in memory only and is lost when the process exits. There are no
automatic screenshots, uploads, or logcat exports. The allowlisted view state contains
geometry, visibility, opacity, clipping, layer and hardware flags, text lengths and layout
metrics, up to eight ancestors, and player-surface presence/validity. Repeated states are
grouped. The export is capped at 128,000 characters, retaining recent frames and reporting
the count of omitted earlier frames if needed. Media text, channel names, URLs, descriptions,
profile identifiers, arbitrary view tags, and bitmap contents are not included.

Compare a fully stopped player with paused and active playback, and start with the System
font and a standard opaque theme. If the view state remains visible and in bounds while the
screen is blank, investigate drawing/composition with new affected-device evidence. If the
state itself changes, follow the binding or ancestor-layout path represented in the report.
The real-layout tests cover the diagnostic data and its lifecycle, not the Motorola GPU
failure. This feature is diagnostic support and must not be described as a flicker fix.

## Reporter capture analysis (December 2026)

The [reported capture](https://github.com/wizdom13/WizeStream/issues/1032#issuecomment-7194458892)
was collected on SDK 29, version 1.52.2, with System font and no theme pack, glass or skin.
The later repost contains the same five retained frame groups and sample counts; it is
not an independent reproduction. The report contains 54 samples, of which 53 are
represented by the retained groups (one earlier frame group was omitted).

| Observation | Retained samples |
| --- | --- |
| Title shown, attached, visible, alpha 1; 90 characters and one line with END ellipsis | 53/53 |
| Title bounds unchanged at 647 × 71, window position (21, 460), white text | 53/53 |
| Detail panel software layer (type 1), shown, alpha 1 | 53/53 |
| Video surface present and valid during later captured playback | 38/53 |

The channel/uploader labels become populated after loading and the detail panel height
changes from 382 to 309 px. The title geometry and text metrics do not change across
that transition. The video surface appears in the group beginning at 11,221 ms, in a
separate region immediately above the detail panel. Its observed bounds do not overlap
the title. This does not establish that surface composition is correct: the diagnostic
records view state, not the pixels actually displayed on the screen.

These data make clearing the title, changing its alpha or ordinary layout clipping
less likely explanations for the sampled states. They also show that the existing
software-layer workaround was active, not simply missing from the tested build.
Do not infer a GPU fault or disable hardware acceleration globally from this report:
the 500 ms sampling interval can miss transient changes, the omitted group is unknown,
and the report does not identify precisely when the reporter saw the blank title.

The next diagnostic build additionally records whether the title has a text layout,
its layout dimensions, current text-paint alpha and pending layout requests. These
are sampled numeric/boolean state, not actual draw events or text contents.

### Next controlled device comparison

On the affected Android 10 device, collect separate captures using the same video,
opaque theme and System font: before starting playback, during paused playback, and
during active playback. Record whether the title disappears in each condition and
approximately when relative to capture start. If possible, use an external recording
of the screen rather than relying solely on Android screen recording, which may
change compositor behavior. Keep the video and settings unchanged between conditions.
Do not share media text or device identifiers beyond what is needed for the report.

If the symptom consistently requires a valid player surface, investigate the player
surface / detail-panel composition boundary in a controlled debug-only experiment.
If it also occurs with the player stopped and its surface removed, investigate the
detail panel drawing path independently. Neither branch is a confirmed diagnosis yet.

## Android 10 instrumentation coverage

The CI matrix includes a targeted API 29 emulator job exercising the inflated detail layout,
software-layer scope across SurfaceView and TextureView replacement, and related detail/player
UI regressions. The emulator checks view behavior, not the affected Motorola GPU's actual
pixels; the issue remains dependent on affected-device evidence.
