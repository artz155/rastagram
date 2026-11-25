package com.ayurust.data.cache

import java.io.File
import kotlin.io.path.createTempDirectory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaCacheTest {

    private fun mediaDir(): File = createTempDirectory("ayu-media").toFile().resolve("media").apply { mkdirs() }

    private fun File.write(bytes: Int, ageMs: Long, now: Long): File {
        writeBytes(ByteArray(bytes))
        setLastModified(now - ageMs)
        return this
    }

    @Test
    fun `files under the quota are kept`() {
        val root = mediaDir()
        val now = System.currentTimeMillis()
        root.resolve("small.bin").write(100, 0, now)

        val freed = MediaCache.evict(root, quotaBytes = 10_000L, nowMs = now)

        assertEquals(0L, freed)
        assertEquals(1, root.listFiles()?.size)
    }

    @Test
    fun `oldest files are deleted first until the quota fits`() {
        val root = mediaDir()
        val now = System.currentTimeMillis()
        val older = root.resolve("older.bin").write(4_000, ageMs = 60 * 60_000L, now = now)
        val newer = root.resolve("newer.bin").write(4_000, ageMs = 20 * 60_000L, now = now)

        val freed = MediaCache.evict(root, quotaBytes = 5_000L, nowMs = now)

        assertEquals(4_000L, freed)
        assertTrue(!older.exists())
        assertTrue(newer.exists())
    }

    @Test
    fun `recent files and the outbox are never evicted`() {
        val root = mediaDir()
        val now = System.currentTimeMillis()
        val recent = root.resolve("recent.bin").write(4_000, ageMs = 60_000L, now = now)
        val outbox = File(root, "outbox/upload.bin").apply { parentFile?.mkdirs() }
            .write(4_000, ageMs = 60 * 60_000L, now = now)
        val stale = root.resolve("stale.bin").write(4_000, ageMs = 2 * 60 * 60_000L, now = now)

        val freed = MediaCache.evict(root, quotaBytes = 1L, nowMs = now)

        assertEquals(4_000L, freed)
        assertTrue(recent.exists())
        assertTrue(outbox.exists())
        assertTrue(!stale.exists())
    }

    @Test
    fun `zero quota disables eviction`() {
        val root = mediaDir()
        val now = System.currentTimeMillis()
        val old = root.resolve("old.bin").write(4_000, ageMs = 5 * 60 * 60_000L, now = now)

        assertEquals(0L, MediaCache.evict(root, quotaBytes = 0L, nowMs = now))
        assertTrue(old.exists())
    }

    @Test
    fun `total bytes sums nested files`() {
        val root = mediaDir()
        val now = System.currentTimeMillis()
        root.resolve("a.bin").write(1_000, 0, now)
        File(root, "full/1").apply { mkdirs() }.resolve("b.bin").write(2_000, 0, now)

        assertEquals(3_000L, MediaCache.totalBytes(root))
    }
}
