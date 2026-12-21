package com.zerotoship.z2term.capture

import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean

/** Which sound goes into a screen recording. */
internal enum class CaptureSound { NONE, INTERNAL, MIC }

/**
 * `z2-rec` の受付。録画は 1 本ずつ。
 *
 * ⭐ 始めるときは必ず [CaptureActivity] (透明な画面) を前に出す。Android の録画の許可は画面からしか
 * 求められず、マイクも「前に出ている間に始めた常駐サービス」にしか渡らないため。
 * ⚠ 待つ処理なので、呼ぶ側は z2api の受付とは別のスレッドで呼ぶ。
 */
internal object CaptureRuntime {
    class Request(val sound: CaptureSound, val limitSeconds: Long) {
        /** 透明な画面が開いた。開かないまま許可を待ち続けないための印。 */
        val opened = CountDownLatch(1)
        val result = CompletableFuture<String>()
    }

    private const val OPEN_SECONDS = 8L
    private const val CONSENT_SECONDS = 120L
    private const val FINISH_SECONDS = 30L
    const val MAX_LIMIT_SECONDS = 24 * 3600L

    private val pending = ConcurrentHashMap<String, Request>()
    private val starting = AtomicBoolean(false)

    /** 録画中のサービス。始まってから、ファイルを閉じ終えるまで。 */
    @Volatile var service: CaptureService? = null
    /** 最後に保存したファイル (端末から見えるパス)。 */
    @Volatile var last: String? = null

    fun get(id: String?): Request? = id?.let { pending[it] }

    /** args: start SOUND SECONDS | stop | status */
    fun command(context: Context, args: List<String>): String = when (args.firstOrNull()) {
        "start" -> {
            require(args.size == 3) { "rec start SOUND SECONDS" }
            start(context, sound(args[1]), limit(args[2]))
        }
        "stop" -> stop()
        "status" -> status()
        else -> throw IllegalArgumentException("rec start|stop|status")
    }

    fun sound(value: String): CaptureSound = when (value) {
        "", "none" -> CaptureSound.NONE
        "internal" -> CaptureSound.INTERNAL
        "mic" -> CaptureSound.MIC
        else -> throw IllegalArgumentException("Audio must be none, internal or mic")
    }

    /** 0 = 上限なし。 */
    fun limit(value: String): Long {
        if (value.isEmpty()) return 0
        return requireNotNull(value.toLongOrNull()?.takeIf { it in 1..MAX_LIMIT_SECONDS }) {
            "Time must be 1 to $MAX_LIMIT_SECONDS seconds"
        }
    }

    private fun start(context: Context, sound: CaptureSound, limitSeconds: Long): String {
        check(service == null) { "Already recording" }
        check(starting.compareAndSet(false, true)) { "Another recording is waiting for permission" }
        val id = UUID.randomUUID().toString()
        val request = Request(sound, limitSeconds)
        try {
            check(!context.getSystemService(KeyguardManager::class.java).isKeyguardLocked) { "Unlock the phone first" }
            pending[id] = request
            context.startActivity(Intent(context, CaptureActivity::class.java)
                .putExtra(CaptureActivity.REQUEST, id).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            // 裏からの起動を Android に止められても例外は出ない。開いた印が来ないことで見分ける。
            check(request.opened.await(OPEN_SECONDS, TimeUnit.SECONDS)) {
                "Android did not let z2term open the permission screen. Bring z2term to the screen, or allow it to display over other apps"
            }
            return try {
                request.result.get(CONSENT_SECONDS, TimeUnit.SECONDS)
            } catch (e: ExecutionException) {
                throw e.cause ?: e
            } catch (_: TimeoutException) {
                throw IllegalStateException("Timed out waiting for permission")
            }
        } finally {
            request.result.completeExceptionally(IllegalStateException("Recording request expired"))
            pending.remove(id)
            starting.set(false)
        }
    }

    private fun stop(): String {
        val running = checkNotNull(service) { "Not recording" }
        return try {
            running.finish().get(FINISH_SECONDS, TimeUnit.SECONDS)
        } catch (e: ExecutionException) {
            throw e.cause ?: e
        }
    }

    private fun status(): String {
        val running = service
        return JSONObject().apply {
            put("state", if (running != null) "recording" else "idle")
            if (running != null) put("seconds", running.seconds())
            // -o で移した後や消した後の、もう無い場所は出さない。
            last?.takeIf { CaptureOutput.exists(it) }?.let { put("last", it) }
        }.toString().replace("\\/", "/") // org.json は / を \/ と書く。そのまま貼れるパスにする。
    }
}
