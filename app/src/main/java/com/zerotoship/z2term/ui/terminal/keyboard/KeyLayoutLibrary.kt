package com.zerotoship.z2term.ui.terminal.keyboard

/**
 * 保存してあるレイアウトの束を触る（0.8.408・段階 2）。
 *
 * ⚠ ここは**純粋な Kotlin**（Android にも `org.json` にも触らない）。束の出し入れは
 * 「消したつもりが別の 1 件も消える」が一番怖いところなので、JVM のテストで固定できる
 * ようにしてある（[KeyLayoutLibraryTest]）。JSON との橋は [KeyLayoutJson]。
 */

/**
 * プリセットを**編集できるテンプレート**にする。
 *
 * ⭐ **`Fixed(1.0)` を [KeyWidth.Auto] へ読み替える。** 0.8.411 以降のプリセットは文字キーを
 * 最初から Auto にしているが、面切替のように「1.0 を明示した機能キー」や旧版プリセットを
 * 複製する場合にも、テンプレートでは均等枠として扱えるようにする。
 *
 * ⚠ **意図して広げた幅はそのまま残す。** ESC / ⌫ の 1.4、`?#` の 0.8、スペースの 2.0 は
 * 「均等 1 枠分の何倍か」であって、均等割りへ戻したいわけではない。読み替えるのは
 * 「均等 1 枠ぶんちょうど」= 1.0 だけ。
 *
 * ⚠ **読み替えるとキーの幅が変わる段は、元の幅のまま残す。** 複製した面は元と同じ見た目で始める。
 * 英字・ローマ字面の最下段は Auto の 1 枠が 1.0 より細いので、面切替の 1.0 を Auto にすると
 * 切替キーが細り、矢印が太っていた。
 */
fun KeyLayout.asTemplate(id: String, name: String): KeyLayout {
    fun templateRows(source: List<KeyRow>): List<KeyRow> = source.map { row ->
        val even = row.copy(slots = row.slots.map { it.copy(width = it.width.toTemplateWidth()) })
        val sameWidths = row.weights().zip(even.weights()).all { (a, b) -> kotlin.math.abs(a - b) < 0.001f }
        if (sameWidths) even else row
    }
    val main = templateRows(rows)
    val symbols = symbolRows?.let(::templateRows)
    return KeyLayout(
        id = id,
        name = name,
        rows = main,
        faceId = faceId,
        styleId = styleId,
        symbolRows = symbols,
        defaultName = name,
        defaultRows = main,
        defaultSymbolRows = symbols,
        holdLabels = holdLabels,
        defaultHoldLabels = holdLabels,
    )
}

/**
 * 内蔵面 ([KeyboardFaceEntry.BUILTIN_IDS]) を、そのまま編集できる配列にする (1.2.62)。
 * id は内蔵面の id、名前は切替キーの表示。「デフォルト」は今の版の内蔵の配列。内蔵面でなければ null。
 * 複製の元 (設定の面の一覧の「複製」) と同じ配列から作る。
 */
fun builtinFaceTemplate(entryId: String): KeyLayout? {
    fun ascii(compact: Boolean) = asciiKeyLayout(compact = compact, hasFaceKey = true, symbols = false, fourWayFlick = !compact)
        .copy(symbolRows = asciiKeyLayout(compact = compact, hasFaceKey = true, symbols = true, fourWayFlick = !compact).rows)
    val source = when (entryId) {
        KeyboardFaceEntry.BUILTIN_KANA_ID -> japaneseKeyLayout()
        KeyboardFaceEntry.BUILTIN_ASCII_ID -> ascii(compact = false)
        KeyboardFaceEntry.BUILTIN_ASCII_SIMPLE_ID -> ascii(compact = true)
        KeyboardFaceEntry.BUILTIN_NUMBER_ID -> numberKeyLayout()
        KeyboardFaceEntry.BUILTIN_ROMAJI_ID -> romajiKeyLayout(hasFaceKey = true)
            .copy(symbolRows = romajiKeyLayout(hasFaceKey = true, symbols = true).rows)
        else -> return null
    }
    val name = if (entryId == KeyboardFaceEntry.BUILTIN_ASCII_SIMPLE_ID) "ABC-S" else KeyboardFace.byId(source.faceId).switchLabel
    return source.withEditorDefaults().asTemplate(id = entryId, name = name)
}

