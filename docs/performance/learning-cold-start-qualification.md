# Learning lesson cold-start qualification (#2380)

The dashboard launcher resolves the selected lesson's absolute queue index before
opening details. A fresh Media3 attachment must preserve that selection even
when there is no saved resume timestamp. During initial preparation of an
explicit Learning course, the logical queue owns the selection until the
synchronized item and the ready Media3 source agree. Transient window changes
must not substitute the first lesson or register its metadata as the selected
lesson. A matching logical queue alone is insufficient to reuse an engine that
has not reached the selected lesson.

Regression coverage includes local and cached remote course construction,
selection across remote continuation pages, the serialized player-intent
handoff, and a fresh Player instance with a real local-media timeline, with
and without explicit recovery. The latter checks actual window and media
identity and subsequently selects the next lesson. It recreates the player
inside instrumentation; it does not force-stop the instrumentation process.

## Physical acceptance

On a disposable profile, mark the reported remote playlist as Learning, play
a non-first lesson long enough to save progress, dismiss the player, force-stop
WizeStream in Android settings, and reopen it. Tap Last lesson watched and
verify the rendered video, detail title, selected queue item and resume
position agree. Repeat with a completed lesson, with autoplay off followed
by explicit Play, with a selected item beyond the first provider page, and
after a phone restart. Repeat with a local course and confirm that Next and
previous navigation still work. Check the original Android 11/13 devices
when available; do not clear history or modify the reporter's data.

A passing fixture or CI build is not proof of the reporter's exact failure
mechanism. Keep the report open pending qualification of the correction and
the process-cold scenario.
