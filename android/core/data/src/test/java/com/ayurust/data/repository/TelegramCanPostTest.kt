package com.ayurust.data.repository

import com.ayurust.data.bridge.AyuBridge
import com.ayurust.data.bridge.AyuBridgeProvider
import java.io.File
import java.lang.reflect.Proxy
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Offline contract of the channel posting check. The bridge is a controlled
 * fake; no socket, session or Telegram account is involved, and the throw-away
 * session path is only a fixture placeholder.
 */
class TelegramCanPostTest {

    private fun fakeBridge(answer: () -> Boolean): AyuBridge {
        val handler = java.lang.reflect.InvocationHandler { _, method, _ ->
            when (method.name) {
                "getVersion" -> "test"
                "telegramCanPost" -> answer()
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
        val dir = java.nio.file.Files.createTempDirectory("ayu-can-post-test-").toFile()
            .also { it.deleteOnExit() }
        val provider = AyuBridgeProvider { bridge }
        runBlocking { provider.initialize() }
        return TelegramRepository(provider, File(dir, "telegram.session"))
    }

    @Test
    fun subscriberChannelsReportNoPostingRight() = runBlocking {
        val result = repository(fakeBridge { false }).canPost(-1_000_000_000_123L)
        assertEquals(false, result.getOrNull())
    }

    @Test
    fun adminOrMegagroupReportsPostingRight() = runBlocking {
        val result = repository(fakeBridge { true }).canPost(-1_000_000_000_456L)
        assertTrue(result.isSuccess)
        assertTrue(result.getOrThrow())
    }

    @Test
    fun bridgeFailureIsReturnedInsteadOfGuessing() = runBlocking {
        val result = repository(fakeBridge { error("network") }).canPost(-1_000_000_000_789L)
        assertTrue(result.isFailure)
        assertFalse(result.getOrNull() ?: false)
    }
}
