package com.ayurust.feature.chats

import org.junit.Assert.assertEquals
import org.junit.Test

class GesturePolicyTest {

    @Test
    fun defaultsKeepThePreviousBehaviour() {
        val migrated = GestureSettings(
            legacyDoubleTapToReply = false,
            legacySwipeToReply = true,
        )

        assertEquals(GestureAction.NONE, GesturePolicy.doubleTapAction(migrated))
        assertEquals(
            GestureAction.REPLY,
            GesturePolicy.swipeAction(SwipeDirection.RIGHT, migrated),
        )
        assertEquals(
            GestureAction.NONE,
            GesturePolicy.swipeAction(SwipeDirection.LEFT, migrated),
        )
    }

    @Test
    fun legacyDoubleTapFlagBecomesReply() {
        val settings = GestureSettings(legacyDoubleTapToReply = true)

        assertEquals(GestureAction.REPLY, GesturePolicy.doubleTapAction(settings))
    }

    @Test
    fun legacySwipeFlagOffDisablesRightSwipe() {
        val settings = GestureSettings(legacySwipeToReply = false)

        assertEquals(
            GestureAction.NONE,
            GesturePolicy.swipeAction(SwipeDirection.RIGHT, settings),
        )
    }

    @Test
    fun explicitChoiceOverridesLegacySwitch() {
        assertEquals(
            GestureAction.REACTION,
            GesturePolicy.doubleTapAction(
                GestureSettings(doubleTapAction = "REACTION", legacyDoubleTapToReply = false),
            ),
        )
        assertEquals(
            GestureAction.NONE,
            GesturePolicy.doubleTapAction(
                GestureSettings(doubleTapAction = "NONE", legacyDoubleTapToReply = true),
            ),
        )
        assertEquals(
            GestureAction.REPLY,
            GesturePolicy.swipeAction(
                SwipeDirection.RIGHT,
                GestureSettings(swipeRightAction = "REPLY", legacySwipeToReply = false),
            ),
        )
        assertEquals(
            GestureAction.NONE,
            GesturePolicy.swipeAction(
                SwipeDirection.RIGHT,
                GestureSettings(swipeRightAction = "NONE", legacySwipeToReply = true),
            ),
        )
        assertEquals(
            GestureAction.PIN,
            GesturePolicy.swipeAction(
                SwipeDirection.LEFT,
                GestureSettings(swipeLeftAction = "PIN"),
            ),
        )
    }

    @Test
    fun leftSwipeOnlyWorksWhenExplicitlySelected() {
        assertEquals(
            GestureAction.REPLY,
            GesturePolicy.swipeAction(
                SwipeDirection.LEFT,
                GestureSettings(swipeLeftAction = "REPLY"),
            ),
        )
        assertEquals(
            GestureAction.NONE,
            GesturePolicy.swipeAction(
                SwipeDirection.LEFT,
                GestureSettings(legacySwipeToReply = true),
            ),
        )
    }

    @Test
    fun unknownValuesFallBackToTheSafeDefault() {
        assertEquals(
            GestureAction.NONE,
            GesturePolicy.doubleTapAction(GestureSettings(doubleTapAction = "DELETE_LOCAL")),
        )
        assertEquals(
            GestureAction.REPLY,
            GesturePolicy.doubleTapAction(
                GestureSettings(doubleTapAction = "delete_local", legacyDoubleTapToReply = true),
            ),
        )
        // A swipe-only action is not a valid double-tap action.
        assertEquals(
            GestureAction.NONE,
            GesturePolicy.doubleTapAction(GestureSettings(doubleTapAction = "PIN")),
        )
        // A double-tap-only action is not a valid swipe action.
        assertEquals(
            GestureAction.REPLY,
            GesturePolicy.swipeAction(
                SwipeDirection.RIGHT,
                GestureSettings(swipeRightAction = "REACTION"),
            ),
        )
        assertEquals(
            GestureAction.NONE,
            GesturePolicy.swipeAction(
                SwipeDirection.LEFT,
                GestureSettings(swipeLeftAction = "REACTION"),
            ),
        )
        assertEquals(
            GestureAction.NONE,
            GesturePolicy.swipeAction(
                SwipeDirection.LEFT,
                GestureSettings(swipeLeftAction = ""),
            ),
        )
    }
}
