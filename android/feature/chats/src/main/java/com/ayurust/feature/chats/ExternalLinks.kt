package com.ayurust.feature.chats

import java.net.URI
import java.util.Locale

/**
 * External links from messages and inline buttons are opened only for the
 * schemes the app can safely hand to the platform. Parsing is deliberately
 * best-effort: malformed and relative values never open anything.
 */
object ExternalLinks {

    private val allowedSchemes = setOf("http", "https", "tg", "mailto", "tel", "geo")

    fun isAllowedExternalScheme(raw: String): Boolean {
        val value = raw.trim()
        if (value.isEmpty()) return false
        val scheme = runCatching { URI(value).scheme }.getOrNull() ?: return false
        return scheme.lowercase(Locale.ROOT) in allowedSchemes
    }
}
