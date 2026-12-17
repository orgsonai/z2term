package com.zerotoship.z2term.automation

import android.app.PendingIntent
import android.content.Context
import android.os.SystemClock
import android.util.Base64
import com.zerotoship.z2term.BuildConfig
import com.zerotoship.z2term.R
import com.zerotoship.z2term.edge.AndroidUiLook
import com.zerotoship.z2term.service.NotificationLogService
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/*
 * z2-ui の第 3 段 (docs/ja/AI-BRIDGE.md §6・§7・§8)。可否の判定は UiBridge が済ませてから呼ぶ。
 *  - UiBridgeRecorder: 成功した操作を控え、`save` で z2-action の定義にする
 *  - UiBridgeNotes: アプリごとの覚え書き (~/.z2term/ui/notes/<パッケージ名>.md)
 *  - UiBridgeNotifications: 通知の一覧とボタン
 *  - UiBridgeMcp: MCP (AI とツールをつなぐ取り決め) の受け口
 */

/** `mark` から `save` までの操作の控え。メモリだけに持つ (再起動・停止で消える)。 */
internal object UiBridgeRecorder {
    private const val MAX_STEPS = 200
    private val steps = mutableListOf<Pair<UiBridgeReplay.Step, Long>>()

    @Synchronized fun record(verb: String, args: List<String>) {
        val step = runCatching {
            UiBridgeReplay.step(verb, args, { n -> AndroidUiLook.lastElement(n)?.let(::named) }) { selector ->
                AndroidUiLook.lastInput(selector)?.let(::named)
            }
        }.getOrNull() ?: return
        if (step.line == null && step.unsupported == null) return
        steps += step to SystemClock.elapsedRealtime()
        if (steps.size > MAX_STEPS) steps.removeAt(0)
    }

    private fun named(element: AndroidUiLook.Element) = UiBridgeReplay.Named(element.id, element.text, element.desc,
        element.box.centerX(), element.box.centerY(), input = element.role == "input" || element.role == "password",
        password = element.role == "password")

    @Synchronized fun mark() = steps.clear()

    @Synchronized fun save(app: Context, name: String): JSONObject {
        if (steps.isEmpty()) throw Refusal("nothing_recorded", "No operations since the last mark")
        steps.indexOfFirst { it.first.unsupported != null }.takeIf { it >= 0 }?.let {
            throw Refusal("unsupported_step", "Operation ${it + 1} (${steps[it].first.unsupported}) cannot be replayed by z2-action; " +
                "run z2-ui mark and record again without it")
        }
        val store = ActionRuntime.store(app)
        // 利用者が作ったマクロを AI が上書きしないよう、同じ名前があれば断る。
        if (name in store.names()) throw Refusal("exists", "An action macro named $name already exists; choose another name")
        val text = UiBridgeReplay.definition(steps)
        try { store.save(name, text, ActionRuntime.screen(app)) } catch (e: IllegalArgumentException) {
            throw Refusal("bad_args", e.message ?: "Invalid macro")
        }
        val count = steps.size
        steps.clear()
        return UiBridge.success().put("name", name).put("path", "/root/.z2term/actions/$name.actions")
            .put("operations", count).put("definition", text)
    }
}

/**
 * アプリごとの覚え書き。中身は AI が書く平文で、人も読んで直せる。
 * 1 行目に書いた時点のアプリの版を残し、`look` で「いまの版のものか」を返す。
 */
internal object UiBridgeNotes {
    private const val MAX_BYTES = 65_536
    private val HEADER = Regex("^<!-- z2-ui app-version: (.*) -->$")

    private fun file(app: Context, pkg: String): File {
        try { ActionDefinition.packageName(pkg) } catch (_: IllegalArgumentException) { throw Refusal("bad_args", "Invalid package name") }
        return File(app.filesDir, "shared_home/.z2term/ui/notes/$pkg.md")
    }

    fun appVersion(app: Context, pkg: String): String? = runCatching {
        val info = app.packageManager.getPackageInfo(pkg, 0)
        "${info.versionName} (${info.longVersionCode})"
    }.getOrNull()

    private fun split(raw: String): Pair<String?, String> {
        val first = raw.substringBefore('\n')
        val noted = HEADER.matchEntire(first)?.groupValues?.get(1)
        return noted to if (noted != null) raw.substringAfter('\n', "") else raw
    }

    fun summary(app: Context, pkg: String): JSONObject {
        val f = runCatching { file(app, pkg) }.getOrNull()
        if (f == null || !f.isFile) return JSONObject().put("exists", false)
        val noted = runCatching { split(f.readText()).first }.getOrNull()
        return JSONObject().put("exists", true).put("current", noted != null && noted == appVersion(app, pkg))
    }

