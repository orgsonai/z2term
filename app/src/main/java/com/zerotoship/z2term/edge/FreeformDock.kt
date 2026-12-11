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
 * - 消す: 動かし始めると画面の下に ✕ が出る。そこへ運んで離すと消える (そのアプリはもう見張らない)。
 *   ⚠ 長押しでは消さない (1.2.18)。押したまま少し待ってから動かすと、移動のつもりが消えていた (利用者の指摘)。
 *   長く押してから動かしても移動になり、動かさずに離せばタップと同じ。
 *
 * ⚠ OS の枠の「−」(しまう) は z2term からは見えない。見ているのは「窓が画面から消えた」ことだけなので、
 * 「×」(閉じる) やホームへ戻ったときにも浮かぶ (利用者の判断: 出てよい、自分で消す)。
 * 小さい窓で見えていたアプリが画面いっぱいになったら (最大化した)、フリーフォームではなくなったので見張りをやめる。
 * ⚠ 最初から画面いっぱいに見える窓では見張りをやめない (1.2.19)。端末の縮小表示のフリーフォームは、
 * アプリによって「画面いっぱいの窓を縮めて見せる」形になり、ユーザー補助からは画面いっぱいの大きさに見える。
 * 1.2.17 はそれを「フリーフォームではない」と数えて開いた直後に見張りをやめ、特定のアプリしか浮かばなかった。
 *
 * ごみ箱に入れて閉じた窓は浮かべない (1.2.20、利用者の指摘)。端末のごみ箱は窓を動かし始めると画面の下の真ん中に出る
 * (このアイコンの ✕ と同じ場所)。消える直前に見た窓の上端 (指でつかむ帯) がそこにあれば、閉じたと見て見張りをやめる。
 * ⚠ 推測。窓の位置は見直しのたび (最短 [CHECK_MS] ごと) にしか読まないので、ごみ箱の当たりは広めに取る。
 * 窓の大きさが縮めて見せる形 (画面いっぱいに見える) のアプリは位置が読めないので、この判定は効かない。
 *
 * 枠の「×」で閉じた窓も浮かべない (1.2.21、利用者の指摘「バツでフローティングは駄目」)。枠のボタンが押されると
 * ユーザー補助に「押された」知らせ (TYPE_VIEW_CLICKED) が来るので、ボタンの id・説明・文字から「閉じる」か
 * 「しまう」かを決め ([buttonKind])、見張っている窓の上端の辺りで押されたものをその窓のものとする ([onClicked])。
 * 「閉じる」の直後に消えたら浮かべず、「しまう」の直後ならごみ箱の判定もせずに浮かべる。どちらも分からなければ従来どおり。
 * ⚠ 枠の作りは端末ごとに違い、ボタンの名前は実機で確かめていない。見張っている窓の枠の辺りで押されたもの
 * (と、システムの画面の部品) を `~/.z2term/freeform-dock.log` に残して ([record])、名前を合わせられるようにする。
 * アプリの中身のボタンは残さない (枠の辺りの帯の中で押されたものだけ)。
 *
 * 窓の一覧はユーザー補助 ([AndroidActions]) から読み、アイコンもその重ね窓に出す
 * (「他のアプリの上に表示」の許可は要らない)。ユーザー補助が無ければ何も出さない。
 * 設定 › エッジパネル の「フリーフォームでしまったアプリを浮かべる」で切れる (既定 ON)。
 * すべてメインスレッドで扱う。
 */
@SuppressLint("StaticFieldLeak") // Views belong to the accessibility service and are removed with it.
internal object FreeformDock {
    private const val PREFS = "freeform_dock"
    /**
     * 窓が替わった知らせから見直すまで (1.2.19)。
     * ⚠ 知らせのたびに待ちをやり直さない。1.2.17 はやり直していたので、時計や動画のように画面が動き続けるアプリが
     * あると知らせが途切れず、アイコンがなかなか出なかった。最初の知らせから数えて 1 回だけ見直す。
     */
    private const val CHECK_MS = 150L
    /** 消えたと決めるまで。窓の出入りの途中で一瞬だけ一覧から外れることがあるので、もう 1 回見て確かめる。 */
    private const val GONE_MS = 200L
    /** 開いてからこの時間内に窓が出てこなければ、見張りをやめる (開けなかった)。 */
    private const val APPEAR_MS = 15_000L
    private const val ICON_DP = 48
    /** 枠のボタンが押されてから窓が消えるまで、そのボタンのせいと見る長さ。 */
    private const val PRESS_MS = 5_000L
    /** 窓の上端から上下この幅の帯を、枠のボタンの辺りと見る。 */
    private const val CAPTION_DP = 96
    private const val LOG_LIMIT = 64 * 1024L

