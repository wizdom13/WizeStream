# History paging foundation (#1410, #1897)

The production History screen still consumes its preview followed by the entire
aggregated list. This change introduces the chronological database paging API
without switching that screen yet. It is not a memory-fix claim.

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
