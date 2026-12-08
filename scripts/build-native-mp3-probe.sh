#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
set -euo pipefail
root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
abi="${1:-x86_64}"
mode="${2:-probe}"
case "$mode" in
  probe) library=wizestream_mp3_probe; encoder=NativeMp3ProbeEncoder ;;
  candidate) library=wizestream_mp3; encoder=NativeLamePcmEncoder ;;
  *) echo "Unknown MP3 build mode: $mode" >&2; exit 2 ;;
esac
sdk="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
: "${sdk:?Set ANDROID_HOME or ANDROID_SDK_ROOT}"
ndk="${ANDROID_NDK_HOME:-$sdk/ndk/28.2.13676358}"
toolchain="$ndk/toolchains/llvm/prebuilt/linux-x86_64/bin"
case "$abi" in
  x86_64) host=x86_64-linux-android; target=x86_64-linux-android ;;
  arm64-v8a) host=aarch64-linux-android; target=aarch64-linux-android ;;
  armeabi-v7a) host=arm-linux-androideabi; target=armv7a-linux-androideabi ;;
  *) echo "Unsupported probe ABI: $abi" >&2; exit 2 ;;
esac
# NDK r27 defaults to 4 KiB alignment; require 16 KiB on 64-bit Android.
link_flags=()
case "$abi" in
  arm64-v8a|x86_64) link_flags+=(-Wl,-z,max-page-size=16384) ;;
esac
cc="$toolchain/${target}23-clang"
test -x "$cc"
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT
archive="$work/lame-3.100.tar.gz"
curl --fail --location --retry 3 --max-time 180 \
    https://download.videolan.org/pub/contrib/lame/lame-3.100.tar.gz -o "$archive"
echo "ddfe36cab873794038ae2c1210557ad34857a4b6bdc515785d1da9e175b1da1e  $archive" | sha256sum --check --status
tar --extract --gzip --file "$archive" --directory "$work"
src="$work/lame-3.100"
(
    cd "$src"
    CC="$cc" AR="$toolchain/llvm-ar" RANLIB="$toolchain/llvm-ranlib" \
        CFLAGS="-O2 -fPIC" ./configure --host="$host" \
        --disable-shared --enable-static --disable-decoder --disable-frontend --disable-nasm --disable-gtktest
    make -C libmp3lame -j2
)
generated="$root/app/build/generated/native-mp3-$mode"
out="$generated/jniLibs/$abi"
mkdir -p "$out"
# Retain the exact JNI object so recipients can relink against a modified LAME.
"$cc" -O2 -fPIC -c -DWIZESTREAM_MP3_ENCODER="$encoder" \
    -I"$src/include" "$root/app/src/androidTest/native/native_mp3_probe.c" -o "$work/bridge.o"
"$cc" -O2 -fPIC -shared -Wl,-z,defs -Wl,--exclude-libs,ALL \
    "${link_flags[@]}" "$work/bridge.o" "$src/libmp3lame/.libs/libmp3lame.a" \
    -lm -o "$work/lib$library.so"
# Retain provenance and the upstream license as CI evidence, outside all APK source sets.
metadata="$generated/metadata/$abi"
mkdir -p "$metadata"
test -f "$src/COPYING"
cp "$src/COPYING" "$metadata/LAME-COPYING.txt"
printf '%s\n' 'https://download.videolan.org/pub/contrib/lame/lame-3.100.tar.gz' \
    'sha256=ddfe36cab873794038ae2c1210557ad34857a4b6bdc515785d1da9e175b1da1e' > "$metadata/source.txt"
bash "$root/scripts/verify-native-mp3-probe.sh" "$abi" "$work/lib$library.so" "$toolchain" "$metadata" "$encoder"
if [[ "$mode" == candidate ]]; then
    mkdir -p "$generated/licenses/native-mp3"
    cp "$metadata/LAME-COPYING.txt" "$generated/licenses/native-mp3/"
    cp "$metadata/source.txt" "$generated/licenses/native-mp3/"
    python3 - "$src/COPYING" "$generated/licenses/native-mp3/license.html" <<'PY'
import html
import pathlib
import sys

license_text = pathlib.Path(sys.argv[1]).read_text(encoding="utf-8")
notice = (
    "<!doctype html><html><head><meta charset=\"utf-8\"></head><body>"
    "<h2>LAME MP3 encoder 3.100</h2>"
    "<p>This optional WizeStream build uses the LAME encoding library. "
    "LAME and its use are covered by the GNU Lesser General Public License. "
    "The exact source, JNI bridge and relinking instructions are described in "
    "the WizeStream native MP3 source and relinking documentation.</p>"
    "<p>Upstream: <a href=\"https://lame.sourceforge.io/\">LAME project</a></p>"
    "<pre>" + html.escape(license_text) + "</pre></body></html>"
)
pathlib.Path(sys.argv[2]).write_text(notice, encoding="utf-8")
PY
    # Source/relinking kit is outside APK source sets; it is not a release artifact yet.
    kit="$generated/relink/$abi"
    mkdir -p "$kit"
    cp "$archive" "$src/COPYING" "$work/bridge.o" "$src/libmp3lame/.libs/libmp3lame.a" "$kit/"
    cp "$root/app/src/androidTest/native/native_mp3_probe.c" "$kit/bridge.c"
    cp "$root/scripts/build-native-mp3-probe.sh" "$root/scripts/verify-native-mp3-probe.sh" \
        "$root/scripts/relink-native-mp3.sh" "$kit/"
    cp "$root/docs/performance/native-mp3-licensing.md" "$kit/README.md"
    cp "$metadata/source.txt" "$metadata/library-sha256.txt" "$metadata/verified.txt" "$kit/"
    cp "$ndk/source.properties" "$kit/ndk-source.properties"
    git -C "$root" rev-parse HEAD > "$kit/wizestream-commit.txt"
    printf '%s\n' "$abi" > "$kit/abi.txt"
    (cd "$kit"; find . -type f ! -name SHA256SUMS -print0 | sort -z | xargs -0 sha256sum > SHA256SUMS)
fi
mv "$work/lib$library.so" "$out/"
