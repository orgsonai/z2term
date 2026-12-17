package com.zerotoship.z2term.core

import com.zerotoship.z2term.emulator.TerminalEmulator
import com.zerotoship.z2term.emulator.Utf8Decoder
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStreamWriter
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * 端末ログ (⚪) の「再生用の記録」と、それを使う「ドライラン」(1.2.72・利用者の要望)。
 *
 * 記録の仕組み ([ScreenLineRecorder]) がうまく書けない出力に出会ったとき、その場の出力をあとから何度でも
 * 同じに流し直して、読みやすい形の記録がどうなるかを確かめるためのもの。不具合の再現と、直した後の確かめに使う。
 *
 * **形は asciicast v2 に合わせる** (端末の録画でよく使われる公開の形。他の再生ソフトでも開ける。利用者の決定)。
 * 形を合わせただけで、外のライブラリやコードは使っていない。1 行目が見出しの JSON、2 行目からが 1 行 1 つの出来事:
 * ```
 * {"version": 2, "width": 46, "height": 40, "timestamp": 1765900000}
 * [0.012345, "o", "画面への出力 (UTF-8 の文字列)"]
 * [3.500000, "r", "80x24"]          ← 画面の大きさが変わった (列x行)
 * ```
 * 入力 (キー) は取らない (パスワードが入るため。再現には出力と大きさで足りる)。
 */
internal object Cast {
    /** 見出しの 1 行。 */
    fun header(cols: Int, rows: Int, epochSeconds: Long): String =
        "{\"version\": 2, \"width\": $cols, \"height\": $rows, \"timestamp\": $epochSeconds, " +
            "\"env\": {\"TERM\": \"xterm-256color\"}}"

    /** 出来事の 1 行。[seconds] は記録を始めてからの秒。 */
    fun event(seconds: Double, type: String, data: String): String =
        "[" + String.format(java.util.Locale.US, "%.6f", seconds) + ", " + quote(type) + ", " + quote(data) + "]"

    /** JSON の文字列。制御文字は \\uXXXX で書く (エスケープ文字 ESC も)。 */
    fun quote(s: String): String {
        val sb = StringBuilder(s.length + 16).append('"')
        for (c in s) {
            when (c) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> if (c < ' ' || c == '\u007f') sb.append(String.format(java.util.Locale.US, "\\u%04x", c.code)) else sb.append(c)
            }
        }
        return sb.append('"').toString()
    }

    /** 読んだ記録。 */
    class Recording(val cols: Int, val rows: Int, val events: List<Event>)

    /** 1 つの出来事。[type] は "o" (出力) / "r" (大きさ) / ほか (読み飛ばす)。 */
    class Event(val seconds: Double, val type: String, val data: String)

    /**
     * 記録を読む。壊れた行 (書いている途中で止まった最後の行など) は読み飛ばし、数を [skipped] へ。
     * 見出しが無い・大きさが読めないときは [IllegalArgumentException]。
     */
    fun read(reader: BufferedReader, skipped: IntArray = IntArray(1)): Recording {
        val head = reader.readLine() ?: throw IllegalArgumentException("empty recording")
        val cols = Regex("\"width\"\\s*:\\s*(\\d+)").find(head)?.groupValues?.get(1)?.toIntOrNull()
        val rows = Regex("\"height\"\\s*:\\s*(\\d+)").find(head)?.groupValues?.get(1)?.toIntOrNull()
        if (!head.trimStart().startsWith("{") || cols == null || rows == null || cols !in 1..2000 || rows !in 1..2000)
            throw IllegalArgumentException("not an asciicast v2 recording (no width/height in the first line)")
        val events = ArrayList<Event>()
        while (true) {
            val line = reader.readLine() ?: break
            if (line.isBlank()) continue
            val e = parseEvent(line)
            if (e == null) skipped[0]++ else events += e
        }
        return Recording(cols, rows, events)
    }

    /** `[秒, "種類", "中身"]` を読む。読めなければ null。 */
    fun parseEvent(line: String): Event? {
        var i = line.indexOf('[').takeIf { it >= 0 } ?: return null
        i++
        val comma = line.indexOf(',', i).takeIf { it > i } ?: return null
        val seconds = line.substring(i, comma).trim().toDoubleOrNull() ?: return null
        val type = readString(line, comma + 1) ?: return null
        val afterType = line.indexOf(',', type.second).takeIf { it >= 0 } ?: return null
        val data = readString(line, afterType + 1) ?: return null
        return Event(seconds, type.first, data.first)
    }

    /** [from] から最初の JSON の文字列を読む。中身と、閉じた引用符の次の位置。 */
    private fun readString(s: String, from: Int): Pair<String, Int>? {
        var i = s.indexOf('"', from).takeIf { it >= 0 } ?: return null
        i++
        val sb = StringBuilder()
        while (i < s.length) {
            val c = s[i]
            when {
                c == '"' -> return sb.toString() to i + 1
                c == '\\' -> {
                    if (i + 1 >= s.length) return null
                    when (val e = s[i + 1]) {
                        'n' -> sb.append('\n')
                        'r' -> sb.append('\r')
                        't' -> sb.append('\t')
                        'b' -> sb.append('\b')
                        'f' -> sb.append('\u000c')
                        '"', '\\', '/' -> sb.append(e)
                        'u' -> {
                            if (i + 6 > s.length) return null
                            sb.append(s.substring(i + 2, i + 6).toIntOrNull(16)?.toChar() ?: return null)
                            i += 4
                        }
                        else -> return null
                    }
                    i += 2
                }
                else -> { sb.append(c); i++ }
            }
        }
        return null
    }

    /** 大きさの出来事 "COLSxROWS" を読む。 */
    fun size(data: String): Pair<Int, Int>? {
        val m = Regex("^(\\d+)x(\\d+)$").find(data.trim()) ?: return null
        val cols = m.groupValues[1].toIntOrNull() ?: return null
        val rows = m.groupValues[2].toIntOrNull() ?: return null
        return if (cols in 1..2000 && rows in 1..2000) cols to rows else null
    }
}

