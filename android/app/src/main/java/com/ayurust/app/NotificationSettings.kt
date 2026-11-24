package com.ayurust.app

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * User-facing notification preferences shared by
 * [com.ayurust.app.ui.SettingsScreen] and [UpdateService]. Values are cached as
 * Compose state so the settings UI and the background sync loop observe the
 * same single instance, and every setter persists the new value to a private
 * SharedPreferences file.
 */
class NotificationSettings(context: Context) {

    private val prefs: SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /** Master switch for per-chat notifications posted by [UpdateService]. */
    var enabled: Boolean by mutableStateOf(prefs.getBoolean(KEY_ENABLED, true))
        private set

    /** When false, notifications only say "New message" instead of the text. */
    var previewText: Boolean by mutableStateOf(prefs.getBoolean(KEY_PREVIEW_TEXT, true))
        private set

    /** When true, alerts are posted only while the device screen is off. */
    var alertsOnlyWhenScreenOff: Boolean by mutableStateOf(
        prefs.getBoolean(KEY_SCREEN_OFF_ONLY, false),
    )
        private set

    fun updateEnabled(value: Boolean) {
        enabled = value
        prefs.edit().putBoolean(KEY_ENABLED, value).apply()
    }

    fun updatePreviewText(value: Boolean) {
        previewText = value
        prefs.edit().putBoolean(KEY_PREVIEW_TEXT, value).apply()
    }

    fun updateAlertsOnlyWhenScreenOff(value: Boolean) {
        alertsOnlyWhenScreenOff = value
        prefs.edit().putBoolean(KEY_SCREEN_OFF_ONLY, value).apply()
    }

    private companion object {
        const val PREFS_NAME = "notification_settings"
        const val KEY_ENABLED = "enabled"
        const val KEY_PREVIEW_TEXT = "preview_text"
        const val KEY_SCREEN_OFF_ONLY = "screen_off_only"
    }
}
