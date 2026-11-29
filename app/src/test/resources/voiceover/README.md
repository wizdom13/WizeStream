# Yandex voice-over protocol fixtures

These are synthetic wire fixtures, not captured service traffic. No Yandex translation or
original-audio upload is performed by the tests.

The field numbers, default-value omission, session module, component version and signing
algorithm follow FOSWLY/vot.js commit `990c9c1`:

- `packages/shared/src/protos/yandex.proto`
- `packages/shared/src/protos/yandex.ts` (the generated request encoder)
- `packages/core/src/protobuf.ts`
- `packages/core/src/providers/yandex.ts`
- `packages/core/src/types/providers/yandex.ts`
- `packages/shared/src/secure.ts`
- `packages/shared/src/data/config.ts`

The direct audio origin follows `src/videoHandler/modules/proxyShared.ts` in
ilyhalight/voice-over-translation commit `b2210b7`.

Request and response bytes were encoded independently with Python standard-library varint
encoding and `struct.pack('<d', duration)`, rather than the production Kotlin encoder.
Signatures were computed with Python `hmac.new(key, bytes, hashlib.sha256).hexdigest()`.
They exercise the nonsequential request fields, little-endian double duration, omitted
proto3 defaults, manual versus automatic source selection, polling's absent first-request
flag, and the separately signed session token. The failure fixture deliberately omits the
zero-valued status to check the proto3 default.

The video ID is upstream's example; no media is requested. Session keys, translation IDs,
audio paths and query values are synthetic. The
upstream MIT notice is preserved in `YandexVoiceOverProtocol.kt`; no upstream service tests
that make live requests are included.
