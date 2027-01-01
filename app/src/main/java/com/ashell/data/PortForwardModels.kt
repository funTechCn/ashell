package com.ashell.data

import org.json.JSONArray
import org.json.JSONObject

enum class ForwardType(val key: String, val label: String, val shortLabel: String) {
    Local("local", "本地转发 -L", "本地"),
    Remote("remote", "远程转发 -R", "远程"),
    Dynamic("dynamic", "动态 SOCKS -D", "SOCKS");

    companion object {
        fun fromKey(key: String): ForwardType =
            entries.firstOrNull { it.key == key.lowercase() } ?: Local
    }
}

/** One persistent SSH port-forwarding rule attached to a saved session. */
data class PortForward(
    val id: String,
    val name: String,
    val type: ForwardType = ForwardType.Local,
    /** Address bound on the device (Local/Dynamic) or on the SSH server (Remote). */
    val bindHost: String = "127.0.0.1",
    val bindPort: Int,
    /** Destination for Local (remote side) or Remote (local side). Unused by Dynamic. */
    val targetHost: String = "127.0.0.1",
    val targetPort: Int = 0,
    val enabled: Boolean = true,
    /** "manual" for rules created in Ashell, "moba" for rules imported from MobaXterm. */
    val source: String = "manual"
) {
    val valid: Boolean
        get() = bindPort in 1..65535 && (type == ForwardType.Dynamic || targetPort in 1..65535)

    val summary: String
        get() = when (type) {
            ForwardType.Local -> "$bindHost:$bindPort → $targetHost:$targetPort"
            ForwardType.Remote -> "远端 $bindHost:$bindPort → 本机 $targetHost:$targetPort"
            ForwardType.Dynamic -> "SOCKS5 代理 $bindHost:$bindPort"
        }
}

/** Runtime state of one rule for the currently connected SSH session. */
data class ForwardRuntime(
    val rule: PortForward,
    val active: Boolean = false,
    val message: String? = null
)

object PortForwardCodec {
    fun encodeAll(map: Map<String, List<PortForward>>): String {
        val root = JSONObject()
        map.forEach { (sessionId, rules) ->
            val array = JSONArray()
            rules.forEach { array.put(encode(it)) }
            root.put(sessionId, array)
        }
        return root.toString()
    }

    fun decodeAll(json: String): Map<String, List<PortForward>> {
        val result = LinkedHashMap<String, List<PortForward>>()
        val root = runCatching { JSONObject(json) }.getOrNull() ?: return result
        root.keys().forEach { sessionId ->
            val array = root.optJSONArray(sessionId) ?: return@forEach
            val rules = ArrayList<PortForward>(array.length())
            for (i in 0 until array.length()) {
                array.optJSONObject(i)?.let { decode(it) }?.let { rules += it }
            }
            if (rules.isNotEmpty()) result[sessionId] = rules
        }
        return result
    }

    fun encode(rule: PortForward): JSONObject = JSONObject()
        .put("id", rule.id)
        .put("name", rule.name)
        .put("type", rule.type.key)
        .put("bindHost", rule.bindHost)
        .put("bindPort", rule.bindPort)
        .put("targetHost", rule.targetHost)
        .put("targetPort", rule.targetPort)
        .put("enabled", rule.enabled)
        .put("source", rule.source)

    fun decode(obj: JSONObject): PortForward? {
        val id = obj.optString("id").takeIf { it.isNotBlank() } ?: return null
        val bindPort = obj.optInt("bindPort", 0)
        val type = ForwardType.fromKey(obj.optString("type", "local"))
        val rule = PortForward(
            id = id,
            name = obj.optString("name").ifBlank { "端口转发" },
            type = type,
            bindHost = obj.optString("bindHost").ifBlank { "127.0.0.1" },
            bindPort = bindPort,
            targetHost = if (type == ForwardType.Dynamic) "" else obj.optString("targetHost").ifBlank { "127.0.0.1" },
            targetPort = if (type == ForwardType.Dynamic) 0 else obj.optInt("targetPort", 0),
            enabled = obj.optBoolean("enabled", true),
            source = obj.optString("source", "manual").ifBlank { "manual" }
        )
        return rule.takeIf { it.valid }
    }
}

/** Parser for the `[PortForwarding]` section written by MobaXterm 24.x. */
object MobaPortForwardParser {
    data class Parsed(
        val name: String,
        val type: ForwardType,
        val serverUsername: String,
        val serverHost: String,
        val serverPort: Int,
        val bindHost: String,
        val bindPort: Int,
        val targetHost: String,
        val targetPort: Int
    )

    fun parse(entryKey: String, value: String): Parsed? {
        val parts = value.split(';').map { it.trim() }
        if (parts.size < 4) return null
        val type = when (parts[0].lowercase()) {
            "local" -> ForwardType.Local
            "remote" -> ForwardType.Remote
            "dynamic" -> ForwardType.Dynamic
            else -> return null
        }
        val at = parts[1].lastIndexOf('@')
        if (at <= 0) return null
        val rawUser = parts[1].substring(0, at).trim()
        val (serverHost, serverPort) = splitHostPort(parts[1].substring(at + 1)) ?: return null
        val bindField = parts.getOrNull(6).orEmpty()
        val port3 = parts.getOrNull(3)?.toIntOrNull()?.takeIf { it in 1..65535 } ?: return null

        val bindHost: String
        val bindPort: Int
        val targetHost: String
        val targetPort: Int
        when (type) {
            ForwardType.Local -> {
                val (destHost, destPort) = splitHostPort(parts.getOrNull(2).orEmpty()) ?: return null
                bindHost = localBind(bindField)
                bindPort = port3
                targetHost = destHost
                targetPort = destPort
            }

            ForwardType.Remote -> {
                val (remoteHost, remotePort) = splitHostPort(parts.getOrNull(2).orEmpty()) ?: return null
                bindHost = remoteHost
                bindPort = remotePort
                targetHost = "127.0.0.1"
                targetPort = port3
            }

            ForwardType.Dynamic -> {
                bindHost = localBind(bindField)
                bindPort = port3
                targetHost = ""
                targetPort = 0
            }
        }
        val rawName = entryKey.substringAfter('.', entryKey).trim()
        val name = rawName.ifEmpty { "${type.label} :$bindPort" }
        return Parsed(
            name = name,
            type = type,
            serverUsername = rawUser,
            serverHost = serverHost,
            serverPort = serverPort,
            bindHost = bindHost,
            bindPort = bindPort,
            targetHost = targetHost,
            targetPort = targetPort
        )
    }

    private fun localBind(raw: String): String {
        val host = raw.trim().removeSurrounding("[", "]")
        return if (host.isEmpty() || host == "0.0.0.0" || host == "::") "127.0.0.1" else host
    }

    fun splitHostPort(text: String): Pair<String, Int>? {
        val t = text.trim()
        val colon = t.lastIndexOf(':')
        if (colon <= 0) return null
        val host = t.substring(0, colon).trim().removeSurrounding("[", "]")
        val port = t.substring(colon + 1).trim().toIntOrNull() ?: return null
        if (host.isEmpty() || host == "-" || port !in 1..65535) return null
        return host to port
    }
}
