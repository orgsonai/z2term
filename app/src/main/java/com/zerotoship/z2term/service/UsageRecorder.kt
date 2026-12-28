package com.zerotoship.z2term.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.TrafficStats
import android.os.BatteryManager
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import android.system.Os
import android.system.OsConstants
import android.util.Log
import androidx.core.content.ContextCompat
import com.zerotoship.z2term.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import java.time.LocalDate
import java.time.ZoneId

/**
 * 電池と CPU の記録 (1.2.200)。「夜のうちに減っていた」を、後から時間ごとに辿れるようにする。
 *
 * Android の電池の記録は満充電などで消え、一般のアプリからは読めない。ここは自分で残す:
 * 端末の電池の減り・z2term のプロセスごとの CPU 時間・通信・CPU を眠らせなかった時間。
 *
 * ⚠ **記録のために端末を起こさない。** [delay] は端末が眠っている間は進まない時計で待つので、アラームも
 * WakeLock も使わない。眠っていた間の分は、起きた後の 1 回を [UsageLog.split] が時間の割合で分ける。
 *
 * ⚠ 見えるのは z2term と同じ uid のプロセスだけ。アプリ内のページ (WebView) の描画は別の uid で動くので入らない。
 */
object UsageRecorder {

    private const val TAG = "UsageRecorder"

    /** 終わった時間の記録。1 時間 = 1 行。端末からは `~/.z2term/usage.jsonl`。 */
    private const val LOG_REL = ".z2term/usage.jsonl"

    /** 途中の 1 時間。アプリが終わっても失わないように、計測のたびに書き直す。 */
    private const val OPEN_REL = ".z2term/usage-now.json"

    private const val INTERVAL_MS = 5 * 60_000L

    /** 残す時間の数 (90 日)。 */
    private const val KEEP_HOURS = 90 * 24

    /** 表に出すプロセスの数。 */
    const val SHOW_PROCESSES = 12

    private class Mark(
        val real: Long,
        val up: Long,
        val screen: Long,
        val lock: Long,
        val ssh: Long,
        val pct: Int,
        val uah: Long,
        val rx: Long,
        val tx: Long,
        val packets: Long,
        val procs: List<UsageLog.Proc>,
    )

    private var last: Mark? = null
    private var open: List<UsageLog.Hour> = emptyList()
    private var started = false

    /** 時間を足していくだけの時計。何か所から重ねて [begin] しても 1 つ分として数える。 */
    internal class Stopwatch(private val now: () -> Long = SystemClock::elapsedRealtime) {
        private val holders = HashSet<Any>()
        private var since = 0L
        private var sum = 0L

        @Synchronized
        fun begin(who: Any) {
            if (holders.isEmpty()) since = now()
            holders += who
        }

        @Synchronized
        fun end(who: Any) {
            if (holders.remove(who) && holders.isEmpty()) sum += now() - since
        }

        @Synchronized
        fun total(): Long = sum + if (holders.isEmpty()) 0L else now() - since
    }

    private val screenOn = Stopwatch()

    /** z2term が CPU を眠らせない印 (WakeLock) を持っていた時間。[RenewingWakeLock] が動かす。 */
    internal val lockHeld = Stopwatch()

    /** 「スリープ中の SSH 応答速度を優先」が Wi-Fi へ送り続けた時間。[SshPriority] が動かす。 */
    internal val sshPing = Stopwatch()

