package com.ayurust.feature.chats.stories

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StoryComposerLogicTest {

    @Test
    fun `image mime maps to a photo story`() {
        assertEquals(StoryKind.PHOTO, StoryComposerRules.kindFor("image/jpeg", "IMG_0001.JPG"))
        assertEquals(StoryKind.PHOTO, StoryComposerRules.kindFor("image/png; charset=binary", null))
    }

    @Test
    fun `video mime maps to a video story`() {
        assertEquals(StoryKind.VIDEO, StoryComposerRules.kindFor("video/mp4", "clip.mp4"))
        assertEquals(StoryKind.VIDEO, StoryComposerRules.kindFor("video/quicktime", "clip"))
    }

    @Test
    fun `extension is the fallback when the provider has no mime`() {
        assertEquals(StoryKind.PHOTO, StoryComposerRules.kindFor(null, "photo.HEIC"))
        assertEquals(StoryKind.VIDEO, StoryComposerRules.kindFor(null, "clip.MOV"))
        assertNull(StoryComposerRules.kindFor(null, "notes.txt"))
        assertNull(StoryComposerRules.kindFor("application/octet-stream", "archive.zip"))
    }

    @Test
    fun `file size limit is inclusive and rejects empty files`() {
        assertEquals(
            StoryFileError.TOO_LARGE,
            StoryComposerRules.fileError("clip.mp4", "video/mp4", StoryComposerRules.MAX_FILE_BYTES + 1),
        )
        assertNull(
            StoryComposerRules.fileError("clip.mp4", "video/mp4", StoryComposerRules.MAX_FILE_BYTES),
        )
        assertEquals(
            StoryFileError.EMPTY_FILE,
            StoryComposerRules.fileError("photo.jpg", "image/jpeg", 0L),
        )
        // Providers may not expose a size; Rust measures the copied file.
        assertNull(StoryComposerRules.fileError("photo.jpg", "image/jpeg", null))
    }

    @Test
    fun `unsupported type is reported before the size`() {
        assertEquals(
            StoryFileError.UNSUPPORTED_TYPE,
            StoryComposerRules.fileError("notes.txt", "text/plain", 10L),
        )
    }

    @Test
    fun `caption limit counts code points, not UTF-16 units`() {
        val emoji = "😀"
        val allowed = emoji.repeat(StoryComposerRules.MAX_CAPTION_CODE_POINTS)
        assertEquals(StoryComposerRules.MAX_CAPTION_CODE_POINTS, StoryComposerRules.captionLength(allowed))
        assertNull(StoryComposerRules.captionError(allowed))

        val tooLong = emoji.repeat(StoryComposerRules.MAX_CAPTION_CODE_POINTS + 1)
        assertEquals(
            StoryCaptionError.TOO_LONG,
            StoryComposerRules.captionError(tooLong),
        )
    }

    @Test
    fun `caption limit trims surrounding whitespace like Rust`() {
        val padded = "  " + "a".repeat(StoryComposerRules.MAX_CAPTION_CODE_POINTS) + " \n"
        assertNull(StoryComposerRules.captionError(padded))
    }

    @Test
    fun `publish is enabled only for a valid file and caption`() {
        assertTrue(
            StoryComposerRules.canPublish("photo.jpg", "image/jpeg", 1024L, "hello"),
        )
        assertFalse(
            StoryComposerRules.canPublish("photo.jpg", "image/jpeg", 1024L, "a".repeat(201)),
        )
        assertFalse(
            StoryComposerRules.canPublish(
                "clip.mp4",
                "video/mp4",
                StoryComposerRules.MAX_FILE_BYTES + 1,
                "",
            ),
        )
        assertFalse(StoryComposerRules.canPublish("notes.txt", "text/plain", 1L, ""))
    }

    @Test
    fun `privacy maps to the FFI wire value`() {
        assertEquals("everyone", StoryComposerRules.privacyWire(StoryPrivacy.EVERYONE))
        assertEquals("contacts", StoryComposerRules.privacyWire(StoryPrivacy.CONTACTS))
        assertEquals("photo", StoryKind.PHOTO.wire)
        assertEquals("video", StoryKind.VIDEO.wire)
    }

    @Test
    fun `cache extension follows the picked mime type`() {
        assertEquals("png", StoryComposerRules.fileExtension("image/png", StoryKind.PHOTO))
        assertEquals("heic", StoryComposerRules.fileExtension("image/heic", StoryKind.PHOTO))
        assertEquals("jpg", StoryComposerRules.fileExtension(null, StoryKind.PHOTO))
        assertEquals("mov", StoryComposerRules.fileExtension("video/quicktime", StoryKind.VIDEO))
        assertEquals("webm", StoryComposerRules.fileExtension("video/webm", StoryKind.VIDEO))
        assertEquals("mp4", StoryComposerRules.fileExtension("video/mp4", StoryKind.VIDEO))
    }

    @Test
    fun `display name keeps only the last path segment`() {
        assertEquals("photo.jpg", StoryComposerRules.displayName("/tmp/pick/photo.jpg"))
        assertEquals("clip.mp4", StoryComposerRules.displayName("C:\\pick\\clip.mp4"))
        assertEquals("story", StoryComposerRules.displayName("   "))
        assertEquals("story", StoryComposerRules.displayName(null))
    }
}
