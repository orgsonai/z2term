package com.zerotoship.z2term

import android.app.Application
import android.content.Context
import android.content.res.Resources
import android.util.Log
import com.zerotoship.z2term.clipboard.ClipboardHistoryStore
import com.zerotoship.z2term.emulator.AvailableThemes
import com.zerotoship.z2term.emulator.resolveTheme
import com.zerotoship.z2term.gui.GuiEventWatcher
import com.zerotoship.z2term.service.ExitReasons
import com.zerotoship.z2term.service.ScreenTimeout
import com.zerotoship.z2term.service.SystemEventService
import com.zerotoship.z2term.service.WhenManager
import com.zerotoship.z2term.service.Z2ApiBridge
import com.zerotoship.z2term.settings.AppSettings
import com.zerotoship.z2term.settings.CustomThemeStore
import com.zerotoship.z2term.settings.LocaleHelper
import com.zerotoship.z2term.ui.theme.AppColors
import com.zerotoship.z2term.tile.TileStore
import com.zerotoship.z2term.usb.UsbFdBroker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Z2Term アプリケーション本体。
 *
 * M1 段階では、ネイティブライブラリのロードのみ実施。
 * M3 以降で Service の事前初期化、設定管理の初期化などを追加予定。
 *
 * P3 (CUI⇄GUI 連動): プロセス常駐の [GuiEventWatcher] をここで起動する。端末タブ内の
 * `z2run` から飛んでくる `OPEN N` 通知を受け取り、対応する GUI タブを開く / 前面化する。
 */
class Z2TermApplication : Application() {

