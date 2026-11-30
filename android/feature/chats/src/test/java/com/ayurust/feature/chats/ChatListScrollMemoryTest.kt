package com.ayurust.feature.chats

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ChatListScrollMemoryTest {

    @Test
    fun positionsAreScopedByListAndFolder() {
        val memory = ChatListScrollMemory()
        memory.put("main:0", 12, 340)
        memory.put("main:42", 3, 0)
        memory.put("archive:0", 7, 90)

        assertEquals(ChatListScrollPosition(12, 340), memory.get("main:0"))
        assertEquals(ChatListScrollPosition(3, 0), memory.get("main:42"))
        assertEquals(ChatListScrollPosition(7, 90), memory.get("archive:0"))
        assertNull(memory.get("missing"))
    }

    @Test
    fun negativeValuesAreClamped() {
        val memory = ChatListScrollMemory()
        memory.put("main:0", -4, -20)
        assertEquals(ChatListScrollPosition(0, 0), memory.get("main:0"))
    }

    @Test
    fun laterPositionReplacesThePreviousOne() {
        val memory = ChatListScrollMemory()
        memory.put("main:0", 2, 10)
        memory.put("main:0", 5, 50)
        assertEquals(ChatListScrollPosition(5, 50), memory.get("main:0"))
    }
}
