# Service plugins

WizeStream can install external streaming-service implementations from HTTPS JSON
repositories. It supports the PipePipe plugin contract and a separate native WizeStream
contract. Each repository entry points to a signed `.ppp` archive containing the service's
compiled code. JSON supplies metadata and configuration; website-specific extraction is
implemented in that code.

Plugin support requires WizeStream **1.52.0 or newer** and is included in the reviewed
[**1.57.0 release**](https://github.com/wizdom13/WizeStream/releases/tag/v1.57.0).
This guide was checked against `pipe` at
[`d960b185`](https://github.com/wizdom13/WizeStream/tree/d960b185302a63564b9ffadb8e4229de42abdbb2)
on 1 December 2026. That historical development snapshot reports version 1.57.1. The
latest published release is [**1.64.0 (8 December 2026)**](https://github.com/wizdom13/WizeStream/releases/tag/v1.64.0),
version code `1064000`, at [`2808cc57`](https://github.com/wizdom13/WizeStream/tree/2808cc57481470de1dd95ff9965115eeaa534db8).
See the [numbered release notes](changelogs.md#wizestream-1640-1064000) for the
published changes. The current source is being prepared as **1.65.0 (`1065000`)**;
see the [prepared release notes](changelogs.md#wizestream-1650-1065000) for unreleased changes.
The isolated-plugin runtime work advances executable dispatch, typed extractor forwarding and
host-mediated network and media handling, but production plugin execution continues using the
existing loader.
External plugins require Android **7/API 24 or newer**; the app and built-in
services remain available on Android **6/API 23**.

Project/URL/local-file [source actions](#install-from-projects-urls-and-files) arrived in **1.53.0**;
reviewed plugin updates and adult-visibility confirmation arrived in **1.55.0**. Legacy plugin
token-setting compatibility, per-profile service visibility and
[plugin startup diagnostics (#1854)](https://github.com/wizdom13/WizeStream/pull/1854) are included
in **1.57.0**.

## Install and manage plugins

1. Open **Settings → Plugins** and enable **Allow plugins**.
2. Read the explanation of executable plugins and enable the feature if you trust the publishers
   whose code you intend to install.
3. Browse the included **WizeStream Plugins** catalog. Use **Add repository** for another
   publisher's HTTPS `index.json`, or use the optional community-repository shortcut.
4. Choose an available plugin, confirm its repository, and install it.
5. Restart WizeStream when prompted. The service becomes available through normal service selection.

**Available since 1.57.0:** use **Settings → Content → Manage services** or the sliders
button beside the service selector to show or hide installed plugin entries for the current profile.
These visibility changes apply immediately and preserve saved content, playback, subscription
refreshes and downloads. Installing, updating or removing plugin code still uses the restart flow
described below.

The default catalog is maintained in
[WizeStream-Plugins](https://github.com/wizdom13/WizeStream-Plugins). Its JSON URL is:

```text
https://raw.githubusercontent.com/wizdom13/WizeStream-Plugins/main/index.json
```

This replaces the former PipePipe built-in catalog. The default is supplied by the app;
updating WizeStream changes it without reinstalling plugins or changing their publisher pins.
On an earlier build that already supports plugins, add the JSON URL with **Add repository**.
Builds before 1.53.0 require the raw JSON URL. Current source actions also recognize
supported project, release, and browser catalog links.

The separate [WizeStream Uncensored Plugins catalog](https://github.com/wizdom13/WizeStream-Uncensored-Plugins)
is **not included by default**. Add it explicitly if desired. It contains the same general-service
entries plus adult-marked entries subject to the visibility controls below. The [Plugins page](https://wizestream.org/plugins.html)
lists every plugin in both catalogs with descriptions and source links. Adding either catalog
does not install its packages.

Publisher repositories and the
[community catalog](https://github.com/InfinityLoop1308/awesome-pipepipe-plugins) are maintained
outside WizeStream. Adding an extra repository is an explicit user action; WizeStream does not
silently subscribe to a publisher because a saved playlist references its service.

Catalog entries for services that WizeStream already provides display
**already built into WizeStream** and cannot be installed as replacements.
YouTube, SoundCloud, media.ccc.de, PeerTube, Bandcamp, BiliBili, NicoNico, BitChute, Rumble,
Odysee, Vimeo, and Podcasts keep their existing built-in identities. Public RSS/Atom podcast
support is included in the app and does not require a plugin.

The **Installed** section provides settings, updates, and uninstall actions. **Refresh repositories**
reloads available versions. Where multiple configured repositories list the same plugin and
publisher, WizeStream displays the highest compatible version once. Repository order resolves equal
version numbers. A newer version with an unsupported API or Android requirement does not hide an
older compatible version. The WizeStream catalog participates in the same selection rules.

### Adult plugin visibility

**Show NSFW plugins** is off by default. Enabling it displays an adult-content warning
and requires **I am 18 or older** before entries marked as NSFW appear in the available
catalog, project/URL choices, or local-file choices. Canceling or dismissing the warning
keeps them hidden. Turning the setting off is immediate; enabling it again requires a
new confirmation. Older enabled preferences without that confirmation remain hidden.

In a Kids Mode profile, the switch is always **off and disabled**, including while a
parent has temporarily unlocked settings. The saved adult choice is preserved while
Kids Mode is active. The warning records a self-declaration; it does not collect
a birth date or verify identity.

This setting controls available plugin choices; it does not disable installed services.
Scheduled and manual update checks retain their existing eligibility rules. Choosing a
local NSFW package still requires adult visibility. **Show age restricted content**
remains a separate playback setting and is not enabled by this confirmation.

### Plugin update checks

Use **Settings → Plugins → Check for updates now** to review compatible updates for installed
plugins. The review lists each plugin's installed version, available version, and source. Select
the updates to install; WizeStream downloads packages only after **Update selected** is accepted.
Updates retain the installed plugin identity and trusted publisher key, and every downloaded
package still passes the digest, signature, manifest, Android, and host compatibility checks.

**Automatically check for plugin updates** is off until enabled. After confirming it, WizeStream
checks approved sources approximately daily and when the app opens if a check is due. Android
may defer background work. Manual and automatic update checks share state; automatic checks do
not install packages. A foreground review waits while playback, fullscreen, or another dialog is
active. Background notifications open the same review, and updates remain accessible in Plugins
when notification permission is unavailable. **Later** postpones the same automatic offer for a
day; an explicit check can still show it.

Accepted updates run sequentially and keep their exact reviewed package metadata across process
restarts. Each plugin has its own success or failure result. **Stop remaining updates** lets the
current package finish and skips the remaining packages. An uninstall, revoked source, changed
installed version, disabled plugins, or loss of parent access prevents a stale offer from being
committed. Successful updates offer **Restart now** or **Later**; loaded plugins continue using
their previous code until WizeStream restarts.

The built-in catalog and added remote repositories are update sources. For a direct project or
URL installation, **Check for future updates from this source** in the installation confirmation
also approves a publisher source for that plugin, without adding its catalog to repository
browsing. The host retains a supported project's provenance so later checks can discover newer
release catalogs instead of being restricted to the initially selected package filename.

For an existing installation, open its menu and choose **Manage update sources** to approve or
remove a publisher source. Old installation receipts are not silently converted into update
subscriptions: the host cannot tell whether an unconfigured receipt came from a direct install
or from a repository that was deliberately removed. Removing a repository also revokes associated
publisher-source approvals and invalidates pending offers. A local file can receive online updates
through a matching configured remote catalog or a publisher source explicitly approved here.

Plugin packages and update-source consent are device-wide. Plugin settings and logins keep their
existing profile scope. Update controls and installation require the existing parent access when
Kids Mode protects settings. No new plugin API, package format, or database schema is required.

Installation, updates, disabling, and uninstalling take effect after a process restart.
Saved subscriptions, history, and playlists are preserved when a plugin is unavailable.
Follow the missing-service message to restore its plugin; removing the package does not delete
the service's saved content.

If a plugin fails to load, open its installed-entry menu and choose **Startup error details**
when available. The report identifies the plugin, host/API versions, Android version and a bounded
failure summary. Its copy action lets you include those details in a support report without
copying raw request headers or credentials.

Plugin packages, repository URLs, publisher pins, and profile-specific plugin settings currently
remain local to the device; full backups and Device Sync do not transfer those files. Reinstall
the same plugin and reconfigure its settings on the destination device to use restored service
records. A full backup can restore the master enable switch, but that does not install any code.

### Install from projects, URLs and files

With **Allow plugins** enabled, the Plugins screen provides these actions near the top.
They require Android 7/API 24 or newer and parent access when Kids Mode protects settings.

| Action | What to select |
| --- | --- |
| **Add repository** | Enter a public HTTPS catalog or supported GitHub/GitLab project, release, or catalog link, then choose the repository to save. Choose **From storage** in this dialog to import an `index.json` file. |
| **Install from project or URL** | Enter a supported public project, release, catalog, or `.ppp` URL and choose a signed plugin from the discovered catalog entries. This installs an individual plugin without adding its repository to the configured list. |
| **Install from file** | Select a `.ppp` package from storage. Supply its companion `index.json`, or use a matching signed entry from a repository already loaded on this screen. This also installs an individual plugin without adding a repository. |

Package-file matching uses the catalogs already loaded on the Plugins screen. Refresh the
repositories first or supply the companion catalog if the matching entry is unavailable.

Before saving an unofficial repository, WizeStream names the source and asks you to accept a
warning. The optional community-repository shortcut uses the same warning. Every direct project,
URL, or storage installation also requires source confirmation. The warning explains that plugins
run with WizeStream's permissions and can access its data, including saved logins. Canceling leaves
the configured repositories and installed plugins unchanged. The global **Allow plugins** choice
does not replace these source confirmations.

Project discovery supports public projects hosted on **github.com** and **gitlab.com**, including
GitLab projects inside nested groups. You can use a project root, a supported release page or
release asset, or a browser/raw link to a catalog. WizeStream looks for published catalogs in the
project and its releases; a direct `.ppp` URL needs a corresponding catalog that can be found
alongside the package or through its project/release. Private projects, authenticated downloads,
and self-hosted GitLab project discovery are unsupported. Discovery examines a limited set of
published releases; provide the exact catalog link if an older release is not found.

A project must publish compiled `.ppp` packages and signed catalog entries. WizeStream does not
build source-code repositories, and a `.ppp` filename alone does not establish its publisher or
signature. Local and remote installs retain the same digest, signature, publisher-key, version,
compatibility, and built-in-service checks. Keep a downloaded package and its matching catalog
together when transferring them to another device.

An imported local repository is a **snapshot** saved on this device. **Refresh repositories**
rereads that snapshot; it does not follow later changes to the original file or subscribe to a
remote repository. Import a newer catalog to discover its updated entries, and select the newer
package when installing from storage. Every entry from a local catalog requires you to select
the matching `.ppp` file. Package URLs inside that imported JSON are metadata for this path;
WizeStream does not download them, even when they use HTTPS. To receive updates for a plugin
installed directly, approve its publisher source in the installation confirmation or through
**Manage update sources**, add its publisher's repository, or repeat the direct installation with
a newer signed version. A local companion catalog never supplies remote update consent by itself.
Restart when prompted.

### Android support

External plugins require **Android 7/API 24 or newer**. WizeStream's built-in services remain
available on Android 6/API 23. A package can declare a higher `minAndroidSdk`; the catalog
and installer enforce that requirement.

PipePipe packages use a separate, reproducible API-24 Java utility runtime bundled by WizeStream.
This supplies their platform-stream helpers while the app retains its Android-6 runtime.
Shared extractor types, date/time values, and serializable collection wrappers remain owned by
the host. This compatibility path does not cover every Java library API: `LocalDate.datesUntil(...)`,
static methods on shared `java.time.chrono` interfaces, and custom implementations relying on
their default methods have different compiled signatures or locations. PipePipe packages using
those APIs need a native WizeStream build.

Native WizeStream plugins use the host's own API-23 DEX compiler and NIO desugaring profile,
so their SDK interfaces and date/time APIs match the app. Their manifest still requires Android 7
or newer. The compiler profile and the device requirement are separate: keep the template's
compiler settings and raise `minAndroidSdk` when a service needs a newer Android version.

Compatibility exceptions can raise the Android minimum for an exact verified archive whose
compiled code requires a newer platform API than its manifest declares. They are keyed by the
archive's SHA-256 digest and do not change the requirement for other releases or plugins. If an
older package is incompatible with the device, obtain a compatible signed release from its publisher.

### Profiles and optional authentication

Plugin packages and repository configuration belong to the device. A loaded service receives
preferences bound to the profile that created it. Manifest settings and optional login cookies
are stored separately for each profile. When plugins are loaded, changing profiles restarts
the app process so cached plugin configuration cannot carry into the next profile.

Plugins declaring cookie authentication expose an optional **Login cookies** setting and
**Clear login cookies** action. The setting explains the login URL and required cookie name.
Credentials are entered as a cookie header, remain hidden in the settings summary, and require
a restart after changes. This version does not share the app's WebView cookie store with plugins.
An account is not required for installing a plugin or for services that support public access.

Deleting a profile clears its plugin preferences. Objects left over from that profile cannot
recreate those preferences. Plugin code still runs in the app process with app permissions:
profile-aware APIs provide the supported storage behavior, not a sandbox for untrusted code.

## Package and repository format

| File | Role |
| --- | --- |
| `index.json` | Repository name and plugin entries, including download URLs, versions, requirements, SHA-256 digests, signatures, and public keys. |
| `.ppp` | ZIP containing the plugin's `classes.dex`, JVM `.class` files, resources, and root manifest. |
| `plugin.json` | Plugin identity, entry class, host/API requirement, optional settings and display metadata. |

Network downloads and every redirect must use HTTPS. WizeStream verifies the complete package's
SHA-256 digest and an Ed25519 signature over the **raw 32 digest bytes**. The catalog stores
the signature and raw 32-byte public key as Base64. The installed package is made read-only
and its receipt is checked again before loading.

The publisher key is pinned at first installation. Updates must retain that key and use a higher
`versionCode`. Uninstalling preserves the pin, so it does not authorize a different publisher to
take over the same plugin ID. Publisher-key rotation is not supported by this implementation;
keep a secure backup of the original signing pair.

Duplicate prevention checks known official plugin identities and normalized built-in names before
installation. The runtime registry also rejects duplicate IDs, normalized names, and equivalent
base URLs. A plugin should add a distinct service instead of replacing a built-in provider.

## Choose an authoring contract

| | PipePipe-compatible plugin | Native WizeStream plugin |
| --- | --- | --- |
| Manifest `host` | Omitted, or `"pipepipe"` | Explicitly `"wizestream"` |
| Manifest `apiVersion` | `"1.0"` or `"1.1"` | `"2.0"` |
| Entry interface | `PipePipePlugin` | `WizeStreamPlugin` |
| Context | `PluginContext` | `WizeStreamPluginContext` |
| Extra host facilities | Shared plugin preferences | Shared preferences, host version, and a captured UUID profile ID |
| Starting point | [Official PipePipe template](https://github.com/InfinityLoop1308/PipePipePluginTemplate) | [WizeStream template](../plugin-template/README.md) |

Native API 2.0 is deliberately identified separately. A current PipePipe host rejects its major
version, and WizeStream requires the explicit native host declaration before treating API 2.0
as its own. An undeclared future PipePipe API 2.x is not accidentally accepted as WizeStream's API.

WizeStream's compatible contract preserves the PipePipe Java interfaces and extractor-facing
signatures. A package's declared API version is still only part of compatibility: the Android
version, shared library APIs, extractor behavior, and the author's implementation also matter.
Use an actual packaged plugin test instead of assuming a shared package name proves compatibility.

## Build a native WizeStream plugin

The [`plugin-template`](../plugin-template/README.md) directory is an independent Gradle project
written in Kotlin. The standalone
[WizeStream-Plugin-Template](https://github.com/wizdom13/WizeStream-Plugin-Template)
repository provides instructions for a separate checkout, including Windows PowerShell.
To use the bundled template, build the host SDK once, then build and sign the sample from the
WizeStream repository root:

```sh
./gradlew :app:pluginSdkJar
./gradlew -p plugin-template generateSigningKey repositoryIndex
```

The SDK is exported to `app/build/outputs/plugin-sdk/wizestream-plugin-api.jar`. The sample
package and index appear under `plugin-template/build/repo/`. The template uses Java 21,
Android D8 with the host's minimum API 23 compiler profile and NIO desugaring configuration. Its README
explains independent-project use and overriding SDK/key locations.

The sample **WizeStream Example** has a unique ID and an example-only base URL. It proves that
the project compiles, packages, signs, and can register a service. Its `TODO` extraction methods
do not implement a real website; replace them before publishing a usable plugin.

### Native manifest

The complete sample manifest is in
[`plugin-template/src/main/resources/plugin.json`](../plugin-template/src/main/resources/plugin.json).
Its core fields are:

```json
{
  "pluginId": "org.example.wizestream.demo",
  "name": "WizeStream Example",
  "versionCode": 1,
  "versionName": "1.0.0",
  "host": "wizestream",
  "apiVersion": "2.0",
  "icon": "icon.png",
  "minHostVersionCode": 1052000,
  "minAndroidSdk": 24,
  "requiredCapabilities": ["profile-preferences"],
  "author": "Your name",
  "entryClass": "org.example.wizestream.demo.ExamplePlugin"
}
```

The sample's `minHostVersionCode: 1052000` requires WizeStream **1.52.0 or newer**, the first
release with native plugin support. Raise this minimum if your plugin uses host APIs added
in a later release.

`requiredCapabilities` lets a plugin reject a host that lacks a facility it relies on. Native
API 2.0 advertises `profile-preferences` and, on hosts with mixed discovery support,
`mixed-item-kiosks`. Unknown required capabilities, a higher
required host version, or a higher Android minimum cause rejection before code is loaded.
The generated catalog copies these requirements from the manifest; the installer checks that
catalog and signed package agree.

### Entry and service implementation

The public entry class must have a no-argument constructor and implement `WizeStreamPlugin`:

```kotlin
class ExamplePlugin : WizeStreamPlugin {
    override fun createService(
        serviceId: Int,
        context: WizeStreamPluginContext
    ): StreamingService = ExampleService(serviceId, context)
}
```

Pass `serviceId` unchanged to `StreamingService`. The returned service's name must match the
manifest. Keep `pluginId` stable across releases: it determines the persistent numeric service
identity used by saved content, independently of installation order.

Implement URL handling and whichever extractors the provider supports: streams, search, channels,
playlists, comments, and kiosks. Use the host downloader and result types. Advertise capabilities
accurately and return the documented unsupported results for unavailable features.

### Mixed-item kiosks

Providers can register a `KioskExtractor<InfoItem>` using the existing
`KioskList.addKioskEntry` contract. Return ordinary `StreamInfoItem`,
`PlaylistInfoItem`, and `ChannelInfoItem` values in the provider's intended order.
Declare `"mixed-item-kiosks"` in the native package's `requiredCapabilities` and
copy it into the signed catalog; earlier hosts reject that capability before loading
the plugin. Keep stable kiosk IDs, canonical URLs, and validated continuations.

The host's mixed discovery path renders existing item types with their normal navigation
and content blocking. Legacy `KioskInfo` APIs remain stream-only and project away
non-stream rows while retaining the continuation. Existing stream-only plugins do not
need to change their manifest or implementation. Do not represent an album or archive
collection as a fictitious playable video.

### Kiosk country and freshness

Use `StreamingService.getSupportedCountries()` and `getSupportedLocalizations()` to
advertise the countries and languages the provider actually supports. The default
service implementation falls back to the default country/localization if the user's
preference is not supported. Read the resolved `getExtractorContentCountry()` and
`getExtractorLocalization()` for each kiosk extraction; do not freeze these values in
a long-lived service constructor. Apply them only to documented, supported provider
parameters or language headers, and keep a continuation within its original listing
context. A language header is not a guarantee of a regional feed.

Keep kiosk IDs and saved URLs stable across countries. Host country changes retire
previous extraction-cache entries and restart the listing rather than reuse its
continuation. Provider-specific regional support, homepage ordering, and pagination
must still be implemented and tested in each provider repository. Do not impersonate
an IP location or bypass provider access restrictions to claim country support.

`WizeStreamPluginContext` provides `getHostVersionCode()`, `getHostVersionName()`, and
`getProfileId()` in addition to the inherited plugin identity and preferences. The profile ID
is an opaque UUID **string**, not a numeric database key. Use `getPreferences()` for persisted
settings and credentials; the host binds it to that profile.

String and Boolean settings declared in `plugin.json` are rendered by the host. The context
exposes their defaults and a change-listener interface. The settings screen also offers a restart
because some implementations cache their configuration. Theme color metadata is parsed, but this
host retains WizeStream's own application theme.

### Service icons

A plugin can supply its service icon through the existing manifest field:

```json
"icon": "icon.png"
```

Place that image at `src/main/resources/icon.png`, or use another package-relative
resource path and declare the same path in the manifest. The native template includes
an editable example vector and a 256 × 256 PNG. Replace the example with a
**single-color image on a transparent background**. The service selector tints its
icons, so an opaque background would hide the artwork under that tint.

The encoded image must be no larger than **256 KiB**, with width and height each at
most **512 pixels**. PNG is recommended. The template's `pluginPackage` task checks
that the declared raster exists in the final archive, fits these limits, and decodes
successfully. An omitted or unusable icon falls back to the generic plugin symbol
without preventing an otherwise valid service from loading.

WizeStream reads the image from the verified signed package and uses it in service
selection, the selected-service header, and relevant service pickers. No icon
download or additional plugin API is needed. Installation or update still requires a
restart before the new service artwork appears. Treat an icon change like any other
published package update: retain the plugin ID and signing key, increase `versionCode`,
and publish the matching signed package and catalog together.

### Shared libraries and packaging

Compile against the exported SDK and the library versions pinned in the template. The extractor,
Kotlin standard library, nanojson, jsoup, and commons-lang3 are supplied by the host. They are
`compileOnly` dependencies and must not be copied into the plugin's JAR or DEX. The packaging task
rejects host-class namespaces in the archive.

If additional libraries are needed, package and relocate them deliberately to avoid conflicts,
and account for their licenses. Internal WizeStream UI, database, and player implementation classes
are not part of the plugin SDK contract. Keep `pluginMinSdk` and desugaring settings matched to
the host SDK; use the manifest to declare a higher device requirement and test the produced package.

### Publish and update

Upload the generated `.ppp` and `index.json` to an HTTPS host. Relative package URLs in the
generated index resolve against the index location. Share that index URL with users.

For an update, keep the plugin identity and signing pair, increase `versionCode`, update the human
readable `versionName`, and regenerate the package/index. The template builds one plugin per
catalog; a larger catalog can combine signed entries while retaining each publisher's key and
signature. Do not publish ephemeral CI signing keys as a maintained repository identity.

## Validation and licensing

The host tests cover signed-package verification, metadata and compatibility rejection, duplicate
providers, stable IDs, profile isolation, and plugin-defined saved objects. Android fixture tests
load locally built, signed generic packages for both supported plugin contracts, together with
the native template. These tests exercise package/runtime integration, media headers, and undated
subscription feeds without downloading optional service plugins or contacting a live website.
Provider-specific extraction and playback checks belong in each plugin's own repository.

Build the generic test packages with `./gradlew :app:pluginSdkJar`, followed by
`./gradlew -p plugin-test-fixtures prepareFixtures`. The
[`plugin-test-fixtures`](../plugin-test-fixtures/README.md) project documents its compile-only
legacy contract and native compiler configuration. Generated packages are Android test assets
only; CI builds them locally and shares them between test jobs.

Test the minimum supported Android version and a minified release host. Debug builds alone may
hide missing classes caused by shrinking, Java APIs unavailable on older Android, or binary API
mismatches. Preserve the package that was tested and publish its generated digest/signature.

The integrated extractor and this template carry **GPL-3.0-or-later** notices. The SDK's inherited
source notices and the template's [`LICENSE`](../plugin-template/LICENSE) remain part of the
distribution. Preserve relevant notices and include the applicable licenses and corresponding
source when distributing GPL components. Dependency licenses must also be accounted for.

The API-24 compatibility runtime is generated from Google's `desugar_jdk_libs` 2.1.5.
Its upstream GPLv2 with Classpath Exception license and additional notice are bundled in
`assets/plugin-runtime/`, alongside the runtime configuration's license and build metadata.

The package format and original host contract are based on the released
[PipePipe extractor plugin implementation](https://github.com/InfinityLoop1308/PipePipeExtractor/tree/e9818f8ef16d3720107c51f6ee157aecb1da2b70/extractor/src/main/java/org/schabi/newpipe/extractor/plugin)
and the [official template](https://github.com/InfinityLoop1308/PipePipePluginTemplate/tree/91950887dfd173263ecacfc466437a33777d242d).
