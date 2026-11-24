#!/bin/bash
# z2k (試作ローダー) の確認。exec した先でも処理役が続くか、実際のプログラムが動くかを見る。
#
#   bash test.sh            結果は /tmp/z2bench/results/z2k-<日時>.txt
#
# 「PPID」の確認は --emu-ppid (getppid に 4242 を返す) を使う。exec した先でも 4242 なら、
# 処理役が exec を越えて続いている。
set -u
K=${Z2K_BIN:-/tmp/z2bench/z2k}
if [ ! -x "$K" ]; then echo "$K がありません。先に engine/proto/build.sh を実行してください" >&2; exit 2; fi
RESULTS=${Z2BENCH_RESULTS:-/tmp/z2bench/results}
mkdir -p "$RESULTS"
OUT="$RESULTS/z2k-$(date +%Y%m%d-%H%M%S).txt"
REPO=${Z2BENCH_GIT_DIR:-/root/tmp/13_Zero-to-Ship/app_project/05_z2term}
T="--trap=getcwd,newfstatat,statx,faccessat"
pass=0; fail=0

# check <名前> <期待する出力 (grep -E)> <コマンド...>
check() {
    local name=$1 want=$2; shift 2
    local out rc
    out=$(timeout 180 "$@" 2>&1 </dev/null); rc=$?
    if [ $rc -eq 0 ] && printf '%s\n' "$out" | grep -qE -- "$want"; then
        pass=$((pass + 1)); printf '  ○ %-16s %s\n' "$name" "$(printf '%s' "$out" | tail -1 | cut -c1-80)"
    else
        fail=$((fail + 1)); printf '  × %-16s rc=%s %s\n' "$name" "$rc" "$(printf '%s' "$out" | tail -3 | tr '\n' ' ' | cut -c1-160)"
    fi
}

ms() { local s=${EPOCHREALTIME/./}; "$@" >/dev/null 2>&1 </dev/null; local e=${EPOCHREALTIME/./}; echo $(( (e - s) / 1000 )); }

