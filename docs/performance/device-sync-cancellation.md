# Device Sync operation cancellation

The Device Sync manager continues to serialize outbound pairing, playback and synchronization
operations. Stop and clear-trusted-device requests now mark retirement and interrupt the
active operation before waiting for that monitor. Queued operations cannot begin while
retirement is pending. Cancellation remains distinct from a transport failure; the
existing transport recovery does not redial interrupted requests. Batch loops and
response handling check interruption before beginning additional work.

Manual synchronization also uses interruptible coroutine I/O so destroying its view
can cancel the blocking operation. The gate rejects a successful result if the owning
operation swallowed the interrupt. This does not abort an already-running database
transaction or guarantee that every platform/library call returns immediately. Incoming
request handling, listener teardown timing, and background-worker stop behavior still
require separate testing. Do not treat this change as paired-device verification of #1072.

The JVM tests use latches to exercise retirement before a held manager monitor, rejection
of new operations during retirement, recovery after failure and swallowed interrupts.
