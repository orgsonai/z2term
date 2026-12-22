package com.zerotoship.z2term.automation

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToLong
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan
import kotlin.random.Random

/**
 * 人らしい操作 (`human=1..20`、`on` は 5。1.0.184、強さは 1.0.186、20 までは 1.0.187): 機械的な操作 (同じ点・直線・一定の速さ・
 * 同じ待ち) を、人の指に近い揺らぎのある操作に変える。揺らぎの大きさは強さ [level] に比例する
 * (下の数値は強さ 2 のときのもの。強さ 10 ならその 5 倍、20 なら 10 倍)。強さ 11 以上は動きが崩れてもよい前提で、
 * 割合の揺れの頭打ちも広げてある (区間の時間が 0 に近づくなど、操作として成り立つ範囲だけは守る)。
 *
 * 揺らすものは 3 つに分かれ、見出し `jitter=` で選ぶ ([Parts]、1.0.203。既定は 3 つとも):
 * - **速さ** (`speed`): 押す長さ・間隔、スワイプとなぞる時間と途中の速さの揺れ、wait (±10%、最大 ±300 ms)、打鍵の間隔。
 * - **線** (`path`): スワイプとなぞるの道筋の膨らみ (定点の間のチェックポイントのずれ)・角の丸め・ふらつきと震え、
 *   払いの離す向き、記録した軌跡の震え。
 * - **到達点** (`aim`): 押す点・始点・終点・なぞるの通過点を 1 つずつ、画面の短辺の 0.3% (強さ 2) の円の中でずらす。
 *   なぞるの通過点のずれは道のりに沿ってゆっくり変わる (1.2.138、[traceOffsets])。離れた点はほぼ別々にずれる。
 *   止まる終点では、ときどきその円の中で少し行き過ぎて戻る。記録した軌跡は形を保ったまま全体をずらす。
 *   手順の行末の `exact` はその手順だけ到達点を揺らさない。
 *
 * ⛔ **揺らすものを全部切っても、動き出しは止まった状態から加速し、終点では止まるまで減速する** (1.0.203)。
 * 行末の `fling` (と `swipe … accelerate`) は終点で止まらず、いちばん速い所で指を離す (払い。1.1.56)。
 *
 * スワイプとなぞる操作は **形 → 速さ → 時間** の順に作る (1.1.56、[motion])。道筋を先に決め、速さはその上で決め、
 * 全体の時間は最後に一律に伸縮して書いた長さに合わせる。速さや揺れをどれだけ足しても、終点からずれたり
 * 届かなかったりしない。乱数は中央に寄った形 ([centred]) にし、実行ごとの癖を [Persona] で持つ。
 *
 * 点は [area] (前面の窓の中) に収める。座標は px の手順にして返す。
 */
internal object ActionHumanize {
    /** 窓の範囲 (px、right / bottom は含まない)。 */
    data class Area(val left: Int, val top: Int, val right: Int, val bottom: Int)

    /** 何を揺らすか (`jitter=speed,path,aim` / `none`、1.0.203)。見出しが無ければ 3 つとも。 */
    data class Parts(val speed: Boolean = true, val path: Boolean = true, val aim: Boolean = true) {
        override fun toString() = listOfNotNull("speed".takeIf { speed }, "path".takeIf { path }, "aim".takeIf { aim })
            .joinToString(",").ifEmpty { "none" }
        companion object {
            val ALL = Parts()
            fun parse(value: String?): Parts {
                if (value == null) return ALL
                if (value == "none") return Parts(false, false, false)
                val words = value.split(',').map { it.trim() }
                require(words.isNotEmpty() && words.all { it in setOf("speed", "path", "aim") } && words.size == words.distinct().size) {
                    "jitter must be none or a comma list of speed, path, aim"
                }
                return Parts("speed" in words, "path" in words, "aim" in words)
            }
        }
    }

    /**
     * この回の人 (1.1.56)。マクロ 1 回の実行の最初に一度だけ決め ([draw])、その回の操作はみなこの傾向の周りに散らす。
     * 回が変われば別の人になる。値の多くは -1..1 (0 が真ん中)。強さ 0 や揺らさない部分には効かない。
     */
    data class Persona(
        /** 速さの傾向。+ ほど速い (時間が短い)。 */
        val tempo: Double = 0.0,
        /** 道筋が膨らむ向きの傾向 (進む向きの左右)。 */
        val side: Double = 0.0,
        /** 手の震えの強さの倍率 (0.6〜1.4)。 */
        val tremor: Double = 1.0,
        /** 動き出し。0 はゆっくり、1 はすばやく。 */
        val start: Double = 0.5,
        /** 止まり際。0 はふわっと、1 はぴたっと。 */
        val stop: Double = 0.5,
        /** 止まる終点で行き過ぎて戻る割合 (0〜0.4)。 */
        val overshoot: Double = 0.0,
        /** 待ちの長さの傾向。+ ほど長い。 */
        val pause: Double = 0.0,
    ) {
        companion object {
            /** 癖の無い人 (どれも真ん中)。 */
            val NEUTRAL = Persona()
            fun draw(random: Random) = Persona(
                tempo = centred(random), side = centred(random), tremor = 1 + 0.4 * centred(random),
                start = 0.5 + 0.5 * centred(random), stop = 0.5 + 0.5 * centred(random),
                overshoot = 0.4 * random.nextDouble(), pause = centred(random))
        }
    }

