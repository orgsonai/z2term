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
import androidx.compose.runtime.Recomposer
import androidx.compose.ui.platform.AndroidUiDispatcher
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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.flow.combine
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
 * - グループごと (1.1.68): タブ欄のグループの長押しメニューから。グループと同じ分け方・比率で枠を並べ、境目を
 *   動かせる (グループそのものの比率が変わる)。触れた枠が打つ先 (z2term の画面で選んでいるタブとは別)。
 *   枠の並べ替え・ブロードキャストの印・枠ごとのログは窓に出さない。GUI タブを含むグループは出さない。
 * - 上の帯: タブ名・— (小さくする)・↩ (タブに戻す)。帯をつかんで動かし、四隅のどれかをつかんで大きさを変える。
 *   小さくするとタブ名だけの細い帯になり、押すと元の大きさに戻る。
 * - 文字入力: 窓は普段フォーカスを取らない (下のアプリを押せる)。窓の中に触れたら取り、端末を押すと
 *   OS のキーボードを出す。窓の外に触れる・戻るキーで手放す (キーボードも閉じる)。フォーカスを持つのは
 *   いつも 1 枚だけ — 別のポップアップに触れたら、それまでの窓は手放す (1.1.65)。そのときキーボードは閉じず、
 *   打つ先だけ移す (1.1.72)。重なっていれば触れた方を前へ出す — 並びだけを変える方法が無いので窓を付け直す。
 *   フォーカスを持った窓を外すと Android がキーボードを閉じるので、フォーカスは付け直した後で取る (1.1.73)。
 * - 補助キーはタブと同じ設定 (`specialKeyBar` と配列) に従い、窓の下端に付く。
 * - キーボードが出ても窓は動かさない (1.1.70・利用者の指定)。1.1.65〜1.1.69 はキーボードのすぐ上へ寄せていたが、
 *   出し入れのたびに窓が瞬間移動した (重なっていないときは下端へ測りに行くので 2 回跳んだ)。隠れたら利用者が動かす。
 */
object TabPopups {
    /** 1 枚で出しているタブの ID。 */
    private val singles = mutableStateListOf<String>()
    /** グループごと出しているグループの ID (1.1.68)。メンバーは [Workspace.groups] をその都度見る。 */
    private val groupsOut = mutableStateListOf<String>()
    /** 窓。キーはタブの ID か、グループなら [GROUP_KEY] + グループの ID。 */
    private val windows = LinkedHashMap<String, Popup>()
    private val places = HashMap<String, Place>()
    private val scope = MainScope()
    private var watch: Job? = null
    /** いちばん手前のポップアップ (最後に出した・前へ出した窓)。 */
    private var top: Popup? = null
    private const val GROUP_KEY = "group:"
    /** 大きさを変える角の、つかめる範囲の一辺 (dp)。1.1.66〜1.1.68 は 28dp で、指で狙うには狭かった (1.1.69)。 */
    private const val CORNER_DP = 48
    /** 画面の外へはみ出した窓でも、つかんで戻せるよう画面に残す幅・高さ (1.2.24)。 */
    private const val KEEP_DP = 64

    /** そのタブがいまポップアップに出ているか (1 枚でも、グループごとでも)。Compose から読むと変化に追従する。 */
    fun isOut(id: String): Boolean =
        id in singles || groupsOut.any { g -> Workspace.groups.group(g)?.members?.contains(id) == true }

    /** そのグループがいまグループごとポップアップに出ているか。 */
    fun isGroupOut(groupId: String): Boolean = groupId in groupsOut

    /** グループごと出せるか: 端末のタブだけのグループ (GUI タブは窓に映さない)。 */
    internal fun canPopGroup(group: TabGroup): Boolean {
        val sessions = SessionManager.sessions.value
        return group.members.isNotEmpty() && group.members.all { id -> sessions.any { it.id == id && it is TerminalSession } }
    }

    private class Place(var x: Int, var y: Int, var w: Int, var h: Int, var small: Boolean = false)

    /** メインスレッドから。許可が無ければ理由を伝えて許可の画面を開く。 */
    fun open(context: Context, session: TerminalSession) {
        if (show(context, session.id, sessionId = session.id, groupId = null)) singles += session.id
    }

