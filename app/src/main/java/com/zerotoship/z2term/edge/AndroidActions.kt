package com.zerotoship.z2term.edge

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.net.Uri
import android.view.accessibility.AccessibilityManager
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import android.view.accessibility.AccessibilityEvent
import org.json.JSONObject
import kotlinx.coroutines.*
import androidx.core.net.toUri
import kotlin.math.abs

/** Global/coordinate actions use window metadata; explicit UI requests inspect non-editable nodes. */
class AndroidActions : AccessibilityService() {
    override fun getResources(): android.content.res.Resources =
        com.zerotoship.z2term.settings.LocaleHelper.serviceResources(this, super.getResources())

    private val autoScroll by lazy { AndroidAutoScroll(this) }
    private val nodeScroll by lazy { AndroidNodeScroll(this) }
    private val coordinateStroke by lazy { AndroidStroke(this) }
    private val windowPackages = linkedMapOf<Int, String>()
    private data class ScrollTarget(val id: Int, val bounds: Rect)
    private var scrollTarget: ScrollTarget? = null

    /**
     * スクロールの相手にする窓。
     *
     * ⚠ **いま触っている窓 (`isActive`) を先に見る** (0.8.627)。入力欄を持たない窓や自由な大きさの窓
     * (フリーフォーム) は**入力フォーカスを持たないことがあり**、`isFocused` だけで選ぶと「前面に
     * 出ているのにスクロールできない」になる (利用者の指摘:「フリーフォームウィンドウとかだと
     * 上手くスクロールもしません」)。重ね表示は TYPE_APPLICATION ではないため除外する。
     * アプリの通常の窓は自分のものも含める (端末本文や設定画面もスクロール対象)。
     */
    @Suppress("DEPRECATION")
    private fun focusedTarget(): ScrollTarget? {
        val currentWindows = windows
        return try {
            val applications = currentWindows.filter {
                it.type == AccessibilityWindowInfo.TYPE_APPLICATION &&
                    (Build.VERSION.SDK_INT < 30 || it.displayId == android.view.Display.DEFAULT_DISPLAY)
            }
            val target = applications.firstOrNull { it.isActive }
                ?: applications.firstOrNull { it.isFocused }
                ?: return null
            val bounds = Rect().also { target.getBoundsInScreen(it) }
            // The application's window may extend behind the IME (adjustNothing/edge-to-edge).
            // Exclude the entire area below an intersecting IME, including floating keyboards.
            currentWindows.filter {
                it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD &&
                    (Build.VERSION.SDK_INT < 30 || it.displayId == android.view.Display.DEFAULT_DISPLAY)
            }.forEach { ime ->
                val keyboard = Rect().also { ime.getBoundsInScreen(it) }
                bounds.bottom = ScrollArea(bounds.left, bounds.top, bounds.right, bounds.bottom)
                    .aboveKeyboard(ScrollArea(keyboard.left, keyboard.top, keyboard.right, keyboard.bottom)).bottom
            }
            com.zerotoship.z2term.core.TerminalScrollViewport.current(target.id)?.let { viewport ->
                if (!bounds.intersect(viewport)) return null
            }
            if (bounds.isEmpty) return null
            ScrollTarget(target.id, bounds)
        } finally { currentWindows.forEach { it.recycle() } }
    }

    /**
     * The package of an application window. Normally learned from its window-state event; a window that has
     * not sent one since this service connected (right after an update, or the app in front never changed)
     * is read from its root node once and remembered (1.0.108). Until then a macro could not tell which app
     * was in front and failed its start with "could not find the screen behind z2term". Main thread.
     */
    private fun packageOf(windowId: Int): String? {
        windowPackages[windowId]?.let { return it }
        val current = windows
        try {
            val root = current.firstOrNull { it.id == windowId }?.root ?: return null
            val name = try { root.packageName?.toString() } finally { root.recycle() } ?: return null
            windowPackages[windowId] = name
            while (windowPackages.size > 64) windowPackages.remove(windowPackages.keys.first())
            return name
        } finally { current.forEach { it.recycle() } }
    }

