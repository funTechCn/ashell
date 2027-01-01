package com.ashell.data

/** Detects whether remote bytes are safe to treat as editable UTF-8 text. */
object TextFileTools {
    fun decode(bytes: ByteArray, maxBytes: Int = 2 * 1024 * 1024): String? {
        if (bytes.size > maxBytes) return null
        if (bytes.isEmpty()) return ""
        if (bytes.contains(0.toByte())) return null
        val text = runCatching { String(bytes, Charsets.UTF_8) }.getOrNull() ?: return null
        var control = 0
        for (ch in text) {
            if (Character.isISOControl(ch) && ch != '\n' && ch != '\r' && ch != '\t') control++
        }
        if (control * 50 > text.length) return null
        return text
    }

    fun normalizeLineEndings(text: String): String =
        text.replace("\r\n", "\n").replace('\r', '\n')
}
