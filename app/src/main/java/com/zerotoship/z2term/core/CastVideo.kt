package com.zerotoship.z2term.core

import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.Typeface
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.media.MediaMuxer
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.FileProvider
import com.zerotoship.z2term.R
import com.zerotoship.z2term.emulator.TerminalEmulator
import com.zerotoship.z2term.emulator.resolveTheme
import com.zerotoship.z2term.icon.setZ2SmallIcon
import com.zerotoship.z2term.settings.AppSettings
import com.zerotoship.z2term.settings.CustomThemeStore
import com.zerotoship.z2term.ui.terminal.drawBuffer
import com.zerotoship.z2term.ui.theme.TerminalFontOptions
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.Executors
import kotlin.math.ceil

/**
 * 再生用の記録 (.cast) を MP4 (1.2.77) と GIF (1.2.78) に書き出す (利用者の要望)。外のライブラリは使わない
 * (MP4 は Android の MediaCodec の H.264 と MediaMuxer、GIF は自前の [GifWriter]。ライセンスの追加なし)。
 *
 * - **見た目はタブと同じ** (利用者の決定): タブの描画と同じ [drawBuffer] で、今の書体 ([TerminalFontOptions]) と
 *   色の組み合わせ (テーマ) で 1 コマずつ画像に描く。記録は見えない [TerminalEmulator] に流す。
 * - **大きさは横幅で指定し、縦横比は保つ** (利用者の決定、[ExportOptions.width]): 記録の中で最大の桁数
 *   ([CastFrames.largestSize]) が横幅に収まるように文字の大きさを決め、縦は行数で決まる。MP4 は 16 の倍数に揃え、
 *   変換器が受けない大きさなら同じ比で小さくする。
 * - **時間** ([ExportTimeline]): 待ちは速さで割り、長い待ちは縮める。1/[ExportOptions.fps] 秒の枠ごとに、画面が
 *   変わった枠だけを 1 コマにする。範囲 ([ExportOptions.from]〜[ExportOptions.to]) を切り出せる。最後の画面は
 *   [HOLD_END_SECONDS] 秒見せる。
 * - MP4 は画像 (ARGB) を YUV420 に直して `getInputImage` へ時刻つきで書く (Surface に描くと、変換にかかった時間が
 *   そのまま動画の時刻になって、時刻を付けられないため)。
 * - GIF は全部のコマで共通の 256 色。先に一度コマを描いて色を数え ([GifPalette])、それから書く。
 */
internal object CastVideo {
    const val HOLD_END_SECONDS = 1.0
    private const val PAD_PX = 8
    private const val MIME = MediaFormat.MIMETYPE_VIDEO_AVC

    /** 文字の大きさと画像の大きさ。[left] は画面を描き始める横の位置。[codec] は MP4 の変換器の名前 (GIF は null)。 */
    private class Layout(val textPaint: Paint, val cellW: Float, val lineHeight: Float, val baseline: Float,
        val width: Int, val height: Int, val left: Float, val codec: String?)

    /** 見えない画面と、それを描く画像。 */
    private class Screen(context: Context, recording: Cast.Recording, private val layout: Layout,
        snapshot: AppSettings.Snapshot) {
        val emu = TerminalEmulator(output = {}, initialRows = recording.rows, initialColumns = recording.cols)
        private val bitmap = Bitmap.createBitmap(layout.width, layout.height, Bitmap.Config.ARGB_8888)
        private val canvas = android.graphics.Canvas(bitmap)
        private val bgPaint = Paint().apply { isAntiAlias = false }
        private val handlePaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val underlinePaint = Paint().apply { strokeWidth = (layout.textPaint.textSize / 14f).coerceAtLeast(1f) }
        val pixels = IntArray(layout.width * layout.height)

        init {
            CustomThemeStore.ensureLoaded(context)
            emu.colors.applyTheme(resolveTheme(snapshot.themeName, CustomThemeStore.theme.value))
            emu.ambiguousAsWide = snapshot.ambiguousAsWide
        }

        fun apply(e: Cast.Event) {
            when (e.type) {
                "o" -> { val b = e.data.toByteArray(Charsets.UTF_8); emu.processBytes(b, b.size) }
                "r" -> Cast.size(e.data)?.let { (c, r) -> emu.resize(r, c) }
            }
        }

        fun render(): IntArray {
            bgPaint.color = emu.colors.defaultBackground
            canvas.drawRect(0f, 0f, layout.width.toFloat(), layout.height.toFloat(), bgPaint)
            canvas.save()
            canvas.translate(layout.left, PAD_PX.toFloat())
            drawBuffer(canvas, emu, layout.textPaint, bgPaint, handlePaint, underlinePaint, layout.cellW, layout.lineHeight,
                layout.baseline, emu.buffer.rows, emu.buffer.columns, scrollOffset = 0, selection = null)
            canvas.restore()
            bitmap.getPixels(pixels, 0, layout.width, 0, 0, layout.width, layout.height)
            return pixels
        }

        fun recycle() = bitmap.recycle()
    }