    fun read(app: Context, pkg: String): JSONObject {
        val f = file(app, pkg)
        val out = UiBridge.success().put("package", pkg).put("path", "/root/.z2term/ui/notes/$pkg.md")
            .put("app_version", appVersion(app, pkg) ?: JSONObject.NULL)
        if (!f.isFile) return out.put("exists", false)
        val (noted, text) = split(f.readText())
        return out.put("exists", true).put("noted_version", noted ?: JSONObject.NULL).put("text", text)
    }

    fun write(app: Context, pkg: String, text: String): JSONObject {
        if (text.toByteArray(Charsets.UTF_8).size > MAX_BYTES) throw Refusal("bad_args", "Notes must be at most 64 KiB")
        val f = file(app, pkg)
        val version = appVersion(app, pkg) ?: throw Refusal("not_found", "$pkg is not installed")
        f.parentFile?.mkdirs()
        val tmp = File(f.parentFile, ".${f.name}.tmp")
        tmp.writeText("<!-- z2-ui app-version: $version -->\n$text")
        if (!tmp.renameTo(f)) throw Refusal("error", "Could not write the notes")
        return UiBridge.success().put("package", pkg).put("path", "/root/.z2term/ui/notes/$pkg.md").put("app_version", version)
    }
}

/** 通知の一覧とボタン。読むのは段階が look 以上のアプリだけ、押すのは操作として扱う。 */
internal object UiBridgeNotifications {
    private fun active() = NotificationLogService.uiNotifications()
        ?: throw Refusal("no_notification_access", "Turn on notification access for z2term")

    fun list(app: Context, level: (String) -> UiBridgePolicy.Level): JSONObject {
        val items = active().filter { level(it.pkg).rank >= UiBridgePolicy.Level.LOOK.rank }
        return UiBridge.success().put("notifications", JSONArray(items.map { n ->
            JSONObject().put("key", n.key).put("package", n.pkg).put("app", UiBridge.label(app, n.pkg))
                .put("title", n.title).put("text", n.text)
                .put("actions", JSONArray(n.actions.indices.map { JSONObject().put("label", n.actions[it]).put("reply", n.replies[it]) }))
        }))
    }

    /** [gate] は通知を出したアプリと「何をするか」で判定する (承認待ちを含む)。 */
    fun press(app: Context, key: String, label: String, reply: String?, gate: (String, String) -> Unit): JSONObject {
        if (reply != null && reply.length > 2000) throw Refusal("bad_args", "Reply must be at most 2000 characters")
        val n = active().firstOrNull { it.key == key } ?: throw Refusal("not_found", "No notification with that key; list again")
        val matches = n.actions.indices.filter { n.actions[it] == label }
        val index = when (matches.size) {
            1 -> matches[0]
            0 -> throw Refusal("not_found", "The notification has no button named $label")
            else -> throw Refusal("ambiguous", "Several buttons are named $label")
        }
        if (n.replies[index] && reply == null) throw Refusal("bad_args", "This button needs reply text")
        if (!n.replies[index] && reply != null) throw Refusal("bad_args", "This button has no reply field")
        val name = UiBridge.label(app, n.pkg)
        gate(n.pkg, if (reply != null) app.getString(R.string.ui_bridge_op_noti_reply, name, label,
            if (reply.length > 80) reply.take(80) + "…" else reply) else app.getString(R.string.ui_bridge_op_noti, name, label))
        try {
            NotificationLogService.pressUiAction(key, index, label, reply)
        } catch (e: IllegalStateException) {
            throw Refusal("stale", e.message ?: "The notification changed; list it again")
        } catch (e: PendingIntent.CanceledException) {
            throw Refusal("rejected", "The app no longer accepts this button")
        }
        return UiBridge.success()
    }
}

/**
 * MCP の受け口 (`z2-ui mcp`)。JSON-RPC 2.0 を 1 行ずつ受け、1 行で返す (通知には何も返さない)。
 * 外部ライブラリは使わない (やり取りは JSON を 1 行ずつ受け渡すだけ)。道具の中身は [UiBridge.execute] で、
 * CLI と同じ判定・記録を通る。
 */
