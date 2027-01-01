package com.ashell.ssh

import android.content.Context
import com.jcraft.jsch.HostKey
import com.jcraft.jsch.HostKeyRepository
import com.jcraft.jsch.JSchException
import com.jcraft.jsch.UserInfo
import java.io.File
import java.util.Base64
import java.util.Locale

/**
 * Trust-on-first-use host keys stored in private app storage.  JSch passes
 * "host" for port 22 and "[host]:port" for other ports.
 */
class KnownHostsStore(context: Context) : HostKeyRepository {
    private val file = File(context.applicationContext.filesDir, "known_hosts")
    private data class Entry(
        val host: String,
        val type: String,
        val keyBase64: String,
        val keyBytes: ByteArray
    )

    private val entries = LinkedHashMap<String, Entry>()

    init {
        load()
    }

    @Synchronized
    override fun check(host: String, key: ByteArray): Int {
        val entry = entries[normalizeHost(host)] ?: return HostKeyRepository.NOT_INCLUDED
        return if (entry.keyBytes.contentEquals(key)) {
            HostKeyRepository.OK
        } else {
            HostKeyRepository.CHANGED
        }
    }

    @Synchronized
    override fun add(hostkey: HostKey, ui: UserInfo?) {
        val host = normalizeHost(hostkey.host ?: return)
        val keyBase64 = hostkey.key.filterNot { it.isWhitespace() }
        val bytes = try {
            Base64.getDecoder().decode(keyBase64)
        } catch (_: Exception) {
            return
        }
        entries[host] = Entry(
            host = host,
            type = hostkey.type,
            keyBase64 = keyBase64,
            keyBytes = bytes
        )
        save()
    }

    @Synchronized
    override fun remove(host: String?, type: String?) {
        if (host == null) {
            entries.clear()
            save()
            return
        }
        val key = normalizeHost(host)
        if (type == null) {
            entries.remove(key)
        } else {
            val entry = entries[key]
            if (entry != null && entry.type == type) entries.remove(key)
        }
        save()
    }

    @Synchronized
    override fun remove(host: String?, type: String?, key: ByteArray?) {
        if (host == null) {
            entries.clear()
            save()
            return
        }
        val normalized = normalizeHost(host)
        val entry = entries[normalized]
        if (entry != null &&
            (type == null || entry.type == type) &&
            (key == null || entry.keyBytes.contentEquals(key))
        ) {
            entries.remove(normalized)
            save()
        }
    }

    override fun getKnownHostsRepositoryID(): String = "ashell-known-hosts"

    @Synchronized
    override fun getHostKey(): Array<HostKey> = entries.values.mapNotNull { entry ->
        try {
            HostKey(entry.host, entry.keyBytes)
        } catch (_: JSchException) {
            null
        }
    }.toTypedArray()

    @Synchronized
    override fun getHostKey(host: String?, type: String?): Array<HostKey> {
        val wanted = host?.let { normalizeHost(it) }
        return entries.values.filter { entry ->
            (wanted == null || entry.host == wanted) &&
                (type == null || entry.type == type)
        }.mapNotNull { entry ->
            try {
                HostKey(entry.host, entry.keyBytes)
            } catch (_: JSchException) {
                null
            }
        }.toTypedArray()
    }

    @Synchronized
    fun clear() {
        entries.clear()
        if (file.exists()) file.delete()
    }

    private fun load() {
        if (!file.exists()) return
        file.forEachLine(Charsets.UTF_8) { line ->
            val parts = line.split('\t')
            if (parts.size < 3) return@forEachLine
            val host = normalizeHost(parts[0])
            val type = parts[1]
            val keyBase64 = parts[2].filterNot { it.isWhitespace() }
            val bytes = try {
                Base64.getDecoder().decode(keyBase64)
            } catch (_: Exception) {
                return@forEachLine
            }
            entries[host] = Entry(host, type, keyBase64, bytes)
        }
    }

    private fun save() {
        val text = entries.values.joinToString("\n") { entry ->
            "${entry.host}\t${entry.type}\t${entry.keyBase64}"
        }
        file.writeText(text, Charsets.UTF_8)
    }

    private fun normalizeHost(host: String): String = host.trim().lowercase(Locale.ROOT)
}
