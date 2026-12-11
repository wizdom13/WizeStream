# Native tag adapter qualification

PeerTube documents exact tag query parameters tagsAllOf and tagsOneOf for
GET /api/v1/videos. See https://docs.joinpeertube.org/api-rest-reference/api/operations/getvideos.html.
The candidate adapter uses that registered instance, managed downloader, public
privacy filter, NSFW exclusion and bounded pages. It does not claim a global
catalog, infer country/language or replace exact matches with keyword search.
Provider tags are the observed original strings, not normalized local IDs.

NativeTagSession checks owner retirement, declared capability, filter selection,
page bounds, service identity and immediate cursor progress. A production
session must additionally bind continuation to the exact request and reject
cycles, apply access and content filters, and detach mutable items at the IPC
boundary.

The adapter/session are not registered with the production Tags UI. No real
provider or signed external plugin is qualified by these unit fixtures.
All legacy plugins continue through the existing metadata path without a new
required interface or advertised capability. Real catalogs for other services,
actual PeerTube response/redirect behavior, signed native/legacy package tests,
and isolated host-mediated tag forwarding are still required.
