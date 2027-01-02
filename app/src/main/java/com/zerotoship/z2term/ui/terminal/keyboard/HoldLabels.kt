package com.zerotoship.z2term.ui.terminal.keyboard

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * 普段から長押しの字をキーに出すか (1.2.223・[AppAction.HOLD_LABELS] で切り替える)。
 *
 * 端末のキーボードと OS の入力方法で同じ表示にし、アプリを終えても覚えておく。
 * ⚠ 表示だけ。打ち方 (長押しの要る・要らない) は変えない。
 */
internal object HoldLabels {
    private const val PREFS = "keyboard_view"
    private const val KEY = "hold_labels"
    private var loaded = false

    var shown by mutableStateOf(false)
        private set

    fun load(context: Context) {
        if (loaded) return
        loaded = true
        shown = prefs(context).getBoolean(KEY, false)
    }

    fun toggle(context: Context) {
        load(context)
        shown = !shown
        prefs(context).edit().putBoolean(KEY, shown).apply()
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
