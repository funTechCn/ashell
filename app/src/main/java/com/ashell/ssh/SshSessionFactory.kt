package com.ashell.ssh

import com.ashell.data.SshSession
import com.jcraft.jsch.HostKeyRepository
import com.jcraft.jsch.JSch
import com.jcraft.jsch.Session
import com.jcraft.jsch.UIKeyboardInteractive
import com.jcraft.jsch.UserInfo
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

object SshSessionFactory {
    fun open(
        target: SshSession,
        hostKeyRepository: HostKeyRepository,
        hostKeyPrompt: (String) -> Boolean,
        connectTimeoutMs: Int = 15_000
    ): Session {
        require(target.username.isNotBlank()) { "缺少用户名。请编辑会话补全账号。" }
        require(!target.password.isNullOrEmpty()) { "缺少密码。请编辑会话补全密码。" }

        val jsch = JSch()
        jsch.hostKeyRepository = hostKeyRepository
        val session = jsch.getSession(target.username, target.host, target.port)
        session.setPassword(target.password)
        session.userInfo = object : UserInfo, UIKeyboardInteractive {
            override fun getPassword(): String? = target.password
            override fun promptPassword(message: String?): Boolean = true
            override fun promptPassphrase(message: String?): Boolean = true
            override fun getPassphrase(): String? = null
            override fun promptYesNo(message: String?): Boolean = hostKeyPrompt(message.orEmpty())
            override fun showMessage(message: String?) = Unit

            override fun promptKeyboardInteractive(
                destination: String?,
                name: String?,
                instruction: String?,
                prompt: Array<out String>?,
                echo: BooleanArray?
            ): Array<String>? {
                if (prompt == null) return null
                return Array(prompt.size) { index ->
                    if (echo?.getOrNull(index) == true) "" else target.password
                }
            }
        }
        session.setConfig("StrictHostKeyChecking", "ask")
        session.setConfig("HashKnownHosts", "no")
        session.setConfig("PreferredAuthentications", "password,keyboard-interactive")
        session.setServerAliveInterval(30_000)
        session.setServerAliveCountMax(3)
        try {
            session.connect(connectTimeoutMs)
        } catch (e: Throwable) {
            friendlyError(e, target)?.let { throw IllegalStateException(it, e) }
                ?: throw e
        }
        return session
    }

    fun friendlyError(error: Throwable, target: SshSession): String? {
        val raw = error.message.orEmpty()
        val lower = raw.lowercase()
        return when {
            lower.contains("auth fail") || lower.contains("auth cancel") ->
                "认证失败：账号或密码不正确，或服务器不允许密码登录。"
            lower.contains("unknownhostkey") || lower.contains("reject hostkey") ||
                lower.contains("unknown host key") ->
                "未信任服务器主机密钥，连接已取消。"
            lower.contains("hostkey has been changed") ||
                lower.contains("host key has been changed") ->
                "服务器主机密钥已变化，已拒绝连接。如确认服务器更换了密钥，请先清除本机主机记录。"
            error is UnknownHostException || lower.contains("unknownhost") ->
                "找不到主机 ${target.host}，请检查地址和网络。"
            error is ConnectException || lower.contains("connection refused") ->
                "连接被拒绝：${target.host}:${target.port} 没有可用的 SSH/SFTP 服务。"
            error is SocketTimeoutException || lower.contains("timeout") ||
                lower.contains("timed out") ->
                "连接超时：${target.host}:${target.port} 在 15 秒内没有响应。"
            error is NoRouteToHostException || lower.contains("no route to host") ->
                "网络不可达：无法到达 ${target.host}。"
            lower.contains("algorithm negotiation fail") ->
                "SSH 算法协商失败：服务器与客户端没有共同支持的算法。"
            else -> null
        }
    }
}
