package com.ashell.adb

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.ashell.BuildConfig
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Reuses one authenticated ADB connection per host:port across the terminal and
 * remote-control shortcut. Connections stay alive for [IDLE_TIMEOUT_MS] after the
 * last use once all UI leases are released, then disconnect automatically.
 */
object AdbConnectionPool {
    const val IDLE_TIMEOUT_MS = 30L * 60 * 1000
    private const val TAG = "AshellAdbPool"

    private class Entry(
        val manager: AshellAdbManager,
        var leases: Int,
        var lastUsed: Long,
        var timeoutAt: Long,
        var pendingClose: Boolean = false
    )

    private class Orphan(val manager: AshellAdbManager, var leases: Int)

    private val entries = ConcurrentHashMap<String, Entry>()
    private val orphans = HashMap<String, Orphan>()
    private val handler = Handler(Looper.getMainLooper())
    private val timeouts = HashMap<String, Runnable>()
    @Volatile private var logContext: Context? = null

    fun key(host: String, port: Int): String = "$host:$port"

    @Synchronized
    fun acquire(host: String, port: Int): AshellAdbManager? {
        val key = key(host, port)
        val entry = entries[key] ?: run {
            trace("acquire miss $key")
            return null
        }
        if (!entry.manager.isConnected || entry.pendingClose) {
            trace("acquire $key stale (connected=${entry.manager.isConnected}, pending=${entry.pendingClose})")
            removeLocked(key, close = false)
            return null
        }
        entry.leases++
        touchLocked(key, entry)
        trace("reuse $key leases=${entry.leases}")
        return entry.manager
    }

    /**
     * Publishes a newly authenticated manager. If another UI already owns a live
     * connection for the same endpoint, the duplicate is closed and the existing
     * manager is returned so existing streams are never silently killed.
     */
    @Synchronized
    fun register(context: Context, host: String, port: Int, manager: AshellAdbManager): AshellAdbManager {
        logContext = context.applicationContext
        val key = key(host, port)
        val existing = entries[key]
        if (existing != null && existing.manager.isConnected && existing.leases > 0 && !existing.pendingClose) {
            runCatching { manager.close() }
            existing.leases++
            touchLocked(key, existing)
            trace("register reused $key leases=${existing.leases}")
            return existing.manager
        }
        val now = System.currentTimeMillis()
        val entry = Entry(manager, leases = 1, lastUsed = now, timeoutAt = now + IDLE_TIMEOUT_MS)
        removeLocked(key, close = false)
        entries[key] = entry
        scheduleLocked(key, entry)
        trace("register $key timeout=${IDLE_TIMEOUT_MS / 60000}min")
        return manager
    }

    /** Called when a UI (terminal or remote) closes: keeps the connection for reuse. */
    @Synchronized
    fun release(host: String, port: Int) {
        val key = key(host, port)
        val entry = entries[key]
        if (entry == null) {
            val orphan = orphans[key]
            if (orphan != null) {
                orphan.leases--
                trace("release orphan $key remaining=${orphan.leases}")
                if (orphan.leases <= 0) {
                    orphans.remove(key)
                    runCatching { orphan.manager.close() }
                }
            }
            return
        }
        entry.leases = (entry.leases - 1).coerceAtLeast(0)
        touchLocked(key, entry)
        trace("release $key leases=${entry.leases}")
        if (entry.leases == 0 && entry.pendingClose) {
            removeLocked(key, close = true)
        }
    }

    @Synchronized
    fun touch(host: String, port: Int) {
        val key = key(host, port)
        val entry = entries[key] ?: return
        touchLocked(key, entry)
    }

    /**
     * Closes and forgets a failed connection. If other UIs still hold leases, the
     * actual close is deferred until the last lease is released.
     */
    @Synchronized
    fun invalidate(host: String, port: Int) {
        val key = key(host, port)
        trace("invalidate $key")
        val entry = entries[key] ?: return
        timeouts.remove(key)?.let { handler.removeCallbacks(it) }
        entries.remove(key)
        entry.pendingClose = true
        if (entry.leases > 0) {
            orphans[key] = Orphan(entry.manager, entry.leases)
            trace("invalidate deferred $key leases=${entry.leases}")
        } else {
            runCatching { entry.manager.close() }
        }
    }

    @Synchronized
    fun closeAll() {
        trace("closeAll")
        val keys = entries.keys.toList()
        keys.forEach { removeLocked(it, close = true) }
        orphans.values.forEach { runCatching { it.manager.close() } }
        orphans.clear()
    }

    private fun touchLocked(key: String, entry: Entry) {
        val now = System.currentTimeMillis()
        entry.lastUsed = now
        entry.timeoutAt = now + IDLE_TIMEOUT_MS
        scheduleLocked(key, entry)
    }

    private fun scheduleLocked(key: String, entry: Entry) {
        timeouts.remove(key)?.let { handler.removeCallbacks(it) }
        val task = Runnable { onTimeout(key) }
        timeouts[key] = task
        val delay = (entry.timeoutAt - System.currentTimeMillis()).coerceAtLeast(0L)
        handler.postDelayed(task, delay)
    }

    @Synchronized
    private fun onTimeout(key: String) {
        timeouts.remove(key)
        val entry = entries[key] ?: return
        val now = System.currentTimeMillis()
        if (entry.leases > 0 || now - entry.lastUsed < IDLE_TIMEOUT_MS) {
            entry.timeoutAt = now + IDLE_TIMEOUT_MS
            scheduleLocked(key, entry)
            return
        }
        removeLocked(key, close = true)
        trace("idle timeout closed $key")
    }

    private fun removeLocked(key: String, close: Boolean) {
        timeouts.remove(key)?.let { handler.removeCallbacks(it) }
        val entry = entries.remove(key) ?: return
        if (close) runCatching { entry.manager.close() }
    }

    fun trace(message: String) {
        if (!BuildConfig.DEBUG) return
        val context = logContext ?: return
        runCatching {
            File(context.filesDir, "adb_pool.log").appendText(
                "${System.currentTimeMillis()} pid=${android.os.Process.myPid()} $message\n"
            )
        }
    }
}
