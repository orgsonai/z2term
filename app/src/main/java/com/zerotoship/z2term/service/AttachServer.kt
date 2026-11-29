package com.zerotoship.z2term.service

import android.content.Context
import android.net.LocalServerSocket
import android.net.LocalSocket
import android.net.LocalSocketAddress
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.zerotoship.z2term.core.TerminalSession
import com.zerotoship.z2term.emulator.SgrAttribute
import com.zerotoship.z2term.proot.Z2ApiMsg
import com.zerotoship.z2term.settings.LocaleHelper
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * **タブに繋ぎっぱなしにする受付** (`z2-session attach`)。
 *
 * 他の `z2-*` が使う `z2api` は「ファイルを 1 つ置いて 0.1 秒ごとに返事を見に行く」作りで、
 * 1 往復のお使いには十分だが **打った文字が即座に返る用途には使えない**。そこで繋ぎっぱなしの
 * 管を 1 本だけ別に開ける。
 *
 * ## 通り道
 *
 * ホスト側の実体は `filesDir/shared_home/.z2term/attach.sock`、rootfs からは
 * `/root/.z2term/attach.sock` に見える (`/root` = 共有ホームの bind)。z2root が AF_UNIX の
 * `bind`/`connect` のパスを翻訳するので、ゲストからはゲストのパスのまま繋げる
 * (実績は 0.8.327 の pacman/gpg-agent)。
 *
 * ⚠⚠ **受付は 1 本だけにする。タブごとに切らない。** AF_UNIX のパスは 107 バイトまでで、
 * タブごとに id (UUID 36 文字) を挟むと 109 バイトになり **実機でだけ繋がらない**。
 * 受付 1 本なら 72 バイトで収まり、どのタブに繋ぐかは最初のフレームで受け取れば足りる。
 *
 * ## フレーム
 *
 * `[種類 1 byte][長さ 2 byte BE][中身]`。生バイトの素通しにすると **広さの変更を伝える隙間が
 * 無い** ので、全部を同じ封筒に入れる。定義は `app/src/main/cpp/z2attach/z2attach.c` と対。
 */
object AttachServer {

    private const val TAG = "AttachServer"

    private const val F_DATA = 0
    private const val F_SIZE = 1
    private const val F_NOTICE = 2
    private const val F_TARGET = 3

    /** 読み取りの塊 ([TerminalSession] の 8192) と同じ。長さ 2 byte に必ず収まる。 */
    private const val MAX_PAYLOAD = 8192

    /** ESC (0x1B)。⚠ ソースに生の制御文字を書かない — 経路の途中で消える。 */
    private const val ESC = "\u001B"

    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile private var server: LocalServerSocket? = null

    /**
     * ⚠⚠ **bind した側を捨てない。** [LocalServerSocket] は渡された fd を **借りるだけ**で、
     * bind した [LocalSocket] を手放すと GC がその finalize で同じ fd を閉じる。閉じても
     * ソケットのファイルは残るので、外からは「ファイルはあるのに繋がらない」
     * (`connect` が ECONNREFUSED) に見える。**繋いだ直後は動き、GC が回った頃に黙る**という
     * 出方をするので原因が掴みにくい (0.8.367 の実機で踏んだ)。
     */
    @Volatile private var bound: LocalSocket? = null

    /** ホスト側の実体。ゲストからは `/root/.z2term/attach.sock`。 */
    fun socketFile(context: Context): File =
        File(context.filesDir, "shared_home/.z2term/attach.sock")