internal object UiBridgeMcp {
    private val VERSIONS = listOf("2025-06-18", "2025-03-26", "2024-11-05")
    /**
     * 接続したときに AI へ渡す説明 (1.0.176)。会話のたびに AI の文脈に載るので、短くしておく。
     * ⚠ 1.0.175 までは z2-ui のガイド全文 ([UiBridgeGuide]、約 33KB) をここで渡していた。アプリを操作しない
     * 会話でも毎回その量を使うため、全文は `guide` 道具で、使い方は `docs` 道具で、要るときだけ読ませる。
     */
    private const val INSTRUCTIONS =
        "z2term is an Android terminal app: a Linux userland with a root shell, plus z2-* commands that reach Android " +
        "(z2-notify notifications, z2-clip clipboard, z2-session tabs/groups/broadcast, z2-when automation rules, " +
        "z2-edge edge panel, z2-tile quick settings, z2-ui other apps' screens, and more). This server runs inside that app; " +
        "if you reached it over ssh, the z2-* commands run on the phone the same way.\n" +
        "- Every z2-* command has --help, and z2help lists them all.\n" +
        "- Before guessing how z2term behaves, call docs with English keywords. It returns only the matching sections of " +
        "the user handbook and guides, so you do not need to read whole files. Internals (how it is built) are not there; " +
        "they are in docs/en/DESIGN-SPEC.md of https://github.com/orgsonai/z2term.\n" +
        "- Tools that operate other Android apps (look, tap, shot ...) appear only while the user has turned on AI operation " +
        "in z2term (reconnect after they do). Read guide before operating.\n" +
        "- serial_list / serial_read / serial_send use the serial tabs the user opened (a microcontroller or a router console " +
        "over a USB cable or a network relay). They appear only while the user allows AI serial access (reading only, or reading and sending)."

    fun handle(app: Context, line: String): String {
        val request = try { JSONObject(line) } catch (_: Exception) { return error(JSONObject.NULL, -32700, "Parse error") }
        // id の無いもの (notifications/initialized など) は通知。返事を書かない。
        if (!request.has("id")) return ""
        val id = request.get("id")
        val params = request.optJSONObject("params") ?: JSONObject()
        return when (val method = request.optString("method")) {
            "initialize" -> result(id, JSONObject().also { UiBridgeSettings(app).mcpLastConnect = System.currentTimeMillis() }
                .put("protocolVersion", params.optString("protocolVersion").takeIf { it in VERSIONS } ?: VERSIONS[0])
                .put("capabilities", JSONObject().put("tools", JSONObject().put("listChanged", false)))
                .put("serverInfo", JSONObject().put("name", "z2term").put("version", BuildConfig.VERSION_NAME))
                .put("instructions", INSTRUCTIONS))
            "ping" -> result(id, JSONObject())
            "tools/list" -> result(id, JSONObject().put("tools", UiBridgeSettings(app).let { tools(it.enabled, it.serialAccess) }))
            "tools/call" -> result(id, call(app, params.optString("name"), params.optJSONObject("arguments") ?: JSONObject()))
            else -> error(id, -32601, "Method not found: $method")
        }
    }

    private fun result(id: Any, value: JSONObject) = JSONObject().put("jsonrpc", "2.0").put("id", id).put("result", value).toString()
    private fun error(id: Any, code: Int, message: String) = JSONObject().put("jsonrpc", "2.0").put("id", id)
        .put("error", JSONObject().put("code", code).put("message", message)).toString()

