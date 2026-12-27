package com.zerotoship.z2term.service

import com.zerotoship.z2term.service.SshActivity.Connection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SshActivityTest {

    private var now = 1_000_000L
    private val activity = SshActivity { now }
    private fun shell(input: Long?, bytes: Long = 0) = listOf(Connection(10, 100, mapOf(26 to input), bytes))
    private fun plain(bytes: Long?) = listOf(Connection(11, 100, emptyMap(), bytes))

    @Test fun idleShellStopsAndTypingResumes() {
        assertTrue(activity.update(shell(5)))
        now += SshActivity.IDLE_MS - 1
        assertTrue(activity.update(shell(5)))
        now += 1
        assertFalse(activity.update(shell(5)))
        now += 9 * 3_600_000L
        assertFalse(activity.update(shell(5)))
        assertTrue(activity.update(shell(6)))
        now += SshActivity.IDLE_MS
        assertFalse(activity.update(shell(6)))
    }

    @Test fun outputAloneIsNotUse() {
        activity.update(shell(5))
        now += SshActivity.IDLE_MS
        assertFalse(activity.update(shell(5, bytes = 900_000)))
    }

    @Test fun transferIsUseButKeepaliveIsNot() {
        activity.update(plain(0))
        now += SshActivity.IDLE_MS
        assertFalse(activity.update(plain(100)))
        assertTrue(activity.update(plain(100_000)))
    }

    @Test fun newConnectionCountsAndNoneIsIdle() {
        assertFalse(activity.update(emptyList()))
        assertTrue(activity.update(shell(5)))
        now += SshActivity.IDLE_MS
        assertFalse(activity.update(shell(5)))
        assertTrue(activity.update(shell(5) + plain(0)))
        assertFalse(activity.update(emptyList()))
    }

    @Test fun unreadableValuesCountAsUse() {
        activity.update(shell(null) + plain(null))
        now += SshActivity.IDLE_MS
        assertTrue(activity.update(shell(null)))
        now += SshActivity.IDLE_MS
        activity.update(plain(null))
        now += SshActivity.IDLE_MS
        assertTrue(activity.update(plain(null)))
    }

    @Test fun ptsNumberFromStat() {
        assertEquals(26, SshActivity.ptsNumber(34842))
        assertEquals(300, SshActivity.ptsNumber((136 shl 8) or (300 and 0xff) or ((300 and 0xfff00) shl 12)))
        assertNull(SshActivity.ptsNumber(0))
        assertNull(SshActivity.ptsNumber(1025))
    }
}
