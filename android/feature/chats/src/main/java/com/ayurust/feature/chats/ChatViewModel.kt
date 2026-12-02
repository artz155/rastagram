package com.ayurust.feature.chats

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.ayurust.data.cache.MediaCache
import com.ayurust.data.cache.MediaCacheSettings
import com.ayurust.data.model.CallbackAnswer
import com.ayurust.data.model.Contact
import com.ayurust.data.model.ContactCard
import com.ayurust.data.model.EntityKind
import com.ayurust.data.model.MediaKind
import com.ayurust.data.model.MediaRef
import com.ayurust.data.model.InlineButton
import com.ayurust.data.model.InlineButtonKind
import com.ayurust.data.model.Message
import com.ayurust.data.model.MessageStatus
import com.ayurust.data.model.Poll
import com.ayurust.data.model.PollOption
import com.ayurust.data.model.Reaction
import com.ayurust.data.model.Sticker
import com.ayurust.data.model.StickerPreview
import com.ayurust.data.model.StickerSet
import com.ayurust.data.repository.GhostRepository
import com.ayurust.data.repository.MessageRepository
import com.ayurust.data.repository.TelegramRepository
import com.ayurust.feature.chats.media.AutoDownloadPolicy
import com.ayurust.feature.chats.media.AutoDownloadSettings as AutoDownloadConfig
import com.ayurust.feature.chats.media.AutoDownloadTracker
import com.ayurust.feature.chats.media.NetworkKind
import com.ayurust.feature.chats.media.StickerThumbCache
import com.ayurust.feature.chats.media.ThumbnailStore
import com.ayurust.feature.chats.media.VoicePlaybackState
import com.ayurust.feature.chats.media.hasPreview
import com.ayurust.feature.chats.translate.OfflineTranslator
import com.ayurust.feature.chats.translate.TranslationConfig
import com.ayurust.feature.chats.translate.TranslationMode
import com.ayurust.feature.chats.translate.TranslationPolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.Locale

@Immutable
data class DownloadedMedia(
    val path: String,
    val mimeType: String,
    val sizeBytes: Long,
)

/**
 * A full-size photo opened inside the app instead of an external viewer.
 * [width] and [height] keep the viewer aspect ratio without decoding the file.
 */
@Immutable
data class ViewerMedia(
    val path: String,
    val mimeType: String,
    val messageId: Long,
    val width: Int? = null,
    val height: Int? = null,
)

/** A video or round video opened in the in-app player. */
@Immutable
data class VideoPlayback(
    val path: String,
    val mimeType: String,
    val messageId: Long,
    val round: Boolean,
)

/** Progress of the inline voice player. */
@Immutable
data class VoicePlayback(
    val messageId: Long,
    val positionMs: Long,
    val durationMs: Long,
    val playing: Boolean,
    /** 1.0, 1.5 or 2.0. */
    val speed: Float = 1f,
)

/**
 * How a translated bubble was produced: the detected source and requested
 * target language, plus whether the on-device engine handled it.
 */
@Immutable
data class TranslationOrigin(
    val sourceTag: String,
    val targetTag: String,
    val offline: Boolean,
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
    /** Message ids with a media transfer currently running in this chat. */
    val downloadingIds: Set<Long> = emptySet(),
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
    /**
     * Whether the account may post here. Channels hide the composer when the
     * server says the account is only a subscriber; the default keeps private
     * chats and groups writable until the check returns.
     */
    val canPost: Boolean = true,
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
    /** A multi-select "forward without author" pass is running. */
    val anonymousForwarding: Boolean = false,
    /**
     * Rules that apply to this chat; matching messages are collapsed. Empty when
     * `filters.in_chats` is off or the chat is outside `filters.chats`, so no
     * message is filtered.
     */
    val filterRegexes: List<Regex> = emptyList(),
    /** Configured filter scope; kept for the settings UI. */
    val filterConfig: FilterConfig = FilterConfig(),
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
    /** Server or on-device translations keyed by message id. */
    val translations: Map<Long, String> = emptyMap(),
    /** Provenance of each translation, used for the "offline · EN → RU" hint. */
    val translationOrigins: Map<Long, TranslationOrigin> = emptyMap(),
    /** Cached custom-emoji images keyed by Telegram document id. */
    val customEmojiPaths: Map<Long, String> = emptyMap(),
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
    /** Installed set whose grid is shown; null means the recent/fallback grid. */
    val activeStickerSetId: ULong? = null,
    /** Installed sticker sets shown by the manager opened from the panel. */
    val stickerSets: StickerSetsUiState = StickerSetsUiState(),
    /** Recently used emoji, newest first; drives the picker's first row. */
    val recentEmojis: List<String> = emptyList(),
    /** Recently sent stickers, newest first; drives the panel's top row. */
    val recentStickers: List<RecentSticker> = emptyList(),
    /** Modal text from a bot's callback answer; the screen shows it until OK. */
    val callbackAlert: String? = null,
    /**
     * Allow-listed link requested by a bot callback. The screen opens it and
     * clears it, so the ViewModel never touches the platform `Intent` layer.
     */
    val externalUrl: String? = null,
    /** Inline callback keys (`messageId:index`) whose request is still in flight. */
    val pendingInlineKeys: Set<String> = emptySet(),
)

/** One-shot effects of a bot's callback answer, already filtered by the allowlist. */
internal data class CallbackEffects(
    /** Modal text shown in an `AlertDialog` instead of a toast. */
    val alert: String? = null,
    /** Transient text for the existing notice/toast path. */
    val toast: String? = null,
    /** Link that passed the same scheme allowlist as inline URL buttons. */
    val url: String? = null,
)

/**
 * Maps a callback answer onto UI effects. Alerts are modal and must not also
 * appear as a toast; links are dropped unless they use an allowed scheme.
 */
internal fun callbackEffects(answer: CallbackAnswer): CallbackEffects {
    val message = answer.message?.trim()?.takeIf { it.isNotEmpty() }
    return CallbackEffects(
        alert = message?.takeIf { answer.alert },
        toast = message?.takeIf { !answer.alert },
        url = answer.url?.trim()?.takeIf { ExternalLinks.isAllowedExternalScheme(it) },
    )
}

/**
 * Stable identity of an inline button: its message id plus its flattened row
 * position (the order Telegram renders). Identity wins so two buttons with the
 * same text stay distinct; the content fallback covers copies made by reloads.
 */
internal fun inlineButtonKey(
    messageId: Long,
    rows: List<List<InlineButton>>,
    button: InlineButton,
): String? {
    val flat = rows.flatten()
    val index = flat.indexOfFirst { it === button }
        .takeIf { it >= 0 }
        ?: flat.indexOfFirst { sameInlineButton(it, button) }
    return if (index >= 0) "$messageId:$index" else null
}

private fun sameInlineButton(left: InlineButton, right: InlineButton): Boolean {
    if (left.text != right.text) return false
    val leftCallback = left.kind as? InlineButtonKind.Callback
    val rightCallback = right.kind as? InlineButtonKind.Callback
    return if (leftCallback != null && rightCallback != null) {
        leftCallback.data.contentEquals(rightCallback.data)
    } else {
        left.kind == right.kind
    }
}

/**
 * Reserves a pending key for a press. Returns `null` when the same request is
 * already in flight, which callers treat as "ignore this tap".
 */
internal fun beginInlinePress(pending: Set<String>, key: String?): Set<String>? {
    if (key == null) return pending
    if (key in pending) return null
    return pending + key
}

/**
 * Restores the composer after a failed edit: the original text and edit mode
 * stay available, while the failure is reported separately.
 */