    enum class Button { CLOSE, MINIMIZE }

    /**
     * 押された部品の id・説明・文字から、枠の「閉じる」「しまう」を見分ける。分からなければ null。
     * id は `…:id/close_window` `…:id/minimize_window` のような名前を想定する (AOSP の窓の枠がこの名前)。
     */
    internal fun buttonKind(id: String, desc: String, text: String): Button? {
        val name = id.substringAfter(":id/", id).lowercase()
        val words = listOf(desc, text).map { it.trim().lowercase() }.filter { it.isNotEmpty() }
        fun any(vararg keys: String) = words.any { w -> keys.any { w.contains(it) } }
        fun exact(vararg keys: String) = words.any { it in keys }
        return when {
            name.contains("minimi") || any("minimi", "最小化", "しまう") || exact("−", "-", "_", "—", "–") -> Button.MINIMIZE
            name.contains("close") || any("close", "閉じる") || exact("×", "✕", "x") -> Button.CLOSE
            else -> null
        }
    }

    private class Entry(val pkg: String, val target: Intent, val options: AppLaunch.FreeformOptions,
        val user: UserHandle?, val profile: Long?) {
        /** フリーフォームの窓を一度見たか。見るまでは消えても浮かべない。 */
        var seen = false
        /** 画面いっぱいではない窓で見たか。見たあとで画面いっぱいになったら最大化したと見る。 */
        var small = false
        var since = SystemClock.elapsedRealtime()
        /** 窓が見えなくなった時刻 (見えていれば 0)。 */
        var goneAt = 0L
        /** 最後に見た小さい窓の四角 (ごみ箱の上で消えたかを見るため)。 */
        var last: android.graphics.Rect? = null
        /** 枠で押されたボタン ([Button]) と、その時刻。窓が消えたときに [PRESS_MS] 以内なら使う。 */
        var pressed: Button? = null
        var pressedAt = 0L
        var icon: View? = null
        var params: WindowManager.LayoutParams? = null
        val key get() = profile?.let { "$pkg@$it" } ?: pkg
    }

    private val main = Handler(Looper.getMainLooper())
    private val entries = linkedMapOf<String, Entry>()
    private var pending = false
    private var dueAt = 0L
    private val check = Runnable { pending = false; evaluate() }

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

    /**
     * 何かが押された知らせ ([AndroidActions] のメインスレッド)。見張っている窓の枠のボタンなら覚えておく。
     * 見張っているものが無ければ何も読まない。
     */
    fun onClicked(service: AndroidActions, event: android.view.accessibility.AccessibilityEvent) {
        if (entries.isEmpty()) return
        val node = runCatching { event.source }.getOrNull()
        val bounds = android.graphics.Rect()
        val id = node?.viewIdResourceName.orEmpty()
        val desc = (node?.contentDescription ?: event.contentDescription)?.toString().orEmpty()
        val text = (node?.text?.toString() ?: event.text.joinToString(" ")).take(40)
        val cls = (node?.className ?: event.className)?.toString().orEmpty()
        node?.getBoundsInScreen(bounds)
        @Suppress("DEPRECATION") node?.recycle()
        val pkg = event.packageName?.toString().orEmpty()
        val kind = buttonKind(id, desc, text)
        val band = ActionUi.dp(service, CAPTION_DP)
        // 窓の上端の帯の中で押されたものを、その窓の枠のボタンと見る。
        var entry = if (bounds.isEmpty) null else entries.values.firstOrNull { e ->
            val last = e.last ?: return@firstOrNull false
            e.goneAt == 0L && bounds.centerX() in last.left..last.right && bounds.centerY() in (last.top - band)..(last.top + band)
        }
        val system = pkg == "android" || pkg == "com.android.systemui" || pkg.startsWith("com.motorola")
        // 窓の位置が読めない (縮めて見せる形の) 窓は、見えている見張り先が 1 つだけで、システムの部品が押されたときに限って結び付ける。
        if (entry == null && kind != null && system) {
            entry = entries.values.filter { it.seen && it.goneAt == 0L && it.icon == null }.singleOrNull()
        }
        if (entry != null || system) record(service, "click pkg=$pkg id=$id desc=$desc text=$text class=$cls " +
            "box=${bounds.toShortString()} kind=${kind ?: "-"} for=${entry?.key ?: "-"}")
        if (entry != null && kind != null) { entry.pressed = kind; entry.pressedAt = SystemClock.elapsedRealtime() }
    }

    /** 設定を切ったとき・ユーザー補助が外れたとき。浮かべているアイコンを全部消し、見張りもやめる。 */
    fun clear() {
        main.post {
            main.removeCallbacks(check); pending = false
            entries.values.forEach { removeIcon(it) }
            entries.clear()
        }
    }

