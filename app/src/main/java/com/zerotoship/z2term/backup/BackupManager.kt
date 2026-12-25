package com.zerotoship.z2term.backup

import android.content.Context
import android.net.Uri
import com.zerotoship.z2term.BuildConfig
import com.zerotoship.z2term.channel.SshProfileStore
import com.zerotoship.z2term.edge.EdgeRuntime
import com.zerotoship.z2term.edge.EdgeService
import com.zerotoship.z2term.icon.IconStore
import com.zerotoship.z2term.icon.refreshActiveNotifications
import com.zerotoship.z2term.service.WhenManager
import com.zerotoship.z2term.settings.AppSettings
import com.zerotoship.z2term.settings.CustomThemeStore
import com.zerotoship.z2term.settings.ServerEntry
import com.zerotoship.z2term.settings.WhenRule
import com.zerotoship.z2term.snippets.SnippetStore
import com.zerotoship.z2term.tile.TileStore
import com.zerotoship.z2term.tile.Z2TileService
import com.zerotoship.z2term.ui.terminal.keyboard.CustomKaomojiStore
import com.zerotoship.z2term.ui.terminal.keyboard.ImeHistoryStore
import com.zerotoship.z2term.ui.terminal.keyboard.UserDictStore
import com.zerotoship.z2term.ui.theme.UserFonts
import com.zerotoship.z2term.widget.WidgetStore
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 設定ごと持ち出す / 戻す (0.8.239)。
 *
 * **なぜ要るか**: 機種変・初期化・入れ直しで**全部消える**のが今の状態だった。だから怖くて
 * 本気の環境を作れない。持ち出せると分かって初めて、腰を据えて積み上げられる。
 *
 * **含めるもの**（= 二度と戻らないもの）: 設定 / SSH 接続先 / スニペット /
 * `~/.z2term/when/<id>.rule` / `~/.z2term/macros/<名前>.sh` /
 * **自作テーマ・タイルの割り当て・アイコンのドット絵・ユーザー辞書・IME の学習履歴**（0.8.379）、
 * **エッジパネルの設定・項目・メモ・メモ履歴・有効状態**（0.9.7）。
 * (Kotlin のブロックコメントはネストするので、KDoc 内で `/` + `*` を書かない)
 *
 * ⚠ **後から足した 5 つは、どれも「マクロは戻ったのに手で積み上げたものが消えている」を
 * 埋めるためのもの**。テーマは [AppSettings] とは別の DataStore、タイルとアイコンは
 * SharedPreferences（プロセスが生きていない状態で読まれるため）、辞書と学習履歴は
 * `filesDir` のファイルと、置き場がばらばらで**設定を運ぶだけでは 1 つも付いてこなかった**。
 *
 * **含めないもの**: rootfs（数百 MB。入れ直せば戻る）・ログ・`events.jsonl`。
 * 「入れ直せば戻るもの」と「二度と戻らないもの」を分けるのがこの機能の設計そのもの。
 *
 * ⚠ **ホーム画面ウィジェットの割り当ては含めない**。保存のキーが `appWidgetId`（端末が置いた
 * ときに配る番号）なので、**移した先では別のウィジェットを指すか、どれも指さない**。
 * 運ぶには「置き直したウィジェットへ順に当てる」仕組みが要り、それは持ち出しとは別の設計になる。
 *
 * ## 秘密の扱い（ここが一番の判断）
 *
 * SSH のパスワードと秘密鍵は Android Keystore で暗号化して保存されているが、
 * **Keystore の鍵は端末に紐づくので、暗号化済みのまま持ち出しても移した先で復号できない**。
 * つまり持ち出すには一度平文に戻すしかない。そこで:
 *
 *  - **既定では秘密を含めない**（[Options.includeSecrets] = false）。接続先の名前やホストは
 *    運ぶが、パスワードと鍵は空で書き出す。
 *  - 含めるときは**パスフレーズ必須**。合言葉なしで秘密を書き出す経路は**作らない** —
 *    1 つでも残すと、そこから事故る。
 *  - 秘密を含む format 2 (0.8.449) は manifest 以外の**全データ**を 1 つの暗号化 payload に包む。
 *    スニペット・マクロ・ルール・ユーザー辞書・IME 学習履歴にも秘密が入り得るため、項目ごとに
 *    「秘密か」を判断しない。秘密なしの平文 format 1 は引き続き書き出し、旧 format 1 の
 *    `ssh.enc` も取り込める。
 */