    /**
     * [recording] を [options] のとおり [out] へ書き出す。[onProgress] は 0〜100。
     * 途中で失敗したら例外 (書きかけのファイルは消す)。
     */
    fun export(context: Context, recording: Cast.Recording, out: File, options: ExportOptions, onProgress: (Int) -> Unit) {
        val snapshot = runBlocking { AppSettings(context).flow.first() }
        val typeface = TerminalFontOptions.loadTypeface(context, TerminalFontOptions.byId(snapshot.fontId)) ?: Typeface.MONOSPACE
        val layout = layout(typeface, recording, options)
        var ok = false
        try {
            when (options.format) {
                ExportFormat.MP4 -> mp4(context, recording, layout, snapshot, options, out, onProgress)
                ExportFormat.GIF -> gif(context, recording, layout, snapshot, options, out, onProgress)
            }
            ok = true
        } finally {
            if (!ok) out.delete()
        }
    }

    /**
     * 画像の横幅は指定どおり ([ExportOptions.width]。MP4 は 16 の倍数に切り下げ)。その中に最大の桁数が収まる
     * いちばん大きい文字を探し、余った数ピクセルは左右の余白に分ける (1.2.83)。
     * 1.2.78〜1.2.80 は横 640 の指定で 656 に、1.2.81〜1.2.82 は縮めすぎて 576 になっていた
     * (文字の幅は大きさにぴったり比例しないため、比で 1 回縮めるやり方では合わない)。
     * MP4 で変換器がその大きさを受けないときは、横幅を 1 割ずつ狭めて探し直す。
     */
    private fun layout(typeface: Typeface, recording: Cast.Recording, options: ExportOptions): Layout {
        val (cols, rows) = CastFrames.largestSize(recording)
        var width = if (options.format == ExportFormat.GIF) options.width else (options.width / 16) * 16
        while (true) {
            val room = width - 2 * PAD_PX
            val paint = fitText(typeface, cols, room)
            val m = paint.fontMetrics
            val lineHeight = (m.descent - m.ascent + m.leading).coerceAtLeast(1f)
            val cellW = paint.measureText("M").coerceAtLeast(1f)
            val left = PAD_PX + ((room - cols * cellW) / 2f).coerceAtLeast(0f)
            var h = ceil(rows * lineHeight + 2 * PAD_PX).toInt().coerceAtLeast(16)
            if (options.format == ExportFormat.GIF) return Layout(paint, cellW, lineHeight, -m.ascent, width, h, left, null)
            h = ((h + 15) / 16) * 16
            encoderFor(width, h)?.let { return Layout(paint, cellW, lineHeight, -m.ascent, width, h, left, it) }
            width = ((width * 9 / 10) / 16) * 16
            if (width < 64) throw IllegalStateException("No video encoder accepts this screen size")
        }
    }

