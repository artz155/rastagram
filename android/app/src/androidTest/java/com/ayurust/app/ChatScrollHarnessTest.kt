package com.ayurust.app

import android.content.Intent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ayurust.app.debug.ChatScrollHarnessActivity
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Scrolls a 1000-dialog synthetic list to its oldest row. This catches an
 * accidental fixed-size window or an early `endReached` in the Compose list;
 * the repository paging itself is covered by ChatRepositoryTest.
 */
@RunWith(AndroidJUnit4::class)
class ChatScrollHarnessTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    @Test
    fun thousandDialogsCanScrollToTheLastChat() {
        val intent = Intent(
            ApplicationProvider.getApplicationContext(),
            ChatScrollHarnessActivity::class.java,
        ).putExtra("chat_count", 1_000)
        ActivityScenario.launch<ChatScrollHarnessActivity>(intent).use {
            compose.onAllNodes(hasScrollAction()).onFirst()
                .performScrollToNode(hasText("Dialog 1000", substring = true))
            compose.onNodeWithText("Dialog 1000", substring = true).assertIsDisplayed()
        }
    }
}
