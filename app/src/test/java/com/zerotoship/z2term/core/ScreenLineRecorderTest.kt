package com.zerotoship.z2term.core

import com.zerotoship.z2term.emulator.TerminalEmulator
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 端末ログ (⚪) の読みやすい形 (1.2.58)。描き直す TUI の出し方を本物のエミュレータへ流し、
 * 「本文の行は 1 回ずつ・描き直しの行は残らない」を確かめる。出し方は調査用のマクロと同じ。
 */
class ScreenLineRecorderTest {

    private class Term(rows: Int, cols: Int) {
        val emu = TerminalEmulator(output = {}, initialRows = rows, initialColumns = cols)
        val log = StringBuilder()
        var rec: ScreenLineRecorder? = null
        fun out(s: String) {
            emu.processBytes(s.toByteArray())
            rec?.let { r -> synchronized(emu.buffer) { r.drain() }?.let { log.append(it) } }
        }
        fun start(keepAlt: Boolean = false) {
            val r = ScreenLineRecorder(if (emu.buffer.primaryActive) emu.cursorRow else 0, keepAlt)
            synchronized(emu.buffer) { emu.buffer.lineListener = r }
            rec = r
        }
        fun stop(): List<String> {
            val r = rec!!
            log.append(synchronized(emu.buffer) { emu.buffer.lineListener = null; r.finish(emu.buffer) })
            return log.toString().split('\n').dropLast(1)
        }
    }

    private fun msg(n: Int) = "● 【確定 %02d】 返事の本文です。全角も混ぜる（あいうえお）".format(n)
    private val end = "● 【確定 終了】"

    private fun assertClean(lines: List<String>, messages: Int, redraw: Int = 0) {
        val marks = lines.flatMap { Regex("【確定 (\\d+|終了)】").findAll(it).map { m -> m.value }.toList() }
        val expected = (1..messages).map { "【確定 %02d】".format(it) } + "【確定 終了】"
        assertEquals(lines.joinToString("\n"), expected, marks)
        assertEquals(lines.joinToString("\n"), redraw, lines.count { "【描き直し】" in it })
    }

    private fun block(f: Int, long: String?) = buildString {
        append("⠋ 考え中… (${f / 10}.${f % 10}s) 【描き直し】")
        if (long != null) append('\n').append(long)
        append("\n\n╭────╮\n│ > 入力欄 【描き直し】\n╰────╯")
    }.replace("\n", "\r\n")

    private fun erase(n: Int) = buildString {
        append("\u001b[2K"); repeat(n - 1) { append("\u001b[1A\u001b[2K") }; append('\r')
    }

    private fun bottom(t: Term, cols: Int, wrap: Boolean, frames: Int = 100) {
        val long = if (wrap) "【描き直し】" + "x".repeat(cols + cols / 2 - 12) else null
        val rows = if (wrap) 7 else 5
        var n = 0
        t.out(block(0, long))
        for (f in 1..frames) {
            t.out(erase(rows))
            if (f % 10 == 0) { n++; t.out(msg(n) + "\r\n") }
            t.out(block(f, long))
        }
        t.out(erase(rows) + end + "\r\n")
    }

    @Test fun `下の数行を描き直しても本文は1回ずつ`() {
        val t = Term(24, 60); t.out("$ run bottom\r\n"); t.start()
        bottom(t, 60, wrap = false)
        assertClean(t.stop(), 10)
    }

    @Test fun `画面の行数より多く出ても本文は1回ずつ`() {
        val t = Term(8, 60); t.start()
        bottom(t, 60, wrap = false, frames = 300)
        assertClean(t.stop(), 30)
    }

    @Test fun `折り返す行を描き直しても本文は1回ずつ`() {
        val t = Term(24, 40); t.start()
        bottom(t, 40, wrap = true)
        assertClean(t.stop(), 10)
    }

    @Test fun `画面全体を消して描き直しても本文は1回ずつ`() {
        val t = Term(24, 60); t.start()
        var n = 0
        for (f in 1..20) {
            if (f % 2 == 0) n++
            t.out("\u001b[H\u001b[2J" + (1..n).joinToString("") { msg(it) + "\r\n" } + "⠋ 全体を描き直し $f 回目 【描き直し】")
        }
        t.out("\r\u001b[2K$end\r\n")
        assertClean(t.stop(), 10)
    }

    @Test fun `遡れる分まで消して全部を出し直しても本文は1回ずつ`() {
        val t = Term(12, 60); t.start()
        var n = 0
        for (f in 1..10) {
            n += 4
            t.out("\u001b[2J\u001b[3J\u001b[H" + (1..n).joinToString("") { msg(it) + "\r\n" } + "⠋ 描き直し $f 回目 【描き直し】")
        }
        t.out("\r\u001b[2K$end\r\n")
        assertClean(t.stop(), 40)
    }

    @Test fun `スクロール範囲の外の状態表示は残らない`() {
        val rows = 24
        val t = Term(rows, 60); t.start()
        t.out("\u001b[H\u001b[2J\u001b[1;${rows - 2}r\u001b[1;1H")
        var n = 0
        for (f in 1..100) {
            if (f % 10 == 0) { n++; t.out(msg(n) + "\r\n") }
            t.out("\u001b7\u001b[${rows - 1};1H\u001b[2K⠋ 状態表示 $f 【描き直し】\u001b[$rows;1H\u001b[2K  入力欄 【描き直し】\u001b8")
        }
        t.out("\u001b7\u001b[${rows - 1};1H\u001b[2K\u001b[$rows;1H\u001b[2K\u001b[r\u001b8$end\r\n")
        assertClean(t.stop(), 10)
    }

