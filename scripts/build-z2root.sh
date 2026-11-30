#!/usr/bin/env bash
# z2term 自前 ptrace エンジン (z2root) を Android NDK でクロスビルドし、
# app/src/main/jniLibs/<abi>/libz2root.so に PIE 実行ファイルとして配置する。
#
# 背景: FOSS フェーズ2 (99_private/HANDOFF/z2term/FOSS-PURE-HANDOFF.md §5)。proot/talloc を自前コードに
# ソースから再現可能なz2rootエンジンを生成する。
# 「jniLibs に lib*.so 名で実行バイナリを置く」方式に揃える (Android API29+ は
# nativeLibraryDir からの execve のみ許可されるため、self-built でも同梱が必要)。
#
# 対応: aarch64 (arm64-v8a) のみ。armeabi-v7a は当面非対象 (既存方針どおり)。
#
# 使い方:
#   ANDROID_NDK_HOME=/path/to/ndk bash scripts/build-z2root.sh
#   (NDK / ANDROID_NDK / ANDROID_NDK_ROOT のいずれでも可)
#
# 環境変数:
#   ANDROID_NDK_HOME    NDK ルート (必須。未設定なら NDK/ANDROID_NDK/ANDROID_NDK_ROOT を探索)
#   Z2ROOT_API          ターゲット API レベル (既定: 29)

set -euo pipefail

PROJECT_ROOT="$(cd "$(dirname "$0")/.." && pwd)"
SRC="${PROJECT_ROOT}/app/src/main/cpp/z2root/z2root.c"
JNI_DIR="${PROJECT_ROOT}/app/src/main/jniLibs"
API="${Z2ROOT_API:-29}"

[[ -f "${SRC}" ]] || { echo "ERROR: source not found: ${SRC}" >&2; exit 1; }

# NDK ルートを解決。明示 env を最優先し、無ければ Gradle/AGP と同じ場所
# (local.properties の sdk.dir + ndk.version / ANDROID_HOME 配下の ndk) を自動発見する。
# これにより Gradle の buildZ2rootNative タスクが env 未指定でも解決できる
# (= git pull だけで .so がソースと乖離する stale 事故を防ぐ自動化の土台)。
NDK="${ANDROID_NDK_HOME:-${NDK:-${ANDROID_NDK:-${ANDROID_NDK_ROOT:-}}}}"

# local.properties から sdk.dir / ndk.version を拾うヘルパ。
LOCAL_PROPS="${PROJECT_ROOT}/local.properties"
prop() { [[ -f "${LOCAL_PROPS}" ]] && sed -n "s/^$1=//p" "${LOCAL_PROPS}" | head -n1 | tr -d '\r'; }

if [[ -z "${NDK}" ]]; then
    SDK_DIR="$(prop sdk.dir)"
    SDK_DIR="${SDK_DIR:-${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}}"
    NDK_VER="$(prop ndk.version)"
    if [[ -n "${SDK_DIR}" && -n "${NDK_VER}" && -d "${SDK_DIR}/ndk/${NDK_VER}" ]]; then
        NDK="${SDK_DIR}/ndk/${NDK_VER}"
    elif [[ -n "${SDK_DIR}" && -d "${SDK_DIR}/ndk" ]]; then
        # ndk.version 未指定(PC 既定)時は最新の NDK を選ぶ。
        NDK="$(ls -d "${SDK_DIR}"/ndk/*/ 2>/dev/null | sort -V | tail -n1)"
        NDK="${NDK%/}"
    fi
fi

# termux-ndk 等は android-ndk-rNN サブディレクトリを噛ませる構成があるため吸収する。
if [[ -n "${NDK}" && ! -d "${NDK}/toolchains" ]]; then
    sub="$(ls -d "${NDK}"/android-ndk-*/ 2>/dev/null | head -n1)"
    [[ -n "${sub}" ]] && NDK="${sub%/}"
fi

[[ -n "${NDK}" ]] || { echo "ERROR: NDK パス未設定 (ANDROID_NDK_HOME を指定するか local.properties に sdk.dir/ndk.version を書く)" >&2; exit 1; }
[[ -d "${NDK}" ]] || { echo "ERROR: NDK ディレクトリが無い: ${NDK}" >&2; exit 1; }

# ホスト tag (clang prebuilt の配置先) を判定。
case "$(uname -s)" in
    Linux)  HOST_TAG="linux-x86_64" ;;
    Darwin) HOST_TAG="darwin-x86_64" ;;
    *)      echo "ERROR: 未対応ホスト OS: $(uname -s)" >&2; exit 1 ;;
