package com.ayurust.feature.chats

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.ayurust.data.cache.MediaCache
import com.ayurust.data.cache.MediaCacheSettings
import com.ayurust.data.model.MediaKind
import com.ayurust.data.model.MediaRef
import com.ayurust.data.model.InlineButton
import com.ayurust.data.model.InlineButtonKind
import com.ayurust.data.model.Message
import com.ayurust.data.model.MessageStatus
import com.ayurust.data.model.Poll
import com.ayurust.data.model.PollOption
import com.ayurust.data.model.Reaction
import com.ayurust.data.repository.MessageRepository
import com.ayurust.data.repository.TelegramRepository
import com.ayurust.feature.chats.media.ThumbnailStore
import com.ayurust.feature.chats.media.hasPreview
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

data class DownloadedMedia(
    val path: String,
    val mimeType: String,
    val sizeBytes: Long,
)

/**
 * A full-size photo opened inside the app instead of an external viewer.
 * [width] and [height] keep the viewer aspect ratio without decoding the file.
 */
data class ViewerMedia(
    val path: String,
    val mimeType: String,
    val messageId: Long,
    val width: Int? = null,
    val height: Int? = null,
)

/** A video or round video opened in the in-app player. */
data class VideoPlayback(
    val path: String,
    val mimeType: String,
    val messageId: Long,
    val round: Boolean,
)

/** Progress of the inline voice player. */
data class VoicePlayback(
    val messageId: Long,
    val positionMs: Long,
    val durationMs: Long,
    val playing: Boolean,
    /** 1.0, 1.5 or 2.0. */
    val speed: Float = 1f,
)

data class ChatUiState(
    val messages: List<Message> = emptyList(),
    val loading: Boolean = true,
    val loadingOlder: Boolean = false,
    val reachedStart: Boolean = false,
    /** Set when Telegram returned no older messages; stops server paging. */
    val remoteExhausted: Boolean = false,
    /** The in-memory window cap was hit; older pages are intentionally not fetched. */
    val windowLimitReached: Boolean = false,
    val sending: Boolean = false,
    val error: String? = null,
    val sendError: String? = null,
    val draft: String = "",
    val replyingTo: Message? = null,
    val downloaded: DownloadedMedia? = null,
    /** Cached thumbnail path per message id; filled for each loaded page. */
    val thumbnails: Map<Long, String> = emptyMap(),
    /** Photo opened in the in-app viewer, `null` when the viewer is closed. */
    val viewer: ViewerMedia? = null,
    /** Active voice recording; `null` when the mic is idle. */
    val voice: VoiceRecordingUi? = null,
    /** Message being edited; the composer switches to "save" mode. */
    val editing: Message? = null,
    /** Short confirmation shown after edit/forward. */
    val notice: String? = null,
    /** Send the next messages without a notification sound. */
    val silentSend: Boolean = false,
    /** What the peer is doing right now, shown under the chat title. */
    val typing: com.ayurust.data.model.TypingKind? = null,
    /** Display names of chat participants, keyed by user id (groups only). */
    val senderNames: Map<Long, String> = emptyMap(),
    /** Slash commands advertised by a bot in this chat. */
    val botCommands: List<com.ayurust.data.model.BotCommand> = emptyList(),
    /** Full-file playback opened from a video bubble. */
    val videoPlayback: VideoPlayback? = null,
    /** Inline voice message state; `null` when nothing is playing. */
    val voicePlayback: VoicePlayback? = null,
    /** Cached full-size media files, keyed by message id. */
    val mediaFiles: Map<Long, String> = emptyMap(),
    /** Previous revisions of the message whose history is open. */
    val editHistory: List<com.ayurust.data.model.MessageEdit>? = null,
    /** Message id the history belongs to; `null` when the dialog is closed. */
    val editHistoryMessageId: Long? = null,
    /** Multi-select mode; empty means normal browsing. */
    val selectedIds: Set<Long> = emptySet(),
    /** Regex filters from settings; matching messages are collapsed. */
    val filterRegexes: List<Regex> = emptyList(),
    /** Filtered messages the user chose to reveal in this session. */
    val revealedFiltered: Set<Long> = emptySet(),
    /** Pinned message shown above the history, when the chat has one. */
    val pinned: Message? = null,
    /** Messages scheduled for this chat, soonest to send first. */
    val scheduled: List<Message> = emptyList(),
    /** Whether the scheduled-messages dialog is open. */
    val scheduledOpen: Boolean = false,
    val scheduledLoading: Boolean = false,
    val scheduledError: String? = null,
    /** Server translations keyed by message id. */
    val translations: Map<Long, String> = emptyMap(),
    /** Accounts behind a message's reactions; `null` when the dialog is closed. */
    val reactionActors: List<com.ayurust.data.model.ReactionActor>? = null,
    val reactionActorsLoading: Boolean = false,
    val reactionActorsError: String? = null,    /** Voice-message transcriptions by message id. */
    val transcriptions: Map<Long, String> = emptyMap(),
    /** In-chat search panel. */
    val searchOpen: Boolean = false,
    val searchQuery: String = "",
    /** `text`, or a media kind: photo, video, photo_video, file, link, voice, music. */
    val searchFilter: String = "text",
    val searchResults: List<Message> = emptyList(),
    val searchLoading: Boolean = false,
    val searchError: String? = null,
    /** Message to emphasise after a jump; cleared after a moment. */
    val highlightedId: Long? = null,
    /** Incremented on every jump so the screen scrolls even for the same id. */
    val jumpRequest: Int = 0,
    val stickers: List<com.ayurust.data.model.Sticker> = emptyList(),
    val stickerThumbs: Map<Long, String> = emptyMap(),
    val stickerPanelOpen: Boolean = false,
    val stickersLoading: Boolean = false,
    val stickerError: String? = null,
)

/**
 * Holds one bounded page window per open chat. Messages are stored newest-first
 * to match `LazyColumn(reverseLayout = true)`; only ids and text are retained,
 * media bytes never enter this list.
 *
 * The ViewModel is scoped to the conversation screen (see `AyuApp`), so closing
 * a chat releases its messages immediately instead of keeping every visited
 * dialog alive in the Activity store.
 */
