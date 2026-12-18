package com.zerotoship.z2term.edge

import android.graphics.Bitmap
import android.graphics.Rect
import android.util.Log
import android.view.Choreographer
import android.view.SurfaceControl
import androidx.annotation.RequiresApi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** One window-local layer. No screen coordinates, input channel or display overlay. */
@RequiresApi(34)
internal class AttachedFrame private constructor(private val service: AndroidActions, val windowId: Int) {
    private val root = SurfaceControl.Builder().setName("z2term frame").build()
    private val edges = mutableListOf<SurfaceControl>()
    private val thickness = 2f * service.resources.displayMetrics.density
    private val local = Rect()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val requests = Channel<Boolean>(Channel.CONFLATED)
    private val choreographer = Choreographer.getInstance()
    private var pending = false
    private var changedAgain = false
    private val callback = Choreographer.FrameCallback {
        pending = false
        if (changedAgain) {
            changedAgain = false
            boundsChanged()
        }
    }
    private var settle: Job? = null

    /** Only the OS translates the frame. Collapse bursts and recheck after the last layout. */
    fun boundsChanged() {
        if (pending) {
            changedAgain = true
            return
        }
        // Start measuring on the first notice without waiting for another display frame.
        requests.trySend(false)
        pending = true
        choreographer.postFrameCallback(callback)
        settle?.cancel()
        settle = scope.launch {
            delay(180)
            requests.trySend(true)
        }
    }

    private fun attach() {
        // Share a single solid pixel. A resize only changes four transforms.
        val pixel = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
        pixel.eraseColor(0xff36db94.toInt())
        val hardware = checkNotNull(pixel.copy(Bitmap.Config.HARDWARE, false))
        checkNotNull(hardware.hardwareBuffer).use { buffer ->
            SurfaceControl.Transaction().use { tx ->
                repeat(4) {
                    val edge = SurfaceControl.Builder().setName("z2term edge $it").setParent(root).build()
                    edges.add(edge)
                    tx.setBuffer(edge, buffer).setVisibility(edge, true)
                }
                tx.setLayer(root, Int.MAX_VALUE).apply()
            }
        }
        service.attachAccessibilityOverlayToWindow(windowId, root)
        scope.launch(Dispatchers.IO) {
            // Keep remote node lookups off the UI thread. Never queue obsolete sizes.
            val previous = Rect()
            for (settled in requests) {
                try {
                    val window = service.windows.firstOrNull { it.id == windowId } ?: continue
                    val screen = Rect().also { window.getBoundsInScreen(it) }
                    if (!settled && screen.width() == previous.width() && screen.height() == previous.height()) continue
                    // Screen coordinates include freeform scaling. The attached surface inherits that
                    // transform, so its geometry must come from the unscaled window-local root.
                    val node = window.getRoot(0) ?: continue
                    // A cached root may still describe the previous layout during live resize.
                    if ((settled || !previous.isEmpty) && !node.refresh()) continue
                    val bounds = Rect().also { node.getBoundsInWindow(it) }
                    if (bounds.isEmpty) continue
                    withContext(Dispatchers.Main.immediate) { resize(bounds) }
                    previous.set(screen)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: RuntimeException) {
                    Log.w("AttachedFrame", "Cannot measure window $windowId", e)
                }
            }
        }
        boundsChanged()
    }

    private fun resize(bounds: Rect) {
        if (local == bounds) return
        val w = bounds.width().toFloat()
        val h = bounds.height().toFloat()
        val t = minOf(thickness, w / 2, h / 2)
        SurfaceControl.Transaction().use { tx ->
            tx.setScale(edges[0], w, t)
            tx.setScale(edges[1], w, t).setPosition(edges[1], 0f, h - t)
            tx.setScale(edges[2], t, h)
            tx.setScale(edges[3], t, h).setPosition(edges[3], w - t, 0f)
            tx.setPosition(root, bounds.left.toFloat(), bounds.top.toFloat())
                .setVisibility(root, true).apply()
        }
        local.set(bounds)
    }

    fun close() {
        choreographer.removeFrameCallback(callback)
        requests.close()
        scope.cancel()
        runCatching {
            SurfaceControl.Transaction().use { it.setVisibility(root, false).reparent(root, null).apply() }
        }
        edges.forEach { it.release() }
        root.release()
    }

    companion object {
        fun create(service: AndroidActions, windowId: Int): AttachedFrame? {
            val frame = AttachedFrame(service, windowId)
            return try {
                frame.attach()
                frame
            } catch (e: RuntimeException) {
                frame.close()
                Log.w("AttachedFrame", "Could not attach to window $windowId", e)
                null
            }
        }
    }
}
