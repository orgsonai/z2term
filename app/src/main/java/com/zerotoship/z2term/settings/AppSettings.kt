package com.zerotoship.z2term.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.zerotoship.z2term.gui.GuiSize
import com.zerotoship.z2term.channel.KeystoreCrypt
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach

/**
 * アプリ設定 (テーマ・フォント・スクロールバック行数) の DataStore ラッパー。
 *
 * シングルトンとして `Context.appSettings` でアクセス。
 */
private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "z2term_settings")

class AppSettings(private val context: Context) {

    data class Snapshot(
        val themeName: String = DEFAULT_THEME,
        val fontSizeSp: Float = DEFAULT_FONT_SIZE_SP,
        val scrollbackLines: Int = DEFAULT_SCROLLBACK_LINES,
        /** 1 つのグループに入れられるタブの数 (タブのグループ)。 */
        val groupMaxTabs: Int = DEFAULT_GROUP_MAX_TABS,
        /**
         * タブ欄の 1 項目の幅 (dp)。タブ欄のピンチで変える (1.0.148)。[TAB_WIDTH_AUTO] (= 0) は
         * 一度もピンチしていない状態で、名前の長さに合わせる (1.0.147 までの見た目)。
         */
        val tabWidthDp: Float = TAB_WIDTH_AUTO,
        val distroId: String = DEFAULT_DISTRO,
        val fontId: String = DEFAULT_FONT,
        /**
         * キーボードのキーの字の書体 (1.2.174)。値は [fontId] と同じ形で、端末とは別に選ぶ。
         * 既定は本体の等幅 (= これまでと同じ)。アプリ内・OS のキーボードと補助キーバーに効く。
         */
        val keyboardFontId: String = DEFAULT_FONT,
        val ambiguousAsWide: Boolean = DEFAULT_AMBIGUOUS_AS_WIDE,
        val initCommand: String = "",
        val keyboardStyleId: String = DEFAULT_KEYBOARD_STYLE,
        /** 直近のキーボードモード ("custom" / "system")。次回起動時に復元 */
        val keyboardMode: String = DEFAULT_KEYBOARD_MODE,
        /**
         * OS の入力メソッド (`Z2ImeService`) として開いたときの面 (`KeyboardFace.id`)。
         * 切替キーで移るたびに保存し、次にキーボードが開くときその面で出す。
         *
         * ⚠ **端末画面の内蔵キーボードはこの値を読まない** — 端末は常に英字面から始める。
         * 端末では英字で打ち始めることが多く、他アプリでは日本語で打ち始めることが多いため、
         * 面を覚えるのは入力メソッド側だけにしている。
         *
         * ⚠ 0.8.305 で真偽値 (`ime_japanese_mode`) から面の id へ移した。既存ユーザーの値は
         * 読み出し時に読み替える (true → かな面 / false → 英字面)。
         */
        val imeFace: String = DEFAULT_IME_FACE,
        /**
         * 数字だけの面 (`KeyboardFace.NUMBER`) を面の巡回に入れるか (0.8.305)。
         * OFF なら巡回は「あ → A → あ」の従来どおりで、キーの見た目も 0.8.304 と変わらない。
         */
        val keyboardNumberFace: Boolean = DEFAULT_KEYBOARD_NUMBER_FACE,
        /**
         * 予測変換 (1.0.140)。ON なら、打っている途中に続きの長い語・定型文を出し、変換キーで
         * 読みにぴったり合う語へ切り替え、確定した後も次の言葉・定型文を出す。日本語の面の間は
         * 候補バーの場所を空けたままにする。既定 OFF (利用者の決定) = 1.0.136 までの動き。
         */
        val imePrediction: Boolean = DEFAULT_IME_PREDICTION,
        /**
         * 面の巡回順のプリセット (`KeyboardFace.ORDER_*_ID`)。
         *
         * ⚠ **3 面の巡回順は回転を除いて 2 通りしかない**ので、選べるのはこの 2 つで全部
         * (`A → 12 → あ` は `あ → A → 12` を回しただけの同じ順)。
         */
        val keyboardFaceOrder: String = DEFAULT_KEYBOARD_FACE_ORDER,
        /** 内蔵面・カスタム面の有効ID列。空 = 旧設定から初回移行。 */
        val keyboardFaceEnabledIds: String = "",
        /**
         * 自分で作ったキー配列の束 (JSON の配列。空文字 = 1 つも作っていない)。0.8.408。
         *
         * ⚠ **JSON の文字列 1 本にまとめて持つ。** ここ (`AppSettings` の DataStore) に入れて
         * おくと [PrefsPortable] がキーごと丸ごと運ぶので、**設定の持ち出し / 取り込みに
         * 自動で乗る** (`exportRaw` は DataStore 全体を JSON にする)。項目を足すたびに
         * バックアップ側へ書き写す方式では、書き忘れが機種変のときにしか分からない。
         *
         * 中身の読み書きは `KeyLayoutJson`。
         */
        val keyboardLayoutsJson: String = "",
        /**
         * いま使っているキー配列の id (空 = 既定のプリセット)。0.8.408。
         *
         * ⚠ **束に無い id が入っていることは普通に起きる** (別の端末で作った設定を戻した等)。
         * 読む側 (`activeKeyLayout`) は見つからなければ黙って既定へ戻す。
         */
        val keyboardLayoutActiveId: String = "",
        /** フォアグラウンド常駐サービスを使うか (Activity 破棄後もセッション維持) */
        val keepAliveService: Boolean = DEFAULT_KEEP_ALIVE,
        /** 画面消灯ロック (ディスプレイを自動で消さない) の状態。次回起動時に復元 */
        val keepScreenOn: Boolean = DEFAULT_KEEP_SCREEN_ON,
        /**
         * このアプリの画面だけの明るさ (🔅 のダブルタップで出る帯)。**null = OS に任せる** (既定)。
         *
         * 保存しない一時的な調整として始めた (0.8.234) が、暗い部屋で使う人は毎回同じ値へ
         * 合わせ直すことになっていたため永続化した (0.8.242)。「戻す」でキーごと消えて
         * null に戻るので、保存していても**モードは増えない** (触らなければ OS 任せのまま)。
         */
        val screenBrightness: Float? = null,
        /**
         * OS のキーボードを使っているときに補助キーバー (ESC/TAB/CTRL/矢印…) を出すか。
         * 内蔵キーボードのときは元々出ないので影響しない。
         */
        val specialKeyBar: Boolean = DEFAULT_SPECIAL_KEY_BAR,
        /** 補助キーバーの編集済み配列。空なら従来のキー配置。 */
        val specialKeyLayoutJson: String = "",
        /** 通信を伴うダウンロード (distro / GUI パッケージ) の前に確認ダイアログを出すか */
        val confirmBeforeDownload: Boolean = DEFAULT_CONFIRM_DOWNLOAD,
        /**
         * GUI (Xvnc) アプリの音を Android で鳴らすか。ON のときだけ proot 内に PulseAudio を導入・起動し
         * その出力を TCP で受けて AudioTrack で再生する (オプトイン)。OFF (既定) では依存ゼロ・一切起動しない。
         */
        val guiAudioEnabled: Boolean = DEFAULT_GUI_AUDIO,
        val guiDirect: Boolean = true,
        /** 直接表示の画面の大きさ ([GuiSize])。 */
        val guiSize: String = GuiSize.DEFAULT,
        /** 大きさを決めたときの表示倍率。[guiMagnification] は表示領域に合わせるときと VNC 用。 */
        val guiSizeMagnification: Float = DEFAULT_GUI_SIZE_MAGNIFICATION,
        /**
         * GUI の表示倍率。1.0 = 端末画素そのまま (最も精細)、大きいほど低解像度＝表示が大きい。
         * Xvnc の仮想画面解像度 = 表示領域px / 倍率 で決まる (次回 GUI 起動から反映)。
         */
        val guiMagnification: Float = DEFAULT_GUI_MAGNIFICATION,
        /**
         * GUI の 1 本指長押し (右クリック): 指を置いてから輪が出始めるまで (ms)。
         * これより前に離せばタップ、動かせばポインタ移動。
         */
        val guiHoldRingDelayMs: Int = DEFAULT_GUI_HOLD_RING_DELAY_MS,
        /** 同: 輪が出てから一周する (= 右クリックの準備ができる) までの時間 (ms)。 */
        val guiHoldRingMs: Int = DEFAULT_GUI_HOLD_RING_MS,
        /**
         * GUI の「タップしたまま」と判定するまで (ms・1.1.127)。1 本目をこれ以上置いてから 2 本目を
         * 置くとタップしたまま、それより早く置けば 2 本指の操作。1.1.126 までは [guiHoldRingDelayMs] と共通。
         */
        val guiAnchorDelayMs: Int = DEFAULT_GUI_ANCHOR_DELAY_MS,
        /** GUI ポインターの速さ (相対移動の倍率)。1.0 = 指の移動量そのまま。 */
        val guiPointerSpeed: Float = DEFAULT_GUI_POINTER_SPEED,
        /** GUI ポインターの加速 (0 = なし / 1 弱 / 2 中 / 3 強)。速く動かすほど遠くへ動く。 */
        val guiPointerAccel: Int = DEFAULT_GUI_POINTER_ACCEL,
        /**
         * GUI のジェスチャーごとの動き (1.1.116)。`gui.GuiGestures.decode` で読む。
         * 空 = 全部既定。既定と違うものだけを 1 行 1 件で持つ。
         */
        val guiGestures: String = "",
        /** GUI のダブルタップの間隔 (ms)。1.1.117。 */
        val guiDoubleTapMs: Int = DEFAULT_GUI_DOUBLE_TAP_MS,
        /** GUI で 2 本指 / 3 本指タップ・片指押さえの叩きとして数える長さ (ms)。1.1.117。 */
        val guiMultiTapMs: Int = DEFAULT_GUI_MULTI_TAP_MS,
        /** GUI のスクロールの速さ (倍率。1.0 = 指 40px で 1 ノッチ)。1.1.119。 */
        val guiScrollSpeed: Float = DEFAULT_GUI_SCROLL_SPEED,
        /** GUI のスクロールの向きを逆にするか (true = マウスのホイールと同じ向き)。1.1.119。 */
        val guiScrollReverse: Boolean = false,
        /** GUI のスクロールを、指を離した後も減速しながら続けるか (慣性)。1.2.14。 */
        val guiScrollFling: Boolean = true,
        /**
         * 横画面時のキーボード配置 ("left" / "bottom" / "right")。
         * 縦画面のときはこの値に関わらず常に下に出る。
         */
        val landscapeKeyboardPosition: String = DEFAULT_LANDSCAPE_KEYBOARD_POSITION,
        /**
         * 横画面でツールバー / タブのレールを出す側 ("left" / "right")。縦画面では使わない
         * (縦画面は従来どおり画面の上に 2 段)。既定は左 (0.8.433)。
         */
        val landscapeRailPosition: String = DEFAULT_LANDSCAPE_RAIL_POSITION,
        /**
         * 横画面で左/右配置にしたときのキーボード列の幅 (dp)。大きいほどキーが押しやすく、
         * その分端末/GUI 領域が狭くなる。下/縦画面では使われない。
         */
        val landscapeKeyboardWidthDp: Float = DEFAULT_LANDSCAPE_KEYBOARD_WIDTH_DP,
        /**
         * 横画面でのキーボード総高さ (dp)。左/右/下のどの配置でも適用される (横画面の時のみ)。
         * 大きいほどキーが押しやすいが、その分端末/GUI 領域が狭くなる。
         * 既定 320dp / 範囲 200-500dp。
         */
        val landscapeKeyboardHeightDp: Float = DEFAULT_LANDSCAPE_KEYBOARD_HEIGHT_DP,
        /**
         * 縦画面でのキーボード総高さ (dp)。横画面の [landscapeKeyboardHeightDp] とは別に保持し、
         * 画面の向きが変わると自動でそれぞれの値が適用される (毎回スライダーを直す手間をなくす)。
         * 既定 320dp / 範囲 200-460dp。
         */
        val portraitKeyboardHeightDp: Float = DEFAULT_PORTRAIT_KEYBOARD_HEIGHT_DP,
        /**
         * 下に置いたキーボードの幅 (画面幅に対する %)。縦画面用 (0.8.431)。
         * 100 = 従来どおり画面いっぱい。狭めると中央寄せになり、両脇が背景色で空く。
         * ⚠ 左右配置のときは使わない (そちらは [landscapeKeyboardWidthDp] が実寸で決める)。
         */
        val portraitKeyboardWidthPercent: Float = DEFAULT_KEYBOARD_WIDTH_PERCENT,
        /**
         * 全キーの字の大きさ (%・1.2.52)。100 = これまでと同じ。表示の大きい端末でキーの字が
         * 折り返して見切れるとき (利用者の指摘・Issue #10 の画面) に縮める。アプリ内キーボードと
         * OS のキーボードの全部の面に効く。キーごとの大きさはキー配列の編集で別に決める。
         */
        val keyLabelScalePercent: Float = DEFAULT_KEY_LABEL_SCALE_PERCENT,
        /**
         * 下に置いたキーボードの幅 (画面幅に対する %)。横画面・下配置用 (0.8.431)。
         * 縦とは別に持つ。横は画面が倍近く広く、同じ % でも指の届き方が別物になるため。
         */
        val landscapeBottomKeyboardWidthPercent: Float = DEFAULT_KEYBOARD_WIDTH_PERCENT,
        /**
         * 幅を 100% 未満にして浮かせたキーボードの位置 (0.9.1)。空いている範囲に対する割合で、
         * x は 0 = 左端 / 1 = 右端、y は 0 = 上端 / 1 = 下端。向きごとに別に持つ。
         */
        val portraitFloatingKeyboardX: Float = DEFAULT_FLOATING_KEYBOARD_X,
        val portraitFloatingKeyboardY: Float = DEFAULT_FLOATING_KEYBOARD_Y,
        val landscapeFloatingKeyboardX: Float = DEFAULT_FLOATING_KEYBOARD_X,
        val landscapeFloatingKeyboardY: Float = DEFAULT_FLOATING_KEYBOARD_Y,
        /**
         * 裏機能「エンジン選択」の解放フラグ。設定のバージョンを7回タップで true になる
         * (Android 開発者モードと同作法)。false の間はエンジン選択 UI を出さない。
         * これ自体は root 不要。chroot を選べるかは
         * 別途 [rootChrootUnlocked] (root セルフテスト成功) が要る。
         */
        val engineSelectorUnlocked: Boolean = false,
        /**
         * 裏機能「root で chroot 実行」の解放フラグ。7タップ時の root セルフテスト成功で true。
         * false の間は chroot エンジンを選択肢に出さない。
         */
        val rootChrootUnlocked: Boolean = false,
        /**
         * 端末セッションの実行エンジン。"z2k"(既定・非root・SIGSYS) / "z2root"(非root・自前 ptrace・設定で選ぶ) /
         * "chroot"(root)。chroot は [rootChrootUnlocked] が true のときだけ有効。
         * ⚠ 1.2.0 で既定を z2k にした (1.1.0〜1.1.5 も z2k、1.1.6〜1.1.134 は z2root)。保存した値はそのまま使う
         * ([resolveEngine])。z2root を保存している人 (自分で選んだ人) は z2root のまま。
         */
        val executionEngine: String = ENGINE_Z2K,
        /**
         * 外部 SD カード (`/storage/XXXX-XXXX`) を proot 内へ認識させるか。
         * ON のとき [com.zerotoship.z2term.storage.ExternalStorageDetector] が検出した
         * 物理ボリュームを `/sdcard_ext` (および同一の `/storage/XXXX-XXXX`) として
         * bind mount する。OFF (既定) では一切マウントしない (従来挙動と同じ)。
         */
        val externalStorageEnabled: Boolean = DEFAULT_EXTERNAL_STORAGE,
        /**
         * Android ホストの `/system` `/apex` を proot / chroot 内に bind するか (実験的)。
         * ON のとき proot に `-b /system -b /apex` を追加 (chroot 経路では `mount --bind` 相当) し、
         * PRoot 内から Android のリンカ (`/system/bin/linker64`) と ART ライブラリが見える状態になる。
         * これにより `lzhiyong/termux-ndk` の build-tools (aapt2/zipalign/aidl) のような
         * `INTERP=/system/bin/linker64` を要求する ARM aarch64 ELF が proot 内で動かせる
         * (= 端末内で Android アプリをビルドできる)。OFF (既定) では一切 bind せず従来挙動と同じ。
         * セキュリティ上の影響を理解した上で有効化すること。
         */
        val androidHostBindEnabled: Boolean = DEFAULT_ANDROID_HOST_BIND,
        /**
         * ツールバー (端末上部バー) のアイコン並び順。アクション id をカンマ区切りで保持する。
         * 空文字 = 既定順 (ReorderableToolbar 側で既定を補完)。長押しドラッグの並べ替えで更新。
         * 未知/欠落 id は表示側で既定順とマージするので、ボタン追加・削除があっても壊れない。
         */
        val toolbarOrder: String = "",
        /**
         * ツールバーで**隠している**ボタンのアクション id をカンマ区切りで保持する。
         * 空文字 = 全部出す (既定)。設定シートの「ツールバー」セクションから切り替える。
         * ボタンが増えても各自で減らせるようにするための指定で、⚙ 設定だけは隠せない
         * (隠すと設定画面へ戻れなくなるため。[com.zerotoship.z2term.ui.terminal.ToolbarButtons] 参照)。
         */
        val toolbarHidden: String = "",
        /**
         * 端末ログ (ツールバー ⚪) の保存先。**ホーム (`~`) からの相対パス**で持つ。
         * 端末からもファイラーからもすぐ触れるよう、既定は `~/z2term-log/`。
         * 記録の ON/OFF 自体はタブごとの状態なので永続化しない (アプリ再起動で必ず OFF)。
         */
        val sessionLogDir: String = DEFAULT_SESSION_LOG_DIR,
        /**
         * 端末ログのファイル名テンプレート。`{date}` = [sessionLogTimeFormat] で整形した日時、
         * `{tab}` = タブ名 (ファイル名に使えない文字は `_` に置換)。
         */
        val sessionLogNameTemplate: String = DEFAULT_SESSION_LOG_NAME,
        /** 端末ログのファイル名に埋める日時の書式 (`SimpleDateFormat` パターン)。 */
        val sessionLogTimeFormat: String = DEFAULT_SESSION_LOG_TIME,
        /**
         * 更新の APK を落とす場所 (絶対パス)。空ならアプリ内の作業場所に落として片付ける。
         * ⚠ ここを共有フォルダ (`/sdcard/Download` 等) にすると、落とした APK が
         * 他のアプリからも見える場所に残る。片付けの対象は `z2term-*.apk` だけ。
         */
        val updateDownloadDir: String = DEFAULT_UPDATE_DOWNLOAD_DIR,
        /**
         * 入れ替えが済んでも APK を残すか (既定は消す)。
         * ⚠ 「入れ終わったら消す」は入れ替えで自分が落とされると実行できないので、
         * 次の起動でも掃除する ([com.zerotoship.z2term.update.UpdateInstaller.cleanupDownloads])。
         */
        val updateKeepApk: Boolean = DEFAULT_UPDATE_KEEP_APK,
        /**
         * 記録を始めるとき、**それまで画面に出ていた分 (スクロールバック含む) も先頭に書く**か。
         * 既定 OFF (押した時点から先だけ)。ON にすると「あ、記録し忘れた」を後から拾える。
         */
        val sessionLogIncludeScrollback: Boolean = DEFAULT_SESSION_LOG_SCROLLBACK,
        /**
         * 同名のファイルがあったとき追記するか。既定 OFF = **毎回新しいファイル**
         * (同名なら `-2` `-3` を足す)。追記だと停止→再開の境目が分からなくなるため。
         */
        val sessionLogAppend: Boolean = DEFAULT_SESSION_LOG_APPEND,
        /**
         * 色や画面制御の指示 (エスケープシーケンス) を**そのまま残す**か。既定 OFF =
         * 人が読めるプレーンテキストに直して書く。ON は不具合報告用の生ログ。
         */
        val sessionLogRaw: Boolean = DEFAULT_SESSION_LOG_RAW,
        /**
         * 全画面表示 (alt screen) の間も書くか。既定 OFF。全画面 TUI は画面を組み立て直しながら
         * 描くので、平坦なテキストにしても意味のある内容にならず、ファイルだけが膨れるため。
         */
        val sessionLogAltScreen: Boolean = DEFAULT_SESSION_LOG_ALT_SCREEN,
        /** 再生用の記録 (asciicast v2) も取るか (1.2.72・ログのドライランの材料)。既定 OFF。 */
        val sessionLogReplay: Boolean = DEFAULT_SESSION_LOG_REPLAY,
        /**
         * 新しいタブが繋がったら、⚪ を押さなくても記録を始めるか (既定 OFF)。
         *
         * 「あとから見返そうとしたら録っていなかった」を無くすための設定。記録の ON/OFF 自体は
         * タブごとの状態で永続化しないが、**この設定は永続化する** — 自動開始は「毎回そうしたい」
         * という意思であって、そのタブだけの一時的な状態ではないため。
         */
        val sessionLogAutoStart: Boolean = DEFAULT_SESSION_LOG_AUTO_START,
        /**
         * 端末ログに書く前に、鍵・トークン・パスワードらしき部分を伏せ字にするか (既定 ON)。
         *
         * ⚠ **完全ではない** ([com.zerotoship.z2term.core.SecretMasker] を参照)。誤爆しない形が
         * はっきりしているものだけを対象にしており、独自形式の秘密は素通りする。それでも既定 ON
         * なのは、ログを人に見せる場面 (不具合報告・作業記録の共有) で最も多い漏れ方が
         * `TOKEN=...` と貼り付けた秘密鍵の 2 つで、そこは高い精度で潰せるため。
         */
        val sessionLogMaskSecrets: Boolean = DEFAULT_SESSION_LOG_MASK,
        /**
         * ログの各行の先頭に日時を付けるか (既定 OFF)。書式は固定長の
         * `[yyyy-MM-dd HH:mm:ss] `。⚠ **生ログ (raw) には効かない** — バイト列が
         * そのまま残ることが生ログの存在意義なので、1 バイトも足さない。
         */
        val sessionLogTimestamp: Boolean = DEFAULT_SESSION_LOG_TIMESTAMP,
        /**
         * z2root エンジンの syscall トレースログを出すか (開発者用・既定 OFF)。
         * ON のとき shared_home/z2root_trace.log に全 syscall を記録する。ログは膨大で
         * 容量を圧迫するため一般ユーザーは使わない。エンジン選択 (7タップ解放) と同じ場所に
         * トグルを置き、解放済みのときだけ表示する。
         */
        val traceLogEnabled: Boolean = DEFAULT_TRACE_LOG,
        /**
         * Kitty graphics protocol の **file/temp/shm 転送** (`t=f`/`t=t`/`t=s`) を許可するか。
         * 既定 OFF (= TUI からの任意ファイル読取を遮断)。 ON にするとセッション側で
         * ホスト/ゲストパス変換 + 実ファイル読込 + temp の自動 unlink を行う実体を
         * エミュレータに注入する。 OFF の間は parser が file/temp/shm をすべて破棄し
         * `a=q` も ENOTSUPPORTED を返す。
         */
        val kittyExternalFileEnabled: Boolean = DEFAULT_KITTY_EXTERNAL_FILE,
        /**
         * 画面タップ / 1 指ドラッグ / 1 指長押しを **SGR mouse protocol** (`?1006`) として
         * PTY へ送るか。 既定 OFF。 ON にすると TUI 側が `?1000`/`?1002`/`?1003`/`?1006` で
         * mouse capture を有効化した状態のとき以下を SGR (`\x1b[<n;col;row>M/m`) で送出する:
         *  - 1 指タップ → button 0 (左クリック相当) の press + release
         *  - 1 指長押し → button 2 (右クリック相当) の press + release
         *  - 1 指ドラッグ → button 32 (motion 修飾) を連発
         * OFF (既定) のときはタップ/長押し/ドラッグはすべて Z2Term 自身の操作 (フォーカス /
         * テキスト選択 / スクロール) に使う。 二本指スワイプ→ホイール (button 64/65) は
         * opt-in に関係なく従来通り mouse capture 中なら送出する。
         */
        val sgrMouseInputEnabled: Boolean = DEFAULT_SGR_MOUSE_INPUT,
        /** 端末の長い行を折り返さずに表示するのを標準にする。タブごとの一時的な切り替えはここに保存しない。 */
        val noWrap: Boolean = DEFAULT_NO_WRAP,
        /** 折り返しなしのときにプログラムへ伝える桁数 (1.2.16)。これより長い行はこの桁で折り返す。 */
        val noWrapCols: Int = DEFAULT_NO_WRAP_COLS,
        /**
         * コピーのとき、プログラムが画面の幅に合わせて入れた改行を外して 1 行にする (1.2.16・既定 OFF)。
         * 端末が自分で折り返した行は、この設定に関係なく前から 1 行でコピーしている。
         */
        val copyJoinFitted: Boolean = DEFAULT_COPY_JOIN_FITTED,
        /**
         * 常駐サーバー定義 (JSON 配列)。[com.zerotoship.z2term.settings.ServerEntry.decode] で
         * `List<ServerEntry>` に復元する。空文字 = 未設定。
         */
        val serverEntries: String = "",
        /**
         * 端末起動時 (BOOT_COMPLETED) に常駐サーバーを自動起動するか。ON かつ enabled な
         * サーバーがあれば、アプリを開かずに [com.zerotoship.z2term.service.ServerDaemonService] が
         * supervisor を立ち上げる。既定 OFF。
         */
        val serversAutostartOnBoot: Boolean = DEFAULT_SERVERS_AUTOSTART,
        /**
         * 常駐サーバーの **省電力モード**。ON のとき [com.zerotoship.z2term.service.ServerDaemonService] が
         * WakeLock / WifiLock を握らず、端末の Doze (深いスリープ) を許す。電池は減りにくくなるが、
         * 画面消灯中は外部からの着信が遅延・取りこぼすことがある (到達性より電池優先)。既定 OFF。
         */
        val serversLowPower: Boolean = DEFAULT_SERVERS_LOW_POWER,
        /**
         * 通知検知の有効化フラグ。ON かつ OS の「通知アクセス」許可があるとき、
         * [com.zerotoship.z2term.service.NotificationLogService] が受け取った通知を生のまま
         * `~/.z2term/notifications.jsonl` へ追記する。フィルタ・保存方針・配信は一切ハードコードせず、
         * 加工はユーザーがターミナル側で自由に行う **汎用の検知入口** (z2-notify の逆向き)。
         * 既定 OFF・完全ローカル・外部送信なし。
         */
        val notificationCaptureEnabled: Boolean = DEFAULT_NOTIFICATION_CAPTURE,
        /**
         * 通知ログを **ファイルに保存する**か。OFF にすると検知 (常駐) は続けたまま
         * `~/.z2term/notifications.jsonl` へは一切書かない (検知だけ使いたい場合・
         * 保存容量やプライバシーを気にする場合)。既定 ON = 従来どおり保存する。
         */
        val notificationLogEnabled: Boolean = DEFAULT_NOTIFICATION_LOG,
        /**
         * 通知ログの出力フォーマット **テンプレート**。ユーザーが自由に編集する。プレースホルダ
         * `{time}` `{ts}` `{pkg}` `{app}` `{title}` `{text}` `{category}` `{key}` と、改行 `\n`・
         * タブ `\t`・1 行化 `{text1}` `{title1}` (改行→空白) が使える。**空文字なら JSONL** (機械可読・既定)。
         * 置換は [com.zerotoship.z2term.service.NotificationLogService.render] が行う。
         */
        val notificationLogFormat: String = DEFAULT_NOTIFICATION_LOG_FORMAT,
        /**
         * 通知ログを **先頭追記** (新着が上) にするか。false で従来どおり末尾追記 (新着が下)。
         * true のとき [com.zerotoship.z2term.service.LogWriter] が既存内容を読んで書き直す。
         */
        val notificationLogPrepend: Boolean = DEFAULT_LOG_PREPEND,
        /**
         * 通知ログを何日分残すか (1.0.50)。0 = 無制限 (既定)。それより古い記録は、次に記録するときに
         * [com.zerotoship.z2term.service.LogRetention] が同じファイルから切り落とす。
         */
        val notificationLogKeepDays: Int = DEFAULT_LOG_KEEP_DAYS,
        /**
         * システムイベント検知の有効化フラグ。ON のとき [com.zerotoship.z2term.service.SystemEventService]
         * (opt-in の FG サービス) が常駐し、画面 ON/OFF・ロック解除・充電・電池残量・Wi‑Fi 接続などを
         * `~/.z2term/events.jsonl` へ追記する。通知検知 (z2-notify の逆向き) の姉妹機能で、加工はユーザーが
         * ターミナル側で自由に行う **汎用の検知入口**。既定 OFF・完全ローカル・外部送信なし。
         */
        val systemEventCaptureEnabled: Boolean = DEFAULT_SYSTEM_EVENT_CAPTURE,
        /**
         * 初回ガイド (最初の 3 枚) を出し終えたか。1 度きりの案内なので、**触ったら二度と出さない**。
         * 既定 false = まだ出していない。設定から false に戻せば、もう一度出せる。
         */
        val introDone: Boolean = false,
        /**
         * 保存された設定から作った値か (1.0.338)。既定 false = 読む前の既定値 (`Snapshot()`)。
         * `stateIn(initialValue = Snapshot())` の間は「まだ見ていない」などの印も既定値なので、それで出し分ける
         * 画面 (最初の 3 枚・OS 未導入の案内) は、これが true になるまで出さない (アプリを入れ替えた直後の起動・
         * タブを足した直後に一瞬出ていた)。
         */
        val loaded: Boolean = false,
        /**
         * 端末の上の「OS 未導入」の案内を ✕ で閉じたか (1.0.124)。OS を入れずに使う人には毎回邪魔になる。
         * ⚠ 閉じるのは端末の上だけ。⚙設定 の上部の案内は OS が入るまで残すので、入口は無くならない。
         */
        val noOsNoticeDismissed: Boolean = false,
        /**
         * 見ていないタブが合図 (BEL / OSC 9 / OSC 777) を出したら通知する (1.0.41)。既定 ON:
         * 合図は CLI が「呼んでいる」ときにだけ出すもので、誤報がほとんど無い。
         */
        val attentionSignal: Boolean = true,
        /**
         * 見ていないタブの出力が続いたあと [attentionSilenceSec] 秒止まったら通知する (1.0.41)。
         * 合図を出さない CLI 向け。長い処理の途中で出力が止まっただけでも出るので既定 OFF。
         */
        val attentionSilence: Boolean = false,
        val attentionSilenceSec: Int = DEFAULT_ATTENTION_SILENCE_SEC,
        /**
         * システムイベントログの出力フォーマット **テンプレート**。プレースホルダ `{time}` `{ts}`
         * `{event}` `{level}` `{ssid}` と、改行 `\n`・タブ `\t` が使える。**空文字なら JSONL** (既定)。
         * 置換は [com.zerotoship.z2term.service.SystemEventService.render] が行う。
         */
        val systemEventLogFormat: String = DEFAULT_SYSTEM_EVENT_LOG_FORMAT,
        /**
         * システムイベントログを **先頭追記** (新着が上) にするか。false で末尾追記 (新着が下)。
         * true のとき [com.zerotoship.z2term.service.LogWriter] が既存内容を読んで書き直す。
         */
        val systemEventLogPrepend: Boolean = DEFAULT_LOG_PREPEND,
        /**
         * 画面ロック解除の**失敗監視**フラグ。ON かつ端末管理者 (Device Admin) が有効なとき、
         * [com.zerotoship.z2term.service.PasswordWatchAdmin] がロック解除の失敗/成功を
         * `~/.z2term/events.jsonl` へ `unlock_failed` / `unlock_succeeded` として追記する。
         * 盗難・不正利用対策マクロ (失敗回数で通知・位置記録・警報など) の**検知入口**で、
         * 撮影や送信などのアクションはアプリ側でハードコードせずユーザーがマクロで組む。
         * 端末管理者権限は失敗回数の取得 (`watch-login`) にのみ使い、遠隔ロック/ワイプはしない。
         * 既定 OFF・完全ローカル・外部送信なし。
         */
        val unlockWatchEnabled: Boolean = DEFAULT_UNLOCK_WATCH,
        /**
         * SMS 受信検知の有効化フラグ。ON かつ OS の `RECEIVE_SMS` 許可があるとき、
         * [com.zerotoship.z2term.service.SmsLogReceiver] が受信 SMS を `~/.z2term/sms.jsonl` へ追記する。
         * 通知と違い SMS 本文は OS の機微通知伏せ字 (Android 15+) やロック状態の影響を受けないため、
         * ワンタイムパスワードを確実に取れる。通知検知の姉妹機能で加工はユーザーがターミナル側で行う。
         * 既定 OFF・完全ローカル・外部送信なし。
         */
        val smsCaptureEnabled: Boolean = DEFAULT_SMS_CAPTURE,
        /**
         * SMS ログの出力フォーマット **テンプレート**。プレースホルダ `{time}` `{ts}` `{from}` `{body}` と、
         * 改行 `\n`・タブ `\t`・1 行化 `{body1}` (改行→空白) が使える。**空文字なら JSONL** (機械可読・既定)。
         * 置換は [com.zerotoship.z2term.service.SmsLogReceiver.render] が行う。
         */
        val smsLogFormat: String = DEFAULT_SMS_LOG_FORMAT,
        /**
         * SMS ログを **先頭追記** (新着が上) にするか。false で末尾追記 (新着が下)。
         */
        val smsLogPrepend: Boolean = DEFAULT_LOG_PREPEND,
        /** SMS ログを何日分残すか (1.0.50)。0 = 無制限 (既定)。[notificationLogKeepDays] と同じ扱い。 */
        val smsLogKeepDays: Int = DEFAULT_LOG_KEEP_DAYS,
        /**
         * 定期バックアップを回すか (0.8.386)。ON のとき [autoBackupFolder] へ決まった日時に
         * 書き出し、[autoBackupKeep] 世代だけ残して古いものから消す
         * ([com.zerotoship.z2term.backup.AutoBackup])。
         *
         * ⚠ **自動で書き出すものに秘密 (SSH のパスワード・秘密鍵) は含めない**。含めるには
         * その合言葉を端末に置くことになり、「合言葉なしで秘密を出す経路は作らない」という
         * 手動書き出しの約束 ([com.zerotoship.z2term.backup.BackupManager]) が、端末を取られた
         * ときに意味を失う。秘密ごと持ち出したいときは手で 1 本作る。
         *
         * 秘密を含めないことと**中身を読まれないこと**は別なので、[autoBackupPassphrase] を
         * 決めれば書き出したファイルは暗号化される (0.8.452)。
         */
        val autoBackupEnabled: Boolean = false,
        /** 書き出し先フォルダ (SAF の tree URI 文字列)。空 = 未選択 = 回せない。 */
        val autoBackupFolder: String = "",
        /** 間隔。`daily` / `weekly` / `monthly`。 */
        val autoBackupInterval: String = DEFAULT_AUTO_BACKUP_INTERVAL,
        /** `weekly` のときの曜日 ([java.util.Calendar.DAY_OF_WEEK] と同じ 1=日 … 7=土)。 */
        val autoBackupDayOfWeek: Int = DEFAULT_AUTO_BACKUP_DOW,
        /** `monthly` のときの日。**1-28 だけ**選ばせる (29 以降は無い月がある)。 */
        val autoBackupDayOfMonth: Int = DEFAULT_AUTO_BACKUP_DOM,
        /** 書き出す時刻 (時。0-23)。 */
        val autoBackupHour: Int = DEFAULT_AUTO_BACKUP_HOUR,
        /** 書き出す時刻 (分。0-59)。 */
        val autoBackupMinute: Int = DEFAULT_AUTO_BACKUP_MINUTE,
        /** 残す世代数 (1-30)。超えたぶんは**古いものから**消す。 */
        val autoBackupKeep: Int = DEFAULT_AUTO_BACKUP_KEEP,
        /** 最後に走った時刻 (epoch ミリ秒)。0 = まだ一度も走っていない。 */
        val autoBackupLastAt: Long = 0L,
        /**
         * 最後の結果。`ok:<ファイル名>` / `err:<短い符丁>` / 空 = まだ無い。
         * **画面に出すのは符丁ではなく文言**なので、訳し分けは画面側で行う。
         */
        val autoBackupLastResult: String = "",
        /**
         * 定期バックアップの合言葉 (0.8.452)。**空 = 暗号化しない** (従来どおり平文の
         * format 1)。決めると、秘密を含めないまま目録以外の全体が暗号化される
         * ([com.zerotoship.z2term.backup.BackupArchive] の format 2)。
         *
         * ⚠ **DataStore には [com.zerotoship.z2term.channel.KeystoreCrypt] で包んで置く**
         * (SSH のパスワードと同じ扱い)。⚠ **持ち出しには載せない** ([EXPORT_EXCLUDE]) —
         * 載せると、その合言葉で開けるファイルの中に合言葉自身が入る。
         */
        val autoBackupPassphrase: String = "",
        /**
         * 通信量の上限に達したら z2term 自身の通信を止めるか (0.8.388・
         * [com.zerotoship.z2term.service.NetGuard])。
         *
         * ⚠ **止まるのは z2term の通信だけ**。ほかのアプリのモバイル通信は止まらない
         * (root なしで端末全体を止めるには VPN を張るしかなく、それは「ターミナルアプリが
         * 常時 VPN を占有する」という別の重さを持ち込む)。
         */
        val netLimitEnabled: Boolean = false,
        /** 上限 (MB)。既定 3000 = 3GB。 */
        val netLimitMb: Int = DEFAULT_NET_LIMIT_MB,
        /** 毎月の締め日 (1-28)。この日に使用量の数え直しが始まる。 */
        val netLimitResetDay: Int = DEFAULT_NET_LIMIT_RESET_DAY,
        /**
         * Wi-Fi を数に入れず、Wi-Fi につながっている間は止めないか (既定 ON)。
         * ⚠ OFF にすると Wi-Fi ぶんも合算して数え、つながり方に関係なく止める。
         */
        val netLimitWifiExempt: Boolean = DEFAULT_NET_LIMIT_WIFI_EXEMPT,
        /**
         * 上限に達したことを知らせた期間の開始時刻 (epoch ミリ秒)。0 = まだ知らせていない。
         * **同じ期間に二度は知らせない**ため (毎回の見張りで通知が積み上がると読まれなくなる)。
         */
        val netLimitNotifiedPeriod: Long = 0L,
        /**
         * アプリロック (0.8.421)。ON のとき、画面を出す前に**端末の本人確認**
         * (指紋/顔、無ければ画面ロックの PIN/パターン) を求める。既定 OFF。
         *
         * ⚠ **守れるのは「画面」だけ**。裏で走っているセッション・常駐サーバー・
         * `z2-session attach` はロック中も動き続ける (止めると自動化が壊れる)。
         * 端末を人に渡したときに**画面を見られない**ためのもので、遠隔からの侵入を
         * 防ぐものではない。docs にもそう書く。
         */
        val appLockEnabled: Boolean = DEFAULT_APP_LOCK,
        /**
         * ロックが掛かるまでの猶予 (秒)。**離れていた時間**がこれを超えたら次に戻るとき掛かる。
         *
         * `0` = すぐ (離れたら毎回) / `-1` = [APP_LOCK_GRACE_LAUNCH_ONLY] = アプリの起動時だけ。
         * ⚠ 起動時は猶予に関係なく必ず掛かる (猶予は「戻ってきたとき」の話)。
         */
        val appLockGraceSec: Int = DEFAULT_APP_LOCK_GRACE,
        /**
         * 開いたエッジパネルの**外側**を長押ししたら、そのパネルの設定を開くか (1.0.85・既定 ON)。
         * OFF でも、設定 › エッジパネル の入口と、パネルの ⚙ (表示していれば) からは開ける。
         * ⚠ パネルの中の空いたところの長押しはこの設定に関係なく開く (外側だけの話)。
         */
        val edgeOutsideLongPressSettings: Boolean = DEFAULT_EDGE_OUTSIDE_LONG_PRESS_SETTINGS,
        /**
         * フリーフォームで開いたアプリの窓をしまったら、アイコンにして画面に浮かべるか
         * ([com.zerotoship.z2term.edge.FreeformDock]、1.2.17・利用者の指定。既定 ON)。
         */
        val freeformDock: Boolean = DEFAULT_FREEFORM_DOCK,
        val sshResponsive: Boolean = false,
        val attachedFrame: Boolean = DEFAULT_ATTACHED_FRAME,
        /** しまったアプリのアイコン (1.2.50) を枠で囲むか (1.2.53 で切れるようにした。既定 ON)。 */
        val freeformIconFrame: Boolean = DEFAULT_FREEFORM_ICON_FRAME,
    )

