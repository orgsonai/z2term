package com.zerotoship.z2term.core

import android.content.Context
import com.zerotoship.z2term.gui.GuiSession
import com.zerotoship.z2term.gui.RemoteTarget
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * プロセス全体で複数の [AppSession] (端末 / GUI) を保持するシングルトン。
 *
 * - `sessions` : 開いているセッションの順序付きリスト (端末タブと GUI タブが混在)
 * - `activeId` : 現在 UI が表示しているセッション ID
 *
 * UI ViewModel もフォアグラウンドサービスもこの object 経由でセッションに
 * アクセスする。サービスが強参照を保持する間、Activity 破棄でも全セッションは
 * 維持される。
 */
object SessionManager {

    private val lock = Any()
    private val mutableSessions = mutableListOf<AppSession>()

    /**
     * 使用中の VNC ディスプレイ番号 (`:N` → RFB ポート 5900+N)。
     *
     * - P1/P2: GUI タブごとに一意な番号を払い出し、別ポートで複数 GUI を独立起動。
     * - P3: 端末タブにも同じ pool から払い出す。`z2run <gui-app>` 経由で同じ :N の GUI タブを
     *   後付けで開けるよう「端末 ↔ GUI のペア」を成立させる。複数セッションが同じ番号を共有する
     *   可能性があるため、close 時は他に同番号を使うセッションが残っていなければ pool に返却する。
     */
    private val usedDisplays = sortedSetOf<Int>()

    /** 空きの最小ディスプレイ番号 (>=1) を払い出す。1 から順に空きを探す。 */
    private fun allocateDisplay(): Int = synchronized(lock) {
        var n = 1
        while (usedDisplays.contains(n)) n++
        usedDisplays.add(n)
        n
    }

    /**
     * 指定ディスプレイ番号を「予約済み」にする (払い出し済みなら何もしない)。
     * 後から `OPEN N` (z2run 経由) で来たときに、既存番号と矛盾なく追跡できるようにするための補助。
     */
    private fun reserveDisplay(n: Int) = synchronized(lock) { usedDisplays.add(n) }

    private val _sessions = MutableStateFlow<List<AppSession>>(emptyList())
    val sessions: StateFlow<List<AppSession>> = _sessions.asStateFlow()

    private val _activeId = MutableStateFlow<String?>(null)
    val activeId: StateFlow<String?> = _activeId.asStateFlow()

    // --- セッション復元 (タブ構成の永続化) ---
    @Volatile private var appContext: Context? = null
    private val persistScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    /** 各端末セッションの label/cwd/distro 変化を監視して再保存を促すジョブ (id -> Job)。 */
    private val sessionJobs = mutableMapOf<String, Job>()
    /** 保存のデバウンス用ジョブ (短時間に連続する変化を 1 回にまとめる)。 */
    @Volatile private var persistJob: Job? = null
    /** 保存デバウンス時間 (cd 連打や起動直後の label 確定をまとめる)。 */
    private const val PERSIST_DEBOUNCE_MS = 500L

    /**
     * 端末タブの label/cwd/distro 変化を監視し、変化があれば再保存を促す。
     * StateFlow は collect 開始時に現在値を即流すので、追加直後に 1 回保存が走る。
     */
    private fun trackTerminal(s: TerminalSession) {
        sessionJobs[s.id]?.cancel()
        sessionJobs[s.id] = persistScope.launch {
            launch { s.label.collect { schedulePersist() } }
            launch { s.cwd.collect { schedulePersist() } }
            launch { s.distroId.collect { schedulePersist() } }
        }
    }

    /** 端末タブ構成 + activeId をデバウンスして DataStore に保存する。 */
    private fun schedulePersist() {
        val ctx = appContext ?: return
        persistJob?.cancel()
        persistJob = persistScope.launch {
            delay(PERSIST_DEBOUNCE_MS)
            val entries = synchronized(lock) {
                mutableSessions.filterIsInstance<TerminalSession>().map { ts ->
                    SessionStore.Entry(
                        id = ts.id,
                        label = ts.label.value,
                        distro = ts.distroId.value,
                        cwd = ts.cwd.value
                    )
                }
            }
            SessionStore.save(ctx, entries, _activeId.value)
        }
    }

    /**
     * 既にアクティブなセッションがあればそれを返し、無ければ新規端末を 1 つだけ開く。
     *
     * 以前は前回終了時のタブ構成を全復元していたが、起動の度に複数タブが開く挙動を避けるため、
     * 起動時は常に新規 1 タブのみとする (ユーザー要望)。タブ状態の save は [schedulePersist] で
     * 続けるが、起動時に読み戻すことはしない。
     */
    fun ensureFirst(context: Context): AppSession = synchronized(lock) {
        appContext = context.applicationContext
        active()?.let { return@synchronized it }
        openNew(context)
    }

