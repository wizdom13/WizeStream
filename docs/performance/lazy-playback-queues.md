# Lazy playback queue foundation

History builds a complete, profile-scoped, ordered playback metadata snapshot in its
existing bounded IO windows. It retains only playback fields, not Room entities,
statistics, or display metadata. Creating a queue materializes its selected
PlayQueueItem; later access materializes only the accessed slots. A slot replaces
its seed with the real item, and never recreates that object. The queue therefore
retains stable reference identity, recovery state, and mutation semantics. There
is no database lookup on the player or UI thread, nor any dependency on the
continued existence of the source History rows.

Queue shuffling copies and reorders slots rather than eagerly building all items;
the original and shuffled orders share each slot. Lookup by an existing item does
not hydrate intervening slots. Self-comparison and the oversized recovery checkpoint
guard avoid unnecessary full scans. Normal eager queues retain their existing path.
Java serialization deliberately materializes the existing ArrayList wire shape so
saved queues and existing consumers do not acquire a new serialized list contract.

This first phase is lazy object materialization, not fully paged playback: selected
metadata, slot references, and Media3 timeline placeholders still grow with the
selection. Full iteration, comparison against distinct queues, mixed-media inspection,
serialization, and some consumers may hydrate all items. Materialized items are
retained to preserve identity and mutable state. Further improvements need profiling
of those consumers and an explicit windowed timeline/recovery design. No end-to-end
memory or startup improvement is claimed without measurement.
