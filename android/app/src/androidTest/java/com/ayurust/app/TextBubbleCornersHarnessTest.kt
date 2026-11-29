package com.ayurust.app

import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.DpRect
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ayurust.app.debug.TextBubbleCornersHarnessActivity
import kotlin.math.abs
import kotlin.math.roundToInt
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Pixel check against a controlled black/white debug palette: the plain text
 * bubble corner must switch from background to fill, while the captioned media
 * bubble keeps its radius and its sampled areas stay inside the bubble.
 */
@RunWith(AndroidJUnit4::class)
class TextBubbleCornersHarnessTest {

    @get:Rule
    val compose = createAndroidComposeRule<TextBubbleCornersHarnessActivity>()

    @Test
    fun onlyPlainTextCornerChangesWhileMediaAndCentresStayStable() {
        val density = compose.activity.resources.displayMetrics.density
        val textBounds = bubbleBounds("Text corner probe")
        val mediaBounds = bubbleBounds("Media corner probe")
        val offsetDp = 4f
        val offset = (offsetDp * density).roundToInt()

        val textLeft = px(textBounds.left, density)
        val textTop = px(textBounds.top, density)
        val mediaLeft = px(mediaBounds.left, density)
        val mediaTop = px(mediaBounds.top, density)
        assertPointInsideBounds("text", textLeft + offset, textTop + offset, textBounds, density)
        assertPointInsideBounds("media", mediaLeft + offset, mediaTop + offset, mediaBounds, density)
        assertBubbleSized("text", textBounds, density)
        assertBubbleSized("media", mediaBounds, density)

        val off = capture()
        assertInsideImage("off text", off, textLeft + offset, textTop + offset)
        assertInsideImage("off media", off, mediaLeft + offset, mediaTop + offset)
        val offTextCorner = windowMean(off, textLeft + offset, textTop + offset)
        val offMediaCorner = windowMean(off, mediaLeft + offset, mediaTop + offset)
        val offTextCentre = centrePixel(off, textBounds, density)
        val offMediaCentre = centrePixel(off, mediaBounds, density)

        compose.activity.setLessRoundedTextBubblesEnabled(true)
        compose.waitForIdle()

        val on = capture()
        assertInsideImage("on text", on, textLeft + offset, textTop + offset)
        assertInsideImage("on media", on, mediaLeft + offset, mediaTop + offset)
        val onTextCorner = windowMean(on, textLeft + offset, textTop + offset)
        val onMediaCorner = windowMean(on, mediaLeft + offset, mediaTop + offset)
        val onTextCentre = centrePixel(on, textBounds, density)
        val onMediaCentre = centrePixel(on, mediaBounds, density)

        val textCornerContext = "px=${textLeft + offset},${textTop + offset} " +
            "off=${argb(offTextCorner)} on=${argb(onTextCorner)}"
        assertTrue(
            "off plain text corner must be the wallpaper background at $textCornerContext",
            luminance(offTextCorner) <= 60,
        )
        assertTrue(
            "on plain text corner must be the white bubble fill at $textCornerContext",
            luminance(onTextCorner) >= 200,
        )
        assertTrue(
            "plain text corner must switch background -> fill at $textCornerContext",
            luminance(onTextCorner) - luminance(offTextCorner) >= 150,
        )

        val mediaCornerContext = "px=${mediaLeft + offset},${mediaTop + offset} " +
            "off=${argb(offMediaCorner)} on=${argb(onMediaCorner)}"
        assertTrue(
            "off media corner must be the wallpaper background at radius 18 at $mediaCornerContext",
            luminance(offMediaCorner) <= 60,
        )
        assertTrue(
            "on media corner must stay the wallpaper background at radius 18 at $mediaCornerContext",
            luminance(onMediaCorner) <= 60,
        )
        assertTrue(
            "media corner radius must stay unchanged at $mediaCornerContext",
            colourDistance(offMediaCorner, onMediaCorner) <= 4,
        )

        val textCentreContext = "off=${argb(offTextCentre)} on=${argb(onTextCentre)}"
        assertTrue(
            "plain text bubble centre should stay stable at $textCentreContext",
            colourDistance(offTextCentre, onTextCentre) <= 4,
        )

        val mediaCentreContext = "off=${argb(offMediaCentre)} on=${argb(onMediaCentre)}"
        assertTrue(
            "media centre must be the green photo, not background, at $mediaCentreContext",
            greenDominant(offMediaCentre),
        )
        assertTrue(
            "on media centre must still be the green photo at $mediaCentreContext",
            greenDominant(onMediaCentre),
        )
        assertTrue(
            "media bubble centre should stay stable at $mediaCentreContext",
            colourDistance(offMediaCentre, onMediaCentre) <= 4,
        )
    }