    /**
     * 新しい端末セッションを開き、アクティブにする。
     *
     * 端末タブにも display 番号を払い出し、proot env (`DISPLAY=:N`/`Z2_DISPLAY=N`) として
     * 注入する (P3)。これにより端末内で `z2run <gui-app>` が走った瞬間、同じ :N の Xvnc が
     * 自動起動し、対応する GUI タブが z2term 側で開く。既存の単独 GUI タブ (🖥 ボタン) と
     * 番号が被らないよう同じ pool から最小空きを払い出す。
     *
     * [distroId] を渡すと、**そのタブだけ**その OS で開く (タブの「+」長押し)。設定で選んでいる
     * OS は書き換えない。タブごとの OS は復元用に保存している値と同じ道 (restoreDistroId) で
     * 渡すので、アプリを開き直してもそのタブはその OS のまま戻る。
     */
    fun openNew(context: Context, distroId: String? = null, activate: Boolean = true): TerminalSession = synchronized(lock) {
        appContext = context.applicationContext
        val display = allocateDisplay()
        val s = TerminalSession(context.applicationContext, display = display, restoreDistroId = distroId)
        mutableSessions.add(s)
        trackTerminal(s)
        _sessions.value = mutableSessions.toList()
        // activate = false: 裏で開く (`z2-session new --bg`)。表示中のタブが無いときだけは前に出す
        if (activate || _activeId.value == null) _activeId.value = s.id
        schedulePersist()
        s
    }

    /**
     * 「アクティブな端末と紐づく GUI タブ」を開く (P3 = CUI⇄GUI 連動の表ボタン経路)。
     *
     * アクティブが [TerminalSession] のときは、その端末と**同じ display 番号** で GUI を開く
     * (端末:N ↔ GUI:N ペア成立)。同じ番号の GUI タブが既にあれば前面化のみ (二重起動防止)。
     * アクティブが GUI/未存在のときは、端末との紐付けが取れないので空きディスプレイを払い出して
     * **独立 GUI** として開く (従来 [openNewGui] と等価)。
     *
     * これにより 🖥 ボタンの自然な意味が「今いる端末用の GUI を開く」になり、`z2run` を知らない
     * ユーザーでも端末と GUI が連番でペアになる (例: alpine タブが :1 なら 🖥 で `GUI` :1)。
     */
    fun openLinkedGui(context: Context): GuiSession = synchronized(lock) {
        val activeSession = active()
        val display = if (activeSession is TerminalSession) activeSession.display else allocateDisplay()
        val distroId = (activeSession as? TerminalSession)?.distroId?.value
        // displayだけでなくOSも一致するときだけ再利用する。別OSのXvncへアプリを混ぜない。
        val existing = mutableSessions.firstOrNull {
            it is GuiSession && it.display == display &&
                (distroId == null || it.distroId == null || it.distroId == distroId)
        } as? GuiSession
        if (existing != null) {
            _activeId.value = existing.id
            return@synchronized existing
        }
        reserveDisplay(display)
        val s = GuiSession(context.applicationContext, display = display, initialDistroId = distroId)
        mutableSessions.add(s)
        _sessions.value = mutableSessions.toList()
        _activeId.value = s.id
        s
    }

    /**
     * 端末と独立した新規 GUI セッションを開く (空きディスプレイ番号を払い出す)。
     * 2 枚目以降は `:2`/5902, `:3`/5903 … と別ポート・別画面で起動する。
     * [distroId] を渡すとその OS で起動する (「+」長押しの GUI・1.1.110)。null なら設定の OS。
     */
    fun openNewGui(context: Context, distroId: String? = null): GuiSession = synchronized(lock) {
        val display = allocateDisplay()
        val s = GuiSession(context.applicationContext, display = display, initialDistroId = distroId)
        mutableSessions.add(s)
        _sessions.value = mutableSessions.toList()
        _activeId.value = s.id
        s
    }

