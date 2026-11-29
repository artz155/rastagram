package com.ayurust.feature.chats

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Regression coverage for the message-filter rules.
 *
 * The upstream client compiles patterns with `MULTILINE` and optional
 * `CASE_INSENSITIVE` and matches with `Matcher.find()`. AyuRust has no
 * per-filter case toggle (case-insensitive is the historical behaviour), so the
 * rules keep `IGNORE_CASE` and must add `MULTILINE` without breaking inline
 * `(?-i)` overrides.
 */
class FilterRulesTest {

    @Test
    fun `an anchor matches a line further down the message`() {
        val rules = compileFilterRules("^spoiler")

        assertTrue(matchesFilterRules(rules, "intro\nSPOILER content"))
        assertFalse(matchesFilterRules(rules, "intro\nno mark here"))
        assertFalse(matchesFilterRules(rules, "prefix spoiler"))
    }

    @Test
    fun `rules stay case-insensitive by default`() {
        val rules = compileFilterRules("spoiler")

        assertTrue(matchesFilterRules(rules, "SPOILER content"))
        assertTrue(matchesFilterRules(rules, "Spoiler content"))
    }

    @Test
    fun `an inline override can disable case-insensitive matching`() {
        val rules = compileFilterRules("(?-i)spoiler")

        assertTrue(matchesFilterRules(rules, "spoiler content"))
        assertFalse(matchesFilterRules(rules, "SPOILER content"))
    }

    @Test
    fun `an invalid rule is skipped without disabling the others`() {
        val rules = compileFilterRules("([\nvalid")

        assertEquals(1, rules.size)
        assertTrue(matchesFilterRules(rules, "this is valid"))
        assertFalse(matchesFilterRules(rules, "nothing to see"))
    }

    @Test
    fun `an empty setting disables filtering`() {
        assertTrue(compileFilterRules(null).isEmpty())
        assertTrue(compileFilterRules("").isEmpty())
        assertTrue(compileFilterRules("  \n\t\n").isEmpty())
        assertTrue(compileFilterRules("# only a comment").isEmpty())
        assertFalse(matchesFilterRules(emptyList(), "anything at all"))
    }

    @Test
    fun `matching is stateless so a fresh text is evaluated every time`() {
        val rules = compileFilterRules("spoiler")

        assertTrue(matchesFilterRules(rules, "SPOILER one"))
        assertFalse(matchesFilterRules(rules, "harmless two"))
        // The same rules applied to the original text again still match: no
        // per-message cache can leak a result from another dialog.
        assertTrue(matchesFilterRules(rules, "SPOILER one"))
    }

    // --- chat allowlist parsing -------------------------------------------------

    @Test
    fun `a missing or blank allowlist means every chat`() {
        assertTrue(parseChatIds(null).isEmpty())
        assertTrue(parseChatIds("").isEmpty())
        assertTrue(parseChatIds("  \n\t ").isEmpty())
        assertTrue(parseChatIds(" , ,, ").isEmpty())
    }

    @Test
    fun `allowlist entries tolerate spaces and negative group ids`() {
        assertEquals(setOf(123L, -100_123_456_789L), parseChatIds(" 123 , -100123456789 "))
    }

    @Test
    fun `garbage allowlist entries are ignored`() {
        assertEquals(
            setOf(-100_123L, 42L),
            parseChatIds("abc, -100123, 4x2, 42, , , 1.5, 0x10"),
        )
    }

    @Test
    fun `duplicate allowlist entries collapse`() {
        assertEquals(setOf(7L, -7L), parseChatIds("7,-7, 7, -7, 7"))
    }

    @Test
    fun `zero is not a chat id and is dropped`() {
        assertTrue(parseChatIds("0, 0, +0").isEmpty())
    }

    @Test
    fun `the allowlist is capped at 200 ids`() {
        val ids = parseChatIds((1..250).joinToString(","))

        assertEquals(MAX_FILTER_CHAT_IDS, ids.size)
        assertEquals(200, ids.size)
        assertTrue(1L in ids)
        assertTrue(200L in ids)
        assertFalse(201L in ids)
    }

    @Test
    fun `duplicates do not consume allowlist slots`() {
        val raw = buildString {
            repeat(250) { append("5,") }
            append("6")
        }

        assertEquals(setOf(5L, 6L), parseChatIds(raw))
    }

    // --- filter scope -----------------------------------------------------------

    @Test
    fun `filters apply to every chat by default`() {
        val config = FilterConfig()

        assertTrue(config.inChats)
        assertTrue(config.chatIds.isEmpty())
        assertTrue(shouldFilterChat(config, 1L))
        assertTrue(shouldFilterChat(config, -100_123_456_789L))
    }

    @Test
    fun `an allowlist restricts filtering to the listed chats`() {
        val config = FilterConfig(chatIds = parseChatIds("42, -100123"))

        assertTrue(shouldFilterChat(config, 42L))
        assertTrue(shouldFilterChat(config, -100123L))
        assertFalse(shouldFilterChat(config, 43L))
        assertFalse(shouldFilterChat(config, -100124L))
    }

    @Test
    fun `turning in-chat filtering off disables it everywhere`() {
        assertFalse(shouldFilterChat(FilterConfig(inChats = false), 42L))
        assertFalse(
            shouldFilterChat(FilterConfig(inChats = false, chatIds = setOf(42L)), 42L),
        )
    }

    @Test
    fun `the in-chats setting defaults to true and only an explicit false disables it`() {
        assertTrue(parseFilterInChats(null))
        assertTrue(parseFilterInChats(""))
        assertTrue(parseFilterInChats("true"))
        assertTrue(parseFilterInChats("TRUE"))
        assertTrue(parseFilterInChats("garbage"))
        assertFalse(parseFilterInChats("false"))
        assertFalse(parseFilterInChats("  FALSE  "))
    }

    @Test
    fun `the config is assembled from both settings`() {
        val config = parseFilterConfig(inChatsRaw = "false", chatIdsRaw = " 1, 2, junk ")

        assertFalse(config.inChats)
        assertEquals(setOf(1L, 2L), config.chatIds)
    }

    @Test
    fun `setting keys stay stable`() {
        assertEquals("filters.in_chats", FILTER_IN_CHATS_KEY)
        assertEquals("filters.chats", FILTER_CHATS_KEY)
    }

    // --- effective rules for a chat ---------------------------------------------

    @Test
    fun `a chat outside the allowlist gets no rules and shows everything`() {
        val config = FilterConfig(chatIds = parseChatIds("42"))

        assertTrue(filterRulesForChat("spoiler", config, 7L).isEmpty())
        assertEquals(1, filterRulesForChat("spoiler", config, 42L).size)
    }

    @Test
    fun `in-chats off yields no rules even for an allowed chat`() {
        val config = FilterConfig(inChats = false, chatIds = setOf(42L))

        assertTrue(filterRulesForChat("spoiler", config, 42L).isEmpty())
    }

    @Test
    fun `an empty regex setting yields no rules and never filters`() {
        val inScope = filterRulesForChat("", FilterConfig(), 42L)

        assertTrue(inScope.isEmpty())
        assertFalse(matchesFilterRules(inScope, "spoiler content"))
        assertFalse(matchesFilterRules(emptyList(), "spoiler content"))
    }
}
