package com.ayurust.app

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeRight
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ayurust.app.debug.ChatReactionsHarnessActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Synthetic conversation used to check the swipe-to-reply opt-out. */
@RunWith(AndroidJUnit4::class)
class ChatSwipeReplyHarnessTest {

    @get:Rule
    val compose = createAndroidComposeRule<ChatReactionsHarnessActivity>()

    @Test
    fun swipeToReplySettingGatesOnlyTheSwipeGesture() {
        compose.onNodeWithText("Normal bubble").performTouchInput { swipeRight() }
        compose.waitForIdle()
        assertEquals(1L, compose.activity.lastReplyId)

        compose.activity.resetReply()
        compose.activity.setSwipeToReplyEnabled(false)
        compose.waitForIdle()
        compose.onNodeWithText("Normal bubble").performTouchInput { swipeRight() }
        compose.waitForIdle()
        assertNull(compose.activity.lastReplyId)

        // Context-menu Reply is independent from the swipe.
        compose.onNodeWithText("Normal bubble").performTouchInput { longClick() }
        compose.waitForIdle()
        compose.onNodeWithText("Reply").assertIsDisplayed()
    }

    @Test
    fun doubleTapSettingGatesOnlyDoubleTapReply() {
        compose.activity.setDoubleTapToReplyEnabled(true)
        compose.waitForIdle()

        compose.onNodeWithText("Normal bubble").performTouchInput { doubleClick() }
        compose.waitForIdle()
        assertEquals(1L, compose.activity.lastReplyId)

        compose.activity.resetReply()
        compose.onNodeWithText("Normal bubble").performTouchInput { click() }
        compose.waitForIdle()
        assertNull(compose.activity.lastReplyId)

        compose.activity.setDoubleTapToReplyEnabled(false)
        compose.waitForIdle()
        compose.onNodeWithText("Normal bubble").performTouchInput { doubleClick() }
        compose.waitForIdle()
        assertNull(compose.activity.lastReplyId)

        // Long-press Reply remains available when double tap is off.
        compose.onNodeWithText("Normal bubble").performTouchInput { longClick() }
        compose.waitForIdle()
        compose.onNodeWithText("Reply").assertIsDisplayed()
    }
}
