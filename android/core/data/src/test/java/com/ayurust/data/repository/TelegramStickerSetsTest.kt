package com.ayurust.data.repository

import com.ayurust.data.bridge.AyuBridge
import com.ayurust.data.bridge.AyuBridgeProvider
import com.ayurust.data.model.StickerSet
import java.io.File
import java.lang.reflect.Proxy
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Offline contract of the sticker-set repository: the bridge fake records the
 * arguments, so the test proves the full id list reaches `reorder` and a bridge
 * failure becomes `Result.failure` instead of an empty list.
 */
class TelegramStickerSetsTest {

    private val sets = listOf(
        StickerSet(
            id = 1uL,
            accessHash = 11L,
            title = "Cats",
            count = 24,
            hasThumb = true,
            archived = false,
        ),
        StickerSet(
            id = 2uL,
            accessHash = 22L,
            title = "Dogs",
            count = 7,
            hasThumb = false,
            archived = true,
        ),
    )

    private fun Any?.asStickerSetId(): ULong = when (this) {
        is ULong -> this
        is Number -> toLong().toULong()
        else -> error("unexpected sticker-set id: $this")
    }

    private fun fakeBridge(
        onStickerSets: () -> List<StickerSet> = { sets },
        onUninstall: (ULong, Long) -> Boolean = { _, _ -> true },
        onReorder: (List<ULong>) -> Boolean = { true },
    ): AyuBridge {
        val handler = java.lang.reflect.InvocationHandler { _, method, args ->
            when {
                // Unsigned parameters force Kotlin to mangle the JVM name, so
                // the stub matches the prefix instead of the exact identifier.
                method.name.startsWith("stickerSets") -> onStickerSets()
                method.name.startsWith("uninstallStickerSet") -> onUninstall(
                    args!![0].asStickerSetId(),
                    (args[1] as Number).toLong(),
                )
                method.name.startsWith("reorderStickerSets") -> {
                    @Suppress("UNCHECKED_CAST")
                    val ids = args!![0] as List<ULong>
                    onReorder(ids)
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
        val dir = java.nio.file.Files.createTempDirectory("ayu-sticker-sets-test-").toFile()
            .also { it.deleteOnExit() }
        val provider = AyuBridgeProvider { bridge }
        runBlocking { provider.initialize() }
        return TelegramRepository(provider, File(dir, "telegram.session"))
    }

    @Test
    fun stickerSetsAreReturnedInBridgeOrder() = runBlocking {
        val result = repository(fakeBridge()).stickerSets()
        assertEquals(sets, result.getOrThrow())
    }

    @Test
    fun uninstallPassesTheAccessHash() = runBlocking {
        var seenId: ULong? = null
        var seenHash: Long? = null
        val bridge = fakeBridge(
            onUninstall = { id, hash ->
                seenId = id
                seenHash = hash
                true
            },
        )
        val result = repository(bridge).uninstallStickerSet(1uL, 11L)
        assertTrue(result.getOrThrow())
        assertTrue(seenId == 1uL)
        assertTrue(seenHash == 11L)
    }

    @Test
    fun reorderReceivesTheFullIdList() = runBlocking {
        var seen: List<ULong>? = null
        val bridge = fakeBridge(
            onReorder = { ids ->
                seen = ids
                true
            },
        )
        val result = repository(bridge).reorderStickerSets(listOf(2uL, 1uL))
        assertTrue(result.getOrThrow())
        assertEquals(listOf(2uL, 1uL), seen)
    }

    @Test
    fun aFailingBridgeBecomesAFailureResult() = runBlocking {
        val bridge = fakeBridge(onStickerSets = { error("network is unreachable") })
        val result = repository(bridge).stickerSets()
        assertTrue(result.isFailure)
    }
}
