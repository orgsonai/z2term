#!/bin/bash
# 段階 0 の「落とし穴」の確認をまとめて走らせ、結果を 1 つのファイルに残す。
#
#   bash run.sh
#
# 1. z2probe: SIGSYS 方式が exec・シグナル・重ねがけでどう振る舞うか
# 2. libz2probe.so: 実際のプログラム (bash・Python・Node.js・Java・git) に処理役を差し込んで動くか
set -u
DIR=${Z2BENCH_OUT:-/tmp/z2bench}
PROBE="$DIR/z2probe"
LIB="$DIR/libz2probe.so"
for f in "$PROBE" "$LIB"; do
    if [ ! -e "$f" ]; then
        echo "$f がありません。先に engine/bench/build.sh を実行してください" >&2
        exit 2
    fi
done
RESULTS="$DIR/results"
mkdir -p "$RESULTS"
OUT="$RESULTS/probe-$(date +%Y%m%d-%H%M%S).txt"
GIT_DIR_PROBE=${Z2BENCH_GIT_DIR:-/root/tmp/13_Zero-to-Ship/app_project/05_z2term}

# 1 つのコマンドを、処理役を差し込んで動かす。終了の仕方と、捕まえた回数を出す。
try() {
    local trap=$1 name=$2; shift 2
    local log rc
    # ⚠ 注入は目的のコマンドにだけ (timeout に入れると、timeout が exec した先で落ちる)
    # ⚠ 標準入力は /dev/null に (timeout は目的のコマンドを端末の前面に置かないので、
    #   端末を触るプログラム (node など) が止められて時間切れになる)
    log=$(timeout 180 env LD_PRELOAD="$LIB" Z2PROBE_TRAP="$trap" Z2PROBE_VERBOSE=1 "$@" 2>&1 >/dev/null </dev/null)
    rc=$?
    local counts
    counts=$(printf '%s\n' "$log" | grep '^z2probe:' | head -3 | tr '\n' ' ')
    local state
    if [ $rc -eq 0 ]; then state="動いた"
    elif [ $rc -eq 124 ]; then state="時間切れ"
    elif [ $rc -gt 128 ]; then state="シグナル $((rc - 128)) で終了"
    else state="終了コード $rc"
    fi
    printf '  %-12s %-10s %s\n' "$name" "$state" "$counts"
    if [ $rc -ne 0 ]; then
        printf '%s\n' "$log" | grep -v '^z2probe:' | head -3 | sed 's/^/      | /'
    fi
}

echo "確認中です (結果は終わってからまとめて表示します)…" >&2
{
    echo "# z2probe 結果"
    echo "日時: $(date '+%Y-%m-%d %H:%M:%S %z')"
    echo "カーネル: $(uname -srm)"
    command -v z2version >/dev/null && echo "z2term: $(z2version --short 2>&1)"
    echo
    echo "## 1. SIGSYS 方式の振る舞い"
    "$PROBE"
    echo
    echo "## 2. 実際のプログラムに処理役を差し込む"
    for trap in getcwd,getppid getcwd,getppid,newfstatat,statx,faccessat openat; do
        echo "### 捕まえる syscall: $trap"
        try "$trap" bash     bash -c 'echo $PPID; pwd; echo *'
        try "$trap" bash+子  bash -c 'echo $PPID; ls / | wc -l'
        try "$trap" py-thread python3 -c 'import os, threading; r = []; t = threading.Thread(target=lambda: r.append(os.getcwd())); t.start(); t.join(); print(r)'
        try "$trap" py-fork  python3 -c 'import os; c = os.fork()
if c == 0: os._exit(0 if os.getcwd() else 1)
_, st = os.waitpid(c, 0); raise SystemExit(st)'
        try "$trap" python3  python3 -c 'import os, json; print(os.getcwd(), os.getppid(), len(os.listdir("/usr/lib")))'
        try "$trap" node     node -e 'const fs = require("fs"); console.log(process.cwd(), process.ppid, fs.readdirSync("/usr/lib").length)'
        try "$trap" java     java -version
        if [ -d "$GIT_DIR_PROBE/.git" ]; then
            try "$trap" git  git -C "$GIT_DIR_PROBE" status --porcelain
        fi
        echo
    done
    echo "※ 子プロセスを exec するもの (bash+子 など) は、exec の後で処理役が消えて落ちるはず (自前ローダーが要る根拠)"
    echo "※ 守り (SIGSYS をブロックさせない) を外した比較: Z2PROBE_GUARD=0 bash run.sh"
} > "$OUT" 2>&1
# tee に通さない (z2root 上で tee が終わらなかったため。engine/bench/run.sh と同じ)

cat "$OUT"
echo
echo "結果: $OUT"
