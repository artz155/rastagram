package com.ayurust.app

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * UI language override: `null` follows the system locale, otherwise "en"/"ru".
 * Kept in SharedPreferences because it must be readable before the Rust bridge
 * and its SQLite settings are ready (the first frame already needs strings).
 */
class LanguageStore(context: Context) {
    private val prefs = context.getSharedPreferences("language", Context.MODE_PRIVATE)

    private val _language = MutableStateFlow(normalize(prefs.getString(KEY, null)))
    val language: StateFlow<String?> = _language.asStateFlow()

    /** `null` means "system default". */
    fun set(language: String?) {
        val value = normalize(language)
        prefs.edit().putString(KEY, value).apply()
        _language.value = value
    }

    private fun normalize(value: String?): String? =
        value?.takeIf { it == "en" || it == "ru" }

    private companion object {
        const val KEY = "ui"
    }
}
