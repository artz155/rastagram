package com.ayurust.app.ui

import com.ayurust.data.model.StatValue
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Test

class ChatStatsLogicTest {

    private fun epoch(year: Int, month: Int, day: Int, hour: Int = 0): Long =
        LocalDate.of(year, month, day).atTime(hour, 0).toEpochSecond(ZoneOffset.UTC)

    @Test
    fun countBelowThousandStaysWhole() {
        assertEquals("0", ChatStatsLogic.formatCount(0.0))
        assertEquals("999", ChatStatsLogic.formatCount(999.0))
        assertEquals("999", ChatStatsLogic.formatCount(999.9))
    }

    @Test
    fun countAtThousandUsesK() {
        assertEquals("1.0K", ChatStatsLogic.formatCount(1_000.0))
        assertEquals("1.2K", ChatStatsLogic.formatCount(1_234.0))
        assertEquals("12.3K", ChatStatsLogic.formatCount(12_300.0))
    }

    @Test
    fun countUsesMillionAndBillion() {
        assertEquals("1.0M", ChatStatsLogic.formatCount(1_000_000.0))
        assertEquals("1.2M", ChatStatsLogic.formatCount(1_200_000.0))
        assertEquals("1.2B", ChatStatsLogic.formatCount(1_200_000_000.0))
    }

    @Test
    fun countRollsOverInsteadOfPrintingThousandK() {
        assertEquals("1.0M", ChatStatsLogic.formatCount(999_999.0))
    }

    @Test
    fun countNonFiniteBecomesZero() {
        assertEquals("0", ChatStatsLogic.formatCount(Double.NaN))
        assertEquals("0", ChatStatsLogic.formatCount(Double.POSITIVE_INFINITY))
    }

    @Test
    fun growthHasExplicitSign() {
        assertEquals("+12.4%", ChatStatsLogic.formatGrowth(12.4))
        assertEquals("\u22123.1%", ChatStatsLogic.formatGrowth(-3.1))
        assertEquals("0%", ChatStatsLogic.formatGrowth(0.0))
    }

    @Test
    fun growthNonFiniteOrTinyBecomesZero() {
        assertEquals("0%", ChatStatsLogic.formatGrowth(Double.NaN))
        assertEquals("0%", ChatStatsLogic.formatGrowth(Double.POSITIVE_INFINITY))
        assertEquals("0%", ChatStatsLogic.formatGrowth(Double.NEGATIVE_INFINITY))
        assertEquals("0%", ChatStatsLogic.formatGrowth(0.04))
    }

    @Test
    fun percentUsesOneDecimal() {
        assertEquals("42.5%", ChatStatsLogic.formatPercent(42.5))
        assertEquals("0%", ChatStatsLogic.formatPercent(0.0))
        assertEquals("0%", ChatStatsLogic.formatPercent(Double.NaN))
    }

    @Test
    fun periodOfOneDayHasNoRange() {
        val day = epoch(2026, 3, 3)
        assertEquals(
            "3 Mar 2026",
            ChatStatsLogic.periodLabel(day, day, ZoneOffset.UTC, Locale.ENGLISH),
        )
    }

    @Test
    fun periodOfOneMonthCollapsesTheMonthName() {
        assertEquals(
            "1\u201330 Nov 2026",
            ChatStatsLogic.periodLabel(
                epoch(2026, 11, 1),
                epoch(2026, 11, 30),
                ZoneOffset.UTC,
                Locale.ENGLISH,
            ),
        )
    }

    @Test
    fun periodAcrossMonthsNamesBoth() {
        assertEquals(
            "28 Oct \u2013 26 Nov 2026",
            ChatStatsLogic.periodLabel(
                epoch(2026, 10, 28),
                epoch(2026, 11, 26),
                ZoneOffset.UTC,
                Locale.ENGLISH,
            ),
        )
    }

    @Test
    fun periodAcrossYearsKeepsBothYears() {
        assertEquals(
            "28 Dec 2026 \u2013 3 Jan 2027",
            ChatStatsLogic.periodLabel(
                epoch(2026, 12, 28),
                epoch(2027, 1, 3),
                ZoneOffset.UTC,
                Locale.ENGLISH,
            ),
        )
    }

    @Test
    fun periodUsesRussianThreeLetterMonths() {
        assertEquals(
            "1\u201330 \u043d\u043e\u044f 2026",
            ChatStatsLogic.periodLabel(
                epoch(2026, 11, 1),
                epoch(2026, 11, 30),
                ZoneOffset.UTC,
                Locale.forLanguageTag("ru"),
            ),
        )
    }

    @Test
    fun periodRespectsTheRequestedZone() {
        // 22:00 UTC is already the next day in UTC+3.
        val late = epoch(2026, 3, 3, hour = 22)
        assertEquals(
            "4 Mar 2026",
            ChatStatsLogic.periodLabel(
                late,
                late,
                ZoneId.of("Europe/Moscow"),
                Locale.ENGLISH,
            ),
        )
    }

    @Test
    fun subtitleShowsPreviousValueAndGrowth() {
        assertEquals(
            "900 \u00b7 +11.1%",
            ChatStatsLogic.statSubtitle(StatValue(1_000.0, 900.0, 11.1)),
        )
    }

    @Test
    fun subtitleWithZeroPreviousPeriod() {
        assertEquals(
            "0 \u00b7 0%",
            ChatStatsLogic.statSubtitle(StatValue(50.0, 0.0, 0.0)),
        )
    }
}
