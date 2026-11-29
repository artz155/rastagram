package com.ayurust.app.ui

import com.ayurust.data.model.InviteLink
import com.ayurust.ui.strings.UiStrings

/**
 * Pure rules for the invite-link section of the chat info screen.
 *
 * Kept out of the composable so the option mapping, the row state and the
 * human labels are unit-testable on the JVM without Compose or a native core.
 */
object InviteLinkRules {
    const val HOUR_SECONDS = 3_600L
    const val DAY_SECONDS = 86_400L
    const val WEEK_SECONDS = 604_800L

    /**
     * Lifetimes offered by the create dialog: one hour, one day, one week and
     * permanent (`null` = no `expire_date` on the wire).
     */
    val EXPIRY_OPTIONS: List<Long?> = listOf(HOUR_SECONDS, DAY_SECONDS, WEEK_SECONDS, null)

    /**
     * Usage caps offered by the create dialog. `null` is the explicit "no limit"
     * option; a zero cap means the same on the wire and is never offered twice.
     */
    val USAGE_OPTIONS: List<Long?> = listOf(1L, 10L, 100L, null)

    /** Link names are stored without leading or trailing whitespace. */
    fun normalizeTitle(raw: String): String = raw.trim()

    /** Zero and negative lifetimes mean "permanent". */
    fun expirySecondsForSend(option: Long?): Long? = option?.takeIf { it > 0 }

    /** Zero and negative caps mean "unlimited". */
    fun usageLimitForSend(option: Long?): Long? = option?.takeIf { it > 0 }

    /** Only an active link can be revoked. */
    fun canRevoke(link: InviteLink): Boolean = !link.revoked

    /** Telegram only deletes revoked links. */
    fun canDelete(link: InviteLink): Boolean = link.revoked

    /** A link is expired once its absolute expiry is at or before now. */
    fun isExpired(link: InviteLink, now: Long): Boolean =
        link.expireDate?.let { it <= now } == true

    /** A limited link that reached its cap cannot admit anybody else. */
    fun isExhausted(link: InviteLink): Boolean =
        link.limit?.let { it > 0 && link.usage >= it } == true

    /** `Used 3` for unlimited links, `Used 3 of 10` for limited ones. */
    fun usageLabel(link: InviteLink, strings: UiStrings): String {
        val limit = link.limit
        return if (limit == null || limit <= 0) {
            String.format(strings.invitesUsageUnlimited, link.usage)
        } else {
            String.format(strings.invitesUsageLimited, link.usage, limit)
        }
    }

    /**
     * Human lifetime label: `Permanent`, `Expired`, or the remaining whole
     * days/hours/minutes. Minutes round up so "expires in 30 seconds" never
     * renders as zero.
     */
    fun expiryLabel(link: InviteLink, now: Long, strings: UiStrings): String {
        val expireDate = link.expireDate ?: return strings.invitesPermanent
        val remaining = expireDate - now
        if (remaining <= 0) return strings.invitesExpired
        val days = remaining / DAY_SECONDS
        val hours = remaining / HOUR_SECONDS
        val minutes = (remaining / 60).coerceAtLeast(1)
        return when {
            days >= 1 -> String.format(strings.invitesExpiresInDays, days)
            hours >= 1 -> String.format(strings.invitesExpiresInHours, hours)
            else -> String.format(strings.invitesExpiresInMinutes, minutes)
        }
    }

    /** The row's secondary line: usage, lifetime and the revoked marker. */
    fun statusLabel(link: InviteLink, now: Long, strings: UiStrings): String {
        val parts = mutableListOf(usageLabel(link, strings))
        when {
            link.revoked -> parts += strings.invitesRevoked
            isExpired(link, now) -> parts += strings.invitesExpired
            isExhausted(link) -> parts += strings.invitesExhausted
            else -> parts += expiryLabel(link, now, strings)
        }
        return parts.joinToString(" · ")
    }

    /** Visible name of a row: its title when set, otherwise the link itself. */
    fun rowTitle(link: InviteLink): String =
        link.title?.takeIf { it.isNotBlank() } ?: link.link

    /** Localized label of one expiry option. */
    fun expiryOptionLabel(option: Long?, strings: UiStrings): String = when (option) {
        HOUR_SECONDS -> strings.invitesExpiryHour
        DAY_SECONDS -> strings.invitesExpiryDay
        WEEK_SECONDS -> strings.invitesExpiryWeek
        else -> strings.invitesExpiryPermanent
    }

    /** Localized label of one usage option. */
    fun usageOptionLabel(option: Long?, strings: UiStrings): String =
        if (option == null || option <= 0) strings.invitesUsageNoLimit else option.toString()
}