    @Test fun `スクロール範囲の中で流れた行は範囲が画面の途中からでも残る`() {
        // 上に飾り、下にログの欄を範囲で流す形 (上の飾りは座標で描き直すだけ)。
        val t = Term(24, 60); t.start()
        t.out("\u001b[r\u001b[2J\u001b[H\u001b[?7l\u001b[12;1H----\u001b[13;24r")
        for (i in 1..30) {
            t.out("\u001b[3;5H【描き直し】$i")
            t.out("\u001b[24;1H\n\u001b[2K" + msg(i))
        }
        t.out("\u001b[r\u001b[?7h\u001b[24;1H\r\n$end\r\n")
        val lines = t.stop()
        // 範囲から外れた行と、止めたときに画面に残っていた行で 1〜30 が 1 回ずつ。上の飾りは止めたときの 1 回だけ。
        val marks = lines.flatMap { Regex("【確定 (\\d+|終了)】").findAll(it).map { m -> m.value }.toList() }
        assertEquals(lines.joinToString("\n"), (1..30).map { "【確定 %02d】".format(it) } + "【確定 終了】", marks)
        assertEquals(lines.joinToString("\n"), 1, lines.count { "【描き直し】" in it })
        // 範囲ははじめ空の行で埋まっている。流れ始めにその空の行が外れても書かない。
        val firstMsg = lines.indexOfFirst { "【確定 01】" in it }
        assertEquals(lines.joinToString("\n"), 0, lines.take(firstMsg).count { it.isBlank() })
    }

    @Test fun `別画面は既定では残らず、設定があれば出るときの画面を1回`() {
        for (keep in listOf(false, true)) {
            val t = Term(24, 60); t.start(keepAlt = keep)
            t.out("\u001b[?1049h\u001b[H\u001b[2J")
            for (f in 1..50) {
                t.out("\u001b[H" + (1..5).joinToString("") { "\u001b[2K【描き直し】 別画面 $it 行目 $f 回目\r\n" })
            }
            t.out("\u001b[?1049l$end\r\n")
            val lines = t.stop()
            assertEquals(lines.joinToString("\n"), if (keep) 5 else 0, lines.count { "【描き直し】" in it })
            assertEquals(1, lines.count { end in it })
        }
    }

    @Test fun `本文が折り返す狭い画面でも本文は1回ずつ`() {
        // 本文の行 (約 52 桁) が 2 行に折り返す幅。消した行に折り返しの印が残ると、次の行とつながっていた。
        val cols = 40
        Term(24, cols).let { t -> t.start(); bottom(t, cols, wrap = false); assertClean(t.stop(), 10) }
        Term(24, cols).let { t -> t.start(); bottom(t, cols, wrap = true); assertClean(t.stop(), 10) }
        Term(12, cols).let { t ->
            t.start()
            var n = 0
            for (f in 1..10) {
                n += 4
                t.out("\u001b[2J\u001b[3J\u001b[H" + (1..n).joinToString("") { msg(it) + "\r\n" } + "⠋ 描き直し $f 回目 【描き直し】")
            }
            t.out("\r\u001b[2K$end\r\n")
            assertClean(t.stop(), 40)
        }
        Term(24, cols).let { t ->
            t.start()
            var n = 0
            for (f in 1..20) {
                if (f % 2 == 0) n++
                t.out("\u001b[H\u001b[2J" + (1..n).joinToString("") { msg(it) + "\r\n" } + "⠋ 全体を描き直し $f 回目 【描き直し】")
            }
            t.out("\r\u001b[2K$end\r\n")
            assertClean(t.stop(), 10)
        }
    }

    @Test fun `行末まで消した行は次の行へ続かない`() {
        val t = Term(5, 10)
        t.out("0123456789ab")           // 1 行目が折り返す
        t.out("\u001b[1;1H\u001b[2K")  // 1 行目を消す
        assertEquals(false, t.emu.buffer.getScreenRow(0).wrapped)
    }

    @Test fun `CRで上書きする進み具合は最後の状態だけ`() {
        val t = Term(24, 60); t.start()
        var n = 0
        for (f in 1..100) {
            t.out("\r進み具合 $f% 【描き直し】")
            if (f % 10 == 0) { n++; t.out("\r\u001b[K" + msg(n) + "\r\n") }
        }
        t.out("\r進み具合 100% 【描き直し】\r\n$end\r\n")
        assertClean(t.stop(), 10, redraw = 1)
    }

    @Test fun `シェルのclearで消えた画面は書く`() {
        val t = Term(24, 60); t.out("$ \r\n"); t.start()
        t.out("$ ls\r\na.txt\r\nb.txt\r\n$ clear\r\n\u001b[H\u001b[2J\u001b[3J$ echo hi\r\nhi\r\n$ ")
        assertEquals(listOf("$ ls", "a.txt", "b.txt", "$ clear", "$ echo hi", "hi", "$"), t.stop())
    }

    @Test fun `記録の前から画面に出ていた行は書かない`() {
        val t = Term(5, 40)
        t.out("old1\r\nold2\r\n$ cmd\r\n"); t.start()
        t.out((1..10).joinToString("") { "new$it\r\n" })
        assertEquals((1..10).map { "new$it" }, t.stop())
    }

    @Test fun `大きさを縮めて戻しても同じ行を2回書かない`() {
        val t = Term(10, 40); t.start()
        t.out((1..8).joinToString("") { "line$it\r\n" })
        t.emu.resize(5, 40)
        t.emu.resize(10, 40)
        t.out((9..20).joinToString("") { "line$it\r\n" })
        assertEquals((1..20).map { "line$it" }, t.stop())
    }
}
