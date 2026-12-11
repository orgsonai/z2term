package com.zerotoship.z2term.gui

import android.os.Build
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import java.io.File

/**
 * 調査用の記録 (1.2.27)。GUI タブで 2 本指を使うと、キーボードの外なのに z2term のキーが押される件
 * (利用者の指摘: 2 本目の指が 1 本目から 2 倍の距離の所に触れたことになる。全画面でだけ起き、フリーフォームでは
 * 起きない)。z2term は指の座標を書き換えていないので、Android と Compose が 2 本目の指をどこに置いたかを残す。
 *
 * - GUI に 2 本目以降の指が置かれたとき: 各指の GUI 部品から見た位置・画面での位置 (getRawX(i))、部品の画面上の位置。
 * - GUI に指を置いている間にキーが押されたとき: キーが受け取った位置とキーの大きさ。
 *
 * 書き先は `~/.z2term/touch-probe.log`。64KB を超えたら 1 世代だけ `.old` に残す。動作は変えない。
 * 原因が分かったら外す。
 */
internal object TouchProbe {
    private const val LIMIT = 64 * 1024L
    @Volatile private var dir: File? = null
    /** いま GUI に置かれている指の数 (GUI のメインスレッドで書く)。 */
    @Volatile var guiFingers = 0
        private set

    private val writer by lazy { java.util.concurrent.Executors.newSingleThreadExecutor() }

    /** GUI の指の知らせごとに呼ぶ ([GuiInputView.onTouchEvent] の先頭)。 */
    fun onGuiTouch(view: View, event: MotionEvent) {
        if (dir == null) dir = File(view.context.filesDir, "shared_home/.z2term")
        guiFingers = when (event.actionMasked) {
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> 0
            MotionEvent.ACTION_POINTER_UP -> event.pointerCount - 1
            else -> event.pointerCount
        }
        if (event.actionMasked != MotionEvent.ACTION_POINTER_DOWN) return
        val at = IntArray(2).also { view.getLocationOnScreen(it) }
        val pointers = (0 until event.pointerCount).joinToString(" ") { i ->
            val raw = if (Build.VERSION.SDK_INT >= 29) "raw=(%.0f,%.0f)".format(event.getRawX(i), event.getRawY(i)) else ""
            "#${event.getPointerId(i)} xy=(%.0f,%.0f) %s".format(event.getX(i), event.getY(i), raw)
        }
        write("gui pointer_down index=${event.actionIndex} view=(${at[0]},${at[1]}) size=${view.width}x${view.height} " +
            "raw0=(%.0f,%.0f) %s".format(event.rawX, event.rawY, pointers))
    }

    /** キーが指を受け取ったとき。GUI に指が無ければ何も残さない。[accepted] はキーの枠の中だったか。 */
    fun onKeyDown(x: Float, y: Float, width: Int, height: Int, accepted: Boolean) {
        if (guiFingers == 0) return
        write("key down at=(%.0f,%.0f) key=%dx%d %s guiFingers=%d".format(x, y, width, height,
            if (accepted) "accepted" else "ignored", guiFingers))
    }

    private fun write(line: String) {
        val folder = dir ?: return
        val stamp = SystemClock.uptimeMillis()
        writer.execute {
            runCatching {
                folder.mkdirs()
                val file = File(folder, "touch-probe.log")
                if (file.length() > LIMIT) file.renameTo(File(folder, "touch-probe.log.old"))
                file.appendText("$stamp $line\n")
            }
        }
    }
}
