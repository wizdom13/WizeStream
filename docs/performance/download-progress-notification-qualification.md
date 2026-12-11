# Download progress notification qualification

Use the existing download service, mission data and queue/recovery paths. The service owns the
foreground notification and updates only while active, at one-second intervals. For multiple
missions the optional grouped children are bounded to five; the summary retains the complete
active count. Size, speed and ETA are estimates. Preparation, recovery, unknown length and
post-processing are indeterminate rather than fabricated percentages.

Private notifications default to a generic public version. Incognito suppresses mission detail,
children and actions regardless of the lock-screen preference. No title, URL, file path or
serialized mission is passed in an action intent. An opaque service-lifetime token is required
for pause and confirmed cancellation. Completed or retired missions are rejected.

Physical qualification: compare one and multiple active video/audio/HLS downloads; unknown
length, initialization, conversion, pause, confirmed cancel, progress reset, network loss,
queue transition, denied notification permission, lock-screen visibility, incognito transitions
and foreground teardown. Test stale actions after completion, cancellation or service restart.
No physical-device notification or battery measurements are claimed.
