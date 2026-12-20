package com.zerotoship.z2term.proot

/**
 * 常駐サーバー用 supervisor スクリプトの生成。
 *
 * エンジン (proot/z2root/chroot) 下で **すべてのサーバーの親になる 1 本のプロセス**として起動され、
 * 各サーバーを **auto-restart ループ**付きで起動して自身は監視ループで生き続ける。エンジンプロセスを
 * kill すると (= [com.zerotoship.z2term.service.ServerDaemonManager.stop]) この supervisor と全サーバーが
 * まとめて終了する。
 *
 * ## ジョブファイル方式 (0.8.198・A3)
 *
 * **スクリプトはエントリを焼き込まない固定文字列**で、代わりに [STATUS_DIR] 配下のファイルを見る:
 *
 * | ファイル | 誰が書くか | 意味 |
 * |---|---|---|
 * | `<id>.job`    | アプリ | 実行するコマンド本文。**これが在ることがサーバーの定義**。消すと止まって片付く |
 * | `<id>.want`   | アプリ | `1` = 起動 / それ以外 = 停止 (個別 ON/OFF) |
 * | `<id>.retry`  | アプリ | 止まった (`failed`) サーバーを起こし直す合図。起動のたびに supervisor が消す (1.2.116) |
 * | `<id>.status` | supervisor | `state=` / `pid=` / `restarts=` / `last_exit=` / `cmd=` / `wait=` (次に起こすまでの秒) |
 * | `<id>.log`    | supervisor | そのサーバーの標準出力・標準エラー |
 * | `<id>.exits`  | supervisor | 終了の履歴 (`<epoch> <rc>` を直近 [EXIT_KEEP] 行) |
 * | `<id>.pid`    | supervisor | 動かしているサーバーの `<pid> <開始時刻> <boot_id>`。次の supervisor が置き去りを止めるのに使う (1.2.7) |
 *
 * supervisor は監視ループで `*.job` を拾い、まだ動かしていないものがあれば run ループを起こす。
 * これにより **サーバーを追加・変更・削除しても supervisor 全体を再起動しなくてよい** (無停止リロード)。
 * 従来は「登録時点の全エントリの run ループを焼き込んだ 1 本の sh」だったため、起動後に追加した
 * エントリには対応するループが無く、反映に全体再起動 = 他のサーバーの巻き添え停止が必要だった。
 *
 * run ループはコマンド本文の変化も見ていて、`<id>.job` が書き換わったら**そのサーバーだけ**を
 * 再起動する (編集の反映も無停止)。
 *
 * ## 見張りの間隔 ([POLL_SECONDS]・0.8.268)
 *
 * このスクリプトはエンジン (proot/z2root) の中で動く。**エンジン下では外部コマンドを 1 回起こす
 * だけで ptrace 越しに数千 syscall になる**ため、見張りの間隔がそのまま端末の発熱と電池に効く。
 * 0.8.267 までは 1 秒ごとに `cat` を 2 回起こしていて (= サーバー 1 本あたり毎秒 3 プロセス、
 * 停止中のサーバーも同じ頻度)、常駐しているだけでエンジンが CPU を数 % 使い続けていた。
 *
 * そこで:
 *  - 見張りの間隔を [POLL_SECONDS] 秒に広げる
 *  - `<id>.want` は 1 行しかないのでシェル組み込みの `read` で読む (プロセスを起こさない)
 *  - **停止中のサーバーは `.status` を毎周期書き直さない** (中身が変わったときだけ書く)
 *
 * 代償として、個別 ON/OFF・追加・編集・削除の反映と、落ちたサーバーの再起動が最大
 * [POLL_SECONDS] 秒遅れる。常駐サーバーは「動き続けること」が仕事で、秒単位の応答は要らない。
 *
 * ## 1 周期あたりのプロセス生成をゼロにする (0.8.377)
 *
 * 0.8.268 で間隔を広げてもなお、**見張りだけで 1 コアの約 1% を 24 時間焼き続けていた**
 * (実機で 120 秒間の `utime+stime` を測定: supervisor の z2root が 103 ticks、配下の
 * シェル 3 本が各 8 ticks)。サーバー 1 本につき 5 秒ごとに `sleep` 2 回 + `cat` 1 回 =
 * **1 日およそ 5 万回**の exec を起こしていたため。エンジン下の exec は ptrace でひとつ残らず
 * 止められるうえ、この端末では 1 回ごとに SELinux の監査行まで出る (13 分の logcat 737 行の
 * うち 682 行がこれだった)。しかも [com.zerotoship.z2term.service.ServerDaemonService] が
 * WakeLock を握るので、その間ずっと端末は深い休止へ入れない。
 *
 * そこで**定常状態では外部コマンドを 1 つも起こさない**ようにした:
 *
 *  - `sleep` を**シェル組み込みへ差し替える** (bash の loadable。`enable -f`)。
 *    使えない環境 (busybox ash 等) では黙って従来どおり外部 `sleep` を使う。
 *  - `<id>.job` を**毎周期読まない**。`test -nt` (組み込み) で mtime を見て、動いたときだけ
 *    読み直す。⚠ mtime が完全に並んだ場合の取りこぼしに備えて、[RECHECK_CYCLES] 周期に
 *    1 回は無条件で読み直す (最悪でも `POLL_SECONDS × RECHECK_CYCLES` 秒で必ず追いつく)。
 *
 * ## 止めたときにサーバーを置き去りにしない (1.2.7)
 *
 * [com.zerotoship.z2term.service.ServerDaemonManager.stop] は端末を閉じて SIGHUP を送るだけで、
 * 配下が一緒に終わるのは SIGHUP で終わるサーバーか、道連れ (z2root・proot の `--kill-on-exit`) が
 * 効くエンジンのときに限る。**z2k (1.2.0 からの既定) は `--kill-on-exit` を受け取って無視する** ので
 * (chroot も道連れは無い)、**SIGHUP を設定の読み直しに使う dockerd** が生き残り、supervisor を起動し直すたびに
 * 新しい dockerd が「前の dockerd がまだ動いている」で即座に落ち、数秒ごとの再起動を延々と
 * 繰り返していた (1.2.6 まで)。そこで:
 *
 *  - run ループは SIGHUP/TERM を受けたら、動かしているサーバーに TERM を送ってから抜ける
 *  - サーバーを起こすたびに `<id>.pid` へ pid・開始時刻・boot_id を残し、次の supervisor は
 *    **それがまだ同じ開始時刻のまま生きていれば**止め (最長 30 秒待って KILL)、それから新しいものを起こす
 *
 * 開始時刻と boot_id まで比べるのは、pid が使い回された無関係のプロセスを止めないため。
 *
 * さらに各サーバーを **`setsid` で自分のまとまり (プロセスグループ) にして起こし、止めるときはまとまりごと
 * TERM を送る**。`exec` しない形のコマンド (`cd x && foo`、`foo & bar` など) は、以前は止まるのが `sh` だけで
 * 中身が残り、再起動のたびに増えていた。本体が先に終わってまとまりに子が残ったときも、起こし直す前に止める。
 * 代償として、端末を閉じたときの SIGHUP はサーバーに届かなくなる (止めるのは上の trap と起動時の片付け)。
 * `setsid` が無い rootfs では今までどおり (本体だけを止める)。
 *
 * ## 落ち続けるサーバーを止める (1.2.116)
 *
 * 落ちたサーバーは [BACKOFF_FIRST_SECONDS] 秒後に起こし直し、落ちるたびに待ちを倍にして
 * [BACKOFF_MAX_SECONDS] 秒で止める。[STABLE_SECONDS] 秒以上動いてから落ちたときは成功とみなし、
 * 待ちを最初に戻す。一度も続かないまま [GIVE_UP_SECONDS] 秒失敗し続けたら起こすのをやめ、
 * `state=failed` にする (アプリが通知する)。`<id>.want` は 1 のまま残すので、利用者の「動かしたい」は
 * 消さない。起こし直すのはアプリが置く `<id>.retry`・停止→起動・コマンドの編集のどれか。
 * 待っている間も [POLL_SECONDS] 秒ごとにこれらを見るので、最大 5 分の待ちでも操作はすぐ効く。
 * 時刻は落ちたときと起こしたときだけ `date` で読む (見張りの周期では外部コマンドを起こさない方針のまま)。
 */
