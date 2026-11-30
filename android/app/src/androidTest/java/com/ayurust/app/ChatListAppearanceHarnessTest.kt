package com.ayurust.app

import android.graphics.Bitmap
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.espresso.Espresso
import com.ayurust.app.debug.ChatListAppearanceHarnessActivity
import kotlin.math.abs
import kotlin.math.roundToInt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Synthetic rendering of the real chat list with the two appearance opt-outs.
 * The folder unread values stay in the model in both states.
 */
@RunWith(AndroidJUnit4::class)
class ChatListAppearanceHarnessTest {

    @get:Rule
    val compose = createAndroidComposeRule<ChatListAppearanceHarnessActivity>()

    @Test
    fun reopeningTheChatListKeepsItInteractive() {
        repeat(10) {
            compose.activityRule.scenario.recreate()
            compose.onNodeWithText("News").assertIsDisplayed()
        }
    }

    @Test
    fun hidingStoriesAndCountersRemovesOnlyThoseVisuals() {
        compose.onNodeWithContentDescription("Add story", useUnmergedTree = true)
            .assertIsDisplayed()
        compose.onNodeWithText("News").assertIsDisplayed()
        compose.onNodeWithText("Work").assertIsDisplayed()
        compose.onNodeWithText("7").assertIsDisplayed()
        compose.onNodeWithText("12").assertIsDisplayed()

        compose.activity.setStoriesVisible(false)
        compose.activity.setFolderCountersVisible(false)
        compose.waitForIdle()

        assertTrue(
            compose.onAllNodesWithContentDescription("Add story", useUnmergedTree = true)
                .fetchSemanticsNodes()
                .isEmpty(),
        )
        compose.onNodeWithText("News").assertIsDisplayed()
        compose.onNodeWithText("Work").assertIsDisplayed()
        assertTrue(compose.onAllNodesWithText("7").fetchSemanticsNodes().isEmpty())
        assertTrue(compose.onAllNodesWithText("12").fetchSemanticsNodes().isEmpty())

        compose.activity.setStoriesVisible(true)
        compose.activity.setFolderCountersVisible(true)
        compose.waitForIdle()

        compose.onNodeWithContentDescription("Add story", useUnmergedTree = true)
            .assertIsDisplayed()
        compose.onNodeWithText("7").assertIsDisplayed()
    }

    @Test
    fun folderIconsToggleKeepsEmbeddedEmojiAndBadges() {
        compose.onNodeWithText("🔥 Team 🚀").assertIsDisplayed()
        compose.onNodeWithText("3").assertIsDisplayed()
        compose.onNodeWithText("All").assertIsDisplayed()

        compose.activity.setFolderIconsVisible(false)
        compose.waitForIdle()

        assertTrue(
            compose.onAllNodesWithText("🔥 Team 🚀").fetchSemanticsNodes().isEmpty(),
        )
        compose.onNodeWithText("Team 🚀").assertIsDisplayed()
        compose.onNodeWithText("3").assertIsDisplayed()
        compose.onNodeWithText("News").assertIsDisplayed()
        compose.onNodeWithText("All").assertIsDisplayed()

        compose.activity.setFolderIconsVisible(true)
        compose.waitForIdle()
        compose.onNodeWithText("🔥 Team 🚀").assertIsDisplayed()
    }

