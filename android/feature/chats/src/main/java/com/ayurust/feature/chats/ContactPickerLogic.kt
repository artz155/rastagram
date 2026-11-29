package com.ayurust.feature.chats

import com.ayurust.data.model.Contact

/**
 * Search and name-splitting rules of the "Share contact" picker.
 *
 * Telegram's `messages.sendMedia` contact card takes separate first/last names,
 * while the local contact list stores one combined display name. The split is
 * intentionally simple: everything before the first space is the first name.
 */
object ContactPickerLogic {

    /** Case-insensitive match on the name, username and phone. */
    fun filter(contacts: List<Contact>, query: String): List<Contact> {
        val needle = query.trim()
        if (needle.isEmpty()) return contacts
        return contacts.filter { contact ->
            contact.name.contains(needle, ignoreCase = true) ||
                contact.username?.contains(needle, ignoreCase = true) == true ||
                contact.phone?.contains(needle, ignoreCase = true) == true
        }
    }

    /** First token and the rest, both trimmed; blank input yields two empty strings. */
    fun splitName(name: String): Pair<String, String> {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return "" to ""
        val index = trimmed.indexOfFirst { it.isWhitespace() }
        if (index < 0) return trimmed to ""
        return trimmed.substring(0, index).trim() to trimmed.substring(index + 1).trim()
    }

    /** True when the contact can be shared as `InputMediaContact`. */
    fun canShare(contact: Contact): Boolean = !contact.phone.isNullOrBlank()
}
