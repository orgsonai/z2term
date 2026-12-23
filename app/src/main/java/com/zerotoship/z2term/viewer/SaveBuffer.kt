package com.zerotoship.z2term.viewer

import java.io.Closeable
import java.io.File
import java.io.OutputStream
import java.io.RandomAccessFile

/** One open descriptor owns the data, even if the process exits during export. */
internal class SaveBuffer(directory: File, val name: String) : Closeable {
    private val file = File.createTempFile("export-", null, directory).let { path ->
        val handle = RandomAccessFile(path, "rw")
        if (!path.delete()) {
            handle.close()
            error("Cannot unlink export")
        }
        handle
    }

    fun append(bytes: ByteArray) {
        require(bytes.size in 1..CHUNK)
        require(file.length() + bytes.size <= LIMIT) { "File exceeds 256 MiB" }
        file.write(bytes)
    }

    fun copyTo(output: OutputStream) {
        file.seek(0)
        val buffer = ByteArray(CHUNK)
        while (true) {
            val count = file.read(buffer)
            if (count < 0) return
            output.write(buffer, 0, count)
        }
    }

    override fun close() = file.close()

    companion object {
        const val CHUNK = 192 * 1024
        const val LIMIT = 256L * 1024 * 1024
    }
}
