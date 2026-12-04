# Continuous on-device translation foundation

Continuous translation is a best-effort display enhancement, not a playback
dependency. Every surface must display its original text immediately and only
apply a translated result while its source and time window are still current.

The reusable main-thread-owned session admits at most one logical active
request, 16 pending unique inputs and 128 in-memory cached entries. It limits
inputs to 1024 UTF-16 code units and outputs to 2048. It coalesces repeated
texts, prefers recent pending work, ignores expired results and uses a
two-second request timeout. Reset and close release the owned pending requests
and cache. The target locale is part of cache ownership. Platform requests use
the existing Android on-device-only backend; no network translator is added.

These are per-session logical limits, not measured heap or latency results.
Canceling a request releases its UI references but cannot guarantee the
platform has stopped all underlying work. Rendering must use cache-only
lookup; integrations must not call the backend on every frame, enqueue hidden
chat messages, or replace stored source captions. Reset on source, profile,
seek-generation and preference changes, and close on owner destruction.

The JVM fixture exercises a 10,000-message burst, duplicate work, bounded
cache eviction, expired results, timeout, target change and lifecycle cleanup.
Before enabling a surface by default, measure heap, frame gaps and translation
latency on real supported devices using identical playback and input workloads.
No automatic surface is enabled by this foundation alone.
