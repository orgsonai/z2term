package com.zerotoship.z2term.capture

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class CaptureEngineTest {
    private fun best(w: Int, h: Int, supported: (Int, Int) -> Boolean) = CaptureEngine.videoSizes(w, h, supported).firstOrNull()

    @Test fun `video keeps the screen size when the encoder takes it`() =
        assertEquals(1080 to 2400, best(1080, 2400) { _, _ -> true })

    @Test fun `limits given for landscape only also cover portrait`() =
        assertEquals(1080 to 2400, best(1080, 2400) { w, h -> w <= 2560 && h <= 1440 })

    @Test fun `odd sizes are rounded down to even`() =
        assertEquals(1078 to 2398, best(1079, 2399) { _, _ -> true })

    @Test fun `video shrinks until the encoder takes it`() =
        assertEquals(810 to 1800, best(1080, 2400) { w, h -> maxOf(w, h) <= 1920 })

    @Test fun `falls back to multiples of 16`() =
        assertEquals(1072 to 2400, best(1080, 2400) { w, h -> w % 16 == 0 && h % 16 == 0 })

    @Test fun `smaller sizes stay available if the encoder refuses at the start`() {
        val sizes = CaptureEngine.videoSizes(1080, 2400) { _, _ -> true }
        assertEquals(1080 to 2400, sizes.first())
        assertEquals(sizes.sortedByDescending { it.first * it.second }, sizes)
        assertEquals(emptyList<Pair<Int, Int>>(), CaptureEngine.videoSizes(1080, 2400) { _, _ -> false })
    }

    @Test fun `audio time follows the sample count, not the read time`() {
        val clock = AudioClock(1000, 0)
        assertEquals(0L, clock.next(100, 100_000))
        // まとめて遅れて読めても、音の長さどおりに並ぶ。
        assertEquals(100_000L, clock.next(100, 900_000))
        assertEquals(200_000L, clock.next(100, 900_000))
    }

    @Test fun `audio time jumps forward after samples were lost`() {
        val clock = AudioClock(1000, 0)
        clock.next(100, 100_000)
        assertEquals(4_900_000L, clock.next(100, 5_000_000))
        assertEquals(5_000_000L, clock.next(100, 5_100_000))
    }

    @Test fun `saved path is the one seen from the terminal`() {
        assertEquals("/sdcard/Movies/z2term/a.mp4",
            CaptureOutput.guestPath("/storage/emulated/0/Movies/z2term/a.mp4", "/storage/emulated/0"))
        assertEquals("/storage/1234/a.mp4", CaptureOutput.guestPath("/storage/1234/a.mp4", "/storage/emulated/0"))
    }

    @Test fun `limits are checked`() {
        assertEquals(0L, CaptureRuntime.limit(""))
        assertEquals(90L, CaptureRuntime.limit("90"))
        for (bad in listOf("0", "-1", "abc", "86401")) {
            assertThrows(IllegalArgumentException::class.java) { CaptureRuntime.limit(bad) }
        }
    }
}
