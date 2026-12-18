package com.zerotoship.z2term.core

import com.zerotoship.z2term.emulator.TerminalEmulator
import com.zerotoship.z2term.emulator.Utf8Decoder
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStreamWriter
import java.util.concurrent.ConcurrentHashMap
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
 * [3.490000, "m", "z2-font-sp:12.0"]  ← このタブの文字サイズ。開始時は見出しの z2_font_sp。
 * [3.500000, "r", "80x24"]          ← 画面の大きさが変わった (列x行)
 * [0.000100, "m", "z2-start"]       ← 印 (asciicast の marker)。ここまでが「始めた時点の画面」(1.2.85)
 * ```
 * 記録を始めたとき、最初に今の画面 (色・カーソル・全画面のソフトの最中ならその下の画面も) を 1 つの "o" で書き、
 * 続けて印 [Cast.START_MARK] を置く。全画面のソフトは変わった所しか送らないので、これが無いと
 * 再生の最初が空の画面に差分だけになる (1.2.72〜1.2.84)。印の前は記録の前からあった画面なので、
 * ドライランはログの中身に数えない。
 * 入力 (キー) は取らない (パスワードが入るため。再現には出力と大きさで足りる)。
 */
internal object Cast {
    /** 「ここまでが始めた時点の画面」の印 ("m" の中身・1.2.85)。 */
    const val START_MARK = "z2-start"

    private const val FONT_MARK = "z2-font-sp:"
    fun fontMark(sp: Float) = "$FONT_MARK$sp"
    fun fontSize(label: String): Float? =
        if (label.startsWith(FONT_MARK)) label.removePrefix(FONT_MARK).toFloatOrNull()?.takeIf { it in 4f..32f }
        else null

    /** 見出しの 1 行。 */
    fun header(cols: Int, rows: Int, epochSeconds: Long, fontSp: Float? = null): String =
        "{\"version\": 2, \"width\": $cols, \"height\": $rows, \"timestamp\": $epochSeconds, " +
            (fontSp?.let { "\"z2_font_sp\": $it, " } ?: "") +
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
    class Recording(val cols: Int, val rows: Int, val events: List<Event>, val fontSp: Float? = null)

    /** 1 つの出来事。[type] は "o" (出力) / "r" (大きさ) / ほか (読み飛ばす)。 */
    class Event(val seconds: Double, val type: String, val data: String)

    /**
     * 記録を読む。壊れた行 (書いている途中で止まった最後の行など) は読み飛ばし、数を [skipped] へ。
     * 見出しが無い・大きさが読めないときは [IllegalArgumentException]。
     */
    fun read(reader: BufferedReader, skipped: IntArray = IntArray(1)): Recording {
        val header = readHeader(reader)
        val events = ArrayList<Event>()
        while (true) {
            val line = reader.readLine() ?: break
            if (line.isBlank()) continue
            val e = parseEvent(line)
            if (e == null) skipped[0]++ else events += e
        }
        return Recording(header.cols, header.rows, events, header.fontSp)
    }

    fun readHeader(reader: BufferedReader): Recording {
        val head = reader.readLine() ?: throw IllegalArgumentException("empty recording")
        val cols = Regex("\"width\"\\s*:\\s*(\\d+)").find(head)?.groupValues?.get(1)?.toIntOrNull()
        val rows = Regex("\"height\"\\s*:\\s*(\\d+)").find(head)?.groupValues?.get(1)?.toIntOrNull()
        if (!head.trimStart().startsWith("{") || cols == null || rows == null || cols !in 1..2000 || rows !in 1..2000)
            throw IllegalArgumentException("not an asciicast v2 recording (no width/height in the first line)")
        val font = Regex("\"z2_font_sp\"\\s*:\\s*([0-9.]+)").find(head)?.groupValues?.get(1)
            ?.toFloatOrNull()?.takeIf { it in 4f..32f }
        return Recording(cols, rows, emptyList(), font)
    }

    /** `[秒, "種類", "中身"]` を読む。読めなければ null。 */
    fun parseEvent(line: String): Event? {
        var i = line.indexOf('[').takeIf { it >= 0 } ?: return null
        i++
        val comma = line.indexOf(',', i).takeIf { it > i } ?: return null
        val seconds = line.substring(i, comma).trim().toDoubleOrNull() ?: return null
        val type = readString(line, comma + 1) ?: return null
        val afterType = line.indexOf(',', type.second).takeIf { it >= 0 } ?: return null
        val data = readString(line, afterType + 1, line.length.coerceAtMost(8192)) ?: return null
        return Event(seconds, type.first, data.first)
    }

    /** [from] から最初の JSON の文字列を読む。中身と、閉じた引用符の次の位置。 */
    private fun readString(s: String, from: Int, capacity: Int = 16): Pair<String, Int>? {
        var i = s.indexOf('"', from).takeIf { it >= 0 } ?: return null
        i++
        val sb = StringBuilder(capacity)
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
                            // Decode frequent escaped control codes without creating substrings.
                            var code = 0
                            for (digit in i + 2 until i + 6) {
                                code = code * 16 + (s[digit].digitToIntOrNull(16) ?: return null)
                            }
                            sb.append(code.toChar())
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
    fontSp: Float? = null,
) {
    private var lastFont = fontSp

    @Synchronized
    fun fontChanged(sp: Float) {
        if (sp == lastFont) return
        lastFont = sp
        mark(Cast.fontMark(sp))
    }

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
        openFiles += key(file)
        val head = Cast.header(cols, rows, System.currentTimeMillis() / 1000, fontSp)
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

    /** 印 ("m")。[Cast.START_MARK] など。 */
    fun mark(label: String) {
        if (closed) return
        submit(Cast.event(seconds(), "m", label))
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
        openFiles -= key(file)
        runCatching {
            executor.execute { runCatching { out?.flush(); out?.close() } }
            executor.shutdown()
        }
    }

    companion object {
        /** 書いている途中の記録 (1.2.87)。⚪ の画面の「削除」が、記録中のタブの .cast を消さないように見る。 */
        private val openFiles: MutableSet<String> = ConcurrentHashMap.newKeySet()
        private fun key(file: File): String = runCatching { file.canonicalPath }.getOrDefault(file.absolutePath)
        fun isWriting(file: File): Boolean = key(file) in openFiles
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
        var recorder = ScreenLineRecorder(0, keepAlternate, clock = { nowNanos })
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
                // ここまでは記録の前からあった画面 (1.2.85)。タブで記録を始めたときと同じく、
                // それまでの分は捨てて、カーソルより上の行を飛ばして集め直す。
                "m" -> if (e.data == Cast.START_MARK) synchronized(emu.buffer) {
                    out.setLength(0)
                    val skip = if (emu.buffer.primaryActive) emu.cursorRow else 0
                    recorder = ScreenLineRecorder(skip, keepAlternate, clock = { nowNanos })
                    emu.buffer.lineListener = recorder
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
                        // Accumulate from the start of the frame, even across a long burst.
                        pendingWait = 0.0
                    }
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

/** 書き出す形 (1.2.78)。 */
internal enum class ExportFormat(val ext: String, val mime: String) {
    MP4("mp4", "video/mp4"), GIF("gif", "image/gif");

    companion object {
        fun parse(value: String): ExportFormat = entries.firstOrNull { it.ext == value.lowercase() }
            ?: throw IllegalArgumentException("format must be mp4 or gif")
    }
}

/**
 * 動画・GIF に書き出すときの指定 (1.2.78・利用者の要望)。
 * - [width]: 横幅 (画素)。縦は記録の桁数と行数の比で決まる (縦横比は保つ)。
 * - [fps]: 1 秒あたりの最大のコマ数 (画面が変わったコマだけを作る。減らすとファイルが小さくなる)。
 * - [from] / [to]: 書き出す範囲 (再生の時刻で秒。長い待ちを縮めた後の時刻)。[to] が null なら最後まで。
 * - [fit]: 書き出す全体 (範囲 + 最後の画面を見せる分) をこの秒数に収める (1.2.82・利用者の要望)。全体を同じ割合で速める。
 *   元から短ければそのまま (遅くはしない)。null なら縮めない。
 * 既定は MP4 が横 1280・30 コマ、GIF が横 640・10 コマ (利用者の決定)。
 */
internal data class ExportOptions(
    val format: ExportFormat,
    val width: Int,
    val fps: Int,
    val from: Double = 0.0,
    val to: Double? = null,
    val speed: Double = 1.0,
    val maxWait: Double = 2.0,
    val fit: Double? = null,
) {
    init {
        require(width in WIDTH_MIN..WIDTH_MAX) { "width must be $WIDTH_MIN..$WIDTH_MAX" }
        require(fps in 1..FPS_MAX) { "fps must be 1..$FPS_MAX" }
        require(from >= 0.0) { "from must be 0 or more seconds" }
        require(to == null || to > from) { "to must be after from" }
        require(speed in 0.1..20.0) { "speed must be 0.1..20" }
        require(maxWait in 0.0..60.0) { "max-wait must be 0..60 seconds" }
        require(fit == null || fit in FIT_MIN..FIT_MAX) { "fit must be $FIT_MIN..$FIT_MAX seconds" }
    }

    companion object {
        const val WIDTH_MIN = 160
        const val WIDTH_MAX = 3840
        const val FPS_MAX = 30
        const val FIT_MIN = 0.5
        const val FIT_MAX = 3600.0

        fun defaults(format: ExportFormat) = when (format) {
            ExportFormat.MP4 -> ExportOptions(format, 1280, 30)
            ExportFormat.GIF -> ExportOptions(format, 640, 10)
        }

        /** 端末から渡る値 (空・"-" は既定)。読めなければ [IllegalArgumentException]。 */
        fun parse(format: String, width: String?, fps: String?, from: String?, to: String?, speed: String?, maxWait: String?,
            fit: String? = null): ExportOptions {
            val f = ExportFormat.parse(format)
            val base = defaults(f)
            fun given(v: String?) = v?.trim()?.takeIf { it.isNotEmpty() && it != "-" }
            fun number(name: String, v: String?) = given(v)?.let { it.toDoubleOrNull() ?: throw IllegalArgumentException("$name is not a number: $it") }
            return ExportOptions(
                format = f,
                width = number("width", width)?.toInt() ?: base.width,
                fps = number("fps", fps)?.toInt() ?: base.fps,
                from = number("from", from) ?: 0.0,
                to = number("to", to),
                speed = number("speed", speed) ?: 1.0,
                maxWait = number("max-wait", maxWait) ?: 2.0,
                fit = number("fit", fit),
            )
        }
    }
}

/**
 * 書き出すコマの時刻を決める (1.2.78、Android 非依存)。記録の出来事を順に画面へ当てながら、
 * 1/[ExportOptions.fps] 秒の枠ごとに、画面が変わった枠だけを 1 コマにする。範囲 ([ExportOptions.from]〜
 * [ExportOptions.to]) の外のコマは出さない (始めより前の出来事も画面には当てる。始めの時点の画面が最初のコマ)。
 * [apply] は出来事を画面に当てる、[emit] はその時点の画面を 0 秒始まりの時刻で 1 コマ出す。
 * 戻り値は終わりの時刻 (0 秒始まり。最後の出来事の時刻 + [holdEnd]。[ExportOptions.to] で切る)。コマの区切りへ切り下げた
 * 時刻からは数えない (1.2.86。そうすると [ExportOptions.fit] の長さより最大 1 コマ短くなっていた)。
 * [ExportOptions.fit] があり、全体 (範囲 + [holdEnd]) がそれより長ければ、始めから後の時刻を同じ割合で縮めて収める
 * (1.2.82。最後の画面を見せる分も同じ割合で縮む)。
 */
internal object ExportTimeline {
    private const val EPS = 1e-9
    fun run(recording: Cast.Recording, options: ExportOptions, holdEnd: Double,
        apply: (Int) -> Unit, emit: (Double) -> Unit, progress: (Int) -> Unit = {}): Double {
        val natural = CastFrames.timeline(recording, options.speed, options.maxWait)
        val from = options.from
        // 指定の長さに収める (1.2.82): 範囲の中身 + 最後の画面の長さが fit を超えるなら、始めから後を scale 倍に縮める。
        val rangeEnd = minOf(options.to ?: Double.MAX_VALUE, natural.lastOrNull() ?: from).coerceAtLeast(from)
        // 書き出す全体の長さ。終わりを指定すると、最後の画面を見せる分はそこで切れる (戻り値と同じ数え方)。
        val total = minOf(rangeEnd + holdEnd, options.to ?: Double.MAX_VALUE) - from
        val scale = options.fit?.takeIf { total > it }?.let { it / total } ?: 1.0
        val times = if (scale == 1.0) natural else DoubleArray(natural.size) { i -> natural[i].let { t -> if (t <= from) t else from + (t - from) * scale } }
        @Suppress("NAME_SHADOWING") val holdEnd = holdEnd * scale
        val step = 1.0 / options.fps
        val to = options.to?.let { from + (it - from) * scale } ?: Double.MAX_VALUE
        var frameAt = from
        var dirty = true
        var shown = -1
        val events = recording.events
        for (k in events.indices) {
            val t = times[k]
            if (t > to + EPS) break
            // 小数の誤差 (0.5 + 0.1 が 0.6 より少し大きいなど) で、枠の境目ちょうどの出来事が前の枠に入らないよう少し余裕を持つ。
            if (t >= frameAt + step - EPS) {
                if (dirty) { emit(frameAt - from); dirty = false }
                frameAt = if (t < from) from else from + Math.floor((t - from) / step + EPS) * step
            }
            apply(k)
            dirty = true
            val p = (k + 1) * 100 / events.size
            if (p != shown) { shown = p; progress(p) }
        }
        if (dirty && frameAt <= to + EPS) emit(frameAt - from)
        // 終わりは全体の長さ (total) と同じ数え方: 範囲の終わり (縮めた後) + 最後の画面を見せる分。
        return minOf(from + (rangeEnd - from) * scale + holdEnd, to) - from
    }
}
