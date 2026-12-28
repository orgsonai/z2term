package com.zerotoship.z2term.service

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * 電池と CPU の記録 (1.2.200) の、Android に触らない部分。記録そのものは [UsageRecorder]。
 *
 * 1 時間を 1 つの [Hour] にまとめ、`~/.z2term/usage.jsonl` に 1 行ずつ足す。
 *
 * ⚠ **電池の減りは端末全体の値**。アプリごとの電池の量 (mAh) を、Android は一般のアプリに教えない。
 * z2term の分として出せるのは CPU 時間・通信・眠らせなかった時間で、換算した「z2term の mAh」は出さない。
 */
object UsageLog {

    const val HOUR_MS = 3_600_000L

    /** 1 時間に残すプロセスの数。残りは [OTHER] にまとめる。 */
    const val KEEP_PROCESSES = 15

    /** アプリ本体の名前。表示のときに言葉へ替える。 */
    const val APP = "@app"

    /** [KEEP_PROCESSES] に入らなかった分。 */
    const val OTHER = "@other"

    /** 「この名前のプロセスが起こして、もう終わった子」の印。名前の後ろに付く。 */
    const val CHILDREN = "+"

    /** 2 回の計測の間に増えた量。時間はどれもミリ秒。 */
    data class Delta(
        val spanMs: Long = 0,
        val sleptMs: Long = 0,
        val screenMs: Long = 0,
        val lockMs: Long = 0,
        val sshMs: Long = 0,
        /** 減った残量 (%) と充電で増えた残量 (%)。 */
        val dropPct: Long = 0,
        val gainPct: Long = 0,
        /** 減った量と充電で増えた量 (µAh)。端末が教えないときは 0。 */
        val dropUah: Long = 0,
        val gainUah: Long = 0,
        val rxBytes: Long = 0,
        val txBytes: Long = 0,
        val txPackets: Long = 0,
        val cpu: Map<String, Long> = emptyMap(),
    ) {
        val cpuMs: Long get() = cpu.values.sum()

        operator fun plus(o: Delta) = Delta(
            spanMs + o.spanMs, sleptMs + o.sleptMs, screenMs + o.screenMs, lockMs + o.lockMs, sshMs + o.sshMs,
            dropPct + o.dropPct, gainPct + o.gainPct, dropUah + o.dropUah, gainUah + o.gainUah,
            rxBytes + o.rxBytes, txBytes + o.txBytes, txPackets + o.txPackets,
            (cpu.keys + o.cpu.keys).associateWith { (cpu[it] ?: 0L) + (o.cpu[it] ?: 0L) },
        )

        private fun map(f: (Long) -> Long) = Delta(
            f(spanMs), f(sleptMs), f(screenMs), f(lockMs), f(sshMs), f(dropPct), f(gainPct), f(dropUah), f(gainUah),
            f(rxBytes), f(txBytes), f(txPackets), cpu.mapValues { f(it.value) }.filterValues { it > 0 },
        )

        /** 全体 [whole] のうち [from]〜[to] の分。端数は分けた合計が元と同じになるように配る。 */
        internal fun slice(from: Long, to: Long, whole: Long): Delta =
            map { v -> Math.round(v.toDouble() * to / whole) - Math.round(v.toDouble() * from / whole) }
    }

    /** [start] (UNIX 時刻・ミリ秒) から 1 時間の記録。 */
    data class Hour(val start: Long, val delta: Delta) {
        /** 1 行の JSON。自分で書いて自分で読む形なので、入れるのは数と名前だけ。 */
        fun json(): String {
            val head = listOf("ts" to start) + FIELDS.map { (k, get) -> k to get(delta) }
            // 名前に " や \ が入ると行が壊れるので、その字だけ替える。
            val cpu = top(delta.cpu, KEEP_PROCESSES).map { (k, v) -> k.replace(UNSAFE, "_") to v }
            fun join(l: List<Pair<String, Long>>) = l.joinToString(",") { (k, v) -> "\"$k\":$v" }
            return "{${join(head)},\"cpu_ms\":{${join(cpu)}}}"
        }
    }

    private val UNSAFE = Regex("[\"\\\\\\p{Cntrl}]")
    private val PAIR = Regex("\"([^\"]*)\":(-?\\d+)")
    private val FIELDS: List<Pair<String, (Delta) -> Long>> = listOf(
        "span_ms" to { it.spanMs }, "slept_ms" to { it.sleptMs }, "screen_ms" to { it.screenMs },
        "lock_ms" to { it.lockMs }, "ssh_ping_ms" to { it.sshMs },
        "drop_pct" to { it.dropPct }, "gain_pct" to { it.gainPct },
        "drop_uah" to { it.dropUah }, "gain_uah" to { it.gainUah },
        "rx_bytes" to { it.rxBytes }, "tx_bytes" to { it.txBytes }, "tx_packets" to { it.txPackets },
    )

