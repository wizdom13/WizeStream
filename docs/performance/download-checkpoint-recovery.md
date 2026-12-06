# Pending download checkpoint recovery

Pending missions retain the existing Java serialized format and file names. Metadata
updates use Android AtomicFile so a failed serialization does not truncate the previous
complete checkpoint. Mission-level serialization remains under the existing mission lock;
the initial checkpoint is written before network work starts. A failed initial write
leaves the mission visible as an error instead of starting uncheckpointed network work.

On startup the pending-mission scan deduplicates the base file and legacy .bak and ignores
uncommitted .new files. AtomicFile restores a legacy backup when appropriate. Explicit
mission deletion removes the base file and both known sidecars. Old raw serialized
checkpoints remain readable without migration.

Robolectric tests cover API 23 and 35, injected serialization failure, reading the
legacy format, interrupted replacement sidecars and cancellation cleanup. This is not
a measured process-death or removable-storage validation. Future work should exercise
real storage-provider revocation, full-disk behavior, process kill during data transfer,
range-resume integrity and large HLS/MP3 postprocessing. Atomic replacement does not
turn the entire download data and metadata pair into one transaction or eliminate the
existing serialized-object trust boundary.