/**
 * 再生用の記録を書く (1.2.72)。⚪ の記録と一緒に始めて一緒に止める ([TerminalSession])。
 *
 * - 出力の塊はバイト列で来る。UTF-8 の途中で切れた塊は、続きが来るまで最後の数バイトを持ち越す ([Utf8Decoder])。
 * - **伏せ字** ([mask]) は生ログと同じく [SecretMasker] を通す。ただし出来事 (塊) ごとに当てるので、塊の境目で
 *   2 つに割れた鍵は伏せられないことがある (行がそろうまで待つと、全画面の描き直しの時刻が崩れるため)。
 * - 書き込みは専用の 1 本のスレッド。ローテーションはしない (⚪ と同じ)。大きさは [bytesWritten] で見せる。
 * - 時刻は [clock] (ナノ秒) で、始めた時を 0 秒とする。
 */
internal class CastWriter(
    val file: File,
    cols: Int,
    rows: Int,
    mask: Boolean,
    private val clock: () -> Long = System::nanoTime,
    private val onOpenFailed: (Throwable) -> Unit = {},
) {
    private val started = clock()
    private val decoder = Utf8Decoder()
    private val masker = if (mask) SecretMasker() else null
    private val executor = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "z2term-cast").apply { isDaemon = true } }
    private var out: BufferedWriter? = null
    private var failed = false
    @Volatile private var closed = false

    /** 書いた (書く予定の) バイト数のめやす。 */
    @Volatile var bytesWritten: Long = 0L
        private set

    init {
        val head = Cast.header(cols, rows, System.currentTimeMillis() / 1000)
        executor.execute { write(head) }
        executor.scheduleWithFixedDelay({ runCatching { out?.flush() } }, 500, 500, TimeUnit.MILLISECONDS)
    }

    private fun seconds() = (clock() - started) / 1e9

    /** 画面への出力。PTY を読んだ塊をそのまま渡す。 */
    fun output(chunk: ByteArray, length: Int = chunk.size) {
        if (closed || length <= 0) return
        val sb = StringBuilder(length)
        for (i in 0 until length) decoder.feed(chunk[i].toInt())?.let { sb.appendCodePoint(it) }
        if (sb.isEmpty()) return
        val text = masker?.let { m -> sb.split('\n').joinToString("\n") { m.maskLine(it) } } ?: sb.toString()
        val line = Cast.event(seconds(), "o", text)
        submit(line)
    }

    /** 画面の大きさが変わった。 */
    fun resize(cols: Int, rows: Int) {
        if (closed) return
        submit(Cast.event(seconds(), "r", "${cols}x$rows"))
    }

    private fun submit(line: String) {
        bytesWritten += line.length + 1
        runCatching { executor.execute { write(line) } }
    }

    private fun write(line: String) {
        val w = out ?: if (failed) return else runCatching {
            BufferedWriter(OutputStreamWriter(FileOutputStream(file, false), Charsets.UTF_8), 16 * 1024)
        }.onSuccess { out = it }.onFailure { failed = true; onOpenFailed(it) }.getOrNull() ?: return
        runCatching { w.write(line); w.write("\n") }
    }

    fun close() {
        if (closed) return
        closed = true
        runCatching {
            executor.execute { runCatching { out?.flush(); out?.close() } }
            executor.shutdown()
        }
    }
}

