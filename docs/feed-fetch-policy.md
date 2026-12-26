# What’s New fetch limits

Content settings separates **Fetch channel tabs**, **What’s New fetch limit**, and
**Keep older fetched items**. These controls apply to subscription feeds and their
groups, including background refreshes and “Refresh feed” for a saved channel.
Opening or paging a channel normally is unchanged.

The default remains **Existing feed range** with **Keep older fetched items** on.
This retains the existing fast-feed option, 13-week normal range, and optional
26-week extended range. Full extraction still has a maximum of eight continuation
pages per tab, or 24 with extended history, in addition to the first page.

## Review subscriptions by last known post

Open **Subscriptions → ⋮ → Subscription activity** outside edit mode. The list
uses your current profile, service and search. Switch between newest and oldest
first, or filter by 30, 90, 180, 365 or a custom number of days. Reviewing the list
reads the saved feed without requesting every channel again.

The date records the latest observed publication. Approximate dates are marked.
Day filters require dated posts and a successful refresh in the past seven days.
Check the other filters for missing dates, muted or stale feeds, unavailable
channels and failed refreshes. A short retention window can leave an old channel
without any dated posts. An unavailable channel may return.

Use **Select all** to select the current results. Changing the order or filter
clears the selection. Review the count before confirming. Bulk removal affects
all memberships of a selected channel in this profile, including both YouTube
and YouTube Music if you subscribed in both modes.

## Choosing a smaller result

- Calendar choices include today, today and yesterday, seven days, and 30 days.
  They begin at local midnight, include today, and follow daylight-saving changes.
  Returned live, scheduled, and unknown-date items remain eligible. The app never
  uses titles or a synthetic first-seen timestamp to invent a publication date.
- Latest choices keep five, ten, or 25 unique items per subscription across all
  selected tabs. Live/upcoming items have priority, followed by source-dated
  uploads, then undated items in their returned order. An undated item cannot be
  guaranteed to be chronologically newer than a dated one. These are maximums;
  the existing 13/26-week admission range still applies to dated uploads.
- Limits apply to each refresh result. Retained cached entries can make the
  visible feed larger, including when protected live/upcoming or undated items
  remain after replacement.
- A complete page older than the requested boundary can stop further extraction.
  One older pinned item on an otherwise recent page does not stop it. All selected
  available tabs still receive their first request; the limit is not per tab or
  per group. Existing page budgets, cancellation, and partial-error handling remain.

Custom limits and cache replacement use full channel extraction even when the fast
feed preference is on. RSS can contain a limited result and incomplete item-type,
live, or schedule metadata, so it cannot certify the requested tab coverage. The
stored fast-feed preference itself is unchanged.

## Keeping or replacing cached items

Keeping older items merges newly fetched results with the existing feed. With a
custom policy, normal age cleanup is scoped to successfully completed refreshed
subscriptions and known fetched content types. It does not age unrelated feeds as
a side effect of an incomplete request.

Turning the option off removes matching dated uploads outside the new result only
after a complete, successful fetch. The app preserves live/upcoming and undated
items, unrequested known categories, other subscriptions, profiles, and YouTube
modes. Categories come from saved metadata or the extractor's stream type; no
course or podcast classification is guessed from titles. Groups share subscription
membership, so a subscription's successful refresh is reflected in every group
containing it; this is not a separate destructive per-group cache.

Errors, cancellation, uncertain undated continuation, exhausted page budgets, or
a concurrent refresh prevent replacement. Changed settings or profile ownership
also prevent stale deletion. Very large existing membership snapshots are refreshed
additively instead of authorizing an unbounded replacement.

Replacement changes feed membership in the same database transaction as inserting
the new results. Watch history, Likes, playlists, playback state, and Learning
references protect their stream records. The independent optional feed archive
keeps its own retention settings and is not cleared by this option.

Smaller fetch windows can reduce continuation requests and new cache entries.
They do not guarantee a particular refresh time or diagnose an out-of-memory issue.


## Dedicated YouTube RSS and upcoming broadcasts

For regular YouTube-mode subscriptions, the fast RSS path can additionally read
one logical Live-tab page when the active feed requests Upcoming and Live is
enabled in Fetch channel tabs. An explicit Upcoming chip counts as a request,
even if the default upcoming visibility is disabled. Other explicit content
chips avoid this additional request. Background and single-channel refreshes
use the saved upcoming visibility setting.

The extra extraction uses the canonical channel ID supplied by RSS and the
existing throttled YouTube channel batch scheduling. It is not a per-video
lookup. No continuation crawl is added by the supplement (the channel
extractor retains its existing bounded empty-first-page recovery). At most
100 YouTube items from the returned page are considered; explicit upcoming
and live items supplement RSS, and explicit availability can update an RSS
duplicate. Music-only and combined regular/Music refresh masks do not
supplement because those masks currently share the write path. A later
regular-mode refresh can retrieve the scheduled items.

Cancellation and changed/muted subscriptions prevent further requests or
writes under the existing refresh guards. A supplemental failure retains
usable RSS results and is reported as partial extraction, not a missing
subscription. Neither RSS-only nor bounded Live supplementation authorizes
deleting previous live memberships; absence from this partial page is not
proof of cancellation or completion. Custom fetch windows still use their
existing full-tab route and replacement checks. This does not guarantee
complete coverage of every future broadcast.
