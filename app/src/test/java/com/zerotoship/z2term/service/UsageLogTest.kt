package com.zerotoship.z2term.service

import com.zerotoship.z2term.service.UsageLog.Delta
import com.zerotoship.z2term.service.UsageLog.HOUR_MS
import com.zerotoship.z2term.service.UsageLog.Hour
import com.zerotoship.z2term.service.UsageLog.Proc
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UsageLogTest {

    private val zone = ZoneId.of("Asia/Tokyo")

    /** 2026-12-27 05:00 (日本時間)。 */
    private val five = 1_798_315_200_000L

    @Test fun statLineWithOddNameIsParsed() {
        val p = UsageLog.parseStat("5816 (a) b (c)) S 5793 5816 5816 0 -1 4194304 2096 40075 0 75 2 14 132 158 20 0 1 0 25629244 21315584 746")
        assertEquals(Proc(5816, 5793, 25629244, "a) b (c)", 16, 290), p)
        assertNull(UsageLog.parseStat("broken"))
    }

    @Test fun longSleepIsSpreadOverTheHours() {
        // 5:30 〜 8:00 の 2 時間半で 5%・CPU 150 秒 → 30 分・1 時間・1 時間に 1%・2%・2%
        val out = UsageLog.split(five + 3 * HOUR_MS, Delta(spanMs = 150 * 60_000, dropPct = 5, cpu = mapOf("sh" to 150_000)))
        assertEquals(listOf(five, five + HOUR_MS, five + 2 * HOUR_MS), out.map { it.start })
        assertEquals(listOf(1L, 2L, 2L), out.map { it.delta.dropPct })
        assertEquals(listOf(30_000L, 60_000L, 60_000L), out.map { it.delta.cpu["sh"] })
        assertEquals(150 * 60_000L, out.sumOf { it.delta.spanMs })
    }

    @Test fun splitKeepsTotalsAndDropsEmptySpan() {
        val out = UsageLog.split(five + 7_777_777, Delta(spanMs = 7_654_321, txPackets = 139_201, dropUah = 104_007))
        assertEquals(139_201L, out.sumOf { it.delta.txPackets })
        assertEquals(104_007L, out.sumOf { it.delta.dropUah })
        assertTrue(UsageLog.split(five, Delta()).isEmpty())
    }

    @Test fun jsonRoundTripAndBrokenLine() {
        val h = Hour(five, Delta(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, mapOf("@app" to 9L, "sh+" to 4L, "ts" to 1L)))
        assertEquals(h, UsageLog.parse(h.json()))
        assertNull(UsageLog.parse(h.json().dropLast(3)))
        val odd = Hour(five, Delta(cpu = mapOf("a\"b\\c" to 1L)))
        assertEquals(mapOf("a_b_c" to 1L), UsageLog.parse(odd.json())?.delta?.cpu)
    }

    @Test fun cpuCountsOnlyWhatWasAdded() {
        val before = listOf(Proc(10, 1, 100, "sh", 50, 20))
        val now = listOf(Proc(10, 1, 100, "sh", 55, 27), Proc(11, 10, 900, "python3", 40, 0))
        assertEquals(mapOf("sh" to 5L, "sh+" to 7L, "python3" to 40L), UsageLog.cpuTicks(before, now))
    }

    @Test fun finishedChildIsNotCountedTwice() {
        // 子は前回までに 30、最後は 34 で終わった。親には 34 が足されるが、新しいのは 4 だけ。
        val before = listOf(Proc(10, 1, 100, "sh", 0, 0), Proc(11, 10, 200, "python3", 30, 0))
        assertEquals(mapOf("sh+" to 4L), UsageLog.cpuTicks(before, listOf(Proc(10, 1, 100, "sh", 0, 34))))
        // 孫まで一緒に終わったとき (孫 6・子 30 が数え済み、合計 40 が足された)
        val deep = before + Proc(12, 11, 300, "cc", 6, 0)
        assertEquals(mapOf("sh+" to 4L), UsageLog.cpuTicks(deep, listOf(Proc(10, 1, 100, "sh", 0, 40))))
    }

    @Test fun reusedPidIsANewProcess() {
        val out = UsageLog.cpuTicks(listOf(Proc(10, 1, 100, "old", 500, 0)), listOf(Proc(10, 1, 999, "new", 3, 0)))
        assertEquals(mapOf("new" to 3L), out)
    }

    @Test fun topFoldsTheRest() {
        assertEquals(
            listOf("a" to 9L, "b" to 5L, "@other" to 6L),
            UsageLog.top(mapOf("c" to 2L, "a" to 9L, "b" to 5L, "@other" to 4L, "zero" to 0L), 2),
        )
    }

    @Test fun sameNameBecomesOneLine() {
        assertEquals(
            listOf(UsageLog.Use("bash", 9, 9), UsageLog.Use("sh", 8, 5), UsageLog.Use("@other", 3, 0)),
            UsageLog.uses(mapOf("sh" to 3L, "sh+" to 5L, "bash+" to 9L, "cp" to 2L, "@other" to 1L), 2),
        )
        assertEquals(listOf("0%", "<1%", "33%", "100%"), listOf(0L to 5L, 1L to 1000L, 1L to 3L, 4L to 4L).map { (a, b) -> UsageLog.percent(a, b) })
        assertEquals("-1% +3%", UsageLog.batteryPercent(Delta(dropPct = 1, gainPct = 3, dropUah = 9_000)))
    }

    @Test fun daysFollowLocalTime() {
        // 日本時間の 23 時と翌 0 時は別の日
        val night = five - 6 * HOUR_MS
        val rows = UsageLog.byDay(listOf(Hour(night, Delta(dropPct = 2)), Hour(night + HOUR_MS, Delta(dropPct = 3))), zone)
        assertEquals(listOf("2026-12-26" to 2L, "2026-12-27" to 3L), rows.map { it.label to it.delta.dropPct })
        assertEquals("12-27 05:00", UsageLog.byHour(listOf(Hour(five, Delta())), zone).single().label)
    }

    @Test fun valuesAreReadable() {
        assertEquals("-2% (-104 mAh)", UsageLog.battery(Delta(dropPct = 2, dropUah = 104_000)))
        assertEquals("-1% +3%", UsageLog.battery(Delta(dropPct = 1, gainPct = 3)))
        assertEquals("0%", UsageLog.battery(Delta()))
        assertEquals("1:02:03", UsageLog.clock(3_723_000))
        val table = UsageLog.table(UsageLog.byHour(listOf(Hour(five, Delta(dropPct = 2, dropUah = 104_000, rxBytes = 9_000_000, txBytes = 600_000))), zone),
            listOf("net" to "traffic"), listOf(UsageLog.Use("sh", 5_000, 2_000)), "started here", "processes")
        assertEquals("time         batt   mAh      cpu     lock      ssh    sleep     net", table.lines()[0])
        assertEquals("12-27 05:00   -2%  -104  0:00:00  0:00:00  0:00:00  0:00:00  9.6 MB", table.lines()[1])
        assertEquals(listOf("    0:00:05  100%  sh", " ".repeat(19) + "└ started here 0:00:02"), table.lines().takeLast(2))
    }

    @Test fun overlappingHoldersCountOnce() {
        var now = 0L
        val w = UsageRecorder.Stopwatch { now }
        w.begin("a"); now = 10; w.begin("b"); w.begin("a"); now = 20; w.end("a"); now = 30
        assertEquals(30L, w.total())
        w.end("b"); w.end("b"); now = 99
        assertEquals(30L, w.total())
    }
}
