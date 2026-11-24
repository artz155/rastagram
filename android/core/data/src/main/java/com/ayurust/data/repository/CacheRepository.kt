package com.ayurust.data.repository

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * On-disk media cache under the app's cache directory.
 *
 * Playback and previews download into `media/` (thumbnails, full files, outbox).
 * Android may reclaim the directory at any time, so nothing here is a source of
 * truth; the numbers are only for the storage screen.
 */
class CacheRepository(
    cacheRoot: File,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private val mediaDir = File(cacheRoot, "media")

    suspend fun mediaBytes(): Long = withContext(dispatcher) {
        mediaDir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }

    /** Deletes every cached media file; returns the number of bytes freed. */
    suspend fun clearMedia(): Long = withContext(dispatcher) {
        val freed = mediaBytes()
        mediaDir.listFiles()?.forEach { entry -> entry.deleteRecursively() }
        freed
    }
}
