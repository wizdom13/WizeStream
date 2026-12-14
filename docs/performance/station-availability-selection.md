# Radio and TV station availability selection

The explicit station-check picker uses the current search/library result set before
the transient availability-status filter. An asynchronous RecyclerView diff is not
an authoritative selection source. Radio does not open the picker during a pending
directory or saved-library load. TV retains its existing library readiness guard.

The selection limit, user confirmation, managed transport and concurrency remain
unchanged. No checks run automatically.

## Manual qualification

Use a disposable profile and existing known stations:

- Search or switch libraries; open the status picker after the current results
  load. Confirm it contains only stations in that result set, not the preceding list.
- Apply an availability filter that hides some results. Open the picker and
  confirm those search matches can still be explicitly selected for rechecking.
- Change the search, TV playlist or group, or the saved/favorite view. Confirm
  the picker respects those selections, and the displayed status counts remain
  correct after a completed or cancelled check.
- Repeat during a profile change and after leaving/reentering the screen.
  Confirm no previous profile's selection is presented.

No physical-device UI or live station measurements are claimed by this change.
