package com.ayurust.app.update

import java.net.URI

/** Pure decisions shared by the manual checker and the background job. */
object UpdatePolicy {

    private val LOOPBACK_HOSTS = setOf("localhost", "127.0.0.1", "10.0.2.2", "::1", "[::1]")

    fun isNewer(remoteVersionCode: Int, installedVersionCode: Int): Boolean =
        remoteVersionCode > installedVersionCode

    /**
     * Notify at most once for every (manifest URL, version) pair. The stored
     * value is the highest version already announced for that feed, so moving
     * between feeds or rolling a feed back cannot repeat an old notification.
     */
    fun shouldNotify(
        installedVersionCode: Int,
        remoteVersionCode: Int,
        lastNotifiedVersion: Int?,
    ): Boolean =
        isNewer(remoteVersionCode, installedVersionCode) &&
            remoteVersionCode > (lastNotifiedVersion ?: 0)

    fun isAllowedScheme(scheme: String?): Boolean =
        scheme.equals("http", ignoreCase = true) || scheme.equals("https", ignoreCase = true)

    /** A redirect must stay HTTP(S) and must not downgrade HTTPS to plain HTTP. */
    fun isRedirectAllowed(fromScheme: String?, toScheme: String?): Boolean =
        isAllowedScheme(toScheme) &&
            !(fromScheme.equals("https", ignoreCase = true) &&
                toScheme.equals("http", ignoreCase = true))

    /**
     * HTTPS is allowed everywhere. Plain HTTP is limited to loopback/emulator
     * hosts and the single LAN host the build was configured with, so a
     * user-supplied URL cannot silently widen cleartext access.
     */
    fun isUrlAllowed(url: String, lanHost: String = ""): Boolean {
        val uri = runCatching { URI(url.trim()) }.getOrNull() ?: return false
        if (!isAllowedScheme(uri.scheme)) return false
        if (uri.scheme.equals("https", ignoreCase = true)) return true
        val host = uri.host?.lowercase() ?: return false
        return host in LOOPBACK_HOSTS ||
            (lanHost.isNotBlank() && host == lanHost.trim().lowercase())
    }

    /** An HTTPS feed must not hand out an APK over plain HTTP. */
    fun isApkUrlAllowed(manifestUrl: String, apkUrl: String, lanHost: String = ""): Boolean {
        if (!isUrlAllowed(apkUrl, lanHost)) return false
        val manifestScheme = runCatching { URI(manifestUrl.trim()).scheme }.getOrNull()
        val apkScheme = runCatching { URI(apkUrl.trim()).scheme }.getOrNull()
        return !(manifestScheme.equals("https", ignoreCase = true) &&
            apkScheme.equals("http", ignoreCase = true))
    }

    /** Home feeds live on the configured LAN host and can wait for Wi-Fi. */
    fun isLanHost(url: String, lanHost: String): Boolean {
        if (lanHost.isBlank()) return false
        val host = runCatching { URI(url.trim()).host }.getOrNull() ?: return false
        return host.equals(lanHost.trim(), ignoreCase = true)
    }

    fun prefersUnmetered(feedUrl: String, lanHost: String): Boolean =
        isLanHost(feedUrl, lanHost)

    /** Short, single-line version label; `null` means "use the generic title". */
    fun displayVersion(raw: String?): String? {
        val cleaned = raw.orEmpty()
            .trim()
            .replace(Regex("[\\p{Cntrl}\\s]+"), " ")
            .trim()
        if (cleaned.isEmpty()) return null
        return cleaned.take(24)
    }
}
