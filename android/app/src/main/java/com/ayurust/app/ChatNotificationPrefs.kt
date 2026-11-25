package com.ayurust.app

import android.content.Context

/**
 * Per-chat notification overrides. Only the two local knobs that do not need a
 * server round-trip live here: whether the alert makes a sound and whether it
 * vibrates. Muting a chat is a server setting handled by the core.
 */
class ChatNotificationPrefs(context: Context) {

    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun sound(chatId: Long): Boolean = prefs.getBoolean("sound_$chatId", true)

    fun vibration(chatId: Long): Boolean = prefs.getBoolean("vibration_$chatId", true)

    fun setSound(chatId: Long, value: Boolean) {
        prefs.edit().putBoolean("sound_$chatId", value).apply()
    }

    fun setVibration(chatId: Long, value: Boolean) {
        prefs.edit().putBoolean("vibration_$chatId", value).apply()
    }

    private companion object {
        const val PREFS = "chat_notifications"
    }
}
