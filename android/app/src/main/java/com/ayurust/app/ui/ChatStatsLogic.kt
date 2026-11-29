package com.ayurust.app.ui

import com.ayurust.data.model.StatValue
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Formatting rules of the channel/megagroup statistics screen.
 *
 * Kept free of Android types so the labels can be unit-tested on the JVM and
 * reused by any other surface that renders the same report.
 */
object ChatStatsLogic {

    private val COUNT_UNITS = arrayOf("", "K", "M", "B")
    private const val MINUS = "\u2212"
    private const val EN_DASH = "\u2013"
    private const val MIDDLE_DOT = " \u00B7 "

    /** `999` stays whole; larger values use one decimal and a K/M/B suffix. */
    fun formatCount(value: Double): String {
        if (!value.isFinite()) return "0"
        val negative = value < 0
        var scaled = kotlin.math.abs(value)
        var unit = 0
        while (scaled >= 1_000.0 && unit < COUNT_UNITS.lastIndex) {
            scaled /= 1_000.0
            unit += 1
        }
        if (unit == 0) {
            val whole = scaled.toLong()
            return if (negative) "-$whole" else whole.toString()
        }
        var rounded = kotlin.math.round(scaled * 10.0) / 10.0
        // 999_999 must not be rendered as "1000.0K".
        if (rounded >= 1_000.0 && unit < COUNT_UNITS.lastIndex) {
            rounded = kotlin.math.round(rounded / 100.0) / 10.0
            unit += 1
        }
        val sign = if (negative) "-" else ""
        return sign + String.format(Locale.ROOT, "%.1f", rounded) + COUNT_UNITS[unit]
    }

    /** `+12.4%`, `−3.1%` or `0%`; broken input is treated as no change. */
    fun formatGrowth(percent: Double): String {
        if (!percent.isFinite()) return "0%"
        val magnitude = String.format(Locale.ROOT, "%.1f", kotlin.math.abs(percent))
        if (magnitude == "0.0") return "0%"
        return if (percent > 0) "+$magnitude%" else "$MINUS$magnitude%"
    }

    /** A plain percentage such as `42.5%`; non-finite input becomes `0%`. */
    fun formatPercent(percent: Double): String {
        if (!percent.isFinite() || percent == 0.0) return "0%"
        return String.format(Locale.ROOT, "%.1f%%", percent)
    }

    /**
     * Label of the reporting period:
     * one day `3 Mar 2026`, one month `1–30 Nov 2026`,
     * different months `28 Oct – 26 Nov 2026`, different years with both years.
     */
    fun periodLabel(
        minUnix: Long,
        maxUnix: Long,
        zone: ZoneId = ZoneId.systemDefault(),
        locale: Locale = Locale.getDefault(),
    ): String {
        val start = Instant.ofEpochSecond(minUnix).atZone(zone).toLocalDate()
        val end = Instant.ofEpochSecond(maxUnix).atZone(zone).toLocalDate()
        val startMonth = monthAbbreviation(start, locale)
        val endMonth = monthAbbreviation(end, locale)
        return when {
            start == end -> "${start.dayOfMonth} $startMonth ${start.year}"
            start.year == end.year && start.month == end.month ->
                "${start.dayOfMonth}$EN_DASH${end.dayOfMonth} $endMonth ${end.year}"
            start.year == end.year ->
                "${start.dayOfMonth} $startMonth $EN_DASH " +
                    "${end.dayOfMonth} $endMonth ${end.year}"
            else ->
                "${start.dayOfMonth} $startMonth ${start.year} $EN_DASH " +
                    "${end.dayOfMonth} $endMonth ${end.year}"
        }
    }

    /** Previous value plus the change, as the subtitle of a metric card. */
    fun statSubtitle(value: StatValue): String =
        formatCount(value.previous) + MIDDLE_DOT + formatGrowth(value.growthPercent)

    private fun monthAbbreviation(date: LocalDate, locale: Locale): String {
        val raw = date.format(DateTimeFormatter.ofPattern("MMM", locale))
            .removeSuffix(".")
        // Java's Russian "нояб." / "сент." are longer than the three-letter
        // style Telegram uses ("ноя", "сен").
        return if (locale.language == "ru" && raw.length > 3) raw.take(3) else raw
    }
}
