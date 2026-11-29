package com.ayurust.feature.chats

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Keyboard dismissal only happens on an explicit scroll towards older history. */
class KeyboardScrollPolicyTest {

    @Test
    fun `scrolling to older messages hides the keyboard`() {
        assertTrue(
            shouldHideKeyboardOnScroll(
                enabled = true,
                imeVisible = true,
                scrolling = true,
                previousFirstVisibleIndex = 2,
                currentFirstVisibleIndex = 5,
            ),
        )
    }

    @Test
    fun `scrolling back to newer messages keeps the keyboard`() {
        assertFalse(
            shouldHideKeyboardOnScroll(
                enabled = true,
                imeVisible = true,
                scrolling = true,
                previousFirstVisibleIndex = 5,
                currentFirstVisibleIndex = 2,
            ),
        )
    }

    @Test
    fun `an index shift without scrolling does nothing`() {
        assertFalse(
            shouldHideKeyboardOnScroll(
                enabled = true,
                imeVisible = true,
                scrolling = false,
                previousFirstVisibleIndex = 3,
                currentFirstVisibleIndex = 4,
            ),
        )
    }

    @Test
    fun `an unchanged index does nothing`() {
        assertFalse(
            shouldHideKeyboardOnScroll(
                enabled = true,
                imeVisible = true,
                scrolling = true,
                previousFirstVisibleIndex = 3,
                currentFirstVisibleIndex = 3,
            ),
        )
    }

    @Test
    fun `a closed keyboard or a disabled setting does nothing`() {
        assertFalse(
            shouldHideKeyboardOnScroll(
                enabled = true,
                imeVisible = false,
                scrolling = true,
                previousFirstVisibleIndex = 1,
                currentFirstVisibleIndex = 4,
            ),
        )
        assertFalse(
            shouldHideKeyboardOnScroll(
                enabled = false,
                imeVisible = true,
                scrolling = true,
                previousFirstVisibleIndex = 1,
                currentFirstVisibleIndex = 4,
            ),
        )
    }
}
