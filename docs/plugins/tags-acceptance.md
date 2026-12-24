# Tags acceptance and remaining production gates

The initial local index is opt-in and device-local. Public-only network detail
collection skips member-only content and noncanonical or credential-bearing URLs.
Age-restricted streams are excluded except for the registered PornHub and XVideos
plugins, which mark their whole catalogs 18+. Their exact plugin IDs, origins and
canonical page formats are checked. Collection and display require confirmed adult
plugin visibility and age-restricted playback enabled. Changing either setting
hides the provider’s collected data. The normal profile opt-in still applies. Private-generation checks retire stale requests and filter dialogs; restricted
profiles are denied. Until observation aggregation can implement every existing
content-blocking, regex and AiSList policy, Tags fails closed when those rules are
active. Do not disable protections to use Tags.

Collection state, presets and saved topics use separate local preferences excluded
from Android cloud backup and device transfer. The observation database is under
noBackupFilesDir and is not part of main Room migrations, app exports or Device Sync.
Pausing and clearing disables future collection before deleting the current profile's
observations; favorite/follow choices and other profile data are preserved.

Acceptance:
- Re-run exact-head JVM, Room instrumentation, API24/modern Android, minified signed
  native/legacy package compatibility and normal release reproducibility after every
  stacked PR is rebased to pipe. Keep each PR one commit; never merge a failed check.
- Verify private/public transitions, service/profile switching, deletion and retryable
  clear, backup import/export and content-blocking changes on actual devices.
- Stress 50,000 observations, 100-item pages and three hydrated pages, including
  repeated search/sort, scrolling backward, Unicode and low-RAM devices.
- Measure frame jank, extraction latency, Room disk size and heap retention with
  matched physical workloads; the included large-catalog test is not a benchmark.
- Native catalog and exact-tag adapters remain disabled until actual provider,
  signed package, host-mediated isolation, filtering, and transport qualification.
- Complete custom dates, content-type/duration facets, actual provider catalog
  adapters, isolated forwarding, and any further agreed UI/compatibility gaps before
  claiming the entire feature is complete.

No physical-device performance, live provider, migration or security qualification
has been performed by this change.
