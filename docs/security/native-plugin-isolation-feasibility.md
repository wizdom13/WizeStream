# Native plugin process isolation — feasibility study

Source baseline: WizeStream 1.63.0, commit ad4d51ce7934ad8fc93041c5ec9e1a5d49ee1054.

## Decision

An isolated native-plugin runtime is worth prototyping, but is not a drop-in replacement
for the existing API 2.0 or PipePipe compatibility runtime. Do not advertise a sandbox
until the operating-system boundary and every privileged host operation have passed
adversarial instrumentation tests. Keep both existing plugin paths unchanged.

## Existing constraints

- PluginManager.kt verifies the package and publisher, opens a read-only archive with
  DexClassLoader and registers the returned StreamingService in ServiceList. The plugin
  runs inside the app process. A class loader is not a permissions boundary.
- WizeStreamPlugin.createService returns a live StreamingService object. Its link-handler
  factories, extractors, pagination, callbacks and configuration use host JVM types and
  are not an IPC protocol. Returning these objects over Binder is not a viable interface.
- PluginContext and WizeStreamPluginContext expose profile-bound preferences and identity.
  AndroidPluginPreferences implements that ownership locally. A separate process needs
  explicit authorization rather than direct SharedPreferences access.
- NewPipe holds the downloader, locale and service state statically. The host's managed
  networking rules must remain effective across any plugin request broker.
- Page.java includes continuation IDs, cookies and byte bodies. Arbitrary serialized
  plugin objects must not cross a new trust boundary or be deserialized in the main app.
- PluginRuntimeLoader and the extractor/downloader default-method adapters preserve
  legacy API and desugaring behavior. Replacing this loader globally would break the
  compatibility contract.

## Candidate boundary

Use a non-exported service with android:isolatedProcess="true" for a new, explicitly
negotiated native capability. Android documents an isolated service as running without
its own permissions; an ordinary private process name alone is not equivalent.

The host verifies the signed package and publisher as it does today and passes only
the intended, bounded executable input to the runtime using a read-only descriptor.
Prototype in-memory DEX loading with InMemoryDexClassLoader, available for single-DEX
input from API 26 and multiple buffers from API 27. APK/DEX packaging, dynamic-code
loading restrictions, memory bounds and class visibility need testing on supported
Android versions. An isolated process must not run normal App startup, migrations,
WorkManager initialization, recovery, or plugin registration for the primary process.

The host keeps a service facade registered under the existing deterministic service ID.
A versioned, narrow protocol returns bounded data-only DTOs for metadata, search,
kiosks, channels, playlists, streams and continuation handles. The facade, not the
remote process, constructs host extractor models. Reject unknown discriminators,
oversized responses, unbounded pages and stale handles. Do not transmit arbitrary
Serializable, class names, executable callbacks or content-provider access.

The host owns privileged operations:

- A session-bound preference broker accepts only that plugin's declared keys and
  the profile captured at session creation; deny access after revocation or switching.
- A request broker accepts only explicitly authorized provider origins and operations.
  Apply existing VPN, proxy, redirect and credential policies, with bounded response
  bodies and streaming descriptors where necessary. Never expose general filesystem,
  loopback/private-network access, arbitrary Android intents or raw host credentials.
  Review legitimate provider redirect/CDN needs before choosing an origin policy.
- Media playback and downloads remain host-owned. Validate returned stream metadata
  and URLs before using the host's managed transport; do not grant the isolated
  process playback, download, storage, or database access.
- Each request has a generation, deadline, cancellation and payload limits. Retire
  sessions after package/profile changes; do not replay accepted writes or resurrect
  stale results. A dead runtime produces a bounded service error rather than a host
  crash. Never silently fall back to in-process execution for an isolation-required
  package.

## Staged acceptance

1. Debug-only fixture: prove isolated service identity and inability to open the host's
   private files, databases, unrelated preferences, network sockets, or arbitrary
   privileged IPC. Prove package descriptor loading and main-process startup isolation.
2. Versioned DTO schema for one fixture search/kiosk and stream result. Test malformed,
   oversized, stale, canceled and crashing responses; compare golden extraction output.
3. Broker fixtures for credentials, VPN loss, proxy failure, redirect-origin handling,
   private destinations, profile switch and revocation. Include resource and time bounds.
4. Add channel, playlist, comments, danmaku, pagination and other required capabilities
   incrementally. Check startup latency, memory, IPC throughput and player integration.
5. Only after the above succeeds, define the signed manifest capability and user-facing
   trust/compatibility UI. Preserve API 2.0 and PipePipe compatibility by default;
   unsupported API levels or capabilities must fail explicitly. Existing installed
   packages, profile preferences, service IDs, migrations and publisher pins stay intact.

Do not assume the new design works on API 24/25 merely because legacy executable
plugins work there. Multi-DEX, native libraries and plugin dependencies require
separate acceptance; keep experimental scope deliberately narrow. This study
does not add a service, modify permissions, change plugin behavior, or establish
security or performance results.

## Android references

- https://developer.android.com/guide/topics/manifest/service-element
- https://developer.android.com/reference/dalvik/system/InMemoryDexClassLoader

## Debug fixture

The debug-only `IsolatedPluginProbeService` is enabled on API 28 and later. Its
instrumentation test checks isolated UID, skipped application initialization,
denied host-private fixture file access, denied INTERNET permission, denied
loopback connection to a test-owned listener, and reading a deliberately granted
read-only file descriptor. No third-party code, arbitrary path or external network
request is accepted. This is a boundary experiment, not a production sandbox;
DEX loading, DTO validation, broker authorization and performance are still open.

Android process identity: https://developer.android.com/reference/android/os/Process#isIsolated()

## Isolated runtime IPC candidate

The candidate main-source service is non-exported, uses an Android isolated
process on API 28+, and is not selected by the existing plugin loaders. Its
first versioned, primitive-only Binder transaction exercises fixture search
and stream results. The host checks the frame size, operation, request ID,
session generation, item count, string bounds, and absence of trailing fields.
No serialized extractor objects, arbitrary class names, or privileged IPC
handles cross this boundary. The fixed fixture does not fetch network data or
load plugin code. Real package execution, lifecycle deadlines, broker
authorization and the signed capability negotiation remain required before
advertising production isolation.
