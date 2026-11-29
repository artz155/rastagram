package com.ayurust.feature.chats

/**
 * Decides whether a scroll of the reversed message list should dismiss the
 * keyboard.
 *
 * The list is drawn newest-first at index 0, so moving to older messages
 * increases the first visible index. Only a real scroll in that direction
 * hides the keyboard; an index shift caused by an inserted message or by
 * scrolling back towards the newest message leaves it as it is.
 */
fun shouldHideKeyboardOnScroll(
    enabled: Boolean,
    imeVisible: Boolean,
    scrolling: Boolean,
    previousFirstVisibleIndex: Int,
    currentFirstVisibleIndex: Int,
): Boolean = enabled && imeVisible && scrolling &&
    currentFirstVisibleIndex > previousFirstVisibleIndex
