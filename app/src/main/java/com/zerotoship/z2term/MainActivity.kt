package com.zerotoship.z2term

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.zerotoship.z2term.clipboard.ClipboardHistoryStore
import com.zerotoship.z2term.core.SessionManager
import com.zerotoship.z2term.security.AppLock
import com.zerotoship.z2term.service.TerminalService
import com.zerotoship.z2term.settings.AppSettings
import com.zerotoship.z2term.settings.CustomThemeStore
import com.zerotoship.z2term.settings.LocaleHelper
import com.zerotoship.z2term.share.SharedIntakeDialog
import com.zerotoship.z2term.share.SharedIntakeModel
import com.zerotoship.z2term.ui.lock.LockScreen
import com.zerotoship.z2term.ui.terminal.TerminalScreen
import com.zerotoship.z2term.ui.theme.Z2TermTheme
import com.zerotoship.z2term.ui.theme.ZtsBgPrimary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.lang.ref.WeakReference

/**
 * エントリ Activity。
 *
 * - `SessionManager.ensureFirst` で最初のセッションを確保し、画面に表示する。
 * - `TerminalService` を起動して、Activity 破棄後も PTY を維持。
 * - Android 13+ では `POST_NOTIFICATIONS` をリクエスト (失敗しても起動継続)。
 * - 他アプリの共有シートから来た `ACTION_SEND` を受け取り、端末タブへ入れる (B1)。
 *   タブは常に 1 画面で持つものなので `launchMode="singleTask"`。共有が来るたびに
 *   Activity が積み上がって「戻る」で古い画面が出る、という状態を作らない。
 */
class MainActivity : ComponentActivity() {

