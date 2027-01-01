package com.ashell.sftp

import com.ashell.data.IncomingHistory

/** Collects shell history (live + on-disk files) with their real execution timestamps. */
object HistoryTools {
    private val HISTORY_FILES = listOf(
        ".bash_history",
        ".zsh_history",
        ".sh_history",
        ".history",
        ".ash_history"
    )
    private val ERROR_MARKERS = listOf(
        "history: not found",
        "history: command not found",
        "fc: not found",
        "fc: command not found",
        "no such file or directory",
        "permission denied"
    )
    private const val MAX_LINES = 1000
    private val ZSH_EXTENDED = Regex("^:\\s*(\\d+):\\d+;(.*)$")
    private val BASH_TIMESTAMP = Regex("^#(\\d{9,})$")
    private val BASH_NUMBERED = Regex("^\\s*\\d+\\s+(.*)$")
    private val HEREDOC = Regex("<<-?\\s*(['\"]?)([A-Za-z_][A-Za-z0-9_]*)\\1")

    data class RemoteHistory(val items: List<IncomingHistory>, val source: String) {
        val commands: List<String>
            get() = items.map { it.cmd }
    }

    /** Fetches live shell history and on-disk history files in one pass. */
    fun collect(client: SftpClient): RemoteHistory {
        val items = mutableListOf<IncomingHistory>()
        val names = mutableListOf<String>()

        var execFailed = false
        for (command in listOf("history 1", "fc -ln 1", "history")) {
            if (execFailed) break
            val output = runCatching { client.exec(command) }.getOrElse {
                execFailed = true
                ""
            }
            val cleaned = cleanHistoryCommands(output)
            if (cleaned.isNotEmpty()) {
                items += cleaned.map { IncomingHistory(it, ts = null, source = "remote") }
                names += "shell:$command"
                break
            }
        }

        for (name in HISTORY_FILES) {
            for (homeDir in candidateHomes(client)) {
                val path = SftpPaths.joinRemote(homeDir, name)
                val info = runCatching { client.stat(path) }.getOrNull() ?: continue
                if (info.isDir || info.size <= 0 || info.size > 10L * 1024 * 1024) continue
                val bytes = runCatching { client.readFile(path) }.getOrNull() ?: continue
                val parsed = parseHistoryFile(decodeHistoryBytes(bytes), info.modified.takeIf { it > 0 })
                if (parsed.isNotEmpty()) {
                    items += parsed
                    names += path
                }
            }
        }

        return RemoteHistory(
            items = dedupe(items),
            source = names.distinct().joinToString("；")
        )
    }

    fun decodeHistoryBytes(bytes: ByteArray): String {
        return runCatching { String(bytes, Charsets.UTF_8) }.getOrElse {
            String(bytes, Charsets.ISO_8859_1)
        }
    }

    /**
     * Parses a history file. Supports zsh extended format (`: <epoch>:<elapsed>;cmd`),
     * bash HISTTIMEFORMAT `#<epoch>` markers, and plain files (timestamp falls back to
     * the file's modification time).
     */
    fun parseHistoryFile(raw: String, fileMtimeMs: Long?): List<IncomingHistory> {
        val result = mutableListOf<IncomingHistory>()
        var pendingTs: Long? = null
        var current = StringBuilder()
        var currentTs: Long? = null
        var hasCurrent = false
        val heredocDelimiters = ArrayDeque<String>()

        fun flush() {
            val cmd = current.toString().trim()
            current = StringBuilder()
            hasCurrent = false
            heredocDelimiters.clear()
            if (cmd.isNullOrBlank()) return
            if (ERROR_MARKERS.any { cmd.contains(it, ignoreCase = true) }) return
            result += IncomingHistory(cmd, currentTs ?: fileMtimeMs, "remote")
        }

        for (rawLine in raw.lineSequence()) {
            var line = rawLine.trimEnd('\r')
            if (!hasCurrent) {
                if (line.isBlank()) continue
                val bashMatch = BASH_TIMESTAMP.matchEntire(line.trim())
                if (bashMatch != null) {
                    pendingTs = bashMatch.groupValues[1].toLongOrNull()?.times(1000)
                    continue
                }
                ZSH_EXTENDED.matchEntire(line.trim())?.let { match ->
                    pendingTs = match.groupValues[1].toLongOrNull()?.times(1000)
                    line = match.groupValues[2]
                }
                current = StringBuilder(line.trimEnd())
                currentTs = pendingTs
                pendingTs = null
                hasCurrent = true
                heredocDelimiters.clear()
                heredocDelimiters.addAll(heredocDelimitersOf(line))
            } else if (heredocDelimiters.isNotEmpty()) {
                // Body of a here-document: keep every line until the closing delimiter.
                current.append('\n').append(line)
                if (line.trim() == heredocDelimiters.first()) {
                    heredocDelimiters.removeFirst()
                }
            } else {
                if (line.isBlank()) {
                    flush()
                    continue
                }
                // Backslash continuation or pasted multi-line command.
                current.append('\n').append(line)
            }
            if (hasCurrent && heredocDelimiters.isEmpty() && !current.endsWith("\\")) {
                flush()
            }
        }
        flush()
        return result.take(MAX_LINES)
    }

