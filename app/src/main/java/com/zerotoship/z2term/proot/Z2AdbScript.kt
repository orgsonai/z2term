package com.zerotoship.z2term.proot

/**
 * `z2adb` — 端末自身の adb デーモン (Android のワイヤレスデバッグ) に繋ぐためのヘルパー。
 *
 * PC を繋がず、端末が **自分自身**の adb (TCP) に `localhost` で繋ぐ「セルフ adb」方式
 * (LADB 相当)。root 不要・USB 不要。前提は Android 11+ の開発者オプション →
 * 「ワイヤレスデバッグ」を ON にすること。
 *
 * 手順:
 *   1. `z2adb setup`               … adb クライアントを導入 (apk/apt/pacman を自動判定)
 *   2. `z2adb pair <port> [code]`  … 設定画面「デバイスのペア設定」のポート/6桁コードでペアリング
 *   3. `z2adb connect <port>`      … 設定画面「ワイヤレスデバッグ」直下のポートで接続
 *   4. `z2adb shell ...` 等         … 以降は通常の adb として自端末を操作
 *
 * `setup`/`pair`/`connect`/`wifi`/`usb on|off`/`status`/`help` 以外の語は **そのまま adb へ渡す** (passthrough)。
 * `pair`/`connect`/`status` は adb 未導入なら自動で導入を一度試みる。
 *
 * `pair`/`connect` の宛先は「ポート番号のみ」なら `Z2ADB_HOST` (既定 127.0.0.1) を補い、
 * `host:port` 形式ならそのまま使う。distro 非依存 (スクリプト内でパッケージマネージャを判定)。
 * launch 毎に上書きするので内容は常に最新。
 */
