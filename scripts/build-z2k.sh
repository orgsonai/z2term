#!/usr/bin/env bash
# 新エンジンの試作 z2k (engine/proto/z2k.c) を NDK clang でビルドし、
# app/src/main/jniLibs/arm64-v8a/libz2k.so に置く (nativeLibraryDir から直接 exec するため)。
#
# z2k は C ライブラリを使わない (-nostdlib・-ffreestanding) ので、bionic とはリンクしない。
# 固定の番地 (0x5a00000000) に置く静的な実行ファイル (ET_EXEC) にする。理由は z2k.c の先頭。
#
# ⚠ z2root のビルド (build-z2root.sh) とは分けてある。あちらは Linux なら x86 版の NDK clang を
#   選ぶため、スマホの上では rootfs の clang が要る。z2k は CPU に合った NDK clang を選ぶ。
#
#   ANDROID_NDK_HOME=/path/to/ndk bash scripts/build-z2k.sh
set -euo pipefail

PROJECT_ROOT="$(cd "$(dirname "$0")/.." && pwd)"
SRC="${PROJECT_ROOT}/engine/proto/z2k.c"
# Z2_ABI=x86_64 で x86_64 の Android 向け (既定は arm64-v8a)
ABI="${Z2_ABI:-arm64-v8a}"
OUT_DIR="${Z2K_OUT_DIR:-${PROJECT_ROOT}/app/src/main/jniLibs/${ABI}}"
OUT="${OUT_DIR}/libz2k.so"
API="${Z2K_API:-29}"

[[ -f "${SRC}" ]] || { echo "ERROR: source not found: ${SRC}" >&2; exit 1; }

NDK="${ANDROID_NDK_HOME:-${NDK:-${ANDROID_NDK:-${ANDROID_NDK_ROOT:-}}}}"
LOCAL_PROPS="${PROJECT_ROOT}/local.properties"
prop() { [[ -f "${LOCAL_PROPS}" ]] && sed -n "s/^$1=//p" "${LOCAL_PROPS}" | head -n1 | tr -d '\r'; }
if [[ -z "${NDK}" ]]; then
    SDK_DIR="$(prop sdk.dir)"
    SDK_DIR="${SDK_DIR:-${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}}"
    NDK_VER="$(prop ndk.version)"
    if [[ -n "${SDK_DIR}" && -n "${NDK_VER}" && -d "${SDK_DIR}/ndk/${NDK_VER}" ]]; then
        NDK="${SDK_DIR}/ndk/${NDK_VER}"
    elif [[ -n "${SDK_DIR}" && -d "${SDK_DIR}/ndk" ]]; then
        NDK="$(ls -d "${SDK_DIR}"/ndk/*/ 2>/dev/null | sort -V | tail -n1)"
        NDK="${NDK%/}"
    fi
fi
[[ -n "${NDK}" && -d "${NDK}" ]] || { echo "ERROR: NDK が見つからない (ANDROID_NDK_HOME か local.properties の sdk.dir/ndk.version)" >&2; exit 1; }

# CPU に合った NDK clang を選ぶ (スマホの上は linux-aarch64、PC と CI は linux-x86_64)
case "$(uname -s)-$(uname -m)" in
    Linux-aarch64|Linux-arm64) HOST_TAGS="linux-aarch64 linux-x86_64" ;;
    Linux-*)                   HOST_TAGS="linux-x86_64" ;;
    Darwin-*)                  HOST_TAGS="darwin-x86_64" ;;
    *) echo "ERROR: 未対応ホスト: $(uname -s)-$(uname -m)" >&2; exit 1 ;;
esac
CC=""
for tag in ${HOST_TAGS}; do
    cand="${NDK}/toolchains/llvm/prebuilt/${tag}/bin/clang"
    [[ -x "${cand}" ]] || continue
    # 起動できるかで判定する (終了コードではなく出力で。z2root の上では失敗しても 0 を返す例がある)
    if "${cand}" --version 2>/dev/null | grep -q 'clang version'; then CC="${cand}"; break; fi
done
[[ -n "${CC}" ]] || { echo "ERROR: 動く NDK clang が無い (${HOST_TAGS})" >&2; exit 1; }

mkdir -p "${OUT_DIR}"
echo "[info] building z2k with ${CC}"
# max-page-size=16384: 16KB ページの機種 (Android 15 以降) でもカーネルが z2k を起こせるように
# 区切りを 16KB にそろえる。4KB の機種でもそのまま動く
# -ffixed-x28: x28 を使わない (1.0.325)。cgo なしの Go は x28 を今の goroutine (g) として持ち、シグナルの入口はそれを
# そのまま読む。z2k の処理役の途中で Go のシグナル (SIGURG など) が届くと、z2k が使っていた x28 を g と読んで落ちた
# (Docker の containerd-shim が Go の報告なしに SIGSEGV)
# x86_64 の指定の理由は engine/proto/build.sh (-fpie は -fno-pie より後ろに置く)
case "${ABI}" in
    arm64-v8a) TARGET=aarch64; ARCH_FLAGS=(-ffixed-x28 -mno-outline-atomics) ;;
    x86_64)    TARGET=x86_64;  ARCH_FLAGS=(-fpie -fcf-protection=none) ;;
    *) echo "ERROR: 未対応の ABI: ${ABI}" >&2; exit 1 ;;
esac
"${CC}" --target=${TARGET}-linux-android${API} \
    -std=gnu11 -O2 -Wall -Wextra \
    -ffreestanding -fno-stack-protector -fno-builtin -fno-pie -no-pie "${ARCH_FLAGS[@]}" \
    -nostdlib -static -fuse-ld=lld \
    -Wl,--image-base=0x5a00000000 -Wl,--build-id=none -Wl,-z,max-page-size=16384 -Wl,-z,noexecstack \
    -o "${OUT}" "${SRC}"
chmod 0755 "${OUT}"
echo "[ok] wrote ${OUT}"
file "${OUT}" 2>/dev/null || true
