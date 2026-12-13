# Liquid Glass appearance

Liquid Glass is an optional local interface style. Classic preserves the current Material interface and any imported theme pack. Minimal uses quiet opaque surfaces. None of these styles changes profile data, the playback engine, service data or theme-pack recipes.

The appearance panel has independent style, glass intensity, blur and motion controls. New Liquid Glass selections default to bubble effects unless the user has explicitly chosen another motion style. Returning to Classic does not discard that choice. Floating phone navigation retains the existing inset and spacing implementation.

## Performance and accessibility

- Rounded glass tints use the active Material palette and a contrast-bounded opacity.
- Playback bars use a dark, contrast-safe scrim, rather than reading video frames.
- Modal dialogs and menus retain opaque palette-backed surfaces.
- Only the existing overlapping chrome backdrop path samples page content, at most four times per second for the new style. It is disabled for private sessions, active player overlays, low-memory devices, TVs, power-saving mode and pre-Android-12 devices. The fallback draws ordinary rounded surfaces.
- New motion effects are short and finite, respect the system animator setting, and are skipped on constrained devices. They do not replace native touch targets, navigation listeners or focus indicators.

## Qualification checklist

The following require exact-head CI and on-device validation before release:

- Classic, Liquid Glass and Minimal, including switching while a custom theme pack is active.
- Light, dark, black and dynamic palettes; large font, RTL, accessibility focus and reduced motion.
- Home, subscriptions, feed, History, playlists, Tags, Radio, TV, search, mini-player, main player, popup player, settings and Material modal surfaces.
- Phone and tablet portrait/landscape, TV fallback and older Android versions.
- Background/foreground transitions, profile changes, incognito, player handoffs, animation cancellation and settings recreation.
- Long scrolling and playback memory/frame pacing, with and without supported blur.

This implementation is an initial shared-surface integration, not a claim that every individual list row, custom plugin UI, platform dialog or screen transition has been visually qualified.
