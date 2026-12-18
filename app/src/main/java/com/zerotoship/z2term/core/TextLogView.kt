package com.zerotoship.z2term.core

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

/**
 * ⚪ の画面の「ログの一覧」(1.2.97・利用者の要望)。読みやすい形のログ (.txt など) を端末に出す・パスを渡す。
 *
 * 「端末で開く」は新しいタブを開き、シェルが立ち上がったら行頭の時刻 (`[yyyy-MM-dd HH:mm:ss] `、
 * [SessionLogger] が付ける) を外して流すコマンドを打つ。出したあとはふつうのシェルなので、
 * スクロール・選択・検索がそのまま使える。生ログの色や画面の動きもそのまま端末が描く。
 *
 * ⚠ 画面を閉じても続くよう、画面の寿命ではなくここの scope で待つ (1.2.85 の再生と同じ作り)。
 */
internal object TextLogView {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    /** シェルが動き出すのを待つ上限。OS の取り込みなどで長くかかるときは流さない (タブは開いたまま)。 */
    private const val START_TIMEOUT_MS = 60_000L
    /** 動き出してからプロンプトが出るまでの余裕。早すぎると起動の表示に混ざる。 */
    private const val PROMPT_SETTLE_MS = 600L

    /** 行頭の時刻を外す sed の式 (-E)。時刻の無い行はそのまま。 */
    const val STRIP_STAMP = "s/^\\[[0-9]{4}-[0-9]{2}-[0-9]{2} [0-9]{2}:[0-9]{2}:[0-9]{2}\\] //"

    /** 端末から見たパス (`~/z2term-log/...`)。ホームの外なら絶対パス。 */
    fun homePath(context: Context, file: File): String =
        file.relativeToOrNull(File(context.applicationContext.filesDir, "shared_home"))
            ?.invariantSeparatorsPath?.let { "~/$it" } ?: file.absolutePath

    fun show(context: Context, file: File) {
        val app = context.applicationContext
        val rel = file.relativeToOrNull(File(app.filesDir, "shared_home"))?.invariantSeparatorsPath ?: return
        val command = "sed -E '$STRIP_STAMP' ~/" + shellQuote(rel)
        val tab = SessionManager.openNew(app)
        tab.setLabel(("📄 " + file.nameWithoutExtension).take(20), pinned = true)
        scope.launch {
            val plan = tab.startupPlan()
            if (plan is TerminalSession.StartupPlan.Start || plan is TerminalSession.StartupPlan.NeedOsInstall) tab.startTerminal()
            val running = withTimeoutOrNull(START_TIMEOUT_MS) {
                tab.uiState.first { it.state == TerminalSession.TerminalState.RUNNING }
            } ?: return@launch
            if (running.state != TerminalSession.TerminalState.RUNNING) return@launch
            delay(PROMPT_SETTLE_MS)
            tab.pasteText(command, syncClipboard = false, submit = true)
        }
    }

    /** sh の 1 語に。'...' で囲み、中の ' は '\'' にする。 */
    fun shellQuote(s: String): String = "'" + s.replace("'", "'\\''") + "'"
}
