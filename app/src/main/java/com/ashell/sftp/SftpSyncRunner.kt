package com.ashell.sftp

import com.ashell.data.ImportResult
import com.ashell.data.MobaImporter
import com.ashell.data.Vault
import com.ashell.ssh.KnownHostsStore
import kotlinx.coroutines.withContext

/** Reads MobaXterm.ini over SFTP using a configured SSH session and imports it. */
class SftpSyncRunner(private val knownHosts: KnownHostsStore) {
    suspend fun sync(
        vault: Vault,
        hostKeyPrompt: suspend (String) -> Boolean
    ): Result<ImportResult> = withContext(SftpDispatchers.sftp) {
        runCatching {
            val config = vault.syncConfig
                ?: throw IllegalStateException("还没有配置 SFTP 同步源。")
            val target = vault.sessions.firstOrNull { it.id == config.sessionId }
                ?: config.sourceSession
                ?: throw IllegalStateException("同步源会话已不存在，请重新选择 SSH 会话。")
            if (!target.isUsable) {
                throw IllegalStateException("同步源会话缺少账号或密码，请先在编辑中补全。")
            }
            if (config.remotePath.isBlank()) {
                throw IllegalStateException("请填写远端 MobaXterm.ini 路径或所在目录。")
            }

            SftpClient(target, knownHosts, { message ->
                kotlinx.coroutines.runBlocking { hostKeyPrompt(message) }
            }).use { client ->
                val rawPath = SftpPaths.normalize(config.remotePath, client.cwd, client.home)
                val entry = client.stat(rawPath)
                    ?: throw IllegalStateException("远端找不到：$rawPath")
                val filePath = if (entry.isDir) {
                    SftpPaths.joinRemote(rawPath, "MobaXterm.ini")
                } else {
                    rawPath
                }
                val bytes = try {
                    client.readFile(filePath)
                } catch (e: Exception) {
                    throw IllegalStateException("读取远端配置失败：$filePath（${e.message ?: "未知错误"}）", e)
                }
                val imported = MobaImporter.import(
                    bytes = bytes,
                    masterPassword = config.masterPassword,
                    sourceName = "SFTP ${target.name} · ${SftpPaths.name(filePath)}"
                )
                val updatedConfig = config.copy(
                    lastSyncedAt = System.currentTimeMillis(),
                    lastSummary = imported.summary
                )
                imported.copy(vault = imported.vault.copy(syncConfig = updatedConfig))
            }
        }
    }

    /** Finds likely MobaXterm.ini files under a directory on the remote host. */
    fun findCandidates(client: SftpClient): List<String> {
        val found = mutableListOf<String>()
        for (candidate in SftpPaths.candidateIniPaths(client.cwd, client.home)) {
            val entry = runCatching { client.stat(candidate) }.getOrNull() ?: continue
            val path = if (entry.isDir) SftpPaths.joinRemote(candidate, "MobaXterm.ini") else candidate
            if (runCatching { client.stat(path) }.getOrNull()?.isDir == false) {
                found += path
            }
        }
        return found.distinct()
    }
}
