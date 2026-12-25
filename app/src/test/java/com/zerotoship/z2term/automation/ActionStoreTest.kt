package com.zerotoship.z2term.automation

import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files

class ActionStoreTest {
    @Test fun invalidReplacementKeepsSavedMacroAndScreen() {
        val dir = Files.createTempDirectory("action-store").toFile()
        try {
            val store = ActionStore(dir)
            val screen = ActionDefinition.Screen(100, 200, 0)
            val saved = store.save("sample", "version=1\nscreen=current\ntap px 2 3", screen)
            try { store.save("sample", "version=1\nunknown", screen); fail("Invalid save accepted") }
            catch (_: IllegalArgumentException) { }
            assertEquals(ActionDefinition.CURRENT_TARGET, (saved.steps.single() as ActionDefinition.Step.Stroke).target)
            assertEquals(saved, store.read("sample"))
            assertEquals(listOf("sample"), ActionStore(dir).names())
            assertFalse(dir.listFiles().orEmpty().any { it.name.endsWith(".tmp") })
            store.delete("sample")
            assertTrue(store.names().isEmpty())
        } finally { dir.deleteRecursively() }
    }
    @Test fun refusesPathTraversalAndSymlinkDestinations() {
        val dir = Files.createTempDirectory("action-paths").toFile()
        try {
            val store = ActionStore(dir)
            val screen = ActionDefinition.Screen(100, 200, 0)
            val original = dir.resolve("original").apply { writeText("keep") }
            Files.createSymbolicLink(dir.resolve("link.actions").toPath(), original.toPath())
            for (name in listOf("../escape", "a/b", "a b", "", "link")) {
                try { store.save(name, "version=1\nwait 1", screen); fail("Unsafe name accepted") }
                catch (_: IllegalArgumentException) { }
            }
            assertEquals("keep", original.readText())
        } finally { dir.deleteRecursively() }
    }
    @Test fun arrangedOrderSurvivesNewAndDeletedMacros() {
        val dir = Files.createTempDirectory("action-order").toFile()
        try {
            val store = ActionStore(dir)
            val screen = ActionDefinition.Screen(100, 200, 0)
            for (name in listOf("a", "b", "c")) store.save(name, "version=1\nwait 1", screen)
            assertEquals(listOf("a", "b", "c"), store.names())
            store.reorder(listOf("c", "a", "b"))
            assertEquals(listOf("c", "a", "b"), ActionStore(dir).names())
            // A macro saved later goes to the end; a deleted one simply drops out.
            store.save("0new", "version=1\nwait 1", screen)
            store.delete("a")
            assertEquals(listOf("c", "b", "0new"), store.names())
            // Unknown names in a request are ignored and missing ones keep the end.
            store.reorder(listOf("ghost", "b"))
            assertEquals(listOf("b", "c", "0new"), store.names())
            assertFalse(dir.listFiles().orEmpty().any { it.name.endsWith(".tmp") })
        } finally { dir.deleteRecursively() }
    }
    @Test fun archivedMacroKeepsWorkingAndReturnsToItsPlace() {
        val dir = Files.createTempDirectory("action-archive").toFile()
        try {
            val store = ActionStore(dir)
            val screen = ActionDefinition.Screen(100, 200, 0)
            for (name in listOf("a", "b", "c")) store.save(name, "version=1\nwait 1", screen)
            store.reorder(listOf("c", "a", "b"))
            store.setArchived("a", true)
            assertEquals(setOf("a"), ActionStore(dir).archived())
            assertEquals(listOf("c", "a", "b"), store.names())
            assertEquals(listOf("c", "b", "a"), store.runnableNames())
            assertEquals(1, store.read("a").steps.size)
            // Editing keeps it archived; restoring puts it back where it was.
            store.save("a", "version=1\nwait 2", screen)
            assertEquals(setOf("a"), store.archived())
            store.setArchived("a", false)
            assertEquals(listOf("c", "a", "b"), store.runnableNames())
            // A new macro does not inherit the archive of a deleted one, however it was deleted.
            store.setArchived("a", true); store.delete("a")
            store.save("a", "version=1\nwait 1", screen)
            assertTrue(store.archived().isEmpty())
            store.setArchived("b", true); assertTrue(dir.resolve("b.actions").delete())
            store.save("b", "version=1\nwait 1", screen)
            assertTrue(store.archived().isEmpty())
            assertFalse(dir.listFiles().orEmpty().any { it.name.endsWith(".tmp") })
        } finally { dir.deleteRecursively() }
    }
}
