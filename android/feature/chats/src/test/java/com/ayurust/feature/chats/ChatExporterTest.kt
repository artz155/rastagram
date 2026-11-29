package com.ayurust.feature.chats

import com.ayurust.data.model.MediaKind
import com.ayurust.data.model.MediaRef
import com.ayurust.data.model.Message
import com.ayurust.data.model.MessageStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZoneOffset

/** Rendering rules of the self-contained HTML chat export. */
class ChatExporterTest {

    private val exportedAt = 1_703_000_000_000L
    private val zone = ZoneOffset.UTC

    @Test
    fun textAndTitleAreEscaped() {
        val html = buildChatHtml(
            title = "<b>Чат</b> & друзья",
            messages = listOf(
                message(
                    id = 1,
                    text = "<script>alert(\"x\")</script> & 'quotes'",
                ),
            ),
            exportedAt = exportedAt,
            zone = zone,
        )

        assertFalse(html.contains("<script"))
        assertFalse(html.contains("</script>"))
        assertTrue(html.contains("&lt;script&gt;alert(&quot;x&quot;)&lt;/script&gt;"))
        assertTrue(html.contains("&amp; &#39;quotes&#39;"))
        assertTrue(html.contains("&lt;b&gt;Чат&lt;/b&gt; &amp; друзья"))
    }

    @Test
    fun messagesAreWrittenOldestFirst() {
        val html = buildChatHtml(
            title = "Chat",
            messages = listOf(
                message(id = 3, sentAt = 300, text = "newest"),
                message(id = 1, sentAt = 100, text = "oldest"),
                message(id = 2, sentAt = 200, text = "middle"),
            ),
            exportedAt = exportedAt,
            zone = zone,
        )

        assertTrue(html.indexOf("oldest") < html.indexOf("middle"))
        assertTrue(html.indexOf("middle") < html.indexOf("newest"))
    }

    @Test
    fun mediaIsRenderedAsPlainTextMarkers() {
        val html = buildChatHtml(
            title = "Chat",
            messages = listOf(
                message(id = 1, text = "", media = media(MediaKind.PHOTO)),
                message(id = 2, text = "", media = media(MediaKind.VIDEO)),
                message(id = 3, text = "", media = media(MediaKind.VOICE)),
                message(id = 4, text = "", media = media(MediaKind.STICKER)),
                message(id = 5, text = "", media = media(MediaKind.DOCUMENT, "report.pdf")),
                message(id = 6, text = "", media = media(MediaKind.DOCUMENT)),
            ),
            exportedAt = exportedAt,
            zone = zone,
        )

        assertTrue(html.contains("[фото]"))
        assertTrue(html.contains("[видео]"))
        assertTrue(html.contains("[голосовое]"))
        assertTrue(html.contains("[стикер]"))
        assertTrue(html.contains("[файл: report.pdf]"))
        assertTrue(html.contains("[файл]"))
        // No real attachments: the file must stay self-contained.
        assertFalse(html.contains("<img"))
        assertFalse(html.contains("<script"))
    }

    @Test
    fun editedAndDeletedMessagesAreMarked() {
        val html = buildChatHtml(
            title = "Chat",
            messages = listOf(
                message(id = 1, text = "fixed", edited = true),
                message(id = 2, text = "recalled", deleted = true),
                message(id = 3, text = "both", edited = true, deleted = true),
            ),
            exportedAt = exportedAt,
            zone = zone,
        )

        assertTrue(html.contains("изменено"))
        assertTrue(html.contains("удалено"))
        assertEquals(2, Regex("class=\"msg [^\"]*deleted").findAll(html).count())
        assertTrue(html.contains("article class=\"msg in deleted\""))
    }

