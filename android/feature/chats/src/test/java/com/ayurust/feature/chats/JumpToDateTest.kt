package com.ayurust.feature.chats

import com.ayurust.data.model.Message
import com.ayurust.data.model.MessageStatus
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Test

class JumpToDateTest {

    /** Fixed UTC+3 offset all year, so day boundaries are easy to reason about. */
    private val moscow = ZoneId.of("Europe/Moscow")
    private val utc = ZoneOffset.UTC

    private val day = LocalDate.of(2026, 3, 10)

    private fun at(
        day: LocalDate,
        hour: Int,
        minute: Int = 0,
        second: Int = 0,
        zone: ZoneId = moscow,
    ): Long = day.atTime(hour, minute, second).atZone(zone).toEpochSecond()

    private fun message(id: Long, sentAt: Long) = Message(
        id = id,
        chatId = 1L,
        senderId = 2L,
        sentAt = sentAt,
        text = "message $id",
        outgoing = false,
        status = MessageStatus.SENT,
        replyTo = null,
        media = null,
    )

    private fun messages(vararg sentAt: Long): List<Message> =
        sentAt.mapIndexed { index, ts -> message(id = 100L + index, sentAt = ts) }

    @Test
    fun emptyWindowHasNoTarget() {
        assertEquals(-1, JumpToDate.findTarget(emptyList(), day.toEpochDay(), moscow))
    }

    @Test
    fun messageExactlyAtTheStartOfTheDayIsFound() {
        val window = messages(at(day, 0))

        assertEquals(0, JumpToDate.findTarget(window, day.toEpochDay(), moscow))
    }

    @Test
    fun windowEntirelyBeforeTheDayHasNoTarget() {
        val previousDay = day.minusDays(1)
        val window = messages(
            at(previousDay, 23, 59),
            at(previousDay, 12),
            at(previousDay, 0),
        )

        assertEquals(-1, JumpToDate.findTarget(window, day.toEpochDay(), moscow))
    }

    @Test
    fun picksTheOldestMessageOfTheChosenDay() {
        // Newest-first window: noon and 9:00 on the day, then the previous day.
        val window = messages(
            at(day, 12),
            at(day, 9),
            at(day.minusDays(1), 8),
        )

        assertEquals(1, JumpToDate.findTarget(window, day.toEpochDay(), moscow))
    }

    @Test
    fun aMessageJustBeforeMidnightBelongsToThePreviousDay() {
        val window = messages(
            at(day, 23, 59),
            at(day, 23, 58),
            at(day.minusDays(1), 23, 59, 59),
        )

        // The 23:59:59 of the previous day must not be returned for "today".
        assertEquals(1, JumpToDate.findTarget(window, day.toEpochDay(), moscow))
    }

    @Test
    fun dateBeforeTheWholeWindowResolvesToTheOldestLoadedMessage() {
        val later = day.plusDays(2)
        val window = messages(at(later, 12), at(later, 8))

        assertEquals(1, JumpToDate.findTarget(window, day.toEpochDay(), moscow))
    }

    @Test
    fun unsortedWindowStillPicksTheEarliestQualifyingMessage() {
        val window = messages(
            at(day, 15),
            at(day.minusDays(1), 23),
            at(day, 10),
            at(day.plusDays(1), 9),
        )

        assertEquals(2, JumpToDate.findTarget(window, day.toEpochDay(), moscow))
    }

    @Test
    fun zoneDecidesWhichDayAMessageBelongsTo() {
        // 00:30 in Moscow is still 21:30 of the previous day in UTC.
        val sentAt = at(day, 0, 30)
        val window = messages(sentAt)

        assertEquals(0, JumpToDate.findTarget(window, day.toEpochDay(), moscow))
        assertEquals(-1, JumpToDate.findTarget(window, day.toEpochDay(), utc))
        assertEquals(
            0,
            JumpToDate.findTarget(window, day.minusDays(1).toEpochDay(), utc),
        )
    }

    @Test
    fun duplicateTimestampsKeepTheFirstListEntry() {
        val sentAt = at(day, 9)
        val window = messages(sentAt, sentAt)

        assertEquals(0, JumpToDate.findTarget(window, day.toEpochDay(), moscow))
    }

    @Test
    fun zoneIsUsedToDeriveTheDayOfAMessage() {
        val instant = Instant.parse("2026-03-09T22:00:00Z")

        assertEquals(
            day.toEpochDay(),
            JumpToDate.epochDayOf(instant.epochSecond, moscow),
        )
        assertEquals(
            day.minusDays(1).toEpochDay(),
            JumpToDate.epochDayOf(instant.epochSecond, utc),
        )
    }

    @Test
    fun pickerMillisAreReadAsUtcDaysWithoutAnOffsetShift() {
        val picked = LocalDate.of(2026, 1, 1)
        val pickerMillis = picked.atStartOfDay(utc).toInstant().toEpochMilli()
        val losAngeles = ZoneId.of("America/Los_Angeles")

        assertEquals(picked.toEpochDay(), JumpToDate.epochDayOfPickerMillis(pickerMillis))
        // Reading the same value through a negative-offset device zone would
        // land on 31 December, which is the bug the UTC conversion avoids.
        assertEquals(
            picked.minusDays(1).toEpochDay(),
            Instant.ofEpochMilli(pickerMillis).atZone(losAngeles).toLocalDate().toEpochDay(),
        )
    }

    @Test
    fun todayPickerMillisIsUtcMidnightOfTheLocalToday() {
        val millis = JumpToDate.todayPickerMillis(moscow)

        assertEquals(0L, millis % 86_400_000L)
        assertEquals(
            LocalDate.now(moscow).toEpochDay(),
            JumpToDate.epochDayOfPickerMillis(millis),
        )
    }

    @Test
    fun startOfDayFollowsTheDstTransition() {
        val newYork = ZoneId.of("America/New_York")
        val dstDay = LocalDate.of(2026, 3, 8)

        // Clocks jump 02:00 -> 03:00, so midnight itself still exists; the day
        // starts at 05:00 UTC (EST). The first local second must be included.
        assertEquals(
            Instant.parse("2026-03-08T05:00:00Z").epochSecond,
            JumpToDate.startOfDaySeconds(dstDay.toEpochDay(), newYork),
        )
        assertEquals(
            0,
            JumpToDate.findTarget(
                messages(at(dstDay, 0, 10, zone = newYork)),
                dstDay.toEpochDay(),
                newYork,
            ),
        )
    }

    @Test
    fun extremePositiveOffsetFindsTheLocalFirstMinuteOfTheDay() {
        // UTC+14: local midnight happens on the previous UTC day.
        val kiritimati = ZoneId.of("Pacific/Kiritimati")
        val localDay = LocalDate.of(2026, 6, 15)

        assertEquals(
            localDay,
            Instant.ofEpochSecond(
                JumpToDate.startOfDaySeconds(localDay.toEpochDay(), kiritimati),
            ).atZone(kiritimati).toLocalDate(),
        )
        assertEquals(
            0,
            JumpToDate.findTarget(
                messages(at(localDay, 0, 5, zone = kiritimati)),
                localDay.toEpochDay(),
                kiritimati,
            ),
        )
    }
}
