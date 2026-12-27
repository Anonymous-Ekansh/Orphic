package org.aura.player

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import org.aura.core.SecretCipher
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Hardware-backed (where supported) Android Keystore AES-256-GCM cipher for optional account credentials.
 * Format: `[1-byte ivLength][iv bytes][ciphertext + 128-bit GCM auth tag]`.
 */
class KeystoreCipher : SecretCipher {
    private val keyStore: KeyStore = KeyStore.getInstance(PROVIDER).apply { load(null) }

    private fun getOrCreateKey(): SecretKey {
        (keyStore.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.secretKey?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, PROVIDER)
        val spec = KeyGenParameterSpec.Builder(
            ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setRandomizedEncryptionRequired(true)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }

    override fun encrypt(plain: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val iv = cipher.iv
        val sealed = cipher.doFinal(plain)
        return ByteArray(1 + iv.size + sealed.size).also { out ->
            out[0] = iv.size.toByte()
            iv.copyInto(out, destinationOffset = 1)
            sealed.copyInto(out, destinationOffset = 1 + iv.size)
        }
    }

    override fun decrypt(sealed: ByteArray): ByteArray {
        require(sealed.size > 1 + 12) { "Ciphertext truncated" }
        val ivLength = sealed[0].toInt() and 0xff
        require(ivLength in 12..16 && sealed.size > 1 + ivLength) { "Invalid IV length" }
        val iv = sealed.copyOfRange(1, 1 + ivLength)
        val body = sealed.copyOfRange(1 + ivLength, sealed.size)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(128, iv))
        return cipher.doFinal(body)
    }

    private companion object {
        const val PROVIDER = "AndroidKeyStore"
        const val ALIAS = "orphic_auth_v1"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
    }
}
