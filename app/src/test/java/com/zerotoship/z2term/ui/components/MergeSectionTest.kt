package com.zerotoship.z2term.ui.components

import org.junit.Assert.assertEquals
import org.junit.Test

class MergeSectionTest {
    @Test fun sectionOrderLeavesOtherItemsInPlace() {
        assertEquals(listOf("c", "x", "a", "y", "b"),
            mergeSection(listOf("a", "x", "b", "y", "c"), listOf("c", "a", "b")))
    }

    /** 外してまだ消していないものも、並びの保存では元の位置に残る。 */
    @Test fun pendingRemovalSurvivesAReorder() {
        val removals = PendingRemovals().apply { add("b", 1) }
        assertEquals(listOf("c", "b", "a"), mergeSection(listOf("a", "b", "c"), removals.restoreInto(listOf("c", "a"))))
    }
}