object BackupManager {

    /** バックアップの中身の構成 (import 前のプレビューにも使う)。 */
    data class Summary(
        val createdAt: String,
        val appVersion: String,
        val hasSecrets: Boolean,
        val encrypted: Boolean,
        val sshCount: Int,
        val snippetCount: Int,
        val ruleCount: Int,
        val macroCount: Int,
        /** 割り当ての入っているタイルの枠数 (0.8.379)。 */
        val tileCount: Int = 0,
        /** 絵の入っている対象の数 (通知 + タイル枠。0.8.379)。 */
        val iconCount: Int = 0,
        /** 自作テーマ (0 か 1。0.8.379)。 */
        val themeCount: Int = 0,
        /** ユーザー辞書のファイル数 (0.8.379)。 */
        val dictCount: Int = 0,
        /** IME が覚えている語数 (0.8.379)。 */
        val learnedCount: Int = 0,
        /** 取り込んだフォントのファイル数 (1.0.144)。 */
        val fontCount: Int = 0,
        val edgePanelCount: Int = 0,
        val edgeNoteCount: Int = 0,
    )

    /** 書き出しの選択。 */
    data class Options(
        /** SSH のパスワード・秘密鍵を含めるか。含めるなら [passphrase] 必須。 */
        val includeSecrets: Boolean = false,
        /**
         * 合言葉。**空でなければ暗号化する** (目録以外の全体・format 2)。
         *
         * ⚠ [includeSecrets] とは別の軸 (0.8.452)。秘密を含めるには必ず合言葉が要るが、
         * 逆は成り立たない — 秘密を含めなくても、スニペット・マクロ・自動化ルール・
         * キーボードの学習には利用者が書いたトークンが入り得る。「秘密を含めるときだけ
         * 暗号化する」にしていたため、定期バックアップは中身が平文のまま積まれていた。
         */
        val passphrase: String = "",
    )

    /** 取り込みの結果。 */
    data class ImportResult(
        /**
         * 止めた状態で取り込んだ「自動で動く設定」の数 (1.0.49)。自動化ルール・常駐サーバー・
         * エッジパネル・取り込まなかった端末起動時の自動起動と初期コマンドを数える。
         */
        val stopped: Int,
    )

    private const val MANIFEST = BackupArchive.MANIFEST
    private const val SETTINGS = "settings.json"
    private const val SNIPPETS = "snippets.json"
    /**
     * スニペットのグループ (0.8.387)。⚠ **スニペット本体とは別のエントリにする** —
     * 同じ配列に混ぜると、0.8.386 までの版が読めなくなる (向こうは 1 件ずつ Snippet として
     * 読むため)。古いバックアップにこのファイルは無く、その場合は全部が未分類のまま戻る。
     */
    private const val SNIPPET_GROUPS = "snippet_groups.json"
    private const val SSH_PLAIN = "ssh.json"
    private const val SSH_ENC = "ssh.enc"
    private const val WHEN_DIR = "when/"
    private const val MACRO_DIR = "macros/"
    /** 設定の中で自動で動くもののキー ([AppSettings] の DataStore 名と同じ。[stopAutomationInSettings])。 */
    private const val KEY_SERVER_ENTRIES = "server_entries"
    private const val KEY_SERVERS_AUTOSTART = "servers_autostart_on_boot"
    private const val KEY_INIT_COMMAND = "init_command"
    private const val THEME = "theme.json"
    private const val TILES = "tiles.json"
    private const val ICONS = "icons.json"
    private const val DICT_DIR = "user_dict/"
    /** 取り込んだフォント ([UserFonts]。1.0.144)。 */
    private const val FONT_DIR = "fonts/"
    private const val IME_HISTORY = "ime_history.json"
    /** 自分で足した顔文字・AA ([CustomKaomojiStore])。 */
    private const val KAOMOJI_CUSTOM = CustomKaomojiStore.FILE_NAME

