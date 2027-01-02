package com.zerotoship.z2term.ui.terminal.keyboard

/**
 * 両端の列の幅。内蔵面は「端 [JP_EDGE_WEIGHT] : 中央 1」で描くが、[KeyWidth.Fixed] は
 * 「均等 1 枠分の何倍か」なので、そのまま入れると中央 3 列 (Auto) が広がって端が細くなる。
 * 5 枠の段で同じ比になる値へ直す。
 */
private const val EDGE_WIDTH = 5f * JP_EDGE_WEIGHT / (3f + 2f * JP_EDGE_WEIGHT)

/**
 * GUI / JSON エディタへ渡せる、日本語 12 キー面の既定配列。
 * ⚠ 字の大きさ・色・幅は内蔵の描画 ([JapaneseFlickKeyboard] / [NumberKeyboard]) と揃える。
 * 片方だけ変えると、複製した面が元と違う見た目になる。
 */
fun japaneseKeyLayout(): KeyLayout = KeyLayout(
    id = "builtin_kana",
    name = "Japanese",
    faceId = KeyboardFace.KANA.id,
    rows = listOf(
        row(
            keySlot(
                KeyDef(
                    label = "ESC",
                    bindings = mapOf(
                        KeyGesture.TAP to listOf(KeyAction.Named(NamedKey.ESC)),
                        KeyGesture.UP to listOf(KeyAction.App(AppAction.PAD_PASTE)),
                        KeyGesture.DOWN to listOf(KeyAction.App(AppAction.PAD_EMOJI)),
                    ),
                    flickOnRelease = false,
                    labelScale = 0.7f,
                ),
                EDGE_WIDTH,
            ),
            kana("あ", "い", "う", "え", "お"),
            kana("か", "き", "く", "け", "こ"),
            kana("さ", "し", "す", "せ", "そ"),
            keySlot(backspace(), EDGE_WIDTH),
        ),
        row(
            splitSlot(NamedKey.LEFT, "◀", NamedKey.DOWN, "▼", EDGE_WIDTH),
            kana("た", "ち", "つ", "て", "と"),
            kana("な", "に", "ぬ", "ね", "の"),
            kana("は", "ひ", "ふ", "へ", "ほ"),
            splitSlot(NamedKey.RIGHT, "▶", NamedKey.UP, "▲", EDGE_WIDTH),
        ),
        row(
            keySlot(textKey("␣", " ", repeatable = true, fontRole = KeyFontRole.NORMAL), EDGE_WIDTH),
            kana("ま", "み", "む", "め", "も"),
            kana("や", "「", "ゆ", "」", "よ"),
            kana("ら", "り", "る", "れ", "ろ"),
            keySlot(appKey("変換", AppAction.IME_CONVERT, labelScale = 0.65f), EDGE_WIDTH),
        ),
        row(
            keySlot(appKey("", AppAction.NEXT_FACE, labelScale = 0.7f, highlighted = true), EDGE_WIDTH),
            keySlot(appKey("小゛゜", AppAction.IME_DAKUTEN, labelScale = 0.6f)),
            kana("わ", "を", "ん", "ー", "〜"),
            kana("、", "。", "？", "！", "…"),
            keySlot(KeyDef.enter(), EDGE_WIDTH),
        ),
    ),
)

