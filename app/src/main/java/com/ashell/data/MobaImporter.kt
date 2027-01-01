package com.ashell.data

import java.security.MessageDigest
import java.util.Locale

object MobaImporter {
    private const val SSH_PREFIX = "#109#"
    private val CREDENTIAL_REFERENCE = Regex("^\\[(.+)]$")

    private data class Credential(
        val username: String,
        val password: String?
    )

    fun import(
        bytes: ByteArray,
        masterPassword: String?,
        sourceName: String,
        now: Long = System.currentTimeMillis()
    ): ImportResult = importDocument(MobaIniParser.parse(bytes), masterPassword, sourceName, now)

    fun importDocument(
        document: MobaIniDocument,
        masterPassword: String?,
        sourceName: String,
        now: Long = System.currentTimeMillis()
    ): ImportResult {
        // Try the exact master first, then a whitespace-trimmed variant (copy/paste or IME
        // trailing spaces are a common cause of "wrong master password" on mobile).
        val masterCandidates = listOfNotNull(masterPassword, masterPassword?.trim())
            .filter { it.isNotEmpty() }
            .distinct()
        if (masterCandidates.isEmpty()) {
            throw ImportException("必须输入 MobaXterm 主密码才能导入配置。")
        }
        val rawCredentials = document.section("Credentials")?.entries.orEmpty()
        val rawPasswords = document.section("Passwords")?.entries.orEmpty()

        // Only accept a decryption scheme when it explains (almost) every encrypted entry.
        // A wrong master password can occasionally make one random block look printable;
        // requiring 95% prevents silently importing wrong passwords for most sessions.
        val credentialItems = rawCredentials.mapNotNull { (name, raw) ->
            val colon = raw.indexOf(':')
            if (colon <= 0) return@mapNotNull null
            val cipher = raw.substring(colon + 1).trim()
            if (cipher.isEmpty()) return@mapNotNull null
            Triple(name, raw.substring(0, colon), cipher)
        }
        val passwordItems = rawPasswords.map { (key, value) -> key to value.trim() }
            .filter { it.second.isNotEmpty() }
        val totalEncrypted = credentialItems.size + passwordItems.size
        val requiredDecrypted = if (totalEncrypted == 0) 0 else (totalEncrypted * 95 + 99) / 100
        val hasMasterLookingEntries =
            credentialItems.any { it.third.contains('=') } || passwordItems.any { it.second.contains('=') }

        var masterCredentialValues = HashMap<String, String?>()
        var masterPasswordValues = LinkedHashMap<String, String>()
        var masterSuccesses = 0
        for (candidate in masterCandidates) {
            val credentialResults = HashMap<String, String?>()
            val passwordResults = LinkedHashMap<String, String>()
            for ((name, _, cipher) in credentialItems) {
                credentialResults[name] = MobaCrypto.decryptMaster(cipher, candidate)
            }
            for ((key, cipher) in passwordItems) {
                MobaCrypto.decryptMaster(cipher, candidate)?.let { passwordResults[key] = it }
            }
            val successes = credentialResults.values.count { it != null } + passwordResults.size
            if (successes > masterSuccesses) {
                masterSuccesses = successes
                masterCredentialValues = credentialResults
                masterPasswordValues = passwordResults
            }
        }

        if (totalEncrypted > 0 && masterSuccesses < requiredDecrypted) {
            throw ImportException("主密码不正确，或配置不是 MobaXterm 24.x 的主密码加密格式。")
        }
        val scheme = if (totalEncrypted == 0) "none" else "master"

        val credentials = LinkedHashMap<String, Credential>()
        var decryptedCredentialPasswords = 0
        for ((name, username, _) in credentialItems) {
            val plain = masterCredentialValues[name]
            credentials[name] = Credential(username, plain)
            if (plain != null) decryptedCredentialPasswords++
        }
        val passwords = masterPasswordValues
        val decryptedEntryCount = masterSuccesses
        val failedEncryptedCount = totalEncrypted - decryptedEntryCount

        val sessions = mutableListOf<SshSession>()
        var skippedNonSsh = 0
        var invalidSsh = 0
        val sections = document.bookmarkSections()

        for (section in sections) {
            val groupPath = parseGroupPath(section.get("SubRep").orEmpty())
            for ((entryName, value) in section.entries) {
                if (entryName == "SubRep" || entryName == "ImgNum" || entryName.isEmpty()) continue
                if (!value.startsWith("#")) continue
                if (!value.startsWith(SSH_PREFIX)) {
                    skippedNonSsh++
                    continue
                }

                val parts = value.split("%")
                val host = parts.getOrNull(1)?.trim().orEmpty()
                if (host.isEmpty()) {
                    invalidSsh++
                    continue
                }
                val port = parts.getOrNull(2)?.trim()?.toIntOrNull()
                    ?.takeIf { it in 1..65535 } ?: 22
                val rawUsername = parts.getOrNull(3)?.trim().orEmpty()
                val credentialName = CREDENTIAL_REFERENCE.matchEntire(rawUsername)?.groupValues?.get(1)

                var username = ""
                var savedPassword: String? = null
                var inferredUsername = false
                var credentialMissing = false

                if (credentialName != null) {
                    val credential = credentials[credentialName]
                    if (credential == null) {
                        credentialMissing = true
                    } else {
                        username = credential.username
                        savedPassword = credential.password
                    }
                } else {
                    username = rawUsername
                    if (username.isNotEmpty()) {
                        savedPassword = lookupPassword(passwords, host, port, username)
                    } else {
                        val inferred = inferUserAndPassword(passwords, host, port)
                        if (inferred != null) {
                            username = inferred.first
                            savedPassword = inferred.second
                            inferredUsername = true
                        }
                    }
                }

                val jumpHost = parts.getOrNull(8)?.trim()?.takeIf { it.isNotEmpty() }
                val usesKey = parts.getOrNull(14)?.trim()?.isNotEmpty() == true

                val warnings = mutableListOf<String>()
                if (jumpHost != null) warnings += "源配置含跳板机；当前版本仅直连目标主机"
                if (usesKey) warnings += "源配置使用密钥登录；当前仅支持密码认证"
                if (credentialMissing) warnings += "凭据引用缺失：[$credentialName]"
                if (credentialName != null && !credentialMissing && savedPassword == null) {
                    warnings += "凭据 [$credentialName] 的密码未能解密"
                }
                if (inferredUsername) warnings += "用户名由密码条目推断"
                if (username.isBlank()) warnings += "缺少用户名"
                if (savedPassword.isNullOrEmpty()) warnings += "未找到已保存密码"

                val id = stableId(section.name, entryName, host, port, username)
                sessions += SshSession(
                    id = id,
                    name = entryName.trim().ifEmpty { host },
                    host = host,
                    port = port,
                    username = username,
                    password = savedPassword,
                    groupPath = groupPath,
                    jumpHost = jumpHost,
                    usesKey = usesKey,
                    sourceSection = section.name,
                    sourceEntry = entryName,
                    warnings = warnings
                )
            }
        }

        if (sessions.isEmpty()) {
            throw ImportException("没有在配置中找到 MobaXterm SSH 会话（Bookmarks 中的 #109# 条目）。")
        }

        // MobaXterm stores SSH tunnel profiles in [PortForwarding] as
        // "Type;user@host:port;bindOrDestHost:port;localPort;...;bindAddr;...".
        // Attach each profile to the best matching imported SSH session (same host+port,
        // preferring the same resolved username) so it can be applied on connect.
        val portForwards = LinkedHashMap<String, MutableList<PortForward>>()
        var forwardSkipped = 0
        var forwardUnattached = 0
        val forwardEntries = document.section("PortForwarding")?.entries.orEmpty()
        for ((entryKey, value) in forwardEntries) {
            if (entryKey.isBlank() || !value.contains(';')) continue
            val parsed = MobaPortForwardParser.parse(entryKey, value)
            if (parsed == null) {
                forwardSkipped++
                continue
            }
            val credentialName = CREDENTIAL_REFERENCE.matchEntire(parsed.serverUsername)?.groupValues?.get(1)
            val resolvedUsername = if (credentialName != null) {
                credentials[credentialName]?.username.orEmpty()
            } else {
                parsed.serverUsername
            }
            val targetSession = sessions.firstOrNull {
                it.host.equals(parsed.serverHost, ignoreCase = true) &&
                    it.port == parsed.serverPort && it.username == resolvedUsername
            } ?: sessions.firstOrNull {
                it.host.equals(parsed.serverHost, ignoreCase = true) && it.port == parsed.serverPort
            } ?: sessions.firstOrNull {
                it.host.equals(parsed.serverHost, ignoreCase = true)
            }
            if (targetSession == null) {
                forwardUnattached++
                continue
            }
            val rule = PortForward(
                id = "moba-" + digest(entryKey + "\u0000" + value).take(16),
                name = parsed.name,
                type = parsed.type,
                bindHost = parsed.bindHost,
                bindPort = parsed.bindPort,
                targetHost = parsed.targetHost,
                targetPort = parsed.targetPort,
                enabled = true,
                source = "moba"
            )
            if (rule.valid) {
                portForwards.getOrPut(targetSession.id) { mutableListOf() }.add(rule)
            } else {
                forwardSkipped++
            }
        }
        val forwardCount = portForwards.values.sumOf { it.size }

        val withPassword = sessions.count { it.hasPassword }
        val jumpCount = sessions.count { it.jumpHost != null }
        val keyCount = sessions.count { it.usesKey }
        val missingPasswordCount = sessions.count { !it.hasPassword }
        val missingUsernameCount = sessions.count { it.username.isBlank() }

        val notes = mutableListOf<String>()
        if (skippedNonSsh > 0) notes += "已跳过 $skippedNonSsh 个非 SSH 会话（RDP、串口、本地终端等）。"
        if (invalidSsh > 0) notes += "$invalidSsh 个 SSH 条目缺少地址，已跳过。"
        if (jumpCount > 0) notes += "$jumpCount 个会话在源配置中使用跳板机；当前仅尝试直连。"
        if (keyCount > 0) notes += "$keyCount 个会话在源配置中使用密钥；当前仅支持密码认证。"
        if (missingUsernameCount > 0) notes += "$missingUsernameCount 个会话缺少用户名，可在编辑会话中补全。"
        if (missingPasswordCount > 0) notes += "$missingPasswordCount 个会话没有已保存密码，可在编辑会话中补全。"
        if (failedEncryptedCount > 0) notes += "$failedEncryptedCount 条加密凭据未能用所选方式解密，已忽略。"
        if (forwardCount > 0) notes += "已导入 $forwardCount 条端口转发，关联到 ${portForwards.size} 个会话。"
        if (forwardSkipped > 0) notes += "$forwardSkipped 条端口转发表单格式无法识别，已跳过。"
        if (forwardUnattached > 0) notes += "$forwardUnattached 条端口转发找不到对应 SSH 会话，已跳过。"

        val mode = scheme
        val decryptedPasswordCount = decryptedCredentialPasswords + passwords.size
        val vault = Vault(
            mobaSessions = sessions,
            importedAt = now,
            sourceName = sourceName.trim().ifEmpty { "MobaXterm.ini" },
            importedSshCount = sessions.size,
            skippedNonSshCount = skippedNonSsh,
            decryptedPasswordCount = decryptedPasswordCount,
            importedWithPasswordCount = withPassword,
            importMode = mode,
            importWarnings = notes
        )
        val summary = buildString {
            append("已导入 ${sessions.size} 个 SSH 会话、${vault.groupCount} 个分组")
            append("；$withPassword 个带密码")
            if (skippedNonSsh > 0) append("，跳过 $skippedNonSsh 个非 SSH 会话")
            if (forwardCount > 0) append("，含 $forwardCount 条端口转发")
            append("。")
        }
        return ImportResult(
            vault = vault,
            summary = summary,
            portForwards = portForwards.mapValues { it.value.toList() }
        )
    }