    /** 見直しの予定。もっと早い予定が既にあればそのまま、遅い予定 (窓が出るのを待つ 1 秒など) なら早める。 */
    private fun schedule(ms: Long = CHECK_MS) {
        val at = SystemClock.uptimeMillis() + ms
        if (pending && dueAt <= at) return
        main.removeCallbacks(check)
        pending = true; dueAt = at
        main.postAtTime(check, at)
    }

    private fun evaluate() {
        val service = AndroidActions.overlayHost() ?: return
        // 画面が消えている・ロック中は窓が見えないだけなので、何も変えない。
        val power = service.getSystemService(PowerManager::class.java)
        val keyguard = service.getSystemService(KeyguardManager::class.java)
        if (power?.isInteractive == false || keyguard?.isKeyguardLocked == true) return
        val shown = runCatching { service.appWindows() }.getOrNull() ?: return
        val now = SystemClock.elapsedRealtime()
        var again = 0L
        for (entry in entries.values.toList()) {
            val window = shown[entry.pkg]
            val full = window?.full
            when {
                // 小さい窓で見ていたアプリが画面いっぱいになった = 最大化した。見張りをやめる。
                full == true && entry.small -> { removeIcon(entry); entries.remove(entry.key) }
                full != null -> {
                    entry.seen = true; entry.since = now; entry.goneAt = 0L
                    if (full == false) entry.small = true
                    entry.last = window?.bounds
                    removeIcon(entry)
                }
                // 枠の「×」の直後に消えた = 閉じた。浮かべずに見張りをやめる。
                entry.seen && entry.icon == null && recent(entry, now) == Button.CLOSE -> {
                    record(service, "gone ${entry.key}: closed (button)"); entries.remove(entry.key)
                }
                // ごみ箱の上で消えた = 閉じた。「−」の直後なら、ごみ箱の辺りにあってもしまったと見る。
                entry.seen && entry.icon == null && recent(entry, now) != Button.MINIMIZE &&
                    entry.last?.let { inBin(service, it) } == true -> {
                    record(service, "gone ${entry.key}: closed (trash) last=${entry.last?.toShortString()}"); entries.remove(entry.key)
                }
                entry.seen -> if (entry.icon == null) {
                    if (entry.goneAt == 0L) entry.goneAt = now
                    // 一度だけ見えなかったのでは決めない。少し後にもう 1 回見て、まだ無ければ浮かべる。
                    if (now - entry.goneAt >= GONE_MS) {
                        record(service, "gone ${entry.key}: float (${recent(entry, now)?.name?.lowercase() ?: "no button"}) " +
                            "last=${entry.last?.toShortString()}")
                        entry.pressed = null
                        showIcon(service, entry)
                    }
                    else again = if (again == 0L) GONE_MS else minOf(again, GONE_MS)
                }
                now - entry.since > APPEAR_MS -> entries.remove(entry.key)
                // 開いた窓がまだ出てこない間は、窓の知らせが来なくても見直す。
                else -> if (again == 0L) again = 1_000L
            }
        }
        if (again > 0L) schedule(again)
    }

    private fun recent(entry: Entry, now: Long): Button? =
        entry.pressed?.takeIf { now - entry.pressedAt <= PRESS_MS }

    private val writer by lazy { java.util.concurrent.Executors.newSingleThreadExecutor() }

    /**
     * 枠のボタンの見え方と判定の結果を `~/.z2term/freeform-dock.log` に 1 行ずつ残す (1.2.21)。
     * 端末ごとの枠のボタンの名前を合わせるため。[LOG_LIMIT] を超えたら 1 世代だけ `.old` に残す。
     */
    private fun record(context: Context, line: String) {
        val dir = java.io.File(context.filesDir, "shared_home/.z2term")
        val stamp = java.text.SimpleDateFormat("MM-dd HH:mm:ss.SSS", java.util.Locale.ROOT).format(java.util.Date())
        writer.execute {
            runCatching {
                dir.mkdirs()
                val file = java.io.File(dir, "freeform-dock.log")
                if (file.length() > LOG_LIMIT) file.renameTo(java.io.File(dir, "freeform-dock.log.old"))
                file.appendText("$stamp $line\n")
            }
        }
    }