    const val MAX_LEVEL = 20
    /** `human=on` の強さ。 */
    const val DEFAULT_LEVEL = 5
    private const val MANUAL_MAX_MS = 3000L
    /** 動き出しの加速と止まり際の減速にかける時間の目安 (ms)。加速は 0.8 倍・減速は 1.2 倍 (4 対 6)。 */
    private const val RAMP_MS = 160.0
    /** これより大きく折り返す定点は、曲線でつながず小さく丸めた角にする (度)。 */
    private const val SHARP_TURN_DEG = 100.0
    /** 曲がりで速さを落とす下限 (巡航の速さに対する割合)。鋭い角でも止まりきらない。 */
    private const val MIN_CURVE_SPEED = 0.15
    /**
     * なぞるの通過点のずれが、道のりに沿ってどれくらいの幅でつながっているか (短辺の割合。1080 px なら約 65 px)。
     * これより十分離れた点どうしは、ほぼ別々にずれる (1.2.138)。
     */
    private const val AIM_CORRELATION = 0.06
    /**
     * 区間の膨らみ (チェックポイント) を入れる最短の区間 (短辺の割合。1080 px なら約 43 px)。膨らみは離れた 2 点の間を
     * 指が弧を描いて動くこと。図形を細かい点で書いたときの短い区間ごとに入れると、点の間隔ごとの波になる (1.2.138)。
     */
    private const val MIN_BULGE_SEGMENT = 0.04

    /** 強さ 2 を 1 とした倍率。 */
    private fun scale(level: Int) = level.coerceIn(0, MAX_LEVEL) / 2.0

    /** 標準正規分布 (Box-Muller)。 */
    private fun gaussian(random: Random): Double {
        val u = random.nextDouble().coerceAtLeast(1e-12)
        return sqrt(-2 * ln(u)) * cos(2 * PI * random.nextDouble())
    }

    /**
     * -1..1 の、真ん中に寄った値 (打ち切った正規分布、σ = 0.45)。[mean] (-0.5..0.5 ほど) で中心をずらす。
     * 一様分布と違い、大きな外れが普通のずれと同じ頻度では出ない。
     */
    internal fun centred(random: Random, mean: Double = 0.0): Double {
        repeat(32) {
            val z = mean + 0.45 * gaussian(random)
            if (z in -1.0..1.0) return z
        }
        return mean.coerceIn(-1.0, 1.0)
    }

    /** 長さにかける倍率 (対数正規を打ち切ったもの)。1/(1+[ratio])〜1+[ratio] の間で、1 の近くが多い。 */
    private fun factor(ratio: Double, random: Random, mean: Double = 0.0): Double =
        exp(ln(1 + ratio) * centred(random, mean))

    /** 人らしい打鍵で 1 文字ずつ入れる上限 (コードポイント)。長い文字は一度に入れる。 */
    const val MAX_TYPED_ONE_BY_ONE = 256

    /**
     * 次の文字を打つまでの間 (1.0.193)。[previous] は打ったばかりの文字。空白や句読点の後は少し長く止まり、
     * 強さが大きいほど間がばらつく (速さを揺らさないなら一定)。速めの人は短めになる。
     */
    fun keyMs(previous: Int, random: Random, level: Int = DEFAULT_LEVEL, parts: Parts = Parts.ALL,
        persona: Persona = Persona.NEUTRAL): Long {
        val pause = Character.isWhitespace(previous) || previous.toChar() in ".,!?、。！？・"
        val base = if (pause) 220.0 else 110.0
        if (!parts.speed || level <= 0) return base.roundToLong()
        val ratio = (0.15 * scale(level)).coerceAtMost(0.9)
        return (base * factor(ratio, random, -0.4 * persona.tempo)).roundToLong().coerceAtLeast(20)
    }

    /** [text] を打っていく途中の文字 (1 文字ずつ長くなる。サロゲートペアは分けない)。 */
    fun prefixes(text: String): List<String> {
        val ends = mutableListOf<Int>()
        var i = 0
        while (i < text.length) { i = text.offsetByCodePoints(i, 1); ends += i }
        return ends.map { text.substring(0, it) }
    }

    fun waitMs(ms: Long, random: Random, level: Int = DEFAULT_LEVEL, parts: Parts = Parts.ALL,
        persona: Persona = Persona.NEUTRAL): Long {
        val f = scale(level)
        if (ms <= 0 || f <= 0 || !parts.speed) return ms
        val spread = minOf(ms * minOf(0.1 * f, 0.9), 300.0 * f)
        return (ms * factor(spread / ms, random, 0.4 * persona.pause)).roundToLong().coerceAtLeast(0)
    }

