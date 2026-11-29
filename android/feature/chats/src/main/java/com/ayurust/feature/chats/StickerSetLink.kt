package com.ayurust.feature.chats

/**
 * Parses `t.me/addstickers/<name>` links into the short name Telegram expects.
 *
 * Accepted forms:
 * `https://t.me/addstickers/Name`, `t.me/addstickers/Name`,
 * `tg://addstickers?set=Name`, and a bare `Name`. Names are lower-cased and
 * limited to letters, digits and underscore, which matches Telegram's rule.
 */
object StickerSetLink {

    const val MAX_NAME_LENGTH = 64

    fun parse(raw: String): String? {
        var value = raw.trim()
        if (value.isEmpty()) return null
        if (value.startsWith("tg://addstickers", ignoreCase = true)) {
            return queryName(value).trim().lowercase().takeIf(::isValidName)
        }
        value = value.substringBefore('?').substringBefore('#')
        val lower = value.lowercase()
        value = when {
            lower.startsWith("https://t.me/addstickers/") ->
                value.substring("https://t.me/addstickers/".length)
            lower.startsWith("http://t.me/addstickers/") ->
                value.substring("http://t.me/addstickers/".length)
            lower.startsWith("t.me/addstickers/") ->
                value.substring("t.me/addstickers/".length)
            lower.startsWith("telegram.me/addstickers/") ->
                value.substring("telegram.me/addstickers/".length)
            else -> value
        }
        value = value.trim().trim('/')
        return value.lowercase().takeIf(::isValidName)
    }

    fun isValidName(name: String): Boolean =
        name.isNotEmpty() &&
            name.length <= MAX_NAME_LENGTH &&
            name.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '_' }

    private fun queryName(value: String): String {
        val query = value.substringAfter('?', "")
        return query.split('&')
            .firstOrNull { it.startsWith("set=", ignoreCase = true) }
            ?.substringAfter('=')
            ?.let { encoded ->
                runCatching { java.net.URLDecoder.decode(encoded, "UTF-8") }.getOrDefault("")
            }
            .orEmpty()
    }
}
