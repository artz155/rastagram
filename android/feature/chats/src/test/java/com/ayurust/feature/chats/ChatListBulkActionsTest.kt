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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Bulk actions of the real [ChatListViewModel]: calls run one by one, failed
 * rows stay in place, successful rows disappear (or move to the archive), and
 * a second tap while the batch is running is ignored.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ChatListBulkActionsTest {

    private val dispatcher = StandardTestDispatcher()
    private lateinit var cacheDir: File
    private val deleteCalls = mutableListOf<Long>()
    private val archiveCalls = mutableListOf<Pair<Long, Boolean>>()
    private var failingDeletes = emptySet<Long>()
    private var failingArchives = emptySet<Long>()
    private var chats = listOf(
        chat(1, ChatKind.PRIVATE),
        chat(2, ChatKind.SAVED_MESSAGES),
        chat(3, ChatKind.GROUP),
    )

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        cacheDir = createTempDirectory("chat-list-bulk-vm").toFile()
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
        cacheDir.deleteRecursively()
    }

    private fun chat(id: Long, kind: ChatKind, archived: Boolean = false) = Chat(
        id = id,
        kind = kind,
        title = "Chat $id",
        lastMessagePreview = "hi",
        lastMessageTs = 1_700_000_000 + id,
        unreadCount = 0,
        pinned = false,
        muted = false,
        archived = archived,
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
                "markLocallyRead" -> true
                "deleteChat" -> {
                    val id = args!![0] as Long
                    deleteCalls += id
                    if (id in failingDeletes) {
                        false
                    } else {
                        chats = chats.filterNot { it.id == id }
                        true
                    }
                }
                "telegramSetArchived" -> {
                    val id = args!![0] as Long
                    val archived = args[1] as Boolean
                    archiveCalls += id to archived
                    id !in failingArchives
                }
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

    private fun ChatRepository.has(id: Long): Boolean =
        state.value.chats.any { it.id == id }

    @Test
    fun deleteRemovesSuccessfulRowsOneByOneAndSkipsSavedMessages() = runTest(dispatcher) {
        val (vm, repository) = viewModel()
        val selected = repository.state.value.chats

        vm.deleteChats(selected)
        advanceUntilIdle()

        assertEquals(listOf(1L, 3L), deleteCalls)
        assertFalse(repository.has(1L))
        assertFalse(repository.has(3L))
        assertTrue("Saved Messages must survive", repository.has(2L))
        assertNull(vm.notice.value)
        assertFalse(vm.bulkInProgress.value)
    }

    @Test
    fun aFailedDeleteKeepsItsRowAndTheBatchContinues() = runTest(dispatcher) {
        failingDeletes = setOf(1L)
        val (vm, repository) = viewModel()

        vm.deleteChats(repository.state.value.chats)
        advanceUntilIdle()

        assertEquals(listOf(1L, 3L), deleteCalls)
        assertTrue("failed row stays for a retry", repository.has(1L))
        assertFalse(repository.has(3L))
        assertEquals("Could not delete 1 chat", vm.notice.value)
    }

    @Test
    fun pressingDeleteTwiceRunsTheBatchOnce() = runTest(dispatcher) {
        val (vm, repository) = viewModel()
        val selected = repository.state.value.chats

        vm.deleteChats(selected)
        vm.deleteChats(selected)
        advanceUntilIdle()

        assertEquals(listOf(1L, 3L), deleteCalls)
    }

    @Test
    fun theBusyFlagIsSetSynchronouslyAndClearedAfterTheBatch() = runTest(dispatcher) {
        val (vm, repository) = viewModel()

        vm.deleteChats(repository.state.value.chats)
        assertTrue(vm.bulkInProgress.value)
        advanceUntilIdle()
        assertFalse(vm.bulkInProgress.value)
    }

    @Test
    fun aSelectionOfOnlySavedMessagesSendsNoCall() = runTest(dispatcher) {
        val (vm, repository) = viewModel()
        val saved = repository.state.value.chats.first { it.kind == ChatKind.SAVED_MESSAGES }

        vm.deleteChats(listOf(saved))
        advanceUntilIdle()

        assertTrue(deleteCalls.isEmpty())
        assertFalse(vm.bulkInProgress.value)
        assertNull(vm.notice.value)
    }

    @Test
    fun archivingMovesAcceptedRowsOutOfTheMainList() = runTest(dispatcher) {
        val (vm, repository) = viewModel()
        val selected = repository.state.value.chats

        vm.archiveChats(selected, archived = true)
        advanceUntilIdle()

        assertEquals(listOf(1L to true, 3L to true), archiveCalls)
        val visible = vm.state.value.chats.map { it.id }
        assertFalse("accepted chat leaves the main list", 1L in visible)
        assertFalse(3L in visible)
        assertTrue("Saved Messages stays", 2L in visible)
        assertNull(vm.notice.value)
        assertFalse(vm.bulkInProgress.value)
    }

    @Test
    fun aFailedArchiveRollsBackOnlyThatRow() = runTest(dispatcher) {
        failingArchives = setOf(3L)
        val (vm, repository) = viewModel()

        vm.archiveChats(repository.state.value.chats, archived = true)
        advanceUntilIdle()

        assertEquals(listOf(1L to true, 3L to true), archiveCalls)
        val visible = vm.state.value.chats.map { it.id }
        assertFalse(1L in visible)
        assertTrue("failed chat returns to the main list", 3L in visible)
        assertEquals("Could not archive 1 chat", vm.notice.value)
    }

    @Test
    fun unarchivingSendsTheOppositeDirectionAndNamesItsFailures() = runTest(dispatcher) {
        chats = listOf(
            chat(4, ChatKind.CHANNEL, archived = true),
            chat(5, ChatKind.PRIVATE, archived = true),
        )
        failingArchives = setOf(5L)
        val (vm, repository) = viewModel()

        vm.archiveChats(repository.state.value.chats, archived = false)
        advanceUntilIdle()

        assertEquals(listOf(4L to false, 5L to false), archiveCalls)
        assertEquals("Could not unarchive 1 chat", vm.notice.value)
        val byId = vm.state.value.chats.associateBy { it.id }
        assertFalse("accepted unarchive clears the flag", byId.getValue(4L).archived)
        assertTrue("failed unarchive restores the flag", byId.getValue(5L).archived)
        assertFalse(vm.bulkInProgress.value)
    }

    @Test
    fun archivingTwiceWhileBusyRunsTheBatchOnce() = runTest(dispatcher) {
        val (vm, repository) = viewModel()
        val selected = repository.state.value.chats

        vm.archiveChats(selected, archived = true)
        vm.archiveChats(selected, archived = true)
        advanceUntilIdle()

        assertEquals(listOf(1L to true, 3L to true), archiveCalls)
    }
}