    private fun heredocDelimitersOf(line: String): List<String> =
        HEREDOC.findAll(line).map { it.groupValues[2] }.toList()

    /** Cleans numbered output of `history` / `fc`, preserving multi-line commands. */
    fun cleanHistoryCommands(raw: String): List<String> {
        val lines = mutableListOf<String>()
        for (entry in raw.lineSequence()) {
            var line = entry.trimEnd('\r')
            ZSH_EXTENDED.matchEntire(line.trim())?.let { match ->
                line = match.groupValues[2]
            }
            BASH_NUMBERED.matchEntire(line)?.let { match ->
                line = match.groupValues[1]
            }
            line = line.trim()
            if (line.isEmpty()) continue
            if (ERROR_MARKERS.any { line.contains(it, ignoreCase = true) }) continue
            val previous = lines.lastOrNull()
            if (previous != null && previous.endsWith("\\")) {
                lines[lines.lastIndex] = previous + "\n" + line
            } else {
                lines += line
            }
            if (lines.size >= MAX_LINES) break
        }
        return lines
    }

    fun cleanHistory(raw: String): String = cleanHistoryCommands(raw).joinToString("\n")

    fun merge(sources: List<String>): String {
        val result = mutableListOf<String>()
        for (source in sources) {
            for (line in source.lineSequence()) {
                val clean = line.trim()
                if (clean.isEmpty()) continue
                if (result.lastOrNull() == clean) continue
                result += clean
                if (result.size >= MAX_LINES) return result.joinToString("\n")
            }
        }
        return result.joinToString("\n")
    }

    /** Deduplicates by command text, preferring an entry that has a real timestamp. */
    private fun dedupe(items: List<IncomingHistory>): List<IncomingHistory> {
        val map = LinkedHashMap<String, IncomingHistory>()
        for (item in items) {
            val cmd = item.cmd.trim()
            if (cmd.isBlank()) continue
            val prev = map[cmd]
            map[cmd] = if (prev == null) {
                item.copy(cmd = cmd)
            } else {
                val ts = listOfNotNull(prev.ts, item.ts).maxOrNull()
                prev.copy(ts = ts)
            }
        }
        return map.values.toList().take(MAX_LINES)
    }

    private fun candidateHomes(client: SftpClient): List<String> {
        val homes = linkedSetOf<String>()
        if (client.home.isNotBlank()) homes += SftpPaths.normalize(client.home)
        if (client.cwd.isNotBlank()) homes += SftpPaths.normalize(client.cwd)
        val shellHome = runCatching { client.exec("printf %s \"\$HOME\"") }.getOrNull().orEmpty().trim()
        if (shellHome.startsWith("/") || Regex("^[A-Za-z]:[\\\\/]").matches(shellHome)) {
            homes += SftpPaths.normalize(shellHome)
        }
        return homes.toList()
    }
}
