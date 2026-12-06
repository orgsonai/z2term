package com.zerotoship.z2term.gui.direct

import org.junit.Assert.*
import org.junit.Test

class X11KeymapTest {
    // keycodes 8..12, two keysyms each: 'a'/'A', '1'/'!', Shift_L, empty, empty
    private fun keymap(previous: List<Int> = emptyList()) = X11Keymap(
        minKeycode = 8,
        keysymsPerKeycode = 2,
        keysyms = intArrayOf('a'.code, 'A'.code, '1'.code, '!'.code, 0xFFE1, 0, 0, 0, 0, 0),
        previousSpare = previous,
    )

    @Test fun findsUnshiftedAndShiftedKeysyms() {
        val map = keymap()
        assertEquals(X11Keymap.Key(8, shifted = false), map.find('a'.code))
        assertEquals(X11Keymap.Key(8, shifted = true), map.find('A'.code))
        assertEquals(X11Keymap.Key(9, shifted = true), map.find('!'.code))
        assertEquals(X11Keymap.Key(10, shifted = false), map.find(0xFFE1))
        assertNull(map.find(0x01003042))
        assertEquals(2, map.spareCount)
    }

    @Test fun placesMissingKeysymsOnBothLevelsOfTheLeastRecentlyUsedSpareKeycode() {
        val map = keymap()
        val first = map.assign(0x01003042, emptySet(), now = 1_000)!!
        assertEquals(11, first.keycode)
        assertEquals(1_000, first.notBefore)
        assertArrayEquals(intArrayOf(0x01003042, 0x01003042), map.row(first))
        assertEquals(X11Keymap.Key(11, shifted = false), map.find(0x01003042))
        val second = map.assign(0x01003044, emptySet(), now = 1_010)!!
        assertEquals(12, second.keycode)
        // Typing the first one again keeps it; the next new keysym takes the older keycode 12.
        map.used(11, 1_020)
        assertEquals(12, map.assign(0x01003046, emptySet(), now = 2_000)!!.keycode)
        assertNull(map.find(0x01003044))
    }

    @Test fun neverReassignsAHeldKeycode() {
        val map = keymap()
        map.assign(0x01003042, emptySet(), now = 0)
        assertEquals(12, map.assign(0x01003044, setOf(11), now = 0)!!.keycode)
        assertNull(map.assign(0x01003046, setOf(11, 12), now = 0))
    }

    @Test fun reassignsAKeycodeOnlyAfterTheReuseDelaySinceItsLastPressOrRelease() {
        val map = keymap()
        map.assign(0x01003042, emptySet(), now = 1_000) // 11
        map.assign(0x01003044, emptySet(), now = 1_000) // 12
        map.used(11, 1_030) // released
        map.used(12, 1_040)
        // Both spare keycodes were used moments ago: the third keysym waits for keycode 11.
        val third = map.assign(0x01003046, emptySet(), now = 1_050)!!
        assertEquals(11, third.keycode)
        assertEquals(1_030 + X11Keymap.REUSE_MILLIS, third.notBefore)
        // The wait counts as a use, so the next one waits for keycode 12 and then 11 again.
        assertEquals(1_040 + X11Keymap.REUSE_MILLIS, map.assign(0x01003048, emptySet(), now = 1_060)!!.notBefore)
        assertEquals(third.notBefore + X11Keymap.REUSE_MILLIS, map.assign(0x0100304A, emptySet(), now = 1_070)!!.notBefore)
    }

    @Test fun keycodesAssignedBeforeAReloadStaySpare() {
        val map = X11Keymap(8, 1, intArrayOf('a'.code, 0x01003042, 0), previousSpare = listOf(9))
        assertTrue(map.isSpare(9))
        assertTrue(map.isSpare(10))
        assertFalse(map.isSpare(8))
        assertEquals(X11Keymap.Key(9, shifted = false), map.find(0x01003042))
    }
}
