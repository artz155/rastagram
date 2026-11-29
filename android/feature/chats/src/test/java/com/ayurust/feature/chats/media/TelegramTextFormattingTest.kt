package com.ayurust.feature.chats.media

import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import com.ayurust.data.model.EntityKind
import com.ayurust.data.model.TextEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TelegramTextFormattingTest {

    @Test
    fun markdownStylesAreRendered() {
        val formatted = TelegramText.parse("**bold** __italic__ ~~strike~~ `code`")

        assertTrue(
            formatted.spanStyles.any {
                it.item.fontWeight == FontWeight.Bold && formatted.text.substring(it.start, it.end) == "bold"
            },
        )
        assertTrue(
            formatted.spanStyles.any {
                it.item.fontStyle != null && formatted.text.substring(it.start, it.end) == "italic"
            },
        )
        assertTrue(
            formatted.spanStyles.any {
                it.item.textDecoration == TextDecoration.LineThrough &&
                    formatted.text.substring(it.start, it.end) == "strike"
            },
        )
        assertTrue(
            formatted.spanStyles.any {
                it.item.fontFamily == FontFamily.Monospace &&
                    formatted.text.substring(it.start, it.end) == "code"
            },
        )
    }

    @Test
    fun entitiesRenderUnderlineAndEmailAsMailto() {
        val text = "under mail@example.com"
        val formatted = TelegramText.parseEntities(
            text,
            listOf(
                TextEntity(EntityKind.UNDERLINE, offset = 0, length = 5),
                TextEntity(EntityKind.EMAIL, offset = 6, length = 16),
            ),
        )

        assertTrue(
            formatted.spanStyles.any {
                it.item.textDecoration == TextDecoration.Underline &&
                    formatted.text.substring(it.start, it.end) == "under"
            },
        )
        val email = formatted.getLinkAnnotations(0, formatted.length).single()
        assertEquals("mailto:mail@example.com", (email.item as LinkAnnotation.Url).url)
    }

    @Test
    fun mentionAndMailtoMarkdownLinksAreRendered() {
        val mention = TelegramText.parse("@name")
        assertEquals(
            listOf("https://t.me/name"),
            mention.getLinkAnnotations(0, mention.length).map {
                (it.item as LinkAnnotation.Url).url
            },
        )
        val mail = TelegramText.parse("[mail](mailto:mail@example.com)")
        assertEquals(
            listOf("mailto:mail@example.com"),
            mail.getLinkAnnotations(0, mail.length).map {
                (it.item as LinkAnnotation.Url).url
            },
        )
    }

    @Test
    fun spoilerEntityHasNoRendererYet() {
        val text = "secret"
        val formatted = TelegramText.parseEntities(
            text,
            listOf(TextEntity(EntityKind.SPOILER, offset = 0, length = text.length)),
        )

        // Documents the current gap: spoiler text is shown as a plain span.
        assertTrue(formatted.spanStyles.isEmpty())
        assertTrue(formatted.getLinkAnnotations(0, text.length).isEmpty())
    }
}
