package com.zerotoship.z2term.edge

import android.annotation.SuppressLint
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.os.UserHandle
import android.view.HapticFeedbackConstants
import android.view.KeyCharacterMap
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.ImageView
import android.widget.Toast
import com.zerotoship.z2term.R
import com.zerotoship.z2term.automation.ActionRuntime
import com.zerotoship.z2term.automation.ActionUi
import com.zerotoship.z2term.settings.AppSettings
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlin.math.abs

/**
 * フリーフォームでしまったアプリを、アイコンにして画面に浮かべる (1.2.17、利用者の依頼)。
 *
 * z2term がフリーフォームで開いたアプリ ([AppLaunch.launch]。エッジパネルの項目・`z2-intent --window freeform`)
 * を覚えておき、その窓が画面から消えたら、アプリのアイコンを 1 つずつ浮かべる。
 * - タップ: 同じアプリをフリーフォームで開き直す (既存のタスクを前へ出す)。アイコンは消える。
 * - ドラッグ: 動かす。置いた場所はアプリごとに覚える。
 * - 長押し: 消す (そのアプリはもう見張らない)。
 *
 * ⚠ OS の枠の「−」(しまう) は z2term からは見えない。見ているのは「窓が画面から消えた」ことだけなので、
 * 「×」(閉じる) やホームへ戻ったときにも浮かぶ (利用者の判断: 出てよい、長押しで消す)。
 * そのアプリが画面いっぱいで出てきたら (ふつうに開き直した・最大化した)、フリーフォームではなくなったので見張りをやめる。
 *
 * 窓の一覧はユーザー補助 ([AndroidActions]) から読み、アイコンもその重ね窓に出す
 * (「他のアプリの上に表示」の許可は要らない)。ユーザー補助が無ければ何も出さない。
 * 設定 › エッジパネル の「フリーフォームでしまったアプリを浮かべる」で切れる (既定 ON)。
 * すべてメインスレッドで扱う。
 */
@SuppressLint("StaticFieldLeak") // Views belong to the accessibility service and are removed with it.
internal object FreeformDock {
    private const val PREFS = "freeform_dock"
    /** 窓の出入りが落ち着くまで待つ (起動・大きさの変更の途中で一瞬消えることがある)。 */
    private const val SETTLE_MS = 400L
    /** 開いてからこの時間内に窓が出てこなければ、見張りをやめる (開けなかった)。 */
    private const val APPEAR_MS = 15_000L
    private const val ICON_DP = 48

    private class Entry(val pkg: String, val target: Intent, val options: AppLaunch.FreeformOptions,
        val user: UserHandle?, val profile: Long?) {
        /** フリーフォームの窓を一度見たか。見るまでは消えても浮かべない。 */
        var seen = false
        var since = SystemClock.elapsedRealtime()
        var icon: View? = null
        var params: WindowManager.LayoutParams? = null
        val key get() = profile?.let { "$pkg@$it" } ?: pkg
    }

    private val main = Handler(Looper.getMainLooper())
    private val entries = linkedMapOf<String, Entry>()
    private val check = Runnable { evaluate() }

    /** 設定の値。読めなければ既定 (浮かべる)。 */
    fun enabled(context: Context): Boolean = runCatching {
        runBlocking { AppSettings(context.applicationContext).flow.first() }.freeformDock
    }.getOrDefault(AppSettings.DEFAULT_FREEFORM_DOCK)

    /** [AppLaunch.launch] がフリーフォームで開いた直後に呼ぶ (どのスレッドからでもよい)。 */
    fun track(context: Context, target: Intent, options: AppLaunch.FreeformOptions, user: UserHandle?) {
        val pkg = target.component?.packageName ?: target.`package` ?: return
        if (pkg == context.packageName) return
        if (!enabled(context)) return
        val profile = user?.let { runCatching { AppProfiles.serial(context, it) }.getOrNull() }
        val copy = Intent(target)
        main.post {
            val entry = Entry(pkg, copy, options, user, profile)
            entries.remove(entry.key)?.let { removeIcon(it) }
            entries[entry.key] = entry
            schedule()
        }
    }

    /** 窓が替わったとき ([AndroidActions] のメインスレッド)。見張っているものが無ければ何もしない。 */
    fun onWindowsChanged() { if (entries.isNotEmpty()) schedule() }

    /** 設定を切ったとき・ユーザー補助が外れたとき。浮かべているアイコンを全部消し、見張りもやめる。 */
    fun clear() {
        main.post {
            main.removeCallbacks(check)
            entries.values.forEach { removeIcon(it) }
            entries.clear()
        }
    }

    private fun schedule() {
        main.removeCallbacks(check)
        main.postDelayed(check, SETTLE_MS)
    }

