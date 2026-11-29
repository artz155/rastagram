package com.ayurust.app.ui

import com.ayurust.data.model.ChatKind
import com.ayurust.data.model.UserProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Visibility and share rules of the peer profile; no Compose, no native core. */
class UserProfileActionsTest {

    private fun profile(
        name: String = "Alice",
        username: String? = "alice",
        phone: String? = "+15551234567",
        isContact: Boolean = false,
    ) = UserProfile(
        userId = 42L,
        name = name,
        username = username,
        phone = phone,
        bio = "hi",
        isContact = isContact,
    )

    @Test
    fun usernameHandleIsTrimmedWithOneLeadingAt() {
        assertEquals("@alice", profileUsernameHandle("  alice "))
        assertEquals("@alice", profileUsernameHandle("@alice"))
        assertEquals("@alice", profileUsernameHandle("  @@alice "))
        assertNull(profileUsernameHandle(null))
        assertNull(profileUsernameHandle("   "))
        assertNull(profileUsernameHandle("@"))
        assertEquals("alice", profileUsernameSlug(" @alice "))
    }

    @Test
    fun phoneAndUsernameHideWhenTheModelHasNothing() {
        val actions = profileActions(profile(username = " ", phone = ""), 42L, ChatKind.PRIVATE)
        assertNull(actions.username)
        assertNull(actions.phone)
        assertNull(actions.share)
    }

    @Test
    fun phoneIsTrimmedButOtherwiseKeptAsTheServerSentIt() {
        val actions = profileActions(
            profile(phone = "  +1 (555) 123-45-67 "),
            42L,
            ChatKind.PRIVATE,
        )
        assertEquals("+1 (555) 123-45-67", actions.phone)
    }

    @Test
    fun botStatusComesFromTheReservedUsernameSuffix() {
        assertTrue(isBotUsername("helper_bot"))
        assertTrue(isBotUsername("@HelperBot"))
        assertTrue(isBotUsername("bot"))
        assertFalse(isBotUsername("alice"))
        assertFalse(isBotUsername("botanist"))
        assertFalse(isBotUsername(null))
    }

    @Test
    fun privateChatOffersEveryAction() {
        val actions = profileActions(profile(), 42L, ChatKind.PRIVATE)

        assertEquals("@alice", actions.username)
        assertEquals("+15551234567", actions.phone)
        assertFalse(actions.isBot)
        assertFalse(actions.isChannel)
        assertTrue(actions.canMessage)
        assertTrue(actions.canBlock)
        assertTrue(actions.showSharedMedia)
        assertTrue(actions.showContactAction)
        assertEquals("Alice\nhttps://t.me/alice", actions.share?.text)
        assertEquals("Alice", actions.share?.subject)
    }

    @Test
    fun unknownChatKindStillBehavesLikeAPrivateChat() {
        // A deep link to an @username can reach the profile before the chat
        // list has paged that row in.
        val actions = profileActions(profile(), 42L, null)
        assertTrue(actions.canMessage)
        assertTrue(actions.canBlock)
        assertTrue(actions.showSharedMedia)
    }

    @Test
    fun channelHidesMessageBlockAndSharedMedia() {
        val actions = profileActions(profile(), 42L, ChatKind.CHANNEL)
        assertTrue(actions.isChannel)
        assertFalse(actions.canMessage)
        assertFalse(actions.canBlock)
        assertFalse(actions.showSharedMedia)
        // A public channel link is still worth sharing.
        assertEquals("https://t.me/alice", actions.share?.text?.substringAfter('\n'))
    }

    @Test
    fun missingChatIdHidesChatBoundActions() {
        val actions = profileActions(profile(), 0L, ChatKind.PRIVATE)
        assertFalse(actions.canMessage)
        assertFalse(actions.canBlock)
        assertFalse(actions.showSharedMedia)
        assertFalse(actions.showContactAction)
    }

    @Test
    fun botsAreNotAddedToContactsUnlessTheyAlreadyAre() {
        assertFalse(
            profileActions(profile(username = "helper_bot"), 42L, ChatKind.PRIVATE)
                .showContactAction,
        )
        assertTrue(
            profileActions(
                profile(username = "helper_bot", isContact = true),
                42L,
                ChatKind.PRIVATE,
            ).showContactAction,
        )
    }

    @Test
    fun shareFallsBackToThePhoneWithoutAPublicUsername() {
        val share = profileShare(profile(username = null, phone = "+15551234567"))
        assertEquals("Alice\n+15551234567", share?.text)
        assertNull(profileShare(profile(username = null, phone = null)))
    }

    @Test
    fun shareKeepsTheLinkWhenTheNameIsEmpty() {
        val share = profileShare(profile(name = "   ", username = "@alice", phone = null))
        assertEquals("https://t.me/alice", share?.text)
        assertEquals("https://t.me/alice", share?.subject)
    }

    @Test
    fun sharePrefersTheUsernameOverThePhone() {
        val share = profileShare(profile(username = "alice", phone = "+15551234567"))
        assertEquals("Alice\nhttps://t.me/alice", share?.text)
    }
}
