package com.ayurust.feature.chats.media

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Disk cache for recent-sticker previews.
 *
 * Files live under `<cacheDir>/stickers/<stickerId>.webp`, the same location the
 * picker always used, so previews downloaded in an earlier session are reused
 * without a request. [ensure] checks the disk under a download permit and
 * writes through a temporary file, which keeps a truncated download from ever
 * being treated as cached.
 *
 * The cache itself holds no coroutines: downloads run in the caller's scope, so
 * cancelling the prefetch job (panel closed, ViewModel cleared) stops them.
 */
class StickerThumbCache(
    cacheDir: File,
    private val fetch: suspend (stickerId: Long, path: String) -> Result<Long>,
) {
    private val directory = File(cacheDir, "stickers")
    private val permits = Semaphore(MAX_PARALLEL)

    /** Preview paths already on disk, keyed by sticker id. */
    fun cachedPaths(): Map<Long, String> {
        val files = directory.listFiles() ?: return emptyMap()
        val paths = HashMap<Long, String>(files.size)
        files.forEach { file ->
            val id = stickerIdOf(file) ?: return@forEach
            if (!file.isFile || file.length() <= 0L) return@forEach
            val existing = paths[id]
            // A full Lottie/WebM file is the only source of animation; prefer
            // it over the static preview when both exist for the same id.
            if (existing == null || isAnimatedSource(file)) {
                paths[id] = file.absolutePath
            }
        }
        return paths
    }

    /** Cached path for [stickerId], or `null` when the preview is missing. */
    fun cachedPath(stickerId: Long): String? {
        cachedFullMediaPath(stickerId)?.let { return it }
        val file = fileFor(stickerId)
        return if (file.isFile && file.length() > 0L) file.absolutePath else null
    }

    /**
     * Full animated file next to the static preview, when a downloader stored
     * one (`<id>.tgs`, `<id>.webm`, `<id>.json`).
     *
     * The current bridge only exposes `downloadStickerThumb`, so this normally
     * answers `null`; the lookup keeps the animated path working as soon as a
     * full-file download is added without changing this cache's contract.
     */
    fun cachedFullMediaPath(stickerId: Long): String? {
        if (stickerId <= 0L) return null
        for (extension in ANIMATED_EXTENSIONS) {
            val file = File(directory, "$stickerId$extension")
            if (file.isFile && file.length() > 0L) return file.absolutePath
        }
        return null
    }

    /**
     * Returns the cached preview path, downloading it first when needed.
     * Failures answer `null`; the grid keeps the sticker emoji.
     */
    suspend fun ensure(stickerId: Long): String? {
        if (stickerId <= 0L) return null
        cachedPath(stickerId)?.let { return it }
        return withContext(Dispatchers.IO) {
            permits.withPermit {
                cachedPath(stickerId)?.let { return@withPermit it }
                // Unique temporary name: a cancelled prefetch and a reopen can
                // legitimately download the same id at once, and they must not
                // write into one file.
                val partial = File(
                    directory,
                    "$stickerId.${System.currentTimeMillis()}-${System.nanoTime()}.webp.tmp",
                )
                val size = try {
                    directory.mkdirs()
                    fetch(stickerId, partial.absolutePath).getOrNull()
                } catch (cancelled: CancellationException) {
                    partial.delete()
                    throw cancelled
                } catch (_: Throwable) {
                    null
                }
                if (size == null || size <= 0L || !partial.isFile || partial.length() == 0L) {
                    partial.delete()
                    return@withPermit null
                }
                val target = fileFor(stickerId)
                try {
                    target.delete()
                    if (!partial.renameTo(target)) {
                        partial.copyTo(target, overwrite = true)
                    }
                } finally {
                    // A failed rename/copy must not leave the temp file behind.
                    partial.delete()
                }
                target.absolutePath
            }
        }
    }

    private fun fileFor(stickerId: Long): File = File(directory, "$stickerId.webp")

    private fun stickerIdOf(file: File): Long? {
        val extension = KNOWN_EXTENSIONS.firstOrNull { file.name.endsWith(it) } ?: return null
        return file.name.removeSuffix(extension).toLongOrNull()
    }

    private fun isAnimatedSource(file: File): Boolean =
        ANIMATED_EXTENSIONS.any { file.name.endsWith(it) }

    private companion object {
        const val EXTENSION = ".webp"
        val ANIMATED_EXTENSIONS = listOf(".tgs", ".webm", ".json")
        val KNOWN_EXTENSIONS = listOf(EXTENSION) + ANIMATED_EXTENSIONS
        const val MAX_PARALLEL = com.ayurust.feature.chats.StickerPrefetchPolicy.MAX_PARALLEL
    }
}