    private fun call(app: Context, name: String, a: JSONObject): JSONObject {
        // ガイドは判定も記録も要らない (CLI では z2-ui --help がこれを出す)。
        if (name == "guide") return JSONObject().put("isError", false)
            .put("content", JSONArray().put(JSONObject().put("type", "text").put("text", UiBridgeGuide.TEXT)))
        // 使い方の文書も判定・記録の外 (読むだけで、端末にも他のアプリにも触れない)。
        if (name == "docs") {
            val section = a.optString("section").takeIf { it.isNotBlank() }
            val text = if (section != null) AiDocs.read(app, section, a.optInt("part", 1))
                else AiDocs.search(app, a.optString("query"))
            return JSONObject().put("isError", false)
                .put("content", JSONArray().put(JSONObject().put("type", "text").put("text", text)))
        }
        fun text(key: String) = a.optString(key).takeIf { a.has(key) && it.isNotEmpty() }
            ?: throw Refusal("bad_args", "$name needs $key")
        fun optional(key: String) = if (a.has(key) && !a.isNull(key)) a.get(key).toString() else null
        // シリアルは z2-ui の操作 (画面のアプリ) とは別の許可で、CLI の動詞も持たない (1.0.208)。
        if (name.startsWith("serial_")) {
            val result = try {
                when (name) {
                    "serial_list" -> SerialBridge.list(app)
                    "serial_read" -> SerialBridge.read(app, optional("tab"), optional("bytes")?.toIntOrNull())
                    "serial_send" -> SerialBridge.send(app, optional("tab"), a.optString("text"),
                        enter = a.optBoolean("enter", true), raw = a.optBoolean("raw"), until = optional("until"),
                        waitMs = optional("wait_ms")?.toLongOrNull(), quietMs = optional("quiet_ms")?.toLongOrNull())
                    else -> throw Refusal("bad_args", "Unknown tool: $name")
                }
            } catch (e: Refusal) { UiBridge.failure(e.code, e.message.orEmpty()) }
            return JSONObject().put("isError", !result.optBoolean("ok"))
                .put("content", JSONArray().put(JSONObject().put("type", "text").put("text", result.toString())))
        }
        // 撮る範囲を絞る・変わっていなければ画像を返さない (shot と、操作の shot / peek_ms に共通)。
        // 色の格子 ({origin, step, cols, rows}) と、その読み方。colors と、shot / 操作の shot で共通。
        val grid = buildList {
            a.optJSONObject("grid")?.let { g ->
                val origin = g.optJSONArray("origin")
                val step = g.optJSONArray("step")
                if (origin == null || step == null) throw Refusal("bad_args", "grid needs origin [x, y] and step [dx, dy]")
                add("--grid"); add("${origin.optInt(0, -1)},${origin.optInt(1, -1)}")
                add("${step.optInt(0)},${step.optInt(1)}"); add("${g.optInt("cols")}x${g.optInt("rows")}")
                optional("radius")?.let { add("--radius"); add(it) }
                if (a.optBoolean("hex")) add("--hex")
            }
        }
        // マスで指す格子 ({origin, step, cols, rows})。tap / long の target、drag / colors の points に "c3r2" を使える。
        val cells = buildList {
            a.optJSONObject("cells")?.let { g ->
                val origin = g.optJSONArray("origin")
                val step = g.optJSONArray("step")
                if (origin == null || step == null) throw Refusal("bad_args", "cells needs origin [x, y] and step [dx, dy]")
                add("--cells"); add("${origin.optInt(0, -1)},${origin.optInt(1, -1)}")
                add("${step.optInt(0)},${step.optInt(1)}"); add("${g.optInt("cols")}x${g.optInt("rows")}")
            }
        }
        // 点は [x, y] か、cells を付けたときのマス "c3r2"。
        fun point(points: JSONArray, i: Int) = points.optJSONArray(i)?.let { xy -> "${xy.optInt(0, -1)},${xy.optInt(1, -1)}" }
            ?: points.optString(i).takeIf { cells.isNotEmpty() && it.isNotEmpty() && points.opt(i) is String }
            ?: throw Refusal("bad_args", "Each point is [x, y], or a cell such as \"c3r2\" with cells")
        val narrow = buildList {
            a.optJSONArray("box")?.let { b -> add("--box"); add((0 until 4).joinToString(",") { b.optInt(it, -1).toString() }) }
            if (a.optBoolean("if_changed")) add("--if-changed")
            if (a.optBoolean("expect_change")) add("--expect-change")
            optional("settle_check")?.let { add("--settle-check"); add(it) }
        }
        val result = try {
            val (verb, args) = when (name) {
                "front", "status", "mark" -> name to emptyList()
                "look" -> "look" to buildList {
                    if (a.optBoolean("all")) add("--all")
                    if (a.optBoolean("tree")) add("--tree")
                    optional("in")?.let { add("--in"); add(it) }
                }
                // 画像は会話に入るので、既定は半分の大きさの JPEG にする (小さく、書き出しも速い)。
                "shot" -> "shot" to listOfNotNull("--scale", optional("scale") ?: "0.5", "--jpeg".takeIf { a.optString("format", "jpeg") != "png" },
                    "--stable".takeIf { a.optBoolean("stable") }) + narrow + grid
                "drag" -> "drag" to buildList {
                    val points = a.optJSONArray("points") ?: throw Refusal("bad_args", "drag needs points")
                    for (i in 0 until points.length()) add(point(points, i))
                    addAll(cells)
                    optional("step")?.let { add("--step"); add(it) }
                    optional("hold_ms")?.let { add("--hold"); add(it) }
                }
                "colors" -> "colors" to buildList {
                    addAll(grid)
                    addAll(cells)
                    a.optJSONArray("points")?.let { points ->
                        for (i in 0 until points.length()) add(point(points, i))
                        // 点の並びのときは、格子と同じ読み方 (radius / hex) をここで渡す。
                        if (a.optJSONObject("grid") == null) {
                            optional("radius")?.let { add("--radius"); add(it) }
                            if (a.optBoolean("hex")) add("--hex")
                        }
                    }
                    if (a.optBoolean("stable")) add("--stable")
                    // 「brighter 120」のような 1 つの文字列で受け、CLI と同じ語に分ける。
                    optional("until")?.let { add("--until"); addAll(it.trim().split(Regex("\\s+"))) }
                    optional("within_ms")?.let { add("--within"); add(it) }
                    optional("settle_check")?.let { add("--settle-check"); add(it) }
                }
                // 1 手は CLI と同じ語の並び (["tap", "@540,700"])。CLI の区切り `--` でつなぐ。
                "seq" -> "seq" to buildList {
                    optional("repeat")?.let { add("--repeat"); add(it) }
                    optional("until")?.let { add("--until"); add(it) }
                    val steps = a.optJSONArray("steps") ?: throw Refusal("bad_args", "seq needs steps")
                    for (i in 0 until steps.length()) {
                        val words = steps.optJSONArray(i) ?: throw Refusal("bad_args", "Each step is an array of words")
                        if (i > 0) add("--")
                        for (j in 0 until words.length()) add(words.optString(j))
                    }
                }
                "tap", "enter" -> name to listOf(text("target")) + cells
                "long" -> "long" to listOfNotNull(text("target"), optional("hold_ms")?.let { "--hold" }, optional("hold_ms")) + cells
                "type" -> "type" to listOfNotNull(text("target"), a.optString("text"), "--append".takeIf { a.optBoolean("append") })
                "key" -> "key" to listOf(text("name"))
                "open" -> "open" to listOf(text("target"))
                "wait" -> "wait" to listOfNotNull(text("selector"), optional("ms"))
                "wait_change" -> "wait-change" to listOfNotNull(optional("ms"))
                "scroll" -> "scroll" to listOf(text("target"), text("direction"))
                "swipe" -> "swipe" to listOfNotNull(text("x1"), text("y1"), text("x2"), text("y2"), optional("ms"))
                "notes" -> "notes" to listOf(text("package"))
                "write_notes" -> "note" to listOf(text("package"), a.optString("text"))
                "save" -> "save" to listOf(text("name"))
                "done" -> "done" to listOfNotNull("--stay".takeIf { a.optBoolean("stay") })
                "tell" -> "tell" to listOf(text("text"))
                "ask" -> "ask" to buildList {
                    add(text("question"))
                    val choices = a.optJSONArray("choices") ?: throw Refusal("bad_args", "ask needs choices")
                    for (i in 0 until choices.length()) add(choices.optString(i))
                }
                "run" -> "run" to buildList {
                    optional("status")?.let { add("--status"); add(it); return@buildList }
                    optional("name")?.let { add(it) }
                    a.optJSONArray("args")?.let { values -> for (i in 0 until values.length()) add(values.optString(i)) }
                    if (a.has("wait") && !a.optBoolean("wait")) add("--no-wait")
                }
                "notifications" -> "noti" to listOf("list")
                "press_notification" -> "noti" to listOfNotNull("press", text("key"), text("label"), optional("reply"))
                else -> throw Refusal("bad_args", "Unknown tool: $name")
            }
            // 操作のあとの画面も同じ返事に入れる (shot: true)。押すたびに shot を呼ぶ往復が要らなくなる。
            val after = buildList {
                if (a.optBoolean("shot")) add("--shot")
                if (a.optBoolean("watch")) add("--watch")
                optional("settle_ms")?.let { add("--settle"); add(it) }
                optional("peek_ms")?.let { add("--peek"); add(it) }
                if (name != "shot" && name != "colors") { addAll(narrow); addAll(grid) }
            }
            UiBridge.execute(app, verb, args + after)
        } catch (e: Refusal) { UiBridge.failure(e.code, e.message.orEmpty()) }
        val content = JSONArray().put(JSONObject().put("type", "text").put("text", result.toString()))
        // 指を置いている間の画面 (peek) → 操作のあとの画面 (shot) の順に付ける。
        // seq は peek をどの手でも 1 回まで、撮影 (shot / --shot) を最後の 1 手だけで作れる。
        val steps = if (name == "seq") result.optJSONArray("steps")?.let { arr -> (0 until arr.length()).mapNotNull { arr.optJSONObject(it) } }.orEmpty()
            else listOf(result)
        val last = steps.lastOrNull()
        val pictures = steps.mapNotNull { it.optJSONObject("peek") } + when {
            last == null -> emptyList()
            name == "shot" || (name == "seq" && last.optString("verb") == "shot") -> listOf(last)
            else -> listOfNotNull(last.optJSONObject("shot"))
        }
        pictures.filter { it.optBoolean("ok") && !it.optBoolean("unchanged") }.forEach { picture ->
            runCatching {
                val file = File(app.filesDir, "shared_home/.z2term/ui/" + picture.getString("path").substringAfterLast('/'))
                val bytes = file.readBytes()
                // 画像は返事に入れたので、ファイルは残さない。
                file.delete()
                content.put(JSONObject().put("type", "image").put("mimeType", if (file.name.endsWith(".jpg")) "image/jpeg" else "image/png")
                    .put("data", Base64.encodeToString(bytes, Base64.NO_WRAP)))
            }
        }
        return JSONObject().put("content", content).put("isError", !result.optBoolean("ok"))
    }

