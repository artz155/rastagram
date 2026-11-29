package com.ayurust.feature.chats

import com.ayurust.data.model.MediaKind
import com.ayurust.data.model.Message

/**
 * How AyuGram-style "forward without the original author" can be carried out.
 *
 * The message is re-sent as new content instead of a server forward, so the
 * target chat gets no "Forwarded from" header. Text is copied as text; media is
 * downloaded and uploaded again through the existing repository send methods.
 * Cases that would need an API this client does not have yet are reported
 * honestly instead of silently falling back to a server forward.
 */
internal enum class AnonymousForwardPlan(val supported: Boolean) {
    /** Plain text without media is re-sent as a new text message. */
    TEXT(supported = true),
    PHOTO(supported = true),
    VIDEO(supported = true),
    /** Documents, animations and audio share the generic file upload. */
    DOCUMENT(supported = true),
    VOICE(supported = true),
    AUDIO(supported = true),
    VIDEO_NOTE(supported = true),

    /** Albums are grouped; re-uploading one item would silently drop the rest. */
    UNSUPPORTED_ALBUM(supported = false),
    /** Anti-recall keeps deleted rows; they must never be re-sent. */
    UNSUPPORTED_DELETED(supported = false),
    /** No text and no media: nothing to forward. */
    UNSUPPORTED_EMPTY(supported = false),
    /** Media without a server id or a known file size cannot be downloaded. */
    UNSUPPORTED_MEDIA(supported = false),
    /** Stickers have no repository re-upload method. */
    UNSUPPORTED_KIND(supported = false),
    ;

    /**
     * Whether the repository method used for this plan accepts a caption.
     * Voice notes and round videos have no caption field, so their text is sent
     * as a separate message after the media.
     */
    val captionEligible: Boolean
        get() = this == PHOTO || this == VIDEO || this == DOCUMENT || this == AUDIO
}

/**
 * Chooses the re-send route for [message]. Pure: no network, no storage, so the
 * UI can decide whether the checkbox is enabled and tests can cover every branch.
 */
internal fun anonymousForwardPlan(message: Message): AnonymousForwardPlan {
    if (message.deleted) return AnonymousForwardPlan.UNSUPPORTED_DELETED
    // A grouped message is one item of an album; the whole album would have to
    // be re-uploaded together to stay meaningful, which is not implemented yet.
    if (message.groupedId != null) return AnonymousForwardPlan.UNSUPPORTED_ALBUM

    val media = message.media
    if (media == null) {
        return if (message.text.isBlank()) {
            AnonymousForwardPlan.UNSUPPORTED_EMPTY
        } else {
            AnonymousForwardPlan.TEXT
        }
    }

    if (message.id <= 0 || media.id.isBlank() || media.sizeBytes <= 0L) {
        return AnonymousForwardPlan.UNSUPPORTED_MEDIA
    }

    return when (media.kind) {
        MediaKind.PHOTO -> AnonymousForwardPlan.PHOTO
        MediaKind.VIDEO, MediaKind.ANIMATION -> AnonymousForwardPlan.VIDEO
        MediaKind.DOCUMENT -> AnonymousForwardPlan.DOCUMENT
        MediaKind.VOICE -> AnonymousForwardPlan.VOICE
        MediaKind.AUDIO -> AnonymousForwardPlan.AUDIO
        MediaKind.VIDEO_NOTE -> AnonymousForwardPlan.VIDEO_NOTE
        MediaKind.STICKER -> AnonymousForwardPlan.UNSUPPORTED_KIND
    }
}

/** Whether the message can be re-sent without its original author. */
internal fun canForwardAnonymously(message: Message): Boolean =
    anonymousForwardPlan(message).supported

/**
 * User-facing reason when [AnonymousForwardPlan.supported] is false; `null` for
 * routes that can be forwarded.
 */
internal val AnonymousForwardPlan.refusal: String?
    get() = when (this) {
        AnonymousForwardPlan.UNSUPPORTED_ALBUM -> "Альбомы пока нельзя переслать без автора"
        AnonymousForwardPlan.UNSUPPORTED_DELETED -> "Удалённое сообщение нельзя переслать"
        AnonymousForwardPlan.UNSUPPORTED_EMPTY -> "В сообщении нет текста или медиа"
        AnonymousForwardPlan.UNSUPPORTED_MEDIA -> "Медиа ещё не готово к пересылке"
        AnonymousForwardPlan.UNSUPPORTED_KIND -> "Этот вид медиа нельзя переслать без автора"
        else -> null
    }
