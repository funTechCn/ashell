package com.ashell.data

/** Connection types supported by the interactive terminal. */
enum class SessionProtocol(val label: String) {
    SSH("SSH"),
    Telnet("Telnet"),
    ADB("ADB"),
    Local("安卓本机")
}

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
    val warnings: List<String> = emptyList(),
    val protocol: SessionProtocol = SessionProtocol.SSH
) {
    val groupLabel: String
        get() = if (groupPath.isEmpty()) "未分组" else groupPath.joinToString(" / ")

    val hasPassword: Boolean
        get() = !password.isNullOrEmpty()

    val endpoint: String
        get() = when (protocol) {
            SessionProtocol.Local -> "本机"
            SessionProtocol.SSH -> if (port == 22) host else "$host:$port"
            SessionProtocol.Telnet -> if (port == 23) host else "$host:$port"
            SessionProtocol.ADB -> if (port == 5555) host else "$host:$port"
        }

    val identity: String
        get() = when (protocol) {
            SessionProtocol.SSH -> if (username.isBlank()) endpoint else "$username@$endpoint"
            SessionProtocol.Telnet -> "telnet://$host:$port"
            SessionProtocol.ADB -> "adb://$host:$port"
            SessionProtocol.Local -> "安卓本机"
        }

    val isUsable: Boolean
        get() = when (protocol) {
            SessionProtocol.SSH -> username.isNotBlank() && hasPassword
            SessionProtocol.Telnet, SessionProtocol.ADB -> host.isNotBlank() && port in 1..65535
            SessionProtocol.Local -> true
        }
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
