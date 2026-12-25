package com.zerotoship.z2term.automation

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.zerotoship.z2term.R
import com.zerotoship.z2term.security.AppLock
import com.zerotoship.z2term.ui.components.ArchiveHeader
import com.zerotoship.z2term.ui.components.ArchiveMoveButton
import com.zerotoship.z2term.ui.components.ArrangeDeleteButton
import com.zerotoship.z2term.ui.components.ArrangeUndoBar
import com.zerotoship.z2term.ui.components.LabelFirstRow
import com.zerotoship.z2term.ui.components.ReorderHandle
import com.zerotoship.z2term.ui.components.ReorderState
import com.zerotoship.z2term.ui.components.ReportArranging
import com.zerotoship.z2term.ui.components.UnderlineTab
import com.zerotoship.z2term.ui.components.rememberReorderState
import com.zerotoship.z2term.ui.components.reorderItem
import com.zerotoship.z2term.ui.settings.HintBox
import com.zerotoship.z2term.ui.settings.PillButton
import com.zerotoship.z2term.ui.settings.ToggleRow
import com.zerotoship.z2term.ui.theme.ZtsBgCard
import com.zerotoship.z2term.ui.theme.ZtsBorder
import com.zerotoship.z2term.ui.theme.ZtsGreen
import com.zerotoship.z2term.ui.theme.ZtsTextPrimary
import com.zerotoship.z2term.ui.theme.ZtsTextSecondary
import kotlinx.coroutines.launch

/**
 * 操作マクロの一覧 (1.2.185)。並べ替え・削除・スイッチ・行の形は、コマンド一覧のほかのタブと同じ部品を使う。
 *
 * ⚠ ここだけの並べ替えやスクロールを作らない。1.2.184 までは View で似せて作っていて、掴み方・消し方・
 * シートの閉じ方が、直すたびに別の所でほかのタブとずれた。
 */
@Composable
internal fun ActionMacrosList(editor: ActionMacrosEditor, scroll: ScrollState) {
    val lock by AppLock.state.collectAsState()
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (lock == AppLock.State.UNLOCKED) MacroList(editor, scroll)
        else {
            Header { if (!editor.embedded) PillButton(stringResource(R.string.action_edit_close)) { editor.leave() } }
            if (lock == AppLock.State.LOCKED)
                PillButton(stringResource(R.string.lock_prompt_title), accent = true) { editor.promptUnlock() }
        }
    }
}

@Composable
private fun Header(actions: @Composable () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = stringResource(R.string.action_macro_title), color = ZtsGreen, fontSize = 18.sp,
            fontWeight = FontWeight.SemiBold, fontFamily = FontFamily.Monospace, modifier = Modifier.weight(1f)
        )
        actions()
    }
}

@Composable
private fun MacroList(editor: ActionMacrosEditor, scroll: ScrollState) {
    val names = editor.names
    val routines = editor.routines
    val archived = editor.archived
    // 並べ替えられるのは、それぞれの区切りの中だけ。
    val main = rememberReorderState(spacing = 10.dp, scrollState = scroll) { editor.saveOrder(it) }
    val stored = rememberReorderState(spacing = 10.dp, scrollState = scroll) { editor.saveOrder(it) }
    val called = rememberReorderState(spacing = 10.dp, scrollState = scroll) { editor.saveOrder(it) }
    val states = listOf(main, stored, called)
    var archiveOpen by rememberSaveable { mutableStateOf(false) }
    // 自分で使うマクロと、マクロから呼ぶ部品 (ルーチン) は別の一覧にする (1.2.185)。
    var showRoutines by rememberSaveable { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    // ✕ はその場で一覧から外すだけ。「完了」か画面を離れたときに本当に消す (ほかのタブと同じ)。
    fun takeRemoved() = editor.deleteRemoved(states.flatMap { it.removals.take() })
    fun setArranging(on: Boolean) {
        if (!on) takeRemoved()
        states.forEach { it.arranging = on }
    }
    DisposableEffect(editor) { onDispose { takeRemoved() } }
    val arranging = main.arranging

    Header {
        if (names.isNotEmpty() || arranging) {
            PillButton(stringResource(if (arranging) R.string.list_reorder_done else R.string.list_edit), accent = arranging) {
                setArranging(!arranging)
            }
        }
        PillButton(stringResource(R.string.action_edit_new), accent = true) { editor.create() }
        if (!editor.embedded) PillButton(stringResource(R.string.action_edit_close)) { editor.leave() }
    }
    val plain = names.filter { it !in routines && it !in archived }
    val put = names.filter { it !in routines && it in archived }
    val parts = names.filter { it in routines }
    LabelFirstRow(Modifier.fillMaxWidth(), gap = 8.dp) {
        listOf(false, true).forEach { part ->
            UnderlineTab(
                label = if (part) stringResource(R.string.action_routines, parts.size) else stringResource(R.string.action_macros, plain.size),
                selected = showRoutines == part,
                onSelect = { if (showRoutines != part) { showRoutines = part; scope.launch { scroll.scrollTo(0) } } }
            )
        }
    }
    RunCard(editor)
    if (!showRoutines) {
        RunSettings(editor)
        // Nothing here runs without it, so the permission stays above the list rather than under it.
        PillButton(stringResource(R.string.action_edit_permission), fill = true) { editor.permission() }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.weight(1f)) { PillButton(stringResource(R.string.action_edit_history), fill = true) { editor.showHistory() } }
            Box(Modifier.weight(1f)) { PillButton(stringResource(R.string.action_edit_refresh), fill = true) { editor.refresh() } }
        }
    }

    // 「編集」中はコマンド一覧を閉じない。戻るは「完了」と同じ (1.2.10)。
    ReportArranging(arranging) { setArranging(false) }
    if (arranging) states.forEach { state -> ArrangeUndoBar(state.removals) { state.undoRemove() } }

    @Composable
    fun Section(state: ReorderState, members: List<String>) {
        state.sync(members)
        state.order.filter { it in members }.forEach { name ->
            // key(name) で行の identity を固定 → 並べ替え中も掴んだ行に指が追従する。
            key(name) {
                MacroRow(name, Modifier.reorderItem(state, name)) {
                    if (arranging) {
                        // しまえるのはマクロだけ。
                        if (name !in routines) ArchiveMoveButton(name in archived) { editor.toggleArchived(name) }
                        ReorderHandle(state, name)
                        ArrangeDeleteButton(onClick = { state.removeLater(name) })
                    } else {
                        RowAction("▶", stringResource(R.string.action_edit_run)) { editor.runSaved(name) }
                        // No glyph for duplicate reads reliably in every font, so it keeps its word.
                        RowAction(stringResource(R.string.action_edit_duplicate), null) { editor.duplicate(name) }
                        RowAction("✎", stringResource(R.string.action_edit_title)) { editor.edit(name) }
                        // ルーチンは直接置かないので、置き場所を選ぶ印も出さない。
                        if (name !in routines) RowAction(stringResource(R.string.action_place), null) { editor.place(name) }
                    }
                }
            }
        }
    }

    if (showRoutines) {
        if (parts.isEmpty()) HintBox(stringResource(R.string.action_edit_routine_desc)) else Section(called, parts)
        return
    }
    if (names.isEmpty()) HintBox(stringResource(R.string.action_edit_empty))
    Section(main, plain)
    // 「編集」中は、空でもしまう先として見せる。
    if (put.isNotEmpty() || arranging && plain.isNotEmpty()) {
        ArchiveHeader(put.size, archiveOpen) { archiveOpen = !archiveOpen }
        if (archiveOpen) Section(stored, put)
    }
    HintBox(stringResource(R.string.action_edit_intro))
}

