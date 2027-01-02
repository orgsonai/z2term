package com.zerotoship.z2term.ui.terminal.keyboard

/** 動作をキーの上に出す短い表示。編集画面のプレビューと、長押しの表示 ([KeyDef.holdLabel]) が使う。 */
internal fun keyActionLabel(action: KeyAction?): String? = when (action) {
    is KeyAction.Text -> action.text
    is KeyAction.Named -> when (action.key) {
        NamedKey.BACKSPACE -> "⌫"
        NamedKey.ENTER -> "⏎"
        NamedKey.UP -> "↑"
        NamedKey.DOWN -> "↓"
        NamedKey.LEFT -> "←"
        NamedKey.RIGHT -> "→"
        NamedKey.ZENKAKU_HANKAKU -> "半/全"
        NamedKey.HENKAN -> "変換"
        NamedKey.MUHENKAN -> "無変換"
        NamedKey.KATAKANA_HIRAGANA -> "かな"
        NamedKey.EISU -> "英数"
        else -> action.key.id.uppercase()
    }
    is KeyAction.Modifier -> action.mod.id.uppercase()
    is KeyAction.App -> when (action.action) {
        AppAction.NEXT_FACE -> "↻"
        AppAction.PAD_PASTE -> "📋"
        AppAction.PAD_EMOJI -> "😀"
        AppAction.CLOSE_PAD -> "×"
        AppAction.HIDE_KEYBOARD -> "⌄"
        AppAction.SWITCH_IME -> "⌨"
        AppAction.SETTINGS -> "⚙"
        AppAction.IME_CONVERT -> "変換"
        AppAction.IME_DAKUTEN -> "゛"
        AppAction.VOICE_INPUT -> "🎤"
        AppAction.HOLD_LABELS -> "⇄"
    }
    is KeyAction.Chord -> (action.text ?: action.key?.let { keyActionLabel(KeyAction.Named(it)) })?.let { name ->
        (if (ModKey.CTRL in action.mods) "^" else "") + (if (ModKey.ALT in action.mods) "M-" else "") +
            (if (ModKey.SHIFT in action.mods) "⇧" else "") + name
    }
    is KeyAction.Raw -> "0x"
    is KeyAction.Layer -> action.layer
    is KeyAction.Snippet -> action.id
    is KeyAction.Macro -> action.name
    null -> null
}
