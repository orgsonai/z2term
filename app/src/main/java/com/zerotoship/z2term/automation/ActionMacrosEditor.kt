package com.zerotoship.z2term.automation

import android.app.Dialog
import android.content.ClipData
import android.content.ClipboardManager
import android.os.Bundle
import android.text.InputFilter
import android.text.InputType
import android.text.TextUtils
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.*
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.view.doOnLayout
import androidx.core.widget.NestedScrollView
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.zerotoship.z2term.security.AppLock
import kotlinx.coroutines.flow.collect
import com.zerotoship.z2term.R
import com.zerotoship.z2term.edge.AndroidActions
import com.zerotoship.z2term.edge.AppCatalog
import com.zerotoship.z2term.ui.components.launchDetached
import com.zerotoship.z2term.ui.components.mergeSection
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import java.text.DateFormat
import java.util.Date
import java.util.UUID

/**
 * Shared manager for the tools tab and the standalone activity; both use the same draft and store.
 *
 * Its look follows the other command-sheet tabs through [ActionUi] (0.8.603): heading row with the
 * actions on the right, bordered rows with glyph actions, pill buttons, hint boxes and app dialogs.
 */
internal class ActionMacrosEditor(
    private val activity: ComponentActivity,
    savedInstanceState: Bundle?,
    val embedded: Boolean = false,
    private val onClose: () -> Unit
) : ContextThemeWrapper(activity, android.R.style.Theme_DeviceDefault_DayNight) {
    val view = FrameLayout(this)
    /** 編集画面でない (一覧か鍵の案内)。一覧は [ActionMacrosList] が描き、[view] に入るのは編集画面だけ (1.2.185)。 */
    var listMode by mutableStateOf(true)
        private set
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var disposed = false
    var editing = false
        private set
    private var name = ""
    private var originalName: String? = null
    private var baseline: String? = null
    private var initial = ActionEditorDocument.EMPTY
    private var raw = initial
    private var textMode = false
    private var busy = false
    private var unlockPromptShowing = false
    private var unlockFailed = false
    private var stepLine = -1
    private var stepGroup = -1
    private var stepDraft: String? = null
    private var pickRequest: String? = null
    private var pickedScreen: String? = null
    private var stepDialog: Dialog? = null
    var names by mutableStateOf(emptyList<String>())
        private set
    /** 呼び出し専用 (`routine=on`、1.0.203)。一覧では「ルーチン」に分ける。 */
    var routines by mutableStateOf(emptySet<String>())
        private set
    /** アーカイブにしまったマクロ (1.2.182)。一覧では「アーカイブ」に畳む。 */
    var archived by mutableStateOf(emptySet<String>())
        private set
    /** 「ルーチン」の一覧を見ているか、アーカイブを開いているか。編集画面から戻っても変えないよう、ここで持つ (1.2.186)。 */
    var showRoutines by mutableStateOf(false)
    var archiveOpen by mutableStateOf(false)
    /** 一覧を読み直すたびに増える。一覧の外でも変わる設定を読み直す合図。 */
    var revision by mutableStateOf(0)
        private set
    /** いまの実行の表示。[Run.id] は動いている間だけ入る。 */
    data class Run(val text: String = "", val id: String? = null, val paused: Boolean = false, val canPause: Boolean = false)
    var run by mutableStateOf(Run())
        private set
    /** 並び・アーカイブの保存の通し番号。続けて動かしたとき、先の保存の結果で後の並びを戻さない。 */
    private var arrangement = 0
    private var apps = emptyList<AppCatalog.LaunchableApp>()
    private lateinit var body: LinearLayout
    private var statusJob: Job? = null
    private val dialogs = mutableListOf<Dialog>()
    private var scrollView: NestedScrollView? = null
    private var renderedEditing = false
    private var editorScrollY = 0
    private val store get() = ActionRuntime.store(this)

    private val scrollY: Int get() = scrollView?.scrollY ?: 0
    private val observer = LifecycleEventObserver { _, event ->
        when (event) {
            Lifecycle.Event.ON_START -> render()
            Lifecycle.Event.ON_RESUME -> resume()
            Lifecycle.Event.ON_PAUSE -> { statusJob?.cancel(); statusJob = null }
            Lifecycle.Event.ON_STOP -> { unlockFailed = false }
            Lifecycle.Event.ON_DESTROY -> dispose()
            else -> Unit
        }
    }

    init {
        savedInstanceState?.let {
            editorScrollY = it.getInt("editorScrollY")
            showRoutines = it.getBoolean("showRoutines"); archiveOpen = it.getBoolean("archiveOpen")
            editing = it.getBoolean("editing"); name = it.getString("name").orEmpty()
            originalName = it.getString("originalName"); baseline = it.getString("baseline")
            initial = it.getString("initial") ?: ActionEditorDocument.EMPTY
            raw = it.getString("raw") ?: initial; textMode = it.getBoolean("textMode")
            stepLine = it.getInt("stepLine", -1); stepDraft = it.getString("stepDraft")
            stepGroup = it.getInt("stepGroup", -1)
            pickRequest = it.getString("pickRequest"); pickedScreen = it.getString("pickedScreen")
        }
    }

    fun start() {
        render()
        activity.lifecycle.addObserver(observer)
        scope.launch {
            activity.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                AppLock.state.collect { state ->
                    render()
                    if (!embedded && state == AppLock.State.LOCKED && !unlockFailed) promptUnlock()
                    if (state == AppLock.State.UNLOCKED) {
                        restoreStep()
                        if (historyRequested) { historyRequested = false; showHistory() }
                    }
                }
            }
        }
        io({ AppCatalog.launchableApps(this) }) { apps = it }
    }

    /** 実行履歴を、画面が前に出てロックが外れたところで開く (止まったときの通知から、1.2.142)。 */
    fun openHistory() { historyRequested = true }
    private var historyRequested = false

    fun promptUnlock() {
        if (unlockPromptShowing) return
        unlockPromptShowing = true; unlockFailed = false
        AppLock.authenticate(activity, getString(R.string.lock_prompt_title), getString(R.string.lock_prompt_subtitle)) {
            unlockPromptShowing = false
            if (it) AppLock.unlock() else unlockFailed = true
        }
    }
    private fun resume() {
        if (!editing) refresh()
        // The tools UI can be saved and removed while locked. Consume the result only after unlock.
        if (AppLock.state.value == AppLock.State.UNLOCKED) restoreStep()
        statusJob?.cancel()
        statusJob = scope.launch { while (true) { updateStatus(); delay(500) } }
    }

    private fun restoreStep() {
        pickRequest?.let { request ->
            // Returning manually to the editor ends selection too.
            if (ActionCoordinatePicker.isActive(request)) ActionCoordinatePicker.cancel()
            pickRequest = null
            val result = ActionCoordinatePicker.consume(request)
            if (result?.recorded != null) {
                try {
                    var updated = ActionBlockDocument(raw).insert(insertionGroup().start, result.recorded)
                    updated = ActionEditorDocument(updated).withHeader("version", "2")
                    updated = ActionEditorDocument(updated).withHeader("screen", result.screen.toString())
                    val timeout = ActionEditorDocument(updated).header("timeout")?.toLongOrNull() ?: 30L
                    val needed = ((result.durationMs ?: 0) / 1000 + 10).coerceAtMost(300)
                    if (timeout != 0L && needed > timeout) updated = ActionEditorDocument(updated).withHeader("timeout", needed.toString())
                    raw = updated; stepDraft = null; pickedScreen = null; render()
                } catch (e: Exception) { stepDraft = null; failure(e) }
            } else if (result?.selector != null) {
                val words = stepDraft.orEmpty().trim().split(Regex("\\s+"), limit = 3)
                val prefix = if (words.firstOrNull() == "wait-ui" && words.size >= 2) "wait-ui " + words[1]
                    else words.firstOrNull() ?: "click"
                stepDraft = prefix + " " + result.selector
            } else if (result?.points != null && stepDraft.orEmpty().trim().startsWith("drag ")) {
                // 点を順になぞる: 単位と 1 区間の時間は下書きのまま、点だけを取り直したものに替える。
                val words = stepDraft.orEmpty().trim().split(Regex("\\s+"))
                val unit = words.getOrNull(1) ?: "percent"
                fun coordinate(value: Float, extent: Int): String {
                    val converted = if (unit == "percent") value * 100 / (extent - 1).coerceAtLeast(1) else value
                    return java.math.BigDecimal(converted.toString()).setScale(3, java.math.RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()
                }
                val points = result.points.chunked(2).joinToString(" ") { (x, y) ->
                    coordinate(x, result.screen.width) + "," + coordinate(y, result.screen.height)
                }
                // 行末の fling / exact は取り直しても残す。
                val trailing = ActionDefinition.splitTrailing(words)
                val flags = (if (trailing.fling) " fling" else "") + (if (trailing.exact) " exact" else "")
                stepDraft = "drag $unit ${words.getOrNull(2) ?: "100"} $points$flags"; pickedScreen = result.screen.toString()
            } else if (result?.points != null) {
                val words = stepDraft.orEmpty().trim().split(Regex("\\s+")).toMutableList()
                if (words.size >= 2 && (words[0] in listOf("touch", "swipe-path", "swipe-two-path", "pinch-in", "pinch-out", "swipe-two")) && result.paths != null) {
                    val verb = if (result.paths.size == 2) "swipe-two-path" else "swipe-path"
                    stepDraft = verb + " " + words[1] + " " + result.paths.joinToString(" | ") {
                        ActionGesture.encode(ActionGesture.convert(it, "px", words[1], result.screen))
                    }
                    pickedScreen = result.screen.toString()
                } else if (words.size >= 4) {
                    val p = result.points
                    fun coordinate(value: Float, extent: Int): String {
                        val converted = if (words[1] == "percent") value * 100 / (extent - 1).coerceAtLeast(1) else value
                        return java.math.BigDecimal(converted.toString()).setScale(3, java.math.RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()
                    }
                    words[2] = coordinate(p[0], result.screen.width); words[3] = coordinate(p[1], result.screen.height)
                    if (words[0] == "swipe" && ActionDefinition.splitTrailing(words).words.size in 7..8) {
                        words[4] = coordinate(p[2], result.screen.width); words[5] = coordinate(p[3], result.screen.height)
                        result.durationMs?.let { words[6] = it.toString() }
                    }
                    stepDraft = words.joinToString(" "); pickedScreen = result.screen.toString()
                }
            } else {
                if (stepDraft == "@record") stepDraft = null
                message(result?.error ?: getString(R.string.action_pick_cancelled))
            }
        }
        if (editing && stepDraft != null && stepDialog?.isShowing != true) showStep()
    }
    fun saveState(): Bundle = Bundle().also { outState ->
        outState.putBoolean("showRoutines", showRoutines); outState.putBoolean("archiveOpen", archiveOpen)
        outState.putInt("editorScrollY", if (renderedEditing && scrollView?.isLaidOut == true) scrollY else editorScrollY)
        outState.putBoolean("editing", editing); outState.putString("name", name)
        outState.putString("originalName", originalName); outState.putString("baseline", baseline)
        outState.putString("initial", initial); outState.putString("raw", raw); outState.putBoolean("textMode", textMode)
        outState.putInt("stepLine", stepLine); outState.putString("stepDraft", stepDraft)
        outState.putInt("stepGroup", stepGroup)
        outState.putString("pickRequest", pickRequest); outState.putString("pickedScreen", pickedScreen)
    }
    fun dispose() {
        if (disposed) return
        disposed = true
        activity.lifecycle.removeObserver(observer)
        scope.cancel()
        stepDialog?.dismiss(); dialogs.toList().forEach { it.dismiss() }
    }
    private fun showManaged(dialog: Dialog) {
        dialogs += dialog
        dialog.setOnDismissListener { dialogs.remove(dialog) }
        dialog.show()
    }

    private fun <T> io(work: () -> T, complete: (T) -> Unit) {
        scope.launch {
            try { complete(withContext(Dispatchers.IO) { work() }) } catch (e: CancellationException) { throw e } catch (e: Exception) { failure(e) }
        }
    }
    private fun message(text: String) { Toast.makeText(this, text, Toast.LENGTH_LONG).show() }
    private fun failure(error: Exception) = message(if (error is ActionStore.EditConflict)
        getString(R.string.action_edit_conflict) else error.message ?: getString(R.string.action_edit_error))
    private fun dp(value: Int) = ActionUi.dp(this, value)
    private fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    private fun add(view: View, gap: Int = ActionUi.GAP) = ActionUi.add(body, view, gap)
    private fun note(text: Int) = ActionUi.note(this, getString(text))
    private fun pill(label: Int, accent: Boolean = false, danger: Boolean = false, action: () -> Unit) =
        ActionUi.pill(this, getString(label), accent, danger, action).apply {
            // The form view cannot open a document whose block structure does not parse.
            if (label == R.string.action_edit_form && runCatching { ActionBlockDocument(raw) }.isFailure) isEnabled = false
        }
    private class Choice(val label: Int, val accent: Boolean, val run: () -> Unit)
    private fun act(label: Int, accent: Boolean = false, run: () -> Unit) = Choice(label, accent, run)
    /** One line of equal actions, gutter to gutter. */
    private fun pills(vararg actions: Choice) = add(LinearLayout(this).apply {
        actions.forEachIndexed { index, choice ->
            addView(pill(choice.label, choice.accent, action = choice.run), LinearLayout.LayoutParams(0, -1, 1f).apply {
                if (index > 0) leftMargin = dp(8)
            })
        }
    })
    private fun render() {
        if (renderedEditing && scrollView?.isLaidOut == true) editorScrollY = scrollView?.scrollY ?: editorScrollY
        val unlocked = AppLock.state.value == AppLock.State.UNLOCKED
        // A lock screen has no editor scroll position to save over the retained draft.
        renderedEditing = editing && unlocked
        listMode = !renderedEditing
        if (!unlocked) { stepDialog?.dismiss(); dialogs.toList().forEach { it.dismiss() } }
        if (!renderedEditing) {
            view.removeAllViews()
            scrollView = null
            return
        }
        // The body of every command-sheet tab: 16dp sides, 10dp above, 24dp below, 10dp between items.
        body = column().apply { setPadding(dp(ActionUi.GUTTER), dp(10), dp(ActionUi.GUTTER), dp(24)) }
        view.removeAllViews()
        val scroll = object : NestedScrollView(this) {
            // ⚠ In the command sheet this view sits inside Compose, which hands a finger to an embedded View only
            // after the sheet's own drag has seen it. The sheet took every vertical drag, so the editor never
            // scrolled and its lower part stayed out of reach (1.0.105). Claim the finger on touch-down.
            override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
                if (ev.actionMasked == MotionEvent.ACTION_DOWN) parent?.requestDisallowInterceptTouchEvent(true)
                return super.dispatchTouchEvent(ev)
            }
        }.apply {
            isFillViewport = true
            // The sheet cannot be swiped closed while editing, so it must not follow this scroll either.
            isNestedScrollingEnabled = !embedded
            setBackgroundColor(ActionUi.groundColor)
            addView(body)
            scrollView = this
        }
        // 編集中は「やめる / 保存」をスクロールの外 (いちばん下) に固定する。接続先・サーバー・
        // 自動化ルールの編集 (StickyFooter) と同じ並び。保存が上の行に紛れて見つからなかった (1.1.60)。
        view.addView(column().apply {
            addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
            addView(editorFooter(), LinearLayout.LayoutParams(-1, -2))
        }, FrameLayout.LayoutParams(-1, -1))
        // 編集中は下端の「やめる」が閉じる役 (1.1.60)。
        add(ActionUi.heading(this, getString(R.string.action_edit_title), 16f).apply { setPadding(0, dp(4), 0, dp(2)) })
        renderEditor()
        // [view] は一覧から切り替わった後に画面へ付くので、大きさが決まってから元の位置へ戻す。
        scroll.doOnLayout { scroll.scrollTo(0, editorScrollY) }
    }
    /** 編集画面の下端の固定欄 (`StickyFooterSlot` と同じ: 上に区切り線、左にやめる、右に保存)。 */
    private fun editorFooter(): View = column().apply {
        setBackgroundColor(ActionUi.groundColor)
        addView(View(this@ActionMacrosEditor).apply { setBackgroundColor(ActionUi.lineColor) }, LinearLayout.LayoutParams(-1, dp(1)))
        addView(LinearLayout(this@ActionMacrosEditor).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(ActionUi.GUTTER), dp(8), dp(ActionUi.GUTTER), dp(8))
            addView(pill(R.string.action_cancel) { leave() })
            addView(View(this@ActionMacrosEditor), LinearLayout.LayoutParams(0, 0, 1f))
            addView(pill(R.string.action_edit_save, accent = true) { save() })
        }, LinearLayout.LayoutParams(-1, -2))
    }
    /** 枠の中身 (見出しと、一覧・編集画面・鍵の案内のどれか)。 */
    private class Listing(val names: List<String>, val routines: Set<String>, val archived: Set<String>)
    fun refresh() {
        val turn = ++arrangement
        scope.launch {
            // 並べ替え・しまう操作の保存が済んでから読む。先に読むと、いまの並びを古い並びで戻してしまう。
            arrangementJob?.join()
            io({ Listing(store.names(), store.routines(), store.archived()) }) {
                if (turn != arrangement) return@io
                names = it.names; routines = it.routines; archived = it.archived
                revision++
            }
        }
    }
    /** 新しく作る。「ルーチン」の一覧からなら、最初からルーチンにする (1.2.186)。 */
    fun create() = openEditor("", null, if (showRoutines) ActionEditorDocument.EMPTY_ROUTINE else ActionEditorDocument.EMPTY)
    fun edit(savedName: String) = io({ store.readText(savedName) }) { if (!editing) openEditor(savedName, it) }
    fun duplicate(savedName: String) = io({ store.readText(savedName) }) { if (!editing) openEditor("", null, it) }
    fun place(savedName: String) = ActionMacroPlacement.show(this, savedName, ::showManaged)
    fun permission() {
        runCatching { AndroidActions.command(this, listOf("permission")) }.onFailure { message(it.message.orEmpty()) }
    }
    /** Takes the displayed ID, so a late tap cannot stop a replacement run. */
    fun stopRun(id: String) {
        runCatching { ActionRuntime.stop(id) }.onFailure { message(it.message.orEmpty()) }
        updateStatus()
    }
    fun togglePause(id: String) {
        runCatching {
            if (ActionRuntime.status(id).optString("state") == "paused") ActionRuntime.resume(id, background = {
                // Same as Run: the macro continues on the screen behind z2term.
                if (!embedded) com.zerotoship.z2term.MainActivity.moveToBackground()
                activity.moveTaskToBack(true)
            }) else ActionRuntime.pause(id)
        }.onFailure { message(it.message.orEmpty()) }
        updateStatus()
    }
    /** 区切り 1 つぶんの並びを全体の並びへ戻して、すぐ保存する。 */
    fun saveOrder(section: List<String>) {
        val order = mergeSection(names, section)
        names = order
        keepArrangement { store.reorder(order) }
    }
    fun toggleArchived(savedName: String) {
        val value = savedName !in archived
        archived = if (value) archived + savedName else archived - savedName
        keepArrangement { store.setArchived(savedName, value) }
    }
    /** 「編集」で外したものを本当に消す。画面を離れるときにも呼ぶので、この画面の [scope] では走らせない。 */
    fun deleteRemoved(removed: List<String>) {
        if (removed.isEmpty()) return
        val store = store
        launchDetached {
            removed.forEach { runCatching { store.delete(it) } }
            withContext(Dispatchers.Main) { if (!disposed) refresh() }
        }
    }
    /** 並びとアーカイブの保存。頼んだ順に 1 つずつ書く。書けなければ理由を出し、保存されている状態へ戻す。 */
    private fun keepArrangement(write: () -> Unit) {
        val turn = ++arrangement
        val previous = arrangementJob
        arrangementJob = scope.launch {
            previous?.join()
            try { withContext(NonCancellable + Dispatchers.IO) { write() } }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { failure(e); if (turn == arrangement) refresh() }
        }
    }
    private var arrangementJob: Job? = null
    private fun openEditor(savedName: String, saved: String?, source: String = ActionEditorDocument.EMPTY) {
        editorScrollY = 0; renderedEditing = false
        editing = true; name = savedName; originalName = savedName.takeIf { saved != null }
        baseline = saved; initial = saved ?: source; raw = initial; textMode = false
        stepDraft = null; pickedScreen = null; render()
    }
    private fun addControl(branch: Boolean) {
        try {
            raw = ActionEditorDocument(raw).appendControl(branch); textMode = true; render()
        } catch (e: Exception) { message(e.message ?: getString(R.string.action_state_failed)) }
    }
    /** 選んだ行 (選んでいなければカーソルの行) をコメントにする／戻す。選んだ範囲は行ごとに付け直す。 */
    private fun toggleComment(field: android.widget.EditText) {
        val before = field.text.toString()
        val updated = ActionEditorDocument(before).toggleComment(field.selectionStart, field.selectionEnd)
        if (updated == before) return
        // 変わった分だけ前後を残して差し替えるので、取り消しやカーソル位置が全文の置き換えより崩れにくい。
        val head = before.commonPrefixWith(updated).length
        val tail = minOf(before.length, updated.length) - head
        val suffix = before.takeLast(tail).commonSuffixWith(updated.takeLast(tail)).length
        val cursor = field.selectionEnd
        field.text.replace(head, before.length - suffix, updated, head, updated.length - suffix)
        val moved = if (cursor <= head) cursor else cursor + updated.length - before.length
        field.setSelection(moved.coerceIn(0, field.text.length))
    }
    private fun renderEditor() {
        val structure = runCatching { ActionBlockDocument(raw) }
        if (structure.isFailure) textMode = true
        ActionUi.labeled(this, body, getString(R.string.action_edit_name), ActionUi.field(this).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            filters = arrayOf(InputFilter.LengthFilter(64))
            contentDescription = getString(R.string.action_edit_name); setText(name)
            doAfterTextChanged { name = it.toString() }
        })
        pills(act(if (textMode) R.string.action_edit_form else R.string.action_edit_text) { textMode = !textMode; render() },
            act(R.string.action_edit_copy_text) {
                getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(name, raw))
                message(getString(R.string.action_edit_copied))
            })
        val sourceField = if (!textMode) null else ActionUi.field(this, lines = 12).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            filters = arrayOf(InputFilter.LengthFilter(ActionDefinition.MAX_BYTES))
            contentDescription = getString(R.string.action_edit_text)
            setText(raw); doAfterTextChanged { raw = it.toString() }
            ActionSyntaxColors.attach(this)
        }
        if (sourceField != null) pills(
            act(R.string.action_edit_add_repeat) { addControl(false) },
            act(R.string.action_edit_add_branch) { addControl(true) },
            act(R.string.action_edit_toggle_comment) { toggleComment(sourceField) })
        if (!textMode && ActionEditorDocument(raw).hasBlocks) add(note(R.string.action_edit_blocks_hint))
        // A structure error stops the form from opening at all, so it is stated in the danger colour.
        structure.exceptionOrNull()?.let {
            add(ActionUi.note(this, getString(R.string.action_block_invalid, it.message.orEmpty()),
                ActionUi.dangerColor, ActionUi.dangerColor))
        }
        if (sourceField != null) {
            add(sourceField)
        } else {
            val document = ActionEditorDocument(raw)
            add(setting(R.string.action_edit_timeout, document.header("timeout") ?: "30") {
                editHeader("timeout", R.string.action_edit_timeout, document.header("timeout") ?: "30")
            })
            add(setting(R.string.action_edit_screen, document.header("screen") ?: "—") {
                editHeader("screen", R.string.action_edit_screen, document.header("screen") ?: "current")
            })
            val speed = document.header("dragspeed") ?: "1"
            add(setting(R.string.action_drag_speed, "×$speed") {
                val speeds = ActionDefinition.DRAG_SPEEDS
                showManaged(ActionUi.choices(this, getString(R.string.action_drag_speed), speeds.map { "×$it" }) { index ->
                    raw = if (speeds[index] == 1) document.withoutHeader("dragspeed")
                        else document.withHeader("dragspeed", speeds[index].toString())
                    render()
                })
            })
            // 強さを 0〜20 で入れる (0 はなし、on は 5)。
            val human = document.header("human") ?: "off"
            add(setting(R.string.action_edit_human, human) {
                editHeader("human", R.string.action_edit_human, human.takeUnless { it == "off" } ?: "0")
            })
            // 何を揺らすか (1.0.203)。人らしい操作が入っているときだけ意味があるので、そのときだけ出す。
            if (human != "off" && human != "0") {
                val parts = runCatching { ActionHumanize.Parts.parse(document.header("jitter")) }.getOrDefault(ActionHumanize.Parts.ALL)
                add(setting(R.string.action_edit_jitter, jitterLabel(parts)) { editJitter(parts) })
            }
            // 呼び出し専用 (1.0.203)。実行の帯やエッジパネルの選択肢に出さない。
            val routineSwitch = com.zerotoship.z2term.edge.EdgeSettingsUi.switchOf(this, document.header("routine") == "on").apply {
                contentDescription = getString(R.string.action_edit_routine)
                setOnCheckedChangeListener { _, value ->
                    try { raw = ActionEditorDocument(raw).withHeader("routine", if (value) "on" else "off"); render() }
                    catch (e: Exception) { failure(e) }
                }
            }
            add(ActionUi.card(this, vertical = false).apply {
                foreground = ActionUi.pressable(this@ActionMacrosEditor, 8)
                isClickable = true
                setOnClickListener { routineSwitch.toggle() }
                addView(column().apply {
                    addView(ActionUi.label(this@ActionMacrosEditor, getString(R.string.action_edit_routine), 13f))
                    addView(ActionUi.caption(this@ActionMacrosEditor, getString(R.string.action_edit_routine_desc)).apply {
                        setPadding(0, dp(2), 0, 0)
                    })
                }, LinearLayout.LayoutParams(0, -2, 1f))
                addView(routineSwitch, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(8) })
            })
            // 止めた・失敗した・時間切れのときに流すシェルの命令 (1.0.205)。
            val cleanup = document.header("cleanup")
            add(setting(R.string.action_edit_cleanup, cleanup?.takeIf { it.isNotBlank() } ?: "—") {
                editHeader("cleanup", R.string.action_edit_cleanup, cleanup.orEmpty())
            })
            ActionBlockEditor.render(this, body, structure.getOrThrow(),
                edit = { line, source -> stepLine = line; stepGroup = -1; stepDraft = source; pickedScreen = null; showStep() },
                add = { group, source -> stepLine = -1; stepGroup = group; stepDraft = source; pickedScreen = null; showStep() },
                change = { source -> ActionBlockDocument(source); raw = source; render() },
                show = { showManaged(it) }, failure = { failure(it) })
        }
        add(note(R.string.action_edit_save_hint))
    }
    /**
     * A setting whose value is edited in a dialog: name above, current value below, ✎ at the edge.
     * Baking the value into a button's label made the label change length every time it was set.
     */
    private fun setting(label: Int, value: String, action: () -> Unit): View {
        val row = ActionUi.card(this, vertical = false)
        row.setPadding(dp(10), dp(8), dp(2), dp(8))
        row.foreground = ActionUi.pressable(this, 8)
        row.isClickable = true
        row.contentDescription = getString(label) + ": " + value
        row.setOnClickListener { action() }
        row.addView(column().apply {
            addView(ActionUi.caption(this@ActionMacrosEditor, getString(label)))
            addView(ActionUi.label(this@ActionMacrosEditor, value, 13f).apply {
                maxLines = 1; ellipsize = TextUtils.TruncateAt.END
            })
        }, LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(ActionUi.label(this, "✎", 15f, ActionUi.mutedColor).apply { setPadding(dp(8), 0, dp(8), 0) })
        return row
    }
    private fun jitterLabel(parts: ActionHumanize.Parts): String =
        listOfNotNull(getString(R.string.action_jitter_speed).takeIf { parts.speed }, getString(R.string.action_jitter_path).takeIf { parts.path },
            getString(R.string.action_jitter_aim).takeIf { parts.aim }).joinToString(" · ").ifEmpty { getString(R.string.action_jitter_none) }
    /** 速さ・線・到達点を 1 つずつ入り切りする。3 つとも入りなら見出しを書かない (既定と同じ)。 */
    private fun editJitter(initial: ActionHumanize.Parts) {
        var parts = initial
        val content = column()
        fun row(label: Int, detail: Int, checked: Boolean, changed: (Boolean) -> Unit) {
            val switch = com.zerotoship.z2term.edge.EdgeSettingsUi.switchOf(this, checked).apply {
                contentDescription = getString(label)
                setOnCheckedChangeListener { _, value -> changed(value) }
            }
            content.addView(LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(6), 0, dp(6))
                foreground = ActionUi.pressable(this@ActionMacrosEditor, 8)
                isClickable = true
                setOnClickListener { switch.toggle() }
                addView(column().apply {
                    addView(ActionUi.label(this@ActionMacrosEditor, getString(label), 13f))
                    addView(ActionUi.caption(this@ActionMacrosEditor, getString(detail)).apply { setPadding(0, dp(2), 0, 0) })
                }, LinearLayout.LayoutParams(0, -2, 1f))
                addView(switch, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(8) })
            }, LinearLayout.LayoutParams(-1, -2))
        }
        row(R.string.action_jitter_speed, R.string.action_jitter_speed_desc, parts.speed) { parts = parts.copy(speed = it) }
        row(R.string.action_jitter_path, R.string.action_jitter_path_desc, parts.path) { parts = parts.copy(path = it) }
        row(R.string.action_jitter_aim, R.string.action_jitter_aim_desc, parts.aim) { parts = parts.copy(aim = it) }
        content.addView(ActionUi.note(this, getString(R.string.action_jitter_hint)), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        showManaged(ActionUi.modal(this, getString(R.string.action_edit_jitter), content = content, confirm = getString(R.string.action_edit_apply)) { dialog ->
            try {
                raw = if (parts == ActionHumanize.Parts.ALL) ActionEditorDocument(raw).withoutHeader("jitter")
                    else ActionEditorDocument(raw).withHeader("jitter", parts.toString())
                render(); dialog.dismiss()
            } catch (e: Exception) { failure(e) }
        })
    }
    private fun editHeader(key: String, title: Int, initial: String) {
        val field = ActionUi.field(this).apply {
            setText(initial)
            contentDescription = getString(title)
            if (key == "screen") hint = getString(R.string.action_edit_screen_hint)
            if (key == "cleanup") {
                hint = getString(R.string.action_edit_cleanup_example)
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            }
            if (key == "human") {
                hint = getString(R.string.action_edit_human_hint)
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            }
        }
        // 後片付けの命令は、何を流すのかの説明を欄の下に添える。
        val content = if (key != "cleanup") field else column().apply {
            addView(field, LinearLayout.LayoutParams(-1, -2))
            addView(ActionUi.note(this@ActionMacrosEditor, getString(R.string.action_edit_cleanup_hint)),
                LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        }
        showManaged(ActionUi.modal(this, getString(title), content = content, confirm = getString(R.string.action_edit_apply)) { dialog ->
            try {
                raw = if (key == "cleanup" && field.text.isBlank()) ActionEditorDocument(raw).withoutHeader("cleanup")
                    else if (key == "screen" && field.text.isBlank()) ActionEditorDocument(raw).withoutScreen()
                    else ActionEditorDocument(raw).withHeader(key, field.text.toString())
                render(); dialog.dismiss()
            } catch (e: Exception) { failure(e) }
        })
    }
    private fun insertionGroup(): ActionBlockDocument.Group = ActionBlockDocument(raw).let {
        if (stepGroup < 0) it.root else it.group(stepGroup)
    }
    private fun showStep() {
        if (AppLock.state.value != AppLock.State.UNLOCKED) return
        val source = stepDraft ?: return
        if (source == "@record") {
            chooseRecording()
            return
        }
        if (!ActionStepEditor.supports(source)) {
            stepDraft = null; textMode = true; render(); return
        }
        val geometry = runCatching { ActionDefinition.parse(raw, ActionRuntime.screen(this)).screen }.getOrNull()
            ?: ActionRuntime.screen(this)
        stepDialog = ActionStepEditor.show(this, source, geometry, { apps }, macros = { names },
            draft = { stepDraft = it },
            apply = {
                val verb = it.trim().split(Regex("\\s+")).first()
                val sourceLine = it.trimStart()
                val source = if (stepLine < 0 && verb in listOf("repeat", "if", "try")) sourceLine + "\n  wait 800\nend" else sourceLine
                var updated = if (stepLine < 0) ActionBlockDocument(raw).insert(insertionGroup().start, source)
                    else ActionEditorDocument(raw).replace(stepLine, source)
                val tapUi = sourceLine.split(Regex("\\s+")).getOrNull(1) == "ui" && verb == "tap"
                if (tapUi || verb in listOf("call", "repeat", "if", "try", "set", "add", "read-colors", "click", "long-click", "wait-ui", "wait-until", "wait-while", "run-output", "type", "enter", "touch", "swipe-path", "swipe-two-path"))
                    updated = ActionEditorDocument(updated).withHeader("version", "2")
                // 色の条件は画面の点を読むので、座標の手順と同じく画面の寸法が要る。
                val colorCondition = runCatching {
                    val code = ActionDefinition.code(sourceLine)
                    val condition = when {
                        verb == "repeat" -> Regex("\\suntil\\s+(.+)").find(code)?.groupValues?.get(1)
                        verb in ActionDefinition.CONDITION_VERBS -> code.split(Regex("\\s+"), limit = if (verb == "if") 2 else 3).last()
                        else -> null
                    }
                    condition != null && ActionCondition.parse(condition).terms.any { it is ActionCondition.Term.Color }
                }.getOrDefault(false)
                if ((colorCondition || verb == "read-colors") && ActionEditorDocument(updated).header("screen") == null)
                    updated = ActionEditorDocument(updated).withHeader("screen", geometry.toString())
                if (!tapUi && verb in listOf("tap", "long-press", "swipe", "scroll", "double-tap", "pinch-in", "pinch-out", "swipe-two", "touch", "swipe-path", "swipe-two-path", "drag") && ActionEditorDocument(updated).header("screen") == null)
                    updated = ActionEditorDocument(updated).withHeader("screen", geometry.toString())
                pickedScreen?.let { screen -> updated = ActionEditorDocument(updated).withHeader("screen", screen) }
                raw = updated; stepDraft = null; pickedScreen = null; render()
            },
            cancel = { stepDraft = null; pickedScreen = null },
            pickElement = { line ->
                val target = ActionEditorDocument(raw).targetBefore(if (stepLine < 0) insertionGroup().end else stepLine)
                    ?: ActionDefinition.CURRENT_TARGET
                val request = UUID.randomUUID().toString()
                AndroidActions.pickUiElements(request, target)
                ActionCoordinatePicker.returnTo(request, activity)
                stepDraft = line; pickRequest = request
                if (target == ActionDefinition.CURRENT_TARGET) moveBehindForPick(request)
            },
            pick = { line ->
                val document = ActionEditorDocument(raw)
                val screen = ActionRuntime.screen(this)
                val savedScreen = document.header("screen")
                check(savedScreen == null || savedScreen == "current" || savedScreen == screen.toString()) { getString(R.string.action_pick_screen) }
                val request = UUID.randomUUID().toString()
                ActionEditorDocument.singleLine(line)
                // Validate the form values without requiring an execution target in the draft.
                val verb = line.trim().split(Regex("\\s+")).first()
                // drag は点を取る前なので点が足りない。単位と 1 区間の時間だけを確かめる。
                if (verb == "drag") {
                    val words = line.trim().split(Regex("\\s+"))
                    require(words.getOrNull(1) in listOf("px", "percent")) { "Coordinate unit must be px or percent" }
                    require(words.getOrNull(2)?.toLongOrNull() in 20L..1000L) { "Milliseconds per segment must be 20..1000" }
                } else if (verb !in listOf("swipe-path", "swipe-two-path"))
                    ActionDefinition.parse("version=2\nscreen=$screen\ntarget org.example.target\n$line")
                AndroidActions.pickCoordinates(request, verb !in listOf("tap", "long-press", "double-tap"),
                    fingers = if (verb in listOf("pinch-in", "pinch-out", "swipe-two", "swipe-two-path")) 2 else 1,
                    freehand = verb in listOf("swipe-path", "swipe-two-path"), multi = verb == "drag")
                ActionCoordinatePicker.returnTo(request, activity)
                stepDraft = line; pickRequest = request
                moveBehindForPick(request)
            })
    }
    private fun chooseRecording() {
        stepDialog = ActionUi.choices(this, getString(R.string.action_record_title),
            listOf(getString(R.string.action_record_overlay), getString(R.string.action_record_live))) { mode ->
            try {
                val screen = ActionRuntime.screen(this)
                val saved = ActionEditorDocument(raw).header("screen")
                check(saved == null || saved == "current" || saved == screen.toString()) { getString(R.string.action_pick_screen) }
                val request = UUID.randomUUID().toString()
                AndroidActions.recordTouches(request, live = mode == 1)
                ActionCoordinatePicker.returnTo(request, activity)
                pickRequest = request
                moveBehindForPick(request)
            } catch (e: Exception) { stepDraft = null; failure(e) }
        }.apply {
            setOnCancelListener { stepDraft = null }
            show()
        }
    }

    private fun moveBehindForPick(request: String) {
        try {
            // The embedded editor belongs to the tools task; the standalone host has its own.
            if (!embedded) com.zerotoship.z2term.MainActivity.moveToBackground()
            check(activity.moveTaskToBack(true)) { getString(R.string.action_pick_background_failed) }
        } catch (e: Exception) {
            ActionCoordinatePicker.cancel(); ActionCoordinatePicker.consume(request); pickRequest = null
            throw e
        }
    }
    private fun save() {
        if (busy) return
        val savedName = name.trim()
        val source = raw
        val expected = if (savedName == originalName) baseline else null
        val screen = try { ActionRuntime.screen(this) } catch (e: Exception) { failure(e); return }
        busy = true
        scope.launch {
            try {
                val saved = withContext(Dispatchers.IO) { store.saveEdited(savedName, source, screen, expected) }
                originalName = savedName; baseline = saved.text; initial = saved.text
                if (raw == source && name.trim() == savedName) { editing = false; stepDraft = null; refresh() }
                message(getString(R.string.action_edit_saved))
            } catch (e: CancellationException) { throw e } catch (e: Exception) { failure(e) }
            finally { busy = false }
        }
    }
    fun leave() {
        if (!editing) { if (!busy) onClose(); return }
        requestLeave { refresh() }
    }

    /** Tab switches, dismissals and the editor's Back button all protect the same draft. */
    fun requestLeave(after: () -> Unit) {
        if (busy) return
        if (!editing) { after(); return }
        val dirty = raw != initial || (originalName != null && name != originalName) ||
            (originalName == null && (name.isNotEmpty() || raw !in listOf(ActionEditorDocument.EMPTY, ActionEditorDocument.EMPTY_ROUTINE))) || stepDraft != null
        fun closeEditor() {
            editing = false; stepDraft = null; pickedScreen = null
            stepDialog?.dismiss()
            after()
        }
        if (!dirty) closeEditor() else showManaged(ActionUi.modal(this, getString(R.string.edge_discard_title),
            message = getString(R.string.edge_discard_message), confirm = getString(R.string.edge_discard),
            confirmColor = ActionUi.dangerColor, dismiss = getString(R.string.edge_keep_editing)) {
            it.dismiss(); closeEditor()
        })
    }
    fun runSaved(savedName: String) {
        if (busy) return
        busy = true
        try {
            ActionRuntime.start(this, savedName, background = {
                if (!embedded) com.zerotoship.z2term.MainActivity.moveToBackground()
                check(activity.moveTaskToBack(true)) { getString(R.string.action_run_background_failed) }
            })
            updateStatus()
        }
        catch (e: Exception) { failure(e) }
        finally { busy = false }
    }
    private fun updateStatus() {
        val status = ActionRuntime.status()
        val state = status.optString("state")
        val running = state in listOf("queued", "running", "paused")
        run = Run(formatStatus(status), status.optString("id").takeIf { running && it.isNotEmpty() },
            paused = state == "paused", canPause = running && state != "queued")
    }
    private fun formatStatus(status: JSONObject): String {
        val state = when (status.optString("state")) {
            "queued" -> R.string.action_state_queued
            "running", "step", "resumed" -> R.string.action_state_running
            "paused" -> R.string.action_state_paused
            "branch" -> if (status.optString("detail") == "true") R.string.action_branch_true else R.string.action_branch_false
            "completed" -> R.string.action_state_completed
            "cancelled" -> R.string.action_state_cancelled
            "failed" -> R.string.action_state_failed
            "caught" -> R.string.action_state_caught
            "timeout" -> R.string.action_state_timeout
            else -> R.string.action_state_idle
        }
        val result = if (status.has("name") && status.isNull("total")) getString(R.string.action_edit_dynamic_status,
            status.optString("name"), getString(state), status.optInt("step"))
        else if (status.has("name")) getString(R.string.action_edit_status, status.optString("name"),
            getString(state), status.optInt("step"), status.optInt("total")) else getString(state)
        val error = if (status.has("error") && !status.isNull("error")) status.optString("error")
            else if (status.has("detail") && !status.isNull("detail") && status.optString("state") !in listOf("step", "branch")) status.optString("detail") else ""
        val location = if (status.optString("path").isNotEmpty()) "\n" + getString(R.string.action_edit_location,
            status.optString("action_macro"), status.optString("path"), status.optInt("iteration", 1)) else ""
        // 終わった実行だけ、始めてから終わるまでの時間を出す (1.2.178)。前の版の記録には無い。
        val took = if (status.has("elapsed_ms") && status.optString("state") in listOf("completed", "cancelled", "failed", "timeout"))
            "\n" + getString(R.string.action_edit_elapsed, elapsedText(status.optLong("elapsed_ms"))) else ""
        return result + took + location + if (error.isNotEmpty()) "\n" + ActionFailure.describe(this, error) else ""
    }
    private fun elapsedText(ms: Long): String {
        val (hours, minutes, seconds) = ActionElapsed.parts(ms)
        val measures = listOfNotNull(
            hours.takeIf { it > 0 }?.let { android.icu.util.Measure(it, android.icu.util.MeasureUnit.HOUR) },
            minutes.takeIf { hours > 0 || it > 0 }?.let { android.icu.util.Measure(it, android.icu.util.MeasureUnit.MINUTE) },
            android.icu.util.Measure(seconds, android.icu.util.MeasureUnit.SECOND))
        return android.icu.text.MeasureFormat.getInstance(resources.configuration.locales[0], android.icu.text.MeasureFormat.FormatWidth.SHORT)
            .formatMeasures(*measures.toTypedArray())
    }
    fun showHistory() {
        val history = runCatching { JSONArray(ActionRuntime.history(this)) }.getOrElse { message(it.message.orEmpty()); return }
        val records = ActionHistory.overview((0 until history.length()).map { history.getJSONObject(it) },
            { it.optString("id") }, { it.optString("state") })
        val contents = column()
        if (records.isEmpty()) contents.addView(ActionUi.label(this, getString(R.string.action_edit_no_history), 13f, ActionUi.mutedColor))
        records.forEach { record ->
            val entry = column()
            entry.addView(ActionUi.caption(this, DateFormat.getDateTimeInstance().format(Date(record.optLong("time")))))
            entry.addView(ActionUi.label(this, formatStatus(record), 12f).apply { setLineSpacing(dp(2).toFloat(), 1f) },
                LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(2) })
            ActionUi.add(contents, entry)
        }
        showManaged(ActionUi.modal(this, getString(R.string.action_edit_history), content = contents,
            dismiss = getString(android.R.string.ok)))
    }
}
