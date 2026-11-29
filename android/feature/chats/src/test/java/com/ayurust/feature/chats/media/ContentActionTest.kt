package com.ayurust.feature.chats.media

import com.ayurust.data.model.ContactCard
import com.ayurust.data.model.GeoPlace
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** JVM checks for the deep links behind the contact and location cards. */
class ContentActionTest {

    @Test
    fun phoneDeepLinkKeepsOnlyDigits() {
        val contact = ContactCard("+1 (555) 123-45-67", "Alice", "", 42)
        assertEquals("tg://resolve?phone=15551234567", contactActionUri(contact))
    }

    @Test
    fun phoneTakesPrecedenceOverTheAccountId() {
        val contact = ContactCard("+15551234567", "Alice", "", 42)
        assertEquals("tg://resolve?phone=15551234567", contactActionUri(contact))
    }

    @Test
    fun accountIdIsTheFallbackWithoutAPhone() {
        assertEquals("tg://user?id=42", contactActionUri(ContactCard("", "Alice", "", 42)))
    }

    @Test
    fun noActionWithoutAPhoneOrAccountId() {
        assertNull(contactActionUri(ContactCard("", "", "", 0)))
        assertNull(contactActionUri(ContactCard("12", "", "", 0)))
        assertNull(contactActionUri(ContactCard("+1 (2)", "Alice", "", 0)))
    }

    @Test
    fun geoUriCarriesThePinAndTheQuery() {
        assertEquals(
            "geo:55.75,37.62?q=55.75,37.62",
            geoUri(GeoPlace(55.75, 37.62)),
        )
        assertEquals(
            "geo:-0.5,12.25?q=-0.5,12.25",
            geoUri(GeoPlace(-0.5, 12.25, "Cafe", "Main street 1")),
        )
    }
}
