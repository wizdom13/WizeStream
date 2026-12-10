# Collected tag index

The disposable index uses its own Room version 1 in noBackupFilesDir, not the
main profile database. It is deliberately excluded from backup, sync and main
database migrations. No existing database is opened or modified by this
foundation. Future versions require their own migration or explicit rebuild
policy; durable favorites, follows and presets must be stored separately.

Observations are unique per profile, service identity, instance, normalized
tag and stable content ID. Repeated retrieval updates last-seen rather than
inflating counts. The initial budget is 50,000 observations per profile (not
50,000 distinct tags), with age-based eviction supplied by the caller.
Indexed keyset pagination returns at most the caller's bounded page size.
Deletion is included in retryable profile cleanup.

Production collection, privacy admission, content validation, advanced query
facets, and UI are subsequent milestones. No automatic collection enabled here.