    /**
     * **リモートの画面のタブ**を開く (A1・VNC / RDP 共通)。
     *
     * ローカル GUI と違って Xvnc を立てないので、**ディスプレイ番号を消費しない**
     * ([display] = 0)。端末タブ・ローカル GUI が使う番号は 1 以上なので衝突しないし、
     * 同じ相手へ 2 枚開くのも自由にしてある (別の画面を並べて見たいことがあるため、
     * [openGuiForDisplay] のような前面化はしない)。
     */
    fun openRemoteDesktop(context: Context, target: RemoteTarget): GuiSession = synchronized(lock) {
        val s = GuiSession(context.applicationContext, display = 0, remote = target)
        mutableSessions.add(s)
        _sessions.value = mutableSessions.toList()
        _activeId.value = s.id
        s
    }

    /**
     * display=N の GUI セッションを「あれば前面化」「無ければ新規作成」する。
     *
     * `z2run <gui-app>` から `OPEN N` で呼ばれる経路 (P3 = CUI⇄GUI 連動)。
     * 端末タブが先に display=N を払い出して所有しているのが通常で、その上で同じ番号の
     * GUI タブを後付けする (端末 ↔ GUI のペア成立)。display 番号は端末側が既に reserve 済みの
     * ことが多いが、念のため `reserveDisplay` で取りこぼし無しにする。
     */
    fun openGuiForDisplay(context: Context, display: Int, distroId: String? = null, backend: String? = null): GuiSession = synchronized(lock) {
        // 同じdisplayでもOSが違うGUIは再利用しない。OS切替時はcloseGuiForDisplayが先に閉じる。
        val existing = mutableSessions.firstOrNull {
            it is GuiSession && it.display == display &&
                (distroId == null || it.distroId == null || it.distroId == distroId)
        } as? GuiSession
        if (existing != null) {
            _activeId.value = existing.id
            return@synchronized existing
        }
        reserveDisplay(display)
        val s = GuiSession(context.applicationContext, display = display, initialDistroId = distroId, initialBackend = backend)
        mutableSessions.add(s)
        _sessions.value = mutableSessions.toList()
        _activeId.value = s.id
        s
    }

    /**
     * 端末が別OSへ切り替わる前に、同じdisplayのローカルGUIを閉じる。
     * XvncのTCPポートはOSを跨いで共有できないため、古いGUIを残したまま新OSでz2runすると
     * 古い画面の再利用または5900+displayの競合になる。
     */
    fun closeGuiForDisplay(display: Int) {
        val ids = synchronized(lock) {
            mutableSessions.filterIsInstance<GuiSession>()
                .filter { it.remote == null && it.display == display }
                .map { it.id }
        }
        ids.forEach { close(it) }
    }

    /**
     * 指定セッションを終了 (アクティブが消えたら次を選ぶ)。
     *
     * display 番号は「同じ番号を使う別セッションが残っていなければ」pool に返却する。
     * P3 では端末 ↔ GUI が同じ番号を共有するので、片方だけ閉じた段階では返却しない
     * (もう片方が proot env や Xvnc で番号を使い続けているため)。
     */
    fun close(id: String) = synchronized(lock) {
        val s = mutableSessions.firstOrNull { it.id == id } ?: return@synchronized
        val displayBeforeRemove = s.display
        // 先に UI からタブを外して即座に消す。実際の停止 (端末=PTY 停止 / GUI=Xvnc 停止) は
        // ネットワークやプロセス kill で時間がかかりメインスレッドを固める (タブが消えるのが遅い)
        // ため、リストから外した後にバックグラウンドで行う (要望: できるだけ早く消す)。
        mutableSessions.remove(s)
        sessionJobs.remove(id)?.cancel()
        // 残っているセッションが同じ display を使っていなければ pool に返却。
        if (mutableSessions.none { it.display == displayBeforeRemove }) {
            usedDisplays.remove(displayBeforeRemove)
        }
        _sessions.value = mutableSessions.toList()
        if (_activeId.value == id) {
            _activeId.value = mutableSessions.firstOrNull()?.id
        }
        schedulePersist()
        persistScope.launch { runCatching { s.shutdown() } }
    }

    /**
     * 「アプリを最初に開いた状態」へ戻す (設定の端末リセット)。
     *
     * 端末タブを 1 つだけ残して**他のタブ (端末・GUI とも) を全部閉じ**、残した 1 つを
     * [TerminalSession.restart] で初期状態 (シェル再起動・画面/scrollback クリア・端末属性リセット)
     * に戻す。残すのはアクティブな端末タブ、無ければ最初の端末タブ、端末タブが 1 つも無ければ新規に開く。
     *
     * 消えるのは「いま動いている端末の見た目と構成」だけで、常駐サーバー設定・rootfs・
     * インストール済みパッケージ・各種設定値・スニペットには触れない。
     */
    fun resetToInitial(context: Context): TerminalSession {
        val keep: TerminalSession
        val toClose: List<AppSession>
        synchronized(lock) {
            val activeTerminal = active() as? TerminalSession
            keep = activeTerminal
                ?: mutableSessions.filterIsInstance<TerminalSession>().firstOrNull()
                ?: openNew(context)
            toClose = mutableSessions.filter { it.id != keep.id }
        }
        // close() は内部で lock を取るのでロック外から呼ぶ (display 返却・永続化も close 側に任せる)。
        toClose.forEach { close(it.id) }
        setActive(keep.id)
        keep.restart()
        return keep
    }

