package com.zerotoship.z2term.gui.direct

import android.net.LocalSocket
import android.net.LocalSocketAddress
import android.os.Process
import android.system.Os
import android.system.OsConstants
import android.system.StructPollfd
import java.io.BufferedOutputStream
import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Watches the Xvfb root over X11. The framebuffer itself is still read from XWD. */
internal class X11Damage private constructor(private val socket: LocalSocket) : Closeable {
    private val input = DataInputStream(socket.inputStream)
    private val output = DataOutputStream(BufferedOutputStream(socket.outputStream, 256))
    private val packet = ByteBuffer.allocate(32).order(ByteOrder.LITTLE_ENDIAN)
    private val spare = ByteArray(4096)
    private val poll = arrayOf(StructPollfd().apply {
        fd = requireNotNull(socket.fileDescriptor)
        events = OsConstants.POLLIN.toShort()
    })
    private var damageOpcode = 0
    private var fixesOpcode = 0
    private var damageEvent = 0
    private var damageId = 0
    private var regionId = 0
    private var pending = false

    private fun start(width: Int, height: Int) {
        // Little-endian X11 11.0 (the byte order of the phone, X11Input), with no authentication data (local Xvfb).
        output.writeByte('l'.code)
        output.writeByte(0)
        output.writeShortLe(11)
        repeat(4) { output.writeShortLe(0) }
        output.flush()
        val status = input.readUnsignedByte()
        val reasonBytes = input.readUnsignedByte()
        val major = input.readU16Le()
        input.readU16Le()
        val setupSize = input.readU16Le() * 4
        if (status != 1 || major != 11 || setupSize < 32) throw IOException(setupFailure(input, status, reasonBytes, setupSize))
        val setup = ByteBuffer.allocate(setupSize).order(ByteOrder.LITTLE_ENDIAN)
        input.readFully(setup.array())
        val base = setup.getInt(4)
        val mask = setup.getInt(8)
        val firstId = Integer.lowestOneBit(mask)
        val secondId = Integer.lowestOneBit(mask xor firstId)
        if (firstId == 0 || secondId == 0) throw IOException("X11 resource IDs unavailable")
        damageId = base or firstId
        regionId = base or secondId
        val vendorBytes = setup.u16(16)
        val firstScreen = 32 + ((vendorBytes + 3) and -4) + 8 * setup.u8(21)
        if (setup.u8(20) == 0 || firstScreen + 40 > setupSize ||
            setup.u16(firstScreen + 20) != width || setup.u16(firstScreen + 22) != height
        ) throw IOException("X11 and XWD screens differ")
        val root = setup.getInt(firstScreen)

        queryExtension("DAMAGE")
        damageOpcode = packet.u8(9)
        damageEvent = packet.u8(10)
        if (damageEvent !in 64..127) throw IOException("XDamage events unavailable")
        queryExtension("XFIXES")
        fixesOpcode = packet.u8(9)
        request(damageOpcode, 0, 1, 1) // DamageQueryVersion
        readReply()
        if (packet.getInt(8) < 1) throw IOException("XDamage 1.0 unavailable")
        request(fixesOpcode, 0, 2, 0) // XFixesQueryVersion
        readReply()
        if (packet.getInt(8) < 2) throw IOException("XFixes regions unavailable")

        request(fixesOpcode, 5, regionId) // XFixesCreateRegion
        // The level is one byte followed by three unused ones, so little-endian puts it in the low byte.
        // 1.2.117 kept the big-endian `3 shl 24`: the server read level 0 (raw rectangles), which never
        // accumulates a region, so takeBounds() was always empty and only the full read every second was shown.
        request(damageOpcode, 1, damageId, root, 3) // DamageCreate, ReportNonEmpty
        output.flush()
    }

    fun awaitChange(timeoutMillis: Int): Boolean {
        val deadline = System.nanoTime() + timeoutMillis * 1_000_000L
        while (!pending) {
            val remaining = deadline - System.nanoTime()
            if (remaining <= 0) return false
            if (Os.poll(poll, ((remaining + 999_999L) / 1_000_000L).toInt()) == 0) return false
            if (poll[0].revents.toInt() and OsConstants.POLLIN == 0) throw IOException("X11 socket closed")
            readPacket()
        }
        return true
    }

    fun takeBounds(): XwdRegion? {
        pending = false
        // Move the accumulated damage into a region and clear it in a single server request.
        // Events received while waiting for FetchRegion can describe the next batch.
        request(damageOpcode, 3, damageId, 0, regionId) // DamageSubtract
        request(fixesOpcode, 19, regionId) // XFixesFetchRegion
        readReply()
        val x = packet.getShort(8).toInt()
        val y = packet.getShort(10).toInt()
        val width = packet.u16(12)
        val height = packet.u16(14)
        return if (width == 0 || height == 0) null else XwdRegion(x, y, x + width, y + height)
    }

    private fun queryExtension(name: String) {
        val padding = (4 - name.length % 4) % 4
        output.writeByte(98) // QueryExtension
        output.writeByte(0)
        output.writeShortLe(2 + (name.length + padding) / 4)
        output.writeShortLe(name.length)
        output.writeShortLe(0)
        output.writeBytes(name)
        repeat(padding) { output.writeByte(0) }
        readReply()
        if (packet.u8(8) == 0) throw IOException("X11 extension unavailable: $name")
    }

    private fun request(opcode: Int, minor: Int, vararg words: Int) {
        output.writeByte(opcode)
        output.writeByte(minor)
        output.writeShortLe(1 + words.size)
        words.forEach { output.writeIntLe(it) }
    }

    private fun readReply() {
        output.flush()
        while (readPacket() != 1) Unit
    }

    private fun readPacket(): Int {
        input.readFully(packet.array())
        val type = packet.u8(0) and 0x7f
        if (type == 0) throw IOException("X11 error ${packet.u8(1)}")
        if (type == 1 || type == 35) { // Replies and GenericEvents can have a payload.
            var wordsLeft = packet.getInt(4)
            if (wordsLeft !in 0..262_144) throw IOException("Invalid X11 payload length")
            while (wordsLeft > 0) {
                val words = minOf(wordsLeft, spare.size / 4)
                input.readFully(spare, 0, 4 * words)
                wordsLeft -= words
            }
        } else if (type == damageEvent && packet.getInt(8) == damageId) {
            pending = true
        }
        return type
    }

    override fun close() = socket.close()

    companion object {
        fun open(display: Int, width: Int, height: Int): X11Damage {
            val socket = LocalSocket()
            try {
                socket.connect(LocalSocketAddress("/tmp/.X11-unix/X$display", LocalSocketAddress.Namespace.ABSTRACT))
                if (socket.peerCredentials.uid != Process.myUid()) throw IOException("X11 server is outside the app")
                socket.soTimeout = 500
                return X11Damage(socket).also { it.start(width, height) }
            } catch (e: Exception) {
                runCatching { socket.close() }
                throw e
            }
        }

        private fun ByteBuffer.u8(offset: Int): Int = get(offset).toInt() and 0xff
        private fun ByteBuffer.u16(offset: Int): Int = getShort(offset).toInt() and 0xffff
    }
}
