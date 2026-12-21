package com.zerotoship.z2term.capture

import android.annotation.SuppressLint
import android.content.Context
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.util.DisplayMetrics
import android.util.Log
import android.view.Display
import android.view.Surface
import java.io.FileDescriptor
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 画面 (と音) を mp4 に書く。
 *
 * ⚠ 標準の MediaRecorder を使わないのは、スマホの内部の音を渡せないため (入力はマイクだけ)。
 * 映像・音のそれぞれに符号化のスレッドが 1 本ずつあり、[Mp4] で 1 つのファイルにまとめる。
 * 時刻はどちらも System.nanoTime と同じ時計で揃える (映像の時刻は Android がこの時計で付ける)。
 */
internal class CaptureEngine(
    private val context: Context,
    private val projection: MediaProjection,
    fd: FileDescriptor,
    private val sound: CaptureSound,
    /** 途中で続けられなくなった (容量不足など)。1 回だけ呼ぶ。 */
    private val onFailure: (Throwable) -> Unit,
) {
    private val hasAudio = sound != CaptureSound.NONE
    private val mp4 = Mp4(fd, if (hasAudio) 2 else 1)
    private val failed = AtomicBoolean(false)
    @Volatile private var stopping = false
    @Volatile private var stoppedAt = 0L
    private var startedUs = 0L
    private var video: MediaCodec? = null
    private var surface: Surface? = null
    private var display: VirtualDisplay? = null
    private var audio: MediaCodec? = null
    private var record: AudioRecord? = null
    private val threads = ArrayList<Thread>()

    /** 途中で失敗したら [release] を呼ぶこと。 */
    fun start() {
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION") // 端末の画面全体の大きさ。Android 10 でも同じ呼び方で取れるもの。
        context.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY).getRealMetrics(metrics)
        if (hasAudio) openAudio()
        val (width, height) = openVideo(metrics.widthPixels, metrics.heightPixels)
        val codec = checkNotNull(video)
        startedUs = nowUs()
        audio?.start()
        record?.startRecording()
        check(record?.recordingState != AudioRecord.RECORDSTATE_STOPPED) { "The microphone is in use" }
        display = projection.createVirtualDisplay("z2-rec", width, height, metrics.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, surface, null, null)
        run("z2-rec-video") { drainVideo(codec) }
        if (hasAudio) run("z2-rec-audio") { pumpAudio(checkNotNull(audio), checkNotNull(record)) }
    }

    /** 使える一番大きなサイズで符号化を始める。申告では使えるはずでも断る端末があるので、実際に始めて確かめる。 */
    private fun openVideo(screenWidth: Int, screenHeight: Int): Pair<Int, Int> {
        val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC).also { video = it }
        val limits = codec.codecInfo.getCapabilitiesForType(MediaFormat.MIMETYPE_VIDEO_AVC).videoCapabilities
        for ((width, height) in videoSizes(screenWidth, screenHeight) { w, h -> limits?.isSizeSupported(w, h) != false }) {
            try {
                codec.configure(MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
                    setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                    setInteger(MediaFormat.KEY_BIT_RATE, (width * height * 3).coerceIn(2_000_000, 12_000_000))
                    setInteger(MediaFormat.KEY_FRAME_RATE, FPS)
                    setFloat(MediaFormat.KEY_MAX_FPS_TO_ENCODER, FPS.toFloat())
                    setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2)
                    // 動かない画面では新しい絵が来ない。間を空けすぎると再生側が止まって見える。
                    setLong(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER, 500_000L)
                }, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                surface = codec.createInputSurface()
                codec.start()
                return width to height
            } catch (e: Exception) {
                Log.w(TAG, "the encoder refused ${width}x$height", e)
                surface?.release(); surface = null
                codec.reset()
            }
        }
        error("This device cannot encode the screen")
    }

    /** 止めてファイルを閉じる。1 枚も書けていなければ false。main からは呼ばない (符号化の終わりを待つ)。 */
    fun stop(): Boolean {
        stoppedAt = nowUs()
        stopping = true
        runCatching { video?.signalEndOfInputStream() }
        threads.forEach { it.join(JOIN_MS) }
        val ok = mp4.close()
        release()
        return ok
    }

    fun release() {
        stopping = true
        mp4.abort()
        runCatching { display?.release() }; display = null
        runCatching { record?.release() }; record = null
        runCatching { audio?.release() }; audio = null
        runCatching { video?.release() }; video = null
        runCatching { surface?.release() }; surface = null
    }

    private fun run(name: String, body: () -> Unit) {
        threads += Thread({
            try { body() } catch (e: Throwable) {
                Log.w(TAG, "$name stopped", e)
                mp4.abort()
                if (!stopping && failed.compareAndSet(false, true)) onFailure(e)
            }
        }, name).apply { isDaemon = true; start() }
    }

    private fun drainVideo(codec: MediaCodec) {
        val info = MediaCodec.BufferInfo()
        var track = -1
        while (true) {
            val index = codec.dequeueOutputBuffer(info, WAIT_US)
            if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) track = mp4.addTrack(codec.outputFormat)
            if (index < 0) {
                // 終わりの印を返さない符号化器でも閉じられるように。
                if (stopping && nowUs() - stoppedAt > EOS_GIVE_UP_US) break
                continue
            }
            if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0 && info.size > 0) {
                mp4.write(track, checkNotNull(codec.getOutputBuffer(index)), info, info.presentationTimeUs - startedUs)
            }
            codec.releaseOutputBuffer(index, false)
            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
        }
        // 最後の絵を、止めた時刻まで見せる (画面が動いていないと最後の絵は何秒も前のもの)。
        if (track >= 0) mp4.end(track, stoppedAt - startedUs)
    }

    @SuppressLint("MissingPermission") // CaptureActivity が許可を確かめてから始める。
    private fun openAudio() {
        val channels = if (sound == CaptureSound.INTERNAL) 2 else 1
        val mask = if (channels == 2) AudioFormat.CHANNEL_IN_STEREO else AudioFormat.CHANNEL_IN_MONO
        val format = AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setSampleRate(RATE).setChannelMask(mask).build()
        val minimum = AudioRecord.getMinBufferSize(RATE, mask, AudioFormat.ENCODING_PCM_16BIT)
        val builder = AudioRecord.Builder().setAudioFormat(format)
            .setBufferSizeInBytes(maxOf(minimum, RATE * channels * 2)) // 1 秒ぶん
        if (sound == CaptureSound.INTERNAL) builder.setAudioPlaybackCaptureConfig(
            AudioPlaybackCaptureConfiguration.Builder(projection)
                .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                .addMatchingUsage(AudioAttributes.USAGE_GAME)
                .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN).build())
        else builder.setAudioSource(MediaRecorder.AudioSource.MIC)
        record = builder.build().also { check(it.state == AudioRecord.STATE_INITIALIZED) { "Could not open the audio input" } }
        audio = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC).apply {
            configure(MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, RATE, channels).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_BIT_RATE, 96_000 * channels)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, FRAMES * channels * 2)
            }, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        }
    }

    private fun pumpAudio(codec: MediaCodec, record: AudioRecord) {
        val bytesPerFrame = record.channelCount * 2
        val pcm = ByteArray(FRAMES * bytesPerFrame)
        val info = MediaCodec.BufferInfo()
        val clock = AudioClock(RATE, startedUs)
        var track = -1
        fun drain(waitUs: Long): Boolean {
            while (true) {
                val index = codec.dequeueOutputBuffer(info, waitUs)
                if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) { track = mp4.addTrack(codec.outputFormat); continue }
                if (index < 0) return false
                if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0 && info.size > 0) {
                    mp4.write(track, checkNotNull(codec.getOutputBuffer(index)), info, info.presentationTimeUs - startedUs)
                }
                codec.releaseOutputBuffer(index, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return true
            }
        }
        fun feed(size: Int, ptsUs: Long, flags: Int) {
            val until = nowUs() + EOS_GIVE_UP_US
            while (true) {
                val index = codec.dequeueInputBuffer(WAIT_US)
                if (index >= 0) {
                    checkNotNull(codec.getInputBuffer(index)).apply { clear(); put(pcm, 0, size) }
                    codec.queueInputBuffer(index, 0, size, ptsUs, flags)
                    return
                }
                drain(0)
                check(nowUs() < until) { "The audio encoder stopped responding" }
            }
        }
        while (!stopping) {
            val size = record.read(pcm, 0, pcm.size)
            if (size < 0) error("Could not read audio ($size)")
            if (size == 0) { Thread.sleep(5); continue }
            feed(size, clock.next(size / bytesPerFrame, nowUs()), 0)
            drain(0)
        }
        runCatching { record.stop() }
        feed(0, clock.next(0, nowUs()), MediaCodec.BUFFER_FLAG_END_OF_STREAM)
        val until = nowUs() + EOS_GIVE_UP_US
        while (!drain(WAIT_US) && nowUs() < until) { /* 残りを書き出す */ }
    }

    private fun nowUs() = System.nanoTime() / 1000

    /** 全部のトラックが揃うまで書き始められない MediaMuxer を、2 本のスレッドから使う。 */
    private class Mp4(fd: FileDescriptor, private val expected: Int) {
        private val muxer = MediaMuxer(fd, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        private val lock = Object()
        private val lastUs = HashMap<Int, Long>()
        private var tracks = 0
        private var started = false
        private var aborted = false
        private var closed = false

        fun addTrack(format: MediaFormat): Int = synchronized(lock) {
            check(!aborted) { "Recording was aborted" }
            val track = muxer.addTrack(format)
            if (++tracks == expected) { muxer.start(); started = true; lock.notifyAll() }
            while (!started && !aborted) lock.wait()
            check(started) { "Recording was aborted" }
            track
        }

        fun write(track: Int, data: ByteBuffer, info: MediaCodec.BufferInfo, ptsUs: Long) = synchronized(lock) {
            if (closed || !started) return@synchronized
            val at = maxOf(ptsUs, 0L, (lastUs[track] ?: -1L) + 1)
            lastUs[track] = at
            muxer.writeSampleData(track, data, MediaCodec.BufferInfo().apply { set(info.offset, info.size, at, info.flags) })
        }

        /** 空の終わりの印を書くと、最後のサンプルがその時刻まで続く。 */
        fun end(track: Int, ptsUs: Long) = synchronized(lock) {
            val last = lastUs[track] ?: return@synchronized
            if (closed || ptsUs <= last) return@synchronized
            muxer.writeSampleData(track, ByteBuffer.allocate(0),
                MediaCodec.BufferInfo().apply { set(0, 0, ptsUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM) })
        }

        /** もう片方のスレッドを待たせたままにしない。書き始めた後のファイルは [close] で閉じられる。 */
        fun abort() = synchronized(lock) { aborted = true; lock.notifyAll() }

        fun close(): Boolean = synchronized(lock) {
            if (closed) return@synchronized false
            closed = true
            val ok = started && lastUs.isNotEmpty() && runCatching { muxer.stop() }
                .onFailure { Log.w(TAG, "could not close the file", it) }.isSuccess
            runCatching { muxer.release() }
            ok
        }
    }

    companion object {
        private const val TAG = "CaptureEngine"
        private const val FPS = 30
        private const val RATE = 48_000
        private const val FRAMES = 1024
        private const val WAIT_US = 50_000L
        private const val EOS_GIVE_UP_US = 3_000_000L
        private const val JOIN_MS = 6_000L

        /**
         * 試す大きさ (大きい順)。縦横比は保ち、偶数か 16 の倍数に丸める。
         *
         * ⚠ 対応サイズを横長でだけ申告する端末がある (実機: 2560x1440 まで。縦長の 1080x2400 は「対応外」
         * と返り、1.2.131 では半分の 540x1200 になった)。縦横を入れ替えて収まるなら候補に入れる。
         */
        fun videoSizes(width: Int, height: Int, supported: (Int, Int) -> Boolean): List<Pair<Int, Int>> {
            fun round(value: Int, percent: Int, step: Int) = (value * percent / 100 / step * step).coerceAtLeast(step)
            return intArrayOf(100, 75, 66, 60, 50, 33).flatMap { percent ->
                listOf(2, 16).map { step -> round(width, percent, step) to round(height, percent, step) }
            }.distinct().filter { (w, h) -> supported(w, h) || supported(h, w) }
        }
    }
}

/**
 * 音の時刻。読んだサンプルの数で進める (読めた時刻で付けると、まとめて読めたときに音が詰まる)。
 * 読み遅れてサンプルが捨てられたときだけ、実際の時刻へ進めて映像とのずれを残さない。
 */
internal class AudioClock(private val rate: Int, startUs: Long) {
    private var baseUs = startUs
    private var frames = 0L

    /** これから渡す [count] フレームの先頭の時刻。 */
    fun next(count: Int, nowUs: Long): Long {
        var at = baseUs + frames * 1_000_000L / rate
        val behind = nowUs - count * 1_000_000L / rate - at
        if (behind > LOST_US) { baseUs += behind; at += behind }
        frames += count
        return at
    }

    companion object {
        /** 入力の溜め (1 秒ぶん) より長く遅れたら、捨てられたサンプルがある。 */
        const val LOST_US = 1_500_000L
    }
}
