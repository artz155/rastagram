package com.ayurust.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ayurust.app.security.Appearance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Actual SharedPreferences persistence for the appearance preferences. */
@RunWith(AndroidJUnit4::class)
class AppearancePreferenceTest {

    @Test
    fun themeModePersistsAcrossAppearanceInstances() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val original = Appearance(context).mode
        try {
            Appearance(context).updateMode(Appearance.Mode.DARK)
            assertEquals(Appearance.Mode.DARK, Appearance(context).mode)

            Appearance(context).updateMode(Appearance.Mode.LIGHT)
            assertEquals(Appearance.Mode.LIGHT, Appearance(context).mode)

            Appearance(context).updateMode(Appearance.Mode.SYSTEM)
            assertEquals(Appearance.Mode.SYSTEM, Appearance(context).mode)
        } finally {
            Appearance(context).updateMode(original)
        }
    }

    @Test
    fun storiesAndFolderCountersPersistAcrossAppearanceInstances() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val original = Appearance(context)
        val originalStories = original.showStories
        val originalCounters = original.showFolderCounters
        val originalCenterTitle = original.centerChatTitle
        val originalFolderIcons = original.showFolderIcons
        val originalUnderlineFolders = original.underlineActiveFolder
        val originalGhostShortcut = original.showGhostShortcut
        val originalArchiveShortcut = original.showArchiveShortcut
        val originalRoundedAvatars = original.roundedChatAvatars
        val originalBottomNavigation = original.bottomNavigation
        val originalCompactChatRows = original.compactChatRows
        val originalShowChatPreviews = original.showChatPreviews
        val originalLessRoundedTextBubbles = original.lessRoundedTextBubbles
        val originalMessageReactions = original.showMessageReactions
        val originalReducedStickers = original.reducedStickers
        val originalReduceAyuMotion = original.reduceAyuMotion
        val originalSwipeToReply = original.swipeToReply
        val originalDoubleTapToReply = original.doubleTapToReply
        val originalSearchInTopBar = original.searchInTopBar
        try {
            Appearance(context).apply {
                updateShowStories(false)
                updateShowFolderCounters(false)
                updateCenterChatTitle(true)
                updateShowFolderIcons(false)
                updateUnderlineActiveFolder(true)
                updateShowGhostShortcut(false)
                updateShowArchiveShortcut(false)
                updateRoundedChatAvatars(true)
                updateBottomNavigation(false)
                updateCompactChatRows(true)
                updateShowChatPreviews(false)
                updateLessRoundedTextBubbles(true)
                updateShowMessageReactions(false)
                updateReducedStickers(true)
                updateReduceAyuMotion(true)
                updateSwipeToReply(false)
                updateDoubleTapToReply(true)
                updateSearchInTopBar(false)
            }
            val disabled = Appearance(context)
            assertFalse(disabled.showStories)
            assertFalse(disabled.showFolderCounters)
            assertTrue(disabled.centerChatTitle)
            assertFalse(disabled.showFolderIcons)
            assertTrue(disabled.underlineActiveFolder)
            assertFalse(disabled.showGhostShortcut)
            assertFalse(disabled.showArchiveShortcut)
            assertTrue(disabled.roundedChatAvatars)
            assertFalse(disabled.bottomNavigation)
            assertTrue(disabled.compactChatRows)
            assertFalse(disabled.showChatPreviews)
            assertTrue(disabled.lessRoundedTextBubbles)
            assertFalse(disabled.showMessageReactions)
            assertTrue(disabled.reducedStickers)
            assertTrue(disabled.reduceAyuMotion)
            assertFalse(disabled.swipeToReply)
            assertTrue(disabled.doubleTapToReply)
            assertFalse(disabled.searchInTopBar)

            disabled.updateShowStories(true)
            disabled.updateShowFolderCounters(true)
            disabled.updateCenterChatTitle(false)
            disabled.updateShowFolderIcons(true)
            disabled.updateUnderlineActiveFolder(false)
            disabled.updateShowGhostShortcut(true)
            disabled.updateShowArchiveShortcut(true)
            disabled.updateRoundedChatAvatars(false)
            disabled.updateBottomNavigation(true)
            disabled.updateCompactChatRows(false)
            disabled.updateShowChatPreviews(true)
            disabled.updateLessRoundedTextBubbles(false)
            disabled.updateShowMessageReactions(true)
            disabled.updateReducedStickers(false)
            disabled.updateReduceAyuMotion(false)
            disabled.updateSwipeToReply(true)
            disabled.updateDoubleTapToReply(false)
            disabled.updateSearchInTopBar(true)
            val enabled = Appearance(context)
            assertTrue(enabled.showStories)
            assertTrue(enabled.showFolderCounters)
            assertFalse(enabled.centerChatTitle)
            assertTrue(enabled.showFolderIcons)
            assertFalse(enabled.underlineActiveFolder)
            assertTrue(enabled.showGhostShortcut)
            assertTrue(enabled.showArchiveShortcut)
            assertFalse(enabled.roundedChatAvatars)
            assertTrue(enabled.bottomNavigation)
            assertFalse(enabled.compactChatRows)
            assertTrue(enabled.showChatPreviews)
            assertFalse(enabled.lessRoundedTextBubbles)
            assertTrue(enabled.showMessageReactions)
            assertFalse(enabled.reducedStickers)
            assertFalse(enabled.reduceAyuMotion)
            assertTrue(enabled.swipeToReply)
            assertFalse(enabled.doubleTapToReply)
            assertTrue(enabled.searchInTopBar)
        } finally {
            Appearance(context).apply {
                updateShowStories(originalStories)
                updateShowFolderCounters(originalCounters)
                updateCenterChatTitle(originalCenterTitle)
                updateShowFolderIcons(originalFolderIcons)
                updateUnderlineActiveFolder(originalUnderlineFolders)
                updateShowGhostShortcut(originalGhostShortcut)
                updateShowArchiveShortcut(originalArchiveShortcut)
                updateRoundedChatAvatars(originalRoundedAvatars)
                updateBottomNavigation(originalBottomNavigation)
                updateCompactChatRows(originalCompactChatRows)
                updateShowChatPreviews(originalShowChatPreviews)
                updateLessRoundedTextBubbles(originalLessRoundedTextBubbles)
                updateShowMessageReactions(originalMessageReactions)
                updateReducedStickers(originalReducedStickers)
                updateReduceAyuMotion(originalReduceAyuMotion)
                updateSwipeToReply(originalSwipeToReply)
                updateDoubleTapToReply(originalDoubleTapToReply)
                updateSearchInTopBar(originalSearchInTopBar)
            }
        }
    }
}
