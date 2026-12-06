# Backup privacy audit

Source baseline: WizeStream 1.63.0, commit ad4d51ce7934ad8fc93041c5ec9e1a5d49ee1054.

Portable WizeStream archives, Android platform backup/transfer and Device Sync have different
storage boundaries. Do not treat a portable export exclusion as an Android backup exclusion.

| Store | Portable full export | Android backup/transfer assessment |
| --- | --- | --- |
| Room library and default preferences | Included in full export | Eligible under current rules |
| Local recommendations | Included separately | Explicitly excluded |
| Offline library ownership and launcher shortcuts | Not separate portable entries | Explicitly excluded |
| Proxy passwords, Vimeo API token, Device Sync identity | Separate device-local stores, not exported by the full archive | Encrypted files under noBackupFilesDir |
| SponsorBlock contribution identity | Separate private preferences, not exported | This change explicitly excludes the preferences file and its transient backup copy |
| Plugin packages and plugin-manager state | Separate files/preferences, not exported | Eligible under current platform rules |
| Plugin profile settings, including legacy tokens | Separate profile preferences, not exported | Potentially eligible; no blanket exclusion for dynamic names |

Source paths: AndroidManifest.xml, res/xml/local_recommendation_backup_rules.xml,
res/xml/local_recommendation_extraction_rules.xml, settings/export/ImportExportManager.kt,
settings/export/ScheduledBackupWorker.java, network/ProxyCredentialStore.java,
network/VimeoApiTokenStore.kt, sync/AndroidSyncStateRepository.kt,
sponsorblock/SponsorBlockContributions.kt, plugin/PluginManager.kt and
plugin/AndroidPluginPreferences.kt.

The contribution identity exclusion does not erase existing local identities or revoke copies
already present in older provider backups. Restoring or transferring an older backup remains
subject to Android and the backup provider. There is no confirmed credential exposure from
a real backup in this review.

Follow-up: audit dynamic credential-bearing plugin preference stores and platform restore behavior
before designing a compatibility-preserving migration. Avoid disabling all backups, dropping
existing profile data, or silently reinstalling/removing plugins. Test upgrades and transfers
on disposable profiles on both legacy and modern Android; verify that excluded secrets are
not restored while ordinary library data survives. Review the remaining default preferences
and archives for credential-like values. This initial audit does not establish a complete
backup or Device Sync security guarantee.
