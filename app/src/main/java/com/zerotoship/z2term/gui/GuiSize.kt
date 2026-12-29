package com.zerotoship.z2term.gui

import kotlin.math.sqrt

/**
 * 直接表示の GUI の画面の大きさ (1.2.218)。設定の値は [FIT] か「幅x高さ」。
 *
 * 直接表示は起動した後に大きさを変えられないので、起動時の表示領域に合わせると、縦に持って開いた GUI は
 * ずっと縦長のままになり、全画面にしたアプリも縦長になる。そのため最初の値は横長に固定する。
 * VNC の表示は表示領域に合わせて後から変わるので、この設定を使わない。
 */
object GuiSize {
    /** 起動時の表示領域を表示倍率で割った大きさ (1.2.217 までの動き)。 */
    const val FIT = "fit"
    const val DEFAULT = "1280x720"

    /** 設定に並べる順。 */
    val OPTIONS = listOf(DEFAULT, "1600x900", "1920x1080", FIT)

    const val MIN_SIDE = 320
    const val MAX_SIDE = 4096
    /** z2gui の直接表示が受け付ける画素数の上限と同じ。 */
    const val MAX_PIXELS = 8_388_608

    /** 数値で指定した大きさ (1.2.219)。範囲の外・数字でないものは null。 */
    fun custom(width: String, height: String): String? {
        val w = width.trim().toIntOrNull() ?: return null
        val h = height.trim().toIntOrNull() ?: return null
        if (w !in MIN_SIDE..MAX_SIDE || h !in MIN_SIDE..MAX_SIDE || w * h > MAX_PIXELS) return null
        return "${w}x$h"
    }

    /** 読めない値・範囲の外の値は既定に戻す。 */
    fun normalize(value: String?): String {
        if (value == FIT) return FIT
        val sides = value?.split('x')?.takeIf { it.size == 2 } ?: return DEFAULT
        return custom(sides[0], sides[1]) ?: DEFAULT
    }

    /**
     * 決めた大きさを倍率で割った、実際の画面の大きさ (1.2.220)。
     * 縦横の比を保つため、辺と画素数の範囲を出る倍率は、範囲に収まるところで止める。
     */
    fun scaled(size: String, magnification: Float): Pair<Int, Int> {
        val (width, height) = (normalize(size).takeIf { it != FIT } ?: DEFAULT).split('x').map(String::toInt)
        val lowest = maxOf(maxOf(width, height) / MAX_SIDE.toDouble(), sqrt(width.toDouble() * height / MAX_PIXELS))
        val highest = minOf(width, height) / MIN_SIDE.toDouble()
        val factor = magnification.toDouble().coerceIn(lowest, highest)
        return (width / factor).toInt().coerceIn(MIN_SIDE, MAX_SIDE) to (height / factor).toInt().coerceIn(MIN_SIDE, MAX_SIDE)
    }

    /**
     * GUI を起動するときの幅と高さ。倍率は 2 つある: [fitMagnification] は表示領域に合わせるとき (と VNC) 用、
     * [sizeMagnification] は大きさを決めたとき用。既定が違う (1.5 と 1.0) ので分けて持つ。
     */
    fun startSize(
        setting: String, direct: Boolean, areaWidth: Int, areaHeight: Int,
        fitMagnification: Float, sizeMagnification: Float,
    ): Pair<Int, Int> {
        val size = normalize(setting)
        if (direct && size != FIT) return scaled(size, sizeMagnification)
        return (areaWidth / fitMagnification).toInt().coerceIn(MIN_SIDE, MAX_SIDE) to
            (areaHeight / fitMagnification).toInt().coerceIn(MIN_SIDE, MAX_SIDE)
    }
}
