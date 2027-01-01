package com.ashell.data

import android.content.Context
import java.io.File

/**
 * Persistent per-session port-forwarding rules stored separately from the vault so that
 * user-created rules survive MobaXterm re-imports; imported rules are tagged source="moba".
 */
class PortForwardStore(context: Context) {
    private val file = File(context.applicationContext.filesDir, "port_forwards.json")

    fun load(sessionId: String): List<PortForward> = synchronized(lock) {
        loadAllLocked()[sessionId].orEmpty()
    }

    fun loadAll(): Map<String, List<PortForward>> = synchronized(lock) { loadAllLocked() }

    fun save(sessionId: String, rules: List<PortForward>) = synchronized(lock) {
        val all = loadAllLocked().toMutableMap()
        val valid = rules.filter { it.valid }
        if (valid.isEmpty()) all.remove(sessionId) else all[sessionId] = valid
        saveAllLocked(all)
    }

    fun upsert(sessionId: String, rule: PortForward): List<PortForward> = synchronized(lock) {
        val all = loadAllLocked().toMutableMap()
        val rules = all[sessionId].orEmpty().toMutableList()
        val index = rules.indexOfFirst { it.id == rule.id }
        if (index >= 0) rules[index] = rule else rules += rule
        all[sessionId] = rules
        saveAllLocked(all)
        rules.toList()
    }

    fun delete(sessionId: String, ruleId: String): List<PortForward> = synchronized(lock) {
        val all = loadAllLocked().toMutableMap()
        val rules = all[sessionId].orEmpty().filterNot { it.id == ruleId }
        if (rules.isEmpty()) all.remove(sessionId) else all[sessionId] = rules
        saveAllLocked(all)
        rules
    }

    fun deleteSession(sessionId: String) = synchronized(lock) {
        val all = loadAllLocked().toMutableMap()
        if (all.remove(sessionId) != null) saveAllLocked(all)
    }

    /** Copies rules (manual and imported) when a session is duplicated into the local section. */
    fun copySession(fromSessionId: String, toSessionId: String) = synchronized(lock) {
        val all = loadAllLocked().toMutableMap()
        val origin = all[fromSessionId].orEmpty()
        if (origin.isNotEmpty()) {
            all[toSessionId] = origin.map { it.copy() }
            saveAllLocked(all)
        }
    }

    /**
     * Replaces previously imported ("moba") rules with the latest import while preserving all
     * manually created rules, including those attached to sessions in the local section.
     */
    fun mergeImported(imported: Map<String, List<PortForward>>) = synchronized(lock) {
        val all = loadAllLocked().mapValues { (_, rules) ->
            rules.filterNot { it.source == "moba" }
        }.filterValues { it.isNotEmpty() }.toMutableMap()
        imported.forEach { (sessionId, rules) ->
            val existing = all[sessionId].orEmpty().toMutableList()
            existing += rules
            if (existing.isNotEmpty()) all[sessionId] = existing
        }
        saveAllLocked(all)
    }

    fun clear() = synchronized(lock) {
        if (file.exists()) file.delete()
    }

    private fun loadAllLocked(): Map<String, List<PortForward>> {
        if (!file.exists()) return emptyMap()
        val text = runCatching { file.readText(Charsets.UTF_8) }.getOrNull() ?: return emptyMap()
        return PortForwardCodec.decodeAll(text)
    }

    private fun saveAllLocked(all: Map<String, List<PortForward>>) {
        val temp = File(file.parentFile, file.name + ".tmp")
        temp.writeText(PortForwardCodec.encodeAll(all), Charsets.UTF_8)
        if (file.exists()) file.delete()
        if (!temp.renameTo(file)) {
            file.writeText(PortForwardCodec.encodeAll(all), Charsets.UTF_8)
            temp.delete()
        }
    }

    companion object {
        private val lock = Any()
    }
}
