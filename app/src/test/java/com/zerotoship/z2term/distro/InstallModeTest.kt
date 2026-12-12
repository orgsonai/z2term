package com.zerotoship.z2term.distro

import org.junit.Assert.assertEquals
import org.junit.Test

/** OS の展開で付ける権限 ([DistroInstaller.installMode]・1.2.36)。 */
class InstallModeTest {

    private fun file(octal: String) = Integer.toOctalString(DistroInstaller.installMode(octal.toInt(8), false))
    private fun dir(octal: String) = Integer.toOctalString(DistroInstaller.installMode(octal.toInt(8), true))

    @Test
    fun ordinaryModesAreKept() {
        assertEquals("755", file("755"))
        assertEquals("644", file("644"))
        assertEquals("600", file("600"))
        assertEquals("755", dir("755"))
        assertEquals("700", dir("700"))
    }

    @Test
    fun groupAndOtherWriteIsDropped() {
        assertEquals("755", file("777"))
        assertEquals("644", file("666"))
        assertEquals("755", dir("777"))
    }

    @Test
    fun stickyFoldersStayWritable() {
        assertEquals("1777", dir("1777"))
    }

    @Test
    fun setuidAndSetgidAreKeptOnFiles() {
        assertEquals("4755", file("4755"))
        assertEquals("2755", file("2755"))
        assertEquals("4511", file("4111"))
    }

    @Test
    fun ownerCanAlwaysReadAndEnter() {
        assertEquals("400", file("0"))
        assertEquals("755", dir("555"))
    }
}
