package com.zerotoship.z2term.automation

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.random.Random

class ActionHumanizeTest {
    private val screen = ActionDefinition.Screen(1080, 2400, 0)
    private val area = ActionHumanize.Area(0, 0, 1080, 2400)
    private fun steps(body: String) = ActionDefinition.parse("version=2\nscreen=current\ntarget org.example.app\n$body", screen).steps
        .filterIsInstance<ActionDefinition.Step.Stroke>()
    private val radius = 1080 * 0.006f

    @Test fun headerIsOnOrOff() {
        assertTrue(ActionDefinition.parse("version=1\nhuman=on\nwait 1").human)
        assertFalse(ActionDefinition.parse("version=1\nhuman=off\nwait 1").human)
        assertFalse(ActionDefinition.parse("version=1\nwait 1").human)
        assertThrows(IllegalArgumentException::class.java) { ActionDefinition.parse("version=1\nhuman=yes\nwait 1") }
        assertEquals(ActionHumanize.DEFAULT_LEVEL, ActionDefinition.parse("version=1\nhuman=on\nwait 1").humanLevel)
        assertEquals(8, ActionDefinition.parse("version=1\nhuman=8\nwait 1").humanLevel)
        assertFalse(ActionDefinition.parse("version=1\nhuman=0\nwait 1").human)
        assertThrows(IllegalArgumentException::class.java) { ActionDefinition.parse("version=1\nhuman=21\nwait 1") }
    }

    @Test fun tapsMoveALittleAndVaryTheirLength() {
        val random = Random(1)
        val tap = steps("tap percent 50 50").single()
        val (x, y) = tap.points(screen)
        val seen = (1..200).map { ActionHumanize.stroke(tap, screen, area, random, level = 2) }
        assertTrue(seen.all { it.path.isEmpty() && it.unit == "px" && it.x1 == it.x2 && it.y1 == it.y2 })
        assertTrue(seen.all { hypot(it.x1 - x, it.y1 - y) <= radius + 0.01f })
        assertTrue(seen.map { it.x1 }.distinct().size > 100)
        assertTrue(seen.all { it.ms in 60..110 })
        val hold = ActionHumanize.stroke(steps("long-press percent 50 50 3000").single(), screen, area, random, level = 2)
        assertTrue(hold.ms in 2760..3000)
        val double = ActionHumanize.stroke(steps("double-tap percent 50 50 300").single(), screen, area, random, level = 2)
        assertTrue(double.taps == 2 && double.gapMs in 255..300)
    }

    @Test fun swipesBendStartAndStopSlowlyAndKeepTheirEnds() {
        val swipe = steps("swipe px 100 2000 100 400 600").single()
        val human = ActionHumanize.stroke(swipe, screen, area, Random(7), level = 2)
        val path = human.path
        assertTrue(path.size > 10)
        assertEquals(0L, path.first().ms)
        assertEquals(human.ms, path.last().ms)
        assertTrue(human.ms in 552..648)
        assertTrue(path.zipWithNext().all { (a, b) -> a.ms < b.ms && b.y <= a.y + 1.5f })   // 後戻りしない
        assertTrue(hypot(path.first().x - 100, path.first().y - 2000) <= radius + 0.01f)
        assertTrue(hypot(path.last().x - 100, path.last().y - 400) <= radius * 1.6f + 0.01f)
        val middle = path[path.size / 2]
        // まっすぐではない (曲がり方は毎回違うので、多くの回で横へ 2 px 以上ふくらむことを見る)
        val bent = (1..40).count { seed ->
            ActionHumanize.stroke(swipe, screen, area, Random(seed), level = 2).path.let { p ->
                val sx = p.first().x; val ex = p.last().x
                p.any { point -> abs(point.x - (sx + (ex - sx) * (2000 - point.y) / 1600)) > 2 }
            }
        }
        assertTrue(bent > 30)
        // 動き出しと止まり際は真ん中より遅い
        fun speed(i: Int) = hypot(path[i + 1].x - path[i].x, path[i + 1].y - path[i].y) / (path[i + 1].ms - path[i].ms)
        assertTrue(speed(0) < speed(path.indexOf(middle)))
        assertTrue(speed(path.size - 3) < speed(path.indexOf(middle)))
        human.tracks(screen)
    }

