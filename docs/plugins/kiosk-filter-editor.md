# Provider-defined kiosk filter editor

This stacked host PR adds a Material filter editor, scoped to an installed native plugin,
its selected service and registered kiosk. The manifest must explicitly declare
kiosk-filters and the service must implement the new optional provider interface.
The capability is not yet advertised by the host; packaged compatibility acceptance
must precede activation.

The editor displays only declared groups and options, replaces single-select values,
enforces multi-select limits, and searches dynamic option metadata on explicit request.
It displays one bounded option page at a time, keeping selected opaque IDs when moving
between pages. Closing the editor discards its draft. Applying changes validates the
current catalog and routes first-page and continuation calls through a filtered session
rather than reconstructing an extractor from a URL. Existing safety exclusions remain
active, but local interest ranking does not override provider ranking.

The scope captures profile, installed service identity, locale and incognito state.
Kids Mode, provider visibility and plugin availability are checked before and after
provider calls. Pausing retires the session; resuming a filtered listing revalidates
from the first page. Filtered results do not enter the shared URL cache or serialized
list-state store. Error messages do not include provider query values. Ordinary kiosks
retain their existing loading and refresh paths.

Deliberate first-phase limitations: filtered auto-refresh is disabled (manual refresh
recreates the session); filter selection is in-memory only until the private preference
store is wired to explicit consent; the UI is not yet activated in released packages.
The synthetic tests cover draft selection and ranking, not live provider capabilities,
paired-device behavior or physical-device UI. Complete minified native/legacy fixture
acceptance and then advertise the new capability in a separate PR.
