# Native MP3 release reproducibility gate

The Java-only release path remains unchanged. The explicit candidate option builds the
pinned LAME source twice, after independent Gradle cleans, and verifies both the
expected JNI library and license assets are in each APK before comparing native
library and full APK SHA-256 digests.

```sh
scripts/reproducible-build.sh --verify --native-mp3-candidate arm
scripts/reproducible-build.sh --verify --native-mp3-candidate x86_64
```

Run with the pinned NDK 28.2.13676358, SDK and JDK used by the dedicated workflow.
The ARM release must contain both arm64-v8a and armeabi-v7a; the x86-64 release
must contain x86_64. Missing candidate assets or libraries, probe leakage, ABI
mismatches and unequal hashes fail qualification.

The candidate workflow deliberately uses unsigned release builds and publishes
digest evidence only, not candidate APKs. Successful jobs establish reproducibility
under that workflow's conditions; they do not establish signed production release
reproducibility, physical device performance, or distribution-license acceptance.
Production release workflows do not opt in.