    @Test
    fun centerTitleCentersOnlyTheNormalTitleAndKeepsTheActions() {
        val root = compose.onRoot().getUnclippedBoundsInRoot()
        val screenCenter = (root.left.value + root.right.value) / 2f
        val menu = compose.onNodeWithContentDescription("Open menu").getUnclippedBoundsInRoot()
        val search = compose.onNodeWithContentDescription("Search chats")
            .getUnclippedBoundsInRoot()

        val leftAligned = compose.onNodeWithText("AyuRust").getUnclippedBoundsInRoot()
        val leftCenter = (leftAligned.left.value + leftAligned.right.value) / 2f
        assertTrue(
            "title should not be centred by default",
            abs(leftCenter - screenCenter) > 10f,
        )

        compose.activity.setCenterTitle(true)
        compose.waitForIdle()

        val centered = compose.onNodeWithText("AyuRust").getUnclippedBoundsInRoot()
        val centeredCenter = (centered.left.value + centered.right.value) / 2f
        assertTrue(
            "centered title should use the screen centre",
            abs(centeredCenter - screenCenter) <= 8f,
        )
        assertTrue(
            "centered title must stay clear of the menu",
            centered.right.value <= menu.left.value || centered.left.value >= menu.right.value,
        )
        assertTrue(
            "centered title must stay clear of the actions",
            centered.right.value <= search.left.value ||
                centered.left.value >= search.right.value,
        )
        compose.onNodeWithContentDescription("Open menu").assertIsDisplayed()
        compose.onNodeWithContentDescription("Search chats").assertIsDisplayed()
        compose.onNodeWithContentDescription("More options").assertIsDisplayed()

        compose.onNodeWithContentDescription("Search chats").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Search local chats").assertIsDisplayed()
        assertTrue(compose.onAllNodesWithText("AyuRust").fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun roundedAvatarShapeChangesImageAndInitialsRows() {
        compose.activity.setAvatarPreview(true)
        compose.waitForIdle()
        compose.onNodeWithText("Pinned avatar").assertIsDisplayed()
        compose.onNodeWithText("Rest avatar").assertIsDisplayed()

        waitForImageAvatar()
        val circlePhoto = sampleRow("Pinned avatar")
        val circleInitials = sampleRow("Rest avatar")
        assertTrue(
            "photo avatar circle should not fill its top-left corner",
            colorDistance(circlePhoto.corner, circlePhoto.inner) > 60,
        )
        assertTrue(
            "initials avatar circle should not fill its top-left corner",
            colorDistance(circleInitials.corner, circleInitials.inner) > 60,
        )

        compose.activity.setRoundedAvatars(true)
        compose.waitForIdle()

        val roundedPhoto = sampleRow("Pinned avatar")
        val roundedInitials = sampleRow("Rest avatar")
        assertTrue(
            "rounded photo avatar should fill more of the corner",
            colorDistance(roundedPhoto.corner, roundedPhoto.inner) < 60,
        )
        assertTrue(
            "rounded initials avatar should fill more of the corner",
            colorDistance(roundedInitials.corner, roundedInitials.inner) < 60,
        )
        assertTrue(
            "photo avatar corner pixel should change with the shape",
            colorDistance(circlePhoto.corner, roundedPhoto.corner) > 60,
        )
        assertTrue(
            "initials avatar corner pixel should change with the shape",
            colorDistance(circleInitials.corner, roundedInitials.corner) > 60,
        )
    }

    @Test
    fun compactRowsShrinkBothBranchesAndKeepClicks() {
        compose.activity.setAvatarPreview(true)
        compose.waitForIdle()
        val standardPinned = compose.onNodeWithText("Pinned avatar").getUnclippedBoundsInRoot()
        val standardRest = compose.onNodeWithText("Rest avatar").getUnclippedBoundsInRoot()

        compose.activity.setCompactRows(true)
        compose.waitForIdle()
        val compactPinned = compose.onNodeWithText("Pinned avatar").getUnclippedBoundsInRoot()
        val compactRest = compose.onNodeWithText("Rest avatar").getUnclippedBoundsInRoot()

        val standardPinnedHeight = standardPinned.bottom - standardPinned.top
        val standardRestHeight = standardRest.bottom - standardRest.top
        val compactPinnedHeight = compactPinned.bottom - compactPinned.top
        val compactRestHeight = compactRest.bottom - compactRest.top

        assertTrue(compactPinnedHeight < standardPinnedHeight)
        assertTrue(compactRestHeight < standardRestHeight)
        assertTrue(compactPinnedHeight.value >= 48f)
        assertTrue(compactRestHeight.value >= 48f)

        compose.onNodeWithText("Pinned avatar").performClick()
        compose.waitForIdle()
        assertTrue(compose.activity.lastChatClickId == 101L)
        compose.onNodeWithText("Rest avatar").performClick()
        compose.waitForIdle()
        assertTrue(compose.activity.lastChatClickId == 102L)
    }

    @Test
    fun compactRowsAtTwoHundredPercentKeepTitleAndPreviewInsideBounds() {
        compose.activity.setAvatarPreview(true)
        compose.activity.setCompactRows(true)
        compose.waitForIdle()

        val normalPinned = rowBounds("Pinned avatar")
        val normalRest = rowBounds("Rest avatar")

        compose.activity.setLargeTextEnabled(true)
        compose.waitForIdle()

        val largePinned = rowBounds("Pinned avatar")
        val largeRest = rowBounds("Rest avatar")
        assertTrue(largePinned.bottom - largePinned.top > normalPinned.bottom - normalPinned.top)
        assertTrue(largeRest.bottom - largeRest.top > normalRest.bottom - normalRest.top)
        assertTrue((largePinned.bottom - largePinned.top).value >= 48f)
        assertTrue((largeRest.bottom - largeRest.top).value >= 48f)

        assertTextInside("Pinned avatar", "solid image", largePinned)
        assertTextInside("Rest avatar", "initials", largeRest)

        compose.onNodeWithText("Rest avatar").performClick()
        compose.waitForIdle()
        assertTrue(compose.activity.lastChatClickId == 102L)
    }

    @Test
    fun searchInTopBarMovesEntryToMoreMenuAndFiltersChats() {
        compose.activity.setAvatarPreview(true)
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Search chats").assertIsDisplayed()

        compose.activity.setSearchInTopBar(false)
        compose.waitForIdle()
        assertTrue(
            compose.onAllNodesWithContentDescription("Search chats")
                .fetchSemanticsNodes()
                .isEmpty(),
        )

        compose.onNodeWithContentDescription("More options").performClick()
        compose.onNodeWithText("Search chats").performClick()
        compose.waitForIdle()

        compose.onNode(hasSetTextAction()).performTextInput("Pinned")
        compose.waitForIdle()
        compose.onNodeWithText("Pinned avatar").assertIsDisplayed()
        assertTrue(compose.onAllNodesWithText("Rest avatar").fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun underlineStyleMarksOnlyTheActiveTabAndKeepsClicksAndBadges() {
        compose.onAllNodesWithTag("folder-active-underline", useUnmergedTree = true)
            .assertCountEquals(0)

        compose.activity.setUnderlineFolders(true)
        compose.waitForIdle()

        compose.onAllNodesWithTag("folder-active-underline", useUnmergedTree = true)
            .assertCountEquals(1)
        compose.onNodeWithText("All").assertIsSelected()
        compose.onNodeWithText("7").assertIsDisplayed()
        compose.onNodeWithText("12").assertIsDisplayed()

        val allBounds = compose.onNodeWithText("All").getUnclippedBoundsInRoot()
        val allIndicator = compose
            .onNodeWithTag("folder-active-underline", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue((allIndicator.right.value - allIndicator.left.value) > 0f)
        assertTrue(allIndicator.top.value >= allBounds.bottom.value - 4f)
        assertTrue(allIndicator.left.value >= allBounds.left.value - 1f)
        assertTrue(allIndicator.right.value <= allBounds.right.value + 1f)

        compose.onNodeWithText("Work").performScrollTo().performClick()
        compose.waitForIdle()
        assertTrue(compose.activity.currentFolderId == 2L)
        compose.onNodeWithText("Work").assertIsSelected()
        compose.onNodeWithText("All").assertIsNotSelected()
        compose.onAllNodesWithTag("folder-active-underline", useUnmergedTree = true)
            .assertCountEquals(1)
        compose.onNodeWithText("12").assertIsDisplayed()

        val workBounds = compose.onNodeWithText("Work").getUnclippedBoundsInRoot()
        val workIndicator = compose
            .onNodeWithTag("folder-active-underline", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue((workIndicator.right.value - workIndicator.left.value) > 0f)
        assertTrue(workIndicator.top.value >= workBounds.bottom.value - 4f)
        assertTrue(workIndicator.left.value >= workBounds.left.value - 1f)
        assertTrue(workIndicator.right.value <= workBounds.right.value + 1f)
    }

    @Test
    fun pagerSwipeUnderlinedStyleUpdatesSelectionAndRemovingStyleKeepsIt() {
        compose.activity.setUnderlineFolders(true)
        compose.waitForIdle()
        compose.onNodeWithText("All").assertIsSelected()
        compose.onAllNodesWithTag("folder-active-underline", useUnmergedTree = true)
            .assertCountEquals(1)

        compose.onRoot().performTouchInput {
            swipe(
                start = Offset(right * 0.9f, top + height * 0.72f),
                end = Offset(left + width * 0.1f, top + height * 0.72f),
                durationMillis = 300,
            )
        }
        compose.waitUntil(5_000) { compose.activity.currentFolderId == 3L }
        compose.waitForIdle()

        val teamTab = compose.onNode(hasText("Team", substring = true) and hasClickAction())
        teamTab.assertIsSelected()
        compose.onNodeWithText("All").assertIsNotSelected()
        compose.onAllNodesWithTag("folder-active-underline", useUnmergedTree = true)
            .assertCountEquals(1)
        compose.onNodeWithText("3").assertIsDisplayed()

        compose.activity.setUnderlineFolders(false)
        compose.waitForIdle()
        assertTrue(compose.activity.currentFolderId == 3L)
        compose.onAllNodesWithTag("folder-active-underline", useUnmergedTree = true)
            .assertCountEquals(0)
        compose.onNode(hasText("Team", substring = true) and hasClickAction())
            .assertIsSelected()
    }

    @Test
    fun hidingChatPreviewsHidesDraftAndLastMessageButKeepsChromeAndClicks() {
        compose.activity.setAvatarPreview(true)
        compose.activity.setDraftPreviewVisible(true)
        compose.waitForIdle()

        compose.onNodeWithText("Draft: Unsent reply").assertIsDisplayed()
        compose.onNodeWithText("initials").assertIsDisplayed()
        compose.onNodeWithText("4").assertIsDisplayed()
        compose.onNodeWithContentDescription("Pinned").assertIsDisplayed()

        compose.activity.setChatPreviewsVisible(false)
        compose.waitForIdle()

        assertTrue(
            compose.onAllNodesWithText("Draft: Unsent reply").fetchSemanticsNodes().isEmpty(),
        )
        assertTrue(
            compose.onAllNodesWithText("initials").fetchSemanticsNodes().isEmpty(),
        )
        assertEquals(
            2,
            compose.onAllNodesWithText("Preview hidden").fetchSemanticsNodes().size,
        )
        compose.onNodeWithText("Pinned avatar").assertIsDisplayed()
        compose.onNodeWithText("Rest avatar").assertIsDisplayed()
        compose.onNodeWithText("4").assertIsDisplayed()
        compose.onNodeWithContentDescription("Pinned").assertIsDisplayed()

        compose.onNodeWithText("Rest avatar").performClick()
        compose.waitForIdle()
        assertTrue(compose.activity.lastChatClickId == 102L)

        compose.activity.setSwipeActionsEnabled(false)
        compose.activity.setChatPreviewsVisible(true)
        compose.waitForIdle()
        compose.onNodeWithText("Draft: Unsent reply").assertIsDisplayed()
        compose.onNodeWithText("initials").assertIsDisplayed()

        compose.activity.setChatPreviewsVisible(false)
        compose.waitForIdle()
        assertTrue(
            compose.onAllNodesWithText("Draft: Unsent reply").fetchSemanticsNodes().isEmpty(),
        )
        assertTrue(
            compose.onAllNodesWithText("initials").fetchSemanticsNodes().isEmpty(),
        )
        assertEquals(
            2,
            compose.onAllNodesWithText("Preview hidden").fetchSemanticsNodes().size,
        )
        compose.onNodeWithText("Pinned avatar").assertIsDisplayed()
        compose.onNodeWithText("Rest avatar").assertIsDisplayed()
        compose.onNodeWithText("4").assertIsDisplayed()
        compose.onNodeWithContentDescription("Pinned").assertIsDisplayed()
    }

    @Test
    fun longPressSheetShowsTargetActionsAtTwoHundredPercentAndCancelIsInert() {
        compose.activity.setAvatarPreview(true)
        compose.activity.setLargeTextEnabled(true)
        compose.waitForIdle()

        compose.onNodeWithText("Pinned avatar").performTouchInput { longClick() }
        compose.waitForIdle()

        compose.onAllNodesWithText("Pinned avatar").assertCountEquals(2)
        compose.onNodeWithText("Unpin").assertIsDisplayed()
        compose.onNodeWithText("Mute").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Mark as read").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Delete chat").performScrollTo().assertIsDisplayed()

        Espresso.pressBack()
        compose.waitForIdle()

        assertTrue(compose.activity.lastToggledPinId == null)
        assertTrue(compose.activity.lastMuteSeconds == null)
        assertTrue(compose.activity.lastMarkedReadId == null)
        assertTrue(compose.activity.lastDeletedChatId == null)
    }

    @Test
    fun muteOpensSecondLevelAndReportsTheChosenDuration() {
        compose.activity.setAvatarPreview(true)
        compose.waitForIdle()

        compose.onNodeWithText("Pinned avatar").performTouchInput { longClick() }
        compose.waitForIdle()
        compose.onNodeWithText("Mute").performClick()
        compose.waitForIdle()

        compose.onNodeWithText("Mute for 1 hour").assertIsDisplayed()
        compose.onNodeWithText("Mute for 8 hours").assertIsDisplayed()
        compose.onNodeWithText("Mute for 2 days").assertIsDisplayed()
        compose.onNodeWithText("Mute forever").performScrollTo().assertIsDisplayed()

        compose.onNodeWithText("Mute for 8 hours").performClick()
        compose.waitForIdle()
        assertTrue(compose.activity.lastMuteSeconds == 28_800L)
        assertTrue(compose.activity.lastDeletedChatId == null)
    }

    @Test
    fun deleteNeedsConfirmationBeforeCallingTheCallback() {
        compose.activity.setAvatarPreview(true)
        compose.waitForIdle()

        compose.onNodeWithText("Pinned avatar").performTouchInput { longClick() }
        compose.waitForIdle()
        compose.onNodeWithText("Delete chat").performScrollTo().performClick()
        compose.waitForIdle()

        compose.onNodeWithText("Delete chat?").assertIsDisplayed()
        compose.onNodeWithText("Cancel").performClick()
        compose.waitForIdle()
        assertTrue(compose.activity.lastDeletedChatId == null)

        compose.onNodeWithText("Delete chat").performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Delete").performClick()
        compose.waitForIdle()
        assertTrue(compose.activity.lastDeletedChatId == 101L)
    }

    private fun rowBounds(title: String) =
        compose.onNode(hasText(title) and hasClickAction()).getUnclippedBoundsInRoot()

    private fun assertTextInside(title: String, preview: String, row: androidx.compose.ui.unit.DpRect) {
        listOf(title, preview).forEach { text ->
            val bounds = compose.onNodeWithText(text, useUnmergedTree = true)
                .getUnclippedBoundsInRoot()
            assertTrue(
                "$text should stay inside the compact row horizontally",
                bounds.left.value >= row.left.value - 0.5f &&
                    bounds.right.value <= row.right.value + 0.5f,
            )
            assertTrue(
                "$text should stay inside the compact row vertically",
                bounds.top.value >= row.top.value - 0.5f &&
                    bounds.bottom.value <= row.bottom.value + 0.5f,
            )
        }
    }

    private fun waitForImageAvatar() {
        compose.waitUntil(5_000) {
            val sample = runCatching { sampleRow("Pinned avatar") }.getOrNull()
                ?: return@waitUntil false
            colorDistance(sample.corner, sample.inner) > 60
        }
    }

    private fun sampleRow(title: String): RowSample {
        val bitmap: Bitmap = compose.onNodeWithText(title)
            .captureToImage()
            .asAndroidBitmap()
        val density = compose.activity.resources.displayMetrics.density
        fun px(dp: Float): Int = (dp * density).roundToInt()
        fun py(dp: Float): Int = (dp * density).roundToInt()
        return RowSample(
            corner = bitmap.getPixel(
                px(18f).coerceIn(0, bitmap.width - 1),
                py(15f).coerceIn(0, bitmap.height - 1),
            ),
            inner = bitmap.getPixel(
                px(24f).coerceIn(0, bitmap.width - 1),
                py(21f).coerceIn(0, bitmap.height - 1),
            ),
        )
    }

    private fun colorDistance(first: Int, second: Int): Int =
        abs((first shr 16 and 0xFF) - (second shr 16 and 0xFF)) +
            abs((first shr 8 and 0xFF) - (second shr 8 and 0xFF)) +
            abs((first and 0xFF) - (second and 0xFF))

    private data class RowSample(val corner: Int, val inner: Int)
}
