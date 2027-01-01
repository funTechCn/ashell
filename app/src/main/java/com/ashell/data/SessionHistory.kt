package com.ashell.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

data class HistoryEntry(
    val ts: Long,
    val cmd: String,
    val source: String,
    val count: Int = 1
)

/**
 * Accumulates terminal key bytes into complete shell commands.
 * Enter sends "\r" (or "\r\n"); bare "\n" stays inside a multi-line command so
 * pasted scripts, heredocs and backslash continuations are stored intact.
 */
object CommandLineAccumulator {
    fun feed(buffer: StringBuilder, input: String): List<String> {
        val submitted = mutableListOf<String>()
        var i = 0
        while (i < input.length) {
            val ch = input[i]
            when {
                ch == '\r' && i + 1 < input.length && input[i + 1] == '\n' -> {
                    // CRLF is a line break inside a pasted multi-line block.
                    buffer.append('\n')
                    i++
                }
                ch == '\r' -> {
                    val cmd = buffer.toString().trimEnd('\r', '\n', ' ')
                    if (cmd.isNotBlank()) submitted += cmd
                    buffer.setLength(0)
                }
                ch == '\n' -> buffer.append('\n')
                ch == '\u0003' || ch == '\u001A' -> buffer.setLength(0)
                ch == '\u007f' || ch == '\b' -> {
                    if (buffer.isNotEmpty()) buffer.setLength(buffer.length - 1)
                }
                ch == '\u001B' -> {
                    i = skipEscape(input, i)
                    continue
                }
                ch >= ' ' || ch == '\t' -> buffer.append(ch)
            }
            i++
        }
        return submitted
    }

    /** Converts stored multi-line commands into PTY input that executes correctly. */
    fun normalizeForTerminal(command: String): String {
        val normalized = command.replace("\r\n", "\n").replace('\r', '\n').trimEnd('\n', ' ')
        if (normalized.isEmpty()) return ""
        return normalized.replace('\n', '\r') + "\r"
    }

    private fun skipEscape(input: String, start: Int): Int {
        var i = start + 1
        if (i >= input.length) return input.length
        if (input[i] == '[' || input[i] == 'O') {
            i++
            while (i < input.length) {
                val c = input[i]
                i++
                if (c in '@'..'~') return i
            }
            return i
        }
        return i + 1
    }
}

object HistoryMerge {
    const val MAX_ENTRIES = 1000

    /**
     * Deduplicates by command text, keeps most-recent-first order.
     * Incoming commands may carry their real execution timestamp (remote history);
     * otherwise the current time is used.
     */
    fun merge(
        existing: List<HistoryEntry>,
        incoming: List<IncomingHistory>,
        now: Long
    ): List<HistoryEntry> {
        val map = LinkedHashMap<String, HistoryEntry>()
        for (entry in existing) {
            if (entry.cmd.isNotBlank()) map[entry.cmd] = entry
        }
        for (item in incoming) {
            val cmd = item.cmd.replace("\r\n", "\n").replace('\r', '\n').trim()
            if (cmd.isBlank()) continue
            val prev = map.remove(cmd)
            val ts = item.ts?.takeIf { it > 0L } ?: now
            map[cmd] = if (prev == null) {
                HistoryEntry(ts = ts, cmd = cmd, source = item.source, count = 1)
            } else {
                // Keep the original execution time when the imported entry has none.
                val resolvedTs = item.ts?.takeIf { it > 0L } ?: prev.ts.takeIf { it > 0L } ?: now
                prev.copy(ts = resolvedTs, source = item.source, count = prev.count + 1)
            }
        }
        val result = map.values.toMutableList()
        return result.asReversed().take(MAX_ENTRIES)
    }
}

data class IncomingHistory(
    val cmd: String,
    val ts: Long? = null,
    val source: String = "exec"
)

/** Per-session history file stored in private app storage (no Downloads, no save prompt). */
class SessionHistoryStore(context: Context) {
    private val dir = File(context.applicationContext.filesDir, "session_history")

    fun load(sessionId: String): List<HistoryEntry> {
        val file = fileFor(sessionId)
        if (!file.exists()) return emptyList()
        return runCatching {
            val root = org.json.JSONObject(file.readText(Charsets.UTF_8))
            val array = root.optJSONArray("entries") ?: JSONArray()
            (0 until array.length()).mapNotNull { i ->
                val item = array.optJSONObject(i) ?: return@mapNotNull null
                val cmd = item.optString("cmd")
                if (cmd.isBlank()) null else HistoryEntry(
                    ts = item.optLong("ts", 0L),
                    cmd = cmd,
                    source = item.optString("source", "exec"),
                    count = item.optInt("count", 1)
                )
            }
        }.getOrDefault(emptyList())
    }

    @Synchronized
    fun append(sessionId: String, commands: List<String>, source: String, now: Long = System.currentTimeMillis()): List<HistoryEntry> {
        if (commands.isEmpty()) return load(sessionId)
        val existing = load(sessionId)
        val merged = HistoryMerge.merge(
            existing,
            commands.map { IncomingHistory(it, ts = if (source == "exec") now else null, source = source) },
            now
        )
        save(sessionId, merged)
        return merged
    }

    /** Merges remote history entries, preserving their real execution timestamps. */
    @Synchronized
    fun appendRemote(
        sessionId: String,
        items: List<IncomingHistory>,
        now: Long = System.currentTimeMillis()
    ): List<HistoryEntry> {
        if (items.isEmpty()) return load(sessionId)
        val existing = load(sessionId)
        val merged = HistoryMerge.merge(existing, items, now)
        save(sessionId, merged)
        return merged
    }

    @Synchronized
    fun clear(sessionId: String) {
        if (fileFor(sessionId).exists()) fileFor(sessionId).delete()
    }

    private fun save(sessionId: String, entries: List<HistoryEntry>) {
        if (!dir.exists()) dir.mkdirs()
        val array = JSONArray()
        for (entry in entries) {
            val item = JSONObject()
            item.put("ts", entry.ts)
            item.put("cmd", entry.cmd)
            item.put("source", entry.source)
            item.put("count", entry.count)
            array.put(item)
        }
        val root = JSONObject().apply {
            put("version", 1)
            put("entries", array)
        }
        val target = fileFor(sessionId)
        val tmp = File(dir, target.name + ".tmp")
        tmp.writeText(root.toString(), Charsets.UTF_8)
        if (!tmp.renameTo(target)) {
            target.writeText(root.toString(), Charsets.UTF_8)
            tmp.delete()
        }
    }

    private fun fileFor(sessionId: String): File {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(sessionId.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        return File(dir, "$digest.json")
    }
}