    /**
     * アプリ全体の Context にも [LocaleHelper] を反映 (Toast / Service など Activity 外で
     * 取得する文字列の Locale を揃えるため)。Activity 側は [MainActivity.attachBaseContext]
     * でさらに同じ扱いをするので二重適用になるが、結果は同じ Locale なので無害。
     */
    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(LocaleHelper.applyLocale(base))
    }

    /**
     * 言語を切り替えた後のリソース。⚠ [attachBaseContext] はプロセスの開始時に 1 回しか呼ばれず、
     * 常駐サービスがあるのでプロセスは言語を切り替えても終わらない。ここで差し替えないと、
     * Activity の外で作る文言 (タブの起動メッセージ・トースト・通知) が前の言語のまま残る。
     */
    @Volatile private var languageResources: Resources? = null

    override fun getResources(): Resources = languageResources ?: super.getResources()

    /** 保存された言語を、アプリ全体の Context の文言へ反映する。 */
    fun applySavedLanguage() {
        languageResources = LocaleHelper.applyLocale(baseContext).resources
    }

    override fun onCreate() {
        super.onCreate()
        // A composition must not observe palette state first created by a concurrent worker.
        AppColors.ensureInitialized()
        Log.i(TAG, "Z2Term application starting (version=${BuildConfig.VERSION_NAME})")
        // proot 内 `/storage/app/z2api/z2gui.events` (= z2-* の受付口の同名ファイル) を監視開始。
        // 二重 start しても idempotent。Activity/Service ライフサイクルから独立して常駐する。
        GuiEventWatcher.start(this)
        // Android API ブリッジ (`z2-notify` 等) のリクエスト監視を開始 (Termux:API 相当)。
        Z2ApiBridge.start(this)
        appScope.launch {
            runCatching { com.zerotoship.z2term.edge.EdgeRuntime.restore(this@Z2TermApplication) }
                .onFailure { Log.w(TAG, "edge panel restore skipped: ${it.message}") }
        }
        // 選択中テーマからアプリ配色を確定させる (0.8.577)。⚠ **これまで [AppColors] を適用して
        // いたのは端末画面と IME だけ**だったので、再起動直後のようにアプリ画面を一度も出して
        // いない状態では、エッジパネルやその設定画面が既定の配色のまま描かれていた。
        // 画面を持たない入口 (オーバーレイ / ウィジェット / タイル) も同じ配色で出るよう、
        // プロセス開始の時点で 1 回入れておく (端末画面はテーマ変更のたびに上書きする)。
        appScope.launch {
            runCatching {
                val name = AppSettings(this@Z2TermApplication).flow.first().themeName
                CustomThemeStore.ensureLoaded(this@Z2TermApplication)
                // 独自テーマは別 DataStore を非同期で読むので、組み込みに無い名前のときだけ待つ。
                val custom = if (AvailableThemes.none { it.name == name })
                    withTimeoutOrNull(3000) { CustomThemeStore.theme.first { it != null } } else null
                withContext(Dispatchers.Main.immediate) {
                    AppColors.applyFrom(resolveTheme(name, custom))
                }
            }.onFailure { Log.w(TAG, "app palette not applied: ${it.message}") }
        }
        // 繋ぎっぱなしの受付 (z2-session attach)。z2api と違い常時 listen しておく必要がある。
        com.zerotoship.z2term.service.AttachServer.start(this)
        // Android USB Host API で開いた usbfs fd を、同じ UID の Linux プロセスへ渡す受付。
        // USB 機器が無い間は abstract socket で accept 待ちするだけで、デバイスは開かない。
        UsbFdBroker.start(this)
        // クリップボード履歴: ディスク読込 + システムクリップボード変化の監視を開始。
        ClipboardHistoryStore.init(this)
        // 更新で落とした APK の後片付け (0.8.371)。⚠ **入れ替えの瞬間に自分は落とされる**ので、
        // 「入れ終わったら消す」だけでは消し残る。設定で「残す」にしている人の分は触らない。
        appScope.launch {
            runCatching {
                val s = com.zerotoship.z2term.settings.AppSettings(this@Z2TermApplication).flow.first()
                if (!s.updateKeepApk) {
                    com.zerotoship.z2term.update.UpdateInstaller
                        .cleanupDownloads(this@Z2TermApplication, s.updateDownloadDir)
                }
            }
        }
        // 自動で入ったタイルの絵を、同梱の最新版へ追いつかせる (0.8.383)。⚠ 手で入れた絵は
        // 触らない。⚠ ここを省くと、絵を描き直しても**すでに置いてある枠だけ前のまま**になる。
        appScope.launch {
            runCatching {
                val n = com.zerotoship.z2term.icon.IconStore.refreshAuto(this@Z2TermApplication) { slot ->
                    com.zerotoship.z2term.tile.TileStore.get(this@Z2TermApplication, slot)?.command
                }
                if (n > 0) {
                    Log.i(TAG, "refreshed $n auto tile icon(s)")
                    (1..com.zerotoship.z2term.tile.TileStore.COUNT).forEach {
                        com.zerotoship.z2term.tile.Z2TileService.requestUpdate(this@Z2TermApplication, it)
                    }
                }
            }
        }
        // 前回までの「なぜ落ちたか」を OS から拾って logcat と ~/.z2term/exits.jsonl へ (0.8.376)。
        // ⚠ **アプリが自分の死に方を知る唯一の機会がここ**。メモリ不足で殺された場合はプロセスが
        // 何も残さずに消えるので、次に起きたときに OS 側の記録を写しておくしかない。
        appScope.launch { runCatching { ExitReasons.record(this@Z2TermApplication) } }
        // 電池と CPU の記録 (1.2.200)。端末を起こさない間隔で、時間ごとに ~/.z2term/usage.jsonl へ。
        com.zerotoship.z2term.service.UsageRecorder.start(this, appScope)
        // z2-when (A6) の時刻トリガーを貼り直す (AlarmManager 予約は再起動で消えるため。
        // BootReceiver でも貼るが、アプリを普通に開いた場合の取りこぼしをここで埋める)。idempotent。
        appScope.launch { runCatching { WhenManager.reload(this@Z2TermApplication) } }
        // 定期バックアップ (0.8.386) の予約も貼り直す。AlarmManager の予約は再起動で消え、
        // ⚠ **消えたことは「バックアップが増えない」という形でしか表に出ない**ので、
        // BootReceiver と普通の起動の 2 か所から均す (何度呼んでも同じ状態になる)。
        appScope.launch {
            runCatching { com.zerotoship.z2term.backup.AutoBackup.schedule(this@Z2TermApplication) }
                .onFailure { Log.w(TAG, "auto backup schedule skipped: ${it.message}") }
        }
        // 通信量の見張り (0.8.388) も置き直す。⚠ 予約は再起動で消えるので、置き直さないと
        // 「上限を決めてあるのに止まらない」になる (そして気付くのは請求のとき)。
        appScope.launch {
            runCatching { com.zerotoship.z2term.service.NetGuard.schedule(this@Z2TermApplication) }
                .onFailure { Log.w(TAG, "net guard schedule skipped: ${it.message}") }
        }
        // z2-screen keepon も同様に、掛かったままなら予約を貼り直す (期限切れならその場で書き戻す)。
        // 消灯しない状態を取りこぼすと電池が静かに減り続けるので、入口を 2 つ持つ。
        appScope.launch {
            runCatching { ScreenTimeout.restoreOrReschedule(this@Z2TermApplication) }
                .onFailure { Log.w(TAG, "screen timeout restore skipped: ${it.message}") }
        }
        // クイック設定タイル: 割り当ての無い枠をクイック設定の一覧から隠す。z2-tile set/clear の
        // たびに揃えているが、インストール直後は 4 枠とも有効 (manifest の既定) なのでここで一度均す。
        runCatching { TileStore.syncEnabledTiles(this) }
            .onFailure { Log.w(TAG, "tile sync skipped: ${it.message}") }
        // システムイベント検知が ON なら常駐 FG サービスを起動 (アプリ前面起動時に再アサート)。
        // background から起動した場合は FG サービス起動が禁止されうるので握りつぶす (BootReceiver 側で別途起動)。
        appScope.launch {
            runCatching {
                if (AppSettings(this@Z2TermApplication).flow.first().systemEventCaptureEnabled) {
                    SystemEventService.start(this@Z2TermApplication)
                }
            }.onFailure { Log.w(TAG, "system event service autostart skipped: ${it.message}") }
        }
    }

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    companion object {
        const val TAG = "Z2Term"
    }
}
