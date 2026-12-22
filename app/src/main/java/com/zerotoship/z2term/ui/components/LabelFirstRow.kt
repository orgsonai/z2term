package com.zerotoship.z2term.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * 横一列のタブ。各タブはまず自分の名前の幅を取り、余った幅を等分する (1.2.136)。
 *
 * ⚠ 等分 (`Modifier.weight(1f)`) だと、名前の長いタブだけが狭く、短いタブに幅が余る。表示の大きさを
 * 大きくしたり名前の長い言語にしたりすると、長い名前が語の途中で 2 行に折れていた (「自動化ルー / ル」)。
 * エッジパネルの設定のタブ (1.2.134・`EdgeSettingsUi.pageTab`) と同じ分け方。
 * 名前の幅の合計も入らないときは、名前の幅の比で縮める (中の文字は 1 行・末尾「…」にしておくこと)。
 */
@Composable
fun LabelFirstRow(
    modifier: Modifier = Modifier,
    gap: Dp = 8.dp,
    content: @Composable () -> Unit,
) {
    Layout(content = content, modifier = modifier) { measurables, constraints ->
        val count = measurables.size
        if (count == 0) return@Layout layout(constraints.minWidth, constraints.minHeight) {}
        val gapPx = gap.roundToPx()
        val room = (constraints.maxWidth - gapPx * (count - 1)).coerceAtLeast(0)
        val natural = measurables.map { it.maxIntrinsicWidth(Constraints.Infinity) }
        val sum = natural.sum()
        val widths = if (sum <= room) {
            val spare = room - sum
            natural.mapIndexed { i, w -> w + spare / count + if (i < spare % count) 1 else 0 }
        } else {
            natural.map { w -> if (sum == 0) room / count else (w.toLong() * room / sum).toInt() }
        }
        val placeables = measurables.mapIndexed { i, m ->
            m.measure(Constraints(minWidth = widths[i], maxWidth = widths[i], maxHeight = constraints.maxHeight))
        }
        val height = placeables.maxOf { it.height }.coerceIn(constraints.minHeight, constraints.maxHeight)
        layout(constraints.maxWidth, height) {
            var x = 0
            placeables.forEach { p ->
                p.placeRelative(x, (height - p.height) / 2)
                x += p.width + gapPx
            }
        }
    }
}
