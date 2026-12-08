#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
set -euo pipefail
kit="${1:?Usage: $0 KIT_DIRECTORY LIBMP3LAME_A OUTPUT_SO}"
archive="${2:?Provide an original or modified ABI-compatible libmp3lame.a}"
output="${3:?Provide the output shared-library path}"
test -f "$archive"
test -f "$kit/bridge.o"
abi="$(cat "$kit/abi.txt")"
sdk="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
: "${sdk:?Set ANDROID_HOME or ANDROID_SDK_ROOT}"
ndk="${ANDROID_NDK_HOME:-$sdk/ndk/28.2.13676358}"
cmp "$kit/ndk-source.properties" "$ndk/source.properties"
toolchain="$ndk/toolchains/llvm/prebuilt/linux-x86_64/bin"
link_flags=()
case "$abi" in
    arm64-v8a) target=aarch64-linux-android; link_flags+=(-Wl,-z,max-page-size=16384) ;;
    armeabi-v7a) target=armv7a-linux-androideabi ;;
    x86_64) target=x86_64-linux-android; link_flags+=(-Wl,-z,max-page-size=16384) ;;
    *) echo "Unsupported ABI: $abi" >&2; exit 2 ;;
esac
cc="$toolchain/${target}23-clang"
test -x "$cc"
test ! -e "$output"
mkdir -p "$(dirname "$output")"
"$cc" -O2 -fPIC -shared -Wl,-z,defs -Wl,--exclude-libs,ALL \
    "${link_flags[@]}" "$kit/bridge.o" "$archive" -lm -o "$output"
bash "$kit/verify-native-mp3-probe.sh" "$abi" "$output" "$toolchain" "$output.metadata" NativeLamePcmEncoder
