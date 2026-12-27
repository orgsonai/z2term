package com.zerotoship.z2term.service

/**
 * SSH の接続が今使われているか (1.2.201)。[SshPriority] が 3 秒ごとに [update] へ今の値を渡す。
 *
 * つないだまま放置された接続のために Wi-Fi へ送り続けると、一晩で電池が目に見えて減る。最後の操作から
 * [IDLE_MS] たったら「使っていない」とし、次の操作で戻す。
 *
 * ⚠ 通信量では見分けられない。Dropbear の `-K 3` のやり取りと 1 文字の入力は、どちらも 36 バイトほどになる。
 * 端末のある接続は、端末がプログラムに**入力を読まれた時刻**で見る。出力では変わらないので、時計のように
 * 描き直し続ける画面を開いたままでも、操作が無ければ止まる。
 */
internal class SshActivity(private val now: () -> Long) {

    /**
     * 接続 1 本。[inputs] は端末の番号 → 入力が読まれた時刻。端末の無い接続 (コマンドだけ・ファイルの転送) では
     * 空で、そのときは読み書きした量 [bytes] で見る。読めなかった値は null で、使っているものとして扱う。
     */
    data class Connection(val pid: Int, val started: Long, val inputs: Map<Int, Long?>, val bytes: Long?)

    private var before: Map<Pair<Int, Long>, Connection> = emptyMap()
    private var lastUsed = 0L

    /** 今の接続を渡し、最近使われていれば true。新しくつながった接続は、使ったものとして数える。 */
    fun update(connections: List<Connection>): Boolean {
        val used = connections.any { c -> used(before[c.pid to c.started], c) }
        before = connections.associateBy { it.pid to it.started }
        if (used) lastUsed = now()
        return connections.isNotEmpty() && now() - lastUsed < IDLE_MS
    }

    private fun used(old: Connection?, c: Connection): Boolean {
        if (old == null) return true
        if (c.inputs.isNotEmpty()) return c.inputs.any { (tty, at) -> at == null || old.inputs[tty] != at }
        val bytes = c.bytes ?: return true
        return bytes - (old.bytes ?: return true) > TRANSFER_BYTES
    }

    companion object {
        const val IDLE_MS = 2 * 60_000L

        /** 1 回の間 (3 秒) にこれより多く読み書きしたら転送中。何もしない接続は 100 バイトほど。 */
        const val TRANSFER_BYTES = 4096L

        /** `/proc/<pid>/stat` の tty_nr から `/dev/pts/<番号>` の番号を出す。擬似端末でなければ null。 */
        fun ptsNumber(ttyNr: Int): Int? {
            val major = ttyNr shr 8 and 0xfff
            if (major !in 136..143) return null
            return (major - 136 shl 20) + (ttyNr and 0xff or (ttyNr ushr 12 and 0xfff00))
        }
    }
}
