package com.ayurust.app

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.geometry.Offset
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ayurust.app.debug.DrawerHarnessActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Synthetic, account-free checks for the real chat-list drawer. */
@RunWith(AndroidJUnit4::class)
class DrawerHarnessTest {

    @get:Rule
    val compose = createAndroidComposeRule<DrawerHarnessActivity>()

    @Test
    fun ghostShortcutReportsTheGhostDestination() {
        compose.onNodeWithContentDescription("Open menu").performClick()
        compose.onNodeWithText("Ghost Mode").assertIsDisplayed()
        compose.onNodeWithText("Ghost Mode").performClick()
        compose.waitForIdle()
        assertEquals("ghost", compose.activity.lastAction)
    }

    @Test
    fun pluginsShortcutReportsTheExistingPluginRoute() {
        compose.onNodeWithContentDescription("Open menu").performClick()
        compose.onNodeWithText("Plugins").assertIsDisplayed()
        compose.onNodeWithText("Plugins").performClick()
        compose.waitForIdle()
        assertEquals("plugins", compose.activity.lastAction)
    }

    @Test
    fun systemBackClosesTheDrawerBeforeLeavingTheScreen() {
        compose.onNodeWithContentDescription("Open menu").performClick()
        compose.onNodeWithText("Ghost Mode").assertIsDisplayed()
        Espresso.pressBack()
        compose.waitForIdle()
        assertFalse("drawer back left the harness", compose.activity.isFinishing)
    }

    @Test
    fun profileHeaderReportsTheProfileDestination() {
        compose.onNodeWithContentDescription("Open menu").performClick()
        compose.onNodeWithText("Drawer profile").assertIsDisplayed().performClick()
        compose.waitForIdle()
        assertEquals("profile", compose.activity.lastAction)
    }

    @Test
    fun ghostShortcutVisibilityFollowsTheAppearanceFlag() {
        compose.activity.setGhostShortcutEnabled(false)
        compose.waitForIdle()

        compose.onNodeWithContentDescription("Open menu").performClick()
        compose.onNodeWithText("Plugins").assertIsDisplayed()
        assertTrue(compose.onAllNodesWithText("Ghost Mode").fetchSemanticsNodes().isEmpty())

        compose.activity.setGhostShortcutEnabled(true)
        compose.waitForIdle()
        compose.onNodeWithText("Ghost Mode").assertIsDisplayed()
    }

    @Test
    fun archiveShortcutVisibilityAndMoreMenuRoute() {
        compose.onNodeWithContentDescription("Open menu").performClick()
        compose.onNodeWithText("Archive").assertIsDisplayed()

        Espresso.pressBack()
        compose.waitForIdle()
        compose.activity.setArchiveShortcutEnabled(false)
        compose.waitForIdle()

        compose.onNodeWithContentDescription("Open menu").performClick()
        assertTrue(compose.onAllNodesWithText("Archive").fetchSemanticsNodes().isEmpty())

        Espresso.pressBack()
        compose.waitForIdle()
        compose.onNodeWithContentDescription("More options").performClick()
        compose.onNodeWithText("Archive").performClick()
        compose.waitForIdle()
        assertEquals("archive", compose.activity.lastAction)
    }

    @Test
    fun headerWithoutProfileHandlerIsNotClickable() {
        compose.activity.setProfileActionEnabled(false)
        compose.waitForIdle()

        compose.onNodeWithContentDescription("Open menu").performClick()
        compose.onNodeWithText("Drawer profile").assertIsDisplayed()
        assertTrue(
            compose.onAllNodes(hasText("Drawer profile") and hasClickAction())
                .fetchSemanticsNodes()
                .isEmpty(),
        )
    }

    @Test
    fun scrimTapClosesTheDrawerWithoutOpeningTheActionBelow() {
        val more = compose.onNodeWithContentDescription("More options")
            .getUnclippedBoundsInRoot()
        val density = compose.activity.resources.displayMetrics.density
        val x = ((more.left + more.right).value / 2f) * density
        val y = ((more.top + more.bottom).value / 2f) * density

        compose.onNodeWithContentDescription("Open menu").performClick()
        compose.onNodeWithText("Drawer profile").assertIsDisplayed()

        compose.onRoot().performTouchInput { click(Offset(x, y)) }
        compose.waitForIdle()

        assertNull(compose.activity.lastAction)
        assertTrue(
            compose.onAllNodesWithText("Mark all as read").fetchSemanticsNodes().isEmpty(),
        )
        compose.onNodeWithText("Drawer profile").assertIsNotDisplayed()
    }

    @Test
    fun rtlDrawerOpensAtLogicalStartAndBackClosesIt() {
        compose.activity.setRtlEnabled(true)
        compose.waitForIdle()

        compose.onNodeWithContentDescription("Open menu").performClick()
        compose.onNodeWithText("Drawer profile").assertIsDisplayed()

        val root = compose.onRoot().getUnclippedBoundsInRoot()
        val header = compose.onNodeWithText("Drawer profile").getUnclippedBoundsInRoot()
        val rootCenter = (root.left.value + root.right.value) / 2f
        val headerCenter = (header.left.value + header.right.value) / 2f
        assertTrue(
            "RTL drawer should open on the logical start (right side)",
            headerCenter > rootCenter,
        )

        Espresso.pressBack()
        compose.waitForIdle()
        assertFalse(compose.activity.isFinishing)
        compose.onNodeWithText("Drawer profile").assertIsNotDisplayed()
    }

    @Test
    fun largeFontDrawerKeepsBottomActionsReachable() {
        compose.activity.setLargeTextEnabled(true)
        compose.waitForIdle()

        compose.onNodeWithContentDescription("Open menu").performClick()
        compose.onNodeWithText("Settings").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Ghost Mode").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun drawerOpenSignalFollowsOpenAndBack() {
        compose.onNodeWithContentDescription("Open menu").performClick()
        compose.waitForIdle()
        compose.waitUntil(5_000) { compose.activity.drawerOpenSignal }

        Espresso.pressBack()
        compose.waitForIdle()
        compose.waitUntil(5_000) { !compose.activity.drawerOpenSignal }
        assertFalse(compose.activity.isFinishing)
    }
}