    fun stroke(step: ActionDefinition.Step.Stroke, screen: ActionDefinition.Screen, area: Area, random: Random,
        level: Int = DEFAULT_LEVEL, parts: Parts = Parts.ALL, persona: Persona = Persona.NEUTRAL): ActionDefinition.Step.Stroke {
        val f = scale(level)
        if (f <= 0) return step
        // 到達点の揺れの半径。強さに比例する (強さ 5 で短辺の 0.75%、20 で 3%)。
        val radius = maxOf(2f, (minOf(screen.width, screen.height) * 0.003 * f).toFloat())
        val aim = parts.aim && !step.exact
        fun offset(): Pair<Float, Float> {
            if (!aim) return 0f to 0f
            // 円の中で、真ん中に寄せる (σ = 半径の 0.45 の正規分布を円で打ち切る)。
            repeat(32) {
                val dx = 0.45 * radius * gaussian(random); val dy = 0.45 * radius * gaussian(random)
                if (hypot(dx, dy) <= radius) return dx.toFloat() to dy.toFloat()
            }
            return 0f to 0f
        }
        fun clampX(x: Float) = x.coerceIn(area.left.toFloat(), (area.right - 1).toFloat())
        fun clampY(y: Float) = y.coerceIn(area.top.toFloat(), (area.bottom - 1).toFloat())
        fun spread(value: Long, ratio: Double) = if (!parts.speed) value
            else (value * factor(ratio, random, -0.4 * persona.tempo)).roundToLong()
        val short = minOf(screen.width, screen.height)
        if (step.path.isEmpty()) {
            val (x1, y1, x2, y2) = step.points(screen)
            val (dx, dy) = offset()
            if (x1 == x2 && y1 == y2) {
                // タップ (80 ms) は 60〜(110 + 強さに応じて) ms、長押しは ±8%×倍率、ダブルタップの間隔は ±15%×倍率。
                val tapMax = 110 + (15 * (f - 1)).coerceAtLeast(0.0)
                val ms = if (step.ms < 500) (if (parts.speed) 60 + ((0.5 + 0.5 * centred(random, -0.4 * persona.tempo)) * (tapMax - 60)).roundToLong() else step.ms)
                    else spread(step.ms, minOf(0.08 * f, 0.6)).coerceIn(500, MANUAL_MAX_MS)
                val x = clampX(x1 + dx); val y = clampY(y1 + dy)
                return step.copy(unit = "px", x1 = x, y1 = y, x2 = x, y2 = y, ms = ms, easing = "linear",
                    gapMs = if (step.taps > 1) spread(step.gapMs, minOf(0.15 * f, 0.9)).coerceIn(40, 300) else step.gapMs)
            }
            val (ex, ey) = offset()
            val duration = spread(step.ms, minOf(0.08 * f, 0.6)).coerceIn(1, maxOf(step.ms, MANUAL_MAX_MS))
            val fixed = listOf(ActionGesture.Point(x1 + dx, y1 + dy, 0), ActionGesture.Point(x2 + ex, y2 + ey, duration))
            val path = motion(fixed, LongArray(2), 0, duration, f, parts, random, persona, step.fling,
                overshoot(fixed, x2, y2, radius, aim, step.fling, persona, random), short)
                .map { it.copy(x = clampX(it.x), y = clampY(it.y)) }
            return step.copy(unit = "px", path = path, easing = "linear", x1 = path.first().x, y1 = path.first().y,
                x2 = path.last().x, y2 = path.last().y, ms = path.last().ms)
        }
        if (step.waypoints && step.secondPath.isEmpty() && step.path.size >= 2) {
            // なぞるの通過点はそれぞれずらす (形ごとずらすと、各点へはぴったり届いてしまう)。ずれは道のりに沿って
            // つながっていて、近い点どうしは同じ向きにずれる ([traceOffsets])。
            // 同じ点が続くのは、そこで止まっている時間 (z2-ui の --hold など)。続く点は同じだけずらす。
            val written = ActionGesture.convert(step.path, step.unit, "px", screen)
            val distinct = mutableListOf<ActionGesture.Point>()
            val dwell = mutableListOf<Long>()
            written.forEachIndexed { i, p ->
                val previous = written.getOrNull(i - 1)
                if (previous != null && previous.x == p.x && previous.y == p.y) dwell[dwell.lastIndex] += p.ms - previous.ms
                else { distinct += p; dwell += 0L }
            }
            val offsets = if (aim) traceOffsets(distinct, radius, short, random) else distinct.map { 0f to 0f }
            val aimed = distinct.mapIndexed { i, p -> p.copy(x = clampX(p.x + offsets[i].first), y = clampY(p.y + offsets[i].second)) }
            val start = written.first().ms
            val total = written.last().ms - start
            if (aimed.size < 2) return step.copy(unit = "px", path = listOf(aimed[0].copy(ms = start), aimed[0].copy(ms = start + total)),
                x1 = aimed[0].x, y1 = aimed[0].y, x2 = aimed[0].x, y2 = aimed[0].y, secondPath = emptyList())
            val line = motion(aimed, dwell.toLongArray(), start, total, f, parts, random, persona, step.fling,
                overshoot(aimed, written.last().x, written.last().y, radius, aim, step.fling, persona, random), short)
                .map { it.copy(x = clampX(it.x), y = clampY(it.y)) }
            return step.copy(unit = "px", x1 = line.first().x, y1 = line.first().y, x2 = line.last().x, y2 = line.last().y,
                path = line, secondPath = emptyList())
        }
        // 記録した軌跡と 2 本指は、形を保ったまま全体をずらす。
        val tracks = step.tracks(screen)
        val (dx, dy) = offset()
        val moved = tracks.map { track -> track.map { it.copy(x = clampX(it.x + dx), y = clampY(it.y + dy)) } }
        val first = if (moved.size != 1) moved[0]
            else retime(moved[0], radius, f, parts, random).map { it.copy(x = clampX(it.x), y = clampY(it.y)) }
        return step.copy(unit = "px", x1 = first.first().x, y1 = first.first().y, x2 = first.last().x, y2 = first.last().y,
            path = first, secondPath = moved.getOrNull(1).orEmpty())
    }

