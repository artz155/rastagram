package com.ayurust.feature.chats

import com.ayurust.data.model.MediaKind
import com.ayurust.data.model.MediaRef
import com.ayurust.data.model.Message
import com.ayurust.data.model.MessageStatus
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MessageActionsTest {

    private fun message(
        id: Long = 10,
        text: String = "",
        media: MediaRef? = null,
    ) = Message(
        id = id,
        chatId = -1_000_000_000_000L - 42L,
        senderId = 1,
        sentAt = 0,
        text = text,
        outgoing = false,
        status = MessageStatus.SENT,
        replyTo = null,
        media = media,
    )

    private fun media(kind: MediaKind) = MediaRef(
        id = "m1",
        kind = kind,
        sizeBytes = 100,
        mimeType = "application/octet-stream",
    )

    @Test
    fun textMessageOffersCopyAndSelectButNotSaveLinkWithoutAddress() {
        val actions = MessageActions.availability(
            message = message(text = "hello"),
            link = null,
            mediaCached = false,
        )

        assertTrue(actions.copyText)
        assertTrue(actions.selectText)
        assertFalse(actions.copyLink)
        assertFalse(actions.saveToGallery)
    }

    @Test
    fun addressableMessageOffersCopyLink() {
        val actions = MessageActions.availability(
            message = message(text = "hello"),
            link = "https://t.me/c/42/10",
            mediaCached = false,
        )

        assertTrue(actions.copyLink)
    }

    @Test
    fun nonPositiveIdNeverOffersCopyLink() {
        val actions = MessageActions.availability(
            message = message(id = 0, text = "hello"),
            link = "https://t.me/c/42/0",
            mediaCached = false,
        )

        assertFalse(actions.copyLink)
    }

    @Test
    fun photoWithoutCaptionHidesTextActions() {
        val actions = MessageActions.availability(
            message = message(media = media(MediaKind.PHOTO)),
            link = "https://t.me/c/42/10",
            mediaCached = false,
        )

        assertFalse(actions.copyText)
        assertFalse(actions.selectText)
        assertTrue(actions.copyLink)
    }

    @Test
    fun mediaCaptionEnablesTextActions() {
        val actions = MessageActions.availability(
            message = message(text = "caption", media = media(MediaKind.PHOTO)),
            link = "https://t.me/c/42/10",
            mediaCached = false,
        )

        assertTrue(actions.copyText)
        assertTrue(actions.selectText)
    }

    @Test
    fun saveIsDisabledUntilTheFileIsCached() {
        val photo = message(media = media(MediaKind.PHOTO))

        assertFalse(MessageActions.availability(photo, null, mediaCached = false).saveToGallery)
        assertTrue(MessageActions.availability(photo, null, mediaCached = true).saveToGallery)
    }

    @Test
    fun saveIsOfferedForCachedVideoAndDocument() {
        for (kind in listOf(MediaKind.VIDEO, MediaKind.VIDEO_NOTE, MediaKind.DOCUMENT)) {
            assertTrue(
                "$kind should be saveable",
                MessageActions.availability(
                    message = message(media = media(kind)),
                    link = null,
                    mediaCached = true,
                ).saveToGallery,
            )
        }
    }

    @Test
    fun textOnlyMessageNeverOffersSave() {
        val actions = MessageActions.availability(
            message = message(text = "hello"),
            link = null,
            mediaCached = true,
        )

        assertFalse(actions.saveToGallery)
    }
}
