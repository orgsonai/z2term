package com.zerotoship.z2term.proot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

/** 1.2.35 までに入れた OS の権限を直す台本 ([OldInstallPermissions])。 */
class OldInstallPermissionsTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun sh(script: String): String {
        val p = ProcessBuilder("/bin/sh", "-c", script).redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().readText()
        p.waitFor()
        return out.trim()
    }

    private fun put(root: File, path: String, mode: String) {
        val f = File(root, path)
        f.parentFile!!.mkdirs()
        f.writeText("x")
        sh("chmod $mode \"$f\"")
    }

    @Test
    fun opensWhatTheOldInstallerClosedButNotSecrets() {
        val root = tmp.newFolder("it's an os")
        put(root, "usr/bin/ls", "700")
        put(root, "usr/lib/python3/secrets.py", "600")
        put(root, "usr/lib/helper", "4700")
        put(root, "usr/bin/sudo", "4700")
        put(root, "usr/bin/restricted", "4750")
        put(root, "etc/passwd", "600")
        put(root, "etc/pam.d/common-password", "600")
        put(root, "etc/ssh/ssh_config", "600")
        val secret = listOf(
            "etc/shadow", "etc/gshadow-", "etc/sudoers.d/me", "etc/ssh/ssh_host_rsa_key",
            "etc/ssl/private/a.pem", "etc/pacman.d/gnupg/x", "usr/local/etc/app.key",
            "root/note", "home/me/note", "var/lib/mysql/data",
        )
        secret.forEach { put(root, it, "600") }
        File(root, "tmp").mkdirs()
        Files.createSymbolicLink(File(root, "bin").toPath(), File("usr/bin").toPath())
        sh("cd \"$root\" && find . -type d -exec chmod 700 {} +")

        val run = "RFS=\"$root\"\n" + OldInstallPermissions.script()
        assertEquals("", sh(run))

        for (p in listOf(".", "usr", "usr/bin", "usr/bin/ls", "etc", "etc/ssh", "home", "var", "var/lib"))
            assertEquals(p, "755", modeOf(root, p))
        for (p in listOf("usr/lib/python3/secrets.py", "etc/passwd", "etc/pam.d/common-password", "etc/ssh/ssh_config"))
            assertEquals(p, "644", modeOf(root, p))
        assertEquals("1777", modeOf(root, "tmp"))
        assertEquals("4700", modeOf(root, "usr/lib/helper"))
        assertEquals("4755", modeOf(root, "usr/bin/sudo"))
        assertEquals("4750", modeOf(root, "usr/bin/restricted"))
        secret.forEach { assertEquals(it, "600", modeOf(root, it)) }
        for (p in listOf("etc/ssl/private", "etc/sudoers.d", "etc/pacman.d/gnupg", "root", "home/me", "var/lib/mysql"))
            assertEquals(p, "700", modeOf(root, p))
        assertTrue(File(root, OldInstallPermissions.MARKER).exists())

        // 2 回目は何もしない (利用者が後から閉じたものは閉じたまま)
        sh("chmod 700 \"$root/usr/bin/ls\"")
        sh(run)
        assertEquals("700", modeOf(root, "usr/bin/ls"))
    }

    private fun modeOf(root: File, path: String) = sh("stat -c %a \"$root/$path\"")
}
