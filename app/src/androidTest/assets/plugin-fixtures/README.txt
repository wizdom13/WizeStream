Generic plugin compatibility fixtures
=====================================

These neutral JSON responses belong to WizeStream's host compatibility tests.
They are served by PluginPackageCompatibilityTest.OfflineDownloader only;
unknown URLs fail the test before a real network client can be used.

The separately compiled packages and signed catalogs are generated from local
source in plugin-test-fixtures, never downloaded from an optional service:

    ./gradlew :app:pluginSdkJar
    ./gradlew -p plugin-test-fixtures prepareFixtures

The generated files live in app/build/generated/plugin-test-assets and are
included only in the Android test APK. The fixture project describes the frozen
legacy item interfaces, native D8 profile, signing, and package checks.

Both plugin contracts exercise search, typed items, channel tabs and undated
subscription feeds. The legacy fixture also exercises a live HLS stream and
plugin-owned saved state; the native fixture checks API-23 interface forwarding
and progressive media/subtitle request headers. The dedicated minified-host
jobs additionally load the unchanged plugin-template sample for profile-context
and signed service-icon verification.

No fixture implementation or generated plugin package is part of the host app
or its release assets. Provider extraction tests belong in plugin repositories.
