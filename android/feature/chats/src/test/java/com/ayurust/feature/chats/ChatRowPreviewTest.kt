package com.ayurust.feature.chats

import com.ayurust.data.model.MediaKind
import org.junit.Assert.assertEquals
import org.junit.Test

class ChatRowPreviewTest {

    private val labels = mapOf(
        MediaKind.PHOTO to "Фото",
        MediaKind.VIDEO to "Видео",
        MediaKind.VOICE to "Голосовое сообщение",
        MediaKind.STICKER to "Стикер",
    )

    private fun preview(text: String, kind: MediaKind?) = chatRowPreview(
        preview = text,
        mediaKind = kind,
        mediaLabel = { labels.getValue(it) },
        emptyLabel = "Нет сообщений",
    )

    @Test
    fun textPreviewWinsOverMediaKind() {
        assertEquals("привет", preview("привет", MediaKind.PHOTO))
    }

    @Test
    fun mediaWithoutCaptionShowsItsLocalisedKind() {
        // Regression: a photo-only last message produced "Нет сообщений" under
        // an unread badge because the dialog preview is copied from message text.
        assertEquals("Фото", preview("", MediaKind.PHOTO))
        assertEquals("Видео", preview("", MediaKind.VIDEO))
        assertEquals("Голосовое сообщение", preview("", MediaKind.VOICE))
        assertEquals("Стикер", preview("", MediaKind.STICKER))
    }

    @Test
    fun trulyEmptyChatStillSaysNoMessages() {
        assertEquals("Нет сообщений", preview("", null))
    }
}
