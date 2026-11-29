package com.ayurust.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Offline contract of the avatar picker validation: extension, size and name
 * limits are checked before the file is copied or uploaded.
 */
class AvatarPhotoRulesTest {

    @Test
    fun jpegPngAndWebpAreAccepted() {
        assertNull(AvatarPhotoRules.error("photo.jpg", "image/jpeg", 1_024L))
        assertNull(AvatarPhotoRules.error("photo.jpeg", "image/jpeg", 1_024L))
        assertNull(AvatarPhotoRules.error("photo.png", "image/png", 1_024L))
        assertNull(AvatarPhotoRules.error("photo.webp", "image/webp", 1_024L))
    }

    @Test
    fun extensionCheckIsCaseInsensitive() {
        assertNull(AvatarPhotoRules.error("PHOTO.JPG", null, 1_024L))
        assertNull(AvatarPhotoRules.error("photo.WebP", null, 1_024L))
    }

    @Test
    fun unsupportedExtensionsAreRejectedEvenWithAnImageMime() {
        assertEquals(
            AvatarPhotoError.UNSUPPORTED_TYPE,
            AvatarPhotoRules.error("animation.gif", "image/gif", 1_024L),
        )
        assertEquals(
            AvatarPhotoError.UNSUPPORTED_TYPE,
            AvatarPhotoRules.error("photo.heic", "image/heic", 1_024L),
        )
    }

    @Test
    fun nameWithoutExtensionFallsBackToThePickerMimeType() {
        assertNull(AvatarPhotoRules.error("image", "image/png", 1_024L))
        assertEquals(
            AvatarPhotoError.UNSUPPORTED_TYPE,
            AvatarPhotoRules.error("image", "application/octet-stream", 1_024L),
        )
        assertEquals(
            AvatarPhotoError.UNSUPPORTED_TYPE,
            AvatarPhotoRules.error("image", null, 1_024L),
        )
    }

    @Test
    fun blankNameIsRejected() {
        assertEquals(
            AvatarPhotoError.INVALID_NAME,
            AvatarPhotoRules.error("   ", "image/jpeg", 1_024L),
        )
        assertEquals(
            AvatarPhotoError.INVALID_NAME,
            AvatarPhotoRules.error(null, "image/jpeg", 1_024L),
        )
    }

    @Test
    fun emptyFileIsRejected() {
        assertEquals(
            AvatarPhotoError.EMPTY_FILE,
            AvatarPhotoRules.error("photo.jpg", "image/jpeg", 0L),
        )
    }

    @Test
    fun filesAboveTenMegabytesAreRejectedAndTheBoundaryIsAccepted() {
        assertEquals(
            AvatarPhotoError.TOO_LARGE,
            AvatarPhotoRules.error("photo.jpg", "image/jpeg", AvatarPhotoRules.MAX_FILE_BYTES + 1),
        )
        assertNull(
            AvatarPhotoRules.error("photo.jpg", "image/jpeg", AvatarPhotoRules.MAX_FILE_BYTES),
        )
    }

    @Test
    fun unknownSizeIsLeftToTheCoreCheck() {
        assertNull(AvatarPhotoRules.error("photo.jpg", "image/jpeg", null))
        assertTrue(AvatarPhotoRules.isAccepted("photo.jpg", "image/jpeg", null))
    }

    @Test
    fun displayNameStripsDirectories() {
        assertEquals("photo.png", AvatarPhotoRules.displayName("C:\\pics\\photo.png"))
        assertEquals("photo.png", AvatarPhotoRules.displayName("/sdcard/pics/photo.png"))
        assertEquals("photo.png", AvatarPhotoRules.displayName("  photo.png  "))
        assertEquals("", AvatarPhotoRules.displayName(null))
    }

    @Test
    fun uploadExtensionIsCanonical() {
        assertEquals("jpg", AvatarPhotoRules.uploadExtension("photo.JPEG", null))
        assertEquals("png", AvatarPhotoRules.uploadExtension("photo.png", null))
        assertEquals("webp", AvatarPhotoRules.uploadExtension("photo.webp", null))
        assertEquals("jpg", AvatarPhotoRules.uploadExtension("photo", "image/jpeg"))
        assertNull(AvatarPhotoRules.uploadExtension("photo.gif", "image/gif"))
        assertNull(AvatarPhotoRules.uploadExtension("photo", null))
    }

    @Test
    fun pathLookingNameIsStillValidatedByItsLastSegment() {
        assertEquals(
            AvatarPhotoError.UNSUPPORTED_TYPE,
            AvatarPhotoRules.error("C:\\pics\\clip.gif", null, 1_024L),
        )
        assertFalse(AvatarPhotoRules.isAccepted("C:\\pics\\clip.gif", "image/gif", 1_024L))
    }
}
