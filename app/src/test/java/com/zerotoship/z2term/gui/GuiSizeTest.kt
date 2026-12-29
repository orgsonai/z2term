package com.zerotoship.z2term.gui

import org.junit.Assert.assertEquals
import org.junit.Test

class GuiSizeTest {
    @Test fun fixedSizeIgnoresAreaAndMagnification() {
        assertEquals(1280 to 720, GuiSize.startSize(GuiSize.DEFAULT, true, 1080, 2100, 1.5f))
        assertEquals(1920 to 1080, GuiSize.startSize("1920x1080", true, 2100, 1080, 3f))
    }

    @Test fun fitUsesAreaAndMagnification() {
        assertEquals(720 to 1400, GuiSize.startSize(GuiSize.FIT, true, 1080, 2100, 1.5f))
        assertEquals(320 to 4096, GuiSize.startSize(GuiSize.FIT, true, 100, 9000, 1f))
    }

    @Test fun vncAlwaysUsesArea() {
        assertEquals(720 to 1400, GuiSize.startSize("1920x1080", false, 1080, 2100, 1.5f))
    }

    @Test fun customSizeIsLimited() {
        assertEquals("1366x768", GuiSize.custom("1366", " 768 "))
        assertEquals("320x4096", GuiSize.custom("320", "4096"))
        assertEquals("4096x2048", GuiSize.custom("4096", "2048"))
        for ((w, h) in listOf("319" to "720", "1280" to "4097", "4096" to "2049", "" to "720", "12a" to "720", "-1280" to "720", "99999999999" to "720"))
            assertEquals(null, GuiSize.custom(w, h))
        assertEquals("1366x768", GuiSize.normalize("1366x768"))
        assertEquals(1366 to 768, GuiSize.startSize("1366x768", true, 1080, 2100, 1.5f))
    }

    @Test fun unknownValueFallsBackToDefault() {
        for (value in listOf(null, "", "0x0", "wide", "100x100", "9999x720", "1280x720x2")) assertEquals(GuiSize.DEFAULT, GuiSize.normalize(value))
        for (value in GuiSize.OPTIONS) assertEquals(value, GuiSize.normalize(value))
    }
}
