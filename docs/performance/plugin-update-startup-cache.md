# Startup: plugin update state decoding

Plugin update startup schedules durable work, recovers manual requests and accepted batches,
and publishes state to the UI. It reads the persisted record repeatedly. The store now keeps
a single decoded record keyed by the exact current serialized preference value. Unchanged
reads skip JSON decoding; an external store write, clear or restore is observed on the next
read. Invalid replacement data still fails closed and is never replaced with the previous
valid record. Writes retain their existing synchronous persistence and consent ordering.

This optimization deliberately does not defer plugin service registration or skip recovery
work. It also does not change the plugin ABI, publisher keys, installed package verification
or profile behavior. The tests exercise identity reuse, external replacement and invalid
data recovery. Cold-start timing still needs matched device measurements; there is no
measured startup speedup claim.
