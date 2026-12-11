package com.zerotoship.z2term.gui

/**
 * GUI タブのタッチ操作 (ジェスチャー) ごとに、何をするかの割り当て (1.1.116・利用者の要望)。
 *
 * ローカル GUI・VNC・RDP・仮想マシン (z2-vm の画面も z2-vnc のタブ) のどれでも、入力は
 * [GuiInputView] 1 か所なので、割り当ても 1 組だけ持つ。
 *
 * ⭐ **組み合わせで考える** (1.1.125・利用者の要望)。ジェスチャーは「押さえたまま ([hold])」と
 * 「動作」の組。押さえたままにしない (単体) ものはそれだけで 1 つ、「タップしたまま」と
 * 「ダブルタップしたまま」は、もう一方の指の動作 ([Hold.seconds]: 叩く・2 回叩く・スワイプ・ピンチ)
 * と組む (1.1.128 から、もう 2 本 / 3 本の指で叩く・動かすも)。2 つの「したまま」は**同じ動作を同じ動きの一覧から**選べる (以前は片方にしか無い動作があり、
 * 設定画面の見出しも種類ごとに分かれていて設定しにくかった)。
 *
 * 保存は `AppSettings.guiGestures` の文字列 1 つ。1 行 1 件の `ジェスチャー id=動き id[:キー]`。
 * **書かれていないジェスチャーは既定** ([GuiGesture.default])。⭐ 既定は 1.1.113 までの動き (ピンチ = 拡大・縮小、
 * 2 本指で動かす = 表示の移動、3 本指で動かす = スクロール、ほかは何もしない) (1.2.5・利用者の決定)。
 * ⛔ 既定を特定の利用者の好みに合わせない: 1.1.129 で利用者が実機で使っている割り当てを既定にしたら、
 * 別の人が使うと動きが変わって困ると分かり戻した。1.1.115〜1.2.4 は片指押さえのドラッグ・右クリックも既定で
 * 有効だった (ゆっくり 2 本目を置くと表示の移動ではなくドラッグになっていた)。好みの割り当ては設定で選ぶ。
 * 「既定に戻す」は空文字を保存するだけで済む。id は 1.1.124 までのものをそのまま使うので、
 * 保存済みの割り当ては読み替えずにそのまま効く。
 */
