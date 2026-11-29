package com.ayurust.feature.chats.media

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * The sticker cache must survive panel reopens and app restarts: a preview on
 * disk is returned without a request, a fresh one is written through a
 * temporary file, and failures leave nothing behind that looks cached.
 */
class StickerThumbCacheTest {

    @get:Rule
    val folder = TemporaryFolder()

    private fun cache(fetch: suspend (Long, String) -> Result<Long>) =
        StickerThumbCache(folder.root, fetch)

    @Test
    fun `a preview from an earlier session is reused without a request`() = runTest {
        val file = File(folder.root, "stickers/7.webp")
        file.parentFile!!.mkdirs()
        file.writeBytes(byteArrayOf(1, 2, 3))
        var requests = 0
        val cache = cache { _, _ ->
            requests += 1
            Result.success(3L)
        }

        assertEquals(file.absolutePath, cache.ensure(7L))
        assertEquals(mapOf(7L to file.absolutePath), cache.cachedPaths())
        assertEquals(0, requests)
    }

    @Test
    fun `a missing preview is downloaded once and then served from disk`() = runTest {
        var requests = 0
        val cache = cache { _, path ->
            requests += 1
            File(path).writeBytes(byteArrayOf(9, 9))
            Result.success(2L)
        }

        val first = cache.ensure(11L)
        val second = cache.ensure(11L)

        assertNotNull(first)
        assertEquals(first, second)
        assertEquals(1, requests)
        assertTrue(File(first!!).isFile)
        assertEquals(mapOf(11L to first), cache.cachedPaths())
    }

    @Test
    fun `a failed download leaves no cached file`() = runTest {
        val cache = cache { _, _ -> Result.failure(IllegalStateException("offline")) }

        assertNull(cache.ensure(5L))
        assertFalse(File(folder.root, "stickers/5.webp").exists())
        assertTrue(cache.cachedPaths().isEmpty())
    }

    @Test
    fun `a throwing bridge is a miss instead of a crash`() = runTest {
        val cache = cache { _, _ -> error("boom") }

        assertNull(cache.ensure(6L))
        assertTrue(cache.cachedPaths().isEmpty())
    }

    @Test
    fun `temporary files are never reported as cached`() = runTest {
        val partial = File(folder.root, "stickers/8.webp.tmp")
        partial.parentFile!!.mkdirs()
        partial.writeBytes(byteArrayOf(4, 5))
        val cache = cache { _, _ -> error("must not download a cached id") }

        assertTrue(cache.cachedPaths().isEmpty())
        assertNull(cache.cachedPath(8L))
    }

    @Test
    fun `temporary sticker ids are ignored`() = runTest {
        var requests = 0
        val cache = cache { _, _ ->
            requests += 1
            Result.success(1L)
        }

        assertNull(cache.ensure(0L))
        assertNull(cache.ensure(-5L))
        assertEquals(0, requests)
    }
}
