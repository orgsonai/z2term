package com.zerotoship.z2term.service

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.PowerManager
import android.os.SystemClock
import android.system.Os
import android.system.OsConstants
import android.util.Log
import java.net.Inet4Address
import kotlinx.coroutines.withTimeoutOrNull
import com.zerotoship.z2term.settings.AppSettings
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** Dropbear forks one child per incoming connection. Never count the listener itself. */
internal class SshPriority(private val context: Context, private val serverLock: RenewingWakeLock) {
    private val scope = CoroutineScope(Dispatchers.IO)
    private val lock = RenewingWakeLock(context, "z2term:ssh-session")
    private val activity = SshActivity(SystemClock::elapsedRealtime)

    fun start() {
        scope.launch {
            AppSettings(context).flow.map { it.sshResponsive }.distinctUntilChanged().collectLatest { enabled ->
                // The wrapper reads the marker on its next start. Never disconnect a live shell.
                runCatching { ServerDaemonManager.updateSshPriority(context, enabled) }
                    .onFailure { Log.w("SshPriority", "Cannot update SSH keepalive", it) }
                if (!enabled) return@collectLatest
                try {
                    while (true) {
                        val asleep = context.getSystemService(PowerManager::class.java)?.isInteractive == false
                        val sessions = if ((asleep || !serverLock.isHeld) && ServerDaemonManager.isRunning) {
                            runCatching { connections() }.getOrDefault(emptyList())
                        } else emptyList()
                        val session = sessions.isNotEmpty()
                        // つないだまま使っていない接続のためには送らない (1.2.201)。CPU は起こしたままなので、
                        // 接続は切れず、次の操作にも気付ける。
                        val inUse = activity.update(sessions)
                        val needed = session && !serverLock.isHeld
                        if (needed && !lock.isHeld) lock.acquire()
                        if (!needed && lock.isHeld) lock.release()
                        if (inUse && asleep) {
                            withTimeoutOrNull(3_000) {
                                try {
                                    keepWifiResponsive()
                                } catch (_: android.system.ErrnoException) {
                                    // ICMP may be unavailable. Keep CPU protection and retry next poll.
                                } catch (_: java.io.IOException) {
                                    // Network lost during the burst.
                                } catch (_: SecurityException) {
                                    // Local network access denied.
                                }
                                delay(3_000)
                            }
                        } else delay(3_000)
                    }
                } finally {
                    lock.release()
                }
            }
        }
    }

    // Bind to this Wi-Fi network so a handover cannot send probes over mobile data.
    private suspend fun keepWifiResponsive() {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return
        val net = cm.activeNetwork ?: return
        val caps = cm.getNetworkCapabilities(net) ?: return
        if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
            !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)) return
        val gateway = cm.getLinkProperties(net)?.routes?.firstOrNull {
            it.isDefaultRoute && it.gateway is Inet4Address && it.gateway?.isSiteLocalAddress == true
        }?.gateway ?: return
        // Linux ping sockets fill in the identifier and checksum. Bound queued replies by
        // closing the socket on each three-second session check.
        val fd = Os.socket(OsConstants.AF_INET, OsConstants.SOCK_DGRAM or OsConstants.SOCK_NONBLOCK,
            OsConstants.IPPROTO_ICMP)
        UsageRecorder.sshPing.begin(this)
        try {
            net.bindSocket(fd)
            val echo = ByteArray(8)
            echo[0] = OsConstants.ICMP_ECHO.toByte()
            var sequence = 0
            while (true) {
                echo[7] = (sequence++).toByte()
                Os.sendto(fd, echo, 0, echo.size, 0, gateway, 0)
                delay(50)
            }
        } finally {
            UsageRecorder.sshPing.end(this)
            Os.close(fd)
        }
    }

    /** 常駐の Dropbear につながっている接続。Dropbear は接続ごとに子を 1 つ作る。 */
    private fun connections(): List<SshActivity.Connection> {
        val listeners = ServerDaemonManager.readStatus(context)
            .filter { it.state == "running" }
            .mapNotNull { it.pid?.toIntOrNull() }
            .filter { runCatching { File("/proc/$it/comm").readText().trim() == "dropbear" }.getOrDefault(false) }
        if (listeners.isEmpty()) return emptyList()
        // 名前の後ろの欄: 0=状態 1=親 4=tty_nr 19=開始時刻
        val stats = File("/proc").list().orEmpty().mapNotNull { name ->
            val pid = name.toIntOrNull() ?: return@mapNotNull null
            val stat = runCatching { File("/proc/$pid/stat").readText() }.getOrNull() ?: return@mapNotNull null
            Triple(pid, stat.substringAfter('(').substringBeforeLast(')'), stat.substringAfterLast(") ").split(' '))
        }.filter { it.third.size > 19 && it.third[0] != "Z" }
        return stats.filter { (_, name, f) -> name == "dropbear" && f[1].toIntOrNull() in listeners }.map { (pid, _, f) ->
            val ttys = stats.filter { it.third[1].toIntOrNull() == pid }
                .mapNotNull { it.third[4].toIntOrNull()?.let(SshActivity::ptsNumber) }.distinct()
            SshActivity.Connection(
                pid, f[19].toLongOrNull() ?: 0L,
                inputs = ttys.associateWith { runCatching { Os.stat("/dev/pts/$it").st_atime }.getOrNull() },
                bytes = if (ttys.isEmpty()) runCatching { transferred(pid) }.getOrNull() else null,
            )
        }
    }

    private fun transferred(pid: Int): Long = File("/proc/$pid/io").readLines()
        .filter { it.startsWith("rchar:") || it.startsWith("wchar:") }
        .sumOf { it.substringAfter(':').trim().toLong() }

    fun close() {
        scope.cancel()
        lock.close()
    }
}
