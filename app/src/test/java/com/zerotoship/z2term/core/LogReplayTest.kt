package com.zerotoship.z2term.core

import com.zerotoship.z2term.emulator.ScreenAnsi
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

    @Test fun rapidOutputDoesNotCollapseIntoOneFrame() {
        val events = (0..100).map { Cast.Event(it * 0.01, "o", "a") }
        val plan = CastFrames.build(Cast.Recording(20, 5, events), 1.0, 2.0)
        assertTrue(plan.frames.size >= 20)
        assertTrue(plan.seconds in 0.95..1.0)
        assertEquals(101, plan.frames.sumOf { it.bytes.size })
    }

    @Test fun streamRestoresFontAndGridWithoutStartingAShell() {
        assertNull(Cast.readHeader(Cast.header(96, 59, 0).reader().buffered()).fontSp)
        assertNull(Cast.fontSize("z2-font-sp:NaN"))
        assertNull(Cast.fontSize("z2-font-sp:1000"))
        val file = Files.createTempFile("playback", ".cast").toFile()
        try {
            file.writeText(listOf(
                Cast.header(96, 59, 0, 8.5f),
                Cast.event(0.0, "o", "abc"),
                Cast.event(0.0, "m", Cast.fontMark(12f)),
                Cast.event(0.0, "r", "80x25"),
                Cast.event(0.0, "o", "\u001b[Hdone")
            ).joinToString("\n"))
            val screens = mutableListOf<CastPlayback.Screen>()
            var draws = 0
            kotlinx.coroutines.runBlocking {
                CastPlayback.stream(file, { screens.add(it) }, { draws++ })
            }
            assertEquals(listOf(8.5f, 12f, 12f), screens.map { it.fontSp })
            assertEquals(96, screens.first().cols)
            assertEquals(80, screens.last().emu.buffer.columns)
            assertEquals(25, screens.last().emu.buffer.rows)
            assertEquals(4, screens.last().emu.cursorCol)
            assertTrue(draws > 0)
        } finally {
            file.delete()
        }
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
            val w = CastWriter(file, 20, 5, mask = false, clock = { now }, fontSp = 9f)
            val bytes = "あい\r\n".toByteArray()
            now = 1_000_000_000L; w.output(bytes.copyOfRange(0, 2))
            now = 2_000_000_000L; w.output(bytes.copyOfRange(2, bytes.size))
            now = 2_500_000_000L
            w.fontChanged(9f)
            w.fontChanged(12f)
            w.fontChanged(12f)
            now = 3_000_000_000L; w.resize(30, 6)
            w.close()
            val deadline = System.currentTimeMillis() + 3000
            var rec: Cast.Recording
            do {
                Thread.sleep(20)
                rec = Cast.read(file.readText().reader().buffered())
            } while (rec.events.size < 3 && System.currentTimeMillis() < deadline)
            assertEquals("あい\r\n", rec.events.filter { it.type == "o" }.joinToString("") { it.data })
            assertEquals(9f, rec.fontSp)
            val changed = rec.events.single { it.type == "m" }
            assertEquals(12f, Cast.fontSize(changed.data))
            assertEquals(2.5, changed.seconds, 1e-6)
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
            synchronized(emu.buffer) { live.observe(emu.buffer); live.drain() }?.let { log.append(it) }
            events += Cast.Event(t, "o", s)
        }
        log.append(synchronized(emu.buffer) { emu.buffer.lineListener = null; live.finish(emu.buffer) })
        val dry = LogDryRun.run(Cast.Recording(30, 10, events), keepAlternate = false)
        assertEquals(log.toString(), dry.text)
        assertTrue(dry.text, "line 01 of the listing" in dry.text && "続き 2" in dry.text)
        assertEquals(4, dry.outputs)
    }

    /**
     * 記録の最初に置く今の画面 (1.2.85)。全画面のソフトの最中でも、別の画面に流すと同じ画面・カーソル・
     * スクロールの範囲になり、続きの差分が同じ所に描かれ、ソフトを抜けると同じ通常の画面へ戻る。
     */
    @Test fun startStateRebuildsTheScreen() {
        val a = TerminalEmulator(output = {}, initialRows = 6, initialColumns = 20)
        a.processBytes("one\r\n\u001b[31mtwo\u001b[0m\r\nthree 「全角」".toByteArray())
        a.processBytes("\u001b[?1049h\u001b[2;4Hfull\u001b[2;5r\u001b[4;7H\u001b[?25l".toByteArray())
        val b = TerminalEmulator(output = {}, initialRows = 6, initialColumns = 20)
        b.processBytes(ScreenAnsi.startState(a).toByteArray())
        fun same() {
            assertEquals(a.buffer.getAllText(includeScrollback = false), b.buffer.getAllText(includeScrollback = false))
            assertEquals(a.cursorRow to a.cursorCol, b.cursorRow to b.cursorCol)
        }
        same()
        assertEquals(false, b.cursorVisible)
        assertEquals(a.scrollRegionTop to a.scrollRegionBottom, b.scrollRegionTop to b.scrollRegionBottom)
        val more = "\u001b[5;1H\nnext".toByteArray()          // 範囲の下端で改行 = 範囲の中だけ送られる
        a.processBytes(more); b.processBytes(more)
        same()
        val leave = "\u001b[?1049l".toByteArray()
        a.processBytes(leave); b.processBytes(leave)
        same()
        assertTrue(b.buffer.getAllText(includeScrollback = false), "three 「全角」" in b.buffer.getAllText(includeScrollback = false))
        assertEquals(a.buffer.getScreenRow(1).getCell(0).fgAttr, b.buffer.getScreenRow(1).getCell(0).fgAttr)
    }

    /** 印 ([Cast.START_MARK]) より前は記録の前からあった画面。タブで途中から記録したときと同じ行になる (1.2.85)。 */
    @Test fun dryRunSkipsTheScreenBeforeTheStartMark() {
        val before = "old 1\r\nold 2\r\n$ "
        val after = "ls\r\nnew line\r\n$ "
        val emu = TerminalEmulator(output = {}, initialRows = 6, initialColumns = 20)
        emu.processBytes(before.toByteArray())
        val start = ScreenAnsi.startState(emu)
        // タブ: ここで記録を始める (カーソルより上の行は記録の前の分なので飛ばす)
        val live = ScreenLineRecorder(emu.cursorRow, keepAlternate = false, clock = { 0L })
        synchronized(emu.buffer) { emu.buffer.lineListener = live }
        emu.processBytes(after.toByteArray())
        val log = StringBuilder()
        synchronized(emu.buffer) { live.observe(emu.buffer); live.drain() }?.let { log.append(it) }
        log.append(synchronized(emu.buffer) { emu.buffer.lineListener = null; live.finish(emu.buffer) })
        val events = listOf(
            Cast.Event(0.0, "o", start),
            Cast.Event(0.0, "m", Cast.START_MARK),
            Cast.Event(1.0, "o", after),
        )
        val dry = LogDryRun.run(Cast.Recording(20, 6, events), keepAlternate = false)
        assertEquals(log.toString(), dry.text)
        assertTrue(dry.text, "new line" in dry.text && "old 1" !in dry.text)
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

    /**
     * 座標で描くアニメーション (雨) は、全部消す直前の画面から外す (1.2.73)。止まった見出しと、
     * スクロールで流れるログ欄の行は残す。1 秒ごとに変わる時計の行も残す。
     */
    @Test fun animatedRowsAreLeftOutAtClear() {
        val events = ArrayList<Cast.Event>()
        val rnd = java.util.Random(7)
        events += Cast.Event(0.0, "o", "\u001b[2J\u001b[H")
        var t = 0.0
        var logN = 0
        for (frame in 0 until 75) {        // 3 秒、0.04 秒ごと
            t = frame * 0.04
            val sb = StringBuilder()
            for (row in 1..3) {             // 1〜3 行目: 雨 (毎回ちがう文字)
                sb.append("\u001b[$row;1H")
                repeat(20) { sb.append(if (rnd.nextInt(3) == 0) ('A' + rnd.nextInt(26)) else ' ') }
            }
            sb.append("\u001b[4;1HCLOCK ${(t).toInt()}")      // 4 行目: 1 秒ごとの時計
            sb.append("\u001b[5;1H== HEADER ==")              // 5 行目: 止まった見出し
            if (frame % 10 == 0) {                              // 6〜8 行目: スクロール範囲のログ欄
                logN++
                sb.append("\u001b[6;8r\u001b[8;1H\r\nlog line $logN\u001b[r")
            }
            events += Cast.Event(t, "o", sb.toString())
        }
        events += Cast.Event(t + 0.04, "o", "\u001b[2J\u001b[Hafter\r\n")
        val dry = LogDryRun.run(Cast.Recording(20, 10, events), keepAlternate = false)
        val lines = dry.text.split('\n')
        assertTrue(dry.text, "== HEADER ==" in lines)
        assertTrue(dry.text, lines.any { it.startsWith("CLOCK") })
        // スクロール範囲のログ欄は、消す直前に欄に残っていた行が全部残る (いちばん上の行も。1.2.80)。
        for (n in maxOf(1, logN - 2)..logN) assertTrue(dry.text, "log line $n" in lines)
        // 雨の行 (大文字と空白だけで 20 桁の行) は残らない。
        assertTrue(dry.text, lines.none { it.isNotBlank() && it.all { c -> c == ' ' || c in 'A'..'Z' } && it.length > 8 })
        assertTrue(dry.text, "after" in lines)
    }

    /** 画面での再生 (1.2.76): 近い出力は 1 コマにまとめ、待ちは速さで割って上限で切る。中身は 1 バイトも変えない。 */
    @Test fun replayFramesMergeCloseOutputAndCapWaits() {
        val events = listOf(
            Cast.Event(0.0, "o", "a"), Cast.Event(0.01, "o", "b"),      // 0.01 秒差: 同じコマ
            Cast.Event(1.0, "o", "「c」"),                               // 1 秒後: 次のコマ
            Cast.Event(1.5, "r", "60x20"),
            Cast.Event(30.0, "o", "d"),                                  // 長い放置: 上限で切る
        )
        val plan = CastFrames.build(Cast.Recording(20, 5, events), speed = 2.0, maxWait = 2.0)
        assertEquals(listOf("ab", "「c」", "d"), plan.frames.map { String(it.bytes, Charsets.UTF_8) })
        assertEquals(0.5, plan.frames[1].wait, 1e-9)       // 前のコマの先頭から 1 秒 ÷ 2 倍速
        assertEquals(2.0 + 0.25, plan.frames[2].wait, 1e-9) // 「r」までの 0.25 秒 + 上限の 2 秒
        assertEquals(listOf("60x20"), plan.resizes)
        val line = CastFrames.line(plan.frames[1])
        assertEquals("0.500", line.substringBefore(' '))
        assertEquals("「c」", String(java.util.Base64.getDecoder().decode(line.substringAfter(' ')), Charsets.UTF_8))
    }

    /** MP4 (1.2.77): 動画の中の時刻は再生と同じ縮め方。動画の大きさは途中の大きさの変化も含めた最大で決める。 */
    @Test fun videoTimelineAndLargestSize() {
        val rec = Cast.Recording(46, 30, listOf(
            Cast.Event(1.0, "o", "a"), Cast.Event(1.5, "r", "80x24"), Cast.Event(20.0, "o", "b"), Cast.Event(20.2, "r", "60x40")))
        val t = CastFrames.timeline(rec, speed = 1.0, maxWait = 2.0)
        assertEquals(listOf(1.0, 1.5, 3.5, 3.7), t.map { Math.round(it * 1000) / 1000.0 })
        assertEquals(80 to 40, CastFrames.largestSize(rec))
    }

    /** 書き出しの指定 (1.2.78): 省いた値は形ごとの既定、読めない値・範囲の外は断る。 */
    @Test fun exportOptionsDefaultsAndLimits() {
        assertEquals(ExportOptions(ExportFormat.MP4, 1280, 30), ExportOptions.parse("mp4", null, "-", "", null, null, null))
        assertEquals(ExportOptions(ExportFormat.GIF, 640, 10), ExportOptions.parse("GIF", null, null, null, null, null, null))
        assertEquals(ExportOptions(ExportFormat.GIF, 480, 5, from = 2.0, to = 8.5),
            ExportOptions.parse("gif", "480", "5", "2", "8.5", null, null))
        for (bad in listOf(
            listOf("webm", null, null, null, null), listOf("mp4", "100", null, null, null), listOf("mp4", null, "31", null, null),
            listOf("mp4", null, null, "5", "3"), listOf("mp4", "wide", null, null, null)))
            try { ExportOptions.parse(bad[0]!!, bad[1], bad[2], bad[3], bad[4], null, null); org.junit.Assert.fail(bad.toString()) }
            catch (e: IllegalArgumentException) { /* 断る */ }
    }

    /**
     * 書き出すコマの時刻 (1.2.78): 枠ごとに画面が変わった枠だけ。範囲を切り出すと、始めより前の出来事は画面に当てるだけで、
     * 始めの時点の画面が 0 秒のコマ。終わりより後は出さない。
     */
    @Test fun exportTimelineFramesAndRange() {
        val rec = Cast.Recording(20, 5, (0 until 20).map { Cast.Event(it * 0.05, "o", "x") })   // 0〜0.95 秒に 20 回
        val all = ArrayList<Double>()
        val end = ExportTimeline.run(rec, ExportOptions(ExportFormat.GIF, 640, 10), 1.0, apply = {}, emit = { all += it })
        assertEquals(listOf(0.0, 0.1, 0.2, 0.3, 0.4, 0.5, 0.6, 0.7, 0.8, 0.9), all.map { Math.round(it * 10) / 10.0 })
        assertEquals(1.95, end, 1e-9)                      // 最後の出来事 (0.95) + 1 秒 (コマの区切り 0.9 からは数えない)
        val applied = ArrayList<Int>()
        val part = ArrayList<Double>()
        val partEnd = ExportTimeline.run(rec, ExportOptions(ExportFormat.GIF, 640, 10, from = 0.3, to = 0.6), 1.0,
            apply = { applied += it }, emit = { part += it })
        assertEquals(0, applied.first())                   // 始めより前の出来事も画面に当てる
        assertEquals(listOf(0.0, 0.1, 0.2, 0.3), part.map { Math.round(it * 10) / 10.0 })
        assertEquals(0.3, partEnd, 1e-9)                   // 終わり (0.6) − 始め (0.3)
    }

    /** 指定の長さに収める (1.2.82): 全体 (範囲 + 最後の画面) をちょうどその長さに。元から短ければそのまま。 */
    @Test fun exportTimelineFitsIntoDuration() {
        val rec = Cast.Recording(20, 5, (0..20).map { Cast.Event(it * 0.5, "o", "x") })   // 0〜10 秒
        fun end(o: ExportOptions) = ExportTimeline.run(rec, o, 1.0, apply = {}, emit = {})
        val gif = ExportOptions(ExportFormat.GIF, 640, 10)
        assertEquals(5.5, end(gif.copy(fit = 5.5)), 1e-9)                       // 11 秒 → 5.5 秒
        assertEquals(11.0, end(gif.copy(fit = 60.0)), 1e-9)                     // 短いのでそのまま
        assertEquals(2.5, end(gif.copy(from = 2.0, to = 6.0, fit = 2.5)), 1e-9) // 範囲 4 秒 → 2.5 秒
        assertEquals(4.0, end(gif.copy(from = 2.0, to = 6.0, fit = 10.0)), 1e-9)
        // 最後の出来事がコマの区切りに乗らなくても、ちょうどその長さ (1.2.86。1.2.85 までは最大 1 コマ短かった)。
        val odd = Cast.Recording(20, 5, (0..27).map { Cast.Event(it * 0.37, "o", "x") })   // 0〜9.99 秒
        val mp4 = ExportOptions(ExportFormat.MP4, 1280, 30, fit = 5.0)
        assertEquals(5.0, ExportTimeline.run(odd, mp4, 1.0, apply = {}, emit = {}), 1e-9)
        assertEquals(5.0, ExportTimeline.run(odd, gif.copy(fit = 5.0), 1.0, apply = {}, emit = {}), 1e-9)
    }
}
