package com.zerotoship.z2term.viewer

import java.io.ByteArrayOutputStream
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class SaveBufferTest {
    @Test fun chunksCrossOldLimitWithoutLeavingFiles() {
        val dir = Files.createTempDirectory("export-test").toFile()
        try {
            SaveBuffer(dir, "test.png").use { buffer ->
                assertTrue(dir.list()!!.isEmpty())
                val chunk = ByteArray(SaveBuffer.CHUNK) { it.toByte() }
                repeat(44) { buffer.append(chunk) }
                buffer.append(byteArrayOf(42))
                val out = ByteArrayOutputStream()
                buffer.copyTo(out)
                val result = out.toByteArray()
                assertEquals(44 * chunk.size + 1, result.size)
                assertTrue((0 until result.lastIndex).all { result[it] == chunk[it % chunk.size] })
                assertEquals(42, result.last().toInt())
                assertTrue(runCatching { buffer.append(ByteArray(chunk.size + 1)) }.isFailure)
            }
        } finally { dir.delete() }
    }
}
