package com.zerotoship.z2term.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import com.zerotoship.z2term.MainActivity
import com.zerotoship.z2term.R
import com.zerotoship.z2term.icon.setZ2SmallIcon
import com.zerotoship.z2term.settings.AppSettings
import com.zerotoship.z2term.settings.ServerEntry
import com.zerotoship.z2term.widget.StatusWidgetProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

/**
 * 常駐サーバー専用フォアグラウンドサービス。対話セッションの [TerminalService] とは独立して動き、
 * アプリ (Activity) が無くても・端末起動直後 ([BootReceiver]) でもサーバーを常駐させる。
 *
 * - [ACTION_START]: [ServerDaemonManager.start] で supervisor を起動し前面化。対象サーバーが
 *   無ければ即 stopSelf。
 * - [ACTION_STOP]: [ServerDaemonManager.stop] で全サーバー停止 → 前面解除 → stopSelf。
 * - [ACTION_RETRY]: 落ち続けて止まった (`failed`) 1 本を起こし直す (1.2.116。止まったときの通知の「再開」)。
 * - 画面消灯中でも CPU を止められないよう WakeLock を保持 (sshd 等と同じ理由)。
 *
 * ⚠⚠ **画面消灯中の「LAN から到達できる」は、このサービスのロックでは保証できない (0.8.367 に
 * 実測で確定)。** WakeLock は効いていて CPU も FGS も生きているのに、**端末が何も送信しない間は
 * 無線チップが省電力へ入り、他機からの ARP を取りこぼして LAN 上から消える** (実測で 37% の時間)。
 * WifiLock も助けにならない ([acquireLocks] のコメント参照)。**端末側から定期的に喋ることだけが
 * 効く** ので、根治は常駐トンネルの keepalive ([TunnelManager.KEEPALIVE_MS]) が担う。
 */
class ServerDaemonService : Service() {
    override fun getResources(): android.content.res.Resources =
        com.zerotoship.z2term.settings.LocaleHelper.serviceResources(this, super.getResources())

    /** 期限前に取り直し続ける WakeLock (1.0.180)。 */
    private val wakeLock by lazy { RenewingWakeLock(this, "z2term:servers") }
    private var wifiLock: WifiManager.WifiLock? = null
    @Volatile private var refresher: Thread? = null

    private val sshPriority by lazy { SshPriority(this, wakeLock) }

