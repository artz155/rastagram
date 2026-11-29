package com.ayurust.app.ui

import com.ayurust.ui.strings.EnglishStrings
import com.ayurust.ui.strings.RussianStrings
import java.io.File
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class StorageCacheTest {

    private lateinit var cacheRoot: File

    @Before
    fun setUp() {
        cacheRoot = Files.createTempDirectory("ayu-storage-cache").toFile()
    }

    @After
    fun tearDown() {
        cacheRoot.deleteRecursively()
    }

    private fun write(relativePath: String, bytes: Int): File {
        val file = File(cacheRoot, relativePath)
        file.parentFile?.mkdirs()
        file.writeBytes(ByteArray(bytes))
        return file
    }

    @Test
    fun usageSplitsKnownFoldersAndCountsTheRestAsOther() {
        write("media/photo.bin", 100)
        write("media/nested/video.bin", 50)
        write("media/thumbs/chat_1.jpg", 20)
        write("avatars/chat.jpg", 10)
        write("stories/story.mp4", 30)
        write("story_out/upload.jpg", 5)
        write("updates/update.apk", 7)
        write("stray.tmp", 3)

        val usage = StorageCache.usage(cacheRoot)

        assertEquals(150L, usage.mediaBytes)
        assertEquals(30L, usage.previewBytes)
        assertEquals(35L, usage.storyBytes)
        assertEquals(10L, usage.otherBytes)
        assertEquals(225L, usage.totalBytes)
        assertFalse(usage.isEmpty)
    }

    @Test
    fun missingAndEmptyCacheCountAsZero() {
        val missing = File(cacheRoot, "does-not-exist")
        assertEquals(CacheUsage(), StorageCache.usage(missing))
        assertTrue(StorageCache.usage(missing).isEmpty)

        File(cacheRoot, "media").mkdirs()
        File(cacheRoot, "thumbs").mkdirs()
        assertEquals(CacheUsage(), StorageCache.usage(cacheRoot))
        assertTrue(StorageCache.usage(cacheRoot).isEmpty)
    }

    @Test
    fun sizeOfCountsNestedFilesOnly() {
        val directory = File(cacheRoot, "media/nested").apply { mkdirs() }
        File(directory, "a.bin").writeBytes(ByteArray(4))
        File(directory, "b.bin").writeBytes(ByteArray(6))

        assertEquals(10L, StorageCache.sizeOf(File(cacheRoot, "media")))
        assertEquals(0L, StorageCache.sizeOf(File(cacheRoot, "missing")))
    }

    @Test
    fun clearMediaCacheRemovesMediaAndPreviewsOnly() {
        write("media/photo.bin", 100)
        write("thumbs/message.jpg", 20)
        write("avatars/chat.jpg", 10)
        write("stories/story.mp4", 30)
        write("story_out/upload.jpg", 5)
        write("updates/update.apk", 7)

        val freed = StorageCache.clearMediaCache(cacheRoot)

        assertEquals(130L, freed)
        assertFalse(File(cacheRoot, "media").exists())
        assertFalse(File(cacheRoot, "thumbs").exists())
        assertFalse(File(cacheRoot, "avatars").exists())
        assertTrue(File(cacheRoot, "stories/story.mp4").isFile)
        assertTrue(File(cacheRoot, "story_out/upload.jpg").isFile)
        assertTrue(File(cacheRoot, "updates/update.apk").isFile)
        assertTrue(cacheRoot.isDirectory)
    }

    @Test
    fun clearAllCacheKeepsNonRegenerableEntries() {
        write("media/photo.bin", 100)
        write("media/outbox/pending.jpg", 11)
        write("thumbs/message.jpg", 20)
        write("stories/story.mp4", 30)
        write("updates/update.apk", 7)
        write("media/exports/shared.html", 5)

        val freed = StorageCache.clearAllCache(cacheRoot)

        assertEquals(150L, freed)
        assertTrue(cacheRoot.isDirectory)
        assertTrue(File(cacheRoot, "updates/update.apk").isFile)
        assertTrue(File(cacheRoot, "media/outbox/pending.jpg").isFile)
        assertTrue(File(cacheRoot, "media/exports/shared.html").isFile)
        assertFalse(File(cacheRoot, "media/photo.bin").exists())
        assertFalse(File(cacheRoot, "thumbs").exists())
        assertFalse(File(cacheRoot, "stories").exists())
    }

    @Test
    fun clearingAnEmptyOrMissingCacheFreesNothing() {
        assertEquals(0L, StorageCache.clearMediaCache(cacheRoot))
        assertEquals(0L, StorageCache.clearAllCache(File(cacheRoot, "missing")))
        assertTrue(cacheRoot.isDirectory)
        assertEquals(0, cacheRoot.listFiles()?.size ?: 0)
    }

    @Test
    fun cleanupDoesNotReachFilesOutsideTheCache() {
        val outside = Files.createTempDirectory("ayu-storage-outside").toFile()
        try {
            val survivor = File(outside, "keep.bin").apply {
                writeBytes(ByteArray(12))
            }
            write("media/photo.bin", 100)

            StorageCache.clearAllCache(cacheRoot)
            StorageCache.clearMediaCache(cacheRoot)

            assertTrue(survivor.isFile)
            assertEquals(12L, survivor.length())
        } finally {
            outside.deleteRecursively()
        }
    }

    @Test
    fun formatSizeUsesTheSharedFormatter() {
        assertEquals("0 B", StorageCache.formatSize(0L))
        assertEquals("512 B", StorageCache.formatSize(512L))
        assertEquals("1.0 KB", StorageCache.formatSize(1024L))
        assertEquals("1.5 MB", StorageCache.formatSize(1024L * 1536L))
        assertEquals("2.0 GB", StorageCache.formatSize(1024L * 1024L * 2048L))
    }

    @Test
    fun storageStringsExistInBothLanguages() {
        listOf(EnglishStrings, RussianStrings).forEach { strings ->
            listOf(
                strings.storageTitle,
                strings.storageSummary,
                strings.storageCacheSection,
                strings.storageTotal,
                strings.storageMedia,
                strings.storageMediaDescription,
                strings.storagePreviews,
                strings.storagePreviewsDescription,
                strings.storageStories,
                strings.storageStoriesDescription,
                strings.storageOther,
                strings.storageOtherDescription,
                strings.storageCacheEmpty,
                strings.storageCacheUnavailable,
                strings.storageLoading,
                strings.storageRefresh,
                strings.storageDatabaseSection,
                strings.storageDatabaseSize,
                strings.storageMessages,
                strings.storageChats,
                strings.storageStatsUnavailable,
                strings.storageQuotaSection,
                strings.storageQuotaHint,
                strings.storageActions,
                strings.storageCleanMedia,
                strings.storageCleanMediaDescription,
                strings.storageClearAll,
                strings.storageClearAllDescription,
                strings.storageClearAllConfirmTitle,
                strings.storageClearAllConfirmText,
                strings.storageClearAllConfirm,
                strings.storageFreed,
                strings.storageClearFailed,
            ).forEach { value ->
                assertTrue("Missing localized storage string", value.isNotBlank())
            }
        }
    }

    @Test
    fun storageTitlesHaveExpectedTranslations() {
        assertEquals("Storage and cache", EnglishStrings.storageTitle)
        assertEquals("Хранилище и кэш", RussianStrings.storageTitle)
        assertEquals("Clear media cache", EnglishStrings.storageCleanMedia)
        assertEquals("Очистить медиа-кэш", RussianStrings.storageCleanMedia)
        assertEquals("Clear all cache", EnglishStrings.storageClearAll)
        assertEquals("Очистить весь кэш", RussianStrings.storageClearAll)
        assertEquals(
            "Освобождено %1\$s",
            RussianStrings.storageFreed,
        )
    }
}
