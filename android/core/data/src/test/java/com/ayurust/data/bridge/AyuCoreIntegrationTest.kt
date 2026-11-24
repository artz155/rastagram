package com.ayurust.data.bridge

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import uniffi.ayu_ffi.AyuCore
import uniffi.ayu_ffi.FfiChat
import uniffi.ayu_ffi.FfiChatKind
import uniffi.ayu_ffi.FfiGhostDecision
import uniffi.ayu_ffi.FfiGhostSettingsPatch
import java.nio.file.Files

/**
 * Host-side integration test for the actual UniFFI bindings and Rust core.
 *
 * Runs only when `AYU_FFI_DLL_DIR` points at a directory containing the host
 * `ayu_ffi.dll`/`libayu_ffi.so`:
 *
 * ```
 * cargo build -p ayu-ffi
 * $env:AYU_FFI_DLL_DIR="C:\ayurust-target\debug"
 * gradlew :core:data:testDebugUnitTest --tests "*AyuCoreIntegrationTest"
 * ```
 *
 * This proves the generated Kotlin/JNA bindings and the Rust schema work
 * together; Android packaging still has to be verified on a device.
 */
class AyuCoreIntegrationTest {

    private lateinit var directory: java.nio.file.Path
    private var core: AyuCore? = null

    @Before
    fun setUp() {
        val libraryDir = System.getenv("AYU_FFI_DLL_DIR")
        assumeTrue("AYU_FFI_DLL_DIR is not set", libraryDir != null)
        System.setProperty("jna.library.path", libraryDir)
        directory = Files.createTempDirectory("ayurust-ffi-test")
        core = AyuCore.open(directory.resolve("test.sqlite").toString())
    }

    @After
    fun tearDown() {
        core?.close()
        core = null
        if (::directory.isInitialized) {
            directory.toFile().deleteRecursively()
        }
    }

    @Test
    fun `dialogs and messages roundtrip through generated bindings`() {
        val core = core!!
        assertEquals("0.1.0", core.coreVersion())
        core.upsertChat(
            FfiChat(
                id = 42,
                kind = FfiChatKind.PRIVATE,
                title = "Alice",
                lastMessagePreview = "",
                lastMessageTs = 0,
                lastMessageId = 0,
                unreadCount = 0u,
                pinned = false,
                muted = false,
                archived = false,
                avatarColor = 0xFF3390ECu,
            ),
            updatedAt = 100,
        )
        val dialogs = core.listDialogs(archived = false, offset = 0u, limit = 10u)
        assertEquals(1, dialogs.size)
        assertEquals("Alice", dialogs.single().title)
        assertEquals(42L, core.chat(42)?.id)
        assertTrue(core.quickCheck())
    }

    @Test
    fun `ghost settings persist and the policy suppresses reads`() {
        val core = core!!
        val updated = core.updateGhostSettings(
            FfiGhostSettingsPatch(
                hideOnlineStatus = true,
                hideTyping = false,
                hideReadReceipts = true,
                hideStoryViews = false,
            ),
            nowUnixMs = 1_700_000_000_000,
        )
        assertTrue(updated.hideReadReceipts)
        val decision = core.ghostDecide(
            uniffi.ayu_ffi.FfiGhostAction.ReadHistory,
            1_700_000_000_001,
        )
        assertTrue(decision is FfiGhostDecision.Suppress)
        assertEquals(1, core.ghostAudit(10u).size)
    }

    @Test
    fun `plugin install survives reopen and grants are explicit`() {
        val packageFile = directory.resolve("demo.ayup").toFile()
        java.util.zip.ZipOutputStream(packageFile.outputStream()).use { zip ->
            zip.putNextEntry(java.util.zip.ZipEntry("manifest.json"))
            zip.write(
                """
                {
                  "id": "demo_plugin",
                  "name": "Demo plugin",
                  "version": "1.0.0",
                  "author": "test",
                  "description": "integration",
                  "runtime": "wasm",
                  "entry_point": "rust/plugin.wasm",
                  "api_version": 1,
                  "permissions": ["messages.read", "network"]
                }
                """.trimIndent().toByteArray(),
            )
            zip.closeEntry()
            zip.putNextEntry(java.util.zip.ZipEntry("rust/plugin.wasm"))
            zip.write(byteArrayOf(0, 97, 115, 109))
            zip.closeEntry()
        }

        var active = core!!
        val inspection = active.pluginInspect(packageFile.absolutePath)
        assertEquals("demo_plugin", inspection.id)
        assertEquals(2, inspection.permissions.size)

        val installed = active.pluginInstall(
            packageFile.absolutePath,
            approved = false,
            grants = listOf("messages.read", "network"),
        )
        assertEquals(2, installed.granted.size)
        assertTrue(!installed.enabled)

        active.pluginSetEnabled("demo_plugin", true)
        active.close()
        active = AyuCore.open(directory.resolve("test.sqlite").toString())
        core = active
        val persisted = active.plugins().single()
        assertTrue(persisted.enabled)
        assertEquals(listOf("demo_plugin"), active.plugins().map { it.id })
        active.pluginUninstall("demo_plugin")
        assertTrue(active.plugins().isEmpty())
    }
}