class ChatViewModel(
    private val repository: MessageRepository,
    private val telegram: TelegramRepository,
    private val chatId: Long,
    private val cacheDir: java.io.File,
    private val context: android.content.Context,
    private val initialMessageId: Long? = null,
    private val pageSize: Int = 50,
    private val maxInMemory: Int = 5_000,
) : ViewModel() {

    private val _state = MutableStateFlow(ChatUiState())
    val state: StateFlow<ChatUiState> = _state.asStateFlow()

    private val voiceRecorder = VoiceRecorder(context.applicationContext)
    private val mediaCache = MediaCacheSettings(context.applicationContext)
    private var voiceTicker: Job? = null
    private var voicePlayer: android.media.MediaPlayer? = null
    private var voiceProgressJob: Job? = null
    private val mediaFileJobs = mutableMapOf<Long, Job>()
    private var lastTypingAtMs = 0L

    private var nextBeforeId: Long? = null
    private var loadingOlder = false
    private var initialLoaded = false
    private var draftJob: Job? = null
    private var searchJob: Job? = null

    /** Message ids already queued for a thumbnail download in this session. */
    private val requestedThumbnails = mutableSetOf<Long>()

    /**
     * Poll metadata from the server, keyed by message id. Storage has no poll
     * columns, so a local page reload is re-joined with these rows.
     */
    private val serverPolls = mutableMapOf<Long, Poll>()

    /**
     * Album ids learned from the server, keyed by message id. SQLite has no
     * `grouped_id` column, so cached rows lose album membership; the window
     * re-joins it from rows fetched during this session.
     */
    private val serverGroupedIds = mutableMapOf<Long, Long>()

    /** Empty rows already refreshed once to discover an incoming poll. */
    private val probedBlankMessages = mutableSetOf<Long>()

    private val thumbnailStore = ThumbnailStore(
        cacheDir = cacheDir,
        chatId = chatId,
        scope = viewModelScope,
        fetch = { messageId, path -> telegram.downloadThumbnail(chatId, messageId, path) },
    )

    init {
        viewModelScope.launch {
            loadFilters()
        }
        viewModelScope.launch {
            val names = telegram.participants(chatId)
                .getOrDefault(emptyList())
                .associate { participant -> participant.userId to participant.name }
            if (names.isNotEmpty()) {
                _state.update { it.copy(senderNames = names) }
            }
        }
        viewModelScope.launch {
            while (true) {
                delay(1_500)
                val kind = telegram.typing(chatId)
                if (kind != _state.value.typing) {
                    _state.update { it.copy(typing = kind) }
                }
            }
        }
        viewModelScope.launch {
            val silent = repository.setting("silent.$chatId") == "true"
            _state.update { it.copy(silentSend = silent) }
        }
        viewModelScope.launch {
            val commands = telegram.botCommands(chatId).getOrDefault(emptyList())
            if (commands.isNotEmpty()) {
                _state.update { it.copy(botCommands = commands) }
            }
        }
        viewModelScope.launch {
            val pinned = telegram.pinnedMessage(chatId).getOrNull()
            if (pinned != null) {
                _state.update { it.copy(pinned = pinned) }
            }
        }
        viewModelScope.launch {
            repository.draft(chatId)?.let { draft ->
                _state.update { current ->
                    if (current.draft.isEmpty()) current.copy(draft = draft) else current
                }
            }
        }
        viewModelScope.launch {
            initialMessageId?.let { id ->
                val message = telegram.fetchMessage(chatId, id).getOrNull()
                if (message != null) {
                    while (_state.value.loading) delay(50)
                    jumpToMessage(message)
                }
            }
        }
        viewModelScope.launch {
            // Pull the latest server page before the first local read, so a
            // freshly synced dialog has more than its last message. Offline
            // simply falls back to the cache. Opening the chat is also the
            // point where a read receipt is sent, subject to Ghost Mode.
            telegram.markRead(chatId)
            val fetched = telegram.fetchHistory(chatId, pageSize).getOrDefault(emptyList())
            rememberPolls(fetched)
            rememberGroups(fetched)
            loadInitial(remoteExhausted = fetched.size < pageSize)
        }
    }

    fun loadInitial(remoteExhausted: Boolean = _state.value.remoteExhausted) {
        initialLoaded = false
        // Thumbnails and the open viewer outlive a page reload: resending a
        // message reloads the page and must not blank already decoded previews.
        _state.value = ChatUiState(
            loading = true,
            remoteExhausted = remoteExhausted,
            draft = _state.value.draft,
            thumbnails = _state.value.thumbnails,
            viewer = _state.value.viewer,
            filterRegexes = _state.value.filterRegexes,
            voicePlayback = _state.value.voicePlayback,
            translations = _state.value.translations,
            stickers = _state.value.stickers,
            stickerThumbs = _state.value.stickerThumbs,
            scheduled = _state.value.scheduled,
            scheduledOpen = _state.value.scheduledOpen,
            scheduledLoading = _state.value.scheduledLoading,
            scheduledError = _state.value.scheduledError,
        )
        viewModelScope.launch {
            try {
                val page = repository.loadPage(chatId, null, pageSize)
                nextBeforeId = page.messages.lastOrNull()?.id
                initialLoaded = true
                val messages = withServerMetadata(page.messages)
                _state.value = ChatUiState(
                    messages = messages,
                    loading = false,
                    reachedStart = page.reachedStart,
                    remoteExhausted = remoteExhausted,
                    draft = _state.value.draft,
                    thumbnails = _state.value.thumbnails,
                    viewer = _state.value.viewer,
                    filterRegexes = _state.value.filterRegexes,
                    voicePlayback = _state.value.voicePlayback,
                    translations = _state.value.translations,
                    stickers = _state.value.stickers,
                    stickerThumbs = _state.value.stickerThumbs,
                    scheduled = _state.value.scheduled,
                    scheduledOpen = _state.value.scheduledOpen,
                    scheduledLoading = _state.value.scheduledLoading,
                    scheduledError = _state.value.scheduledError,
                )
                prefetchThumbnails(page.messages)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                _state.update {
                    it.copy(loading = false, error = error.message ?: "failed to load messages")
                }
            }
        }
    }

    /** Keeps poll rows received from Telegram so local page reloads can rejoin them. */
    private fun rememberPolls(messages: List<Message>) {
        messages.forEach { message ->
            message.poll?.let { poll -> serverPolls[message.id] = poll }
        }
    }

    /** Keeps album ids received from Telegram so cached rows can rejoin them. */
    private fun rememberGroups(messages: List<Message>) {
        messages.forEach { message ->
            message.groupedId?.let { groupedId -> serverGroupedIds[message.id] = groupedId }
        }
    }

    /** Restores poll metadata that SQLite does not persist. */
    private fun withCachedPolls(messages: List<Message>): List<Message> =
        messages.map { message ->
            if (message.poll != null) {
                message
            } else {
                serverPolls[message.id]?.let { poll -> message.copy(poll = poll) } ?: message
            }
        }

    /** Restores album membership that SQLite does not persist. */
    private fun withCachedGroups(messages: List<Message>): List<Message> =
        messages.map { message ->
            if (message.groupedId != null) {
                message
            } else {
                serverGroupedIds[message.id]
                    ?.let { groupedId -> message.copy(groupedId = groupedId) }
                    ?: message
            }
        }

    /** Poll and album metadata the store cannot keep. */
    private fun withServerMetadata(messages: List<Message>): List<Message> =
        withCachedGroups(withCachedPolls(messages))

    fun retry() {
        if (_state.value.messages.isEmpty()) {
            loadInitial()
        } else {
            _state.update { it.copy(error = null) }
            loadOlder()
        }
    }

    fun updateDraft(text: String) {
        val editing = _state.value.editing
        _state.update { it.copy(draft = text) }
        if (editing != null) return
        draftJob?.cancel()
        draftJob = viewModelScope.launch {
            delay(250)
            repository.setDraft(chatId, text)
        }
        if (text.isNotBlank()) notifyTyping()
    }

    /** Throttled typing pulse; the Rust side applies the Ghost Mode policy. */
    private fun notifyTyping() {
        val now = System.currentTimeMillis()
        if (now - lastTypingAtMs < TYPING_INTERVAL_MS) return
        lastTypingAtMs = now
        viewModelScope.launch {
            runCatching { telegram.sendTyping(chatId) }
        }
    }

    fun startEdit(message: Message) {
        if (!message.outgoing || message.id <= 0 || message.deleted) return
        draftJob?.cancel()
        _state.update {
            it.copy(editing = message, draft = message.text, replyingTo = null)
        }
    }

    fun cancelEdit() {
        _state.update { it.copy(editing = null, draft = "") }
        draftJob?.cancel()
        draftJob = viewModelScope.launch { repository.setDraft(chatId, "") }
    }

    fun saveEdit(text: String) {
        val target = _state.value.editing ?: return
        val body = text.trim()
        if (body.isEmpty() || body == target.text) {
            cancelEdit()
            return
        }
        _state.update { it.copy(editing = null, draft = "", sending = true) }
        viewModelScope.launch {
            try {
                val updated = telegram.editMessage(chatId, target.id, body).getOrThrow()
                _state.update { current ->
                    current.copy(
                        messages = current.messages.map {
                            if (it.id == updated.id) updated else it
                        },
                        sending = false,
                        notice = "Изменено",
                    )
                }
                repository.setDraft(chatId, "")
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                _state.update {
                    it.copy(
                        sending = false,
                        sendError = error.message ?: "message was not edited",
                    )
                }
            }
        }
    }

    /**
     * Toggles a reaction. The bubble updates immediately and is replaced by the
     * server aggregate when the request completes; a failure restores the
     * previous row.
     */
    /** Loads the accounts behind a message's reaction chips. */
    fun showReactions(message: Message) {
        if (message.id <= 0) return
        _state.update {
            it.copy(reactionActors = null, reactionActorsLoading = true, reactionActorsError = null)
        }
        viewModelScope.launch {
            telegram.messageReactions(chatId, message.id)
                .onSuccess { actors ->
                    _state.update {
                        it.copy(reactionActors = actors, reactionActorsLoading = false)
                    }
                }
                .onFailure { error ->
                    _state.update {
                        it.copy(
                            reactionActorsLoading = false,
                            reactionActorsError = error.message ?: "reactions are unavailable",
                        )
                    }
                }
        }
    }

    fun closeReactions() {
        _state.update {
            it.copy(
                reactionActors = null,
                reactionActorsError = null,
                reactionActorsLoading = false,
            )
        }
    }

    /** Jumps to the newest cached message sent at or before [unixSeconds]. */
    fun jumpToDate(unixSeconds: Long) {
        if (unixSeconds <= 0L) return
        viewModelScope.launch {
            val id = repository.messageIdAt(chatId, unixSeconds)
            if (id == null) {
                _state.update { it.copy(searchError = "No cached messages around that date") }
                return@launch
            }
            val target = _state.value.messages.firstOrNull { it.id == id }
                ?: telegram.fetchMessage(chatId, id).getOrNull()
            if (target == null) {
                _state.update { it.copy(searchError = "Message is not available") }
                return@launch
            }
            jumpToMessage(target)
        }
    }

    fun react(message: Message, emoticon: String) {
        if (message.id <= 0) return
        val previous = message.reactions
        val target = if (previous.any { it.chosen && it.emoticon == emoticon }) null else emoticon
        val optimistic = message.copy(reactions = applyReaction(previous, target))
        _state.update { current ->
            current.copy(messages = current.messages.map { if (it.id == message.id) optimistic else it })
        }
        viewModelScope.launch {
            try {
                val updated = telegram.sendReaction(chatId, message.id, target).getOrThrow()
                // Some chats acknowledge the reaction before their aggregate
                // catches up; keep the local chips rather than flashing empty.
                val merged = if (updated.reactions.isEmpty()) {
                    updated.copy(reactions = optimistic.reactions)
                } else {
                    updated
                }
                _state.update { current ->
                    current.copy(messages = current.messages.map { if (it.id == merged.id) merged else it })
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                _state.update { current ->
                    current.copy(
                        messages = current.messages.map {
                            if (it.id == message.id) it.copy(reactions = previous) else it
                        },
                        sendError = error.message ?: "reaction was not sent",
                    )
                }
            }
        }
    }

    private fun applyReaction(current: List<Reaction>, emoticon: String?): List<Reaction> {
        val result = current.associateBy { it.emoticon }.toMutableMap<String, Reaction?>()
        current.firstOrNull { it.chosen }?.let { old ->
            val entry = result[old.emoticon] ?: return@let
            result[old.emoticon] = if (entry.count > 1) {
                entry.copy(count = entry.count - 1, chosen = false)
            } else {
                null
            }
        }
        if (emoticon != null) {
            val entry = result[emoticon]
            result[emoticon] = if (entry == null) {
                Reaction(emoticon = emoticon, count = 1, chosen = true)
            } else {
                entry.copy(count = entry.count + 1, chosen = true)
            }
        }
        return result.values.filterNotNull().sortedByDescending { it.count }
    }

    fun forward(message: Message, toChatId: Long) {        if (message.id <= 0) return
        viewModelScope.launch {
            try {
                val count = telegram
                    .forwardMessages(chatId, toChatId, listOf(message.id))
                    .getOrThrow()
                _state.update {
                    it.copy(notice = if (count > 0) "Переслано" else null)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                _state.update {
                    it.copy(sendError = error.message ?: "message was not forwarded")
                }
            }
        }
    }

    fun startReply(message: Message) {
        _state.update { it.copy(replyingTo = message) }
    }

    fun cancelReply() {
        _state.update { it.copy(replyingTo = null) }
    }

    fun delete(message: Message) {
        if (message.id <= 0) return
        viewModelScope.launch {
            try {
                telegram.deleteMessage(chatId, message.id).getOrThrow()
                _state.update { current ->
                    current.copy(
                        messages = current.messages.filterNot { it.id == message.id },
                        thumbnails = current.thumbnails - message.id,
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                _state.update {
                    it.copy(error = error.message ?: "failed to delete message")
                }
            }
        }
    }

    fun download(message: Message) {
        val media = message.media ?: return
        if (message.id <= 0) return
        // Photos and videos are shown in the in-app player instead of an
        // external app; other kinds keep the download-and-open flow.
        if (media.kind == MediaKind.PHOTO || media.kind == MediaKind.ANIMATION ||
            media.kind == MediaKind.VIDEO || media.kind == MediaKind.VIDEO_NOTE
        ) {
            openMedia(message)
            return
        }
        viewModelScope.launch {
            try {
                val directory = java.io.File(cacheDir, chatId.toString()).apply { mkdirs() }
                val target = java.io.File(directory, "${message.id}.${extensionFor(media.kind)}")
                val size = telegram.downloadMedia(chatId, message.id, target.absolutePath)
                    .getOrThrow()
                _state.update {
                    it.copy(
                        downloaded = DownloadedMedia(
                            path = target.absolutePath,
                            mimeType = media.mimeType.ifBlank { "application/octet-stream" },
                            sizeBytes = size,
                        ),
                        error = null,
                    )
                }
                trimMediaCache()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                _state.update {
                    it.copy(error = error.message ?: "failed to download media")
                }
            }
        }
    }

    /** Clears the pending external open and closes the in-app photo viewer. */
    fun clearDownload() {
        _state.update { it.copy(downloaded = null, viewer = null) }
    }

    fun startVoiceRecording() {
        if (voiceRecorder.isRecording) return
        val file = File(File(cacheDir, "voice-out"), "voice-${System.currentTimeMillis()}.m4a")
        val started = voiceRecorder.start(file)
        if (started.isFailure) {
            _state.update {
                it.copy(sendError = started.exceptionOrNull()?.message ?: "microphone failed")
            }
            return
        }
        _state.update { it.copy(voice = VoiceRecordingUi(seconds = 0), sendError = null) }
        voiceTicker?.cancel()
        voiceTicker = viewModelScope.launch {
            while (true) {
                delay(250)
                val seconds = voiceRecorder.elapsedSeconds()
                _state.update { current ->
                    current.voice?.let { voice ->
                        current.copy(voice = voice.copy(seconds = seconds))
                    } ?: current
                }
                // Telegram caps voice notes at one hour; stop well before that.
                if (seconds >= 300) {
                    sendVoiceRecording()
                    break
                }
            }
        }
    }

    fun cancelVoiceRecording() {
        voiceTicker?.cancel()
        voiceTicker = null
        voiceRecorder.cancel()
        _state.update { it.copy(voice = null) }
    }

    fun sendVoiceRecording() {
        val active = _state.value.voice ?: return
        voiceTicker?.cancel()
        voiceTicker = null
        val recorded = voiceRecorder.stop()
        _state.update { it.copy(voice = null) }
        if (recorded == null) {
            _state.update { it.copy(sendError = "recording was too short") }
            return
        }
        val temporaryId = -System.currentTimeMillis()
        val optimistic = Message(
            id = temporaryId,
            chatId = chatId,
            senderId = null,
            sentAt = System.currentTimeMillis() / 1000L,
            text = "",
            outgoing = true,
            status = MessageStatus.SENDING,
            replyTo = _state.value.replyingTo?.id,
            media = MediaRef(
                id = "local-$temporaryId",
                kind = MediaKind.VOICE,
                sizeBytes = File(recorded.path).length(),
                mimeType = "audio/mp4",
                durationSecs = recorded.durationSecs.coerceAtLeast(active.seconds),
            ),
        )
        _state.update { it.copy(messages = listOf(optimistic) + it.messages, sending = true) }
        viewModelScope.launch {
            try {
                telegram.sendVoice(
                    chatId,
                    recorded.path,
                    recorded.durationSecs.coerceAtLeast(1),
                ).getOrThrow()
                _state.update { current ->
                    current.copy(
                        messages = current.messages.filterNot { it.id == temporaryId },
                        sending = false,
                    )
                }
                loadInitial()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                _state.update { current ->
                    current.copy(
                        messages = current.messages.map {
                            if (it.id == temporaryId) it.copy(status = MessageStatus.FAILED) else it
                        },
                        sending = false,
                        sendError = error.message ?: "voice message was not sent",
                    )
                }
            } finally {
                File(recorded.path).delete()
            }
        }
    }

    /**
     * Queues preview downloads for media messages of the current page window.
     * Ids are requested once per conversation session and [ThumbnailStore]
     * deduplicates concurrent downloads, so repeated page loads are cheap.
     */
    fun requestThumbnails(messages: List<Message>) {
        val known = _state.value.thumbnails
        for (message in messages) {
            val media = message.media ?: continue
            if (message.id <= 0 || !media.kind.hasPreview) continue
            if (known.containsKey(message.id)) continue
            if (!requestedThumbnails.add(message.id)) continue
            viewModelScope.launch {
                val path = try {
                    thumbnailStore.ensure(message)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Throwable) {
                    null
                }
                if (path != null) {
                    _state.update { current ->
                        current.copy(thumbnails = current.thumbnails + (message.id to path))
                    }
                }
            }
        }
    }

    /**
     * Warms previews for the media of a freshly loaded page. The page size is
     * small (the whole in-memory window is capped), and [ThumbnailStore] limits
     * concurrency to three downloads, so a media-heavy chat fills in gradually
     * without blocking the UI. Already requested ids are skipped.
     */
    private fun prefetchThumbnails(messages: List<Message>) {
        val candidates = messages.filter { message ->
            message.id > 0 && message.media?.kind?.hasPreview == true
        }
        if (candidates.isNotEmpty()) requestThumbnails(candidates)
    }

    /**
     * Opens media on tap: photos and animations get the in-app viewer, every
     * other kind keeps the existing "download and open externally" flow.
     */
    fun openMedia(message: Message) {
        val media = message.media ?: return
        if (message.id <= 0) return
        when (media.kind) {
            MediaKind.PHOTO, MediaKind.ANIMATION -> openPhotoViewer(message)
            MediaKind.VIDEO, MediaKind.VIDEO_NOTE -> openVideoViewer(message)
            else -> download(message)
        }
    }

    private fun openPhotoViewer(message: Message) {
        val media = message.media ?: return
        viewModelScope.launch {
            try {
                val directory = File(cacheDir, "full/$chatId").apply { mkdirs() }
                val target = File(directory, "${message.id}.${extensionFor(media.kind)}")
                if (!target.isFile || target.length() == 0L) {
                    telegram.downloadMedia(chatId, message.id, target.absolutePath).getOrThrow()
                }
                _state.update {
                    it.copy(
                        viewer = ViewerMedia(
                            path = target.absolutePath,
                            mimeType = media.mimeType.ifBlank { "image/jpeg" },
                            messageId = message.id,
                            width = media.width,
                            height = media.height,
                        ),
                        error = null,
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                _state.update {
                    it.copy(error = error.message ?: "failed to download media")
                }
            }
        }
    }

    fun closeViewer() {
        _state.update { it.copy(viewer = null) }
    }

    /** Downloads the full file for a media message; cached under `full/<chatId>`. */
    private suspend fun ensureFullFile(message: Message): File? {
        val media = message.media ?: return null
        val directory = File(cacheDir, "full/$chatId").apply { mkdirs() }
        val target = File(directory, "${message.id}.${extensionFor(media.kind)}")
        if (target.isFile && target.length() > 0L) {
            _state.update { it.copy(mediaFiles = it.mediaFiles + (message.id to target.absolutePath)) }
            return target
        }
        val file = try {
            telegram.downloadMedia(chatId, message.id, target.absolutePath).getOrThrow()
            target.takeIf { it.isFile && it.length() > 0L }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            null
        }
        if (file != null) {
            _state.update { it.copy(mediaFiles = it.mediaFiles + (message.id to file.absolutePath)) }
            trimMediaCache()
        }
        return file
    }

    /** Keeps the media cache inside the configured disk quota. */
    private fun trimMediaCache() {
        val quota = mediaCache.quotaBytes
        if (quota <= 0L) return
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { MediaCache.evict(cacheDir, quota) }
        }
    }

    private fun openVideoViewer(message: Message) {
        val media = message.media ?: return
        viewModelScope.launch {
            val file = ensureFullFile(message)
            if (file == null) {
                _state.update { it.copy(error = "video could not be downloaded") }
                return@launch
            }
            _state.update {
                it.copy(
                    videoPlayback = VideoPlayback(
                        path = file.absolutePath,
                        mimeType = media.mimeType.ifBlank { "video/mp4" },
                        messageId = message.id,
                        round = media.kind == MediaKind.VIDEO_NOTE,
                    ),
                    error = null,
                )
            }
        }
    }

    fun closeVideoPlayback() {
        _state.update { it.copy(videoPlayback = null) }
    }

    /** Plays/pauses a voice message inline, downloading it first when needed. */
    private var voiceSpeed = 1f

    /** Cycles the voice playback rate: 1x → 1.5x → 2x → 1x. */
    fun cycleVoiceSpeed() {
        voiceSpeed = when (voiceSpeed) {
            1f -> 1.5f
            1.5f -> 2f
            else -> 1f
        }
        voicePlayer?.let { player ->
            runCatching { player.playbackParams = player.playbackParams.setSpeed(voiceSpeed) }
        }
        _state.update {
            it.copy(voicePlayback = it.voicePlayback?.copy(speed = voiceSpeed))
        }
    }

    fun toggleVoice(message: Message) {
        if (message.id <= 0) return
        val current = _state.value.voicePlayback
        val player = voicePlayer
        if (player != null && current?.messageId == message.id) {
            runCatching {
                if (player.isPlaying) player.pause() else player.start()
            }
            _state.update {
                it.copy(voicePlayback = current?.copy(playing = player.isPlaying))
            }
            return
        }
        stopVoicePlayback()
        viewModelScope.launch {
            val file = ensureFullFile(message)
            if (file == null) {
                _state.update { it.copy(error = "voice message could not be downloaded") }
                return@launch
            }
            try {
                val mp = android.media.MediaPlayer().apply {
                    setDataSource(file.absolutePath)
                    prepare()
                    start()
                }
                voicePlayer = mp
                runCatching { mp.playbackParams = mp.playbackParams.setSpeed(voiceSpeed) }
                mp.setOnCompletionListener { stopVoicePlayback() }
                _state.update {
                    it.copy(
                        voicePlayback = VoicePlayback(
                            messageId = message.id,
                            positionMs = 0L,
                            durationMs = mp.duration.toLong().coerceAtLeast(0L),
                            playing = true,
                            speed = voiceSpeed,
                        ),
                        error = null,
                    )
                }
                voiceProgressJob?.cancel()
                voiceProgressJob = viewModelScope.launch {
                    while (true) {
                        delay(200)
                        val active = voicePlayer ?: break
                        val position = runCatching { active.currentPosition.toLong() }.getOrDefault(0L)
                        _state.update { state ->
                            state.voicePlayback?.let { voice ->
                                state.copy(
                                    voicePlayback = voice.copy(
                                        positionMs = position,
                                        playing = active.isPlaying,
                                    ),
                                )
                            } ?: state
                        }
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                _state.update { it.copy(error = error.message ?: "voice message failed") }
            }
        }
    }

    private suspend fun loadFilters() {
        val raw = repository.filters()
        android.util.Log.d("AyuFilters", "raw=${raw?.length ?: -1}")
        if (raw == null) return
        val regexes = raw.lineSequence()
            .map(String::trim)
            .filter { it.isNotEmpty() && !it.startsWith("#") }
            .mapNotNull { pattern ->
                runCatching { Regex(pattern, RegexOption.IGNORE_CASE) }.getOrNull()
            }
            .toList()
        _state.update { it.copy(filterRegexes = regexes) }
        android.util.Log.d("AyuFilters", "compiled=${regexes.size}")
    }

    fun revealFiltered(message: Message) {
        _state.update { it.copy(revealedFiltered = it.revealedFiltered + message.id) }
    }

    fun startSelection(message: Message) {
        if (message.id <= 0) return
        _state.update { it.copy(selectedIds = it.selectedIds + message.id) }
    }

    fun toggleSelected(message: Message) {
        if (message.id <= 0) return
        _state.update {
            val next = if (message.id in it.selectedIds) {
                it.selectedIds - message.id
            } else {
                it.selectedIds + message.id
            }
            it.copy(selectedIds = next)
        }
    }

    /** Adds every loaded message with a server id to the current selection. */
    fun selectAll() {
        _state.update { current ->
            val ids = current.messages.filter { it.id > 0 }.map { it.id }.toSet()
            current.copy(selectedIds = current.selectedIds + ids)
        }
    }

    fun clearSelection() {
        _state.update { it.copy(selectedIds = emptySet()) }
    }

    fun deleteSelected() {
        val ids = _state.value.selectedIds
        if (ids.isEmpty()) return
        viewModelScope.launch {
            var failed = 0
            for (id in ids) {
                val result = telegram.deleteMessage(chatId, id)
                if (result.isFailure) failed += 1
            }
            _state.update { current ->
                current.copy(
                    messages = current.messages.filterNot { it.id in ids },
                    selectedIds = emptySet(),
                    sendError = if (failed > 0) "Some messages were not deleted ($failed)" else null,
                )
            }
        }
    }

    fun forwardSelected(toChatId: Long) {
        val ids = _state.value.selectedIds
        if (ids.isEmpty()) return
        viewModelScope.launch {
            try {
                telegram.forwardMessages(chatId, toChatId, ids.toList()).getOrThrow()
                _state.update { it.copy(selectedIds = emptySet(), notice = "Переслано") }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                _state.update { it.copy(sendError = error.message ?: "forward failed") }
            }
        }
    }

    /** Text of the selected messages, oldest first, for clipboard copy. */
    fun selectedText(): String {
        val ids = _state.value.selectedIds
        return _state.value.messages
            .filter { it.id in ids && it.text.isNotBlank() }
            .sortedBy { it.id }
            .joinToString("\n") { it.text }
    }

    fun showEditHistory(message: Message) {
        if (message.id <= 0) return
        viewModelScope.launch {
            try {
                val history = repository.edits(chatId, message.id)
                _state.update {
                    it.copy(
                        editHistory = history.reversed(),
                        editHistoryMessageId = message.id,
                    )
                }
            } catch (_: Throwable) {
                _state.update { it.copy(editHistory = emptyList(), editHistoryMessageId = message.id) }
            }
        }
    }

    fun closeEditHistory() {
        _state.update { it.copy(editHistory = null, editHistoryMessageId = null) }
    }

    /** Puts a message's text back into the composer (AyuGram "Repeat"). */    fun repeatMessage(message: Message) {
        if (message.text.isBlank()) return
        _state.update { it.copy(draft = message.text, editing = null) }
    }

    /** Removes the message from this device only; the server copy is intact. */
    fun deleteLocally(message: Message) {
        if (message.id <= 0) return
        viewModelScope.launch {
            try {
                repository.deleteLocally(chatId, message.id)
                _state.update { current ->
                    current.copy(messages = current.messages.filterNot { it.id == message.id })
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                _state.update { it.copy(error = error.message ?: "message was not removed") }
            }
        }
    }

    /**
     * Downloads the media and publishes it to the system gallery through
     * MediaStore. Available on Android 10+ without storage permissions.
     */
    fun saveToGallery(message: Message) {
        val media = message.media ?: return
        if (message.id <= 0) return
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.Q) {
            _state.update { it.copy(error = "saving to the gallery needs Android 10 or newer") }
            return
        }
        viewModelScope.launch {
            try {
                val file = ensureFullFile(message)
                if (file == null) {
                    _state.update { it.copy(error = "media could not be downloaded") }
                    return@launch
                }
                val isVideo = media.kind == MediaKind.VIDEO ||
                    media.kind == MediaKind.VIDEO_NOTE ||
                    media.kind == MediaKind.ANIMATION
                val isVisual = isVideo || media.kind == MediaKind.PHOTO
                val collection = when {
                    isVideo -> android.provider.MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                    isVisual -> android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                    else -> android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI
                }
                val mime = media.mimeType.ifBlank {
                    when {
                        isVideo -> "video/mp4"
                        isVisual -> "image/jpeg"
                        else -> "application/octet-stream"
                    }
                }
                val values = android.content.ContentValues().apply {
                    put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, file.name)
                    put(android.provider.MediaStore.MediaColumns.MIME_TYPE, mime)
                    put(
                        android.provider.MediaStore.MediaColumns.RELATIVE_PATH,
                        when {
                            isVideo -> "Movies/AyuRust"
                            isVisual -> "Pictures/AyuRust"
                            else -> "Download/AyuRust"
                        },
                    )
                }
                val resolver = context.contentResolver
                val uri = resolver.insert(collection, values)
                    ?: throw IllegalStateException("MediaStore rejected the file")
                resolver.openOutputStream(uri)?.use { output ->
                    file.inputStream().use { input -> input.copyTo(output) }
                } ?: throw IllegalStateException("MediaStore output stream is unavailable")
                _state.update {
                    it.copy(notice = if (isVisual) "Saved to gallery" else "Saved to Downloads")
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                _state.update { it.copy(error = error.message ?: "could not save to the gallery") }
            }
        }
    }

    /** Schedules the current draft; Telegram delivers it after [delaySeconds]. */
    fun scheduleSend(text: String, delaySeconds: Long) {
        val body = text.trim()
        if (body.isEmpty()) return
        val sendAt = System.currentTimeMillis() / 1_000 + delaySeconds.coerceAtLeast(60)
        viewModelScope.launch {
            try {
                telegram.scheduleMessage(chatId, body, null, sendAt).getOrThrow()
                repository.setDraft(chatId, "")
                _state.update {
                    it.copy(draft = "", replyingTo = null, notice = "Scheduled")
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                _state.update {
                    it.copy(sendError = error.message ?: "message was not scheduled")
                }
            }
        }
    }

    /** Opens the scheduled-messages dialog and loads its contents. */
    fun openScheduled() {
        _state.update { it.copy(scheduledOpen = true) }
        if (!_state.value.scheduledLoading) loadScheduled()
    }

    /** Closes the scheduled-messages dialog; the rows stay cached for next time. */
    fun closeScheduled() {
        _state.update { it.copy(scheduledOpen = false) }
    }

    /** Cancels the given scheduled messages, then refreshes the dialog. */
    fun cancelScheduled(ids: List<Long>) {
        if (ids.isEmpty()) return
        _state.update { it.copy(scheduledLoading = true, scheduledError = null) }
        viewModelScope.launch {
            try {
                telegram.deleteScheduled(chatId, ids).getOrThrow()
                _state.update { current ->
                    current.copy(
                        scheduled = current.scheduled.filterNot { it.id in ids },
                        messages = current.messages.filterNot { it.id in ids },
                    )
                }
                loadScheduled()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                _state.update {
                    it.copy(
                        scheduledLoading = false,
                        scheduledError = error.message ?: "scheduled message was not cancelled",
                    )
                }
            }
        }
    }

    /** Refreshes [scheduled] from Telegram, soonest first. */
    private fun loadScheduled() {
        _state.update { it.copy(scheduledLoading = true, scheduledError = null) }
        viewModelScope.launch {
            try {
                val scheduled = telegram.scheduledMessages(chatId).getOrThrow()
                _state.update {
                    it.copy(
                        scheduled = scheduled.sortedBy { message -> message.sentAt },
                        scheduledLoading = false,
                        scheduledError = null,
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                _state.update {
                    it.copy(
                        scheduledLoading = false,
                        scheduledError = error.message ?: "could not load scheduled messages",
                    )
                }
            }
        }
    }

    /** Mutes/unmutes this chat on the server; the list refreshes on the next poll. */
    /** Sends the draft as soon as the peer comes online. */
    fun sendWhenOnline(text: String) {
        val body = text.trim()
        if (body.isEmpty()) return
        viewModelScope.launch {
            telegram.sendWhenOnline(chatId, body, _state.value.replyingTo?.id)
                .onSuccess {
                    _state.update {
                        it.copy(
                            draft = "",
                            replyingTo = null,
                            notice = "Will be sent when online",
                        )
                    }
                    repository.setDraft(chatId, "")
                }
                .onFailure { error ->
                    _state.update { it.copy(sendError = error.message ?: "send failed") }
                }
        }
    }

    /** Toggles the "send without sound" mode for this chat. */
    fun toggleSilentSend() {
        val next = !_state.value.silentSend
        _state.update { it.copy(silentSend = next) }
        viewModelScope.launch {
            repository.saveSetting("silent.$chatId", next.toString())
        }
    }

    fun setMuted(muted: Boolean) {
        viewModelScope.launch {
            try {
                telegram.setMuted(chatId, muted).getOrThrow()
                _state.update {
                    it.copy(notice = if (muted) "Muted" else "Unmuted")
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                _state.update { it.copy(error = error.message ?: "could not change mute") }
            }
        }
    }

    /** Transcribes a voice message on the server. */
    fun transcribe(message: Message) {
        if (message.id <= 0) return
        viewModelScope.launch {
            try {
                val text = telegram.transcribeAudio(chatId, message.id).getOrThrow()
                if (text.isBlank()) {
                    _state.update { it.copy(notice = "Still transcribing…") }
                } else {
                    _state.update {
                        it.copy(transcriptions = it.transcriptions + (message.id to text))
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                _state.update { it.copy(error = error.message ?: "transcription failed") }
            }
        }
    }

    /** Translates a message into the system language (or English). */
    fun translate(message: Message) {
        if (message.id <= 0 || message.text.isBlank()) return
        val target = java.util.Locale.getDefault().language.ifBlank { "en" }
        viewModelScope.launch {
            try {
                val translated = telegram.translateMessage(chatId, message.id, target)
                    .getOrThrow()
                _state.update {
                    it.copy(translations = it.translations + (message.id to translated))
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                _state.update {
                    it.copy(error = error.message ?: "translation failed")
                }
            }
        }
    }

    fun toggleStickerPanel() {
        val opening = !_state.value.stickerPanelOpen
        _state.update { it.copy(stickerPanelOpen = opening) }
        if (opening && _state.value.stickers.isEmpty() && !_state.value.stickersLoading) {
            loadStickers()
        }
    }

    /** Loads recent stickers once and fetches static previews with a small pool. */
    private fun loadStickers() {
        _state.update { it.copy(stickersLoading = true, stickerError = null) }
        viewModelScope.launch {
            try {
                val stickers = telegram.recentStickers().getOrThrow()
                _state.update { it.copy(stickers = stickers, stickersLoading = false) }
                val directory = File(cacheDir, "stickers").apply { mkdirs() }
                val permits = kotlinx.coroutines.sync.Semaphore(4)
                stickers.forEach { sticker ->
                    val target = File(directory, "${sticker.id}.webp")
                    if (target.isFile && target.length() > 0) {
                        _state.update {
                            it.copy(stickerThumbs = it.stickerThumbs + (sticker.id to target.absolutePath))
                        }
                    } else if (!sticker.animated) {
                        viewModelScope.launch {
                            permits.withPermit {
                                val downloaded = telegram
                                    .downloadStickerThumb(sticker.id, target.absolutePath)
                                    .isSuccess
                                if (downloaded) {
                                    _state.update {
                                        it.copy(
                                            stickerThumbs = it.stickerThumbs +
                                                (sticker.id to target.absolutePath),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                _state.update {
                    it.copy(
                        stickersLoading = false,
                        stickerError = error.message ?: "could not load stickers",
                    )
                }
            }
        }
    }

    fun sendSticker(sticker: com.ayurust.data.model.Sticker) {
        if (_state.value.sending) return
        _state.update { it.copy(sending = true, stickerPanelOpen = false, sendError = null) }
        viewModelScope.launch {
            try {
                telegram.sendSticker(chatId, sticker.id).getOrThrow()
                loadInitial()
                _state.update { it.copy(sending = false) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                _state.update {
                    it.copy(sending = false, sendError = error.message ?: "sticker was not sent")
                }
            }
        }
    }

    /** Pins or unpins a message and refreshes the pinned-message bar. */
    fun setPinnedMessage(message: Message, pinned: Boolean) {
        if (message.id <= 0) return
        viewModelScope.launch {
            try {
                val updated = telegram.pinMessage(chatId, message.id, pinned).getOrThrow()
                _state.update { it.copy(pinned = updated) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                _state.update {
                    it.copy(error = error.message ?: "could not change the pinned message")
                }
            }
        }
    }

    fun openSearch() {
        _state.update { it.copy(searchOpen = true, searchError = null) }
    }

    fun closeSearch() {
        searchJob?.cancel()
        _state.update {
            it.copy(
                searchOpen = false,
                searchQuery = "",
                searchResults = emptyList(),
                searchLoading = false,
                searchError = null,
                searchFilter = "text",
            )
        }
    }

    /** Switches the in-chat search between text and media kinds. */
    fun setSearchFilter(filter: String) {
        _state.update { it.copy(searchFilter = filter) }
        runSearch(_state.value.searchQuery, filter)
    }

    /** Debounced in-chat search backed by `messages.search`. */
    fun updateSearch(query: String) {
        _state.update { it.copy(searchQuery = query, searchError = null) }
        runSearch(query, _state.value.searchFilter)
    }

    private fun runSearch(query: String, filter: String) {
        searchJob?.cancel()
        if (query.isBlank() && filter == "text") {
            _state.update { it.copy(searchResults = emptyList(), searchLoading = false) }
            return
        }
        searchJob = viewModelScope.launch {
            delay(300)
            _state.update { it.copy(searchLoading = true) }
            try {
                val results = if (filter == "text") {
                    telegram.searchInChat(chatId, query.trim()).getOrThrow()
                } else {
                    telegram.searchMedia(chatId, filter, query.trim()).getOrThrow()
                }
                _state.update { it.copy(searchResults = results, searchLoading = false) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                _state.update {
                    it.copy(
                        searchLoading = false,
                        searchError = error.message ?: "search failed",
                    )
                }
            }
        }
    }

    /**
     * Scrolls to a message found by search. Older messages are pulled page by
     * page until the id is inside the window; if Telegram has no more history
     * the jump is refused instead of pretending the row exists.
     */
    fun jumpToMessage(message: Message) {
        if (message.id <= 0) return
        closeSearch()
        viewModelScope.launch {
            var target = _state.value.messages.indexOfFirst { it.id == message.id }
            var pages = 0
            while (target < 0 && pages < 8 && !_state.value.remoteExhausted) {
                val before = nextBeforeId ?: break
                val fetched = telegram.fetchHistory(chatId, pageSize, before)
                    .getOrDefault(emptyList())
                rememberPolls(fetched)
                rememberGroups(fetched)
                val page = repository.loadPage(chatId, before, pageSize)
                nextBeforeId = page.messages.lastOrNull()?.id ?: before
                val merged = withServerMetadata(_state.value.messages + page.messages)
                    .distinctBy { it.id }
                    .sortedByDescending { it.id }
                _state.update {
                    it.copy(
                        messages = merged,
                        remoteExhausted = fetched.isEmpty(),
                        reachedStart = page.reachedStart && fetched.isEmpty(),
                    )
                }
                target = merged.indexOfFirst { it.id == message.id }
                pages += 1
                if (fetched.isEmpty()) break
            }
            if (target < 0) {
                _state.update {
                    it.copy(searchError = "Message is not in the loaded window")
                }
                return@launch
            }
            _state.update {
                it.copy(highlightedId = message.id, jumpRequest = it.jumpRequest + 1)
            }
            delay(2_500)
            _state.update { current ->
                if (current.highlightedId == message.id) {
                    current.copy(highlightedId = null)
                } else {
                    current
                }
            }
        }
    }

    /**
     * Sends any picked file. Videos get duration/dimension metadata so Telegram
     * shows a streaming player; other files are sent as documents.
     */
    fun sendFile(
        uri: android.net.Uri,
        resolver: android.content.ContentResolver,
        isVideo: Boolean,
    ) {
        if (_state.value.sending) return
        _state.update { it.copy(sending = true, sendError = null) }
        viewModelScope.launch {
            val directory = File(cacheDir, "outbox").apply { mkdirs() }
            val mime = runCatching { resolver.getType(uri) }.getOrNull()
                ?: if (isVideo) "video/mp4" else "application/octet-stream"
            val extension = mime.substringAfter('/', "bin").replace(Regex("[^a-zA-Z0-9]"), "")
                .ifBlank { "bin" }
            val target = File(directory, "file-${System.currentTimeMillis()}.$extension")
            try {
                val copied = withContext(Dispatchers.IO) {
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
                telegram.sendFile(
                    chatId = chatId,
                    path = target.absolutePath,
                    caption = _state.value.draft.trim(),
                    isVideo = isVideo,
                    durationSecs = durationSecs,
                    width = width,
                    height = height,
                    mimeType = mime,
                ).getOrThrow()
                repository.setDraft(chatId, "")
                _state.update { it.copy(draft = "", notice = "File sent") }
                loadInitial()
                _state.update { it.copy(sending = false) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                _state.update {
                    it.copy(sending = false, sendError = error.message ?: "file was not sent")
                }
            } finally {
                withContext(Dispatchers.IO) { target.delete() }
            }
        }
    }

    fun stopVoicePlayback() {
        voiceProgressJob?.cancel()
        voiceProgressJob = null
        voicePlayer?.let { player ->
            runCatching { player.stop() }
            runCatching { player.release() }
        }
        voicePlayer = null
        if (_state.value.voicePlayback != null) {
            _state.update { it.copy(voicePlayback = null) }
        }
    }

    override fun onCleared() {
        stopVoicePlayback()
        voiceRecorder.cancel()
        super.onCleared()
    }

    /**
     * Copies a photo picked through `GetContent` into the chat cache and sends
     * it as a photo. The caller supplies the resolver because the ViewModel has
     * no `Context`; the copied file never leaves app-private storage.
     */
    fun sendPhoto(uri: Uri, resolver: ContentResolver) {
        if (_state.value.sending) return
        val caption = _state.value.draft.trim()
        _state.update { it.copy(sending = true, sendError = null) }
        viewModelScope.launch {
            val directory = File(cacheDir, "outbox").apply { mkdirs() }
            val mime = runCatching { resolver.getType(uri) }.getOrNull() ?: "image/jpeg"
            val target = File(directory, "photo-${System.currentTimeMillis()}.${extensionForMime(mime)}")
            try {
                val copied = withContext(Dispatchers.IO) {
                    resolver.openInputStream(uri)?.use { input ->
                        target.outputStream().use { output -> input.copyTo(output) }
                    }
                    target.length()
                }
                check(copied > 0L) { "could not read the selected image" }
                telegram.sendPhoto(chatId, target.absolutePath, caption).getOrThrow()
                if (caption.isNotEmpty()) {
                    draftJob?.cancel()
                    _state.update { it.copy(draft = "") }
                    repository.setDraft(chatId, "")
                }
                loadInitial()
                _state.update { it.copy(sending = false) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                _state.update {
                    it.copy(sending = false, sendError = error.message ?: "photo was not sent")
                }
            } finally {
                target.delete()
            }
        }
    }

    /**
     * Copies 2..10 picked photos into the chat cache on IO, sends them as one
     * album and reloads the page. The caller supplies the resolver because the
     * ViewModel has no `Context`; temporary copies never leave app storage and
     * are deleted when the upload finishes.
     */
    fun sendAlbum(uris: List<Uri>, resolver: ContentResolver, caption: String) {
        if (_state.value.sending) return
        if (uris.size !in 2..10) {
            _state.update { it.copy(sendError = "an album needs between 2 and 10 photos") }
            return
        }
        val trimmedCaption = caption.trim()
        _state.update { it.copy(sending = true, sendError = null) }
        viewModelScope.launch {
            val directory = File(cacheDir, "outbox").apply { mkdirs() }
            val stamp = System.currentTimeMillis()
            val targets = mutableListOf<File>()
            try {
                val copied = withContext(Dispatchers.IO) {
                    uris.mapIndexed { index, uri ->
                        val mime = runCatching { resolver.getType(uri) }.getOrNull()
                            ?: "image/jpeg"
                        val target = File(
                            directory,
                            "album-$stamp-$index.${extensionForMime(mime)}",
                        )
                        resolver.openInputStream(uri)?.use { input ->
                            target.outputStream().use { output -> input.copyTo(output) }
                        }
                        targets += target
                        target
                    }
                }
                check(copied.all { it.length() > 0L }) { "could not read the selected images" }
                val sent = telegram.sendAlbum(
                    chatId,
                    copied.map { it.absolutePath },
                    trimmedCaption,
                ).getOrThrow()
                rememberGroups(sent)
                if (trimmedCaption.isNotEmpty()) {
                    draftJob?.cancel()
                    _state.update { it.copy(draft = "") }
                    repository.setDraft(chatId, "")
                }
                loadInitial()
                _state.update { it.copy(sending = false) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                _state.update {
                    it.copy(sending = false, sendError = error.message ?: "album was not sent")
                }
            } finally {
                targets.forEach { it.delete() }
            }
        }
    }

    /**
     * Sends a video note produced by the recorder module. The file lives in the
     * app cache; it is deleted after the upload so the cache cannot grow without
     * bound, which also means a failed upload cannot be retried from here.
     */
    fun sendVideoNote(path: String, width: Int, height: Int, durationSecs: Int) {
        if (_state.value.sending) return
        val file = File(path)
        if (!file.isFile) {
            _state.update { it.copy(sendError = "recorded video is gone") }
            return
        }
        val temporaryId = -System.currentTimeMillis()
        val optimistic = Message(
            id = temporaryId,
            chatId = chatId,
            senderId = null,
            sentAt = System.currentTimeMillis() / 1_000,
            text = "",
            outgoing = true,
            status = MessageStatus.SENDING,
            replyTo = _state.value.replyingTo?.id,
            media = MediaRef(
                id = "local-$temporaryId",
                kind = MediaKind.VIDEO_NOTE,
                sizeBytes = file.length(),
                mimeType = "video/mp4",
                width = width,
                height = height,
                durationSecs = durationSecs,
            ),
        )
        _state.update {
            it.copy(
                messages = (listOf(optimistic) + it.messages).take(maxInMemory),
                sending = true,
                sendError = null,
                replyingTo = null,
            )
        }
        viewModelScope.launch {
            try {
                telegram.sendVideoNote(chatId, path, width, height, durationSecs).getOrThrow()
                loadInitial()
                _state.update { it.copy(sending = false) }
                prefetchThumbnails(_state.value.messages)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                _state.update { current ->
                    current.copy(
                        messages = current.messages.map {
                            if (it.id == temporaryId) it.copy(status = MessageStatus.FAILED) else it
                        },
                        sending = false,
                        sendError = error.message ?: "video message was not sent",
                    )
                }
            } finally {
                file.delete()
            }
        }
    }

    private fun extensionFor(kind: MediaKind): String = when (kind) {
        MediaKind.PHOTO -> "jpg"
        MediaKind.VIDEO -> "mp4"
        MediaKind.VIDEO_NOTE -> "mp4"
        MediaKind.ANIMATION -> "mp4"
        MediaKind.VOICE -> "ogg"
        MediaKind.AUDIO -> "mp3"
        MediaKind.STICKER -> "webp"
        MediaKind.DOCUMENT -> "bin"
    }

    private fun extensionForMime(mimeType: String): String = when (mimeType.lowercase()) {
        "image/png" -> "png"
        "image/webp" -> "webp"
        "image/gif" -> "gif"
        "image/heic", "image/heif" -> "heic"
        else -> "jpg"
    }

    fun send(text: String) {
        val body = text.trim()
        if (body.isEmpty() || _state.value.sending) return
        draftJob?.cancel()
        val replyTo = _state.value.replyingTo?.id
        val temporaryId = -System.currentTimeMillis()
        val optimistic = Message(
            id = temporaryId,
            chatId = chatId,
            senderId = null,
            sentAt = System.currentTimeMillis() / 1_000,
            text = body,
            outgoing = true,
            status = MessageStatus.SENDING,
            replyTo = replyTo,
            media = null,
        )
        _state.update {
            it.copy(
                messages = (listOf(optimistic) + it.messages).take(maxInMemory),
                sending = true,
                sendError = null,
                draft = "",
                replyingTo = null,
            )
        }
        viewModelScope.launch {
            repository.setDraft(chatId, "")
        }
        viewModelScope.launch {
            try {
                telegram.sendText(chatId, body, replyTo, _state.value.silentSend).getOrThrow()
                loadInitial()
                _state.update { it.copy(sending = false) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                _state.update { current ->
                    current.copy(
                        messages = current.messages.map {
                            if (it.id == temporaryId) it.copy(status = MessageStatus.FAILED) else it
                        },
                        sending = false,
                        sendError = error.message ?: "message was not sent",
                    )
                }
            }
        }
    }

    /**
     * Sends a poll or quiz. The optimistic bubble carries the answers; voter
     * counts are replaced by the server row after the page reload.
     */
    fun sendPoll(
        question: String,
        options: List<String>,
        quiz: Boolean = false,
        correct: Int? = null,
        multiple: Boolean = false,
    ) {
        val prompt = question.trim()
        val answers = options.map { it.trim() }.filter { it.isNotEmpty() }
        if (prompt.isEmpty() || answers.size !in 2..10 || _state.value.sending) return
        val temporaryId = -System.currentTimeMillis()
        val optimistic = Message(
            id = temporaryId,
            chatId = chatId,
            senderId = null,
            sentAt = System.currentTimeMillis() / 1_000,
            text = "",
            outgoing = true,
            status = MessageStatus.SENDING,
            replyTo = null,
            media = null,
            poll = Poll(
                id = 0,
                question = prompt,
                options = answers.map { PollOption(text = it, voters = 0) },
                totalVoters = 0,
                closed = false,
                quiz = quiz,
            ),
        )
        _state.update {
            it.copy(
                messages = (listOf(optimistic) + it.messages).take(maxInMemory),
                sending = true,
                sendError = null,
            )
        }
        viewModelScope.launch {
            try {
                val sent = telegram
                    .sendPoll(chatId, prompt, answers, multiple, quiz, correct)
                    .getOrThrow()
                rememberPolls(listOf(sent))
                loadInitial()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                _state.update { current ->
                    current.copy(
                        messages = current.messages.map {
                            if (it.id == temporaryId) it.copy(status = MessageStatus.FAILED) else it
                        },
                        sending = false,
                        sendError = error.message ?: "poll was not sent",
                    )
                }
            }
        }
    }

    /**
     * Registers a vote and reloads the page. The bubble switches immediately;
     * a failure restores the previous counts.
     */
    /** Presses an inline keyboard button; callback answers surface as a notice. */
    fun pressInlineButton(message: Message, button: InlineButton) {
        val callback = button.kind as? InlineButtonKind.Callback ?: return
        if (message.id <= 0) return
        viewModelScope.launch {
            telegram.pressCallback(chatId, message.id, callback.data)
                .onSuccess { answer ->
                    answer.url?.let(::openExternalUrl)
                    val text = answer.message
                    if (!text.isNullOrBlank()) {
                        _state.update { it.copy(notice = text) }
                    }
                }
                .onFailure { error ->
                    _state.update {
                        it.copy(notice = error.message ?: "Button is unavailable")
                    }
                }
        }
    }

    private fun openExternalUrl(url: String) {
        if (url.isBlank()) return
        runCatching {
            context.startActivity(
                Intent(Intent.ACTION_VIEW, Uri.parse(url))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
    }

    fun votePoll(message: Message, optionIndex: Int) {
        val poll = message.poll ?: return
        if (message.id <= 0 || poll.closed || optionIndex !in poll.options.indices) return
        val previous = poll
        val options = poll.options.mapIndexed { index, option ->
            val added = if (index == optionIndex) 1 else 0
            val removed = if (previous.chosen == index) 1 else 0
            option.copy(voters = (option.voters + added - removed).coerceAtLeast(0))
        }
        val optimistic = poll.copy(
            chosen = optionIndex,
            options = options,
            totalVoters = (poll.totalVoters + if (previous.chosen == null) 1 else 0)
                .coerceAtLeast(0),
        )
        _state.update { current ->
            current.copy(
                messages = current.messages.map {
                    if (it.id == message.id) it.copy(poll = optimistic) else it
                },
            )
        }
        viewModelScope.launch {
            try {
                val updated = telegram.votePoll(chatId, message.id, optionIndex).getOrThrow()
                rememberPolls(listOf(updated))
                loadInitial()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                _state.update { current ->
                    current.copy(
                        messages = current.messages.map {
                            if (it.id == message.id) it.copy(poll = previous) else it
                        },
                        sendError = error.message ?: "vote was not sent",
                    )
                }
            }
        }
    }

    /** Shares a static location pin composed from the device or manual input. */
    fun sendLocation(latitude: Double, longitude: Double) {
        if (!latitude.isFinite() || !longitude.isFinite() ||
            latitude !in -90.0..90.0 || longitude !in -180.0..180.0
        ) {
            _state.update { it.copy(sendError = "Invalid coordinates") }
            return
        }
        if (_state.value.sending) return
        val temporaryId = -System.currentTimeMillis()
        val label = "📍 " + String.format(Locale.US, "%.5f, %.5f", latitude, longitude)
        val optimistic = Message(
            id = temporaryId,
            chatId = chatId,
            senderId = null,
            sentAt = System.currentTimeMillis() / 1_000,
            text = label,
            outgoing = true,
            status = MessageStatus.SENDING,
            replyTo = null,
            media = null,
        )
        _state.update {
            it.copy(
                messages = (listOf(optimistic) + it.messages).take(maxInMemory),
                sending = true,
                sendError = null,
            )
        }
        viewModelScope.launch {
            try {
                telegram.sendLocation(chatId, latitude, longitude).getOrThrow()
                loadInitial()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                _state.update { current ->
                    current.copy(
                        messages = current.messages.map {
                            if (it.id == temporaryId) it.copy(status = MessageStatus.FAILED) else it
                        },
                        sending = false,
                        sendError = error.message ?: "location was not sent",
                    )
                }
            }
        }
    }

    /** Merges the newest local page after the foreground update poller ran. */
    fun refreshLocal() {
        if (_state.value.loading) return
        viewModelScope.launch {
            try {
                val page = repository.loadPage(chatId, null, pageSize)
                // A live poll arrives as an empty local row; fetch the server
                // copy once so its question and counts can be joined in. New
                // photos need the same refresh to recover their album id,
                // which SQLite does not persist.
                val blank = page.messages.filter { message ->
                    message.id > 0 && message.poll == null &&
                        message.text.isBlank() && message.media == null &&
                        probedBlankMessages.add(message.id)
                }
                val newestKnown = _state.value.messages.firstOrNull()?.id ?: 0
                val newPhotos = page.messages.any { message ->
                    message.id > newestKnown && message.groupedId == null &&
                        message.media?.kind == MediaKind.PHOTO
                }
                if (blank.isNotEmpty() || newPhotos) {
                    telegram.fetchHistory(chatId, pageSize).getOrNull()?.let { fetched ->
                        rememberPolls(fetched)
                        rememberGroups(fetched)
                    }
                }
                _state.update { current ->
                    val existing = current.messages.associateBy { it.id }
                    val merged = withServerMetadata(page.messages + current.messages)
                        .distinctBy { it.id }
                        .sortedByDescending { it.id }
                        .take(maxInMemory)
                        .map { message ->
                            if (message.poll != null) {
                                message
                            } else {
                                existing[message.id]?.poll
                                    ?.let { poll -> message.copy(poll = poll) }
                                    ?: message
                            }
                        }
                    current.copy(messages = merged)
                }
                prefetchThumbnails(page.messages)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                // Keep the visible history; a later poll will retry.
            }
        }
    }

    fun loadOlder() {
        val current = _state.value
        if (!initialLoaded || loadingOlder || current.windowLimitReached || current.remoteExhausted) return
        if (current.messages.size >= maxInMemory) {
            _state.update { it.copy(windowLimitReached = true) }
            return
        }
        val before = nextBeforeId ?: return
        loadingOlder = true
        _state.update { it.copy(loadingOlder = true) }
        viewModelScope.launch {
            try {
                val fetched = telegram.fetchHistory(chatId, pageSize, before)
                    .getOrDefault(emptyList())
                rememberPolls(fetched)
                rememberGroups(fetched)
                val remoteEmpty = fetched.isEmpty()
                val page = repository.loadPage(chatId, before, pageSize)
                nextBeforeId = page.messages.lastOrNull()?.id ?: before
                _state.update { current ->
                    val merged = (current.messages + withServerMetadata(page.messages))
                        .distinctBy { it.id }
                        .sortedByDescending { it.id }
                    current.copy(
                        messages = merged,
                        loadingOlder = false,
                        reachedStart = page.reachedStart && remoteEmpty,
                        remoteExhausted = remoteEmpty,
                        windowLimitReached = merged.size >= maxInMemory,
                    )
                }
                prefetchThumbnails(page.messages)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                _state.update {
                    it.copy(loadingOlder = false, error = error.message ?: "failed to load older messages")
                }
            } finally {
                loadingOlder = false
            }
        }
    }

    class Factory(
        private val repository: MessageRepository,
        private val telegram: TelegramRepository,
        private val chatId: Long,
        private val cacheDir: java.io.File,
        private val context: android.content.Context,
        private val initialMessageId: Long? = null,
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T =
            ChatViewModel(repository, telegram, chatId, cacheDir, context, initialMessageId) as T
    }

    private companion object {
        const val TYPING_INTERVAL_MS = 4_000L
    }
}
