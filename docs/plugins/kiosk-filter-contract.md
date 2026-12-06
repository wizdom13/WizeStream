# Optional native kiosk filter contract (foundation)

This is the first stage of the approved generic discovery framework. Existing native API
2.0 and legacy PipePipe interfaces are unchanged. No provider is enabled for this extension
yet, and the supported-capabilities set is intentionally unchanged until the host UI and
package compatibility acceptance are in place.

The optional KioskFilterProvider interface is implemented on a StreamingService. It describes
the registered kiosk and its available filter groups, resolves paged searchable option
metadata, and constructs an extractor for an immutable KioskBrowseRequest. The provider
owns actual support for a combination, the stable opaque identifiers, and validation of
dynamic selections. Group kinds include sort, period, category and tag. An omitted group
means provider default. The host must never invent categories, date ranges, tags or ranking
semantics that the provider has not advertised.

KioskFilteredBrowseSession is a worker-owned, ephemeral execution boundary. It retains
the current continuation object rather than using an arbitrary URL to reconstruct a
different kiosk; refresh or a new selection retires old continuations. It checks the
captured owner before and after each provider operation, freezes language and content
country on the extractor, and preserves mixed item support. It deliberately does not
use the shared URL-only info cache. Dynamic option catalogs are bounded and must be
validated by the provider. No network calls are made by this contract or its unit fixtures.

Follow-up acceptance: connect the UI, authorization and profile lifetime to the session;
provide bounded searchable metadata controls and profile-scoped selection storage with
incognito and deletion handling; test actual packaged native and legacy SDK compatibility
before advertising the capability. Providers must independently verify any supported
listing semantics. Do not change old kiosk IDs, silently fall back to a different listing,
or claim website parity based on fixtures. Existing access restrictions and content
blocking remain in effect.