    /**
     * タブの並びを入れ替える (ドラッグ並べ替え)。`fromIndex` / `toIndex` は `sessions` の index。
     * 端末タブの順序は DataStore に保存されるので、入れ替え後は再保存を促す。
     */
    fun moveSession(fromIndex: Int, toIndex: Int) = synchronized(lock) {
        if (fromIndex !in mutableSessions.indices) return@synchronized
        val to = toIndex.coerceIn(0, mutableSessions.size - 1)
        if (fromIndex == to) return@synchronized
        val s = mutableSessions.removeAt(fromIndex)
        mutableSessions.add(to, s)
        _sessions.value = mutableSessions.toList()
        schedulePersist()
    }

    /**
     * タブの並びを [ids] の順にする (タブのグループで、同じグループのタブを隣り合わせるため)。
     * [ids] に無いタブは元の順のまま末尾に残し、知らない id は無視する。
     */
    fun reorder(ids: List<String>) = synchronized(lock) {
        val rank = ids.withIndex().associate { it.value to it.index }
        val next = mutableSessions.sortedBy { rank[it.id] ?: Int.MAX_VALUE }
        if (next.map { it.id } == mutableSessions.map { it.id }) return@synchronized
        mutableSessions.clear()
        mutableSessions.addAll(next)
        _sessions.value = mutableSessions.toList()
        schedulePersist()
    }

    /** アクティブを切り替える */
    fun setActive(id: String) = synchronized(lock) {
        if (mutableSessions.any { it.id == id }) {
            _activeId.value = id
            schedulePersist()
        }
    }

    /**
     * **外部から端末タブへ文字列を入れる共通の入口** (B1 の共有受け取り。将来の `z2-session send` も
     * ここに乗せる)。入れるだけで**実行はしない** — 改行を付けないので入力行に置かれるだけで、
     * 走らせるかどうかは必ずユーザーが決める。
     *
     * 入れ先の決め方:
     *  1. [sessionId] の指定があればそのタブ
     *  2. 無ければ現在アクティブなタブ
     *  3. それが GUI タブ (文字を入れる先が無い) なら、いちばん手前の端末タブ
     *
     * 入れ先がアクティブでなければ、**そのタブへ切り替える**。どこに入ったか分からないまま
     * 見えない所に文字が置かれる状態を作らないため。
     *
     * @return 入れられたら true。端末タブが 1 つも無い / 文字列が空なら false。
     */
    fun insertText(text: String, sessionId: String? = null): Boolean {
        if (text.isEmpty()) return false
        val target = synchronized(lock) {
            val explicit = sessionId?.let { id -> mutableSessions.firstOrNull { it.id == id } }
            val active = mutableSessions.firstOrNull { it.id == _activeId.value }
            (explicit ?: active) as? TerminalSession
                ?: mutableSessions.filterIsInstance<TerminalSession>().firstOrNull()
        } ?: return false
        if (_activeId.value != target.id) setActive(target.id)
        // クリップボードは書き換えない (共有しただけでコピー履歴が積み替わるのを防ぐ)。
        target.pasteText(text, syncClipboard = false)
        return true
    }

    /**
     * 全セッション終了 (サービス停止 = ユーザーが明示的に「停止」したとき)。
     * 明示停止なので保存済みタブ構成もクリアする (次回起動で勝手に復元されないように)。
     */
    fun shutdown() = synchronized(lock) {
        mutableSessions.forEach { it.shutdown() }
        mutableSessions.clear()
        sessionJobs.values.forEach { it.cancel() }
        sessionJobs.clear()
        usedDisplays.clear()
        _sessions.value = emptyList()
        _activeId.value = null
        persistJob?.cancel()
        appContext?.let { ctx -> persistScope.launch { SessionStore.save(ctx, emptyList(), null) } }
    }

    fun active(): AppSession? = synchronized(lock) {
        val id = _activeId.value ?: return@synchronized null
        mutableSessions.firstOrNull { it.id == id }
    }
}
