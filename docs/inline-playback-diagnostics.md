# Inline playback performance capture

This opt-in capture helps investigate UI stutters while a video plays in the expanded
Details screen. It supports ordinary videos and live playback in a debug build.
It does not change playback, choose a different source, or send a report automatically.

## Capture the affected playback

1. Install the debug APK from the relevant CI run.
2. Open **Settings → Debug → Record inline playback performance**.
3. Within two minutes, return to the affected video in portrait, with Details expanded
   and fullscreen off. Select Comments if that is where the problem occurs.
4. Leave the screen open for 30 seconds. Capture starts after decoded video advances
   while the same item is playing in expanded Details; startup and navigation into
   Details are excluded.
5. Return to **Settings → Debug → Inline playback performance report** and copy the
   report when you choose to share it.

Leaving the screen, changing the media/player, or switching profiles ends the current
capture. Arming another capture replaces the previous report. The Clear action
discards it. Reports live only in memory and are lost when the process exits.

## Read the evidence

The report includes the app version, Android API, manufacturer/model, display refresh
rate, and whether Comments were visible. Times share one elapsed-time origin.

- **uiSeconds:** frame-callback counts, callback interval summaries, callbacks over
  1.5 display-frame intervals, and main-handler response delays, grouped by second.
- **playback:** one numeric sample per second, including state, loading, position,
  buffered duration, rendered/dropped video counters, and Comments visibility.
- **events:** bounded state/load/decoder events with numeric error codes only.
- **unfinishedFrameGapMs:** time from the last delivered frame callback to capture end.
  An outstanding main-handler ping is included even if it never completes.

Frame-callback gaps measure responsiveness. They do not measure GPU render duration
or prove a decoder problem. Compare them with player progress, buffering, and decoder
counters before attributing a stutter. A paused player, a buffering player, and a
playing player whose UI is late are different observations.

No media URLs, titles, channel names, comment text, profile identifiers, request
headers, or exception messages enter the report. Recording uses bounded in-memory
data; opening or copying the report is explicit.

## Regression coverage

The JVM tests cover interval accounting, fixed capture bounds, event/sample limits,
an unreturned main-thread ping, decoded-progress gating, lifecycle cancellation,
profile changes, and stale worker callbacks after clearing or rearming. The native fixture uses
the real activity, Details fragment, player service, and decoder with deterministic
local media and cached comments. It verifies that the intended screen is visible and
playback advances while the report is collected.

The native fixture copies its synthetic report to a shared test-output directory
before app teardown. The connected-test wrapper collects it under
the connected Android test reports, and CI uploads `inline-playback-api*` artifacts
for both successful and failed runs. This fixture exercises the UI path; it does not
reproduce a particular YouTube network session or the reporter's phone.