    private fun bubbleBounds(text: String): DpRect =
        compose.onNode(hasText(text) and hasClickAction()).getUnclippedBoundsInRoot()

    private fun capture(): Bitmap = compose.onRoot().captureToImage().asAndroidBitmap()

    private fun px(value: androidx.compose.ui.unit.Dp, density: Float): Int =
        (value.value * density).roundToInt()

    private fun assertBubbleSized(name: String, bounds: DpRect, density: Float) {
        val width = px(bounds.right, density) - px(bounds.left, density)
        val height = px(bounds.bottom, density) - px(bounds.top, density)
        assertTrue(
            "$name bubble is too small: ${width}x${height}px bounds=$bounds density=$density",
            width >= (24f * density).roundToInt() && height >= (24f * density).roundToInt(),
        )
    }

    private fun assertPointInsideBounds(
        name: String,
        x: Int,
        y: Int,
        bounds: DpRect,
        density: Float,
    ) {
        val left = px(bounds.left, density)
        val top = px(bounds.top, density)
        val right = px(bounds.right, density)
        val bottom = px(bounds.bottom, density)
        assertTrue(
            "$name corner sample $x,$y outside bubble px=$left,$top-$right,$bottom",
            x in (left + 1) until right && y in (top + 1) until bottom,
        )
    }

    private fun assertInsideImage(name: String, image: Bitmap, x: Int, y: Int) {
        assertTrue(
            "$name sample $x,$y outside capture ${image.width}x${image.height}",
            x in 0 until image.width && y in 0 until image.height,
        )
    }

    private fun centrePixel(image: Bitmap, bounds: DpRect, density: Float): Int =
        image.getPixel(
            ((px(bounds.left, density) + px(bounds.right, density)) / 2),
            ((px(bounds.top, density) + px(bounds.bottom, density)) / 2),
        )

    private fun windowMean(image: Bitmap, centreX: Int, centreY: Int): Int {
        var red = 0
        var green = 0
        var blue = 0
        var count = 0
        for (dy in -1..1) {
            for (dx in -1..1) {
                val x = centreX + dx
                val y = centreY + dy
                assertInsideImage("window", image, x, y)
                val pixel = image.getPixel(x, y)
                red += pixel shr 16 and 0xFF
                green += pixel shr 8 and 0xFF
                blue += pixel and 0xFF
                count++
            }
        }
        return (0xFF shl 24) or ((red / count) shl 16) or ((green / count) shl 8) or (blue / count)
    }

    private fun luminance(colour: Int): Int {
        val red = colour shr 16 and 0xFF
        val green = colour shr 8 and 0xFF
        val blue = colour and 0xFF
        return (red + green + blue) / 3
    }

    private fun greenDominant(colour: Int): Boolean {
        val red = colour shr 16 and 0xFF
        val green = colour shr 8 and 0xFF
        val blue = colour and 0xFF
        return green > red + 20 && green > blue + 20
    }

    private fun colourDistance(first: Int, second: Int): Int {
        val red = abs((first shr 16 and 0xFF) - (second shr 16 and 0xFF))
        val green = abs((first shr 8 and 0xFF) - (second shr 8 and 0xFF))
        val blue = abs((first and 0xFF) - (second and 0xFF))
        return (red + green + blue) / 3
    }

    private fun argb(colour: Int): String =
        String.format("#%08X", colour)
}
