package com.ayurust.feature.chats

import com.ayurust.data.model.Contact
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ContactPickerLogicTest {

    private fun contact(
        name: String = "Anna Petrova",
        username: String? = "anna",
        phone: String? = "+79991234567",
    ) = Contact(userId = 1L, name = name, username = username, phone = phone)

    @Test
    fun emptyQueryReturnsEveryContact() {
        val contacts = listOf(contact(), contact(name = "Bob"))
        assertEquals(contacts, ContactPickerLogic.filter(contacts, ""))
        assertEquals(contacts, ContactPickerLogic.filter(contacts, "   "))
    }

    @Test
    fun matchesNameCaseInsensitively() {
        val anna = contact()
        val bob = contact(name = "Bob Marley", username = null)
        assertEquals(listOf(anna), ContactPickerLogic.filter(listOf(anna, bob), "ANNA"))
    }

    @Test
    fun matchesUsernameWithoutAt() {
        val anna = contact(username = "anna_p")
        val bob = contact(name = "Bob", username = "bobby")
        assertEquals(listOf(bob), ContactPickerLogic.filter(listOf(anna, bob), "bobby"))
    }

    @Test
    fun matchesPhoneDigits() {
        val anna = contact(phone = "+79991234567")
        val bob = contact(name = "Bob", phone = "+15550001111")
        assertEquals(listOf(bob), ContactPickerLogic.filter(listOf(anna, bob), "555"))
    }

    @Test
    fun handlesNullUsernameAndPhone() {
        val anna = contact(username = null, phone = null)
        assertTrue(ContactPickerLogic.filter(listOf(anna), "anna").contains(anna))
        assertTrue(ContactPickerLogic.filter(listOf(anna), "555").isEmpty())
    }

    @Test
    fun splitsFirstAndLastName() {
        assertEquals("Anna" to "Petrova", ContactPickerLogic.splitName("  Anna   Petrova "))
    }

    @Test
    fun splitHandlesSingleName() {
        assertEquals("Anna" to "", ContactPickerLogic.splitName("Anna"))
    }

    @Test
    fun splitHandlesEmptyName() {
        assertEquals("" to "", ContactPickerLogic.splitName("   "))
    }

    @Test
    fun splitKeepsMiddleNamesInLastName() {
        assertEquals("Anna" to "Maria Petrova", ContactPickerLogic.splitName("Anna Maria Petrova"))
    }

    @Test
    fun blankPhoneCannotBeShared() {
        assertFalse(ContactPickerLogic.canShare(contact(phone = null)))
        assertFalse(ContactPickerLogic.canShare(contact(phone = "  ")))
        assertTrue(ContactPickerLogic.canShare(contact(phone = "+1")))
    }
}
