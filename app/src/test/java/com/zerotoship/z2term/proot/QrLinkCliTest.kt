package com.zerotoship.z2term.proot

import com.zerotoship.z2term.qr.QrLinks
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files

class QrLinkCliTest {
    @Test fun linkEditsTheSameFileTheAppReads() {
        val home = Files.createTempDirectory("qr-link").toFile()
        try {
            val script = File(home, "z2-qr").apply { writeText(z2ApiScripts().getValue("z2-qr")) }
            fun run(vararg args: String): Pair<Int, String> {
                val p = ProcessBuilder(listOf("sh", script.path) + args).apply { environment()["HOME"] = home.path }
                    .redirectErrorStream(true).start()
                val out = p.inputStream.bufferedReader().readText()
                return p.waitFor() to out
            }
            val file = File(home, ".z2term/qr-links")
            assertEquals(0, run("link", "add", "Example").first)
            assertEquals(0, run("link", "add", "otpauth", "sh", "~/bin/add.sh", "'a b'").first)
            assertEquals(mapOf("example" to null, "otpauth" to "sh ~/bin/add.sh 'a b'"), QrLinks.parse(file.readText()))
            // Adding again replaces the entry instead of duplicating it.
            assertEquals(0, run("link", "add", "example", "cat").first)
            assertEquals(mapOf("example" to "cat", "otpauth" to "sh ~/bin/add.sh 'a b'"), QrLinks.parse(file.readText()))
            // A replaced entry moves to the end.
            assertEquals("otpauth sh ~/bin/add.sh 'a b'\nexample cat\n", run("link").second)
            assertEquals(0, run("link", "remove", "EXAMPLE").first)
            assertEquals(mapOf("otpauth" to "sh ~/bin/add.sh 'a b'"), QrLinks.parse(file.readText()))
            // What the app writes, the command keeps.
            file.writeText(QrLinks.format(mapOf("geo" to null)))
            assertEquals(0, run("link", "add", "sip").first)
            assertEquals(mapOf("geo" to null, "sip" to null), QrLinks.parse(file.readText()))
            for (bad in listOf(listOf("add", "https"), listOf("add", "1x"), listOf("add", "a_b"), listOf("add"),
                listOf("add", "x".repeat(33)), listOf("remove"), listOf("other"), listOf("add", "ok", "a\nb"))) {
                val before = file.readText()
                assertNotEquals(bad.toString(), 0, run("link", *bad.toTypedArray()).first)
                assertEquals(before, file.readText())
            }
        } finally { home.deleteRecursively() }
    }
}