    /**
     * 止まる終点で少し行き過ぎて戻る点 (1.1.56)。行き過ぎた点も、狙った終点 ([targetX], [targetY]、ずらす前) から
     * 到達点の揺れの半径 [radius] の中に収める (ドラッグの落とし先を外さないため)。`exact`・`aim` を切ったとき・払いでは入れない。
     */
    private fun overshoot(fixed: List<ActionGesture.Point>, targetX: Float, targetY: Float, radius: Float, aim: Boolean,
        fling: Boolean, persona: Persona, random: Random): ActionGesture.Point? {
        if (!aim || fling || fixed.size < 2) return null
        if (random.nextDouble() >= persona.overshoot) return null
        val end = fixed.last(); val before = fixed[fixed.lastIndex - 1]
        val length = hypot(end.x - before.x, end.y - before.y)
        if (length < 1f) return null
        val ux = (end.x - before.x) / length; val uy = (end.y - before.y) / length
        // |end + d·u − target| = radius を d について解く。
        val wx = end.x - targetX; val wy = end.y - targetY
        val b = wx * ux + wy * uy
        val disc = b * b - (wx * wx + wy * wy) + radius * radius
        if (disc <= 0f) return null
        val most = -b + sqrt(disc)
        val d = most * (0.3f + 0.4f * random.nextFloat())   // 震えの分の余白を残す
        if (d < 1.5f) return null
        return ActionGesture.Point(end.x + ux * d, end.y + uy * d, end.ms)
    }

    /**
     * なぞるの通過点 [points] (px) のずれ (1.2.138)。点ごとに正規分布 (σ = 半径の 0.45) の乱数を引き、道のりで
     * [AIM_CORRELATION] × 短辺の幅の正規分布の重みでならす。重みの二乗和の平方根で割るので、1 点のずれの大きさの分布は
     * ならす前と同じ。離れた点 (盤面のマスなど) はほぼ別々にずれ、細かい点で書いた図形では隣どうしが同じ向きにずれて、
     * 線はなめらかなまま少しずつふくらんだり戻ったりする。点ごとに別々にずらしていた頃は、隣どうしが逆に振れて
     * 線がぎざぎざになっていた。ずれは半径 [radius] の円の中に収める。
     */
    private fun traceOffsets(points: List<ActionGesture.Point>, radius: Float, short: Int, random: Random): List<Pair<Float, Float>> {
        val n = points.size
        val sigma = 0.45 * radius
        val gx = DoubleArray(n) { gaussian(random) }
        val gy = DoubleArray(n) { gaussian(random) }
        val arc = DoubleArray(n)
        for (i in 1 until n) arc[i] = arc[i - 1] + hypot((points[i].x - points[i - 1].x).toDouble(), (points[i].y - points[i - 1].y).toDouble())
        val width = AIM_CORRELATION * short
        return (0 until n).map { i ->
            var sx = 0.0; var sy = 0.0; var sw = 0.0
            for (j in 0 until n) {
                val d = (arc[j] - arc[i]) / width
                if (abs(d) > 3) continue
                val w = exp(-d * d / 2)
                sx += w * gx[j]; sy += w * gy[j]; sw += w * w
            }
            var dx = sigma * sx / sqrt(sw); var dy = sigma * sy / sqrt(sw)
            val r = hypot(dx, dy)
            if (r > radius) { dx *= radius / r; dy *= radius / r }
            dx.toFloat() to dy.toFloat()
        }
    }

    /** 道のりに沿ってなめらかにつながった揺れ (-1..1 ほど)。2 つの正弦の和。 */
    private class Wave(random: Random, long: Double, short: Double) {
        private val l1 = long * (1 + 0.6 * random.nextDouble())
        private val l2 = short * (1 + 0.6 * random.nextDouble())
        private val p1 = random.nextDouble() * 2 * PI
        private val p2 = random.nextDouble() * 2 * PI
        fun at(s: Double) = 0.65 * sin(2 * PI * s / l1 + p1) + 0.35 * sin(2 * PI * s / l2 + p2)
    }

