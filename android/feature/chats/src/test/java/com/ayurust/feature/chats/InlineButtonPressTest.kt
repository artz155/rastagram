package com.ayurust.feature.chats

import com.ayurust.data.model.CallbackAnswer
import com.ayurust.data.model.InlineButton
import com.ayurust.data.model.InlineButtonKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Pure mapping of inline presses: stable keys, deduplication and answer effects. */
class InlineButtonPressTest {

    private val first = InlineButton("First", InlineButtonKind.Callback(byteArrayOf(1)))
    private val second = InlineButton("Second", InlineButtonKind.Callback(byteArrayOf(2)))
    private val third = InlineButton("Third", InlineButtonKind.Url("https://example.com"))
    private val rows = listOf(listOf(first), listOf(second, third))

    @Test
    fun `key uses the flattened row position`() {
        assertEquals("7:0", inlineButtonKey(7L, rows, first))
        assertEquals("7:1", inlineButtonKey(7L, rows, second))
        assertEquals("7:2", inlineButtonKey(7L, rows, third))
    }

    @Test
    fun `key matches a reloaded copy of the same callback`() {
        val copy = InlineButton("Second", InlineButtonKind.Callback(byteArrayOf(2)))

        assertEquals("7:1", inlineButtonKey(7L, rows, copy))
    }

    @Test
    fun `key is null for a button outside the markup`() {
        val ghost = InlineButton("Ghost", InlineButtonKind.Callback(byteArrayOf(9)))

        assertNull(inlineButtonKey(7L, rows, ghost))
    }

    @Test
    fun `a pending key drops the second press`() {
        val pending = requireNotNull(beginInlinePress(emptySet(), "7:1"))

        assertEquals(setOf("7:1"), pending)
        assertNull(beginInlinePress(pending, "7:1"))
        assertEquals(setOf("7:1", "7:2"), beginInlinePress(pending, "7:2"))
    }

    @Test
    fun `an unkeyed press is never blocked`() {
        assertEquals(setOf("7:1"), beginInlinePress(setOf("7:1"), null))
    }

    @Test
    fun `alert answers map to a modal and never to a toast`() {
        val effects = callbackEffects(CallbackAnswer(message = " Are you sure? ", alert = true))

        assertEquals("Are you sure?", effects.alert)
        assertNull(effects.toast)
        assertNull(effects.url)
    }

    @Test
    fun `plain answers map to a toast`() {
        val effects = callbackEffects(CallbackAnswer(message = "Done"))

        assertNull(effects.alert)
        assertEquals("Done", effects.toast)
    }

    @Test
    fun `url answers pass only allowed schemes`() {
        assertEquals(
            "https://example.com",
            callbackEffects(CallbackAnswer(url = "https://example.com")).url,
        )
        assertNull(callbackEffects(CallbackAnswer(url = "ftp://example.com")).url)
        assertNull(callbackEffects(CallbackAnswer(url = "file:///data/local/tmp/x")).url)
    }

    @Test
    fun `empty answers produce no effects`() {
        val effects = callbackEffects(CallbackAnswer(message = "   ", url = ""))

        assertNull(effects.alert)
        assertNull(effects.toast)
        assertNull(effects.url)
    }
}
