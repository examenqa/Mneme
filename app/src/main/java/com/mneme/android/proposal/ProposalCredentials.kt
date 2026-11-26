package com.mneme.android.proposal

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal fun isInstallationToken(value: String): Boolean =
    Regex("[A-Za-z0-9_-]{42}[AEIMQUYcgkosw048]").matches(value)

internal class ProposalCredentials(context: Context) {
    private val file = AtomicFile(File(context.noBackupFilesDir, "proposal-installation"))
    val enrolled: Boolean get() = file.baseFile.isFile

    @Synchronized
    fun save(token: String) {
        require(isInstallationToken(token))
        val vault = keyStore()
        val secret = vault.getKey(KEY_ALIAS, null) as? SecretKey ?: generateKey()
        val cipher = Cipher.getInstance(CIPHER)
        cipher.init(Cipher.ENCRYPT_MODE, secret)
        check(cipher.iv.size == IV_BYTES)
        val encrypted = byteArrayOf(VERSION) + cipher.iv + cipher.doFinal(token.encodeToByteArray())
        val output = file.startWrite()
        try {
            output.write(encrypted)
            output.fd.sync()
            file.finishWrite(output)
        } catch (failure: Exception) {
            file.failWrite(output)
            throw failure
        }
        check(read() == token)
    }

    @Synchronized
    fun read(): String? = try {
        val record = file.openRead().use { input ->
            val buffer = ByteArray(RECORD_BYTES + 1)
            var filled = 0
            while (filled < buffer.size) {
                val count = input.read(buffer, filled, buffer.size - filled)
                if (count == -1) break
                filled += count
            }
            buffer.copyOf(filled)
        }
        if (record.size != RECORD_BYTES || record[0] != VERSION) null
        else {
            val secret = keyStore().getKey(KEY_ALIAS, null) as? SecretKey
            if (secret == null) null else {
                val cipher = Cipher.getInstance(CIPHER)
                cipher.init(Cipher.DECRYPT_MODE, secret, GCMParameterSpec(128, record, 1, IV_BYTES))
                cipher.doFinal(record, 1 + IV_BYTES, RECORD_BYTES - 1 - IV_BYTES)
                    .decodeToString(throwOnInvalidSequence = true)
                    .takeIf(::isInstallationToken)
            }
        }
    } catch (_: Exception) {
        null
    }

    @Synchronized
    fun clear() {
        file.delete()
        keyStore().deleteEntry(KEY_ALIAS)
        check(!enrolled)
    }

    private fun keyStore(): KeyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }

    private fun generateKey(): SecretKey =
        KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE).run {
            init(
                KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build(),
            )
            generateKey()
        }

    private companion object {
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val KEY_ALIAS = "mneme-proposal-installation"
        const val CIPHER = "AES/GCM/NoPadding"
        const val VERSION: Byte = 1
        const val IV_BYTES = 12
        const val RECORD_BYTES = 1 + IV_BYTES + 43 + 16
    }
}