    @Test fun dragsPassEveryPointSlowDownAtCornersAndBend() {
        // 逆 V: 左下 → 上の頂点 → 右下。1 区間 300 ms。
        val drag = steps("drag px 300 200,800 500,500 800,800").single()
        assertTrue(drag.waypoints)
        assertFalse(steps("touch px 1,1,0 2,2,16 3,3,32").single().waypoints)
        val human = ActionHumanize.stroke(drag, screen, area, Random(3), level = 2)
        val path = human.path
        assertEquals(600L, path.last().ms)
        assertEquals(0L, path.first().ms)
        assertTrue(path.zipWithNext().all { (a, b) -> a.ms < b.ms })
        assertTrue(path.size > 20)                                   // 16 ms ごとの点になる
        // 決めた点はどれも通る (ずらし + 角の丸め 4 px + 震え 0.5 px の内側)
        for (p in drag.path) assertTrue(path.minOf { hypot(it.x - p.x, it.y - p.y) } <= radius + 6f)
        // 頂点の近くは区間の中ほどより遅い (止まりはしない)
        fun speedAt(target: Float): Float {
            val i = path.indices.drop(1).minByOrNull { abs(path[it].x - target) }!!
            return hypot(path[i].x - path[i - 1].x, path[i].y - path[i - 1].y) / (path[i].ms - path[i - 1].ms)
        }
        assertTrue(speedAt(500f) < speedAt(350f))
        assertTrue(speedAt(500f) > 0f)
        // 多くの回で、区間がまっすぐではない
        val bent = (1..40).count { seed ->
            val moved = ActionHumanize.stroke(drag, screen, area, Random(seed), level = 2).path
            // 全体のずれを戻してから、左の区間の直線 (y = 800 - (x - 200)) からの離れを見る
            val ox = moved.first().x - 200; val oy = moved.first().y - 800
            moved.map { it.x - ox to it.y - oy }.filter { it.first in 260f..440f }.any { (x, y) ->
                abs(y - (800 - (x - 200))) / 1.414f > 2.5f
            }
        }
        assertTrue(bent > 25)
        human.tracks(screen)
        val edge = ActionHumanize.stroke(steps("tap px 0 0").single(), screen, ActionHumanize.Area(0, 100, 1080, 2400), Random(5), level = 2)
        assertTrue(edge.x1 >= 0 && edge.y1 >= 100)
    }

    @Test fun recordedTouchesKeepTheirPointsAndTotalTime() {
        val touch = steps("touch px 10,10,0 20,12,16 30,15,32 40,20,48 50,30,64").single()
        val human = ActionHumanize.stroke(touch, screen, area, Random(4), level = 2)
        assertEquals(touch.path.size, human.path.size)
        assertEquals(touch.path.last().ms, human.path.last().ms)
        assertTrue(human.path.zipWithNext().all { (a, b) -> a.ms < b.ms })
        assertTrue(human.path.zip(touch.path).all { (h, d) -> hypot(h.x - d.x, h.y - d.y) <= radius + 2f })
    }

    @Test fun twoFingerGesturesOnlyShiftTogether() {
        val pinch = steps("pinch-out percent 50 50 10 40 400").single()
        val human = ActionHumanize.stroke(pinch, screen, area, Random(9), level = 2)
        val before = pinch.tracks(screen)
        val after = human.tracks(screen)
        val dx = after[0][0].x - before[0][0].x
        assertTrue(after.flatten().zip(before.flatten()).all { (a, b) -> abs(a.x - b.x - dx) < 0.01f && a.ms == b.ms })
    }

    @Test fun waitsVaryByTenPercentUpTo300Ms() {
        val random = Random(11)
        assertEquals(0L, ActionHumanize.waitMs(0, random, level = 2))
        assertTrue((1..200).map { ActionHumanize.waitMs(1000, random, level = 2) }.all { it in 900..1100 })
        assertTrue((1..200).map { ActionHumanize.waitMs(30000, random, level = 2) }.all { it in 29700..30300 })
    }

