package com.zerotoship.z2term.core

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.zerotoship.z2term.BuildConfig
import com.zerotoship.z2term.R
import com.zerotoship.z2term.channel.LocalPtyChannel
import com.zerotoship.z2term.service.TerminalAudioOutputs
import com.zerotoship.z2term.channel.ProcessChannel
import com.zerotoship.z2term.backup.AutoBackup
import com.zerotoship.z2term.channel.SerialChannel
import com.zerotoship.z2term.channel.SerialFlow
import com.zerotoship.z2term.channel.SerialLink
import com.zerotoship.z2term.channel.TcpSerialChannel
import com.zerotoship.z2term.channel.SshChannel
import com.zerotoship.z2term.channel.SshProfile
import com.zerotoship.z2term.channel.SshProfileStore
import com.zerotoship.z2term.service.ExitReasons
import com.zerotoship.z2term.service.NetGuard
import com.zerotoship.z2term.clipboard.ClipboardHistoryStore
import com.zerotoship.z2term.distro.DistroDownloader
import com.zerotoship.z2term.distro.DistroInstaller
import com.zerotoship.z2term.distro.DistroOperations
import com.zerotoship.z2term.distro.DistroSpec
import com.zerotoship.z2term.emulator.ScreenAnsi
import com.zerotoship.z2term.emulator.TerminalEmulator
import com.zerotoship.z2term.emulator.resolveTheme
import com.zerotoship.z2term.settings.CustomThemeStore
import com.zerotoship.z2term.proot.ProotLauncher
import com.zerotoship.z2term.settings.AppSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Terminal セッション本体。
 *
 * UI (ViewModel) と切り離されたライフサイクルで生存する。
 * フォアグラウンドサービスから参照されることで、Activity が破棄されても
 * PTY プロセスとエミュレータ状態を維持できる。
 *
 * M4 からは [SessionManager] が複数の [TerminalSession] を持ち、UI 側で
 * タブとして切替可能。`id` は不変、`label` は表示用のラベル (PTY モードが
 * 確定したタイミングで自動更新するが、ユーザー編集も可)。
 */
