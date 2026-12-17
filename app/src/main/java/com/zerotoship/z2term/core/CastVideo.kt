package com.zerotoship.z2term.core

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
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
import com.zerotoship.z2term.icon.setZ2SmallIcon
import com.zerotoship.z2term.emulator.resolveTheme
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
import java.io.File
import java.util.concurrent.Executors
import kotlin.math.ceil

/**
 * 再生用の記録 (.cast) を MP4 にする (1.2.77・利用者の要望)。外のライブラリは使わず、Android の
 * 動画の変換器 (MediaCodec の H.264) と MediaMuxer だけで作る (ライセンスの追加なし)。
 *
 * - **見た目はタブと同じ** (利用者の決定): タブの描画と同じ [drawBuffer] で、今の書体 ([TerminalFontOptions]) と
 *   色の組み合わせ (テーマ) で 1 コマずつ画像に描く。記録は見えない [TerminalEmulator] に流す。
 * - **大きさは横 1280 に収める** (利用者の決定): 記録の桁数 (途中の大きさの変化も含めた最大) から文字の大きさを決める。
 *   縦は行数で決まる。変換器が受けない大きさなら同じ比で小さくする。
 * - **時間は再生と同じ** (利用者の決定): 待ちは速さで割り、maxWait 秒より長くは待たない
 *   ([CastFrames.timeline])。画面が変わったコマだけを、その時刻を付けて渡す (最大 1 秒 [FPS] コマ)。最後の画面は [HOLD_END_SECONDS] 秒見せる。
 * - 画像 (ARGB) を YUV420 に直して `getInputImage` へ書く (どの機種の変換器でも受ける形)。時刻を自分で付けられるのは
 *   この渡し方だけ (Surface に描くと、変換にかかった時間がそのまま動画の時刻になる)。
 */
internal object CastVideo {
    const val TARGET_WIDTH = 1280
    const val FPS = 30
    const val HOLD_END_SECONDS = 1.0
    private const val PAD_PX = 8
    private const val MIME = MediaFormat.MIMETYPE_VIDEO_AVC