    @Test fun largerLevelsMoveMoreAndZeroLeavesTheStepAlone() {
        val drag = steps("drag px 300 200,800 500,500 800,800").single()
        assertSame(drag, ActionHumanize.stroke(drag, screen, area, Random(1), level = 0))
        fun deviation(level: Int) = (1..30).map { seed ->
            val path = ActionHumanize.stroke(drag, screen, area, Random(seed), level = level).path
            val ox = path.first().x - 200; val oy = path.first().y - 800
            path.filter { it.x - ox in 260f..440f }.maxOfOrNull { abs(it.y - oy - (800 - (it.x - ox - 200))) / 1.414f } ?: 0f
        }.average()
        val low = deviation(1); val high = deviation(10)
        assertTrue("$low < $high", high > low * 4)
        // 強さ 10 でも決めた点の近くは通り (外れは 25 px ほどまで)、時刻の決まりは守る
        val strong = ActionHumanize.stroke(drag, screen, area, Random(2), level = 10)
        assertTrue(strong.path.zipWithNext().all { (a, b) -> a.ms < b.ms })
        assertEquals(600L, strong.path.last().ms)
        strong.tracks(screen)
        assertEquals(1000L, ActionHumanize.waitMs(1000, Random(1), level = 0))
        assertTrue((1..200).map { ActionHumanize.waitMs(1000, Random(it), level = 10) }.let { w -> w.max() - w.min() > 600 })
    }

    @Test fun strength20StillSendsValidGestures() {
        assertEquals(20, ActionDefinition.parse("version=1\nhuman=20\nwait 1").humanLevel)
        val all = steps("tap percent 50 50\nlong-press percent 50 50 700\ndouble-tap percent 50 50 100\n" +
            "swipe percent 20 60 80 60 800\ndrag percent 100 20,40 50,30 80,40\npinch-out percent 50 50 10 40 400\n" +
            "touch px 10,10,0 20,12,16 30,15,32 40,20,48")
        for (seed in 1..30) for (step in all) {
            val human = ActionHumanize.stroke(step, screen, area, Random(seed), level = 20)
            human.tracks(screen).forEach { track -> assertTrue(track.zipWithNext().all { (a, b) -> a.ms < b.ms }) }
            if (human.path.isEmpty()) assertTrue(human.ms in 60..3000 && human.gapMs in 40..300)
        }
        assertTrue((1..100).all { ActionHumanize.waitMs(1000, Random(it), level = 20) >= 0 })
    }

    @Test fun jitterRoutineAndExactAreRead() {
        assertEquals(ActionHumanize.Parts.ALL, ActionDefinition.parse("version=1\nwait 1").jitter)
        assertEquals(ActionHumanize.Parts(speed = true, path = false, aim = true),
            ActionDefinition.parse("version=1\njitter=speed,aim\nwait 1").jitter)
        assertEquals("none", ActionDefinition.parse("version=1\njitter=none\nwait 1").jitter.toString())
        assertThrows(IllegalArgumentException::class.java) { ActionDefinition.parse("version=1\njitter=fast\nwait 1") }
        assertThrows(IllegalArgumentException::class.java) { ActionDefinition.parse("version=1\njitter=aim,aim\nwait 1") }
        assertTrue(ActionDefinition.parse("version=1\nroutine=on\nwait 1").routine)
        assertFalse(ActionDefinition.parse("version=1\nwait 1").routine)
        assertThrows(IllegalArgumentException::class.java) { ActionDefinition.parse("version=1\nroutine=yes\nwait 1") }
        assertEquals("z2-server stop web; echo \"\$Z2_ACTION_STATE\"",
            ActionDefinition.parse("version=1\ncleanup=z2-server stop web; echo \"\$Z2_ACTION_STATE\"\nwait 1").cleanup)
        assertNull(ActionDefinition.parse("version=1\ncleanup=\nwait 1").cleanup)
        assertNull(ActionDefinition.parse("version=1\nwait 1").cleanup)
        val marked = steps("tap percent 50 50 exact\ndrag px 100 10,10 20,20 exact\nswipe px 1 2 3 4 100 linear exact\ntap percent 50 50")
        assertEquals(listOf(true, true, true, false), marked.map { it.exact })
        assertEquals(20f, marked[1].path.last().x)
    }