    /**
     * 窓 [bounds] の上端がごみ箱の辺り (画面の下 35% で、窓の左右の真ん中が画面の真ん中の半分の幅の中) にあるか。
     * 端末のごみ箱は画面の下の真ん中に出る。指でつかむのは窓の上端なので、上端の位置で見る。
     */
    private fun inBin(context: Context, bounds: android.graphics.Rect): Boolean {
        val screen = ActionRuntime.screen(context)
        val middle = bounds.centerX()
        return bounds.top >= screen.height * 65 / 100 &&
            middle >= screen.width / 4 && middle <= screen.width * 3 / 4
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
            // 読み上げからは、タップで開き直し、操作の一覧の「消す」で消す。
            setOnClickListener { restore(entry) }
            androidx.core.view.ViewCompat.addAccessibilityAction(this,
                service.getString(R.string.freeform_dock_remove, label)) { _, _ -> dismiss(entry); true }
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
        var tracking = false; var dragging = false
        var bin: Bin? = null
        view.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    // マクロや AI の指 (合成の入力) では動かさず、押しもしない。
                    tracking = !synthetic(event)
                    downX = event.rawX; downY = event.rawY; startX = lp.x; startY = lp.y
                    dragging = false
                }
                MotionEvent.ACTION_MOVE -> if (tracking) {
                    val dx = event.rawX - downX; val dy = event.rawY - downY
                    if (!dragging && (abs(dx) > slop || abs(dy) > slop)) {
                        dragging = true
                        bin = Bin.show(service)
                    }
                    if (dragging) {
                        val now = ActionRuntime.screen(service)
                        lp.x = (startX + dx.toInt()).coerceIn(0, maxOf(0, now.width - size))
                        lp.y = (startY + dy.toInt()).coerceIn(0, maxOf(0, now.height - size))
                        runCatching { wm.updateViewLayout(view, lp) }
                        bin?.track(event.rawX.toInt(), event.rawY.toInt())
                    }
                }
                MotionEvent.ACTION_UP -> {
                    val dropped = bin?.over == true
                    bin?.close(); bin = null
                    if (tracking) when {
                        dropped -> { view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS); dismiss(entry) }
                        dragging -> prefs.edit().putInt("${entry.key}.x", lp.x).putInt("${entry.key}.y", lp.y).apply()
                        else -> restore(entry)
                    }
                    tracking = false
                }
                MotionEvent.ACTION_CANCEL -> { tracking = false; bin?.close(); bin = null }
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
        entry.seen = false; entry.goneAt = 0L; entry.last = null; entry.pressed = null
        entry.since = SystemClock.elapsedRealtime()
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

    /**
     * アイコンを動かしている間だけ画面の下に出す ✕ (1.2.18)。指がその上に来たら赤くして、離せば消えると分かるようにする。
     * 指は受けない (FLAG_NOT_TOUCHABLE)。当たりは指の位置で見る (アイコンの端が掛かっただけでは消さない)。
     */
    private class Bin(private val view: android.widget.TextView, private val box: android.graphics.Rect) {
        var over = false
            private set
        fun track(x: Int, y: Int) {
            val now = box.contains(x, y)
            if (now == over) return
            over = now
            paint(view, over)
            if (over) view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        }
        fun close() { runCatching { view.context.getSystemService(WindowManager::class.java).removeViewImmediate(view) } }
        companion object {
            private const val SIZE_DP = 56
            private fun paint(view: android.widget.TextView, over: Boolean) {
                val color = if (over) ActionUi.dangerColor else ActionUi.textColor
                view.setTextColor(color)
                view.background = android.graphics.drawable.GradientDrawable().apply {
                    shape = android.graphics.drawable.GradientDrawable.OVAL
                    setColor(ActionUi.cardColor)
                    setStroke(ActionUi.dp(view.context, if (over) 2 else 1), if (over) ActionUi.dangerColor else ActionUi.lineColor)
                }
            }
            fun show(service: AndroidActions): Bin? {
                val size = ActionUi.dp(service, SIZE_DP)
                val screen = ActionRuntime.screen(service)
                val view = ActionUi.label(service, "✕", 20f).apply {
                    gravity = android.view.Gravity.CENTER
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                }
                paint(view, false)
                val x = (screen.width - size) / 2
                val y = screen.height - size - ActionUi.dp(service, 64)
                val lp = WindowManager.LayoutParams(size, size, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN, PixelFormat.TRANSLUCENT).apply {
                    gravity = ScreenGravity.TOP_LEFT
                    layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                    this.x = x; this.y = y
                }
                if (runCatching { service.getSystemService(WindowManager::class.java).addView(view, lp) }.isFailure) return null
                // 当たりは ✕ より一回り広く取る (指で ✕ が隠れるので、ぴったりだと狙いにくい)。
                val margin = ActionUi.dp(service, 24)
                return Bin(view, android.graphics.Rect(x - margin, y - margin, x + size + margin, y + size + margin))
            }
        }
    }

    private fun synthetic(event: MotionEvent) = event.deviceId == KeyCharacterMap.VIRTUAL_KEYBOARD &&
        event.getToolType(0) == MotionEvent.TOOL_TYPE_UNKNOWN
}
