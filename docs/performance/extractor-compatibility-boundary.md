# Extractor compatibility boundary

The extractor and downloader adapters share the missing-default decision in
PluginDefaultMethodCompat. A foreign plugin invocation is eligible for its existing
host default only after AbstractMethodError and only if reflection cannot find a
concrete class declaration for that exact signature. An error inside a concrete or
inherited class implementation continues to propagate unchanged. Built-in objects
remain untouched by the adapters.

This is a first modularization step, not a rewrite of the extractor. No plugin API
version, public method descriptor, native capability, service ID or saved profile
data is changed. Existing JVM foreign-class fixtures and minified API 24/35 Android
plugin compatibility tests remain the required verification for this boundary.

Subsequent extraction work should separate provider-specific parsing and network
contracts behind existing service interfaces, with golden fixture parity and
independent native and legacy binary compatibility checks before changing SDK
surfaces or splitting Gradle modules.
