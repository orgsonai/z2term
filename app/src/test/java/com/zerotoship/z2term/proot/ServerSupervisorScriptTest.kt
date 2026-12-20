package com.zerotoship.z2term.proot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * 常駐サーバー supervisor スクリプトの回帰テスト。
 *
 * このスクリプトは**アプリからは中身が見えないまま rootfs で実行される**ので、壊れていても
 * 「サーバーが起動しない」という形でしか現れず、原因の特定が遅れる (0.8.165 の事故)。
 * 生成物を実際の `sh -n` に通して構文を検証し、無停止リロードの要になっている部分が
 * 消えていないことも合わせて固定する。
 */
class ServerSupervisorScriptTest {

    private val script = ServerSupervisorScript.generate()

    /**
     * 行頭に `trimMargin` のマージン `|` が残っていないこと。
     * POSIX sh では行頭 `|` は常に構文エラーで、スクリプトごと起動不能になる (0.8.187 の事故)。
     */
    @Test
    fun hasNoMarginLeak() {
        val bad = script.lines().withIndex().filter { (_, line) -> line.startsWith("|") }
        assertTrue(
            "行頭に trimMargin のマージン `|` が残っている: " +
                bad.joinToString { "(line ${it.index + 1}) ${it.value}" },
            bad.isEmpty()
        )
    }

    /** 実際の `sh` に構文チェックさせる (sh が無い環境ではスキップ)。 */
    @Test
    fun isValidPosixShell() {
        val sh = listOf("/bin/sh", "/usr/bin/sh").firstOrNull { File(it).canExecute() }
        assumeTrue("sh が無い環境なのでスキップ", sh != null)
        val tmp = File.createTempFile("supervisor", ".sh")
        try {
            tmp.writeText(script)
            val proc = ProcessBuilder(sh!!, "-n", tmp.absolutePath)
                .redirectErrorStream(true)
                .start()
            val output = proc.inputStream.bufferedReader().readText()
            val rc = proc.waitFor()
            assertEquals("sh -n が構文エラーを報告した:\n$output", 0, rc)
        } finally {
            tmp.delete()
        }
    }

    /**
     * **サーバーの定義を焼き込まない**こと (A3)。焼き込みに戻ると、起動後に追加した
     * エントリを反映するのに supervisor 全体の再起動 = 他サーバーの巻き添え停止が必要になる。
     */
    @Test
    fun doesNotBakeInEntries() {
        assertTrue("ジョブファイルを走査していない", script.contains("*.job"))
        assertTrue("run ループを起こす仕掛けが無い", script.contains("run_server \"\$name\" &"))
    }

    /** 削除・編集の無停止反映 (job の有無と中身の変化を見ている) が残っていること。 */
    @Test
    fun watchesJobFileLifecycle() {
        assertTrue("job が消えたら抜ける条件が無い", script.contains("while [ -f \"\$jobf\" ]; do"))
        assertTrue("コマンド変更を検知していない", script.contains("[ \"\$newcmd\" != \"\$cmd\" ]"))
    }

    /** ログ・再起動回数・終了コード履歴 (A3 で足した観測手段) が残っていること。 */
    @Test
    fun recordsLogsAndExitHistory() {
        assertTrue("標準出力をログへ落としていない", script.contains(">> \"\$logf\" 2>&1 &"))
        assertTrue("再起動回数を数えていない", script.contains("restarts=`expr \$restarts + 1`"))
        assertTrue("終了コード履歴を残していない", script.contains(">> \"\$exitf\""))
        assertTrue("ログの切り詰めが無い", script.contains("trim_log"))
    }

    /**
     * `wait` を 1 回しか呼ばないこと。kill 後にもう一度 `wait` すると「そんな子は居ない」で
     * 無関係な終了コードを拾い、`last_exit` が嘘になる。
     */
    @Test
    fun waitsForTheChildExactlyOnce() {
        val waits = script.lines().count { it.trim().startsWith("wait \"\$spid\"") }
        assertEquals("子プロセスの wait は 1 回だけであるべき", 1, waits)
    }

    /** 起動時に `.claimed` を掃除すること (残骸があると run ループが二度と起こされない)。 */
    @Test
    fun clearsStaleClaimMarkers() {
        assertTrue(
            "起動時に .claimed を掃除していない",
            script.contains("rm -f \"\$STATUS_DIR\"/*.status \"\$STATUS_DIR\"/*.claimed")
        )
    }

    /** 常駐サーバーであることを子へ伝える環境変数 (sshd wrapper が前景常駐に切り替える印)。 */
    @Test
    fun exportsSupervisedFlag() {
        assertTrue(script.contains("Z2_SUPERVISED=1"))
        assertTrue(script.contains("export Z2_SUPERVISED"))
    }

