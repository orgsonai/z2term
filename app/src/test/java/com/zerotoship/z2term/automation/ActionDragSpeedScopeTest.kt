package com.zerotoship.z2term.automation

import org.junit.Assert.*
import org.junit.Test

/** なぞる速度の決まり方 (1.2.154): 停止の帯 → 見出し → 呼び元。 */
class ActionDragSpeedScopeTest {
    private class Clock {
        private data class Task(val time: Long, val order: Int, val run: () -> Unit, var cancelled: Boolean = false)
        private val tasks = mutableListOf<Task>()
        private var time = 0L
        private var order = 0
        fun schedule(delay: Long, block: () -> Unit): () -> Unit {
            val task = Task(time + delay, order++, block); tasks += task
            return { task.cancelled = true }
        }
        fun advance(to: Long) {
            while (true) {
                val task = tasks.filter { !it.cancelled && it.time <= to }
                    .minWithOrNull(compareBy<Task> { it.time }.thenBy { it.order }) ?: break
                tasks.remove(task); time = task.time; task.run()
            }
            time = to
        }
    }

    /** Runs [root] and returns, for each `wait N`, the speed a drag there would use (N labels the place). */
    private fun speeds(root: String, others: Map<String, String> = emptyMap(), override: Int? = null,
        output: String? = null): Map<Long, Int> {
        val clock = Clock(); val engine = ActionExecution(clock::schedule)
        val seen = linkedMapOf<Long, Int>()
        val results = mutableListOf<ActionExecution.Result>()
        engine.start(ActionDefinition.parse(root), { step, done ->
            seen[(step as ActionDefinition.Step.Wait).ms] = engine.dragSpeed(override); done(null); null
        }, { _, _ -> }, results::add, resolve = { ActionDefinition.parse(others.getValue(it)) }, name = "root",
            expand = { step, produced -> produced(ActionDefinition.fragment(checkNotNull(output), null, step.target), null); null })
        clock.advance(10_000)
        assertEquals("completed", results.single().state)
        return seen
    }

    @Test fun headerOfEachMacroIsItsDefaultAndMacrosWithoutOneInherit() {
        val others = mapOf("fast" to "version=2\ndragspeed=8\nwait 2", "plain" to "version=2\nwait 3",
            "nested" to "version=2\ndragspeed=4\ncall plain")
        assertEquals(mapOf(1L to 2, 2L to 8, 3L to 2, 4L to 2), speeds("version=2\ndragspeed=2\nwait 1\ncall fast\ncall plain\nwait 4", others))
        // A macro without a header takes its caller's speed, and returns to the caller's own afterwards.
        assertEquals(mapOf(3L to 4), speeds("version=2\ncall nested", others))
        assertEquals(mapOf(1L to 1, 3L to 1), speeds("version=2\nwait 1\ncall plain", others))
    }

    @Test fun stopBarReplacesDefaults() {
        val others = mapOf("fast" to "version=2\ndragspeed=8\nwait 2")
        assertEquals(mapOf(1L to 4, 2L to 4), speeds("version=2\ndragspeed=2\nwait 1\ncall fast", others, override = 4))
        assertEquals(mapOf(1L to 4), speeds("version=2\nwait 1", override = 4))
    }

    @Test fun headerIsKeptOnlyWhenWritten() {
        assertNull(ActionDefinition.parse("version=2\nwait 1").dragSpeedHeader)
        assertEquals(8, ActionDefinition.parse("version=2\ndragspeed=8\nwait 1").dragSpeedHeader)
    }
}
