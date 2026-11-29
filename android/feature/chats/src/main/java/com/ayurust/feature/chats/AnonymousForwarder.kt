package com.ayurust.feature.chats

import com.ayurust.data.model.MediaKind
import com.ayurust.data.model.MediaRef
import com.ayurust.data.model.Message
import com.ayurust.data.repository.TelegramRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import java.io.File

/**
 * The repository calls needed to re-upload a message. Narrowed to an interface
 * so the download/upload workflow can be unit tested without a Telegram bridge.
 */
internal interface AnonymousForwardGateway {
    suspend fun downloadMedia(chatId: Long, messageId: Long, path: String): Result<Long>

    suspend fun sendText(chatId: Long, text: String): Result<*>

    suspend fun sendPhoto(chatId: Long, path: String, caption: String): Result<*>

    suspend fun sendFile(
        chatId: Long,
        path: String,
        caption: String,
        isVideo: Boolean,
        durationSecs: Int,
        width: Int,
        height: Int,
        mimeType: String,
    ): Result<*>

    suspend fun sendVoice(chatId: Long, path: String, durationSecs: Int): Result<*>

    suspend fun sendVideoNote(
        chatId: Long,
        path: String,
        width: Int,
        height: Int,
        durationSecs: Int,
    ): Result<*>
}

/** Production [AnonymousForwardGateway] backed by the existing repository. */
internal class TelegramAnonymousForwardGateway(
    private val telegram: TelegramRepository,
) : AnonymousForwardGateway {

    override suspend fun downloadMedia(chatId: Long, messageId: Long, path: String): Result<Long> =
        telegram.downloadMedia(chatId, messageId, path)

    override suspend fun sendText(chatId: Long, text: String): Result<*> =
        telegram.sendText(chatId, text, null, false)

    override suspend fun sendPhoto(chatId: Long, path: String, caption: String): Result<*> =
        telegram.sendPhoto(chatId, path, caption)

    override suspend fun sendFile(
        chatId: Long,
        path: String,
        caption: String,
        isVideo: Boolean,
        durationSecs: Int,
        width: Int,
        height: Int,
        mimeType: String,
    ): Result<*> = telegram.sendFile(
        chatId = chatId,
        path = path,
        caption = caption,
        isVideo = isVideo,
        durationSecs = durationSecs,
        width = width,
        height = height,
        mimeType = mimeType,
    )

    override suspend fun sendVoice(chatId: Long, path: String, durationSecs: Int): Result<*> =
        telegram.sendVoice(chatId, path, durationSecs)

    override suspend fun sendVideoNote(
        chatId: Long,
        path: String,
        width: Int,
        height: Int,
        durationSecs: Int,
    ): Result<*> = telegram.sendVideoNote(chatId, path, width, height, durationSecs)
}

/**
 * Re-sends a message without its author: downloads the media (unless the file
 * is already in the media cache) and uploads it as a new message.
 *
 * A downloaded copy is temporary and is removed in `finally`, so a failed
 * upload leaves no growing cache behind. Files already present under
 * `full/<chatId>` belong to the regular media cache, are reused without a
 * download and are left for the cache quota to evict.
 */
