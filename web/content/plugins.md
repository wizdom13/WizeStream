Plugins add streaming services to WizeStream's service selector. They use the app's familiar player and, where the service implements them, search, channels, subscriptions and local playlists. Install only the services you want; adding a catalog does not install every entry.

External plugins require **Android 7/API 24 or newer**. WizeStream and its built-in services still run on **Android 6/API 23**. Individual packages can require a newer host or Android version. The installer checks those requirements before installation.

## Catalogs and plugins

The lists below include every entry in the two linked catalogs as checked on **30 November 2026**. Versions describe that catalog snapshot; a publisher's source repository or separate release catalog can have a newer version. Use **Refresh repositories** in WizeStream for current offers.

{{catalogs}}

## Install from a catalog

1. Open **Settings → Plugins** and enable **Allow plugins** after reading the explanation.
2. The default **WizeStream Plugins** catalog is already listed. To use another catalog, choose **Add repository** and enter its HTTPS catalog or supported project URL.
3. Choose **Refresh repositories** if the available list needs updating.
4. Select a compatible plugin under **Available**, review its publisher and source, and confirm installation.
5. Restart when prompted, then choose the new service in WizeStream's service selector.

The optional community shortcut adds [awesome-pipepipe-plugins](https://github.com/InfinityLoop1308/awesome-pipepipe-plugins). It is separate from both catalogs listed above. WizeStream asks you to review the source before saving an extra repository.

Plugins run inside WizeStream with the app's permissions and can access app data, including saved logins. Package signatures verify the publisher and downloaded bytes; they do not sandbox executable code. Choose publishers you trust. Services already built into WizeStream cannot be replaced by a plugin.

## Install from a URL, Git project or file

The source actions below are available since **WizeStream 1.53.0** and are included in **1.57.0**.

| Action | Use it for |
| --- | --- |
| **Add repository** | Save an HTTPS catalog or supported public GitHub/GitLab project, release or catalog link for browsing and updates. Its **From storage** option imports a local `index.json` snapshot. |
| **Install from project or URL** | Install one signed plugin discovered through a public project, release, catalog or `.ppp` URL without adding the repository to the browsing list. |
| **Install from file** | Choose a downloaded `.ppp` and its matching `index.json`, or match it to signed metadata already loaded from a configured repository. |

For example, **Install from project or URL** accepts the public [Dailymotion plugin project](https://github.com/wizdom13/Dailymotion-WizeStream-Plugin) when its signed release assets are available. You can also paste a publisher's exact HTTPS catalog URL. WizeStream discovers published packages; it does not clone a Git repository or compile its source on your phone.

Project discovery supports public **github.com** and **gitlab.com** projects, including nested GitLab groups and supported release/browser/raw catalog links. Private or authenticated project downloads and self-hosted GitLab discovery are not supported. Discovery checks a bounded set of recent releases; use the exact catalog link if an older package is not found.

A `.ppp` URL or local package still needs matching signed catalog metadata. Refresh the repositories first, or select the companion catalog from the same release. An older `index.json` does not describe a newer package. Keep both files together when transferring them between devices.

A local repository is a saved snapshot. Refreshing it rereads that snapshot, and installing one of its entries asks you to select the matching local package. Import a newer snapshot for new versions; the original file and its network URLs are not followed automatically.

## Manage updates and settings

**Available since 1.57.0:** **Settings → Content → Manage services** and the sliders button beside the service selector open the same searchable list of built-in and installed plugin services. Choose which entries appear for each profile, including independent YouTube and YouTube Music switches. Visibility changes apply immediately and preserve saved content, playback, subscription refreshes and downloads. See [service visibility](docs/services-discovery.html#choose-which-services-appear) for details.

Under **Installed**, open a plugin's settings, check for updates or uninstall it. Installation, updates, disabling and removal take effect after a process restart. Saved subscriptions, history and playlists remain available to restore when the same plugin is installed again.

**Since 1.57.0**, compatible legacy PipePipe services can receive their saved token settings through the host bridge. The settings remain profile-specific; ambiguous token configurations are left unchanged.

Since **1.55.0**, **Check for updates now** presents a combined review of compatible installed-plugin updates. Select the packages and confirm **Update selected**. **Automatically check for plugin updates** is optional and off by default; it checks approximately daily and when opening the app if due. It proposes updates rather than installing them automatically, and Android can delay background work.

For a direct project/URL installation, **Check for future updates from this source** approves an update source without adding a browsing repository. **Manage update sources** can approve or remove sources later. Local-file installs can use a matching approved remote catalog or be updated from another local package. Accepted update progress survives app restarts; **Stop remaining updates** lets the current package finish and skips the rest.

Packages, repositories, publisher pins and update-source consent belong to the device. Plugin settings and optional login cookies are separated by profile. Switching profiles restarts the process when plugins are loaded. Backups and Device Sync do not transfer plugin packages or those plugin settings; reinstall the same plugin on the other device to use restored service records.

## Adult-content choices

**Show NSFW plugins** is off by default. To display adult-service entries in available catalogs and direct-install choices, enable it and confirm **I am 18 or older**. It remains off and disabled in Kids Mode, including while a parent temporarily unlocks settings.

Turning that switch off hides available adult entries; it does not disable an already installed service. Manage installed plugins separately. **Settings → Content → Show age restricted content** is a distinct playback choice. A plugin does not bypass a provider's account, age-verification, regional or DRM restrictions.

## Legacy and native plugin formats

Both supported contracts are delivered as a signed **`.ppp` package with an `index.json` catalog**. They are service implementations, not data-only theme packs or Android APKs.

| Contract | What it provides |
| --- | --- |
| **PipePipe-compatible API 1.0 / 1.1** | Compatibility with packages built for the supported legacy PipePipe contract. An omitted host field means `pipepipe`. The host supplies the service ID, downloader and profile-bound preferences. Compatibility is checked per package; arbitrary newer PipePipe APIs are not implied. |
| **Native WizeStream API 2.0** | A WizeStream-specific entry point with host version information, a captured profile identity and profile-bound preferences. Packages declare `host: wizestream`, minimum host/Android versions and required host capabilities. Use this contract for new WizeStream integrations. |

The two contracts use different entry-point interfaces. Renaming a legacy package or changing its API number does not convert it to the native contract. Service features still depend on the plugin: API 2.0 alone does not add comments, downloads, account login or every channel tab.

## Build a plugin

Start with the [plugin installation and authoring guide](https://github.com/wizdom13/WizeStream/blob/pipe/docs/plugins.md), the [bundled Kotlin template](https://github.com/wizdom13/WizeStream/blob/pipe/plugin-template/README.md), or the separate [WizeStream Plugin Template repository](https://github.com/wizdom13/WizeStream-Plugin-Template). The [generic package fixtures](https://github.com/wizdom13/WizeStream/blob/pipe/plugin-test-fixtures/README.md) demonstrate host compatibility tests for legacy and native packages.

Export the host SDK with `./gradlew :app:pluginSdkJar`. The bundled template's `generateSigningKey repositoryIndex` tasks build a signed package and matching catalog. Follow the template's toolchain and compiler settings, keep host-provided dependencies out of the plugin archive, and implement a real service rather than publishing the intentionally incomplete example.

Keep a stable plugin ID and publisher key across updates and increase the version code. Test the actual signed package on its minimum supported Android version and a minified WizeStream host, then publish its `.ppp` and matching catalog over HTTPS. Each catalog repository explains how to propose a new entry. Catalog inclusion does not replace testing by the plugin author.

## Troubleshooting

If a plugin is unavailable, check the app and Android versions, plugin enable switch, adult-content visibility where applicable, source URL and restart prompt. Copy the full import-error details from the dialog when reporting a mismatch; a package and catalog from different versions cannot be installed together.

**Available since 1.57.0:** if an installed plugin fails to load, open its menu and choose **Startup error details** when available. The copyable report identifies the plugin, host/API and Android versions with a bounded failure summary, without copying raw request headers or credentials.

Report extraction or service-specific failures to the linked plugin project. Use the catalog repository for broken catalog entries, and [WizeStream support](support.html) for host installation or compatibility failures. Include versions and a public example, and remove credentials and private media URLs from reports.
