package com.ayurust.app.security

import org.junit.Assert.assertEquals
import org.junit.Test

/** The SAF display name only selects a parser; it never becomes a path. */
class SafPluginFilesTest {

    @Test
    fun acceptedExtensionsAreLowercased() {
        assertEquals("ayup", SafPluginFiles.extensionFor("Demo.AYUP"))
        assertEquals("py", SafPluginFiles.extensionFor("plugin.PY"))
        assertEquals("plugin", SafPluginFiles.extensionFor("p.plugin"))
        assertEquals("elyx", SafPluginFiles.extensionFor("x.elyx"))
        assertEquals("eaf", SafPluginFiles.extensionFor("x.eaf"))
    }

    @Test
    fun compoundArchivesKeepTheirWholeSuffix() {
        assertEquals("elyx.zip", SafPluginFiles.extensionFor("Demo.ELYX.ZIP"))
        assertEquals("eaf.zip", SafPluginFiles.extensionFor("demo.eaf.zip"))
    }

    @Test
    fun unknownOrMissingNamesFallBackToAyup() {
        assertEquals("ayup", SafPluginFiles.extensionFor(null))
        assertEquals("ayup", SafPluginFiles.extensionFor(""))
        assertEquals("ayup", SafPluginFiles.extensionFor("no-extension"))
        assertEquals("ayup", SafPluginFiles.extensionFor("script.sh"))
        assertEquals("ayup", SafPluginFiles.extensionFor("../../etc/passwd"))
    }

    @Test
    fun incomingNameNeverUsesTheProviderPath() {
        val name = SafPluginFiles.incomingName("../../evil.py", 42L)
        assertEquals("incoming-42.py", name)
        assertEquals("incoming-42.ayup", SafPluginFiles.incomingName(null, 42L))
    }
}
