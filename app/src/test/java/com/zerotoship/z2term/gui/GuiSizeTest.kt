package com.zerotoship.z2term.gui

import org.junit.Assert.assertEquals
import org.junit.Test

class GuiSizeTest {
    @Test fun fixedSizeIgnoresAreaAndMagnification() {
        assertEquals(1280 to 720, GuiSize.startSize(GuiSize.DEFAULT, true, 1080, 2100, 1.5f, 1f))
        assertEquals(1920 to 1080, GuiSize.startSize("1920x1080", true, 2100, 1080, 3f, 1f))
    }

    @Test fun fitUsesAreaAndMagnification() {
        assertEquals(720 to 1400, GuiSize.startSize(GuiSize.FIT, true, 1080, 2100, 1.5f, 1f))
        assertEquals(320 to 4096, GuiSize.startSize(GuiSize.FIT, true, 100, 9000, 1f, 1f))
    }

    @Test fun vncAlwaysUsesArea() {
        assertEquals(720 to 1400, GuiSize.startSize("1920x1080", false, 1080, 2100, 1.5f, 1f))
    }

    @Test fun customSizeIsLimited() {
        assertEquals("1366x768", GuiSize.custom("1366", " 768 "))
        assertEquals("320x4096", GuiSize.custom("320", "4096"))
        assertEquals("4096x2048", GuiSize.custom("4096", "2048"))
        for ((w, h) in listOf("319" to "720", "1280" to "4097", "4096" to "2049", "" to "720", "12a" to "720", "-1280" to "720", "99999999999" to "720"))
            assertEquals(null, GuiSize.custom(w, h))
        assertEquals("1366x768", GuiSize.normalize("1366x768"))
        assertEquals(1366 to 768, GuiSize.startSize("1366x768", true, 1080, 2100, 1.5f, 1f))
    }

    @Test fun fixedSizeUsesItsOwnMagnification() {
        assertEquals(853 to 480, GuiSize.startSize("1280x720", true, 1080, 2100, 3f, 1.5f))
        assertEquals(640 to 360, GuiSize.scaled("1280x720", 2f))
        assertEquals(2560 to 1440, GuiSize.scaled("1280x720", 0.5f))
        assertEquals(720 to 1400, GuiSize.startSize(GuiSize.FIT, true, 1080, 2100, 1.5f, 3f))
    }

    @Test fun magnificationKeepsAspectWithinLimits() {
        assertEquals(568 to 320, GuiSize.scaled("1280x720", 3f)) // 高さ 320 で止まる
        for (size in listOf("1920x1080", "4096x2048", "320x4096", "320x320")) for (m in listOf(0.5f, 1f, 1.5f, 3f)) {
            val (w, h) = GuiSize.scaled(size, m)
            assertEquals("$size @ $m", "${w}x$h", GuiSize.custom("$w", "$h"))
        }
    }

    @Test fun unknownValueFallsBackToDefault() {
        for (value in listOf(null, "", "0x0", "wide", "100x100", "9999x720", "1280x720x2")) assertEquals(GuiSize.DEFAULT, GuiSize.normalize(value))
        for (value in GuiSize.OPTIONS) assertEquals(value, GuiSize.normalize(value))
    }
}
