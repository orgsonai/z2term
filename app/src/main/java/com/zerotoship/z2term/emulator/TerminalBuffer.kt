package com.zerotoship.z2term.emulator

import kotlinx.coroutines.flow.MutableStateFlow

/**
 * ターミナルバッファ。
 *
 * 構造:
 *   - スクロールバック領域 (リングバッファ、Primary スクリーンと連動)
 *   - Primary スクリーン (通常表示、rows × columns)
 *   - Alternate スクリーン (全画面 TUI 用、rows × columns)
 *
 * スクロールバックは Primary がアクティブな間のみ更新される。
 * Alternate がアクティブな間にスクロールしても履歴には残らない。
 */
class TerminalBuffer(
    initialRows: Int,
    initialColumns: Int,
    scrollbackCapacity: Int = 5000
) {
    /** スクロールバック上限行数 (実行時変更可) */
    @set:Synchronized
    var scrollbackCapacity: Int = scrollbackCapacity
        set(value) {
            field = value.coerceAtLeast(0)
            while (scrollback.size > field) { scrollback.removeFirst(); scrollbackDropped++ }
        }
    var rows: Int = initialRows
        private set
    var columns: Int = initialColumns
        private set

    /** Primary スクリーン */
    private var primary: Array<TerminalRow> = Array(initialRows) { TerminalRow(initialColumns) }

    /** Alternate スクリーン */
    private var alternate: Array<TerminalRow> = Array(initialRows) { TerminalRow(initialColumns) }

    /** 現在アクティブなスクリーン */
    private var screen: Array<TerminalRow> = primary

    /** Primary がアクティブか */
    var primaryActive: Boolean = true
        private set

    /**
     * 端末ログ (⚪) が「確定した行」を受け取る口 (1.2.58)。
     *
     * 読みやすい形の記録は、流れてきたバイト列ではなく、この画面から**出ていった行**を書く
     * ([com.zerotoship.z2term.core.ScreenLineRecorder])。描き直す TUI は下の方を何度も書き換えるが、
     * 書き換え中の行は画面から出ていかないので、確定した行だけが 1 回ずつ届く。
     * どれもバッファのロックを持ったまま (エミュレータのスレッドから) 呼ぶ。受け手は文字を写すだけにし、
     * 待たないこと (描画もこのロックを使う)。
     */
    interface LineListener {
        /**
         * Primary の画面から行が出ていく直前 (改行・IND・SU で上へ押し出された、大きさを縮めて履歴へ送った、
         * スクロール範囲の上端から外れた)。[fromTop] は画面の最上行から出たとき (範囲の途中からではない)。
         * 行の削除 (DL) では呼ばない (出ていったのではなく消された)。
         */
        fun rowLeft(row: TerminalRow, fromTop: Boolean)
        /** 大きさを広げて、履歴へ送った行が [count] 行、画面の上へ戻ってきた。 */
        fun rowsReturned(count: Int)
        /** Primary の画面を全部消す直前。[screen] は消す前の画面 (この呼び出しの間だけ読んでよい)。 */
        fun screenClearing(screen: Array<TerminalRow>)
        /** 別画面を出る直前。[screen] は別画面の中身 (この呼び出しの間だけ読んでよい)。 */
        fun leavingAlternate(screen: Array<TerminalRow>)
    }

    @Volatile var lineListener: LineListener? = null

    /** Primary の画面 (別画面に居る間も読む。記録を止めるときの締めに使う)。 */
    @Synchronized
    fun primaryScreenRows(): Array<TerminalRow> = primary

    /** 別画面に居れば、その画面。居なければ null。 */
    @Synchronized
    fun alternateScreenRowsIfActive(): Array<TerminalRow>? = if (primaryActive) null else alternate

    /** 別画面を出る前に、その中身を消すとき (DECRST 1047)。消す前に記録へ渡す。 */
    @Synchronized
    fun noteLeavingAlternate() {
        if (!primaryActive) lineListener?.leavingAlternate(screen)
    }

    /** スクロールバック (リングバッファ) — Primary のみ更新 */
    private val scrollback = ArrayDeque<TerminalRow>(scrollbackCapacity)

    /** スクロールバック行数 */
    @get:Synchronized
    val scrollbackSize: Int get() = if (primaryActive) scrollback.size else 0

    /** 全行数 (スクロールバック + スクリーン) */
    @get:Synchronized
    val totalRows: Int get() = scrollbackSize + rows

    /**
     * 行を取得。
     * index 0 がスクロールバック最古行、totalRows-1 がスクリーン最下行。
     * Alternate アクティブ時はスクロールバックは存在しない。
     */
    @Synchronized
    fun getRow(index: Int): TerminalRow {
        return if (primaryActive && index < scrollback.size) {
            scrollback[index]
        } else {
            screen[index - scrollbackSize]
        }
    }

    /** スクリーン上の行を取得 (0 = 最上行) */
    @Synchronized
    fun getScreenRow(row: Int): TerminalRow {
        require(row in 0 until rows) { "row=$row out of range [0,$rows)" }
        return screen[row]
    }

    /**
     * Alternate スクリーンに切替。
     * @param clear true なら alternate を消去してから使う (DECSET 1049/1047 相当)
     */
    @Synchronized
    fun switchToAlternate(clear: Boolean, fg: Int = SgrAttribute.DEFAULT, bg: Int = SgrAttribute.DEFAULT) {
        if (!primaryActive) return
        if (clear) {
            for (row in alternate) row.clear(fg = fg, bg = bg)
        }
        screen = alternate
        primaryActive = false
        markAllDirty()
    }

    /** Primary スクリーンに復帰 */
    @Synchronized
    fun switchToPrimary() {
        if (primaryActive) return
        lineListener?.leavingAlternate(screen)
        screen = primary
        primaryActive = true
        markAllDirty()
    }

    /**
     * 1 行スクロールアップ。
     * Primary 時はスクリーン最上行をスクロールバックに移し、最下行に空行を追加。
     * Alternate 時は履歴に残さず捨てる。
     */
    @Synchronized
    fun scrollUp(fg: Int = SgrAttribute.DEFAULT, bg: Int = SgrAttribute.DEFAULT) {
        scrollUpRegion(0, rows - 1, fg, bg, saveToScrollback = true)
    }

    private fun appendScrollback(row: TerminalRow) {
        if (scrollbackCapacity <= 0) return
        if (scrollback.size >= scrollbackCapacity) { scrollback.removeFirst(); scrollbackDropped++ }
        scrollback.addLast(row)
    }

    /** 1 行スクロールダウン (逆方向) — スクリーン最下行を捨て最上行に空行 */
    @Synchronized
    fun scrollDown(fg: Int = SgrAttribute.DEFAULT, bg: Int = SgrAttribute.DEFAULT) {
        for (i in rows - 1 downTo 1) {
            screen[i] = screen[i - 1]
        }
        screen[0] = TerminalRow(columns).apply { clear(fg = fg, bg = bg) }
    }

    /** Scroll only the region. LF/IND/SU can retain rows leaving the screen top; DL cannot. */
    @Synchronized
    fun scrollUpRegion(top: Int, bottom: Int, fg: Int = SgrAttribute.DEFAULT, bg: Int = SgrAttribute.DEFAULT,
        saveToScrollback: Boolean = false) {
        if (top < 0 || bottom >= rows || top > bottom) return
        // 記録には、範囲の上端から外れた行も渡す (履歴には入らないが、画面からは二度と見えなくなる)。
        if (saveToScrollback && primaryActive) lineListener?.rowLeft(screen[top], top == 0)
        if (saveToScrollback && top == 0 && primaryActive) appendScrollback(screen[top])
        for (i in top until bottom) {
            screen[i] = screen[i + 1]
        }
        screen[bottom] = TerminalRow(columns).apply { clear(fg = fg, bg = bg) }
    }

    /** 指定範囲でスクロールダウン (逆方向) */
    @Synchronized
    fun scrollDownRegion(top: Int, bottom: Int, fg: Int = SgrAttribute.DEFAULT, bg: Int = SgrAttribute.DEFAULT) {
        if (top < 0 || bottom >= rows || top > bottom) return
        for (i in bottom downTo top + 1) {
            screen[i] = screen[i - 1]
        }
        screen[top] = TerminalRow(columns).apply { clear(fg = fg, bg = bg) }
    }

    /** アクティブスクリーン全消去 */
    @Synchronized
    fun clearScreen(fg: Int = SgrAttribute.DEFAULT, bg: Int = SgrAttribute.DEFAULT) {
        if (primaryActive) lineListener?.screenClearing(screen)
        for (row in screen) row.clear(fg = fg, bg = bg)
    }

    /**
     * リサイズ (両スクリーン + スクロールバックを揃える)。
     *
     * 縮小時はカーソル行 [cursorRow] を必ず保持するため、まず「カーソル行より下の
     * 空行」を捨て、足りなければ「カーソル行より上の行」を scrollback に押し出す。
     *
     * 拡大時は逆に、縮小で scrollback に押し出した行を可能な範囲で画面上部へ戻す
     * (ピンチで一度小さくして戻したとき、上へスクロールアウトした内容を復帰させる)。
     *
     * Alternate がアクティブな間も、裏の Primary と履歴には同じ処理をする (1.2.44)。
     *
     * @param cursorRow **Primary の**カーソル行。縮小時にこの行を残す (≥0)。範囲外なら 0 扱い。
     *        Alternate がアクティブなら、切り替える前に退避した行を渡す。
     * @return Primary のカーソル行の補正量。縮小で scrollback に push した行数は正、拡大で
     *         scrollback から pull した行数は負で返す。emulator はこれを引いて
     *         画面上のカーソル位置を保つ。変化なしは 0。
     */
    @Synchronized
    fun resize(newRows: Int, newColumns: Int, cursorRow: Int = 0): Int {
        if (newRows == rows && newColumns == columns) return 0

        if (newColumns != columns) {
            for (row in primary) row.resize(newColumns)
            for (row in alternate) row.resize(newColumns)
            for (row in scrollback) row.resize(newColumns)
        }

        val pushed = resizePrimaryWithCursor(newRows, newColumns, cursorRow)
        alternate = resizeScreenSimple(alternate, newRows, newColumns)
        screen = if (primaryActive) primary else alternate

        rows = newRows
        columns = newColumns
        markAllDirty()
        return pushed
    }

    /**
     * Primary スクリーンを縮小・拡大する。
     * 縮小時はカーソル行を残し、まず下方の空行を、足りなければ上方を scrollback に出す。
     * 拡大時はまず scrollback の末尾 (新しい履歴) を画面上部へ戻し、足りない分だけ
     * 下部に空行を足す。
     * 戻り値はカーソル補正量 (縮小 push は正、拡大 pull は負、unchanged は 0)。
     */
    private fun resizePrimaryWithCursor(
        newRows: Int,
        newColumns: Int,
        cursorRowHint: Int
    ): Int {
        val old = primary
        if (newRows == old.size) return 0
        if (newRows > old.size) {
            // 拡大: 縮小で scrollback へ押し出した行を、可能な範囲で上部へ戻す。
            val grow = newRows - old.size
            val pulled = minOf(grow, scrollback.size)
            primary = Array(newRows) { i ->
                when {
                    i < pulled -> scrollback[scrollback.size - pulled + i]
                    i - pulled < old.size -> old[i - pulled]
                    else -> TerminalRow(newColumns)
                }
            }
            repeat(pulled) { scrollback.removeLast() }
            if (pulled > 0) lineListener?.rowsReturned(pulled)
            // 出し直しの目印より前の行まで画面へ戻したら、目印は履歴の外を指す。重複を削るのを諦める (1.2.43)。
            // 残すと mergeKeptReprint が無い行を読んで例外になり、タブの読み取りが止まっていた。
            if (keptClearMark >= 0 &&
                keptClearMark - (scrollbackDropped - keptClearDroppedBase) > scrollback.size) keptClearMark = -1
            // 上に pulled 行戻したぶんカーソルは下へずれる → 負の補正量で表現。
            return -pulled
        }
        val removed = old.size - newRows
        val cursor = cursorRowHint.coerceIn(0, old.size - 1)
        // カーソル行より下に何行あるか
        val belowCursor = (old.size - 1 - cursor).coerceAtLeast(0)
        val bottomDrop = minOf(removed, belowCursor)
        val topDrop = removed - bottomDrop
        for (i in 0 until topDrop) {
            lineListener?.rowLeft(old[i], true)
            appendScrollback(old[i])
        }
        primary = Array(newRows) { i -> old[i + topDrop] }
        return topDrop
    }

    /**
     * Alternate スクリーン用 resize (scrollback には影響しない)。
     *
     * 拡大時は下に空行を追加。
     * 縮小時は **下行 (カーソル付近) を残して上行を捨てる**。全画面 TUI は
     * SIGWINCH 受信後すぐ全再描画するが、その redraw が到着するまでの数フレームで
     * カーソル付近が消えると「画面下半分が無くなる」崩れに見える。下を残すことで
     * 再描画到着までの見た目の崩れを最小限にする (旧実装は上を残して下を捨てていた)。
     */
    private fun resizeScreenSimple(
        old: Array<TerminalRow>,
        newRows: Int,
        newColumns: Int
    ): Array<TerminalRow> {
        if (newRows == old.size) return old
        return if (newRows > old.size) {
            Array(newRows) { i ->
                if (i < old.size) old[i] else TerminalRow(newColumns)
            }
        } else {
            val drop = old.size - newRows
            Array(newRows) { i -> old[i + drop] }
        }
    }

    /** 全行をダーティに */
    @Synchronized
    fun markAllDirty() {
        for (row in screen) row.dirty = true
    }

    /** 全行のテキストを文字列で取得 (コピー用) */
    @Synchronized
    fun getAllText(includeScrollback: Boolean = true): String {
        val sb = StringBuilder()
        if (includeScrollback && primaryActive) {
            for (row in scrollback) {
                sb.append(row.toText())
                if (!row.wrapped) sb.append('\n')
            }
        }
        for (i in 0 until rows) {
            sb.append(screen[i].toText())
            if (i < rows - 1) sb.append('\n')
        }
        return sb.toString()
    }

    /**
     * 指定範囲 (行・列、両端含む) のテキストを取得 (wide-cont セルはスキップ)。
     * [joinFitted] が true なら、プログラムが画面の幅に合わせて入れたと見える改行も外す
     * (設定「画面の幅で入った改行を外してコピー」・1.2.16。判定は [fittedJoin])。
     */
    @Synchronized
    fun getRangeText(startRow: Int, startCol: Int, endRow: Int, endCol: Int, joinFitted: Boolean = false): String {
        if (startRow > endRow || startRow !in 0 until totalRows) return ""
        val sb = StringBuilder()
        val lastRow = endRow.coerceAtMost(totalRows - 1)
        var skipIndent = false
        for (r in startRow..lastRow) {
            val row = getRow(r)
            var from = if (r == startRow) startCol else 0
            // 前の行とつないだときは、続きの行の字下げ (プログラムが揃えのために入れた空白) を入れない。
            if (skipIndent) from = maxOf(from, row.firstContentColumn())
            skipIndent = false
            val to = if (r == endRow) endCol + 1 else row.columns
            val lineStart = sb.length
            for (c in from.coerceAtLeast(0) until to.coerceAtMost(row.columns)) {
                val cell = row.getCell(c)
                if (cell.placeholder != null) {
                    // Kitty Unicode placeholder セルはタイル画像なのでテキスト抽出は空白に置換。
                    sb.append(' ')
                } else if (!cell.wideCont || cell.char.isLowSurrogate()) {
                    // wide-cont セルは通常スキップするが、絵文字/CJK 拡張は右セルに低サロゲートを
                    // 持つため、それは出力する (スキップすると孤立サロゲートで文字が壊れる)。
                    sb.append(cell.char)
                }
            }
            // ソフト折り返し行 (row.wrapped) は視覚的に次行へ続く 1 論理行なので、改行を入れず
            // そのまま連結する。ハード行は端末がセルを空白で右端まで埋めるため、行末スペースを
            // 削ってから改行を付ける (これをしないとコピー結果が空白だらけで改行が埋もれる)。
            if (!row.wrapped) {
                while (sb.length > lineStart && sb[sb.length - 1] == ' ') sb.deleteCharAt(sb.length - 1)
                if (r < lastRow) {
                    val sep = if (joinFitted) fittedJoin(row, getRow(r + 1)) else null
                    if (sep != null) {
                        sb.append(sep)
                        skipIndent = true
                    } else {
                        sb.append('\n')
                    }
                }
            }
        }
        return sb.toString()
    }

    /**
     * [row] の行末の改行が「プログラムが画面の幅に合わせて入れたもの」に見えれば、つなぐ文字
     * (日本語などの全角どうしは "" 、それ以外は単語の間の " ") を返す。本物の改行に見えれば null。
     *
     * 端末に届く改行はどちらも同じなので、見た目から推す (1.2.16)。文章を自分で組む
     * プログラムは「次の語が行に入らないときだけ」改行する。そこで、[next] の最初の語
     * (全角なら 1 文字) が [row] の右の空きに入ったはずなら本物の改行とみなす。
     * プログラムが右端に少し余白を取ることがあるので [FIT_SLACK] 桁ぶん甘く見る。
     * ⚠ 推測なので外れることはある。設定で選んだ人だけに効かせ、既定は OFF。
     * 空行・罫線 (表や枠)・箇条書きや見出しで始まる行とはつながない。
     */
    private fun fittedJoin(row: TerminalRow, next: TerminalRow): String? {
        val end = row.contentWidth()
        if (end == 0) return null
        val start = next.firstContentColumn()
        if (start >= next.columns) return null
        val lastWide = row.getCell(end - 1).wideCont
        val lastChar = row.getCell(if (lastWide && end >= 2) end - 2 else end - 1).char
        val firstWide = start + 1 < next.columns && next.getCell(start + 1).wideCont
        val firstChar = next.getCell(start).char
        if (isFrameChar(lastChar) || isFrameChar(firstChar)) return null
        if (startsListOrHeading(next, start)) return null
        val needed = if (firstWide) 2 else 1 + wordCells(next, start)
        val remaining = row.columns - end
        if (remaining >= needed + FIT_SLACK) return null
        return if (lastWide || firstWide) "" else " "
    }

    /** [start] から始まる半角の語の桁数 (空白か全角の文字の手前まで)。 */
    private fun wordCells(row: TerminalRow, start: Int): Int {
        var c = start
        while (c < row.columns) {
            val cell = row.getCell(c)
            if (cell.char == ' ' && !cell.wideCont) break
            if (c > start && c + 1 < row.columns && row.getCell(c + 1).wideCont) break
            c++
        }
        return c - start
    }

    /** 罫線・ブロックの字 (表や入力枠の縁)。ここで切れている行はつながない。 */
    private fun isFrameChar(ch: Char): Boolean = ch in '\u2500'..'\u259F'

    /** 箇条書き (`-` `*` `•` `・` `+` `1.` `1)`)・引用 `>`・見出し `#`・表 `|` で始まる行か。 */
    private fun startsListOrHeading(row: TerminalRow, start: Int): Boolean {
        fun at(c: Int): Char = if (c < row.columns) row.getCell(c).char else ' '
        val ch = at(start)
        if (ch == '#' || ch == '|' || ch == '>' || ch == '•' || ch == '・') return true
        if ((ch == '-' || ch == '*' || ch == '+') && at(start + 1) == ' ') return true
        if (ch in '0'..'9') {
            var c = start
            while (at(c) in '0'..'9') c++
            if ((at(c) == '.' || at(c) == ')') && at(c + 1) == ' ') return true
        }
        return false
    }

    /**
     * 履歴を消した回数 (1.2.0)。読み込みの側が「この塊で履歴が消えたか」を見分けるのに使う
     * ([com.zerotoship.z2term.core.TerminalSession] のさかのぼり位置の保ち方・出し直しの間の表示の据え置き)。
     * 1.2.8 からは、消さずに残した「消して」([noteScrollbackClearKept]) も数える
     * (この後に同じ中身の出し直しが来ることに変わりはないため)。
     */
    @Volatile var scrollbackClears = 0
        private set

    /** スクロールバッククリア */
    @Synchronized
    fun clearScrollback() {
        scrollback.clear()
        scrollbackClears++
        keptClearMark = -1
    }

    /** 上限で履歴の頭から捨てた行の通算 (1.2.8)。[keptClearMark] の位置を補正するのに使う。 */
    private var scrollbackDropped = 0L

    /**
     * 消さずに残した「消して」を受けた時点の履歴の行数 (1.2.8)。ここから後ろがアプリの出し直した分。
     * まだ [mergeKeptReprint] で古い側とのかぶりを削っていなければ 0 以上、無ければ -1。
     */
    private var keptClearMark = -1
    private var keptClearDroppedBase = 0L

    /**
     * 「履歴を消して」を受けたが残したとき (1.2.8)。履歴はそのままで、回数だけ進め、
     * 出し直しが始まる位置を覚える ([mergeKeptReprint] で古い側とのかぶりを削る)。
     */
    @Synchronized
    fun noteScrollbackClearKept() {
        scrollbackClears++
        keptClearMark = scrollback.size
        keptClearDroppedBase = scrollbackDropped
    }

    /**
     * 残した履歴と、アプリが出し直した分のかぶりを削る (1.2.8・利用者の報告)。
     *
     * 大きさが変わると履歴を消して**直近の会話だけ**を出し直すアプリでは、履歴を残すと出し直すたびに
     * 直近の会話がもう一度並び、履歴が膨らんでいった。出し直した分の頭 (いちばん古い所) は、残した
     * 履歴の後ろのほうと同じ文字のはずなので、出し直しの頭から [MERGE_ANCHOR_LINES] 行 (空でない) を
     * 目印にして残した側を後ろから探し、見つかった所から後ろ (= 出し直しとかぶる分) を残した側から削る。
     * 出し直しの頭にある目印より前の行 (「古い分は別のキーで見られる」という 1 行など。残した側に
     * 無いので目印にならなかった行) も、履歴にあるものは削る。
     *
     * 読み込みの側が塊ごとに呼ぶ。出し直しが目印を探せる行数に届くまでは何もせず待つ。
     * 見つからなければ何もしない (残したまま)。⚠ 列数が変わったとき (画面の回転) は折り返しが
     * 変わって一致しないので、かぶりは残る。
     *
     * @param screenRowsUsed 画面のうち出し直しが書かれている行数 (カーソル行 + 1)。
     * @return 削った行数 (0 = 何もしていない)
     */
    @Synchronized
    fun mergeKeptReprint(screenRowsUsed: Int): Int {
        if (keptClearMark < 0) return 0
        if (!primaryActive) return 0
        val mark = keptClearMark - (scrollbackDropped - keptClearDroppedBase).toInt()
        if (mark <= 0 || mark > scrollback.size) { keptClearMark = -1; return 0 }
        val inScrollback = scrollback.size - mark
        val reprintCount = inScrollback + screenRowsUsed.coerceIn(0, rows)
        val need = MERGE_SEARCH_START_LINES + MERGE_ANCHOR_LINES
        if (reprintCount < need) return 0  // まだ出し直しの途中。次の塊で試す
        keptClearMark = -1
        fun reprintText(i: Int): String =
            (if (i < inScrollback) scrollback[mark + i] else screen[i - inScrollback]).toText()
        val lowest = (mark - reprintCount - MERGE_SEARCH_SLACK_LINES).coerceAtLeast(0)
        for (start in 0 until MERGE_SEARCH_START_LINES) {
            val anchor = List(MERGE_ANCHOR_LINES) { reprintText(start + it) }
            if (anchor.sumOf { line -> line.count { !it.isWhitespace() } } < MERGE_ANCHOR_MIN_CHARS) continue
            var p = mark - MERGE_ANCHOR_LINES
            while (p >= lowest) {
                if (scrollback[p].toText() == anchor[0] &&
                    (1 until MERGE_ANCHOR_LINES).all { scrollback[p + it].toText() == anchor[it] }
                ) {
                    // 出し直しの頭の目印より前 (履歴にある分だけ) → 残した側のかぶり、の順で
                    // 後ろから削る (前を先に削ると後ろの位置がずれる)。
                    val headDrop = minOf(start, inScrollback)
                    if (headDrop > 0) scrollback.subList(mark, mark + headDrop).clear()
                    scrollback.subList(p, mark).clear()
                    return headDrop + (mark - p)
                }
                p--
            }
        }
        return 0
    }

    /**
     * Primary / Alternate / scrollback すべての行から画像参照を外す。
     * Kitty graphics の `a=d` (`d=A`) 相当。 画像キャッシュ ([imageCache]) と
     * virtual placement 登録 ([virtualPlacements])、 animation frame ([animations])
     * もクリア。
     */
    @Synchronized
    fun clearAllImages() {
        for (row in primary) row.images.clear()
        for (row in alternate) row.images.clear()
        for (row in scrollback) row.images.clear()
        imageCache.clear()
        virtualPlacements.clear()
        animations.clear()
        animationStates.clear()
        animationRevision.value++
    }

    /**
     * 指定 [imageId] に紐づく全 placement を Primary / Alternate / scrollback から除き、
     * 画像キャッシュ・ virtual placement 登録からも該当エントリを消す。
     * Kitty graphics の `a=d,d=I,I=N`/`d=i,i=N` 相当。
     */
    @Synchronized
    fun deleteImageById(imageId: Int) {
        if (imageId == 0) return  // id=0 は未指定扱いなので一括削除には使わない
        for (row in primary) row.images.removeAll { it.imageId == imageId }
        for (row in alternate) row.images.removeAll { it.imageId == imageId }
        for (row in scrollback) row.images.removeAll { it.imageId == imageId }
        imageCache.remove(imageId)
        virtualPlacements.remove(imageId)
        animations.remove(imageId)
        animationStates.remove(imageId)
        animationRevision.value++
    }

    /**
     * 指定 [imageId] / [placementId] の placement だけを除く。 画像本体 (キャッシュ) は残す。
     * Kitty graphics の `a=d,d=p,i=N,p=N` 相当。 該当 virtual placement があれば併せて消す。
     */
    @Synchronized
    fun deletePlacement(imageId: Int, placementId: Int) {
        for (row in primary) row.images.removeAll { it.imageId == imageId && it.placementId == placementId }
        for (row in alternate) row.images.removeAll { it.imageId == imageId && it.placementId == placementId }
        for (row in scrollback) row.images.removeAll { it.imageId == imageId && it.placementId == placementId }
        virtualPlacements[imageId]?.let { spec ->
            if (spec.placementId == placementId) virtualPlacements.remove(imageId)
        }
    }

    /**
     * 画像キャッシュ (`a=T`/`a=t` で登録された原画像)。 `a=p` で参照、`a=d` 系で削除。
     * key = Kitty graphics の `i=N` (0 は cache 対象外)。
     */
    private val imageCache: MutableMap<Int, android.graphics.Bitmap> = HashMap()

    /** 画像キャッシュを取得 (存在しなければ null)。 */
    @Synchronized
    fun getCachedImage(imageId: Int): android.graphics.Bitmap? =
        if (imageId == 0) null else imageCache[imageId]

    /** 画像キャッシュへ登録 (`a=T` / `a=t` で呼ぶ)。 imageId=0 は登録しない。 */
    @Synchronized
    fun cacheImage(imageId: Int, bitmap: android.graphics.Bitmap) {
        if (imageId == 0) return
        imageCache[imageId] = bitmap
    }

    /**
     * Kitty graphics の virtual placement (`a=p,U=1` / `a=T,U=1`) 登録。
     * key = imageId (24bit)。 簡易実装として 1 image id に 1 placement のみ保持
     * (同一 imageId への再登録は上書き)。 描画は本文中の Unicode placeholder セルから
     * [getVirtualPlacement] で逆引きする。
     */
    private val virtualPlacements: MutableMap<Int, VirtualPlacementSpec> = HashMap()

    /** Virtual placement を登録 (imageId=0 は無視)。 */
    @Synchronized
    fun registerVirtualPlacement(imageId: Int, spec: VirtualPlacementSpec) {
        if (imageId == 0) return
        virtualPlacements[imageId] = spec
    }

    /** Virtual placement を引く (未登録なら null)。 imageId=0 は常に null。 */
    @Synchronized
    fun getVirtualPlacement(imageId: Int): VirtualPlacementSpec? =
        if (imageId == 0) null else virtualPlacements[imageId]

    /**
     * Kitty graphics の animation frame 蓄積。
     * key = imageId (`i=N`、 0 は対象外)、 value = `a=f` で送られた frame の追加順リスト。
     * `imageCache[imageId]` の原画像が **frame 0**、 ここに入っているのが **frame 1 以降**。
     */
    private val animations: MutableMap<Int, MutableList<AnimationFrame>> = HashMap()

    /**
     * 既存の image (`imageCache` に居る原画像) に追加フレームを 1 枚追加する。
     * `imageId == 0` の場合は無視。 frame 0 (原画像) は [cacheImage] 経由なので、 ここで
     * 追加されるのは frame 1 以降。
     * 新しい frame を追加した時点で再生状態を frame 0 から振り直す ([animationStates] を
     * 該当 imageId だけリセット) ことで「最初の frame から正しく再生される」挙動にする。
     */
    @Synchronized
    fun addAnimationFrame(imageId: Int, frame: AnimationFrame) {
        if (imageId == 0) return
        val list = animations.getOrPut(imageId) { ArrayList() }
        list.add(frame)
        animationStates.remove(imageId)
        animationRevision.value++
    }

    /**
     * [animations] が変わるたびに増える番号。描画側はこれを待ち、増えたときだけ
     * [hasActiveAnimations] を見る (待つ側が 100 ms ごとに見回ると、アニメが無い間も
     * メインスレッドとフレームの要求が 1 秒に 10 回起きていた)。
     * 真偽値ではなく番号なのは、待つ側がループを抜けた直後に「消えて、また入った」とき、
     * 同じ値に見えて知らせを取りこぼさないため。
     */
    val animationRevision = MutableStateFlow(0)

    /** Animation frame リストを取得 (未登録なら null)。 imageId=0 は常に null。 */
    @Synchronized
    fun getAnimationFrames(imageId: Int): List<AnimationFrame>? =
        if (imageId == 0) null else animations[imageId]

    /**
     * Animation 再生の per-image 状態。
     *
     *  - [currentFrame]: 0 = `imageCache` の原画像 (frame 0)、 1 以降 = `animations[id][n-1]`。
     *  - [lastSwitchMs]: 現在 frame を表示し始めた wall-clock 時刻 (`System.currentTimeMillis`)。
     *    次の advance で `now - lastSwitchMs >= 現在 frame の delayMs` を満たしたら次フレームへ。
     */
    private class AnimationPlaybackState(var currentFrame: Int, var lastSwitchMs: Long)

    private val animationStates: MutableMap<Int, AnimationPlaybackState> = HashMap()

    /** 動かす対象の animation が 1 件以上あるか (frame 1 以降が登録されているか)。 */
    @Synchronized
    fun hasActiveAnimations(): Boolean {
        for ((_, frames) in animations) if (frames.isNotEmpty()) return true
        return false
    }

    /**
     * 各 animation の再生状態を現在時刻に合わせて進める。
     *  - 状態が初期化されていなければ frame 0 / `lastSwitchMs = nowMs` で作る。
     *  - 現在 frame の delay を超えていれば次 frame へ進める (末尾の次は frame 0 へループ)。
     *  - frame ごとの delay は frame 1+ では `AnimationFrame.delayMs`、 frame 0 は
     *    「次の frame が来るまでの delay」として `animations[id][0].delayMs` を使う
     *    (Kitty の TUI は frame 0 の delay を別途指定しないため frame 1 の delay で代用)。
     *
     * @return 状態が 1 つでも変わったら true (UI 側は invalidate を促す)。
     */
    @Synchronized
    fun advanceAnimations(nowMs: Long): Boolean {
        if (animations.isEmpty()) return false
        var anyChanged = false
        for ((imageId, frames) in animations) {
            if (frames.isEmpty()) continue
            val state = animationStates.getOrPut(imageId) {
                AnimationPlaybackState(currentFrame = 0, lastSwitchMs = nowMs)
            }
            val totalFrames = 1 + frames.size  // frame 0 (= source) + frame 1..N
            // 現在 frame の delay (frame 0 は frames[0].delayMs を流用)。
            val currentDelay = if (state.currentFrame == 0) frames[0].delayMs
            else frames[(state.currentFrame - 1).coerceIn(0, frames.size - 1)].delayMs
            val effectiveDelay = currentDelay.coerceAtLeast(1)
            val elapsed = nowMs - state.lastSwitchMs
            if (elapsed >= effectiveDelay) {
                state.currentFrame = (state.currentFrame + 1) % totalFrames
                state.lastSwitchMs = nowMs
                anyChanged = true
            }
        }
        return anyChanged
    }

    /**
     * [imageId] の **現在 frame** の bitmap を返す。
     *  - animations が無い / frame 0 を再生中 / state 未初期化 → `imageCache[imageId]` を返す
     *  - frame 1 以降 → `animations[imageId][currentFrame - 1].bitmap`
     *  - `imageId == 0` は常に null
     */
    @Synchronized
    fun currentBitmap(imageId: Int): android.graphics.Bitmap? {
        if (imageId == 0) return null
        val state = animationStates[imageId] ?: return imageCache[imageId]
        if (state.currentFrame == 0) return imageCache[imageId]
        val frames = animations[imageId] ?: return imageCache[imageId]
        val idx = state.currentFrame - 1
        if (idx !in frames.indices) return imageCache[imageId]
        return frames[idx].bitmap
    }

    private companion object {
        /** かぶりの目印にする出し直しの行数 (1.2.8・[mergeKeptReprint])。 */
        const val MERGE_ANCHOR_LINES = 3
        /** 目印の 3 行に要る、空白でない文字の数。空行や罫線だけでは決めない。 */
        const val MERGE_ANCHOR_MIN_CHARS = 12
        /** 目印を出し直しの頭から何行目まで探すか。 */
        const val MERGE_SEARCH_START_LINES = 30
        /** 残した側を、出し直しの行数よりどれだけ余分にさかのぼって探すか。 */
        const val MERGE_SEARCH_SLACK_LINES = 2000
        /** 画面の幅で入った改行の判定で、プログラムが右端に取る余白として見込む桁数 ([fittedJoin])。 */
        const val FIT_SLACK = 2
    }
}
