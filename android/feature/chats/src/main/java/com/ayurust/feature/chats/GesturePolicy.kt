package com.ayurust.feature.chats

/** Action a message gesture can run. Not every action is valid for every gesture. */
enum class GestureAction { NONE, REPLY, REACTION, PIN }

/** Horizontal direction of a message swipe. */
enum class SwipeDirection { LEFT, RIGHT }

/**
 * Raw gesture preferences exactly as they are stored, plus the legacy switches
 * they were introduced with. Keeping this Android-free lets the policy run as a
 * plain JVM test.
 */
data class GestureSettings(
    val doubleTapAction: String? = null,
    val swipeRightAction: String? = null,
    val swipeLeftAction: String? = null,
    val legacyDoubleTapToReply: Boolean = false,
    val legacySwipeToReply: Boolean = true,
)

/**
 * Resolves the effective gesture actions.
 *
 * The new keys always win over the legacy switches. A missing or unknown value
 * falls back to the behaviour that existed before configurable gestures, so an
 * upgrade, a corrupted preference or a partially restored backup never turns on
 * a gesture the user did not ask for. Left swipe has no legacy equivalent and
 * therefore defaults to [GestureAction.NONE], keeping vertical scrolling intact.
 */
object GesturePolicy {

    private val DoubleTapActions = setOf(
        GestureAction.NONE,
        GestureAction.REPLY,
        GestureAction.REACTION,
    )

    private val SwipeActions = setOf(
        GestureAction.NONE,
        GestureAction.REPLY,
        GestureAction.PIN,
    )

    fun doubleTapAction(settings: GestureSettings): GestureAction {
        val legacy = if (settings.legacyDoubleTapToReply) {
            GestureAction.REPLY
        } else {
            GestureAction.NONE
        }
        return storedGesture(settings.doubleTapAction)
            ?.takeIf { it in DoubleTapActions }
            ?: legacy
    }

    fun swipeAction(direction: SwipeDirection, settings: GestureSettings): GestureAction {
        val raw = when (direction) {
            SwipeDirection.RIGHT -> settings.swipeRightAction
            SwipeDirection.LEFT -> settings.swipeLeftAction
        }
        return storedGesture(raw)
            ?.takeIf { it in SwipeActions }
            ?: defaultSwipe(direction, settings)
    }

    /** Current behaviour used when the new key is absent or invalid. */
    private fun defaultSwipe(direction: SwipeDirection, settings: GestureSettings): GestureAction =
        when (direction) {
            SwipeDirection.RIGHT -> if (settings.legacySwipeToReply) {
                GestureAction.REPLY
            } else {
                GestureAction.NONE
            }
            SwipeDirection.LEFT -> GestureAction.NONE
        }

    private fun storedGesture(raw: String?): GestureAction? =
        raw?.let { value -> GestureAction.entries.firstOrNull { it.name == value } }
}
