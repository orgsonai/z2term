package com.zerotoship.z2term.automation

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import com.zerotoship.z2term.R
import com.zerotoship.z2term.icon.setZ2SmallIcon

/**
 * マクロが途中で止まった理由を伝える (1.2.142)。理由は履歴にしか残らず、帯と通知が消えるだけだったため、
 * 理由と場所 (マクロの何行目か) を消すまで残る通知で出す。よく出る理由だけアプリの言語に直し、残りは元の英語で出す。
 */
internal object ActionFailure {
    private const val CHANNEL = "z2term_action_failures"
    private const val NOTICE = 7813
    private const val MAX_LINE = 80
    private const val MAX_REASON = 300
    /** 利用者が自分で止めた・アプリを終えたときの理由。これ以外の `cancelled` (消灯・回転など) は知らせる。 */
    private val ownStops = setOf("Stopped", "App shutdown")

    fun shouldNotify(state: String, error: String?): Boolean = when (state) {
        "failed", "timeout" -> true
        "cancelled" -> error != null && error !in ownStops
        else -> false
    }

    private val reasons: List<Pair<Regex, Int>> = listOf(
        "Variable (\\S+) is not set" to R.string.action_fail_unset,
        "Variable (\\S+) is not a number: (.*)" to R.string.action_fail_not_number,
        "Variable (\\S+) is not a whole number: (.*)" to R.string.action_fail_not_whole,
        "calc: division by zero" to R.string.action_fail_division,
        "UI element not found.*|No element matches .*" to R.string.action_fail_no_element,
        "More than one UI element matches.*" to R.string.action_fail_many_elements,
        "UI element wait timed out" to R.string.action_fail_element_wait,
        "wait-(?:until|while) timed out after ([0-9]+) ms" to R.string.action_fail_condition_wait,
        "Macro timed out" to R.string.action_fail_timeout,
        "Called macro timed out: (.*)" to R.string.action_fail_call_timeout,
        "Execution exceeds ([0-9]+) instructions" to R.string.action_fail_instructions,
        "Command exited: (.*)" to R.string.action_fail_exit,
        "Command timed out \\(([0-9]+)s\\)" to R.string.action_fail_command_timeout,
        "Screen turned off|Screen is off or locked" to R.string.action_fail_screen_off,
        "Screen size/orientation changed" to R.string.action_fail_rotated,
        "Accessibility disconnected|Accessibility interrupted" to R.string.action_fail_accessibility,
        "Target application changed|Target app is not focused.*" to R.string.action_fail_app_changed,
        "No input field has focus.*" to R.string.action_fail_no_input,
        "Coordinates are outside the saved screen|Coordinates must be inside the visible target window.*" to R.string.action_fail_outside,
        "Android cancelled the gesture|Android rejected the gesture|Android did not confirm gesture completion" to R.string.action_fail_gesture,
    ).map { (pattern, text) -> Regex(pattern, RegexOption.DOT_MATCHES_ALL) to text }

    /** [error] に当たる文字列リソースと、そこへ入れる値。知らない理由は null。 */
    fun reason(error: String): Pair<Int, List<String>>? = reasons.firstNotNullOfOrNull { (pattern, text) ->
        pattern.matchEntire(error)?.let { text to it.groupValues.drop(1) }
    }

    /** [error] をアプリの言語で。知らない理由はそのまま返す。 */
    fun describe(context: Context, error: String): String =
        reason(error)?.let { (text, values) -> context.getString(text, *values.toTypedArray()) } ?: error

    /**
     * マクロの本文 [source] の中で、実行の位置 [path] (`3.yes.2` など) の手順の行番号 (1 始まり) と本文。
     * `run-output` が出した手順は本文に無いので、それを出した行を返す。
     */
    fun locate(source: String, path: String): Pair<Int, String>? {
        if (path.isEmpty()) return null
        val items = runCatching { ActionBlockDocument(source).groups.flatMap { it.items } }.getOrNull() ?: return null
        var at = path
        while (true) {
            items.firstOrNull { it.path == at }?.let { return it.line + 1 to shown(source.lines()[it.line]) }
            if ('.' !in at) return null
            at = at.substringBeforeLast('.')
        }
    }

    /** 通知に出す手順。打つ文字・シェルの文・変数に入れる値・渡す値には秘密が入り得るので出さない。 */
    fun shown(line: String): String {
        val code = ActionDefinition.code(line).trim()
        val words = code.split(Regex("\\s+"))
        val safe = when (words[0]) {
            "type", "command", "run-output" -> words[0] + " …"
            "set" -> words.take(2).joinToString(" ") + " …"
            "call" -> words.take(2).joinToString(" ") + if (words.size > 2) " …" else ""
            else -> ActionDefinition.shellStart(code)?.let { code.substring(0, it) + "command …" } ?: code
        }
        return if (safe.length > MAX_LINE) safe.take(MAX_LINE) + "…" else safe
    }

    /**
     * 止まったことを知らせる。[macro] は止まった所のマクロ (呼ばれた側のことがある)、[pass] は繰り返しの何回目か
     * (繰り返しの外なら null)。同じマクロの通知は 1 件にまとめる。通知の許可が無ければ何も出ない。
     */
    fun notify(context: Context, name: String, error: String, macro: String, source: String?, path: String, pass: Int?) {
        if (!ActionRunOverlay.failureNoticeEnabled(context)) return
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, context.getString(R.string.action_fail_channel),
            NotificationManager.IMPORTANCE_DEFAULT).apply {
            setShowBadge(false); setSound(null, null); enableVibration(false)
        })
        val place = source?.let { locate(it, path) }?.let { (line, text) ->
            listOfNotNull(macro.takeIf { it.isNotEmpty() && it != name }, context.getString(R.string.action_fail_line, line, text),
                pass?.let { context.getString(R.string.action_fail_pass, it) }).joinToString(" · ")
        }
        val reason = describe(context, error).let { if (it.length > MAX_REASON) it.take(MAX_REASON) + "…" else it }
        val open = PendingIntent.getActivity(context, NOTICE, Intent(context, ActionMacrosActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra(ActionMacrosActivity.EXTRA_HISTORY, true),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        manager.notify(name, NOTICE, NotificationCompat.Builder(context, CHANNEL)
            .setZ2SmallIcon(context)
            .setContentTitle(context.getString(R.string.action_fail_title, name))
            .setContentText(reason)
            .setStyle(NotificationCompat.BigTextStyle().bigText(listOfNotNull(reason, place).joinToString("\n")))
            .setContentIntent(open).setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_ERROR).setBadgeIconType(NotificationCompat.BADGE_ICON_NONE)
            .build())
    }

    /** [name] をもう一度始めたら、前に止まったときの通知は消す。 */
    fun clear(context: Context, name: String) {
        context.getSystemService(NotificationManager::class.java).cancel(name, NOTICE)
    }
}
