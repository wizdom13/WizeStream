# Video screenshot qualification

The screenshot button copies the active flat video surface with PixelCopy after the renderer
reports a first frame. It is not a full-window screenshot. Secure windows, DRM metadata,
incognito sessions, stale media owners, detached surfaces, spherical output and popup/PiP
are rejected rather than falling back to a different readback mechanism.
The action is unavailable on Android 6 (API 23), where PixelCopy is not supported.

The preview is memory-only and created only for the explicit Preview action. Save and
Save and share use a windowless export owner; Save reports the result with the existing
toast, and Save and share opens the share sheet only after a successful save.
PNG/JPEG export uses a pending MediaStore image on Android 10+
or an explicit create-document result; sharing shares the saved image. Custom locations are
chosen per capture rather than retaining a storage grant. Displayed subtitle overlays are
drawn at copy completion; they are not frame-synchronized source subtitle extraction.

Physical qualification: use a disposable debug profile, verify portrait/fullscreen and
paused local/VOD/live frames; check subtitle positioning, landscape, 4K limits, rotation,
profile and privacy transitions, protected output refusal, canceled destination picking,
Android 7–9 document provider and Android 10+ gallery export. Verify that no preview is
written to cache or backup and that canceled or stale exports retire their new output.
No physical results are claimed by this change.
