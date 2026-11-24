package com.ayurust.feature.chats.media

import com.ayurust.data.model.MediaKind
import com.ayurust.data.model.Message
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File

/** Kinds that Telegram can render from a small server-side preview. */
internal val MediaKind.hasPreview: Boolean
    get() = this != MediaKind.VOICE &&
        this != MediaKind.AUDIO &&
        this != MediaKind.DOCUMENT

/**
 * Downloads and caches small JPEG previews for the media of one chat.
 *
 * Files live under `<cacheDir>/thumbs/<chatId>/<messageId>.jpg`. Concurrent
 * requests for the same message share one download, and at most
 * [MAX_PARALLEL] downloads run at once, so scrolling a media-heavy history
 * neither floods the network nor duplicates work.
 *
 * The store never throws for a failed download: [ensure] answers `null` and the
 * bubble keeps its placeholder. It is scoped to the conversation ViewModel and
 * therefore cancelled together with it.
 */
class ThumbnailStore(
    cacheDir: File,
    chatId: Long,
    private val scope: CoroutineScope,
    private val fetch: suspend (messageId: Long, path: String) -> Result<Long>,
) {
    private val directory = File(cacheDir, "thumbs/$chatId")
    private val mutex = Mutex()
    private val inFlight = mutableMapOf<Long, Deferred<String?>>()
    private val permits = Semaphore(MAX_PARALLEL)

    /**
     * Returns the cached preview path for [message], downloading it if needed.
     * Kinds without previews and temporary (non server) ids return `null`.
     */
    suspend fun ensure(message: Message): String? {
        val media = message.media ?: return null
        if (message.id <= 0 || !media.kind.hasPreview) return null
        val cached = fileFor(message.id)
        if (cached.isFile && cached.length() > 0) return cached.absolutePath
        val job = mutex.withLock {
            inFlight[message.id] ?: scope.async(Dispatchers.IO, start = CoroutineStart.LAZY) {
                try {
                    download(message.id)
                } finally {
                    withContext(NonCancellable) {
                        mutex.withLock { inFlight.remove(message.id) }
                    }
                }
            }.also { inFlight[message.id] = it }
        }
        job.start()
        return job.await()
    }

    private suspend fun download(messageId: Long): String? {
        val partial = File(directory, "$messageId.jpg.tmp")
        try {
            return permits.withPermit {
                val target = fileFor(messageId)
                if (target.isFile && target.length() > 0) return@withPermit target.absolutePath
                directory.mkdirs()
                val size = fetch(messageId, partial.absolutePath).getOrNull()
                if (size == null || size <= 0L || !partial.isFile || partial.length() == 0L) {
                    partial.delete()
                    return@withPermit null
                }
                target.delete()
                if (!partial.renameTo(target)) {
                    partial.copyTo(target, overwrite = true)
                    partial.delete()
                }
                target.absolutePath
            }
        } catch (cancelled: CancellationException) {
            partial.delete()
            throw cancelled
        }
    }

    private fun fileFor(messageId: Long): File = File(directory, "$messageId.jpg")

    private companion object {
        const val MAX_PARALLEL = 3
    }
}
