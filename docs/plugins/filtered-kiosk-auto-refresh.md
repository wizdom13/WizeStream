# Filtered kiosk automatic refresh

The existing two-minute visible-idle plugin refresh also accepts an authorized filtered listing.
It captures the same filter selection, kiosk, locale and provider session, while leaving the
currently displayed session and continuation usable until the new first page is accepted.

Manual reload, pagination, an open filter editor, pause, and retired profile/locale/plugin
ownership cancel the speculative session. Failed, empty or no-longer-eligible results do
not change the displayed listing. A successful accepted replacement retires the old
continuation and publishes the new page atomically on the UI thread. Provider ranking and
local exclusions follow the existing filtered rendering policy.

No new timer, cache, persisted results or background polling are introduced. Fixture tests
cover abandoned and accepted replacement sessions and a retired owner. Device and provider
acceptance remain outstanding.
