package com.zerotoship.z2term.gui.direct

import android.net.LocalSocket
import android.net.LocalSocketAddress
import android.os.Process
import android.os.SystemClock
import android.util.Log
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.net.ConnectException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.TimeUnit

/**
 * Keyboard, pointer and clipboard of the local Xvfb over its own X11 connection.
 *
 * Keys and the pointer are sent with XTEST. Text copied on Android is offered as the PRIMARY and
 * CLIPBOARD selections, and selections taken by X clients are read back with XFIXES change
 * notifications. The reader thread ([run]) only routes packets: work that waits for a reply runs
 * on [worker], so selection requests are answered while the screen is not being read.
 *
 * The connection uses the phone's own byte order, little-endian ('l'). Xvfb 26 refuses byte-swapped
 * clients by default ("Prohibited client endianness"), and Arch moved to it on 2026-12-21: the earlier
 * big-endian ('B') connection was rejected at setup and the GUI tab never connected (1.2.117).
 * Every request, reply, event and setup field below is therefore little-endian ([le], [writeShortLe]).
 */
internal class X11Input private constructor(private val socket: LocalSocket) : Closeable {
    private val input = DataInputStream(BufferedInputStream(socket.inputStream, 1 shl 16))
    private val output = DataOutputStream(BufferedOutputStream(socket.outputStream, 4096))
    private val writeLock = Any()
    private var sequence = 0 // Requests sent. Guarded by writeLock.
    private val replies = ConcurrentHashMap<Int, CompletableFuture<ByteArray>>()
    private val worker: ExecutorService = Executors.newSingleThreadExecutor { task ->
        Thread(task, "direct-x11-input").apply { isDaemon = true }
    }

    @Volatile var isOpen = true
        private set
    @Volatile var onClipboardText: ((String) -> Unit)? = null

    var width = 0; private set
    var height = 0; private set
    private var root = 0
    private var window = 0
    private var maxRequestBytes = 0
    private var minKeycode = 8
    private var maxKeycode = 255
    private var xtestOpcode = 0
    private var fixesEvent = -1

    private var atomClipboard = 0
    private var atomTargets = 0
    private var atomUtf8 = 0
    private var atomText = 0
    private var atomIncr = 0
    private var atomProperty = 0

    // Worker thread only.
    private lateinit var keymap: X11Keymap
    private var shiftKeycode = 0
    private val pressed = HashMap<Int, Int>() // keysym -> keycode
    private val heldShift = LinkedHashSet<Int>()
    private val assigned = HashMap<Int, Int>() // spare keycode -> keysym placed by this connection
    private val selfMapped = ArrayDeque<Int>()
    private var buttons = 0
    private var offered: ByteArray? = null
    private val owned = HashSet<Int>()
    private var delivered: String? = null
    private var restoreAutoRepeat = false

    // Filled by the reader thread for the worker.
    @Volatile private var conversion: CompletableFuture<Int>? = null
    private val incrementalChunks = LinkedBlockingQueue<Unit>()
    @Volatile private var loggedErrors = 0

    private fun start() {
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
        val idMask = setup.getInt(8)
        window = base or Integer.lowestOneBit(idMask)
        if (Integer.lowestOneBit(idMask) == 0) throw IOException("X11 resource IDs unavailable")
        maxRequestBytes = setup.u16(18) * 4
        minKeycode = setup.u8(26)
        maxKeycode = setup.u8(27)
        val firstScreen = 32 + ((setup.u16(16) + 3) and -4) + 8 * setup.u8(21)
        if (setup.u8(20) == 0 || firstScreen + 40 > setupSize) throw IOException("X11 screen unavailable")
        root = setup.getInt(firstScreen)
        width = setup.u16(firstScreen + 20)
        height = setup.u16(firstScreen + 22)

        xtestOpcode = queryExtension("XTEST")?.u8(9) ?: throw IOException("X11 extension unavailable: XTEST")
        atomClipboard = internAtom("CLIPBOARD")
        atomTargets = internAtom("TARGETS")
        atomUtf8 = internAtom("UTF8_STRING")
        atomText = internAtom("TEXT")
        atomIncr = internAtom("INCR")
        atomProperty = internAtom("Z2TERM_SELECTION")
        // InputOnly window that owns selections and receives converted ones.
        // x,y = 0; 1x1; border 0, class InputOnly (2); visual CopyFromParent; event-mask
        send(1, 0, words(window, root, 0, 1 shl 16 or 1, 2 shl 16, 0, 0x800, PROPERTY_CHANGE_MASK))
        queryExtension("XFIXES")?.let { fixes ->
            val opcode = fixes.u8(9)
            directReply(send(opcode, 0, words(5, 0))) // XFixesQueryVersion
            fixesEvent = fixes.u8(10)
            for (selection in intArrayOf(XA_PRIMARY, atomClipboard)) {
                send(opcode, 2, words(window, selection, 1)) // SelectSelectionInput, owner changes
            }
        }
        loadKeymap(directReply(send(101, 0, keymapRequest())))
        // Android repeats a held key itself. Server repeat would double it.
        val control = directReply(send(103, 0, ByteArray(0))) // GetKeyboardControl
        if (control.u8(1) == 1) {
            send(102, 0, words(KB_AUTO_REPEAT_MODE, 0)) // ChangeKeyboardControl
            restoreAutoRepeat = true
        }
    }