fun z2adbScript(lang: String = "ja"): String {
    val d = "${'$'}"  // シェルの $ (Kotlin テンプレートと衝突しないように)
    // 言語ごとの文言を選ぶ道具。英語と日本語はここ、他の言語は proot/lang/ の言語ファイルに名前で置く ([CliText])。
    val t = CliText(lang)

    val mNoPm = t("adb.mNoPm",
        en = "z2adb: no supported package manager (apk/apt-get/pacman) found.",
        ja = "z2adb: 対応パッケージマネージャ (apk/apt-get/pacman) が見つかりません。"
    )
    val mInstalling = t("adb.mInstalling",
        en = "z2adb: installing adb client (${d}ADB_PKG) via ${d}PM ...",
        ja = "z2adb: adb クライアント (${d}ADB_PKG) を ${d}PM で導入します ..."
    )
    val mInstallFail = t("adb.mInstallFail",
        en = "z2adb: failed to install adb. Install it manually, then retry.",
        ja = "z2adb: adb の導入に失敗しました。手動で導入してから再実行してください。"
    )
    val mHaveAdb = t("adb.mHaveAdb",
        en = "z2adb: adb is already installed.",
        ja = "z2adb: adb は導入済みです。"
    )
    val mNeedWireless = t("adb.mNeedWireless",
        en = "z2adb: if pairing fails, enable Settings > Developer options > Wireless debugging (Android 11+).",
        ja = "z2adb: 失敗する場合は 設定 > 開発者向けオプション > ワイヤレスデバッグ を ON にしてください (Android 11+)。"
    )
    val mPairPort = t("adb.mPairPort",
        en = "Pairing port (Pair device with pairing code): ",
        ja = "ペアリング用ポート (「ペアリングコードによるデバイスのペア設定」の表示): "
    )
    val mConnPort = t("adb.mConnPort",
        en = "Connect port (shown under Wireless debugging): ",
        ja = "接続用ポート (「ワイヤレスデバッグ」直下に表示): "
    )

    val mWifiOn = t("adb.mWifiOn",
        en = "z2adb: Wireless debugging is on. The port changes every time; it is shown under Settings > Developer options > Wireless debugging.",
        ja = "z2adb: ワイヤレス デバッグを ON にしました。ポートは毎回変わります (設定 > 開発者向けオプション > ワイヤレス デバッグ に表示)。"
    )
    val mWifiOff = t("adb.mWifiOff",
        en = "z2adb: Wireless debugging is off.",
        ja = "z2adb: ワイヤレス デバッグを OFF にしました。"
    )
    val mUsbOn = t("adb.mUsbOn",
        en = "z2adb: USB debugging is on.",
        ja = "z2adb: USB デバッグ (有線) を ON にしました。"
    )
    val mUsbOff = t("adb.mUsbOff",
        en = "z2adb: USB debugging is off.",
        ja = "z2adb: USB デバッグ (有線) を OFF にしました。"
    )
    val mWifiReverted = t("adb.mWifiReverted",
        en = "z2adb: Android did not keep the change. Connect to Wi-Fi, and if Android asks whether to allow debugging on this network, allow it and try again.",
        ja = "z2adb: Android が切り替えを取り消しました。Wi-Fi につないでください。「このネットワークでワイヤレス デバッグを許可しますか」と出たら、許可してからもう一度実行してください。"
    )
    val mWifiGrant = t("adb.mWifiGrant",
        en = "z2adb: this needs a permission that only adb can give, once (it survives updates). Connect adb from a PC, or with z2adb connect, and run:",
        ja = "z2adb: 最初に 1 回だけ、adb から許可を渡す必要があります (更新しても残ります)。PC の adb か z2adb connect でつないで、次を実行してください:"
    )
    val mWifiDeveloper = t("adb.mWifiDeveloper",
        en = "z2adb: Developer options are off. Turn them on in the Android settings first.",
        ja = "z2adb: 開発者向けオプションが OFF です。先に Android の設定で ON にしてください。"
    )
    val mWifiUnsupported = t("adb.mWifiUnsupported",
        en = "z2adb: Wireless debugging needs Android 11 or later.",
        ja = "z2adb: ワイヤレス デバッグは Android 11 以降で使えます。"
    )

    // 使い方テキスト (heredoc で素のまま出すので margin マーカーは付けない)。
    val usageText = t("adb.usageText",
        en = """
        z2adb - connect to this device's own adb over Wireless debugging (self-adb, no PC).

        Prereq: enable Settings > Developer options > Wireless debugging (Android 11+).

          z2adb setup                install the adb client (apk/apt-get/pacman, auto-detected)
          z2adb pair  <port> [code]  pair (uses the pairing port + 6-digit code from Settings)
          z2adb connect <port>       connect (uses the port under 'Wireless debugging')
          z2adb status               show 'adb devices -l'
          z2adb wifi on | off        turn Wireless debugging on / off (needs a one-time permission; run it to see how)
          z2adb usb on | off         turn USB debugging on / off (same permission)
          z2adb <anything else>      passed straight to adb (shell, logcat, install, ...)

        Host defaults to 127.0.0.1; pass host:port to override (or set Z2ADB_HOST).
        Example:  z2adb pair 37115 123456  ->  z2adb connect 40123  ->  z2adb shell
    """.trimIndent(),
        ja = """
        z2adb - 端末自身の adb にワイヤレスデバッグ経由で繋ぐ (セルフ adb・PC 不要)。

        前提: 設定 > 開発者向けオプション > ワイヤレスデバッグ を ON (Android 11+)。

          z2adb setup                adb クライアントを導入 (apk/apt-get/pacman を自動判定)
          z2adb pair  <port> [code]  ペアリング (設定の「ペア設定」ポート + 6桁コード)
          z2adb connect <port>       接続 (「ワイヤレスデバッグ」直下のポート)
          z2adb status               'adb devices -l' を表示
          z2adb wifi on | off        ワイヤレス デバッグを ON / OFF (最初に 1 回だけ許可が要る。実行すると手順を表示)
          z2adb usb on | off         USB デバッグ (有線) を ON / OFF (許可は同じもの)
          z2adb <それ以外>           そのまま adb へ渡す (shell, logcat, install, ...)

        宛先は既定で 127.0.0.1。host:port を渡せば上書き可 (Z2ADB_HOST でも可)。
        例:  z2adb pair 37115 123456  →  z2adb connect 40123  →  z2adb shell
    """.trimIndent()
    )

    val head = """
        |#!/bin/sh
        |# z2term: 端末自身の adb (ワイヤレスデバッグ) に繋ぐヘルパー (セルフ adb・PC 不要)。
        |# 使い方: z2adb {setup|pair <port> [code]|connect <port>|wifi on/off|usb on/off|status|help} | <adb 引数...>
        |
        |HOST="${d}{Z2ADB_HOST:-127.0.0.1}"
        |
        |has() { command -v "${d}1" >/dev/null 2>&1; }
        |
        |# adb サーバが TCP LISTEN しているかを adb クライアントを起動せずに判定する
        |# (port は /proc/net/tcp* 上は16進・state 0A=LISTEN)。
        |server_up() {
        |  hex=${d}(printf '%04X' "${d}{1:-5037}")
        |  grep -qE ":${d}hex [0-9A-F]+:[0-9A-F]+ 0A" /proc/net/tcp /proc/net/tcp6 2>/dev/null
        |}
        |
        |# adb サーバを先に立てる。z2root は /proc/self/exe を APK 内 .so として返すため、
        |# adb クライアントが daemon を自己 exec (execl 自パス) しようとすると ENOENT で失敗する。
        |# 自己 exec しない `nodaemon server` を background で立てておけば、以降のクライアントは
        |# fork せず既存サーバに接続できる (LADB 相当のセルフ adb が z2root/proot で成立する)。
        |start_server() {
        |  port="${d}{ADB_SERVER_SOCKET##*:}"
        |  case "${d}port" in ''|*[!0-9]*) port=5037 ;; esac
        |  server_up "${d}port" && return 0
        |  (adb -L "tcp:${d}port" nodaemon server >/dev/null 2>&1 &)
        |  i=0
        |  while [ "${d}i" -lt 30 ]; do server_up "${d}port" && return 0; sleep 0.2; i=${d}((i+1)); done
        |  return 0
        |}
        |
        |# パッケージマネージャと adb パッケージ名を判定 (apk/apt/pacman で名前が違う)。
        |detect_pm() {
        |  if has apk; then PM=apk; ADB_PKG="android-tools"
        |  elif has apt-get; then PM=apt; ADB_PKG="adb"
        |  elif has pacman; then PM=pacman; ADB_PKG="android-tools"
        |  else PM=""; ADB_PKG=""; fi
        |}
        |
        |install_adb() {
        |  detect_pm
        |  if [ -z "${d}PM" ]; then echo "$mNoPm" >&2; return 1; fi
        |  echo "$mInstalling"
        |  case "${d}PM" in
        |    apk)    apk add --no-cache "${d}ADB_PKG" ;;
        |    apt)    apt-get update && DEBIAN_FRONTEND=noninteractive apt-get install -y "${d}ADB_PKG" ;;
        |    # pacman は -Syu (一覧を新しくして全体も更新) で入れる。-Sy だけだと入れたものだけ新しくなり、
        |    # 古いままのライブラリと食い違って動かなくなる (Arch が禁じる部分的な更新。1.2.118)。
        |    pacman) pacman -Syu --noconfirm --needed "${d}ADB_PKG" ;;
        |  esac
        |}
        |
        |# adb が無ければ一度だけ導入を試み、その後サーバを先行起動する。
        |ensure_adb() {
        |  if ! has adb; then
        |    install_adb
        |    if ! has adb; then echo "$mInstallFail" >&2; return 1; fi
        |  fi
        |  start_server
        |}
        |
        |# "port" だけなら HOST を補い、"host:port" ならそのまま。
        |target() {
        |  case "${d}1" in
        |    *:*) echo "${d}1" ;;
        |    *)   echo "${d}HOST:${d}1" ;;
        |  esac
        |}
        |
        |# Android の設定のスイッチ (アプリに頼む)。1 つ目 = wifi か usb、2 つ目 = on か off
        |switch_adb() {
        |  r=${d}(z2api 1 adb "${d}1" "${d}2") || exit 1
        |  case "${d}1:${d}r" in
        |    wifi:on) echo "$mWifiOn" ;;
        |    wifi:off) echo "$mWifiOff" ;;
        |    usb:on) echo "$mUsbOn" ;;
        |    usb:off) echo "$mUsbOff" ;;
        |    *:permission*) { echo "$mWifiGrant"; echo "  adb shell pm grant ${d}{r#permission } android.permission.WRITE_SECURE_SETTINGS"; } >&2; exit 1 ;;
        |    *:developer) echo "$mWifiDeveloper" >&2; exit 1 ;;
        |    *:unsupported) echo "$mWifiUnsupported" >&2; exit 1 ;;
        |    wifi:*) echo "$mWifiReverted" >&2; exit 1 ;;
        |    *) echo "z2adb: Android rejected the change" >&2; exit 1 ;;
        |  esac
        |  exit 0
        |}
        |
        |cmd="${d}1"; [ ${d}# -gt 0 ] && shift
        |# 「usb on / off」だけを受ける。ほかの usb は今までどおり adb へ渡す
        |case "${d}cmd:${d}1" in usb:on|usb:off) switch_adb usb "${d}1" ;; esac
        |case "${d}cmd" in
        |  ""|help|-h|--help)
        |    cat <<'Z2ADB_USAGE'
    """.trimMargin()

    val tail = """
        |Z2ADB_USAGE
        |    ;;
        |  setup)
        |    if has adb; then echo "$mHaveAdb"; else install_adb; fi
        |    ;;
        |  pair)
        |    ensure_adb || exit 1
        |    port="${d}1"
        |    if [ -z "${d}port" ]; then printf '%s' "$mPairPort"; read port; fi
        |    [ -z "${d}port" ] && exit 1
        |    [ ${d}# -gt 0 ] && shift
        |    t=${d}(target "${d}port")
        |    echo "$mNeedWireless" >&2
        |    # 残り引数 (6桁コード) があれば adb へ渡す。無ければ adb が対話で訊く。
        |    exec adb pair "${d}t" "${d}@"
        |    ;;
        |  connect)
        |    ensure_adb || exit 1
        |    port="${d}1"
        |    if [ -z "${d}port" ]; then printf '%s' "$mConnPort"; read port; fi
        |    [ -z "${d}port" ] && exit 1
        |    t=${d}(target "${d}port")
        |    exec adb connect "${d}t"
        |    ;;
        |  wifi)
        |    case "${d}1" in on|off) switch_adb wifi "${d}1" ;; *) echo "z2adb wifi on|off" >&2; exit 1 ;; esac
        |    ;;
        |  status)
        |    ensure_adb || exit 1
        |    exec adb devices -l
        |    ;;
        |  *)
        |    # passthrough: 上記以外は素の adb として実行 (shell/logcat/install/push/pull...)。
        |    ensure_adb || exit 1
        |    exec adb "${d}cmd" "${d}@"
        |    ;;
        |esac
    """.trimMargin()

    return head + "\n" + usageText + "\n" + tail + "\n"
}
