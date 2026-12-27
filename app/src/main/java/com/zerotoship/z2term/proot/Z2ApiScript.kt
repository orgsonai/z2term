package com.zerotoship.z2term.proot

/**
 * Android API ブリッジの rootfs 側ヘルパー (`z2-*` CLI 群)。
 *
 * 端末 (PRoot/Linux) から `z2-notify "done"` のように叩くと、受付口
 * `/storage/app/z2api/req/` (実体はアプリ専用領域・合言葉つき) にリクエストファイルを書き、アプリ側の
 * [com.zerotoship.z2term.service.Z2ApiBridge] (FileObserver) が Android 機能を代行する。
 *
 * 中核は `z2api` ディスパッチャ 1 本で、各 `z2-xxx` はその薄いラッパー。プロトコル詳細は
 * [com.zerotoship.z2term.service.Z2ApiBridge] のヘッダ参照。
 *
 * [ProotLauncher.ensureZ2ApiScripts] が launch 毎に `/usr/local/bin` へ書き出す
 * (PATH 上で直接叩ける)。内容は常に最新に上書きされる。
 */
fun z2ApiScripts(lang: String = "ja"): Map<String, String> {
    val d = "${'$'}"  // シェルの $ (Kotlin テンプレートと衝突しないように)
    // 端末に出る文言だけを言語で切り替える (ロジックは 1 つのまま。[Z2ApiMsg] のヘッダ参照)。
    val m = Z2ApiMsg.of(lang = lang, d = d)

    // 各スクリプトの**先頭コメントをそのまま読み上げる** 1 行 (z2-macro と同じ手)。
    // ヘルプ本文は冒頭コメントが正本で、ここでは出す手段だけを足す — 本文を 2 か所に持つと
    // 片方だけ古くなり、端末でしか気付けない。
    // ⚠ 空行では止めない (NF で判定する)。見出しの塊を `#` だけの行で区切ってあるので、
    // 止めると冒頭の数行しか出ない (z2-macro が 0.8.286 まで実際そうだった)。
    val showHelp =
        "awk 'NR>1 && /^#/ { sub(/^# ?/, \"\"); print; next } NR>1 && NF { exit }' \"${d}0\"; exit 0"

    // サブコマンド型 (最初の語が動詞) 用。`help` も受ける。
    val helpCase = """
        |case "${d}1" in
        |  -h|--help|help) $showHelp ;;
        |esac
    """.trimMargin() + "\n"

    // 文章を引数に取るもの (z2-notify / z2-toast / …) 用。⚠ **`--help` だけ**にする —
    // `z2-toast help` は「help と表示する」が正しく、ヘルプに化けたら黙って動作が変わる。
    // z2-notify の `-h` は既に `--high` なので、短い方はどれにも付けない (揃えないと覚えられない)。
    val helpCaseLong = """
        |case "${d}1" in
        |  --help) $showHelp ;;
        |esac
    """.trimMargin() + "\n"

    // パスを引数に取るが、サブコマンドは持たないもの (z2-img) 用。`-h` と `--help` を受ける。
    // ⚠ 裸の `help` は受けない — `help` という名前のファイルを渡せなくなるため。
    val helpCaseDash = """
        |case "${d}1" in
        |  -h|--help) $showHelp ;;
        |esac
    """.trimMargin() + "\n"

    // ⭐ **外部コマンドをほぼ起こさない (1.0.36)。** 端末側は proot の上で動くので、外部コマンドを 1 つ
    //   起こすごとに約 50 ms かかる (sleep 0.1 でさえ 0.16 秒)。以前は 1 回の呼び出しで awk・date・
    //   引数ごとの base64・tr・mv・sleep・head・base64 -d・rm を起こし、何もしない命令でも約 0.5 秒
    //   かかっていた (AI からのアプリ操作で 1 手ごとに効いていた)。いまは:
    //   - 引数は base64 せず、組み込みの printf で NUL 区切りのまま書く (速い形式。Z2ApiBridge のヘッダ参照)
    //   - rename しない (アプリは書き終えて閉じたときの CLOSE_WRITE で拾う)。id は自分の pid
    //   - 応答待ちは、最初は組み込みの [ -e ] だけで回す (応答はふつう数ミリ秒で来る)。来なければ sleep で待つ
    //   - 応答は生で返ってくるので、組み込みの read で読む (旧形式の応答が来たときだけ base64 -d を使う)
    val dispatcher = """
        |#!/bin/sh
        |# z2term Android API ブリッジ・ディスパッチャ (内部用)。
        |# usage: z2api <need_resp 0|1> <cmd> [args...]
        |DIR=/storage/app/z2api
        |need_resp="${d}1"; shift
        |cmd="${d}1"; shift
        |# 合言葉 (1.0.48)。アプリが起動ごとに受付口へ置き直し、付いていない要求は実行しない。
        |# 組み込みの read で読む (外部コマンドを起こさない)。改行の無い 1 行なので read の戻り値は見ない。
        |tok=''
        |IFS= read -r tok 2>/dev/null < "${d}DIR/.token"
        |[ -n "${d}tok" ] || { echo "z2api: app bridge is not ready (open the z2term app)" >&2; exit 1; }
        |id="${d}${d}-${d}{PPID:-0}"
        |req="${d}DIR/req/${d}id.req"
        |resp="${d}DIR/resp/${d}id.resp"
        |# 同じ pid の古い応答 (前に待ちきれずに終わった呼び出しの分) を読まないように消す。
        |[ ! -e "${d}resp" ] || rm -f "${d}resp" 2>/dev/null
        |write_request() {
        |  {
        |    printf 'CMD %s\n' "${d}cmd"
        |    printf 'T %s\n' "${d}tok"
        |    [ -z "${d}{Z2_EDGE_RUN:-}" ] || printf 'E %s\n' "${d}(printf '%s' "${d}Z2_EDGE_RUN" | base64 | tr -d '\n')"
        |    [ "${d}need_resp" != "1" ] || printf 'R 1\n'
        |    printf 'N\n'
        |    [ "${d}#" -eq 0 ] || printf '%s\0' "${d}@"
        |  } 2>/dev/null > "${d}req"
        |}
        |# 2>/dev/null を先に書く (後ろだと、置き場が無くて開けなかったときの文句が端末に出る)。
        |write_request "${d}@" 2>/dev/null || { mkdir -p "${d}DIR/req" "${d}DIR/resp" 2>/dev/null; write_request "${d}@" 2>/dev/null; } ||
        |  { echo "z2api: cannot write request (storage perm?)" >&2; exit 1; }
        |[ "${d}need_resp" = "1" ] || exit 0
        |# 待ち時間は 0.1 秒 x この回数 (既定 5 秒)。z2-ask のように**人が答えるまで**待つものだけが
        |# Z2API_WAIT を伸ばす。ここを一律に長くすると、アプリが止まっているときの誤動作
        |# (応答が来ない) にどのコマンドも延々と付き合うことになる。
        |wait_n="${d}{Z2API_WAIT:-50}"
        |spin=0
        |i=0
        |while [ ! -e "${d}resp" ]; do
        |  # 最初の 400 回 (約 0.3 秒) は組み込みの確認だけで待つ。sleep は 1 回で 0.16 秒かかる。
        |  if [ "${d}spin" -lt 400 ]; then spin=${d}((spin + 1)); continue; fi
        |  case "${d}wait_n" in
        |    forever)
        |      # 制限時間なしのマクロの完了待ち。長く待つ間は起こす回数を減らし、
        |      # アプリが起動し直して合言葉が変わったら、応答はもう来ないので待つのをやめる。
        |      if [ "${d}i" -ge 3000 ]; then
        |        sleep 1
        |        now_tok=''
        |        IFS= read -r now_tok 2>/dev/null < "${d}DIR/.token"
        |        [ "${d}now_tok" = "${d}tok" ] || break
        |        continue
        |      fi ;;
        |    *) [ "${d}i" -lt "${d}wait_n" ] || break ;;
        |  esac
        |  sleep 0.1; i=${d}((i + 1))
        |done
        |if [ ! -e "${d}resp" ]; then echo "z2api: timeout waiting for app" >&2; exit 1; fi
        |# 1 行目が "OK" / "ERR" だけなら速い形式 (2 行目以降が生の本文)、"OK <base64>" なら旧形式。
        |emit() {
        |  if [ "${d}first" != "${d}status" ]; then
        |    printf '%s\n' "${d}(printf '%s' "${d}{first#* }" | base64 -d 2>/dev/null)"
        |  else
        |    any=0
        |    while IFS= read -r line || [ -n "${d}line" ]; do printf '%s\n' "${d}line"; any=1; done
        |    [ "${d}any" = 1 ] || printf '\n'
        |  fi
        |}
        |{
        |  # 改行の無い最後の行でも read は値を入れたうえで失敗を返す。値は捨てない。
        |  IFS= read -r first || :
        |  status=${d}{first%% *}
        |  if [ "${d}status" = "OK" ]; then emit; rc=0; else emit >&2; rc=1; fi
        |} < "${d}resp"
        |# 消すのは裏で (待たない)。標準入出力を切り離さないと、${d}(z2api …) が rm の終わりまで待つ。
        |rm -f "${d}resp" </dev/null >/dev/null 2>&1 &
        |exit "${d}rc"
    """.trimMargin() + "\n"

    // ⚠ --copy は「通知のボタンでクリップボードへ入れる」ための唯一の道 (0.8.335)。裏で走った
    //   マクロが直に z2-clip set を呼んでも Android 10+ は黙って捨てる (前面のアプリしか書けない)
    //   ため、着信・SMS・通知をきっかけに動くマクロはこちらを使う。
    // 3 つ目の引数は通知の重さ: high (バナー) / low (静か。1.0.199) / 空 (標準)。後に書いたほうが勝つ。
    val notify = "#!/bin/sh\n" + m.notifyHelp + "\n" + helpCaseLong + """
        |level=""
        |name=""
        |copy=""
        |b1=""; b2=""; b3=""
        |while [ ${d}# -gt 0 ]; do
        |  case "${d}1" in
        |    -h|--high|--banner) level="high"; shift ;;
        |    -l|--low|--quiet) level="low"; shift ;;
        |    -n|--name) name="${d}2"; shift 2 || exit 1 ;;
        |    -c|--copy) copy="${d}2"; shift 2 || exit 1 ;;
        |    -b|--button)
        |      # 先着 3 つを採用し、4 つ目以降は黙って無視する (Android が 3 つしか出さないため)。
        |      if   [ -z "${d}b1" ]; then b1="${d}2"
        |      elif [ -z "${d}b2" ]; then b2="${d}2"
        |      elif [ -z "${d}b3" ]; then b3="${d}2"
        |      fi
        |      shift 2 || exit 1 ;;
        |    --) shift; break ;;
        |    *) break ;;
        |  esac
        |done
        |if [ ${d}# -ge 2 ]; then
        |  exec /usr/local/bin/z2api 0 notify "${d}1" "${d}2" "${d}level" "${d}name" "${d}copy" "${d}b1" "${d}b2" "${d}b3"
        |elif [ ${d}# -eq 1 ]; then
        |  exec /usr/local/bin/z2api 0 notify "${d}1" "" "${d}level" "${d}name" "${d}copy" "${d}b1" "${d}b2" "${d}b3"
        |else
        |  echo "${m.notifyUsage}" >&2; exit 1
        |fi
    """.trimMargin() + "\n"

    val toast = "#!/bin/sh\n" + m.toastHelp + "\n" + helpCaseLong + """
        |[ ${d}# -ge 1 ] || { echo "usage: z2-toast <message>" >&2; exit 1; }
        |exec /usr/local/bin/z2api 0 toast "${d}*"
    """.trimMargin() + "\n"

    val share = "#!/bin/sh\n" + m.shareHelp + "\n" + helpCaseLong + """
        |if [ "${d}1" = "--file" ]; then
        |  shift
        |  [ ${d}# -ge 1 ] && [ ${d}# -le 32 ] || { echo "usage: z2-share --file FILE [FILE ...] (max 32)" >&2; exit 1; }
        |  DIR=/storage/app/z2api
        |  mkdir -p "${d}DIR" || exit 1
        |  stage=${d}(mktemp -d "${d}DIR/share-XXXXXXXXXX") || exit 1
        |  # root で動く chroot では置き場が root の 700 になり、アプリから読めない。受付口の親は
        |  # アプリ専用領域なので、ここを開けても他のアプリからは届かない。
        |  chmod 777 "${d}stage" 2>/dev/null
        |  trap 'rm -rf "${d}stage"' 0
        |  trap 'exit 1' 1 2 15
        |  n=0; total=0
        |  for file do
        |    [ -f "${d}file" ] && [ -r "${d}file" ] || { echo "z2-share: unreadable file: ${d}file" >&2; exit 1; }
        |    remaining=${d}((536870912 - total + 1))
        |    head -c "${d}remaining" < "${d}file" > "${d}stage/${d}n" || exit 1
        |    bytes=${d}(wc -c < "${d}stage/${d}n")
        |    total=${d}((total + bytes))
        |    [ "${d}total" -le 536870912 ] || { echo "z2-share: files exceed 512 MiB" >&2; exit 1; }
        |    n=${d}((n + 1))
        |  done
        |  Z2API_WAIT=3000 /usr/local/bin/z2api 1 share-files "${d}{stage##*/}" "${d}@"
        |  exit ${d}?
        |fi
        |[ "${d}1" != "--" ] || shift
        |[ ${d}# -ge 1 ] || { echo "usage: z2-share <text>" >&2; exit 1; }
        |exec /usr/local/bin/z2api 0 share "${d}*"
    """.trimMargin() + "\n"

    val open = "#!/bin/sh\n" + m.openHelp + "\n" + helpCaseLong + """
        |[ ${d}# -ge 1 ] || { echo "usage: z2-open <url|path>" >&2; exit 1; }
        |exec /usr/local/bin/z2api 0 open "${d}1"
    """.trimMargin() + "\n"

    // z2-vnc (1.1.21): VNC の画面を新しいタブで開く (接続先の登録なし)。[Z2ApiBridge] の "vnc"。
    //   既定は 127.0.0.1:5901 (スマホの中の画面 :1)。100 未満の数は画面の番号。パスワードは端末なら聞く
    val vnc = "#!/bin/sh\n" + m.vncHelp + "\n" + helpCaseDash + """
        |host=127.0.0.1; port=5901; pw=; pwset=0; target=
        |while [ ${d}# -gt 0 ]; do
        |  case "${d}1" in
        |    --password) [ ${d}# -ge 2 ] || { echo "${m.vncUsage}" >&2; exit 2; }; pw=${d}2; pwset=1; shift 2 ;;
        |    --no-password) pw=; pwset=1; shift ;;
        |    --) shift; [ ${d}# -le 1 ] || { echo "${m.vncUsage}" >&2; exit 2; }; target=${d}{1:-}; break ;;
        |    -*) echo "${m.vncUsage}" >&2; exit 2 ;;
        |    *) [ -z "${d}target" ] || { echo "${m.vncUsage}" >&2; exit 2; }; target=${d}1; shift ;;
        |  esac
        |done
        |case "${d}target" in
        |  '') ;;
        |  *:*) h=${d}{target%:*}; port=${d}{target##*:}; h=${d}{h#\[}; h=${d}{h%]}; [ -z "${d}h" ] || host=${d}h ;;
        |  *[!0-9]*) host=${d}target ;;
        |  *) port=${d}target ;;
        |esac
        |case "${d}port" in ''|*[!0-9]*) echo "${m.vncBadPort}" >&2; exit 2 ;; esac
        |[ ${d}{#port} -le 5 ] || { echo "${m.vncBadPort}" >&2; exit 2; }
        |[ "${d}port" -ge 100 ] || port=${d}((5900 + port))
        |[ "${d}port" -ge 1 ] && [ "${d}port" -le 65535 ] || { echo "${m.vncBadPort}" >&2; exit 2; }
        |if [ "${d}pwset" = 0 ] && [ -t 0 ]; then
        |  printf '%s' "${m.vncPrompt}" >&2
        |  stty -echo 2>/dev/null; IFS= read -r pw; stty echo 2>/dev/null; echo >&2
        |fi
        |exec /usr/local/bin/z2api 1 vnc "${d}host" "${d}port" "${d}pw"
    """.trimMargin() + "\n"

    val file = "#!/bin/sh\n" + m.fileHelp + "\n" + helpCase + """
        |DIR=/storage/app/z2api
        |op=${d}{1:-}; [ ${d}# -eq 0 ] || shift
        |case "${d}op" in
        |  pick)
        |    [ ${d}# -le 1 ] || exit 2
        |    path=${d}(Z2API_WAIT=3100 /usr/local/bin/z2api 1 file pick "${d}{1:-*/*}") || exit ${d}?
        |    printf '%s/%s\n' "${d}HOME" "${d}path"
        |    ;;
        |  save)
        |    [ ${d}# -ge 1 ] && [ ${d}# -le 2 ] && [ -f "${d}1" ] && [ -r "${d}1" ] || exit 2
        |    mkdir -p "${d}DIR" || exit 1
        |    stage=${d}(mktemp -d "${d}DIR/file-XXXXXXXX") || exit 1
        |    chmod 777 "${d}stage" 2>/dev/null
        |    trap 'rm -rf "${d}stage"' EXIT
        |    trap 'exit 1' HUP INT TERM
        |    head -c 536870913 < "${d}1" > "${d}stage/data" || exit 1
        |    [ "${d}(wc -c < "${d}stage/data")" -le 536870912 ] || { echo 'z2-file: file exceeds 512 MiB' >&2; exit 1; }
        |    Z2API_WAIT=3100 /usr/local/bin/z2api 1 file save "${d}{stage##*/}" "${d}{1##*/}" "${d}{2:-application/octet-stream}"
        |    ;;
        |  *) echo 'z2-file pick [MIME] | save FILE [MIME]' >&2; exit 2 ;;
        |esac
    """.trimMargin() + "\n"

    // z2-view (0.8.628): 端末で書いた HTML をアプリの中で読む。文字・標準入力は page.txt で渡す (1.0.15)。⚠ 受け渡しは z2-share と同じ
    // /storage/app/z2api の下へ写してから名前だけを渡す (アプリ側に任意のパスを読ませない)。
    val view = "#!/bin/sh\n" + m.viewHelp + "\n" +
        "# --interactive FILE [TITLE]  HTML + JavaScript (offline). stdout: session ID\n" +
        "# --send ID TEXT / --receive ID  (UTF-8, 64 KiB)\n" +
        "# --show ID  bring that page back to the front; fails once it is closed\n" + helpCaseDash + """
        |target=${d}{Z2_VIEW_TARGET:-}; session=${d}{Z2_VIEW_SESSION:-}; controls=; kind=; pinch=; size=; hide=; mode=view
        |case ${d}1 in
        |  --send) [ "${d}#" = 3 ] || exit 2; exec /usr/local/bin/z2api 1 view-send "${d}2" "${d}3" ;;
        |  --show) [ "${d}#" = 2 ] || exit 2; exec /usr/local/bin/z2api 1 view-show "${d}2" ;;
        |  --receive) [ "${d}#" = 2 ] || exit 2; exec /usr/local/bin/z2api 1 view-receive "${d}2" ;;
        |esac
        |while [ ${d}# -gt 0 ]; do
        |  case ${d}1 in
        |    --edge) [ ${d}# -ge 2 ] || exit 1; target=${d}2; session=; shift 2 ;;
        |    --controls) [ ${d}# -ge 2 ] || exit 1; controls=${d}2; shift 2 ;;
        |    --text) kind=text; shift ;;
        |    --html) kind=html; shift ;;
        |    # 全画面で開くときだけ効く (パネルの項目は項目の view-pinch / view-text-size に従う)。値の範囲はアプリ側でも確かめる。
        |    --pinch) [ ${d}# -ge 2 ] && { [ "${d}2" = text ] || [ "${d}2" = page ]; } || { echo "${m.viewUsage}" >&2; exit 1; }; pinch=${d}2; shift 2 ;;
        |    --text-size) [ ${d}# -ge 2 ] || { echo "${m.viewUsage}" >&2; exit 1; }
        |      case ${d}2 in ''|*[!0-9]*) echo "${m.viewUsage}" >&2; exit 1 ;; esac
        |      [ "${d}2" -ge 50 ] && [ "${d}2" -le 300 ] || { echo 'z2-view: --text-size 50..300' >&2; exit 1; }
        |      size=${d}2; shift 2 ;;
        |    # 全画面のボタンは既定で出し、要らないものだけ消す。
        |    --no-refresh) hide=${d}{hide:+${d}hide,}refresh; shift ;;
        |    --interactive) mode=view-interactive; shift ;;
        |    --no-find) hide=${d}{hide:+${d}hide,}find; shift ;;
        |    --) shift; break ;;
        |    -) break ;;
        |    -*) echo "${m.viewUsage}" >&2; exit 1 ;;
        |    *) break ;;
        |  esac
        |done
        |if [ "${d}mode" = view-interactive ]; then
        |  [ -z "${d}target${d}session${d}controls${d}pinch${d}size${d}hide" ] && [ "${d}kind" != text ] || { echo 'z2-view: --interactive requires standalone HTML' >&2; exit 2; }
        |  kind=html
        |fi
        |# 何も渡さずにパイプされたら標準入力を読む (ls -l | z2-view)。
        |if [ ${d}# -eq 0 ] && [ ! -t 0 ]; then set -- -; fi
        |[ ${d}# -ge 1 ] && [ ${d}# -le 2 ] || { echo "${m.viewUsage}" >&2; exit 1; }
        |[ "${d}1" = - ] || { [ -f "${d}1" ] && [ -r "${d}1" ]; } || { echo "${m.viewUnreadable} ${d}1" >&2; exit 1; }
        |DIR=/storage/app/z2api
        |mkdir -p "${d}DIR" || exit 1
        |stage=${d}(mktemp -d "${d}DIR/view-XXXXXXXXXX") || exit 1
        |chmod 777 "${d}stage" 2>/dev/null
        |trap 'rm -rf "${d}stage"' 0
        |trap 'exit 1' 1 2 15
        |if [ "${d}1" = - ]; then head -c 4194305 > "${d}stage/in"; else head -c 4194305 < "${d}1" > "${d}stage/in"; fi || exit 1
        |[ "${d}(wc -c < "${d}stage/in")" -le 4194304 ] || { echo 'z2-view: page exceeds 4 MB' >&2; exit 1; }
        |if [ -z "${d}kind" ]; then
        |  case ${d}1 in
        |    *.html|*.htm|*.xhtml|*.HTML|*.HTM) kind=html ;;
        |    # 頁はタグで始まる。最初に見える文字が < でなければ、ただの文字として出す。
        |    *) [ "${d}(tr -d ' \t\r\n' < "${d}stage/in" | head -c 1)" = '<' ] && kind=html || kind=text ;;
        |  esac
        |fi
        |if [ "${d}kind" = text ]; then mv "${d}stage/in" "${d}stage/page.txt"; else mv "${d}stage/in" "${d}stage/page.html"; fi || exit 1
        |if [ -n "${d}controls" ]; then
        |  head -c 262145 < "${d}controls" > "${d}stage/controls.json" || exit 1
        |  [ "${d}(wc -c < "${d}stage/controls.json")" -le 262144 ] || { echo 'z2-view: controls exceed 256 KiB' >&2; exit 1; }
        |fi
        |out=${d}(Z2API_WAIT=5000 /usr/local/bin/z2api 1 "${d}mode" "${d}{stage##*/}" "${d}{2:-}" "${d}target" "${d}session" "${d}pinch" "${d}size" "${d}hide") || exit 1
        |[ -z "${d}out" ] || printf '%s\n' "${d}out"
    """.trimMargin() + "\n"

    // z2-qr encode (0.8.630): QR を作るのに qrencode を入れさせない。⭐ 符号化する道具
    // (ZXing) は QR ツール画面のためにもう APK に入っているので、端末からも同じものを呼ぶ。
    // 読むだけ・作るだけの道具のために `pacman -S` が要ると、タブ (distro) を作り直すたびに
    // 入れ直しになる。⚠ 受け渡しは z2-view と同じ /storage/app/z2api の下で、アプリへ渡すのは
    // 置き場の名前だけ (パスを受けると任意のファイルを読み書きさせる口になる)。
    // ⚠ 文字は**ファイルで渡す** — 改行や引用符を含む長い文字列を引数で運ぶと sh のクォートで事故る。
    val qr = "#!/bin/sh\n" + m.qrHelp + "\n" +
        "# link [list]                  schemes linked by you (QR tools > Link handling)\n" +
        "# link add SCHEME [COMMAND]    open in an app, or pass the text to COMMAND as Z2_QR_TEXT\n" +
        "# link remove SCHEME\n" + helpCase + """
        |# リンクの紐づけ (1.2.152)。QR ツールの画面と同じファイル。アプリは特定のサービスの名前を持たない。
        |if [ "${d}{1:-}" = link ]; then
        |  f=${d}HOME/.z2term/qr-links
        |  bad() { echo 'z2-qr link add SCHEME [COMMAND] | remove SCHEME | list' >&2; exit 2; }
        |  scheme() {
        |    s=${d}(printf '%s' "${d}1" | tr 'A-Z' 'a-z')
        |    case ${d}s in [a-z]*) ;; *) bad ;; esac
        |    case ${d}s in *[!a-z0-9+.-]*) bad ;; esac
        |    [ ${d}{#s} -le 32 ] || bad
        |    case ${d}s in http|https|tel|mailto|sms|smsto|mms|mmsto|wifi|matmsg|mecard|begin|javascript|vbscript|file|content|data|about|blob|intent|android-app|jar|z2term|ssh)
        |      echo "z2-qr: ${d}s is handled by z2term itself" >&2; exit 2 ;;
        |    esac
        |  }
        |  keep() { [ -f "${d}f" ] && awk -v s="${d}1" 'tolower(${d}1) != s' "${d}f"; return 0; }
        |  case ${d}{2:-list} in
        |    list) [ ${d}# -le 2 ] || bad; [ -f "${d}f" ] && grep -v '^[[:space:]]*#' "${d}f" | grep -v '^[[:space:]]*${d}'; exit 0 ;;
        |    add)
        |      [ ${d}# -ge 3 ] || bad
        |      scheme "${d}3"; shift 3; cmd=${d}*
        |      case ${d}cmd in *'
        |'*) bad ;; esac
        |      mkdir -p "${d}HOME/.z2term" || exit 1
        |      tmp=${d}f.tmp.${d}${d}
        |      { [ -f "${d}f" ] || echo '# z2term QR links (z2-qr link --help)'; keep "${d}s"
        |        if [ -n "${d}cmd" ]; then printf '%s %s\n' "${d}s" "${d}cmd"; else printf '%s\n' "${d}s"; fi; } > "${d}tmp" &&
        |        mv "${d}tmp" "${d}f" ;;
        |    remove)
        |      [ ${d}# = 3 ] || bad
        |      scheme "${d}3"
        |      [ -f "${d}f" ] || exit 0
        |      tmp=${d}f.tmp.${d}${d}
        |      keep "${d}s" > "${d}tmp" && mv "${d}tmp" "${d}f" ;;
        |    *) bad ;;
        |  esac
        |  exit
        |fi
        |if [ "${d}{1:-}" = encode ]; then
        |  shift
        |  out=""; target=600; margin=4; blocks=0
        |  while getopts "o:p:m:t" opt; do
        |    case "${d}opt" in
        |      o) out=${d}OPTARG ;;
        |      p) target=${d}OPTARG ;;
        |      m) margin=${d}OPTARG ;;
        |      t) blocks=1 ;;
        |      *) echo "${m.qrUsage}" >&2; exit 1 ;;
        |    esac
        |  done
        |  shift ${d}((OPTIND - 1))
        |  case "${d}target" in ''|*[!0-9]*) echo "${m.qrUsage}" >&2; exit 1 ;; esac
        |  case "${d}margin" in ''|*[!0-9]*) echo "${m.qrUsage}" >&2; exit 1 ;; esac
        |  if [ ${d}# -ge 1 ]; then text="${d}*"; else text=${d}(head -c 2000); fi
        |  [ -n "${d}text" ] || { echo "${m.qrUsage}" >&2; exit 1; }
        |  DIR=/storage/app/z2api
        |  mkdir -p "${d}DIR" || exit 1
        |  stage=${d}(mktemp -d "${d}DIR/qr-XXXXXXXXXX") || exit 1
        |  chmod 777 "${d}stage" 2>/dev/null
        |  trap 'rm -rf "${d}stage"' 0
        |  trap 'exit 1' 1 2 15
        |  printf '%s' "${d}text" > "${d}stage/text.txt" || exit 1
        |  if [ "${d}blocks" = 1 ]; then mode=matrix; else mode=png; fi
        |  Z2API_WAIT=100 /usr/local/bin/z2api 1 qr-encode \
        |    "${d}{stage##*/}" "${d}target" "${d}margin" "${d}mode" >/dev/null || exit 1
        |  if [ "${d}blocks" = 1 ]; then
        |    [ -s "${d}stage/qr.txt" ] || { echo "${m.qrEncodeFailed}" >&2; exit 1; }
        |    # 升目を半分ブロック (U+2580) で描く。1 行に上下 2 段ぶん入るので、文字の縦横比が
        |    # 1:2 の端末で正方形に見える。⚠ 明暗は毎回自分で指定する — テーマ任せにすると
        |    # 白地・黒地が入れ替わった瞬間にカメラが読めなくなる。
        |    LC_ALL=C awk '{ r[NR] = ${d}0 }
        |      END {
        |        for (y = 1; y <= NR; y += 2) {
        |          top = r[y]; bot = (y + 1 <= NR) ? r[y + 1] : ""
        |          line = ""
        |          for (x = 1; x <= length(top); x++) {
        |            t = substr(top, x, 1)
        |            b = (bot == "") ? "0" : substr(bot, x, 1)
        |            line = line sprintf("%c[%d;%dm\342\226\200", 27, (t == "1") ? 30 : 37, (b == "1") ? 40 : 47)
        |          }
        |          printf "%s%c[0m\n", line, 27
        |        }
        |      }' "${d}stage/qr.txt"
        |    exit 0
        |  fi
        |  [ -s "${d}stage/qr.png" ] || { echo "${m.qrEncodeFailed}" >&2; exit 1; }
        |  [ -n "${d}out" ] || out=${d}HOME/.z2term/qr/qr.png
        |  mkdir -p "${d}(dirname "${d}out")" 2>/dev/null || true
        |  cp "${d}stage/qr.png" "${d}out" || exit 1
        |  printf '%s\n' "${d}out"
        |  exit 0
        |fi
        |[ ${d}# -eq 0 ] || { echo "${m.qrUsage}" >&2; exit 1; }
        |exec /usr/local/bin/z2api 0 qr
    """.trimMargin() + "\n"

    val clip = "#!/bin/sh\n" + m.clipHelp + "\n" + helpCase + """
        |case "${d}1" in
        |  get) exec /usr/local/bin/z2api 1 clip-get ;;
        |  set)
        |    shift
        |    if [ ${d}# -ge 1 ]; then text="${d}*"; else text="${d}(cat)"; fi
        |    exec /usr/local/bin/z2api 0 clip-set "${d}text" ;;
        |  *) echo "usage: z2-clip get | z2-clip set [text]" >&2; exit 1 ;;
        |esac
    """.trimMargin() + "\n"

    val battery = "#!/bin/sh\n" + m.batteryHelp + "\n" + helpCase + """
        |exec /usr/local/bin/z2api 1 battery
    """.trimMargin() + "\n"

    val usage = "#!/bin/sh\n" + m.usageHelp + "\n" + helpCase + """
        |exec /usr/local/bin/z2api 1 usage "${d}@"
    """.trimMargin() + "\n"

    val vibrate = "#!/bin/sh\n" + m.vibrateHelp + "\n" + helpCase + """
        |exec /usr/local/bin/z2api 0 vibrate "${d}{1:-200}"
    """.trimMargin() + "\n"

    val say = "#!/bin/sh\n" + m.sayHelp + "\n" + helpCaseLong + """
        |if [ ${d}# -ge 1 ]; then text="${d}*"; else text="${d}(cat)"; fi
        |[ -n "${d}text" ] || { echo "usage: z2-say <text>" >&2; exit 1; }
        |exec /usr/local/bin/z2api 0 say "${d}text"
    """.trimMargin() + "\n"

    // z2-edit (1.0.67): 文字ファイルをアプリの編集画面で書き換える。⚠ 受け渡しは z2-view と同じ
    // /storage/app/z2api の下へ写して名前だけを渡す (アプリに任意のパスを読み書きさせない)。
    // アプリは置き場の text.txt を書き換えて saved / closed の印を置くだけで、元のファイルへ
    // 書き戻すのはここ (cat > で書くので、ファイルの持ち主・権限・リンクはそのまま)。
    val edit = "#!/bin/sh\n" + m.editHelp + "\n" + helpCaseLong + """
        |[ ${d}# -eq 1 ] && [ -n "${d}1" ] || { echo "usage: z2-edit <file>" >&2; exit 1; }
        |f=${d}1
        |[ ! -e "${d}f" ] || { [ -f "${d}f" ] && [ -r "${d}f" ]; } || { echo "z2-edit: not a readable file: ${d}f" >&2; exit 1; }
        |DIR=/storage/app/z2api
        |mkdir -p "${d}DIR" || exit 1
        |stage=${d}(mktemp -d "${d}DIR/edit-XXXXXXXXXX") || exit 1
        |chmod 777 "${d}stage" 2>/dev/null
        |trap 'rm -rf "${d}stage"' 0
        |trap 'exit 1' 1 2 15
        |if [ -e "${d}f" ]; then head -c 1048577 < "${d}f" > "${d}stage/text.txt" || exit 1; else : > "${d}stage/text.txt"; fi
        |[ "${d}(wc -c < "${d}stage/text.txt")" -le 1048576 ] || { echo 'z2-edit: file exceeds 1 MiB' >&2; exit 1; }
        |chmod 666 "${d}stage/text.txt" 2>/dev/null
        |/usr/local/bin/z2api 1 edit "${d}{stage##*/}" "${d}f" >/dev/null || exit 1
        |# 閉じるまで待つ。保存されるたびに元のファイルへ書き戻す。
        |while :; do
        |  if [ -e "${d}stage/saved" ]; then
        |    rm -f "${d}stage/saved"
        |    cat "${d}stage/text.txt" > "${d}f" || echo "z2-edit: could not write ${d}f" >&2
        |  fi
        |  [ -e "${d}stage/closed" ] && [ ! -e "${d}stage/saved" ] && break
        |  sleep 0.5
        |done
    """.trimMargin() + "\n"

    val torch = "#!/bin/sh\n" + m.torchHelp + "\n" + helpCase + """
        |exec /usr/local/bin/z2api 1 torch "${d}{1:-toggle}"
    """.trimMargin() + "\n"

    // 囲んだところだけを撮る。撮る前にパネルと取っ手を隠すのはアプリ側 (RegionShot) の仕事。
    val shot = "#!/bin/sh\n" + m.shotHelp + "\n" + helpCase + """
        |exec /usr/local/bin/z2api 1 shot "${d}{1:-free}"
    """.trimMargin() + "\n"

    // 保存したファイルを -o の場所へ移す共通の部分。アプリには保存先を渡さない (任意のパスへ書かせない)。
    // ⚠ 移せなかったときも録ったものは失わず、元の場所を出して終了コード 1 にする。
    val deliver = """
        |deliver() {
        |  if [ -z "${d}out" ]; then printf '%s\n' "${d}1"; return 0; fi
        |  [ ! -d "${d}out" ] || out="${d}{out%/}/${d}{1##*/}"
        |  if cp -- "${d}1" "${d}out"; then rm -f -- "${d}1"; printf '%s\n' "${d}out"; return 0; fi
        |  printf '%s\n' "${d}1"; return 1
        |}
    """.trimMargin() + "\n"

    // z2-rec (1.2.131): 画面の録画。始めるときの待ちは、アプリ側の許可待ち (120 秒) より長く取る。
    val rec = "#!/bin/sh\n" + m.recHelp + "\n" + helpCase + deliver + """
        |usage() { echo "${m.recUsage}" >&2; exit 1; }
        |op="${d}{1:-status}"
        |[ ${d}# -eq 0 ] || shift
        |out=""; audio=none; secs=""
        |while [ ${d}# -gt 0 ]; do
        |  [ ${d}# -ge 2 ] || usage
        |  case "${d}op ${d}1" in
        |    "start -a") audio="${d}2" ;;
        |    "start -t") secs="${d}2" ;;
        |    "stop -o") out="${d}2" ;;
        |    *) usage ;;
        |  esac
        |  shift 2
        |done
        |case "${d}op" in
        |  start) Z2API_WAIT=1350 /usr/local/bin/z2api 1 rec start "${d}audio" "${d}secs" >/dev/null ;;
        |  stop)
        |    p=${d}(Z2API_WAIT=350 /usr/local/bin/z2api 1 rec stop) || exit 1
        |    deliver "${d}p" ;;
        |  status) exec /usr/local/bin/z2api 1 rec status ;;
        |  *) usage ;;
        |esac
    """.trimMargin() + "\n"

    val media = "#!/bin/sh\n" + m.mediaHelp + "\n" + helpCase + """
        |exec /usr/local/bin/z2api 0 media "${d}{1:-playpause}"
    """.trimMargin() + "\n"

    val volume = "#!/bin/sh\n" + m.volumeHelp + "\n" + helpCase + """
        |[ ${d}# -ge 1 ] || { echo "usage: z2-volume up|down|mute|unmute|N|N%" >&2; exit 1; }
        |exec /usr/local/bin/z2api 1 volume "${d}1"
    """.trimMargin() + "\n"

    val intent = "#!/bin/sh\n" + m.intentHelp + "\n" + helpCase + """
        |[ ${d}# -ge 1 ] || { echo "usage: z2-intent [-a ACTION] [-d URI] [-p PKG] [-n PKG/CLS] [-c CATEGORY] ..." >&2; exit 1; }
        |exec /usr/local/bin/z2api 1 intent "${d}@"
    """.trimMargin() + "\n"

    val sensor = "#!/bin/sh\n" + m.sensorHelp + "\n" + helpCase + """
        |exec /usr/local/bin/z2api 1 sensor "${d}{1:-light}"
    """.trimMargin() + "\n"

    // z2-ask: 通知の返信欄で人に聞いて、答えを標準出力へ返す。応答待ちだけが長い (人が入力する)
    // ので、この 1 本だけ Z2API_WAIT を伸ばす。既定 5 分は「通知に気付いて答えるまで」の実感値で、
    // -t で変えられる。答えずに通知を消したらブリッジが ERR を返す = 非ゼロ終了なので、
    // `ans=$(z2-ask ...) || 諦める` が書ける (待ちっぱなしで固まらない)。
    val ask = "#!/bin/sh\n" + m.askHelp + "\n" + helpCaseLong + """
        |secs=300
        |hint=""
        |preset=""
        |while [ ${d}# -gt 0 ]; do
        |  case "${d}1" in
        |    -t|--timeout) secs="${d}2"; shift 2 || exit 1 ;;
        |    -H|--hint)    hint="${d}2"; shift 2 || exit 1 ;;
        |    -d|--default) preset="${d}2"; shift 2 || exit 1 ;;
        |    --) shift; break ;;
        |    *) break ;;
        |  esac
        |done
        |[ ${d}# -ge 1 ] || { echo "${m.askUsage}" >&2; exit 1; }
        |case "${d}secs" in *[!0-9]*|"") echo "${m.askUsage}" >&2; exit 1 ;; esac
        |[ "${d}secs" -gt 0 ] || { echo "${m.askUsage}" >&2; exit 1; }
        |Z2API_WAIT=${d}((secs*10)) exec /usr/local/bin/z2api 1 ask "${d}*" "${d}hint" "${d}preset"
    """.trimMargin() + "\n"

    // z2-listen (1.0.59): 話した内容を端末の中だけで文字にして返す。応答の先頭の語が結果
    // (0 / 1 / 2・[com.zerotoship.z2term.service.SpeechListen] 参照) で、それをそのまま終了コードにする。
    // z2api 自体が失敗した (アプリが応えない) ときも「使えない」の 2。待ちはアプリ側の上限 (90 秒) より長く。
    val listen = "#!/bin/sh\n" + m.listenHelp + "\n" + helpCaseDash + """
        |words=""
        |lang=""
        |while [ ${d}# -gt 0 ]; do
        |  case "${d}1" in
        |    -w|--words) words="${d}2"; shift 2 || exit 2 ;;
        |    -l|--lang)  lang="${d}2"; shift 2 || exit 2 ;;
        |    *) echo "${m.listenUsage}" >&2; exit 2 ;;
        |  esac
        |done
        |[ ! -t 2 ] || echo "${m.listenPrompt}" >&2
        |r=${d}(Z2API_WAIT=1000 /usr/local/bin/z2api 1 listen "${d}words" "${d}lang") || exit 2
        |code=${d}{r%% *}
        |text=${d}{r#"${d}code"}
        |text=${d}{text# }
        |case "${d}code" in
        |  0) printf '%s\n' "${d}text"; exit 0 ;;
        |  1) [ -z "${d}text" ] || printf '%s\n' "${d}text" >&2; exit 1 ;;
        |  *) [ -z "${d}text" ] || printf '%s\n' "${d}text" >&2; exit 2 ;;
        |esac
    """.trimMargin() + "\n"

    val noti = "#!/bin/sh\n" + m.notiHelp + "\n" + helpCase + """
        |case "${d}{1:-list}" in
        |  list) exec /usr/local/bin/z2api 1 noti list ;;
        |  trace) exec /usr/local/bin/z2api 1 noti "${d}@" ;;
        |  *) echo "${m.notiUsage}" >&2; exit 1 ;;
        |esac
    """.trimMargin() + "\n"

    val state = "#!/bin/sh\n" + m.stateHelp + "\n" + helpCase + """
        |exec /usr/local/bin/z2api 1 state "${d}1"
    """.trimMargin() + "\n"

    // OS の自動画面消灯を期限つきで止める。⚠ ツールバーの 🔅 (アプリを開いている間だけ) とは別物。
    // 相対時間 (1h / 30m / 90s) の秒への変換だけここで行い、あとはアプリ側 (ScreenTimeout) が持つ
    // — z2-alarm in と同じ分担。時間を必須にしているのは、期限の無い「消灯しない」を作らないため。
    val screen = "#!/bin/sh\n" + m.screenHelp + "\n" + helpCase + """
        |usage() {
        |  echo "${m.screenUsage}" >&2
        |  exit 1
        |}
        |case "${d}{1:-status}" in
        |  wake) [ ${d}# -eq 1 ] || usage; exec /usr/local/bin/z2api 1 screen wake ;;
        |  status) exec /usr/local/bin/z2api 1 screen status ;;
        |  keepon)
        |    [ ${d}# -ge 2 ] || usage
        |    case "${d}2" in
        |      off|0) exec /usr/local/bin/z2api 1 screen off ;;
        |    esac
        |    spec="${d}2"
        |    num=${d}{spec%[smh]}
        |    # 先頭 0 を落とす ("05" を 8 進数と解釈する ${d}(()) 実装があるため。z2-alarm in と同じ)
        |    num=${d}(printf '%s' "${d}num" | sed 's/^0*//')
        |    [ -n "${d}num" ] || num=0
        |    case "${d}spec" in
        |      *h) secs=${d}((num*3600)) ;;
        |      *m) secs=${d}((num*60)) ;;
        |      *s|*[0-9]) secs=${d}num ;;
        |      *) usage ;;
        |    esac
        |    [ "${d}secs" -gt 0 ] 2>/dev/null || usage
        |    exec /usr/local/bin/z2api 1 screen keepon "${d}secs" ;;
        |  off) exec /usr/local/bin/z2api 1 screen off ;;
        |  *) usage ;;
        |esac
    """.trimMargin() + "\n"

    // クイック設定タイル (枠数は manifest 固定)。割り当てるのは「マクロのファイル名」か「そのまま走らせる
    // コマンド」で、どちらかはアプリ側 (TileStore.scriptFor) が名前で判別する — 打つ側に
    // 「これはマクロかコマンドか」を選ばせない。-l/--label は先に読み切ってから残りをコマンドにする。
    val tile = "#!/bin/sh\n" + m.tileHelp + "\n" + helpCase + """
        |usage() {
        |  echo "${m.tileUsage}" >&2
        |  exit 1
        |}
        |sub="${d}{1:-list}"
        |case "${d}sub" in
        |  list) exec /usr/local/bin/z2api 1 tile list ;;
        |  clear)
        |    [ ${d}# -ge 2 ] || usage
        |    exec /usr/local/bin/z2api 1 tile clear "${d}2" ;;
        |  # 割り当て済みの枠を「クイック設定に追加しますか」と OS に聞かせる (set の直後にも
        |  # 自動で 1 回聞くが、裏で走るマクロからの登録や 2 枠まとめての登録では出ないため)。
        |  add)
        |    [ ${d}# -ge 2 ] || usage
        |    exec /usr/local/bin/z2api 1 tile add "${d}2" ;;
        |  set)
        |    shift
        |    [ ${d}# -ge 2 ] || usage
        |    n="${d}1"; shift
        |    # -l/--label は**どこに書かれていても**拾う。表示名はコマンドの後ろに足したくなるので
        |    # (`z2-tile set 2 'z2-screen keepon 1h' -l 消灯しない`)、頭だけ見る作りにしない。
        |    # --off から後ろは「切るときのコマンド」。⚠ 引数を 2 つ並べるだけの形にはできない
        |    # (`z2-tile set 1 ls -la` が「入=ls / 切=-la」に化ける)。区切りを明示させる。
        |    label=""; cmd=""; off=""; icon=""; seen_off=0
        |    while [ ${d}# -gt 0 ]; do
        |      case "${d}1" in
        |        -l|--label) label="${d}2"; shift 2 2>/dev/null || usage ;;
        |        # -i/--icon も -l と同じくどこに書かれていても拾う。名前は z2-icon の一覧から。
        |        -i|--icon) icon="${d}2"; shift 2 2>/dev/null || usage ;;
        |        --off) seen_off=1; shift ;;
        |        *)
        |          if [ "${d}seen_off" = 1 ]; then
        |            if [ -z "${d}off" ]; then off="${d}1"; else off="${d}off ${d}1"; fi
        |          else
        |            if [ -z "${d}cmd" ]; then cmd="${d}1"; else cmd="${d}cmd ${d}1"; fi
        |          fi
        |          shift ;;
        |      esac
        |    done
        |    [ -n "${d}cmd" ] || usage
        |    # --off と書いたのに中身が無いのは打ち間違い。空で通すと「押しても切れないトグル」になる。
        |    [ "${d}seen_off" = 0 ] || [ -n "${d}off" ] || usage
        |    # ⚠ マクロ名らしいのに置き場に無いものは**ここで弾く** (z2-when の綴り検査と同じ思想)。
        |    # 通してしまうとコマンド扱いで PATH から探され、見つからず「押しても無反応」になる。
        |    # 失敗は tile/run.log にしか出ないので、外からは正しい割り当てと区別が付かない。
        |    check_macro() {
        |      first="${d}{1%% *}"
        |      case "${d}first" in
        |        */*) return 0 ;;                     # パス指定は素直にコマンドとして扱う
        |        *.sh)
        |          [ -f "${d}HOME/.z2term/macros/${d}first" ] ||
        |            { echo "${m.tileNoSuchMacro} ${d}first" >&2; exit 1; } ;;
        |      esac
        |    }
        |    check_macro "${d}cmd"
        |    [ -z "${d}off" ] || check_macro "${d}off"
        |    exec /usr/local/bin/z2api 1 tile set "${d}n" "${d}cmd" "${d}label" "${d}off" "${d}icon" ;;
        |  *) usage ;;
        |esac
    """.trimMargin() + "\n"

    // アプリ自身の入れ替え (0.8.371)。⚠ **待ちを伸ばす** — 既定の 5 秒は「アプリが止まっている
    // ときに延々と付き合わない」ための値で、20MB のダウンロードはその何倍もかかる。z2-ask と同じく、
    // 本当に長い相手だけが Z2API_WAIT を伸ばす。
    // ⚠ 問い合わせの前に 1 行出す。黙って数十秒待たせると「打ったのに何も起きない」に見える。
    val update = "#!/bin/sh\n" + m.updateHelp + "\n" + helpCase + """
        |sub="run"
        |keep=0
        |dir=""
        |apk=""
        |while [ ${d}# -gt 0 ]; do
        |  case "${d}1" in
        |    --check) sub="check"; shift ;;
        |    --keep) keep=1; shift ;;
        |    --dir) [ ${d}# -ge 2 ] || { echo "${m.updateUsage}" >&2; exit 1; }
        |           dir="${d}2"; shift 2 ;;
        |    # --apk <ファイル> (1.1.3): 手元の z2term の .apk を入れ替えの確認画面まで出す (ssh からの cmd package は今の Android では断られる)。
        |    # ⚠ 受け渡しは z2-view と同じ /storage/app/z2api の下へ写して名前だけを渡す。同じパッケージ・同じ署名かはアプリ側で確かめる
        |    --apk) [ ${d}# -ge 2 ] || { echo "${m.updateUsage}" >&2; exit 1; }
        |           apk="${d}2"; shift 2 ;;
        |    *) echo "${m.updateUsage}" >&2; exit 1 ;;
        |  esac
        |done
        |if [ -n "${d}apk" ]; then
        |  [ -f "${d}apk" ] && [ -r "${d}apk" ] || { echo "${m.updateApkUnreadable} ${d}apk" >&2; exit 1; }
        |  DIR=/storage/app/z2api
        |  mkdir -p "${d}DIR" || exit 1
        |  stage=${d}(mktemp -d "${d}DIR/apk-XXXXXXXXXX") || exit 1
        |  chmod 777 "${d}stage" 2>/dev/null
        |  trap 'rm -rf "${d}stage"' 0
        |  trap 'exit 1' 1 2 15
        |  cp "${d}apk" "${d}stage/z2term.apk" || exit 1
        |  Z2API_WAIT=3000
        |  export Z2API_WAIT
        |  /usr/local/bin/z2api 1 update apk "${d}{stage##*/}"
        |  exit ${d}?
        |fi
        |echo "${m.updateChecking}" >&2
        |Z2API_WAIT=3000
        |export Z2API_WAIT
        |exec /usr/local/bin/z2api 1 update "${d}sub" "${d}keep" "${d}dir"
    """.trimMargin() + "\n"

    // ステータスバー / タイルのアイコンをドット絵で差し替える。⚠ 絵は base64 にしてから渡す —
    // 改行を含む数百バイトをそのまま引数に載せると、リクエストファイルの「1 行 = 1 引数」が壊れる。
    // 中身の検査 (大きさ・塗りの有無) はアプリ側 (IconStore.parse) の 1 か所だけに置き、
    // ここでは「どこから読むか」しか決めない。
    val icon = "#!/bin/sh\n" + m.iconHelp + "\n" + helpCase + """
        |usage() {
        |  echo "${m.iconUsage}" >&2
        |  exit 1
        |}
        |# ファイル (または標準入力) を base64 にして ${d}data へ入れる。
        |read_art() {
        |  if [ "${d}1" = "-" ]; then
        |    data=${d}(base64 | tr -d '\n')
        |  else
        |    [ -f "${d}1" ] || { echo "z2-icon: ${m.iconNoSuchFile} ${d}1" >&2; exit 1; }
        |    data=${d}(base64 < "${d}1" | tr -d '\n')
        |  fi
        |}
# 端末の桁数。⚠ **プレビューを畳むかどうかにしか使わない** — 48 の絵を狭い画面に合わせて
        |# 畳むと、せっかく均した斜めが元の階段に戻って見える。測れないときは 0 (アプリ側で既定)。
        |cols=0
        |if [ -t 0 ] && [ -t 1 ]; then
        |  cols=${d}(stty size 2>/dev/null | cut -d' ' -f2)
        |  case "${d}cols" in ''|*[!0-9]*) cols=0 ;; esac
        |fi
        |sub="${d}{1:-list}"
        |case "${d}sub" in
        |  list)
        |    # -p は絵つき。名前だけでは形を思い出せないときに使う。
        |    case "${d}{2:-}" in
        |      -p|--preview) exec /usr/local/bin/z2api 1 icon list-preview "${d}cols" ;;
        |    esac
        |    exec /usr/local/bin/z2api 1 icon list ;;
        |  save)
        |    [ ${d}# -ge 3 ] || usage
        |    exec /usr/local/bin/z2api 1 icon save "${d}2" "${d}3" "${d}cols" ;;
        |  forget)
        |    [ ${d}# -ge 2 ] || usage
        |    exec /usr/local/bin/z2api 1 icon forget "${d}2" ;;
        |  show)
        |    [ ${d}# -ge 2 ] || usage
        |    exec /usr/local/bin/z2api 1 icon show "${d}2" "${d}cols" ;;
        |  clear)
        |    [ ${d}# -ge 2 ] || usage
        |    exec /usr/local/bin/z2api 1 icon clear "${d}2" ;;
        |  auto)
        |    [ ${d}# -ge 2 ] || usage
        |    exec /usr/local/bin/z2api 1 icon auto "${d}2" ;;
        |  grid)
        |    # 引数なしは今の値を出すだけ。⚠ 空文字を渡して「設定した」ことにしない。
        |    if [ ${d}# -ge 2 ]; then
        |      exec /usr/local/bin/z2api 1 icon grid "${d}2"
        |    fi
        |    exec /usr/local/bin/z2api 1 icon grid ;;
        |  scale)
        |    [ ${d}# -ge 3 ] || usage
        |    exec /usr/local/bin/z2api 1 icon scale "${d}2" "${d}3" "${d}cols" ;;
        |  set)
        |    [ ${d}# -ge 2 ] || usage
        |    read_art "${d}{3:--}"
        |    exec /usr/local/bin/z2api 1 icon set "${d}2" "${d}data" "${d}cols" ;;
        |  sample)
        |    shift
        |    # 引数の数で読み分ける: 無し=一覧 / 1 つ=その絵を表示 / 2 つ=対象へ入れる。
        |    case ${d}# in
        |      0) exec /usr/local/bin/z2api 1 icon samples ;;
        |      1) exec /usr/local/bin/z2api 1 icon sample-show "${d}1" "${d}cols" ;;
        |      *) exec /usr/local/bin/z2api 1 icon sample "${d}1" "${d}2" "${d}cols" ;;
        |    esac ;;
        |  pick)
        |    [ ${d}# -ge 2 ] || usage
        |    /usr/local/bin/z2api 1 icon samples || exit 1
        |    printf '%s' "${m.iconPickPrompt}"
        |    # ⚠ 端末から読む。read が失敗する (パイプで繋がれている等) 場合は選びようが無いので
        |    # 中止する — 入力を待たずに既定を入れてしまうと、押した覚えの無い絵が入る。
        |    read -r choice || { echo ""; echo "${m.iconPickCancelled}"; exit 1; }
        |    [ -n "${d}choice" ] || { echo "${m.iconPickCancelled}"; exit 0; }
        |    exec /usr/local/bin/z2api 1 icon sample "${d}2" "${d}choice" "${d}cols" ;;
        |  edit)
        |    [ ${d}# -ge 2 ] || usage
        |    # ${d}EDITOR が無い端末でも「開いて描く」が使えるように、よくあるものから探す。
        |    ed="${d}{EDITOR:-}"
        |    if [ -z "${d}ed" ]; then
        |      for c in nano vim vi; do
        |        command -v "${d}c" >/dev/null 2>&1 && { ed="${d}c"; break; }
        |      done
        |    fi
        |    [ -n "${d}ed" ] || { echo "z2-icon: ${m.iconNoEditor}" >&2; exit 1; }
        |    tmp=${d}(mktemp 2>/dev/null || echo "/tmp/z2-icon.${d}${d}")
        |    # いまの絵 (未設定なら空のマス目) を出してから開く。白紙から桁を数えさせない。
        |    /usr/local/bin/z2api 1 icon get "${d}2" > "${d}tmp" || { rm -f "${d}tmp"; exit 1; }
        |    before=${d}(cat "${d}tmp")
        |    # ⚠ ${d}ed はクォートしない。EDITOR には "code -w" のように**引数付き**が入ることがあり、
        |    # 括ると全体が 1 つのコマンド名として探されて必ず失敗する。
        |    ${d}ed "${d}tmp" || { rm -f "${d}tmp"; exit 1; }
        |    after=${d}(cat "${d}tmp")
        |    # 触らずに閉じたときに反映まで走らせない (エディタを開き間違えただけのことがある)。
        |    if [ "${d}before" = "${d}after" ]; then
        |      rm -f "${d}tmp"; echo "${m.iconEditUnchanged}"; exit 0
        |    fi
        |    read_art "${d}tmp"
        |    rm -f "${d}tmp"
        |    exec /usr/local/bin/z2api 1 icon set "${d}2" "${d}data" "${d}cols" ;;
        |  *) usage ;;
        |esac
    """.trimMargin() + "\n"

    val alarm = "#!/bin/sh\n" + m.alarmHelp + "\n" + helpCase + """
        |usage() {
        |  echo "usage: z2-alarm at HH:MM[:SS] [name] | daily HH:MM[:SS] [name] | in <N[s|m|h]> [name] | list | cancel <id|name|all>" >&2
        |  exit 1
        |}
        |# "HH:MM[:SS]" を hour/minute/second に割る。数値化はアプリ側 (10進で解釈) に任せるので、
        |# ここでは形だけ見る (sh の $(()) は先頭 0 を 8 進と誤解する実装があるため触らない)。
        |split_hm() {
        |  case "${d}1" in
        |    *:*:*:*) usage ;;
        |    [0-9]*:[0-9]*:[0-9]*)
        |      hour=${d}{1%%:*}; rest=${d}{1#*:}; minute=${d}{rest%%:*}; second=${d}{rest#*:} ;;
        |    [0-9]*:[0-9]*)
        |      hour=${d}{1%%:*}; minute=${d}{1##*:}; second=0 ;;
        |    *) usage ;;
        |  esac
        |}
        |case "${d}1" in
        |  at)
        |    [ ${d}# -ge 2 ] || usage
        |    split_hm "${d}2"
        |    exec /usr/local/bin/z2api 1 alarm once "${d}hour" "${d}minute" "${d}3" "${d}second" ;;
        |  daily)
        |    [ ${d}# -ge 2 ] || usage
        |    split_hm "${d}2"
        |    exec /usr/local/bin/z2api 1 alarm daily "${d}hour" "${d}minute" "${d}3" "${d}second" ;;
        |  in)
        |    [ ${d}# -ge 2 ] || usage
        |    spec="${d}2"
        |    num=${d}{spec%[smh]}
        |    # 先頭 0 を落とす ("05" を 8 進数と解釈する $(()) 実装があるため)
        |    num=${d}(printf '%s' "${d}num" | sed 's/^0*//')
        |    [ -n "${d}num" ] || num=0
        |    case "${d}spec" in
        |      *h) secs=${d}((num*3600)) ;;
        |      *m) secs=${d}((num*60)) ;;
        |      *s|*[0-9]) secs=${d}num ;;
        |      *) usage ;;
        |    esac
        |    [ "${d}secs" -gt 0 ] 2>/dev/null || usage
        |    now=${d}(date +%s) || { echo "${m.alarmNoDate}" >&2; exit 1; }
        |    # ⚠ ミリ秒は掛け算せず 000 を継ぎ足す。Android の sh は 32 ビット演算で、掛けると桁あふれする。
        |    exec /usr/local/bin/z2api 1 alarm at "${d}((now+secs))000" "${d}3" ;;
        |  list)   exec /usr/local/bin/z2api 1 alarm list ;;
        |  cancel)
        |    [ ${d}# -ge 2 ] || usage
        |    exec /usr/local/bin/z2api 1 alarm cancel "${d}2" ;;
        |  *) usage ;;
        |esac
    """.trimMargin() + "\n"

    // アプリ自身のタブを操る (A1)。他の z2-* が「Android を叩く」のに対し、これだけは内側を触る。
    // send は既定で「入れるだけ・実行しない」。実行させたいときだけ --enter を明示する
    // (共有の受け取りと同じ約束で、他のタブが勝手に走り出す状態を作らない)。
    val session = "#!/bin/sh\n" + m.sessionHelp + "\n" + helpCase + """
        |usage() {
        |  echo "${m.sessionUsage}" >&2
        |  exit 1
        |}
        |[ ${d}# -ge 1 ] || usage
        |sub="${d}1"; shift
        |case "${d}sub" in
        |  list)    exec /usr/local/bin/z2api 1 session list ;;
        |  new)
        |    for a in "${d}@"; do case "${d}a" in -h|--help) exec "${d}0" --help ;; --) break ;; esac; done
        |    exec /usr/local/bin/z2api 1 session new "${d}@" ;;
        |  os)      exec /usr/local/bin/z2api 1 session os ;;
        |  send)
        |    [ ${d}# -ge 2 ] || usage
        |    exec /usr/local/bin/z2api 1 session send "${d}@" ;;
        |  key)
        |    [ ${d}# -ge 2 ] || usage
        |    exec /usr/local/bin/z2api 1 session key "${d}@" ;;
        |  capture) exec /usr/local/bin/z2api 1 session capture "${d}@" ;;
        |  attach)
        |    [ ${d}# -ge 1 ] || usage
        |    exec /usr/local/bin/z2attach "${d}1" ;;
        |  close)
        |    [ ${d}# -ge 1 ] || usage
        |    exec /usr/local/bin/z2api 1 session close "${d}1" ;;
        |  group)   exec /usr/local/bin/z2api 1 session group "${d}@" ;;
        |  replay)
        |    # 画面で再生 (1.2.76): 再生用の記録 (.cast) を、このタブにそのまま流して見せる。アプリが記録を読んで
        |    # 「待つ秒 base64」の 1 行 1 コマにまとめ、ここでは sh・sleep・base64 だけで時間どおりに書き出す
        |    # (Python などの無い OS のタブでも動く)。受け渡しはドライランと同じ置き場。Ctrl+C で止めて画面を戻す。
        |    [ ${d}# -ge 1 ] || usage
        |    src=${d}1; shift
        |    speed=1; maxwait=2; yes=; fmt=; width=-; fps=-; from=-; to=-; fit=-
        |    while [ ${d}# -gt 0 ]; do
        |      case "${d}1" in
        |        --speed) [ ${d}# -ge 2 ] || usage; speed=${d}2; shift 2 ;;
        |        --max-wait) [ ${d}# -ge 2 ] || usage; maxwait=${d}2; shift 2 ;;
        |        -y|--yes) yes=1; shift ;;
        |        --mp4) fmt=mp4; shift ;;
        |        --gif) fmt=gif; shift ;;
        |        --width) [ ${d}# -ge 2 ] || usage; width=${d}2; shift 2 ;;
        |        --fps) [ ${d}# -ge 2 ] || usage; fps=${d}2; shift 2 ;;
        |        --from) [ ${d}# -ge 2 ] || usage; from=${d}2; shift 2 ;;
        |        --to) [ ${d}# -ge 2 ] || usage; to=${d}2; shift 2 ;;
        |        --fit) [ ${d}# -ge 2 ] || usage; fit=${d}2; shift 2 ;;
        |        *) usage ;;
        |      esac
        |    done
        |    { [ -f "${d}src" ] && [ -r "${d}src" ]; } || { echo "z2-session: cannot read ${d}src" >&2; exit 1; }
        |    DIR=/storage/app/z2api
        |    mkdir -p "${d}DIR" || exit 1
        |    stage=${d}(mktemp -d "${d}DIR/replay-XXXXXXXXXX") || exit 1
        |    chmod 777 "${d}stage" 2>/dev/null
        |    restore() { printf '\033[?1049l\033[r\033[0m\033[?25h\r\n'; }
        |    trap 'rm -rf "${d}stage"' 0
        |    trap 'restore; exit 130' 2
        |    trap 'exit 1' 1 15
        |    cp "${d}src" "${d}stage/in.cast" || exit 1
        |    # MP4 / GIF に書き出す (1.2.77・1.2.78): アプリが記録を読んで裏で変換し、終わったら通知で知らせる。画面には流さない。
        |    if [ -n "${d}fmt" ]; then
        |      Z2API_WAIT=3000 /usr/local/bin/z2api 1 session replay-export "${d}{stage##*/}" "${d}fmt" "${d}speed" "${d}maxwait" \
        |        "${d}width" "${d}fps" "${d}from" "${d}to" "${d}{src##*/}" "${d}fit" || exit 1
        |      echo "${m.sessionReplayMp4}"
        |      exit 0
        |    fi
        |    info=${d}(Z2API_WAIT=3000 /usr/local/bin/z2api 1 session replay "${d}{stage##*/}" "${d}speed" "${d}maxwait") || exit 1
        |    size=${d}(printf '%s\n' "${d}info" | sed -n 's/^size=//p')
        |    here=${d}(stty size 2>/dev/null | awk '{ print ${d}2 "x" ${d}1 }')
        |    if [ -z "${d}yes" ] && [ -n "${d}here" ] && [ "${d}here" != "${d}size" ]; then
        |      printf "${m.sessionReplayAsk}" "${d}size" "${d}here"
        |      ans=
        |      read -r ans < /dev/tty || ans=
        |      case "${d}ans" in y|Y|yes|YES) ;; *) exit 0 ;; esac
        |    fi
        |    while read -r w b; do
        |      case "${d}w" in 0.000|'') ;; *) sleep "${d}w" ;; esac
        |      printf '%s' "${d}b" | base64 -d 2>/dev/null
        |    done < "${d}stage/frames.txt"
        |    restore
        |    rs=${d}(printf '%s\n' "${d}info" | sed -n 's/^resizes=//p')
        |    [ -z "${d}rs" ] || { printf "${m.sessionReplayResized}" "${d}rs"; echo; }
        |    exit 0 ;;
        |  log)
        |    # ドライラン (1.2.72): 記録を z2-view と同じ置き場へ写し、アプリには置き場の名前だけを渡す。
        |    # 結果は記録の横の <名前>.dryrun.txt (--out で変える)。前の結果があれば、それとの違いも出す。
        |    if [ "${d}{1:-}" = dryrun ]; then
        |      shift
        |      [ ${d}# -ge 1 ] || usage
        |      src=${d}1; shift
        |      alt=-; dest=
        |      while [ ${d}# -gt 0 ]; do
        |        case "${d}1" in
        |          --alt) [ ${d}# -ge 2 ] || usage; alt=${d}2; shift 2 ;;
        |          --out) [ ${d}# -ge 2 ] || usage; dest=${d}2; shift 2 ;;
        |          *) usage ;;
        |        esac
        |      done
        |      { [ -f "${d}src" ] && [ -r "${d}src" ]; } || { echo "z2-session: cannot read ${d}src" >&2; exit 1; }
        |      [ -n "${d}dest" ] || dest="${d}{src%.cast}.dryrun.txt"
        |      DIR=/storage/app/z2api
        |      mkdir -p "${d}DIR" || exit 1
        |      stage=${d}(mktemp -d "${d}DIR/dryrun-XXXXXXXXXX") || exit 1
        |      chmod 777 "${d}stage" 2>/dev/null
        |      trap 'rm -rf "${d}stage"' 0
        |      trap 'exit 1' 1 2 15
        |      cp "${d}src" "${d}stage/in.cast" || exit 1
        |      if [ -f "${d}dest" ]; then cp "${d}dest" "${d}stage/prev.txt" || exit 1; fi
        |      Z2API_WAIT=3000 /usr/local/bin/z2api 1 session log dryrun "${d}{stage##*/}" "${d}alt" || exit 1
        |      cp "${d}stage/out.txt" "${d}dest" || exit 1
        |      echo "out=${d}dest"
        |      exit 0
        |    fi
        |    exec /usr/local/bin/z2api 1 session log "${d}@" ;;
        |  *) usage ;;
        |esac
    """.trimMargin() + "\n"

    val usb = "#!/bin/sh\n" + m.usbHelp + "\n" + helpCase + """
        |usage() { echo "${m.usbUsage}" >&2; exit 1; }
        |case "${d}1" in
        |  list) exec /usr/local/bin/z2api 1 usb list ;;
        |  allow) exec /usr/local/bin/z2api 1 usb allow "${d}2" ;;
        |  *) usage ;;
        |esac
    """.trimMargin() + "\n"

    // 常駐サーバーの起動 / 停止 (F・0.8.310)。⚠ ここから起こしたものだけが
    // ServerDaemonService の枠 (FGS + WakeLock + WifiLock) に入る。ルールから直接デーモンを
    // 叩くと枠の外で上がり、画面消灯中に応答しなくなる (実機で踏んだ実害)。
    val server = "#!/bin/sh\n" + m.serverHelp + "\n" + helpCase + """
        |usage() {
        |  echo "${m.serverUsage}" >&2
        |  exit 1
        |}
        |[ ${d}# -ge 1 ] || usage
        |sub="${d}1"; shift
        |case "${d}sub" in
        |  # 0 件は失敗にしない (1.1.14): 一覧は空のまま 0 で終わり、案内は stderr へ (TSV を読む台本を壊さない)
        |  list)   out=${d}(/usr/local/bin/z2api 1 server list) || exit ${d}?
        |          if [ -z "${d}out" ]; then echo "${m.serverNone}" >&2; else printf '%s\n' "${d}out"; fi
        |          exit 0 ;;
        |  status) exec /usr/local/bin/z2api 1 server status "${d}1" ;;
        |  start|stop|remove)
        |    [ ${d}# -ge 1 ] || usage
        |    exec /usr/local/bin/z2api 1 server "${d}sub" "${d}1" ;;
        |  # 登録 (1.1.95)。コマンドは残りの引数をそのまま渡す (空白で繋いで sh -c で走る。画面の欄と同じ)
        |  add)
        |    [ ${d}# -ge 2 ] || usage
        |    exec /usr/local/bin/z2api 1 server add "${d}@" ;;
        |  *) usage ;;
        |esac
    """.trimMargin() + "\n"

    // 自動化ハブ (A6)。トリガー (充電/電池/時刻) を宣言すると、アプリ側 (WhenManager) が監視して
    // 発火時に run のコマンドを実行する。ルールは ~/.z2term/when/<id>.rule のテキスト (git 同期が効く)。
    // CLI はファイルを直接読み書きし、変更後に z2api when-reload で時刻トリガーを貼り直させる。
    val zwhen = "#!/bin/sh\n" + m.whenHelp + "\n" + helpCase + """
        |DIR="${d}HOME/.z2term/when"
        |mkdir -p "${d}DIR" 2>/dev/null
        |reload() { /usr/local/bin/z2api 0 when-reload >/dev/null 2>&1 || true; }
        |usage() {
        |  echo "usage: z2-when <trigger> [name=..] [if=..] [if_any=..] [else=..] [cooldown=..] [between=..] [days=..] [answer=..] [secret=..] run <cmd...>" >&2
        |  echo "       z2-when list | events | pause | resume | fired [n] | remove <id|all> | on <id> | off <id> | log <id>" >&2
        |  exit 1
        |}
        |[ ${d}# -ge 1 ] || usage
        |case "${d}1" in
        |  pause)
        |    printf 'paused\n' > "${d}DIR/.paused"
        |    echo "${m.whenPaused}"
        |    ;;
        |  resume)
        |    rm -f "${d}DIR/.paused" 2>/dev/null
        |    echo "${m.whenResumed}"
        |    ;;
        |  fired)
        |    n="${d}2"; [ -n "${d}n" ] || n=20
        |    if [ -s "${d}DIR/.fired" ]; then
        |      tail -n "${d}n" "${d}DIR/.fired"
        |    else
        |      echo "${m.whenNoFires}"
        |    fi
        |    ;;
        |  list)
        |    if [ -e "${d}DIR/.paused" ]; then echo "${m.whenPausedNote}"; fi
        |    for f in "${d}DIR"/*.rule; do
        |      [ -e "${d}f" ] || continue
        |      id=${d}(basename "${d}f" .rule)
        |      t=${d}(sed -n 's/^trigger=//p' "${d}f")
        |      r=${d}(sed -n 's/^run=//p' "${d}f")
        |      e=${d}(sed -n 's/^enabled=//p' "${d}f")
        |      if [ "${d}e" = "0" ]; then st=off; else st=on; fi
        |      # 名前 (0.8.303) と絞り込みが付いていれば末尾に足す。カラムを増やさないのは、
        |      # 既存の TSV を cut で読んでいる手元のスクリプトを壊さないため。
        |      w=""
        |      for k in name if if_any else cooldown between days; do
        |        v=${d}(sed -n "s/^${d}k=//p" "${d}f")
        |        [ -n "${d}v" ] && w="${d}w ${d}k=${d}v"
        |      done
        |      if [ -n "${d}w" ]; then
        |        printf '%s\t%s\t%s\t->\t%s\t[%s]\n' "${d}id" "${d}st" "${d}t" "${d}r" "${d}{w# }"
        |      else
        |        printf '%s\t%s\t%s\t->\t%s\n' "${d}id" "${d}st" "${d}t" "${d}r"
        |      fi
        |    done
        |    ;;
        |  remove|rm)
        |    [ ${d}# -ge 2 ] || usage
        |    if [ "${d}2" = "all" ]; then
        |      rm -f "${d}DIR"/*.rule "${d}DIR"/*.log 2>/dev/null
        |    else
        |      rm -f "${d}DIR/${d}2.rule" "${d}DIR/${d}2.log" 2>/dev/null
        |    fi
        |    reload
        |    ;;
        |  on|off)
        |    [ ${d}# -ge 2 ] || usage
        |    f="${d}DIR/${d}2.rule"
        |    [ -f "${d}f" ] || { echo "z2-when: no such rule: ${d}2" >&2; exit 1; }
        |    if [ "${d}1" = "off" ]; then val=0; else val=1; fi
        |    if ! sed -i "s/^enabled=.*/enabled=${d}val/" "${d}f" 2>/dev/null; then
        |      # sed -i が無い環境 (一部 busybox) のフォールバック。
        |      tmp="${d}f.tmp"; sed "s/^enabled=.*/enabled=${d}val/" "${d}f" > "${d}tmp" && mv "${d}tmp" "${d}f"
        |    fi
        |    reload
        |    ;;
        |  log)
        |    [ ${d}# -ge 2 ] || usage
        |    cat "${d}DIR/${d}2.log" 2>/dev/null || echo "${m.whenNoLog}"
        |    ;;
        |  events)
    """.trimMargin() + "\n" + m.whenEventListNote + "\n" + """
        |    cat <<'EOS'
    """.trimMargin() + "\n" + m.whenEventList + "\n" + """
        |EOS
        |    ;;
        |  *)
        |    trig="${d}1"; shift
        |    # 絞り込み (0.8.263) はトリガーの直後に置く。run の後ろは**全部コマンド**という
        |    # 今までの読み方を変えないため (コマンド側に if= が現れても誤解しない)。
        |    zif=""; zcool=""; zbetw=""; zdays=""; zname=""; zifany=""; zelse=""; zans=""
        |    while [ ${d}# -ge 1 ]; do
        |      case "${d}1" in
        |        name=*)     zname="${d}{1#name=}"; shift ;;
        |        # ⚠ if_any= を if= より先に見る必要は無い (`if=` では始まらない) が、
        |        #   並べて書いて「どちらも受ける」ことを読み手に見せておく。
        |        if_any=*)   zifany="${d}{1#if_any=}"; shift ;;
        |        if=*)       zif="${d}{1#if=}"; shift ;;
        |        # else= は**コマンド**なので 1 引数にまとめて渡す (run の後ろは全部コマンド、
        |        # という読み方を変えないため。例: else='z2-notify "見送りました"')。
        |        else=*)     zelse="${d}{1#else=}"; shift ;;
        |        cooldown=*) zcool="${d}{1#cooldown=}"; shift ;;
        |        between=*)  zbetw="${d}{1#between=}"; shift ;;
        |        days=*)     zdays="${d}{1#days=}"; shift ;;
        |        # 聞かれたときの返事 (1.0.12)。何個でも書けるので、ルールファイルの行のまま溜める。
        |        # secret= は文言だけ (中身はアプリの編集画面で入れ、アプリの中に暗号化して置く)。
        |        answer=*=\>*|secret=?*)
        |                    zans="${d}zans${d}(printf '%s' "${d}1" | tr '\n\r' '  ')
        |"; shift ;;
        |        run)        shift; break ;;
        |        *)          break ;;
        |      esac
        |    done
        |    { [ -n "${d}trig" ] && [ ${d}# -ge 1 ]; } || usage
        |    # トリガーを登録時に検査する (if= のキーと同じ理由・0.8.265)。綴りが 1 文字違っても
        |    # 登録は成功して**黙って一度も発火しない**ので、書いた瞬間に止めないと原因に辿り着けない。
        |    # 種別と引数の一覧は WhenRule の KDoc / whenHelp と揃えること。
        |    tkind="${d}{trig%%:*}"
        |    tspec=""
        |    case "${d}trig" in *:*) tspec="${d}{trig#*:}" ;; esac
        |    badspec=0
        |    case "${d}tkind" in
        |      boot)    [ -z "${d}tspec" ] || badspec=1 ;;
        |      charge)  case "${d}tspec" in start|stop) ;; *) badspec=1 ;; esac ;;
        |      # 温度 (temp>N / temp<N) は数でないと一生成立しないので、数字以外を弾く。
        |      battery) case "${d}tspec" in
        |                 below=?*|above=?*) ;;
        |                 "temp>"*|"temp<"*) tnum="${d}{tspec#temp?}"
        |                   case "${d}tnum" in ''|*[!0-9.-]*) badspec=1 ;; esac ;;
        |                 *) badspec=1 ;;
        |               esac ;;
        |      time)    case "${d}tspec" in daily=?*|at=?*|every=?*|cron=?*) ;; *) badspec=1 ;; esac ;;
        |      wifi)    case "${d}tspec" in connect|disconnect|ssid=?*) ;; *) badspec=1 ;; esac ;;
        |      net)     case "${d}tspec" in online|offline|wifi|mobile|ethernet) ;; *) badspec=1 ;; esac ;;
        |      sms)     case "${d}tspec" in any|otp|from=?*|contains=?*) ;; *) badspec=1 ;; esac ;;
        |      notify)  case "${d}tspec" in any|otp|pkg=?*|title=?*|contains=?*|category=?*) ;; *) badspec=1 ;; esac ;;
        |      file)    case "${d}tspec" in new=?*|changed=?*|deleted=?*) ;; *) badspec=1 ;; esac ;;
        |      bt)      case "${d}tspec" in connect|disconnect|connect=?*|disconnect=?*) ;; *) badspec=1 ;; esac ;;
        |      app)     case "${d}tspec" in open=?*|close=?*) ;; *) badspec=1 ;; esac ;;
        |      # 歩数は数でないと一生届かないので、数字だけを通す。
        |      steps)   case "${d}tspec" in reach=*[!0-9]*|reach=) badspec=1 ;; reach=*) ;; *) badspec=1 ;; esac ;;
        |      share)   case "${d}tspec" in any|text|file|contains=?*|ext=?*) ;; *) badspec=1 ;; esac ;;
        |      # `>` `<` は case のパターンではリダイレクトに読まれうるのでクォートする。
        |      sensor)  case "${d}tspec" in shake|"light>"?*|"light<"?*|proximity=near|proximity=far) ;; *) badspec=1 ;; esac ;;
        |      # event: の名前は増え続ける (z2-when events が正本) ので、ここでは空でないことだけ見る。
        |      event)   [ -n "${d}tspec" ] || badspec=1 ;;
        |      *) echo "${m.whenUnknownTrigger} ${d}tkind" >&2; exit 1 ;;
        |    esac
        |    [ "${d}badspec" = 0 ] || { echo "${m.whenBadTriggerSpec} ${d}trig" >&2; exit 1; }
        |    # if= のキーを登録時に検査する (実行時に黙って不成立になるより、書いた瞬間に気付ける)。
        |    # 一覧は WhenGuard.KNOWN_KEYS と揃えること。
        |    for spec in "${d}zif" "${d}zifany"; do
        |      [ -n "${d}spec" ] || continue
        |      for t in ${d}(echo "${d}spec" | tr ',' ' '); do
        |        k=${d}(echo "${d}{t#!}" | sed 's/[<>=].*//')
        |        case " screen locked idle charging plug level wifi ssid ringer airplane headset bt_audio temp volume volume_max " in
        |          *" ${d}k "*) ;;
        |          *) echo "${m.whenUnknownIfKey} ${d}k" >&2; exit 1 ;;
        |        esac
        |      done
        |    done
        |    # ルールファイルは 1 行 1 項目。改行入りのまま書くと 2 行目以降が別の項目として
        |    # 読まれ、**途中で切れたコマンド**が黙って登録される (折り返して貼り付けると起きる)。
        |    # 弾くのではなく空白へ直して通し、直したことだけ伝える。
        |    cmdraw="${d}*"
        |    cmd=${d}(printf '%s' "${d}cmdraw" | tr '\n\r' '  ')
        |    [ "${d}cmd" = "${d}cmdraw" ] || echo "${m.whenRunJoined}" >&2
        |    # 名前も 1 行しか読まれない (0.8.303)。改行を空白へ直してから書く。
        |    zname=${d}(printf '%s' "${d}zname" | tr '\n\r' '  ')
        |    # id は w<epoch><pid>。awk の srand() は「秒」で seed されるため同一秒では同じ乱数になり、
        |    # 続けて登録したルールが同じ id で上書きし合っていた。pid は 1 プロセス 1 値なので同一秒でも
        |    # 衝突しない。pid 再利用に備えて既存ファイルがあれば連番を足す (二重の防御)。
        |    base="w${d}(date +%s 2>/dev/null)${d}${d}"
        |    id="${d}base"; n=0
        |    while [ -e "${d}DIR/${d}id.rule" ]; do n=${d}((n+1)); id="${d}base-${d}n"; done
        |    tmp="${d}DIR/.${d}id.tmp"
        |    {
        |      printf 'trigger=%s\n' "${d}trig"; printf 'run=%s\n' "${d}cmd"; printf 'enabled=1\n'
        |      [ -n "${d}zname" ] && printf 'name=%s\n' "${d}zname"
        |      [ -n "${d}zif" ] && printf 'if=%s\n' "${d}zif"
        |      [ -n "${d}zifany" ] && printf 'if_any=%s\n' "${d}zifany"
        |      # else もコマンドなので、run と同じく改行を空白へ直してから書く (1 行 1 項目)。
        |      [ -n "${d}zelse" ] && printf 'else=%s\n' "${d}(printf '%s' "${d}zelse" | tr '\n\r' '  ')"
        |      [ -n "${d}zcool" ] && printf 'cooldown=%s\n' "${d}zcool"
        |      [ -n "${d}zbetw" ] && printf 'between=%s\n' "${d}zbetw"
        |      [ -n "${d}zdays" ] && printf 'days=%s\n' "${d}zdays"
        |      [ -n "${d}zans" ] && printf '%s' "${d}zans"
        |      true
        |    } > "${d}tmp"
        |    mv "${d}tmp" "${d}DIR/${d}id.rule" || { echo "${m.whenWriteFailed}" >&2; exit 1; }
        |    echo "${d}id"
        |    if [ -e "${d}DIR/.paused" ]; then
        |      echo "${m.whenPausedWarn}" >&2
        |    fi
        |    reload
        |    ;;
        |esac
    """.trimMargin() + "\n"


    // 端末に画像をそのまま描く (kitty graphics protocol)。⚠ **アプリ側は 1 行も要らない** —
    // エミュレータが APC `ESC _ G` を既に解釈するので、ここは「画素数を測って c=/r= を決め、
    // base64 を 4096 バイトずつ流す」だけのシェルスクリプトで済む。同じ出し方を qr.sh が
    // 先に使っている (Z2MacroScript の show_inline)。両方を直すときは揃えること。
    //
    // ⚠ **c= と r= は必ず両方渡す**。省略するとエミュレータが実セル寸法から自動算出して
    //   くれるが、こちらは「絵の下へ何行送ればいいか」が分からなくなる (カーソルは幅ぶん
    //   右へ進むだけで、行は動かない仕様)。自分で決めた r= のぶんだけ改行を送る。
    val img = "#!/bin/sh\n" + m.imgHelp + "\n" + helpCaseDash + """
        |usage() { echo "${m.imgUsage}" >&2; exit 1; }
        |
        |# 出した絵を全部消す (a=d,d=A)。ペイロードが無いので ';' も付けない。
        |wipe_all() { printf '\033_Ga=d,d=A,q=2\033\\'; }
        |
        |w=""; r=""; force=0
        |# ⚠ オプションはどこに書かれていても拾う (`z2-img photo.png -w 40` と書きたくなる)。
        |#   ファイル名は後ろへ回し、元の引数を数え切った時点で ${d}@ が対象ファイルだけになる。
        |#   空白を含む名前を壊さないため、文字列に貯めずに set -- で回す。
        |rest=${d}#
        |while [ "${d}rest" -gt 0 ]; do
        |  a="${d}1"; shift; rest=${d}((rest - 1))
        |  case "${d}a" in
        |    -w|--width) [ ${d}# -ge 1 ] || usage; w="${d}1"; shift; rest=${d}((rest - 1)) ;;
        |    -r|--rows)  [ ${d}# -ge 1 ] || usage; r="${d}1"; shift; rest=${d}((rest - 1)) ;;
        |    -f|--force) force=1 ;;
        |    --clear)    wipe_all; exit 0 ;;
        |    --)         while [ "${d}rest" -gt 0 ]; do set -- "${d}@" "${d}1"; shift; rest=${d}((rest - 1)); done ;;
        |    -)          set -- "${d}@" "-" ;;
        |    -*)         usage ;;
        |    *)          set -- "${d}@" "${d}a" ;;
        |  esac
        |done
        |[ ${d}# -ge 1 ] || usage
        |[ -z "${d}w" ] || case "${d}w" in *[!0-9]*|0) usage ;; esac
        |[ -z "${d}r" ] || case "${d}r" in *[!0-9]*|0) usage ;; esac
        |
        |# ⚠ 既定では画面にしか送らない。パイプやファイルの先には「壊れたバイト列」としか
        |#   見えず、画像だった手掛かりが何も残らない。
        |if [ "${d}force" != "1" ] && [ ! -t 1 ]; then
        |  echo "z2-img: ${m.imgNotTty}" >&2; exit 1
        |fi
        |
        |TMP=${d}(mktemp -d 2>/dev/null) || TMP="/tmp/z2img.${d}${d}"
        |mkdir -p "${d}TMP" 2>/dev/null || exit 1
        |trap 'rm -rf "${d}TMP"' EXIT INT TERM
        |
        |cols=${d}(tput cols 2>/dev/null) || cols=""
        |case "${d}cols" in ''|*[!0-9]*) cols=80 ;; esac
        |lines=${d}(tput lines 2>/dev/null) || lines=""
        |case "${d}lines" in ''|*[!0-9]*) lines=24 ;; esac
        |max_cols=${d}((cols - 1)); [ "${d}max_cols" -ge 8 ] || max_cols=8
        |max_rows=${d}((lines - 2)); [ "${d}max_rows" -ge 4 ] || max_rows=4
        |# 1 マスの「幅 / 高さ」。等幅フォントはおおよそ 1:2 なので既定 0.5 (qr.sh と同じ既定)。
        |aspect=${d}{Z2_IMG_ASPECT:-0.5}
        |
        |# --- 画素数を測る。ヘッダだけ読むので、大きな写真でも一瞬で終わる。 ---
        |# ⚠ 画素数が要るのは c=/r= を出すためだけ。復号はアプリ側 (BitmapFactory) がやる。
        |
        |webp_size() {
        |  od -An -tu1 -v -j12 -N20 -- "${d}1" 2>/dev/null | awk '
        |    { for (i = 1; i <= NF; i++) b[n++] = ${d}i }
        |    END {
        |      cc = sprintf("%c%c%c%c", b[0], b[1], b[2], b[3])
        |      if (cc == "VP8X") {          # 拡張: 3 バイト LE の「実寸 - 1」が 2 つ
        |        w = b[12] + b[13] * 256 + b[14] * 65536 + 1
        |        h = b[15] + b[16] * 256 + b[17] * 65536 + 1
        |      } else if (cc == "VP8 ") {   # ロッシー: キーフレームヘッダの 14 ビット幅
        |        w = (b[14] + b[15] * 256) % 16384
        |        h = (b[16] + b[17] * 256) % 16384
        |      } else if (cc == "VP8L") {   # ロスレス: ビット詰めの「実寸 - 1」
        |        w = b[9] + (b[10] % 64) * 256 + 1
        |        h = int(b[10] / 64) + b[11] * 4 + (b[12] % 16) * 1024 + 1
        |      } else { exit }
        |      printf "%d %d\n", w, h
        |    }'
        |}
        |
        |# JPEG は SOF マーカーまで歩く。⚠ 先頭 128KiB だけ見る — EXIF のサムネイルが大きいと
        |#   SOF は後ろへ寄るが、全部を awk の配列に載せると写真 1 枚で数十 MB になる。
        |jpeg_size() {
        |  od -An -tu1 -v -N 131072 -- "${d}1" 2>/dev/null | awk '
        |    { for (i = 1; i <= NF; i++) b[n++] = ${d}i }
        |    END {
        |      i = 2
        |      while (i + 8 < n) {
        |        if (b[i] != 255) { i++; continue }
        |        mk = b[i + 1]
        |        if (mk == 255) { i++; continue }
        |        # SOI / TEM / RSTn は長さを持たない
        |        if (mk == 216 || mk == 1 || (mk >= 208 && mk <= 215)) { i += 2; continue }
        |        # SOF0-3 / 5-7 / 9-11 / 13-15 (DHT=196, JPG=200, DAC=204 は除く)
        |        if ((mk >= 192 && mk <= 195) || (mk >= 197 && mk <= 199) ||
        |            (mk >= 201 && mk <= 203) || (mk >= 205 && mk <= 207)) {
        |          printf "%d %d\n", b[i + 7] * 256 + b[i + 8], b[i + 5] * 256 + b[i + 6]
        |          exit
        |        }
        |        i += 2 + b[i + 2] * 256 + b[i + 3]
        |      }
        |    }'
        |}
        |
        |px_size() {
        |  head4=${d}(od -An -tu1 -v -N4 -- "${d}1" 2>/dev/null)
        |  f="${d}1"
        |  set -- ${d}head4
        |  case "${d}1 ${d}2 ${d}3 ${d}4" in
        |    "137 80 78 71")   # PNG: IHDR の 4 バイト BE が 2 つ
        |      od -An -tu1 -v -j16 -N8 -- "${d}f" 2>/dev/null | awk '{
        |        printf "%d %d\n", ${d}1 * 16777216 + ${d}2 * 65536 + ${d}3 * 256 + ${d}4,
        |                          ${d}5 * 16777216 + ${d}6 * 65536 + ${d}7 * 256 + ${d}8 }' ;;
        |    "71 73 70 56")    # GIF: 論理画面の 2 バイト LE が 2 つ
        |      od -An -tu1 -v -j6 -N4 -- "${d}f" 2>/dev/null | awk '{
        |        printf "%d %d\n", ${d}2 * 256 + ${d}1, ${d}4 * 256 + ${d}3 }' ;;
        |    "66 77 "*)        # BMP: 高さは負 (トップダウン) がありうるので絶対値にする
        |      od -An -tu1 -v -j18 -N8 -- "${d}f" 2>/dev/null | awk '{
        |        w = ${d}4 * 16777216 + ${d}3 * 65536 + ${d}2 * 256 + ${d}1
        |        h = ${d}8 * 16777216 + ${d}7 * 65536 + ${d}6 * 256 + ${d}5
        |        if (h > 2147483647) h = 4294967296 - h
        |        printf "%d %d\n", w, h }' ;;
        |    "82 73 70 70")    e=${d}(webp_size "${d}f"); printf '%s' "${d}e" ;;
        |    "255 216 255 "*)  e=${d}(jpeg_size "${d}f"); printf '%s' "${d}e" ;;
        |  esac
        |}
        |
        |# 画素数 (${d}1 x ${d}2) を、端末に収まる桁数 x 行数へ落とす。
        |fit() {
        |  awk -v pw="${d}1" -v ph="${d}2" -v mw="${d}max_cols" -v mh="${d}max_rows" \
        |      -v fw="${d}w" -v fr="${d}r" -v a="${d}aspect" 'BEGIN {
        |    if (pw <= 0 || ph <= 0) { pw = 1; ph = 1 }
        |    if (a <= 0) a = 0.5
        |    if (fw != "" && fr != "")  { c = fw + 0; rr = fr + 0 }
        |    else if (fw != "")         { c = fw + 0; rr = int(c * ph / pw * a + 0.5) }
        |    else if (fr != "")         { rr = fr + 0; c = int(rr * pw / ph / a + 0.5) }
        |    else {
        |      c = mw
        |      rr = int(c * ph / pw * a + 0.5)
        |      # 縦に長い絵で画面を占領しない。行で頭打ちにして、幅を引き直す。
        |      if (rr > mh) { rr = mh; c = int(rr * pw / ph / a + 0.5); if (c > mw) c = mw }
        |    }
        |    if (c < 1) c = 1
        |    if (rr < 1) rr = 1
        |    printf "%d %d\n", c, rr
        |  }'
        |}
        |
        |# ⚠ 1 回の APC に載せるのは 4096 バイトまで (kitty 仕様)。続きは m=1、最後だけ m=0。
        |#   ヘッダを読むのは最初の 1 通だけなので、2 通目以降は m= しか付けない。
        |show() {
        |  base64 < "${d}1" | tr -d '\n' | fold -w 4096 > "${d}TMP/chunks" || return 1
        |  n=${d}(awk 'END { print NR }' "${d}TMP/chunks")
        |  [ -n "${d}n" ] && [ "${d}n" -gt 0 ] || return 1
        |  i=0
        |  while IFS= read -r chunk || [ -n "${d}chunk" ]; do
        |    i=${d}((i + 1))
        |    if [ "${d}i" -lt "${d}n" ]; then mm=1; else mm=0; fi
        |    if [ "${d}i" -eq 1 ]; then
        |      printf '\033_Ga=T,f=100,C=1,c=%s,r=%s,q=2,m=%s;%s\033\\' \
        |        "${d}2" "${d}3" "${d}mm" "${d}chunk"
        |    else
        |      printf '\033_Gm=%s;%s\033\\' "${d}mm" "${d}chunk"
        |    fi
        |  done < "${d}TMP/chunks"
        |  # カーソルは絵の幅ぶん右へ進んだだけで行は動いていない (C=1 を送っているため。
        |  # 付けないと kitty 流儀の端末はカーソルを絵の最終行まで動かすので、下の改行が
        |  # まるごと余白になり、絵が画面の外へ流れる)。絵の高さぶん送って下へ出す
        |  # (画面末尾なら、この改行でスクロールして絵ごと上がる)。
        |  printf '\r'
        |  i=0
        |  while [ "${d}i" -lt "${d}3" ]; do printf '\n'; i=${d}((i + 1)); done
        |}
        |
        |multi=0
        |[ ${d}# -gt 1 ] && multi=1
        |status=0
        |for target in "${d}@"; do
        |  if [ "${d}target" = "-" ]; then
        |    cat > "${d}TMP/stdin.img"
        |    src="${d}TMP/stdin.img"
        |  else
        |    src="${d}target"
        |  fi
        |  if [ ! -f "${d}src" ] || [ ! -r "${d}src" ] || [ ! -s "${d}src" ]; then
        |    echo "z2-img: ${m.imgNoFile} ${d}target" >&2; status=1; continue
        |  fi
        |  size=${d}(px_size "${d}src")
        |  if [ -z "${d}size" ]; then
        |    echo "z2-img: ${m.imgNoSize} ${d}target" >&2
        |    size="100 100"
        |  fi
        |  cr=${d}(fit ${d}size)
        |  cw="${d}{cr%% *}"; ch="${d}{cr##* }"
        |  [ "${d}multi" = "1" ] && printf '%s\n' "${d}target"
        |  show "${d}src" "${d}cw" "${d}ch" || status=1
        |done
        |exit "${d}status"
    """.trimMargin() + "\n"

    return linkedMapOf(
        *z2EdgeScripts(lang).toList().toTypedArray(),
        "z2-action" to z2ActionScript(lang),
        "z2-ui" to z2UiScript(lang),
        "z2-audio" to z2AudioScript(lang),
        "z2api" to dispatcher,
        "z2-session" to session,
        "z2-usb" to usb,
        "z2-server" to server,
        "z2-conn" to z2ConnScript(lang),
        "z2-when" to zwhen,
        "z2-notify" to notify,
        "z2-toast" to toast,
        "z2-share" to share,
        "z2-open" to open,
        "z2-vnc" to vnc,
        "z2-vm" to z2VmScript(lang),
        "z2-disk" to z2DiskScript(lang),
        "z2-view" to view,
        "z2-edit" to edit,
        "z2-file" to file,
        "z2-qr" to qr,
        "z2-img" to img,
        "z2-clip" to clip,
        "z2-battery" to battery,
        "z2-usage" to usage,
        "z2-vibrate" to vibrate,
        "z2-say" to say,
        "z2-torch" to torch,
        "z2-shot" to shot,
        "z2-rec" to rec,
        "z2-media" to media,
        "z2-volume" to volume,
        "z2-intent" to intent,
        "z2-sensor" to sensor,
        "z2-state" to state,
        "z2-screen" to screen,
        "z2-dev" to z2DevScript(lang),
        "z2-tile" to tile,
        "z2-icon" to icon,
        "z2-noti" to noti,
        "z2-ask" to ask,
        "z2-listen" to listen,
        "z2-alarm" to alarm,
        "z2-update" to update,
    )
}
