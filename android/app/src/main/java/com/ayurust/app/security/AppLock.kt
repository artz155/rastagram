package com.ayurust.app.security

import android.content.Context
import android.content.SharedPreferences
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * PIN app lock. The PIN itself is never stored: a random 16-byte salt and a
 * PBKDF2-HMAC-SHA256 hash (120k iterations) are kept in a private
 * SharedPreferences file, and verification compares digests in constant time.
 *
 * Failed verifications are throttled by [PinAttemptPolicy]: the counter and both
 * deadlines live in the same preferences file, so killing the process, swiping
 * the task away or rebooting does not clear a lockout. The expected digest is
 * compared on [Dispatchers.Default] so the 120k iterations never block the
 * Compose frame.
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

    /** Result of one verification attempt. */
    sealed interface PinResult {
        /** The PIN matched; the failure counter was reset. */
        data object Success : PinResult

        /** The PIN did not match; [remainingMillis] is nonzero when throttled. */
        data class Wrong(val remainingMillis: Long) : PinResult

        /** Too many failures; no digest was computed for this attempt. */
        data class Locked(val remainingMillis: Long) : PinResult
    }

    suspend fun setPin(pin: String) {
        require(pin.length in 4..8 && pin.all(Char::isDigit)) { "PIN must be 4-8 digits" }
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val hash = withContext(Dispatchers.Default) { derive(pin, salt) }
        prefs.edit()
            .putString(KEY_SALT, salt.toHex())
            .putString(KEY_HASH, hash.toHex())
            .putBoolean(KEY_ENABLED, true)
            .remove(KEY_FAILURES)
            .remove(KEY_UNTIL_ELAPSED)
            .remove(KEY_UNTIL_WALL)
            .remove(KEY_LOCKOUT)
            .remove(KEY_RECORDED_ELAPSED)
            .apply()
        locked = false
    }

    /**
     * Checks [pin] and updates the persistent throttle. Runs the KDF on a
     * background dispatcher; safe to call from the main thread.
     */
    suspend fun verify(pin: String): PinResult {
        val nowElapsed = SystemClock.elapsedRealtime()
        val nowWall = System.currentTimeMillis()
        val state = readAttemptState()
        val remaining = PinAttemptPolicy.remainingMillis(state, nowElapsed, nowWall)
        if (remaining > 0L) return PinResult.Locked(remaining)

        val matched = withContext(Dispatchers.Default) { matches(pin) }
        if (matched) {
            writeAttemptState(PinAttemptPolicy.recordSuccess(state))
            return PinResult.Success
        }
        val updated = PinAttemptPolicy.recordFailure(state, nowElapsed, nowWall)
        writeAttemptState(updated)
        return PinResult.Wrong(
            PinAttemptPolicy.remainingMillis(updated, nowElapsed, nowWall),
        )
    }

    /** Remaining lockout at this instant; `0` when an attempt may run. */
    fun remainingLockoutMillis(
        nowElapsed: Long = SystemClock.elapsedRealtime(),
        nowWall: Long = System.currentTimeMillis(),
    ): Long = PinAttemptPolicy.remainingMillis(readAttemptState(), nowElapsed, nowWall)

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

    private fun matches(pin: String): Boolean {
        val salt = prefs.getString(KEY_SALT, null)?.hexToBytes() ?: return false
        val expected = prefs.getString(KEY_HASH, null)?.hexToBytes() ?: return false
        val actual = derive(pin, salt)
        return MessageDigest.isEqual(expected, actual)
    }

    private fun readAttemptState(): PinAttemptState = PinAttemptState(
        failures = prefs.getInt(KEY_FAILURES, 0),
        untilElapsed = prefs.getLong(KEY_UNTIL_ELAPSED, 0L),
        untilWall = prefs.getLong(KEY_UNTIL_WALL, 0L),
        lockoutMillis = prefs.getLong(KEY_LOCKOUT, 0L),
        recordedElapsed = prefs.getLong(KEY_RECORDED_ELAPSED, 0L),
        wallHighWater = prefs.getLong(KEY_WALL_HIGH_WATER, 0L),
    )

    private fun writeAttemptState(state: PinAttemptState) {
        prefs.edit()
            .putInt(KEY_FAILURES, state.failures)
            .putLong(KEY_UNTIL_ELAPSED, state.untilElapsed)
            .putLong(KEY_UNTIL_WALL, state.untilWall)
            .putLong(KEY_LOCKOUT, state.lockoutMillis)
            .putLong(KEY_RECORDED_ELAPSED, state.recordedElapsed)
            .putLong(KEY_WALL_HIGH_WATER, state.wallHighWater)
            .apply()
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
        const val KEY_FAILURES = "attempt_failures"
        const val KEY_UNTIL_ELAPSED = "attempt_until_elapsed"
        const val KEY_UNTIL_WALL = "attempt_until_wall"
        const val KEY_LOCKOUT = "attempt_lockout_millis"
        const val KEY_RECORDED_ELAPSED = "attempt_recorded_elapsed"
        const val KEY_WALL_HIGH_WATER = "attempt_wall_high_water"
        const val ITERATIONS = 120_000
    }
}
