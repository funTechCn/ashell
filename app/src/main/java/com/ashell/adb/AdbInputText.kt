package com.ashell.adb

/**
 * Builds an `input text` shell command for the ADB remote control's text input.
 * Android's `input text` uses `%s` for spaces and `%%` for a literal percent;
 * the payload is additionally single-quoted so shell metacharacters stay inert.
 */
object AdbInputText {
    fun command(text: String): String? {
        val normalized = text.replace("\r\n", "\n").replace('\r', '\n').replace('\n', ' ')
        if (normalized.isBlank()) return null
        val encoded = buildString(normalized.length) {
            for (ch in normalized) {
                when (ch) {
                    ' ' -> append("%s")
                    '%' -> append("%%")
                    '\'' -> append("'\\''")
                    else -> append(ch)
                }
            }
        }
        return "input text '$encoded'"
    }
}
