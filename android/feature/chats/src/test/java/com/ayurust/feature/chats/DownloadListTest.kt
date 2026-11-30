package com.ayurust.feature.chats

import com.ayurust.data.model.MediaKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadListTest {

    private fun entry(
        messageId: Long,
        chatId: Long = 1L,
        status: DownloadStatus = DownloadStatus.RUNNING,
        startedAt: Long = messageId,
        finishedAt: Long? = null,
        title: String = "file $messageId",
    ) = DownloadEntry(
        chatId = chatId,
        messageId = messageId,
        title = title,
        kind = MediaKind.DOCUMENT,
        status = status,
        startedAt = startedAt,
        finishedAt = finishedAt,
    )

    @Test
    fun newEntryGoesToTheTop() {
        val list = DownloadList.upsert(listOf(entry(1)), entry(2))
        assertEquals(listOf(2L, 1L), list.map { it.messageId })
    }

    @Test
    fun sameMessageReplacesTheOldEntry() {
        val done = entry(1, status = DownloadStatus.DONE, finishedAt = 10)
        val list = DownloadList.upsert(listOf(done), entry(1))
        assertEquals(1, list.size)
        assertEquals(DownloadStatus.RUNNING, list.first().status)
    }

    @Test
    fun differentChatsDoNotCollide() {
        val list = DownloadList.upsert(listOf(entry(1, chatId = 1)), entry(1, chatId = 2))
        assertEquals(2, list.size)
    }

    @Test
    fun listIsCapped() {
        var list = emptyList<DownloadEntry>()
        repeat(DownloadList.MAX_ENTRIES + 7) { index ->
            list = DownloadList.upsert(list, entry(index.toLong()))
        }
        assertEquals(DownloadList.MAX_ENTRIES, list.size)
        assertEquals(DownloadList.MAX_ENTRIES + 6L, list.first().messageId)
    }

    @Test
    fun finishedMarksPathSizeAndTimestamp() {
        val list = DownloadList.updateStatus(
            listOf(entry(5)),
            chatId = 1L,
            messageId = 5L,
            status = DownloadStatus.DONE,
            path = "/cache/5.bin",
            sizeBytes = 4_096,
            now = 99L,
        )
        val updated = list.single()
        assertEquals(DownloadStatus.DONE, updated.status)
        assertEquals("/cache/5.bin", updated.path)
        assertEquals(4_096L, updated.sizeBytes)
        assertEquals(99L, updated.finishedAt)
    }

    @Test
    fun failureKeepsTheErrorAndNoPath() {
        val list = DownloadList.updateStatus(
            listOf(entry(5)),
            chatId = 1L,
            messageId = 5L,
            status = DownloadStatus.FAILED,
            error = "network",
            now = 7L,
        )
        val updated = list.single()
        assertEquals(DownloadStatus.FAILED, updated.status)
        assertEquals("network", updated.error)
        assertEquals(7L, updated.finishedAt)
    }

    @Test
    fun retryClearsThePreviousFinishedTimestamp() {
        val list = DownloadList.updateStatus(
            listOf(entry(5, status = DownloadStatus.FAILED, finishedAt = 7)),
            chatId = 1L,
            messageId = 5L,
            status = DownloadStatus.RUNNING,
            now = 9L,
        )
        assertEquals(null, list.single().finishedAt)
        assertEquals(DownloadStatus.RUNNING, list.single().status)
    }

    @Test
    fun updateOnlyTouchesTheRequestedMessage() {
        val list = DownloadList.updateStatus(
            listOf(entry(1), entry(2)),
            chatId = 1L,
            messageId = 2L,
            status = DownloadStatus.DONE,
            now = 3L,
        )
        assertEquals(DownloadStatus.RUNNING, list.first { it.messageId == 1L }.status)
        assertEquals(DownloadStatus.DONE, list.first { it.messageId == 2L }.status)
    }

    @Test
    fun clearFinishedKeepsActiveDownloads() {
        val list = DownloadList.clearFinished(
            listOf(
                entry(1, status = DownloadStatus.RUNNING),
                entry(2, status = DownloadStatus.DONE, finishedAt = 2),
                entry(3, status = DownloadStatus.FAILED, finishedAt = 3),
                entry(4, status = DownloadStatus.CANCELLED, finishedAt = 4),
            ),
        )
        assertEquals(listOf(1L), list.map { it.messageId })
    }

    @Test
    fun removeDropsOneEntry() {
        val list = DownloadList.remove(listOf(entry(1), entry(2)), 1L, 1L)
        assertEquals(listOf(2L), list.map { it.messageId })
    }

    @Test
    fun visiblePutsActiveFirstThenNewest() {
        val list = DownloadList.visible(
            listOf(
                entry(1, status = DownloadStatus.DONE, finishedAt = 100),
                entry(2, status = DownloadStatus.RUNNING, startedAt = 1),
                entry(3, status = DownloadStatus.DONE, finishedAt = 200),
                entry(4, status = DownloadStatus.RUNNING, startedAt = 2),
            ),
        )
        assertEquals(listOf(4L, 2L, 3L, 1L), list.map { it.messageId })
    }

    @Test
    fun activeCountCountsOnlyRunning() {
        val count = DownloadList.activeCount(
            listOf(
                entry(1, status = DownloadStatus.RUNNING),
                entry(2, status = DownloadStatus.DONE),
                entry(3, status = DownloadStatus.FAILED),
            ),
        )
        assertEquals(1, count)
    }

    @Test
    fun retryQueueIsPerChatAndOneShot() {
        DownloadRetryQueue.reset()
        try {
            DownloadRetryQueue.enqueue(1L, 10L)
            DownloadRetryQueue.enqueue(1L, 11L)
            DownloadRetryQueue.enqueue(2L, 20L)

            assertEquals(setOf(10L, 11L), DownloadRetryQueue.take(1L))
            assertTrue(DownloadRetryQueue.take(1L).isEmpty())
            assertEquals(setOf(20L), DownloadRetryQueue.take(2L))
        } finally {
            DownloadRetryQueue.reset()
        }
    }

    @Test
    fun emptyListBehaves() {
        assertTrue(DownloadList.visible(emptyList()).isEmpty())
        assertTrue(DownloadList.clearFinished(emptyList()).isEmpty())
        assertEquals(0, DownloadList.activeCount(emptyList()))
    }
}