    /** [cols] 桁が [room] ピクセルに収まる、いちばん大きい文字 (二分探索)。 */
    private fun fitText(typeface: Typeface, cols: Int, room: Int): Paint {
        fun paint(size: Float) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.typeface = typeface; textSize = size; isSubpixelText = true
        }
        fun fits(size: Float) = cols * paint(size).measureText("M") <= room
        val guess = room * 100f / (cols * paint(100f).measureText("M").coerceAtLeast(1f))
        var lo = 1f
        var hi = guess * 1.1f
        if (fits(hi)) lo = hi
        else repeat(24) {
            val mid = (lo + hi) / 2f
            if (fits(mid)) lo = mid else hi = mid
        }
        return paint(lo)
    }

    private fun mp4(context: Context, recording: Cast.Recording, layout: Layout, snapshot: AppSettings.Snapshot,
        options: ExportOptions, out: File, onProgress: (Int) -> Unit) {
        val width = layout.width; val height = layout.height
        val screen = Screen(context, recording, layout, snapshot)
        val format = MediaFormat.createVideoFormat(MIME, width, height).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
            setInteger(MediaFormat.KEY_BIT_RATE, (width * height * 3).coerceIn(1_000_000, 12_000_000))
            setInteger(MediaFormat.KEY_FRAME_RATE, options.fps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        }
        val codec = MediaCodec.createByCodecName(checkNotNull(layout.codec))
        var muxer: MediaMuxer? = null
        var track = -1
        var muxing = false
        val info = MediaCodec.BufferInfo()
        try {
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()
            muxer = MediaMuxer(out.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)

            fun drain(endOfStream: Boolean) {
                while (true) {
                    val index = codec.dequeueOutputBuffer(info, if (endOfStream) 10_000L else 0L)
                    when {
                        index == MediaCodec.INFO_TRY_AGAIN_LATER -> if (!endOfStream) return
                        index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            track = muxer!!.addTrack(codec.outputFormat)
                            muxer!!.start(); muxing = true
                        }
                        index >= 0 -> {
                            val buffer = codec.getOutputBuffer(index)
                            if (buffer != null && info.size > 0 && (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 && muxing) {
                                buffer.position(info.offset); buffer.limit(info.offset + info.size)
                                muxer!!.writeSampleData(track, buffer, info)
                            }
                            codec.releaseOutputBuffer(index, false)
                            if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) return
                        }
                    }
                }
            }

            var lastPts = -1L
            fun submit(seconds: Double, pixels: IntArray?) {
                var pts = (seconds * 1_000_000).toLong()
                if (pts <= lastPts) pts = lastPts + 1
                lastPts = pts
                var index: Int
                do {
                    index = codec.dequeueInputBuffer(10_000L)
                    if (index < 0) drain(false)
                } while (index < 0)
                if (pixels == null) {
                    codec.queueInputBuffer(index, 0, 0, pts, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                    return
                }
                val image = codec.getInputImage(index) ?: throw IllegalStateException("Encoder gave no input image")
                writeYuv(image, pixels, width, height)
                codec.queueInputBuffer(index, 0, width * height * 3 / 2, pts, 0)
                drain(false)
            }

            val endTime = ExportTimeline.run(recording, options, HOLD_END_SECONDS,
                apply = { screen.apply(recording.events[it]) },
                emit = { t -> submit(t, screen.render()) },
                progress = onProgress)
            // 最後の画面を終わりまで見せる。MP4 の最後のコマの長さは、作り手 (MediaMuxer) が 1 つ前のコマとの間隔で
            // 決めるので、同じ絵を終わりの直前に 1 コマ間隔で 2 つ置き、終わりの時刻ちょうどで止める
            // (1.2.81。1.2.77〜1.2.80 は最後の待ちがもう一度足され、動画が 1 秒長かった)。
            val step = 1.0 / options.fps
            submit(endTime - 2 * step, screen.pixels)
            submit(endTime - step, screen.pixels)
            submit(endTime, null)
            drain(true)
        } finally {
            runCatching { codec.stop() }; runCatching { codec.release() }
            runCatching { if (muxing) muxer?.stop() }; runCatching { muxer?.release() }
            screen.recycle()
        }
    }

    private fun gif(context: Context, recording: Cast.Recording, layout: Layout, snapshot: AppSettings.Snapshot,
        options: ExportOptions, out: File, onProgress: (Int) -> Unit) {
        // 1 回目: コマを描いて色を数える (全部のコマで共通の 256 色を決めるため)。
        val counting = Screen(context, recording, layout, snapshot)
        val builder = GifPalette.Builder()
        try {
            ExportTimeline.run(recording, options, HOLD_END_SECONDS,
                apply = { counting.apply(recording.events[it]) },
                emit = { builder.add(counting.render(), step = 3) },
                progress = { onProgress(it * 3 / 10) })
        } finally { counting.recycle() }
        val palette = builder.build()
        // 2 回目: 書く。
        val screen = Screen(context, recording, layout, snapshot)
        try {
            BufferedOutputStream(FileOutputStream(out), 64 * 1024).use { stream ->
                val writer = GifWriter(stream, layout.width, layout.height, palette)
                val endTime = ExportTimeline.run(recording, options, HOLD_END_SECONDS,
                    apply = { screen.apply(recording.events[it]) },
                    emit = { t -> writer.frame(t, screen.render()) },
                    progress = { onProgress(30 + it * 7 / 10) })
                writer.finish(endTime)
            }
        } finally { screen.recycle() }
    }

    /** その大きさを受ける H.264 の変換器の名前。無ければ null。 */
    private fun encoderFor(width: Int, height: Int): String? =
        MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.firstOrNull { info ->
            info.isEncoder && info.supportedTypes.any { it.equals(MIME, ignoreCase = true) } && runCatching {
                val caps = info.getCapabilitiesForType(MIME)
                caps.colorFormats.contains(MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible) &&
                    caps.videoCapabilities.isSizeSupported(width, height)
            }.getOrDefault(false)
        }?.name

    /** ARGB の画素を YUV420 (BT.601、限定範囲) で変換器の入力の画像へ書く。色差は 2×2 の左上の画素から取る。 */
    private fun writeYuv(image: android.media.Image, argb: IntArray, width: Int, height: Int) {
        val planes = image.planes
        val y = planes[0]; val u = planes[1]; val v = planes[2]
        val yBuf = y.buffer; val uBuf = u.buffer; val vBuf = v.buffer
        for (row in 0 until height) {
            val yBase = row * y.rowStride
            val src = row * width
            for (col in 0 until width) {
                val c = argb[src + col]
                val r = (c shr 16) and 0xff; val g = (c shr 8) and 0xff; val b = c and 0xff
                yBuf.put(yBase + col * y.pixelStride, (((66 * r + 129 * g + 25 * b + 128) shr 8) + 16).toByte())
            }
        }
        for (row in 0 until height / 2) {
            val uBase = row * u.rowStride
            val vBase = row * v.rowStride
            val src = row * 2 * width
            for (col in 0 until width / 2) {
                val c = argb[src + col * 2]
                val r = (c shr 16) and 0xff; val g = (c shr 8) and 0xff; val b = c and 0xff
                uBuf.put(uBase + col * u.pixelStride, (((-38 * r - 74 * g + 112 * b + 128) shr 8) + 128).toByte())
                vBuf.put(vBase + col * v.pixelStride, (((112 * r - 94 * g - 18 * b + 128) shr 8) + 128).toByte())
            }
        }
    }
}

