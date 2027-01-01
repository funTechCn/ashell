package com.ashell.data

import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets

class IniSection(
    val name: String,
    val entries: List<Pair<String, String>>
) {
    fun get(key: String): String? = entries.firstOrNull { it.first == key }?.second
}

class MobaIniDocument(val sections: List<IniSection>) {
    fun section(name: String): IniSection? =
        sections.firstOrNull { it.name.equals(name, ignoreCase = true) }

    fun bookmarkSections(): List<IniSection> =
        sections.filter { BOOKMARK_SECTION.matches(it.name) }

    companion object {
        private val BOOKMARK_SECTION = Regex("^Bookmarks(?:_\\d+)?$", RegexOption.IGNORE_CASE)
    }
}

object MobaIniParser {
    private val GB18030: Charset = Charset.forName("GB18030")

    fun parse(bytes: ByteArray): MobaIniDocument = parse(decode(bytes))

    fun decode(bytes: ByteArray): String {
        if (bytes.size >= 3 &&
            bytes[0] == 0xEF.toByte() &&
            bytes[1] == 0xBB.toByte() &&
            bytes[2] == 0xBF.toByte()
        ) {
            return String(bytes, 3, bytes.size - 3, StandardCharsets.UTF_8)
        }
        if (bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) {
            return String(bytes, 2, bytes.size - 2, StandardCharsets.UTF_16LE)
        }
        if (bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) {
            return String(bytes, 2, bytes.size - 2, StandardCharsets.UTF_16BE)
        }

        // MobaXterm on a Chinese Windows installation writes ANSI/GBK.  Try strict
        // UTF-8 first, then fall back to GB18030 (a superset of GBK).
        return strictDecode(bytes, StandardCharsets.UTF_8)
            ?: strictDecode(bytes, GB18030)
            ?: String(bytes, GB18030)
    }

    private fun strictDecode(bytes: ByteArray, charset: Charset): String? {
        return try {
            val decoder = charset.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
            decoder.decode(ByteBuffer.wrap(bytes)).toString()
        } catch (_: Exception) {
            null
        }
    }

    fun parse(text: String): MobaIniDocument {
        val sections = mutableListOf<IniSection>()
        var currentName: String? = null
        var currentEntries = mutableListOf<Pair<String, String>>()

        fun flush() {
            val name = currentName ?: return
            sections += IniSection(name, currentEntries.toList())
        }

        var first = true
        for (rawLine in text.lineSequence()) {
            var line = rawLine
            if (first) {
                first = false
                if (line.startsWith("\uFEFF")) line = line.substring(1)
            }
            val trimmed = line.trim()
            if (trimmed.isEmpty()) continue
            if (trimmed.startsWith("[") && trimmed.endsWith("]") && trimmed.length >= 2) {
                flush()
                currentName = trimmed.substring(1, trimmed.length - 1).trim()
                currentEntries = mutableListOf()
                continue
            }
            if (trimmed.startsWith(";")) continue
            if (currentName == null) continue
            val eq = line.indexOf('=')
            if (eq <= 0) continue
            val key = line.substring(0, eq)
            val value = line.substring(eq + 1)
            currentEntries += key to value
        }
        flush()
        return MobaIniDocument(sections)
    }
}
