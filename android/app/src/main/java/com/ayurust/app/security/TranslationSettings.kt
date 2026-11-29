package com.ayurust.app.security

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.ayurust.feature.chats.translate.TranslationConfig
import com.ayurust.feature.chats.translate.TranslationMode
import com.ayurust.feature.chats.translate.TranslationPolicy
import com.ayurust.feature.chats.translate.TranslationLanguages

/**
 * Translation preferences backed by SharedPreferences.
 *
 * The chat ViewModel reads the immutable [TranslationConfig] snapshot, while the
 * settings screen observes the Compose state properties. Values are validated on
 * every read, so a downgraded or hand-edited preference file never disables
 * translation for good: an unknown mode becomes [TranslationMode.AUTO] and an
 * unsupported language tag becomes the system language.
 */
class TranslationSettings(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences(GROUP, Context.MODE_PRIVATE)

    /** Where a message translation comes from: server, on-device models or both. */
    var mode: TranslationMode by mutableStateOf(readMode())
        private set

    /** Target language tag, or an empty string for the system language. */
    var targetTag: String by mutableStateOf(readTarget())
        private set

    /** Translate incoming messages automatically while a chat is open. */
    var autoTranslateIncoming: Boolean by mutableStateOf(
        prefs.getBoolean(KEY_AUTO_INCOMING, false),
    )
        private set

    /** Restrict ML Kit model downloads to unmetered connections. */
    var wifiOnlyModels: Boolean by mutableStateOf(
        prefs.getBoolean(KEY_WIFI_ONLY, true),
    )
        private set

    fun read(): TranslationConfig = TranslationConfig(
        mode = mode,
        targetTag = targetTag,
        autoTranslateIncoming = autoTranslateIncoming,
        wifiOnlyModels = wifiOnlyModels,
    )

    fun updateMode(value: TranslationMode) {
        if (mode == value) return
        mode = value
        prefs.edit().putString(KEY_MODE, value.name).apply()
    }

    /** Stores a supported tag; an unsupported or blank value means "system". */
    fun updateTargetTag(value: String) {
        val normalized = TranslationPolicy.sanitizeTarget(value)
        if (targetTag == normalized) return
        targetTag = normalized
        prefs.edit().putString(KEY_TARGET, normalized).apply()
    }

    fun updateAutoTranslateIncoming(value: Boolean) {
        if (autoTranslateIncoming == value) return
        autoTranslateIncoming = value
        prefs.edit().putBoolean(KEY_AUTO_INCOMING, value).apply()
    }

    fun updateWifiOnlyModels(value: Boolean) {
        if (wifiOnlyModels == value) return
        wifiOnlyModels = value
        prefs.edit().putBoolean(KEY_WIFI_ONLY, value).apply()
    }

    private fun readMode(): TranslationMode =
        TranslationPolicy.parseMode(prefs.getString(KEY_MODE, null))

    private fun readTarget(): String = TranslationPolicy.sanitizeTarget(
        prefs.getString(KEY_TARGET, null),
    )

    companion object {
        /** SharedPreferences file and backup group name. */
        const val GROUP = "translation"

        const val KEY_MODE = "mode"
        const val KEY_TARGET = "target"
        const val KEY_AUTO_INCOMING = "auto_incoming"
        const val KEY_WIFI_ONLY = "wifi_only"

        /** Rejects tags the on-device engine cannot translate during a restore. */
        fun isPortableTarget(value: String): Boolean =
            value.isEmpty() || TranslationLanguages.isSupported(value)
    }
}