    /**
     * 見張りの間隔をハードコードしないこと (0.8.268)。
     *
     * このスクリプトはエンジン (proot/z2root) の中で動き、外部コマンドを 1 回起こすだけで
     * ptrace 越しに数千 syscall になる。`sleep 1` に戻すと**常駐しているだけで端末が温まり
     * 電池が減る**ので、間隔は必ず `$POLL` 経由にして 1 か所で決める。
     */
    @Test
    fun pollsThroughASingleInterval() {
        assertTrue("POLL が定義されていない", script.contains("POLL=${ServerSupervisorScript.POLL_SECONDS}"))
        val hardcoded = script.lines().map { it.trim() }.filter { it.startsWith("sleep ") && it != "sleep \"\$POLL\"" }
        // 起動時に前回の置き去りが止まるのを待つ (sleep 1・1.2.7) と、再起動前の待ち (POLL 以下に刻む・1.2.116) は
        // 見張りの周期ではないので許す。
        assertEquals(
            "見張りの sleep が POLL を経由していない: $hardcoded",
            listOf("sleep 1", "sleep \"\$z2step\""),
            hardcoded
        )
    }

    /**
     * `.want` をシェル組み込みの `read` で読むこと (0.8.268)。`cat` に戻すと 1 周期ごとに
     * プロセスが 1 つ増え、サーバーの本数だけ倍になる。
     */
    @Test
    fun readsWantFlagWithoutSpawningAProcess() {
        assertTrue("want を read で読んでいない", script.contains("read want < \"\$wantf\""))
        assertFalse("want を cat で読んでいる (プロセスが増える)", script.contains("cat \"\$wantf\""))
    }

    /**
     * 停止中のサーバーが `.status` を毎周期書き直さないこと (0.8.268)。動いていないサーバーの
     * 分までディスクとエンジンを回し続けるのを防ぐ。
     */
    @Test
    fun doesNotRewriteStatusWhileStopped() {
        assertTrue(
            "停止中の status 書き込みに変化ガードが無い",
            script.contains("[ \"\$laststop\" != \"\$restarts:\$cmd\" ]")
        )
    }

    /**
     * 止めたときにサーバーを置き去りにしないこと (1.2.7)。SIGHUP で終わらないサーバー (dockerd) が
     * supervisor の再起動をまたいで残り、新しいものが起動に失敗して再起動を繰り返していた。
     */
    @Test
    fun doesNotLeaveServersBehind() {
        assertTrue("run ループが SIGHUP/TERM でサーバーに TERM を送っていない",
            script.contains("trap 'stop_server \"\$spid\"; exit 0' HUP TERM"))
        assertTrue("起動したサーバーの pid を残していない",
            script.contains("printf '%s %s %s\\n' \"\$spid\" \"\$pstart\" \"\$BOOT\" > \"\$pidf\""))
        assertTrue("前回の置き去りを探していない", script.contains("for pidf in \"\$STATUS_DIR\"/*.pid; do"))
        assertTrue("pid の使い回しを開始時刻で見分けていない", script.contains("[ \"\$pstart\" = \"\$ostart\" ] || continue"))
        assertTrue("別の起動の pid を除いていない", script.contains("[ \"\$oboot\" = \"\$BOOT\" ]"))
        // 置き去りを止めてからでないと新しいものがぶつかるので、監視ループより前で片付けること。
        assertTrue("置き去りの片付けが監視ループより後にある",
            script.indexOf("for pidf in \"\$STATUS_DIR\"/*.pid; do") < script.indexOf("run_server \"\$name\" &"))
        // 起動時の掃除で .pid を消してしまうと、置き去りを見つけられなくなる。
        assertFalse("起動時の掃除が .pid を消している", script.contains("\"\$STATUS_DIR\"/*.claimed \"\$STATUS_DIR\"/*.pid"))
    }

    /**
     * サーバーを自分のまとまり (setsid) で起こし、止めるときはまとまりごと止めること (1.2.7)。
     * `exec` しない形のコマンドの中身が残り、再起動のたびに増えていた。
     */
    @Test
    fun stopsTheWholeProcessGroup() {
        assertTrue("setsid で起こしていない", script.contains("\$Z2SID sh -c \"\$cmd\" >> \"\$logf\" 2>&1 &"))
        assertTrue("setsid が無い環境の逃げ道が無い", script.contains("command -v setsid >/dev/null 2>&1 && Z2SID=setsid"))
        assertTrue("まとまりごと TERM を送っていない", script.contains("kill -TERM -\"\$1\" 2>/dev/null"))
        assertTrue("本体が終わった後に残った子を止めていない",
            script.contains("[ -n \"\$Z2SID\" ] && kill -0 -\"\$spid\" 2>/dev/null && kill -TERM -\"\$spid\" 2>/dev/null"))
        // run ループの止め方はすべて stop_server を通す (素の kill "$spid" に戻すと中身が残る)。
        assertFalse("素の kill で本体だけを止めている所がある", script.contains("kill \"\$spid\" 2>/dev/null"))
    }

