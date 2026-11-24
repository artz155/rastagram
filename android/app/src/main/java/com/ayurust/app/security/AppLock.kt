package com.ayurust.app.security

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * PIN app lock. The PIN itself is never stored: a random 16-byte salt and a
 * PBKDF2-HMAC-SHA256 hash (120k iterations) are kept in a private
 * SharedPreferences file, and verification compares digests in constant time.
 *
 * The lock state is a process-wide observable so the Compose gate and the
 * lifecycle observer share it without a ViewModel.
 */
class AppLock(context: Context) {

    private val prefs: SharedPreferences =
        context.getSharedPreferences("app_lock", Context.MODE_PRIVATE)

    /** True while the app should be locked (enabled and not yet unlocked). */
    var locked: Boolean by mutableStateOf(prefs.getBoolean(KEY_ENABLED, false))
        private set

    val isEnabled: Boolean
        get() = prefs.getBoolean(KEY_ENABLED, false)

    fun setPin(pin: String) {
        require(pin.length in 4..8 && pin.all(Char::isDigit)) { "PIN must be 4-8 digits" }
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val hash = derive(pin, salt)
        prefs.edit()
            .putString(KEY_SALT, salt.toHex())
            .putString(KEY_HASH, hash.toHex())
            .putBoolean(KEY_ENABLED, true)
            .apply()
        locked = false
    }

    fun verify(pin: String): Boolean {
        val salt = prefs.getString(KEY_SALT, null)?.hexToBytes() ?: return false
        val expected = prefs.getString(KEY_HASH, null)?.hexToBytes() ?: return false
        val actual = derive(pin, salt)
        return MessageDigest.isEqual(expected, actual)
    }

    /** Clears the stored hash and unlocks; used when the user turns the lock off. */
    fun disable() {
        prefs.edit().clear().apply()
        locked = false
    }

    /** Called when the app goes to the background. */
    fun lockIfEnabled() {
        if (isEnabled) locked = true
    }

    fun unlock() {
        locked = false
    }

    private fun derive(pin: String, salt: ByteArray): ByteArray {
        val spec = PBEKeySpec(pin.toCharArray(), salt, ITERATIONS, 256)
        return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            .generateSecret(spec)
            .encoded
    }

    private fun ByteArray.toHex(): String = joinToString("") { byte ->
        "%02x".format(byte)
    }

    private fun String.hexToBytes(): ByteArray =
        chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    private companion object {
        const val KEY_ENABLED = "enabled"
        const val KEY_SALT = "salt"
        const val KEY_HASH = "hash"
        const val ITERATIONS = 120_000
    }
}