    fun start(context: Context) {
        if (server != null) return
        val appCtx = context.applicationContext
        val sock = socketFile(appCtx)
        runCatching { sock.parentFile?.mkdirs() }
        // ⚠ 前回の残骸を消してから bind する。AF_UNIX はファイルが残っていると EADDRINUSE で
        //   落ち、以後どのタブにも繋げなくなる (プロセスが死んだ後もファイルだけ残る)。
        runCatching { if (sock.exists()) sock.delete() }

        val opened = runCatching {
            val ls = LocalSocket(LocalSocket.SOCKET_STREAM)
            ls.bind(LocalSocketAddress(sock.absolutePath, LocalSocketAddress.Namespace.FILESYSTEM))
            ls to LocalServerSocket(ls.fileDescriptor)
        }.getOrElse { e ->
            Log.w(TAG, "cannot bind ${sock.absolutePath}: ${e.message}")
            return
        }
        val (ls, srv) = opened
        bound = ls
        server = srv
        thread(name = "z2term-attach-accept", isDaemon = true) {
            while (server === srv) {
                val client = runCatching { srv.accept() }.getOrNull() ?: break
                thread(name = "z2term-attach", isDaemon = true) { serve(appCtx, client) }
            }
            // ⚠ 落ちた受付を握ったままにしない。[start] は `server != null` で早々に戻るので、
            //   ここで手放しておかないと以後どこから呼んでも張り直せない。
            if (server === srv) {
                Log.w(TAG, "accept loop ended; released for rebind")
                server = null
                bound = null
                runCatching { srv.close() }
                runCatching { ls.close() }
            }
        }
        Log.i(TAG, "listening on ${sock.absolutePath}")
    }

    fun stop() {
        val srv = server ?: return
        server = null
        val ls = bound
        bound = null
        runCatching { srv.close() }
        // ⚠ bind した側も閉じる。受付だけ閉じると fd が 1 本残り、次に [start] が
        //   ソケットのファイルを消し損ねたとき EADDRINUSE で立ち上がらなくなる。
        runCatching { ls?.close() }
    }

    // --- 1 本の接続の面倒を見る ---------------------------------------------

    private fun serve(context: Context, client: LocalSocket) {
        val input = client.inputStream
        val output = client.outputStream
        val writeLock = Any()
        var detach: (() -> Unit)? = null
        var held = false
        var linked: Pair<String, String>? = null
        try {
            // 最初のフレームは必ず繋ぎ先。
            val first = readFrame(input) ?: return
            if (first.type != F_TARGET) {
                sendFrame(output, writeLock, F_NOTICE, "ERR protocol".toByteArray())
                return
            }
            // 「繋ぎ先」＋改行＋「呼んだ側のタブ id」。id は付かないこともある
            // (SSH ログインや自動化からの呼び出し = どのタブにも属さない)。
            val hello = String(first.payload, Charsets.UTF_8)
            val nl = hello.indexOf('\n')
            val target = if (nl >= 0) hello.substring(0, nl) else hello
            val callerId = if (nl >= 0) hello.substring(nl + 1).trim() else ""
            val m = Z2ApiMsg.of(lang = LocaleHelper.language(context), d = "$")

            val session = onMain { Z2ApiBridge.resolveSession(target) }
            val refusal = refusalFor(session, target, callerId, m)
            if (refusal != null) {
                sendFrame(output, writeLock, F_NOTICE, "ERR $refusal".toByteArray(Charsets.UTF_8))
                return
            }
            val term = session as TerminalSession
            // 輪の見張りに登録する (id が無い呼び出しは辿りようがないので登録しない)。
            if (callerId.isNotEmpty()) {
                linked = callerId to term.id
                link(callerId, term.id)
            }
            sendFrame(
                output, writeLock, F_NOTICE,
                "OK ${term.label.value}".toByteArray(Charsets.UTF_8)
            )

            // PTY の出力をこの接続へ。⚠ 1 本の接続が詰まっても PTY 側は止めない
            // (書けなくなったら、その接続だけ畳む)。
            detach = onMain {
                term.addAttachSink { chunk ->
                    runCatching { sendFrame(output, writeLock, F_DATA, chunk) }
                        .onFailure { runCatching { client.close() } }
                }
            }

            // 繋いでいる間は常駐枠に入れて、作業中に落とされないようにする。
            held = true
            AttachHold.acquire(context)

            // 繋いだ瞬間に真っ黒から始めない。遡れる分と今の画面を色ごと組み直して送る。
            val screen = onMain { renderScreen(term) }
            if (screen.isNotEmpty()) sendFrame(output, writeLock, F_DATA, screen)

            while (true) {
                val f = readFrame(input) ?: break
                when (f.type) {
                    // 繋いだ側から打ったものもブロードキャストの規則で送る (1.0.161)。届いた矢印は
                    // このタブ用に組まれているので、他のタブへはそのタブの形に組み直す。
                    F_DATA -> onMain { com.zerotoship.z2term.workspace.Broadcast.writeEncoded(term, f.payload) }
                    F_SIZE -> {
                        val parts = String(f.payload, Charsets.UTF_8).trim().split(" ")
                        val rows = parts.getOrNull(0)?.toIntOrNull() ?: continue
                        val cols = parts.getOrNull(1)?.toIntOrNull() ?: continue
                        onMain { term.setAttachSize(rows, cols) }
                    }
                    else -> Unit
                }
            }
        } catch (e: Exception) {
            Log.d(TAG, "attach ended: ${e.message}")
        } finally {
            // ⚠ 外し忘れると PTY の出力が閉じた接続へ流れ続け、広さも戻らない。
            runCatching { onMain { detach?.invoke() } }
            if (held) runCatching { AttachHold.release(context) }
            // ⚠ 輪の記録も必ず外す。残すと**もう繋がっていない相手のせいで断られる**ようになり、
            //   アプリを立ち上げ直すまで直らない。
            linked?.let { (from, to) -> unlink(from, to) }
            runCatching { client.close() }
        }
    }

