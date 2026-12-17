package com.zerotoship.z2term.core

import com.zerotoship.z2term.emulator.TerminalBuffer
import com.zerotoship.z2term.emulator.TerminalRow

/**
 * 端末ログ (⚪) の読みやすい形を、**画面から確定した行**で組み立てる (1.2.58)。
 *
 * 1.2.57 までは流れてきたバイト列から 1 行ずつ組み立て直し、カーソル移動・行消し・スクロール範囲を捨てていた。
 * 画面の下の方を描き直す TUI (考え中の表示・入力欄) では、描き直すたびに同じ行が追記され、
 * 画面全体を描き直すものでは会話がまるごと何度も並んだ。カーソル移動の解釈はエミュレータが済ませているので、
 * その結果の画面から「もう書き換わらない行」だけを取る:
 *
 * 1. **画面から出ていった行を書く** ([rowLeft])。上へ押し出された行と、スクロール範囲の上端から外れた行。
 *    描き直している途中の行は画面に残っているので書かれない。折り返した行は 1 行にまとめる。
 * 2. **止めたときは、画面に残っている行も書いて締める** ([finish])。
 * 3. **画面を全部消すとき** ([screenClearing]) は、消す前の画面を「仮の行」として持っておく。
 *    消した後に同じ内容が出し直されたら (画面全体を描き直す TUI・大きさが変わったときの出し直し)、
 *    出し直した側を書かずに仮の行を 1 回だけ書く。出し直されなかったら (シェルの clear など) 仮の行をそのまま書く。
 *    出し直しは、出し直された頭の数行を目印に、それまでに書いた行 + 仮の行から同じ並びを探して見分ける
 *    ([TerminalBuffer.mergeKeptReprint] と同じ考え方。こちらは折り返しをまとめた行で比べるので、
 *    回転で折り返しが変わっても一致する)。
 * 4. **別画面** (エディタなど) は、[keepAlternate] のときだけ、出るときの画面を 1 回書く。
 * 5. **動き続けている行は書かない** (1.2.73、[observe])。全部消す直前の画面と止めたときの画面から、
 *    その場で何度も書き換わっていた行 (座標で描く雨・考え中の回転表示などのアニメーション) を外す。
 *    出力のたびに (多くても [OBSERVE_NANOS] に 1 回) 画面の行を見て、前の中身も今の中身も、もう片方の画面のどこにも
 *    無い書き換えを「その場の書き換え」と数える (スクロールでずれただけの行は、どちらかが別の行にあるので数えない)。
 *    直近 [ANIM_WINDOW_NANOS] に [ANIM_EDITS] 回以上なら動き続けている行とみる。1 秒ごとの時計のような行は残る。
 *
 * 記録を始める前から画面に出ていた行は書かない ([skip] = 始めたときのカーソルより上の行数)。
 * 大きさを広げて履歴から画面へ戻ってきた行も、もう書いたので数えて飛ばす。
 *
 * ⚠ どれもバッファのロックを持ったまま呼ぶ ([TerminalBuffer.LineListener])。ここでは文字を写して
 * [out] に積むだけで、ファイルへは [drain] で取り出した側が書く (書き込みの待ちでロックを持たない)。
 *
 * 弱いところ: 行は画面から出ていったとき (または止めたとき) に初めて書かれるので、画面の行数ぶん遅れて
 * ファイルに出る。アプリが強制終了されると画面に残っていた分は書かれない。全部消した直後に、たまたま
 * それまでと同じ並びの行 (文字のある数行) が出ると、出し直しと見て飛ばすことがある。
 */
