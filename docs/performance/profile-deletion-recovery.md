# Resuming local profile cleanup

A local profile removal must never be translated into deletion of all of its records on a
paired device. The existing ordering is retained: archive and Room failures before the profile
tombstone leave the profile live, and the explicit delete action can be retried.

The full profile deletion manager now saves a pending-cleanup marker in the same preferences
commit as its local sync tombstone. A process interruption after that commit can leave Room
rows or other profile-owned stores behind. On normal app startup a one-time WorkManager task
repeats the idempotent cleanup for canonical profile IDs that are both tombstoned and absent
from the live profile list. It never deletes an existing profile. The marker is retired only
after the cleanup steps return successfully; a failed recovery is retried. Existing sync
journals are retained.

This is an initial recovery foundation, not a cross-store atomic transaction or a device
verification result. An interruption before the tombstone still requires explicit retry,
and individual auxiliary stores using asynchronous preference writes merit a separate
durability audit. The marker is stored alongside profile metadata, so restoring older or
concurrent backups remains a separate verification case. Safe-mode startup does not schedule
new recovery work. Tests cover a committed tombstone with remaining Room rows, a failed
recovery attempt, repeated recovery, retained profile data and remote sync isolation.
