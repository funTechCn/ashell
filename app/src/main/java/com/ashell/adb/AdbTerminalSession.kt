package com.ashell.adb

import android.content.Context
import com.ashell.terminal.InteractiveTerminal
import io.github.muntashirakon.adb.AdbPairingRequiredException
import io.github.muntashirakon.adb.AdbStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.ConnectException
import java.util.concurrent.TimeUnit

/**
 * Interactive ADB shell. Uses the shell v2 PTY protocol (stdin/stdout/stderr
 * framing plus window-size updates) and falls back to the legacy raw shell
 * stream for older adbd versions.
 */
class AdbTerminalSession(context: Context) : InteractiveTerminal {
    private val appContext = context.applicationContext
    private var manager: AshellAdbManager? = null
    private var stream: AdbStream? = null
    private var input: InputStream? = null
    private var output: OutputStream? = null
    private var shellV2 = false
    private var closedByExit = false
    private val outputLock = Any()
    private val pending = ByteArrayOutputStream()
    private val protocolBuffer = ByteArrayOutputStream()
    private var cols = 0
    private var rows = 0
    private var endpointHost = ""
    private var endpointPort = 0

    fun connect(
        host: String,
        port: Int,
        onStatus: (String) -> Unit = {},
        cancelled: () -> Boolean = { false }
    ) {
        endpointHost = host
        endpointPort = port
        try {
            AdbRuntime.ensureProviders()
            val pooled = AdbConnectionPool.acquire(host, port)
            val m: AshellAdbManager
            if (pooled != null) {
                manager = pooled
                m = pooled
            } else {
                val created = AshellAdbManager(appContext)
                created.setTimeout(5, TimeUnit.SECONDS)
                manager = created
                m = created
            }
            val connected = try {
                m.connect(host, port)
            } catch (e: AdbPairingRequiredException) {
                invalidate()
                throw e
            }
            if (!connected && !m.isConnected) {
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
            onStatus("正在打开交互式 Shell…")
            val opened = try {
                active.openStream("shell,v2,pty,TERM=xterm-256color:") to true
            } catch (e: ConnectException) {
                // adbd before shell protocol v2 only understands the legacy service.
                active.openStream("shell:") to false
            }
            val s = opened.first
            shellV2 = opened.second
            stream = s
            input = s.openInputStream()
            output = s.openOutputStream()
        } catch (e: AdbPairingRequiredException) {
            throw e
        } catch (e: Throwable) {
            invalidate()
            throw e
        }
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        val source = input ?: throw IOException("ADB 尚未连接")
        while (pending.size() == 0) {
            if (closedByExit) return -1
            val raw = ByteArray(8192)
            val count = source.read(raw)
            if (count < 0) return -1
            if (count == 0) continue
            if (shellV2) processV2(raw, count) else pending.write(raw, 0, count)
        }
        val data = pending.toByteArray()
        val copied = minOf(length, data.size)
        System.arraycopy(data, 0, buffer, offset, copied)
        pending.reset()
        if (copied < data.size) pending.write(data, copied, data.size - copied)
        return copied
    }

    private fun processV2(raw: ByteArray, count: Int) {
        protocolBuffer.write(raw, 0, count)
        while (true) {
            val bytes = protocolBuffer.toByteArray()
            if (bytes.size < HEADER_SIZE) return
            val packetLength = (bytes[1].toInt() and 0xFF) or
                ((bytes[2].toInt() and 0xFF) shl 8) or
                ((bytes[3].toInt() and 0xFF) shl 16) or
                ((bytes[4].toInt() and 0xFF) shl 24)
            if (packetLength < 0 || bytes.size < HEADER_SIZE + packetLength) return
            val id = bytes[0].toInt() and 0xFF
            if (id == SHELL_STDOUT || id == SHELL_STDERR) {
                pending.write(bytes, HEADER_SIZE, packetLength)
            } else if (id == SHELL_EXIT) {
                closedByExit = true
            }
            protocolBuffer.reset()
            val remaining = bytes.size - HEADER_SIZE - packetLength
            if (remaining > 0) {
                protocolBuffer.write(bytes, HEADER_SIZE + packetLength, remaining)
            }
        }
    }

    override fun write(bytes: ByteArray) {
        val out = output ?: throw IOException("ADB 尚未连接")
        synchronized(outputLock) {
            if (shellV2) {
                out.write(v2Packet(SHELL_STDIN, bytes))
            } else {
                out.write(bytes)
            }
            out.flush()
        }
    }

    override fun resize(cols: Int, rows: Int) {
        this.cols = cols
        this.rows = rows
        if (!shellV2 || cols <= 0 || rows <= 0) return
        val out = output ?: return
        runCatching {
            synchronized(outputLock) {
                out.write(v2Packet(SHELL_WINDOW_SIZE, "${rows}x${cols},0x0".toByteArray(Charsets.US_ASCII)))
                out.flush()
            }
        }
    }

    private fun v2Packet(id: Int, payload: ByteArray): ByteArray {
        val packet = ByteArray(HEADER_SIZE + payload.size)
        packet[0] = id.toByte()
        packet[1] = (payload.size and 0xFF).toByte()
        packet[2] = ((payload.size shr 8) and 0xFF).toByte()
        packet[3] = ((payload.size shr 16) and 0xFF).toByte()
        packet[4] = ((payload.size shr 24) and 0xFF).toByte()
        System.arraycopy(payload, 0, packet, HEADER_SIZE, payload.size)
        return packet
    }

    override fun close() {
        runCatching { stream?.close() }
        stream = null
        input = null
        output = null
        if (endpointHost.isNotBlank()) AdbConnectionPool.release(endpointHost, endpointPort)
        manager = null
    }

    private fun invalidate() {
        if (endpointHost.isNotBlank()) AdbConnectionPool.invalidate(endpointHost, endpointPort)
        close()
    }

    private companion object {
        const val HEADER_SIZE = 5
        const val SHELL_STDIN = 0
        const val SHELL_STDOUT = 1
        const val SHELL_STDERR = 2
        const val SHELL_EXIT = 3
        const val SHELL_WINDOW_SIZE = 5
    }
}