    /**
     * 繋げない理由 (無ければ null)。
     *
     * ⛔ **黙って失敗しない** — `z2-session key` で決めた「送らずに、なぜ送れないかを出す」と
     * 同じ約束。特に「まだ起動していない」は **こちらから勝手に起こさない**
     * (繋いだつもりが OS の初回ダウンロードを始める、を作らない)。
     */
    private fun refusalFor(
        session: Any?,
        target: String,
        callerId: String,
        m: Z2ApiMsg
    ): String? = when {
        session == null -> m.attachNoSuchTab(target)
        session !is TerminalSession -> m.attachNotTerminal
        session.uiState.value.state == TerminalSession.TerminalState.IDLE -> m.attachNotStarted
        session.uiState.value.state == TerminalSession.TerminalState.EXITED -> m.attachExited
        // ⛔ 自分自身。繋ぐと**そのタブの出力がそのタブへ書き戻され続けて止まらない**。
        callerId.isNotEmpty() && callerId == session.id -> m.attachSelf
        // ⛔ 遠回りの同じ罠 (A から B へ繋いでいる状態で、その中から A へ繋ぐ)。
        makesLoop(callerId, session.id) -> m.attachLoop
        else -> null
    }

    // --- 輪の見張り ---------------------------------------------------------
    //
    // ⭐ **繋ぎ方が輪になると暴走する。** A の出力を B へ、B の出力を A へ流すと、
    // 片方が出した 1 文字が永久に往復して増え続ける (自分自身はその最小形)。断るには
    // 「今どのタブがどのタブへ繋いでいるか」だけ分かればよいので、それだけを持つ。
    //
    // ⚠ **同じ組を 2 本繋げる**ことがあるので集合ではなく並びで持つ。集合にすると
    // 1 本外しただけで両方外れたことになり、見張りが緩む。

    /** 呼んだ側のタブ id → 繋ぎ先のタブ id (今つながっているぶんだけ)。 */
    private val links = HashMap<String, MutableList<String>>()

    private fun link(from: String, to: String) {
        synchronized(links) { links.getOrPut(from) { ArrayList(1) }.add(to) }
    }