object ServerSupervisorScript {

    /** rootfs 内のスクリプト配置先 (ProotLauncher の command に渡す絶対パス)。 */
    const val SCRIPT_PATH = "/usr/local/bin/z2term-server-supervisor"

    /** status ファイルを置く rootfs 内ディレクトリ (var/lib は bind されない実ディレクトリ)。 */
    const val STATUS_DIR = "/var/lib/z2term-servers"

    /** アプリから読むときの rootfs ルートからの相対パス。 */
    const val STATUS_REL = "var/lib/z2term-servers"

    /**
     * サーバーごとのログをこのサイズまで許し、超えていたら後半 [LOG_KEEP] だけ残す。
     *
     * 「ローテーションしない」という既存方針 ([com.zerotoship.z2term.service.LogWriter]) は
     * **マクロが過去に遡って集計するログ** (events.jsonl 等) の話で、途中で切り替わると解析が
     * 面倒になるためだった。サーバーの標準出力は解析対象ではなく、常駐で延々と増え続ける方が
     * 実害が大きいので、こちらは上限を持たせる。
     */
    const val LOG_MAX_BYTES = 1024 * 1024
    /** 切り詰めたあとに残す量。 */
    const val LOG_KEEP_BYTES = 512 * 1024
    /** 終了コード履歴として残す行数。 */
    const val EXIT_KEEP = 20

