# Isolated plugin permission declarations (candidate)

The isolated runtime accepts only explicit, signed manifest declarations and device-local consent for the active profile and exact package digest. An update must be reviewed again. Existing plugin packages without a declaration do not receive implicit network or saved setting grants.

```json
"sandbox": {
  "networkOrigins": ["https://media.example.com"],
  "preferenceKeys": ["quality"],
  "useLoginCookie": false
}
```

Origins are exact HTTPS origins on port 443, without paths, wildcards or credentials. Preference keys must be declared in the plugin settings and explicitly approved; the login cookie key is never part of the preference snapshot. Approved settings are read-only in the current isolated runtime and changed settings invalidate the session. Credentials must remain in the host; the login permission is implemented by a restricted host transport awaiting qualification.

A separately approved login grant permits only the cookie named by the signed login declaration to be sent by the host to the declared exact login origin. Duplicate or malformed cookies are rejected. Cookies are never serialized into the isolated runtime, and no redirect, challenge-based authentication or plugin-supplied credential header is allowed. A changed login invalidates the runtime session. Other cookie names and origins are not authorized by this grant.

On Android 11 and later, open the installed plugin’s settings, review the permissions, enable experimental isolation and restart. The selection applies to that plugin across profiles. Each profile must grant its own permissions. At startup a selected package is kept out of the app class loader and the normal service registry, even if a grant is missing. To return to ordinary in-process execution, disable isolation and restart.

Use **Browse isolated plugin** in the plugin’s settings to search, enter a kiosk ID, open channels and playlists, advance pages and play supported media. Leaving this screen ends playback. This preview excludes background playback, downloads, casting and integration with the main player. Existing installations retain their execution mode until explicitly changed. Real-device compatibility testing is outstanding.

## Candidate media transport

The host session can create Media3 progressive, HLS, DASH and subtitle sources using the same approved-origin and host-held cookie policy. All subsidiary media requests use an HTTP-only guarded factory with no persistent cache or local URI resolver. Session retirement cancels its owned calls. Custom plugin media headers, inline manifests, unsupported delivery types and unapproved origins fail closed. The main player does not yet register or select these sources; the session lifetime, full extractor adapters and real-device playback must be qualified before enabling production isolation.

The experimental isolated host session also binds its authorization to the public-session generation. Entering or leaving incognito retires its broker and any guarded media source; the candidate cannot open in private mode until independent ephemeral preferences, credential handling and transport have been qualified. This is a fail-closed restriction on the candidate, not a change to existing plugin execution or a claim of complete incognito privacy.

Consent writes and revocations advance an in-process authorization revision and retire open candidate sessions, even if an identical grant is immediately restored. Retirement cancels owned broker and media calls. The revision is deliberately global to the candidate runtime rather than retaining per-plugin or per-profile state; a grant edit may require another candidate session to reopen. Persistent grants remain scoped to exact packages and profiles. Production registration is still outstanding.

## Host listing adapter

The isolated session now exposes host-owned listing pages for search, channel,
playlist and kiosk requests. Continuations are single-use local handles bound
to their originating session and listing operation/value. The host never
persists or transports a provider Page, cookie, or continuation URL. At most
eight abandoned listing handles are retained; retirement explicitly discards
the corresponding isolated cursor. A new session cannot reuse old handles.
The ordinary service registry and main player still need qualified adapters;
this change does not switch installed plugins to isolated production execution.

## Host stream adapter

The isolated session also separates detached StreamInfo display metadata from
its session-owned media choices. Ordinary media and image URL fields remain
empty. Content policy fields must be known; descriptions are plain text.
Selected combined, audio, video-only, subtitle and live sources can be built
through the guarded Media3 transport, never the ordinary downloader. The
caller must retain the host session for the source lifetime. Registration,
main-player attachment, image routing and production compatibility remain
unqualified; no runtime switch or automatic fallback is introduced.
