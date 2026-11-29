package com.ayurust.app.notifications

import com.ayurust.data.notifications.ChatNotificationSettings
import com.ayurust.data.notifications.NotificationSettingKeys
import com.ayurust.data.notifications.QuietHours
import com.ayurust.data.notifications.isQuietNow
import com.ayurust.data.notifications.isQuietNowRaw
import com.ayurust.data.notifications.notificationContent
import com.ayurust.data.notifications.parseNotificationToggle
import com.ayurust.data.notifications.parseQuietHour
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationSettingsTest {

    @Test
    fun perChatKeysUseTheDocumentedPrefix() {
        assertEquals("notify.-100123.sound", NotificationSettingKeys.sound(-100123))
        assertEquals("notify.42.vibrate", NotificationSettingKeys.vibrate(42))
        assertEquals("notify.7.preview", NotificationSettingKeys.preview(7))
        assertEquals("notify.quiet_start", NotificationSettingKeys.QUIET_START)
        assertEquals("notify.quiet_end", NotificationSettingKeys.QUIET_END)
    }

    @Test
    fun toggleDefaultsToCurrentBehaviourForMissingOrBrokenValues() {
        assertEquals(ChatNotificationSettings(), ChatNotificationSettings(true, true, true))
        assertTrue(parseNotificationToggle(null))
        assertTrue(parseNotificationToggle(""))
        assertTrue(parseNotificationToggle("true"))
        assertTrue(parseNotificationToggle(" TRUE "))
        assertFalse(parseNotificationToggle("false"))
        assertFalse(parseNotificationToggle("False"))
        // Unknown strings must not silently disable a chat.
        assertTrue(parseNotificationToggle("yes"))
        assertFalse(parseNotificationToggle("broken", default = false))
    }

    @Test
    fun quietHoursParseOnlyRealClockHours() {
        assertEquals(0, parseQuietHour("0")!!)
        assertEquals(23, parseQuietHour("23")!!)
        assertEquals(9, parseQuietHour(" 09 ")!!)
        assertNull(parseQuietHour(null))
        assertNull(parseQuietHour(""))
        assertNull(parseQuietHour("-1"))
        assertNull(parseQuietHour("24"))
        assertNull(parseQuietHour("22:00"))
        assertNull(parseQuietHour("night"))
    }

    @Test
    fun quietWindowInsideTheSameDay() {
        assertTrue(isQuietNow(9, 17, 9))
        assertTrue(isQuietNow(9, 17, 13))
        assertTrue(isQuietNow(9, 17, 16))
        assertFalse(isQuietNow(9, 17, 8))
        assertFalse(isQuietNow(9, 17, 17))
        assertFalse(isQuietNow(9, 17, 23))
    }

    @Test
    fun quietWindowCrossesMidnight() {
        assertTrue(isQuietNow(22, 7, 22))
        assertTrue(isQuietNow(22, 7, 23))
        assertTrue(isQuietNow(22, 7, 0))
        assertTrue(isQuietNow(22, 7, 6))
        assertFalse(isQuietNow(22, 7, 7))
        assertFalse(isQuietNow(22, 7, 12))
        assertFalse(isQuietNow(22, 7, 21))
    }

    @Test
    fun emptyOrInvalidQuietWindowsAreOff() {
        assertFalse(isQuietNow(null, null, 0))
        assertFalse(isQuietNow(22, null, 22))
        assertFalse(isQuietNow(null, 7, 6))
        // start == end is a zero-length window, not "all day".
        assertFalse(isQuietNow(12, 12, 12))
        assertFalse(isQuietNow(12, 12, 0))
        assertFalse(isQuietNow(-1, 7, 6))
        assertFalse(isQuietNow(22, 24, 23))
        assertFalse(isQuietNow(22, 7, 24))
        assertFalse(isQuietNow(22, 7, -1))
    }

    @Test
    fun rawQuietValuesAreParsedLikeSettings() {
        assertTrue(isQuietNowRaw("22", "7", 23))
        assertTrue(isQuietNowRaw(" 22 ", "07", 3))
        assertFalse(isQuietNowRaw("", "", 3))
        assertFalse(isQuietNowRaw("abc", "7", 3))
    }

    @Test
    fun quietHoursValueObjectMatchesTheFunction() {
        val quiet = QuietHours(startHour = 23, endHour = 6)
        assertTrue(quiet.enabled)
        assertTrue(quiet.includes(23))
        assertTrue(quiet.includes(0))
        assertFalse(quiet.includes(6))

        assertFalse(QuietHours().enabled)
        assertFalse(QuietHours(startHour = 5, endHour = 5).enabled)
    }

    @Test
    fun previewOnShowsChatTitleAndMessageText() {
        val content = notificationContent(
            previewEnabled = true,
            chatTitle = "Alice",
            messagePreview = "  hello there  ",
            genericTitle = "AyuRust",
            genericText = "New message",
        )
        assertEquals("Alice", content.title)
        assertEquals("hello there", content.text)
        assertEquals("hello there", content.bigText)
    }

    @Test
    fun previewOnWithMediaOnlyMessageKeepsTheHistoricalFormat() {
        val content = notificationContent(
            previewEnabled = true,
            chatTitle = "Alice",
            messagePreview = "   ",
            genericTitle = "AyuRust",
            genericText = "New message",
        )
        assertEquals("Alice", content.title)
        assertEquals("New message", content.text)
        assertNull(content.bigText)
    }

    @Test
    fun globalTextSwitchOffKeepsTheExistingTitleOnlyFormat() {
        val content = notificationContent(
            previewEnabled = true,
            chatTitle = "Alice",
            messagePreview = "hello there",
            genericTitle = "AyuRust",
            genericText = "New message",
            showMessageText = false,
        )
        assertEquals("Alice", content.title)
        assertEquals("New message", content.text)
        assertNull(content.bigText)
    }

    @Test
    fun previewOffNeverExposesTitleOrMessageText() {
        val content = notificationContent(
            previewEnabled = false,
            chatTitle = "Alice",
            messagePreview = "secret code 1234",
            genericTitle = "AyuRust",
            genericText = "New message",
        )
        assertEquals("AyuRust", content.title)
        assertEquals("New message", content.text)
        assertNull(content.bigText)
        val rendered = listOfNotNull(content.title, content.text, content.bigText)
            .joinToString(" ")
        assertFalse(rendered.contains("Alice"))
        assertFalse(rendered.contains("secret"))
    }
}
