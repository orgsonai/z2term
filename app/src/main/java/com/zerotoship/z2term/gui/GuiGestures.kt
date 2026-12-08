package com.zerotoship.z2term.gui

/**
 * GUI タブのタッチ操作 (ジェスチャー) ごとに、何をするかの割り当て (1.1.116・利用者の要望)。
 *
 * ローカル GUI・VNC・RDP・仮想マシン (z2-vm の画面も z2-vnc のタブ) のどれでも、入力は
 * [GuiInputView] 1 か所なので、割り当ても 1 組だけ持つ。
 *
 * 保存は `AppSettings.guiGestures` の文字列 1 つ。1 行 1 件の `ジェスチャー id=動き id[:キー]`。
 * **書かれていないジェスチャーは既定** ([GuiGesture.default]) — 既定 = 1.1.115 までの動き。
 * 「既定に戻す」は空文字を保存するだけで済む。
 */
enum class GuiGesture(val id: String, val kind: Kind, val default: GuiGestureAction) {
    TAP("tap", Kind.TAP, GuiGestureAction(GuiGestureAction.Type.LEFT_CLICK)),
    DOUBLE_TAP("double_tap", Kind.TAP, GuiGestureAction(GuiGestureAction.Type.DOUBLE_CLICK)),
    LONG_PRESS("long_press", Kind.TAP, GuiGestureAction(GuiGestureAction.Type.RIGHT_CLICK)),
    ANCHOR_DOUBLE_TAP("anchor_double_tap", Kind.TAP, GuiGestureAction(GuiGestureAction.Type.RIGHT_CLICK)),
    TWO_FINGER_TAP("two_finger_tap", Kind.TAP, GuiGestureAction(GuiGestureAction.Type.NONE)),
    THREE_FINGER_TAP("three_finger_tap", Kind.TAP, GuiGestureAction(GuiGestureAction.Type.NONE)),
    /** 4 本指タップ (1.1.119・利用者の要望)。キーボードを出す・Super キーなどを置く枠。 */
    FOUR_FINGER_TAP("four_finger_tap", Kind.TAP, GuiGestureAction(GuiGestureAction.Type.NONE)),
    DOUBLE_TAP_DRAG("double_tap_drag", Kind.MOVE_ONE, GuiGestureAction(GuiGestureAction.Type.LEFT_DRAG)),
    ANCHOR_SWIPE("anchor_swipe", Kind.MOVE_ONE, GuiGestureAction(GuiGestureAction.Type.LEFT_DRAG)),
    TWO_FINGER_MOVE("two_finger_move", Kind.MOVE_MANY, GuiGestureAction(GuiGestureAction.Type.ZOOM_PAN)),
    THREE_FINGER_MOVE("three_finger_move", Kind.MOVE_MANY, GuiGestureAction(GuiGestureAction.Type.SCROLL)),

    // 2 本指 / 3 本指で左右へ払う (1.1.119・利用者の要望)。払った向きごとに 1 回だけ動く
    // (例: Alt+Tab でウィンドウ切り替え、Alt+Left でブラウザの戻る)。既定は「何もしない」で、
    // そのときは払っても今までどおり上の「動かす」になる。割り当てた向きへ横に払ったときだけ入る。
    TWO_FINGER_SWIPE_LEFT("two_finger_swipe_left", Kind.TAP, GuiGestureAction(GuiGestureAction.Type.NONE)),
    TWO_FINGER_SWIPE_RIGHT("two_finger_swipe_right", Kind.TAP, GuiGestureAction(GuiGestureAction.Type.NONE)),
    THREE_FINGER_SWIPE_LEFT("three_finger_swipe_left", Kind.TAP, GuiGestureAction(GuiGestureAction.Type.NONE)),
    THREE_FINGER_SWIPE_RIGHT("three_finger_swipe_right", Kind.TAP, GuiGestureAction(GuiGestureAction.Type.NONE)),

    // ダブルタップの 2 回目を押さえたまま、もう一方の指で操作 (1.1.118・利用者の要望)。
    // 既定はどれも「何もしない」= 1.1.117 までと同じ (2 本指のズーム / パンになる)。
    // どれかに動きを割り当てたときだけ、この操作に入る。
    DT_HOLD_TAP("double_tap_hold_tap", Kind.TAP, GuiGestureAction(GuiGestureAction.Type.NONE)),
    DT_HOLD_SWIPE("double_tap_hold_swipe", Kind.MOVE_ONE, GuiGestureAction(GuiGestureAction.Type.NONE)),
    DT_HOLD_PINCH("double_tap_hold_pinch", Kind.PINCH, GuiGestureAction(GuiGestureAction.Type.NONE));

