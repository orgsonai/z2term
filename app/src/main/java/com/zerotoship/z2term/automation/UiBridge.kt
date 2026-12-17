package com.zerotoship.z2term.automation

import android.annotation.SuppressLint
import android.app.KeyguardManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.RemoteInput
import com.zerotoship.z2term.R
import com.zerotoship.z2term.automation.UiBridgePolicy.Level
import com.zerotoship.z2term.automation.UiBridgePolicy.Target
import com.zerotoship.z2term.edge.AndroidActions
import com.zerotoship.z2term.edge.AndroidUiLook
import com.zerotoship.z2term.edge.AppLaunch
import com.zerotoship.z2term.icon.setZ2SmallIcon
import com.zerotoship.z2term.service.EventEmitter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * `z2-ui` の受付 (AI からのアプリ操作)。設計は `docs/ja/AI-BRIDGE.md`。
 *
 * **可否の判定はすべてここで行う。** 段階 ([UiBridgePolicy.Level])・承認・一時停止・指示・停止・
 * 記録を 1 か所に集め、[AndroidUiLook] には判定を済ませた操作だけを渡す。
 *
 * 返事は常に 1 行の JSON (`{"ok":true,…}` / `{"ok":false,"error":"<コード>","message":"…"}`)。
 * AI はコードで次の手を分ける。
 *
 * ⭐ **割り込みは「次の呼び出しへの返事」として届ける。** AI の操作中は対象アプリが前面にいて、
 * 人は AI のタブに文字を打てない。通知の「一時停止」「指示を送る」「停止」で状態を変えておき、
 * AI が次に `z2-ui` を呼んだときに `paused` / `interrupted` / `stopped` を返す。実行中の 1 手
 * (待ち・承認待ち) は [generation] が進んだ時点で止める。
 *
 * ⭐ **通知まで指が届かないときのために、操作先の上に帯を出す (1.0.102、issue #2)。** 常駐通知を出している間、
 * [ActionRunOverlay] の帯に ‖ (▶) と ■ (許可を外さずに終わらせる [end]) を置く。通知欄を下ろしたときも一時停止する ([shadeWatch])。
 * 帯は合成の入力 (AI の指) では押せない。AI がシェルで操作マクロを書いて z2term の「再開」を押す回り道は、
 * 一時停止・停止の間はマクロに z2term 自身を操作させないことで塞ぐ ([holdsOwnScreen])。
 *
 * ⚠ **通知のボタンは [controlToken] を持つ。** AI は同じ uid で `cmd activity broadcast` を
 * 打てるので、印の無い放送を受け付けると「再開」「許可」を AI 自身が押せてしまう。印はこの
 * プロセスのメモリにしか無い。
 */
@SuppressLint("MissingPermission")
internal object UiBridge {
    private const val TAG = "UiBridge"
    // ⚠ 1.0.108 までの "z2term_ui" は「低」の重要度で、通知欄の「サイレント」の段で z2term の常駐通知と
    // 一緒に「z2term 3」へたたまれ、まとめと通知を 2 回広げないと「再開」「停止」を押せなかった。
    // 操作マクロの通知 (1.0.95) と同じく、音もバイブも無しの「既定」にしてふつうの段に出す (1.0.109)。
    // 重要度は作ったあとで変えられないので、チャネルを作り直す。
    private const val CHANNEL = "z2term_ui_v2"
    private const val LEGACY_CHANNEL = "z2term_ui"
    private const val CHANNEL_ASK = "z2term_ui_ask"
    /** 帯が開いて選択肢を見せているときの確認 (1.2.73)。音もバナーも無し。重要度は作った後で変えられないので別のチャンネル。 */
    private const val CHANNEL_ASK_QUIET = "z2term_ui_ask_quiet"
    private const val NOTIFY_RUNNING = 7820
    private const val NOTIFY_ASK = 7821
    private const val IDLE_MS = 120_000L
    private const val ANSWER_MS = 60_000L
    private val CONTROL = setOf("status", "pause", "say", "stop")

    private val worker = Executors.newSingleThreadExecutor { Thread(it, "z2-ui").apply { isDaemon = true } }
    // 一時停止・停止は、承認待ちや wait で塞がっている worker の後ろに並ばせない。
    private val control = Executors.newSingleThreadExecutor { Thread(it, "z2-ui-control").apply { isDaemon = true } }
    private val main = Handler(Looper.getMainLooper())
    private val busyFlag = AtomicBoolean(false)
    private val generation = AtomicInteger()
    private val controlToken = UUID.randomUUID().toString()
    private val grants = ConcurrentHashMap<String, Long>()
    @Volatile private var paused = false
    @Volatile private var message: String? = null
    /** 帯の ■ で終わらせた印。次の呼び出しに 1 回だけ `ended` を返す (許可はそのまま、1.0.110)。 */
    @Volatile private var ended = false
    @Volatile private var lastPackage: String? = null
    @Volatile private var pending: Pending? = null
    /** `z2-ui ask` で答えを待っている問い (1.2.70)。 */
    @Volatile private var asking: Pending? = null
    /**
     * 帯に出している問い (1.2.70)。確認 (許可／拒否) と `z2-ui ask`。帯を出し直したときにも出す ([syncBar])。
     */
    private class BarQuestion(val text: String, val choices: List<String>, val pick: (Int) -> Unit)
    @Volatile private var barQuestion: BarQuestion? = null
    /**
     * 問いで自動で開いた帯を、人が文字を押して畳んだ問い (1.2.73)。その問いの間は畳んだまま「?」の印だけ出す。
     * 1.2.71・1.2.72 は問いの間は開いたままで、文字を押しても畳めなかった (利用者の報告)。
     */
    @Volatile private var collapsedQuestion: BarQuestion? = null
    /** 帯の 2 行目に流す AI の言葉 (`z2-ui tell`) と、最後に始めた操作 (1.2.70)。 */
    @Volatile private var aiNote: String? = null
    @Volatile private var activity: String? = null
    private var protectedCache: Set<String>? = null

    /** 操作を送っている最中。z2-action はこの間始めない。 */
    val busy get() = busyFlag.get()
    val isPaused get() = paused

    /** 一時停止・停止の間。操作マクロに z2term 自身の画面を操作させない (AI が回り道で再開できないように、1.0.103)。 */
    fun holdsOwnScreen(context: Context): Boolean = paused || UiBridgeSettings(context).stopped

    private class Pending(val nonce: String, val minutes: Int) {
        val latch = CountDownLatch(1)
        @Volatile var answer: String? = null
        /** 答えた場所 (1.2.73)。"bar" か "notification"。断った理由を AI に返すため。 */
        @Volatile var source: String? = null
    }

    fun submit(context: Context, args: List<String>, reply: (Boolean, String) -> Unit) {
        val app = context.applicationContext
        val verb = args.firstOrNull().orEmpty()
        (if (verb in CONTROL) control else worker).execute {
            // MCP は 1 行の JSON-RPC を受けて 1 行を返す (通知には何も返さない)。中で execute() を呼ぶ。
            if (verb == "mcp") {
                val out = try { UiBridgeMcp.handle(app, args.getOrNull(1).orEmpty()) } catch (e: Exception) {
                    Log.w(TAG, "z2-ui mcp failed", e); ""
                }
                reply(true, out)
                return@execute
            }
            val result = execute(app, verb, args.drop(1))
            reply(result.optBoolean("ok"), result.toString())
        }
    }

    /**
     * 撮って保存し、結果の JSON を返す。画像の (x, y) は画面の (box.x + x / scale, box.y + y / scale)。
     * [stableMs] > 0 なら動きが止まるまで待つ (`stable` が止まったかどうか)。
     */
    private fun takeShot(app: Context, settings: UiBridgeSettings, scale: Float, jpeg: Boolean, stableMs: Long, delayMs: Long,
        box: android.graphics.Rect? = null, ifChanged: Boolean = false, expectChange: Boolean = false, colors: ColorSpec? = null,
        strict: Boolean? = null): JSONObject =
        runBlocking { shotJson(app, settings, scale, jpeg, stableMs, delayMs, box = box, ifChanged = ifChanged,
            expectChange = expectChange, colors = colors, strict = strict) }

    /** [takeShot] の中身。指を置いたまま撮る `--peek` は操作の途中から呼ぶので、止めずに待てる形で持つ。[base] はファイル名。 */
    private suspend fun shotJson(app: Context, settings: UiBridgeSettings, scale: Float, jpeg: Boolean, stableMs: Long, delayMs: Long,
        base: String = "shot", box: android.graphics.Rect? = null, ifChanged: Boolean = false, expectChange: Boolean = false,
        colors: ColorSpec? = null, strict: Boolean? = null): JSONObject {
        if (android.os.Build.VERSION.SDK_INT < 30) throw Refusal("unsupported", "Screen capture requires Android 11")
        val name = if (jpeg) "$base.jpg" else "$base.png"
        val file = File(app.filesDir, "shared_home/.z2term/ui/$name")
        val shot = AndroidUiLook.shot(file, scale, jpeg, { gateLook(app, settings, it) }, stableMs, delayMs, box, ifChanged,
            expectChange, colors?.at, strict ?: settings.strictSettle)
        lastPackage?.let { touch(app, it) }
        val common: JSONObject.() -> Unit = {
            shot.stable?.let { put("stable", it).put("waited_ms", shot.waitedMs) }
            shot.changed?.let { put("changed", it) }
            // 同じ 1 枚から読んだ色。変わっていなくても返す (次の判断の入力になるため)。
            if (colors != null && shot.rgb != null) putColors(colors, shot.rgb)
        }
        // 変わっていなければ画像は書いていない。AI は前に読んだ画像のままでよい。
        if (shot.unchanged) return success().put("unchanged", true)
            .put("box", JSONArray(listOf(shot.box.left, shot.box.top, shot.box.width(), shot.box.height()))).apply(common)
        return success().put("path", "/root/.z2term/ui/$name").put("size", JSONArray(listOf(shot.size.width, shot.size.height)))
            .put("box", JSONArray(listOf(shot.box.left, shot.box.top, shot.box.width(), shot.box.height()))).put("scale", scale.toDouble())
            .apply(common)
    }

    /** `--shot` を受ける命令 (操作のあとの画面を同じ呼び出しで返す)。 */
    private val SHOT_AFTER = setOf("tap", "long", "type", "enter", "key", "open", "scroll", "swipe", "drag", "noti")
    /**
     * 操作の命令から外す撮影の指定。`--box` は `--shot` と `--peek` の両方、`--if-changed` / `--expect-change` /
     * 色の指定 (`--grid` / `--radius` / `--hex`) は `--shot` だけに効く。
     */
    private val CAPTURE_FLAGS = setOf("--shot", "--settle", "--peek", "--box", "--if-changed", "--expect-change", "--grid", "--radius", "--hex",
        "--settle-check", "--watch")

    /**
     * `--settle-check strict|loose`。strict = 区画ごとにも動きを見る (1.0.42 の判定)、loose = 画面全体の平均だけ
     * (1.0.41 まで)。指定が無ければ AI 操作の設定 ([UiBridgeSettings.strictSettle]) に従う。
     */
    private fun settleCheck(arg: String?): Boolean = when (arg) {
        "strict" -> true
        "loose" -> false
        else -> throw Refusal("bad_args", "--settle-check takes strict or loose")
    }
    /** `--peek` を受ける命令 (指を置いている間の画面を返す)。座標の長押し・スワイプ・なぞるだけ。 */
    private val PEEK = setOf("long", "swipe", "drag")

    /** 操作の命令から外した撮影の指定。[settle] は `--shot` / `--settle`、[peek] は `--peek` のミリ秒。 */
    private class Capture(val settle: Long?, val peek: Long?, val box: android.graphics.Rect? = null, val ifChanged: Boolean = false,
        val expectChange: Boolean = false, val colors: ColorSpec? = null, val strict: Boolean? = null, val watch: Boolean = false)

    /** `--box X,Y,W,H` (画面のピクセル)。撮る範囲を窓の一部に絞る。 */
    private fun box(arg: String?): android.graphics.Rect {
        val v = arg?.split(',')?.map { it.toIntOrNull() }
        if (v == null || v.size != 4 || v.any { it == null } || v[0]!! < 0 || v[1]!! < 0 || v[2]!! < 1 || v[3]!! < 1)
            throw Refusal("bad_args", "--box looks like X,Y,W,H in screen pixels")
        return android.graphics.Rect(v[0]!!, v[1]!!, v[0]!! + v[2]!!, v[1]!! + v[3]!!)
    }

    /**
     * 操作の命令から `--shot` / `--settle MS` / `--peek MS` を外す。`--shot` があれば、操作のあと画面の動きが
     * 止まるのを待ってから撮り (縮小 0.5 の JPEG)、結果の `shot` に入れる。AI は押すたびに撮り直す必要が無くなり、
     * 1 手で考える回数が 2 回から 1 回になる。`--peek` は指を置いてから MS 後、離す前に撮って `peek` に入れる。
     * `--expect-change` は前回返した画像から変わるのを待ってから止まるのを待つ。`--grid …` は同じ 1 枚から色も読む。
     * どれも手順の記録 (save) には残さない (見るだけで、操作の中身は変えないため)。
     */
    private fun capture(verb: String, args: List<String>): Pair<List<String>, Capture> {
        if (verb !in SHOT_AFTER || args.none { it in CAPTURE_FLAGS }) return args to Capture(null, null)
        // 色の指定は点の並び (drag の点など) を食べないよう、--grid の形だけを取り出す。
        val (colors, left) = takeColors(args, positional = false)
        val rest = mutableListOf<String>()
        var settle: Long? = null
        var peek: Long? = null
        var area: android.graphics.Rect? = null
        var ifChanged = false
        var expectChange = false
        var strict: Boolean? = null
        var watch = false
        var i = 0
        while (i < left.size) {
            when (left[i]) {
                "--watch" -> watch = true
                "--shot" -> settle = settle ?: UiBridgePolicy.SETTLE_DEFAULT_MS
                "--settle" -> settle = left.getOrNull(++i)?.toLongOrNull()?.takeIf { it in 1..UiBridgePolicy.SETTLE_MAX_MS }
                    ?: throw Refusal("bad_args", "--settle takes 1..${UiBridgePolicy.SETTLE_MAX_MS} ms")
                "--peek" -> {
                    if (verb !in PEEK) throw Refusal("bad_args", "--peek is only for long @X,Y, swipe and drag")
                    peek = left.getOrNull(++i)?.toLongOrNull()?.takeIf { it >= 0 }
                        ?: throw Refusal("bad_args", "--peek takes milliseconds after the finger goes down")
                }
                "--box" -> area = box(left.getOrNull(++i))
                "--if-changed" -> ifChanged = true
                "--expect-change" -> expectChange = true
                "--settle-check" -> strict = settleCheck(left.getOrNull(++i))
                else -> rest += left[i]
            }
            i++
        }
        if ((area != null || ifChanged) && settle == null && peek == null) throw Refusal("bad_args", "--box and --if-changed go with --shot or --peek")
        if ((expectChange || colors != null || strict != null) && settle == null)
            throw Refusal("bad_args", "--expect-change, --grid and --settle-check go with --shot")
        return rest to Capture(settle, peek, area, ifChanged, expectChange, colors, strict, watch)
    }

    /** `--peek` の撮影。失敗しても操作は止めず、失敗の JSON を `peek` に入れる。 */
    private fun peeker(app: Context, settings: UiBridgeSettings, atMs: Long?, box: android.graphics.Rect?) = atMs?.let {
        AndroidUiLook.Peek(it) {
            try { shotJson(app, settings, 0.5f, true, 0L, 0L, "peek", box) } catch (e: Refusal) { failure(e.code, e.message.orEmpty()) }
        }
    }

    /** `--peek MS` は指を離す前でなければ意味が無い。[duration] は指を置いている長さ。 */
    private fun checkPeek(peek: Long?, duration: Long) {
        if (peek != null && peek >= duration) throw Refusal("bad_args", "--peek must be shorter than the gesture ($duration ms)")
    }

    private fun JSONObject.putPeek(peek: AndroidUiLook.Peek?) = apply {
        peek?.let { p -> p.result?.let { put("peek", it.put("held", p.held)) } }
    }

    /** 1 回の呼び出し。判定・実行・記録・手順の控えまで。CLI と MCP で共通。 */
    internal fun execute(app: Context, verb: String, rawArgs: List<String>): JSONObject {
        val startedAt = SystemClock.elapsedRealtime()
        // マス (`--cells … c3r2`) は先に座標へ置き換える。seq は 1 手ずつここを通るので、まとめては見ない。
        val (args, capture) = try { capture(verb, if (verb == "seq") rawArgs else UiBridgePolicy.cells(verb, rawArgs)) } catch (e: Refusal) { return failure(e.code, e.message.orEmpty()) }
        val settle = capture.settle
        val result = try {
            handle(app, verb, args, capture).also { done ->
                // 操作が成功したときだけ撮る。直後は画面がまだ反応していないことがあるので 250 ms 置いてから。
                if (settle != null && done.optBoolean("ok")) done.put("shot", try {
                    takeShot(app, UiBridgeSettings(app), 0.5f, true, settle, 250L, capture.box, capture.ifChanged,
                        capture.expectChange, capture.colors, capture.strict)
                } catch (e: Refusal) { failure(e.code, e.message.orEmpty()) })
            }
        } catch (e: Refusal) {
            failure(e.code, e.message.orEmpty())
        } catch (e: Exception) {
            Log.w(TAG, "z2-ui $verb failed", e)
            failure("error", e.message ?: e.javaClass.simpleName)
        }
        // seq は中の 1 手ずつを記録・控えるので、まとめた呼び出し自体は残さない。
        if (verb !in setOf("status", "", "seq")) log(app, verb, args, result, SystemClock.elapsedRealtime() - startedAt)
        if (verb != "seq" && result.optBoolean("ok")) UiBridgeRecorder.record(verb, args)
        return result
    }

    internal fun failure(code: String, text: String) = JSONObject().put("ok", false).put("error", code).put("message", text)
    internal fun success() = JSONObject().put("ok", true)

    private fun handle(app: Context, verb: String, args: List<String>, capture: Capture = Capture(null, null)): JSONObject {
        val settings = UiBridgeSettings(app)
        AndroidUiLook.showTrail = settings.showTrail
        val peek = capture.peek
        return when (verb) {
            "status" -> { count(args, 0); status(app, settings) }
            "pause" -> { count(args, 0); pause(app); success() }
            "say" -> {
                count(args, 1)
                val text = args[0].trim().takeIf { it.isNotEmpty() && it.length <= 2000 }
                    ?: throw Refusal("bad_args", "z2-ui say TEXT (1..2000 characters)")
                say(app, text); success()
            }
            "stop" -> { count(args, 0); stop(app); success() }
            "tell" -> {
                count(args, 1)
                val text = args[0].trim().replace(Regex("\\s+"), " ").takeIf { it.isNotEmpty() && it.length <= UiBridgePolicy.TELL_MAX }
                    ?: throw Refusal("bad_args", "z2-ui tell TEXT (1..${UiBridgePolicy.TELL_MAX} characters)")
                enter(settings, false)
                aiNote = text
                activity = null
                showRunning(app)
                success()
            }
            "ask" -> ask(app, settings, args)
            "run" -> runMacro(app, settings, args)
            "done" -> {
                val stay = when (args) {
                    emptyList<String>() -> false
                    listOf("--stay") -> true
                    else -> throw Refusal("bad_args", "z2-ui done [--stay]")
                }
                done(app, settings, stay)
            }
            "allow" -> if (args.isEmpty()) status(app, settings) else exclusive { allow(app, settings, args) }
            "front" -> { count(args, 0); enter(settings, false); front(app, settings) }
            "look" -> {
                val flags = lookFlags(args)
                enter(settings, false)
                device(app)
                val snapshot = runBlocking { AndroidUiLook.look(flags.all, flags.within) { gateLook(app, settings, it) } }
                touch(app, snapshot.pkg)
                val screen = ActionRuntime.screen(app)
                success().put("screen", snapshot.screen).put("package", snapshot.pkg).put("app", label(app, snapshot.pkg))
                    .put("app_version", UiBridgeNotes.appVersion(app, snapshot.pkg) ?: JSONObject.NULL)
                    .put("notes", UiBridgeNotes.summary(app, snapshot.pkg))
                    .put("size", JSONArray(listOf(screen.width, screen.height))).put("rotation", screen.rotation).apply {
                        if (flags.tree) put("tree", AndroidUiLook.tree(snapshot))
                        else put("elements", JSONArray(snapshot.elements.mapIndexed { i, e -> e.json(i + 1) }))
                    }
            }
            "shot" -> {
                val (colorSpec, shotArgs) = takeColors(args, positional = false)
                var expectChange = false
                var strict: Boolean? = null
                var scale = 1f
                var jpeg = false
                var stable = 0L
                var area: android.graphics.Rect? = null
                var ifChanged = false
                var i = 0
                while (i < shotArgs.size) {
                    when (shotArgs[i]) {
                        "--scale" -> scale = shotArgs.getOrNull(++i)?.toFloatOrNull()?.takeIf { it in 0.1f..1f }
                            ?: throw Refusal("bad_args", "Scale must be 0.1..1")
                        "--jpeg" -> jpeg = true
                        // 「--stable」だけなら既定の最大待ち。後ろに数字があればそれを最大待ちにする。
                        "--stable" -> {
                            val next = shotArgs.getOrNull(i + 1)?.toLongOrNull()
                            stable = if (next == null) UiBridgePolicy.SETTLE_DEFAULT_MS else {
                                i++
                                next.takeIf { it in 1..UiBridgePolicy.SETTLE_MAX_MS }
                                    ?: throw Refusal("bad_args", "--stable takes 1..${UiBridgePolicy.SETTLE_MAX_MS} ms")
                            }
                        }
                        "--box" -> area = box(shotArgs.getOrNull(++i))
                        "--if-changed" -> ifChanged = true
                        "--expect-change" -> expectChange = true
                        "--settle-check" -> strict = settleCheck(shotArgs.getOrNull(++i))
                        else -> throw Refusal("bad_args", "z2-ui shot [--scale 0.1..1] [--jpeg] [--stable [MS]] [--settle-check strict|loose] " +
                            "[--box X,Y,W,H] [--if-changed] [--expect-change] [--grid X0,Y0 DX,DY COLSxROWS [--radius R] [--hex]]")
                    }
                    i++
                }
                enter(settings, false)
                device(app)
                takeShot(app, settings, scale, jpeg, stable, 0L, area, ifChanged, expectChange, colorSpec, strict)
            }
            "colors" -> { enter(settings, false); device(app); colors(app, settings, args) }
            "seq" -> seq(app, settings, args)
            "scroll" -> {
                count(args, 2)
                val target = UiBridgePolicy.target(args[0])
                if (target is Target.Point) throw Refusal("bad_args", "scroll takes #N, text=, desc= or id=; use swipe for coordinates")
                exclusive { operate(app, settings, verb, target, args[1], false, watch = capture.watch) }
            }
            "swipe" -> {
                val words = UiBridgePolicy.spread(args)
                require(words.size in 4..5) { "z2-ui swipe X1 Y1 X2 Y2 [MS]" }
                val points = words.take(4).map { it.toIntOrNull()?.takeIf { v -> v >= 0 } ?: throw Refusal("bad_args", "Coordinates are pixels (0 or more)") }
                val ms = words.getOrNull(4)?.let { it.toLongOrNull()?.takeIf { v -> v in 50..3000 } ?: throw Refusal("bad_args", "Duration must be 50..3000 ms") } ?: 300L
                checkPeek(peek, ms)
                exclusive { swipe(app, settings, points, ms, peeker(app, settings, peek, capture.box)) }
            }
            "drag" -> {
                var step = 100L
                var hold = 0L
                val points = mutableListOf<Pair<Int, Int>>()
                val words = UiBridgePolicy.spread(args)
                var i = 0
                while (i < words.size) {
                    val arg = words[i]
                    if (arg == "--step") {
                        step = words.getOrNull(++i)?.toLongOrNull()?.takeIf { it in 20..1000 }
                            ?: throw Refusal("bad_args", "--step must be 20..1000 ms")
                    } else if (arg == "--hold") {
                        // 始点で指を止める長さ。触れてすぐ動くと「掴んだ」と認めない画面のため。
                        hold = words.getOrNull(++i)?.toLongOrNull()?.takeIf { it in 0..2000 }
                            ?: throw Refusal("bad_args", "--hold must be 0..2000 ms")
                    } else {
                        val xy = arg.removePrefix("@").split(',').map { it.toIntOrNull() }
                        if (xy.size != 2 || xy.any { it == null || it < 0 }) throw Refusal("bad_args", "Points look like 540,1200")
                        points += xy[0]!! to xy[1]!!
                    }
                    i++
                }
                if (points.size !in 2..256) throw Refusal("bad_args", "drag takes 2..256 points")
                val ms = step * (points.size - 1)
                if (ms + hold > 30_000) throw Refusal("bad_args", "The whole drag must finish within 30000 ms")
                checkPeek(peek, ms + hold)
                exclusive { drag(app, settings, points, ms, peeker(app, settings, peek, capture.box), hold) }
            }
            "tap", "enter" -> { count(args, 1); exclusive { operate(app, settings, verb, UiBridgePolicy.target(args[0]), null, false, watch = capture.watch) } }
            "long" -> {
                // `--hold MS` は座標の長押しで指を置く長さ。要素の長押しは Android の長押し操作なので長さを持たない。
                val at = args.indexOf("--hold")
                val hold = if (at < 0) null else args.getOrNull(at + 1)?.toLongOrNull()
                    ?.takeIf { it in UiBridgePolicy.HOLD_MIN_MS..UiBridgePolicy.HOLD_MAX_MS }
                    ?: throw Refusal("bad_args", "--hold takes ${UiBridgePolicy.HOLD_MIN_MS}..${UiBridgePolicy.HOLD_MAX_MS} ms")
                val rest = if (at < 0) args else args.filterIndexed { i, _ -> i != at && i != at + 1 }
                count(rest, 1)
                val target = UiBridgePolicy.target(rest[0])
                if ((hold != null || peek != null) && target !is Target.Point) throw Refusal("bad_args", "--hold and --peek need coordinates (@X,Y)")
                val duration = hold ?: UiBridgePolicy.HOLD_DEFAULT_MS
                checkPeek(peek, duration)
                exclusive { operate(app, settings, verb, target, null, false, duration, peeker(app, settings, peek, capture.box), capture.watch) }
            }
            "type" -> {
                val append = args.lastOrNull() == "--append"
                val rest = if (append) args.dropLast(1) else args
                count(rest, 2)
                exclusive { operate(app, settings, verb, UiBridgePolicy.target(rest[0]), rest[1], append, watch = capture.watch) }
            }
            "key" -> { count(args, 1); exclusive { key(app, settings, args[0], capture.watch) } }
            "open" -> { count(args, 1); exclusive { open(app, settings, args[0]) } }
            "wait" -> {
                require(args.size in 1..2) { "z2-ui wait SELECTOR [MS]" }
                val target = UiBridgePolicy.target(args[0]) as? Target.Find
                    ?: throw Refusal("bad_args", "wait takes text=, desc= or id=")
                val gen = enter(settings, false)
                val found = runBlocking {
                    AndroidUiLook.waitFor(target, UiBridgePolicy.waitMs(args.getOrNull(1)),
                        readable = { level(app, settings, it).rank >= Level.LOOK.rank }, alive = { alive(app, gen) })
                }
                if (found) success() else throw Refusal("not_found", "No element matched ${target.selector} in time")
            }
            "wait-change" -> {
                require(args.size <= 1) { "z2-ui wait-change [MS]" }
                val gen = enter(settings, false)
                val changed = runBlocking { AndroidUiLook.waitChange(UiBridgePolicy.waitMs(args.getOrNull(0))) { alive(app, gen) } }
                if (changed) success().put("changed", true) else throw Refusal("unchanged", "The screen did not change in time")
            }
            "notes" -> { count(args, 1); enter(settings, false); UiBridgeNotes.read(app, args[0]) }
            "note" -> {
                count(args, 2)
                enter(settings, false)
                UiBridgeNotes.write(app, args[0], args[1])
            }
            "mark" -> { count(args, 0); enter(settings, false); UiBridgeRecorder.mark(); success() }
            "save" -> { count(args, 1); enter(settings, false); UiBridgeRecorder.save(app, args[0]) }
            "noti" -> when (args.firstOrNull()) {
                "list" -> { count(args, 1); enter(settings, false); UiBridgeNotifications.list(app) { level(app, settings, it) } }
                "press" -> {
                    require(args.size in 3..4) { "z2-ui noti press KEY LABEL [REPLY]" }
                    exclusive { UiBridgeNotifications.press(app, args[1], args[2], args.getOrNull(3)) { pkg, what ->
                        val gen = enter(settings, true)
                        device(app)
                        // 返信を付けて押すのは送ること。ボタンの名前が送信・削除などのときも毎回聞く (1.2.67)。
                        gateOperate(app, settings, pkg, what, gen) { args.getOrNull(3) != null || UiBridgePolicy.irreversible(args[2]) }
                        alive(app, gen)
                    } }
                }
                else -> throw Refusal("bad_args", "z2-ui noti list | press KEY LABEL [REPLY]")
            }
            else -> throw Refusal("bad_args", "See z2-ui --help")
        }
    }

    /** `--stable [MS]` を読む。後ろに数字があればそれを最大待ちにする。読んだ位置を返す。 */
    private fun stableArg(args: List<String>, i: Int): Pair<Long, Int> {
        val next = args.getOrNull(i + 1)?.toLongOrNull() ?: return UiBridgePolicy.SETTLE_DEFAULT_MS to i
        return (next.takeIf { it in 1..UiBridgePolicy.SETTLE_MAX_MS }
            ?: throw Refusal("bad_args", "--stable takes 1..${UiBridgePolicy.SETTLE_MAX_MS} ms")) to i + 1
    }

    private fun point(arg: String): Pair<Int, Int> {
        val xy = arg.removePrefix("@").split(',').map { it.toIntOrNull() }
        if (xy.size != 2 || xy.any { it == null || it < 0 }) throw Refusal("bad_args", "Points look like 540,1200")
        return xy[0]!! to xy[1]!!
    }

    /** 色を読む指定。[cols] は格子の列数 (点の並びなら null)。 */
    private class ColorSpec(val at: AndroidUiLook.Points, val cols: Int?, val hex: Boolean)

    /**
     * 引数から色の指定 (`--grid X0,Y0 DX,DY COLSxROWS` / `--radius R` / `--hex`、[positional] なら点 `X,Y` も) を
     * 取り出し、残りを返す。指定が無ければ null。`colors` と、`shot --grid` / 操作の `--shot --grid` で共通。
     */
    private fun takeColors(given: List<String>, positional: Boolean): Pair<ColorSpec?, List<String>> {
        // `--grid "X0,Y0 DX,DY 6x5"` のように 1 語にまとめた格子も受ける。ほかの引数 (tap の文字など) は分けない。
        val args = given.flatMapIndexed { n, arg -> if (given.getOrNull(n - 1) == "--grid") UiBridgePolicy.spread(listOf(arg)) else listOf(arg) }
        var radius: Int? = null
        var hex = false
        var cols: Int? = null
        val points = mutableListOf<Pair<Int, Int>>()
        val rest = mutableListOf<String>()
        var i = 0
        while (i < args.size) {
            val arg = args[i]
            when {
                arg == "--radius" -> radius = args.getOrNull(++i)?.toIntOrNull()?.takeIf { it in 0..20 }
                    ?: throw Refusal("bad_args", "--radius must be 0..20")
                arg == "--hex" -> hex = true
                arg == "--grid" -> {
                    if (cols != null || points.isNotEmpty()) throw Refusal("bad_args", "Use either points or one --grid")
                    val origin = point(args.getOrNull(i + 1) ?: throw Refusal("bad_args", "--grid X0,Y0 DX,DY COLSxROWS"))
                    val step = args.getOrNull(i + 2)?.split(',')?.map { it.toIntOrNull() }
                        ?.takeIf { it.size == 2 && it.all { v -> v != null } }?.map { it!! }
                        ?: throw Refusal("bad_args", "--grid X0,Y0 DX,DY COLSxROWS (DX, DY may be negative)")
                    val size = args.getOrNull(i + 3)?.split('x')?.map { it.toIntOrNull() }
                        ?.takeIf { it.size == 2 && it.all { v -> v != null && v >= 1 } }?.map { it!! }
                        ?: throw Refusal("bad_args", "Grid size looks like 6x5")
                    if (size[0] * size[1] > MAX_COLOR_POINTS) throw Refusal("bad_args", "At most $MAX_COLOR_POINTS cells")
                    cols = size[0]
                    for (r in 0 until size[1]) for (c in 0 until size[0]) {
                        val x = origin.first + c * step[0]
                        val y = origin.second + r * step[1]
                        if (x < 0 || y < 0) throw Refusal("outside", "Grid cell ${c + 1},${r + 1} is off the screen")
                        points += x to y
                    }
                    i += 3
                }
                positional && !arg.startsWith("--") && ',' in arg -> {
                    if (cols != null) throw Refusal("bad_args", "Use either points or one --grid")
                    points += point(arg)
                }
                else -> rest += arg
            }
            i++
        }
        if (points.isEmpty()) {
            if (radius != null || hex) throw Refusal("bad_args", "--radius and --hex go with points or --grid")
            return null to rest
        }
        if (points.size > MAX_COLOR_POINTS) throw Refusal("bad_args", "At most $MAX_COLOR_POINTS points")
        return ColorSpec(AndroidUiLook.Points(points, radius ?: 4), cols, hex) to rest
    }

    /** 読んだ色を返事に入れる。格子は 1 行を 1 つの文字列にする (AI が読む量を減らす)。左上が 1 列 1 行目。 */
    private fun JSONObject.putColors(spec: ColorSpec, rgb: IntArray) = apply {
        val names = rgb.map(UiBridgePolicy::colorName)
        val cols = spec.cols
        if (cols != null) {
            put("grid", JSONArray(names.chunked(cols).map { it.joinToString(" ") }))
            if (spec.hex) put("hex", JSONArray(rgb.toList().chunked(cols).map { row -> row.joinToString(" ") { UiBridgePolicy.hex(it) } }))
        } else {
            val points = spec.at.points
            put("colors", JSONArray(points.indices.map { n ->
                JSONObject().put("x", points[n].first).put("y", points[n].second).put("name", names[n])
                    .put("hex", UiBridgePolicy.hex(rgb[n]))
            }))
        }
    }

    /**
     * `colors X,Y … | --grid X0,Y0 DX,DY COLSxROWS [--radius R] [--stable [MS]] [--hex] [--until COND [--within MS]]`。
     * 画面の点の色を名前 (と `--hex` で #rrggbb) の文字で返す。画像を読ませるより AI がずっと速く判断できる。
     * 盤面・色で状態を示す画面 (ランプ・スイッチ・読み込み中の印など) を、撮らずに見分けるためのもの。
     *
     * `--until` (brighter N / darker N / changed / 色の名前) は、色が条件を満たすまでアプリの中で待つ。
     * AI が撮って読んで判断する往復 (1 回 5〜10 秒) を、撮影の間隔 (約 1/3 秒) ごとの確かめに置き換える。
     * 満たさないまま `--within` (既定 10 秒、最大 30 秒) が過ぎたら `not_met` (最後に読んだ色も付ける)。
     */
    private fun colors(app: Context, settings: UiBridgeSettings, args: List<String>): JSONObject {
        if (android.os.Build.VERSION.SDK_INT < 30) throw Refusal("unsupported", "Screen capture requires Android 11")
        val usage = "z2-ui colors X,Y ... | --grid X0,Y0 DX,DY COLSxROWS [--radius R] [--stable [MS]] [--settle-check strict|loose] " +
            "[--hex] [--until brighter N|darker N|changed|COLOR [--within MS]]"
        val (spec, rest) = takeColors(UiBridgePolicy.spread(args), positional = true)
        if (spec == null) throw Refusal("bad_args", usage)
        var stable = 0L
        var until: UiBridgePolicy.Until? = null
        var within = UiBridgePolicy.UNTIL_DEFAULT_MS
        var strict = settings.strictSettle
        var i = 0
        while (i < rest.size) {
            when (rest[i]) {
                "--stable" -> stableArg(rest, i).let { (ms, at) -> stable = ms; i = at }
                "--until" -> {
                    val (condition, used) = UiBridgePolicy.Until.parse(rest.drop(i + 1))
                        ?: throw Refusal("bad_args", "--until takes brighter N, darker N (0..255), changed or a colour name")
                    until = condition
                    i += used
                }
                "--settle-check" -> strict = settleCheck(rest.getOrNull(++i))
                "--within" -> within = rest.getOrNull(++i)?.toLongOrNull()?.takeIf { it in 1..UiBridgePolicy.UNTIL_MAX_MS }
                    ?: throw Refusal("bad_args", "--within takes 1..${UiBridgePolicy.UNTIL_MAX_MS} ms")
                else -> throw Refusal("bad_args", usage)
            }
            i++
        }
        val gen = generation.get()
        val sample = runBlocking {
            AndroidUiLook.sample(spec.at, { gateLook(app, settings, it) }, stable, until, within, { alive(app, gen) }, strict)
        }
        lastPackage?.let { touch(app, it) }
        val result = if (sample.met == false) failure("not_met", "The colours did not meet --until within $within ms")
            else success()
        return result.putColors(spec, sample.rgb).apply {
            sample.stable?.let { put("stable", it) }
            if (sample.met != null) put("waited_ms", sample.waitedMs)
        }
    }

    /**
     * `seq STEP -- STEP -- …`: 決まっている手順をまとめて 1 回で送る。1 手ずつ AI が考える往復を省く。
     * 各手は単独で呼んだときと同じ判定・記録を通る (承認・一時停止・指示も 1 手ごとに効く)。
     * 失敗した手で止め、それまでの結果と何手目かを返す。
     *
     * ⚠ `shot`・`--shot` は最後の 1 手だけ。同じファイルへ上書きするので、途中の画像は返す前に消えてしまう。
     * `--peek` は別のファイルなので、どの手でも 1 回までなら使える。`sleep MS` は seq の中だけの「待つ」。
     */
    private fun seq(app: Context, settings: UiBridgeSettings, args: List<String>): JSONObject {
        val steps = mutableListOf(mutableListOf<String>())
        args.forEach { if (it == "--") steps += mutableListOf<String>() else steps.last() += it }
        // 頭の `--repeat N` / `--until SELECTOR` (1.2.65) は全体の繰り返しの指定。最初の手の前に書く。
        var repeat: Int? = null
        var until: Target.Find? = null
        val head = steps.first()
        while (head.firstOrNull() in setOf("--repeat", "--until")) {
            val flag = head.removeAt(0)
            val value = head.removeFirstOrNull() ?: throw Refusal("bad_args", "$flag needs a value")
            if (flag == "--repeat") repeat = value.toIntOrNull()?.takeIf { it in 1..MAX_SEQ_ROUNDS }
                ?: throw Refusal("bad_args", "--repeat takes 1..$MAX_SEQ_ROUNDS")
            else until = UiBridgePolicy.target(value) as? Target.Find
                ?: throw Refusal("bad_args", "--until takes text=, desc= or id=")
        }
        if (steps.any { it.isEmpty() }) throw Refusal("bad_args", "z2-ui seq [--repeat N] [--until SELECTOR] VERB ARGS -- VERB ARGS ... (no empty steps)")
        if (steps.size > MAX_SEQ_STEPS) throw Refusal("bad_args", "seq takes at most $MAX_SEQ_STEPS steps")
        steps.forEachIndexed { n, step ->
            val verb = step[0]
            if (verb !in SEQ_VERBS) throw Refusal("bad_args", "Step ${n + 1}: $verb cannot be used in seq")
            val picture = verb == "shot" || step.any { it == "--shot" || it == "--settle" }
            if (picture && n != steps.lastIndex) throw Refusal("bad_args", "Step ${n + 1}: shot and --shot only in the last step")
            if (verb == "done" && n != steps.lastIndex) throw Refusal("bad_args", "Step ${n + 1}: done only as the last step")
            if (verb in CONDITIONS) {
                if (step.size != 2 || UiBridgePolicy.target(step[1]) !is Target.Find)
                    throw Refusal("bad_args", "Step ${n + 1}: $verb takes one text=, desc= or id=")
                if (n == steps.lastIndex || steps[n + 1][0] in CONDITIONS)
                    throw Refusal("bad_args", "Step ${n + 1}: $verb must be followed by the step it guards")
            }
        }
        // `--peek` は別のファイル (peek.jpg) なので最後の撮影と上書きし合わない。ただし 2 回あると先の 1 枚が消える。
        if (steps.count { step -> "--peek" in step } > 1) throw Refusal("bad_args", "seq takes --peek at most once")
        val gen = enter(settings, false)
        // 条件と繰り返しは z2-action の定義に写せない。save に混ざったら断らせる (黙って条件の無い手順にしない)。
        if (repeat != null || until != null) UiBridgeRecorder.record("seq --repeat", emptyList())
        val started = SystemClock.elapsedRealtime()
        val rounds = repeat ?: if (until != null) MAX_SEQ_ROUNDS else 1
        var results = JSONArray()
        for (round in 1..rounds) {
            if (until != null && present(app, settings, until, gen))
                return success().put("until_met", true).put("rounds", round - 1).put("steps", results)
            results = JSONArray()
            var skip = false
            steps.forEachIndexed { n, step ->
                // 承認待ちなどで長引くと、呼んだ側 (z2api) が先に諦める。次の手を始める前に打ち切る。
                if (SystemClock.elapsedRealtime() - started > SEQ_LIMIT_MS) return stepFailure(results, n,
                    failure("timeout", "seq took over ${SEQ_LIMIT_MS / 1000} s; the remaining steps were not run")).put("rounds", round)
                if (skip) { skip = false; results.put(success().put("verb", step[0]).put("skipped", true)); return@forEachIndexed }
                val result = when (step[0]) {
                    "sleep" -> sleep(app, gen, step)
                    "if", "unless" -> try {
                        val target = UiBridgePolicy.target(step[1]) as Target.Find
                        val seen = present(app, settings, target, gen)
                        UiBridgeRecorder.record(step[0], step.drop(1))
                        skip = seen != (step[0] == "if")
                        success().put("present", seen)
                    } catch (e: Refusal) { failure(e.code, e.message.orEmpty()) }
                    else -> execute(app, step[0], step.drop(1))
                }
                results.put(result.put("verb", step[0]))
                if (!result.optBoolean("ok")) return stepFailure(results, n, result).put("rounds", round)
            }
        }
        if (until != null) {
            if (present(app, settings, until, gen)) return success().put("until_met", true).put("rounds", rounds).put("steps", results)
            return failure("not_met", "${until.selector} did not appear after $rounds rounds").put("rounds", rounds).put("steps", results)
        }
        return success().apply { if (repeat != null) put("rounds", rounds) }.put("steps", results)
    }

    /** `z2-ui run` で AI が動かしているマクロの実行 id。停止・■・OFF でマクロも止める。 */
    @Volatile private var aiRun: String? = null
    private const val RUN_WAIT_MS = 80_000L

    /**
     * `z2-ui run [NAME [VALUE...] [--no-wait] | --status ID]` (1.2.69・利用者の要望): AI が画面操作のマクロを動かす道。
     * AI が考える時間なしにスマホの速さで動く。z2-action を直に動かすと許可・承認・確認を通らないので、
     * AI にはこの道だけを使わせる (ガイド)。動かす前に [UiBridgeMacro.plan] で中身を調べ、
     * - 触るアプリがどれも「確認なし」(auto) でなければ断る (マクロの 1 手ごとには聞けないため)
     * - 取り消せない名前のボタンを押す手順があれば ([UiBridgeSettings.confirmIrreversible])、名前で確かめられない
     *   押し方があれば ([UiBridgeSettings.macroUnverifiable] が聞く設定なら)、動かす前に 1 回だけ聞く
     * 待つのは最大 80 秒。終わらなければ実行中として返し、`--status ID` で後から結果を読む。
     */
    private fun runMacro(app: Context, settings: UiBridgeSettings, args: List<String>): JSONObject {
        val store = ActionRuntime.store(app)
        if (args.isEmpty()) { enter(settings, false); return success().put("macros", JSONArray(store.runnableNames())) }
        if (args[0] == "--status") {
            count(args, 2)
            enter(settings, false)
            val status = try { ActionRuntime.status(args[1]) } catch (e: Exception) { throw Refusal("not_found", e.message ?: "No such run") }
            return macroResult(status)
        }
        val noWait = "--no-wait" in args
        val rest = args.filter { it != "--no-wait" }
        val name = rest[0]
        val gen = enter(settings, true)
        device(app)
        if (ActionRuntime.running) throw Refusal("busy", "An action macro is already running")
        val program = try { store.snapshot(name, rest.drop(1)) } catch (e: Exception) {
            throw Refusal("not_found", "Cannot load macro $name: ${e.message}")
        }
        val plan = UiBridgeMacro.plan(program)
        val front = runBlocking { AndroidUiLook.window() }?.pkg
        val apps = plan.packages + listOfNotNull(front.takeIf { plan.current })
        for (pkg in apps) when (level(app, settings, pkg)) {
            Level.OFF -> refuseOff(app, pkg)
            Level.LOOK, Level.ASK -> throw Refusal("not_auto", "Macro $name operates $pkg, which is not set to auto; macros run without per-step approval")
            Level.AUTO -> Unit
        }
        val reasons = mutableListOf<String>()
        if (settings.confirmIrreversible && plan.irreversible.isNotEmpty())
            reasons += app.getString(R.string.ui_bridge_macro_irreversible, plan.irreversible.take(3).joinToString(", "))
        if (plan.unverifiable.isNotEmpty()) when (settings.macroUnverifiable) {
            MacroUnverifiable.REFUSE -> throw Refusal("unverifiable",
                "Macro $name presses by coordinates or other ways that cannot be checked (${plan.unverifiable.take(3).joinToString(", ")}); " +
                    "the user set such macros not to run")
            MacroUnverifiable.ASK -> reasons += app.getString(R.string.ui_bridge_macro_unverifiable, plan.unverifiable.take(3).joinToString(", "))
            MacroUnverifiable.RUN -> Unit
        }
        if (reasons.isNotEmpty()) approve(app, app.getString(R.string.ui_bridge_macro_title, name), reasons.joinToString("\n"), null, gen)
        alive(app, gen)
        val id = try { ActionRuntime.start(app, name, args = rest.drop(1)) } catch (e: Exception) {
            throw Refusal("busy", e.message ?: "Cannot start macro")
        }
        aiRun = id
        front?.let { lastPackage = it }
        if (noWait) return success().put("id", id).put("state", "running")
        val deadline = SystemClock.elapsedRealtime() + RUN_WAIT_MS
        while (true) {
            val status = runCatching { ActionRuntime.status(id) }.getOrNull()
            val state = status?.optString("state")
            if (status != null && state !in setOf("queued", "running", "paused")) return macroResult(status)
            if (SystemClock.elapsedRealtime() > deadline) return success().put("id", id).put("state", state ?: "running")
                .put("message", "Still running; check with z2-ui run --status $id")
            try { alive(app, gen) } catch (e: Refusal) { runCatching { ActionRuntime.stop(id) }; throw e }
            Thread.sleep(200)
        }
    }

    /** マクロの結果。最後まで動いたら ok、失敗・時間切れ・止めたなら `macro_failed` (どこで止まったかを付ける)。 */
    private fun macroResult(status: JSONObject): JSONObject = when (status.optString("state")) {
        "completed" -> success().put("run", status)
        "queued", "running", "paused" -> success().put("run", status)
        else -> failure("macro_failed", "Macro ended as ${status.optString("state")}: ${status.optString("error")}").put("run", status)
    }

    /** 今の画面に [target] があるか (待たない)。読める段階のアプリだけを見る。 */
    private fun present(app: Context, settings: UiBridgeSettings, target: Target.Find, gen: Int): Boolean = runBlocking {
        AndroidUiLook.waitFor(target, 0L, readable = { level(app, settings, it).rank >= Level.LOOK.rank }, alive = { alive(app, gen) })
    }

    private fun stepFailure(results: JSONArray, n: Int, result: JSONObject) = failure(result.optString("error", "error"),
        "Step ${n + 1}: " + result.optString("message")).put("failed_step", n + 1).put("steps", results)

    /** seq の `sleep MS`。待つ間も一時停止・指示・停止で止まる。 */
    private fun sleep(app: Context, gen: Int, step: List<String>): JSONObject = try {
        val ms = step.getOrNull(1)?.toLongOrNull()?.takeIf { step.size == 2 && it in 1..10_000 }
            ?: throw Refusal("bad_args", "sleep takes 1..10000 ms")
        val until = SystemClock.elapsedRealtime() + ms
        while (true) {
            alive(app, gen)
            val left = until - SystemClock.elapsedRealtime()
            if (left <= 0) break
            Thread.sleep(minOf(left, 100L))
        }
        success()
    } catch (e: Refusal) { failure(e.code, e.message.orEmpty()) }

    private const val MAX_COLOR_POINTS = 400
    private const val MAX_SEQ_STEPS = 32
    /** `seq --repeat` の上限。`--until` だけのときもこの回数で止める (全体は [SEQ_LIMIT_MS] まで)。 */
    private const val MAX_SEQ_ROUNDS = 100
    /** 次の 1 手を、画面に要素があるとき (if) / ないとき (unless) だけ行う seq の条件 (1.2.65)。 */
    private val CONDITIONS = setOf("if", "unless")
    private const val SEQ_LIMIT_MS = 60_000L
    /** seq に入れられる命令 (と seq だけの sleep)。許可の変更・覚え書き・停止などは入れない。 */
    private val SEQ_VERBS = setOf("front", "look", "shot", "colors", "tap", "long", "type", "enter", "key", "open", "scroll",
        "swipe", "drag", "wait", "wait-change", "noti", "sleep", "done", "if", "unless")

    private class LookFlags(val all: Boolean, val tree: Boolean, val within: Int?)

    /** `look [--all] [--tree] [--in N]` (順不同)。 */
    private fun lookFlags(args: List<String>): LookFlags {
        var all = false
        var tree = false
        var within: Int? = null
        var i = 0
        while (i < args.size) {
            when (args[i]) {
                "--all" -> all = true
                "--tree" -> tree = true
                "--in" -> within = args.getOrNull(++i)?.removePrefix("#")?.toIntOrNull()?.takeIf { it >= 1 }
                    ?: throw Refusal("bad_args", "--in takes an element number from the last look")
                else -> throw Refusal("bad_args", "z2-ui look [--all] [--tree] [--in N]")
            }
            i++
        }
        return LookFlags(all, tree, within)
    }

    /**
     * 座標の操作 (swipe / drag) は画面の変化を見張らない。座標で操作する画面 (ゲームなど) は要素を
     * 持たない 1 枚の絵で変化を検出できず、見張ると毎回 1 秒まるまる待つことになる。結果は shot で見る。
     */
    private fun swipe(app: Context, settings: UiBridgeSettings, points: List<Int>, ms: Long, peek: AndroidUiLook.Peek?): JSONObject {
        val gen = enter(settings, true)
        device(app)
        val window = runBlocking { AndroidUiLook.window() } ?: throw Refusal("no_window", "No foreground app window")
        gateOperate(app, settings, window.pkg,
            app.getString(R.string.ui_bridge_op_swipe, label(app, window.pkg), points[0], points[1], points[2], points[3]), gen)
        alive(app, gen)
        device(app)
        runBlocking {
            AndroidUiLook.swipe(points[0], points[1], points[2], points[3], ms, { pkg ->
                if (pkg != window.pkg) throw Refusal("changed", "The foreground app changed; look again")
            }, peek)
        }
        touch(app, window.pkg)
        return success().putPeek(peek)
    }

    private fun drag(app: Context, settings: UiBridgeSettings, points: List<Pair<Int, Int>>, ms: Long, peek: AndroidUiLook.Peek?,
        hold: Long): JSONObject {
        val gen = enter(settings, true)
        device(app)
        val window = runBlocking { AndroidUiLook.window() } ?: throw Refusal("no_window", "No foreground app window")
        gateOperate(app, settings, window.pkg, app.getString(R.string.ui_bridge_op_drag, label(app, window.pkg), points.size), gen)
        alive(app, gen)
        device(app)
        runBlocking {
            AndroidUiLook.drag(points, ms, { pkg ->
                if (pkg != window.pkg) throw Refusal("changed", "The foreground app changed; look again")
            }, peek, hold)
        }
        touch(app, window.pkg)
        return success().put("ms", ms + hold).apply { if (hold > 0) put("hold_ms", hold) }.putPeek(peek)
    }

    /**
     * 操作を送る間 (承認待ちを含む) は z2-action を始めさせない。承認のバナーは前面に出るので、
     * 待っている間に AI が z2-action の座標操作で「許可」を押せてしまうため。
     */
    private fun <T> exclusive(block: () -> T): T {
        if (ActionRuntime.running) throw Refusal("busy", "An action macro is running; wait for z2-action to finish")
        if (!busyFlag.compareAndSet(false, true)) throw Refusal("busy", "Another z2-ui operation is running")
        try { return block() } finally { busyFlag.set(false) }
    }

    private fun count(args: List<String>, n: Int) { if (args.size != n) throw Refusal("bad_args", "Wrong arguments; see z2-ui --help") }

    private fun require(ok: Boolean, usage: () -> String) { if (!ok) throw Refusal("bad_args", usage()) }

    // --- 状態 ---

    /** 呼び出しの入口。溜まっている指示はここで 1 回だけ渡す。 */
    private fun enter(settings: UiBridgeSettings, operation: Boolean): Int {
        message?.let { message = null; throw Refusal("interrupted", it) }
        if (ended) { ended = false; throw Refusal("ended", "The user ended this task from the stop bar; stop and report what you did") }
        if (settings.stopped) throw Refusal("stopped", "Stopped from the notification; the user must turn AI operation on again")
        if (!settings.enabled) throw Refusal("disabled", "AI operation is off (commands → automation → AI)")
        if (!AndroidActions.connected()) throw Refusal("no_accessibility", "Enable z2term Android actions: z2-key permission")
        if (operation && paused) throw Refusal("paused", "Paused from the notification; wait until the user resumes")
        return generation.get()
    }

    /** 実行中の 1 手を続けてよいか。止める合図が来ていたら理由ごと投げる。 */
    private fun alive(app: Context, gen: Int) {
        if (generation.get() == gen) return
        val settings = UiBridgeSettings(app)
        message?.let { message = null; throw Refusal("interrupted", it) }
        if (ended) { ended = false; throw Refusal("ended", "The user ended this task from the stop bar; stop and report what you did") }
        if (settings.stopped) throw Refusal("stopped", "Stopped from the notification")
        if (paused) throw Refusal("paused", "Paused from the notification")
    }

    private fun device(app: Context) {
        val interactive = app.getSystemService(PowerManager::class.java).isInteractive
        val locked = app.getSystemService(KeyguardManager::class.java).isKeyguardLocked
        if (!interactive || locked) throw Refusal("locked", "The screen is off or locked")
    }

    fun pause(app: Context) {
        paused = true
        generation.incrementAndGet()
        showRunning(app)
    }

    /** 再開は通知・設定画面・帯からだけ。AI が自分で一時停止を解けないよう、CLI には無い。 */
    fun resume(app: Context) {
        paused = false
        // 通知欄から再開したときは閉じておく (AI の次の操作が通知欄に阻まれないように)。
        AndroidActions.dismissShade()
        showRunning(app)
    }

    fun say(app: Context, text: String) {
        message = text
        generation.incrementAndGet()
        EventEmitter.emit(app, "ui_interrupt", name = "z2-ui", action = text)
        showRunning(app)
    }

    fun stop(app: Context) {
        aiRun?.let { id -> aiRun = null; runCatching { ActionRuntime.stop(id) } }
        UiBridgeRecorder.mark()
        val settings = UiBridgeSettings(app)
        settings.enabled = false
        settings.stopped = true
        paused = false
        message = null
        grants.clear()
        generation.incrementAndGet()
        pending?.let { it.answer = "deny"; it.latch.countDown() }
        AndroidUiLook.forget()
        deleteShots(app)
        main.post { NotificationManagerCompat.from(app).cancel(NOTIFY_RUNNING); endSession() }
    }

    /**
     * 帯の ■ (1.0.110)。実行中の 1 手と承認待ちを止め、AI の次の呼び出しに 1 回だけ `ended` を返して作業を
     * 終えさせる。帯と常駐通知も消す。[stop] と違って**許可は外さない**ので、次の作業はそのまま始められる。
     * 許可まで外す非常停止は、通知の「停止」と設定の OFF に残す。
     */
    fun end(app: Context) {
        aiRun?.let { id -> aiRun = null; runCatching { ActionRuntime.stop(id) } }
        UiBridgeRecorder.mark()
        ended = true
        paused = false
        message = null
        grants.clear()
        generation.incrementAndGet()
        pending?.let { it.answer = "deny"; it.latch.countDown() }
        AndroidUiLook.forget()
        deleteShots(app)
        main.post { NotificationManagerCompat.from(app).cancel(NOTIFY_RUNNING); endSession() }
    }

    /**
     * `z2-ui done [--stay]` (1.2.61): AI が作業の終わりを明示する。帯と常駐通知をすぐ消し、撮った画面を消し、
     * 既定では z2term を前面に戻す。帯が 120 秒残ったままだと、人は終わったのか分からず ■ を押し、その印が
     * 次の作業の最初の呼び出しを止めていた。
     *
     * 他のアプリには触れないので、`ended` / 一時停止 / 停止 / OFF でも通す (z2term へ戻れないままにしない)。
     * ■ の印と溜まった指示はここで受け取り、`ended` / `message` として返事に載せる (AI が取りこぼさないように)。
     * まとめて許可 ([grants]) は人が決めた期限なので残す。
     */
    private fun done(app: Context, settings: UiBridgeSettings, stay: Boolean): JSONObject {
        val wasEnded = ended
        ended = false
        val note = message
        message = null
        AndroidUiLook.forget()
        deleteShots(app)
        main.post {
            main.removeCallbacks(idle)
            NotificationManagerCompat.from(app).cancel(NOTIFY_RUNNING)
            endSession()
            Toast.makeText(app, R.string.ui_bridge_done, Toast.LENGTH_SHORT).show()
        }
        val back = !stay && run {
            val intent = app.packageManager.getLaunchIntentForPackage(app.packageName) ?: return@run false
            runBlocking { withContext(Dispatchers.Main) { AppLaunch.launch(app, intent, "full") } }
            true
        }
        return success().put("returned", back).apply {
            if (wasEnded) put("ended", true)
            note?.let { put("message", it) }
            if (paused) put("paused", true)
            if (settings.stopped) put("stopped", true)
        }
    }

    /** 設定画面から OFF にしたときも、実行中の 1 手と承認待ちを止める。 */
    fun disabled(app: Context) {
        aiRun?.let { id -> aiRun = null; runCatching { ActionRuntime.stop(id) } }
        paused = false
        message = null
        grants.clear()
        generation.incrementAndGet()
        pending?.let { it.answer = "deny"; it.latch.countDown() }
        deleteShots(app)
        main.post { NotificationManagerCompat.from(app).cancel(NOTIFY_RUNNING); endSession() }
    }

    /**
     * 撮った画面 (`shot.*` / `peek.*`) を消す。ほかのアプリの中身なので、使い終わったものを残し続けない。
     * 停止・OFF のときと、しばらく呼ばれなかったとき ([idle]) に消す。MCP は画像を返したらすぐ消す。
     */
    internal fun deleteShots(app: Context) {
        val dir = File(app.filesDir, "shared_home/.z2term/ui")
        listOf("shot.png", "shot.jpg", "peek.jpg").forEach { name ->
            File(dir, name).delete()
            File(dir, ".$name.tmp").delete()
        }
    }

    // --- 判定 ---

    /** 常に断る画面。機種ごとに名前の違う設定画面・インストーラーは Intent の解決先から足す。 */
    fun protectedPackages(context: Context): Set<String> = protectedCache ?: run {
        val pm = context.packageManager
        fun resolve(intent: Intent) = runCatching {
            pm.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName
        }.getOrNull()
        val resolved = listOf(
            Intent(Settings.ACTION_SETTINGS), Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS),
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}")),
            Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse("content://z2term/app.apk"), "application/vnd.android.package-archive"),
        ).mapNotNull(::resolve)
        (UiBridgePolicy.PROTECTED + context.packageName + resolved).also { protectedCache = it }
    }

    private fun level(app: Context, settings: UiBridgeSettings, pkg: String) =
        UiBridgePolicy.level(pkg, protectedPackages(app), settings.levels())

    private fun gateLook(app: Context, settings: UiBridgeSettings, pkg: String) {
        when (level(app, settings, pkg)) {
            Level.OFF -> refuseOff(app, pkg)
            else -> Unit
        }
    }

    private fun refuseOff(app: Context, pkg: String): Nothing =
        if (pkg in protectedPackages(app)) throw Refusal("protected", "$pkg is never available to AI operation")
        else throw Refusal("not_allowed", "$pkg is set to off")

    /**
     * 操作してよいか。`ask` なら通知で人に聞く (まとめて許可の間は聞かない)。
     * [irreversible] (送信・購入・削除などの名前のボタン) は、「確認なし」でもまとめて許可の間でも毎回聞き、
     * 「このあと N 分は許可」は出さない (1.2.67)。
     */
    private fun gateOperate(app: Context, settings: UiBridgeSettings, pkg: String, what: String, gen: Int,
        irreversible: () -> Boolean = { false }) {
        val level = level(app, settings, pkg)
        if (level.rank >= Level.ASK.rank) showActivity(app, what)
        when (level) {
            Level.OFF -> refuseOff(app, pkg)
            Level.LOOK -> throw Refusal("read_only", "$pkg is read-only for AI operation")
            Level.ASK, Level.AUTO -> Unit
        }
        // 判定は段階を確かめてから (させないアプリの画面を確認のために読まない)。
        if (settings.confirmIrreversible && irreversible()) {
            approve(app, app.getString(R.string.ui_bridge_irreversible_title), what, null, gen)
            return
        }
        if (level == Level.ASK && (grants[pkg] ?: 0L) <= SystemClock.elapsedRealtime()) {
            grants.remove(pkg)
            approve(app, app.getString(R.string.ui_bridge_ask_title), what, pkg, gen)
        }
    }

    // --- 見る・操作する ---

    private fun status(app: Context, settings: UiBridgeSettings): JSONObject {
        val now = SystemClock.elapsedRealtime()
        val levels = settings.levels()
        return success().put("enabled", settings.enabled).put("stopped", settings.stopped).put("paused", paused)
            .put("accessibility", AndroidActions.connected())
            .put("default", (levels[UiBridgePolicy.DEFAULT_PATTERN] ?: UiBridgePolicy.DEFAULT_LEVEL).key)
            .put("apps", JSONObject(levels.filterKeys { it != UiBridgePolicy.DEFAULT_PATTERN }.mapValues { it.value.key }))
            .put("grant_minutes", settings.grantMinutes)
            .put("grants", JSONObject(grants.filterValues { it > now }.mapValues { (it.value - now) / 1000 }))
            .put("protected", JSONArray(protectedPackages(app).sorted()))
            .put("serial", settings.serialAccess.key)
            .put("confirm_irreversible", settings.confirmIrreversible)
    }

    private fun front(app: Context, settings: UiBridgeSettings): JSONObject {
        val window = runBlocking { AndroidUiLook.window() }
        val screen = ActionRuntime.screen(app)
        val locked = app.getSystemService(KeyguardManager::class.java).isKeyguardLocked ||
            !app.getSystemService(PowerManager::class.java).isInteractive
        return success().put("package", window?.pkg ?: JSONObject.NULL).put("app", window?.pkg?.let { label(app, it) } ?: JSONObject.NULL)
            .put("level", window?.pkg?.let { level(app, settings, it).key } ?: JSONObject.NULL)
            .put("size", JSONArray(listOf(screen.width, screen.height))).put("rotation", screen.rotation).put("locked", locked)
    }

    private fun operate(app: Context, settings: UiBridgeSettings, op: String, target: Target, text: String?, append: Boolean,
        holdMs: Long = UiBridgePolicy.HOLD_DEFAULT_MS, peek: AndroidUiLook.Peek? = null, watch: Boolean = false): JSONObject {
        if (op == "type" && (text == null || text.length > 4096)) throw Refusal("bad_args", "Text must be at most 4096 characters")
        val gen = enter(settings, true)
        device(app)
        val window = runBlocking { AndroidUiLook.window() } ?: throw Refusal("no_window", "No foreground app window")
        // 押す・長押し・確定キーは、相手が送信・購入・削除などなら毎回聞く (1.2.67)。座標は下の要素の名前で、
        // 「OK」「はい」のような確認のボタンは同じ画面の文で見る (1.2.68)。
        gateOperate(app, settings, window.pkg, describe(app, op, window.pkg, target, text), gen) {
            op in setOf("tap", "long", "enter") && runBlocking { irreversibleTarget(target) }
        }
        alive(app, gen)
        device(app)
        // 画面の変化を見張るのは `--watch` のときだけ (1.2.65)。1.2.64 までは要素の操作で毎回見張り、変わらないと
        // 1 秒まるまる待っていた (AI の 1 手が遅くなる)。結果は --shot / wait / wait-change / 次の look で見る。
        // 座標で押すときは頼まれても見張らない (swipe と同じ理由)。
        @Suppress("NAME_SHADOWING") val watch = watch && target !is Target.Point
        var acted: AndroidUiLook.Element? = null
        val changed = runBlocking {
            val before = if (watch) AndroidUiLook.fingerprint() else null
            acted = AndroidUiLook.act(op, target, text, append, { pkg ->
                if (pkg != window.pkg) throw Refusal("changed", "The foreground app changed; look again")
            }, holdMs, peek)
            if (watch) changedAfter(before) else null
        }
        touch(app, window.pkg)
        // 相手にした要素を返す (1.2.66)。番号を読み違えて別の要素を押したとき、AI が次の手の前に気づけるように。
        val targetJson = acted?.let { e ->
            JSONObject().put("role", e.role).apply {
                e.text?.let { put("text", it) }; e.desc?.let { put("desc", it) }
                e.hint?.let { put("hint", it) }; e.id?.let { put("id", it) }
            }
        } ?: (target as? Target.Point)?.let { JSONObject().put("at", JSONArray(listOf(it.x, it.y))) }
        return success().apply { targetJson?.let { put("target", it) }; changed?.let { put("changed", it) } }.putPeek(peek)
    }

    /**
     * 押す相手が取り消せないかもしれないか (1.2.67・1.2.68)。
     * - `#N` は直前の look の要素、`text=` などは選択子の文字、座標はその位置のいちばん小さい要素の名前で見る。
     * - 「OK」「はい」「確認」のように、それだけでは中身の分からない確認のボタンは、同じ画面 (ダイアログなら
     *   その窓) の文に送信・購入・削除などの語があれば当てる。全画面のページでは画面のどこかにその語があれば聞く
     *   (聞き過ぎる側)。
     * 読むのは look の結果を書き換えない [AndroidUiLook.peekElements] (番号を振り直さない)。
     */
    private suspend fun irreversibleTarget(target: Target): Boolean {
        var screen: List<AndroidUiLook.Element>? = null
        suspend fun elements() = screen ?: AndroidUiLook.peekElements().also { screen = it }
        val (labels, id) = when (target) {
            is Target.Ref -> AndroidUiLook.lastElement(target.n)?.let { listOf(it.text, it.desc, it.hint) to it.id } ?: (emptyList<String?>() to null)
            is Target.Find -> target.selector.toString().let { listOf(it, it.substringAfter('=')) } to null
            is Target.Point -> AndroidUiLook.elementAt(elements(), target.x, target.y)
                ?.let { listOf(it.text, it.desc, it.hint) to it.id } ?: (emptyList<String?>() to null)
        }
        if (UiBridgePolicy.irreversible(*labels.toTypedArray(), id = id)) return true
        if (!UiBridgePolicy.confirmLike(*labels.toTypedArray())) return false
        return elements().any { UiBridgePolicy.irreversible(it.text, it.desc, it.hint) }
    }

    /** 操作の後 1 秒以内に画面が変わったか。遷移の完了までは保証しない。 */
    private suspend fun changedAfter(before: String?): Boolean {
        repeat(7) {
            delay(150)
            val now = AndroidUiLook.fingerprint()
            if (now != null && now != before) return true
        }
        return false
    }

    private fun key(app: Context, settings: UiBridgeSettings, name: String, watch: Boolean = false): JSONObject {
        if (name !in setOf("back", "home", "recents")) throw Refusal("bad_args", "z2-ui key back|home|recents")
        val gen = enter(settings, true)
        device(app)
        if (name == "back") {
            // 「戻る」は前面のアプリの中で効く (入力の破棄・ダイアログを閉じる等)。操作として扱う。
            val pkg = runBlocking { AndroidUiLook.window() }?.pkg ?: throw Refusal("no_window", "No foreground app window")
            gateOperate(app, settings, pkg, app.getString(R.string.ui_bridge_op_back, label(app, pkg)), gen)
            alive(app, gen)
        }
        val before = if (watch) runBlocking { AndroidUiLook.fingerprint() } else null
        // 機種によっては「最近」の画面がシステム UI の窓で、通知欄と見分けられない。AI が開いたものでは止めない。
        if (name == "recents") shadeQuietUntil = SystemClock.uptimeMillis() + 2000
        runBlocking { withContext(Dispatchers.Main) { AndroidActions.command(app, listOf(name)) } }
        return success().apply { if (watch) put("changed", runBlocking { changedAfter(before) }) }
    }

    private fun open(app: Context, settings: UiBridgeSettings, value: String): JSONObject {
        val gen = enter(settings, true)
        device(app)
        val pm = app.packageManager
        val uri = ':' in value
        val intent: Intent
        val pkg: String
        if (uri) {
            intent = Intent(Intent.ACTION_VIEW, Uri.parse(value))
            pkg = pm.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName
                ?: throw Refusal("not_found", "No app opens $value")
            // 解決先が "android" なら選択画面が出る (どのアプリが開くか決まらない)。
            if (pkg == "android") throw Refusal("ambiguous", "Several apps can open this URI; open the app by package")
            intent.setPackage(pkg)
        } else {
            pkg = try { ActionDefinition.packageName(value) } catch (_: IllegalArgumentException) {
                throw Refusal("bad_args", "z2-ui open PACKAGE|URI")
            }
            intent = pm.getLaunchIntentForPackage(pkg) ?: throw Refusal("not_found", "$pkg has no launchable screen")
        }
        when {
            // z2term へ戻るのは許す (開くだけで、z2term の画面は読めも押せもしない)。
            pkg == app.packageName && !uri -> Unit
            level(app, settings, pkg) == Level.OFF -> refuseOff(app, pkg)
            // URI は相手のアプリに何かをさせうる (作成画面・検索など)。操作として扱う。
            uri -> gateOperate(app, settings, pkg, app.getString(R.string.ui_bridge_op_open, label(app, pkg), value), gen)
        }
        alive(app, gen)
        runBlocking { withContext(Dispatchers.Main) { AppLaunch.launch(app, intent, "full") } }
        AndroidUiLook.forget()
        touch(app, pkg)
        return success().put("package", pkg)
    }

    private fun describe(app: Context, op: String, pkg: String, target: Target, text: String?): String {
        val what = when (target) {
            is Target.Ref -> AndroidUiLook.lastElement(target.n)?.let { it.text ?: it.desc ?: it.hint ?: it.id ?: it.role } ?: "#${target.n}"
            is Target.Find -> target.selector.value
            is Target.Point -> app.getString(R.string.ui_bridge_point, target.x, target.y)
        }
        val name = label(app, pkg)
        return when (op) {
            "tap" -> app.getString(R.string.ui_bridge_op_tap, name, what)
            "long" -> app.getString(R.string.ui_bridge_op_long, name, what)
            "type" -> app.getString(R.string.ui_bridge_op_type, name, what, text.orEmpty().let { if (it.length > 80) it.take(80) + "…" else it })
            "scroll" -> app.getString(R.string.ui_bridge_op_scroll, name, what, text.orEmpty())
            else -> app.getString(R.string.ui_bridge_op_enter, name, what)
        }
    }

    fun label(context: Context, pkg: String): String = runCatching {
        val pm = context.packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
    }.getOrDefault(pkg)

    // --- 許可の変更 ---

    private fun allow(app: Context, settings: UiBridgeSettings, args: List<String>): JSONObject {
        if (args.isEmpty()) return status(app, settings)
        val gen = enter(settings, false)
        if (args.size == 2 && args[0] == "--grant") {
            val minutes = args[1].toIntOrNull()?.takeIf { it in 1..UiBridgePolicy.GRANT_MAX_MINUTES }
                ?: throw Refusal("bad_args", "Minutes must be 1..${UiBridgePolicy.GRANT_MAX_MINUTES}")
            if (minutes > settings.grantMinutes) approve(app, app.getString(R.string.ui_bridge_change_title),
                app.getString(R.string.ui_bridge_change_grant, minutes), null, gen)
            settings.grantMinutes = minutes
            return status(app, settings)
        }
        count(args, 2)
        val pattern = args[0]
        if (pattern != UiBridgePolicy.DEFAULT_PATTERN) {
            try { ActionDefinition.packageName(pattern) } catch (_: IllegalArgumentException) {
                throw Refusal("bad_args", "z2-ui allow PACKAGE|* off|look|ask|auto|default")
            }
            if (pattern in protectedPackages(app)) throw Refusal("protected", "$pattern is never available to AI operation")
        }
        val levels = settings.levels()
        val fallback = levels[UiBridgePolicy.DEFAULT_PATTERN] ?: UiBridgePolicy.DEFAULT_LEVEL
        val old = levels[pattern] ?: fallback
        val new = when {
            args[1] != "default" -> Level.parse(args[1])
            pattern == UiBridgePolicy.DEFAULT_PATTERN -> UiBridgePolicy.DEFAULT_LEVEL
            else -> fallback
        }
        if (UiBridgePolicy.widens(old, new)) approve(app, app.getString(R.string.ui_bridge_change_title),
            app.getString(R.string.ui_bridge_change_level, if (pattern == UiBridgePolicy.DEFAULT_PATTERN)
                app.getString(R.string.ui_bridge_default_apps) else label(app, pattern), levelName(app, new)), null, gen)
        settings.setLevel(pattern, if (args[1] == "default") null else new)
        return status(app, settings)
    }

    fun levelName(context: Context, level: Level): String = context.getString(when (level) {
        Level.OFF -> R.string.ui_bridge_level_off
        Level.LOOK -> R.string.ui_bridge_level_look
        Level.ASK -> R.string.ui_bridge_level_ask
        Level.AUTO -> R.string.ui_bridge_level_auto
    })

    // --- 通知 ---

    private fun channels(app: Context) {
        val manager = app.getSystemService(NotificationManager::class.java)
        if (manager.getNotificationChannel(LEGACY_CHANNEL) != null) manager.deleteNotificationChannel(LEGACY_CHANNEL)
        if (manager.getNotificationChannel(CHANNEL) == null) manager.createNotificationChannel(
            NotificationChannel(CHANNEL, app.getString(R.string.ui_bridge_channel), NotificationManager.IMPORTANCE_DEFAULT)
                .apply { setShowBadge(false); setSound(null, null); enableVibration(false) })
        // 承認は対象アプリの上にバナーで出したいので、高い重要度の別チャンネルにする。
        if (manager.getNotificationChannel(CHANNEL_ASK) == null) manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ASK, app.getString(R.string.ui_bridge_ask_channel), NotificationManager.IMPORTANCE_HIGH))
        if (manager.getNotificationChannel(CHANNEL_ASK_QUIET) == null) manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ASK_QUIET, app.getString(R.string.ui_bridge_ask_quiet_channel), NotificationManager.IMPORTANCE_LOW)
                .apply { setShowBadge(false); setSound(null, null); enableVibration(false) })
    }

    private fun broadcast(app: Context, action: String, code: Int, mutable: Boolean = false, extra: Intent.() -> Unit = {}) =
        PendingIntent.getBroadcast(app, code, Intent(app, UiBridgeReceiver::class.java).setAction(action)
            .putExtra(UiBridgeReceiver.EXTRA_TOKEN, controlToken).apply(extra),
            PendingIntent.FLAG_UPDATE_CURRENT or if (mutable) PendingIntent.FLAG_MUTABLE else PendingIntent.FLAG_IMMUTABLE)

    @Volatile private var appContext: Context? = null
    // 一時停止中は通知を消さない (再開のボタンがここにしか無い)。撮った画面は一時停止中でも消す。
    private val idle: Runnable = Runnable {
        // 問いの答えを待っている間は帯を閉じない (時間切れの無い問い、1.2.70)。
        if (asking != null) { main.postDelayed(idleAgain, IDLE_MS); return@Runnable }
        appContext?.let { app ->
            worker.execute { deleteShots(app) }
            // ■ の印は今の作業にだけ効かせる。呼ばれないまま作業の区切り (120 秒) が来たら捨て、
            // 終わった作業への ■ が次の作業の最初の呼び出しを `ended` で止めないようにする (1.2.61)。
            ended = false
            if (!paused) { NotificationManagerCompat.from(app).cancel(NOTIFY_RUNNING); endSession() }
        }
    }

    private val idleAgain = Runnable { idle.run() }

    // --- 停止の帯と通知欄 (1.0.102、issue #2) ---

    private const val SHADE_POLL_MS = 150L
    /** 通知欄から許可したあと、通知欄が閉じて元の窓が戻るのを待つ長さ (1.2.70)。 */
    private const val SHADE_SETTLE_MS = 3000L
    /** 常駐通知を出している間 (= AI の操作が続いている間)。メインスレッドだけで触る。 */
    private var session = false
    /** 前回見たときに通知欄が開いていたか。開いた瞬間だけ一時停止する。 */
    private var shadeOpen = false
    /** この時刻まではシステム UI が前に出ても止めない (AI が開いた「最近」の画面)。 */
    @Volatile private var shadeQuietUntil = 0L

    /**
     * 通知欄を下ろしたら一時停止する。AI が続けて操作していると、通知の「停止」を押すまでに次の操作が
     * 来るため。開いた瞬間だけ見るので、通知欄から「再開」を押したときに止め直さない。承認を
     * 待っている間は止めない (承認するには通知欄を下ろすことがあるため)。
     */
    private val shadeWatch = object : Runnable {
        override fun run() {
            if (!session) return
            val open = AndroidActions.systemUiFocused()
            if (open && !shadeOpen && !paused && pending == null && asking == null && SystemClock.uptimeMillis() >= shadeQuietUntil)
                appContext?.let { pause(it) }
            shadeOpen = open
            main.postDelayed(this, SHADE_POLL_MS)
        }
    }

    /** 通知を出し直すたびに呼ぶ (メインスレッド)。帯を出して状態を揃え、通知欄の見張りを始める。 */
    private fun syncBar(app: Context) {
        if (!session) {
            session = true
            shadeOpen = AndroidActions.systemUiFocused()
            main.postDelayed(shadeWatch, SHADE_POLL_MS)
        }
        // 操作マクロの実行中はマクロの帯に任せる (同時には動かない)。
        if (!UiBridgeSettings(app).showBar || ActionRuntime.running) { ActionRunOverlay.dismiss(ActionRunOverlay.Owner.AI); return }
        if (ActionRunOverlay.owner != ActionRunOverlay.Owner.AI) {
            val shown = ActionRunOverlay.show(AndroidActions.overlayHost(), app.getString(R.string.ui_bridge_bar_name),
                stop = { end(app) }, toggle = { if (paused) resume(app) else pause(app) },
                force = true, owner = ActionRunOverlay.Owner.AI, stopLabel = app.getString(R.string.ui_bridge_end),
                tapText = { toggleFold(app) })
            if (!shown) return
        }
        ActionRunOverlay.setPaused(paused, false)
        refreshBar(app)
    }

    /**
     * 帯の 2 行目と下の欄を今の状態に合わせる (メインスレッド、AI の帯が出ているとき)。
     * 畳んでいる間 (1.2.71) は 1.2.69 までと同じ大きさ (2 行目はアプリ名だけ、欄は出さない)。問い・確認が来たら
     * [UiBridgeSettings.foldedQuestion] に従い、そのときだけ開く・「?」の印だけ出す・何も出さない。
     * 確認・問いは、帯を出し直したときにも出す (1.2.70)。
     */
    private fun refreshBar(app: Context) {
        val settings = UiBridgeSettings(app)
        val question = barQuestion
        val folded = settings.barFolded
        val mode = settings.foldedQuestion
        val collapsed = question != null && question === collapsedQuestion
        val open = !folded || (question != null && mode == FoldedQuestion.OPEN && !collapsed)
        ActionRunOverlay.setDetail(if (open) barLine(app) else lastPackage?.let { label(app, it) }.orEmpty())
        ActionRunOverlay.setMark(folded && question != null && (mode == FoldedQuestion.MARK || collapsed))
        if (question != null && open) ActionRunOverlay.showQuestion(question, question.text, question.choices, question.pick)
        else ActionRunOverlay.clearQuestion()
    }

    /** 帯の文字の部分を押したとき (1.2.71)。畳む・開くを切り替え、次の作業でも覚えておく。 */
    private fun toggleFold(app: Context) {
        val settings = UiBridgeSettings(app)
        val question = barQuestion
        // 問いで自動で開いている帯を押したら、その問いの間は畳む (印だけ出す)。畳んだ状態の設定はそのまま。
        if (settings.barFolded && question != null && settings.foldedQuestion == FoldedQuestion.OPEN && question !== collapsedQuestion) {
            collapsedQuestion = question
        } else {
            settings.barFolded = !settings.barFolded
            if (!settings.barFolded) collapsedQuestion = null
            else if (question != null) collapsedQuestion = question
        }
        if (ActionRunOverlay.owner == ActionRunOverlay.Owner.AI) refreshBar(app)
    }

    /** 問い・確認が来たとき帯が開いて選択肢を見せるか (畳んでいない、または「そのときだけ開く」。1.2.73)。 */
    private fun barOpensFor(settings: UiBridgeSettings) = !settings.barFolded || settings.foldedQuestion == FoldedQuestion.OPEN

    /** 帯を畳んでいて、問い・確認が帯に出ないか (通知だけが頼りになる、1.2.71)。 */
    private fun questionHidden(settings: UiBridgeSettings) = settings.barFolded && settings.foldedQuestion == FoldedQuestion.HIDE

    /** 常駐通知を消したとき (メインスレッド)。 */
    private fun endSession() {
        session = false
        aiNote = null
        activity = null
        main.removeCallbacks(shadeWatch)
        ActionRunOverlay.dismiss(ActionRunOverlay.Owner.AI)
    }

    /** 設定で帯の ON/OFF を変えたとき。AI の操作中ならすぐ反映する。 */
    fun barChanged(context: Context) {
        val app = context.applicationContext
        main.post { if (session) syncBar(app) }
    }

    /** 呼ばれたアプリを覚え、常駐通知を出し直す。しばらく呼ばれなければ消す。 */
    private fun touch(app: Context, pkg: String) {
        lastPackage = pkg
        showRunning(app)
    }

    private fun showRunning(app: Context) = main.post {
        runCatching {
            channels(app)
            val pkg = lastPackage
            val left = pkg?.let { grants[it] }?.let { (it - SystemClock.elapsedRealtime() + 59_999) / 60_000 }?.takeIf { it > 0 }
            val text = listOfNotNull(pkg?.let { label(app, it) },
                left?.let { app.getString(R.string.ui_bridge_grant_left, it.toInt()) }).joinToString(" · ")
            val reply = RemoteInput.Builder(UiBridgeReceiver.EXTRA_TEXT).setLabel(app.getString(R.string.ui_bridge_say_hint)).build()
            val notification = NotificationCompat.Builder(app, CHANNEL)
                .setZ2SmallIcon(app)
                .setContentTitle(app.getString(if (paused) R.string.ui_bridge_paused_title else R.string.ui_bridge_running_title))
                .setContentText(text)
                .setOngoing(true).setOnlyAlertOnce(true).setShowWhen(false)
                .addAction(0, app.getString(if (paused) R.string.ui_bridge_resume else R.string.ui_bridge_pause),
                    broadcast(app, if (paused) UiBridgeReceiver.RESUME else UiBridgeReceiver.PAUSE, 7822))
                .addAction(NotificationCompat.Action.Builder(0, app.getString(R.string.ui_bridge_say),
                    broadcast(app, UiBridgeReceiver.SAY, 7823, mutable = true)).addRemoteInput(reply).build())
                .addAction(0, app.getString(R.string.ui_bridge_stop), broadcast(app, UiBridgeReceiver.STOP, 7824))
                .build()
            NotificationManagerCompat.from(app).notify(NOTIFY_RUNNING, notification)
        }.onFailure { Log.w(TAG, "running notification failed", it) }
        // 通知が出せなくても帯は出す (止める手段がほかに無くなるため)。
        appContext = app
        runCatching { syncBar(app) }.onFailure { Log.w(TAG, "stop bar failed", it) }
        main.removeCallbacks(idle)
        main.postDelayed(idle, IDLE_MS)
    }

    /**
     * 通知で人に聞き、答えが来るまで待つ。許可なら戻り、拒否・時間切れ・中断なら投げる。
     * [pkg] があるときだけ「このあと N 分は許可」を付ける (許可の変更には付けない)。
     */
    private fun approve(app: Context, title: String, text: String, pkg: String?, gen: Int) {
        val minutes = UiBridgeSettings(app).grantMinutes
        val request = Pending(UUID.randomUUID().toString(), minutes)
        pending = request
        fun answer(value: String, code: Int) = broadcast(app, UiBridgeReceiver.ANSWER, code) {
            putExtra(UiBridgeReceiver.EXTRA_NONCE, request.nonce).putExtra(UiBridgeReceiver.EXTRA_ANSWER, value)
            data = Uri.parse("z2term-ui:${request.nonce}/$value")
        }
        try {
            channels(app)
            // 帯にも同じ選択肢を出す (1.2.70)。どちらで答えてもよい。通知が出せなくても帯があれば聞ける。
            val answers = listOfNotNull("allow", "deny", "grant".takeIf { pkg != null })
            barQuestion = BarQuestion("$title\n$text", answers.map {
                when (it) {
                    "allow" -> app.getString(R.string.ui_bridge_allow)
                    "deny" -> app.getString(R.string.ui_bridge_deny)
                    else -> app.getString(R.string.ui_bridge_allow_for, minutes)
                }
            }) { index ->
                if (pending === request && request.answer == null) {
                    request.source = "bar"; request.answer = answers[index]; request.latch.countDown()
                }
            }
            showRunning(app)
            // 帯が開いて選択肢を見せるときは、通知は音もバナーも無しにする (1.2.73・利用者の要望)。
            // 帯を出していない・畳んだまま (印だけ / 何も出さない) のときは、今までどおり目立つ通知で聞く。
            val quiet = barShown() && barOpensFor(UiBridgeSettings(app))
            val builder = NotificationCompat.Builder(app, if (quiet) CHANNEL_ASK_QUIET else CHANNEL_ASK)
                .setZ2SmallIcon(app)
                .setContentTitle(title).setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setPriority(if (quiet) NotificationCompat.PRIORITY_LOW else NotificationCompat.PRIORITY_HIGH).setAutoCancel(false)
                .setSilent(quiet)
                // 通知を払ったとき (1.2.73): 帯に同じ問いが出ていれば待ち続け、出ていなければ断る ([onBroadcast])。
                // 1.2.72 までは払う = 拒否で、通知欄を下ろしただけで確認が「拒否」になることがあった (利用者の報告)。
                .setDeleteIntent(answer("dismissed", 7825))
                .addAction(0, app.getString(R.string.ui_bridge_allow), answer("allow", 7826))
                .addAction(0, app.getString(R.string.ui_bridge_deny), answer("deny", 7827))
            if (pkg != null) builder.addAction(0, app.getString(R.string.ui_bridge_allow_for, minutes), answer("grant", 7828))
            val notified = try {
                NotificationManagerCompat.from(app).notify(NOTIFY_ASK, builder.build()); true
            } catch (e: SecurityException) { false }
            if (!notified && (questionHidden(UiBridgeSettings(app)) || !barShown())) throw Refusal("denied", "Cannot ask for approval (notifications are blocked)")
            val deadline = SystemClock.elapsedRealtime() + ANSWER_MS
            while (!request.latch.await(250, TimeUnit.MILLISECONDS)) {
                alive(app, gen)
                if (SystemClock.elapsedRealtime() > deadline) throw Refusal("denied", "No answer within 60 seconds")
            }
            alive(app, gen)
            if (request.answer == "allow" || request.answer == "grant") settleShade()
            when (request.answer) {
                "allow" -> Unit
                "grant" -> if (pkg != null) {
                    grants[pkg] = SystemClock.elapsedRealtime() + request.minutes * 60_000L
                    lastPackage = pkg
                    showRunning(app)
                }
                "dismissed" -> throw Refusal("denied", "The approval notification was dismissed")
                else -> throw Refusal("denied", if (request.source == "bar") "Denied on the stop bar" else "Denied from the notification")
            }
        } finally {
            pending = null
            NotificationManagerCompat.from(app).cancel(NOTIFY_ASK)
            clearBarQuestion(app)
        }
    }

    /**
     * 通知欄から答えたあと (1.2.70)。通知のボタンは通知欄を閉じないので、開いたまま操作に進むと前面の窓が
     * 見つからず `no_window` になっていた (許可したのに押されない)。通知欄を閉じ、元のアプリの窓が戻るのを
     * [SHADE_SETTLE_MS] まで待つ。閉じられない古い Android では、人が閉じるのをその間だけ待つ。
     */
    private fun settleShade() {
        fun shadeUp() = runBlocking { withContext(Dispatchers.Main) { AndroidActions.systemUiFocused() } }
        if (!shadeUp()) return
        runBlocking { withContext(Dispatchers.Main) { AndroidActions.dismissShade() } }
        val deadline = SystemClock.elapsedRealtime() + SHADE_SETTLE_MS
        while (SystemClock.elapsedRealtime() < deadline) {
            Thread.sleep(100)
            if (!shadeUp() && runBlocking { AndroidUiLook.window() } != null) return
        }
    }

    /** AI の帯がいま出ているか (メインスレッドで確かめる)。 */
    private fun barShown(): Boolean = runBlocking { withContext(Dispatchers.Main) { ActionRunOverlay.owner == ActionRunOverlay.Owner.AI } }

    private fun clearBarQuestion(app: Context) {
        barQuestion = null
        collapsedQuestion = null
        main.post { if (ActionRunOverlay.owner == ActionRunOverlay.Owner.AI) refreshBar(app) }
    }

    /**
     * `z2-ui ask QUESTION CHOICE...` (1.2.70): 帯に問いと選択肢を出し、人が選ぶまで待つ。AI の操作中は人が
     * チャットを見ていないので、続けるのに人の判断が要るときはここで聞く。時間切れは無い (利用者の決定)。
     * 返事は `answer` (選んだ文字) と `index` (0 から)。通知の「指示を送る」で書いた文は `said` で返す。
     * ■ は `ended`、停止は `stopped`。一時停止の間も待ち続ける (操作ではないため)。
     */
    private fun ask(app: Context, settings: UiBridgeSettings, args: List<String>): JSONObject {
        val (question, choices) = UiBridgePolicy.askArgs(args)
        var gen = enter(settings, false)
        if (!settings.showBar) throw Refusal("no_bar", "The stop bar is off in z2term's AI settings; ask the user in your own chat")
        if (ActionRuntime.running) throw Refusal("busy", "A macro is running; wait until it ends")
        val request = Pending(UUID.randomUUID().toString(), 0)
        asking = request
        try {
            barQuestion = BarQuestion(question, choices) { index ->
                if (asking === request && request.answer == null) { request.answer = index.toString(); request.latch.countDown() }
            }
            showRunning(app)
            if (!barShown()) throw Refusal("no_bar", "Cannot show the stop bar; ask the user in your own chat")
            while (!request.latch.await(250, TimeUnit.MILLISECONDS)) {
                if (generation.get() == gen) continue
                message?.let { message = null; return success().put("said", it) }
                if (ended) { ended = false; throw Refusal("ended", "The user ended this task from the stop bar; stop and report what you did") }
                if (settings.stopped || !settings.enabled) throw Refusal("stopped", "Stopped from the notification")
                // 一時停止だけなら待ち続ける。帯が消えていたら (通知を消したなど) 出し直す。
                gen = generation.get()
                showRunning(app)
            }
            val index = request.answer?.toIntOrNull() ?: throw Refusal("stopped", "The question was cancelled")
            return success().put("answer", choices[index]).put("index", index)
        } finally {
            asking = null
            clearBarQuestion(app)
        }
    }

    /** 操作を始めるとき、帯の 2 行目にその操作を出す (1.2.70)。 */
    private fun showActivity(app: Context, what: String) {
        activity = what
        // 操作マクロの帯 (z2-ui run の実行中) には書かない。
        main.post { if (session && ActionRunOverlay.owner == ActionRunOverlay.Owner.AI) refreshBar(app) }
    }

    /** 帯の 2 行目。AI の言葉 › 最後の操作 (どちらも無ければアプリ名)。長ければ帯が流して見せる。 */
    private fun barLine(app: Context): String =
        listOfNotNull(aiNote, activity ?: lastPackage?.let { label(app, it) }.takeIf { aiNote == null }).joinToString(" › ")

    /** [UiBridgeReceiver] から。印が違う放送 (AI が打ったもの・前のプロセスの通知) は捨てる。 */
    internal fun onBroadcast(app: Context, intent: Intent) {
        if (intent.getStringExtra(UiBridgeReceiver.EXTRA_TOKEN) != controlToken) {
            Log.w(TAG, "ignored z2-ui broadcast without the current token")
            return
        }
        when (intent.action) {
            UiBridgeReceiver.PAUSE -> pause(app)
            UiBridgeReceiver.RESUME -> resume(app)
            UiBridgeReceiver.STOP -> stop(app)
            UiBridgeReceiver.SAY -> RemoteInput.getResultsFromIntent(intent)?.getCharSequence(UiBridgeReceiver.EXTRA_TEXT)
                ?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let { say(app, it.take(2000)) }
            UiBridgeReceiver.ANSWER -> {
                val request = pending ?: return
                if (intent.getStringExtra(UiBridgeReceiver.EXTRA_NONCE) != request.nonce) return
                val answer = intent.getStringExtra(UiBridgeReceiver.EXTRA_ANSWER)
                // 通知を払っただけで、帯に同じ問いが出ているなら、帯で答えてもらう (1.2.73)。
                if (answer == "dismissed" && ActionRunOverlay.owner == ActionRunOverlay.Owner.AI &&
                    !questionHidden(UiBridgeSettings(app))) return
                if (request.answer != null) return
                request.source = "notification"
                request.answer = answer
                request.latch.countDown()
            }
        }
    }

    // --- 記録 ---

    private val iso = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US)

    /**
     * `~/.z2term/ui/log.jsonl`。入れた文字は記録せず文字数だけ、look の中身も残さない。
     * [ms] はこの呼び出しにかかった時間 (撮影・待ちを含む)。時刻は終わったときなので、
     * 前の行との間隔から [ms] を引いた残りが、呼び出しの外 (AI が考えていた時間など) になる。
     */
    private fun log(app: Context, verb: String, args: List<String>, result: JSONObject, ms: Long) = runCatching {
        val line = JSONObject().put("time", synchronized(iso) { iso.format(Date()) }).put("verb", verb)
            .put("package", lastPackage ?: JSONObject.NULL)
        when (verb) {
            "type" -> { line.put("target", args.firstOrNull()); line.put("chars", args.getOrNull(1)?.length ?: 0) }
            "say" -> line.put("chars", args.firstOrNull()?.length ?: 0)
            "look", "front", "pause", "stop", "status" -> Unit
            else -> line.put("args", JSONArray(args))
        }
        line.put("ok", result.optBoolean("ok")).put("ms", ms)
        result.optString("error").takeIf { it.isNotEmpty() }?.let { line.put("error", it) }
        val dir = File(app.filesDir, "shared_home/.z2term/ui").apply { mkdirs() }
        val file = File(dir, "log.jsonl")
        synchronized(this) {
            if (file.length() > 1_000_000) file.renameTo(File(dir, "log.1.jsonl"))
            file.appendText(line.toString() + "\n")
        }
    }.onFailure { Log.w(TAG, "log failed", it) }
}

/** 通知のボタン・返信欄の受け口。自アプリの PendingIntent からだけ届く (印は [UiBridge] が確かめる)。 */
class UiBridgeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        UiBridge.onBroadcast(context.applicationContext, intent)
    }

    companion object {
        const val PAUSE = "com.zerotoship.z2term.UI_PAUSE"
        const val RESUME = "com.zerotoship.z2term.UI_RESUME"
        const val SAY = "com.zerotoship.z2term.UI_SAY"
        const val STOP = "com.zerotoship.z2term.UI_STOP"
        const val ANSWER = "com.zerotoship.z2term.UI_ANSWER"
        const val EXTRA_TOKEN = "token"
        const val EXTRA_NONCE = "nonce"
        const val EXTRA_ANSWER = "answer"
        const val EXTRA_TEXT = "text"
    }
}
