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
 * を覚えておき、その窓を枠の「−」でしまったら、アプリのアイコンを 1 つずつ浮かべる。
 * - タップ: 同じアプリをフリーフォームで開き直す (既存のタスクを前へ出す)。アイコンは消える。
 * - ドラッグ: 動かす。置いた場所はアプリごとに覚える。
 * - 消す: 動かし始めると画面の下に ✕ が出る。そこへ運んで離すと消える (そのアプリはもう見張らない)。
 *   ⚠ 長押しでは消さない (1.2.18)。押したまま少し待ってから動かすと、移動のつもりが消えていた (利用者の指摘)。
 *   長く押してから動かしても移動になり、動かさずに離せばタップと同じ。
 *
 * 浮かべるのは、枠の「−」が押されたと分かった直後に窓が消えたときだけ (1.2.22)。それ以外で窓が消えたとき
 * (「×」・ごみ箱・ホーム・最近使ったアプリの一覧から払った・アプリが自分で閉じた・落ちた) は浮かべない
 * (利用者の指定)。窓が消えたことだけでは「しまった」と「閉じた」を見分けられないため、1.2.17〜1.2.21 は
 * 見分けられないときも浮かべていた。
 * 小さい窓で見えていたアプリが画面いっぱいになったら (最大化した)、フリーフォームではなくなったので見張りをやめる。
 * ⚠ 最初から画面いっぱいに見える窓では見張りをやめない (1.2.19)。端末の縮小表示のフリーフォームは、
 * アプリによって「画面いっぱいの窓を縮めて見せる」形になり、ユーザー補助からは画面いっぱいの大きさに見える。
 * 1.2.17 はそれを「フリーフォームではない」と数えて開いた直後に見張りをやめ、特定のアプリしか浮かばなかった。
 *
 * 枠の「×」で閉じた窓も浮かべない (1.2.21、利用者の指摘「バツでフローティングは駄目」)。枠のボタンが押されると
 * ユーザー補助に「押された」知らせ (TYPE_VIEW_CLICKED) が来るので、ボタンの id・説明・文字から「閉じる」か
 * 「しまう」かを決め ([buttonKind])、見張っている窓の上端の辺りで押されたものをその窓のものとする ([onClicked])。
 * 「閉じる」の直後に消えたら見張りをやめ、「しまう」の直後なら浮かべる。どちらも分からなければ浮かべない (1.2.22)。
 * (1.2.20 のごみ箱の位置からの推測は 1.2.22 で外した。「−」以外では浮かべないので要らない。)
 * ⚠ 枠の作りは端末ごとに違う。名前を見分けられないボタンでは浮かべない。
 * (1.2.21〜1.2.32 は名前を合わせるため `~/.z2term/freeform-dock.log` に押されたものを残していたが、
 * 利用者全員のホームに書き続けるので 1.2.33 で外した。)
 *
 * 窓の一覧はユーザー補助 ([AndroidActions]) から読み、アイコンもその重ね窓に出す
 * (「他のアプリの上に表示」の許可は要らない)。ユーザー補助が無ければ何も出さない。
 * 設定 › エッジパネル の「フリーフォームでしまったアプリを浮かべる」で切れる (既定 ON)。
 *
 * 見張っている窓が小さい窓で見えている間は、その窓を緑の線の枠で囲む (1.2.53、利用者の指摘「見やすくするため」)。
 * 枠は指を受けない重ね窓で、窓の四角の外側に [WINDOW_FRAME_DP] だけはみ出して描く (アプリの中身にかぶせない)。
 * 枠は窓とは別の重ね窓なので、窓が動いた後でしか動かせず、どうしても遅れて付いてくる (1.2.53 の利用者の指摘「違和感」)。
 * そこで 1.2.54 から、窓の四角が変わったら枠を外し、[SETTLE_MS] の間変わらなくなってから出し直す (動かしている間は枠を出さない)。
 * ⚠ 囲むのは z2term がフリーフォームで開いたアプリだけ (見張っている窓だけ)。分割画面の窓や、OS の一覧から
 * フリーフォームにした窓は見分けられないので囲まない。縮めて見せる形のフリーフォーム (画面いっぱいの大きさに
 * 見える窓) も四角が分からないので囲まない。画面が消えている・ロック中は外す (ロック画面の上に出さない)。
 * 設定 › エッジパネル の「フリーフォームの窓を枠で囲む」「しまったアイコンを枠で囲む」で切れる (どちらも既定 ON)。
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
    /** 浮かべるアイコンの外寸。枠 ([FRAME_DP]) と余白 ([PAD_DP]) を含む (1.2.50)。 */
    private const val ICON_DP = 52
    /** 枠を切ったときのアイコンの外寸 (1.2.49 までと同じ)。 */
    private const val PLAIN_ICON_DP = 48
    /** 窓を囲む枠の太さと角の丸み (1.2.53)。 */
    private const val WINDOW_FRAME_DP = 2
    private const val WINDOW_RADIUS_DP = 8
    /**
     * 窓の四角がこの間変わらなければ、動かし終わったと見て枠を出す (1.2.54)。
     * 動かしている間の見直しの間隔 (知らせの間引き 100ms + [CHECK_MS]) より長くして、動かしている途中で出さない。
     */
    private const val SETTLE_MS = 300L
    /**
     * アイコンを囲む枠 (1.2.50、利用者の指摘「見にくい」)。地の色で塗って緑の線で囲む。
     * アプリのアイコンは形も色もばらばらで、背景によっては溶けて見えなくなるため。
     */
    private const val FRAME_DP = 2
    private const val PAD_DP = 6
    private const val RADIUS_DP = 12
    /** 枠のボタンが押されてから窓が消えるまで、そのボタンのせいと見る長さ。 */
    private const val PRESS_MS = 5_000L
    /** 窓の上端から上下この幅の帯を、枠のボタンの辺りと見る。 */
    private const val CAPTION_DP = 96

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
        /** 最後に見た小さい窓の四角 (枠のボタンがどの窓のものかを決めるため)。 */
        var last: android.graphics.Rect? = null
        /** 枠で押されたボタン ([Button]) と、その時刻。窓が消えたときに [PRESS_MS] 以内なら使う。 */
        var pressed: Button? = null
        var pressedAt = 0L
        var icon: View? = null
        var params: WindowManager.LayoutParams? = null
        /** 窓を囲んでいる枠 (1.2.53) と、いま囲んでいる窓の四角。 */
        var frame: View? = null
        var framed: android.graphics.Rect? = null
        /** 枠を出す前に、変わらないか見ている窓の四角と、その四角を最初に見た時刻 (1.2.54)。 */
        var settling: android.graphics.Rect? = null
        var settleAt = 0L
        val key get() = profile?.let { "$pkg@$it" } ?: pkg
    }

    private val main = Handler(Looper.getMainLooper())
    private val entries = linkedMapOf<String, Entry>()
    private var pending = false
    private var dueAt = 0L
    private val check = Runnable { pending = false; evaluate() }

    /** 設定の 3 つ (浮かべる・窓の枠・アイコンの枠)。[track] のたびに読み直し、設定画面からは [setOptions] で届く。 */
    @Volatile private var dock = AppSettings.DEFAULT_FREEFORM_DOCK
    @Volatile private var windowFrame = AppSettings.DEFAULT_FREEFORM_WINDOW_FRAME
    @Volatile private var iconFrame = AppSettings.DEFAULT_FREEFORM_ICON_FRAME

    /** 設定の値を読む。読めなければ既定のまま。 */
    private fun loadOptions(context: Context) {
        val s = runCatching { runBlocking { AppSettings(context.applicationContext).flow.first() } }.getOrNull() ?: return
        dock = s.freeformDock; windowFrame = s.freeformWindowFrame; iconFrame = s.freeformIconFrame
    }

    /**
     * 設定を変えたとき (どのスレッドからでもよい)。null の項目は変えない。
     * 浮かべるのも窓の枠も切れたら、見張りもやめる。
     */
    fun setOptions(dock: Boolean? = null, windowFrame: Boolean? = null, iconFrame: Boolean? = null) {
        dock?.let { this.dock = it }
        windowFrame?.let { this.windowFrame = it }
        iconFrame?.let { this.iconFrame = it }
        main.post {
            if (!this.dock && !this.windowFrame) { clearNow(); return@post }
            if (!this.dock) entries.values.forEach { removeIcon(it) }
            if (!this.windowFrame) entries.values.forEach { removeFrame(it) }
            // アイコンの枠を変えたら、浮かんでいるアイコンを描き直す (置いた場所はアプリごとに覚えている)。
            if (iconFrame != null) AndroidActions.overlayHost()?.let { service ->
                entries.values.filter { it.icon != null }.forEach { removeIcon(it); showIcon(service, it) }
            }
            if (entries.isNotEmpty()) schedule()
        }
    }

    /** [AppLaunch.launch] がフリーフォームで開いた直後に呼ぶ (どのスレッドからでもよい)。 */
    fun track(context: Context, target: Intent, options: AppLaunch.FreeformOptions, user: UserHandle?) {
        // z2term 自身をフリーフォームで開いたときも同じに扱う (1.2.23。1.2.17〜1.2.22 は除いていた)。
        val pkg = target.component?.packageName ?: target.`package` ?: return
        loadOptions(context)
        // 浮かべない設定でも、窓を枠で囲むなら見張る (1.2.53)。
        if (!dock && !windowFrame) return
        val profile = user?.let { runCatching { AppProfiles.serial(context, it) }.getOrNull() }
        val copy = Intent(target)
        main.post {
            val entry = Entry(pkg, copy, options, user, profile)
            entries.remove(entry.key)?.let { removeIcon(it); removeFrame(it) }
            entries[entry.key] = entry
            schedule()
        }
    }

    /** 窓が替わったとき ([AndroidActions] のメインスレッド)。見張っているものが無ければ何もしない。 */
    fun onWindowsChanged() {
        if (entries.isEmpty()) return
        // 枠を出している間は待たずに見直す。窓を動かし始めたら、すぐに枠を外すため (1.2.54)。
        schedule(if (entries.values.any { it.frame != null }) 0L else CHECK_MS)
    }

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
        if (entry != null && kind != null) { entry.pressed = kind; entry.pressedAt = SystemClock.elapsedRealtime() }
    }

    /** ユーザー補助が外れたとき。浮かべているアイコンと窓の枠を全部消し、見張りもやめる。 */
    fun clear() { main.post { clearNow() } }

    private fun clearNow() {
        main.removeCallbacks(check); pending = false
        entries.values.forEach { removeIcon(it); removeFrame(it) }
        entries.clear()
    }

    /** 見張りをやめる。浮かべたアイコンと窓の枠も消す。 */
    private fun drop(entry: Entry) {
        removeIcon(entry); unframe(entry)
        entries.remove(entry.key)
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
        // ⚠ 窓の枠だけは外す。重ね窓はロック画面の上にも出るので、残すとロック画面に緑の四角が浮く (1.2.53)。
        if (power?.isInteractive == false || keyguard?.isKeyguardLocked == true) {
            entries.values.forEach { unframe(it) }
            return
        }
        val shown = runCatching { service.appWindows() }.getOrNull() ?: return
        val now = SystemClock.elapsedRealtime()
        var again = 0L
        for (entry in entries.values.toList()) {
            val window = shown[entry.pkg]
            val full = window?.full
            when {
                // 小さい窓で見ていたアプリが画面いっぱいになった = 最大化した。見張りをやめる。
                full == true && entry.small -> drop(entry)
                full != null -> {
                    entry.seen = true; entry.since = now; entry.goneAt = 0L
                    if (full == false) entry.small = true
                    entry.last = window?.bounds
                    removeIcon(entry)
                    val bounds = window?.bounds
                    if (full == false && bounds != null && windowFrame) {
                        val wait = settle(entry, bounds, now)
                        if (wait == 0L) showFrame(service, entry, bounds)
                        else { removeFrame(entry); again = if (again == 0L) wait else minOf(again, wait) }
                    } else unframe(entry)
                }
                // 枠の「×」の直後に消えた = 閉じた。浮かべずに見張りをやめる。
                entry.seen && entry.icon == null && recent(entry, now) == Button.CLOSE -> drop(entry)
                // 「−」の直後に消えた = しまった。一度だけ見えなかったのでは決めず、少し後にもう 1 回見てから浮かべる。
                entry.seen && entry.icon == null && recent(entry, now) == Button.MINIMIZE -> {
                    unframe(entry)
                    if (entry.goneAt == 0L) entry.goneAt = now
                    if (now - entry.goneAt >= GONE_MS) {
                        entry.pressed = null
                        // 浮かべない設定 (窓の枠のためだけに見張っている) なら、窓がまた出てくるのを待つだけ。
                        if (dock) showIcon(service, entry)
                    } else again = if (again == 0L) GONE_MS else minOf(again, GONE_MS)
                }
                // 「−」が押されずに消えた (ホーム・一覧から払った・アプリが自分で閉じた・落ちた・ごみ箱・見分けられないボタン)。
                // 浮かべない。窓がまた出てくれば続けて見張る (ホームから戻った場合)。
                entry.seen -> {
                    unframe(entry)
                    if (entry.icon == null && entry.goneAt == 0L) entry.goneAt = now
                }
                now - entry.since > APPEAR_MS -> drop(entry)
                // 開いた窓がまだ出てこない間は、窓の知らせが来なくても見直す。
                else -> if (again == 0L) again = 1_000L
            }
        }
        if (again > 0L) schedule(again)
    }

    private fun recent(entry: Entry, now: Long): Button? =
        entry.pressed?.takeIf { now - entry.pressedAt <= PRESS_MS }

    @SuppressLint("ClickableViewAccessibility")
    private fun showIcon(service: AndroidActions, entry: Entry) {
        val drawable = runCatching {
            entry.profile?.let { AppProfiles.icon(service, entry.pkg, it) } ?: service.packageManager.getApplicationIcon(entry.pkg)
        }.getOrNull() ?: run { entries.remove(entry.key); return }
        val label = runCatching {
            service.packageManager.getApplicationLabel(service.packageManager.getApplicationInfo(entry.pkg, 0)).toString()
        }.getOrDefault(entry.pkg)
        val framed = iconFrame
        val size = ActionUi.dp(service, if (framed) ICON_DP else PLAIN_ICON_DP)
        val view = ImageView(service).apply {
            setImageDrawable(drawable)
            scaleType = ImageView.ScaleType.FIT_CENTER
            if (framed) {
                background = android.graphics.drawable.GradientDrawable().apply {
                    setColor(ActionUi.cardColor)
                    setStroke(ActionUi.dp(service, FRAME_DP), ActionUi.accentColor)
                    cornerRadius = ActionUi.dp(service, RADIUS_DP).toFloat()
                }
                ActionUi.dp(service, PAD_DP).let { setPadding(it, it, it, it) }
            }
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
                drop(entry)
                Toast.makeText(service, it.message ?: it.toString(), Toast.LENGTH_LONG).show()
            }
        schedule()
    }

    private fun dismiss(entry: Entry) = drop(entry)

    /**
     * 窓を枠で囲む (1.2.53)。もう囲んでいれば、四角が変わったときだけ動かす。
     * ⚠ 同じ四角なら何もしない。枠を動かすと窓が替わった知らせがまた来るので、毎回動かすと見直しが止まらない。
     */
    private fun showFrame(service: AndroidActions, entry: Entry, bounds: android.graphics.Rect) {
        if (entry.frame != null && entry.framed == bounds) return
        val stroke = ActionUi.dp(service, WINDOW_FRAME_DP)
        val wm = service.getSystemService(WindowManager::class.java)
        val lp = (entry.frame?.layoutParams as? WindowManager.LayoutParams) ?: WindowManager.LayoutParams(
            0, 0, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT).apply {
            gravity = ScreenGravity.TOP_LEFT
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        // 窓の外側へ線の太さだけ広げる (アプリの中身や窓の枠のボタンにかぶせない)。
        lp.x = bounds.left - stroke; lp.y = bounds.top - stroke
        lp.width = bounds.width() + stroke * 2; lp.height = bounds.height() + stroke * 2
        val view = entry.frame
        if (view != null) {
            if (runCatching { wm.updateViewLayout(view, lp) }.isFailure) { removeFrame(entry); return }
        } else {
            val made = View(service).apply {
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                background = android.graphics.drawable.GradientDrawable().apply {
                    setColor(android.graphics.Color.TRANSPARENT)
                    setStroke(stroke, ActionUi.accentColor)
                    cornerRadius = ActionUi.dp(service, WINDOW_RADIUS_DP).toFloat()
                }
            }
            if (runCatching { wm.addView(made, lp) }.isFailure) return
            entry.frame = made
        }
        entry.framed = android.graphics.Rect(bounds)
    }

    /**
     * 枠を出してよいか (1.2.54)。0 なら出す、正の値ならその時間後にもう一度見る。
     * 四角が前に見たものと違えば動いている途中と見て、そこから [SETTLE_MS] 待つ。
     */
    private fun settle(entry: Entry, bounds: android.graphics.Rect, now: Long): Long {
        if (entry.frame != null && entry.framed == bounds) return 0L
        if (entry.settling != bounds) {
            entry.settling = android.graphics.Rect(bounds); entry.settleAt = now
            return SETTLE_MS
        }
        return (SETTLE_MS - (now - entry.settleAt)).coerceAtLeast(0L)
    }

    /** 窓が見えなくなったときなど。枠を外し、四角の見張りもやり直す。 */
    private fun unframe(entry: Entry) {
        removeFrame(entry)
        entry.settling = null
    }

    private fun removeFrame(entry: Entry) {
        val view = entry.frame ?: return
        entry.frame = null; entry.framed = null
        runCatching { view.context.getSystemService(WindowManager::class.java).removeViewImmediate(view) }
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
