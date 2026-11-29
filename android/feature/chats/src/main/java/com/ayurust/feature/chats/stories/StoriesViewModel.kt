package com.ayurust.feature.chats.stories

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.ayurust.data.model.MediaKind
import com.ayurust.data.model.Story
import com.ayurust.data.model.StoryPeer
import com.ayurust.data.repository.StoriesGateway
import com.ayurust.data.repository.TelegramRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Downloaded story media: the viewer needs the path and whether to use a player. */
data class StoryMedia(
    val path: String,
    val isVideo: Boolean,
    val mimeType: String,
)

data class StoriesUiState(
    val peers: List<StoryPeer> = emptyList(),
    val loading: Boolean = true,
    val error: String? = null,
    /** Peer whose stories are open in the viewer, `null` when closed. */
    val activePeerId: Long? = null,
    /** Index inside the active peer's story list. */
    val index: Int = 0,
    /** Downloaded media keyed by [storyKey]. */
    val media: Map<String, StoryMedia> = emptyMap(),
    /** Story currently downloading, shown as a spinner instead of media. */
    val loadingStory: String? = null,
    /** Download failure for the current story. */
    val storyError: String? = null,
    /** Read-receipt result for the story on screen; see [StoryReadTracker]. */
    val readStatus: StoryReadStatus = StoryReadStatus.IDLE,
    /** A story is being uploaded right now. */
    val addingStory: Boolean = false,
    val addError: String? = null,
    /** Server id of the last story published from the composer. */
    val addedStoryId: Long? = null,
    /** Failure of the last story reaction, shown inside the viewer. */
    val reactionError: String? = null,
    /** Draft of the reply composer, bound to the story on screen. */
    val replyDraft: String = "",
    /** A reply for the current story is in flight. */
    val sendingReply: Boolean = false,
    /** Failure of the last reply attempt, shown next to the composer. */
    val replyError: String? = null,
    /** Successful replies; the viewer hides the keyboard when it grows. */
    val repliesSent: Int = 0,
    /** Viewers dialog: `null` closed, otherwise the fetched (possibly empty) list. */
    val viewers: List<com.ayurust.data.model.StoryViewer>? = null,
    val viewersLoading: Boolean = false,
    val viewersError: String? = null,
) {
    /** True only when the core explicitly suppressed the receipt (Ghost Mode). */
    val ghostSuppressed: Boolean get() = readStatus == StoryReadStatus.SUPPRESSED
}

/**
 * Story list and viewer state. One instance lives for the whole activity so the
 * chat-list strip and the viewer share the same cache and read state.
 */
