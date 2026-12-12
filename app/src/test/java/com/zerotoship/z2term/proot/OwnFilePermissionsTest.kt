package com.zerotoship.z2term.proot

import org.junit.Assert.assertEquals
import org.junit.Test

class OwnFilePermissionsTest {
    private fun of(octal: String, directory: Boolean) =
        Integer.toOctalString(OwnFilePermissions.readableByAll(octal.toInt(8), directory))

    @Test
    fun addsReadButNeverWrite() {
        assertEquals("644", of("600", false))
        assertEquals("744", of("700", false))
        assertEquals("755", of("700", true))
    }

    @Test
    fun keepsWhatIsAlreadyThere() {
        assertEquals("755", of("755", false))
        assertEquals("1777", of("1777", true))
    }
}
