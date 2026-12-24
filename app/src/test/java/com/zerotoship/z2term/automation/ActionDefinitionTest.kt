package com.zerotoship.z2term.automation

import org.junit.Assert.*
import org.junit.Test

class ActionDefinitionTest {
    private val screen = ActionDefinition.Screen(1080, 2400, 0)
    private fun parse(body: String) = ActionDefinition.parse("version=1\nscreen=current\ntarget org.example.app\n$body", screen)
    private fun rejects(block: () -> Unit) {
        try { block(); fail("Invalid macro was accepted") } catch (_: IllegalArgumentException) { }
    }
    /** Points of [fast] that are original points (corners), in order, first arrival only (a sharp corner is held). */
    private fun corners(fast: List<ActionGesture.Point>, original: List<ActionGesture.Point>) =
        fast.filter { p -> original.any { it.x == p.x && it.y == p.y } }
            .fold(mutableListOf<ActionGesture.Point>()) { list, p -> if (list.lastOrNull()?.let { it.x == p.x && it.y == p.y } != true) list += p; list }
    /** [a] to [b] is one whole-pixel step once both are rounded as they are sent (ActionGesturePlan): it neither
     * vanishes into [b] nor jumps more than a pixel on either axis. */
    private fun pixelStep(a: ActionGesture.Point, b: ActionGesture.Point): Boolean {
        val dx = Math.abs(Math.round(b.x) - Math.round(a.x)); val dy = Math.abs(Math.round(b.y) - Math.round(a.y))
        return dx <= 1 && dy <= 1 && dx + dy > 0
    }
    /** Every eased point lies on the straight line between the corners around it (within the pixel the approach
     * before a corner is moved to), moving forward. */
    private fun assertOnSegments(fast: List<ActionGesture.Point>, original: List<ActionGesture.Point>) {
        val marks = fast.indices.filter { i -> original.any { it.x == fast[i].x && it.y == fast[i].y } }
        marks.zipWithNext().forEach { (i, j) ->
            val a = fast[i]; val b = fast[j]
            var last = 0.0
            for (k in i + 1 until j) {
                val p = fast[k]
                val cross = (b.x - a.x) * (p.y - a.y) - (b.y - a.y) * (p.x - a.x)
                assertEquals(0.0, cross.toDouble() / maxOf(1.0, Math.hypot((b.x - a.x).toDouble(), (b.y - a.y).toDouble())), 1.0)
                val along = ((p.x - a.x) * (b.x - a.x) + (p.y - a.y) * (b.y - a.y)).toDouble()
                assertTrue(along >= last); last = along
            }
        }
        assertTrue(fast.zipWithNext().all { (a, b) -> a.ms < b.ms })
    }

