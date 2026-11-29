package com.ayurust.app.notifications

import com.ayurust.data.bridge.AyuBridge
import com.ayurust.data.bridge.AyuBridgeProvider
import java.lang.reflect.Proxy
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** JVM persistence checks for the notification settings stored through the bridge. */
class ChatNotificationStorePersistenceTest {

    private val values = mutableMapOf<String, String>()

    private fun bridge(): AyuBridge = Proxy.newProxyInstance(
        AyuBridge::class.java.classLoader,
        arrayOf(AyuBridge::class.java),
    ) { _, method, args ->
        when (method.name) {
            "getVersion" -> "test"
            "getSetting" -> values[args[0] as String]
            "setSetting" -> {
                values[args[0] as String] = args[1] as String
                null
            }
            else -> throw UnsupportedOperationException(method.name)
        }
    } as AyuBridge

    private fun provider(): AyuBridgeProvider {
        val provider = AyuBridgeProvider { bridge() }
        runBlocking { provider.initialize() }
        return provider
    }

    @Test
    fun valuesSurviveANewStoreAndUnrelatedChatKeepsDefaults() = runBlocking {
        val provider = provider()
        val store = ChatNotificationStore(provider, now = { 1L })

        store.setSound(42, false)
        store.setVibrate(42, false)
        store.setPreview(42, false)
        store.setQuietStart(22)
        store.setQuietEnd(7)

        val reopened = ChatNotificationStore(provider, now = { 2L })
        val chat = reopened.load(42)
        assertFalse(chat.sound)
        assertFalse(chat.vibrate)
        assertFalse(chat.preview)
        val quiet = reopened.quietHours()
        assertEquals(22, quiet.startHour)
        assertEquals(7, quiet.endHour)

        val other = reopened.load(7)
        assertTrue(other.sound)
        assertTrue(other.vibrate)
        assertTrue(other.preview)
    }

    @Test
    fun overwritesAndClearedQuietStartAreReopenedCorrectly() = runBlocking {
        val provider = provider()
        val store = ChatNotificationStore(provider, now = { 1L })
        store.setSound(42, false)
        store.setPreview(42, false)
        store.setQuietStart(22)
        store.setQuietEnd(7)

        store.setSound(42, true)
        store.setPreview(42, true)
        store.setQuietStart(null)

        val reopened = ChatNotificationStore(provider, now = { 3L })
        val chat = reopened.load(42)
        assertTrue(chat.sound)
        assertTrue(chat.preview)
        val quiet = reopened.quietHours()
        assertNull(quiet.startHour)
        assertEquals(7, quiet.endHour)
    }

    @Test
    fun missingBridgeReturnsDefaultsAndWritesAreSafe() = runBlocking {
        val provider = AyuBridgeProvider { throw IllegalStateException("core unavailable") }
        val store = ChatNotificationStore(provider, now = { 1L })

        store.setSound(42, false)
        store.setVibrate(42, false)
        store.setPreview(42, false)
        store.setQuietStart(22)
        store.setQuietEnd(7)

        val chat = store.load(42)
        assertTrue(chat.sound)
        assertTrue(chat.vibrate)
        assertTrue(chat.preview)
        val quiet = store.quietHours()
        assertNull(quiet.startHour)
        assertNull(quiet.endHour)
    }
}
