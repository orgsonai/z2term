#!/bin/bash
# 段階 0 の測定をまとめて走らせ、結果を 1 つのファイルに残す。
#
#   bash run.sh <名札> [--long]   例: bash run.sh z2root
#   --long を付けると 100 万回の測定も行う (z2root では 15 分ほどかかる)。付けなければ 5 分ほど。
#
# 名札は「どのエンジンで測ったか」。今は z2root のタブで測る。
# ネイティブの基準は z2root が捕まえない syscall (getppid) で取る (root 端末でなくてよい)。
# 測る前に: 充電を外す・画面は点けたまま・他のアプリを閉じる・端末が冷えてから。
set -u
LABEL=${1:-}
LONG=${2:-}
if [ -z "$LABEL" ]; then
    echo "使い方: bash run.sh <名札>   (例: z2root)" >&2
    exit 2
fi
BIN=${Z2BENCH_BIN:-/tmp/z2bench/z2bench}
if [ ! -x "$BIN" ]; then
    echo "$BIN がありません。先に build.sh を実行してください" >&2
    exit 2
fi
RESULTS=${Z2BENCH_RESULTS:-/tmp/z2bench/results}
mkdir -p "$RESULTS"
OUT="$RESULTS/$LABEL-$(date +%Y%m%d-%H%M%S).txt"
GIT_DIR_BENCH=${Z2BENCH_GIT_DIR:-/root/tmp/13_Zero-to-Ship/app_project/05_z2term}
REPS=${Z2BENCH_REPS:-5}

# 実プログラムの所要時間 (ミリ秒)。外部コマンドを起こさずに測るため EPOCHREALTIME を使う。
us_now() { local t=${EPOCHREALTIME/./}; echo "$t"; }
timeit() {
    local name=$1; shift
    local vals=() i s e
    "$@" >/dev/null 2>&1  # ならし
    for ((i = 0; i < REPS; i++)); do
        s=$(us_now)
        "$@" >/dev/null 2>&1
        e=$(us_now)
        vals+=($(( (e - s) / 1000 )))
    done
    local sorted
    sorted=$(printf '%s\n' "${vals[@]}" | sort -n | tr '\n' ' ')
    local med
    med=$(printf '%s\n' "${vals[@]}" | sort -n | sed -n "$(( REPS / 2 + 1 ))p")
    printf '%-14s\t中央値 %s ms\t(各回: %s)\n' "$name" "$med" "$sorted"
}

echo "測定中です (結果は終わってからまとめて表示します)…" >&2
{
    echo "# z2bench 結果"
    echo "名札: $LABEL"
    echo "日時: $(date '+%Y-%m-%d %H:%M:%S %z')"
    echo "カーネル: $(uname -srm)"
    echo "ページ: $(getconf PAGESIZE) バイト / CPU: $(nproc) 個"
    command -v z2version >/dev/null && echo "z2term: $(z2version --short 2>&1)"
    command -v z2-battery >/dev/null && echo "電池: $(z2-battery 2>&1)"
    for z in /sys/class/thermal/thermal_zone0 /sys/class/thermal/thermal_zone1; do
        [ -r "$z/temp" ] && echo "温度 $(cat "$z/type" 2>/dev/null): $(cat "$z/temp")"
    done
    grep -E '^(TracerPid|Seccomp|Seccomp_filters|NoNewPrivs):' /proc/self/status
    echo

    echo "## syscall (1 万回 × 7)"
    "$BIN" -n 10000 -r 7
    echo
    if [ "$LONG" = "--long" ]; then
        echo "## syscall (100 万回 × 3)"
        "$BIN" -n 1000000 -r 3 getppid getppid.filter getppid.sigsys getppid.forward getcwd getcwd.sigsys open_close open_close.sigsys
        echo
    fi

    echo "## 実プログラム (各 $REPS 回)"
    timeit sh_loop     bash -c 'i=0; while [ $i -lt 20000 ]; do i=$((i+1)); done'
    timeit spawn300    bash -c 'for i in $(seq 300); do /usr/bin/true; done'
    timeit python_x10  bash -c 'for i in 1 2 3 4 5 6 7 8 9 10; do python3 -c pass; done'
    timeit python_walk python3 -c 'import os
n = 0
for r, d, f in os.walk("/usr/lib"):
    for x in f:
        try: os.lstat(os.path.join(r, x)); n += 1
        except OSError: pass
print(n)'
    timeit find_usr    find /usr/lib -type f
    command -v pacman >/dev/null && timeit pacman_Qi pacman -Qi
    if [ -d "$GIT_DIR_BENCH/.git" ]; then
        timeit git_status git -C "$GIT_DIR_BENCH" status --porcelain
    else
        echo "git_status    (省略: $GIT_DIR_BENCH が無い)"
    fi
} > "$OUT" 2>&1
# ⚠ tee に通さない: z2root の上で `{ ...; } | tee` が全部書き終えた後も tee が終わらず、
# ファイルも 0 バイトのままだった (2026-11-24)。いったんファイルへ書いてから見せる。

cat "$OUT"
echo
echo "結果: $OUT"
