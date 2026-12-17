package com.zerotoship.z2term.emulator

/**
 * 今の画面を、色と装飾 (SGR) ごと端末に流せる文字列へ組み直す。
 *
 * 使うのは 2 か所:
 *  - [withScrollback] … `z2-session attach` で繋いだ瞬間 (遡れる分 + 今の画面。1.1.16)。
 *  - [startState] … 再生用の記録 (.cast) を始めた瞬間 (1.2.85)。全画面のソフトは変わった所しか送らないので、
 *    始めの画面が無いと再生の最初が空の画面に差分だけになる。
 *
 * ⚠ 呼ぶ側がバッファを押さえる (`synchronized(emu.buffer)`)。途中で出力が進むと画面がずれる。
 * ⚠ ソースに生の制御文字を書かない — 経路の途中で消える。
 */
internal object ScreenAnsi {
    private const val ESC = "\u001B"

    /**
     * 遡れる分 (スクロールバック) と今の画面。遡れる分を古い順に流してから今の画面を描くので、
     * 流した分は受け取った側の端末で上へ送られ、そちらの遡れる分に入る。
     * 全画面のソフト (alt screen) の間は、本物と同じく遡れる分が無いので今の画面だけ。
     */
    fun withScrollback(emu: TerminalEmulator): String {
        val buf = emu.buffer
        val sb = StringBuilder()
        sb.append(ESC).append("[0m").append(ESC).append("[2J").append(ESC).append("[H")
        appendRows(sb, (0 until buf.totalRows).mapNotNull { runCatching { buf.getRow(it) }.getOrNull() }, eraseTail = true)
        // カーソルは最後に置く (途中で動かすと組み立て中の位置が残る)。最後の画面ぶんの行が見えているので、画面の中の位置で指せる
        sb.append(ESC).append("[").append(emu.cursorRow + 1).append(";").append(emu.cursorCol + 1).append("H")
        return sb.toString()
    }

    /**
     * 再生用の記録の最初に置く、今の画面の状態。遡れる分は入れない (記録の前の話なので)。
     * 全画面のソフトの間は、裏の通常の画面を描いてから別画面 (?1049h) に入って今の画面を描く。
     * そうしないと、ソフトを抜けたときに戻る先が空になる。
     * スクロールの範囲・行末での折り返し・カーソルの位置と表示も合わせる (全画面のソフトは範囲を決めて
     * その中だけ動かすことが多く、合っていないと続きの差分が違う所に描かれる)。
     */
    fun startState(emu: TerminalEmulator): String {
        val buf = emu.buffer
        val sb = StringBuilder()
        // 範囲と折り返しを既定に戻し、消して左上から
        sb.append(ESC).append("[0m").append(ESC).append("[r").append(ESC).append("[?7h")
            .append(ESC).append("[2J").append(ESC).append("[H")
        appendRows(sb, buf.primaryScreenRows().toList(), eraseTail = false)
        val alt = buf.alternateScreenRowsIfActive()
        if (alt != null) {
            // 抜けたときに戻るカーソルの位置 (?1049h が覚える) を合わせてから入る
            sb.append(ESC).append("[").append(emu.altSavedRow + 1).append(";").append(emu.altSavedCol + 1).append("H")
            sb.append(ESC).append("[?1049h").append(ESC).append("[H")
            appendRows(sb, alt.toList(), eraseTail = false)
        }
        if (emu.scrollRegionTop != 0 || emu.scrollRegionBottom != buf.rows - 1)
            sb.append(ESC).append("[").append(emu.scrollRegionTop + 1).append(";").append(emu.scrollRegionBottom + 1).append("r")
        if (!emu.autoWrapOn) sb.append(ESC).append("[?7l")
        sb.append(ESC).append("[").append(emu.cursorRow + 1).append(";").append(emu.cursorCol + 1).append("H")
        if (!emu.cursorVisible) sb.append(ESC).append("[?25l")
        return sb.toString()
    }

    /**
     * 行を順に。行の間は CR LF (最後の行の後には付けない = 画面が送られない)。
     * [eraseTail] は行末を消す (EL)。先に画面全体を消してあるときは送らない — 横幅いっぱいまで書いた直後の EL は、
     * 端末によっては最後の 1 文字を消す (折り返し待ちの位置が最後の列のため)。記録は他の再生ソフトでも開くので避ける。
     */
    private fun appendRows(sb: StringBuilder, rows: List<TerminalRow>, eraseTail: Boolean) {
        var curFg = SgrAttribute.DEFAULT
        var curBg = SgrAttribute.DEFAULT
        rows.forEachIndexed { r, row ->
            for (c in 0 until row.columns) {
                val cell = row.getCell(c)
                // 幅 2 の右半分は飛ばす。ただし低サロゲート (絵文字などの後ろ半分) は文字の一部なので出す
                if (cell.wideCont && !cell.char.isLowSurrogate()) continue
                if (cell.fgAttr != curFg || cell.bgAttr != curBg) {
                    sb.append(sgrFor(cell.fgAttr, cell.bgAttr))
                    curFg = cell.fgAttr
                    curBg = cell.bgAttr
                }
                sb.append(if (cell.placeholder != null) ' ' else cell.char)
            }
            sb.append(ESC).append("[0m")
            if (eraseTail) sb.append(ESC).append("[K")
            curFg = SgrAttribute.DEFAULT
            curBg = SgrAttribute.DEFAULT
            if (r < rows.size - 1) sb.append("\r\n")
        }
    }

    /**
     * 属性 2 つぶんの SGR。⚠ **必ず `0` (全部戻す) から組む** — 差分だけ出すと、
     * 消し忘れた装飾が以降の行へ延々と尾を引く。
     */
    fun sgrFor(fg: Int, bg: Int): String {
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
}