    @Test fun dragsAccelerateFromRestAndStopAtTheEndWhateverIsJittered() {
        val drag = steps("drag px 300 200,800 500,500 800,800").single()
        for (parts in listOf(ActionHumanize.Parts.ALL, ActionHumanize.Parts(false, false, false))) for (seed in 1..20) {
            val path = ActionHumanize.stroke(drag, screen, area, Random(seed), level = 5, parts = parts).path
            fun speed(i: Int) = hypot(path[i + 1].x - path[i].x, path[i + 1].y - path[i].y) / (path[i + 1].ms - path[i].ms)
            val peak = (0 until path.lastIndex).maxOf { speed(it) }
            assertTrue("start $parts $seed", speed(0) < peak / 4)
            assertTrue("end $parts $seed", speed(path.lastIndex - 1) < peak / 4)
            // 角 (500,500) の近くでも止まらない
            val corner = (0 until path.lastIndex).minBy { hypot(path[it].x - 500, path[it].y - 500) }
            val mean = (0 until path.lastIndex).sumOf { hypot(path[it + 1].x - path[it].x, path[it + 1].y - path[it].y).toDouble() } / 600
            assertTrue("corner $parts $seed", speed(corner) > mean / 3)
            assertEquals(600L, path.last().ms)
        }
    }

    @Test fun aimOffAndExactReachEveryPointExactly() {
        val none = ActionHumanize.Parts(speed = true, path = false, aim = false)
        val drag = steps("drag px 300 200,800 500,500 800,800").single()
        val path = ActionHumanize.stroke(drag, screen, area, Random(1), level = 20, parts = none).path
        assertEquals(200f to 800f, path.first().x to path.first().y)
        assertEquals(800f to 800f, path.last().x to path.last().y)
        assertTrue(path.minOf { hypot(it.x - 500, it.y - 500) } < 12f)
        val tap = steps("tap px 540 1200 exact").single()
        assertTrue((1..50).all { ActionHumanize.stroke(tap, screen, area, Random(it), level = 20).let { t -> t.x1 == 540f && t.y1 == 1200f } })
        val fixed = ActionHumanize.Parts(speed = false, path = true, aim = true)
        assertEquals(80L, ActionHumanize.stroke(steps("tap px 540 1200").single(), screen, area, Random(2), level = 10, parts = fixed).ms)
        assertEquals(1000L, ActionHumanize.waitMs(1000, Random(1), level = 10, parts = fixed))
    }

    @Test fun eachDragPointIsAimedSeparatelyWithinTheLevelRadius() {
        val drag = steps("drag px 300 200,800 500,500 800,800").single()
        val aimOnly = ActionHumanize.Parts(speed = false, path = false, aim = true)
        val r20 = 1080 * 0.003f * 10
        val gaps = (1..40).map { seed ->
            val p = ActionHumanize.stroke(drag, screen, area, Random(seed), level = 20, parts = aimOnly).path
            assertTrue(hypot(p.first().x - 200, p.first().y - 800) <= r20 + 0.01f)
            assertTrue(hypot(p.last().x - 800, p.last().y - 800) <= r20 + 0.01f)
            // 始点と終点の差が毎回 (600, 0) ではない = 点ごとに別々にずれている
            hypot(p.last().x - p.first().x - 600, p.last().y - p.first().y)
        }
        assertTrue(gaps.count { it > 3f } > 30)
    }

    @Test fun typingGoesOneCharacterAtATimeWithVariedGaps() {
        assertEquals(listOf("a", "a😀", "a😀b"), ActionHumanize.prefixes("a😀b"))
        val random = kotlin.random.Random(1)
        val letters = (1..50).map { ActionHumanize.keyMs('a'.code, random, 5) }
        assertTrue(letters.all { it in 40L..200L })
        assertTrue(letters.toSet().size > 10)
        assertTrue((1..50).map { ActionHumanize.keyMs(' '.code, random, 5) }.average() > letters.average())
        assertTrue((1..50).map { ActionHumanize.keyMs('a'.code, random, 1) }.all { it in 90L..130L })
    }
    private fun speeds(path: List<ActionGesture.Point>) =
        path.zipWithNext { a, b -> hypot(b.x - a.x, b.y - a.y) / (b.ms - a.ms) }

    @Test fun flingIsReadAfterSwipeAndDragInAnyOrderWithExact() {
        val marked = steps("swipe percent 50 75 50 25 300 fling\ndrag percent 120 20,80 50,70 80,30 fling exact\n" +
            "drag px 100 10,10 20,20 exact fling\nswipe px 1 2 3 4 100 accelerate\nswipe px 1 2 3 4 100\ntap px 5 5")
        assertEquals(listOf(true, true, true, true, false, false), marked.map { it.fling })
        assertEquals(listOf(false, true, true, false, false, false), marked.map { it.exact })
        assertEquals("accelerate", marked[0].easing)
        assertThrows(IllegalArgumentException::class.java) { steps("swipe px 1 2 3 4 100 decelerate fling") }
        assertThrows(IllegalArgumentException::class.java) { steps("tap px 5 5 fling") }
    }

