package com.zerotoship.z2term.automation

import android.content.ContextWrapper
import android.os.Bundle
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView

/** Save only the draft, never the activity or its views, across recreation and app lock. */
internal class ActionMacrosState(private var saved: Bundle? = null) {
    var editor: ActionMacrosEditor? = null
        private set

    private fun snapshot(): Bundle = editor?.saveState() ?: saved ?: Bundle()

    fun requestLeave(after: () -> Unit) {
        val current = editor
        if (current == null) after() else current.requestLeave(after)
    }

    fun create(activity: ComponentActivity, onClose: () -> Unit) =
        ActionMacrosEditor(activity, saved, embedded = true, onClose = onClose)

    fun attach(current: ActionMacrosEditor) { editor = current; current.start() }

    fun detach(current: ActionMacrosEditor) {
        if (editor === current) {
            saved = current.saveState()
            editor = null
        }
        current.dispose()
    }

    companion object {
        val saver = Saver<ActionMacrosState, Bundle>(
            save = { it.snapshot() }, restore = { ActionMacrosState(it) }
        )
    }
}

/** コマンド一覧の「画面操作」。 */
@Composable
internal fun ActionMacrosBody(state: ActionMacrosState, scroll: ScrollState, modifier: Modifier = Modifier, onClose: () -> Unit) {
    val context = LocalContext.current
    val activity = remember(context) {
        generateSequence(context) { (it as? ContextWrapper)?.baseContext }
            .filterIsInstance<ComponentActivity>().first()
    }
    val close by rememberUpdatedState(onClose)
    val editor = remember(activity, state) { state.create(activity) { close() } }
    DisposableEffect(editor) {
        state.attach(editor)
        onDispose { state.detach(editor) }
    }
    ActionMacrosContent(editor, scroll, modifier)
}

/**
 * 操作マクロの一覧か編集画面。一覧はほかのタブと同じ部品・同じスクロールで描く (1.2.185)。
 * 編集画面は下端の「やめる / 保存」を固定するため、自分の中で流す View。
 */
@Composable
internal fun ActionMacrosContent(editor: ActionMacrosEditor, scroll: ScrollState, modifier: Modifier = Modifier) {
    if (editor.listMode) {
        Column(
            modifier.verticalScroll(scroll).padding(horizontal = 16.dp).padding(top = 10.dp, bottom = 24.dp)
        ) { ActionMacrosList(editor, scroll) }
    } else {
        AndroidView(
            // 一覧へ戻って開き直すと同じ View をもう一度使う。前の入れ物に付いたままだと足せない。
            factory = { editor.view.also { (it.parent as? ViewGroup)?.removeView(it) } },
            modifier = modifier
        )
    }
}
