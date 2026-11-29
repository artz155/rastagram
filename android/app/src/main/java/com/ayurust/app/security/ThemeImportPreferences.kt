package com.ayurust.app.security

import android.content.Context

/**
 * Small metadata record for the active imported theme.
 *
 * It lives in its own preferences file so the settings backup schema (format 1)
 * never gains a binary theme or a file path it cannot restore on another
 * device.
 */
internal object ThemeImportPreferences {

    private const val FILE = "imported_theme"
    private const val KEY_ID = "id"
    private const val KEY_NAME = "name"
    private const val KEY_APPLIED = "applied"
    private const val KEY_UNSUPPORTED = "unsupported"
    private const val KEY_WALLPAPER = "wallpaper"
    private const val KEY_WALLPAPER_LINK = "wallpaper_link"

    class Stored(
        val id: String,
        val name: String,
        val applied: Int,
        val unsupported: Int,
        val wallpaper: Boolean,
        val wallpaperLink: String?,
    )

    fun save(context: Context, stored: Stored) {
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit()
            .putString(KEY_ID, stored.id)
            .putString(KEY_NAME, stored.name)
            .putInt(KEY_APPLIED, stored.applied)
            .putInt(KEY_UNSUPPORTED, stored.unsupported)
            .putBoolean(KEY_WALLPAPER, stored.wallpaper)
            .putString(KEY_WALLPAPER_LINK, stored.wallpaperLink)
            .apply()
    }

    fun read(context: Context): Stored? {
        val prefs = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        val id = prefs.getString(KEY_ID, null)?.takeIf { it.isNotBlank() } ?: return null
        return Stored(
            id = id,
            name = prefs.getString(KEY_NAME, null) ?: "Telegram theme",
            applied = prefs.getInt(KEY_APPLIED, 0),
            unsupported = prefs.getInt(KEY_UNSUPPORTED, 0),
            wallpaper = prefs.getBoolean(KEY_WALLPAPER, false),
            wallpaperLink = prefs.getString(KEY_WALLPAPER_LINK, null),
        )
    }

    fun clear(context: Context) {
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().clear().apply()
    }
}