    @Test fun flingReleasesAtTheFastestPointWithAndWithoutHuman() {
        // human なし: drag の最後の区間は加速 (t²) で、離す直前がいちばん速い
        val drag = steps("drag px 150 200,1800 300,1400 500,600 fling").single()
        val plain = speeds(drag.tracks(screen)[0])
        assertTrue(plain.last() >= plain.max() - 1e-3f)
        val swipe = steps("swipe px 540 1800 540 600 300 fling").single()
        for (seed in 1..30) for (level in listOf(2, 5, 10)) for (step in listOf(swipe, drag)) {
            val path = ActionHumanize.stroke(step, screen, area, Random(seed), level = level).path
            val v = speeds(path)
            assertTrue("$level $seed", v.takeLast(3).max() >= v.max() - 1e-3f)
            // 離す速さは平均の速さより十分大きい (0 に近づかない)
            val mean = path.zipWithNext { a, b -> hypot(b.x - a.x, b.y - a.y) }.sum() / path.last().ms
            assertTrue("$level $seed", v.last() > mean * 1.2f)
            assertTrue(path.zipWithNext().all { (a, b) -> a.ms < b.ms })
        }
    }

    @Test fun speedDoesNotJumpAtAPointPassedStraightAndSharpCornersAreSlower() {
        val straight = steps("drag px 250 200,1600 540,1200 880,800").single()
        for (seed in 1..30) {
            val path = ActionHumanize.stroke(straight, screen, area, Random(seed), level = 5).path
            val v = speeds(path)
            val i = (1 until v.lastIndex).minBy { hypot(path[it].x - 540, path[it].y - 1200) }
            val near = listOf(v[i - 1], v[i], v[i + 1])
            assertTrue("$seed", near.max() / near.min() < 1.6f)
            assertTrue("$seed", v[i] > v.max() * 0.6f)
        }
        val pathOnly = ActionHumanize.Parts(speed = false, path = true, aim = false)
        fun relative(body: String): Double = (1..20).map { seed ->
            val path = ActionHumanize.stroke(steps(body).single(), screen, area, Random(seed), level = 5, parts = pathOnly).path
            val v = speeds(path)
            val i = (0 until v.size).minBy { hypot(path[it].x - 540, path[it].y - 1000) }
            (v[i] / v.max()).toDouble()
        }.average()
        assertTrue(relative("drag px 400 200,1600 540,1000 240,600") < relative("drag px 400 200,1600 540,1000 700,400"))
    }

    @Test fun overshootStaysInsideTheAimRadiusAndEndsAtTheEnd() {
        val drag = steps("drag px 300 200,1600 800,1600").single()
        val persona = ActionHumanize.Persona(overshoot = 1.0)
        val r = maxOf(2f, 1080 * 0.003f * 2.5f)
        var went = 0
        for (seed in 1..100) {
            val path = ActionHumanize.stroke(drag, screen, area, Random(seed), level = 5, persona = persona).path
            val end = path.last()
            assertTrue(hypot(end.x - 800, end.y - 1600) <= r + 0.01f)
            val beyond = path.filter { it.x > end.x + 0.5f }
            if (beyond.isNotEmpty()) went++
            assertTrue("$seed", beyond.all { hypot(it.x - 800, it.y - 1600) <= r + 1f })
            assertTrue(path.zipWithNext().all { (a, b) -> a.ms < b.ms })
            assertEquals(300L, end.ms)
        }
        assertTrue(went > 50)
        // exact・払いでは行き過ぎない
        for (body in listOf("drag px 300 200,1600 800,1600 exact", "drag px 300 200,1600 800,1600 fling")) for (seed in 1..30) {
            val path = ActionHumanize.stroke(steps(body).single(), screen, area, Random(seed), level = 5, persona = persona).path
            assertTrue(path.none { it.x > path.last().x + 0.5f })
        }
    }