    @Test
    fun directionAndAuthorAreShown() {
        val html = buildChatHtml(
            title = "Chat",
            messages = listOf(
                message(id = 1, text = "hi", outgoing = false, senderName = "Соня"),
                message(id = 2, text = "hello", outgoing = true, senderName = "Я"),
                message(id = 3, text = "anon", outgoing = false, senderName = null),
                message(id = 4, text = "blank", outgoing = false, senderName = "   "),
            ),
            exportedAt = exportedAt,
            zone = zone,
        )

        assertTrue(html.contains("входящее"))
        assertTrue(html.contains("исходящее"))
        assertTrue(html.contains(">Соня<"))
        assertEquals(2, Regex(">Неизвестный<").findAll(html).count())
    }

    @Test
    fun atMostFiveThousandMessagesAreExported() {
        val messages = (1..(CHAT_EXPORT_MAX_MESSAGES + 1)).map { id ->
            message(id = id.toLong(), sentAt = id.toLong())
        }

        val html = buildChatHtml("Big chat", messages, exportedAt, zone = zone)

        assertEquals(CHAT_EXPORT_MAX_MESSAGES, Regex("<article ").findAll(html).count())
        assertTrue(html.contains("Экспорт обрезан"))
        assertTrue(html.contains("5000 из 5001"))
        assertTrue(html.contains("</html>"))
    }

    @Test
    fun oversizedExportStopsAtTheByteLimitAndAddsANote() {
        val messages = (1..200).map { id ->
            message(id = id.toLong(), sentAt = id.toLong(), text = "x".repeat(500))
        }

        val html = buildChatHtml(
            title = "Chat",
            messages = messages,
            exportedAt = exportedAt,
            maxBytes = 4_096,
            zone = zone,
        )

        assertTrue(html.toByteArray(Charsets.UTF_8).size <= 4_096)
        val written = Regex("<article ").findAll(html).count()
        assertTrue(written in 1 until 200)
        assertTrue(html.contains("Экспорт обрезан"))
        assertTrue(html.contains("из 200 сообщений"))
        assertTrue(html.contains("</html>"))
    }

    @Test
    fun emptyChatStillProducesAValidDocument() {
        val html = buildChatHtml("Empty", emptyList(), exportedAt, zone = zone)

        assertTrue(html.startsWith("<!DOCTYPE html>"))
        assertTrue(html.contains("<meta charset=\"utf-8\">"))
        assertTrue(html.contains("Нет сообщений."))
        assertFalse(html.contains("<article"))
        assertTrue(html.contains("</html>"))
    }

    @Test
    fun cyrillicIsKeptAsUtf8() {
        val title = "Семья ❤"
        val text = "Привет, мир! Как дела?"

        val html = buildChatHtml(
            title = title,
            messages = listOf(message(id = 1, text = text)),
            exportedAt = exportedAt,
            zone = zone,
        )

        assertTrue(html.contains(title))
        assertTrue(html.contains(text))
        // Round-trips through UTF-8 without losing Cyrillic.
        val decoded = html.toByteArray(Charsets.UTF_8).toString(Charsets.UTF_8)
        assertEquals(html, decoded)
    }

    @Test
    fun timestampsUseTheRequestedZone() {
        val html = buildChatHtml(
            title = "Chat",
            messages = listOf(message(id = 1, sentAt = 0)),
            exportedAt = exportedAt,
            zone = ZoneId.of("Europe/Moscow"),
        )

        assertTrue(html.contains("Экспорт от 19.12.2023, 18:33"))
    }

    private fun message(
        id: Long,
        sentAt: Long = 1_700_000_000L + id,
        text: String = "message $id",
        outgoing: Boolean = false,
        senderName: String? = "Соня",
        media: MediaRef? = null,
        edited: Boolean = false,
        deleted: Boolean = false,
    ): Message = Message(
        id = id,
        chatId = 42,
        senderId = 7,
        sentAt = sentAt,
        text = text,
        outgoing = outgoing,
        status = MessageStatus.SENT,
        replyTo = null,
        media = media,
        deleted = deleted,
        edited = edited,
        senderName = senderName,
    )

    private fun media(kind: MediaKind, fileName: String? = null): MediaRef = MediaRef(
        id = "media-${kind.name}",
        kind = kind,
        sizeBytes = 1_024,
        mimeType = "application/octet-stream",
        fileName = fileName,
    )
}
