package com.zerotoship.z2term.automation

import org.junit.Assert.assertEquals
import org.junit.Test
import java.nio.file.Files

class ActionHistoryTest {
    private fun ActionHistory.record(id: String, state: String) = add(state, "$id $state")
    private fun stateOf(line: String) = line.split(" ").getOrNull(1)
    private fun ActionHistory.run(id: String, steps: Int, middle: String = "step") {
        record(id, "queued"); repeat(steps) { record(id, middle) }; record(id, "completed")
    }
    private val ActionHistory.shown get() = ActionHistory.overview(lines, { it.substringBefore(" ") }, { it.substringAfter(" ") })

    @Test fun aLongRunLeavesEarlierRuns() {
        val history = ActionHistory()
        history.run("a", 3); history.run("b", 1000); history.run("c", 1000, "branch")
        assertEquals(listOf("c completed", "b completed", "a completed"), history.shown.filter { "completed" in it })
        assertEquals(ActionHistory.MAX_DETAILS + 6, history.lines.size)
        assertEquals(3 + 32, history.shown.size)
    }

    @Test fun oldRunsAreDroppedInOrder() {
        val history = ActionHistory()
        repeat(100) { history.run("r$it", 1) }
        assertEquals((99 downTo 36).map { "r$it completed" }, history.shown)
    }

    @Test fun aRunWithoutAnEndStaysVisible() {
        val history = ActionHistory()
        history.run("a", 1); history.record("b", "queued")
        assertEquals(listOf("b queued", "a completed"), history.shown)
    }

    @Test fun survivesAFileWithABrokenLine() {
        val dir = Files.createTempDirectory("history").toFile()
        try {
            val file = java.io.File(dir, "sub/.history.jsonl")
            ActionHistory.write(file, ActionHistory().apply { run("a", 2) })
            file.appendText("broken")
            assertEquals(4, ActionHistory.read(file, ::stateOf).lines.size)
            ActionHistory.write(file, ActionHistory.read(file, ::stateOf))
            assertEquals(4, file.readLines().size)
            assertEquals(listOf(".history.jsonl"), file.parentFile!!.list()!!.toList())
        } finally { dir.deleteRecursively() }
    }
}
