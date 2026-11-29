package com.ayurust.feature.chats

import com.ayurust.data.bridge.AyuBridge
import com.ayurust.data.bridge.AyuBridgeProvider
import com.ayurust.data.model.Chat
import com.ayurust.data.model.ChatKind
import com.ayurust.data.repository.ChatRepository
import com.ayurust.data.repository.TelegramRepository
import java.io.File
import java.lang.reflect.Proxy
import kotlin.io.path.createTempDirectory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import uniffi.ayu_ffi.FfiDraft

/**
 * Drives the real [ChatListViewModel] against a fake bridge: cloud drafts are
 * merged into the row previews, local drafts win, and the last message of a
 * chat without a draft stays untouched.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ChatListViewModelDraftsTest {

    private val dispatcher = StandardTestDispatcher()
    private lateinit var cacheDir: File
    private var localDrafts = mapOf<Long, String>()
    private var serverDrafts = listOf<FfiDraft>()

    private val chats = listOf(chat(1L), chat(2L), chat(3L))

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        cacheDir = createTempDirectory("chat-list-drafts-vm").toFile()
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
        cacheDir.deleteRecursively()
    }

    private fun chat(id: Long) = Chat(
        id = id,
        kind = ChatKind.PRIVATE,
        title = "Chat $id",
        lastMessagePreview = "last $id",
        lastMessageTs = 1_700_000_000 + id,
        unreadCount = 0,
        pinned = false,
        muted = false,
        archived = false,
        avatarColor = 0,
    )

    private fun bridge(): AyuBridge {
        val handler = java.lang.reflect.InvocationHandler { proxy, method, args ->
            when (method.name) {
                "getVersion" -> "test"
                "listDialogs" -> chats
                "folders" -> emptyList<com.ayurust.data.model.Folder>()
                "getSetting" -> null
                "setSetting" -> Unit
                "draft" -> localDrafts[args!![0] as Long]
                "telegramDrafts" -> serverDrafts
                "toString" -> "FakeAyuBridge"
                "hashCode" -> System.identityHashCode(proxy)
                "equals" -> proxy === args?.getOrNull(0)
                else -> throw UnsupportedOperationException(method.name)
            }
        }
        return Proxy.newProxyInstance(
            AyuBridge::class.java.classLoader,
            arrayOf(AyuBridge::class.java),
            handler,
        ) as AyuBridge
    }

    private suspend fun viewModel(): ChatListViewModel {
        val provider = AyuBridgeProvider { bridge() }
        provider.initialize()
        val repository = ChatRepository(provider, dispatcher, pageSize = 20)
        val telegram = TelegramRepository(
            provider,
            File(cacheDir, "telegram.session"),
            dispatcher,
        )
        repository.refresh()
        return ChatListViewModel(repository, telegram, cacheDir)
    }

    @Test
    fun cloudDraftsBecomeRowPreviewsWithoutTouchingTheLastMessage() = runTest(dispatcher) {
        serverDrafts = listOf(
            FfiDraft(1L, "cloud draft"),
            FfiDraft(3L, "third cloud draft"),
        )

        val vm = viewModel()
        advanceUntilIdle()

        val state = vm.state.value
        assertEquals("cloud draft", state.drafts[1L])
        assertNull("a chat without any draft has no preview line", state.drafts[2L])
        assertEquals("third cloud draft", state.drafts[3L])
        // Only the preview line changes at render time; the stored last
        // messages remain exactly what the repository loaded.
        assertEquals("last 1", state.chats.first { it.id == 1L }.lastMessagePreview)
        assertEquals("last 3", state.chats.first { it.id == 3L }.lastMessagePreview)
    }

    @Test
    fun localDraftWinsAndRefreshPicksUpNewServerDrafts() = runTest(dispatcher) {
        localDrafts = mapOf(1L to "local draft")
        serverDrafts = listOf(FfiDraft(1L, "server draft"))

        val vm = viewModel()
        advanceUntilIdle()
        assertEquals("local draft", vm.state.value.drafts[1L])

        serverDrafts = listOf(FfiDraft(1L, "server draft"), FfiDraft(3L, "new cloud draft"))
        vm.refreshDrafts()
        advanceUntilIdle()

        assertEquals("local draft", vm.state.value.drafts[1L])
        assertEquals("new cloud draft", vm.state.value.drafts[3L])
    }
}
