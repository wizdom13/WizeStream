# Try a first WizeStream device check

You can help test a release without building the app. Pick one check, use a current
release and note the version before you start. A phone and a TV can be useful for
either check, but you only need a TV and remote for the second one.

## Check a subscription across two devices

Use two trusted devices on the same local network with disposable test installations.
Pairing and sync can transfer personal data from multiple profiles. Skip this check
if you cannot isolate your test data. Never clear a personal installation for a test.

1. Follow the [pairing instructions](device-synchronization.md#pair-two-devices).
   Keep both apps open. Enable subscription sync on both devices. Use the same
   synced profile on each device and select the same service.
2. Subscribe to one public test channel on device A. On A, open **Settings →
   Device synchronization → Sync now** and wait for completion.
3. Open Subscriptions on B. The channel should appear exactly once. Check that
   the channel opens and that its name and service match.
4. Subscribe to a different test channel on B and run **Sync now** there.
   Both devices should now list both channels once each. Sync again without
   making edits and check that the counts stay the same.

If a channel is missing, note which direction failed, whether sync completed and
whether reopening Subscriptions changed the result. Remove the test pairing when done.

## Check Google TV navigation with a remote

Use the TV layout and default remote shortcuts. Keep a short public video playing
long enough to finish these steps. Use only the D-pad, Select and Back.

1. Open a video from Home. Pause, then resume. Each press should take effect once.
2. Return to the mini-player. Note the first item that shows focus. Move to
   the mini-player and focus Queue, Play/Pause and Close in turn. Each button
   should have its own visible focus indicator.
3. Open Queue and press Back. Check that you can reach the mini-player again,
   toggle playback and reopen the video without a touch screen.
4. Return to Home content and move back to the selected navigation item.
   Focus should stay visible. Record any point where it disappears or gets stuck.

## Share a useful result

[Search existing issues](https://github.com/wizdom13/WizeStream/issues) for the
same behavior. Add a reproduction to a matching issue or
[report a new bug](https://github.com/wizdom13/WizeStream/issues/new?template=bug_report.yml).
For a passing check, add the result to the issue or pull request that requested
testing. There is no need to open a bug for a pass.

- Give the app version, Android or Google TV version and device model for each device.
- Name the check, step, expected result, actual result and how often it happened.
- For TV, include the remote button sequence and any custom layout or shortcuts.
- For sync, use labels A and B. Leave out pairing codes, QR images, device names,
  network addresses, account details and private channel or playlist names.
  Review screenshots and logs for personal information before sharing.

For code changes, read the [contribution guide](../.github/CONTRIBUTING.md)
and [build instructions](../BUILDING.md).
