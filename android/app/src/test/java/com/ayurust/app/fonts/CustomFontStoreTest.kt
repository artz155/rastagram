package com.ayurust.app.fonts

import java.io.File
import java.io.RandomAccessFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CustomFontStoreTest {

    @get:Rule
    val temp = TemporaryFolder()

    private fun bytes(vararg head: Int): ByteArray = ByteArray(head.size) { head[it].toByte() }

    private val ttMagic = bytes(0x00, 0x01, 0x00, 0x00)
    private val trueType = bytes(0x74, 0x72, 0x75, 0x65) // "true"
    private val otto = bytes(0x4F, 0x54, 0x54, 0x4F) // "OTTO"
    private val collection = bytes(0x74, 0x74, 0x63, 0x66) // "ttcf"

    @Test
    fun `accepts every supported signature`() {
        assertTrue(CustomFontStore.hasSupportedSignature(ttMagic))
        assertTrue(CustomFontStore.hasSupportedSignature(trueType))
        assertTrue(CustomFontStore.hasSupportedSignature(otto))
        assertTrue(CustomFontStore.hasSupportedSignature(collection))
    }

    @Test
    fun `rejects unknown and truncated headers`() {
        assertFalse(CustomFontStore.hasSupportedSignature(ByteArray(0)))
        assertFalse(CustomFontStore.hasSupportedSignature(bytes(0x00, 0x01, 0x00)))
        assertFalse(CustomFontStore.hasSupportedSignature(bytes(0x50, 0x4B, 0x03, 0x04)))
        assertFalse(CustomFontStore.hasSupportedSignature(bytes(0x00, 0x00, 0x00, 0x00)))
        assertFalse(CustomFontStore.hasSupportedSignature("woff".toByteArray()))
    }

    @Test
    fun `extension check is case insensitive and ignores directories`() {
        assertTrue(CustomFontStore.hasSupportedExtension("font.ttf"))
        assertTrue(CustomFontStore.hasSupportedExtension("Font.OTF"))
        assertTrue(CustomFontStore.hasSupportedExtension("content://x/My Font.otf"))
        assertTrue(CustomFontStore.hasSupportedExtension("C:\\fonts\\My Font.TTF"))
        assertFalse(CustomFontStore.hasSupportedExtension("font.ttc"))
        assertFalse(CustomFontStore.hasSupportedExtension("font.woff"))
        assertFalse(CustomFontStore.hasSupportedExtension("font"))
        assertFalse(CustomFontStore.hasSupportedExtension(".ttf"))
        assertFalse(CustomFontStore.hasSupportedExtension("font.ttf.bak"))
        assertFalse(CustomFontStore.hasSupportedExtension(null))
    }

    @Test
    fun `acceptance requires a signature and a matching extension`() {
        assertTrue(CustomFontStore.isAcceptableFont(ttMagic, "font.ttf"))
        assertTrue(CustomFontStore.isAcceptableFont(otto, "font.otf"))
        // A provider may hide the name entirely; the signature still decides.
        assertTrue(CustomFontStore.isAcceptableFont(trueType, null))
        assertTrue(CustomFontStore.isAcceptableFont(collection, " "))
        // A misleading name is rejected even with a good header.
        assertFalse(CustomFontStore.isAcceptableFont(ttMagic, "font.apk"))
        assertFalse(CustomFontStore.isAcceptableFont(bytes(0x50, 0x4B, 0x03, 0x04), "font.ttf"))
    }

    @Test
    fun `size limit is checked against 20 MiB`() {
        assertFalse(CustomFontStore.isSizeAllowed(0))
        assertFalse(CustomFontStore.isSizeAllowed(-1))
        assertTrue(CustomFontStore.isSizeAllowed(1))
        assertTrue(CustomFontStore.isSizeAllowed(CustomFontStore.MAX_BYTES))
        assertFalse(CustomFontStore.isSizeAllowed(CustomFontStore.MAX_BYTES + 1))
        assertEquals(20L * 1024 * 1024, CustomFontStore.MAX_BYTES)
    }

    @Test
    fun `only canonical paths inside the private fonts folder are accepted`() {
        val filesDir = temp.newFolder("files")
        val fonts = File(filesDir, CustomFontStore.DIR).apply { mkdirs() }
        val inside = File(fonts, CustomFontStore.FILE_NAME).apply { writeBytes(ttMagic) }

        assertTrue(CustomFontStore.isPathInsideFontsDir(filesDir, inside.path))
        assertTrue(CustomFontStore.isPathInsideFontsDir(filesDir, inside.canonicalPath))

        assertFalse(
            CustomFontStore.isPathInsideFontsDir(
                filesDir,
                File(filesDir, "secrets/app.ttf").path,
            ),
        )
        assertFalse(
            CustomFontStore.isPathInsideFontsDir(
                filesDir,
                File(filesDir, "fonts-evil/app.ttf").path,
            ),
        )
        assertFalse(
            CustomFontStore.isPathInsideFontsDir(
                filesDir,
                File(fonts, "../outside.ttf").path,
            ),
        )
        assertFalse(CustomFontStore.isPathInsideFontsDir(filesDir, fonts.path))
        assertFalse(CustomFontStore.isPathInsideFontsDir(filesDir, null))
        assertFalse(CustomFontStore.isPathInsideFontsDir(filesDir, ""))
    }

    @Test
    fun `usable font must exist inside fonts and fit the limit`() {
        val filesDir = temp.newFolder("files")
        val fonts = File(filesDir, CustomFontStore.DIR).apply { mkdirs() }
        val inside = File(fonts, CustomFontStore.FILE_NAME).apply { writeBytes(ttMagic + ByteArray(8)) }
        val outside = temp.newFile("outside.ttf").apply { writeBytes(ttMagic) }

        assertTrue(CustomFontStore.isUsableFont(filesDir, inside.path))
        assertFalse(CustomFontStore.isUsableFont(filesDir, outside.path))
        assertFalse(CustomFontStore.isUsableFont(filesDir, File(fonts, "missing.ttf").path))
        assertFalse(CustomFontStore.isUsableFont(filesDir, null))

        val huge = File(fonts, "huge.ttf")
        RandomAccessFile(huge, "rw").use { it.setLength(CustomFontStore.MAX_BYTES + 1) }
        assertFalse(CustomFontStore.isUsableFont(filesDir, huge.path))
    }

    @Test
    fun `display name drops directories and control characters`() {
        assertEquals("My Font.ttf", CustomFontStore.displayNameFor("My Font.ttf", "app.ttf"))
        assertEquals("My Font.otf", CustomFontStore.displayNameFor("/sdcard/My Font.otf", "app.ttf"))
        assertEquals(
            "My Font.ttf",
            CustomFontStore.displayNameFor("C:\\fonts\\My Font.ttf", "app.ttf"),
        )
        assertEquals("Font.ttf", CustomFontStore.displayNameFor("Fo\u0000nt.ttf", "app.ttf"))
        assertEquals("app.ttf", CustomFontStore.displayNameFor("   ", "app.ttf"))
        assertEquals("app.ttf", CustomFontStore.displayNameFor(null, "app.ttf"))
        assertEquals(80, CustomFontStore.displayNameFor("f".repeat(200), "app.ttf").length)
    }
}
