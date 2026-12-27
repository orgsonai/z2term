#!/usr/bin/env bash
# x86_64 の Android 向けの補助部品を NDK clang で作り、app/src/main/jniLibs/x86_64/ に置く。
# z2root は aarch64 専用なので作らない (x86_64 の実行エンジンは z2k だけ)。z2k は scripts/build-z2k.sh が作る。
# PC の上だけで使う (./gradlew … -Pz2.abi=x86_64 が呼ぶ)。
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
CPP="${ROOT}/app/src/main/cpp"
OUT="${ROOT}/app/src/main/jniLibs/x86_64"
: "${ANDROID_NDK_HOME:?ANDROID_NDK_HOME に NDK の場所を指定してください}"
case "$(uname -s)" in Darwin) TAG=darwin-x86_64 ;; *) TAG=linux-x86_64 ;; esac
CC="${ANDROID_NDK_HOME}/toolchains/llvm/prebuilt/${TAG}/bin/clang"
FLAGS=(--target=x86_64-linux-android29 -O2 -Wall -Wextra -Wl,-z,max-page-size=16384)
mkdir -p "${OUT}"
for n in accept glycin usb; do
    "${CC}" "${FLAGS[@]}" -shared -nostdlib -fPIC -Wl,-soname,libz2${n}.so \
        -o "${OUT}/libz2${n}.so" "${CPP}/z2${n}/z2${n}.c"
done
for n in attach disk android; do
    "${CC}" "${FLAGS[@]}" -std=c11 -static -o "${OUT}/libz2${n}.so" "${CPP}/z2${n}/z2${n}.c"
done
echo "[ok] wrote ${OUT}"
