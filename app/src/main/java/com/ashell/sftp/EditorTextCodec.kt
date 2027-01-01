package com.ashell.sftp

import com.ashell.data.TextFileTools
import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

/**
 * Pure text codec used by the remote text editor. Kept free of Android types so that
 * encoding detection, newline conversion and re-encoding can be unit tested on the JVM.
 */
object EditorTextCodec {
    /** Returns a charset name that can round-trip the bytes without losing characters. */
    fun detectEncoding(bytes: ByteArray): String {
        if (bytes.size >= 2) {
            if (bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) return "UTF-16LE"
            if (bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) return "UTF-16BE"
        }
        val utf8 = runCatching {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes))
        }.getOrNull()
        if (utf8 != null) return "UTF-8"
        return "GB18030"
    }

    /** Detects the dominant line ending of the decoded remote text. */
    fun detectLineEnding(text: String): LineEnding =
        if (text.contains("\r\n")) LineEnding.CRLF else LineEnding.LF

    /** Decodes bytes, drops a leading BOM and normalizes newlines for editing. */
    fun decode(bytes: ByteArray, encoding: String): String {
        val text = String(bytes, Charset.forName(encoding))
        return TextFileTools.normalizeLineEndings(text.removePrefix("\uFEFF"))
    }

    /** Normalizes editor text (which always uses LF) and encodes it for the remote file. */
    fun encodeForSave(text: String, encoding: String, lineEnding: LineEnding): ByteArray {
        val normalized = TextFileTools.normalizeLineEndings(text)
        val output = normalized.replace("\n", lineEnding.sequence)
        return output.toByteArray(Charset.forName(encoding))
    }
}
