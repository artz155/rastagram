package com.ayurust.feature.chats

import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Lazily downloads profile photos for the chat list.
 *
 * Files are keyed by chat id under `cacheDir/avatars`, so a chat without a photo
 * leaves no file and the row keeps its generated initials avatar. Requests are
 * deduplicated per chat id; transient failures (the Telegram session may still
 * be syncing its peer map) are retried a few times before the chat is skipped.
 */
class AvatarStore(
    private val directory: File,
    private val scope: CoroutineScope,
    private val fetch: suspend (chatId: Long, path: String) -> Boolean?,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val mutex = Mutex()
    private val inFlight = mutableSetOf<Long>()
    private val failedUntil = mutableMapOf<Long, Long>()
    private val permits = kotlinx.coroutines.sync.Semaphore(AvatarRetryPolicy.MAX_CONCURRENT)

    fun pathFor(chatId: Long): File = File(directory, "$chatId.jpg")

    fun cached(chatId: Long): String? {
        val file = pathFor(chatId)
        return if (file.isFile && file.length() > 0L) file.absolutePath else null
    }

    /** Starts a download when needed and reports the cached path when it exists. */
    fun request(chatId: Long, onReady: (Long, String) -> Unit) {
        cached(chatId)?.let { path ->
            onReady(chatId, path)
            return
        }
        scope.launch {
            val shouldFetch = mutex.withLock {
                if (!AvatarRetryPolicy.shouldAttempt(chatId in inFlight, failedUntil[chatId], now())) {
                    false
                } else {
                    inFlight += chatId
                    true
                }
            }
            if (!shouldFetch) return@launch
            try {
                directory.mkdirs()
                val target = pathFor(chatId)
                var attempt = 0
                while (attempt < 3) {
                    val downloaded = permits.withPermit {
                        withContext(Dispatchers.IO) {
                            fetch(chatId, target.absolutePath)
                        }
                    }
                    when (downloaded) {
                        true -> {
                            if (target.isFile && target.length() > 0L) {
                                onReady(chatId, target.absolutePath)
                            }
                            return@launch
                        }
                        false -> {
                            // The peer exists but has no profile photo.
                            target.delete()
                            mutex.withLock {
                                failedUntil[chatId] = AvatarRetryPolicy.nextAttemptAt(now())
                            }
                            return@launch
                        }
                        null -> {
                            attempt += 1
                            if (attempt < 3) delay(3_000)
                        }
                    }
                }
                mutex.withLock {
                    failedUntil[chatId] = AvatarRetryPolicy.nextAttemptAt(now())
                }
                Log.w("AyuAvatars", "avatar $chatId unavailable after retries")
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                mutex.withLock {
                    failedUntil[chatId] = AvatarRetryPolicy.nextAttemptAt(now())
                }
                Log.w("AyuAvatars", "avatar $chatId failed: ${error.message}")
            } finally {
                mutex.withLock { inFlight -= chatId }
            }
        }
    }
}
