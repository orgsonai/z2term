package com.zerotoship.z2term.gui.direct

import java.io.DataInputStream
import java.io.DataOutputStream

// The X11 connections ([X11Input], [X11Damage]) speak little-endian, the phone's byte order.
// DataOutputStream and DataInputStream are big-endian, so 16- and 32-bit fields go through these.

internal fun DataOutputStream.writeShortLe(value: Int) = writeShort(java.lang.Short.reverseBytes(value.toShort()).toInt())

internal fun DataOutputStream.writeIntLe(value: Int) = writeInt(Integer.reverseBytes(value))

internal fun DataInputStream.readU16Le(): Int = java.lang.Short.reverseBytes(readShort()).toInt() and 0xffff

/**
 * The message for a refused connection setup, with the server's own reason when it sent one
 * (for example "Prohibited client endianness"). [extraBytes] is the additional data that follows the
 * 8-byte header; the reason is its first [reasonBytes] bytes.
 */
internal fun setupFailure(input: DataInputStream, status: Int, reasonBytes: Int, extraBytes: Int): String {
    if (status == 1) return "X11 setup rejected"
    val reason = runCatching {
        val extra = ByteArray(extraBytes.coerceIn(0, 4096))
        input.readFully(extra)
        String(extra, 0, reasonBytes.coerceAtMost(extra.size), Charsets.ISO_8859_1).trim()
    }.getOrDefault("")
    return if (reason.isEmpty()) "X11 setup rejected" else "X11 setup rejected: $reason"
}
