package com.ayurust.app.security

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Stores the developer API id/hash in private preferences and encrypts the hash
 * with an Android Keystore key. The key never leaves the TEE/StrongBox-backed
 * keystore; the preference file only contains the ciphertext and IV.
 *
 * The MTProto session file is separate and contains auth keys; it stays in
 * app-private `filesDir` (not world-readable). Encrypting it at rest is tracked
 * in TODO.md because grammers rewrites the file on every session mutation.
 */
class SecretStore(context: Context) {
    private val preferences =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    var apiId: Int?
        get() = preferences.getInt(KEY_API_ID, 0).takeIf { it > 0 }
        set(value) {
            preferences.edit().apply {
                if (value == null) remove(KEY_API_ID) else putInt(KEY_API_ID, value)
            }.apply()
        }

    var apiHash: String?
        get() = preferences.getString(KEY_API_HASH, null)?.let(::decrypt)
        set(value) {
            preferences.edit().apply {
                if (value.isNullOrBlank()) {
                    remove(KEY_API_HASH)
                } else {
                    putString(KEY_API_HASH, encrypt(value.trim()))
                }
            }.apply()
        }

    val hasCredentials: Boolean
        get() = apiId != null && apiHash != null

    fun clear() {
        preferences.edit().clear().apply()
    }

    private fun encrypt(value: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val encrypted = cipher.doFinal(value.toByteArray(Charsets.UTF_8))
        val packed = cipher.iv + encrypted
        return Base64.encodeToString(packed, Base64.NO_WRAP)
    }

    private fun decrypt(value: String): String? {
        return try {
            val packed = Base64.decode(value, Base64.NO_WRAP)
            if (packed.size <= IV_BYTES) return null
            val iv = packed.copyOfRange(0, IV_BYTES)
            val ciphertext = packed.copyOfRange(IV_BYTES, packed.size)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(TAG_BITS, iv))
            String(cipher.doFinal(ciphertext), Charsets.UTF_8)
        } catch (error: Throwable) {
            Log.w(TAG, "Cannot decrypt api_hash; clearing credentials", error)
            preferences.edit().remove(KEY_API_HASH).apply()
            null
        }
    }

    private fun key(): SecretKey {
        val keyStore = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (keyStore.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry)?.let {
            return it.secretKey
        }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return generator.generateKey()
    }

    private companion object {
        const val TAG = "AyuSecretStore"
        const val KEYSTORE = "AndroidKeyStore"
        const val KEY_ALIAS = "ayu_api_credentials"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_BYTES = 12
        const val TAG_BITS = 128
        const val PREFS = "ayu_secrets"
        const val KEY_API_ID = "api_id"
        const val KEY_API_HASH = "api_hash"
    }
}
