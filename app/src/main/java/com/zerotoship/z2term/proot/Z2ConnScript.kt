package com.zerotoship.z2term.proot

/**
 * `z2-conn` (1.1.95) — 接続先 (📜 → 接続先) を端末から登録・削除し、それぞれの入口を開く。
 * 中身はアプリ側の [com.zerotoship.z2term.channel.ConnectionCommands]。
 *
 * ⚠ **秘密をコマンド行で受けない。** `--password` を引数にするとシェルの履歴とプロセス一覧に残る。
 * `--password-stdin` / `--passphrase-stdin` で標準入力から 1 行ずつ読み (端末なら伏せて聞く)、
 * 鍵は `--key ファイル` で中身を読んで渡す。アプリへ渡す形 (`--password 値`) はここで組み立てる。
 */
fun z2ConnScript(lang: String): String {
    val d = '$'
    val t = CliText(lang)
    val help = t("conn.help",
        en = """z2-conn list                       … connections (index / id / kind / name / address / entrances, TSV)
z2-conn open <connection> [entrance] … open it; without an entrance, the first one (ssh / serial / files)
    ssh       SSH in a new tab (prints the tab id, usable with z2-session send)
    sftp      the file screen
    service   FTP / SMB / WebDAV added to the connection open the file screen, VNC / RDP a screen tab
              (by name, number or kind, e.g. z2-conn open home vnc)
z2-conn add ssh <name> user@host[:port] [--password-stdin | --key KEYFILE [--passphrase-stdin]] [--init COMMAND]
z2-conn add webdav <name> URL [--user USER] [--password-stdin]
z2-conn add smb <name> host[:port][/share] [--user USER] [--password-stdin] [--domain DOMAIN]
z2-conn add serial <name> [--baud N]     … USB; the device is learned on the first connection
z2-conn add serial-tcp <name> host:port
z2-conn remove <connection>       … delete it from the list (no confirmation)

<connection> can be the index from list, an id, or the name.
Passwords never go on the command line: --password-stdin reads one line from standard input
(asked without echo on a terminal). With both -stdin options, the password line comes first.
Port forwards, jump hosts and services are added in the app (📜 -> Connections -> Edit).
e.g. z2-conn add ssh home me@192.168.0.10 --key ~/.ssh/id_ed25519
     z2-when wifi:connect run 'z2-conn open home'""",
        ja = """z2-conn list                       … 接続先一覧 (番号 / id / 種類 / 名前 / 宛先 / 入口 の TSV)
z2-conn open <接続先> [入口]       … 開く。入口を省くと先頭のもの (ssh / serial / files)
    ssh       新しいタブで SSH (タブの id を返す。z2-session send に渡せる)
    sftp      ファイル画面
    サービス  接続先に足した FTP / SMB / WebDAV はファイル画面、VNC / RDP は画面のタブ
              (名前・番号・種類で指定。例: z2-conn open 自宅 vnc)
z2-conn add ssh <名前> 利用者@ホスト[:ポート] [--password-stdin | --key 鍵ファイル [--passphrase-stdin]] [--init コマンド]
z2-conn add webdav <名前> URL [--user 利用者] [--password-stdin]
z2-conn add smb <名前> ホスト[:ポート][/共有] [--user 利用者] [--password-stdin] [--domain ドメイン]
z2-conn add serial <名前> [--baud 速さ]   … USB。機器は最初に繋いだときに覚える
z2-conn add serial-tcp <名前> ホスト:ポート
z2-conn remove <接続先>            … 一覧から消す (確認は出ない)

<接続先> は list の番号 / id / 名前 のどれでもよい。
パスワードはコマンド行に書かない: --password-stdin は標準入力の 1 行を読む (端末なら伏せて聞く)。
両方 -stdin のときは パスワード → パスフレーズ の順に 1 行ずつ。
ポート転送・踏み台・サービスの追加はアプリの 📜 → 接続先 → 編集 で。
例: z2-conn add ssh 自宅 me@192.168.0.10 --key ~/.ssh/id_ed25519
    z2-when wifi:connect run 'z2-conn open 自宅'""")
    val usage = t("conn.usage",
        en = "usage: z2-conn list | open <connection> [entrance] | add <kind> <name> [address] [options] | remove <connection>",
        ja = "usage: z2-conn list | open <接続先> [入口] | add <種類> <名前> [宛先] [オプション] | remove <接続先>")
    val none = t("conn.none",
        en = "z2-conn: no connections registered yet (add one with 'z2-conn add' or in the app: 📜 -> Connections).",
        ja = "z2-conn: 接続先がまだ 1 件もありません ('z2-conn add' かアプリの 📜 → 接続先 で登録します)。")
    val noSecretArg = t("conn.noSecretArg",
        en = "z2-conn: secrets are not taken on the command line; use --password-stdin / --passphrase-stdin / --key FILE",
        ja = "z2-conn: 秘密はコマンド行で受けません。--password-stdin / --passphrase-stdin / --key ファイル を使ってください")
    val cannotRead = t("conn.cannotRead",
        en = "z2-conn: cannot read the key file:", ja = "z2-conn: 鍵ファイルを読めません:")
    val emptySecret = t("conn.emptySecret",
        en = "z2-conn: nothing was read from standard input for", ja = "z2-conn: 標準入力から読めませんでした:")
    val askPassword = t("conn.askPassword", en = "Password", ja = "パスワード")
    val askPassphrase = t("conn.askPassphrase", en = "Key passphrase", ja = "鍵のパスフレーズ")
    val header = help.lines().joinToString("\n") { if (it.isEmpty()) "#" else "# $it" }
    return "#!/bin/sh\n$header\n" + """
        |case "${d}{1:-}" in
        |  ''|-h|--help|help)
        |    awk 'NR>1 && /^#/ { sub(/^# ?/, ""); print; next } NR>1 && NF { exit }' "${d}0"; exit 0 ;;
        |esac
        |usage() { echo "$usage" >&2; exit 2; }
        |sub="${d}1"; shift
        |case "${d}sub" in
        |  list)
        |    out=${d}(/usr/local/bin/z2api 1 conn list) || exit ${d}?
        |    if [ -z "${d}out" ]; then echo "$none" >&2; else printf '%s\n' "${d}out"; fi
        |    exit 0 ;;
        |  open)   [ ${d}# -ge 1 ] || usage; exec /usr/local/bin/z2api 1 conn open "${d}@" ;;
        |  remove) [ ${d}# -eq 1 ] || usage; exec /usr/local/bin/z2api 1 conn remove "${d}1" ;;
        |  add)    [ ${d}# -ge 2 ] || usage ;;
        |  *) usage ;;
        |esac
        |# 秘密を 1 行読む。端末なら伏せて聞き、パイプならそのまま読む。
        |read_secret() {
        |  secret=''
        |  if [ -t 0 ]; then
        |    printf '%s: ' "${d}1" >&2
        |    stty -echo 2>/dev/null
        |    IFS= read -r secret
        |    stty echo 2>/dev/null
        |    printf '\n' >&2
        |  else
        |    IFS= read -r secret || [ -n "${d}secret" ] || { echo "$emptySecret ${d}1" >&2; exit 1; }
        |  fi
        |}
        |# 引数を組み直す (配列の無い sh なので、先頭を取り出して後ろへ積む)。
        |n=${d}#
        |while [ "${d}n" -gt 0 ]; do
        |  a="${d}1"; shift; n=${d}((n - 1))
        |  case "${d}a" in
        |    --user|--init|--domain|--baud)
        |      [ "${d}n" -gt 0 ] || usage
        |      v="${d}1"; shift; n=${d}((n - 1))
        |      set -- "${d}@" "${d}a" "${d}v" ;;
        |    --password-stdin) read_secret '$askPassword'; set -- "${d}@" --password "${d}secret" ;;
        |    --passphrase-stdin) read_secret '$askPassphrase'; set -- "${d}@" --passphrase "${d}secret" ;;
        |    --key)
        |      [ "${d}n" -gt 0 ] || usage
        |      f="${d}1"; shift; n=${d}((n - 1))
        |      [ -r "${d}f" ] || { echo "$cannotRead ${d}f" >&2; exit 1; }
        |      k=${d}(cat -- "${d}f") || exit 1
        |      set -- "${d}@" --key-text "${d}k" ;;
        |    --password|--passphrase|--key-text) echo "$noSecretArg" >&2; exit 2 ;;
        |    *) set -- "${d}@" "${d}a" ;;
        |  esac
        |done
        |exec /usr/local/bin/z2api 1 conn add "${d}@"
    """.trimMargin() + "\n"
}
