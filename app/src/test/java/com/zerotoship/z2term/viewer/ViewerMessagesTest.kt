package com.zerotoship.z2term.viewer

import org.junit.Assert.*
import org.junit.Test

class ViewerMessagesTest {
    @Test fun messagesAreBoundedAndOnlyReachTheAttachedSession() {
        var wakes = 0
        val a = ViewerMessages { wakes++ }
        val b = ViewerMessages {}
        a.attach("a")
        b.attach("b")
        try {
            fun send(value: String) = ViewerMessages.exchange("view-send", listOf("a", value))
            fun read() = ViewerMessages.exchange("view-receive", listOf("a"))
            send("日本語\nsecond line")
            assertEquals(1, wakes)
            assertNull(b.poll())
            assertEquals("日本語\nsecond line", a.poll())
            assertTrue(runCatching { send("") }.isFailure)
            assertTrue(runCatching { send("界".repeat(22000)) }.isFailure)
            repeat(16) { send(it.toString()) }
            assertTrue(runCatching { send("overflow") }.isFailure)
            repeat(16) { assertEquals(it.toString(), a.poll()) }
            a.reply("ok")
            assertEquals("ok", read())
            assertTrue(runCatching { read() }.isFailure)
            a.detach("a")
            assertTrue(runCatching { send("late") }.isFailure)
        } finally {
            a.detach("a")
            b.detach("b")
        }
    }
}
