package com.ayurust.ui.components

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

private class Formatters(locale: Locale) {
    val time: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm", locale)
    val day: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMM", locale)
    val full: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMM yyyy", locale)
}

// Keyed by locale so a locale change at runtime (Android 13+ per-app languages)
// is picked up instead of freezing the locale that was active at class load.
private val formattersByLocale = ConcurrentHashMap<Locale, Formatters>()

private fun formatters(locale: Locale = Locale.getDefault()): Formatters =
    formattersByLocale.getOrPut(locale) { Formatters(locale) }

/**
 * Telegram-like dialog timestamp:
 * today -> `14:05`, this year -> `3 Mar`, earlier -> `3 Mar 2024`.
 */
fun formatListTimestamp(unixSeconds: Long, now: Instant = Instant.now(), zone: ZoneId = ZoneId.systemDefault()): String {
    if (unixSeconds <= 0) return ""
    val dateTime = Instant.ofEpochSecond(unixSeconds).atZone(zone)
    val date = dateTime.toLocalDate()
    val today = now.atZone(zone).toLocalDate()
    return when {
        date == today -> formatters().time.format(dateTime)
        date.year == today.year -> formatters().day.format(dateTime)
        else -> formatters().full.format(dateTime)
    }
}

/**
 * Separator label for a message list: `Today`, `Yesterday`, or a date.
 */
fun formatDaySeparator(unixSeconds: Long, today: LocalDate = LocalDate.now(), zone: ZoneId = ZoneId.systemDefault()): String {
    if (unixSeconds <= 0) return ""
    val date = Instant.ofEpochSecond(unixSeconds).atZone(zone).toLocalDate()
    return when (date) {
        today -> "Today"
        today.minusDays(1) -> "Yesterday"
        else -> if (date.year == today.year) formatters().day.format(date) else formatters().full.format(date)
    }
}

fun formatByteSize(bytes: Long): String {
    if (bytes < 1024) return "$bytes B"
    val units = arrayOf("KB", "MB", "GB")
    var value = bytes.toDouble() / 1024
    var unit = 0
    while (value >= 1024 && unit < units.lastIndex) {
        value /= 1024
        unit++
    }
    return String.format(Locale.US, "%.1f %s", value, units[unit])
}

/** `14:05` for message bubbles. */
fun formatMessageTime(unixSeconds: Long, zone: ZoneId = ZoneId.systemDefault()): String {
    if (unixSeconds <= 0) return ""
    return formatters().time.format(Instant.ofEpochSecond(unixSeconds).atZone(zone))
}
