# Process cache budgets

The disposable image and extractor caches now use a shared device-class policy. Ordinary
devices retain the existing image cache fraction (20% of Coil's calculated memory limit)
and 60 extractor retention units. Low-RAM devices retain the existing 10% image fraction
and use 30 rather than 60 extractor units. Trim pressure reduces the extractor cache to
half of its current configured budget, rather than a fixed 30 units. Changes to the budget
retire stale extractor-cache writes without suppressing delivery to the original caller.

The extractor unit counter is an estimate, not bytes, and Coil's limit is separate from
the Java/native/graphics memory used by the player. No total process memory cap is
established. Playback buffer presets, active media sources, durable downloads, profile
data, serialized UI state and plugin data are not evicted or changed by this policy.

The next phase should use matched physical-device measurements to calibrate other
disposable stores, quantify decoder and graphics memory, and assess whether more
conservative limits are beneficial without excessive extraction and image reloads.

## Disposable image disk cache (#2182, #1795)

Coil previously used its library-default disk-cache sizing. The app now retains
Coil's percentage-of-free-space calculation but explicitly caps its existing
`image_cache` directory at 128 MiB on ordinary devices and 64 MiB on low-RAM
devices. Coil owns LRU eviction; no manual deletion, migration or eviction of
other cache directories is performed. Active reads/writes and filesystem/journal
overhead mean this is not an instantaneous hard cap on Android's entire reported
cache size. Images may need to be fetched again more often.

This bounds one known disposable store, not all disk cache or RAM. The reported
prolonged-playback stutter is unconfirmed. Measure matched online and local
playback, cache-directory growth, GC, frames and decoder activity before making
any causal or performance claim. Preserve durable downloads, HLS checkpoints,
offline data and profile/plugin data.
