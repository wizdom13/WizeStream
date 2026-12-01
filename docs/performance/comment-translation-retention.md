# Comment translation request retention

## Incident evidence and its limits

[Issue #1904](https://github.com/wizdom13/WizeStream/issues/1904) reports a rare freeze followed by a managed-heap OOM on a Samsung S24 running Android 17 while resizing a DeX window in WizeStream 1.57.0. The failed allocation was 32 bytes, with a 256 MiB heap growth limit and less than 1% free after GC. That allocation site identifies work running when memory ran out; it does not identify the heap dominator.

The release tag resolves to [b71c6c862f17cfa553bbfa6113d74ee5eddda534](https://github.com/wizdom13/WizeStream/commit/b71c6c862f17cfa553bbfa6113d74ee5eddda534). On 2026-12-01, the release assets and [signed-release workflow run](https://github.com/wizdom13/WizeStream/actions/runs/46506878527) did not supply an R8 mapping file. The same-commit [reproducibility run](https://github.com/wizdom13/WizeStream/actions/runs/46506580662), artifact `15422781728`, retained `release.apk` and `SHA256SUMS`. Its APK hash matched the manifest:

```text
APK SHA-256: b174dcc1c43be9bc27448f9ca75b39e752f654051246731de9f1664f78b91290
R8 map ID:   6691a2a86ef9cb7658577f665cf388a987d40d7aa36033ad895d7271c02f0743
```

All four DEX files embed the exact map ID from the report. Android SDK `apkanalyzer dex code` inspection correlated two frames with the release source:

| Reported frame | Matching bytecode and source |
| --- | --- |
| `DisplayCompat.checkAvailability:45` | Accepts a `CommentTranslationProvider.AvailabilityCallback` and invokes the target locale's `toLanguageTag()`, matching `CommentTranslationProvider.Api31Impl.checkAvailability`, lines 118–121. |
| `HlsDownloadMission$$ExternalSyntheticLambda0.run:125` | A merged Runnable branch casts its captured fields to context, text and availability callback, then calls the method above; matching the availability submission at lines 65–67. |

This is bytecode/source correlation, not a full R8 retrace. The synthetic HLS class name comes from merged Runnable implementations and does not establish an HLS download cause. No device heap dump or repeatable device reproduction was available.

## Source-proven retention path

At that release and review baseline `d960b185302a63564b9ffadb8e4229de42abdbb2`, `CommentTranslationProvider` used a process-wide `Executors.newSingleThreadExecutor()` with an unbounded queue. Each comment bind submitted its text and a callback capturing the holder and item. Replies-header callbacks also captured the binding and fragment. Generation checks prevented stale UI updates but could not remove pending tasks or callbacks already posted to the main thread.

`BaseListFragment.onConfigurationChanged()` calls `GridLayoutManagerHelper.reinflateViewHolders()` and refreshes item layout. Repeated reinflation can therefore submit checks faster than synchronous platform language detection completes, retaining retired holders and their views/context. The comment content accessor returns the existing string; this finding does not assume a full text copy on every bind.

## Hardening and verification

- A single Kotlin worker now admits at most 32 pending initial checks or translation preparations. Saturation delivers an unavailable/failure result without performing classification on the caller thread.
- Each request owns nullable input, UI callback and result state. Disposal removes pending worker and main-thread delivery tasks and clears those references immediately. An already running synchronous classifier can finish; it cannot deliver to a retired owner or proceed with additional work after cancellation is observed.
- Holders wait for first attachment to start work, then dispose requests on rebind, recycle and actual view detachment. Reattachment refreshes availability when needed and preserves an already translated comment. Replies headers dispose independently of text-linkification subscriptions on replacement and `onDestroyView()`.
- Platform translator creation/result callbacks use a separate executor with no discard policy. Translation uses a cancellation signal; canceled late-created sessions and normal/error completions destroy the translator idempotently.
- `CommentTranslationSchedulerTest` stalls a worker and exercises repeated retirement, finite admission, reference clearing, already queued UI results and fresh-request completion. `CommentTranslationLifecycleTest` exercises real holder rebind/recycle/detach/reattach and replies-header replacement/destruction with a controlled provider.
- `CommentTranslationSessionTest` executes the backend's actual session callback with controlled platform Translators, covering late creation, cancellation signals, late responses and one-time destruction. `CommentTranslationProviderTest` checks the unmocked Java compatibility methods on API 23, before either ICU or translation APIs exist, and empty input on a supported platform.

These changes remove the demonstrated retained-work mechanism. They do not establish that it dominated the reported heap or resolve #1904 without further device evidence. The next useful evidence is a DeX reproduction with heap dominators, queue/old-holder counts and thread dumps, comparing comments open versus never opened while holding playback source, quality and window sizes constant. Include both repeated crossings of the 840 dp wide-detail boundary and resizes that remain on one side. A future release-mapping retention change should preserve the exact map ID for full retracing.
