package com.ayurust.feature.chats.media

import androidx.compose.ui.text.LinkAnnotation
import org.junit.Assert.assertEquals
import org.junit.Test

class TelegramTextLinkTest {

    private fun links(text: String) = TelegramText.parse(text)
        .getLinkAnnotations(0, text.length)
        .map { (it.item as LinkAnnotation.Url).url }

    @Test
    fun httpAndHttpsLinksAreParsed() {
        assertEquals(listOf("https://example.com/a"), links("[site](https://example.com/a)"))
        assertEquals(listOf("http://example.com"), links("http://example.com"))
    }

    @Test
    fun unknownSchemeIsNotLinkifiedInText() {
        // The text parser only recognises http(s)/tg/mailto/www; a server
        // entity or inline button can still carry an arbitrary URL, which is a
        // separate click-policy issue.
        assertEquals(emptyList<String>(), links("[file](file:///tmp/a)"))
    }
}
