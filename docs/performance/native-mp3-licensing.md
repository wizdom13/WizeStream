# Native MP3 distribution and relinking qualification

## Current boundary

LAME 3.100 is fetched as the pinned upstream source archive; only the encoder
library is built and statically linked into the WizeStream JNI shared library.
The bridge remains GPL-3.0-or-later. The upstream LAME source and its license
notices must remain intact. The application is already GPL-3.0-or-later.
Ordinary releases still use Java LAME and do not ship the native candidate.

References: https://lame.sourceforge.io/ and
https://www.gnu.org/licenses/gpl-faq.html#LGPLStaticVsDynamic .
Static linking requires particular care with corresponding source and a usable
relinking path. This is an engineering compliance checklist, not a legal opinion.

## Generate and test the kit

With the pinned NDK installed, build a candidate for the required ABI:

```sh
bash scripts/build-native-mp3-probe.sh arm64-v8a candidate
kit=app/build/generated/native-mp3-candidate/relink/arm64-v8a
(cd "$kit" && sha256sum -c SHA256SUMS)
bash scripts/relink-native-mp3.sh "$kit" "$kit/libmp3lame.a" /tmp/libwizestream_mp3.so
sha256sum /tmp/libwizestream_mp3.so
cat "$kit/library-sha256.txt"
```

The kit includes the exact pinned LAME tarball and COPYING, original JNI object,
JNI source, original static archive, build and verification scripts, upstream
source digest, exact WizeStream commit, NDK version, ABI and file hashes. It is
generated outside the APK. An in-app license entry is provided only in
native-enabled builds.

To modify LAME, extract the kit's source archive, modify it and rebuild the
encoder using the same NDK and configure flags as in the included build script.
Use the matching compiler host tuple for the ABI and the original JNI object.
Pass the modified libmp3lame.a to relink-native-mp3.sh; the script does not require
the modified archive to match the original digest. It validates the shared
library's ABI, exported JNI entry points and required ELF alignment. Use a
disposable test installation signed with the recipient's own key to test the
modified combined work, not the production application.

## Required before public native APK distribution

- Review the exact upstream file-level license notices and selected LGPL terms.
  Verify prominent application notices and complete license text.
- Publish the exact corresponding LAME source, WizeStream source for the same
  commit, build scripts and necessary relinking materials alongside each affected
  APK, for every shipped ABI. Make downloads accessible wherever the binary is
  distributed; do not rely on an unrelated upstream URL or an expiring CI artifact.
- Verify hashes against the final packaged native binary and test relinking with
  both the original and a modified encoder. Document how a recipient can rebuild
  and install their modified application without the production signing key.
- Confirm the applicable license conditions allow modification and reverse
  engineering for debugging modifications; review distribution, signing and
  corresponding-source obligations for all release channels.
- Complete the physical device, end-to-end conversion and native release
  reproducibility gates. Require explicit qualification before changing defaults.

The dedicated workflow tests original-library relinking for each supported ABI
and retains digest evidence only. It does not publish a candidate APK or the
release source kit. No final distribution-license acceptance is claimed.