    suspend fun setToolbarOrder(csv: String) {
        context.dataStore.edit { it[KEY_TOOLBAR_ORDER] = csv }
    }

    suspend fun setToolbarHidden(csv: String) {
        context.dataStore.edit { it[KEY_TOOLBAR_HIDDEN] = csv }
    }

    suspend fun setSessionLogDir(value: String) {
        context.dataStore.edit { it[KEY_SESSION_LOG_DIR] = value }
    }

    suspend fun setSessionLogNameTemplate(value: String) {
        context.dataStore.edit { it[KEY_SESSION_LOG_NAME] = value }
    }

    suspend fun setUpdateDownloadDir(value: String) {
        context.dataStore.edit { it[KEY_UPDATE_DOWNLOAD_DIR] = value }
    }

    suspend fun setUpdateKeepApk(value: Boolean) {
        context.dataStore.edit { it[KEY_UPDATE_KEEP_APK] = value }
    }

    suspend fun setSessionLogTimeFormat(value: String) {
        context.dataStore.edit { it[KEY_SESSION_LOG_TIME] = value }
    }

    suspend fun setSessionLogIncludeScrollback(value: Boolean) {
        context.dataStore.edit { it[KEY_SESSION_LOG_SCROLLBACK] = value }
    }

    suspend fun setSessionLogAppend(value: Boolean) {
        context.dataStore.edit { it[KEY_SESSION_LOG_APPEND] = value }
    }

