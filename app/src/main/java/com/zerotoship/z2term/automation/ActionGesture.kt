package com.zerotoship.z2term.automation

import java.math.BigDecimal
import java.math.RoundingMode
import kotlin.math.hypot
import kotlin.math.roundToInt

/** Positions and elapsed times for one continuous touch, through the actual lift-off. */
internal object ActionGesture {
    const val MAX_MS = 30_000L
    const val MAX_POINTS = 2048
    const val SAMPLE_MS = 16L
    val EASINGS = listOf("linear", "accelerate", "decelerate")
    data class Point(val x: Float, val y: Float, val ms: Long)

    fun parse(unit: String, text: String, startsAtZero: Boolean = true): List<Point> {
        require(unit in setOf("px", "percent")) { "Coordinate unit must be px or percent" }
        val maximum = if (unit == "percent") 100f else 32767f
        val tokens = text.trim().split(Regex("\\s+"))
        require(tokens.size in 2..MAX_POINTS) { "Freehand swipe requires 2..$MAX_POINTS points" }
        val points = tokens.map { token ->
            val parts = token.split(',')
            require(parts.size == 3) { "Freehand points use X,Y,MS" }
            fun coordinate(index: Int) = parts[index].toFloatOrNull()?.also {
                require(it.isFinite() && it in 0f..maximum) { "Invalid freehand coordinate" }
            } ?: throw IllegalArgumentException("Invalid freehand coordinate")
            val ms = parts[2].toLongOrNull()
            require(ms != null && ms in 0..MAX_MS) { "Freehand time must be 0..$MAX_MS ms" }
            Point(coordinate(0), coordinate(1), ms)
        }
        require((!startsAtZero || points.first().ms == 0L) && points.zipWithNext().all { (a, b) -> a.ms < b.ms }) {
            "Freehand time must start at zero and increase at each point"
        }
        return points
    }

    fun line(x1: Float, y1: Float, x2: Float, y2: Float, ms: Long, easing: String): List<Point> {
        if (easing == "linear") return listOf(Point(x1, y1, 0), Point(x2, y2, ms))
        val times = (0L until ms step SAMPLE_MS).toList() + ms
        return times.map { time ->
            val t = time.toFloat() / ms
            val distance = if (easing == "accelerate") t * t else 1 - (1 - t) * (1 - t)
            Point(x1 + (x2 - x1) * distance, y1 + (y2 - y1) * distance, time)
        }
    }

