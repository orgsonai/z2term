package com.zerotoship.z2term.viewer

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import org.junit.Assert.*
import org.junit.Test

class OpenBufferTest {
    /** Returns fewer bytes than asked for, as a document provider may. */
    private class Slow(bytes: ByteArray) : ByteArrayInputStream(bytes) {
        override fun read(b: ByteArray, off: Int, len: Int) = super.read(b, off, minOf(len, 1000))
    }

    @Test fun piecesAreFullAndEndWithAnEmptyOne() {
        val data = ByteArray(SaveBuffer.CHUNK * 2 + 7) { it.toByte() }
        OpenBuffer(Slow(data)).use { source ->
            val out = ByteArrayOutputStream()
            val sizes = generateSequence { source.next().takeIf { it.isNotEmpty() } }.onEach { out.write(it) }.map { it.size }.toList()
            assertEquals(listOf(SaveBuffer.CHUNK, SaveBuffer.CHUNK, 7), sizes)
            assertArrayEquals(data, out.toByteArray())
            assertEquals(0, source.next().size)
        }
    }

    @Test fun stopsAboveTheLimit() {
        assertEquals(10, OpenBuffer(ByteArrayInputStream(ByteArray(10)), 10).next().size)
        assertTrue(runCatching { OpenBuffer(ByteArrayInputStream(ByteArray(11)), 10).next() }.isFailure)
    }
}
