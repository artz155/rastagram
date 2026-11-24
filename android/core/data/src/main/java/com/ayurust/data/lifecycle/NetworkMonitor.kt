package com.ayurust.data.lifecycle

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities

/**
 * Default-network observer. It is a passive OS callback, not a poller: the
 * system invokes it only when connectivity changes, and it holds no wakelock.
 *
 * Callbacks are edge-triggered (`online` remembers the last reported state) so
 * capability updates do not repeatedly replay a reconnect to the core.
 */
class NetworkMonitor(
    context: Context,
    private val onAvailable: () -> Unit,
    private val onLost: () -> Unit,
) {
    private val manager = context.getSystemService(ConnectivityManager::class.java)
    private var registered = false
    private var online: Boolean? = null

    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) = markAvailable()

        override fun onLost(network: Network) {
            // Another default-capable network may still be up.
            if (!hasNetwork()) markLost()
        }

        override fun onCapabilitiesChanged(
            network: Network,
            capabilities: NetworkCapabilities,
        ) {
            if (capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) {
                markAvailable()
            }
        }
    }

    fun start() {
        if (registered) return
        runCatching {
            manager.registerDefaultNetworkCallback(callback)
            registered = true
        }
    }

    fun stop() {
        if (!registered) return
        runCatching { manager.unregisterNetworkCallback(callback) }
        registered = false
        online = null
    }

    fun hasNetwork(): Boolean {
        val active = manager.activeNetwork ?: return false
        val caps = manager.getNetworkCapabilities(active) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    private fun markAvailable() {
        if (online == true) return
        online = true
        onAvailable()
    }

    private fun markLost() {
        if (online == false) return
        online = false
        onLost()
    }
}