esac

TOOLCHAIN="${NDK}/toolchains/llvm/prebuilt/${HOST_TAG}"
CC="${TOOLCHAIN}/bin/aarch64-linux-android${API}-clang"
[[ -x "${CC}" ]] || { echo "ERROR: clang が無い: ${CC}" >&2; exit 1; }

# --- オンデバイス(z2term)自己ホストビルドのためのフォールバック判定 ----------------
# NDK の clang(clang-21)は静的 ELF。z2root エンジン配下の自前 loader は app data 配下の
# 静的バイナリを map できる一方、NDK clang を exec すると loader が ENOENT を返す環境がある
# (= z2term 上でのセルフビルド)。その場合は exec 可能な rootfs の動的 clang(clang-22 等)を
# クロスコンパイラとして使い、NDK の sysroot/静的ライブラリへ向けて GNU ld で手動リンクする。
# NDK clang が正常に動く PC ビルドでは下の probe を通過し従来どおり NDK ツールチェーンを使う
# (= PC の挙動は不変)。probe は exit code では判定できない(loader エラーでも 0 を返す例がある)
# ため、--version 出力に "clang version" を含むかで判定する。
FALLBACK=0
if ! "${CC}" --version 2>/dev/null | grep -q 'clang version'; then
    FALLBACK=1
    echo "[info] NDK clang が exec 不可 → rootfs clang + GNU ld フォールバックを使用" >&2
    SYSROOT="${TOOLCHAIN}/sysroot"
    LIBDIR="${SYSROOT}/usr/lib/aarch64-linux-android"
    [[ -d "${LIBDIR}/${API}" ]] || { echo "ERROR: sysroot が無い: ${LIBDIR}/${API}" >&2; exit 1; }
    SYS_CC="${Z2ROOT_HOST_CC:-$(command -v clang || command -v clang-22 || true)}"
    [[ -n "${SYS_CC}" ]] || { echo "ERROR: フォールバック用の system clang が見つからない (Z2ROOT_HOST_CC で指定可)" >&2; exit 1; }
    SYS_LD="${Z2ROOT_HOST_LD:-$(command -v ld.lld || command -v ld || true)}"
    [[ -n "${SYS_LD}" ]] || { echo "ERROR: フォールバック用の linker(ld)が見つからない (Z2ROOT_HOST_LD で指定可)" >&2; exit 1; }
    BUILTINS="$(ls "${TOOLCHAIN}"/lib/clang/*/lib/linux/libclang_rt.builtins-aarch64-android.a 2>/dev/null | sort -V | tail -n1)"
    [[ -n "${BUILTINS}" ]] || { echo "ERROR: libclang_rt.builtins-aarch64-android.a が無い" >&2; exit 1; }
    STRIP="${Z2ROOT_HOST_STRIP:-$(command -v llvm-strip || command -v strip || true)}"
    echo "[info]   SYS_CC=${SYS_CC}" >&2
    echo "[info]   SYS_LD=${SYS_LD}" >&2
fi

OUT_DIR="${JNI_DIR}/arm64-v8a"
mkdir -p "${OUT_DIR}"
OUT="${OUT_DIR}/libz2root.so"
# 16KB ページの機種 (Android 15 以降) でも読み込めるよう、区切りを 16KiB にそろえる (NDK clang の経路。
# 4KiB の機種でもそのまま動く。1.0.241)
PAGE16K="-Wl,-z,max-page-size=16384"

