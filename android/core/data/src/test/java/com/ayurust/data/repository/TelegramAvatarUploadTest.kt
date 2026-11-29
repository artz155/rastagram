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
 * Offline contract of the avatar upload calls: the selected path and chat id
 * reach the bridge unchanged and a bridge failure is returned, never swallowed.
 */
class TelegramAvatarUploadTest {

    private fun fakeBridge(
        onOwn: (String) -> Boolean = { error("not expected") },
        onChat: (Long, String) -> Boolean = { _, _ -> error("not expected") },
    ): AyuBridge {
        val handler = java.lang.reflect.InvocationHandler { _, method, args ->
            when (method.name) {
                "getVersion" -> "test"
                "telegramSetOwnPhoto" -> onOwn(args[0] as String)
                "telegramSetChatPhoto" -> onChat(args[0] as Long, args[1] as String)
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
        val dir = java.nio.file.Files.createTempDirectory("ayu-avatar-test-").toFile()
            .also { it.deleteOnExit() }
        val provider = AyuBridgeProvider { bridge }
        runBlocking { provider.initialize() }
        return TelegramRepository(provider, File(dir, "telegram.session"))
    }

    @Test
    fun ownPhotoPathReachesTheBridge() = runBlocking {
        var seen: String? = null
        val bridge = fakeBridge(onOwn = { path ->
            seen = path
            true
        })
        val result = repository(bridge).setOwnPhoto("/cache/avatar_out/avatar_1.png")
        assertTrue(result.isSuccess)
        assertEquals("/cache/avatar_out/avatar_1.png", seen)
    }

    @Test
    fun chatPhotoKeepsTheChatId() = runBlocking {
        var seen: Pair<Long, String>? = null
        val bridge = fakeBridge(onChat = { chatId, path ->
            seen = chatId to path
            true
        })
        val result = repository(bridge)
            .setChatPhoto(-1_000_000_000_123L, "/cache/avatar_out/avatar_2.jpg")
        assertTrue(result.isSuccess)
        assertEquals(-1_000_000_000_123L to "/cache/avatar_out/avatar_2.jpg", seen)
    }

    @Test
    fun bridgeFailureIsReturnedInsteadOfGuessing() = runBlocking {
        val result = repository(
            fakeBridge(onChat = { _, _ -> error("CHAT_ADMIN_REQUIRED") }),
        ).setChatPhoto(-1_000_000_000_456L, "/cache/avatar_out/avatar_3.webp")
        assertTrue(result.isFailure)
    }
}
