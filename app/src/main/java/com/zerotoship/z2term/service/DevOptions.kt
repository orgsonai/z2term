package com.zerotoship.z2term.service

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.BatteryManager
import android.os.Build
import android.provider.Settings
import org.json.JSONObject

/**
 * 開発者向けオプションのうち、`Settings.Global` にあるものの切り替え (1.2.47)。
 * `z2adb wifi|usb on|off` と `z2-dev` から呼ぶ。
 *
 * 要る許可は `WRITE_SECURE_SETTINGS`。設定画面からは渡せず、adb の `pm grant` で 1 回だけ渡してもらう
 * (更新しても残り、入れ直すと消える)。
 * ⚠ ほかの重要な設定も書ける強い許可なので、使うのはここだけにし、書ける項目はこのファイルにあるものに限る
 * (項目の名前を引数で受けない)。
 */
internal object DevOptions {
    private const val WIFI = "adb_wifi_enabled"
    private const val CHILD_LIMIT = "settings_enable_monitor_phantom_procs"
    private const val FREEFORM = "enable_freeform_support"
    private val ANIMATIONS = listOf(
        Settings.Global.WINDOW_ANIMATION_SCALE,
        Settings.Global.TRANSITION_ANIMATION_SCALE,
        Settings.Global.ANIMATOR_DURATION_SCALE,
    )

    /** AC・USB・ワイヤレス・ドック (Android 13〜) の全部。 */
    private val ALL_PLUGS = BatteryManager.BATTERY_PLUGGED_AC or BatteryManager.BATTERY_PLUGGED_USB or
        BatteryManager.BATTERY_PLUGGED_WIRELESS or 8 /* BATTERY_PLUGGED_DOCK */

    /** ワイヤレスをオンにした後、Android が取り消さないかを見る時間。Wi-Fi が無い・この Wi-Fi が未許可だと 0 に戻される。 */
    private const val SETTLE_MS = 1500L

    private fun allowed(context: Context) =
        context.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED

    /** 読めない項目 (OS の版による) は null。 */
    private fun read(context: Context, key: String): String? =
        runCatching { Settings.Global.getString(context.contentResolver, key) }.getOrNull()

    private fun write(context: Context, key: String, value: String) =
        check(Settings.Global.putString(context.contentResolver, key, value)) { "Android rejected the change: $key" }

    /**
     * デバッグの入り切り。結果の合言葉を返す (文言は台本の側が言語ごとに出す)。
     * `on` / `off` = その状態になった、`reverted` = Android が取り消した、`permission <パッケージ>` = 許可が無い、
     * `developer` = 開発者向けオプションが OFF、`unsupported` = Android 11 より前。
     */
    fun setDebugging(context: Context, wifi: Boolean, on: Boolean): String {
        if (wifi && Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return "unsupported"
        if (!allowed(context)) return "permission ${context.packageName}"
        if (on && read(context, Settings.Global.DEVELOPMENT_SETTINGS_ENABLED) != "1") return "developer"
        val key = if (wifi) WIFI else Settings.Global.ADB_ENABLED
        write(context, key, if (on) "1" else "0")
        if (on && wifi) Thread.sleep(SETTLE_MS)
        val now = read(context, key)
        return if (now != null && (now == "1") != on) "reverted" else if (on) "on" else "off"
    }

    /**
     * `z2-dev`。`status` は JSON、ほかは `ok` (すぐ効く)・`restart` (端末の再起動が要る)・
     * `permission <パッケージ>`・`unsupported` のどれか。
     */
    fun command(context: Context, args: List<String>): String {
        if (args == listOf("status")) return status(context)
        require(args.size == 2) { USAGE }
        val (name, value) = args
        if (name == "anim") {
            val scale = value.toFloatOrNull()
            require(scale != null && scale in 0f..10f) { USAGE }
            if (!allowed(context)) return "permission ${context.packageName}"
            ANIMATIONS.forEach { write(context, it, scale.toString()) }
            return "ok"
        }
        require(name in setOf("awake", "childlimit", "freeform") && value in setOf("on", "off")) { USAGE }
        val on = value == "on"
        if (name == "childlimit" && Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return "unsupported"
        if (!allowed(context)) return "permission ${context.packageName}"
        when (name) {
            "awake" -> write(context, Settings.Global.STAY_ON_WHILE_PLUGGED_IN, if (on) ALL_PLUGS.toString() else "0")
            "childlimit" -> write(context, CHILD_LIMIT, on.toString())
            else -> write(context, FREEFORM, if (on) "1" else "0")
        }
        return if (name == "awake") "ok" else "restart"
    }

    private fun status(context: Context): String = JSONObject().apply {
        put("allowed", allowed(context))
        put("wifi", read(context, WIFI) == "1")
        put("usb", read(context, Settings.Global.ADB_ENABLED) == "1")
        put("awake", (read(context, Settings.Global.STAY_ON_WHILE_PLUGGED_IN)?.toIntOrNull() ?: 0) != 0)
        put("anim", read(context, ANIMATIONS[0])?.toDoubleOrNull() ?: 1.0)
        put("childlimit", read(context, CHILD_LIMIT) != "false")
        put("freeform", read(context, FREEFORM) == "1")
    }.toString()

    private const val USAGE = "z2-dev awake on|off | anim 0-10 | childlimit on|off | freeform on|off | status"
}