    /**
     * なぞる速度 (1.2.151). Apps commonly read only the newest position once per frame, so points
     * closer together than a frame are lost and corners are cut. Speed therefore never comes from
     * crowding points: a kept point stays at least [FRAME_MS] after the previous one (a 16.7 ms
     * frame at 60 Hz plus margin, so two points never share a frame; at 16 ms they beat against the
     * frames and dense scribbles lost corners), and never later than at 1×. It comes from shortening longer intervals and from
     * dropping points that the straight line between their neighbours already passes within
     * [FAST_TOLERANCE_PX]. A finger held still for [STILL_MS] or longer keeps its time (long press,
     * hovering, stopping before release), since moving nowhere faster gains nothing.
     * Each sped-up stretch eases in and out (smoothstep, a point every [EASE_STEP_MS]) in the same
     * time: Android hands apps a position predicted up to 8 ms ahead, so a corner passed
     * at full speed is overshot (scribbled fills poked out past their edge); slowing into every kept
     * point, as a hand does, keeps the prediction on the corner while the straight middle runs fast.
     * [keepBeforeLast]: `fling` accelerates from the second-to-last point, so it must stay and its
     * last stretch is not eased.
     */
    fun faster(points: List<Point>, speed: Int, unit: String, screen: ActionDefinition.Screen,
               keepBeforeLast: Boolean = false): List<Point> {
        if (speed == 1 || points.size < 2) return points
        val px = convert(points, unit, "px", screen)
        fun distance(a: Point, b: Point) = hypot((b.x - a.x).toDouble(), (b.y - a.y).toDouble())
        val keep = BooleanArray(points.size)
        keep[0] = true; keep[points.lastIndex] = true
        if (keepBeforeLast) keep[points.lastIndex - 1] = true
        // Still runs: every point within STILL_PX of the run's first point, lasting STILL_MS or more.
        val stillFrom = BooleanArray(points.size)
        var i = 0
        while (i < px.lastIndex) {
            var j = i
            while (j < px.lastIndex && distance(px[i], px[j + 1]) <= STILL_PX) j++
            if (j > i && px[j].ms - px[i].ms >= STILL_MS) {
                keep[i] = true; keep[j] = true
                stillFrom[i] = true
                i = j
            } else i++
        }
        // Between fixed points, keep only what a straight line would miss (Ramer–Douglas–Peucker).
        val anchors = keep.indices.filter { keep[it] }
        val stack = ArrayDeque<Pair<Int, Int>>()
        anchors.zipWithNext().forEach { (a, b) -> if (!stillFrom[a]) stack.addLast(a to b) }
        while (stack.isNotEmpty()) {
            val (a, b) = stack.removeLast()
            if (b - a < 2) continue
            var far = -1
            var farthest = FAST_TOLERANCE_PX
            for (k in a + 1 until b) {
                val d = segmentDistance(px[k], px[a], px[b])
                if (d > farthest) { farthest = d; far = k }
            }
            if (far < 0) continue
            keep[far] = true
            stack.addLast(a to far); stack.addLast(far to b)
        }
        val kept = keep.indices.filter { keep[it] }
        val out = ArrayList<Point>(kept.size)
        out += points[kept.first()].copy(ms = 0)
        kept.zipWithNext().forEachIndexed { index, (a, b) ->
            val original = points[b].ms - points[a].ms
            val interval = if (stillFrom[a]) original
                else minOf(original, maxOf(FRAME_MS, (original + speed / 2) / speed))
            val from = out.last()
            val to = points[b].copy(ms = from.ms + interval)
            val flingEnd = keepBeforeLast && index == kept.lastIndex - 1
            val next = kept.getOrNull(index + 2)
            val corner = !stillFrom[b] && !flingEnd && (next == null || (!stillFrom[a] && sharp(px[a], px[b], px[next])))
            if (!stillFrom[a] && !flingEnd && (from.x != to.x || from.y != to.y)) {
                // Into every kept point, the last EASE_STEP_MS moves one screen pixel (1.2.162):
                // Android predicts up to 8 ms ahead from the last two touches, so a faster last step overshoots.
                // Touches are sent in whole pixels (ActionGesturePlan), so the step is taken between whole pixels:
                // a step under a pixel rounds onto the corner, is dropped as standing still, and the fast step
                // before it becomes the last one again.
                val fromPx = px[a]; val toPx = px[b]
                val length = hypot((toPx.x - fromPx.x).toDouble(), (toPx.y - fromPx.y).toDouble())
                val tail = !stillFrom[b] && interval >= 2 * EASE_STEP_MS && length >= APPROACH_MIN_PX
                val end = if (!tail) to else {
                    val ux = (toPx.x - fromPx.x) / length; val uy = (toPx.y - fromPx.y) / length
                    val near = Point((toPx.x.roundToInt() - ux.roundToInt()).toFloat(),
                        (toPx.y.roundToInt() - uy.roundToInt()).toFloat(), to.ms - EASE_STEP_MS)
                    convert(listOf(near), "px", unit, screen).single()
                }
                val span = end.ms - from.ms
                var t = EASE_STEP_MS
                while (t < span) {
                    val u = t.toFloat() / span
                    val eased = u * u * (3 - 2 * u)
                    out += Point(from.x + (end.x - from.x) * eased, from.y + (end.y - from.y) * eased, from.ms + t)
                    t += EASE_STEP_MS
                }
                if (tail) out += end
            }
            out += to
            // A sharp corner (1.2.162): stay on it for a frame. Android predicts the next position from the last
            // two touches; arriving at speed, the prediction runs past the corner (a spike) or the samples around
            // it cut it off. Standing still makes the corner itself the last position the app reads.
            if (corner && next != null) out += to.copy(ms = to.ms + CORNER_HOLD_MS)
        }
        return out
    }
    /** Whether the path turns by more than [CORNER_DEGREES] at [b]. */
    private fun sharp(a: Point, b: Point, c: Point): Boolean {
        val ux = (b.x - a.x).toDouble(); val uy = (b.y - a.y).toDouble()
        val vx = (c.x - b.x).toDouble(); val vy = (c.y - b.y).toDouble()
        val lengths = hypot(ux, uy) * hypot(vx, vy)
        return lengths > 0 && (ux * vx + uy * vy) / lengths < Math.cos(Math.toRadians(CORNER_DEGREES))
    }
    const val FAST_TOLERANCE_PX = 1.0
    const val FRAME_MS = 24L
    const val EASE_STEP_MS = 8L
    const val CORNER_HOLD_MS = 24L
    /** A stretch shorter than this (screen px) gets no one-pixel approach before a sharp corner or the end. */
    const val APPROACH_MIN_PX = 4.0
    const val CORNER_DEGREES = 45.0
    const val STILL_PX = 1.5
    /** Android treats a pointer that has not moved for this long as stopped (no fling velocity). */
    const val STILL_MS = 40L