    /**
     * 画面に出ているアプリの窓 (既定の画面のみ): パッケージ → [AppWindow] (1.2.17、[FreeformDock])。
     * 同じアプリの窓が複数あれば、1 つでも画面いっぱいなら full。画面いっぱいでない窓が複数あれば、
     * メニューなどの小窓ではなく面積がいちばん大きい窓を選ぶ (1.2.94。枠が小窓へ移っていた)。z2term 自身の窓も含める (1.2.23。
     * エッジパネルなどの重ね窓は TYPE_APPLICATION ではないので入らない)。メインスレッド。
     */
    @Suppress("DEPRECATION")
    internal fun appWindows(): Map<String, AppWindow> {
        val screen = com.zerotoship.z2term.automation.ActionRuntime.screen(this)
        val current = windows
        val found = try {
            current.filter {
                it.type == AccessibilityWindowInfo.TYPE_APPLICATION &&
                    (Build.VERSION.SDK_INT < 30 || it.displayId == android.view.Display.DEFAULT_DISPLAY)
            }.map { it.id to Rect().also { r -> it.getBoundsInScreen(r) } }
        } finally { current.forEach { it.recycle() } }
        val result = linkedMapOf<String, AppWindow>()
        for ((id, bounds) in found) {
            val pkg = packageOf(id) ?: continue
            // 端末によってはシステムバーの分だけ窓が短い。幅いっぱいで高さが 85% 以上なら画面いっぱいと見る。
            val full = bounds.width() >= screen.width - 1 && bounds.height() >= screen.height * 85 / 100
            val before = result[pkg]
            val prev = before?.bounds
            result[pkg] = when {
                full -> AppWindow(before?.id ?: id, true, prev)
                before != null && prev != null && area(prev) >= area(bounds) -> before
                else -> AppWindow(id, before?.full == true, bounds)
            }
        }
        // 窓の上に重なる (または真上に接する) 同じ幅の別の窓 = システムが描く掴む所 (1.2.96)。
        for (e in result.entries) {
            val b = e.value.bounds ?: continue
            if (e.value.full) continue
            val caption = found.firstOrNull { (cid, cb) ->
                cid != e.value.id && abs(cb.left - b.left) <= 2 && abs(cb.right - b.right) <= 2 &&
                    (abs(cb.top - b.top) <= 2 || abs(cb.bottom - b.top) <= 2) && cb.height() * 3 < b.height() &&
                    packageOf(cid) != e.key
            }?.first
            if (caption != null) e.setValue(e.value.copy(caption = caption))
        }
        return result
    }

    private fun area(r: Rect) = r.width().toLong() * r.height()

    /**
     * 窓の枠を付けたときに、画面上の窓を全部ログへ出す (1.2.95・調査用)。システムが描く窓のつまみ
     * (掴む所・×) がどの窓に属するかを確かめるため。メインスレッド。
     */
    @Suppress("DEPRECATION")
    internal fun logWindows(tag: String) {
        val current = windows
        try {
            for (w in current) {
                val r = Rect().also { w.getBoundsInScreen(it) }
                val pkg = runCatching { w.root?.let { n -> try { n.packageName } finally { n.recycle() } } }.getOrNull()
                android.util.Log.i(tag, "window id=${w.id} type=${w.type} layer=${w.layer} title=${w.title} pkg=$pkg screen=$r")
            }
        } finally { current.forEach { it.recycle() } }
    }

    /** [appWindows] の 1 件。[bounds] は画面いっぱいではない窓の四角 (無ければ null)。 */
    internal data class AppWindow(val id: Int, val full: Boolean, val bounds: Rect?, val caption: Int? = null)

    private var normalTimeout = 100L
    private var fastNotices = false

    internal fun frameNotices(active: Boolean) {
        if (active == fastNotices) return
        val timeout = if (active) 0L else normalTimeout
        runCatching {
            val info = serviceInfo
            if (info.notificationTimeout != timeout) serviceInfo = info.apply { notificationTimeout = timeout }
            fastNotices = active
        }
    }