    /** グループをグループごと出す (1.1.68)。メンバーを 1 枚で出していたら、その窓は閉じてこちらへまとめる。 */
    internal fun openGroup(context: Context, group: TabGroup) {
        if (!canPopGroup(group)) return
        group.members.filter { it in singles }.forEach { close(it) }
        if (show(context, GROUP_KEY + group.id, sessionId = null, groupId = group.id)) groupsOut += group.id
    }

    private fun show(context: Context, key: String, sessionId: String?, groupId: String?): Boolean {
        val app = context.applicationContext
        if (windows.containsKey(key)) return false
        if (!Settings.canDrawOverlays(app)) {
            Toast.makeText(app, R.string.tab_popup_need_overlay, Toast.LENGTH_LONG).show()
            runCatching {
                app.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + app.packageName))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            return false
        }
        val popup = Popup(app, key, sessionId, groupId, places.getOrPut(key) { defaultPlace(app) })
        try { popup.show() } catch (e: Exception) {
            popup.hide()
            Toast.makeText(app, e.message ?: app.getString(R.string.tab_popup_need_overlay), Toast.LENGTH_LONG).show()
            return false
        }
        windows[key] = popup
        top = popup
        // タブが閉じられた・グループが解かれて、映すものが無くなった窓は閉じる。
        if (watch == null) watch = scope.launch {
            combine(SessionManager.sessions, snapshotFlow { Workspace.groups }) { _, _ -> }.collect {
                windows.filterValues { it.members().isEmpty() }.keys.toList().forEach { close(it) }
            }
        }
        return true
    }

    /** 窓を閉じる。[key] はタブの ID (1 枚のとき) か [GROUP_KEY] + グループの ID。 */
    private fun close(key: String) {
        windows.remove(key)?.let { if (top === it) top = null; it.hide() }
        singles.remove(key)
        if (key.startsWith(GROUP_KEY)) groupsOut.remove(key.removePrefix(GROUP_KEY))
        if (windows.isEmpty()) { watch?.cancel(); watch = null }
    }

    /** タブ [id] を映している窓 (1 枚でもグループでも) を閉じて、タブに戻す。 */
    fun closeFor(id: String) {
        windows.entries.firstOrNull { e -> e.value.members().any { it.id == id } }?.key?.let { close(it) }
    }

    fun closeGroup(groupId: String) = close(GROUP_KEY + groupId)

    /** ポップアップを閉じて、z2term をそのタブ (グループなら最後に打っていた枠) で前に出す。 */
    private fun returnToTab(context: Context, key: String, focus: String?) {
        close(key)
        focus?.let { SessionManager.setActive(it) }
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

    /**
     * 画面の左・右・下で、窓に触れられない幅 (ナビゲーションバー・切り欠き。1.2.32)。
     * [screen] はこれらを含んだ画面全体なので、はみ出した窓の残りがここに入ると指が届かない
     * (3 ボタンのナビゲーションバーの裏へ下げると、残した帯がボタンの裏に隠れて動かせなくなっていた)。
     * Android 10 の [screen] は displayMetrics で、もともとナビゲーションバーを含まないので 0。
     */
    private fun barInsets(context: Context): Triple<Int, Int, Int> {
        if (android.os.Build.VERSION.SDK_INT < 30) return Triple(0, 0, 0)
        val i = context.getSystemService(WindowManager::class.java).currentWindowMetrics.windowInsets
            .getInsetsIgnoringVisibility(android.view.WindowInsets.Type.systemBars() or android.view.WindowInsets.Type.displayCutout())
        return Triple(i.left, i.right, i.bottom)
    }

    private fun dp(context: Context, value: Int) = (value * context.resources.displayMetrics.density + 0.5f).toInt()

    /**
     * 1 枚の窓。タブ 1 枚 ([sessionId]) か、グループ ([groupId]、1.1.68) を映す。ComposeView が要る 3 つの
     * オーナーは自分で持つ (サービスの中の窓なので Activity が無い)。
     */
    private class Popup(
        private val app: Context,
        private val key: String,
        private val sessionId: String?,
        private val groupId: String?,
        private val place: Place,
    ) : LifecycleOwner, ViewModelStoreOwner, SavedStateRegistryOwner {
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
        /** 枠ごとの入力の受け口。打つ先は [activeId] の枠。 */
        private val inputs = HashMap<String, TerminalInputView>()
        private val input: TerminalInputView? get() = activeId.value?.let { inputs[it] }
        /** 窓の中で打つ先の枠 (z2term の画面で選んでいるタブとは別)。 */
        private val activeId = mutableStateOf(sessionId ?: groupId?.let { Workspace.groups.group(it)?.entry() })

        /** いま映しているタブ (端末だけ)。グループならそのときのメンバー。 */
        fun members(): List<TerminalSession> {
            val sessions = SessionManager.sessions.value
            val ids = if (groupId != null) Workspace.groups.group(groupId)?.members.orEmpty() else listOfNotNull(sessionId)
            return ids.mapNotNull { id -> sessions.firstOrNull { it.id == id } as? TerminalSession }
        }

        /** 打つ先。消えていたら最初の枠へ。 */
        private fun activeSession(): TerminalSession? {
            val list = members()
            return list.firstOrNull { it.id == activeId.value } ?: list.firstOrNull()?.also { activeId.value = it.id }
        }
        private var focused = false
        /** フォーカスを取った直後の端末のタップ。窓がフォーカスを得たらキーボードを出す。 */
        private var keyboardPending = false
        private val lp = WindowManager.LayoutParams(0, 0, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or
                // 画面の外へはみ出して置けるように (1.2.24)。無いと Android が画面の中へ押し戻す。
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT).apply {
            gravity = Gravity.TOP or Gravity.START
            // キーボードが出ても窓を動かさない (Android にもずらさせない。1.1.70)。
            // STATE_UNCHANGED: ほかのポップアップからフォーカスが移ってきたとき、Android にキーボードを閉じさせない
            // (既定の UNSPECIFIED だと、移るたびに閉じてから出し直しになる。1.1.72)。
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING or
                WindowManager.LayoutParams.SOFT_INPUT_STATE_UNCHANGED
        }
        /** このタッチが終わったら前へ出す (重なっている別のポップアップより手前へ)。 */
        private var raisePending = false

        /**
         * この窓だけの Recomposer。⚠ Compose が窓ごとに自分で作るもの (window recomposer) は、根の View が窓から
         * 外れた時点で止まり、付け直しても動き出さない。前へ出す ([raise]) と窓を外して付け直すので、1.1.62〜1.1.70 は
         * 2 枚目以降のポップアップに触れると中身の更新・ボタン (↩)・スクロールが止まった (打った文字は、次に別の窓に
         * 触れて作り直されたときにまとめて映った)。こちらで持ち、窓を閉じる ([hide]) まで止めない。
         */
        private var recomposer: Recomposer? = null
        private var recomposeJob: Job? = null

        fun show() {
            saved.performRestore(null)
            registry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
            val clock = AndroidUiDispatcher.CurrentThread
            val rc = Recomposer(clock)
            recomposer = rc
            recomposeJob = CoroutineScope(clock).launch { rc.runRecomposeAndApplyChanges() }
            val view = Root(ui)
            val content = ComposeView(ui).apply {
                setViewTreeLifecycleOwner(this@Popup)
                setViewTreeViewModelStoreOwner(this@Popup)
                setViewTreeSavedStateRegistryOwner(this@Popup)
                setParentCompositionContext(rc)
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
            recomposer?.cancel(); recomposeJob?.cancel()
            recomposer = null; recomposeJob = null
            root = null; compose = null; inputs.clear()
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
            // 左・右・下へは画面の外へはみ出してよい (1.2.24、利用者の要望「画面外には出ずに寄せたい時とか使いにくい」)。
            // ⚠ つかんで戻せるよう、窓の端を [KEEP_DP] だけは画面に残す。上へは出さない (動かす帯が上端にあるので、
            // 上へ出すと帯が隠れて戻せなくなる)。
            // 残す分はナビゲーションバーなどの内側に取る (1.2.32。画面全体で数えると、下へ寄せたとき残りがバーの裏に入った)。
            val (barL, barR, barB) = barInsets(ui)
            val keepW = minOf(w, dp(app, KEEP_DP)); val keepH = minOf(h, dp(app, KEEP_DP))
            place.x = place.x.coerceIn(barL + keepW - w, (sw - barR - keepW).coerceAtLeast(0))
            place.y = place.y.coerceIn(0, (sh - barB - keepH).coerceAtLeast(0))
            lp.x = place.x; lp.y = place.y
        }

        private fun update() { root?.let { runCatching { wm.updateViewLayout(it, lp) } } }

        /** 窓の中に触れたら文字を受け取り、外に触れたら下のアプリへ返す。 */
        /** [hideKeyboard] が false なら、手放してもキーボードは閉じない (別のポップアップへ打つ先を移すとき)。 */
        fun focus(on: Boolean, hideKeyboard: Boolean = true) {
            if (on == focused || (on && small.value)) return
            focused = on
            if (!on) {
                keyboardPending = false
                if (hideKeyboard) root?.let { ui.getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(it.windowToken, 0) }
                lp.flags = lp.flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                update()
            } else {
                // 先に自分を受け取れるようにしてから前の窓を手放す。逆だと間に z2term の本体へフォーカスが移り、
                // キーボードが閉じられる。フォーカスは 1 枚だけ — 前の窓が持ったままだと、Android は手前のそちらへ
                // 文字を渡し続ける。
                lp.flags = lp.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv()
                update()
                windows.values.filter { it !== this }.forEach { it.focus(false, hideKeyboard = false) }
            }
        }

        /** 画面の座標 (raw) が、この窓の中か。 */
        fun containsOnScreen(x: Float, y: Float): Boolean {
            val r = root ?: return false
            val at = IntArray(2).also { r.getLocationOnScreen(it) }
            return x >= at[0] && x < at[0] + r.width && y >= at[1] && y < at[1] + r.height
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
            // ふつうはフォーカスを持たないまま付け直す ([Root.dispatchTouchEvent])。持っていたら (新しく開いた窓の
            // 下にあった等) 入力の相手が一度外れるので、端末を押していたら付け直した後でキーボードを出し直す。
            if (focused && input?.hasWindowFocus() == true) keyboardPending = true
            runCatching { wm.removeViewImmediate(r); wm.addView(r, lp) }
            top = this
            raisePending = false
        }

        fun shrink() { focus(false); small.value = true; place.small = true; applyPlace(); update() }
        fun expand() { small.value = false; place.small = false; applyPlace(); update() }

        fun moveTo(x: Int, y: Int) { place.x = x; place.y = y; applyPlace(); update() }
        /**
         * 四隅のどれかをつかんで大きさを変える (1.1.66)。つかんだ角の向かいの角は動かさない。[left] / [upper] は
         * つかんだ角が左 / 上か。s* はつかんだ時点の位置と大きさ、d* は指の動いた量。
         */
        fun resizeFromCorner(left: Boolean, upper: Boolean, sx: Int, sy: Int, sw: Int, sh: Int, dx: Int, dy: Int) {
            val (scrW, scrH) = screen(ui)
            val minW = dp(app, 200); val minH = dp(app, 140)
            val right = sx + sw; val bottom = sy + sh
            // 画面の端を越えて広げはしないが、もうはみ出している窓 (1.2.24) をつかんだだけで縮めもしない。
            val w = (if (left) sw - dx else sw + dx).coerceAtMost(maxOf(sw, if (left) right else scrW - sx)).coerceAtLeast(minW)
            val h = (if (upper) sh - dy else sh + dy).coerceAtMost(maxOf(sh, if (upper) bottom else scrH - sy)).coerceAtLeast(minH)
            place.w = w; place.h = h
            place.x = if (left) right - w else sx
            place.y = if (upper) bottom - h else sy
            applyPlace(); update()
        }

        @Composable fun PopupContent() {
            val sessions by SessionManager.sessions.collectAsState()
            val group = groupId?.let { Workspace.groups.group(it) }
            val single = sessionId?.let { id -> sessions.firstOrNull { it.id == id } as? TerminalSession }
            val label = if (group != null) group.name else single?.label?.collectAsState()?.value.orEmpty()
            // 打つ先が閉じた・グループを抜けたときは、最初の枠を打つ先として描く (書き換えは触れたときに行う)。
            val shown = members()
            val active = shown.firstOrNull { it.id == activeId.value } ?: shown.firstOrNull() ?: return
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
            val settings by active.settingsFlow.collectAsState()
            val lock by AppLock.state.collectAsState()
            val unlocked = lock == AppLock.State.UNLOCKED
            val ctrlState = remember { mutableStateOf(false) }
            // 補助キーと内蔵の変換は、そのときの打つ先へ送る。
            val composing = remember {
                ComposingState(
                    onCommit = { text -> activeSession()?.let { Broadcast.write(it, text.toByteArray(Charsets.UTF_8)) } },
                    onPaste = { text -> activeSession()?.let { Broadcast.paste(it, text) } },
                )
            }
            val keys = unlocked && settings.specialKeyBar
            Column(Modifier.fillMaxSize().background(ZtsBgPrimary).border(1.dp, ZtsBorder)) {
                Row(Modifier.fillMaxWidth().height(32.dp).background(ZtsBgCard)
                    .onGloballyPositioned { root?.dragArea = it.boundsInRoot().let { r -> RectF(r.left, r.top, r.right, r.bottom) } },
                    verticalAlignment = Alignment.CenterVertically) {
                    Text(label, Modifier.weight(1f).padding(start = 10.dp), color = ZtsTextPrimary, fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    HeaderButton("—", stringResource(R.string.tab_popup_minimize)) { shrink() }
                    HeaderButton("↩", stringResource(R.string.tab_popup_return)) { returnToTab(app, key, active.id) }
                }
                val body = Modifier.weight(1f).fillMaxWidth()
                if (!unlocked) Box(body) {
                    Text(stringResource(R.string.lock_prompt_title), Modifier.padding(12.dp), color = ZtsTextSecondary, fontSize = 12.sp)
                } else if (group == null) Box(body) { Pane(active, active = true, ctrlState, keys, titled = false) }
                else {
                    // グループと同じ分け方と比率。境目を動かすと、グループそのものの比率が変わる (タブに戻しても同じ)。
                    val tree = group.tree()
                    if (tree != null) PaneTree(tree, emptyList(), body, pane = { id, m ->
                        val s = sessions.firstOrNull { it.id == id } as? TerminalSession
                        if (s != null) Box(m) { Pane(s, active = s.id == active.id, ctrlState, keys, titled = true) }
                    }) { path, index, delta -> Workspace.update { it.resizeAt(group.id, path, index, delta) } }
                }
                if (keys) {
                    SpecialKeyBar(
                        layoutJson = settings.specialKeyLayoutJson,
                        fontFamily = rememberTerminalFontFamily(TerminalFontOptions.byId(settings.keyboardFontId)),
                        composing = composing,
                        ctrlState = ctrlState,
                        onBytes = { bytes -> activeSession()?.let { Broadcast.write(it, bytes) } },
                        onKey = { key, mods ->
                            activeSession()?.let { s ->
                                Broadcast.writeKey(s) { t -> AndroidKeyMapper.namedKeyBytes(key, mods, t.emulator::cursorKeyBytes) }
                            }
                        },
                    )
                }
            }
        }

        /**
         * 端末 1 枚ぶん。グループのときは上にタブ名の細い見出しを付け、打つ先を緑の枠で示す。触れた枠が打つ先になる。
         * [keys] が無いと右下の角 (大きさを変える所) にスクロールバーがかかるので、その分だけ下を空ける ([CORNER_DP])。
         */
        @Composable private fun Pane(session: TerminalSession, active: Boolean, ctrlState: MutableState<Boolean>,
                                     keys: Boolean, titled: Boolean) {
            var systemComposing by remember { mutableStateOf<CharSequence>("") }
            Column(Modifier.fillMaxSize().then(if (titled) Modifier.border(if (active) 2.dp else 1.dp, if (active) ZtsGreen else ZtsBorder)
                else Modifier)) {
                if (titled) {
                    val label by session.label.collectAsState()
                    Text(label, Modifier.fillMaxWidth()
                        .background(if (active) ZtsGreen.copy(alpha = 0.18f) else androidx.compose.ui.graphics.Color.Transparent)
                        .clickable { activeId.value = session.id }
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                        color = if (active) ZtsGreen else ZtsTextSecondary, fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    TerminalRenderer(session, composingText = if (active) systemComposing else "", modifier = Modifier.fillMaxSize())
                    AndroidView(factory = { ctx ->
                        TerminalInputView(ctx).also { v ->
                            v.session = session; v.imeEnabled = true; inputs[session.id] = v
                            // 端末のタップ (TerminalInputView が performClick する)。この枠を打つ先にして、窓がまだ
                            // フォーカスを得ていなければ、得たところでキーボードを出す ([Root.onWindowFocusChanged])。
                            // 前へ出す途中 ([raise]) なら、付け直してフォーカスを取った後で出す。
                            v.setOnClickListener {
                                activeId.value = session.id
                                if (v.hasWindowFocus() && !raisePending) v.requestKeyboard() else keyboardPending = true
                            }
                        }
                    }, update = { v ->
                        v.ctrlSticky = active && ctrlState.value
                        v.onCtrlConsumed = { ctrlState.value = false }
                        v.onComposingChanged = { systemComposing = it }
                    }, onRelease = { v -> if (inputs[session.id] === v) inputs.remove(session.id) },
                        modifier = Modifier.fillMaxSize())
                    // タブと同じスクロールバーと「最新へ」「コピー」。
                    TerminalScrollbar(session = session, matchRows = emptyList(), onSeek = { session.scrollToAbsRow(it) },
                        modifier = Modifier.fillMaxSize().padding(bottom = if (keys) 0.dp else CORNER_DP.dp))
                    ScrollIndicators(session = session, modifier = Modifier.fillMaxSize())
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
            private val cornerSize = dp(app, CORNER_DP)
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

            override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
                if (ev.actionMasked == MotionEvent.ACTION_OUTSIDE) {
                    // 別のポップアップに触れたのなら、そちらが打つ先を引き取る (キーボードは閉じない)。
                    if (windows.values.none { it !== this@Popup && it.containsOnScreen(ev.rawX, ev.rawY) }) focus(false)
                    return true
                }
                if (ev.actionMasked == MotionEvent.ACTION_DOWN) {
                    // 重なっていて手前でなければ前へ出す。⚠ フォーカスは付け直した後で取る (1.1.73)。フォーカスを
                    // 持った窓を外すと、Android はキーボードを閉じる (1.1.65〜1.1.71 は触れるたびに閉じて出し直しに
                    // なり、1.1.72 は帯に触れたときだけ前へ出すことで避けていた)。フォーカスを持たないまま付け直し、
                    // その後で前の窓から引き取れば、キーボードを持つ窓は一度も外れない。
                    raisePending = TabPopups.top !== this@Popup &&
                        windows.values.any { it !== this@Popup && it.overlaps(this@Popup) }
                    if (!raisePending) focus(true)
                }
                val handled = super.dispatchTouchEvent(ev)
                // 前へ出すのは指を離してから (触れている最中に窓を付け直すと、その操作が途切れる)。
                if ((ev.actionMasked == MotionEvent.ACTION_UP || ev.actionMasked == MotionEvent.ACTION_CANCEL) && raisePending)
                    post { raise(); if (root != null) focus(true) }
                return handled
            }

            override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        downX = ev.rawX; downY = ev.rawY
                        startX = lp.x; startY = lp.y; startW = place.w; startH = place.h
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
                // ⚠ ここでは出さず、1 拍おいてから出す。Android がこの窓の入力の相手 (served view) を決めるのは
                // onWindowFocusChanged を配り終えた後 (ImeFocusController.onPostWindowFocus)。ここで出すと
                // 「view is not served」で捨てられる。前へ出すとき ([raise]) は窓を作り直すので必ずこの道を通り、
                // 1.1.65〜1.1.69 は 2 枚目以降のポップアップに触れてもキーボードが出ず、打てなかった。
                if (hasWindowFocus && keyboardPending) post {
                    if (keyboardPending && hasWindowFocus()) { keyboardPending = false; input?.requestKeyboard() }
                }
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
        TextButton(onClick = { TabPopups.closeFor(id) }) { Text(stringResource(R.string.tab_popup_return)) }
    }
}
