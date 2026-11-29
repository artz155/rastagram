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
 * Offline contract of the explicit "read until" action. The bridge is a
 * controlled fake; no socket, session or Telegram account is involved.
 */
class TelegramReadUntilTest {

    private val calls = mutableListOf<Pair<Long, Long>>()
    private var answer = true

    private fun bridge(): AyuBridge {
        val handler = java.lang.reflect.InvocationHandler { _, method, args ->
            when (method.name) {
                "getVersion" -> "test"
                "telegramReadUntil" -> {
                    calls += (args!![0] as Long) to (args[1] as Long)
                    answer
                }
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
        val dir = java.nio.file.Files.createTempDirectory("ayu-read-until-").toFile()
            .also { it.deleteOnExit() }
        val provider = AyuBridgeProvider { bridge }
        runBlocking { provider.initialize() }
        return TelegramRepository(provider, File(dir, "telegram.session"))
    }

    @Test
    fun forwardsTheExactChatAndMessage() = runBlocking {
        val result = repository(bridge()).readUntil(-1_000_000_000_123L, 456L)
        assertTrue(result.isSuccess)
        assertEquals(listOf(-1_000_000_000_123L to 456L), calls)
    }

    @Test
    fun aSuppressedOrFailedCallIsReported() = runBlocking {
        answer = false
        val result = repository(bridge()).readUntil(10L, 20L)
        assertEquals(false, result.getOrNull())
        assertFalse(result.isFailure)
    }

    @Test
    fun bridgeFailureIsReturned() = runBlocking {
        val handler = java.lang.reflect.InvocationHandler { _, method, _ ->
            when (method.name) {
                "getVersion" -> "test"
                else -> error("network")
            }
        }
        val failing = Proxy.newProxyInstance(
            AyuBridge::class.java.classLoader,
            arrayOf(AyuBridge::class.java),
            handler,
        ) as AyuBridge
        assertTrue(repository(failing).readUntil(1L, 2L).isFailure)
    }
}