    /**
     * スワイプとなぞる操作の本体 (1.1.56)。**形 → 速さ → 時間** の順に作る。
     *
     * ① 形: [fixed] (ずらし済みの定点。始点と終点は必ず通る) の間に、区間の長さに応じて 1〜3 個のチェックポイントを置き、
     *    横へずらす (`path`)。ずれは定点で 0・区間の中央で最大の包絡線に、道のりに沿ってつながった揺れ ([Wave]) と
     *    この回の人の膨らむ向きを掛けたもの。全部の点を接線の連続する曲線 (centripetal Catmull-Rom) でつなぐ。
     *    [SHARP_TURN_DEG] より大きく折り返す定点・止まる点では曲線を切り、小さく丸めた角にする。
     * ② 速さ: 場所ごとの上限を曲がり具合で決め (半径 R の所は (R/R0)^(1/3)。R0 は短辺の 0.3)、`speed` なら
     *    道のりに沿ってつながった ± の揺れを掛ける。始点 (速さ 0) から前向きに加速度の限度で、終点 (0、払いなら離す速さ)
     *    から後ろ向きに減速度の限度で削る。揺れで速くなりすぎても、後ろ向きの走査で必ず削られる。
     * ③ 時間: 道のり ÷ 速さを積んで所要時間を出し、全体を一律に伸縮して [total] に合わせる。伸縮で加速度が変わるので、
     *    加速と減速の時間が目安 (加速 128 ms・減速 192 ms をこの回の人で伸び縮み) になるまで②③を繰り返す。
     *
     * [dwellMs] は定点ごとに、そこで止まっている時間 (同じ点が続いたもの)。止まる時間は伸縮せず、そのまま入れる。
     * 点は 16 ms ごと (長いときは点の数が 2048 を超えないよう広げる)。時刻は増え続け、最後の点は終点・[start] + [total]。
     */
    private fun motion(fixed: List<ActionGesture.Point>, dwellMs: LongArray, start: Long, total: Long, f: Double, parts: Parts,
        random: Random, persona: Persona, fling: Boolean, overshoot: ActionGesture.Point?, short: Int): List<ActionGesture.Point> {
        val n = fixed.size
        val dwellTotal = dwellMs.sum()
        val moveMs = (total - dwellTotal).toDouble()
        val sample = maxOf(ActionGesture.SAMPLE_MS, total / 1800 + 1)
        if (n < 2 || moveMs < 2) return listOf(fixed.first().copy(ms = start), fixed.last().copy(ms = start + total.coerceAtLeast(1)))

        // ---- ① 形 ----
        val chord = DoubleArray(n - 1) { hypot((fixed[it + 1].x - fixed[it].x).toDouble(), (fixed[it + 1].y - fixed[it].y).toDouble()) }
        val chordTotal = chord.sum().coerceAtLeast(1.0)
        val bend = Wave(random, chordTotal * 1.2, chordTotal * 0.45)
        // 制御点: x, y, 定点の番号 (チェックポイントは -1)、曲線を切る点か。
        val cx = mutableListOf<Double>(); val cy = mutableListOf<Double>()
        val cFixed = mutableListOf<Int>(); val cBreak = mutableListOf<Boolean>()
        fun turn(i: Int): Double {
            if (i <= 0 || i >= n - 1) return 0.0
            val ax = (fixed[i].x - fixed[i - 1].x).toDouble(); val ay = (fixed[i].y - fixed[i - 1].y).toDouble()
            val bx = (fixed[i + 1].x - fixed[i].x).toDouble(); val by = (fixed[i + 1].y - fixed[i].y).toDouble()
            val la = hypot(ax, ay); val lb = hypot(bx, by)
            if (la <= 0 || lb <= 0) return 0.0
            return acos(((ax * bx + ay * by) / (la * lb)).coerceIn(-1.0, 1.0)) * 180 / PI
        }
        var along = 0.0
        for (i in 0 until n) {
            cx += fixed[i].x.toDouble(); cy += fixed[i].y.toDouble(); cFixed += i
            cBreak += i in 1 until n - 1 && (turn(i) > SHARP_TURN_DEG || dwellMs[i] > 0)
            if (i == n - 1) break
            val len = chord[i]
            val last = i == n - 2
            if (parts.path && len > maxOf(8.0, MIN_BULGE_SEGMENT * short)) {
                val ux = (fixed[i + 1].x - fixed[i].x) / len; val uy = (fixed[i + 1].y - fixed[i].y) / len
                val amp = (minOf(0.05 * f, 0.6) * len).coerceAtMost(24 * f)
                val k = (len / 160).toInt().coerceIn(1, 3)
                val tilt = if (fling && last) tan(centred(random) * minOf(1.5 * f, 6.0) * PI / 180) else 0.0
                // (位置, 離す向きを傾ける点か)。払いの最後の区間には、離す向きを決める点を 0.85 に足す。
                val us = (1..k).map { it.toDouble() / (k + 1) + (random.nextDouble() * 2 - 1) * 0.1 / (k + 1) to false } +
                    (if (fling && last) listOf(0.85 to true) else emptyList())
                for ((u, aiming) in us) {
                    // 払いの最後の区間は終点で傾きも 0 になる包絡線 (sin²) にし、離す向きを膨らみで曲げない。
                    val envelope = if (fling && last) sin(PI * u).pow(2) else sin(PI * u)
                    val lean = (0.35 * persona.side + 0.8 * bend.at(along + u * len)).coerceIn(-1.0, 1.0)
                    var side = amp * envelope * lean
                    if (aiming) side += (1 - u) * len * tilt
                    cx += fixed[i].x + ux * u * len - uy * side; cy += fixed[i].y + uy * u * len + ux * side
                    cFixed += -1; cBreak += false
                }
            }
            along += len
        }
        val lastFixed = cx.lastIndex
        if (overshoot != null) {
            cx += overshoot.x.toDouble(); cy += overshoot.y.toDouble(); cFixed += -2; cBreak += true
            cx += fixed.last().x.toDouble(); cy += fixed.last().y.toDouble(); cFixed += n - 1; cBreak += false
        }

        // 曲線の細かい点 (道のりでおよそ step px ごと)。制御点がどの細かい点になったかも覚える。
        val step = maxOf(2.0, chordTotal / 2500)
        val px = mutableListOf(cx[0]); val py = mutableListOf(cy[0])
        val nodeOf = IntArray(cx.size)
        var piece = 0
        while (piece < cx.lastIndex) {
            var end = piece + 1
            while (end < cx.lastIndex && !cBreak[end]) end++
            for (j in piece until end) {
                fun at(k: Int): Pair<Double, Double> = when {
                    k < piece -> 2 * cx[piece] - cx[piece + 1] to 2 * cy[piece] - cy[piece + 1]
                    k > end -> 2 * cx[end] - cx[end - 1] to 2 * cy[end] - cy[end - 1]
                    else -> cx[k] to cy[k]
                }
                val p0 = at(j - 1); val p1 = at(j); val p2 = at(j + 1); val p3 = at(j + 2)
                val span = hypot(p2.first - p1.first, p2.second - p1.second)
                val count = maxOf(1, ceil(span / step).toInt())
                for (s in 1..count) {
                    val (x, y) = catmullRom(p0, p1, p2, p3, s.toDouble() / count)
                    px += x; py += y
                }
                nodeOf[j + 1] = px.lastIndex
            }
            piece = end
        }
        val m = px.size
        // 角の丸め (`path`)。行き過ぎて戻る所は丸めない (潰れてしまう)。
        val roundEnd = nodeOf[lastFixed]
        val rx = px.toDoubleArray(); val ry = py.toDoubleArray()
        if (parts.path) roundCorners(rx, ry, roundEnd, minOf(3 * f, 18.0))
        val arc = DoubleArray(m)
        for (i in 1 until m) arc[i] = arc[i - 1] + hypot(rx[i] - rx[i - 1], ry[i] - ry[i - 1]).coerceAtLeast(1e-6)
        val length = arc[m - 1]

        // ---- ② 速さ (巡航を 1 とした仮の単位) ----
        val r0 = 0.3 * short
        val curve = DoubleArray(m) { 1.0 }
        val reach = maxOf(1, (6 / step).toInt())
        for (i in 1 until m - 1) {
            val a = maxOf(0, i - reach); val c = minOf(m - 1, i + reach)
            val k = menger(rx[a], ry[a], rx[i], ry[i], rx[c], ry[c])
            curve[i] = if (k <= 1e-9) 1.0 else Math.cbrt((1 / k) / r0).coerceIn(MIN_CURVE_SPEED, 1.0)
        }
        // 曲がる手前から遅くする (道のりで前後 20 px の中のいちばん遅い値)。
        val window = maxOf(1, (20 / step).toInt())
        val cap = DoubleArray(m) { i -> (maxOf(0, i - window)..minOf(m - 1, i + window)).minOf { curve[it] } }
        val stops = BooleanArray(m)
        for (j in cx.indices) if (cBreak[j] && (cFixed[j] == -2 || (cFixed[j] in 1 until n - 1 && dwellMs[cFixed[j]] > 0))) stops[nodeOf[j]] = true
        if (overshoot != null) for (i in nodeOf[lastFixed + 1] until m) cap[i] = minOf(cap[i], 0.35)
        val swing = if (parts.speed) minOf(0.04 * f, 0.3) else 0.0
        val pace = Wave(random, 400.0, 180.0)
        // 払い: 最後の区間の後ろの方で、離す速さまで上げていく。
        val lastSegment = arc[nodeOf[lastFixed]] - arc[nodeOf[cx.indices.last { cFixed[it] == n - 2 }]]
        val flingFrom = if (fling) length - minOf(0.45 * length, 0.7 * lastSegment) else length
        val release = if (fling) 2.0 * (if (parts.speed) factor(minOf(0.15 * f, 0.5), random) else 1.0) else 0.0
        val accelMs = (RAMP_MS * 0.8 * (1.3 - 0.6 * persona.start) * (if (parts.speed) factor(0.15, random) else 1.0))
            .coerceAtMost(moveMs / 4)
        val decelMs = (RAMP_MS * 1.2 * (1.4 - 0.8 * persona.stop) * (if (parts.speed) factor(0.15, random) else 1.0))
            .coerceAtMost(moveMs * 0.3)

        val v = DoubleArray(m)
        var c = moveMs / length   // 実時間 (ms) / 仮の時間
        repeat(6) {
            val accel = c / accelMs; val decel = c / decelMs
            // 離す速さ: 書いた長さから出る平均の速さ (px/ms) の 2 倍前後を、仮の単位へ。
            val vEnd = release * (length / moveMs) * c
            val flingAccel = if (fling) maxOf(accel, (vEnd * vEnd) / (2 * (length - flingFrom).coerceAtLeast(1.0)) * 1.5) else accel
            for (i in 0 until m) {
                var limit = cap[i] * (1 + swing * pace.at(arc[i]))
                if (fling && arc[i] > flingFrom) {
                    val p = (arc[i] - flingFrom) / (length - flingFrom)
                    limit = cap[i] * (1 + swing * (1 - p) * pace.at(arc[i])) * (1 - p) + vEnd * p
                }
                v[i] = if (stops[i]) 0.0 else limit
            }
            v[0] = 0.0
            for (i in 1 until m) {
                val a = if (fling && arc[i] > flingFrom) flingAccel else accel
                v[i] = minOf(v[i], sqrt(v[i - 1] * v[i - 1] + 2 * a * (arc[i] - arc[i - 1])))
            }
            v[m - 1] = if (fling) minOf(v[m - 1], vEnd) else 0.0
            for (i in m - 2 downTo 0) v[i] = minOf(v[i], sqrt(v[i + 1] * v[i + 1] + 2 * decel * (arc[i + 1] - arc[i])))
            var virtual = 0.0
            for (i in 1 until m) virtual += 2 * (arc[i] - arc[i - 1]) / (v[i - 1] + v[i]).coerceAtLeast(1e-6)
            c = moveMs / virtual
        }

        // ---- ③ 時間 ----
        // 止まっている時間は、その定点の (行き過ぎて戻るなら戻った方の) 細かい点に置く。
        val dwellAt = DoubleArray(m)
        val dwellNode = IntArray(n) { -1 }
        for (j in cx.indices) if (cFixed[j] >= 0) dwellNode[cFixed[j]] = nodeOf[j]
        for (k in 0 until n) if (dwellMs[k] > 0 && dwellNode[k] >= 0) dwellAt[dwellNode[k]] += dwellMs[k].toDouble()
        // 細かい点ごとの実時刻。止まる点では、着いた時刻と出る時刻の 2 つを持つ。
        val tx = mutableListOf<Double>(); val ty = mutableListOf<Double>(); val tt = mutableListOf<Double>()
        var time = 0.0
        for (i in 0 until m) {
            if (i > 0) time += c * 2 * (arc[i] - arc[i - 1]) / (v[i - 1] + v[i]).coerceAtLeast(1e-6)
            tx += rx[i]; ty += ry[i]; tt += time
            if (dwellAt[i] > 0) { time += dwellAt[i]; tx += rx[i]; ty += ry[i]; tt += time }
        }
        // 丸めの誤差で合計がずれた分は、最後の時刻を [total] に揃えてならす。
        val stretch = total / tt.last().coerceAtLeast(1e-6)
        val times = ((0L until total step sample).toList() + total).distinct()
        var j = 0
        val out = times.mapIndexed { index, t ->
            when (index) {
                0 -> fixed.first().copy(ms = start)
                times.lastIndex -> fixed.last().copy(ms = start + total)
                else -> {
                    val at = t / stretch
                    while (j < tt.lastIndex - 1 && tt[j + 1] < at) j++
                    val span = tt[j + 1] - tt[j]
                    val u = if (span <= 0) 1.0 else ((at - tt[j]) / span).coerceIn(0.0, 1.0)
                    ActionGesture.Point((tx[j] + (tx[j + 1] - tx[j]) * u).toFloat(), (ty[j] + (ty[j + 1] - ty[j]) * u).toFloat(), start + t)
                }
            }
        }
        return if (parts.path) shake(out, f * persona.tremor, random) else out
    }