    private fun evaluate() {
        val service = AndroidActions.overlayHost() ?: return
        // 画面が消えている・ロック中は窓が見えないだけなので、何も変えない。
        val power = service.getSystemService(PowerManager::class.java)
        val keyguard = service.getSystemService(KeyguardManager::class.java)
        if (power?.isInteractive == false || keyguard?.isKeyguardLocked == true) return
        val shown = runCatching { service.appWindows() }.getOrNull() ?: return
        val now = SystemClock.elapsedRealtime()
        var waiting = false
        for (entry in entries.values.toList()) {
            val full = shown[entry.pkg]
            when {
                // 画面いっぱいで出ている = もうフリーフォームではない。見張りをやめる。
                full == true -> { removeIcon(entry); entries.remove(entry.key) }
                full == false -> { entry.seen = true; entry.since = now; removeIcon(entry) }
                entry.seen -> if (entry.icon == null) showIcon(service, entry)
                now - entry.since > APPEAR_MS -> entries.remove(entry.key)
                else -> waiting = true
            }
        }
        // 開いた窓がまだ出てこない間は、窓の知らせが来なくても見直す。
        if (waiting) main.postDelayed(check, 1_000L)
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun showIcon(service: AndroidActions, entry: Entry) {
        val drawable = runCatching {
            entry.profile?.let { AppProfiles.icon(service, entry.pkg, it) } ?: service.packageManager.getApplicationIcon(entry.pkg)
        }.getOrNull() ?: run { entries.remove(entry.key); return }
        val label = runCatching {
            service.packageManager.getApplicationLabel(service.packageManager.getApplicationInfo(entry.pkg, 0)).toString()
        }.getOrDefault(entry.pkg)
        val size = ActionUi.dp(service, ICON_DP)
        val view = ImageView(service).apply {
            setImageDrawable(drawable)
            scaleType = ImageView.ScaleType.FIT_CENTER
            contentDescription = service.getString(R.string.freeform_dock_restore, label)
            // 読み上げからは開き直せる。消すのは指の長押しだけ。
            setOnClickListener { restore(entry) }
        }
        val wm = service.getSystemService(WindowManager::class.java)
        val prefs = service.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val screen = ActionRuntime.screen(service)
        val index = entries.values.count { it.icon != null }
        val lp = WindowManager.LayoutParams(size, size, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT).apply {
            gravity = ScreenGravity.TOP_LEFT
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            // 初めて浮かべるアプリは右端。いくつか浮かんでいれば下へずらす。
            x = prefs.getInt("${entry.key}.x", screen.width - size - ActionUi.dp(service, 4))
            y = prefs.getInt("${entry.key}.y", screen.height / 3 + index * (size + ActionUi.dp(service, 8)))
            x = x.coerceIn(0, maxOf(0, screen.width - size)); y = y.coerceIn(0, maxOf(0, screen.height - size))
        }
        val slop = ViewConfiguration.get(service).scaledTouchSlop
        var downX = 0f; var downY = 0f; var startX = 0; var startY = 0
        var tracking = false; var dragging = false; var longPressed = false
        val longPress = Runnable {
            if (!tracking || dragging) return@Runnable
            longPressed = true
            view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            dismiss(entry)
        }
        view.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    // マクロや AI の指 (合成の入力) では動かさず、押しもしない。
                    tracking = !synthetic(event)
                    downX = event.rawX; downY = event.rawY; startX = lp.x; startY = lp.y
                    dragging = false; longPressed = false
                    main.removeCallbacks(longPress)
                    if (tracking) main.postDelayed(longPress, ViewConfiguration.getLongPressTimeout().toLong())
                }
                MotionEvent.ACTION_MOVE -> if (tracking && !longPressed) {
                    val dx = event.rawX - downX; val dy = event.rawY - downY
                    if (!dragging && (abs(dx) > slop || abs(dy) > slop)) { dragging = true; main.removeCallbacks(longPress) }
                    if (dragging) {
                        val now = ActionRuntime.screen(service)
                        lp.x = (startX + dx.toInt()).coerceIn(0, maxOf(0, now.width - size))
                        lp.y = (startY + dy.toInt()).coerceIn(0, maxOf(0, now.height - size))
                        runCatching { wm.updateViewLayout(view, lp) }
                    }
                }
                MotionEvent.ACTION_UP -> {
                    main.removeCallbacks(longPress)
                    if (tracking && !longPressed) {
                        if (dragging) prefs.edit().putInt("${entry.key}.x", lp.x).putInt("${entry.key}.y", lp.y).apply()
                        else restore(entry)
                    }
                    tracking = false
                }
                MotionEvent.ACTION_CANCEL -> { tracking = false; main.removeCallbacks(longPress) }
            }
            true
        }
        if (runCatching { wm.addView(view, lp) }.isFailure) return
        entry.icon = view; entry.params = lp
    }

    /** 同じアプリをフリーフォームで開き直す。窓が出てくるまでは、消えたと数えない。 */
    private fun restore(entry: Entry) {
        val service = AndroidActions.overlayHost() ?: return
        removeIcon(entry)
        entry.seen = false; entry.since = SystemClock.elapsedRealtime()
        runCatching { AppLaunch.launch(service, Intent(entry.target), "freeform", entry.options, entry.user, track = false) }
            .onFailure {
                entries.remove(entry.key)
                Toast.makeText(service, it.message ?: it.toString(), Toast.LENGTH_LONG).show()
            }
        schedule()
    }

    private fun dismiss(entry: Entry) {
        removeIcon(entry)
        entries.remove(entry.key)
    }

    private fun removeIcon(entry: Entry) {
        val view = entry.icon ?: return
        entry.icon = null; entry.params = null
        runCatching { view.context.getSystemService(WindowManager::class.java).removeViewImmediate(view) }
    }

    private fun synthetic(event: MotionEvent) = event.deviceId == KeyCharacterMap.VIRTUAL_KEYBOARD &&
        event.getToolType(0) == MotionEvent.TOOL_TYPE_UNKNOWN
}
