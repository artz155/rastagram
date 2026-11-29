package com.ayurust.feature.chats

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExternalLinksTest {

    @Test
    fun allowedSchemesAreCaseInsensitiveAndTrimmed() {
        assertTrue(ExternalLinks.isAllowedExternalScheme("https://example.com/a"))
        assertTrue(ExternalLinks.isAllowedExternalScheme("HTTPS://EXAMPLE.COM"))
        assertTrue(ExternalLinks.isAllowedExternalScheme("  http://example.com  "))
        assertTrue(ExternalLinks.isAllowedExternalScheme("tg://resolve?domain=durov"))
        assertTrue(ExternalLinks.isAllowedExternalScheme("mailto:mail@example.com"))
        assertTrue(ExternalLinks.isAllowedExternalScheme("tel:+15551234567"))
        assertTrue(ExternalLinks.isAllowedExternalScheme("geo:55.75,37.62?q=55.75,37.62"))
    }

    @Test
    fun dangerousAndUnknownSchemesAreRejected() {
        assertFalse(ExternalLinks.isAllowedExternalScheme("javascript:alert(1)"))
        assertFalse(ExternalLinks.isAllowedExternalScheme("file:///etc/passwd"))
        assertFalse(ExternalLinks.isAllowedExternalScheme("content://media/1"))
        assertFalse(ExternalLinks.isAllowedExternalScheme("intent://scan/#Intent;end"))
        assertFalse(ExternalLinks.isAllowedExternalScheme("data:text/html,<h1>x</h1>"))
        assertFalse(ExternalLinks.isAllowedExternalScheme("ftp://example.com"))
    }

    @Test
    fun emptyRelativeAndMalformedValuesAreRejected() {
        assertFalse(ExternalLinks.isAllowedExternalScheme(""))
        assertFalse(ExternalLinks.isAllowedExternalScheme("   "))
        assertFalse(ExternalLinks.isAllowedExternalScheme("/relative/path"))
        assertFalse(ExternalLinks.isAllowedExternalScheme("example.com/no-scheme"))
        assertFalse(ExternalLinks.isAllowedExternalScheme("http://exa mple.com"))
        assertFalse(ExternalLinks.isAllowedExternalScheme("not a uri"))
    }
}
