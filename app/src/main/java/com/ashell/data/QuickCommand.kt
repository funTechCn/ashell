package com.ashell.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

data class QuickCommand(
    val id: String,
    val name: String,
    val command: String,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = createdAt
) {
    val preview: String
        get() = command.replace("\r\n", "\n").replace('\r', '\n').trim()
}

object QuickCommandCodec {
    fun encode(items: List<QuickCommand>): String {
        val array = JSONArray()
        for (item in items) {
            val obj = JSONObject()
            obj.put("id", item.id)
            obj.put("name", item.name)
            obj.put("command", item.command)
            obj.put("createdAt", item.createdAt)
            obj.put("updatedAt", item.updatedAt)
            array.put(obj)
        }
        return JSONObject().apply { put("version", 1); put("items", array) }.toString()
    }

    fun decode(json: String): List<QuickCommand> {
        val array = JSONObject(json).optJSONArray("items") ?: JSONArray()
        return (0 until array.length()).mapNotNull { i ->
            val obj = array.optJSONObject(i) ?: return@mapNotNull null
            val command = obj.optString("command")
            if (command.isBlank()) null else QuickCommand(
                id = obj.optString("id", UUID.randomUUID().toString()),
                name = obj.optString("name", command.lineSequence().firstOrNull()?.take(28).orEmpty()),
                command = command,
                createdAt = obj.optLong("createdAt", 0L),
                updatedAt = obj.optLong("updatedAt", obj.optLong("createdAt", 0L))
            )
        }
    }
}

/** Stores user-defined quick commands in private app storage (shared by all sessions). */
class QuickCommandStore(context: Context) {
    private val file = File(context.applicationContext.filesDir, "quick_commands.json")
    private val tmp = File(context.applicationContext.filesDir, "quick_commands.json.tmp")

    @Synchronized
    fun load(): List<QuickCommand> {
        if (!file.exists()) return emptyList()
        return runCatching { QuickCommandCodec.decode(file.readText(Charsets.UTF_8)) }
            .getOrDefault(emptyList())
    }

    @Synchronized
    fun save(items: List<QuickCommand>) {
        tmp.writeText(QuickCommandCodec.encode(items), Charsets.UTF_8)
        if (!tmp.renameTo(file)) {
            file.writeText(QuickCommandCodec.encode(items), Charsets.UTF_8)
            tmp.delete()
        }
    }

    @Synchronized
    fun upsert(name: String, command: String, id: String? = null): List<QuickCommand> {
        val items = load().toMutableList()
        val cleanCommand = command.replace("\r\n", "\n").replace('\r', '\n').trim()
        require(cleanCommand.isNotEmpty()) { "命令不能为空" }
        val cleanName = name.trim().ifEmpty { cleanCommand.lineSequence().first().take(28) }
        val now = System.currentTimeMillis()
        val index = id?.let { target -> items.indexOfFirst { it.id == target } } ?: -1
        if (index >= 0) {
            val prev = items[index]
            items[index] = prev.copy(name = cleanName, command = cleanCommand, updatedAt = now)
        } else {
            items.add(0, QuickCommand(UUID.randomUUID().toString(), cleanName, cleanCommand, now, now))
        }
        save(items)
        return items
    }

    @Synchronized
    fun delete(id: String): List<QuickCommand> {
        val items = load().filterNot { it.id == id }
        save(items)
        return items
    }

    /** Converts a history command into a quick command without duplicating an identical entry. */
    fun addFromHistory(command: String, name: String = ""): Pair<List<QuickCommand>, Boolean> {
        val clean = command.replace("\r\n", "\n").replace('\r', '\n').trim()
        val existing = load()
        if (existing.any { it.preview == clean }) return existing to false
        val updated = upsert(name.ifBlank { clean.lineSequence().first().take(28) }, clean)
        return updated to true
    }
}