/** What is running now, and the only way to stop it: one block, never mixed into the list. */
@Composable
private fun RunCard(editor: ActionMacrosEditor) {
    val run = editor.run
    Column(rowFrame(Modifier).padding(horizontal = 10.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(run.text, color = ZtsTextSecondary, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PillButton(stringResource(if (run.paused) R.string.action_macro_resume else R.string.action_macro_pause),
                enabled = run.id != null && run.canPause) { run.id?.let(editor::togglePause) }
            PillButton(stringResource(R.string.action_macro_stop), danger = true, enabled = run.id != null) {
                run.id?.let(editor::stopRun)
            }
        }
    }
}

@Composable
private fun RunSettings(editor: ActionMacrosEditor) {
    val context = LocalContext.current
    @Composable
    fun setting(title: Int, desc: Int, read: () -> Boolean, write: (Boolean) -> Unit) {
        var on by remember(editor.revision) { mutableStateOf(read()) }
        ToggleRow(stringResource(title), stringResource(desc), on) { on = it; write(it) }
    }
    // The run card cannot be reached once the macro brings its target app forward.
    setting(R.string.action_overlay_setting, R.string.action_overlay_setting_desc,
        { ActionRunOverlay.enabled(context) }) { ActionRunOverlay.setEnabled(context, it) }
    // 終わったあとも帯を残すか (1.0.196、既定は閉じる)。残すと「選んで実行」の帯に替わる。
    setting(R.string.action_overlay_keep_setting, R.string.action_overlay_keep_setting_desc,
        { ActionRunOverlay.keepEnabled(context) }) { ActionRunOverlay.setKeepEnabled(context, it) }
    // 途中で止まったときに理由を通知で知らせるか (1.2.142、既定はオン)。
    setting(R.string.action_fail_setting, R.string.action_fail_setting_desc,
        { ActionRunOverlay.failureNoticeEnabled(context) }) { ActionRunOverlay.setFailureNoticeEnabled(context, it) }
    // AI 操作の「操作の軌跡を表示」と同じ描き方で、マクロの指を見せる (1.0.185)。
    setting(R.string.action_trail_setting, R.string.action_trail_setting_desc,
        { ActionRunOverlay.trailEnabled(context) }) { ActionRunOverlay.setTrailEnabled(context, it) }
}

private fun rowFrame(modifier: Modifier): Modifier = modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
    .background(ZtsBgCard).border(1.dp, ZtsBorder, RoundedCornerShape(8.dp))

@Composable
private fun MacroRow(name: String, modifier: Modifier, actions: @Composable () -> Unit) {
    Row(rowFrame(modifier).padding(horizontal = 10.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(name, color = ZtsTextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium, fontFamily = FontFamily.Monospace,
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(vertical = 10.dp))
        actions()
    }
}

/** 行の右端の操作。[description] があれば記号、無ければ言葉。余白はほかのタブの記号と同じ。 */
@Composable
private fun RowAction(label: String, description: String?, onClick: () -> Unit) {
    Box(
        Modifier.clickable(onClick = onClick).padding(horizontal = 8.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(label, color = ZtsTextSecondary, fontSize = if (description == null) 12.sp else 15.sp, fontFamily = FontFamily.Monospace,
            modifier = if (description == null) Modifier else Modifier.semantics { contentDescription = description })
    }
}