    private fun unlink(from: String, to: String) {
        synchronized(links) {
            val list = links[from] ?: return
            list.remove(to)
            if (list.isEmpty()) links.remove(from)
        }
    }

    /** [target] から辿っていくと [callerId] へ戻ってくるか (= 輪になるか)。 */
    private fun makesLoop(callerId: String, target: String): Boolean {
        if (callerId.isEmpty()) return false
        synchronized(links) {
            val seen = HashSet<String>()
            val queue = ArrayDeque<String>()
            queue.add(target)
            while (queue.isNotEmpty()) {
                val cur = queue.removeFirst()
                if (cur == callerId) return true
                // ⚠ 既に見た所で止める。輪が既に出来ていた場合にここが回り続けないため。
                if (!seen.add(cur)) continue
                links[cur]?.let { queue.addAll(it) }
            }
        }
        return false
    }

    // --- 画面を色ごと組み直す -----------------------------------------------

    /**
     * 遡れる分 (スクロールバック) と今の画面を SGR 込みで作る。
     *
     * ⚠ `getAllText()` を使わない — あれは平文なので **色と装飾が全部落ちる**。
     * 遡れる分を古い順に流してから今の画面を描くので、流した分は繋いだ側の端末で上へ送られ、
     * そちらの遡れる分に入る (1.1.16。1.1.15 までは今の画面だけで、繋ぐ前のログが読めなかった)。
     * 全画面のソフト (alt screen) の間は、本物と同じく遡れる分が無いので今の画面だけ。
     * ⚠ 組み立てる間はバッファを押さえる (途中で出力が進むと、流した行と画面がずれる)。
     */
    private fun renderScreen(term: TerminalSession): ByteArray = synchronized(term.emulator.buffer) {
        val buf = term.emulator.buffer
        val sb = StringBuilder()
        sb.append(ESC).append("[0m").append(ESC).append("[2J").append(ESC).append("[H")
        var curFg = SgrAttribute.DEFAULT
        var curBg = SgrAttribute.DEFAULT
        val total = buf.totalRows  // 遡れる分 + 画面 (alt screen の間は画面だけ)
        for (r in 0 until total) {
            val row = runCatching { buf.getRow(r) }.getOrNull() ?: continue
            for (c in 0 until row.columns) {
                val cell = row.getCell(c)
                if (cell.wideCont) continue
                if (cell.fgAttr != curFg || cell.bgAttr != curBg) {
                    sb.append(sgrFor(cell.fgAttr, cell.bgAttr))
                    curFg = cell.fgAttr
                    curBg = cell.bgAttr
                }
                sb.append(cell.char)
            }
            sb.append(ESC).append("[0m").append(ESC).append("[K")
            curFg = SgrAttribute.DEFAULT
            curBg = SgrAttribute.DEFAULT
            if (r < total - 1) sb.append("\r\n")
        }
        // カーソルは最後に置く (途中で動かすと組み立て中の位置が残る)。最後の画面ぶんの行が見えているので、画面の中の位置で指せる
        sb.append(ESC).append("[")
            .append(term.emulator.cursorRow + 1).append(";")
            .append(term.emulator.cursorCol + 1).append("H")
        sb.toString().toByteArray(Charsets.UTF_8)
    }