echo "[info] building z2root (aarch64, API ${API}) ..."
# -static (非PIE ET_EXEC) 必須: --loader モード(自前 ELF ローダ)では本バイナリ自体が
# ローダ子として ptrace 配下で起動するが、動的リンクだと bionic リンカの /proc/self/exe
# 解決がトレーサのパス変換に壊され SIGABRT する。静的化して bionic リンカ自体を無くすことで回避。
# なお bionic の -static-pie は NDK r28c では C ランタイムの自己再配置が main 到達前に
# SIGSEGV する(実機 ZY32LNFX2B で確認)。非PIE の -static は健全に起動するため -static を使う。
#
# IMAGE_BASE=4GB: ローダの固定ロードアドレスを既定の 0x200000 から 4GB へ退避する。
# --loader/--loader-exec はゲスト ET_EXEC(非PIE)を本体の固定 p_vaddr へ MAP_FIXED で
# 貼るが、ゲストのベースがローダ自身の像(既定 0x200000〜)と重なると、貼った瞬間に
# ローダの実行中コード/データを上書きして即 SIGSEGV する。低位 ET_EXEC ゲスト(例: musl
# ld.so 経由の大型 musl 本体。ベース ~0x200000・数百 MB)で必ず衝突する。ローダを 4GB へ
# 逃がすと低位ゲスト全域(数百 MB)と重ならず、ゲストの brk もローダ手前まで伸ばせる。
IMAGE_BASE=0x100000000
#
# -e z2_entry: エントリを z2root.c の z2_entry にする。libc の初期化より前に、exec 直後の
# シグナル設定を控えるため (libc が無視に変えた分をゲストへ引き継がせない)。控えた後は
# 本来の _start へ進む。
if [[ "${FALLBACK}" == "1" ]]; then
    # rootfs clang でオブジェクトのみ生成(clang ドライバの自動リンクは lld 専用フラグ
    # --use-android-relr-tags 等を渡し GNU ld が拒否するため使わない)→ GNU ld で手動リンク。
    "${SYS_CC}" --target=aarch64-linux-android${API} --sysroot="${SYSROOT}" \
        -std=c11 -O2 -Wall -Wextra -c "${SRC}" -o "${OUT}.o"
    "${SYS_LD}" -EL -static -no-pie --image-base="${IMAGE_BASE}" -e z2_entry \
        --hash-style=gnu -z noexecstack -z max-page-size=16384 \
        -o "${OUT}" \
        "${LIBDIR}/${API}/crtbegin_static.o" \
        "${OUT}.o" \
        -L"${LIBDIR}/${API}" -L"${LIBDIR}" \
        --start-group -lc -lm -ldl --end-group \
        "${BUILTINS}" \
        "${LIBDIR}/${API}/crtend_android.o"
    rm -f "${OUT}.o"
    [[ -n "${STRIP}" ]] && "${STRIP}" "${OUT}" || true
else
    "${CC}" \
        -std=c11 -O2 -Wall -Wextra \
        -static -Wl,--image-base="${IMAGE_BASE}" -Wl,-e,z2_entry "${PAGE16K}" \
        -o "${OUT}" \
        "${SRC}"
fi

chmod 0755 "${OUT}"
echo "[ok] wrote ${OUT}"
file "${OUT}" 2>/dev/null || true

# --- accept→accept4 LD_PRELOAD シム (libz2accept.so) ---------------------------
# Android の untrusted_app seccomp は accept(202) を禁止(bionic は accept4 を使う)するため、
# musl 製サーバ(Alpine の Xvnc / dropbear 等)の accept が SIGSYS で弾かれ GUI/SSH が接続を
# 受けられない。z2root 起動時に LD_PRELOAD し accept を accept4(...,0) へ橋渡しする極小シム。
# libc 非依存(-nostdlib + 生 svc)で musl/glibc どちらにも効く。詳細は z2accept.c 冒頭。
SHIM_SRC="${PROJECT_ROOT}/app/src/main/cpp/z2accept/z2accept.c"
SHIM_OUT="${OUT_DIR}/libz2accept.so"
echo "[info] building z2accept shim (aarch64, API ${API}) ..."
if [[ "${FALLBACK}" == "1" ]]; then
    "${SYS_CC}" --target=aarch64-linux-android${API} --sysroot="${SYSROOT}" \
        -fPIC -O2 -Wall -c "${SHIM_SRC}" -o "${SHIM_OUT}.o"
    # -nostdlib 相当 = crt なしの素の共有オブジェクト。max-page-size を明示しないと
    # GNU ld 既定(64KiB)で実体わずかなシムが 64KiB に膨らむ。16KB ページの機種でも読み込めるよう
    # 16KiB にする (4KiB の機種でもそのまま動く。1.0.241)。
    "${SYS_LD}" -EL -shared -soname libz2accept.so --hash-style=gnu -z noexecstack \
        -z max-page-size=16384 \
        -o "${SHIM_OUT}" "${SHIM_OUT}.o"
    rm -f "${SHIM_OUT}.o"
    [[ -n "${STRIP}" ]] && "${STRIP}" "${SHIM_OUT}" || true
else
    "${CC}" \
        -shared -nostdlib -fPIC -O2 -Wall \
        -Wl,-soname,libz2accept.so "${PAGE16K}" \
        -o "${SHIM_OUT}" \
        "${SHIM_SRC}"
fi
chmod 0644 "${SHIM_OUT}"
echo "[ok] wrote ${SHIM_OUT}"
file "${SHIM_OUT}" 2>/dev/null || true