    /** [Hour.json] の 1 行を読む。途中で切れた行は null。 */
    fun parse(line: String): Hour? {
        val cut = line.indexOf(",\"cpu_ms\":{")
        if (cut < 0 || !line.endsWith("}}")) return null
        fun pairs(t: String) = PAIR.findAll(t).associate { it.groupValues[1] to (it.groupValues[2].toLongOrNull() ?: 0L) }
        val h = pairs(line.substring(0, cut))
        val v = FIELDS.map { (k, _) -> h[k] ?: 0L }
        return Hour(
            h["ts"] ?: return null,
            Delta(v[0], v[1], v[2], v[3], v[4], v[5], v[6], v[7], v[8], v[9], v[10], v[11], pairs(line.substring(cut + 11))),
        )
    }

    /**
     * [end] で終わる計測 [d] を、かかった時間の割合で 1 時間ごとに分ける。端末が眠っていると計測の間が
     * 何時間も空くので、最後の 1 時間へまとめて載せると、その時間だけ急に減ったように見える。
     */
    fun split(end: Long, d: Delta): List<Hour> {
        if (d.spanMs <= 0) return emptyList()
        val begin = end - d.spanMs
        val out = ArrayList<Hour>()
        var t = begin
        while (t < end) {
            val hour = Math.floorDiv(t, HOUR_MS) * HOUR_MS
            val next = minOf(end, hour + HOUR_MS)
            out += Hour(hour, d.slice(t - begin, next - begin, d.spanMs))
            t = next
        }
        return out
    }

    /** 同じ [Hour.start] のものを足し合わせ、古い順に並べる。 */
    fun merge(hours: List<Hour>): List<Hour> =
        hours.groupBy { it.start }.toSortedMap().map { (s, l) -> Hour(s, l.map { it.delta }.reduce(Delta::plus)) }

    /** 多い順に [n] 個。残りは [OTHER] へ。 */
    fun top(cpu: Map<String, Long>, n: Int): List<Pair<String, Long>> {
        val sorted = cpu.filter { it.key != OTHER && it.value > 0 }.toList().sortedByDescending { it.second }
        val rest = sorted.drop(n).sumOf { it.second } + (cpu[OTHER] ?: 0L)
        return sorted.take(n) + if (rest > 0) listOf(OTHER to rest) else emptyList()
    }

    /**
     * 見せるときの 1 行 (1.2.211)。[ms] は自分の分と、そこから実行してもう終わった分 [startedMs] の合計。
     * 記録では「sh」と「sh+」に分かれている。別々の行に並べると、同じものが 2 回出て、違いも分からない。
     */
    data class Use(val name: String, val ms: Long, val startedMs: Long)

    /** 名前ごとにまとめ、多い順に [n] 個。残りは [OTHER] へ。 */
    fun uses(cpu: Map<String, Long>, n: Int): List<Use> {
        val started = HashMap<String, Long>()
        val total = HashMap<String, Long>()
        for ((key, ms) in cpu) {
            val name = key.removeSuffix(CHILDREN)
            total.merge(name, ms, Long::plus)
            if (key != name) started.merge(name, ms, Long::plus)
        }
        return top(total, n).map { (name, ms) -> Use(name, ms, if (name == OTHER) 0L else started[name] ?: 0L) }
    }

    /** [part] が [whole] の何 % か。0 より多くて 1 % に満たないものは `<1%`。 */
    fun percent(part: Long, whole: Long): String {
        if (whole <= 0 || part <= 0) return "0%"
        val p = Math.round(part * 100.0 / whole)
        return if (p == 0L) "<1%" else "$p%"
    }

    // --- プロセスごとの CPU 時間 ---

    /**
     * `/proc/<pid>/stat` から読んだ 1 つ。[own] は自分の、[reaped] は終わった子の CPU 時間 (どちらも累計・tick)。
     * pid は使い回されるので、開始時刻 [started] も合わせて同じものか見る。
     */
    data class Proc(val pid: Int, val parent: Int, val started: Long, val name: String, val own: Long, val reaped: Long)

    /** `/proc/<pid>/stat` の 1 行。名前には空白や括弧が入りうるので、最後の `)` で切る。 */
    fun parseStat(line: String): Proc? = runCatching {
        val open = line.indexOf('(')
        val close = line.lastIndexOf(')')
        val f = line.substring(close + 2).trim().split(' ')
        Proc(
            pid = line.substring(0, open).trim().toInt(),
            parent = f[1].toInt(),
            started = f[19].toLong(),
            name = line.substring(open + 1, close),
            own = f[11].toLong() + f[12].toLong(),
            reaped = f[13].toLong() + f[14].toLong(),
        )
    }.getOrNull()

