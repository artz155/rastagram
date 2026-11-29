package com.ayurust.feature.chats

import com.ayurust.data.model.Message
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset

/**
 * Resolves "go to date" inside the loaded conversation window.
 *
 * The window is newest-first, but [findTarget] does not rely on that order: it
 * returns the *oldest* message that still falls on or after the start of the
 * chosen day, which is where a reader expects the day to begin. A date newer
 * than the whole window therefore resolves to the oldest loaded message, and a
 * date older than the whole window resolves to nothing.
 */
object JumpToDate {

    /**
     * First instant of [epochDay] in [zone], in epoch seconds. The start of the
     * day is used as the inclusive `>=` threshold; it also follows zones whose
     * local midnight is skipped by a DST transition.
     */
    fun startOfDaySeconds(epochDay: Long, zone: ZoneId): Long =
        LocalDate.ofEpochDay(epochDay).atStartOfDay(zone).toEpochSecond()

    /** The calendar day [unixSeconds] falls on in [zone], as an epoch day. */
    fun epochDayOf(unixSeconds: Long, zone: ZoneId): Long =
        Instant.ofEpochSecond(unixSeconds).atZone(zone).toLocalDate().toEpochDay()

    /**
     * The Material3 [androidx.compose.material3.DatePicker] reports the picked
     * day as UTC midnight. Convert it to the epoch day the calendar showed
     * without shifting it through the device zone (which could move it by one
     * day for negative offsets).
     */
    fun epochDayOfPickerMillis(millis: Long): Long =
        Instant.ofEpochMilli(millis).atZone(ZoneOffset.UTC).toLocalDate().toEpochDay()

    /** UTC midnight of today in [zone], used as the picker's default selection. */
    fun todayPickerMillis(zone: ZoneId): Long =
        LocalDate.now(zone).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

    /**
     * Index in [messages] of the oldest message whose `sentAt` is at or after
     * the start of [epochDay] in [zone], or `-1` when the window is empty or
     * entirely older than that day.
     *
     * Ties on `sentAt` keep the first message in list order, so repeated calls
     * on the same window are stable.
     */
    fun findTarget(messages: List<Message>, epochDay: Long, zone: ZoneId): Int {
        if (messages.isEmpty()) return -1
        val threshold = startOfDaySeconds(epochDay, zone)
        var targetIndex = -1
        var targetSentAt = Long.MAX_VALUE
        messages.forEachIndexed { index, message ->
            val sentAt = message.sentAt
            if (sentAt >= threshold && sentAt < targetSentAt) {
                targetSentAt = sentAt
                targetIndex = index
            }
        }
        return targetIndex
    }
}