    /** Routes packets until the connection closes. */
    fun run() {
        try {
            while (isOpen) {
                val packet = ByteArray(32)
                input.readFully(packet)
                val type = packet.u8(0) and 0x7f
                when (type) {
                    0 -> onError(packet)
                    1 -> {
                        val extra = readExtra(packet)
                        replies.remove(packet.u16(2))?.complete(packet + extra)
                    }
                    GENERIC_EVENT -> readExtra(packet)
                    else -> onEvent(type, packet)
                }
            }
        } catch (e: IOException) {
            if (isOpen) Log.i(TAG, "X11 input closed", e)
        } finally {
            close()
        }
    }

    fun sendKey(keysym: Int, down: Boolean) = submit { key(keysym, down) }

    fun sendPointer(mask: Int, x: Int, y: Int) = submit {
        fake(MOTION_NOTIFY, 0, x.coerceIn(0, width - 1), y.coerceIn(0, height - 1))
        for (bit in 0 until 8) {
            val flag = 1 shl bit
            if ((mask xor buttons) and flag != 0) fake(if (mask and flag != 0) BUTTON_PRESS else BUTTON_RELEASE, bit + 1)
        }
        buttons = mask
    }

    fun sendClipboard(text: String) = submit {
        offered = text.take(MAX_TEXT).toByteArray(Charsets.UTF_8)
        delivered = null // The same text copied again in X is new to Android.
        for (selection in intArrayOf(XA_PRIMARY, atomClipboard)) {
            send(22, 0, words(window, selection, 0)) // SetSelectionOwner
            owned += selection
        }
    }

    private fun key(keysym: Int, down: Boolean) {
        if (!down) {
            val keycode = pressed.remove(keysym) ?: keymap.find(keysym)?.keycode ?: return
            fake(KEY_RELEASE, keycode)
            keymap.used(keycode, SystemClock.uptimeMillis())
            heldShift.remove(keycode)
            return
        }
        val key = keymap.find(keysym)
            ?: keymap.assign(keysym, pressed.values.toSet(), SystemClock.uptimeMillis())?.let { assignment ->
                // Clients may not have read the keycode's previous use yet (X11Keymap).
                val wait = assignment.notBefore - SystemClock.uptimeMillis()
                if (wait > 0) Thread.sleep(wait)
                assigned[assignment.keycode] = keysym
                selfMapped.addLast(assignment.keycode)
                send(100, 1, le(4 + 4 * keysymsPerKeycode)
                    .put(assignment.keycode.toByte()).put(keysymsPerKeycode.toByte()).putShort(0)
                    .apply { keymap.row(assignment).forEach(::putInt) }.array()) // ChangeKeyboardMapping
                X11Keymap.Key(assignment.keycode, shifted = false)
            } ?: return
        pressed[keysym] = key.keycode
        keymap.used(key.keycode, SystemClock.uptimeMillis())
        if (keysym == XK_SHIFT_L || keysym == XK_SHIFT_R) {
            heldShift += key.keycode
            fake(KEY_PRESS, key.keycode)
        } else if (key.shifted && heldShift.isEmpty() && shiftKeycode != 0) {
            fake(KEY_PRESS, shiftKeycode)
            fake(KEY_PRESS, key.keycode)
            fake(KEY_RELEASE, shiftKeycode)
        } else {
            fake(KEY_PRESS, key.keycode)
        }
    }

    private var keysymsPerKeycode = 1