class StoriesViewModel(
    private val telegram: StoriesGateway,
    private val resolver: android.content.ContentResolver?,
    cacheDir: File,
) : ViewModel() {

    private val mediaDir = File(cacheDir, "stories")
    private val outboxDir = File(cacheDir, "story_out")
    private val _state = MutableStateFlow(StoriesUiState())
    val state: StateFlow<StoriesUiState> = _state.asStateFlow()

    private val inFlight = mutableMapOf<String, Job>()
    private var lastRefreshMs = 0L

    /** Keeps the read receipt bound to the visible story. */
    private val readTracker = StoryReadTracker { view ->
        telegram.readStories(view.peerId, view.maxReadId)
    }

    init {
        refresh()
    }

    /** Avoids a network round-trip each time the chats tab is re-entered. */
    fun refreshIfStale() {
        if (System.currentTimeMillis() - lastRefreshMs < 25_000L) return
        refresh()
    }

    fun refresh() {
        lastRefreshMs = System.currentTimeMillis()
        viewModelScope.launch {
            _state.update { it.copy(loading = true, error = null) }
            try {
                val peers = telegram.stories().getOrThrow()
                var rebind = false
                _state.update { current ->
                    val refresh = applyStoryRefresh(current, peers)
                    if (refresh.viewChanged) rebind = true
                    current.copy(
                        peers = refresh.peers,
                        loading = false,
                        error = null,
                        activePeerId = refresh.activePeerId,
                        index = refresh.index,
                        readStatus = if (refresh.keepReadStatus) {
                            current.readStatus
                        } else {
                            StoryReadStatus.IDLE
                        },
                        replyDraft = if (refresh.viewChanged) "" else current.replyDraft,
                        replyError = if (refresh.viewChanged) null else current.replyError,
                    )
                }
                val activeId = _state.value.activePeerId
                if (activeId != null) {
                    ensureCurrentStory(activeId)
                }
                if (rebind) {
                    // The story at this index changed (or the author is gone):
                    // drop the previous receipt instead of relabelling the new view.
                    readTracker.leave()
                    if (activeId != null) markCurrentRead()
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                _state.update {
                    it.copy(loading = false, error = error.message ?: "could not load stories")
                }
            }
        }
    }

    fun open(peerId: Long) {
        val peer = _state.value.peers.firstOrNull { it.peerId == peerId } ?: return
        val start = peer.stories.indexOfFirst { !it.viewed }.takeIf { it >= 0 } ?: 0
        _state.update {
            it.copy(
                activePeerId = peerId,
                index = start,
                storyError = null,
                readStatus = StoryReadStatus.IDLE,
                replyDraft = "",
                replyError = null,
            )
        }
        ensureCurrentStory(peerId)
        markCurrentRead()
    }

    fun close() {
        readTracker.leave()
        _state.update {
            it.copy(
                activePeerId = null,
                index = 0,
                storyError = null,
                readStatus = StoryReadStatus.IDLE,
                replyDraft = "",
                replyError = null,
            )
        }
        inFlight.values.forEach { it.cancel() }
        inFlight.clear()
    }

    /** Moves to the next story, then to the next peer, then closes. */
    fun next() {
        val current = _state.value
        val peer = activePeer(current) ?: return
        if (current.index + 1 < peer.stories.size) {
            _state.update {
                it.copy(
                    index = it.index + 1,
                    storyError = null,
                    readStatus = StoryReadStatus.IDLE,
                    replyDraft = "",
                    replyError = null,
                )
            }
        } else {
            val nextPeer = nextPeerWithStories(current, peer.peerId)
            if (nextPeer == null) {
                close()
                return
            }
            _state.update {
                it.copy(
                    activePeerId = nextPeer.peerId,
                    index = 0,
                    storyError = null,
                    readStatus = StoryReadStatus.IDLE,
                    replyDraft = "",
                    replyError = null,
                )
            }
        }
        ensureCurrentStory(_state.value.activePeerId ?: return)
        markCurrentRead()
    }

    /** Moves to the previous story, then to the previous peer. */
    fun previous() {
        val current = _state.value
        val peer = activePeer(current) ?: return
        if (current.index > 0) {
            _state.update {
                it.copy(
                    index = it.index - 1,
                    storyError = null,
                    readStatus = StoryReadStatus.IDLE,
                    replyDraft = "",
                    replyError = null,
                )
            }
        } else {
            val previousPeer = previousPeerWithStories(current, peer.peerId) ?: return
            val lastIndex = previousPeer.stories.lastIndex.coerceAtLeast(0)
            _state.update {
                it.copy(
                    activePeerId = previousPeer.peerId,
                    index = lastIndex,
                    storyError = null,
                    readStatus = StoryReadStatus.IDLE,
                    replyDraft = "",
                    replyError = null,
                )
            }
        }
        ensureCurrentStory(_state.value.activePeerId ?: return)
        markCurrentRead()
    }

    /**
     * Uploads a picked photo or video as a story. Files are copied into the app
     * cache, uploaded, then deleted; nothing is written to shared storage.
     */
    fun addStory(uri: android.net.Uri, isVideo: Boolean) {
        if (_state.value.addingStory) return
        val resolver = resolver ?: run {
            _state.update { it.copy(addError = "file picker is unavailable") }
            return
        }
        _state.update { it.copy(addingStory = true, addError = null) }
        viewModelScope.launch {
            val extension = if (isVideo) "mp4" else "jpg"
            val target = File(outboxDir, "story_${System.currentTimeMillis()}.$extension")
            try {
                val copied = withContext(Dispatchers.IO) {
                    outboxDir.mkdirs()
                    resolver.openInputStream(uri)?.use { input ->
                        target.outputStream().use { output -> input.copyTo(output) }
                    }
                    target.length()
                }
                check(copied > 0L) { "could not read the selected file" }
                var width = 0
                var height = 0
                var durationSecs = 0
                if (isVideo) {
                    val retriever = android.media.MediaMetadataRetriever()
                    try {
                        retriever.setDataSource(target.absolutePath)
                        durationSecs = retriever
                            .extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)
                            ?.toLongOrNull()
                            ?.let { (it / 1_000L).toInt() }
                            ?: 0
                        width = retriever
                            .extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                            ?.toIntOrNull()
                            ?: 0
                        height = retriever
                            .extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                            ?.toIntOrNull()
                            ?: 0
                    } finally {
                        retriever.release()
                    }
                }
                telegram.sendStory(
                    path = target.absolutePath,
                    isVideo = isVideo,
                    caption = "",
                    durationSecs = durationSecs,
                    width = width,
                    height = height,
                ).getOrThrow()
                _state.update { it.copy(addingStory = false, addError = null) }
                refresh()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                _state.update {
                    it.copy(
                        addingStory = false,
                        addError = error.message ?: "story was not published",
                    )
                }
            } finally {
                withContext(Dispatchers.IO) { target.delete() }
            }
        }
    }

    fun clearAddError() {
        _state.update { it.copy(addError = null) }
    }

    /** Consumes the one-shot "story published" signal after the UI shows it. */
    fun consumeAddedStory() {
        _state.update { it.copy(addedStoryId = null) }
    }

    /**
     * Publishes a picked photo or video with a caption and audience. The file is
     * copied into the app cache, uploaded and then deleted; validation runs
     * before the upload so oversized or empty files cost no bandwidth. Progress
     * is indeterminate because the FFI upload is one blocking call.
     */
    fun publishStory(
        uri: android.net.Uri,
        kind: StoryKind,
        caption: String,
        privacy: StoryPrivacy,
        mimeType: String? = null,
    ) {
        if (_state.value.addingStory) return
        val resolver = resolver ?: run {
            _state.update { it.copy(addError = "file picker is unavailable") }
            return
        }
        if (StoryComposerRules.captionError(caption) != null) {
            _state.update { it.copy(addError = "story caption is too long") }
            return
        }
        _state.update { it.copy(addingStory = true, addError = null, addedStoryId = null) }
        viewModelScope.launch {
            val extension = StoryComposerRules.fileExtension(mimeType, kind)
            val target = File(outboxDir, "story_${System.currentTimeMillis()}.$extension")
            try {
                val copied = withContext(Dispatchers.IO) {
                    outboxDir.mkdirs()
                    resolver.openInputStream(uri)?.use { input ->
                        target.outputStream().use { output -> input.copyTo(output) }
                    }
                    target.length()
                }
                check(copied > 0L) { "could not read the selected file" }
                val fileError = StoryComposerRules.fileError(target.name, null, copied)
                if (fileError != null) {
                    error(
                        when (fileError) {
                            StoryFileError.TOO_LARGE -> "story file is larger than 20 MB"
                            StoryFileError.EMPTY_FILE -> "story file is empty"
                            StoryFileError.UNSUPPORTED_TYPE -> "choose a photo or video"
                        },
                    )
                }
                val storyId = telegram
                    .postStory(kind.wire, target.absolutePath, caption.trim(), privacy.wire)
                    .getOrThrow()
                _state.update {
                    it.copy(addingStory = false, addError = null, addedStoryId = storyId)
                }
                refresh()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                _state.update {
                    it.copy(
                        addingStory = false,
                        addError = error.message ?: "story was not published",
                    )
                }
            } finally {
                withContext(Dispatchers.IO) { target.delete() }
            }
        }
    }

    /** Toggles the account's reaction to the open story. */
    /** Loads the viewer list for the story currently on screen. */
    fun openViewers() {
        val current = _state.value
        val peer = activePeer(current) ?: return
        val story = peer.stories.getOrNull(current.index) ?: return
        _state.update {
            it.copy(viewers = emptyList(), viewersLoading = true, viewersError = null)
        }
        viewModelScope.launch {
            telegram.storyViewers(peer.peerId, story.id)
                .onSuccess { list ->
                    _state.update { it.copy(viewers = list, viewersLoading = false) }
                }
                .onFailure { error ->
                    _state.update {
                        it.copy(
                            viewers = null,
                            viewersLoading = false,
                            viewersError = error.message ?: "viewers are unavailable",
                        )
                    }
                }
        }
    }

    /** Closes the viewers dialog without touching the viewer itself. */
    fun closeViewers() {
        _state.update {
            it.copy(viewers = null, viewersLoading = false, viewersError = null)
        }
    }

    fun reactToStory(emoticon: String) {        val current = _state.value
        val peer = activePeer(current) ?: return
        val story = peer.stories.getOrNull(current.index) ?: return
        val target = if (story.sentReaction == emoticon) null else emoticon
        applyStoryReaction(peer.peerId, story.id, target)
        viewModelScope.launch {
            try {
                telegram.reactToStory(peer.peerId, story.id, target).getOrThrow()
                _state.update { it.copy(reactionError = null) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                applyStoryReaction(peer.peerId, story.id, story.sentReaction)
                _state.update {
                    it.copy(reactionError = error.message ?: "reaction was not sent")
                }
            }
        }
    }

    private fun applyStoryReaction(peerId: Long, storyId: Long, emoticon: String?) {
        _state.update { current ->
            current.copy(
                peers = current.peers.map { peer ->
                    if (peer.peerId != peerId) {
                        peer
                    } else {
                        peer.copy(
                            stories = peer.stories.map { story ->
                                if (story.id == storyId) {
                                    story.copy(sentReaction = emoticon)
                                } else {
                                    story
                                }
                            },
                        )
                    }
                },
            )
        }
    }

    /** Updates the reply draft of the story on screen. */
    fun updateReplyDraft(draft: String) {
        _state.update { it.copy(replyDraft = draft, replyError = null) }
    }

    /**
     * Sends the reply draft to the story on screen. The draft is cleared only
     * while that same story is still visible, so a late answer cannot wipe a
     * reply typed after swiping to another story.
     */
    fun sendReply() {
        val current = _state.value
        if (current.sendingReply) return
        val peer = activePeer(current) ?: return
        val story = peer.stories.getOrNull(current.index) ?: return
        val view = currentStoryView(current) ?: return
        val payload = storyReplyPayload(current.replyDraft) ?: return
        _state.update { it.copy(sendingReply = true, replyError = null) }
        viewModelScope.launch {
            try {
                val sent = telegram.replyToStory(peer.peerId, story.id, payload).getOrThrow()
                check(sent) { "reply was not sent" }
                _state.update { state ->
                    val stillShowing = currentStoryView(state) == view
                    state.copy(
                        sendingReply = false,
                        replyError = null,
                        replyDraft = if (stillShowing) "" else state.replyDraft,
                        repliesSent = if (stillShowing) {
                            state.repliesSent + 1
                        } else {
                            state.repliesSent
                        },
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                _state.update { state ->
                    state.copy(
                        sendingReply = false,
                        replyError = if (currentStoryView(state) == view) {
                            error.message ?: "reply was not sent"
                        } else {
                            state.replyError
                        },
                    )
                }
            }
        }
    }

    fun retryCurrentStory() {        _state.value.activePeerId?.let { peerId ->
            val key = currentKey()
            if (key != null) {
                _state.update { it.copy(media = it.media - key, storyError = null) }
            }
            ensureCurrentStory(peerId, force = true)
        }
    }

    private fun activePeer(state: StoriesUiState): StoryPeer? =
        state.activePeerId?.let { id -> state.peers.firstOrNull { it.peerId == id } }

    private fun nextPeerWithStories(state: StoriesUiState, peerId: Long): StoryPeer? {
        val start = state.peers.indexOfFirst { it.peerId == peerId }
        if (start < 0) return null
        for (offset in 1 until state.peers.size) {
            val candidate = state.peers[(start + offset) % state.peers.size]
            if (candidate.stories.isNotEmpty() && candidate.peerId != peerId) return candidate
        }
        return null
    }

    private fun previousPeerWithStories(state: StoriesUiState, peerId: Long): StoryPeer? {
        val start = state.peers.indexOfFirst { it.peerId == peerId }
        if (start < 0) return null
        for (offset in 1 until state.peers.size) {
            val index = (start - offset + state.peers.size * 2) % state.peers.size
            val candidate = state.peers[index]
            if (candidate.stories.isNotEmpty() && candidate.peerId != peerId) return candidate
        }
        return null
    }

    private fun currentKey(): String? {
        val state = _state.value
        val peer = activePeer(state) ?: return null
        val story = peer.stories.getOrNull(state.index) ?: return null
        return storyKey(peer.peerId, story.id)
    }

    private fun ensureCurrentStory(peerId: Long, force: Boolean = false) {
        val state = _state.value
        val peer = state.peers.firstOrNull { it.peerId == peerId } ?: return
        val story = peer.stories.getOrNull(state.index) ?: return
        val mediaRef = story.media ?: run {
            _state.update { it.copy(storyError = "This story has no media") }
            return
        }
        val key = storyKey(peerId, story.id)
        if (!force && (state.media.containsKey(key) || inFlight.containsKey(key))) return

        val target = storyFile(peerId, story)
        val cached = target.takeIf { it.isFile && it.length() > 0 }
        if (cached != null) {
            _state.update {
                it.copy(
                    media = it.media + (key to mediaRef.toUi(cached)),
                    storyError = null,
                )
            }
            return
        }

        _state.update { it.copy(loadingStory = key, storyError = null) }
        val job = viewModelScope.launch {
            try {
                val directory = target.parentFile ?: mediaDir
                withContext(Dispatchers.IO) { directory.mkdirs() }
                telegram.downloadStoryMedia(peerId, story.id, target.absolutePath).getOrThrow()
                _state.update {
                    it.copy(
                        media = it.media + (key to mediaRef.toUi(target)),
                        loadingStory = null,
                        storyError = null,
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                _state.update {
                    it.copy(
                        loadingStory = null,
                        storyError = error.message ?: "could not load the story",
                    )
                }
            } finally {
                inFlight.remove(key)
            }
        }
        inFlight[key] = job
    }

    /**
     * Sends a read receipt for the visible story. Rust applies the Ghost policy
     * and returns `false` when story views are hidden, `true` when the call was
     * sent, and an error when the request failed; the three cases are kept
     * apart on screen.
     *
     * The local read mark advances before the call, so a transport failure
     * neither loses the viewer's progress nor claims Ghost Mode protected it.
     */
    private fun markCurrentRead() {
        val state = _state.value
        val peer = activePeer(state) ?: return
        val story = peer.stories.getOrNull(state.index) ?: return
        val view = StoryReadView(peer.peerId, story.id, story.id)
        readTracker.enter(view)
        advanceLocalRead(peer.peerId, story.id)
        _state.update { it.copy(readStatus = readTracker.status) }
        viewModelScope.launch {
            val status = readTracker.mark(view) ?: return@launch
            _state.update { current ->
                if (isShowing(current, view)) {
                    current.copy(readStatus = status)
                } else {
                    current
                }
            }
        }
    }

    /** Local progress first: the viewer must not lose it when the network fails. */
    private fun advanceLocalRead(peerId: Long, storyId: Long) {
        _state.update { current ->
            current.copy(
                peers = current.peers.map { peer ->
                    if (peer.peerId != peerId) {
                        peer
                    } else {
                        peer.copy(
                            maxReadId = maxOf(peer.maxReadId, storyId),
                            stories = peer.stories.map { item ->
                                if (item.id <= storyId) item.copy(viewed = true) else item
                            },
                        )
                    }
                },
            )
        }
    }

    /** True when [view] is the story currently occupying the viewer slot. */
    private fun isShowing(state: StoriesUiState, view: StoryReadView): Boolean {
        val current = currentStoryView(state) ?: return false
        return current.peerId == view.peerId && current.storyId == view.storyId
    }

    private fun storyFile(peerId: Long, story: Story): File {
        val extension = when {
            story.media?.mimeType?.startsWith("video/") == true -> "mp4"
            else -> "jpg"
        }
        return File(File(mediaDir, peerId.toString()), "${story.id}.$extension")
    }

    private fun com.ayurust.data.model.MediaRef.toUi(file: File): StoryMedia = StoryMedia(
        path = file.absolutePath,
        isVideo = kind == MediaKind.VIDEO || kind == MediaKind.ANIMATION,
        mimeType = mimeType.ifBlank { "application/octet-stream" },
    )

    class Factory(
        private val telegram: TelegramRepository,
        private val resolver: android.content.ContentResolver,
        private val cacheDir: File,
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T =
            StoriesViewModel(telegram, resolver, cacheDir) as T
    }
}

/** Stable map key: story ids are unique per peer only. */
fun storyKey(peerId: Long, storyId: Long): String = "$peerId:$storyId"
