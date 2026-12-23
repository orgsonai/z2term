package com.zerotoship.z2term.viewer

import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class ViewerDraftsTest {
    @Test fun draftsAreIsolatedAndStaleWritesFail() {
        val dir = Files.createTempDirectory("draft-test").toFile()
        val key = "a".repeat(64)
        fun call(action: String, revision: String = "", owner: String = key) =
            ViewerDrafts.access(dir, owner, action, 0, revision, "line\ncurve")
        try {
            val revision = call("write")
            assertEquals("line\ncurve", call("read", revision))
            assertTrue(call("list").startsWith("$revision:"))
            assertFalse(call("list", owner = "b".repeat(64)).contains(revision))
            assertTrue(runCatching { call("write") }.isFailure)
            assertTrue(runCatching { call("delete") }.isFailure)
            assertTrue(runCatching { call("write", owner = "../") }.isFailure)
            call("delete", revision)
            assertFalse(call("list").contains(revision))
        } finally { dir.deleteRecursively() }
    }
}