/**
 * ドライラン (1.2.72): 再生用の記録を**見えない画面**に流し、読みやすい形の記録 ([ScreenLineRecorder]) が書くはずの
 * 行を返す。タブの PTY も中のプログラムも使わない。画面の大きさは記録どおり (始めの大きさ・途中の変化)。
 * 記録の仕組みの「時刻」(全部消す間隔で描き直しを見分ける) には、記録の時刻を渡す。
 * タブでの流れ ([TerminalSession] の読み取り) と同じく、1 塊ごとに「画面へ反映 → 履歴の出し直しを削る → 確定した行を取り出す」。
 *
 * 違うところ: 記録を始めた時点の画面は記録に入っていないので、ドライランは空の画面から始まる (新しいタブで記録を始めれば同じ)。
 */
internal object LogDryRun {
    class Result(val text: String, val outputs: Int, val resizes: Int, val seconds: Double)

    fun run(recording: Cast.Recording, keepAlternate: Boolean, mask: Boolean = false): Result {
        val emu = TerminalEmulator(output = {}, initialRows = recording.rows, initialColumns = recording.cols)
        var nowNanos = 0L
        val recorder = ScreenLineRecorder(0, keepAlternate, clock = { nowNanos })
        synchronized(emu.buffer) { emu.buffer.lineListener = recorder }
        val out = StringBuilder()
        var outputs = 0
        var resizes = 0
        var last = 0.0
        for (e in recording.events) {
            nowNanos = (e.seconds * 1e9).toLong()
            last = e.seconds
            when (e.type) {
                "o" -> {
                    val bytes = e.data.toByteArray(Charsets.UTF_8)
                    emu.processBytes(bytes, bytes.size)
                    emu.mergeKeptReprint()
                    synchronized(emu.buffer) { recorder.observe(emu.buffer); recorder.drain() }?.let { out.append(it) }
                    outputs++
                }
                "r" -> Cast.size(e.data)?.let { (cols, rows) ->
                    emu.resize(rows, cols)
                    resizes++
                }
            }
        }
        out.append(synchronized(emu.buffer) { emu.buffer.lineListener = null; recorder.finish(emu.buffer) })
        val text = if (mask) SecretMasker().let { m -> out.split('\n').joinToString("\n") { m.maskLine(it) } } else out.toString()
        return Result(text, outputs, resizes, last)
    }
}

/**
 * 前のドライランの結果との違い (1.2.72)。行を比べ、消えた行を `-`、増えた行を `+` で出す。
 * 頭と尻の同じ行を除いた真ん中だけを比べる。真ん中が大きすぎるときは数だけ返す (重くしない)。
 */
internal object LineDiff {
    class Result(val removed: Int, val added: Int, val lines: List<String>, val truncated: Boolean)

    fun diff(before: List<String>, after: List<String>, maxLines: Int = 200, maxCells: Long = 4_000_000L): Result {
        var head = 0
        while (head < before.size && head < after.size && before[head] == after[head]) head++
        var tail = 0
        while (tail < before.size - head && tail < after.size - head &&
            before[before.size - 1 - tail] == after[after.size - 1 - tail]) tail++
        val a = before.subList(head, before.size - tail)
        val b = after.subList(head, after.size - tail)
        if (a.isEmpty() && b.isEmpty()) return Result(0, 0, emptyList(), false)
        if (a.size.toLong() * b.size > maxCells) {
            return Result(a.size, b.size, listOf("@@ ${head + 1}: -${a.size} +${b.size} (too large to compare line by line)"), true)
        }
        // 最長の共通部分 (LCS) を後ろから表にする。
        val n = a.size; val m = b.size
        val table = Array(n + 1) { IntArray(m + 1) }
        for (i in n - 1 downTo 0) for (j in m - 1 downTo 0)
            table[i][j] = if (a[i] == b[j]) table[i + 1][j + 1] + 1 else maxOf(table[i + 1][j], table[i][j + 1])
        val lines = ArrayList<String>()
        var removed = 0; var added = 0
        var i = 0; var j = 0
        var truncated = false
        fun put(s: String) { if (lines.size < maxLines) lines += s else truncated = true }
        put("@@ line ${head + 1}")
        while (i < n || j < m) {
            when {
                i < n && j < m && a[i] == b[j] -> { i++; j++ }
                j < m && (i == n || table[i][j + 1] >= table[i + 1][j]) -> { put("+${b[j]}"); added++; j++ }
                else -> { put("-${a[i]}"); removed++; i++ }
            }
        }
        return Result(removed, added, lines, truncated)
    }
}

