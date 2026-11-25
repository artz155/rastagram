package com.ayurust.feature.chats.stories

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.ayurust.data.model.MediaKind
import com.ayurust.data.model.Story
import com.ayurust.data.model.StoryPeer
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
    /** Ghost Mode suppressed the read receipt for the open story. */
    val ghostSuppressed: Boolean = false,
    /** A story is being uploaded right now. */
    val addingStory: Boolean = false,
    val addError: String? = null,
    /** Failure of the last story reaction, shown inside the viewer. */
    val reactionError: String? = null,
    /** Viewers dialog: `null` closed, otherwise the fetched (possibly empty) list. */
    val viewers: List<com.ayurust.data.model.StoryViewer>? = null,
    val viewersLoading: Boolean = false,
    val viewersError: String? = null,
)

/**
 * Story list and viewer state. One instance lives for the whole activity so the
 * chat-list strip and the viewer share the same cache and read state.
 */
class StoriesViewModel(
    private val telegram: TelegramRepository,
    private val resolver: android.content.ContentResolver,
    cacheDir: File,
) : ViewModel() {

    private val mediaDir = File(cacheDir, "stories")
    private val outboxDir = File(cacheDir, "story_out")
    private val _state = MutableStateFlow(StoriesUiState())
    val state: StateFlow<StoriesUiState> = _state.asStateFlow()

    private val inFlight = mutableMapOf<String, Job>()
    private var lastRefreshMs = 0L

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
                _state.update { current ->
                    current.copy(peers = peers, loading = false, error = null)
                }
                // Keep the open viewer in sync when a refresh lands mid-view.
                _state.value.activePeerId?.let { peerId -> ensureCurrentStory(peerId) }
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
                ghostSuppressed = false,
            )
        }
        ensureCurrentStory(peerId)
        markCurrentRead()
    }

    fun close() {
        _state.update { it.copy(activePeerId = null, index = 0, storyError = null) }
        inFlight.values.forEach { it.cancel() }
        inFlight.clear()
    }

    /** Moves to the next story, then to the next peer, then closes. */
    fun next() {
        val current = _state.value
        val peer = activePeer(current) ?: return
        if (current.index + 1 < peer.stories.size) {
            _state.update { it.copy(index = it.index + 1, storyError = null) }
        } else {
            val nextPeer = nextPeerWithStories(current, peer.peerId)
            if (nextPeer == null) {
                close()
                return
            }
            _state.update {
                it.copy(activePeerId = nextPeer.peerId, index = 0, storyError = null)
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
            _state.update { it.copy(index = it.index - 1, storyError = null) }
        } else {
            val previousPeer = previousPeerWithStories(current, peer.peerId) ?: return
            val lastIndex = previousPeer.stories.lastIndex.coerceAtLeast(0)
            _state.update {
                it.copy(activePeerId = previousPeer.peerId, index = lastIndex, storyError = null)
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
     * and returns `false` when story views are hidden; the UI then states that
     * the view was not sent instead of pretending otherwise.
     */
    private fun markCurrentRead() {
        val state = _state.value
        val peer = activePeer(state) ?: return
        val story = peer.stories.getOrNull(state.index) ?: return
        viewModelScope.launch {
            val sent = runCatching { telegram.readStories(peer.peerId, story.id).getOrThrow() }
                .getOrDefault(false)
            _state.update { current ->
                val updatedPeers = current.peers.map { candidate ->
                    if (candidate.peerId != peer.peerId) {
                        candidate
                    } else {
                        candidate.copy(
                            maxReadId = maxOf(candidate.maxReadId, story.id),
                            stories = candidate.stories.map { item ->
                                if (item.id <= story.id) item.copy(viewed = true) else item
                            },
                        )
                    }
                }
                current.copy(peers = updatedPeers, ghostSuppressed = !sent)
            }
        }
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
