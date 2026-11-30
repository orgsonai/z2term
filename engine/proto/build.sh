#!/bin/bash
# z2k (試作ローダー) をビルドする。できたものは /tmp/z2bench/z2k に置く。
# C ライブラリを使わず、固定の番地に置く (理由は z2k.c の先頭)。
set -eu
HERE=$(cd "$(dirname "$0")" && pwd)
OUT=${Z2BENCH_OUT:-/tmp/z2bench}
mkdir -p "$OUT"
CC=${CC:-cc}
"$CC" -O2 -Wall -Wextra -ffixed-x28 -ffreestanding -fno-stack-protector -fno-builtin -mno-outline-atomics -fno-pie -no-pie \
    -nostdlib -static -Wl,-Ttext-segment=0x5a00000000 -Wl,--build-id=none -Wl,-z,max-page-size=16384 \
    -o "$OUT/z2k" "$HERE/z2k.c"
echo "できました: $OUT/z2k"
