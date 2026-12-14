package com.zerotoship.z2term.core

import android.content.Context
import android.util.Log
import com.zerotoship.z2term.BuildConfig
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 端末の出力の処理で出た例外を `~/.z2term/terminal-errors.log` に残す (1.2.43)。
 *
 * logcat はエンジンの exec が出す SELinux の監査行で数分で流れ、後から原因を追えなかった。
 * 端末に出た文字・タブの名前は書かない (例外の種類・メッセージ・呼び出し元だけ)。
 */
internal object TerminalErrorLog {
    private const val TAG = "TerminalErrorLog"
    private const val LOG_REL = ".z2term/terminal-errors.log"

    /** これを超えたら空にしてから書く。 */
    private const val MAX_BYTES = 256 * 1024L

    /** 同じ所の例外は、この間に 1 回だけ書く (出力の塊ごとに出続けるとファイルが埋まるため)。 */
    private const val SAME_PLACE_INTERVAL_MS = 60_000L

    private val lastWritten = HashMap<String, Long>()

    @Synchronized
    fun record(context: Context, error: Throwable) {
        val now = System.currentTimeMillis()
        val place = "${error.javaClass.name}@${error.stackTrace.firstOrNull { it.className.startsWith("com.zerotoship") }}"
        val last = lastWritten[place]
        if (last != null && now - last in 0 until SAME_PLACE_INTERVAL_MS) return
        lastWritten[place] = now
        Log.w(TAG, "terminal output error", error)
        runCatching {
            val file = File(File(context.filesDir, "shared_home"), LOG_REL)
            file.parentFile?.mkdirs()
            if (file.length() > MAX_BYTES) file.writeText("")
            val time = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US).format(Date(now))
            file.appendText("[$time] z2term ${BuildConfig.VERSION_NAME}\n${error.stackTraceToString()}\n")
        }.onFailure { Log.w(TAG, "write failed: ${it.message}") }
    }
}
