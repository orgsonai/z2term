#!/bin/bash
# 段階 0 の測定・確認プログラムをビルドする (ゲストの OS の C コンパイラを使う)。
# できたものは /tmp/z2bench/ に置く (リポジトリの中には何も作らない)。
#   z2bench         速さの測定 (engine/bench/run.sh)
#   z2probe         落とし穴の確認 (engine/probe/run.sh)
#   libz2probe.so   実際のプログラムに処理役を差し込む注入ライブラリ (同上)
set -eu
HERE=$(cd "$(dirname "$0")" && pwd)
PROBE_SRC="$HERE/../probe"
OUT=${Z2BENCH_OUT:-/tmp/z2bench}
mkdir -p "$OUT"
CC=${CC:-cc}
"$CC" -O2 -Wall -Wextra -pthread -o "$OUT/z2bench" "$HERE/z2bench.c"
"$CC" -O2 -Wall -Wextra -pthread -o "$OUT/z2probe" "$PROBE_SRC/z2probe.c"
"$CC" -O2 -Wall -Wextra -fPIC -shared -o "$OUT/libz2probe.so" "$PROBE_SRC/libz2probe.c"
echo "できました: $OUT/z2bench $OUT/z2probe $OUT/libz2probe.so"
