package com.zerotoship.z2term.ui.terminal.keyboard

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * 外付けキーボード用の、**文全体を文節ごとに変換する**状態 (1.2.210)。PC の日本語入力と同じ流れ:
 * 変換キーで文全体が変換された形になり、注目している文節の候補を順に替え、← → で文節を移り、
 * Shift + ← → で文節の区切りを動かす。確定は全文まとめて。
 *
 * 画面のキーボードの変換 ([ComposingState.convert]) は「先頭ブロックだけを、候補バーを見て選ぶ」形で、
 * 打っている場所の文字はかなのまま変わらない。目が打っている場所にある外付けキーボードでは使いにくい。
 *
 * ⚠ 辞書を直接呼ばず [split] と [lookup] を受け取る (Android 無しで試験できるように)。
 *
 * @param reading 変換する読みの全体
 * @param split 読みを文節へ分ける (読み, 表層)。分けられなければ空
 * @param lookup 文節の候補。良いものから。第 2 引数は 1 つ前の文節の表層
 */
class SegmentConversion(
    val reading: String,
    private val split: (String) -> List<Pair<String, String>>,
    private val lookup: (String, String?) -> List<String>,
) {
    data class Segment(val reading: String, val surface: String)

    var segments by mutableStateOf(splitOrWhole(reading))
        private set

    /** 注目している文節の番号。 */
    var focus by mutableStateOf(0)
        private set

    /** 注目している文節の候補。先頭は、注目した時点で出ていた表層。 */
    var candidates by mutableStateOf<List<String>>(emptyList())
        private set

    /** [candidates] のうち、いま選んでいるもの。 */
    var selected by mutableStateOf(0)
        private set

    init { loadCandidates() }

    /** 打っている場所に出す文字列。 */
    val text: String get() = segments.joinToString("") { it.surface }

    /** 注目している文節の、[text] の中での範囲 (終わりは含まない)。 */
    val focusStart: Int get() = segments.take(focus).sumOf { it.surface.length }
    val focusEnd: Int get() = focusStart + segments[focus].surface.length

    /** 候補を [step] だけ進める (負なら戻す)。端まで行ったら反対側へ回る。 */
    fun cycle(step: Int) {
        if (candidates.isNotEmpty()) pick(Math.floorMod(selected + step, candidates.size))
    }

    /** 候補バーで [index] 番目を選んだ。 */
    fun pick(index: Int) {
        val surface = candidates.getOrNull(index) ?: return
        selected = index
        setSurface(surface)
    }

    /** 注目している文節を [surface] にする (F6 のひらがな・F7 のカタカナ)。 */
    fun replaceFocused(surface: String) {
        val at = candidates.indexOf(surface)
        if (at >= 0) pick(at) else {
            candidates = candidates + surface
            pick(candidates.lastIndex)
        }
    }

    /** 注目する文節を移す。端では止まる。 */
    fun moveFocus(step: Int) {
        val next = (focus + step).coerceIn(0, segments.lastIndex)
        if (next == focus) return
        focus = next
        loadCandidates()
    }

    /**
     * 注目している文節の区切りを [step] 文字動かす。前の文節は選んだまま残し、
     * 後ろは残った読みを分け直す。読みの端を越えるときは何もしない。
     */
    fun resize(step: Int) {
        val rest = segments.drop(focus).joinToString("") { it.reading }
        val length = segments[focus].reading.length + step
        if (length !in 1..rest.length) return
        val head = rest.substring(0, length)
        val before = segments.take(focus)
        val surface = lookup(head, before.lastOrNull()?.surface).firstOrNull() ?: head
        val tail = if (length < rest.length) splitOrWhole(rest.substring(length)) else emptyList()
        segments = before + Segment(head, surface) + tail
        loadCandidates()
    }

    private fun setSurface(surface: String) {
        segments = segments.mapIndexed { i, s -> if (i == focus) s.copy(surface = surface) else s }
    }

    private fun loadCandidates() {
        val segment = segments[focus]
        candidates = buildList {
            add(segment.surface)
            addAll(lookup(segment.reading, segments.getOrNull(focus - 1)?.surface))
            add(segment.reading)
            add(hiraganaToKatakana(segment.reading))
        }.distinct()
        selected = 0
    }

    /** ⚠ 分けた結果の読みをつないで元に戻らないときは使わない (打った字が消える・増える)。 */
    private fun splitOrWhole(reading: String): List<Segment> {
        val parts = split(reading).filter { it.first.isNotEmpty() }
        if (parts.joinToString("") { it.first } == reading) return parts.map { Segment(it.first, it.second) }
        return listOf(Segment(reading, lookup(reading, null).firstOrNull() ?: reading))
    }
}