    /** centripetal Catmull-Rom (Barry-Goldman)。[p1] から [p2] の間の [u] (0..1) の点。 */
    private fun catmullRom(p0: Pair<Double, Double>, p1: Pair<Double, Double>, p2: Pair<Double, Double>,
        p3: Pair<Double, Double>, u: Double): Pair<Double, Double> {
        fun knot(a: Pair<Double, Double>, b: Pair<Double, Double>) = sqrt(hypot(b.first - a.first, b.second - a.second)).coerceAtLeast(1e-4)
        val t0 = 0.0; val t1 = t0 + knot(p0, p1); val t2 = t1 + knot(p1, p2); val t3 = t2 + knot(p2, p3)
        val t = t1 + (t2 - t1) * u
        fun mix(a: Pair<Double, Double>, b: Pair<Double, Double>, ta: Double, tb: Double): Pair<Double, Double> {
            val wa = (tb - t) / (tb - ta); val wb = (t - ta) / (tb - ta)
            return (a.first * wa + b.first * wb) to (a.second * wa + b.second * wb)
        }
        val a1 = mix(p0, p1, t0, t1); val a2 = mix(p1, p2, t1, t2); val a3 = mix(p2, p3, t2, t3)
        val b1 = mix(a1, a2, t0, t2); val b2 = mix(a2, a3, t1, t3)
        return mix(b1, b2, t1, t2)
    }

