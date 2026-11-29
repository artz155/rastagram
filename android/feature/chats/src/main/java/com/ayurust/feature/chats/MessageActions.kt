package com.ayurust.feature.chats

import com.ayurust.data.model.Message

/**
 * Which message-menu actions apply to a message. Kept pure so the menu rules can
 * be unit-tested without a Compose host.
 *
 * "Save to gallery" is only offered for media that is already downloaded: the
 * menu must never start a hidden download, so the caller passes whether the file
 * is in the local full-size cache ([mediaCached]).
 */
object MessageActions {

    data class Availability(
        /** "Copy text" and "Select text" need a non-blank body or caption. */
        val copyText: Boolean,
        val selectText: Boolean,
        /** "Copy link" needs a server id and a link [MessageLink] could build. */
        val copyLink: Boolean,
        /** Saving needs media and an already cached file. */
        val saveToGallery: Boolean,
    )

    fun availability(
        message: Message,
        link: String?,
        mediaCached: Boolean,
    ): Availability {
        val hasText = message.text.isNotBlank()
        return Availability(
            copyText = hasText,
            selectText = hasText,
            copyLink = message.id > 0L && link != null,
            saveToGallery = message.media != null && mediaCached,
        )
    }
}
