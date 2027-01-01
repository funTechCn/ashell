package com.ashell.shortcut

import com.ashell.data.SshSession
import com.ashell.data.SessionProtocol
import com.ashell.ssh.KnownHostsStore
import com.jcraft.jsch.ChannelExec
import com.jcraft.jsch.JSch
import com.jcraft.jsch.JSchException
import com.jcraft.jsch.Session
import com.jcraft.jsch.UIKeyboardInteractive
import com.jcraft.jsch.UserInfo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.Executors

object ShortcutDispatchers {
    val exec: CoroutineDispatcher = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "ashell-shortcut-exec").apply { isDaemon = true }
    }.asCoroutineDispatcher()
}

data class ShellExecOutput(
    val exitCode: Int?,
    val stdout: String,
    val stderr: String
) {
    val success: Boolean get() = exitCode == null || exitCode == 0
    val combinedOutput: String
        get() = buildString {
            if (stdout.isNotEmpty()) append(stdout)
            if (stderr.isNotEmpty()) {
                if (isNotEmpty() && !endsWith("\n")) append('\n')
                append(stderr)
            }
        }
}

data class ShortcutRunResult(
    val shortcutId: String,
    val shortcutName: String,
    val sessionName: String,
    val command: String,
    val exitCode: Int?,
    val stdout: String,
    val stderr: String,
    val error: String?,
    val durationMs: Long
) {
    val success: Boolean get() = error == null && (exitCode == null || exitCode == 0)

    val output: String
        get() = buildString {
            if (stdout.isNotEmpty()) append(stdout)
            if (stderr.isNotEmpty()) {
                if (isNotEmpty() && !endsWith("\n")) append('\n')
                append(stderr)
            }
            if (isNotEmpty() && !endsWith("\n")) append('\n')
            if (error != null) append(error)
        }.trimEnd()
}

/**
 * Executes one non-interactive shell command over a fresh SSH connection using the saved
 * session's credentials and the shared host-key store. No interactive PTY is allocated.
 */
class ShellShortcutRunner(private val knownHosts: KnownHostsStore) {

