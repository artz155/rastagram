package com.ayurust.app.ui

import com.ayurust.data.model.MediaKind
import com.ayurust.data.model.MessageSearchHit
import com.ayurust.ui.strings.EnglishStrings
import com.ayurust.ui.strings.RussianStrings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneOffset

/** Pure rules behind the message-search filter panel. */
class SearchFilterTest {

    private val zone = ZoneOffset.UTC

    /** 2023-11-14T22:13:20Z. */
    private val now = 1_700_000_000L

    /** 2023-11-14T00:00:00Z, the first second of the day [now] falls into. */
    private val todayStart = 1_699_920_000L

    private val weekStart = todayStart - 6 * 86_400L
    private val monthStart = todayStart - 29 * 86_400L
    private val yearStart = todayStart - 364 * 86_400L

    private fun hit(
        id: Long,
        chatId: Long = 1L,
        sentAt: Long = now,
        outgoing: Boolean = false,
        preview: String = "preview",
    ) = MessageSearchHit(
        chatId = chatId,
        chatTitle = "chat",
        messageId = id,
        sentAt = sentAt,
        outgoing = outgoing,
        preview = preview,
    )

    private fun item(
        id: Long,
        text: String = "hello",
        media: MediaKind? = null,
        sender: Long? = null,
        senderName: String? = null,
        sentAt: Long = now,
        outgoing: Boolean = false,
        chatId: Long = 1L,
    ) = SearchResultItem(
        hit = hit(
            id = id,
            chatId = chatId,
            sentAt = sentAt,
            outgoing = outgoing,
            preview = text.ifBlank { "Media message" },
        ),
        mediaKind = media,
        senderId = sender,
        senderName = senderName,
        text = text,
    )

    private fun applyFilter(items: List<SearchResultItem>, filter: SearchFilter) =
        apply(items, filter, now, zone)

    private fun ids(items: List<SearchResultItem>) = items.map { it.hit.messageId }

    @Test
    fun defaultFilterKeepsEveryRowInOriginalOrder() {
        val items = listOf(item(3), item(1), item(2))
        assertEquals(ids(items), ids(applyFilter(items, SearchFilter())))
    }

    @Test
    fun textTypeDropsMediaLinksAndBlankPreviews() {
        val items = listOf(
            item(1, text = "just words"),
            item(2, text = "caption", media = MediaKind.PHOTO),
            item(3, text = "look at https://example.com"),
            item(4, text = ""),
        )
        assertEquals(listOf(1L), ids(applyFilter(items, SearchFilter(media = SearchMediaFilter.TEXT))))
    }

    @Test
    fun linksAreDetectedRegardlessOfSchemeCase() {
        val items = listOf(
            item(1, text = "see HTTPS://EXAMPLE.COM/page"),
            item(2, text = "see www.example.org"),
            item(3, text = "see t.me/durov"),
            item(4, text = "see Telegram.ME/channel"),
            item(5, text = "see tg://resolve?domain=durov"),
            item(6, text = "example.com without a scheme"),
            item(7, text = "plain text"),
        )
        assertEquals(
            listOf(1L, 2L, 3L, 4L, 5L),
            ids(applyFilter(items, SearchFilter(media = SearchMediaFilter.LINKS))),
        )
    }

    @Test
    fun linksMatchACaptionOfAMediaMessage() {
        val items = listOf(item(1, text = "https://example.com", media = MediaKind.PHOTO))
        assertEquals(
            listOf(1L),
            ids(applyFilter(items, SearchFilter(media = SearchMediaFilter.LINKS))),
        )
    }

    @Test
    fun photoTypeKeepsOnlyPhotos() {
        val items = listOf(
            item(1, media = MediaKind.PHOTO),
            item(2, media = MediaKind.VIDEO),
            item(3, media = MediaKind.DOCUMENT),
            item(4),
        )
        assertEquals(listOf(1L), ids(applyFilter(items, SearchFilter(media = SearchMediaFilter.PHOTO))))
    }

    @Test
    fun videoTypeCoversVideosNotesAndAnimations() {
        val items = listOf(
            item(1, media = MediaKind.VIDEO),
            item(2, media = MediaKind.VIDEO_NOTE),
            item(3, media = MediaKind.ANIMATION),
            item(4, media = MediaKind.PHOTO),
            item(5),
        )
        assertEquals(
            listOf(1L, 2L, 3L),
            ids(applyFilter(items, SearchFilter(media = SearchMediaFilter.VIDEO))),
        )
    }