    /**
     * ファイル名に使う日時 (`20260725-2130`)。手で作るものと定期バックアップ
     * ([AutoBackup]) で**同じ形に揃える** — 並べたときに時系列で並ぶことが、
     * 世代整理 ([AutoBackup.stale]) の前提になっている。
     */
    fun stamp(): String = SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date())

    /**
     * 手で作るバックアップの既定の名前。SSH のパスワードと鍵を含めるときは
     * `z2term-backup-secrets-20260725-2130.zip`、含めないときは `z2term-backup-20260725-2130.zip` (1.2.35)。
     * 印は日時より前に置く (一覧で名前の後ろが省略されても見える)。取り込みは中身で判断し、名前は見ない。
     */
    fun suggestFileName(includeSecrets: Boolean): String =
        (if (includeSecrets) "z2term-backup-secrets-" else "z2term-backup-") + stamp() + ".zip"

    /**
     * バックアップを [out] へ書き出す。
     *
     * @throws IllegalArgumentException 秘密を含める指定なのに合言葉が空のとき
     *   (**合言葉なしで秘密を出す経路は用意しない**)。
     */
    suspend fun export(context: Context, out: java.io.OutputStream, options: Options) {
        require(!options.includeSecrets || options.passphrase.isNotEmpty()) {
            "includeSecrets requires a passphrase"
        }
        val app = context.applicationContext
        BackupHomeAccess.prepare(app)
        EdgeRuntime.prepareBackup()
        val edge = EdgeBackup.snapshot(EdgeRuntime.store(app))
        val settingsJson = AppSettings(app).exportRaw()
        val snippetsJson = SnippetStore(app).exportRaw()
        val snippetGroupsJson = SnippetStore(app).exportGroups()
        val sshJson = SshProfileStore(app).exportRaw(includeSecrets = options.includeSecrets)
        val rules = filesIn(WhenManager.whenDir(app), ".rule")
        val macros = filesIn(WidgetStore.macroDir(app), ".sh")
        val themeJson = CustomThemeStore.exportRaw(app)
        val tilesJson = TileStore.exportRaw(app)
        val iconsJson = IconStore.exportRaw(app)
        // 辞書は拡張子を決めていない (利用者が持ち込んだファイル名のまま置く) ので、全部拾う。
        val dicts = filesIn(UserDictStore.dictDir(app), "")
        // フォントも持ち込んだファイル名のまま置いてある。取り込み途中の隠しファイルは除く。
        val fonts = filesIn(UserFonts.dir(app), "").filterNot { it.name.startsWith(".") }
        val imeHistory = ImeHistoryStore.historyFile(app).takeIf { it.isFile }
        val kaomojiCustom = CustomKaomojiStore.file(app).takeIf { it.isFile }
        // 語数は読み込んでからでないと 0 に見える (数えるためだけに読む)。
        ImeHistoryStore.ensureLoaded(app)

        val payload = linkedMapOf<String, ByteArray>().apply {
            putAll(edge.entries)
            put(SETTINGS, settingsJson.toByteArray())
            put(SNIPPETS, snippetsJson.toByteArray())
            put(SNIPPET_GROUPS, snippetGroupsJson.toByteArray())
            // format 2 では payload 全体が暗号化されるので、内側は常に通常の ssh.json でよい。
            put(SSH_PLAIN, sshJson.toByteArray())
            rules.forEach { put(WHEN_DIR + it.name, it.readBytes()) }
            macros.forEach { put(MACRO_DIR + it.name, it.readBytes()) }
            if (themeJson.isNotEmpty()) put(THEME, themeJson.toByteArray())
            put(TILES, tilesJson.toByteArray())
            put(ICONS, iconsJson.toByteArray())
            dicts.forEach { put(DICT_DIR + it.name, it.readBytes()) }
            fonts.forEach { put(FONT_DIR + it.name, it.readBytes()) }
            imeHistory?.let { put(IME_HISTORY, it.readBytes()) }
            kaomojiCustom?.let { put(KAOMOJI_CUSTOM, it.readBytes()) }
        }
        // 暗号化するかは**合言葉の有無だけ**で決まる (秘密を含めるかとは別)。
        val encrypted = options.passphrase.isNotEmpty()
        val manifest = JSONObject().apply {
            put(
                "format",
                if (encrypted) BackupArchive.FORMAT_ENCRYPTED_PAYLOAD
                else BackupArchive.FORMAT_FLAT,
            )
            put("createdAt", SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).format(Date()))
            put("appVersion", BuildConfig.VERSION_NAME)
            put("hasSecrets", options.includeSecrets)
            put("encrypted", encrypted)
            put("sshCount", countJsonArray(sshJson))
            put("snippetCount", countJsonArray(snippetsJson))
            put("ruleCount", rules.size)
            put("macroCount", macros.size)
            put("tileCount", (1..TileStore.COUNT).count { TileStore.get(app, it) != null })
            put("iconCount", IconStore.targets().count { IconStore.text(app, it) != null })
            put("themeCount", if (themeJson.isNotEmpty()) 1 else 0)
            put("dictCount", dicts.size)
            put("fontCount", fonts.size)
            put("learnedCount", ImeHistoryStore.approximateCount())
            put("edgePanelCount", edge.panelCount)
            put("edgeNoteCount", edge.noteCount)
        }
        BackupArchive.write(
            out = out,
            manifest = manifest.toString().toByteArray(),
            payload = payload,
            passphrase = options.passphrase.takeIf { encrypted },
        )
    }

    /** バックアップの中身を**適用せずに**読む (「これを入れます」を見せるため)。 */
    fun peek(context: Context, uri: Uri): Summary? {
        val bytes = readAll(context, uri) ?: return null
        val entries = BackupArchive.readOuter(bytes) ?: return null
        val manifest = entries[MANIFEST]?.toString(Charsets.UTF_8) ?: return null
        val o = runCatching { JSONObject(manifest) }.getOrNull() ?: return null
        // ⚠ 目録は作った人が自由に書ける。暗号化していないものは中身を数え直す
        // (「ルール 0 件」と書いて仕込む手を見せないため)。暗号化したものは合言葉を入れるまで数えられない。
        val flat = o.optInt("format", BackupArchive.FORMAT_FLAT) == BackupArchive.FORMAT_FLAT
        if (flat) {
            o.put("ruleCount", entries.keys.count { it.startsWith(WHEN_DIR) && it.endsWith(".rule") })
            o.put("macroCount", entries.keys.count { it.startsWith(MACRO_DIR) && it.endsWith(".sh") })
        }
        return Summary(
            createdAt = o.optString("createdAt"),
            appVersion = o.optString("appVersion"),
            hasSecrets = o.optBoolean("hasSecrets"),
            encrypted = o.optBoolean("encrypted"),
            sshCount = o.optInt("sshCount"),
            snippetCount = o.optInt("snippetCount"),
            ruleCount = o.optInt("ruleCount"),
            macroCount = o.optInt("macroCount"),
            // 0.8.379 より前のバックアップにはこれらが無い (optInt は 0 を返す = 「入っていない」)。
            tileCount = o.optInt("tileCount"),
            iconCount = o.optInt("iconCount"),
            themeCount = o.optInt("themeCount"),
            dictCount = o.optInt("dictCount"),
            fontCount = o.optInt("fontCount"),
            learnedCount = o.optInt("learnedCount"),
            edgePanelCount = o.optInt("edgePanelCount"),
            edgeNoteCount = o.optInt("edgeNoteCount"),
        )
    }

    /**
     * バックアップを取り込む。
     *
     * **上書きではなく追加・更新**。同じ id のものは置き換え、バックアップに無いものは
     * そのまま残す（古いバックアップを戻したときに、新しく作ったものが消えないように）。
     *
     * ⛔ **[keepAutomation] が false (既定) なら、自動で動く設定は止めて取り込む** (1.0.49)。
     * バックアップは他人から受け取ることもあり、ルールやサーバーを仕込んだファイルを戻すと、
     * 利用者が中身を見る前にコマンドが動き出す (充電のたびに鍵を送る、など)。
     *  - 自動化ルール: 書き戻すが `enabled=0` にする。
     *  - 常駐サーバー: 一覧は戻すが、どれも OFF にする。
     *  - 端末起動時の自動起動・新しいタブの初期コマンド: 取り込まない (いまの値のまま)。
     *  - エッジパネル: 中身は戻すが、パネル自体は止める。
     * マクロ・タイル・スニペットは、押されるか上の自動化から呼ばれるまで動かないので、そのまま戻す。
     *
     * @return 取り込めたら結果。合言葉が違う / 壊れているときは null。
     */
    suspend fun import(
        context: Context,
        uri: Uri,
        passphrase: String,
        keepAutomation: Boolean = false,
    ): ImportResult? {
        val app = context.applicationContext
        val bytes = readAll(context, uri) ?: return null
        val outer = BackupArchive.readOuter(bytes) ?: return null
        val manifestBytes = outer[MANIFEST] ?: return null
        val manifest = runCatching { JSONObject(manifestBytes.toString(Charsets.UTF_8)) }.getOrNull()
            ?: return null
        val entries = BackupArchive.payloadForImport(
            outer = outer,
            format = manifest.optInt("format", BackupArchive.FORMAT_FLAT),
            passphrase = passphrase,
        ) ?: return null

        // format 1 の旧バックアップだけが ssh.enc を持つ。復号を全変更の前に済ませ、合言葉が
        // 違うときに設定やスニペットだけが部分的に戻るのを防ぐ。
        val ssh = when {
            entries[SSH_ENC] != null -> {
                if (passphrase.isEmpty()) return null
                runCatching { BackupCrypt.decrypt(entries.getValue(SSH_ENC), passphrase) }.getOrNull()
                    ?: return null
            }
            else -> entries[SSH_PLAIN]
        }
        var stopped = 0

        // Check file access before changing any settings. Real-root chroot sessions may leave
        // shared HOME owned by root (0700), even though restoration runs as the Android app UID.
        BackupHomeAccess.prepare(app)

        val restoredEdge = runCatching { EdgeBackup.prepareRestore(EdgeRuntime.store(app), entries, app.cacheDir) }
            .getOrElse { return null }
        val edge = if (keepAutomation || restoredEdge == null || !restoredEdge.enabled) restoredEdge
            else restoredEdge.copy(enabled = false).also { stopped++ }
        if (edge != null) EdgeRuntime.prepareBackupRestore()

        entries[SETTINGS]?.let { raw ->
            val json = raw.toString(Charsets.UTF_8)
            AppSettings(app).importRaw(
                if (keepAutomation) json
                else stopAutomationInSettings(json).also { stopped += it.second }.first
            )
        }
        entries[SNIPPETS]?.let { SnippetStore(app).importRaw(it.toString(Charsets.UTF_8)) }
        // ⚠ **グループはスニペットより先でも後でもよいが、無いときは何もしない**。
        // 空配列で上書きすると、いま作ってある棚が消えて中身だけが未分類に散らばる。
        entries[SNIPPET_GROUPS]?.let { SnippetStore(app).importGroups(it.toString(Charsets.UTF_8)) }
        entries[THEME]?.let { CustomThemeStore.importRaw(app, it.toString(Charsets.UTF_8)) }
        // ⚠ タイルは戻すだけでなく一覧の同期まで要る ([TileStore.importRaw] が通している)。
        entries[TILES]?.let { TileStore.importRaw(app, it.toString(Charsets.UTF_8)) }
        entries[ICONS]?.let { IconStore.importRaw(app, it.toString(Charsets.UTF_8)) }

        // 秘密を含めずに書き出したもの (旧形式の ssh.enc は常に秘密入り) は、端末に今ある秘密を残す (1.2.29)。
        val backupHasSecrets = manifest.optBoolean("hasSecrets") || entries[SSH_ENC] != null
        ssh?.let {
            SshProfileStore(app).importRaw(it.toString(Charsets.UTF_8), keepLocalSecrets = !backupHasSecrets)
        }

        // ルールとマクロはファイルなので、そのまま書き戻す (同名は置き換え)。
        val whenDir = WhenManager.whenDir(app).apply { mkdirs() }
        val macroDir = WidgetStore.macroDir(app).apply { mkdirs() }
        val dictDir = UserDictStore.dictDir(app).apply { mkdirs() }
        var dictRestored = false
        val fontDir = UserFonts.dir(app)
        var fontRestored = false
        entries.forEach { (name, data) ->
            when {
                name.startsWith(WHEN_DIR) && name.endsWith(".rule") ->
                    safeChild(whenDir, name.removePrefix(WHEN_DIR))?.let { file ->
                        val text = data.toString(Charsets.UTF_8)
                        if (keepAutomation) file.writeBytes(data)
                        else {
                            if (WhenRule.parse(file.name.removeSuffix(".rule"), text)?.enabled == true) stopped++
                            file.writeText(stoppedRule(text))
                        }
                    }
                name.startsWith(MACRO_DIR) && name.endsWith(".sh") ->
                    safeChild(macroDir, name.removePrefix(MACRO_DIR))?.apply {
                        writeBytes(data)
                        @Suppress("SetWorldReadable")
                        setExecutable(true, false)
                    }
                // 辞書はファイル名が正本 (どの語がどこから来たのかを利用者が追える) ので、
                // 名前ごと戻す。⚠ 拡張子で絞らない — 持ち込んだファイル名のまま置いてある。
                name.startsWith(DICT_DIR) ->
                    safeChild(dictDir, name.removePrefix(DICT_DIR))?.let {
                        it.writeBytes(data)
                        dictRestored = true
                    }
                // フォントもファイル名が fontId (`user:<ファイル名>`) なので名前ごと戻す。
                // 同名は置き換え (戻した設定が指すのはバックアップの中のフォント)。
                name.startsWith(FONT_DIR) ->
                    safeChild(fontDir.apply { mkdirs() }, name.removePrefix(FONT_DIR))
                        ?.takeIf { !it.name.startsWith(".") }
                        ?.let {
                            // 使用中の書体が読んでいるファイルを書き換えないよう、付け替えで置く。
                            UserFonts.replaceAtomically(it, data)
                            fontRestored = true
                        }
            }
        }
        entries[IME_HISTORY]?.let { File(app.filesDir, IME_HISTORY).writeBytes(it) }
        entries[KAOMOJI_CUSTOM]?.let { CustomKaomojiStore.file(app).writeBytes(it) }

        edge?.let {
            EdgeBackup.apply(EdgeRuntime.store(app), it)
            app.stopService(android.content.Intent(app, EdgeService::class.java))
            runCatching { EdgeRuntime.restore(app) }
        }

        // 時刻トリガーを貼り直す (取り込んだルールをその場で効かせる)。
        runCatching { WhenManager.reload(app) }
        // ⚠ ここから下は「戻したものを、いま出ているものへ効かせる」ぶん。**省くと、戻した
        // はずのものが次の起動まで出てこない** (アイコンは使い回しの絵、辞書と学習は読み込み
        // 済みの表がそれぞれ手前に残るため)。
        if (entries[ICONS] != null) {
            runCatching { refreshActiveNotifications(app) }
            (1..TileStore.COUNT).forEach { runCatching { Z2TileService.requestUpdate(app, it) } }
        }
        if (dictRestored) runCatching { UserDictStore.reload(app) }
        if (fontRestored) runCatching { UserFonts.reload(app) }
        if (entries[IME_HISTORY] != null) runCatching { ImeHistoryStore.reload(app) }
        if (entries[KAOMOJI_CUSTOM] != null) runCatching { CustomKaomojiStore.reload(app) }
        return ImportResult(stopped)
    }

    /**
     * ルールの本文を止めた形にする。`enabled` の行を消して最後に `enabled=0` を置く
     * ([WhenRule.parse] は後の行が勝つ)。ほかの行は手を付けない (知らない項目も残す)。
     * アーカイブの `archived=on` は `off` にする。そのままだと、出したときに ON になる (1.2.183)。
     */
    internal fun stoppedRule(text: String): String =
        (text.lines().filterNot { line ->
            val eq = line.indexOf('=')
            eq > 0 && line.substring(0, eq).trim() == "enabled"
        }.map { line ->
            if (line.substringBefore('=', "").trim() == "archived") "archived=off" else line
        }.dropLastWhile { it.isBlank() } + "enabled=0").joinToString("\n") + "\n"

    /**
     * 持ち出した設定 ([AppSettings.exportRaw] の JSON) から、自動で動く設定を止めた形と、
     * 止めた数を返す。常駐サーバーは一覧を残して OFF に、自動起動と初期コマンドは取り込まない。
     * 読めない JSON はそのまま返す ([AppSettings.importRaw] がどのみち読めない)。
     */
    internal fun stopAutomationInSettings(json: String): Pair<String, Int> {
        val o = runCatching { JSONObject(json) }.getOrNull() ?: return json to 0
        var stopped = 0
        o.optJSONObject(KEY_SERVER_ENTRIES)?.let { e ->
            val servers = ServerEntry.decode(e.optString("v"))
            stopped += servers.count { it.enabled }
            e.put("v", ServerEntry.encode(servers.map { it.copy(enabled = false) }))
        }
        if (o.optJSONObject(KEY_SERVERS_AUTOSTART)?.optBoolean("v") == true) stopped++
        o.remove(KEY_SERVERS_AUTOSTART)
        if (o.optJSONObject(KEY_INIT_COMMAND)?.optString("v").orEmpty().isNotBlank()) stopped++
        o.remove(KEY_INIT_COMMAND)
        return o.toString() to stopped
    }

    /**
     * zip の中の名前から安全な出力先を作る。`../` を含む名前は**捨てる** —
     * 他人から受け取ったファイルを開く口なので、書き出し先がディレクトリの外へ出ないようにする。
     */
    private fun safeChild(dir: File, name: String): File? {
        if (name.isEmpty() || name.contains('/') || name.contains('\\') || name == "." || name == "..") return null
        return File(dir, name).takeIf { it.canonicalFile.parentFile == dir.canonicalFile }
    }

    private fun filesIn(dir: File, suffix: String): List<File> {
        if (!dir.exists()) return emptyList()
        return (dir.listFiles { f ->
            f.isFile && f.name.endsWith(suffix) && f.canonicalFile.parentFile == dir.canonicalFile
        } ?: throw IOException("Cannot read backup directory: ${dir.name}")).sortedBy { it.name }
    }

    private fun countJsonArray(json: String): Int =
        runCatching { org.json.JSONArray(json).length() }.getOrDefault(0)

    private fun readAll(context: Context, uri: Uri): ByteArray? = runCatching {
        context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
    }.getOrNull()

}
