package com.ashell.sftp

object SftpPaths {
    /** Expands a leading ~ and normalizes separators, . and .. entries. */
    fun normalize(input: String, cwd: String = "/", home: String = "/"): String {
        var raw = input.trim().ifEmpty { cwd }
        // SFTP always uses forward slashes, including for Windows drive paths.
        val windows = isWindowsDrive(raw) || isWindowsDrive(cwd)
        raw = raw.replace('\\', '/')
        val drive = if (windows && raw.length >= 2 && raw[1] == ':') {
            raw.take(2)
        } else {
            ""
        }
        val base = when {
            raw.startsWith("/") -> raw
            drive.isNotEmpty() && raw.drop(2).trimStart('/').isNotEmpty() -> raw
            raw.startsWith("~") -> joinRemote(home, raw.removePrefix("~").trimStart('/'))
            else -> joinRemote(cwd, raw)
        }

        val absolute = base.startsWith("/") || drive.isNotEmpty()
        val baseDrive = if (windows && base.length >= 2 && base[1] == ':') {
            base.take(2)
        } else {
            ""
        }
        var body = base.removePrefix(baseDrive)
        val parts = mutableListOf<String>()
        for (segment in body.split('/')) {
            when (segment) {
                "", "." -> Unit
                ".." -> {
                    if (parts.isNotEmpty() && parts.last() != "..") parts.removeAt(parts.lastIndex)
                    else if (!absolute) parts.add("..")
                }
                else -> parts.add(segment)
            }
        }
        body = if (absolute) "/" + parts.joinToString("/") else parts.joinToString("/")
        return (baseDrive + body).ifEmpty { "/" }
    }

    fun joinRemote(dir: String, name: String): String {
        val cleanDir = dir.trim().trimEnd('/', '\\')
        val cleanName = name.trim().trimStart('/', '\\')
        if (cleanName.isEmpty() || cleanName == ".") return cleanDir.ifEmpty { "/" }
        if (cleanName == "..") return parent(cleanDir.ifEmpty { "/" })
        val normalizedDir = cleanDir.replace('\\', '/')
        return normalizedDir + "/" + cleanName.replace('\\', '/')
    }

    fun parent(path: String): String {
        val normalized = path.trim().replace('\\', '/').trimEnd('/')
        if (normalized.isEmpty()) return "/"
        val idx = normalized.lastIndexOf('/')
        if (idx <= 0) return if (normalized.length == 2 && normalized[1] == ':') "$normalized/" else "/"
        return normalized.substring(0, idx)
    }

    fun name(path: String): String {
        val normalized = path.trim().replace('\\', '/').trimEnd('/')
        val idx = normalized.lastIndexOf('/')
        return if (idx < 0) normalized else normalized.substring(idx + 1)
    }

    fun isWindowsDrive(path: String): Boolean =
        path.length >= 2 && path[0].isLetter() && path[1] == ':'

    /** Candidate MobaXterm.ini locations under a remote home or config directory. */
    fun candidateIniPaths(cwd: String, home: String): List<String> = buildList {
        val roots = linkedSetOf(
            home,
            cwd,
            joinRemote(home, "Documents/MobaXterm"),
            joinRemote(home, "MobaXterm"),
            joinRemote(home, "soft/MobaXterm_Portable_v24.2"),
            "D:/soft/MobaXterm_Portable_v24.2/MobaXterm.ini",
            "C:/Program Files/Mobatek/MobaXterm/MobaXterm.ini"
        )
        for (root in roots) {
            if (root.endsWith(".ini", ignoreCase = true)) {
                add(root)
            } else {
                add(joinRemote(root, "MobaXterm.ini"))
            }
        }
    }.distinct()

    fun isHistoryFile(name: String): Boolean {
        val lower = name.lowercase()
        return lower == ".bash_history" || lower == ".zsh_history" ||
            lower == ".sh_history" || lower == ".history" ||
            lower == ".ash_history" || lower.endsWith("_history") ||
            lower.startsWith("history")
    }
}