    fun start(context: Context, scope: CoroutineScope) {
        val app = context.applicationContext
        synchronized(this) {
            if (started) return
            started = true
        }
        if (app.getSystemService(PowerManager::class.java)?.isInteractive == true) screenOn.begin(this)
        ContextCompat.registerReceiver(
            app,
            object : BroadcastReceiver() {
                override fun onReceive(c: Context, i: Intent) {
                    if (i.action == Intent.ACTION_SCREEN_ON) screenOn.begin(UsageRecorder) else screenOn.end(UsageRecorder)
                }
            },
            IntentFilter(Intent.ACTION_SCREEN_ON).apply { addAction(Intent.ACTION_SCREEN_OFF) },
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        scope.launch(Dispatchers.IO) {
            runCatching { load(app) }.onFailure { Log.w(TAG, "load failed: ${it.message}") }
            while (true) {
                runCatching { sample(app) }.onFailure { Log.w(TAG, "sample failed: ${it.message}") }
                delay(INTERVAL_MS)
            }
        }
    }

    private fun file(context: Context, rel: String) = File(File(context.filesDir, "shared_home"), rel)

    @Synchronized
    private fun load(context: Context) {
        file(context, OPEN_REL).takeIf { it.exists() }?.let { open = UsageLog.merge(it.readLines().mapNotNull(UsageLog::parse) + open) }
        val log = file(context, LOG_REL)
        val lines = if (log.exists()) log.readLines() else return
        if (lines.size > KEEP_HOURS + 24 * 7) replace(log, lines.takeLast(KEEP_HOURS))
    }

    private fun replace(file: File, lines: List<String>) {
        file.parentFile?.mkdirs()
        val tmp = File(file.path + ".tmp")
        tmp.writeText(lines.joinToString("") { it + "\n" })
        if (!tmp.renameTo(file)) tmp.delete()
    }

    /** 今の値を読み、前回からの増えた分を記録する。最初の 1 回は基準を置くだけ。 */
    @Synchronized
    private fun sample(context: Context) {
        val now = read(context)
        val before = last
        last = now
        if (before == null) return
        val span = now.real - before.real
        if (span <= 0) return
        val tick = 1000L / Os.sysconf(OsConstants._SC_CLK_TCK).coerceAtLeast(1)
        val pct = (now.pct - before.pct).toLong().takeIf { now.pct >= 0 && before.pct >= 0 } ?: 0L
        val uah = (now.uah - before.uah).takeIf { now.uah > 0 && before.uah > 0 } ?: 0L
        val delta = UsageLog.Delta(
            spanMs = span,
            sleptMs = (span - (now.up - before.up)).coerceAtLeast(0),
            screenMs = now.screen - before.screen,
            lockMs = now.lock - before.lock,
            sshMs = now.ssh - before.ssh,
            dropPct = (-pct).coerceAtLeast(0), gainPct = pct.coerceAtLeast(0),
            dropUah = (-uah).coerceAtLeast(0), gainUah = uah.coerceAtLeast(0),
            rxBytes = (now.rx - before.rx).coerceAtLeast(0),
            txBytes = (now.tx - before.tx).coerceAtLeast(0),
            txPackets = (now.packets - before.packets).coerceAtLeast(0),
            cpu = UsageLog.cpuTicks(before.procs, now.procs).mapValues { it.value * tick },
        )
        val all = UsageLog.merge(open + UsageLog.split(System.currentTimeMillis(), delta))
        val done = all.dropLast(1)
        if (done.isNotEmpty()) {
            val log = file(context, LOG_REL)
            log.parentFile?.mkdirs()
            log.appendText(done.joinToString("") { it.json() + "\n" })
        }
        open = all.takeLast(1)
        replace(file(context, OPEN_REL), open.map { it.json() })
    }

    private fun read(context: Context): Mark {
        val battery = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = battery?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = battery?.getIntExtra(BatteryManager.EXTRA_SCALE, 100)?.coerceAtLeast(1) ?: 100
        val uid = Process.myUid()
        return Mark(
            real = SystemClock.elapsedRealtime(),
            up = SystemClock.uptimeMillis(),
            screen = screenOn.total(), lock = lockHeld.total(), ssh = sshPing.total(),
            pct = if (level < 0) -1 else level * 100 / scale,
            uah = context.getSystemService(BatteryManager::class.java)
                ?.getLongProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER) ?: 0L,
            rx = TrafficStats.getUidRxBytes(uid), tx = TrafficStats.getUidTxBytes(uid),
            packets = TrafficStats.getUidTxPackets(uid),
            procs = processes(),
        )
    }

