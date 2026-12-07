# Remembered kiosk browse selections

This storage foundation records explicitly remembered opaque option IDs by profile,
stable service key and stable kiosk ID. It stores neither option labels, query strings,
provider responses, pagination tokens nor history. It uses bounded atomic records under
noBackupFilesDir, so the new files are device-local and are not included in standard
portable preference exports, Android automatic backup or Device Sync. They are removed
when their owning local profile is deleted. Incognito and Kids Mode block remembered
selection reads and writes, and a retired profile cannot overwrite another profile's
record.

The UI must explicitly obtain consent to remember applied choices; default browsing
should remain ephemeral. Restored choices must be checked against the current provider
catalog, including dynamic IDs, before extraction. No automatic fallback to another
listing should be represented as a successfully restored selection.

This PR adds the storage and cleanup primitives and regression fixtures only. The
capability-gated filter dialog and integration with the typed browse session are
follow-up work. Device-local storage is intentional to avoid exporting potentially
sensitive interests or tags.
