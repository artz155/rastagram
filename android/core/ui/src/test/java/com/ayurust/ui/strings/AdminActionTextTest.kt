package com.ayurust.ui.strings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AdminActionTextTest {

    /**
     * Every event type `admin_log_action_type` in `rust/ayu-mtproto` can emit.
     * A missing translation here means a user sees the prettified fallback.
     */
    private val rustActionTypes = listOf(
        "change_title",
        "change_about",
        "change_username",
        "change_photo",
        "toggle_invites",
        "toggle_signatures",
        "update_pinned",
        "edit_message",
        "delete_message",
        "participant_join",
        "participant_leave",
        "participant_invite",
        "participant_toggle_ban",
        "participant_toggle_admin",
        "change_sticker_set",
        "toggle_pre_history_hidden",
        "default_banned_rights",
        "stop_poll",
        "change_linked_chat",
        "change_location",
        "toggle_slow_mode",
        "start_group_call",
        "discard_group_call",
        "participant_mute",
        "participant_unmute",
        "toggle_group_call_setting",
        "participant_join_by_invite",
        "exported_invite_delete",
        "exported_invite_revoke",
        "exported_invite_edit",
        "participant_volume",
        "change_history_ttl",
        "participant_join_by_request",
        "toggle_no_forwards",
        "send_message",
        "change_available_reactions",
        "change_usernames",
        "toggle_forum",
        "create_topic",
        "edit_topic",
        "delete_topic",
        "pin_topic",
        "toggle_anti_spam",
        "change_peer_color",
        "change_profile_peer_color",
        "change_wallpaper",
        "change_emoji_status",
        "change_emoji_sticker_set",
        "toggle_signature_profiles",
        "participant_sub_extend",
        "toggle_autotranslation",
        "participant_edit_rank",
    )

    @Test
    fun everyRustActionTypeIsTranslatedInBothLanguages() {
        for (type in rustActionTypes) {
            val english = humanizeAdminAction(type)
            val russian = humanizeAdminAction(type, RussianStrings)
            val fallback = prettifyAdminActionType(type)
            assertNotEquals("empty label for $type", "", english)
            assertTrue(
                "missing English label for $type (fell back to '$fallback')",
                english != fallback,
            )
            assertTrue(
                "missing Russian label for $type (fell back to '$fallback')",
                russian != fallback,
            )
        }
    }

    @Test
    fun commonEventsReadAsSentences() {
        assertEquals("Joined the chat", humanizeAdminAction("participant_join"))
        assertEquals("Approved a join request", humanizeAdminAction("participant_join_by_request"))
        assertEquals("Вступил(а) в чат", humanizeAdminAction("participant_join", RussianStrings))
        assertEquals("Журнал администратора", RussianStrings.adminLogHeader)
    }

    @Test
    fun lookupIgnoresCaseAndSurroundingSpaces() {
        assertEquals("Joined the chat", humanizeAdminAction("  Participant_Join  "))
    }

    @Test
    fun unknownTypeIsPrettifiedInsteadOfBlank() {
        assertEquals("Change Wallpaper V2", humanizeAdminAction("change_wallpaper_v2"))
        assertEquals("Fancy New Event", prettifyAdminActionType("fancy-new_event"))
    }

    @Test
    fun blankTypeNeverRendersAnEmptyRow() {
        assertEquals("Unknown action", humanizeAdminAction(""))
        assertEquals("Unknown action", humanizeAdminAction("   "))
        assertEquals("Unknown action", prettifyAdminActionType(""))
    }
}
