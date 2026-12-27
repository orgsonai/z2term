package com.zerotoship.z2term.viewer

import java.io.Closeable
import java.io.InputStream

/** A chosen file handed to the page piece by piece, so a large one never sits in memory as a whole. */
internal class OpenBuffer(private val input: InputStream, private val limit: Long = SaveBuffer.LIMIT) : Closeable {
    private var total = 0L

    /** The next piece of up to [SaveBuffer.CHUNK] bytes; empty at the end of the file. */
    fun next(): ByteArray {
        val buffer = ByteArray(SaveBuffer.CHUNK)
        var used = 0
        while (used < buffer.size) {
            val n = input.read(buffer, used, buffer.size - used)
            if (n < 0) break
            used += n
        }
        total += used
        require(total <= limit) { "File exceeds 256 MiB" }
        return buffer.copyOf(used)
    }

    override fun close() = input.close()
}
