package com.zerotoship.z2term.workspace

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.graphics.RectF
import android.net.Uri
import android.provider.Settings
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.zerotoship.z2term.R
import com.zerotoship.z2term.core.SessionManager
import com.zerotoship.z2term.core.TerminalSession
import com.zerotoship.z2term.security.AppLock
import com.zerotoship.z2term.ui.terminal.ScrollIndicators
import com.zerotoship.z2term.ui.terminal.TerminalRenderer
import com.zerotoship.z2term.ui.terminal.TerminalScrollbar
import com.zerotoship.z2term.ui.terminal.components.SpecialKeyBar
import com.zerotoship.z2term.ui.terminal.input.AndroidKeyMapper
import com.zerotoship.z2term.ui.terminal.input.TerminalInputView
import com.zerotoship.z2term.ui.terminal.keyboard.ComposingState
import com.zerotoship.z2term.ui.theme.*
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * タブのポップアップ (1.1.62・利用者の要望)。タブの長押しメニューの「ポップアップ」で、端末タブを
 * ほかのアプリの上に浮かぶ小さな窓に出して、そのまま打てるようにする。
 *
 * - 窓は `TYPE_APPLICATION_OVERLAY` (エッジパネルと同じ「ほかのアプリの上に重ねて表示」の許可)。
 *   z2term の画面が裏へ回っても残る。いくつでも出せ、位置と大きさはタブごとに覚える (アプリが動いている間)。
 * - 中身は外部ディスプレイ ([ExternalDisplayEffect]) と同じ [TerminalRenderer] + [TerminalInputView]。
 *   シェルはタブのまま動き続け、表示の場所だけが移る。元のタブは一覧に残り、中には「ポップアップで表示中」と
 *   「タブに戻す」だけを出す ([PoppedOutNotice])。⚠ 両方に映さない — 端末の行数・桁数はシェルに 1 組しか
 *   無いので、大きさの違う 2 か所に映すと片方が崩れる ([TerminalRenderer] が自分の大きさで resize する)。
 * - 上の帯: タブ名・— (小さくする)・↩ (タブに戻す)。帯をつかんで動かし、四隅のどれかをつかんで大きさを変える。
 *   小さくするとタブ名だけの細い帯になり、押すと元の大きさに戻る。
 * - 文字入力: 窓は普段フォーカスを取らない (下のアプリを押せる)。窓の中に触れたら取り、端末を押すと
 *   OS のキーボードを出す。窓の外に触れる・戻るキーで手放す (キーボードも閉じる)。フォーカスを持つのは
 *   いつも 1 枚だけ — 別のポップアップに触れたら、それまでの窓は手放す (1.1.65)。重なっていれば触れた方を前へ。
 * - 補助キーはタブと同じ設定 (`specialKeyBar` と配列) に従い、窓の下端に付く。キーボードが出ている間は窓を
 *   キーボードのすぐ上へ寄せ、補助キーとキーボードを続けて並べる (1.1.65。閉じたら元の位置へ)。
 */
object TabPopups {
    private val out = mutableStateListOf<String>()
    private val windows = LinkedHashMap<String, Popup>()
    private val places = HashMap<String, Place>()
    private val scope = MainScope()
    private var watch: Job? = null
    /** いちばん手前のポップアップ (最後に出した・前へ出した窓)。 */
    private var top: Popup? = null

    /** そのタブがいまポップアップに出ているか (Compose から読むと変化に追従する)。 */
    fun isOut(id: String): Boolean = id in out

    private class Place(var x: Int, var y: Int, var w: Int, var h: Int, var small: Boolean = false)

