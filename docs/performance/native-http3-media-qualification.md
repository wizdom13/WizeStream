# Native HTTP/3 media transport qualification

Related: [#2307](https://github.com/wizdom13/WizeStream/issues/2307).

The current playback engine uses managed OkHttp for ordinary HTTP media and a
specialized YouTube HTTP source that supplies provider-specific POST bodies,
range parameters, request numbers and client headers. Replacing either with
an unguarded platform client would change behavior and can bypass the app's
proxy, Require VPN, Invidious and credential isolation policies.

Android provides `HttpEngine` and the Media3 `HttpEngineDataSource` adapter
without adding a separate bundled Chromium/Cronet engine. See the
[platform engine](https://developer.android.com/reference/android/net/http/HttpEngine),
[engine builder](https://developer.android.com/reference/android/net/http/HttpEngine.Builder)
and [Media3 factory](https://developer.android.com/reference/androidx/media3/datasource/HttpEngineDataSource.Factory)
contracts. The platform supports HTTP/3 negotiation, not a guarantee that every
request will negotiate it. API 34+ is the conservative initial test floor;
extension backports require separate device qualification.

## Candidate qualification

The instrumentation candidate builds the actual platform engine with HTTP/3
enabled and its cache disabled, and constructs the actual Media3 data source.
No production source selection changes. Default tests make no network requests.
An explicit operator-provided HTTPS fixture can check a range and report the
negotiated protocol of a separate HEAD on the same origin. Use a disposable
device/test profile, no configured proxies, Require VPN, incognito or Invidious,
and a controlled nonredirecting HTTPS host on port 443 offering HTTP/3. Do not
use an account URL, a signed CDN URL or a private user media identifier.

The fixture must serve bytes 0 through 127 in increasing order (raw bytes, not
text), support Range and HEAD, and reject unexpected redirects. The test reads
64 bytes starting at byte 32. Set nativeHttp3RequireQuic=true to require an
HTTP/3 or QUIC result for the HEAD, not merely an HTTP/2 fallback. Example:

```sh
./gradlew :app:connectedDebugAndroidTest \\
  -Pandroid.testInstrumentationRunnerArguments.class=org.schabi.newpipe.player.datasource.NativeHttp3MediaQualificationTest \\
  -Pandroid.testInstrumentationRunnerArguments.nativeHttp3FixtureUrl=https://YOUR-CONTROLLED-HOST/fixture.bin \\
  -Pandroid.testInstrumentationRunnerArguments.nativeHttp3RequireQuic=true
```

The HEAD and range requests may negotiate different protocols. The logged range
wall time is not a startup, buffering or network-handoff benchmark. No physical
device results have been collected.

## Production acceptance still required

- Integrate a source-aware, opt-in selection with the existing managed route
  generation and VPN cancellation/binding contract; preserve the existing
  transport whenever the policy cannot be equivalently enforced.
- Preserve request headers, redirects, ranges, provider POST and cookie
  isolation; test proxy changes, VPN changes and stale reads. Do not use a
  generic native factory for isolated or legacy plugin playback.
- Qualify cache and incognito behavior, Android extension/API support and
  failure handling. Do not replay requests automatically after media bytes
  have been consumed.
- Measure the negotiated protocol on the actual media request and compare
  controlled matched playback workloads, buffering, reconnects and CPU/memory.

This candidate does not enable HTTP/3 for normal WizeStream playback. The
production networking switch remains outstanding until these checks pass.
