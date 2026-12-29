# Incognito regression checks

Run the restart check only on an empty disposable API 35 emulator with a single
ADB target. Build the debug and debug Android test APKs, then run
`bash scripts/check-incognito-restart.sh`. The first full-suite CI shard runs it
after connected tests. The script refuses an existing debug install and removes
its own two packages on exit.

Each phase uses a fresh instrumentation process. Seed a public search, verify
the sync journal contains it, enable Incognito, then release a delayed search.
On restart verify the persisted private setting, attempt another search and
release a private callback after switching back. Restart again and compare
public history and journal counts. A process marker verifies fresh processes.
This checks the local outgoing journal. It does not contact a paired device.

Additional checks in the existing suites cover delayed watch and resume writes
(IncognitoHistoryTest), private media reads and writes (PrivateMediaCacheTest),
stale tag admissions (PluginTagCollectionTest), and byte-for-byte preservation
of the existing recommendation model (RecommendationWorkDispatcherObservationTest).
The restart check explicitly waits for preference writes. It does not simulate
power failure during a write or run against personal data.
