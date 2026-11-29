package com.ayurust.app

import com.ayurust.data.cache.MediaCache
import com.ayurust.data.cache.MediaCacheSettings
import java.io.File

/**
 * Cache housekeeping that runs once per launch, off the main thread.
 *
 * Downloads already evict on write, but a phone that only reads cached media
 * never shrinks the folder, and temporary files from a killed process stay
 * forever. Both are handled here; nothing outside the media cache is touched.
 */
object CacheMaintenance {

    /** Temporary anonymous-forward copies older than this are abandoned. */
    const val ANON_OUT_MAX_AGE_MS = 24L * 60 * 60 * 1000

    /** Exported HTML files are shared immediately; older copies are garbage. */
    const val EXPORTS_MAX_AGE_MS = 24L * 60 * 60 * 1000

    /** Conversation thumbnails stay under this budget, oldest removed first. */
    const val THUMBNAIL_MAX_BYTES = 128L * 1024 * 1024

    data class Result(val freedBytes: Long, val removedFiles: Int)

    fun run(context: android.content.Context, nowMs: Long = System.currentTimeMillis()): Result {
        val media = File(context.cacheDir, "media")
        val quota = MediaCacheSettings(context).quotaBytes
        val freed = runCatching { MediaCache.evict(media, quota, nowMs) }.getOrDefault(0L)
        val thumbFreed = pruneToBudget(File(media, "thumbs"), THUMBNAIL_MAX_BYTES)
        var removed = 0
        removed += pruneOlderThan(File(media, "anon-out"), nowMs, ANON_OUT_MAX_AGE_MS)
        removed += pruneOlderThan(File(media, "exports"), nowMs, EXPORTS_MAX_AGE_MS)
        return Result(freedBytes = freed + thumbFreed, removedFiles = removed)
    }

    /**
     * Deletes the oldest files until the directory fits [maxBytes]. Thumbnails
     * are pure cache: dropping one only costs a re-download when it is shown.
     */
    fun pruneToBudget(directory: File, maxBytes: Long): Long {
        if (!directory.isDirectory || maxBytes <= 0L) return 0L
        val files = ArrayList<File>()
        collectFiles(directory, files, 0)
        var total = files.sumOf { it.length() }
        if (total <= maxBytes) return 0L
        var freed = 0L
        for (file in files.sortedBy { it.lastModified() }) {
            if (total <= maxBytes) break
            val size = file.length()
            if (file.delete()) {
                total -= size
                freed += size
            }
        }
        return freed
    }

    private fun collectFiles(directory: File, into: MutableList<File>, depth: Int) {
        if (depth > 32) return
        directory.listFiles()?.forEach { child ->
            if (child.isDirectory) collectFiles(child, into, depth + 1) else if (child.isFile) into += child
        }
    }

    /** Deletes files first seen before `nowMs - maxAgeMs`; returns the count. */
    fun pruneOlderThan(directory: File, nowMs: Long, maxAgeMs: Long): Int {
        if (!directory.isDirectory) return 0
        var removed = 0
        directory.listFiles()?.forEach { child ->
            if (child.isFile && isStale(child.lastModified(), nowMs, maxAgeMs)) {
                if (child.delete()) removed += 1
            } else if (child.isDirectory) {
                removed += pruneOlderThan(child, nowMs, maxAgeMs)
            }
        }
        return removed
    }

    fun isStale(lastModifiedMs: Long, nowMs: Long, maxAgeMs: Long): Boolean =
        lastModifiedMs > 0L && nowMs - lastModifiedMs > maxAgeMs
}