    /**
     * [operate] が false (AI からのアプリ操作が OFF) の間は、docs と status だけを見せる (1.0.176)。
     * 道具の説明も会話のたびに AI の文脈に載るので、使えない道具を並べない。
     * シリアルの道具は [serial] で別に決める (1.0.208)。読むだけなら serial_send を出さない。
     */
    private fun tools(operate: Boolean, serial: SerialAccess): JSONArray {
        fun prop(type: String, description: String, values: List<String>? = null) = JSONObject().put("type", type)
            .put("description", description).apply { values?.let { put("enum", JSONArray(it)) } }
        val target = prop("string", "Element: \"#N\" from the last look, \"text=…\", \"desc=…\", \"id=PACKAGE:id/NAME\", \"@X,Y\" (pixels) " +
            "or a cell \"cCrR\" with cells")
        // マスで指す格子。colors の grid と同じ形なので、読んだ盤面の何列何行目をそのまま指せる。
        val cells = mapOf("cells" to JSONObject().put("type", "object").put("description", "Name points as cells \"cCrR\" " +
            "(column, row, 1-based; top-left is c1r1) on this grid, same shape as colors grid: origin [x, y] of the top-left " +
            "cell centre, step [dx, dy], cols, rows"))
        val pointItem = JSONObject().put("anyOf", JSONArray(listOf(
            JSONObject().put("type", "array").put("items", JSONObject().put("type", "integer")),
            JSONObject().put("type", "string"))))
        val settleCheck = prop("string", "How strictly \"stopped moving\" is judged: strict also catches a small moving part, " +
            "loose looks only at the whole-screen average (for screens with a part that never stops). Default: the user's setting",
            listOf("strict", "loose"))
        val narrow = mapOf(
            "box" to JSONObject().put("type", "array").put("items", JSONObject().put("type", "integer"))
                .put("description", "Capture only this part [x, y, width, height] in screen pixels (smaller images are faster for you to read)"),
            "if_changed" to prop("boolean", "If the screen is the same as the last image you got, return unchanged: true and no image"),
            "expect_change" to prop("boolean", "Before waiting for the screen to stop, wait (up to 1.5 s) until it differs from the last " +
                "image you got; the result's changed tells whether it did. For screens that react late"),
            "grid" to JSONObject().put("type", "object").put("description", "Also read colour names on this grid from the same capture: " +
                "origin [x, y] of the top-left cell, step [dx, dy], cols, rows. Returned as grid, one string per row"),
            "radius" to prop("integer", "With grid: median over a square of this radius, 0..20, default 4"),
            "hex" to prop("boolean", "With grid: also return #rrggbb per cell"),
            "settle_check" to settleCheck)
        // 操作の道具に共通の「操作のあとの画面も返す」引数。
        val afterShot = mapOf("shot" to prop("boolean", "Also return the screen after the operation, once it stops moving (JPEG, scale 0.5)"),
            "watch" to prop("boolean", "Watch up to 1 s whether the screen changed and return changed. Off by default so the call returns at once"),
            "settle_ms" to prop("integer", "With shot: wait at most this long for the screen to stop moving, 1..10000, default 3000")) + narrow
        val operations = setOf("tap", "long", "type", "enter", "key", "open", "scroll", "swipe", "drag")
        // 指を置いたまま撮る。長押し・なぞる途中にだけ出る表示 (残り時間など) を見るためのもの。
        val peek = mapOf("peek_ms" to prop("integer", "Also capture the screen this many ms after the finger goes down, " +
            "while it is still down (JPEG, scale 0.5). Must be shorter than the gesture. The result's peek.held tells whether it was"))
        fun tool(name: String, description: String, props: Map<String, JSONObject> = emptyMap(), required: List<String> = emptyList()) =
            JSONObject().put("name", name).put("description", description).put("inputSchema", JSONObject().put("type", "object")
                .put("properties", JSONObject((if (name in operations) props + afterShot else props) as Map<*, *>)).put("required", JSONArray(required)))
        val docs = tool("docs", "Search z2term's user handbook and guides (English). Returns only the matching sections. " +
            "Use it before guessing how z2term or a z2-* command behaves.",
            mapOf("query" to prop("string", "English keywords, e.g. \"broadcast group\" or \"z2-when battery\""),
                "section" to prop("string", "Read one section by the id a search returned, instead of searching"),
                "part" to prop("integer", "With section: which part of a long section, default 1")))
        val status = tool("status", "Permission state: enabled, paused, levels, approval grants, serial access.")
        val tab = prop("string", "Tab number from serial_list (or the tab name). May be omitted when only one serial tab is open")
        val serialTools = buildList {
            if (serial == SerialAccess.OFF) return@buildList
            add(tool("serial_list", "Serial tabs the user opened: tab number, name, whether it is connected (USB cable or network relay), the device. " +
                "access tells whether you may only read (read) or also send (send)."))
            add(tool("serial_read", "Read what the serial tab received recently, as text (colour and cursor codes removed). " +
                "Use it to see output that arrived while you were not sending.",
                mapOf("tab" to tab, "bytes" to prop("integer", "How many of the last received bytes, 1..65536, default 4000"))))
            if (serial == SerialAccess.SEND) add(tool("serial_send", "Send text to the serial tab and return only what arrives after it. " +
                "Without until it returns once something arrived and nothing more came for quiet_ms; with until it waits for that " +
                "pattern (e.g. a prompt). The device echoes what you type, so the reply usually starts with your text. " +
                "The user sees everything in the tab. Do not change a device's configuration unless the user asked for it.",
                mapOf("tab" to tab, "text" to prop("string", "Text to send, up to 4096 characters"),
                    "enter" to prop("boolean", "Send Enter (CR) after the text, default true. Use false for keys alone"),
                    "raw" to prop("boolean", "Read \\xHH \\e \\r \\n \\t \\0 \\\\ in text as bytes (e.g. \\x03 for Ctrl+C), default false"),
                    "until" to prop("string", "Regular expression to wait for in the reply, e.g. \"[#>$] ?$\" or \">>> $\""),
                    "wait_ms" to prop("integer", "Wait at most this long, 1..30000, default 3000. timed_out tells whether it ran out"),
                    "quiet_ms" to prop("integer", "Without until: return after this long with nothing new, 50..5000, default 500")),
                listOf("text")))
        }
        if (!operate) return JSONArray(listOf(docs, status) + serialTools)
        return JSONArray(listOf(
            docs,
            tool("front", "Foreground app: package, name, permission level, screen size, whether locked."),
            tool("look", "Read the foreground screen as numbered elements with role, text, position and available operations.",
                mapOf("all" to prop("boolean", "Include containers without text or operations"),
                    "tree" to prop("boolean", "Nest elements by parent/child"),
                    "in" to prop("integer", "Only inside element N of the last look"))),
            tool("shot", "Capture only the foreground app window as an image. Screen = box.x,y + image.x,y / scale.",
                mapOf("scale" to prop("number", "0.1..1, default 0.5"), "format" to prop("string", "jpeg (default) or png", listOf("jpeg", "png")),
                    "stable" to prop("boolean", "Wait until the screen stops moving (up to 3 s) before capturing")) + narrow),
            tool("drag", "Touch the first point and move through all points without lifting, as one gesture (puzzle games and drawing). " +
                "Plan the whole path before calling; the move takes step ms per segment.",
                mapOf("points" to JSONObject().put("type", "array").put("description", "2..256 points [x, y] in screen pixels, " +
                    "or cells \"cCrR\" with cells").put("items", pointItem),
                    "step" to prop("integer", "Milliseconds per segment, 20..1000, default 100"),
                    "hold_ms" to prop("integer", "Keep the finger still on the first point this long before moving, 0..2000, default 0. " +
                        "Use 50 when the screen does not pick up the first move; it lets you use a smaller step")) + peek + cells, listOf("points")),
            tool("colors", "Read colour names (black, gray, white, red, orange, brown, yellow, green, cyan, blue, purple, pink) " +
                "at screen points or on a grid, as text. Much faster for you to read than an image.",
                mapOf("points" to JSONObject().put("type", "array").put("description", "Points [x, y] in screen pixels, " +
                    "or cells \"cCrR\" with cells (or use grid)").put("items", pointItem),
                    "grid" to JSONObject().put("type", "object").put("description", "Grid of cell centres: origin [x, y] of the top-left cell, " +
                        "step [dx, dy] between cells, cols, rows (at most 400 cells). Returns one string per row"),
                    "radius" to prop("integer", "Median over a square of this radius, 0..20, default 4"),
                    "hex" to prop("boolean", "Grid: also return #rrggbb per cell"),
                    "stable" to prop("boolean", "Wait until the screen stops moving (up to 3 s) first"),
                    "until" to prop("string", "Wait inside z2term until the colours meet this, without images: \"brighter N\" / " +
                        "\"darker N\" (mean brightness 0..255), \"changed\" (any point's colour name changes) or a colour name " +
                        "(all points). Checked about 3 times a second. Error not_met (with the last colours) on timeout"),
                    "within_ms" to prop("integer", "With until: give up after this long, 1..30000, default 10000"),
                    "settle_check" to settleCheck) + cells),
            tool("seq", "Run several steps in one call, on the phone, without thinking between them. Each step is the CLI words, " +
                "e.g. [\"tap\", \"@540,700\"], [\"sleep\", \"500\"], [\"wait\", \"text=OK\"]. [\"if\", \"text=OK\"] runs the next step " +
                "only when that element is on screen now, [\"unless\", …] only when it is not. Stops at the first failure " +
                "(failed_step). shot and --shot only in the last step; --peek in any one step. With repeat / until the steps run as " +
                "rounds; the phone reacts in about 0.1 s instead of waiting for you.",
                mapOf("steps" to JSONObject().put("type", "array").put("description", "1..32 steps")
                    .put("items", JSONObject().put("type", "array").put("items", JSONObject().put("type", "string"))),
                    "repeat" to prop("integer", "Run the steps this many rounds, 1..100"),
                    "until" to prop("string", "text=, desc= or id=: stop as soon as this element is on screen (checked before each round; " +
                        "error not_met if it never appears). Without repeat, up to 100 rounds. The whole seq stops after 60 s")),
                listOf("steps")),
            tool("tap", "Tap an element.", mapOf("target" to target) + cells, listOf("target")),
            tool("long", "Long-press an element.", mapOf("target" to target,
                "hold_ms" to prop("integer", "Only for \"@X,Y\" or a cell: how long the finger stays down, 100..10000, default 600")) + peek + cells,
                listOf("target")),
            tool("type", "Replace (or append to) the text of an input field. Never works on password fields.",
                mapOf("target" to target, "text" to prop("string", "Text, up to 4096 characters"),
                    "append" to prop("boolean", "Add to the end instead of replacing")), listOf("target", "text")),
            tool("enter", "Press Enter (search, send…) in an input field.", mapOf("target" to target), listOf("target")),
            tool("key", "Android global action.", mapOf("name" to prop("string", "back, home or recents", listOf("back", "home", "recents"))), listOf("name")),
            tool("open", "Open an app by package name, or a URI.", mapOf("target" to prop("string", "Package name or URI")), listOf("target")),
            tool("wait", "Wait until an element appears.", mapOf("selector" to prop("string", "text=…, desc=… or id=…"),
                "ms" to prop("integer", "1..30000, default 5000")), listOf("selector")),
            tool("wait_change", "Wait until the screen changes from the last look.", mapOf("ms" to prop("integer", "1..30000, default 5000"))),
            tool("scroll", "Scroll a list by one screen.", mapOf("target" to target,
                "direction" to prop("string", "Direction", listOf("up", "down", "left", "right"))), listOf("target", "direction")),
            tool("swipe", "Swipe by pixel coordinates inside the foreground app window.", mapOf(
                "x1" to prop("integer", "Start x"), "y1" to prop("integer", "Start y"), "x2" to prop("integer", "End x"),
                "y2" to prop("integer", "End y"), "ms" to prop("integer", "50..3000, default 300")) + peek, listOf("x1", "y1", "x2", "y2")),
            tool("notes", "Read your notes for an app, with the app version they were written for.",
                mapOf("package" to prop("string", "Package name")), listOf("package")),
            tool("write_notes", "Replace your notes for an app (plain text, up to 64 KiB). Prefer resource IDs over labels.",
                mapOf("package" to prop("string", "Package name"), "text" to prop("string", "Notes")), listOf("package", "text")),
            tool("mark", "Start recording operations for save."),
            tool("save", "Save the operations since mark as a z2-action macro that replays without the AI. Typing and enter become a tap on the field followed by type / enter. Fails if they include scrolling, appending text or other steps z2-action cannot replay.",
                mapOf("name" to prop("string", "1..64 letters, digits, _ or -")), listOf("name")),
            tool("notifications", "List current notifications with their buttons."),
            tool("run", "Run a saved screen-action macro (from save) at phone speed, without you thinking between steps. " +
                "Without name: list the macros. Every app it touches must be set to auto; macros that press irreversible buttons " +
                "or press by coordinates may need the user's approval first. Waits up to 80 s for the result.",
                mapOf("name" to prop("string", "Macro name"),
                    "args" to JSONObject().put("type", "array").put("items", JSONObject().put("type", "string")).put("description", "Values for $1..$9"),
                    "wait" to prop("boolean", "Wait for the result (default true)"),
                    "status" to prop("string", "Instead of running: read the result of an earlier run by its id"))),
            tool("done", "Call when you have finished working in other apps (or stopped): removes the stop bar and the " +
                "notification and brings z2term back to the front so the user sees you are done. Works even after ended or stopped.",
                mapOf("stay" to prop("boolean", "Leave the current app in front (when the user wants to look at the result there)"))),
            tool("tell", "Show one short line from you on the stop bar over the app (the user is watching the phone, not your chat). " +
                "Stays until your next tell or done. Use it when you start a new part of the task.",
                mapOf("text" to prop("string", "1..200 characters")), listOf("text")),
            tool("ask", "Ask the user on the stop bar and wait until they pick a choice (no time limit). Returns answer and index, " +
                "or said when the user wrote an answer instead. Use it when you need the user's decision to continue; " +
                "irreversible buttons are already confirmed by z2-ui itself.",
                mapOf("question" to prop("string", "1..300 characters"),
                    "choices" to JSONObject().put("type", "array").put("items", JSONObject().put("type", "string"))
                        .put("description", "1..6 choices, each 1..40 characters, all different")), listOf("question", "choices")),
            tool("press_notification", "Press a notification button, with reply text if the button has a reply field.",
                mapOf("key" to prop("string", "Notification key from notifications"), "label" to prop("string", "Button label"),
                    "reply" to prop("string", "Reply text")), listOf("key", "label")),
            status,
            tool("guide", "The full z2-ui guide for AI agents: rules, commands, error codes. Read it before operating."),
        ) + serialTools)
    }
}