    private fun processes(): List<UsageLog.Proc> = File("/proc").list().orEmpty()
        .filter { it.first().isDigit() }
        .mapNotNull { pid ->
            // 読んでいる間に終わるものがあるので、読めなければ飛ばす。
            val stat = runCatching { File("/proc/$pid/stat").readText() }.getOrNull() ?: return@mapNotNull null
            val p = UsageLog.parseStat(stat) ?: return@mapNotNull null
            if (p.pid == Process.myPid()) p.copy(name = UsageLog.APP) else p
        }

    /** 記録の全部 (古い順)。今の 1 時間も、たった今までを足して返す。 */
    @Synchronized
    fun hours(context: Context): List<UsageLog.Hour> {
        val app = context.applicationContext
        runCatching { sample(app) }.onFailure { Log.w(TAG, "sample failed: ${it.message}") }
        val log = file(app, LOG_REL)
        val past = if (log.exists()) log.readLines().mapNotNull(UsageLog::parse) else emptyList()
        return UsageLog.merge(past + open)
    }

    /** プロセスの名前を、見せる言葉にする。実行エンジンは、ファイル名 (`libz2k.so`) ではなく呼び名で出す。 */
    fun processLabel(context: Context, name: String): String = when (name) {
        UsageLog.APP -> context.getString(R.string.usage_app)
        UsageLog.OTHER -> context.getString(R.string.usage_other)
        "libz2root.so" -> "z2root"
        "libz2k.so" -> "z2k"
        else -> name
    }

    /** `z2-usage` の中身。引数なし・時間数・`days [日数]`・`YYYY-MM-DD`。 */
    fun command(context: Context, args: List<String>): String {
        val zone = ZoneId.systemDefault()
        val bad = { throw IllegalArgumentException("usage: z2-usage [HOURS] | days [DAYS] | YYYY-MM-DD") }
        val days = args.firstOrNull() == "days"
        val number = args.getOrNull(if (days) 1 else 0)
        val date = if (days || number == null) null else runCatching { LocalDate.parse(number) }.getOrNull()
        val n = when {
            date != null -> 0
            number == null -> if (days) 14 else 24
            else -> number.toIntOrNull()?.takeIf { it in 1..KEEP_HOURS } ?: bad()
        }
        if (args.size > if (days) 2 else 1) bad()
        val all = hours(context)
        val hours = when {
            date != null -> all.filter { UsageLog.dayOf(it.start, zone) == date }
            days -> LocalDate.now(zone).minusDays(n - 1L).let { from -> all.filter { UsageLog.dayOf(it.start, zone) >= from } }
            else -> System.currentTimeMillis().let { now -> all.filter { it.start > now - n * UsageLog.HOUR_MS } }
        }
        val res = context.applicationContext
        if (hours.isEmpty()) return res.getString(R.string.usage_empty)
        val total = hours.map { it.delta }.reduce(UsageLog.Delta::plus)
        return UsageLog.table(
            rows = if (days) UsageLog.byDay(hours, zone) else UsageLog.byHour(hours, zone),
            legend = listOf(
                "batt" to res.getString(R.string.usage_drain),
                "cpu" to res.getString(R.string.usage_cpu),
                "lock" to res.getString(R.string.usage_lock),
                "ssh" to res.getString(R.string.usage_ssh),
                "sleep" to res.getString(R.string.usage_slept),
                "net" to res.getString(R.string.usage_traffic),
            ),
            processes = UsageLog.uses(total.cpu, SHOW_PROCESSES).map { it.copy(name = processLabel(res, it.name)) },
            started = res.getString(R.string.usage_started),
            heading = res.getString(R.string.usage_processes),
        ) + "\n\n" + res.getString(R.string.usage_processes_note)
    }
}