    override fun onServiceConnected() {
        normalTimeout = serviceInfo.notificationTimeout
        serviceInfo = serviceInfo.apply { flags = flags or AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS }
        active = this
        EdgeRuntime.refreshHandleContrast()
    }
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED && event.windowId >= 0) {
            event.packageName?.toString()?.let { windowPackages[event.windowId] = it }
            while (windowPackages.size > 64) windowPackages.remove(windowPackages.keys.first())
            event.packageName?.toString()?.let { if (it != foregroundApp) noteForegroundApp(it, event.windowId) }
        }
        if (event != null && (event.eventType == AccessibilityEvent.TYPE_WINDOWS_CHANGED ||
                event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED)) {
            val boundsChanged = event.eventType == AccessibilityEvent.TYPE_WINDOWS_CHANGED &&
                (event.windowChanges and AccessibilityEvent.WINDOWS_CHANGE_BOUNDS) != 0
            FreeformDock.onWindowsChanged(event.windowId, boundsChanged)
        }
        if (event?.eventType == AccessibilityEvent.TYPE_VIEW_CLICKED) FreeformDock.onClicked(this, event)
        if (event?.eventType == AccessibilityEvent.TYPE_VIEW_SCROLLED) nodeScroll.onScrolled(event)
        if ((autoScroll.running || nodeScroll.running) && (event?.eventType == AccessibilityEvent.TYPE_WINDOWS_CHANGED ||
                event?.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED)) {
            if (runCatching { focusedTarget() }.getOrNull() != scrollTarget) { autoScroll.stop(); nodeScroll.stop() }
        }
    }
    /** `app:open=` / `app:close=` 用の、いま前面にあるアプリ (null = まだ基準が無い)。 */
    private var foregroundApp: String? = null

    /**
     * 前面のアプリが替わったかを見て、替わっていれば自動化へ知らせる (1.0.54)。
     *
     * 窓が替わった知らせは、通知の引き出し・キーボード・重ね表示からも来る。それを「アプリが
     * 替わった」と数えると、通知を見ただけで `app:close=` が動くので、**アプリの窓**から
     * 来たものだけを採る。最初の 1 回は基準を置くだけ (サービスが繋がった瞬間を「開いた」と
     * 取り違えない)。同じアプリの中の画面移動は呼び元で落としてある。
     */
    @Suppress("DEPRECATION")
    private fun noteForegroundApp(pkg: String, windowId: Int) {
        val isApp = runCatching {
            val all = windows
            try {
                all.any {
                    it.id == windowId && it.type == AccessibilityWindowInfo.TYPE_APPLICATION &&
                        (Build.VERSION.SDK_INT < 30 || it.displayId == android.view.Display.DEFAULT_DISPLAY)
                }
            } finally { all.forEach { it.recycle() } }
        }.getOrDefault(false)
        if (!isApp) return
        val prev = foregroundApp
        foregroundApp = pkg
        if (prev == null) return
        val app = applicationContext
        whenExecutor.execute {
            runCatching { com.zerotoship.z2term.service.WhenManager.onAppForeground(app, pkg, prev) }
        }
    }

    override fun onInterrupt() {
        autoScroll.stop()
        nodeScroll.stop()
        com.zerotoship.z2term.automation.ActionRuntime.stop(reason = "Accessibility interrupted")
        com.zerotoship.z2term.automation.ActionCoordinatePicker.cancel()
        RegionShot.cancel()
    }
    override fun onUnbind(intent: Intent?): Boolean {
        autoScroll.stop()
        nodeScroll.stop()
        if (active === this) {
            com.zerotoship.z2term.automation.ActionCoordinatePicker.cancel()
            RegionShot.cancel()
            FreeformDock.clear()
            active = null
            EdgeRuntime.refreshHandleContrast()
        }
        return super.onUnbind(intent)
    }
    override fun onDestroy() {
        autoScroll.stop()
        nodeScroll.stop()
        if (active === this) {
            com.zerotoship.z2term.automation.ActionCoordinatePicker.cancel()
            RegionShot.cancel()
            FreeformDock.clear()
            active = null
            EdgeRuntime.refreshHandleContrast()
        }
        super.onDestroy()
    }

    companion object {
        @Volatile private var active: AndroidActions? = null

        /** 自動化のルール読み込み (ファイル) を、知らせを受けるメインスレッドから外すための 1 本。 */
        private val whenExecutor by lazy { java.util.concurrent.Executors.newSingleThreadExecutor() }
        private val actions = linkedMapOf(
            "back" to GLOBAL_ACTION_BACK, "home" to GLOBAL_ACTION_HOME,
            "recents" to GLOBAL_ACTION_RECENTS, "shade" to GLOBAL_ACTION_NOTIFICATIONS,
            "quicksettings" to GLOBAL_ACTION_QUICK_SETTINGS,
            "screenshot" to GLOBAL_ACTION_TAKE_SCREENSHOT,
            "split" to GLOBAL_ACTION_TOGGLE_SPLIT_SCREEN,
            "lock" to GLOBAL_ACTION_LOCK_SCREEN,
        )

        fun command(context: Context, args: List<String>): String {
            require(args.size == 1) { "z2-key: back|home|recents|shade|quicksettings|screenshot|split|lock|status|permission|app-info" }
            val name = args[0]
            if (name == "status") return JSONObject()
                .put("enabled", enabled(context))
                .put("connected", active != null)
                .put("actions", org.json.JSONArray(available())).toString()
            if (name == "permission") {
                val fallback = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                if (Build.VERSION.SDK_INT >= 30) {
                    val details = Intent("android.settings.ACCESSIBILITY_DETAILS_SETTINGS")
                        .putExtra(Intent.EXTRA_COMPONENT_NAME, ComponentName(context, AndroidActions::class.java))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    try {
                        context.startActivity(details)
                    } catch (_: android.content.ActivityNotFoundException) {
                        context.startActivity(fallback)
                    } catch (_: SecurityException) {
                        context.startActivity(fallback)
                    }
                } else context.startActivity(fallback)
                return context.getString(com.zerotoship.z2term.R.string.edge_accessibility_help)
            }
            if (name == "app-info") {
                context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    "package:${context.packageName}".toUri()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                return ""
            }
            val action = actions[name] ?: throw IllegalArgumentException("Unknown action: $name")
            if (name == "home" && active == null) {
                context.startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                return ""
            }
            val service = active ?: throw IllegalStateException(context.getString(com.zerotoship.z2term.R.string.edge_accessibility_help))
            if (Build.VERSION.SDK_INT >= 30) {
                require(name == "split" || service.systemActions.any { it.id == action }) { "Android does not offer this action: $name" }
            } else require(name != "screenshot") { "Screenshot requires Android 11" }
            EdgeRuntime.onMain { service.autoScroll.stop(); service.nodeScroll.stop() }
            check(service.performGlobalAction(action)) { "Android rejected action: $name" }
            return ""
        }

        /**
         * スクロールを始める。
         *
         * [how] は `auto` / `node` / `swipe` (空欄は `auto`)。
         * `node` は縦方向の部品操作のみ。`swipe` は常に縦スワイプ。
         * `auto` の連続スクロールは端末本文へ直接頼み、その他の画面では連続縦スワイプで速度を制御する。
         *
         * [fingers] は連続スクロール (once でない) で**指を置くと決まったときだけ**、指が通る縦の線
         * ([AndroidAutoScroll.track]) と開始の関数を受け取る。マクロの停止ボタンの帯は、ここで線に
         * 重なるときだけ避ける (部品へ直接頼む方は指を置かないので呼ばない)。開始を呼ばなければ始まらない。
         */
        fun startAutoScroll(speedDp: Float, bounds: android.graphics.Rect, xPercent: Float = 50f,
            yPercent: Float = 50f, once: Boolean = false, requirePreviousTarget: Boolean = false,
            how: String = "auto", fingers: ((android.graphics.RectF, () -> Unit) -> Unit)? = null,
            done: (String?) -> Unit) {
            val service = active ?: error("Enable z2term Android actions in Accessibility settings")
            check(!service.coordinateStroke.inFlight) { "Wait for the previous coordinate gesture to finish" }
            val target = service.focusedTarget()
                ?: error(service.getString(com.zerotoship.z2term.R.string.edge_scroll_no_window))
            check(!requirePreviousTarget || target == service.scrollTarget) {
                service.getString(com.zerotoship.z2term.R.string.edge_scroll_no_window)
            }
            val area = Rect(target.bounds)
            check(area.intersect(bounds)) {
                service.getString(com.zerotoship.z2term.R.string.edge_scroll_no_window)
            }
            val stillTarget = {
                service.focusedTarget() == target &&
                    service.getSystemService(android.os.PowerManager::class.java).isInteractive &&
                    !service.getSystemService(android.app.KeyguardManager::class.java).isKeyguardLocked
            }
            service.scrollTarget = target
            if (how != "swipe") {
                service.autoScroll.stop()
                if (service.nodeScroll.start(speedDp, target.id, area, xPercent, yPercent, once, stillTarget, done, terminalOnly = how == "auto" && !once)) return
                check(how != "node") { service.getString(com.zerotoship.z2term.R.string.edge_scroll_no_scrollable) }
            }
            service.nodeScroll.stop()
            // ⚠ スワイプは Android の MOVE 取り込み間隔ぶんの長さが要る ([EdgeScrollTiming])。
            //   部品へ頼む側にこの制限は無いので、確かめるのはここへ入ってから。
            check(area.height() >= 96 * service.resources.displayMetrics.density) {
                service.getString(com.zerotoship.z2term.R.string.edge_scroll_no_window)
            }
            val gate = fingers?.takeIf { !once }
                ?: return service.autoScroll.start(speedDp, area, xPercent, yPercent, once, stillTarget, done)
            gate(AndroidAutoScroll.track(area, xPercent, yPercent)) {
                // 帯が退くのを待った後に始まることがあるので、失敗は投げずに done で返す。
                try { service.autoScroll.start(speedDp, area, xPercent, yPercent, false, stillTarget, done) }
                catch (e: Exception) { done(e.message ?: service.getString(com.zerotoship.z2term.R.string.edge_scroll_failed)) }
            }
        }

        fun stopAutoScroll(): Boolean {
            val scrolling = active?.autoScroll?.recentlyRunning() == true ||
                active?.nodeScroll?.recentlyRunning() == true
            active?.autoScroll?.stop()
            active?.nodeScroll?.stop()
            return scrolling
        }

        fun recentlyAutoScrolling() = active?.autoScroll?.recentlyRunning() == true ||
            active?.nodeScroll?.recentlyRunning() == true

        fun outsideTouch(event: android.view.MotionEvent) {
            active?.autoScroll?.outsideTouch(event)
            active?.nodeScroll?.outsideTouch(event)
        }

        fun connected() = active != null

        internal fun contrastService(): AndroidActions? = active

        /** The service that owns the macro's stop bar window ([com.zerotoship.z2term.automation.ActionRunOverlay]). */
        internal fun overlayHost(): AndroidActions? = active

        /**
         * The notification shade (or another system window such as the power menu) is in front and has
         * taken input. An app window is then no longer focused, so a macro cannot tell where to operate;
         * the macro pauses instead of failing (1.0.96). The collapsed status bar never takes focus.
         */
        @Suppress("DEPRECATION")
        internal fun systemUiFocused(): Boolean {
            val service = active ?: return false
            val current = service.windows
            return try {
                current.any {
                    it.type == AccessibilityWindowInfo.TYPE_SYSTEM && (it.isFocused || it.isActive) &&
                        (Build.VERSION.SDK_INT < 30 || it.displayId == android.view.Display.DEFAULT_DISPLAY)
                }
            } finally { current.forEach { it.recycle() } }
        }

        /** Closes the notification shade before a paused macro resumes (Android 12 and later). */
        internal fun dismissShade() {
            val service = active ?: return
            if (Build.VERSION.SDK_INT >= 31) runCatching { service.performGlobalAction(GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE) }
        }

        /** Uses package metadata from window events; a window not yet seen in one is read once ([packageOf]). */
        internal fun focusedPackage(): String? {
            val service = active ?: return null
            val target = service.focusedTarget() ?: return null
            return service.packageOf(target.id)
        }

        /** z2-ui の相手にする前面の窓。キーボードより下は除いた範囲。メインスレッドから呼ぶ。 */
        internal class Foreground(val service: AndroidActions, val windowId: Int, val bounds: Rect, val packageName: String?)

        internal fun foreground(): Foreground? {
            val service = active ?: return null
            val target = service.focusedTarget() ?: return null
            return Foreground(service, target.id, Rect(target.bounds), service.packageOf(target.id))
        }

        internal fun targetMatches(packageName: String): Boolean {
            val service = active ?: return false
            val target = service.focusedTarget() ?: return false
            return service.packageOf(target.id) == packageName
        }

        private fun uiTarget(service: AndroidActions, targetPackage: String): AndroidUiElements.Window {
            check(active === service) { "Accessibility disconnected" }
            check(service.getSystemService(android.os.PowerManager::class.java).isInteractive &&
                !service.getSystemService(android.app.KeyguardManager::class.java).isKeyguardLocked) { "Screen is off or locked" }
            val target = service.focusedTarget() ?: error("No focused application window")
            check(service.packageOf(target.id) == targetPackage) { "Target app is not focused" }
            return AndroidUiElements.Window(target.id, Rect(target.bounds))
        }

        internal fun queryUi(step: com.zerotoship.z2term.automation.ActionDefinition.Step.Ui,
            done: (Boolean, String?) -> Unit): () -> Unit {
            val service = active ?: error("Accessibility disconnected")
            val job = CoroutineScope(Dispatchers.Main.immediate).launch {
                try { done(AndroidUiElements.query(service, step) { uiTarget(service, step.target) }, null) } catch (e: CancellationException) { throw e } catch (e: Exception) {
                    if (step.operation in setOf("wait-ui", "if-ui") && e is AndroidUiElements.Changed) done(false, null)
                    else done(false, e.message ?: "UI lookup failed")
                }
            }
            return { job.cancel() }
        }

        /** `tap ui` (1.0.189): the element's box in screen px, or null when it is not on screen. */
        internal fun locateUi(targetPackage: String, selector: com.zerotoship.z2term.automation.ActionSelector,
            done: (Rect?, String?) -> Unit): () -> Unit {
            val service = active ?: error("Accessibility disconnected")
            val job = CoroutineScope(Dispatchers.Main.immediate).launch {
                try { done(AndroidUiElements.locate(service, targetPackage, selector) { uiTarget(service, targetPackage) }, null) }
                catch (e: CancellationException) { throw e } catch (e: Exception) { done(null, e.message ?: "UI lookup failed") }
            }
            return { job.cancel() }
        }

        /**
         * `type` / `enter` (1.0.189, main thread): the input field that has focus in the focused window of
         * [targetPackage]. [text] replaces the content; null presses the keyboard's enter key. Password fields are refused.
         */
        internal fun input(targetPackage: String, text: String?) {
            val service = active ?: error("Accessibility disconnected")
            val window = service.focusedTarget() ?: error("No focused application window")
            check(service.packageOf(window.id) == targetPackage) { "Target app is not focused" }
            val node = service.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
                ?: error("No input field has focus; tap the field first")
            try {
                check(node.windowId == window.id && node.packageName?.toString() == targetPackage) {
                    "The focused input field is not in the target app"
                }
                check(!node.isPassword) { "Macros do not type into password fields" }
                check(node.isEditable) { "The focused element is not an input field" }
                if (text != null) {
                    val args = android.os.Bundle().apply {
                        putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
                    }
                    if (!node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) {
                        // 入力欄によってはフォーカスを持つまで受け付けない。
                        node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
                        check(node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) { "Android rejected the text" }
                    }
                } else if (Build.VERSION.SDK_INT >= 30) {
                    check(node.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)) { "Android rejected enter" }
                } else error("enter requires Android 11 or later")
            } finally { @Suppress("DEPRECATION") node.recycle() }
        }

        internal suspend fun inspectUi(targetPackage: String): List<AndroidUiElements.Entry> {
            com.zerotoship.z2term.automation.ActionDefinition.packageName(targetPackage)
            val service = active ?: error("Accessibility disconnected")
            return AndroidUiElements.inspect(service, targetPackage) { uiTarget(service, targetPackage) }
        }

        internal fun pickUiElements(request: String, target: String) {
            val service = active ?: error("Enable z2term Android actions in Accessibility settings")
            com.zerotoship.z2term.automation.ActionCoordinatePicker.start(service, request, swipe = false, target = target)
        }

        internal fun pickCoordinates(request: String, swipe: Boolean, fingers: Int = 1, freehand: Boolean = false, multi: Boolean = false) {
            val service = active ?: error("Enable z2term Android actions in Accessibility settings")
            com.zerotoship.z2term.automation.ActionCoordinatePicker.start(service, request, swipe, fingers = fingers, freehand = freehand, multi = multi)
        }

        internal fun recordTouches(request: String, live: Boolean) {
            val service = active ?: error("Enable z2term Android actions in Accessibility settings")
            com.zerotoship.z2term.automation.ActionCoordinatePicker.start(service, request, swipe = true,
                recording = true, live = live)
        }

        internal fun gesturesInFlight(): Boolean = active?.let { it.coordinateStroke.inFlight || it.autoScroll.inFlight } == true

        internal fun stroke(step: com.zerotoship.z2term.automation.ActionDefinition.Step.Stroke,
            screen: com.zerotoship.z2term.automation.ActionDefinition.Screen, done: (String?) -> Unit,
            human: ((com.zerotoship.z2term.automation.ActionDefinition.Step.Stroke,
                com.zerotoship.z2term.automation.ActionHumanize.Area) -> com.zerotoship.z2term.automation.ActionDefinition.Step.Stroke)? = null,
            trail: Boolean = false): () -> Unit {
            val service = active ?: error("Enable z2term Android actions in Accessibility settings")
            check(!service.autoScroll.running && !service.autoScroll.inFlight) { "Wait for scrolling to finish" }
            val target = service.focusedTarget() ?: error("No focused application window")
            check(service.packageOf(target.id) == step.target) { "Target app is not focused; switch to ${step.target}" }
            // 人らしい揺らぎ (human=on) は窓の中に収めるので、窓が分かってから掛ける。
            val sent = human?.invoke(step, com.zerotoship.z2term.automation.ActionHumanize.Area(
                target.bounds.left, target.bounds.top, target.bounds.right, target.bounds.bottom)) ?: step
            val points = sent.tracks(screen).flatten()
            check(points.all { target.bounds.contains(it.x.toInt(), it.y.toInt()) }) {
                "Coordinates must be inside the visible target window, above the keyboard"
            }
            // 指の軌跡 (画面操作のタブの設定、1.0.185)。送る経路そのもの (揺らぎ込み) を描く。
            if (trail) UiTrail.timed(service, sent.tracks(screen).map { track -> track.map { Triple(it.x, it.y, it.ms) } },
                sent.durationMs)
            return service.coordinateStroke.dispatch(sent, screen, stillTarget = {
                val current = service.focusedTarget()
                current != null && current.id == target.id && current.bounds == target.bounds &&
                    service.packageOf(current.id) == step.target &&
                    com.zerotoship.z2term.automation.ActionRuntime.screen(service) == screen
            }, done = done)
        }

        fun enabled(context: Context): Boolean = context.getSystemService(AccessibilityManager::class.java)
            .getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK).any {
                val service = it.resolveInfo.serviceInfo
                ComponentName(service.packageName, service.name) == ComponentName(context, AndroidActions::class.java)
            }

        private fun available(): List<String> {
            val service = active ?: return listOf("home")
            return if (Build.VERSION.SDK_INT >= 30) {
                val ids = service.systemActions.map { it.id }.toSet()
                actions.filterValues { it in ids }.keys.toList()
            } else actions.keys.filter { it != "screenshot" }
        }
    }
}
