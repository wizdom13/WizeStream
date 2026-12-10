# Universal tags: optional native catalog contract (foundation)

This is the first milestone of the approved Tags Home section. TagCatalogProvider is
an additive candidate on StreamingService. Existing API 2.0 and legacy PipePipe
interfaces, manifest compatibility, stable kiosk IDs and default Home tabs remain
unchanged. The host does not advertise tag-catalog or invoke this contract yet.

## Semantics

- A catalog exposes provider-issued opaque IDs and original labels; native tag-content
  support is independent. Keyword search must not be substituted for exact tag browsing.
- Provider counts are optional and refer to the scoped query, not global popularity.
  Locally observed occurrence counts and trending are separate future host data.
- Catalog and content filter groups have stable provider-owned IDs. Searchable option
  groups are paginated. Catalog localization/region, tag language, content language,
  content country and publication period are distinct; missing evidence remains unknown.
- ALL/ANY and exclusion combinations are explicit. Providers must reject unsupported
  operations, selections and combinations. Omitted selections are provider defaults.
- Each page is capped at 100 entries; cursors are opaque, scoped to the exact request,
  provider instance and active session. A short page is not exhaustion if a cursor exists.
- Returned lists are defensively copied; InfoItem objects retain the existing mutable
  extractor API and must be validated and detached by the host at the trust boundary.

## Host acceptance still required

1. Implement profile- and service-instance-scoped local indexing of already retrieved
   tag metadata, retention budgets, and deduplicated tag/content observations. No extra
   detail extraction by default; missing dates, country or language remain unknown.
2. Implement a cancellable worker-owned session, capability validation, page-size and
   cursor-progress checks, cross-page deduplication, provider authorization and retirement
   on service, profile, filter, privacy or network-policy changes.
3. Add the optional customizable Tags Home section, a virtualized chip list with
   100-item paging, searchable facets, explicit source labels and local/native navigation.
4. Verify native and legacy packaged plugin compatibility, including the minified
   SDK surface and isolated runtime forwarding before advertising the capability.
   Do not use the new contract to bypass an isolated plugin's execution boundary.
5. Qualify privacy, deletion, backup/migration compatibility, large catalogs and actual
   service semantics before enabling production discovery. Incognito must not persist
   collected tags, statistics, learned interests or private queries.

No database, runtime, UI, provider behavior, network collection, or capability rollout
is introduced by this contract alone.