    private fun keymapRequest() = byteArrayOf(minKeycode.toByte(), (maxKeycode - minKeycode + 1).toByte(), 0, 0)

    private fun loadKeymap(reply: ByteArray) {
        val perKeycode = reply.u8(1)
        val keysyms = IntArray(reply.getInt(4)) { reply.getInt(32 + 4 * it) }
        val previous = if (::keymap.isInitialized) keymap.spareKeycodes.filter { keycode ->
            val row = (keycode - minKeycode) * perKeycode
            row + perKeycode <= keysyms.size &&
                (0 until perKeycode).all { keysyms[row + it] == 0 || keysyms[row + it] == assigned[keycode] }
        } else emptyList()
        keysymsPerKeycode = perKeycode
        keymap = X11Keymap(minKeycode, perKeycode, keysyms, previous)
        shiftKeycode = keymap.find(XK_SHIFT_L)?.keycode ?: 0
    }

    private fun onEvent(type: Int, packet: ByteArray) {
        when (type) {
            SELECTION_CLEAR -> {
                val selection = packet.getInt(12)
                submit { owned -= selection }
            }
            SELECTION_REQUEST -> submit {
                answer(packet.getInt(4), packet.getInt(12), packet.getInt(16), packet.getInt(20), packet.getInt(24))
            }
            SELECTION_NOTIFY -> if (packet.getInt(8) == window) conversion?.complete(packet.getInt(20))
            PROPERTY_NOTIFY -> if (packet.getInt(4) == window && packet.getInt(8) == atomProperty && packet.u8(16) == 0) {
                incrementalChunks.offer(Unit)
            }
            MAPPING_NOTIFY -> if (packet.u8(4) == 1) {
                val first = packet.u8(5)
                val count = packet.u8(6)
                submit {
                    if (count == 1 && selfMapped.remove(first)) return@submit
                    loadKeymap(request(101, 0, keymapRequest()))
                }
            }
            fixesEvent -> {
                val owner = packet.getInt(8)
                val selection = packet.getInt(12)
                if (owner != 0 && owner != window) submit { fetch(selection) }
            }
        }
    }

    private fun answer(time: Int, requestor: Int, selection: Int, target: Int, property: Int) {
        val text = offered
        val destination = if (property == 0) target else property
        val stored = when {
            text == null || selection !in owned -> false
            target == atomTargets -> changeProperty(requestor, destination, XA_ATOM, 32,
                words(atomTargets, atomUtf8, XA_STRING, atomText))
            target == atomUtf8 || target == atomText -> changeProperty(requestor, destination, atomUtf8, 8, text)
            target == XA_STRING -> changeProperty(requestor, destination, XA_STRING, 8,
                String(text, Charsets.UTF_8).toByteArray(Charsets.ISO_8859_1))
            else -> false
        }
        val event = le(32).put(SELECTION_NOTIFY.toByte()).put(0).putShort(0)
            .putInt(time).putInt(requestor).putInt(selection).putInt(target).putInt(if (stored) destination else 0)
        send(25, 0, le(40).putInt(requestor).putInt(0).put(event.array()).array()) // SendEvent
    }

    private fun changeProperty(window: Int, property: Int, type: Int, format: Int, data: ByteArray): Boolean {
        val padded = (data.size + 3) and -4
        if (24 + padded > maxRequestBytes) return false
        val body = le(20 + padded).putInt(window).putInt(property).putInt(type)
            .put(format.toByte()).put(0).putShort(0).putInt(data.size * 8 / format).put(data)
        send(18, 0, body.array()) // ChangeProperty, Replace
        return true
    }

    private fun fetch(selection: Int) {
        val text = convert(selection, atomUtf8)?.toString(Charsets.UTF_8)
            ?: convert(selection, XA_STRING)?.toString(Charsets.ISO_8859_1)
            ?: return
        if (text.isEmpty() || text == delivered) return
        delivered = text
        runCatching { onClipboardText?.invoke(text) }
    }