    /**
     * 見張りの間隔 (秒)。KDoc の「見張りの間隔」参照 — エンジン下ではここが発熱と電池に直結する。
     * 縮めるときは「秒あたり何プロセス起こすことになるか」を必ず数えること。
     */
    const val POLL_SECONDS = 5

    /**
     * `<id>.job` を mtime に頼らず無条件で読み直す周期 (見張り何周ぶんに 1 回か)。
     *
     * ⚠ **取りこぼしの保険**。mtime の比較 (`test -nt`) は同時刻に並んだときだけ「変わって
     * いない」と誤るので、それが起きても [POLL_SECONDS] × ここ の秒数で必ず追いつくようにする。
     */
    const val RECHECK_CYCLES = 12

    /**
     * 落ちたサーバーを起こし直すまでの最初の待ち (秒)。落ちるたびに倍にし、[BACKOFF_MAX_SECONDS] で止める (1.2.116)。
     *
     * 1.2.115 までは 3 秒ごとに上限なく起こし直していたので、設定の誤りなどで起動に失敗し続けるサーバーは
     * 1 時間に約 1,200 回起動し、電池と発熱の原因になっていた。一時的な失敗 (Wi-Fi がつながる前・
     * 前のプロセスがまだポートを持っている など) は最初の数回で戻るので、そこは今までどおり早く試す。
     */
    const val BACKOFF_FIRST_SECONDS = 3
    /** 起こし直すまでの待ちの上限 (秒)。 */
    const val BACKOFF_MAX_SECONDS = 300
    /** これだけ動き続けたら成功とみなし、待ちと打ち切りの時計を最初に戻す (秒)。 */
    const val STABLE_SECONDS = 60
    /**
     * 一度も [STABLE_SECONDS] 続かないまま、これだけ失敗し続けたら止める (秒)。状態は `failed` になり、
     * アプリが通知する。起こし直すのは利用者 (通知の「再開」・トグル・`z2-server start` が `<id>.retry` を置く)。
     * この 1 時間で起動を試すのは 20 回ほど。
     */
    const val GIVE_UP_SECONDS = 3600

