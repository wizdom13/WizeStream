# History paging foundation (#1410, #1897)

The chronological database paging API is the initial foundation. The production
History screen now uses the compact selection index and bounded hydrated windows
below; measured reporter-device memory improvement remains unverified.

The latest-played order is latest visit descending, then stream ID ascending.
The cursor includes both fields to keep equal timestamps from skipping or
duplicating rows. Aggregate visit counts and latest access before applying the
cursor; otherwise an older visit could incorrectly reintroduce a stream from
an earlier page. The database returns at most the requested page size plus a
single look-ahead row, and the reader accepts only 1–200 entries per page.
The reader has no cache or accumulated list. Reads and counts run on IO, with
the existing Room schema and profile-scoped progress joins.

Each page is a transactional read, but a sequence of requests is not a snapshot.
The Room change signal observes history, stream metadata and playback state,
including repeated Boolean values. A UI consumer must reset its generation
and retire old cursors and windows after invalidation. Do not concatenate stale
pages. Other profile updates may cause conservative invalidation but do not
expose their rows.

Before replacing the production History screen, implement bounded page ownership
and scroll restoration, all existing filters/search/order semantics (including
Unicode matching), date jump/fast scroll, and full-history actions. Explicit
Play All and queue construction must operate on the complete selected result,
not the currently resident rows. Avoid materializing complete UI lists on
navigation, including filtered/sorted fallback paths. Existing exports, saved
history, deletion, sync, and playback contracts remain unchanged here.

Native Room regressions compare the paged sequence with the existing complete
query on tied timestamps, repeated visits and isolated profiles, and exercise
progress/visit invalidation. These tests need Android CI; no runtime memory
improvement has been measured by this foundation.

## Compact selection index

The indexed reader builds the full selected order from a transient database projection,
not full display entries. It preserves Kotlin Unicode matching, inclusive date ranges,
existing watch/content filter rules, and all five sort modes. Its retained index uses
only two primitive long arrays (stream IDs and UTC access times). For unfiltered latest
and earliest order, Room reads only the stream IDs and latest-access epoch milliseconds,
with stable ID ordering for equal timestamps. Date-only filters and most/least-played sorting also use an ID-and-timestamp
projection with SQL aggregation, UTC date filtering and stable ordering. Text searches,
title sorting and content/watch filters still read the metadata projection to preserve
their Unicode and classification semantics. These paths materialize an O(N) projection
during construction; none is a constant-memory index build. A window hydrates at most 200 requested IDs in the selected order. Consumers
must invalidate the entire index and loaded windows on any change; window reads are not
part of the index's original transaction. Missing rows require a fresh index.

The production History screen shares the selection predicate, exposes the complete
logical index to the RecyclerView, and owns at most three 100-row metadata windows.
Date jump, fast scroll and saved scroll anchors use the compact IDs and dates rather
than hydrated rows. A bounded pending window queue prioritizes the latest scroll
requests. Profile/view/filter changes retire obsolete work. Explicit Play All, popup,
background and append actions build the complete selected queue on IO in bounded
metadata batches; the resulting playback queue itself is necessarily proportional to
the selected result. The old eager preview path is retained for synthetic regression
fixtures only. The compact SQL paths avoid transient title, URL, progress and date-object allocations
per stream. Text, title and content/watch-filter modes still have transient O(N) metadata
cost. No measured end-to-end memory-fix claim is made.