    private fun convert(selection: Int, target: Int): ByteArray? {
        val result = CompletableFuture<Int>()
        conversion = result
        try {
            send(24, 0, words(window, selection, target, atomProperty, 0)) // ConvertSelection
            if (result.get(REPLY_SECONDS, TimeUnit.SECONDS) == 0) return null
        } finally {
            conversion = null
        }
        var first = readProperty()
        if (first.getInt(8) != atomIncr) return propertyData(first)
        // INCR: each deletion asks the owner for the next chunk. An empty chunk ends the transfer.
        incrementalChunks.clear()
        val text = java.io.ByteArrayOutputStream()
        while (true) {
            incrementalChunks.poll(REPLY_SECONDS, TimeUnit.SECONDS) ?: return null
            first = readProperty()
            val chunk = propertyData(first)
            if (chunk.isEmpty()) return text.toByteArray()
            if (text.size() + chunk.size > MAX_TEXT_BYTES) return null
            text.write(chunk)
        }
    }

    private fun readProperty(): ByteArray =
        request(20, 1, words(window, atomProperty, 0, 0, MAX_TEXT_BYTES / 4)) // GetProperty, delete

    private fun propertyData(reply: ByteArray): ByteArray {
        val format = reply.u8(1)
        val count = reply.getInt(16)
        val bytes = if (format in intArrayOf(8, 16, 32)) count * (format / 8) else 0
        return reply.copyOfRange(32, (32 + bytes).coerceAtMost(reply.size))
    }

    private fun fake(type: Int, detail: Int, x: Int = 0, y: Int = 0) {
        val body = le(32).put(type.toByte()).put(detail.toByte()).putShort(0)
            .putInt(0).putInt(if (type == MOTION_NOTIFY) root else 0).putLong(0)
            .putShort(x.toShort()).putShort(y.toShort())
        send(xtestOpcode, 2, body.array()) // XTestFakeInput
    }

    private fun queryExtension(name: String): ByteArray? {
        val bytes = name.toByteArray(Charsets.US_ASCII)
        val body = le(4 + ((bytes.size + 3) and -4)).putShort(bytes.size.toShort()).putShort(0).put(bytes)
        val reply = directReply(send(98, 0, body.array()))
        return reply.takeIf { it.u8(8) != 0 }
    }

    private fun internAtom(name: String): Int {
        val bytes = name.toByteArray(Charsets.US_ASCII)
        val body = le(4 + ((bytes.size + 3) and -4)).putShort(bytes.size.toShort()).putShort(0).put(bytes)
        return directReply(send(16, 0, body.array())).getInt(8)
    }

    /** Sends one request and returns its sequence number. [reply] receives its reply from the reader thread. */
    private fun send(opcode: Int, data: Int, body: ByteArray, reply: CompletableFuture<ByteArray>? = null): Int {
        require(body.size % 4 == 0)
        synchronized(writeLock) {
            if (!isOpen) throw IOException("X11 input closed")
            val next = (sequence + 1) and 0xffff
            if (reply != null) replies[next] = reply
            output.writeByte(opcode)
            output.writeByte(data)
            output.writeShortLe(1 + body.size / 4)
            output.write(body)
            output.flush()
            sequence = next
            return next
        }
    }

    /** Sends a request and waits for the reply that the reader thread delivers. Worker thread only. */
    private fun request(opcode: Int, data: Int, body: ByteArray): ByteArray {
        val reply = CompletableFuture<ByteArray>()
        val sequence = send(opcode, data, body, reply)
        try {
            return reply.get(REPLY_SECONDS, TimeUnit.SECONDS)
        } finally {
            replies.remove(sequence, reply)
        }
    }

    /** Reads a reply before the reader thread starts. Events are ignored during setup. */
    private fun directReply(sequence: Int): ByteArray {
        while (true) {
            val packet = ByteArray(32)
            input.readFully(packet)
            when (packet.u8(0) and 0x7f) {
                0 -> if (packet.u16(2) == sequence) throw IOException("X11 error ${packet.u8(1)}")
                1 -> {
                    val extra = readExtra(packet)
                    if (packet.u16(2) == sequence) return packet + extra
                }
                GENERIC_EVENT -> readExtra(packet)
            }
        }
    }

    private fun readExtra(packet: ByteArray): ByteArray {
        val words = packet.getInt(4)
        if (words !in 0..MAX_REPLY_WORDS) throw IOException("Invalid X11 payload length")
        return ByteArray(words * 4).also { input.readFully(it) }
    }

    private fun onError(packet: ByteArray) {
        val failed = replies.remove(packet.u16(2))
        if (failed != null) {
            failed.completeExceptionally(IOException("X11 error ${packet.u8(1)}"))
        } else if (loggedErrors++ < 5) {
            // Requestor windows can disappear before a selection answer arrives.
            Log.i(TAG, "X11 error ${packet.u8(1)} for request ${packet.u8(10)}.${packet.u16(8)}")
        }
    }

