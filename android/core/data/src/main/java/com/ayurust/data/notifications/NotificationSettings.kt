package com.ayurust.data.notifications

/**
 * Names of the notification settings kept in the shared KV store exposed by
 * `AyuBridge.getSetting` / `AyuBridge.setSetting`.
 *
 * Per-chat values are `"true"` / `"false"` strings; a missing or malformed value
 * always falls back to [DEFAULT_TOGGLE], which keeps chats that never opened the
 * notification settings byte-for-byte identical to the old behaviour.
 */
object NotificationSettingKeys {
    const val QUIET_START = "notify.quiet_start"
    const val QUIET_END = "notify.quiet_end"

    fun sound(chatId: Long): String = "notify.$chatId.sound"
    fun vibrate(chatId: Long): String = "notify.$chatId.vibrate"
    fun preview(chatId: Long): String = "notify.$chatId.preview"

    /** Default for every per-chat toggle: the historical behaviour. */
    const val DEFAULT_TOGGLE = true
}

/** Per-chat alert overrides. Defaults match the pre-settings behaviour. */
data class ChatNotificationSettings(
    val sound: Boolean = NotificationSettingKeys.DEFAULT_TOGGLE,
    val vibrate: Boolean = NotificationSettingKeys.DEFAULT_TOGGLE,
    val preview: Boolean = NotificationSettingKeys.DEFAULT_TOGGLE,
)

/**
 * Global quiet-hours window in device-local hours. `null` means "not
 * configured"; a zero-length window ([startHour] == [endHour]) is treated as
 * disabled.
 */
data class QuietHours(
    val startHour: Int? = null,
    val endHour: Int? = null,
) {
    val enabled: Boolean
        get() = startHour != null && endHour != null && startHour != endHour

    fun includes(hourOfDay: Int): Boolean = isQuietNow(startHour, endHour, hourOfDay)
}

/** Parses a per-chat "true"/"false" value, falling back to [default]. */
fun parseNotificationToggle(
    raw: String?,
    default: Boolean = NotificationSettingKeys.DEFAULT_TOGGLE,
): Boolean = when (raw?.trim()?.lowercase()) {
    "true" -> true
    "false" -> false
    else -> default
}

/** Parses a 0..23 hour; blank, out-of-range and malformed values mean "off". */
fun parseQuietHour(raw: String?): Int? {
    val hour = raw?.trim()?.toIntOrNull() ?: return null
    return hour.takeIf { it in 0..23 }
}

/**
 * True when [hourOfDay] is inside the quiet window.
 *
 * The window includes [start] and excludes [end], so `22`..`7` covers 22:00
 * through 06:59 and becomes loud again at 07:00. Windows that cross midnight
 * are supported. `null`, equal or out-of-range hours disable quiet time.
 */
fun isQuietNow(startHour: Int?, endHour: Int?, hourOfDay: Int): Boolean {
    if (startHour == null || endHour == null) return false
    if (startHour !in 0..23 || endHour !in 0..23 || hourOfDay !in 0..23) return false
    if (startHour == endHour) return false
    return if (startHour < endHour) {
        hourOfDay >= startHour && hourOfDay < endHour
    } else {
        hourOfDay >= startHour || hourOfDay < endHour
    }
}

/** Raw-string variant used by callers that hold the stored values directly. */
fun isQuietNowRaw(startRaw: String?, endRaw: String?, hourOfDay: Int): Boolean =
    isQuietNow(parseQuietHour(startRaw), parseQuietHour(endRaw), hourOfDay)

/** Title/text pair placed into a chat notification. */
data class NotificationContent(
    val title: String,
    val text: String,
    /** Text for the expanded style, or `null` when the notification is generic. */
    val bigText: String?,
)

/**
 * Chooses what a notification is allowed to reveal.
 *
 * With the per-chat preview switch off neither the chat title nor the message
 * text is copied into the notification: only [genericTitle] and [genericText]
 * are used, so a private chat name (which is the sender's name) cannot leak on
 * the lock screen. When the global message-text switch is off the chat title is
 * kept but the text is generic, matching the existing format.
 */
fun notificationContent(
    previewEnabled: Boolean,
    chatTitle: String,
    messagePreview: String,
    genericTitle: String,
    genericText: String,
    showMessageText: Boolean = true,
): NotificationContent {
    if (!previewEnabled) {
        return NotificationContent(
            title = genericTitle,
            text = genericText,
            bigText = null,
        )
    }
    val preview = messagePreview.trim().takeIf { showMessageText }.orEmpty()
    return if (preview.isEmpty()) {
        NotificationContent(title = chatTitle, text = genericText, bigText = null)
    } else {
        NotificationContent(title = chatTitle, text = preview, bigText = preview)
    }
}