    @Test
    fun filesTypeCoversDocumentsVoiceMusicAndStickers() {
        val items = listOf(
            item(1, media = MediaKind.DOCUMENT),
            item(2, media = MediaKind.VOICE),
            item(3, media = MediaKind.AUDIO),
            item(4, media = MediaKind.STICKER),
            item(5, media = MediaKind.PHOTO),
            item(6),
        )
        assertEquals(
            listOf(1L, 2L, 3L, 4L),
            ids(applyFilter(items, SearchFilter(media = SearchMediaFilter.FILES))),
        )
    }

    @Test
    fun senderFilterKeepsTheChosenSenderAndRowsWithUnknownSender() {
        val items = listOf(
            item(1, sender = 10L),
            item(2, sender = 20L),
            item(3, sender = null),
        )
        assertEquals(listOf(1L, 3L), ids(applyFilter(items, SearchFilter(senderId = 10L))))
    }

    @Test
    fun directionFilterSplitsIncomingAndOutgoing() {
        val items = listOf(item(1, outgoing = false), item(2, outgoing = true))
        assertEquals(
            listOf(1L),
            ids(applyFilter(items, SearchFilter(direction = SearchDirection.INCOMING))),
        )
        assertEquals(
            listOf(2L),
            ids(applyFilter(items, SearchFilter(direction = SearchDirection.OUTGOING))),
        )
        assertEquals(
            listOf(1L, 2L),
            ids(applyFilter(items, SearchFilter(direction = SearchDirection.ALL))),
        )
    }

    @Test
    fun dayPeriodStartsAtTodayMidnight() {
        val items = listOf(
            item(1, sentAt = todayStart - 1),
            item(2, sentAt = todayStart),
            item(3, sentAt = now),
        )
        assertEquals(listOf(2L, 3L), ids(applyFilter(items, SearchFilter(period = SearchPeriod.DAY))))
    }

    @Test
    fun weekPeriodCoversTodayAndSixDaysBefore() {
        val items = listOf(
            item(1, sentAt = weekStart - 1),
            item(2, sentAt = weekStart),
            item(3, sentAt = todayStart),
            item(4, sentAt = now),
        )
        assertEquals(listOf(2L, 3L, 4L), ids(applyFilter(items, SearchFilter(period = SearchPeriod.WEEK))))
    }

    @Test
    fun monthPeriodCoversThirtyCalendarDays() {
        val items = listOf(
            item(1, sentAt = monthStart - 1),
            item(2, sentAt = monthStart),
            item(3, sentAt = now),
        )
        assertEquals(listOf(2L, 3L), ids(applyFilter(items, SearchFilter(period = SearchPeriod.MONTH))))
    }

    @Test
    fun yearPeriodCoversThreeHundredSixtyFiveDays() {
        val items = listOf(
            item(1, sentAt = yearStart - 1),
            item(2, sentAt = yearStart),
            item(3, sentAt = now),
        )
        assertEquals(listOf(2L, 3L), ids(applyFilter(items, SearchFilter(period = SearchPeriod.YEAR))))
    }

    @Test
    fun periodKeepsRowsWithUnknownTimestamp() {
        val items = listOf(item(1, sentAt = 0L), item(2, sentAt = -5L), item(3, sentAt = now))
        assertEquals(listOf(1L, 2L, 3L), ids(applyFilter(items, SearchFilter(period = SearchPeriod.DAY))))
    }

    @Test
    fun anyTimeNeverLooksAtTheTimestamp() {
        val items = listOf(item(1, sentAt = 1L), item(2, sentAt = 0L))
        assertEquals(ids(items), ids(applyFilter(items, SearchFilter(period = SearchPeriod.ANY))))
    }

    @Test
    fun periodStartMatchesTheCalendarBoundaries() {
        assertEquals(todayStart, periodStart(SearchPeriod.DAY, now, zone))
        assertEquals(weekStart, periodStart(SearchPeriod.WEEK, now, zone))
        assertEquals(monthStart, periodStart(SearchPeriod.MONTH, now, zone))
        assertEquals(yearStart, periodStart(SearchPeriod.YEAR, now, zone))
        assertNull(periodStart(SearchPeriod.ANY, now, zone))
        assertNull(periodStart(SearchPeriod.DAY, 0L, zone))
    }

