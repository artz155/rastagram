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

    /** Chat/interface text multiplier; 1.0 is the default and 0.8..1.4 is supported. */
    var textScale: Float by mutableStateOf(readTextScale())
        private set

    /** Quick pin/mute swipes on chat rows. Off restores swiping between folders. */
    var chatSwipeActions: Boolean by mutableStateOf(prefs.getBoolean(KEY_CHAT_SWIPE, true))
        private set

    fun updateChatSwipeActions(enabled: Boolean) {
        chatSwipeActions = enabled
        prefs.edit().putBoolean(KEY_CHAT_SWIPE, enabled).apply()
    }

    fun cycle() {
        mode = when (mode) {
            Mode.SYSTEM -> Mode.LIGHT
            Mode.LIGHT -> Mode.DARK
            Mode.DARK -> Mode.SYSTEM
        }
        prefs.edit().putString(KEY_MODE, mode.name).apply()
    }

    fun updateTextScale(value: Float) {
        textScale = value.coerceIn(MIN_TEXT_SCALE, MAX_TEXT_SCALE)
        prefs.edit().putFloat(KEY_TEXT_SCALE, textScale).apply()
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

    private fun readTextScale(): Float =
        prefs.getFloat(KEY_TEXT_SCALE, DEFAULT_TEXT_SCALE)
            .coerceIn(MIN_TEXT_SCALE, MAX_TEXT_SCALE)

    enum class Mode { SYSTEM, LIGHT, DARK }

    private companion object {
        const val KEY_MODE = "theme_mode"
        const val KEY_TEXT_SCALE = "text_scale"
        const val KEY_CHAT_SWIPE = "chat_swipe_actions"
        const val DEFAULT_TEXT_SCALE = 1f
        const val MIN_TEXT_SCALE = 0.8f
        const val MAX_TEXT_SCALE = 1.4f
    }
}