    /**
     * [recording] を [out] へ MP4 で書く。[onProgress] は 0〜100。[cancelled] が true になったら止めて false。
     * 書けたら true。途中で失敗したら例外 (書きかけのファイルは消す)。
     */
    fun encode(context: Context, recording: Cast.Recording, out: File, speed: Double, maxWait: Double,
        onProgress: (Int) -> Unit, cancelled: () -> Boolean): Boolean {
        val snapshot = runBlocking { AppSettings(context).flow.first() }
        CustomThemeStore.ensureLoaded(context)
        val theme = resolveTheme(snapshot.themeName, CustomThemeStore.theme.value)
        val typeface = TerminalFontOptions.loadTypeface(context, TerminalFontOptions.byId(snapshot.fontId)) ?: Typeface.MONOSPACE

        val (maxCols, maxRows) = CastFrames.largestSize(recording)
        val probe = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.typeface = typeface; textSize = 100f }
        val cellW100 = probe.measureText("M").coerceAtLeast(1f)
        var textSize = (TARGET_WIDTH - 2 * PAD_PX) * 100f / (maxCols * cellW100)
        var chosen: Triple<Int, Int, String>? = null
        while (chosen == null) {
            val (w, h) = frameSize(typeface, textSize, maxCols, maxRows)
            val name = encoderFor(w, h)
            if (name != null) chosen = Triple(w, h, name)
            else {
                textSize *= 0.9f
                if (textSize < 4f) throw IllegalStateException("No video encoder accepts this screen size")
            }
        }
        val (width, height, codecName) = checkNotNull(chosen)
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.typeface = typeface; this.textSize = textSize; isSubpixelText = true }
        val metrics = textPaint.fontMetrics
        val lineHeight = (metrics.descent - metrics.ascent + metrics.leading).coerceAtLeast(1f)
        val cellW = textPaint.measureText("M").coerceAtLeast(1f)
        val baseline = -metrics.ascent
        val bgPaint = Paint().apply { isAntiAlias = false }
        val handlePaint = Paint(Paint.ANTI_ALIAS_FLAG)
        val underlinePaint = Paint().apply { strokeWidth = (textSize / 14f).coerceAtLeast(1f) }

        val emu = TerminalEmulator(output = {}, initialRows = recording.rows, initialColumns = recording.cols)
        emu.colors.applyTheme(theme)
        emu.ambiguousAsWide = snapshot.ambiguousAsWide

        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(bitmap)
        val pixels = IntArray(width * height)
        fun render() {
            bgPaint.color = emu.colors.defaultBackground
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bgPaint)
            canvas.save()
            canvas.translate(PAD_PX.toFloat(), PAD_PX.toFloat())
            drawBuffer(canvas, emu, textPaint, bgPaint, handlePaint, underlinePaint, cellW, lineHeight, baseline,
                emu.buffer.rows, emu.buffer.columns, scrollOffset = 0, selection = null)
            canvas.restore()
            bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
        }

        val format = MediaFormat.createVideoFormat(MIME, width, height).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
            setInteger(MediaFormat.KEY_BIT_RATE, (width * height * 3).coerceIn(1_000_000, 12_000_000))
            setInteger(MediaFormat.KEY_FRAME_RATE, FPS)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        }
        val codec = MediaCodec.createByCodecName(codecName)
        var muxer: MediaMuxer? = null
        var track = -1
        var muxing = false
        val info = MediaCodec.BufferInfo()
        var ok = false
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
            fun submit(seconds: Double, end: Boolean = false) {
                var pts = (seconds * 1_000_000).toLong()
                if (pts <= lastPts) pts = lastPts + 1
                lastPts = pts
                var index: Int
                do {
                    index = codec.dequeueInputBuffer(10_000L)
                    if (index < 0) drain(false)
                } while (index < 0)
                if (end) {
                    codec.queueInputBuffer(index, 0, 0, pts, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                    return
                }
                val image = codec.getInputImage(index) ?: throw IllegalStateException("Encoder gave no input image")
                writeYuv(image, pixels, width, height)
                codec.queueInputBuffer(index, 0, width * height * 3 / 2, pts, 0)
                drain(false)
            }

            val times = CastFrames.timeline(recording, speed, maxWait)
            val events = recording.events
            var slot = 0L
            var dirty = true   // 最初の空の画面も 1 コマ
            var shown = -1
            for (i in events.indices) {
                if (cancelled()) return false
                val eventSlot = (times[i] * FPS).toLong()
                if (dirty && eventSlot > slot) { render(); submit(slot.toDouble() / FPS); dirty = false }
                slot = maxOf(slot, eventSlot)
                val e = events[i]
                when (e.type) {
                    "o" -> { val b = e.data.toByteArray(Charsets.UTF_8); emu.processBytes(b, b.size); dirty = true }
                    "r" -> Cast.size(e.data)?.let { (c, r) -> emu.resize(r, c); dirty = true }
                }
                val percent = (i + 1) * 100 / events.size
                if (percent != shown) { shown = percent; onProgress(percent) }
            }
            render()
            submit(slot.toDouble() / FPS)
            submit(slot.toDouble() / FPS + HOLD_END_SECONDS)   // 最後の画面を見せておく
            submit(slot.toDouble() / FPS + HOLD_END_SECONDS + 1.0 / FPS, end = true)
            drain(true)
            ok = true
            return true
        } finally {
            runCatching { codec.stop() }; runCatching { codec.release() }
            runCatching { if (muxing) muxer?.stop() }; runCatching { muxer?.release() }
            bitmap.recycle()
            if (!ok) out.delete()
        }
    }

    /** 文字の大きさから動画の大きさ (変換器が好む 16 の倍数)。 */
    private fun frameSize(typeface: Typeface, textSize: Float, cols: Int, rows: Int): Pair<Int, Int> {
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.typeface = typeface; this.textSize = textSize }
        val m = p.fontMetrics
        val lineHeight = (m.descent - m.ascent + m.leading).coerceAtLeast(1f)
        val w = ceil(cols * p.measureText("M") + 2 * PAD_PX).toInt()
        val h = ceil(rows * lineHeight + 2 * PAD_PX).toInt()
        fun up16(v: Int) = ((v + 15) / 16) * 16
        return up16(w.coerceAtLeast(64)) to up16(h.coerceAtLeast(64))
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
 * MP4 にする仕事の受付 (1.2.77)。1 本ずつ順に変換し、進み具合を通知と [jobs] (⚪ の画面) に出す。
 * できたら「開く」付きの通知を出す。置き場は ⚪ の保存先 (ログと同じフォルダ)。
 */