    suspend fun setSessionLogRaw(value: Boolean) {
        context.dataStore.edit { it[KEY_SESSION_LOG_RAW] = value }
    }

    suspend fun setSessionLogReplay(value: Boolean) {
        context.dataStore.edit { it[KEY_SESSION_LOG_REPLAY] = value }
    }

    suspend fun setSessionLogAltScreen(value: Boolean) {
        context.dataStore.edit { it[KEY_SESSION_LOG_ALT_SCREEN] = value }
    }

    suspend fun setSessionLogAutoStart(value: Boolean) {
        context.dataStore.edit { it[KEY_SESSION_LOG_AUTO_START] = value }
    }

    suspend fun setSessionLogMaskSecrets(value: Boolean) {
        context.dataStore.edit { it[KEY_SESSION_LOG_MASK] = value }
    }

    suspend fun setSessionLogTimestamp(value: Boolean) {
        context.dataStore.edit { it[KEY_SESSION_LOG_TIMESTAMP] = value }
    }

    suspend fun setGuiMagnification(value: Float) {
        context.dataStore.edit {
            it[KEY_GUI_MAGNIFICATION] = value.coerceIn(MIN_GUI_MAGNIFICATION, MAX_GUI_MAGNIFICATION)
        }
    }

    suspend fun setGuiHoldRingDelayMs(value: Int) {
        context.dataStore.edit {
            it[KEY_GUI_HOLD_RING_DELAY] = value.coerceIn(MIN_GUI_HOLD_RING_DELAY_MS, MAX_GUI_HOLD_RING_DELAY_MS)
        }
    }

    suspend fun setGuiAnchorDelayMs(value: Int) {
        context.dataStore.edit {
            it[KEY_GUI_ANCHOR_DELAY] = value.coerceIn(MIN_GUI_ANCHOR_DELAY_MS, MAX_GUI_ANCHOR_DELAY_MS)
        }
    }

    suspend fun setGuiHoldRingMs(value: Int) {
        context.dataStore.edit {
            it[KEY_GUI_HOLD_RING] = value.coerceIn(MIN_GUI_HOLD_RING_MS, MAX_GUI_HOLD_RING_MS)
        }
    }

    suspend fun setGuiPointerSpeed(value: Float) {
        context.dataStore.edit {
            it[KEY_GUI_POINTER_SPEED] = value.coerceIn(MIN_GUI_POINTER_SPEED, MAX_GUI_POINTER_SPEED)
        }
    }

    suspend fun setGuiDoubleTapMs(value: Int) {
        context.dataStore.edit { it[KEY_GUI_DOUBLE_TAP] = value.coerceIn(MIN_GUI_DOUBLE_TAP_MS, MAX_GUI_DOUBLE_TAP_MS) }
    }

    suspend fun setGuiMultiTapMs(value: Int) {
        context.dataStore.edit { it[KEY_GUI_MULTI_TAP] = value.coerceIn(MIN_GUI_MULTI_TAP_MS, MAX_GUI_MULTI_TAP_MS) }
    }

    suspend fun setGuiScrollSpeed(value: Float) {
        context.dataStore.edit { it[KEY_GUI_SCROLL_SPEED] = value.coerceIn(MIN_GUI_SCROLL_SPEED, MAX_GUI_SCROLL_SPEED) }
    }

    suspend fun setGuiScrollReverse(value: Boolean) {
        context.dataStore.edit { it[KEY_GUI_SCROLL_REVERSE] = value }
    }

    suspend fun setGuiScrollFling(value: Boolean) {
        context.dataStore.edit { it[KEY_GUI_SCROLL_FLING] = value }
    }

    suspend fun setGuiGestures(encoded: String) {
        context.dataStore.edit { it[KEY_GUI_GESTURES] = encoded }
    }

