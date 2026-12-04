# Plugin persistence across host updates (#1984)

The report concerns a 1.59.0 to 1.60.0 upgrade on Android 17 with Dailymotion
and Internet Archive installed. It does not establish whether the packages,
installation records, runtime registrations or visible service entries are missing.

The tag-to-tag changes to PluginManager concern VPN-aware catalog/package
network requests, not its installation format. The host stores signed archives
under its persistent files directory and installation records and publisher pins
in the plugins preferences. Optimized code belongs in the code cache.

The generic native and legacy compatibility tests now exercise registry reset,
loss of fixture-specific optimized code, safe-mode startup, and reloading
without reinstalling or fetching anything from the network. They check the
original installation record, signed archive, publisher pin, service ID and
profile preference. These are same-build runtime-reset tests, not an APK
upgrade or a reproduction of the reported failure.

## Real upgrade verification

On a disposable Android 17 device or emulator with compatible signed APKs:

1. Install 1.59.0, enable plugins, install the reported plugin versions, restart,
   and record their IDs, installation versions and visibility in Manage services.
2. Record the app's plugin settings and any startup diagnostics. Use the same
   profile throughout; do not include credentials or private URLs in reports.
3. Install 1.60.0 over the existing app using a normal in-place update with the
   same application ID and signing certificate. Do not uninstall or clear data.
4. Reopen Settings > Plugins and distinguish an empty installed list from a
   package load error, disabled plugin support, safe mode or hidden services.
5. Verify each registered service and its default kiosk separately. A missing
   kiosk entry does not by itself demonstrate that a plugin was uninstalled.
6. Repeat with the exact current candidate and record the APK version and
   available diagnostic error. Keep the issue open until the original case is
   understood and verified.

Do not reconstruct installation records from orphaned executable archives or
bypass publisher verification. Preserve profile data, publisher pins and saved
content while investigating.
