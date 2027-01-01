package com.ashell.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.File
import java.io.FileOutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Stores the imported vault as one AES-GCM encrypted blob.  The AES key lives in
 * Android Keystore and never leaves it.  The MobaXterm master password is only
 * stored here when the user explicitly enables one-tap SFTP sync and asks to remember it.
 */
class VaultStore(context: Context) {
    private val appContext = context.applicationContext
    private val vaultFile = File(appContext.filesDir, "vault.enc")
    private val tempFile = File(appContext.filesDir, "vault.enc.tmp")
    private val meta = appContext.getSharedPreferences("ashell_meta", Context.MODE_PRIVATE)

    val hasVault: Boolean
        get() = vaultFile.exists()

    @Synchronized
    fun load(): Vault? {
        if (!vaultFile.exists()) return null
        return try {
            val bytes = vaultFile.readBytes()
            if (bytes.size < 4 || bytes[0].toInt() != 1) return null
            val ivLength = bytes[1].toInt() and 0xFF
            if (ivLength !in 1..32 || bytes.size <= 2 + ivLength) return null
            val iv = bytes.copyOfRange(2, 2 + ivLength)
            val ciphertext = bytes.copyOfRange(2 + ivLength, bytes.size)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(128, iv))
            val json = String(cipher.doFinal(ciphertext), Charsets.UTF_8)
            VaultCodec.decode(json)
        } catch (_: Exception) {
            null
        }
    }

    @Synchronized
    fun save(vault: Vault) {
        val json = VaultCodec.encode(vault).toByteArray(Charsets.UTF_8)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val iv = cipher.iv
        val ciphertext = cipher.doFinal(json)
        val output = ByteArray(2 + iv.size + ciphertext.size)
        output[0] = 1
        output[1] = iv.size.toByte()
        System.arraycopy(iv, 0, output, 2, iv.size)
        System.arraycopy(ciphertext, 0, output, 2 + iv.size, ciphertext.size)

        FileOutputStream(tempFile).use { stream ->
            stream.write(output)
            stream.fd.sync()
        }
        try {
            Files.move(
                tempFile.toPath(),
                vaultFile.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE
            )
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(tempFile.toPath(), vaultFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    @Synchronized
    fun clear() {
        if (vaultFile.exists()) vaultFile.delete()
        if (tempFile.exists()) tempFile.delete()
        meta.edit().clear().apply()
    }

    private fun getOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }

        val generator = KeyGenerator.getInstance(
            KeyProperties.KEY_ALGORITHM_AES,
            "AndroidKeyStore"
        )
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setRandomizedEncryptionRequired(true)
                .build()
        )
        return generator.generateKey()
    }

    companion object {
        private const val KEY_ALIAS = "ashell_vault_key_v1"
    }
}