    /** 左右へ払う組か (叩く系の動きを選ぶが、設定画面では「動かす」の見出しに並べる)。 */
    val isSwipe: Boolean
        get() = this == TWO_FINGER_SWIPE_LEFT || this == TWO_FINGER_SWIPE_RIGHT ||
            this == THREE_FINGER_SWIPE_LEFT || this == THREE_FINGER_SWIPE_RIGHT

    /** ダブルタップの 2 回目を押さえたまま操作する組か (設定画面で見出しを分けるため)。 */
    val isDoubleTapHold: Boolean get() = this == DT_HOLD_TAP || this == DT_HOLD_SWIPE || this == DT_HOLD_PINCH

    /** 叩く・押す / 1 本の指で動かす / 複数の指で動かす / 2 本の指の間隔を変える。選べる動きがそれぞれ違う。 */
    enum class Kind(val choices: List<GuiGestureAction.Type>) {
        TAP(listOf(
            GuiGestureAction.Type.LEFT_CLICK, GuiGestureAction.Type.RIGHT_CLICK,
            GuiGestureAction.Type.MIDDLE_CLICK, GuiGestureAction.Type.DOUBLE_CLICK,
            GuiGestureAction.Type.KEY, GuiGestureAction.Type.NONE,
        )),
        MOVE_ONE(listOf(
            GuiGestureAction.Type.LEFT_DRAG, GuiGestureAction.Type.RIGHT_DRAG,
            GuiGestureAction.Type.MIDDLE_DRAG, GuiGestureAction.Type.POINTER_MOVE,
            GuiGestureAction.Type.SCROLL, GuiGestureAction.Type.NONE,
        )),
        MOVE_MANY(listOf(
            GuiGestureAction.Type.ZOOM_PAN, GuiGestureAction.Type.SCROLL, GuiGestureAction.Type.NONE,
        )),
        PINCH(listOf(
            GuiGestureAction.Type.ZOOM, GuiGestureAction.Type.CTRL_SCROLL,
            GuiGestureAction.Type.SCROLL, GuiGestureAction.Type.NONE,
        )),
    }
}

/** 1 つのジェスチャーに割り当てた動き。[key] は [Type.KEY] のときだけ使う (例 `Ctrl+C`)。 */
data class GuiGestureAction(val type: Type, val key: String = "") {
    enum class Type(val id: String) {
        NONE("none"),
        LEFT_CLICK("left_click"),
        RIGHT_CLICK("right_click"),
        MIDDLE_CLICK("middle_click"),
        DOUBLE_CLICK("double_click"),
        KEY("key"),
        LEFT_DRAG("left_drag"),
        RIGHT_DRAG("right_drag"),
        MIDDLE_DRAG("middle_drag"),
        POINTER_MOVE("pointer_move"),
        SCROLL("scroll"),
        ZOOM_PAN("zoom_pan"),
        /** 手元の表示だけを拡大・縮小する (相手には何も送らない)。ピンチ用。 */
        ZOOM("zoom"),
        /** Ctrl を押しながらホイール (相手のアプリ内の拡大・縮小)。ピンチ用。 */
        CTRL_SCROLL("ctrl_scroll"),
    }

    val isNone: Boolean get() = type == Type.NONE
}

/** ジェスチャー → 動きの表。読めない行・そのジェスチャーで選べない動きは既定に戻す。 */
class GuiGestures(private val map: Map<GuiGesture, GuiGestureAction> = emptyMap()) {

    operator fun get(g: GuiGesture): GuiGestureAction = map[g] ?: g.default

    fun with(g: GuiGesture, a: GuiGestureAction): GuiGestures =
        GuiGestures(if (a == g.default) map - g else map + (g to a))

    /** 既定と違うものだけを書く (既定を変えても、触っていない行はその新しい既定に従う)。 */
    fun encode(): String = map.entries.joinToString("\n") { (g, a) ->
        if (a.type == GuiGestureAction.Type.KEY) "${g.id}=${a.type.id}:${a.key}" else "${g.id}=${a.type.id}"
    }

    companion object {
        fun decode(text: String): GuiGestures {
            val out = HashMap<GuiGesture, GuiGestureAction>()
            for (line in text.lineSequence()) {
                val eq = line.indexOf('=')
                if (eq <= 0) continue
                val g = GuiGesture.entries.firstOrNull { it.id == line.substring(0, eq).trim() } ?: continue
                val rest = line.substring(eq + 1).trim()
                val colon = rest.indexOf(':')
                val typeId = if (colon >= 0) rest.substring(0, colon) else rest
                val type = GuiGestureAction.Type.entries.firstOrNull { it.id == typeId } ?: continue
                if (type !in g.kind.choices) continue
                val key = if (colon >= 0) rest.substring(colon + 1).trim() else ""
                if (type == GuiGestureAction.Type.KEY && GuiKeyCombo.parse(key) == null) continue
                out[g] = GuiGestureAction(type, key)
            }
            return GuiGestures(out)
        }
    }
}

