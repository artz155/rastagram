package com.ayurust.feature.chats

import com.ayurust.data.model.MediaKind
import com.ayurust.data.model.MediaRef
import com.ayurust.data.model.Message
import com.ayurust.data.model.MessageStatus
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * Download/upload workflow of the anonymous forward: cache reuse, temporary
 * file cleanup, caption routing and honest refusals.
 */
class AnonymousForwarderTest {

    @get:Rule
    val temporary = TemporaryFolder()

    private val cacheDir: File get() = temporary.root

    private fun media(
        kind: MediaKind,
        mimeType: String = "image/jpeg",
        durationSecs: Int? = null,
        width: Int? = null,
        height: Int? = null,
    ) = MediaRef(
        id = "55",
        kind = kind,
        sizeBytes = 1024,
        mimeType = mimeType,
        width = width,
        height = height,
        durationSecs = durationSecs,
    )

    private fun message(
        id: Long = 1,
        text: String = "caption",
        media: MediaRef? = media(MediaKind.PHOTO),
        deleted: Boolean = false,
        groupedId: Long? = null,
    ) = Message(
        id = id,
        chatId = 10,
        senderId = 2,
        sentAt = 100,
        text = text,
        outgoing = false,
        status = MessageStatus.SENT,
        replyTo = null,
        media = media,
        deleted = deleted,
        groupedId = groupedId,
    )

    private class RecordingGateway(
        private val onDownload: ((String) -> Result<Long>)? = null,
        private val failUpload: Boolean = false,
    ) : AnonymousForwardGateway {

        val downloads = mutableListOf<String>()
        val calls = mutableListOf<String>()

        override suspend fun downloadMedia(
            chatId: Long,
            messageId: Long,
            path: String,
        ): Result<Long> {
            downloads += path
            return onDownload?.invoke(path)
                ?: Result.failure(IllegalStateException("download was not expected"))
        }

        private fun upload(call: String): Result<Unit> {
            if (failUpload) return Result.failure(IllegalStateException("upload failed"))
            calls += call
            return Result.success(Unit)
        }

        override suspend fun sendText(chatId: Long, text: String): Result<Unit> =
            upload("text:$chatId:$text")

        override suspend fun sendPhoto(
            chatId: Long,
            path: String,
            caption: String,
        ): Result<Unit> = upload("photo:$chatId:$caption")

        override suspend fun sendFile(
            chatId: Long,
            path: String,
            caption: String,
            isVideo: Boolean,
            durationSecs: Int,
            width: Int,
            height: Int,
            mimeType: String,
        ): Result<Unit> =
            upload("file:$chatId:video=$isVideo:caption=$caption:mime=$mimeType")

        override suspend fun sendVoice(
            chatId: Long,
            path: String,
            durationSecs: Int,
        ): Result<Unit> = upload("voice:$chatId:$durationSecs")

        override suspend fun sendVideoNote(
            chatId: Long,
            path: String,
            width: Int,
            height: Int,
            durationSecs: Int,
        ): Result<Unit> = upload("videoNote:$chatId:${width}x$height:$durationSecs")
    }

    private fun writesFile(path: String): Result<Long> {
        File(path).writeBytes(byteArrayOf(7, 8, 9))
        return Result.success(3L)
    }

    @Test
    fun cachedMediaIsUploadedWithoutDownloading() = runTest {
        val cached = cachedMediaFile(cacheDir, 10, message(), MediaKind.PHOTO)
        cached.parentFile!!.mkdirs()
        cached.writeBytes(byteArrayOf(1, 2, 3))

        val gateway = RecordingGateway()
        AnonymousForwarder(gateway, cacheDir, sourceChatId = 10)
            .forward(message(), toChatId = 20)

        assertTrue("cached media must not be downloaded again", gateway.downloads.isEmpty())
        assertEquals(listOf("photo:20:caption"), gateway.calls)
        assertTrue("the media cache entry must survive", cached.isFile)
    }

    @Test
    fun downloadedCopyIsDeletedAfterUpload() = runTest {
        val gateway = RecordingGateway(onDownload = ::writesFile)

        AnonymousForwarder(gateway, cacheDir, sourceChatId = 10)
            .forward(message(), toChatId = 20)

        assertEquals(1, gateway.downloads.size)
        assertFalse(File(gateway.downloads.single()).exists())
        assertEquals(listOf("photo:20:caption"), gateway.calls)
    }

