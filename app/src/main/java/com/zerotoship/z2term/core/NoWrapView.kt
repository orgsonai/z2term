package com.zerotoship.z2term.core

/**
 * 端末へ伝える桁数。折り返しなしのときは [noWrapCols] (設定の「折り返しなしの桁数」・1.2.16 までは
 * 200 固定) を伝え、これより長い行はこの桁で折り返す。全画面で動くプログラム (alt screen) は
 * 画面の幅に合わせて描くものなので、折り返しなしでも画面の桁数のままにする。
 */
internal fun ptyColumns(screenCols: Int, noWrap: Boolean, altScreen: Boolean, noWrapCols: Int): Int =
    if (noWrap && !altScreen) maxOf(screenCols, noWrapCols) else screenCols

/** 横に動かせる最大量 (px)。内容が画面に収まるなら 0。 */
internal fun maxScrollX(contentCols: Int, cellW: Float, viewportPx: Float, paddingPx: Float): Float =
    (contentCols * cellW + 2 * paddingPx - viewportPx).coerceAtLeast(0f)

/** 列 [col] が左右に少し余裕を持って見える位置を返す。すでに見えていれば [currentPx] のまま。 */
internal fun scrollXToShowColumn(
    currentPx: Float,
    col: Int,
    cellW: Float,
    viewportPx: Float,
    paddingPx: Float,
    maxPx: Float,
): Float {
    val margin = cellW * CURSOR_MARGIN_CELLS
    val left = col * cellW + paddingPx
    val right = left + cellW
    val target = when {
        left - margin < currentPx -> left - margin
        right + margin > currentPx + viewportPx -> right + margin - viewportPx
        else -> currentPx
    }
    return target.coerceIn(0f, maxPx)
}

private const val CURSOR_MARGIN_CELLS = 4
