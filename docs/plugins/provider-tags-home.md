# Provider Tags home

The Tags home reads only the catalog capability declared by the active native
plugin. It never queries the local observation index or derives provider tag
identifiers from subscriptions, What's New, playback, or keyword searches.
Ordinary stream extraction no longer automatically populates that index.
Existing observations and saved local topics remain intact.

The screen uses wrapping Material chips. The first action row contains Follow,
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
- Native built-in catalogs, an infinite-scroll window, and full real-provider
  qualification are separate outstanding work. No production release is claimed.
