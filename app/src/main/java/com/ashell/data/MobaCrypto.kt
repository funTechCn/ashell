package com.ashell.data

import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec

/**
 * MobaXterm's master-password format:
 *
 *  - Master-password format: SHA-512(master)[0..31] is an AES-256 key, the IV is
 *    AES-ECB(key, 0^16), and the payload is AES-CFB8 encrypted then Base64 encoded.
 *
 * The implementation is pure JVM so the same code can be unit tested on a desktop.
 */
object MobaCrypto {
    private val GB18030: Charset = Charset.forName("GB18030")

    fun decryptMaster(ciphertext: String, masterPassword: String): String? {
        val normalized = ciphertext.trim()
        if (normalized.isEmpty()) return null
        val encrypted = try {
            Base64.getDecoder().decode(normalized)
        } catch (_: IllegalArgumentException) {
            return null
        }
        if (encrypted.isEmpty()) return null

        for (passwordBytes in masterPasswordEncodings(masterPassword)) {
            val plain = try {
                decryptCfb8(masterKey(passwordBytes), encrypted)
            } catch (_: Exception) {
                null
            } ?: continue
            decodeLikelyPassword(plain)?.let { return it }
        }
        return null
    }

    private fun masterPasswordEncodings(password: String): List<ByteArray> {
        val candidates = listOf(
            password.toByteArray(StandardCharsets.UTF_8),
            password.toByteArray(GB18030),
            password.toByteArray(StandardCharsets.ISO_8859_1)
        )
        return candidates.distinctBy { it.toList() }
    }

    private fun masterKey(passwordBytes: ByteArray): ByteArray =
        MessageDigest.getInstance("SHA-512").digest(passwordBytes).copyOf(32)

    private fun decryptCfb8(key: ByteArray, ciphertext: ByteArray): ByteArray {
        // JCA implementations on Android do not all expose "AES/CFB8/NoPadding".
        // Implement CFB8 from the universal AES/ECB primitive instead.
        val aes = Cipher.getInstance("AES/ECB/NoPadding")
        aes.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"))
        val shift = aes.doFinal(ByteArray(16))
        val plain = ByteArray(ciphertext.size)
        for (i in ciphertext.indices) {
            val stream = aes.doFinal(shift)
            val c = ciphertext[i].toInt() and 0xFF
            plain[i] = ((stream[0].toInt() and 0xFF) xor c).toByte()
            System.arraycopy(shift, 1, shift, 0, 15)
            shift[15] = ciphertext[i]
        }
        return plain
    }

    private fun decodeLikelyPassword(bytes: ByteArray): String? {
        if (bytes.isEmpty() || bytes.size > 4096) return null
        val utf8 = strictDecode(bytes, StandardCharsets.UTF_8)
        if (utf8 != null && isPrintablePassword(utf8)) return utf8
        val gb = strictDecode(bytes, GB18030)
        if (gb != null && isPrintablePassword(gb)) return gb
        return null
    }

    private fun strictDecode(bytes: ByteArray, charset: Charset): String? {
        return try {
            charset.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes))
                .toString()
        } catch (_: Exception) {
            null
        }
    }

    private fun isPrintablePassword(value: String): Boolean {
        if (value.isEmpty()) return false
        var i = 0
        while (i < value.length) {
            val cp = value.codePointAt(i)
            if (Character.isISOControl(cp) || cp == 0xFFFD) return false
            i += Character.charCount(cp)
        }
        return true
    }
}