    /** シェバンで始まり、末尾は改行で終わること。 */
    @Test
    fun startsWithShebangAndEndsWithNewline() {
        assertTrue(script.startsWith("#!/bin/sh\n"))
        assertTrue(script.endsWith("\n"))
        assertFalse(script.endsWith("\n\n"))
    }
    /**
     * **定常状態で外部コマンドを 1 つも起こさないこと** (0.8.377)。
     *
     * 0.8.268 で間隔を 5 秒へ広げてもなお、見張りだけで 1 コアの約 1% を 24 時間焼いていた
     * (サーバー 1 本につき 5 秒ごとに `sleep` 2 回 + `cat` 1 回 = 1 日およそ 5 万回の exec)。
     * ここが戻ると**常駐しているだけで端末が温まる**ので、両方を固定する。
     */
    @Test
    fun spawnsNothingWhileWatching() {
        assertTrue(
            "sleep をシェル組み込みへ差し替えていない",
            script.contains("enable -f \"\$z2c\" sleep")
        )
        assertTrue(
            "job の読み直しを mtime で絞っていない",
            script.contains("[ \"\$jobf\" -nt \"\$stampf\" ]")
        )
        val cats = script.lines().count { it.contains("cat \"\$jobf\"") }
        assertEquals("job を読む cat は read_job の 1 か所だけであるべき", 1, cats)
    }

    /**
     * mtime が並んだときの取りこぼしに備えた保険 ([ServerSupervisorScript.RECHECK_CYCLES])
     * が残っていること。これが無いと、同時刻に書かれた `.job` の変更を**二度と**拾えない。
     */
    @Test
    fun rereadsTheJobUnconditionallyEverySoOften() {
        assertTrue(
            "RECHECK が焼き込まれていない",
            script.contains("RECHECK=${ServerSupervisorScript.RECHECK_CYCLES}")
        )
        assertTrue(
            "無条件の読み直しが無い",
            script.contains("[ \"\$jobtick\" -ge \"\$RECHECK\" ]")
        )
    }

    /**
     * `sleep` の差し替えに失敗しても**素通りすること**。busybox ash には `enable` が無く、
     * ここでエラーを表に出すと supervisor ごと起動しない (= 常駐サーバーが全滅する)。
     */
    @Test
    fun survivesWithoutTheSleepBuiltin() {
        assertTrue(
            "enable の失敗を握りつぶしていない",
            script.contains("enable -f \"\$z2c\" sleep 2>/dev/null && break")
        )
        assertTrue("差し替えループ全体の保険が無い", script.contains("done 2>/dev/null || true"))
    }

    /**
     * 起動時に `.jobstamp` を掃除すること。前回の印が `.job` より新しいまま残ると、
     * 変更を「無かったこと」にしてしまう。
     */
    /**
     * 落ち続けるサーバーを上限なく起こし直さないこと (1.2.116)。1.2.115 までは 3 秒ごとに起こし直していて、
     * 起動に失敗し続けるサーバーが 1 時間に約 1,200 回起動していた。
     */
    @Test
    fun backsOffAndGivesUpOnCrashLoops() {
        assertTrue(script.contains("BACKOFF_FIRST=${ServerSupervisorScript.BACKOFF_FIRST_SECONDS}"))
        assertTrue(script.contains("BACKOFF_MAX=${ServerSupervisorScript.BACKOFF_MAX_SECONDS}"))
        assertTrue(script.contains("STABLE=${ServerSupervisorScript.STABLE_SECONDS}"))
        assertTrue(script.contains("GIVE_UP=${ServerSupervisorScript.GIVE_UP_SECONDS}"))
        assertTrue("待ちを倍にしていない", script.contains("delay=\$(( delay * 2 ))"))
        assertTrue("打ち切りの判定が無い", script.contains("[ \$(( stamp - failsince )) -ge \"\$GIVE_UP\" ]"))
        assertTrue("failed を書いていない", script.contains("state=failed"))
        assertTrue("再開の合図を見ていない", script.contains("[ -f \"\$retryf\" ]"))
        assertTrue("起動時に .retry を掃除していない", script.contains("\"\$STATUS_DIR\"/*.retry"))
        assertFalse("固定の sleep 3 が残っている", script.lines().any { it.trim() == "sleep 3" })
    }

    @Test
    fun clearsStaleJobStamps() {
        assertTrue("起動時に .jobstamp を掃除していない", script.contains("*.jobstamp"))
    }
}
