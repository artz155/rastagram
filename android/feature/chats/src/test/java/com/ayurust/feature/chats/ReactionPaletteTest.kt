package com.ayurust.feature.chats

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Validation and editing rules of the configurable quick-reaction palette. */
class ReactionPaletteTest {

    private val thumbs = "👍"
    private val heart = "❤️"
    private val fire = "🔥"
    private val laugh = "😂"
    private val sad = "😢"
    private val party = "🎉"

    @Test
    fun defaultIsTheOriginalPickerSetInItsOriginalOrder() {
        assertEquals(
            listOf(thumbs, heart, fire, laugh, sad, party),
            ReactionPalette.DEFAULT,
        )
    }

    @Test
    fun missingAndBlankValuesReadAsDefault() {
        assertEquals(ReactionPalette.DEFAULT, ReactionPalette.parse(null))
        assertEquals(ReactionPalette.DEFAULT, ReactionPalette.parse(""))
        assertEquals(ReactionPalette.DEFAULT, ReactionPalette.parse("   "))
    }

    @Test
    fun parseKeepsTheOrderChosenByTheUser() {
        val raw = "$party,$thumbs,$heart"
        assertEquals(listOf(party, thumbs, heart), ReactionPalette.parse(raw))
    }

    @Test
    fun parseTrimsSpacesAroundCommas() {
        assertEquals(listOf(thumbs, heart), ReactionPalette.parse(" $thumbs , $heart "))
    }

    @Test
    fun parseFallsBackToDefaultForOrdinaryText() {
        assertEquals(ReactionPalette.DEFAULT, ReactionPalette.parse("hello"))
        assertEquals(ReactionPalette.DEFAULT, ReactionPalette.parse("$thumbs,hello"))
    }

    @Test
    fun parseFallsBackToDefaultForAnEmptySlot() {
        assertEquals(ReactionPalette.DEFAULT, ReactionPalette.parse("$thumbs,$heart,"))
        assertEquals(ReactionPalette.DEFAULT, ReactionPalette.parse(",$thumbs"))
    }

    @Test
    fun parseFallsBackToDefaultForTwoEmojiInOneSlot() {
        assertEquals(ReactionPalette.DEFAULT, ReactionPalette.parse("$thumbs$fire"))
    }

    @Test
    fun parseFallsBackToDefaultAboveTheLimit() {
        val many = listOf(
            "😀", "😃", "😄", "😁", "😆", "😅", "😂", "🤣", "😊",
        ).joinToString(",")
        assertEquals(ReactionPalette.DEFAULT, ReactionPalette.parse(many))
    }

    @Test
    fun parseRemovesDuplicatesWithoutReordering() {
        assertEquals(listOf(thumbs, fire), ReactionPalette.parse("$thumbs,$thumbs,$fire"))
    }

    @Test
    fun serializeWritesACompactValidValue() {
        assertEquals("$thumbs,$fire", ReactionPalette.serialize(listOf(thumbs, fire)))
        assertEquals("$thumbs,$fire", ReactionPalette.serialize(listOf(thumbs, thumbs, fire)))
        assertEquals(
            "$thumbs,$fire",
            ReactionPalette.serialize(listOf(thumbs, "", "hello", fire)),
        )
    }

    @Test
    fun storedDefaultRoundTrips() {
        assertEquals(
            ReactionPalette.DEFAULT,
            ReactionPalette.parse(ReactionPalette.serialize(ReactionPalette.DEFAULT)),
        )
    }

    @Test
    fun sanitizeCapsTheListAndDropsInvalidEntries() {
        val many = (0 until ReactionPalette.MAX + 4).map { index ->
            listOf("😀", "😃", "😄", "😁", "😆", "😅", "😂", "🤣", "😊", "😇", "🙂", "🙃")[index]
        }
        val cleaned = ReactionPalette.sanitize(listOf("hello") + many + listOf(thumbs))
        assertEquals(ReactionPalette.MAX, cleaned.size)
        assertFalse("hello" in cleaned)
        assertEquals(many.take(ReactionPalette.MAX), cleaned)
    }

    @Test
    fun sanitizeFallsBackToDefaultWhenNothingIsUsable() {
        assertEquals(ReactionPalette.DEFAULT, ReactionPalette.sanitize(emptyList()))
        assertEquals(ReactionPalette.DEFAULT, ReactionPalette.sanitize(listOf("text", "")))
    }

    @Test
    fun addAppendsNewEmojiAtTheEnd() {
        assertEquals(
            listOf(thumbs, fire, party),
            ReactionPalette.add(listOf(thumbs, fire), party),
        )
    }

    @Test
    fun addRejectsDuplicatesInvalidValuesAndOverflow() {
        assertEquals(listOf(thumbs, fire), ReactionPalette.add(listOf(thumbs, fire), thumbs))
        assertEquals(listOf(thumbs, fire), ReactionPalette.add(listOf(thumbs, fire), "hello"))
        val full = listOf("😀", "😃", "😄", "😁", "😆", "😅", "😂", "🤣")
        assertEquals(full, ReactionPalette.add(full, party))
    }

    @Test
    fun removeKeepsTheRemainingOrder() {
        assertEquals(
            listOf(thumbs, party),
            ReactionPalette.remove(listOf(thumbs, fire, party), fire),
        )
    }

    @Test
    fun removingTheOnlyEmojiFallsBackToDefault() {
        assertEquals(ReactionPalette.DEFAULT, ReactionPalette.remove(listOf(thumbs), thumbs))
        assertEquals(listOf(thumbs), ReactionPalette.remove(listOf(thumbs), fire))
    }

    @Test
    fun moveReordersInsideTheList() {
        val palette = listOf(thumbs, fire, party)
        assertEquals(listOf(fire, thumbs, party), ReactionPalette.move(palette, 0, 1))
        assertEquals(listOf(party, thumbs, fire), ReactionPalette.move(palette, 2, 0))
    }

    @Test
    fun moveHandlesBothEdges() {
        val palette = listOf(thumbs, fire, party)
        assertEquals(listOf(fire, party, thumbs), ReactionPalette.move(palette, 0, 2))
        assertEquals(listOf(party, thumbs, fire), ReactionPalette.move(palette, 2, 0))
    }

    @Test
    fun moveIgnoresOutOfRangeIndexes() {
        val palette = listOf(thumbs, fire, party)
        assertEquals(palette, ReactionPalette.move(palette, -1, 1))
        assertEquals(palette, ReactionPalette.move(palette, 0, 3))
        assertEquals(palette, ReactionPalette.move(palette, 1, 1))
    }

    @Test
    fun multiScalarEmojiAreAcceptedAsOneSlot() {
        listOf(
            "❤️", // variation selector
            "👍🏽", // skin tone
            "🇷🇺", // regional-indicator flag
            "1️⃣", // keycap
            "👨‍👩‍👧‍👦", // ZWJ family
            "🏳️‍🌈", // ZWJ flag
            "©️",
        ).forEach { value ->
            assertTrue("$value should be accepted", ReactionPalette.isSingleEmoji(value))
        }
    }

    @Test
    fun textDigitsAndEmojiPairsAreRejected() {
        listOf(
            "",
            "hello",
            "1",
            "12",
            "#",
            "$thumbs$fire",
            "$thumbs $fire",
            "$thumbs,$fire",
            "😀abc",
        ).forEach { value ->
            assertFalse("$value should be rejected", ReactionPalette.isSingleEmoji(value))
        }
    }
}
