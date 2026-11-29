package com.ayurust.app.notifications

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MessageNotificationLayoutTest {

    private val appName = "AyuRust"
    private val genericText = "New message"

    @Test
    fun previewOnKeepsChatTitleAndUsesSenderAsPerson() {
        val layout = messageNotificationLayout(
            previewEnabled = true,
            showMessageText = true,
            chatTitle = "Team",
            messagePreview = "  hello there  ",
            senderName = "Bob",
            appName = appName,
            genericText = genericText,
            lastTimestampMillis = 2_000,
        )

        assertEquals("Team", layout.title)
        assertEquals("hello there", layout.text)
        assertEquals("hello there", layout.bigText)
        assertEquals("Team", layout.conversationTitle)
        assertEquals(
            listOf(NotificationMessage("Bob", "hello there", 2_000)),
            layout.messages,
        )
    }

    @Test
    fun unknownSenderFallsBackToChatName() {
        val missing = messageNotificationLayout(
            previewEnabled = true,
            showMessageText = true,
            chatTitle = "Team",
            messagePreview = "hi",
            senderName = null,
            appName = appName,
            genericText = genericText,
        )
        val blank = messageNotificationLayout(
            previewEnabled = true,
            showMessageText = true,
            chatTitle = "Team",
            messagePreview = "hi",
            senderName = "   ",
            appName = appName,
            genericText = genericText,
        )

        assertEquals("Team", missing.messages.single().sender)
        assertEquals("Team", blank.messages.single().sender)
    }

    @Test
    fun previewOffRevealsNeitherChatNameNorMessageText() {
        val layout = messageNotificationLayout(
            previewEnabled = false,
            showMessageText = true,
            chatTitle = "Alice",
            messagePreview = "secret code 1234",
            senderName = "Alice",
            appName = appName,
            genericText = genericText,
            history = listOf(NotificationMessage("Alice", "older secret", 1_000)),
            lastTimestampMillis = 2_000,
        )

        assertEquals(appName, layout.title)
        assertEquals(genericText, layout.text)
        assertNull(layout.bigText)
        assertEquals(appName, layout.conversationTitle)
        assertEquals(
            listOf(NotificationMessage(appName, genericText, 2_000)),
            layout.messages,
        )
        val rendered = listOf(layout.title, layout.text, layout.conversationTitle) +
            layout.messages.flatMap { listOf(it.sender, it.text) }
        assertFalse(rendered.joinToString(" ").contains("Alice"))
        assertFalse(rendered.joinToString(" ").contains("secret"))
    }

    @Test
    fun globalTextSwitchOffHidesMessageAndSenderButKeepsChatTitle() {
        val layout = messageNotificationLayout(
            previewEnabled = true,
            showMessageText = false,
            chatTitle = "Team",
            messagePreview = "secret code 1234",
            senderName = "Bob",
            appName = appName,
            genericText = genericText,
            history = listOf(NotificationMessage("Bob", "older secret", 1_000)),
            lastTimestampMillis = 2_000,
        )

        assertEquals("Team", layout.title)
        assertEquals(genericText, layout.text)
        assertEquals(
            listOf(NotificationMessage("Team", genericText, 2_000)),
            layout.messages,
        )
        assertFalse(layout.messages.joinToString(" ") { it.text }.contains("secret"))
        assertFalse(layout.messages.joinToString(" ") { it.sender }.contains("Bob"))
    }

    @Test
    fun historyKeepsOnlyTheFiveNewestMessages() {
        val history = (1..7).map { index ->
            NotificationMessage("sender$index", "message$index", index * 1_000L)
        }
        val layout = messageNotificationLayout(
            previewEnabled = true,
            showMessageText = true,
            chatTitle = "Team",
            messagePreview = "message7",
            senderName = "sender7",
            appName = appName,
            genericText = genericText,
            history = history,
            lastTimestampMillis = 7_000,
        )

        assertEquals(MESSAGE_HISTORY_LIMIT, layout.messages.size)
        assertEquals(listOf("message3", "message4", "message5", "message6", "message7"),
            layout.messages.map { it.text })
        assertEquals("message7", layout.messages.last().text)
    }

    @Test
    fun currentMessageIsAppendedWhenItIsNotInTheCachedHistory() {
        val layout = messageNotificationLayout(
            previewEnabled = true,
            showMessageText = true,
            chatTitle = "Team",
            messagePreview = "newest",
            senderName = "Bob",
            appName = appName,
            genericText = genericText,
            history = (1..5).map { NotificationMessage("Bob", "old$it", it * 1_000L) },
            lastTimestampMillis = 9_000,
        )

        assertEquals(MESSAGE_HISTORY_LIMIT, layout.messages.size)
        assertEquals("newest", layout.messages.last().text)
        assertEquals(9_000, layout.messages.last().timestampMillis)
        assertEquals("old2", layout.messages.first().text)
    }

    @Test
    fun quietHoursChangeOnlyTheAlertFlags() {
        fun plan(quiet: Boolean) = messageNotificationPlan(
            previewEnabled = true,
            showMessageText = true,
            chatTitle = "Team",
            messagePreview = "hello",
            senderName = "Bob",
            appName = appName,
            genericText = genericText,
            soundEnabled = true,
            vibrateEnabled = true,
            quiet = quiet,
            history = listOf(NotificationMessage("Bob", "older", 1_000)),
            lastTimestampMillis = 2_000,
        )

        val loud = plan(quiet = false)
        val quiet = plan(quiet = true)

        assertEquals(loud.layout, quiet.layout)
        assertTrue(loud.sound)
        assertTrue(loud.vibrate)
        assertFalse(quiet.sound)
        assertFalse(quiet.vibrate)
    }

    @Test
    fun mutedChatsAreNotPostedAtAll() {
        assertFalse(
            shouldPostChatNotification(
                alertsAllowed = true,
                uiVisible = false,
                muted = true,
                unreadCount = 3,
                previousUnread = 1,
            ),
        )
        assertTrue(
            shouldPostChatNotification(
                alertsAllowed = true,
                uiVisible = false,
                muted = false,
                unreadCount = 3,
                previousUnread = 1,
            ),
        )
        // The baseline and screen state rules keep their previous meaning.
        assertFalse(
            shouldPostChatNotification(true, false, false, unreadCount = 1, previousUnread = 1),
        )
        assertFalse(
            shouldPostChatNotification(true, true, false, unreadCount = 2, previousUnread = 1),
        )
        assertFalse(
            shouldPostChatNotification(false, false, false, unreadCount = 2, previousUnread = 1),
        )
    }

    @Test
    fun groupSummaryExistsOnlyWhileChatsAreActive() {
        assertNull(messageGroupSummary(0, appName, genericText))
        assertNull(messageGroupSummary(-1, appName, genericText))
        val summary = messageGroupSummary(3, appName, genericText)
        assertEquals(appName, summary?.title)
        assertEquals(genericText, summary?.text)
        assertEquals(3, summary?.chatCount)
    }

    @Test
    fun chatNotificationIdsAvoidTheSummaryAndServiceIds() {
        val summaryHash = SUMMARY_NOTIFICATION_ID.toLong()
        assertEquals(SUMMARY_NOTIFICATION_ID, summaryHash.hashCode())
        assertEquals(SUMMARY_NOTIFICATION_ID - 1, chatNotificationId(summaryHash))

        assertEquals(SERVICE_NOTIFICATION_ID, 1L.hashCode())
        assertEquals(SERVICE_NOTIFICATION_ID + 1, chatNotificationId(1L))

        assertEquals(42, chatNotificationId(42L))
    }
}
