package com.ahmadelmacho.nida.core

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

object SecretBox {
    private const val ANDROID_KEYSTORE = "AndroidKeyStore"
    private const val KEY_ALIAS = "nida_sync_master_key_v1"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val GCM_TAG_BITS = 128
    private const val KEY_SIZE_BITS = 256
    const val ENVELOPE_PREFIX = "enc:v1:"

    private val BASE64_SEGMENT_REGEX = Regex("^[A-Za-z0-9+/]+={0,2}$")

    fun parseEnvelope(payload: String): Pair<String, String>? {
        if (!payload.startsWith(ENVELOPE_PREFIX)) {
            return null
        }
        val body = payload.substring(ENVELOPE_PREFIX.length)
        val firstColon = body.indexOf(':')
        if (firstColon <= 0 || firstColon == body.lastIndex) {
            return null
        }
        if (body.indexOf(':', firstColon + 1) >= 0) {
            return null
        }
        val ivBase64 = body.substring(0, firstColon)
        val ciphertextBase64 = body.substring(firstColon + 1)
        if (!BASE64_SEGMENT_REGEX.matches(ivBase64) || !BASE64_SEGMENT_REGEX.matches(ciphertextBase64)) {
            return null
        }
        return ivBase64 to ciphertextBase64
    }

    fun encrypt(plaintext: String): String {
        return runCatching {
            val key = getOrCreateSecretKey() ?: return plaintext
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, key)
            val iv = cipher.iv
            val ciphertext = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
            val ivBase64 = Base64.encodeToString(iv, Base64.NO_WRAP)
            val ciphertextBase64 = Base64.encodeToString(ciphertext, Base64.NO_WRAP)
            "$ENVELOPE_PREFIX$ivBase64:$ciphertextBase64"
        }.getOrElse { plaintext }
    }

    fun decrypt(payload: String): String? {
        val (ivBase64, ciphertextBase64) = parseEnvelope(payload) ?: return null
        return runCatching {
            val key = getExistingSecretKey() ?: return null
            val iv = Base64.decode(ivBase64, Base64.NO_WRAP)
            val ciphertext = Base64.decode(ciphertextBase64, Base64.NO_WRAP)
            if (iv.isEmpty() || ciphertext.isEmpty()) {
                return null
            }
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
            String(cipher.doFinal(ciphertext), Charsets.UTF_8)
        }.getOrNull()
    }

    @Synchronized
    private fun getExistingSecretKey(): SecretKey? {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        return keyStore.getKey(KEY_ALIAS, null) as? SecretKey
    }

    @Synchronized
    private fun getOrCreateSecretKey(): SecretKey? {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) {
            return existing
        }
        val keyGenerator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(KEY_SIZE_BITS)
            .setRandomizedEncryptionRequired(true)
            .build()
        keyGenerator.init(spec)
        return keyGenerator.generateKey()
    }
}