    /**
     * GUI のタッチ操作を既定へ戻す (1.1.118・利用者の要望)。ジェスチャーの割り当てに加えて、
     * 長押しの時間・ダブルタップの間隔・叩いたの長さ・ポインターの速さと加速・
     * スクロールの速さと向き (1.1.119) も最初の値にする。
     *
     * ⚠ キーを消すのではなく**既定値を書く** — 消すと持ち出した設定にその項目が載らず、
     * 前の設定を戻したときに「既定へ戻した」ことが上書きされない ([PrefsPortable.applyTo] は
     * 載っている項目しか書かない)。
     */
    suspend fun resetGuiTouch() {
        context.dataStore.edit {
            it[KEY_GUI_GESTURES] = ""
            it[KEY_GUI_HOLD_RING_DELAY] = DEFAULT_GUI_HOLD_RING_DELAY_MS
            it[KEY_GUI_HOLD_RING] = DEFAULT_GUI_HOLD_RING_MS
            it[KEY_GUI_ANCHOR_DELAY] = DEFAULT_GUI_ANCHOR_DELAY_MS
            it[KEY_GUI_DOUBLE_TAP] = DEFAULT_GUI_DOUBLE_TAP_MS
            it[KEY_GUI_MULTI_TAP] = DEFAULT_GUI_MULTI_TAP_MS
            it[KEY_GUI_SCROLL_SPEED] = DEFAULT_GUI_SCROLL_SPEED
            it[KEY_GUI_SCROLL_REVERSE] = false
            it[KEY_GUI_SCROLL_FLING] = true
            it[KEY_GUI_POINTER_SPEED] = DEFAULT_GUI_POINTER_SPEED
            it[KEY_GUI_POINTER_ACCEL] = DEFAULT_GUI_POINTER_ACCEL
        }
    }

    suspend fun setGuiPointerAccel(value: Int) {
        context.dataStore.edit { it[KEY_GUI_POINTER_ACCEL] = value.coerceIn(0, MAX_GUI_POINTER_ACCEL) }
    }

    val flow: Flow<Snapshot> = context.dataStore.data.map { p ->
        Snapshot(
            themeName = p[KEY_THEME_NAME] ?: DEFAULT_THEME,
            fontSizeSp = p[KEY_FONT_SIZE] ?: DEFAULT_FONT_SIZE_SP,
            scrollbackLines = p[KEY_SCROLLBACK] ?: DEFAULT_SCROLLBACK_LINES,
            tabWidthDp = p[KEY_TAB_WIDTH_DP]?.coerceIn(MIN_TAB_WIDTH_DP, MAX_TAB_WIDTH_DP) ?: TAB_WIDTH_AUTO,
            groupMaxTabs = (p[KEY_GROUP_MAX_TABS] ?: DEFAULT_GROUP_MAX_TABS).coerceIn(MIN_GROUP_MAX_TABS, MAX_GROUP_MAX_TABS),
            distroId = p[KEY_DISTRO_ID] ?: DEFAULT_DISTRO,
            fontId = p[KEY_FONT_ID] ?: DEFAULT_FONT,
            keyboardFontId = p[KEY_KEYBOARD_FONT_ID] ?: DEFAULT_FONT,
            ambiguousAsWide = p[KEY_AMBIGUOUS_WIDE] ?: DEFAULT_AMBIGUOUS_AS_WIDE,
            initCommand = p[KEY_INIT_COMMAND] ?: "",
            keyboardStyleId = p[KEY_KEYBOARD_STYLE] ?: DEFAULT_KEYBOARD_STYLE,
            keyboardMode = p[KEY_KEYBOARD_MODE] ?: DEFAULT_KEYBOARD_MODE,
            // ⚠ 旧 `ime_japanese_mode` からの読み替え。新しいキーが無いユーザーは
            // 真偽値の方を見て、かな面 / 英字面に対応付ける (面の設定を失わせない)。
            imeFace = p[KEY_IME_FACE]
                ?: if (p[KEY_IME_JAPANESE_MODE] == true) FACE_ID_KANA else DEFAULT_IME_FACE,
            keyboardNumberFace = p[KEY_KEYBOARD_NUMBER_FACE] ?: DEFAULT_KEYBOARD_NUMBER_FACE,
            imePrediction = p[KEY_IME_PREDICTION] ?: DEFAULT_IME_PREDICTION,
            keyboardFaceOrder = p[KEY_KEYBOARD_FACE_ORDER] ?: DEFAULT_KEYBOARD_FACE_ORDER,
            keyboardFaceEnabledIds = p[KEY_KEYBOARD_FACE_ENABLED] ?: "",
            keyboardLayoutsJson = p[KEY_KEYBOARD_LAYOUTS] ?: "",
            keyboardLayoutActiveId = p[KEY_KEYBOARD_LAYOUT_ACTIVE] ?: "",
            keepAliveService = p[KEY_KEEP_ALIVE] ?: DEFAULT_KEEP_ALIVE,
            keepScreenOn = p[KEY_KEEP_SCREEN_ON] ?: DEFAULT_KEEP_SCREEN_ON,
            // キーが無い = 一度も触っていない or 「戻す」を押した = OS に任せる。
            screenBrightness = p[KEY_SCREEN_BRIGHTNESS],
            specialKeyBar = p[KEY_SPECIAL_KEY_BAR] ?: DEFAULT_SPECIAL_KEY_BAR,
            specialKeyLayoutJson = p[KEY_SPECIAL_KEY_LAYOUT] ?: "",
            confirmBeforeDownload = p[KEY_CONFIRM_DOWNLOAD] ?: DEFAULT_CONFIRM_DOWNLOAD,
            guiAudioEnabled = p[KEY_GUI_AUDIO] ?: DEFAULT_GUI_AUDIO,
            guiDirect = p[KEY_GUI_DIRECT] ?: true, // 1.1.107 から既定 ON。自分で OFF にした人はそのまま
            guiSize = GuiSize.normalize(p[KEY_GUI_SIZE]),
            guiSizeMagnification = (p[KEY_GUI_SIZE_MAGNIFICATION] ?: DEFAULT_GUI_SIZE_MAGNIFICATION)
                .coerceIn(MIN_GUI_MAGNIFICATION, MAX_GUI_MAGNIFICATION),
            guiMagnification = p[KEY_GUI_MAGNIFICATION] ?: DEFAULT_GUI_MAGNIFICATION,
            guiHoldRingDelayMs = (p[KEY_GUI_HOLD_RING_DELAY] ?: DEFAULT_GUI_HOLD_RING_DELAY_MS)
                .coerceIn(MIN_GUI_HOLD_RING_DELAY_MS, MAX_GUI_HOLD_RING_DELAY_MS),
            guiHoldRingMs = (p[KEY_GUI_HOLD_RING] ?: DEFAULT_GUI_HOLD_RING_MS)
                .coerceIn(MIN_GUI_HOLD_RING_MS, MAX_GUI_HOLD_RING_MS),
            guiAnchorDelayMs = (p[KEY_GUI_ANCHOR_DELAY] ?: DEFAULT_GUI_ANCHOR_DELAY_MS)
                .coerceIn(MIN_GUI_ANCHOR_DELAY_MS, MAX_GUI_ANCHOR_DELAY_MS),
            guiPointerSpeed = (p[KEY_GUI_POINTER_SPEED] ?: DEFAULT_GUI_POINTER_SPEED)
                .coerceIn(MIN_GUI_POINTER_SPEED, MAX_GUI_POINTER_SPEED),
            guiPointerAccel = (p[KEY_GUI_POINTER_ACCEL] ?: DEFAULT_GUI_POINTER_ACCEL).coerceIn(0, MAX_GUI_POINTER_ACCEL),
            guiGestures = p[KEY_GUI_GESTURES] ?: "",
            guiDoubleTapMs = (p[KEY_GUI_DOUBLE_TAP] ?: DEFAULT_GUI_DOUBLE_TAP_MS)
                .coerceIn(MIN_GUI_DOUBLE_TAP_MS, MAX_GUI_DOUBLE_TAP_MS),
            guiMultiTapMs = (p[KEY_GUI_MULTI_TAP] ?: DEFAULT_GUI_MULTI_TAP_MS)
                .coerceIn(MIN_GUI_MULTI_TAP_MS, MAX_GUI_MULTI_TAP_MS),
            guiScrollSpeed = (p[KEY_GUI_SCROLL_SPEED] ?: DEFAULT_GUI_SCROLL_SPEED)
                .coerceIn(MIN_GUI_SCROLL_SPEED, MAX_GUI_SCROLL_SPEED),
            guiScrollReverse = p[KEY_GUI_SCROLL_REVERSE] ?: false,
            guiScrollFling = p[KEY_GUI_SCROLL_FLING] ?: true,
            landscapeKeyboardPosition = p[KEY_LANDSCAPE_KB_POS] ?: DEFAULT_LANDSCAPE_KEYBOARD_POSITION,
            landscapeRailPosition = p[KEY_LANDSCAPE_RAIL_POS] ?: DEFAULT_LANDSCAPE_RAIL_POSITION,
            landscapeKeyboardWidthDp = p[KEY_LANDSCAPE_KB_WIDTH] ?: DEFAULT_LANDSCAPE_KEYBOARD_WIDTH_DP,
            landscapeKeyboardHeightDp = p[KEY_LANDSCAPE_KB_HEIGHT] ?: DEFAULT_LANDSCAPE_KEYBOARD_HEIGHT_DP,
            portraitKeyboardHeightDp = p[KEY_PORTRAIT_KB_HEIGHT] ?: DEFAULT_PORTRAIT_KEYBOARD_HEIGHT_DP,
            portraitKeyboardWidthPercent = p[KEY_PORTRAIT_KB_WIDTH_PCT] ?: DEFAULT_KEYBOARD_WIDTH_PERCENT,
            keyLabelScalePercent = (p[KEY_KEY_LABEL_SCALE_PCT] ?: DEFAULT_KEY_LABEL_SCALE_PERCENT)
                .coerceIn(MIN_KEY_LABEL_SCALE_PERCENT, MAX_KEY_LABEL_SCALE_PERCENT),
            landscapeBottomKeyboardWidthPercent =
                p[KEY_LANDSCAPE_BOTTOM_KB_WIDTH_PCT] ?: DEFAULT_KEYBOARD_WIDTH_PERCENT,
            portraitFloatingKeyboardX = p[KEY_PORTRAIT_FLOAT_KB_X] ?: DEFAULT_FLOATING_KEYBOARD_X,
            portraitFloatingKeyboardY = p[KEY_PORTRAIT_FLOAT_KB_Y] ?: DEFAULT_FLOATING_KEYBOARD_Y,
            landscapeFloatingKeyboardX = p[KEY_LANDSCAPE_FLOAT_KB_X] ?: DEFAULT_FLOATING_KEYBOARD_X,
            landscapeFloatingKeyboardY = p[KEY_LANDSCAPE_FLOAT_KB_Y] ?: DEFAULT_FLOATING_KEYBOARD_Y,
            engineSelectorUnlocked = p[KEY_ENGINE_UNLOCKED] ?: false,
            rootChrootUnlocked = p[KEY_ROOT_UNLOCKED] ?: false,
            executionEngine = resolveEngine(p[KEY_ENGINE]),
            externalStorageEnabled = p[KEY_EXTERNAL_STORAGE] ?: DEFAULT_EXTERNAL_STORAGE,
            androidHostBindEnabled = p[KEY_ANDROID_HOST_BIND] ?: DEFAULT_ANDROID_HOST_BIND,
            toolbarOrder = p[KEY_TOOLBAR_ORDER] ?: "",
            toolbarHidden = p[KEY_TOOLBAR_HIDDEN] ?: "",
            sessionLogDir = p[KEY_SESSION_LOG_DIR] ?: DEFAULT_SESSION_LOG_DIR,
            sessionLogNameTemplate = p[KEY_SESSION_LOG_NAME] ?: DEFAULT_SESSION_LOG_NAME,
            sessionLogTimeFormat = p[KEY_SESSION_LOG_TIME] ?: DEFAULT_SESSION_LOG_TIME,
            updateDownloadDir = p[KEY_UPDATE_DOWNLOAD_DIR] ?: DEFAULT_UPDATE_DOWNLOAD_DIR,
            updateKeepApk = p[KEY_UPDATE_KEEP_APK] ?: DEFAULT_UPDATE_KEEP_APK,
            sessionLogIncludeScrollback = p[KEY_SESSION_LOG_SCROLLBACK] ?: DEFAULT_SESSION_LOG_SCROLLBACK,
            sessionLogAppend = p[KEY_SESSION_LOG_APPEND] ?: DEFAULT_SESSION_LOG_APPEND,
            sessionLogRaw = p[KEY_SESSION_LOG_RAW] ?: DEFAULT_SESSION_LOG_RAW,
            sessionLogAltScreen = p[KEY_SESSION_LOG_ALT_SCREEN] ?: DEFAULT_SESSION_LOG_ALT_SCREEN,
            sessionLogReplay = p[KEY_SESSION_LOG_REPLAY] ?: DEFAULT_SESSION_LOG_REPLAY,
            sessionLogAutoStart = p[KEY_SESSION_LOG_AUTO_START] ?: DEFAULT_SESSION_LOG_AUTO_START,
            sessionLogMaskSecrets = p[KEY_SESSION_LOG_MASK] ?: DEFAULT_SESSION_LOG_MASK,
            sessionLogTimestamp = p[KEY_SESSION_LOG_TIMESTAMP] ?: DEFAULT_SESSION_LOG_TIMESTAMP,
            traceLogEnabled = p[KEY_TRACE_LOG] ?: DEFAULT_TRACE_LOG,
            kittyExternalFileEnabled = p[KEY_KITTY_EXTERNAL_FILE] ?: DEFAULT_KITTY_EXTERNAL_FILE,
            sgrMouseInputEnabled = p[KEY_SGR_MOUSE_INPUT] ?: DEFAULT_SGR_MOUSE_INPUT,
            noWrap = p[KEY_NO_WRAP] ?: DEFAULT_NO_WRAP,
            noWrapCols = (p[KEY_NO_WRAP_COLS] ?: DEFAULT_NO_WRAP_COLS).coerceIn(MIN_NO_WRAP_COLS, MAX_NO_WRAP_COLS),
            copyJoinFitted = p[KEY_COPY_JOIN_FITTED] ?: DEFAULT_COPY_JOIN_FITTED,
            serverEntries = p[KEY_SERVER_ENTRIES] ?: "",
            serversAutostartOnBoot = p[KEY_SERVERS_AUTOSTART] ?: DEFAULT_SERVERS_AUTOSTART,
            serversLowPower = p[KEY_SERVERS_LOW_POWER] ?: DEFAULT_SERVERS_LOW_POWER,
            notificationCaptureEnabled = p[KEY_NOTIFICATION_CAPTURE] ?: DEFAULT_NOTIFICATION_CAPTURE,
            notificationLogEnabled = p[KEY_NOTIFICATION_LOG] ?: DEFAULT_NOTIFICATION_LOG,
            notificationLogFormat = p[KEY_NOTIFICATION_LOG_FORMAT] ?: DEFAULT_NOTIFICATION_LOG_FORMAT,
            notificationLogPrepend = p[KEY_NOTIFICATION_LOG_PREPEND] ?: DEFAULT_LOG_PREPEND,
            notificationLogKeepDays = (p[KEY_NOTIFICATION_LOG_KEEP_DAYS] ?: DEFAULT_LOG_KEEP_DAYS).coerceAtLeast(0),
            systemEventCaptureEnabled = p[KEY_SYSTEM_EVENT_CAPTURE] ?: DEFAULT_SYSTEM_EVENT_CAPTURE,
            introDone = p[KEY_INTRO_DONE] ?: false,
            loaded = true,
            noOsNoticeDismissed = p[KEY_NO_OS_NOTICE_DISMISSED] ?: false,
            attentionSignal = p[KEY_ATTENTION_SIGNAL] ?: true,
            attentionSilence = p[KEY_ATTENTION_SILENCE] ?: false,
            attentionSilenceSec = (p[KEY_ATTENTION_SILENCE_SEC] ?: DEFAULT_ATTENTION_SILENCE_SEC)
                .coerceIn(MIN_ATTENTION_SILENCE_SEC, MAX_ATTENTION_SILENCE_SEC),
            systemEventLogFormat = p[KEY_SYSTEM_EVENT_LOG_FORMAT] ?: DEFAULT_SYSTEM_EVENT_LOG_FORMAT,
            systemEventLogPrepend = p[KEY_SYSTEM_EVENT_LOG_PREPEND] ?: DEFAULT_LOG_PREPEND,
            unlockWatchEnabled = p[KEY_UNLOCK_WATCH] ?: DEFAULT_UNLOCK_WATCH,
            smsCaptureEnabled = p[KEY_SMS_CAPTURE] ?: DEFAULT_SMS_CAPTURE,
            smsLogFormat = p[KEY_SMS_LOG_FORMAT] ?: DEFAULT_SMS_LOG_FORMAT,
            smsLogPrepend = p[KEY_SMS_LOG_PREPEND] ?: DEFAULT_LOG_PREPEND,
            smsLogKeepDays = (p[KEY_SMS_LOG_KEEP_DAYS] ?: DEFAULT_LOG_KEEP_DAYS).coerceAtLeast(0),
            autoBackupEnabled = p[KEY_AUTO_BACKUP] ?: false,
            autoBackupFolder = p[KEY_AUTO_BACKUP_FOLDER] ?: "",
            autoBackupInterval = p[KEY_AUTO_BACKUP_INTERVAL] ?: DEFAULT_AUTO_BACKUP_INTERVAL,
            autoBackupDayOfWeek = p[KEY_AUTO_BACKUP_DOW] ?: DEFAULT_AUTO_BACKUP_DOW,
            autoBackupDayOfMonth = p[KEY_AUTO_BACKUP_DOM] ?: DEFAULT_AUTO_BACKUP_DOM,
            autoBackupHour = p[KEY_AUTO_BACKUP_HOUR] ?: DEFAULT_AUTO_BACKUP_HOUR,
            autoBackupMinute = p[KEY_AUTO_BACKUP_MINUTE] ?: DEFAULT_AUTO_BACKUP_MINUTE,
            autoBackupKeep = p[KEY_AUTO_BACKUP_KEEP] ?: DEFAULT_AUTO_BACKUP_KEEP,
            autoBackupLastAt = p[KEY_AUTO_BACKUP_LAST_AT] ?: 0L,
            autoBackupLastResult = p[KEY_AUTO_BACKUP_LAST_RESULT] ?: "",
            // 鍵が消えている (ファクトリリセット等) なら空 = 暗号化なしへ倒す。読めない
            // 合言葉で暗号化すると、戻せないファイルを積み続けることになる。
            autoBackupPassphrase = runCatching {
                KeystoreCrypt.decrypt(p[KEY_AUTO_BACKUP_PASSPHRASE] ?: "")
            }.getOrDefault(""),
            netLimitEnabled = p[KEY_NET_LIMIT] ?: false,
            netLimitMb = p[KEY_NET_LIMIT_MB] ?: DEFAULT_NET_LIMIT_MB,
            netLimitResetDay = p[KEY_NET_LIMIT_RESET_DAY] ?: DEFAULT_NET_LIMIT_RESET_DAY,
            netLimitWifiExempt = p[KEY_NET_LIMIT_WIFI_EXEMPT] ?: DEFAULT_NET_LIMIT_WIFI_EXEMPT,
            netLimitNotifiedPeriod = p[KEY_NET_LIMIT_NOTIFIED] ?: 0L,
            appLockEnabled = p[KEY_APP_LOCK] ?: DEFAULT_APP_LOCK,
            appLockGraceSec = p[KEY_APP_LOCK_GRACE] ?: DEFAULT_APP_LOCK_GRACE,
            edgeOutsideLongPressSettings = p[KEY_EDGE_OUTSIDE_LONG_PRESS_SETTINGS]
                ?: DEFAULT_EDGE_OUTSIDE_LONG_PRESS_SETTINGS,
            freeformDock = p[KEY_FREEFORM_DOCK] ?: DEFAULT_FREEFORM_DOCK,
            sshResponsive = p[KEY_SSH_RESPONSIVE] ?: false,
            attachedFrame = p[KEY_ATTACHED_FRAME] ?: DEFAULT_ATTACHED_FRAME,
            freeformIconFrame = p[KEY_FREEFORM_ICON_FRAME] ?: DEFAULT_FREEFORM_ICON_FRAME
        )
    }.onEach { lastKnown = it }

