package com.ashell.data

import org.json.JSONArray
import org.json.JSONObject

object VaultCodec {
    fun encode(vault: Vault): String {
        val root = JSONObject()
        root.put("version", 4)
        root.put("importedAt", vault.importedAt)
        root.put("sourceName", vault.sourceName)
        root.put("importedSshCount", vault.importedSshCount)
        root.put("skippedNonSshCount", vault.skippedNonSshCount)
        root.put("decryptedPasswordCount", vault.decryptedPasswordCount)
        root.put("importedWithPasswordCount", vault.importedWithPasswordCount)
        root.put("importMode", vault.importMode)
        root.put("importWarnings", JSONArray(vault.importWarnings))
        vault.syncConfig?.let { sync ->
            val item = JSONObject()
            item.put("sessionId", sync.sessionId)
            item.put("remotePath", sync.remotePath)
            item.put("masterPassword", sync.masterPassword)
            item.put("lastSyncedAt", sync.lastSyncedAt)
            item.put("lastSummary", sync.lastSummary)
            sync.sourceSession?.let { item.put("sourceSession", sessionToJson(it)) }
            root.put("syncConfig", item)
        }

        root.put("localSessions", JSONArray().apply {
            for (session in vault.localSessions) put(sessionToJson(session))
        })
        root.put("mobaSessions", JSONArray().apply {
            for (session in vault.mobaSessions) put(sessionToJson(session))
        })
        return root.toString()
    }

    private fun sessionToJson(session: SshSession): JSONObject {
        val item = JSONObject()
        item.put("id", session.id)
        item.put("name", session.name)
        item.put("host", session.host)
        item.put("port", session.port)
        item.put("username", session.username)
        item.put("password", session.password ?: JSONObject.NULL)
        item.put("groupPath", JSONArray(session.groupPath))
        item.put("jumpHost", session.jumpHost ?: JSONObject.NULL)
        item.put("usesKey", session.usesKey)
        item.put("sourceSection", session.sourceSection)
        item.put("sourceEntry", session.sourceEntry)
        item.put("warnings", JSONArray(session.warnings))
        item.put("protocol", session.protocol.name)
        return item
    }

    fun decode(json: String): Vault {
        val root = JSONObject(json)
        val localSessions = parseSessionArray(root.optJSONArray("localSessions"))
        val mobaSessions = if (root.has("mobaSessions") || root.has("localSessions")) {
            parseSessionArray(root.optJSONArray("mobaSessions"))
        } else {
            // Legacy v1/v2 vaults only had "sessions" from MobaXterm imports.
            parseSessionArray(root.optJSONArray("sessions"))
        }
        val importWarnings = mutableListOf<String>()
        root.optJSONArray("importWarnings")?.let { values ->
            for (i in 0 until values.length()) importWarnings += values.optString(i)
        }
        val syncConfig = root.optJSONObject("syncConfig")?.let { item ->
            MobaSyncConfig(
                sessionId = item.optString("sessionId"),
                remotePath = item.optString("remotePath"),
                masterPassword = item.optString("masterPassword"),
                lastSyncedAt = item.optLong("lastSyncedAt", 0L),
                lastSummary = item.optString("lastSummary"),
                sourceSession = item.optJSONObject("sourceSession")?.let { sessionFromJson(it) }
            )
        }
        return Vault(
            localSessions = localSessions,
            mobaSessions = mobaSessions,
            importedAt = root.optLong("importedAt", 0L),
            sourceName = root.optString("sourceName"),
            importedSshCount = root.optInt("importedSshCount", mobaSessions.size),
            skippedNonSshCount = root.optInt("skippedNonSshCount", 0),
            decryptedPasswordCount = root.optInt("decryptedPasswordCount", 0),
            importedWithPasswordCount = root.optInt(
                "importedWithPasswordCount",
                mobaSessions.count { it.hasPassword }
            ),
            importMode = root.optString("importMode"),
            importWarnings = importWarnings,
            syncConfig = syncConfig
        )
    }

    private fun parseSessionArray(array: JSONArray?): List<SshSession> {
        if (array == null) return emptyList()
        return (0 until array.length()).mapNotNull { i ->
            array.optJSONObject(i)?.let { sessionFromJson(it) }
        }
    }

    private fun sessionFromJson(item: JSONObject): SshSession {
        val groupPath = mutableListOf<String>()
        item.optJSONArray("groupPath")?.let { groups ->
            for (j in 0 until groups.length()) groupPath += groups.optString(j)
        }
        val warnings = mutableListOf<String>()
        item.optJSONArray("warnings")?.let { values ->
            for (j in 0 until values.length()) warnings += values.optString(j)
        }
        return SshSession(
            id = item.optString("id"),
            name = item.optString("name"),
            host = item.optString("host"),
            port = item.optInt("port", 22),
            username = item.optString("username"),
            password = if (item.isNull("password")) null else item.optString("password"),
            groupPath = groupPath,
            jumpHost = if (item.isNull("jumpHost")) null else item.optString("jumpHost"),
            usesKey = item.optBoolean("usesKey", false),
            sourceSection = item.optString("sourceSection"),
            sourceEntry = item.optString("sourceEntry"),
            warnings = warnings,
            protocol = runCatching {
                SessionProtocol.valueOf(item.optString("protocol"))
            }.getOrDefault(SessionProtocol.SSH)
        )
    }
}