    @Test fun dragSpeedKeepsTheShapeAndNeverCrowdsCornersWithinAFrame() {
        // A zigzag drawn at 20 ms per point: every corner must survive at every speed.
        val body = "version=2\nscreen=current\ntarget org.example.app\ndrag px 20 10,10 110,10 110,110 10,110 10,210 exact"
        val original = ActionDefinition.parse(body, screen)
        val drag = original.steps.single() as ActionDefinition.Step.Stroke
        assertSame(drag, drag.atDragSpeed(original.dragSpeed, screen))
        for (speed in listOf(1, 2, 4, 8, 16)) {
            val saved = ActionDefinition.parse("dragspeed=$speed\n$body", screen)
            assertEquals(speed, ActionDefinition.parse(saved.text).dragSpeed)
            val fast = drag.atDragSpeed(saved.dragSpeed, screen)
            assertTrue(fast.exact)
            val kept = corners(fast.path, drag.path)
            assertEquals(drag.path.map { it.x to it.y }, kept.map { it.x to it.y })
            // Corners never closer than a frame, never slower than 1× (these points are 20 ms apart at 1×), and every
            // sharp corner is held for CORNER_HOLD_MS before leaving it.
            val hold = if (speed == 1) 0L else ActionGesture.CORNER_HOLD_MS
            assertEquals(List(4) { (if (speed == 1) 20L else minOf(20L, ActionGesture.FRAME_MS)) + if (it == 0) 0L else hold },
                kept.zipWithNext().map { (a, b) -> b.ms - a.ms })
            assertOnSegments(fast.path, drag.path)
            assertEquals(fast.ms, fast.path.last().ms)
        }
        for (bad in listOf("0", "-1", "3", "9", "32", "x", "2\ndragspeed=4")) {
            rejects { ActionDefinition.parse("dragspeed=$bad\n$body", screen) }
        }
    }
    @Test fun dragSpeedDropsOnlyPointsOnTheLineAndKeepsStillTime() {
        val unit = ActionDefinition.Screen(1080, 2400, 0)
        // 61 points along a straight line over 1.2 s: only the ends are needed, so 8× is really 8×,
        // easing in and out between them (slow at both ends, fast in the middle).
        val line = (0..60).map { ActionGesture.Point(10f + it * 5, 50f, it * 20L) }
        val fastLine = ActionGesture.faster(line, 8, "px", unit)
        assertEquals(line.first().x to 50f, fastLine.first().let { it.x to it.y })
        assertEquals(line.last().x to 50f, fastLine.last().let { it.x to it.y })
        assertEquals(150L, fastLine.last().ms)
        assertTrue(fastLine.all { it.y == 50f })
        // 16× (1.2.177) halves a long straight line again; where 8× is already at FRAME_MS nothing changes.
        val line16 = ActionGesture.faster(line, 16, "px", unit)
        assertEquals(75L, line16.last().ms)
        assertEquals(line.last().x to 50f, line16.last().let { it.x to it.y })
        assertOnSegments(line16, listOf(line.first(), line.last()))
        assertTrue(fastLine.dropLast(2).drop(1).all { it.ms % ActionGesture.EASE_STEP_MS == 0L })
        // Into the end, the last EASE_STEP_MS moves one whole pixel, so Android's prediction cannot overshoot.
        val (beforeEnd, end) = fastLine.takeLast(2)
        assertEquals(ActionGesture.EASE_STEP_MS, end.ms - beforeEnd.ms)
        assertEquals(309f to 50f, beforeEnd.let { it.x to it.y })
        // On a slant with fractional corners the step is still one pixel on each axis after rounding, not zero.
        val slant = listOf(ActionGesture.Point(10.3f, 10.4f, 0), ActionGesture.Point(210.4f, 210.3f, 400))
        val fastSlant = ActionGesture.faster(slant, 8, "px", unit)
        assertTrue(pixelStep(fastSlant[fastSlant.lastIndex - 1], fastSlant.last()))
        val steps = fastLine.zipWithNext().map { (a, b) -> b.x - a.x }
        assertTrue(steps.first() < steps[steps.size / 2] && steps.last() < steps[steps.size / 2])
        assertOnSegments(fastLine, listOf(line.first(), line.last()))
        // A point 3 px off the line is a real bend and stays; 0.5 px is noise and goes.
        val bent = listOf(ActionGesture.Point(0f, 0f, 0), ActionGesture.Point(100f, 3f, 200), ActionGesture.Point(200f, 0f, 400))
        assertTrue(ActionGesture.faster(bent, 8, "px", unit).any { it.x == 100f && it.y == 3f })
        val flat = bent.map { it.copy(y = if (it.ms == 200L) 0.5f else 0f) }
        assertTrue(ActionGesture.faster(flat, 8, "px", unit).none { it.y == 0.5f })
        // A 600 ms hold before moving (long press) keeps its 600 ms with no movement; the move afterwards is faster.
        val press = listOf(ActionGesture.Point(300f, 300f, 0), ActionGesture.Point(301f, 300f, 300),
            ActionGesture.Point(300f, 301f, 600), ActionGesture.Point(700f, 300f, 1400))
        val fastPress = ActionGesture.faster(press, 8, "px", unit)
        assertEquals(listOf(0L, 600L), fastPress.take(2).map { it.ms })
        assertEquals(300f to 301f, fastPress[1].let { it.x to it.y })
        assertEquals(700L, fastPress.last().ms)
        // Percent coordinates are judged in pixels and returned unchanged.
        val percent = listOf(ActionGesture.Point(0f, 0f, 0), ActionGesture.Point(50f, 0.02f, 200), ActionGesture.Point(100f, 0f, 400))
        val fastPercent = ActionGesture.faster(percent, 2, "percent", unit)
        assertTrue(fastPercent.none { it.y == 0.02f })
        assertEquals(100f to 0f, fastPercent.last().let { it.x to it.y })
        // fling accelerates from the second-to-last point: it is kept, and its last stretch is not eased.
        val fastFling = ActionGesture.faster(line.take(3), 8, "px", unit, keepBeforeLast = true)
        assertEquals(line[1].x to line[1].y, fastFling[fastFling.lastIndex - 1].let { it.x to it.y })
        // A dense zigzag (a scribbled fill) keeps every corner at least a frame apart.
        val zigzag = (0..40).map { ActionGesture.Point(if (it % 2 == 0) 100f else 160f, 100f + it * 4, it * 60L) }
        val fastZigzag = ActionGesture.faster(zigzag, 8, "px", unit)
        assertEquals(fastZigzag, ActionGesture.faster(zigzag, 16, "px", unit))
        val zigzagCorners = corners(fastZigzag, zigzag)
        assertEquals(zigzag.map { it.x to it.y }, zigzagCorners.map { it.x to it.y })
        assertEquals(List(zigzagCorners.size - 1) { ActionGesture.FRAME_MS + if (it == 0) 0L else ActionGesture.CORNER_HOLD_MS },
            zigzagCorners.zipWithNext().map { (a, b) -> b.ms - a.ms })
        // A smooth curve gets no holds: no two points share a position.
        val circle = (0..64).map { ActionGesture.Point(500 + 200 * Math.cos(it * Math.PI / 32).toFloat(), 500 + 200 * Math.sin(it * Math.PI / 32).toFloat(), it * 20L) }
        val fastCircle = ActionGesture.faster(circle, 8, "px", unit)
        assertTrue(fastCircle.zipWithNext().none { (a, b) -> a.x == b.x && a.y == b.y })
        assertOnSegments(fastZigzag, zigzag)
        // Every corner is reached by a one-pixel step.
        val arrivals = fastZigzag.indices.filter { i -> i > 0 && zigzag.any { it.x == fastZigzag[i].x && it.y == fastZigzag[i].y } &&
            (fastZigzag[i - 1].x != fastZigzag[i].x || fastZigzag[i - 1].y != fastZigzag[i].y) }
        assertTrue(arrivals.isNotEmpty() && arrivals.all { i -> pixelStep(fastZigzag[i - 1], fastZigzag[i]) })
    }
    @Test fun generatedDragUsesRunSpeedWhileOtherStrokesKeepTheirTiming() {
        val strokes = ActionDefinition.fragment("drag px 20 1,2 3,4\nswipe px 1 2 3 4 300\ntap px 4 5",
            screen, "org.example.app").filterIsInstance<ActionDefinition.Step.Stroke>()
        assertEquals(20L, strokes.first().atDragSpeed(8, screen).ms)
        strokes.drop(1).forEach { assertSame(it, it.atDragSpeed(8, screen)) }
    }
    @Test fun coordinatesAndTargetRoundTripWithoutDependingOnCurrentDisplay() {
        val definition = parse("tap percent 50 50\nlong-press px 100 200 600\nswipe percent 50 80 50 20 400")
        assertEquals(definition, ActionDefinition.parse(definition.text))
        val first = definition.steps.first() as ActionDefinition.Step.Stroke
        assertEquals("org.example.app", first.target)
        assertEquals(listOf(539.5f, 1199.5f, 539.5f, 1199.5f), first.points(screen))
    }
    @Test fun launchSetsTargetForFollowingStrokesAndExplicitTargetCanChangeIt() {
        val definition = parse("launch org.example.other\ntap px 2 3\ntarget org.example.last\ntap px 4 5")
        assertEquals(listOf("org.example.other", "org.example.last"),
            definition.steps.filterIsInstance<ActionDefinition.Step.Stroke>().map { it.target })
    }
    @Test fun rejectsOutOfScreenNonFiniteMixedUnitsAndExcessiveDurations() {
        for (line in listOf("tap px 1080 10", "tap percent 101 20", "tap px -1 3", "tap px NaN 2",
            "tap px Infinity 2", "tap dp 1 2", "tap px 2", "tap px 2 3 4", "long-press px 1 2 499",
            "long-press px 1 2 3001", "swipe percent 0 0 50 50 0", "scroll 0 1000 50 50",
            "scroll -600 30001 50 50", "wait 30001")) rejects { parse(line) }
    }
    @Test fun dragPassesEveryPointWithoutLiftingAtAnEvenPace() {
        val definition = parse("drag px 80 100,200 300,200 300,600")
        assertEquals(definition, ActionDefinition.parse(definition.text))
        val stroke = definition.steps.single() as ActionDefinition.Step.Stroke
        assertEquals(160L, stroke.ms)
        assertEquals(listOf(ActionGesture.Point(100f, 200f, 0), ActionGesture.Point(300f, 200f, 80), ActionGesture.Point(300f, 600f, 160)),
            stroke.timedPoints(screen))
        assertEquals(1, stroke.tracks(screen).size)
        // 百分率でも同じ場所を指す。
        val percent = (parse("drag percent 100 0,0 100,100").steps.single() as ActionDefinition.Step.Stroke).timedPoints(screen)
        assertEquals(listOf(0f, 0f, 1079f, 2399f), listOf(percent[0].x, percent[0].y, percent[1].x, percent[1].y))
        for (line in listOf("drag px 80 1,2", "drag px 19 1,2 3,4", "drag px 1001 1,2 3,4", "drag dp 80 1,2 3,4",
            "drag px 80 1,2 3", "drag px 80 1,2 1080,4", "drag px 1000 " + List(32) { "1,$it" }.joinToString(" "),
            "drag px 20 " + List(257) { "1,$it" }.joinToString(" "))) rejects { parse(line) }
    }
    @Test fun geometryIsRequiredForCoordinateActions() {
        rejects { ActionDefinition.parse("version=1\ntap px 1 2") }
        rejects { ActionDefinition.parse("version=1\ntarget org.example.app\ntap px 1 2") }
        assertNull(ActionDefinition.parse("version=1\nwait 20\nkey back").screen)
    }
    @Test fun unspecifiedAndCurrentTargetsRoundTripWithoutInventingAnApp() {
        for (version in listOf(1, 2)) {
            val source = "version=$version\nscreen=current\ntap px 1 2\nscroll -600 1000 50 50"
            val parsed = ActionDefinition.parse(source, screen)
            assertEquals(ActionDefinition.CURRENT_TARGET, (parsed.steps[0] as ActionDefinition.Step.Stroke).target)
            assertEquals(ActionDefinition.CURRENT_TARGET, (parsed.steps[1] as ActionDefinition.Step.Scroll).target)
            assertEquals(parsed, ActionDefinition.parse(parsed.text))
            assertFalse(parsed.text.contains("target "))
        }
        val parsed = parse("tap px 1 2\ntarget current\ntap px 3 4\nlaunch org.example.other\ntap px 5 6")
        assertEquals(listOf("org.example.app", "current", "org.example.other"),
            parsed.steps.filterIsInstance<ActionDefinition.Step.Stroke>().map { it.target })
        rejects { parse("launch current") }
        rejects { parse("target currnet\ntap px 1 2") }
    }
    @Test fun rejectsDuplicateHeadersUnknownStepsAndUnboundedFiles() {
        for (text in listOf("version=3\nwait 0", "version=1\nversion=1\nwait 0", "version=1\ntimeout=301\nwait 0", "version=1\ntimeout=-1\nwait 0",
            "version=1\nunknown 20", "version=1\ncommand", "version=1\nwait 0\nscreen=10x10@0",
            "version=1\n" + "wait 0\n".repeat(65), "version=1\ncommand " + "a".repeat(65536))) {
            rejects { ActionDefinition.parse(text) }
        }
    }
    @Test fun timeoutZeroMeansNoLimit() {
        assertTrue(ActionDefinition.parse("version=1\ntimeout=0\nwait 0").unlimited)
        assertFalse(ActionDefinition.parse("version=1\ntimeout=1\nwait 0").unlimited)
    }
    @Test fun shellArgumentsRemainLiteralInDefinitions() {
        val command = "printf '%s' \"a=b; "+'$'+"(printf x)\""
        val definition = ActionDefinition.parse("version=1\ncommand $command")
        assertEquals(command, (definition.steps.single() as ActionDefinition.Step.Command).text)
    }

