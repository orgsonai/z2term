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

/**
 * One window-local layer. No screen coordinates, input channel or display overlay.
 *
 * With [parent], this is attached to the caption bar the system draws over the top of the parent window.
 * The caption sits above every window of the app, so since 1.2.101 the whole outline is drawn here, down to
 * the parent's bottom on screen, and the parent's own outline is hidden. Menus and dialogs then cannot cover
 * or shift it: a dialog window has shadow insets the accessibility API does not report, so an outline attached
 * to it lands up and to the left. Before the parent is measured only the top part is drawn (1.2.96).
 * Line width and radius follow the parent's on-screen size.
 */
@RequiresApi(34)
internal class AttachedFrame private constructor(
    private val service: AndroidActions,
    val windowId: Int,
    private val parent: AttachedFrame? = null,
) {
    /** Screen pixels per window-local pixel (freeform windows can be scaled). */
    @Volatile var scale = 1f
        private set
    /** Called on the main thread after the outline changed size. */
    var onResized: (() -> Unit)? = null
    private var unit = 1f
    /** The window on screen at the last measurement (main thread). */
    val screenRect = Rect()
    private var fullHeight = -1f
    private var shown = true

    /** Hide or show this outline (a caption part draws it instead). Main thread. */
    fun setShown(value: Boolean) {
        if (shown == value) return
        shown = value
        if (local.isEmpty) return
        runCatching { SurfaceControl.Transaction().use { it.setVisibility(root, value).apply() } }
    }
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
                    // A caption part also follows the parent's height, which can change on its own.
                    if (!settled && parent == null && screen.width() == previous.width() &&
                        screen.height() == previous.height()) continue
                    // Screen coordinates include freeform scaling. The attached surface inherits that
                    // transform, so its geometry must come from the unscaled window-local root.
                    val node = window.getRoot(0) ?: continue
                    // A cached root may still describe the previous layout during live resize.
                    if ((settled || !previous.isEmpty) && !node.refresh()) continue
                    val bounds = Rect().also { node.getBoundsInWindow(it) }
                    if (bounds.isEmpty) continue
                    if (settled) Log.i("AttachedFrame", "window $windowId screen=$screen local=$bounds")
                    withContext(Dispatchers.Main.immediate) { resize(bounds, screen) }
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

    private fun resize(bounds: Rect, screen: Rect) {
        val screenScale = screen.width().toFloat() / bounds.width()
        scale = screenScale
        // A caption part draws in its own window's units, matching the parent's on-screen line and radius.
        val u = parent?.let { (it.scale / screenScale).takeIf { v -> v.isFinite() && v > 0f } } ?: 1f
        // A caption part reaches down to the parent's bottom on screen, in this window's units.
        val p = parent?.screenRect
        val full = if (p != null && !p.isEmpty && p.bottom > screen.top) (p.bottom - screen.top) / screenScale else -1f
        screenRect.set(screen)
        if (local == bounds && unit == u && fullHeight == full) return
        val w = bounds.width().toFloat()
        val h = if (full > 0f) full else bounds.height().toFloat()
        val top = parent != null && full <= 0f
        val r = if (top) minOf(radius * u, w / 2) else minOf(radius * u, w / 2, h / 2)
        val cornerScale = r / radius
        val t = thickness * cornerScale
        val horizontal = w - 2 * r
        val vertical = if (top) (h - r).coerceAtLeast(0f) else h - 2 * r
        SurfaceControl.Transaction().use { tx ->
            tx.setScale(edges[0], horizontal, t).setPosition(edges[0], r, 0f)
            tx.setScale(edges[1], horizontal, t).setPosition(edges[1], r, h - t).setVisibility(edges[1], !top)
            tx.setScale(edges[2], t, vertical).setPosition(edges[2], 0f, r)
            tx.setScale(edges[3], t, vertical).setPosition(edges[3], w - t, r)
            corners.forEachIndexed { i, corner ->
                val x = if (i % 2 == 0) 0f else w - r
                val y = if (i < 2) 0f else h - r
                tx.setScale(corner, cornerScale, cornerScale).setPosition(corner, x, y)
                if (i >= 2) tx.setVisibility(corner, !top)
            }
            tx.setPosition(root, bounds.left.toFloat(), bounds.top.toFloat())
                .setVisibility(root, shown).apply()
        }
        local.set(bounds)
        unit = u
        fullHeight = full
        parent?.setShown(full <= 0f)
        onResized?.invoke()
    }

    fun close() {
        parent?.setShown(true)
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
        fun create(service: AndroidActions, windowId: Int, parent: AttachedFrame? = null): AttachedFrame? {
            val frame = AttachedFrame(service, windowId, parent)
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
