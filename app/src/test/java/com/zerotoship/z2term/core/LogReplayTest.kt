package com.zerotoship.z2term.core

import com.zerotoship.z2term.emulator.TerminalEmulator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

/**
 * ログのドライラン (1.2.72)。再生用の記録 (asciicast v2) の読み書きと、記録を見えない画面へ流したとき
 * タブで記録したのと同じ行が出ること。材料は作り物の出し方だけ (個人の道具の記録は入れない)。
 */
class LogReplayTest {

    @Test fun eventsRoundTripWithControlCharacters() {
        val data = "\u001b[2J\u001b[1;1H「全角」 \"quoted\" back\\slash\r\n\ttab\u007f"
        val e = Cast.parseEvent(Cast.event(1.5, "o", data))!!
        assertEquals(1.5, e.seconds, 1e-9)
        assertEquals("o", e.type)
        assertEquals(data, e.data)
        assertEquals(80 to 24, Cast.size("80x24"))
        assertNull(Cast.size("80x"))
        assertNull(Cast.parseEvent("[1.0, \"o\", \"broken"))
    }

    @Test fun readsHeaderAndSkipsBrokenLines() {
        val text = Cast.header(46, 40, 0) + "\n" + Cast.event(0.1, "o", "a") + "\n[2.0, \"o\", \"cut\n" +
            Cast.event(3.0, "r", "80x24") + "\n"
        val skipped = IntArray(1)
        val rec = Cast.read(text.reader().buffered(), skipped)
        assertEquals(46, rec.cols); assertEquals(40, rec.rows)
        assertEquals(listOf("o", "r"), rec.events.map { it.type })
        assertEquals(1, skipped[0])
    }

    /** UTF-8 の途中で切れた塊は、続きと合わせて 1 文字として書く。 */
    @Test fun writerKeepsSplitUtf8Together() {
        val dir = Files.createTempDirectory("cast").toFile()
        try {
            val file = dir.resolve("t.cast")
            var now = 0L
            val w = CastWriter(file, 20, 5, mask = false, clock = { now })
            val bytes = "あい\r\n".toByteArray()
            now = 1_000_000_000L; w.output(bytes.copyOfRange(0, 2))
            now = 2_000_000_000L; w.output(bytes.copyOfRange(2, bytes.size))
            now = 3_000_000_000L; w.resize(30, 6)
            w.close()
            val deadline = System.currentTimeMillis() + 3000
            var rec: Cast.Recording
            do {
                Thread.sleep(20)
                rec = Cast.read(file.readText().reader().buffered())
            } while (rec.events.size < 2 && System.currentTimeMillis() < deadline)
            assertEquals("あい\r\n", rec.events.filter { it.type == "o" }.joinToString("") { it.data })
            assertEquals("30x6", rec.events.last { it.type == "r" }.data)
            assertEquals(3.0, rec.events.last().seconds, 1e-6)
        } finally { dir.deleteRecursively() }
    }

    /** タブで記録した結果 (見えるタブと同じ流れ) と、記録を流し直したドライランの結果が同じ。 */
    @Test fun dryRunMatchesLiveRecording() {
        val chunks = listOf(
            0.0 to "$ ls\r\n",
            0.5 to (1..30).joinToString("") { "line %02d of the listing\r\n".format(it) },
            1.0 to "\u001b[2J\u001b[H画面を消した後の本文\r\n",
            4.0 to "続き 1\r\n続き 2\r\n",
        )
        // 見えるタブと同じ流れ。
        val emu = TerminalEmulator(output = {}, initialRows = 10, initialColumns = 30)
        var now = 0L
        val live = ScreenLineRecorder(0, keepAlternate = false, clock = { now })
        synchronized(emu.buffer) { emu.buffer.lineListener = live }
        val log = StringBuilder()
        val events = ArrayList<Cast.Event>()
        for ((t, s) in chunks) {
            now = (t * 1e9).toLong()
            emu.processBytes(s.toByteArray())
            emu.mergeKeptReprint()
            synchronized(emu.buffer) { live.drain() }?.let { log.append(it) }
            events += Cast.Event(t, "o", s)
        }
        log.append(synchronized(emu.buffer) { emu.buffer.lineListener = null; live.finish(emu.buffer) })
        val dry = LogDryRun.run(Cast.Recording(30, 10, events), keepAlternate = false)
        assertEquals(log.toString(), dry.text)
        assertTrue(dry.text, "line 01 of the listing" in dry.text && "続き 2" in dry.text)
        assertEquals(4, dry.outputs)
    }

    /** 大きさの変化を記録どおりに当てる (当てないと、広い画面で出した行が折り返す)。 */
    @Test fun dryRunAppliesResizes() {
        val long = "x".repeat(50)
        val events = listOf(Cast.Event(0.0, "r", "60x5"), Cast.Event(0.1, "o", "$long\r\n"))
        val dry = LogDryRun.run(Cast.Recording(20, 5, events), keepAlternate = false)
        assertEquals("$long\n", dry.text)
        assertEquals(1, dry.resizes)
    }

    @Test fun diffShowsRemovedAndAddedLines() {
        val d = LineDiff.diff(listOf("a", "b", "c", "d"), listOf("a", "c", "x", "d"))
        assertEquals(1, d.removed); assertEquals(1, d.added)
        assertEquals(listOf("@@ line 2", "-b", "+x"), d.lines)
        assertEquals(0, LineDiff.diff(listOf("a"), listOf("a")).added)
    }
}
