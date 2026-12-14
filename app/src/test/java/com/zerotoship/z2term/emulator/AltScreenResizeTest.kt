package com.zerotoship.z2term.emulator

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 代替画面を使っている間に大きさが変わっても、通常画面へ戻ったときの位置と中身が合っていること (1.2.44)。
 *
 * 退避したカーソル行を古い行数のまま戻していたため、縮んだ後に戻るとカーソルが画面の外を指し、
 * 次の出力と描画が例外になっていた。
 */
class AltScreenResizeTest {

    private val ESC = "\u001B"

    private fun emu(rows: Int, cols: Int) =
        TerminalEmulator(output = {}, initialRows = rows, initialColumns = cols)

    private fun feed(e: TerminalEmulator, s: String) =
        e.processBytes(s.toByteArray(Charsets.US_ASCII))

    private fun allLines(e: TerminalEmulator) =
        (0 until e.buffer.totalRows).map { e.buffer.getRow(it).toText().trimEnd() }

    /** L0..L51 で画面を埋め、カーソルを最下行に置く。 */
    private fun filled(): TerminalEmulator = emu(52, 20).also { e ->
        feed(e, (0..51).joinToString("\r\n") { "L$it" })
        assertEquals(51, e.cursorRow)
    }

    @Test
    fun shrinkInAlt_thenLeave_keepsCursorAndHistory() {
        val e = filled()
        feed(e, "$ESC[?1049h$ESC[1;1H")
        e.resize(47, 20)
        feed(e, "$ESC[?1049l")

        assertEquals(46, e.cursorRow)
        assertEquals("L51", e.buffer.getScreenRow(e.cursorRow).toText().trimEnd())
        // 押し出した行は捨てずに履歴へ入る。
        assertEquals((0..51).map { "L$it" }, allLines(e))

        // スクロール領域も新しい行数になっていて、続きの出力で流れる。
        feed(e, "\r\nnext")
        assertEquals(46, e.cursorRow)
        assertEquals("next", e.buffer.getScreenRow(46).toText().trimEnd())
        assertEquals((0..51).map { "L$it" } + "next", allLines(e))
    }

    @Test
    fun shrinkAndGrowInAlt_thenLeave_restoresOriginalScreen() {
        val e = filled()
        feed(e, "$ESC[?1049h")
        e.resize(30, 20)
        e.resize(52, 20)
        feed(e, "$ESC[?1049l")

        assertEquals(51, e.cursorRow)
        assertEquals(0, e.buffer.scrollbackSize)
        assertEquals((0..51).map { "L$it" }, allLines(e))
    }

    /** 代替画面の中のスクロールは、これまでどおり履歴に入らない。 */
    @Test
    fun scrollInAlt_doesNotTouchHistory() {
        val e = filled()
        feed(e, "$ESC[?1049h")
        repeat(100) { feed(e, "alt$it\r\n") }
        feed(e, "$ESC[?1049l")
        assertEquals((0..51).map { "L$it" }, allLines(e))
    }

    /** 47 / 1047 はカーソルを退避しないが、裏の通常画面の中身は失わない。 */
    @Test
    fun shrinkInAltWithoutCursorSave_keepsHistory() {
        for (mode in listOf(47, 1047)) {
            val e = filled()
            feed(e, "$ESC[?${mode}h$ESC[1;1H")
            e.resize(47, 20)
            feed(e, "$ESC[?${mode}l")
            assertEquals((0..51).map { "L$it" }, allLines(e))
        }
    }

    /** DECSC で覚えた位置も、縮んだ後に DECRC で画面の外へ戻らない。 */
    @Test
    fun savedCursorIsInsideScreenAfterShrink() {
        val e = filled()
        feed(e, "${ESC}7")
        e.resize(10, 5)
        feed(e, "${ESC}8x")
        assertTrue(e.cursorRow in 0 until 10)
        assertTrue(e.cursorCol in 0..5)
    }
}