    private fun segmentDistance(p: Point, a: Point, b: Point): Double {
        val dx = (b.x - a.x).toDouble(); val dy = (b.y - a.y).toDouble()
        val length = dx * dx + dy * dy
        val t = if (length == 0.0) 0.0 else (((p.x - a.x) * dx + (p.y - a.y) * dy) / length).coerceIn(0.0, 1.0)
        return hypot(p.x - a.x - t * dx, p.y - a.y - t * dy)
    }

    fun coordinate(value: Float): String = BigDecimal(value.toString()).setScale(3, RoundingMode.HALF_UP)
        .stripTrailingZeros().toPlainString()
    fun encode(points: List<Point>) = points.joinToString(" ") { "${coordinate(it.x)},${coordinate(it.y)},${it.ms}" }
    fun convert(points: List<Point>, from: String, to: String, screen: ActionDefinition.Screen): List<Point> =
        points.map {
            fun axis(value: Float, extent: Int) = when {
                from == to -> value
                to == "percent" -> value * 100 / (extent - 1).coerceAtLeast(1)
                else -> value * (extent - 1) / 100
            }
            it.copy(x = axis(it.x, screen.width), y = axis(it.y, screen.height))
        }
    fun speed(points: List<Point>): Float = if (points.size < 2 || points.last().ms == 0L) 0f else
        points.zipWithNext().sumOf { (a, b) -> hypot((b.x - a.x).toDouble(), (b.y - a.y).toDouble()) }
            .toFloat() * 1000 / points.last().ms

    /** Sample at most once per 16 ms; always retain the real release time and position. */
    class Recording {
        private val samples = mutableListOf<Point>()
        val points: List<Point> get() = samples
        fun add(x: Float, y: Float, elapsedMs: Long, up: Boolean = false) {
            require(elapsedMs in 0..MAX_MS) { "Freehand swipe exceeds $MAX_MS ms" }
            val time = if (up) elapsedMs.coerceAtLeast(1) else elapsedMs
            val previous = samples.lastOrNull()
            if (previous != null) {
                if (time < previous.ms || (!up && time - previous.ms < SAMPLE_MS)) return
                if (time == previous.ms) { samples[samples.lastIndex] = Point(x, y, time); return }
            }
            require(samples.size < MAX_POINTS) { "Too many freehand points" }
            samples += Point(x, y, time)
        }
    }
}