    /** 3 点を通る円の曲率 (1/半径)。 */
    private fun menger(ax: Double, ay: Double, bx: Double, by: Double, cx: Double, cy: Double): Double {
        val cross = abs((bx - ax) * (cy - by) - (by - ay) * (cx - bx))
        val d = hypot(bx - ax, by - ay) * hypot(cx - bx, cy - by) * hypot(cx - ax, cy - ay)
        return if (d <= 1e-12) 0.0 else 2 * cross / d
    }

    /** [round] と同じ丸めを、細かい点の 0..[end] に掛ける (端は動かさない)。 */
    private fun roundCorners(xs: DoubleArray, ys: DoubleArray, end: Int, reach: Double) {
        if (end < 2 || reach <= 0) return
        val points = (0..end).map { ActionGesture.Point(xs[it].toFloat(), ys[it].toFloat(), it.toLong()) }
        round(points, reach.toFloat()).forEachIndexed { i, p ->
            if (i in 1 until end) { xs[i] = p.x.toDouble(); ys[i] = p.y.toDouble() }
        }
    }

    /**
     * 角を丸める。各点を、道のりで前後 [reach] px (始点・終点に近いほど狭く) の点の重み付き平均へ置き換える。
     * 始点と終点は動かない。時刻はそのまま。
     */
    private fun round(points: List<ActionGesture.Point>, reach: Float): List<ActionGesture.Point> {
        if (points.size < 3 || reach <= 0f) return points
        val arc = FloatArray(points.size)
        for (i in 1 until points.size) arc[i] = arc[i - 1] + hypot(points[i].x - points[i - 1].x, points[i].y - points[i - 1].y)
        return points.mapIndexed { i, p ->
            val h = minOf(reach, arc[i], arc.last() - arc[i])
            if (i == 0 || i == points.lastIndex || h <= 0f) return@mapIndexed p
            var sx = 0f; var sy = 0f; var sw = 0f
            var j = i
            while (j > 0 && arc[i] - arc[j - 1] <= h) j--
            while (j < points.size && arc[j] - arc[i] <= h) {
                val w = 1 - abs(arc[j] - arc[i]) / h
                sx += points[j].x * w; sy += points[j].y * w; sw += w
                j++
            }
            if (sw <= 0f) p else p.copy(x = sx / sw, y = sy / sw)
        }
    }