/**
 * 書き出しの受付 (1.2.77、GIF と指定は 1.2.78)。1 本ずつ順に変換し、進み具合を通知と [jobs] (⚪ の画面) に出す。
 * 終わったら進み具合の通知を消す。失敗したときの通知も 10 秒で消える (1.2.88。通知欄に何も残さない)。置き場は ⚪ の保存先 (ログと同じフォルダ)、名前は記録と同じで拡張子だけ違う。
 * 通知はどれも runCatching の中で出す (通知の許可が無ければ出ないだけで、書き出しは続く)。lint はそれを読めないので抑止する。
 */
@SuppressLint("MissingPermission")
internal object CastVideoJobs {
    private const val CHANNEL = "z2term_cast_video"
    private const val NOTIFY_BASE = 7900
    /** 失敗の通知を見せておく長さ (1.2.88)。過ぎたら自分で消える。 */
    private const val FAILED_SHOWN_MS = 10_000L
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "z2term-export").apply { isDaemon = true } }

    /** 待っている・変換している仕事 ([key] → 進み具合 0〜100、待ちは -1)。 */
    private val _jobs = MutableStateFlow<Map<String, Int>>(emptyMap())
    val jobs: StateFlow<Map<String, Int>> = _jobs.asStateFlow()

    /** ⚪ の画面で行を見分ける名前 (記録のファイル名と形)。 */
    fun key(castName: String, format: ExportFormat) = "$castName|${format.ext}"

    /** ⚪ の保存先 (ホームの下の実体のフォルダ)。 */
    fun logDir(context: Context, snapshot: AppSettings.Snapshot): File {
        val rel = snapshot.sessionLogDir.trim().trim('/').ifBlank { AppSettings.DEFAULT_SESSION_LOG_DIR }
        return File(File(context.filesDir, "shared_home"), rel)
    }

    /** できるファイルの置き場。記録と同じ名前で拡張子だけ違う (作り直すと上書き。記録から作り直せるものなので)。 */
    fun outputFor(dir: File, castName: String, format: ExportFormat): File =
        File(dir, castName.removeSuffix(".cast") + "." + format.ext)

    /**
     * 記録を書き出しに回す。[load] は順番が来てから裏で呼ぶ (画面から押したときに読み込みで止めない)。
     * 同じ記録・同じ形が待っている・変換中なら何もしない。
     */
    fun start(context: Context, castName: String, out: File, options: ExportOptions, load: () -> Cast.Recording) {
        val app = context.applicationContext
        val key = key(castName, options.format)
        if (_jobs.value.containsKey(key)) return
        _jobs.update { it + (key to -1) }
        val id = NOTIFY_BASE + (key.hashCode() and 0xff)
        worker.execute {
            channel(app)
            fun notify(percent: Int) = runCatching {
                NotificationManagerCompat.from(app).notify(id, NotificationCompat.Builder(app, CHANNEL)
                    .setZ2SmallIcon(app).setContentTitle(app.getString(R.string.log_mp4_working))
                    .setContentText(out.name).setOnlyAlertOnce(true).setOngoing(true)
                    .setProgress(100, percent, false).build())
            }
            try {
                notify(0)
                out.parentFile?.mkdirs()
                val recording = load()
                CastVideo.export(app, recording, out, options) { p ->
                    _jobs.update { it + (key to p) }
                    notify(p)
                }
                // 終わったら進み具合の通知を消すだけ (1.2.88)。できたものは ⚪ の一覧の「開く」から開く。
                // 1.2.87 までは「開く」付きの通知を残していたが、押すまで通知欄に溜まってうるさかった。
                runCatching { NotificationManagerCompat.from(app).cancel(id) }
            } catch (e: Throwable) {
                Log.w("CastVideoJobs", "export failed: $key", e)
                // 失敗も知らせるが、通知欄には残さない (1.2.88): 少し見せたら自分で消える。
                runCatching {
                    NotificationManagerCompat.from(app).notify(id, NotificationCompat.Builder(app, CHANNEL)
                        .setZ2SmallIcon(app).setContentTitle(app.getString(R.string.log_mp4_failed))
                        .setContentText(e.message ?: e.javaClass.simpleName)
                        .setTimeoutAfter(FAILED_SHOWN_MS).build())
                }
            } finally {
                _jobs.update { it - key }
            }
        }
    }

    /** できたファイルを他のアプリ (動画・画像を見るもの) で開く Intent。 */
    fun viewIntent(context: Context, file: File, format: ExportFormat): Intent {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.sharedfiles", file)
        return Intent(Intent.ACTION_VIEW).setDataAndType(uri, format.mime)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    private fun channel(app: Context) {
        val manager = app.getSystemService(NotificationManager::class.java)
        if (manager.getNotificationChannel(CHANNEL) == null) manager.createNotificationChannel(
            NotificationChannel(CHANNEL, app.getString(R.string.log_mp4_channel), NotificationManager.IMPORTANCE_LOW))
    }
}
