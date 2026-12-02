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
import uniffi.ayu_ffi.FfiMessage
import uniffi.ayu_ffi.FfiMessageStatus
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
                folderIds = emptyList(),
                lastMessageMediaKind = null,
            ),
            updatedAt = 100,
        )
        val dialogs = core.listDialogs(archived = false, offset = 0u, limit = 10u)
        assertEquals(1, dialogs.size)
        assertEquals("Alice", dialogs.single().title)
        assertEquals(42L, core.chat(42)?.id)
        assertTrue(core.quickCheck())
        core.insertMessage(
            FfiMessage(
                id = 100,
                chatId = 42,
                senderId = 7,
                sentAt = 100,
                text = "a searchable needle",
                outgoing = false,
                status = FfiMessageStatus.SENT,
                replyTo = null,
                media = null,
                deleted = false,
                edited = false,
                reactions = emptyList(),
                poll = null,
                groupedId = null,
                markup = emptyList(),
                entities = emptyList(),
                replyKeyboard = null,
                forwardFromName = null,
                forwardFromId = null,
                senderName = null,
                anonymousAdmin = false,
                webTitle = null,
                webDescription = null,
                webUrl = null,
                webSite = null,
                contact = null,
                dice = null,
                location = null,
            ),
        )
        val hits = core.searchMessages("needle", 10u)
        assertEquals(1, hits.size)
        assertEquals("Alice", hits.single().chatTitle)
        assertEquals(100L, hits.single().messageId)
        core.setDraft(42, "half-written")
        assertEquals("half-written", core.draft(42))
        core.setDraft(42, "")
        assertEquals(null, core.draft(42))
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
                markReadAfterSend = false,
            ),
            nowUnixMs = 1_700_000_000_000,
        )
        assertTrue(updated.hideReadReceipts)
        val receipt = core.updateGhostSettings(
            FfiGhostSettingsPatch(
                hideOnlineStatus = null,
                hideTyping = null,
                hideReadReceipts = null,
                hideStoryViews = null,
                markReadAfterSend = true,
            ),
            nowUnixMs = 1_700_000_000_002,
        )
        assertTrue(receipt.markReadAfterSend)
        // The new switch is a patch field, not a reset of the other flags.
        assertTrue(receipt.hideReadReceipts)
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
            zip.write(
                """
                (module
                  (memory (export "memory") 1)
                  (global ${'$'}next (mut i32) (i32.const 1024))
                  (func ${'$'}ayu_alloc (export "ayu_alloc") (param ${'$'}len i32) (result i32)
                    (local ${'$'}ptr i32)
                    (local.set ${'$'}ptr (global.get ${'$'}next))
                    (global.set ${'$'}next (i32.add (global.get ${'$'}next) (local.get ${'$'}len)))
                    (local.get ${'$'}ptr))
                  (func (export "ayu_handle") (param ${'$'}ptr i32) (param ${'$'}len i32) (result i64)
                    (local ${'$'}out i32)
                    (local.set ${'$'}out (call ${'$'}ayu_alloc (i32.const 2)))
                    (i32.store8 (local.get ${'$'}out) (i32.const 123))
                    (i32.store8 (i32.add (local.get ${'$'}out) (i32.const 1)) (i32.const 125))
                    (i64.or
                      (i64.shl (i64.extend_i32_u (local.get ${'$'}out)) (i64.const 32))
                      (i64.extend_i32_u (i32.const 2)))))
                """.trimIndent().toByteArray(),
            )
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

        // Re-importing the same id updates in place instead of failing.
        val updated = active.pluginInstall(
            packageFile.absolutePath,
            approved = true,
            grants = listOf("messages.read", "network"),
        )
        assertEquals("demo_plugin", updated.id)
        assertEquals("approved", updated.trust)

        active.pluginSetEnabled("demo_plugin", true)
        assertEquals("{}", active.pluginRun("demo_plugin", "{}"))
        active.close()
        active = AyuCore.open(directory.resolve("test.sqlite").toString())
        core = active
        val persisted = active.plugins().single()
        assertTrue(persisted.enabled)
        assertEquals(listOf("demo_plugin"), active.plugins().map { it.id })
        active.pluginUninstall("demo_plugin")
        assertTrue(active.plugins().isEmpty())
    }
    @Test
    fun `elyx archive metadata imports as a python plugin`() {
        val file = directory.resolve("demo.elyx").toFile()
        java.util.zip.ZipOutputStream(file.outputStream()).use { zip ->
            zip.putNextEntry(java.util.zip.ZipEntry("refmap.yml"))
            zip.write("metainfo: plugin/meta.yml\nmain: plugin/main.py\n".toByteArray())
            zip.closeEntry()
            zip.putNextEntry(java.util.zip.ZipEntry("plugin/meta.yml"))
            zip.write(
                "id: elyx_demo\nname: Elyx Demo\nversion: \"1.1.0\"\nauthor: test\n".toByteArray(),
            )
            zip.closeEntry()
            zip.putNextEntry(java.util.zip.ZipEntry("plugin/main.py"))
            zip.write("class Demo:\n    pass\n".toByteArray())
            zip.closeEntry()
        }
        val inspection = core!!.pluginInspect(file.absolutePath)
        assertEquals("elyx_demo", inspection.id)
        assertEquals("python", inspection.runtime)
        assertTrue(inspection.permissions.isEmpty())
        assertTrue(inspection.entrySource?.contains("class Demo") == true)
        val installed = core!!.pluginInstall(file.absolutePath, approved = true, grants = emptyList())
        assertEquals("elyx_demo", installed.id)
        assertEquals("python", installed.runtime)
        core!!.pluginUninstall("elyx_demo")
    }
}
