package com.zerotoship.z2term.automation

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * 操作マクロの実行履歴 (古い順)。始まりと終わりは、途中の記録 (手順・分岐など) と別の枠で数える (1.2.179)。
 * 1 つの枠だと、手順の多いマクロを 1 回動かしただけで、前の実行の記録がすべて押し出される。
 */
internal class ActionHistory {
    private class Entry(val text: String, val ends: Boolean)
    private val entries = ArrayList<Entry>()
    private var ends = 0

    val lines: List<String> get() = entries.map { it.text }

    fun add(state: String, text: String) {
        val end = state in ENDS
        entries += Entry(text, end)
        if (end) ends++
        if (end && ends > MAX_ENDS) { drop(true); ends-- }
        else if (!end && entries.size - ends > MAX_DETAILS) drop(false)
    }
    private fun drop(end: Boolean) { entries.removeAt(entries.indexOfFirst { it.ends == end }) }

    companion object {
        private val FINISHED = setOf("completed", "cancelled", "failed", "timeout")
        private val ENDS = FINISHED + "queued"
        /** 始まりと終わりで 1 回 2 件なので、64 回ぶん。 */
        const val MAX_ENDS = 128
        const val MAX_DETAILS = 256
        private const val MAX_BRANCHES = 32

        /** [stateOf] は 1 行の記録の state。読めない行は null を返し、飛ばす。 */
        fun read(file: File, stateOf: (String) -> String?) = ActionHistory().apply {
            if (file.isFile) file.forEachLine { line -> stateOf(line)?.let { add(it, line) } }
        }

        /** 書いている途中でアプリが終わっても、前の履歴が残るように、別のファイルに書いてから置き換える。 */
        fun write(file: File, history: ActionHistory) {
            file.parentFile?.mkdirs()
            val next = File(file.path + ".new")
            next.writeText(history.lines.joinToString("\n", postfix = "\n"))
            Files.move(next.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        }

        /**
         * 画面に並べる記録 (新しい順)。手順は出さない。終わった実行の「開始待ち」は終わりの記録と重なるので省き、
         * 数の多い分岐の判定は最後の実行の分だけ出す。
         */
        fun <T> overview(records: List<T>, id: (T) -> String, state: (T) -> String): List<T> {
            val finished = records.filter { state(it) in FINISHED }.map(id).toSet()
            val last = records.lastOrNull()?.let(id)
            var branches = 0
            return records.asReversed().filter {
                when (state(it)) {
                    "step" -> false
                    "queued" -> id(it) !in finished
                    "branch" -> id(it) == last && ++branches <= MAX_BRANCHES
                    else -> true
                }
            }
        }
    }
}
