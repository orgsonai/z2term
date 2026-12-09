#!/bin/bash
# z2k (試作ローダー) をビルドする。できたものは /tmp/z2bench/z2k に置く。
# C ライブラリを使わず、固定の番地に置く (理由は z2k.c の先頭)。
# aarch64 と x86_64 に対応する。CPU は使うコンパイラの作る先 (cc -dumpmachine) で決まる。
#   CC=x86_64-linux-gnu-gcc bash build.sh   # 別の CPU 向けに作るとき
set -eu
HERE=$(cd "$(dirname "$0")" && pwd)
OUT=${Z2BENCH_OUT:-/tmp/z2bench}
mkdir -p "$OUT"
CC=${CC:-cc}
case "$("$CC" -dumpmachine)" in
    aarch64*)
        # -ffixed-x28: cgo なしの Go が x28 を goroutine (g) に使う (scripts/build-z2k.sh の説明)
        ARCH_FLAGS="-ffixed-x28 -mno-outline-atomics" ;;
    x86_64*)
        # x86_64 の Go はシグナルの入口で g を TLS から読み直すので、空けておくレジスタは無い。
        # -fpie: 置く番地 (0x5a00000000) が 2GB より上なので、番地を 32 ビットで埋め込む普通の作り方では
        #   リンクできない。命令の位置からの相対で指す形にする (リンクは -no-pie の固定番地のまま)
        # -fcf-protection=none: C ライブラリが無く shadow stack を自分で有効にしないので、その印を付けない
        ARCH_FLAGS="-fpie -fcf-protection=none" ;;
    *) echo "z2k は aarch64 と x86_64 だけ ($("$CC" -dumpmachine))" >&2; exit 1 ;;
esac
# $ARCH_FLAGS は -fno-pie より後ろに置く (x86_64 の -fpie が前にあると -fno-pie に打ち消され、リンクで
# 「relocation truncated to fit」になる)
"$CC" -O2 -Wall -Wextra -ffreestanding -fno-stack-protector -fno-builtin -fno-pie -no-pie $ARCH_FLAGS \
    -nostdlib -static -Wl,-Ttext-segment=0x5a00000000 -Wl,--build-id=none -Wl,-z,max-page-size=16384 \
    -o "$OUT/z2k" "$HERE/z2k.c"
echo "できました: $OUT/z2k"
