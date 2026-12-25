package com.zerotoship.z2term.automation

import com.zerotoship.z2term.ui.components.mergeSection
import org.junit.Assert.assertEquals
import org.junit.Test

class ActionReorderTest {
    private val heights = listOf(40, 40, 80, 40)

    @Test fun rowSwapsAfterPassingHalfOfEachNeighbour() {
        assertEquals(0, ActionReorder.target(heights, 10, 0, 25f))
        assertEquals(1, ActionReorder.target(heights, 10, 0, 26f))
        assertEquals(1, ActionReorder.target(heights, 10, 0, 95f))
        assertEquals(2, ActionReorder.target(heights, 10, 0, 96f))
        assertEquals(3, ActionReorder.target(heights, 10, 0, 9999f))
        assertEquals(2, ActionReorder.target(heights, 10, 3, -46f))
        assertEquals(0, ActionReorder.target(heights, 10, 3, -9999f))
    }

    @Test fun restingPositionMatchesTheRowsPassed() {
        assertEquals(140f, ActionReorder.resting(heights, 10, 0, 2), 0f)
        assertEquals(-140f, ActionReorder.resting(heights, 10, 3, 1), 0f)
        assertEquals(0f, ActionReorder.resting(heights, 10, 1, 1), 0f)
    }

    @Test fun sectionOrderLeavesOtherMacrosInPlace() {
        assertEquals(listOf("b", "c", "a"), ActionReorder.moved(listOf("a", "b", "c"), 0, 2))
        assertEquals(listOf("c", "x", "a", "y", "b"),
            mergeSection(listOf("a", "x", "b", "y", "c"), listOf("c", "a", "b")))
    }
}
