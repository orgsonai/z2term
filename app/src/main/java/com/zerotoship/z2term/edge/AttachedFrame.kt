package com.zerotoship.z2term.edge

import android.graphics.Bitmap
import android.graphics.Rect
import android.util.Log
import android.view.SurfaceControl
import androidx.annotation.RequiresApi

/** One window-local layer. No screen coordinates, input channel or display overlay. */
@RequiresApi(34)
internal class AttachedFrame private constructor(val windowId: Int, private val thickness: Float) {
    private val root = SurfaceControl.Builder().setName("z2term frame").build()
    private val edges = mutableListOf<SurfaceControl>()
    private var width = 0
    private var height = 0

    private fun attach(service: AndroidActions, bounds: Rect) {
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
        resize(bounds)
        service.attachAccessibilityOverlayToWindow(windowId, root)
    }

    fun resize(bounds: Rect) {
        if (width == bounds.width() && height == bounds.height()) return
        val w = bounds.width().toFloat()
        val h = bounds.height().toFloat()
        val t = minOf(thickness, w / 2, h / 2)
        SurfaceControl.Transaction().use { tx ->
            tx.setScale(edges[0], w, t)
            tx.setScale(edges[1], w, t).setPosition(edges[1], 0f, h - t)
            tx.setScale(edges[2], t, h)
            tx.setScale(edges[3], t, h).setPosition(edges[3], w - t, 0f)
            tx.setVisibility(root, true).apply()
        }
        width = bounds.width()
        height = bounds.height()
    }

    fun close() {
        runCatching {
            SurfaceControl.Transaction().use { it.setVisibility(root, false).reparent(root, null).apply() }
        }
        edges.forEach { it.release() }
        root.release()
    }

    companion object {
        fun create(service: AndroidActions, windowId: Int, bounds: Rect): AttachedFrame? {
            val frame = AttachedFrame(windowId, 2f * service.resources.displayMetrics.density)
            return try {
                frame.attach(service, bounds)
                frame
            } catch (e: RuntimeException) {
                frame.close()
                Log.w("AttachedFrame", "Could not attach to window $windowId", e)
                null
            }
        }
    }
}
