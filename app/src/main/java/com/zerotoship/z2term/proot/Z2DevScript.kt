package com.zerotoship.z2term.proot

/**
 * `z2-dev` — 開発者向けオプションの切り替え (1.2.47)。書き換えるのはアプリ側の `DevOptions` で、
 * ここは結果の合言葉を言語ごとの文言にするだけ。ワイヤレス・USB デバッグは `z2adb wifi|usb on|off`。
 */
fun z2DevScript(lang: String = "ja"): String {
    val d = "${'$'}"  // シェルの $ (Kotlin テンプレートと衝突しないように)
    val t = CliText(lang)
    val grant = t("dev.grant",
        en = "z2-dev: this needs a permission that only adb can give, once (it survives updates). Connect adb from a PC, or with z2adb connect, and run:",
        ja = "z2-dev: 最初に 1 回だけ、adb から許可を渡す必要があります (更新しても残ります)。PC の adb か z2adb connect でつないで、次を実行してください:"
    )
    val restart = t("dev.restart",
        en = "Restart the phone for this to take effect.",
        ja = "スマホを再起動すると効きます。"
    )
    val unsupported = t("dev.unsupported",
        en = "z2-dev: this needs Android 12 or later.",
        ja = "z2-dev: Android 12 以降で使えます。"
    )
    val help = t("dev.help",
        en = """
        z2-dev - switches from the Android developer options (a permission is needed once; run one to see how).

          z2-dev awake on | off       keep the screen on while charging
          z2-dev anim 0 | 0.5 | 1     animation speed (0 = none, 1 = normal, up to 10 = slow)
          z2-dev childlimit on | off  Android's limit on child processes; off keeps programs from being stopped (Android 12+, restart)
          z2-dev freeform on | off    freeform windows (restart)
          z2-dev status               current state as JSON

        Wireless and USB debugging: z2adb wifi on | off, z2adb usb on | off
    """.trimIndent(),
        ja = """
        z2-dev - Android の開発者向けオプションの切り替え (最初に 1 回だけ許可が要る。実行すると手順を表示)。

          z2-dev awake on | off       充電中は画面を消さない
          z2-dev anim 0 | 0.5 | 1     アニメーションの速さ (0 = なし、1 = 標準、10 まで = 遅い)
          z2-dev childlimit on | off  Android の子プロセスの制限。off で処理を止められにくくする (Android 12 以降・再起動が必要)
          z2-dev freeform on | off    フリーフォーム (窓表示)。再起動が必要
          z2-dev status               今の状態を JSON で表示

        ワイヤレス・USB デバッグ: z2adb wifi on | off、z2adb usb on | off
    """.trimIndent()
    )
    // ヘルプは先頭のコメントを出す (ほかの z2-* と同じ)
    val comments = help.lines().joinToString("\n") { if (it.isEmpty()) "#" else "# $it" }
    val tail = """
        |usage() { awk 'NR > 1 { if (!/^#/) exit; sub(/^# ?/, ""); print }' "${d}0"; }
        |case "${d}{1:-}" in
        |  ''|help|-h|--help) usage; exit 0 ;;
        |  status) exec z2api 1 dev status ;;
        |  awake|anim|childlimit|freeform) [ "${d}#" = 2 ] || { usage >&2; exit 1; } ;;
        |  *) usage >&2; exit 1 ;;
        |esac
        |r=${d}(z2api 1 dev "${d}1" "${d}2") || exit 1
        |case "${d}r" in
        |  ok) echo "${d}1: ${d}2" ;;
        |  restart) echo "${d}1: ${d}2"; echo "$restart" ;;
        |  permission*) { echo "$grant"; echo "  adb shell pm grant ${d}{r#permission } android.permission.WRITE_SECURE_SETTINGS"; } >&2; exit 1 ;;
        |  *) echo "$unsupported" >&2; exit 1 ;;
        |esac
    """.trimMargin()
    return "#!/bin/sh\n" + comments + "\n" + tail + "\n"
}