/**
 * `Ctrl+Shift+T` のような書き方のキー組み合わせ。修飾キーを押したまま最後のキーを 1 回押す。
 *
 *  - 修飾: Ctrl / Shift / Alt / Super (Win・Meta も Super)。修飾だけ (`Super`) も可 = それを 1 回押す
 *  - 最後のキー: 1 文字 (英字は小文字の keysym で送る。大文字は `Shift+A` と書く) か、名前
 *    (Enter, Escape, Tab, Space, BackSpace, Delete, Insert, Home, End, PageUp, PageDown,
 *     Up, Down, Left, Right, F1〜F12)。大文字・小文字は問わない
 */
class GuiKeyCombo private constructor(private val modifiers: List<Int>, private val keysym: Int) {

    fun send(client: RemoteDesktopClient) {
        val held = ArrayList<Int>(modifiers.size)
        try {
            for (m in modifiers) { client.sendKeyEvent(m, down = true); held.add(m) }
            if (keysym != 0) client.tapKey(keysym)
        } finally {
            for (m in held.asReversed()) client.sendKeyEvent(m, down = false)
        }
    }

    companion object {
        private val MODIFIERS = mapOf(
            "ctrl" to GuiKeyMapper.XK_Control_L, "control" to GuiKeyMapper.XK_Control_L,
            "shift" to GuiKeyMapper.XK_Shift_L,
            "alt" to GuiKeyMapper.XK_Alt_L,
            "super" to GuiKeyMapper.XK_Super_L, "win" to GuiKeyMapper.XK_Super_L,
            "meta" to GuiKeyMapper.XK_Super_L,
        )
        private val NAMED = mapOf(
            "enter" to GuiKeyMapper.XK_Return, "return" to GuiKeyMapper.XK_Return,
            "escape" to GuiKeyMapper.XK_Escape, "esc" to GuiKeyMapper.XK_Escape,
            "tab" to GuiKeyMapper.XK_Tab, "space" to 0x20,
            "backspace" to GuiKeyMapper.XK_BackSpace, "bs" to GuiKeyMapper.XK_BackSpace,
            "delete" to GuiKeyMapper.XK_Delete, "del" to GuiKeyMapper.XK_Delete,
            "insert" to GuiKeyMapper.XK_Insert, "ins" to GuiKeyMapper.XK_Insert,
            "home" to GuiKeyMapper.XK_Home, "end" to GuiKeyMapper.XK_End,
            "pageup" to GuiKeyMapper.XK_Page_Up, "pgup" to GuiKeyMapper.XK_Page_Up,
            "pagedown" to GuiKeyMapper.XK_Page_Down, "pgdn" to GuiKeyMapper.XK_Page_Down,
            "up" to GuiKeyMapper.XK_Up, "down" to GuiKeyMapper.XK_Down,
            "left" to GuiKeyMapper.XK_Left, "right" to GuiKeyMapper.XK_Right,
        )

        /** 読めなければ null。設定画面の入力チェックと、保存値の読み込みの両方で使う。 */
        fun parse(spec: String): GuiKeyCombo? {
            // "+" 自体を最後のキーにできるよう、末尾の "++" は "+" キーとして扱う。
            val s = spec.trim()
            if (s.isEmpty()) return null
            val tokens = if (s.endsWith("++")) s.dropLast(2).split('+') + "+" else s.split('+')
            val parts = tokens.map { it.trim() }.filter { it.isNotEmpty() }
            if (parts.isEmpty()) return null
            val mods = ArrayList<Int>()
            for (p in parts.dropLast(1)) mods += MODIFIERS[p.lowercase()] ?: return null
            val last = parts.last()
            MODIFIERS[last.lowercase()]?.let { m ->
                // 修飾だけ: 最後の修飾を「押す」キーとして送る (Super 単独でメニューを開く等)。
                if (m in mods) return null
                return GuiKeyCombo(mods, m)
            }
            val ks = NAMED[last.lowercase()] ?: fKey(last) ?: singleChar(last) ?: return null
            return GuiKeyCombo(mods, ks)
        }

        private fun fKey(t: String): Int? {
            if (t.length < 2 || !(t[0] == 'f' || t[0] == 'F')) return null
            val n = t.substring(1).toIntOrNull() ?: return null
            return if (n in 1..12) GuiKeyMapper.XK_F1 + (n - 1) else null
        }

        private fun singleChar(t: String): Int? {
            if (t.codePointCount(0, t.length) != 1) return null
            val cp = t.codePointAt(0)
            val lower = if (cp in 'A'.code..'Z'.code) cp + 0x20 else cp
            return GuiKeyMapper.keysymForCodePoint(lower).takeIf { it != 0 }
        }
    }
}
