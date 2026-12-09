# Notification playback and seeking

WizeStream publishes playback through a Media3 media session. Android can use that
session to show elapsed time, duration and a seekbar in its media controls. The app
keeps the configured notification actions; seeking does not consume an action slot.
The exact controls shown in a collapsed notification, expanded notification, Quick
Settings or lock screen depend on Android and the device's System UI.

This guide covers the standard seekbar part of
[#1945](https://github.com/wizdom13/WizeStream/issues/1945). An interactive notification
heatmap is not implemented or promised by this change.

## Playback data sent to Android

[Android's media-controls documentation](https://developer.android.com/media/implement/surfaces/mobile)
describes the platform duration metadata, playback position and seek action used by
the system seekbar. Media3 updates the session from its player automatically, as
described in the [MediaSession guide](https://developer.android.com/media/media3/session/control-playback).

WizeStream's path is:

1. [PlayerService](../app/src/main/java/org/schabi/newpipe/player/PlayerService.java)
   registers its `MediaLibrarySession`, including for locally bound playback.
2. [MediaSessionPlayerUi](../app/src/main/java/org/schabi/newpipe/player/mediasession/MediaSessionPlayerUi.java)
   connects that session to the active engine through the transport and metadata wrappers.
3. [MetadataSessionPlayer](../app/src/main/java/org/schabi/newpipe/player/mediasession/MetadataSessionPlayer.kt)
   publishes resolved titles and artwork while retaining the engine's timeline,
   current item, position, duration and available commands.
4. [ManualSeekSessionPlayer](../app/src/main/java/org/schabi/newpipe/player/mediasession/ManualSeekSessionPlayer.kt)
   cancels pending live-history restoration before a controller's manual seek reaches
   the transport. A request to seek to zero is a valid manual seek.
5. [NotificationUtil](../app/src/main/java/org/schabi/newpipe/player/notification/NotificationUtil.java)
   attaches the session to the standard media notification.

| Playback state | Session contract |
| --- | --- |
| Prepared local audio or online on-demand media | Publish the engine's current position and known duration, with seeking when the engine permits it. |
| A different queue item | Publish that item's timeline and position; do not retain the previous item's duration or progress. |
| Repeat off, one or all | Preserve the selected repeat mode and the current item's seeking contract. |
| Live media without seeking | Do not grant an effective seek command or invent a finite archive duration. |
| Live media with a seekable DVR window | Expose the available window and its seeking capability. This does not promise access outside that window. |
| Duration or source information still loading | A duration or seekbar may be unavailable until the engine supplies the necessary information. |

### A controller permission fix

On Android 13 and later, WizeStream explicitly authorizes the media-notification
controller while publishing its configured custom actions. Previously that update
copied the player's **currently available** commands into the controller's
permissions. If the source was not yet seekable, the permission snapshot omitted
seeking. A later timeline update could make the engine seekable without causing a
playback-state or metadata update that refreshed those permissions.

The controller now receives Media3's default player permissions. Media3 still
intersects those permissions with the player's current capabilities. Seeking can
therefore become available when the timeline supports it, and becomes unavailable
again when the player no longer permits it. The fix does not make non-seekable live
streams seekable or force every device interface to draw a seekbar.

The regression uses the actual session UI, metadata wrapper, `MediaLibrarySession`
and connected media-notification controller. It changes a ready live timeline from
non-seekable to seekable and back, without a playback-state transition.

## Configured actions and Android versions

| Android version | WizeStream's action path |
| --- | --- |
| API 26–32 | `NotificationUtil` supplies the configured notification buttons and compact slots. The session remains attached for media controls. Older supported versions use the same action path. |
| API 33 and later | System UI derives transport controls from player state. WizeStream publishes its configured fourth and fifth actions as session button preferences and authorizes their custom commands. |

The seekbar permission fix changes neither the selected actions nor their ordering.
Android's [media-controls guide](https://developer.android.com/media/implement/surfaces/mobile)
documents the API 33 action model. A session with correct playback data is a
prerequisite for standard controls, not a guarantee of identical rendering across
OS releases, OEMs or notification surfaces.

## Indexed scrubbing

A session controller may supply both a queue index and a position. An explicit
position of zero is not the default-position sentinel. For a synchronized current
item, the request goes through the player's existing seek policy without first
reselecting the item. For a different item, the requested position is attached to
that queue occurrence for consumption by the existing queue synchronizer instead
of seeking the outgoing timeline. See `SessionIndexedSeekTest`.

## Heatmap scope

The standard media-session contract has no documented portable extension for an
interactive heatmap overlay on System UI's seekbar. WizeStream's in-app heatmap
uses its own player view and remains available in the app.

A custom notification is not an equivalent portable surface. Android's
[RemoteViews reference](https://developer.android.com/reference/android/widget/RemoteViews)
restricts the supported views and does not support arbitrary custom view
subclasses. A decorative image would not supply the in-app heatmap's scrubbing
interaction. This work does not replace the notification, remove existing actions
or claim that a standard notification can host that interaction.

## Automated coverage

- [NotificationSeekbarSessionTest](../app/src/test/java/org/schabi/newpipe/player/mediasession/NotificationSeekbarSessionTest.kt)
  checks the metadata-forwarding contract, local and online media identities,
  controller seeks including zero, queue changes, repeat modes, live capability
  changes, and the Android 13+ permission regression through a connected controller.
- [NotificationSeekbarIntegrationTest](../app/src/androidTest/java/org/schabi/newpipe/player/mediasession/NotificationSeekbarIntegrationTest.kt)
  prepares finite audio in a real ExoPlayer and checks the Android platform session's
  duration, position, seek action, manual seeking and unchanged Repeat/Close actions.
  It exercises a real local WAV file and an HTTPS media identity supplied with
  deterministic bytes. The second case does not contact an Internet service or
  test HTTP transport, server range support or service extraction.
- Existing metadata and live-resume tests continue to cover metadata updates without
  replacing playback and manual session seeks taking precedence over pending history restoration.

These tests check session behavior. They do not inspect or certify an OEM's visible
notification/Quick Settings/lock-screen implementation.

## Device validation checklist

Use at least one API 26–32 device and one API 33+ device. Include the affected OEM
when investigating a display report; a passing emulator cannot establish that OEM's
presentation behavior. Record the app version or commit, Android version, device
model, source kind and the surface where the result was observed.

1. Start a local audio file with a known duration, then repeat with an online
   on-demand item. Use content long enough to finish the checks. Let preparation
   complete and switch to background audio.
2. Check the collapsed and expanded notification, Quick Settings media controls and
   lock screen separately. Record whether each surface shows progress, elapsed time
   and a draggable seek control. Do not assume they have identical layouts.
3. Where seeking is offered, seek into the middle and back to zero. Confirm the app
   reaches the selected position. Pause and resume, checking that progress stops and
   continues with playback.
4. Select another queue item with a different duration. Check that its duration and
   position replace the previous item's values. Repeat with repeat off, one and all.
5. Test a non-seekable live stream: the session must not advertise an effective seek
   command. Test a seekable live/DVR source separately. When a source gains or loses
   seeking after initial preparation, check that controls update without restarting
   the player.
6. Confirm the configured notification actions still work. On API 26–32, include a
   custom compact-slot configuration. On API 33+, include changes to the two
   configurable action slots, including a slot set to Nothing.
7. If a seekbar is absent, compare the visible surface with the active session's
   duration, position and `ACTION_SEEK_TO` in `adb shell dumpsys media_session`.
   Record those numeric/state fields and the source kind. A correct session with a
   missing visible control points to a different boundary than missing session data;
   neither observation alone identifies every OS/OEM cause.
