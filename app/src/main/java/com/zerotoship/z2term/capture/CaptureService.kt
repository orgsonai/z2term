package com.zerotoship.z2term.capture

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.provider.MediaStore
import android.util.Log
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.content.IntentCompat
import com.zerotoship.z2term.R
import com.zerotoship.z2term.icon.setZ2SmallIcon
import com.zerotoship.z2term.settings.LocaleHelper
import java.util.concurrent.CompletableFuture
import java.util.concurrent.atomic.AtomicBoolean

/** 録画の間だけ動く常駐サービス。通知の「停止」・`z2-rec stop`・時間切れ・Android 側の停止のどれでも保存して終わる。 */
class CaptureService : Service() {
    private val main = Handler(Looper.getMainLooper())
    private val finishing = AtomicBoolean(false)
    private val saved = CompletableFuture<String>()
    private val timeUp = Runnable { finish() }
    private var startedAt = 0L
    private var projection: MediaProjection? = null
    private var output: CaptureOutput? = null
    private var file: ParcelFileDescriptor? = null
    private var engine: CaptureEngine? = null
    private val projectionEnded = object : MediaProjection.Callback() {
        // 画面のロックや、ステータスバーからの停止。そこまでの録画は残す。
        override fun onStop() { finish() }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun attachBaseContext(newBase: android.content.Context) =
        super.attachBaseContext(LocaleHelper.applyLocale(newBase))

    internal fun seconds(): Long = (SystemClock.elapsedRealtime() - startedAt) / 1000

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == STOP) {
            if (engine != null) finish() else stopSelf()
            return START_NOT_STICKY
        }
        val request = CaptureRuntime.get(intent?.getStringExtra(CaptureActivity.REQUEST))
        try {
            // ⚠ startForegroundService で起こされた以上、断るときも先に前面化しないと Android に落とされる。
            foreground(request?.sound ?: CaptureSound.NONE)
            check(engine == null) { "Already recording" }
            checkNotNull(request) { "Recording request expired" }
            begin(request, checkNotNull(intent))
            if (!request.result.complete("")) {
                // 待っていた端末がもう居ない。知らないうちに録り続けない。
                CaptureRuntime.service = null
                error("Recording request expired")
            }
        } catch (e: Exception) {
            Log.w(TAG, "could not start", e)
            request?.result?.completeExceptionally(IllegalStateException(e.message ?: "Could not start recording"))
            abandon()
        }
        return START_NOT_STICKY
    }

    private fun begin(request: CaptureRuntime.Request, intent: Intent) {
        val data = checkNotNull(IntentCompat.getParcelableExtra(intent, RESULT_DATA, Intent::class.java))
        val granted = checkNotNull(getSystemService(MediaProjectionManager::class.java)
            .getMediaProjection(intent.getIntExtra(RESULT_CODE, 0), data)) { "Screen recording was not allowed" }
        projection = granted
        granted.registerCallback(projectionEnded, main)
        val target = CaptureOutput(this, MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
            Environment.DIRECTORY_MOVIES + "/z2term", "mp4", "video/mp4").also { output = it }
        val descriptor = target.open().also { file = it }
        CaptureEngine(this, granted, descriptor.fileDescriptor, request.sound) { finish() }.also { engine = it; it.start() }
        startedAt = SystemClock.elapsedRealtime()
        CaptureRuntime.service = this
        if (request.limitSeconds > 0) main.postDelayed(timeUp, request.limitSeconds * 1000)
    }

    /** 止めて保存する。何度呼んでも 1 回だけ。保存できたパスを返す。 */
    internal fun finish(): CompletableFuture<String> {
        val running = engine ?: return saved
        if (!finishing.compareAndSet(false, true)) return saved
        main.removeCallbacks(timeUp)
        Thread({
            val result = runCatching {
                val ok = running.stop()
                runCatching { file?.close() }
                check(ok) { "Nothing was recorded" }
                checkNotNull(output).publish()
            }.onFailure { Log.w(TAG, "could not save", it); output?.discard() }
            result.getOrNull()?.let { CaptureRuntime.last = it }
            CaptureRuntime.service = null
            // 端末へ先に返す。通知の「停止」や時間切れではパスを受け取る人がいないので、画面にも出す。
            result.fold({ saved.complete(it) }, { saved.completeExceptionally(it) })
            main.post {
                Toast.makeText(this, result.fold({ getString(R.string.capture_saved, it) },
                    { getString(R.string.capture_failed) }), Toast.LENGTH_LONG).show()
                close()
            }
        }, "z2-rec-finish").start()
        return saved
    }

    /** 始められなかったとき。空のファイルを残さない。 */
    private fun abandon() {
        // すでに録画中のところへ来た 2 本目なら、録画中のほうには触らない。
        if (CaptureRuntime.service === this) return
        main.removeCallbacks(timeUp)
        engine?.release(); engine = null
        runCatching { file?.close() }
        output?.discard(); output = null
        close()
    }

    private fun close() {
        projection?.let { runCatching { it.unregisterCallback(projectionEnded) }; runCatching { it.stop() } }
        projection = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        main.removeCallbacks(timeUp)
        if (CaptureRuntime.service === this) finish()
        super.onDestroy()
    }

    private fun foreground(sound: CaptureSound) {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.capture_channel), NotificationManager.IMPORTANCE_DEFAULT).apply {
                setShowBadge(false); setSound(null, null); enableVibration(false)
            })
        val stop = PendingIntent.getService(this, NOTIFICATION, Intent(this, CaptureService::class.java).setAction(STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val notification: Notification = NotificationCompat.Builder(this, CHANNEL).setZ2SmallIcon(this)
            .setContentTitle(getString(R.string.capture_screen_running))
            .setUsesChronometer(true).setWhen(System.currentTimeMillis()).setShowWhen(true)
            .setOngoing(true).setOnlyAlertOnce(true).setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(0, getString(R.string.capture_stop), stop).build()
        var type = ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
        if (sound != CaptureSound.NONE && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        }
        startForeground(NOTIFICATION, notification, type)
    }

    companion object {
        private const val TAG = "CaptureService"
        private const val CHANNEL = "z2term_capture"
        private const val NOTIFICATION = 7831
        const val START = "com.zerotoship.z2term.CAPTURE_START"
        const val STOP = "com.zerotoship.z2term.CAPTURE_STOP"
        const val RESULT_CODE = "result_code"
        const val RESULT_DATA = "result_data"
    }
}