    // --- 定期バックアップ (0.8.386) ---
    //
    // ⚠ 予約 (AlarmManager) の貼り直しはここでは行わない。設定を書くのと予約を置くのは
    // 別の仕事で、混ぜると「設定を戻したら予約も勝手に動いた」が起きる。呼び元が書き終えて
    // から [com.zerotoship.z2term.backup.AutoBackup.schedule] を 1 回呼ぶ。

    suspend fun setAutoBackupEnabled(enabled: Boolean) {
        context.dataStore.edit { it[KEY_AUTO_BACKUP] = enabled }
    }

    suspend fun setAutoBackupFolder(treeUri: String) {
        context.dataStore.edit { it[KEY_AUTO_BACKUP_FOLDER] = treeUri }
    }

    /** 日時と世代数はまとめて 1 回で書く (画面の「保存」1 回 = 書き込み 1 回)。 */
    suspend fun setAutoBackupSchedule(
        interval: String,
        dayOfWeek: Int,
        dayOfMonth: Int,
        hour: Int,
        minute: Int,
        keep: Int
    ) {
        context.dataStore.edit {
            it[KEY_AUTO_BACKUP_INTERVAL] = interval
            it[KEY_AUTO_BACKUP_DOW] = dayOfWeek
            it[KEY_AUTO_BACKUP_DOM] = dayOfMonth
            it[KEY_AUTO_BACKUP_HOUR] = hour
            it[KEY_AUTO_BACKUP_MINUTE] = minute
            it[KEY_AUTO_BACKUP_KEEP] = keep
        }
    }

    /** 走った結果を残す (画面の「最後の書き出し」に出す)。 */
    suspend fun setAutoBackupResult(at: Long, result: String) {
        context.dataStore.edit {
            it[KEY_AUTO_BACKUP_LAST_AT] = at
            it[KEY_AUTO_BACKUP_LAST_RESULT] = result
        }
    }

    /** 定期バックアップの合言葉を決める (空 = 暗号化しない)。⚠ 置くのは暗号化した形だけ。 */
    suspend fun setAutoBackupPassphrase(passphrase: String) {
        val stored = if (passphrase.isEmpty()) "" else KeystoreCrypt.encrypt(passphrase)
        context.dataStore.edit { it[KEY_AUTO_BACKUP_PASSPHRASE] = stored }
    }

    // --- 通信量の上限 (0.8.388) ---

    suspend fun setNetLimitEnabled(enabled: Boolean) {
        context.dataStore.edit { it[KEY_NET_LIMIT] = enabled }
    }

    suspend fun setNetLimitMb(mb: Int) {
        context.dataStore.edit { it[KEY_NET_LIMIT_MB] = mb }
    }

    suspend fun setNetLimitResetDay(day: Int) {
        context.dataStore.edit { it[KEY_NET_LIMIT_RESET_DAY] = day }
    }

    suspend fun setNetLimitWifiExempt(exempt: Boolean) {
        context.dataStore.edit { it[KEY_NET_LIMIT_WIFI_EXEMPT] = exempt }
    }

    /** 「もう知らせた」印。期間が変われば 0 に戻して、次の期間ではまた 1 回だけ知らせる。 */
    suspend fun setNetLimitNotifiedPeriod(periodStart: Long) {
        context.dataStore.edit { it[KEY_NET_LIMIT_NOTIFIED] = periodStart }
    }

    suspend fun setSmsCaptureEnabled(enabled: Boolean) {
        context.dataStore.edit { it[KEY_SMS_CAPTURE] = enabled }
    }

    suspend fun setSmsLogFormat(template: String) {
        context.dataStore.edit { it[KEY_SMS_LOG_FORMAT] = template }
    }

    suspend fun setSmsLogPrepend(enabled: Boolean) {
        context.dataStore.edit { it[KEY_SMS_LOG_PREPEND] = enabled }
    }

    suspend fun setSmsLogKeepDays(days: Int) {
        context.dataStore.edit { it[KEY_SMS_LOG_KEEP_DAYS] = days.coerceAtLeast(0) }
    }

    suspend fun setNotificationCaptureEnabled(enabled: Boolean) {
        context.dataStore.edit { it[KEY_NOTIFICATION_CAPTURE] = enabled }
    }

    suspend fun setNotificationLogEnabled(enabled: Boolean) {
        context.dataStore.edit { it[KEY_NOTIFICATION_LOG] = enabled }
    }

    suspend fun setNotificationLogFormat(template: String) {
        context.dataStore.edit { it[KEY_NOTIFICATION_LOG_FORMAT] = template }
    }

    suspend fun setNotificationLogPrepend(enabled: Boolean) {
        context.dataStore.edit { it[KEY_NOTIFICATION_LOG_PREPEND] = enabled }
    }

    suspend fun setNotificationLogKeepDays(days: Int) {
        context.dataStore.edit { it[KEY_NOTIFICATION_LOG_KEEP_DAYS] = days.coerceAtLeast(0) }
    }

    suspend fun setSystemEventCaptureEnabled(enabled: Boolean) {
        context.dataStore.edit { it[KEY_SYSTEM_EVENT_CAPTURE] = enabled }
    }

    /** 初回ガイドを出し終えた (または「もう出さない」を選んだ) ことを覚える。 */
    suspend fun setIntroDone(done: Boolean) {
        context.dataStore.edit { it[KEY_INTRO_DONE] = done }
    }

    /** 端末の上の「OS 未導入」の案内を閉じたことを覚える。 */
    suspend fun setNoOsNoticeDismissed(dismissed: Boolean) {
        context.dataStore.edit { it[KEY_NO_OS_NOTICE_DISMISSED] = dismissed }
    }

    suspend fun setAttentionSignal(enabled: Boolean) {
        context.dataStore.edit { it[KEY_ATTENTION_SIGNAL] = enabled }
    }

    suspend fun setAttentionSilence(enabled: Boolean) {
        context.dataStore.edit { it[KEY_ATTENTION_SILENCE] = enabled }
    }

    suspend fun setAttentionSilenceSec(seconds: Int) {
        context.dataStore.edit { it[KEY_ATTENTION_SILENCE_SEC] = seconds.coerceIn(MIN_ATTENTION_SILENCE_SEC, MAX_ATTENTION_SILENCE_SEC) }
    }

    /** 設定をまるごと JSON にする (持ち出し用・0.8.239)。 */
    suspend fun exportRaw(): String =
        PrefsPortable.toJson(context.dataStore.data.first(), EXPORT_EXCLUDE)

    /** 持ち出した設定を書き戻す (既存は消さず、あるものだけ更新する)。 */
    suspend fun importRaw(json: String) {
        context.dataStore.edit { PrefsPortable.applyTo(it, json, EXPORT_EXCLUDE) }
    }

    suspend fun setSystemEventLogFormat(template: String) {
        context.dataStore.edit { it[KEY_SYSTEM_EVENT_LOG_FORMAT] = template }
    }

    suspend fun setSystemEventLogPrepend(enabled: Boolean) {
        context.dataStore.edit { it[KEY_SYSTEM_EVENT_LOG_PREPEND] = enabled }
    }

    suspend fun setUnlockWatchEnabled(enabled: Boolean) {
        context.dataStore.edit { it[KEY_UNLOCK_WATCH] = enabled }
    }

    suspend fun setServerEntries(json: String) {
        context.dataStore.edit { it[KEY_SERVER_ENTRIES] = json }
    }

    suspend fun setServersAutostartOnBoot(enabled: Boolean) {
        context.dataStore.edit { it[KEY_SERVERS_AUTOSTART] = enabled }
    }

    suspend fun setServersLowPower(enabled: Boolean) {
        context.dataStore.edit { it[KEY_SERVERS_LOW_POWER] = enabled }
    }

    suspend fun setAppLockEnabled(enabled: Boolean) {
        context.dataStore.edit { it[KEY_APP_LOCK] = enabled }
    }

    suspend fun setAppLockGraceSec(seconds: Int) {
        context.dataStore.edit { it[KEY_APP_LOCK_GRACE] = seconds }
    }

    suspend fun setEdgeOutsideLongPressSettings(enabled: Boolean) {
        context.dataStore.edit { it[KEY_EDGE_OUTSIDE_LONG_PRESS_SETTINGS] = enabled }
    }

    suspend fun setFreeformDock(enabled: Boolean) {
        context.dataStore.edit { it[KEY_FREEFORM_DOCK] = enabled }
    }

    suspend fun setSshResponsive(enabled: Boolean) {
        context.dataStore.edit { it[KEY_SSH_RESPONSIVE] = enabled }
    }

    suspend fun setAttachedFrame(enabled: Boolean) {
        context.dataStore.edit { it[KEY_ATTACHED_FRAME] = enabled }
    }

    suspend fun setFreeformIconFrame(enabled: Boolean) {
        context.dataStore.edit { it[KEY_FREEFORM_ICON_FRAME] = enabled }
    }

    suspend fun setKittyExternalFileEnabled(value: Boolean) {
        context.dataStore.edit { it[KEY_KITTY_EXTERNAL_FILE] = value }
    }

    suspend fun setNoWrap(value: Boolean) {
        context.dataStore.edit { it[KEY_NO_WRAP] = value }
    }

    suspend fun setNoWrapCols(value: Int) {
        context.dataStore.edit { it[KEY_NO_WRAP_COLS] = value.coerceIn(MIN_NO_WRAP_COLS, MAX_NO_WRAP_COLS) }
    }

    suspend fun setCopyJoinFitted(value: Boolean) {
        context.dataStore.edit { it[KEY_COPY_JOIN_FITTED] = value }
    }

    suspend fun setSgrMouseInputEnabled(value: Boolean) {
        context.dataStore.edit { it[KEY_SGR_MOUSE_INPUT] = value }
    }

    suspend fun setTraceLogEnabled(value: Boolean) {
        context.dataStore.edit { it[KEY_TRACE_LOG] = value }
    }

    suspend fun setEngineSelectorUnlocked(value: Boolean) {
        context.dataStore.edit { it[KEY_ENGINE_UNLOCKED] = value }
    }

    suspend fun setRootChrootUnlocked(value: Boolean) {
        context.dataStore.edit { it[KEY_ROOT_UNLOCKED] = value }
    }

    suspend fun setExecutionEngine(value: String) {
        val normalized = when (value) {
            ENGINE_CHROOT -> ENGINE_CHROOT
            ENGINE_Z2ROOT -> ENGINE_Z2ROOT
            ENGINE_Z2K -> ENGINE_Z2K
            else -> ENGINE_Z2K
        }
        context.dataStore.edit { it[KEY_ENGINE] = normalized }
    }

    suspend fun setExternalStorageEnabled(value: Boolean) {
        context.dataStore.edit { it[KEY_EXTERNAL_STORAGE] = value }
    }

    suspend fun setAndroidHostBindEnabled(value: Boolean) {
        context.dataStore.edit { it[KEY_ANDROID_HOST_BIND] = value }
    }

