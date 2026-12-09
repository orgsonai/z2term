package com.zerotoship.z2term.core

import com.zerotoship.z2term.settings.AppSettings
import com.zerotoship.z2term.workspace.Broadcast

/** ピンチ開始時の大きさ [startSp] に倍率 [ratio] を掛ける。0.5sp 刻みで、上限と下限で止まる。 */
internal fun scaledFontSize(startSp: Float, ratio: Float): Float {
    val raw = (startSp * ratio).coerceIn(AppSettings.MIN_FONT_SIZE_SP, AppSettings.MAX_FONT_SIZE_SP)
    return Math.round(raw * 2f) / 2f
}

/**
 * 1 回のピンチで文字サイズを変えるタブを、指を置いた時点で決めて覚える。
 *
 * - ブロードキャスト中: 入力と同じ送り先 ([Broadcast.targets]) だけを変える。チェックを外したタブは変わらない。
 * - それ以外: **ピンチしたタブだけ** (1.0.291)。グループで並んだほかの枠・ほかのタブは変わらない
 *   (以前は全タブが変わり、ブロードキャストしていないのにピンチだけ全部へ届いて見えた)。
 *   新しいタブと次の起動が使う共通設定の大きさもピンチした大きさにする。共通設定に従っているほかのタブは、
 *   動かないよう指を置いた時点の大きさをタブごとの大きさとして持たせる。
 *
 * どのタブも自分の開始時の大きさからの相対で変わるので、大きさの差は残る。上限か下限まで動かせば揃う。
 */
internal class FontPinch(private val from: TerminalSession) {
    private val broadcasting = Broadcast.mode
    private val fromStartSp = from.currentFontSizeSp
    private var lastBaseSp = from.baseFontSizeSp
    private val tabs: Map<TerminalSession, Float> =
        if (broadcasting) Broadcast.targets(from).associateWith { it.currentFontSizeSp }
        else mapOf(from to fromStartSp)
    private var frozen = false

    fun scale(ratio: Float) {
        tabs.forEach { (tab, startSp) -> tab.setTabFontSize(scaledFontSize(startSp, ratio)) }
        from.showFontSizeHint(scaledFontSize(fromStartSp, ratio))  // ピンチしたタブの大きさを見せる (1.2.6)
        if (broadcasting) return
        val sp = scaledFontSize(fromStartSp, ratio)
        if (sp == lastBaseSp) return
        if (!frozen) {  // 共通設定を変える前に、ほかのタブを今の大きさで止める (1 回だけ)
            frozen = true
            SessionManager.sessions.value.filterIsInstance<TerminalSession>()
                .filter { it !== from && !it.hasTabFontSize }
                .forEach { it.setTabFontSize(it.currentFontSizeSp) }
        }
        lastBaseSp = sp
        from.setBaseFontSize(sp)
    }
}