    @Test fun trailingCommentsNeedSpaceOnBothSidesAndKeepShellAndHeadersIntact() {
        val definition = ActionDefinition.parse("version=2 # 見出しの説明\nscreen=current  # 画面\ntarget org.example.app\n" +
            "wait 800 # 待つ\nrepeat 2   # 2 回\n  click text=#5\n  click text=No. #\nend # ここまで\nkey back #\n" +
            "command echo a # シェルに渡す\nif charging # 充電中\n  wait 1\nelse # でなければ\n  wait 2\nend", screen)
        val steps = definition.steps
        assertEquals(ActionDefinition.Step.Wait(800), steps[0])
        val body = (steps[1] as ActionDefinition.Step.Repeat).body.map { (it as ActionDefinition.Step.Ui).selector }
        assertEquals(listOf(ActionSelector.parse("text=#5"), ActionSelector.parse("text=No.")), body)
        assertEquals(ActionDefinition.Step.Key("back"), steps[2])
        assertEquals("echo a # シェルに渡す", (steps[3] as ActionDefinition.Step.Command).text)
        assertTrue(steps[4] is ActionDefinition.Step.Branch)
        // screen=current は寸法に置き換わり、行末のコメントは残る。
        assertTrue(definition.text.startsWith("version=2 # 見出しの説明\nscreen=1080x2400@0  # 画面\n"))
        assertEquals(definition, ActionDefinition.parse(definition.text))
    }
    @Test fun commentPositionRule() {
        assertEquals(2, ActionDefinition.commentStart("  # 全体"))
        assertEquals(9, ActionDefinition.commentStart("wait 800 # x"))
        assertEquals(9, ActionDefinition.commentStart("wait 800\t#"))
        assertNull(ActionDefinition.commentStart("click text=#5"))
        assertNull(ActionDefinition.commentStart("click text=a#b"))
        assertNull(ActionDefinition.commentStart("  command echo # x"))
        assertEquals("wait 800", ActionDefinition.code("  wait 800   # x"))
    }
}