    @Test fun repeatedPointsHoldStillAndPersonaIsDrawnWithinItsRanges() {
        // z2-ui の --hold は始点を重ねる。重ねた分だけ始点で止まり、全体の長さは同じ
        val hold = steps("drag px 100 300,300 300,300 300,300 800,300").single()
        val path = ActionHumanize.stroke(hold, screen, area, Random(3), level = 5).path
        assertEquals(300L, path.last().ms)
        assertTrue(path.filter { it.ms <= 190 }.all { hypot(it.x - path[0].x, it.y - path[0].y) < 3f })
        val random = Random(1)
        repeat(200) {
            val p = ActionHumanize.Persona.draw(random)
            assertTrue(p.tempo in -1.0..1.0 && p.side in -1.0..1.0 && p.pause in -1.0..1.0)
            assertTrue(p.tremor in 0.6..1.4 && p.start in 0.0..1.0 && p.stop in 0.0..1.0 && p.overshoot in 0.0..0.4)
        }
        assertTrue((1..500).map { ActionHumanize.centred(random) }.all { it in -1.0..1.0 })
    }

    /** 震えはなめらかな波なので、速さが細かい点ごとにぎざぎざにならない (1.1.58。点ごとの乱数だった頃は平均で約 0.05)。 */
    @Test fun tremorDoesNotMakeTheSpeedJagged() {
        val swipe = steps("swipe px 216 1200 864 1200 800").single()
        val rough = (1..20).map { seed ->
            val random = Random(seed)
            val path = ActionHumanize.stroke(swipe, screen, area, random, level = 5, persona = ActionHumanize.Persona.draw(random)).path
            val v = speeds(path)
            (1 until v.size - 1).sumOf { abs(v[it + 1] - 2 * v[it] + v[it - 1]).toDouble() } / (v.size - 2) / v.max()
        }.average()
        assertTrue("roughness $rough", rough < 0.035)
    }

    /** 記録した軌跡も、速さの揺れと震えはなめらかな波 (1.1.59。区間ごと・点ごとの乱数だった頃は約 0.3)。 */
    @Test fun recordedTouchesStaySmooth() {
        val points = (0 until 38).joinToString(" ") { i ->
            val s = (1 - kotlin.math.cos(Math.PI * i / 37)) / 2
            "${(200 + 600 * s).toInt()},${(1200 - 200 * kotlin.math.sin(Math.PI * s)).toInt()},${i * 16}"
        }
        val touch = steps("touch px $points").single()
        val rough = (1..20).map { seed ->
            val v = speeds(ActionHumanize.stroke(touch, screen, area, Random(seed), level = 5).path)
            (1 until v.size - 1).sumOf { abs(v[it + 1] - 2 * v[it] + v[it - 1]).toDouble() } / (v.size - 2) / v.max()
        }.average()
        assertTrue("roughness $rough", rough < 0.15)
    }

    /** 円を細かい点で書いた drag (256 点、点の間は約 7 px)。 */
    private fun denseCircle() = steps("drag px 20 " + (0 until 256).joinToString(" ") { i ->
        val a = 2 * Math.PI * i / 255
        "${(540 + 300 * kotlin.math.cos(a)).toInt()},${(1200 + 300 * kotlin.math.sin(a)).toInt()}"
    }).single()

    /** 円からのずれ (半径の差) の、隣どうしで行ったり来たりする分の平均 (px)。なめらかなずれなら小さい。 */
    private fun zigzag(path: List<ActionGesture.Point>): Double {
        val d = path.map { hypot(it.x - 540.0, it.y - 1200.0) - 300 }
        return (1 until d.size - 1).sumOf { abs(d[it] - (d[it - 1] + d[it + 1]) / 2) } / (d.size - 2)
    }

    /**
     * 細かい点で書いた図形は、揺らしても線がぎざぎざにならず、全体としてはふくらんだり戻ったりする (1.2.138)。
     * 通過点を 1 つずつ別々にずらしていた頃は、強さ 5 で 1.16 px、20 で 4.74 px だった (揺らさなければ 0.30 px)。
     */
    @Test fun denseDragsStaySmoothButStillWander() {
        val drag = denseCircle()
        for ((level, least) in listOf(5 to 3.0, 10 to 6.0, 20 to 12.0)) {
            val paths = (1..10).map { ActionHumanize.stroke(drag, screen, area, Random(it), level = level).path }
            val rough = paths.map(::zigzag).average()
            assertTrue("level $level zigzag $rough", rough < 0.4)
            val wander = paths.map { path -> path.maxOf { abs(hypot(it.x - 540.0, it.y - 1200.0) - 300) } }.average()
            assertTrue("level $level wander $wander", wander > least)
        }
    }
}
