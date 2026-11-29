package com.ayurust.app

import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ayurust.app.debug.CustomEmojiHarnessActivity
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * End-to-end check that a cached custom emoji becomes an image inside the
 * message text: the harness supplies a pure magenta PNG, and the captured
 * bubble must contain magenta pixels that no theme colour produces.
 */
@RunWith(AndroidJUnit4::class)
class CustomEmojiHarnessTest {

    @get:Rule
    val compose = createAndroidComposeRule<CustomEmojiHarnessActivity>()

    @Test
    fun cachedCustomEmojiIsDrawnInsideTheBubble() {
        compose.waitForIdle()
        compose.onNodeWithText("Hi", substring = true).assertExists()
        // Coil decodes the file asynchronously; poll until the placeholder is
        // replaced by the image instead of asserting one frame too early.
        var magenta = 0
        compose.waitUntil(timeoutMillis = 5_000) {
            val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
            magenta = 0
            var y = 0
            while (y < bitmap.height) {
                var x = 0
                while (x < bitmap.width) {
                    val pixel = bitmap.getPixel(x, y)
                    val r = (pixel shr 16) and 0xFF
                    val g = (pixel shr 8) and 0xFF
                    val b = pixel and 0xFF
                    if (r > 200 && g < 80 && b > 200) magenta++
                    x += 2
                }
                y += 2
            }
            bitmap.recycle()
            magenta > 40
        }
        assertTrue("custom emoji image was not rendered (magenta=$magenta)", magenta > 40)
    }
}