    private fun lookupPassword(
        passwords: Map<String, String>,
        host: String,
        port: Int,
        username: String
    ): String? = passwords["ssh$port:$username@$host"] ?: passwords["$username@$host"]

    private fun inferUserAndPassword(
        passwords: Map<String, String>,
        host: String,
        port: Int
    ): Pair<String, String>? {
        if (passwords.isEmpty()) return null
        val candidates = passwords.entries.filter { entry ->
            val key = entry.key
            if (key.substringAfterLast('@', "") != host) return@filter false
            val prefix = key.substringBeforeLast('@')
            if (prefix.startsWith("ssh") && prefix.contains(':')) {
                prefix.startsWith("ssh$port:")
            } else {
                true
            }
        }.sortedBy { entry ->
            if (entry.key.startsWith("ssh$port:")) 0 else 1
        }
        for ((key, password) in candidates) {
            val prefix = key.substringBeforeLast('@')
            val username = if (prefix.startsWith("ssh") && prefix.contains(':')) {
                prefix.substringAfter(':')
            } else {
                prefix
            }
            if (username.isNotBlank()) return username to password
        }
        return null
    }

    private fun parseGroupPath(subRep: String): List<String> =
        subRep.split('\\', '/')
            .map { it.trim() }
            .filter { it.isNotEmpty() }

    private fun stableId(
        section: String,
        entryName: String,
        host: String,
        port: Int,
        username: String
    ): String {
        val source = listOf(section, entryName, host, port.toString(), username)
            .joinToString("\u0000")
        return digest(source).take(24)
    }

    private fun digest(text: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(text.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(Locale.ROOT, it) }
    }
}
