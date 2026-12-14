# Universal tags: optional native plugin catalog

The optional `tag-catalog` capability is additive to WizeStream API 2.0.
A native package declaring it must implement `TagCatalogProvider` on its service.
Older hosts reject the requirement before loading the package; existing plugins
and the legacy PipePipe contract remain unchanged.

## Semantics

- The Tags home tab offers an explicit provider browsing action separately from
  local observations. There is no automatic provider request or persistence.
- A catalog exposes provider-issued opaque IDs and original labels. Native
  tag-content support is independent; never substitute keyword search.
- Provider counts are optional and scoped. Missing data stays unknown.
- ALL/ANY, exclusion and facet support are explicit. Unsupported selections must
  fail rather than silently widening the query. The initial host browser uses
  provider defaults and one tag; advanced native facets and combinations remain
  separate UI work.
- Pages contain at most 100 entries. Continuations belong to the exact request,
  provider instance and current profile, service and locale. A short page is not
  exhaustion if a cursor exists.
- A native browse session is retired on private/restricted sessions, profile or
  service changes, fragment retirement and applicable content-blocking rules.
  Results are not added to the local observation index. Content navigation
  passes only validated, detached page identity and labels to normal host
  navigation, never a provider-owned mutable InfoItem or playback URL.
- The host only offers the native browser for a currently registered native
  plugin declaring this capability. Do not use this contract to bypass future
  isolated runtime execution or transport boundaries.

## Qualification

The signed native fixture and the Android minified compatibility suite exercise
the capability, catalog continuation and native content DTOs without live
network calls. Existing legacy packages must continue to load normally.
Provider-specific live behavior, signed production package compatibility,
privacy/profile transitions, managed network behavior and advanced filters
remain separate acceptance gates. Do not publish dependent plugin versions until
the compatible host has passed qualification and is available to users.
