package com.zerotoship.z2term.edge

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.HardwareRenderer
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.PorterDuff
import android.graphics.Rect
import android.graphics.RenderNode
import android.hardware.HardwareBuffer
import android.media.ImageReader
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Display
import androidx.annotation.RequiresApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor

/** One screenshot for all automatic bars. Images are released after sampling, never saved. */
internal class EdgeHandleContrast(
    private val targets: List<Target>,
    private val canSample: () -> Boolean,
) {
    class Target(val area: () -> Rect?, val paint: (Boolean) -> Unit) {
        var black: Boolean? = null
    }

    private val main = Handler(Looper.getMainLooper())
    @Volatile private var disposed = false
    private var inFlight = false
    private val tick = Runnable { capture() }
    // The capability check is a binder call. A connected service keeps its capabilities.
    private var checkedService: AndroidActions? = null
    private var checkedCanCapture = false
    private val samplerLock = Any()
    private var sampler: RegionSampler? = null // Guarded by samplerLock.

    fun refresh() {
        main.removeCallbacks(tick)
        if (!inFlight) schedule(250)
    }

    fun dispose() {
        disposed = true
        main.removeCallbacks(tick)
        synchronized(samplerLock) {
            sampler?.close()
            sampler = null
        }
    }

    private fun schedule(delay: Long) {
        if (!disposed && targets.isNotEmpty() && service() != null) main.postDelayed(tick, delay)
    }

    private fun service(): AndroidActions? {
        if (Build.VERSION.SDK_INT < 30) return null
        val current = AndroidActions.contrastService() ?: return null
        if (current !== checkedService) {
            checkedCanCapture = runCatching {
                (current.serviceInfo?.capabilities ?: 0) and AccessibilityServiceInfo.CAPABILITY_CAN_TAKE_SCREENSHOT != 0
            }.getOrDefault(false)
            checkedService = current
        }
        return current.takeIf { checkedCanCapture }
    }

    private fun capture() {
        if (disposed || inFlight || Build.VERSION.SDK_INT < 30) return
        val sourceService = service() ?: return
        if (!canSample()) { schedule(1000); return }
        val regions = targets.mapNotNull { target -> target.area()?.let { target to Rect(it) } }
        if (regions.isEmpty()) { schedule(1000); return }
        inFlight = true
        // 取得の時刻を残す。z2-shot はこれを見て撮影間隔が空くまで待つ (RegionShot)。
        lastRequestAt = SystemClock.uptimeMillis()
        capture(sourceService, regions)
    }

    @RequiresApi(30)
    private fun capture(sourceService: AndroidActions, regions: List<Pair<Target, Rect>>) {
        fun complete(samples: List<Double?>?, delay: Long = 1000) {
            main.post {
                inFlight = false
                if (disposed) return@post
                if (sourceService === service() && canSample()) {
                    regions.forEachIndexed { index, (target, area) ->
                        val luminance = samples?.getOrNull(index)
                        // A moved or detached view invalidates an outstanding sample.
                        if (luminance != null && target.area() == area) {
                            val black = EdgeBarContrast.useBlack(luminance, target.black)
                            if (black != target.black) { target.black = black; target.paint(black) }
                        }
                    }
                }
                schedule(delay)
            }
        }
        try {
            sourceService.takeScreenshot(Display.DEFAULT_DISPLAY, Dispatchers.Default.asExecutor(),
                object : AccessibilityService.TakeScreenshotCallback {
                    override fun onSuccess(result: AccessibilityService.ScreenshotResult) {
                        val buffer = result.hardwareBuffer
                        var hardware: Bitmap? = null
                        val samples = try {
                            hardware = Bitmap.wrapHardwareBuffer(buffer, result.colorSpace)
                            // Only the sampled pixels leave the GPU, not the whole screen.
                            hardware?.let { image ->
                                synchronized(samplerLock) {
                                    if (disposed) null else {
                                        val use = sampler ?: RegionSampler().also { sampler = it }
                                        use.sample(image, regions.map { it.second }).map { it?.let(::luminance) }
                                    }
                                }
                            }
                        } catch (_: Exception) { null }
                        finally { hardware?.recycle(); buffer.close() }
                        complete(samples, if (samples == null) 5000 else 1000)
                    }

                    override fun onFailure(errorCode: Int) {
                        complete(null, if (errorCode == AccessibilityService.ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT) 1000 else 5000)
                    }
                })
        } catch (_: Exception) { complete(null, 5000) }
    }

    internal companion object {
        /**
         * 直近に画面取得を要求した時刻 ([SystemClock.uptimeMillis])。
         *
         * ⭐ **他の取得要求と共有する。** Android は画面取得の間隔に下限があり、続けて撮ると
         * `ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT` で断られる。バーの配色は約1秒ごとに
         * 撮っているので、`z2-shot` はここを見て必要なぶん待つ。
         */
        @Volatile var lastRequestAt = 0L
        const val MIN_INTERVAL_MS = 1000L
    }

    /** Mean luminance of the opaque samples of one bar, or null when none is opaque. */
    private fun luminance(samples: IntArray): Double? {
        var total = 0.0
        var count = 0
        for (color in samples) {
            if (Color.alpha(color) > 0.9f * 255) { total += Color.luminance(color); count++ }
        }
        return if (count > 0) total / count else null
    }

    /**
     * Reads a 3x9 grid of pixels from each bar's area of a hardware screenshot.
     *
     * The screenshot stays on the GPU: each area is drawn, without filtering, into its own 3x9
     * cell of a small offscreen surface, so every cell holds the pixel at the centre of a
     * 1/3 x 1/9 step of the area. Only that surface is read back. Copying the whole screen to
     * memory once a second used about half of the app's idle CPU.
     */
    private class RegionSampler {
        private val renderer = HardwareRenderer().apply { isOpaque = false }
        private val node = RenderNode("edge-contrast")
        private val paint = Paint().apply { isFilterBitmap = false }
        private var reader: ImageReader? = null

        init { renderer.setContentRoot(node) }

        fun sample(image: Bitmap, areas: List<Rect>): List<IntArray?> {
            val width = COLUMNS * areas.size
            val target = reader?.takeIf { it.width == width } ?: run {
                reader?.close()
                ImageReader.newInstance(width, ROWS, PixelFormat.RGBA_8888, 1,
                    HardwareBuffer.USAGE_CPU_READ_OFTEN or HardwareBuffer.USAGE_GPU_COLOR_OUTPUT,
                ).also {
                    reader = it
                    renderer.setSurface(it.surface)
                }
            }
            val clipped = areas.map { requested ->
                Rect(requested).takeIf { it.intersect(0, 0, image.width, image.height) && !it.isEmpty }
            }
            node.setPosition(0, 0, width, ROWS)
            val canvas = node.beginRecording(width, ROWS)
            try {
                canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
                clipped.forEachIndexed { index, area ->
                    if (area != null) {
                        canvas.drawBitmap(image, area, Rect(index * COLUMNS, 0, (index + 1) * COLUMNS, ROWS), paint)
                    }
                }
            } finally {
                node.endRecording()
            }
            renderer.createRenderRequest().setWaitForPresent(true).syncAndDraw()
            // One frame was just drawn and presented, so take exactly that one. acquireLatestImage
            // would try a second image after it, which maxImages = 1 refuses with a logged warning
            // every second, although the first image is returned.
            val frame = target.acquireNextImage() ?: return areas.map { null }
            frame.use {
                val plane = it.planes[0]
                val bytes = plane.buffer
                return clipped.mapIndexed { index, area ->
                    if (area == null) return@mapIndexed null
                    IntArray(COLUMNS * ROWS) { cell ->
                        val at = (cell / COLUMNS) * plane.rowStride + (index * COLUMNS + cell % COLUMNS) * plane.pixelStride
                        Color.argb(bytes.get(at + 3).toInt() and 0xff, bytes.get(at).toInt() and 0xff,
                            bytes.get(at + 1).toInt() and 0xff, bytes.get(at + 2).toInt() and 0xff)
                    }
                }
            }
        }

        fun close() {
            renderer.destroy()
            reader?.close()
            reader = null
        }

        companion object {
            // Sample only the inward strip, keeping cost independent of the bar's length.
            const val COLUMNS = 3
            const val ROWS = 9
        }
    }
}
