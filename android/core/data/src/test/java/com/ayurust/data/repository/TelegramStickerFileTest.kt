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
 * Offline contract for the full sticker download: the repository must forward
 * the id and destination untouched, and a bridge failure must stay a
 * `Result.failure` so the caller can fall back to the WebP thumbnail.
 */
class TelegramStickerFileTest {

    private fun fakeBridge(
        onDownload: ((Long, String) -> Long)? = null,
    ): AyuBridge {
        val handler = java.lang.reflect.InvocationHandler { _, method, args ->
            when {
                method.name.startsWith("telegramDownloadStickerFile") -> {
                    val callback = onDownload
                        ?: throw UnsupportedOperationException("full stickers are unsupported")
                    callback((args!![0] as Number).toLong(), args[1] as String)
                }
                method.name == "getVersion" -> "test"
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
        val dir = java.nio.file.Files.createTempDirectory("ayu-sticker-file-test-").toFile()
            .also { it.deleteOnExit() }
        val provider = AyuBridgeProvider { bridge }
        runBlocking { provider.initialize() }
        return TelegramRepository(provider, File(dir, "telegram.session"))
    }

    @Test
    fun fullFileDownloadForwardsTheIdAndDestination() = runBlocking {
        var seenId: Long? = null
        var seenPath: String? = null
        val bridge = fakeBridge { id, path ->
            seenId = id
            seenPath = path
            4096L
        }

        val result = repository(bridge).downloadStickerFile(77L, "/tmp/77.tgs")

        assertEquals(4096L, result.getOrThrow())
        assertEquals(77L, seenId)
        assertEquals("/tmp/77.tgs", seenPath)
    }

    @Test
    fun anUnsupportedBridgeIsAFailureInsteadOfAnEmptySuccess() = runBlocking {
        val result = repository(fakeBridge()).downloadStickerFile(77L, "/tmp/77.tgs")

        assertTrue(result.isFailure)
    }
}
