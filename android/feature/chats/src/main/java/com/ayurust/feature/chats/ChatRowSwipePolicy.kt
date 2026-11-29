package com.ayurust.feature.chats

import com.ayurust.data.model.Chat

/**
 * Action a horizontal swipe on a chat-list row runs.
 *
 * [NONE] leaves the slot free. When both directions are [NONE] the row is not
 * wrapped in a swipe container at all, so vertical scrolling and taps behave
 * exactly as they did before swipe actions existed.
 */
enum class ChatSwipeAction { NONE, ARCHIVE, MUTE, PIN, DELETE }

/**
 * Physical edge a row is dragged towards. Compose resolves these against the
 * layout direction: [START_TO_END] is a rightward drag in LTR and a leftward
 * drag in RTL.
 */
enum class ChatSwipeSlot { START_TO_END, END_TO_START }

/**
 * Pure resolution of the configurable chat-row swipes.
 *
 * The setting keys are stored as raw strings and resolved here, so a missing
 * key, a corrupted preference or a backup written by an older build falls back
 * to the behaviour that shipped before this setting: swiping right pinned the
 * chat and swiping left muted it.
 *
 * The settings are named after what the user sees ("right" and "left"), not
 * after layout slots. In an RTL layout the row mirrors, so a rightward drag
 * leaves the end edge instead of the start edge; [slot] and [actionForSlot]
 * perform that mapping in one place.
 */
object ChatRowSwipePolicy {

    /** Startup behaviour: right swipe pinned the chat. */
    val defaultRight: ChatSwipeAction = ChatSwipeAction.PIN

    /** Startup behaviour: left swipe muted the chat. */
    val defaultLeft: ChatSwipeAction = ChatSwipeAction.MUTE

    fun defaultAction(direction: SwipeDirection): ChatSwipeAction = when (direction) {
        SwipeDirection.RIGHT -> defaultRight
        SwipeDirection.LEFT -> defaultLeft
    }

    /** Reads one stored key; unknown values fall back to the shipped default. */
    fun action(direction: SwipeDirection, stored: String?): ChatSwipeAction {
        val parsed = stored?.let { value ->
            ChatSwipeAction.entries.firstOrNull { it.name == value }
        }
        return parsed ?: defaultAction(direction)
    }

    /**
     * Physical slot a logical right/left swipe uses. LTR keeps the intuitive
     * mapping; RTL swaps it because the row is mirrored.
     */
    fun slot(direction: SwipeDirection, rtl: Boolean): ChatSwipeSlot = when (direction) {
        SwipeDirection.RIGHT ->
            if (rtl) ChatSwipeSlot.END_TO_START else ChatSwipeSlot.START_TO_END
        SwipeDirection.LEFT ->
            if (rtl) ChatSwipeSlot.START_TO_END else ChatSwipeSlot.END_TO_START
    }

    /** Action configured for a physical slot, honouring the layout direction. */
    fun actionForSlot(
        slot: ChatSwipeSlot,
        rtl: Boolean,
        right: ChatSwipeAction,
        left: ChatSwipeAction,
    ): ChatSwipeAction = when (slot) {
        ChatSwipeSlot.START_TO_END -> if (rtl) left else right
        ChatSwipeSlot.END_TO_START -> if (rtl) right else left
    }

    /** False means the row needs no swipe container. */
    fun hasAnyAction(start: ChatSwipeAction, end: ChatSwipeAction): Boolean =
        start != ChatSwipeAction.NONE || end != ChatSwipeAction.NONE

    /**
     * Values a settings backup may carry for the swipe keys. Settings backup
     * imports the same set, so a new action cannot be stored by the UI and
     * rejected by a restore.
     */
    val backupNames: Set<String> get() = ChatSwipeAction.entries.map { it.name }.toSet()

    /**
     * "Block swipe unarchive" guard. The bridge has no per-chat archive call
     * yet, so archiving is a local override (see [ArchivePolicy]). The guard
     * only drops the [ChatSwipeAction.ARCHIVE] action on an already archived
     * row, which is the only way a swipe could unarchive it; every other action
     * and every ordinary row keep working.
     */
    fun allowed(
        action: ChatSwipeAction,
        chat: Chat,
        blockArchiveUnarchiveSwipe: Boolean,
    ): ChatSwipeAction =
        if (blockArchiveUnarchiveSwipe && chat.archived && action == ChatSwipeAction.ARCHIVE) {
            ChatSwipeAction.NONE
        } else {
            action
        }
}