    @Test
    fun downloadedCopyIsDeletedWhenUploadFails() = runTest {
        val gateway = RecordingGateway(onDownload = ::writesFile, failUpload = true)

        val error = runCatching {
            AnonymousForwarder(gateway, cacheDir, sourceChatId = 10)
                .forward(message(), toChatId = 20)
        }.exceptionOrNull()

        assertEquals("upload failed", error?.message)
        assertEquals(1, gateway.downloads.size)
        assertFalse(File(gateway.downloads.single()).exists())
    }

    @Test
    fun textOnlyIsSentWithoutDownloading() = runTest {
        val gateway = RecordingGateway()

        AnonymousForwarder(gateway, cacheDir, sourceChatId = 10)
            .forward(message(text = "hello", media = null), toChatId = 20)

        assertEquals(listOf("text:20:hello"), gateway.calls)
        assertTrue(gateway.downloads.isEmpty())
    }

    @Test
    fun photoTextBecomesTheCaption() = runTest {
        val gateway = RecordingGateway(onDownload = ::writesFile)

        AnonymousForwarder(gateway, cacheDir, sourceChatId = 10)
            .forward(message(text = "  hello  "), toChatId = 20)

        assertEquals(listOf("photo:20:hello"), gateway.calls)
    }

    @Test
    fun voiceTextFollowsTheMediaAsItsOwnMessage() = runTest {
        val gateway = RecordingGateway(onDownload = ::writesFile)
        val voice = message(
            text = "listen",
            media = media(MediaKind.VOICE, mimeType = "audio/ogg", durationSecs = 5),
        )

        AnonymousForwarder(gateway, cacheDir, sourceChatId = 10)
            .forward(voice, toChatId = 20)

        assertEquals(listOf("voice:20:5", "text:20:listen"), gateway.calls)
        assertFalse(File(gateway.downloads.single()).exists())
    }

    @Test
    fun videoNoteTextFollowsTheMediaAsItsOwnMessage() = runTest {
        val gateway = RecordingGateway(onDownload = ::writesFile)
        val note = message(
            text = "round",
            media = media(
                MediaKind.VIDEO_NOTE,
                mimeType = "video/mp4",
                durationSecs = 3,
                width = 240,
                height = 240,
            ),
        )

        AnonymousForwarder(gateway, cacheDir, sourceChatId = 10)
            .forward(note, toChatId = 20)

        assertEquals(listOf("videoNote:20:240x240:3", "text:20:round"), gateway.calls)
    }

    @Test
    fun videosGoThroughTheStreamingFileRoute() = runTest {
        val gateway = RecordingGateway(onDownload = ::writesFile)
        val video = message(
            text = "clip",
            media = media(
                MediaKind.VIDEO,
                mimeType = "video/mp4",
                durationSecs = 30,
                width = 640,
                height = 480,
            ),
        )

        AnonymousForwarder(gateway, cacheDir, sourceChatId = 10)
            .forward(video, toChatId = 20)

        assertEquals(
            listOf("file:20:video=true:caption=clip:mime=video/mp4"),
            gateway.calls,
        )
    }

    @Test
    fun documentsGoThroughThePlainFileRoute() = runTest {
        val gateway = RecordingGateway(onDownload = ::writesFile)
        val document = message(
            text = "",
            media = media(MediaKind.DOCUMENT, mimeType = "application/pdf"),
        )

        AnonymousForwarder(gateway, cacheDir, sourceChatId = 10)
            .forward(document, toChatId = 20)

        assertEquals(
            listOf("file:20:video=false:caption=:mime=application/pdf"),
            gateway.calls,
        )
    }

    @Test
    fun albumIsRefusedBeforeAnyNetworkWork() = runTest {
        val gateway = RecordingGateway(onDownload = ::writesFile)
        val albumItem = message(groupedId = 77L)

        val error = runCatching {
            AnonymousForwarder(gateway, cacheDir, sourceChatId = 10)
                .forward(albumItem, toChatId = 20)
        }.exceptionOrNull()

        assertTrue(error is IllegalArgumentException)
        assertTrue(gateway.downloads.isEmpty())
        assertTrue(gateway.calls.isEmpty())
    }
}