    private val sharedIntake by lazy { ViewModelProvider(this)[SharedIntakeModel::class.java] }

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* granted/denied どちらでもアプリは継続。永続通知が出ないだけ。 */ }

    /** `z2-listen` の初回に尋ねるマイクの許可。答えは [pendingMic] へ渡す。 */
    private val micPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted -> pendingMic?.invoke(granted); pendingMic = null }
    private var pendingMic: ((Boolean) -> Unit)? = null

    /** 直前の本人確認が通らなかったか (ロック画面の文言に出す)。 */
    private var unlockFailed by mutableStateOf(false)

    /** 本人確認のダイアログを出している最中か。⚠ 二重に出さないための見張り。 */
    private var unlockPromptShowing = false

    /**
     * アプリ内言語スイッチ ([LocaleHelper]) を反映する。OS Locale ではなく
     * `z2term_locale` SharedPreferences の値で `Configuration.setLocale` を上書き。
     * Activity の `recreate()` で再呼出され、英語/日本語切替が即時反映される。
     */
    override fun attachBaseContext(newBase: Context) {
        // 表示の大きさ (1.2.135) も一緒に当てる ([com.zerotoship.z2term.settings.UiScale])。
        attachedSystemDensity = com.zerotoship.z2term.settings.UiScale.systemDensityDpi()
        super.attachBaseContext(LocaleHelper.applyScreen(newBase))
    }

    /** 表示の大きさを当てたときの、端末全体の density。 */
    private var attachedSystemDensity = 0

    /**
     * この画面は density の変化を自分で受ける (manifest の configChanges)。表示の大きさを当てていると、
     * 上書きした density は当てたときの値のまま残るので、端末の「表示サイズ」を変えたら作り直して当て直す。
     */
    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        if (com.zerotoship.z2term.settings.UiScale.of(this) != 1f &&
            com.zerotoship.z2term.settings.UiScale.systemDensityDpi() != attachedSystemDensity) recreate()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        instance = WeakReference(this)
        enableEdgeToEdge()

        requestNotificationPermissionIfNeeded()
        // 常駐サービスの起動/停止は設定 (keepAliveService) に従い TerminalScreen 側で制御する。

        // ユーザー独自テーマを DataStore から読み込む (テーマ解決前に反映)
        CustomThemeStore.ensureLoaded(applicationContext)

        // 最初のセッションを必ず確保 (TerminalScreen は SessionManager を直接観測)
        SessionManager.ensureFirst(applicationContext)

        // アプリロックの設定を読み続ける。⚠ **画面より先にここが要る** —
        // 読めるまでの数フレームは [AppLock.State.UNKNOWN] で何も出さない (下の setContent)。
        lifecycleScope.launch {
            AppSettings(applicationContext).flow.collect { s ->
                AppLock.applyPolicy(s.appLockEnabled, s.appLockGraceSec)
            }
        }

        // ロックが掛かったら、前面に居る間だけ自動で本人確認を出す (ボタンを押させない)。
        // ⚠ **`onResume` では出せない。** 起動直後はまだ設定を読めておらず状態が
        // `UNKNOWN` なので、`onResume` の時点では「掛かっている」と分からない
        // (= 冷えた起動でだけ自動で出ない、という形で抜ける)。
        // ⚠ 断られた直後 ([unlockFailed]) は出し直さない — 押してもいないのに
        //   端末側のロックアウトまで進んでしまう。押し直しはロック画面のボタンから。
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                AppLock.state.collect { st ->
                    if (st == AppLock.State.LOCKED && !unlockFailed) promptUnlock()
                }
            }
        }

        setContent {
            Z2TermTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = ZtsBgPrimary
                ) {
                    // Preserve settings and their scroll position while the locked UI is absent.
                    val unlockedState = rememberSaveableStateHolder()
                    val lock by AppLock.state.collectAsState()
                    when (lock) {
                        // 設定を読んでいる最中。⛔ ここで端末を出さない (一瞬でも見えれば
                        // ロックの意味が無く、履歴画面の縮小画像にも残る)。
                        AppLock.State.UNKNOWN -> Unit
                        AppLock.State.LOCKED -> LockScreen(
                            failed = unlockFailed,
                            onUnlock = { promptUnlock() }
                        )
                        // ⚠ 端末画面は**解除後に初めて組み立てる**。ロック中も裏の
                        // セッションは動き続けるが、画面としては存在させない。
                        AppLock.State.UNLOCKED -> unlockedState.SaveableStateProvider("terminal") {
                            TerminalScreen()
                            sharedIntake.pending.firstOrNull()?.let { choice ->
                                SharedIntakeDialog(choice, onInsert = {
                                    sharedIntake.insert(it)
                                    sharedIntake.dismiss(choice)
                                }, onDismiss = { sharedIntake.dismiss(choice) })
                            }
                        }
                    }
                }
            }
        }

        // 共有シートから起動されたとき (アプリが動いていなかった場合はこちらに来る)。
        handleShareIntent(intent)
        openSessionFromIntent(intent)
    }

    /** 既にアプリが動いている状態で共有された場合 (`singleTask` なのでここに届く)。 */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        window.decorView.post { com.zerotoship.z2term.edge.AppLaunch.resumePendingSplit(this) }
        handleShareIntent(intent)
        openSessionFromIntent(intent)
    }

    /** 「タブが呼んでいる」通知 ([com.zerotoship.z2term.core.TabAttention]) から来たら、そのタブを開く。 */
    private fun openSessionFromIntent(intent: Intent?) {
        val id = intent?.getStringExtra(com.zerotoship.z2term.core.TabAttention.EXTRA_SESSION) ?: return
        intent.removeExtra(com.zerotoship.z2term.core.TabAttention.EXTRA_SESSION)
        com.zerotoship.z2term.core.SessionManager.setActive(id)
    }

    /**
     * 他アプリから共有されたテキスト / ファイルを端末タブへ入れる (B1)。
     *
     * **入れるだけで実行はしない。** ファイルは `~/z2term-inbox/` に取り込んでからパスを入れる
     * (共有 URI は端末側から触れないため)。取り込みは I/O を含むのでワーカースレッドで行う。
     *
     * 同じ Intent で二度処理しないよう、印を Intent 自身に付ける (画面回転などで `onCreate` が
     * 走り直したときに、同じ内容がもう一度入るのを防ぐ)。
     */
    private fun handleShareIntent(intent: Intent?) {
        val i = intent ?: return
        if (i.action != Intent.ACTION_SEND && i.action != Intent.ACTION_SEND_MULTIPLE) return
        if (i.getBooleanExtra(EXTRA_SHARE_HANDLED, false)) return
        i.putExtra(EXTRA_SHARE_HANDLED, true)
        sharedIntake.accept(i)
    }

    override fun onStart() {
        super.onStart()
        // 離れていた時間が猶予を超えていたら掛け直す (判断は [AppLock] が持つ)。
        AppLock.onEnterForeground()
        com.zerotoship.z2term.core.TabAttention.setAppVisible(true)
    }

    /**
     * ⚠ **画面回転や言語切替では「離れた」ことにしない。** Activity の作り直しも
     * `onStop` を通るので、弾かないと猶予「すぐ」のとき画面を回すたびにロックが掛かる。
     */
    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) {
            AppLock.onLeaveForeground()
            // ここから先は、選んでいるタブも「見ていない」。呼ばれたら通知する。
            com.zerotoship.z2term.core.TabAttention.setAppVisible(false)
            // 失敗の跡は持ち越さない。次に戻ってきたときは自動でもう一度尋ねる。
            unlockFailed = false
            // マイクは画面に出ているアプリにしか渡らない。離れたら聞き続けても無音なのでやめる。
            // ⚠ 「声で操作」の画面が前に出たときは止めない (その画面が聞いている最中)。
            if (!com.zerotoship.z2term.voice.VoiceCommandActivity.shown) {
                com.zerotoship.z2term.service.SpeechListen.cancel()
            }
        }
    }

    override fun onDestroy() {
        if (instance.get() === this) instance.clear()
        super.onDestroy()
    }

    override fun onResume() {
        super.onResume()
        // 隠していた幕を外す (ロックを使っていないときは何もしていない)。
        window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        // 前面復帰時に現在のシステムクリップボードを履歴へ取り込む。Android 10+ は
        // フォーカス中のみ読取が許可されるため、裏で他アプリがコピーした内容はここで拾う。
        ClipboardHistoryStore.captureCurrent(this)
        // 繋ぎっぱなしの受付 (z2-session attach) が落ちていたら張り直す。張れていれば何もしない。
        // 入口が Application.onCreate だけだと、一度落ちた受付はアプリを開き直しても戻らない。
        com.zerotoship.z2term.service.AttachServer.start(this)
        // Retry a saved panel after returning from permission settings or a restricted background start.
        lifecycleScope.launch(Dispatchers.IO) {
            runCatching { com.zerotoship.z2term.edge.EdgeRuntime.restore(this@MainActivity) }
        }
    }

    /**
     * 離れる直前に `FLAG_SECURE` を立てる。⭐ **履歴画面 (最近使ったアプリ) の縮小画像に
     * 端末の中身を残さない**ため — ロックを掛けても、切り替え画面にさっきの画面が
     * 出ているなら隠せていない。
     *
     * ⚠ 立てるのは離れている間だけ。ずっと立てておくと**使っている最中のスクリーン
     * ショットまで撮れなくなる** (端末アプリでそれは邪魔になる)。
     */
    override fun onPause() {
        super.onPause()
        if (AppLock.isEnabledNow()) {
            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
    }

    /** 本人確認を求め、通ればロックを解く。 */
    private fun promptUnlock() {
        if (unlockPromptShowing) return
        unlockPromptShowing = true
        unlockFailed = false
        AppLock.authenticate(
            activity = this,
            title = getString(R.string.lock_prompt_title),
            subtitle = getString(R.string.lock_prompt_subtitle)
        ) { ok ->
            unlockPromptShowing = false
            if (ok) AppLock.unlock() else unlockFailed = true
        }
    }

    /**
     * ウィンドウフォーカス獲得時にもクリップボードを取り込む。
     *
     * Android 10+ の「フォーカスのあるアプリだけがクリップボードを読める」制限は
     * *ウィンドウフォーカス* が基準で、[onResume] の時点ではまだフォーカスが確定して
     * おらず primaryClip が空で返る端末がある。それだと「他アプリでコピー → 戻る」が
     * 取りこぼされるので、フォーカス獲得後にもう一度読む。
     * (通知シェード/ダイアログを閉じた時など、前面のままの復帰もここで拾える)
     */
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            ClipboardHistoryStore.captureCurrent(this)
            com.zerotoship.z2term.edge.AppLaunch.resumePendingSplit(this)
        }
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val granted = ContextCompat.checkSelfPermission(
            this, Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
        if (!granted) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    companion object {
        private var instance = WeakReference<MainActivity>(null)

        /** Keep settings and sessions intact when the coordinate picker moves both tasks away. */
        internal fun moveToBackground() { instance.get()?.moveTaskToBack(true) }

        /** `z2-listen` 用。画面に出ているか (Android 11 以降、マイクは画面に出ているアプリにしか渡らない)。 */
        internal fun isShown(): Boolean =
            instance.get()?.lifecycle?.currentState?.isAtLeast(Lifecycle.State.STARTED) == true

        /**
         * `z2-listen` 用。マイクの許可を尋ね、答えを [onResult] へ渡す。Main から呼ぶ。
         * 前面に居なければ許可の画面を出せないので、尋ねずに false を返す。
         */
        internal fun requestMicPermission(onResult: (Boolean) -> Unit): Boolean {
            val activity = instance.get()
                ?.takeIf { it.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) } ?: return false
            activity.pendingMic = onResult
            activity.micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
            return true
        }

        /** 共有 Intent を処理済みにする印 (同じ Intent での二重挿入を防ぐ)。 */
        private const val EXTRA_SHARE_HANDLED = "com.zerotoship.z2term.SHARE_HANDLED"
    }
}