internal fun ChatUiState.afterFailedEdit(target: Message, error: Throwable): ChatUiState =
    copy(
        editing = target,
        draft = target.text,
        sending = false,
        sendError = error.message ?: "message was not edited",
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
    /** Ghost settings for the post-send receipt; null disables the option. */
    private val ghost: GhostRepository? = null,
    /** Plugin send-hook chain; null means no hooks or an unavailable runtime. */
    private val applySendHooks: suspend (String) -> com.ayurust.data.repository.SendHookOutcome? =
        { null },
    /** Current auto-download rules; read every time a page is applied. */
    private val autoDownloadSettings: () -> AutoDownloadConfig = { AutoDownloadConfig() },
    /** Current Wi-Fi/mobile/offline state for the auto-download policy. */
    private val currentNetwork: () -> NetworkKind = { NetworkKind.OFFLINE },
    /** On-device translator; null disables the offline modes. */
    private val offlineTranslator: OfflineTranslator? = null,
    /** Live translation preferences; read for every manual/automatic request. */
    private val translationConfig: () -> TranslationConfig = { TranslationConfig() },
) : ViewModel() {

    private val _state = MutableStateFlow(ChatUiState())
    val state: StateFlow<ChatUiState> = _state.asStateFlow()

    private val voiceRecorder = VoiceRecorder(context.applicationContext)
    private val mediaCache = MediaCacheSettings(context.applicationContext)
    private var voiceTicker: Job? = null
    private var voicePlayer: android.media.MediaPlayer? = null
    private var voiceProgressJob: Job? = null
    private val mediaDownloads = MediaDownloadQueue(viewModelScope)

    /** Message ids already claimed by the auto-downloader in this session. */
    private val autoDownloadTracker = AutoDownloadTracker()

    /** Caps simultaneous background full-file downloads so pages do not burst. */
    private val autoDownloadPermits = Semaphore(AutoDownloadPolicy.MAX_CONCURRENT)

    /** Message ids already sent to automatic translation in this session. */
    private val autoTranslated = mutableSetOf<Long>()

    /** Custom-emoji documents already requested from the native core. */
    private val requestedCustomEmoji = mutableSetOf<Long>()
    private val customEmojiDir = File(cacheDir, "custom_emoji")
    private val anonymousForwarder = AnonymousForwarder(
        gateway = TelegramAnonymousForwardGateway(telegram),
        cacheDir = cacheDir,
        sourceChatId = chatId,
    )
    private var lastTypingAtMs = 0L
    private var anonymousForwardJob: Job? = null

    private var nextBeforeId: Long? = null
    private var loadingOlder = false
    private var initialLoaded = false
    private var draftJob: Job? = null
    /** Pending `messages.saveDraft`; every further keystroke cancels it. */
    private var draftSyncJob: Job? = null
    /**
     * Body already stored for this chat (local or server copy). Used only to
     * skip no-op uploads; a failed save is never shown to the user.
     */
    private var lastServerDraft: String? = null
    private var searchJob: Job? = null

    /**
     * Folds refresh requests from live events and the screen fallback into at
     * most one running and one trailing local-page read.
     */
    private val localRefresh = RefreshCoalescer()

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

    /** Preview cache shared by every panel open of this conversation and by older sessions. */
    private val stickerCache = StickerThumbCache(
        cacheDir = cacheDir,
        fetch = { stickerId, path -> telegram.downloadStickerThumb(stickerId, path) },
    )

    private val appVisibility = AppVisibility.fromActivityManager

    private var stickerListJob: Job? = null
    private var stickerPrefetchJob: Job? = null
    private var stickerSetsJob: Job? = null
    private val stickerPreviewCache = mutableMapOf<ULong, List<Sticker>>()
    private var secondaryMetadataJob: Job? = null
    private var typingJob: Job? = null
    private var initialJob: Job? = null
    private val openSequencer = ChatOpenSequencer<List<Message>>(viewModelScope)

    init {
        viewModelScope.launch {
            mediaDownloads.activeIds.collect { ids ->
                _state.update { it.copy(downloadingIds = ids) }
            }
        }
        // Critical path: the history and the composer permission start with the
        // screen. Everything else only decorates it (see ChatStartupPolicy).
        viewModelScope.launch {
            // Read-only channels keep the history visible but hide the composer.
            // A failed check leaves the last known value alone.
            telegram.canPost(chatId).getOrNull()?.let { allowed ->
                _state.update { it.copy(canPost = allowed) }
            }
        }
        viewModelScope.launch {
            // Read receipt is a server side effect; it must not gate history.
            telegram.markRead(chatId)
        }
        openSequencer.open(
            local = { loadInitial(remoteExhausted = false) },
            remote = { telegram.fetchHistory(chatId, pageSize).getOrNull() },
            onRemote = { fetched ->
                // Offline and errors were already dropped by the sequencer, so
                // reaching here means the server page is valid. A short page is
                // the only signal that marks the history exhausted.
                rememberPolls(fetched)
                rememberGroups(fetched)
                loadInitial(
                    remoteExhausted = fetched.size < pageSize,
                    showLoading = false,
                )
            },
        )
        // Local reads: cheap, but they must not delay the history above.
        viewModelScope.launch {
            loadFilters()
        }
        viewModelScope.launch {
            val silent = repository.setting("silent.$chatId") == "true"
            _state.update { it.copy(silentSend = silent) }
        }
        viewModelScope.launch {
            // The local draft is what the user left on this device and always
            // wins; only a missing one costs a `messages.getAllDrafts` round
            // trip. Text typed while that request is in flight is never
            // replaced (checked again inside the state update).
            val local = repository.draft(chatId)
            val server = if (local.isNullOrEmpty()) {
                telegram.drafts().getOrNull()?.get(chatId)
            } else {
                null
            }
            val restored = DraftSyncPolicy.restoredDraft(local, server, _state.value.draft)
                ?: return@launch
            lastServerDraft = DraftSyncPolicy.payload(restored)
            _state.update { current ->
                if (current.draft.isEmpty()) current.copy(draft = restored) else current
            }
        }
        viewModelScope.launch {
            val recent = EmojiRecents.parse(repository.setting(EmojiRecents.KEY))
            if (recent.isNotEmpty()) {
                _state.update { it.copy(recentEmojis = recent) }
            }
        }
        viewModelScope.launch {
            val stored = StickerRecents.parse(repository.setting(StickerRecents.KEY))
            if (stored.isEmpty()) return@launch
            _state.update { it.copy(recentStickers = stored) }
            // Previews are a cache: entries whose file was evicted are dropped
            // now instead of rendering a broken tile.
            pruneStickerRecents()
        }
        viewModelScope.launch {
            // The server list is refreshed lazily when the manager opens, but the
            // last known stickers paint immediately and keep the panel useful
            // while offline.
            val cached = StickerListCache.decode(repository.setting(StickerListCache.KEY))
            if (cached.isNotEmpty()) {
                _state.update { it.copy(stickers = cached) }
            }
            val cachedSets = StickerSetsCache.decode(repository.setting(StickerSetsCache.KEY))
            if (cachedSets.isNotEmpty()) {
                _state.update { it.copy(stickerSets = it.stickerSets.copy(sets = cachedSets)) }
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
        secondaryMetadataJob = viewModelScope.launch {
            // Wait for the first page (bounded, so a stuck load cannot block the
            // pinned bar forever), then run the optional requests one by one
            // instead of firing them alongside the history.
            withTimeoutOrNull(ChatStartupPolicy.FIRST_PAGE_WAIT_MS) {
                while (_state.value.loading) delay(ChatStartupPolicy.TYPING_GATE_POLL_MS)
            }
            ChatStartupPolicy.deferred.forEachIndexed { index, load ->
                delay(ChatStartupPolicy.secondaryDelay(index))
                runSecondaryLoad(load)
            }
        }
        viewModelScope.launch {
            // Read receipts are pushed from Rust after the SQLite commit; only
            // the open chat repaints, and only its status fields change. A slow
            // repository read conflates duplicate events instead of queueing a
            // separate page load per receipt.
            telegram.readUpdates
                .filter { changedChatId -> changedChatId == chatId }
                .conflate()
                .collect { refreshReadStatuses() }
        }
        viewModelScope.launch {
            // A new/edited/deleted row for this chat lands in SQLite first, then
            // this event merges it without waiting for the next full sync. A
            // burst (album, forward batch) collapses into one trailing reload.
            telegram.messageUpdates
                .filter { changedChatId -> changedChatId == chatId }
                .conflate()
                .collect { refreshLocal() }
        }
        typingJob = viewModelScope.launch {
            // Typing only decorates the title: it starts after the history is on
            // screen and pauses while the app is in the background, instead of
            // polling through the first page.
            while (_state.value.loading) delay(ChatStartupPolicy.TYPING_GATE_POLL_MS)
            while (true) {
                val polling = ChatStartupPolicy.pollTyping(
                    firstPageLoaded = !_state.value.loading,
                    appInForeground = appVisibility.isForeground(),
                )
                if (polling) {
                    val kind = fetchTypingKind()
                    if (kind != _state.value.typing) {
                        _state.update { it.copy(typing = kind) }
                    }
                } else if (_state.value.typing != null) {
                    // Nothing is shown for a chat that is not visible; drop the
                    // stale "typing…" label instead of freezing it.
                    _state.update { it.copy(typing = null) }
                }
                delay(ChatStartupPolicy.TYPING_POLL_INTERVAL_MS)
            }
        }
    }

    /** One deferred chat-open request; see [ChatStartupPolicy.deferred]. */
    private suspend fun runSecondaryLoad(load: ChatStartupLoad) {
        when (load) {
            ChatStartupLoad.PARTICIPANTS -> {
                val names = telegram.participants(chatId)
                    .getOrDefault(emptyList())
                    .associate { participant -> participant.userId to participant.name }
                if (names.isNotEmpty()) {
                    _state.update { it.copy(senderNames = names) }
                }
            }

            ChatStartupLoad.BOT_COMMANDS -> {
                val commands = telegram.botCommands(chatId).getOrDefault(emptyList())
                if (commands.isNotEmpty()) {
                    _state.update { it.copy(botCommands = commands) }
                }
            }
            ChatStartupLoad.PINNED_MESSAGE -> {
                telegram.pinnedMessage(chatId).getOrNull()?.let { pinned ->
                    _state.update { it.copy(pinned = pinned) }
                }
            }

            // Started directly by `init`, never reached from here.
            ChatStartupLoad.HISTORY, ChatStartupLoad.CAN_POST -> Unit
        }
    }

    /** Typing state; a failed poll keeps the previous value to retry next tick. */
    private suspend fun fetchTypingKind(): com.ayurust.data.model.TypingKind? =
        try {
            telegram.typing(chatId)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            _state.value.typing
        }

    /**
     * Re-reads the local page after a server read event and patches only the
     * status field, so scroll position and message identity stay untouched.
     */
    private suspend fun refreshReadStatuses() {
        val page = runCatching { repository.loadPage(chatId, null, pageSize) }.getOrNull()
            ?: return
        val statuses = page.messages.associate { it.id to it.status }
        _state.update { state ->
            var changed = false
            val updated = state.messages.map { message ->
                val status = statuses[message.id]
                if (status != null && status != message.status) {
                    changed = true
                    message.copy(status = status)
                } else {
                    message
                }
            }
            if (changed) state.copy(messages = updated) else state
        }
    }

    /** Explicit "read until": sends the receipt even when Ghost hides reads. */
    fun readUntil(message: Message) {
        if (message.id <= 0) return
        viewModelScope.launch {
            try {
                telegram.readUntil(chatId, message.id).getOrThrow()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                _state.update {
                    it.copy(sendError = error.message ?: "read receipt was not sent")
                }
            }
        }
    }

    /**
     * Remembers an emoji picked from the palette: it moves to the front of the
     * recent row and is persisted in the settings KV.
     */
    fun rememberEmoji(emoji: String) {
        val updated = EmojiRecents.add(_state.value.recentEmojis, emoji)
        if (updated == _state.value.recentEmojis) return
        _state.update { it.copy(recentEmojis = updated) }
        viewModelScope.launch {
            runCatching { repository.saveSetting(EmojiRecents.KEY, EmojiRecents.encode(updated)) }
        }
    }

    /**
     * Deletes every message up to and including [message]. The server call runs
     * first; the local cache is pruned by the same bridge call, so the in-memory
     * window is filtered here without a second round trip.
     */
    fun clearHistoryUntil(message: Message) {
        if (!HistoryDeletionPolicy.canDeleteUntil(message)) return
        viewModelScope.launch {
            try {
                telegram.clearHistoryUntil(chatId, message.id).getOrThrow()
                val cutoff = message.id
                _state.update { current ->
                    current.copy(
                        messages = current.messages.filterNot { it.id in 1..cutoff },
                        thumbnails = current.thumbnails.filterKeys { it !in 1..cutoff },
                        notice = "History cleared",
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                _state.update {
                    it.copy(sendError = error.message ?: "history was not cleared")
                }
            }
        }
    }

    fun loadInitial(
        remoteExhausted: Boolean = _state.value.remoteExhausted,
        showLoading: Boolean = true,
    ) {
        initialJob?.cancel()
        initialLoaded = false
        // The page reset closes the sticker panel; stop work that belonged to it.
        stickerListJob?.cancel()
        cancelStickerPrefetch()
        // Thumbnails and the open viewer outlive a page reload: resending a
        // message reloads the page and must not blank already decoded previews.
        if (showLoading) {
            _state.value = ChatUiState(
                loading = true,
                remoteExhausted = remoteExhausted,
                draft = _state.value.draft,
                thumbnails = _state.value.thumbnails,
                viewer = _state.value.viewer,
                filterRegexes = _state.value.filterRegexes,
                filterConfig = _state.value.filterConfig,
                voicePlayback = _state.value.voicePlayback,
                translations = _state.value.translations,
                translationOrigins = _state.value.translationOrigins,
                customEmojiPaths = _state.value.customEmojiPaths,
                stickers = _state.value.stickers,
                stickerThumbs = _state.value.stickerThumbs,
                scheduled = _state.value.scheduled,
                scheduledOpen = _state.value.scheduledOpen,
                scheduledLoading = _state.value.scheduledLoading,
                scheduledError = _state.value.scheduledError,
                canPost = _state.value.canPost,
                senderNames = _state.value.senderNames,
                recentEmojis = _state.value.recentEmojis,
                recentStickers = _state.value.recentStickers,
                callbackAlert = _state.value.callbackAlert,
                externalUrl = _state.value.externalUrl,
                pendingInlineKeys = _state.value.pendingInlineKeys,
                downloadingIds = _state.value.downloadingIds,
            )
        } else {
            _state.update { it.copy(loading = false, error = null) }
        }
        initialJob = viewModelScope.launch {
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
                    filterConfig = _state.value.filterConfig,
                    voicePlayback = _state.value.voicePlayback,
                    translations = _state.value.translations,
                    translationOrigins = _state.value.translationOrigins,
                    customEmojiPaths = _state.value.customEmojiPaths,
                    stickers = _state.value.stickers,
                    stickerThumbs = _state.value.stickerThumbs,
                    scheduled = _state.value.scheduled,
                    scheduledOpen = _state.value.scheduledOpen,
                    scheduledLoading = _state.value.scheduledLoading,
                    scheduledError = _state.value.scheduledError,
                    canPost = _state.value.canPost,
                    senderNames = _state.value.senderNames,
                    recentEmojis = _state.value.recentEmojis,
                    recentStickers = _state.value.recentStickers,
                    callbackAlert = _state.value.callbackAlert,
                    externalUrl = _state.value.externalUrl,
                    pendingInlineKeys = _state.value.pendingInlineKeys,
                    downloadingIds = _state.value.downloadingIds,
                )
                prefetchThumbnails(page.messages)
                autoTranslateIncoming(messages)
                loadCustomEmoji(messages)
                retryPendingDownloads(messages)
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
        scheduleDraftSave(text)
        if (text.isNotBlank()) notifyTyping()
    }

    /**
     * Debounced cloud copy of the composer. Each keystroke restarts the timer,
     * so only a pause of [DraftSyncPolicy.DEBOUNCE_MS] reaches Telegram. The
     * outcome is intentionally not reported: a draft is background state and a
     * network blip must not interrupt the conversation or clear the composer.
     */
    private fun scheduleDraftSave(text: String) {
        draftSyncJob?.cancel()
        if (!DraftSyncPolicy.shouldSave(text, editing = false, lastSaved = lastServerDraft)) {
            return
        }
        draftSyncJob = viewModelScope.launch {
            delay(DraftSyncPolicy.DEBOUNCE_MS)
            val body = DraftSyncPolicy.payload(text)
            if (telegram.saveDraft(chatId, body).getOrDefault(false)) {
                lastServerDraft = body
            }
        }
    }

    /**
     * Forgets the composer draft after a send, an edit or an explicit reset.
     *
     * The cloud copy must be cleared explicitly: Telegram keeps the last
     * `messages.saveDraft` body when the sending client never overwrites it,
     * and a debounced save can also land while the send is in flight. Without
     * the empty save the next launch restores the already-sent text into the
     * composer and the chat list shows "Черновик: …" instead of the message.
     * [clearServer] forces the request even when this device did not record a
     * cloud draft (edit flows, where the composer held a message, not a draft).
     */
    private suspend fun clearLocalDraft(clearServer: Boolean = false) {
        val cloudDraftMayExist = DraftSyncPolicy.shouldClearCloudDraft(lastServerDraft, force = clearServer)
        draftJob?.cancel()
        draftSyncJob?.cancel()
        lastServerDraft = ""
        repository.setDraft(chatId, "")
        if (cloudDraftMayExist) {
            // Background state: a slow or offline request must not delay the
            // send result or the composer.
            viewModelScope.launch {
                runCatching { telegram.saveDraft(chatId, "") }
            }
        }
    }

    /**
     * Drops the composer draft locally and on Telegram. Used when the composer
     * is emptied without sending and when an edit ends.
     */
    private suspend fun dropDraft() {
        clearLocalDraft(clearServer = true)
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
        // A pending upload still holds the pre-edit composer; the edit body is
        // a message, not a draft, so it must never reach `messages.saveDraft`.
        draftSyncJob?.cancel()
        _state.update {
            it.copy(editing = message, draft = message.text, replyingTo = null)
        }
    }

    fun cancelEdit() {
        _state.update { it.copy(editing = null, draft = "") }
        viewModelScope.launch { dropDraft() }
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
                dropDraft()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                _state.update { it.afterFailedEdit(target, error) }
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

    fun forward(message: Message, toChatId: Long) {
        if (message.id <= 0) return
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

    /**
     * AyuGram-style forward without the original author: the content is re-sent
     * as a new message, so the target chat has no "Forwarded from" header.
     * Text is copied directly; media is downloaded (or taken from the media
     * cache) and uploaded again. Routes that this client cannot reproduce yet
     * are refused with a reason instead of silently becoming a server forward.
     * The UI stays interactive while the upload runs.
     */
    fun forwardAnonymously(message: Message, toChatId: Long) {
        val plan = anonymousForwardPlan(message)
        val refusal = plan.refusal
        if (refusal != null) {
            _state.update { it.copy(notice = refusal) }
            return
        }
        viewModelScope.launch {
            try {
                anonymousForwarder.forward(message, toChatId)
                _state.update { it.copy(notice = "Переслано без автора") }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                _state.update {
                    it.copy(notice = error.message ?: "message was not forwarded")
                }
            }
        }
    }

    /**
     * Multi-select "forward without author": re-sends the selected messages
     * into [toChatId] in send order, one at a time, applying
     * [anonymousForwardPlan] to each of them. Albums, stickers, deleted rows and
     * unfinished media are skipped and counted; at most
     * [ANONYMOUS_FORWARD_LIMIT] messages are sent per pass, so a huge selection
     * cannot turn into an unbounded upload. The job lives in `viewModelScope`
     * and is cancelled with the screen.
     */
    fun forwardSelectedAnonymously(ids: Set<Long>, toChatId: Long) {
        if (ids.isEmpty() || toChatId <= 0L) return
        if (anonymousForwardJob?.isActive == true) return
        val batch = anonymousForwardBatch(_state.value.messages, ids)
        if (batch.isEmpty) return

        _state.update { it.copy(anonymousForwarding = true) }
        anonymousForwardJob = viewModelScope.launch {
            try {
                val outcome = deliverAnonymousBatch(batch, toChatId) { message, target ->
                    anonymousForwarder.forward(message, target)
                }
                val skipped = batch.skipped + batch.truncated + outcome.failed
                _state.update {
                    it.copy(
                        selectedIds = emptySet(),
                        notice = "Переслано ${outcome.sent}, пропущено $skipped",
                    )
                }
            } finally {
                _state.update { it.copy(anonymousForwarding = false) }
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
        val downloadTitle = media.fileName?.takeIf { it.isNotBlank() }
            ?: message.text.trim().take(48).ifBlank { media.kind.name.lowercase() }
        DownloadRegistry.started(chatId, message.id, downloadTitle, media.kind)
        val started = mediaDownloads.start(message.id) {
            try {
                val directory = java.io.File(cacheDir, chatId.toString()).apply { mkdirs() }
                val target = java.io.File(directory, "${message.id}.${extensionFor(media.kind)}")
                val size = telegram.downloadMedia(chatId, message.id, target.absolutePath)
                    .getOrThrow()
                DownloadRegistry.finished(chatId, message.id, target.absolutePath, size)
                _state.update {
                    it.copy(
                        downloaded = DownloadedMedia(
                            path = target.absolutePath,
                            mimeType = media.mimeType.ifBlank { "application/octet-stream" },
                            sizeBytes = size,
                        ),
                        // The file now sits in the cache; the message menu may
                        // offer "Save to gallery" without downloading it again.
                        mediaFiles = it.mediaFiles + (message.id to target.absolutePath),
                        error = null,
                    )
                }
                trimMediaCache()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                DownloadRegistry.failed(chatId, message.id, error.message)
                _state.update {
                    it.copy(error = error.message ?: "failed to download media")
                }
            }
        }
        if (!started) return
    }

    /** Cancels a running transfer and marks it as cancelled in Downloads. */
    fun cancelDownload(message: Message) {
        if (!mediaDownloads.cancel(message.id)) return
        DownloadRegistry.cancelled(chatId, message.id)
    }

    /**
     * Consumes a one-shot retry intent from the Downloads screen. Messages
     * outside the first page keep their intent for a later load.
     */
    private fun retryPendingDownloads(messages: List<Message>) {
        val pending = DownloadRetryQueue.take(chatId)
        if (pending.isEmpty()) return
        val loaded = messages.filter { it.id in pending && it.media != null }
        (pending - loaded.map { it.id }.toSet()).forEach { id ->
            DownloadRetryQueue.enqueue(chatId, id)
        }
        loaded.forEach(::download)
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
     * Warms previews for the media of a freshly loaded page and lets the
     * auto-downloader claim the full files it is allowed to fetch. The page size
     * is small (the whole in-memory window is capped), and [ThumbnailStore]
     * limits concurrency to three downloads, so a media-heavy chat fills in
     * gradually without blocking the UI. Already requested ids are skipped.
     */
    private fun prefetchThumbnails(messages: List<Message>) {
        val candidates = messages.filter { message ->
            message.id > 0 && message.media?.kind?.hasPreview == true
        }
        if (candidates.isNotEmpty()) requestThumbnails(candidates)
        autoDownloadMedia(messages)
    }

    /**
     * Queues full files for the media that the current auto-download rules
     * allow. Runs after a page is applied (initial load, older page and the
     * foreground poll), never blocks the UI and shares [MediaDownloadQueue] with
     * the manual download button, so tapping a file that is already fetching
     * does not start a second request.
     *
     * Only [AutoDownloadPolicy.MAX_CONCURRENT] background jobs exist at a time:
     * candidates wait on [autoDownloadPermits] before claiming a queue slot, so
     * a media-heavy page cannot push a tapped file behind dozens of downloads.
     *
     * Voice messages and stickers are skipped by
     * [AutoDownloadPolicy.kindOf]; voice has its own on-demand player and
     * stickers use the panel prefetch. Outgoing copies are local already.
     */
    private fun autoDownloadMedia(messages: List<Message>) {
        if (messages.isEmpty()) return
        val network = currentNetwork()
        if (network == NetworkKind.OFFLINE) return
        val settings = autoDownloadSettings()
        for (message in messages) {
            val media = message.media ?: continue
            if (message.id <= 0 || message.outgoing) continue
            if (AutoDownloadPolicy.kindOf(media.kind) == null) continue
            if (_state.value.mediaFiles.containsKey(message.id)) continue
            val size = media.sizeBytes.takeIf { it > 0L }
            if (!AutoDownloadPolicy.shouldDownload(media.kind, size, network, settings)) continue
            if (!autoDownloadTracker.claim(message.id)) continue
            viewModelScope.launch {
                try {
                    autoDownloadPermits.withPermit {
                        val started = mediaDownloads.start(message.id) {
                            ensureFullFile(message)
                        }
                        // A manual tap may already own this id; the file is
                        // either being fetched by it or already on disk.
                        if (started) mediaDownloads.job(message.id)?.join()
                    }
                } catch (cancelled: CancellationException) {
                    // Cancellation (screen cleared) must not spend the id
                    // forever; a fresh session retries.
                    autoDownloadTracker.release(message.id)
                    throw cancelled
                }
                // A failed attempt keeps the claim: the foreground refresh runs
                // often and must not retry the same broken file on every tick.
                // The manual tap still works and a new chat session retries.
            }
        }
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

    /**
     * Runs an interactive open through [MediaDownloadQueue]. When the
     * auto-downloader already owns the id, the open waits for that download
     * instead of writing the same path concurrently; after it lands the file is
     * reused. Auto-download jobs are gated by [autoDownloadPermits], so only the
     * media that is actually downloading can delay a tap.
     */
    private fun startMediaOpen(messageId: Long, block: suspend () -> Unit) {
        if (mediaDownloads.start(messageId, block)) return
        viewModelScope.launch {
            while (!mediaDownloads.start(messageId, block)) {
                val running = mediaDownloads.job(messageId) ?: break
                running.join()
            }
        }
    }

    private fun openPhotoViewer(message: Message) {
        val media = message.media ?: return
        startMediaOpen(message.id) {
            try {
                File(cacheDir, "full/$chatId").mkdirs()
                val target = fullMediaTarget(message)
                if (cachedFullFile(message) == null) {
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
                        mediaFiles = it.mediaFiles + (message.id to target.absolutePath),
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

    /** Cache target of the full file for a media message. */
    private fun fullMediaTarget(message: Message): File {
        val media = message.media
        val extension = if (media == null) "bin" else extensionFor(media.kind)
        return File(File(cacheDir, "full/$chatId"), "${message.id}.$extension")
    }

    /**
     * The cached file, or null when it is missing or shorter than the server
     * size (a download interrupted by cancellation). A longer file is accepted
     * so a server/client size mismatch cannot cause a download loop.
     */
    private fun cachedFullFile(message: Message): File? {
        val target = fullMediaTarget(message)
        if (!target.isFile || target.length() == 0L) return null
        val expected = message.media?.sizeBytes ?: 0L
        if (expected > 0L && target.length() < expected) return null
        return target
    }

    /** Downloads the full file for a media message; cached under `full/<chatId>`. */
    private suspend fun ensureFullFile(message: Message): File? {
        File(cacheDir, "full/$chatId").mkdirs()
        val target = fullMediaTarget(message)
        val cached = cachedFullFile(message)
        if (cached != null) {
            _state.update { it.copy(mediaFiles = it.mediaFiles + (message.id to cached.absolutePath)) }
            return cached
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
        startMediaOpen(message.id) {
            val file = ensureFullFile(message)
            if (file == null) {
                _state.update { it.copy(error = "video could not be downloaded") }
                return@startMediaOpen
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

    /** Seeks the inline voice player; ignored until the file is loaded. */
    fun seekVoiceTo(message: Message, positionMs: Long) {
        val current = _state.value.voicePlayback ?: return
        if (current.messageId != message.id) return
        val player = voicePlayer ?: return
        val target = VoicePlaybackState.clampSeek(positionMs, current.durationMs)
        runCatching { player.seekTo(target.toInt()) }
        _state.update { it.copy(voicePlayback = it.voicePlayback?.copy(positionMs = target)) }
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
        val config = parseFilterConfig(
            inChatsRaw = repository.setting(FILTER_IN_CHATS_KEY),
            chatIdsRaw = repository.setting(FILTER_CHATS_KEY),
        )
        val regexes = filterRulesForChat(repository.filters(), config, chatId)
        _state.update { current ->
            // Revealed ids belong to the previous rules; re-reading the settings
            // must not leave a message expanded under a rule that no longer exists.
            val changed = current.filterRegexes != regexes || current.filterConfig != config
            current.copy(
                filterRegexes = regexes,
                filterConfig = config,
                revealedFiltered = if (changed) emptySet() else current.revealedFiltered,
            )
        }
    }

    /** Re-reads the filter settings after they were edited outside the chat. */
    fun refreshFilters() {
        viewModelScope.launch { loadFilters() }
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

    fun forwardSelected(toChatIds: List<Long>) {
        val ids = _state.value.selectedIds
        if (ids.isEmpty() || toChatIds.isEmpty()) return
        viewModelScope.launch {
            try {
                val outcome = MultiForward().execute(toChatIds) { target ->
                    telegram.forwardMessages(chatId, target, ids.toList()).map { }
                }
                _state.update {
                    it.copy(
                        selectedIds = emptySet(),
                        notice = if (outcome.failed == 0) "Forwarded" else null,
                        sendError = if (outcome.failed == 0) {
                            null
                        } else {
                            "Forwarded to ${outcome.sent}; ${outcome.failed} failed: " +
                                (outcome.firstError ?: "unknown error")
                        },
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                _state.update {
                    it.copy(
                        selectedIds = emptySet(),
                        sendError = error.message ?: "forward failed",
                    )
                }
            } finally {
                _state.update { it.copy(selectedIds = emptySet()) }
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
     * Publishes an already downloaded media file to the system gallery through
     * MediaStore. Available on Android 10+ without storage permissions. Never
     * starts a download: the context menu offers this action only for cached
     * files, so a missing file is reported instead of being fetched silently.
     */
    fun saveToGallery(message: Message) {
        val media = message.media ?: return
        if (message.id <= 0) return
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.Q) {
            _state.update { it.copy(error = "saving to the gallery needs Android 10 or newer") }
            return
        }
        val file = cachedMediaFile(message)
        if (file == null) {
            _state.update { it.copy(error = "download the file before saving it to the gallery") }
            return
        }
        viewModelScope.launch {
            try {
                publishToGallery(media, file)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                _state.update { it.copy(error = error.message ?: "could not save to the gallery") }
            }
        }
    }

    /** The full-size file on this device, or `null` when it was never downloaded. */
    private fun cachedMediaFile(message: Message): File? =
        cachedFullFile(message)
            ?: _state.value.mediaFiles[message.id]
                ?.let(::File)
                ?.takeIf { it.isFile && it.length() > 0L }

    /** Copies [file] into the gallery/downloads collection that matches [media]. */
    private fun publishToGallery(media: MediaRef, file: File) {
        val isVideo = media.kind == MediaKind.VIDEO ||
            media.kind == MediaKind.VIDEO_NOTE ||
            media.kind == MediaKind.ANIMATION
        val isVisual = isVideo || media.kind == MediaKind.PHOTO
        val collection = when {
            isVideo -> android.provider.MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            isVisual -> android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            // Downloads exists from API 29; older releases index the file with
            // the generic external collection instead.
            android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q ->
                android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI
            else -> android.provider.MediaStore.Files.getContentUri("external")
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
            // Relative paths are only honoured from API 29; older releases put
            // the file at the root of the selected collection.
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                put(
                    android.provider.MediaStore.MediaColumns.RELATIVE_PATH,
                    when {
                        isVideo -> "Movies/AyuRust"
                        isVisual -> "Pictures/AyuRust"
                        else -> "Download/AyuRust"
                    },
                )
            }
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
    }

    /** Schedules the current draft; Telegram delivers it after [delaySeconds]. */
    fun scheduleSend(text: String, delaySeconds: Long) {
        val body = text.trim()
        if (body.isEmpty()) return
        val sendAt = System.currentTimeMillis() / 1_000 + delaySeconds.coerceAtLeast(60)
        viewModelScope.launch {
            try {
                telegram.scheduleMessage(chatId, body, null, sendAt).getOrThrow()
                clearLocalDraft()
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
                    clearLocalDraft()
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

    /**
     * Translates a message into the configured target language (the system
     * language when unset). [TranslationMode.OFFLINE] uses only the downloaded
     * on-device models and works without a network or a premium account;
     * [TranslationMode.AUTO] prefers those models and falls back to Telegram when
     * no model is available.
     */
    fun translate(message: Message) {
        if (message.id <= 0 || message.text.isBlank()) return
        viewModelScope.launch {
            val config = translationConfig()
            val target = targetLanguage(config)
            when (val result = resolveTranslation(message, target, config.mode)) {
                is TranslationResult.Success -> {
                    val origin = result.origin
                    if (origin != null && origin.sourceTag == origin.targetTag) {
                        // Already in the target language: do not duplicate the text.
                        return@launch
                    }
                    _state.update {
                        it.copy(
                            translations = it.translations + (message.id to result.text),
                            translationOrigins = origin?.let { value ->
                                it.translationOrigins + (message.id to value)
                            } ?: it.translationOrigins,
                        )
                    }
                }
                is TranslationResult.Failure -> _state.update {
                    it.copy(error = result.message ?: "translation failed")
                }
            }
        }
    }

    private fun targetLanguage(config: TranslationConfig): String =        TranslationPolicy.effectiveTarget(
            config.targetTag,
            Locale.getDefault().toLanguageTag(),
        )

    private sealed interface TranslationResult {
        data class Success(val text: String, val origin: TranslationOrigin?) : TranslationResult
        data class Failure(val message: String?) : TranslationResult
    }

    private suspend fun resolveTranslation(
        message: Message,
        target: String,
        mode: TranslationMode,
    ): TranslationResult {
        var offlineFailure: String? = null
        val translator = offlineTranslator
        if (mode != TranslationMode.SERVER && translator != null) {
            translator.translate(message.text, target).fold(
                onSuccess = { result ->
                    return TranslationResult.Success(
                        result.text,
                        TranslationOrigin(
                            sourceTag = result.sourceTag,
                            targetTag = result.targetTag,
                            offline = true,
                        ),
                    )
                },
                onFailure = { error -> offlineFailure = error.message },
            )
            if (mode == TranslationMode.OFFLINE) {
                return TranslationResult.Failure(
                    offlineFailure ?: "Offline translation is not available",
                )
            }
        }
        if (mode == TranslationMode.OFFLINE) {
            return TranslationResult.Failure("Offline translation is not available")
        }
        val server = telegram.translateMessage(chatId, message.id, target)
        return server.fold(
            onSuccess = { translated ->
                TranslationResult.Success(translated, origin = null)
            },
            onFailure = { error ->
                TranslationResult.Failure(error.message ?: offlineFailure)
            },
        )
    }

    /**
     * Translates the newest incoming messages after a page update when the user
     * enabled automatic translation. Stops at [AUTO_TRANSLATE_BATCH] per page so
     * opening a busy chat cannot queue dozens of on-device requests at once.
     */
    private fun autoTranslateIncoming(messages: List<Message>) {
        val config = translationConfig()
        if (!config.autoTranslateIncoming) return
        if (offlineTranslator == null) return
        val target = targetLanguage(config)
        if (autoTranslated.size > AUTO_TRANSLATE_SEEN_LIMIT) {
            val visible = messages.mapTo(HashSet()) { it.id }
            autoTranslated.retainAll(visible)
        }
        val known = _state.value.translations.keys
        val pending = messages.asSequence()
            .sortedByDescending { it.id }
            .filter { message ->
                message.id > 0 && !message.outgoing && message.text.isNotBlank() &&
                    !message.deleted && message.id !in known &&
                    autoTranslated.add(message.id)
            }
            .take(AUTO_TRANSLATE_BATCH)
            .toList()
        if (pending.isEmpty()) return
        viewModelScope.launch {
            pending.forEach { message ->
                val result = offlineTranslator.translate(message.text, target).getOrNull()
                    ?: return@forEach
                if (result.sourceTag == result.targetTag) return@forEach
                _state.update {
                    it.copy(
                        translations = it.translations + (message.id to result.text),
                        translationOrigins = it.translationOrigins + (
                            message.id to TranslationOrigin(
                                sourceTag = result.sourceTag,
                                targetTag = result.targetTag,
                                offline = true,
                            )
                            ),
                    )
                }
            }
        }
    }

    /**
     * Ensures the files of custom emoji visible in [messages] are on disk.
     *
     * Telegram sends only the document id inside the text, so the native core
     * fetches the documents and downloads the full TGS/WebM/WebP/PNG/GIF file,
     * with a JPEG thumbnail as fallback. Missing files fall back to the original
     * emoji character, and a failed request is not retried for the lifetime of
     * this chat view model.
     */
    private fun loadCustomEmoji(messages: List<Message>) {
        val cached = _state.value.customEmojiPaths
        if (cached.isNotEmpty()) {
            val existing = cached.filterValues { File(it).isFile }
            if (existing.size != cached.size) {
                _state.update { it.copy(customEmojiPaths = existing) }
            }
        }
        val pending = LinkedHashSet<Long>()
        for (message in messages) {
            for (entity in message.entities) {
                if (entity.kind != EntityKind.CUSTOM_EMOJI) continue
                val id = entity.documentId ?: continue
                if (id != 0L && id !in _state.value.customEmojiPaths) pending += id
            }
        }
        val ids = pending
            .take(CUSTOM_EMOJI_BATCH)
            .filter { requestedCustomEmoji.add(it) }
        if (ids.isEmpty()) return
        viewModelScope.launch {
            val files = telegram.loadCustomEmoji(ids, customEmojiDir).getOrNull().orEmpty()
            val additions = files
                .filter { file ->
                    val supportedMime = file.mimeType.startsWith("image/") ||
                        file.mimeType == "application/x-tgsticker" ||
                        file.mimeType == "video/webm"
                    supportedMime && file.path.isNotBlank() && File(file.path).isFile
                }
                .associate { it.documentId to it.path }
            if (additions.isEmpty()) return@launch
            _state.update { it.copy(customEmojiPaths = it.customEmojiPaths + additions) }
        }
    }

    fun toggleStickerPanel() {
        val opening = !_state.value.stickerPanelOpen
        _state.update { it.copy(stickerPanelOpen = opening) }
        if (!opening) {
            cancelStickerPrefetch()
            return
        }
        // The preview cache may have been evicted since the row was built.
        pruneStickerRecents()
        val sets = _state.value.stickerSets.sets
        if (sets.isEmpty()) {
            if (!_state.value.stickerSets.loading) loadStickerSets()
            if (_state.value.stickers.isEmpty() && !_state.value.stickersLoading) {
                loadStickers()
            }
        } else if (_state.value.activeStickerSetId == null) {
            selectStickerSet(sets.firstOrNull { !it.archived } ?: sets.firstOrNull())
        } else if (_state.value.stickers.isEmpty()) {
            _state.value.activeStickerSetId?.let { id ->
                sets.firstOrNull { it.id == id }?.let(::selectStickerSet)
            }
        } else {
            // The list survives page reloads; only its previews can be missing.
            prefetchStickerThumbs(_state.value.stickers)
        }
    }

    /**
     * Shows one installed set in the panel. Previews are cached per set, and
     * the Rust preview call also caches documents so a tap can send directly.
     */
    fun selectStickerSet(set: StickerSet?) {
        if (set == null || set.id == _state.value.activeStickerSetId) return
        val cached = stickerPreviewCache[set.id]
        if (cached != null) {
            applyStickerSet(set.id, cached)
            return
        }
        _state.update { it.copy(stickersLoading = true, stickerError = null) }
        stickerListJob?.cancel()
        stickerListJob = viewModelScope.launch {
            try {
                val preview = telegram.stickerSetPreview(set.id, set.accessHash).getOrThrow()
                val stickers = preview.stickers.map { item ->
                    Sticker(
                        id = item.id,
                        emoji = item.emoji,
                        mimeType = item.mimeType,
                        animated = item.mimeType.contains("tgs") || item.mimeType.contains("webm"),
                    )
                }
                stickerPreviewCache[set.id] = stickers
                applyStickerSet(set.id, stickers)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                _state.update {
                    it.copy(
                        stickersLoading = false,
                        stickerError = error.message ?: "could not load sticker set",
                    )
                }
            }
        }
    }

    private fun applyStickerSet(id: ULong, stickers: List<Sticker>) {
        _state.update { current ->
            current.copy(
                stickers = stickers,
                activeStickerSetId = id,
                stickersLoading = false,
                stickerError = null,
            )
        }
        if (_state.value.stickerPanelOpen) prefetchStickerThumbs(stickers)
    }

    /**
     * Loads the recent-sticker list once, reuses every preview already on disk
     * and prefetches the missing ones with a bounded pool.
     */
    private fun loadStickers() {
        _state.update { it.copy(stickersLoading = true, stickerError = null) }
        stickerListJob?.cancel()
        stickerListJob = viewModelScope.launch {
            try {
                val recent = telegram.recentStickers().getOrThrow().distinctBy { it.id }
                val fallback = if (recent.isEmpty()) loadFallbackStickers() else emptyList()
                val stickers = if (recent.isEmpty()) fallback else recent
                if (recent.isNotEmpty()) {
                    runCatching {
                        repository.saveSetting(StickerListCache.KEY, StickerListCache.encode(recent))
                    }
                }
                // Directory listing is small but it is still disk I/O.
                val cached = withContext(Dispatchers.IO) { stickerCache.cachedPaths() }
                _state.update { current ->
                    current.copy(
                        stickers = stickers,
                        stickersLoading = false,
                        stickerError = if (stickers.isEmpty() && recent.isEmpty()) {
                            "no recent stickers and no regular set to show"
                        } else {
                            null
                        },
                        stickerThumbs = current.stickerThumbs + stickers.mapNotNull { sticker ->
                            cached[sticker.id]?.let { path -> sticker.id to path }
                        },
                    )
                }
                if (_state.value.stickerPanelOpen) prefetchStickerThumbs(stickers)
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

    /**
     * Fallback grid for accounts whose recent-sticker list is empty: show the
     * first installed regular set instead of an empty panel. The preview call
     * also caches the documents in Rust, so tapping one can send it.
     */
    private suspend fun loadFallbackStickers(): List<Sticker> {
        val sets = runCatching { telegram.stickerSets().getOrThrow() }.getOrNull()
            ?: return emptyList()
        val set = sets.firstOrNull { !it.archived } ?: return emptyList()
        val preview = runCatching {
            telegram.stickerSetPreview(set.id, set.accessHash).getOrThrow()
        }.getOrNull() ?: return emptyList()
        return preview.stickers.map { item ->
            Sticker(
                id = item.id,
                emoji = item.emoji,
                mimeType = item.mimeType,
                animated = item.mimeType.contains("tgs") || item.mimeType.contains("webm"),
            )
        }
    }

    /**
     * Downloads missing previews in the background: the first grid screen first,
     * the rest only when the panel stays open. Cancelled by closing the panel,
     * by a page reload, or together with the ViewModel.
     */
    private fun prefetchStickerThumbs(stickers: List<Sticker>) {
        if (stickers.isEmpty()) return
        stickerPrefetchJob?.cancel()
        stickerPrefetchJob = viewModelScope.launch {
            // The cache scan is disk I/O; keep it off the frame that opens the panel.
            val plan = withContext(Dispatchers.IO) {
                val cached = stickerCache.cachedPaths()
                val fullMediaIds = cached
                    .filterValues { path -> stickerCache.isAnimatedMediaPath(path) }
                    .keys
                stickerPrefetchPlan(stickers, cached.keys, fullMediaIds)
            }
            if (plan.isEmpty) return@launch
            downloadStickerThumbs(plan.visible)
            if (plan.deferred.isNotEmpty()) {
                delay(StickerPrefetchPolicy.DEFERRED_BATCH_DELAY_MS)
                downloadStickerThumbs(plan.deferred)
            }
        }
    }

    /** One bounded batch; each finished preview lands in the grid immediately. */
    private suspend fun downloadStickerThumbs(batch: List<Sticker>) {
        prefetchWithLimit(
            items = batch,
            maxParallel = StickerPrefetchPolicy.MAX_PARALLEL,
            worker = { sticker -> ensureStickerMedia(sticker) },
            onResult = { sticker, path ->
                _state.update { current ->
                    current.copy(stickerThumbs = current.stickerThumbs + (sticker.id to path))
                }
            },
        )
    }

    /**
     * Downloads the full TGS/WebM sticker first, because a WebP preview cannot
     * animate. A static WebP sticker keeps using the existing preview cache. On
     * any full-file failure the preview is fetched as a fallback, so the grid
     * never ends up with a missing tile.
     */
    private suspend fun ensureStickerMedia(sticker: Sticker): String? {
        val target = stickerCache.fullMediaTarget(sticker.id, sticker.mimeType)
        if (target != null) {
            val file = File(target)
            val webm = sticker.mimeType.substringBefore(';').trim().equals("video/webm", true)
            if (file.isFile && file.length() > 0L) {
                // Media3 cannot expose VP9 alpha, so a WebM sticker is rendered
                // from its WebP preview; without one the emoji is better than a
                // black rectangle.
                if (webm) return stickerCache.ensureThumb(sticker.id)
                return file.absolutePath
            }
            val downloaded = telegram.downloadStickerFile(sticker.id, target)
            if (downloaded.isSuccess && file.isFile && file.length() > 0L) {
                // Keep a static preview next to the full file: WebM alpha is
                // not exposed by Media3, and a broken TGS must still render.
                val thumb = stickerCache.ensureThumb(sticker.id)
                if (webm) return thumb
                return file.absolutePath
            }
            // A failed bridge call must not leave a partial file that later
            // looks like a cached animation.
            file.delete()
        }
        return stickerCache.ensure(sticker.id)
    }

    private fun cancelStickerPrefetch() {
        stickerPrefetchJob?.cancel()
        stickerPrefetchJob = null
    }

    fun sendSticker(sticker: com.ayurust.data.model.Sticker) {
        if (_state.value.sending) return
        cancelStickerPrefetch()
        _state.update { it.copy(sending = true, stickerPanelOpen = false, sendError = null) }
        viewModelScope.launch {
            try {
                telegram.sendSticker(chatId, sticker.id).getOrThrow()
                rememberSticker(sticker)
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

    /** Drops [id] from the recent row; long-press in the panel calls this. */
    fun removeStickerRecent(id: Long) {
        val updated = StickerRecents.remove(_state.value.recentStickers, id)
        if (updated == _state.value.recentStickers) return
        _state.update { it.copy(recentStickers = updated) }
        saveStickerRecents(updated)
    }

    /**
     * Records a successfully sent sticker at the front of the recent row,
     * persisting the list in the core settings KV. The cached preview path is
     * optional: when the panel only ever rendered the emoji, the entry keeps an
     * empty path and still shows up.
     */
    private suspend fun rememberSticker(sticker: com.ayurust.data.model.Sticker) {
        val knownPath = _state.value.stickerThumbs[sticker.id]
        val filePath = knownPath ?: withContext(Dispatchers.IO) {
            stickerCache.cachedPath(sticker.id).orEmpty()
        }
        val entry = RecentSticker(
            id = sticker.id,
            emoji = sticker.emoji,
            filePath = filePath,
            usedAt = System.currentTimeMillis(),
        )
        val updated = StickerRecents.add(_state.value.recentStickers, entry)
        if (updated == _state.value.recentStickers) return
        _state.update { it.copy(recentStickers = updated) }
        saveStickerRecents(updated)
    }

    /**
     * Lazily forgets entries whose cached preview no longer exists. Runs when
     * the panel opens and after the stored list is restored; the disk check
     * happens off the main thread and only ids of missing files are applied, so
     * a sticker sent while this runs is never dropped.
     */
    private fun pruneStickerRecents() {
        val snapshot = _state.value.recentStickers
        if (snapshot.isEmpty()) return
        viewModelScope.launch {
            val missing = withContext(Dispatchers.IO) {
                snapshot.mapNotNull { entry ->
                    entry.filePath.takeIf { it.isNotBlank() && !File(it).isFile }
                }.toSet()
            }
            if (missing.isEmpty()) return@launch
            val before = _state.value.recentStickers
            _state.update { current ->
                val pruned = StickerRecents.prune(current.recentStickers) { it !in missing }
                if (pruned == current.recentStickers) current
                else current.copy(recentStickers = pruned)
            }
            if (_state.value.recentStickers != before) {
                saveStickerRecents(_state.value.recentStickers)
            }
        }
    }

    private fun saveStickerRecents(entries: List<RecentSticker>) {
        viewModelScope.launch {
            runCatching { repository.saveSetting(StickerRecents.KEY, StickerRecents.encode(entries)) }
        }
    }

    /**
     * Refreshes the installed sticker sets for the manager screen. A failure
     * keeps the previously loaded list visible and only reports the problem.
     */
    /** Loads the metadata preview for a sticker set opened from the manager. */
    suspend fun stickerPreview(set: StickerSet): Result<StickerPreview> =
        telegram.stickerSetPreview(set.id, set.accessHash)

    /** Loads a set preview from a `t.me/addstickers/...` link or short name. */
    suspend fun stickerPreviewByLink(raw: String): Result<StickerPreview> {
        val name = StickerSetLink.parse(raw)
            ?: return Result.failure(IllegalArgumentException("invalid sticker set link"))
        return telegram.stickerSetPreviewByName(name)
    }

    /** Installs a previewed set and refreshes the manager list on success. */
    suspend fun installSticker(set: StickerSet): Result<Boolean> {
        val result = telegram.installStickerSet(set.id, set.accessHash)
        if (result.getOrNull() == true) loadStickerSets()
        return result
    }

    fun loadStickerSets() {
        if (_state.value.stickerSets.loading) return
        _state.update {
            it.copy(stickerSets = it.stickerSets.copy(loading = true, failure = null))
        }
        stickerSetsJob?.cancel()
        stickerSetsJob = viewModelScope.launch {
            try {
                val sets = telegram.stickerSets().getOrThrow()
                runCatching { repository.saveSetting(StickerSetsCache.KEY, StickerSetsCache.encode(sets)) }
                _state.update { current ->
                    current.copy(
                        stickerSets = current.stickerSets.copy(
                            sets = sets,
                            loading = false,
                            failure = null,
                        ),
                    )
                }
                if (_state.value.stickerPanelOpen) {
                    val first = sets.firstOrNull { !it.archived } ?: sets.firstOrNull()
                    if (first == null) {
                        if (_state.value.stickers.isEmpty()) loadStickers()
                    } else if (_state.value.activeStickerSetId == null) {
                        selectStickerSet(first)
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                _state.update { current ->
                    current.copy(
                        stickerSets = current.stickerSets.copy(
                            loading = false,
                            failure = StickerSetErrors.classify(error),
                        ),
                    )
                }
            }
        }
    }

    /** Removes one set after the confirmation in the manager screen. */
    fun uninstallStickerSet(set: StickerSet) {
        if (_state.value.stickerSets.busy || _state.value.stickerSets.loading) return
        _state.update {
            it.copy(stickerSets = it.stickerSets.copy(busy = true, failure = null))
        }
        viewModelScope.launch {
            try {
                val removed = telegram.uninstallStickerSet(set.id, set.accessHash).getOrThrow()
                _state.update { current ->
                    current.copy(
                        stickerSets = if (removed) {
                            current.stickerSets.copy(
                                sets = current.stickerSets.sets.filterNot { it.id == set.id },
                                busy = false,
                            )
                        } else {
                            current.stickerSets.copy(
                                busy = false,
                                failure = StickerSetsFailure.UNKNOWN,
                            )
                        },
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                _state.update { current ->
                    current.copy(
                        stickerSets = current.stickerSets.copy(
                            busy = false,
                            failure = StickerSetErrors.classify(error),
                        ),
                    )
                }
            }
        }
    }

    /**
     * Swaps a set with its neighbour and persists the complete order. The list
     * moves immediately; a failed call restores the previous order.
     */
    fun moveStickerSet(index: Int, delta: Int) {
        val current = _state.value.stickerSets
        if (current.busy || current.loading) return
        val reordered = StickerSetOrder.move(current.sets, index, delta)
        if (reordered === current.sets) return
        _state.update {
            it.copy(stickerSets = it.stickerSets.copy(sets = reordered, busy = true, failure = null))
        }
        viewModelScope.launch {
            try {
                val saved = telegram.reorderStickerSets(reordered.map { it.id }).getOrThrow()
                _state.update { state ->
                    val sets = if (saved || state.stickerSets.sets != reordered) {
                        state.stickerSets.sets
                    } else {
                        current.sets
                    }
                    state.copy(
                        stickerSets = state.stickerSets.copy(
                            sets = sets,
                            busy = false,
                            failure = if (saved) null else StickerSetsFailure.UNKNOWN,
                        ),
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                _state.update { state ->
                    val sets = if (state.stickerSets.sets == reordered) {
                        current.sets
                    } else {
                        state.stickerSets.sets
                    }
                    state.copy(
                        stickerSets = state.stickerSets.copy(
                            sets = sets,
                            busy = false,
                            failure = StickerSetErrors.classify(error),
                        ),
                    )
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
                clearLocalDraft()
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
        openSequencer.cancel()
        stickerListJob?.cancel()
        cancelStickerPrefetch()
        secondaryMetadataJob?.cancel()
        typingJob?.cancel()
        anonymousForwardJob?.cancel()
        stopVoicePlayback()
        voiceRecorder.cancel()
        mediaDownloads.cancelAll().forEach { messageId ->
            DownloadRegistry.cancelled(chatId, messageId)
        }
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
                    clearLocalDraft()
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
                    clearLocalDraft()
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

    fun send(text: String, markdown: Boolean = false) {
        val body = text.trim()
        if (body.isEmpty() || _state.value.sending) return
        draftJob?.cancel()
        // A debounced cloud save must not land after the explicit clear that
        // follows a successful send.
        draftSyncJob?.cancel()
        // Claim the send synchronously: a second tap or an in-flight plugin hook
        // must not start a duplicate, and clearing the draft here keeps the next
        // keystrokes from being wiped by the later state update.
        val replyTo = _state.value.replyingTo?.id
        val previousReply = _state.value.replyingTo
        _state.update {
            it.copy(sending = true, sendError = null, draft = "", replyingTo = null)
        }
        viewModelScope.launch {
            val outcome = try {
                applySendHooks(body)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                null
            }
            if (outcome?.cancelled == true) {
                _state.update {
                    it.copy(
                        sending = false,
                        draft = body,
                        replyingTo = previousReply,
                        notice = "Плагин отменил отправку",
                    )
                }
                return@launch
            }
            val hookErrors = outcome?.errors.orEmpty()
            if (hookErrors.isNotEmpty()) {
                // The message still goes out: a broken optional hook must not
                // block sending. The plugin card also receives the registry
                // failure through PluginRepository; this toast is the immediate
                // feedback in the chat where the hook ran.
                _state.update {
                    it.copy(notice = "Плагин: ${hookErrors.first()}")
                }
            }
            val finalBody = outcome?.text?.takeIf { it.isNotBlank() } ?: body
            val temporaryId = -System.currentTimeMillis()
            val optimistic = Message(
                id = temporaryId,
                chatId = chatId,
                senderId = null,
                sentAt = System.currentTimeMillis() / 1_000,
                text = finalBody,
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
                )
            }
            try {
                val sent = telegram
                    .sendText(
                        chatId,
                        finalBody,
                        replyTo,
                        _state.value.silentSend,
                        formatted = markdown,
                    )
                    .getOrThrow()
                // Only a delivered message clears the stored draft: a failed
                // send restores `body` into the composer above and the draft
                // must survive a restart with it.
                clearLocalDraft()
                loadInitial()
                _state.update { it.copy(sending = false) }
                // The user explicitly asked for this receipt, so it is sent even
                // while ordinary read receipts are hidden. A failed receipt must
                // not turn a delivered message into a failed send.
                if (sent.id > 0 && ghost?.settings?.value?.markReadAfterSend == true) {
                    try {
                        telegram.readUntil(chatId, sent.id).getOrThrow()
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Throwable) {
                        // A missing receipt must not turn a delivered message
                        // into a failed send.
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                _state.update { current ->
                    current.copy(
                        messages = current.messages.filterNot { it.id == temporaryId },
                        sending = false,
                        draft = body,
                        replyingTo = previousReply,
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
    /**
     * Presses an inline keyboard button. Callback answers become a modal alert,
     * a toast or an allow-listed link, and the button stays disabled until the
     * request finishes so a double tap sends the callback only once.
     */
    fun pressInlineButton(message: Message, button: InlineButton) {
        val callback = button.kind as? InlineButtonKind.Callback ?: return
        if (message.id <= 0) return
        val key = inlineButtonKey(message.id, message.markup, button)
        var accepted = false
        _state.update { current ->
            val pending = beginInlinePress(current.pendingInlineKeys, key)
            if (pending == null) {
                current
            } else {
                accepted = true
                current.copy(pendingInlineKeys = pending)
            }
        }
        if (!accepted) return
        viewModelScope.launch {
            try {
                telegram.pressCallback(chatId, message.id, callback.data)
                    .onSuccess { answer ->
                        val effects = callbackEffects(answer)
                        effects.url?.let { url ->
                            _state.update { it.copy(externalUrl = url) }
                        }
                        effects.alert?.let { text ->
                            _state.update { it.copy(callbackAlert = text) }
                        }
                        effects.toast?.let { text ->
                            _state.update { it.copy(notice = text) }
                        }
                    }
                    .onFailure { error ->
                        _state.update {
                            it.copy(notice = error.message ?: "Button is unavailable")
                        }
                    }
            } finally {
                if (key != null) {
                    _state.update {
                        it.copy(pendingInlineKeys = it.pendingInlineKeys - key)
                    }
                }
            }
        }
    }

    /** Closes the modal alert produced by a bot callback. */
    fun dismissCallbackAlert() {
        _state.update { it.copy(callbackAlert = null) }
    }

    /** Marks the allow-listed link from a callback as handled by the screen. */
    fun onExternalUrlHandled() {
        _state.update { it.copy(externalUrl = null) }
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

    /** Contacts offered by the "Share contact" picker; failures show an empty list. */
    suspend fun loadContacts(): List<Contact> =
        telegram.contacts().getOrDefault(emptyList())

    /**
     * Shares one of the local contacts as a Telegram contact card.
     *
     * Telegram stores separate first and last names while the address book keeps
     * one display name, so the first word becomes the first name.
     */
    fun sendContact(contact: Contact) {
        val phone = contact.phone?.trim().orEmpty()
        if (phone.isEmpty()) {
            _state.update { it.copy(sendError = "Contact has no phone number") }
            return
        }
        if (_state.value.sending) return
        val (first, last) = ContactPickerLogic.splitName(contact.name)
        _state.update { it.copy(sending = true, sendError = null) }
        viewModelScope.launch {
            try {
                telegram.sendContact(
                    chatId = chatId,
                    phone = phone,
                    firstName = first.ifBlank { phone },
                    lastName = last,
                ).getOrThrow()
                loadInitial()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                _state.update {
                    it.copy(sending = false, sendError = error.message ?: "contact was not sent")
                }
            }
        }
    }

    /** Adds the author of a received contact card to the address book. */
    fun addContact(card: ContactCard) {
        viewModelScope.launch {
            val result = if (card.userId != 0L) {
                telegram.addContact(card.userId, card.firstName, card.lastName, card.phone)
            } else {
                telegram.importContact(card.phone, card.firstName, card.lastName).map { }
            }
            result.fold(
                onSuccess = {
                    _state.update { it.copy(notice = "Contact added") }
                },
                onFailure = { error ->
                    _state.update { it.copy(error = error.message ?: "could not add contact") }
                },
            )
        }
    }

    /** Merges the newest local page after a live event or the fallback poll. */
    fun refreshLocal() {
        if (_state.value.loading) return
        // A burst of events shares one DB read; the trailing pass reflects the
        // state after the last event instead of replaying every intermediate one.
        if (!localRefresh.request()) return
        viewModelScope.launch {
            try {
                do {
                    refreshLocalOnce()
                } while (localRefresh.finish())
            } catch (cancelled: CancellationException) {
                localRefresh.cancel()
                throw cancelled
            } catch (_: Throwable) {
                // Keep the visible history; a later poll will retry.
                localRefresh.cancel()
            }
        }
    }

    /** One local-page merge; the caller owns [localRefresh]. */
    private suspend fun refreshLocalOnce() {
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
        autoTranslateIncoming(page.messages)
        loadCustomEmoji(page.messages)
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
                autoTranslateIncoming(page.messages)
                loadCustomEmoji(page.messages)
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
        private val ghost: GhostRepository? = null,
        private val applySendHooks:
            suspend (String) -> com.ayurust.data.repository.SendHookOutcome? = { null },
        private val autoDownloadSettings: () -> AutoDownloadConfig = { AutoDownloadConfig() },
        private val currentNetwork: () -> NetworkKind = { NetworkKind.OFFLINE },
        private val offlineTranslator: OfflineTranslator? = null,
        private val translationConfig: () -> TranslationConfig = { TranslationConfig() },
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T =
            ChatViewModel(
                repository,
                telegram,
                chatId,
                cacheDir,
                context,
                initialMessageId,
                ghost = ghost,
                applySendHooks = applySendHooks,
                autoDownloadSettings = autoDownloadSettings,
                currentNetwork = currentNetwork,
                offlineTranslator = offlineTranslator,
                translationConfig = translationConfig,
            ) as T
    }

    private companion object {
        const val TYPING_INTERVAL_MS = 4_000L

        /** Automatic translation covers only the newest few rows of a page. */
        const val AUTO_TRANSLATE_BATCH = 5

        /** Bound on remembered ids so long sessions do not grow forever. */
        const val AUTO_TRANSLATE_SEEN_LIMIT = 2_000

        /** Custom-emoji images fetched in one native round-trip. */
        const val CUSTOM_EMOJI_BATCH = 80
    }
}
