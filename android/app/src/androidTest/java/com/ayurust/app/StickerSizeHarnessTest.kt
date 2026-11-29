package com.ayurust.app

import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ayurust.app.debug.StickerSizeHarnessActivity
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Bounds check for standalone and captioned stickers in the real chat screen. */
@RunWith(AndroidJUnit4::class)
class StickerSizeHarnessTest {

    @get:Rule
    val compose = createAndroidComposeRule<StickerSizeHarnessActivity>()

    @Test
    fun bothStickerLayoutsUseDefaultAndReducedBounds() {
        val density = compose.activity.resources.displayMetrics.density
        assertStickerWidths(140f * density, density)

        compose.activity.setReducedStickersEnabled(true)
        compose.waitForIdle()
        assertStickerWidths(108f * density, density)
    }

    private fun assertStickerWidths(expectedPx: Float, density: Float) {
        val nodes = compose
            .onAllNodesWithContentDescription("sticker", useUnmergedTree = true)
            .fetchSemanticsNodes()
        assertEquals("standalone and captioned stickers", 2, nodes.size)
        nodes.forEach { node ->
            assertTrue(
                "sticker width ${node.boundsInRoot.width}px should be near ${expectedPx}px",
                abs(node.boundsInRoot.width - expectedPx) <= 2f * density,
            )
        }
    }
}
