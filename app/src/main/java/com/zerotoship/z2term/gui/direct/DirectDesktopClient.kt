package com.zerotoship.z2term.gui.direct

import android.graphics.Bitmap
import android.util.Log
import androidx.core.graphics.createBitmap
import com.zerotoship.z2term.gui.RemoteDesktopClient
import com.zerotoship.z2term.gui.rfb.RfbClient
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import kotlinx.coroutines.flow.MutableStateFlow

/** Pixels come from Xvfb's XWD file. RFB carries input and clipboard. */
internal class DirectDesktopClient(
    private val source: () -> File,
    private val port: Int,
    private val display: Int,
) : RemoteDesktopClient {
    @Volatile private var control = RfbClient(port = port, inputOnly = true)
    private val lifecycleLock = Any()
    private class Framebuffer(
        val file: RandomAccessFile,
        val reader: XwdFrameReader,
        val bitmap: Bitmap,
        val control: RfbClient,
    ) {
        var damage: X11Damage? = null // Guarded by lifecycleLock.
    }

    @Volatile private var framebuffer: Framebuffer? = null
    @Volatile private var closed = false
    override val width get() = framebuffer?.reader?.bounds?.width ?: 0
    override val height get() = framebuffer?.reader?.bounds?.height ?: 0
    override val desktopName = "X11"
    override val frame get() = framebuffer?.bitmap
    override val frameLock = Any()
    override val redraw = MutableStateFlow(0)
    override var onRemoteClipboardText: ((String) -> Unit)?
        get() = control.onRemoteClipboardText
        set(value) { control.onRemoteClipboardText = value }

    private val visibility = Object()
    private val viewers = mutableSetOf<Any>()

    override fun setViewing(owner: Any, viewing: Boolean) {
        synchronized(visibility) {
            if (viewing) viewers.add(owner) else viewers.remove(owner)
            visibility.notifyAll()
        }
    }

    override fun connect(timeoutMs: Int) {
        val connection = synchronized(lifecycleLock) {
            val listener = control.onRemoteClipboardText
            releaseFramebuffer()
            control.close()
            closed = false
            RfbClient(port = port, inputOnly = true).also {
                it.onRemoteClipboardText = listener
                control = it
            }
        }
        var openedFile: RandomAccessFile? = null
        try {
            // x11vnc starts after Xvfb has created the framebuffer. GuiSession retries refused connections.
            connection.connect(timeoutMs)
            val file = RandomAccessFile(source(), "r")
            openedFile = file
            val header = ByteArray(100).also { file.readFully(it) }
            val layout = XwdFrame.parse(header, file.length())
            check(connection.width == layout.width && connection.height == layout.height) {
                "Input and framebuffer dimensions differ"
            }
            val reader = XwdFrameReader(file, layout)
            val bitmap = createBitmap(layout.width, layout.height)
            reader.read(reader.bounds, force = true)
            bitmap.setPixels(reader.pixels, 0, layout.width, 0, 0, layout.width, layout.height)
            synchronized(lifecycleLock) {
                if (closed || control !== connection) throw IOException("Direct display closed")
                framebuffer = Framebuffer(file, reader, bitmap, connection)
            }
            redraw.value++
        } catch (e: Exception) {
            runCatching { openedFile?.close() }
            connection.close()
            throw e
        }
    }

    override fun run() {
        val screen = framebuffer ?: return
        val receiver = Thread({ screen.control.run() }, "direct-input").apply { isDaemon = true; start() }
        try {
            updateFromDamage(screen)
            updateByPolling(screen)
        } catch (e: IOException) {
            if (isActive(screen)) throw e
        } finally {
            synchronized(lifecycleLock) {
                if (framebuffer === screen) releaseFramebuffer()
            }
            screen.control.close()
            receiver.join(1000)
        }
    }

    private fun updateFromDamage(screen: Framebuffer) {
        val bounds = screen.reader.bounds
        val damage = runCatching { X11Damage.open(display, bounds.width, bounds.height) }.getOrElse {
            if (isActive(screen)) Log.i(TAG, "XDamage unavailable. Polling XWD", it)
            return
        }
        try {
            synchronized(lifecycleLock) {
                if (!isActive(screen)) return
                screen.damage = damage
            }
            Log.i(TAG, "Watching X11 changes for display :$display")
            var nextFrame = System.nanoTime()
            var nextFullRead = nextFrame
            while (isActive(screen)) {
                if (!waitForView(screen)) {
                    nextFullRead = System.nanoTime()
                    continue
                }
                val now = System.nanoTime()
                val full = now >= nextFullRead
                val area = try {
                    if (!full && !damage.awaitChange(waitMillis(nextFullRead))) continue
                    Thread.sleep(waitMillis(nextFrame).toLong())
                    if (!isActive(screen) || !isViewed()) continue
                    val dirty = damage.takeBounds()
                    if (full) bounds else dirty
                } catch (e: Exception) {
                    if (isActive(screen)) Log.i(TAG, "XDamage stopped. Polling XWD", e)
                    return
                }
                if (area == null || !isActive(screen) || !isViewed()) continue
                val started = System.nanoTime()
                nextFrame = started + DAMAGE_INTERVAL_NS
                // Refresh occasionally in case rendering to the screen bypassed XDamage.
                if (full) nextFullRead = started + FULL_READ_INTERVAL_NS
                publish(screen, area)
            }
        } finally {
            synchronized(lifecycleLock) {
                if (screen.damage === damage) screen.damage = null
            }
            runCatching { damage.close() }
        }
    }

    private fun updateByPolling(screen: Framebuffer) {
        while (isActive(screen)) {
            if (!waitForView(screen)) continue
            val started = System.nanoTime()
            publish(screen, screen.reader.bounds)
            Thread.sleep(waitMillis(started + POLL_INTERVAL_NS).toLong())
        }
    }

    private fun publish(screen: Framebuffer, requested: XwdRegion) {
        val updated = screen.reader.read(requested) ?: return
        val stride = screen.reader.bounds.width
        synchronized(frameLock) {
            if (framebuffer !== screen) return
            screen.bitmap.setPixels(
                screen.reader.pixels, updated.top * stride + updated.left, stride,
                updated.left, updated.top, updated.width, updated.height,
            )
        }
        redraw.value++
    }

    private fun isActive(screen: Framebuffer): Boolean =
        framebuffer === screen && !closed && screen.control.connected.value

    private fun isViewed(): Boolean = synchronized(visibility) { viewers.isNotEmpty() }

    private fun waitForView(screen: Framebuffer): Boolean = synchronized(visibility) {
        if (viewers.isNotEmpty()) return@synchronized isActive(screen)
        if (isActive(screen)) visibility.wait(250)
        false
    }

    private fun waitMillis(deadline: Long): Int =
        ((deadline - System.nanoTime()).coerceAtLeast(0L) + 999_999L).div(1_000_000L).toInt()

    private fun releaseFramebuffer() {
        val screen = framebuffer ?: return
        framebuffer = null
        runCatching { screen.damage?.close() }
        runCatching { screen.file.close() }
    }

    override fun sendPointerEvent(buttonMask: Int, x: Int, y: Int) = control.sendPointerEvent(buttonMask, x, y)
    override fun sendKeyEvent(keysym: Int, down: Boolean) = control.sendKeyEvent(keysym, down)
    override fun sendClipboardText(text: String) = control.sendClipboardText(text)

    override fun close() {
        synchronized(lifecycleLock) {
            closed = true
            control.close()
            releaseFramebuffer()
        }
        synchronized(visibility) { visibility.notifyAll() }
    }

    private companion object {
        const val TAG = "DirectDesktopClient"
        const val DAMAGE_INTERVAL_NS = 16_666_667L // Up to 60 updates per second.
        const val POLL_INTERVAL_NS = 33_333_334L
        const val FULL_READ_INTERVAL_NS = 1_000_000_000L
    }
}
