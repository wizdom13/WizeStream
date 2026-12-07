# Remembering discovery filters

- Remembering is opt-in per profile, plugin ID and kiosk, and uses the existing atomic no-backup store.
- Restore before the first page, on IO; do not restore into incognito or Kids Mode. A retired owner cannot install a saved selection.
- The provider validates saved and edited option IDs using the same exact-scope extraction contract. An unavailable saved selection remains editable/resettable; it does not silently show unrelated unfiltered results.
- Uncheck and Apply, or Reset and Apply, to forget a stored choice. Cancel never writes; failed persistence does not change the active listing.
- No provider results, query strings, labels, or pagination cursors are saved. This does not synchronize selections across devices.
- Store and draft regressions cover isolation and consent. Packaged SDK and UI behavior still require CI and device acceptance.
