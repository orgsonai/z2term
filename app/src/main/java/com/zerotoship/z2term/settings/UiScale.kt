package com.zerotoship.z2term.settings

import android.content.Context
import android.content.ContextWrapper
import android.content.res.Resources
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.core.content.edit
import kotlin.math.roundToInt

/**
 * アプリの画面の大きさ (⚙設定 › 表示 › 表示の大きさ・1.2.135)。小・中・大の 3 段で、中が 1.2.134 までの見た目。
 *
 * 仕組みは端末の「表示サイズ」と同じで、画面の density (dp → 画素の倍率) だけを [factor] 倍にする。
 * ボタン・文字・余白がまとめて同じ比率で変わり、画面ごとに手を入れなくてよい。
 * 言語 ([LocaleHelper]) と同じく `attachBaseContext` で差し込むので、保存は同期で読める SharedPreferences。
 *
 * ⚠ **当てるのはアプリの画面 (Activity) と、エッジパネルの設定の画面 (1.2.136・EdgeRuntime の panelUiScale) だけ。**
 * Application には当てない — 常駐サービスの通知・ウィジェット・浮かせた窓 (エッジパネルそのもの・タブの小窓) の寸法まで変わる。
 *
 * ⚠ **端末の文字とキーボードは変えない** (利用者の判断)。それぞれ専用の大きさ (ピンチ・キーボードの高さ) を持つ。
 * 端末の文字は描画 ([com.zerotoship.z2term.ui.terminal.TerminalRenderer]) で [of] を割り戻し、
 * キーボードは [PhoneScale] で包んで端末そのものの density で描く。
 *
 * ⚠ 画面の幅 (Configuration.screenWidthDp) は書き換えない。向きや窓の大きさが変わっても上書きが
 * 残り続けるため (1.2.41 の [LocaleHelper.wrap] の注意と同じ)。幅の dp を見てキーボードや
 * グループのタブ数を決めている箇所は、端末そのものの dp で計算したままになり、どちらも大きさを変えない側なので合う。
 */
object UiScale {
    private const val PREFS = "z2term_ui_scale"
    private const val KEY = "scale"

    const val SMALL = "small"
    const val MEDIUM = "medium"
    const val LARGE = "large"

    /** 設定画面の並び順。 */
    val OPTIONS: List<String> = listOf(SMALL, MEDIUM, LARGE)

    fun setting(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, MEDIUM)
            ?.takeIf { it in OPTIONS } ?: MEDIUM

    /** 反映には開いている Activity の `recreate()` が要る。 */
    fun set(context: Context, value: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit { putString(KEY, value) }
    }

    /** 保存されている倍率。 */
    fun factor(context: Context): Float = when (setting(context)) {
        SMALL -> 0.85f
        LARGE -> 1.15f
        else -> 1f
    }

    /**
     * [base] の density を [factor] 倍にした密度 (dpi)。1 倍のときは null (何も上書きしない)。
     * 元にするのは [base] 自身の値 — 外部の画面など、端末本体と density が違う窓でもその窓に合わせる。
     */
    internal fun densityDpi(base: Context, factor: Float): Int? =
        if (factor == 1f) null else (base.resources.configuration.densityDpi * factor).roundToInt().coerceAtLeast(1)

    /**
     * この Context に実際に当たっている倍率。当てていない Context (サービス・浮かせた窓・入力メソッド) は 1。
     * 保存値ではなく実際の値を見る — 設定を変えてから画面を作り直すまでの間も、描画と寸法が食い違わない。
     */
    fun of(context: Context): Float {
        var current: Context? = context
        while (current != null) {
            if (current is Scaled) return current.factor
            current = (current as? ContextWrapper)?.baseContext
        }
        return 1f
    }

    /** 端末全体の density。画面の作り直しが要るか ([com.zerotoship.z2term.MainActivity]) を見るのに使う。 */
    fun systemDensityDpi(): Int = Resources.getSystem().configuration.densityDpi

    /** 倍率を当てた Context の目印。[of] がたどる。 */
    internal class Scaled(base: Context, val factor: Float) : ContextWrapper(base)
}

/**
 * [content] を、アプリの表示の大きさ ([UiScale]) を打ち消して端末そのものの大きさで描く。
 * キーボードのように、専用の大きさの設定を持つ部品に使う。外側の寸法 (高さ・幅) も一緒に包むこと —
 * 中身だけ包むと、入れ物は倍率どおり、中身は元の大きさになって隙間やはみ出しが出る。
 */
@Composable
internal fun PhoneScale(content: @Composable () -> Unit) {
    val scale = UiScale.of(LocalContext.current)
    if (scale == 1f) {
        content()
        return
    }
    val density = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides Density(density.density / scale, density.fontScale), content = content)
}