/**
 * 画面での再生 (`z2-session replay`、1.2.76・利用者の要望) の材料を作る。
 * 再生そのものはタブの中の台本 (sh) がする: 1 行 1 コマの「待つ秒 base64 の出力」を順に書き出す。
 * アプリはここで記録を読み、近い出力を 1 コマにまとめる (台本が 1 コマごとに sleep と base64 を起こすので、
 * 細かすぎると追いつかない)。
 * - 待ち時間は [speed] で割り、[maxWait] 秒より長くは待たない (長い放置を飛ばす)。
 * - 前のコマから [minGap] 秒 (速さで割った後) より近い出力は、前のコマに足す。
 * - 大きさの変化 ("r") はタブの大きさを変えられないので、[Plan.resizes] に集めて知らせるだけ。
 */
internal object CastFrames {
    class Frame(val wait: Double, val bytes: ByteArray)
    class Plan(val frames: List<Frame>, val seconds: Double, val resizes: List<String>)

    fun build(recording: Cast.Recording, speed: Double, maxWait: Double, minGap: Double = 0.04): Plan {
        require(speed > 0) { "speed must be positive" }
        val frames = ArrayList<Frame>()
        val resizes = ArrayList<String>()
        var last = 0.0
        var pendingWait = 0.0
        var current: java.io.ByteArrayOutputStream? = null
        var currentWait = 0.0
        var total = 0.0
        fun flush() {
            current?.let { frames += Frame(currentWait, it.toByteArray()) }
            current = null
        }
        for (e in recording.events) {
            val gap = ((e.seconds - last) / speed).coerceIn(0.0, maxWait)
            last = e.seconds
            pendingWait += gap
            when (e.type) {
                "o" -> {
                    val bytes = e.data.toByteArray(Charsets.UTF_8)
                    val open = current
                    if (open != null && pendingWait < minGap) {
                        open.write(bytes)
                    } else {
                        flush()
                        currentWait = pendingWait
                        total += pendingWait
                        current = java.io.ByteArrayOutputStream().apply { write(bytes) }
                    }
                    pendingWait = 0.0
                }
                "r" -> resizes += e.data
            }
        }
        flush()
        return Plan(frames, total, resizes)
    }

    /**
     * 記録の各出来事を、再生・動画の中の時刻 (秒) に直す (1.2.77、MP4 にするとき [CastVideo] が使う)。
     * 待ちは [speed] で割り、[maxWait] 秒より長くは待たない ([build] と同じ)。
     */
    fun timeline(recording: Cast.Recording, speed: Double, maxWait: Double): DoubleArray {
        val out = DoubleArray(recording.events.size)
        var last = 0.0
        var at = 0.0
        recording.events.forEachIndexed { i, e ->
            at += ((e.seconds - last) / speed).coerceIn(0.0, maxWait)
            last = e.seconds
            out[i] = at
        }
        return out
    }

    /** 記録の中でいちばん大きい画面 (列, 行)。途中の大きさの変化も見る (MP4 の大きさを決めるため)。 */
    fun largestSize(recording: Cast.Recording): Pair<Int, Int> {
        var cols = recording.cols
        var rows = recording.rows
        recording.events.forEach { e -> if (e.type == "r") Cast.size(e.data)?.let { (c, r) -> cols = maxOf(cols, c); rows = maxOf(rows, r) } }
        return cols to rows
    }

    /** 台本が読む 1 行: 「待つ秒 (小数 3 桁) 空白 base64」。 */
    fun line(frame: Frame): String =
        String.format(java.util.Locale.US, "%.3f", frame.wait) + " " + java.util.Base64.getEncoder().encodeToString(frame.bytes)
}
