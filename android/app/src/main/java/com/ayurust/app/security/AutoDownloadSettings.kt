package com.ayurust.app.security

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.ayurust.feature.chats.media.AutoDownloadKind
import com.ayurust.feature.chats.media.AutoDownloadKeys
import com.ayurust.feature.chats.media.AutoDownloadNetwork
import com.ayurust.feature.chats.media.AutoDownloadPolicy
import com.ayurust.feature.chats.media.AutoDownloadSettings as AutoDownloadConfig
import com.ayurust.feature.chats.media.NetworkKind

/**
 * Auto-download rules backed by SharedPreferences.
 *
 * Values live under `auto_download_*` keys in the `auto_download` file so the
 * chat ViewModel can read them through the same contract. Unknown or corrupted
 * values fall back to the per-kind defaults instead of disabling downloads
 * silently.
 */
class AutoDownloadSettings(context: Context) {

    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(
        AutoDownloadKeys.PREFS,
        Context.MODE_PRIVATE,
    )

    /** Immutable snapshot for the settings screen and the chat ViewModel. */
    fun read(): AutoDownloadConfig {
        val defaults = AutoDownloadConfig()
        return AutoDownloadConfig(
            photo = readNetwork(AutoDownloadKind.PHOTO, defaults.photo),
            video = readNetwork(AutoDownloadKind.VIDEO, defaults.video),
            file = readNetwork(AutoDownloadKind.FILE, defaults.file),
            videoMaxBytes = readLimitMb(AutoDownloadKind.VIDEO) * AutoDownloadPolicy.MEGABYTE,
            fileMaxBytes = readLimitMb(AutoDownloadKind.FILE) * AutoDownloadPolicy.MEGABYTE,
        )
    }

    /** Stores the network choice for one media group. */
    fun setNetwork(kind: AutoDownloadKind, value: AutoDownloadNetwork) {
        prefs.edit()
            .putString(AutoDownloadKeys.networkKey(kind), value.storageValue)
            .apply()
    }

    /** Stores the video/file size limit; values outside the menu are ignored. */
    fun setLimitMb(kind: AutoDownloadKind, megabytes: Int) {
        val key = AutoDownloadKeys.limitKey(kind) ?: return
        if (megabytes !in AutoDownloadPolicy.LIMIT_MB_OPTIONS) return
        prefs.edit().putInt(key, megabytes).apply()
    }

    /**
     * Current transport for [AutoDownloadPolicy]. Ethernet counts as Wi-Fi
     * because it is unmetered; an unknown but connected transport is treated as
     * mobile so "Wi-Fi only" stays conservative.
     */
    fun currentNetwork(): NetworkKind {
        val manager = appContext.getSystemService(ConnectivityManager::class.java)
            ?: return NetworkKind.OFFLINE
        val active = manager.activeNetwork ?: return NetworkKind.OFFLINE
        val capabilities = manager.getNetworkCapabilities(active) ?: return NetworkKind.OFFLINE
        if (!capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) {
            return NetworkKind.OFFLINE
        }
        return when {
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> NetworkKind.WIFI
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> NetworkKind.MOBILE
            capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) ->
                NetworkKind.WIFI
            else -> NetworkKind.MOBILE
        }
    }

    private fun readNetwork(
        kind: AutoDownloadKind,
        fallback: AutoDownloadNetwork,
    ): AutoDownloadNetwork {
        val stored = prefs.getString(AutoDownloadKeys.networkKey(kind), null)
        return AutoDownloadNetwork.fromStorage(stored, fallback)
    }

    private fun readLimitMb(kind: AutoDownloadKind): Int {
        val fallback = (AutoDownloadPolicy.DEFAULT_LIMIT_BYTES / AutoDownloadPolicy.MEGABYTE).toInt()
        val key = AutoDownloadKeys.limitKey(kind) ?: return fallback
        val stored = prefs.getInt(key, fallback)
        return if (stored in AutoDownloadPolicy.LIMIT_MB_OPTIONS) stored else fallback
    }
}