    @Test
    fun filtersCombineAsAnd() {
        val items = listOf(
            item(1, media = MediaKind.PHOTO, sender = 10L, outgoing = false, sentAt = now),
            item(2, media = MediaKind.PHOTO, sender = 20L, outgoing = false, sentAt = now),
            item(3, media = MediaKind.PHOTO, sender = 10L, outgoing = true, sentAt = now),
            item(4, media = MediaKind.PHOTO, sender = 10L, outgoing = false, sentAt = yearStart - 1),
            item(5, media = MediaKind.DOCUMENT, sender = 10L, outgoing = false, sentAt = now),
        )
        val filter = SearchFilter(
            media = SearchMediaFilter.PHOTO,
            senderId = 10L,
            period = SearchPeriod.DAY,
            direction = SearchDirection.INCOMING,
        )
        assertEquals(listOf(1L), ids(applyFilter(items, filter)))
    }

    @Test
    fun textQueryIsCaseInsensitive() {
        val items = listOf(item(1, text = "Hello World"), item(2, text = "goodbye"))
        assertEquals(
            listOf(1L),
            ids(applyFilter(items, SearchFilter(query = "HELLO"))),
        )
        assertEquals(
            listOf(1L),
            ids(applyFilter(items, SearchFilter(query = "world"))),
        )
    }

    @Test
    fun blankQueryIsNotAConstraint() {
        val items = listOf(item(1, text = "hello"))
        assertEquals(ids(items), ids(applyFilter(items, SearchFilter(query = "   "))))
        assertEquals(ids(items), ids(applyFilter(items, SearchFilter(query = ""))))
    }

    @Test
    fun filterIsActiveOnlyWhenSomethingIsSelected() {
        assertFalse(SearchFilter().isActive)
        assertFalse(SearchFilter(query = "hello").isActive)
        assertTrue(SearchFilter(media = SearchMediaFilter.TEXT).isActive)
        assertTrue(SearchFilter(senderId = 5L).isActive)
        assertTrue(SearchFilter(period = SearchPeriod.WEEK).isActive)
        assertTrue(SearchFilter(direction = SearchDirection.OUTGOING).isActive)
    }

    @Test
    fun clearedDropsEverySelection() {
        val filter = SearchFilter(
            media = SearchMediaFilter.PHOTO,
            senderId = 7L,
            period = SearchPeriod.MONTH,
            direction = SearchDirection.OUTGOING,
            query = "photo",
        )
        assertEquals(SearchFilter(), filter.cleared())
    }

    @Test
    fun sendersAreDeduplicatedNamedAndSorted() {
        val items = listOf(
            item(1, sender = 3L, senderName = "Zoe"),
            item(2, sender = 1L, senderName = "Ann"),
            item(3, sender = 1L, senderName = "Ann"),
            item(4, sender = 2L, senderName = null),
            item(5, sender = null, senderName = "ignored"),
        )
        val senders = searchSenders(items)
        assertEquals(listOf(1L, 3L, 2L), senders.map { it.id })
        assertEquals(listOf("Ann", "Zoe", null), senders.map { it.name })
    }

    @Test
    fun senderFilterIsOfferedOnlyForGroupsWithKnownSenders() {
        val items = listOf(item(1, sender = 10L, chatId = 100L))
        assertTrue(shouldOfferSenderFilter(items) { it == 100L })
        assertFalse(shouldOfferSenderFilter(items) { it == 999L })
        assertFalse(shouldOfferSenderFilter(listOf(item(2, chatId = 100L))) { it == 100L })
    }

    @Test
    fun senderLabelFallsBackToTheNumericId() {
        assertEquals("Ann", searchSenderLabel(SearchSender(1L, "Ann"), EnglishStrings))
        assertTrue(searchSenderLabel(SearchSender(7L, null), EnglishStrings).contains("7"))
    }

    @Test
    fun everyChipLabelIsLocalizedInBothLanguages() {
        listOf(EnglishStrings, RussianStrings).forEach { strings ->
            SearchMediaFilter.entries.forEach {
                assertTrue(searchMediaLabel(it, strings).isNotBlank())
            }
            SearchPeriod.entries.forEach {
                assertTrue(searchPeriodLabel(it, strings).isNotBlank())
            }
            SearchDirection.entries.forEach {
                assertTrue(searchDirectionLabel(it, strings).isNotBlank())
            }
            listOf(
                strings.searchAnySender,
                strings.clearFilters,
                strings.searchNoFilteredResults,
            ).forEach { value ->
                assertTrue("Missing localized search-filter string", value.isNotBlank())
            }
        }
        assertEquals("Текст", searchMediaLabel(SearchMediaFilter.TEXT, RussianStrings))
        assertEquals("Text", searchMediaLabel(SearchMediaFilter.TEXT, EnglishStrings))
        assertEquals("Сегодня", searchPeriodLabel(SearchPeriod.DAY, RussianStrings))
    }
}