internal object CastVideoJobs {
    private const val CHANNEL = "z2term_cast_video"
    private const val NOTIFY_BASE = 7900
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "z2term-mp4").apply { isDaemon = true } }

    /** 変換を待っている・している記録 (ファイル名 → 進み具合 0〜100、待ちは -1)。 */
    private val _jobs = MutableStateFlow<Map<String, Int>>(emptyMap())
    val jobs: StateFlow<Map<String, Int>> = _jobs.asStateFlow()

    /** ⚪ の保存先 (ホームの下の実体のフォルダ)。 */
    fun logDir(context: Context, snapshot: AppSettings.Snapshot): File {
        val rel = snapshot.sessionLogDir.trim().trim('/').ifBlank { AppSettings.DEFAULT_SESSION_LOG_DIR }
        return File(File(context.filesDir, "shared_home"), rel)
    }

    /** できる MP4 の置き場。記録と同じ名前の .mp4 (作り直すと上書き。記録から作り直せるものなので)。 */
    fun outputFor(dir: File, castName: String): File = File(dir, castName.removeSuffix(".cast") + ".mp4")

    /**
     * 記録を変換に回す。[key] は ⚪ の画面で行を見分ける名前 (記録のファイル名)。[load] は変換の順番が来てから
     * 裏で呼ぶ (画面から押したときに読み込みで止めない)。同じ [key] が待っている・変換中なら何もしない。
     */
    fun start(context: Context, key: String, out: File, speed: Double = 1.0, maxWait: Double = 2.0, load: () -> Cast.Recording) {
        val app = context.applicationContext
        if (_jobs.value.containsKey(key)) return
        _jobs.update { it + (key to -1) }
        val id = NOTIFY_BASE + (key.hashCode() and 0xff)
        worker.execute {
            channel(app)
            fun notify(text: String, percent: Int?) = runCatching {
                NotificationManagerCompat.from(app).notify(id, NotificationCompat.Builder(app, CHANNEL)
                    .setZ2SmallIcon(app).setContentTitle(app.getString(R.string.log_mp4_working))
                    .setContentText(text).setOnlyAlertOnce(true).setOngoing(true)
                    .apply { if (percent != null) setProgress(100, percent, false) }.build())
            }
            try {
                notify(out.name, 0)
                out.parentFile?.mkdirs()
                val recording = load()
                CastVideo.encode(app, recording, out, speed, maxWait, onProgress = { p ->
                    _jobs.update { it + (key to p) }
                    notify(out.name, p)
                }, cancelled = { false })
                done(app, id, out)
            } catch (e: Throwable) {
                Log.w("CastVideoJobs", "mp4 failed: $key", e)
                runCatching {
                    NotificationManagerCompat.from(app).notify(id, NotificationCompat.Builder(app, CHANNEL)
                        .setZ2SmallIcon(app).setContentTitle(app.getString(R.string.log_mp4_failed))
                        .setContentText(e.message ?: e.javaClass.simpleName).build())
                }
            } finally {
                _jobs.update { it - key }
            }
        }
    }

    private fun done(app: Context, id: Int, out: File) = runCatching {
        NotificationManagerCompat.from(app).notify(id, NotificationCompat.Builder(app, CHANNEL)
            .setZ2SmallIcon(app).setContentTitle(app.getString(R.string.log_mp4_done))
            .setContentText(out.name).setAutoCancel(true)
            .setContentIntent(PendingIntent.getActivity(app, id, viewIntent(app, out),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)).build())
    }

    /** MP4 を他のアプリ (動画の再生) で開く Intent。 */
    fun viewIntent(context: Context, file: File): Intent {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.sharedfiles", file)
        return Intent(Intent.ACTION_VIEW).setDataAndType(uri, "video/mp4")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    private fun channel(app: Context) {
        val manager = app.getSystemService(NotificationManager::class.java)
        if (manager.getNotificationChannel(CHANNEL) == null) manager.createNotificationChannel(
            NotificationChannel(CHANNEL, app.getString(R.string.log_mp4_channel), NotificationManager.IMPORTANCE_LOW))
    }
}
