package com.ayurust.app

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ayurust.app.debug.ChatReactionsHarnessActivity
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Synthetic ordinary-bubble and album reaction visibility, without network. */
@RunWith(AndroidJUnit4::class)
class ChatReactionsHarnessTest {

    @get:Rule
    val compose = createAndroidComposeRule<ChatReactionsHarnessActivity>()

    @Test
    fun visibilityToggleHidesAndRestoresBothReactionRows() {
        compose.onNodeWithText("👍").assertIsDisplayed()
        compose.onNodeWithText("❤️").assertIsDisplayed()

        compose.activity.setShowMessageReactions(false)
        compose.waitForIdle()
        assertTrue(compose.onAllNodesWithText("👍").fetchSemanticsNodes().isEmpty())
        assertTrue(compose.onAllNodesWithText("❤️").fetchSemanticsNodes().isEmpty())

        compose.activity.setShowMessageReactions(true)
        compose.waitForIdle()
        compose.onNodeWithText("👍").assertIsDisplayed()
        compose.onNodeWithText("❤️").assertIsDisplayed()
    }
}
