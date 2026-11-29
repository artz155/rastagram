package com.ayurust.app.ui

import com.ayurust.data.model.InviteLink
import com.ayurust.ui.strings.EnglishStrings
import com.ayurust.ui.strings.RussianStrings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InviteLinkRulesTest {

    private fun link(
        link: String = "https://t.me/+abc",
        title: String? = null,
        revoked: Boolean = false,
        usage: Long = 0,
        limit: Long? = null,
        expireDate: Long? = null,
    ) = InviteLink(
        link = link,
        title = title,
        revoked = revoked,
        usage = usage,
        limit = limit,
        expireDate = expireDate,
    )

    @Test
    fun expiryOptionsAreHourDayWeekAndPermanent() {
        assertEquals(
            listOf(3_600L, 86_400L, 604_800L, null),
            InviteLinkRules.EXPIRY_OPTIONS,
        )
    }

    @Test
    fun usageOptionsCoverOneTenHundredAndUnlimited() {
        assertEquals(
            listOf(1L, 10L, 100L, null),
            InviteLinkRules.USAGE_OPTIONS,
        )
    }

    @Test
    fun linkNamesAreTrimmed() {
        assertEquals("Launch", InviteLinkRules.normalizeTitle("  Launch  "))
        assertEquals("", InviteLinkRules.normalizeTitle("   "))
    }

    @Test
    fun zeroAndNegativeOptionsMeanNoRestriction() {
        assertEquals(3_600L, InviteLinkRules.expirySecondsForSend(3_600L))
        assertEquals(null, InviteLinkRules.expirySecondsForSend(0L))
        assertEquals(null, InviteLinkRules.expirySecondsForSend(-5L))
        assertEquals(null, InviteLinkRules.expirySecondsForSend(null))
        assertEquals(10L, InviteLinkRules.usageLimitForSend(10L))
        assertEquals(null, InviteLinkRules.usageLimitForSend(0L))
        assertEquals(null, InviteLinkRules.usageLimitForSend(-1L))
        assertEquals(null, InviteLinkRules.usageLimitForSend(null))
    }

    @Test
    fun onlyActiveLinksCanBeRevoked() {
        assertTrue(InviteLinkRules.canRevoke(link()))
        assertFalse(InviteLinkRules.canRevoke(link(revoked = true)))
    }

    @Test
    fun onlyRevokedLinksCanBeDeleted() {
        assertFalse(InviteLinkRules.canDelete(link()))
        assertTrue(InviteLinkRules.canDelete(link(revoked = true)))
    }

    @Test
    fun usageLabelForUnlimitedLinks() {
        assertEquals(
            "Used 3",
            InviteLinkRules.usageLabel(link(usage = 3), EnglishStrings),
        )
        assertEquals(
            "Использований: 3",
            InviteLinkRules.usageLabel(link(usage = 3), RussianStrings),
        )
    }

    @Test
    fun usageLabelForLimitedLinks() {
        assertEquals(
            "Used 3 of 10",
            InviteLinkRules.usageLabel(link(usage = 3, limit = 10), EnglishStrings),
        )
        assertEquals(
            "Использовано 3 из 10",
            InviteLinkRules.usageLabel(link(usage = 3, limit = 10), RussianStrings),
        )
    }

    @Test
    fun zeroLimitIsTreatedAsUnlimited() {
        assertEquals(
            "Used 7",
            InviteLinkRules.usageLabel(link(usage = 7, limit = 0), EnglishStrings),
        )
    }

    @Test
    fun permanentLinksHaveNoExpiry() {
        assertEquals(
            "Permanent",
            InviteLinkRules.expiryLabel(link(), now = 1_700_000_000, strings = EnglishStrings),
        )
        assertEquals(
            "Бессрочная",
            InviteLinkRules.expiryLabel(link(), now = 1_700_000_000, strings = RussianStrings),
        )
    }

    @Test
    fun pastExpiryIsReportedAsExpired() {
        val dated = link(expireDate = 1_700_000_000)
        assertEquals(
            "Expired",
            InviteLinkRules.expiryLabel(dated, now = 1_700_000_000, strings = EnglishStrings),
        )
        assertTrue(InviteLinkRules.isExpired(dated, now = 1_700_000_001))
        assertFalse(InviteLinkRules.isExpired(dated, now = 1_699_999_999))
    }

    @Test
    fun remainingLifetimeUsesDaysHoursAndMinutes() {
        val now = 1_700_000_000L
        assertEquals(
            "Expires in 3 d",
            InviteLinkRules.expiryLabel(
                link(expireDate = now + 3 * 86_400),
                now,
                EnglishStrings,
            ),
        )
        assertEquals(
            "Expires in 5 h",
            InviteLinkRules.expiryLabel(
                link(expireDate = now + 5 * 3_600),
                now,
                EnglishStrings,
            ),
        )
        assertEquals(
            "Expires in 10 min",
            InviteLinkRules.expiryLabel(link(expireDate = now + 600), now, EnglishStrings),
        )
        // Sub-minute remainders round up instead of showing zero.
        assertEquals(
            "Expires in 1 min",
            InviteLinkRules.expiryLabel(link(expireDate = now + 1), now, EnglishStrings),
        )
    }

    @Test
    fun exhaustedLimitIsDetected() {
        assertFalse(InviteLinkRules.isExhausted(link(usage = 9, limit = 10)))
        assertTrue(InviteLinkRules.isExhausted(link(usage = 10, limit = 10)))
        assertTrue(InviteLinkRules.isExhausted(link(usage = 11, limit = 10)))
        assertFalse(InviteLinkRules.isExhausted(link(usage = 99)))
        assertFalse(InviteLinkRules.isExhausted(link(usage = 99, limit = 0)))
    }

    @Test
    fun statusLabelMarksRevokedAndLimitReached() {
        assertEquals(
            "Used 2 of 10 · Revoked",
            InviteLinkRules.statusLabel(
                link(revoked = true, usage = 2, limit = 10),
                now = 1_700_000_000,
                strings = EnglishStrings,
            ),
        )
        assertEquals(
            "Used 10 of 10 · Limit reached",
            InviteLinkRules.statusLabel(
                link(usage = 10, limit = 10),
                now = 1_700_000_000,
                strings = EnglishStrings,
            ),
        )
    }

    @Test
    fun rowTitlePrefersTheNameAndFallsBackToTheLink() {
        assertEquals("Launch", InviteLinkRules.rowTitle(link(title = "Launch")))
        assertEquals(
            "https://t.me/+abc",
            InviteLinkRules.rowTitle(link(title = "   ")),
        )
    }

    @Test
    fun optionLabelsAreLocalized() {
        assertEquals("1 hour", InviteLinkRules.expiryOptionLabel(3_600L, EnglishStrings))
        assertEquals("1 неделя", InviteLinkRules.expiryOptionLabel(604_800L, RussianStrings))
        assertEquals("Permanent", InviteLinkRules.expiryOptionLabel(null, EnglishStrings))
        assertEquals("10", InviteLinkRules.usageOptionLabel(10L, EnglishStrings))
        assertEquals("No limit", InviteLinkRules.usageOptionLabel(null, EnglishStrings))
        assertEquals("No limit", InviteLinkRules.usageOptionLabel(0L, EnglishStrings))
    }
}
