package com.ayurust.data.cache

import java.io.File

/**
 * Disk quota for the on-demand media cache.
 *
 * Playback/preview files live under `cache/media`; nothing there is a source of
 * truth, so the oldest ones are deleted first when the cache grows past the
 * quota. Uploads that are still in flight (`outbox/`, `voice-out/`) and files
 * touched in the last few minutes are never evicted.
 */
object MediaCache {

    /** Quota choices in megabytes; 0 means "no limit". */
    val QUOTA_OPTIONS_MB = listOf(256L, 512L, 1024L, 2048L, 0L)

    const val DEFAULT_QUOTA_MB = 1024L

    private const val MB = 1024L * 1024L
    private const val PROTECTED_WINDOW_MS = 10L * 60L * 1000L
    private val PROTECTED_DIRS = setOf("outbox", "voice-out")

    fun quotaBytes(quotaMb: Long): Long = if (quotaMb <= 0) 0L else quotaMb * MB

    fun totalBytes(mediaDir: File): Long =
        if (!mediaDir.isDirectory) 0L else mediaDir.walkTopDown()
            .filter { it.isFile }
            .sumOf { it.length() }

    /**
     * Deletes the oldest cache files until the directory fits into [quotaBytes].
     * Returns the number of bytes freed. A zero quota keeps everything.
     */
    fun evict(
        mediaDir: File,
        quotaBytes: Long,
        nowMs: Long = System.currentTimeMillis(),
    ): Long {
        if (quotaBytes <= 0 || !mediaDir.isDirectory) return 0L
        var size = totalBytes(mediaDir)
        if (size <= quotaBytes) return 0L
        val candidates = mediaDir.walkTopDown()
            .filter { it.isFile }
            .filter { file -> !isProtected(mediaDir, file, nowMs) }
            .sortedBy { it.lastModified() }
            .toList()
        var freed = 0L
        for (file in candidates) {
            if (size <= quotaBytes) break
            val length = file.length()
            if (file.delete()) {
                size -= length
                freed += length
            }
        }
        return freed
    }

    private fun isProtected(mediaDir: File, file: File, nowMs: Long): Boolean {
        if (nowMs - file.lastModified() < PROTECTED_WINDOW_MS) return true
        val relative = file.relativeTo(mediaDir).path.replace('\\', '/')
        return PROTECTED_DIRS.any { relative == it || relative.startsWith("$it/") }
    }
}