echo "確認中です (結果は終わってからまとめて表示します)…" >&2
{
    echo "# z2k 確認結果"
    echo "日時: $(date '+%Y-%m-%d %H:%M:%S %z')"
    command -v z2version >/dev/null && echo "z2term: $(z2version --short 2>&1)"
    echo
    echo "## exec を越えて処理役が続く (PPID=4242 なら続いている)"
    check bash-3段      '^3段目 PPID=4242$' "$K" --emu-ppid bash -c 'echo "1段目 PPID=$PPID"; bash -c "echo 2段目 PPID=\$PPID; bash -c \"echo 3段目 PPID=\\\$PPID\""'
    printf '#!/usr/bin/env bash\necho "script PPID=$PPID"\n' > /tmp/z2k-test-s.sh; chmod +x /tmp/z2k-test-s.sh
    check '#!env'      '^script PPID=4242$' "$K" --emu-ppid /tmp/z2k-test-s.sh
    printf 'echo "noshebang ok"\n' > /tmp/z2k-test-ns.sh; chmod +x /tmp/z2k-test-ns.sh
    check '#!なし'      '^noshebang ok$' "$K" bash -c /tmp/z2k-test-ns.sh
    check env-sh       '^4242$' "$K" --emu-ppid env sh -c 'echo $PPID'
    check py-子        '^4242 4242$' "$K" --emu-ppid python3 -c 'import subprocess, os; print(os.getppid(), subprocess.run(["bash", "-c", "echo $PPID"], capture_output=True, text=True).stdout.strip())'
    check node-子      '^4242 4242$' "$K" --emu-ppid node -e 'const c = require("child_process"); console.log(process.ppid, c.execSync("bash -c \"echo $PPID\"").toString().trim())'
    check 無いパス      'ENOENT|127' "$K" bash -c '/no/such/cmd; echo "rc=$?"'
    check '/proc/self/exe' '^/usr/bin/readlink$' "$K" bash -c 'readlink /proc/self/exe'
    echo
    echo "## 実際のプログラム (getcwd・stat 系を処理役で転送)"
    check パイプ        '^[0-9]+$' "$K" $T bash -c 'ls / | wc -l'
    check ループ起動    '^20$' "$K" $T bash -c 'for i in $(seq 20); do sh -c "echo $i"; done | wc -l'
    check python3      '^ok$' "$K" $T python3 -c 'import os, json, threading; t = threading.Thread(target=os.getcwd); t.start(); t.join(); print("ok")'
    check node         '^[0-9]+$' "$K" $T node -e 'console.log(require("fs").readdirSync("/usr/lib").length)'
    check java         'OpenJDK' "$K" $T java -version
    check git          '.' "$K" $T git -C "$REPO" log --oneline -1
    check pacman       '^bash ' "$K" $T pacman -Q bash
    check cc           'free software' "$K" $T cc --version
    echo
    echo "## rootfs の読み替え (z2c で取得した Alpine / nginx を作業用に写して使う)"
    AL=${Z2K_ALPINE:-/root/.z2c/images/alpine_latest}
    NG=${Z2K_NGINX:-/root/.z2c/images/nginx_alpine}
    if [ -d "$AL" ]; then
        W=$(mktemp -d /tmp/z2k-test-root.XXXXXX)
        cp -a "$AL/." "$W/"
        check os-release   '^NAME="Alpine Linux"' "$K" --root="$W" /bin/cat /etc/os-release
        check 抜け出し      '^/$' "$K" --root="$W" /bin/sh -c 'cd /../../.. && pwd'
        check '..を辿る'    '^NAME="Alpine' "$K" --root="$W" /bin/sh -c 'head -1 /../../../../etc/os-release'
        check 絶対リンク    '^NAME="Alpine' "$K" --root="$W" /bin/sh -c 'ln -sf /etc/os-release /tmp/osl && head -1 /tmp/osl'
        check 作成と移動    '^hi$' "$K" --root="$W" /bin/sh -c 'mkdir -p /tmp/t1/b && echo hi > /tmp/t1/b/f && mv /tmp/t1/b/f /tmp/t1/g && cat /tmp/t1/g'
        check 削除          '^ok$' "$K" --root="$W" /bin/sh -c 'unlink /tmp/t1/g && rmdir /tmp/t1/b /tmp/t1 && [ ! -e /tmp/t1 ] && echo ok'
        check 外に作らない  '^ok$' bash -c "[ -L '$W/tmp/osl' ] && [ ! -e /tmp/osl ] && echo ok"
        check getcwd       '^/usr/bin$' "$K" --root="$W" /bin/sh -c 'cd /usr/bin && pwd'
        check '/proc/self/exe' '^/bin/busybox$' "$K" --root="$W" /bin/sh -c 'readlink /proc/self/exe'
        check apk          '^musl$' "$K" --root="$W" /sbin/apk info
        rm -rf -- "$W"
    else
        echo "  (省略: $AL が無い。z2c pull alpine で取得できる)"
    fi
    if [ -d "$NG" ]; then
        W=$(mktemp -d /tmp/z2k-test-root.XXXXXX)
        cp -a "$NG/." "$W/"
        check nginx-t      'test is successful' "$K" --root="$W" /usr/sbin/nginx -t
        ( timeout 15 "$K" --root="$W" /usr/sbin/nginx -g 'daemon off;' >/dev/null 2>&1 & )
        check nginx-接続    'Welcome to nginx' bash -c 'for i in 1 2 3 4 5 6 7 8; do curl -s -m 2 http://127.0.0.1:80/ && exit 0; sleep 1; done; exit 1'
        sleep 1
        rm -rf -- "$W"
    else
        echo "  (省略: $NG が無い。z2c pull nginx:alpine で取得できる)"
    fi
    echo
    echo "## exec の重さ (100 回起動、ミリ秒。z2root の上なので z2root の重さが大半)"
    a=$(ms bash -c 'for i in $(seq 100); do /usr/bin/true; done')
    b=$(ms "$K" bash -c 'for i in $(seq 100); do /usr/bin/true; done')
    echo "  z2root だけ: ${a} ms / z2k を通す: ${b} ms"
    echo
    echo "結果: ○ $pass / × $fail"
} > "$OUT" 2>&1

cat "$OUT"
echo
echo "結果: $OUT"
rm -f /tmp/z2k-test-s.sh /tmp/z2k-test-ns.sh