    private fun submit(task: () -> Unit) {
        try {
            worker.execute {
                try {
                    if (isOpen) task()
                } catch (e: Exception) {
                    if (isOpen) Log.i(TAG, "X11 input request failed", e)
                }
            }
        } catch (_: RejectedExecutionException) {
            // Closed.
        }
    }

    override fun close() {
        synchronized(writeLock) {
            if (!isOpen) return
            // Leave the server as it was: release what is still held and restore key repeat.
            runCatching {
                worker.shutdownNow()
                for (keycode in pressed.values.toSet()) writeFake(KEY_RELEASE, keycode)
                for (bit in 0 until 8) if (buttons and (1 shl bit) != 0) writeFake(BUTTON_RELEASE, bit + 1)
                if (restoreAutoRepeat) {
                    output.writeByte(102); output.writeByte(0); output.writeShortLe(3)
                    output.writeIntLe(KB_AUTO_REPEAT_MODE); output.writeIntLe(1)
                }
                output.flush()
            }
            isOpen = false
        }
        replies.values.forEach { it.completeExceptionally(IOException("X11 input closed")) }
        conversion?.complete(0)
        runCatching { socket.close() }
    }

    /** Writes XTestFakeInput while [writeLock] is held, for [close]. */
    private fun writeFake(type: Int, detail: Int) {
        output.writeByte(xtestOpcode); output.writeByte(2); output.writeShortLe(9)
        output.writeByte(type); output.writeByte(detail); output.write(ByteArray(30))
    }

    companion object {
        private const val TAG = "X11Input"
        private const val REPLY_SECONDS = 2L
        private const val MAX_TEXT = 256 * 1024
        private const val MAX_TEXT_BYTES = 1024 * 1024
        private const val MAX_REPLY_WORDS = 1 shl 20

        private const val KEY_PRESS = 2
        private const val KEY_RELEASE = 3
        private const val BUTTON_PRESS = 4
        private const val BUTTON_RELEASE = 5
        private const val MOTION_NOTIFY = 6
        private const val PROPERTY_NOTIFY = 28
        private const val SELECTION_CLEAR = 29
        private const val SELECTION_REQUEST = 30
        private const val SELECTION_NOTIFY = 31
        private const val MAPPING_NOTIFY = 34
        private const val GENERIC_EVENT = 35

        private const val XA_PRIMARY = 1
        private const val XA_ATOM = 4
        private const val XA_STRING = 31
        private const val PROPERTY_CHANGE_MASK = 1 shl 22
        private const val KB_AUTO_REPEAT_MODE = 0x80
        private const val XK_SHIFT_L = 0xFFE1
        private const val XK_SHIFT_R = 0xFFE2

        /** Connects to Xvfb [display]. Throws [ConnectException] while the server is not listening yet. */
        fun open(display: Int): X11Input {
            val socket = LocalSocket()
            try {
                try {
                    socket.connect(LocalSocketAddress("/tmp/.X11-unix/X$display", LocalSocketAddress.Namespace.ABSTRACT))
                } catch (e: IOException) {
                    throw ConnectException("X11 display :$display is not listening").apply { initCause(e) }
                }
                if (socket.peerCredentials.uid != Process.myUid()) throw IOException("X11 server is outside the app")
                return X11Input(socket).also { it.start() }
            } catch (e: Exception) {
                runCatching { socket.close() }
                throw e
            }
        }

        private fun words(vararg values: Int): ByteArray =
            le(4 * values.size).apply { values.forEach(::putInt) }.array()

        /** A request body or event in the connection's byte order (little-endian, see the class comment). */
        private fun le(size: Int): ByteBuffer = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN)

        private fun ByteArray.u8(offset: Int): Int = this[offset].toInt() and 0xff
        private fun ByteArray.u16(offset: Int): Int =
            ByteBuffer.wrap(this).order(ByteOrder.LITTLE_ENDIAN).getShort(offset).toInt() and 0xffff
        private fun ByteArray.getInt(offset: Int): Int = ByteBuffer.wrap(this).order(ByteOrder.LITTLE_ENDIAN).getInt(offset)
        private fun ByteBuffer.u8(offset: Int): Int = get(offset).toInt() and 0xff
        private fun ByteBuffer.u16(offset: Int): Int = getShort(offset).toInt() and 0xffff
    }
}