# --- gThumb / glycin 互換シム (libz2glycin.so) -------------------------------
# gdk-pixbuf に「外側で sandbox 済み」と伝え、Android app sandbox 内で失敗する
# bubblewrap の入れ子 namespace を gThumb だけ回避する。詳細は z2glycin.c 冒頭。
GLYCIN_SRC="${PROJECT_ROOT}/app/src/main/cpp/z2glycin/z2glycin.c"
GLYCIN_OUT="${OUT_DIR}/libz2glycin.so"
echo "[info] building z2glycin shim (aarch64, API ${API}) ..."
if [[ "${FALLBACK}" == "1" ]]; then
    "${SYS_CC}" --target=aarch64-linux-android${API} --sysroot="${SYSROOT}" \
        -fPIC -O2 -Wall -Wextra -c "${GLYCIN_SRC}" -o "${GLYCIN_OUT}.o"
    "${SYS_LD}" -EL -shared -soname libz2glycin.so --hash-style=gnu -z noexecstack \
        -z max-page-size=16384 \
        -o "${GLYCIN_OUT}" "${GLYCIN_OUT}.o"
    rm -f "${GLYCIN_OUT}.o"
    [[ -n "${STRIP}" ]] && "${STRIP}" "${GLYCIN_OUT}" || true
else
    "${CC}" \
        -shared -nostdlib -fPIC -O2 -Wall -Wextra \
        -Wl,-soname,libz2glycin.so "${PAGE16K}" \
        -o "${GLYCIN_OUT}" \
        "${GLYCIN_SRC}"
fi
chmod 0644 "${GLYCIN_OUT}"
echo "[ok] wrote ${GLYCIN_OUT}"
file "${GLYCIN_OUT}" 2>/dev/null || true

# --- Android USB Host fd シム (libz2usb.so) ----------------------------------
# /dev/bus/usb/... の open/openat だけを横取りし、アプリが UsbManager で開いた fd を
# abstract Unix socket + SCM_RIGHTS で受け取る。libc 非依存なので musl/glibc の両方へ載る。
USB_SRC="${PROJECT_ROOT}/app/src/main/cpp/z2usb/z2usb.c"
USB_OUT="${OUT_DIR}/libz2usb.so"
echo "[info] building z2usb shim (aarch64, API ${API}) ..."
if [[ "${FALLBACK}" == "1" ]]; then
    "${SYS_CC}" --target=aarch64-linux-android${API} --sysroot="${SYSROOT}" \
        -fPIC -O2 -Wall -Wextra -c "${USB_SRC}" -o "${USB_OUT}.o"
    "${SYS_LD}" -EL -shared -soname libz2usb.so --hash-style=gnu -z noexecstack \
        -z max-page-size=16384 \
        -o "${USB_OUT}" "${USB_OUT}.o"
    rm -f "${USB_OUT}.o"
    [[ -n "${STRIP}" ]] && "${STRIP}" "${USB_OUT}" || true
else
    "${CC}" \
        -shared -nostdlib -fPIC -O2 -Wall -Wextra \
        -Wl,-soname,libz2usb.so "${PAGE16K}" \
        -o "${USB_OUT}" \
        "${USB_SRC}"
fi
chmod 0644 "${USB_OUT}"
echo "[ok] wrote ${USB_OUT}"
file "${USB_OUT}" 2>/dev/null || true

# --- 繋ぐ側のネイティブ (libz2attach.so) --------------------------------------
# `z2-session attach` の実体。端末を raw にして stdin とソケットを同時に待つので /bin/sh では
# 書けない。⚠ 実行ファイルだが **lib*.so 名でしか APK 導入時に nativeLibraryDir へ展開されない**
# ので、z2root 本体と同じ流儀で libz2attach.so として置く (rootfs へは z2attach として配る)。
# -static: どの rootfs (musl/glibc) でもそのまま動かすため。
ATT_SRC="${PROJECT_ROOT}/app/src/main/cpp/z2attach/z2attach.c"
ATT_OUT="${OUT_DIR}/libz2attach.so"
echo "[info] building z2attach (aarch64, API ${API}) ..."
if [[ "${FALLBACK}" == "1" ]]; then
    "${SYS_CC}" --target=aarch64-linux-android${API} --sysroot="${SYSROOT}" \
        -std=c11 -O2 -Wall -Wextra -c "${ATT_SRC}" -o "${ATT_OUT}.o"
    "${SYS_LD}" -EL -static -no-pie --hash-style=gnu -z noexecstack -z max-page-size=16384 \
        -o "${ATT_OUT}" \
        "${LIBDIR}/${API}/crtbegin_static.o" \
        "${ATT_OUT}.o" \
        -L"${LIBDIR}/${API}" -L"${LIBDIR}" \
        --start-group -lc -lm -ldl --end-group \
        "${BUILTINS}" \
        "${LIBDIR}/${API}/crtend_android.o"
    rm -f "${ATT_OUT}.o"
    [[ -n "${STRIP}" ]] && "${STRIP}" "${ATT_OUT}" || true
