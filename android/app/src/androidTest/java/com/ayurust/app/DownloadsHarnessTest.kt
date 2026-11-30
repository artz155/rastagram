package com.ayurust.app

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ayurust.app.debug.DownloadsHarnessActivity
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Drives the real Downloads screen against the synthetic registry entries. */
@RunWith(AndroidJUnit4::class)
class DownloadsHarnessTest {

    @get:Rule
    val compose = createAndroidComposeRule<DownloadsHarnessActivity>()

    @Test
    fun activeAndFinishedEntriesAreListedAndOpenable() {
        compose.waitForIdle()
        compose.onNodeWithText("running file").assertIsDisplayed()
        compose.onNodeWithText("finished file").assertIsDisplayed()
        compose.onNodeWithText("failed file").assertIsDisplayed()
        compose.onNodeWithText("network unreachable").assertIsDisplayed()
        compose.onNodeWithText("cancelled file").assertIsDisplayed()
        compose.onNodeWithText("Cancelled").assertIsDisplayed()

        compose.onNodeWithText("Open").performClick()
        compose.waitForIdle()
        assertEquals(22L, compose.activity.openedChatId)
        assertEquals(202L, compose.activity.openedMessageId)
    }

    @Test
    fun retryOpensTheSourceChatForTheNewestFailedEntry() {
        compose.waitForIdle()
        compose.onAllNodesWithText("Retry").onFirst().performClick()
        compose.waitForIdle()
        assertEquals(44L, compose.activity.openedChatId)
        assertEquals(404L, compose.activity.openedMessageId)
    }

    @Test
    fun clearKeepsOnlyActiveDownloads() {
        compose.waitForIdle()
        compose.onNodeWithText("Clear").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("running file").assertIsDisplayed()
        compose.onNodeWithText("finished file").assertDoesNotExist()
        compose.onNodeWithText("failed file").assertDoesNotExist()
        compose.onNodeWithText("cancelled file").assertDoesNotExist()
    }
}
