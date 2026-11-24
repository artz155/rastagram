package com.ayurust.ui.components

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val timeFormatter = DateTimeFormatter.ofPattern("HH:mm", Locale.getDefault())
private val dayFormatter = DateTimeFormatter.ofPattern("d MMM", Locale.getDefault())
private val fullFormatter = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.getDefault())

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
        date == today -> timeFormatter.format(dateTime)
        date.year == today.year -> dayFormatter.format(dateTime)
        else -> fullFormatter.format(dateTime)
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
        else -> if (date.year == today.year) dayFormatter.format(date) else fullFormatter.format(date)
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
    return timeFormatter.format(Instant.ofEpochSecond(unixSeconds).atZone(zone))
}