    suspend fun setLandscapeKeyboardHeightDp(value: Float) {
        context.dataStore.edit {
            it[KEY_LANDSCAPE_KB_HEIGHT] = value.coerceIn(MIN_LANDSCAPE_KB_HEIGHT_DP, MAX_LANDSCAPE_KB_HEIGHT_DP)
        }
    }

    suspend fun setPortraitKeyboardHeightDp(value: Float) {
        context.dataStore.edit {
            it[KEY_PORTRAIT_KB_HEIGHT] = value.coerceIn(MIN_PORTRAIT_KB_HEIGHT_DP, MAX_PORTRAIT_KB_HEIGHT_DP)
        }
    }

    suspend fun setLandscapeKeyboardPosition(value: String) {
        val normalized = when (value) {
            LANDSCAPE_KB_LEFT, LANDSCAPE_KB_BOTTOM, LANDSCAPE_KB_RIGHT -> value
            else -> DEFAULT_LANDSCAPE_KEYBOARD_POSITION
        }
        context.dataStore.edit { it[KEY_LANDSCAPE_KB_POS] = normalized }
    }

    /** 横画面でツールバー / タブのレールを出す側 ("left" / "right")。 */
    suspend fun setLandscapeRailPosition(value: String) {
        val normalized = when (value) {
            LANDSCAPE_RAIL_LEFT, LANDSCAPE_RAIL_RIGHT -> value
            else -> DEFAULT_LANDSCAPE_RAIL_POSITION
        }
        context.dataStore.edit { it[KEY_LANDSCAPE_RAIL_POS] = normalized }
    }

    /** 縦画面で下に置いたキーボードの幅 (%)。 */
    suspend fun setPortraitKeyboardWidthPercent(value: Float) {
        context.dataStore.edit {
            it[KEY_PORTRAIT_KB_WIDTH_PCT] =
                value.coerceIn(MIN_KB_WIDTH_PERCENT, MAX_KB_WIDTH_PERCENT)
        }
    }

    /** 全キーの字の大きさ (%・1.2.52)。 */
    suspend fun setKeyLabelScalePercent(value: Float) {
        context.dataStore.edit {
            it[KEY_KEY_LABEL_SCALE_PCT] =
                value.coerceIn(MIN_KEY_LABEL_SCALE_PERCENT, MAX_KEY_LABEL_SCALE_PERCENT)
        }
    }

    /** 横画面で下に置いたキーボードの幅 (%)。 */
    suspend fun setLandscapeBottomKeyboardWidthPercent(value: Float) {
        context.dataStore.edit {
            it[KEY_LANDSCAPE_BOTTOM_KB_WIDTH_PCT] =
                value.coerceIn(MIN_KB_WIDTH_PERCENT, MAX_KB_WIDTH_PERCENT)
        }
    }

    /** 浮かせたキーボードの位置 (0..1 の割合)。向きごとに保存する。 */
    suspend fun setFloatingKeyboardPosition(landscape: Boolean, x: Float, y: Float) {
        fun fraction(v: Float, default: Float) = if (v.isFinite()) v.coerceIn(0f, 1f) else default
        context.dataStore.edit {
            it[if (landscape) KEY_LANDSCAPE_FLOAT_KB_X else KEY_PORTRAIT_FLOAT_KB_X] =
                fraction(x, DEFAULT_FLOATING_KEYBOARD_X)
            it[if (landscape) KEY_LANDSCAPE_FLOAT_KB_Y else KEY_PORTRAIT_FLOAT_KB_Y] =
                fraction(y, DEFAULT_FLOATING_KEYBOARD_Y)
        }
    }

    suspend fun setLandscapeKeyboardWidthDp(value: Float) {
        context.dataStore.edit {
            it[KEY_LANDSCAPE_KB_WIDTH] = value.coerceIn(MIN_LANDSCAPE_KB_WIDTH_DP, MAX_LANDSCAPE_KB_WIDTH_DP)
        }
    }

    suspend fun setConfirmBeforeDownload(enabled: Boolean) {
        context.dataStore.edit { it[KEY_CONFIRM_DOWNLOAD] = enabled }
    }

    suspend fun setGuiSize(value: String) {
        context.dataStore.edit { it[KEY_GUI_SIZE] = GuiSize.normalize(value) }
    }

    suspend fun setGuiSizeMagnification(value: Float) {
        context.dataStore.edit {
            it[KEY_GUI_SIZE_MAGNIFICATION] = value.coerceIn(MIN_GUI_MAGNIFICATION, MAX_GUI_MAGNIFICATION)
        }
    }

    suspend fun setGuiDirect(enabled: Boolean) {
        context.dataStore.edit { it[KEY_GUI_DIRECT] = enabled }
    }

    suspend fun setGuiAudioEnabled(enabled: Boolean) {
        context.dataStore.edit { it[KEY_GUI_AUDIO] = enabled }
    }

    suspend fun setKeyboardMode(mode: String) {
        context.dataStore.edit { it[KEY_KEYBOARD_MODE] = mode }
    }

    /** 入力メソッドで最後に使っていた面を覚える (`KeyboardFace.id`)。 */
    suspend fun setImeFace(faceId: String) {
        context.dataStore.edit { it[KEY_IME_FACE] = faceId }
    }

    suspend fun setKeyboardNumberFace(enabled: Boolean) {
        context.dataStore.edit { it[KEY_KEYBOARD_NUMBER_FACE] = enabled }
    }

    suspend fun setImePrediction(enabled: Boolean) {
        context.dataStore.edit { it[KEY_IME_PREDICTION] = enabled }
    }

    suspend fun setKeyboardFaceOrder(orderId: String) {
        context.dataStore.edit { it[KEY_KEYBOARD_FACE_ORDER] = orderId }
    }

    suspend fun setKeyboardFaceEnabledIds(ids: String) {
        context.dataStore.edit { it[KEY_KEYBOARD_FACE_ENABLED] = ids }
    }

    /**
     * 自分で作ったキー配列の束を丸ごと書き換える (0.8.408)。
     *
     * ⚠ **束は必ず全体を渡す。** 1 件だけ足す / 消す API にすると、読んで直して書くまでの間に
     * 別の画面が書き込んだぶんを取りこぼす。呼出し側は「いまの束を読む → 直す → 全部渡す」。
     */
    suspend fun setKeyboardLayoutsJson(json: String) {
        context.dataStore.edit { it[KEY_KEYBOARD_LAYOUTS] = json }
    }

    /** いま使うキー配列を選ぶ (0.8.408)。**空文字 = 既定のプリセットへ戻す**。 */
    suspend fun setKeyboardLayoutActiveId(id: String) {
        context.dataStore.edit { it[KEY_KEYBOARD_LAYOUT_ACTIVE] = id }
    }

    suspend fun setKeepAliveService(enabled: Boolean) {
        context.dataStore.edit { it[KEY_KEEP_ALIVE] = enabled }
    }

    suspend fun setKeepScreenOn(enabled: Boolean) {
        context.dataStore.edit { it[KEY_KEEP_SCREEN_ON] = enabled }
    }

    /**
     * この画面だけの明るさを保存する。[level] が null なら**キーごと消す** (= OS に任せるへ戻す)。
     * 0 を書いて「明るさ 0 で保存済み」にしてしまわないよう、必ず remove で戻すこと。
     */
    suspend fun setScreenBrightness(level: Float?) {
        context.dataStore.edit {
            if (level == null) it.remove(KEY_SCREEN_BRIGHTNESS) else it[KEY_SCREEN_BRIGHTNESS] = level
        }
    }

    suspend fun setSpecialKeyLayoutJson(json: String) {
        context.dataStore.edit { it[KEY_SPECIAL_KEY_LAYOUT] = json }
    }

    suspend fun setSpecialKeyBar(enabled: Boolean) {
        context.dataStore.edit { it[KEY_SPECIAL_KEY_BAR] = enabled }
    }

    suspend fun setKeyboardStyleId(id: String) {
        context.dataStore.edit { it[KEY_KEYBOARD_STYLE] = id }
    }

    suspend fun setInitCommand(value: String) {
        context.dataStore.edit { it[KEY_INIT_COMMAND] = value }
    }

    suspend fun setAmbiguousAsWide(value: Boolean) {
        context.dataStore.edit { it[KEY_AMBIGUOUS_WIDE] = value }
    }

    suspend fun setDistro(id: String) {
        context.dataStore.edit { it[KEY_DISTRO_ID] = id }
    }

    suspend fun setFontId(id: String) {
        context.dataStore.edit { it[KEY_FONT_ID] = id }
    }

    /** キーボードのキーの字の書体 (1.2.174)。 */
    suspend fun setKeyboardFontId(id: String) {
        context.dataStore.edit { it[KEY_KEYBOARD_FONT_ID] = id }
    }

    suspend fun setTheme(name: String) {
        context.dataStore.edit { it[KEY_THEME_NAME] = name }
    }

    suspend fun setFontSize(sp: Float) {
        context.dataStore.edit { it[KEY_FONT_SIZE] = sp.coerceIn(MIN_FONT_SIZE_SP, MAX_FONT_SIZE_SP) }
    }

    suspend fun setTabWidthDp(value: Float) {
        if (!value.isFinite()) return
        context.dataStore.edit { it[KEY_TAB_WIDTH_DP] = value.coerceIn(MIN_TAB_WIDTH_DP, MAX_TAB_WIDTH_DP) }
    }

    suspend fun setGroupMaxTabs(value: Int) {
        context.dataStore.edit { it[KEY_GROUP_MAX_TABS] = value.coerceIn(MIN_GROUP_MAX_TABS, MAX_GROUP_MAX_TABS) }
    }

    suspend fun setScrollbackLines(lines: Int) {
        context.dataStore.edit {
            it[KEY_SCROLLBACK] = lines.coerceIn(MIN_SCROLLBACK_LINES, MAX_SCROLLBACK_LINES)
        }
    }

    /**
     * すべての設定を初期値へ戻す (「初期化」= デフォルト設定に戻る)。DataStore の全キーを消すと
     * [flow] が各 DEFAULT_* / 既定値へフォールバックする (実行エンジンは [ENGINE_Z2K] が既定・1.2.0)。
     * 常駐サーバー定義・裏機能の解放フラグ (エンジン選択 / root chroot)・ツールバー並び順・
     * 各種ログ設定も含めてまっさらな初期状態に戻る。OS 本体 (rootfs) や作業ファイルには触れない。
     */
    suspend fun resetToDefaults() {
        context.dataStore.edit { it.clear() }
    }

