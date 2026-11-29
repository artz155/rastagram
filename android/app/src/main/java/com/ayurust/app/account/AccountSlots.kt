package com.ayurust.app.account

import android.content.Context
import android.content.SharedPreferences
import java.io.File

/**
 * Persistent account-slot registry backed by the `ayu_accounts` preferences.
 *
 * Slot 0 is special for compatibility: it uses the pre-multi-account files
 * (`filesDir/telegram.session` and `databases/ayurust.db`) and the original
 * `session_key` preference. Higher slots live under their own id everywhere:
 * `filesDir/accounts/<slot>/telegram.session`, `databases/ayurust-<slot>.db`
 * and `session_key.<slot>`. Nothing is moved during migration.
 *
 * Deleting a slot removes its session file and local database explicitly:
 * Telegram logout only revokes the auth key and leaves the file behind.
 */
class AccountSlots(context: Context) {
    private val appContext = context.applicationContext
    private val preferences =
        appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun state(): AccountRegistryState {
        val ids = preferences.getStringSet(KEY_SLOTS, null)
            ?.mapNotNull { value -> value.toIntOrNull() }
            ?.filter { id -> id in AccountRegistry.SLOT_IDS }
            .orEmpty()
            .distinct()
            .sorted()
        val stored = if (ids.isEmpty()) {
            null
        } else {
            AccountRegistryState(
                activeSlot = preferences.getInt(KEY_ACTIVE_SLOT, 0),
                slots = ids.map { id ->
                    AccountSlot(
                        id = id,
                        userId = preferences.getLong(KEY_USER_ID + id, 0L)
                            .takeIf { it > 0L },
                        name = preferences.getString(KEY_NAME + id, null),
                        username = preferences.getString(KEY_USERNAME + id, null),
                        phone = preferences.getString(KEY_PHONE + id, null),
                        authorized = preferences.getBoolean(KEY_AUTHORIZED + id, false),
                    )
                },
            )
        }
        return AccountRegistry.migrate(stored)
    }

    /** Slot the running process should bind its bridge/session/database to. */
    val activeSlot: Int get() = state().activeSlot

    /** Adds a free slot and makes it active; null when all five are taken. */
    fun addAccount(): Int? {
        val next = AccountRegistry.addAccount(state()) ?: return null
        write(next)
        return next.activeSlot
    }

    fun switchTo(slot: Int): Boolean {
        val next = AccountRegistry.switchTo(state(), slot) ?: return false
        write(next)
        return true
    }

    /**
     * Removes a non-active slot and its on-disk data. Returns false for the
     * active slot or an unknown id.
     */
    fun removeAccount(slot: Int): Boolean {
        val next = AccountRegistry.removeAccount(state(), slot) ?: return false
        write(next)
        deleteSlotData(slot)
        return true
    }

    fun recordAuthorized(
        slot: Int,
        userId: Long? = null,
        name: String? = null,
        username: String? = null,
        phone: String? = null,
    ): AccountRegistryState {
        val next = AccountRegistry.recordAuthorized(
            state = state(),
            slot = slot,
            userId = userId,
            name = name,
            username = username,
            phone = phone,
        )
        write(next)
        return next
    }

    fun setAuthorized(slot: Int, authorized: Boolean): AccountRegistryState {
        val next = AccountRegistry.setAuthorized(state(), slot, authorized)
        write(next)
        return next
    }

    /** MTProto session file of [slot]; slot 0 keeps the legacy location. */
    fun sessionFile(slot: Int = activeSlot): File =
        if (slot <= LEGACY_SLOT) {
            File(appContext.filesDir, LEGACY_SESSION)
        } else {
            File(appContext.filesDir, "accounts/$slot/telegram.session")
        }

    /** Local cache database of [slot]; slot 0 keeps the legacy file name. */
    fun databaseFile(slot: Int = activeSlot): File =
        if (slot <= LEGACY_SLOT) {
            appContext.getDatabasePath(LEGACY_DATABASE)
        } else {
            appContext.getDatabasePath("ayurust-$slot.db")
        }

    private fun write(state: AccountRegistryState) {
        val editor = preferences.edit()
        editor.putInt(KEY_ACTIVE_SLOT, state.activeSlot)
        editor.putStringSet(
            KEY_SLOTS,
            state.slots.mapTo(HashSet()) { slot -> slot.id.toString() },
        )
        state.slots.forEach { slot ->
            editor.putBoolean(KEY_AUTHORIZED + slot.id, slot.authorized)
            val userId = slot.userId
            if (userId == null) editor.remove(KEY_USER_ID + slot.id)
            else editor.putLong(KEY_USER_ID + slot.id, userId)
            putOrRemove(editor, KEY_NAME + slot.id, slot.name)
            putOrRemove(editor, KEY_USERNAME + slot.id, slot.username)
            putOrRemove(editor, KEY_PHONE + slot.id, slot.phone)
        }
        editor.apply()
    }

    private fun putOrRemove(
        editor: SharedPreferences.Editor,
        key: String,
        value: String?,
    ) {
        if (value == null) editor.remove(key) else editor.putString(key, value)
    }

    private fun deleteSlotData(slot: Int) {
        val sessionFile = sessionFile(slot)
        runCatching {
            sessionFile.delete()
            // Only the per-slot directory is empty and removable; slot 0 lives
            // in filesDir itself, which must never be deleted.
            if (slot > LEGACY_SLOT) sessionFile.parentFile?.delete()
        }
        val databaseFile = databaseFile(slot)
        runCatching {
            listOf("", "-wal", "-shm", "-journal").forEach { suffix ->
                File(databaseFile.path + suffix).delete()
            }
        }
        preferences.edit()
            .remove(KEY_USER_ID + slot)
            .remove(KEY_NAME + slot)
            .remove(KEY_USERNAME + slot)
            .remove(KEY_PHONE + slot)
            .remove(KEY_AUTHORIZED + slot)
            .apply()
    }

    private companion object {
        const val PREFS = "ayu_accounts"
        const val KEY_SLOTS = "slots"
        const val KEY_ACTIVE_SLOT = "activeSlot"
        const val KEY_USER_ID = "user_id."
        const val KEY_NAME = "name."
        const val KEY_USERNAME = "username."
        const val KEY_PHONE = "phone."
        const val KEY_AUTHORIZED = "authorized."
        const val LEGACY_SLOT = 0
        const val LEGACY_SESSION = "telegram.session"
        const val LEGACY_DATABASE = "ayurust.db"
    }
}
