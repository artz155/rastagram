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
            val animated = isAnimatedSource(file)
            // A WebM is only a renderable choice when the WebP fallback exists:
            // Media3 cannot expose VP9 alpha, and the engine deliberately shows
            // the thumb. Without one the grid keeps the emoji instead of a
            // black rectangle.
            if (animated && file.name.endsWith(".webm")) {
                val thumb = fileFor(id)
                if (!thumb.isFile || thumb.length() <= 0L) return@forEach
            }
            val existing = paths[id]
            if (existing == null || animated) {
                paths[id] = file.absolutePath
            }
        }
        return paths
    }

    /** Cached path for [stickerId], or `null` when the preview is missing. */
    fun cachedPath(stickerId: Long): String? {
        val full = cachedFullMediaPath(stickerId)
        if (full != null) {
            // A WebM without its WebP fallback is not renderable: Media3 does
            // not expose VP9 alpha and the engine shows the thumb instead.
            if (full.endsWith(".webm") && cachedThumbPath(stickerId) == null) return null
            return full
        }
        return cachedThumbPath(stickerId)
    }

    /**
     * Full animated file next to the static preview, when a downloader stored
     * one (`<id>.tgs`, `<id>.webm`, `<id>.json`).
     *
     * [fullMediaTarget] is the write destination for the bridge download; this
     * lookup is what makes an already cached full file win over the WebP thumb.
     */
    fun cachedFullMediaPath(stickerId: Long): String? {
        if (stickerId <= 0L) return null
        for (extension in ANIMATED_EXTENSIONS) {
            val file = File(directory, "$stickerId$extension")
            if (file.isFile && file.length() > 0L) return file.absolutePath
        }
        return null
    }

    /** `true` when [path] is a full animated file rather than a WebP thumbnail. */
    fun isAnimatedMediaPath(path: String): Boolean =
        ANIMATED_EXTENSIONS.any { path.endsWith(it) }

    /**
     * Destination of the full animated sticker document for [stickerId].
     *
     * Only TGS and WebM need a separate full file: static WebP stickers already
     * use the same WebP bytes as their preview. `null` means "use the thumbnail
     * path", so callers can fall back without knowing MIME details.
     */
    fun fullMediaTarget(stickerId: Long, mimeType: String): String? {
        if (stickerId <= 0L) return null
        val extension = when (mimeType.substringBefore(';').trim().lowercase()) {
            "application/x-tgsticker" -> "tgs"
            "video/webm" -> "webm"
            else -> return null
        }
        directory.mkdirs()
        return File(directory, "$stickerId.$extension").absolutePath
    }

    /**
     * Returns the best cached media path: a full TGS/WebM file when present,
     * otherwise the WebP preview. Downloads the preview when neither exists.
     * Failures answer `null`; the grid keeps the sticker emoji.
     */
    suspend fun ensure(stickerId: Long): String? {
        if (stickerId <= 0L) return null
        cachedPath(stickerId)?.let { return it }
        return ensureThumb(stickerId)
    }

    /**
     * Ensures the WebP preview specifically, even when a full animated file is
     * already cached. This is the fallback for a WebM whose alpha the renderer
     * cannot show and for a TGS that fails to parse.
     */
    suspend fun ensureThumb(stickerId: Long): String? {
        if (stickerId <= 0L) return null
        cachedThumbPath(stickerId)?.let { return it }
        return withContext(Dispatchers.IO) {
            permits.withPermit {
                cachedThumbPath(stickerId)?.let { return@withPermit it }
                downloadThumb(stickerId)
            }
        }
    }

    private fun cachedThumbPath(stickerId: Long): String? {
        val file = fileFor(stickerId)
        return if (file.isFile && file.length() > 0L) file.absolutePath else null
    }

    private suspend fun downloadThumb(stickerId: Long): String? {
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
            return null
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
        return target.absolutePath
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