    override fun onCreate() {
        super.onCreate()
        sshPriority.start()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                Log.i(TAG, "Stop servers action")
                // 止めたのは利用者 (または z2-server)。アプリを入れ替えても起こし直さない。
                setWanted(this, false)
                stopNotificationRefresher()
                ServerDaemonManager.stop()
                // 常駐トンネル (A2) も同じ枠にぶら下がっているので一緒に畳む。
                TunnelManager.stopAll()
                releaseLocks()
                cancelFailedNotifications(emptySet())
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_RETRY -> {
                val id = intent.getStringExtra(EXTRA_SERVER_ID)
                if (id != null) {
                    getSystemService(NotificationManager::class.java)?.cancel(failedTag(id), FAILED_NOTIFICATION_ID)
                    failedShown -= id
                }
                // 通知から getForegroundService で来るので、どちらの道でも先に前面化する。
                startForegroundInternal()
                // 枠が動いていればその 1 本だけ。止まっていれば (アプリを入れ替えた後など) 枠ごと起こす。
                if (id != null && ServerDaemonManager.isRunning) {
                    ServerDaemonManager.setWant(this, id, true)
                } else {
                    startAll()
                }
            }
            else -> {
                startForegroundInternal()
                startAll()
            }
        }
        return START_STICKY
    }

    /** supervisor を起こし、常駐の枠を整える ([ACTION_START] の本体)。前面化は呼ぶ側で済ませておく。 */
    private fun startAll() {
        // startForeground は startForegroundService から 5 秒以内に呼ぶ必要があるため、
        // 先に前面化してから重い起動処理 (DataStore 読取 + エンジン起動) を別スレッドで行う。
        Thread {
            val started = ServerDaemonManager.start(this)
            // 常駐トンネル (A2) を張る。サーバーが 1 つも無くてもトンネルだけで常駐する。
            runCatching { TunnelManager.reload(this) }
            // 動いている間は「入れ替えたら起こし直す」印を立てておく (1.0.204)。
            setWanted(this, started || TunnelManager.isRunning)
            if (!started && !TunnelManager.isRunning) {
                Log.i(TAG, "No servers to run; stopping service")
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            } else {
                // 省電力モードでなければ WakeLock/WifiLock を握って画面消灯中も LAN 到達性を保つ。
                // 省電力 ON のときは握らず Doze を許す (電池優先・着信は遅延/取りこぼしうる)。
                val lowPower = runCatching {
                    runBlocking { AppSettings(this@ServerDaemonService).flow.first().serversLowPower }
                }.getOrDefault(false)
                if (!lowPower) acquireLocks()
                // supervisor が status を書くまでラグがある。1回きりの通知だと稼働数が 0 のまま
                // 固まるため、状態が反映されるまで定期的に通知を更新する (再起動/クラッシュも追従)。
                startNotificationRefresher()
            }
        }.apply { isDaemon = true; name = "server-daemon-start"; start() }
    }

    private fun startForegroundInternal() {
        ensureChannel()
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
        // ロック取得は起動処理側 (省電力モード判定後) で行う。
    }

    private fun ensureChannel() {
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            nm.createNotificationChannel(
                // IMPORTANCE_MIN: フォアグラウンドサービスの通知は OS 仕様で必須 (完全には消せない) だが、
                // MIN にするとステータスバーのアイコンは出ず、通知シェード最下部に静かに畳まれる。
                // = 「サーバー常駐のみのときはステータスバーに出さない」に一番近い形。
                NotificationChannel(
                    CHANNEL_ID,
                    getString(R.string.server_channel_name),
                    NotificationManager.IMPORTANCE_MIN
                ).apply {
                    description = getString(R.string.server_channel_desc)
                    setShowBadge(false)
                }
            )
        }
        // 止まったサーバーの知らせ (1.2.116)。常駐の通知は MIN で畳まれて気付けないので、別のチャンネルにする。
        if (nm.getNotificationChannel(FAILED_CHANNEL_ID) == null) {
            nm.createNotificationChannel(
                NotificationChannel(
                    FAILED_CHANNEL_ID,
                    getString(R.string.server_failed_channel_name),
                    NotificationManager.IMPORTANCE_DEFAULT
                )
            )
        }
    }

    /** いま通知に出している、止まったサーバーの id ([startNotificationRefresher] と [ACTION_RETRY] が触る)。 */
    private val failedShown = java.util.Collections.synchronizedSet(mutableSetOf<String>())

    private fun failedTag(id: String) = "server-failed:$id"

    /**
     * 落ち続けて止まった (`failed`) サーバーを通知する (1.2.116)。新しく止まったものだけ出し、
     * 止まっていなくなったもの (再開・停止・削除) は消す。名前は登録から引く (見つからなければ id)。
     */
    private fun showFailedNotifications(failed: Set<String>) {
        val nm = getSystemService(NotificationManager::class.java) ?: return
        cancelFailedNotifications(failed)
        val added = failed - synchronized(failedShown) { failedShown.toSet() }
        if (added.isEmpty()) return
        val names = runCatching {
            val entries = runBlocking { AppSettings(this@ServerDaemonService).flow.first() }.serverEntries
            ServerEntry.decode(entries).associate { it.id to it.name }
        }.getOrDefault(emptyMap())
        val tapPending = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        for (id in added) {
            val retry = Intent(this, ServerDaemonService::class.java)
                .setAction(ACTION_RETRY)
                .putExtra(EXTRA_SERVER_ID, id)
            val retryPending = PendingIntent.getForegroundService(
                this, id.hashCode(), retry, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            val n = NotificationCompat.Builder(this, FAILED_CHANNEL_ID)
                .setContentTitle(getString(R.string.server_failed_title, names[id] ?: id))
                .setContentText(getString(R.string.server_failed_text))
                .setStyle(NotificationCompat.BigTextStyle().bigText(getString(R.string.server_failed_text)))
                .setZ2SmallIcon(this)
                .setContentIntent(tapPending)
                .setAutoCancel(true)
                .addAction(0, getString(R.string.server_action_resume), retryPending)
                .build()
            runCatching { nm.notify(failedTag(id), FAILED_NOTIFICATION_ID, n) }
            failedShown += id
        }
    }

    /** [keep] に無い、止まったサーバーの通知を消す。 */
    private fun cancelFailedNotifications(keep: Set<String>) {
        val nm = getSystemService(NotificationManager::class.java) ?: return
        val gone = synchronized(failedShown) { failedShown.filter { it !in keep } }
        for (id in gone) {
            runCatching { nm.cancel(failedTag(id), FAILED_NOTIFICATION_ID) }
            failedShown -= id
        }
    }

    private fun buildNotification(): Notification =
        buildNotification(ServerDaemonManager.readStatus(this).count { it.state == "running" })

    /**
     * 稼働数を渡して通知を組む。[startNotificationRefresher] は数えた結果を持っているので、
     * ここへ渡して**状態ファイルの読み直しを 1 周期 1 回**に抑える (以前は数えるためと通知を
     * 組むために毎周期 2 回読んでいた)。
     */
    private fun buildNotification(running: Int): Notification {
        val tapIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val tapPending = PendingIntent.getActivity(
            this, 0, tapIntent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stopIntent = Intent(this, ServerDaemonService::class.java).setAction(ACTION_STOP)
        val stopPending = PendingIntent.getService(
            this, 2, stopIntent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(getString(R.string.server_notification_title))
            .setContentText(resources.getQuantityString(R.plurals.server_notification_text, running, running))
            .setZ2SmallIcon(this)
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(tapPending)
            .addAction(0, getString(R.string.server_action_stop), stopPending)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    /**
     * 稼働状態が通知に反映されるまで (および稼働中ずっと) 定期的に通知を更新する。
     * supervisor の status 書き込みラグや、サーバーのクラッシュ/自動再起動にも追従させる。
     *
     * ⚠ **常駐中ずっと回り続けるループ**なので、周期と 1 周期あたりの仕事量がそのまま電池に効く
     * (0.8.268)。0.8.267 までは 3 秒ごとに status を 2 回読んで通知を出し直していた ＝ 1 日
     * 約 29,000 回。しかも WakeLock を握っているので端末が Doze へ入れず、その都度 CPU が起きる。
     * いまは **稼働数が変わったときだけ**描き直し、落ち着いたら周期も広げる。
     */
    private fun startNotificationRefresher() {
        stopNotificationRefresher()
        val t = Thread {
            val nm = getSystemService(NotificationManager::class.java)
            var lastRunning = -1
            var elapsed = 0L
            try {
                while (ServerDaemonManager.isRunning && !Thread.currentThread().isInterrupted) {
                    val statuses = runCatching { ServerDaemonManager.readStatus(this) }.getOrNull()
                    val running = statuses?.count { it.state == "running" } ?: -1
                    // 落ち続けて止まったサーバー (1.2.116)。読めなかった周期は触らない。
                    statuses?.let { list ->
                        showFailedNotifications(list.filter { it.state == "failed" }.map { it.id }.toSet())
                    }
                    // 同じ数のまま通知を出し直しても見た目は 1 ドットも変わらないので出さない。
                    // ホーム画面ウィジェットも同じ理由で変化時だけ描き直す。
                    if (running != lastRunning) {
                        lastRunning = running
                        runCatching { nm.notify(NOTIFICATION_ID, buildNotification(running)) }
                        StatusWidgetProvider.refresh(this)
                    }
                    // 起動直後は supervisor が status を書くまでラグがあるので短く見る。
                    // 落ち着いた後は「クラッシュして再起動した」に気付けば十分なので広げる。
                    val interval = if (elapsed < SETTLE_MILLIS) SETTLE_POLL_MILLIS else STEADY_POLL_MILLIS
                    Thread.sleep(interval)
                    elapsed += interval
                }
            } catch (_: InterruptedException) {
                // stop で割り込まれた = 正常終了。
            }
        }.apply { isDaemon = true; name = "server-notif-refresh" }
        refresher = t
        t.start()
    }

    private fun stopNotificationRefresher() {
        refresher?.interrupt()
        refresher = null
    }

    private fun acquireLocks() {
        // 期限前に自分で取り直し続ける (1.0.180)。1.0.179 までは 8 時間で黙って切れ、
        // 常駐しているのに画面消灯中は CPU が眠っていた。
        wakeLock.acquire()
        // ⚠ **WifiLock は今の Android では画面消灯中の到達性に効かない (0.8.367 に裏取り)。**
        //  - `WIFI_MODE_FULL_HIGH_PERF` は非機能化していて `WIFI_MODE_FULL_LOW_LATENCY` に
        //    読み替えられる。
        //  - その `WIFI_MODE_FULL_LOW_LATENCY` は「AP に接続中」「**画面が点いている**」
        //    「**アプリが前面**」が揃ったときだけ有効 = 常駐サービスの用途では常に無効。
        // ⛔ **だから `WIFI_MODE_FULL_LOW_LATENCY` へ変えても直らない** (むしろ画面 ON + 前面の
        //    ときだけ電力を食う方へ倒れる)。minSdk 29 の古い端末では HIGH_PERF がまだ効く可能性が
        //    あるので握るのはやめないが、**これを到達性の担保として数えない**。
        //    根治は端末側から定期的に喋ること = [TunnelManager.KEEPALIVE_MS]。
        if (wifiLock?.isHeld != true) {
            val wm = applicationContext.getSystemService(WIFI_SERVICE) as? WifiManager
            @Suppress("DEPRECATION")
            wifiLock = wm?.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "z2term:servers-wifi")?.apply {
                setReferenceCounted(false)
                acquire()
            }
        }
    }

    private fun releaseLocks() {
        wakeLock.release()
        wifiLock?.let { if (it.isHeld) it.release() }
        wifiLock = null
    }

    override fun onDestroy() {
        sshPriority.close()
        super.onDestroy()
        stopNotificationRefresher()
        releaseLocks()
        // 起動スレッドがこの後に acquireLocks しても握らないようにする。
        wakeLock.close()
        TunnelManager.stopAll()
        // 常駐が終わった＝ホーム画面ウィジェットの「常駐 N」が古くなるので描き直す。
        StatusWidgetProvider.refresh(this)
    }

    companion object {
        private const val TAG = "ServerDaemonService"
        // v2: IMPORTANCE_MIN へ変更。チャンネルの重要度は作成後に下げられないため、確実に反映させる
        // よう新 ID にする (旧 z2term_servers チャンネルは未使用のまま残るだけ)。
        private const val CHANNEL_ID = "z2term_servers_v2"
        private const val NOTIFICATION_ID = 1002
        /** 止まったサーバーの通知 (1.2.116)。サーバーごとに tag (`server-failed:<id>`) で分ける。 */
        private const val FAILED_CHANNEL_ID = "z2term_server_failed"
        private const val FAILED_NOTIFICATION_ID = 1003

        /** 起動直後、status の書き込みラグに追従するため短い周期で見る時間。 */
        private const val SETTLE_MILLIS = 60_000L
        /** その間の周期 (従来と同じ)。 */
        private const val SETTLE_POLL_MILLIS = 3_000L
        /** 落ち着いた後の周期。常駐中ずっと回るので、ここを詰めると電池に効く。 */
        private const val STEADY_POLL_MILLIS = 30_000L
        const val ACTION_START = "com.zerotoship.z2term.SERVERS_START"
        const val ACTION_STOP = "com.zerotoship.z2term.SERVERS_STOP"
        const val ACTION_RETRY = "com.zerotoship.z2term.SERVERS_RETRY"
        const val EXTRA_SERVER_ID = "server_id"

        /**
         * 常駐が動いていたか (1.0.204)。アプリを入れ替えると Android がプロセスごと終わらせるので、
         * [ACTION_STOP] を通らずに止まったときだけ true が残る。[BootReceiver] が
         * `MY_PACKAGE_REPLACED` で見て、入れ替える前に動いていたなら起こし直す。
         */
        private const val PREFS = "server_daemon"
        private const val KEY_WANTED = "running_when_stopped"
        fun wasRunning(context: Context): Boolean =
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_WANTED, false)
        private fun setWanted(context: Context, value: Boolean) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_WANTED, value).apply()
        }

        fun start(context: Context) {
            val intent = Intent(context, ServerDaemonService::class.java).setAction(ACTION_START)
            context.startForegroundService(intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, ServerDaemonService::class.java).setAction(ACTION_STOP)
            context.startService(intent)
        }
    }
}
