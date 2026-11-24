package com.ayurust.app.security

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * App-wide light/dark preference. "System" is the default; the other values are
 * stored in SharedPreferences and observed by the Compose root so the whole
 * window (including the lock screen) switches immediately.
 */
class Appearance(context: Context) {

    private val prefs = context.getSharedPreferences("appearance", Context.MODE_PRIVATE)

    var mode: Mode by mutableStateOf(read())
        private set

    fun cycle() {
        mode = when (mode) {
            Mode.SYSTEM -> Mode.LIGHT
            Mode.LIGHT -> Mode.DARK
            Mode.DARK -> Mode.SYSTEM
        }
        prefs.edit().putString(KEY_MODE, mode.name).apply()
    }

    /** True when the theme should be dark; [systemDark] comes from the OS. */
    fun isDark(systemDark: Boolean): Boolean = when (mode) {
        Mode.SYSTEM -> systemDark
        Mode.LIGHT -> false
        Mode.DARK -> true
    }

    private fun read(): Mode = prefs.getString(KEY_MODE, null)
        ?.let { stored -> Mode.entries.firstOrNull { it.name == stored } }
        ?: Mode.SYSTEM

    enum class Mode { SYSTEM, LIGHT, DARK }

    private companion object {
        const val KEY_MODE = "theme_mode"
    }
}
