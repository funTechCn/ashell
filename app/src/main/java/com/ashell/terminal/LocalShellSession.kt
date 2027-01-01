package com.ashell.terminal

import android.os.ParcelFileDescriptor
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream

/** Interactive shell running as the Ashell app user on the Android device itself. */
class LocalShellSession : InteractiveTerminal {
    private var process: Process? = null
    private var pty: ParcelFileDescriptor? = null
    private var input: InputStream? = null
    private var output: OutputStream? = null

    fun connect() {
        // Prefer a real PTY so prompts, line editing and Ctrl+C behave like a
        // normal shell. Fall back to pipes only if the native helper is missing.
        val master = runCatching { LocalPty.open(24, 80) }.getOrDefault(-1)
        if (master >= 0) {
            val descriptor = ParcelFileDescriptor.adoptFd(master)
            pty = descriptor
            input = FileInputStream(descriptor.fileDescriptor)
            output = FileOutputStream(descriptor.fileDescriptor)
            return
        }
        val builder = ProcessBuilder("/system/bin/sh", "-i")
        builder.redirectErrorStream(true)
        builder.environment()["TERM"] = "xterm-256color"
        val p = builder.start()
        process = p
        input = p.inputStream
        output = p.outputStream
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        val source = input ?: return -1
        return source.read(buffer, offset, length)
    }

    override fun write(bytes: ByteArray) {
        val out = output ?: throw java.io.IOException("本地 Shell 尚未启动")
        out.write(bytes)
        out.flush()
    }

    override fun resize(cols: Int, rows: Int) {
        val descriptor = pty ?: return
        runCatching { LocalPty.resize(descriptor.fd, rows, cols) }
    }

    override fun close() {
        runCatching { input?.close() }
        runCatching { output?.close() }
        runCatching { pty?.close() }
        runCatching { process?.destroy() }
        pty = null
        process = null
        input = null
        output = null
    }
}