/** GUI / JSON エディタへ渡せる、数字 12 キー面の既定配列。 */
fun numberKeyLayout(): KeyLayout = KeyLayout(
    id = "builtin_number",
    name = "Number",
    faceId = KeyboardFace.NUMBER.id,
    rows = listOf(
        row(
            keySlot(
                KeyDef(
                    label = "ESC",
                    bindings = mapOf(
                        KeyGesture.TAP to listOf(KeyAction.Named(NamedKey.ESC)),
                        KeyGesture.UP to listOf(KeyAction.App(AppAction.PAD_PASTE)),
                        KeyGesture.DOWN to listOf(KeyAction.App(AppAction.PAD_EMOJI)),
                    ),
                    flickOnRelease = false,
                    labelScale = 0.7f,
                ),
                EDGE_WIDTH,
            ),
            keySlot(textKey("1", "1", repeatable = true)),
            keySlot(textKey("2", "2", repeatable = true)),
            keySlot(textKey("3", "3", repeatable = true)),
            keySlot(backspace(), EDGE_WIDTH),
        ),
        row(
            splitSlot(NamedKey.LEFT, "◀", NamedKey.DOWN, "▼", EDGE_WIDTH),
            keySlot(textKey("4", "4", repeatable = true)),
            keySlot(textKey("5", "5", repeatable = true)),
            keySlot(textKey("6", "6", repeatable = true)),
            splitSlot(NamedKey.RIGHT, "▶", NamedKey.UP, "▲", EDGE_WIDTH),
        ),
        row(
            keySlot(textKey("␣", " ", repeatable = true, fontRole = KeyFontRole.NORMAL), EDGE_WIDTH),
            keySlot(textKey("7", "7", repeatable = true)),
            keySlot(textKey("8", "8", repeatable = true)),
            keySlot(textKey("9", "9", repeatable = true)),
            KeySlot(
                content = SlotContent.Split(
                    SplitDir.VERTICAL,
                    listOf(
                        SlotPart(SlotContent.Single(textKey("-", "-", repeatable = true, fontRole = KeyFontRole.NORMAL))),
                        SlotPart(SlotContent.Single(textKey("/", "/", repeatable = true, fontRole = KeyFontRole.NORMAL))),
                    ),
                ),
                width = KeyWidth.Fixed(EDGE_WIDTH),
            ),
        ),
        row(
            keySlot(appKey("", AppAction.NEXT_FACE, labelScale = 0.7f, highlighted = true), EDGE_WIDTH),
            keySlot(textKey(".", ".", repeatable = true)),
            keySlot(textKey("0", "0", repeatable = true)),
            keySlot(textKey(":", ":", repeatable = true)),
            keySlot(KeyDef.enter(), EDGE_WIDTH),
        ),
    ),
)

private fun row(vararg slots: KeySlot) = KeyRow(slots.toList())

private fun keySlot(key: KeyDef, width: Float? = null) = KeySlot(
    content = SlotContent.Single(key),
    width = width?.let { KeyWidth.Fixed(it) } ?: KeyWidth.Auto,
)

private fun splitSlot(first: NamedKey, firstLabel: String, second: NamedKey, secondLabel: String, width: Float) =
    KeySlot(
        content = SlotContent.Split(
            SplitDir.VERTICAL,
            listOf(
                SlotPart(SlotContent.Single(namedKey(firstLabel, first, repeatable = true))),
                SlotPart(SlotContent.Single(namedKey(secondLabel, second, repeatable = true))),
            ),
        ),
        width = KeyWidth.Fixed(width),
    )

private fun kana(tap: String, left: String, up: String, right: String, down: String) = keySlot(
    KeyDef(
        label = tap,
        bindings = linkedMapOf(
            KeyGesture.TAP to listOf(KeyAction.Text(tap)),
            KeyGesture.LEFT to listOf(KeyAction.Text(left)),
            KeyGesture.UP to listOf(KeyAction.Text(up)),
            KeyGesture.RIGHT to listOf(KeyAction.Text(right)),
            KeyGesture.DOWN to listOf(KeyAction.Text(down)),
        ),
        hintGestures = KeyGesture.FLICKS.toSet(),
    ),
)

private fun textKey(
    label: String,
    send: String,
    repeatable: Boolean = false,
    fontRole: KeyFontRole = KeyFontRole.MAIN,
) = KeyDef.text(label, send).copy(repeatable = repeatable, fontRole = fontRole)

private fun namedKey(label: String, named: NamedKey, repeatable: Boolean = false) =
    KeyDef.named(label, named, repeatable = repeatable)

private fun appKey(label: String, action: AppAction, labelScale: Float, highlighted: Boolean = false) = KeyDef(
    label = label,
    bindings = mapOf(KeyGesture.TAP to listOf(KeyAction.App(action))),
    labelScale = labelScale,
    highlighted = highlighted,
)

private fun backspace() = KeyDef(
    label = "⌫",
    bindings = mapOf(
        KeyGesture.TAP to listOf(KeyAction.Named(NamedKey.BACKSPACE)),
        KeyGesture.LEFT to listOf(KeyAction.Chord(setOf(ModKey.CTRL), text = "w")),
        KeyGesture.RIGHT to listOf(KeyAction.Chord(setOf(ModKey.CTRL), text = "u")),
    ),
    repeatable = true,
    repeatInitialMs = 500,
    repeatIntervalMs = 60,
    flickOnRelease = false,
)