    suspend fun execute(
        target: SshSession,
        command: String,
        onHostKeyPrompt: suspend (String) -> Boolean
    ): ShellExecOutput = withContext(ShortcutDispatchers.exec) {
        if (target.protocol != SessionProtocol.SSH) {
            throw IllegalStateException("快捷指令仅支持 SSH 会话。")
        }
        if (target.username.isBlank()) throw IllegalStateException("目标会话缺少用户名，请先编辑该 SSH 主机。")
        if (target.password.isNullOrEmpty()) throw IllegalStateException("目标会话没有已保存的 SSH 密码，请先补全。")
        if (command.isBlank()) throw IllegalStateException("命令为空。")

        val jsch = JSch()
        jsch.hostKeyRepository = knownHosts
        var ssh: Session? = null
        var channel: ChannelExec? = null
        try {
            val session = jsch.getSession(target.username, target.host, target.port)
            session.setPassword(target.password)
            session.userInfo = ShortcutUserInfo(target.password) { message ->
                runBlocking { onHostKeyPrompt(message) }
            }
            session.setConfig("StrictHostKeyChecking", "ask")
            session.setConfig("HashKnownHosts", "no")
            session.setConfig("PreferredAuthentications", "password,keyboard-interactive")
            session.setServerAliveInterval(15_000)
            session.setServerAliveCountMax(2)
            ssh = session
            session.connect(15_000)

            val ch = session.openChannel("exec") as ChannelExec
            channel = ch
            ch.setCommand(command)
            ch.setInputStream(null)
            val stderr = ByteArrayOutputStream()
            ch.setErrStream(stderr)
            // Streams must be obtained before connect() for JSch's piped channel streams.
            val stdoutStream = ch.inputStream
            ch.connect(15_000)

            val stdout = ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            val deadline = System.currentTimeMillis() + COMMAND_TIMEOUT_MS
            var lastDataAt = System.currentTimeMillis()
            while (true) {
                var progressed = false
                val available = runCatching { stdoutStream.available() }.getOrDefault(0)
                if (available > 0) {
                    val count = stdoutStream.read(buffer, 0, minOf(buffer.size, available))
                    if (count > 0) {
                        writeCapped(stdout, buffer, count)
                        progressed = true
                    }
                }
                if (ch.isClosed && stdoutStream.available() == 0) break
                val now = System.currentTimeMillis()
                if (progressed) lastDataAt = now
                if (now > deadline || now - lastDataAt > IDLE_TIMEOUT_MS) {
                    throw IllegalStateException(
                        if (now > deadline) "命令执行超时（${COMMAND_TIMEOUT_MS / 1000} 秒）"
                        else "命令长时间无输出，已取消"
                    )
                }
                Thread.sleep(40)
            }
            // Drain any last bytes that arrived just before the channel closed.
            val remaining = runCatching { stdoutStream.available() }.getOrDefault(0)
            if (remaining > 0) {
                val count = stdoutStream.read(buffer, 0, minOf(buffer.size, remaining))
                if (count > 0) writeCapped(stdout, buffer, count)
            }
            val status = ch.exitStatus
            ch.disconnect()
            ShellExecOutput(
                exitCode = status.takeIf { it >= 0 },
                stdout = cleanOutput(stdout.toByteArray()),
                stderr = cleanOutput(stderr.toByteArray())
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            if (e is JSchException || e is java.net.SocketException) {
                throw IllegalStateException(friendlyError(e, target), e)
            }
            throw e
        } finally {
            runCatching { channel?.disconnect() }
            runCatching { ssh?.disconnect() }
        }
    }

    private fun writeCapped(output: ByteArrayOutputStream, buffer: ByteArray, count: Int) {
        val room = MAX_OUTPUT_BYTES - output.size()
        if (room > 0) output.write(buffer, 0, minOf(count, room))
    }

    private fun friendlyError(error: Throwable, target: SshSession): String {
        val raw = error.message.orEmpty()
        val lower = raw.lowercase()
        return when {
            lower.contains("auth fail") || lower.contains("auth cancel") ->
                "认证失败：目标主机的账号或密码不正确，请检查该 SSH 主机配置。"
            lower.contains("unknownhostkey") || lower.contains("reject hostkey") ||
                lower.contains("unknown host key") -> "未信任目标服务器的主机密钥，已取消执行。"
            lower.contains("hostkey has been changed") || lower.contains("host key has been changed") ->
                "服务器主机密钥已变化，已拒绝连接。"
            error is UnknownHostException || lower.contains("unknownhost") ->
                "找不到主机 ${target.host}，请检查网络。"
            error is ConnectException || lower.contains("connection refused") ->
                "连接被拒绝：${target.host}:${target.port} 没有可用的 SSH 服务。"
            error is SocketTimeoutException || lower.contains("timeout") || lower.contains("timed out") ->
                "连接 ${target.host}:${target.port} 超时（15 秒）。"
            error is NoRouteToHostException || lower.contains("no route to host") ->
                "网络不可达：无法到达 ${target.host}。"
            lower.contains("connection is closed") -> "SSH 连接被服务器关闭。"
            lower.contains("algorithm negotiation fail") -> "SSH 算法协商失败。"
            raw.isNotBlank() -> "SSH 执行失败：${raw.take(220)}"
            else -> "SSH 执行失败：${error.javaClass.simpleName}"
        }
    }

    companion object {
        const val MAX_OUTPUT_BYTES = 128 * 1024
        const val COMMAND_TIMEOUT_MS = 60_000L
        const val IDLE_TIMEOUT_MS = 20_000L
        private val ANSI = Regex("\u001B\\[[0-9;?]*[ -/]*[@-~]")
        private val OSC = Regex("\u001B\\][^\u0007]*(?:\u0007|\u001B\\\\)")

        /** Strips terminal colour/escape sequences and normalizes CRLF for readable output. */
        fun cleanOutput(bytes: ByteArray): String {
            var text = String(bytes, Charsets.UTF_8)
            text = text.replace("\u0000", "")
            text = OSC.replace(text, "")
            text = ANSI.replace(text, "")
            // Remove remaining control chars except newline and tab.
            text = text.filter { it == '\n' || it == '\t' || it.code >= 32 }
            text = text.replace("\r\n", "\n").replace('\r', '\n')
            return text.trimEnd()
        }
    }
}

private class ShortcutUserInfo(
    private val password: String,
    private val hostKeyPrompt: (String) -> Boolean
) : UserInfo, UIKeyboardInteractive {
    override fun getPassword(): String? = password
    override fun promptPassword(message: String?): Boolean = true
    override fun promptPassphrase(message: String?): Boolean = true
    override fun getPassphrase(): String? = null
    override fun promptYesNo(message: String?): Boolean = hostKeyPrompt(message.orEmpty())
    override fun showMessage(message: String?) {
        // Intentionally not logged.
    }

    override fun promptKeyboardInteractive(
        destination: String?,
        name: String?,
        instruction: String?,
        prompt: Array<out String>?,
        echo: BooleanArray?
    ): Array<String>? {
        if (prompt == null) return null
        return Array(prompt.size) { index ->
            if (echo?.getOrNull(index) == true) "" else password
        }
    }
}
