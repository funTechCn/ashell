package com.ashell.ssh

import com.ashell.data.SessionHistoryStore
import com.ashell.data.SshSession
import com.ashell.sftp.HistoryTools
import com.ashell.sftp.SftpClient
import com.ashell.sftp.SftpDispatchers
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

object SessionHistorySync {
    /** Merges remote shell history into the session's local deduplicated command file. */
    suspend fun sync(
        target: SshSession,
        knownHosts: KnownHostsStore,
        store: SessionHistoryStore,
        hostKeyPrompt: suspend (String) -> Boolean
    ): Result<Int> = withContext(SftpDispatchers.sftp) {
        runCatching {
            val remote = SftpClient(target, knownHosts, { message ->
                kotlinx.coroutines.runBlocking { hostKeyPrompt(message) }
            }).use { client ->
                HistoryTools.collect(client)
            }
            store.appendRemote(target.id, remote.items)
            remote.items.size
        }
    }
}
