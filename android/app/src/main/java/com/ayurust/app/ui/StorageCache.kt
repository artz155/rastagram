package com.ayurust.app.ui

import com.ayurust.ui.components.formatByteSize
import java.io.File
import java.io.IOException
import java.nio.file.Files

/**
 * How the app cache is split on the storage screen. Every byte under
 * `cacheDir` lands in exactly one bucket, so the four sizes add up to the total
 * the system would report for the directory.
 */
data class CacheUsage(
    val mediaBytes: Long = 0L,
    val previewBytes: Long = 0L,
    val storyBytes: Long = 0L,
    val otherBytes: Long = 0L,
) {
    val totalBytes: Long get() = mediaBytes + previewBytes + storyBytes + otherBytes

    val isEmpty: Boolean get() = totalBytes == 0L
}

/**
 * Pure file-system logic behind the storage screen.
 *
 * Only the app's own cache directory is ever touched: the media/preview cleanup
 * removes the known download folders, "clear everything" removes the direct
 * children of `cacheDir` but never the directory itself. The database, session
 * files, plugins and `filesDir` live elsewhere and are out of reach here.
 */
object StorageCache {

    /** Downloaded playback files: `cacheDir/media`. */
    val MEDIA_DIRECTORIES = listOf("media")

    /** Generated previews: message thumbnails and chat avatars. */
    val PREVIEW_DIRECTORIES = listOf("thumbs", "avatars")

    /**
     * Cache entries that are not regenerable on demand: a downloaded update may
     * already be handed to the installer, and outbox files belong to an upload
     * in flight. "Clear everything" must keep them.
     */
    private val PROTECTED_PATHS = setOf(
        "updates",
        "media/outbox",
        "media/voice-out",
        "media/exports",
    )

    /** Story playback and story uploads that have not been sent yet. */
    val STORY_DIRECTORIES = listOf("stories", "story_out")

    private const val MAX_DEPTH = 32

    /** Walks the cache once and returns the per-category sizes. Missing folders count as zero. */
    fun usage(cacheRoot: File): CacheUsage {
        if (!cacheRoot.isDirectory) return CacheUsage()
        // Conversation thumbnails live inside `media/thumbs` (the store is rooted
        // at cacheDir/media), so they must be reported as previews, not media.
        val nestedThumbs = sizeOf(File(cacheRoot, "media/thumbs"))
        var media = 0L
        var previews = nestedThumbs
        var stories = 0L
        var other = 0L
        cacheRoot.listFiles()?.forEach { child ->
            val bytes = sizeOf(child)
            when (child.name) {
                in MEDIA_DIRECTORIES -> media += (bytes - nestedThumbs).coerceAtLeast(0L)
                in PREVIEW_DIRECTORIES -> previews += bytes
                in STORY_DIRECTORIES -> stories += bytes
                else -> other += bytes
            }
        }
        return CacheUsage(
            mediaBytes = media,
            previewBytes = previews,
            storyBytes = stories,
            otherBytes = other,
        )
    }

    /**
     * Recursive size of a file or folder. Symlinks are not followed, so the walk
     * cannot escape the cache or loop on a cycle.
     */
    fun sizeOf(file: File): Long = sizeOf(file, HashSet(), 0)

    private fun sizeOf(file: File, visited: MutableSet<String>, depth: Int): Long {
        if (depth > MAX_DEPTH) return 0L
        return try {
            when {
                Files.isSymbolicLink(file.toPath()) -> 0L
                file.isFile -> file.length()
                !file.isDirectory -> 0L
                !visited.add(file.canonicalPath) -> 0L
                else -> file.listFiles()?.sumOf { sizeOf(it, visited, depth + 1) } ?: 0L
            }
        } catch (_: IOException) {
            0L
        } catch (_: SecurityException) {
            0L
        }
    }

    /**
     * Deletes `media/`, `thumbs/` and `avatars/`; returns the number of bytes
     * freed. Stories, uploads, the database and everything outside `cacheDir`
     * stay untouched.
     */
    fun clearMediaCache(cacheRoot: File): Long =
        clearNamedDirectories(cacheRoot, MEDIA_DIRECTORIES + PREVIEW_DIRECTORIES)

    /**
     * Deletes every direct child of `cacheDir` except entries that cannot be
     * regenerated (a downloaded update, an upload still in the outbox, an export
     * already shared with another app); the folder itself stays. Returns the
     * number of bytes freed.
     */
    fun clearAllCache(cacheRoot: File): Long {
        if (!cacheRoot.isDirectory) return 0L
        var freed = 0L
        cacheRoot.listFiles()?.forEach { child ->
            if (!isInside(cacheRoot, child)) return@forEach
            if (child.name in PROTECTED_PATHS) return@forEach
            if (child.name == "media" && child.isDirectory) {
                child.listFiles()?.forEach { nested ->
                    val relative = "media/${nested.name}"
                    if (relative !in PROTECTED_PATHS && isInside(cacheRoot, nested)) {
                        freed += deleteTree(nested)
                    }
                }
            } else {
                freed += deleteTree(child)
            }
        }
        return freed
    }

    fun formatSize(bytes: Long): String = formatByteSize(bytes)

    private fun clearNamedDirectories(cacheRoot: File, names: List<String>): Long {
        if (!cacheRoot.isDirectory) return 0L
        var freed = 0L
        names.distinct().forEach { name ->
            val directory = File(cacheRoot, name)
            if (isInside(cacheRoot, directory)) freed += deleteTree(directory)
        }
        return freed
    }

    private fun deleteTree(file: File): Long {
        return try {
            when {
                Files.isSymbolicLink(file.toPath()) -> {
                    file.delete()
                    0L
                }
                file.isDirectory -> {
                    var freed = 0L
                    file.listFiles()?.forEach { child -> freed += deleteTree(child) }
                    file.delete()
                    freed
                }
                file.isFile -> {
                    val bytes = file.length()
                    if (file.delete()) bytes else 0L
                }
                else -> 0L
            }
        } catch (_: IOException) {
            0L
        } catch (_: SecurityException) {
            0L
        }
    }

    /** Lexical containment check: `..` cannot smuggle a target outside the root. */
    private fun isInside(root: File, candidate: File): Boolean {
        val rootPath = root.absoluteFile.toPath().normalize()
        val candidatePath = candidate.absoluteFile.toPath().normalize()
        return candidatePath != rootPath && candidatePath.startsWith(rootPath)
    }
}