    /** メインスレッドから。許可が無ければ理由を伝えて許可の画面を開く。 */
    fun open(context: Context, session: TerminalSession) {
        val app = context.applicationContext
        if (windows.containsKey(session.id)) return
        if (!Settings.canDrawOverlays(app)) {
            Toast.makeText(app, R.string.tab_popup_need_overlay, Toast.LENGTH_LONG).show()
            runCatching {
                app.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + app.packageName))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            return
        }
        val popup = Popup(app, session, places.getOrPut(session.id) { defaultPlace(app) })
        try { popup.show() } catch (e: Exception) {
            popup.hide()
            Toast.makeText(app, e.message ?: app.getString(R.string.tab_popup_need_overlay), Toast.LENGTH_LONG).show()
            return
        }
        windows[session.id] = popup
        top = popup
        out += session.id
        // タブが閉じられたら、そのポップアップも閉じる。
        if (watch == null) watch = scope.launch {
            SessionManager.sessions.collect { list ->
                val ids = list.mapTo(HashSet()) { it.id }
                windows.keys.filter { it !in ids }.forEach { close(it) }
            }
        }
    }

    fun close(id: String) {
        windows.remove(id)?.let { if (top === it) top = null; it.hide() }
        out.remove(id)
        if (windows.isEmpty()) { watch?.cancel(); watch = null }
    }

    /** ポップアップを閉じて、z2term をそのタブで前に出す。 */
    fun returnToTab(context: Context, id: String) {
        close(id)
        SessionManager.setActive(id)
        val app = context.applicationContext
        app.packageManager.getLaunchIntentForPackage(app.packageName)?.let {
            runCatching { app.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)) }
        }
    }

    /** 初めて出すときの位置と大きさ: 幅は画面の 9 割、高さは 4 割、上から 12%。2 つ目からは少しずらす。 */
    private fun defaultPlace(context: Context): Place {
        val (w, h) = screen(context)
        val shift = (windows.size % 5) * dp(context, 28)
        return Place(x = (w / 20) + shift, y = (h * 12 / 100) + shift, w = w * 9 / 10, h = h * 4 / 10)
    }

    private fun screen(context: Context): Pair<Int, Int> {
        val wm = context.getSystemService(WindowManager::class.java)
        return if (android.os.Build.VERSION.SDK_INT >= 30) wm.currentWindowMetrics.bounds.let { it.width() to it.height() }
        else context.resources.displayMetrics.let { it.widthPixels to it.heightPixels }
    }

    private fun dp(context: Context, value: Int) = (value * context.resources.displayMetrics.density + 0.5f).toInt()

    /** 1 枚の窓。ComposeView が要る 3 つのオーナーは自分で持つ (サービスの中の窓なので Activity が無い)。 */
    private class Popup(val app: Context, val session: TerminalSession, val place: Place) :
        LifecycleOwner, ViewModelStoreOwner, SavedStateRegistryOwner {
        private val registry = LifecycleRegistry(this)
        private val store = ViewModelStore()
        private val saved = SavedStateRegistryController.create(this)
        override val lifecycle: Lifecycle get() = registry
        override val viewModelStore: ViewModelStore get() = store
        override val savedStateRegistry: SavedStateRegistry get() = saved.savedStateRegistry

        /** 重ねる窓用の文脈 (エッジパネルと同じ。Android 11 以降はアプリの文脈で窓を作ると警告になる)。 */
        private val ui: Context = if (android.os.Build.VERSION.SDK_INT >= 30)
            app.createDisplayContext(app.getSystemService(android.hardware.display.DisplayManager::class.java)
                .getDisplay(android.view.Display.DEFAULT_DISPLAY))
                .createWindowContext(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null) else app
        private val wm = ui.getSystemService(WindowManager::class.java)
        private val small = mutableStateOf(place.small)
        private var root: Root? = null
        private var compose: ComposeView? = null
        private var input: TerminalInputView? = null
        private var focused = false
        /** フォーカスを取った直後の端末のタップ。窓がフォーカスを得たらキーボードを出す。 */
        private var keyboardPending = false
        private val lp = WindowManager.LayoutParams(0, 0, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
            PixelFormat.TRANSLUCENT).apply {
            gravity = Gravity.TOP or Gravity.START
            // キーボードとの位置合わせは自分で行う ([onIme])。エッジパネルと同じく Android 11 以降は何もさせない。
            softInputMode = if (android.os.Build.VERSION.SDK_INT >= 30) WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING
                else WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN
        }
        /** キーボードの上端 (画面の座標)。分かっている間だけ、窓をそのすぐ上へ寄せる。 */
        private var imeTop: Int? = null
        /** キーボードの上端を測るために、窓を画面の下端へ寄せたところ。 */
        private var probing = false
        /** キーボードが出ている間に利用者が動かした。閉じるまでは寄せない。 */
        private var dockOff = false
        /** このタッチが終わったら前へ出す (重なっている別のポップアップより手前へ)。 */
        private var raisePending = false

        fun show() {
            saved.performRestore(null)
            registry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
            val view = Root(ui)
            val content = ComposeView(ui).apply {
                setViewTreeLifecycleOwner(this@Popup)
                setViewTreeViewModelStoreOwner(this@Popup)
                setViewTreeSavedStateRegistryOwner(this@Popup)
                // 前へ出すときは窓を付け直す ([raise])。その間も中身 (補助キーの Ctrl など) を保つ。
                setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnLifecycleDestroyed(this@Popup))
                // ⚠ `Content()` と書くと、この apply の中では ComposeView 自身の Content() になり、
                // 自分を呼び続けて StackOverflowError で落ちた (1.1.62)。名前を変えて this@Popup で呼ぶ。
                setContent { Z2TermTheme { this@Popup.PopupContent() } }
            }
            // ⚠ Compose は窓の根からオーナーを探すので、根にも載せる (入力メソッドの窓と同じ理由)。
            view.setViewTreeLifecycleOwner(this)
            view.setViewTreeViewModelStoreOwner(this)
            view.setViewTreeSavedStateRegistryOwner(this)
            view.addView(content, FrameLayout.LayoutParams(-1, -1))
            root = view; compose = content
            applyPlace()
            wm.addView(view, lp)
        }

        fun hide() {
            focus(false)
            root?.let { runCatching { wm.removeViewImmediate(it) } }
            compose?.disposeComposition()
            root = null; compose = null; input = null
            if (registry.currentState.isAtLeast(Lifecycle.State.CREATED)) registry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
            store.clear()
        }

        private fun applyPlace() {
            val (sw, sh) = screen(ui)
            if (small.value) {
                lp.width = WindowManager.LayoutParams.WRAP_CONTENT; lp.height = WindowManager.LayoutParams.WRAP_CONTENT
            } else {
                place.w = place.w.coerceIn(dp(app, 200), sw); place.h = place.h.coerceIn(dp(app, 140), sh)
                lp.width = place.w; lp.height = place.h
            }
            val w = if (small.value) dp(app, 80) else place.w
            val h = if (small.value) dp(app, 28) else place.h
            place.x = place.x.coerceIn(0, (sw - w).coerceAtLeast(0)); place.y = place.y.coerceIn(0, (sh - h).coerceAtLeast(0))
            lp.x = place.x; lp.y = place.y
        }

        private fun update() { root?.let { runCatching { wm.updateViewLayout(it, lp) } } }

        /** 窓の中に触れたら文字を受け取り、外に触れたら下のアプリへ返す。 */
        fun focus(on: Boolean) {
            if (on == focused || (on && small.value)) return
            if (on) {
                // フォーカスは 1 枚だけ。前の窓が持ったままだと、Android は手前のそちらへ文字を渡し続ける。
                windows.values.filter { it !== this }.forEach { it.focus(false) }
                if (top !== this && windows.values.any { it !== this && it.overlaps(this) }) raisePending = true
            }
            focused = on
            if (!on) {
                keyboardPending = false
                root?.let { ui.getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(it.windowToken, 0) }
                lp.flags = lp.flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                undock()
            } else lp.flags = lp.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv()
            update()
        }

        fun overlaps(other: Popup): Boolean =
            lp.x < other.lp.x + other.width() && other.lp.x < lp.x + width() &&
                lp.y < other.lp.y + other.height() && other.lp.y < lp.y + height()
        private fun width() = root?.width?.takeIf { it > 0 } ?: place.w
        private fun height() = root?.height?.takeIf { it > 0 } ?: place.h

        /** 窓を付け直して、ほかのポップアップより手前へ出す (Android には並びだけを変える方法が無い)。 */
        fun raise() {
            val r = root
            if (r == null || top === this) { raisePending = false; return }
            // 付け直すと入力の相手が一度外れる。端末を押していたら、付け直した後でキーボードを出し直す。
            if (focused && input?.hasWindowFocus() == true) keyboardPending = true
            runCatching { wm.removeViewImmediate(r); wm.addView(r, lp) }
            top = this
            raisePending = false
        }

        /**
         * キーボードの出入り (Android 11 以降)。窓に重なった分 ([overlap]) からキーボードの上端を求め、窓の下端
         * (= 補助キー) をそのすぐ上へ寄せる。重なっていなければ上端が分からないので、いったん窓を画面の下端へ
         * 寄せて測る。利用者が決めた位置 ([place]) は変えない — 閉じたら戻す。
         */
        fun onIme(visible: Boolean, overlap: Int) {
            if (!visible || !focused || small.value) { if (!visible) dockOff = false; undock(); return }
            if (android.os.Build.VERSION.SDK_INT < 30 || dockOff) return
            val r = root ?: return
            val at = IntArray(2).also { r.getLocationOnScreen(it) }
            val origin = at[1] - lp.y // 画面の上での lp.y = 0 の位置
            // 重なっていれば測り直す (キーボードの高さが変わったときも追従する)。
            if (overlap > 0) { imeTop = at[1] + r.height - overlap; probing = false }
            else if (imeTop == null) {
                // 測る結果は、窓を動かした後の知らせで届く。それまでは待つ。
                if (!probing) {
                    probing = true
                    lp.y = (screen(ui).second - origin - r.height).coerceAtLeast(0); update()
                }
                return
            }
            val edge = imeTop ?: return
            val y = edge - origin - place.h
            val (ny, nh) = if (y >= 0) y to place.h else 0 to (edge - origin).coerceAtLeast(dp(app, 140))
            if (ny == lp.y && nh == lp.height) return
            lp.y = ny; lp.height = nh
            update()
        }

        private fun undock() {
            if (imeTop == null && !probing) return
            imeTop = null; probing = false
            applyPlace(); update()
        }

        /** キーボードが出ている間に動かしたら、寄せた位置をそのまま利用者の位置にし、閉じるまでは寄せない。 */
        private fun stopDocking() {
            if (imeTop == null && !probing) return
            place.y = lp.y; if (lp.height > 0) place.h = lp.height
            imeTop = null; probing = false; dockOff = true
        }

        fun shrink() { focus(false); small.value = true; place.small = true; applyPlace(); update() }
        fun expand() { small.value = false; place.small = false; applyPlace(); update() }

        fun moveTo(x: Int, y: Int) { stopDocking(); place.x = x; place.y = y; applyPlace(); update() }
        /**
         * 四隅のどれかをつかんで大きさを変える (1.1.66)。つかんだ角の向かいの角は動かさない。[left] / [upper] は
         * つかんだ角が左 / 上か。s* はつかんだ時点の位置と大きさ、d* は指の動いた量。
         */
        fun resizeFromCorner(left: Boolean, upper: Boolean, sx: Int, sy: Int, sw: Int, sh: Int, dx: Int, dy: Int) {
            stopDocking()
            val (scrW, scrH) = screen(ui)
            val minW = dp(app, 200); val minH = dp(app, 140)
            val right = sx + sw; val bottom = sy + sh
            val w = (if (left) sw - dx else sw + dx).coerceAtMost(if (left) right else scrW - sx).coerceAtLeast(minW)
            val h = (if (upper) sh - dy else sh + dy).coerceAtMost(if (upper) bottom else scrH - sy).coerceAtLeast(minH)
            place.w = w; place.h = h
            place.x = if (left) right - w else sx
            place.y = if (upper) bottom - h else sy
            applyPlace(); update()
        }

        @Composable fun PopupContent() {
            val label by session.label.collectAsState()
            if (small.value) {
                Box(Modifier
                    .onGloballyPositioned { root?.dragArea = it.boundsInRoot().let { r -> RectF(r.left, r.top, r.right, r.bottom) } }
                    .background(ZtsBgCard, RoundedCornerShape(6.dp))
                    .border(1.dp, ZtsGreen, RoundedCornerShape(6.dp))
                    .clickable { expand() }
                    .padding(horizontal = 12.dp, vertical = 6.dp)
                    .widthIn(max = 200.dp)) {
                    Text(label, color = ZtsGreen, fontSize = 12.sp, fontFamily = FontFamily.Monospace,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                return
            }
            val settings by session.settingsFlow.collectAsState()
            val lock by AppLock.state.collectAsState()
            val unlocked = lock == AppLock.State.UNLOCKED
            val ctrlState = remember { mutableStateOf(false) }
            var systemComposing by remember { mutableStateOf("") }
            val composing = remember {
                ComposingState(
                    onCommit = { text -> Broadcast.write(session, text.toByteArray(Charsets.UTF_8)) },
                    onPaste = { text -> Broadcast.paste(session, text) },
                )
            }
            Column(Modifier.fillMaxSize().background(ZtsBgPrimary).border(1.dp, ZtsBorder)) {
                Row(Modifier.fillMaxWidth().height(32.dp).background(ZtsBgCard)
                    .onGloballyPositioned { root?.dragArea = it.boundsInRoot().let { r -> RectF(r.left, r.top, r.right, r.bottom) } },
                    verticalAlignment = Alignment.CenterVertically) {
                    Text(label, Modifier.weight(1f).padding(start = 10.dp), color = ZtsTextPrimary, fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    HeaderButton("—", stringResource(R.string.tab_popup_minimize)) { shrink() }
                    HeaderButton("↩", stringResource(R.string.tab_popup_return)) { returnToTab(app, session.id) }
                }
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    if (unlocked) {
                        TerminalRenderer(session, composingText = systemComposing, modifier = Modifier.fillMaxSize())
                        AndroidView(factory = { ctx ->
                            TerminalInputView(ctx).also { v ->
                                v.session = session; v.imeEnabled = true; input = v
                                // 端末のタップ (TerminalInputView が performClick する)。窓がまだフォーカスを
                                // 得ていなければ、得たところでキーボードを出す ([Root.onWindowFocusChanged])。
                                // 前へ出す途中 ([raise]) なら、付け直した後で出す。
                                v.setOnClickListener {
                                    if (v.hasWindowFocus() && !raisePending) v.requestKeyboard() else keyboardPending = true
                                }
                            }
                        }, update = { v ->
                            v.ctrlSticky = ctrlState.value
                            v.onCtrlConsumed = { ctrlState.value = false }
                            v.onComposingChanged = { systemComposing = it }
                        }, modifier = Modifier.fillMaxSize())
                        // タブと同じスクロールバーと「最新へ」「コピー」。補助キーが無いと右下の角 (大きさを変える所) に
                        // かかるので、その分だけ下を空ける。
                        val keys = settings.specialKeyBar
                        TerminalScrollbar(session = session, matchRows = emptyList(), onSeek = { session.scrollToAbsRow(it) },
                            modifier = Modifier.fillMaxSize().padding(bottom = if (keys) 0.dp else 28.dp))
                        ScrollIndicators(session = session, modifier = Modifier.fillMaxSize())
                    } else Text(stringResource(R.string.lock_prompt_title), Modifier.padding(12.dp), color = ZtsTextSecondary, fontSize = 12.sp)
                }
                if (unlocked && settings.specialKeyBar) {
                    SpecialKeyBar(
                        layoutJson = settings.specialKeyLayoutJson,
                        composing = composing,
                        ctrlState = ctrlState,
                        onBytes = { bytes -> Broadcast.write(session, bytes) },
                        onKey = { key, mods ->
                            Broadcast.writeKey(session) { t -> AndroidKeyMapper.namedKeyBytes(key, mods, t.emulator::cursorKeyBytes) }
                        },
                    )
                }
            }
        }

        @Composable private fun HeaderButton(glyph: String, description: String, onClick: () -> Unit) {
            Box(Modifier.size(width = 40.dp, height = 32.dp).clickable(onClick = onClick).semantics { contentDescription = description },
                contentAlignment = Alignment.Center) {
                Text(glyph, color = ZtsTextSecondary, fontSize = 15.sp)
            }
        }

        /**
         * 窓の根。上の帯 ([dragArea]) をつかむと動かし、四隅 ([cornerAt]・印は無い) をつかむと大きさを変える。
         * どちらも指が動いてから掴む — 押すだけなら中のボタン・補助キー・端末へ届く (右上の角は ↩ と重なる)。
         * 座標は画面の座標 (raw) で測る — 窓が指と一緒に動くので、窓の中の座標では揺れる。
         */
        @SuppressLint("ViewConstructor")
        private inner class Root(context: Context) : FrameLayout(context) {
            var dragArea: RectF? = null
            private val slop = ViewConfiguration.get(context).scaledTouchSlop
            private val cornerSize = dp(app, 28)
            private var mode = 0 // 0 なし, 1 動かす候補, 2 動かす, 3 大きさ, 4 大きさの候補
            private var corner = 0 // つかんだ角: 1 = 左, 2 = 上 (足し合わせ)
            private var downX = 0f; private var downY = 0f
            private var startX = 0; private var startY = 0; private var startW = 0; private var startH = 0

            /** (x, y) が四隅のどれかなら、その角 (1 = 左, 2 = 上 を足したもの)。どれでもなければ -1。 */
            private fun cornerAt(x: Float, y: Float): Int {
                val l = x < cornerSize; val r = x > width - cornerSize
                val t = y < cornerSize; val b = y > height - cornerSize
                return if ((l || r) && (t || b)) (if (l) 1 else 0) + (if (t) 2 else 0) else -1
            }

            private fun moved(ev: MotionEvent) = abs(ev.rawX - downX) > slop || abs(ev.rawY - downY) > slop

            init {
                ViewCompat.setOnApplyWindowInsetsListener(this) { _, insets ->
                    val visible = insets.isVisible(WindowInsetsCompat.Type.ime())
                    val overlap = if (android.os.Build.VERSION.SDK_INT >= 30) insets.getInsets(WindowInsetsCompat.Type.ime()).bottom else 0
                    // 知らせは窓の配置を終える前に届く。位置と高さが新しくなってから測る。
                    post { if (isAttachedToWindow) onIme(visible, overlap) }
                    insets
                }
            }

            override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
                if (ev.actionMasked == MotionEvent.ACTION_OUTSIDE) { focus(false); return true }
                if (ev.actionMasked == MotionEvent.ACTION_DOWN) focus(true)
                val handled = super.dispatchTouchEvent(ev)
                // 前へ出すのは指を離してから (触れている最中に窓を付け直すと、その操作が途切れる)。
                if ((ev.actionMasked == MotionEvent.ACTION_UP || ev.actionMasked == MotionEvent.ACTION_CANCEL) && raisePending)
                    post { raise() }
                return handled
            }

            override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        downX = ev.rawX; downY = ev.rawY
                        // いま映っている位置から (キーボードの上へ寄せている間は [place] と違う)。
                        startX = lp.x; startY = lp.y; startW = place.w; startH = if (lp.height > 0) lp.height else place.h
                        corner = if (small.value) -1 else cornerAt(ev.x, ev.y)
                        mode = when {
                            corner >= 0 -> 4
                            dragArea?.contains(ev.x, ev.y) == true -> 1
                            else -> 0
                        }
                        return false
                    }
                    MotionEvent.ACTION_MOVE -> if ((mode == 1 || mode == 4) && moved(ev)) {
                        mode = if (mode == 1) 2 else 3; return true
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> mode = 0
                }
                return false
            }

            @SuppressLint("ClickableViewAccessibility")
            override fun onTouchEvent(ev: MotionEvent): Boolean {
                if (mode == 0) return super.onTouchEvent(ev)
                // 帯の文字のように押しても何も起きない所から始めると、中の誰も受け取らないので、ここへ直接来る
                // (横取り [onInterceptTouchEvent] は、中の誰かが受け取った後にしか呼ばれない)。1.1.62 はここで
                // 手放していて、帯をつかんで動かせなかった。
                if (mode == 1 || mode == 4) {
                    when (ev.actionMasked) {
                        MotionEvent.ACTION_MOVE -> if (moved(ev)) mode = if (mode == 1) 2 else 3
                        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> mode = 0
                    }
                    if (mode != 2 && mode != 3) return true
                }
                val dx = (ev.rawX - downX).toInt(); val dy = (ev.rawY - downY).toInt()
                when (ev.actionMasked) {
                    MotionEvent.ACTION_MOVE -> if (mode == 2) moveTo(startX + dx, startY + dy)
                        else resizeFromCorner(corner and 1 != 0, corner and 2 != 0, startX, startY, startW, startH, dx, dy)
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> mode = 0
                }
                return true
            }

            override fun dispatchKeyEvent(event: KeyEvent): Boolean {
                if (event.keyCode == KeyEvent.KEYCODE_BACK && focused) {
                    if (event.action == KeyEvent.ACTION_UP) focus(false)
                    return true
                }
                return super.dispatchKeyEvent(event)
            }

            override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
                super.onWindowFocusChanged(hasWindowFocus)
                if (hasWindowFocus && keyboardPending) { keyboardPending = false; input?.requestKeyboard() }
                // 窓の外の操作 (通知を開くなど) でフォーカスを失ったら、受け取りもやめる。付け直し中 ([raise]) は除く。
                if (!hasWindowFocus && focused && isAttachedToWindow && !raisePending) focus(false)
            }
        }
    }
}

/** ポップアップに出しているタブの中身 (元の場所)。「ポップアップで表示中」と「タブに戻す」だけ。 */
@Composable internal fun PoppedOutNotice(id: String, modifier: Modifier = Modifier) {
    Column(modifier.padding(16.dp)) {
        Text(stringResource(R.string.tab_popup_shown), color = ZtsTextSecondary, fontSize = 13.sp)
        TextButton(onClick = { TabPopups.close(id) }) { Text(stringResource(R.string.tab_popup_return)) }
    }
}
