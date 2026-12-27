package com.zerotoship.z2term.service

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.PowerManager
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
                        val session = (asleep || !serverLock.isHeld) && ServerDaemonManager.isRunning &&
                            runCatching { connected() }.getOrDefault(false)
                        val needed = session && !serverLock.isHeld
                        if (needed && !lock.isHeld) lock.acquire()
                        if (!needed && lock.isHeld) lock.release()
                        if (session && asleep) {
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

    private fun connected(): Boolean {
        val listeners = ServerDaemonManager.readStatus(context)
            .filter { it.state == "running" }
            .mapNotNull { it.pid?.toIntOrNull() }
            .filter { runCatching { File("/proc/$it/comm").readText().trim() == "dropbear" }.getOrDefault(false) }
        if (listeners.isEmpty()) return false
        return File("/proc").list().orEmpty().any { pid ->
            if (pid.toIntOrNull() == null) return@any false
            val stat = runCatching { File("/proc/$pid/stat").readText() }.getOrNull() ?: return@any false
            if (!stat.startsWith("$pid (dropbear) ")) return@any false
            val fields = stat.substringAfter(") ").split(' ', limit = 3)
            val parent = fields.getOrNull(1)?.toIntOrNull() ?: return@any false
            fields[0] != "Z" && parent in listeners
        }
    }

    fun close() {
        scope.cancel()
        lock.close()
    }
}
