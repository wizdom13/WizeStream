# Provider Tags home

Tags opens the active profile's collection for the selected service and instance.
Users can opt in to recording tags from eligible public streams during normal extraction. Collection
reuses the metadata already received for the video and adds no network requests.
The local index stays outside sync and backup, and existing privacy restrictions
apply to collection and browsing.

Scrolling loads more collected or related tags in batches. The default is 100
tags per page, adjustable under **Settings → Content → Tags per page**. Related
tags are ranked by the number of locally observed videos that share them.
Long-press a chip to open related tags, remove its observations or change its
favorite status. Removal affects this collection only. Future public extractions
can collect that tag again. Back restores the previous list.

Filter searches labels. Sort orders the full collection by name, frequency or
date. Saved favorites appear first in each order and survive clearing observations.
Favorites toggles a favorites-only view. If a label has no matches in the main
collection, the user can save the filter text as a favorite.

Tap chips to select up to eight tags. Matching videos lists locally observed
streams that share all selected tags. Back restores chip selection and scroll
position. When no local match exists, users can explicitly search the service
by keyword. Some providers supply no eligible tags or native catalog.

## Optional provider lookup

Provider catalogs use provider-issued IDs and capabilities. YouTube's exact
hashtag lookup remains available separately from the local list.

The separate provider catalog uses wrapping Material chips. The first action row contains Follow,
Favorites, Related and Refresh in four equal-width slots. The second separates Filter and Sort.
Exact-lookup services expose Search provider tags directly. Where no native catalog is
available, Search service for this tag opens ordinary keyword search on the active
service. It cannot create provider IDs, favorites, or related tags.
Selection is by opaque provider identifier, with up to eight selected tags.
The selected panel is hidden when empty. Provider favorites are separately
persisted per existing profile/service/instance scope and appear before the
regular catalog. A trailing star removes a favorite only after confirmation.
Legacy favorites remain stored but cannot be treated as provider-issued IDs.

Follow uses native tag content with a declared ALL/ANY combination. Related
uses only provider-returned related tags, not local co-occurrence. If the
provider does not advertise the capability, the corresponding action is
unavailable. Native filters and sorts use provider-issued options. Additional
alphabetical/count sorts apply only to the loaded page and are labeled as such.
Each page is bounded to 100 tags, with explicit next-page navigation.

## Acceptance still required

- Qualify the parent API change and this exact single-commit stacked PR.
- Verify wrapping, selected indicators, favorite order, narrow/wide layouts,
  RTL, large font, accessibility focus and reduced-motion themes.
- Verify empty/error/unsupported providers, exact-match results, capability
  changes, pagination and provider-related tags with non-sensitive fixtures.
- Exercise profile, service, locale, private-session and blocking transitions
  while provider work is in flight.
- Verify live provider availability separately from local paging and fixture tests.