enum class GuiGesture(
    val id: String,
    val kind: Kind,
    val default: GuiGestureAction,
    /** 先に押さえたままにしておくもの。[Hold.NONE] = 単体の動作。 */
    val hold: Hold = Hold.NONE,
) {
    // --- 単体 ---
    TAP("tap", Kind.TAP, GuiGestureAction(GuiGestureAction.Type.LEFT_CLICK)),
    DOUBLE_TAP("double_tap", Kind.TAP, GuiGestureAction(GuiGestureAction.Type.DOUBLE_CLICK)),
    LONG_PRESS("long_press", Kind.TAP, GuiGestureAction(GuiGestureAction.Type.RIGHT_CLICK)),
    DOUBLE_TAP_DRAG("double_tap_drag", Kind.MOVE_ONE, GuiGestureAction(GuiGestureAction.Type.LEFT_DRAG)),
    TWO_FINGER_TAP("two_finger_tap", Kind.TAP, GuiGestureAction(GuiGestureAction.Type.NONE)),
    THREE_FINGER_TAP("three_finger_tap", Kind.TAP, GuiGestureAction(GuiGestureAction.Type.NONE)),
    /** 4 本指タップ (1.1.119・利用者の要望)。キーボードを出す・Super キーなどを置く枠。 */
    FOUR_FINGER_TAP("four_finger_tap", Kind.TAP, GuiGestureAction(GuiGestureAction.Type.NONE)),
    // 既定は 1.1.113 までと同じ 2 本指 = 拡大と移動・3 本指 = スクロール (1.2.5。1.1.129〜1.2.4 は 2 本指 = スクロール・3 本指 = 何もしない)。
    TWO_FINGER_MOVE("two_finger_move", Kind.MOVE_MANY, GuiGestureAction(GuiGestureAction.Type.ZOOM_PAN)),
    THREE_FINGER_MOVE("three_finger_move", Kind.MOVE_MANY, GuiGestureAction(GuiGestureAction.Type.SCROLL)),
    /**
     * 2 本指の間隔を変える (1.2.28・利用者の要望「押したまま無しでピンチが無い」)。
     * ⛔ 1 本指で動かす (スワイプ) は足さない (利用者の判断)。タッチパッドの使い方ではポインターを動かす唯一の手段なので、
     * 割り当てを変えるとポインターを動かせなくなる (1.1.116 の「1 本指でポインタを動かすのは割り当ての外」)。既定は何もしない = 今までどおり「2 本指で動かす」に含める
     * (既定では拡大と表示の移動)。動きを割り当てたときだけ、間隔の変化が重心の移動より大きければこちらになる。
     */
    PINCH("pinch", Kind.PINCH, GuiGestureAction(GuiGestureAction.Type.NONE)),

    // 2 本指 / 3 本指で左右へ払う (1.1.119・利用者の要望)。払った向きごとに 1 回だけ動く
    // (例: Alt+Tab でウィンドウ切り替え、Alt+Left でブラウザの戻る)。既定は「何もしない」で、
    // そのときは払っても今までどおり上の「動かす」になる。割り当てた向きへ横に払ったときだけ入る。
    // 既定は何もしない (1.2.5。1.1.129〜1.2.4 は右へ = Alt+Left・左へ = Alt+Right)。
    TWO_FINGER_SWIPE_LEFT("two_finger_swipe_left", Kind.TAP, GuiGestureAction(GuiGestureAction.Type.NONE)),
    TWO_FINGER_SWIPE_RIGHT("two_finger_swipe_right", Kind.TAP, GuiGestureAction(GuiGestureAction.Type.NONE)),
    THREE_FINGER_SWIPE_LEFT("three_finger_swipe_left", Kind.TAP, GuiGestureAction(GuiGestureAction.Type.NONE)),
    THREE_FINGER_SWIPE_RIGHT("three_finger_swipe_right", Kind.TAP, GuiGestureAction(GuiGestureAction.Type.NONE)),

    // --- タップしたまま (1 本目を [GuiInputView.holdRingDelayMs] 以上置いてから) + もう一方の指 (1.1.115) ---
    // 1 回叩く・ピンチは 1.1.125 で足した (既定は何もしない = 1.1.124 までと同じ)。
    ANCHOR_TAP("anchor_tap", Kind.TAP, GuiGestureAction(GuiGestureAction.Type.NONE), Hold.TAP),
    // 既定は何もしない (1.2.5。1.1.115〜1.2.4 は 2 回叩く = 右クリック・スワイプ = 左ドラッグ)。押さえたままの操作が
    // どれも何もしないなら片指押さえには入らず、ゆっくり 2 本目を置いても 1.1.113 までと同じ拡大と移動になる (holdUsed)。
    ANCHOR_DOUBLE_TAP("anchor_double_tap", Kind.TAP, GuiGestureAction(GuiGestureAction.Type.NONE), Hold.TAP),
    ANCHOR_SWIPE("anchor_swipe", Kind.MOVE_ONE, GuiGestureAction(GuiGestureAction.Type.NONE), Hold.TAP),
    // もう 2 本 / 3 本の指で叩く・動かす (1.1.128・利用者の要望。例: タップしたまま 2 本指で動かして
    // 拡大・縮小と表示の移動)。ピンチと同じく押さえた指のほかに置く。既定は何もしない。
    ANCHOR_TWO_FINGER_TAP("anchor_two_finger_tap", Kind.TAP, GuiGestureAction(GuiGestureAction.Type.NONE), Hold.TAP),
    ANCHOR_TWO_FINGER_MOVE("anchor_two_finger_move", Kind.MOVE_MANY, GuiGestureAction(GuiGestureAction.Type.NONE), Hold.TAP),
    ANCHOR_PINCH("anchor_pinch", Kind.PINCH, GuiGestureAction(GuiGestureAction.Type.NONE), Hold.TAP),
    ANCHOR_THREE_FINGER_TAP("anchor_three_finger_tap", Kind.TAP, GuiGestureAction(GuiGestureAction.Type.NONE), Hold.TAP),
    ANCHOR_THREE_FINGER_MOVE("anchor_three_finger_move", Kind.MOVE_MANY, GuiGestureAction(GuiGestureAction.Type.NONE), Hold.TAP),

    // --- ダブルタップの 2 回目を押さえたまま + もう一方の指 (1.1.118・利用者の要望) ---
    // 既定はどれも「何もしない」= 1.1.117 までと同じ (2 本指のズーム / パンになる)。
    // どれかに動きを割り当てたときだけ、この操作に入る。2 回叩くは 1.1.125 で足した。
    DT_HOLD_TAP("double_tap_hold_tap", Kind.TAP, GuiGestureAction(GuiGestureAction.Type.NONE), Hold.DOUBLE_TAP),
    DT_HOLD_DOUBLE_TAP("double_tap_hold_double_tap", Kind.TAP, GuiGestureAction(GuiGestureAction.Type.NONE), Hold.DOUBLE_TAP),
    DT_HOLD_SWIPE("double_tap_hold_swipe", Kind.MOVE_ONE, GuiGestureAction(GuiGestureAction.Type.NONE), Hold.DOUBLE_TAP),
    DT_HOLD_TWO_FINGER_TAP("double_tap_hold_two_finger_tap", Kind.TAP, GuiGestureAction(GuiGestureAction.Type.NONE), Hold.DOUBLE_TAP),
    DT_HOLD_TWO_FINGER_MOVE("double_tap_hold_two_finger_move", Kind.MOVE_MANY, GuiGestureAction(GuiGestureAction.Type.NONE), Hold.DOUBLE_TAP),
    DT_HOLD_PINCH("double_tap_hold_pinch", Kind.PINCH, GuiGestureAction(GuiGestureAction.Type.NONE), Hold.DOUBLE_TAP),
    DT_HOLD_THREE_FINGER_TAP("double_tap_hold_three_finger_tap", Kind.TAP, GuiGestureAction(GuiGestureAction.Type.NONE), Hold.DOUBLE_TAP),
    DT_HOLD_THREE_FINGER_MOVE("double_tap_hold_three_finger_move", Kind.MOVE_MANY, GuiGestureAction(GuiGestureAction.Type.NONE), Hold.DOUBLE_TAP);

    /** 先に押さえたままにしておく操作。単体 ([NONE]) か、タップ / ダブルタップしたまま。 */
    enum class Hold {
        NONE, TAP, DOUBLE_TAP;

        /** この「したまま」と組める動作 (設定画面に並べる順)。 */
        val seconds: List<GuiGesture> get() = GuiGesture.entries.filter { it.hold == this }
    }

    /** もう一方の指の動作の種類 (「したまま」の組で、どの動作かを見分ける)。単体では使わない。 */
    val second: Second?
        get() = when (this) {
            ANCHOR_TAP, DT_HOLD_TAP -> Second.TAP
            ANCHOR_DOUBLE_TAP, DT_HOLD_DOUBLE_TAP -> Second.DOUBLE_TAP
            ANCHOR_SWIPE, DT_HOLD_SWIPE -> Second.SWIPE
            ANCHOR_PINCH, DT_HOLD_PINCH -> Second.PINCH
            ANCHOR_TWO_FINGER_TAP, DT_HOLD_TWO_FINGER_TAP -> Second.TWO_FINGER_TAP
            ANCHOR_TWO_FINGER_MOVE, DT_HOLD_TWO_FINGER_MOVE -> Second.TWO_FINGER_MOVE
            ANCHOR_THREE_FINGER_TAP, DT_HOLD_THREE_FINGER_TAP -> Second.THREE_FINGER_TAP
            ANCHOR_THREE_FINGER_MOVE, DT_HOLD_THREE_FINGER_MOVE -> Second.THREE_FINGER_MOVE
            else -> null
        }

    /**
     * もう一方の指の動作。叩く・2 回叩く・スワイプは 1 本、ピンチ・2 本指で叩く / 動かすは 2 本、
     * 3 本指で叩く / 動かすは 3 本 (どれも押さえた指のほかに置く本数)。
     */
    enum class Second { TAP, DOUBLE_TAP, SWIPE, PINCH, TWO_FINGER_TAP, TWO_FINGER_MOVE, THREE_FINGER_TAP, THREE_FINGER_MOVE }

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

    companion object {
        /** 「したまま」と動作の組からジェスチャーを引く。 */
        fun of(hold: Hold, second: Second): GuiGesture = entries.first { it.hold == hold && it.second == second }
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