    /**
     * supervisor スクリプト本文を返す。**エントリには依存しない** (ジョブは実行時にファイルで渡す)。
     *
     * 注意: 生成シェルスクリプトでは `trimMargin` を使わない。行頭に `|` が残ると POSIX sh では
     * 常に構文エラーになり、スクリプトごと起動不能になる (0.8.187 の事故)。`trimIndent` を使い、
     * `ServerSupervisorScriptTest` が `sh -n` で構文を検証している。
     */
    fun generate(): String = """
        #!/bin/sh
        # z2term server supervisor (auto-generated). Do not edit by hand.
        STATUS_DIR=$STATUS_DIR
        LOG_MAX=$LOG_MAX_BYTES
        LOG_KEEP=$LOG_KEEP_BYTES
        EXIT_KEEP=$EXIT_KEEP
        # 見張りの間隔(秒)。エンジン(proot/z2root)下では外部コマンドを 1 回起こすだけで
        # ptrace 越しに数千 syscall になるため、ここを詰めると常駐しているだけで端末が温まる。
        POLL=$POLL_SECONDS
        # <id>.job を無条件で読み直す周期 (KDoc「1 周期あたりのプロセス生成をゼロにする」参照)。
        RECHECK=$RECHECK_CYCLES
        # 落ちたサーバーを起こし直す間隔 (1.2.116)。3 秒から倍にして最大 BACKOFF_MAX 秒。
        # STABLE 秒動き続けたら戻し、一度も続かないまま GIVE_UP 秒たったら止めて state=failed にする。
        BACKOFF_FIRST=$BACKOFF_FIRST_SECONDS
        BACKOFF_MAX=$BACKOFF_MAX_SECONDS
        STABLE=$STABLE_SECONDS
        GIVE_UP=$GIVE_UP_SECONDS

        # ⭐ sleep をシェル組み込みへ差し替える。
        # 見張りは POLL 秒ごとに永久に回るので、ここで外部コマンドを起こすと **常駐している
        # だけで端末が温まる** (実測: 見張りだけで 1 コアの約 1%)。bash の loadable が在れば
        # 組み込みへ差し替えて、1 周期あたりのプロセス生成を 0 にする。
        # ⚠ busybox ash 等には `enable` が無い。**その場合は黙って素通りさせること** —
        #   ここで失敗を表に出すと supervisor ごと起動しない事故になる (従来どおり外部 sleep で動く)。
        for z2c in /usr/lib/bash/sleep /usr/local/lib/bash/sleep /lib/bash/sleep; do
          [ -f "${'$'}z2c" ] || continue
          enable -f "${'$'}z2c" sleep 2>/dev/null && break
        done 2>/dev/null || true

        # 常駐サーバーとして起動されたことを子プロセスへ伝える。sshd wrapper のように
        # 「既定では自分を背景化して即 exit する」コマンドは、これを見て前景常駐へ切り替える
        # (背景化されると supervisor が落ちたと誤認して再起動ループになる)。
        Z2_SUPERVISED=1
        export Z2_SUPERVISED

        mkdir -p "${'$'}STATUS_DIR" 2>/dev/null || true

        # この起動の印 (再起動すると変わる)。<id>.pid が前の起動のものかを見分けるのに使う。
        BOOT=''
        read -r BOOT 2>/dev/null < /proc/sys/kernel/random/boot_id

        # /proc/<pid>/stat を組み込みの read で読み、開始時刻 (起動からの tick) を pstart に入れる。
        # 居ない・回収待ち (Z) のときは空。pid の使い回しを見分けるために開始時刻まで比べる。
        # ppgrp にはプロセスグループ (まとまり) の番号を入れる。
        # ⚠ comm は空白や ')' を含み得るので、最後の ') ' より後ろだけを数える (先頭が state)。
        proc_start() {
          pstart=''
          ppgrp=''
          pline=''
          read -r pline 2>/dev/null < "/proc/${'$'}1/stat" || return 0
          set -- ${'$'}{pline##*) }
          [ "${'$'}#" -ge 20 ] || return 0
          [ "${'$'}1" = "Z" ] && return 0
          ppgrp=${'$'}3
          pstart=${'$'}{20}
        }

        # ⭐ サーバーごとに自分のまとまり (setsid) で起こす (1.2.7)。止めるときにまとまりごと TERM を
        # 送れるので、`exec` しない形のコマンド (`cd x && foo` など) の中身も一緒に止まる。
        # ⚠ 背景で起こした子はこのシェルのまとまりに入っていて頭ではないので、setsid は fork せずに
        #   その場で抜けて exec する (= $${'$'}! がそのままサーバーの pid)。
        # ⚠ setsid が無い環境 (最小の rootfs) では今までどおり (Z2SID が空なら素の sh -c)。
        # 代償: 端末を閉じたときの SIGHUP は届かなくなる。止めるのは下の trap と起動時の片付け。
        Z2SID=''
        command -v setsid >/dev/null 2>&1 && Z2SID=setsid

        # サーバーを止める。そのサーバーが自分のまとまりの頭なら、まとまりごと TERM を送る。
        # まとまりの番号は止める瞬間に読む (起こした直後はまだ setsid が済んでいないことがある)。
        stop_server() {
          [ -n "${'$'}1" ] || return 0
          proc_start "${'$'}1"
          if [ -n "${'$'}ppgrp" ] && [ "${'$'}ppgrp" = "${'$'}1" ]; then
            kill -TERM -"${'$'}1" 2>/dev/null || kill "${'$'}1" 2>/dev/null
          else
            kill "${'$'}1" 2>/dev/null
          fi
        }

        # ⭐ 前の supervisor が残していったサーバーを止める (1.2.7)。
        # supervisor を止めるときは端末を閉じて SIGHUP を送るだけなので、SIGHUP で終わらない
        # サーバー (設定の読み直しに使う dockerd など) は supervisor が消えたあとも動き続ける。
        # そのまま新しいものを起こすと pid ファイルやポートがぶつかって起動に失敗し、
        # 数秒ごとの再起動を延々と繰り返す。run ループが <id>.pid に書いた pid が
        # **同じ起動・同じ開始時刻のまま生きていれば**それは前回のサーバーなので、
        # TERM で止めて終わるまで待ち (STOP_WAIT 秒)、まだ居れば KILL する。
        # 新しいサーバーはこのあとで起こすので、ぶつからない。
        STOP_WAIT=30
        z2old=''
        for pidf in "${'$'}STATUS_DIR"/*.pid; do
          [ -f "${'$'}pidf" ] || continue
          opid=''; ostart=''; oboot=''
          read -r opid ostart oboot 2>/dev/null < "${'$'}pidf"
          rm -f "${'$'}pidf"
          [ -n "${'$'}opid" ] && [ -n "${'$'}ostart" ] && [ "${'$'}oboot" = "${'$'}BOOT" ] || continue
          proc_start "${'$'}opid"
          [ "${'$'}pstart" = "${'$'}ostart" ] || continue
          stop_server "${'$'}opid"
          z2old="${'$'}z2old ${'$'}opid:${'$'}ostart"
        done
        z2n=0
        while [ -n "${'$'}z2old" ] && [ "${'$'}z2n" -lt "${'$'}STOP_WAIT" ]; do
          z2left=''
          for z2p in ${'$'}z2old; do
            proc_start "${'$'}{z2p%%:*}"
            [ "${'$'}pstart" = "${'$'}{z2p#*:}" ] && z2left="${'$'}z2left ${'$'}z2p"
          done
          z2old="${'$'}z2left"
          [ -n "${'$'}z2old" ] || break
          sleep 1
          z2n=${'$'}(( z2n + 1 ))
        done
        for z2p in ${'$'}z2old; do
          proc_start "${'$'}{z2p%%:*}"
          [ "${'$'}pstart" = "${'$'}{z2p#*:}" ] || continue
          if [ "${'$'}ppgrp" = "${'$'}{z2p%%:*}" ]; then kill -9 -"${'$'}ppgrp" 2>/dev/null; else kill -9 "${'$'}{z2p%%:*}" 2>/dev/null; fi
        done

        # 前回の残骸を掃除する。.claimed が残っていると、その id の run ループが二度と
        # 起こされない (= サーバーが黙って起動しない) ので必ず消す。
        rm -f "${'$'}STATUS_DIR"/*.status "${'$'}STATUS_DIR"/*.claimed "${'$'}STATUS_DIR"/*.jobstamp "${'$'}STATUS_DIR"/*.retry 2>/dev/null || true

        # ログが大きくなり過ぎていたら後半だけ残す。
        # **そのサーバーが動いていない瞬間にだけ呼ぶこと** — 実行中に差し替えると、走っている
        # プロセスの fd が古い実体を掴んだままになり、以後の出力がどこにも現れなくなる。
        trim_log() {
          logf="${'$'}1"
          [ -f "${'$'}logf" ] || return 0
          sz=`wc -c < "${'$'}logf" 2>/dev/null || echo 0`
          [ "${'$'}sz" -gt "${'$'}LOG_MAX" ] 2>/dev/null || return 0
          tail -c "${'$'}LOG_KEEP" "${'$'}logf" > "${'$'}logf.tmp" 2>/dev/null && mv "${'$'}logf.tmp" "${'$'}logf"
        }

        # <id>.job を読んで jobcmd に入れる。
        # ⚠ **毎周期は読まない。** エンジン下では `cat` 1 回でも ptrace 越しに数千 syscall に
        #   なるため、まず mtime (組み込みの test -nt) で当たりを取り、動いたときだけ読む。
        # ⚠ 印を先に新しくしてから読むこと。読んでから印を付けると、その間に書き換えられた分を
        #   二度と拾えなくなる。
        # ⚠ mtime が完全に並ぶと「変わっていない」と誤るので、RECHECK 周期に 1 回は無条件で読む。
        read_job() {
          jobtick=${'$'}(( jobtick + 1 ))
          if [ -z "${'$'}jobread" ] || [ "${'$'}jobtick" -ge "${'$'}RECHECK" ] || [ "${'$'}jobf" -nt "${'$'}stampf" ]; then
            jobtick=0
            jobread=1
            : > "${'$'}stampf"
            jobcmd=`cat "${'$'}jobf" 2>/dev/null`
          fi
        }

        # 1 サーバーの常駐ループ。
        #  - <id>.job が在る間だけ生きる (消えたら片付けて抜ける = 削除の無停止反映)
        #  - <id>.want が '1' の間だけ実際に起動し、落ちたら再起動する
        #  - <id>.job の中身が変わったら、そのサーバーだけ再起動する (編集の無停止反映)
        run_server() {
          name="${'$'}1"
          jobf="${'$'}STATUS_DIR/${'$'}name.job"
          wantf="${'$'}STATUS_DIR/${'$'}name.want"
          logf="${'$'}STATUS_DIR/${'$'}name.log"
          exitf="${'$'}STATUS_DIR/${'$'}name.exits"
          statf="${'$'}STATUS_DIR/${'$'}name.status"
          stampf="${'$'}STATUS_DIR/${'$'}name.jobstamp"
          pidf="${'$'}STATUS_DIR/${'$'}name.pid"
          # アプリが置く「止まったものを起こし直して」の合図 (1.2.116)。
          retryf="${'$'}STATUS_DIR/${'$'}name.retry"
          spid=''
          # supervisor が止められる (端末が閉じて SIGHUP が来る) ときは、動かしているサーバーにも
          # TERM を送ってから抜ける。SIGHUP で終わらないサーバーを置き去りにしないため (1.2.7)。
          # <id>.pid は消さずに残す — 次の supervisor が、止まりきるまで待ってから起こせるように。
          # ⚠ 組み込みの sleep の最中は trap が sleep の終わり (最大 POLL 秒) まで待たされる。
          trap 'stop_server "${'$'}spid"; exit 0' HUP TERM
          restarts=0
          laststop=''
          # 起こし直す間隔と、失敗が続き始めた時刻 (1.2.116)。lastcmd が変わったら (編集) 最初から。
          delay="${'$'}BACKOFF_FIRST"
          failsince=''
          lastcmd=''
          # read_job() が使う状態 (run_server はサーバーごとに部分シェルで動くので、
          # ここで初期化すれば取り違えは起きない)。jobread が空の間は必ず読みに行く。
          jobcmd=''
          jobread=''
          jobtick=0
          while [ -f "${'$'}jobf" ]; do
            read_job
            cmd="${'$'}jobcmd"
            # .want は '1' か '0' の 1 行しかないので組み込みの read で読む (プロセスを起こさない)。
            want=''
            read want < "${'$'}wantf" 2>/dev/null
            if [ -z "${'$'}cmd" ] || [ "${'$'}want" != "1" ]; then
              # 止めた (または消した・空にした) ら、待ちと打ち切りの時計を最初に戻す。
              delay="${'$'}BACKOFF_FIRST"
              failsince=''
              # 停止中は中身が変わったときだけ書く。毎周期書き直すと、動いてすらいない
              # サーバーの分までエンジンとディスクが回り続ける。
              if [ "${'$'}laststop" != "${'$'}restarts:${'$'}cmd" ]; then
                printf 'state=stopped\nrestarts=%s\ncmd=%s\n' "${'$'}restarts" "${'$'}cmd" > "${'$'}statf"
                laststop="${'$'}restarts:${'$'}cmd"
              fi
              sleep "${'$'}POLL"
              continue
            fi
            laststop=''
            if [ "${'$'}cmd" != "${'$'}lastcmd" ]; then
              delay="${'$'}BACKOFF_FIRST"
              failsince=''
              lastcmd="${'$'}cmd"
            fi
            rm -f "${'$'}retryf"
            started=`date +%s 2>/dev/null || echo 0`
            trim_log "${'$'}logf"
            printf 'state=starting\nrestarts=%s\ncmd=%s\n' "${'$'}restarts" "${'$'}cmd" > "${'$'}statf"
            ${'$'}Z2SID sh -c "${'$'}cmd" >> "${'$'}logf" 2>&1 &
            spid=${'$'}!
            # 次の supervisor が置き去りを見つけられるよう、pid・開始時刻・起動の印を残す。
            proc_start "${'$'}spid"
            printf '%s %s %s\n' "${'$'}spid" "${'$'}pstart" "${'$'}BOOT" > "${'$'}pidf"
            printf 'state=running\npid=%s\nrestarts=%s\ncmd=%s\n' "${'$'}spid" "${'$'}restarts" "${'$'}cmd" > "${'$'}statf"
            # 動いている間、停止指示 / 削除 / コマンド変更を POLL 秒ごとに見る。
            # kill -0 と read と test は組み込みなので、ここで起こすプロセスは sleep と
            # (want が生きているときだけの) cat の 2 つに抑える。
            while kill -0 "${'$'}spid" 2>/dev/null; do
              now=''
              read now < "${'$'}wantf" 2>/dev/null
              if [ "${'$'}now" != "1" ] || [ ! -f "${'$'}jobf" ]; then
                stop_server "${'$'}spid"
                break
              fi
              read_job
              newcmd="${'$'}jobcmd"
              if [ "${'$'}newcmd" != "${'$'}cmd" ]; then
                stop_server "${'$'}spid"
                break
              fi
              sleep "${'$'}POLL"
            done
            # kill した場合もここで回収する (wait は 1 回だけ呼ぶこと。二度目は
            # 「そんな子は居ない」で無関係な終了コードを拾ってしまう)。
            wait "${'$'}spid" 2>/dev/null
            rc=${'$'}?
            # 頭が終わっても、まとまりに残った子 (exec しない形のコマンドが背景に起こしたもの) は止める。
            # 残すと再起動のたびに増えていく。まとまりの番号は中に誰か居る間は使い回されない。
            [ -n "${'$'}Z2SID" ] && kill -0 -"${'$'}spid" 2>/dev/null && kill -TERM -"${'$'}spid" 2>/dev/null
            spid=''
            rm -f "${'$'}pidf"
            stamp=`date +%s 2>/dev/null || echo 0`
            printf '%s %s\n' "${'$'}stamp" "${'$'}rc" >> "${'$'}exitf"
            tail -n "${'$'}EXIT_KEEP" "${'$'}exitf" > "${'$'}exitf.tmp" 2>/dev/null && mv "${'$'}exitf.tmp" "${'$'}exitf"
            want=''
            read want < "${'$'}wantf" 2>/dev/null
            if [ "${'$'}want" != "1" ] || [ ! -f "${'$'}jobf" ]; then
              printf 'state=stopped\nlast_exit=%s\nrestarts=%s\ncmd=%s\n' "${'$'}rc" "${'$'}restarts" "${'$'}cmd" > "${'$'}statf"
              continue
            fi
            # 動いている間に置かれた「再開」は意味が無いので捨てる (待ちを縮めてしまうため)。
            rm -f "${'$'}retryf"
            restarts=`expr ${'$'}restarts + 1`
            # STABLE 秒以上動いていたら成功とみなし、ここから新しく数える。
            if [ ${'$'}(( stamp - started )) -ge "${'$'}STABLE" ] || [ -z "${'$'}failsince" ]; then
              delay="${'$'}BACKOFF_FIRST"
              failsince="${'$'}stamp"
            fi
            # ⭐ 一度も続かないまま GIVE_UP 秒たったら止める (1.2.116)。want は 1 のまま残し、
            # 利用者が「再開」(<id>.retry)・停止・編集するまで何も起こさない。
            if [ ${'$'}(( stamp - failsince )) -ge "${'$'}GIVE_UP" ]; then
              printf 'state=failed\nlast_exit=%s\nrestarts=%s\ncmd=%s\n' "${'$'}rc" "${'$'}restarts" "${'$'}cmd" > "${'$'}statf"
              while [ -f "${'$'}jobf" ]; do
                want=''
                read want < "${'$'}wantf" 2>/dev/null
                [ "${'$'}want" = "1" ] || break
                [ -f "${'$'}retryf" ] && break
                read_job
                [ "${'$'}jobcmd" = "${'$'}cmd" ] || break
                sleep "${'$'}POLL"
              done
              delay="${'$'}BACKOFF_FIRST"
              failsince=''
              continue
            fi
            printf 'state=restarting\nlast_exit=%s\nrestarts=%s\ncmd=%s\nwait=%s\n' "${'$'}rc" "${'$'}restarts" "${'$'}cmd" "${'$'}delay" > "${'$'}statf"
            # 待つ間も POLL 秒ごとに停止・削除・編集・「再開」を見る (最大 5 分待たせないため)。
            z2wait="${'$'}delay"
            delay=${'$'}(( delay * 2 ))
            [ "${'$'}delay" -gt "${'$'}BACKOFF_MAX" ] && delay="${'$'}BACKOFF_MAX"
            z2waited=0
            while [ "${'$'}z2waited" -lt "${'$'}z2wait" ]; do
              z2step="${'$'}POLL"
              [ ${'$'}(( z2wait - z2waited )) -lt "${'$'}z2step" ] && z2step=${'$'}(( z2wait - z2waited ))
              sleep "${'$'}z2step"
              z2waited=${'$'}(( z2waited + z2step ))
              want=''
              read want < "${'$'}wantf" 2>/dev/null
              [ "${'$'}want" = "1" ] && [ -f "${'$'}jobf" ] || break
              if [ -f "${'$'}retryf" ]; then
                delay="${'$'}BACKOFF_FIRST"
                failsince=''
                break
              fi
              read_job
              [ "${'$'}jobcmd" = "${'$'}cmd" ] || break
            done
          done
          rm -f "${'$'}statf" "${'$'}STATUS_DIR/${'$'}name.claimed" 2>/dev/null
        }

        # 監視ループ: 新しく置かれた .job を拾って run ループを起こす。
        # アプリがサーバーを追加・変更・削除しても supervisor 自身と他サーバーは止めない。
        while true; do
          for jobf in "${'$'}STATUS_DIR"/*.job; do
            [ -f "${'$'}jobf" ] || continue
            base=${'$'}{jobf##*/}
            name=${'$'}{base%.job}
            [ -f "${'$'}STATUS_DIR/${'$'}name.claimed" ] && continue
            : > "${'$'}STATUS_DIR/${'$'}name.claimed"
            run_server "${'$'}name" &
          done
          sleep "${'$'}POLL"
        done
    """.trimIndent() + "\n"
}
