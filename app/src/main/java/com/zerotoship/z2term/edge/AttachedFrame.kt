package com.zerotoship.z2term.edge

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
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
import kotlin.math.roundToInt

/** One window-local layer. No screen coordinates, input channel or display overlay. */
@RequiresApi(34)
internal class AttachedFrame private constructor(private val service: AndroidActions, val windowId: Int) {
    private val root = SurfaceControl.Builder().setName("z2term frame").build()
    private val edges = mutableListOf<SurfaceControl>()
    private val corners = mutableListOf<SurfaceControl>()
    private val density = service.resources.displayMetrics.density
    private val thickness = 2f * density
    private val radius = (24f * density).roundToInt().coerceAtLeast(1)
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

    private fun bind(tx: SurfaceControl.Transaction, layer: SurfaceControl, image: Bitmap) {
        val hardware = checkNotNull(image.copy(Bitmap.Config.HARDWARE, false))
        checkNotNull(hardware.hardwareBuffer).use { buffer ->
            tx.setBuffer(layer, buffer).setVisibility(layer, true)
        }
    }

    private fun attach() {
        // Crop a stroked circle to each quadrant. The straight sections share one pixel.
        // All buffers are immutable after attachment, including during a live resize.
        val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xff36db94.toInt()
            style = Paint.Style.STROKE
            strokeWidth = thickness
        }
        val pixel = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
        pixel.eraseColor(stroke.color)
        SurfaceControl.Transaction().use { tx ->
            val hardware = checkNotNull(pixel.copy(Bitmap.Config.HARDWARE, false))
            checkNotNull(hardware.hardwareBuffer).use { buffer ->
                repeat(4) { i ->
                    val edge = SurfaceControl.Builder().setName("z2term edge $i").setParent(root).build()
                    edges.add(edge)
                    tx.setBuffer(edge, buffer).setVisibility(edge, true)
                }
            }
            // Top left, top right, bottom left, bottom right.
            repeat(4) { i ->
                val corner = SurfaceControl.Builder().setName("z2term corner $i").setParent(root).build()
                corners.add(corner)
                val image = Bitmap.createBitmap(radius, radius, Bitmap.Config.ARGB_8888)
                val cx = if (i % 2 == 0) radius.toFloat() else 0f
                val cy = if (i < 2) radius.toFloat() else 0f
                Canvas(image).drawCircle(cx, cy, radius - thickness / 2, stroke)
                bind(tx, corner, image)
            }
            tx.setLayer(root, Int.MAX_VALUE).apply()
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
                    if (settled) Log.i("AttachedFrame", "window $windowId screen=$screen local=$bounds")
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
        val r = minOf(radius.toFloat(), w / 2, h / 2)
        val scale = r / radius
        val t = thickness * scale
        val horizontal = w - 2 * r
        val vertical = h - 2 * r
        SurfaceControl.Transaction().use { tx ->
            tx.setScale(edges[0], horizontal, t).setPosition(edges[0], r, 0f)
            tx.setScale(edges[1], horizontal, t).setPosition(edges[1], r, h - t)
            tx.setScale(edges[2], t, vertical).setPosition(edges[2], 0f, r)
            tx.setScale(edges[3], t, vertical).setPosition(edges[3], w - t, r)
            corners.forEachIndexed { i, corner ->
                val x = if (i % 2 == 0) 0f else w - r
                val y = if (i < 2) 0f else h - r
                tx.setScale(corner, scale, scale).setPosition(corner, x, y)
            }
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
        corners.forEach { it.release() }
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
