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
"$cc" -O2 -fPIC -shared -Wl,-z,defs -Wl,--exclude-libs,ALL \
    "${link_flags[@]}" -DWIZESTREAM_MP3_ENCODER="$encoder" \
    -I"$src/include" "$root/app/src/androidTest/native/native_mp3_probe.c" \
    "$src/libmp3lame/.libs/libmp3lame.a" -lm -o "$work/lib$library.so"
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
fi
mv "$work/lib$library.so" "$out/"