/**
 * 編集してある内蔵面の「デフォルト」を、今の版の内蔵の配列に差し替える。アプリの更新で内蔵の配列が
 * 変わっても、「デフォルトに戻す」で新しい配列になる (編集した中身はそのまま)。内蔵面でなければそのまま。
 */
fun KeyLayout.withBuiltinDefaults(): KeyLayout {
    val template = builtinFaceTemplate(id) ?: return this
    return copy(defaultName = template.defaultName, defaultRows = template.defaultRows, defaultSymbolRows = template.defaultSymbolRows, defaultHoldLabels = template.defaultHoldLabels)
}

/** 名前と配列が「デフォルト」と同じか。内蔵面なら編集を持たず、内蔵の面そのものに戻してよい。 */
fun KeyLayout.matchesDefaults(): Boolean =
    defaultRows != null && KeyLayoutCodec.encode(restoreDefaults()) == KeyLayoutCodec.encode(this)

/** 均等 1 枠ぶんちょうどの固定幅だけを [KeyWidth.Auto] へ戻す。 */
private fun KeyWidth.toTemplateWidth(): KeyWidth = when (this) {
    is KeyWidth.Auto -> KeyWidth.Auto
    // ⚠ 浮動小数の等号は使わない。1.0f は書き出して読み直すと 0.9999999 になり得る。
    is KeyWidth.Fixed -> if (kotlin.math.abs(ratio - 1f) < 0.001f) KeyWidth.Auto else this
}

/**
 * まだ使われていない id を作る。⚠ **id は改名しない**（設定の参照が切れる）ので、
 * 名前とは別に、1 回だけ決めて動かさない値が要る。
 */
fun newKeyLayoutId(existing: List<KeyLayout>, base: String = "layout"): String {
    val used = existing.mapTo(HashSet()) { it.id }
    var n = 1
    while ("$base$n" in used) n++
    return "$base$n"
}

/**
 * 同じ名前が並ばないようにする（`じぶんの英字` → `じぶんの英字 2`）。
 *
 * ⚠ 名前が重なっても壊れはしない（参照は id）が、**一覧で見分けられない**。
 */
fun uniqueKeyLayoutName(existing: List<KeyLayout>, base: String): String {
    val used = existing.mapTo(HashSet()) { it.name }
    if (base !in used) return base
    var n = 2
    while ("$base $n" in used) n++
    return "$base $n"
}

/** 同じ id があれば差し替え、無ければ末尾へ足す。 */
fun List<KeyLayout>.upsertLayout(layout: KeyLayout): List<KeyLayout> {
    val at = indexOfFirst { it.id == layout.id }
    return if (at < 0) this + layout else toMutableList().also { it[at] = layout }
}

/** 名前だけ差し替える。⚠ 見つからなければ**何もしない**（束を壊さない）。 */
fun List<KeyLayout>.renameLayout(id: String, name: String): List<KeyLayout> =
    map { if (it.id == id) it.copy(name = name) else it }

/** 1 件だけ消す。 */
fun List<KeyLayout>.removeLayout(id: String): List<KeyLayout> = filterNot { it.id == id }

/**
 * 1 件消したあと、次に選ぶ id を返す。
 *
 * ⚠ **消した 1 件が選ばれていたときだけ**選び直す。関係ない 1 件を消したのに使っている
 * 配列が変わったら、何が起きたか分からない。戻り先は**既定のプリセット**（空文字）。
 */
fun nextActiveAfterRemove(activeId: String, removedId: String): String =
    if (activeId == removedId) "" else activeId
