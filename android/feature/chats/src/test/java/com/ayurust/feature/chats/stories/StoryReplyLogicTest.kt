package com.ayurust.feature.chats.stories

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StoryReplyLogicTest {

    @Test
    fun `payload trims the draft and rejects a blank one`() {
        assertEquals("hello", storyReplyPayload("  hello \n"))
        assertNull(storyReplyPayload(""))
        assertNull(storyReplyPayload(" \t\n "))
    }

    @Test
    fun `payload is capped at the Telegram message limit`() {
        val long = "a".repeat(STORY_REPLY_MAX_CHARS + 10)
        assertEquals(STORY_REPLY_MAX_CHARS, storyReplyPayload(long)!!.length)
    }

    @Test
    fun `clamping counts code points and never splits an emoji`() {
        val emoji = "😀"
        val draft = emoji.repeat(STORY_REPLY_MAX_CHARS + 1)
        val capped = clampStoryReply(draft)
        assertEquals(STORY_REPLY_MAX_CHARS, capped.codePointCount(0, capped.length))
        assertEquals(emoji.repeat(STORY_REPLY_MAX_CHARS), capped)
    }

    @Test
    fun `clamping a shorter text keeps it untouched and a zero limit is empty`() {
        assertEquals("short", clampStoryReply("short", limit = 10))
        assertEquals("", clampStoryReply("short", limit = 0))
    }

    @Test
    fun `send is enabled only with text and while idle`() {
        assertTrue(canSendStoryReply("hi", sending = false))
        assertFalse(canSendStoryReply("   ", sending = false))
        assertFalse(canSendStoryReply("", sending = false))
        assertFalse(canSendStoryReply("hi", sending = true))
    }
}