class TerminalSession(
    private val appContext: Context,
    override val id: String = java.util.UUID.randomUUID().toString(),
    initialLabel: String = "session",
    /**
     * このタブが所有する仮想 X ディスプレイ番号 (`:N`)。proot 起動時に環境変数
     * `DISPLAY=:N` / `Z2_DISPLAY=N` が注入され、端末内で `z2run <gui-app>` を実行すると
     * 同じ :N の Xvnc が自動起動・対応する GUI タブが z2term 側で開く (P3 = CUI⇄GUI 連動)。
     * [SessionManager.openNew] が払い出すので、既存の単独 GUI タブ (🖥 ボタン) と被らない。
     */
    override val display: Int = 1,
    /**
     * セッション復元 (v1) 用。アプリ kill 後の再起動でこのタブを復元するとき、保存されていた
     * distro を渡す。初回起動 (新規タブ) では null。startTerminal の最初の 1 回だけ
     * 消費し、それ以降の restart 等では通常の設定 (distro) に従う。
     */
    restoreDistroId: String? = null
) : AppSession {

    /** タブ表示名 (RUNNING になったら mode を反映、それ以前は "session") */
    private val _label = MutableStateFlow(initialLabel)
    override val label: StateFlow<String> = _label.asStateFlow()

    /**
     * 名前が**明示的に付けられた**か (`z2-session new <名前>` など)。
     *
     * true の間は、起動時の OS 名 (`spec.id`) でもシェルが出すタイトル (OSC 0/2) でも上書きしない。
     * これが無いと `z2-session new build` で付けた名前が、その直後の起動で OS 名に化けてしまい、
     * 名前を指定した意味が無くなる (実機で確認)。
     */
    private var labelPinned = false

    /**
     * このタブだけの実行エンジン (z2root / z2k / chroot)。null なら設定の値。開発モード
     * (`engineSelectorUnlocked`) のときだけ、`z2-session new --engine` が付ける。
     * 再起動しても保つ (タブが続く間)。
     */
    var engineOverride: String? = null

    /**
     * タブ名を設定する。[pinned] = true なら以後この名前を固定し、OS 名やシェルのタイトルで
     * 上書きされないようにする。
     */
    fun setLabel(s: String, pinned: Boolean = false) {
        _label.value = s
        if (pinned) labelPinned = true
    }

    /**
     * このタブが実際に起動した distro の id (proot 起動成功時に確定)。セッション復元の
     * 保存対象。未起動時は復元値、android-shではnull。
     */
    private val _distroId = MutableStateFlow(restoreDistroId)
    val distroId: StateFlow<String?> = _distroId.asStateFlow()

    // 復元値は startTerminal で 1 度だけ消費する (consume 後は null)。
    private var pendingRestoreDistroId: String? = restoreDistroId

    /**
     * このタブが**実際に**起動したエンジン名 (起動成功時に確定)。設定値ではなく実起動結果なので
     * 「設定では z2root だが未同梱で proot に倒れた」「chroot 失敗で proot にフォールバックした」
     * といったケースも正しく反映する。設定画面の信頼できるエンジン表示用 (未起動は null)。
     * 値は [AppSettings.ENGINE_Z2K]/[ENGINE_Z2ROOT]/[ENGINE_CHROOT] か [ENGINE_ANDROID_SH]。
     */
    private val _actualEngine = MutableStateFlow<String?>(null)
    val actualEngine: StateFlow<String?> = _actualEngine.asStateFlow()

    enum class TerminalState { IDLE, INSTALLING, STARTING, RUNNING, EXITED, ERROR }

    data class UiState(
        val state: TerminalState = TerminalState.IDLE,
        val mode: String = ""
    )

    /**
     * 端末ログ (ツールバー ⚪) の状態。
     *
     * @param recording 記録中か (ツールバーのボタンが点灯している状態)。
     * @param path      書き込み中のファイルの**端末から見たパス** (`~/z2term-log/....txt`)。
     * @param realPath  同じファイルの実パス (共有・SAF 用)。
     * @param bytes     これまでに書いたサイズ。ローテーションしないので目安として必ず出す。
     */
    data class LogState(
        val recording: Boolean = false,
        /**
         * 一時停止中 (1.0.154)。ファイルは開いたまま追記だけを止めている。[recording] は false。
         * 再開すると同じファイルの続きに書く。グループの枠の見出しのログボタンが使う。
         */
        val paused: Boolean = false,
        val path: String = "",
        val realPath: String = "",
        val bytes: Long = 0L,
        /** 再生用の記録 (1.2.72) の置き場。取っていなければ空。 */
        val replayPath: String = "",
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    // PTY 読込 + emulator 状態更新を 1 本のシリアル executor 上で実行する。
    // 書き手は1スレッドに直列化し、Mainの描画とはbufferの同じロックで排他する。
    // StateFlowの通知だけでは、次のPTY更新と描画の同時実行を防げない。
    private val emulatorExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "z2term-emu-${id.take(8)}").apply { isDaemon = true }
    }
    private val emulatorDispatcher = emulatorExecutor.asCoroutineDispatcher()

    /**
     * PTY / SSH への書き込みと大きさの通知を、**1 本のスレッドに打った順で**並べる (1.0.158)。
     *
     * ⚠⚠ 以前は書き込み 1 回ごとに `Dispatchers.IO` (共有のスレッド群) へ投げていたので、続けて
     * 打つと**同じ出口へ複数のスレッドが同時に書いていた**。SSH (JSch) の出口は同時に書かれる
     * 前提で作られておらず、組み立て途中のパケットが壊れて、相手 (OpenSSH) が
     * `message authentication code incorrect` で接続を切っていた (PC 側の記録で確認:
     * アプリ内蔵の鍵の接続だけが 16 秒・5 分で切れ、タブで打つ ssh の接続は切れていない)。
     * 投げる先がばらばらなので、ローカルのタブでも打った順に届く保証が無かった。
     */
    private val writeExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "z2term-write-${id.take(8)}").apply { isDaemon = true }
    }
    private val writeDispatcher = writeExecutor.asCoroutineDispatcher()

    private val installer = DistroInstaller(appContext)
    private val downloader = DistroDownloader(appContext)
    private val launcher = ProotLauncher(appContext)
    private val settings = AppSettings(appContext)

    private val _cwd = MutableStateFlow("")
    val cwd: StateFlow<String> = _cwd.asStateFlow()

    // --- 繋ぎっぱなしの相手 (z2-session attach) ------------------------------
    //
    // PTY から読んだ生バイトを、画面へ流すのと同時にここへも流す。⚠ **端末ログ (C1) と
    // 同じ塊・同じ場所**で複製する: 別の所で作り直すと「画面には出たのに繋いだ先には来ない」
    // 類のズレができる。
    //
    // CopyOnWriteArrayList: 読む側 (PTY 読み取りスレッド) が圧倒的に多く、足し引きは
    // 繋ぐ/抜けるの瞬間だけ。ロックを取らずに回せる形にしておく。
    private val attachSinks = java.util.concurrent.CopyOnWriteArrayList<(ByteArray) -> Unit>()

    private val _attachedCount = MutableStateFlow(0)

    /** 今このタブに外から繋がっている数 (`z2-session list` の `@` 印)。 */
    val attachedCount: StateFlow<Int> = _attachedCount.asStateFlow()

    /**
     * 画面 (スマホ) 側が要求している広さ。⚠ **繋いでいる間は PTY へ渡さずここに覚えるだけ**で、
     * 抜けたときにこれを流し直して元へ戻す。
     *
     * 覚えておかないと戻せない: 画面側の resize は `LaunchedEffect(session.id, rows, cols)` が
     * 駆動していて、**行×列が変わらない限り二度と走らない** (`TerminalRenderer.kt`)。
     * つまり抜けた瞬間に誰も「スマホの広さ」を教え直してくれない。
     */
    @Volatile private var screenRows = 0
    @Volatile private var screenCols = 0

    /**
     * 繋ぎっぱなしの相手を 1 つ足す。**戻り値を呼ぶと外れる。**
     *
     * ⚠ 外し方を戻り値で渡すのは、繋いだ側が異常終了したときに確実に外させるため。
     * 一覧を持たせて id で消す形にすると、消し忘れたぶんだけ PTY の出力が行き場を失う。
     */
    fun addAttachSink(sink: (ByteArray) -> Unit): () -> Unit {
        attachSinks.add(sink)
        _attachedCount.value = attachSinks.size
        return {
            if (attachSinks.remove(sink)) {
                _attachedCount.value = attachSinks.size
                if (attachSinks.isEmpty()) restoreScreenSize()
            }
        }
    }

    /**
     * 繋いだ側の広さに合わせる (ユーザー判断・2026-08-20)。
     *
     * ⚠ **この間スマホ側のタブは折り返しが合わず崩れて見える**。承知のうえの選択で、
     * 最後の 1 人が抜ければ [restoreScreenSize] で戻る。
     */
    fun setAttachSize(rows: Int, cols: Int) {
        if (rows <= 0 || cols <= 0) return
        applySize(rows, cols)
    }

    /** 誰も繋いでいない状態へ戻す。スマホ側の広さを流し直す。 */
    private fun restoreScreenSize() {
        if (screenRows > 0 && screenCols > 0) applySize(screenRows, screenCols)
    }

    /** 見ていないときの「出力が止まった」の判定 ([TabAttention])。 */
    private val attention = AttentionState().also { TabAttention.start(appContext) }
    @Volatile private var silenceJob: Job? = null

    val emulator = TerminalEmulator(
        output = { bytes -> writeToPty(bytes) },
        initialRows = 24,
        initialColumns = 80,
        clipboardWriter = { text ->
            val cm = appContext.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("z2term", text))
            ClipboardHistoryStore.record(text)
            _toastEvents.tryEmit(appContext.resources.getQuantityString(
                    R.plurals.toast_copy_from_remote, text.length, text.length
                ))
        },
        // 名前を明示的に付けたタブ (labelPinned) は、シェルが出すタイトルでも上書きしない。
        titleSetter = { title -> if (title.isNotBlank() && !labelPinned) _label.value = title.take(20) },
        cwdSetter = { path -> _cwd.value = path },
        // 入力待ちになった CLI の合図 (BEL / OSC 9 / OSC 777)。見ていないタブなら通知する。
        // 入力を送った直後のベルは、その入力への返事なので知らせない (1.0.159・[bellAnswersInput])。
        bellHandler = { if (!bellAnswersInput(SystemClock.elapsedRealtime(), lastInputAt)) signal(null, null) },
        notifyHandler = { title, body -> signal(title, body) },
        // DA2 / XTVERSION で名乗る版数。エミュレータ側は Android に依存しないので here で渡す。
        versionName = BuildConfig.VERSION_NAME,
        versionCode = BuildConfig.VERSION_CODE
    )

    private val _uiState = MutableStateFlow(UiState())
    val uiState: StateFlow<UiState> = _uiState.asStateFlow()

    private val _redrawTick = MutableStateFlow(0)
    val redrawTick: StateFlow<Int> = _redrawTick.asStateFlow()

    private val _scrollOffset = MutableStateFlow(0)
    val scrollOffset: StateFlow<Int> = _scrollOffset.asStateFlow()

    private val _cellMetrics = MutableStateFlow(CellMetrics())
    val cellMetrics: StateFlow<CellMetrics> = _cellMetrics.asStateFlow()

    // --- 端末ログ (ツールバー ⚪) ---
    // 記録の ON/OFF は**タブごと**の状態で、永続化しない (アプリを開き直すと必ず OFF)。
    // 画面に出たものがそのままファイルに入る機能なので、意図せず記録が続いている状態を作らない。
    private var logger: SessionLogger? = null
    /** 一時停止中は PTY の出力をログへ渡さない (読み取りスレッドから見る)。 */
    @Volatile private var logPaused = false
    /**
     * 読みやすい形の記録で、画面から確定した行を集めるもの (1.2.58)。生ログ (raw) のときは null。
     * 置くのも外すのもバッファのロックの中で行う ([ScreenLineRecorder])。
     */
    @Volatile private var lineRecorder: ScreenLineRecorder? = null
    /**
     * 再生用の記録 (asciicast v2、1.2.72)。⚪ の設定「再生用の記録も取る」のときだけ、記録と一緒に始めて一緒に止める。
     * 出力と大きさの変化を、どちらもエミュレータのスレッドから渡す (届いた順に並べるため)。
     */
    @Volatile private var castWriter: CastWriter? = null
    private val _logState = MutableStateFlow(LogState())
    val logState: StateFlow<LogState> = _logState.asStateFlow()

    private val _selection = MutableStateFlow<TerminalSelection?>(null)
    val selection: StateFlow<TerminalSelection?> = _selection.asStateFlow()

    /** 指で選択範囲を動かしている間だけ true。拡大鏡に写らないよう、コピーボタンをこの間は隠す。 */
    private val _selectionDragging = MutableStateFlow(false)
    val selectionDragging: StateFlow<Boolean> = _selectionDragging.asStateFlow()

    fun updateCellMetrics(metrics: CellMetrics) { _cellMetrics.value = metrics }
    fun setSelection(s: TerminalSelection?) { _selection.value = s }
    fun clearSelection() { _selection.value = null }
    fun setSelectionDragging(dragging: Boolean) { _selectionDragging.value = dragging }

    /** 現在の選択範囲をクリップボードへコピーし、Toast を発火する。 */
    fun copySelectionToClipboard() {
        val sel = _selection.value ?: return
        val text = emulator.buffer.getRangeText(
            sel.startAbsRow, sel.startCol, sel.endAbsRow, sel.endCol,
            joinFitted = baseSettings.value.copyJoinFitted
        )
        if (text.isEmpty()) {
            _toastEvents.tryEmit(appContext.getString(R.string.toast_selection_empty))
            return
        }
        val cm = appContext.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("z2term", text))
        ClipboardHistoryStore.record(text)
        _toastEvents.tryEmit(appContext.resources.getQuantityString(
                R.plurals.toast_copy, text.length, text.length
            ))
    }

    /**
     * いまクリップボードにあるテキスト (無ければ null)。
     *
     * 貼る前に中身を見たい呼び元 (複数行の確認・0.8.232) のために、読み取りだけを切り出す。
     * 読むだけなのでクリップボードは書き換えない。
     */
    fun clipboardText(): String? {
        val cm = appContext.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        return cm.primaryClip?.getItemAt(0)?.coerceToText(appContext)?.toString()
    }

    /** クリップボードのテキストをペースト (PTY へ送出)。 */
    fun pasteFromClipboard() {
        val cm = appContext.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val text = cm.primaryClip?.getItemAt(0)?.coerceToText(appContext)?.toString() ?: return
        // 内容は既にクリップボードにある。再セットするとクリップ変更リスナーが「新規コピー」と
        // 誤認して履歴へ積む (= 貼り付けたのにコピーされる) ため、通常の貼り付けでは同期しない。
        pasteText(text, syncClipboard = false)
    }

    /**
     * 任意のテキストをペーストする (クリップボード履歴シートからの選択で使う)。
     * [syncClipboard] が true のときだけシステムクリップボードにも反映する
     * (履歴から選んだ本文を以後の貼り付けと揃えるため)。通常の貼り付けは既にクリップに
     * 入っている内容なので false を渡し、無用なクリップ書き換え (履歴の重複積み) を避ける。
     * [submit] は案内の実行用。貼り付け終了マーカーの後に Enter を付け、1回の書込みで送る。
     */
    fun pasteText(text: String, syncClipboard: Boolean = true, submit: Boolean = false) {
        if (text.isEmpty()) return
        if (syncClipboard) {
            val cm = appContext.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("z2term", text))
        }
        // Preserve paste/Enter ordering inside one asynchronous PTY write.
        writeBytes(terminalPasteBytes(text, emulator.bracketedPasteMode, submit))
    }

    private val _toastEvents = MutableSharedFlow<String>(replay = 0, extraBufferCapacity = 4)
    val toastEvents = _toastEvents.asSharedFlow()

    private val baseSettings: StateFlow<AppSettings.Snapshot> = settings.flow.stateIn(
        scope = scope, started = SharingStarted.Eagerly, initialValue = AppSettings.Snapshot()
    )

    /** このタブだけの文字サイズ (ブロードキャスト中のピンチで決まる)。null なら全タブ共通の設定に従う。 */
    private val tabFontSize = MutableStateFlow<Float?>(null)

    val settingsFlow: StateFlow<AppSettings.Snapshot> = combine(baseSettings, tabFontSize) { base, tabSp ->
        if (tabSp == null) base else base.copy(fontSizeSp = tabSp)
    }.stateIn(scope = scope, started = SharingStarted.Eagerly, initialValue = AppSettings.Snapshot())

    private val _playback = MutableStateFlow<CastPlayback.Screen?>(null)
    internal val playback = _playback.asStateFlow()
    @Volatile private var playbackJob: Job? = null

    /** The new tab starts its normal shell only once playback has ended or been interrupted. */
    internal fun playRecording(file: File) {
        check(_uiState.value.state == TerminalState.IDLE)
        _uiState.value = UiState(TerminalState.RUNNING, "replay")
        playbackJob = scope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
            try {
                val prefs = settings.flow.first()
                withContext(Dispatchers.IO) {
                    CastPlayback.stream(file, screen = { view ->
                        withContext(Dispatchers.Main) {
                            if (_playback.value == null) {
                                view.emu.colors.applyTheme(resolveTheme(prefs.themeName, CustomThemeStore.theme.value))
                                view.emu.ambiguousAsWide = prefs.ambiguousAsWide
                            }
                            view.fontSp?.let { setTabFontSize(it) }
                            _playback.value = view
                        }
                    }, redraw = { bumpRedrawImmediate() })
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Cast playback failed", e)
                _toastEvents.tryEmit(appContext.getString(R.string.banner_start_failed, file.name))
            } finally {
                _playback.value = null
                playbackJob = null
                _uiState.update { if (it.mode == "replay") UiState() else it }
                bumpRedrawImmediate()
            }
        }
    }

    private var channel: ProcessChannel? = null

    /** シリアルのタブなら、その口 (1.0.208、AI の `serial_*` 道具が使う)。USB でもネットワーク越しでも。それ以外のタブは null。 */
    val serialChannel: SerialLink? get() = channel as? SerialLink
    private var readJob: Job? = null
    private var distroRemovalPaused = false

    /**
     * いま SSH で繋いでいる相手 (0.8.388)。通信量の上限で**切るかどうかの判断にだけ**使う —
     * 家の中への接続はモバイル通信を使わないので切らない ([NetGuard.isLocalTarget])。
     */
    @Volatile private var sshHost: String? = null

    /**
     * **自分で畳んだのか、外から殺されたのか**の区別 (0.8.378)。
     *
     * タブを閉じる / 再起動 / distro 切替 / SSH へ切替は、どれも PTY のプロセスを
     * シグナルで終わらせる = 外から殺されたときと**終了コードが見分けられない**。
     * ここが false のまま終わったものだけを異常終了として記録する。
     */
    @Volatile private var selfClosed = false

    private val audioOutputs = TerminalAudioOutputs()

    /** Only the running local terminal may create an output, never an SSH connection. */
    fun audioCommand(action: String, distro: String, token: String): String = synchronized(audioOutputs) {
        if (action == "close") {
            audioOutputs.close(token)
            return@synchronized "closed"
        }
        check(!selfClosed && isRunning && channel is LocalPtyChannel && _distroId.value == distro) {
            "z2-audio: run this command in a local Linux terminal tab"
        }
        when (action) {
            "open" -> audioOutputs.open()
            "ready" -> if (audioOutputs.ready(token)) "ready" else "waiting"
            else -> error("z2-audio: unknown audio operation")
        }
    }

    /**
     * 意図してチャネルを畳む。⚠ **畳むときは必ずここを通すこと** — 直接
     * `channel?.close()` を書くと [selfClosed] が立たず、利用者がタブを閉じただけで
     * 「外から殺された」と記録される。
     */
    private fun closeChannel() {
        playbackJob?.cancel()
        synchronized(audioOutputs) {
            selfClosed = true
            audioOutputs.closeAll()
        }
        channel?.close()
        channel = null
        sshHost = null
        readJob?.cancel()
    }

    /**
     * 通信量の上限に達したので外向きの SSH を畳む (0.8.388・[NetGuard.enforce] から)。
     *
     * ⚠ **家の中への接続は畳まない**。モバイル通信を 1 バイトも使っていない接続を切るのは、
     * 使いすぎを止めることと関係がない (利用者の要望でもある)。SSH でないタブも触らない。
     * ⚠ 畳む前に**理由をその画面へ書く** — 黙って切れると、通信が悪いのか壊れたのか
     * 分からないまま繋ぎ直しを繰り返すことになる。
     */
    fun disconnectForNetLimit() {
        val host = sshHost ?: return
        if (NetGuard.isLocalTarget(host)) return
        scope.launch {
            writeBanner(appContext.getString(R.string.net_limit_disconnected))
            closeChannel()
        }
    }

    val isRunning: Boolean get() = _uiState.value.state == TerminalState.RUNNING

    /**
     * いま PTY の前景プロセスグループがシェル以外か (= 何らかの子プロセスが実行中)。
     *
     * 用途: マウスレポート ON の TUI が exit 時にレポートを切り忘れたまま戻ってきても、
     * シェル前景なら primary 画面のスワイプを wheel 送信ではなく scrollback に倒すための
     * 判定。channel が判定不能 (SSH 等) なら `true` を返し従来挙動を維持する。
     */
    val hasForegroundChild: Boolean
        get() = channel?.hasForegroundChild ?: true

    /**
     * タブ削除確認用の「動作中」判定。RUNNING かつ前景プロセスがシェル以外 (子プロセス実行中)
     * のときだけ true。起動前 / 終了後や、プロンプトでシェルが前景のときは false で即削除に倒す。
     */
    override val isBusy: Boolean
        get() = isRunning && hasForegroundChild

    /** 前景プロセスを実際に見られるチャネル (ローカル PTY) のときだけ、印の表示に使ってよい。 */
    override val busyKnown: Boolean
        get() = isRunning && channel?.supportsForegroundChild == true

    init {
        CustomThemeStore.ensureLoaded(appContext)
        scope.launch {
            // 設定 (themeName 等) と ユーザー独自テーマを併せて監視。独自テーマ編集でも
            // 選択中なら即エミュレータへ反映される。
            combine(settingsFlow, CustomThemeStore.theme) { snapshot, custom ->
                snapshot to custom
            }.collect { (snapshot, custom) ->
                castWriter?.fontChanged(snapshot.fontSizeSp)
                val theme = resolveTheme(snapshot.themeName, custom)
                emulator.colors.applyTheme(theme)
                emulator.buffer.scrollbackCapacity = snapshot.scrollbackLines
                emulator.ambiguousAsWide = snapshot.ambiguousAsWide
                applyKittyExternalTransferSetting(snapshot.kittyExternalFileEnabled)
                bumpRedraw()
            }
        }
    }

    /**
     * 起動中のセッションに紐づく rootfs root (`<filesDir>/distros/<distroId>`)。
     * Kitty graphics の file/temp/shm 経路でゲスト→ホストパス変換に使う。
     * 起動前 / 起動失敗時は null。
     */
    private var activeRootfsRoot: java.io.File? = null

    /**
     * `kittyExternalFileEnabled` (AppSettings の opt-in) と現在の rootfs から、
     * Kitty graphics の外部転送ソースを再構築して emulator に注入する。
     * opt-in OFF / rootfs 未確定 のときは null を入れ、 parser は file/temp/shm を破棄する。
     */
    private fun applyKittyExternalTransferSetting(enabled: Boolean) {
        val root = activeRootfsRoot
        emulator.setKittyExternalTransfer(
            if (enabled && root != null && root.isDirectory) {
                com.zerotoship.z2term.emulator.KittyHostTransferSource(root)
            } else null
        )
    }

    fun setThemeName(name: String) { scope.launch { settings.setTheme(name) } }
    /** タブのメニューで一時的に切り替えた状態。null なら設定の標準に従う。保存しない。 */
    private val tabNoWrap = MutableStateFlow<Boolean?>(null)

    /** このタブを折り返さずに表示するか。 */
    val noWrap: StateFlow<Boolean> = combine(baseSettings, tabNoWrap) { base, tab -> tab ?: base.noWrap }
        .stateIn(scope, SharingStarted.Eagerly, AppSettings.DEFAULT_NO_WRAP)

    /** 折り返しなしのときの横の表示位置 (px)。 */
    private val _scrollXPx = MutableStateFlow(0f)
    val scrollXPx: StateFlow<Float> = _scrollXPx.asStateFlow()

    fun toggleNoWrap() {
        val next = !(tabNoWrap.value ?: baseSettings.value.noWrap)
        tabNoWrap.value = next
        _scrollXPx.value = 0f
        _toastEvents.tryEmit(appContext.getString(if (next) R.string.no_wrap_on else R.string.no_wrap_off))
    }

    /** 設定画面の標準: タブごとの一時的な切り替えをなくして、全タブをこの状態に揃える。 */
    fun setNoWrapDefault(value: Boolean) {
        SessionManager.sessions.value.filterIsInstance<TerminalSession>().forEach {
            it.tabNoWrap.value = null
            it.setScrollX(0f)
        }
        scope.launch { settings.setNoWrap(value) }
    }

    fun setScrollX(px: Float) { _scrollXPx.value = px.coerceAtLeast(0f) }

    /** 打った直後か。出力だけで横の表示位置を動かさないために見る。 */
    val typedRecently: Boolean get() = SystemClock.elapsedRealtime() - lastInputAt < TYPED_RECENTLY_MS

    /** 全タブ共通の文字サイズ。 */
    val baseFontSizeSp: Float get() = baseSettings.value.fontSizeSp
    /** このタブがいま使っている文字サイズ。 */
    val currentFontSizeSp: Float get() = tabFontSize.value ?: baseFontSizeSp
    val hasTabFontSize: Boolean get() = tabFontSize.value != null

    /**
     * ピンチで変えている最中の文字サイズ (1.2.6・利用者の要望)。端末の真ん中に出して、大きさを合わせやすくする。
     * 変わるたびに出し直し、変わらなくなって 1.2 秒で消える (null)。
     */
    private val _fontSizeHint = MutableStateFlow<Float?>(null)
    val fontSizeHint: StateFlow<Float?> = _fontSizeHint.asStateFlow()
    @Volatile private var fontSizeHintJob: Job? = null
    fun showFontSizeHint(sp: Float) {
        _fontSizeHint.value = sp
        fontSizeHintJob?.cancel()
        fontSizeHintJob = scope.launch { delay(1200); _fontSizeHint.value = null }
    }
    fun setTabFontSize(sp: Float?) { tabFontSize.value = sp }
    fun setBaseFontSize(sp: Float) { scope.launch { settings.setFontSize(sp) } }

    /** 設定画面の文字サイズ: タブごとの違いをなくして、全タブをこの大きさに揃える。 */
    fun setFontSize(sp: Float) {
        SessionManager.sessions.value.filterIsInstance<TerminalSession>().forEach { it.setTabFontSize(null) }
        setBaseFontSize(sp)
    }
    fun setScrollbackLines(lines: Int) { scope.launch { settings.setScrollbackLines(lines) } }
    fun setNoWrapCols(cols: Int) { scope.launch { settings.setNoWrapCols(cols) } }
    fun setCopyJoinFitted(v: Boolean) { scope.launch { settings.setCopyJoinFitted(v) } }
    fun setDistro(id: String) { scope.launch { settings.setDistro(id) } }
    fun setFontId(id: String) { scope.launch { settings.setFontId(id) } }
    fun setKeyboardFontId(id: String) { scope.launch { settings.setKeyboardFontId(id) } }
    fun setAmbiguousAsWide(v: Boolean) { scope.launch { settings.setAmbiguousAsWide(v) } }
    fun setInitCommand(value: String) { scope.launch { settings.setInitCommand(value) } }
    fun setKeyboardStyleId(id: String) { scope.launch { settings.setKeyboardStyleId(id) } }
    fun setKeyboardNumberFace(enabled: Boolean) { scope.launch { settings.setKeyboardNumberFace(enabled) } }
    fun setImePrediction(enabled: Boolean) { scope.launch { settings.setImePrediction(enabled) } }
    fun setKeyboardFaceOrder(orderId: String) { scope.launch { settings.setKeyboardFaceOrder(orderId) } }
    fun setKeyboardFaceEnabledIds(ids: String) { scope.launch { settings.setKeyboardFaceEnabledIds(ids) } }
    /** 自分で作ったキー配列の束を丸ごと保存する (0.8.408)。⚠ 束は常に全体を渡す。 */
    fun setKeyboardLayoutsJson(json: String) { scope.launch { settings.setKeyboardLayoutsJson(json) } }
    /** いま使うキー配列を選ぶ (0.8.408)。**空文字 = 既定のプリセット**。 */
    fun setKeyboardLayoutActiveId(id: String) { scope.launch { settings.setKeyboardLayoutActiveId(id) } }
    fun setKeyboardMode(mode: String) { scope.launch { settings.setKeyboardMode(mode) } }
    fun setKeepAliveService(enabled: Boolean) { scope.launch { settings.setKeepAliveService(enabled) } }
    /** 初回ガイド (最初の 3 枚) を出し終えたことを覚える。 */
    fun setIntroDone(done: Boolean) { scope.launch { settings.setIntroDone(done) } }
    fun setNoOsNoticeDismissed(dismissed: Boolean) { scope.launch { settings.setNoOsNoticeDismissed(dismissed) } }
    fun setAttentionSignal(enabled: Boolean) { scope.launch { settings.setAttentionSignal(enabled) } }
    fun setAttentionSilence(enabled: Boolean) { scope.launch { settings.setAttentionSilence(enabled) } }
    fun setAttentionSilenceSec(seconds: Int) { scope.launch { settings.setAttentionSilenceSec(seconds) } }
    fun setKeepScreenOn(enabled: Boolean) { scope.launch { settings.setKeepScreenOn(enabled) } }
    fun setScreenBrightness(level: Float?) { scope.launch { settings.setScreenBrightness(level) } }
    fun setSpecialKeyLayoutJson(json: String) { scope.launch { settings.setSpecialKeyLayoutJson(json) } }
    fun setSpecialKeyBar(enabled: Boolean) { scope.launch { settings.setSpecialKeyBar(enabled) } }
    fun setToolbarOrder(csv: String) { scope.launch { settings.setToolbarOrder(csv) } }
    fun setToolbarHidden(csv: String) { scope.launch { settings.setToolbarHidden(csv) } }
    fun setUpdateDownloadDir(value: String) { scope.launch { settings.setUpdateDownloadDir(value) } }
    fun setUpdateKeepApk(value: Boolean) { scope.launch { settings.setUpdateKeepApk(value) } }
    // 定期バックアップ (0.8.386)。⚠ **設定を書いたらその場で予約を貼り直す** — 書いただけでは
    // 次の書き出しは今までの時刻のまま動く (または止まったまま動かない)。
    fun setAutoBackupEnabled(value: Boolean) {
        scope.launch { settings.setAutoBackupEnabled(value); AutoBackup.schedule(appContext) }
    }
    fun setAutoBackupFolder(treeUri: String) {
        scope.launch { settings.setAutoBackupFolder(treeUri); AutoBackup.schedule(appContext) }
    }
    /** 定期バックアップの合言葉 (0.8.452)。⚠ 予約は貼り直さない (時刻に関係しないため)。 */
    fun setAutoBackupPassphrase(value: String) {
        scope.launch { settings.setAutoBackupPassphrase(value) }
    }
    // 通信量の上限 (0.8.388)。⚠ ON/OFF のときだけ見張りを置き直す (間隔は固定なので、
    // 上限や締め日を変えても予約そのものは変わらない)。
    fun setNetLimitEnabled(value: Boolean) {
        scope.launch {
            settings.setNetLimitEnabled(value)
            withContext(Dispatchers.IO) { NetGuard.schedule(appContext) }
        }
    }
    fun setNetLimitMb(value: Int) { scope.launch { settings.setNetLimitMb(value) } }
    fun setNetLimitResetDay(value: Int) { scope.launch { settings.setNetLimitResetDay(value) } }
    fun setNetLimitWifiExempt(value: Boolean) { scope.launch { settings.setNetLimitWifiExempt(value) } }
    fun setAutoBackupSchedule(
        interval: String,
        dayOfWeek: Int,
        dayOfMonth: Int,
        hour: Int,
        minute: Int,
        keep: Int
    ) {
        scope.launch {
            settings.setAutoBackupSchedule(interval, dayOfWeek, dayOfMonth, hour, minute, keep)
            AutoBackup.schedule(appContext)
        }
    }
    fun setSessionLogDir(value: String) { scope.launch { settings.setSessionLogDir(value) } }
    fun setSessionLogNameTemplate(value: String) { scope.launch { settings.setSessionLogNameTemplate(value) } }
    fun setSessionLogTimeFormat(value: String) { scope.launch { settings.setSessionLogTimeFormat(value) } }
    fun setSessionLogIncludeScrollback(value: Boolean) { scope.launch { settings.setSessionLogIncludeScrollback(value) } }
    fun setSessionLogAppend(value: Boolean) { scope.launch { settings.setSessionLogAppend(value) } }
    fun setSessionLogRaw(value: Boolean) { scope.launch { settings.setSessionLogRaw(value) } }
    fun setSessionLogAltScreen(value: Boolean) { scope.launch { settings.setSessionLogAltScreen(value) } }
    fun setSessionLogReplay(value: Boolean) { scope.launch { settings.setSessionLogReplay(value) } }
    fun setSessionLogAutoStart(value: Boolean) { scope.launch { settings.setSessionLogAutoStart(value) } }
    fun setSessionLogMaskSecrets(value: Boolean) { scope.launch { settings.setSessionLogMaskSecrets(value) } }
    fun setSessionLogTimestamp(value: Boolean) { scope.launch { settings.setSessionLogTimestamp(value) } }
    fun setConfirmBeforeDownload(enabled: Boolean) { scope.launch { settings.setConfirmBeforeDownload(enabled) } }
    fun setGuiSize(value: String) { scope.launch { settings.setGuiSize(value) } }
    fun setGuiSizeMagnification(value: Float) { scope.launch { settings.setGuiSizeMagnification(value) } }
    fun setGuiDirect(enabled: Boolean) { scope.launch { settings.setGuiDirect(enabled) } }
    fun setGuiAudioEnabled(enabled: Boolean) { scope.launch { settings.setGuiAudioEnabled(enabled) } }
    fun setGuiMagnification(value: Float) { scope.launch { settings.setGuiMagnification(value) } }
    fun setGuiHoldRingDelayMs(value: Int) { scope.launch { settings.setGuiHoldRingDelayMs(value) } }
    fun setGuiHoldRingMs(value: Int) { scope.launch { settings.setGuiHoldRingMs(value) } }
    fun setGuiPointerSpeed(value: Float) { scope.launch { settings.setGuiPointerSpeed(value) } }
    fun setGuiPointerAccel(value: Int) { scope.launch { settings.setGuiPointerAccel(value) } }
    fun setGuiGestures(encoded: String) { scope.launch { settings.setGuiGestures(encoded) } }
    fun setGuiDoubleTapMs(value: Int) { scope.launch { settings.setGuiDoubleTapMs(value) } }
    fun setGuiMultiTapMs(value: Int) { scope.launch { settings.setGuiMultiTapMs(value) } }
    fun setGuiAnchorDelayMs(value: Int) { scope.launch { settings.setGuiAnchorDelayMs(value) } }
    fun resetGuiTouch() { scope.launch { settings.resetGuiTouch() } }
    fun setGuiScrollSpeed(value: Float) { scope.launch { settings.setGuiScrollSpeed(value) } }
    fun setGuiScrollReverse(value: Boolean) { scope.launch { settings.setGuiScrollReverse(value) } }
    fun setGuiScrollFling(value: Boolean) { scope.launch { settings.setGuiScrollFling(value) } }
    fun setLandscapeKeyboardPosition(value: String) { scope.launch { settings.setLandscapeKeyboardPosition(value) } }
    fun setLandscapeRailPosition(value: String) { scope.launch { settings.setLandscapeRailPosition(value) } }
    fun setLandscapeKeyboardWidthDp(value: Float) { scope.launch { settings.setLandscapeKeyboardWidthDp(value) } }
    fun setLandscapeKeyboardHeightDp(value: Float) { scope.launch { settings.setLandscapeKeyboardHeightDp(value) } }
    fun setPortraitKeyboardHeightDp(value: Float) { scope.launch { settings.setPortraitKeyboardHeightDp(value) } }
    fun setPortraitKeyboardWidthPercent(value: Float) { scope.launch { settings.setPortraitKeyboardWidthPercent(value) } }
    fun setKeyLabelScalePercent(value: Float) { scope.launch { settings.setKeyLabelScalePercent(value) } }
    fun setLandscapeBottomKeyboardWidthPercent(value: Float) { scope.launch { settings.setLandscapeBottomKeyboardWidthPercent(value) } }
    fun setFloatingKeyboardPosition(landscape: Boolean, x: Float, y: Float) {
        scope.launch { settings.setFloatingKeyboardPosition(landscape, x, y) }
    }
    fun setEngineSelectorUnlocked(value: Boolean) { scope.launch { settings.setEngineSelectorUnlocked(value) } }
    fun setRootChrootUnlocked(value: Boolean) { scope.launch { settings.setRootChrootUnlocked(value) } }
    fun setExecutionEngine(value: String) { scope.launch { settings.setExecutionEngine(value) } }
    /** すべての設定を初期値へ戻す (「初期化」)。エンジンも既定の z2k に戻る (1.2.0。それまでは z2root)。 */
    fun resetSettings() { scope.launch { settings.resetToDefaults() } }
    fun setExternalStorageEnabled(value: Boolean) { scope.launch { settings.setExternalStorageEnabled(value) } }
    fun setAndroidHostBindEnabled(value: Boolean) { scope.launch { settings.setAndroidHostBindEnabled(value) } }
    fun setTraceLogEnabled(value: Boolean) { scope.launch { settings.setTraceLogEnabled(value) } }
    fun setServerEntries(json: String) { scope.launch { settings.setServerEntries(json) } }
    fun setServersAutostartOnBoot(enabled: Boolean) { scope.launch { settings.setServersAutostartOnBoot(enabled) } }
    fun setServersLowPower(enabled: Boolean) { scope.launch { settings.setServersLowPower(enabled) } }
    fun setAppLockEnabled(enabled: Boolean) { scope.launch { settings.setAppLockEnabled(enabled) } }
    fun setAppLockGraceSec(seconds: Int) { scope.launch { settings.setAppLockGraceSec(seconds) } }
    fun setEdgeOutsideLongPressSettings(enabled: Boolean) { scope.launch { settings.setEdgeOutsideLongPressSettings(enabled) } }
    /** 切ったら、いま浮かべているアイコンも消す ([com.zerotoship.z2term.edge.FreeformDock])。 */
    fun setFreeformDock(enabled: Boolean) {
        scope.launch { settings.setFreeformDock(enabled) }
        com.zerotoship.z2term.edge.FreeformDock.setOptions(dock = enabled)
    }
    fun setSshResponsive(enabled: Boolean) {
        scope.launch {
            settings.setSshResponsive(enabled)
        }
    }
    fun setAttachedFrame(enabled: Boolean) {
        scope.launch {
            settings.setAttachedFrame(enabled)
            com.zerotoship.z2term.edge.FreeformDock.setOptions(frame = enabled)
        }
    }
    fun setFreeformIconFrame(enabled: Boolean) {
        scope.launch { settings.setFreeformIconFrame(enabled) }
        com.zerotoship.z2term.edge.FreeformDock.setOptions(iconFrame = enabled)
    }
    fun setNotificationCaptureEnabled(enabled: Boolean) { scope.launch { settings.setNotificationCaptureEnabled(enabled) } }
    fun setNotificationLogEnabled(enabled: Boolean) { scope.launch { settings.setNotificationLogEnabled(enabled) } }
    fun setNotificationLogFormat(template: String) { scope.launch { settings.setNotificationLogFormat(template) } }
    fun setNotificationLogPrepend(enabled: Boolean) { scope.launch { settings.setNotificationLogPrepend(enabled) } }
    fun setNotificationLogKeepDays(days: Int) { scope.launch { settings.setNotificationLogKeepDays(days) } }
    fun setSystemEventCaptureEnabled(enabled: Boolean) { scope.launch { settings.setSystemEventCaptureEnabled(enabled) } }
    fun setSystemEventLogFormat(template: String) { scope.launch { settings.setSystemEventLogFormat(template) } }
    fun setSystemEventLogPrepend(enabled: Boolean) { scope.launch { settings.setSystemEventLogPrepend(enabled) } }
    fun setUnlockWatchEnabled(enabled: Boolean) { scope.launch { settings.setUnlockWatchEnabled(enabled) } }
    fun setSmsCaptureEnabled(enabled: Boolean) { scope.launch { settings.setSmsCaptureEnabled(enabled) } }
    fun setSmsLogFormat(template: String) { scope.launch { settings.setSmsLogFormat(template) } }
    fun setSmsLogPrepend(enabled: Boolean) { scope.launch { settings.setSmsLogPrepend(enabled) } }
    fun setSmsLogKeepDays(days: Int) { scope.launch { settings.setSmsLogKeepDays(days) } }
    fun setKittyExternalFileEnabled(value: Boolean) { scope.launch { settings.setKittyExternalFileEnabled(value) } }
    fun setSgrMouseInputEnabled(value: Boolean) { scope.launch { settings.setSgrMouseInputEnabled(value) } }

    /** 設定で選ばれているディストロを使って起動。明示的指定があればそれを優先 */
    fun startTerminal(distroOverride: DistroSpec? = null) {
        // IDLE 以外なら起動済み/起動中なので何もしない。
        // SSH と PTY の二重起動レースを防ぐため、STARTING 含めて弾く。
        if (distroRemovalPaused || _uiState.value.state != TerminalState.IDLE) return
        _uiState.update { it.copy(state = TerminalState.STARTING) }

        scope.launch {
            // セッション復元: 明示 override が無い初回のみ、保存されていた distro を優先する。
            val restoreDistro = if (distroOverride == null) pendingRestoreDistroId else null
            pendingRestoreDistroId = null
            // settingsFlow は stateIn(Eagerly) の初期値が既定 Snapshot (distroId=alpine) なので、
            // アプリ更新・端末再起動直後など DataStore の初回 emit がまだ届いていないタイミングで
            // ここを通ると、選択中の OS ではなく既定 alpine で起動してしまうレースがある
            // (「希に alpine が立ち上がる」現象の正体)。確実に永続値を await してから決める。
            val persisted = settings.flow.first()
            val spec = distroOverride
                ?: restoreDistro?.let { DistroSpec.byId(it) }
                ?: DistroSpec.byId(persisted.distroId)
                ?: DistroSpec.ALPINE
            try {
                DistroOperations.use(spec.id).use {
                    // A new tab, restart, or z2-session new must not download the default OS.
                    // Explicit selection in Settings still installs the chosen distro.
                    if (distroOverride == null && !launcher.hasAnyDistro() &&
                        downloader.resolveLocalArchive(spec, detectAbiId()) == null) {
                        fallbackToAndroidSh()
                        return@launch
                    }
                    if (!launcher.isEngineAvailable()) {
                        Log.w(TAG, "z2root binary not present; falling back to android-sh")
                        writeBanner(appContext.getString(R.string.banner_z2root_missing))
                        fallbackToAndroidSh()
                        return@launch
                    }

                    if (!launcher.isDistroReady(spec.id)) {
                        // 初回 / バージョン更新どちらの経路でも同じバナーで案内
                        val rootfsExists = java.io.File(appContext.filesDir, "distros/${spec.id}").exists()
                        val banner = if (rootfsExists)
                            appContext.getString(R.string.banner_extracting_update, spec.displayName)
                        else
                            appContext.getString(R.string.banner_extracting_first, spec.displayName)
                        writeBanner(banner)
                        _uiState.update { it.copy(state = TerminalState.INSTALLING) }

                        // rootfs アーカイブが未取得なら先にダウンロードする。
                        if (downloader.resolveLocalArchive(spec, detectAbiId()) == null) {
                            val dlError = downloadDistroArchive(spec)
                            if (dlError != null) {
                                writeBanner(appContext.getString(R.string.banner_download_failed, spec.displayName, dlError.message))
                                writeBanner(appContext.getString(R.string.banner_check_network))
                                _uiState.update { it.copy(state = TerminalState.ERROR) }
                                return@launch
                            }
                        }

                        var installError: Throwable? = null
                        withContext(Dispatchers.IO) {
                            installer.install(spec).collect { progress ->
                                when (progress) {
                                    is DistroInstaller.Progress.Started -> writeBanner(appContext.getString(R.string.banner_extraction_start))
                                    is DistroInstaller.Progress.Extracting -> Unit
                                    is DistroInstaller.Progress.Configuring -> writeBanner(appContext.getString(R.string.banner_extraction_configuring))
                                    is DistroInstaller.Progress.Completed -> writeBanner(appContext.getString(R.string.banner_extraction_complete, spec.displayName))
                                    is DistroInstaller.Progress.Failed -> installError = progress.error
                                }
                            }
                        }

                        if (installError != null) {
                            writeBanner(appContext.getString(R.string.banner_extraction_failed, spec.displayName, installError?.message ?: ""))
                            writeBanner(appContext.getString(R.string.banner_extraction_fallback))
                            fallbackToAndroidSh()
                            return@launch
                        }
                    }

                    _uiState.update { it.copy(state = TerminalState.STARTING) }
                    writeBanner(appContext.getString(R.string.banner_distro_starting, spec.displayName))

                    val (rows, cols) = currentSize()
                    // 空の command は rootfs の /etc/passwd に設定された root のログインシェルを使う。
                    // ユーザーが OS 内で chsh 等により変更した値を、アプリ側から上書きしない。
                    val shell = ""
                    // P3 (CUI⇄GUI 連動): このタブの display 番号を proot env に渡す。
                    // exportDisplay=true で `DISPLAY=:N` も付与され、端末内 `z2run <gui-app>` が同じ
                    // :N の Xvnc を起動 → 対応する GUI タブが z2term 側で自動的に開く。
                    // ⚠ settingsFlow は開いた直後だとまだ既定値のことがあり、chroot を選んでいても z2root で開いていた。
                    // 上の OS の決定と同じく、保存されている値を待つ (1.2.39)。
                    val s = settings.flow.first()
                    val wantEngine = engineOverride ?: s.executionEngine
                    val useChroot = wantEngine == AppSettings.ENGINE_CHROOT && s.rootChrootUnlocked
                    // 実際に起動したエンジンを確定して記録する (設定値ではなく実起動結果。
                    // 設定画面の信頼できるエンジン表示用)。chroot 失敗時は z2root へ戻す。
                    var chrootUsed = false
                    val pty = if (useChroot) {
                        // 裏機能: root で実 chroot 起動。失敗時は z2root へフォールバック。
                        val chrootPty = runCatching {
                            launcher.launchChroot(
                                distroId = spec.id,
                                command = shell,
                                rows = rows,
                                cols = cols,
                                fallbackShell = spec.defaultShell,
                                display = display,
                                sessionId = id,
                            )
                        }.getOrElse { e ->
                            Log.w(TAG, "chroot launch failed, falling back to z2root", e)
                            null
                        }
                        if (chrootPty != null) {
                            chrootUsed = true
                            chrootPty
                        } else {
                            launcher.launch(
                                distroId = spec.id,
                                command = shell,
                                rows = rows,
                                cols = cols,
                                fallbackShell = spec.defaultShell,
                                display = display,
                                exportDisplay = true,
                                sessionId = id,
                                engine = engineOverride,
                            )
                        }
                    } else {
                        launcher.launch(
                            distroId = spec.id,
                            command = shell,
                            rows = rows,
                            cols = cols,
                            fallbackShell = spec.defaultShell,
                            display = display,
                            exportDisplay = true,
                            sessionId = id,
                            engine = engineOverride,
                        )
                    }
                    // launch の後に聞く: その中で z2k の起動の確かめに落ちたら z2root で起きている (自動の退避)
                    val engineUsed = if (chrootUsed) AppSettings.ENGINE_CHROOT
                        else launcher.resolveLaunchEngine(engineOverride, spec.id)
                    _actualEngine.value = engineUsed
                    val ch = LocalPtyChannel(pty)
                    channel = ch
                    _uiState.update { it.copy(state = TerminalState.RUNNING, mode = spec.id) }
                    // 名前を明示的に付けたタブ (labelPinned) は OS 名で上書きしない。
                    if (!labelPinned) _label.value = spec.id
                    _distroId.value = spec.id
                    // Kitty graphics の file/temp/shm 経路用に、 セッションの rootfs root を確定。
                    // opt-in 設定が ON ならこのタイミングで transfer source が注入される
                    // (combine 内の applyKittyExternalTransferSetting も同じ値を見る)。
                    activeRootfsRoot = java.io.File(appContext.filesDir, "distros/${spec.id}")
                    applyKittyExternalTransferSetting(settingsFlow.value.kittyExternalFileEnabled)
                    startReadLoop(ch)
                    // ⚠ **鍵束の用意は初期化コマンドより先**に流す (0.8.316)。Arch は鍵束が無いまま
                    // では pacman が何も入れられない ([ProotLauncher.needsPacmanKeyring]) ので、
                    // 利用者の初期化コマンドがパッケージ導入だった場合、順番が逆だと必ず失敗する。
                    scheduleStartupCommands(
                        pacmanKeyringCommandOrNull(spec.id),
                        settingsFlow.value.initCommand
                    )

                }
            } catch (e: Throwable) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                Log.e(TAG, "Failed to start terminal", e)
                writeBanner(appContext.getString(R.string.banner_start_failed, e.message ?: ""))
                writeBanner(appContext.getString(R.string.banner_extraction_fallback))
                fallbackToAndroidSh()
            }
        }
    }

    /**
     * 自動起動でどうするか (0.8.314)。UI (タブを開いた直後) はこれを見て 3 通りに分かれる。
     */
    sealed interface StartupPlan {
        /** そのまま [startTerminal] してよい (同梱 / 導入済み / 確認 OFF)。 */
        data object Start : StartupPlan

        /**
         * **OS が 1 つも入っていない**。ダウンロードの催促ではなく、⚙設定 から選んで
         * もらう案内を出す ([com.zerotoship.z2term.ui.terminal.NoOsNotice])。
         */
        data object NeedOsInstall : StartupPlan

        /** 選んでいる OS がまだ無いので、先にダウンロード確認ダイアログを出す。 */
        data class ConfirmDownload(val spec: DistroSpec) : StartupPlan
    }

    /**
     * 自動起動 (startTerminal) をそのまま走らせてよいかを決める。
     *
     * ⚠ **永続値を await してから決める** (0.8.314)。以前は `settingsFlow.value` を見ていたが、
     * これは `stateIn(Eagerly)` の初期値 = 既定 Snapshot (`distroId=alpine`) なので、DataStore の
     * 初回 emit が届く前にここを通ると**選んでいる OS ではなく alpine の判定になる**。
     * 「Arch で使っているのに、新しいタブを開くとタイミングによって Alpine のダウンロードを
     * 催促される」の正体がこれ ([startTerminal] は既に同じ理由で await している)。
     *
     * pendingRestoreDistroId は消費せず peek するだけ (実際の消費は [startTerminal] が行う)。
     */
    suspend fun startupPlan(): StartupPlan {
        val persisted = settings.flow.first()
        val spec = pendingRestoreDistroId?.let { DistroSpec.byId(it) }
            ?: DistroSpec.byId(persisted.distroId)
            ?: DistroSpec.ALPINE
        // 入れる必要が無い (展開済み / アーカイブ取得済み) ならそのまま起動。
        if (launcher.isDistroReady(spec.id)) return StartupPlan.Start
        if (downloader.resolveLocalArchive(spec, detectAbiId()) != null) return StartupPlan.Start
        // ⚠ **OS が 1 つも無いときは、確認 ON/OFF に関わらず勝手に入れない。** どれから始めるかは
        // 利用者が選ぶこと (初回起動で既定の 1 本を押し付けない)。
        if (!launcher.hasAnyDistro()) return StartupPlan.NeedOsInstall
        if (!persisted.confirmBeforeDownload) return StartupPlan.Start
        return StartupPlan.ConfirmDownload(spec)
    }

    /**
     * **OS が 1 つでも入っているか** (0.8.339)。[StartupPlan.NeedOsInstall] と同じ判定を、
     * 起動の筋道と関係なく UI から聞けるようにしたもの。
     *
     * UI 側はこれを見て「まっさらな人」と「もう入れた人」を分ける:
     *  - まっさらな間は**はじめの案内を出さない** (押しても走る先が無く、案内だけ使い切ってしまう)。
     *  - まっさらな間だけ ⚙設定 の上部に案内を固定する
     *    ([com.zerotoship.z2term.ui.terminal.NoOsSettingsNotice]・0.8.342)。
     *
     * ディレクトリを見に行くので IO へ逃がす。
     */
    suspend fun hasAnyDistro(): Boolean = withContext(Dispatchers.IO) { launcher.hasAnyDistro() }

    /** SUPPORTED_ABIS の先頭。DistroDownloader/Installer と同じ判定。 */
    private fun detectAbiId(): String =
        android.os.Build.SUPPORTED_ABIS.firstOrNull() ?: "arm64-v8a"

    /**
     * 非同梱 distro の rootfs アーカイブをダウンロードする。
     * 進捗はバナーに % で出す。成功なら null、失敗なら例外を返す。
     */
    private suspend fun downloadDistroArchive(spec: DistroSpec): Throwable? {
        val abi = detectAbiId()
        val sizeHint = spec.approxDownload?.let { " ($it)" } ?: ""
        writeBanner(appContext.getString(R.string.banner_download_start, spec.displayName, sizeHint))
        var error: Throwable? = null
        var lastPct = -1
        // OS rootfs のダウンロードはタイムアウトしない (read timeout 0 = 無期限)。
        // 大物・低速回線でも最後まで待ち、途中打ち切りで最初からやり直す無駄をなくす。
        // 中断したいときは端末リセット (設定 → 端末リセット) でやり直せる。
        withContext(Dispatchers.IO) {
            // 固定 URL の distro (Alpine) は SHA-256 を検証する。index 解決の
            // distro は spec.sha256 が null なので従来どおり HTTPS のみ。
            downloader.download(spec, abi, expectedSha256 = spec.sha256(abi), readTimeoutMs = 0).collect { p ->
                when (p) {
                    is DistroDownloader.Progress.Downloading -> {
                        if (p.total > 0) {
                            val pct = (p.received * 100 / p.total).toInt()
                            if (pct >= lastPct + 10) {  // 10% 刻みでバナー更新
                                lastPct = pct
                                writeBanner(appContext.getString(R.string.banner_download_progress, pct, (p.received / 1024 / 1024).toInt()))
                            }
                        }
                    }
                    is DistroDownloader.Progress.Verifying -> writeBanner(appContext.getString(R.string.banner_download_verifying))
                    is DistroDownloader.Progress.Completed -> writeBanner(appContext.getString(R.string.banner_download_complete))
                    is DistroDownloader.Progress.Failed -> error = p.error
                    else -> Unit
                }
            }
        }
        return error
    }

    private fun fallbackToAndroidSh() {
        try {
            val (rows, cols) = currentSize()
            val pty = launcher.launchAndroidSh(rows, cols, sessionId = id)
            val ch = LocalPtyChannel(pty)
            channel = ch
            _actualEngine.value = AppSettings.ENGINE_ANDROID_SH
            _distroId.value = null
            activeRootfsRoot = null
            applyKittyExternalTransferSetting(settingsFlow.value.kittyExternalFileEnabled)
            _uiState.update { it.copy(state = TerminalState.RUNNING, mode = "android-sh") }
            if (!labelPinned) _label.value = "sh"
            startReadLoop(ch)
            scheduleInitCommand(settingsFlow.value.initCommand)
        } catch (e: Throwable) {
            Log.e(TAG, "Even Android sh failed", e)
            writeBanner(appContext.getString(R.string.banner_fatal, e.message ?: ""))
            _uiState.update { it.copy(state = TerminalState.ERROR) }
        }
    }

    /** SSH 接続を開始 */
    fun startSsh(profile: SshProfile) {
        if (_uiState.value.state != TerminalState.IDLE) return
        _uiState.update { it.copy(state = TerminalState.STARTING) }
        scope.launch {
            writeBanner(appContext.getString(R.string.banner_ssh_connecting, profile.user, profile.host, profile.port))
            try {
                val (rows, cols) = currentSize()
                val ch = withContext(Dispatchers.IO) {
                    SshChannel.connect(profile, rows, cols, appContext)
                }
                channel = ch
                sshHost = profile.host
                // ⚠ 繋ぎ始めた時点では画面がまだ大きさを測っておらず、初期値 (24x80) で繋いでいる。
                // 測り終えた知らせは繋ぐ途中に届くので、通知する先が無くて捨てられていた。
                // 繋がったここで画面が求めた大きさを伝え直す (1.0.158)。伝えないと相手は 80 桁の
                // ままで、zsh が行末を整える「% + 79 個の空白」が折り返して % が残っていた。
                if (screenRows > 0 && screenCols > 0 && attachSinks.isEmpty()) applySize(screenRows, screenCols)
                _uiState.update { it.copy(state = TerminalState.RUNNING, mode = "ssh") }
                if (!labelPinned) _label.value = "ssh:${profile.name.ifEmpty { profile.host }}"
                // ポート転送が定義されていれば結果をバナーに出す (UX)
                if (ch.forwardSummary.isNotEmpty()) {
                    ch.forwardSummary.forEach { line ->
                        writeBanner("🔀 forward $line")
                    }
                }
                startReadLoop(ch)
                val cmd = profile.initCommand.ifEmpty { settingsFlow.value.initCommand }
                scheduleInitCommand(cmd)
            } catch (e: Throwable) {
                Log.e(TAG, "SSH connect failed", e)
                writeBanner(appContext.getString(R.string.banner_ssh_failed, e.message ?: ""))
                _uiState.update { it.copy(state = TerminalState.ERROR) }
            }
        }
    }

    /**
     * 現在のセッション (ローカルシェル等) を閉じて SSH 接続へ切り替える。
     *
     * [startSsh] は IDLE でないと早期 return するため、稼働中タブからでも SSH できるよう
     * [restart] と同じ要領で一旦リセット (画面クリア + state=IDLE) してから接続する。
     * 既存のローカルシェルは終了する (別タブを残したい場合は新規タブで接続すること)。
     */
    fun connectSsh(profile: SshProfile) {
        closeChannel()
        scope.launch(emulatorDispatcher) {
            emulator.processBytes(byteArrayOf(0x1B, 'c'.code.toByte()))
        }
        _uiState.update { UiState() }
        _scrollOffset.value = 0
        if (profile.isSerial) startSerial(profile) else startSsh(profile)
    }

    /**
     * USB シリアルのタブを開く (1.0.201)。
     *
     * ⚠ SSH と違い**繋がっていなくても RUNNING にする**。機器が挿されていない・許可待ち・抜けた
     * の間もタブは生きていて、挿されたら繋がる ([SerialChannel])。状態は 1 行ずつ画面に出す。
     * 初期化コマンドは送らない — 繋がる時刻が決まらず、相手が何かも分からないため。
     */
    private fun startSerial(profile: SshProfile) {
        if (_uiState.value.state != TerminalState.IDLE) return
        if (profile.serial.isTcp) return startTcpSerial(profile)
        val store = SshProfileStore(appContext)
        val ch = SerialChannel(
            context = appContext,
            initial = profile.serial,
            onEvent = { event -> writeBanner(serialBanner(event)) },
            onLearned = { learned ->
                // 覚えた機器を接続先へ書き戻す。⚠ 読み直してから書く — タブを開いた後に
                // 接続先が編集されていたら、その変更を古い写しで消さない。
                scope.launch(Dispatchers.IO) {
                    runCatching {
                        val current = store.profiles.first().firstOrNull { it.id == profile.id }
                            ?: return@runCatching
                        store.upsert(current.copy(serial = learned))
                    }
                }
            },
        )
        channel = ch
        _uiState.update { it.copy(state = TerminalState.RUNNING, mode = "serial") }
        if (!labelPinned) _label.value = "serial:${profile.name.ifEmpty { profile.serial.describe() }}"
        startReadLoop(ch)
        ch.start()
    }

    /**
     * ネットワーク越しのシリアル (1.0.209)。USB と同じく、切れてもタブは残り、つなぎ直す ([TcpSerialChannel])。
     */
    private fun startTcpSerial(profile: SshProfile) {
        val cfg = profile.serial
        val ch = TcpSerialChannel(cfg.tcpHost, cfg.tcpPort) { event -> writeBanner(tcpSerialBanner(event)) }
        channel = ch
        _uiState.update { it.copy(state = TerminalState.RUNNING, mode = "serial") }
        if (!labelPinned) _label.value = "serial:${profile.name.ifEmpty { cfg.tcpHost }}"
        startReadLoop(ch)
        ch.start()
    }

    private fun tcpSerialBanner(event: TcpSerialChannel.Event): String = when (event) {
        is TcpSerialChannel.Event.Connecting -> appContext.getString(R.string.banner_serial_tcp_connecting, event.target)
        is TcpSerialChannel.Event.Connected -> appContext.getString(R.string.banner_serial_tcp_connected, event.target)
        TcpSerialChannel.Event.Lost -> appContext.getString(R.string.banner_serial_tcp_lost)
        is TcpSerialChannel.Event.Failed -> appContext.getString(R.string.banner_serial_tcp_failed, event.message)
    }

    private fun serialBanner(event: SerialChannel.Event): String = when (event) {
        is SerialChannel.Event.Waiting -> if (event.device.isEmpty()) appContext.getString(R.string.banner_serial_waiting)
        else appContext.getString(R.string.banner_serial_waiting_for, event.device, appContext.getString(R.string.serial_device_forget))
        is SerialChannel.Event.Ambiguous -> appContext.getString(R.string.banner_serial_ambiguous, event.count)
        SerialChannel.Event.PermissionAsked -> appContext.getString(R.string.banner_serial_permission)
        SerialChannel.Event.PermissionDenied -> appContext.getString(R.string.banner_serial_denied)
        is SerialChannel.Event.Connected ->
            appContext.getString(R.string.banner_serial_connected, event.device, event.settings)
        is SerialChannel.Event.FlowUnsupported -> appContext.getString(
            R.string.banner_serial_flow_unsupported,
            when (event.flow) {
                SerialFlow.NONE -> "-"
                SerialFlow.RTS_CTS -> "RTS/CTS"
                SerialFlow.DTR_DSR -> "DTR/DSR"
                SerialFlow.XON_XOFF -> "XON/XOFF"
            },
        )
        SerialChannel.Event.Lost -> appContext.getString(R.string.banner_serial_lost)
        is SerialChannel.Event.OpenFailed -> appContext.getString(R.string.banner_serial_failed, event.message)
    }

    private fun startReadLoop(ch: ProcessChannel) {
        readJob?.cancel()
        // 新しいチャネルの分は「まだ自分では畳んでいない」から始める ([closeChannel])。
        selfClosed = false
        // ⚪ の自動開始 (0.8.243)。**チャネルが繋がった直後 = タブに何か出る直前**のここ 1 か所で
        // 判定する。ローカル / android-sh フォールバック / SSH のどの経路も必ず通るので、
        // 起動経路を足したときに付け忘れが起きない。
        //
        // 設定は settingsFlow ではなく DataStore から読み直す — アプリの起動直後は初回 emit が
        // 間に合わず、settingsFlow がまだ既定値 (自動開始 OFF) のことがあり、**いちばん録りたい
        // 1 本目のタブだけ録れない**という形で外れる。読み直した snapshot は startLogging へ
        // そのまま渡す (保存先・ファイル名も同じ理由で既定に落ちるため)。
        if (logger == null) {
            scope.launch {
                val snap = settings.flow.first()
                if (snap.sessionLogAutoStart) startLogging(snap)
            }
        }
        // PTY blocking read は IO で行い、emulator 処理は専用シリアルスレッドに hand off。
        // これで clearOutput / restart など他経路の emulator 操作も同じスレッド上で
        // 直列化する。UI描画との排他はprocessBytesと描画側が共有するbufferロックで行う。
        readJob = scope.launch(Dispatchers.IO) {
            val buffer = ByteArray(8192)
            // 読み取りが z2term 側の例外で止まったか (シェルの終了ではない・1.2.43)。
            var stoppedByError = false
            try {
                while (ch.isAlive) {
                    val read = ch.reader.read(buffer)
                    if (read < 0) break
                    if (read > 0) {
                        val chunk = buffer.copyOf(read)
                        // ユーザーが手動スクロール中 (scrollOffset > 0) は、新規行が
                        // 追加されても視点を固定する。emulator が scrollback に
                        // 押し出した行数だけ scrollOffset を増やして相殺。
                        // scrollOffset = 0 (張り付き mode) ではそのまま最新が下端。
                        var clearedHere = false
                        var outputError: Exception? = null
                        val deltaScrollback = withContext(emulatorDispatcher) {
                            val before = emulator.buffer.scrollbackSize
                            val clearsBefore = emulator.buffer.scrollbackClears
                            // 画面への反映で例外が出ても読み取りは続ける (1.2.43)。続けないと、シェルが
                            // 動いているのにタブが「プロセス終了」になり、出力も見られなくなる。
                            try {
                                emulator.processBytes(chunk, chunk.size)
                                // 大きさを変えた直後に残した履歴と、出し直した分のかぶりを削る (1.2.8)。
                                emulator.mergeKeptReprint()
                            } catch (e: Exception) {
                                outputError = e
                            }
                            // 端末ログ (⚪) の分岐点。**タブに出るものは必ずここを通る**唯一の場所。
                            // エミュレータに食わせた「後」に渡すのは、alt screen に入ったかどうかが
                            // この塊を処理した後でないと正しく判定できないため。
                            // 書き込み自体は SessionLogger 側の専用スレッドへ積むだけで、
                            // 待ち行列が上限に達したときだけ、書き込みが追いつくまでPTY読込を待たせる。
                            // 読みやすい形 (1.2.58) はバイト列ではなく、画面から確定した行を書く ([ScreenLineRecorder])。
                            // この塊で確定した分を取り出して積む。生ログは今までどおりバイト列をそのまま。
                            logger?.let { lg ->
                                if (lg.raw) {
                                    if (!logPaused && (emulator.buffer.primaryActive || settingsFlow.value.sessionLogAltScreen)) {
                                        lg.append(chunk)
                                    }
                                } else {
                                    // 動き続けている行を数えてから (1.2.73)、確定した行を取り出す。
                                    lineRecorder?.let { r -> synchronized(emulator.buffer) { r.observe(emulator.buffer); r.drain() } }
                                        ?.let { lg.appendText(it) }
                                }
                            }
                            // 再生用の記録 (1.2.72) は別画面も含めて全部 (ドライランで同じ画面を作り直すため)。
                            if (!logPaused) castWriter?.output(chunk)
                            // 繋ぎっぱなしの相手へも同じ塊を流す (z2-session attach)。
                            // ⚠ ログと違い **alt screen でも必ず流す** — 相手は画面を再現している
                            // ので、間引くと vi 等に入った瞬間に表示が固まる。
                            // ⚠ 1 人が詰まっても他へ流し続ける (相手の都合で PTY を止めない)。
                            if (attachSinks.isNotEmpty()) {
                                attachSinks.forEach { sink -> runCatching { sink(chunk) } }
                            }
                            noteOutput(read)
                            clearedHere = emulator.buffer.scrollbackClears != clearsBefore
                            emulator.buffer.scrollbackSize - before
                        }
                        outputError?.let { TerminalErrorLog.record(appContext, it) }
                        // 履歴を消して出し直す TUI (alt screen を使わず、描き直すたびに ESC[3J で履歴ごと消して
                        // 会話を最初から出し直す形) では、出し直した行の全部が「増えた」に数えられ、さかのぼっている
                        // 位置が毎回いちばん上へ飛ばされていた。スクロールバーのつまみだけが動いて中身が動かない
                        // (1.2.0・利用者の報告)。履歴が消えた塊と、その後 1 秒の出力では位置を足さない
                        // (同じ中身を出し直すので、下からの距離を保てば同じ所が見える)。
                        if (clearedHere) lastScrollbackClearAt = SystemClock.elapsedRealtime()
                        val reprinting = SystemClock.elapsedRealtime() - lastScrollbackClearAt < 1000L
                        if (deltaScrollback > 0 && !reprinting) {
                            val current = _scrollOffset.value
                            if (current > 0) {
                                _scrollOffset.value =
                                    (current + deltaScrollback)
                                        .coerceAtMost(emulator.buffer.scrollbackSize)
                            }
                        }
                        requestRedrawAfterOutput(reprinting)
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Read loop ended: ${e.message}")
                // IOException はシェルの終了・切断でふつうに出る (PTY は EIO)。取り消しも異常ではない。
                if (e !is IOException && e !is CancellationException) {
                    stoppedByError = true
                    TerminalErrorLog.record(appContext, e)
                }
            } finally {
                if (channel !== ch) return@launch
                val code = ch.exitCode ?: -1
                _uiState.update { it.copy(state = TerminalState.EXITED) }
                // An old read job can finish after a restart; do not close the new tab's audio.
                if (channel === ch) audioOutputs.closeAll()
                // タブの木が**外から**殺されたときは、理由をその場で残す (0.8.378)。
                // ⚠ アプリのプロセスが死ぬ場合と違って OS の ApplicationExitInfo には残らない
                //   ので、ここで書かないと後から辿る手段が無い ([ExitReasons] の KDoc 参照)。
                val killed = !selfClosed && ExitReasons.isKilledBySignal(code)
                val availMb =
                    if (killed) ExitReasons.recordTabKill(appContext, label.value, code) else -1L
                writeBanner(
                    if (killed && availMb >= 0) appContext.getString(
                        R.string.banner_process_killed,
                        ExitReasons.signalLabel(code - 128), code, availMb
                    ) else if (stoppedByError && ch.isAlive) appContext.getString(R.string.banner_read_stopped)
                    else appContext.getString(R.string.banner_process_exited, code)
                )
            }
        }
    }

    /** 最後に履歴が消えた時刻 (elapsedRealtime)。読み込みの処理だけが使う (上の reprinting)。 */
    @Volatile private var lastScrollbackClearAt = -10_000L

    /** 据え置いている間の「最後にまとめて描く」予約 ([requestRedrawAfterOutput])。 */
    @Volatile private var heldRedrawJob: Job? = null

    /**
     * 出力を受けた後の描画の合図 (1.2.8)。画面をまとめて描き直している途中は合図を止め、
     * 出来上がった画面を一度に見せる。
     *
     * 利用者の報告: 行数が変わると履歴ごと出し直す TUI では、何万行の出し直しが 1 秒に 60 回の
     * 描画でそのまま見え、空になった画面を会話が流れていくリフレッシュが気になっていた。
     * - 同期出力 (DECSET 2026) が ON の間: 止める。OFF が来たら次の塊で描く。OFF が来なくても
     *   [SYNC_HOLD_MAX_MS] で描く。
     * - 同期出力を使わないアプリで、履歴を消した直後 ([reprinting]・最大 1 秒): 出力が
     *   [REPRINT_IDLE_MS] 途切れたら描く。
     * ⚠ 止めるのは redrawTick だけ。選択・さかのぼり・入力中の文字など他の理由で描かれたときは
     *   途中の画面が見えうる (据え置きの間は短いので画面の写しは取らない)。
     */
    private fun requestRedrawAfterOutput(reprinting: Boolean) {
        val nowNanos = System.nanoTime()
        val syncSince = emulator.synchronizedOutputSinceNanos
        val syncElapsedMs = (nowNanos - syncSince) / 1_000_000L
        if (emulator.synchronizedOutput && syncElapsedMs < SYNC_HOLD_MAX_MS) {
            scheduleHeldRedraw(SYNC_HOLD_MAX_MS - syncElapsedMs)
            return
        }
        // 直前まで同期出力を使っていたアプリは、OFF が来た時点で出来上がっている。
        val appUsesSync = syncSince != 0L && syncElapsedMs < 1000L
        if (reprinting && !appUsesSync) {
            scheduleHeldRedraw(REPRINT_IDLE_MS)
            return
        }
        heldRedrawJob?.cancel()
        heldRedrawJob = null
        bumpRedraw()
    }

    private fun scheduleHeldRedraw(delayMs: Long) {
        heldRedrawJob?.cancel()
        heldRedrawJob = scope.launch {
            delay(delayMs.coerceAtLeast(1L))
            bumpRedrawImmediate()
        }
    }

    /** 最後に入力を送った時刻 (elapsedRealtime)。ベルが入力への返事かを見分けるのに使う。 */
    @Volatile private var lastInputAt = 0L

    fun writeBytes(bytes: ByteArray) {
        if (_uiState.value.mode == "replay") {
            if (bytes.size == 1 && bytes[0].toInt() == 3) playbackJob?.cancel()
            return
        }
        lastInputAt = SystemClock.elapsedRealtime()
        // ユーザー入力時は必ず最下行へジャンプ。
        // スクロールバック中に typing 結果が見えなくなる事故を防ぐ。
        _scrollOffset.value = 0
        // 診断ログ: 実際に PTY へ送るバイト列を hex で残す。
        // `adb logcat -s TerminalSession` で確認可能。
        if (Log.isLoggable(TAG, Log.DEBUG) || true) {
            Log.d(TAG, "writeBytes (${bytes.size}B): ${bytes.joinToString(" ") { "%02X".format(it) }}")
        }
        writeToPty(bytes)
    }

    /** RUNNING になった後、シェルプロンプトが出る頃を見計らって init コマンドを送る */
    private fun scheduleInitCommand(command: String) {
        if (command.isBlank()) return
        val target = channel
        scope.launch {
            delay(INIT_DELAY_MS)
            if (channel !== target) return@launch
            writeBytes((command + "\n").toByteArray(Charsets.UTF_8))
        }
    }

    /**
     * 起動直後シーケンス。プロンプトが出る頃に、渡された順にコマンドを送る。
     *
     * ⚠ **1 本のコルーチンでまとめて送る** (0.8.316)。呼び分けて 2 回起こすと、どちらが先に
     * 書かれるか決まらない。鍵束の用意 → 利用者の初期化コマンド、のように**順番に意味がある**
     * ものが混ざるので、順序は呼び出し側の並びで固定する。
     */
    private fun scheduleStartupCommands(vararg commands: String?) {
        val queued = commands.filterNot { it.isNullOrBlank() }.filterNotNull()
        if (queued.isEmpty()) return
        val target = channel
        scope.launch {
            delay(INIT_DELAY_MS)
            if (channel !== target) return@launch
            for (c in queued) writeBytes((c + "\n").toByteArray(Charsets.UTF_8))
        }
    }

    /**
     * この distro が pacman を使うのに鍵束が未初期化なら、直す 1 行を返す (0.8.316)。
     *
     * Arch (Arch Linux ARM) の rootfs は `/etc/pacman.d/gnupg` を持たずに来るのに
     * `SigLevel = Required` なので、**放っておくと `pacman -S` が何をしても失敗する**
     * (GUI の導入も `sshd` = dropbear も同じ所で落ちる)。systemd が動かない環境では
     * 誰も初期化しないので、端末が立ち上がったところで 1 回だけ流して直す。
     *
     * 画面の上で走らせるのは**黙って待たせないため**。数十秒かかることがあり、
     * バナーだけでは「固まった」と区別が付かない。止めたければ Ctrl-C で止められる
     * (中身は冪等なので、次に開いたときにやり直す)。
     */
    private fun pacmanKeyringCommandOrNull(distroId: String): String? =
        if (launcher.needsPacmanKeyring(distroId)) "z2-pacman-keyring" else null

    /**
     * 画面 (スマホ) 側から要求される広さ。
     *
     * ⚠ **外から繋がっている間は PTY へ渡さない** — 繋いだ側 (PC) の広さに合わせると決めてある
     * ([setAttachSize])。ここで上書きすると、タブを表示した瞬間にスマホの幅へ戻ってしまい、
     * 繋いでいる側の画面が突然狭くなる。値は覚えておいて、最後の 1 人が抜けたときに流し直す。
     */
    fun onResize(rows: Int, cols: Int) {
        screenRows = rows
        screenCols = cols
        if (attachSinks.isNotEmpty()) return
        applySize(rows, cols)
    }

    private fun applySize(rows: Int, cols: Int) {
        // emulator buffer の resize は他の processBytes と排他するため emulator スレッドへ。
        // resize 完了直後に bumpRedrawImmediate で coalesce を飛ばして即 tick を進め、
        // 「リサイズしたのに数フレーム古いバッファが残って見える」状態を消す。
        scope.launch(emulatorDispatcher) {
            emulator.resize(rows, cols)
            // 再生用の記録 (1.2.72): 大きさが変わると全画面の TUI は全部描き直すので、記録しないと再現が崩れる。
            castWriter?.resize(cols, rows)
            bumpRedrawImmediate()
        }
        // 大きさの通知も SSH では 1 つのパケットなので、書き込みと同じ列に並べる (1.0.158)。
        val ch = channel ?: return
        scope.launch(writeDispatcher) { ch.resize(rows, cols) }
    }

    fun setScrollOffset(offset: Int) { _scrollOffset.value = offset.coerceAtLeast(0) }

    fun scrollBy(delta: Int) {
        val newOffset = (_scrollOffset.value + delta).coerceIn(0, emulator.buffer.scrollbackSize)
        _scrollOffset.value = newOffset
    }

    fun jumpToBottom() { _scrollOffset.value = 0 }

    /**
     * 指定した絶対行 (0 = scrollback 最古) が画面中央付近に来るようスクロールする。
     * スクロールバック検索のヒットへジャンプするのに使う。
     *
     * 描画 (TerminalRenderer) は scrollOffset>0 のとき topAbsRow = scrollbackSize - scrollOffset
     * なので、絶対行を中央 (topAbsRow = absRow - rows/2) に置くには
     *   scrollOffset = scrollbackSize - (absRow - rows/2)
     * とする。0..scrollbackSize にクランプ (0=最新/下端、最大=最古)。
     */
    fun scrollToAbsRow(absRow: Int) {
        val rows = emulator.buffer.rows
        val target = (emulator.buffer.scrollbackSize - (absRow - rows / 2))
            .coerceIn(0, emulator.buffer.scrollbackSize)
        _scrollOffset.value = target
        bumpRedrawImmediate()
    }

    fun clearOutput() {
        scope.launch(emulatorDispatcher) {
            emulator.processBytes(byteArrayOf(
                0x1B, '['.code.toByte(), '2'.code.toByte(), 'J'.code.toByte(),
                0x1B, '['.code.toByte(), '3'.code.toByte(), 'J'.code.toByte(),
                0x1B, '['.code.toByte(), 'H'.code.toByte()
            ))
            bumpRedraw()
        }
    }

    /**
     * 設定で OS を選んだときの入口 (0.9.23・利用者の指摘「作業中のタブが消えて困る」)。
     *
     * ⚠ **使っているタブは上書きしない。** 選んだ OS は新しいタブで開き、元のタブは
     * そのまま残す。0.9.22 までは選んだ瞬間に今のタブを閉じて作り直していたので、
     * 動かしていた処理も画面の履歴も消えていた。
     *
     * このタブをそのまま使うのは、失うものが無いときだけ ([reusableForDistro])。
     */
    fun openDistro(id: String, clean: Boolean = false) {
        val target = if (reusableForDistro(id, clean)) this else SessionManager.openNew(appContext)
        if (clean) target.cleanInstallDistro(id) else target.switchDistro(id)
    }

    /**
     * 選んだ OS をこのタブで開いてよいか。
     *  - 何も動いていない (起動前 / 終了済み / 失敗)。失敗後の選び直しもここ。
     *  - OS が 1 つも入っていないときの Android シェル (初回の案内用。残すと空のタブが増えるだけ)。
     *  - クリーンインストールの対象 OS をこのタブが使っている (rootfs ごと消えるので残せない)。
     */
    private fun reusableForDistro(id: String, clean: Boolean): Boolean {
        val ui = _uiState.value
        return when (ui.state) {
            TerminalState.IDLE, TerminalState.EXITED, TerminalState.ERROR -> true
            else ->
                (ui.mode == "android-sh" && !launcher.hasAnyDistro()) ||
                    (clean && _distroId.value == id)
        }
    }

    /**
     * このタブのディストロを切り替えて再起動する (どのタブで開くかは [openDistro] が決める)。
     *
     * 設定への永続化は非同期なので、startTerminal には spec を直接 override 渡しして
     * settingsFlow の反映待ちレースを避ける。非同梱 distro なら startTerminal 内で
     * ダウンロード → 展開が走る。
     */
    fun switchDistro(id: String) {
        if (distroRemovalPaused) return
        setDistro(id)
        val spec = DistroSpec.byId(id) ?: DistroSpec.ALPINE
        // 同じdisplayのXvncは別OSへ引き継げない。古いGUIを先に閉じ、OS混線とport競合を防ぐ。
        SessionManager.closeGuiForDisplay(display)
        closeChannel()
        scope.launch(emulatorDispatcher) {
            emulator.processBytes(byteArrayOf(0x1B, 'c'.code.toByte()))
        }
        _uiState.update { UiState() }
        _scrollOffset.value = 0
        startTerminal(spec)
    }

    fun restart() {
        if (distroRemovalPaused) return
        closeChannel()
        scope.launch(emulatorDispatcher) {
            emulator.processBytes(byteArrayOf(0x1B, 'c'.code.toByte()))
        }
        _uiState.update { UiState() }
        _scrollOffset.value = 0
        startTerminal()
    }

    /**
     * 指定ディストロを「クリーンインストール」して切り替え・再起動する。
     *
     * rootfs (filesDir/distros/<id>) を完全削除し、**ダウンロード済みアーカイブの
     * キャッシュも削除** してから最初から取得・展開し直す。ダウンロード/解凍が途中で
     * 失敗して壊れた状態 (壊れた .tgz が残って毎回失敗する等) を、アプリを削除せずに
     * 復旧するための手段。同梱 (Alpine) は assets から再展開されるのでネット不要、
     * 非同梱 (Ubuntu/Arch/Kali) は必ず再ダウンロードからやり直す。
     *
     * 設定の「ディストロ切替 + クリーンインストール」チェックから呼ばれる。永続化は
     * 非同期なので startTerminal には spec を直接 override 渡しして反映待ちレースを避ける。
     */
    fun cleanInstallDistro(id: String) {
        if (distroRemovalPaused) return
        setDistro(id)
        val spec = DistroSpec.byId(id) ?: DistroSpec.ALPINE
        SessionManager.closeGuiForDisplay(display)
        closeChannel()
        scope.launch {
            try {
                DistroOperations.use(id).use {
                    val rootfs = java.io.File(appContext.filesDir, "distros/$id")
                    if (rootfs.exists()) rootfs.deleteRecursively()
                    downloader.deleteCachedArchive(id, detectAbiId())
                    withContext(emulatorDispatcher) {
                        emulator.processBytes(byteArrayOf(0x1B, 'c'.code.toByte()))
                    }
                    _uiState.update { UiState() }
                    _scrollOffset.value = 0
                    startTerminal(spec)
                }
            } catch (_: DistroOperations.Busy) {
                emitToast(appContext.getString(R.string.settings_delete_os_busy))
                _uiState.update { it.copy(state = TerminalState.IDLE) }
                fallbackToAndroidSh()
            }
        }
    }

    /** Detach this tab from a removed OS without touching SSH or a different distro. */
    internal suspend fun pauseForDistroDeletion(distro: String): Boolean {
        if (pendingRestoreDistroId == distro) pendingRestoreDistroId = null
        if (_distroId.value != distro || channel is SshChannel) return false
        distroRemovalPaused = true
        val reader = readJob
        withContext(Dispatchers.IO) { closeChannel() }
        reader?.cancelAndJoin()
        _distroId.value = null
        activeRootfsRoot = null
        applyKittyExternalTransferSetting(false)
        _uiState.update { it.copy(state = TerminalState.STARTING) }
        return true
    }

    internal fun resumeAfterDistroDeletion(next: DistroSpec?) {
        distroRemovalPaused = false
        _uiState.update { it.copy(state = TerminalState.IDLE) }
        if (next == null) fallbackToAndroidSh() else startTerminal(next)
    }

    fun emitToast(message: String) { _toastEvents.tryEmit(message) }

    /** セッションを終了 (PTY を閉じてジョブをキャンセル) */
    // ---------------------------------------------------------------- 端末ログ (⚪)

    /** ツールバー ⚪ の短押し。記録していなければ始め (一時停止中なら再開)、していれば止める。 */
    fun toggleLogging() {
        if (_logState.value.recording) stopLogging() else startLogging()
    }

    /**
     * グループの枠の見出しのログボタン (1.0.154)。記録中 (赤) なら一時停止 (白) にし、
     * 白なら記録する — 一時停止中なら**同じファイルの続きに**追記を再開し、まだ記録して
     * いなければ新しく始める。ファイルを閉じるのはツールバーの ⚪ とタブを閉じたとき。
     */
    fun togglePauseLogging() {
        if (_logState.value.recording) pauseLogging() else startLogging()
    }

    /** 追記だけを止める。ファイルは開いたまま (再開で続きに書く)。 */
    fun pauseLogging() {
        if (logger == null || !_logState.value.recording) return
        logPaused = true
        lineRecorder?.let { r -> synchronized(emulator.buffer) { r.pause() } }
        _logState.update { it.copy(recording = false, paused = true) }
    }

    /**
     * 端末ログの記録を始める。既に記録中なら何もしない。
     *
     * 保存先は**ホーム配下** (`filesDir/shared_home/<設定のフォルダ>`)。端末からもファイラーからも
     * すぐ触れる場所に置く、というのがこの機能の要 (取り出せないログには意味が無い)。
     * ファイル名は設定のテンプレート (`{date}` / `{tab}`) から作り、追記 OFF のときに同名が
     * 既にあれば `-2` `-3` を足して**上書きしない**。
     *
     * @param snapshot 使う設定。省略時は [settingsFlow] の現在値 (= ユーザーが ⚪ を押した場合)。
     *   **自動開始の経路は必ず読み直した値を渡すこと** — 起動直後は [settingsFlow] がまだ既定値で、
     *   保存先やファイル名を変えている人だけ「1 本目のタブが既定の場所に落ちる」ことになる。
     */
    fun startLogging(snapshot: AppSettings.Snapshot? = null) {
        if (_logState.value.recording) return
        // 一時停止中なら新しいファイルを作らず、同じファイルの続きから書く。
        if (logger != null && _logState.value.paused) {
            logPaused = false
            // 止めていた間に出た行は書かない (今カーソルより上の行を飛ばして続きから)。
            lineRecorder?.let { r ->
                synchronized(emulator.buffer) { r.resume(if (emulator.buffer.primaryActive) emulator.cursorRow else 0) }
            }
            _logState.update { it.copy(recording = true, paused = false) }
            return
        }
        val s = snapshot ?: settingsFlow.value
        val home = File(appContext.filesDir, "shared_home")
        val relDir = s.sessionLogDir.trim().trim('/').ifBlank { AppSettings.DEFAULT_SESSION_LOG_DIR }
        val dir = File(home, relDir)
        val file = runCatching {
            dir.mkdirs()
            resolveLogFile(dir, s)
        }.getOrElse {
            Log.w(TAG, "log dir failed: ${it.message}")
            _toastEvents.tryEmit(appContext.getString(R.string.toast_log_start_failed))
            return
        }
        val lg = runCatching {
            SessionLogger(
                file,
                append = s.sessionLogAppend,
                raw = s.sessionLogRaw,
                mask = s.sessionLogMaskSecrets,
                timestamp = s.sessionLogTimestamp,
                // ファイルは最初の書き込みで作るので、開けなかったことはそのときに分かる。
                onOpenFailed = { _toastEvents.tryEmit(appContext.getString(R.string.toast_log_start_failed)) },
            )
        }
            .getOrElse {
                Log.w(TAG, "log open failed: ${it.message}")
                _toastEvents.tryEmit(appContext.getString(R.string.toast_log_start_failed))
                return
            }
        logger = lg
        logPaused = false
        // 再生用の記録 (1.2.72): 同じフォルダに、ログと同じ名前で拡張子 .cast。いつも新しいファイル (追記しない)。
        var castSize = 0 to 0
        val cast = if (s.sessionLogReplay) runCatching {
            val base = File(dir, file.name.substringBeforeLast('.', file.name) + ".cast")
            val castFile = if (base.exists()) SessionLogger.freeName(base) else base
            val (cols, rows) = synchronized(emulator.buffer) { emulator.buffer.columns to emulator.buffer.rows }
            castSize = cols to rows
            CastWriter(castFile, cols, rows, mask = s.sessionLogMaskSecrets,
                fontSp = tabFontSize.value ?: s.fontSizeSp,
                onOpenFailed = { _toastEvents.tryEmit(appContext.getString(R.string.toast_log_start_failed)) })
        }.getOrNull() else null
        castWriter = cast
        // 始めた時点の画面を最初に書き、印を置く (1.2.85)。全画面のソフトは変わった所しか送らないので、
        // これが無いと再生の最初が空の画面に差分だけになる。エミュレータのスレッドで書くので、出力の塊
        // ([castWriter] への output) と順番が入れ替わらない。ここより前に積まれた塊があっても、
        // この画面が消して描き直すので再生には響かない。
        if (cast != null) scope.launch(emulatorDispatcher) {
            val (screen, size) = synchronized(emulator.buffer) {
                ScreenAnsi.startState(emulator) to (emulator.buffer.columns to emulator.buffer.rows)
            }
            if (size != castSize) cast.resize(size.first, size.second)
            cast.output(screen.toByteArray(Charsets.UTF_8))
            cast.mark(Cast.START_MARK)
        }
        _logState.value = LogState(
            recording = true,
            path = "~/$relDir/${file.name}",
            realPath = file.absolutePath,
            bytes = lg.bytesWritten,
            replayPath = cast?.let { "~/$relDir/${it.file.name}" }.orEmpty(),
        )
        // 読みやすい形 (1.2.58): 画面から確定した行を集め始める。始めた時点でカーソルより上にある行は
        // 記録の前の分なので飛ばす。「押した時点より前」も残す設定なら、その分 (履歴 + カーソルより上の行) を
        // 先頭に書く (今の画面を丸ごと書くと、カーソル行より下が後でもう一度書かれるため)。
        if (!s.sessionLogRaw) {
            val seed = synchronized(emulator.buffer) {
                val skip = if (emulator.buffer.primaryActive) emulator.cursorRow else 0
                val rec = ScreenLineRecorder(skip, keepAlternate = s.sessionLogAltScreen)
                emulator.buffer.lineListener = rec
                lineRecorder = rec
                if (s.sessionLogIncludeScrollback) ScreenLineRecorder.seedText(emulator.buffer, skip) else ""
            }
            if (seed.isNotEmpty()) lg.appendText(seed)
        } else if (s.sessionLogIncludeScrollback) {
            // 生ログ: 今の画面 + スクロールバックを先頭に書く。
            // バッファ読み出しはエミュレータのスレッドで行う (描画側と同じ直列化に乗せる)。
            scope.launch(emulatorDispatcher) {
                val text = runCatching { emulator.buffer.getAllText(includeScrollback = true) }.getOrNull()
                if (!text.isNullOrEmpty()) lg.appendText(text.trimEnd('\n') + "\n")
            }
        }
        // サイズ表示を定期的に追いかける (ローテーションしないので現在値を必ず見せる)。
        // 一時停止中も続ける (再開したときに止まったままにしない)。ファイル名は最初の書き込みで
        // ずれることがある (同名ができていたら -2 …) ので、名前もここで追いかける。
        scope.launch {
            while (logger === lg) {
                delay(LOG_SIZE_POLL_MS)
                if (logger !== lg) break
                _logState.update { it.copy(bytes = lg.bytesWritten, path = "~/$relDir/${lg.file.name}", realPath = lg.file.absolutePath) }
            }
        }
    }

    /** 端末ログの記録を止め、書き残しを吐き出してファイルを閉じる。 */
    fun stopLogging() {
        val lg = logger ?: run { _logState.update { it.copy(recording = false, paused = false) }; return }
        logger = null
        logPaused = false
        castWriter?.let { castWriter = null; it.close() }
        // 画面に残っている行を書いて締める (読みやすい形・1.2.58)。
        lineRecorder?.let { r ->
            lineRecorder = null
            val tail = synchronized(emulator.buffer) {
                emulator.buffer.lineListener = null
                r.finish(emulator.buffer)
            }
            if (tail.isNotEmpty()) lg.appendText(tail)
        }
        lg.close()
        _logState.update { it.copy(recording = false, paused = false, bytes = lg.bytesWritten,
            path = it.path.substringBeforeLast('/') + "/" + lg.file.name, realPath = lg.file.absolutePath) }
    }

    /**
     * 設定のテンプレートからログファイルを決める。
     * 追記 ON ならそのままの名前、OFF で同名が既にあれば `-2` `-3` … を足す。
     */
    private fun resolveLogFile(dir: File, s: AppSettings.Snapshot): File {
        val stamp = runCatching {
            SimpleDateFormat(s.sessionLogTimeFormat.ifBlank { AppSettings.DEFAULT_SESSION_LOG_TIME }, Locale.US)
                .format(Date())
        }.getOrElse {
            // 書式が壊れていても記録は始められること (設定ミスで機能ごと死なせない)。
            SimpleDateFormat(AppSettings.DEFAULT_SESSION_LOG_TIME, Locale.US).format(Date())
        }
        // タブ名をファイル名に使える形へ。日本語などの Unicode 文字は残し、パス区切りや予約記号・
        // 制御文字・空白だけを _ にする。連続する _ は 1 つに畳み、前後の _/./- は削る。全部落ちたら "term"。
        val tab = _label.value
            .replace(LOG_NAME_UNSAFE, "_")
            .replace(LOG_NAME_UNDERSCORE_RUN, "_")
            .take(32)
            .trim('_', '.', '-')
            .ifBlank { "term" }
        val base = s.sessionLogNameTemplate.ifBlank { AppSettings.DEFAULT_SESSION_LOG_NAME }
            .replace("{date}", stamp)
            .replace("{tab}", tab)
            .replace(LOG_NAME_UNSAFE_PATH, "_")
            .ifBlank { "z2term.txt" }
        val first = File(dir, base)
        if (s.sessionLogAppend || !first.exists()) return first
        val dot = base.lastIndexOf('.')
        val stem = if (dot > 0) base.substring(0, dot) else base
        val ext = if (dot > 0) base.substring(dot) else ""
        for (n in 2..LOG_NAME_MAX_TRIES) {
            val f = File(dir, "$stem-$n$ext")
            if (!f.exists()) return f
        }
        return File(dir, "$stem-${System.currentTimeMillis()}$ext")
    }

    override fun shutdown() {
        TabAttention.forget(appContext, id)
        // タブを閉じるときは書き残しを必ず吐き出す (バッファは数百 ms 分だけ残っている)。
        stopLogging()
        closeChannel()
        scope.cancel()
        // 専用スレッドも片付ける (FG service 終了時のリーク防止)
        runCatching { emulatorDispatcher.close() }
        runCatching { emulatorExecutor.shutdownNow() }
        // 書き込みの専用スレッドも片付ける (エミュレータのスレッドと同じ扱い)。
        runCatching { writeDispatcher.close() }
        runCatching { writeExecutor.shutdown() }
    }

    /** 合図を受けた (エミュレータのスレッドから)。 */
    private fun signal(title: String?, body: String?) {
        if (!settingsFlow.value.attentionSignal) return
        TabAttention.alert(appContext, this, TabAttention.Reason.SIGNAL, title, body)
    }

    /**
     * 出力が来た (エミュレータのスレッドから)。見ていないタブなら [AttentionState] に数え、止まったかを
     * 確かめる予定を 1 つだけ入れる。⚠ 塊ごとに予定を作り直さない (大量の出力で毎回作ると重い)。
     * 予定の時刻に出力が続いていたら、最後の出力から数え直して待ち直す。
     */
    private fun noteOutput(bytes: Int) {
        val snap = settingsFlow.value
        if (!snap.attentionSilence || TabAttention.visible(id)) { attention.seen(); return }
        attention.output(SystemClock.elapsedRealtime(), bytes)
        if (silenceJob?.isActive == true) return
        val silenceMs = snap.attentionSilenceSec * 1000L
        silenceJob = scope.launch {
            while (true) {
                val due = attention.dueAt(silenceMs) ?: return@launch
                val wait = due - SystemClock.elapsedRealtime()
                if (wait > 0) { delay(wait); continue }
                if (attention.silent(SystemClock.elapsedRealtime(), silenceMs) && !TabAttention.visible(id) &&
                    settingsFlow.value.attentionSilence) {
                    TabAttention.alert(appContext, this@TerminalSession, TabAttention.Reason.SILENT,
                        silenceSec = snap.attentionSilenceSec)
                }
                return@launch
            }
        }
    }

    private fun writeToPty(bytes: ByteArray) {
        val pty = channel ?: return
        // 打った順に 1 つずつ書く ([writeDispatcher])。同じ出口へ同時に書かない。
        scope.launch(writeDispatcher) {
            try {
                pty.writer.write(bytes)
                pty.writer.flush()
            } catch (e: Exception) {
                Log.w(TAG, "Write failed: ${e.message}")
            }
        }
    }

    private fun writeBanner(text: String) {
        // 先頭マーカーで ANSI 色を付け、起動メッセージを見やすくする。
        // ([..m は SGR、末尾で必ずリセット。CR+LF で改行崩れを防ぐ)
        val color = when {
            text.startsWith("✓") -> "[32m"           // 成功: 緑
            text.startsWith("✗") || text.startsWith("致命") || text.startsWith("fatal") -> "[31m"  // 失敗: 赤
            text.startsWith("⚠") -> "[33m"            // 警告: 黄
            text.startsWith("📦") || text.startsWith("⬇") || text.startsWith("🚀") -> "[36m"  // 進行: シアン
            else -> ""
        }
        val line = if (color.isEmpty()) "$text\r\n" else "$color$text[0m\r\n"
        val bytes = line.toByteArray(Charsets.UTF_8)
        scope.launch(emulatorDispatcher) {
            emulator.processBytes(bytes, bytes.size)
            // 繋いでいる側 (z2-session attach) にも同じ行を流す。⚠ 流さないと、シリアルの
            // 「抜かれた」「許可待ち」のように**繋いだ後に出る知らせ**が PC 側では見えない。
            if (attachSinks.isNotEmpty()) attachSinks.forEach { sink -> runCatching { sink(bytes) } }
            bumpRedraw()
        }
    }

    // redraw 通知のコアレッシング:
    // - bumpRedraw が連打されても、Main へ届くのは ~16ms 間隔に間引かれる。
    // - これにより echo 1 文字 × N 回でも recomposition が 60fps 程度に抑えられる。
    private val redrawScheduled = AtomicBoolean(false)
    private fun bumpRedraw() {
        if (redrawScheduled.compareAndSet(false, true)) {
            scope.launch {
                delay(REDRAW_INTERVAL_MS)
                redrawScheduled.set(false)
                _redrawTick.update { it + 1 }
            }
        }
    }

    /**
     * 即時 redraw tick。bumpRedraw の 16ms coalesce をスキップする。
     * リサイズ完了直後など「次フレームに古いバッファを見せたくない」局面で使う。
     * 既にスケジュール済みの coalesce が後追いで 1 tick 余計に発火する可能性は
     * あるが、recomposition 1 回ぶんで無害なため何もしない。
     */
    private fun bumpRedrawImmediate() {
        _redrawTick.update { it + 1 }
    }

    private fun currentSize(): Pair<Int, Int> = emulator.buffer.rows to emulator.buffer.columns

    companion object {
        private const val TYPED_RECENTLY_MS = 1500L
        private const val TAG = "TerminalSession"
        /** init コマンド送出までの待機 (シェルプロンプト表示待ち) */
        private const val INIT_DELAY_MS = 400L
        /** redraw 通知の最短間隔 (~60fps) */
        private const val REDRAW_INTERVAL_MS = 16L
        /** 同期出力 (DECSET 2026) で描画を止めておく上限 (1.2.8)。OFF が来ないときの保険。 */
        private const val SYNC_HOLD_MAX_MS = 1000L
        /** 履歴を消した直後、出力がこれだけ途切れたら出し直しが終わったとみて描く (1.2.8)。 */
        private const val REPRINT_IDLE_MS = 100L
        /** 端末ログの「今のサイズ」表示を更新する間隔 (ローテーションしないので必ず見せる) */
        private const val LOG_SIZE_POLL_MS = 1000L
        /** ログのファイル名に使えない文字 (タブ名から作る部分に適用)。 */
        // ファイル名に使えない文字だけを _ にする (パス区切り・予約記号・制御文字・空白)。
        // 日本語などの Unicode 文字はそのまま残す。以前は「ASCII 英数字以外を全部 _」にしていたため、
        // 日本語タイトルのタブが下線だらけのファイル名 (例: 2026-07-24_0941-____.txt) になっていた。
        private val LOG_NAME_UNSAFE = Regex("""[/\\:*?"<>|\x00-\x1F\s]""")

        /** 連続する下線を 1 つに畳む (置換で _ が並んだときに詰める)。 */
        private val LOG_NAME_UNDERSCORE_RUN = Regex("_+")
        /** テンプレート展開後に残ってはいけない文字 (パス区切り等)。 */
        private val LOG_NAME_UNSAFE_PATH = Regex("""[/\\:*?"<>| ]""")
        /** 同名ファイルを避ける連番の上限 (これを超えたら時刻を付けて逃がす)。 */
        private const val LOG_NAME_MAX_TRIES = 99
    }
}
