package com.ashell.adb

import android.content.Context
import io.github.muntashirakon.adb.AdbPairingRequiredException
import io.github.muntashirakon.adb.AdbStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.TimeUnit

/**
 * Persistent ADB shell channel used by the circular remote-control shortcut.
 * Keeps one authenticated connection and sends `input keyevent` / `input text`.
 */
class AdbRemoteController(context: Context) {
    private val appContext = context.applicationContext
    @Volatile private var manager: AshellAdbManager? = null
    @Volatile private var stream: AdbStream? = null
    @Volatile private var output: OutputStream? = null
    @Volatile private var reader: Thread? = null
    private var endpointHost = ""
    private var endpointPort = 0
    private val writeLock = Any()

    fun isConnected(): Boolean = manager?.isConnected == true && stream?.isClosed == false

    suspend fun connect(
        host: String,
        port: Int,
        onStatus: (String) -> Unit = {},
        cancelled: () -> Boolean = { false }
    ): Unit = withContext(Dispatchers.IO) {
        try {
            disconnect()
            endpointHost = host
            endpointPort = port
            val pooled = AdbConnectionPool.acquire(host, port)
            AdbConnectionPool.trace("remote connect $host:$port pooled=${pooled != null}")
            val m: AshellAdbManager
            if (pooled != null) {
                onStatus("复用已连接的 ADB 会话…")
                manager = pooled
                m = pooled
            } else {
                AdbRuntime.ensureProviders()
                Socket().use { probe -> probe.connect(InetSocketAddress(host, port), 3000) }
                val created = AshellAdbManager(appContext)
                created.setTimeout(5, TimeUnit.SECONDS)
                manager = created
                m = created
            }
            val ok = try {
                m.connect(host, port)
            } catch (e: AdbPairingRequiredException) {
                invalidate()
                throw e
            }
            if (!ok && !m.isConnected) {
                onStatus("等待目标设备确认 USB 调试授权…")
                val deadline = System.currentTimeMillis() + 60_000
                while (!m.isConnected && System.currentTimeMillis() < deadline) {
                    if (cancelled()) {
                        invalidate()
                        throw IOException("连接已取消")
                    }
                    Thread.sleep(250)
                }
                if (!m.isConnected) {
                    invalidate()
                    throw IOException("等待目标设备授权超时：请在目标设备上允许 USB 调试后重试")
                }
            }
            if (cancelled()) {
                invalidate()
                throw IOException("连接已取消")
            }
            val active = if (pooled == null) {
                AdbConnectionPool.register(appContext, host, port, m)
            } else {
                pooled
            }
            manager = active
            onStatus("正在打开 ADB Shell…")
            val s = active.openStream("shell:")
            val out = s.openOutputStream()
            stream = s
            output = out
            reader = Thread({
                try {
                    val input = s.openInputStream()
                    val buffer = ByteArray(4096)
                    while (!Thread.currentThread().isInterrupted) {
                        if (input.read(buffer) < 0) break
                    }
                } catch (_: Exception) {
                }
            }, "ashell-adb-remote-reader").apply {
                isDaemon = true
                start()
            }
        } catch (e: CancellationException) {
            invalidate()
            throw e
        } catch (e: Throwable) {
            invalidate()
            throw e
        }
    }

    suspend fun keyevent(code: Int): Result<Unit> {
        val command = "input keyevent $code"
        return send("runcon u:r:shell:s0 $command 2>/dev/null || $command\n")
    }

    suspend fun sendText(text: String): Result<Unit> {
        val command = AdbInputText.command(text) ?: return Result.success(Unit)
        return send("runcon u:r:shell:s0 $command 2>/dev/null || $command\n")
    }

    private suspend fun send(command: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val out = output ?: throw IOException("ADB 遥控尚未连接")
            synchronized(writeLock) {
                out.write(command.toByteArray(Charsets.UTF_8))
                out.flush()
            }
            if (endpointHost.isNotBlank()) AdbConnectionPool.touch(endpointHost, endpointPort)
        }
    }

    /** Releases this UI's lease while keeping the authenticated connection for reuse. */
    fun disconnect() {
        reader?.interrupt()
        reader = null
        runCatching { stream?.close() }
        stream = null
        output = null
        if (endpointHost.isNotBlank()) AdbConnectionPool.release(endpointHost, endpointPort)
        manager = null
    }

    private fun invalidate() {
        if (endpointHost.isNotBlank()) AdbConnectionPool.invalidate(endpointHost, endpointPort)
        disconnect()
    }

    companion object {
        const val KEY_BACK = 4
        const val KEY_HOME = 3
        const val KEY_UP = 19
        const val KEY_DOWN = 20
        const val KEY_LEFT = 21
        const val KEY_RIGHT = 22
        const val KEY_OK = 23
        const val KEY_ENTER = 66
    }
}
