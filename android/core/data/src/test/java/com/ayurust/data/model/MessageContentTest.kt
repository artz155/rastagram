package com.ayurust.data.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** JVM checks for the contact, dice and location cards' formatting. */
class MessageContentTest {

    private fun message(text: String, location: GeoPlace? = null): Message = Message(
        id = 1,
        chatId = 2,
        senderId = 3,
        sentAt = 4,
        text = text,
        outgoing = false,
        status = MessageStatus.SENT,
        replyTo = null,
        media = null,
        location = location,
    )

    @Test
    fun diceLabelIsTheEmoticonAndValue() {
        assertEquals("🎲 4", DiceRoll("🎲", 4).label)
        assertEquals("🎯 6", DiceRoll(" 🎯 ", 6).label)
        assertEquals("4", DiceRoll("", 4).label)
    }

    @Test
    fun contactNameSkipsBlankPartsAndFallsBackToPhone() {
        assertEquals("Alice Smith", ContactCard("+1", " Alice ", " Smith ", 42).displayName)
        assertEquals("Alice", ContactCard("+1", "Alice", "  ", 42).displayName)
        assertEquals("+15551234567", ContactCard(" +15551234567 ", "", "", 0).displayName)
    }

    @Test
    fun venueLineJoinsTitleAddressAndCoordinates() {
        val venue = GeoPlace(55.75, 37.62, "Cafe", "Main street 1")
        assertEquals("Cafe · Main street 1 · 55.75, 37.62", venue.displayLine)
        assertEquals("55.75, 37.62", venue.coordinates)
        assertEquals("55.75, 37.62", GeoPlace(55.75, 37.62).displayLine)
        assertEquals("Cafe · 55.75, 37.62", GeoPlace(55.75, 37.62, "Cafe", null).displayLine)
    }

    @Test
    fun coordinatesTrimZerosAndKeepTheSign() {
        assertEquals("55.75, 37.62", GeoPlace(55.75, 37.62).coordinates)
        assertEquals("-0.5, 12", GeoPlace(-0.5, 12.0).coordinates)
    }

    @Test
    fun synthesizedLocationTextIsNotACaption() {
        val pin = GeoPlace(55.75, 37.62)
        assertNull(message("📍 55.75000, 37.62000", pin).locationCaption())
        assertNull(message("Cafe", GeoPlace(55.75, 37.62, "Cafe", null)).locationCaption())
        assertNull(message("Main street 1", GeoPlace(55.75, 37.62, null, "Main street 1")).locationCaption())
        assertEquals("See you at 7", message("See you at 7", pin).locationCaption())
        assertNull(message("no place").locationCaption())
    }
}
