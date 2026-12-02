package com.ayurust.feature.chats

import com.ayurust.data.model.MediaKind
import com.ayurust.ui.strings.UiStrings

/**
 * Second line of a chat row.
 *
 * A photo, video, sticker or voice message without a caption has an empty text,
 * so the dialog preview is empty as well. Without [mediaKind] the row used to
 * say "No messages yet" even when the chat had unread messages. The kind is
 * resolved from the cached last message and localised here, while a real text
 * preview always wins.
 */
internal fun chatRowPreview(
    preview: String,
    mediaKind: MediaKind?,
    mediaLabel: (MediaKind) -> String,
    emptyLabel: String,
): String = when {
    preview.isNotBlank() -> preview
    mediaKind != null -> mediaLabel(mediaKind)
    else -> emptyLabel
}

/** Localised name of a media-only last message. */
internal fun mediaPreviewLabel(kind: MediaKind, strings: UiStrings): String = when (kind) {
    MediaKind.PHOTO -> strings.previewPhoto
    MediaKind.VIDEO -> strings.previewVideo
    MediaKind.VIDEO_NOTE -> strings.previewVideoNote
    MediaKind.ANIMATION -> strings.previewAnimation
    MediaKind.VOICE -> strings.previewVoice
    MediaKind.AUDIO -> strings.previewAudio
    MediaKind.DOCUMENT -> strings.previewDocument
    MediaKind.STICKER -> strings.previewSticker
}
