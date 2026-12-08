#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT_DIR"

VERIFY=false
OUTPUT_DIR="$ROOT_DIR/dist/reproducible"
GRADLE_ARGS=()
NATIVE_MP3_ABIS=()
NATIVE_MP3_TARGET=""

while [ "$#" -gt 0 ]; do
    case "$1" in
        --verify)
            VERIFY=true
            ;;
        --native-mp3-candidate)
            if [ "$#" -lt 2 ]; then
                echo "--native-mp3-candidate requires arm or x86_64" >&2
                exit 2
            fi
            case "$2" in
                arm) NATIVE_MP3_ABIS=(arm64-v8a armeabi-v7a) ;;
                x86_64) NATIVE_MP3_ABIS=(x86_64) ;;
                *) echo "Unsupported native candidate target: $2" >&2; exit 2 ;;
            esac
            NATIVE_MP3_TARGET="$2"
            shift
            ;;
        --output-dir)
            if [ "$#" -lt 2 ]; then
                echo "--output-dir requires a directory" >&2
                exit 2
            fi
            OUTPUT_DIR="$2"
            shift
            ;;
        --)
            shift
            GRADLE_ARGS+=("$@")
            break
            ;;
        -h|--help)
            echo "Usage: $0 [--verify] [--native-mp3-candidate arm|x86_64] [--output-dir DIR] [-- extra Gradle arguments]"
            exit 0
            ;;
        *)
            GRADLE_ARGS+=("$1")
            ;;
    esac
    shift
done

if [ -n "$NATIVE_MP3_TARGET" ]; then
    GRADLE_ARGS+=("-PreleaseAbi=$NATIVE_MP3_TARGET" "-PnativeMp3Candidate=true")
fi

export JAVA_TOOL_OPTIONS="${JAVA_TOOL_OPTIONS:+$JAVA_TOOL_OPTIONS }-XX:ActiveProcessorCount=1"

SOURCE_DATE_EPOCH="$(git show -s --format=%ct HEAD)"
export SOURCE_DATE_EPOCH
export TZ=UTC
export LANG=C.UTF-8
export LC_ALL=C.UTF-8

TMP_DIR="$(mktemp -d)"
trap 'rm -rf "$TMP_DIR"' EXIT

build_once() {
    local destination="$1"
    local identity_hash_mode="${2:-5}"
    local apk_paths=()

    local gradle_tasks=(clean assembleRelease)
    if [ -n "$NATIVE_MP3_TARGET" ]; then
        # clean removes app/build/generated. Generate fresh JNI inputs independently
        # for each APK, after clean and before Gradle consumes the source sets.
        ./gradlew --no-daemon --max-workers=1 --no-build-cache \
            --no-configuration-cache clean -DskipFormatKtlint "${GRADLE_ARGS[@]}"
        local abi
        for abi in "${NATIVE_MP3_ABIS[@]}"; do
            bash scripts/build-native-mp3-probe.sh "$abi" candidate
        done
        gradle_tasks=(assembleRelease)
    fi

    echo "Building with HotSpot identity-hash strategy $identity_hash_mode"
    JAVA_TOOL_OPTIONS="$JAVA_TOOL_OPTIONS -XX:+UnlockExperimentalVMOptions -XX:hashCode=$identity_hash_mode" \
    ./gradlew \
        --init-script "$ROOT_DIR/gradle/reproducible-r8.init.gradle.kts" \
        --no-daemon \
        --max-workers=1 \
        --no-build-cache \
        --no-configuration-cache \
        "${gradle_tasks[@]}" \
        --stacktrace \
        -DskipFormatKtlint \
        "${GRADLE_ARGS[@]}"

    mapfile -t apk_paths < <(find app/build/outputs/apk/release -maxdepth 1 -type f -name '*.apk' | sort)
    if [ "${#apk_paths[@]}" -ne 1 ]; then
        echo "Expected exactly one release APK, found ${#apk_paths[@]}" >&2
        exit 1
    fi
    if [ -n "$NATIVE_MP3_TARGET" ]; then
        scripts/verify-apk-abis.sh "${apk_paths[0]}" "${NATIVE_MP3_ABIS[@]}"
        local entries
        entries="$(unzip -Z1 "${apk_paths[0]}")"
        local expected_abi
        for expected_abi in "${NATIVE_MP3_ABIS[@]}"; do
            grep -Fx "lib/$expected_abi/libwizestream_mp3.so" <<< "$entries"
            unzip -p "${apk_paths[0]}" "lib/$expected_abi/libwizestream_mp3.so" \
                | sha256sum | awk -v abi="$expected_abi" '{print abi, $1}' \
                >> "$destination.native-sha256"
        done
        grep -Fx 'assets/native-mp3/LAME-COPYING.txt' <<< "$entries"
        grep -Fx 'assets/native-mp3/source.txt' <<< "$entries"
        if grep -q 'libwizestream_mp3_probe.so' <<< "$entries"; then
            echo "Unexpected test-only MP3 probe in release" >&2
            exit 1
        fi
    fi
    cp "${apk_paths[0]}" "$destination"
}

mkdir -p "$OUTPUT_DIR"

if [ "$VERIFY" = true ]; then
    build_once "$TMP_DIR/first.apk"
    # Sequential identity hashes exercise a different IdentityHashMap iteration order
    # without the severe collision cost of HotSpot's constant-hash strategy (2).
    build_once "$TMP_DIR/second.apk" 3

    if [ -n "$NATIVE_MP3_TARGET" ]; then
        cp "$TMP_DIR/first.apk.native-sha256" "$OUTPUT_DIR/first-native-sha256.txt"
        cp "$TMP_DIR/second.apk.native-sha256" "$OUTPUT_DIR/second-native-sha256.txt"
        diff -u "$OUTPUT_DIR/first-native-sha256.txt" "$OUTPUT_DIR/second-native-sha256.txt"
    fi

    FIRST_SHA256="$(sha256sum "$TMP_DIR/first.apk" | cut -d ' ' -f 1)"
    SECOND_SHA256="$(sha256sum "$TMP_DIR/second.apk" | cut -d ' ' -f 1)"

    if [ "$FIRST_SHA256" != "$SECOND_SHA256" ]; then
        cp "$TMP_DIR/first.apk" "$OUTPUT_DIR/first.apk"
        cp "$TMP_DIR/second.apk" "$OUTPUT_DIR/second.apk"
        printf 'Non-reproducible release APKs:\n  first  %s\n  second %s\n' \
            "$FIRST_SHA256" "$SECOND_SHA256" >&2
        exit 1
    fi

    cp "$TMP_DIR/second.apk" "$OUTPUT_DIR/release.apk"
    printf '%s  release.apk\n' "$SECOND_SHA256" > "$OUTPUT_DIR/SHA256SUMS"
    printf 'Matching release APKs with identity-hash strategies 5 and 3: %s\n' "$SECOND_SHA256"
else
    build_once "$OUTPUT_DIR/release.apk"
    sha256sum "$OUTPUT_DIR/release.apk" | sed 's# .*/#  #' > "$OUTPUT_DIR/SHA256SUMS"
    cat "$OUTPUT_DIR/SHA256SUMS"
fi
