#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
set -euo pipefail
abi="${1:?ABI required}"
library="${2:?ELF library required}"
toolchain="${3:?NDK LLVM bin directory required}"
metadata="${4:?Evidence directory required}"
encoder="${5:-NativeMp3ProbeEncoder}"
case "$encoder" in
  NativeMp3ProbeEncoder|NativeLamePcmEncoder) ;;
  *) exit 2 ;;
esac
case "$abi" in
  arm64-v8a) machine='AArch64'; class='ELF64'; alignment=16384 ;;
  armeabi-v7a) machine='ARM'; class='ELF32'; alignment=4096 ;;
  x86_64) machine='Advanced Micro Devices X86-64'; class='ELF64'; alignment=16384 ;;
  *) echo "Unsupported ABI: $abi" >&2; exit 2 ;;
esac
mkdir -p "$metadata"
"$toolchain/llvm-readelf" --file-header --program-headers --dynamic --wide "$library" > "$metadata/elf.txt"
"$toolchain/llvm-nm" --dynamic --defined-only "$library" > "$metadata/exports.txt"
grep -Eq "Class:[[:space:]]+${class}[[:space:]]*$" "$metadata/elf.txt"
grep -Eq "Machine:[[:space:]]+${machine}[[:space:]]*$" "$metadata/elf.txt"
grep -Eq 'Type:[[:space:]]+DYN' "$metadata/elf.txt"
# Android 15+ 16 KiB pages require compatible LOAD alignment on the 64-bit ABIs.
mapfile -t segments < <(awk '$1 == "LOAD" {print $NF}' "$metadata/elf.txt")
test "${#segments[@]}" -gt 0
for segment in "${segments[@]}"; do
    if (( segment < alignment )); then
        echo "$abi LOAD segment alignment $segment is below $alignment" >&2
        exit 1
    fi
done
for symbol in nativeCreate nativeEncode nativeFinish nativeClose; do
    grep -Eq "[[:space:]]Java_us_shandian_giga_postprocessing_${encoder}_${symbol}$" "$metadata/exports.txt"
done
if grep -Eq '[[:space:]]lame_' "$metadata/exports.txt"; then
    echo 'Unexpected exported LAME implementation symbol' >&2
    exit 1
fi
sha256sum "$library" | awk '{print $1}' > "$metadata/library-sha256.txt"
printf '%s\n' "ABI=$abi ELF=$class minimum_LOAD_alignment=$alignment" | tee "$metadata/verified.txt"