    companion object {
        /**
         * **最後に DataStore から読めた設定**（0.8.510）。
         *
         * ⭐ **画面の初期値に使う。** `flow` は DataStore を読む非同期の Flow なので、
         * `collectAsState(initial = Snapshot())` と書くと**最初の数フレームは既定値**で描かれ、
         * 実値が届いた瞬間に画面が作り直される。ツールバーではこれが「タブを切り替えた直後に
         * アイコンが既定の並びで出て、すぐ保存した並びへ入れ替わる」というちらつきになっていた
         * （GUI タブは [com.zerotoship.z2term.core.TerminalSession] を持たないので、
         * `settingsFlow`（StateFlow）ではなくこの Flow を直接購読している）。
         *
         * ⚠ **アプリを起動してから 1 度も読めていない間は既定値**（それは避けようがない）。
         * 保存の正本はあくまで DataStore で、ここはその写しにすぎない — **書き込みには使わない**。
         */
        @Volatile
        var lastKnown: Snapshot = Snapshot()
            private set

        const val DEFAULT_THEME = "ZTS Theme"
        const val DEFAULT_FONT_SIZE_SP = 13f
        const val DEFAULT_SCROLLBACK_LINES = 5000
        const val DEFAULT_GROUP_MAX_TABS = 4
        const val MIN_GROUP_MAX_TABS = 2
        /** 選べる上限。実際の上限は画面の大きさから [groupMaxTabsFor] で決める。 */
        const val MAX_GROUP_MAX_TABS = 8
        /** タブ欄の幅をまだピンチしていない (名前の長さに合わせ、上限は [AUTO_TAB_MAX_WIDTH_DP])。 */
        const val TAB_WIDTH_AUTO = 0f
        /** 名前に合わせるときの幅の上限 = 1.0.147 までの固定値 (12 字ぶん)。最初のピンチはここから始める。 */
        const val AUTO_TAB_MAX_WIDTH_DP = 84f
        const val MIN_TAB_WIDTH_DP = 48f
        const val MAX_TAB_WIDTH_DP = 200f
        const val DEFAULT_DISTRO = "alpine"
        const val DEFAULT_FONT = "monospace"
        const val DEFAULT_AMBIGUOUS_AS_WIDE = false
        const val DEFAULT_KEYBOARD_STYLE = "spacious"
        const val DEFAULT_KEYBOARD_MODE = "custom"
        /** `KeyboardFace.KANA.id` / `KeyboardFace.ASCII.id` (設定層から UI を参照しないため文字列で持つ)。 */
        const val FACE_ID_KANA = "kana"
        const val FACE_ID_ASCII = "ascii"
        /** 入力メソッドの初回は英字面から。以後は最後に使った面を覚える。 */
        const val DEFAULT_IME_FACE = FACE_ID_ASCII
        /** 数字面は既定 ON (この面を足すこと自体が 0.8.305 の要望)。 */
        const val DEFAULT_KEYBOARD_NUMBER_FACE = false
        /** 予測変換は既定 OFF (1.0.140・利用者の決定)。 */
        const val DEFAULT_IME_PREDICTION = false
        /** 巡回順の既定は「あ → A → 12」(`KeyboardFace.ORDER_ASCII_FIRST_ID`)。 */
        const val DEFAULT_KEYBOARD_FACE_ORDER = "kana_ascii_number"
        const val DEFAULT_KEEP_ALIVE = true
        /** 画面消灯ロックは既定 OFF (放置でのバッテリ消費を避ける)。トグル状態は永続化して復元。 */
        const val DEFAULT_KEEP_SCREEN_ON = false
        /** キーボードトグルバーは既定 ON (従来どおりキーボードの上に表示)。OFF で ⌨ ダブルタップ切替。 */
        /** 補助キーバーは既定 ON (従来どおり OS キーボードの上に表示)。 */
        const val DEFAULT_SPECIAL_KEY_BAR = true

        /** 実行エンジン: 非 root の自前 ptrace エンジン z2root (1.1.6〜1.1.134 の既定。1.2.0 からは選んだ人だけ) */
        const val ENGINE_Z2ROOT = "z2root"
        /** 実行エンジン: root で実 chroot (裏機能・要解放) */
        const val ENGINE_CHROOT = "chroot"
        /**
         * 実行エンジン: z2k (1.2.0 から既定。1.1.0〜1.1.5 も既定、1.1.6〜1.1.134 は設定で選ぶもの)。syscall を ptrace ではなく
         * プロセスの中の SIGSYS で処理する。起動引数は z2root と同じで、[ProotLauncher.launch] が
         * 起動するファイルを libz2k.so に替える。未同梱か、起動を確かめて失敗したら z2root で起動する。
         */
        const val ENGINE_Z2K = "z2k"
        /** 実行エンジン: OS未導入時・z2root起動失敗時の Android /system/bin/sh (選択不可・表示専用)。 */
        const val ENGINE_ANDROID_SH = "android-sh"
        /** ダウンロード前確認は既定 ON (勝手に通信しない方針)。 */
        const val DEFAULT_CONFIRM_DOWNLOAD = true
        /** GUI 音声は既定 OFF (オプトイン。ON にして初めて PulseAudio を導入・起動する)。 */
        const val DEFAULT_GUI_AUDIO = false
        /** GUI 表示倍率の既定。1.5 = 解像度を 2/3 にして表示を一回り大きく (細かすぎ対策)。 */
        const val DEFAULT_GUI_MAGNIFICATION = 1.5f
        /** 大きさを決めたときは、選んだ数値どおりの大きさから始める。 */
        const val DEFAULT_GUI_SIZE_MAGNIFICATION = 1.0f
        /** 0.5 = 仮想画面を 2 倍解像度にして縮小表示 (より細かく・広く)。1.0 が等倍。 */
        const val MIN_GUI_MAGNIFICATION = 0.5f
        const val MAX_GUI_MAGNIFICATION = 3.0f
        /**
         * GUI 長押しの「輪が出るまで」。既定 250 は 1.1.113 までの固定値と同じ。
         * ⚠ 下限は Android のタップ判定 (100ms) を確実に超える値にする — 触れた瞬間に輪が
         * 光るとうるさい (0.8.433・利用者の指摘)。
         */
        // 250 (1.1.113 までの固定値と同じ。1.1.129〜1.2.4 は利用者の値 400 を既定にしていたが、1.2.5 で戻した)。
        const val DEFAULT_GUI_HOLD_RING_DELAY_MS = 250
        const val MIN_GUI_HOLD_RING_DELAY_MS = 150
        const val MAX_GUI_HOLD_RING_DELAY_MS = 1500
        /** GUI 長押しの「輪が一周するまで」。既定 250 は 1.1.113 までの固定値 (500 - 250) と同じ。 */
        const val DEFAULT_GUI_HOLD_RING_MS = 250
        const val MIN_GUI_HOLD_RING_MS = 100
        const val MAX_GUI_HOLD_RING_MS = 1500
        /**
         * GUI「タップしたまま」と判定するまで (1.1.127)。既定 250 = 1.1.126 までと同じ (輪が出るまでの既定)。
         * ⚠ 短くするほど、2 本指の操作 (ズーム・パン・2 本指タップ・払う) で 2 本の指がわずかに
         * ずれて置かれたとき、先の指が「タップしたまま」と取られやすい。ふつうに 2 本置くずれは
         * 数十 ms なので、下限は 50ms にする。
         */
        // 250 (1.1.127〜1.1.128 と同じ。1.1.129〜1.2.4 は利用者の値 50 を既定にしていたが、1.2.5 で戻した)。
        const val DEFAULT_GUI_ANCHOR_DELAY_MS = 250
        const val MIN_GUI_ANCHOR_DELAY_MS = 50
        const val MAX_GUI_ANCHOR_DELAY_MS = 1000
        /** GUI ポインターの速さ。既定 1.0 = 1.1.114 までと同じ (指の移動量そのまま)。 */
        const val DEFAULT_GUI_POINTER_SPEED = 1.0f
        const val MIN_GUI_POINTER_SPEED = 0.5f
        const val MAX_GUI_POINTER_SPEED = 3.0f
        /** GUI ポインターの加速。既定 0 = なし (1.1.114 までと同じ)。 */
        const val DEFAULT_GUI_POINTER_ACCEL = 0
        const val MAX_GUI_POINTER_ACCEL = 3
        /**
         * GUI のダブルタップの間隔。既定 300 = Android 標準 (`ViewConfiguration.getDoubleTapTimeout`)
         * で、1.1.116 までと同じ。短くするとタップのクリックが早く届き、長くするとゆっくりした
         * ダブルタップも拾う。
         */
        const val DEFAULT_GUI_DOUBLE_TAP_MS = 300
        const val MIN_GUI_DOUBLE_TAP_MS = 100
        const val MAX_GUI_DOUBLE_TAP_MS = 1000
        /** GUI で「叩いた」に数える長さ。既定 400 = Android 標準の長押し時間 (近年の版)。 */
        const val DEFAULT_GUI_MULTI_TAP_MS = 400
        const val MIN_GUI_MULTI_TAP_MS = 100
        const val MAX_GUI_MULTI_TAP_MS = 1500
        /** GUI のスクロールの速さ。既定 1.0 = 1.1.118 までと同じ (指 40px で 1 ノッチ)。 */
        const val DEFAULT_GUI_SCROLL_SPEED = 1.0f
        const val MIN_GUI_SCROLL_SPEED = 0.25f
        const val MAX_GUI_SCROLL_SPEED = 4.0f
        const val MIN_FONT_SIZE_SP = 4f
        const val MAX_FONT_SIZE_SP = 32f
        const val MIN_SCROLLBACK_LINES = 500
        const val MAX_SCROLLBACK_LINES = 50000

        private val KEY_THEME_NAME = stringPreferencesKey("theme_name")
        private val KEY_FONT_SIZE = floatPreferencesKey("font_size_sp")
        private val KEY_SCROLLBACK = intPreferencesKey("scrollback_lines")
        private val KEY_GROUP_MAX_TABS = intPreferencesKey("group_max_tabs")
        private val KEY_TAB_WIDTH_DP = floatPreferencesKey("tab_width_dp")
        private val KEY_DISTRO_ID = stringPreferencesKey("distro_id")
        private val KEY_FONT_ID = stringPreferencesKey("font_id")
        private val KEY_KEYBOARD_FONT_ID = stringPreferencesKey("keyboard_font_id")
        private val KEY_AMBIGUOUS_WIDE = booleanPreferencesKey("ambiguous_as_wide")
        private val KEY_INIT_COMMAND = stringPreferencesKey("init_command")
        private val KEY_KEYBOARD_STYLE = stringPreferencesKey("keyboard_style")
        private val KEY_KEYBOARD_MODE = stringPreferencesKey("keyboard_mode")
        // ⚠ 0.8.304 以前の面の設定。読み替えのためだけに残してある (書き込みはもうしない)。
        private val KEY_IME_JAPANESE_MODE = booleanPreferencesKey("ime_japanese_mode")
        private val KEY_IME_FACE = stringPreferencesKey("ime_face")
        private val KEY_KEYBOARD_NUMBER_FACE = booleanPreferencesKey("keyboard_number_face")
        // ⚠ 1.0.139 の「次の言葉の予測」(ime_next_word_prediction・既定 ON) とは別の鍵。既定を OFF に
        //   変えたので、古い鍵の値を引き継がない。
        private val KEY_IME_PREDICTION = booleanPreferencesKey("ime_prediction")
        private val KEY_KEYBOARD_FACE_ORDER = stringPreferencesKey("keyboard_face_order")
        private val KEY_KEYBOARD_FACE_ENABLED = stringPreferencesKey("keyboard_face_enabled_ids")
        private val KEY_KEYBOARD_LAYOUTS = stringPreferencesKey("keyboard_layouts")
        private val KEY_KEYBOARD_LAYOUT_ACTIVE = stringPreferencesKey("keyboard_layout_active_id")
        private val KEY_KEEP_ALIVE = booleanPreferencesKey("keep_alive_service")
        private val KEY_KEEP_SCREEN_ON = booleanPreferencesKey("keep_screen_on")
        private val KEY_SCREEN_BRIGHTNESS = floatPreferencesKey("screen_brightness")
        private val KEY_SPECIAL_KEY_LAYOUT = stringPreferencesKey("special_key_layout")
        private val KEY_SPECIAL_KEY_BAR = booleanPreferencesKey("special_key_bar")
        private val KEY_CONFIRM_DOWNLOAD = booleanPreferencesKey("confirm_before_download")
        private val KEY_GUI_DIRECT = booleanPreferencesKey("gui_direct")
        private val KEY_GUI_SIZE = stringPreferencesKey("gui_size")
        private val KEY_GUI_SIZE_MAGNIFICATION = floatPreferencesKey("gui_size_magnification")
        private val KEY_GUI_AUDIO = booleanPreferencesKey("gui_audio_enabled")
        private val KEY_GUI_MAGNIFICATION = floatPreferencesKey("gui_magnification")
        private val KEY_GUI_HOLD_RING_DELAY = intPreferencesKey("gui_hold_ring_delay_ms")
        private val KEY_GUI_HOLD_RING = intPreferencesKey("gui_hold_ring_ms")
        private val KEY_GUI_ANCHOR_DELAY = intPreferencesKey("gui_anchor_delay_ms")
        private val KEY_GUI_POINTER_SPEED = floatPreferencesKey("gui_pointer_speed")
        private val KEY_GUI_POINTER_ACCEL = intPreferencesKey("gui_pointer_accel")
        private val KEY_GUI_GESTURES = stringPreferencesKey("gui_gestures")
        private val KEY_GUI_DOUBLE_TAP = intPreferencesKey("gui_double_tap_ms")
        private val KEY_GUI_MULTI_TAP = intPreferencesKey("gui_multi_tap_ms")
        private val KEY_GUI_SCROLL_SPEED = floatPreferencesKey("gui_scroll_speed")
        private val KEY_GUI_SCROLL_REVERSE = booleanPreferencesKey("gui_scroll_reverse")
        private val KEY_GUI_SCROLL_FLING = booleanPreferencesKey("gui_scroll_fling")
        private val KEY_LANDSCAPE_KB_POS = stringPreferencesKey("landscape_kb_position")
        private val KEY_LANDSCAPE_RAIL_POS = stringPreferencesKey("landscape_rail_position")
        private val KEY_LANDSCAPE_KB_WIDTH = floatPreferencesKey("landscape_kb_width_dp")
        private val KEY_LANDSCAPE_KB_HEIGHT = floatPreferencesKey("landscape_kb_height_dp")
        private val KEY_PORTRAIT_KB_HEIGHT = floatPreferencesKey("portrait_kb_height_dp")
        private val KEY_PORTRAIT_KB_WIDTH_PCT = floatPreferencesKey("portrait_kb_width_pct")
        private val KEY_KEY_LABEL_SCALE_PCT = floatPreferencesKey("key_label_scale_pct")
        private val KEY_LANDSCAPE_BOTTOM_KB_WIDTH_PCT =
            floatPreferencesKey("landscape_bottom_kb_width_pct")
        private val KEY_PORTRAIT_FLOAT_KB_X = floatPreferencesKey("portrait_float_kb_x")
        private val KEY_PORTRAIT_FLOAT_KB_Y = floatPreferencesKey("portrait_float_kb_y")
        private val KEY_LANDSCAPE_FLOAT_KB_X = floatPreferencesKey("landscape_float_kb_x")
        private val KEY_LANDSCAPE_FLOAT_KB_Y = floatPreferencesKey("landscape_float_kb_y")
        private val KEY_ENGINE_UNLOCKED = booleanPreferencesKey("engine_selector_unlocked")
        private val KEY_ROOT_UNLOCKED = booleanPreferencesKey("root_chroot_unlocked")
        private val KEY_ENGINE = stringPreferencesKey("execution_engine")
        /**
         * 保存値から実際のエンジンを決める (1.2.0): chroot・z2root・z2k はそのまま、ほか (値が無い・知らない値) は z2k。
         * ⭐ 値が書かれるのは設定でエンジンを選んだときだけ (1.1.6 から)。z2root を保存している人は自分で選んだ人なので
         * z2root のまま (利用者の決定: 手で z2root を選んだ人を強制で変えない)。⚠ 1.0 系では 7 回タップの裏設定を
         * 閉じるだけで z2root が書かれたので、そのころ裏設定を触った人も z2root のまま残る (変わらない側へのずれ)。
         */
        internal fun resolveEngine(stored: String?): String = when (stored) {
            ENGINE_CHROOT -> ENGINE_CHROOT
            ENGINE_Z2ROOT -> ENGINE_Z2ROOT
            else -> ENGINE_Z2K
        }
        private val KEY_EXTERNAL_STORAGE = booleanPreferencesKey("external_storage_enabled")
        private val KEY_ANDROID_HOST_BIND = booleanPreferencesKey("android_host_bind_enabled")
        private val KEY_TOOLBAR_ORDER = stringPreferencesKey("toolbar_order")
        private val KEY_TOOLBAR_HIDDEN = stringPreferencesKey("toolbar_hidden")
        private val KEY_SESSION_LOG_DIR = stringPreferencesKey("session_log_dir")
        private val KEY_SESSION_LOG_NAME = stringPreferencesKey("session_log_name")
        private val KEY_SESSION_LOG_TIME = stringPreferencesKey("session_log_time_format")
        private val KEY_SESSION_LOG_SCROLLBACK = booleanPreferencesKey("session_log_scrollback")
        private val KEY_SESSION_LOG_APPEND = booleanPreferencesKey("session_log_append")
        private val KEY_SESSION_LOG_RAW = booleanPreferencesKey("session_log_raw")
        private val KEY_SESSION_LOG_ALT_SCREEN = booleanPreferencesKey("session_log_alt_screen")
        private val KEY_SESSION_LOG_REPLAY = booleanPreferencesKey("session_log_replay")
        private val KEY_UPDATE_DOWNLOAD_DIR = stringPreferencesKey("update_download_dir")
        private val KEY_UPDATE_KEEP_APK = booleanPreferencesKey("update_keep_apk")

        /** 端末ログの既定の保存先 (ホームからの相対)。 */
        const val DEFAULT_SESSION_LOG_DIR = "z2term-log"
        /** 端末ログの既定のファイル名テンプレート。 */
        const val DEFAULT_SESSION_LOG_NAME = "{date}-{tab}.txt"
        /** 端末ログの既定の日時書式。 */
        const val DEFAULT_SESSION_LOG_TIME = "yyyy-MM-dd_HHmm"
        /** 更新 APK の既定の落とし先 (空 = アプリ内の作業場所。他アプリからは見えない)。 */
        const val DEFAULT_UPDATE_DOWNLOAD_DIR = ""
        /** 入れ替えの後に APK を残さない (既定)。 */
        const val DEFAULT_UPDATE_KEEP_APK = false
        /** 記録開始時に過去分を書き出すか (既定 OFF = 押した時点から先だけ)。 */
        const val DEFAULT_SESSION_LOG_SCROLLBACK = false
        /** 同名ファイルへの追記 (既定 OFF = 毎回新しいファイル)。 */
        const val DEFAULT_SESSION_LOG_APPEND = false
        /** エスケープをそのまま残すか (既定 OFF = プレーンテキスト)。 */
        const val DEFAULT_SESSION_LOG_RAW = false
        /** 全画面表示 (alt screen) 中も書くか (既定 OFF)。 */
        const val DEFAULT_SESSION_LOG_ALT_SCREEN = false
        const val DEFAULT_SESSION_LOG_REPLAY = false
        /** 新しいタブが繋がったら自動で記録を始めるか (既定 OFF)。 */
        const val DEFAULT_SESSION_LOG_AUTO_START = false
        /** 鍵・トークンらしき部分を伏せ字にするか (既定 ON)。 */
        const val DEFAULT_SESSION_LOG_MASK = true
        private val KEY_SESSION_LOG_AUTO_START = booleanPreferencesKey("session_log_auto_start")
        private val KEY_SESSION_LOG_MASK = booleanPreferencesKey("session_log_mask_secrets")
        private val KEY_SESSION_LOG_TIMESTAMP = booleanPreferencesKey("session_log_timestamp")
        const val DEFAULT_SESSION_LOG_TIMESTAMP = false
        private val KEY_TRACE_LOG = booleanPreferencesKey("trace_log_enabled")
        private val KEY_KITTY_EXTERNAL_FILE = booleanPreferencesKey("kitty_external_file_enabled")
        private val KEY_SGR_MOUSE_INPUT = booleanPreferencesKey("sgr_mouse_input_enabled")
        private val KEY_NO_WRAP = booleanPreferencesKey("terminal_no_wrap")
        private val KEY_NO_WRAP_COLS = intPreferencesKey("terminal_no_wrap_cols")
        private val KEY_COPY_JOIN_FITTED = booleanPreferencesKey("copy_join_fitted")
        private val KEY_SERVER_ENTRIES = stringPreferencesKey("server_entries")
        private val KEY_SERVERS_AUTOSTART = booleanPreferencesKey("servers_autostart_on_boot")
        private val KEY_SERVERS_LOW_POWER = booleanPreferencesKey("servers_low_power")
        private val KEY_NOTIFICATION_CAPTURE = booleanPreferencesKey("notification_capture_enabled")
        private val KEY_NOTIFICATION_LOG = booleanPreferencesKey("notification_log_enabled")
        private val KEY_NOTIFICATION_LOG_FORMAT = stringPreferencesKey("notification_log_format")
        private val KEY_SYSTEM_EVENT_CAPTURE = booleanPreferencesKey("system_event_capture_enabled")
        private val KEY_INTRO_DONE = booleanPreferencesKey("intro_done")
        private val KEY_NO_OS_NOTICE_DISMISSED = booleanPreferencesKey("no_os_notice_dismissed")
        private val KEY_ATTENTION_SIGNAL = booleanPreferencesKey("attention_signal")
        private val KEY_ATTENTION_SILENCE = booleanPreferencesKey("attention_silence")
        private val KEY_ATTENTION_SILENCE_SEC = intPreferencesKey("attention_silence_sec")
        /** 「出力が止まった」とみなす秒数。短すぎると考えている途中で鳴る。 */
        const val DEFAULT_ATTENTION_SILENCE_SEC = 30
        const val MIN_ATTENTION_SILENCE_SEC = 10
        const val MAX_ATTENTION_SILENCE_SEC = 600
        private val KEY_SYSTEM_EVENT_LOG_FORMAT = stringPreferencesKey("system_event_log_format")
        private val KEY_NOTIFICATION_LOG_PREPEND = booleanPreferencesKey("notification_log_prepend")
        private val KEY_NOTIFICATION_LOG_KEEP_DAYS = intPreferencesKey("notification_log_keep_days")
        private val KEY_SYSTEM_EVENT_LOG_PREPEND = booleanPreferencesKey("system_event_log_prepend")
        private val KEY_UNLOCK_WATCH = booleanPreferencesKey("unlock_watch_enabled")
        private val KEY_SMS_CAPTURE = booleanPreferencesKey("sms_capture_enabled")
        const val DEFAULT_AUTO_BACKUP_INTERVAL = "daily"
        /** 既定の曜日 = 日曜 ([java.util.Calendar.SUNDAY])。 */
        const val DEFAULT_AUTO_BACKUP_DOW = 1
        const val DEFAULT_AUTO_BACKUP_DOM = 1
        /** 既定の時刻 = 深夜 3:00 (寝ている間に済ませる)。 */
        const val DEFAULT_AUTO_BACKUP_HOUR = 3
        const val DEFAULT_AUTO_BACKUP_MINUTE = 0
        const val DEFAULT_AUTO_BACKUP_KEEP = 5
        private val KEY_AUTO_BACKUP = booleanPreferencesKey("auto_backup_enabled")
        private val KEY_AUTO_BACKUP_FOLDER = stringPreferencesKey("auto_backup_folder")
        private val KEY_AUTO_BACKUP_INTERVAL = stringPreferencesKey("auto_backup_interval")
        private val KEY_AUTO_BACKUP_DOW = intPreferencesKey("auto_backup_day_of_week")
        private val KEY_AUTO_BACKUP_DOM = intPreferencesKey("auto_backup_day_of_month")
        private val KEY_AUTO_BACKUP_HOUR = intPreferencesKey("auto_backup_hour")
        private val KEY_AUTO_BACKUP_MINUTE = intPreferencesKey("auto_backup_minute")
        private val KEY_AUTO_BACKUP_KEEP = intPreferencesKey("auto_backup_keep")
        private val KEY_AUTO_BACKUP_LAST_AT = longPreferencesKey("auto_backup_last_at")
        private val KEY_AUTO_BACKUP_LAST_RESULT = stringPreferencesKey("auto_backup_last_result")
        private val KEY_AUTO_BACKUP_PASSPHRASE = stringPreferencesKey("auto_backup_passphrase")

        /**
         * 持ち出し ([exportRaw]) に載せず、取り込み ([importRaw]) でも書き換えないキー。
         *
         * ⚠ **バックアップを開ける合言葉を、そのバックアップの中に入れない**。ここに書き忘れると
         * 定期バックアップの合言葉が `settings.json` に入り、暗号化そのものが意味を失う
         * (平文 format 1 のバックアップなら、そのまま読める)。取り込みで書き換えないのは、
         * 別の端末の合言葉で上書きされると**その端末で戻せないファイルを積み始める**ため。
         */
        internal val EXPORT_EXCLUDE = setOf("auto_backup_passphrase")
        const val DEFAULT_NET_LIMIT_MB = 3000
        const val DEFAULT_NET_LIMIT_RESET_DAY = 1
        const val DEFAULT_NET_LIMIT_WIFI_EXEMPT = true
        private val KEY_NET_LIMIT = booleanPreferencesKey("net_limit_enabled")
        private val KEY_NET_LIMIT_MB = intPreferencesKey("net_limit_mb")
        private val KEY_NET_LIMIT_RESET_DAY = intPreferencesKey("net_limit_reset_day")
        private val KEY_NET_LIMIT_WIFI_EXEMPT = booleanPreferencesKey("net_limit_wifi_exempt")
        private val KEY_NET_LIMIT_NOTIFIED = longPreferencesKey("net_limit_notified_period")
        private val KEY_APP_LOCK = booleanPreferencesKey("app_lock_enabled")
        private val KEY_APP_LOCK_GRACE = intPreferencesKey("app_lock_grace_sec")
        private val KEY_EDGE_OUTSIDE_LONG_PRESS_SETTINGS = booleanPreferencesKey("edge_outside_long_press_settings")
        private val KEY_FREEFORM_DOCK = booleanPreferencesKey("freeform_dock")
        private val KEY_SSH_RESPONSIVE = booleanPreferencesKey("ssh_responsive")
        private val KEY_ATTACHED_FRAME = booleanPreferencesKey("attached_frame")
        private val KEY_FREEFORM_ICON_FRAME = booleanPreferencesKey("freeform_icon_frame")
        private val KEY_SMS_LOG_FORMAT = stringPreferencesKey("sms_log_format")
        private val KEY_SMS_LOG_PREPEND = booleanPreferencesKey("sms_log_prepend")
        private val KEY_SMS_LOG_KEEP_DAYS = intPreferencesKey("sms_log_keep_days")

        /** 通知検知は既定 OFF (明示 opt-in + OS の通知アクセス許可が要る)。 */
        const val DEFAULT_NOTIFICATION_CAPTURE = false
        /** 通知ログのファイル保存は既定 ON (検知が ON のときだけ効く。OFF で検知のみ)。 */
        const val DEFAULT_NOTIFICATION_LOG = true
        /** 通知ログのフォーマットテンプレート。空文字 = JSONL (機械可読・既定)。 */
        const val DEFAULT_NOTIFICATION_LOG_FORMAT = ""

        /** システムイベント検知は既定 OFF (明示 opt-in で FG サービスを常駐させる)。 */
        const val DEFAULT_SYSTEM_EVENT_CAPTURE = false
        /** システムイベントログのフォーマットテンプレート。空文字 = JSONL (機械可読・既定)。 */
        const val DEFAULT_SYSTEM_EVENT_LOG_FORMAT = ""

        /** ログ書き込みは既定で末尾追記 (新着が下)。ON で先頭追記 (新着が上)。 */
        const val DEFAULT_LOG_PREPEND = false
        const val DEFAULT_LOG_KEEP_DAYS = 0

        /** ロック解除の失敗監視は既定 OFF (明示 opt-in + 端末管理者の有効化が要る)。 */
        const val DEFAULT_UNLOCK_WATCH = false

        /** SMS 受信検知は既定 OFF (明示 opt-in + OS の RECEIVE_SMS 許可が要る)。 */
        const val DEFAULT_SMS_CAPTURE = false
        /** SMS ログのフォーマットテンプレート。空文字 = JSONL (機械可読・既定)。 */
        const val DEFAULT_SMS_LOG_FORMAT = ""

        /** 常駐サーバーの起動時自動起動は既定 OFF (明示 opt-in)。 */
        const val DEFAULT_SERVERS_AUTOSTART = false
        /** 常駐サーバーの省電力モードは既定 OFF (既定は到達性優先で WakeLock/WifiLock を握る)。 */
        const val DEFAULT_SERVERS_LOW_POWER = false

        /**
         * アプリロックは既定 OFF。⛔ **勝手に ON にしない** — 本人確認の手段が
         * 端末に登録されていない人を締め出すことになる。
         */
        const val DEFAULT_APP_LOCK = false

        /** エッジパネルの外側の長押しで設定を開く。既定 ON (1.0.84 までの動き)。 */
        const val DEFAULT_EDGE_OUTSIDE_LONG_PRESS_SETTINGS = true
        const val DEFAULT_FREEFORM_DOCK = true
        const val DEFAULT_ATTACHED_FRAME = true
        const val DEFAULT_FREEFORM_ICON_FRAME = true

        /** 猶予の選択肢 (秒)。`-1` は「アプリの起動時だけ」。 */
        const val APP_LOCK_GRACE_LAUNCH_ONLY = -1
        const val APP_LOCK_GRACE_IMMEDIATE = 0

        /**
         * 猶予の既定は 30 秒。⭐ **他のアプリへ 1 往復する操作を邪魔しない**ため
         * (ブラウザからコピーして戻る・通知を見て戻る)。守りとしては「端末を置いて
         * 離れた後」を押さえられる。
         */
        const val DEFAULT_APP_LOCK_GRACE = 30

        /** 画面に並べる猶予の選択肢。 */
        val APP_LOCK_GRACE_CHOICES = listOf(
            APP_LOCK_GRACE_IMMEDIATE, 30, 60, 300, APP_LOCK_GRACE_LAUNCH_ONLY
        )

        /** syscall トレースログ (z2root・z2k) は既定 OFF (開発者用。ログが膨大で容量を圧迫する)。 */
        const val DEFAULT_TRACE_LOG = false
        /**
         * Kitty graphics `t=f`/`t=t`/`t=s` 経由の外部ファイル読込は **既定 OFF**。
         * TUI から任意ファイル読取を許可する経路なので、 明示 opt-in したセッションだけで
         * ホスト/ゲスト変換 + 実 I/O を行う。
         */
        const val DEFAULT_KITTY_EXTERNAL_FILE = false
        /**
         * 画面タップ→SGR mouse 送出 (button 0/2/32) は **既定 OFF**。 ON にすると 1 指 tap/
         * 長押し/ドラッグが mouse capture 中の TUI に届くようになり、 Z2Term 自身のテキスト
         * 選択や long-press メニューは封じられる。 二本指スワイプ→wheel は opt-in に関係なく
         * 従来通り送出する。
         */
        const val DEFAULT_SGR_MOUSE_INPUT = false
        const val DEFAULT_NO_WRAP = false
        /**
         * 折り返しなしの桁数 (1.2.16)。既定は以前の固定値と同じ 200。
         * ⚠ 上限を大きくしすぎない — 履歴の行もこの桁まで広げて持つので、桁 × 履歴の行数だけ
         * メモリを使う (500 桁 × 5000 行で 250 万セル)。
         */
        const val DEFAULT_NO_WRAP_COLS = 200
        const val MIN_NO_WRAP_COLS = 100
        const val MAX_NO_WRAP_COLS = 500
        const val NO_WRAP_COLS_STEP = 50
        const val DEFAULT_COPY_JOIN_FITTED = false

        /** 外部 SD 認識は既定 OFF (オプトイン)。OFF の間は検出処理も走らない。 */
        const val DEFAULT_EXTERNAL_STORAGE = false
        /** Android ホスト bind は既定 OFF (オプトイン)。OFF では proot / chroot に何も追加しない。 */
        const val DEFAULT_ANDROID_HOST_BIND = false

        /** 横画面時のキーボード配置の選択肢 */
        const val LANDSCAPE_KB_LEFT = "left"
        const val LANDSCAPE_KB_BOTTOM = "bottom"
        const val LANDSCAPE_KB_RIGHT = "right"
        /** 既定: 横画面でも下 (従来挙動と同じ) */
        const val DEFAULT_LANDSCAPE_KEYBOARD_POSITION = LANDSCAPE_KB_BOTTOM

        /** 横画面のツールバー / タブのレールを出す側 (0.8.433) */
        const val LANDSCAPE_RAIL_LEFT = "left"
        const val LANDSCAPE_RAIL_RIGHT = "right"
        /** 既定: 左 (0.8.432 でレールを入れたときの既定位置と同じ) */
        const val DEFAULT_LANDSCAPE_RAIL_POSITION = LANDSCAPE_RAIL_LEFT

        /** 横画面サイド配置のキーボード列の幅 (dp)。10 キー幅で 1 キー = 幅/10 dp。 */
        const val DEFAULT_LANDSCAPE_KEYBOARD_WIDTH_DP = 420f
        /** 最小幅: 1 キー = 28dp (タップしづらいが許容) */
        const val MIN_LANDSCAPE_KB_WIDTH_DP = 280f
        /** 最大幅: 端末/GUI を残したいので 700dp で打ち止め */
        const val MAX_LANDSCAPE_KB_WIDTH_DP = 700f

        /** 横画面でのキーボード総高さ (dp)。下/左/右どの配置でも横画面の時に適用。 */
        const val DEFAULT_LANDSCAPE_KEYBOARD_HEIGHT_DP = 320f
        // 1.0.81 で 200dp → 140dp (利用者の要望: 横画面では端末を広く残したい)。
        const val MIN_LANDSCAPE_KB_HEIGHT_DP = 140f
        const val MAX_LANDSCAPE_KB_HEIGHT_DP = 500f

        /** 縦画面でのキーボード総高さ (dp)。横画面とは独立して保持し、向きで自動切替。 */
        const val DEFAULT_PORTRAIT_KEYBOARD_HEIGHT_DP = 320f
        const val MIN_PORTRAIT_KB_HEIGHT_DP = 200f
        const val MAX_PORTRAIT_KB_HEIGHT_DP = 460f

        /**
         * 下配置キーボードの幅 (%)。⭐ **dp ではなく画面幅に対する割合**にしてある —
         * 端末ごとに画面幅が違うので、dp で持つと上限が機種依存になり、
         * 「いっぱいに広げる」が値からは分からなくなる。100 = 画面いっぱい (従来と同じ)。
         */
        const val DEFAULT_KEYBOARD_WIDTH_PERCENT = 100f
        const val MIN_KB_WIDTH_PERCENT = 40f
        const val MAX_KB_WIDTH_PERCENT = 100f
        /** 全キーの字の大きさ (%・1.2.52)。50〜150% を 5% 刻み。 */
        const val DEFAULT_KEY_LABEL_SCALE_PERCENT = 100f
        const val MIN_KEY_LABEL_SCALE_PERCENT = 50f
        const val MAX_KEY_LABEL_SCALE_PERCENT = 150f
        /** 浮かせたキーボードの初期位置 = 下端の中央 (浮かせる前と同じ場所から始まる)。 */
        const val DEFAULT_FLOATING_KEYBOARD_X = 0.5f
        const val DEFAULT_FLOATING_KEYBOARD_Y = 1f
    }
}