    /**
     * 手のふらつき: ゆっくりした揺れ (0.5 px×倍率、周期 0.3〜0.9 秒) と細かい震え (0.25 px×倍率)。
     * 震えは人の手と同じ毎秒 8〜12 回ほどのなめらかな波 (周期 80〜140 ms と 140〜220 ms の和) で、
     * 細かい点ごとの乱数にはしない (点ごとにばらばらだと、速さが点ごとにぎざぎざになる。1.1.58)。
     * 始点と終点では 0 になるよう、時間の進み具合で弱める。
     */
    private fun shake(points: List<ActionGesture.Point>, f: Double, random: Random): List<ActionGesture.Point> {
        if (points.size < 3) return points
        val drift = 0.5 * f
        val tremor = 0.25 * f
        val px = 300 + random.nextDouble() * 600; val py = 300 + random.nextDouble() * 600
        val ax = random.nextDouble() * 2 * PI; val ay = random.nextDouble() * 2 * PI
        val shakeX = handTremor(random)
        val shakeY = handTremor(random)
        val start = points.first().ms; val span = (points.last().ms - start).coerceAtLeast(1)
        return points.mapIndexed { i, p ->
            if (i == 0 || i == points.lastIndex) return@mapIndexed p
            val t = (p.ms - start).toDouble()
            val taper = sin(PI * t / span)
            p.copy(x = p.x + (taper * (drift * sin(2 * PI * t / px + ax) + tremor * shakeX.at(t))).toFloat(),
                y = p.y + (taper * (drift * sin(2 * PI * t / py + ay) + tremor * shakeY.at(t))).toFloat())
        }
    }

    /**
     * なめらかな揺れ (-1〜1): 周期 [fast]（ms の範囲）と [slow] の 2 つの正弦の和 (0.6 : 0.4)、周期と位相は乱数。
     * 点ごとの乱数の代わりに使う。点ごとの乱数だと、隣の点との差が速さになって速さがぎざぎざになる (1.1.58〜59)。
     */
    private class Smooth(random: Random, fast: ClosedFloatingPointRange<Double>, slow: ClosedFloatingPointRange<Double>) {
        private val p1 = fast.start + random.nextDouble() * (fast.endInclusive - fast.start)
        private val p2 = slow.start + random.nextDouble() * (slow.endInclusive - slow.start)
        private val a1 = random.nextDouble() * 2 * PI
        private val a2 = random.nextDouble() * 2 * PI
        fun at(t: Double): Double = 0.6 * sin(2 * PI * t / p1 + a1) + 0.4 * sin(2 * PI * t / p2 + a2)
    }

    /** 手の震え: 人の手と同じ毎秒 8〜12 回ほど (周期 80〜140 ms と 140〜220 ms)。 */
    private fun handTremor(random: Random) = Smooth(random, 80.0..140.0, 140.0..220.0)

    /**
     * 1 本指の記録した軌跡の速さを ±20%×倍率 (0.9 まで) ゆっくり揺らし (速さ)、途中の点をなめらかに震わせる (線)。
     * 始まりと終わりの時刻は同じ。1.1.59 から区間ごと・点ごとの乱数をやめ、時刻のなめらかな波にした
     * (記録した軌跡は点が細かいので、区間ごとに ±5 割変わると速さがぎざぎざだった)。震えは始点と終点で 0。
     */
    private fun retime(track: List<ActionGesture.Point>, radius: Float, f: Double, parts: Parts, random: Random): List<ActionGesture.Point> {
        if (track.size < 3 || (!parts.speed && !parts.path)) return track
        val total = track.last().ms - track.first().ms
        val jitter = if (parts.speed) minOf(0.2 * f, 0.9) else 0.0
        val start = track.first().ms
        val pace = Smooth(random, 150.0..400.0, 400.0..900.0)
        val gaps = track.zipWithNext { a, b ->
            (b.ms - a.ms).toDouble() * (1 + jitter * pace.at((a.ms + b.ms) / 2.0 - start)).coerceAtLeast(0.1)
        }
        val sum = gaps.sum().takeIf { it > 0 } ?: return track
        val tremor = if (parts.path) minOf(1.5 * f, radius / 4.0) else 0.0
        val shakeX = handTremor(random)
        val shakeY = handTremor(random)
        val span = total.coerceAtLeast(1).toDouble()
        var elapsed = 0.0
        var previous = track.first().ms
        return track.mapIndexed { i, point ->
            if (i == 0) return@mapIndexed point
            elapsed += gaps[i - 1]
            val last = i == track.lastIndex
            // どの区間も 1 ms 以上。最後の点は元の時刻のまま。
            val time = if (last) track.last().ms
                else (track.first().ms + elapsed / sum * total).roundToLong().coerceIn(previous + 1, track.last().ms - (track.lastIndex - i))
            previous = time
            val t = (point.ms - start).toDouble()
            val taper = sin(PI * t / span)
            if (last) point.copy(ms = time) else point.copy(ms = time,
                x = point.x + (taper * tremor * shakeX.at(t)).toFloat(), y = point.y + (taper * tremor * shakeY.at(t)).toFloat())
        }
    }
}