internal class ScreenLineRecorder(
    skipTopRows: Int,
    private val keepAlternate: Boolean,
    /** 時計 (ナノ秒)。試験で差し替える。 */
    private val clock: () -> Long = System::nanoTime,
) : TerminalBuffer.LineListener {

    /** 画面の上から数えて、まだ画面に居るがもう書いた (または記録の前からある) 行の数。 */
    private var skip = skipTopRows.coerceAtLeast(0)

    /** 一時停止中 (グループの枠の見出しのボタン)。出ていった行を書かない。 */
    var paused = false
        private set

    private val out = StringBuilder()
    /** 折り返しの途中で出ていった行 (続きはまだ画面に居るか、次に出ていく)。 */
    private val partial = StringBuilder()
    /** 書いた行 (出し直しを見分けるため。古いものから捨てる)。 */
    private val history = ArrayDeque<String>()
    /** 全部消した後の出し直しを見分けている間だけある。 */
    private var matcher: Matcher? = null
    /** 最後に画面を全部消した時刻 (まだなら null)。 */
    private var lastClearAt: Long? = null
    /** 最後に画面を見た時刻と、そのときの各行 ([observe])。 */
    private var lastObserveAt: Long? = null
    private var observedRows: List<String>? = null
    /** 行ごとの「その場の書き換え」の時刻 (直近 [ANIM_WINDOW_NANOS] の分だけ)。 */
    private val edits = HashMap<Int, ArrayDeque<Long>>()

    // ---- バッファからの知らせ ----

    override fun rowLeft(row: TerminalRow, fromTop: Boolean) {
        if (fromTop && skip > 0) { skip--; return }
        if (paused) return
        val text = row.toText()
        // 画面の途中から始まるスクロール範囲 (下のログ欄など) は、はじめは空の行で埋まっている。
        // 流れ始めにその空の行が外れていくだけなので書かない (画面の上から出ていく空行は、本文の段落の区切りなので書く)。
        if (!fromTop && text.isEmpty() && partial.isEmpty()) return
        partial.append(text)
        if (row.wrapped) return
        val line = partial.toString()
        partial.setLength(0)
        accept(line)
    }

    override fun rowsReturned(count: Int) {
        skip += count
    }

    override fun screenClearing(screen: Array<TerminalRow>) {
        val snapshot = screenLines(stillRows(screen))
        edits.clear(); observedRows = null
        skip = 0
        if (paused) return
        // もう消えている画面をまた消した (ESC[2J に続く ESC[3J など)。見分けている途中のものを続ける。
        if (snapshot.isEmpty() && matcher != null) return
        val now = clock()
        val previous = matcher
        // 前に消してからすぐ (描き直しの間隔) にまた消した = 今の画面はアプリの描いた 1 コマ。
        val frame = lastClearAt?.let { now - it < REPAINT_NANOS } == true
        lastClearAt = now
        if (previous != null) {
            // 前に消したときの仮の行が今の画面にも出ている、または前の画面もすぐ消された 1 コマだった
            // = 描き直しの途中。仮の行は書かない (今の画面が次の仮の行として引き継ぐ)。
            // どちらでもなければ、前の画面は本物の中身 (シェルの clear の前など) なので書く。
            val shown = snapshot.filterTo(HashSet()) { it.isNotBlank() }
            if (previous.stash.any { it.isNotBlank() && it in shown } || (frame && previous.frame)) previous.dropStash()
            else previous.finish()
        }
        matcher = if (snapshot.isEmpty() && history.isEmpty()) null else Matcher(snapshot, frame)
    }

    override fun leavingAlternate(screen: Array<TerminalRow>) {
        if (paused || !keepAlternate) return
        screenLines(screen, skipRows = 0, joinPartial = false).forEach { emit(it) }
    }

    // ---- TerminalSession から ----

    /**
     * 出力の塊を画面へ反映した後に呼ぶ (1.2.73)。画面の行を見て、その場で書き換わった行を数える。
     * 多くても [OBSERVE_NANOS] に 1 回 (大量の出力で重くしない)。別画面に居る間は見ない。バッファのロックの中で呼ぶ。
     */
    fun observe(buffer: TerminalBuffer) {
        val now = clock()
        lastObserveAt?.let { if (now - it < OBSERVE_NANOS) return }
        lastObserveAt = now
        if (!buffer.primaryActive) { observedRows = null; return }
        val rows = buffer.primaryScreenRows().map { it.toText() }
        val prev = observedRows
        observedRows = rows
        if (prev == null || prev.size != rows.size) { edits.clear(); return }
        val present = rows.toHashSet()
        val previous = prev.toHashSet()
        for (i in rows.indices) {
            val before = prev[i]
            val after = rows[i]
            // ずれただけ (スクロール) の行は数えない: 前の中身が今の画面のどこかに残っている (範囲の下の方の行)、
            // または今の中身が前の画面のどこかにあった (範囲のいちばん上の行。前の中身は範囲の外へ押し出されて消える。
            // 1.2.80: これを数えていて、ログ欄の本物の行が 1 行外れていた)。空になった・空から書いたのも数えない。
            if (before == after || before.isBlank() || after.isBlank() || before in present || after in previous) continue
            val times = edits.getOrPut(i) { ArrayDeque() }
            times.addLast(now)
            while (times.isNotEmpty() && now - times.first() > ANIM_WINDOW_NANOS) times.removeFirst()
        }
    }

    /** 動き続けている行を除いた画面の行 ([observe])。 */
    private fun stillRows(screen: Array<TerminalRow>): Array<TerminalRow> {
        if (edits.isEmpty()) return screen
        val now = clock()
        val moving = edits.filter { (_, times) -> times.count { now - it <= ANIM_WINDOW_NANOS } >= ANIM_EDITS }.keys
        if (moving.isEmpty()) return screen
        // 上から [skip] 行 (もう書いた・記録の前からある行) は数を変えないよう残す (飛ばす行の数がずれないように)。
        return screen.filterIndexed { i, _ -> i < skip || i !in moving }.toTypedArray()
    }

    /** 書く分を取り出す。無ければ null。バッファのロックの中で呼ぶ。 */
    fun drain(): String? {
        if (out.isEmpty()) return null
        val text = out.toString()
        out.setLength(0)
        return text
    }

    /** 一時停止。再開は [resume]。 */
    fun pause() { paused = true }

    /**
     * 再開。止めていた間に出た行は書かないので、記録を始めたときと同じく、今カーソルより上にある行を飛ばす。
     */
    fun resume(skipTopRows: Int) {
        paused = false
        skip = skipTopRows.coerceAtLeast(0)
        partial.setLength(0)
        matcher = null
    }

    /**
     * 記録を止めるとき。画面に残っている行と (設定があれば) 別画面の中身を書き、書く分を全部返す。
     * バッファのロックの中で呼ぶ。
     */
    fun finish(buffer: TerminalBuffer): String {
        if (!paused) {
            val lines = screenLines(stillRows(buffer.primaryScreenRows()))
            val m = matcher
            if (m != null) { lines.forEach { m.feed(it) }; m.finish() } else lines.forEach { emit(it) }
            buffer.alternateScreenRowsIfActive()?.let { alt ->
                if (keepAlternate) screenLines(alt, skipRows = 0, joinPartial = false).forEach { emit(it) }
            }
        }
        return drain().orEmpty()
    }

    // ---- 中身 ----

    private fun accept(line: String) {
        val m = matcher
        if (m != null) m.feed(line) else emit(line)
    }

    private fun emit(line: String) {
        out.append(line).append('\n')
        history.addLast(line)
        while (history.size > HISTORY_LINES) history.removeFirst()
    }

    /**
     * 画面の行を、折り返しをまとめた行にする。最後の文字のある行まで。上から [skipRows] 行は飛ばす。
     * 折り返しの途中で出ていった行があれば、その続きとしてつなぐ。
     */
    private fun screenLines(screen: Array<TerminalRow>, skipRows: Int = skip, joinPartial: Boolean = true): List<String> {
        val texts = screen.map { it.toText() }
        val last = texts.indexOfLast { it.isNotEmpty() }
        val lines = ArrayList<String>()
        val sb = StringBuilder()
        if (joinPartial && partial.isNotEmpty()) { sb.append(partial); partial.setLength(0) }
        for (i in skipRows.coerceAtLeast(0)..last) {
            sb.append(texts[i])
            if (!screen[i].wrapped || i == last) { lines += sb.toString(); sb.setLength(0) }
        }
        if (sb.isNotEmpty()) lines += sb.toString()
        return lines
    }

    /**
     * 全部消した後の出し直しを見分ける。比べる先は「それまでに書いた行 + 消す前の画面 ([stash])」。
     * 出し直しの頭の [ANCHOR_LINES] 行を目印に同じ並びを探し、見つかればそこから続く間は出し直しとして書かない
     * (仮の行の範囲に入った分は、仮の行のほうを 1 回だけ書く)。食い違ったら、そこからは新しい行として書く。
     * 仮の行の途中で食い違ったなら、残りは描き直していた途中の表示なので捨てる。仮の行に届く前に食い違ったなら、
     * 仮の行は書く。目印が見つからないまま [GIVE_UP_LINES] 行来たら、
     * 出し直しではなかったとして、仮の行とためた行をそのまま書く。
     */
    private inner class Matcher(val stash: List<String>, val frame: Boolean) {
        private val ref: List<String> = ArrayList<String>(history.size + stash.size).apply { addAll(history); addAll(stash) }
        private val stashStart = ref.size - stash.size
        private val pending = ArrayList<String>()
        /** 出し直しと見て突き合わせている位置 (ref の添え字)。探している間は -1。 */
        private var cursor = -1

        fun feed(line: String) {
            if (cursor >= 0) {
                if (cursor < ref.size && ref[cursor] == line) {
                    if (cursor >= stashStart) emit(line)
                    cursor++
                    return
                }
                // 仮の行に届く前に食い違った = 書いた行と偶然そろっただけ。消す前の画面はまだ書いていないので書く。
                // 仮の行の途中で食い違ったときの残りは、描き直していた途中の表示なので捨てる。
                val unseen = if (cursor < stashStart) stash else emptyList()
                end()
                unseen.forEach { emit(it) }
                emit(line)
                return
            }
            pending += line
            if (!search(ANCHOR_LINES) && pending.size >= GIVE_UP_LINES) giveUp()
        }

        /** 終わり (止めたとき・次に全部消したとき)。まだ探していれば短い目印でも探し、無ければ全部書く。 */
        fun finish() {
            if (matcher !== this) return
            if (cursor < 0 && !(pending.isNotEmpty() && (search(ANCHOR_LINES) || search(1)))) { giveUp(); return }
            end()
        }

        /** 仮の行は描き直しの 1 コマだった。ためた行だけ片を付けて、仮の行は書かずに終える。 */
        fun dropStash() {
            if (matcher !== this) return
            if (cursor < 0 && pending.isNotEmpty() && !(search(ANCHOR_LINES) || search(1))) pending.forEach { emit(it) }
            end()
        }

        private fun giveUp() {
            if (matcher !== this) return
            end()
            stash.forEach { emit(it) }
            pending.forEach { emit(it) }
        }

        private fun end() {
            if (matcher === this) matcher = null
        }

        /** ためた行の頭から [n] 行を目印に、比べる先の後ろから同じ並びを探す。見つかれば突き合わせを始める。 */
        private fun search(n: Int): Boolean {
            if (ref.size < n) return false
            val starts = minOf(SEARCH_START_LINES, pending.size - n + 1)
            for (s in 0 until starts) {
                val anchor = pending.subList(s, s + n)
                if (anchor.sumOf { l -> l.count { !it.isWhitespace() } } < ANCHOR_MIN_CHARS) continue
                var p = ref.size - n
                while (p >= 0) {
                    if ((0 until n).all { ref[p + it] == anchor[it] }) {
                        // 目印より前の行: 比べる先にあるもの (「前の分は別のキーで」のような飾り) は捨て、無いものは書く。
                        val known = ref.toHashSet()
                        val head = pending.subList(0, s).filter { it !in known }
                        val rest = pending.subList(s, pending.size).toList()
                        pending.clear()
                        head.forEach { emit(it) }
                        cursor = p
                        rest.forEach { feed(it) }
                        return true
                    }
                    p--
                }
            }
            return false
        }
    }

    companion object {
        /**
         * 「記録の前の分も含める」ときに先頭へ書く分。履歴と、画面のうち上から [skipTopRows] 行
         * (記録の前からあって [ScreenLineRecorder] が飛ばす行)。バッファのロックの中で呼ぶ。
         */
        fun seedText(buffer: TerminalBuffer, skipTopRows: Int): String {
            val count = (buffer.scrollbackSize + skipTopRows).coerceAtMost(buffer.totalRows)
            val sb = StringBuilder()
            for (i in 0 until count) {
                val row = buffer.getRow(i)
                sb.append(row.toText())
                if (!row.wrapped || i == count - 1) sb.append('\n')
            }
            return sb.toString()
        }

        /** 出し直しを見分けるために覚えておく、書いた行の数。 */
        const val HISTORY_LINES = 5000
        /** 目印にする行数と、その行に要る文字の数 (空白を除く)。短いと関係ない行で一致してしまう。 */
        const val ANCHOR_LINES = 3
        const val ANCHOR_MIN_CHARS = 12
        /** 出し直しの頭の何行目までを目印の始まりとして試すか (頭に飾りの行が入るアプリがあるため)。 */
        const val SEARCH_START_LINES = 8
        /** 目印が見つからないまま、これだけ来たら出し直しではないと決める。 */
        const val GIVE_UP_LINES = 40
        /** 画面を全部消す間がこれより短ければ、その間の画面はアプリが描き直している 1 コマと見る。 */
        const val REPAINT_NANOS = 2_000_000_000L
        /** 画面の行を見る最短の間隔 (1.2.73)。 */
        const val OBSERVE_NANOS = 100_000_000L
        /** 動き続けている行とみる「その場の書き換え」の回数と、数える長さ (1.2.73)。 */
        const val ANIM_EDITS = 4
        const val ANIM_WINDOW_NANOS = 2_000_000_000L
    }
}
