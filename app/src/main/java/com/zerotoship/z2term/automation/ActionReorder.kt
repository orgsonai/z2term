package com.zerotoship.z2term.automation

import android.annotation.SuppressLint
import android.content.Context
import android.view.MotionEvent
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.widget.NestedScrollView
import com.zerotoship.z2term.R
import com.zerotoship.z2term.ui.components.REORDER_SETTLE_MS

/**
 * 操作マクロの一覧の ≡ を掴んで並べ替える部品 (1.2.182)。操作感はほかのタブの
 * [com.zerotoship.z2term.ui.components.ReorderState] に揃える。あちらは Compose、この一覧は View なので別に持つ。
 *
 * [list] には 1 つの区切り (普通のマクロ / アーカイブ / ルーチン) の行だけを入れる。動かせるのはその中だけ。
 *
 * ⚠ 掴んでいる間は子 View の順番を変えない。掴んだ View を外すと指が離れた扱い (CANCEL) になるため、
 * 見た目の位置だけを動かし、離したあとに呼び出し側が [settled] で描き直す。
 */
internal class ActionReorder(
    private val context: Context,
    private val list: LinearLayout,
    private val scroll: () -> NestedScrollView?,
    /** 指を離した。新しい並びをすぐ保存する。 */
    private val commit: (List<String>) -> Unit,
    /** 着地し終わった。一覧を描き直す。 */
    private val settled: () -> Unit
) {
    private val names = mutableListOf<String>()
    private var from = -1
    private var to = -1
    private var startY = 0f
    private var startScroll = 0
    private var fingerY = 0f
    private var tops = emptyList<Int>()
    private var heights = emptyList<Int>()
    private var gap = 0
    private var frame: Runnable? = null
    private var landing = false

    fun add(name: String, row: View) { names += name; ActionUi.add(list, row) }

    /** 行の右端に置く ≡。読み上げからは「上へ」「下へ」の操作で動かせる。 */
    @SuppressLint("ClickableViewAccessibility") // The grip has no click; moving is offered as accessibility actions.
    fun grip(name: String): TextView = ActionUi.label(context, "≡", 18f, ActionUi.mutedColor).apply {
        gravity = android.view.Gravity.CENTER
        minWidth = ActionUi.dp(context, 44); minHeight = ActionUi.dp(context, 44)
        contentDescription = name + ": " + context.getString(R.string.list_reorder)
        isFocusable = true
        fun step(label: Int, delta: Int) = ViewCompat.addAccessibilityAction(this, context.getString(label)) { _, _ ->
            val at = names.indexOf(name)
            if (from >= 0 || landing || at + delta !in names.indices) false
            else { commit(moved(names, at, at + delta)); settled(); true }
        }
        step(R.string.action_edit_up, -1); step(R.string.action_edit_down, 1)
        setOnTouchListener { view, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> begin(names.indexOf(name), event.rawY).also {
                    if (it) { view.parent?.requestDisallowInterceptTouchEvent(true); setTextColor(ActionUi.accentColor) }
                }
                MotionEvent.ACTION_MOVE -> { if (from >= 0) { fingerY = event.rawY; update() }; true }
                MotionEvent.ACTION_UP -> { setTextColor(ActionUi.mutedColor); end(true); true }
                MotionEvent.ACTION_CANCEL -> { setTextColor(ActionUi.mutedColor); end(false); true }
                else -> true
            }
        }
    }

    private fun begin(index: Int, rawY: Float): Boolean {
        if (index < 0 || from >= 0 || landing) return false
        val rows = (0 until list.childCount).map(list::getChildAt)
        tops = rows.map { it.top }; heights = rows.map { it.height }
        gap = ActionUi.dp(context, ActionUi.GAP)
        from = index; to = index
        startY = rawY; fingerY = rawY; startScroll = scroll()?.scrollY ?: 0
        // Above its neighbours, without the shadow a raised view would cast.
        list.getChildAt(index).apply { outlineProvider = null; translationZ = 1f }
        frame = object : Runnable {
            override fun run() { if (from >= 0) { autoScroll(); list.postOnAnimation(this) } }
        }.also(list::postOnAnimation)
        return true
    }

    /** 指の移動に、掴んでから自動で流れたぶんを足したもの。 */
    private fun wanted() = fingerY - startY + (scroll()?.scrollY ?: 0) - startScroll
    private fun highest() = (tops.first() - tops[from]).toFloat()
    private fun lowest() = (tops.last() + heights.last() - tops[from] - heights[from]).toFloat()

    private fun update() {
        val offset = wanted().coerceIn(highest(), lowest())
        list.getChildAt(from).translationY = offset
        val next = target(heights, gap, from, offset)
        if (next == to) return
        to = next
        val pitch = (heights[from] + gap).toFloat()
        for (index in heights.indices) if (index != from) {
            val shift = when (index) {
                in (from + 1)..to -> -pitch
                in to until from -> pitch
                else -> 0f
            }
            list.getChildAt(index).animate().translationY(shift).setDuration(REORDER_SETTLE_MS.toLong()).start()
        }
    }

    /** 掴んだまま画面の端へ寄せている間、まだ先に行があるほうへ流す。 */
    private fun autoScroll() {
        val view = scroll() ?: return
        val top = IntArray(2).also(view::getLocationOnScreen)[1]
        val edge = ActionUi.dp(context, 56); val pace = ActionUi.dp(context, 8)
        val delta = when {
            fingerY < top + edge && wanted() > highest() -> -pace
            fingerY > top + view.height - edge && wanted() < lowest() -> pace
            else -> return
        }
        val before = view.scrollY
        view.scrollBy(0, delta)
        if (view.scrollY != before) update()
    }

    private fun end(keep: Boolean) {
        if (from < 0) return
        val start = from; val finish = if (keep) to else from
        frame?.let(list::removeCallbacks); frame = null
        from = -1
        if (finish != start) commit(moved(names, start, finish))
        val row = list.getChildAt(start)
        // The list may be gone already: a redraw removes the rows and cancels the finger.
        if (row == null || !list.isAttachedToWindow) return
        landing = true
        if (finish == start) for (index in heights.indices) if (index != start)
            list.getChildAt(index)?.animate()?.translationY(0f)?.setDuration(REORDER_SETTLE_MS.toLong())?.start()
        row.animate().translationY(resting(heights, gap, start, finish)).setDuration(REORDER_SETTLE_MS.toLong())
            .withEndAction {
                landing = false; row.translationZ = 0f
                if (finish != start && list.isAttachedToWindow) settled()
            }.start()
    }

    companion object {
        /** [from] の行を [offset] だけ動かしたときに入る位置。隣の行を半分越えたら入れ替わる。 */
        fun target(heights: List<Int>, gap: Int, from: Int, offset: Float): Int {
            val step = if (offset > 0) 1 else -1
            var at = from
            var passed = 0f
            while (at + step in heights.indices) {
                val pitch = heights[at + step] + gap
                if (kotlin.math.abs(offset) <= passed + pitch / 2f) break
                passed += pitch
                at += step
            }
            return at
        }

        /** [from] の行が [to] に収まったときの、元の位置からのずれ。 */
        fun resting(heights: List<Int>, gap: Int, from: Int, to: Int): Float =
            if (to >= from) ((from + 1)..to).sumOf { heights[it] + gap }.toFloat()
            else -(to until from).sumOf { heights[it] + gap }.toFloat()

        fun moved(names: List<String>, from: Int, to: Int): List<String> =
            names.toMutableList().also { it.add(to, it.removeAt(from)) }

        /** 全体の並び [all] のうち、[section] の名前が占めている場所だけを [section] の順に入れ直す。 */
        fun merge(all: List<String>, section: List<String>): List<String> {
            val members = section.filter { it in all }
            val next = members.iterator()
            return all.map { if (it in members) next.next() else it }
        }
    }
}
