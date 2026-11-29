package com.ayurust.feature.chats

import org.junit.Assert.assertEquals
import org.junit.Test

class MarkdownWrapTest {

    private fun apply(
        text: String,
        start: Int,
        end: Int,
        style: MarkdownStyle,
    ): MarkdownEdit = MarkdownWrap.apply(text, MarkdownSelection(start, end), style)

    @Test
    fun emptySelectionInsertsBoldPairAndPlacesCursorInside() {
        val result = apply("hi", 1, 1, MarkdownStyle.BOLD)
        assertEquals("h****i", result.text)
        assertEquals(MarkdownSelection(3, 3), result.selection)
    }

    @Test
    fun wrapsTheSelectionWithoutSelectingTheMarkers() {
        val result = apply("hello", 0, 5, MarkdownStyle.BOLD)
        assertEquals("**hello**", result.text)
        assertEquals(MarkdownSelection(2, 7), result.selection)
    }

    @Test
    fun wrapsWithEachToolbarStyle() {
        assertEquals("__x__", apply("x", 0, 1, MarkdownStyle.ITALIC).text)
        assertEquals("~~x~~", apply("x", 0, 1, MarkdownStyle.STRIKE).text)
        assertEquals("`x`", apply("x", 0, 1, MarkdownStyle.MONO).text)
        assertEquals("```x```", apply("x", 0, 1, MarkdownStyle.CODE_BLOCK).text)
    }

    @Test
    fun secondPressRemovesMarkersAroundTheSelection() {
        val result = apply("**hi**", 2, 4, MarkdownStyle.BOLD)
        assertEquals("hi", result.text)
        assertEquals(MarkdownSelection(0, 2), result.selection)
    }

    @Test
    fun secondPressRemovesMarkersSelectedWithTheText() {
        val result = apply("a **hi** b", 2, 8, MarkdownStyle.BOLD)
        assertEquals("a hi b", result.text)
        assertEquals(MarkdownSelection(2, 4), result.selection)
    }

    @Test
    fun repeatedPressOnEmptySelectionRemovesThePair() {
        val inserted = apply("hi", 1, 1, MarkdownStyle.BOLD)
        val removed = MarkdownWrap.apply(inserted.text, inserted.selection, MarkdownStyle.BOLD)
        assertEquals("hi", removed.text)
        assertEquals(MarkdownSelection(1, 1), removed.selection)
    }

    @Test
    fun nestingAnotherStyleKeepsBothPairs() {
        val bold = apply("hello", 0, 5, MarkdownStyle.BOLD)
        val italic = MarkdownWrap.apply(bold.text, bold.selection, MarkdownStyle.ITALIC)
        assertEquals("**__hello__**", italic.text)
        assertEquals(MarkdownSelection(4, 9), italic.selection)
    }

    @Test
    fun selectionAtTheStartOfALineWrapsOnlyTheWord() {
        val result = apply("hello world", 0, 5, MarkdownStyle.BOLD)
        assertEquals("**hello** world", result.text)
        assertEquals(MarkdownSelection(2, 7), result.selection)
    }

    @Test
    fun selectionAtTheEndOfALineWrapsOnlyTheWord() {
        val result = apply("hello world", 6, 11, MarkdownStyle.BOLD)
        assertEquals("hello **world**", result.text)
        assertEquals(MarkdownSelection(8, 13), result.selection)
    }

    @Test
    fun multiLineSelectionKeepsItsLineBreak() {
        val result = apply("a\nb", 0, 3, MarkdownStyle.BOLD)
        assertEquals("**a\nb**", result.text)
        assertEquals(MarkdownSelection(2, 5), result.selection)
    }

    @Test
    fun cursorInsideSurrogatePairMovesBeforeThePair() {
        val result = apply("a😀b", 2, 2, MarkdownStyle.BOLD)
        assertEquals("a****😀b", result.text)
        assertEquals(MarkdownSelection(3, 3), result.selection)
    }

    @Test
    fun selectionEndingInsideSurrogatePairIncludesIt() {
        val result = apply("a😀b", 0, 2, MarkdownStyle.BOLD)
        assertEquals("**a😀**b", result.text)
        assertEquals(MarkdownSelection(2, 5), result.selection)
    }

    @Test
    fun selectionIsClampedToTheTextBounds() {
        val result = apply("hi", 99, -5, MarkdownStyle.BOLD)
        assertEquals("**hi**", result.text)
        assertEquals(MarkdownSelection(2, 4), result.selection)
    }

    @Test
    fun emptyTextGetsAnEmptyPair() {
        val result = apply("", 0, 0, MarkdownStyle.MONO)
        assertEquals("``", result.text)
        assertEquals(MarkdownSelection(1, 1), result.selection)
    }

    @Test
    fun clearRemovesEveryMarkerFromTheWholeText() {
        val result = MarkdownWrap.clear(
            "**bold** and __it__",
            MarkdownSelection(3, 3),
        )
        assertEquals("bold and it", result.text)
        assertEquals(1, result.selection.start)
        assertEquals(1, result.selection.end)
    }

    @Test
    fun clearOnlyTouchesTheSelection() {
        val result = MarkdownWrap.clear(
            "**a** **b**",
            MarkdownSelection(6, 11),
        )
        assertEquals("**a** b", result.text)
        assertEquals(MarkdownSelection(6, 7), result.selection)
    }

    @Test
    fun clearIgnoresMarkersThatCrossTheSelectionBoundary() {
        val result = MarkdownWrap.clear(
            "**a**",
            MarkdownSelection(2, 3),
        )
        assertEquals("**a**", result.text)
        assertEquals(MarkdownSelection(2, 3), result.selection)
    }

    @Test
    fun clearHandlesMixedNestedMarkers() {
        val result = MarkdownWrap.clear(
            "~~**a**~~",
            MarkdownSelection(0, 0),
        )
        assertEquals("a", result.text)
        assertEquals(0, result.selection.start)
    }
}
