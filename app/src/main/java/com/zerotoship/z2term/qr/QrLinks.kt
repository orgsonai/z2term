package com.zerotoship.z2term.qr

import android.content.Context
import java.io.File
import java.util.Locale

/**
 * QR のリンクの紐づけ (1.2.152)。どの種類のリンクを「開く」で扱い、押したら何をするかは利用者が決める。
 * アプリは特定のサービス・通貨・アプリの名前を持たない (1.2.151 までの固定の一覧は廃止)。
 *
 * 正本は共有ホームの `~/.z2term/qr-links` (端末の `z2-qr link` と同じファイル)。1 行 1 件:
 * `種類` だけなら対応するアプリで開き、`種類 コマンド` なら読み取った中身を `Z2_QR_TEXT` でそのコマンドに渡す。
 * どちらも読み取っただけでは動かず、確認画面のボタンを押したときだけ動く。
 */
internal object QrLinks {
    const val MAX = 100
    const val COMMAND_LIMIT = 4096
    private val SCHEME = Regex("[a-z][a-z0-9+.-]{0,31}")

    /** z2term が中身を読んで扱う共通の形式と、開かせない種類。紐づけで置き換えない。 */
    private val RESERVED = setOf("http", "https", "tel", "mailto", "sms", "smsto", "mms", "mmsto",
        "wifi", "matmsg", "mecard", "begin") + QrAction.BLOCKED

    fun valid(scheme: String): Boolean = SCHEME.matches(scheme) && scheme !in RESERVED

    /** 種類 → コマンド (null は対応するアプリで開く)。書式の合わない行と上限を超えた行は読まない。 */
    fun parse(text: String): Map<String, String?> {
        val out = LinkedHashMap<String, String?>()
        for (raw in text.lineSequence()) {
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("#")) continue
            val head = line.takeWhile { !it.isWhitespace() }
            val scheme = head.lowercase(Locale.ROOT)
            val command = line.substring(head.length).trim().takeIf { it.isNotEmpty() }
            if (!valid(scheme) || (command?.length ?: 0) > COMMAND_LIMIT) continue
            if (scheme !in out && out.size >= MAX) continue
            out[scheme] = command
        }
        return out
    }

    fun format(links: Map<String, String?>): String = HEADER +
        links.entries.joinToString("") { (scheme, command) -> if (command == null) "$scheme\n" else "$scheme $command\n" }

    /** 入力欄に入れる種類の候補。今の中身が `種類:…` で、まだ紐づけていない種類のときだけ。 */
    fun suggestion(text: String, links: Map<String, String?>): String {
        val scheme = text.trim().substringBefore(':', "").lowercase(Locale.ROOT)
        return scheme.takeIf { valid(it) && it !in links && text.trim().length > it.length + 1 }.orEmpty()
    }

    private const val HEADER = "# z2term QR links (z2-qr link --help). One per line:\n" +
        "#   scheme           open in the app that accepts the link\n" +
        "#   scheme command   pass the scanned text to the command as Z2_QR_TEXT\n" +
        "# Nothing runs on scanning; only the button on the review screen does.\n"

    /** The command that opens the scanned link in one chosen app (the "choose app" button, 1.2.157). */
    fun appCommand(packageName: String): String {
        require(packageName.matches(PACKAGE)) { "Invalid package name" }
        return "z2-intent -a android.intent.action.VIEW -d \"\$Z2_QR_TEXT\" -p $packageName"
    }
    /** The package of a command made by [appCommand], or null for any other command. */
    fun appOf(command: String?): String? = command?.let { APP_COMMAND.matchEntire(it)?.groupValues?.get(1) }
    private val PACKAGE = Regex("[A-Za-z0-9_]+(?:\\.[A-Za-z0-9_]+)+")
    private val APP_COMMAND = Regex("z2-intent -a android\\.intent\\.action\\.VIEW -d \"\\\$Z2_QR_TEXT\" -p ([A-Za-z0-9_]+(?:\\.[A-Za-z0-9_]+)+)")

    fun file(context: Context) = File(context.applicationContext.filesDir, "shared_home/.z2term/qr-links")
    fun log(context: Context) = File(context.applicationContext.filesDir, "shared_home/.z2term/qr-links.log")

    fun read(context: Context): Map<String, String?> =
        runCatching { parse(file(context).readText()) }.getOrDefault(emptyMap())

    fun write(context: Context, links: Map<String, String?>) {
        val target = file(context)
        target.parentFile?.mkdirs()
        val temp = File(target.parentFile, ".qr-links.tmp")
        temp.writeText(format(links))
        check(temp.renameTo(target)) { "Could not save QR links" }
    }
}
