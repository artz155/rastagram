package com.ayurust.app

import android.content.Context
import org.json.JSONObject

/**
 * Local backup of the UI preferences: appearance, notifications, language and
 * the media cache quota. The Rust database (messages, ghosts settings) is not
 * part of this file.
 */
object SettingsBackup {

    /** Preferences files that are safe to copy between installs. */
    private val PREF_FILES = listOf(
        "appearance",
        "notification_settings",
        "language",
        "media_cache",
    )

    fun export(context: Context): String {
        val root = JSONObject()
        root.put("format", 1)
        val prefsJson = JSONObject()
        PREF_FILES.forEach { name ->
            val prefs = context.getSharedPreferences(name, Context.MODE_PRIVATE)
            val values = JSONObject()
            prefs.all.forEach { (key, value) ->
                when (value) {
                    is String -> values.put(key, value)
                    is Boolean -> values.put(key, value)
                    is Int -> values.put(key, value)
                    is Long -> values.put(key, value)
                    is Float -> values.put(key, value.toDouble())
                    else -> values.put(key, value.toString())
                }
            }
            prefsJson.put(name, values)
        }
        root.put("prefs", prefsJson)
        return root.toString(2)
    }

    /** Applies a backup produced by [export]; returns the number of keys written. */
    fun restore(context: Context, raw: String): Int {
        val root = JSONObject(raw)
        val prefsJson = root.optJSONObject("prefs") ?: error("not a settings backup")
        var restored = 0
        prefsJson.keys().forEach { name ->
            if (name !in PREF_FILES) return@forEach
            val values = prefsJson.optJSONObject(name) ?: return@forEach
            val editor = context.getSharedPreferences(name, Context.MODE_PRIVATE).edit()
            values.keys().forEach { key ->
                when (val value = values.get(key)) {
                    is String -> editor.putString(key, value)
                    is Boolean -> editor.putBoolean(key, value)
                    is Int -> editor.putInt(key, value)
                    is Long -> editor.putLong(key, value)
                    is Double -> editor.putFloat(key, value.toFloat())
                    else -> Unit
                }
                restored += 1
            }
            editor.apply()
        }
        return restored
    }
}
