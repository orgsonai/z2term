package com.zerotoship.z2term.gui

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import com.zerotoship.z2term.MainActivity
import com.zerotoship.z2term.R
import com.zerotoship.z2term.gui.direct.X11Damage
import com.zerotoship.z2term.gui.direct.X11Input
import com.zerotoship.z2term.gui.direct.XwdFrame
import com.zerotoship.z2term.gui.rfb.RfbClient
import com.zerotoship.z2term.icon.setZ2SmallIcon
import com.zerotoship.z2term.settings.AppSettings
import java.io.File
import java.io.RandomAccessFile
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

/**
 * `z2api gui-check` (1.2.119): OS のパッケージを更新した後に、GUI タブと同じ部品で X サーバーにつながるかを試す。
 *
 * 2026-12-21 に Arch の X サーバーが 26 へ上がってバイト順の違うクライアントを断るようになり、アプリの版によらず
 * GUI タブがつながらなくなった (1.2.117 で直した)。OS の更新はアプリと関係なく入るので、`z2gui-hook` が
 * 更新のたびに GUI まわりの版を見て、変わっていれば `z2gui selftest --notify` を裏で走らせる。selftest は
 * 一時的な X サーバー (:90〜:99) を起こしてここを呼ぶ。
 *
 * 似たあいさつをシェルで送るだけでは、アプリ側のほかの部分 (拡張機能・画面ファイルの形) の失敗を見逃すので、
 * 直接表示は [X11Input]・[XwdFrame]・[X11Damage]、VNC は [RfbClient] をそのまま使う。
 *
 * - `gui-check backend` … いまの表示方式 (`direct` / `vnc`)
 * - `gui-check direct <N> <port> <frame> [--notify]` / `gui-check vnc <N> <port> <frame> [--notify]`
 * - `gui-check fail <backend> <理由...>` … X サーバー自体が起きなかったとき (selftest が呼ぶ) に通知だけ出す
 *
 * つながれば前の通知を消す。z2api の命令は 1 本のスレッドで順に動くので、試しは専用のスレッドで
 * [TIMEOUT_SECONDS] 秒までに打ち切る (固まった X サーバーで z2api 全体を止めない)。
 */
internal object GuiSelfTest {
    private const val CHANNEL_ID = "z2term_gui_check"
    private const val NOTIFICATION_ID = 1004
    private const val TIMEOUT_SECONDS = 10L
    private val FRAME = Regex("""\.z2term/gui-frames/selftest-9\d""")
    private val runner = Executors.newCachedThreadPool { task ->
        Thread(task, "gui-selftest").apply { isDaemon = true }
    }

    fun command(context: Context, args: List<String>): String {
        when (val kind = args.getOrNull(0).orEmpty()) {
            "backend" -> {
                val direct = runBlocking { AppSettings(context).flow.first() }.guiDirect
                return if (direct) "direct" else "vnc"
            }
            "fail" -> {
                val backend = args.getOrNull(1).orEmpty()
                require(backend == "direct" || backend == "vnc") { "usage: gui-check fail direct|vnc <reason>" }
                notify(context, backend, args.drop(2).joinToString(" ").ifBlank { "?" })
                return "notified"
            }
            "direct", "vnc" -> {
                val display = args.getOrNull(1)?.toIntOrNull()
                val port = args.getOrNull(2)?.toIntOrNull()
                val frame = args.getOrNull(3).orEmpty()
                require(display != null && display in 90..99 && port == 5900 + display && FRAME.matches(frame)) {
                    "usage: gui-check direct|vnc <90-99> <5990-5999> .z2term/gui-frames/selftest-<N> [--notify]"
                }
                val notifyOnFailure = "--notify" in args
                val task = runner.submit<String> {
                    if (kind == "direct") checkDirect(context, display, frame) else checkVnc(port)
                }
                val result = try {
                    Result.success(task.get(TIMEOUT_SECONDS, TimeUnit.SECONDS))
                } catch (e: TimeoutException) {
                    task.cancel(true)
                    Result.failure(IllegalStateException("no answer within $TIMEOUT_SECONDS s"))
                } catch (e: ExecutionException) {
                    Result.failure(e.cause ?: e)
                }
                result.onSuccess { cancel(context, kind) }
                return result.getOrElse { error ->
                    val reason = error.message ?: error.javaClass.simpleName
                    if (notifyOnFailure) notify(context, kind, reason)
                    throw IllegalStateException(reason)
                }
            }
            else -> throw IllegalArgumentException("usage: gui-check backend | direct|vnc ... | fail ...")
        }
    }

    /** GUI タブ ([com.zerotoship.z2term.gui.direct.DirectDesktopClient.connect]) と同じ順につなぐ。 */
    private fun checkDirect(context: Context, display: Int, frame: String): String {
        val input = X11Input.open(display)
        try {
            val file = File(context.filesDir, "shared_home/$frame/Xvfb_screen0")
            // Xvfb は画面ファイルをソケットより少し後に作ることがある。
            val deadline = SystemClock.uptimeMillis() + 3000
            while (!file.isFile && SystemClock.uptimeMillis() < deadline) Thread.sleep(100)
            val layout = RandomAccessFile(file, "r").use { raf ->
                val header = ByteArray(100).also { raf.readFully(it) }
                XwdFrame.parse(header, raf.length())
            }
            check(input.width == layout.width && input.height == layout.height) {
                "X11 ${input.width}x${input.height} and framebuffer ${layout.width}x${layout.height} differ"
            }
            // 変化の知らせが無くても GUI タブは読み直しで動くので、失敗にはしない。
            val damage = runCatching { X11Damage.open(display, layout.width, layout.height).close() }.isSuccess
            return "ok direct ${layout.width}x${layout.height} damage=${if (damage) "yes" else "no (polling)"}"
        } finally {
            input.close()
        }
    }

    private fun checkVnc(port: Int): String {
        val client = RfbClient(host = "127.0.0.1", port = port)
        try {
            client.connect(5000)
            return "ok vnc ${client.width}x${client.height}"
        } finally {
            runCatching { client.close() }
        }
    }

    private fun tag(backend: String) = "gui-check:$backend"

    private fun notify(context: Context, backend: String, reason: String) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            nm.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    context.getString(R.string.gui_check_channel_name),
                    NotificationManager.IMPORTANCE_DEFAULT
                )
            )
        }
        val open = PendingIntent.getActivity(
            context, 0,
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val text = context.getString(R.string.gui_check_failed_text, reason)
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setContentTitle(context.getString(R.string.gui_check_failed_title))
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setZ2SmallIcon(context)
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        runCatching { nm.notify(tag(backend), NOTIFICATION_ID, notification) }
    }

    private fun cancel(context: Context, backend: String) {
        runCatching {
            context.getSystemService(NotificationManager::class.java)?.cancel(tag(backend), NOTIFICATION_ID)
        }
    }
}
