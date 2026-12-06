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