    /**
     * 前回 [before] から今回 [now] までに使った CPU 時間 (tick) を、名前ごとに返す。
     *
     * すぐ終わるコマンドは計測の間に生まれて消えるので、親の「終わった子の合計」で数える ([CHILDREN])。
     * ⚠ 前回見えていた子が終わると、その子の**最初からの累計**が親に足される。前回までに数えた分を引かないと 2 重になる。
     */
    fun cpuTicks(before: Collection<Proc>, now: Collection<Proc>): Map<String, Long> {
        val old = before.associateBy { it.pid to it.started }
        val live = now.associateBy { it.pid }
        val oldByPid = before.associateBy { it.pid }
        val alive = now.mapTo(HashSet()) { it.pid to it.started }
        // 終わったものの数え済みの分を、まだ生きている一番近い先祖に付ける。
        val counted = HashMap<Int, Long>()
        for (p in before) {
            if ((p.pid to p.started) in alive) continue
            var up = p.parent
            var hops = 0
            while (hops++ < 64) {
                val anc = oldByPid[up] ?: break
                if ((anc.pid to anc.started) in alive) {
                    counted[up] = (counted[up] ?: 0L) + p.own + p.reaped
                    break
                }
                up = anc.parent
            }
        }
        val out = HashMap<String, Long>()
        for (p in live.values) {
            val o = old[p.pid to p.started]
            val own = p.own - (o?.own ?: 0L)
            val kids = p.reaped - (o?.reaped ?: 0L) - (counted[p.pid] ?: 0L)
            if (own > 0) out.merge(p.name, own, Long::plus)
            if (kids > 0) out.merge(p.name + CHILDREN, kids, Long::plus)
        }
        return out
    }

    // --- 見せる形 ---

    /** 表の 1 行。[label] は時刻か日付。 */
    data class Row(val label: String, val start: Long, val delta: Delta)

    private val HOUR_LABEL = DateTimeFormatter.ofPattern("MM-dd HH:00", Locale.US)

    fun byHour(hours: List<Hour>, zone: ZoneId): List<Row> =
        merge(hours).map { Row(HOUR_LABEL.format(Instant.ofEpochMilli(it.start).atZone(zone)), it.start, it.delta) }

    fun byDay(hours: List<Hour>, zone: ZoneId): List<Row> =
        merge(hours).groupBy { dayOf(it.start, zone) }
            .map { (day, l) -> Row(day.toString(), l.first().start, l.map { it.delta }.reduce(Delta::plus)) }

    fun dayOf(ts: Long, zone: ZoneId): LocalDate = Instant.ofEpochMilli(ts).atZone(zone).toLocalDate()

    /** `時:分:秒`。どの言語でも同じ形で出す。 */
    fun clock(ms: Long): String {
        val s = (ms + 500) / 1000
        return String.format(Locale.US, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60)
    }

    fun mb(bytes: Long): String = String.format(Locale.US, "%.1f MB", bytes / 1_000_000.0)

    /** 残量の動きだけ: `-2%`。充電した時間は `+` も並べる。 */
    fun batteryPercent(d: Delta): String =
        listOfNotNull("-${d.dropPct}%".takeIf { d.dropPct > 0 }, "+${d.gainPct}%".takeIf { d.gainPct > 0 })
            .joinToString(" ").ifEmpty { "0%" }

    /** `-2% (-104 mAh)`。充電した時間は `+` も並べる。どちらも無ければ `0%`。 */
    fun battery(d: Delta): String {
        fun part(sign: String, pct: Long, uah: Long): String? {
            val mah = Math.round(uah / 1000.0)
            if (pct <= 0 && mah <= 0) return null
            return "$sign$pct%" + if (mah > 0) " ($sign$mah mAh)" else ""
        }
        return listOfNotNull(part("-", d.dropPct, d.dropUah), part("+", d.gainPct, d.gainUah))
            .joinToString(" ").ifEmpty { "0%" }
    }

    /** 端末に出す表。見出しは桁をそろえるため英字にし、意味は [legend] で添える。 */
    fun table(rows: List<Row>, legend: List<Pair<String, String>>, processes: List<Use>, started: String, heading: String): String {
        val head = listOf("time", "batt", "mAh", "cpu", "lock", "ssh", "sleep", "net")
        fun signed(drop: Long, gain: Long) = when {
            drop > 0 && gain > 0 -> "-$drop/+$gain"
            gain > 0 -> "+$gain"
            drop > 0 -> "-$drop"
            else -> "0"
        }
        val body = rows.map { r ->
            val d = r.delta
            listOf(
                r.label, signed(d.dropPct, d.gainPct) + "%",
                signed(Math.round(d.dropUah / 1000.0), Math.round(d.gainUah / 1000.0)),
                clock(d.cpuMs), clock(d.lockMs), clock(d.sshMs), clock(d.sleptMs), mb(d.rxBytes + d.txBytes),
            )
        }
        val all = listOf(head) + body
        val width = head.indices.map { i -> all.maxOf { it[i].length } }
        val lines = all.map { cells ->
            cells.mapIndexed { i, c -> if (i == 0) c.padEnd(width[i]) else c.padStart(width[i]) }.joinToString("  ").trimEnd()
        }
        val key = legend.map { (k, v) -> "  ${k.padEnd(5)} $v" }
        val whole = processes.sumOf { it.ms }
        val procs = processes.flatMap { u ->
            listOf("  ${clock(u.ms).padStart(9)}  ${percent(u.ms, whole).padStart(4)}  ${u.name}") +
                if (u.startedMs > 0) listOf(" ".repeat(19) + "└ $started ${clock(u.startedMs)}") else emptyList()
        }
        return (lines + "" + key + "" + heading + procs).joinToString("\n")
    }
}
