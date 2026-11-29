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
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Drives the real [ChatListViewModel] against a fake bridge: the badge moves
 * before the server answer and is restored when the answer is a failure or the
 * call reports "not sent".
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ChatListViewModelMarkUnreadTest {

    private val dispatcher = StandardTestDispatcher()
    private lateinit var cacheDir: File
    private val calls = mutableListOf<Pair<Long, Boolean>>()
    private var serverFails = false
    private var serverAccepts = true
    private var chats = listOf(
        chat(1, ChatKind.PRIVATE, unread = 0),
        chat(2, ChatKind.SAVED_MESSAGES, unread = 0),
        chat(3, ChatKind.GROUP, unread = 4),
    )

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        cacheDir = createTempDirectory("chat-list-unread-vm").toFile()
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
        cacheDir.deleteRecursively()
    }

    private fun chat(id: Long, kind: ChatKind, unread: Int) = Chat(
        id = id,
        kind = kind,
        title = "Chat $id",
        lastMessagePreview = "hi",
        lastMessageTs = 1_700_000_000 + id,
        unreadCount = unread,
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
                "draft" -> null
                "telegramSetDialogUnread" -> {
                    calls += (args!![0] as Long) to (args[1] as Boolean)
                    if (serverFails) error("network") else serverAccepts
                }
                "markLocallyRead" -> true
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

    private suspend fun viewModel(): Pair<ChatListViewModel, ChatRepository> {
        val provider = AyuBridgeProvider { bridge() }
        provider.initialize()
        val repository = ChatRepository(provider, dispatcher, pageSize = 20)
        val telegram = TelegramRepository(
            provider,
            File(cacheDir, "telegram.session"),
            dispatcher,
        )
        repository.refresh()
        return ChatListViewModel(repository, telegram, cacheDir) to repository
    }

    private fun ChatRepository.unreadOf(id: Long): Int =
        state.value.chats.first { it.id == id }.unreadCount

    @Test
    fun theBadgeMovesBeforeTheServerAnswersAndStaysOnSuccess() = runTest(dispatcher) {
        val (vm, repository) = viewModel()
        val target = repository.state.value.chats.first { it.id == 1L }

        vm.markUnread(target)

        // The optimistic update happens synchronously; the network call is
        // still queued on the test dispatcher.
        assertEquals(1, repository.unreadOf(1))
        advanceUntilIdle()
        assertEquals(1, repository.unreadOf(1))
        assertEquals(listOf(1L to true), calls)
        assertEquals("Chat marked as unread", vm.notice.value)
    }

    @Test
    fun aRejectedRequestRestoresTheOldBadge() = runTest(dispatcher) {
        serverFails = true
        val (vm, repository) = viewModel()
        val target = repository.state.value.chats.first { it.id == 1L }

        vm.markUnread(target)

        assertEquals(1, repository.unreadOf(1))
        advanceUntilIdle()
        assertEquals(0, repository.unreadOf(1))
        assertEquals("Could not mark the chat as unread", vm.notice.value)
    }

    @Test
    fun aSkippedCallAlsoRestoresTheBadge() = runTest(dispatcher) {
        // Bridges without Telegram configure the default method to return
        // false; the badge must not claim a change the server never got.
        serverAccepts = false
        val (vm, repository) = viewModel()

        vm.markUnread(repository.state.value.chats.first { it.id == 1L })

        advanceUntilIdle()
        assertEquals(0, repository.unreadOf(1))
        assertEquals("Could not mark the chat as unread", vm.notice.value)
    }

    @Test
    fun savedMessagesAndRowsThatAreAlreadyUnreadAreIgnored() = runTest(dispatcher) {
        val (vm, repository) = viewModel()

        vm.markUnread(repository.state.value.chats.first { it.kind == ChatKind.SAVED_MESSAGES })
        vm.markUnread(repository.state.value.chats.first { it.id == 3L })

        advanceUntilIdle()
        assertTrue("no server call for blocked rows", calls.isEmpty())
        assertEquals(0, repository.unreadOf(2))
        assertEquals(4, repository.unreadOf(3))
        assertNull(vm.notice.value)
    }

    @Test
    fun openingTheChatClearsTheServerFlag() = runTest(dispatcher) {
        val (vm, repository) = viewModel()
        val target = repository.state.value.chats.first { it.id == 1L }
        vm.markUnread(target)
        advanceUntilIdle()

        // `readHistory` does not clear `unread_mark`, so opening the dialog has
        // to send the explicit clear or the badge comes back on the next sync.
        vm.onChatOpened(target.copy(unreadCount = 1))

        advanceUntilIdle()
        assertEquals(listOf(1L to true, 1L to false), calls)
    }
}
