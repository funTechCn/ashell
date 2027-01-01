package com.ashell.sftp

import com.ashell.data.SftpEntry
import com.ashell.data.SshSession
import com.ashell.ssh.KnownHostsStore
import com.ashell.ssh.SshSessionFactory
import com.jcraft.jsch.ChannelExec
import com.jcraft.jsch.ChannelSftp
import com.jcraft.jsch.SftpException
import com.jcraft.jsch.Session
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.Vector
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit

/**
 * One short-lived SFTP/EXEC connection backed by the same host-key store as SSH.
 * Call [close] in a finally block; alternatively use [use].
 */
class SftpClient(
    target: SshSession,
    knownHosts: KnownHostsStore,
    hostKeyPrompt: (String) -> Boolean,
    connectTimeoutMs: Int = 15_000
) : AutoCloseable {
    private val ssh: Session = SshSessionFactory.open(
        target,
        knownHosts,
        hostKeyPrompt,
        connectTimeoutMs
    )
    private val channel = ssh.openChannel("sftp") as ChannelSftp
    val home: String
    val cwd: String

    init {
        try {
            channel.connect(10_000)
            home = runCatching { channel.home }.getOrDefault("/")
            cwd = runCatching { channel.pwd() }.getOrDefault(home)
        } catch (e: Throwable) {
            close()
            throw e
        }
    }

    fun list(path: String): List<SftpEntry> {
        @Suppress("UNCHECKED_CAST")
        val raw = channel.ls(SftpPaths.normalize(path, cwd, home)) as Vector<ChannelSftp.LsEntry>
        return raw.mapNotNull { entry ->
            val name = entry.filename
            if (name == "." || name == "..") return@mapNotNull null
            val attrs = entry.attrs
            val fullPath = SftpPaths.joinRemote(SftpPaths.normalize(path, cwd, home), name)
            SftpEntry(
                name = name,
                path = fullPath,
                isDir = attrs.isDir,
                isLink = attrs.isLink,
                size = if (attrs.isDir) 0L else attrs.size,
                permissions = attrs.permissionsString,
                modified = attrs.mTime.toLong() * 1000L
            )
        }.sortedWith(
            compareBy<SftpEntry> { !it.isDir }.thenBy { it.name.lowercase() }
        )
    }

    fun stat(path: String): SftpEntry? {
        val clean = SftpPaths.normalize(path, cwd, home)
        return try {
            val attrs = channel.stat(clean)
            SftpEntry(
                name = SftpPaths.name(clean),
                path = clean,
                isDir = attrs.isDir,
                isLink = attrs.isLink,
                size = if (attrs.isDir) 0L else attrs.size,
                permissions = attrs.permissionsString,
                modified = attrs.mTime.toLong() * 1000L
            )
        } catch (_: SftpException) {
            null
        }
    }

    fun readFile(path: String, maxBytes: Long = 25L * 1024 * 1024): ByteArray {
        val clean = SftpPaths.normalize(path, cwd, home)
        val info = stat(clean) ?: throw SftpException(
            2, // SSH_FX_NO_SUCH_FILE
            "远端文件不存在：$clean"
        )
        if (info.isDir) throw IllegalArgumentException("这是一个目录，不能作为文件读取：$clean")
        if (info.size > maxBytes) {
            throw IllegalArgumentException(
                "文件过大（${formatBytes(info.size)}），超过 ${formatBytes(maxBytes)} 上限。"
            )
        }
        val input = channel.get(clean)
        return input.use { stream ->
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            var total = 0L
            while (true) {
                val count = stream.read(buffer)
                if (count < 0) break
                total += count
                if (total > maxBytes) {
                    throw IllegalArgumentException("文件内容超过 ${formatBytes(maxBytes)} 上限。")
                }
                output.write(buffer, 0, count)
            }
            output.toByteArray()
        }
    }

    fun writeFile(path: String, data: ByteArray) {
        val clean = SftpPaths.normalize(path, cwd, home)
        channel.put(ByteArrayInputStream(data), clean)
    }

    fun mkdir(path: String) {
        channel.mkdir(SftpPaths.normalize(path, cwd, home))
    }

    fun delete(path: String) {
        val clean = SftpPaths.normalize(path, cwd, home)
        val entry = stat(clean) ?: return
        if (entry.isDir) channel.rmdir(clean) else channel.rm(clean)
    }

    fun rename(from: String, to: String) {
        channel.rename(
            SftpPaths.normalize(from, cwd, home),
            SftpPaths.normalize(to, cwd, home)
        )
    }

    /** Runs a shell command over an exec channel, returning combined stdout/stderr. */
    fun exec(command: String, timeoutMs: Int = 8_000): String {
        val exec = ssh.openChannel("exec") as ChannelExec
        exec.setCommand(command)
        val input = exec.inputStream
        val error = exec.errStream
        val task = FutureTask {
            val stdout = readAll(input, 512 * 1024)
            val stderr = readAll(error, 128 * 1024)
            stdout.ifBlank { stderr }
        }
        val reader = Thread(task, "ashell-exec-reader").apply { isDaemon = true }
        try {
            exec.connect(timeoutMs)
            reader.start()
            return try {
                task.get(timeoutMs.toLong(), TimeUnit.MILLISECONDS)
            } catch (_: Exception) {
                // Server did not close the exec channel; disconnecting unblocks the reader.
                throw java.io.IOException("远端命令执行超时（${timeoutMs / 1000} 秒）")
            }
        } finally {
            try {
                exec.disconnect()
            } catch (_: Exception) {
            }
        }
    }

    private fun readAll(
        input: java.io.InputStream,
        maxBytes: Int
    ): String {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(4096)
        var total = 0
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            total += count
            if (total > maxBytes) {
                out.write(buffer, 0, minOf(count, maxBytes - (total - count)))
                break
            }
            out.write(buffer, 0, count)
        }
        return String(out.toByteArray(), Charsets.UTF_8)
    }

    override fun close() {
        try {
            channel.disconnect()
        } catch (_: Exception) {
        }
        try {
            ssh.disconnect()
        } catch (_: Exception) {
        }
    }
}

fun formatBytes(value: Long): String = when {
    value < 1024 -> "$value B"
    value < 1024 * 1024 -> "%.1f KB".format(value / 1024.0)
    value < 1024L * 1024 * 1024 -> "%.1f MB".format(value / (1024.0 * 1024))
    else -> "%.2f GB".format(value / (1024.0 * 1024 * 1024))
}
