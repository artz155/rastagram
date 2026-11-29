package com.ayurust.data.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class WebPagePreviewTest {

    private fun message(
        media: MediaRef? = null,
        poll: Poll? = null,
        webPage: WebPagePreview? = null,
    ): Message = Message(
        id = 1,
        chatId = 2,
        senderId = null,
        sentAt = 0,
        text = "https://example.com/story",
        outgoing = false,
        status = MessageStatus.SENT,
        replyTo = null,
        media = media,
        poll = poll,
        webPage = webPage,
    )

    private fun preview(
        title: String? = "Preview title",
        description: String? = "Short description",
        url: String? = "https://example.com/story",
        siteName: String? = "Example",
    ) = WebPagePreview(title, description, url, siteName)

    @Test
    fun fromTrimsFieldsAndDropsBlankValues() {
        val trimmed = WebPagePreview.from(
            title = "  Title  ",
            description = "   ",
            url = " https://example.com/story ",
            siteName = " Example ",
        )
        assertEquals("Title", trimmed?.title)
        assertNull(trimmed?.description)
        assertEquals("https://example.com/story", trimmed?.url)
        assertEquals("Example", trimmed?.siteName)

        assertNull(WebPagePreview.from(" ", "\n", "  ", null))
    }

    @Test
    fun plainMessageHasNoCard() {
        assertNull(message().displayableWebPage())
    }

    @Test
    fun mediaAndPollsOwnTheBubble() {
        val photo = MediaRef(
            id = "1",
            kind = MediaKind.PHOTO,
            sizeBytes = 10,
            mimeType = "image/jpeg",
        )
        assertNull(message(media = photo, webPage = preview()).displayableWebPage())

        val poll = Poll(
            id = 3,
            question = "Pick one",
            options = listOf(PollOption("a", 1)),
            totalVoters = 1,
        )
        assertNull(message(poll = poll, webPage = preview()).displayableWebPage())
    }

    @Test
    fun cardNeedsATitleOrAnOpenableLink() {
        // Only a site name or description is not enough to draw a card.
        assertNull(
            message(webPage = WebPagePreview(siteName = "Example"))
                .displayableWebPage(),
        )
        assertNull(
            message(webPage = WebPagePreview(description = "text"))
                .displayableWebPage(),
        )
        // An unopenable scheme without a title is dropped entirely.
        assertNull(
            message(webPage = WebPagePreview(url = "javascript:alert(1)"))
                .displayableWebPage(),
        )
    }

    @Test
    fun httpAndHttpsLinksStayClickable() {
        val http = message(webPage = preview(url = "http://example.com/a"))
        assertEquals("http://example.com/a", http.displayableWebPage()?.url)

        val https = message(webPage = preview(url = "HTTPS://EXAMPLE.COM/a"))
        assertEquals("HTTPS://EXAMPLE.COM/a", https.displayableWebPage()?.url)
    }

    @Test
    fun nonHttpLinkIsDroppedButTheTitleStillShows() {
        val unsafe = preview(url = "tg://resolve?domain=durov")
        val shown = message(webPage = unsafe).displayableWebPage()
        assertEquals("Preview title", shown?.title)
        assertNull(shown?.url)
        assertEquals("Example", shown?.siteName)
    }

    @Test
    fun selectedFieldsArePassedThroughUnchanged() {
        val webPage = preview()
        val shown = message(webPage = webPage).displayableWebPage()
        assertSame(webPage, shown)
        assertEquals("Preview title", shown?.title)
        assertEquals("Short description", shown?.description)
        assertEquals("https://example.com/story", shown?.url)
        assertEquals("Example", shown?.siteName)
    }
}
