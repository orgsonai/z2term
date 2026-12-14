package com.zerotoship.z2term.proot

import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/** z2-vm の台本のうち、QEMU の返事を読む所。 */
class Z2VmScriptTest {

    /** `info status` の返事を [reply] にして、台本の `vm_status` の答えを取る。 */
    private fun status(reply: String): String {
        assumeTrue("sh が無い環境なのでスキップ", File("/bin/sh").canExecute())
        val function = z2VmScript("en").lines().single { it.startsWith("vm_status()") }
        val p = ProcessBuilder("/bin/sh", "-c", "monitor_ask() { printf '%s\\n' \"\$REPLY\"; }\n$function\nvm_status")
            .redirectErrorStream(true)
        p.environment()["REPLY"] = "QEMU 11.1.4 monitor - type 'help' for more information\n(qemu) info status\n$reply\n(qemu) "
        return p.start().inputStream.bufferedReader().readText().trim()
    }

    /** 読み込み中は「paused (inmigrate)」と返る。paused と読むと、続きから動かせずに止まったままになる (1.2.46)。 */
    @Test
    fun vmStatus_readsTheStateInParentheses() {
        assertEquals("inmigrate", status("VM status: paused (inmigrate)"))
        assertEquals("postmigrate", status("VM status: paused (postmigrate)"))
        assertEquals("paused", status("VM status: paused"))
        assertEquals("running", status("VM status: running"))
        assertEquals("", status(""))
    }
}
