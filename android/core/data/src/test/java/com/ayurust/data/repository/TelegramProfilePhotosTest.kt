package com.ayurust.data.repository

import com.ayurust.data.bridge.AyuBridge
import com.ayurust.data.bridge.AyuBridgeProvider
import com.ayurust.data.model.ProfilePhoto
import java.io.File
import java.lang.reflect.Proxy
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Offline contract of the profile-photo gallery's Rust call. */
class TelegramProfilePhotosTest {

    private fun fakeBridge(
        onPhotos: (Long, Int, Int, String) -> List<ProfilePhoto>,
    ): AyuBridge {
        val handler = java.lang.reflect.InvocationHandler { _, method, args ->
            when (method.name) {
                "getVersion" -> "test"
                "telegramUserPhotos" ->
                    onPhotos(args[0] as Long, args[1] as Int, args[2] as Int, args[3] as String)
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
        val dir = java.nio.file.Files.createTempDirectory("ayu-profile-photos-test-").toFile()
            .also { it.deleteOnExit() }
        val provider = AyuBridgeProvider { bridge }
        runBlocking { provider.initialize() }
        return TelegramRepository(provider, File(dir, "telegram.session"))
    }

    @Test
    fun photosReachTheBridgeWithPagingAndCacheDirectory() = runBlocking {
        var seen: List<Any>? = null
        val bridge = fakeBridge { userId, offset, limit, directory ->
            seen = listOf(userId, offset, limit, directory)
            listOf(ProfilePhoto(id = 7, date = 1_700_000_000, path = "$directory/7.jpg"))
        }
        val cache = File("/cache/profile_photos/42")
        val result = repository(bridge).userPhotos(
            userId = 42,
            offset = 20,
            limit = 20,
            directory = cache,
        )
        assertTrue(result.isSuccess)
        assertEquals(listOf(42L, 20, 20, cache.absolutePath), seen)
        assertEquals("${cache.absolutePath}/7.jpg", result.getOrThrow().single().path)
    }

    @Test
    fun bridgeFailureIsReturnedInsteadOfAnEmptyPage() = runBlocking {
        val result = repository(
            fakeBridge { _, _, _, _ -> error("USER_PHOTOS_UNAVAILABLE") },
        ).userPhotos(userId = 42, directory = File("/cache/profile_photos/42"))
        assertTrue(result.isFailure)
    }
}
