package com.zerotoship.z2term.service

import android.content.Context
import android.util.Log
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
                        // Normal server mode already holds the CPU awake.
                        val needed = !serverLock.isHeld && ServerDaemonManager.isRunning &&
                            runCatching { connected() }.getOrDefault(false)
                        if (needed && !lock.isHeld) lock.acquire()
                        if (!needed && lock.isHeld) lock.release()
                        delay(3_000)
                    }
                } finally {
                    lock.release()
                }
            }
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
