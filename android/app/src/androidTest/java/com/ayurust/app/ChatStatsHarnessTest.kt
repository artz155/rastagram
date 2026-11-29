package com.ayurust.app

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ayurust.app.debug.ChatStatsHarnessActivity
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Drives the real statistics screen against a synthetic broadcast report. */
@RunWith(AndroidJUnit4::class)
class ChatStatsHarnessTest {

    @get:Rule
    val compose = createAndroidComposeRule<ChatStatsHarnessActivity>()

    @Test
    fun reportHeaderAndMetricsAreRendered() {
        compose.waitForIdle()
        compose.onNodeWithText("Statistics").assertIsDisplayed()
        compose.onNodeWithText("Ayu News").assertIsDisplayed()
        compose.onNodeWithText("12.3K").assertIsDisplayed()
        compose.onNodeWithText("2.1K").assertIsDisplayed()
        compose.onNodeWithText("78.5%").assertIsDisplayed()
    }

    @Test
    fun recentPostOpensItsMessage() {
        compose.waitForIdle()
        compose.onNodeWithText("#101").performClick()
        compose.waitForIdle()
        assertEquals(101L, compose.activity.openedMessageId)
    }
}