internal class AnonymousForwarder(
    private val gateway: AnonymousForwardGateway,
    private val cacheDir: File,
    private val sourceChatId: Long,
) {

    suspend fun forward(message: Message, toChatId: Long) {
        val plan = anonymousForwardPlan(message)
        if (!plan.supported) {
            throw IllegalArgumentException(
                plan.refusal ?: "message cannot be forwarded without the author",
            )
        }

        if (plan == AnonymousForwardPlan.TEXT) {
            gateway.sendText(toChatId, message.text.trim()).getOrThrow()
            return
        }

        val media = requireNotNull(message.media) { "media is missing" }
        val cached = cachedMediaFile(cacheDir, sourceChatId, message, media.kind)
        if (cached.isFile && cached.length() > 0L) {
            deliver(message, media, plan, cached, toChatId)
            return
        }

        val temporary = temporaryMediaFile(cacheDir, sourceChatId, message, media.kind)
        try {
            gateway.downloadMedia(sourceChatId, message.id, temporary.absolutePath).getOrThrow()
            check(temporary.isFile && temporary.length() > 0L) {
                "media could not be downloaded"
            }
            deliver(message, media, plan, temporary, toChatId)
        } finally {
            // Cleanup must also run when the upload was cancelled.
            withContext(NonCancellable + Dispatchers.IO) { temporary.delete() }
        }
    }

    private suspend fun deliver(
        message: Message,
        media: MediaRef,
        plan: AnonymousForwardPlan,
        file: File,
        toChatId: Long,
    ) {
        val path = file.absolutePath
        val caption = if (plan.captionEligible) message.text.trim() else ""

        when (plan) {
            AnonymousForwardPlan.PHOTO -> gateway.sendPhoto(toChatId, path, caption).getOrThrow()

            AnonymousForwardPlan.VIDEO -> gateway.sendFile(
                chatId = toChatId,
                path = path,
                caption = caption,
                isVideo = true,
                durationSecs = (media.durationSecs ?: 0).coerceAtLeast(0),
                width = (media.width ?: 0).coerceAtLeast(0),
                height = (media.height ?: 0).coerceAtLeast(0),
                mimeType = media.mimeType.ifBlank { "video/mp4" },
            ).getOrThrow()

            AnonymousForwardPlan.DOCUMENT, AnonymousForwardPlan.AUDIO -> gateway.sendFile(
                chatId = toChatId,
                path = path,
                caption = caption,
                isVideo = false,
                durationSecs = 0,
                width = 0,
                height = 0,
                mimeType = media.mimeType.ifBlank { "application/octet-stream" },
            ).getOrThrow()

            AnonymousForwardPlan.VOICE -> gateway.sendVoice(
                chatId = toChatId,
                path = path,
                durationSecs = (media.durationSecs ?: 1).coerceAtLeast(1),
            ).getOrThrow()

            AnonymousForwardPlan.VIDEO_NOTE -> gateway.sendVideoNote(
                chatId = toChatId,
                path = path,
                width = (media.width ?: 0).coerceAtLeast(0),
                height = (media.height ?: 0).coerceAtLeast(0),
                durationSecs = (media.durationSecs ?: 0).coerceAtLeast(0),
            ).getOrThrow()

            else -> throw IllegalArgumentException(
                plan.refusal ?: "message cannot be forwarded without the author",
            )
        }

        // Telegram has no caption for voice notes and round videos, so their
        // text follows the media as an ordinary message.
        if (!plan.captionEligible && message.text.isNotBlank()) {
            gateway.sendText(toChatId, message.text.trim()).getOrThrow()
        }
    }
}

/** Path of the regular media cache entry for [message]; not owned by the forwarder. */
internal fun cachedMediaFile(
    cacheDir: File,
    chatId: Long,
    message: Message,
    kind: MediaKind,
): File = File(File(cacheDir, "full/$chatId"), "${message.id}.${extensionForKind(kind)}")

/** Private copy used only for the duration of one upload. */
internal fun temporaryMediaFile(
    cacheDir: File,
    chatId: Long,
    message: Message,
    kind: MediaKind,
): File {
    val directory = File(cacheDir, "anon-out/$chatId").apply { mkdirs() }
    return File(
        directory,
        "${message.id}-${System.currentTimeMillis()}.${extensionForKind(kind)}",
    )
}

/** File extension of a media kind, matching the regular media cache. */
internal fun extensionForKind(kind: MediaKind): String = when (kind) {
    MediaKind.PHOTO -> "jpg"
    MediaKind.VIDEO -> "mp4"
    MediaKind.VIDEO_NOTE -> "mp4"
    MediaKind.ANIMATION -> "mp4"
    MediaKind.VOICE -> "ogg"
    MediaKind.AUDIO -> "mp3"
    MediaKind.STICKER -> "webp"
    MediaKind.DOCUMENT -> "bin"
}
