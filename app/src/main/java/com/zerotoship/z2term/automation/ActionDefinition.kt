package com.zerotoship.z2term.automation

/** Text is authoritative; shell text is preserved and other steps use a strict grammar. */
internal data class ActionDefinition(val text: String, val timeoutMs: Long, val screen: Screen?, val steps: List<Step>,
    /**
     * 人らしい操作の強さ (1.0.184、数字は 1.0.186)。0 はなし、1〜20 は大きいほど揺れる ([ActionHumanize])。
     * 見出しは `human=0..20`、`on` は [ActionHumanize.DEFAULT_LEVEL]、`off` は 0。
     */
    val humanLevel: Int = 0,
    /**
     * 呼び出しの値 (1.0.191)。シェルの手順にはシェル自身の位置引数 `$1`… として渡す。
     * [templated] はシェル以外の行に `$1`…`$9` / `$#` があること。そういう定義は [bind] で値を入れてから使う。
     */
    val args: List<String> = emptyList(), val templated: Boolean = false,
    /** 人らしい操作で揺らすもの (`jitter=`、1.0.203)。見出しが無ければ 3 つとも。 */
    val jitter: ActionHumanize.Parts = ActionHumanize.Parts.ALL,
    /** 呼び出し専用 (`routine=on`、1.0.203)。実行の帯やエッジパネルの選択肢に出さない。`call` からは普通に呼べる。 */
    val routine: Boolean = false,
    /**
     * `cleanup=シェル` (1.0.205): 止めた・失敗した・時間切れのときに流すシェルの命令 (最後まで終わったときは流さない)。
     * 手順ではなくシェルなのは、画面が消えて止まったときにも動くようにするため (手順は画面が点いていないと動けない)。
     */
    val cleanup: String? = null, val dragSpeed: Int = 1,
    /** 見出しに `dragspeed=` が書いてあるときだけその値 (1.2.154)。呼び先では見出しの無いマクロが呼び元の速さを引き継ぐ。 */
    val dragSpeedHeader: Int? = null) {
    val human get() = humanLevel > 0
    /**
     * [values] を入れた、この呼び出し用の定義。`$n` を含む行はここで初めて本当の値で検査する。
     * 値の足りない `$n` は失敗。値を使わない定義でも [args] には入れる (シェルの位置引数)。
     */
    fun bind(values: List<String>): ActionDefinition {
        checkArgs(values)
        return if (!templated) copy(args = values) else parse(text, screen, values)
    }
    /** `timeout=0`: no time limit. A root macro with it also has no limit on executed instructions. */
    val unlimited get() = timeoutMs == 0L
    data class Screen(val width: Int, val height: Int, val rotation: Int) {
        init { require(width in 1..32768 && height in 1..32768 && rotation in 0..3) { "Invalid screen geometry" } }
        override fun toString() = "${width}x${height}@$rotation"
    }
    sealed interface Step {
        /**
         * [count] null = forever. [until] (1.0.188): checked before every pass; the loop ends once it holds.
         * [target] is the app whose screen `ui` / `color` terms in [until] read.
         */
        data class Repeat(val count: Int?, val body: List<Step>, val until: String? = null,
            val target: String = CURRENT_TARGET,
            /** `repeat $名前` (1.2.137): 回数を始める時の変数の値で決める (0〜10000。0 は 1 回も動かさない)。 */
            val countVariable: String? = null) : Step
        /**
         * `set 名前 値` / `add 名前 数` (1.0.192): 実行ごとの変数 (呼び先とも共有)。[add] なら [value] は整数で、
         * 今の値 (まだ無ければ 0) に足す。`add 名前 $別の名前` (1.2.137) は別の変数の値を足す。
         */
        data class Set(val name: String, val value: String, val add: Boolean = false) : Step
        /** `calc 名前 = 式` (1.2.139): [expression] を [ActionCalc] で計算して変数 [name] に入れる。式は保存の時に検査済み。 */
        data class Calc(val name: String, val expression: String) : Step
        /**
         * `dragspeed 1|2|4|8|16|default` (1.2.155): この行から、そのマクロ (または run-output の出力) の終わりまで
         * `drag` の倍率を決める。[speed] null (`default`) はそのマクロの規定値に戻す。停止の帯より強い。
         */
        data class DragSpeed(val speed: Int?) : Step
        /**
         * `read-colors 名前 X,Y ...` (1.0.200): 1 回の撮影で [points] の色を読み、`RRGGBB` を空白で区切って
         * 変数 [name] に入れる。色の条件は 1 項ごとに 1 枚撮るので、盤面のように点が多いと 1 点 1 秒近くかかる。
         * 読み方は色の条件と同じ (点のまわりの中央値)。[target] はその画面を読むアプリ。
         */
        data class ReadColors(val target: String, val name: String, val points: List<Pair<Int, Int>>) : Step
        /** `break` (1.0.188): leaves the innermost `repeat` at once. */
        data object Break : Step
        /**
         * `try … else … end` (1.0.190): when a step in [body] fails, the rest of [body] is skipped and [recover]
         * runs instead (empty = carry on after `end`). Stopping, pausing and the time/instruction limits are not caught.
         */
        data class Try(val body: List<Step>, val recover: List<Step>) : Step
        /**
         * `type 文字` / `enter` (1.0.189): the input field that has focus in [target]. [text] replaces its content
         * (empty clears it); null presses the keyboard's enter key. Password fields are refused.
         * `type-var 名前` (1.2.137) は [variable] に名前を持ち、打つ時にその変数の値を [text] に入れる。
         */
        data class Input(val target: String, val text: String?, val variable: String? = null) : Step
        /** `tap ui 対象` (1.0.189): a finger tap at the centre of the element (works where `click` cannot). */
        data class UiTap(val target: String, val selector: ActionSelector) : Step
        /** [target] is the app whose screen `ui` / `color` terms read (as for the steps around it). */
        data class Branch(val condition: String, val yes: List<Step>, val no: List<Step>,
            val target: String = CURRENT_TARGET) : Step
        /** `wait-until` ([until]) / `wait-while`: poll [condition] for up to [ms] (0 = until the macro's own limit). */
        data class WaitFor(val target: String, val condition: String, val until: Boolean, val ms: Long) : Step
        /** `call 名前 値…` (値は 1.0.191)。[key] は値ごとに別の呼び出し先として固定するための名前。 */
        data class Call(val name: String, val args: List<String> = emptyList()) : Step {
            val key get() = callKey(name, args)
        }
        /**
         * `watch 条件 call 名前`: 書いたブロックが終わるまで [condition] を見張り、成立したら [name] を割り込みで呼ぶ。
         * 条件に `command` は使えない (見張りは短い間隔で繰り返すため)。
         */
        data class Watch(val target: String, val condition: String, val name: String) : Step
        /** `run-output シェル`: 標準出力に書かれた手順を検査して、その場で実行する。 */
        data class RunOutput(val target: String, val text: String) : Step
        data class Ui(val target: String, val operation: String, val selector: ActionSelector, val timeoutMs: Long = 0) : Step
        data class Wait(val ms: Long) : Step
        data class Launch(val packageName: String) : Step
        data class Key(val name: String) : Step
        data class Command(val text: String) : Step
        data class Stroke(val target: String, val unit: String, val x1: Float, val y1: Float,
            val x2: Float, val y2: Float, val ms: Long, val path: List<ActionGesture.Point> = emptyList(),
            val easing: String = "linear", val secondPath: List<ActionGesture.Point> = emptyList(),
            val taps: Int = 1, val gapMs: Long = 100,
            /** `drag`: [path] is points the finger must pass through (not a recorded trace). */
            val waypoints: Boolean = false,
            /** 行末の `exact` (1.0.203): 人らしい操作でも到達点を揺らさない (速さと線は揺らす)。 */
            val exact: Boolean = false,
            /**
             * 払い (1.1.56): 終点で止まらず、いちばん速い所で指を離す。`swipe` / `drag` の行末の `fling` と、
             * `swipe … accelerate`。人らしい操作を入れても払いのまま。`drag` は最後の区間を加速にする。
             */
            val fling: Boolean = false) : Step {
            /** なぞる速度 (1.2.145)。形を保つ速め方は [ActionGesture.faster] (1.2.151)。 */
            fun atDragSpeed(speed: Int, screen: Screen): Stroke {
                if (!waypoints || speed == 1) return this
                require(speed in DRAG_SPEEDS)
                val faster = ActionGesture.faster(path, speed, unit, screen, keepBeforeLast = fling)
                return copy(path = faster, ms = faster.last().ms)
            }
            val durationMs get() = ms * taps + gapMs * (taps - 1)
            fun tracks(screen: Screen): List<List<ActionGesture.Point>> {
                val tracks = listOf(timedPoints(screen)) + if (secondPath.isEmpty()) emptyList()
                    else listOf(ActionGesture.convert(secondPath, unit, "px", screen))
                require(tracks.flatten().all { it.x.isFinite() && it.y.isFinite() &&
                    it.x >= 0 && it.y >= 0 && it.x < screen.width && it.y < screen.height }) {
                    "Coordinates are outside the saved screen"
                }
                require(tracks.maxOf { it.first().ms } < tracks.minOf { it.last().ms }) {
                    "Separate non-overlapping touches into separate steps"
                }
                return tracks
            }
            fun timedPoints(screen: Screen): List<ActionGesture.Point> {
                val source = when {
                    path.isEmpty() -> ActionGesture.line(x1, y1, x2, y2, ms, easing)
                    // 払いの drag は、最後の区間を加速 (`accelerate` と同じ t²) にして、離す瞬間をいちばん速くする。
                    waypoints && fling && path.size >= 2 -> path.dropLast(1) + path[path.lastIndex - 1].let { a ->
                        val b = path.last()
                        ActionGesture.line(a.x, a.y, b.x, b.y, b.ms - a.ms, "accelerate").drop(1).map { it.copy(ms = it.ms + a.ms) }
                    }
                    else -> path
                }
                val pixels = ActionGesture.convert(source, unit, "px", screen)
                require(pixels.all { it.x.isFinite() && it.y.isFinite() && it.x >= 0 && it.y >= 0 &&
                    it.x < screen.width && it.y < screen.height }) { "Coordinates are outside the saved screen" }
                return pixels
            }
            fun points(screen: Screen): List<Float> {
                val points = if (unit == "percent") listOf(x1 * (screen.width - 1) / 100,
                    y1 * (screen.height - 1) / 100, x2 * (screen.width - 1) / 100, y2 * (screen.height - 1) / 100)
                    else listOf(x1, y1, x2, y2)
                require(points[0] < screen.width && points[2] < screen.width &&
                    points[1] < screen.height && points[3] < screen.height) { "Coordinates are outside the saved screen" }
                return points
            }
        }
        data class Scroll(val target: String, val speed: Float, val ms: Long, val x: Float, val y: Float) : Step
        /**
         * 数の欄に `$名前` がある座標・待ちの行 (1.2.137)。値はループの途中でも変わるので、保存の時には読まず、
         * 実行する時に変数の値を入れてから普通の行として読み直す ([realize])。
         */
        data class Deferred(val target: String, val line: String) : Step {
            val verb get() = line.trim().split(Regex("\\s+")).first()
        }
    }
    companion object {
        const val CURRENT_TARGET = "current"
        const val MAX_BYTES = 65536
        const val MAX_STEPS = 64
        /**
         * run-output の出力の手順の上限 (1.2.156)。大きさは出力の 64 KiB で決まるので、手順の数はそれを超えない
         * 程度に広げる。64 のままだと、絵のように手順の多い出力を何十回にも分けてシェルを起こし直すことになり、
         * そのたびに止まって見えた。手で書くマクロは [MAX_STEPS] のまま。
         */
        const val MAX_OUTPUT_STEPS = 4096
        const val MAX_NESTING = 8
        /** `drag` の点の数の上限。z2-ui の drag と揃える。 */
        const val MAX_DRAG_POINTS = 256
        /** `call` で渡せる値の数と 1 つの長さ。 */
        /** 変数の名前・数・値の長さ (1.0.192)。 */
        val VARIABLE_NAME = Regex("[A-Za-z_][A-Za-z0-9_]{0,31}")
        const val MAX_VARIABLES = 32
        /** `read-colors` で 1 回に読める点の数。値 (`RRGGBB` と空白) が [MAX_VARIABLE_CHARS] に収まる数。 */
        const val MAX_READ_COLOR_POINTS = 32
        const val MAX_VARIABLE_CHARS = 256
        const val MAX_ARGS = 9
        const val MAX_ARG_CHARS = 256
        /** シェル以外の行で置き換える `$1`…`$9` と `$#`。 */
        private val placeholder = Regex("\\$([1-9#])")
        /**
         * 数の欄に書ける変数 `$名前` (1.2.137)。名前は [VARIABLE_NAME] と同じで、先頭が数字の `$1` は呼び出しの値。
         * 置き換えるのは [VARIABLE_VERBS] の行と、`repeat` の回数・`add` の数・条件の `var` の右側だけ。
         * `type` の文字・`set` の値・要素の選択子・シェルの文の `$` はこれまでどおりそのまま。
         */
        val VARIABLE_REFERENCE = Regex("\\$([A-Za-z_][A-Za-z0-9_]{0,31})")
        /** 数の欄に `$名前` を書ける手順 (1.2.137)。`tap ui` は選択子なので含めない。 */
        val VARIABLE_VERBS = setOf("tap", "long-press", "swipe", "double-tap", "pinch-in", "pinch-out", "swipe-two", "drag",
            "wait", "scroll")
        private val PLAIN_NUMBER = Regex("-?[0-9]+(\\.[0-9]+)?")
        /** [text] 全体が `$名前` ならその名前。 */
        fun variableReference(text: String): String? = VARIABLE_REFERENCE.matchEntire(text.trim())?.groupValues?.get(1)
        /** 数の欄に入れる変数の値。入れていない変数と数でない値は失敗 (書き間違いを 0 として押さない)。 */
        fun variableNumber(name: String, variables: Map<String, String>): String {
            val value = variables[name] ?: throw IllegalArgumentException("Variable $name is not set")
            require(PLAIN_NUMBER.matches(value)) { "Variable $name is not a number: $value" }
            return value
        }
        /** [step] の `$名前` に今の値を入れて、普通の 1 手順として読み直す。範囲や画面の外はここで失敗する。 */
        fun realize(step: Step.Deferred, variables: Map<String, String>, screen: Screen?, args: List<String> = emptyList()): Step {
            val line = VARIABLE_REFERENCE.replace(step.line) { variableNumber(it.groupValues[1], variables) }
            val head = "version=2\ntimeout=0\n" + (screen?.let { "screen=$it\n" } ?: "") + "target ${step.target}\n"
            return try { parse(head + line, screen, args).steps.single() } catch (e: IllegalArgumentException) {
                throw IllegalArgumentException("$line: " + e.message, e)
            }
        }
        fun callKey(name: String, args: List<String>) = if (args.isEmpty()) name else name + "\u0000" + args.joinToString("\u0000")
        fun checkArgs(values: List<String>) {
            require(values.size <= MAX_ARGS) { "At most $MAX_ARGS values" }
            require(values.all { it.length <= MAX_ARG_CHARS && '\n' !in it && '\r' !in it && '\u0000' !in it }) {
                "Values are one line of at most $MAX_ARG_CHARS characters"
            }
        }
        /**
         * [line] の中でシェルの文が始まる位置 (無ければ null)。`command` / `run-output` は命令の後ろ全部、
         * 条件を取る行は `command` の項から後ろ。コメントの判定と `$1` の置き換えはここで止まる。
         */
        fun shellStart(line: String): Int? {
            val code = line.trimStart()
            val lead = line.length - code.length
            val verb = code.split(Regex("\\s+"), limit = 2).first()
            if (verb == "command" || verb == "run-output") return lead + verb.length
            if (verb == "repeat") {
                val until = Regex("\\suntil\\s").find(line) ?: return null
                val from = until.range.last
                return ActionCondition.shellStart(line.substring(from))?.plus(from)
            }
            if (verb !in CONDITION_VERBS) return null
            var from = lead + verb.length
            if (verb != "if") {
                while (from < line.length && line[from].isWhitespace()) from++
                while (from < line.length && !line[from].isWhitespace()) from++
            }
            return ActionCondition.shellStart(line.substring(from))?.plus(from)
        }
        /** [line] の `$n` を [values] で置き換える。[values] が null なら検査用の仮の値 (数字は 1、`$#` は 0)。 */
        private fun substitute(line: String, values: List<String>?): String {
            val end = shellStart(line) ?: line.length
            return placeholder.replace(line.substring(0, end)) { match ->
                val name = match.groupValues[1]
                when {
                    values == null -> if (name == "#") "0" else "1"
                    name == "#" -> values.size.toString()
                    else -> values.getOrNull(name.toInt() - 1) ?: throw IllegalArgumentException("Missing value for \$$name")
                }
            } + line.substring(end)
        }
        /** 行頭に来る流れの語。編集画面でアクセント色にする対象。 */
        val FLOW_WORDS = setOf("repeat", "if", "try", "else", "end", "call", "watch", "break")
        private val trailingComment = Regex("(?<=\\s)#(?=\\s|$)")
        /**
         * [line] の中でコメントが始まる位置 (無ければ null)。
         * 行頭 `#` はその行全体。行の途中は「空白 + `#` + 空白か行末」から。`text=#5` のように
         * `#` の直後に文字が続くものは本文。`command` の行はシェルにそのまま渡すので扱わない
         * (シェル自身が `#` をコメントとして読む)。
         */
        fun commentStart(line: String): Int? {
            val code = line.trimStart()
            if (code.startsWith('#')) return line.length - code.length
            val verb = code.split(Regex("\\s+"), limit = 2).first()
            if (verb in SHELL_VERBS) return null
            val found = trailingComment.find(line)?.range?.first ?: return null
            // 条件の `command` 項から後ろ (`repeat … until` の条件も) はシェルの文。`#` もシェルに渡す。
            val shell = shellStart(line)
            return if (shell != null && found > shell) null else found
        }
        val DRAG_SPEEDS = listOf(1, 2, 4, 8, 16)
        val HEADERS = setOf("dragspeed", "version", "timeout", "screen", "human", "jitter", "routine", "cleanup")
        /** 行末に `exact` を付けられる座標の手順 (1.0.203)。 */
        val EXACT_VERBS = setOf("tap", "long-press", "swipe", "double-tap", "pinch-in", "pinch-out", "swipe-two", "drag",
            "touch", "swipe-path", "swipe-two-path")
        /** 行末に `fling` (払い、1.1.56) を付けられる手順。 */
        val FLING_VERBS = setOf("swipe", "drag")
        /** 行末の語 (`exact` と `fling`。両方なら順不同) を除いた語の並びと、それぞれ付いていたか。 */
        data class Trailing(val words: List<String>, val exact: Boolean, val fling: Boolean)
        fun splitTrailing(words: List<String>): Trailing {
            var rest = words; var exact = false; var fling = false
            repeat(2) {
                val last = rest.lastOrNull()
                if (!exact && rest.size > 2 && last == "exact" && rest[0] in EXACT_VERBS && !(rest[0] == "tap" && rest[1] == "ui")) {
                    exact = true; rest = rest.dropLast(1)
                } else if (!fling && rest.size > 2 && last == "fling" && rest[0] in FLING_VERBS) {
                    fling = true; rest = rest.dropLast(1)
                }
            }
            return Trailing(rest, exact, fling)
        }
        /** 行末の `exact` (と `fling`) を除いた語の並びと、`exact` が付いていたか。`tap ui` は座標ではないので対象外。 */
        fun splitExact(words: List<String>): Pair<List<String>, Boolean> = splitTrailing(words).let { it.words to it.exact }
        /** 後ろをそのままシェルに渡す命令。行末の `#` もシェルのもの。 */
        /** `type` の文字もそのまま入れる (1.0.189)。 */
        val SHELL_VERBS = setOf("command", "run-output", "type")
        /** 条件式を取る命令。`if 条件` / `wait-until ミリ秒 条件` / `wait-while ミリ秒 条件`。 */
        val CONDITION_VERBS = setOf("if", "wait-until", "wait-while")
        /** `wait-until` / `wait-while` の上限 (ミリ秒)。0 は無期限 (マクロ全体の制限時間と停止は効く)。 */
        const val MAX_CONDITION_WAIT_MS = 300_000L
        /** `type` で一度に入れる文字の上限。 */
        const val MAX_TYPE_CHARS = 4096
        /** コメントを除いた本文 (前後の空白も除く)。 */
        fun code(line: String): String = (commentStart(line)?.let { line.substring(0, it) } ?: line).trim()
        fun macroName(value: String): String {
            require(value.matches(Regex("[A-Za-z0-9_-]{1,64}"))) { "Macro names use 1..64 letters, digits, _ or -" }
            return value
        }
        fun allSteps(steps: List<Step>): List<Step> = steps.flatMap { step ->
            listOf(step) + when (step) {
                is Step.Repeat -> allSteps(step.body)
                is Step.Branch -> allSteps(step.yes) + allSteps(step.no)
                is Step.Try -> allSteps(step.body) + allSteps(step.recover)
                else -> emptyList()
            }
        }
        /**
         * `run-output` が出した手順。呼び出し元の画面寸法と対象を引き継いで検査する。見出しは書けない。
         * `call` / `run-output` / `watch` は断る (呼び出し先は実行前に検査・固定するため、出力から増やさない)。
         * 空の出力は「何もしない」。
         */
        fun fragment(output: String, screen: Screen?, target: String, args: List<String> = emptyList()): List<Step> {
            if (output.lines().all { code(it).isEmpty() }) return emptyList()
            val head = "version=2\ntimeout=0\n" + (screen?.let { "screen=$it\n" } ?: "") + "target $target\n"
            // 出力に `$1` があれば、その場の値で置き換える (仮の値で通してしまわない)。
            val steps = try { parse(head + output, screen, args, MAX_OUTPUT_STEPS).steps } catch (e: IllegalArgumentException) {
                throw IllegalArgumentException("run-output: " + e.message, e)
            }
            require(allSteps(steps).none { it is Step.Call || it is Step.RunOutput || it is Step.Watch }) {
                "run-output cannot produce call, run-output or watch"
            }
            return steps
        }
        private data class Block(val kind: String, val argument: String, val parent: MutableList<Step>,
            // `repeat … until 条件` の条件 (1.0.188)。
            val target: String?, var yes: List<Step>? = null, val until: String? = null)
        fun packageName(value: String): String {
            require(value.matches(Regex("[A-Za-z0-9_]+(?:\\.[A-Za-z0-9_]+)+"))) { "Invalid application package ID" }
            return value
        }
        /**
         * [args] が null (保存・単独の検査) なら、`$n` を含む行は仮の値で検査し、通らなくても保存できる
         * (呼ばれたときに本当の値で検査する)。null でなければ `$n` をその値で置き換えて厳密に検査する。
         */
        fun parse(raw: String, current: Screen? = null, args: List<String>? = null, maxSteps: Int = MAX_STEPS): ActionDefinition {
            require(raw.toByteArray(Charsets.UTF_8).size <= MAX_BYTES && '\u0000' !in raw) { "Definition exceeds 64 KiB or contains NUL" }
            val headers = linkedMapOf<String, String>()
            var steps = mutableListOf<Step>()
            val blocks = mutableListOf<Block>()
            var size = 0
            var target: String? = null
            var body = false
            var templated = false
            args?.let(::checkArgs)
            val lines = raw.replace("\r\n", "\n").lines().map { original ->
                var line = code(original)
                if (line.isEmpty()) return@map original
                require('\r' !in original) { "Invalid line ending" }
                // 見出しは値を書き換えて保存するので、行末のコメントは後ろに付け直す。
                val comment = original.trim().substring(line.length)
                if (!body && '=' in line && line.substringBefore('=').matches(Regex("[a-z]+"))) {
                    val key = line.substringBefore('=')
                    require(key in HEADERS && key !in headers) { "Unknown or duplicate header: $key" }
                    val value = line.substringAfter('=').let {
                        if (key == "screen" && it == "current") (current ?: error("screen=current requires z2-action save")).toString() else it
                    }
                    headers[key] = value
                    return@map "$key=$value$comment"
                }
                body = true
                // `$1`… は見出しの後ろの行だけ。シェルの文はシェル自身の位置引数として読むので触らない。
                val shell = shellStart(line) ?: line.length
                val bound = placeholder.containsMatchIn(line.substring(0, shell))
                if (bound) { templated = true; line = substitute(line, args) }
                val (words, exact, fling) = splitTrailing(line.split(Regex("\\s+")))
                fun count(n: Int) { require(words.size == n) { "Wrong arguments: ${words[0]}" } }
                fun number(i: Int, low: Float, high: Float): Float = words[i].toFloatOrNull()?.also {
                    require(it.isFinite() && it in low..high) { "Invalid number: ${words[i]}" }
                } ?: throw IllegalArgumentException("Invalid number: ${words[i]}")
                fun millis(i: Int, low: Long, high: Long): Long = words[i].toLongOrNull()?.also {
                    require(it in low..high) { "Duration must be $low..$high ms" }
                } ?: throw IllegalArgumentException("Invalid duration")
                fun destination() = target ?: CURRENT_TARGET
                if (words[0] in setOf("repeat", "if", "try", "else", "end", "call", "break")) {
                    require(headers["version"] == "2") { "Control flow requires version=2" }
                    when (words[0]) {
                        "repeat", "if" -> {
                            var until: String? = null
                            var times = "forever"
                            if (words[0] == "repeat") {
                                // repeat N / repeat forever / repeat [N|forever] until 条件 (1.0.188)
                                val loop = Regex("repeat\\s+(?:(forever|[0-9]+|\\$[A-Za-z_][A-Za-z0-9_]{0,31})\\s+)?until\\s+(.+)").matchEntire(line)
                                if (loop != null) {
                                    until = loop.groupValues[2].trim()
                                    ActionCondition.validate(until)
                                    times = loop.groupValues[1].ifEmpty { "forever" }
                                } else { count(2); times = words[1] }
                                require(times == "forever" || times.toIntOrNull()?.let { it in 1..10000 } == true ||
                                    variableReference(times) != null) {
                                    "repeat requires 1..10000, \$NAME or forever (optionally followed by until CONDITION)"
                                }
                            } else ActionCondition.validate(line.dropWhile { !it.isWhitespace() }.trim())
                            require(blocks.size < MAX_NESTING) { "At most $MAX_NESTING nested blocks" }
                            blocks += Block(words[0], if (words[0] == "repeat") times
                                else line.dropWhile { !it.isWhitespace() }.trim(), steps, target, until = until)
                            steps = mutableListOf()
                            size++
                        }
                        "try" -> {
                            count(1)
                            require(blocks.size < MAX_NESTING) { "At most $MAX_NESTING nested blocks" }
                            blocks += Block("try", "", steps, target)
                            steps = mutableListOf()
                            size++
                        }
                        "else" -> {
                            count(1)
                            val block = blocks.lastOrNull()
                            require(block != null && block.kind in setOf("if", "try") && block.yes == null) { "else requires an unmatched if or try" }
                            require(steps.isNotEmpty()) { "Empty ${block.kind} branch" }
                            block.yes = steps.toList(); steps = mutableListOf(); target = block.target
                        }
                        "end" -> {
                            count(1)
                            require(blocks.isNotEmpty()) { "Unexpected end" }
                            require(steps.isNotEmpty()) { "Empty control-flow block" }
                            val block = blocks.removeAt(blocks.lastIndex)
                            val closed = if (block.kind == "repeat") variableReference(block.argument).let { variable ->
                                Step.Repeat(block.argument.takeUnless { it == "forever" || variable != null }?.toInt(), steps.toList(),
                                    block.until, block.target ?: CURRENT_TARGET, countVariable = variable)
                            }
                            else if (block.kind == "try") Step.Try(block.yes ?: steps.toList(),
                                if (block.yes != null) steps.toList() else emptyList())
                            else Step.Branch(block.argument, block.yes ?: steps.toList(),
                                if (block.yes != null) steps.toList() else emptyList(), block.target ?: CURRENT_TARGET)
                            steps = block.parent; steps += closed; target = block.target
                        }
                        "call" -> {
                            require(words.size in 2..2 + MAX_ARGS) { "call takes a name and at most $MAX_ARGS values" }
                            steps += Step.Call(macroName(words[1]), words.drop(2)); size++
                        }
                        "break" -> {
                            count(1)
                            require(blocks.any { it.kind == "repeat" }) { "break must be inside repeat" }
                            steps += Step.Break; size++
                        }
                    }
                    require(size <= maxSteps) { "At most $maxSteps steps including control flow" }
                    return@map original
                }
                // 数の欄に `$名前` がある行は、実行する時に値を入れてから読む (1.2.137)。
                if (words[0] in VARIABLE_VERBS && !(words[0] == "tap" && words.getOrNull(1) == "ui") &&
                    VARIABLE_REFERENCE.containsMatchIn(line)) {
                    require(headers["version"] == "2") { "Variables (\$NAME) require version=2" }
                    steps += Step.Deferred(destination(), line)
                    size++
                    require(size <= maxSteps) { "At most $maxSteps steps" }
                    return@map original
                }
                val before = steps.size
                val targetBefore = target
                // `$n` を仮の値で検査して通らない行は、呼ばれたときに本当の値で検査する (保存はできる)。
                try {
                // `tap ui 対象` は座標の tap と別の手順 (1.0.189)。
                when (if (words[0] == "tap" && words.getOrNull(1) == "ui") "tap ui" else words[0]) {
                    "type-var" -> {
                        require(headers["version"] == "2") { "type-var requires version=2" }
                        require(words.size == 2 && words[1].matches(VARIABLE_NAME)) { "Use type-var NAME (names: letters, digits, _; up to 32)" }
                        steps += Step.Input(destination(), "", variable = words[1])
                    }
                    "type", "enter" -> {
                        require(headers["version"] == "2") { "${words[0]} requires version=2" }
                        if (words[0] == "enter") { count(1); steps += Step.Input(destination(), null) }
                        else {
                            val text = line.substring(4).trimStart()
                            require(text.length <= MAX_TYPE_CHARS) { "type takes at most $MAX_TYPE_CHARS characters" }
                            steps += Step.Input(destination(), text)
                        }
                    }
                    "set", "add" -> {
                        require(headers["version"] == "2") { "${words[0]} requires version=2" }
                        require(words.size >= 3 && words[1].matches(VARIABLE_NAME)) {
                            "Use ${words[0]} NAME ${if (words[0] == "add") "NUMBER" else "VALUE"} (names: letters, digits, _; up to 32)"
                        }
                        val value = line.split(Regex("\\s+"), limit = 3).last()
                        require(value.length <= MAX_VARIABLE_CHARS) { "Variable values take at most $MAX_VARIABLE_CHARS characters" }
                        if (words[0] == "add") {
                            count(3)
                            require(value.toLongOrNull()?.let { it in -1_000_000_000L..1_000_000_000L } == true ||
                                variableReference(value) != null) { "add takes a whole number or \$NAME" }
                        }
                        steps += Step.Set(words[1], value, add = words[0] == "add")
                    }
                    "dragspeed" -> {
                        require(headers["version"] == "2") { "dragspeed requires version=2" }
                        count(2)
                        steps += Step.DragSpeed(if (words[1] == "default") null else DRAG_SPEEDS.firstOrNull { it.toString() == words[1] }
                            ?: throw IllegalArgumentException("Use dragspeed 1, 2, 4, 8, 16 or default"))
                    }
                    "calc" -> {
                        require(headers["version"] == "2") { "calc requires version=2" }
                        val match = Regex("calc\\s+([A-Za-z_][A-Za-z0-9_]{0,31})\\s*=\\s*(.*)").matchEntire(line)
                        require(match != null) { "Use calc NAME = EXPRESSION (+ - * / and parentheses; names: letters, digits, _; up to 32)" }
                        val expression = match.groupValues[2].trim()
                        ActionCalc.parse(expression)
                        steps += Step.Calc(match.groupValues[1], expression)
                    }
                    "read-colors" -> {
                        require(headers["version"] == "2") { "read-colors requires version=2" }
                        require(words.size >= 3 && words[1].matches(VARIABLE_NAME)) {
                            "Use read-colors NAME X,Y ... (names: letters, digits, _; up to 32)"
                        }
                        val points = words.drop(2).map { point ->
                            val match = Regex("([0-9]{1,5}),([0-9]{1,5})").matchEntire(point)
                                ?: throw IllegalArgumentException("read-colors points are X,Y in px: $point")
                            match.groupValues[1].toInt() to match.groupValues[2].toInt()
                        }
                        require(points.size <= MAX_READ_COLOR_POINTS) { "read-colors reads at most $MAX_READ_COLOR_POINTS points" }
                        steps += Step.ReadColors(destination(), words[1], points)
                    }
                    "watch" -> {
                        require(headers["version"] == "2") { "watch requires version=2" }
                        // 最後の 2 語が `call 名前`。条件はその前すべて。
                        require(words.size >= 4 && words[words.size - 2] == "call") { "Use watch CONDITION call NAME" }
                        val condition = line.split(Regex("\\s+"), limit = 2).last().trim()
                            .removeSuffix(words.last()).trimEnd().removeSuffix("call").trim()
                        val expression = ActionCondition.parse(condition)
                        require(expression.terms.none { it is ActionCondition.Term.Shell }) { "watch conditions cannot use command" }
                        steps += Step.Watch(destination(), condition, macroName(words.last()))
                    }
                    "run-output" -> {
                        require(headers["version"] == "2") { "run-output requires version=2" }
                        val text = line.dropWhile { !it.isWhitespace() }.trimStart()
                        require(text.isNotBlank()) { "Empty shell command" }
                        steps += Step.RunOutput(destination(), text)
                    }
                    "wait-until", "wait-while" -> {
                        require(headers["version"] == "2") { "Condition waits require version=2" }
                        require(words.size >= 3) { "${words[0]} requires milliseconds and a condition" }
                        val ms = millis(1, 0, MAX_CONDITION_WAIT_MS)
                        val condition = line.split(Regex("\\s+"), limit = 3).last()
                        ActionCondition.validate(condition)
                        steps += Step.WaitFor(destination(), condition, words[0] == "wait-until", ms)
                    }
                    "click", "long-click", "wait-ui" -> {
                        require(headers["version"] == "2") { "UI elements require version=2" }
                        val wait = words[0] == "wait-ui"
                        require(words.size >= if (wait) 3 else 2) { "UI operation requires a selector" }
                        val ms = if (wait) millis(1, 1, 30000) else 0
                        val selector = line.split(Regex("\\s+"), limit = if (wait) 3 else 2).last()
                        steps += Step.Ui(destination(), words[0], ActionSelector.parse(selector), ms)
                    }
                    "target" -> { count(2); target = if (words[1] == CURRENT_TARGET) CURRENT_TARGET else packageName(words[1]) }
                    "launch" -> { count(2); target = packageName(words[1]); steps += Step.Launch(words[1]) }
                    "wait" -> { count(2); steps += Step.Wait(millis(1, 0, 30000)) }
                    "key" -> {
                        count(2)
                        require(words[1] in setOf("back", "home", "recents", "shade", "quicksettings", "screenshot", "split", "lock")) { "Unknown Android key" }
                        steps += Step.Key(words[1])
                    }
                    "command" -> {
                        val text = line.dropWhile { !it.isWhitespace() }.trimStart()
                        require(text.isNotBlank()) { "Empty shell command" }
                        steps += Step.Command(text)
                    }
                    "tap ui" -> {
                        require(headers["version"] == "2") { "tap ui requires version=2" }
                        require(words.size >= 3) { "tap ui requires a selector" }
                        steps += Step.UiTap(destination(), ActionSelector.parse(line.split(Regex("\\s+"), limit = 3).last()))
                    }
                    "tap", "long-press", "swipe" -> {
                        val swipe = words[0] == "swipe"
                        if (swipe) require(words.size in 7..8) { "Wrong arguments: swipe" }
                        else count(if (words[0] == "tap") 4 else 5)
                        val written = if (swipe && words.size == 8) words[7] else "linear"
                        require(written in setOf("linear", "accelerate", "decelerate")) { "Swipe speed must be linear, accelerate or decelerate" }
                        require(!(fling && written == "decelerate")) { "fling cannot be used with decelerate" }
                        // 払いは離す瞬間がいちばん速い。人らしい操作を切っているときは accelerate (t²) で送る。
                        val easing = if (fling) "accelerate" else written
                        require(words[1] in setOf("px", "percent")) { "Coordinate unit must be px or percent" }
                        val maximum = if (words[1] == "percent") 100f else 32767f
                        val x1 = number(2, 0f, maximum); val y1 = number(3, 0f, maximum)
                        steps += Step.Stroke(destination(), words[1], x1, y1,
                            if (swipe) number(4, 0f, maximum) else x1,
                            if (swipe) number(5, 0f, maximum) else y1,
                            if (swipe) millis(6, 1, 3000) else if (words[0] == "tap") 80 else millis(4, 500, 3000),
                            easing = easing, fling = swipe && easing == "accelerate")
                    }
                    "double-tap" -> {
                        count(5)
                        require(words[1] in setOf("px", "percent")) { "Coordinate unit must be px or percent" }
                        val max = if (words[1] == "percent") 100f else 32767f
                        val x = number(2, 0f, max); val y = number(3, 0f, max)
                        steps += Step.Stroke(destination(), words[1], x, y, x, y, 80,
                            taps = 2, gapMs = millis(4, 40, 300))
                    }
                    "pinch-in", "pinch-out", "swipe-two" -> {
                        val two = words[0] == "swipe-two"
                        val required = if (two) 9 else 7
                        require(words.size in required..required + 1) { "Wrong arguments: ${words[0]}" }
                        require(words[1] in setOf("px", "percent")) { "Coordinate unit must be px or percent" }
                        val max = if (words[1] == "percent") 100f else 32767f
                        val easing = words.getOrNull(required) ?: "linear"
                        require(easing in ActionGesture.EASINGS) { "Swipe speed must be linear, accelerate or decelerate" }
                        val ms = millis(required - 1, 1, 3000)
                        val x = number(2, 0f, max); val y = number(3, 0f, max)
                        val first: List<ActionGesture.Point>
                        val second: List<ActionGesture.Point>
                        if (two) {
                            val x2 = number(4, 0f, max); val y2 = number(5, 0f, max)
                            val dx = number(6, -max, max); val dy = number(7, -max, max)
                            require(dx != 0f || dy != 0f) { "Two fingers require different positions" }
                            first = ActionGesture.line(x, y, x2, y2, ms, easing)
                            second = first.map { it.copy(x = it.x + dx, y = it.y + dy) }
                        } else {
                            val start = number(4, 0.001f, max); val end = number(5, 0.001f, max)
                            require(if (words[0] == "pinch-in") start > end else start < end) { "Check the pinch start/end spacing" }
                            first = ActionGesture.line(x - start / 2, y, x - end / 2, y, ms, easing)
                            second = ActionGesture.line(x + start / 2, y, x + end / 2, y, ms, easing)
                        }
                        require((first + second).all { it.x in 0f..max && it.y in 0f..max }) { "Finger coordinates are outside the coordinate range" }
                        steps += Step.Stroke(destination(), words[1], first.first().x, first.first().y,
                            first.last().x, first.last().y, ms, first, easing, second)
                    }
                    // 指を離さずに点を順に通る (各区間を同じ時間で)。パズルのように、離すと終わる画面のためのもの。
                    // 記録した軌跡 (swipe-path) と違い、点は手で決めて速さは一定。再生は同じ時刻つきの軌跡で行う。
                    "drag" -> {
                        require(words.size >= 5) { "drag requires a unit, milliseconds per segment and at least two X,Y points" }
                        require(words[1] in setOf("px", "percent")) { "Coordinate unit must be px or percent" }
                        val step = millis(2, 20, 1000)
                        val maximum = if (words[1] == "percent") 100f else 32767f
                        val coordinates = words.drop(3).map { token ->
                            val parts = token.split(',')
                            val x = parts.getOrNull(0)?.toFloatOrNull()
                            val y = parts.getOrNull(1)?.toFloatOrNull()
                            require(parts.size == 2 && x != null && y != null && x in 0f..maximum && y in 0f..maximum) {
                                "drag points use X,Y within the coordinate range"
                            }
                            x to y
                        }
                        require(coordinates.size in 2..MAX_DRAG_POINTS) { "drag takes 2..$MAX_DRAG_POINTS points" }
                        val total = step * (coordinates.size - 1)
                        require(total <= ActionGesture.MAX_MS) { "The whole drag must finish within ${ActionGesture.MAX_MS} ms" }
                        val path = coordinates.mapIndexed { i, (x, y) -> ActionGesture.Point(x, y, i * step) }
                        steps += Step.Stroke(destination(), words[1], path.first().x, path.first().y,
                            path.last().x, path.last().y, total, path, waypoints = true, fling = fling)
                    }
                    "swipe-path", "swipe-two-path", "touch" -> {
                        require(headers["version"] == "2") { "Freehand swipes require version=2" }
                        require(words.size >= 4) { "Freehand swipe requires a unit and timed points" }
                        val tracks = words.drop(2).joinToString(" ").split('|')
                        require(if (words[0] == "touch") tracks.size in 1..2 else tracks.size == if (words[0] == "swipe-two-path") 2 else 1) { "Wrong number of freehand fingers" }
                        val path = ActionGesture.parse(words[1], tracks[0])
                        val second = tracks.getOrNull(1)?.let { ActionGesture.parse(words[1], it, startsAtZero = words[0] != "touch") }.orEmpty()
                        require(words[0] == "touch" || second.isEmpty() || second.map { it.ms } == path.map { it.ms }) { "Two fingers require matching sample times" }
                        steps += Step.Stroke(destination(), words[1], path.first().x, path.first().y,
                            path.last().x, path.last().y, maxOf(path.last().ms, second.lastOrNull()?.ms ?: 0), path, secondPath = second)
                    }
                    "scroll" -> {
                        count(5)
                        val speed = number(1, -40000f, 40000f)
                        require(kotlin.math.abs(speed) >= 50f) { "Scroll speed: 50..40000 dp/s, negative moves forward" }
                        steps += Step.Scroll(destination(), speed, millis(2, 1, 30000), number(3, 10f, 90f), number(4, 10f, 90f))
                    }
                    else -> throw IllegalArgumentException("Unknown step: ${words[0]}")
                }
                if (exact) steps[steps.lastIndex] = (steps.last() as Step.Stroke).copy(exact = true)
                } catch (e: IllegalArgumentException) {
                    if (!bound || args != null) throw e
                    while (steps.size > before) steps.removeAt(steps.lastIndex)
                    target = targetBefore
                    steps += Step.Wait(0)
                }
                size += steps.size - before
                require(size <= maxSteps) { "At most $maxSteps steps" }
                original
            }
            require(blocks.isEmpty()) { "Missing end for control-flow block" }
            require(headers["version"] in setOf("1", "2")) { "Start the definition with version=1 or version=2" }
            require(steps.isNotEmpty()) { "No executable steps" }
            val timeout = (headers["timeout"] ?: "30").toLongOrNull()
            require(timeout != null && timeout in 0..300) { "timeout must be 0..300 seconds (0 = no limit)" }
            val screen = headers["screen"]?.let {
                val match = Regex("([0-9]+)x([0-9]+)@([0-3])").matchEntire(it)
                    ?: throw IllegalArgumentException("screen must be WIDTHxHEIGHT@ROTATION or current when saving")
                Screen(match.groupValues[1].toInt(), match.groupValues[2].toInt(), match.groupValues[3].toInt())
            }
            val flat = allSteps(steps)
            if (flat.any { it is Step.Stroke || it is Step.Scroll || it is Step.Deferred && it.verb != "wait" })
                require(screen != null) { "Coordinates/scroll require screen=current or saved geometry" }
            val colors = flat.mapNotNull { when (it) { is Step.Branch -> it.condition; is Step.WaitFor -> it.condition
                is Step.Watch -> it.condition; is Step.Repeat -> it.until; else -> null } }
                .flatMap { ActionCondition.parse(it).terms }.filterIsInstance<ActionCondition.Term.Color>()
            if (colors.isNotEmpty()) {
                require(screen != null) { "Colour conditions require screen=current or saved geometry" }
                require(colors.all { it.x < screen.width && it.y < screen.height }) { "Colour points are outside the saved screen" }
            }
            val reads = flat.filterIsInstance<Step.ReadColors>().flatMap { it.points }
            if (reads.isNotEmpty()) {
                require(screen != null) { "read-colors requires screen=current or saved geometry" }
                require(reads.all { (x, y) -> x < screen.width && y < screen.height }) { "read-colors points are outside the saved screen" }
            }
            flat.filterIsInstance<Step.Stroke>().forEach { it.tracks(screen!!) }
            val dragSpeed = headers["dragspeed"]?.let { raw ->
                DRAG_SPEEDS.firstOrNull { it.toString() == raw }
                    ?: throw IllegalArgumentException("dragspeed must be 1, 2, 4, 8 or 16")
            }
            val human = when (val value = headers["human"]) {
                null, "off" -> 0
                "on" -> ActionHumanize.DEFAULT_LEVEL
                else -> value.toIntOrNull()?.takeIf { it in 0..ActionHumanize.MAX_LEVEL }
                    ?: throw IllegalArgumentException("human must be on, off or 0..${ActionHumanize.MAX_LEVEL}")
            }
            val jitter = ActionHumanize.Parts.parse(headers["jitter"])
            val routine = when (headers["routine"]) {
                null, "off" -> false
                "on" -> true
                else -> throw IllegalArgumentException("routine must be on or off")
            }
            val cleanup = headers["cleanup"]?.trim()?.takeIf { it.isNotEmpty() }
            return ActionDefinition(lines.joinToString("\n").trimEnd() + "\n", timeout * 1000, screen, steps.toList(), human,
                args.orEmpty(), templated, jitter, routine, cleanup, dragSpeed ?: 1, dragSpeed)
        }
    }
}
