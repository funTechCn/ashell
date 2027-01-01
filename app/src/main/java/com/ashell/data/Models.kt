package com.ashell.data

data class SshSession(
    val id: String,
    val name: String,
    val host: String,
    val port: Int,
    val username: String,
    val password: String?,
    val groupPath: List<String>,
    val jumpHost: String? = null,
    val usesKey: Boolean = false,
    val sourceSection: String = "",
    val sourceEntry: String = "",
    val warnings: List<String> = emptyList()
) {
    val groupLabel: String
        get() = if (groupPath.isEmpty()) "未分组" else groupPath.joinToString(" / ")

    val hasPassword: Boolean
        get() = !password.isNullOrEmpty()

    val endpoint: String
        get() = if (port == 22) host else "$host:$port"

    val identity: String
        get() = if (username.isBlank()) endpoint else "$username@$endpoint"

    val isUsable: Boolean
        get() = username.isNotBlank() && hasPassword
}

data class Vault(
    val localSessions: List<SshSession> = emptyList(),
    val mobaSessions: List<SshSession> = emptyList(),
    val importedAt: Long = 0L,
    val sourceName: String = "",
    val importedSshCount: Int = 0,
    val skippedNonSshCount: Int = 0,
    val decryptedPasswordCount: Int = 0,
    val importedWithPasswordCount: Int = 0,
    val importMode: String = "",
    val importWarnings: List<String> = emptyList(),
    val syncConfig: MobaSyncConfig? = null
) {
    val sessions: List<SshSession>
        get() = localSessions + mobaSessions

    val groupCount: Int
        get() = mobaSessions.map { it.groupPath.joinToString("/") }.distinct().size

    val usableCount: Int
        get() = mobaSessions.count { it.isUsable }

    val warningSessionCount: Int
        get() = mobaSessions.count { it.warnings.isNotEmpty() }
}

enum class HostSection { Local, Moba }

/** Configuration for one-tap MobaXterm.ini sync over an SSH session's SFTP channel. */
data class MobaSyncConfig(
    val sessionId: String,
    val remotePath: String,
    val masterPassword: String = "",
    val lastSyncedAt: Long = 0L,
    val lastSummary: String = "",
    val sourceSession: SshSession? = null
) {
    val hasMasterPassword: Boolean
        get() = masterPassword.isNotEmpty()
}

data class ImportResult(
    val vault: Vault,
    val summary: String,
    val portForwards: Map<String, List<PortForward>> = emptyMap()
)

data class SftpEntry(
    val name: String,
    val path: String,
    val isDir: Boolean,
    val isLink: Boolean,
    val size: Long,
    val permissions: String,
    val modified: Long
) {
    val isMobaIni: Boolean
        get() = name.equals("MobaXterm.ini", ignoreCase = true) ||
            name.equals("MobaXterm.v1.ini", ignoreCase = true)
}

class ImportException(message: String) : Exception(message)
