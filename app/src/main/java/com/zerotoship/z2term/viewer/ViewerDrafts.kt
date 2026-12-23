package com.zerotoship.z2term.viewer

import java.io.File
import java.util.UUID

/** A private random capability supplied by the launching script owns five slots. */
internal object ViewerDrafts {
    private const val MAX = 12 * 1024 * 1024
    private val keyPattern = Regex("[a-f0-9]{64}")

    @Synchronized
    fun access(root: File, key: String, action: String, slot: Int, revision: String, data: String): String {
        require(keyPattern.matches(key) && slot in 0..4)
        val directory = File(root, "interactive-drafts")
        fun path(i: Int) = File(directory, "$key-$i")
        fun version(f: File) = if (f.exists()) f.bufferedReader().use { it.readLine() } else ""
        if (action == "list") return (0..4).joinToString(",") {
            val f = path(it)
            "${version(f)}:${f.lastModified()}"
        }
        val file = path(slot)
        check(version(file) == revision) { "Draft changed in another window" }
        when (action) {
            "read" -> return file.readText().substringAfter('\n')
            "delete" -> { check(file.delete()); return "" }
            "write" -> {
                val bytes = data.toByteArray()
                require(bytes.isNotEmpty() && bytes.size <= MAX) { "Draft exceeds 12 MiB" }
                check(directory.isDirectory || directory.mkdirs())
                File(directory, "pending").delete()
                val used = directory.listFiles()!!.sumOf { it.length() }
                check(used - file.length() + bytes.size + 37 <= 512L * 1024 * 1024) { "Draft storage full" }
                val next = UUID.randomUUID().toString()
                val tmp = File(directory, "pending")
                try {
                    tmp.outputStream().use {
                        it.write((next + "\n").toByteArray())
                        it.write(bytes)
                        it.fd.sync()
                    }
                    check(tmp.renameTo(file))
                } finally { tmp.delete() }
                return next
            }
            else -> error("Unknown draft action")
        }
    }
}
