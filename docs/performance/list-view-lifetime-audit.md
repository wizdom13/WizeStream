# List view lifetime audit (#2377)

The static download availability observer was a direct retention root for retired InfoListAdapters. The separate window-scoped observer correction addresses that root. This follow-up audits the related list ownership paths.

- BaseListFragment retains the adapter for saved list state and back-stack reuse. Retire the RecyclerView registration, header supplier and row decoration callbacks in onDestroyView without clearing the list model. Posted footer and focus work must match the current view.
- SearchFragment already cancels active work in onPause. Also retire search/suggestion subscriptions and the suggestions adapter in onDestroyView, including view removal before resume.
- VideoNoteBadges already uses window attachment for Room subscriptions. Make registration and removal idempotent for each view, while preserving shared adapter and explicit attach/detach semantics.
- RecommendationsFragment cancels loading and quick-add work when the view is removed. Guard posted display updates with the exact RecyclerView owner.
- BaseListInfoFragment cancels extraction on pause and destruction; BaseLocalListFragment and FeedFragment already detach their adapters. Search and ChannelTabFragment download-filter observers use the view lifecycle. Preserve those boundaries.

Scope: the above list surfaces, their retained adapters and related observers. This is not an exhaustive audit of every global listener or controller in the app. A full application-wide memory/heap audit and physical-device reproduction of the reported retention path remain necessary.
