package com.ashell.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/** Kind of a saved shortcut shown in the quick panel and launcher. */
enum class ShortcutKind { Command, AdbRemote }

/**
 * A user-defined command shortcut bound to one saved SSH session. Shortcuts can be run
 * from the in-app quick panel, pinned as Android dynamic shortcuts, or invoked by other
 * apps through ShortcutRunActivity (action com.ashell.action.RUN_SHORTCUT / ashell://shortcut/<id>).
 */
data class ShellShortcut(
    val id: String = "sc-${UUID.randomUUID()}",
    val name: String,
    val sessionId: String,
    val command: String,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val kind: ShortcutKind = ShortcutKind.Command
)

object ShellShortcutCodec {
    fun encodeAll(items: List<ShellShortcut>): String {
        val array = JSONArray()
        items.forEach { array.put(encode(it)) }
        return array.toString()
    }

    fun decodeAll(json: String): List<ShellShortcut> {
        val array = runCatching { JSONArray(json) }.getOrNull() ?: return emptyList()
        val result = ArrayList<ShellShortcut>(array.length())
        for (i in 0 until array.length()) {
            array.optJSONObject(i)?.let { decode(it) }?.let { result += it }
        }
        return result
    }

    fun encode(item: ShellShortcut): JSONObject = JSONObject()
        .put("id", item.id)
        .put("name", item.name)
        .put("sessionId", item.sessionId)
        .put("command", item.command)
        .put("createdAt", item.createdAt)
        .put("updatedAt", item.updatedAt)
        .put("kind", item.kind.name)

    fun decode(obj: JSONObject): ShellShortcut? {
        val id = obj.optString("id").trim().takeIf { it.isNotEmpty() } ?: return null
        val name = obj.optString("name").trim().takeIf { it.isNotEmpty() } ?: return null
        val sessionId = obj.optString("sessionId").trim().takeIf { it.isNotEmpty() } ?: return null
        val kind = runCatching { ShortcutKind.valueOf(obj.optString("kind")) }
            .getOrDefault(ShortcutKind.Command)
        val command = obj.optString("command").trim().takeIf { it.isNotEmpty() } ?: ""
        if (kind == ShortcutKind.Command && command.isEmpty()) return null
        val created = obj.optLong("createdAt", 0L).takeIf { it > 0L } ?: System.currentTimeMillis()
        return ShellShortcut(
            id = id,
            name = name,
            sessionId = sessionId,
            command = command,
            createdAt = created,
            updatedAt = obj.optLong("updatedAt", created).takeIf { it > 0L } ?: created,
            kind = kind
        )
    }
}

class ShellShortcutStore(context: Context) {
    private val file = File(context.applicationContext.filesDir, "shell_shortcuts.json")

    fun load(): List<ShellShortcut> = synchronized(lock) { loadLocked() }

    fun get(id: String): ShellShortcut? = load().firstOrNull { it.id == id }

    /** Inserts or updates by id; keeps most recently updated first. */
    fun upsert(item: ShellShortcut): List<ShellShortcut> = synchronized(lock) {
        val all = loadLocked().filterNot { it.id == item.id }.toMutableList()
        all += item
        val sorted = all.sortedByDescending { it.updatedAt }
        saveLocked(sorted)
        sorted
    }

    fun delete(id: String): List<ShellShortcut> = synchronized(lock) {
        val remaining = loadLocked().filterNot { it.id == id }.sortedByDescending { it.updatedAt }
        saveLocked(remaining)
        remaining
    }

    fun clear() = synchronized(lock) {
        if (file.exists()) file.delete()
    }

    private fun loadLocked(): List<ShellShortcut> {
        if (!file.exists()) return emptyList()
        val text = runCatching { file.readText(Charsets.UTF_8) }.getOrNull() ?: return emptyList()
        return ShellShortcutCodec.decodeAll(text).sortedByDescending { it.updatedAt }
    }

    private fun saveLocked(items: List<ShellShortcut>) {
        val temp = File(file.parentFile, file.name + ".tmp")
        val text = ShellShortcutCodec.encodeAll(items)
        temp.writeText(text, Charsets.UTF_8)
        if (file.exists()) file.delete()
        if (!temp.renameTo(file)) {
            file.writeText(text, Charsets.UTF_8)
            temp.delete()
        }
    }

    companion object {
        private val lock = Any()
    }
}
