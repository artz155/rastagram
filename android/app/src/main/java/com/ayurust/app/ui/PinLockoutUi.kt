package com.ayurust.app.ui

import com.ayurust.ui.strings.UiStrings
import java.util.Locale

/**
 * Human-readable remaining lockout for the lock screen and the settings PIN
 * dialog. Kept in one place so both show the same value.
 */
internal fun formatPinLockout(strings: UiStrings, remainingMillis: Long): String {
    val seconds = ((remainingMillis.coerceAtLeast(0L) + 999L) / 1000L).toInt()
    val value = when {
        seconds >= 60 -> String.format(Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60)
        else -> String.format(Locale.ROOT, "%ds", seconds)
    }
    return String.format(Locale.ROOT, strings.pinLockedFor, value)
}
