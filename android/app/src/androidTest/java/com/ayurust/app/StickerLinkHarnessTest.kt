package com.ayurust.app

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ayurust.app.debug.StickerLinkHarnessActivity
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Drives the offline "Open sticker set by link" flow. */
@RunWith(AndroidJUnit4::class)
class StickerLinkHarnessTest {

    @get:Rule
    val compose = createAndroidComposeRule<StickerLinkHarnessActivity>()

    @Test
    fun opensAPreviewFromATelegramLink() {
        compose.onNodeWithContentDescription("Open by link").performClick()
        compose.onNode(hasSetTextAction()).performTextInput("t.me/addstickers/cats")
        compose.onNodeWithText("Open").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Cats").assertIsDisplayed()
    }

    @Test
    fun rejectsAnInvalidLinkWithoutLeavingTheDialog() {
        compose.onNodeWithContentDescription("Open by link").performClick()
        compose.onNode(hasSetTextAction()).performTextInput("bad name")
        compose.onNodeWithText("Open").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Set not found or the link is invalid").assertIsDisplayed()
    }
}