else
    "${CC}" -std=c11 -O2 -Wall -Wextra -static "${PAGE16K}" -o "${ATT_OUT}" "${ATT_SRC}"
fi
chmod 0755 "${ATT_OUT}"
echo "[ok] wrote ${ATT_OUT}"
file "${ATT_OUT}" 2>/dev/null || true

# --- USB メモリを扱う z2-disk の中身 (libz2disk.so) ------------------------------
# USB メモリと自前の Bulk-Only Transport + SCSI で話し、FUSE でファイルとして見せる (z2k が FUSE の役をする)。
# z2attach と同じく実行ファイルを lib*.so 名で置く (rootfs へは /usr/local/bin/z2disk として配る)。
# -static: どの rootfs (musl/glibc) でもそのまま動かすため。usbfs の fd は Z2USB_SOCKET から自分で受け取る。
DISK_SRC="${PROJECT_ROOT}/app/src/main/cpp/z2disk/z2disk.c"
DISK_OUT="${OUT_DIR}/libz2disk.so"
echo "[info] building z2disk (aarch64, API ${API}) ..."
if [[ "${FALLBACK}" == "1" ]]; then
    "${SYS_CC}" --target=aarch64-linux-android${API} --sysroot="${SYSROOT}" \
        -std=c11 -O2 -Wall -Wextra -c "${DISK_SRC}" -o "${DISK_OUT}.o"
    "${SYS_LD}" -EL -static -no-pie --hash-style=gnu -z noexecstack -z max-page-size=16384 \
        -o "${DISK_OUT}" \
        "${LIBDIR}/${API}/crtbegin_static.o" \
        "${DISK_OUT}.o" \
        -L"${LIBDIR}/${API}" -L"${LIBDIR}" \
        --start-group -lc -lm -ldl --end-group \
        "${BUILTINS}" \
        "${LIBDIR}/${API}/crtend_android.o"
    rm -f "${DISK_OUT}.o"
    [[ -n "${STRIP}" ]] && "${STRIP}" "${DISK_OUT}" || true
else
    "${CC}" -std=c11 -O2 -Wall -Wextra -static "${PAGE16K}" -o "${DISK_OUT}" "${DISK_SRC}"
fi
chmod 0755 "${DISK_OUT}"
echo "[ok] wrote ${DISK_OUT}"
file "${DISK_OUT}" 2>/dev/null || true

# Android標準シェルのz2-*入口。APKの実行物から/system/bin/shでスクリプトを読む。
ANDROID_CMD_SRC="${PROJECT_ROOT}/app/src/main/cpp/z2android/z2android.c"
ANDROID_CMD_OUT="${OUT_DIR}/libz2android.so"
echo "[info] building z2android (aarch64, API ${API}) ..."
if [[ "${FALLBACK}" == "1" ]]; then
    "${SYS_CC}" --target=aarch64-linux-android${API} --sysroot="${SYSROOT}" \
        -std=c11 -O2 -Wall -Wextra -c "${ANDROID_CMD_SRC}" -o "${ANDROID_CMD_OUT}.o"
    "${SYS_LD}" -EL -static -no-pie --hash-style=gnu -z noexecstack -z max-page-size=16384 \
        -o "${ANDROID_CMD_OUT}" \
        "${LIBDIR}/${API}/crtbegin_static.o" \
        "${ANDROID_CMD_OUT}.o" \
        -L"${LIBDIR}/${API}" -L"${LIBDIR}" \
        --start-group -lc -lm -ldl --end-group \
        "${BUILTINS}" \
        "${LIBDIR}/${API}/crtend_android.o"
    rm -f "${ANDROID_CMD_OUT}.o"
    [[ -n "${STRIP}" ]] && "${STRIP}" "${ANDROID_CMD_OUT}" || true
else
    "${CC}" -std=c11 -O2 -Wall -Wextra -static "${PAGE16K}" -o "${ANDROID_CMD_OUT}" "${ANDROID_CMD_SRC}"
fi
chmod 0755 "${ANDROID_CMD_OUT}"
echo "[ok] wrote ${ANDROID_CMD_OUT}"
file "${ANDROID_CMD_OUT}" 2>/dev/null || true
