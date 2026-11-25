package com.ayurust.data.cache

import android.content.Context

/** Persisted disk-quota choice for the media cache (Settings → storage). */
class MediaCacheSettings(context: Context) {

    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    var quotaMb: Long
        get() = prefs.getLong(KEY_QUOTA_MB, MediaCache.DEFAULT_QUOTA_MB)
        set(value) {
            prefs.edit().putLong(KEY_QUOTA_MB, value.coerceAtLeast(0L)).apply()
        }

    val quotaBytes: Long get() = MediaCache.quotaBytes(quotaMb)

    private companion object {
        const val PREFS = "media_cache"
        const val KEY_QUOTA_MB = "quota_mb"
    }
}