    /**
     * 属性 2 つぶんの SGR。⚠ **必ず `0` (全部戻す) から組む** — 差分だけ出すと、
     * 消し忘れた装飾が以降の行へ延々と尾を引く。
     */
    private fun sgrFor(fg: Int, bg: Int): String {
        val p = ArrayList<String>(8)
        p.add("0")
        if (SgrAttribute.hasFlag(fg, SgrAttribute.FLAG_BOLD)) p.add("1")
        if (SgrAttribute.hasFlag(fg, SgrAttribute.FLAG_ITALIC)) p.add("3")
        if (SgrAttribute.hasFlag(fg, SgrAttribute.FLAG_UNDERLINE)) p.add("4")
        if (SgrAttribute.hasFlag(fg, SgrAttribute.FLAG_BLINK)) p.add("5")
        if (SgrAttribute.hasFlag(fg, SgrAttribute.FLAG_INVERSE)) p.add("7")
        if (SgrAttribute.hasFlag(fg, SgrAttribute.FLAG_STRIKE)) p.add("9")
        when {
            SgrAttribute.isIndexed(fg) -> {
                val i = SgrAttribute.getIndex(fg)
                when {
                    i < 8 -> p.add("${30 + i}")
                    i < 16 -> p.add("${90 + i - 8}")
                    else -> { p.add("38"); p.add("5"); p.add("$i") }
                }
            }
            SgrAttribute.isRgb(fg) -> {
                p.add("38"); p.add("2")
                p.add("${SgrAttribute.getR(fg)}")
                p.add("${SgrAttribute.getG(fg)}")
                p.add("${SgrAttribute.getB(fg)}")
            }
        }
        when {
            SgrAttribute.isIndexed(bg) -> {
                val i = SgrAttribute.getIndex(bg)
                when {
                    i < 8 -> p.add("${40 + i}")
                    i < 16 -> p.add("${100 + i - 8}")
                    else -> { p.add("48"); p.add("5"); p.add("$i") }
                }
            }
            SgrAttribute.isRgb(bg) -> {
                p.add("48"); p.add("2")
                p.add("${SgrAttribute.getR(bg)}")
                p.add("${SgrAttribute.getG(bg)}")
                p.add("${SgrAttribute.getB(bg)}")
            }
        }
        return ESC + "[" + p.joinToString(";") + "m"
    }

    // --- フレームの読み書き --------------------------------------------------

    private class Frame(val type: Int, val payload: ByteArray)

    private fun readFrame(input: InputStream): Frame? {
        val head = ByteArray(3)
        if (!readExact(input, head, 3)) return null
        val len = ((head[1].toInt() and 0xFF) shl 8) or (head[2].toInt() and 0xFF)
        if (len > MAX_PAYLOAD) return null
        val payload = ByteArray(len)
        if (len > 0 && !readExact(input, payload, len)) return null
        return Frame(head[0].toInt() and 0xFF, payload)
    }

    private fun readExact(input: InputStream, buf: ByteArray, len: Int): Boolean {
        var off = 0
        while (off < len) {
            val n = input.read(buf, off, len - off)
            if (n < 0) return false
            off += n
        }
        return true
    }

    /**
     * ⚠ **1 フレームを分割して書かない。** 出力側は PTY 読み取りスレッドと、繋いだ側への
     * 返事とで **同時に書きうる**。混ざると封筒の境目が壊れて相手が同期を失う。
     * 中身が [MAX_PAYLOAD] を超えるときは複数のフレームに割る (割れ目は封筒の外)。
     */
    private fun sendFrame(out: OutputStream, lock: Any, type: Int, payload: ByteArray) {
        var off = 0
        do {
            val n = minOf(MAX_PAYLOAD, payload.size - off)
            val head = byteArrayOf(
                type.toByte(),
                ((n shr 8) and 0xFF).toByte(),
                (n and 0xFF).toByte()
            )
            synchronized(lock) {
                out.write(head)
                if (n > 0) out.write(payload, off, n)
                out.flush()
            }
            off += n
        } while (off < payload.size)
    }

    /** 画面側と同じ前提に乗せるため Main で読む (`z2-session capture` と同じ扱い)。 */
    private fun <T> onMain(block: () -> T): T {
        if (Looper.myLooper() == Looper.getMainLooper()) return block()
        val latch = CountDownLatch(1)
        var result: T? = null
        var error: Throwable? = null
        mainHandler.post {
            try { result = block() } catch (e: Throwable) { error = e } finally { latch.countDown() }
        }
        latch.await(5, TimeUnit.SECONDS)
        error?.let { throw it }
        @Suppress("UNCHECKED_CAST")
        return result as T
    }
}
