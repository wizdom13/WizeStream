# Native kiosk capability acceptance

The optional kiosk-filters capability is additive to WizeStream API 2.0.
A package that declares it must implement KioskFilterProvider on its service.
The normal manifest compatibility check rejects the capability on older hosts.
No legacy entry point, public signature or stable registered kiosk ID changes.

The signed native compatibility fixture now declares this capability and exposes
a completely synthetic discovery catalog: sort, period, category and a paginated
topic lookup. The minified Android instrumentation test exercises the actual
cross-classloader DTOs, provider factory, mixed browse adapter and continuation.
The legacy fixture remains unchanged except for making its test-owned shared
service subclassable. No real provider is queried or modified.

This change depends on the filter contract and editor PRs. Do not merge until
the full stacked CI, including minified native and legacy packages, is green.
Actual provider capabilities, signed provider releases, persisted selection UI
and filtered automatic refresh remain separate acceptance steps.
