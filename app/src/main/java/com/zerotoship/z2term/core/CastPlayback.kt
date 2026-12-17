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
 * ⚪ の画面の「再生」(1.2.85・利用者の要望)。新しいタブを開き、シェルが立ち上がったら
 * `z2-session replay <記録> -y` を流す。再生そのものは端末のコマンドと同じ (Ctrl+C で止まる)。
 *
 * ⚠ 画面を閉じても続くよう、画面の寿命ではなくここの scope で待つ。
 */
internal object CastPlayback {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    /** シェルが動き出すのを待つ上限。OS の取り込みなどで長くかかるときは流さない (タブは開いたまま)。 */
    private const val START_TIMEOUT_MS = 60_000L
    /** 動き出してからプロンプトが出るまでの余裕。早すぎると起動の表示に混ざる。 */
    private const val PROMPT_SETTLE_MS = 600L

    fun play(context: Context, cast: File) {
        val app = context.applicationContext
        val home = File(app.filesDir, "shared_home")
        val rel = cast.relativeToOrNull(home)?.invariantSeparatorsPath ?: return
        val command = "z2-session replay ~/" + shellQuote(rel) + " -y"
        val tab = SessionManager.openNew(app)
        tab.setLabel(("▶ " + cast.name.removeSuffix(".cast")).take(20), pinned = true)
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
