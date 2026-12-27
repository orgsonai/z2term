package com.zerotoship.z2term.proot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** ペインターも、ほかの見本と同じ「1 ファイルに全部入り」であること (1.2.203)。 */
class PainterMacroTest {
    private val html = listOf("src/main/assets/painter.html", "app/src/main/assets/painter.html")
        .map(::File).first { it.isFile }.readText()

    private fun sh(home: File, script: File, vararg args: String): Pair<Int, String> {
        val p = ProcessBuilder(listOf("sh", script.path) + args).redirectErrorStream(true)
            .apply { environment()["HOME"] = home.path }.start()
        val out = p.inputStream.bufferedReader().readText()
        return p.waitFor() to out
    }

    @Test
    fun `painter carries its page and reads no file placed by the app`() {
        val home = Files.createTempDirectory("z2painter").toFile()
        try {
            for (lang in listOf("ja", "en", "de")) {
                val body = z2MacroSamples(lang, html).getValue("painter.sh")
                assertFalse(lang, "/usr/local/share" in body)
                val f = File(home, "painter.sh").apply { writeText(body) }
                assertEquals(lang, 0 to painterPage(html, lang), sh(home, f, "page"))
            }
        } finally { home.deleteRecursively() }
    }

    /** アプリが新しいページを持ってきても、導入したコピーは update を打つまで変わらない。 */
    @Test
    fun `installed painter changes only on update`() {
        val home = Files.createTempDirectory("z2painter").toFile()
        try {
            val src = File(home, "bundled").apply { mkdirs() }
            fun bundle(page: String) {
                val s = mapOf("painter.sh" to z2MacroSamples("en", page).getValue("painter.sh"))
                s.forEach { (n, b) -> File(src, n).writeText(b) }
                File(src, MacroUpdates.IDS).writeText(MacroUpdates.idsText(MacroUpdates.contentIds(s)))
            }
            val cli = File(home, "z2-macro").apply {
                writeText(z2MacroScript("en").replace("/usr/local/share/z2term/macros", src.path))
            }
            val copy = File(home, ".z2term/macros/painter.sh")
            bundle(html)
            val installed = sh(home, cli, "install", "painter").second
            assertTrue(installed, "z2-macro run painter" in installed)
            val first = copy.readText()
            bundle(html.replace("</html>", "<!-- next --></html>"))
            assertEquals(first, copy.readText())
            assertTrue("update" in sh(home, cli, "list").second)
            sh(home, cli, "update")
            assertTrue("<!-- next -->" in copy.readText())
        } finally { home.deleteRecursively() }
    }
}
