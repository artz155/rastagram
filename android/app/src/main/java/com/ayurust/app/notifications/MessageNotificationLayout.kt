package com.ayurust.app.notifications

import com.ayurust.data.notifications.notificationContent

/** How many recent messages one chat notification keeps in its MessagingStyle. */
const val MESSAGE_HISTORY_LIMIT = 5

/** Id of the group summary; chat ids are remapped away from it. */
const val SUMMARY_NOTIFICATION_ID = Int.MAX_VALUE

/** Id of the foreground connection notification. */
const val SERVICE_NOTIFICATION_ID = 1

/** Group key shared by chat notifications and their summary. */
const val MESSAGES_GROUP = "messages"

/**
 * Notification id for a chat. `Long.hashCode` can theoretically produce the
 * summary or foreground-service id, which would overwrite an unrelated
 * notification, so those two are shifted by one.
 */
fun chatNotificationId(chatId: Long): Int = when (val raw = chatId.hashCode()) {
    SUMMARY_NOTIFICATION_ID -> raw - 1
    SERVICE_NOTIFICATION_ID -> raw + 1
    else -> raw
}

/** One line inside a [MessageNotificationLayout]. */
data class NotificationMessage(
    val sender: String,
    val text: String,
    val timestampMillis: Long,
)

/**
 * Everything the notification builder needs for one chat, independent of
 * Android so the preview/sender rules can be unit-tested on the JVM.
 */
data class MessageNotificationLayout(
    val title: String,
    val text: String,
    val bigText: String?,
    /** Conversation title shown by MessagingStyle; the chat name when visible. */
    val conversationTitle: String,
    /** Oldest first, at most [MESSAGE_HISTORY_LIMIT] entries. */
    val messages: List<NotificationMessage>,
)

/** Layout plus the alert flags that select the existing notification channel. */
data class MessageNotificationPlan(
    val layout: MessageNotificationLayout,
    val sound: Boolean,
    val vibrate: Boolean,
)

/**
 * Decides what a per-chat notification reveals.
 *
 * With the per-chat preview switch off nothing about the conversation is
 * exposed: the title is the app name, and both the content text and the single
 * MessagingStyle line use the existing generic string. With previews on but the
 * global message-text switch off the chat title stays visible while message
 * text and sender names stay hidden, matching [notificationContent].
 *
 * [history] is expected newest-last. It is ignored whenever message text is not
 * allowed. The current message ([messagePreview]) is merged in at
 * [lastTimestampMillis], replacing a history entry with the same timestamp so
 * the collapsed text and the MessagingStyle line cannot disagree.
 */
fun messageNotificationLayout(
    previewEnabled: Boolean,
    showMessageText: Boolean,
    chatTitle: String,
    messagePreview: String,
    senderName: String?,
    appName: String,
    genericText: String,
    history: List<NotificationMessage> = emptyList(),
    lastTimestampMillis: Long = 0L,
): MessageNotificationLayout {
    val content = notificationContent(
        previewEnabled = previewEnabled,
        chatTitle = chatTitle,
        messagePreview = messagePreview,
        genericTitle = appName,
        genericText = genericText,
        showMessageText = showMessageText,
    )
    if (!previewEnabled) {
        return MessageNotificationLayout(
            title = content.title,
            text = content.text,
            bigText = null,
            conversationTitle = appName,
            messages = listOf(NotificationMessage(appName, content.text, lastTimestampMillis)),
        )
    }
    val currentSender = if (showMessageText) {
        senderName?.trim()?.takeIf { it.isNotEmpty() } ?: chatTitle
    } else {
        // The chat name is already visible in this mode; a group sender name
        // would reveal more than the user allowed.
        chatTitle
    }
    val currentText = content.text
    val timestamp = lastTimestampMillis.takeIf { it > 0 }
        ?: history.lastOrNull()?.timestampMillis
        ?: 0L
    val current = NotificationMessage(currentSender, currentText, timestamp)
    val messages = if (showMessageText) {
        mergeCurrent(history, current, chatTitle, genericText)
    } else {
        listOf(current)
    }
    return MessageNotificationLayout(
        title = content.title,
        text = content.text,
        bigText = content.bigText,
        conversationTitle = chatTitle,
        messages = messages,
    )
}

/**
 * Builds the layout and derives the channel flags from the per-chat switches
 * and the global quiet window. Quiet time only silences the alert: the title,
 * text and participants are byte-for-byte the same as outside the window.
 */
fun messageNotificationPlan(
    previewEnabled: Boolean,
    showMessageText: Boolean,
    chatTitle: String,
    messagePreview: String,
    senderName: String?,
    appName: String,
    genericText: String,
    soundEnabled: Boolean,
    vibrateEnabled: Boolean,
    quiet: Boolean,
    history: List<NotificationMessage> = emptyList(),
    lastTimestampMillis: Long = 0L,
): MessageNotificationPlan = MessageNotificationPlan(
    layout = messageNotificationLayout(
        previewEnabled = previewEnabled,
        showMessageText = showMessageText,
        chatTitle = chatTitle,
        messagePreview = messagePreview,
        senderName = senderName,
        appName = appName,
        genericText = genericText,
        history = history,
        lastTimestampMillis = lastTimestampMillis,
    ),
    sound = soundEnabled && !quiet,
    vibrate = vibrateEnabled && !quiet,
)

/**
 * The existing "unread grew and alerts are allowed" rule, extracted so the
 * mute/baseline behaviour stays covered by pure tests. Mute only suppresses the
 * post; it never changes how a notification that *is* posted looks.
 */
fun shouldPostChatNotification(
    alertsAllowed: Boolean,
    uiVisible: Boolean,
    muted: Boolean,
    unreadCount: Int,
    previousUnread: Int,
): Boolean = alertsAllowed &&
    !uiVisible &&
    !muted &&
    unreadCount > previousUnread

/** Data for the group summary notification; `null` when no chat is active. */
data class MessageGroupSummary(
    val title: String,
    val text: String,
    val chatCount: Int,
)

/**
 * Summary shown by the system when chat notifications are grouped. The title is
 * the application name and the text is the existing "New message" string, so no
 * new localised resources are introduced.
 */
fun messageGroupSummary(
    activeChats: Int,
    appName: String,
    genericText: String,
): MessageGroupSummary? = if (activeChats <= 0) {
    null
} else {
    MessageGroupSummary(title = appName, text = genericText, chatCount = activeChats)
}

private fun mergeCurrent(
    history: List<NotificationMessage>,
    current: NotificationMessage,
    chatTitle: String,
    genericText: String,
): List<NotificationMessage> {
    val normalized = history
        .takeLast(MESSAGE_HISTORY_LIMIT)
        .map { message ->
            NotificationMessage(
                sender = message.sender.trim().ifEmpty { chatTitle },
                text = message.text.trim().ifEmpty { genericText },
                timestampMillis = message.timestampMillis,
            )
        }
    val last = normalized.lastOrNull()
    if (last != null && last.timestampMillis == current.timestampMillis) {
        return normalized.dropLast(1) + last.copy(text = current.text)
    }
    return (normalized + current).takeLast(MESSAGE_HISTORY_LIMIT)
}
