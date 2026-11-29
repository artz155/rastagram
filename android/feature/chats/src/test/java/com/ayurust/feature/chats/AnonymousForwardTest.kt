package com.ayurust.feature.chats

import com.ayurust.data.model.MediaKind
import com.ayurust.data.model.MediaRef
import com.ayurust.data.model.Message
import com.ayurust.data.model.MessageStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Eligibility rules for AyuGram-style forwarding without the original author. */
class AnonymousForwardTest {

    private fun message(
        id: Long = 1,
        text: String = "hello",
        media: MediaRef? = null,
        deleted: Boolean = false,
        groupedId: Long? = null,
    ) = Message(
        id = id,
        chatId = 10,
        senderId = 2,
        sentAt = 100,
        text = text,
        outgoing = false,
        status = MessageStatus.SENT,
        replyTo = null,
        media = media,
        deleted = deleted,
        groupedId = groupedId,
    )

    private fun media(
        kind: MediaKind,
        id: String = "55",
        sizeBytes: Long = 1024,
    ) = MediaRef(
        id = id,
        kind = kind,
        sizeBytes = sizeBytes,
        mimeType = "application/octet-stream",
    )

    @Test
    fun plainTextIsCopied() {
        assertEquals(AnonymousForwardPlan.TEXT, anonymousForwardPlan(message()))
        assertEquals(
            AnonymousForwardPlan.TEXT,
            anonymousForwardPlan(message(text = "  caption  ")),
        )
        assertTrue(canForwardAnonymously(message()))
    }

    @Test
    fun photoAndVideoKindsMapToTheirOwnRoutes() {
        assertEquals(
            AnonymousForwardPlan.PHOTO,
            anonymousForwardPlan(message(media = media(MediaKind.PHOTO))),
        )
        assertEquals(
            AnonymousForwardPlan.VIDEO,
            anonymousForwardPlan(message(media = media(MediaKind.VIDEO))),
        )
        // Animations are uploaded through the streaming video path.
        assertEquals(
            AnonymousForwardPlan.VIDEO,
            anonymousForwardPlan(message(media = media(MediaKind.ANIMATION))),
        )
        assertEquals(
            AnonymousForwardPlan.VIDEO_NOTE,
            anonymousForwardPlan(message(media = media(MediaKind.VIDEO_NOTE))),
        )
    }

    @Test
    fun audioAndDocumentKindsUseTheFileRoute() {
        assertEquals(
            AnonymousForwardPlan.DOCUMENT,
            anonymousForwardPlan(message(media = media(MediaKind.DOCUMENT))),
        )
        assertEquals(
            AnonymousForwardPlan.AUDIO,
            anonymousForwardPlan(message(media = media(MediaKind.AUDIO))),
        )
        assertEquals(
            AnonymousForwardPlan.VOICE,
            anonymousForwardPlan(message(media = media(MediaKind.VOICE))),
        )
    }

    @Test
    fun mediaMessagesAreForwardable() {
        val photo = media(MediaKind.PHOTO)
        assertTrue(canForwardAnonymously(message(media = photo)))
        assertTrue(canForwardAnonymously(message(text = "", media = photo)))
    }

    @Test
    fun textIsKeptAsCaptionForMedia() {
        assertEquals(
            AnonymousForwardPlan.PHOTO,
            anonymousForwardPlan(message(text = "annotation", media = media(MediaKind.PHOTO))),
        )
    }

    @Test
    fun albumsAreRefused() {
        val albumItem = message(media = media(MediaKind.PHOTO), groupedId = 77L)
        assertEquals(
            AnonymousForwardPlan.UNSUPPORTED_ALBUM,
            anonymousForwardPlan(albumItem),
        )
        assertFalse(canForwardAnonymously(albumItem))
    }

    @Test
    fun deletedMessagesAreRefusedEvenWhenThereIsContent() {
        assertEquals(
            AnonymousForwardPlan.UNSUPPORTED_DELETED,
            anonymousForwardPlan(message(deleted = true)),
        )
        assertEquals(
            AnonymousForwardPlan.UNSUPPORTED_DELETED,
            anonymousForwardPlan(
                message(media = media(MediaKind.PHOTO), deleted = true, groupedId = 9L),
            ),
        )
        assertFalse(canForwardAnonymously(message(deleted = true)))
    }

    @Test
    fun emptyMessagesAreRefused() {
        assertEquals(
            AnonymousForwardPlan.UNSUPPORTED_EMPTY,
            anonymousForwardPlan(message(text = "")),
        )
        assertEquals(
            AnonymousForwardPlan.UNSUPPORTED_EMPTY,
            anonymousForwardPlan(message(text = "   ")),
        )
        assertFalse(canForwardAnonymously(message(text = "   ")))
    }

    @Test
    fun mediaWithoutServerIdOrSizeIsRefused() {
        assertEquals(
            AnonymousForwardPlan.UNSUPPORTED_MEDIA,
            anonymousForwardPlan(message(media = media(MediaKind.PHOTO, id = ""))),
        )
        assertEquals(
            AnonymousForwardPlan.UNSUPPORTED_MEDIA,
            anonymousForwardPlan(message(media = media(MediaKind.PHOTO, sizeBytes = 0L))),
        )
        // A message that was never sent has no id to download from.
        assertEquals(
            AnonymousForwardPlan.UNSUPPORTED_MEDIA,
            anonymousForwardPlan(message(id = 0L, media = media(MediaKind.PHOTO))),
        )
    }

    @Test
    fun stickersAreRefusedBecauseTheyHaveNoReuploadApi() {
        val sticker = message(media = media(MediaKind.STICKER))
        assertEquals(
            AnonymousForwardPlan.UNSUPPORTED_KIND,
            anonymousForwardPlan(sticker),
        )
        assertFalse(canForwardAnonymously(sticker))
    }

    @Test
    fun everyUnsupportedRouteHasAUserFacingReason() {
        for (plan in AnonymousForwardPlan.entries) {
            if (plan.supported) {
                assertNull("$plan should not have a refusal", plan.refusal)
            } else {
                assertFalse(
                    "$plan should have a refusal",
                    plan.refusal.isNullOrBlank(),
                )
            }
        }
    }

    @Test
    fun captionsAreOnlyUsedWhereTheApiAcceptsThem() {
        assertTrue(AnonymousForwardPlan.PHOTO.captionEligible)
        assertTrue(AnonymousForwardPlan.VIDEO.captionEligible)
        assertTrue(AnonymousForwardPlan.DOCUMENT.captionEligible)
        assertTrue(AnonymousForwardPlan.AUDIO.captionEligible)
        assertFalse(AnonymousForwardPlan.VOICE.captionEligible)
        assertFalse(AnonymousForwardPlan.VIDEO_NOTE.captionEligible)
        assertFalse(AnonymousForwardPlan.TEXT.captionEligible)
    }
}
