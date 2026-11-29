package com.ayurust.data.repository

import com.ayurust.data.bridge.AyuBridge
import com.ayurust.data.bridge.AyuBridgeProvider
import java.io.File
import java.lang.reflect.Proxy
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Offline contract of the chat-info edit call: the repository trims both values
 * before they reach the bridge and keeps a bridge failure instead of claiming
 * success. No session or network is involved.
 */
class TelegramUpdateChatInfoTest {

    private fun fakeBridge(
        answer: (Long, String, String) -> Boolean,
    ): AyuBridge {
        val handler = java.lang.reflect.InvocationHandler { _, method, args ->
            when (method.name) {
                "getVersion" -> "test"
                "telegramUpdateChatInfo" -> answer(
                    args[0] as Long,
                    args[1] as String,
                    args[2] as String,
                )
                else -> throw UnsupportedOperationException(method.name)
            }
        }
        return Proxy.newProxyInstance(
            AyuBridge::class.java.classLoader,
            arrayOf(AyuBridge::class.java),
            handler,
        ) as AyuBridge
    }

    private fun repository(bridge: AyuBridge): TelegramRepository {
        val dir = java.nio.file.Files.createTempDirectory("ayu-chat-info-test-").toFile()
            .also { it.deleteOnExit() }
        val provider = AyuBridgeProvider { bridge }
        runBlocking { provider.initialize() }
        return TelegramRepository(provider, File(dir, "telegram.session"))
    }

    @Test
    fun titleAndDescriptionReachTheBridgeTrimmed() = runBlocking {
        var seen: Triple<Long, String, String>? = null
        val bridge = fakeBridge { chatId, title, about ->
            seen = Triple(chatId, title, about)
            true
        }
        val result = repository(bridge).updateChatInfo(-1_000_000_000_123L, "  Group  ", "  About  ")
        assertTrue(result.isSuccess)
        assertEquals(Triple(-1_000_000_000_123L, "Group", "About"), seen)
    }

    @Test
    fun blankDescriptionStaysBlankForTheCoreToSkip() = runBlocking {
        var seenAbout: String? = null
        val bridge = fakeBridge { _, _, about ->
            seenAbout = about
            true
        }
        val result = repository(bridge).updateChatInfo(-1_000_000_000_456L, "Group", "   ")
        assertTrue(result.isSuccess)
        assertEquals("", seenAbout)
    }

    @Test
    fun bridgeFailureIsReturnedInsteadOfGuessing() = runBlocking {
        val result = repository(fakeBridge { _, _, _ -> error("CHAT_ADMIN_REQUIRED") })
            .updateChatInfo(-1_000_000_000_789L, "Group", "")
        assertTrue(result.isFailure)
    }
}
